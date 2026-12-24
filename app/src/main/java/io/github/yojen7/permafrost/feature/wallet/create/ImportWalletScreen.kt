package io.github.yojen7.permafrost.feature.wallet.create

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.LabelledValue
import io.github.yojen7.permafrost.core.ui.views.SECOND_TAP_MS
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.afterTextChanged
import io.github.yojen7.permafrost.core.ui.views.SegmentedControl
import io.github.yojen7.permafrost.core.ui.views.Stepper
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.padForSystemBars
import io.github.yojen7.permafrost.core.ui.views.scrollIntoSight
import io.github.yojen7.permafrost.core.ui.views.showInputWarning
import io.github.yojen7.permafrost.core.ui.views.showError
import io.github.yojen7.permafrost.core.ui.views.showFieldError
import io.github.yojen7.permafrost.domain.service.bitcoin.KnownSeeds
import io.github.yojen7.permafrost.feature.auth.hideKeyboard
import io.github.yojen7.permafrost.core.ui.views.onDone
import io.github.yojen7.permafrost.feature.auth.screenScope
import io.github.yojen7.permafrost.feature.wallet.create.ImportWalletViewModel.UiState
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/**
 * Import: the wallet's seed, in three steps. How many words, testnet and the highest account; the
 * words, typed on the in-app keyboard ([SeedEntry]); then the BIP-39 passphrase, if the seed has
 * one. [ImportWalletViewModel] decides; this shows its state.
 *
 * Back goes back a step, and out of the wizard from the first one. The words are dropped on Back
 * from their step, and the passphrase fields emptied on Back from theirs. Everything typed goes
 * when the screen leaves the stack, which is also what the session gate does to it.
 */
