package io.github.david656558.agentpanel.terminal

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.project.DumbAwareAction
import io.github.david656558.agentpanel.settings.ClaudeSettings
import io.github.david656558.agentpanel.settings.DEFAULT_COMMAND

class OpenClaudeInTerminalAction : DumbAwareAction() {
    init {
        templatePresentation.putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true)
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        ClaudeTerminalLauncher.launch(e.project ?: return, ClaudeSettings.getInstance().state.terminalCommand ?: DEFAULT_COMMAND)
    }
}
