package io.github.yojen7.permafrost.storage

import android.content.ContextWrapper
import io.github.yojen7.permafrost.core.storage.DeviceKeyFactory
import io.github.yojen7.permafrost.core.storage.StrongBoxDeviceKey
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Release unit tests (testReleaseUnitTest): a release build makes the StrongBox key and nothing
 * else, and has no emulator key to make (STRONGBOX-DESIGN.md section 7.1, check 2).
 */
class ReleaseDeviceKeyTest {

    @Test
    fun `a release build makes only the StrongBox key and shows no banner`() {
        val context = ContextWrapper(null)
        assertTrue(DeviceKeyFactory.create(context) is StrongBoxDeviceKey)
        assertNull(DeviceKeyFactory.banner(context))
    }

    @Test
    fun `a release build has no emulator key`() {
        assertThrows(ClassNotFoundException::class.java) {
            Class.forName("io.github.yojen7.permafrost.core.storage.EmulatorDeviceKey")
        }
    }
}
