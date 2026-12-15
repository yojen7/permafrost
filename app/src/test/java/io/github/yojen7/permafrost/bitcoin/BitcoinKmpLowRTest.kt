package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.Base58
import io.github.yojen7.permafrost.btc.ByteVector64
import io.github.yojen7.permafrost.btc.Crypto
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.secp256k1.Secp256k1
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BitcoinKmpLowRTest {
    @Test
    fun `the changed fixed signature tests are listed`() {
        val listed = File("src/test/bitcoin-kmp-not-built.tsv").readLines(Charsets.UTF_8)
            .filter { it.startsWith("low-r-fails\t") }
            .map { it.removePrefix("low-r-fails\t") }
        assertEquals(6, listed.size)
        assertTrue(
            listed.containsAll(
                listOf(
                    "io.github.yojen7.permafrost.btc.CryptoTestsCommon\tsign and verify signatures",
                    "io.github.yojen7.permafrost.btc.CryptoTestsCommon\tgenerate deterministic signatures",
                ),
            ),
        )
    }

    @Test
    fun `sign and verify signatures with low R`() {
        val privateKey = PrivateKey.fromBase58(
            "cRp4uUnreGMZN8vB7nQFX6XWMHU5Lc73HMAhmcDEwHfbgRS66Cqp",
            Base58.Prefix.SecretKeyTestnet,
        ).first
        val data = Crypto.sha256("this is a test".encodeToByteArray())
        val encoded = Crypto.sign(data, privateKey)
        assertEquals(ByteVector64("36b83f0e6128545c0eb365c9c302e7dc1acda90c8459adec35312220a1eece8e13a5cabe69d2fd780c354987a435a1a46b9b7050665e4faa58e8e0ea863cee05"), encoded)
        assertTrue(Crypto.verifySignature(data, encoded, privateKey.publicKey()))
    }

    @Test
    fun `generate deterministic low R signatures`() {
        val dataset = listOf(
            Triple(
                "0000000000000000000000000000000000000000000000000000000000000001",
                "Satoshi Nakamoto",
                "304402203311d51d1326e30774b2fb1fbfd5e199ebccb43be1db2ce41051eb2d75e4b68f022044d2ea67486df31a242363de1f835d583620fea148ee422c8c80b904b53f5ac3",
            ),
            Triple(
                "0000000000000000000000000000000000000000000000000000000000000001",
                "Everything should be made as simple as possible, but not simpler.",
                "3044022033a69cd2065432a30f3d1ce4eb0d59b8ab58c74f27c41a7fdb5696ad4e6108c902206f807982866f785d3f6418d24163ddae117b7db4d5fdf0071de069fa54342262",
            ),
            Triple(
                "0000000000000000000000000000000000000000000000000000000000000001",
                "All those moments will be lost in time, like tears in rain. Time to die...",
                "304402202e9eea935380ad0b1d37f6960b306a247459ba46b42c86c09984b71211b5a600022066f530491b89105a942c8883f6e595f2c347cbd2a1a8ba7dfc2edd1fb437dbb6",
            ),
            Triple(
                "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364140",
                "Satoshi Nakamoto",
                "304402203ff13e76253fc99e1485b3d9ffaf2cc02400bb42bdebbd89233bcf5db5ec3d32022008daff56621febad24d5c974dbcd578ea21423d0089cb5220c6aa3f87d21aecd",
            ),
            Triple(
                "f8b8af8ce3c7cca5e300d33939540c10d45ce001b8f252bfbc57ba0342904181",
                "Alan Turing",
                "304402207063ae83e7f62bbb171798131b4a0564b956930092b33b07b395615d9ec7e15c022058dfcc1e00a35e1572f366ffe34ba0fc47db1e7189759b9fb233c5b05ab388ea",
            ),
            Triple(
                "e91671c46231f833a6406ccbea0e3e392c76c167bac1cb013f6f1013980455c2",
                "There is a computer disease that anybody who works with computers knows about. It's a very serious disease and it interferes completely with the work. The trouble with computers is that you 'play' with them!",
                "304402207a0c4b087abbb409516d876462a89dbe62f5ddc45aeb89aabc5f7d6e5813f6e0022058fcd4799030715e385a93278ab0c373dfd8791102cc25b1cfa1b5fa85c08fe1",
            ),
        )
        dataset.forEach { (key, message, expected) ->
            val compact = Crypto.sign(Crypto.sha256(message.encodeToByteArray()), PrivateKey.fromHex(key))
            assertEquals(expected, Hex.encode(Secp256k1.compact2der(compact.toByteArray())))
        }
    }
}
