package com.gorunjinian.metrovault.domain.service.bitcoin

import fr.acinq.bitcoin.*
import com.gorunjinian.metrovault.data.model.BitcoinAddress
import com.gorunjinian.metrovault.domain.bitcoin.carried.ScriptType
import com.gorunjinian.metrovault.domain.service.util.BitcoinUtils
import com.gorunjinian.metrovault.domain.service.util.WalletConstants

/**
 * Service responsible for Bitcoin address operations.
 * Handles address generation, address verification, and address key retrieval.
 */
class AddressService {

    /**
     * Generates a Bitcoin address from an account public key.
     */
    fun generateAddress(
        accountPublicKey: DeterministicWallet.ExtendedPublicKey,
        index: Int,
        isChange: Boolean,
        scriptType: ScriptType,
        isTestnet: Boolean = false
    ): BitcoinAddress? {
        return try {
            val chainHash = BitcoinUtils.getChainHash(isTestnet)
            val changeIndex = if (isChange) 1L else 0L
            val addressKey = accountPublicKey
                .derivePublicKey(changeIndex)
                .derivePublicKey(index.toLong())

            val publicKey = addressKey.publicKey
            val address = encodeAddress(publicKey, scriptType, chainHash)

            val fullPath = "${accountPublicKey.path}/$changeIndex/$index"

            BitcoinAddress(
                address = address,
                derivationPath = fullPath,
                index = index,
                isChange = isChange,
                publicKey = publicKey.toHex(),
                scriptType = scriptType
            )
        } catch (_: Exception) {
            null
        }
    }
    /**
     * Checks if an address belongs to the wallet by scanning derived addresses.
     *
     * Compared as output scripts: [address] is decoded on the wallet's network and its script is
     * matched byte for byte against the wallet's ([findScripts]). A string that is not a valid
     * address there belongs to no wallet. Comparing the text would be wrong for Base58, which is
     * case-sensitive: a string that differs from one of ours only in case is another address.
     */
    fun checkAddressBelongsToWallet(
        address: String,
        accountPublicKey: DeterministicWallet.ExtendedPublicKey,
        scriptType: ScriptType,
        isTestnet: Boolean = false,
        scanRange: Int = WalletConstants.SINGLE_SIG_ADDRESS_GAP
    ): AddressCheckResult? {
        return try {
            val script = OutputScripts.scriptOf(address, BitcoinUtils.getChainHash(isTestnet))
                ?: return AddressCheckResult(false, null, null, null)
            findScripts(setOf(script), accountPublicKey, scriptType, scanRange)[script]
                ?: AddressCheckResult(false, null, null, null)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Finds each of [scripts] among the output scripts of the wallet's first [scanRange] receive
     * and change addresses, comparing bytes, in one pass that stops once all are found. The gap scan
     * of the review and of the signing gate (`SingleSigSigningScope.place`), and
     * [checkAddressBelongsToWallet]'s.
     */
    internal fun findScripts(
        scripts: Set<ByteVector>,
        accountPublicKey: DeterministicWallet.ExtendedPublicKey,
        scriptType: ScriptType,
        scanRange: Int = WalletConstants.SINGLE_SIG_ADDRESS_GAP
    ): Map<ByteVector, AddressCheckResult> {
        val found = HashMap<ByteVector, AddressCheckResult>()
        if (scripts.isEmpty()) return found
        for (changeIndex in 0L..1L) {
            val branch = runCatching { accountPublicKey.derivePublicKey(changeIndex) }.getOrNull() ?: continue
            for (index in 0 until scanRange) {
                // Derivation fails for about one index in 2^127; such an index has no script
                val script = runCatching {
                    createScriptPubKey(branch.derivePublicKey(index.toLong()).publicKey, scriptType)
                }.getOrNull() ?: continue
                if (script in scripts && script !in found) {
                    found[script] = AddressCheckResult(
                        belongs = true,
                        derivationPath = "${accountPublicKey.path}/$changeIndex/$index",
                        index = index,
                        isChange = changeIndex == 1L
                    )
                    if (found.size == scripts.size) return found
                }
            }
        }
        return found
    }

    /** Permafrost's wallets are BIP-84 only. */
    private fun encodeAddress(publicKey: PublicKey, scriptType: ScriptType, chainHash: BlockHash): String = when (scriptType) {
        ScriptType.P2WPKH -> Bitcoin.computeP2WpkhAddress(publicKey, chainHash)
    }

    /** The scriptPubKey the wallet makes for [publicKey]: P2WPKH. */
    fun createScriptPubKey(publicKey: PublicKey, scriptType: ScriptType): ByteVector? = when (scriptType) {
        ScriptType.P2WPKH -> runCatching { Script.write(Script.pay2wpkh(publicKey)).byteVector() }.getOrNull()
    }
}

/**
 * Result of checking if an address belongs to a wallet.
 */
data class AddressCheckResult(
    val belongs: Boolean,
    val derivationPath: String?,
    val index: Int?,
    val isChange: Boolean?
)
