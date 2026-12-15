// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md
package io.github.yojen7.permafrost.btc

import com.gorunjinian.metrovault.vendortest.io.buffered
import com.gorunjinian.metrovault.vendortest.io.files.Path
import com.gorunjinian.metrovault.vendortest.io.files.SystemFileSystem
import com.gorunjinian.metrovault.vendortest.io.readByteArray
import com.gorunjinian.metrovault.vendortest.io.readLine
import com.gorunjinian.metrovault.vendortest.io.readString
import com.gorunjinian.metrovault.vendortest.json.Json
import com.gorunjinian.metrovault.vendortest.json.JsonElement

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
