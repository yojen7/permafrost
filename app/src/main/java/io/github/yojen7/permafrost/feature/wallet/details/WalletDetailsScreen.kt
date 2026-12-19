package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.Card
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
 * The keys are in memory while this screen is on the stack; Back goes to Home, which unloads them.
 * There is no lock button here: Home has it.
 *
 * What is shown is read each time the screen comes up, since the screens above it change it (the
 * account in use, and so the path), and after a rename.
 */
class WalletDetailsScreen(
    private val wallet: Wallet,
    private val dialogs: DialogRegistry,
    private val onOpen: (WalletRow) -> Unit,
    private val onBack: () -> Unit,
) : Screen(Route.WALLET_DETAILS) {

    private lateinit var bar: TopBar
    private lateinit var testnet: View
    private lateinit var type: TextView
    private lateinit var path: TextView
    private lateinit var fingerprint: TextView
    private lateinit var mismatch: TextView
    private lateinit var account: TextView

    override fun createView(context: Context): View {
        bar = topBar(context, "", onBack)
        testnet = TextView(context, null, 0, R.style.Widget_Permafrost_Badge).apply { setText(R.string.testnet) }
        bar.addView(testnet, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = context.resources.getDimensionPixelSize(R.dimen.space_2)
        })

        fun Card.fact(label: Int, appearance: Int): View = addRow(context.getString(label), value = "").also {
            it.findViewById<TextView>(R.id.row_value).setTextAppearance(appearance)
        }
        val facts = Card(context)
        type = facts.fact(R.string.wallet_address_type, R.style.TextAppearance_Permafrost_Small).findViewById(R.id.row_value)
        path = facts.fact(R.string.wallet_path, R.style.TextAppearance_Permafrost_Mono).findViewById(R.id.row_value)
        val fingerprintRow = facts.fact(R.string.wallet_fingerprint, R.style.TextAppearance_Permafrost_MonoStrong)
        fingerprint = fingerprintRow.findViewById(R.id.row_value)
        mismatch = fingerprintRow.findViewById<TextView>(R.id.row_subtitle).apply {
            setText(R.string.wallet_fingerprint_mismatch)
            setTextColor(context.getColor(R.color.danger))
        }

        val rows = Card(context)
        rows.addRow(context.getString(R.string.wallet_addresses)) { onOpen(WalletRow.ADDRESSES) }
        rows.addRow(context.getString(R.string.wallet_export)) { onOpen(WalletRow.EXPORT) }
        account = rows.addRow(context.getString(R.string.wallet_accounts), value = "") { onOpen(WalletRow.ACCOUNTS) }
            .findViewById(R.id.row_value)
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

    private fun refresh() {
        val context = bar.context
        val onTestnet = wallet.isActiveWalletTestnet()
        bar.title = wallet.getActiveWalletName()
        testnet.visibility = if (onTestnet) View.VISIBLE else View.GONE
        type.setText(if (onTestnet) R.string.wallet_type_testnet else R.string.wallet_type_mainnet)
        path.text = wallet.getActiveDerivationPath().orEmpty()
        account.text = context.getString(R.string.accounts_account, wallet.getActiveAccountNumber())

        // The fingerprint of the keys in memory, red when the stored wallet's is another
        val shown = wallet.getMasterFingerprint()
        val stored = wallet.wallets.value.find { it.id == wallet.getActiveWalletId() }?.masterFingerprint
        val differs = shown != null && stored != null && shown != stored
        fingerprint.text = shown?.uppercase()
        fingerprint.setTextColor(context.getColor(if (differs) R.color.danger else R.color.text_primary))
        mismatch.visibility = if (differs) View.VISIBLE else View.GONE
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
