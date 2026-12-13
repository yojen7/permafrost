package com.gorunjinian.metrovault.feature.settings

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.gorunjinian.metrovault.BuildConfig
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.ui.views.Card
import com.gorunjinian.metrovault.core.ui.views.TopBar
import com.gorunjinian.metrovault.core.ui.views.padForSystemBars
import com.gorunjinian.metrovault.core.util.KeepAwake
import com.gorunjinian.metrovault.data.repository.UserPreferencesRepository
import com.gorunjinian.metrovault.navigation.Route
import com.gorunjinian.metrovault.navigation.Screen

/**
 * Settings: one list of everything that is not the wallet, in groups. The rows are the same in
 * every session: they take no session and no wallet, so they can't show which vault is open.
 *
 * Each row only says where it leads; [onChangePassword], [onKeepScreenOn] and [onDeleteAllWallets]
 * are for the three that will be dialogs.
 */
class SettingsScreen(
    private val preferences: UserPreferencesRepository,
    private val onBack: () -> Unit,
    private val onChangePassword: () -> Unit,
    private val onKeepScreenOn: () -> Unit,
    private val onCalculateLastWord: () -> Unit,
    private val onDeleteAllWallets: () -> Unit,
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
            idleTime = addRow(context.getString(R.string.keep_screen_on), value = "", onClick = onKeepScreenOn)
                .findViewById<TextView>(R.id.row_value)
        }
        group(R.string.group_tools) {
            addRow(context.getString(R.string.calculate_last_word), onClick = onCalculateLastWord)
        }
        group(R.string.group_danger) {
            addRow(context.getString(R.string.delete_all_wallets), danger = true, onClick = onDeleteAllWallets)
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

    /** The idle time may have been changed on the way back here. */
    override fun onShow() {
        idleTime?.text = KeepAwake.label(preferences.keepAwakeMinutes.value)
    }

    override fun onRemoved() {
        idleTime = null
    }
}
