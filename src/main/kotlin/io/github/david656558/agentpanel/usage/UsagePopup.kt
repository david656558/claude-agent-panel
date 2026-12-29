package io.github.david656558.agentpanel.usage

import com.intellij.icons.AllIcons
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.awt.RelativePoint
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.david656558.agentpanel.i18n.text
import io.github.david656558.agentpanel.load.LoadService
import io.github.david656558.agentpanel.settings.ClaudeSettings
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Point
import javax.swing.JButton
import javax.swing.JPanel

/** Opened by a click on the status bar widget: the hover card that stays, with a button that asks for new numbers. */
class UsagePopup(private val strip: UsageStrip) {
    private var popup: JBPopup? = null

    // Made anew for each opening: a component that is not on screen misses a change of the theme.
    private var content = JPanel()
    private var button = JButton()
    var card: UsageCard? = null
        private set
    private var closedAt = 0L

    val isOpen: Boolean get() = popup != null

    /** Opens the popup, or closes it when it is open. */
    fun toggle() {
        // Pressing the mouse outside has just closed the popup, and this is the end of the same click.
        if (System.nanoTime() - closedAt < CLICK_NANOS) return
        popup?.let { return it.cancel() }
        button = JButton().apply {
            addActionListener {
                UsageService.getInstance().refresh()
                showLatest()
            }
        }
        content = JPanel(BorderLayout()).apply {
            background = UIUtil.getPanelBackground()
            add(JPanel(BorderLayout()).apply {
                isOpaque = false
                border = JBUI.Borders.empty(0, 13, 13, 13)
                add(button)
            }, BorderLayout.SOUTH)
        }
        card = null
        val opened = JBPopupFactory.getInstance().createComponentPopupBuilder(content, button)
            .setRequestFocus(true)
            .setCancelOnClickOutside(true)
            .setCancelOnWindowDeactivation(true)
            .addListener(object : JBPopupListener {
                override fun onClosed(event: LightweightWindowEvent) {
                    popup = null
                    card = null
                    closedAt = System.nanoTime()
                }
            })
            .createPopup()
        popup = opened
        showLatest()
        opened.show(RelativePoint(strip, position(content.preferredSize)))
    }

    fun close() {
        popup?.cancel()
    }

    fun showLatest() {
        val popup = popup ?: return
        val service = UsageService.getInstance()
        button.icon = if (service.refreshing) WAITING else AllIcons.Actions.Refresh
        button.text = text(if (service.refreshing) "refreshing" else "refresh")
        card?.let(content::remove)
        card = UsageCard(service.latest, service.failed, ClaudeSettings.getInstance().state.lines, LoadService.getInstance().parts).also { content.add(it, BorderLayout.CENTER) }
        content.revalidate()
        content.repaint()
        val size = content.preferredSize
        if (popup.isVisible && size != content.size) {
            popup.size = size
            popup.setLocation(RelativePoint(strip, position(size)).screenPoint)
            popup.moveToFitScreen()
        }
    }

    /** Above the middle of the strip. */
    private fun position(size: Dimension) = Point((strip.width - size.width) / 2, -size.height - JBUI.scale(6))

    private companion object {
        const val CLICK_NANOS = 300_000_000L
        val WAITING = AnimatedIcon.Default()
    }
}
