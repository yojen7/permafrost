package io.github.yojen7.permafrost.vendortest.io

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

// The part of kotlinx.io that bitcoin-kmp's tests use to read their vector files, with its names
// and behavior, on java.io: Permafrost's tests have no kotlinx.io library. A ported test file
// imports these in place of kotlinx.io's, and nothing else in it changes.

/** A file opened for reading. */
class RawSource internal constructor(internal val stream: InputStream)

/** A buffered reader of bytes, of UTF-8 text and of lines. */
class Source internal constructor(internal val stream: InputStream)

fun RawSource.buffered(): Source = Source(BufferedInputStream(stream))

/** All the bytes that are left; the file is closed. */
fun Source.readByteArray(): ByteArray = stream.use { it.readBytes() }

/** All the text that is left, as UTF-8; the file is closed. */
fun Source.readString(): String = readByteArray().toString(Charsets.UTF_8)

/**
 * The next line, as UTF-8, without its end ("\n" or "\r\n"), or null at the end of the file,
 * where the file is closed. Text after the last line end is a line too.
 */
fun Source.readLine(): String? {
    val line = ByteArrayOutputStream()
    while (true) {
        val b = stream.read()
        if (b == -1) {
            if (line.size() == 0) {
                stream.close()
                return null
            }
            break
        }
        if (b == '\n'.code) {
            val bytes = line.toByteArray()
            val length = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
            return String(bytes, 0, length, Charsets.UTF_8)
        }
        line.write(b)
    }
    return line.toByteArray().toString(Charsets.UTF_8)
}
