package de.waschbeken.heliolink

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.waschbeken.heliolink.data.ThemeMode
import de.waschbeken.heliolink.ui.AppContent
import de.waschbeken.heliolink.ui.HelioTheme
import de.waschbeken.heliolink.ui.Period
import de.waschbeken.heliolink.ui.Routes
import de.waschbeken.heliolink.ui.ScreenLoads
import de.waschbeken.heliolink.ui.metrics.Metric
import de.waschbeken.heliolink.ui.settings.SettingsCategory
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/**
 * Opens every screen of the app – once with an empty database (fresh install) and once with five
 * weeks of demo data – and fails on any crash. A screenshot of each screen lands in
 * app/build/screenshots (uploaded by CI), so changes can be looked at without a phone.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "de-rDE-w400dp-h2400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<HelioApp>()
    private var route by mutableStateOf<String?>(null)
    private lateinit var shots: File

    @Before
    fun strict() {
        ScreenLoads.strict = true
    }

    @After
    fun relaxed() {
        ScreenLoads.strict = false
    }

    @Test
    fun emptyDatabase() = visitAll("leer")

    @Test
    fun demoData() {
        DemoData.fill(app.db)
        app.prefs.goals = listOf(
            de.waschbeken.heliolink.core.Goal(de.waschbeken.heliolink.core.Goal.Kind.SLEEP, 420, 5),
            de.waschbeken.heliolink.core.Goal(de.waschbeken.heliolink.core.Goal.Kind.STEPS, 8000, 7),
            de.waschbeken.heliolink.core.Goal(de.waschbeken.heliolink.core.Goal.Kind.WITHOUT, 0, 7, "Nikotin"),
        )
        app.prefs.withoutTags = listOf("Nikotin", "Alkohol")
        // As if the strap were connected, so the strap settings and profiles show their content.
        app.repo.update {
            it.copy(link = de.waschbeken.heliolink.ble.LinkState.READY, battery = 64, settings = DemoData.strapSettings)
        }
        visitAll("demo")
    }

    /** The main screens in the dark theme. */
    @Test
    fun darkTheme() {
        DemoData.fill(app.db)
        start("dunkel", ThemeMode.DARK)
        shot("01-heute")
        open(Routes.DATA, "02-daten")
        open(Routes.SLEEP, "03-schlaf")
        open(Routes.TRAINING, "04-sport")
        open(Routes.BODY, "05-koerper")
        open(Routes.WHATS_NEW, "41-was-ist-neu")
        open(Routes.ENTRIES, "42-eintraege")
        open(Routes.PROGRESS, "40-fortschritt")
        open(Routes.metric(Metric.HEART.key), "10-heart")
    }

    /** With the phone's font set larger: values side by side must not run into each other. */
    @Test
    fun largeFont() {
        org.robolectric.RuntimeEnvironment.setFontScale(1.3f)
        DemoData.fill(app.db)
        start("gross", ThemeMode.DARK)
        shot("01-heute")
        open(Routes.DATA, "02-daten")
        click("Schlaf")
        shot("02-daten-schlaf")
        open(Routes.SLEEP, "03-schlaf")
        open(Routes.metric(Metric.HEART.key), "10-heart")
    }

    private fun start(name: String, theme: ThemeMode) {
        shots = File("build/screenshots/$name").apply { mkdirs() }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            HelioTheme(mode = theme) { AppContent(route, onRouteShown = { route = null }, onForget = {}) }
        }
        settle()
    }

    private fun visitAll(name: String) {
        start(name, ThemeMode.LIGHT)
        shot("01-heute")
        // The early warning folds up to its title and values (only there when the demo night calls for it).
        if (compose.onAllNodes(hasText("Dein Körper arbeitet mehr als sonst") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) {
            click("Dein Körper arbeitet mehr als sonst")
            shot("01-heute-koerper-zu")
            click("Dein Körper arbeitet mehr als sonst")
        }

        open(Routes.DATA, "02-daten")
        listOf("Puls", "Schlaf", "Schlaf-Woche", "Schritte", "Schritte-Woche", "Stress", "SpO₂", "HRV", "Temperatur", "Atmung", "PAI", "Akku")
            .forEachIndexed { i, tab -> click(tab); shot("02-daten-${i + 1}-$tab") }

        open(Routes.SLEEP, "03-schlaf")
        // what the score is made of, right in the card (only with a night)
        if (compose.onAllNodes(hasText("Score", substring = false)).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(hasText("Einschlafzeit")).assertExists()
            compose.onNode(hasText("Kontinuität")).assertExists()
        }
        periods("03-schlaf")
        open(Routes.TRAINING, "04-sport")
        // "Training starten" folded away: one line with the sport and a round start button.
        click("Training starten")
        compose.onNode(hasContentDescription("Start") and hasClickAction()).assertExists()
        org.junit.Assert.assertFalse(app.prefs.isExpanded("training-start", true))
        shot("04-sport-zu")
        click("Training starten")
        org.junit.Assert.assertTrue(app.prefs.isExpanded("training-start", false))
        // A running workout that records its route with the phone's GPS.
        val nowSeconds = System.currentTimeMillis() / 1000
        app.repo.update {
            it.copy(
                workout = de.waschbeken.heliolink.service.LiveWorkout(
                    999, "Laufen", nowSeconds - 754, samples = 700, avgHr = 148, maxHr = 171, calories = 132.0,
                    zoneSeconds = listOf(60, 200, 300, 150, 44), gps = true, distance = 2345.0, gpsAccuracy = 6f, gpsAt = nowSeconds,
                ),
            )
        }
        settle()
        shot("04-sport-live")
        app.repo.update { it.copy(workout = null) }
        settle()
        open(Routes.BODY, "05-koerper")
        if (name == "demo") {
            // a clear effect to look at: HRV 15 ms lower in the nights after alcohol
            val home = java.time.ZoneId.systemDefault()
            val today = java.time.LocalDate.now()
            de.waschbeken.heliolink.data.Queries.tagDays(app.db, today.minusDays(60), today, home)["Alkohol"].orEmpty().forEach { d ->
                val from = d.atTime(22, 0).atZone(home).toEpochSecond()
                val hrv = de.waschbeken.heliolink.data.HealthDb.HRV
                app.db.insertValues(hrv, app.db.values(hrv, from, from + 10 * 3600).map { it.copy(value = it.value - 15) })
            }
        }
        open(Routes.EFFECTS, "44-wirkung")
        if (name == "demo") {
            compose.onNode(hasText("HRV nachts")).assertExists()
            // entered nearly every day: named instead of silently missing
            compose.onNode(hasText("Fast jeden Tag eingetragen", substring = true)).assertExists()
        }
        // a day tag without a time: the differences and the guessed start
        if (name == "demo") {
            val taggedDay = java.time.LocalDate.now().minusDays(2)
            val tagged = taggedDay.toEpochDay()
            // that evening the pulse at rest went up by about 25 from 20:40 for an hour and a half
            val zone = java.time.ZoneId.systemDefault()
            val from = taggedDay.atTime(20, 40).atZone(zone).toEpochSecond()
            app.db.insertActivity(
                app.db.activity(from, from + 90 * 60).map { it.copy(rawKind = 1, steps = 0, heartRate = 92 + (it.timestamp / 60 % 5).toInt()) },
            )
            app.db.setDayTag(tagged, "Gekifft", true)
            open(Routes.dayTag(tagged, "Gekifft"), "43-tageseintrag")
            compose.onNode(hasText("Unterschiede")).assertExists()
            click("Beginn schätzen")
            // the guess runs in the background: let the main thread pick up its result
            repeat(150) {
                val done = compose.onAllNodes(hasText("Vermutlich ab", substring = true) or hasText("Kein deutlicher", substring = true) or hasText("zu wenig", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
                if (!done) {
                    compose.mainClock.advanceTimeBy(100)
                    compose.waitForIdle()
                    Thread.sleep(20)
                }
            }
            settle()
            compose.onNode(hasText("Vermutlich ab ca. 20:", substring = true)).assertExists()
            shot("43-tageseintrag-beginn")
        }
        open(Routes.SETTINGS, "06-mehr")
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextInput("Akku")
        settle()
        shot("06-mehr-suche")
        compose.onAllNodes(hasSetTextAction()).onFirst().performTextClearance()
        settle()

        Metric.entries.forEach { m ->
            open(Routes.metric(m.key), "10-${m.key}")
            periods("10-${m.key}")
        }
        SettingsCategory.entries.forEach { c -> open(Routes.settings(c.key), "20-${c.key}") }
        // The tap test starts with an explanation (only while the strap is connected).
        open(Routes.settings(SettingsCategory.DEVICE.key), "20-device")
        if (compose.onAllNodes(hasText("Tipp-Test") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) {
            click("Tipp-Test")
            shot("21-tipp-test")
            click("Abbrechen")
        }
        // The explanations of a settings page sit behind the ⓘ in the top bar.
        open(Routes.settings(SettingsCategory.BATTERY.key), "20-battery")
        clickDescription("Erklärungen anzeigen")
        shot("20-battery-erklaerungen")

        open(Routes.RECORDING, "30-aufzeichnung")
        open(Routes.ALARMS, "31-wecker")
        // trying out several alarms: counts down, and asks afterwards whether they were felt
        app.repo.update { it.copy(wakeBoost = true, wakeTest = true, wakeNextAt = System.currentTimeMillis() / 1000 + 42) }
        settle()
        compose.onNode(hasText("Vibriert in", substring = true)).assertExists()
        shot("31-wecker-test")
        app.repo.update { it.copy(wakeBoost = false, wakeTest = false, wakeNextAt = 0) }
        app.prefs.seriesAsk = true
        settle()
        click("Ja")
        org.junit.Assert.assertTrue(app.prefs.seriesConfirmed)
        org.junit.Assert.assertFalse(app.prefs.seriesAsk)
        open(Routes.alarm(0), "32-wecker-bearbeiten")
        open(Routes.alarm(-1), "33-wecker-neu")
        open(Routes.TOOLS_BREATHE, "34-atemuebung")
        open(Routes.TOOLS_FOCUS, "35-fokus")
        open(Routes.sleepEdit(LocalDate.now().toEpochDay()), "36-schlaf-bearbeiten")
        app.db.workouts().forEach { w -> open(Routes.workout(w.id), "37-training-${w.id}") }
        open(Routes.WHATS_NEW, "41-was-ist-neu")
        open(Routes.ENTRIES, "42-eintraege")
        open(Routes.HELP, "43-hilfe")
        click("In einem Diagramm fehlen Stunden oder Werte")
        shot("43-hilfe-offen")
        open(Routes.PROGRESS, "40-fortschritt")
        listOf("Woche", "Jahr").forEach { click(it); shot("40-fortschritt-$it") }
        listOf("Schritte", "Ruhepuls").forEach { click(it); shot("40-fortschritt-kalender-$it") }
        open(Routes.HOME, "01-heute-zurueck")
    }

    private fun open(target: String, shotName: String) {
        route = target
        settle()
        shot(shotName)
    }

    /** Every period of the screen; screenshots of a week and of a long one. */
    private fun periods(prefix: String) {
        Period.entries.drop(1).forEach { p ->
            click(p.label)
            if (p == Period.WEEK || p == Period.MONTHS3) shot("$prefix-${p.name.lowercase()}")
        }
        click(Period.DAY.label)
    }

    private fun click(text: String) {
        val nodes = compose.onAllNodes(hasText(text) and hasClickAction())
        if (nodes.fetchSemanticsNodes().isEmpty()) return
        nodes.onFirst().performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    private fun clickDescription(text: String) {
        val nodes = compose.onAllNodes(hasContentDescription(text) and hasClickAction())
        if (nodes.fetchSemanticsNodes().isEmpty()) return
        nodes.onFirst().performSemanticsAction(SemanticsActions.OnClick)
        settle()
    }

    /** Lets navigation, animations and the database loads finish. */
    private fun settle() {
        var quiet = 0
        var rounds = 0
        // At least a second: navigation fades and pager scrolls take up to 700 ms.
        while ((quiet < 3 || rounds < 10) && rounds < 300) {
            compose.mainClock.advanceTimeBy(100)
            compose.waitForIdle()
            if (ScreenLoads.running.get() == 0) quiet++ else {
                quiet = 0
                Thread.sleep(20)
            }
            rounds++
        }
    }

    /** Rows down to the last one that differs from the background at the bottom. */
    private fun contentHeight(b: Bitmap): Int {
        val background = b.getPixel(0, b.height - 1)
        val row = IntArray(b.width)
        for (y in b.height - 1 downTo 1) {
            b.getPixels(row, 0, b.width, 0, y, b.width, 1)
            if (row.any { it != background }) return minOf(b.height, y + 24)
        }
        return b.height
    }

    private fun shot(name: String) {
        try {
            val bitmap = try {
                compose.onRoot().captureToImage().asAndroidBitmap()
            } catch (e: Throwable) {
                val view = compose.activity.window.decorView
                Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
            }
            // Half size, cut below the content, as JPEG: small enough to keep every run.
            val height = contentHeight(bitmap)
            val small = Bitmap.createScaledBitmap(Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, height), bitmap.width / 2, height / 2, true)
            File(shots, "$name.jpg").outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        } catch (e: Throwable) {
            println("Kein Bildschirmfoto für $name: $e")
        }
    }
}
