package de.waschbeken.heliolink.core

import java.time.ZonedDateTime

/**
 * "Mehrere Wecker hintereinander": after an alarm rang, the app puts another one-time alarm on the
 * strap for the next full minute, and so on until you stop it. They are real alarms of the strap,
 * so tapping the strap silences them. Only the next one is ever on the strap: if the connection
 * breaks, at most that one still rings.
 */
object WakeSeries {
    /** The strap gets an alarm at least this many seconds before it rings. */
    const val LEAD_SECONDS = 10L

    /** Seconds after a ring began at which the next alarm is sent. */
    const val SEND_AFTER_SECONDS = 20L

    /** The next full minute that leaves enough time to send the alarm (epoch seconds). */
    fun nextRing(now: Long): Long {
        val next = (now / 60 + 1) * 60
        return if (next - now < LEAD_SECONDS) next + 60 else next
    }

    fun alarm(position: Int, at: ZonedDateTime) =
        StrapAlarm(position, enabled = true, smart = false, hour = at.hour, minute = at.minute, repetition = 0)

    /**
     * Up to two free slots, from the last one, which users reach last. Two, so the next alarm does
     * not overwrite the one that is still ringing.
     */
    fun freeSlots(used: Set<Int>): List<Int> = (StrapAlarm.SLOTS - 1 downTo 0).filter { it !in used }.take(2)

    /** "slot:hour:minute", to tell the alarms of the series from the user's. */
    fun key(a: StrapAlarm) = "${a.position}:${a.hour}:${a.minute}"

    /** Whether [a] was put on the strap by the series: one of the remembered [keys], or in one of its [slots] while it runs. */
    fun isOwn(a: StrapAlarm, keys: Set<String>, slots: List<Int> = emptyList()) = a.repetition == 0 && (key(a) in keys || a.position in slots)

    /**
     * Whether the user was up before the alarm at [alarmAt] (epoch seconds), e.g. because Smart Wake
     * had woken them earlier: walked a good bit in the half hour before, or still moved about in the
     * last ten minutes. A trip to the bathroom and back to sleep does not count.
     */
    fun wasUp(samples: List<ActivitySample>, alarmAt: Long): Boolean {
        val before = samples.filter { it.timestamp in alarmAt - 30 * 60 until alarmAt && !it.notWorn }
        return before.sumOf { it.steps } >= 100 || before.filter { it.timestamp >= alarmAt - 10 * 60 }.sumOf { it.steps } >= 20
    }

    /** Endpoints that talk all the time (connection, steps, pulse, battery) and say nothing about an alarm. */
    private val chatter = setOf(Endpoint.CONNECTION, Endpoint.STEPS, Endpoint.HEART_RATE, Endpoint.BATTERY)

    /** Short messages worth noting while alarms ring: they show what the strap reports when it is tapped. */
    fun worthLogging(endpoint: Int, payload: ByteArray) = endpoint !in chatter && payload.size <= 12
}

/**
 * Was a ringing alarm tapped off? The strap has no message known to mean that. But if it reports the
 * end of an alarm, an alarm left alone always ends after the same time, a tapped one earlier. So the
 * longest time seen so far is remembered, and only a clearly earlier end counts as a tap. As long as
 * nothing is known, nothing counts: better one alarm too many than sleeping in.
 */
object AlarmTap {
    /** Reports right at the start belong to the alarm beginning. */
    private const val START_SECONDS = 2
    private const val MARGIN_SECONDS = 3

    /** [offset]: seconds since the alarm began; [longest]: longest seen so far, 0 = none. */
    fun isTap(offset: Int, longest: Int) = offset > START_SECONDS && longest > 0 && offset < longest - MARGIN_SECONDS

    fun learn(offset: Int, longest: Int) = if (offset > START_SECONDS) maxOf(offset, longest) else longest
}

/**
 * Runs the series. Everything it needs from the phone and the strap comes through [Port]; all calls
 * come from one thread.
 */
class WakeRunner(private val port: Port) {
    companion object {
        const val FIRST_PAUSE_MS = 15_000L
    }

    interface Port {
        /** Epoch milliseconds. */
        val now: Long
        val zone: java.time.ZoneId

        /** Connected and logged in. */
        val ready: Boolean
        fun send(alarm: StrapAlarm)
        fun delete(position: Int)

        /** Calls [tick] after [delayMs]; replaces the call planned before, null only cancels it. */
        fun schedule(delayMs: Long?)

        /** Slots taken by the user's alarms. */
        fun usedSlots(): Set<Int>

        /** Remembered beyond a restart of the app: alarms ([WakeSeries.key]) put on the strap and not seen gone yet. */
        var ownAlarms: Set<String>

        /** Remembered: longest time until the strap reported the end of an alarm, per kind of report (see [AlarmTap]). */
        fun ringEnd(kind: String): Int
        fun setRingEnd(kind: String, seconds: Int)
        fun started(count: Int)
        fun ended(reason: String)
        fun log(text: String)
    }

    var running = false
        private set
    private var left = 0
    private var slots = emptyList<Int>()

