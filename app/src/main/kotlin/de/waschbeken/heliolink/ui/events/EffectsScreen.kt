package de.waschbeken.heliolink.ui.events

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import de.waschbeken.heliolink.app
import de.waschbeken.heliolink.core.TagImpact
import de.waschbeken.heliolink.data.Queries
import de.waschbeken.heliolink.ui.BackTopBar
import de.waschbeken.heliolink.ui.EmptyState
import de.waschbeken.heliolink.ui.Palette
import de.waschbeken.heliolink.ui.Panel
import de.waschbeken.heliolink.ui.SectionHeader
import de.waschbeken.heliolink.ui.cachedDbValue
import java.time.ZoneId

/** "Was wirkt bei mir": every entry with what is clearly different on its days and in the nights after them. */
@Composable
fun EffectsScreen(nav: NavHostController) {
    val app = LocalContext.current.app
    val state by app.repo.state.collectAsStateWithLifecycle()
    val result by cachedDbValue("effects", state.dataVersion) { Queries.tagImpacts(it, ZoneId.systemDefault()) }
    Scaffold(topBar = { BackTopBar("Was wirkt bei mir", onBack = { nav.popBackStack() }, subtitle = "Letzte 90 Tage") }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val r = result
            if (r == null) {
                item { Text("Rechne …", style = MaterialTheme.typography.bodyMedium) }
                return@LazyColumn
            }
            if (r.impacts.isEmpty() && r.always.isEmpty()) item {
                EmptyState(
                    Icons.Default.Insights, "Noch zu wenig Einträge",
                    "Ab ${TagImpact.MIN_DAYS} Tagen mit demselben Eintrag und ${TagImpact.MIN_DAYS} ohne siehst du hier, was sich ändert.",
                )
            }
            items(r.impacts, key = { it.tag }) { ImpactPanel(it) }
            if (r.always.isNotEmpty()) item {
                Panel {
                    Text(r.always.joinToString(", "), style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Fast jeden Tag eingetragen. Ab ${TagImpact.MIN_DAYS} Tagen ohne lässt es sich vergleichen.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (r.tooFew.isNotEmpty()) item {
                Panel {
                    Text("Noch zu wenig Tage", style = MaterialTheme.typography.titleSmall)
                    Text(
                        r.tooFew.joinToString(" · ") { (tag, n) -> "$tag $n von ${TagImpact.MIN_DAYS}" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item { SectionHeader("Puls direkt danach") }
            item { Panel { EntryEffectsList(state.dataVersion) } }
            item {
                Text(
                    "Zeigt, was zusammen auftritt – nicht, was die Ursache ist.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ImpactPanel(i: TagImpact.Impact) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(i.tag, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text("${i.days} Tage", style = MaterialTheme.typography.labelMedium, color = muted)
        }
        if (i.clear.isEmpty()) Text("Kein klarer Unterschied", style = MaterialTheme.typography.bodyMedium, color = muted)
        i.clear.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.measure.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(
                    "${formatMeasure(c.measure, c.with)} statt ${formatMeasure(c.measure, c.without)}",
                    style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(end = 10.dp),
                )
                Text(
                    formatDifference(c.measure, c.difference),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                    color = if (c.verdict > 0) Palette.Hrv else Palette.Heart,
                )
            }
        }
    }
}
