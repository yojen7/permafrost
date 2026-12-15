package com.gorunjinian.metrovault.domain.service.bitcoin

import com.gorunjinian.metrovault.core.crypto.KeyDerivation
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.KeyPath

/**
 * A BIP-32 master key whose secret is an array the app holds, so that [wipe] zeroes the key
 * bitcoin-kmp works with.
 *
 * bitcoin-kmp's key types are immutable and have no wipe, but `ByteVector` wraps the array it is
 * given without copying it, and `ExtendedPrivateKey` keeps the vectors it is given; MasterKeyTest
 * pins both. So the master key is made here, as `DeterministicWallet.generate` makes it
 * (HMAC-SHA512 with the key "Bitcoin seed"), into one 64-byte array: the secret key is its first
 * half and the chain code its second, both read in place.
 *
 * What [wipe] can't reach: the copies bitcoin-kmp makes as it uses the key (its constructor's
 * check, every public key, every derivation), which it drops unzeroed. A key wiped while in use
 * is refused by the signing gate's public-key check before signing
 * (`SingleSigSigningScope.signingKey`).
 */
class MasterKey private constructor(private val bytes: ByteArray) {

    /** The key; all zero once [wipe]d. */
    val key: DeterministicWallet.ExtendedPrivateKey =
        DeterministicWallet.ExtendedPrivateKey(ByteVector32(bytes, 0), ByteVector32(bytes, 32), 0, KeyPath.empty, 0L)

    /** Zeroes the key's secret and chain code where bitcoin-kmp reads them. */
    fun wipe() = bytes.fill(0)

    companion object {
        private val BITCOIN_SEED = "Bitcoin seed".toByteArray(Charsets.US_ASCII)

        /** The master key of the BIP-39 [seed], which is only read. */
        fun of(seed: ByteArray): MasterKey {
            val bytes = KeyDerivation.hmacSha512(BITCOIN_SEED, seed)
            return try {
                MasterKey(bytes)
            } catch (e: Exception) {
                bytes.fill(0)
                throw e
            }
        }
    }
}
