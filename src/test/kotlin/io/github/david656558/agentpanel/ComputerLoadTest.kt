package io.github.david656558.agentpanel

import io.github.david656558.agentpanel.i18n.Language
import io.github.david656558.agentpanel.i18n.Texts
import io.github.david656558.agentpanel.load.ComputerLoad
import io.github.david656558.agentpanel.load.Gpu
import io.github.david656558.agentpanel.load.GpuSensor
import io.github.david656558.agentpanel.load.IntelClients
import io.github.david656558.agentpanel.load.LoadPart
import io.github.david656558.agentpanel.load.Memory
import io.github.david656558.agentpanel.load.MemorySensor
import io.github.david656558.agentpanel.load.ProcessorSensor
import io.github.david656558.agentpanel.settings.ClaudeSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComputerLoadTest {
    private val gigabyte = 1024L * 1024 * 1024

    @After
    fun tearDown() {
        Texts.forced = null
    }

    @Test
    fun `waiting for a disk is no work for the processor`() {
        val ticks = ProcessorSensor.ticks("cpu  100 20 30 800 40 5 5 0 7 0\ncpu0 1 1 1 1 1 1 1 0 0 0")
        assertEquals(ProcessorSensor.Ticks(busy = 160, all = 1000), ticks)
    }

    @Test
    fun `memory that can be given back at once is free`() {
        val memory = MemorySensor.parseLinux("MemTotal:       32600768 kB\nMemFree:         8279988 kB\nMemAvailable:   16814220 kB\nCached:          7950528 kB")
        assertEquals(Memory((32600768L - 16814220) * 1024, 32600768L * 1024), memory)
        assertEquals(48, memory?.percent)
    }

    @Test
    fun `memory of a Mac is counted like in Activity Monitor`() {
        val answer = """
            Mach Virtual Memory Statistics: (page size of 16384 bytes)
            Pages free:                               10000.
            Pages active:                            300000.
            Pages wired down:                        100000.
            Pages purgeable:                          20000.
            File-backed pages:                       150000.
            Anonymous pages:                         320000.
            Pages stored in compressor:              500000.
            Pages occupied by compressor:            110000.
        """.trimIndent()
        assertEquals(Memory(510_000L * 16384, 16 * gigabyte), MemorySensor.parseMac(answer, 16 * gigabyte))
    }

    @Test
    fun `the busiest graphics card counts`() {
        assertEquals(Gpu(61, "NVIDIA", Memory(4 * gigabyte, 8 * gigabyte)), GpuSensor.parseNvidia("7, 512, 6144\n61, 4096, 8192\n"))
        assertEquals(Gpu(7, "NVIDIA"), GpuSensor.parseNvidia("7, [N/A], [N/A]"))
        assertNull(GpuSensor.parseNvidia("[N/A], 512, 6144"))
        assertEquals(Gpu(34, "Apple"), GpuSensor.parseMac("""{"PerformanceStatistics" = {"Tiler Utilization %"=90,"Device Utilization %"=34}}"""))
        assertNull(GpuSensor.parseMac("{}"))
    }

    private fun i915(client: Int, render: Long, video: Long = 0) = IntelClients.parse(
        "pos:\t0\ndrm-driver:\ti915\ndrm-client-id:\t$client\ndrm-pdev:\t0000:00:02.0\ndrm-engine-render:\t$render ns\n" +
            "drm-engine-video:\t$video ns\ndrm-engine-capacity-video:\t2",
    )

    @Test
    fun `the work of an Intel card for all programs is added up`() {
        val second = 1_000_000_000L
        val before = i915(1, 5 * second) + i915(2, 0)
        // The third program has just been started, so what it did before is not known.
        val after = i915(1, 5 * second + second / 5) + i915(2, second / 10, video = second / 5) + i915(3, 9 * second)
        assertEquals(15, IntelClients.busiest(before, after, 2 * second))
        assertEquals(0, IntelClients.busiest(before, emptyMap(), 2 * second))
        assertTrue(IntelClients.parse("pos:\t0\nflags:\t02").isEmpty())
    }

    @Test
    fun `newer Intel cards count in ticks of their own clock`() {
        fun xe(busy: Long, all: Long) = IntelClients.parse("drm-driver:\txe\ndrm-client-id:\t1\ndrm-pdev:\t0000:00:02.0\ndrm-cycles-rcs:\t$busy\ndrm-total-cycles-rcs:\t$all")
        assertEquals(25, IntelClients.busiest(xe(100, 1000), xe(200, 1400), 5))
    }

    @Test
    fun `all that the computer tells is shown and what is not picked is marked`() {
        Texts.forced = Language.RUSSIAN
        val load = ComputerLoad(97, 12, Memory(159 * gigabyte / 10, 311 * gigabyte / 10), null)
        val settings = ClaudeSettings.Values()
        assertEquals(listOf(LoadPart("CPU", 97, "потоков: 12"), LoadPart("RAM", 51, "15,9 из 31,1\u00a0ГБ")), load.parts(settings))
        settings.showCpu = false
        assertEquals(listOf("CPU" to false, "RAM" to true), load.parts(settings).map { it.name to it.picked })
        settings.showLoad = false
        assertEquals(emptyList<LoadPart>(), load.parts(settings))
        assertEquals(listOf(LoadPart.Level.NORMAL, LoadPart.Level.WARNING, LoadPart.Level.CRITICAL), listOf(84, 85, 95).map { LoadPart("CPU", it, "").level })
    }
}
