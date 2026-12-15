package io.github.yojen7.permafrost.core.ui.dialogs

import io.github.yojen7.permafrost.core.run.Job
import io.github.yojen7.permafrost.core.run.OneShot
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.WalletPassphrases

/**
 * Asks for the passphrase a wallet needs before it can be opened. The screen shows a
 * [PassphraseDialog] for each prompt [onChange] gives it.
 *
 * A passphrase that doesn't give the wallet's master fingerprint is refused: the wallet doesn't
 * open, and the prompt asks again showing both fingerprints. One wallet is asked about at a time:
 * a new request drops the one before it.
 *
 * Passphrases are `CharArray`s, never `String`s. The one [confirm] is given is the prompt's from then
 * on: it is zeroed once it has been applied, refused or not, or at once when nothing takes it.
 */
class PassphrasePromptState(
    private val wallet: WalletPassphrases,
    private val scope: Scope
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
        internal val walletId: String,
        /** Applies the passphrase to the session: null when done, why not otherwise. */
        internal val enter: suspend (passphrase: CharArray) -> String?
    ) {
        internal val answer = OneShot<CharArray?>()

        // What confirm handed over, zeroed by ask however it ends
        internal var handed: CharArray? = null

        /** The same prompt again, saying why [error] refused the last passphrase. */
        internal fun again(error: String) = Prompt(label, fingerprint, error, walletId, enter)
    }

    /** The passphrase being asked for; null when there is none. */
    var current: Prompt? = null
        private set(value) {
            field = value
            onChange?.invoke(value)
        }

    /**
     * Told whenever [current] changes: the prompt to show now, each in a dialog of its own so that
     * nothing typed for one carries over to the next, or null to take the dialog down.
     */
    var onChange: ((Prompt?) -> Unit)? = null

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
        if (!wallet.canReadKey(metadata.id)) return@start onCancel()
        val prompt = Prompt(metadata.name, metadata.masterFingerprint, null, metadata.id) { passphrase ->
            wallet.setSessionPassphrase(metadata.id, passphrase)
        }
        if (ask(prompt)) onReady() else onCancel()
    }

    /**
     * The user entered [passphrase], which may be empty, for the [current] prompt. The array is the
     * prompt's from here on, and zeroed by it; with no prompt to take it, it is zeroed now.
     */
    fun confirm(passphrase: CharArray) {
        val prompt = current
        // Recorded before the answer goes, so that however the wait ends, ask finds it
        if (prompt != null && prompt.handed == null) {
            prompt.handed = passphrase
            if (prompt.answer.complete(passphrase)) return
            prompt.handed = null
        }
        passphrase.fill('\u0000')
    }

    /** The user backed out. */
    fun cancel() {
        current?.answer?.complete(null)
    }

    /** The fingerprint [passphrase] gives the key behind [prompt]; [passphrase] is only read. */
    fun fingerprint(prompt: Prompt, passphrase: CharArray): String? =
        wallet.passphraseFingerprint(prompt.walletId, passphrase)

    private fun start(block: suspend () -> Unit) {
        request?.cancel()
        request = scope.launch { block() }
    }

    /**
     * Asks for [first]'s passphrase until one is accepted. False when the user backs out; a
     * refused passphrase asks again, saying why. Every passphrase it gets is zeroed.
     */
    private suspend fun ask(first: Prompt): Boolean {
        var prompt = first
        while (true) {
            current = prompt
            val passphrase = try {
                prompt.answer.take()
            } catch (e: Throwable) {
                // Dropped after an answer came, before it was taken
                prompt.handed?.fill('\u0000')
                prompt.handed = null
                throw e
            } finally {
                // A dropped request must not close the prompt of the one that replaced it
                if (current === prompt) current = null
            }
            passphrase ?: return false
            val refusal = try {
                prompt.enter(passphrase)
            } finally {
                passphrase.fill('\u0000')
                prompt.handed = null
            }
            if (refusal == null) return true
            prompt = prompt.again(refusal)
        }
    }
}
