package io.github.yojen7.permafrost.core.storage

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/** The app and its independent probe request the same credential policy. */
internal interface DeviceKeySpecBuilder<T> {
    fun keySize(bits: Int)
    fun strongBox(required: Boolean)
    fun authentication(required: Boolean, seconds: Int, type: Int)
    fun unlockedDevice(required: Boolean)
    fun build(): T
}

/** The injectable builder lets JVM tests inspect every requested field without platform stubs. */
internal fun <T> deviceKeySpec(
    alias: String,
    strongBox: Boolean,
    create: (String, Int) -> DeviceKeySpecBuilder<T>,
): T {
    val builder = create(alias, KeyProperties.PURPOSE_SIGN)
    builder.keySize(256)
    builder.strongBox(strongBox)
    builder.authentication(true, 0, KeyProperties.AUTH_DEVICE_CREDENTIAL)
    builder.unlockedDevice(true)
    return builder.build()
}

internal fun deviceKeySpec(alias: String, strongBox: Boolean): KeyGenParameterSpec =
    deviceKeySpec(alias, strongBox) { name, purposes ->
        val builder = KeyGenParameterSpec.Builder(name, purposes)
        object : DeviceKeySpecBuilder<KeyGenParameterSpec> {
            override fun keySize(bits: Int) { builder.setKeySize(bits) }
            override fun strongBox(required: Boolean) { builder.setIsStrongBoxBacked(required) }
            override fun authentication(required: Boolean, seconds: Int, type: Int) {
                builder.setUserAuthenticationRequired(required)
                builder.setUserAuthenticationParameters(seconds, type)
            }
            override fun unlockedDevice(required: Boolean) { builder.setUnlockedDeviceRequired(required) }
            override fun build(): KeyGenParameterSpec = builder.build()
        }
    }
