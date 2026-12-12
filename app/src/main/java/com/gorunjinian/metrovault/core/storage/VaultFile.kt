package com.gorunjinian.metrovault.core.storage

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The vault file: one fixed-size header and three fixed-size slots, the same size whatever is set up.
 *
 * ```
 * magic "PFV1" (4) | version (1) | PBKDF2 iterations (4) | salt (32) | failures (1)   = 42 bytes
 * slot 0 | slot 1 | slot 2                                                each SLOT_SIZE bytes
 * slot    = IV (12) | AES-256-GCM ciphertext of a PAYLOAD_SIZE-byte payload | tag (16)
 * payload = role (1) | body length (2) | JSON body | zero padding
 * ```
 *
 * A slot is a vault sealed under its password's slot key, or random bytes; nothing tells the two
 * apart. There is no verifier, no index and no role outside the ciphertext. [failures] counts wrong
 * app passwords since the last main unlock.
 */
internal class VaultFile(
    val iterations: Int,
    val salt: ByteArray,
    val failures: Int,
    private val slots: List<ByteArray>,
) {
    init {
        require(salt.size == SALT_SIZE && slots.size == SLOTS && slots.all { it.size == SLOT_SIZE })
        require(failures in 0..255 && iterations > 0)
    }

    fun slot(index: Int): ByteArray = slots[index]

    fun withSlot(index: Int, sealed: ByteArray): VaultFile =
        VaultFile(iterations, salt, failures, slots.mapIndexed { i, s -> if (i == index) sealed else s })

    fun withFailures(count: Int): VaultFile = VaultFile(iterations, salt, count.coerceIn(0, 255), slots)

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

    companion object {
        private val MAGIC = "PFV1".toByteArray(Charsets.US_ASCII)
        private const val VERSION: Byte = 1
        const val SALT_SIZE = 32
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

        /** The file in [bytes], or null when they are not one this app writes. */
        fun parse(bytes: ByteArray): VaultFile? {
            if (bytes.size != FILE_SIZE) return null
            val buf = ByteBuffer.wrap(bytes)
            val magic = ByteArray(4).also { buf.get(it) }
            if (!magic.contentEquals(MAGIC) || buf.get() != VERSION) return null
            val iterations = buf.getInt()
            if (iterations <= 0) return null
            val salt = ByteArray(SALT_SIZE).also { buf.get(it) }
            val failures = buf.get().toInt() and 0xFF
            val slots = List(SLOTS) { ByteArray(SLOT_SIZE).also { buf.get(it) } }
            return VaultFile(iterations, salt, failures, slots)
        }
    }
}

/**
 * Where the vault file lives. Every write replaces the whole file at once: the bytes go to a
 * temporary file, which is synced to disk and then renamed over the old one, so a crash leaves either
 * the old file or the new one, never a mix. Callers serialise access.
 */
class VaultStore(private val file: File) {
    private val pending = File(file.path + ".new")

    fun exists(): Boolean = file.isFile

    /** The file's bytes, or null when there is none. A temporary file left by a cut-short write goes. */
    fun read(): ByteArray? {
        if (pending.exists()) pending.delete()
        return if (file.isFile) file.readBytes() else null
    }

    fun write(bytes: ByteArray) {
        file.parentFile?.mkdirs()
        FileOutputStream(pending).use { out ->
            out.write(bytes)
            out.flush()
            out.fd.sync()
        }
        Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    fun delete() {
        pending.delete()
        file.delete()
    }
}
