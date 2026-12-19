package io.github.yojen7.permafrost.equivalence

import io.github.yojen7.permafrost.bitcoin.KatKit
import io.github.yojen7.permafrost.btc.MnemonicCode
import io.github.yojen7.permafrost.core.storage.KeyDerivation
import io.github.yojen7.permafrost.core.run.OneShot
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.TestLoop
import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.AppData
import io.github.yojen7.permafrost.core.storage.ChangeResult
import io.github.yojen7.permafrost.core.storage.CredentialPrompt
import io.github.yojen7.permafrost.core.storage.Role
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.core.storage.Vault
import io.github.yojen7.permafrost.core.storage.Vault.SetupResult
import io.github.yojen7.permafrost.core.storage.Vault.Status
import io.github.yojen7.permafrost.core.storage.Vault.UnlockResult
import io.github.yojen7.permafrost.core.storage.VaultCrypto
import io.github.yojen7.permafrost.core.storage.VaultFile
import io.github.yojen7.permafrost.core.storage.VaultStore
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletCreationResult
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.data.repository.WalletListStore
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.manager.PassphraseManager
import io.github.yojen7.permafrost.domain.manager.WalletCreationManager
import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.bitcoin.KnownSeeds
import io.github.yojen7.permafrost.domain.service.bitcoin.SeedTextRules
import io.github.yojen7.permafrost.domain.service.bitcoin.sameEntropy
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.assertMatchesGolden
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.escape
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.hex
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.katEntropy
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.sha256Hex
import io.github.yojen7.permafrost.feature.wallet.create.ImportWalletViewModel
import io.github.yojen7.permafrost.feature.wallet.details.PaperBackupCheck
import io.github.yojen7.permafrost.storage.DECOY
import io.github.yojen7.permafrost.storage.DURESS
import io.github.yojen7.permafrost.storage.FakeDeviceKey
import io.github.yojen7.permafrost.storage.FakePrompt
import io.github.yojen7.permafrost.storage.MAIN
import io.github.yojen7.permafrost.storage.TestVault
import io.github.yojen7.permafrost.storage.WRONG
import io.github.yojen7.permafrost.storage.changePassword
import io.github.yojen7.permafrost.storage.checkPassword
import io.github.yojen7.permafrost.storage.setUp
import io.github.yojen7.permafrost.storage.unlock
import io.github.yojen7.permafrost.testdata.Bip39Vectors
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Stage 0 (R-001) wallet and vault equivalence corpus:
 * - Wallet: import, published-seed warning, Calculate last word, paper backup check, passphrase;
 * - Vault: golden vault file bytes (F-051/F-028 baseline, v3 since the v1 format was dropped),
 *   unlocks, decoy/duress, lock races, deletion, wipe, start-over and password changes.
 */
class EquivalenceCorpusWalletVaultTest {

    @get:Rule
    val tmp = TemporaryFolder()

