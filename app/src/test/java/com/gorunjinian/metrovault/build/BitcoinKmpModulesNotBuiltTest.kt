package com.gorunjinian.metrovault.build

import fr.acinq.secp256k1.Secp256k1Exception
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.JUnitCore
import org.junit.runner.Request
import java.io.File

/**
 * bitcoin-kmp's own tests are ported whole (BitcoinKmpTreeTest), and some of them reach a
 * libsecp256k1 module Permafrost does not build: ECDH, public key recovery, Schnorr signatures
 * and MuSig, whose wrapper methods throw [Secp256k1Exception] (fr.acinq.secp256k1's
 * ModulesNotBuiltTest). Those tests are listed in `src/test/bitcoin-kmp-not-built.tsv`, and the
 * build leaves them out of the ordinary run. Here each one is run all the same, and must end the
 * way the list says. So none of them is dropped, none can pass or fail for an unknown reason, and
 * a module that came back, or a test that stopped reaching one, would show here.
 *
 * Which tests reach such a module was found by recording, in a build made for that only, every
 * call of a wrapper method of those modules with the test it came from, seven tests of native
 * functions removed as unreachable, and seven tests with fixed pre-grinding signatures: these 42
 * tests, and no other test of bitcoin-kmp's.
 */
class BitcoinKmpModulesNotBuiltTest {

    private class Listed(val outcome: String, val className: String, val method: String)

    private val listed: List<Listed> by lazy {
        File("src/test/bitcoin-kmp-not-built.tsv").readLines(Charsets.UTF_8)
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { line -> line.split('\t').let { Listed(it[0], it[1], it[2]) } }
    }

    @Test
    fun `the list is 34 tests of bitcoin-kmp, each once`() {
        assertEquals(42, listed.size)
        assertEquals(42, listed.map { it.className to it.method }.toSet().size)
        assertTrue(listed.all { it.className.startsWith("fr.acinq.bitcoin.") })
        assertEquals(
            mapOf(
                "not-built:ECDH" to 1, "not-built:recovery" to 1, "not-built:Schnorr signature" to 10,
                "not-built:MuSig" to 10, "swallowed-fails" to 5, "swallowed-passes" to 1,
                "unavailable:pubKeyNegate" to 1, "unavailable:privKeyNegate" to 6, "low-r-fails" to 7,
            ),
            listed.groupingBy { it.outcome }.eachCount(),
        )
    }

    @Test
    fun `each listed test ends the way the list says`() {
        val wrong = ArrayList<String>()
        for (test in listed) {
            val result = JUnitCore().run(Request.method(Class.forName(test.className), test.method))
            val name = "${test.className}.${test.method}"
            if (result.runCount != 1 || result.ignoreCount != 0) {
                wrong += "$name: ran ${result.runCount} tests, not 1"
                continue
            }
            val thrown = result.failures.singleOrNull()?.exception
            if (result.failureCount > 1 || (thrown == null) != (test.outcome == "swallowed-passes")) {
                wrong += "$name: ${result.failureCount} failures, expected ${test.outcome}"
                continue
            }
            when {
                test.outcome == "swallowed-passes" -> Unit
                test.outcome == "swallowed-fails" || test.outcome == "low-r-fails" ->
                    if (thrown !is AssertionError) wrong += "$name: expected a failed assertion, got $thrown"
                test.outcome.startsWith("not-built:") -> {
                    val expected = "libsecp256k1's ${test.outcome.removePrefix("not-built:")} module is not built into Permafrost"
                    val causes = generateSequence(thrown) { it.cause }.toList()
                    if (causes.none { it is Secp256k1Exception && it.message == expected }) {
                        wrong += "$name: expected Secp256k1Exception \"$expected\", got $thrown"
                    }
                }
                test.outcome.startsWith("unavailable:") -> {
                    val expected = "Secp256k1.${test.outcome.removePrefix("unavailable:")} is not available in Permafrost"
                    val causes = generateSequence(thrown) { it.cause }.toList()
                    if (causes.none { it is Secp256k1Exception && it.message == expected }) {
                        wrong += "$name: expected Secp256k1Exception \"$expected\", got $thrown"
                    }
                }
                else -> wrong += "$name: unknown outcome ${test.outcome}"
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }
}
