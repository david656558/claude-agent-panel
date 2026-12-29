package io.github.david656558.agentpanel

import io.github.david656558.agentpanel.cli.ClaudeCli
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
}
