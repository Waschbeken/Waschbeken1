package de.waschbeken.heliolink.core

import java.time.LocalDate
import kotlin.math.abs

/** Something done on a day without a time ("heute gekifft"); [start] once you set or accepted when it began. */
data class DayTag(val day: Long, val tag: String, val start: Long? = null)

/** The pulse while sitting or lying awake – what substances, stress or illness change most visibly. */
object RestPulse {
    /** Minutes at rest: worn, awake, hardly a step, and no exertion in the ten minutes before. */
    fun restMinutes(samples: List<ActivitySample>): List<ActivitySample> {
        val sorted = samples.sortedBy { it.timestamp }
        val out = ArrayList<ActivitySample>()
        var lastExertion: Long? = null
        for (s in sorted) {
            if (s.steps > 40) lastExertion = s.timestamp
            val rested = lastExertion.let { it == null || s.timestamp - it > 10 * 60 }
            if (rested && s.heartRate in 30..220 && s.steps <= 5 && !s.isSleep && !s.notWorn) out += s
        }
        return out
    }

    fun median(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }
}

/**
 * When did it start? Looks for the stretch of the day where the pulse at rest stayed clearly above
 * your usual resting pulse while awake – cannabis, nicotine, caffeine or alcohol raise it within
 * minutes, sitting on the sofa does not. The strongest such stretch wins; its first minute is the
 * guess. Movement is left out, so a walk or the stairs do not count.
 */
object OnsetEstimator {
    data class Onset(val start: Long, val end: Long, val excess: Double, val peak: Double) {
        val minutes: Int get() = ((end - start) / 60 + 1).toInt()
    }

    /** At least this far above the usual pulse at rest counts as raised. */
    fun threshold(baseline: Double) = maxOf(12.0, baseline * 0.18)

    /**
     * The strongest raised stretch between [from] and [to] (epoch seconds), or null. [baseline] is
     * the usual pulse at rest while awake (median of the days before).
     */
    fun estimate(samples: List<ActivitySample>, baseline: Double, from: Long, to: Long): Onset? {
        val rest = RestPulse.restMinutes(samples).filter { it.timestamp in from until to }
        if (rest.size < 20) return null
        val byMinute = rest.associate { it.timestamp / 60 to it.heartRate.toDouble() }
        val first = from / 60
        val count = ((to - from) / 60).toInt()
        // smoothed excess over the baseline: median of the minutes at rest within ±5 minutes
        val excess = DoubleArray(count) { Double.NaN }
        for (i in 0 until count) {
            val window = (i - 5..i + 5).mapNotNull { byMinute[first + it] }
            if (window.size >= 4) excess[i] = RestPulse.median(window)!! - baseline
        }
        val limit = threshold(baseline)
        var best: Onset? = null
        var bestScore = 0.0
        var i = 0
        while (i < count) {
            if (excess[i].isNaN() || excess[i] < limit) {
                i++
                continue
            }
            // a raised stretch; gaps of up to 10 minutes (moving, no value) do not end it
            var last = i
            var raised = 0
            var sum = 0.0
            var peak = 0.0
            var j = i
            while (j < count && j - last <= 10) {
                val v = excess[j]
                if (!v.isNaN() && v >= limit) {
                    last = j
                    raised++
                    sum += v
                    peak = maxOf(peak, v)
                }
                j++
            }
            if (raised >= 20 && sum > bestScore) {
                bestScore = sum
                best = Onset((first + i) * 60, (first + last) * 60, sum / raised, peak)
            }
            i = last + 1
        }
        return best
    }
}

/** How a day with a tag and the night after it compare with your usual days. */
object DayComparison {
    enum class Measure(val label: String, val unit: String, val higherIsBetter: Boolean, val noticeable: Double) {
        REST_PULSE("Puls in Ruhe", "bpm", false, 3.0),
        STRESS("Stress", "", false, 5.0),
        SLEEP_SCORE("Schlaf-Score", "", true, 4.0),
        SLEEP_MINUTES("Schlaf", "min", true, 20.0),
        DEEP("Tiefschlaf", "%", true, 3.0),
        NIGHT_HRV("HRV nachts", "ms", true, 4.0),
        NIGHT_PULSE("Puls im Schlaf", "bpm", false, 2.0),
    }

    /**
     * One line: the value of the day, the usual (median of the other days without the tag), the
     * average of all days with the tag and how many there were.
     */
    data class Row(
        val measure: Measure,
        val value: Double?,
        val usual: Double?,
        val withTag: Double?,
        val daysWith: Int,
    ) {
        val difference: Double? get() = if (value != null && usual != null) value - usual else null

        /** +1 better than usual, -1 worse, 0 about the same or unknown. */
        val verdict: Int
            get() {
                val d = difference ?: return 0
                if (abs(d) < measure.noticeable) return 0
                return if ((d > 0) == measure.higherIsBetter) 1 else -1
            }
    }

    /** [stats] per day (of the tag, the night is the one after it), [tagDays] the days with the tag. */
    fun compare(day: LocalDate, stats: Map<LocalDate, Map<Measure, Double>>, tagDays: Set<LocalDate>): List<Row> {
        val others = stats.filterKeys { it != day && it !in tagDays }
        val with = stats.filterKeys { it in tagDays || it == day }
        return Measure.entries.map { m ->
            val withValues = with.values.mapNotNull { it[m] }
            Row(
                m,
                stats[day]?.get(m),
                RestPulse.median(others.values.mapNotNull { it[m] }),
                withValues.takeIf { it.isNotEmpty() }?.average(),
                withValues.size,
            )
        }.filter { it.value != null || it.withTag != null }
    }
}
