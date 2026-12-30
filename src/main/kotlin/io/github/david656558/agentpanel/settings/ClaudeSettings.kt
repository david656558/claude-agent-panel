package io.github.david656558.agentpanel.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.util.messages.Topic
import io.github.david656558.agentpanel.i18n.Texts

fun interface ClaudeSettingsListener {
    fun settingsChanged()

    companion object {
        @Topic.AppLevel
        val TOPIC = Topic(ClaudeSettingsListener::class.java, Topic.BroadcastDirection.NONE)
    }
}

const val DEFAULT_MODEL = "default"
const val DEFAULT_COMMAND = "claude"

/** What the user chose in Settings | Tools | Claude Agent Panel. */
@Service(Service.Level.APP)
@State(name = "ClaudePanel", storages = [Storage("claude-panel.xml")])
class ClaudeSettings : SimplePersistentStateComponent<ClaudeSettings.Values>(Values()) {
    class Values : BaseState() {
        /** "en", "ru" or the language of the IDE. */
        var language by string(Texts.LANGUAGE_OF_IDE)

        var refreshMinutes by property(5)
        var warningPercent by property(75)
        var criticalPercent by property(90)

        var showSession by property(true)
        var showWeek by property(true)
        var showModels by property(true)

        /** Without it the load of the computer is not measured and shown nowhere. */
        var showLoad by property(true)

        /** The parts of the load in the status bar and under the chat. Like the limits, the card and the Usage tab show all. */
        var showCpu by property(true)
        var showGpu by property(true)
        var showMemory by property(true)

        var inStatusBar by property(true)
        var statusBarIcon by property(true)
        var statusBarCaptions by property(true)
        var inPanel by property(true)

        /** Lines instead of rings in the status bar and its hover card. */
        var lines by property(false)

        /** Also changed by the model menu of the panel. */
        var model by string(DEFAULT_MODEL)
        var permissionMode by string("default")
        var terminalCommand by string(DEFAULT_COMMAND)

        /** The button of the terminal is at the right end of its title and not next to the tabs. */
        var terminalButtonRight by property(false)

        /** Turn on remote control in every new chat. */
        var remoteControl by property(false)
        var starredSkills by list<String>()

        /** Models of this account by id, as claude listed them last time. */
        var knownModels by linkedMap<String, String>()
    }

    /** Call after changing [state], so everything on screen follows. */
    fun changed() = ApplicationManager.getApplication().messageBus.syncPublisher(ClaudeSettingsListener.TOPIC).settingsChanged()

    companion object {
        fun getInstance(): ClaudeSettings = service()
    }
}
