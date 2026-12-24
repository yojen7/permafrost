package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.qr.QRCodeGenerator
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.ui.views.AddressPlace
import io.github.yojen7.permafrost.core.ui.views.AddressView
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.data.model.BitcoinAddress
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/**
 * One address of the open account: its QR code (a `bitcoin:` URI, drawn off the main thread), the
 * address in monospace, and its full path.
 *
 * @param accountPath the path of the account the address is in, such as `m/84'/0'/0'`
 */
class AddressDetailScreen(
    private val wallet: Wallet,
    private val address: BitcoinAddress,
    private val accountPath: String,
    private val onBack: () -> Unit,
) : Screen(Route.ADDRESS_DETAIL) {

    private var scope: Scope? = null

    override fun createView(context: Context): View {
        val title = context.getString(
            if (address.isChange) R.string.address_change_title else R.string.address_receive_title, "%,d".format(java.util.Locale.US, address.index)
        )
        val qr = QrFrame(context, context.getString(R.string.address_qr))
        val column = column(context)
        column.add(qr, above = null, width = LinearLayout.LayoutParams.WRAP_CONTENT)
        column.add(Card(context).apply {
            addView(AddressView(context, null, R.style.Widget_Permafrost_Paragraph).apply { showAddress(address.address, AddressPlace.PAGE) })
            addFact(
                context.getString(R.string.wallet_path), "$accountPath/${if (address.isChange) 1 else 0}/${address.index}",
                R.style.TextAppearance_Permafrost_MonoStrong,
            )
        }, above = R.dimen.space_4)
        if (!address.isChange) column.add(text(context, R.style.TextAppearance_Permafrost_Small, context.getString(R.string.address_compare)))
        scope = Scope(Dispatch.mainImmediate).also {
            it.launch { qr.show(withContext(Dispatch.background) { QRCodeGenerator.generateAddressQRCode(address.address) }) }
        }
        val bar = topBar(context, title, onBack)
        bar.label = accountInUse(context, wallet)
        return page(context, bar, scrolling(column))
    }

    override fun onRemoved() {
        scope?.cancel()
        scope = null
    }
}
