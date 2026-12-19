package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.crypto.hmac
import io.github.yojen7.permafrost.data.model.WalletState
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.domain.service.bitcoin.MasterKey
import io.github.yojen7.permafrost.testdata.Bip39Vectors
import io.github.yojen7.permafrost.btc.ByteVector32
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.encode
import io.github.yojen7.permafrost.btc.xprv
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The master key owns its arrays and wiping the wallet zeroes them. Constructors copy
 * caller input, and every extended-key private-key view has its own owner.
 */
class MasterKeyTest {

    private fun ByteArray.zeroed() = all { it == 0.toByte() }

    @Test
    fun `key constructors copy their inputs and private key views are independent`() {
        val bytes = ByteArray(64) { (it + 1).toByte() }
        val secret = ByteVector32(bytes, 0)
        val chain = ByteVector32(bytes, 32)
        val key = DeterministicWallet.ExtendedPrivateKey(secret, chain, 0, KeyPath.empty, 0L)
        val private = key.privateKey
        assertNotSame(secret, key.secretkeybytes)
        assertNotSame(chain, key.chaincode)
        assertNotSame(secret, private.value)
        assertNotSame(private.value, PrivateKey(secret).value)
        bytes.fill(0)
        assertTrue("the extended key owns a copy", !key.secretkeybytes.toByteArray().zeroed() && !key.chaincode.toByteArray().zeroed())
        assertTrue("the private key owns another copy", !private.value.toByteArray().zeroed())
        val extendedPublic = key.extendedPublicKey
        key.wipe()
        assertTrue(key.secretkeybytes.toByteArray().zeroed() && key.chaincode.toByteArray().zeroed())
        assertTrue(extendedPublic.chaincode.toByteArray().zeroed())
        assertTrue(!private.value.toByteArray().zeroed())
    }

    @Test
    fun `the master key is DeterministicWallet's, for every BIP-39 vector`() {
        for (v in Bip39Vectors.english) {
            val master = MasterKey.of(v.seed)
            assertEquals(v.mnemonic, DeterministicWallet.generate(v.seed), master.key)
            assertEquals(v.mnemonic, v.xprv, master.key.encode(DeterministicWallet.xprv))
        }
    }

    @Test
    fun `wipe zeroes the key bitcoin-kmp reads, and the seed is left as it was`() {
        val seed = Bip39Vectors.english.first().seed
        val copy = seed.copyOf()
        val master = MasterKey.of(seed)
        val key = master.key
        master.wipe()
        assertTrue(key.secretkeybytes.toByteArray().zeroed())
        assertTrue(key.chaincode.toByteArray().zeroed())
        assertTrue(key.privateKey.value.toByteArray().zeroed())
        assertArrayEquals(copy, seed)
    }

    /** WalletState.wipe() reaches the library-owned arrays. */
    @Test
    fun `wiping a wallet's state zeroes its master key`() {
        val keys = BitcoinService().walletFromSeed(Bip39Vectors.english.first().seed, "m/84'/0'/0'")!!
        val state = WalletState("w", "m/84'/0'/0'", keys.fingerprint, keys.master, keys.accountPublicKey)
        val key = state.key().withMaster { it }!!
        state.wipe()
        assertTrue(key.secretkeybytes.toByteArray().zeroed())
        assertTrue(key.chaincode.toByteArray().zeroed())
        assertTrue(key.extendedPublicKey.chaincode.toByteArray().zeroed())
    }

