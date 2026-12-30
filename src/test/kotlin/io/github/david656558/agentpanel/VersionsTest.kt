package io.github.david656558.agentpanel

import com.intellij.util.xmlb.XmlSerializer
import io.github.david656558.agentpanel.cli.ClaudeSession
import io.github.david656558.agentpanel.panel.Version
import io.github.david656558.agentpanel.panel.Versions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class VersionsTest {
    private val versions = Versions()

    /** The chat A in which the message m1 was changed twice: first into m2, and that into m3. */
    private fun changedTwice() = versions.apply {
        add(Version("m1", "A"), Version("m2", "B"), saved = setOf("A"))
        add(Version("m2", "B"), Version("m3", "C"), saved = setOf("A", "B"))
    }

    @Test
    fun `every change of a message is another version of it`() {
        changedTwice()
        assertEquals(listOf(listOf("m1", "m2", "m3")), versions.among(setOf("A", "B", "C")))
        assertEquals("B", versions.sessionOf("m2"))
        versions.add(Version("other", "C"), Version("other2", "D"), saved = setOf("A", "B", "C"))
        assertEquals(listOf(listOf("m1", "m2", "m3"), listOf("other", "other2")), versions.among(setOf("A", "B", "C", "D")))
    }

    @Test
    fun `versions whose chat was deleted are not offered and later forgotten`() {
        changedTwice()
        assertEquals(listOf(listOf("m1", "m3")), versions.among(setOf("A", "C")))
        assertEquals("a single version is no choice", emptyList<Any>(), versions.among(setOf("C")))
        versions.add(Version("x", "X"), Version("y", "Y"), saved = setOf("A", "C", "X"))
        assertNull(versions.sessionOf("m2"))
        assertEquals("A", versions.sessionOf("m1"))
    }

    @Test
    fun `the way back leads to the chat the user came from`() {
        changedTwice()
        versions.leave(Version("m1", "copy of A"))
        assertEquals("copy of A", versions.sessionOf("m1"))
        assertEquals("C", versions.sessionOf("m3"))
    }

    @Test
    fun `only the version used last is listed`() {
        changedTwice()
        fun older(vararg used: Pair<String, Long>) = versions.older(used.associate { (id, time) -> id to Instant.ofEpochSecond(time) })
        assertEquals(setOf("A", "B"), older("A" to 1, "B" to 2, "C" to 3, "alone" to 0))
        assertEquals(setOf("B", "C"), older("A" to 9, "B" to 2, "C" to 3))
        assertEquals(setOf("A"), older("A" to 1, "B" to 2))
    }

    @Test
    fun `versions survive a restart of the IDE`() {
        val saved = XmlSerializer.serialize(changedTwice().state)
        val again = Versions().apply { loadState(XmlSerializer.deserialize(saved, Versions.Saved::class.java)) }
        assertEquals(listOf(listOf("m1", "m2", "m3")), again.among(setOf("A", "B", "C")))
        assertEquals("B", again.sessionOf("m2"))
    }

    @Test
    fun `a copy starts at its message with an id of its own`() {
        val options = ClaudeSession.Options(resume = "s", fork = true, upTo = "m", sessionId = "new", name = "Copy", showThinking = true)
        val arguments = ClaudeSession.arguments(options).joinToString(" ")
        assertTrue(arguments, arguments.endsWith("""--resume s --fork-session --resume-session-at m --session-id new --name Copy --settings {"showThinkingSummaries":true}"""))
    }
}
