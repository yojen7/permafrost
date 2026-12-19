package io.github.yojen7.permafrost.core.util

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.view.WindowManager

object SecurityUtils {

    /** FLAG_SECURE: no screenshots, screen recording or recents thumbnail. */
    fun disableScreenshots(activity: Activity) {
        activity.window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
    }

    /**
     * Clears the clipboard. Permafrost never copies anything, but a secret pasted into one of its
     * fields (a mnemonic, say) is dropped from the clipboard when the app leaves the foreground.
     */
    fun clearClipboard(context: Context) {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.clearPrimaryClip()
        } catch (e: Exception) {
        }
    }
}
