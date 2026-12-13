package com.gorunjinian.metrovault.core.ui.views

/**
 * The dialogs on display, so that the session gate can take every one of them down at once
 * ([dismissAll], from ScreenStack.endSession). A framework dialog is a window of its own: removing
 * the screen under it does not remove it.
 */
class DialogRegistry {
    /** What the registry needs of a dialog; [SecureDialog] is the one implementation in the app. */
    fun interface Entry {
        /** Takes the dialog off the screen before returning, and wipes what was typed into it. */
        fun dismissNow()
    }

    private val open = LinkedHashSet<Entry>()

    val size: Int get() = open.size

    fun add(entry: Entry) {
        open += entry
    }

    fun remove(entry: Entry) {
        open -= entry
    }

    /** Dismisses every open dialog, synchronously. A dialog that opens another while going is caught too. */
    fun dismissAll() {
        while (true) {
            val entry = open.firstOrNull() ?: return
            open -= entry
            entry.dismissNow()
        }
    }
}
