package io.github.david656558.agentpanel.usage

import com.intellij.icons.AllIcons
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.david656558.agentpanel.i18n.text
import io.github.david656558.agentpanel.load.LoadPart
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.time.Instant
import javax.swing.JComponent
import javax.swing.border.Border

/**
 * Shown while the mouse is over the status bar widget: every limit as a large ring or a line, and when it is reset. The
 * load of the computer stands below and changes while the card is open.
 */
class UsageCard(
    private val usage: UsageService.Usage?,
    private val failed: Boolean,
    private val lines: Boolean,
    load: List<LoadPart> = emptyList(),
    private val now: Instant = Instant.now(),
) : JComponent() {
    private val limits = usage?.limits.orEmpty()
    private val title = "Claude ${usage?.plan?.replaceFirstChar(Char::uppercase).orEmpty()}".trim()
    private val status = when {
        usage == null -> text(if (failed) "noConnection" else "loadingSmall")
        failed -> text("notUpdatedSmall", clock(usage.receivedAt))
        else -> text("updatedAtSmall", clock(usage.receivedAt))
    }
    private val note = if (usage == null || limits.isNotEmpty()) "" else text(if (usage.signedIn) "noLimits" else "signIn")
    private val notices = limits.mapNotNull { limit ->
        val name = if (limit.model != null) text("limitNameModel", limit.model) else text(if (limit.weekly) "limitNameWeek" else "limitNameSession")
        if (limit.percent >= 100) text("usedUp", name) else limit.runsOutAt(now)?.let { text("runsOut", name, moment(it, now)) }
    }

    var load: List<LoadPart> = load
        set(value) {
            field = value
            repaint()
        }

    private val normal: Font get() = JBFont.label()
    private val bold: Font get() = JBFont.label().asBold()
    private val small: Font get() = JBFont.label().lessOn(1.5f)
    private val largeNumber: Font get() = JBFont.label().biggerOn(4f).asBold()

    init {
        border = padding()
        isOpaque = false
        getAccessibleContext()?.accessibleName = title
    }

    private fun height(font: Font) = getFontMetrics(font).height
    private fun width(text: String, font: Font) = getFontMetrics(font).stringWidth(text)

    private val columnWidth: Int
        get() = limits.maxOfOrNull { limit -> maxOf(width(resetText(limit), small), width(limit.name, bold), RING) }?.plus(JBUI.scale(18)) ?: 0
    private val limitHeight: Int
        get() = if (lines) height(largeNumber) + LINE_GAP + LINE + LINE_GAP + height(small)
        else RING + JBUI.scale(8) + height(bold) + height(small) * 3

    private val loadHeight: Int
        get() = if (lines) height(bold) + LINE_GAP + LINE + LINE_GAP + height(small) else maxOf(SMALL_RING, height(bold) + height(small))

    /** As wide as with the largest numbers, so nothing moves while they change. Lines are all equally long. */
    private fun loadWidths(): List<Int> {
        val meter = if (lines) 0 else SMALL_RING + JBUI.scale(8)
        val widths = load.map { meter + maxOf(width("${it.name} 100%", bold), width(it.detail.replace(DIGIT, "8"), small)) }
        return if (lines) widths.map { widths.max() } else widths
    }

    override fun getPreferredSize(): Dimension {
        val header = width(title, bold) + JBUI.scale(24) + width(status, small)
        val content = maxOf(width(note, normal), if (lines) JBUI.scale(280) else columnWidth * limits.size)
        val notice = notices.maxOfOrNull { WARNING_ICON.iconWidth + JBUI.scale(6) + width(it, small) } ?: 0
        val rows = when {
            limits.isEmpty() -> if (usage == null) 0 else GAP + height(normal)
            lines -> (GAP + limitHeight) * limits.size
            else -> GAP + limitHeight
        }
        val bottom = (if (notices.isEmpty()) 0 else GAP * 2 + notices.size * noticeHeight) + if (load.isEmpty()) 0 else GAP * 2 + loadHeight
        val computer = if (load.isEmpty()) 0 else loadWidths().sum() + LOAD_GAP * (load.size - 1)
        return Dimension(
            insets.left + maxOf(header, content, maxOf(notice, computer)) + insets.right,
            insets.top + height(bold) + rows + bottom + insets.bottom,
        )
    }

    private val noticeHeight: Int get() = maxOf(height(small), WARNING_ICON.iconHeight) + JBUI.scale(2)

    override fun paintComponent(g: Graphics) = UsagePainting.paint(g) { g2 ->
        val left = insets.left
        val right = width - insets.right
        var y = insets.top
        UsagePainting.text(this, g2, title, bold, UsagePainting.text, left, y)
        textRight(g2, status, small, right, y + height(bold) - height(small))
        y += height(bold) + GAP
        when {
            limits.isEmpty() -> {
                UsagePainting.text(this, g2, note, normal, UsagePainting.muted, left, y)
                y += height(normal)
            }
            lines -> for ((index, limit) in limits.withIndex()) {
                if (index > 0) y += GAP
                paintLine(g2, limit, left, right, y)
                y += limitHeight
            }
            else -> {
                val column = (right - left) / limits.size
                limits.forEachIndexed { index, limit -> paintRing(g2, limit, left + column * index + column / 2, y) }
                y += limitHeight
            }
        }
        if (notices.isNotEmpty()) {
            y += GAP
            separator(g2, left, right, y)
            y += GAP
            for (notice in notices) {
                WARNING_ICON.paintIcon(this, g2, left, y + (noticeHeight - WARNING_ICON.iconHeight) / 2)
                UsagePainting.text(this, g2, notice, small, UsagePainting.text, left + WARNING_ICON.iconWidth + JBUI.scale(6), y + (noticeHeight - height(small)) / 2)
                y += noticeHeight
            }
        }
        if (load.isNotEmpty()) {
            y += GAP
            separator(g2, left, right, y)
            y += GAP
            val widths = loadWidths()
            val room = right - left - widths.sum()
            var x = left
            load.forEachIndexed { index, part ->
                // Lines share the room that is left, and between rings it becomes the gap.
                val width = if (lines) (right - left - LOAD_GAP * (load.size - 1)) / load.size else widths[index]
                paintLoad(g2, part, x, width, y)
                x += width + if (lines) LOAD_GAP else room / maxOf(1, load.size - 1)
            }
        }
    }

    private fun separator(g: Graphics2D, left: Int, right: Int, y: Int) {
        g.color = JBUI.CurrentTheme.CustomFrameDecorations.separatorForeground()
        g.fillRect(left, y, right - left, JBUI.scale(1))
    }

    private fun paintLoad(g: Graphics2D, part: LoadPart, left: Int, width: Int, top: Int) {
        val percent = "${part.percent}%"
        val color = UsagePainting.color(part)
        if (lines) {
            UsagePainting.text(this, g, part.name, small, UsagePainting.muted, left, top + height(bold) - height(small))
            UsagePainting.text(this, g, percent, bold, UsagePainting.text, left + width - width(percent, bold), top)
            val y = top + height(bold) + LINE_GAP
            UsagePainting.line(g, part.percent, color, left.toDouble(), y.toDouble(), width.toDouble(), LINE.toDouble())
            UsagePainting.text(this, g, part.detail, small, UsagePainting.muted, left, y + LINE + LINE_GAP)
            return
        }
        UsagePainting.ring(g, part.percent, color, left.toDouble(), top + (loadHeight - SMALL_RING) / 2.0, SMALL_RING.toDouble(), JBUI.scale(4).toDouble())
        val x = left + SMALL_RING + JBUI.scale(8)
        val name = UsagePainting.text(this, g, part.name, bold, UsagePainting.text, x, top)
        UsagePainting.text(this, g, percent, bold, UsagePainting.text, x + name + JBUI.scale(5), top)
        UsagePainting.text(this, g, part.detail, small, UsagePainting.muted, x, top + height(bold))
    }

    private fun paintRing(g: Graphics2D, limit: UsageLimit, center: Int, top: Int) {
        UsagePainting.ring(g, limit.percent, UsagePainting.color(limit), center - RING / 2.0, top.toDouble(), RING.toDouble(), JBUI.scale(6).toDouble())
        textCentered(g, "${limit.percent}%", largeNumber, UsagePainting.text, center, top + (RING - height(largeNumber)) / 2)
        var y = top + RING + JBUI.scale(8)
        textCentered(g, limit.name, bold, UsagePainting.text, center, y)
        y += height(bold)
        textCentered(g, limit.scope, small, UsagePainting.muted, center, y)
        y += height(small)
        if (limit.resetsAt == null) return
        textCentered(g, text("in", timeLeft(limit.resetsAt, now)), small, UsagePainting.text, center, y)
        textCentered(g, resetText(limit), small, UsagePainting.muted, center, y + height(small))
    }

    private fun paintLine(g: Graphics2D, limit: UsageLimit, left: Int, right: Int, top: Int) {
        val baseline = top + height(largeNumber)
        val name = UsagePainting.text(this, g, limit.name, bold, UsagePainting.text, left, baseline - height(bold))
        UsagePainting.text(this, g, limit.scope, small, UsagePainting.muted, left + name + JBUI.scale(6), baseline - height(small) - JBUI.scale(1))
        val percent = "${limit.percent}%"
        UsagePainting.text(this, g, percent, largeNumber, UsagePainting.text, right - width(percent, largeNumber), top)
        UsagePainting.line(g, limit.percent, UsagePainting.color(limit), left.toDouble(), (baseline + LINE_GAP).toDouble(), (right - left).toDouble(), LINE.toDouble())
        if (limit.resetsAt == null) return
        val y = baseline + LINE_GAP + LINE + LINE_GAP
        UsagePainting.text(this, g, text("resets", resetText(limit)), small, UsagePainting.muted, left, y)
        textRight(g, text("in", timeLeft(limit.resetsAt, now)), small, right, y)
    }

    private fun resetText(limit: UsageLimit) = limit.resetsAt?.let { moment(it, now) }.orEmpty()

    private fun textCentered(g: Graphics2D, text: String, font: Font, color: Color, center: Int, y: Int) {
        UsagePainting.text(this, g, text, font, color, center - width(text, font) / 2, y)
    }

    private fun textRight(g: Graphics2D, text: String, font: Font, right: Int, y: Int) {
        UsagePainting.text(this, g, text, font, UsagePainting.muted, right - width(text, font), y)
    }

    companion object {
        fun padding(): Border = JBUI.Borders.empty(14, 16)

        private val WARNING_ICON = AllIcons.General.Warning
        private val RING: Int get() = JBUI.scale(64)
        private val SMALL_RING: Int get() = JBUI.scale(28)
        private val GAP: Int get() = JBUI.scale(12)
        private val LOAD_GAP: Int get() = JBUI.scale(16)
        private val DIGIT = Regex("\\d")
        private val LINE: Int get() = JBUI.scale(6)
        private val LINE_GAP: Int get() = JBUI.scale(4)
    }
}
