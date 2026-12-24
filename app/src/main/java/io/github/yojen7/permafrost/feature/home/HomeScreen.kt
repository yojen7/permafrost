package io.github.yojen7.permafrost.feature.home

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.ensureActive
import io.github.yojen7.permafrost.core.ui.dialogs.BusyDialog
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.afterTextChanged
import io.github.yojen7.permafrost.core.ui.views.focusWithKeyboard
import io.github.yojen7.permafrost.core.ui.views.onDone
import io.github.yojen7.permafrost.core.ui.views.padForSystemBars
import io.github.yojen7.permafrost.core.ui.views.scrollIntoSight
import io.github.yojen7.permafrost.core.ui.views.showFieldError
import io.github.yojen7.permafrost.core.ui.views.showInputWarning
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.feature.auth.screenScope
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/**
 * Home: the vault's one wallet as a card, or the ways to one while the vault is empty (import it,
 * after calculating its last word if that is missing), under a bar with Settings and Lock. The same
 * in every session: nothing on it depends on which vault is open.
 *
 * Tapping the card, or the button, opens the wallet, with the passphrase typed into the card when it
 * has one ([WalletOpener]); its keys are loaded behind "Opening wallet…" ([BusyDialog]).
 *
 * Home works only while it is the screen on display: what it watches and has begun, its dialog and
 * the passphrase typed all go when another screen covers it or it leaves the stack.
 *
 * @param onHomeOpened Home is on display: nothing of an opened wallet is to stay in memory
 * @param onLock ends the session; Unlock is next
 */
class HomeScreen(
    private val wallet: Wallet,
    private val dialogs: DialogRegistry,
    private val onHomeOpened: () -> Unit,
    private val onWalletOpened: () -> Unit,
    private val onImportWallet: () -> Unit,
    private val onCalculateLastWord: () -> Unit,
    private val onSettings: () -> Unit,
    private val onLock: () -> Unit,
) : Screen(Route.HOME) {

    private lateinit var page: View
    private lateinit var passphrase: SecureEditText
    private var item: WalletMetadata? = null

    // Of the time Home is on display
    private lateinit var scope: Scope
    private lateinit var opener: WalletOpener
    private var busy: SecureDialog? = null

    override fun createView(context: Context): View {
        page = LayoutInflater.from(context).inflate(R.layout.screen_home, null)
        page.findViewById<TopBar>(R.id.home_bar).apply {
            title = context.getString(R.string.app_name)
            val size = resources.getDimensionPixelSize(R.dimen.space_8)
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_logo)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, 0, LinearLayout.LayoutParams(size, size).apply {
                marginStart = resources.getDimensionPixelSize(R.dimen.space_3)
                marginEnd = marginStart
            })
            addAction(R.drawable.ic_settings, context.getString(R.string.settings), onSettings)
            addLock(onLock)
        }
        page.findViewById<Card>(R.id.home_last_word)
            .addRow(context.getString(R.string.missing_last_word)) { onCalculateLastWord() }
        page.findViewById<View>(R.id.home_wallet).setOnClickListener { open() }
        page.findViewById<View>(R.id.home_button).setOnClickListener { if (item == null) onImportWallet() else open() }
        passphrase = page.findViewById<SecureEditText>(R.id.home_passphrase_field).apply {
            revealable = true
            wraps = true
            afterTextChanged { if (!wiping) item?.let(opener::typed) }
            onDone(::open)
        }
        page.padForSystemBars()
        return page
    }

    override fun onShow() {
        onHomeOpened()
        val context = page.context
        scope = screenScope()
        opener = WalletOpener(wallet, scope, field, ::load)
        page.findViewById<View>(R.id.home_input_warning).showInputWarning()
        scope.launch { wallet.wallets.collect { show(it.firstOrNull()) } }
        scope.launch {
            wallet.isLoading.collect { loading ->
                busy?.dismiss()
                busy = if (loading) {
                    BusyDialog(context, dialogs, context.getString(R.string.opening_wallet)).apply { show() }
                } else null
            }
        }
    }

    /** The vault's wallet (a vault holds one), or the empty state when there is none. */
    private fun show(item: WalletMetadata?) {
        this.item = item
        page.findViewById<View>(R.id.home_card).visibility = if (item == null) View.GONE else View.VISIBLE
        page.findViewById<View>(R.id.home_empty).visibility = if (item == null) View.VISIBLE else View.GONE
        page.findViewById<View>(R.id.home_last_word).visibility = if (item == null) View.VISIBLE else View.GONE
        page.findViewById<Button>(R.id.home_button).setText(if (item == null) R.string.import_wallet else R.string.open_wallet)
        if (item == null) return
        page.findViewById<TextView>(R.id.home_wallet_name).text = item.name
        page.findViewById<TextView>(R.id.home_wallet_fingerprint).text = item.masterFingerprint.uppercase()
        page.findViewById<View>(R.id.home_wallet_testnet).visibility =
            if (DerivationPaths.isTestnet(item.derivationPath)) View.VISIBLE else View.GONE
        page.findViewById<View>(R.id.home_passphrase).visibility = if (item.hasPassphrase) View.VISIBLE else View.GONE
    }

    private val field = object : WalletOpener.Field {
        override fun chars() = passphrase.chars()

        override fun ask() = passphrase.focusWithKeyboard()

        override fun say(problem: String?, matches: Boolean) {
            page.findViewById<TextView>(R.id.home_passphrase_error).showFieldError(passphrase, problem)
            page.findViewById<View>(R.id.home_passphrase_matches).apply {
                visibility = if (matches) View.VISIBLE else View.GONE
                if (matches) scrollIntoSight()
            }
        }
    }

    private fun open() {
        item?.let(opener::open)
    }

    /** Loads the wallet's keys and moves on. */
    private suspend fun load(item: WalletMetadata) {
        if (wallet.openWallet(item.id)) {
            onWalletOpened()
        } else {
            // Said only while Home is still shown: after a lock meanwhile, nothing
            ensureActive()
            Toast.makeText(page.context, R.string.open_wallet_failed, Toast.LENGTH_LONG).show()
        }
    }

    /** Ends what Home has begun, and then empties the field: no work sees it empty. */
    override fun onHide() {
        scope.cancel()
        wipeSecrets()
        busy?.dismiss()
        busy = null
    }
}
