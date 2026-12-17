package io.github.yojen7.permafrost.build

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** F-094 source contract for the dependency trust policy, including its component inventory. */
class TrustedKeyScopeTest {
    private fun scopes(xml: String): List<String> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        val doc = factory.newDocumentBuilder().parse(xml.byteInputStream())
        fun elements(tag: String): List<Element> {
            val nodes = doc.getElementsByTagName(tag)
            return (0 until nodes.length).map { nodes.item(it) as Element }
        }
        fun triple(element: Element) = listOf("group", "name", "version").map(element::getAttribute)
        val inventory = elements("components").single()
        val components = elements("component").filter { it.parentNode === inventory }.map(::triple).toSet()
        val keys = elements("trusted-key") + elements("trusting")
        assertTrue("no listed components", components.isNotEmpty())
        assertTrue("no trusted-key entries", keys.isNotEmpty())
        return keys.mapNotNull { key ->
            val name = triple(key)
            when {
                key.hasAttribute("regex") -> "regex trust $name"
                name.any(String::isEmpty) -> "unscoped trust $name"
                name !in components -> "unlisted trust $name"
                else -> null
            }
        }
    }

    @Test fun everyTrustedKeyNamesOneListedVersion() {
        assertEquals(emptyList<String>(), scopes(File("../gradle/verification-metadata.xml").readText()))
    }

    @Test fun removedJdkResolverHasNoRemainingTrustOrArtifacts() {
        val metadata = File("../gradle/verification-metadata.xml").readText()
        assertTrue("stale resolver in verification metadata", !metadata.contains("foojay-resolver"))
    }

    @Test fun rejectsAnUnlistedVersionEvenWhenEveryAttributeIsPresent() {
        val xml = """<verification-metadata><configuration><trusted-keys>
            <trusted-key id="made-up" group="example" name="artifact" version="2"/>
            </trusted-keys></configuration><components>
            <component group="example" name="artifact" version="1"/>
            </components></verification-metadata>"""
        assertEquals(listOf("unlisted trust [example, artifact, 2]"), scopes(xml))
        assertTrue(scopes(xml.replace("version=\"2\"", "version=\"1\"")).isEmpty())
    }
}
