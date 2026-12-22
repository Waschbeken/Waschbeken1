package de.waschbeken.heliolink.core

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WakeSeriesTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val six = LocalDate.of(2026, 12, 22).atTime(6, 0).atZone(zone).toEpochSecond()

    @Test
    fun ringsAtTheNextFullMinuteWithTimeToSendIt() {
        assertEquals(six + 60, WakeSeries.nextRing(six + 20))
        assertEquals(six + 60, WakeSeries.nextRing(six + 50))
        // 9 seconds are too short to be sure: the minute after
        assertEquals(six + 120, WakeSeries.nextRing(six + 51))
        assertEquals(six + 60, WakeSeries.nextRing(six))
    }

    @Test
    fun usesFreeSlotsInTheOrderOfTheUsersAlarms() {
        assertEquals((2..9).toList(), WakeSeries.freeSlots(setOf(0, 1)))
        assertEquals(listOf(3, 7), WakeSeries.freeSlots((0..9).toSet() - setOf(3, 7)))
        assertEquals(listOf(4), WakeSeries.freeSlots((0..9).toSet() - 4))
        assertTrue(WakeSeries.freeSlots((0..9).toSet()).isEmpty())
    }

    @Test
    fun knowsItsOwnAlarms() {
        val own = WakeSeries.alarm(9, LocalDate.of(2026, 12, 22).atTime(6, 1).atZone(zone))
        assertEquals(StrapAlarm(9, true, false, 6, 1, 0), own)
        val keys = setOf(WakeSeries.key(own))
        // switched off by the strap after ringing: still ours
        assertTrue(WakeSeries.isOwn(own.copy(enabled = false), keys))
        // the user's alarms in the same slot or at the same time are not
        assertFalse(WakeSeries.isOwn(own.copy(repetition = StrapAlarm.WEEKDAYS), keys, listOf(9)))
        assertFalse(WakeSeries.isOwn(own.copy(minute = 30), keys))
        assertFalse(WakeSeries.isOwn(own.copy(position = 0), keys))
        // while the series runs its slots are its own, also just before the strap knows the new time
        assertTrue(WakeSeries.isOwn(own.copy(minute = 3), keys, listOf(9, 8)))
    }

    @Test
    fun onlyAClearlyEarlierEndIsATap() {
        // nothing known yet: never a tap
        assertFalse(AlarmTap.isTap(5, 0))
        var longest = 0
        for (offset in listOf(0, 30, 29, 31)) {
            assertFalse(AlarmTap.isTap(offset, longest), "$offset s")
            longest = AlarmTap.learn(offset, longest)
        }
        assertEquals(31, longest)
        assertTrue(AlarmTap.isTap(9, longest))
        // the report when an alarm begins is not a tap
        assertFalse(AlarmTap.isTap(0, longest))
        assertFalse(AlarmTap.isTap(2, longest))
    }

    @Test
    fun logsShortMessagesThatAreNotChatter() {
        assertTrue(WakeSeries.worthLogging(0x001a, byteArrayOf(7)))
        assertTrue(WakeSeries.worthLogging(AlarmCodec.ENDPOINT, byteArrayOf(0x0f, 1)))
        assertFalse(WakeSeries.worthLogging(0x0016, byteArrayOf(7)))
        assertFalse(WakeSeries.worthLogging(AlarmCodec.ENDPOINT, ByteArray(42)))
    }
}
