// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toMnemonics
import io.github.yojen7.permafrost.btc.LegacyMnemonicCode.toSeed
import io.github.yojen7.permafrost.secp256k1.Hex
import io.github.yojen7.permafrost.vendortest.json.jsonArray
import io.github.yojen7.permafrost.vendortest.json.jsonObject
import io.github.yojen7.permafrost.vendortest.json.jsonPrimitive
import kotlin.random.Random
import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertEquals
import io.github.yojen7.permafrost.vendortest.kotlintest.assertFails
import io.github.yojen7.permafrost.vendortest.kotlintest.assertFalse
import java.io.File

class MnemonicCodeTestsCommon {
    @Test
    fun `legacy seed and mnemonic methods are absent from production`() {
        val mnemonic = File("src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/MnemonicCode.kt").readText()
        assertFalse(Regex("""\bfun\s+(?:validate|toMnemonics|toSeed)\b""").containsMatchIn(mnemonic))
        val roots = listOf(File("src/main"), File("src/bitcoin-kmp/commonMain"))
        val hits = roots.flatMap { root ->
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    if (line.substringBefore("//").contains("Pbkdf2")) "${file.path}:${index + 1}" else null
                }
            }
        }
        assertFalse(hits.isNotEmpty(), hits.joinToString("\n"))
    }

    @Test
    fun `to seed`() {
        val mnemonics = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        val passphrase = ""
        val seed = toSeed(mnemonics, passphrase)
        assertEquals(
            "5eb00bbddcf069084889a8ab9155568165f5c453ccb85e70811aaed6f6da5fc19a5ac40b389cd370d086206dec8aa6c43daea6690f20ad3d8d48b2d2ce9e38e4",
            Hex.encode(seed)
        )
    }

    @Test
    fun `reference tests`() {
        val tests = TestHelpers.readResourceAsJson("bip39/vectors.json").jsonObject.getValue("english").jsonArray
        tests.forEach {
            val raw = it.jsonArray[0].jsonPrimitive.content
            val expectedMnemonics = it.jsonArray[1].jsonPrimitive.content.split(" ")
            val expectedSeed = it.jsonArray[2].jsonPrimitive.content
            val expectedXpriv = it.jsonArray[3].jsonPrimitive.content
            val mnemonics = toMnemonics(Hex.decode(raw), MnemonicCode.englishWordlist)
            assertEquals(expectedMnemonics, mnemonics)
            val seed = toSeed(mnemonics, passphrase = "TREZOR")
            assertEquals(expectedSeed, Hex.encode(seed))
            val xpriv = DeterministicWallet.generate(seed)
            assertEquals(expectedXpriv, xpriv.encode(DeterministicWallet.xprv))
        }
        assertEquals(24, tests.size)
    }

    @Test
    fun `validate mnemonics -- valid`() {
        val random = Random

        for (i in 0..99) {
            for (length in listOf(16, 20, 24, 28, 32)) {
                val entropy = ByteArray(length)
                random.nextBytes(entropy)
                val mnemonics = toMnemonics(entropy)
                LegacyMnemonicCode.validate(mnemonics)
            }
        }
    }

    @Test
    fun `validate mnemonics -- invalid`() {
        val invalidMnemonics = listOf(
            "",
            "gravity machine north sort system female filter attitude volume fold club stay feature office ecology stable narrow", // one word missing
            "gravity machine north sort system female filter attitude volume fold club stay feature office ecology stable narrow fog fog", // one extra word
            "gravity machine north sort system female filter attitude volume fold club stay feature office ecology stable narrow fig" // wrong word
        )
        invalidMnemonics.map {
            assertFails {
                LegacyMnemonicCode.validate(it)
            }
        }
    }

    @Test
    fun `reject non ASCII passphrase`() {
        val error = assertFails {
            toSeed("abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about", "café")
        }
        assertEquals("passphrase must only contain ASCII characters", error.message)
    }
}