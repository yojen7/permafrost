package io.github.yojen7.permafrost.build

import io.github.yojen7.permafrost.build.checks.ToolchainPins
import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class ToolchainDigestTest {
    private val names = setOf("java", "javac", "java-release", "jvm", "java-modules", "clang", "host-cc",
        "lld", "cmake", "ninja", "apksigner", "apksigner-jar", "zipalign", "android-jar")

    @Test
    fun thePinListsEveryToolWithoutFixingItsLocation() {
        val lines = File("toolchain-digests.sha256").readLines()
            .map { it.substringBefore("#").trim() }.filter { it.isNotEmpty() }
        val rows = lines.map { it.split(Regex("[ \t]+")) }
        assertTrue(rows.all { it.size == 2 && it[0].matches(Regex("[0-9a-f]{64}")) })
        assertEquals(names, rows.map { it[1] }.toSet())
        assertEquals(names.size, rows.size)
    }

    @Test
    fun pinsFollowTheActualFilesAndRejectChangesOrMissingTools() {
        val dir = kotlin.io.path.createTempDirectory("tools").toFile()
        try {
            val relocated = File(dir, "relocated ' tools").apply { mkdirs() }
            val tool = File(relocated, "java").apply { writeText("tool bytes") }
            val pin = File(dir, "pins").apply { writeText("${ToolchainPins.sha256(tool)} java") }
            ToolchainPins.verify(pin, mapOf("java" to tool))
            val copy = File(dir, "another java").apply { writeBytes(tool.readBytes()) }
            ToolchainPins.verify(pin, mapOf("java" to copy))
            copy.appendText("changed")
            assertThrows(IOException::class.java) { ToolchainPins.verify(pin, mapOf("java" to copy)) }
            assertThrows(IOException::class.java) { ToolchainPins.verify(pin, emptyMap()) }
            pin.appendText("\n${pin.readText()}")
            assertThrows(IOException::class.java) { ToolchainPins.verify(pin, mapOf("java" to tool)) }
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun unsupportedRuntimeLayoutNamesTheMissingPinAndExpectedPath() {
        val dir = kotlin.io.path.createTempDirectory("jdk").toFile()
        try {
            val missing = File(dir, "lib/server/libjvm.so")
            val pin = File(dir, "pins").apply { writeText("${"0".repeat(64)} jvm") }
            val failure = assertThrows(IOException::class.java) {
                ToolchainPins.verify(pin, mapOf("jvm" to missing))
            }
            assertTrue(failure.message.orEmpty().contains("Missing jvm at $missing"))
            assertTrue(failure.message.orEmpty().contains("Use the pinned release toolchain"))
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun toolPathsComeFromCmakeCompilerAndCacheRecords() {
        val dir = kotlin.io.path.createTempDirectory("cmake-tools").toFile()
        try {
            val compiler = File(dir, "compiler ' path")
            val metadata = File(dir, "CMakeCCompiler.cmake").apply {
                writeText("set(CMAKE_C_COMPILER \"${compiler.invariantSeparatorsPath}\")\n")
            }
            assertEquals(compiler.canonicalFile, ToolchainPins.compiler(setOf(metadata)))
            val cache = File(dir, "CMakeCache.txt").apply {
                writeText("CMAKE_LINKER:FILEPATH=${compiler.invariantSeparatorsPath}\n")
            }
            assertEquals(compiler.canonicalFile, ToolchainPins.cachedTool(setOf(cache), "CMAKE_LINKER"))
            assertThrows(IOException::class.java) { ToolchainPins.cachedTool(setOf(cache), "CMAKE_COMMAND") }
            val second = File(dir, "other").apply { writeText("set(CMAKE_C_COMPILER \"other\")\n") }
            val error = assertThrows(IOException::class.java) { ToolchainPins.compiler(setOf(metadata, second)) }
            assertTrue(error.message.orEmpty().contains("Delete app/.cxx"))
            val otherCache = File(dir, "other-cache").apply { writeText("CMAKE_LINKER:FILEPATH=other") }
            val conflict = assertThrows(IOException::class.java) {
                ToolchainPins.cachedTool(setOf(cache, otherCache), "CMAKE_LINKER")
            }
            assertTrue(conflict.message.orEmpty().contains("Delete app/.cxx"))
            assertThrows(IOException::class.java) { ToolchainPins.compiler(emptySet()) }
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun onlyReleaseVerificationDependsOnToolchainPins() {
        val gradle = File("build.gradle.kts").readText()
        val debug = gradle.substringAfterLast("\"assembleDebug\" ->").substringBefore("\n        }")
        assertFalse(debug.contains("verifyToolchainDigests"))
        assertTrue(gradle.substringAfter("val verifyRelease =").contains("dependsOn(verifyToolchainDigests)"))
        assertTrue(gradle.contains("System.getProperty(\"java.home\")"))
        assertTrue(gradle.contains("androidComponents.sdkComponents.sdkDirectory"))
        assertTrue(gradle.contains("android.buildToolsVersion"))
        assertTrue(gradle.contains("sdkComponents.bootClasspath"))
    }

    @Test
    fun rejectJdkDownloadOverrides() {
        ToolchainPins.requireOfflineJdk("false", null)
        ToolchainPins.requireOfflineJdk("false", "false")
        for (value in listOf(null, "true", "", "false # comment")) {
            assertThrows(IllegalArgumentException::class.java) { ToolchainPins.requireOfflineJdk(value, null) }
        }
        assertThrows(IllegalArgumentException::class.java) { ToolchainPins.requireOfflineJdk("false", "true") }
    }

    @Test
    fun theBuildCannotDownloadAJdkOrAskFoojayForOne() {
        val properties = File("../gradle.properties").readText()
        val settings = File("../settings.gradle.kts").readText()
        val daemon = File("../gradle/gradle-daemon-jvm.properties").readText()
        assertTrue(properties.contains("org.gradle.java.installations.auto-download=false"))
        assertFalse(settings.contains("foojay"))
        assertFalse(daemon.lineSequence().any { it.trimStart().startsWith("toolchainUrl") })
        assertFalse(daemon.contains("foojay"))
        assertTrue(daemon.contains("toolchainVersion=21"))
    }
}
