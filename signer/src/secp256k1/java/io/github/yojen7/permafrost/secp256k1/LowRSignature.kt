package io.github.yojen7.permafrost.secp256k1

/** Core's first null nonce-data attempt, then little-endian counters starting at one. */
internal inline fun lowRSignature(ndata: ByteArray?, sign: (ByteArray?) -> ByteArray): ByteArray {
    var signature = sign(ndata)
    if (ndata != null || signature[0] >= 0) return signature
    val counterData = ByteArray(32)
    try {
        var counter = 1
        while (signature[0] < 0) {
            signature.fill(0)
            for (i in 0..3) counterData[i] = (counter ushr (8 * i)).toByte()
            signature = sign(counterData)
            counter++
        }
        return signature
    } finally {
        counterData.fill(0)
    }
}
