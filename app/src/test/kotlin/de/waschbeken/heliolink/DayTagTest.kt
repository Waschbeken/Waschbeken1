package de.waschbeken.heliolink

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.waschbeken.heliolink.core.ActivitySample
import de.waschbeken.heliolink.data.Queries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** "Heute gekifft" without a time: stored per day, counted for the night after, start guessed from the pulse. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DayTagTest {
    private val app get() = ApplicationProvider.getApplicationContext<HelioApp>()
    private val zone = ZoneId.systemDefault()

    @Test
    fun storedPerDayWithAnOptionalStart() {
        val day = LocalDate.now().toEpochDay()
        val before = app.db.generation
        app.db.setDayTag(day, "Gekifft", true)
        app.db.setDayTag(day, "Gekifft", true) // twice is once
        assertTrue(app.db.generation > before)
        assertEquals(listOf("Gekifft"), app.db.dayTags(day, day).map { it.tag })
        assertNull(app.db.dayTags(day, day).single().start)
        app.db.setDayTagStart(day, "Gekifft", 1_765_900_000)
        assertEquals(1_765_900_000L, app.db.dayTags(day, day).single().start)
        app.db.setDayTag(day, "Gekifft", false)
        assertTrue(app.db.dayTags(day, day).isEmpty())
    }

    @Test
    fun guessesTheStartFromThePulseAtRest() {
        val day = LocalDate.now().minusDays(1)
        val samples = ArrayList<ActivitySample>()
        // a week of sitting at about 66 bpm, then the day with a raised pulse at rest from 19:30 to 21:30
        var t = day.minusDays(7).atTime(8, 0).atZone(zone).toEpochSecond()
        val end = day.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val raisedFrom = day.atTime(19, 30).atZone(zone).toEpochSecond()
        val raisedTo = day.atTime(21, 30).atZone(zone).toEpochSecond()
        while (t < end) {
            val hour = java.time.Instant.ofEpochSecond(t).atZone(zone).hour
            if (hour >= 8) {
                val hr = if (t in raisedFrom until raisedTo) 92 else 66 + (t / 60 % 5).toInt() - 2
                samples += ActivitySample(t, 1, 2, 0, hr, 0, 0, 0)
            }
            t += 60
        }
        app.db.insertActivity(samples)
        val guess = Queries.guessOnset(app.db, day, zone)
        assertNotNull(guess.baseline)
        assertNotNull(guess.onset)
        val onset = guess.onset!!
        assertTrue("start ${onset.start - raisedFrom}", kotlin.math.abs(onset.start - raisedFrom) <= 6 * 60)
    }

    @Test
    fun countsForTheNightAfterInTheSleepDiary() {
        DemoData.fill(app.db, days = 20)
        val today = LocalDate.now()
        listOf(3L, 6L, 9L).forEach { app.db.setDayTag(today.minusDays(it).toEpochDay(), "Gekifft", true) }
        val effect = Queries.tagEffects(app.db, zone).firstOrNull { it.tag == "Gekifft" }
        assertNotNull(effect)
        assertEquals(3, effect!!.nightsWith)
        // and the day page has something to compare
        val stats = Queries.dayStats(app.db, today.minusDays(15), today, zone)
        assertTrue(stats.isNotEmpty())
    }
}
