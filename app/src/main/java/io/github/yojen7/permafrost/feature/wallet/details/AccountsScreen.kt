package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.ui.dialogs.PasswordConfirmDialog
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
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
 * has a Remove button, which asks first and then for the app password; removing only takes the
 * number off the list, and adding it again brings the same account back.
 *
 * The screen watches the wallet while it is on display, so the list follows what its dialogs do.
 */
class AccountsScreen(
    private val wallet: Wallet,
    private val dialogs: DialogRegistry,
    private val onBack: () -> Unit,
) : Screen(Route.DIFFERENT_ACCOUNTS) {

    private lateinit var rows: LinearLayout

    // Set while the screen is on display
    private var scope: Scope? = null
    private var shown: WalletMetadata? = null
    private var switching = false

    override fun createView(context: Context): View {
        rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val column = column(context)
        column.add(text(context, R.style.TextAppearance_Permafrost_Small, context.getString(R.string.accounts_hint)), above = R.dimen.space_2)
        column.add(rows, above = R.dimen.space_2)
        column.add(Button(context, null, 0, R.style.Widget_Permafrost_Button_Secondary).apply {
            setText(R.string.accounts_add)
            setOnClickListener { addAccount(context) }
        }, above = R.dimen.space_6)
        return page(context, topBar(context, context.getString(R.string.wallet_accounts)) { if (!switching) onBack.invoke() }, scrolling(column))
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
        rows.removeAllViews()
        for (number in metadata?.accounts.orEmpty().sorted()) {
            rows.add(row(rows.context, metadata!!, number), above = R.dimen.space_2)
        }
    }

    private fun row(context: Context, metadata: WalletMetadata, number: Int): View {
        val inUse = number == metadata.activeAccountNumber
        val name = context.getString(R.string.accounts_account, number)
        val row = LinearLayout(context, null, 0, R.style.Widget_Permafrost_Row).apply { gravity = Gravity.CENTER_VERTICAL }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(context, R.style.TextAppearance_Permafrost_BodyStrong, name))
            add(text(context, R.style.TextAppearance_Permafrost_Mono, DerivationPaths.withAccountNumber(metadata.derivationPath, number)), above = R.dimen.space_1)
        }
        row.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val side = context.resources.getDimensionPixelSize(R.dimen.touch_min)
        // The icon at the end is in the middle of its button: less room beside that
        row.setPaddingRelative(row.paddingStart, row.paddingTop, context.resources.getDimensionPixelSize(R.dimen.space_1), row.paddingBottom)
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
            val icon = context.resources.getDimensionPixelSize(R.dimen.icon)
            row.addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_check)
                imageTintList = context.getColorStateList(R.color.accent)
                scaleType = ImageView.ScaleType.CENTER
            }, LinearLayout.LayoutParams(side, icon))
        } else {
            row.isEnabled = !switching
            row.setOnClickListener { switchTo(number) }
            if (canRemoveAccount(metadata, number)) {
                row.addView(ImageButton(context).apply {
                    setImageResource(R.drawable.ic_delete)
                    imageTintList = context.getColorStateList(R.color.text_secondary)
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

    /** Makes [number] the account in use, or says it couldn't. One switch at a time; the rows wait for it. */
    private fun switchTo(number: Int) {
        val scope = scope ?: return
        val id = shown?.id ?: return
        if (switching) return
        switching = true
        show(shown)
        scope.launch {
            val failure = when (wallet.switchActiveAccount(id, number)) {
                AccountSwitch.SWITCHED -> null
                AccountSwitch.UNCHANGED -> R.string.accounts_switch_failed
                AccountSwitch.NOTHING_OPEN -> R.string.accounts_switch_closed
            }
            switching = false
            if (failure == null) return@launch onBack.invoke()
            Toast.makeText(rows.context, failure, Toast.LENGTH_LONG).show()
            show(wallet.wallets.value.find { it.id == id })
        }
    }

    private fun addAccount(context: Context) {
        if (switching) return
        val id = shown?.id ?: return
        AddAccountDialog(
            context, dialogs,
            existing = { shown?.accounts.orEmpty() },
            add = { number -> wallet.addAccountToWallet(id, number) },
        ).show()
    }

    private fun removeAccount(context: Context, number: Int) {
        val id = shown?.id ?: return
        PasswordConfirmDialog(
            context, dialogs,
            title = context.getString(R.string.accounts_remove_title, number),
            message = context.getString(R.string.accounts_remove_text, number),
            action = context.getString(R.string.accounts_remove),
            failure = context.getString(R.string.accounts_remove_failed),
            check = wallet::checkPassword,
            confirmed = { wallet.removeAccountFromWallet(id, number) },
        ).show()
    }
}
