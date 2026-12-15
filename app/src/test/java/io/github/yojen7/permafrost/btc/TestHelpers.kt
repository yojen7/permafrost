// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md
package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.vendortest.io.buffered
import io.github.yojen7.permafrost.vendortest.io.files.Path
import io.github.yojen7.permafrost.vendortest.io.files.SystemFileSystem
import io.github.yojen7.permafrost.vendortest.io.readByteArray
import io.github.yojen7.permafrost.vendortest.io.readLine
import io.github.yojen7.permafrost.vendortest.io.readString
import io.github.yojen7.permafrost.vendortest.json.Json
import io.github.yojen7.permafrost.vendortest.json.JsonElement

object TestHelpers {
    val resourcesPath = Path(readEnvironmentVariable("TEST_RESOURCES_PATH") ?: "src/commonTest/resources")

    fun readResourceAsJson(filename: String): JsonElement {
        val raw = SystemFileSystem.source(Path(resourcesPath, filename)).buffered().readString()
        val format = Json { ignoreUnknownKeys = true }
        return format.parseToJsonElement(raw)
    }


    fun readResourceAsByteArray(filename: String): ByteArray {
        return SystemFileSystem.source(Path(resourcesPath, filename)).buffered().readByteArray()
    }

    fun readResourceAsLines(filename: String): List<String> {
        val source = SystemFileSystem.source(Path(resourcesPath, filename)).buffered()
        return buildList {
            while (true) {
                val value = source.readLine() ?: break
                add(value)
            }
        }
    }
}
