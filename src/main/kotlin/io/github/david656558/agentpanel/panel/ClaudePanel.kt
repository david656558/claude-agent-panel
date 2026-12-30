package io.github.david656558.agentpanel.panel

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffManager
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.util.concurrency.AppExecutorUtil
import io.github.david656558.agentpanel.cli.ClaudeNotFoundException
import io.github.david656558.agentpanel.cli.Picture
import io.github.david656558.agentpanel.cli.Prompt
import io.github.david656558.agentpanel.cli.SessionInfo
import io.github.david656558.agentpanel.cli.SessionStore
import io.github.david656558.agentpanel.cli.json
import io.github.david656558.agentpanel.cli.string
import io.github.david656558.agentpanel.i18n.text
import io.github.david656558.agentpanel.load.LoadListener
import io.github.david656558.agentpanel.load.LoadPart
import io.github.david656558.agentpanel.load.LoadService
import io.github.david656558.agentpanel.schedule.Outcome
import io.github.david656558.agentpanel.schedule.ScheduleListener
import io.github.david656558.agentpanel.schedule.ScheduleService
import io.github.david656558.agentpanel.schedule.ScheduledTask
import io.github.david656558.agentpanel.settings.ClaudeSettingsListener
import io.github.david656558.agentpanel.settings.DEFAULT_MODEL
import io.github.david656558.agentpanel.settings.PanelSettings
import io.github.david656558.agentpanel.terminal.ClaudeTerminalLauncher
import io.github.david656558.agentpanel.usage.UsageLimit
import io.github.david656558.agentpanel.usage.UsageListener
import io.github.david656558.agentpanel.usage.UsageService
import io.github.david656558.agentpanel.worktree.Place
import java.awt.datatransfer.StringSelection
import java.io.IOException
import java.nio.file.Path
import java.util.Collections
import java.util.UUID
import java.util.concurrent.Callable
import javax.swing.JComponent
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

/** Connects the page to its chats. All state is used on [executor], which runs one task at a time. */
class ClaudePanel(override val project: Project) : ChatHost, Disposable {
    private val executor = AppExecutorUtil.createBoundedApplicationPoolExecutor("Claude panel", 1)
    private val store = SessionStore()
    private val versions get() = Versions.getInstance()
    override val projectDirectory: Path =
        Path.of(project.guessProjectDir()?.path ?: project.basePath ?: System.getProperty("user.home"))

    /** The open tabs by id. Other threads only look whether a claude is running. */
    private val chats = Collections.synchronizedMap(LinkedHashMap<String, Chat>())
    private var active: Chat? = null
    private var chatNumber = 0

    @Volatile
    private var disposed = false

    private val worktrees = WorktreePart(project, projectDirectory, WorktreeHost())

    // Created last: the page can send messages as soon as it exists.
    private val bridge = PanelBridge(this) { message -> executor.execute { handle(message) } }

    val component: JComponent get() = bridge.component

    init {
        ApplicationManager.getApplication().messageBus.connect(this).apply {
            subscribe(ClaudeSettingsListener.TOPIC, ClaudeSettingsListener { executor.execute(::postSettings) })
            subscribe(ScheduleListener.TOPIC, ScheduleListener { executor.execute(::postTasks) })
            subscribe(UsageListener.TOPIC, UsageListener { executor.execute(::postLimits) })
            subscribe(LoadListener.TOPIC, LoadListener { if (component.isShowing) postLoad() })
        }
        LoadService.getInstance().watch(this) { component.isShowing }
        UsageService.getInstance().watch(this) {
            executor.execute(::postUsage)
            openChats().any { it.running }
        }
    }

    private fun openChats(): List<Chat> = synchronized(chats) { chats.values.toList() }

    /** Puts [text] into the input of the chat on screen. */
    fun insertText(text: String) = bridge.post("insert", json { addProperty("text", text) })

    fun showChat(id: String) = executor.execute { chats[id]?.show() }

