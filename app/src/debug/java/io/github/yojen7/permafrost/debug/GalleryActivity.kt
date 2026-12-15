package io.github.yojen7.permafrost.debug

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.ui.views.Card
import io.github.yojen7.permafrost.core.ui.views.SecureDialog
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.SecureInputKind
import io.github.yojen7.permafrost.core.ui.views.SegmentedControl
import io.github.yojen7.permafrost.core.ui.views.TopBar
import io.github.yojen7.permafrost.core.ui.views.addNotice
import io.github.yojen7.permafrost.core.ui.views.padForSystemBars
import io.github.yojen7.permafrost.navigation.Route
import io.github.yojen7.permafrost.navigation.Screen
import io.github.yojen7.permafrost.navigation.ScreenStack

/**
 * Debug builds only: every shared component of the Views port on one screen, on a screen stack of
 * its own, as a working example of each and something to photograph. A plain framework activity,
 * as MainActivity will be. It reads and stores nothing. The lock in the top bar closes the stack's
 * session gate, and so does leaving the app, as in MainActivity.
 */
class GalleryActivity : Activity() {

    private var sessionActive = true
    private lateinit var stack: ScreenStack
    private val onBack = OnBackInvokedCallback { stack.back() }
    private var handlingBack = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val container = FrameLayout(this)
        setContentView(container)
        stack = ScreenStack(sessionActive = { sessionActive }) { screen ->
            container.removeAllViews()
            // With nothing left by the gate, start again as the app does at Unlock
            if (screen == null) container.post { sessionActive = true; stack.resetTo(Gallery()) }
            else container.addView(screen.view(this))
            container.requestApplyInsets()
            val handle = stack.depth > 1
            if (handle != handlingBack) {
                handlingBack = handle
                if (handle) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, onBack)
                else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(onBack)
            }
        }
        stack.resetTo(Gallery())
    }

    /** As MainActivity: leaving the app ends the session, before this returns. */
    override fun onPause() {
        super.onPause()
        endSession()
    }

    private fun endSession() {
        sessionActive = false
        stack.endSession()
    }

    private fun page(context: Context, title: String, onBack: (() -> Unit)?, fill: LinearLayout.() -> Unit): View {
        val margin = context.resources.getDimensionPixelSize(R.dimen.screen_margin)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margin, 0, margin, margin)
            fill()
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TopBar(context).also {
                it.title = title
                it.onBack = onBack
                it.addAction(R.drawable.ic_lock, "End session") { endSession() }
            })
            addView(ScrollView(context).apply { addView(column) })
            padForSystemBars()
        }
    }

    private fun LinearLayout.add(view: View, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT, width: Int = ViewGroup.LayoutParams.MATCH_PARENT) {
        addView(view, LinearLayout.LayoutParams(width, height).apply {
            topMargin = resources.getDimensionPixelSize(R.dimen.space_3)
        })
    }

    private fun LinearLayout.text(text: String, appearance: Int) =
        add(TextView(context).apply { this.text = text; setTextAppearance(appearance) })

    private fun LinearLayout.button(label: String, style: Int = 0, enabled: Boolean = true, onClick: () -> Unit = {}) =
        add(Button(context, null, if (style == 0) android.R.attr.buttonStyle else 0, style).apply {
            text = label
            isEnabled = enabled
            setOnClickListener { onClick() }
        })

    private inner class Gallery : Screen(Route.HOME) {
        override fun createView(context: Context): View = page(context, "Components", onBack = null) {
            text("Heading", R.style.TextAppearance_Permafrost_Heading)
            text("Body text, and under it the small line and a caption.", R.style.TextAppearance_Permafrost_Body)
            text("Small supporting line", R.style.TextAppearance_Permafrost_Small)
            text("CAPTION", R.style.TextAppearance_Permafrost_Caption)
            text("tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx", R.style.TextAppearance_Permafrost_Mono)
            text("73C5DA0A", R.style.TextAppearance_Permafrost_MonoStrong)

            add(Card(context).apply {
                addRow("Addresses", subtitle = "Receive and change", onClick = { stack.push(Second()) })
                addRow("Keep screen on", value = "5 minutes", onClick = {})
                addRow("Fingerprint", value = "73C5DA0A")
                addRow("Delete wallet", danger = true, onClick = { confirmDelete(context) })
            })

            addNotice(this, "Not signed", "This transaction spends a coin that is not this wallet's.")
                .let { (it.layoutParams as LinearLayout.LayoutParams).topMargin = resources.getDimensionPixelSize(R.dimen.space_3) }

            add(SegmentedControl(context).apply {
                setOptions(listOf("Receive", "Change"))
                onSelect = { index -> contentDescription = "Segment $index" }
            })

            add(TextView(context, null, 0, R.style.Widget_Permafrost_Badge).apply { text = "Change #57" },
                width = ViewGroup.LayoutParams.WRAP_CONTENT)

            add(SecureEditText(context).apply { hint = "Password"; revealable = true })
            add(SecureEditText(context).apply { hint = "Passphrase"; kind = SecureInputKind.PASSPHRASE; revealable = true })
            add(SecureEditText(context).apply { hint = "Account number"; kind = SecureInputKind.NUMBER })
            add(SecureEditText(context).apply {
                hint = "Field with an error"
                setBackgroundResource(R.drawable.bg_field_error)
            })
            text("The passwords don't match.", R.style.TextAppearance_Permafrost_Error)

            button("Primary")
            button("Primary, disabled", enabled = false)
            button("Secondary", R.style.Widget_Permafrost_Button_Secondary)
            button("Danger", R.style.Widget_Permafrost_Button_Danger)
            button("Open dialog", R.style.Widget_Permafrost_Button_Text) { confirmDelete(context) }
            button("Text, danger", R.style.Widget_Permafrost_Button_Text_Danger)

            add(Switch(context).apply { text = "A switch"; isChecked = true; setTextAppearance(R.style.TextAppearance_Permafrost_Body) })
            add(ProgressBar(context), width = ViewGroup.LayoutParams.WRAP_CONTENT)
            add(ProgressBar(context, null, 0, R.style.Widget_Permafrost_Progress_Horizontal).apply { progress = 40 })
        }
    }

    private inner class Second : Screen(Route.ADDRESSES) {
        override fun createView(context: Context): View = page(context, "Second screen", onBack = { stack.pop() }) {
            text("Back, or the arrow, returns to the components as they were left.", R.style.TextAppearance_Permafrost_Body)
            button("Open dialog", R.style.Widget_Permafrost_Button_Secondary) { confirmDelete(context) }
        }
    }

    private fun confirmDelete(context: Context) {
        SecureDialog(context, stack.dialogs).apply {
            setTitle("Delete wallet?")
            setMessage("Type the password to delete the wallet from this device.")
            setBody(SecureEditText(context).apply { hint = "Password" })
            setNegative()
            setPositive("Delete", danger = true) { dismiss() }
            show()
        }
    }
}
