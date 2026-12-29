package io.github.david656558.agentpanel.panel

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.vfs.VfsUtilCore
import io.github.david656558.agentpanel.i18n.text

/** Puts a reference such as `@app/models/user.rb#L10-20` into the chat input. */
class AddSelectionAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.text = text("addSelection")
        e.presentation.isEnabledAndVisible = e.project != null &&
            e.getData(CommonDataKeys.EDITOR) != null && e.getData(CommonDataKeys.VIRTUAL_FILE)?.isInLocalFileSystem == true
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR) ?: return
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
        val path = project.guessProjectDir()?.let { VfsUtilCore.getRelativePath(file, it) } ?: file.path
        val selection = editor.selectionModel
        val lines = if (selection.hasSelection()) {
            val first = editor.document.getLineNumber(selection.selectionStart) + 1
            val last = editor.document.getLineNumber(maxOf(selection.selectionStart, selection.selectionEnd - 1)) + 1
            if (first == last) "#L$first" else "#L$first-$last"
        } else ""
        openClaudePanel(project) { it.insertText("@$path$lines ") }
    }
}
