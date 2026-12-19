// Copyright 2020 ACINQ SAS
// SPDX-License-Identifier: Apache-2.0
// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md

package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.vendortest.kotlintest.Test
import io.github.yojen7.permafrost.vendortest.kotlintest.assertFalse
import java.io.File

class MnemonicCodeTestsCommon {
    @Test
    fun `legacy seed and mnemonic methods are absent from production`() {
        val mnemonic = File("src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/MnemonicCode.kt").readText()
        assertFalse(Regex("""\bfun\s+(?:validate|toMnemonics|toSeed)\b""").containsMatchIn(mnemonic))
        val roots = listOf(File("src/main"), File("src/bitcoin-kmp/commonMain"), File("../app/src/main"))
        val hits = roots.flatMap { root ->
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
                file.readLines().mapIndexedNotNull { index, line ->
                    if (line.substringBefore("//").contains("Pbkdf2")) "${file.path}:${index + 1}" else null
                }
            }
        }
        assertFalse(hits.isNotEmpty(), hits.joinToString("\n"))
    }
}
