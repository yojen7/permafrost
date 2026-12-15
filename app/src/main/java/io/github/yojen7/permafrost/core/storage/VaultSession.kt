package io.github.yojen7.permafrost.core.storage

import io.github.yojen7.permafrost.data.model.WalletMetadata

/**
 * One open vault, bound to one slot and one slot key from the unlock that opened it. Every read and
 * write of vault data is a call on it, and it can only ever write its own slot.
 *
 * It has no role: nothing here, or anywhere above the storage layer, can ask whether it is the main,
 * the decoy or the duress vault, so no screen and no storage call can depend on it.
 *
 * After [close] every call fails, and a write either finished before the close or is refused after
 * it: close and writes take the same lock.
 */
interface VaultSession {
    val isOpen: Boolean

    /** The metadata of the vault's one wallet, or null when it has none (or the session is closed). */
    fun metadata(): WalletMetadata?

    /**
     * A copy of the BIP-39 entropy of the vault's wallet, in a new array the caller zeroes; null when
     * it has none (or the session is closed).
     */
    fun entropy(): ByteArray?

    /** Whether the vault holds a wallet, a record that no longer reads included. */
    fun hasWallet(): Boolean

    /**
     * Stores [wallet] in an empty vault: a copy of its entropy, which its maker zeroes. False when the
     * vault has one, it doesn't fit, or the write fails.
     */
    fun saveWallet(wallet: StoredWallet): Boolean

    /** Replaces the metadata of the vault's wallet, which must have the same id. */
    fun updateMetadata(metadata: WalletMetadata): Boolean

    /** Empties the vault. Its password stays, and no other vault is read or written. */
    fun deleteWallet(): Boolean

    /**
     * Whether [password] is this vault's, checked against this session only. No device key
     * operation and nothing counted. Runs PBKDF2: call it off the main thread. [password] is
     * zeroed, whatever the outcome.
     */
    fun checkPassword(password: CharArray): Boolean

    /**
     * Changes this vault's password: the old one is checked as in [checkPassword], the new one goes
     * through the device credential prompt, and the vault is sealed again under it in one write.
     * Both arrays are zeroed, whatever the outcome.
     */
    suspend fun changePassword(old: CharArray, new: CharArray): ChangeResult

    /** Zeroes the session's keys and drops its data. */
    fun close()
}

sealed interface ChangeResult {
    data object Changed : ChangeResult
    data object WrongPassword : ChangeResult
    /** The new password can't be used; the text says no more than that. */
    data object Unavailable : ChangeResult
    data object Cancelled : ChangeResult
    data object LockedOut : ChangeResult
    data object Failed : ChangeResult
}
