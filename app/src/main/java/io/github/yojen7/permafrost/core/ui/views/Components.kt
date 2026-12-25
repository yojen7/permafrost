package io.github.yojen7.permafrost.core.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.InsetDrawable
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ReplacementSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver.OnGlobalLayoutListener
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.yojen7.permafrost.R
import kotlin.math.roundToInt

/*
 * The parts every screen is built from. The rest are styles, used on framework widgets:
 * - buttons: a plain Button is the primary one (the theme's default); the others take
 *   style="@style/Widget.Permafrost.Button.Secondary", ".Danger", ".DangerOutline" or ".Text";
 * - badge: a TextView with style="@style/Widget.Permafrost.Badge";
 * - what is wrong: a TextView with style="@style/Widget.Permafrost.FieldError" right under a
 *   field, or "@style/Widget.Permafrost.Error", the red box, for everything else;
 * - progress: a plain ProgressBar is the accent ring; the determinate bar takes
 *   style="@style/Widget.Permafrost.Progress.Horizontal";
 * - text: style="@style/TextAppearance.Permafrost.Body" and its siblings.
 */

/**
 * The header of a screen: a back arrow when [onBack] is set, the title, a [label] beside it, or
 * under it when both don't fit on one line, and actions at the end.
 */
class TopBar @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    LinearLayout(context, attrs) {

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = resources.getDimensionPixelSize(R.dimen.top_bar_height)
        val side = resources.getDimensionPixelSize(R.dimen.space_2)
        setPadding(side, 0, side, 0)
        LayoutInflater.from(context).inflate(R.layout.top_bar, this)
        // With no more than this, an address's title and its account's label fit on one line of a phone
        findViewById<TwoEnds>(R.id.top_bar_ends).gap = side
    }

    private val backButton: ImageButton = findViewById(R.id.top_bar_back)
    val titleView: TextView = findViewById(R.id.top_bar_title)
    val labelView: TextView = findViewById(R.id.top_bar_label)

    var title: CharSequence
        get() = titleView.text
        set(value) {
            titleView.text = value
        }

    /** What to notice about the whole screen, in a few words: Testnet, the account in use. */
    var label: CharSequence?
        get() = labelView.text
        set(value) {
            labelView.text = value
            labelView.visibility = if (value == null) View.GONE else View.VISIBLE
        }

    /** What the back arrow does; null (as on Home, Setup and Unlock) hides it. */
    var onBack: (() -> Unit)? = null
        set(value) {
            field = value
            backButton.visibility = if (value == null) View.GONE else View.VISIBLE
            backButton.setOnClickListener { value?.invoke() }
        }

    /** Adds an icon button at the end; [label] is what accessibility tools say for it. */
    fun addAction(icon: Int, label: CharSequence, onClick: () -> Unit) {
        val size = resources.getDimensionPixelSize(R.dimen.touch_min)
        addView(iconButton(icon, label, onClick), LayoutParams(size, size))
    }

    /** Adds the pencil right after the title, which keeps to one line from then on and ends in "…" when it is too long. */
    fun addRename(label: CharSequence, onClick: () -> Unit) {
        val size = resources.getDimensionPixelSize(R.dimen.touch_min)
        val pencil = iconButton(R.drawable.ic_edit, label, onClick)
        pencil.imageTintList = context.getColorStateList(R.color.outline)
        // Smaller than the other icons, and close to the title; what can be touched is as large as theirs
        val icon = (18 * resources.displayMetrics.density).roundToInt()
        val gap = resources.getDimensionPixelSize(R.dimen.space_3)
        pencil.setPadding(gap, (size - icon) / 2, size - icon - gap, (size - icon) / 2)

        titleView.isSingleLine = true
        titleView.ellipsize = TextUtils.TruncateAt.END
        val ends = titleView.parent as ViewGroup
        ends.removeView(titleView)
        ends.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            // However long, the title leaves the pencil's room free, and the pencil goes back into it
            addView(titleView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = size })
            addView(pencil, LayoutParams(size, size).apply { marginStart = -size })
        }, 0)
    }

    private fun iconButton(icon: Int, label: CharSequence, onClick: () -> Unit) = ImageButton(context).apply {
        setImageResource(icon)
        imageTintList = context.getColorStateList(R.color.text_primary)
        setBackgroundResource(
            TypedValue().also { value ->
                context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, value, true)
            }.resourceId
        )
        contentDescription = label
        setOnClickListener { onClick() }
    }

    /** Adds the padlock, at the end; [onLock] locks the app. */
    fun addLock(onLock: () -> Unit) {
        addAction(R.drawable.ic_lock, context.getString(R.string.lock)) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLock()
        }
    }
}

