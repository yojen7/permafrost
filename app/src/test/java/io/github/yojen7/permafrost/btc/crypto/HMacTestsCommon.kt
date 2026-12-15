/*
 * Copyright 2020 ACINQ SAS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc.crypto

import io.github.yojen7.permafrost.btc.Crypto
import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertContentEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertFailsWith
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

class HMacTestsCommon {
    @Test
    fun `hmac512`() {
        val data = Hex.decode("0x000102030405060708090a0b0c0d0e0f")
        val key = Hex.decode("0x426974636f696e2073656564")
        val mac = Crypto.hmac512(key, data)
        assertEquals(
            "e8f32e723decf4051aefac8e2c93c9c5b214313817cdb01a1494b917c8436b35873dff81c02f525623fd1fe5167eac3a55a049de3d314bb42ee227ffed37d508",
            Hex.encode(mac)
        )
    }

    @Test
    fun `hmac512 matches JCA at and beyond the block boundary`() {
        val random = Random(20261215)
        for (keySize in listOf(127, 128, 129)) {
            for (dataSize in listOf(127, 128, 129)) {
                val key = random.nextBytes(keySize)
                val data = random.nextBytes(dataSize)
                val keyCopy = key.copyOf()
                val dataCopy = data.copyOf()
                val expected = Mac.getInstance("HmacSHA512").apply {
                    init(SecretKeySpec(key, "HmacSHA512"))
                }.doFinal(data)
                assertContentEquals(expected, Crypto.hmac512(key, data))
                assertContentEquals(keyCopy, key)
                assertContentEquals(dataCopy, data)
            }
        }
    }

    @Test
    fun `hmac wipes its working buffers and resets the digest`() {
        val md = MessageDigest.getInstance("SHA-512")
        val buffers = HmacBuffers(md.digestLength, 128)
        val out = hmac(md, ByteArray(129) { 7 }, ByteArray(31) { 9 }, 128, buffers)
        assertContentEquals(ByteArray(128), buffers.key)
        assertContentEquals(ByteArray(128), buffers.pad)
        assertContentEquals(ByteArray(64), buffers.inner)
        assertContentEquals(Crypto.hmac512(ByteArray(129) { 7 }, ByteArray(31) { 9 }), out)
        assertContentEquals(MessageDigest.getInstance("SHA-512").digest(byteArrayOf(1, 2, 3)), md.digest(byteArrayOf(1, 2, 3)))
    }

    private class FailingDigest : MessageDigest("failing") {
        override fun engineUpdate(input: Byte) = Unit
        override fun engineUpdate(input: ByteArray, offset: Int, len: Int) = Unit
        override fun engineDigest(): ByteArray = throw IllegalStateException("injected")
        override fun engineDigest(out: ByteArray, offset: Int, len: Int): Int {
            out.fill(1)
            throw IllegalStateException("injected")
        }
        override fun engineReset() = Unit
    }

    @Test
    fun `hmac wipes every buffer including a failed output`() {
        val md = FailingDigest()
        val buffers = HmacBuffers(64, 128)
        assertFailsWith<IllegalStateException> {
            hmac(md, ByteArray(32) { 7 }, ByteArray(32) { 9 }, 128, buffers)
        }
        assertContentEquals(ByteArray(128), buffers.key)
        assertContentEquals(ByteArray(128), buffers.pad)
        assertContentEquals(ByteArray(64), buffers.inner)
        assertContentEquals(ByteArray(64), buffers.out)
    }
}
