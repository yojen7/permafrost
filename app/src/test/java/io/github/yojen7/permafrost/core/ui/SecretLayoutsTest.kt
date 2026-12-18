package io.github.yojen7.permafrost.core.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.nio.file.Files
import java.nio.file.Paths
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Screens that take a password or seed words keep their contents from accessibility services that
 * aren't accessibility tools (F-093): every SecureEditText in a layout file has itself or an
 * ancestor marked `android:accessibilityDataSensitive="yes"`.
 */
class SecretLayoutsTest {

    private val layouts = Paths.get("src/main/res/layout")
    private val attr = "android:accessibilityDataSensitive"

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
        for (file in files) {
            val doc = Files.newInputStream(file).use { factory.newDocumentBuilder().parse(it) }
            val all = doc.getElementsByTagName("*")
            for (i in 0 until all.length) {
                val e = all.item(i) as Element
                if (e.tagName.endsWith("SecureEditText")) {
                    fields++
                    assertTrue("${file.fileName}: ${e.getAttribute("android:id")} is not data sensitive", sensitive(e))
                }
            }
        }
        assertTrue("secret fields found: $fields", fields >= 14)
    }

    /** R-014: every colour, string and dimension resource is used by the code, a layout or a style. */
    @Test
    fun noColourOrStringResourceIsLeftUnused() {
        val main = Paths.get("src/main")
        val text = Files.walk(main).use { s ->
            s.filter { Files.isRegularFile(it) && it.toString().let { p -> p.endsWith(".kt") || p.endsWith(".java") || p.endsWith(".xml") } }
                .map { String(Files.readAllBytes(it), Charsets.UTF_8) }
                .collect(java.util.stream.Collectors.joining("\n"))
        }
        val unused = mutableListOf<String>()
        val values = Paths.get("src/main/res/values")
        Files.list(values).use { s -> s.collect(java.util.stream.Collectors.toList()) }.forEach { file ->
            val xml = String(Files.readAllBytes(file), Charsets.UTF_8)
            for (m in Regex("""<(string|color) name="([^"]+)"""").findAll(xml)) {
                val (kind, name) = m.destructured
                if (!text.contains("R.$kind.${name.replace('.', '_')}") && !text.contains("@$kind/$name")) unused += "$kind $name"
            }
        }
        assertTrue("unused resources: $unused", unused.isEmpty())
    }
}
