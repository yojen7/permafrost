// Modified for Permafrost: pruned to what the app uses; see ABSORBED.md
package io.github.yojen7.permafrost.btc

import io.github.yojen7.permafrost.vendortest.json.Json
import io.github.yojen7.permafrost.vendortest.json.JsonElement
import java.io.File

object TestHelpers {
    // Set by the Test tasks (app/build.gradle.kts)
    private val resources = File(System.getenv("TEST_RESOURCES_PATH")!!)

    fun readResourceAsJson(filename: String): JsonElement = Json().parseToJsonElement(File(resources, filename).readText())

    fun readResourceAsByteArray(filename: String): ByteArray = File(resources, filename).readBytes()
}
