package io.github.yojen7.permafrost.core.storage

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
    private const val LEGACY = "permafrost.device.v1"
    private const val ALIAS = "permafrost.device.v2"
    private const val COUNTER = "permafrost.counter.v2"
    private val PAIR = listOf("permafrost.device.v3.a", "permafrost.device.v3.b")
    private const val KEYSTORE = "AndroidKeyStore"

    fun generate(strongBox: Boolean): SecretKey {
        val device = generate(deviceKeySpec(ALIAS, strongBox))
        // The counter key never processes a password. The credential-bound key stays single-use.
        try {
            generateCounter(strongBox)
            return device
        } catch (e: Exception) {
            runCatching { delete() }
            throw e
        }
    }

    fun generatePair(strongBox: Boolean) {
        delete()
        try {
            for (alias in PAIR) {
                val key = generate(deviceKeySpec(alias, strongBox))
                if (strongBox && securityLevel(key) != KeyProperties.SECURITY_LEVEL_STRONGBOX)
                    throw KeyRefusedException("The key is not in StrongBox")
            }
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

    fun preserve(active: Int, strongBox: Boolean) {
        val keep = PAIR[active]
        val ks = keyStore()
        check(ks.containsAlias(keep))
        for (alias in listOf(ALIAS, LEGACY, COUNTER) + PAIR.filter { it != keep })
            if (ks.containsAlias(alias)) ks.deleteEntry(alias)
        generateCounter(strongBox)
    }

    /** A fresh key under the alias [preserve] deleted, so the alias list is setup's again. */
    fun replaceSpare(spare: Int, strongBox: Boolean) {
        val alias = PAIR[spare]
        try {
            val key = generate(deviceKeySpec(alias, strongBox))
            if (strongBox && securityLevel(key) != KeyProperties.SECURITY_LEVEL_STRONGBOX)
                throw KeyRefusedException("The key is not in StrongBox")
        } catch (e: Exception) {
            runCatching { keyStore().let { if (it.containsAlias(alias)) it.deleteEntry(alias) } }
            throw (e as? KeyRefusedException) ?: KeyRefusedException("The key could not be made", e)
        }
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
    fun state(active: Int? = null): DeviceKey.State {
        val ks = keyStore()
        return if (if (active == null) ks.containsAlias(ALIAS) || ks.containsAlias(LEGACY)
            else ks.containsAlias(PAIR[active])) DeviceKey.State.PRESENT else DeviceKey.State.ABSENT
    }

    fun otherKeyPresent(active: Int?): Boolean {
        val ks = keyStore()
        val others = if (active == null) PAIR else listOf(ALIAS, LEGACY) + PAIR.filterIndexed { i, _ -> i != active }
        return others.any { ks.containsAlias(it) }
    }

    fun counterTag(header: ByteArray, active: Int? = null): ByteArray? {
        val ks = keyStore()
        // The credential key's alias, never a file byte, decides whether a tag is required.
        if (active == null && !ks.containsAlias(ALIAS) && ks.containsAlias(LEGACY)) return null
        val key = ks.getKey(COUNTER, null) as? SecretKey ?: throw CounterKeyLostException()
        return Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal(header)
    }

    fun delete() {
        val ks = keyStore()
        for (alias in listOf(ALIAS, LEGACY, COUNTER) + PAIR) {
            if (ks.containsAlias(alias)) ks.deleteEntry(alias)
        }
    }

    fun begin(active: Int? = null): DeviceKey.Operation {
        // No key under the alias: gone
        val key = try {
            val ks = keyStore()
            ks.getKey(active?.let { PAIR[it] } ?: if (ks.containsAlias(ALIAS)) ALIAS else LEGACY, null) as? SecretKey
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
