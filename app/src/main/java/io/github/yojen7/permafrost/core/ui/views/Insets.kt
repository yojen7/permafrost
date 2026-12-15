package io.github.yojen7.permafrost.core.ui.views

import android.view.View
import android.view.WindowInsets

/**
 * Keeps [this], the root view of a screen, clear of the system bars, the display cutout and the
 * keyboard: their insets are added to the padding the view has now. Every screen root calls it,
 * since the window always runs edge to edge; the black behind the bars is the window's own.
 */
fun View.padForSystemBars() {
    val left = paddingLeft
    val top = paddingTop
    val right = paddingRight
    val bottom = paddingBottom
    setOnApplyWindowInsetsListener { view, insets ->
        val bars = insets.getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()
        )
        view.setPadding(left + bars.left, top + bars.top, right + bars.right, bottom + bars.bottom)
        WindowInsets.CONSUMED
    }
}
