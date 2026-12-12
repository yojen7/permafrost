package com.gorunjinian.metrovault.core.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.gorunjinian.metrovault.data.model.WalletMetadata
import com.gorunjinian.metrovault.domain.WalletPassphrases
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Asks for the passphrase a wallet needs before it can be opened. Show [PassphrasePrompt] on the
 * same screen.
 *
 * A passphrase that doesn't give the wallet's master fingerprint is refused: the wallet doesn't
 * open, and the prompt asks again showing both fingerprints. One wallet is asked about at a time:
 * a new request drops the one before it.
 */
@Stable
class PassphrasePromptState(
    private val wallet: WalletPassphrases,
    private val scope: CoroutineScope
) {
    /**
     * One passphrase to ask for.
     *
     * @property error Why the passphrase entered last time was refused; null on the first ask
     */
    class Prompt internal constructor(
        val label: String,
        val fingerprint: String,
        val error: String?,
        internal val mnemonic: List<String>,
        /** Applies the passphrase to the session: null when done, why not otherwise. */
        internal val enter: suspend (passphrase: String) -> String?
    ) {
        internal val answer = CompletableDeferred<String?>()

        /** The same prompt again, saying why [error] refused the last passphrase. */
        internal fun again(error: String) = Prompt(label, fingerprint, error, mnemonic, enter)
    }

    /** The passphrase being asked for; null when there is none. */
    var current: Prompt? by mutableStateOf(null)
        private set

    private var request: Job? = null

    /**
     * Calls [onReady] once the wallet can be opened: right away when nothing is missing, otherwise
     * after the user enters the passphrase.
     *
     * @param onCancel Called instead when the wallet won't open: the user backed out, or the
     *   wallet's key couldn't be read. Not called when a newer request replaces this one.
     */
    fun open(metadata: WalletMetadata, onCancel: () -> Unit = {}, onReady: () -> Unit) = start {
        if (!wallet.needsPassphraseInput(metadata.id)) return@start onReady()
        val prompt = walletPrompt(metadata) ?: return@start onCancel()
        if (ask(prompt)) onReady() else onCancel()
    }

    /** The user entered [passphrase], which may be empty, for the [current] prompt. */
    fun confirm(passphrase: String) {
        current?.answer?.complete(passphrase)
    }

    /** The user backed out. */
    fun cancel() {
        current?.answer?.complete(null)
    }

    /** The fingerprint [passphrase] gives the key behind [prompt]. */
    fun fingerprint(prompt: Prompt, passphrase: String): String? =
        wallet.calculateFingerprint(prompt.mnemonic, passphrase)

    private fun start(block: suspend () -> Unit) {
        request?.cancel()
        request = scope.launch { block() }
    }

    /**
     * Asks for [first]'s passphrase until one is accepted. False when the user backs out; a
     * refused passphrase asks again, saying why.
     */
    private suspend fun ask(first: Prompt): Boolean {
        var prompt = first
        while (true) {
            current = prompt
            val passphrase = try {
                prompt.answer.await()
            } finally {
                // A dropped request must not close the prompt of the one that replaced it
                if (current === prompt) current = null
            }
            val refusal = prompt.enter(passphrase ?: return false) ?: return true
            prompt = prompt.again(refusal)
        }
    }

    /** Null when the wallet's key can't be read. */
    private suspend fun walletPrompt(metadata: WalletMetadata): Prompt? {
        val mnemonic = wallet.getMnemonicForWallet(metadata.id) ?: return null
        return Prompt(metadata.name, metadata.masterFingerprint, null, mnemonic) { passphrase ->
            wallet.setSessionPassphrase(metadata.id, passphrase)
        }
    }
}

@Composable
fun rememberPassphrasePromptState(wallet: WalletPassphrases): PassphrasePromptState {
    val scope = rememberCoroutineScope()
    return remember(wallet, scope) { PassphrasePromptState(wallet, scope) }
}

/** The dialog for whatever [state] is asking for; nothing when it isn't. */
@Composable
fun PassphrasePrompt(state: PassphrasePromptState) {
    val prompt = state.current ?: return
    // Each prompt is its own dialog, so nothing typed for one carries over to the next
    key(prompt) {
        PassphraseEntryDialog(
            label = prompt.label,
            originalFingerprint = prompt.fingerprint,
            onDismiss = { state.cancel() },
            onConfirm = { passphrase, _ -> state.confirm(passphrase) },
            calculateFingerprint = { passphrase -> state.fingerprint(prompt, passphrase) },
            error = prompt.error
        )
    }
}
