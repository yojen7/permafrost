package io.github.yojen7.permafrost.core.storage

/** Prepared at setup under the spare key, sealed only inside the duress slot. */
internal class DuressMaterial(val salt: ByteArray, val key: ByteArray, val tag: ByteArray) : AutoCloseable {
    fun encode(): ByteArray = ByteArray(100).also {
        MAGIC.copyInto(it)
        salt.copyInto(it, 4)
        key.copyInto(it, 36)
        tag.copyInto(it, 68)
    }

    override fun close() {
        key.fill(0)
        tag.fill(0)
    }

    companion object {
        private val MAGIC = byteArrayOf(0x50, 0x46, 0x44, 1)
        fun parse(body: ByteArray): DuressMaterial? {
            if (body.size != 100 || !MAGIC.indices.all { body[it] == MAGIC[it] }) return null
            return DuressMaterial(body.copyOfRange(4, 36), body.copyOfRange(36, 68), body.copyOfRange(68, 100))
        }
    }
}
