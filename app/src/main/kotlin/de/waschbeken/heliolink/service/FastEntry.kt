package de.waschbeken.heliolink.service

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.app.NotificationCompat
import de.waschbeken.heliolink.R
import de.waschbeken.heliolink.app
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Entries without opening the app: from the buttons of the lasting notification and from the quick
 * settings tile. A quiet notification confirms each and offers to undo it for a few seconds.
 */
object FastEntry {
    const val ACTION_ADD = "de.waschbeken.heliolink.ENTRY_ADD"
    const val ACTION_UNDO = "de.waschbeken.heliolink.ENTRY_UNDO"
    private const val EXTRA_TAG = "tag"
    private const val EXTRA_ID = "id"
    private const val REQUEST = 4340
    private const val UNDO_MS = 15_000L

    /** A second tap this soon after the first is the same one. */
    private const val SAME_TAP_SECONDS = 3

    private fun clock(ts: Long) = Instant.ofEpochSecond(ts).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

    fun addIntent(context: Context, tag: String, index: Int): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST + 1 + index, Intent(context, FastEntryReceiver::class.java).setAction(ACTION_ADD).putExtra(EXTRA_TAG, tag),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Reads and writes the database: not on the main thread. */
    fun add(context: Context, tag: String, now: Long = System.currentTimeMillis() / 1000) {
        val app = context.app
        if (app.db.events(now - SAME_TAP_SECONDS, now + 1).any { it.tag == tag }) return
        val id = app.db.addEvent(now, tag)
        app.repo.dataChanged()
        Notifications.createChannels(context)
        val undo = PendingIntent.getBroadcast(
            context, REQUEST, Intent(context, FastEntryReceiver::class.java).setAction(ACTION_UNDO).putExtra(EXTRA_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, Notifications.CHANNEL_ENTRIES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("$tag um ${clock(now)} eingetragen")
            .setTimeoutAfter(UNDO_MS)
            .addAction(0, "Rückgängig", undo)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java).notify(Notifications.ID_ENTRY, n)
        } catch (_: SecurityException) {
            // Notifications not permitted; the entry is saved anyway.
        }
    }

    /** Off the main thread, too. */
    fun handle(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_ADD -> intent.getStringExtra(EXTRA_TAG)?.let { add(context, it) }
            ACTION_UNDO -> {
                context.app.db.deleteEvent(intent.getLongExtra(EXTRA_ID, -1))
                context.app.repo.dataChanged()
                context.getSystemService(NotificationManager::class.java).cancel(Notifications.ID_ENTRY)
            }
        }
    }

    /** "zuletzt 14:32", if it was entered today. */
    fun lastToday(context: Context, tag: String): String? {
        val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        return context.app.db.events(start, System.currentTimeMillis() / 1000 + 1).lastOrNull { it.tag == tag }?.let { "zuletzt ${clock(it.timestamp)}" }
    }
}

class FastEntryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Null only when the receiver is called directly (tests) instead of by Android.
        val pending: PendingResult? = goAsync()
        kotlin.concurrent.thread(name = "fast-entry") {
            try {
                FastEntry.handle(context, intent)
            } finally {
                pending?.finish()
            }
        }
    }
}

/** Quick settings tile: enters the first of the chosen entries at this moment. */
class EntryTile : TileService() {
    private val main = Handler(Looper.getMainLooper())

    override fun onStartListening() = refresh()

    override fun onClick() {
        val tag = app.prefs.fastTags.firstOrNull() ?: return
        kotlin.concurrent.thread(name = "fast-entry") {
            FastEntry.add(this, tag)
            main.post { refresh() }
        }
    }

    private fun refresh() {
        val tag = app.prefs.fastTags.firstOrNull()
        kotlin.concurrent.thread(name = "fast-entry") {
            val last = tag?.let { FastEntry.lastToday(this, it) }
            main.post {
                // Null once the panel is closed.
                val tile = qsTile ?: return@post
                tile.state = if (tag == null) Tile.STATE_UNAVAILABLE else Tile.STATE_INACTIVE
                tile.label = tag ?: "Eintragen"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = last ?: "eintragen"
                tile.updateTile()
            }
        }
    }
}
