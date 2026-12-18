package io.github.yojen7.permafrost.core.ui.dialogs

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Job
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.delay
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.SecureInputKind
import io.github.yojen7.permafrost.core.ui.views.showInputWarning
import io.github.yojen7.permafrost.domain.service.bitcoin.SeedTextRules

/**
 * Asks for a wallet's BIP-39 passphrase as the wallet is opened: Permafrost never saves one. One
 * dialog for one [prompt] of [state], which is given the answer; the screen dismisses the dialog
 * when the state moves on ([PassphrasePromptState.onChange]).
 *
 * The field is masked, with the reveal control. Once the typing pauses, the dialog says what is
 * wrong with the passphrase ([SeedTextRules]), or shows the master fingerprint it gives, in upper
 * case; "Open" works only then. The state refuses a passphrase that gives another fingerprint
 * than the wallet's, and its next prompt says so ([PassphrasePromptState.Prompt.error]).
 *
 * The passphrase is copied out of the field once per pause in the typing, as a `CharArray`, and
 * checked against the rules on that copy; no String is made of it. The copy whose fingerprint is
 * shown is the one "Open" hands over, to the prompt, which zeroes it. Any other copy is zeroed at
 * the next change, and as the dialog goes, when the field is wiped too ([SecureDialog]).
 */
class PassphraseDialog(
    context: Context,
    registry: DialogRegistry,
    private val state: PassphrasePromptState,
    private val prompt: PassphrasePromptState.Prompt,
) : SecureDialog(context, registry) {

    private val scope = Scope(Dispatch.mainImmediate)
    private var pending: Job? = null

    // What the field held when it was last checked, while "Open" may send it; null otherwise
    private var checked: CharArray? = null

    private val body = layoutInflater.inflate(R.layout.dialog_passphrase, null)
    private val field: SecureEditText = body.findViewById(R.id.passphrase_field)
    private val problem: TextView = body.findViewById(R.id.passphrase_problem)
    private val fingerprintRow: View = body.findViewById(R.id.passphrase_fingerprint_row)
    private val fingerprint: TextView = body.findViewById(R.id.passphrase_fingerprint)

    init {
        setTitle(R.string.enter_passphrase)
        setMessage(context.getString(R.string.for_wallet, prompt.label))
        body.findViewById<TextView>(R.id.passphrase_refusal).show(prompt.error)
        body.findViewById<View>(R.id.passphrase_input_warning).showInputWarning()
        field.kind = SecureInputKind.PASSPHRASE
        field.revealable = true
        setBody(body)
        setNegative { state.cancel() }
        setPositive(context.getString(R.string.open), onClick = ::open)
        // Back backs out. A tap beside the dialog does nothing: it would throw away what was typed
        setCanceledOnTouchOutside(false)
        setOnCancelListener { state.cancel() }
        window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        // The keyboard comes up only for a field that has the focus when the window gets it
        field.requestFocus()

        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable) {
                if (!field.wiping) recheck()
            }
        })
        // The keyboard's action, and Enter on a hardware keyboard (once going down, once coming up)
        field.setOnEditorActionListener { _, _, event ->
            if (event == null || event.action == KeyEvent.ACTION_DOWN) open()
            true
        }
        recheck()
    }

    /**
     * Checks what is typed once the typing has paused; until then nothing can be sent. As before
     * the port, no passphrase at all can be sent too: the state refuses it like any other that
     * gives another fingerprint.
     */
    private fun recheck() {
        pending?.cancel()
        forget()
        positive.isEnabled = false
        fingerprintRow.visibility = View.INVISIBLE
        fingerprint.text = null
        problem.show(null)
        pending = scope.launch {
            delay(150)
            val chars = field.chars()
            var kept = false
            try {
                val refused = SeedTextRules.passphraseProblem(chars)
                problem.show(refused)
                val gives = if (refused == null) withContext(Dispatch.background) { state.fingerprint(prompt, chars) } else null
                fingerprint.text = gives?.uppercase()
                fingerprintRow.visibility = if (gives != null && chars.isNotEmpty()) View.VISIBLE else View.INVISIBLE
                if (gives != null) {
                    checked = chars
                    kept = true
                    positive.isEnabled = true
                }
            } finally {
                if (!kept) chars.fill('\u0000')
            }
        }
    }

    /** Zeroes and drops the copy "Open" would send. */
    private fun forget() {
        checked?.fill('\u0000')
        checked = null
    }

    private fun open() {
        val passphrase = checked ?: return
        // The prompt's from here on: it zeroes it
        checked = null
        positive.isEnabled = false
        state.confirm(passphrase)
    }

    override fun onStop() {
        scope.cancel()
        forget()
        super.onStop()
    }

    private fun TextView.show(message: String?) {
        text = message
        visibility = if (message == null) View.GONE else View.VISIBLE
    }
}
