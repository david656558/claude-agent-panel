package io.github.david656558.agentpanel

import io.github.david656558.agentpanel.load.LoadPart
import io.github.david656558.agentpanel.usage.UsageStrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.accessibility.AccessibleRole

class UsageStripTest {
    @Test
    fun `the strip can be described to a screen reader`() {
        val context = UsageStrip().accessibleContext
        assertEquals(AccessibleRole.PUSH_BUTTON, context.accessibleRole)
        context.accessibleName = "Claude Usage"
        assertEquals("Claude Usage", context.accessibleName)
    }

    @Test
    fun `the strip shows only the picked parts of the load`() {
        val strip = UsageStrip()
        fun width(vararg parts: LoadPart) = strip.apply { load = parts.toList() }.preferredSize.width
        val processor = LoadPart("CPU", 16, "")
        val memory = LoadPart("RAM", 44, "")
        assertEquals(width(), width(processor.copy(picked = false), memory.copy(picked = false)))
        assertEquals(width(memory), width(processor.copy(picked = false), memory))
        assertTrue(width(processor, memory) > width(memory))
    }
}