/**
 * A card of rows with hairlines between them, which end where the rows' text does; any other view
 * can be added to it as well.
 */
class Card @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    LinearLayout(context, attrs) {

    init {
        orientation = VERTICAL
        setBackgroundResource(R.drawable.bg_card)
        // The rows' pressed state stays inside the rounded corners
        clipToOutline = true
        dividerDrawable = context.getDrawable(R.drawable.divider)
        dividerPadding = resources.getDimensionPixelSize(R.dimen.space_4)
        showDividers = SHOW_DIVIDER_MIDDLE
    }

    /**
     * Adds a row: [title], with [value] at the other end of its line, or under it when both don't
     * fit. With [onClick] the row can be pressed and shows a chevron; [danger] colours the title
     * for a destructive row.
     */
    fun addRow(
        title: CharSequence,
        value: CharSequence? = null,
        valueStyle: Int = R.style.TextAppearance_Permafrost_RowValue,
        danger: Boolean = false,
        onClick: (() -> Unit)? = null,
    ): View {
        val row = LayoutInflater.from(context).inflate(R.layout.row, this, false)
        row.findViewById<TextView>(R.id.row_title).apply {
            text = title
            if (danger) setTextColor(context.getColor(R.color.danger))
        }
        row.findViewById<ViewGroup>(R.id.row_ends).addView(
            TextView(context, null, 0, valueStyle).apply {
                id = R.id.row_value
                text = value
                visibility = if (value == null) GONE else VISIBLE
            },
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT),
        )
        if (onClick != null) {
            row.findViewById<View>(R.id.row_chevron).visibility = View.VISIBLE
            row.setOnClickListener { onClick() }
        }
        addView(row)
        return row
    }
}

/**
 * Two buttons side by side, of a dialog or a page's footer: each half as wide as it, or one over the
 * other when a label needs more.
 */
