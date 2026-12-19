package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.LegacyMnemonicCode
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.data.model.WalletState
import io.github.yojen7.permafrost.domain.service.bitcoin.BitcoinService
import io.github.yojen7.permafrost.signer.WALLET_CHECK_FAILED
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.internal.PsbtOutputClassifier
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SigningGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The signing gate uses the wallet's master key only under the wallet's wipe lock. It used to be
 * handed the key itself, which a session end could zero while an input's key was being derived
 * from it: the derivation then ran on a half-zeroed key.
 */
class SigningGateWipeLockTest {

    private fun kat06Wallet(): WalletState {
        val seed = LegacyMnemonicCode.toSeed(KatKit.wallet("K1").mnemonic.split(" "), "")
        val keys = BitcoinService().walletFromSeed(seed, "m/84'/1'/0'")!!
        seed.fill(0)
        return WalletState("w", "m/84'/1'/0'", keys.fingerprint, keys.master, keys.accountPublicKey)
    }

    private val unavailable = Either.Left(SigningRefusal(WALLET_CHECK_FAILED))

    @Test
    fun aWipeWaitsForTheGateToDeriveItsKeysAndTheKeysItReturnsAreItsOwn() {
        val state = kat06Wallet()
        var wiping: Thread? = null
        var waited = false
        // The gate hands each input key to onKey while it still holds the master key
        val result = try {
            SigningGate.check(Kat06.psbt, state.key(), Kat06.scope) {
                val started = thread { state.wipe() }
                wiping = started
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (started.isAlive && started.state != Thread.State.BLOCKED && System.nanoTime() < deadline) {
                    Thread.yield()
                }
                waited = started.state == Thread.State.BLOCKED && !state.isWiped()
            }
        } finally {
            wiping?.join()
        }
        assertTrue("the wipe ran while the gate was deriving", waited)
        assertTrue(state.isWiped())
        // The wipe zeroed the master key, not the key the gate derived from it
        val keys = (result as Either.Right<List<PrivateKey>>).value
        assertEquals(Kat06.psbt.inputs[0].derivationPaths.keys.single(), keys.single().publicKey())
        keys.forEach { it.wipe() }
    }

    @Test
    fun aWipedWalletIsRefusedByTheGateAndSignsNothing() {
        val state = kat06Wallet()
        val key = state.key()
        state.wipe()
        var derived = 0
        assertEquals(unavailable, SigningGate.check(Kat06.psbt, key, Kat06.scope) { derived++ })
        assertEquals(0, derived)
        assertEquals(unavailable, PsbtSigner.signParsedPsbt(Kat06.psbt, key, Kat06.scope))
        assertEquals(unavailable.value, SigningGate.refusal(Kat06.psbt, key, Kat06.scope))
        assertNull(PsbtOutputClassifier.classify(Kat06.psbt, key, Kat06.scope))
        assertFalse(key.isOpen)
    }
}
