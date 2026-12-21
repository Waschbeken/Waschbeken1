package de.waschbeken.heliolink

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.waschbeken.heliolink.core.StrapAlarm
import de.waschbeken.heliolink.service.StrapService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/** The real service around the series of alarms (the series itself: WakeRunnerTest). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WakeServiceTest {
    private val app get() = ApplicationProvider.getApplicationContext<HelioApp>()

    @Test
    fun withoutAConnectionItStaysAtTheUsersAlarm() {
        val service = Robolectric.buildService(StrapService::class.java).create()
        val alarm = StrapAlarm(0, true, false, 6, 0, StrapAlarm.WEEKDAYS)
        app.db.saveAlarm(alarm, "Arbeit", pending = false)

        service.get().startWakeBoost(5, afterAlarm = true)
        waitFor { app.repo.state.value.log.any { "nicht verbunden" in it } }
        assertFalse(app.repo.state.value.wakeBoost)
        assertTrue(app.prefs.wakeAlarms.isEmpty())
        assertEquals(listOf(alarm), app.db.alarms().map { it.alarm })
        service.destroy()
    }

    /** The service works on a thread of its own. */
    private fun waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < until) { "nichts passiert: ${app.repo.state.value.log}" }
            Thread.sleep(20)
        }
    }
}