class ButtonRow @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    init {
        gravity = Gravity.END
        dividerDrawable = context.getDrawable(R.drawable.gap)
        showDividers = SHOW_DIVIDER_MIDDLE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val half = (MeasureSpec.getSize(widthMeasureSpec) - dividerDrawable.intrinsicWidth) / 2
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val buttons = (0 until childCount).map(::getChildAt).filter { it.visibility != GONE }
        buttons.forEach { it.measure(free, free) }
        val fit = buttons.all { it.measuredWidth <= half }
        orientation = if (fit) HORIZONTAL else VERTICAL
        buttons.forEach { it.layoutParams.width = if (fit) half else LayoutParams.MATCH_PARENT }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** Gives a button that is there already the look of [style], one of the button styles. */
internal fun Button.setLook(style: Int) {
    // By their numbers, which is the order it wants. No look has a tint: one set on a button on
    // display leaves its background in the colours of one that is off
    context.obtainStyledAttributes(style, intArrayOf(android.R.attr.textColor, android.R.attr.background)).use {
        setTextColor(it.getColorStateList(0))
        background = it.getDrawable(1)
    }
}

/** Shows [label] with [icon] before it, together in the middle of the button and in one colour. */
internal fun Button.setTextAndIcon(label: CharSequence, icon: Int) {
    val size = resources.getDimensionPixelSize(R.dimen.icon)
    val gap = resources.getDimensionPixelSize(R.dimen.space_3)
    val drawable = context.getDrawable(icon)!!.mutate().apply { setBounds(0, 0, size, size) }
    text = SpannableString(label).apply {
        // Drawn with the first letter, so that the text is the label alone. An ImageSpan would also
        // make the line taller, and the label sit too low
        setSpan(object : ReplacementSpan() {
            override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?) =
                size + gap + paint.measureText(text, start, end).roundToInt()

            override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
                canvas.drawText(text, start, end, x + size + gap, y.toFloat(), paint)
                drawable.setTint(paint.color)
                canvas.save()
                canvas.translate(x, y + (paint.ascent() + paint.descent() - size) / 2)
                drawable.draw(canvas)
                canvas.restore()
            }
        }, 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** A notice card for a refusal or a warning: [title] in red over [text]. Added to [parent]'s end. */
fun addNotice(parent: ViewGroup, title: CharSequence, text: CharSequence): View {
    val notice = LayoutInflater.from(parent.context).inflate(R.layout.notice, parent, false)
    notice.findViewById<TextView>(R.id.notice_title).text = title
    notice.findViewById<TextView>(R.id.notice_text).text = text
    parent.addView(notice)
    return notice
}

/** A row of options of which one is selected ("Receive | Change", "12 | 24 words"). */
class SegmentedControl @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    LinearLayout(context, attrs) {

    var onSelect: ((Int) -> Unit)? = null

    var selectedIndex: Int = 0
        set(value) {
            field = value
            for (i in 0 until childCount) getChildAt(i).isSelected = i == value
        }

    init {
        orientation = HORIZONTAL
        setBackgroundResource(R.drawable.bg_segment_track)
        // Over and under a segment the track shows as well, but can be touched (bg_segment)
        val side = resources.getDimensionPixelSize(R.dimen.space_1)
        setPadding(side, 0, side, 0)
    }

    fun setOptions(labels: List<CharSequence>) = setSegments(labels.map { label ->
        TextView(context, null, 0, R.style.TextAppearance_Permafrost_BodyStrong).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(context.getColorStateList(R.color.segment_text))
            setBackgroundResource(R.drawable.bg_segment)
        }
    }, LayoutParams(0, resources.getDimensionPixelSize(R.dimen.segment_height), 1f))

    /** Two small options, each an icon and what accessibility tools say for it. Each can be touched past its edges. */
    fun setIcons(first: Pair<Int, CharSequence>, second: Pair<Int, CharSequence>) {
        setBackgroundResource(R.drawable.bg_order_track)
        setPadding(0, 0, 0, 0)
        val edge = resources.getDimensionPixelSize(R.dimen.order_edge)
        val over = resources.getDimensionPixelSize(R.dimen.space_4)
        val size = resources.getDimensionPixelSize(R.dimen.touch_min)
        setSegments(listOf(first, second).mapIndexed { index, (icon, label) ->
            ImageView(context).apply {
                setImageResource(icon)
                imageTintList = context.getColorStateList(R.color.segment_text)
                contentDescription = label
                val start = if (index == 0) edge else 0
                background = InsetDrawable(context.getDrawable(R.drawable.bg_order), start, edge, edge - start, edge)
                setPadding(start, over, edge - start, over)
            }
        }, LayoutParams(size, size))
    }

    private fun setSegments(segments: List<View>, params: LayoutParams) {
        removeAllViews()
        segments.forEachIndexed { index, segment ->
            segment.setOnClickListener {
                if (selectedIndex != index) {
                    selectedIndex = index
                    onSelect?.invoke(index)
                }
            }
            addView(segment, LayoutParams(params))
        }
        selectedIndex = selectedIndex.coerceIn(0, maxOf(segments.size - 1, 0))
    }
}

/**
 * Calls [done] for the field's keyboard action, and for Enter on a hardware keyboard (which comes
 * here with its key event, once going down and once coming up).
 */
internal fun EditText.onDone(done: () -> Unit) = setOnEditorActionListener { _, _, event ->
    if (event == null || event.action == KeyEvent.ACTION_DOWN) done()
    true
}

/** Puts the cursor in the field and asks for the keyboard, once the field's window has the focus. */
internal fun EditText.focusWithKeyboard() {
    requestFocus()
    post { windowInsetsController?.show(WindowInsets.Type.ime()) }
}

/** Calls [changed] after every change to the text, with the text as it now is. */
internal fun EditText.afterTextChanged(changed: (Editable) -> Unit) = addTextChangedListener(object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
    override fun afterTextChanged(s: Editable) = changed(s)
})

internal fun TextView.showMessage(message: CharSequence?) {
    text = message
    visibility = if (message.isNullOrEmpty()) View.GONE else View.VISIBLE
}

/** As [showMessage], for what is wrong: scrolled into sight as it appears, with the [above] px over it. */
internal fun TextView.showError(message: CharSequence?, above: Int = 0) {
    val appears = !message.isNullOrEmpty() && !TextUtils.equals(message, text)
    showMessage(message)
    if (appears) scrollIntoSight(above)
}

/** As [showError], for what is wrong with [field] alone, right under it: the field is outlined in red as well. */
internal fun TextView.showFieldError(field: View, message: CharSequence?) {
    field.isActivated = !message.isNullOrEmpty()
    showError(message, above = field.height)
}

/** Scrolls the view, and the [above] px over it, into sight in the ScrollView that holds it, once the page has been laid out again. */
internal fun View.scrollIntoSight(above: Int = 0) {
    val observer = viewTreeObserver
    observer.addOnGlobalLayoutListener(object : OnGlobalLayoutListener {
        override fun onGlobalLayout() {
            // The observer of a view not yet in a window has given way to the window's own by now
            (if (observer.isAlive) observer else viewTreeObserver).removeOnGlobalLayoutListener(this)
            requestRectangleOnScreen(Rect(0, -above, width, height))
        }
    })
}
