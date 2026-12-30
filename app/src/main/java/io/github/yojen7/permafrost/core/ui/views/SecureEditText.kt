package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.graphics.Rect
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.NoCopySpan
import android.text.TextUtils
import android.text.method.PasswordTransformationMethod
import android.util.AttributeSet
import android.view.ActionMode
import android.view.ContentInfo
import android.view.DragEvent
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.textclassifier.TextClassifier
import android.widget.EditText
import io.github.yojen7.permafrost.R

/**
 * What a secret field tells the keyboard: no learning, no suggestions, no autocorrect, and no
 * full-screen editor (the keyboard's own window, which this app's FLAG_SECURE does not cover).
 * Kept apart from the view so the flags can be tested without one.
 */
object SecureInput {
    const val IME_OPTIONS = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
        EditorInfo.IME_FLAG_NO_EXTRACT_UI or
        EditorInfo.IME_FLAG_NO_FULLSCREEN

    /** The input type of a [number] field, or of a secret one, its text shown ([revealed]) or masked. */
    fun inputType(number: Boolean, revealed: Boolean): Int =
        if (number) InputType.TYPE_CLASS_NUMBER
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            if (revealed) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            else InputType.TYPE_TEXT_VARIATION_PASSWORD

    /**
     * Whether a field accepts pasted, dropped, or accessibility-injected text: a [number] field
     * does, a password or a passphrase never.
     *
     * Known limit: the input method's `commitText` is not filtered, because the keyboard already
     * sees every keystroke and rejecting multi-character commits would break composing input
     * methods. A keyboard's own clipboard suggestions therefore cannot be told apart from typing.
     */
    fun allowsPaste(number: Boolean): Boolean = number

    /** Whether a [number] field, or a secret one, accepts the context menu item [id]. */
    fun allowsContextMenuItem(number: Boolean, id: Int): Boolean =
        allowsPaste(number) && (id == android.R.id.paste || id == android.R.id.pasteAsPlainText)

    /**
     * Whether a [number] field, or a secret one, accepts accessibility [action]: refuses
     * `ACTION_PASTE` and `ACTION_SET_TEXT` on passwords and passphrases.
     */
    fun allowsAccessibilityAction(number: Boolean, action: Int): Boolean =
        allowsPaste(number) ||
            (action != AccessibilityNodeInfo.ACTION_PASTE && action != AccessibilityNodeInfo.ACTION_SET_TEXT)

    /** [imeOptions] of the field (its action, say) with the secret-field flags added. */
    fun imeOptions(imeOptions: Int): Int = imeOptions or IME_OPTIONS
}

/**
 * The one text field for secrets: passwords, passphrases, and the numbers typed next to them.
 *
 * - The keyboard is told not to learn, suggest or correct, and not to open its full-screen editor
 *   ([SecureInput]).
 * - Autofill never sees the field, and its text is never written to the saved state.
 * - Nothing can be copied, cut, shared or dragged out of it, shown or not; paste, drop, and
 *   accessibility paste / set-text are refused in password and passphrase fields (allowed only in
 *   number fields). No undo history is kept (allowUndo is off in the style of every text field),
 *   and no text goes to the text classifier.
 * - Accessibility services that are not accessibility tools do not get the view.
 * - Masked text shows no last-typed character. A reveal control is there only when [revealable];
 *   the text is masked again when the field empties and on [wipe].
 *
 * The keyboard is not asked for when the screen turns: the activity is not recreated, and nothing
 * here requests it.
 *
 * Limit: [wipe] writes over the characters the Editable holds now, then empties it. It can't reach
 * what the Editable set aside earlier (a buffer it outgrew, characters moved aside by an edit in
 * the middle); those are left to the garbage collector.
 */
class SecureEditText @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    EditText(context, attrs) {

    /** An account number, in digits and never masked; otherwise a password or a passphrase. */
    var number: Boolean = false
        set(value) {
            field = value
            revealed = false
            refresh()
        }

