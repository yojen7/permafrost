package io.github.yojen7.permafrost.build

import io.github.yojen7.permafrost.build.checks.NativePin
import io.github.yojen7.permafrost.build.checks.ReleasePayload
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class ReleaseBuildGuardsTest {
    @Test
    fun archiveChecksRejectWrongPinsAndUnexpectedOrMissingAbis() {
        val dir = kotlin.io.path.createTempDirectory("pin").toFile()
        try {
            val (elf, _) = elfWithBuildId(ByteArray(20) { 3 })
            val pin = File(dir, "pins")
            val apk = File(dir, "test.apk")
            val arm = listOf("arm64-v8a")
            val both = arm + "x86_64"
            val hash = NativePin.maskedHash(elf)
            fun pack(abis: List<String>) {
                ZipOutputStream(apk.outputStream()).use { zip ->
                    for (abi in abis) {
                        zip.putNextEntry(ZipEntry("lib/$abi/libsecp256k1-jni.so"))
                        zip.write(elf)
                    }
                }
            }
            pin.writeText(both.joinToString("\n") { "$hash $it" })
            pack(both)
            NativePin.verify(apk, pin, both)
            assertThrows(IOException::class.java) { NativePin.verify(apk, pin, arm) }
            pack(arm)
            NativePin.verify(apk, pin, arm)
            pin.writeText("$hash\tarm64-v8a")
            NativePin.verify(apk, pin, arm)
            assertThrows(IOException::class.java) { NativePin.verify(apk, pin, both) }
            pin.writeText("${"0".repeat(64)} arm64-v8a")
            assertThrows(IOException::class.java) { NativePin.verify(apk, pin, arm) }
            pin.writeText("$hash arm64-v8a\n$hash arm64-v8a")
            assertThrows(IOException::class.java) { NativePin.verify(apk, pin, arm) }
        } finally {
            dir.deleteRecursively()
        }
    }


    @Test
    fun maskedHashZeroesTheGnuBuildIdAndLeavesTheOtherBytes() {
        val (elf, desc) = elfWithBuildId(ByteArray(20) { 0x11 })
        val plain = sha256(elf)
        val masked = elf.copyOf()
        for (i in desc) masked[i] = 0
        val expected = sha256(masked)
        assertNotEquals(plain, expected)
        assertEquals(expected, NativePin.maskedHash(elf))
        assertEquals(plain, sha256(elf))
        elf[desc.first - 12] = 21
        assertThrows(IOException::class.java) { NativePin.maskedHash(elf) }
    }

    @Test
    fun anElfWithoutABuildIdUsesItsWholeHash() {
        val elf = ByteArray(64)
        elf[0] = 0x7f
        elf[1] = 'E'.code.toByte()
        elf[2] = 'L'.code.toByte()
        elf[3] = 'F'.code.toByte()
        elf[4] = 2
        elf[5] = 1
        assertEquals(sha256(elf), NativePin.maskedHash(elf))
    }

    @Test
    fun thePinNamesBothPackagedAbis() {
        val pins = File("src/secp256k1/libsecp256k1-jni.sha256").readLines(Charsets.UTF_8)
            .map { it.substringBefore("#").trim() }
            .filter { it.isNotEmpty() }
        assertEquals(listOf("arm64-v8a", "x86_64"), pins.map { it.split(Regex("\\s+"))[1] })
        assertTrue(pins.all { Regex("[0-9a-f]{64}\\s+\\S+").matches(it) })
    }

    @Test
    fun allReleaseProducersRequireVerificationBeforeSigning() {
        val gradle = File("build.gradle.kts").readText()
        val gate = gradle.substringAfter("val verifyRelease = tasks.register(").substringBefore("\n}")
        for (guard in listOf("clearReleaseOutputs", "verifyReleaseProvenance", "verifyReviewedBlobs", "verifyToolchainDigests",
                "verifyReleaseNativeLibrary", "verifyReleaseJniMethods", "ReleaseSigningAction(")) {
            assertTrue(guard, gate.contains(guard))
        }
        val routes = gradle.substringAfter("when (name) {")
        val lines = routes.lines()
        for (name in listOf("packageRelease", "signReleaseBundle", "packageReleaseBundle",
                "bundleRelease", "installRelease", "assembleRelease", "packageReleaseUniversalApk",
                "makeApkFromBundleForRelease", "extractApksFromBundleForRelease")) {
            val branch = lines.indexOfFirst { line ->
                line.contains("->") && line.substringBefore("->").contains("\"$name\"")
            }
            assertTrue("No task branch for $name", branch >= 0)
            val edge = lines.drop(branch).joinToString("\n").substringAfter("->")
                .trimStart().removePrefix("{").trimStart()
            assertTrue(name, edge.startsWith("dependsOn(verifyRelease)"))
        }
        assertTrue(routes.contains("doLast(CheckSignedPayload("))
        assertTrue(gradle.contains("registerNativePin(\"Release\", checkedPayload"))
        assertTrue(gradle.contains("apk.set(checkedPayload)"))
        assertTrue(gradle.contains("stripReleaseDebugSymbols"))
        assertTrue(gradle.contains("minifyReleaseWithR8"))
        assertTrue(!gradle.substringAfter("tasks.withType<Test>").substringBefore("\n}").contains("verifyRelease"))
    }

    @Test
    fun splitArchivesMustContainExactlyTheCheckedPayloadAcrossAllApks() {
        val dir = kotlin.io.path.createTempDirectory("splits").toFile()
        val dex = "classes.dex" to byteArrayOf(1)
        val lib = "lib/arm64-v8a/libsecp256k1-jni.so" to byteArrayOf(2)
        fun zip(vararg files: Pair<String, ByteArray>): ByteArray {
            val buffer = java.io.ByteArrayOutputStream()
            ZipOutputStream(buffer).use { output ->
                for ((name, bytes) in files) {
                    output.putNextEntry(ZipEntry(name))
                    output.write(bytes)
                }
            }
            return buffer.toByteArray()
        }
        try {
            val checked = File(dir, "checked.zip").apply { writeBytes(zip(dex, lib)) }
            val output = File(dir, "bundle.apks")
            val master = "splits/base-master.apk" to zip(dex)
            val arm = "splits/base-arm64_v8a.apk" to zip(lib)
            output.writeBytes(zip(master, arm))
            ReleasePayload.verify(checked, output)
            for (bad in listOf(zip(master), zip(arm), zip(master, arm.first to zip(lib.first to byteArrayOf(3))),
                    zip(master, arm, "extra.apk" to zip(dex)), zip(master, arm, "extra.apk" to zip("other.so" to byteArrayOf(0))))) {
                output.writeBytes(bad)
                assertThrows(IOException::class.java) { ReleasePayload.verify(checked, output) }
                assertFalse(output.exists())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun clearOnlySidecarsBesideEachReleaseApk() {
        for (path in listOf("apk/release/app.apk", "apk_from_bundle/release/app-universal.apk")) {
            assertEquals(listOf(File("$path.idsig"), File(path).resolveSibling("output-metadata.json")),
                ReleasePayload.sidecars(File(path)))
        }
    }

    @Test
    fun signedOutputsMustMatchTheCheckedDexAndNativeLibrary() {
        val dir = kotlin.io.path.createTempDirectory("payload").toFile()
        fun archive(name: String, dex: Int, lib: Int): File {
            val file = File(dir, name)
            val bundle = name.endsWith(".aab")
            ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry(if (bundle) "base/dex/classes.dex" else "classes.dex"))
                zip.write(dex)
                zip.putNextEntry(ZipEntry((if (bundle) "base/" else "") + "lib/arm64-v8a/libsecp256k1-jni.so"))
                zip.write(lib)
            }
            return file
        }
        try {
            val checked = archive("checked.zip", 1, 2)
            for (name in listOf("release.apk", "release.aab")) {
                val output = archive(name, 1, 2)
                ReleasePayload.verify(checked, output)
                assertTrue(output.isFile)
                for ((dex, lib) in listOf(0 to 2, 1 to 0)) {
                    archive(name, dex, lib)
                    assertThrows(IOException::class.java) { ReleasePayload.verify(checked, output) }
                    assertFalse(output.exists())
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }


    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** 64-byte ELF header, a 20-byte GNU note, then the section headers that point at it. */
    private fun elfWithBuildId(desc: ByteArray): Pair<ByteArray, IntRange> {
        require(desc.size == 20)
        val note = ByteArray(36)
        fun note32(at: Int, value: Int) {
            note[at] = value.toByte()
            note[at + 1] = (value ushr 8).toByte()
            note[at + 2] = (value ushr 16).toByte()
            note[at + 3] = (value ushr 24).toByte()
        }
        note32(0, 4)
        note32(4, 20)
        note32(8, 3)
        note[12] = 'G'.code.toByte()
        note[13] = 'N'.code.toByte()
        note[14] = 'U'.code.toByte()
        val str = ByteArray(30)
        ".note.gnu.build-id".toByteArray(Charsets.US_ASCII).copyInto(str, 1)
        ".shstrtab".toByteArray(Charsets.US_ASCII).copyInto(str, 20)
        desc.copyInto(note, 16)
        val shoff = 64 + note.size + str.size
        val elf = ByteArray(shoff + 64 * 3)
        elf[0] = 0x7f
        elf[1] = 'E'.code.toByte()
        elf[2] = 'L'.code.toByte()
        elf[3] = 'F'.code.toByte()
        elf[4] = 2
        elf[5] = 1
        elf[6] = 1
        fun u16(at: Int, value: Int) {
            elf[at] = value.toByte()
            elf[at + 1] = (value ushr 8).toByte()
        }
        fun u32(at: Int, value: Int) {
            elf[at] = value.toByte()
            elf[at + 1] = (value ushr 8).toByte()
            elf[at + 2] = (value ushr 16).toByte()
            elf[at + 3] = (value ushr 24).toByte()
        }
        fun u64(at: Int, value: Long) {
            var rest = value
            for (i in 0 until 8) {
                elf[at + i] = rest.toByte()
                rest = rest ushr 8
            }
        }
        u16(0x34, 64)
        u16(0x3A, 64)
        u16(0x3C, 3)
        u16(0x3E, 2)
        u64(0x28, shoff.toLong())
        note.copyInto(elf, 64)
        str.copyInto(elf, 64 + note.size)
        fun shdr(index: Int, name: Int, type: Int, offset: Int, size: Int) {
            val at = shoff + index * 64
            u32(at, name)
            u32(at + 4, type)
            u64(at + 0x18, offset.toLong())
            u64(at + 0x20, size.toLong())
        }
        shdr(1, 1, 7, 64, note.size)
        shdr(2, 20, 3, 64 + note.size, str.size)
        val descAt = 64 + 16
        return elf to (descAt until descAt + desc.size)
    }
}
