package io.github.yojen7.permafrost.feature.settings

import android.content.Context
import android.os.SystemClock
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.BuildConfig
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.SECOND_TAP_MS
import io.github.yojen7.permafrost.core.util.KeepAwake
import io.github.yojen7.permafrost.data.repository.UserPreferencesRepository
import io.github.yojen7.permafrost.feature.wallet.details.add
import io.github.yojen7.permafrost.feature.wallet.details.column
import io.github.yojen7.permafrost.feature.wallet.details.page
import io.github.yojen7.permafrost.feature.wallet.details.scrolling
import io.github.yojen7.permafrost.feature.wallet.details.topBar
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/**
 * Settings: everything that is not the wallet in one card, and Delete wallet alone at the bottom.
 * The rows are the same in every session: they take no session and no wallet, so they can't show
 * which vault is open.
 *
 * Each row only says where it leads. Change password and Delete wallet need the open vault, so
 * whoever makes the screen opens them ([onChangePassword], [onDeleteWallet]); Keep screen on needs
 * only the preferences, and is opened here.
 */
class SettingsScreen(
    private val preferences: UserPreferencesRepository,
    private val dialogs: DialogRegistry,
    private val onBack: () -> Unit,
    private val onChangePassword: () -> Unit,
    private val onCalculateLastWord: () -> Unit,
    private val onDeleteWallet: () -> Unit,
    private val onAbout: () -> Unit,
) : Screen(Route.SETTINGS) {

    private var idleTime: TextView? = null
    private var choosing: KeepScreenOnDialog? = null
    private var shown = 0L

    override fun createView(context: Context): View {
        val rows = Card(context)
        rows.addRow(context.getString(R.string.change_password), onClick = onChangePassword)
        idleTime = rows.addRow(context.getString(R.string.keep_screen_on), value = "") { keepScreenOn(context) }
            .findViewById<TextView>(R.id.row_value)
        rows.addRow(context.getString(R.string.calculate_last_word), onClick = onCalculateLastWord)
        rows.addRow(context.getString(R.string.about), value = BuildConfig.VERSION_NAME, onClick = onAbout)
        val delete = Card(context)
        delete.addRow(context.getString(R.string.delete_wallet), danger = true) {
            // The last time of "Keep screen on" was in this place: the second of two quick taps on it is none here
            if (SystemClock.uptimeMillis() - shown >= SECOND_TAP_MS) onDeleteWallet()
        }

        val column = column(context)
        column.addView(rows)
        // Away from the others
        column.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
        column.add(delete)
        return page(context, topBar(context, context.getString(R.string.settings), onBack), scrolling(column))
    }

    /** The time chosen is stored at once, and the row says it as the sheet closes. */
    private fun keepScreenOn(context: Context) {
        // A second quick tap on the row opens no second sheet
        if (choosing?.isShowing == true) return
        choosing = KeepScreenOnDialog(context, dialogs, preferences.keepAwakeMinutes.value) { minutes ->
            preferences.setKeepAwakeMinutes(minutes)
            onShow()
        }.also { it.show() }
    }

    override fun onShow() {
        shown = SystemClock.uptimeMillis()
        idleTime?.text = KeepAwake.label(preferences.keepAwakeMinutes.value)
    }

    override fun onRemoved() {
        idleTime = null
    }
}
