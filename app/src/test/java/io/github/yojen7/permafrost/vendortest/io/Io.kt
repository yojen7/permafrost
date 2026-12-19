package io.github.yojen7.permafrost.vendortest.io

import java.io.BufferedInputStream
import java.io.InputStream

// The part of kotlinx.io that bitcoin-kmp's tests use to read their vector files, with its names
// and behavior, on java.io: Permafrost's tests have no kotlinx.io library. A ported test file
// imports these in place of kotlinx.io's, and nothing else in it changes.

/** A file opened for reading. */
class RawSource internal constructor(internal val stream: InputStream)

/** A buffered reader of bytes and of UTF-8 text. */
class Source internal constructor(internal val stream: InputStream)

fun RawSource.buffered(): Source = Source(BufferedInputStream(stream))

/** All the bytes that are left; the file is closed. */
fun Source.readByteArray(): ByteArray = stream.use { it.readBytes() }

/** All the text that is left, as UTF-8; the file is closed. */
fun Source.readString(): String = readByteArray().toString(Charsets.UTF_8)