    @Test
    fun `a wallet wipe waits for the complete master key operation`() {
        val path = "m/84'/0'/0'"
        val keys = BitcoinService().walletFromSeed(Bip39Vectors.english.first().seed, path)!!
        val state = WalletState("w", path, keys.fingerprint, keys.master, keys.accountPublicKey)
        val key = state.key().withMaster { it }!!
        lateinit var wiping: Thread
        val held = try {
            state.key().withMaster { borrowed ->
                wiping = thread { state.wipe() }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (wiping.isAlive && wiping.state != Thread.State.BLOCKED && System.nanoTime() < deadline) {
                    Thread.yield()
                }
                wiping.state == Thread.State.BLOCKED && state.key().isOpen &&
                    borrowed === key && !borrowed.secretkeybytes.toByteArray().zeroed()
            }
        } finally {
            wiping.join()
        }
        assertEquals(true, held)
        assertTrue(key.secretkeybytes.toByteArray().zeroed())
        assertNull(state.key().withMaster<Boolean> { error("used a wiped key") })
    }

    @Test
    fun `wallet wipe publishes its flag before zeroing the master`() {
        val keys = BitcoinService().walletFromSeed(Bip39Vectors.english.first().seed, "m/84'/0'/0'")!!
        val state = WalletState("w", "m/84'/0'/0'", keys.fingerprint, keys.master, keys.accountPublicKey)
        val key = state.key().withMaster { it }!!
        var observed = false
        state.wipe {
            observed = !state.key().isOpen
            assertFalse(key.secretkeybytes.toByteArray().zeroed())
        }
        assertTrue(observed)
        assertTrue(key.secretkeybytes.toByteArray().zeroed())
        assertTrue(key.chaincode.toByteArray().zeroed())
    }

    @Test
    fun `walletFromSeed gives what DeterministicWallet gives, and leaves the seed`() {
        val service = BitcoinService()
        for (v in Bip39Vectors.english.take(6)) {
            val seed = v.seed.copyOf()
            val got = service.walletFromSeed(seed, "m/84'/1'/0'")!!
            val master = DeterministicWallet.generate(v.seed)
            assertEquals(master.derivePrivateKey(KeyPath("m/84'/1'/0'")).extendedPublicKey, got.accountPublicKey)
            assertEquals(service.fingerprint(v.seed), got.fingerprint)
            assertArrayEquals(v.seed, seed)
            got.master.wipe()
        }
        assertNull(service.walletFromSeed(ByteArray(64), "not a path"))
    }

    @Test
    fun `hmacSha512 is HMAC-SHA512 including 127, 128 and 129 byte keys`() {
        val random = Random(512)
        val keySizes = listOf(0, 1, 64, 127, 128, 129, 256) + List(100) { random.nextInt(300) }
        for (size in keySizes) {
            val key = ByteArray(size).also(random::nextBytes)
            val data = ByteArray(random.nextInt(300)).also(random::nextBytes)
            val mac = Mac.getInstance("HmacSHA512").apply {
                init(SecretKeySpec(if (key.isEmpty()) ByteArray(1) else key, "HmacSHA512"))
            }
            // SecretKeySpec refuses an empty key; HMAC pads it with zeros, as one zero byte is
            val expected = mac.doFinal(data)
            assertArrayEquals("keySize=$size", expected, hmac("SHA-512", key, data, 128))
        }
    }

    @Test
    fun `DerivedWalletKeys wipe zeroes master key and toString hides key material`() {
        val keys = BitcoinService().walletFromSeed(Bip39Vectors.english.first().seed, "m/84'/0'/0'")!!
        val secretHex = keys.master.key.secretkeybytes.toHex()
        val chainHex = keys.master.key.chaincode.toHex()
        assertFalse(keys.toString().contains(secretHex, ignoreCase = true))
        assertFalse(keys.toString().contains(chainHex, ignoreCase = true))
        assertFalse(keys.master.toString().contains(secretHex, ignoreCase = true))
        assertFalse(keys.master.toString().contains(chainHex, ignoreCase = true))

        val key = keys.master.key
        keys.wipe()
        assertTrue(key.secretkeybytes.toByteArray().zeroed())
        assertTrue(key.chaincode.toByteArray().zeroed())
    }

    @Test
    fun `a deliberately published account xpub outlives its private key`() {
        val keys = BitcoinService().walletFromSeed(Bip39Vectors.english.first().seed, "m/84'/0'/0'")!!
        val chain = keys.accountPublicKey.chaincode.toByteArray()
        assertFalse(chain.zeroed())
        keys.wipe()
        assertArrayEquals(chain, keys.accountPublicKey.chaincode.toByteArray())
    }

