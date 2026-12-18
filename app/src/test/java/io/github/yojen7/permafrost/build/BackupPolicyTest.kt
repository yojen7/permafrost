package io.github.yojen7.permafrost.build

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.w3c.dom.Element

class BackupPolicyTest {
    private fun xml(path: String): Element {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        return factory.newDocumentBuilder().parse(File("src/main/$path")).documentElement
    }

    @Test fun backupDisabledAndTransfersExcludePrivateData() {
        val android = "http://schemas.android.com/apk/res/android"
        val app = xml("AndroidManifest.xml").getElementsByTagName("application").item(0) as Element
        assertEquals("false", app.getAttributeNS(android, "allowBackup"))
        assertEquals("@xml/data_extraction_rules", app.getAttributeNS(android, "dataExtractionRules"))
        assertFalse(app.hasAttributeNS(android, "fullBackupContent"))
        val rules = xml("res/xml/data_extraction_rules.xml")
        for (mode in listOf("cloud-backup", "device-transfer")) {
            val policy = rules.getElementsByTagName(mode)
            assertEquals(1, policy.length)
            val exclusions = (policy.item(0) as Element).getElementsByTagName("exclude")
            val domains = (0 until exclusions.length).map { index ->
                val rule = exclusions.item(index) as Element
                assertEquals(".", rule.getAttribute("path"))
                rule.getAttribute("domain")
            }
            assertEquals(setOf("file", "database", "sharedpref"), domains.toSet())
        }
    }
}
