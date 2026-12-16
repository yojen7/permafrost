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

    override fun unavailable(): DeviceKey.Unavailable? =
        if (context.getSystemService(KeyguardManager::class.java).isDeviceSecure) null
        else DeviceKey.Unavailable.NO_SCREEN_LOCK

    override fun state(): DeviceKey.State = KeystoreHmacKey.state()

    override fun create() {
        KeystoreHmacKey.delete()
        try {
            KeystoreHmacKey.generate(strongBox = false)
        } catch (e: Exception) {
            runCatching { KeystoreHmacKey.delete() }
            throw KeyRefusedException("The key could not be made", e)
        }
    }

    override fun delete() = KeystoreHmacKey.delete()

    override fun counterTag(header: ByteArray) = KeystoreHmacKey.counterTag(header)

    override fun begin(): DeviceKey.Operation = KeystoreHmacKey.begin()

    companion object {
        /** Found in a debug APK's dex, never in a release one's. */
        const val MARKER = "PERMAFROST-NO-STRONGBOX-TEST-KEY"
    }
}
