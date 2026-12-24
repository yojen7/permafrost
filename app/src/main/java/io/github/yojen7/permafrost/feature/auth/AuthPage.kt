package io.github.yojen7.permafrost.feature.auth

import android.app.Activity
import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.TextView
import io.github.yojen7.permafrost.R
import io.github.yojen7.permafrost.core.run.Dispatch
import io.github.yojen7.permafrost.core.run.Scope
import io.github.yojen7.permafrost.core.storage.DeviceKeyFactory
import io.github.yojen7.permafrost.core.ui.views.SecureEditText
import io.github.yojen7.permafrost.core.ui.views.afterTextChanged
import io.github.yojen7.permafrost.core.ui.views.padForSystemBars

/*
 * What the screens shown while no session is open share: setup, unlock, key lost, unsupported.
 */

/**
 * The page of one of these screens: the logo, the name and the link to About ([onAbout]) over
 * [content], a layout, and the button in the footer. A debug build shows its fixed banner at the
 * top (DeviceKeyFactory in src/debug); a release build has no banner text, and nothing is drawn.
 */
internal fun authPage(context: Context, content: Int, onAbout: () -> Unit): View {
    val inflater = LayoutInflater.from(context)
    val page = inflater.inflate(R.layout.auth_page, null)
    DeviceKeyFactory.banner(context.applicationContext)?.let { banner ->
        page.findViewById<TextView>(R.id.auth_debug_banner).apply {
            text = banner
            visibility = View.VISIBLE
        }
    }
    inflater.inflate(content, page.findViewById(R.id.auth_column))
    page.findViewById<View>(R.id.auth_about).setOnClickListener { onAbout() }
    page.padForSystemBars()
    return page
}

/** Shows the view [id] of this page, or takes it out of it. */
internal fun View.show(id: Int, shown: Boolean) {
    findViewById<View>(id).visibility = if (shown) View.VISIBLE else View.GONE
}

/** The scope of a screen's own work, on the main thread; the screen cancels it as it is removed. */
internal fun screenScope() = Scope(Dispatch.mainImmediate)

/**
 * Calls [typed] after every change that leaves text in the field. A change that empties it does
 * not count: that is also what wiping the field looks like, and neither does what a wipe writes
 * over the text first.
 */
internal fun EditText.onTyped(typed: () -> Unit) = afterTextChanged {
    if (it.isNotEmpty() && (this as? SecureEditText)?.wiping != true) typed()
}

internal fun View.hideKeyboard() {
    windowInsetsController?.hide(WindowInsets.Type.ime())
}

/** Asks for the camera, when [model] says this is the time: the system's dialog, answered or not. */
internal fun Activity.askForCamera(model: AuthViewModel) {
    if (model.shouldAskForCamera(this)) requestPermissions(arrayOf(android.Manifest.permission.CAMERA), 0)
}
