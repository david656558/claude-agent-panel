package io.github.david656558.agentpanel.panel

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import io.github.david656558.agentpanel.cli.ClaudeNotFoundException
import io.github.david656558.agentpanel.cli.ClaudeSession
import io.github.david656558.agentpanel.cli.Picture
import io.github.david656558.agentpanel.cli.SessionInfo
import io.github.david656558.agentpanel.cli.json
import io.github.david656558.agentpanel.cli.string
import io.github.david656558.agentpanel.i18n.text
import io.github.david656558.agentpanel.schedule.Outcome
import io.github.david656558.agentpanel.schedule.ScheduleService
import io.github.david656558.agentpanel.schedule.ScheduledTask
import io.github.david656558.agentpanel.settings.ClaudeSettings
import io.github.david656558.agentpanel.settings.DEFAULT_MODEL
import io.github.david656558.agentpanel.worktree.Place
import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/** What Claude gets to do as soon as its chat has started, if anything. Without a model or a mode those from the settings apply. */
data class Assignment(val prompt: String, val model: String = "", val permissionMode: String = "")

/** What a chat needs from the panel around it. */
interface ChatHost {
    val project: Project
    val projectDirectory: Path

    /** Sends a message to the tab of [chat] on the page. */
    fun post(chat: Chat, type: String, data: JsonElement)

    /** Runs [action] on the thread that all chats of the panel share. */
    fun execute(action: () -> Unit)

    /** Claude has answered: files, saved sessions and usage may have changed. */
    fun answered(chat: Chat)

    /** Claude runs in its folder now, which it may just have created. */
    fun started(chat: Chat)
    fun fileChanged(path: Path)
    fun usageChanged()
}

/** One chat tab with its own claude. Everything except [running] is used only on the thread of [ChatHost.execute]. */
class Chat(val id: String, private val host: ChatHost) : Disposable {
    @Volatile
    private var session: ClaudeSession? = null
    val running: Boolean get() = session != null
    val pid: Long? get() = session?.pid

    var sessionId: String? = null
        private set
    var directory: Path = host.projectDirectory
        private set

    /** Nothing has been said yet, so the tab can be used for another chat. */
    var blank = true
        private set

    private val toolRequests = HashMap<String, JsonObject>()
    private val settings get() = ClaudeSettings.getInstance().state

    /** The scheduled task this chat was opened for, until Claude's first answer. */
    private var task: ScheduledTask? = null

    /** The task whose run fills this tab, until the user says something in it. */
    private var taskInTab: String? = null

    /** Grows with every started session, so late messages from a closed one are ignored. */
    private var generation = 0
    private var disposed = false

