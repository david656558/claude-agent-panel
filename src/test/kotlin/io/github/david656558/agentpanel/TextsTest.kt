package io.github.david656558.agentpanel

import com.google.gson.JsonParser
import io.github.david656558.agentpanel.i18n.Language
import io.github.david656558.agentpanel.i18n.Texts
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.extension
import kotlin.io.path.readText
import kotlin.io.path.walk

class TextsTest {
    private val texts = JsonParser.parseString(Texts.source).asJsonObject.entrySet().associate { (key, both) -> key to both.asJsonArray.map { it.asString } }

    @Test
    fun `every text is there in both languages with the same places for values`() {
        fun places(text: String) = Regex("""\{\d}""").findAll(text).map { it.value }.toSet()
        assertEquals(emptyList<String>(), texts.filter { (_, both) -> both.size != Language.entries.size || both.any { it.isBlank() } || both.map(::places).distinct().size != 1 }.keys.toList())
    }

    @OptIn(ExperimentalPathApi::class)
    @Test
    fun `every text that is asked for exists and every text is asked for`() {
        val sources = Path.of("src/main").walk().filter { it.extension in setOf("kt", "js", "html") }.associateWith { it.readText() }
        val asked = sources.values.flatMap { source -> ASKED.flatMap { it.findAll(source) }.map { it.groupValues[1] } }.toSet()
        assertEquals(emptySet<String>(), asked - texts.keys)
        // Keys also stand in tables, such as the names of the permission modes, or are put together from parts.
        val all = sources.values.joinToString("\n")
        val unused = texts.keys.filterNot { key -> Regex("""["'`]$key["'`]""").containsMatchIn(all) || PARTS.any { key.endsWith(it) && Regex("""["'`]${key.removeSuffix(it)}["'`]""").containsMatchIn(all) } }
        assertEquals(emptyList<String>(), unused)
    }

    private companion object {
        val ASKED = listOf(
            Regex("""\b(?:text|localized|WorktreeException)\("(\w+)""""),
            Regex("""\bt\('(\w+)'"""),
            Regex("""\bactionButton\('(\w+)'"""),
            Regex("""data-(?:t|title|name|hint)="(\w+)""""),
        )

        /** Endings that the page adds: modeAsk + Note, daily + At. */
        val PARTS = listOf("Note", "At")
    }
}
