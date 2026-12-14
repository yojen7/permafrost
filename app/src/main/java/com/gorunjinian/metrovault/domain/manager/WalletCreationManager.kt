package com.gorunjinian.metrovault.domain.manager

import com.gorunjinian.metrovault.core.run.Dispatch
import com.gorunjinian.metrovault.core.run.withContext
import com.gorunjinian.metrovault.core.storage.Sessions
import com.gorunjinian.metrovault.core.storage.StoredWallet
import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.data.model.WalletCreationError
import com.gorunjinian.metrovault.data.model.WalletCreationResult
import com.gorunjinian.metrovault.data.model.WalletMetadata
import com.gorunjinian.metrovault.data.repository.WalletListStore
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService
import com.gorunjinian.metrovault.domain.service.bitcoin.Bip39Seed
import fr.acinq.bitcoin.MnemonicCode
import java.security.SecureRandom
import java.util.UUID

/**
 * Creates the vault's wallet: validates the request against the open session and the one-wallet
 * limit, stores the wallet in the session's vault, and publishes it to the in-memory list.
 */
class WalletCreationManager(
    private val sessions: Sessions,
    private val bitcoinService: BitcoinService,
    private val walletList: WalletListStore
) {

    /**
     * Creates the vault's wallet from a mnemonic.
     *
     * Security model:
     * - A vault holds one wallet, so one seed: a second is refused ([WalletCreationError.VAULT_HAS_WALLET])
     * - What is stored is the mnemonic's BIP-39 entropy, nothing derived from it
     * - The passphrase is never stored: a wallet with one (hasPassphrase=true) asks for it each
     *   time it opens, and the wallet's master fingerprint, recorded here, is what the entered
     *   passphrase must give
     */
    suspend fun createWallet(
        name: String,
        mnemonic: List<String>,
        derivationPath: String,
        passphrase: String,
        accountNumber: Int
    ): WalletCreationResult = withContext(Dispatch.background) {
        try {
            val session = sessions.current()
                ?: return@withContext WalletCreationResult.Error(WalletCreationError.NOT_AUTHENTICATED)

            // One seed per vault. A stored record that no longer reads counts too
            if (session.hasWallet() || walletList.current.isNotEmpty()) {
                return@withContext WalletCreationResult.Error(WalletCreationError.VAULT_HAS_WALLET)
            }

            // The words are the word list's own Strings, so this copies none of them
            val indexes = IntArray(mnemonic.size) { MnemonicCode.englishWordlist.indexOf(mnemonic[it]) }
            val entropy = Bip39Seed.entropy(indexes).also { indexes.fill(0) }
                ?: return@withContext WalletCreationResult.Error(WalletCreationError.INVALID_MNEMONIC)
            val chars = passphrase.toCharArray()
            try {
                val stored = buildWallet(bitcoinService, name, entropy, derivationPath, chars, accountNumber)
                    ?: return@withContext WalletCreationResult.Error(WalletCreationError.WALLET_CREATION_FAILED)

                if (!session.saveWallet(stored)) {
                    return@withContext WalletCreationResult.Error(WalletCreationError.STORAGE_FAILED)
                }
                walletList.add(stored.metadata)
                WalletCreationResult.Success(stored.metadata)
            } finally {
                entropy.fill(0)
                chars.fill('\u0000')
            }
        } catch (e: Exception) {
            WalletCreationResult.Error(WalletCreationError.UNKNOWN_ERROR)
        }
    }

    companion object {
        /** The name every import gets (the import wizard's), and the stand-in wallet too. */
        const val IMPORTED_WALLET_NAME = "Imported Wallet"

        // The import wizard's default length: 12 words
        private const val STAND_IN_ENTROPY = 16

        /**
         * The wallet the session after a duress unlock holds, in RAM only, so Home is not empty: new
         * entropy from system randomness that nobody knows. Everything else is what an import with
         * the wizard's defaults records (name, mainnet account 0, no passphrase), so nothing on
         * screen sets it apart from an ordinary import. The vault zeroes its entropy.
         */
        fun standInWallet(bitcoinService: BitcoinService): StoredWallet? {
            val entropy = ByteArray(STAND_IN_ENTROPY).also { SecureRandom().nextBytes(it) }
            val stored = buildWallet(
                bitcoinService, IMPORTED_WALLET_NAME, entropy,
                DerivationPaths.forNetwork(testnet = false), passphrase = CharArray(0), accountNumber = 0
            )
            if (stored == null) entropy.fill(0)
            return stored
        }

        /**
         * The record of a wallet from its BIP-39 [entropy], which the record holds (not a copy: its
         * maker zeroes it once it is stored), and its metadata, with the master fingerprint
         * [passphrase] gives. Null when the wallet can't be derived. [passphrase] is only read; the
         * seed made from it is zeroed before returning.
         */
        fun buildWallet(
            bitcoinService: BitcoinService,
            name: String,
            entropy: ByteArray,
            derivationPath: String,
            passphrase: CharArray,
            accountNumber: Int
        ): StoredWallet? {
            val fullPath = DerivationPaths.withAccountNumber(derivationPath, accountNumber)
            // The wallet with its passphrase, for the fingerprint the passphrase must give
            val seed = try {
                Bip39Seed.seed(entropy, passphrase)
            } catch (e: IllegalArgumentException) {
                return null
            }
            val fingerprint = try {
                bitcoinService.fingerprint(seed)?.lowercase()
            } finally {
                seed.fill(0)
            } ?: return null
            val metadata = WalletMetadata(
                id = UUID.randomUUID().toString(),
                name = name,
                derivationPath = fullPath,
                masterFingerprint = fingerprint,
                // Asked for on every open; never saved
                hasPassphrase = passphrase.isNotEmpty(),
                createdAt = System.currentTimeMillis(),
                accounts = listOf(accountNumber),
                activeAccountNumber = accountNumber,
            )
            return StoredWallet(entropy, metadata)
        }
    }
}
