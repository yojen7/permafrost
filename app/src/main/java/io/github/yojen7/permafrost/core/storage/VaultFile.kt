package io.github.yojen7.permafrost.core.storage

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/**
 * The vault file: one fixed-size header and three fixed-size slots, the same size whatever is set up.
 *
 * ```
 * magic "PFV1" (4) | version (1) | PBKDF2 iterations (4) | salt (32) | failures (1)   = 42 bytes
 * version is 3.
 * slot 0 | slot 1 | slot 2                                                each SLOT_SIZE bytes
 * HMAC-SHA256(header) under the counter key, including failures             32 bytes
 * slot    = IV (12) | AES-256-GCM ciphertext of a PAYLOAD_SIZE-byte payload | tag (16)
 * payload = role (1) | body length (2) | body (VaultCrypto.body) | zero padding
 * ```
 *
 * A slot is a vault sealed under its password's slot key, or random bytes; nothing tells the two
 * apart. There is no verifier, no index and no role outside the ciphertext. [failures] counts wrong
 * app passwords since the last main or duress unlock. The version is in the AAD. Only version 3 is
 * read. A tag detects edits but cannot detect replay of a previously authenticated header with
 * its tag.
 * Readers accept 1 through 2,000,000 PBKDF2 iterations, independently of the creation default.
 */
internal class VaultFile(
    val iterations: Int,
    val salt: ByteArray,
    val failures: Int,
    private val slots: List<ByteArray>,
) {
    init {
        require(salt.size == SALT_SIZE && slots.size == SLOTS && slots.all { it.size == SLOT_SIZE })
        require(failures in 0..255 && iterations in 1..MAX_READ_ITERATIONS)
    }

    fun slot(index: Int): ByteArray = slots[index]

    fun withSlot(index: Int, sealed: ByteArray): VaultFile =
        VaultFile(iterations, salt, failures, slots.mapIndexed { i, s -> if (i == index) sealed else s })

    fun withFailures(count: Int): VaultFile = VaultFile(iterations, salt, count.coerceIn(0, 255), slots)

    /** The same header as [other], the count included: the same vault, not written since. */
    fun sameHeader(other: VaultFile): Boolean =
        iterations == other.iterations && salt.contentEquals(other.salt) && failures == other.failures

    /** What each slot's tag also covers: the header without the counter, and the slot's index. */
    fun aad(index: Int): ByteArray = ByteBuffer.allocate(HEADER_SIZE).apply {
        put(MAGIC)
        put(VERSION)
        putInt(iterations)
        put(salt)
        put(index.toByte())
    }.array()

    fun toBytes(): ByteArray = ByteBuffer.allocate(FILE_SIZE).apply {
        put(MAGIC)
        put(VERSION)
        putInt(iterations)
        put(salt)
        put(failures.toByte())
        slots.forEach { put(it) }
    }.array()

    fun encode(key: DeviceKey): ByteArray {
        val bytes = toBytes()
        val tag = key.counterTag(bytes.copyOf(HEADER_SIZE))
        require(tag.size == TAG_SIZE)
        return bytes + tag
    }

    companion object {
        private val MAGIC = "PFV1".toByteArray(Charsets.US_ASCII)
        private const val VERSION: Byte = 3
        const val SALT_SIZE = 32
        const val MAX_READ_ITERATIONS = 2_000_000
        const val SLOTS = 3
        const val HEADER_SIZE = 4 + 1 + 4 + SALT_SIZE + 1

        /**
         * Room for the vault's one key and metadata. 24 KiB holds the largest metadata the screens
         * allow (100 accounts, each with a 25-character name, every character escaped in JSON) with
         * room to spare; VaultTest pins the bound.
         */
        const val PAYLOAD_SIZE = 24 * 1024
        const val SLOT_SIZE = 12 + PAYLOAD_SIZE + 16
        const val FILE_SIZE = HEADER_SIZE + SLOTS * SLOT_SIZE
        private const val TAG_SIZE = 32
        const val TAGGED_SIZE = FILE_SIZE + TAG_SIZE

        /** Whether [bytes] name version 3, untrusted: the header's tag still covers the byte. */
        fun isVersion3(bytes: ByteArray): Boolean = bytes.size >= HEADER_SIZE && bytes[4] == VERSION

        /** Verify before using any header field, especially the terminal count. */
        fun decode(bytes: ByteArray, key: DeviceKey): VaultFile? {
            if (bytes.size != TAGGED_SIZE) return null
            val tag = key.counterTag(bytes.copyOf(HEADER_SIZE))
            if (tag.size != TAG_SIZE) return null
            if (!MessageDigest.isEqual(tag, bytes.copyOfRange(FILE_SIZE, TAGGED_SIZE))) return null
            return parse(bytes.copyOf(FILE_SIZE))
        }

        /** The file in [bytes], or null when they are not one this app writes. */
        fun parse(bytes: ByteArray): VaultFile? {
            if (bytes.size != FILE_SIZE) return null
            val buf = ByteBuffer.wrap(bytes)
            val magic = ByteArray(4).also { buf.get(it) }
            if (!magic.contentEquals(MAGIC)) return null
            val version = buf.get()
            if (version != VERSION) return null
            val iterations = buf.getInt()
            if (iterations !in 1..MAX_READ_ITERATIONS) return null
            val salt = ByteArray(SALT_SIZE).also { buf.get(it) }
            val failures = buf.get().toInt() and 0xFF
            val slots = List(SLOTS) { ByteArray(SLOT_SIZE).also { buf.get(it) } }
            return VaultFile(iterations, salt, failures, slots)
        }
    }
}

