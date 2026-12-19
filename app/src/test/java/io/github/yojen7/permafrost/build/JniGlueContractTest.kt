package io.github.yojen7.permafrost.build

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The JNI glue: the illegal-argument callback must not return into libsecp256k1, and a failed
 * NewByteArray must not call FindClass. A C mutant is not run: the known-answer test on a device
 * is the check that the built library still signs.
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

        val copy = between(c, "static inline jbyteArray copy_bytes_to_java", "JNIEXPORT")
        assertTrue(copy, copy.contains("if (dest == NULL)"))
        assertTrue(copy, copy.contains("return NULL;"))
        assertFalse(copy, copy.contains("CHECKRESULT("))
        assertFalse(copy, copy.contains("FindClass("))
        assertTrue(c, c.contains("secp256k1_context_set_illegal_callback(ctx, JNI_IllegalArgumentCallback, NULL);"))
    }

    private fun between(text: String, start: String, end: String): String {
        val from = text.indexOf(start)
        assertTrue("missing $start", from >= 0)
        val to = text.indexOf(end, from + start.length)
        assertTrue("missing $end after $start", to > from)
        return text.substring(from, to)
    }
}
