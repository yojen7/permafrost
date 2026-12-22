package io.github.yojen7.permafrost.domain.service.bitcoin

import io.github.yojen7.permafrost.btc.*
import io.github.yojen7.permafrost.data.model.BitcoinAddress
import io.github.yojen7.permafrost.data.model.WalletState
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.signer.chainHash

/** Makes the wallet, or its fingerprint, from a seed that is only read, and derives addresses. */
class BitcoinService {

    /**
     * The master fingerprint of BIP-39 [entropy] with [passphrase], both only read; null when the
     * rules refuse the passphrase ([SeedTextRules]) or on error. The seed is zeroed before returning.
     */
    fun fingerprint(entropy: ByteArray, passphrase: CharArray): String? {
        val seed = try {
            Bip39Seed.seed(entropy, passphrase)
        } catch (e: IllegalArgumentException) {
            return null
        }
        return try {
            fingerprint(seed)
        } finally {
            seed.fill(0)
        }
    }

    /** The master fingerprint of the BIP-39 [seed], which is only read; null on error. */
    fun fingerprint(seed: ByteArray): String? = try {
        val master = DeterministicWallet.generate(seed)
        try {
            BitcoinUtils.computeFingerprintHex(master)
        } finally {
            master.wipe()
        }
    } catch (e: Exception) {
        null
    }

    /**
     * The wallet [name] of the BIP-39 [seed], which is only read: its master key, the account key at
     * [derivationPath] and the master fingerprint. The caller wipes it. Null on error, with nothing kept.
     */
    fun walletFromSeed(name: String, seed: ByteArray, derivationPath: String): WalletState? {
        val master = try {
            DeterministicWallet.generate(seed)
        } catch (e: Exception) {
            return null
        }
        return try {
            val path = BitcoinUtils.parseDerivationPath(derivationPath)
            val account = master.derivePrivateKey(path)
            val accountPublicKey = try {
                account.publishExtendedPublicKey()
            } finally {
                account.wipe()
            }
            WalletState(name, derivationPath, BitcoinUtils.computeFingerprintHex(master), master, accountPublicKey)
        } catch (e: Exception) {
            master.wipe()
            null
        } catch (e: Throwable) {
            master.wipe()
            throw e
        }
    }

    fun generateAddress(
        accountPublicKey: DeterministicWallet.ExtendedPublicKey,
        index: Int,
        isChange: Boolean,
        isTestnet: Boolean = false
    ): BitcoinAddress? {
        return try {
            val chain = chainHash(isTestnet)
            val changeIndex = if (isChange) 1L else 0L
            val addressKey = accountPublicKey
                .derivePublicKey(changeIndex)
                .derivePublicKey(index.toLong())

            BitcoinAddress(Bitcoin.computeP2WpkhAddress(addressKey.publicKey, chain), index, isChange)
        } catch (_: Exception) {
            null
        }
    }
}
