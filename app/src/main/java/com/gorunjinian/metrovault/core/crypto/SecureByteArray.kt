package com.gorunjinian.metrovault.core.crypto

import java.io.Closeable
import java.util.Arrays

/**
 * Secure wrapper for byte arrays containing sensitive data.
 *
 * Zeros its memory when closed, or when garbage collected (through a [java.lang.ref.Cleaner])
 * if it never was.
 *
 * ## Security Contract
 *
 * **DO:**
 * - Use [copyFrom] to write data into this array
 * - Use [asString] when you need string conversion (understand the implications)
 * - Always call [close] for deterministic cleanup
 *
 * **DON'T:**
 * - Rely on GC for cleanup - it's unpredictable and may leave data in memory longer
 */
class SecureByteArray(size: Int) : Closeable {

    companion object {
        private val cleaner: java.lang.ref.Cleaner = java.lang.ref.Cleaner.create()
    }

    // Guards data/closed: close() can race reads from other threads (e.g. an
    // emergency wipe clearing the seed cache while a signing flow reads a seed).
    // Without the lock a reader could observe a partially-zeroed buffer.
    private val stateLock = Any()
    private var data: ByteArray? = ByteArray(size)
    private var closed = false

    // Zeros the array on GC if close() was never called
    private val cleanable: java.lang.ref.Cleaner.Cleanable = data.let { dataRef ->
        cleaner.register(this) { dataRef?.let { Arrays.fill(it, 0.toByte()) } }
    }

    /**
     * Copies data FROM a source array INTO this SecureByteArray.
     *
     * @param source The source byte array to copy from
     * @param sourceOffset Starting position in source array (default 0)
     * @param destOffset Starting position in this array (default 0)
     * @param length Number of bytes to copy (default: source.size)
     * @throws IllegalStateException if this array is closed
     * @throws IndexOutOfBoundsException if offsets/length are invalid
     */
    fun copyFrom(source: ByteArray, sourceOffset: Int = 0, destOffset: Int = 0, length: Int = source.size) {
        synchronized(stateLock) {
            checkNotClosed()
            val dest = data ?: throw IllegalStateException("Data has been cleared")
            System.arraycopy(source, sourceOffset, dest, destOffset, length)
        }
    }

    /**
     * Converts the contents to a String.
     *
     * **SECURITY WARNING:** Strings are immutable in the JVM and cannot be wiped.
     * The returned string will remain in memory until garbage collected.
     * Only use this when you genuinely need a String (e.g., for display or API calls).
     *
     * @param charset Character encoding (default UTF-8)
     * @return String representation of the data
     */
    fun asString(charset: java.nio.charset.Charset = Charsets.UTF_8): String {
        synchronized(stateLock) {
            checkNotClosed()
            val source = data ?: throw IllegalStateException("Data has been cleared")
            return String(source, charset)
        }
    }

    /**
     * Zeros the memory and marks as closed
     */
    override fun close() {
        synchronized(stateLock) {
            if (!closed) {
                data?.let { Arrays.fill(it, 0.toByte()) }
                data = null
                closed = true
                cleanable.clean()
            }
        }
    }

    private fun checkNotClosed() {
        if (closed) {
            throw IllegalStateException("SecureByteArray has been closed")
        }
    }
}
