package io.github.yojen7.permafrost.feature.settings

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.yojen7.permafrost.BuildConfig
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.DialogRegistry
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.padForSystemBars
import io.github.yojen7.permafrost.core.util.KeepAwake
import io.github.yojen7.permafrost.data.repository.UserPreferencesRepository
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen

/**
 * Settings: one list of everything that is not the wallet, in groups. The rows are the same in
 * every session: they take no session and no wallet, so they can't show which vault is open.
 *
 * Each row only says where it leads. Change password and Delete wallet are dialogs that need the
 * open vault, so whoever makes the screen opens them ([onChangePassword], [onDeleteWallet]); Keep
 * screen on needs only the preferences, and is opened here.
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

    override fun createView(context: Context): View {
        val margin = context.resources.getDimensionPixelSize(R.dimen.screen_margin)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margin, 0, margin, margin)
        }
        fun group(title: Int, rows: Card.() -> Unit) {
            column.addView(TextView(context).apply {
                setText(title)
                setTextAppearance(R.style.TextAppearance_Permafrost_Caption)
                val gap = resources.getDimensionPixelSize(R.dimen.space_2)
                setPadding(0, 2 * gap, 0, gap)
            })
            column.addView(Card(context).apply(rows))
        }
        group(R.string.group_security) {
            addRow(context.getString(R.string.change_password), onClick = onChangePassword)
            idleTime = addRow(context.getString(R.string.keep_screen_on), value = "") { keepScreenOn(context) }
                .findViewById<TextView>(R.id.row_value)
        }
        group(R.string.group_tools) {
            addRow(context.getString(R.string.calculate_last_word), onClick = onCalculateLastWord)
        }
        group(R.string.group_danger) {
            addRow(context.getString(R.string.delete_wallet), danger = true, onClick = onDeleteWallet)
        }
        group(R.string.group_about) {
            addRow(context.getString(R.string.about), value = BuildConfig.VERSION_NAME, onClick = onAbout)
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TopBar(context).also {
                it.title = context.getString(R.string.settings)
                it.onBack = onBack
            })
            addView(ScrollView(context).apply { addView(column) })
            padForSystemBars()
        }
    }

    /** The time chosen is stored at once, and the row says it as the dialog closes. */
    private fun keepScreenOn(context: Context) = KeepScreenOnDialog(context, dialogs, preferences.keepAwakeMinutes.value) { minutes ->
        preferences.setKeepAwakeMinutes(minutes)
        onShow()
    }.show()

    override fun onShow() {
        idleTime?.text = KeepAwake.label(preferences.keepAwakeMinutes.value)
    }

    override fun onRemoved() {
        idleTime = null
    }
}
