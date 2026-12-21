package de.waschbeken.heliolink.core

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SilenceTest {
    private val day = LocalDate.of(2026, 12, 7)
    private fun at(h: Int, m: Int = 0) = day.atTime(h, m).atZone(ZoneId.of("Europe/Berlin"))
    private fun tell(now: Int, last: Int, minute: Int = 0, interval: Int = 30, toldFor: Long = 0, toldAt: Long = 0) =
        Silence.shouldTell(at(now, minute), at(last).toEpochSecond(), interval, toldFor, toldAt)

    @Test
    fun afterThreeHoursAndInTheEveningAfterOne() {
        assertFalse(tell(now = 14, last = 12))
        assertTrue(tell(now = 15, last = 12))
        assertFalse(tell(now = 19, last = 17))
        assertFalse(tell(now = 20, last = 19, minute = 0, interval = 60))
        assertTrue(tell(now = 21, last = 20))
    }

    @Test
    fun oncePerGapAndOnceMoreBeforeBed() {
        val gap = at(12).toEpochSecond()
        val told = at(15).toEpochSecond()
        assertFalse(tell(now = 17, last = 12, toldFor = gap, toldAt = told))
        assertTrue(tell(now = 21, last = 12, toldFor = gap, toldAt = told))
        assertFalse(tell(now = 22, last = 12, toldFor = gap, toldAt = at(21).toEpochSecond()))
        // delivered in between: a new gap
        assertTrue(tell(now = 19, last = 16, toldFor = gap, toldAt = told))
    }

    @Test
    fun neverAtNightNorWithoutAutomaticSync() {
        assertFalse(tell(now = 23, last = 12))
        assertFalse(tell(now = 6, last = 0))
        assertFalse(tell(now = 18, last = 8, interval = 0))
        assertFalse(Silence.shouldTell(at(18), 0, 30, 0, 0))
        // a long interval gets its time
        assertFalse(tell(now = 14, last = 10, interval = 120))
    }
}
