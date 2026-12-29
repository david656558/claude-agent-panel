package io.github.david656558.agentpanel.terminal

import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager

/**
 * Opens a terminal tab and runs Claude in it.
 *
 * The only place that touches the terminal tab API: JetBrains still marks it experimental,
 * so if an IDE update changes it, this is the file to fix.
 */
object ClaudeTerminalLauncher {
    const val TERMINAL_TOOL_WINDOW_ID = "Terminal"

    /** Must be called on the EDT. */
    fun launch(
        project: Project,
        command: String,
        tabName: String = "Claude",
        directory: String? = project.guessProjectDir()?.path ?: project.basePath,
    ) {
        ToolWindowManager.getInstance(project).getToolWindow(TERMINAL_TOOL_WINDOW_ID)?.activate(null)

        val tab = TerminalToolWindowTabsManager.getInstance(project)
            .createTabBuilder()
            .workingDirectory(directory)
            .tabName(tabName)
            .requestFocus(true)
            .createTab()

        // Typed into the user's own shell, so their PATH and aliases apply
        // and the tab stays usable after Claude exits.
        tab.view.createSendTextBuilder().shouldExecute().send(command)
    }
}
