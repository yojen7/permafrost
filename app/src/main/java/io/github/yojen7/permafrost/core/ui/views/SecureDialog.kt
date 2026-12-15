package io.github.yojen7.permafrost.core.ui.views

import android.app.Dialog
import android.content.Context
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R

/**
 * The base of every dialog in the app. A dialog's window does not inherit the activity's flags, so
 * each one sets FLAG_SECURE and hides overlays itself; it registers with [registry] while it shows,
 * and wipes its secret fields as it goes, however it goes.
 *
 * The content is the dialog style of the theme: a title, a message, an optional view (fields, a
 * progress ring), and text buttons at the end, Cancel before the action.
 */
open class SecureDialog(context: Context, private val registry: DialogRegistry) :
    Dialog(context, R.style.Theme_Permafrost_Dialog), DialogRegistry.Entry {

    init {
        window!!.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window!!.setHideOverlayWindows(true)
        setContentView(R.layout.dialog_secure)
    }

    private val titleView: TextView = findViewById(R.id.dialog_title)
    private val messageView: TextView = findViewById(R.id.dialog_message)
    private val contentFrame: FrameLayout = findViewById(R.id.dialog_content)

    /** The action button (end) and the Cancel button before it; each is gone until it is set. */
    val positive: Button = findViewById(R.id.dialog_positive)
    val negative: Button = findViewById(R.id.dialog_negative)

    override fun setTitle(title: CharSequence?) = setOrHide(titleView, title)

    fun setMessage(message: CharSequence?) = setOrHide(messageView, message)

    /** A view between the message and the buttons. */
    fun setBody(view: View) {
        contentFrame.removeAllViews()
        contentFrame.addView(view)
        contentFrame.visibility = View.VISIBLE
    }

    /** Sets the action button; [danger] colours it for the confirm of a destructive step. */
    fun setPositive(label: CharSequence, danger: Boolean = false, onClick: () -> Unit) {
        positive.setTextColor(context.getColorStateList(if (danger) R.color.text_button_danger else R.color.text_button))
        button(positive, label, onClick)
    }

    /** Sets the Cancel button, which dismisses the dialog after [onClick]. */
    fun setNegative(label: CharSequence = "Cancel", onClick: () -> Unit = {}) =
        button(negative, label) { onClick(); dismiss() }

    private fun button(button: Button, label: CharSequence, onClick: () -> Unit) {
        setOrHide(button, label)
        button.setOnClickListener { onClick() }
    }

    private fun setOrHide(view: TextView, text: CharSequence?) {
        view.text = text
        view.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    override fun onStart() {
        super.onStart()
        registry.add(this)
    }

    override fun onStop() {
        registry.remove(this)
        SecureEditText.wipeAll(window?.decorView)
        super.onStop()
    }

    /** Dialog.dismiss removes the window before it returns when called on the main thread. */
    override fun dismissNow() = dismiss()
}
