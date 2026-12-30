package io.github.david656558.agentpanel.terminal

import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.wm.ToolWindowManager
import org.jetbrains.plugins.terminal.TerminalToolWindowManager

/**
 * Opens a terminal tab and runs Claude in it.
 *
 * The only place that touches the terminal tab API, which JetBrains has replaced and still marks experimental,
 * so if an IDE update changes it, this is the file to fix.
 */
object ClaudeTerminalLauncher {
    const val TERMINAL_TOOL_WINDOW_ID = "Terminal"

    /** 2025.3. */
    private const val BUILD_WITH_TABS_MANAGER = 253

    /** Must be called on the EDT. */
    fun launch(
        project: Project,
        command: String,
        tabName: String = "Claude",
        directory: String? = project.guessProjectDir()?.path ?: project.basePath,
    ) {
        ToolWindowManager.getInstance(project).getToolWindow(TERMINAL_TOOL_WINDOW_ID)?.activate(null)

        // Typed into the user's own shell, so their PATH and aliases apply
        // and the tab stays usable after Claude exits.
        val tabs = tabsManager()
        if (tabs != null) launch(tabs, project, command, tabName, directory)
        else TerminalToolWindowManager.getInstance(project).createShellWidget(directory, tabName, true, true).sendCommandToExecute(command)
    }

    /**
     * The API of newer IDEs, where the one above opens the classic terminal. Called by name, because the plugin is built
     * against an IDE that does not have it yet.
     */
    private fun launch(manager: Class<*>, project: Project, command: String, tabName: String, directory: String?) {
        Target(manager, null).call("getInstance", project)
            .call("createTabBuilder")
            .call("workingDirectory", directory)
            .call("tabName", tabName)
            .call("requestFocus", true)
            .call("createTab")
            .call("getView")
            .call("createSendTextBuilder")
            .call("shouldExecute")
            .call("send", command)
    }

    private fun tabsManager(): Class<*>? {
        // 2025.2 already has a place for this class but not the class, and asking for it there is an error.
        if (ApplicationInfo.getInstance().build.baselineVersion < BUILD_WITH_TABS_MANAGER) return null
        return try {
            Class.forName("com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager", true, javaClass.classLoader)
        } catch (_: ClassNotFoundException) {
            null
        }
    }

    /** Methods are looked up in the declared [type]: the class of the [value] itself may be hidden. */
    private class Target(private val type: Class<*>, private val value: Any?) {
        fun call(name: String, vararg arguments: Any?): Target {
            val method = type.methods.first { it.name == name && it.parameterCount == arguments.size }
            return Target(method.returnType, method.invoke(value, *arguments))
        }
    }
}
