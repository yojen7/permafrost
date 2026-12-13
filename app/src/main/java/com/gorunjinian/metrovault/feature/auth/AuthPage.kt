package com.gorunjinian.metrovault.feature.auth

import android.app.Activity
import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.TextView
import com.gorunjinian.metrovault.R
import com.gorunjinian.metrovault.core.storage.DeviceKeyFactory
import com.gorunjinian.metrovault.core.ui.views.SecureEditText
import com.gorunjinian.metrovault.core.ui.views.padForSystemBars
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/*
 * What the screens shown while no session is open share: setup, unlock, key lost, unsupported.
 */

/**
 * The page of one of these screens: the logo and the name over [content], a layout. A debug build
 * shows its fixed banner at the top (DeviceKeyFactory in src/debug); a release build has no banner
 * text, and nothing is drawn.
 */
internal fun authPage(context: Context, content: Int): View {
    val inflater = LayoutInflater.from(context)
    val page = inflater.inflate(R.layout.auth_page, null)
    DeviceKeyFactory.banner(context.applicationContext)?.let { banner ->
        page.findViewById<TextView>(R.id.auth_debug_banner).apply {
            text = banner
            visibility = View.VISIBLE
        }
    }
    inflater.inflate(content, page.findViewById(R.id.auth_column))
    page.padForSystemBars()
    return page
}

/** The scope of a screen's own work, on the main thread; the screen cancels it as it is removed. */
internal fun screenScope() = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/** Shows [message] in this view, or hides the view when there is none. */
internal fun TextView.showMessage(message: String) {
    text = message
    visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
}

/**
 * Calls [typed] after every change that leaves text in the field. A change that empties it does
 * not count: that is also what wiping the field looks like, and neither does what a wipe writes
 * over the text first.
 */
internal fun EditText.onTyped(typed: () -> Unit) = addTextChangedListener(object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
    override fun afterTextChanged(s: Editable) {
        if (s.isNotEmpty() && (this@onTyped as? SecureEditText)?.wiping != true) typed()
    }
})

/**
 * Calls [done] for the field's keyboard action, and for Enter on a hardware keyboard (which comes
 * here with its key event, once going down and once coming up).
 */
internal fun EditText.onDone(done: () -> Unit) = setOnEditorActionListener { _, _, event ->
    if (event == null || event.action == KeyEvent.ACTION_DOWN) done()
    true
}

internal fun View.hideKeyboard() {
    windowInsetsController?.hide(WindowInsets.Type.ime())
}

/** Asks for the camera, when [model] says this is the time: the system's dialog, answered or not. */
internal fun Activity.askForCamera(model: AuthViewModel) {
    if (model.shouldAskForCamera(this)) requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 0)
}