    companion object {
        const val GOLDEN_ITERATIONS = 1000
        const val GOLDEN_FAILURES = 2

        val GOLDEN_SALT = ByteArray(VaultFile.SALT_SIZE) { (it + 1).toByte() }
        val GOLDEN_DEVICE_KEY = ByteArray(32) { (0xA0 + it).toByte() }
        val GOLDEN_COUNTER_KEY = ByteArray(32) { (0xE0 + it).toByte() }
        val GOLDEN_MAIN_ENTROPY = ByteArray(16) { (0x10 + it).toByte() }
        val GOLDEN_DECOY_ENTROPY = ByteArray(16) { (0x20 + it).toByte() }

        fun goldenMainMetadata(): WalletMetadata = WalletMetadata(
            id = "golden-main-id",
            name = "Main Golden",
            derivationPath = "m/84'/0'/0'",
            masterFingerprint = BitcoinService().fingerprint(GOLDEN_MAIN_ENTROPY, CharArray(0))!!,
            hasPassphrase = false,
            createdAt = 1_700_000_000_000L,
            accounts = listOf(0),
            activeAccountNumber = 0,
        )

        fun goldenDecoyMetadata(): WalletMetadata = WalletMetadata(
            id = "golden-decoy-id",
            name = "Decoy Golden",
            derivationPath = "m/84'/1'/0'",
            masterFingerprint = BitcoinService().fingerprint(GOLDEN_DECOY_ENTROPY, CharArray(0))!!,
            hasPassphrase = false,
            createdAt = 1_700_000_000_001L,
            accounts = listOf(0),
            activeAccountNumber = 0,
        )

        private fun sealDeterministic(slotKey: ByteArray, aad: ByteArray, payload: ByteArray, iv: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(slotKey, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(aad)
            return iv + cipher.doFinal(payload)
        }

        /** The golden vault's keys: [GOLDEN_DEVICE_KEY] under alias A, selected, and a fixed counter key. */
        fun goldenKey() = FakeDeviceKey().apply { install(listOf(GOLDEN_DEVICE_KEY), GOLDEN_COUNTER_KEY, 0) }

        /**
         * Deterministic v3 vault file (alias A) with fixed salt, IVs, keys and distinct slot entropies;
         * the duress slot holds a stand-in wallet.
         */
        fun buildGoldenVaultBytes(): ByteArray {
            val template = VaultFile(GOLDEN_ITERATIONS, GOLDEN_SALT, GOLDEN_FAILURES, List(VaultFile.SLOTS) { ByteArray(VaultFile.SLOT_SIZE) }, 0)
            val slotSpecs = listOf(
                Triple(MAIN, Role.MAIN, VaultCrypto.body(StoredWallet(GOLDEN_MAIN_ENTROPY, goldenMainMetadata()))),
                Triple(DECOY, Role.DECOY, VaultCrypto.body(StoredWallet(GOLDEN_DECOY_ENTROPY, goldenDecoyMetadata()))),
                Triple(DURESS, Role.DURESS, VaultCrypto.body(distinctWallet("stand-in", 0x70))),
            )
            val sealedSlots = slotSpecs.mapIndexed { idx, (pass, role, body) ->
                val pre = KeyDerivation.pbkdf2(pass.toCharArray(), GOLDEN_SALT, GOLDEN_ITERATIONS)
                val stretched = FakeDeviceKey.hmac(GOLDEN_DEVICE_KEY, pre)
                val slotKey = VaultCrypto.slotKey(stretched)
                val payload = checkNotNull(VaultCrypto.payload(role, body))
                val iv = ByteArray(KeyDerivation.GCM_IV_SIZE) { ((idx + 1) * 16 + it).toByte() }
                sealDeterministic(slotKey, template.aad(idx), payload, iv)
            }
            return VaultFile(GOLDEN_ITERATIONS, GOLDEN_SALT, GOLDEN_FAILURES, sealedSlots, 0).encode(goldenKey())
        }

        private fun distinctWallet(name: String, seedByte: Byte): StoredWallet {
            val entropy = ByteArray(16) { (seedByte.toInt() + it).toByte() }
            return StoredWallet(
                entropy,
                WalletMetadata(
                    id = "id-$name",
                    name = name,
                    derivationPath = "m/84'/0'/0'",
                    masterFingerprint = BitcoinService().fingerprint(entropy, CharArray(0))!!,
                    hasPassphrase = false,
                    createdAt = 1L,
                ),
            )
        }
    }

    // ==================== Wallet corpus ====================

    internal fun computeWalletRows(workDir: File): List<String> {
        val rows = ArrayList<String>()
        val bitcoinService = BitcoinService()
        val wordlist = MnemonicCode.englishWordlist

        // 1. Wallet import via WalletCreationManager + ImportWalletViewModel
        val tv = TestVault(File(workDir, "wallet-import").apply { mkdirs() })
        assertTrue(runBlocking { tv.vault.setUp(MAIN, null, null, tv.sessions.generation()) } is SetupResult.Done)
        val listStore = WalletListStore()
        val creator = WalletCreationManager(tv.sessions, bitcoinService, listStore)

        val k1Entropy = katEntropy(KatKit.wallet("K1"))
        val imported1 = runBlocking { creator.createWallet("Imported Wallet", k1Entropy.copyOf(), DerivationPaths.forNetwork(false), CharArray(0), 0) }
        val meta1 = (imported1 as WalletCreationResult.Success).metadata
        rows += listOf(
            "WALLET_IMPORT", "k1-mainnet-acc0",
            meta1.derivationPath, meta1.masterFingerprint, "pass=${meta1.hasPassphrase}",
            "accounts=${meta1.accounts.joinToString(",")}", "active=${meta1.activeAccountNumber}",
        ).joinToString("\t")

        val dupErr = runBlocking { creator.createWallet("Second", k1Entropy.copyOf(), DerivationPaths.forNetwork(false), CharArray(0), 0) } as WalletCreationResult.Error
        rows += listOf("WALLET_IMPORT_ERR", "second-wallet", dupErr.reason.name, escape(dupErr.reason.message)).joinToString("\t")

        // Delete wallet, then test invalid entropy, then testnet account 7 with passphrase (K2)
        assertTrue(tv.sessions.current()!!.deleteWallet())
        listStore.clear()
        val badLenErr = runBlocking { creator.createWallet("Bad", ByteArray(15), DerivationPaths.forNetwork(false), CharArray(0), 0) } as WalletCreationResult.Error
        rows += listOf("WALLET_IMPORT_ERR", "invalid-entropy-len", badLenErr.reason.name, escape(badLenErr.reason.message)).joinToString("\t")

        val k2 = KatKit.wallet("K2")
        val k2Entropy = katEntropy(k2)
        val imported2 = runBlocking { creator.createWallet("K2 Testnet", k2Entropy.copyOf(), DerivationPaths.forNetwork(true), k2.passphrase.toCharArray(), 7) }
        val meta2 = (imported2 as WalletCreationResult.Success).metadata
        rows += listOf(
            "WALLET_IMPORT", "k2-testnet-acc7-pass",
            meta2.derivationPath, meta2.masterFingerprint, "pass=${meta2.hasPassphrase}",
            "accounts=${meta2.accounts.joinToString(",")}", "active=${meta2.activeAccountNumber}",
        ).joinToString("\t")

        // ImportWalletViewModel wizard flow: published-seed warning + live fingerprint + passphrase refusal
        val loop = TestLoop(immediate = true)
        val vmScope = lazy { Scope(loop) }
        val vm = ImportWalletViewModel(
            fingerprintOf = { e, p -> bitcoinService.fingerprint(e, p) },
            create = { _, _, _, _ -> OneShot<WalletCreationResult>().apply { complete(WalletCreationResult.Success(meta1)) }.awaitNonCancellable() },
            scope = vmScope,
        )
        vm.goToNextStep()
        KatKit.wallet("K1").mnemonic.split(" ").forEach(vm::addWord)
        val warnOnK1 = vm.uiState.value.seedWarning?.name ?: "NONE"
        vm.goToNextStep()
        loop.runUntil { vm.uiState.value.realtimeFingerprint.isNotEmpty() }
        val plainFp = vm.uiState.value.realtimeFingerprint
        vm.setUseBip39Passphrase(true)
        vm.passphraseChanged { "TREZOR".toCharArray() }
        loop.runUntil { vm.uiState.value.realtimeFingerprint.isNotEmpty() }
        val passFp = vm.uiState.value.realtimeFingerprint
        vm.importWallet({ "TREZOR".toCharArray() }, { "OTHER".toCharArray() })
        val mismatchMsg = vm.uiState.value.errorMessage
        vm.close()
        rows += listOf("WALLET_IMPORT_VM", "k1-wizard", warnOnK1, plainFp, passFp, escape(mismatchMsg)).joinToString("\t")

        // Locked session import error
        tv.sessions.close()
        val lockedErr = runBlocking { creator.createWallet("Locked", k1Entropy.copyOf(), DerivationPaths.forNetwork(false), CharArray(0), 0) } as WalletCreationResult.Error
        rows += listOf("WALLET_IMPORT_ERR", "not-authenticated", lockedErr.reason.name, escape(lockedErr.reason.message)).joinToString("\t")

        // 2. Published-seed warnings (KnownSeeds)
        val knownCases = listOf(
            "k1" to k1Entropy,
            "k2" to k2Entropy,
            "k3" to katEntropy(KatKit.wallet("K3")),
            "bip39-ff-32" to ByteArray(32) { 0xFF.toByte() },
            "pattern-4byte" to ByteArray(16) { byteArrayOf(0x12, 0x34, 0x56, 0x78)[it % 4] },
            "pattern-counting-16" to ByteArray(16) { it.toByte() },
            "pattern-desc-16" to ByteArray(16) { (0xFF - it).toByte() },
            "repeats-all-01" to ByteArray(16) { 1 },
            "clean-deterministic" to ByteArray(16).also { java.util.Random(12).nextBytes(it) },
        )
        for ((name, ent) in knownCases) {
            rows += listOf("KNOWN_SEED", name, KnownSeeds.warning(ent)?.name ?: "NONE").joinToString("\t")
        }

        // 3. Calculate last word (Bip39Seed.lastWords) + entropy/indexes round-trip
        fun idxOf(words: List<String>) = IntArray(words.size) { Bip39Seed.indexOf(words[it].toCharArray()) }
        val lastWordCases = listOf(
            "k1-11" to KatKit.wallet("K1").mnemonic.split(" ").take(11),
            "abandon-23" to List(23) { "abandon" },
            "k2-23" to k2.mnemonic.split(" ").take(23),
            "k3-11" to KatKit.wallet("K3").mnemonic.split(" ").take(11),
            "vec-14" to Bip39Vectors.english[1].words.let { w ->
                Bip39Seed.indexes(ByteArray(20) { (it + 3).toByte() }).dropLast(1).map { wordlist[it] }
            },
            "vec-17" to Bip39Seed.indexes(ByteArray(24) { (it + 5).toByte() }).dropLast(1).map { wordlist[it] },
            "vec-20" to Bip39Seed.indexes(ByteArray(28) { (it + 7).toByte() }).dropLast(1).map { wordlist[it] },
        )
        for ((name, prefix) in lastWordCases) {
            val candidates = Bip39Seed.lastWords(idxOf(prefix))
            val joined = candidates.joinToString(",")
            rows += listOf("LAST_WORDS", name, candidates.size.toString(), sha256Hex(joined.toByteArray(Charsets.UTF_8)), candidates.first(), candidates.last()).joinToString("\t")
        }
        for (size in listOf(16, 20, 24, 28, 32)) {
            val ent = ByteArray(size) { (0x31 + it * 7).toByte() }
            val idxs = Bip39Seed.indexes(ent)
            val back = checkNotNull(Bip39Seed.entropy(idxs))
            assertArrayEquals("entropy round-trip $size", ent, back)
            rows += listOf("BIP39_ROUNDTRIP", size.toString(), idxs.size.toString(), idxs.joinToString(",")).joinToString("\t")
        }

        // 4. Paper backup check (sameEntropy, PaperBackupCheck, Wallet.matchesPaperBackup)
        val openedMain = (runBlocking { tv.vault.unlock(MAIN, tv.sessions.generation()) } as UnlockResult.Opened).session
        assertTrue(openedMain.hasWallet())
        val walletObj = Wallet(tv.sessions)
        assertFalse("passphrase wallet cannot open before passphrase entry", runBlocking { walletObj.openWallet(meta2.id, showLoading = false) })
        assertNull(runBlocking { walletObj.setSessionPassphrase(meta2.id, k2.passphrase.toCharArray()) })
        assertTrue(runBlocking { walletObj.openWallet(meta2.id, showLoading = false) })
        // Stored wallet is K2 (24 words, hasPassphrase=true) -> backup checks stored entropy regardless of passphrase
        assertTrue(sameEntropy(k2Entropy, k2Entropy.copyOf()))
        assertFalse(sameEntropy(k2Entropy, k1Entropy))
        assertFalse(sameEntropy(ByteArray(16), ByteArray(32)))
        val backupMatch = walletObj.matchesPaperBackup(k2Entropy.copyOf())
        val backupMismatch = walletObj.matchesPaperBackup(k1Entropy.copyOf())
        val backupCheck = PaperBackupCheck({ entered -> walletObj.matchesPaperBackup(entered) })
        backupCheck.seed.expected = 24
        k2.mnemonic.split(" ").forEach(backupCheck.seed::add)
        backupCheck.check()
        val checkResult = backupCheck.result!!
        backupCheck.close()
        // Lock -> UNAVAILABLE
        tv.sessions.close()
        val backupLocked = walletObj.matchesPaperBackup(k2Entropy.copyOf())
        rows += listOf("PAPER_BACKUP", "k2-stored", backupMatch.name, backupMismatch.name, checkResult.name, backupLocked.name).joinToString("\t")

        // 5. Passphrase behaviour (PassphraseManager & SeedTextRules)
        assertTrue(runBlocking { tv.vault.unlock(MAIN, tv.sessions.generation()) } is UnlockResult.Opened)
        val pm = PassphraseManager(tv.sessions, bitcoinService)
        val needsBefore = pm.needsPassphraseInput(meta2.id)
        val previewOk = pm.fingerprint(meta2.id, k2.passphrase.toCharArray()) ?: "NULL"
        val previewBadRule = pm.fingerprint(meta2.id, " TREZOR".toCharArray()) ?: "NULL"
        val wrongPassMsg = checkNotNull(runBlocking { pm.setWalletPassphrase(meta2.id, "WRONGPASS".toCharArray()) })
        val seedAfterWrong = pm.sessionSeed(meta2.id)
        assertNull(seedAfterWrong)
        val okPassResult = runBlocking { pm.setWalletPassphrase(meta2.id, k2.passphrase.toCharArray()) }
        assertNull(okPassResult)
        val needsAfter = pm.needsPassphraseInput(meta2.id)
        val cachedSeed = checkNotNull(pm.sessionSeed(meta2.id))
        assertEquals(k2.seedHex, hex(cachedSeed))
        val cachedSeedHash = sha256Hex(cachedSeed)
        cachedSeed.fill(0)
        pm.clearAll()
        val needsAfterClear = pm.needsPassphraseInput(meta2.id)
        assertNull(pm.sessionSeed(meta2.id))
        rows += listOf(
            "PASSPHRASE", "k2-flow",
            "before=$needsBefore", "after=$needsAfter", "afterClear=$needsAfterClear",
            "preview=$previewOk", "badPreview=$previewBadRule",
            "seedSha=$cachedSeedHash",
            "wrongMsg=${escape(wrongPassMsg)}",
        ).joinToString("\t")

        val ruleCases = listOf(
            "empty" to "",
            "ascii-ok" to "kat dice public 7",
            "leading-space" to " secret",
            "trailing-space" to "secret ",
            "non-ascii" to "caf\u00e9",
            "control-tab" to "a\tb",
        )
        for ((name, text) in ruleCases) {
            rows += listOf("SEED_RULE", name, escape(SeedTextRules.passphraseProblem(text) ?: "OK")).joinToString("\t")
        }
        tv.sessions.close()
        return rows
    }

    // ==================== Vault corpus ====================

    internal fun computeVaultRows(workDir: File, goldenBytes: ByteArray): List<String> {
        val rows = ArrayList<String>()

        // 1. Golden vault file bytes, header, AAD, HKDF, body encoding, and live unlock replay
        assertEquals(VaultFile.TAGGED_SIZE, goldenBytes.size)
        val parsedGolden = checkNotNull(VaultFile.decode(goldenBytes, goldenKey())) { "golden vault must decode" }
        assertArrayEquals(goldenBytes, parsedGolden.encode(goldenKey()))
        val headerHex = hex(goldenBytes.copyOfRange(0, VaultFile.HEADER_SIZE))
        val aadHashes = (0 until VaultFile.SLOTS).joinToString(",") { sha256Hex(parsedGolden.aad(it)) }
        val ikm = ByteArray(32) { it.toByte() }
        val mainBody = VaultCrypto.body(StoredWallet(GOLDEN_MAIN_ENTROPY, goldenMainMetadata()))
        rows += listOf(
            "VAULT_GOLDEN_FILE",
            goldenBytes.size.toString(),
            sha256Hex(goldenBytes),
            headerHex,
            aadHashes,
            hex(VaultCrypto.slotKey(ikm)),
            hex(VaultCrypto.checkTag(ikm)),
            sha256Hex(mainBody),
        ).joinToString("\t")

        // Live Vault replay against goldenBytes
        val replayDir = File(workDir, "golden-replay").apply { mkdirs() }
        val replayFile = File(replayDir, "vault").apply { writeBytes(goldenBytes) }
        val fixedKey = goldenKey()
        val replayPrompt = FakePrompt()
        var replayAppWipes = 0
        val replayVault = Vault(
            store = VaultStore(replayFile),
            deviceKey = fixedKey,
            prompt = replayPrompt,
            appData = AppData { replayAppWipes++ },
            standInWallet = { distinctWallet("stand-in", 0x70) },
            iterations = GOLDEN_ITERATIONS,
        )
        val rWrong = runBlocking { replayVault.unlock(WRONG, replayVault.sessions.generation()) }
        fun replayFailures() = VaultFile.decode(replayFile.readBytes(), fixedKey)!!.failures
        val failAfterWrong = replayFailures()
        val rDecoy = runBlocking { replayVault.unlock(DECOY, replayVault.sessions.generation()) } as UnlockResult.Opened
        val decoyName = rDecoy.session.metadata()!!.name
        val decoyEntHex = hex(rDecoy.session.entropy()!!)
        replayVault.sessions.close()
        val failAfterDecoy = replayFailures()
        val rMain = runBlocking { replayVault.unlock(MAIN, replayVault.sessions.generation()) } as UnlockResult.Opened
        val mainName = rMain.session.metadata()!!.name
        val mainEntHex = hex(rMain.session.entropy()!!)
        replayVault.sessions.close()
        val failAfterMain = replayFailures()
        val rDuress = runBlocking { replayVault.unlock(DURESS, replayVault.sessions.generation()) } as UnlockResult.Opened
        val duressName = rDuress.session.metadata()!!.name
        val duressFileExists = replayFile.exists()
        val duressKeyState = fixedKey.state().name
        val duressCheckPass = rDuress.session.checkPassword(DURESS)
        replayVault.sessions.close()
        val statusAfterDuress = replayVault.status().toString()

        rows += listOf(
            "VAULT_GOLDEN_REPLAY",
            "wrong=$rWrong:f=$failAfterWrong",
            "decoy=$decoyName:$decoyEntHex:f=$failAfterDecoy",
            "main=$mainName:$mainEntHex:f=$failAfterMain",
            "duress=$duressName:file=$duressFileExists:key=$duressKeyState:check=$duressCheckPass:wipes=${replayAppWipes > 0}:after=$statusAfterDuress",
        ).joinToString("\t")

        // 2. Unlocks, counter to 10th-failure wipe, prompt outcomes, corrupt file
        fun freshVault(label: String): TestVault {
            val tv = TestVault(File(workDir, label).apply { mkdirs() })
            assertTrue(runBlocking { tv.vault.setUp(MAIN, DECOY, DURESS, tv.sessions.generation()) } is SetupResult.Done)
            assertTrue(tv.sessions.current()!!.saveWallet(distinctWallet("main", 0x10)))
            tv.sessions.close()
            val d = (runBlocking { tv.vault.unlock(DECOY, tv.sessions.generation()) } as UnlockResult.Opened).session
            assertTrue(d.saveWallet(distinctWallet("decoy", 0x20)))
            tv.sessions.close()
            return tv
        }

        val vWipe = freshVault("v-10fail")
        val first9 = (1..9).map { runBlocking { vWipe.vault.unlock(WRONG, vWipe.sessions.generation()) }.toString() }.distinct().single()
        val countAt9 = vWipe.failures()
        val tenth = runBlocking { vWipe.vault.unlock(WRONG, vWipe.sessions.generation()) }
        rows += listOf(
            "VAULT_10_FAILURES",
            first9, "at9=$countAt9", "tenth=$tenth",
            "file=${vWipe.file.exists()}", "key=${vWipe.key.state().name}", "status=${vWipe.vault.status()}",
        ).joinToString("\t")

        val vPrompts = freshVault("v-prompts")
        val promptRes = listOf(
            CredentialPrompt.Result.CANCELLED,
            CredentialPrompt.Result.FAILED,
            CredentialPrompt.Result.LOCKED_OUT,
        ).map { ans ->
            vPrompts.prompt.answers += ans
            "${ans.name}->${runBlocking { vPrompts.vault.unlock(MAIN, vPrompts.sessions.generation()) }}:f=${vPrompts.failures()}"
        }.joinToString(",")
        val origBytes = vPrompts.bytes()
        vPrompts.file.writeBytes(origBytes.copyOf(VaultFile.FILE_SIZE - 1))
        val corruptRes = runBlocking { vPrompts.vault.unlock(MAIN, vPrompts.sessions.generation()) }
        vPrompts.file.writeBytes(origBytes)
        rows += listOf("VAULT_PROMPTS_CORRUPT", promptRes, "corrupt=$corruptRes").joinToString("\t")

        // 3. Lock races (main, decoy, duress prompt lock, duress stand-in lock, setup lock)
        val vRace = freshVault("v-lock-races")
        assertEquals(UnlockResult.Wrong, runBlocking { vRace.vault.unlock(WRONG, vRace.sessions.generation()) })
        vRace.prompt.during = { vRace.sessions.close() }
        val raceMain = runBlocking { vRace.vault.unlock(MAIN, vRace.sessions.generation()) }
        val raceMainFail = vRace.failures()
        assertEquals(UnlockResult.Wrong, runBlocking { vRace.vault.unlock(WRONG, vRace.sessions.generation()) })
        val raceDecoy = runBlocking { vRace.vault.unlock(DECOY, vRace.sessions.generation()) }
        val raceDecoyFail = vRace.failures()
        val raceDuress = runBlocking { vRace.vault.unlock(DURESS, vRace.sessions.generation()) }
        vRace.prompt.during = null
        val raceAfterDuress = runBlocking { vRace.vault.unlock(WRONG, vRace.sessions.generation()) }
        val raceStatusAfterDuress = vRace.vault.status()

        val vStandInRace = freshVault("v-standin-race")
        vStandInRace.onStandIn = { vStandInRace.sessions.close() }
        val standInRaceRes = runBlocking { vStandInRace.vault.unlock(DURESS, vStandInRace.sessions.generation()) }

        val vSetupRace = TestVault(File(workDir, "v-setup-race").apply { mkdirs() })
        var setupPromptIdx = 0
        vSetupRace.prompt.during = { if (++setupPromptIdx == 2) vSetupRace.sessions.close() }
        val setupRaceRes = runBlocking { vSetupRace.vault.setUp(MAIN, DECOY, null, vSetupRace.sessions.generation()) }
        vSetupRace.prompt.during = null
        val setupRaceStatus = vSetupRace.vault.status()
        rows += listOf(
            "VAULT_LOCK_RACES",
            "main=$raceMain:f=$raceMainFail",
            "decoy=$raceDecoy:f=$raceDecoyFail",
            "duress=$raceDuress:next=$raceAfterDuress:status=$raceStatusAfterDuress",
            "standIn=$standInRaceRes:session=${vStandInRace.sessions.current() != null}:file=${vStandInRace.file.exists()}",
            "setup=$setupRaceRes:session=${vSetupRace.sessions.current() != null}:status=$setupRaceStatus",
        ).joinToString("\t")

        // 4. Deletion (slot deleteWallet, wipe key-before-file, startOver working vs lost)
        val vDel = freshVault("v-deletion")
        val sDecoy = (runBlocking { vDel.vault.unlock(DECOY, vDel.sessions.generation()) } as UnlockResult.Opened).session
        assertTrue(sDecoy.deleteWallet())
        vDel.sessions.close()
        val decoyHasAfter = (runBlocking { vDel.vault.unlock(DECOY, vDel.sessions.generation()) } as UnlockResult.Opened).session.hasWallet()
        vDel.sessions.close()
        val mainNameAfterDecoyDelete = (runBlocking { vDel.vault.unlock(MAIN, vDel.sessions.generation()) } as UnlockResult.Opened).session.metadata()!!.name
        vDel.sessions.close()
        val startOverWorking = runBlocking { vDel.vault.startOver() }
        var fileExistedAtKeyDelete: Boolean? = null
        // The wipe's own delete, the first; a status read after it may delete again
        vDel.key.onDelete = { if (fileExistedAtKeyDelete == null) fileExistedAtKeyDelete = vDel.file.exists() }
        vDel.vault.wipe()
        val statusAfterWipe = vDel.vault.status()

        val vLost = freshVault("v-keylost")
        vLost.key.lose()
        val statusKeyLost = vLost.vault.status()
        val startOverLost = runBlocking { vLost.vault.startOver() }
        val statusAfterStartOver = vLost.vault.status()
        rows += listOf(
            "VAULT_DELETION",
            "decoyHas=$decoyHasAfter",
            "mainIntact=$mainNameAfterDecoyDelete",
            "startOverWorking=$startOverWorking",
            "keyBeforeFile=$fileExistedAtKeyDelete",
            "afterWipe=$statusAfterWipe",
            "lost=$statusKeyLost:startOver=$startOverLost:after=$statusAfterStartOver",
        ).joinToString("\t")

        // 5. Password changes (main, wrong old, decoy, cancelled)
        val vPass = freshVault("v-passchange")
        val sMain = (runBlocking { vPass.vault.unlock(MAIN, vPass.sessions.generation()) } as UnlockResult.Opened).session
        val wrongOld = runBlocking { sMain.changePassword(WRONG, "test-new-main-1") }
        vPass.prompt.answers += CredentialPrompt.Result.CANCELLED
        val cancelledChange = runBlocking { sMain.changePassword(MAIN, "test-new-main-1") }
        val changedMain = runBlocking { sMain.changePassword(MAIN, "test-new-main-1") }
        val checkNewMain = sMain.checkPassword("test-new-main-1")
        val checkOldMain = sMain.checkPassword(MAIN)
        vPass.sessions.close()
        val oldMainUnlock = runBlocking { vPass.vault.unlock(MAIN, vPass.sessions.generation()) }
        val newMainName = (runBlocking { vPass.vault.unlock("test-new-main-1", vPass.sessions.generation()) } as UnlockResult.Opened).session.metadata()!!.name
        vPass.sessions.close()
        val sDecoy2 = (runBlocking { vPass.vault.unlock(DECOY, vPass.sessions.generation()) } as UnlockResult.Opened).session
        val changedDecoy = runBlocking { sDecoy2.changePassword(DECOY, "test-new-decoy-1") }
        vPass.sessions.close()
        val newDecoyName = (runBlocking { vPass.vault.unlock("test-new-decoy-1", vPass.sessions.generation()) } as UnlockResult.Opened).session.metadata()!!.name
        vPass.sessions.close()
        val mainStillWorks = (runBlocking { vPass.vault.unlock("test-new-main-1", vPass.sessions.generation()) } as UnlockResult.Opened).session.metadata()!!.name
        vPass.sessions.close()
        rows += listOf(
            "VAULT_PASS_CHANGE",
            "wrongOld=$wrongOld",
            "cancelled=$cancelledChange",
            "main=$changedMain:checkNew=$checkNewMain:checkOld=$checkOldMain:oldUnlock=$oldMainUnlock:newName=$newMainName",
            "decoy=$changedDecoy:newName=$newDecoyName:mainStill=$mainStillWorks",
        ).joinToString("\t")

        return rows
    }

    @Test
    fun walletImportWarningsLastWordBackupAndPassphraseMatchStage0Corpus() {
        assertMatchesGolden("wallet-corpus.tsv", computeWalletRows(tmp.newFolder("wallet")))
    }

    @Test
    fun vaultGoldenFileUnlocksDecoyDuressLockRacesDeletionAndPasswordChangeMatchStage0Corpus() {
        val goldenBytes = buildGoldenVaultBytes()
        assertMatchesGolden("vault-corpus.tsv", computeVaultRows(tmp.newFolder("vault"), goldenBytes))
    }
}
