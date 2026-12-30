package io.github.david656558.agentpanel.settings

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import io.github.david656558.agentpanel.cli.json
import io.github.david656558.agentpanel.i18n.Texts
import io.github.david656558.agentpanel.settings.ClaudeSettings.Values
import kotlin.reflect.KMutableProperty1

const val AUTHOR = "David Kirakosyan"
const val AUTHOR_MAIL = "david656558a@gmail.com"
const val REVIEWS = "https://plugins.jetbrains.com/plugin/37927-claude-agent-panel/reviews"

/** The settings as the Settings tab of the panel reads and changes them, one at a time. */
object PanelSettings {
    private val switches: Map<String, KMutableProperty1<Values, Boolean>> = listOf(
        Values::showSession, Values::showWeek, Values::showModels,
        Values::showLoad, Values::showCpu, Values::showGpu, Values::showMemory,
        Values::inStatusBar, Values::statusBarIcon, Values::statusBarCaptions, Values::lines, Values::inPanel,
        Values::remoteControl, Values::terminalButtonRight,
    ).associateBy { it.name }
    private val numbers: Map<String, KMutableProperty1<Values, Int>> =
        listOf(Values::refreshMinutes, Values::warningPercent, Values::criticalPercent).associateBy { it.name }
    private val texts: Map<String, KMutableProperty1<Values, String?>> =
        listOf(Values::language, Values::model, Values::permissionMode, Values::terminalCommand).associateBy { it.name }

    /** Written by the build. */
    private val version by lazy { javaClass.getResource("/version.txt")?.readText()?.trim() }

    fun toJson(): JsonObject {
        val values = ClaudeSettings.getInstance().state
        return json {
            switches.forEach { (name, property) -> addProperty(name, property.get(values)) }
            numbers.forEach { (name, property) -> addProperty(name, property.get(values)) }
            texts.forEach { (name, property) -> addProperty(name, property.get(values)) }
            addProperty("currentLanguage", Texts.language.code)
            add("starred", JsonArray().apply { values.starredSkills.forEach(::add) })
            add("knownModels", json { values.knownModels.forEach(::addProperty) })
            addProperty("author", AUTHOR)
            addProperty("mail", AUTHOR_MAIL)
            addProperty("reviews", REVIEWS)
            addProperty("version", version)
        }
    }

    fun set(name: String, value: JsonElement) {
        val settings = ClaudeSettings.getInstance()
        val values = settings.state
        when (name) {
            in switches -> switches.getValue(name).set(values, value.asBoolean)
            in numbers -> {
                val number = value.asInt.coerceIn(1, 100)
                // The page has already explained this to the user.
                if (name == Values::warningPercent.name && number >= values.criticalPercent) return
                if (name == Values::criticalPercent.name && number <= values.warningPercent) return
                numbers.getValue(name).set(values, number)
            }
            Values::terminalCommand.name -> values.terminalCommand = value.asString.trim().ifEmpty { DEFAULT_COMMAND }
            in texts -> texts.getValue(name).set(values, value.asString)
            "starred" -> values.starredSkills = value.asJsonArray.mapTo(ArrayList()) { it.asString }
            else -> error("Unknown setting $name")
        }
        settings.changed()
    }
}
