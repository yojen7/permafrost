package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.qr.QRCodeGenerator
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.ui.views.AddressPlace
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.addNotice
import io.github.yojen7.permafrost.data.model.WalletState
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/**
 * The first receive address of [account], as Addresses lists it, to compare with the wallet made from
 * the export; null once another account, or none, is open.
 */
internal fun firstReceiveAddress(wallet: Wallet, account: WalletState): String? =
    wallet.generateAddresses(1, offset = 0, isChange = false)?.firstOrNull()?.address
        ?.takeIf { wallet.getActiveWalletState() === account }

/**
 * The one export: the open account's public descriptor for Sparrow, `wpkh()` around the
 * origin-qualified account xpub with the `<0;1>` step and a wildcard.
 *
 * The QR code holds it as a UR (`Wallet.getExportUr`), in upper case so the code can be drawn in its denser alphanumeric mode. Sparrow's
 * scanner decodes a UR before any of its panes parses text, so the code imports through each of
 * them; the steps under it name the Jade pane, whose keystores get the previous transactions a
 * multi-input PSBT must carry, and end in an address to compare. "Show as text" shows the same
 * descriptor as plain text with its checksum (`Wallet.getExportDescriptor`), for reading and for
 * other software.
 *
 * Permafrost exports no private (spending) descriptor and no other key format. What is shown is
 * public, and shows the account's whole history to whoever reads it.
 */
class ExportScreen(
    private val wallet: Wallet,
    private val onBack: () -> Unit,
) : Screen(Route.DESCRIPTORS) {

    private var scope: Scope? = null

    override fun createView(context: Context): View {
        val column = column(context)
        val account = wallet.getActiveWalletState()
        val ur = wallet.getExportUr()
        val descriptor = wallet.getExportDescriptor()
        if (account == null || ur == null || descriptor == null) {
            addNotice(column, context.getString(R.string.wallet_export), context.getString(R.string.export_failed))
        } else {
            val qr = QrFrame(context, context.getString(R.string.export_qr))
            column.add(qr, above = null, width = LinearLayout.LayoutParams.WRAP_CONTENT)
            addDescriptor(column, descriptor)
            column.add(step(context, 1, R.string.export_step_wallet), above = R.dimen.space_1)
            column.add(step(context, 2, R.string.export_step_scan))
            column.add(step(context, 3, R.string.export_step_compare))
            val compared = Card(context)
            val address = compared.addLongFact(context.getString(R.string.address_receive_title, "0"))
            column.add(compared)
            scope = Scope(Dispatch.mainImmediate).also {
                it.launch { qr.show(withContext(Dispatch.background) { QRCodeGenerator.generateQRCode(ur.uppercase()) }) }
                it.launch {
                    val first = withContext(Dispatch.background) { firstReceiveAddress(wallet, account) }
                    if (first == null) address.setText(R.string.export_failed) else address.showAddress(first, AddressPlace.PAYMENTS)
                }
            }
        }
        val bar = topBar(context, context.getString(R.string.wallet_export), onBack)
        bar.label = accountInUse(context, wallet)
        return page(context, bar, scrolling(column))
    }

    /** The link "Show as text", and under it the card that it shows and hides. */
    private fun addDescriptor(column: LinearLayout, descriptor: String) {
        val context = column.context
        val card = Card(context).apply {
            addLongFact(context.getString(R.string.export_descriptor), descriptor)
            visibility = View.GONE
        }
        column.add(Button(context, null, 0, R.style.Widget_Permafrost_Button_Text).apply {
            setText(R.string.export_show_text)
            setOnClickListener {
                val show = card.visibility == View.GONE
                card.visibility = if (show) View.VISIBLE else View.GONE
                setText(if (show) R.string.export_hide_text else R.string.export_show_text)
            }
        }, above = null, width = LinearLayout.LayoutParams.WRAP_CONTENT)
        column.add(card, above = null)
        (card.layoutParams as LinearLayout.LayoutParams).bottomMargin = context.resources.getDimensionPixelSize(R.dimen.space_2)
    }

    /** What to do, after its number in a column of its own. */
    private fun step(context: Context, number: Int, what: Int) = LinearLayout(context).apply {
        addView(text(context, R.style.TextAppearance_Permafrost_BodyStrong, number.toString()).apply {
            minWidth = resources.getDimensionPixelSize(R.dimen.step_number)
            setTextColor(context.getColor(R.color.text_secondary))
        })
        addView(
            text(context, R.style.TextAppearance_Permafrost_Body, context.getString(what)),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
        )
    }

    override fun onRemoved() {
        scope?.cancel()
        scope = null
    }
}
