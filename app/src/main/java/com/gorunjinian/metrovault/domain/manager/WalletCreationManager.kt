package com.gorunjinian.metrovault.domain.manager

import com.gorunjinian.metrovault.core.run.Dispatch
import com.gorunjinian.metrovault.core.run.withContext
import com.gorunjinian.metrovault.core.storage.Sessions
import com.gorunjinian.metrovault.core.storage.StoredWallet
import com.gorunjinian.metrovault.data.model.DerivationPaths
import com.gorunjinian.metrovault.data.model.WalletCreationError
import com.gorunjinian.metrovault.data.model.WalletCreationResult
import com.gorunjinian.metrovault.data.model.WalletKeys
import com.gorunjinian.metrovault.data.model.WalletMetadata
import com.gorunjinian.metrovault.data.repository.WalletListStore
import com.gorunjinian.metrovault.domain.service.bitcoin.BitcoinService
import com.gorunjinian.metrovault.domain.service.bitcoin.SeedTextRules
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
     * - The stored seed is the BIP39 seed of the mnemonic alone (empty passphrase)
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

            if (!bitcoinService.validateMnemonic(mnemonic)) {
                return@withContext WalletCreationResult.Error(WalletCreationError.INVALID_MNEMONIC)
            }

            val stored = buildWallet(bitcoinService, name, mnemonic, derivationPath, passphrase, accountNumber)
                ?: return@withContext WalletCreationResult.Error(WalletCreationError.WALLET_CREATION_FAILED)

            if (!session.saveWallet(stored)) {
                return@withContext WalletCreationResult.Error(WalletCreationError.STORAGE_FAILED)
            }
            walletList.add(stored.metadata)
            WalletCreationResult.Success(stored.metadata)
        } catch (e: Exception) {
            WalletCreationResult.Error(WalletCreationError.UNKNOWN_ERROR)
        }
    }

    companion object {
        /** The name every import gets (the import wizard's), and the stand-in wallet too. */
        const val IMPORTED_WALLET_NAME = "Imported Wallet"

        // The import wizard's default length
        private const val STAND_IN_WORDS = 12

        /**
         * The wallet the session after a duress unlock holds, in RAM only, so Home is not empty: a new
         * mnemonic from system randomness that nobody knows. Everything else is what an import with
         * the wizard's defaults records (name, mainnet account 0, no passphrase), so nothing on
         * screen sets it apart from an ordinary import.
         */
        fun standInWallet(bitcoinService: BitcoinService): StoredWallet? = buildWallet(
            bitcoinService, IMPORTED_WALLET_NAME, bitcoinService.generateMnemonic(STAND_IN_WORDS),
            DerivationPaths.forNetwork(testnet = false), passphrase = "", accountNumber = 0
        )

        /**
         * The record of a wallet from [mnemonic]: its key (the mnemonic and its seed without the
         * passphrase) and its metadata (the fingerprint with the passphrase). Null when the wallet
         * can't be derived. The seed bytes are wiped before returning.
         */
        fun buildWallet(
            bitcoinService: BitcoinService,
            name: String,
            mnemonic: List<String>,
            derivationPath: String,
            passphrase: String,
            accountNumber: Int
        ): StoredWallet? {
            val fullPath = DerivationPaths.withAccountNumber(derivationPath, accountNumber)
            // The wallet with its passphrase, for the fingerprint the passphrase must give
            val walletResult = bitcoinService.createWalletFromMnemonic(mnemonic, passphrase, fullPath) ?: return null
            walletResult.master.wipe()
            val fingerprint = walletResult.fingerprint.lowercase()
            val seedBytes = SeedTextRules.toSeed(mnemonic, "")
            try {
                val keyId = UUID.randomUUID().toString()
                val keys = WalletKeys(
                    keyId = keyId,
                    mnemonic = mnemonic.joinToString(" "),
                    bip39Seed = seedBytes.toHexString(),
                    fingerprint = fingerprint,
                    label = "Key 1"
                )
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
                    keyIds = listOf(keyId)
                )
                return StoredWallet(keys, metadata)
            } finally {
                seedBytes.fill(0)
            }
        }
    }
}
