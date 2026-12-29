package io.github.david656558.agentpanel.panel

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import io.github.david656558.agentpanel.cli.Picture
import io.github.david656558.agentpanel.cli.json
import io.github.david656558.agentpanel.cli.string
import io.github.david656558.agentpanel.i18n.text
import java.nio.file.Path
import kotlin.io.path.bufferedReader

/** Reads the messages of a saved session, to show them when it is opened again. */
object Transcript {
    private const val MAX_MESSAGES = 200
    private const val MAX_TEXT_CHARS = 4_000

    /** All pictures of a chat together, in Base64. Older ones are only mentioned. */
    private const val MAX_PICTURE_CHARS = 12_000_000

    private class Row(val parent: String?, val message: JsonObject?)

    fun load(file: Path): JsonArray {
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
                val message = visibleMessage(row)
                rows[id] = Row(row.string("parentUuid") ?: row.string("logicalParentUuid"), message)
                if (message != null) last = id
            }
        }
        // Rewinding leaves abandoned replies in the file, so walk back from the newest message.
        val messages = ArrayDeque<JsonObject>()
        var id = last
        while (id != null && messages.size < MAX_MESSAGES) {
            val row = rows.remove(id) ?: break
            row.message?.let(messages::addFirst)
            id = row.parent
        }
        limitPictures(messages)
        return JsonArray().apply { messages.forEach(::add) }
    }

    private fun limitPictures(messages: List<JsonObject>) {
        var room = MAX_PICTURE_CHARS
        for (message in messages.asReversed()) {
            val content = message.getAsJsonObject("message").get("content") as? JsonArray ?: continue
            content.forEachIndexed { index, block ->
                if ((block as? JsonObject)?.string("type") != "image") return@forEachIndexed
                val size = Picture.fromBlock(block)?.data?.length ?: Int.MAX_VALUE
                if (size <= room) room -= size else content.set(index, mention())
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
        val shortened = if (content is JsonArray) {
            JsonArray().apply { content.forEach { block -> (block as? JsonObject)?.let { add(shorten(it)) } } }
        } else content
        return json {
            addProperty("type", type)
            add("message", json { add("content", shortened) })
        }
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
