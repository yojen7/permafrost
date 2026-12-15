package io.github.yojen7.permafrost.core.storage

import android.content.Context
import android.content.pm.PackageManager

/**
 * DEBUG BUILDS ONLY (src/debug). The StrongBox key where the device has StrongBox, else the
 * emulator's key. The release source set's DeviceKeyFactory returns the StrongBox key only.
 */
object DeviceKeyFactory {
    fun create(context: Context): DeviceKey =
        if (hasStrongBox(context)) StrongBoxDeviceKey(context) else EmulatorDeviceKey(context)

    /** The banner setup and unlock show in a debug build. */
    fun banner(context: Context): String? =
        if (hasStrongBox(context)) "DEBUG BUILD"
        else "DEBUG BUILD: key is not in StrongBox (${EmulatorDeviceKey.MARKER})"

    private fun hasStrongBox(context: Context) =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
}
