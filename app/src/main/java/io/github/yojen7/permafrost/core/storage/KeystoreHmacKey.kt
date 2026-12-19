package io.github.yojen7.permafrost.core.storage

import android.hardware.biometrics.BiometricPrompt
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.KeyStore
import kotlin.coroutines.cancellation.CancellationException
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
    private const val KEY = "permafrost.device.v3.a"
    // Names of earlier keys: never made or used now, only deleted
    private val OLD = listOf("permafrost.device.v1", "permafrost.device.v2", "permafrost.device.v3.b")
    private const val COUNTER = "permafrost.counter.v2"
    private const val KEYSTORE = "AndroidKeyStore"

    /** The credential key and the counter key, every earlier key deleted first. */
    fun create(strongBox: Boolean) {
        delete()
        try {
            val key = generate(deviceKeySpec(KEY, strongBox))
            if (strongBox && securityLevel(key) != KeyProperties.SECURITY_LEVEL_STRONGBOX)
                throw KeyRefusedException("The key is not in StrongBox")
            generateCounter(strongBox)
        } catch (e: Exception) {
            runCatching { delete() }
            throw e
        }
    }

    private fun generateCounter(strongBox: Boolean) {
        val counter = generate(KeyGenParameterSpec.Builder(COUNTER, KeyProperties.PURPOSE_SIGN)
            .setKeySize(256)
            .setIsStrongBoxBacked(strongBox)
            .build())
        if (strongBox) requireStrongBoxLevel(securityLevel(counter))
    }

    internal fun requireStrongBoxLevel(level: Int) {
        if (level != KeyProperties.SECURITY_LEVEL_STRONGBOX)
            throw KeyRefusedException("The counter key is not in StrongBox")
    }

    private fun generate(spec: KeyGenParameterSpec): SecretKey {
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
        if (keyStore().containsAlias(KEY)) DeviceKey.State.PRESENT else DeviceKey.State.ABSENT

    fun counterTag(header: ByteArray): ByteArray {
        val key = keyStore().getKey(COUNTER, null) as? SecretKey ?: throw CounterKeyLostException()
        return Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal(header)
    }

    fun delete() {
        val ks = keyStore()
        deleteAliases(ks::containsAlias, ks::deleteEntry)
    }

    internal fun deleteAliases(contains: (String) -> Boolean, remove: (String) -> Unit) {
        var failure: Exception? = null
        for (alias in listOf(KEY, COUNTER) + OLD) {
            try {
                if (!contains(alias)) continue
                remove(alias)
                check(!contains(alias))
            } catch (e: Exception) {
                if (failure == null || e is CancellationException) failure = e
            }
        }
        failure?.let { throw it }
    }

    fun begin(): DeviceKey.Operation {
        val key = try {
            keyStore().getKey(KEY, null) as? SecretKey
        } catch (e: Exception) {
            throw failure(e, "The device key could not be read")
        } ?: throw KeyLostException()
        val mac = Mac.getInstance("HmacSHA256")
        try {
            mac.init(key)
        } catch (e: Exception) {
            throw failure(e, "The device key could not start an operation")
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

    /**
     * What an error of the Keystore means for the vault. Only a key the platform invalidated for good
     * ([KeyPermanentlyInvalidatedException], thrown itself or as a cause) is lost: [KeyLostException].
     * Anything else (the Keystore busy or not answering, the device locked) may pass, and must never
     * lead to "Start over": [DeviceKeyException].
     */
    internal fun failure(e: Exception, message: String): Exception {
        val invalidated = generateSequence<Throwable>(e) { it.cause?.takeIf { c -> c !== it } }
            .take(8).any { it is KeyPermanentlyInvalidatedException }
        return if (invalidated) KeyLostException(e) else DeviceKeyException(message, e)
    }
}
