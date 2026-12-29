package io.github.david656558.agentpanel

import io.github.david656558.agentpanel.cli.Picture
import io.github.david656558.agentpanel.i18n.text
import io.github.david656558.agentpanel.panel.CopiedPictures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.Color
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Base64
import javax.imageio.ImageIO

class CopiedPicturesTest {
    @get:Rule
    val temp = TemporaryFolder()

    private class Copied(private val flavor: DataFlavor, private val content: Any) : Transferable {
        override fun getTransferDataFlavors() = arrayOf(flavor)
        override fun isDataFlavorSupported(asked: DataFlavor) = asked == flavor
        override fun getTransferData(asked: DataFlavor) = content
    }

    private val drawn = BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB).apply { setRGB(1, 1, Color.RED.rgb) }

    @Test
    fun `a copied picture becomes a PNG`() {
        val picture = CopiedPictures.read(Copied(DataFlavor.imageFlavor, drawn)).single()
        assertEquals("image/png", picture.type)
        val read = ImageIO.read(Base64.getDecoder().decode(picture.data).inputStream())
        assertEquals(listOf(3, 2, Color.RED.rgb), listOf(read.width, read.height, read.getRGB(1, 1)))
    }

    @Test
    fun `of copied files only the pictures are taken`() {
        val photo = temp.newFile("Photo.JPG").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val copied = Copied(DataFlavor.javaFileListFlavor, listOf(temp.newFile("notes.txt"), photo))
        assertEquals(listOf(Picture("image/jpeg", "AQID")), CopiedPictures.read(copied))
        assertEquals(emptyList<Picture>(), CopiedPictures.read(StringSelection("/home/me/a.png")))
    }

    @Test
    fun `a file that is too large is named`() {
        val scan = temp.newFile("scan.png")
        RandomAccessFile(scan, "rw").use { it.setLength(41L * 1024 * 1024) }
        val problem = assertThrows(IOException::class.java) { CopiedPictures.read(Copied(DataFlavor.javaFileListFlavor, listOf(scan))) }
        assertEquals(text("largePicture", "scan.png", 40), problem.message)
    }
}
