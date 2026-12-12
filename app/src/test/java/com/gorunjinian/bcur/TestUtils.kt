// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/TestUtils.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost,
// with the code it tests: the string seed and nextData of Xoshiro256StarStar, which only tests
// used, move here, and so does the making of mixed fountain parts, which Permafrost's encoder
// doesn't do.

package com.gorunjinian.bcur

import com.gorunjinian.bcur.fountain.FountainEncoder
import com.gorunjinian.bcur.fountain.FountainUtils
import com.gorunjinian.bcur.fountain.Xoshiro256StarStar

object TestUtils {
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

    fun makeMessageUR(len: Int, seed: String): UR {
        val message = makeMessage(len, seed)
        val cbor = Cbor.encodeByteString(message)
        return UR("bytes", cbor)
    }

    /** Fills [data] as hummingbird's RandomXoshiro256StarStar.nextData does: each byte nextInt(0, 256). */
    fun nextData(rng: Xoshiro256StarStar, data: ByteArray) {
        for (i in data.indices) {
            data[i] = (rng.nextInt(0, 256) and 0xFF).toByte()
        }
    }

    /**
     * Part [seqNum] of [encoder]'s message as a fountain encoder that goes on past seqLen makes it
     * (bcur-kotlin 1.1.0's FountainEncoder.nextPart): the XOR of the fragments chooseFragments names.
     * Permafrost's encoder stops at seqLen; its decoder must still read these.
     */
    fun fountainPart(encoder: FountainEncoder, seqNum: Long): FountainEncoder.Part {
        var mixed = ByteArray(encoder.fragmentLen)
        for (index in FountainUtils.chooseFragments(seqNum, encoder.seqLen, encoder.checksum)) {
            mixed = FountainEncoder.xor(encoder.fragments[index], mixed)
        }
        return FountainEncoder.Part(seqNum, encoder.seqLen, encoder.messageLen, encoder.checksum, mixed)
    }

    /** [part] as the text of a multi-part [type] UR, as bcur-kotlin 1.1.0's UREncoder writes it. */
    fun urPart(type: String, part: FountainEncoder.Part): String =
        "ur:$type/${part.seqNum}-${part.seqLen}/" + Bytewords.encode(part.toCborBytes())
}
