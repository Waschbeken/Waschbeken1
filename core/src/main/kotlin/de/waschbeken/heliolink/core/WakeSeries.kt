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

    /** Free slots from the first one, like the user's own alarms, of which the strap is known to take them. */
    fun freeSlots(used: Set<Int>): List<Int> = (0 until StrapAlarm.SLOTS).filter { it !in used }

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
 *
 * It rings with alarms of the strap, or – [byFind] – with the find vibration: 40 seconds of every
 * minute, below the 60 seconds after which the strap ends that by itself. The second way is used as
 * long as nobody has confirmed that the first one works, and when the strap does not take an alarm.
 */
class WakeRunner(private val port: Port) {
    companion object {
        const val FIRST_PAUSE_MS = 15_000L

        /** After this the strap must have listed an alarm it was sent. */
        const val CHECK_MS = 8_000L
        const val FIND_ON_MS = 40_000L
        const val FIND_OFF_MS = 20_000L
    }

    interface Port {
        /** Epoch milliseconds. */
        val now: Long
        val zone: java.time.ZoneId

        /** Connected and logged in. */
        val ready: Boolean
        fun send(alarm: StrapAlarm)
        fun delete(position: Int)

        /** The find vibration. */
        fun find(on: Boolean)

        /** Calls [tick] after [delayMs]; replaces the call planned before, null only cancels it. */
        fun schedule(delayMs: Long?)

        /** Slots taken by the user's alarms. */
        fun usedSlots(): Set<Int>

        /** Remembered beyond a restart of the app: alarms ([WakeSeries.key]) put on the strap and not seen gone yet. */
        var ownAlarms: Set<String>

        /** Remembered: longest time until the strap reported the end of an alarm, per kind of report (see [AlarmTap]). */
        fun ringEnd(kind: String): Int
        fun setRingEnd(kind: String, seconds: Int)
        fun started(count: Int, test: Boolean)

        /** The next one rings at [at] (epoch seconds). */
        fun waitingFor(at: Long)

        /** [rang]: at least one was due. */
        fun ended(reason: String, rang: Boolean)
        fun log(text: String)
    }

    var running = false
        private set

    /** Just trying it out: whether you are awake does not matter then. */
    var test = false
        private set
    private var byFind = false

    /** Epoch milliseconds since when the find vibration runs, 0 = not. */
    private var findSince = 0L

    /** The find vibration of the series runs right now. */
    val vibrating get() = findSince != 0L
    private var left = 0
    private var slots = emptyList<Int>()

    /** The alarm just sent, until the strap has listed it. */
    private var unchecked: StrapAlarm? = null
    private var listed = false
    private var refused = 0

    /** When the last alarm began to ring and when the one waiting on the strap will (epoch seconds, 0 = none). */
    private var last = 0L
    private var next = 0L
    private var giveUp = 0L

    /** The user's alarm the series follows (epoch seconds), 0 = just trying it out. */
    private var followed = 0L
    private var rang = false

    /** An alarm (epoch seconds) that was tapped off before the series started. */
    private var tappedOff = 0L

    /** Our own changes make the strap report changed alarms, too. */
    private var lastWrite = 0L

    /** [afterAlarm]: an alarm of the user began to ring this minute, otherwise it is a test. */
    fun start(count: Int, afterAlarm: Boolean, byFind: Boolean = false) {
        val now = port.now / 1000
        if (count <= 0) return
        if (!port.ready) return port.log("Wecker: Strap nicht verbunden, es bleibt bei einem Wecker")
        if (afterAlarm && tappedOff == now / 60 * 60) return port.log("Wecker: schon am Strap angetippt, kein weiterer")
        if (!running) slots = WakeSeries.freeSlots(port.usedSlots())
        endFind()
        this.byFind = byFind || slots.isEmpty()
        running = true
        test = !afterAlarm
        left = count
        unchecked = null
        refused = 0
        rang = false
        followed = if (afterAlarm) now / 60 * 60 else 0
        last = followed
        next = 0
        giveUp = now + (count + 1) * 60L
        port.started(count, test)
        // A moment for the strap's latest minutes to arrive: whoever is up already hears no further alarm.
        if (afterAlarm) port.schedule(FIRST_PAUSE_MS) else tick()
    }

