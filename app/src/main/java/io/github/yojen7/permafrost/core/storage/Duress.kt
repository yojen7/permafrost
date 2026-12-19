package io.github.yojen7.permafrost.core.storage

import java.security.SecureRandom

/**
 * The duress password: a decoy that destroys its siblings. Setup seals the stand-in wallet into the
 * duress slot. A duress unlock writes the file once, every other slot random bytes and the
 * wrong-password count at zero, and opens its own slot only once that write is durable. No key and
 * no other file of the app is touched, so the settings stay.
 *
 * Not coded against: the device key, the counter key and the salt survive. With root, a copy of the
 * file from before (or its old blocks on flash) and the main password open the main vault again.
 * A rule that wipes more goes here, and to the owner first.
 */
internal object Duress {
    /** The stand-in wallet's body for the duress slot, or null when none could be made. */
    fun standInBody(make: () -> StoredWallet?): ByteArray? {
        val wallet = storageAttempt(make).getOrNull() ?: return null
        return try {
            VaultCrypto.body(wallet)
        } finally {
            wallet.entropy.fill(0)
        }
    }

    /** [file] once its duress [slot] has opened: every other slot random bytes, the count zero. */
    fun destroySiblings(file: VaultFile, slot: Int, random: SecureRandom): VaultFile =
        (0 until VaultFile.SLOTS).filter { it != slot }.fold(file.withFailures(0)) { f, i ->
            f.withSlot(i, ByteArray(VaultFile.SLOT_SIZE).also(random::nextBytes))
        }

    /**
     * What the duress session opens with: the slot's wallet. A vault set up before the stand-in was
     * sealed at setup holds 100 bytes of key material there instead, which open as an empty vault.
     */
    fun body(opened: ByteArray): ByteArray = if (VaultCrypto.metadata(opened) == null) ByteArray(0) else opened
}
