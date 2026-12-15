package io.github.yojen7.permafrost.core.storage

import android.content.Context

/** Release builds: the StrongBox key and nothing else. No banner. */
object DeviceKeyFactory {
    fun create(context: Context): DeviceKey = StrongBoxDeviceKey(context)

    @Suppress("UNUSED_PARAMETER")
    fun banner(context: Context): String? = null
}
