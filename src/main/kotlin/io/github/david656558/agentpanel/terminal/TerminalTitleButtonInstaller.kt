package io.github.david656558.agentpanel.terminal

import com.intellij.ide.ActivityTracker
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import io.github.david656558.agentpanel.settings.ClaudeSettings
import io.github.david656558.agentpanel.settings.ClaudeSettingsListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only when it is wanted: the terminal loses the title buttons it has set itself. */
private fun installButton(manager: ToolWindowManager) {
    if (!ClaudeSettings.getInstance().state.terminalButtonRight) return
    val terminal = manager.getToolWindow(ClaudeTerminalLauncher.TERMINAL_TOOL_WINDOW_ID) ?: return
    terminal.setTitleActions(listOf(TerminalTitleButton()))
}

/** Puts the [TerminalTitleButton] in the top right corner of the terminal when a project opens. */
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

/** Moves the button as soon as the user picks another place for it. */
class TerminalButtonMover : ClaudeSettingsListener {
    override fun settingsChanged() = ApplicationManager.getApplication().invokeLater {
        ProjectManager.getInstance().openProjects.forEach { installButton(ToolWindowManager.getInstance(it)) }
        // Toolbars look at their buttons again only after something has happened in the IDE.
        ActivityTracker.getInstance().inc()
    }
}
