package io.github.yojen7.permafrost.domain.manager

import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.storage.Sessions
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.core.storage.VaultCrypto
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletCreationError
import io.github.yojen7.permafrost.data.model.WalletCreationResult
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.data.repository.WalletListStore
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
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
        entropy: ByteArray,
        derivationPath: String,
        passphrase: CharArray,
        accountNumber: Int
    ): WalletCreationResult = withContext(Dispatch.background) {
        try {
            val session = sessions.current()
                ?: return@withContext WalletCreationResult.Error(WalletCreationError.NOT_AUTHENTICATED)

            // One seed per vault. A stored record that no longer reads counts too
            if (session.hasWallet() || walletList.current.isNotEmpty()) {
                return@withContext WalletCreationResult.Error(WalletCreationError.VAULT_HAS_WALLET)
            }

            if (!VaultCrypto.isEntropySize(entropy.size)) {
                return@withContext WalletCreationResult.Error(WalletCreationError.INVALID_MNEMONIC)
            }
            // The record holds a copy: the caller zeroes its own entropy and passphrase
            withEntropyCopy(entropy) { copy ->
                val stored = buildWallet(bitcoinService, name, copy, derivationPath, passphrase, accountNumber)
                    ?: return@withContext WalletCreationResult.Error(WalletCreationError.WALLET_CREATION_FAILED)
                if (!session.saveWallet(stored)) {
                    return@withContext WalletCreationResult.Error(WalletCreationError.STORAGE_FAILED)
                }
                fun stillCurrent() = session.isOpen && sessions.current() === session
                if (!stillCurrent()) return@withContext WalletCreationResult.Error(WalletCreationError.NOT_AUTHENTICATED)
                walletList.add(stored.metadata)
                // Close listeners can run between the save and this publication.
                if (!stillCurrent()) {
                    walletList.remove(stored.metadata.id)
                    return@withContext WalletCreationResult.Error(WalletCreationError.NOT_AUTHENTICATED)
                }
                WalletCreationResult.Success(stored.metadata)
            }
        } catch (e: Exception) {
            if (e is kotlin.coroutines.cancellation.CancellationException) throw e
            WalletCreationResult.Error(WalletCreationError.UNKNOWN_ERROR)
        }
    }

    companion object {
        internal inline fun <T> withEntropyCopy(entropy: ByteArray, use: (ByteArray) -> T): T {
            val copy = entropy.copyOf()
            try {
                return use(copy)
            } finally {
                copy.fill(0)
            }
        }

        /** The name every import gets (the import wizard's), and the stand-in wallet too. */
        const val IMPORTED_WALLET_NAME = "Imported Wallet"

        // The import wizard's default length: 12 words
        private const val STAND_IN_ENTROPY = 16

        /**
         * The wallet a duress unlock leaves, so Home is not empty: written into the replacement vault
         * (F-139), or held in RAM only by the fallback session of a vault set up before F-139 or of a
         * replacement that could not be written. New entropy from system randomness that nobody knows. Everything else is what an import with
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
