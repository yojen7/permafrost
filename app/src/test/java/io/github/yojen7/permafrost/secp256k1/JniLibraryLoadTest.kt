package io.github.yojen7.permafrost.secp256k1

import java.io.File
import org.junit.Test

/**
 * F-100. A direct native test loads libsecp256k1-jni itself. The load is not a side effect of
 * whichever class happened to initialize [Secp256k1] earlier in the same process.
 */
class JniLibraryLoadTest {

    companion object {
        init {
            loadSecp256k1JniForTest()
        }
    }

    @Test
    fun theTestLoadsTheLibraryBeforeANativeCall() {
        loadSecp256k1JniForTest()
        val ctx = Secp256k1CFunctions.secp256k1_context_create(
            Secp256k1CFunctions.SECP256K1_CONTEXT_SIGN or Secp256k1CFunctions.SECP256K1_CONTEXT_VERIFY,
        )
        assertTrue(ctx != 0L, "secp256k1_context_create after the test loaded the library")
        Secp256k1CFunctions.secp256k1_context_destroy(ctx)

        val loader = File("src/test/java/io/github/yojen7/permafrost/secp256k1/JniLibraryLoad.kt")
            .readText(Charsets.UTF_8)
        assertTrue(
            loader.contains("System.loadLibrary(\"secp256k1-jni\")"),
            "the shared test loader must call System.loadLibrary",
        )
        val callers = listOf(
            "src/test/java/io/github/yojen7/permafrost/secp256k1/ContextRandomizeTest.kt",
            "src/test/java/io/github/yojen7/permafrost/secp256k1/NativeReachabilityTest.kt",
            "src/test/java/io/github/yojen7/permafrost/secp256k1/LowRGrindingTest.kt",
            "src/test/java/io/github/yojen7/permafrost/secp256k1/Secp256k1Test.kt",
            "src/test/java/io/github/yojen7/permafrost/secp256k1/JniLibraryLoadTest.kt",
            "src/test/java/io/github/yojen7/permafrost/equivalence/EquivalenceCorpusBuildTest.kt",
            "src/test/java/io/github/yojen7/permafrost/equivalence/EquivalenceCorpusSigningTest.kt",
        )
        val missing = callers.filter { path ->
            !File(path).readText(Charsets.UTF_8).contains("loadSecp256k1JniForTest()")
        }
        assertEquals(emptyList<String>(), missing, missing.joinToString())
    }
}
