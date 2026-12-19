package io.github.yojen7.permafrost.core.storage

import android.app.KeyguardManager
import android.content.Context

/**
 * DEBUG BUILDS ONLY (src/debug): the device key for an emulator, which has no StrongBox. The same
 * Keystore key as [StrongBoxDeviceKey], with the same per-operation device-credential auth, so the
 * real prompt and the real invalidation paths run, but placed wherever the emulator's Keystore puts
 * it (TEE or software) and with no check of its security level.
 *
 * The release source set has no such class, and the release APK check looks for [MARKER].
 */
class EmulatorDeviceKey(private val context: Context) : DeviceKey {

    // Set by setup and by every header read, which may run on different threads (L-7)
    @Volatile
    private var active: Int? = null

    override fun select(alias: Int) { require(alias in 0..1); active = alias }

    override fun create(alias: Int) {
        select(alias)
        try {
            KeystoreHmacKey.create(alias, strongBox = false)
        } catch (e: Exception) {
            throw KeyRefusedException("The keys could not be made", e)
        }
    }

    override fun unavailable(): DeviceKey.Unavailable? =
        if (context.getSystemService(KeyguardManager::class.java).isDeviceSecure) null
        else DeviceKey.Unavailable.NO_SCREEN_LOCK

    override fun state(): DeviceKey.State = KeystoreHmacKey.state(active)

    override fun otherKeyPresent(): Boolean = KeystoreHmacKey.otherKeyPresent(active)

    override fun delete() { KeystoreHmacKey.delete(); active = null }

    override fun counterTag(header: ByteArray) = KeystoreHmacKey.counterTag(header)

    override fun begin(): DeviceKey.Operation = KeystoreHmacKey.begin(active)

    companion object {
        /** Found in a debug APK's dex, never in a release one's. */
        const val MARKER = "PERMAFROST-NO-STRONGBOX-TEST-KEY"
    }
}
