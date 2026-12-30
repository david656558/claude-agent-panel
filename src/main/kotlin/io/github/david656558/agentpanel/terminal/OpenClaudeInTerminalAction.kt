package io.github.david656558.agentpanel.terminal

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import io.github.david656558.agentpanel.i18n.text
import io.github.david656558.agentpanel.settings.ClaudeSettings
import io.github.david656558.agentpanel.settings.DEFAULT_COMMAND

/** Next to the tabs of the terminal, unless the user prefers the [TerminalTitleButton]. Always there for a shortcut. */
open class OpenClaudeInTerminalAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.text = text("newClaudeTab")
        e.presentation.isEnabledAndVisible = e.project != null && !(e.isFromActionToolbar && ClaudeSettings.getInstance().state.terminalButtonRight)
    }

    override fun actionPerformed(e: AnActionEvent) {
        ClaudeTerminalLauncher.launch(e.project ?: return, ClaudeSettings.getInstance().state.terminalCommand ?: DEFAULT_COMMAND)
    }
}
