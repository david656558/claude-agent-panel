package io.github.david656558.agentpanel.terminal

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ACTION_ID = "io.github.david656558.agentpanel.OpenClaudeInTerminal"

private fun installButton(manager: ToolWindowManager) {
    val terminal = manager.getToolWindow(ClaudeTerminalLauncher.TERMINAL_TOOL_WINDOW_ID) ?: return
    val action = ActionManager.getInstance().getAction(ACTION_ID) ?: return
    terminal.setTitleActions(listOf(action))
}

/** Puts the button in the top right corner of the terminal when a project opens. */
class TerminalTitleButtonInstaller : ProjectActivity {
    override suspend fun execute(project: Project) {
        withContext(Dispatchers.EDT) { installButton(ToolWindowManager.getInstance(project)) }
    }
}

/** Puts the button back after the terminal has replaced it or has been registered again. */
class TerminalRegisteredListener(private val project: Project) : ToolWindowManagerListener {
    /** When the terminal opens for the first time, it sets title buttons of its own instead of ours. */
    override fun toolWindowShown(toolWindow: ToolWindow) {
        if (toolWindow.id == ClaudeTerminalLauncher.TERMINAL_TOOL_WINDOW_ID) installButton(ToolWindowManager.getInstance(project))
    }

    /** For example when the terminal plugin is switched on without a restart. */
    override fun toolWindowsRegistered(ids: List<String>, toolWindowManager: ToolWindowManager) {
        if (ClaudeTerminalLauncher.TERMINAL_TOOL_WINDOW_ID !in ids) return
        // The platform calls this from a background thread.
        ApplicationManager.getApplication().invokeLater({ installButton(toolWindowManager) }, project.disposed)
    }
}
