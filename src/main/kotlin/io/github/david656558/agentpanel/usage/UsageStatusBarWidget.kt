package io.github.david656558.agentpanel.usage

import com.intellij.ide.IdeTooltip
import com.intellij.ide.IdeTooltipManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.Balloon
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.wm.CustomStatusBarWidget
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.ui.ClickListener
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.david656558.agentpanel.i18n.text
import io.github.david656558.agentpanel.settings.ClaudeSettings
import io.github.david656558.agentpanel.settings.ClaudeSettingsListener
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Point
import java.awt.event.MouseEvent
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import javax.swing.JComponent
import javax.swing.Timer

private const val WIDGET_ID = "io.github.david656558.agentpanel.usage"

class UsageStatusBarWidgetFactory : StatusBarWidgetFactory {
    override fun getId() = WIDGET_ID
    override fun getDisplayName() = "Claude Usage"
    override fun createWidget(project: Project): StatusBarWidget = UsageStatusBarWidget()
}

/** The limits in the IDE's bottom line. A click opens [UsagePopup] above it. */
class UsageStatusBarWidget : CustomStatusBarWidget {
    private val strip = UsageStrip()
    private val popup = UsagePopup(strip)

    // Only the time left changes between two answers from claude.
    private val timer = Timer(15_000) { showLatest() }

    override fun ID() = WIDGET_ID
    override fun getComponent(): JComponent = strip

    override fun install(statusBar: StatusBar) {
        val redraw = { UIUtil.invokeLaterIfNeeded(::showLatest) }
        ApplicationManager.getApplication().messageBus.connect(this).apply {
            subscribe(UsageListener.TOPIC, UsageListener { redraw() })
            subscribe(ClaudeSettingsListener.TOPIC, ClaudeSettingsListener { redraw() })
        }
        object : ClickListener() {
            override fun onClick(event: MouseEvent, clickCount: Int): Boolean {
                IdeTooltipManager.getInstance().hideCurrentNow(false)
                popup.toggle()
                return true
            }
        }.installOn(strip)
        IdeTooltipManager.getInstance().setCustomTooltip(strip, UsageTooltip(strip, popup))
        showLatest()
        UsageService.getInstance().watch(this)
        timer.start()
    }

    private fun showLatest() {
        strip.showLatest()
        popup.showLatest()
    }

    override fun dispose() {
        timer.stop()
        popup.close()
    }
}

/** Builds a fresh card every time the mouse stops over the widget. */
class UsageTooltip(private val strip: UsageStrip, private val popup: UsagePopup) : IdeTooltip(strip, Point(), null) {
    init {
        preferredPosition = Balloon.Position.above
        borderInsets = JBUI.emptyInsets()
        componentBorder = UsageCard.padding() // Replaces the border of the card.
        textBackground = UIUtil.getPanelBackground()
        borderColor = JBUI.CurrentTheme.Popup.borderColor(true)
    }

    override fun beforeShow(): Boolean {
        if (popup.isOpen) return false
        val service = UsageService.getInstance()
        tipComponent = UsageCard(service.latest, service.failed, ClaudeSettings.getInstance().state.lines)
        point = Point(strip.width / 2, 0)
        return true
    }

    override fun canBeDismissedOnTimeout() = false
}

/** For each limit: a ring or a short line filled by the used part, the percent and a short caption. */
class UsageStrip : JComponent() {
    private class Item(val limit: UsageLimit, val percent: String, val caption: String)

    private var items = emptyList<Item>()
    private var note = ""
    private var lines = false
    private var withIcon = true

    init {
        isOpaque = false
        border = JBUI.Borders.empty(0, 8)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
    }