    /**
     * Starts a new chat in this tab, or continues [resume] or a copy of it ([fork]). With [show] the page also switches
     * to the tab. Claude works in [place] and gets the [assignment] at once.
     */
    fun start(
        resume: SessionInfo? = null,
        scheduled: ScheduledTask? = null,
        show: Boolean = true,
        place: Place = resume?.let { Place.of(Path.of(it.directory)) } ?: Place.of(host.projectDirectory),
        fork: Boolean = false,
        assignment: Assignment? = scheduled?.let { Assignment(it.prompt, it.model, it.permissionMode) },
    ) {
        // Two processes must not write to the same chat.
        if (resume != null && resume.id == sessionId) stop() else stopSession()
        sessionId = resume?.id.takeUnless { fork }
        directory = place.directory
        blank = resume == null && assignment?.prompt.isNullOrEmpty()
        task = scheduled
        taskInTab = scheduled?.id
        val current = ++generation
        post("chat", json {
            addProperty("id", id)
            addProperty("session", sessionId)
            addProperty("title", resume?.title ?: scheduled?.title)
            addProperty("directory", directory.toString())
            addProperty("show", show)
            if (resume != null) add("history", Transcript.load(resume.file))
        })

        fun ifCurrent(action: () -> Unit) = host.execute { if (current == generation && !disposed) action() }
        val model = assignment?.model?.ifEmpty { null } ?: settings.model ?: DEFAULT_MODEL
        val permissionMode = assignment?.permissionMode?.ifEmpty { null } ?: settings.permissionMode ?: DEFAULT_MODE
        val options = ClaudeSession.Options(
            resume = resume?.id,
            model = model.takeIf { it != DEFAULT_MODEL },
            permissionMode = permissionMode.takeIf { it != DEFAULT_MODE },
            worktree = place.worktree,
            base = place.base,
            fork = fork,
        )
        val listener = object : ClaudeSession.Listener {
            override fun onMessage(message: JsonObject) = ifCurrent { receive(message) }
            override fun onExit(exitCode: Int, errorOutput: String) = ifCurrent {
                session = null
                val reason = errorOutput.ifEmpty { text("exitCode", exitCode) }
                post("exit", json { addProperty("text", reason) })
                finishTask(Outcome.FAILED, reason)
            }
        }
        val started = try {
            ClaudeSession(place.from, options, listener)
        } catch (e: Exception) {
            finishTask(Outcome.FAILED, if (e is ClaudeNotFoundException) text("claudeNotFound") else e.message.orEmpty())
            throw e
        }
        session = started
        Disposer.register(this, started)
        started.initialize().whenComplete { info, error ->
            ifCurrent {
                if (error == null) {
                    val known = rememberModels(info, model, started)
                    post("info", info.apply { addProperty("selectedModel", known) })
                    host.usageChanged()
                    host.started(this)
                    if (settings.remoteControl && info.get("remote_control_available")?.asBoolean == true) setRemote(true)
                } else LOG.warn("claude did not initialize", error)
                if (!assignment?.prompt.isNullOrEmpty()) {
                    post("prompt", json { addProperty("text", assignment.prompt) })
                    sendPrompt(assignment.prompt)
                }
            }
        }
    }

    private fun stopSession() {
        finishTask(Outcome.STOPPED, "")
        session?.let(Disposer::dispose)
        session = null
        toolRequests.clear()
    }

    /** Starts anew after the saved session of this chat was closed, so its file can be deleted. */
    fun leaveSession() {
        stop()
        start(show = false)
    }

    /** Stops claude and waits, because it still writes to its files while it closes. */
    fun stop() {
        val open = session
        stopSession()
        open?.awaitExit()
    }

    /** Keeps the list for the settings page. Returns [model], or the default one when it is gone from the account. */
    private fun rememberModels(info: JsonObject, model: String, started: ClaudeSession): String {
        val models = (info.get("models") as? JsonArray ?: return model).filterIsInstance<JsonObject>()
        val known = models.filter { it.string("value") != DEFAULT_MODEL && it.get("overflow")?.asBoolean != true }
            .associateTo(LinkedHashMap()) { it.string("value").orEmpty() to (it.string("displayName") ?: it.string("value").orEmpty()) }
        if (known != settings.knownModels) {
            settings.knownModels = known
            ClaudeSettings.getInstance().changed()
        }
        if (model == DEFAULT_MODEL || models.any { it.string("value") == model }) return model
        if (settings.model == model) settings.model = DEFAULT_MODEL
        started.setModel(DEFAULT_MODEL).reportFailure()
        return DEFAULT_MODEL
    }

    fun send(prompt: String, pictures: List<Picture>) {
        if (prompt.isBlank() && pictures.isEmpty()) return
        taskInTab = null
        sendPrompt(prompt, pictures)
    }

    private fun sendPrompt(prompt: String, pictures: List<Picture> = emptyList()) {
        val active = session ?: return showError(text("claudeNotRunning"), ended = true)
        blank = false
        active.sendPrompt(prompt, pictures)
    }

    /** Whether this tab only holds the result of an earlier run of the task with [id]. */
    fun isFinishedRunOf(id: String) = taskInTab == id && task == null

    fun interrupt() {
        session?.interrupt()
    }

    fun setModel(model: String) = session?.setModel(model).reportFailure()

    fun setMode(mode: String) = session?.setPermissionMode(mode).reportFailure()

    fun usage(): CompletableFuture<JsonObject>? = session?.usage()

