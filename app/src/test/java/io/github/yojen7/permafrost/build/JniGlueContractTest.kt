package io.github.yojen7.permafrost.build

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * F-070, F-071 and the R-058 string. The illegal-argument callback must not return into
 * libsecp256k1, and a failed NewByteArray must not call FindClass. A C mutant is not run:
 * the known-answer test on a device is the check that the built library still signs.
 */
class JniGlueContractTest {

    @Test
    fun illegalCallbackAbortsAndAFailedArrayReturnsNull() {
        val c = File("src/secp256k1/jni/io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions.c")
            .readText(Charsets.UTF_8)
        val callback = between(
            c,
            "static void JNI_IllegalArgumentCallback(const char* message, void* data)",
            "static void JNI_ThrowByName",
        )
        assertTrue(callback, callback.lines().any { it.trim() == "abort();" })
        assertFalse(callback, callback.contains("return"))

        val copy = between(
            c,
            "static inline jbyteArray copy_bytes_to_java",
            "Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions",
        )
        assertTrue(copy, copy.contains("if (dest == NULL)"))
        assertTrue(copy, copy.contains("return NULL;"))
        assertFalse(copy, copy.contains("CHECKRESULT("))
        assertFalse(copy, copy.contains("FindClass("))
        assertTrue(c, c.contains("secp256k1_context_set_illegal_callback(ctx, JNI_IllegalArgumentCallback, NULL);"))
    }

    @Test
    fun derToCompactNamesTheCompactSerialiser() {
        val c = File("src/secp256k1/jni/io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions.c")
            .readText(Charsets.UTF_8)
        val compactToDer = between(c, "secp256k1_1compact_1to_1der", "secp256k1_1der_1to_1compact")
        val derToCompact = c.substring(c.indexOf("secp256k1_1der_1to_1compact"))
        assertTrue(compactToDer, compactToDer.contains("secp256k1_ecdsa_signature_serialize_der failed"))
        assertTrue(derToCompact, derToCompact.contains("secp256k1_ecdsa_signature_serialize_compact(ctx, compact, &signature);"))
        assertTrue(derToCompact, derToCompact.contains("secp256k1_ecdsa_signature_serialize_compact failed"))
        assertFalse(derToCompact, derToCompact.contains("serialize_der failed"))
    }

    @Test
    fun theBuildNoLongerClaimsTheAcinqBinary() {
        val cmake = File("src/secp256k1/CMakeLists.txt").readText(Charsets.UTF_8)
        val gradle = File("build.gradle.kts").readText(Charsets.UTF_8)
        val java = File("src/secp256k1/java/io/github/yojen7/permafrost/secp256k1/Secp256k1CFunctions.java")
            .readText(Charsets.UTF_8)
        assertTrue(cmake, cmake.contains("is not the file in"))
        assertFalse(cmake, cmake.contains("but for the linker's build id"))
        assertTrue(gradle, gradle.contains("the file is not that Maven Central library"))
        assertFalse(gradle, gradle.contains("the same\n        // file as theirs"))
        assertTrue(java, java.contains("public static final int SECP256K1_FLAGS_TYPE_MASK"))
    }

    private fun between(text: String, start: String, end: String): String {
        val from = text.indexOf(start)
        assertTrue("missing $start", from >= 0)
        val to = text.indexOf(end, from + start.length)
        assertTrue("missing $end after $start", to > from)
        return text.substring(from, to)
    }
}
