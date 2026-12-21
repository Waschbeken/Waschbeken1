package de.waschbeken.heliolink.core

import java.time.ZonedDateTime

/**
 * When to tell that the strap has delivered nothing for too long: after three hours, in the evening
 * already after one, so the night is not lost. Once per gap, and once more in the evening if it
 * still lasts; never at night.
 */
object Silence {
    private const val EVENING_FROM = 20

    /**
     * [lastSync]: last successful sync (epoch seconds, 0 = never), [intervalMinutes]: of the automatic
     * sync (0 = off), [toldFor]/[toldAt]: the lastSync of the gap last told about, and when.
     */
    fun shouldTell(now: ZonedDateTime, lastSync: Long, intervalMinutes: Int, toldFor: Long, toldAt: Long): Boolean {
        if (lastSync <= 0 || intervalMinutes <= 0 || now.hour !in 7..22) return false
        val evening = now.hour >= EVENING_FROM
        val limit = if (evening) maxOf(60, 2 * intervalMinutes) else maxOf(180, 3 * intervalMinutes)
        if ((now.toEpochSecond() - lastSync) / 60 < limit) return false
        if (toldFor != lastSync) return true
        val eveningStart = now.toLocalDate().atTime(EVENING_FROM, 0).atZone(now.zone).toEpochSecond()
        return evening && toldAt < eveningStart
    }
}
