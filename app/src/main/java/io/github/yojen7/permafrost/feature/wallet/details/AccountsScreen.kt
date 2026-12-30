package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SECOND_TAP_MS
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
import io.github.yojen7.permafrost.data.model.DerivationPaths
import io.github.yojen7.permafrost.data.model.WalletMetadata
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.domain.manager.AccountSwitch
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/** Whether [number] can be removed from [wallet]: not the account in use, and not its last one. */
internal fun canRemoveAccount(wallet: WalletMetadata, number: Int): Boolean =
    number in wallet.accounts && number != wallet.activeAccountNumber && wallet.accounts.size > 1

/**
 * The wallet's BIP-84 accounts, all under its one seed: each as "Account N" with its path, the one
 * in use outlined and marked. Accounts have numbers only, no names.
 *
 * Tapping an account goes back to the wallet with it in use; another than the one in use is switched
 * to first, which loads its keys in place of the ones in memory.
 * "Add account" asks for a number (0 to 99). An account that is neither in use nor the last one
 * has a Remove button, which asks twice; removing only takes the number off the list, and adding it
 * again brings the same account back.
 *
 * The screen watches the wallet while it is on display, so the list follows what its dialogs do.
 */
class AccountsScreen(
    private val wallet: Wallet,
    private val dialogs: DialogRegistry,
    private val onBack: () -> Unit,
    private val onLock: () -> Unit,
) : Screen(Route.DIFFERENT_ACCOUNTS) {

    private lateinit var rows: LinearLayout

    // Set while the screen is on display
    private var scope: Scope? = null
    private var shown: WalletMetadata? = null
    private var switching = false

    // One at a time: a second quick tap on what opens a sheet opens no other
    private var sheet: SecureDialog? = null

    // The rows changed under a sheet that has just closed: a second quick tap on it is none on a row
    private var quietUntil = 0L

    override fun createView(context: Context): View {
        rows = object : LinearLayout(context) {
            override fun dispatchTouchEvent(event: MotionEvent) = event.downTime < quietUntil || super.dispatchTouchEvent(event)
        }
        rows.orientation = LinearLayout.VERTICAL
        val column = column(context)
        column.addView(text(context, R.style.TextAppearance_Permafrost_Hint, context.getString(R.string.accounts_hint)))
        column.addView(rows)
        val add = Button(context).apply {
            setText(R.string.accounts_add)
            setOnClickListener { addAccount(context) }
        }
        val bar = topBar(context, context.getString(R.string.wallet_accounts)) { if (!switching) onBack.invoke() }
        return page(context, bar, scrolling(column), add)
    }

    override fun onShow() {
        val scope = Scope(Dispatch.mainImmediate).also { scope = it }
        // The wallet that is open now: while an account is switched to, none is for a moment
        val id = wallet.getActiveWalletId()
        scope.launch { wallet.wallets.collect { all -> show(all.find { it.id == id }) } }
    }

    override fun onHide() {
        scope?.cancel()
        scope = null
        switching = false
    }

    /** Back waits for a switch: leaving in the middle of one would leave no wallet open. */
    override fun onBack(): Boolean = switching

    /** The accounts of [metadata], in order; none once the wallet has gone. */
    private fun show(metadata: WalletMetadata?) {
        shown = metadata
        quietUntil = SystemClock.uptimeMillis() + SECOND_TAP_MS
        rows.removeAllViews()
        for (number in metadata?.accounts.orEmpty().sorted()) {
            rows.add(row(rows.context, metadata!!, number))
        }
    }

    private fun row(context: Context, metadata: WalletMetadata, number: Int): View {
        val inUse = number == metadata.activeAccountNumber
        val name = context.getString(R.string.accounts_account, number)
        val row = LinearLayout(context, null, 0, R.style.Widget_Permafrost_Row).apply { gravity = Gravity.CENTER_VERTICAL }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(context, R.style.TextAppearance_Permafrost_Value, name))
            add(text(context, R.style.TextAppearance_Permafrost_Mono, DerivationPaths.withAccountNumber(metadata.derivationPath, number)), above = R.dimen.space_1)
        }
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val card = Card(context).apply { addView(row) }
        if (inUse) {
            // The card shows through: its outline marks it
            row.background = null
            row.setOnClickListener { if (!switching) onBack.invoke() }
            card.setBackgroundResource(R.drawable.bg_card_in_use)
            row.addView(
                TextView(context, null, 0, R.style.Widget_Permafrost_Badge_Accent).apply { setText(R.string.accounts_in_use) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
            )
        } else {
            row.isEnabled = !switching
            row.setOnClickListener { switchTo(number) }
            if (canRemoveAccount(metadata, number)) {
                val side = context.resources.getDimensionPixelSize(R.dimen.touch_min)
                // The icon is in the middle of its button: less room beside that
                row.setPaddingRelative(row.paddingStart, row.paddingTop, context.resources.getDimensionPixelSize(R.dimen.space_1), row.paddingBottom)
                row.addView(ImageButton(context).apply {
                    setImageResource(R.drawable.ic_delete)
                    imageTintList = context.getColorStateList(R.color.outline)
                    setBackgroundResource(
                        TypedValue().also { context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true) }.resourceId
                    )
                    contentDescription = context.getString(R.string.accounts_remove) + " " + name
                    isEnabled = !switching
                    setOnClickListener { removeAccount(context, number) }
                }, LinearLayout.LayoutParams(side, side))
            }
        }
        return card
    }

    /**
     * Makes [number] the account in use, or says it couldn't, and locks when that left none open.
     * One switch at a time; the rows wait for it.
     */
    private fun switchTo(number: Int) {
        val scope = scope ?: return
        val id = shown?.id ?: return
        if (switching) return
        switching = true
        show(shown)
        scope.launch {
            val switched = wallet.switchActiveAccount(id, number)
            switching = false
            when (switched) {
                AccountSwitch.SWITCHED -> onBack.invoke()
                AccountSwitch.UNCHANGED -> {
                    Toast.makeText(rows.context, R.string.accounts_switch_failed, Toast.LENGTH_LONG).show()
                    show(wallet.wallets.value.find { it.id == id })
                }
                AccountSwitch.NOTHING_OPEN -> {
                    Toast.makeText(rows.context, R.string.accounts_switch_closed, Toast.LENGTH_LONG).show()
                    onLock()
                }
            }
        }
    }

    private fun addAccount(context: Context) {
        if (switching || sheet?.isShowing == true) return
        val id = shown?.id ?: return
        sheet = AddAccountDialog(
            context, dialogs,
            existing = { shown?.accounts.orEmpty() },
            add = { number -> wallet.addAccountToWallet(id, number) },
        ).also { it.show() }
    }

    private fun removeAccount(context: Context, number: Int) {
        if (sheet?.isShowing == true) return
        val id = shown?.id ?: return
        sheet = RemoveAccountDialog(context, dialogs, number) { wallet.removeAccountFromWallet(id, number) }.also { it.show() }
    }
}
