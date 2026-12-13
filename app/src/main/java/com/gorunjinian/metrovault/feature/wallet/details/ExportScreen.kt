package com.gorunjinian.metrovault.feature.wallet.details

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.qr.QRCodeUtils
import com.gorunjinian.metrovault.core.ui.views.addNotice
import com.gorunjinian.metrovault.domain.Wallet
import com.gorunjinian.metrovault.navigation.Route
import com.gorunjinian.metrovault.navigation.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The one export: the open account's public descriptor for Sparrow, `wpkh()` around the
 * origin-qualified account xpub with the `<0;1>` step and a wildcard.
 *
 * The QR code holds it as a UR (`Wallet.getExportUr`, in the format `ExportFormat.DEFAULT`
 * names), in upper case so the code can be drawn in its denser alphanumeric mode. Sparrow's
 * scanner decodes a UR before any of its panes parses text, so the code imports through each of
 * them; the instruction names the Jade pane, whose keystores get the previous transactions a
 * multi-input PSBT must carry. Under the code is the same descriptor as plain text with its
 * checksum (`Wallet.getExportDescriptor`), for reading and for other software.
 *
 * Permafrost exports no private (spending) descriptor and no other key format. What is shown is
 * public, and shows the account's whole history to whoever reads it.
 */
class ExportScreen(
    private val wallet: Wallet,
    private val onBack: () -> Unit,
) : Screen(Route.DESCRIPTORS) {

    private var scope: CoroutineScope? = null

    override fun createView(context: Context): View {
        val column = column(context)
        val ur = wallet.getExportUr()
        val descriptor = wallet.getExportDescriptor()
        if (ur == null || descriptor == null) {
            addNotice(column, context.getString(R.string.wallet_export), context.getString(R.string.export_failed))
        } else {
            val qr = QrFrame(context, context.getString(R.string.export_qr))
            column.add(text(context, R.style.TextAppearance_Permafrost_Body, context.getString(R.string.export_hint)), above = R.dimen.space_2)
            column.add(qr, above = R.dimen.space_4, width = LinearLayout.LayoutParams.WRAP_CONTENT)
            column.add(text(context, R.style.TextAppearance_Permafrost_Caption, context.getString(R.string.export_descriptor)), above = R.dimen.space_6)
            column.add(text(context, R.style.TextAppearance_Permafrost_Mono, descriptor), above = R.dimen.space_1)
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also {
                it.launch { qr.show(withContext(Dispatchers.Default) { QRCodeUtils.generateQRCode(ur.uppercase()) }) }
            }
        }
        return page(context, topBar(context, context.getString(R.string.wallet_export), onBack), scrolling(column))
    }

    override fun onRemoved() {
        scope?.cancel()
        scope = null
    }
}
