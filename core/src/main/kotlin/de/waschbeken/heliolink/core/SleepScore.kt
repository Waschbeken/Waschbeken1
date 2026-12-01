package de.waschbeken.heliolink.core

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * HelioLink's sleep score, built like the strap's: the same things Amazfit rates – how long you
 * slept against your goal, the share of deep and REM sleep, how often you woke up and how long you
 * lay awake, whether deep sleep came in long stretches, and when you fell asleep.
 *
 * Amazfit does not publish how much each part counts. So HelioLink learns it: every night the
 * strap scored itself is an example, and the weights are fitted to those nights (a ridge
 * regression pulled towards the [defaults], without negative weights). With a few weeks of nights
 * the estimate lands close to what the strap would have said – for corrected nights and nights
 * without a strap score.
 */
object SleepScore {
    class Factor(val key: String, val label: String, val default: Double)

    val factors = listOf(
        Factor("duration", "Dauer", 50.0),
        Factor("deep", "Tiefschlaf", 12.0),
        Factor("rem", "REM", 12.0),
        Factor("rest", "Ruhe", 6.0),
        Factor("wakings", "Wachphasen", 7.0),
        Factor("continuity", "Kontinuität", 6.0),
        Factor("bedtime", "Einschlafzeit", 7.0),
    )

    /** Nights with a strap score needed before the weights are fitted. */
    const val MIN_NIGHTS = 5

    /** How strongly the weights are pulled towards the defaults (in nights, roughly). */
    private const val PRIOR = 4.0

    /** Minutes above the sleep goal that still count as full duration. */
    const val OVERSLEEP_GRACE = 90

    /** Weights per factor, the number of strap nights they were fitted to and how far off they were on average. */
    data class Weights(val values: List<Double>, val nights: Int = 0, val meanError: Double? = null) {
        val calibrated: Boolean get() = nights >= MIN_NIGHTS

        companion object {
            val DEFAULT = Weights(factors.map { it.default })
        }
    }

    /** What the night offers per factor, each from 0 (bad) to 1 (full points). */
    fun features(n: SleepSession): DoubleArray {
        val asleep = n.asleepMinutes
        if (asleep == 0) return DoubleArray(factors.size)
        val stages = n.stages.sortedBy { it.first }.map { it.second }
        val short = (n.goalMinutes - asleep).coerceAtLeast(0)
        val over = (asleep - n.goalMinutes - OVERSLEEP_GRACE).coerceAtLeast(0)
        val duration = ((1 - short / 180.0).coerceAtLeast(0.0) - (over / 240.0).coerceAtMost(1.0) * 0.3).coerceIn(0.0, 1.0)
        val deep = (n.minutes(SleepStage.DEEP).toDouble() / asleep / 0.2).coerceAtMost(1.0)
        val rem = (n.minutes(SleepStage.REM).toDouble() / asleep / 0.2).coerceAtMost(1.0)
        val efficiency = asleep.toDouble() / n.durationMinutes.coerceAtLeast(1)
        val rest = ((efficiency - 0.75) / 0.2).coerceIn(0.0, 1.0)
        val wakings = (1 - (wakings(stages) - 1).coerceAtLeast(0) / 6.0).coerceIn(0.0, 1.0)
        val continuity = (deepStretch(stages) / 30.0).coerceIn(0.0, 1.0)
        val bedtime = bedtimeFeature(onsetMinutes(n))
        return doubleArrayOf(duration, deep, rem, rest, wakings, continuity, bedtime)
    }

    /** Times you woke up during the night: awake stretches between sleep (not before falling asleep or after waking). */
    fun wakings(stages: List<SleepStage>): Int {
        val first = stages.indexOfFirst { it != SleepStage.AWAKE }
        val last = stages.indexOfLast { it != SleepStage.AWAKE }
        if (first < 0) return 0
        var count = 0
        var i = first
        while (i <= last) {
            if (stages[i] == SleepStage.AWAKE && stages[i - 1] != SleepStage.AWAKE) count++
            i++
        }
        return count
    }

    /** Average length of the deep sleep stretches in minutes; a single minute of something else in between does not split one. */
    fun deepStretch(stages: List<SleepStage>): Double {
        val runs = ArrayList<Int>()
        var run = 0
        var gap = 0
        for (s in stages) {
            if (s == SleepStage.DEEP) {
                run += 1 + gap
                gap = 0
            } else if (run > 0 && gap == 0) {
                gap = 1
            } else if (run > 0) {
                runs += run
                run = 0
                gap = 0
            }
        }
        if (run > 0) runs += run
        return if (runs.isEmpty()) 0.0 else runs.average()
    }