    fun showLatest() {
        val service = UsageService.getInstance()
        val settings = ClaudeSettings.getInstance().state
        val limits = service.latest?.limits
        items = limits.orEmpty().filter {
            if (it.model != null) settings.showModels else if (it.weekly) settings.showWeek else settings.showSession
        }.map { limit ->
            val caption = limit.model ?: if (limit.weekly) text("weekSmall") else limit.resetsAt?.let { timeLeft(it) } ?: text("sessionSmall")
            Item(limit, "${limit.percent}%", if (settings.statusBarCaptions) caption else "")
        }
        note = when {
            limits == null -> if (service.failed) text("usageUnavailable") else "…"
            limits.isEmpty() -> text("noLimitsSmall")
            items.isEmpty() -> "Usage"
            else -> ""
        }
        isVisible = settings.inStatusBar
        lines = settings.lines
        withIcon = settings.statusBarIcon
        getAccessibleContext().accessibleName = "Claude Usage: " +
            limits.orEmpty().joinToString { "${it.name} ${it.percent}%" }.ifEmpty { note }
        revalidate()
        repaint()
    }

    /** A plain JComponent has none until its class creates one. */
    override fun getAccessibleContext(): AccessibleContext {
        if (accessibleContext == null) {
            accessibleContext = object : AccessibleJComponent() {
                override fun getAccessibleRole(): AccessibleRole = AccessibleRole.PUSH_BUTTON
            }
        }
        return accessibleContext
    }

    private val captionFont: Font get() = JBUI.CurrentTheme.StatusBar.font()
    private val percentFont: Font get() = JBFont.create(captionFont).asBold()
    private val meterWidth: Int get() = JBUI.scale(if (lines) 26 else 13)
    private val iconWidth: Int get() = if (withIcon) ICON.iconWidth + JBUI.scale(8) else 0

    private fun captionWidth(item: Item) = if (item.caption.isEmpty()) 0 else GAP + getFontMetrics(captionFont).stringWidth(item.caption)

    override fun getPreferredSize(): Dimension {
        val percent = getFontMetrics(percentFont)
        val caption = getFontMetrics(captionFont)
        val content = if (items.isEmpty()) caption.stringWidth(note)
        else items.sumOf { meterWidth + GAP + percent.stringWidth(it.percent) + captionWidth(it) } + ITEM_GAP * (items.size - 1)
        return Dimension(
            insets.left + iconWidth + content + insets.right,
            maxOf(caption.height, ICON.iconHeight) + insets.top + insets.bottom,
        )
    }

    override fun getMinimumSize() = preferredSize
    override fun getMaximumSize() = Dimension(preferredSize.width, Short.MAX_VALUE.toInt())

    override fun paintComponent(g: Graphics) = UsagePainting.paint(g) { g2 ->
        val top = (height - getFontMetrics(captionFont).height) / 2
        var x = insets.left
        if (withIcon) ICON.paintIcon(this, g2, x, (height - ICON.iconHeight) / 2)
        x += iconWidth
        if (items.isEmpty()) UsagePainting.text(this, g2, note, captionFont, UsagePainting.muted, x, top)
        for (item in items) {
            val size = meterWidth.toDouble()
            if (lines) {
                val line = JBUI.scale(5).toDouble()
                UsagePainting.line(g2, item.limit, x.toDouble(), (height - line) / 2, size, line)
            } else {
                UsagePainting.ring(g2, item.limit, x.toDouble(), (height - size) / 2, size, JBUIScale.scale(2.5f).toDouble())
            }
            x += meterWidth + GAP
            x += UsagePainting.text(this, g2, item.percent, percentFont, UsagePainting.text, x, top)
            if (item.caption.isNotEmpty()) UsagePainting.text(this, g2, item.caption, captionFont, UsagePainting.muted, x + GAP, top)
            x += captionWidth(item) + ITEM_GAP
        }
    }

    private companion object {
        val ICON = IconLoader.getIcon("/icons/logo.svg", UsageStrip::class.java)
        val GAP: Int get() = JBUI.scale(4)
        val ITEM_GAP: Int get() = JBUI.scale(12)
    }
}
