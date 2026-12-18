package io.github.yojen7.permafrost.core.ui

import java.nio.file.Files
import java.nio.file.Paths
import javax.xml.parsers.DocumentBuilderFactory

/** The app's English strings, read from res/values/strings*.xml, for tests that run without Android. */
internal object ResStrings {

    private val all: Map<String, String> by lazy {
        val dir = Paths.get("src/main/res/values")
        val factory = DocumentBuilderFactory.newInstance()
        val map = HashMap<String, String>()
        val files = Files.list(dir).use { s ->
            s.filter { it.fileName.toString().startsWith("strings") && it.toString().endsWith(".xml") }
                .collect(java.util.stream.Collectors.toList())
        }
        for (file in files) {
            val doc = Files.newInputStream(file).use { factory.newDocumentBuilder().parse(it) }
            val nodes = doc.getElementsByTagName("string")
            for (i in 0 until nodes.length) {
                val e = nodes.item(i) as org.w3c.dom.Element
                // Android's escapes: \' and \" and \n
                map[e.getAttribute("name")] = e.textContent.replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n")
            }
        }
        map
    }

    operator fun get(name: String): String = all[name] ?: error("no string $name")
}
