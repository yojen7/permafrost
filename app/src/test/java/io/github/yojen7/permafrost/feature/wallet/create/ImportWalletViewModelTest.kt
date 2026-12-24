package io.github.yojen7.permafrost.feature.wallet.create

import io.github.yojen7.permafrost.core.run.CrashRule
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.OneShot
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.TestLoop
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletCreationError
import io.github.yojen7.permafrost.data.model.WalletCreationResult
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.service.bitcoin.Bip39Seed
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.bitcoin.KnownSeeds
import io.github.yojen7.permafrost.domain.service.bitcoin.SeedTextRules
import io.github.yojen7.permafrost.btc.MnemonicCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The import wizard's decisions: when Next is offered, when an error goes, what becomes of the
 * secrets it is handed, and what an import that ends after the screen has gone may still do.
 */
class ImportWalletViewModelTest {

    @get:Rule
    val crashes = CrashRule()

    private val loop = TestLoop(immediate = true)
    private val scope = lazy { Scope(loop) }

    /** What an import was given: the entropy in hex and the passphrase, as the fake read them. */
    private data class Import(val entropy: String, val path: String, val passphrase: String, val account: Int)

    private val imports = ArrayList<Import>()

    /** The arrays each import was given, the arrays themselves: the model zeroes them. */
    private val given = ArrayList<Pair<ByteArray, CharArray>>()
    private var result = OneShot<WalletCreationResult>()
    private var imported = 0
    private var left = 0

    // Every passphrase the fingerprint was computed for, as the fake read it
    private val fingerprinted = java.util.concurrent.CopyOnWriteArrayList<String>()

    private val model = ImportWalletViewModel(
        fingerprintOf = { entropy, passphrase ->
            fingerprinted += String(passphrase)
            BitcoinService().fingerprint(entropy, passphrase)
        },
        create = { entropy, path, passphrase, account ->
            imports += Import(entropy.joinToString("") { "%02x".format(it) }, path, String(passphrase), account)
            given += entropy to passphrase
            // As the vault's own work: it runs to its end whatever becomes of the caller
            result.awaitNonCancellable()
        },
        scope = scope,
    ).also {
        it.onImported = { imported++ }
        it.onLeave = { left++ }
    }

    private val state get() = model.uiState.value
    private val success = WalletCreationResult.Success(
        WalletMetadata(
            id = "id", name = "Imported Wallet", derivationPath = "m/84'/0'/0'", masterFingerprint = "73c5da0a",
            hasPassphrase = false, createdAt = 0
        )
    )

    private fun CharArray.zeroed() = all { it == '\u0000' }
    private fun ByteArray.zeroed() = all { it == 0.toByte() }

    /** The fingerprint of the test mnemonic with [passphrase], its seed derived by bitcoin-kmp's MnemonicCode. */
    private fun expected(passphrase: String) =
        BitcoinService().fingerprint(io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(List(11) { "abandon" } + "about", passphrase))!!.uppercase()

    /** The test mnemonic's entropy, in hex. */
    private val abandonAbout = "00".repeat(16)
    private fun chars(text: String) = text.toCharArray()

    private fun toWords(last: String = "about") {
        model.goToNextStep()
        repeat(11) { model.seed.add("abandon") }
        model.seed.add(last)
    }

    private fun toPassphrase() {
        toWords()
        model.acceptSeedWarning(true)
        model.goToNextStep()
        assertEquals(3, state.currentStep)
    }

    /** Waits for the fingerprint, which comes from the background pool after the typing pause. */
    private fun fingerprint(): String {
        loop.runUntil { state.realtimeFingerprint.isNotEmpty() }
        return state.realtimeFingerprint
    }

    /** Moves the loop clock past the typing pause and waits for any background fingerprint to finish. */
    private fun paused() {
        loop.advanceBy(200)
        if (scope.isInitialized()) loop.runUntil { !scope.value.job.hasChildren }
    }

    /** The passphrase field: what is typed so far, and each copy the model took of it. */
    private class Field {
        var text = CharArray(0)
        val copies = ArrayList<CharArray>()
        val read: () -> CharArray = { text.copyOf().also { copies += it } }
    }

    // ---- the words ----------------------------------------------------------------------------