    /** Gives the task to Claude in a tab of its own, without switching to it. The tab of its last run is closed. */
    fun startTask(task: ScheduledTask) = executor.execute {
        if (disposed) return@execute
        val chat = newChat()
        guarded(chat) {
            openChats().filter { it !== active && it.isFinishedRunOf(task.id) }.forEach(::close)
            val place = task.worktree.ifEmpty { null }?.let { Place.of(Path.of(it)) }
            if (place == null) chat.start(scheduled = task, show = false)
            else if (place.directory.isDirectory()) chat.start(scheduled = task, show = false, place = place)
            else {
                ScheduleService.getInstance().finished(project, task.id, null, Outcome.FAILED, text("worktreeGone"), null)
                close(chat)
            }
        }
    }

    override fun post(chat: Chat, type: String, data: JsonElement) = bridge.post(type, data, chat.id)

    override fun execute(action: () -> Unit) = executor.execute(action)

    override fun answered(chat: Chat) {
        refreshFiles(chat.directory)
        postSessions()
        postUsage()
        worktrees.refresh()
    }

    override fun started(chat: Chat) = worktrees.refresh()

    override fun usageChanged() = postUsage()

    private fun newChat(): Chat = Chat("chat${++chatNumber}", this).also {
        Disposer.register(this, it)
        chats[it.id] = it
        if (active == null) active = it
    }

    /** The chat on screen when nothing has been said in it, otherwise a new one; null when there are too many. */
    private fun chatForUse(): Chat? {
        active?.takeIf { it.blank }?.let { return it }
        if (chats.size < MAX_CHATS) return newChat()
        showError(text("tooManyChats", chats.size))
        return null
    }

    private fun handle(message: JsonObject) {
        val chat = chats[message.string("chat")]
        if (!disposed) guarded(chat) { handle(message, chat) }
    }

    /** Problems are shown in [chat], or in the one on screen. */
    private fun guarded(chat: Chat?, action: () -> Unit) {
        fun showError(message: String) = chat?.showError(message, ended = true) ?: this.showError(message)
        try {
            action()
        } catch (_: ClaudeNotFoundException) {
            showError(text("claudeNotFound"))
        } catch (e: IOException) {
            LOG.warn("Claude panel request failed", e)
            showError(text("claudeLost", e.message))
        } catch (e: RuntimeException) {
            if (disposed) return // The project was closed in the meantime.
            LOG.error("Claude panel request failed", e)
            showError(text("pluginError", e.message))
        }
    }

