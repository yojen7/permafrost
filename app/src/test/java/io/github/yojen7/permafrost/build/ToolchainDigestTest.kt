package io.github.yojen7.permafrost.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class ToolchainDigestTest {

    private val required = listOf(
        "/usr/lib/jvm/java-21-openjdk-amd64/bin/java",
        "/usr/lib/jvm/java-21-openjdk-amd64/release",
        "/opt/android-sdk/ndk/30.0.16248370/toolchains/llvm/prebuilt/linux-x86_64/bin/clang",
        "/opt/android-sdk/cmake/3.31.5/bin/cmake",
        "/opt/android-sdk/cmake/3.31.5/bin/ninja",
        "/usr/bin/cc",
    )

    @Test
    fun pinnedToolchainBinariesMatchTheirDigests() {
        val lines = File("toolchain-digests.sha256").readLines(Charsets.UTF_8)
            .map { it.substringBefore("#").trim() }
            .filter { it.isNotEmpty() }
        val pinned = lines.associate { line ->
            val parts = line.split(Regex("\\s+"), limit = 2)
            assertEquals(line, 2, parts.size)
            assertTrue(parts[0], Regex("[0-9a-f]{64}").matches(parts[0]))
            parts[1] to parts[0]
        }
        assertEquals(required.toSet(), pinned.keys)
        val mismatches = ArrayList<String>()
        for ((path, expected) in pinned) {
            val file = File(path)
            assertTrue("missing $path", file.isFile)
            val actual = sha256(file)
            if (actual != expected) mismatches.add("$path is $actual")
        }
        assertEquals(mismatches.joinToString("\n"), emptyList<String>(), mismatches)
    }

    @Test
    fun theBuildCannotDownloadAJdkOrAskFoojayForOne() {
        val properties = File("../gradle.properties").readText(Charsets.UTF_8)
        val settings = File("../settings.gradle.kts").readText(Charsets.UTF_8)
        val daemon = File("../gradle/gradle-daemon-jvm.properties").readText(Charsets.UTF_8)
        val gradle = File("build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(properties.contains("org.gradle.java.installations.auto-download=false"))
        assertFalse(settings.contains("foojay"))
        assertFalse(daemon.lineSequence().any { it.trimStart().startsWith("toolchainUrl") })
        assertFalse(daemon.lineSequence().any { it.contains("foojay") })
        assertTrue(daemon.contains("toolchainVersion=21"))
        assertTrue(gradle.contains("org.gradle.java.installations.auto-download must be false"))
        assertTrue(gradle.contains("verifyToolchainDigests"))
        assertTrue(gradle.contains("dependsOn(verifyToolchainDigests)"))
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