    @Test
    fun `Next is offered only for all the words with a valid checksum`() {
        model.goToNextStep()
        repeat(11) { model.seed.add("abandon") }
        assertFalse(state.isMnemonicComplete)
        assertFalse(state.isMnemonicValid)

        model.seed.add("abandon")
        assertTrue(state.isMnemonicComplete)
        assertFalse("twelve times abandon has no valid checksum", state.isMnemonicValid)
        model.goToNextStep()
        assertEquals("an invalid seed goes no further", 2, state.currentStep)
    }

    @Test
    fun `an invalid seed stops being one the moment a word is taken out, and the fixed seed goes on`() {
        toWords(last = "abandon")
        assertTrue(state.isMnemonicComplete && !state.isMnemonicValid)

        // The word comes back to be edited, and is typed again letter by letter
        model.seed.backspace()
        assertFalse("nothing is wrong with eleven words", state.isMnemonicComplete)
        assertEquals("abandon".length, state.typedLength)
        repeat("andon".length) { model.seed.backspace() }
        "out".forEach(model.seed::type)
        assertEquals(listOf("about"), model.seed.suggestions())
        model.seed.add("about")
        assertTrue(state.isMnemonicComplete && state.isMnemonicValid)
        model.acceptSeedWarning(true)
        model.goToNextStep()
        assertEquals(3, state.currentStep)
    }

    @Test
    fun `a word being changed is no seed, valid or not, and takes the owner's word back`() {
        toWords()
        model.acceptSeedWarning(true)
        assertTrue(state.canLeaveWords)

        model.seed.goTo(3)
        assertFalse(state.isMnemonicComplete || state.isMnemonicValid || state.canLeaveWords)
        assertNull(state.seedWarning)
        model.goToNextStep()
        assertEquals(2, state.currentStep)

        // Kept: the same warning, to be accepted again
        model.seed.goTo(12)
        assertEquals(KnownSeeds.Warning.KNOWN, state.seedWarning)
        assertFalse(state.seedWarningAccepted || state.canLeaveWords)

        // Changed for a wrong one, and back
        model.seed.goTo(3)
        model.seed.add("zoo")
        assertTrue(state.isMnemonicComplete && !state.isMnemonicValid)
        model.acceptSeedWarning(true)
        assertFalse("no word of the owner's makes it valid", state.canLeaveWords)
        model.seed.goTo(3)
        model.seed.add("abandon")
        assertTrue(state.isMnemonicValid && state.seedNeedsAcceptance)
        assertFalse(state.canLeaveWords)
    }

    @Test
    fun `an import asked for while a word is being changed takes nothing`() {
        toPassphrase()
        model.seed.goTo(0)
        val field = Field()
        model.importWallet(field.read, field.read)
        assertEquals(emptyList<Import>(), imports)
        assertFalse(state.isImportingWallet)
    }

    @Test
    fun `each word tapped is a change of the state the screen shows`() {
        toWords()
        val seen = HashSet<Int?>()
        for (place in listOf(0, 7, 8, 12)) {
            model.seed.goTo(place)
            seen += state.changing
        }
        assertEquals(setOf(0, 7, 8, null), seen)
    }

    @Test
    fun `typing a letter is a change of the state the screen shows`() {
        model.goToNextStep()
        model.seed.type('a')
        assertEquals(1, state.typedLength)
        model.seed.backspace()
        assertEquals(0, state.typedLength)
    }

    @Test
    fun `Back from the words zeroes them, Back from the passphrase keeps them, Back from the options leaves`() {
        toPassphrase()
        val held = state.mnemonicWords

        model.goToPreviousStep()
        assertEquals(2, state.currentStep)
        assertEquals(12, state.mnemonicWords.size)
        assertFalse(held.any { it.zeroed() })

        model.goToPreviousStep()
        assertEquals(1, state.currentStep)
        assertTrue(state.mnemonicWords.isEmpty())
        assertTrue(held.all { it.zeroed() })
        assertEquals(0, left)

        model.goToPreviousStep()
        assertEquals(1, left)
    }