    private fun handle(message: JsonObject, chat: Chat?) {
        val schedule = ScheduleService.getInstance()
        when (message.string("type")) {
            "ready" -> {
                bridge.pageLoaded()
                postSettings()
                if (chats.isEmpty()) newChat().start()
                postSessions()
                postTasks()
                postLimits()
                worktrees.refresh()
            }
            "activate" -> {
                active = chat ?: return
                postUsage()
            }
            "newChat" -> newChat(message)
            "moveChat" -> move(chat ?: return, Place.of(Path.of(message.string("path") ?: return)), message)
            "closeChat" -> close(chat ?: return)
            "send" -> {
                saveDocuments()
                chat?.send(Prompt.fromPage(message))
            }
            "takeBack" -> chat?.takeBack(message.string("id") ?: return)
            "sendWaiting" -> chat?.sendWaiting()
            "edit" -> edit(chat ?: return, message)
            "openVersion" -> openVersion(chat ?: return, message)
            "branch" -> branch(chat ?: return, message)
            "pastePictures" -> pastePictures(chat ?: return, message.string("text").orEmpty())
            "stop" -> chat?.interrupt()
            "setModel" -> {
                val model = message.string("value") ?: DEFAULT_MODEL
                PanelSettings.set("model", JsonPrimitive(model))
                chat?.setModel(model)
            }
            "setMode" -> chat?.setMode(message.string("value").orEmpty())
            "setRemote" -> chat?.setRemote(message.get("on")?.asBoolean == true)
            "tool" -> chat?.answerTool(message)
            "showDiff" -> chat?.toolRequest(message.string("id"))?.let { showDiff(it, chat) }
            "openFile" -> openFile((chat?.directory ?: projectDirectory).resolve(message.string("path").orEmpty()))
            "files" -> postFiles(message)

            "sessions" -> postSessions()
            "openSession" -> findSession(message)?.let(::open)
            "openInTerminal" -> findSession(message)?.let(::openInTerminal)
            "deleteSession" -> findSession(message)?.let(::delete)

            "usage" -> postUsage()
            "refreshUsage" -> UsageService.getInstance().refresh()

            "saveTask" -> {
                val task = message.getAsJsonObject("task")
                val known = schedule.find(task.string("id").orEmpty()) ?: ScheduledTask(directory = projectDirectory.toString())
                schedule.save(known.edited(task))
            }
            "enableTask" -> schedule.setEnabled(message.string("id").orEmpty(), message.get("on")?.asBoolean == true)
            "deleteTask" -> schedule.delete(message.string("id").orEmpty())
            "runTask" -> schedule.run(project, message.string("id").orEmpty())

            "worktrees", "createWorktree", "deleteWorktree", "worktreeChanges", "worktreeTerminal", "worktreeFolder", "worktreeWindow" ->
                worktrees.handle(message)

            "set" -> PanelSettings.set(message.string("name").orEmpty(), message.get("value"))
            "copy" -> onEdt { CopyPasteManager.getInstance().setContents(StringSelection(message.string("text").orEmpty())) }
            "openLink" -> message.string("url")
                ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { BrowserUtil.browse(it) }
        }
    }

    /** Claude reads files from disk, so it must see what is typed in the editor. */
    private fun saveDocuments() = ApplicationManager.getApplication().invokeAndWait { FileDocumentManager.getInstance().saveAllDocuments() }

    /** The page has found no picture in the clipboard. When there is none for the plugin either, [text] is pasted. */
    private fun pastePictures(chat: Chat, text: String) = onEdt {
        val copied = CopyPasteManager.getInstance().contents
        executor.execute {
            if (!disposed) guarded(chat) {
                val pictures = try {
                    copied?.let(CopiedPictures::read).orEmpty()
                } catch (e: IOException) {
                    LOG.info("A copied picture cannot be read", e)
                    return@guarded chat.showPictureProblem(e.message.orEmpty())
                }
                if (pictures.isNotEmpty()) chat.addPictures(pictures) else if (text.isNotEmpty()) insertText(text)
            }
        }
    }

    /** A new chat in the project or in the folder `path`, with a task for Claude or a `draft` for the user to send. */
    private fun newChat(message: JsonObject) {
        val path = message.string("path")?.let(Path::of)
        if (path != null && !path.isDirectory()) return showError(text("folderGone", path))
        val chat = chatForUse() ?: return
        val assignment = message.assignment()
        if (assignment.prompt.isEmpty && chat.running && (path == null || path == chat.directory)) chat.show()
        else chat.start(place = Place.of(path ?: projectDirectory), assignment = assignment)
        message.string("draft")?.let(::insertText)
    }

    /** What the form for a worktree asks for; without a task a chat still gets the picked model and mode. */
    private fun JsonObject.assignment(prompt: Prompt = Prompt(string("prompt").orEmpty().trim())) =
        Assignment(prompt, string("model").orEmpty(), string("mode").orEmpty())

    /**
     * Goes on with [chat] in another folder of the repository. Claude always takes a chat back to the worktree where it
     * was, so only from the main folder can the chat itself move on; from elsewhere a copy does.
     */
    private fun move(chat: Chat, place: Place, message: JsonObject) {
        val saved = originOf(chat)
        val fork = saved != null && (chat.origin != null || place.worktree == null || Place.managed(chat.directory) != null || !chat.directory.startsWith(place.from))
        chat.start(saved?.session, place = place, fork = fork, upTo = saved?.upTo, assignment = message.assignment())
    }

