package io.github.yojen7.permafrost.util

import android.app.Application
import io.github.yojen7.permafrost.BuildConfig
import io.github.yojen7.permafrost.core.util.BuildVerification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The About screen's build facts ([BuildVerification]). The certificate and the APK are read from
 * the installed package, which a JVM test has none of; the emulator run checks those against
 * `apksigner` and `sha256sum`.
 */
class BuildVerificationTest {

    private val facts = BuildVerification(Application()).buildFacts().associate { it.label to it.value }

    @Test
    fun sha256IsLowercaseHexAsSha256sumPrintsIt() {
        // FIPS 180-2's "abc", and the empty input
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            BuildVerification.sha256Hex("abc".byteInputStream())
        )
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            BuildVerification.sha256Hex(ByteArray(0).inputStream())
        )
        // Past one read buffer
        val large = ByteArray(200_000) { (it % 251).toByte() }
        assertEquals(
            java.security.MessageDigest.getInstance("SHA-256").digest(large).joinToString("") { "%02x".format(it) },
            BuildVerification.sha256Hex(large.inputStream())
        )
    }

    @Test
    fun theSourceFactsAreWhatTheBuildScriptPassedOrUnknown() {
        // The test build gets no properties from the build script
        val commit = facts.getValue("Source commit")
        assertTrue(commit, commit == "unknown" || Regex("[0-9a-f]{40}").matches(commit))
        val date = facts.getValue("Commit date")
        assertTrue(date, date == "unknown" || Regex("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z").matches(date))
        assertTrue(facts.getValue("Source tree") in setOf("unknown", "clean", "dirty"))
    }

    @Test
    fun itNamesTheVersionTheBuildTypeAndTheBitcoinCode() {
        assertEquals("1.0.0-rc3 (version code 3)", facts.getValue("Version"))
        // The unit tests run against the debug build and, in the release check, the release build
        assertEquals(if (BuildConfig.DEBUG) "debug" else "release", facts.getValue("Build type"))
        assertEquals("from bitcoin-kmp 0.34.1", facts.getValue("Bitcoin code"))
        assertEquals("from secp256k1-kmp 0.26.0", facts.getValue("secp256k1 wrapper"))
        // The commit the native build reads, as its CMakeLists.txt names it
        val commit = facts.getValue("libsecp256k1")
        assertTrue(commit, Regex("[0-9a-f]{40}").matches(commit))
        assertTrue(java.io.File("../signer/src/secp256k1/CMakeLists.txt").readText().contains("# $commit that this build reads"))
    }
}
