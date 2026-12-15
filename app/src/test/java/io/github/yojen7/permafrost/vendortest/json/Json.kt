package io.github.yojen7.permafrost.vendortest.json

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

// The part of kotlinx.serialization.json that bitcoin-kmp's tests use to read their vectors, with
// its names and behavior, on org.json: Permafrost's tests have no kotlinx.serialization library.
// A ported test file imports these in place of kotlinx.serialization.json's, and nothing else in
// it changes.
//
// What differs from kotlinx.serialization, none of which the vectors meet:
//  - a number's `content` is the parsed number written back, not the literal's own characters
//    (`int`, `long` and `double` read it the same);
//  - org.json reads some text that is not strict JSON, and refuses an object that repeats a key;
//  - an object's keys are in no particular order.

sealed class JsonElement

class JsonObject(private val content: Map<String, JsonElement>) : JsonElement(), Map<String, JsonElement> by content {
    override fun equals(other: Any?): Boolean = content == other
    override fun hashCode(): Int = content.hashCode()
    override fun toString(): String =
        content.entries.joinToString(",", "{", "}") { (key, value) -> JSONObject.quote(key) + ":" + value }
}

class JsonArray(private val content: List<JsonElement>) : JsonElement(), List<JsonElement> by content {
    override fun equals(other: Any?): Boolean = content == other
    override fun hashCode(): Int = content.hashCode()
    override fun toString(): String = content.joinToString(",", "[", "]")
}

sealed class JsonPrimitive : JsonElement() {
    abstract val isString: Boolean
    abstract val content: String
    override fun toString(): String = content
}

private class JsonLiteral(override val isString: Boolean, override val content: String) : JsonPrimitive() {
    override fun equals(other: Any?): Boolean = other is JsonLiteral && isString == other.isString && content == other.content
    override fun hashCode(): Int = 31 * isString.hashCode() + content.hashCode()
    override fun toString(): String = if (isString) JSONObject.quote(content) else content
}

object JsonNull : JsonPrimitive() {
    override val isString: Boolean get() = false
    override val content: String get() = "null"
}

private fun JsonElement.wrong(expected: String): Nothing =
    throw IllegalArgumentException("Element ${this.javaClass.simpleName} is not a $expected")

val JsonElement.jsonObject: JsonObject get() = this as? JsonObject ?: wrong("JsonObject")
val JsonElement.jsonArray: JsonArray get() = this as? JsonArray ?: wrong("JsonArray")
val JsonElement.jsonPrimitive: JsonPrimitive get() = this as? JsonPrimitive ?: wrong("JsonPrimitive")

val JsonPrimitive.int: Int get() = content.toInt()
val JsonPrimitive.long: Long get() = content.toLong()
val JsonPrimitive.double: Double get() = content.toDouble()
val JsonPrimitive.contentOrNull: String? get() = if (this is JsonNull) null else content
val JsonPrimitive.boolean: Boolean
    get() = when {
        isString -> throw IllegalStateException("$this does not represent a Boolean")
        content == "true" -> true
        content == "false" -> false
        else -> throw IllegalStateException("$this does not represent a Boolean")
    }

/** Settings are taken and not used: the tests only ever set `ignoreUnknownKeys`, which matters to classes, not elements. */
class JsonBuilder {
    var ignoreUnknownKeys: Boolean = false
}

class Json internal constructor() {
    fun parseToJsonElement(string: String): JsonElement {
        val tokener = JSONTokener(string)
        val value = tokener.nextValue()
        require(tokener.nextClean() == 0.toChar()) { "Text after the JSON value" }
        return wrap(value)
    }

    private fun wrap(value: Any?): JsonElement = when (value) {
        null, JSONObject.NULL -> JsonNull
        is JSONObject -> JsonObject(value.keys().asSequence().toList().associateWith { wrap(value.get(it)) })
        is JSONArray -> JsonArray((0 until value.length()).map { wrap(value.get(it)) })
        is String -> JsonLiteral(true, value)
        is Boolean, is Number -> JsonLiteral(false, value.toString())
        else -> throw IllegalArgumentException("Unexpected JSON value of ${value.javaClass.name}")
    }
}

fun Json(builderAction: JsonBuilder.() -> Unit): Json {
    JsonBuilder().builderAction()
    return Json()
}
