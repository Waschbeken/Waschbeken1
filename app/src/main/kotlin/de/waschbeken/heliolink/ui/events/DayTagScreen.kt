package de.waschbeken.heliolink.ui.events

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import de.waschbeken.heliolink.app
import de.waschbeken.heliolink.core.DayComparison
import de.waschbeken.heliolink.core.DayTag
import de.waschbeken.heliolink.core.OnsetEstimator
import de.waschbeken.heliolink.core.RestPulse
import de.waschbeken.heliolink.data.Queries
import de.waschbeken.heliolink.ui.BackTopBar
import de.waschbeken.heliolink.ui.German
import de.waschbeken.heliolink.ui.Palette
import de.waschbeken.heliolink.ui.Panel
import de.waschbeken.heliolink.ui.dbValue
import de.waschbeken.heliolink.ui.formatHours
import de.waschbeken.heliolink.ui.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

private fun hhmm(epoch: Long) = Instant.ofEpochSecond(epoch).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

/** "Heute", "Gestern" or the date. */
internal fun dayTitle(d: LocalDate): String {
    val today = LocalDate.now()
    return when (d) {
        today -> "Heute"
        today.minusDays(1) -> "Gestern"
        else -> d.format(DateTimeFormatter.ofPattern("EEEE, d. MMMM", German))
    }
}

/** A day tag in a list of entries: "Tag" where entries have their time, tap to open its page. */
@Composable
internal fun DayTagRow(t: DayTag, onOpen: () -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Tag",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.width(52.dp).padding(vertical = 8.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(t.tag, style = MaterialTheme.typography.bodyMedium)
            Text(
                t.start?.let { "ab ${hhmm(it)} · Unterschiede ›" } ?: "ganzer Tag · Unterschiede ›",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onDelete) { Icon(Icons.Default.Close, contentDescription = "Löschen") }
    }
}

/**
 * A day tag ("heute gekifft"): how that day and the night after it differ from your usual days,
 * and – if you want – a guess when it began, from the pulse at rest.
 */
@Composable
fun DayTagScreen(nav: NavHostController, day: Long, tag: String) {
    val app = androidx.compose.ui.platform.LocalContext.current.app
    val state by app.repo.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val zone = ZoneId.systemDefault()
    val date = LocalDate.ofEpochDay(day)
    var reload by remember { mutableIntStateOf(0) }
    val entry by dbValue(state.dataVersion, reload, day, tag) { db -> db.dayTags(day, day).firstOrNull { it.tag == tag } }
    val rows by dbValue(state.dataVersion, reload, day, tag) { db ->
        val from = date.minusDays(60)
        val stats = Queries.dayStats(db, from, minOf(date.plusDays(14), LocalDate.now()), zone)
        val tagged = db.dayTags(from.toEpochDay(), date.plusDays(14).toEpochDay()).filter { it.tag == tag }.map { LocalDate.ofEpochDay(it.day) }.toSet()
        DayComparison.compare(date, stats, tagged)
    }
    var guess by remember { mutableStateOf<Queries.OnsetGuess?>(null) }
    var guessing by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }

    fun setStart(start: Long?) {
        scope.launch {
            withContext(Dispatchers.IO) { app.db.setDayTagStart(day, tag, start) }
            reload++
            app.repo.dataChanged()
        }
    }

    Scaffold(
        topBar = {
            BackTopBar(tag, onBack = { nav.popBackStack() }, subtitle = dayTitle(date)) {
                IconButton(onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { app.db.setDayTag(day, tag, false) }
                        app.repo.dataChanged()
                        nav.popBackStack()
                    }
                }) { Icon(Icons.Default.Delete, contentDescription = "Eintrag löschen") }
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Panel {
                    Text("Beginn", style = MaterialTheme.typography.titleMedium)
                    val start = entry?.start
                    if (start != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("ab ${hhmm(start)}", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = { pickTime = true }) { Text("Ändern") }
                            TextButton(onClick = { setStart(null) }) { Text("Entfernen") }
                        }
                    } else {
                        Text("Ohne Uhrzeit eingetragen", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            FilledTonalButton(enabled = !guessing, onClick = {
                                haptics.tick()
                                guessing = true
                                scope.launch {
                                    guess = withContext(Dispatchers.IO) { Queries.guessOnset(app.db, date, zone) }
                                    guessing = false
                                }
                            }) { Text("Beginn schätzen") }
                            TextButton(onClick = { pickTime = true }) { Text("Uhrzeit wählen") }
                            if (guessing) CircularProgressIndicator(Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp)
                        }
                    }
                    guess?.let { g ->
                        val onset = g.onset
                        when {
                            g.baseline == null -> Text("Noch zu wenig Pulsdaten aus den Tagen davor.", style = MaterialTheme.typography.bodyMedium)
                            onset == null -> {
                                Text("Kein deutlicher Pulsanstieg in Ruhe gefunden.", style = MaterialTheme.typography.bodyMedium)
                                OnsetChart(g)
                            }
                            else -> {
                                Text("Vermutlich ab ca. ${hhmm(onset.start)}", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Puls in Ruhe Ø +${onset.excess.roundToInt()} bpm über deinem üblichen (${g.baseline.roundToInt()}), " +
                                        "höchstens +${onset.peak.roundToInt()}, ${de.waschbeken.heliolink.ui.shortMinutes(onset.minutes)} lang",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                OnsetChart(g)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = {
                                        haptics.confirm()
                                        setStart(onset.start)
                                        guess = null
                                    }) { Text("Übernehmen") }
                                    TextButton(onClick = { guess = null }) { Text("Verwerfen") }
                                }
                            }
                        }
                    }
                }
            }
            item {
                Panel {
                    Text("Unterschiede", style = MaterialTheme.typography.titleMedium)
                    val list = rows
                    when {
                        list == null -> Text("Lade …", style = MaterialTheme.typography.bodySmall)
                        list.isEmpty() -> Text("Für diesen Tag gibt es noch keine Werte.", style = MaterialTheme.typography.bodySmall)
                        else -> ComparisonTable(list, tag)
                    }
                }
            }
        }
    }

    if (pickTime) {
        EntryTimeDialog("$tag: Beginn", entry?.start, onDismiss = { pickTime = false }, day = date) { picked ->
            setStart(picked ?: System.currentTimeMillis() / 1000)
        }
    }
}

