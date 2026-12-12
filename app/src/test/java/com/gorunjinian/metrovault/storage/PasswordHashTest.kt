package com.gorunjinian.metrovault.storage

import com.gorunjinian.metrovault.core.storage.PasswordHash
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordHashTest {

    private val salt = ByteArray(32) { it.toByte() }
    private val hash = ByteArray(32) { (255 - it).toByte() }

    @Test
    fun `v2 record roundtrips through storage string`() {
        val record = PasswordHash(hash, salt, 600_000)
        val parsed = PasswordHash.fromStorageString(record.toStorageString())
        assertEquals(record, parsed)
        assertEquals(PasswordHash.VERSION_VERIFIER, parsed.version)
        assertEquals(600_000, parsed.iterations)
    }

    @Test
    fun `an older app's record is refused`() {
        // 3-part records held the raw master key; version 1 is the same record with its version
        val b64Salt = java.util.Base64.getEncoder().encodeToString(salt)
        val b64Hash = java.util.Base64.getEncoder().encodeToString(hash)
        for (old in listOf("$b64Salt:$b64Hash:210000", "$b64Salt:$b64Hash:210000:1")) {
            assertTrue(old, runCatching { PasswordHash.fromStorageString(old) }.isFailure)
        }
        assertArrayEquals(salt, PasswordHash.fromStorageString("$b64Salt:$b64Hash:210000:2").salt)
    }

    @Test
    fun `invalid formats are rejected`() {
        for (bad in listOf("", "one:two", "a:b:c:d:e", "not-a-record")) {
            val result = runCatching { PasswordHash.fromStorageString(bad) }
            assertTrue("expected failure for '$bad'", result.isFailure)
        }
    }
}