/**
 * Where the vault file lives. Every write replaces the whole file at once: the bytes go to a
 * temporary file, which is synced to disk and then renamed over the old one, and then the directory
 * is synced. A power cut before a successful directory sync can bring the old file back.
 * Callers serialise access.
 *
 * @param syncDirectory makes a change to the directory's entries durable; tests watch it
 */
class VaultStore(
    private val file: File,
    private val syncDirectory: (File) -> Unit = ::fsyncDirectory,
) {
    private val pending = File(file.path + ".new")
    private val directory = file.absoluteFile.parentFile!!
    private val marker = File(directory, WIPE_MARKER)

    internal fun wipePending() = marker.exists()

    internal fun beginWipe() {
        directory.mkdirs()
        FileOutputStream(marker).use { it.fd.sync() }
        syncDirectory(directory)
    }

    internal fun finishWipe() {
        Files.delete(marker.toPath())
        syncDirectory(directory)
    }

    fun exists(): Boolean = file.isFile

    /** Whether the file is known to be absent: a lookup that fails says neither. */
    fun absent(): Boolean = Files.notExists(file.toPath())

    /** Whether the file and a temporary one are both known to be absent. */
    internal fun gone(): Boolean = absent() && Files.notExists(pending.toPath())

    /** The file's bytes, or null when there is none. A temporary file left by a cut-short write goes. */
    fun read(): ByteArray? {
        if (pending.exists()) pending.delete()
        if (!file.isFile) return null
        // An overlong file is malformed. Never allocate its declared length.
        if (file.length() > VaultFile.TAGGED_SIZE) return ByteArray(0)
        return file.readBytes()
    }

    enum class Commit { DURABLE, RENAMED, UNCHANGED }

    /** Throws only before replacement. Both results mean readers now see [bytes]. */
    fun write(bytes: ByteArray): Commit {
        val dir = file.absoluteFile.parentFile!!
        dir.mkdirs()
        FileOutputStream(pending).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        // The rename is a change to the directory, and the sync of the file does not cover it: until
        // the directory is synced too, a power cut can bring the old file back, and the wrong-password
        // count in it
        return try {
            syncDirectory(dir)
            Commit.DURABLE
        } catch (e: Exception) {
            Commit.RENAMED
        }
    }

    fun delete() {
        try {
            Files.deleteIfExists(pending.toPath())
        } finally {
            Files.deleteIfExists(file.toPath())
        }
        if (directory.isDirectory) syncDirectory(directory)
    }

    companion object {
        internal const val WIPE_MARKER = "vault.wipe"

        /** fsync of [dir] itself (a directory opened read-only). */
        fun fsyncDirectory(dir: File) {
            FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) }
        }
    }
}
