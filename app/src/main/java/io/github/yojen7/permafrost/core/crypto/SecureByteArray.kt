package io.github.yojen7.permafrost.core.crypto

import java.io.Closeable

/**
 * Secure wrapper for byte arrays containing sensitive data.
 *
 * Zeros its memory when closed, or when garbage collected (through a [java.lang.ref.Cleaner])
 * if it never was.
 *
 * ## Security Contract
 *
 * **DO:**
 * - Zero your original array and each independent array returned by [copy]
 * - Always call [close] for deterministic cleanup
 *
 * **DON'T:**
 * - Rely on GC for cleanup - it's unpredictable and may leave data in memory longer
 */
class SecureByteArray(source: ByteArray) : Closeable {

    companion object {
        private val cleaner: java.lang.ref.Cleaner = java.lang.ref.Cleaner.create()
    }

    // Guards data: close() can race reads from other threads (e.g. an
    // emergency wipe clearing the seed cache while a signing flow reads a seed).
    // Without the lock a reader could observe a partially-zeroed buffer.
    private val stateLock = Any()
    private var data: ByteArray? = source.copyOf()

    // Capture only the array, so the cleaner does not retain its owner.
    private val cleanable = checkNotNull(data).let { bytes ->
        cleaner.register(this) { bytes.fill(0) }
    }

    /** Tests retain the owned buffer to verify the cleaner actually overwrites it on close. */
    internal constructor(source: ByteArray, observe: (ByteArray) -> Unit) : this(source) {
        observe(checkNotNull(data))
    }

    /** An independent copy, which the caller zeroes. */
    fun copy(): ByteArray = synchronized(stateLock) {
        checkNotNull(data) { "SecureByteArray has been closed" }.copyOf()
    }

    override fun close() = synchronized(stateLock) {
        cleanable.clean()
        data = null
    }
}
