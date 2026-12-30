package io.github.david656558.agentpanel.cli

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.util.UUID

/** Something the user says to Claude. Claude saves it under [id] and also reports by it what becomes of the prompt. */
data class Prompt(val text: String, val pictures: List<Picture> = emptyList(), val id: String = UUID.randomUUID().toString()) {
    val isEmpty: Boolean get() = text.isBlank() && pictures.isEmpty()

    companion object {
        /** Reads what the page sends. */
        fun fromPage(message: JsonObject) = Prompt(
            message.string("text").orEmpty().trim(),
            Picture.fromPage(message.get("pictures") as? JsonArray),
            message.string("id") ?: UUID.randomUUID().toString(),
        )
    }
}
