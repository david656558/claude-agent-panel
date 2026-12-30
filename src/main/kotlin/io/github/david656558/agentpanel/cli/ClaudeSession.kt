package io.github.david656558.agentpanel.cli

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.logger
import io.github.david656558.agentpanel.worktree.Place
import java.io.IOException
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * One running `claude` process that exchanges JSON lines over stdin and stdout.
 * Listener methods are called on a background thread.
 */
class ClaudeSession(
    workingDirectory: Path,
    options: Options,
    private val listener: Listener,
) : Disposable {
    data class Options(
        val resume: String? = null,
        val model: String? = null,
        val permissionMode: String? = null,
        /** The worktree to work in. Claude creates it when there is none with this name. */
        val worktree: String? = null,
        val base: Place.Base = Place.Base.HEAD,
        /** Continues a copy of [resume] and leaves the chat itself where it is. */
        val fork: Boolean = false,
        /** The last message of [resume] that Claude still knows. Without it that is the newest one. */
        val upTo: String? = null,
        /** The id for a new chat or a copy. Without it claude makes one up. */
        val sessionId: String? = null,
        /** The name for a new chat or a copy. Without it claude finds one. */
        val name: String? = null,
        /** Claude tells what it thinks about. Otherwise many models leave that empty. */
        val showThinking: Boolean = false,
        /** Only for [usage]: starts without plugins, hooks and MCP servers and saves no session. */
        val usageOnly: Boolean = false,
    )

    interface Listener {
        fun onMessage(message: JsonObject)
        fun onExit(exitCode: Int, errorOutput: String)
    }

    private val process = ClaudeCli.commandLine(workingDirectory, arguments(options)).createProcess()
    private val input = process.outputStream.bufferedWriter(Charsets.UTF_8)
    private val pending = ConcurrentHashMap<String, CompletableFuture<JsonObject>>()

    @Volatile
    private var disposed = false

    init {
        val errors = StringBuilder()
        val errorReader = thread(name = "claude-stderr", isDaemon = true) {
            readLines(process.errorStream.bufferedReader(Charsets.UTF_8)) {
                errors.appendLine(it)
                if (errors.length > MAX_ERROR_CHARS) errors.delete(0, errors.length - MAX_ERROR_CHARS)
            }
        }
        val _ = thread(name = "claude-stdout", isDaemon = true) {
            readLines(process.inputStream.bufferedReader(Charsets.UTF_8), ::handleLine)
            val exitCode = process.waitFor()
            errorReader.join(1_000)
            pending.values.forEach { it.completeExceptionally(IOException("claude exited with code $exitCode")) }
            pending.clear()
            if (!disposed) listener.onExit(exitCode, errors.toString().trim())
        }
    }

    val pid: Long get() = process.pid()

    /** With [suggestions] a `prompt_suggestion` follows every answer: what the user may want to say next. */
    fun initialize(suggestions: Boolean = false): CompletableFuture<JsonObject> =
        request("initialize") { if (suggestions) addProperty("promptSuggestions", true) }

    fun usage(): CompletableFuture<JsonObject> = request("get_usage")

    /** Claude goes on with the prompts that are still waiting, if there are any. */
    fun interrupt(): CompletableFuture<JsonObject> = request("interrupt")

    /** Makes Claude take the waiting prompts at once. It only stops what cannot go on in the background. */
    fun sendWaiting(): CompletableFuture<JsonObject> = request("interrupt") { addProperty("send_now", true) }

    /** Takes back a prompt that is still waiting. Claude reports it as cancelled, unless it has just begun with it. */
    fun takeBack(promptId: String): CompletableFuture<JsonObject> =
        request("cancel_async_message") { addProperty("message_uuid", promptId) }

    fun setModel(model: String): CompletableFuture<JsonObject> = request("set_model") { addProperty("model", model) }
    fun setPermissionMode(mode: String): CompletableFuture<JsonObject> =
        request("set_permission_mode") { addProperty("mode", mode) }

    /** The answer names the address of the chat on claude.ai. */
    fun remoteControl(enabled: Boolean): CompletableFuture<JsonObject> =
        request("remote_control") { addProperty("enabled", enabled) }

    /**
     * While Claude works, the prompt waits until the running tools have finished. `command_lifecycle` messages tell what
     * becomes of it. Claude looks for a skill in the last part of a prompt, so the text follows the pictures.
     */
    fun sendPrompt(prompt: Prompt) = send(json {
        addProperty("type", "user")
        addProperty("uuid", prompt.id)
        add("message", json {
            addProperty("role", "user")
            if (prompt.pictures.isEmpty()) addProperty("content", prompt.text)
            else add("content", JsonArray().apply {
                prompt.pictures.forEach { add(it.toBlock()) }
                if (prompt.text.isNotBlank()) add(json {
                    addProperty("type", "text")
                    addProperty("text", prompt.text)
                })
            })
        })
    })

    /** [rules] are the permission suggestions to remember, so Claude does not ask again. */
    fun allowTool(requestId: String, toolInput: JsonObject, rules: JsonArray? = null) = respond(requestId, json {
        addProperty("behavior", "allow")
        add("updatedInput", toolInput)
        rules?.let { add("updatedPermissions", it) }
    })

    fun denyTool(requestId: String, reason: String) = respond(requestId, json {
        addProperty("behavior", "deny")
        addProperty("message", reason)
    })

    /** Claude waits for an answer to every request, including kinds this plugin does not know. */
    fun rejectRequest(requestId: String, reason: String) = send(json {
        addProperty("type", "control_response")
        add("response", json {
            addProperty("subtype", "error")
            addProperty("request_id", requestId)
            addProperty("error", reason)
        })
    })

    private fun respond(requestId: String, answer: JsonObject) = send(json {
        addProperty("type", "control_response")
        add("response", json {
            addProperty("subtype", "success")
            addProperty("request_id", requestId)
            add("response", answer)
        })
    })

    private fun request(subtype: String, fill: JsonObject.() -> Unit = {}): CompletableFuture<JsonObject> {
        val id = UUID.randomUUID().toString()
        val result = CompletableFuture<JsonObject>()
        pending[id] = result
        try {
            send(json {
                addProperty("type", "control_request")
                addProperty("request_id", id)
                add("request", json {
                    addProperty("subtype", subtype)
                    fill()
                })
            })
        } catch (e: IOException) {
            pending.remove(id)
            result.completeExceptionally(e)
        }
        return result
    }

    private fun send(message: JsonObject) = synchronized(input) {
        input.write(message.toString())
        input.write("\n")
        input.flush()
    }

    private fun handleLine(line: String) {
        if (line.isBlank()) return
        val message = try {
            JsonParser.parseString(line).asJsonObject
        } catch (e: RuntimeException) {
            LOG.warn("Skipped a line from claude that is not a JSON object", e)
            return
        }
        if (message.string("type") == "control_response") completeRequest(message.getAsJsonObject("response"))
        else listener.onMessage(message)
    }

    private fun completeRequest(response: JsonObject) {
        val result = pending.remove(response.string("request_id")) ?: return
        if (response.string("subtype") == "success") {
            result.complete(response.get("response") as? JsonObject ?: JsonObject())
        } else {
            result.completeExceptionally(IOException(response.string("error") ?: "claude rejected the request"))
        }
    }

    private fun readLines(reader: java.io.BufferedReader, handle: (String) -> Unit) {
        try {
            reader.forEachLine(handle)
        } catch (e: IOException) {
            if (!disposed) LOG.warn("Lost the connection to claude", e)
        }
    }

    override fun dispose() {
        disposed = true
        process.destroy()
    }

    /** Waits until a disposed claude has written its files for the last time. */
    fun awaitExit() {
        if (!process.waitFor(EXIT_SECONDS, TimeUnit.SECONDS)) process.destroyForcibly().waitFor()
    }

    internal companion object {
        private val LOG = logger<ClaudeSession>()
        private const val MAX_ERROR_CHARS = 4_000
        private const val EXIT_SECONDS = 5L

        /**
         * Whether the answer to `initialize` names an account, an API key or another provider. Older versions of claude
         * say nothing about it and count as signed in.
         */
        fun isSignedIn(info: JsonObject): Boolean {
            val account = info.get("account") as? JsonObject ?: return true
            return account.string("tokenSource") != "none" || account.string("apiKeySource") != null
        }

        fun arguments(options: Options) = buildList {
            addAll(listOf("-p", "--verbose", "--include-partial-messages"))
            addAll(listOf("--input-format", "stream-json", "--output-format", "stream-json"))
            addAll(listOf("--permission-prompt-tool", "stdio"))
            if (options.usageOnly) addAll(listOf("--safe-mode", "--no-session-persistence"))
            options.resume?.let { addAll(listOf("--resume", it)) }
            if (options.fork) add("--fork-session")
            options.upTo?.let { addAll(listOf("--resume-session-at", it)) }
            options.sessionId?.let { addAll(listOf("--session-id", it)) }
            options.name?.let { addAll(listOf("--name", it)) }
            options.worktree?.let { addAll(listOf("--worktree", it)) }
            val settings = json {
                // Always said, because otherwise claude may set an existing worktree back to the main branch of the server.
                if (options.worktree != null) add("worktree", json { addProperty("baseRef", options.base.name.lowercase()) })
                if (options.showThinking) addProperty("showThinkingSummaries", true)
            }
            if (settings.size() > 0) addAll(listOf("--settings", settings.toString()))
            options.model?.let { addAll(listOf("--model", it)) }
            options.permissionMode?.let { addAll(listOf("--permission-mode", it)) }
        }
    }
}

internal fun json(fill: JsonObject.() -> Unit) = JsonObject().apply(fill)

internal fun JsonObject.string(name: String): String? =
    get(name)?.takeIf { it.isJsonPrimitive }?.asString
