package io.github.david656558.agentpanel

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.david656558.agentpanel.cli.Picture
import io.github.david656558.agentpanel.cli.SessionStore
import io.github.david656558.agentpanel.cli.string
import io.github.david656558.agentpanel.i18n.text
import io.github.david656558.agentpanel.panel.Point
import io.github.david656558.agentpanel.panel.Transcript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    private fun picture(id: String, parent: String?, data: String, text: String? = null) =
        """{"type":"user","uuid":"$id","parentUuid":${parent?.let { "\"$it\"" }},"cwd":"/home/me/app","message":{"content":[{"type":"image","source":{"type":"base64","media_type":"image/png","data":"$data"}}${text?.let { ",{\"type\":\"text\",\"text\":\"$it\"}" }.orEmpty()}]}}"""

    @Test
    fun `a chat with nothing but a picture is listed`() {
        // The row with the picture is longer than what is read from each end of the file.
        val note = """{"type":"user","uuid":"2","parentUuid":"1","isMeta":true,"cwd":"/home/me/app","message":{"content":[{"type":"text","text":"[Image: source: /tmp/1.png]"}]}}"""
        session("a", picture("1", null, "x".repeat(200_000)), note)
        session("b", picture("1", null, "abc"))
        session("c", """{"type":"user","uuid":"1","cwd":"/home/me/app","message":{"content":"hi"}}""")
        assertEquals(mapOf("a" to text("picture"), "b" to text("picture")), SessionStore(projects).list().associate { it.id to it.title })
    }

    @Test
    fun `history has its pictures and only mentions the oldest when there are too many`() {
        val file = session("a", picture("1", null, "x".repeat(7_000_000), "old"), picture("2", "1", "y".repeat(7_000_000), "new"), user("3", "2", "bye"))
        val contents = Transcript.load(file).map { it.asJsonObject.getAsJsonObject("message").get("content") }
        assertEquals(listOf("text", "text"), contents[0].asJsonArray.map { it.asJsonObject.string("type") })
        assertEquals(text("attachment"), contents[0].asJsonArray[0].asJsonObject.string("text"))
        assertEquals(7_000_000, Picture.fromBlock(contents[1].asJsonArray[0].asJsonObject)?.data?.length)
        assertEquals("bye", contents[2].asString)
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

    private fun assistant(id: String, parent: String, text: String) =
        """{"type":"assistant","uuid":"$id","parentUuid":"$parent","message":{"content":[{"type":"text","text":"$text"}]}}"""

    /** What the user says while Claude works. The row has an id of its own next to that of the message. */
    private fun waiting(id: String, parent: String, message: String, text: String, extra: String = "") =
        """{"type":"attachment","uuid":"$id","parentUuid":"$parent","attachment":{"type":"queued_command","commandMode":"prompt","source_uuid":"$message","prompt":"$text"$extra}}"""

    private fun texts(history: JsonArray) = history.map {
        val content = it.asJsonObject.getAsJsonObject("message").get("content")
        if (content is JsonArray) content.joinToString { block -> block.asJsonObject.string("text").orEmpty() } else content.asString
    }

    private fun longChat() = session(
        "a",
        user("1", null, "first"),
        """{"type":"attachment","uuid":"note","parentUuid":"1","attachment":{"type":"date"}}""",
        assistant("2", "note", "one"),
        waiting("3", "2", "said", "and this"),
        waiting("4", "3", "peer", "from another agent", ""","isMeta":true"""),
        assistant("5", "4", "two"),
        """{"type":"system","uuid":"6","parentUuid":null,"logicalParentUuid":"5","subtype":"compact_boundary"}""",
        user("7", "6", "caveat", ""","isMeta":true"""),
        user("8", "7", "second"),
        assistant("9", "8", "three"),
    )

    @Test
    fun `history has what was said while Claude worked`() {
        val history = Transcript.load(longChat())
        assertEquals(listOf("first", "one", "and this", "two", "second", "three"), texts(history))
        val said = history[2].asJsonObject
        assertEquals("the id under which it was sent", "said", said.string("uuid"))
        assertEquals("true", said.string("midTurn"))
    }

    @Test
    fun `a copy ends with the message it was asked for`() {
        assertEquals(listOf("first", "one", "and this"), texts(Transcript.load(longChat(), upTo = "3")))
    }

    @Test
    fun `a changed message goes back to what came before it`() {
        val file = longChat()
        assertEquals("nothing", Point(null), Transcript.before(file, "1"))
        assertEquals("the answer it interrupted", Point("2"), Transcript.before(file, "said"))
        assertEquals("the last message before the summary", Point("5"), Transcript.before(file, "8"))
        assertNull("not a message of the user", Transcript.before(file, "2"))
        assertNull(Transcript.before(file, "unknown"))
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
