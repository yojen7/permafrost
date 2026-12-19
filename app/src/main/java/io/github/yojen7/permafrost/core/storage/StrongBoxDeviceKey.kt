package io.github.yojen7.permafrost.core.storage

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager

/**
 * The device key as an Android Keystore key ([KeystoreHmacKey]): in StrongBox when [strongBox], else
 * wherever the Keystore puts it. Setup needs StrongBox and a screen lock.
 */
abstract class KeystoreDeviceKey(protected val context: Context, private val strongBox: Boolean) : DeviceKey {

    override fun create() {
        try {
            KeystoreHmacKey.create(strongBox)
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

    override fun state(): DeviceKey.State = KeystoreHmacKey.state()

    override fun delete() = KeystoreHmacKey.delete()

    override fun counterTag(header: ByteArray) = KeystoreHmacKey.counterTag(header)

    override fun begin(): DeviceKey.Operation = KeystoreHmacKey.begin()
}

/**
 * The device key in StrongBox, the only [DeviceKey] of a release build. There is no fallback: on a
 * device without StrongBox, setup refuses, and a key that does not report the StrongBox security
 * level after it was made is deleted and refused, so even a wrongly built app cannot keep a seed
 * under a weaker key.
 */
class StrongBoxDeviceKey(context: Context) : KeystoreDeviceKey(context, strongBox = true)
