package io.github.yojen7.permafrost.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class ReleaseBuildGuardsTest {

    @Test
    fun maskedHashZeroesTheGnuBuildIdAndLeavesTheOtherBytes() {
        val (elf, desc) = elfWithBuildId(ByteArray(20) { 0x11 })
        val plain = sha256(elf)
        val masked = elf.copyOf()
        for (i in desc) masked[i] = 0
        val expected = sha256(masked)
        assertNotEquals(plain, expected)
        val output = pythonId(elf)
        assertTrue(output, Regex("build-id=1{40}@").containsMatchIn(output))
        assertEquals(output, expected, Regex("masked=([0-9a-f]{64})").find(output)!!.groupValues[1])
        assertEquals(output, plain, Regex("sha256=([0-9a-f]{64})").find(output)!!.groupValues[1])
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
        val output = pythonId(elf)
        assertTrue(output, output.contains("build-id=none"))
        val hash = sha256(elf)
        assertEquals(output, hash, Regex("masked=([0-9a-f]{64})").find(output)!!.groupValues[1])
        assertEquals(output, hash, Regex("sha256=([0-9a-f]{64})").find(output)!!.groupValues[1])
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
    fun assembleReleaseChecksThePackagedLibraryTheReviewedBlobsAndTheKeystore() {
        val gradle = File("build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(gradle.contains("""name == "packageRelease" || name == "assembleRelease""""))
        assertTrue(gradle.contains("doFirst(ReleaseSigningAction("))
        assertTrue(gradle.contains("releaseStoreFile?.absolutePath ?: \"\""))
        assertTrue(gradle.contains("releaseStorePassword ?: \"\""))
        assertTrue(gradle.contains("releaseKeyAlias ?: \"\""))
        assertTrue(gradle.contains("releaseKeyPassword ?: \"\""))
        val signing = File("../buildSrc/src/main/java/io/github/yojen7/permafrost/build/ReleaseSigningAction.java")
            .readText(Charsets.UTF_8)
        assertTrue(signing.contains("""if (storePath.isEmpty() || !new File(storePath).isFile()) missing.add("storeFile")"""))
        assertTrue(signing.contains("""if (storePassword.isEmpty()) missing.add("storePassword")"""))
        assertTrue(signing.contains("""if (keyAlias.isEmpty()) missing.add("keyAlias")"""))
        assertTrue(signing.contains("""if (keyPassword.isEmpty()) missing.add("keyPassword")"""))
        assertTrue(gradle.contains("dependsOn(\"package" + "\$" + "cap\")"))
        assertTrue(gradle.contains("""registerPackagedNativePin("release", listOf("arm64-v8a"))"""))
        assertTrue(gradle.contains("""registerPackagedNativePin("debug", listOf("arm64-v8a", "x86_64"))"""))
        assertTrue(gradle.contains("verify${'$'}{cap}NativeLibrary"))
        assertTrue(gradle.contains("verifyReviewedBlobs"))
        assertTrue(gradle.contains("gnu-build-id.py"))
        assertTrue(gradle.contains(""""check""""))
        assertTrue(gradle.contains("""dependsOn(verifyReviewedBlobs)"""))
        assertTrue(gradle.contains("""dependsOn(verify)"""))
    }

    private fun pythonId(elf: ByteArray): String {
        val script = File("gnu-build-id.py")
        assertTrue(script.isFile)
        val elfFile = File.createTempFile("pf-elf", ".so")
        try {
            elfFile.writeBytes(elf)
            val process = ProcessBuilder(
                "python3",
                "-I",
                script.absolutePath,
                "id",
                elfFile.absolutePath,
            ).redirectErrorStream(true).start()
            val finished = process.waitFor(30, TimeUnit.SECONDS)
            val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
            assertTrue(output, finished && process.exitValue() == 0)
            return output
        } finally {
            elfFile.delete()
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
