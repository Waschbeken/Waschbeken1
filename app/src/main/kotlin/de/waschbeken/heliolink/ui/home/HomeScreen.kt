package de.waschbeken.heliolink.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.input.nestedscroll.nestedScroll
import de.waschbeken.heliolink.ui.pressClick
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import de.waschbeken.heliolink.app
import de.waschbeken.heliolink.ble.LinkState
import de.waschbeken.heliolink.core.DetectedActivity
import de.waschbeken.heliolink.core.HeartRateZones
import de.waschbeken.heliolink.core.SleepStage
import de.waschbeken.heliolink.service.StrapUiState
import de.waschbeken.heliolink.ui.CountPill
import de.waschbeken.heliolink.ui.DayChart
import de.waschbeken.heliolink.ui.CollapsibleHeader
import de.waschbeken.heliolink.ui.Legend
import de.waschbeken.heliolink.ui.Metric
import de.waschbeken.heliolink.ui.Palette
import de.waschbeken.heliolink.ui.Panel
import de.waschbeken.heliolink.ui.ProgressRing
import de.waschbeken.heliolink.ui.Routes
import de.waschbeken.heliolink.ui.SectionHeader
import de.waschbeken.heliolink.ui.Sparkline
import de.waschbeken.heliolink.ui.StackedBar
import de.waschbeken.heliolink.ui.StatTile
import de.waschbeken.heliolink.ui.dbValue
import de.waschbeken.heliolink.ui.fmt
import de.waschbeken.heliolink.ui.formatDuration
import de.waschbeken.heliolink.ui.formatHours
import de.waschbeken.heliolink.ui.formatMinutes
import de.waschbeken.heliolink.ui.navigateToTab
import de.waschbeken.heliolink.ui.scoreColor
import de.waschbeken.heliolink.ui.stressColor
import de.waschbeken.heliolink.ui.stressLabel
import de.waschbeken.heliolink.update.UpdateState
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Date

/** Values on "Heute", as rings on top or as tiles; the user can hide them in the settings. */
enum class Tile(val title: String, /** Shown as a ring on top instead of a tile. */ val ring: Boolean = false) {
    STEPS("Schritte", ring = true), SLEEP("Schlaf", ring = true), HEART("Ruhepuls"), STRESS("Stress"), SPO2("SpO₂"), HRV("HRV"),
    PAI("PAI", ring = true), TEMPERATURE("Hauttemperatur"), BREATH("Atemfrequenz"), BATTERY("Akku"),
}

