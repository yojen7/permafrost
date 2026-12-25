package io.github.yojen7.permafrost.feature.transaction

import io.github.yojen7.permafrost.core.ui.views.SECOND_TAP_MS

/**
 * What the button beside Cancel is on a review, and what a tap on it does. It signs only once the
 * end of what there is to check, the total and then the wallet's own outputs, has been on the screen,
 * and from then on for this transaction, also when that is scrolled away again. Until then it scrolls
 * on. For half a second after it turned into Sign it ignores taps: a second quick one can't sign.
 *
 * Times are SystemClock.uptimeMillis, as a touch's are.
 *
 * @param highFee whether the review warns of the fee: the button then says so
 */
internal class SignButton(private val highFee: Boolean) {

    enum class State { MORE, SIGN, SIGN_HIGH_FEE, SIGNING }

    enum class Tap { SCROLLS, SIGNS, IS_IGNORED }

    var isSigning = false

    /** From when a press signs; null until the end has been on the screen. */
    private var signsFrom: Long? = null
    private var pressedAt: Long? = null

    val state: State
        get() = when {
            isSigning -> State.SIGNING
            signsFrom == null -> State.MORE
            highFee -> State.SIGN_HIGH_FEE
            else -> State.SIGN
        }

    /** A frame is about to be drawn at [now], with the end of what there is to check in it or not. */
    fun onFrame(endInSight: Boolean, now: Long) {
        if (endInSight && signsFrom == null) signsFrom = now + SECOND_TAP_MS
    }

    /** A finger went down on the button at [now]. */
    fun onPress(now: Long) {
        pressedAt = now
    }

    /**
     * What a tap that ends at [now] does. A press counts from when the finger went down: one meant for
     * "More to check" never signs, however long it is held. A tap without a finger, as a screen
     * reader's, counts from [now].
     */
    fun onTap(now: Long): Tap {
        val pressed = pressedAt ?: now
        pressedAt = null
        val from = signsFrom
        return when {
            isSigning -> Tap.IS_IGNORED
            from == null -> Tap.SCROLLS
            pressed < from -> Tap.IS_IGNORED
            else -> Tap.SIGNS
        }
    }
}
