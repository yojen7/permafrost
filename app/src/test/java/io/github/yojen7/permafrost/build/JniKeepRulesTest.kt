package io.github.yojen7.permafrost.build

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * F-130 / R-015 and F-047. One JNI keep rule, for Secp256k1CFunctions, and R8 strict full
 * mode left on. The keep retains every native method, and assembleRelease checks the release
 * dex for each one. The app-wide native keep was the same rule a second time.
 */
class JniKeepRulesTest {

    @Test
    fun oneNativeKeepAndStrictFullMode() {
        val rules = File("proguard-rules.pro").readText(Charsets.UTF_8)
        assertTrue(
            rules,
            rules.contains(
                "-keep class io.github.yojen7.permafrost.secp256k1.Secp256k1CFunctions {\n" +
                    "    native <methods>;\n" +
                    "}",
            ),
        )
        assertFalse(rules, rules.contains("keepclasseswithmembernames"))
        assertFalse(rules, rules.contains("-keepclasseswithmembernames class *"))
        assertFalse(rules, rules.contains("class * {"))

        val properties = File("../gradle.properties").readText(Charsets.UTF_8)
        assertFalse(properties, properties.contains("strictFullModeForKeepRules"))
        assertTrue(properties, properties.contains("android.dependency.useConstraints=false"))

        val gradle = File("build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(gradle, gradle.contains("tasks.register<VerifyReleaseJniMethods>(\"verifyReleaseJniMethods\")"))
        assertTrue(gradle, gradle.contains("dependsOn(\"packageRelease\")"))
        assertTrue(gradle, gradle.contains("dependsOn(verifyReleaseJniMethods)"))
        val task = File("../buildSrc/src/main/java/io/github/yojen7/permafrost/build/VerifyReleaseJniMethods.java")
            .readText(Charsets.UTF_8)
        assertTrue(task, task.contains("JNI methods missing from the release dex"))
        assertTrue(task, task.contains("classes") && task.contains(".dex"))
    }
}
