package io.github.yojen7.permafrost.core.ui.views

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The registry of open dialogs, which the session gate empties ([DialogRegistry.dismissAll]). */
class DialogRegistryTest {

    private val registry = DialogRegistry()

    @Test
    fun `every open dialog is dismissed once, in the order they opened, and none is left`() {
        val dismissed = ArrayList<String>()
        registry.add { dismissed += "first" }
        val closedByUser = DialogRegistry.Entry { dismissed += "closed by the user" }
        registry.add(closedByUser)
        registry.add { dismissed += "third" }
        registry.remove(closedByUser)

        registry.dismissAll()
        registry.dismissAll()

        assertEquals(listOf("first", "third"), dismissed)
        assertEquals(0, registry.size)
    }

    @Test
    fun `a dialog opened by a dialog that is being dismissed is dismissed too`() {
        var late = false
        registry.add { registry.add { late = true } }

        registry.dismissAll()

        assertTrue(late)
        assertEquals(0, registry.size)
    }

    @Test
    fun `a dialog that throws as it is dismissed does not keep the others up`() {
        val dismissed = ArrayList<String>()
        registry.add { dismissed += "first" }
        registry.add { throw IllegalStateException("second") }
        registry.add { throw IllegalArgumentException("third") }
        registry.add { dismissed += "fourth" }

        // The first failure is reported, once all are down
        val thrown = assertThrows(IllegalStateException::class.java) { registry.dismissAll() }

        assertEquals("second", thrown.message)
        assertEquals(listOf("first", "fourth"), dismissed)
        assertEquals(0, registry.size)
        // Nothing is left to dismiss, or to throw again
        registry.dismissAll()
    }
}
