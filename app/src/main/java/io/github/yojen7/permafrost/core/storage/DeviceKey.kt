package io.github.yojen7.permafrost.core.storage

import android.hardware.biometrics.BiometricPrompt

/**
 * The device's part of every app-password guess: one key held by the secure element, usable only
 * after the device credential (PIN or password) was confirmed for that one operation. [Vault] mixes
 * it into the password KDF:
 *
 * ```
 * pre       = PBKDF2(password, salt)
 * stretched = Operation.finish(pre)      (one operation, one credential prompt)
 * ```
 *
 * This interface is the only way to the key, and it is the whole of the StrongBox step: an
 * implementation decides what [Operation.finish] does with its 32 bytes. [StrongBoxDeviceKey] is an
 * HMAC-SHA256 key in StrongBox. The design's variant W (an AES-256-GCM key that unwraps a device
 * secret once per operation, then HMAC in software) would be another implementation of this
 * interface and change nothing else.
 *
 * Release builds hold one implementation, [StrongBoxDeviceKey], chosen by `DeviceKeyFactory` in the
 * release source set. Debug builds add one for the emulator, which has no StrongBox.
 */
interface DeviceKey {

    /** Why setup cannot run on this device. */
    enum class Unavailable { NO_STRONGBOX, NO_SCREEN_LOCK }

    /** Whether the key is there. A key the platform invalidated may also show up only at [begin]. */
    enum class State { PRESENT, ABSENT, INVALIDATED }

    /** Null when a key may be created here; otherwise why not. */
    fun unavailable(): Unavailable?

    /** New implementations prepare two aliases. Null retains the original single-key format. */
    val aliases: Aliases? get() = null

    interface Aliases {
        /** Creates both credential keys and a counter key, selecting [active]. */
        fun createPair(active: Int)
        /** Selects the header's key without creating, deleting or using it. Null is a legacy file. */
        fun select(active: Int?)
        /** Deletes every other credential key and replaces the counter key without prompting. */
        fun preserve(active: Int)
        /**
         * Creates a fresh credential key under [spare], the alias [preserve] has just deleted, without
         * prompting and without selecting it: the keystore then holds the same aliases as after setup.
         * The key is new; nothing the deleted key protected opens with it.
         * @throws KeyRefusedException when the secure element will not hold it; it is then deleted
         */
        fun replaceSpare(spare: Int)
    }

    fun state(): State

    /**
     * Whether a credential key other than the selected one is there: the other alias of a pair, or
     * any pair key when a legacy key is selected, or a legacy key when a pair key is. Lets a header
     * byte that names a missing key be told from a lost key (L-6).
     */
    fun otherKeyPresent(): Boolean = false

    /**
     * Creates the key, replacing any earlier one. Leaves no key behind when it fails.
     * @throws KeyRefusedException when the secure element will not hold it
     */
    fun create()

    /** Deletes the key; nothing when there is none. After this no vault slot can be opened by anyone. */
    fun delete()

    /**
     * HMAC of the public header using a separate key, usable before the credential prompt.
     * Null selects the original untagged format for legacy keys only. Errors must throw.
     */
    fun counterTag(header: ByteArray): ByteArray? = null

    /**
     * Starts one operation. It is usable once the device credential has been confirmed through a
     * prompt bound to [Operation.cryptoObject].
     * @throws KeyLostException when the key is gone or permanently invalidated
     * @throws DeviceKeyException when the operation cannot start for another reason
     */
    fun begin(): Operation

    interface Operation {
        /** What the system prompt binds to. Null only for the JVM test fake. */
        val cryptoObject: BiometricPrompt.CryptoObject?

        /**
         * 32 bytes from [input]; valid once, after the prompt succeeded.
         * @throws DeviceKeyException when the secure element refuses
         */
        fun finish(input: ByteArray): ByteArray

        /** Ends the operation without a result. */
        fun abort()
    }
}

/** The key is gone or permanently invalidated: no vault on this device can be opened again. */
class KeyLostException(cause: Throwable? = null) : Exception("The device key is gone", cause)

/** The password key remains, but the authenticated file header can no longer be checked. */
internal class CounterKeyLostException : Exception("The counter key is gone")

/** The secure element would not create or hold the key. */
class KeyRefusedException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** An operation could not start or finish, for a reason that may pass (the device was locked, say). */
class DeviceKeyException(message: String, cause: Throwable? = null) : Exception(message, cause)
