package io.github.david656558.agentpanel.load

import com.google.gson.JsonArray
import io.github.david656558.agentpanel.cli.json
import io.github.david656558.agentpanel.i18n.Texts
import io.github.david656558.agentpanel.i18n.text
import io.github.david656558.agentpanel.settings.ClaudeSettings
import kotlin.math.roundToInt

/** Memory in bytes. */
data class Memory(val used: Long, val total: Long) {
    val percent: Int get() = (100.0 * used / total).roundToInt()

    /** For example "15.9 of 31.1 GB", counted as system monitors do. */
    override fun toString(): String {
        fun gigabytes(bytes: Long) = String.format(Texts.language.locale, "%.1f", bytes / 1024.0 / 1024 / 1024)
        return text("memoryOf", gigabytes(used), gigabytes(total))
    }
}

/** The busiest graphics card. */
data class Gpu(val percent: Int, val name: String, val memory: Memory? = null)

/** How busy the computer is. What it does not tell is null. */
data class ComputerLoad(val cpu: Int?, val threads: Int, val memory: Memory?, val gpu: Gpu?) {
    /** The parts that the user wants to see. */
    fun parts(settings: ClaudeSettings.Values = ClaudeSettings.getInstance().state): List<LoadPart> = listOfNotNull(
        cpu?.takeIf { settings.showCpu }?.let { LoadPart("CPU", it, text("threads", threads)) },
        gpu?.takeIf { settings.showGpu }?.let { LoadPart("GPU", it.percent, it.memory?.toString() ?: it.name) },
        memory?.takeIf { settings.showMemory }?.let { LoadPart("RAM", it.percent, it.toString()) },
    )
}

/** One meter in the status bar, its card and the panel. */
data class LoadPart(val name: String, val percent: Int, val detail: String) {
    enum class Level { NORMAL, WARNING, CRITICAL }

    val level: Level get() = if (percent >= CRITICAL_PERCENT) Level.CRITICAL else if (percent >= WARNING_PERCENT) Level.WARNING else Level.NORMAL

    companion object {
        private const val WARNING_PERCENT = 85
        private const val CRITICAL_PERCENT = 95

        fun toJson(parts: List<LoadPart>) = JsonArray().apply {
            for (part in parts) add(json {
                addProperty("name", part.name)
                addProperty("percent", part.percent)
                addProperty("detail", part.detail)
                addProperty("level", if (part.level == Level.NORMAL) "" else part.level.name.lowercase())
            })
        }
    }
}