    @Test
    fun `a published seed is said to be one, and on mainnet Next waits for the owner's word`() {
        toWords()
        assertEquals(KnownSeeds.Warning.KNOWN, state.seedWarning)
        assertTrue(state.isMnemonicValid)
        assertTrue(state.seedNeedsAcceptance)
        assertFalse(state.canLeaveWords)
        model.goToNextStep()
        assertEquals(2, state.currentStep)

        // Any change of the words takes the owner's word back
        model.acceptSeedWarning(true)
        model.seed.backspace()
        model.seed.add("about")
        assertFalse(state.seedWarningAccepted)
        model.goToNextStep()
        assertEquals(2, state.currentStep)

        model.acceptSeedWarning(true)
        model.goToNextStep()
        assertEquals(3, state.currentStep)
    }

    @Test
    fun `a published seed the owner has not accepted on mainnet is not imported`() {
        toWords()
        val field = Field()
        model.importWallet(field.read, field.read)
        assertEquals(emptyList<Import>(), imports)
        assertFalse(state.isImportingWallet)
        assertEquals(0, field.copies.size)

        model.acceptSeedWarning(true)
        model.importWallet(field.read, field.read)
        assertEquals(1, imports.size)
    }

    @Test
    fun `on testnet a published seed is said to be one, and Next stays offered`() {
        model.setTestnetMode(true)
        toWords()
        assertEquals(KnownSeeds.Warning.KNOWN, state.seedWarning)
        assertFalse(state.seedNeedsAcceptance)
        model.goToNextStep()
        assertEquals(3, state.currentStep)
    }

    @Test
    fun `a seed of few different words is said to repeat, a random one says nothing, an invalid one says that`() {
        fun type(entropy: ByteArray) {
            model.seed.wipe()
            Bip39Seed.indexes(entropy).forEach { model.seed.add(MnemonicCode.englishWordlist[it]) }
        }
        model.goToNextStep()
        type(ByteArray(16) { 1 })
        assertTrue(state.isMnemonicValid)
        assertEquals(KnownSeeds.Warning.REPEATS, state.seedWarning)

        type(ByteArray(16).also { java.util.Random(12).nextBytes(it) })
        assertTrue(state.isMnemonicValid)
        assertNull(state.seedWarning)

        model.seed.backspace()
        assertNull("nothing said before the words are in", state.seedWarning)
        val valid = Bip39Seed.lastWords(model.seed.indexes()).toSet()
        model.seed.add(MnemonicCode.englishWordlist.first { it !in valid })
        assertFalse(state.isMnemonicValid)
        assertNull("an invalid seed says that instead", state.seedWarning)
    }

    @Test
    fun `24 words are asked for when chosen`() {
        model.setWordCount(24)
        model.goToNextStep()
        repeat(23) { model.seed.add("abandon") }
        assertFalse(state.isMnemonicComplete)
        model.seed.add("art")
        assertTrue(state.isMnemonicValid)
    }

    // ---- the passphrase -----------------------------------------------------------------------

    @Test
    fun `the fingerprint of the words alone shows without a passphrase`() {
        toPassphrase()
        assertEquals("73C5DA0A", fingerprint())
    }

    @Test
    fun `with a passphrase the fingerprint is the passphrase's, and none while it is empty or refused`() {
        toPassphrase()
        assertEquals("73C5DA0A", fingerprint())

        model.setUseBip39Passphrase(true)
        assertEquals("the plain seed's is gone at once", "", state.realtimeFingerprint)

        val typed = chars("TREZOR")
        model.passphraseChanged { typed }
        val withPassphrase = fingerprint()
        assertTrue(typed.zeroed())
        assertNull(state.passphraseProblem)
        assertEquals(expected("TREZOR"), withPassphrase)
        assertFalse(withPassphrase == "73C5DA0A")

        model.passphraseChanged { chars(" TREZOR") }
        assertEquals("the one shown goes at once", "", state.realtimeFingerprint)
        paused()
        assertEquals(SeedTextRules.PASSPHRASE_EDGE_SPACE, state.passphraseProblem)
        assertEquals("a refused passphrase gives none", "", state.realtimeFingerprint)

        model.passphraseChanged { chars("") }
        paused()
        assertNull(state.passphraseProblem)
        assertEquals("", state.realtimeFingerprint)

        model.setUseBip39Passphrase(false)
        assertEquals("73C5DA0A", fingerprint())
    }

