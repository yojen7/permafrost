package io.github.yojen7.permafrost.equivalence

import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.assertMatchesGolden
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.hex
import io.github.yojen7.permafrost.equivalence.EquivalenceCorpusSupport.unhex
import io.github.yojen7.permafrost.secp256k1.Secp256k1CFunctions
import io.github.yojen7.permafrost.secp256k1.Secp256k1Context
import io.github.yojen7.permafrost.secp256k1.Secp256k1Exception
import io.github.yojen7.permafrost.secp256k1.loadSecp256k1JniForTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier

/**
 * The build equivalence corpus: native JNI declaration inventory and header parity,
 * live JNI smoke and exception constructor check, release DeviceKeyFactory source-set isolation,
 * and ProGuard/R8 JNI keep rules + key release build settings.
 */
class EquivalenceCorpusBuildTest {

    companion object {
        init {
            loadSecp256k1JniForTest()
        }
    }

    private fun jvmDescriptor(clazz: Class<*>): String = when {
        clazz == Void.TYPE -> "V"
        clazz == Boolean::class.javaPrimitiveType -> "Z"
        clazz == Byte::class.javaPrimitiveType -> "B"
        clazz == Char::class.javaPrimitiveType -> "C"
        clazz == Short::class.javaPrimitiveType -> "S"
        clazz == Int::class.javaPrimitiveType -> "I"
        clazz == Long::class.javaPrimitiveType -> "J"
        clazz == Float::class.javaPrimitiveType -> "F"
        clazz == Double::class.javaPrimitiveType -> "D"
        clazz.isArray -> "[" + jvmDescriptor(checkNotNull(clazz.componentType))
        else -> "L${clazz.name.replace('.', '/')};"
    }

