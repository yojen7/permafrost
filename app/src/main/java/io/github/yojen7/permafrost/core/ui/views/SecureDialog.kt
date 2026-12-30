package io.github.yojen7.permafrost.core.ui.views

import android.app.Dialog
import android.content.Context
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Scope

/** For so long after a button has come up where another was, a touch there is a second quick tap on the other. */
internal const val SECOND_TAP_MS = 500L

/**
 * The base of every dialog in the app: a sheet at the bottom of the screen, or on the keyboard. A
 * dialog's window does not inherit the activity's flags, so each one sets FLAG_SECURE and hides
 * overlays itself; it registers with [registry] while it shows, and as it goes, however it goes, it
 * ends its work ([scope]) and wipes its secret fields.
 */
open class SecureDialog(context: Context, private val registry: DialogRegistry) :
    Dialog(context, R.style.Theme_Permafrost_Dialog), DialogRegistry.Entry {

    init {
        window!!.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window!!.setHideOverlayWindows(true)
        setContentView(R.layout.dialog_secure)
        window!!.setLayout(MATCH_PARENT, WRAP_CONTENT)
        window!!.setGravity(Gravity.BOTTOM)
        // A dialog that opens as another closes can be left behind the keyboard. Setting the
        // attributes again has the system place it anew
        window!!.decorView.setOnApplyWindowInsetsListener { view, insets ->
            if (insets.getInsets(WindowInsets.Type.ime()).bottom > 0) window!!.attributes = window!!.attributes
            view.onApplyWindowInsets(insets)
        }
    }

    /** The dialog's work, on the main thread. */
    protected val scope = Scope(Dispatch.mainImmediate)

    private val titleView: TextView = findViewById(R.id.dialog_title)
    private val messageView: TextView = findViewById(R.id.dialog_message)
    private val contentFrame: FrameLayout = findViewById(R.id.dialog_content)

    /** The action button and the Cancel button before it; each is gone until it is set. */
    val positive: Button = findViewById(R.id.dialog_positive)
    val negative: Button = findViewById(R.id.dialog_negative)

    override fun setTitle(title: CharSequence?) = setOrHide(titleView, title)

    fun setMessage(message: CharSequence?) = setOrHide(messageView, message)

    /**
     * A view between the message and the buttons. Made with [getContext], the sheet's own, it has
     * the colours that a field and a grey button have on a sheet; the screen's context has the page's.
     */
    fun setBody(view: View) {
        contentFrame.removeAllViews()
        contentFrame.addView(view)
        contentFrame.visibility = View.VISIBLE
    }

    /** Sets the action button; [danger] makes it red, for a step that deletes or removes something. */
    fun setPositive(label: CharSequence, danger: Boolean = false, onClick: () -> Unit) {
        positive.setLook(if (danger) R.style.Widget_Permafrost_Button_Danger else R.style.Widget_Permafrost_Button_Primary)
        button(positive, label, onClick)
    }

    /** Sets the button before the action, "Cancel", which dismisses the dialog after [onClick]. */
    fun setNegative(label: CharSequence = context.getString(R.string.cancel), onClick: () -> Unit = {}) =
        button(negative, label) { onClick(); dismiss() }

    private fun button(button: Button, label: CharSequence, onClick: () -> Unit) {
        setOrHide(button, label)
        button.setOnClickListener { onClick() }
    }

    private fun setOrHide(view: TextView, text: CharSequence?) {
        view.text = text
        view.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    /** While what the dialog asked for is saved: its buttons take no tap, and it can't be closed. */
    protected var saving = false
        set(value) {
            field = value
            positive.isEnabled = !value
            negative.isEnabled = !value
            setCancelable(!value)
        }

    // Touches that began before it do nothing
    private var quietUntil = 0L

    /** To call as a button that adds or removes something comes up near one just tapped: a second quick tap does nothing. */
    protected fun ignoreSecondTap() {
        quietUntil = SystemClock.uptimeMillis() + SECOND_TAP_MS
    }

    override fun dispatchTouchEvent(event: MotionEvent) = event.downTime < quietUntil || super.dispatchTouchEvent(event)

    override fun onStart() {
        super.onStart()
        registry.add(this)
    }

    override fun onStop() {
        // Before the fields are wiped: no work sees them empty
        scope.cancel()
        registry.remove(this)
        SecureEditText.wipeAll(window?.decorView)
        super.onStop()
    }

    /** Dialog.dismiss removes the window before it returns when called on the main thread. */
    override fun dismissNow() = dismiss()
}
