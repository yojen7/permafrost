package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.ConfirmDialog
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.setTextAndIcon
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/** The screens Wallet details opens over itself. Renaming is a dialog of its own, not one of them. */
enum class WalletRow { SIGN, ADDRESSES, EXPORT, ACCOUNTS, BACKUP_CHECK }

/**
 * Wallet details: the open wallet's name, with a pencil to change it, its facts (network, address
 * type, the account's path, the master fingerprint in upper case), rows for its accounts, its
 * addresses, the export and its paper-backup check, and the one primary button, "Sign a transaction".
 *
 * The keys are in memory while this screen is on the stack. The padlock locks the app at once, as
 * Home's does. Back goes to Home, which unloads the keys and ends the session as well, so it asks first.
 *
 * What the screens above it and a rename change is read each time the screen comes up: the name, the
 * account in use, and so the path.
 */
class WalletDetailsScreen(
    private val wallet: Wallet,
    private val dialogs: DialogRegistry,
    private val onOpen: (WalletRow) -> Unit,
    private val onClose: () -> Unit,
    private val onLock: () -> Unit,
) : Screen(Route.WALLET_DETAILS) {

    private lateinit var bar: TopBar
    private lateinit var path: TextView
    private lateinit var accounts: View
    private var closing: ConfirmDialog? = null
    private var renaming: RenameWalletDialog? = null

    override fun createView(context: Context): View {
        bar = TopBar(context)
        bar.addRename(context.getString(R.string.wallet_rename)) { rename(context) }
        // Between the name's pencil and the padlock
        bar.addLock(onLock)

        val onTestnet = wallet.isActiveWalletTestnet()
        val facts = Card(context)
        fun fact(label: Int, value: CharSequence, style: Int) = facts.addFact(context.getString(label), value, style)
        if (onTestnet) fact(R.string.wallet_network, context.getString(R.string.testnet), R.style.Widget_Permafrost_Badge_Accent)
        else fact(R.string.wallet_network, context.getString(R.string.wallet_network_mainnet), R.style.TextAppearance_Permafrost_Row)
        fact(
            R.string.wallet_address_type,
            context.getString(if (onTestnet) R.string.wallet_type_testnet else R.string.wallet_type_mainnet),
            R.style.TextAppearance_Permafrost_Row,
        )
        path = fact(R.string.wallet_path, "", R.style.TextAppearance_Permafrost_MonoStrong)
        // A wallet whose seed gives another fingerprint than the stored one never loads
        fact(R.string.wallet_fingerprint, wallet.getMasterFingerprint().orEmpty().uppercase(), R.style.TextAppearance_Permafrost_MonoStrong)

        val rows = Card(context)
        accounts = rows.addRow("", "", R.style.Widget_Permafrost_Badge_Accent) { onOpen(WalletRow.ACCOUNTS) }
        rows.addRow(context.getString(R.string.wallet_addresses)) { onOpen(WalletRow.ADDRESSES) }
        rows.addRow(context.getString(R.string.wallet_export)) { onOpen(WalletRow.EXPORT) }
        rows.addRow(context.getString(R.string.backup_check_title)) { onOpen(WalletRow.BACKUP_CHECK) }

        val column = column(context)
        column.setPadding(column.paddingLeft, 0, column.paddingRight, context.resources.getDimensionPixelSize(R.dimen.space_2))
        column.addView(facts)
        // The rows are low on the page, by the thumb
        column.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
        column.add(rows)
        val sign = Button(context).apply {
            setTextAndIcon(context.getString(R.string.wallet_sign), R.drawable.ic_scan)
            setOnClickListener { onOpen(WalletRow.SIGN) }
        }
        return page(context, bar, scrolling(column), sign)
    }

    override fun onShow() = refresh()

    override fun onBack(): Boolean {
        val context = bar.context
        if (closing?.isShowing != true) closing = ConfirmDialog(
            context, dialogs,
            title = context.getString(R.string.wallet_close_title),
            message = context.getString(R.string.wallet_close_text),
            action = context.getString(R.string.wallet_close),
            danger = false,
            onConfirm = onClose,
        ).also { it.show() }
        return true
    }

    private fun refresh() {
        val context = bar.context
        bar.title = wallet.getActiveWalletName()
        path.text = wallet.getActiveDerivationPath().orEmpty()
        val count = wallet.wallets.value.find { it.id == wallet.getActiveWalletId() }?.accounts.orEmpty().size
        accounts.findViewById<TextView>(R.id.row_title).text = context.getString(R.string.wallet_accounts_count, count)
        accounts.findViewById<TextView>(R.id.row_value).text =
            context.getString(R.string.wallet_account_active, wallet.getActiveAccountNumber())
    }

    private fun rename(context: Context) {
        // A second quick tap on the pencil opens no second sheet
        if (renaming?.isShowing == true) return
        val id = wallet.getActiveWalletId() ?: return
        renaming = RenameWalletDialog(
            context, dialogs, wallet.getActiveWalletName(),
            rename = { name -> wallet.renameWallet(id, name) },
            onRenamed = ::refresh,
        ).also { it.show() }
    }
}