    /** When you fell asleep, in minutes after 18:00 local time. */
    fun onsetMinutes(n: SleepSession): Int? {
        val onset = n.stages.filter { it.second != SleepStage.AWAKE }.minOfOrNull { it.first } ?: return null
        val t = Instant.ofEpochSecond(onset).atZone(n.zone).toLocalTime()
        return ((t.hour * 60 + t.minute) - 18 * 60 + 24 * 60) % (24 * 60)
    }

    /** Full points until 23:30, none from 02:30 on. */
    private fun bedtimeFeature(minutesAfter18: Int?): Double {
        val m = minutesAfter18 ?: return 1.0
        return (1 - (m - 330) / 180.0).coerceIn(0.0, 1.0)
    }

    /** (name, points, of maximum) per factor; the points add up to the estimated score. */
    fun parts(n: SleepSession, w: Weights = n.scoreWeights): List<Triple<String, Int, Int>> {
        if (n.asleepMinutes == 0) return emptyList()
        val f = features(n)
        return factors.indices.map { i -> Triple(factors[i].label, (w.values[i] * f[i]).roundToInt(), w.values[i].roundToInt()) }
    }

    private fun predict(w: DoubleArray, f: DoubleArray) = w.indices.sumOf { w[it] * f[it] }.coerceIn(0.0, 100.0)

    /**
     * Fits the weights to [nights] that carry the strap's own score. Fewer than [MIN_NIGHTS] of
     * them: the defaults. The mean error is measured by leaving each night out once.
     */
    fun calibrate(nights: List<SleepSession>): Weights {
        val rows = nights.filter { it.strapScore != null && it.asleepMinutes >= 120 }.map { features(it) to it.strapScore!!.toDouble() }
        if (rows.size < MIN_NIGHTS) return Weights.DEFAULT.copy(nights = rows.size)
        val w = fit(rows)
        val errors = rows.indices.map { i ->
            val others = rows.filterIndexed { k, _ -> k != i }
            abs(predict(fit(others), rows[i].first) - rows[i].second)
        }
        return Weights(w.toList(), rows.size, errors.average())
    }

    /** Ridge regression towards the defaults; weights that would turn negative are fixed at 0 and the rest fitted again. */
    private fun fit(rows: List<Pair<DoubleArray, Double>>): DoubleArray {
        val k = factors.size
        val prior = DoubleArray(k) { factors[it].default }
        val zero = BooleanArray(k)
        var w = prior
        repeat(k) {
            val a = Array(k) { DoubleArray(k) }
            val b = DoubleArray(k)
            for ((f, y) in rows) {
                for (i in 0 until k) {
                    if (zero[i]) continue
                    b[i] += f[i] * y
                    for (j in 0 until k) if (!zero[j]) a[i][j] += f[i] * f[j]
                }
            }
            for (i in 0 until k) {
                if (zero[i]) {
                    a[i][i] = 1.0
                    b[i] = 0.0
                } else {
                    a[i][i] += PRIOR
                    b[i] += PRIOR * prior[i]
                }
            }
            w = solve(a, b) ?: return prior
            val negative = w.indices.filter { !zero[it] && w[it] < 0 }
            if (negative.isEmpty()) return w
            negative.forEach { zero[it] = true }
        }
        return DoubleArray(k) { if (zero[it]) 0.0 else w[it].coerceAtLeast(0.0) }
    }

    /** Gaussian elimination with partial pivoting; null if the system is singular. */
    private fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        val m = Array(n) { a[it].copyOf() }
        val v = b.copyOf()
        for (c in 0 until n) {
            val p = (c until n).maxByOrNull { abs(m[it][c]) } ?: return null
            if (abs(m[p][c]) < 1e-12) return null
            m[c] = m[p].also { m[p] = m[c] }
            v[c] = v[p].also { v[p] = v[c] }
            for (r in c + 1 until n) {
                val factor = m[r][c] / m[c][c]
                for (j in c until n) m[r][j] -= factor * m[c][j]
                v[r] -= factor * v[c]
            }
        }
        val x = DoubleArray(n)
        for (r in n - 1 downTo 0) {
            var s = v[r]
            for (j in r + 1 until n) s -= m[r][j] * x[j]
            x[r] = s / m[r][r]
        }
        return x
    }
}
