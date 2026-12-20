package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.core.qr.PSBTQREncoder
import io.github.yojen7.permafrost.core.qr.QRDensity
import io.github.yojen7.permafrost.core.qr.ur.UrDecoder
import io.github.yojen7.permafrost.core.qr.ur.UrTypes
import io.github.yojen7.permafrost.domain.bitcoin.carried.Descriptors
import io.github.yojen7.permafrost.domain.service.bitcoin.AccountExport
import io.github.yojen7.permafrost.btc.DeterministicWallet
import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.btc.MnemonicCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The export QR's UR ([AccountExport]), for the KAT kit's wallet K1 (the BIP-39 test mnemonic, no
 * passphrase). The pinned CBOR and UR strings were written by two other implementations from
 * BCR-2020-007 and BCR-2020-010; the mainnet one is checked against BCR-2020-010's test vector 4.
 */
class AccountExportTest {

    private val k1 = KatKit.wallet("K1")
    private val master = DeterministicWallet.generate(io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed(k1.mnemonic.split(" "), k1.passphrase))
    private val fingerprint = k1.fingerprint.toLong(16)

    private fun account(path: String) = master.derivePrivateKey(KeyPath(path)).extendedPublicKey

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun cbor(path: String, testnet: Boolean = false) =
        hex(AccountExport.cbor(fingerprint, account(path), testnet))

    /** The hdkey map, written out with its tag numbers: [tags] is 303, 304, 305 as hex. */
    private fun hdKey(path: String, coin: Int, account: String, network: Int, tags: List<String>): String {
        val key = account(path)
        val (hdKeyTag, keyPathTag, coinInfoTag) = tags
        return "d9${hdKeyTag}a6" +
            "03" + "5821" + key.publickeybytes.toHex() +
            "04" + "5820" + key.chaincode.toHex() +
            "05" + "d9${coinInfoTag}a2" + "0100" + "020$network" +
            "06" + "d9${keyPathTag}a3" + "01" + "86" + "1854f5" + "0${coin}f5" + "${account}f5" + "021a73c5da0a" + "0303" +
            "07" + "d9${keyPathTag}a1" + "01" + "83" + "8400f401f4" + "80" + "f4" +
            "08" + "1a" + "%08x".format(key.parent)
    }

    private val oldTags = listOf("012f", "0130", "0131")

    @Test
    fun mainnetAccount0IsTheWorkedExampleByteForByte() {
        val pinned = "d90194d9012fa603582102707a62fdacc26ea9b63b1c197906f56ee0180d0bcf1966e1a2da34f5f3a09a9b0458204a53a0ab" +
            "21b9dc95869c4e92a161194e03c0ef3ff5014ac692f433c4765490fc05d90131a20100020006d90130a301861854f500f500f502" +
            "1a73c5da0a030307d90130a101838400f401f480f4081a7ef32bdb"
        assertEquals(129, pinned.length / 2)
        assertEquals(pinned, cbor("m/84'/0'/0'"))
        // The same bytes, read field by field: tag 404 (wpkh) around the hdkey
        assertEquals("d90194" + hdKey("m/84'/0'/0'", 0, "00", 0, oldTags), pinned)
        // The key in it is the kit's account xpub
        assertEquals(k1.mainnet.accountKey, account("m/84'/0'/0'").encode(DeterministicWallet.xpub))

        assertEquals(MAINNET_UR, AccountExport.ur(fingerprint, account("m/84'/0'/0'"), testnet = false))
        assertEquals(283, MAINNET_UR.length)
    }

    @Test
    fun testnetSaysItsNetworkAndItsCoinType() {
        val pinned = "d90194d9012fa603582103b88e0fbe3f646337ed93bc0c0f3b843fcf7d2589e5ec884754e6402027a890b40458203c8c2037" +
            "ee4c1621da0d348db51163709a622d0d2838dde6d8419c51f6301c6205d90131a20100020106d90130a301861854f501f500f502" +
            "1a73c5da0a030307d90130a101838400f401f480f4081a0ef4b1af"
        assertEquals(pinned, cbor("m/84'/1'/0'", testnet = true))
        assertEquals("d90194" + hdKey("m/84'/1'/0'", 1, "00", 1, oldTags), pinned)
        assertEquals(k1.testnet.accountKey, account("m/84'/1'/0'").encode(DeterministicWallet.tpub))

        assertEquals(TESTNET_UR, AccountExport.ur(fingerprint, account("m/84'/1'/0'"), testnet = true))
    }

