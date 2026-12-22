package de.waschbeken.heliolink.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Plays mornings second by second against a strap that rings the alarms it was given. */
class WakeRunnerTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private val six = LocalDate.of(2026, 12, 22).atTime(6, 0).atZone(berlin).toEpochSecond()

    private inner class Morning(val reportsEnd: Boolean = true, val naturalEnd: Int = 30) : WakeRunner.Port {
        override var now = (six + 20) * 1000
        override val zone = berlin
        override var ready = true
        val strap = HashMap<Int, StrapAlarm>()
        val rings = ArrayList<String>()
        val logs = ArrayList<String>()
        var ended: String? = null
        var users = setOf(0)
        var timer: Long? = null
        val ends = HashMap<String, Int>()
        override var ownAlarms = emptySet<String>()
        var refusesDelete = false
        var deletes = 0
        /** Minute of the ring ("06:02") -> second at which the strap is tapped. */
        val taps = HashMap<String, Int>()
        private var ringing = six
        val runner = WakeRunner(this)

        /** Slots the strap does not take. */
        var refuses = emptySet<Int>()
        /** Seconds the find vibration ran, and when it is tapped off. */
        var vibrated = 0
        private var finding = false
        var finds = 0
        var waiting = 0L
        var rangBefore: Boolean? = null

        override fun send(alarm: StrapAlarm) {
            check(ready)
            if (alarm.position !in refuses) strap[alarm.position] = alarm
            runner.onStrapAlarms(strap.values.toList())
        }
        override fun delete(position: Int) { deletes++; if (!refusesDelete) strap.remove(position) }
        override fun find(on: Boolean) { check(ready); if (on) finds++; finding = on; if (!on) runner.onReport(FIND, null) }
        fun tapFind() { finding = false; runner.onReport(FIND, null) }
        override fun waitingFor(at: Long) { waiting = at }
        override fun schedule(delayMs: Long?) { timer = delayMs?.let { now + it } }
        override fun usedSlots() = users
        override fun ringEnd(kind: String) = ends[kind] ?: 0
        override fun setRingEnd(kind: String, seconds: Int) { ends[kind] = seconds }
        override fun started(count: Int, test: Boolean) = Unit
        override fun ended(reason: String, rang: Boolean) { ended = reason; rangBefore = rang }
        override fun log(text: String) { logs += text }

        fun clock(s: Long) = "%02d:%02d".format(Instant.ofEpochSecond(s).atZone(zone).hour, Instant.ofEpochSecond(s).atZone(zone).minute)

        fun run(seconds: Int, each: (Long) -> Unit = {}) = repeat(seconds) {
            now += 1000
            if (finding) vibrated++
            val s = now / 1000
            val t = Instant.ofEpochSecond(s).atZone(zone)
            if (t.second == 0) strap.values.toList().filter { it.enabled && it.hour == t.hour && it.minute == t.minute }.forEach {
                rings += clock(s)
                ringing = s
                strap[it.position] = it.copy(enabled = false)
                if (ready) runner.onReport("alarm", null)
            }
            each(s)
            timer?.takeIf { it <= now }?.let { timer = null; runner.tick() }
            val end = minOf(taps[clock(ringing)] ?: naturalEnd, naturalEnd)
            if (reportsEnd && ready && s == ringing + end) runner.onReport("alarm", null)
        }
    }

    @Test
    fun oneAlarmAMinuteUntilTheLast() {
        val m = Morning()
        m.runner.start(5, afterAlarm = true)
        m.run(10 * 60)
        assertEquals(listOf("06:01", "06:02", "06:03", "06:04", "06:05"), m.rings)
        assertEquals("das war der letzte", m.ended)
        assertFalse(m.runner.running)
        assertTrue(m.strap.isEmpty(), "aufgeräumt: ${m.strap}")
    }

    @Test
    fun stoppingEndsItAndTakesTheWaitingAlarmAway() {
        val m = Morning()
        m.runner.start(10, afterAlarm = true)
        // 06:02:30: the phone is unlocked
        m.run(10 * 60) { if (it == six + 150) m.runner.stop("Handy entsperrt") }
        assertEquals(listOf("06:01", "06:02"), m.rings)
        assertEquals("Handy entsperrt", m.ended)
        assertTrue(m.strap.isEmpty())
    }

    @Test
    fun tappingTheStrapStopsItOnceItKnowsHowLongAnAlarmRings() {
        val m = Morning()
        m.taps["06:02"] = 8
        m.runner.start(10, afterAlarm = true)
        m.run(10 * 60)
        // 06:00 and 06:01 rang out (30 s each), 06:02 was tapped after 8
        assertEquals(listOf("06:01", "06:02"), m.rings)
        assertEquals("am Strap angetippt (nach 8 s)", m.ended)
        assertEquals(30, m.ends["alarm"])

        // the next morning the user's own alarm is tapped off before the series would start
        val next = Morning()
        next.ends["alarm"] = 30
        next.now = (six + 6) * 1000
        next.runner.onReport("alarm", six)
        next.now = (six + 20) * 1000
        next.runner.start(5, afterAlarm = true)
        assertFalse(next.runner.running)
        assertTrue(next.logs.single().contains("angetippt"))
    }

    @Test
    fun withoutAKnownEndATapNeverStopsItByMistake() {
        // tapped right away, nothing learned: keeps ringing rather than letting you sleep in
        val m = Morning()
        m.taps["06:01"] = 10
        m.ends.clear()
        m.runner.start(3, afterAlarm = false)
        m.run(6 * 60)
        assertEquals(3, m.rings.size)
        // a strap that reports nothing at all
        val silent = Morning(reportsEnd = false)
        silent.runner.start(3, afterAlarm = true)
        silent.run(6 * 60)
        assertEquals(3, silent.rings.size)
    }

    @Test
    fun aBrokenConnectionLeavesAtMostTheWaitingAlarm() {
        val m = Morning()
        m.runner.start(10, afterAlarm = true)
        m.run(20 * 60) { if (it == six + 90) m.ready = false }
        // 06:02 was already on the strap
        assertEquals(listOf("06:01", "06:02"), m.rings)
        assertEquals("Zeit abgelaufen", m.ended)
        // back again: the strap lists the leftovers, they are not the user's and get removed
        m.ready = true
        val user = StrapAlarm(0, true, false, 6, 0, StrapAlarm.WEEKDAYS)
        assertEquals(listOf(user), m.runner.onStrapAlarms(listOf(user) + m.strap.values))
        assertTrue(m.strap.isEmpty())
        assertEquals(listOf(user), m.runner.onStrapAlarms(listOf(user)))
        assertTrue(m.ownAlarms.isEmpty())
    }

    @Test
    fun aShortDropOnlySkipsAMinute() {
        val m = Morning()
        m.runner.start(4, afterAlarm = true)
        m.run(10 * 60) {
            if (it == six + 70) m.ready = false
            if (it == six + 130) m.ready = true
        }
        assertEquals(listOf("06:01", "06:03", "06:04"), m.rings.take(3))
    }

    /** Half an hour before six: [steps] steps in the minutes [from]..[to] before the alarm. */
    private fun halfHour(steps: Int, from: Int, to: Int) = (1..30).map { m ->
        val walking = m in to..from
        ActivitySample(six - m * 60L, if (walking) 1 else ActivitySample.KIND_SLEEP, 0, if (walking) steps else 0, 60, 0, 0, 0)
    }

    @Test
    fun whoeverIsUpAlreadyHearsNoFurtherAlarm() {
        // Smart Wake woke at 05:45, since then walking about
        val m = Morning()
        m.runner.start(5, afterAlarm = true)
        m.run(5)
        m.runner.onActivity(halfHour(steps = 30, from = 14, to = 2))
        m.run(5 * 60)
        assertTrue(m.rings.isEmpty())
        assertEquals("du warst schon auf", m.ended)

        // the bathroom at 05:35 and back to bed: keeps waking
        val asleep = Morning()
        asleep.runner.start(2, afterAlarm = true)
        asleep.run(5)
        asleep.runner.onActivity(halfHour(steps = 25, from = 25, to = 23))
        asleep.run(5 * 60)
        assertEquals(2, asleep.rings.size)

        // a slow transfer: one more rings, then it is over
        val late = Morning()
        late.runner.start(5, afterAlarm = true)
        late.run(60)
        late.runner.onActivity(halfHour(steps = 30, from = 14, to = 2))
        late.run(5 * 60)
        assertEquals(1, late.rings.size)
    }

    @Test
    fun neverTouchesTheUsersAlarms() {
        val full = Morning()
        full.users = (0..9).toSet()
        full.runner.start(2, afterAlarm = true)
        full.run(5 * 60)
        // no slot for an alarm: it vibrates all the same
        assertEquals(2, full.finds)
        assertTrue(full.strap.isEmpty())

        val m = Morning()
        m.runner.start(5, afterAlarm = true)
        m.run(15)
        val slot = m.strap.keys.single()
        // the user saves an alarm in the very slot the series uses
        m.runner.release(slot)
        val users = StrapAlarm(slot, true, false, 9, 0, 0)
        m.strap[slot] = users
        assertEquals(listOf(users), m.runner.onStrapAlarms(m.strap.values.toList()))
        m.runner.stop("ausgeschaltet")
        assertEquals(users, m.strap[slot])
    }

    @Test
    fun aStrapThatRefusesToDeleteIsNotAskedInALoop() {
        val m = Morning()
        m.refusesDelete = true
        m.runner.start(2, afterAlarm = true)
        m.run(15)
        m.runner.stop("ausgeschaltet")
        val asked = m.deletes
        repeat(20) { m.runner.onStrapAlarms(m.strap.values.toList()) }
        assertEquals(asked, m.deletes)
    }

    @Test
    fun aRefusedSlotIsReplacedAndThenTheFindVibration() {
        val m = Morning()
        m.refuses = setOf(1)
        m.runner.start(3, afterAlarm = true)
        m.run(6 * 60)
        assertEquals(3, m.rings.size, "${m.rings} ${m.logs}")
        assertTrue(m.logs.any { "Platz 2 nicht angenommen" in it })
        assertEquals(0, m.finds)

        val never = Morning()
        never.refuses = (0..9).toSet()
        never.runner.start(3, afterAlarm = true)
        never.run(6 * 60)
        assertTrue(never.rings.isEmpty())
        assertEquals(3, never.finds)
        assertEquals("das war der letzte", never.ended)
    }

    @Test
    fun vibratesFortySecondsAMinuteUntilStopped() {
        val m = Morning()
        m.runner.start(3, afterAlarm = true, byFind = true)
        m.run(5 * 60)
        assertEquals(3, m.finds)
        assertEquals(3 * 40, m.vibrated)
        assertEquals("das war der letzte", m.ended)
        assertTrue(m.strap.isEmpty())

        // tapped off in the second round: its own ending does not count, this does
        val tapped = Morning()
        tapped.runner.start(5, afterAlarm = true, byFind = true)
        var second = 0L
        tapped.run(5 * 60) {
            if (tapped.finds == 2 && second == 0L) second = it
            if (second != 0L && it == second + 10) tapped.tapFind()
        }
        assertEquals(2, tapped.finds)
        assertEquals("am Strap gestoppt", tapped.ended)

        // unlocking stops the vibration at once
        val unlocked = Morning()
        unlocked.runner.start(5, afterAlarm = true, byFind = true)
        unlocked.run(5 * 60) { if (it == six + 45) unlocked.runner.awake("Handy entsperrt") }
        assertEquals(1, unlocked.finds)
        assertTrue(unlocked.vibrated < 15, "${unlocked.vibrated}")
    }

    @Test
    fun aTestGoesOnWhenThePhoneIsUnlocked() {
        val m = Morning()
        m.now = (six + 5) * 1000
        m.runner.start(3, afterAlarm = false)
        assertEquals(six + 60, m.waiting)
        m.run(10 * 60) { if (it == six + 40) m.runner.awake("Handy entsperrt") }
        assertEquals(3, m.rings.size)
        assertEquals(true, m.rangBefore)
        // stopped before anything was due: nothing to ask about
        val early = Morning()
        early.now = (six + 5) * 1000
        early.runner.start(3, afterAlarm = false)
        early.run(20)
        early.runner.stop("ausgeschaltet")
        assertEquals(false, early.rangBefore)
    }
}
