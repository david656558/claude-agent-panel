package io.github.david656558.agentpanel.panel

import com.intellij.openapi.components.Service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.components.JBLabel
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.jcef.JBCefApp
import io.github.david656558.agentpanel.i18n.text

const val CLAUDE_TOOL_WINDOW_ID = "Claude Agent Panel"

/** Lets actions reach the open panel. */
@Service(Service.Level.PROJECT)
class ClaudePanelHolder {
    var panel: ClaudePanel? = null
}

/**
 * The panel of [project], created if it has not been opened yet; null when the IDE has no browser for it.
 * It keeps messages until its page is ready. Call it on the UI thread.
 */
fun findClaudePanel(project: Project): ClaudePanel? {
    val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(CLAUDE_TOOL_WINDOW_ID) ?: return null
    // Asking for the contents creates them.
    return if (toolWindow.contentManager.contentCount > 0) project.getService(ClaudePanelHolder::class.java).panel else null
}

/** Shows the panel and passes it to [action]. Call it on the UI thread. */
fun openClaudePanel(project: Project, action: (ClaudePanel) -> Unit) {
    ToolWindowManager.getInstance(project).getToolWindow(CLAUDE_TOOL_WINDOW_ID)?.activate(null)
    findClaudePanel(project)?.let(action)
}

class ClaudeToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val contents = ContentFactory.getInstance()
        if (!hasBrowser()) {
            val message = JBLabel(text("noBrowser"))
            toolWindow.contentManager.addContent(contents.createContent(message, null, false))
            return
        }
        val panel = ClaudePanel(project)
        project.getService(ClaudePanelHolder::class.java).panel = panel
        val content = contents.createContent(panel.component, null, false)
        content.setDisposer(panel)
        toolWindow.contentManager.addContent(content)
    }

    /** In newer IDEs the browser is a plugin. When that is switched off, even its classes are missing. */
    private fun hasBrowser() = try {
        JBCefApp.isSupported()
    } catch (_: NoClassDefFoundError) {
        false
    }
}