    var revealable: Boolean = false
        set(value) {
            field = value
            refresh()
        }

    /**
     * A text too long for one line wraps, shown or not, and the field grows with it, up to
     * [MAX_LINES]; from there it scrolls inside. To the keyboard it is a field of one line all the
     * same: it has an action key, not Enter.
     */
    var wraps: Boolean = false
        set(value) {
            field = value
            refresh()
        }

    var revealed: Boolean = false
        private set

    init {
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        isSaveEnabled = false
        setAccessibilityDataSensitive(ACCESSIBILITY_DATA_SENSITIVE_YES)
        // Selected text is never handed to the system's text classifier, which is another process
        setTextClassifier(TextClassifier.NO_OP)
        imeOptions = imeOptions
        isSingleLine = true
        // No selection menu at all: it is where copy, cut, share and "process text" live
        customSelectionActionModeCallback = NoActionMode
        // A long press on selected text would start dragging it out of the app
        setOnLongClickListener { hasSelection() }
        refresh()
    }

    /** Whatever action the screen sets, the secret-field flags stay. */
    override fun setImeOptions(imeOptions: Int) = super.setImeOptions(SecureInput.imeOptions(imeOptions))

    /** Nothing gets through in password/passphrase fields; only paste-as-plain-text in number fields. */
    override fun onTextContextMenuItem(id: Int): Boolean =
        SecureInput.allowsContextMenuItem(number, id) &&
            super.onTextContextMenuItem(android.R.id.pasteAsPlainText)

    /** Drops clipboard, IME rich content, and drag-and-drop payloads in password and passphrase fields. */
    override fun onReceiveContent(payload: ContentInfo): ContentInfo? =
        if (SecureInput.allowsPaste(number)) super.onReceiveContent(payload) else null

    override fun onDragEvent(event: DragEvent): Boolean =
        SecureInput.allowsPaste(number) && super.onDragEvent(event)

    /** Shows the text, or masks it again. The cursor stays where it was. */
    fun reveal(show: Boolean) {
        if (show == revealed || number) return
        revealed = show
        refresh()
    }

    /** A copy of the text for the caller, who wipes it. */
    fun chars(): CharArray = CharArray(length()).also { TextUtils.getChars(text, 0, length(), it, 0) }

    /**
     * True while [wipe] writes over the text, and while the text is set anew only to be shown or
     * hidden: a change made then is not the user typing.
     */
    var wiping: Boolean = false
        private set

    /**
     * Empties the field and masks it again. The characters are first written over where they
     * lie, with as many of a filler, so that the buffer the field keeps does not go on holding
     * them once it is empty.
     */
    fun wipe() {
        if (length() > 0) {
            wiping = true
            try {
                text.overwrite()
            } finally {
                wiping = false
            }
        }
        text.clear()
        // setText starts a new text, which forgets what could be undone
        setText("")
        reveal(false)
    }

    private fun Editable.overwrite() {
        replace(0, length, FILLER.toString().repeat(length))
    }

    /**
     * A change of the input type or the transformation has the framework copy the text into a new
     * Editable. The one it leaves behind is written over, once nothing listens to it any more.
     */
    private inline fun leavingNoCopy(change: () -> Unit) {
        val left = text
        val wasWiping = wiping
        wiping = true
        try {
            change()
        } finally {
            wiping = wasWiping
        }
        if (text === left || left.isEmpty()) return
        left.getSpans(0, left.length, NoCopySpan::class.java).forEach(left::removeSpan)
        left.overwrite()
    }

    override fun onTextChanged(text: CharSequence?, start: Int, before: Int, after: Int) {
        super.onTextChanged(text, start, before, after)
        if (text.isNullOrEmpty()) reveal(false)
    }

