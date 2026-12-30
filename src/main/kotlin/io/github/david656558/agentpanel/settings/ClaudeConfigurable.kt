package io.github.david656558.agentpanel.settings

import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.JBIntSpinner
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.dsl.builder.Cell
import com.intellij.ui.dsl.builder.bind
import com.intellij.ui.dsl.builder.bindIntValue
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.selected
import com.intellij.ui.dsl.listCellRenderer.textListCellRenderer
import com.intellij.ui.layout.selected
import io.github.david656558.agentpanel.i18n.Texts
import io.github.david656558.agentpanel.i18n.text as localized

/** Settings | Tools | Claude Agent Panel. */
class ClaudeConfigurable : BoundConfigurable("Claude Agent Panel") {
    private val settings = ClaudeSettings.getInstance()
    private lateinit var warning: JBIntSpinner
    private lateinit var critical: JBIntSpinner

    override fun createPanel(): DialogPanel = panel {
        val values = settings.state
        row(localized("language") + ":") {
            comboBox(LANGUAGES.keys.toList(), textListCellRenderer("") { LANGUAGES[it] ?: localized("languageIde") })
                .bindItem({ values.language }, { values.language = it })
        }
        group(localized("newChats")) {
            row(localized("model") + ":") {
                val models = (listOf(DEFAULT_MODEL) + values.knownModels.keys + listOfNotNull(values.model)).distinct()
                comboBox(models, textListCellRenderer("") { if (it == DEFAULT_MODEL) localized("default") else values.knownModels[it] ?: it })
                    .bindItem({ values.model }, { values.model = it })
            }
            row(localized("mode") + ":") {
                comboBox(MODES.keys.toList(), textListCellRenderer("") { MODES[it]?.let { key -> localized(key) } ?: it })
                    .bindItem({ values.permissionMode }, { values.permissionMode = it })
            }
            row { checkBox(localized("remoteAlways")).bindSelected(values::remoteControl) }
        }
        group(localized("usage")) {
            row(localized("refreshEvery") + ":") {
                comboBox(REFRESH_MINUTES, textListCellRenderer("") { if (it < 60) localized("minutes", it) else localized("oneHour") })
                    .bindItem({ values.refreshMinutes }, { values.refreshMinutes = it ?: values.refreshMinutes })
                    .comment(localized("refreshNote"))
            }
            row(localized("yellowFrom") + ":") {
                warning = spinner(1..100).bindIntValue(values::warningPercent).component
                label("%")
            }
            row(localized("redFrom") + ":") {
                critical = spinner(1..100).bindIntValue(values::criticalPercent).component
                label("%")
            }
        }
        group(localized("whichLimits")) {
            row { checkBox(localized("showSession")).bindSelected(values::showSession) }
            row { checkBox(localized("showWeek")).bindSelected(values::showWeek) }
            row {
                checkBox(localized("showModels")).bindSelected(values::showModels)
                    .comment(localized("showNote"), COMMENT_WIDTH)
            }
        }
        group(localized("computer")) {
            lateinit var load: Cell<JBCheckBox>
            row { load = checkBox(localized("showLoad")).bindSelected(values::showLoad).comment(localized("showLoadNote"), COMMENT_WIDTH) }
            indent {
                row { checkBox(localized("showCpu")).bindSelected(values::showCpu) }
                row { checkBox(localized("showGpu")).bindSelected(values::showGpu).comment(localized("gpuNote"), COMMENT_WIDTH) }
                row { checkBox(localized("showMemory")).bindSelected(values::showMemory).comment(localized("computerNote"), COMMENT_WIDTH) }
            }.enabledIf(load.selected)
        }
        group(localized("where")) {
            lateinit var statusBar: Cell<JBCheckBox>
            row { statusBar = checkBox(localized("inStatusBar")).bindSelected(values::inStatusBar) }
            indent {
                row { checkBox(localized("pluginIcon")).bindSelected(values::statusBarIcon) }
                row { checkBox(localized("captions")).bindSelected(values::statusBarCaptions) }
                buttonsGroup(localized("look") + ":") {
                    row {
                        radioButton(localized("rings"), false)
                        radioButton(localized("lines"), true)
                    }
                }.bind(values::lines)
            }.enabledIf(statusBar.selected)
            row { checkBox(localized("underChat")).bindSelected(values::inPanel) }
        }
        group(localized("terminal")) {
            buttonsGroup {
                row(localized("terminalButton") + ":") {
                    radioButton(localized("onLeft"), false)
                    radioButton(localized("onRight"), true)
                }.rowComment(localized("terminalButtonNote"))
            }.bind(values::terminalButtonRight)
            row(localized("terminalCommand") + ":") {
                textField().columns(28).bindText({ values.terminalCommand ?: DEFAULT_COMMAND }, { values.terminalCommand = it.trim().ifEmpty { DEFAULT_COMMAND } })
                    .comment(localized("terminalNote"))
            }
        }
        row { browserLink(localized("writeReview"), REVIEWS) }
        row { comment("${localized("author", AUTHOR)} · $AUTHOR_MAIL") }
    }

    override fun apply() {
        if (critical.number <= warning.number) throw ConfigurationException(localized("redAfterYellow"))
        super.apply()
        settings.changed()
    }

    private companion object {
        const val COMMENT_WIDTH = 50
        val REFRESH_MINUTES = listOf(1, 2, 5, 10, 15, 30, 60)
        val MODES = linkedMapOf("default" to "modeAsk", "acceptEdits" to "modeEdits", "plan" to "modePlan", "auto" to "modeAuto")
        val LANGUAGES = linkedMapOf(Texts.LANGUAGE_OF_IDE to null, "en" to "English", "ru" to "Русский")
    }
}
