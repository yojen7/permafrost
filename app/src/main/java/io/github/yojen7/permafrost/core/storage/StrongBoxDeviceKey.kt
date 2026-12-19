package io.github.yojen7.permafrost.core.storage

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager

/**
 * The device key in StrongBox, the only [DeviceKey] of a release build. There is no fallback: on a
 * device without StrongBox, setup refuses, and a key that does not report the StrongBox security
 * level after it was made is deleted and refused, so even a wrongly built app cannot keep a seed
 * under a weaker key.
 */
class StrongBoxDeviceKey(private val context: Context) : DeviceKey {

    // Set by setup and by every header read, which may run on different threads
    @Volatile
    private var active: Int? = null

    override fun select(alias: Int) { require(alias in 0..1); active = alias }

    override fun create(alias: Int) {
        select(alias)
        try {
            KeystoreHmacKey.create(alias, strongBox = true)
        } catch (e: Exception) {
            throw KeyRefusedException("The keys could not be made", e)
        }
    }

    override fun unavailable(): DeviceKey.Unavailable? = when {
        !context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE) ->
            DeviceKey.Unavailable.NO_STRONGBOX
        !context.getSystemService(KeyguardManager::class.java).isDeviceSecure ->
            DeviceKey.Unavailable.NO_SCREEN_LOCK
        else -> null
    }

    override fun state(): DeviceKey.State = KeystoreHmacKey.state(active)

    override fun otherKeyPresent(): Boolean = KeystoreHmacKey.otherKeyPresent(active)

    override fun delete() { KeystoreHmacKey.delete(); active = null }

    override fun counterTag(header: ByteArray) = KeystoreHmacKey.counterTag(header)

    override fun begin(): DeviceKey.Operation = KeystoreHmacKey.begin(active)
}
