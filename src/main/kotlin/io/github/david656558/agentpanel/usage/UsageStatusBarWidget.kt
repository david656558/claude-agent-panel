package io.github.david656558.agentpanel.usage

import com.intellij.ide.IdeTooltip
import com.intellij.ide.IdeTooltipManager
import com.intellij.openapi.components.service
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
import io.github.david656558.agentpanel.load.LoadListener
import io.github.david656558.agentpanel.load.LoadPart
import io.github.david656558.agentpanel.load.LoadService
import io.github.david656558.agentpanel.settings.ClaudeSettings
import io.github.david656558.agentpanel.settings.ClaudeSettingsListener
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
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

/** The limits and the load of the computer in the IDE's bottom line. A click opens [UsagePopup] above it. */
class UsageStatusBarWidget : CustomStatusBarWidget {
    private val strip = UsageStrip()
    private val popup = UsagePopup(strip)
    private val tooltip = UsageTooltip(strip, popup)

    // Only the time left changes between two answers from claude.
    private val timer = Timer(15_000) { showLatest() }

    override fun ID() = WIDGET_ID
    override fun getComponent(): JComponent = strip

    override fun install(statusBar: StatusBar) {
        val redraw = { UIUtil.invokeLaterIfNeeded(::showLatest) }
        ApplicationManager.getApplication().messageBus.connect(this).apply {
            subscribe(UsageListener.TOPIC, UsageListener { redraw() })
            subscribe(ClaudeSettingsListener.TOPIC, ClaudeSettingsListener { redraw() })
            subscribe(LoadListener.TOPIC, LoadListener { UIUtil.invokeLaterIfNeeded(::showLoad) })
        }
        object : ClickListener() {
            override fun onClick(event: MouseEvent, clickCount: Int): Boolean {
                service<IdeTooltipManager>().hideCurrentNow(false)
                popup.toggle()
                return true
            }
        }.installOn(strip)
        service<IdeTooltipManager>().setCustomTooltip(strip, tooltip)
        showLatest()
        UsageService.getInstance().watch(this)
        // Also when the strip shows no load: the card needs numbers as soon as it opens.
        LoadService.getInstance().watch(this) { strip.isShowing }
        timer.start()
    }

    private fun showLatest() {
        strip.showLatest()
        popup.showLatest()
    }

    /** Only the numbers change, many times a minute. */
    private fun showLoad() {
        val parts = LoadService.getInstance().parts
        strip.load = parts
        tooltip.card?.load = parts
        popup.card?.load = parts
    }

    override fun dispose() {
        timer.stop()
        popup.close()
    }
}

/** Builds a fresh card every time the mouse stops over the widget. */
class UsageTooltip(private val strip: UsageStrip, private val popup: UsagePopup) : IdeTooltip(strip, Point(), null) {
    var card: UsageCard? = null
        private set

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
        tipComponent = UsageCard(service.latest, service.failed, ClaudeSettings.getInstance().state.lines, LoadService.getInstance().parts).also { card = it }
        point = Point(strip.width / 2, 0)
        return true
    }

    override fun canBeDismissedOnTimeout() = false
}

/** For each limit: a ring or a short line filled by the used part, the percent and a short caption. The computer follows. */
class UsageStrip : JComponent() {
    private class Item(val percent: Int, val color: Color, val caption: String) {
        val number = "$percent%"
    }

    private var items = emptyList<Item>()

    /** Keeps only what the user picked for the strip. */
    var load: List<LoadPart> = emptyList()
        set(value) {
            val before = preferredSize
            field = value.filter { it.picked }
            if (preferredSize != before) revalidate()
            repaint()
        }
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
        val usage = service.latest
        val limits = usage?.limits
        items = limits.orEmpty().filter {
            if (it.model != null) settings.showModels else if (it.weekly) settings.showWeek else settings.showSession
        }.map { limit ->
            val caption = limit.model ?: if (limit.weekly) text("weekSmall") else limit.resetsAt?.let { timeLeft(it) } ?: text("sessionSmall")
            Item(limit.percent, UsagePainting.color(limit), if (settings.statusBarCaptions) caption else "")
        }
        note = when {
            limits == null -> if (service.failed) text("usageUnavailable") else "…"
            limits.isEmpty() -> text(if (usage.signedIn) "noLimitsSmall" else "signInSmall")
            items.isEmpty() -> "Usage"
            else -> ""
        }
        isVisible = settings.inStatusBar
        load = LoadService.getInstance().parts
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
    private fun width(item: Item, number: Int = getFontMetrics(percentFont).stringWidth(item.number)) = meterWidth + GAP + number + captionWidth(item)

    /** The numbers of the computer change all the time, so they keep room for two digits and do not push each other. */
    private fun loadNumberWidth(item: Item) = getFontMetrics(percentFont).run { maxOf(stringWidth(item.number), stringWidth("88%")) }

    /** Without its name such a number would say nothing. */
    private val loadItems get() = load.map { Item(it.percent, UsagePainting.color(it), it.name) }

    override fun getPreferredSize(): Dimension {
        val caption = getFontMetrics(captionFont)
        val limits = if (items.isEmpty()) caption.stringWidth(note) else items.sumOf { width(it) } + ITEM_GAP * (items.size - 1)
        val computer = loadItems.sumOf { ITEM_GAP + width(it, loadNumberWidth(it)) }
        val content = limits + if (computer > 0) ITEM_GAP + computer else 0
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
        if (items.isEmpty()) x += UsagePainting.text(this, g2, note, captionFont, UsagePainting.muted, x, top) + ITEM_GAP
        for (item in items) {
            paint(g2, item, x, top)
            x += width(item) + ITEM_GAP
        }
        if (load.isEmpty()) return@paint
        g2.color = JBUI.CurrentTheme.CustomFrameDecorations.separatorForeground()
        val line = JBUI.scale(12)
        g2.fillRect(x, (height - line) / 2, JBUI.scale(1), line)
        x += ITEM_GAP
        for (item in loadItems) {
            paint(g2, item, x, top)
            x += width(item, loadNumberWidth(item)) + ITEM_GAP
        }
    }

    private fun paint(g: Graphics2D, item: Item, left: Int, top: Int) {
        val size = meterWidth.toDouble()
        if (lines) {
            val line = JBUI.scale(5).toDouble()
            UsagePainting.line(g, item.percent, item.color, left.toDouble(), (height - line) / 2, size, line)
        } else {
            UsagePainting.ring(g, item.percent, item.color, left.toDouble(), (height - size) / 2, size, JBUIScale.scale(2.5f).toDouble())
        }
        val x = left + meterWidth + GAP
        val number = UsagePainting.text(this, g, item.number, percentFont, UsagePainting.text, x, top)
        if (item.caption.isNotEmpty()) UsagePainting.text(this, g, item.caption, captionFont, UsagePainting.muted, x + number + GAP, top)
    }

    private companion object {
        val ICON = IconLoader.getIcon("/icons/logo.svg", UsageStrip::class.java)
        val GAP: Int get() = JBUI.scale(4)
        val ITEM_GAP: Int get() = JBUI.scale(12)
    }
}