    /** Where the messages of [chat] are saved; null when nothing has been said in it. */
    private fun originOf(chat: Chat): Origin? =
        chat.origin ?: chat.sessionId?.takeUnless { chat.blank }?.let { id -> store.list().find { it.id == id } }?.let { Origin(it) }

    /**
     * Says a message again in other words. The chat goes on in a copy that ends before this message, so the old message
     * and everything after it stay as another version. The files of the project stay as they are.
     */
    private fun edit(chat: Chat, message: JsonObject) {
        val old = message.string("message") ?: return
        val prompt = Prompt.fromPage(message)
        val saved = originOf(chat)
        val before = saved?.let { Transcript.before(it.session.file, old) } ?: return chat.showError(text("notSaved"))
        if (prompt.isEmpty) return
        saveDocuments()
        val copy = UUID.randomUUID().toString()
        versions.add(Version(old, saved.session.id), Version(prompt.id, copy), store.list().mapTo(HashSet()) { it.id })
        // Before the first message there is nothing to copy.
        chat.start(
            saved.session.takeIf { before.message != null }, place = Place.of(chat.directory), fork = before.message != null,
            upTo = before.message, newId = copy, remote = chat.remote, assignment = message.assignment(prompt),
        )
        postSessions()
    }

    /** Goes to the chat with another version of a message. */
    private fun openVersion(chat: Chat, message: JsonObject) {
        val other = message.string("version") ?: return
        val session = versions.sessionOf(other)
        val saved = store.list().find { it.id == session } ?: return chat.showError(text("versionGone"))
        val open = openChats().find { it !== chat && it.sessionId == saved.id }
        if (open != null) return open.show()
        val place = placeOf(saved) ?: return chat.showError(text("folderGone", saved.directory))
        originOf(chat)?.let { versions.leave(Version(message.string("message").orEmpty(), it.session.id)) }
        chat.start(saved, place = place, focus = other, remote = chat.remote, assignment = message.assignment())
    }

    /** Opens a copy of [chat] in a new tab. It ends with the message `upTo`, and the chat itself stays as it is. */
    private fun branch(chat: Chat, message: JsonObject) {
        val saved = originOf(chat) ?: return chat.showError(text("notSaved"))
        val title = saved.session.title
        chatForUse()?.start(
            saved.session, place = Place.of(chat.directory), fork = true, upTo = message.string("upTo"),
            name = if (title.endsWith(text("branchTitle", ""))) title else text("branchTitle", title), assignment = message.assignment(),
        )
    }

    private inner class WorktreeHost : WorktreePart.Host {
        override fun post(type: String, data: JsonObject) = bridge.post(type, data)
        override fun execute(action: () -> Unit) = executor.execute { if (!disposed) guarded(null, action) }
        override fun onEdt(action: () -> Unit) = this@ClaudePanel.onEdt(action)
        override fun openChats() = this@ClaudePanel.openChats()
        override fun chatsIn(directory: Path) = openChats().filter { it.directory.startsWith(directory) }
        override fun close(chat: Chat) = this@ClaudePanel.close(chat)
        override fun runningClaudes() = store.running()
        override fun worktreesChanged() = executor.execute(::postSessions)

        override fun startIn(place: Place, request: JsonObject) {
            val moving = chats[request.string("chat")]
            if (moving != null) return move(moving, place, request)
            val chat = chatForUse() ?: return worktrees.problem("", text("tooManyChats", chats.size))
            chat.start(place = place, assignment = request.assignment())
        }
    }

    private fun close(chat: Chat) {
        chats.remove(chat.id)
        Disposer.dispose(chat)
        bridge.post("closed", json { addProperty("id", chat.id) })
        if (active === chat) active = null
        if (chats.isEmpty()) newChat().start()
    }

