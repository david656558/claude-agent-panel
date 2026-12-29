package io.github.david656558.agentpanel.worktree

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Runs the user's git. Call it on a background thread. */
internal object Git {
    class Answer(val exitCode: Int, val bytes: ByteArray, val error: String) {
        val ok get() = exitCode == 0
        val text: String get() = bytes.toString(Charsets.UTF_8).trimEnd()
    }

    private const val SECONDS = 60L

    fun run(directory: Path, vararg arguments: String): Answer {
        val process = try {
            GeneralCommandLine(listOf("git", "-c", "core.quotepath=false") + arguments)
                .withWorkingDirectory(directory)
                .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
                // Looking at the state must not get in the way of a git that Claude or the user runs at the same time.
                .withEnvironment(mapOf("GIT_OPTIONAL_LOCKS" to "0", "GIT_TERMINAL_PROMPT" to "0", "LC_ALL" to "C"))
                .createProcess()
        } catch (e: ExecutionException) {
            throw IOException(e.message, e)
        }
        process.outputStream.close()
        var error = ""
        val errors = thread(name = "git-stderr", isDaemon = true) { error = process.errorStream.readAllBytes().toString(Charsets.UTF_8) }
        val guard = thread(name = "git-timeout", isDaemon = true) { if (!process.waitFor(SECONDS, TimeUnit.SECONDS)) process.destroyForcibly() }
        val output = process.inputStream.readAllBytes()
        val exitCode = process.waitFor()
        errors.join()
        guard.join()
        return Answer(exitCode, output, error.trim())
    }

    /** The output of a command that has to work. */
    fun ask(directory: Path, vararg arguments: String): String {
        val answer = run(directory, *arguments)
        if (!answer.ok) throw IOException(answer.error.ifEmpty { "git ${arguments.first()} failed" })
        return answer.text
    }
}
