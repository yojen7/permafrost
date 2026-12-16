package io.github.yojen7.permafrost.build

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * F-130 / R-015. One JNI keep rule, for Secp256k1CFunctions, and R8 strict full mode left on.
 * The app-wide native keep was the same rule a second time. The relaxation existed for a
 * reflection loader that is gone.
 */
class JniKeepRulesTest {

    @Test
    fun oneNativeKeepAndStrictFullMode() {
        val rules = File("proguard-rules.pro").readText(Charsets.UTF_8)
        assertTrue(
            rules,
            rules.contains(
                "-keepclasseswithmembernames class io.github.yojen7.permafrost.secp256k1.Secp256k1CFunctions {\n" +
                    "    native <methods>;\n" +
                    "}",
            ),
        )
        assertFalse(rules, rules.contains("-keepclasseswithmembernames class *"))
        assertFalse(rules, rules.contains("class * {"))

        val properties = File("../gradle.properties").readText(Charsets.UTF_8)
        assertFalse(properties, properties.contains("strictFullModeForKeepRules"))
        assertTrue(properties, properties.contains("android.dependency.useConstraints=false"))
    }
}