    @Test
    fun `the passphrase field is copied once per pause in the typing, not per key, and each copy is zeroed`() {
        toPassphrase()
        model.setUseBip39Passphrase(true)
        val field = Field()
        // Typed key by key with no pause: the model is told of each change
        for (c in "correct horse") {
            field.text += c
            model.passphraseChanged(field.read)
        }
        val shown = fingerprint()

        assertEquals(expected("correct horse"), shown)
        assertEquals("one copy of the field, after the pause", 1, field.copies.size)
        assertTrue(field.copies.all { it.zeroed() })
        assertEquals("one derivation, after the pause", listOf("correct horse"), fingerprinted.filter { it.isNotEmpty() })

        // Two keys more, a pause, then one more: one copy for each pause
        for (c in " 1") {
            field.text += c
            model.passphraseChanged(field.read)
        }
        paused()
        field.text += '2'
        model.passphraseChanged(field.read)
        paused()
        assertEquals(3, field.copies.size)
        assertTrue(field.copies.all { it.zeroed() })
        assertEquals(listOf("correct horse", "correct horse 1", "correct horse 12"), fingerprinted.filter { it.isNotEmpty() })
    }

    @Test
    fun `a passphrase the rules refuse is judged on its copy and never made a String`() {
        toPassphrase()
        model.setUseBip39Passphrase(true)
        val field = Field()
        field.text = chars("secret ")
        model.passphraseChanged(field.read)
        paused()

        assertEquals(SeedTextRules.PASSPHRASE_EDGE_SPACE, state.passphraseProblem)
        assertEquals("", state.realtimeFingerprint)
        assertTrue(field.copies.single().zeroed())
        assertEquals(emptyList<String>(), fingerprinted.filter { it.isNotEmpty() })
    }

    @Test
    fun `the field is not copied at all when the screen goes, or the switch goes off, before the pause`() {
        toPassphrase()
        model.setUseBip39Passphrase(true)
        val field = Field()
        field.text = chars("secret")
        model.passphraseChanged(field.read)
        model.setUseBip39Passphrase(false)
        model.passphraseChanged(field.read)
        paused()
        assertEquals(0, field.copies.size)

        model.setUseBip39Passphrase(true)
        model.passphraseChanged(field.read)
        model.close()
        paused()
        assertEquals(0, field.copies.size)
    }

    @Test
    fun `a refused import zeroes its copies, says why, and the error goes when its cause changes`() {
        toPassphrase()
        model.setUseBip39Passphrase(true)

        /** What is said under the first field, under the second, and about neither. */
        fun said() = listOf(state.passphraseProblem, state.confirmationProblem, state.errorMessage.ifEmpty { null })
        val nothing = listOf(null, null, null)

        fun refused(passphrase: String, confirmation: String): List<String?> {
            val copies = listOf(chars(passphrase), chars(confirmation))
            model.importWallet({ copies[0] }, { copies[1] })
            assertTrue(copies.all { it.zeroed() })
            assertFalse(state.isImportingWallet)
            return said()
        }

        assertEquals(
            listOf("Type the passphrase, or turn off \"This seed has a passphrase\".", null, null), refused("", "")
        )
        model.passphraseChanged { chars("secret") }
        paused()
        assertEquals("typing the passphrase answers it", nothing, said())

        val differ = listOf(null, "The two passphrases don't match.", null)
        assertEquals(differ, refused("secret", "secreT"))
        model.confirmationChanged()
        assertEquals(nothing, said())

        assertEquals(differ, refused("secret", "other"))
        model.passphraseChanged { chars("other") }
        assertEquals("either field can be the one put right", nothing, said())

        assertEquals("what the rules refuse is said under the first", listOf(SeedTextRules.PASSPHRASE_EDGE_SPACE, null, null), refused("other ", "other "))
        model.setUseBip39Passphrase(false)
        assertEquals(nothing, said())

        model.setUseBip39Passphrase(true)
        assertEquals(differ, refused("secret", "other"))
        model.goToPreviousStep()
        assertNull("nor is it there on the way back", state.confirmationProblem)
        assertEquals(emptyList<Import>(), imports)
    }

    @Test
    fun `an import the vault refuses says why, and the words stay for another try`() {
        toPassphrase()
        model.importWallet({ chars("") }, { chars("") })
        assertTrue(state.isImportingWallet)

        result.complete(WalletCreationResult.Error(WalletCreationError.VAULT_HAS_WALLET))

        assertFalse(state.isImportingWallet)
        assertEquals(WalletCreationError.VAULT_HAS_WALLET.message, state.errorMessage)
        assertEquals(12, state.mnemonicWords.size)
        assertEquals(0, imported)
    }

