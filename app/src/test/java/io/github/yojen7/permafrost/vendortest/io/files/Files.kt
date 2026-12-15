package io.github.yojen7.permafrost.vendortest.io.files

import io.github.yojen7.permafrost.vendortest.io.RawSource
import java.io.File
import java.io.FileInputStream

// kotlinx.io.files, as far as bitcoin-kmp's tests use it, on java.io (see ../Io.kt).

class Path internal constructor(internal val file: File) {
    val name: String get() = file.name
    override fun toString(): String = file.path
    override fun equals(other: Any?): Boolean = other is Path && file == other.file
    override fun hashCode(): Int = file.hashCode()
}

fun Path(base: String, vararg parts: String): Path = Path(parts.fold(File(base)) { dir, part -> File(dir, part) })

fun Path(base: Path, vararg parts: String): Path = Path(parts.fold(base.file) { dir, part -> File(dir, part) })

object SystemFileSystem {
    fun source(path: Path): RawSource = RawSource(FileInputStream(path.file))

    /** The entries of a directory, in no particular order. */
    fun list(directory: Path): Collection<Path> =
        (directory.file.listFiles() ?: throw java.io.FileNotFoundException("Not a directory: $directory")).map { Path(it) }
}
