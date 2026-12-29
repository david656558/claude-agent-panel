package io.github.david656558.agentpanel

import io.github.david656558.agentpanel.usage.UsageStrip
import org.junit.Assert.assertEquals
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
}
