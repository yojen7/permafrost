package io.github.yojen7.permafrost.storage

import android.security.keystore.KeyProperties
import io.github.yojen7.permafrost.core.storage.DeviceKeySpecBuilder
import io.github.yojen7.permafrost.core.storage.deviceKeySpec
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceKeySpecTest {
    private class Fields(val alias: String, val purposes: Int) : DeviceKeySpecBuilder<Fields> {
        var bits: Int? = null
        var strongBox: Boolean? = null
        var authentication: Boolean? = null
        var seconds: Int? = null
        var type: Int? = null
        var unlocked: Boolean? = null
        override fun keySize(bits: Int) { this.bits = bits }
        override fun strongBox(required: Boolean) { strongBox = required }
        override fun authentication(required: Boolean, seconds: Int, type: Int) {
            authentication = required
            this.seconds = seconds
            this.type = type
        }
        override fun unlockedDevice(required: Boolean) { unlocked = required }
        override fun build() = this
    }

    @Test
    fun `release policy requests credential authorization for each StrongBox operation`() {
        val fields = deviceKeySpec("throwaway", true, ::Fields)
        assertEquals("throwaway", fields.alias)
        assertEquals(KeyProperties.PURPOSE_SIGN, fields.purposes)
        assertEquals(256, fields.bits)
        assertEquals(true, fields.strongBox)
        assertEquals(true, fields.authentication)
        assertEquals(0, fields.seconds)
        assertEquals(KeyProperties.AUTH_DEVICE_CREDENTIAL, fields.type)
        assertEquals(true, fields.unlocked)
    }

    @Test
    fun `the probe may change placement without weakening credential authorization`() {
        val fields = deviceKeySpec("probe", false, ::Fields)
        assertEquals(false, fields.strongBox)
        assertEquals(true, fields.authentication)
        assertEquals(0, fields.seconds)
        assertEquals(KeyProperties.AUTH_DEVICE_CREDENTIAL, fields.type)
        assertEquals(true, fields.unlocked)
    }
}
