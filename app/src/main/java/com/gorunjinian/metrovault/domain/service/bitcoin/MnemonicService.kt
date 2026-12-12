package com.gorunjinian.metrovault.domain.service.bitcoin

import fr.acinq.bitcoin.DeterministicWallet
import com.gorunjinian.metrovault.domain.bitcoin.carried.Bip39
import fr.acinq.bitcoin.MnemonicCode
import com.gorunjinian.metrovault.domain.service.util.BitcoinUtils
import java.security.SecureRandom

/**
 * Service responsible for BIP39 mnemonic operations.
 * Handles mnemonic validation and fingerprint calculation, and the duress wallet's mnemonic.
 */
class MnemonicService {

    /**
     * Generates a BIP39 mnemonic from system randomness alone.
     *
     * Permafrost makes no wallet seed for the user: seeds are made elsewhere and imported. The one
     * caller is the duress unlock, whose throwaway wallet needs a seed nobody knows
     * (`WalletCreationManager.standInWallet`, which the vault calls).
     *
     * @param wordCount Number of words (12, 15, 18, 21, or 24)
     */
    fun generateMnemonic(wordCount: Int): List<String> {
        // Refuse rather than quietly hand back a phrase of a length the caller did not ask for
        require(wordCount in Bip39.VALID_WORD_COUNTS) { "Unsupported mnemonic word count: $wordCount" }
        // 32 bits of entropy per 3 words: 12 → 16 bytes (128 bits) … 24 → 32 bytes (256 bits)
        val entropy = ByteArray(wordCount * 4 / 3)
        return try {
            SecureRandom().nextBytes(entropy)
            MnemonicCode.toMnemonics(entropy)
        } finally {
            // Securely wipe the entropy from memory
            entropy.fill(0)
        }
    }

    /**
     * Validates a BIP39 mnemonic phrase.
     */
    fun validateMnemonic(words: List<String>): Boolean {
        // English wordlist only (SeedTextRules)
        return SeedTextRules.isValidEnglishMnemonic(words)
    }

    /**
     * Calculates the master fingerprint from mnemonic and passphrase.
     * Used for real-time fingerprint preview in passphrase dialogs.
     *
     * @return 8-character hex fingerprint or null on error
     */
    fun calculateFingerprint(mnemonicWords: List<String>, passphrase: String): String? {
        var seed: ByteArray? = null
        return try {
            seed = SeedTextRules.toSeed(mnemonicWords, passphrase)
            // ByteArray overload: the ByteVector one would leave an unzeroed copy of the seed
            val masterPrivateKey = DeterministicWallet.generate(seed)
            BitcoinUtils.computeFingerprintHex(masterPrivateKey.publicKey)
        } catch (_: Exception) {
            null
        } finally {
            // Securely wipe seed from memory
            seed?.fill(0)
        }
    }
}
