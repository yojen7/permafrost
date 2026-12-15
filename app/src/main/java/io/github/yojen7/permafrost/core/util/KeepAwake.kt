package io.github.yojen7.permafrost.core.util

/**
 * Keeps the screen on while the app is unlocked, until [idle minutes][sanitize] pass without the
 * user touching the screen. A screen that turns itself off pauses the app, and pausing ends the
 * session; this keeps that from happening in the middle of a signing, but not forever.
 */
object KeepAwake {
    const val DEFAULT_MINUTES = 10
    private const val MIN_MINUTES = 1
    private const val MAX_MINUTES = 180

    /** The idle times offered in Settings. */
    val PRESETS = listOf(1, 2, 5, 10, 15, 30, 60, 120, 180)

    /** [minutes] when it is within 1 minute to 3 hours, else the 10-minute default. */
    fun sanitize(minutes: Int): Int =
        if (minutes in MIN_MINUTES..MAX_MINUTES) minutes else DEFAULT_MINUTES

    /**
     * How many more milliseconds, from [now], the screen is to stay on: none while there is no
     * session ([sessionStart] null), else until [idleMinutes] after the later of the session's
     * start and the last touch. All times on the same clock.
     */
    fun remainingMs(sessionStart: Long?, lastTouch: Long, idleMinutes: Int, now: Long): Long {
        if (sessionStart == null) return 0
        val deadline = maxOf(sessionStart, lastTouch) + sanitize(idleMinutes) * 60_000L
        return (deadline - now).coerceAtLeast(0)
    }

    /** "10 min", "1 h". */
    fun label(minutes: Int): String =
        if (minutes >= 60 && minutes % 60 == 0) "${minutes / 60} h" else "$minutes min"
}
