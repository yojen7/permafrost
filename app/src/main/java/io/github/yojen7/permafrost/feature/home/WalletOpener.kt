package io.github.yojen7.permafrost.feature.home

import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Job
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.delay
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.WalletPassphrases
import io.github.yojen7.permafrost.domain.service.bitcoin.SeedTextRules

/**
 * Opens the wallet on Home, first applying the passphrase typed there when it needs one: Permafrost
 * never saves a passphrase.
 *
 * Once the typing pauses, the field says which rule the passphrase breaks, or that it gives the
 * wallet's master fingerprint. That it gives another one is said only when the user asks to open:
 * until then it may be half typed. Such a passphrase is refused, and the wallet doesn't open.
 *
 * Passphrases are `CharArray`s, never `String`s. Each copy taken from the field is used once and
 * zeroed, whether it was accepted, refused, or dropped half way because [scope] ended; an ended
 * scope takes no copy.
 *
 * @param scope Home's, while it is on display
 * @param onReady loads the wallet's keys and moves on; its passphrase is in place
 */
class WalletOpener(
    private val wallet: WalletPassphrases,
    private val scope: Scope,
    private val field: Field,
    private val onReady: suspend (WalletMetadata) -> Unit,
) {
    /** Home's passphrase field. */
    interface Field {
        /** A copy of what is typed. Whoever takes it zeroes it. */
        fun chars(): CharArray

        /** Puts the cursor in the field, with the keyboard. */
        fun ask()

        /** Says what is wrong with what is typed ([problem]), or that it [matches] the wallet, or takes back either. */
        fun say(problem: String?, matches: Boolean = false)
    }

    private var check: Job? = null
    private var opening: Job? = null

    /** The text has changed: what was said of it goes at once, and it is checked once the typing pauses. */
    fun typed(item: WalletMetadata) {
        check?.cancel()
        field.say(null)
        check = scope.launch {
            delay(150)
            val passphrase = field.chars()
            try {
                val problem = SeedTextRules.passphraseProblem(passphrase)
                val gives = if (problem != null) null
                else withContext(Dispatch.background) { wallet.passphraseFingerprint(item.id, passphrase) }
                field.say(problem, matches = gives.equals(item.masterFingerprint, ignoreCase = true))
            } finally {
                passphrase.fill('\u0000')
            }
        }
    }

    /**
     * The user asks to open the wallet. One opening at a time: a second tap while the passphrase is
     * applied or the keys load does nothing.
     */
    fun open(item: WalletMetadata) {
        if (opening?.isActive == true) return
        opening = scope.launch {
            if (!wallet.needsPassphraseInput(item.id) || applyPassphrase(item)) onReady(item)
        }
    }

    /** Whether the wallet's passphrase is in place now. If not, the field asks for it or says why it was refused. */
    private suspend fun applyPassphrase(item: WalletMetadata): Boolean {
        // What the check would say must not take the place of the refusal
        check?.cancel()
        check = null
        val passphrase = field.chars()
        try {
            if (passphrase.isEmpty()) {
                field.ask()
                return false
            }
            val refusal = SeedTextRules.passphraseProblem(passphrase)
                ?: wallet.setSessionPassphrase(item.id, passphrase)
                ?: return true
            // Typed on meanwhile: the refusal is of a text that is no longer there
            if (check == null) field.say(refusal)
            return false
        } finally {
            passphrase.fill('\u0000')
        }
    }
}
