package io.github.david656558.agentpanel.panel

import io.github.david656558.agentpanel.cli.Picture
import io.github.david656558.agentpanel.i18n.text
import java.awt.Image
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Base64
import javax.imageio.ImageIO

/** Pictures in the clipboard that the page cannot get by itself: copied files, and pictures in formats of the system. */
object CopiedPictures {
    private const val MAX_BYTES = 40L * 1024 * 1024
    private val TYPES = mapOf("png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "gif" to "image/gif", "webp" to "image/webp", "bmp" to "image/bmp")

    /** The message of an [IOException] is meant for the user. */
    fun read(copied: Transferable): List<Picture> = try {
        if (copied.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
            (copied.getTransferData(DataFlavor.javaFileListFlavor) as List<*>).filterIsInstance<File>().mapNotNull(::read)
        } else if (copied.isDataFlavorSupported(DataFlavor.imageFlavor)) {
            listOf(Picture("image/png", encode(png(copied.getTransferData(DataFlavor.imageFlavor) as Image))))
        } else emptyList()
    } catch (e: UnsupportedFlavorException) {
        // Another program has copied something in the meantime.
        throw IOException(text("badPicture"), e)
    }

    private fun read(file: File): Picture? {
        val type = TYPES[file.extension.lowercase()] ?: return null
        if (file.length() > MAX_BYTES) throw IOException(text("largePicture", file.name, MAX_BYTES / 1024 / 1024))
        return Picture(type, encode(file.readBytes()))
    }

    private fun encode(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    private fun png(image: Image): ByteArray {
        val drawn = image as? BufferedImage ?: BufferedImage(image.getWidth(null), image.getHeight(null), BufferedImage.TYPE_INT_ARGB).apply {
            val graphics = createGraphics()
            graphics.drawImage(image, 0, 0, null)
            graphics.dispose()
        }
        return ByteArrayOutputStream().also { if (!ImageIO.write(drawn, "png", it)) throw IOException(text("badPicture")) }.toByteArray()
    }
}