    @Test
    fun `production secret construction is limited to the ownership inventory`() {
        val roots = listOf(File("src/main"), File("../signer/src/main"), File("../signer/src/bitcoin-kmp/commonMain"), File("../signer/src/secp256k1/java"))
        roots.forEach { assertTrue("run from the app project dir, beside signer/: ${it.absolutePath}", it.isDirectory) }
        data class Expected(val symbol: String, val count: Int, val wipe: String)

        val privateKey = "../signer/src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/PrivateKey.kt"
        val extendedPrivateKey = "../signer/src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/DeterministicWallet.kt"
        val inventory = mapOf(
            "../signer/src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/Crypto.kt" to listOf(
                Expected("private value copy", 1, "Crypto.sign keyBytes.fill(0) in finally"),
            ),
            privateKey to listOf(
                Expected("PrivateKey", 3, "fromOwned/fromBase58/fromHex returned keys own their arrays; decoded inputs wiped in finally"),
                Expected("private value copy", 3, "plus/publicKey finally"),
                Expected("fromOwned", 1, "plus transfers native sum to the returned key"),
            ),
            extendedPrivateKey to listOf(
                Expected("PrivateKey", 1, "privateKey getter transfers an independent key to its caller"),
                Expected("ExtendedPrivateKey", 1, "the fromOwned result owns its arrays"),
                Expected("privateKey property", 1, "publicKey cache wipes its temporary in finally"),
                Expected("derivePrivateKey", 6, "returned child owner; derivation buffers and intermediates wiped"),
                Expected("generate", 2, "ByteArray forwarding transfers ownership; ByteVector seed copy wiped in finally"),
                Expected("secretkeybytes copy", 1, "constructor transfers the copy to the returned extended key"),
                Expected("chaincode copy", 3, "constructor owner, xpub cache wiped unless published, HMAC key finally"),
                Expected("secret array copy", 2, "hardened data and parent-secret copies wiped in derivePrivateKey finally"),
                Expected("fromOwned", 3, "child/master transfer; public derivation temporary wiped"),
            ),
            "src/main/java/io/github/yojen7/permafrost/core/storage/VaultCrypto.kt" to listOf(
                Expected("secret array copy", 1, "body copies wallet.entropy into vault body zeroed on session close"),
            ),
            "src/main/java/io/github/yojen7/permafrost/domain/service/bitcoin/Bip39Seed.kt" to listOf(
                Expected("secret array copy", 1, "indexes wipes its extended entropy copy in finally"),
            ),
            "src/main/java/io/github/yojen7/permafrost/domain/service/bitcoin/MasterKey.kt" to listOf(
                Expected("generate", 1, "MasterKey delegates wipe to the extended key"),
            ),
            "src/main/java/io/github/yojen7/permafrost/domain/Wallet.kt" to listOf(
                Expected("entropy copy", 1, "matchesPaperBackup wipes the stored copy in finally"),
            ),
            "src/main/java/io/github/yojen7/permafrost/data/repository/WalletRepository.kt" to listOf(
                Expected("entropy copy", 1, "stored entropy wiped in finally after the session seed is derived"),
                Expected("Bip39Seed.seed", 1, "derived seed wiped in finally after walletFromSeed"),
            ),
            "src/main/java/io/github/yojen7/permafrost/domain/manager/PassphraseManager.kt" to listOf(
                Expected("entropy copy", 2, "canReadKey wipes immediately; seedOf wipes in finally"),
                Expected("Bip39Seed.seed", 1, "seedOf callers setWalletPassphrase and fingerprint wipe seed in finally"),
            ),
            "src/main/java/io/github/yojen7/permafrost/domain/manager/WalletCreationManager.kt" to listOf(
                Expected("secret array copy", 1, "withEntropyCopy wipes the copy in finally even when buildWallet fails"),
                Expected("Bip39Seed.seed", 1, "buildWallet wipes derived seed in finally after fingerprint"),
            ),
            "src/main/java/io/github/yojen7/permafrost/domain/service/bitcoin/KnownSeeds.kt" to listOf(
                Expected("Bip39Seed.indexes", 1, "warning wipes word indexes in finally"),
            ),
            "src/main/java/io/github/yojen7/permafrost/feature/wallet/create/ImportWalletViewModel.kt" to listOf(
                Expected("SeedWords", 1, "import wizard wipes seed on Back, import success and close"),
                Expected("entropy copy", 3, "validation wipes immediately; fingerprint finally; import launch onEnd"),
            ),
            "src/main/java/io/github/yojen7/permafrost/feature/wallet/create/LastWordScreen.kt" to listOf(
                Expected("SeedWords", 1, "LastWordScreen wipes seed in onRemoved"),
                Expected("word index copy", 1, "calculate wipes word indexes in finally"),
            ),
            "src/main/java/io/github/yojen7/permafrost/feature/wallet/create/SeedWords.kt" to listOf(
                Expected("Bip39Seed.entropy", 1, "caller owns the returned entropy array; indexes wiped in finally"),
                Expected("word char copy", 1, "add copies wordlist word into taken; zeroed on remove, shrink, backspace and wipe"),
            ),
            "src/main/java/io/github/yojen7/permafrost/feature/wallet/details/PaperBackupScreen.kt" to listOf(
                Expected("SeedWords", 1, "PaperBackupCheck wipes seed in check finally and close"),
                Expected("entropy copy", 2, "validation and entered copies wiped in finally; words wiped in check finally and close"),
            ),
            "src/main/java/io/github/yojen7/permafrost/domain/service/bitcoin/BitcoinService.kt" to listOf(
                Expected("derivePrivateKey", 1, "account temporary wiped after publishExtendedPublicKey"),
                Expected("Bip39Seed.seed", 1, "fingerprint wipes derived seed in finally"),
            ),
            "../signer/src/main/java/io/github/yojen7/permafrost/signer/internal/SingleSigSigningScope.kt" to listOf(
                Expected("derivePrivateKey", 2, "account and extended signing temporaries wiped in finally"),
                Expected("privateKey property", 1, "gate owns success; signingKey wipes every other path"),
            ),
        )
        val patterns = listOf(
            "PrivateKey" to Regex("""\bPrivateKey\s*\("""),
            "ExtendedPrivateKey" to Regex("""\bExtendedPrivateKey\s*\("""),
            "privateKey property" to Regex("""\.privateKey\b"""),
            "derivePrivateKey" to Regex("""\bderivePrivateKey\s*\("""),
            "generate" to Regex("""\bgenerate\s*\("""),
            "private value copy" to Regex("""\b(?:privateKey|that|this)(?:!!)?\s*\.\s*value\s*\.\s*toByteArray\s*\("""),
            "secretkeybytes copy" to Regex("""\bsecretkeybytes\s*\.\s*toByteArray\s*\("""),
            "chaincode copy" to Regex("""(?:\b(?:masterPrivateKey|master\.key|extended|account|current|child)(?:!!)?\s*\.\s*chaincode|(?<![\w.])chaincode)\s*\.\s*toByteArray\s*\("""),
            "secret array copy" to Regex("""\b(?:owned|secret|keyBytes|chain|secretkeybytes|chaincode|value|entered|stored|entropy|typed)(?:!!)?\s*\??\.\s*(?:copyOf|copyInto|copyOfRange)\s*\("""),
            "fromHex" to Regex("""\bfromHex\s*\("""),
            "fromBase58" to Regex("""\bfromBase58\s*\("""),
            "fromOwned" to Regex("""\bfromOwned\s*\("""),
            "entropy copy" to Regex("""\??\.\s*entropy\s*\(\s*\)"""),
            "word index copy" to Regex("""\??\.\s*indexes\s*\(\s*\)"""),
            "Bip39Seed.entropy" to Regex("""\bBip39Seed\s*\??\.\s*entropy\s*\("""),
            "Bip39Seed.indexes" to Regex("""\bBip39Seed\s*\??\.\s*indexes\s*\(\s*[^)\s]"""),
            "Bip39Seed.seed" to Regex("""\bBip39Seed\s*\??\.\s*seed\s*\("""),
            "word char copy" to Regex("""\b\w*word\w*(?:!!)?(?:\s*\[[^\]]*\])?\s*\??\.\s*toCharArray\s*\(""", RegexOption.IGNORE_CASE),
            "SeedWords" to Regex("""\bSeedWords\s*\("""),
        )
        val barePrivateValue = Regex("""(?<![\w.])value\s*\.\s*toByteArray\s*\(""")
        val hits = ArrayList<Triple<String, String, Int>>()
        for (root in roots) {
            for (file in root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }) {
                val rel = file.absoluteFile.relativeTo(File("").absoluteFile).invariantSeparatorsPath
                val source = withoutComments(file.readText(), maskStrings = true)
                val privateExtendedEnd = if (rel == extendedPrivateKey) source.indexOf("public data class ExtendedPublicKey") else Int.MAX_VALUE
                for ((symbol, pattern) in patterns) {
                    for (match in pattern.findAll(source)) {
                        if (isDeclaration(source, match.range.first)) continue
                        if (symbol == "private value copy" && rel != privateKey && (match.value.startsWith("that") || match.value.startsWith("this"))) continue
                        if (rel != extendedPrivateKey && symbol == "chaincode copy" && !match.value.substringBefore("chaincode").contains(".")) continue
                        if (symbol == "chaincode copy" && match.range.first > privateExtendedEnd) continue
                        if (symbol == "generate" && rel != extendedPrivateKey) {
                            val receiver = source.substring(0, match.range.first).takeLast(50)
                            if (!Regex("""DeterministicWallet\s*\.\s*$""").containsMatchIn(receiver)) continue
                        }
                        if (symbol == "fromHex" || symbol == "fromBase58") {
                            val receiver = source.substring(0, match.range.first).takeLast(50)
                            if (rel != privateKey && !Regex("""PrivateKey\s*\.\s*$""").containsMatchIn(receiver)) continue
                        }
                        hits += Triple(rel, symbol, source.lineNumber(match.range.first))
                    }
                }
                if (rel == privateKey) {
                    for (match in barePrivateValue.findAll(source)) {
                        hits += Triple(rel, "private value copy", source.lineNumber(match.range.first))
                    }
                }
            }
        }
        val expectedCounts = inventory.flatMap { (path, sites) -> sites.map { (path to it.symbol) to it.count } }.toMap()
        val actualCounts = hits.groupingBy { it.first to it.second }.eachCount()
        assertEquals(
            "secret sites and their wipe ownership must match the inventory: $inventory; hits=$hits",
            expectedCounts,
            actualCounts,
        )
    }

    @Test
    fun `production source never formats private keys or their secret vector views`() {
        val roots = listOf(File("src/main"), File("../signer/src/main"), File("../signer/src/bitcoin-kmp/commonMain"), File("../signer/src/secp256k1/java"))
        val patterns = listOf(
            Regex("""\$\{?\s*(?:masterPrivateKey|master\.key|master|privateKey|owned|secret|keyBytes|chain|secretkeybytes|chaincode)\b"""),
            Regex("""\$(?:(?:entered|stored|entropy|typed)\b|\{\s*(?:[\w.]+\.)?(?:entered|stored|entropy|typed)\s*\})"""),
            Regex("""\b(?:masterPrivateKey|master\.key|master|privateKey)(?:!!)?(?:\.value)?\s*\??\.\s*(?:toString|toHex|toBase58)\s*\("""),
            Regex("""\b(?:masterPrivateKey|master\.key|extended|account)(?:!!)?\s*\??\.\s*encode\s*\("""),
            Regex("""\b(?:owned|secret|keyBytes|chain|secretkeybytes|chaincode|entered|stored|entropy|typed)(?:!!)?\s*\??\.\s*(?:toString|toHex|toBase58|contentToString|concatToString|joinToString|decodeToString|clone)\s*\("""),
            Regex("""\b(?:secret|chain|secretKeyBytes|childSecret|childChain|parentSecret|hmacKey|seed|keyBytes|entered|stored|entropy|typed)(?:!!)?\s*\??\.\s*(?:contentToString|decodeToString|clone)\s*\("""),
            Regex("""\b(?:\w*word\w*|taken)(?:!!)?(?:\s*\[[^\]]*\])?\s*\??\.\s*(?:decodeToString|clone)\s*\(""", RegexOption.IGNORE_CASE),
            Regex("""\bHex\s*\.\s*encode\s*\(\s*(?:[\w.]+\.)?(?:privateKey|owned|secret|keyBytes|chain|secretkeybytes|chaincode|data|entered|stored|entropy|typed)\b"""),
            Regex("""\bString\s*\(\s*(?:[\w.]+\.)?(?:entered|stored|entropy|typed)\b"""),
        )
        val hits = ArrayList<String>()
        for (root in roots) {
            for (file in root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }) {
                val rel = file.absoluteFile.relativeTo(File("").absoluteFile).invariantSeparatorsPath
                val source = withoutComments(file.readText(), maskStrings = false)
                for (pattern in patterns) {
                    for (match in pattern.findAll(source)) {
                        hits += "$rel:${source.lineNumber(match.range.first)}: ${match.value}"
                    }
                }
            }
        }
        assertEquals("private keys and their secret vector views must never be formatted: $hits", emptyList<String>(), hits)
    }

    // These scans enforce only the direct source spellings above. They cannot see aliases, reflection
    // or wrappers, and a listed wipe site does not by itself prove runtime erasure.
    private fun isDeclaration(source: String, at: Int): Boolean =
        Regex("""\b(?:fun|class)\s+$""").containsMatchIn(source.substring(0, at).takeLast(30))

    private fun String.lineNumber(at: Int): Int = substring(0, at).count { it == '\n' } + 1

    private fun withoutComments(source: String, maskStrings: Boolean): String {
        val out = StringBuilder(source.length)
        var i = 0
        fun masked(c: Char) = if (c == '\n' || c == '\r') c else ' '
        while (i < source.length) {
            if (source.startsWith("//", i)) {
                while (i < source.length && source[i] != '\n') out.append(masked(source[i++]))
            } else if (source.startsWith("/*", i)) {
                out.append(masked(source[i++])).append(masked(source[i++]))
                while (i < source.length && !source.startsWith("*/", i)) out.append(masked(source[i++]))
                if (i < source.length) out.append(masked(source[i++])).append(masked(source[i++]))
            } else if (source.startsWith("\"\"\"", i)) {
                repeat(3) { out.append(if (maskStrings) masked(source[i]) else source[i]); i++ }
                while (i < source.length && !source.startsWith("\"\"\"", i)) {
                    out.append(if (maskStrings) masked(source[i]) else source[i]); i++
                }
                repeat(3) { if (i < source.length) { out.append(if (maskStrings) masked(source[i]) else source[i]); i++ } }
            } else if (source[i] == '"' || source[i] == '\'') {
                val quote = source[i]
                out.append(if (maskStrings) masked(source[i]) else source[i]); i++
                while (i < source.length) {
                    val c = source[i++]
                    out.append(if (maskStrings) masked(c) else c)
                    if (c == '\\' && i < source.length) {
                        val escaped = source[i++]
                        out.append(if (maskStrings) masked(escaped) else escaped)
                    } else if (c == quote) break
                }
            } else {
                out.append(source[i++])
            }
        }
        return out.toString()
    }
}
