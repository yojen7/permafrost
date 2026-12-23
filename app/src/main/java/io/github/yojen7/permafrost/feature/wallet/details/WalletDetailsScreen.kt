package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.ConfirmDialog
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/** The screens Wallet details opens over itself. Renaming is a dialog of its own, not one of them. */
enum class WalletRow { SIGN, ADDRESSES, EXPORT, ACCOUNTS, BACKUP_CHECK }

/**
 * Wallet details: the open wallet's facts (address type, the account's path, the master
 * fingerprint in upper case), the one primary button, "Sign a transaction", and rows for its
 * addresses, the export, its accounts, its paper-backup check and its name.
 *
 * The keys are in memory while this screen is on the stack; Back goes to Home, which unloads them and
 * ends the session, so it asks first. There is no lock button here: Home has it.
 *
 * What is shown is read each time the screen comes up, since the screens above it change it (the
 * account in use, and so the path), and after a rename.
 */
class WalletDetailsScreen(
    private val wallet: Wallet,
    private val dialogs: DialogRegistry,
    private val onOpen: (WalletRow) -> Unit,
    private val onClose: () -> Unit,
) : Screen(Route.WALLET_DETAILS) {

    private lateinit var bar: TopBar
    private lateinit var type: TextView
    private lateinit var path: TextView
    private lateinit var fingerprint: TextView
    private lateinit var accounts: View
    private var closing: ConfirmDialog? = null

    override fun createView(context: Context): View {
        bar = topBar(context, "") { onBack() }

        val facts = Card(context)
        type = facts.addFact(context.getString(R.string.wallet_address_type), "", R.style.TextAppearance_Permafrost_Body)
        path = facts.addFact(context.getString(R.string.wallet_path), "", R.style.TextAppearance_Permafrost_Mono)
        fingerprint = facts.addFact(context.getString(R.string.wallet_fingerprint), "", R.style.TextAppearance_Permafrost_MonoStrong)

        val rows = Card(context)
        rows.addRow(context.getString(R.string.wallet_addresses)) { onOpen(WalletRow.ADDRESSES) }
        rows.addRow(context.getString(R.string.wallet_export)) { onOpen(WalletRow.EXPORT) }
        accounts = rows.addRow("", value = "") { onOpen(WalletRow.ACCOUNTS) }
        rows.addRow(context.getString(R.string.backup_check_title)) { onOpen(WalletRow.BACKUP_CHECK) }
        rows.addRow(context.getString(R.string.wallet_rename)) { rename(context) }

        val column = column(context)
        column.add(facts, above = R.dimen.space_2)
        column.add(Button(context).apply {
            setText(R.string.wallet_sign)
            setOnClickListener { onOpen(WalletRow.SIGN) }
        }, above = R.dimen.space_4)
        column.add(rows, above = R.dimen.space_4)
        return page(context, bar, scrolling(column))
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
        val onTestnet = wallet.isActiveWalletTestnet()
        bar.title = wallet.getActiveWalletName()
        bar.label = accountInUse(context, wallet)
        type.setText(if (onTestnet) R.string.wallet_type_testnet else R.string.wallet_type_mainnet)
        path.text = wallet.getActiveDerivationPath().orEmpty()
        val count = wallet.wallets.value.find { it.id == wallet.getActiveWalletId() }?.accounts.orEmpty().size
        accounts.findViewById<TextView>(R.id.row_title).text = context.getString(R.string.wallet_accounts_count, count)
        accounts.findViewById<TextView>(R.id.row_value).text =
            context.getString(R.string.wallet_account_active, wallet.getActiveAccountNumber())

        // A wallet whose seed gives another fingerprint than the stored one never loads
        fingerprint.text = wallet.getMasterFingerprint()?.uppercase()
    }

    private fun rename(context: Context) {
        val id = wallet.getActiveWalletId() ?: return
        RenameWalletDialog(
            context, dialogs, wallet.getActiveWalletName(),
            rename = { name -> wallet.renameWallet(id, name) },
            onRenamed = ::refresh,
        ).show()
    }
}
