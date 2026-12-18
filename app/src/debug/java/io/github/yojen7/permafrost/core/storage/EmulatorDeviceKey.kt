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
class EmulatorDeviceKey(private val context: Context) : DeviceKey, DeviceKey.Aliases {

    // Set by setup and by every header read, which may run on different threads (L-7)
    @Volatile
    private var active: Int? = null
    override val aliases: DeviceKey.Aliases get() = this

    override fun select(active: Int?) { require(active == null || active in 0..1); this.active = active }

    override fun createPair(active: Int) {
        select(active)
        try {
            KeystoreHmacKey.generatePair(strongBox = false)
        } catch (e: Exception) {
            throw KeyRefusedException("The keys could not be made", e)
        }
    }

    override fun preserve(active: Int) {
        select(active)
        KeystoreHmacKey.preserve(active, strongBox = false)
    }

    override fun replaceSpare(spare: Int) = KeystoreHmacKey.replaceSpare(spare, strongBox = false)

    override fun unavailable(): DeviceKey.Unavailable? =
        if (context.getSystemService(KeyguardManager::class.java).isDeviceSecure) null
        else DeviceKey.Unavailable.NO_SCREEN_LOCK

    override fun state(): DeviceKey.State = KeystoreHmacKey.state(active)

    override fun otherKeyPresent(): Boolean = KeystoreHmacKey.otherKeyPresent(active)

    override fun create() {
        select(null)
        KeystoreHmacKey.delete()
        try {
            KeystoreHmacKey.generate(strongBox = false)
        } catch (e: Exception) {
            runCatching { KeystoreHmacKey.delete() }
            throw KeyRefusedException("The key could not be made", e)
        }
    }

    override fun delete() { KeystoreHmacKey.delete(); active = null }

    override fun counterTag(header: ByteArray) = KeystoreHmacKey.counterTag(header, active)

    override fun begin(): DeviceKey.Operation = KeystoreHmacKey.begin(active)

    companion object {
        /** Found in a debug APK's dex, never in a release one's. */
        const val MARKER = "PERMAFROST-NO-STRONGBOX-TEST-KEY"
    }
}
