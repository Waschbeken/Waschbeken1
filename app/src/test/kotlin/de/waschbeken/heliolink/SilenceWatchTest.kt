package de.waschbeken.heliolink

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.waschbeken.heliolink.service.Notifications
import de.waschbeken.heliolink.service.SilenceReceiver
import de.waschbeken.heliolink.service.SilenceWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/** Hours without data from the strap are told, once, and not when everything is meant to be quiet. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SilenceWatchTest {
    private val app get() = ApplicationProvider.getApplicationContext<HelioApp>()
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val shown get() = notifications.getNotification(Notifications.ID_SILENCE)
    private fun at(h: Int) = LocalDate.of(2026, 12, 7).atTime(h, 0).atZone(ZoneId.systemDefault())

    @Before
    fun lastSyncAtNoon() {
        app.prefs.deviceAddress = "AA:BB:CC:DD:EE:FF"
        app.prefs.authKeyHex = "00112233445566778899aabbccddeeff"
        app.prefs.lastSync = at(12).toInstant().toEpochMilli()
    }

    @Test
    fun toldOnceUntilTheStrapDeliversAgain() {
        SilenceWatch.check(app, at(14))
        assertNull(shown)
        SilenceWatch.check(app, at(15))
        assertEquals("Seit 3 h 0 min nichts vom Strap", shadowOf(shown).contentTitle.toString())
        SilenceWatch.delivered(app)
        assertNull(shown)
        SilenceWatch.check(app, at(16))
        assertNull("dieselbe Lücke", shown)
        // before going to bed it is worth saying again
        SilenceWatch.check(app, at(21))
        assertTrue(shadowOf(shown).contentText.toString().contains("Nacht"))
    }

    @Test
    fun quietWhenPausedOrSwitchedOff() {
        app.prefs.connectionPaused = true
        SilenceWatch.check(app, at(18))
        app.prefs.connectionPaused = false
        app.prefs.silenceAlert = false
        SilenceWatch.check(app, at(18))
        assertNull(shown)
    }

    @Test
    fun plansTheNextCheckItself() {
        SilenceReceiver().onReceive(app, Intent(app, SilenceReceiver::class.java))
        assertNotNull(shadowOf(app.getSystemService(AlarmManager::class.java)).nextScheduledAlarm)
    }
}
