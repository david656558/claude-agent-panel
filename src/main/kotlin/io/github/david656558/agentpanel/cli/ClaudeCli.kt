package io.github.david656558.agentpanel.cli

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.EnvironmentUtil
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

/** Finds the user's installed `claude` and its data folder. */
object ClaudeCli {
    val configDir: Path
        get() = EnvironmentUtil.getValue("CLAUDE_CONFIG_DIR")?.takeIf { it.isNotBlank() }?.let(Path::of)
            ?: home.resolve(".claude")

    private val home: Path get() = Path.of(System.getProperty("user.home"))

    fun findExecutable(): Path? =
        candidates(EnvironmentUtil.getValue("PATH").orEmpty(), home, SystemInfo.isWindows).firstOrNull(Files::isExecutable)

    internal fun candidates(path: String, home: Path, windows: Boolean): List<Path> {
        // An IDE started from the desktop may not have the shell's PATH.
        val usual = listOf(".local/bin", ".claude/local").map(home::resolve) +
            if (windows) emptyList() else listOf("/opt/homebrew/bin", "/usr/local/bin").map(Path::of)
        // On Windows npm also installs a "claude" without an ending, which is a script for Unix shells.
        val names = if (windows) listOf("claude.exe", "claude.cmd") else listOf("claude")
        return (path.split(if (windows) ';' else ':').mapNotNull(::folder) + usual).flatMap { folder -> names.map(folder::resolve) }
    }

    private fun folder(path: String): Path? = try {
        path.trim().trim('"').takeIf { it.isNotEmpty() }?.let(Path::of)
    } catch (_: InvalidPathException) {
        null
    }

    fun commandLine(workingDirectory: Path, arguments: List<String>): GeneralCommandLine {
        val executable = findExecutable() ?: throw ClaudeNotFoundException()
        return GeneralCommandLine(listOf(executable.toString()) + arguments)
            .withWorkingDirectory(workingDirectory)
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
            .withCharset(Charsets.UTF_8)
    }
}

class ClaudeNotFoundException : Exception("The claude command was not found")