    /** Lets the user go on with this chat on claude.ai and in the Claude app. */
    fun setRemote(on: Boolean) {
        val active = session ?: return showError(text("claudeNotRunning"))
        postRemote(if (on) "connecting" else "off")
        active.remoteControl(on).whenComplete { answer, error ->
            host.execute {
                if (active !== session) return@execute
                if (error != null) postRemote("off", error = error.message ?: text("claudeRefused"))
                else if (on) postRemote("on", url = answer.string("session_url"))
            }
        }
    }

    private fun postRemote(state: String, url: String? = null, error: String? = null) = post("remote", json {
        addProperty("state", state)
        addProperty("url", url)
        addProperty("error", error)
    })

    private fun receive(message: JsonObject) {
        when (message.string("type")) {
            "control_request" -> {
                val request = message.getAsJsonObject("request")
                val requestId = message.string("request_id") ?: return
                if (request.string("subtype") == "can_use_tool") {
                    toolRequests[requestId] = request
                    post("tool", json {
                        addProperty("id", requestId)
                        add("request", request)
                    })
                    task?.let { ScheduleService.getInstance().asks(host.project, it, id) }
                } else {
                    session?.rejectRequest(requestId, "Not supported by this plugin")
                }
            }
            "control_cancel_request" -> {
                toolRequests.remove(message.string("request_id"))
                post("toolCancelled", json { addProperty("id", message.string("request_id")) })
            }
            else -> {
                post("message", message)
                if (message.string("subtype") == "init") sessionId = message.string("session_id")
                // Something may also have been said from another device.
                if (message.string("type") == "assistant") blank = false
                (message.get("tool_use_result") as? JsonObject)?.string("filePath")?.let { host.fileChanged(directory.resolve(it)) }
                if (message.string("type") == "result") {
                    val failed = message.get("is_error")?.asBoolean == true
                    finishTask(if (failed) Outcome.FAILED else Outcome.DONE, message.string("result").orEmpty())
                    host.answered(this)
                }
            }
        }
    }

    private fun finishTask(outcome: Outcome, message: String) {
        val finished = task ?: return
        task = null
        ScheduleService.getInstance().finished(host.project, finished.id, sessionId, outcome, message, id)
    }

    fun toolRequest(requestId: String?): JsonObject? = toolRequests[requestId]

    fun answerTool(message: JsonObject) {
        val requestId = message.string("id") ?: return
        val request = toolRequests.remove(requestId) ?: return
        val active = session ?: return
        val input = message.get("input") as? JsonObject ?: request.getAsJsonObject("input")
        when (message.string("decision")) {
            "allow" -> active.allowTool(requestId, input)
            "always" -> active.allowTool(requestId, input, request.get("permission_suggestions") as? JsonArray)
            else -> active.denyTool(requestId, message.string("reason")?.ifBlank { null } ?: "The user declined this action.")
        }
    }

    /** Puts pictures from the clipboard into the draft of this chat. */
    fun addPictures(pictures: List<Picture>) = post("pictures", JsonArray().apply {
        for (picture in pictures) add(json {
            addProperty("type", picture.type)
            addProperty("data", picture.data)
        })
    })

    fun showPictureProblem(message: String) = post("pictureProblem", json { addProperty("text", message) })

    /** With [ended] Claude also stopped working on its answer. */
    fun showError(message: String, ended: Boolean = false) = post("error", json {
        addProperty("text", message)
        addProperty("ended", ended)
    })

    /** Makes the page switch to this tab. */
    fun show() = post("show", JsonNull.INSTANCE)

    private fun post(type: String, data: JsonElement) = host.post(this, type, data)

    private fun CompletableFuture<*>?.reportFailure() {
        this?.whenComplete { _, error -> if (error != null) showError(error.message ?: text("claudeRefused")) }
    }

    override fun dispose() {
        disposed = true
        finishTask(Outcome.STOPPED, "")
        session = null
    }

    private companion object {
        val LOG = logger<Chat>()
        const val DEFAULT_MODE = "default"
    }
}
