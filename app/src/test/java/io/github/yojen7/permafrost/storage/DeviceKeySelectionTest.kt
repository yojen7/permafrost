package io.github.yojen7.permafrost.storage

import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

/**
 * L-7: the alias a keystore device key has selected is written by setup and by every header read,
 * which may run on different threads; readers must see the latest. The field is volatile in each
 * implementation the build holds (the emulator's only in debug builds).
 */
class DeviceKeySelectionTest {
    @Test
    fun `the selected alias is volatile in every keystore device key`() {
        val names = listOf("StrongBoxDeviceKey", "EmulatorDeviceKey")
        val classes = names.mapNotNull { runCatching { Class.forName("io.github.yojen7.permafrost.core.storage.$it") }.getOrNull() }
        assertTrue(classes.any { it.simpleName == "StrongBoxDeviceKey" })
        for (c in classes) assertTrue(c.simpleName, Modifier.isVolatile(c.getDeclaredField("active").modifiers))
    }
}
