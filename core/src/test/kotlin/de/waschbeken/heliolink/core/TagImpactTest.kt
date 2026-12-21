package de.waschbeken.heliolink.core

import java.time.LocalDate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TagImpactTest {
    private val start = LocalDate.of(2026, 10, 1)
    private val hrv = DayComparison.Measure.NIGHT_HRV
    private val score = DayComparison.Measure.SLEEP_SCORE

    /** 60 days with their usual ups and downs; on [tagged] days the HRV is [drop] lower. */
    private fun days(tagged: Set<LocalDate>, drop: Double) = (0 until 60L).associate { i ->
        val d = start.plusDays(i)
        val r = Random(i)
        d to mapOf(hrv to 55 + r.nextDouble(-6.0, 6.0) - if (d in tagged) drop else 0.0, score to 80 + r.nextDouble(-8.0, 8.0))
    }

    @Test
    fun aRealDropIsClearNoiseIsNot() {
        val alcohol = (0 until 60L step 6).map { start.plusDays(it) }.toSet()
        val coffee = (1 until 60L step 4).map { start.plusDays(it) }.toSet()
        val impacts = TagImpact.compute(days(alcohol, drop = 12.0), mapOf("Koffein" to coffee, "Alkohol" to alcohol))
        val a = impacts.first()
        assertEquals("Alkohol", a.tag)
        assertEquals(10, a.days)
        val change = a.changes.first { it.measure == hrv }
        assertTrue(change.clear)
        assertEquals(-1, change.verdict)
        assertTrue(change.difference in -15.0..-9.0, "${change.difference}")
        assertFalse(a.changes.first { it.measure == score }.clear)
        assertTrue(impacts.last().clear.isEmpty(), "${impacts.last()}")
    }

    @Test
    fun twoDaysAreTooFew() {
        val two = setOf(start, start.plusDays(1))
        assertTrue(TagImpact.compute(days(two, drop = 30.0), mapOf("Gekifft" to two)).isEmpty())
        // nor is there anything to say when every day has the entry
        val all = (0 until 60L).map { start.plusDays(it) }.toSet()
        assertTrue(TagImpact.compute(days(all, 0.0), mapOf("Nikotin" to all)).isEmpty())
    }
}
