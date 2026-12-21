package de.waschbeken.heliolink.core

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * "Was wirkt bei mir": the days with an entry (and the nights after them) against all other days.
 * A difference is only called clear when it is noticeable and more than the usual up and down from
 * day to day explains. That shows what goes together, not what causes it.
 */
object TagImpact {
    const val MIN_DAYS = 3

    data class Change(val measure: DayComparison.Measure, val with: Double, val without: Double, val clear: Boolean) {
        val difference get() = with - without

        /** +1 good, -1 bad, 0 no clear difference. */
        val verdict: Int get() = if (!clear) 0 else if ((difference > 0) == measure.higherIsBetter) 1 else -1
    }

    data class Impact(val tag: String, val days: Int, val changes: List<Change>) {
        val clear get() = changes.filter { it.clear }
    }

    /** Tags with at least [MIN_DAYS] days, those with the most clear differences first. */
    fun compute(stats: Map<LocalDate, Map<DayComparison.Measure, Double>>, tagDays: Map<String, Set<LocalDate>>): List<Impact> =
        tagDays.mapNotNull { (tag, days) ->
            val with = stats.filterKeys { it in days }.values
            val without = stats.filterKeys { it !in days }.values
            if (with.size < MIN_DAYS || without.size < MIN_DAYS) return@mapNotNull null
            val changes = DayComparison.Measure.entries.mapNotNull { m -> change(m, with.mapNotNull { it[m] }, without.mapNotNull { it[m] }) }
            if (changes.isEmpty()) null else Impact(tag, with.size, changes)
        }.sortedWith(compareByDescending<Impact> { it.clear.size }.thenByDescending { it.days }.thenBy { it.tag })

    private fun change(m: DayComparison.Measure, with: List<Double>, without: List<Double>): Change? {
        if (with.size < MIN_DAYS || without.size < MIN_DAYS) return null
        val a = with.average()
        val b = without.average()
        // Spread within both groups together: with only a few days one group alone says little about it.
        val spread = sqrt((with.sumOf { (it - a) * (it - a) } + without.sumOf { (it - b) * (it - b) }) / (with.size + without.size - 2))
        val chance = 2 * spread * sqrt(1.0 / with.size + 1.0 / without.size)
        return Change(m, a, b, abs(a - b) >= m.noticeable && abs(a - b) > chance)
    }
}
