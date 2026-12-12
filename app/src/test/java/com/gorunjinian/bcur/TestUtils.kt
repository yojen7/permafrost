package com.gorunjinian.bcur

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
        val rng = Xoshiro256StarStar(seed)
        val message = ByteArray(len)
        rng.nextData(message)
        return message
    }

    fun makeMessageUR(len: Int, seed: String): UR {
        val message = makeMessage(len, seed)
        val cbor = Cbor.wrapInByteString(message)
        return UR("bytes", cbor)
    }
}
