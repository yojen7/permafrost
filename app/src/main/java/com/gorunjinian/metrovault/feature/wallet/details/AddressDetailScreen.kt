package com.gorunjinian.metrovault.feature.wallet.details

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.qr.QRCodeUtils
import com.gorunjinian.metrovault.data.model.BitcoinAddress
import com.gorunjinian.metrovault.navigation.Route
import com.gorunjinian.metrovault.navigation.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One address of the open account: its QR code (a `bitcoin:` URI, drawn off the main thread), the
 * address in monospace, and its full path.
 *
 * @param accountPath the path of the account the address is in, such as `m/84'/0'/0'`
 */
class AddressDetailScreen(
    private val address: BitcoinAddress,
    private val accountPath: String,
    private val onBack: () -> Unit,
) : Screen(Route.ADDRESS_DETAIL) {

    private var scope: CoroutineScope? = null

    override fun createView(context: Context): View {
        val title = context.getString(
            if (address.isChange) R.string.address_change_title else R.string.address_receive_title, address.index
        )
        val qr = QrFrame(context, context.getString(R.string.address_qr))
        val column = column(context)
        column.add(qr, above = R.dimen.space_2, width = LinearLayout.LayoutParams.WRAP_CONTENT)
        column.add(text(context, R.style.TextAppearance_Permafrost_Mono, address.address).apply { gravity = Gravity.CENTER }, above = R.dimen.space_6)
        column.add(text(context, R.style.TextAppearance_Permafrost_Caption, context.getString(R.string.wallet_path)).apply { gravity = Gravity.CENTER }, above = R.dimen.space_6)
        column.add(
            text(context, R.style.TextAppearance_Permafrost_Mono, "$accountPath/${if (address.isChange) 1 else 0}/${address.index}")
                .apply { gravity = Gravity.CENTER },
            above = R.dimen.space_1
        )
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also {
            it.launch { qr.show(withContext(Dispatchers.Default) { QRCodeUtils.generateAddressQRCode(address.address) }) }
        }
        return page(context, topBar(context, title, onBack), scrolling(column))
    }

    override fun onRemoved() {
        scope?.cancel()
        scope = null
    }
}
