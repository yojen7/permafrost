package io.github.yojen7.permafrost.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.nio.file.Files
import java.nio.file.Paths
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Screens that take a password or seed words keep their contents from accessibility services that
 * aren't accessibility tools: every SecureEditText in a layout file, and every view in [secretViews],
 * has itself or an ancestor marked `android:accessibilityDataSensitive="yes"`.
 */
class SecretLayoutsTest {

    private val layouts = Paths.get("src/main/res/layout")
    private val attr = "android:accessibilityDataSensitive"

    /** Views that show what a seed is made of: the backup check's word count, checksum message and result. */
    private val secretViews = setOf("@+id/backup_check_word_count", "@+id/backup_check_invalid", "@+id/backup_check_result")

    private fun sensitive(e: Element): Boolean {
        var node: org.w3c.dom.Node? = e
        while (node is Element) {
            if (node.getAttribute(attr) == "yes") return true
            node = node.parentNode
        }
        return false
    }

    @Test
    fun everySecretFieldInALayoutIsDataSensitive() {
        val files = Files.list(layouts).use { s -> s.filter { it.toString().endsWith(".xml") }.collect(java.util.stream.Collectors.toList()) }
        assertTrue("layouts found: ${files.size}", files.size >= 10)
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
        var fields = 0
        val views = HashSet<String>()
        for (file in files) {
            val doc = Files.newInputStream(file).use { factory.newDocumentBuilder().parse(it) }
            val all = doc.getElementsByTagName("*")
            for (i in 0 until all.length) {
                val e = all.item(i) as Element
                val id = e.getAttribute("android:id")
                if (id in secretViews) {
                    assertEquals(id, "screen_backup_check.xml", file.fileName.toString())
                    assertEquals(id, "yes", e.getAttribute(attr))
                    views += id
                } else if (e.tagName.endsWith("SecureEditText")) {
                    fields++
                    assertTrue("${file.fileName}: $id is not data sensitive", sensitive(e))
                }
            }
        }
        assertTrue("secret fields found: $fields", fields >= 14)
        assertEquals(secretViews, views)
    }
}
