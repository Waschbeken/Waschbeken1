package de.waschbeken.heliolink.core

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AnalysisTest {
    private val zone = ZoneId.of("Europe/Berlin")

    private fun minute(t: Long, kind: Int, hr: Int = 60, deep: Int = 0, rem: Int = 0, steps: Int = 0) =
        ActivitySample(t, kind, 0, steps, hr, 0, deep, rem)

    @Test
    fun detectsNightWithStagesAndShortWakePhase() {
        val start = LocalDate.of(2026, 10, 28).atTime(23, 0).atZone(zone).toEpochSecond()
        val samples = ArrayList<ActivitySample>()
        for (m in 0 until 480) {
            val t = start + m * 60
            samples += when {
                m in 200..210 -> minute(t, 1, hr = 70) // woke up for 11 minutes
                m < 100 -> minute(t, 120, deep = 50)
                m < 300 -> minute(t, 120)
                else -> minute(t, 120, rem = 60)
            }
        }
        samples += minute(start + 480 * 60, 1, steps = 30)
        val sessions = SleepAnalyzer.sessions(samples)
        assertEquals(1, sessions.size)
        val night = assertNotNull(SleepAnalyzer.nightOf(LocalDate.of(2026, 10, 29), sessions, zone))
        assertEquals(100, night.minutes(SleepStage.DEEP))
        assertEquals(11, night.minutes(SleepStage.AWAKE))
        assertEquals(180, night.minutes(SleepStage.REM))
        assertTrue(night.score in 60..100)
    }

    @Test
    fun zones() {
        val max = HeartRateZones.maxHeartRate(30)
        assertEquals(187, max)
        assertEquals(-1, HeartRateZones.zoneOf(80, max))
        assertEquals(2, HeartRateZones.zoneOf(140, max))
        assertEquals(4, HeartRateZones.zoneOf(180, max))
    }
}

class SleepScoreTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val evening = LocalDate.of(2026, 11, 2).atTime(23, 0).atZone(zone).toEpochSecond()

    private fun night(asleep: Int, deep: Int, rem: Int, awake: Int, goal: Int, start: Long = evening): SleepSession {
        val stages = ArrayList<Pair<Long, SleepStage>>()
        var t = start
        repeat(deep) { stages += t to SleepStage.DEEP; t += 60 }
        repeat(rem) { stages += t to SleepStage.REM; t += 60 }
        repeat(asleep - deep - rem) { stages += t to SleepStage.LIGHT; t += 60 }
        repeat(awake) { stages += t to SleepStage.AWAKE; t += 60 }
        return SleepSession(start, t, stages, null, null, estimated = true, goalMinutes = goal, zone = zone)
    }

    @Test
    fun shortNightCannotScoreHigh() {
        // 5:56 h with a goal of 7:30 and good-looking phases
        val s = night(356, 55, 47, 5, 450).score
        assertTrue(s in 55..68, "score $s")
    }

    @Test
    fun fullNightAtGoalScoresHigh() {
        val s = night(460, 90, 95, 10, 450).score
        assertTrue(s >= 90, "score $s")
    }

    @Test
    fun veryLongNightLosesDurationPoints() {
        // 12:16 h with a goal of 7:30: 10 % deep, 32 % REM, hardly awake
        val n = night(736, 77, 239, 5, 450)
        val duration = n.scoreParts.first { it.first == "Dauer" }
        assertTrue(duration.second in 36..40, "Dauer $duration")
        assertTrue(n.score in 78..84, "score ${n.score}")
        // up to 1.5 h above the goal still counts fully
        val full = night(540, 100, 110, 10, 450).scoreParts.first()
        assertEquals(full.third, full.second)
    }

    @Test
    fun partsAddUpToTheScore() {
        val n = night(420, 80, 90, 20, 450)
        assertEquals(SleepScore.factors.size, n.scoreParts.size)
        assertEquals(n.estimatedScore, n.scoreParts.sumOf { it.second })
        assertEquals(100, n.scoreParts.sumOf { it.third })
    }

    @Test
    fun countsWakingsInsideTheNightOnly() {
        val a = SleepStage.AWAKE
        val l = SleepStage.LIGHT
        val d = SleepStage.DEEP
        // awake before falling asleep and after waking up does not count
        assertEquals(2, SleepScore.wakings(listOf(a, l, l, a, a, l, d, d, a, l, a)))
        assertEquals(0, SleepScore.wakings(listOf(a, a, l, l, a)))
    }

    @Test
    fun deepStretchToleratesOneMinuteBreaks() {
        val l = SleepStage.LIGHT
        val d = SleepStage.DEEP
        // 3 deep, 1 light, 2 deep = one stretch of 6; two light end it; then 1 deep
        assertEquals(3.5, SleepScore.deepStretch(listOf(d, d, d, l, d, d, l, l, d)), 1e-9)
        assertEquals(0.0, SleepScore.deepStretch(listOf(l, l)), 1e-9)
    }

    @Test
    fun brokenNightScoresLowerThanCalmOne() {
        val calm = night(450, 90, 90, 10, 450)
        // the same minutes, but awake six times in between and deep sleep in small pieces
        val stages = ArrayList<Pair<Long, SleepStage>>()
        var t = evening
        repeat(6) {
            repeat(15) { stages += t to SleepStage.DEEP; t += 60 }
            repeat(15) { stages += t to SleepStage.REM; t += 60 }
            repeat(45) { stages += t to SleepStage.LIGHT; t += 60 }
            repeat(2) { stages += t to SleepStage.AWAKE; t += 60 }
        }
        val broken = SleepSession(evening, t, stages, null, null, goalMinutes = 450, zone = zone)
        assertTrue(broken.score < calm.score - 5, "broken ${broken.score} calm ${calm.score}")
        assertTrue(broken.scoreParts.first { it.first == "Wachphasen" }.second < 7)
    }

    @Test
    fun lateNightCostsPoints() {
        val early = night(450, 90, 90, 10, 450)
        val late = night(450, 90, 90, 10, 450, start = evening + 3 * 3600) // 02:00
        assertTrue(late.score < early.score, "late ${late.score} early ${early.score}")
        assertEquals("Einschlafzeit", late.scoreParts.last().first)
        assertTrue(late.scoreParts.last().second < late.scoreParts.last().third)
    }

    /** Nights that differ in length, phases, wakings and bedtime. */
    private fun varied(random: kotlin.random.Random): SleepSession {
        val stages = ArrayList<Pair<Long, SleepStage>>()
        val start = evening + random.nextInt(-90, 200) * 60L
        var t = start
        val blocks = random.nextInt(3, 7)
        repeat(blocks) {
            repeat(random.nextInt(5, 35)) { stages += t to SleepStage.DEEP; t += 60 }
            repeat(random.nextInt(30, 80)) { stages += t to SleepStage.LIGHT; t += 60 }
            repeat(random.nextInt(5, 30)) { stages += t to SleepStage.REM; t += 60 }
            if (random.nextInt(3) > 0) repeat(random.nextInt(1, 25)) { stages += t to SleepStage.AWAKE; t += 60 }
        }
        return SleepSession(start, t, stages, null, null, goalMinutes = 450, zone = zone)
    }

    @Test
    fun learnsTheStrapsWeighting() {
        val random = kotlin.random.Random(7)
        // a strap that cares more about duration and less about REM than the defaults
        val strap = listOf(65.0, 10.0, 3.0, 8.0, 5.0, 4.0, 5.0)
        val nights = (0 until 40).map {
            val n = varied(random)
            val f = SleepScore.features(n)
            val score = (strap.indices.sumOf { strap[it] * f[it] } + random.nextDouble(-2.0, 2.0)).toInt().coerceIn(1, 100)
            n.copy(strapScore = score)
        }
        val weights = SleepScore.calibrate(nights)
        assertTrue(weights.calibrated)
        assertEquals(40, weights.nights)
        assertTrue(weights.values.all { it >= 0.0 })
        val error = assertNotNull(weights.meanError)
        val before = nights.map { kotlin.math.abs(it.estimatedScore - it.strapScore!!) }.average()
        val after = nights.map { kotlin.math.abs(it.copy(scoreWeights = weights).estimatedScore - it.strapScore!!) }.average()
        assertTrue(error < 4.0, "mean error $error")
        assertTrue(after < before, "after $after before $before")
        // duration counts more than with the defaults, REM less
        assertTrue(weights.values[0] > 50.0, "Dauer ${weights.values[0]}")
        assertTrue(weights.values[2] < 12.0, "REM ${weights.values[2]}")
    }

    @Test
    fun fewStrapNightsKeepTheDefaults() {
        val random = kotlin.random.Random(3)
        val nights = (0 until 3).map { varied(random).copy(strapScore = 80) }
        val weights = SleepScore.calibrate(nights)
        assertTrue(!weights.calibrated)
        assertEquals(3, weights.nights)
        assertEquals(SleepScore.Weights.DEFAULT.values, weights.values)
    }
}
