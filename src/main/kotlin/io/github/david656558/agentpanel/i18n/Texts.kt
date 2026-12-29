package io.github.david656558.agentpanel.i18n

import com.google.gson.JsonParser
import com.intellij.DynamicBundle
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ApplicationNamesInfo
import io.github.david656558.agentpanel.settings.ClaudeSettings
import java.util.Locale

enum class Language(val code: String) {
    ENGLISH("en"), RUSSIAN("ru");

    val locale: Locale get() = Locale.of(code)
}

/** Every text of the plugin in English and Russian. The page of the panel reads the same file. */
object Texts {
    val source: String by lazy {
        val ide = if (ApplicationManager.getApplication() == null) "IDE" else ApplicationNamesInfo.getInstance().fullProductName
        checkNotNull(javaClass.getResource("/i18n/texts.json")) { "Missing i18n/texts.json" }.readText().replace("{ide}", ide)
    }

    private val texts: Map<String, List<String>> by lazy {
        JsonParser.parseString(source).asJsonObject.entrySet().associate { (key, both) -> key to both.asJsonArray.map { it.asString } }
    }

    /** Set by tests, which run without an IDE. */
    internal var forced: Language? = null

    /** What the user picked in the settings, otherwise the language of the IDE; English when that is neither of the two. */
    val language: Language
        get() {
            forced?.let { return it }
            val picked = if (ApplicationManager.getApplication() == null) null else ClaudeSettings.getInstance().state.language
            val code = picked.takeIf { it != LANGUAGE_OF_IDE } ?: DynamicBundle.getLocale().language
            return Language.entries.find { it.code == code } ?: Language.ENGLISH
        }

    fun get(key: String, vararg values: Any?): String {
        val both = checkNotNull(texts[key]) { "No text named $key" }
        return PLACE.replace(both[language.ordinal]) { values[it.groupValues[1].toInt()].toString() }
    }

    const val LANGUAGE_OF_IDE = "ide"
    private val PLACE = Regex("""\{(\d)}""")
}

fun text(key: String, vararg values: Any?): String = Texts.get(key, *values)