    @Test
    fun `an import gets the words, the network's path, the passphrase and the account, then zeroes the words`() {
        model.setTestnetMode(true)
        model.setHighestAccount(7)
        toPassphrase()
        val held = state.mnemonicWords
        model.setUseBip39Passphrase(true)
        val copies = listOf(chars("two words"), chars("two words"))

        model.importWallet({ copies[0] }, { copies[1] })
        model.importWallet({ chars("two words") }, { chars("two words") })

        // The confirmation is zeroed once compared; the passphrase is the import's until it returns
        assertTrue(copies[1].zeroed())
        assertFalse(copies[0].zeroed())
        assertEquals(
            listOf(Import(abandonAbout, DerivationPaths.forNetwork(true), "two words", 7)),
            imports
        )
        assertEquals(0, imported)
        result.complete(success)
        assertEquals(1, imported)
        assertTrue(copies.all { it.zeroed() })
        assertTrue(held.all { it.zeroed() })
        assertTrue(state.mnemonicWords.isEmpty())
    }

    @Test
    fun `a second tap while the import runs copies neither field`() {
        toPassphrase()
        model.setUseBip39Passphrase(true)
        val passphrase = Field().apply { text = chars("two words") }
        val confirmation = Field().apply { text = chars("two words") }

        model.importWallet(passphrase.read, confirmation.read)
        assertTrue(state.isImportingWallet)
        model.importWallet(passphrase.read, confirmation.read)
        model.importWallet(passphrase.read, confirmation.read)

        assertEquals("each field copied once, for the import that runs", 1, passphrase.copies.size)
        assertEquals(1, confirmation.copies.size)
        assertTrue(confirmation.copies.all { it.zeroed() })
        assertEquals(1, imports.size)
        result.complete(success)
        assertEquals(1, imported)
        assertTrue("the passphrase too, once the import has returned", (passphrase.copies + confirmation.copies).all { it.zeroed() })
    }

    @Test
    fun `an invalid seed is refused before either field is copied`() {
        toWords(last = "abandon")
        val field = Field().apply { text = chars("secret") }
        model.setUseBip39Passphrase(true)
        model.importWallet(field.read, field.read)
        assertEquals("These words don't form a valid seed. Check each word.", state.errorMessage)
        assertEquals(0, field.copies.size)
    }

    @Test
    fun `a passphrase typed and then switched off is not used`() {
        toPassphrase()
        model.setUseBip39Passphrase(true)
        model.passphraseChanged { chars("secret") }
        model.setUseBip39Passphrase(false)

        val field = Field()
        model.importWallet(field.read, field.read)

        assertEquals("", imports.single().passphrase)
        assertEquals("a seed without a passphrase reads neither field", 0, field.copies.size)
    }

    // ---- the session ended meanwhile ----------------------------------------------------------

    @Test
    fun `an import that ends after the screen has gone moves nothing`() {
        toPassphrase()
        val held = state.mnemonicWords
        model.importWallet({ chars("") }, { chars("") })
        assertEquals(1, imports.size)

        // The app was left: the session ended, the gate took the screen off the stack
        model.close()
        assertTrue("the words are zeroed with the screen", held.all { it.zeroed() })
        result.complete(success)

        assertEquals("no move to Home under the Unlock screen", 0, imported)
    }

    @Test
    fun `the entropy and passphrase an import is given are zeroed once it returns, accepted or refused`() {
        // A BIP-39 vector whose entropy is not zero (7f x 16), so its zeroing shows
        model.goToNextStep()
        "legal winner thank year wave sausage worth useful legal winner thank yellow".split(" ").forEach(model.seed::add)
        model.acceptSeedWarning(true)
        model.goToNextStep()
        assertEquals(3, state.currentStep)
        model.setUseBip39Passphrase(true)
        model.importWallet({ chars("two words") }, { chars("two words") })
        val (entropy, passphrase) = given.single()
        assertEquals("7f".repeat(16), imports.single().entropy)
        assertFalse("read intact while the import runs", entropy.zeroed() || passphrase.zeroed())
        result.complete(WalletCreationResult.Error(WalletCreationError.STORAGE_FAILED))
        assertTrue(entropy.zeroed())
        assertTrue(passphrase.zeroed())

        result = OneShot()
        model.importWallet({ chars("two words") }, { chars("two words") })
        result.complete(success)
        assertTrue(given[1].first.zeroed() && given[1].second.zeroed())
    }

