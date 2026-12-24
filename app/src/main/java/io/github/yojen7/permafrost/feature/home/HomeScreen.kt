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
import io.github.yojen7.permafrost.core.run.Job
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.ensureActive
import io.github.yojen7.permafrost.core.ui.dialogs.BusyDialog
import io.github.yojen7.permafrost.core.ui.dialogs.PassphraseDialog
import io.github.yojen7.permafrost.core.ui.dialogs.PassphrasePromptState
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.padForSystemBars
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
 * Tapping the card, or the button, opens the wallet: its passphrase is asked for first when it has one
 * ([PassphraseDialog]), then its keys are loaded, behind "Opening wallet…" ([BusyDialog]).
 *
 * Home works only while it is the screen on display: what it watches, what it has asked for and
 * its dialogs all go when another screen covers it or it leaves the stack.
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

    // Set while Home is on display
    private var scope: Scope? = null
    private var passphrase: PassphrasePromptState? = null
    private var prompt: SecureDialog? = null
    private var busy: SecureDialog? = null
    private var opening: Job? = null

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
        page.padForSystemBars()
        return page
    }

    override fun onShow() {
        onHomeOpened()
        val context = page.context
        val scope = screenScope().also { scope = it }
        passphrase = PassphrasePromptState(wallet, scope).also { state ->
            // Each prompt is its own dialog, so nothing typed for one carries over to the next
            state.onChange = { asked ->
                prompt?.dismiss()
                prompt = asked?.let { PassphraseDialog(context, dialogs, state, it).apply { show() } }
            }
        }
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
        page.findViewById<View>(R.id.home_card).visibility = if (item == null) View.GONE else View.VISIBLE
        page.findViewById<View>(R.id.home_empty).visibility = if (item == null) View.VISIBLE else View.GONE
        page.findViewById<View>(R.id.home_last_word).visibility = if (item == null) View.VISIBLE else View.GONE
        page.findViewById<Button>(R.id.home_button).apply {
            setText(if (item == null) R.string.import_wallet else R.string.open_wallet)
            setOnClickListener { if (item == null) onImportWallet() else open(item) }
        }
        if (item == null) return
        page.findViewById<TextView>(R.id.home_wallet_name).text = item.name
        page.findViewById<TextView>(R.id.home_wallet_fingerprint).text = item.masterFingerprint.uppercase()
        page.findViewById<View>(R.id.home_wallet_testnet).visibility =
            if (DerivationPaths.isTestnet(item.derivationPath)) View.VISIBLE else View.GONE
        page.findViewById<View>(R.id.home_wallet).setOnClickListener { open(item) }
    }

    /** Asks for the passphrase when the wallet needs one, then loads the keys and moves on. */
    private fun open(item: WalletMetadata) {
        val scope = scope ?: return
        // One opening at a time: a second tap while the keys load opens nothing more
        if (opening?.isActive == true) return
        passphrase?.open(item) {
            opening = scope.launch {
                if (wallet.openWallet(item.id)) {
                    onWalletOpened()
                } else {
                    // Said only while Home is still shown: after a lock meanwhile, nothing
                    ensureActive()
                    Toast.makeText(page.context, R.string.open_wallet_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onHide() {
        scope?.cancel()
        scope = null
        passphrase = null
        opening = null
        prompt?.dismiss()
        prompt = null
        busy?.dismiss()
        busy = null
    }
}
