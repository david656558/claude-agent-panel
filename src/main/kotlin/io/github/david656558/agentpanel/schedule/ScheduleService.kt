package io.github.david656558.agentpanel.schedule

import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.concurrency.AppExecutorUtil
import com.intellij.util.messages.Topic
import io.github.david656558.agentpanel.i18n.text
import io.github.david656558.agentpanel.panel.findClaudePanel
import io.github.david656558.agentpanel.panel.openClaudePanel
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit

fun interface ScheduleListener {
    /** Called on any thread after a task was changed, started or finished. */
    fun scheduleChanged()

    companion object {
        @Topic.AppLevel
        val TOPIC = Topic(ScheduleListener::class.java, Topic.BroadcastDirection.NONE)
    }
}

/** Keeps the tasks of all projects and starts each one on time in the panel of its project, as a chat of its own. */
@Service(Service.Level.APP)
@State(name = "ClaudeSchedule", storages = [Storage("claude-panel-schedule.xml", roamingType = RoamingType.DISABLED)])
class ScheduleService : PersistentStateComponent<ScheduleService.Saved>, Disposable {
    class Saved {
        var tasks: MutableList<ScheduledTask> = ArrayList()
    }

    /** Guarded by this. The tasks themselves are never changed, only replaced. */
    private val tasks = LinkedHashMap<String, ScheduledTask>()
    private val running = HashSet<String>()

    private val clock = AppExecutorUtil.getAppScheduledExecutorService()
        .scheduleWithFixedDelay(::startDue, FIRST_CHECK_SECONDS, CHECK_SECONDS, TimeUnit.SECONDS)

    @Synchronized
    override fun getState() = Saved().also { saved -> tasks.values.mapTo(saved.tasks) { it.copy() } }

    @Synchronized
    override fun loadState(state: Saved) {
        tasks.clear()
        state.tasks.filter { it.id.isNotEmpty() }.associateByTo(tasks) { it.id }
    }

    @Synchronized
    fun list(): List<ScheduledTask> = tasks.values.toList()

    @Synchronized
    fun isRunning(id: String) = id in running

    @Synchronized
    fun find(id: String): ScheduledTask? = tasks[id]

    /** Adds [task] or replaces the one with its id, and plans its next run. */
    fun save(task: ScheduledTask) {
        val id = task.id.ifEmpty { UUID.randomUUID().toString() }
        val next = task.runAfter(Instant.now())
        // A task that ran once is off, and gets a new date to run again.
        val enabled = next != null && (task.enabled || task.repeat == Repeat.ONCE)
        synchronized(this) { tasks[id] = task.copy(id = id, enabled = enabled, nextAt = if (enabled) next.toEpochMilli() else 0) }
        publish()
    }

    fun setEnabled(id: String, enabled: Boolean) = change(id) {
        val next = if (enabled) it.runAfter(Instant.now()) else null
        it.copy(enabled = next != null, nextAt = next?.toEpochMilli() ?: 0)
    }

    fun delete(id: String) {
        synchronized(this) { tasks.remove(id) }
        publish()
    }

    /** Starts the task now, besides its planned times. */
    fun run(project: Project, id: String) {
        val task = synchronized(this) { tasks[id]?.takeIf { running.add(id) } } ?: return
        publish()
        ApplicationManager.getApplication().invokeLater {
            if (project.isDisposed) return@invokeLater finished(project, id, null, Outcome.STOPPED, "", null)
            // Claude reads files from disk, so it must see what is typed in the editor.
            FileDocumentManager.getInstance().saveAllDocuments()
            val panel = findClaudePanel(project)
            if (panel != null) panel.startTask(task) else finished(project, id, null, Outcome.FAILED, text("noBrowser"), null)
        }
    }

    /** Called by the chat of the task. [message] is Claude's reply or the reason of the failure. */
    fun finished(project: Project, id: String, session: String?, outcome: Outcome, message: String, chat: String?) {
        synchronized(this) { running.remove(id) }
        val task = find(id)
        change(id) { it.copy(lastAt = System.currentTimeMillis(), lastOutcome = outcome, lastSession = session.orEmpty()) }
        if (task == null || outcome == Outcome.STOPPED) return
        val done = outcome == Outcome.DONE
        notify(project, text(if (done) "notifyDone" else "notifyFailed"), "${task.title}\n${message.take(MAX_MESSAGE_CHARS)}",
            if (done) NotificationType.INFORMATION else NotificationType.WARNING, chat)
    }

    fun asks(project: Project, task: ScheduledTask, chat: String) =
        notify(project, text("notifyAsks"), task.title, NotificationType.WARNING, chat)

    private fun notify(project: Project, title: String, message: String, type: NotificationType, chat: String?) {
        val html = StringUtil.escapeXmlEntities(message.trim()).replace("\n", "<br>")
        val notification = NotificationGroupManager.getInstance().getNotificationGroup("Claude Agent Panel").createNotification(title, html, type)
        if (chat != null) notification.addAction(NotificationAction.createSimpleExpiring(text("openChat")) {
            openClaudePanel(project) { it.showChat(chat) }
        })
        notification.notify(project)
    }

    private fun startDue() {
        val now = Instant.now()
        for (task in list()) {
            if (!task.enabled || task.nextAt == 0L || task.nextAt > now.toEpochMilli()) continue
            // Without its project the task waits, and is late when the project opens.
            val project = ProjectManager.getInstance().openProjects.find { isProjectOf(it, task) } ?: continue
            val late = Duration.between(Instant.ofEpochMilli(task.nextAt), now) > LATE
            val skipped = late && !task.catchUp
            val next = task.runAfter(now)
            change(task.id) {
                val planned = it.copy(enabled = next != null, nextAt = next?.toEpochMilli() ?: 0)
                if (skipped) planned.copy(lastAt = task.nextAt, lastOutcome = Outcome.SKIPPED, lastSession = "") else planned
            }
            if (!skipped) run(project, task.id)
        }
    }

    private fun change(id: String, change: (ScheduledTask) -> ScheduledTask) {
        synchronized(this) { tasks[id] = change(tasks[id] ?: return) }
        publish()
    }

    private fun publish() {
        val application = ApplicationManager.getApplication()
        if (!application.isDisposed) application.messageBus.syncPublisher(ScheduleListener.TOPIC).scheduleChanged()
    }

    override fun dispose() {
        clock.cancel(false)
    }

    companion object {
        private const val FIRST_CHECK_SECONDS = 15L
        private const val CHECK_SECONDS = 10L
        private const val MAX_MESSAGE_CHARS = 300

        /** Later than this means that the IDE or the project was closed, or the computer slept. */
        private val LATE = Duration.ofMinutes(3)

        fun getInstance(): ScheduleService = service()

        fun isProjectOf(project: Project, task: ScheduledTask) =
            !project.isDisposed && (project.guessProjectDir()?.path ?: project.basePath) == task.directory
    }
}

/** Starts the clock with the first project. */
class ScheduleStarter : ProjectActivity {
    override suspend fun execute(project: Project) {
        ScheduleService.getInstance()
    }
}
