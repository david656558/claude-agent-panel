package io.github.david656558.agentpanel.load

import com.intellij.openapi.util.SystemInfo
import com.sun.management.OperatingSystemMXBean
import java.io.IOException
import java.lang.management.ManagementFactory
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.io.path.isReadable
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.math.roundToInt

private val SYSTEM = ManagementFactory.getPlatformMXBean(OperatingSystemMXBean::class.java)
private val PROC = Path.of("/proc")

/** The text of a file of the kernel; null when it is not there or not for us. */
private fun Path.textOrNull(): String? = try {
    readText().trim()
} catch (_: IOException) {
    null
}

/** What a system tool prints; null when it is not installed, fails or takes too long. */
private fun output(vararg command: String): String? = try {
    val process = ProcessBuilder(*command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    process.outputStream.close()
    val guard = thread(name = "claude-load-timeout", isDaemon = true) { if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly() }
    val text = process.inputReader().use { it.readText() }
    guard.join()
    text.takeIf { process.exitValue() == 0 }
} catch (_: IOException) {
    null
}

/** How busy all cores together were since the last reading. */
internal class ProcessorSensor {
    internal data class Ticks(val busy: Long, val all: Long)

    private var before: Ticks? = null

    /** Null the first time. */
    fun read(): Int? {
        // Java would count only what a container or a service may use.
        if (!SystemInfo.isLinux) return SYSTEM.cpuLoad.takeIf { it in 0.0..1.0 }?.let { (it * 100).roundToInt() }
        val now = PROC.resolve("stat").textOrNull()?.let(::ticks) ?: return null
        val last = before.also { before = now } ?: return null
        return percent(now.busy - last.busy, now.all - last.all)
    }

    internal companion object {
        /** The first line of /proc/stat: user, nice, system, idle, waiting for a disk, interrupts (2), stolen by the host. */
        fun ticks(stat: String): Ticks? {
            val times = stat.lineSequence().first().split(' ').mapNotNull { it.toLongOrNull() }.take(8)
            if (times.size < 5) return null
            return Ticks(times.sum() - times[3] - times[4], times.sum())
        }
    }
}

private fun percent(part: Long, all: Long): Int = if (all <= 0) 0 else (100.0 * part / all).roundToInt().coerceIn(0, 100)

/** What programs use. Files that the system only keeps at hand do not count, as it gives their place back at once. */
internal object MemorySensor {
    fun read(): Memory? = when {
        SystemInfo.isLinux -> PROC.resolve("meminfo").textOrNull()?.let(::parseLinux)
        SystemInfo.isMac -> output("vm_stat")?.let { parseMac(it, SYSTEM.totalMemorySize) }
        else -> Memory(SYSTEM.totalMemorySize - SYSTEM.freeMemorySize, SYSTEM.totalMemorySize)
    }

    /** /proc/meminfo */
    internal fun parseLinux(text: String): Memory? {
        fun bytes(name: String) = Regex("^$name:\\s+(\\d+) kB", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)?.toLong()?.times(1024)
        val total = bytes("MemTotal") ?: return null
        return Memory(total - (bytes("MemAvailable") ?: return null), total)
    }

    /** The same sum as "Memory Used" in Activity Monitor. */
    internal fun parseMac(text: String, total: Long): Memory? {
        val page = Regex("page size of (\\d+) bytes").find(text)?.groupValues?.get(1)?.toLong() ?: return null
        fun pages(name: String) = Regex("^$name:\\s+(\\d+)", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)?.toLong()
        val programs = (pages("Anonymous pages") ?: return null) - (pages("Pages purgeable") ?: 0)
        return Memory((programs + (pages("Pages wired down") ?: 0) + (pages("Pages occupied by compressor") ?: 0)) * page, total)
    }
}

/** Asks each graphics card in the way that its driver allows without special rights. */
internal class GpuSensor {
    private class Card(val folder: Path) {
        val vendor = folder.resolve("vendor").textOrNull()

        /** A second card in a laptop sleeps most of the time, and asking would wake it up. */
        val sleeps: Boolean get() = folder.resolve("power/runtime_status").textOrNull() == "suspended"
    }

    private val cards: List<Card> = if (!SystemInfo.isLinux) emptyList() else try {
        Path.of("/sys/class/drm").listDirectoryEntries("card*").filter { CARD.matches(it.name) }.map { Card(it.resolve("device")) }
    } catch (_: IOException) {
        emptyList()
    }
    private val intel = IntelClients()

    /** After a few in a row nvidia-smi is not asked again, as it is not installed or does not work. */
    private var nvidiaFailures = 0

    fun read(): Gpu? = when {
        SystemInfo.isLinux -> cards.mapNotNull(::read).maxByOrNull { it.percent }
        SystemInfo.isMac -> output("ioreg", "-r", "-d", "1", "-w", "0", "-c", "IOAccelerator")?.let(::parseMac)
        else -> nvidia()
    }

    private fun read(card: Card): Gpu? = when (card.vendor) {
        NVIDIA -> if (card.sleeps) Gpu(0, "NVIDIA") else nvidia()
        AMD -> if (card.sleeps) Gpu(0, "AMD") else card.folder.resolve("gpu_busy_percent").textOrNull()?.toIntOrNull()?.let { Gpu(it, "AMD", memory(card.folder)) }
        INTEL -> intel.read()?.let { Gpu(it, "Intel") }
        else -> null
    }

    private fun memory(card: Path): Memory? {
        val total = card.resolve("mem_info_vram_total").textOrNull()?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        return Memory(card.resolve("mem_info_vram_used").textOrNull()?.toLongOrNull() ?: return null, total)
    }

    private fun nvidia(): Gpu? {
        if (nvidiaFailures >= 3) return null
        val answer = output("nvidia-smi", "--query-gpu=utilization.gpu,memory.used,memory.total", "--format=csv,noheader,nounits")
        nvidiaFailures = if (answer == null) nvidiaFailures + 1 else 0
        return answer?.let(::parseNvidia)
    }

    internal companion object {
        private const val INTEL = "0x8086"
        private const val AMD = "0x1002"
        private const val NVIDIA = "0x10de"
        private const val MEGABYTE = 1024L * 1024
        private val CARD = Regex("card\\d+")

        /** A line for each card: percent, used and all memory in megabytes. A card can leave out any of them. */
        fun parseNvidia(answer: String): Gpu? = answer.lines().mapNotNull { line ->
            val (percent, used, total) = line.split(',').map { it.trim().toLongOrNull() }.takeIf { it.size == 3 } ?: return@mapNotNull null
            Gpu(percent?.toInt() ?: return@mapNotNull null, "NVIDIA", if (used != null && total != null && total > 0) Memory(used * MEGABYTE, total * MEGABYTE) else null)
        }.maxByOrNull { it.percent }

        fun parseMac(registry: String): Gpu? =
            Regex("\"Device Utilization %\"\\s*=\\s*(\\d+)").findAll(registry).maxOfOrNull { it.groupValues[1].toInt() }?.let { Gpu(it.coerceAtMost(100), "Apple") }
    }
}

/**
 * Intel's driver tells the load of the whole card only to the administrator, but for each program that draws it writes
 * down how long the card has worked for it. Together the user's programs, the desktop among them, are what counts.
 */
internal class IntelClients {
    /** How long an engine of the card has worked for a program, in nanoseconds or, with [clock], in ticks. */
    internal data class Work(val busy: Long, val clock: Long?, val capacity: Int)

    private var files = emptyList<Path>()
    private var searchedAt = 0L
    private var readAt = 0L
    private var before = emptyMap<String, Work>()

    /** Null the first time and when no program tells. */
    fun read(): Int? {
        val now = System.nanoTime()
        if (files.isEmpty() || now - searchedAt > SEARCH_NANOS) {
            files = search()
            searchedAt = now
        }
        // A program can open the card several times and is still counted once.
        val work = HashMap<String, Work>()
        for (file in files) file.textOrNull()?.let { work += parse(it) }
        val percent = if (before.isEmpty()) null else busiest(before, work, now - readAt)
        before = work
        readAt = now
        return percent
    }

    /** The open files of all programs of this user that lead to a graphics card. */
    private fun search(): List<Path> = PROC.toFile().list().orEmpty().filter { it.first().isDigit() }.flatMap { id ->
        val process = PROC.resolve(id)
        process.resolve("fd").toFile().list().orEmpty().filter { number ->
            try {
                Files.readSymbolicLink(process.resolve("fd").resolve(number)).startsWith("/dev/dri")
            } catch (_: IOException) {
                false // Closed in the meantime.
            }
        }.map { process.resolve("fdinfo").resolve(it) }
    }.filter { it.isReadable() }

    internal companion object {
        private const val SEARCH_NANOS = 15_000_000_000L
        private val DRIVERS = setOf("i915", "xe")

        /** The work for one program by its number and the engine. */
        fun parse(info: String): Map<String, Work> {
            val fields = info.lines().filter { ':' in it }.associate { it.substringBefore(':') to it.substringAfter(':').trim() }
            if (fields["drm-driver"] !in DRIVERS) return emptyMap()
            val program = "${fields["drm-pdev"]} ${fields["drm-client-id"] ?: return emptyMap()}"
            fun number(name: String) = fields[name]?.substringBefore(' ')?.toLongOrNull()
            return fields.keys.mapNotNull { name ->
                val engine = name.removePrefix("drm-engine-").removePrefix("drm-cycles-")
                if (engine == name || engine.startsWith("capacity-")) return@mapNotNull null
                "$program $engine" to Work(number(name) ?: return@mapNotNull null, number("drm-total-cycles-$engine"), number("drm-engine-capacity-$engine")?.toInt() ?: 1)
            }.toMap()
        }

        /** The percent of the engine that worked most in the last [nanos]. */
        fun busiest(before: Map<String, Work>, now: Map<String, Work>, nanos: Long): Int =
            now.entries.groupBy { it.key.substringAfterLast(' ') }.values.maxOfOrNull { programs ->
                programs.sumOf { (key, work) ->
                    val last = before[key] ?: return@sumOf 0.0
                    val passed = if (work.clock != null && last.clock != null) work.clock - last.clock else nanos
                    if (passed <= 0) 0.0 else 100.0 * (work.busy - last.busy).coerceAtLeast(0) / passed / work.capacity
                }
            }?.roundToInt()?.coerceIn(0, 100) ?: 0
    }
}