    @Test
    fun anotherAccountHasItsOwnKeyAndItsNumberInTheOrigin() {
        val first = cbor("m/84'/0'/0'")
        val second = cbor("m/84'/0'/1'")
        assertEquals("d90194" + hdKey("m/84'/0'/1'", 0, "01", 0, oldTags), second)
        // Same seed and purpose, so the same parent; another key
        assertEquals(first.takeLast(8), second.takeLast(8))
        assertTrue(account("m/84'/0'/0'").publickeybytes != account("m/84'/0'/1'").publickeybytes)
        // An account number past 23 takes a second byte, as 84 does
        assertEquals("d90194" + hdKey("m/84'/0'/99'", 0, "1863", 0, oldTags), cbor("m/84'/0'/99'"))
    }

    @Test
    fun theUpperCaseUrTheQrShowsReadsBackToo() {
        val ur = AccountExport.ur(fingerprint, account("m/84'/0'/0'"), testnet = false)
        assertEquals(ur, ur.lowercase())
        // Only characters of a QR code's alphanumeric mode once in upper case
        assertTrue(ur.uppercase().all { it in "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:" })
        val read = (UrDecoder().receive(ur.uppercase()) as UrDecoder.Result.Complete).ur
        assertEquals("crypto-output", read.type)
    }

    @Test
    fun aZeroParentFingerprintIsExportedAsZero() {
        val key = account("m/84'/0'/0'").copy(parent = 0)
        assertTrue(hex(AccountExport.cbor(fingerprint, key, testnet = false)).endsWith("0800"))
    }

    @Test
    fun aKeyThatIsNoAccountKeyIsRefused() {
        // The master key: no parent, no path
        assertThrows(IllegalArgumentException::class.java) {
            AccountExport.cbor(fingerprint, master.extendedPublicKey, testnet = false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            AccountExport.cbor(-1, account("m/84'/0'/0'"), testnet = false)
        }
    }

    @Test
    fun theSignedPsbtIsStillACryptoPsbt() {
        assertEquals("crypto-psbt", UrTypes.SIGNED_PSBT)
        val frame = PSBTQREncoder.urFrames(byteArrayOf(0x70, 0x73, 0x62, 0x74, 0xff.toByte()), QRDensity.MEDIUM).single()
        assertTrue(frame, frame.startsWith("UR:CRYPTO-PSBT/"))
    }

    @Test
    fun noPrivateKeyEncoderIsLeft() {
        // The xprv, spending-descriptor, root-key and WIF exports are gone; nothing here may
        // bring one back by name
        val names = listOf(Descriptors::class.java, AccountExport::class.java).flatMap { c -> c.declaredMethods.map { it.name } }
        val privateOnes = names.filter { name ->
            listOf("priv", "prv", "rootkey", "wif", "secret").any { name.lowercase().contains(it) }
        }
        assertTrue("private-key encoders: $privateOnes", privateOnes.isEmpty())
    }

    companion object {
        /** K1, mainnet account 0, as `ur:crypto-output`: what the export QR shows, in upper case. */
        const val MAINNET_UR = "ur:crypto-output/taadmwtaaddlolaxhdclaojoknidzcpssajtptrpfrcecfkkamykjtvtcsbtbdtkcfiyvyoetneeykwf" +
            "nbnyndaahdcxgegunbpyclrhuomdlnnsglmooyhscfglaxrtwsfhykadgeswmowkeosskoghmhztahtaadehoeadaeaoaeamtaaddyotadlncs" +
            "ghykaeykaeykaocyjksktnbkaxaxattaaddyoyadlslraewkadwklawkaycykbwfdnuyfptkpkrn"

        /** K1, testnet account 0, as `ur:crypto-output`. */
        const val TESTNET_UR = "ur:crypto-output/taadmwtaaddlolaxhdclaxromnbsrnfhieiaemwemurfbnbsfrlrfhtkkidaldvwwploflghvafzcxdi" +
            "pdmhqzaahdcxfnlkcxemwygscmcltnbteelgrebyiajonyiddpbtdeetutvatpfpnsgyyndyceidahtaadehoeadaeaoadamtaaddyotadlncs" +
            "ghykadykaeykaocyjksktnbkaxaxattaaddyoyadlslraewkadwklawkaycybawkpapefhvolarn"
    }
}
