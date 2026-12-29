package io.github.david656558.agentpanel

import com.google.gson.JsonObject
import io.github.david656558.agentpanel.cli.SessionStore
import io.github.david656558.agentpanel.cli.string
import io.github.david656558.agentpanel.panel.Transcript
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Path
import kotlin.io.path.appendText
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

class SavedSessionsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val projects: Path get() = temp.root.toPath()

    private fun session(id: String, vararg rows: String): Path =
        projects.resolve("-home-me-app").createDirectories().resolve("$id.jsonl").apply { writeText(rows.joinToString("\n")) }

    private fun user(id: String, parent: String?, text: String, extra: String = "") =
        """{"type":"user","uuid":"$id","parentUuid":${parent?.let { "\"$it\"" }},"cwd":"/home/me/app","gitBranch":"main"$extra,"message":{"content":"$text"}}"""

    @Test
    fun `title comes from the end of a large file and the folder from its start`() {
        val filler = """{"type":"attachment","text":"${"x".repeat(1000)}"}"""
        session("big", user("1", null, "hi"), *Array(500) { filler }, """{"type":"ai-title","aiTitle":"Fix login"}""")
        val info = SessionStore(projects).list().single()
        assertEquals("Fix login", info.title)
        assertEquals("/home/me/app", info.directory)
        assertEquals("main", info.gitBranch)
    }

    @Test
    fun `a chat belongs to the worktree it moved to`() {
        fun at(vararg folders: String) = folders.mapIndexed { index, folder -> """{"type":"user","uuid":"$index","cwd":"$folder","message":{"content":"hi"}}""" }
        fun directory(vararg folders: String): String {
            session("a", *at(*folders).toTypedArray(), """{"type":"ai-title","aiTitle":"${folders.joinToString()}"}""")
            return SessionStore(projects).list().single().directory
        }
        val tree = "/home/me/app/.claude/worktrees/fix"
        assertEquals("/home/me/app", directory("/home/me/app", "/home/me/app/lib"))
        assertEquals(tree, directory("/home/me/app", "$tree/lib"))
        assertEquals("/home/me/app", directory(tree, "/home/me/app"))
        assertEquals("it only looked elsewhere", tree, directory(tree, "/tmp"))
    }

    @Test
    fun `name given by the user wins and the last prompt is the fallback`() {
        session("a", user("1", null, "hi"), """{"type":"custom-title","customTitle":"Mine"}""", """{"type":"ai-title","aiTitle":"Auto"}""")
        session("b", user("1", null, "hi"), """{"type":"last-prompt","lastPrompt":"\nsecond line\nthird"}""")
        assertEquals(mapOf("a" to "Mine", "b" to "second line"), SessionStore(projects).list().associate { it.id to it.title })
    }

    @Test
    fun `changed file is read again`() {
        val file = session("a", user("1", null, "hi"), """{"type":"ai-title","aiTitle":"Old"}""")
        val store = SessionStore(projects)
        assertEquals("Old", store.list().single().title)
        file.appendText("\n" + """{"type":"ai-title","aiTitle":"New title"}""")
        assertEquals("New title", store.list().single().title)
    }

    @Test
    fun `deleting moves the chat and its folder to the trash`() {
        val file = session("a", user("1", null, "hi"), """{"type":"ai-title","aiTitle":"A"}""")
        session("b", user("1", null, "hi"), """{"type":"ai-title","aiTitle":"B"}""")
        val folder = file.resolveSibling("a").createDirectories()
        val trashed = ArrayList<Path>()
        val store = SessionStore(projects) { files -> trashed += files; files.forEach { it.toFile().deleteRecursively() } }
        store.delete(store.list().single { it.id == "a" })
        assertEquals(listOf(file, folder), trashed)
        assertEquals(listOf("b"), store.list().map { it.id })
    }

    @Test
    fun `a chat is open while the claude that uses it runs`() {
        val sessions = temp.root.toPath().resolve("sessions").createDirectories()
        val store = SessionStore(temp.root.toPath().resolve("projects"))
        assertEquals(false, store.isOpen("a"))
        val ended = ProcessBuilder("true").start().also { it.waitFor() }
        sessions.resolve("1.json").writeText("""{"pid":${ended.pid()},"sessionId":"a"}""")
        sessions.resolve("2.json").writeText("""{"pid":""")
        assertEquals(false, store.isOpen("a"))
        sessions.resolve("3.json").writeText("""{"pid":${ProcessHandle.current().pid()},"sessionId":"a"}""")
        assertEquals(true, store.isOpen("a"))
        assertEquals(false, store.isOpen("b"))
    }

    @Test
    fun `history skips rewound replies, hidden rows and broken lines`() {
        val file = session(
            "a",
            user("1", null, "first"),
            user("2", "1", "abandoned"),
            user("3", "1", "hidden", ""","isMeta":true"""),
            user("4", "3", "second"),
            """{"type":"user","uuid":"5","par""",
        )
        val texts = Transcript.load(file).map { (it as JsonObject).getAsJsonObject("message").string("content") }
        assertEquals(listOf("first", "second"), texts)
    }
}
