package de.waschbeken.heliolink

import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.waschbeken.heliolink.service.FastEntry
import de.waschbeken.heliolink.service.Notifications
import de.waschbeken.heliolink.service.StrapService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Entries from the notification's buttons and the tile, without opening the app. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FastEntryTest {
    private val app get() = ApplicationProvider.getApplicationContext<HelioApp>()
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))
    private fun entries() = app.db.events(0, Long.MAX_VALUE).map { it.tag }

    @Test
    fun oneTapIsOneEntryAndCanBeUndone() {
        val now = System.currentTimeMillis() / 1000
        FastEntry.add(app, "Nikotin", now)
        FastEntry.add(app, "Nikotin", now + 1) // the same tap twice
        FastEntry.add(app, "Koffein", now + 1)
        assertEquals(listOf("Nikotin", "Koffein"), entries())
        assertTrue(FastEntry.lastToday(app, "Nikotin")!!.startsWith("zuletzt "))
        assertNull(FastEntry.lastToday(app, "Alkohol"))

        // "Rückgängig" takes the last one away
        val undo = notifications.getNotification(Notifications.ID_ENTRY).actions.single()
        assertEquals("Rückgängig", undo.title)
        FastEntry.handle(app, shadowOf(undo.actionIntent).savedIntent)
        assertEquals(listOf("Nikotin"), entries())
        assertNull(notifications.getNotification(Notifications.ID_ENTRY))

        FastEntry.add(app, "Nikotin", now + 60)
        assertEquals(listOf("Nikotin", "Nikotin"), entries())
    }

    @Test
    fun theLastingNotificationHasTheChosenButtons() {
        assertEquals(listOf("Nikotin"), app.prefs.fastTags)
        app.prefs.fastTags = listOf("Koffein", "Nikotin", "Essen")
        assertEquals("höchstens zwei", listOf("Koffein", "Nikotin"), app.prefs.fastTags)
        val service = Robolectric.buildService(StrapService::class.java, Intent()).create().startCommand(0, 1)
        val shown = shadowOf(service.get()).lastForegroundNotification
        assertEquals(listOf("Koffein", "Nikotin", "Beenden"), shown.actions.map { it.title })
        // each button carries its own entry
        FastEntry.handle(app, shadowOf(shown.actions[1].actionIntent).savedIntent)
        FastEntry.handle(app, shadowOf(shown.actions[0].actionIntent).savedIntent)
        assertEquals(listOf("Nikotin", "Koffein"), entries())
        app.prefs.fastTags = emptyList()
        assertTrue(app.prefs.fastTags.isEmpty())
        service.destroy()
    }
}
