package io.github.david656558.agentpanel.usage

import com.intellij.ui.JBColor
import com.intellij.util.ui.GraphicsUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.david656558.agentpanel.load.LoadPart
import io.github.david656558.agentpanel.settings.ClaudeSettings
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.geom.Arc2D
import java.awt.geom.Ellipse2D
import java.awt.geom.RoundRectangle2D
import javax.swing.JComponent

/** Drawing shared by the status bar and its card. */
internal object UsagePainting {
    val text: Color get() = UIUtil.getLabelForeground()
    val muted: Color get() = JBUI.CurrentTheme.StatusBar.Widget.FOREGROUND

    // The same colours as in the panel (panel.css).
    private val NORMAL = JBColor(0x0071E3, 0x3D9BFF)
    private val WARNING = JBColor(0xCF7000, 0xFFAB2E)
    private val CRITICAL = JBColor(0xD70015, 0xFF5A50)
    private val CALM = JBColor(0x6C707E, 0xA8ADBD)

    fun color(limit: UsageLimit): Color {
        val settings = ClaudeSettings.getInstance().state
        return if (limit.percent >= settings.criticalPercent) CRITICAL else if (limit.percent >= settings.warningPercent) WARNING else NORMAL
    }

    /** Grey as long as the computer keeps up, so the limits stand out. */
    fun color(part: LoadPart): Color = when (part.level) {
        LoadPart.Level.NORMAL -> CALM
        LoadPart.Level.WARNING -> WARNING
        LoadPart.Level.CRITICAL -> CRITICAL
    }

    fun paint(g: Graphics, action: (Graphics2D) -> Unit) {
        val g2 = g.create() as Graphics2D
        try {
            GraphicsUtil.setupAAPainting(g2)
            GraphicsUtil.setupAntialiasing(g2)
            action(g2)
        } finally {
            g2.dispose()
        }
    }

    fun ring(g: Graphics2D, percent: Int, color: Color, x: Double, y: Double, diameter: Double, line: Double) {
        val size = diameter - line
        val left = x + line / 2
        val top = y + line / 2
        g.stroke = BasicStroke(line.toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.color = track(color)
        g.draw(Ellipse2D.Double(left, top, size, size))
        if (percent > 0) {
            g.color = color
            g.draw(Arc2D.Double(left, top, size, size, 90.0, -3.6 * percent.coerceAtMost(100), Arc2D.OPEN))
        }
    }

    fun line(g: Graphics2D, percent: Int, color: Color, x: Double, y: Double, width: Double, height: Double) {
        g.color = track(color)
        g.fill(RoundRectangle2D.Double(x, y, width, height, height, height))
        if (percent > 0) {
            g.color = color
            g.fill(RoundRectangle2D.Double(x, y, maxOf(height, width * percent.coerceAtMost(100) / 100), height, height, height))
        }
    }

    private fun track(color: Color) = Color(color.red, color.green, color.blue, 56)

    /** Draws one line of text with its top at [y] and returns its width. */
    fun text(owner: JComponent, g: Graphics2D, text: String, font: Font, color: Color, x: Int, y: Int): Int {
        val metrics = owner.getFontMetrics(font)
        g.font = font
        g.color = color
        g.drawString(text, x, y + metrics.ascent)
        return metrics.stringWidth(text)
    }
}
