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

/** Every credential key operation requires an unlocked device and fresh credential confirmation. */
internal object KeystoreHmacKey {
    private const val KEY = "permafrost.device.v3.a"
    // Retired aliases are deletion targets only.
    private val OLD = listOf("permafrost.device.v1", "permafrost.device.v2", "permafrost.device.v3.b")
    private const val COUNTER = "permafrost.counter.v2"
    private const val KEYSTORE = "AndroidKeyStore"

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

    /** An invalidated key can still appear present until [begin]. */
    fun state(): DeviceKey.State = stateOf { keyStore().getKey(KEY, null) }

    /**
     * Absent only when the keystore says that it has no such key: an error may pass, and an absent
     * key offers to erase the vault. containsAlias would answer false for any error.
     */
    internal fun stateOf(key: () -> Any?): DeviceKey.State = try {
        if (key() == null) DeviceKey.State.ABSENT else DeviceKey.State.PRESENT
    } catch (_: Exception) {
        DeviceKey.State.PRESENT
    }

    fun counterTag(header: ByteArray): ByteArray {
        val key = keyStore().getKey(COUNTER, null) as? SecretKey ?: throw CounterKeyLostException()
        return Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal(header)
    }

    fun delete() {
        val ks = keyStore()
        deleteAliases(ks::containsAlias, ks::deleteEntry)
    }

    // Removes without asking first, which is harmless for a missing alias: an error would read as missing
    internal fun deleteAliases(contains: (String) -> Boolean, remove: (String) -> Unit) {
        var failure: Exception? = null
        for (alias in listOf(KEY, COUNTER) + OLD) {
            try {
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

            // Release the secure element slot without waiting for garbage collection.
            override fun abort() {
                runCatching { mac.reset() }
            }
        }
    }

    // Only permanent invalidation warrants Start over. A busy store or locked device can recover.
    internal fun failure(e: Exception, message: String): Exception {
        val invalidated = generateSequence<Throwable>(e) { it.cause?.takeIf { c -> c !== it } }
            .take(8).any { it is KeyPermanentlyInvalidatedException }
        return if (invalidated) KeyLostException(e) else DeviceKeyException(message, e)
    }
}
