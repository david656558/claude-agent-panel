package io.github.david656558.agentpanel.cli

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/** A picture for Claude: its media type and its bytes in Base64. */
data class Picture(val type: String, val data: String) {
    /** As Claude takes it in a message. */
    fun toBlock() = json {
        addProperty("type", "image")
        add("source", json {
            addProperty("type", "base64")
            addProperty("media_type", type)
            addProperty("data", data)
        })
    }

    companion object {
        /** Reads what [toBlock] or Claude itself has written; null when the picture is somewhere else. */
        fun fromBlock(block: JsonObject): Picture? {
            val source = block.get("source") as? JsonObject ?: return null
            return Picture(source.string("media_type") ?: return null, source.string("data") ?: return null)
        }

        /** Reads the pictures that the page sends with a message. */
        fun fromPage(pictures: JsonArray?): List<Picture> = (pictures ?: JsonArray()).filterIsInstance<JsonObject>()
            .map { Picture(it.string("type").orEmpty(), it.string("data").orEmpty()) }
    }
}
