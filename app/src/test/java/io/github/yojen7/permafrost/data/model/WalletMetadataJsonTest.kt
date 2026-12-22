package io.github.yojen7.permafrost.data.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-trip tests for the hand-rolled [WalletMetadata] JSON codec.
 *
 * The codec is written by hand in two halves that must be kept in sync ([WalletMetadata.toJson]
 * and [WalletMetadata.Companion.fromJson]). These tests pin both, so a field added to the data class
 * without a matching pair of codec edits fails here instead of silently dropping user data on the
 * next save.
 */
class WalletMetadataJsonTest {

    /**
     * Every field set to a non-default value. This is the field-drift canary: because no field
     * holds its default, a field that the codec forgets round-trips back to its default and the
     * equality assert fails.
     */
    private fun fullyPopulated() = WalletMetadata(
        id = "wallet-1",
        name = "Main Wallet",
        derivationPath = "m/84'/0'/5'",
        masterFingerprint = "1a2b3c4d",
        hasPassphrase = true,
        createdAt = 1_700_000_000_000L,
        accounts = listOf(0, 1, 5),
        activeAccountNumber = 5,
    )

    private fun roundTrip(m: WalletMetadata) = WalletMetadata.fromJson(m.toJson())

    // ==================== Round-trip ====================

    @Test
    fun `fully populated metadata survives a round-trip unchanged`() {
        val original = fullyPopulated()
        assertEquals(original, roundTrip(original))
    }

    @Test
    fun `minimal metadata survives a round-trip unchanged`() {
        // Only the six required constructor params; everything else defaulted.
        val original = WalletMetadata(
            id = "wallet-min",
            name = "Minimal",
            derivationPath = "m/84'/0'/0'",
            masterFingerprint = "deadbeef",
            hasPassphrase = false,
            createdAt = 42L
        )
        assertEquals(original, roundTrip(original))
    }

    // ==================== What a record holds ====================

    @Test
    fun `a record has these fields, and one that lacks any is refused`() {
        val record = JSONObject(fullyPopulated().toJson())
        val fields = record.keys().asSequence().toSet()
        assertEquals(
            setOf("id", "name", "derivationPath", "masterFingerprint", "hasPassphrase", "createdAt", "accounts", "activeAccountNumber"),
            fields
        )
        for (field in fields) {
            val json = JSONObject(record.toString()).apply { remove(field) }.toString()
            assertTrue(field, runCatching { WalletMetadata.fromJson(json) }.isFailure)
        }
    }

    @Test
    fun `a record of another account type is refused, never read as native segwit`() {
        // Permafrost has only BIP-84 accounts; storage skips a record that fails to read
        for (path in listOf("m/44'/0'/0'", "m/49'/1'/0'", "m/86'/0'/0'", "m/352'/0'/0'", "multisig/2of3")) {
            val json = JSONObject(fullyPopulated().toJson()).put("derivationPath", path).toString()
            assertTrue(path, runCatching { WalletMetadata.fromJson(json) }.isFailure)
        }
    }

    // ==================== Normalization ====================

    @Test
    fun `master fingerprint is normalized to lowercase on read`() {
        // Normalization happens on read only, so a round-trip is deliberately NOT the identity for
        // an uppercase fingerprint. Fingerprint checks compare these, so the case must not leak.
        val m = fullyPopulated().copy(masterFingerprint = "1A2B3C4D")
        assertEquals("1a2b3c4d", roundTrip(m).masterFingerprint)
    }

    // ==================== Values that need escaping ====================

    @Test
    fun `names with JSON metacharacters survive a round-trip`() {
        // A wallet's name is free text; it must not be able to corrupt the record.
        val nasty = """He said "hi" \ {"id":"injected"} 日本語 	tab"""
        val m = fullyPopulated().copy(name = nasty)
        val parsed = roundTrip(m)
        assertEquals(nasty, parsed.name)
        assertEquals(m, parsed)
    }
}
