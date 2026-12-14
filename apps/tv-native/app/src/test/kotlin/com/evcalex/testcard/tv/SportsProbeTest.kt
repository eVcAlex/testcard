package com.evcalex.testcard.tv

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.evcalex.testcard.core.sports.Fixture
import com.evcalex.testcard.core.sports.buildSportsEvents
import com.evcalex.testcard.core.sports.byLeague
import com.evcalex.testcard.core.sports.eventSlots
import com.evcalex.testcard.core.sports.laterToday
import com.evcalex.testcard.core.sports.learnServiceZones
import com.evcalex.testcard.core.sports.liveNow
import com.evcalex.testcard.core.sync.SourceDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.URI
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * How well the sports hub reads the real provider's event channels: counts only, never a name. Fixtures come from ESPN's public
 * scoreboards (league and date only) to check the times. Skipped without PROVIDER_URL, PROVIDER_USER and PROVIDER_PASS.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class SportsProbeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val espn = mapOf(
        "football/nfl" to "nfl", "football/college-football" to "ncaaf", "basketball/nba" to "nba", "hockey/nhl" to "nhl",
        "basketball/mens-college-basketball" to "ncaab", "soccer/eng.1" to "epl", "soccer/esp.1" to "laliga", "soccer/ita.1" to "seriea",
        "soccer/ger.1" to "bundesliga", "soccer/fra.1" to "ligue1", "soccer/uefa.champions" to "uefa", "soccer/usa.1" to "mls", "mma/ufc" to "ufc",
    )

    private var fails = 0
    private var lastFail = ""

    private fun fixtures(): List<Fixture> {
        val out = ArrayList<Fixture>()
        val today = LocalDate.now(ZoneOffset.UTC)
        for ((path, league) in espn) for (d in -2L..1L) {
            val date = today.plusDays(d).format(DateTimeFormatter.BASIC_ISO_DATE)
            val text = runCatching { okhttp3.OkHttpClient().newCall(okhttp3.Request.Builder().url("https://site.api.espn.com/apis/site/v2/sports/$path/scoreboard?dates=$date").header("User-Agent", "Mozilla/5.0").build()).execute().use { it.body!!.string() } }.onFailure { fails++; lastFail = it.javaClass.simpleName }.getOrNull() ?: continue
            val events = runCatching { Json.parseToJsonElement(text).jsonObject["events"]?.jsonArray }.getOrNull() ?: continue
            for (e in events) {
                val o = e.jsonObject
                val at = runCatching { java.time.OffsetDateTime.parse(o["date"]!!.jsonPrimitive.content).toInstant().toEpochMilli() }.getOrNull() ?: continue
                val teams = o["competitions"]!!.jsonArray[0].jsonObject["competitors"]!!.jsonArray.map { (it.jsonObject["team"] as? JsonObject)?.get("shortDisplayName")?.jsonPrimitive?.content ?: (it.jsonObject["athlete"] as? JsonObject)?.get("displayName")?.jsonPrimitive?.content ?: "" }
                if (teams.size == 2) out += Fixture(league, teams[0], teams[1], at)
            }
        }
        return out
    }

    @Test
    fun readsTheProvidersEvents() {
        val url = System.getenv("PROVIDER_URL"); val user = System.getenv("PROVIDER_USER"); val pass = System.getenv("PROVIDER_PASS")
        assumeTrue("PROVIDER_URL, PROVIDER_USER and PROVIDER_PASS not set", !url.isNullOrBlank() && !user.isNullOrBlank() && !pass.isNullOrBlank())
        // The viewer is in the UK: their favourites and times.
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/London"))
        val app = (rule.activity.application as TestApp).controller
        rule.waitUntil(20_000) { app.ready }
        app.changeLocalMode(true)
        runBlocking(Dispatchers.IO) { app.saveSource(null, SourceDraft("xtream", "Provider", if (url!!.startsWith("http")) url else "http://$url", user!!, pass!!)) }
        rule.waitUntil(600_000) { app.sources.firstOrNull()?.let { it.channels > 0 } == true }
        runBlocking(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val started = System.nanoTime()
            val slots = app.db.read { it.eventSlots() }
            val readMs = (System.nanoTime() - started) / 1_000_000
            val names = slots.map { it.name }
            val fx = fixtures()
            val zones = learnServiceZones(names, fx)
            val built = System.nanoTime()
            val plain = buildSportsEvents(slots, com.evcalex.testcard.core.sports.ServiceZones(), now)
            val events = buildSportsEvents(slots, zones, now)
            val buildMs = (System.nanoTime() - built) / 1_000_000
            fun pct(a: Int, b: Int) = if (b == 0) "-" else "${100 * a / b}%"
            println("sports probe: slots ${slots.size} (read ${readMs}ms), with sides ${pct(names.count { it.sides != null }, names.size)}, timed ${pct(names.count { it.timed }, names.size)}, with a league ${pct(names.count { it.leagues.isNotEmpty() }, names.size)}")
            println("sports probe: services ${names.map { it.service }.distinct().size}, zones learnt ${zones.learnt.size} (${zones.learnt.values.groupingBy { it.id }.eachCount()}), ESPN fixtures ${fx.size}, failed requests $fails $lastFail")
            println("sports probe: games ${events.size} (default zones ${plain.size}, built ${buildMs}ms), on 2+ channels ${events.count { it.channelIds.size > 1 }}, most channels ${events.maxOfOrNull { it.channelIds.size } ?: 0}, untimed ${events.count { it.startsAt == null }}, with a league ${pct(events.count { it.league != null }, events.size)}")
            println("sports probe: live now ${liveNow(events, now).size}, later today ${laterToday(events, now).size}, leagues ${byLeague(events, now).map { "${it.first}:${it.second.size}" }}")
            val matched = events.count { e -> val s = e.sides; val t = e.startsAt; s != null && t != null && fx.any { f -> Math.abs(f.startsAt - t) <= 2 * 3_600_000L && (com.evcalex.testcard.core.sports.sameSide(s.first, f.home) || com.evcalex.testcard.core.sports.sameSide(s.first, f.away)) } }
            println("sports probe: games with sides matching an ESPN fixture within 2h: $matched")
            val later = laterToday(events, now); println("sports probe: now UTC hour ${java.time.Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).hour}, later today by hours ahead ${later.groupingBy { ((it.startsAt!! - now) / 3_600_000L).toInt() }.eachCount().toSortedMap()}, same start minute top ${later.groupingBy { it.startsAt }.eachCount().values.sortedDescending().take(5)}, later with a league ${later.count { it.league != null }}, later on 2+ channels ${later.count { it.channelIds.size > 1 }}")
        }

        // The tab itself, on the real provider: the day strip, the rail of competitions, a favourite's games.
        Screens.settle(rule, 2000)
        // The update offer (this build is older than the releases) would cover the page.
        runCatching { rule.waitUntil(15_000) { app.updates.prompting } }
        rule.runOnUiThread { app.updates.later() }
        Screens.openSection(rule, 2, settleMs = 4000)
        // ESPN's fixtures arrive a few seconds after the names.
        Screens.settle(rule, 20_000)
        Screens.shoot(rule, "sports-01-tab")
        println("sports probe focusables: " + rule.onAllNodes(androidx.compose.ui.test.isFocusable(), useUnmergedTree = true).fetchSemanticsNodes().filter { it.boundsInRoot.top < 100f }.map { "${it.boundsInRoot} ${it.config.map { e -> e.key.name }}" })
        println("sports probe focus before: " + rule.onAllNodes(androidx.compose.ui.test.isFocused(), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot })
        // Down from the tabs lands on Live now; Up from there is the hero's Match details, which opens the match page.
        Screens.press(rule, listOf(androidx.compose.ui.input.key.Key.DirectionDown), settleMs = 800)
        Screens.shoot(rule, "sports-01b-down")
        println("sports probe focus after down: " + rule.onAllNodes(androidx.compose.ui.test.isFocused(), useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot })
        Screens.press(rule, listOf(androidx.compose.ui.input.key.Key.DirectionUp, androidx.compose.ui.input.key.Key.DirectionRight), settleMs = 800)
        Screens.shoot(rule, "sports-01c-hero")
        Screens.press(rule, listOf(androidx.compose.ui.input.key.Key.DirectionCenter), settleMs = 8000)
        Screens.shoot(rule, "sports-02-match")
        Screens.back(rule, 1500)
        Screens.shoot(rule, "sports-03-back")
        Screens.press(rule, listOf(androidx.compose.ui.input.key.Key.DirectionDown), settleMs = 1500)
        Screens.shoot(rule, "sports-04-shelf")
        // A live game: its lineups are out.
        Screens.press(rule, listOf(androidx.compose.ui.input.key.Key.DirectionCenter), settleMs = 8000)
        Screens.shoot(rule, "sports-04b-live-match")
        Screens.back(rule, 1500)
        Screens.press(rule, listOf(androidx.compose.ui.input.key.Key.DirectionDown, androidx.compose.ui.input.key.Key.DirectionDown), settleMs = 1500)
        Screens.shoot(rule, "sports-05-shelves")
        Screens.press(rule, listOf(androidx.compose.ui.input.key.Key.DirectionCenter), settleMs = 8000)
        Screens.shoot(rule, "sports-06-match")
    }
}