class ImportWalletScreen(
    application: Application,
    private val dialogs: DialogRegistry,
    onBack: () -> Unit,
    onImported: () -> Unit,
) : Screen(Route.IMPORT_WALLET) {

    private val scope = screenScope()
    private val model = ImportWalletViewModel(application).also {
        it.onLeave = onBack
        it.onImported = onImported
    }

    override fun createView(context: Context): View {
        val page = LayoutInflater.from(context).inflate(R.layout.screen_import, null)
        // Nothing typed here is ever written to a saved state
        page.isSaveFromParentEnabled = false
        page.padForSystemBars()
        val bar = page.findViewById<TopBar>(R.id.import_top_bar)
        bar.onBack = model::goToPreviousStep

        // Step 1
        val wordCount = page.findViewById<SegmentedControl>(R.id.import_word_count)
        wordCount.setOptions(listOf(context.getString(R.string.import_12_words), context.getString(R.string.import_24_words)))
        wordCount.onSelect = { model.setWordCount(if (it == 0) 12 else 24) }
        val testnet = page.findViewById<Switch>(R.id.import_testnet)
        testnet.setOnCheckedChangeListener { _, on -> model.setTestnetMode(on) }
        val account = page.findViewById<Stepper>(R.id.import_account).input
        page.findViewById<View>(R.id.import_account_label).labelFor = account.id
        account.setText("0")
        // 0 to 99; left empty, account 0
        account.hint = "0"
        account.afterChange { model.setHighestAccount(account.text.toString().toIntOrNull() ?: 0) }
        account.onDone { page.hideKeyboard() }
        page.findViewById<View>(R.id.import_options_next).setOnClickListener {
            page.hideKeyboard()
            model.goToNextStep()
        }

        // Step 2
        val entry = SeedEntry(page, model.seed, dialogs)
        // The words aren't a valid seed, or are one that nobody should use
        val seedError = page.findViewById<TextView>(R.id.import_seed_error)
        val seedHint = page.findViewById<View>(R.id.import_seed_hint)
        val wordsNext = page.findViewById<View>(R.id.import_words_next)
        wordsNext.setOnClickListener { model.goToNextStep() }
        val seedAcceptCard = page.findViewById<View>(R.id.import_seed_accept_card)
        val seedAccept = page.findViewById<Switch>(R.id.import_seed_accept)
        seedAccept.setOnCheckedChangeListener { _, on -> model.acceptSeedWarning(on) }

        // Step 3
        // The passphrase is typed in full only here: warned of a keyboard that may read it, as on Unlock.
        // Leaving the app ends the session, and this screen with it, so it is read once
        page.findViewById<View>(R.id.import_input_warning).showInputWarning()
        val usePassphrase = page.findViewById<Switch>(R.id.import_use_passphrase)
        val passphraseFields = page.findViewById<View>(R.id.import_passphrase_fields)
        val passphrase = page.findViewById<SecureEditText>(R.id.import_passphrase)
        val confirmation = page.findViewById<SecureEditText>(R.id.import_passphrase_confirm)
        // Masked, with the reveal control: a passphrase mistyped here gives another wallet
        for (field in listOf(passphrase, confirmation)) field.revealable = true
        // The field is copied out once the typing pauses, not for every key
        passphrase.afterChange { model.passphraseChanged(passphrase::chars) }
        confirmation.afterChange { model.confirmationChanged() }
        confirmation.onDone { page.hideKeyboard() }
        usePassphrase.setOnCheckedChangeListener { _, on ->
            // A passphrase switched off is not kept
            if (!on) {
                page.hideKeyboard()
                passphrase.wipe()
                confirmation.wipe()
            }
            model.setUseBip39Passphrase(on)
        }
        val fingerprint = page.findViewById<LabelledValue>(R.id.import_fingerprint)
        fingerprint.label.setText(R.string.fingerprint)
        val fingerprintCard = page.findViewById<View>(R.id.import_fingerprint_card)
        val problem = page.findViewById<TextView>(R.id.import_passphrase_problem)
        val confirmationProblem = page.findViewById<TextView>(R.id.import_confirmation_problem)
        val error = page.findViewById<TextView>(R.id.import_error)
        val button = page.findViewById<Button>(R.id.import_button)
        val progress = page.findViewById<View>(R.id.import_progress)
        var opened = 0L
        button.setOnClickListener {
            // The words' "Next" was in this place: the second of two quick taps on it imports nothing
            if (SystemClock.uptimeMillis() - opened < SECOND_TAP_MS) return@setOnClickListener
            page.hideKeyboard()
            model.importWallet(passphrase::chars, confirmation::chars)
        }

        val steps = listOf(R.id.import_step_options, R.id.import_step_words, R.id.import_step_passphrase)
            .map { page.findViewById<View>(it) }
        val titles = listOf(R.string.import_title, R.string.import_seed_title, R.string.import_passphrase)
        var step = 0
        fun show(state: UiState) {
            if (state.currentStep != step) {
                // Back from the passphrase: what was typed there goes
                if (step == 3) {
                    page.hideKeyboard()
                    passphrase.wipe()
                    confirmation.wipe()
                }
                step = state.currentStep
                steps.forEachIndexed { index, view -> view.visibility = if (index + 1 == step) View.VISIBLE else View.GONE }
                bar.title = context.getString(titles[step - 1])
                opened = SystemClock.uptimeMillis()
            }
            wordCount.selectedIndex = if (state.expectedWordCount == 24) 1 else 0
            testnet.isChecked = state.isTestnet

            entry.show()
            val seedSays = when {
                !state.isMnemonicComplete -> null
                !state.isMnemonicValid -> R.string.import_seed_invalid
                state.seedWarning == KnownSeeds.Warning.KNOWN -> R.string.seed_known
                state.seedWarning == KnownSeeds.Warning.REPEATS -> R.string.seed_repeats
                state.seedWarning == KnownSeeds.Warning.PATTERN -> R.string.seed_pattern
                else -> null
            }
            seedError.showError(seedSays?.let(context::getString))
            seedHint.visibility = if (state.isMnemonicValid && seedSays == null) View.VISIBLE else View.GONE
            seedAccept.isChecked = state.seedWarningAccepted
            val asks = state.isMnemonicValid && state.seedNeedsAcceptance
            if (asks && seedAcceptCard.visibility != View.VISIBLE) seedAcceptCard.scrollIntoSight()
            seedAcceptCard.visibility = if (asks) View.VISIBLE else View.GONE
            wordsNext.isEnabled = state.canLeaveWords

            usePassphrase.isChecked = state.useBip39Passphrase
            passphraseFields.visibility = if (state.useBip39Passphrase) View.VISIBLE else View.GONE
            problem.showFieldError(passphrase, state.passphraseProblem)
            confirmationProblem.showFieldError(confirmation, state.confirmationProblem)
            fingerprint.value.text = state.realtimeFingerprint
            fingerprintCard.visibility = if (state.realtimeFingerprint.isEmpty()) View.GONE else View.VISIBLE
            error.showError(state.errorMessage)
            // While the import runs: nothing can be changed, and the button shows the ring
            val idle = !state.isImportingWallet
            listOf(usePassphrase, passphrase, confirmation, button).forEach { it.isEnabled = idle }
            button.text = if (idle) context.getString(R.string.import_button) else ""
            progress.visibility = if (idle) View.GONE else View.VISIBLE
        }
        scope.launch { model.uiState.collect(::show) }
        return page
    }

    /** Back is the wizard's own until its first step. */
    override fun onBack(): Boolean {
        if (model.uiState.value.currentStep == 1) return false
        model.goToPreviousStep()
        return true
    }

    override fun onRemoved() {
        scope.cancel()
        model.close()
    }
}

/**
 * Calls [changed] after every change of the field's text, an emptying one included, but not for
 * what a wipe writes over the text on its way to emptying it.
 */
private fun SecureEditText.afterChange(changed: () -> Unit) = afterTextChanged { if (!wiping) changed() }
