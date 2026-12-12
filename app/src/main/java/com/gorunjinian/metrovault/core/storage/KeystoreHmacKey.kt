package com.gorunjinian.metrovault.core.storage

import android.hardware.biometrics.BiometricPrompt
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

/**
 * Android Keystore plumbing for the device key: an HMAC-SHA256 key whose every operation needs the
 * device credential, and only while the device is unlocked. Where the key is placed is up to the
 * caller's [KeyGenParameterSpec.Builder]; [StrongBoxDeviceKey] asks for StrongBox and checks it got it.
 */
internal object KeystoreHmacKey {
    const val ALIAS = "permafrost.device.v1"
    private const val KEYSTORE = "AndroidKeyStore"

    /** The key's spec, without its placement. */
    fun spec(): KeyGenParameterSpec.Builder =
        KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            // 0 seconds: an authentication for every operation, and by the device credential only
            .setUserAuthenticationParameters(0, KeyProperties.AUTH_DEVICE_CREDENTIAL)
            .setUnlockedDeviceRequired(true)

    fun generate(spec: KeyGenParameterSpec): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KEYSTORE)
        generator.init(spec)
        return generator.generateKey()
    }

    fun securityLevel(key: SecretKey): Int {
        val info = SecretKeyFactory.getInstance(key.algorithm, KEYSTORE).getKeySpec(key, KeyInfo::class.java) as KeyInfo
        return info.securityLevel
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    /** Present or absent. An invalidated key shows up only when [begin] uses it. */
    fun state(): DeviceKey.State =
        if (keyStore().containsAlias(ALIAS)) DeviceKey.State.PRESENT else DeviceKey.State.ABSENT

    fun delete() {
        val ks = keyStore()
        if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS)
    }

    fun begin(): DeviceKey.Operation {
        val key = try {
            keyStore().getKey(ALIAS, null) as? SecretKey
        } catch (e: Exception) {
            throw KeyLostException(e)
        } ?: throw KeyLostException()
        val mac = Mac.getInstance("HmacSHA256")
        try {
            mac.init(key)
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw KeyLostException(e)
        } catch (e: Exception) {
            throw DeviceKeyException("The device key could not start an operation", e)
        }
        return object : DeviceKey.Operation {
            override val cryptoObject = BiometricPrompt.CryptoObject(mac)

            override fun finish(input: ByteArray): ByteArray = try {
                mac.doFinal(input)
            } catch (e: Exception) {
                throw DeviceKeyException("The device key refused the operation", e)
            }

            // Resetting the Mac aborts its Keystore operation, which frees the slot in the secure
            // element without waiting for the object to be collected
            override fun abort() {
                runCatching { mac.reset() }
            }
        }
    }
}
