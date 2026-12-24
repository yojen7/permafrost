package io.github.yojen7.permafrost.feature.wallet.details

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Job
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.run.withContext
import io.github.yojen7.permafrost.core.ui.views.AddressPlace
import io.github.yojen7.permafrost.core.ui.views.AddressView
import io.github.yojen7.permafrost.core.ui.views.SegmentedControl
import io.github.yojen7.permafrost.data.model.BitcoinAddress
import io.github.yojen7.permafrost.domain.Wallet
import io.github.yojen7.permafrost.signer.SINGLE_SIG_ADDRESS_GAP
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/** Addresses loaded per "Show 20 more". */
internal const val ADDRESS_BATCH = 20

/**
 * How many addresses "Show 20 more" adds to a branch that shows [loaded]: a batch, less at the
 * end, and none once the list has reached the bound. The list ends where the review starts
 * refusing to pay the wallet (`AddressIndexBound`, index 2,000), so it never offers an address
 * the app would refuse.
 */
internal fun nextAddressCount(loaded: Int): Int =
    minOf(ADDRESS_BATCH, SINGLE_SIG_ADDRESS_GAP - loaded).coerceAtLeast(0)

/**
 * The open account's addresses: its receive branch or its change branch, twenty at first and
 * twenty more for each "Show 20 more", as one card. Each row is the index and the whole address, in
 * monospace; tapping one opens it.
 *
 * The screen keeps its view while an address covers it, so the branch and the place in the list
 * are there on the way back.
 */
class AddressesScreen(
    private val wallet: Wallet,
    private val onBack: () -> Unit,
    private val onAddress: (BitcoinAddress) -> Unit,
) : Screen(Route.ADDRESSES) {

    // Receive (0) and change (1), each as far as it has been loaded
    private val branches = listOf(ArrayList<BitcoinAddress>(), ArrayList<BitcoinAddress>())
    private var branch = 0
    private var scope: Scope? = null
    private var loading: Job? = null
    private lateinit var more: Button

    private val adapter = object : BaseAdapter() {
        override fun getCount() = branches[branch].size
        override fun getItem(position: Int) = branches[branch][position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? LinearLayout ?: row(parent.context)
            val address = getItem(position)
            (row.getChildAt(0) as TextView).text = parent.context.getString(R.string.addresses_index, "%,d".format(java.util.Locale.US, address.index))
            (row.getChildAt(1) as AddressView).showAddress(address.address, AddressPlace.LIST)
            row.outlineProvider = CardCorners(first = position == 0, last = position == count - 1)
            return row
        }
    }

    private fun row(context: Context) = LinearLayout(context, null, 0, R.style.Widget_Permafrost_Row).apply {
        clipToOutline = true
        // Wider than its column when a large font and "#1,999" need it, never on two lines
        val index = text(context, R.style.TextAppearance_Permafrost_Caption).apply {
            minWidth = resources.getDimensionPixelSize(R.dimen.touch_min)
            setPadding(0, 0, resources.getDimensionPixelSize(R.dimen.space_2), 0)
        }
        addView(index)
        addView(AddressView(context))
    }

    override fun createView(context: Context): View {
        scope = Scope(Dispatch.mainImmediate)
        val margin = context.resources.getDimensionPixelSize(R.dimen.screen_margin)
        val gap = context.resources.getDimensionPixelSize(R.dimen.space_2)
        val list = ListView(context).apply {
            divider = context.getDrawable(R.drawable.divider)
            dividerHeight = divider!!.intrinsicHeight
            setFooterDividersEnabled(false)
            // Each row shows its own pressed state
            selector = ColorDrawable(Color.TRANSPARENT)
            setPadding(margin, gap, margin, margin)
            clipToPadding = false
            scrollBarStyle = View.SCROLLBARS_OUTSIDE_OVERLAY
        }
        more = Button(context, null, 0, R.style.Widget_Permafrost_Button_Text).apply {
            setText(R.string.addresses_more)
            setOnClickListener { loadMore() }
        }
        // In a frame, so that the footer takes no room while the button is gone
        list.addFooterView(FrameLayout(context).apply {
            addView(more, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
        }, null, false)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> branches[branch].getOrNull(position)?.let(onAddress) }

        val tabs = SegmentedControl(context).apply {
            setOptions(listOf(context.getString(R.string.addresses_receive), context.getString(R.string.addresses_change)))
            onSelect = { index ->
                branch = index
                adapter.notifyDataSetChanged()
                list.setSelection(0)
                loadFirst()
            }
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(tabs, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(margin, 0, margin, 0)
            })
            // The list has no use history, so the screen says so
            addView(
                text(context, R.style.TextAppearance_Permafrost_Small, context.getString(R.string.addresses_reuse_note)),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(margin, gap, margin, gap)
                },
            )
            addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        loadFirst()
        val bar = topBar(context, context.getString(R.string.wallet_addresses), onBack)
        bar.label = accountInUse(context, wallet)
        return page(context, bar, content)
    }

    /** The first batch of the branch on display, when it has none yet. */
    private fun loadFirst() {
        showMore()
        if (branches[branch].isEmpty()) loadMore()
    }

    /** Derives the next batch of the branch on display, off the main thread. One batch at a time. */
    private fun loadMore() {
        val scope = scope ?: return
        if (loading?.isActive == true) return
        val isChange = branch == 1
        val into = branches[branch]
        val count = nextAddressCount(into.size)
        if (count == 0) return
        loading = scope.launch {
            more.isEnabled = false
            val next = withContext(Dispatch.background) { wallet.generateAddresses(count, offset = into.size, isChange = isChange) }
            loading = null
            if (next.isNullOrEmpty()) {
                // No wallet is open any more: nothing to show, and nothing to ask again
                showMore()
                return@launch
            }
            into += next
            adapter.notifyDataSetChanged()
            // The other branch may have been chosen meanwhile, and be empty still
            loadFirst()
        }
    }

    /** "Show 20 more" is there while the branch on display has addresses and more to come. */
    private fun showMore() {
        val loaded = branches[branch].size
        more.visibility = if (loaded > 0 && nextAddressCount(loaded) > 0) View.VISIBLE else View.GONE
        more.isEnabled = loading?.isActive != true
    }

    override fun onRemoved() {
        scope?.cancel()
        scope = null
    }
}

/** Rounds a list's [first] row at the top and its [last] one at the bottom, so that the rows are one card. */
private class CardCorners(private val first: Boolean, private val last: Boolean) : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) {
        val radius = view.resources.getDimensionPixelSize(R.dimen.radius_card)
        // A corner that is not to show is beyond the row
        outline.setRoundRect(0, if (first) 0 else -radius, view.width, view.height + if (last) 0 else radius, radius.toFloat())
    }
}
