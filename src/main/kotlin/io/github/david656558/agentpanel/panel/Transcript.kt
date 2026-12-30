package io.github.david656558.agentpanel.panel

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.github.david656558.agentpanel.cli.Picture
import io.github.david656558.agentpanel.cli.json
import io.github.david656558.agentpanel.cli.string
import io.github.david656558.agentpanel.i18n.text
import java.nio.file.Path
import kotlin.io.path.bufferedReader

/** A place in a saved chat: right after [message], or before the first one when that is null. */
data class Point(val message: String?)

/** Reads the messages of a saved session, to show them when it is opened again. */
object Transcript {
    private const val MAX_MESSAGES = 200
    private const val MAX_TEXT_CHARS = 4_000

    /** All pictures of a chat together, in Base64. Older ones are only mentioned. */
    private const val MAX_PICTURE_CHARS = 12_000_000

    /** [known] tells that claude counts the row as a message of the chat, even when it is not shown. */
    private class Row(val parent: String?, val message: JsonObject?, val known: Boolean)

    /** The messages up to the one with the id [upTo], or all of them. */
    fun load(file: Path, upTo: String? = null): JsonArray {
        val (rows, newest) = read(file)
        // Rewinding leaves abandoned replies in the file, so walk back from the newest message.
        val messages = ArrayDeque<JsonObject>()
        var id = upTo ?: newest
        while (id != null && messages.size < MAX_MESSAGES) {
            val row = rows.remove(id) ?: break
            row.message?.let(messages::addFirst)
            id = row.parent
        }
        limitPictures(messages)
        return JsonArray().apply { messages.forEach(::add) }
    }

    /** Where the chat was before the user said the prompt with this id; null when there is no such prompt. */
    fun before(file: Path, promptId: String): Point? {
        val (rows, _) = read(file)
        val prompt = rows.values.find { it.message?.string("type") == "user" && it.message.string("uuid") == promptId } ?: return null
        val earlier = generateSequence(prompt.parent) { rows[it]?.parent }.take(rows.size)
        return Point(earlier.find { rows[it]?.known == true })
    }

    /** All rows by id, and the id of the newest one that is shown. */
    private fun read(file: Path): Pair<HashMap<String, Row>, String?> {
        val rows = HashMap<String, Row>()
        var last: String? = null
        file.bufferedReader().useLines { lines ->
            for (line in lines) {
                val row = try {
                    JsonParser.parseString(line) as? JsonObject
                } catch (_: RuntimeException) {
                    null // The last line may still be being written.
                } ?: continue
                val id = row.string("uuid") ?: continue
                if (row.flag("isSidechain")) continue
                val message = visibleMessage(row) ?: waitingPrompt(row)
                val known = message != null || row.string("type").let { it == "user" || it == "assistant" } && !row.flag("isMeta")
                rows[id] = Row(row.string("parentUuid") ?: row.string("logicalParentUuid"), message, known)
                if (message != null) last = id
            }
        }
        return rows to last
    }

    private fun limitPictures(messages: List<JsonObject>) {
        var room = MAX_PICTURE_CHARS
        for (message in messages.asReversed()) {
            val content = message.getAsJsonObject("message").get("content") as? JsonArray ?: continue
            content.forEachIndexed { index, block ->
                if ((block as? JsonObject)?.string("type") != "image") return@forEachIndexed
                val size = Picture.fromBlock(block)?.data?.length ?: Int.MAX_VALUE
                if (size <= room) room -= size
                else {
                    content.set(index, mention())
                    message.addProperty("partial", true)
                }
            }
        }
    }

    private fun mention() = json {
        addProperty("type", "text")
        addProperty("text", text("attachment"))
    }

    private fun visibleMessage(row: JsonObject): JsonObject? {
        val type = row.string("type")
        if (type != "user" && type != "assistant") return null
        if (row.flag("isMeta") || row.flag("isCompactSummary")) return null
        val content = (row.get("message") as? JsonObject)?.get("content") ?: return null
        return message(type, row.string("uuid"), content)
    }

    /** What the user said while Claude was working. Claude read it between two steps, and it is saved in another form. */
    private fun waitingPrompt(row: JsonObject): JsonObject? {
        val said = (row.get("attachment") as? JsonObject)?.takeIf { row.string("type") == "attachment" } ?: return null
        if (said.string("type") != "queued_command" || said.string("commandMode") != "prompt" || said.flag("isMeta")) return null
        return message("user", said.string("source_uuid"), said.get("prompt") ?: return null).apply { addProperty("midTurn", true) }
    }

    /** Marked as `partial` when not everything the user has sent is in it. */
    private fun message(type: String, id: String?, content: JsonElement) = json {
        addProperty("type", type)
        addProperty("uuid", id)
        val blocks = (content as? JsonArray)?.filterIsInstance<JsonObject>()
        if (blocks?.any { it.string("type") == "document" } == true) addProperty("partial", true)
        add("message", json { add("content", blocks?.let { JsonArray().apply { it.forEach { block -> add(shorten(block)) } } } ?: content) })
    }

    private fun shorten(block: JsonObject): JsonObject = when (block.string("type")) {
        "tool_result" -> block.deepCopy().apply {
            val content = get("content")
            val text = when (content) {
                is JsonArray -> content.mapNotNull { (it as? JsonObject)?.string("text") }.joinToString("\n")
                is JsonPrimitive -> content.asString
                else -> ""
            }
            addProperty("content", text.take(MAX_TEXT_CHARS))
        }
        "document" -> mention()
        else -> block
    }

    private fun JsonObject.flag(name: String) = (get(name) as? JsonPrimitive)?.asBoolean == true
}