    private fun delete(info: SessionInfo) {
        openChats().filter { it.sessionId == info.id }.forEach { it.leaveSession() }
        val problem = if (store.isOpen(info.id)) text("openElsewhere") else try {
            store.delete(info)
            null
        } catch (e: IOException) {
            LOG.warn("Could not delete a session", e)
            text("notTrashed", e.message)
        }
        if (problem == null) postSessions()
        else bridge.post("notDeleted", json {
            addProperty("id", info.id)
            addProperty("text", problem)
        })
    }

    private fun open(info: SessionInfo) {
        val open = openChats().find { it.sessionId == info.id }
        if (open != null) return open.show()
        val place = placeOf(info) ?: return showError(text("folderGone", info.directory))
        chatForUse()?.start(info, place = place)
    }

    /** Where a saved chat goes on; null when its folder is gone. */
    private fun placeOf(info: SessionInfo): Place? {
        val directory = Path.of(info.directory)
        if (directory.isDirectory()) return Place.of(directory)
        // The chats of a deleted worktree go on in the project.
        return if (Place.managed(directory)?.first?.let(projectDirectory::startsWith) == true) Place.of(projectDirectory) else null
    }

    private fun openInTerminal(info: SessionInfo) {
        require(SESSION_ID.matches(info.id)) { "Unexpected session id" }
        // The chats of a deleted worktree go on in the project.
        val directory = info.directory.takeIf { Path.of(it).isDirectory() } ?: projectDirectory.toString()
        onEdt { ClaudeTerminalLauncher.launch(project, "claude --resume ${info.id}", directory = directory) }
    }

    private fun findSession(message: JsonObject) = store.list().find { it.id == message.string("id") }

    private fun showDiff(request: JsonObject, chat: Chat) {
        val input = request.getAsJsonObject("input")
        val file = chat.directory.resolve(input.string("file_path") ?: return)
        val before = if (file.isRegularFile()) file.readText() else ""
        val after = proposedText(before, input) ?: return chat.showError(text("noDiff"))
        onEdt {
            val type = FileTypeManager.getInstance().getFileTypeByFileName(file.name)
            val contents = DiffContentFactory.getInstance()
            DiffManager.getInstance().showDiff(
                project,
                SimpleDiffRequest(
                    file.name,
                    contents.create(project, before, type),
                    contents.create(project, after, type),
                    text("diffNow"),
                    text("diffProposed"),
                ),
            )
        }
    }

    private fun postSessions() {
        val sessions = JsonArray()
        val saved = store.list()
        val older = versions.older(saved.associate { it.id to it.updatedAt })
        saved.forEach {
            sessions.add(json {
                addProperty("id", it.id)
                addProperty("title", it.title)
                addProperty("directory", it.directory)
                addProperty("branch", it.gitBranch)
                addProperty("updatedAt", it.updatedAt.toEpochMilli())
                addProperty("older", it.id in older)
                addProperty("here", Path.of(it.directory).let { folder -> folder.startsWith(projectDirectory) || worktrees.folders.any(folder::startsWith) })
            })
        }
        bridge.post("sessions", sessions)
        // A chat that has just been copied is not saved yet.
        val known = saved.mapTo(HashSet()) { it.id } + openChats().mapNotNull { it.sessionId }
        bridge.post("versions", JsonArray().apply {
            for (group in versions.among(known)) add(JsonArray().apply { group.forEach(::add) })
        })
    }

    /** Every chat knows its own cost, so the one on screen is asked first. */
    private fun postUsage() {
        val chat = active?.takeIf { it.running } ?: openChats().find { it.running } ?: return
        val asked = chat.pid
        chat.usage()?.whenComplete { usage, error ->
            if (error == null) {
                if (chat.signedIn || UsageLimit.hasLimits(usage)) UsageService.getInstance().update(usage)
                else UsageService.getInstance().checkSignIn()
                bridge.post("usage", usage.apply { remove("rate_limits") })
            } else if (chat.pid == asked) {
                // A chat that has just been closed or started again does not answer, which says nothing about the connection.
                UsageService.getInstance().fail(error)
            }
        }
    }

