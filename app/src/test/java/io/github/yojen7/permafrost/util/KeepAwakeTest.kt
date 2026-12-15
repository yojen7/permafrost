package io.github.yojen7.permafrost.util

import io.github.yojen7.permafrost.core.util.KeepAwake
import org.junit.Assert.assertEquals
import org.junit.Test

class KeepAwakeTest {

    private val minute = 60_000L

    @Test
    fun theOfferedTimesRunFromOneMinuteToThreeHours() {
        assertEquals(listOf(1, 2, 5, 10, 15, 30, 60, 120, 180), KeepAwake.PRESETS)
        assertEquals(10, KeepAwake.DEFAULT_MINUTES)
        for (preset in KeepAwake.PRESETS) assertEquals(preset, KeepAwake.sanitize(preset))
    }

    @Test
    fun aStoredTimeOutsideOneMinuteToThreeHoursFallsBackToTen() {
        for (bad in listOf(Int.MIN_VALUE, -5, 0, 181, 1_000, Int.MAX_VALUE)) {
            assertEquals("$bad", 10, KeepAwake.sanitize(bad))
        }
        // Inside the range a value that isn't offered is still honoured
        assertEquals(7, KeepAwake.sanitize(7))
        assertEquals(1, KeepAwake.sanitize(1))
        assertEquals(180, KeepAwake.sanitize(180))
    }

    @Test
    fun withoutASessionTheScreenIsNeverKeptOn() {
        assertEquals(0L, KeepAwake.remainingMs(null, lastTouch = 1_000, idleMinutes = 10, now = 1_000))
    }

    @Test
    fun theScreenStaysOnForTheIdleTimeAfterTheSessionStarts() {
        val start = 5 * minute
        assertEquals(10 * minute, KeepAwake.remainingMs(start, lastTouch = 0, idleMinutes = 10, now = start))
        assertEquals(1L, KeepAwake.remainingMs(start, lastTouch = 0, idleMinutes = 10, now = start + 10 * minute - 1))
        assertEquals(0L, KeepAwake.remainingMs(start, lastTouch = 0, idleMinutes = 10, now = start + 10 * minute))
        assertEquals(0L, KeepAwake.remainingMs(start, lastTouch = 0, idleMinutes = 10, now = start + 60 * minute))
    }

    @Test
    fun eachTouchRestartsTheIdleTime() {
        val start = 0L
        val touch = 9 * minute
        // Without the touch it would end at 10 minutes; with it, at 9 + 2
        assertEquals(2 * minute, KeepAwake.remainingMs(start, lastTouch = touch, idleMinutes = 2, now = touch))
        assertEquals(minute, KeepAwake.remainingMs(start, lastTouch = touch, idleMinutes = 2, now = touch + minute))
        assertEquals(0L, KeepAwake.remainingMs(start, lastTouch = touch, idleMinutes = 2, now = touch + 2 * minute))
    }

    @Test
    fun aTouchBeforeTheSessionStartedDoesNotShortenIt() {
        val start = 30 * minute
        assertEquals(5 * minute, KeepAwake.remainingMs(start, lastTouch = 2 * minute, idleMinutes = 5, now = start))
    }

    @Test
    fun anOutOfRangeIdleTimeCountsAsTenMinutes() {
        assertEquals(10 * minute, KeepAwake.remainingMs(0, lastTouch = 0, idleMinutes = 0, now = 0))
        assertEquals(10 * minute, KeepAwake.remainingMs(0, lastTouch = 0, idleMinutes = 500, now = 0))
    }

    @Test
    fun labelsReadAsMinutesOrHours() {
        assertEquals(
            listOf("1 min", "2 min", "5 min", "10 min", "15 min", "30 min", "1 h", "2 h", "3 h"),
            KeepAwake.PRESETS.map(KeepAwake::label)
        )
    }
}
