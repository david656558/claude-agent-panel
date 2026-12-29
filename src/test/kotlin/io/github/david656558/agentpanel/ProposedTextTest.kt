package io.github.david656558.agentpanel

import com.google.gson.JsonParser
import io.github.david656558.agentpanel.panel.ClaudePanel.Companion.proposedText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProposedTextTest {
    private fun proposed(before: String, input: String) = proposedText(before, JsonParser.parseString(input).asJsonObject)

    @Test
    fun `edit replaces the first match, or all when asked`() {
        assertEquals("b a", proposed("a a", """{"old_string":"a","new_string":"b"}"""))
        assertEquals("b b", proposed("a a", """{"old_string":"a","new_string":"b","replace_all":true}"""))
    }

    @Test
    fun `dollar signs and backslashes are kept as written`() {
        assertEquals("\$1 \\n", proposed("x", """{"old_string":"x","new_string":"$1 \\n"}"""))
    }

    @Test
    fun `write replaces the whole file`() = assertEquals("new", proposed("old", """{"content":"new"}"""))

    @Test
    fun `text that is not in the file gives no diff`() = assertNull(proposed("a", """{"old_string":"z","new_string":"b"}"""))
}