    private fun postLimits() {
        val service = UsageService.getInstance()
        val latest = service.latest
        if (latest == null && !service.failed) return
        bridge.post("limits", json {
            addProperty("failed", service.failed)
            addProperty("at", latest?.receivedAt?.toEpochMilli() ?: 0)
            if (latest == null) return@json
            addProperty("plan", latest.plan)
            addProperty("signedIn", latest.signedIn)
            add("limits", JsonArray().apply { latest.limits.forEach { add(it.toJson(latest.receivedAt)) } })
        })
    }

    private fun postTasks() {
        val schedule = ScheduleService.getInstance()
        bridge.post("tasks", JsonArray().apply {
            schedule.list().forEach { add(it.toJson(schedule.isRunning(it.id), ScheduleService.isProjectOf(project, it))) }
        })
    }

    private fun postSettings() {
        bridge.post("settings", PanelSettings.toJson())
        postLoad()
    }

    private fun postLoad() = bridge.post("load", LoadPart.toJson(LoadService.getInstance().parts))

    private fun postFiles(message: JsonObject) {
        val words = message.string("query").orEmpty().lowercase()
        val root = project.guessProjectDir() ?: return
        val found = ReadAction.nonBlocking(Callable {
            val matches = ArrayList<String>()
            ProjectFileIndex.getInstance(project).iterateContent { file ->
                if (!file.isDirectory) {
                    VfsUtilCore.getRelativePath(file, root)?.takeIf { words in it.lowercase() }?.let(matches::add)
                }
                matches.size < MAX_FILE_MATCHES
            }
            matches
        }).executeSynchronously()
        val paths = JsonArray()
        found.sortedWith(compareBy({ words !in it.substringAfterLast('/').lowercase() }, { it.length }))
            .take(MAX_FILES_SHOWN).forEach(paths::add)
        bridge.post("files", json {
            addProperty("query", message.string("query"))
            add("paths", paths)
        })
    }

    private fun openFile(path: Path) {
        val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path) ?: return
        onEdt { OpenFileDescriptor(project, file).navigate(true) }
    }

    /**
     * Shows a changed file in the IDE. Only looks up what the IDE already knows and refreshes in the background:
     * the calls that also find new files wait for the UI, which would stop the chat while any dialog is open.
     */
    override fun fileChanged(path: Path) {
        val known = generateSequence(path) { it.parent }
            .firstNotNullOfOrNull { LocalFileSystem.getInstance().findFileByNioFile(it) } ?: return
        VfsUtil.markDirtyAndRefresh(true, false, true, known)
    }

    private fun refreshFiles(directory: Path) {
        val root = LocalFileSystem.getInstance().findFileByNioFile(directory) ?: return
        VfsUtil.markDirtyAndRefresh(true, true, true, root)
    }

    /** Shown in the chat on screen. */
    private fun showError(message: String) = bridge.post("error", json { addProperty("text", message) })

    private fun onEdt(action: () -> Unit) =
        ApplicationManager.getApplication().invokeLater(action, project.disposed)

    override fun dispose() {
        disposed = true
    }

    companion object {
        private val LOG = logger<ClaudePanel>()
        private val SESSION_ID = Regex("[A-Za-z0-9-]+")
        private const val MAX_CHATS = 12
        private const val MAX_FILE_MATCHES = 500
        private const val MAX_FILES_SHOWN = 12

        /** What the file will contain if this Edit or Write is allowed; null when it does not apply. */
        fun proposedText(before: String, input: JsonObject): String? {
            input.string("content")?.let { return it }
            val old = input.string("old_string") ?: return null
            val new = input.string("new_string") ?: return null
            if (old.isEmpty()) return if (before.isEmpty()) new else null
            if (old !in before) return null
            return if (input.get("replace_all")?.asBoolean == true) before.replace(old, new) else before.replaceFirst(old, new)
        }
    }
}
