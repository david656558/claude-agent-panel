package io.github.david656558.agentpanel

import com.google.gson.JsonObject
import io.github.david656558.agentpanel.cli.ClaudeSession
import io.github.david656558.agentpanel.cli.SessionStore
import io.github.david656558.agentpanel.panel.Transcript
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Talks to the installed claude without sending a prompt. Runs only with CLAUDE_LIVE_TEST=1. */
class LiveClaudeTest {
    @Test
    fun `claude answers and saved sessions open`() {
        assumeTrue(System.getenv("CLAUDE_LIVE_TEST") == "1")
        val session = ClaudeSession(Path.of(System.getProperty("java.io.tmpdir")), ClaudeSession.Options(), object : ClaudeSession.Listener {
            override fun onMessage(message: JsonObject) = Unit
            override fun onExit(exitCode: Int, errorOutput: String) = Unit
        })
        try {
            val info = session.initialize().get(40, TimeUnit.SECONDS)
            assertTrue(info.getAsJsonArray("models").size() > 0)
            assertTrue(info.getAsJsonArray("commands").size() > 0)
            assertTrue(session.usage().get(20, TimeUnit.SECONDS).has("rate_limits"))
        } finally {
            session.dispose()
        }
        val sessions = SessionStore().list()
        val shown = sessions.take(15).map { Transcript.load(it.file).size() }
        println("LIVE sessions=${sessions.size} messages=$shown")
        assertTrue(shown.all { it > 0 })
    }
}
