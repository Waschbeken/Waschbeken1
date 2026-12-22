package de.waschbeken.heliolink.service

import de.waschbeken.heliolink.ble.LinkState
import de.waschbeken.heliolink.core.HealthConfig
import de.waschbeken.heliolink.core.HealthSetting
import de.waschbeken.heliolink.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Sport name of a heart rate recording started by tapping the current heart rate. */
const val RECORDING_SPORT = "Pulsaufzeichnung"

data class LiveWorkout(
    val id: Long,
    val sport: String,
    val start: Long, // epoch seconds
    /** A recording stops by itself at this time (epoch seconds), null = until stopped. */
    val plannedEnd: Long? = null,
    val samples: Int = 0,
    val avgHr: Int = 0,
    val maxHr: Int = 0,
    val calories: Double = 0.0,
    val zoneSeconds: List<Int> = List(5) { 0 },
    /** Interval training: the strap vibrates at every change between effort and rest. */
    val intervals: de.waschbeken.heliolink.core.IntervalPlan? = null,
    /** The route is recorded with the phone's GPS. */
    val gps: Boolean = false,
    /** Metres along the route so far. */
    val distance: Double = 0.0,
    /** How exact the newest position is (metres), null until the GPS has found one. */
    val gpsAccuracy: Float? = null,
    /** When the newest position came (epoch seconds). */
    val gpsAt: Long = 0,
)

data class StrapUiState(
    /** One alarm after the other rings on the strap until it is stopped (see [WakeBoost]). */
    val wakeBoost: Boolean = false,

    /** It was started to try it out. */
    val wakeTest: Boolean = false,

    /** When the next of them rings (epoch seconds). */
    val wakeNextAt: Long = 0,
    /** When the strap last reported its battery level (epoch ms), 0 = not yet. */
    val batteryAt: Long = 0,
    val link: LinkState = LinkState.DISCONNECTED,
    val linkDetail: String? = null,
    val battery: Int? = null,
    val charging: Boolean = false,
    val steps: Long? = null,
    /** When the strap last reported [steps] (epoch ms); the counter starts again at midnight. */
    val stepsAt: Long = 0,
    val distanceMeters: Long? = null,
    val calories: Long? = null,
    val heartRate: Int? = null,
    val heartRateAt: Long = 0,
    val hrv: Double? = null,
    val liveHeartRate: Boolean = false,
    val asleep: Boolean? = null,
    val settings: HealthConfig? = null,
    /** Strap settings sent but not yet confirmed. */
    val pendingSettings: Set<HealthSetting> = emptySet(),
    /** Strap settings the strap did not take over. */
    val rejectedSettings: Set<HealthSetting> = emptySet(),
    /** Heart rate values the app recorded today (continuous recording). */
    val recordingHr: Boolean = false,
    /** The strap answered with its alarms at least once. */
    val alarmsLoaded: Boolean = false,
    /** A workout went above the maximum heart rate: offer this value. */
    val maxHrSuggestion: Int? = null,
    val syncing: Boolean = false,
    val syncText: String? = null,
    val lastSync: Long = 0,
    val firmware: String? = null,
    val serial: String? = null,
    val workout: LiveWorkout? = null,
    /** Focus timer (focus = effort, break = rest of the plan) and when it started, epoch seconds. */
    val focus: Pair<Long, de.waschbeken.heliolink.core.IntervalPlan>? = null,
    /** After a workout the pulse keeps being measured until then (epoch seconds) for the heart rate recovery. */
    val cooldownUntil: Long? = null,
    val dataVersion: Int = 0,
    val log: List<String> = emptyList(),
) {
    val connected get() = link == LinkState.READY
}

/** Commands the UI can send to the running [StrapService]. */
interface StrapController {
    fun syncNow()
    fun probeSleepCode()
    fun saveAlarm(alarm: de.waschbeken.heliolink.core.StrapAlarm, label: String)
    fun deleteAlarm(position: Int)
    fun refreshAlarms()
    fun setLiveHeartRate(enabled: Boolean)
    fun findStrap()
    fun refresh()
    fun applySettings(values: Map<HealthSetting, Int>, lists: Map<HealthSetting, List<Int>> = emptyMap())
    /** [gps]: also record the route with the phone's GPS (needs the location permission). */
    fun startWorkout(sport: String, gps: Boolean = false)
    /** A workout with intervals; the strap vibrates at each change and the workout ends after the last round. */
    fun startIntervals(sport: String, plan: de.waschbeken.heliolink.core.IntervalPlan, gps: Boolean = false)
    /** Records the heart rate every second for [seconds] (null = until stopped) and saves it like a workout. */
    fun startRecording(seconds: Int?)
    /** Pauses the connection so another app (Zepp, e.g. for a firmware update) can use the strap. */
    fun setPaused(paused: Boolean)
    fun stopWorkout()
    /** Lets the strap vibrate [count] times for [onMs] milliseconds each. */
    fun buzz(count: Int, onMs: Long)
    /** Focus timer: the strap vibrates at the start of each focus time and each break. */
    fun startFocus(plan: de.waschbeken.heliolink.core.IntervalPlan)
    fun stopFocus()
    fun reconnect()
    fun shutdown()

    /** Tap test: records every message from the strap into [StrapRepository.trace] while on. */
    fun traceTaps(on: Boolean) {}

    /**
     * Lets up to [count] more alarms ring on the strap, one a minute, until stopped (see [WakeBoost]).
     * [afterAlarm]: an alarm of the user is ringing right now.
     */
    fun startWakeBoost(count: Int, afterAlarm: Boolean = false) {}

    /** The user is clearly awake: ends it unless it is a test. */
    fun wokeUp() {}
    fun stopWakeBoost() {}
}

class StrapRepository(prefs: Prefs) {
    private val _state = MutableStateFlow(StrapUiState(lastSync = prefs.lastSync))
    val state: StateFlow<StrapUiState> = _state.asStateFlow()

    @Volatile
    var controller: StrapController? = null

    fun update(block: (StrapUiState) -> StrapUiState) = _state.update(block)

    /** Messages from the strap during the tap test (see [StrapController.traceTaps]). */
    val trace = MutableStateFlow<List<de.waschbeken.heliolink.core.TapProbe.Message>>(emptyList())

    /** Set once the tap test is ready to start. */
    val traceReady = MutableStateFlow<String?>(null)

    fun log(message: String) = _state.update {
        val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.GERMANY).format(java.util.Date())
        it.copy(log = (listOf("$time  $message") + it.log).take(200))
    }

    fun dataChanged() = _state.update { it.copy(dataVersion = it.dataVersion + 1) }

    /** Beat intervals (ms) as the strap sends them while the pulse is streamed, for measurements on screen. */
    val beats = kotlinx.coroutines.flow.MutableSharedFlow<List<Int>>(extraBufferCapacity = 256)
}