    internal fun computeRows(): List<String> {
        val rows = ArrayList<String>()

        // 1. Native declaration inventory (exact names + JVM method descriptors)
        val nativeMethods = Secp256k1CFunctions::class.java.declaredMethods
            .filter { Modifier.isNative(it.modifiers) }
            .sortedBy { it.name }
        for (m in nativeMethods) {
            val sig = "(" + m.parameterTypes.joinToString("") { jvmDescriptor(it) } + ")" + jvmDescriptor(m.returnType)
            rows += listOf("NATIVE_METHOD", m.name, sig).joinToString("\t")
        }

        // Verify JNI C header declares every native method
        val header = File("../signer/src/secp256k1/jni/io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions.h")
        assertTrue("missing JNI header: ${header.absolutePath}", header.isFile)
        val headerText = header.readText(Charsets.UTF_8)
        val headerSymbols = Regex("""Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_(\w+)""")
            .findAll(headerText)
            .map { it.groupValues[1].replace("_1", "_") }
            .toSortedSet()
        assertEquals("JNI header methods must match Java native declarations", nativeMethods.map { it.name }.toSortedSet(), headerSymbols)
        rows += listOf("NATIVE_COUNT", nativeMethods.size.toString(), headerSymbols.size.toString()).joinToString("\t")

        // 2. Live JNI invocation + Secp256k1Exception(String) constructor reachability
        val ctor = Secp256k1Exception::class.java.getConstructor(String::class.java)
        assertTrue("Secp256k1Exception(String) must be public", Modifier.isPublic(ctor.modifiers))
        val ctx = Secp256k1Context.getContext()
        assertTrue("secp256k1 context must initialize", ctx != 0L)
        val key = unhex("67e56582298859ddae725f972992a07c6c4fb9f62a8fff58ce3ca926a1063530")
        val msg = unhex("cf80cd8aed482d5d1527d7dc72fceff84e6326592848447d2dc0b0e87dfc9a90")
        val sig = Secp256k1CFunctions.secp256k1_ecdsa_sign(ctx, msg, key, null)
        val pub = Secp256k1CFunctions.secp256k1_ec_pubkey_create(ctx, key)
        assertEquals(1, Secp256k1CFunctions.secp256k1_ecdsa_verify(ctx, sig, msg, pub))
        // Trigger a JNI-thrown Secp256k1Exception to prove FindClass/ThrowNew works
        assertThrows(Secp256k1Exception::class.java) {
            Secp256k1CFunctions.secp256k1_ec_pubkey_parse(ctx, ByteArray(1))
        }
        rows += listOf("JNI_SMOKE", hex(sig), hex(pub)).joinToString("\t")

        // 3. Release factory selection boundary (src/release vs src/debug + testRelease)
        val releaseFactory = File("src/release/java/io/github/yojen7/permafrost/core/storage/DeviceKeyFactory.kt")
        assertTrue("missing release DeviceKeyFactory", releaseFactory.isFile)
        val releaseFactorySrc = releaseFactory.readText(Charsets.UTF_8)
        assertTrue(releaseFactorySrc.contains("StrongBoxDeviceKey(context)"))
        assertTrue(releaseFactorySrc.contains("fun banner(context: Context): String? = null"))
        assertFalse("release factory must never mention EmulatorDeviceKey", releaseFactorySrc.contains("EmulatorDeviceKey"))

        val mainOrReleaseEmulator = listOf(File("src/main"), File("src/release"))
            .flatMap { it.walkTopDown().filter { f -> f.isFile && f.name.contains("EmulatorDeviceKey") }.toList() }
        assertEquals("EmulatorDeviceKey must only exist in debug source set", emptyList<File>(), mainOrReleaseEmulator)

        val releaseTest = File("src/testRelease/java/io/github/yojen7/permafrost/storage/ReleaseDeviceKeyTest.kt")
        assertTrue("missing ReleaseDeviceKeyTest", releaseTest.isFile)
        val releaseTestSrc = releaseTest.readText(Charsets.UTF_8)
        assertTrue(releaseTestSrc.contains("DeviceKeyFactory.create(context) is StrongBoxDeviceKey"))
        assertTrue(releaseTestSrc.contains("ClassNotFoundException::class.java"))
        rows += listOf("RELEASE_FACTORY", "StrongBoxOnly=true", "bannerNull=true", "emulatorAbsent=true", "releaseTestPresent=true").joinToString("\t")

        // 4. Minified JNI loading: -keep, not -keepclasseswithmembernames, so an unreferenced
        // native method is not shrunk.
        // The rules are the core's, which the app's R8 run applies
        val proguard = File("../signer/consumer-rules.pro")
        assertTrue("missing signer/consumer-rules.pro", proguard.isFile)
        val pgText = proguard.readText(Charsets.UTF_8)
        val keepsException = Regex("""-keep\s+class\s+io\.github\.yojen7\.permafrost\.secp256k1\.Secp256k1Exception\s*\{[^}]*public\s+<init>\(java\.lang\.String\);[^}]*\}""", RegexOption.DOT_MATCHES_ALL)
            .containsMatchIn(pgText)
        val keepsNativeMethods = Regex("""-keep\s+class\s+io\.github\.yojen7\.permafrost\.secp256k1\.Secp256k1CFunctions\s*\{[^}]*native\s+<methods>;[^}]*\}""", RegexOption.DOT_MATCHES_ALL)
            .containsMatchIn(pgText)
        assertTrue("consumer-rules.pro must keep Secp256k1Exception(String)", keepsException)
        assertTrue("consumer-rules.pro must keep native <methods> for Secp256k1CFunctions", keepsNativeMethods)

        val gradle = File("build.gradle.kts").readText(Charsets.UTF_8)
        // The native library's ABIs are the core's to build; the app packages what it gets
        val core = File("../signer/build.gradle.kts").readText(Charsets.UTF_8)
        val minSdk = Regex("""val\s+minSdkValue\s*=\s*(\d+)""").find(gradle)!!.groupValues[1]
        val targetSdk = Regex("""val\s+targetSdkValue\s*=\s*(\d+)""").find(gradle)!!.groupValues[1]
        val minify = gradle.contains("isMinifyEnabled = true")
        val shrink = gradle.contains("isShrinkResources = true")
        val releaseAbi = Regex("""release\s*\{[^}]*abiFilters\s*\+=\s*"([^"]+)"""", RegexOption.DOT_MATCHES_ALL)
            .find(core)!!.groupValues[1]
        rows += listOf(
            "BUILD_RELEASE_CONFIG",
            "minSdk=$minSdk",
            "targetSdk=$targetSdk",
            "minify=$minify",
            "shrink=$shrink",
            "abi=$releaseAbi",
            "pgKeepException=$keepsException",
            "pgKeepNative=$keepsNativeMethods",
        ).joinToString("\t")

        return rows
    }

    @Test
    fun nativeInventoryReleaseFactoryAndMinifiedJniRulesMatchTheCorpus() {
        assertMatchesGolden("build-corpus.tsv", computeRows())
    }
}
