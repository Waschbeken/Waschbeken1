package de.waschbeken.heliolink.core

import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DayTagsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val day = LocalDate.of(2026, 12, 15)
    private fun at(h: Int, m: Int = 0) = day.atStartOfDay(zone).toEpochSecond() + h * 3600L + m * 60L

    /** 08:00–24:00 sitting at about 68 bpm, with a walk at noon and – if [from] – a raised pulse at rest. */
    private fun day(from: Long? = null, until: Long? = null, raise: Int = 0): List<ActivitySample> {
        val random = Random(1)
        val out = ArrayList<ActivitySample>()
        var t = at(8)
        while (t < at(24)) {
            val walking = t in at(12) until at(12, 20)
            val raised = from != null && until != null && t in from until until
            val hr = when {
                walking -> 105
                raised -> 68 + raise
                else -> 68
            } + random.nextInt(-3, 4)
            out += ActivitySample(t, 1, if (walking) 60 else 2, if (walking) 90 else 0, hr, 0, 0, 0)
            t += 60
        }
        return out
    }

    @Test
    fun findsWhenThePulseAtRestWentUp() {
        val onset = assertNotNull(OnsetEstimator.estimate(day(at(20, 10), at(22, 0), raise = 25), 68.0, at(5), at(24)))
        assertTrue(kotlin.math.abs(onset.start - at(20, 10)) <= 6 * 60, "start ${(onset.start - at(0)) / 60}")
        assertTrue(kotlin.math.abs(onset.end - at(22, 0)) <= 8 * 60, "end ${(onset.end - at(0)) / 60}")
        assertTrue(onset.excess in 20.0..30.0, "excess ${onset.excess}")
    }

    @Test
    fun walkingAndAnOrdinaryDayFindNothing() {
        assertNull(OnsetEstimator.estimate(day(), 68.0, at(5), at(24)))
        // a small rise (8 bpm) is everyday life, not something taken
        assertNull(OnsetEstimator.estimate(day(at(15), at(17), raise = 8), 68.0, at(5), at(24)))
    }

    @Test
    fun theStrongestStretchWins() {
        val samples = day(at(10), at(10, 40), raise = 15).map { s ->
            if (s.timestamp in at(19) until at(21)) s.copy(heartRate = 68 + 30) else s
        }
        val onset = assertNotNull(OnsetEstimator.estimate(samples, 68.0, at(5), at(24)))
        assertTrue(kotlin.math.abs(onset.start - at(19)) <= 6 * 60)
    }

    @Test
    fun restLeavesOutTheMinutesAfterMoving() {
        val rest = RestPulse.restMinutes(day())
        // the walk and the ten minutes after it are not rest
        assertTrue(rest.none { it.timestamp in at(12) until at(12, 30) })
        assertTrue(rest.any { it.timestamp == at(12, 31) })
        // before the first movement of the day every quiet minute counts
        assertTrue(rest.any { it.timestamp == at(8) })
        assertEquals(2.5, RestPulse.median(listOf(1.0, 2.0, 3.0, 4.0)))
    }

    @Test
    fun comparesTheDayWithUsualDays() {
        val m = DayComparison.Measure.entries
        val stats = HashMap<LocalDate, Map<DayComparison.Measure, Double>>()
        for (k in 1..20L) {
            stats[day.minusDays(k)] = mapOf(DayComparison.Measure.REST_PULSE to 66.0 + k % 3, DayComparison.Measure.SLEEP_SCORE to 80.0)
        }
        // two earlier tagged days, and the day itself
        stats[day.minusDays(4)] = mapOf(DayComparison.Measure.REST_PULSE to 80.0, DayComparison.Measure.SLEEP_SCORE to 66.0)
        stats[day.minusDays(9)] = mapOf(DayComparison.Measure.REST_PULSE to 78.0, DayComparison.Measure.SLEEP_SCORE to 70.0)
        stats[day] = mapOf(DayComparison.Measure.REST_PULSE to 82.0, DayComparison.Measure.SLEEP_SCORE to 68.0)
        val rows = DayComparison.compare(day, stats, setOf(day.minusDays(4), day.minusDays(9)))
        val pulse = rows.first { it.measure == DayComparison.Measure.REST_PULSE }
        assertEquals(67.0, pulse.usual) // the tagged days are not part of "usual"
        assertEquals(3, pulse.daysWith)
        assertEquals(80.0, pulse.withTag)
        assertEquals(-1, pulse.verdict) // a higher pulse at rest is worse
        val score = rows.first { it.measure == DayComparison.Measure.SLEEP_SCORE }
        assertEquals(-1, score.verdict)
        assertTrue(rows.size == 2 && m.size == 7)
    }
}
