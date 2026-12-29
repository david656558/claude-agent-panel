package io.github.david656558.agentpanel

import io.github.david656558.agentpanel.i18n.Texts
import java.util.ListResourceBundle

/**
 * The description for Settings | Plugins, in the language of the plugin. That page loads pictures only by a full
 * address, and the address of the plugin's own files is known only when it runs. Hence a bundle: the IDE looks for a
 * translated description in it.
 *
 * The pictures are backgrounds of tables, because around an `img` the page leaves a gap and may stop wrapping its text.
 */
class PluginPage : ListResourceBundle() {
    override fun getContents(): Array<Array<Any>> {
        val page = checkNotNull(javaClass.getResource("/about/${Texts.language.code}/description.html")).readText()
        val withPictures = PICTURE.replace(page) { "url(${javaClass.getResource("/about/${Texts.language.code}/${it.groupValues[1]}")})" }
        return arrayOf(arrayOf("plugin.io.github.david656558.agentpanel.description", withPictures))
    }

    private companion object {
        val PICTURE = Regex("""url\(([^)]+)\)""")
    }
}
