// bcur-kotlin 1.1.0's test, from src/commonTest/kotlin/com/gorunjinian/bcur/fountain/FountainEncoderTest.kt at commit
// 126cbd192034c55907a1f84f9ef911ae6673bd8e (MIT License; see NOTICE). Changed for Permafrost:
// JUnit 4's assertions in place of kotlin.test's, which the app's tests do not have.

package com.gorunjinian.bcur.fountain

import com.gorunjinian.bcur.TestUtils
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class FountainEncoderTest {
    @Test
    fun testEncoderCBOR() {
        val message = TestUtils.makeMessage(256, "Wolf")
        val encoder = FountainEncoder(message, 30, 10, 0)
        val partsHex = (0 until 20).map { TestUtils.bytesToHex(encoder.nextPart().toCborBytes()) }
        val expected = listOf(
            "8501091901001a0167aa07581d916ec65cf77cadf55cd7f9cda1a1030026ddd42e905b77adc36e4f2d3c",
            "8502091901001a0167aa07581dcba44f7f04f2de44f42d84c374a0e149136f25b01852545961d55f7f7a",
            "8503091901001a0167aa07581d8cde6d0e2ec43f3b2dcb644a2209e8c9e34af5c4747984a5e873c9cf5f",
            "8504091901001a0167aa07581d965e25ee29039fdf8ca74f1c769fc07eb7ebaec46e0695aea6cbd60b3e",
            "8505091901001a0167aa07581dc4bbff1b9ffe8a9e7240129377b9d3711ed38d412fbb4442256f1e6f59",
            "8506091901001a0167aa07581d5e0fc57fed451fb0a0101fb76b1fb1e1b88cfdfdaa946294a47de8fff1",
            "8507091901001a0167aa07581d73f021c0e6f65b05c0a494e50791270a0050a73ae69b6725505a2ec8a5",
            "8508091901001a0167aa07581d791457c9876dd34aadd192a53aa0dc66b556c0c215c7ceb8248b717c22",
            "8509091901001a0167aa07581d951e65305b56a3706e3e86eb01c803bbf915d80edcd64d4d0000000000",
            "850a091901001a0167aa07581d330f0f33a05eead4f331df229871bee733b50de71afd2e5a79f196de09",
            "850b091901001a0167aa07581d3b205ce5e52d8c24a52cffa34c564fa1af3fdffcd349dc4258ee4ee828",
            "850c091901001a0167aa07581ddd7bf725ea6c16d531b5f03254783803048ca08b87148daacd1cd7a006",
            "850d091901001a0167aa07581d760be7ad1c6187902bbc04f539b9ee5eb8ea6833222edea36031306c01",
            "850e091901001a0167aa07581d5bf4031217d2c3254b088fa7553778b5003632f46e21db129416f65b55",
            "850f091901001a0167aa07581d73f021c0e6f65b05c0a494e50791270a0050a73ae69b6725505a2ec8a5",
            "8510091901001a0167aa07581db8546ebfe2048541348910267331c643133f828afec9337c318f71b7df",
            "8511091901001a0167aa07581d23dedeea74e3a0fb052befabefa13e2f80e4315c9dceed4c8630612e64",
            "8512091901001a0167aa07581dd01a8daee769ce34b6b35d3ca0005302724abddae405bdb419c0a6b208",
            "8513091901001a0167aa07581d3171c5dc365766eff25ae47c6f10e7de48cfb8474e050e5fe997a6dc24",
            "8514091901001a0167aa07581de055c2433562184fa71b4be94f262e200f01c6f74c284b0dc6fae6673f"
        )
        assertEquals(expected, partsHex)
    }

    @Test
    fun testEncoderIsComplete() {
        val message = TestUtils.makeMessage(256, "Wolf")
        val encoder = FountainEncoder(message, 30, 10, 0)
        var count = 0
        while (!encoder.isComplete()) {
            encoder.nextPart()
            count++
        }
        assertEquals(encoder.seqLen, count)
    }

    @Test
    fun testCborRoundTrip() {
        val part = FountainEncoder.Part(12, 8, 100, 0x12345678, byteArrayOf(1, 5, 3, 3, 5))
        val cbor = part.toCborBytes()
        val part2 = FountainEncoder.Part.fromCborBytes(cbor)
        assertTrue(cbor.contentEquals(part2.toCborBytes()))
    }
}