private fun greeting(): String {
    val h = LocalTime.now().hour
    return when {
        h < 5 -> "Gute Nacht"
        h < 11 -> "Guten Morgen"
        h < 18 -> "Hallo"
        else -> "Guten Abend"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(nav: NavHostController) {
    val context = LocalContext.current
    val app = context.app
    val state by app.repo.state.collectAsStateWithLifecycle()
    val update by app.updater.state.collectAsStateWithLifecycle()
    val tick by app.prefs.changes.collectAsStateWithLifecycle()
    val profile = remember(tick) { app.prefs.profile }
    val hidden = remember(tick) { app.prefs.hiddenTiles }
    val order = remember(tick) { app.prefs.tileOrder }
    // Reaching the steps that show you are up switches from yesterday to today at once
    // (only a count the strap reported today: it starts again at midnight).
    val liveSteps = state.steps?.takeIf {
        java.time.Instant.ofEpochMilli(state.stepsAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate() == java.time.LocalDate.now()
    }
    val up = (liveSteps ?: 0) >= HomeData.AWAKE_STEPS
    val data by de.waschbeken.heliolink.ui.cachedDbValue("home", state.dataVersion, tick, state.heartRateAt / 300_000, up) {
        HomeData.load(it, profile.stepGoal, liveSteps)
    }
    val controller = app.repo.controller
    val startRecording = de.waschbeken.heliolink.ui.record.rememberRecordStarter(nav)
    val sections = de.waschbeken.heliolink.ui.rememberSections()

    val scroll = androidx.compose.material3.TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            TopAppBar(
                scrollBehavior = scroll,
                title = {
                    Column {
                        Text(greeting(), style = MaterialTheme.typography.titleLarge)
                        Text(statusLine(state), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                actions = {
                    data?.streak?.takeIf { it >= 2 }?.let { StreakBadge(it) }
                    if (state.syncing) {
                        CircularProgressIndicator(Modifier.padding(12.dp).size(22.dp), strokeWidth = 2.5.dp)
                    } else {
                        IconButton(onClick = { controller?.syncNow() }, enabled = state.connected) {
                            Icon(Icons.Default.Sync, contentDescription = "Synchronisieren")
                        }
                    }
                },
            )
        },
    ) { padding ->
        de.waschbeken.heliolink.ui.SyncRefreshBox(Modifier.fillMaxSize().padding(padding)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (update is UpdateState.Available || update is UpdateState.KeyChanged) {
                    item {
                        Card(
                            onClick = { app.updater.showDialog.value = true },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                        ) {
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.SystemUpdate, contentDescription = null)
                                Spacer(Modifier.width(12.dp))
                                Text("Eine neue Version von HelioLink ist da", modifier = Modifier.weight(1f))
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                            }
                        }
                    }
                }
                if (state.syncing) {
                    item {
                        Column {
                            Text(state.syncText ?: "Synchronisiere …", style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                    }
                }
                if (state.link == LinkState.AUTH_FAILED || state.link == LinkState.DISCONNECTED) {
                    item { ConnectionCard(state) }
                }
                state.maxHrSuggestion?.takeIf { it > profile.maxHeartRate }?.let { hr ->
                    item {
                        Panel(color = MaterialTheme.colorScheme.secondaryContainer) {
                            Text("Neuer Höchstpuls: $hr bpm", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Im Training warst du über deinem eingestellten Maximalpuls (${profile.maxHeartRate}). " +
                                    "Übernimm den Wert, damit Zonen und Kalorien stimmen.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Row {
                                FilledTonalButton(onClick = {
                                    app.prefs.profile = app.prefs.profile.copy(maxHrOverride = hr)
                                    app.repo.update { it.copy(maxHrSuggestion = null) }
                                }) { Text("Übernehmen") }
                                TextButton(onClick = { app.repo.update { it.copy(maxHrSuggestion = null) } }) { Text("Nein danke") }
                            }
                        }
                    }
                }
                val d = data
                // The strap's live counter only for today; before waking up the page shows the previous day.
                val todaySteps = state.steps?.toInt()?.takeIf { d?.date == java.time.LocalDate.now() } ?: d?.week?.lastOrNull()?.steps ?: 0
                if (d != null && d.date != java.time.LocalDate.now()) {
                    item {
                        SectionHeader("Gestern – bis du aufwachst") {
                            TextButton(onClick = {
                                app.prefs.awakeDay = java.time.LocalDate.now().toEpochDay()
                                app.repo.dataChanged()
                            }) { Text("Ich bin wach") }
                        }
                    }
                }
                item {
                    RingsCard(
                        d, todaySteps, profile.stepGoal, profile.sleepGoalMinutes, hidden,
                        openSleep = { nav.navigateToTab(Routes.SLEEP) },
                        openMetric = { nav.navigate(Routes.metric(it)) },
                    )
                }
                d?.bodyCheck?.takeIf { it.level != de.waschbeken.heliolink.core.BodyCheck.Level.NORMAL }?.let { check ->
                    item { BodyCheckCard(check, d.bodyCheckHints) }
                }
                d?.irregularRhythm?.takeIf { rows -> rows.isNotEmpty() && rows.last().timestamp > app.prefs.rhythmHintSeen }?.let { rows ->
                    item {
                        RhythmHintCard(rows, onSeen = { app.prefs.rhythmHintSeen = rows.last().timestamp }) {
                            nav.navigate(Routes.metric("heart"))
                        }
                    }
                }
                item { de.waschbeken.heliolink.ui.record.RecordingBanner(nav) }
                if (d != null) item { TileGrid(d, state, hidden, order, nav) } else item { TileSkeleton() }
                item {
                    LiveHeartCard(state, profile.maxHeartRate, d?.resting?.let { profile.zoneRest(it) }, onRecord = startRecording) {
                        controller?.setLiveHeartRate(it)
                    }
                }
                item {
                    de.waschbeken.heliolink.ui.events.QuickEntryCard(
                        state.dataVersion,
                        onShowAll = { nav.navigate(Routes.ENTRIES) },
                        onShowEffects = { nav.navigate(Routes.EFFECTS) },
                        onOpenDayTag = { day, tag -> nav.navigate(Routes.dayTag(day.toEpochDay(), tag)) },
                    )
                }
                item { de.waschbeken.heliolink.ui.progress.GoalsSummaryCard(state.dataVersion) { nav.navigate(Routes.PROGRESS) } }
                if (d != null) {
                    item {
                        Panel(onClick = { nav.navigateToTab(Routes.DATA) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Tagesuhr", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                Text("Alle Daten", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                            val zone = ZoneId.systemDefault()
                            val from = d.date.atStartOfDay(zone).toEpochSecond()
                            if (d.day.isEmpty()) {
                                Text("Noch keine Daten für heute – nach dem nächsten Abruf erscheinen sie hier.", style = MaterialTheme.typography.bodySmall)
                            } else {
                                val stages = remember(d) { (listOfNotNull(d.night) + d.naps).flatMap { it.stages }.associate { (t, st) -> t / 60 * 60 to st } }
                                val counts = remember(d) {
                                    val c = HashMap<de.waschbeken.heliolink.ui.DayState, Int>()
                                    d.day.forEach { s -> c.merge(de.waschbeken.heliolink.ui.dayState(listOf(s), stages), 1) { a, b -> a + b } }
                                    c
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    de.waschbeken.heliolink.ui.DayClock(d.day, stages, from, Modifier.size(150.dp)) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(
                                                java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")),
                                                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(16.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Metric("Aktiv", formatMinutes((counts[de.waschbeken.heliolink.ui.DayState.ACTIVE] ?: 0) + (counts[de.waschbeken.heliolink.ui.DayState.LIGHT] ?: 0)), color = Palette.Steps)
                                        Metric(
                                            "Schlaf",
                                            formatMinutes(listOf(de.waschbeken.heliolink.ui.DayState.SLEEP_LIGHT, de.waschbeken.heliolink.ui.DayState.SLEEP_DEEP, de.waschbeken.heliolink.ui.DayState.SLEEP_REM).sumOf { counts[it] ?: 0 }),
                                            color = Palette.Sleep,
                                        )
                                        Metric("Nicht getragen", formatMinutes(counts[de.waschbeken.heliolink.ui.DayState.NOT_WORN] ?: 0))
                                    }
                                }
                                Legend(de.waschbeken.heliolink.ui.clockLegend())
                            }
                        }
                    }
                    if (d.activities.isNotEmpty() || d.workouts.isNotEmpty()) {
                        val open = sections.isOpen("home-activities")
                        val total = d.workouts.size + d.activities.size
                        item {
                            Column {
                            CollapsibleHeader(
                                "Aktivitäten heute", open, count = total,
                                summary = (d.workouts.map { it.sport } + d.activities.map { it.kind.label }).distinct().joinToString(", "),
                            ) { sections.toggle("home-activities") }
                            // trainings, recordings and detected activities together, newest first
                            val rows = d.workouts.map { w -> w.start to w } + d.activities.map { a -> a.start to a }
                            de.waschbeken.heliolink.ui.ExpandableRows(open) {
                            rows.sortedByDescending { it.first }.forEach { (_, row) ->
                                    when (row) {
                                        is de.waschbeken.heliolink.data.Workout -> ActivityRow(
                                            if (row.sport == de.waschbeken.heliolink.service.RECORDING_SPORT) Icons.Default.FiberManualRecord else Icons.Default.Favorite,
                                            row.sport,
                                            (if (row.distance > 0) "${de.waschbeken.heliolink.core.Track.distanceText(row.distance.toDouble())} · " else "") +
                                                "${formatDuration(row.end - row.start)} · Ø ${row.avgHr} bpm · ${row.calories} kcal" +
                                                (de.waschbeken.heliolink.ui.events.notesText(row.tags, row.note)?.let { "\n$it" } ?: ""),
                                            Instant.ofEpochSecond(row.start),
                                        ) { nav.navigate(Routes.workout(row.id)) }
                                        is DetectedActivity -> ActivityRow(
                                            if (row.kind == DetectedActivity.Kind.RUN) Icons.AutoMirrored.Filled.DirectionsRun else Icons.AutoMirrored.Filled.DirectionsWalk,
                                            "${row.kind.label} (erkannt)",
                                            "${formatMinutes(row.minutes)} · ${row.steps.fmt()} Schritte" + (row.avgHeartRate?.let { " · Ø $it bpm" } ?: ""),
                                            Instant.ofEpochSecond(row.start),
                                        ) { nav.navigate(Routes.metric("steps")) }
                                        else -> Unit
                                    }
                            }
                            }
                            }
                        }
                    }
                    item { AlarmCard(d) { nav.navigate(Routes.ALARMS) } }
                }
                item {
                    val last = if (state.lastSync > 0) DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(state.lastSync)) else "nie"
                    Text(
                        "Zuletzt synchronisiert: $last",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

private fun statusLine(s: StrapUiState): String {
    val link = when (s.link) {
        LinkState.READY -> "verbunden"
        LinkState.CONNECTING -> "verbinde …"
        LinkState.AUTHENTICATING -> "Anmeldung …"
        LinkState.AUTH_FAILED -> "Auth-Key abgelehnt"
        LinkState.DISCONNECTED -> "nicht verbunden"
    }
    val battery = s.battery?.let { " · Akku $it %" + if (s.charging) " ⚡" else "" }.orEmpty()
    return "Helio Strap · $link$battery"
}

@Composable
private fun StreakBadge(days: Int) {
    Row(Modifier.padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Whatshot, contentDescription = null, tint = Color(0xFFF76B15), modifier = Modifier.size(20.dp))
        Text("$days", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ConnectionCard(state: StrapUiState) {
    val controller = LocalContext.current.app.repo.controller
    Panel(color = MaterialTheme.colorScheme.errorContainer) {
        Text(
            when {
                state.link == LinkState.AUTH_FAILED -> "Der Strap hat den Auth-Key abgelehnt"
                LocalContext.current.app.prefs.connectionPaused -> "Verbindung pausiert"
                else -> "Strap nicht verbunden"
            },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
        Text(
            state.linkDetail ?: if (state.link == LinkState.AUTH_FAILED) "Prüfe den Auth-Key unter Einstellungen → Strap."
            else "Ist der Strap in der Nähe und keine andere App (Zepp, Gadgetbridge) verbunden?",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
        val paused = LocalContext.current.app.prefs.connectionPaused
        if (paused) {
            FilledTonalButton(onClick = { controller?.setPaused(false) }) { Text("Wieder verbinden") }
        } else {
            FilledTonalButton(onClick = { controller?.reconnect() }) { Text("Neu verbinden") }
        }
    }
}

/** Live pulse in one row: tap records every second, the switch turns the live value on. */
@Composable
private fun LiveHeartCard(state: StrapUiState, maxHr: Int, rest: Int?, onRecord: () -> Unit, onToggle: (Boolean) -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            now = System.currentTimeMillis()
        }
    }
    val fresh = state.heartRate != null && now - state.heartRateAt < 30_000
    val bpm = state.heartRate.takeIf { fresh }
    val zone = bpm?.let { HeartRateZones.zoneOf(it, maxHr, rest) } ?: -1
    val line = when {
        state.workout != null -> "${state.workout.sport} läuft"
        state.recordingHr -> "Aufzeichnung läuft"
        zone >= 0 -> "Zone ${zone + 1} · ${HeartRateZones.names[zone]}" + (state.hrv?.let { " · HRV ${it.toInt()} ms" } ?: "")
        else -> null
    }
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
    val haptics = de.waschbeken.heliolink.ui.rememberHaptics()
    Surface(
        Modifier.fillMaxWidth().then(Modifier.pressClick(shape, onClick = onRecord)),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).background(Palette.Heart.copy(alpha = 0.15f), androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.Favorite, contentDescription = null, tint = Palette.Heart, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Puls live", style = MaterialTheme.typography.titleSmall)
                if (line != null) {
                    Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            if (bpm != null) {
                Text("$bpm", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = if (zone >= 0) Palette.zones[zone] else Palette.Heart)
                Text(" bpm", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.width(10.dp))
            }
            Switch(checked = state.liveHeartRate, onCheckedChange = {
                haptics.toggle(it)
                onToggle(it)
            }, enabled = state.connected)
        }
    }
}

/** Where the tiles will be, while the day's values load. */
@Composable
private fun TileSkeleton() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(3) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                de.waschbeken.heliolink.ui.Skeleton(Modifier.weight(1f).height(58.dp))
                de.waschbeken.heliolink.ui.Skeleton(Modifier.weight(1f).height(58.dp))
            }
        }
    }
}

/** The other values of the day as compact tiles; steps, sleep and PAI are the rings on top. */
@Composable
private fun TileGrid(d: HomeData, state: StrapUiState, hidden: Set<String>, order: List<String>, nav: NavHostController) {
    val added = ArrayList<Pair<Tile, @Composable (Modifier) -> Unit>>()
    fun add(tile: Tile, content: @Composable (Modifier) -> Unit) {
        if (tile.name !in hidden) added += tile to content
    }
    add(Tile.HEART) { m ->
        val trend = if (d.resting != null && d.restingBaseline != null) d.resting - d.restingBaseline else null
        MiniTile(
            "Ruhepuls", d.resting?.let { "$it bpm" } ?: "–", m, Icons.Default.MonitorHeart, Palette.Heart,
            // "-0" for a fraction of a beat says nothing
            detail = trend?.let { kotlin.math.round(it).toInt() }?.takeIf { it != 0 }?.let { "%+d".format(it) },
        ) { nav.navigate(Routes.metric("heart")) }
    }
    add(Tile.STRESS) { m ->
        val avg = d.stress.map { it.stress }.takeIf { it.isNotEmpty() }?.average()?.toInt()
        MiniTile(
            "Stress", avg?.toString() ?: "–", m, Icons.Default.Psychology, avg?.let { stressColor(it) } ?: Palette.Stress,
            detail = avg?.let { stressLabel(it) },
        ) { nav.navigate(Routes.metric("stress")) }
    }
    add(Tile.SPO2) { m ->
        val v = d.spo2.map { it.value }
        MiniTile(
            "SpO₂", if (v.isEmpty()) "–" else "${v.average().toInt()} %", m, Icons.Default.WaterDrop, Palette.Spo2,
            detail = if (v.isEmpty()) null else "min. ${v.min()}",
        ) { nav.navigate(Routes.metric("spo2")) }
    }
    add(Tile.HRV) { m ->
        // The status word is too long next to the value, so it goes into the line below.
        MiniTile(
            d.hrvStatus?.let { "HRV · ${it.status.label}" } ?: "HRV nachts",
            d.hrvNight?.let { "${it.toInt()} ms" } ?: "–", m, Icons.Default.Favorite, Palette.Hrv,
            detail = d.hrvBaseline?.takeIf { d.hrvNight != null }?.let { "Ø ${it.toInt()}" },
        ) { nav.navigate(Routes.metric("hrv")) }
    }
    add(Tile.TEMPERATURE) { m ->
        MiniTile(
            "Hauttemperatur", d.tempNight?.let { "%.1f °C".format(it) } ?: "–", m, Icons.Default.Thermostat, Palette.Temperature,
            detail = d.tempDeviation?.let { "%+.1f".format(it) },
        ) { nav.navigate(Routes.metric("temperature")) }
    }
    add(Tile.BREATH) { m ->
        MiniTile(
            "Atemfrequenz", d.breathNight?.let { "%.0f /min".format(it) } ?: "–", m, Icons.Default.Air, Palette.Breath,
        ) { nav.navigate(Routes.metric("respiration")) }
    }
    add(Tile.BATTERY) { m ->
        MiniTile(
            "Akku", state.battery?.let { "$it %" } ?: "–", m, Icons.Default.BatteryStd, Palette.Battery,
            detail = if (state.charging) "lädt" else d.batteryDays?.let { "≈ %.1f Tage".format(it) },
        ) { nav.navigate(Routes.metric("battery")) }
    }
    val tiles = added.sortedBy { (t, _) -> order.indexOf(t.name).let { if (it < 0) 100 + t.ordinal else it } }.map { it.second }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // a single last tile takes the whole row
                row.forEach { it(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ActivityRow(icon: ImageVector, title: String, subtitle: String, start: Instant, onClick: () -> Unit) {
    Panel(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(start.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm")), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun AlarmCard(d: HomeData, onClick: () -> Unit) {
    Panel(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Alarm, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val next = d.nextAlarm
                if (next == null) {
                    Text("Kein Wecker aktiv", style = MaterialTheme.typography.titleSmall)
                } else {
                    val left = Duration.between(ZonedDateTime.now(), next)
                    Text(
                        "Wecker ${next.format(DateTimeFormatter.ofPattern("EEE HH:mm", de.waschbeken.heliolink.ui.German))}" +
                            d.nextAlarmLabel.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text("in ${left.toHours()} h ${left.toMinutes() % 60} min", style = MaterialTheme.typography.bodySmall)
                }
            }
            CountPill("Wecker", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        }
        val reminders = LocalContext.current.app.prefs.reminders
        de.waschbeken.heliolink.core.Reminders.next(reminders, ZonedDateTime.now())?.let { (at, due) ->
            val today = java.time.LocalDate.now()
            val day = when (at.toLocalDate()) {
                today -> "heute"
                today.plusDays(1) -> "morgen"
                else -> at.format(DateTimeFormatter.ofPattern("EEE", de.waschbeken.heliolink.ui.German))
            }
            Text(
                "Nächste Erinnerung: ${due.joinToString { it.text }} · $day ${at.format(DateTimeFormatter.ofPattern("HH:mm"))}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
