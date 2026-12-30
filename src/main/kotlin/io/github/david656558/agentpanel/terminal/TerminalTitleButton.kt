package io.github.david656558.agentpanel.terminal

import com.intellij.openapi.actionSystem.ActionButtonComponent
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.ActionButtonLook
import com.intellij.openapi.actionSystem.ex.CustomComponentAction
import com.intellij.openapi.actionSystem.impl.ActionButtonWithText
import com.intellij.openapi.util.IconLoader
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.GraphicsUtil
import com.intellij.util.ui.JBInsets
import com.intellij.util.ui.JBUI
import io.github.david656558.agentpanel.i18n.text
import io.github.david656558.agentpanel.settings.ClaudeSettings
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Rectangle
import javax.swing.JComponent
import javax.swing.border.Border

/** The button with the logo and a caption at the right end of the terminal's title. */
class TerminalTitleButton : OpenClaudeInTerminalAction(), CustomComponentAction {
    init {
        templatePresentation.icon = IconLoader.getIcon("/icons/logo.svg", TerminalTitleButton::class.java)
        templatePresentation.text = CAPTION
    }

    override fun update(e: AnActionEvent) {
        e.presentation.text = CAPTION
        e.presentation.description = text("newClaudeTab")
        e.presentation.isEnabledAndVisible = e.project != null && ClaudeSettings.getInstance().state.terminalButtonRight
    }

    override fun createCustomComponent(presentation: Presentation, place: String): JComponent =
        object : ActionButtonWithText(this, presentation, place, { Dimension() }) {
            // The toolbar gives every button a look and a border of its own, and that border would make this one flat.
            override fun getButtonLook() = Look
            override fun setBorder(border: Border?) = super.setBorder(JBUI.Borders.emptyRight(4))

            override fun getPreferredSize(): Dimension = super.getPreferredSize().apply { height = maxOf(height, JBUI.scale(BUTTON_HEIGHT)) }
            override fun getMargins() = JBUI.insets(0, 9)
            override fun iconTextSpace() = JBUI.scale(6)
        }

    /** Always tinted with the colour of the logo, and stronger under the mouse. The usual look has a background only then. */
    private object Look : ActionButtonLook() {
        override fun paintBackground(g: Graphics, component: JComponent, state: Int) {
            val strength = when (state) {
                ActionButtonComponent.PUSHED -> .36
                ActionButtonComponent.POPPED -> .26
                else -> .15
            }
            val rect = Rectangle(component.size)
            JBInsets.removeFrom(rect, component.insets)
            val canvas = g.create() as Graphics2D
            try {
                GraphicsUtil.setupAAPainting(canvas)
                canvas.color = ColorUtil.withAlpha(ACCENT, strength)
                val arc = JBUI.scale(ARC)
                canvas.fillRoundRect(rect.x, rect.y, rect.width, rect.height, arc, arc)
            } finally {
                canvas.dispose()
            }
        }

        override fun paintBorder(g: Graphics, component: JComponent, state: Int) = Unit
    }

    private companion object {
        const val CAPTION = "Claude"

        /** Not just HEIGHT: inside a Swing component that is a constant of ImageObserver. */
        const val BUTTON_HEIGHT = 24
        const val ARC = 10
        val ACCENT = JBColor(0xD4582A, 0xE2683A)
    }
}
