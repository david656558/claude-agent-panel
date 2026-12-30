package io.github.david656558.agentpanel.panel

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.util.xmlb.annotations.Tag
import java.time.Instant

/** The user's message [message] as one of several versions, and the saved chat that goes on from it. */
@Tag("version")
data class Version(var message: String = "", var session: String = "")

/**
 * Remembers which messages are versions of each other. When the user changes a message, the chat goes on in a copy, so
 * every version has a saved chat of its own.
 */
@Service(Service.Level.APP)
@State(name = "ClaudeVersions", storages = [Storage("claude-panel-versions.xml", roamingType = RoamingType.DISABLED)])
class Versions : PersistentStateComponent<Versions.Saved> {
    class Saved {
        var groups: MutableList<Group> = ArrayList()
    }

    @Tag("message")
    class Group {
        var versions: MutableList<Version> = ArrayList()
    }

    /** Oldest version first. Guarded by this. */
    private var groups: List<List<Version>> = emptyList()

    @Synchronized
    override fun getState() = Saved().also { saved ->
        groups.mapTo(saved.groups) { group -> Group().apply { group.mapTo(versions) { it.copy() } } }
    }

    @Synchronized
    override fun loadState(state: Saved) {
        groups = state.groups.map { group -> group.versions.map { it.copy() } }
    }

    /** Remembers that the user has changed [old] into [new]. Forgets the versions whose chat is not [saved] any more. */
    @Synchronized
    fun add(old: Version, new: Version, saved: Set<String>) {
        val before = groups.find { group -> group.any { it.message == old.message } } ?: listOf(old)
        val changed = before.map { if (it.message == old.message) old else it } + new
        groups = (groups - setOf(before) + listOf(changed))
            .map { group -> group.filter { it == new || it.session in saved } }.filter { it.size > 1 }
    }

    /** The user leaves the chat [seen] was read in, so that chat is the one to come back to. */
    @Synchronized
    fun leave(seen: Version) {
        groups = groups.map { group -> group.map { if (it.message == seen.message) seen else it } }
    }

    @Synchronized
    fun sessionOf(message: String): String? = groups.flatten().find { it.message == message }?.session

    /** The messages that have several versions in [saved] chats. */
    @Synchronized
    fun among(saved: Set<String>): List<List<String>> =
        groups.map { group -> group.filter { it.session in saved }.map { it.message } }.filter { it.size > 1 }

    /** Of the chats that are versions of each other only the one used last is worth listing. The others are reached from it. */
    @Synchronized
    fun older(saved: Map<String, Instant>): Set<String> = groups.flatMap { group ->
        val sessions = group.map { it.session }.distinct().filter { it in saved }
        sessions - setOfNotNull(sessions.maxByOrNull { saved.getValue(it) })
    }.toSet()

    companion object {
        fun getInstance(): Versions = service()
    }
}
