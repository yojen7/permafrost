package io.github.yojen7.permafrost.storage

import io.github.yojen7.permafrost.core.run.runBlocking
import io.github.yojen7.permafrost.core.storage.StoredWallet
import io.github.yojen7.permafrost.core.storage.Vault.UnlockResult
import io.github.yojen7.permafrost.core.storage.VaultCrypto
import io.github.yojen7.permafrost.core.storage.VaultSession
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.Wallet
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The vault body (v2): `0x02 | n | entropy (n) | metadata JSON`. It replaces the JSON record of
 * WalletKeys and WalletMetadata; the tests that pinned the old record's codec keep their names here,
 * for what each still means: nothing is lost on a round trip, and a record that doesn't read is
 * refused rather than read as something else.
 */
class VaultBodyTest {

    @Test
    fun `wallet creation and storage accept exactly the five entropy lengths`() {
        for (n in -128..255) {
            assertEquals("size $n", n in setOf(16, 20, 24, 28, 32), VaultCrypto.isEntropySize(n))
        }
    }

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var t: TestVault

    @Before
    fun setUp() {
        t = TestVault(tmp.newFolder())
    }

    /** Every metadata field away from its default. */
    private val fullyPopulated = WalletMetadata(
        id = "wallet-1", name = "Main Wallet", derivationPath = "m/84'/0'/5'", masterFingerprint = "1a2b3c4d",
        hasPassphrase = true, createdAt = 1_700_000_000_000L, accounts = listOf(0, 1, 5), activeAccountNumber = 5,
    )

    /** Entropy holding every byte value from 0x80 on: not UTF-8. */
    private fun entropy(size: Int) = ByteArray(size) { (0x80 + it * 3).toByte() }

    private fun body(entropy: ByteArray, metadata: WalletMetadata = fullyPopulated) =
        VaultCrypto.body(StoredWallet(entropy, metadata))

    /** The entropy as an open vault reads it from [body]: none unless the metadata reads too. */
    private fun entropyOf(body: ByteArray): ByteArray? =
        VaultCrypto.metadata(body)?.let { VaultCrypto.entropySize(body) }?.let { body.copyOfRange(2, 2 + it) }

    // ---- the names kept from WalletKeysJsonTest --------------------------------------------------

    @Test
    fun `fully populated key survives a round-trip unchanged`() {
        for (size in listOf(16, 20, 24, 28, 32)) {
            val b = body(entropy(size))
            assertEquals(2 + size + fullyPopulated.toJson().toByteArray().size, b.size)
            assertEquals(2.toByte(), b[0])
            assertEquals(size.toByte(), b[1])
            assertArrayEquals(entropy(size), entropyOf(b))
            assertEquals(fullyPopulated, VaultCrypto.metadata(b))
        }
    }

    @Test
    fun `a key JSON survives two round-trips identically`() {
        val once = body(entropy(32))
        val twice = body(entropyOf(once)!!, VaultCrypto.metadata(once)!!)
        assertArrayEquals(once, twice)
    }

    @Test
    fun `fingerprint is normalized to lowercase on read`() {
        val b = body(entropy(16), fullyPopulated.copy(masterFingerprint = "1A2B3C4D"))
        assertEquals("1a2b3c4d", VaultCrypto.metadata(b)!!.masterFingerprint)
    }

    @Test
    fun `a record missing key material fails loudly rather than defaulting`() {
        val good = body(entropy(24))
        val refused = buildList {
            // Versions this app doesn't write: 1 was never a byte, 0x7B is '{', a v1 JSON record
            for (v in listOf(0x00, 0x01, 0x03, 0x7B, 0xFF)) add("version $v" to good.copyOf().also { it[0] = v.toByte() })
            for (n in listOf(0, 15, 17, 33, 255)) add("length $n" to good.copyOf().also { it[1] = n.toByte() })
            add("cut inside the entropy" to good.copyOf(2 + 10))
            add("version only" to byteArrayOf(2))
            add("no metadata" to good.copyOf(2 + 24))
            add("v1 JSON" to """{"key":{"keyId":"k"},"meta":{}}""".toByteArray())
        }
        for ((what, b) in refused) {
            assertNull(what, VaultCrypto.metadata(b))
            assertNull(what, entropyOf(b))
        }
        assertNull(VaultCrypto.metadata(ByteArray(0)))
        assertNull(entropyOf(ByteArray(0)))
        assertNull("no metadata refused before JSON parsing", VaultCrypto.entropySize(good.copyOf(2 + 24)))
        assertEquals(24, VaultCrypto.entropySize(good))
    }

    @Test
    fun `unknown fields are ignored`() {
        val json = JSONObject(fullyPopulated.toJson()).put("someFutureField", 1).toString().toByteArray()
        val b = byteArrayOf(2, 16) + entropy(16) + json
        assertEquals(fullyPopulated, VaultCrypto.metadata(b))
        assertArrayEquals(entropy(16), entropyOf(b))
    }

    // ---- the body ----------------------------------------------------------------------------------