internal fun formatMeasure(m: DayComparison.Measure, v: Double): String = when (m) {
    DayComparison.Measure.SLEEP_MINUTES -> formatHours(v.roundToInt())
    DayComparison.Measure.DEEP -> "${v.roundToInt()} %"
    else -> v.roundToInt().toString() + if (m.unit.isNotEmpty() && m.unit != "%") " ${m.unit}" else ""
}

internal fun formatDifference(m: DayComparison.Measure, d: Double): String {
    val sign = if (d >= 0) "+" else "−"
    return when (m) {
        DayComparison.Measure.SLEEP_MINUTES -> sign + formatHours(abs(d).roundToInt())
        else -> sign + abs(d).roundToInt()
    }
}

/** This day against your usual days (median of the days without the tag) and the average of all days with it. */
@Composable
private fun ComparisonTable(rows: List<DayComparison.Row>, tag: String) {
    val withMany = rows.maxOf { it.daysWith } >= 2
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row {
            Spacer1()
            Text("Dieser Tag", style = MaterialTheme.typography.labelMedium, color = muted, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
            Text("Sonst", style = MaterialTheme.typography.labelMedium, color = muted, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
            if (withMany) {
                Text("Ø mit", style = MaterialTheme.typography.labelMedium, color = muted, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
            }
        }
        rows.forEach { r ->
            Row(verticalAlignment = Alignment.Top) {
                Text(r.measure.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.3f))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    Text(r.value?.let { formatMeasure(r.measure, it) } ?: "–", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    r.difference?.let { d ->
                        Text(
                            formatDifference(r.measure, d),
                            style = MaterialTheme.typography.labelSmall,
                            color = when (r.verdict) {
                                1 -> Palette.Hrv
                                -1 -> Palette.Heart
                                else -> muted
                            },
                        )
                    }
                }
                Text(r.usual?.let { formatMeasure(r.measure, it) } ?: "–", style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                if (withMany) {
                    Text(r.withTag?.let { formatMeasure(r.measure, it) } ?: "–", style = MaterialTheme.typography.bodyMedium, color = muted, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                }
            }
        }
        Text(
            "Schlaf: die Nacht nach dem Tag." + if (withMany) " Ø mit: alle ${rows.maxOf { it.daysWith }} Tage mit „$tag“." else "",
            style = MaterialTheme.typography.labelSmall,
            color = muted,
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Spacer1() = androidx.compose.foundation.layout.Spacer(Modifier.weight(1.3f))

/**
 * The pulse at rest over the day: each minute at rest as a dot, your usual pulse at rest dashed,
 * the raised stretch shaded.
 */
@Composable
private fun OnsetChart(g: Queries.OnsetGuess) {
    val rest = remember(g) { RestPulse.restMinutes(g.samples).filter { it.timestamp in g.from until g.to } }
    if (rest.size < 10 || g.baseline == null) return
    val measurer = rememberTextMeasurer()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val baseline = g.baseline
    Canvas(Modifier.fillMaxWidth().height(130.dp)) {
        val label = TextStyle(fontSize = 10.sp, color = muted)
        val bottom = size.height - 16.dp.toPx()
        val lo = minOf(rest.minOf { it.heartRate }.toDouble(), baseline - 5)
        val hi = maxOf(rest.maxOf { it.heartRate }.toDouble(), baseline + OnsetEstimator.threshold(baseline) + 5)
        fun x(t: Long) = ((t - g.from).toFloat() / (g.to - g.from).coerceAtLeast(1)) * size.width
        fun y(v: Double) = (bottom - (v - lo) / (hi - lo) * bottom).toFloat()
        g.onset?.let { o -> drawRect(Palette.Heart.copy(alpha = 0.12f), Offset(x(o.start), 0f), Size((x(o.end) - x(o.start)).coerceAtLeast(2f), bottom)) }
        drawLine(muted, Offset(0f, y(baseline)), Offset(size.width, y(baseline)), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
        for (s in rest) drawCircle(Palette.Heart.copy(alpha = 0.7f), 1.6.dp.toPx(), Offset(x(s.timestamp), y(s.heartRate.toDouble())))
        // the clock every three hours
        val first = Instant.ofEpochSecond(g.from).atZone(ZoneId.systemDefault()).let { it.withMinute(0).withSecond(0).plusHours(((3 - it.hour % 3) % 3).toLong()) }
        var t = first
        while (t.toEpochSecond() < g.to) {
            val px = x(t.toEpochSecond())
            drawLine(grid, Offset(px, bottom), Offset(px, bottom + 3.dp.toPx()), 1f)
            val text = measurer.measure("%02d".format(t.hour), label)
            drawText(text, topLeft = Offset((px - text.size.width / 2f).coerceIn(0f, size.width - text.size.width), bottom + 3.dp.toPx()))
            t = t.plusHours(3)
        }
    }
}
