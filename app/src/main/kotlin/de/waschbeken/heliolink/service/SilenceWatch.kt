package de.waschbeken.heliolink.service

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.waschbeken.heliolink.app
import de.waschbeken.heliolink.core.Silence
import java.time.ZonedDateTime

/**
 * Tells when the strap has delivered nothing for too long (see [Silence]). Checked every half hour
 * through Android's alarms rather than in the strap service, so it also notices when that one is
 * no longer running. It never wakes the phone for it.
 */
object SilenceWatch {
    private const val REQUEST = 4330
    private const val EVERY_MS = 30 * 60_000L

    fun schedule(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = PendingIntent.getBroadcast(
            context, REQUEST, Intent(context, SilenceReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        am.set(AlarmManager.RTC, System.currentTimeMillis() + EVERY_MS, pending)
    }

    fun check(context: Context, now: ZonedDateTime = ZonedDateTime.now()) {
        val app = context.app
        val prefs = app.prefs
        if (!prefs.silenceAlert || !prefs.isConfigured || prefs.connectionPaused) return
        val last = prefs.lastSync / 1000
        if (!Silence.shouldTell(now, last, prefs.autoSyncMinutes, prefs.silenceToldFor, prefs.silenceToldAt)) return
        prefs.silenceToldFor = last
        prefs.silenceToldAt = now.toEpochSecond()
        val gap = de.waschbeken.heliolink.ui.formatMinutes(((now.toEpochSecond() - last) / 60).toInt())
        val bluetoothOff = context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.isEnabled == false
        val state = app.repo.state.value
        val reason = when {
            bluetoothOff -> "Bluetooth ist aus."
            app.repo.controller == null -> "HelioLink lief nicht im Hintergrund. Tippen startet es wieder."
            !state.connected -> "Der Strap ist nicht verbunden. Ist er in der Nähe und geladen?"
            else -> "Der Strap ist verbunden, antwortet aber nicht. Schalte Bluetooth kurz aus und wieder an."
        }
        Notifications.show(
            context, Notifications.ID_SILENCE, Notifications.CHANNEL_ALERTS, "Seit $gap nichts vom Strap",
            reason + if (now.hour >= 20) " Sonst fehlt dir vielleicht die Nacht in der App." else "",
        )
    }

    /** The strap delivered: whatever was told no longer holds. */
    fun delivered(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(Notifications.ID_SILENCE)
    }
}

class SilenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        SilenceWatch.check(context)
        SilenceWatch.schedule(context)
    }
}
