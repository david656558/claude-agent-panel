package io.github.david656558.agentpanel.panel

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.CustomShortcutSet
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.util.Disposer
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.david656558.agentpanel.cli.json
import io.github.david656558.agentpanel.i18n.Language
import io.github.david656558.agentpanel.i18n.Texts
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.nio.file.Path
import java.util.Base64
import java.util.UUID
import javax.swing.JComponent
import javax.swing.KeyStroke
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.readBytes

/** The web page shown in the panel, and the messages passed between it and the plugin. */
class PanelBridge(parent: Disposable, private val onMessage: (JsonObject) -> Unit) : Disposable {
    private val browser = JBCefBrowser()
    private val query = JBCefJSQuery.create(browser as JBCefBrowserBase)
    private val waiting = ArrayDeque<String>()
    private var pageReady = false

    val component: JComponent get() = browser.component

    init {
        Disposer.register(parent, this)
        Disposer.register(this, browser)
        Disposer.register(this, query)
        query.addHandler { text ->
            onMessage(JsonParser.parseString(text).asJsonObject)
            null
        }
        ApplicationManager.getApplication().messageBus.connect(this)
            .subscribe(LafManagerListener.TOPIC, LafManagerListener { post("theme", theme()) })
        // Without actions of its own here the IDE uses these keys for some from the keymap, and the page never sees them.
        for ((type, modifiers) in mapOf("newLine" to InputEvent.SHIFT_DOWN_MASK, "sendNow" to InputEvent.CTRL_DOWN_MASK))
            DumbAwareAction.create { post(type, JsonObject()) }
                .registerCustomShortcutSet(CustomShortcutSet(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, modifiers)), component, this)
        browser.loadHTML(page())
    }

    /** Messages sent before the page has loaded are kept until it reports that it is ready. */
    fun post(type: String, data: JsonElement, chat: String? = null) {
        val message = json {
            addProperty("type", type)
            addProperty("chat", chat)
            add("data", data)
        }.toString()
        synchronized(waiting) {
            if (!pageReady) {
                waiting.addLast(message)
                return
            }
        }
        deliver(message)
    }

    fun pageLoaded() {
        val messages = synchronized(waiting) {
            pageReady = true
            waiting.toList().also { waiting.clear() }
        }
        deliver(json {
            addProperty("type", "theme")
            add("data", theme())
        }.toString())
        messages.forEach(::deliver)
    }

    private fun deliver(message: String) =
        browser.cefBrowser.executeJavaScript("window.receive($message)", browser.cefBrowser.url, 0)

    private fun page(): String {
        // Only this script may run: replies are shown as HTML and must never be able to execute code.
        val nonce = UUID.randomUUID().toString()
        return resource("index.html")
            .replace("%NONCE%", nonce)
            .replace("/*FONTS*/", bundledFonts())
            .replace("/*STYLE*/", resource("panel.css"))
            .replace("/*HOST*/", "window.postToHost = message => { ${query.inject("JSON.stringify(message)")} };")
            .replace("/*TEXTS*/", "const TEXTS = ${Texts.source}, LANGUAGES = ${Language.entries.map { "\"${it.code}\"" }}; let language = \"${Texts.language.code}\";")
            .replace("/*SCRIPT*/", SCRIPTS.joinToString("\n") { resource(it) })
    }

    /** The IDE's own fonts are not installed in the system, so the browser can only get them from the IDE's folder. */
    private fun bundledFonts(): String {
        val folder = Path.of(System.getProperty("java.home"), "lib", "fonts")
        return FONTS.filter { folder.resolve(it.file).isRegularFile() }.joinToString("") { (family, weights, file) ->
            val path = folder.resolve(file)
            val data = Base64.getEncoder().encodeToString(path.readBytes())
            "@font-face{font-family:\"$family\";font-weight:$weights;src:url(data:font/${path.extension};base64,$data)}"
        }
    }

    private fun resource(name: String): String =
        checkNotNull(javaClass.getResource("/panel/$name")) { "Missing panel/$name" }.readText()

    private fun theme(): JsonObject {
        val font = JBUI.Fonts.label()
        val editor = EditorColorsManager.getInstance().globalScheme
        fun css(color: java.awt.Color) = "#" + ColorUtil.toHex(color)
        return json {
            addProperty("bg", css(UIUtil.getPanelBackground()))
            addProperty("fg", css(UIUtil.getLabelForeground()))
            addProperty("code", css(editor.defaultBackground))
            addProperty("font", font.family)
            addProperty("size", "${font.size}px")
            addProperty("mono", editor.editorFontName)
            addProperty("scheme", if (JBColor.isBright()) "light" else "dark")
        }
    }

    override fun dispose() = Unit

    private data class Font(val family: String, val weights: String, val file: String)

    private companion object {
        /** They share one scope. The last one starts the page. */
        val SCRIPTS = listOf("base.js", "markdown.js", "chat.js", "pictures.js", "lists.js", "worktrees.js", "usage.js", "schedule.js", "settings.js", "panel.js")
        val FONTS = listOf(
            Font("Inter", "400 500", "Inter-Regular.otf"),
            Font("Inter", "600 700", "Inter-SemiBold.otf"),
            Font("JetBrains Mono", "400 700", "JetBrainsMono-Regular.ttf"),
        )
    }
}
