package io.github.david656558.agentpanel

import io.github.david656558.agentpanel.i18n.Language
import io.github.david656558.agentpanel.i18n.Texts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import javax.imageio.ImageIO

class PluginPageTest {
    @After
    fun tearDown() {
        Texts.forced = null
    }

    private fun page(language: Language): String {
        Texts.forced = language
        return PluginPage().getString("plugin.io.github.david656558.agentpanel.description")
    }

    @Test
    fun `every picture is found and fits its place on the page`() {
        for (language in Language.entries) {
            val page = page(language)
            assertTrue("bundles drop this character, so write the symbol itself", '&' !in page)
            val pictures = PICTURE.findAll(page).map { it.destructured }.toList()
            assertEquals(page.split("<table").size - 1, pictures.size)
            for ((width, height, address) in pictures) {
                val image = ImageIO.read(URI(address).toURL())
                assertTrue("$address is ${image.width} x ${image.height}", image.width in width.toInt() - 10..width.toInt() && image.height in height.toInt() - 10..height.toInt())
            }
        }
    }

    @Test
    fun `both languages describe the same things`() {
        val (english, russian) = Language.entries.map { page(it) }
        fun parts(page: String) = Regex("<(h3|li|table)").findAll(page).map { it.groupValues[1] }.toList()
        assertEquals(parts(english), parts(russian))
        assertTrue(Regex("[а-яА-Я]").find(english)?.value, english.none { it in 'а'..'я' })
    }

    private companion object {
        val PICTURE = Regex("""width="(\d+)"><tr><td height="(\d+)" style="background-image:url\(([^)]+)\)""")
    }
}
