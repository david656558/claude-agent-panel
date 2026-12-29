package io.github.david656558.agentpanel.cli

import java.awt.Desktop
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** The trash of the system, from which the user can take things back. */
object Trash {
    private const val SECONDS = 20L

    fun move(files: List<Path>) {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH)) {
            for (file in files) if (!Desktop.getDesktop().moveToTrash(file.toFile())) throw IOException("$file cannot be moved to the trash")
            return
        }
        // Java cannot do it on Linux.
        val process = ProcessBuilder(listOf("gio", "trash", "--") + files.map { it.toString() }).redirectErrorStream(true).start()
        if (!process.waitFor(SECONDS, TimeUnit.SECONDS)) {
            process.destroy()
            throw IOException("gio trash does not answer")
        }
        if (process.exitValue() != 0) throw IOException(process.inputReader().readText().trim())
    }
}
