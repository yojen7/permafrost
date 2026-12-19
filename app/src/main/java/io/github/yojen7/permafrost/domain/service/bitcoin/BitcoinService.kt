package io.github.yojen7.permafrost.domain.service.bitcoin

import io.github.yojen7.permafrost.btc.*
import io.github.yojen7.permafrost.data.model.BitcoinAddress
import io.github.yojen7.permafrost.data.model.DerivedWalletKeys
import io.github.yojen7.permafrost.domain.service.util.BitcoinUtils
import io.github.yojen7.permafrost.signer.chainHash

/** Delegates to [Bip39Seed] and [MasterKey] (seeds, in arrays that are zeroed), and derives addresses. */
@Suppress("unused")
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
        val master = MasterKey.of(seed)
        try {
            BitcoinUtils.computeFingerprintHex(master.key)
        } finally {
            master.wipe()
        }
    } catch (e: Exception) {
        null
    }

    /**
     * The wallet of the BIP-39 [seed], which is only read: its master key ([MasterKey], which the
     * caller wipes), the account key at [derivationPath] and the master fingerprint. Null on error,
     * with nothing kept.
     */
    fun walletFromSeed(seed: ByteArray, derivationPath: String): DerivedWalletKeys? {
        val master = try {
            MasterKey.of(seed)
        } catch (e: Exception) {
            return null
        }
        return try {
            val path = BitcoinUtils.parseDerivationPath(derivationPath)
            val account = master.key.derivePrivateKey(path)
            val accountPublicKey = try {
                account.publishExtendedPublicKey()
            } finally {
                account.wipe()
            }
            val fingerprint = BitcoinUtils.computeFingerprintHex(master.key)
            DerivedWalletKeys(master = master, accountPublicKey = accountPublicKey, fingerprint = fingerprint)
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

            val publicKey = addressKey.publicKey
            val address = Bitcoin.computeP2WpkhAddress(publicKey, chain)

            val fullPath = "${accountPublicKey.path}/$changeIndex/$index"

            BitcoinAddress(
                address = address,
                derivationPath = fullPath,
                index = index,
                isChange = isChange,
                publicKey = publicKey.toHex()
            )
        } catch (_: Exception) {
            null
        }
    }
}