    @Test
    fun `only the metadata is decoded as text, so entropy that is not UTF-8 reads back`() {
        // A reader decoding the whole body as UTF-8 would turn these bytes into U+FFFD and fail
        val all = ByteArray(32) { (0xE0 + it % 32).toByte() }
        val b = body(all)
        assertArrayEquals(all, entropyOf(b))
        assertEquals(fullyPopulated, VaultCrypto.metadata(b))
    }

    @Test
    fun `only the metadata is decoded as text, also when the entropy holds UTF-8 of several bytes a character`() {
        // Bytes that decode to fewer characters than there are bytes ("é" is 2 bytes, the key emoji
        // 4 bytes and 2 chars): a reader that decodes the whole body and then skips 2 + n characters
        // lands inside the metadata. Invalid bytes alone decode one character each, and don't show it
        for (entropy in listOf("é".repeat(8).toByteArray(), "\uD83D\uDD11".repeat(8).toByteArray(),
            ("é".repeat(4) + "\uD83D\uDD11".repeat(2)).toByteArray())) {
            val b = body(entropy)
            assertArrayEquals(entropy, entropyOf(b))
            assertEquals(fullyPopulated, VaultCrypto.metadata(b))
        }
    }

    @Test
    fun `a size BIP-39 doesn't allow is not written`() {
        for (size in listOf(0, 15, 17, 33)) {
            assertTrue(runCatching { body(ByteArray(size)) }.isFailure)
        }
    }

    @Test
    fun `the body holds a copy, so the maker zeroing its array changes nothing`() {
        val e = entropy(16)
        val b = body(e)
        e.fill(0)
        assertArrayEquals(entropy(16), entropyOf(b))
    }

    // ---- through the vault -------------------------------------------------------------------------

    private fun opened(): VaultSession {
        val r = runBlocking { t.vault.unlock(MAIN, t.sessions.generation()) }
        assertTrue("got $r", r is UnlockResult.Opened)
        return (r as UnlockResult.Opened).session
    }

    private fun setUpWith(stored: StoredWallet) {
        runBlocking { t.vault.setUp(MAIN, null, null, t.sessions.generation()) }
        assertTrue(t.sessions.current()!!.saveWallet(stored))
        t.sessions.close()
    }

    @Test
    fun `a wallet saved, locked and opened again reads the same`() {
        setUpWith(StoredWallet(entropy(32), fullyPopulated))
        val s = opened()
        assertEquals(fullyPopulated, s.metadata())
        assertArrayEquals(entropy(32), s.entropy())
    }

    @Test
    fun `entropy() hands out a copy each time`() {
        setUpWith(StoredWallet(entropy(16), fullyPopulated))
        val s = opened()
        s.entropy()!!.fill(0)
        assertArrayEquals(entropy(16), s.entropy())
    }

    @Test
    fun `renaming keeps the entropy`() {
        setUpWith(StoredWallet(entropy(20), fullyPopulated))
        val s = opened()
        assertTrue(s.updateMetadata(fullyPopulated.copy(name = "renamed")))
        t.sessions.close()
        val again = opened()
        assertEquals("renamed", again.metadata()!!.name)
        assertArrayEquals(entropy(20), again.entropy())
    }

    @Test
    fun `a valid entropy length with unreadable metadata never releases the entropy`() {
        setUpWith(StoredWallet(entropy(16), fullyPopulated))
        t.writeBody(MAIN, byteArrayOf(2, 16) + entropy(16) + "{invalid".toByteArray())
        val session = opened()
        assertTrue(session.hasWallet())
        assertNull(session.metadata())
        assertNull(session.entropy())
        assertTrue(session.deleteWallet())
        assertNull(session.entropy())
        t.sessions.close()
    }

    @Test
    fun `a damaged body fails Home loading while an empty vault permits import`() {
        val wallet = Wallet(t.sessions)
        setUpWith(StoredWallet(entropy(16), fullyPopulated))
        t.writeBody(MAIN, byteArrayOf(2, 16, 0))
        val unreadable = opened()
        assertTrue(unreadable.hasWallet())
        assertNull(unreadable.metadata())
        assertFalse(runBlocking { wallet.loadWalletList() })
        assertTrue(unreadable.deleteWallet())
        assertTrue(runBlocking { wallet.loadWalletList() })
        assertTrue(wallet.wallets.value.isEmpty())
        t.sessions.close()
    }

    @Test
    fun `a v1 record opens as a wallet that doesn't read, and Delete wallet empties it`() {
        setUpWith(StoredWallet(entropy(16), fullyPopulated))
        val v1 = """{"key":{"keyId":"k","mnemonic":"abandon","bip39Seed":"00","fingerprint":"73c5da0a","label":""},""" +
            """"meta":${fullyPopulated.toJson()}}"""
        t.writeBody(MAIN, v1.toByteArray())
        val s = opened()
        assertTrue("still counted as a wallet", s.hasWallet())
        assertNull(s.metadata())
        assertNull(s.entropy())
        assertFalse("nothing to rename", s.updateMetadata(fullyPopulated.copy(name = "x")))
        assertTrue(s.deleteWallet())
        assertFalse(s.hasWallet())
        t.sessions.close()
        assertFalse(opened().hasWallet())
    }
}