    /** The minutes before the alarm have arrived. */
    fun onActivity(samples: List<ActivitySample>) {
        if (running && followed > 0 && WakeSeries.wasUp(samples, followed)) stop("du warst schon auf")
    }

    fun tick() {
        if (!running) return
        if (findSince != 0L) {
            endFind()
            return if (left <= 0) stop("das war der letzte") else port.schedule(FIND_OFF_MS)
        }
        val sent = unchecked
        if (sent != null) {
            unchecked = null
            if (listed) return port.schedule((next + if (left > 0) WakeSeries.SEND_AFTER_SECONDS else 60) * 1000 - port.now)
            port.log("Wecker: Strap hat Platz ${sent.position + 1} nicht angenommen")
            left++
            refused++
            next = 0
            slots = slots - sent.position
            if (slots.isEmpty() || refused >= 2) {
                port.log("Wecker: weiter mit der Such-Vibration")
                byFind = true
            }
        }
        if (left <= 0) return stop("das war der letzte")
        val now = port.now / 1000
        if (now >= giveUp) return stop("Zeit abgelaufen")
        if (!port.ready) return port.schedule(5_000)
        if (byFind) vibrate() else sendNext(now)
    }

    private fun vibrate() {
        findSince = port.now
        rang = true
        left--
        port.waitingFor(port.now / 1000)
        port.find(true)
        port.schedule(FIND_ON_MS)
    }

    private fun endFind() {
        if (findSince == 0L) return
        findSince = 0
        if (port.ready) port.find(false)
    }

    /** Sends the next alarm, always shortly after the one before began to ring. */
    private fun sendNext(now: Long) {
        if (slots.isEmpty()) {
            byFind = true
            return vibrate()
        }
        if (next in 1..now) last = next
        val at = WakeSeries.nextRing(now)
        // Two slots in turn, so the next alarm does not overwrite the one that is still ringing.
        val alarm = WakeSeries.alarm(slots[left % minOf(2, slots.size)], java.time.Instant.ofEpochSecond(at).atZone(port.zone))
        port.ownAlarms = port.ownAlarms.filterNot { it.startsWith("${alarm.position}:") }.toSet() + WakeSeries.key(alarm)
        lastWrite = port.now
        unchecked = alarm
        listed = false
        port.send(alarm)
        next = at
        left--
        port.waitingFor(at)
        port.schedule(CHECK_MS)
    }

    fun stop(reason: String) {
        if (!running) return
        val due = rang || next in 1..port.now / 1000 || (last > 0 && last != followed)
        running = false
        test = false
        endFind()
        left = 0
        slots = emptyList()
        unchecked = null
        last = 0
        next = 0
        port.schedule(null)
        remove(port.ownAlarms.mapNotNull { it.substringBefore(':').toIntOrNull() })
        port.ended(reason, due)
    }

    /** You are clearly awake; a test goes on. */
    fun awake(reason: String) {
        if (!test) stop(reason)
    }

    /** Without a connection they stay remembered and are removed once the strap lists them again. */
    private fun remove(positions: List<Int>) {
        if (positions.isEmpty() || !port.ready) return
        lastWrite = port.now
        positions.forEach { port.delete(it) }
    }

    /** The strap's list of alarms. Returns the user's; those of the series are kept apart and removed once it is over. */
    fun onStrapAlarms(alarms: List<StrapAlarm>): List<StrapAlarm> {
        unchecked?.let { sent -> if (alarms.any { it.enabled && WakeSeries.key(it) == WakeSeries.key(sent) }) listed = true }
        // While the series runs its two slots are its own, whatever time the strap still lists there.
        val (own, users) = alarms.partition { WakeSeries.isOwn(it, port.ownAlarms, if (byFind) emptyList() else slots.take(2)) }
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
        if (unchecked?.position == position) listed = true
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
        if (byFind && running) {
            // We end it long before the strap would: an end in between came from the wrist.
            if (kind == FIND && findSince != 0L && port.now - findSince in 3_000..FIND_ON_MS - 2_000) stop("am Strap gestoppt")
            return
        }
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

/** Kinds of reports for [WakeRunner.onReport]: the find vibration ended, an alarm changed. */
const val FIND = "find"
const val ALARM = "alarm"