    @Test
    fun `an import asked for after the screen has gone takes nothing and zeroes its copies`() {
        toPassphrase()
        model.setUseBip39Passphrase(true)
        model.close()
        // A tap that reaches the model after the screen went: close() zeroed the words, so they
        // are typed and accepted again here to get past the checks that come before the fields are read
        repeat(11) { model.seed.add("abandon") }
        model.seed.add("about")
        model.acceptSeedWarning(true)
        val copies = listOf(chars("two words"), chars("two words"))
        model.importWallet({ copies[0] }, { copies[1] })
        assertTrue(copies.all { it.zeroed() })
        assertEquals(emptyList<Import>(), imports)
        assertFalse(state.isImportingWallet)
    }

    @Test
    fun `closing a wizard that started nothing zeroes its words`() {
        toWords()
        val held = state.mnemonicWords
        model.close()
        assertTrue(held.all { it.zeroed() })
    }

    @Test
    fun `onImported runs back on the main loop thread after background creation`() {
        val mainThread = Thread.currentThread()
        val bgLoop = TestLoop(immediate = true)
        var importedThread: Thread? = null
        val m = ImportWalletViewModel(
            fingerprintOf = { _, _ -> null },
            create = { _, _, _, _ -> withContext(Dispatch.background) { success } },
            scope = lazy { Scope(bgLoop) },
        ).also { it.onImported = { importedThread = Thread.currentThread() } }
        m.goToNextStep()
        repeat(11) { m.seed.add("abandon") }
        m.seed.add("about")
        m.acceptSeedWarning(true)
        m.goToNextStep()
        m.importWallet({ chars("") }, { chars("") })
        bgLoop.runUntil { importedThread != null }
        assertSame(mainThread, importedThread)
    }

    @Test
    fun `an import launched from inside a running step receives real secrets when active and zeroes when cancelled`() {
        // A BIP-39 vector whose entropy is not zero (7f x 16)
        model.goToNextStep()
        "legal winner thank year wave sausage worth useful legal winner thank yellow".split(" ").forEach(model.seed::add)
        model.acceptSeedWarning(true)
        model.goToNextStep()
        model.setUseBip39Passphrase(true)

        // Active: queued behind an outer step on mainImmediate
        val activePass = chars("two words")
        val activeConfirm = chars("two words")
        scope.value.launch {
            model.importWallet({ activePass }, { activeConfirm })
            assertTrue("confirmation is zeroed right after compare", activeConfirm.zeroed())
            assertFalse("passphrase stays intact while import is queued", activePass.zeroed())
        }
        assertEquals("7f".repeat(16), imports.single().entropy)
        assertEquals("two words", imports.single().passphrase)
        result.complete(success)
        assertTrue(activePass.zeroed())
        assertTrue(given.single().first.zeroed() && given.single().second.zeroed())

        // Cancelled before the queued step starts: never runs create, still zeroes passphrase
        val cancelLoop = TestLoop(immediate = true)
        val cancelScope = Scope(cancelLoop)
        val cancelImports = ArrayList<Import>()
        val cancelModel = ImportWalletViewModel(
            fingerprintOf = { _, _ -> null },
            create = { entropy, path, passphrase, account ->
                cancelImports += Import(entropy.joinToString("") { "%02x".format(it) }, path, String(passphrase), account)
                success
            },
            scope = lazy { cancelScope },
        )
        cancelModel.goToNextStep()
        "legal winner thank year wave sausage worth useful legal winner thank yellow".split(" ").forEach(cancelModel.seed::add)
        cancelModel.acceptSeedWarning(true)
        cancelModel.goToNextStep()
        cancelModel.setUseBip39Passphrase(true)

        val cancelledPass = chars("two words")
        val cancelledConfirm = chars("two words")
        cancelScope.launch {
            cancelModel.importWallet({ cancelledPass }, { cancelledConfirm })
            cancelModel.close()
        }
        cancelLoop.runUntilIdle()
        assertTrue("passphrase zeroed even though queued import never started", cancelledPass.zeroed())
        assertTrue(cancelledConfirm.zeroed())
        assertTrue(cancelImports.isEmpty())
    }
}