    /** When the last alarm began to ring and when the one waiting on the strap will (epoch seconds, 0 = none). */
    private var last = 0L
    private var next = 0L
    private var giveUp = 0L

    /** The user's alarm the series follows (epoch seconds), 0 = just trying it out. */
    private var followed = 0L

    /** An alarm (epoch seconds) that was tapped off before the series started. */
    private var tappedOff = 0L

    /** Our own changes make the strap report changed alarms, too. */
    private var lastWrite = 0L

    /** [afterAlarm]: an alarm of the user began to ring this minute. */
    fun start(count: Int, afterAlarm: Boolean) {
        val now = port.now / 1000
        if (count <= 0) return
        if (!port.ready) return port.log("Wecker: Strap nicht verbunden, es bleibt bei einem Wecker")
        if (afterAlarm && tappedOff == now / 60 * 60) return port.log("Wecker: schon am Strap angetippt, kein weiterer")
        if (!running) slots = WakeSeries.freeSlots(port.usedSlots())
        if (slots.isEmpty()) return port.log("Wecker: alle ${StrapAlarm.SLOTS} Weckerplätze belegt, es bleibt bei einem Wecker")
        running = true
        left = count
        followed = if (afterAlarm) now / 60 * 60 else 0
        last = followed
        next = 0
        giveUp = now + (count + 1) * 60L
        port.started(count)
        // A moment for the strap's latest minutes to arrive: whoever is up already hears no further alarm.
        if (afterAlarm) port.schedule(FIRST_PAUSE_MS) else tick()
    }

    /** The minutes before the alarm have arrived. */
    fun onActivity(samples: List<ActivitySample>) {
        if (running && followed > 0 && WakeSeries.wasUp(samples, followed)) stop("du warst schon auf")
    }

    /** Sends the next alarm, always shortly after the one before began to ring. */
    fun tick() {
        if (!running) return
        if (left <= 0) return stop("das war der letzte")
        val now = port.now / 1000
        if (now >= giveUp) return stop("Zeit abgelaufen")
        if (!port.ready) return port.schedule(5_000)
        if (slots.isEmpty()) return stop("kein Weckerplatz mehr frei")
        if (next in 1..now) last = next
        val at = WakeSeries.nextRing(now)
        val alarm = WakeSeries.alarm(slots[left % slots.size], java.time.Instant.ofEpochSecond(at).atZone(port.zone))
        port.ownAlarms = port.ownAlarms.filterNot { it.startsWith("${alarm.position}:") }.toSet() + WakeSeries.key(alarm)
        lastWrite = port.now
        port.send(alarm)
        next = at
        left--
        // after the last one: let it ring before cleaning up
        port.schedule((at + if (left > 0) WakeSeries.SEND_AFTER_SECONDS else 60) * 1000 - port.now)
    }

    fun stop(reason: String) {
        if (!running) return
        running = false
        left = 0
        slots = emptyList()
        last = 0
        next = 0
        port.schedule(null)
        remove(port.ownAlarms.mapNotNull { it.substringBefore(':').toIntOrNull() })
        port.ended(reason)
    }

    /** Without a connection they stay remembered and are removed once the strap lists them again. */
    private fun remove(positions: List<Int>) {
        if (positions.isEmpty() || !port.ready) return
        lastWrite = port.now
        positions.forEach { port.delete(it) }
    }

    /** The strap's list of alarms. Returns the user's; those of the series are kept apart and removed once it is over. */
    fun onStrapAlarms(alarms: List<StrapAlarm>): List<StrapAlarm> {
        val (own, users) = alarms.partition { WakeSeries.isOwn(it, port.ownAlarms, slots) }
        if (!running && port.ownAlarms.isNotEmpty()) {
            port.ownAlarms = own.map { WakeSeries.key(it) }.toSet()
            // Not again and again, should the strap refuse.
            if (port.now - lastWrite > 30_000) remove(own.map { it.position })
        }
        return users
    }

    /** The user saved an alarm in this slot: it is theirs now. */
    fun release(position: Int) {
        slots = slots - position
        if (port.ownAlarms.any { it.startsWith("$position:") }) {
            port.ownAlarms = port.ownAlarms.filterNot { it.startsWith("$position:") }.toSet()
        }
    }

    /**
     * The strap reported something that may be the end of a ringing alarm ([kind] keeps the
     * different reports apart). [userAlarm]: when the user's alarm rings that the series would
     * follow (epoch seconds), if it has not started yet.
     */
    fun onReport(kind: String, userAlarm: Long?) {
        // an answer to what the app itself just did
        if (port.now - lastWrite < 3_000) return
        val now = port.now / 1000
        val ring = when {
            !running -> userAlarm ?: return
            next in 1..now -> next
            else -> last
        }
        val offset = now - ring
        if (ring <= 0 || offset !in 0..59) return
        val longest = port.ringEnd(kind)
        if (AlarmTap.isTap(offset.toInt(), longest)) {
            if (running) stop("am Strap angetippt (nach $offset s)") else tappedOff = ring
            return
        }
        val learned = AlarmTap.learn(offset.toInt(), longest)
        if (learned != longest) port.setRingEnd(kind, learned)
    }
}
