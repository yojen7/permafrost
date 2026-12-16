package io.github.yojen7.permafrost.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * F-094. A trusted key that names only a group also trusts every later version
 * signed by that key. Each entry has to name one group, artifact, and version.
 */
class TrustedKeyScopeTest {

    @Test
    fun everyTrustedKeyNamesOneListedVersion() {
        val xml = File("../gradle/verification-metadata.xml").readText(Charsets.UTF_8)
        assertTrue(xml.contains("<components>"))
        assertFalse("a trusted key still uses a group regex", xml.contains("regex="))
        val tags = Regex("""<(?:trusted-key|trusting)\b[^>]*>""")
            .findAll(xml)
            .map { it.value }
            .toList()
        assertTrue("no trusted-key entries", tags.isNotEmpty())
        val missing = tags.filter { tag ->
            listOf("group", "name", "version").any { attribute ->
                !Regex("""\b$attribute="[^"]+"""").containsMatchIn(tag)
            }
        }
        assertEquals(missing.joinToString("\n"), emptyList<String>(), missing)
    }
}