    private fun refresh() {
        val at = selectionEnd
        // For a password this also sets monospace, in which l and I differ once it is shown
        leavingNoCopy { inputType = SecureInput.inputType(number, revealed) }
        // No cursor insertion ("Paste") menu in password or passphrase fields
        customInsertionActionModeCallback = if (SecureInput.allowsPaste(number)) null else NoActionMode
        // Set after the input type, which installs the framework's password method: that one may
        // show the last typed character for a moment, and this one never does
        leavingNoCopy { transformationMethod = if (!number && !revealed) Dots else null }
        if (wraps) {
            // Also after the input type: one of a single line turns the wrapping off again
            setHorizontallyScrolling(false)
            maxLines = MAX_LINES
        }
        if (at >= 0) setSelection(minOf(at, length()))
        val eye = if (!revealable || number) 0
        else if (revealed) R.drawable.ic_visibility_off else R.drawable.ic_visibility
        setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, eye, 0)
        compoundDrawableTintList = context.getColorStateList(R.color.text_secondary)
    }

    /** Keeps the eye beside the first line: the framework draws it in the middle of the lines on display. */
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val eye = compoundDrawablesRelative[2] ?: return
        val up = (minOf(lineCount, maxLines) - 1) * lineHeight / 2
        eye.setBounds(0, -up, eye.intrinsicWidth, eye.intrinsicHeight - up)
    }

    private fun onEye(event: MotionEvent): Boolean {
        if (!revealable || number) return false
        val fromEnd = if (layoutDirection == LAYOUT_DIRECTION_RTL) event.x else width - event.x
        return fromEnd <= totalPaddingEnd
    }

    // Whether the touch began on the eye. All of it is then the eye's, or else the text's: a drag over
    // the text that ends on the eye shows nothing
    private var eyeTouched = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) eyeTouched = onEye(event)
        if (!eyeTouched) return super.onTouchEvent(event)
        if (event.action == MotionEvent.ACTION_UP && onEye(event)) reveal(!revealed)
        return true
    }

    // The reveal control for accessibility tools: an action of the field, named for what it does
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (revealable && !number) {
            info.addAction(
                AccessibilityNodeInfo.AccessibilityAction(
                    R.id.action_reveal, if (revealed) "Hide the text" else "Show the text"
                )
            )
        }
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        if (!SecureInput.allowsAccessibilityAction(number, action)) return false
        if (action != R.id.action_reveal) return super.performAccessibilityAction(action, arguments)
        reveal(!revealed)
        return true
    }

    private object NoActionMode : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu) = false
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem) = false
        override fun onDestroyActionMode(mode: ActionMode) {}
    }

    /**
     * Every character drawn as a dot, the one just typed included. It is a password method by
     * class, which is how the framework knows the field for a password: accessibility tools are
     * told so, and get the dots. Its parent's own drawing, which can show the last typed character
     * for a moment, is replaced whole.
     */
    private object Dots : PasswordTransformationMethod() {
        override fun getTransformation(source: CharSequence, view: View?): CharSequence =
            object : CharSequence {
                override val length: Int get() = source.length
                override fun get(index: Int): Char = DOT
                override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
                    DOT.toString().repeat(endIndex - startIndex)
                override fun toString(): String = DOT.toString().repeat(source.length)
            }

        // The parent marks the last typed character here, to show it
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

        override fun onFocusChanged(
            view: View?, sourceText: CharSequence?, focused: Boolean, direction: Int, previouslyFocusedRect: Rect?
        ) {}

        private const val DOT = '\u2022'
    }

    companion object {
        // A character every kind of field takes, so no input filter drops it
        private const val FILLER = '0'

        private const val MAX_LINES = 5

        /** Wipes every secret field under [root]: a screen or dialog does this as it goes. */
        fun wipeAll(root: View?) {
            if (root is SecureEditText) root.wipe()
            if (root is ViewGroup) for (i in 0 until root.childCount) wipeAll(root.getChildAt(i))
        }
    }
}
