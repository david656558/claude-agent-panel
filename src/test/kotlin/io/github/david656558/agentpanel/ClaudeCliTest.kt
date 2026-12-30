package io.github.david656558.agentpanel

import com.google.gson.JsonParser
import io.github.david656558.agentpanel.cli.ClaudeCli
import io.github.david656558.agentpanel.cli.ClaudeSession
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Path

class ClaudeCliTest {
    private val home = Path.of("/home/me")

    @Test
    fun `claude is looked for in the PATH first and then in the usual folders`() {
        val found = ClaudeCli.candidates("/usr/bin::/opt/node/bin", home, windows = false).map { it.toString() }
        assertEquals(listOf("/usr/bin/claude", "/opt/node/bin/claude", "/home/me/.local/bin/claude"), found.take(3))
    }

    @Test
    fun `on Windows only files that Windows can start are taken`() {
        val names = ClaudeCli.candidates("first;\"second\"", home, windows = true).map { it.fileName.toString() }.toSet()
        assertEquals(setOf("claude.exe", "claude.cmd"), names)
        assertEquals(Path.of("second/claude.exe"), ClaudeCli.candidates("first;\"second\"", home, windows = true)[2])
    }

    /** The accounts are what claude 2.1.358 answers. */
    @Test
    fun `only claude without any account is not signed in`() {
        fun signedIn(answer: String) = ClaudeSession.isSignedIn(JsonParser.parseString(answer).asJsonObject)
        assertEquals(false, signedIn("""{"account":{"tokenSource":"none","apiProvider":"firstParty"}}"""))
        val others = listOf(
            """{"account":{"subscriptionType":"Claude Team","apiProvider":"firstParty"}}""",
            """{"account":{"tokenSource":"none","apiKeySource":"ANTHROPIC_API_KEY","apiProvider":"firstParty"}}""",
            """{"account":{"tokenSource":"apiKeyHelper","apiKeySource":"apiKeyHelper","apiProvider":"firstParty"}}""",
            """{"account":{"tokenSource":"ANTHROPIC_AUTH_TOKEN","apiProvider":"firstParty"}}""",
            """{"account":{"apiProvider":"bedrock"}}""",
            "{}",
        )
        assertEquals(emptyList<String>(), others.filterNot(::signedIn))
    }
}
