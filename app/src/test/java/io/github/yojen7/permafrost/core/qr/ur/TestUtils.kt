// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/TestUtils.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost,
// with the code it tests: the string seed and nextData of Xoshiro256StarStar, which only tests
// used, move here, and so does the making of mixed fountain parts, which Permafrost's encoder
// doesn't do; moved into core/qr/ur with the code.

package io.github.yojen7.permafrost.core.qr.ur

import java.util.zip.CRC32

internal object TestUtils {
    // Pure-Kotlin implementations: commonTest is compiled for every target
    // (including Apple klibs cross-compiled on non-Mac hosts), so JVM-only
    // helpers like String.format and java.lang.Character are unavailable here.
    fun bytesToHex(bytes: ByteArray): String {
        return bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
    }

    fun hexToBytes(hex: String): ByteArray {
        val len = hex.length
        val data = ByteArray(len / 2)
        for (i in 0 until len step 2) {
            data[i / 2] = ((hex[i].digitToInt(16) shl 4) + hex[i + 1].digitToInt(16)).toByte()
        }
        return data
    }

    fun makeMessage(len: Int, seed: String): ByteArray {
        val rng = Xoshiro256StarStar(seed.encodeToByteArray())
        val message = ByteArray(len)
        nextData(rng, message)
        return message
    }

    /** The CBOR of a `bytes` UR of [makeMessage]'s bytes. */
    fun makeMessageCbor(len: Int, seed: String): ByteArray = Cbor.byteString(makeMessage(len, seed))

    /** Fills [data] as hummingbird's RandomXoshiro256StarStar.nextData does: each byte nextInt(0, 256). */
    fun nextData(rng: Xoshiro256StarStar, data: ByteArray) {
        for (i in data.indices) {
            data[i] = (rng.nextInt(256) and 0xFF).toByte()
        }
    }

    /**
     * A fountain encoder that goes on past seqLen, as bcur-kotlin 1.1.0's FountainEncoder did: part n
     * is the XOR of the fragments FragmentChooser names. Permafrost's encoder stops at seqLen; its
     * decoder must still read the rest.
     */
    class MixingEncoder(val message: ByteArray, maxFragmentLen: Int, minFragmentLen: Int) {
        val fragmentLen = Fountain.fragmentLength(message.size, minFragmentLen, maxFragmentLen)
        val fragments = Fountain.fragments(message, fragmentLen)
        val seqLen = fragments.size
        val checksum = CRC32().apply { update(message) }.value
        private val chooser = FragmentChooser(seqLen)

        fun part(seqNum: Long): FountainPart {
            val mixed = ByteArray(fragmentLen)
            for (index in chooser.choose(seqNum, checksum)) {
                for (i in mixed.indices) mixed[i] = (mixed[i].toInt() xor fragments[index][i].toInt()).toByte()
            }
            return FountainPart(seqNum, seqLen, message.size, checksum, mixed)
        }

        /** Part [seqNum] as the text of a multi-part [type] UR. */
        fun urPart(type: String, seqNum: Long): String =
            "ur:$type/$seqNum-$seqLen/" + Bytewords.encode(part(seqNum).toCbor())
    }
}
