package io.github.yojen7.permafrost.core.storage

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException

/**
 * The device key in StrongBox, the only [DeviceKey] of a release build. There is no fallback: on a
 * device without StrongBox, setup refuses, and a key that does not report the StrongBox security
 * level after it was made is deleted and refused, so even a wrongly built app cannot keep a seed
 * under a weaker key.
 */
class StrongBoxDeviceKey(private val context: Context) : DeviceKey {

    override fun unavailable(): DeviceKey.Unavailable? = when {
        !context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE) ->
            DeviceKey.Unavailable.NO_STRONGBOX
        !context.getSystemService(KeyguardManager::class.java).isDeviceSecure ->
            DeviceKey.Unavailable.NO_SCREEN_LOCK
        else -> null
    }

    override fun state(): DeviceKey.State = KeystoreHmacKey.state()

    override fun create() {
        KeystoreHmacKey.delete()
        val key = try {
            KeystoreHmacKey.generate(strongBox = true)
        } catch (e: Exception) {
            runCatching { KeystoreHmacKey.delete() }
            val strongBox = generateSequence<Throwable>(e) { it.cause?.takeIf { c -> c !== it } }
                .take(8).any { it is StrongBoxUnavailableException }
            throw KeyRefusedException(if (strongBox) "StrongBox cannot hold the key" else "The key could not be made", e)
        }
        val level = runCatching { KeystoreHmacKey.securityLevel(key) }.getOrNull()
        if (level != KeyProperties.SECURITY_LEVEL_STRONGBOX) {
            runCatching { KeystoreHmacKey.delete() }
            throw KeyRefusedException("The key is not in StrongBox")
        }
    }

    override fun delete() = KeystoreHmacKey.delete()

    override fun counterTag(header: ByteArray) = KeystoreHmacKey.counterTag(header)

    override fun begin(): DeviceKey.Operation = KeystoreHmacKey.begin()
}
