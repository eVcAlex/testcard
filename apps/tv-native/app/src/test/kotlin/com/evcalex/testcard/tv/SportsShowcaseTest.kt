package com.evcalex.testcard.tv

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.evcalex.testcard.tv.ui.components.AppText
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.allowHardware
import com.evcalex.testcard.core.sports.Fixture
import com.evcalex.testcard.core.sports.MatchDetails
import com.evcalex.testcard.core.sports.SportsEvent
import com.evcalex.testcard.core.sports.fetchEspnFixtures
import com.evcalex.testcard.core.sports.fetchMatchDetails
import com.evcalex.testcard.tv.ui.sections.MatchPageContent
import com.evcalex.testcard.tv.ui.sections.SportsHome
import com.evcalex.testcard.tv.ui.sections.WatchOption
import com.evcalex.testcard.tv.ui.theme.Palette
import com.evcalex.testcard.tv.ui.theme.TestcardTheme
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

/**
 * The Sports screens drawn with ESPN's real games: today's fixtures and yesterday's results, a finished game's lineups, scorers and
 * stats, crests loaded. No provider: the channels under "Watch on" are examples. Shots in build/screenshots/showcase-*.png.
 * Skipped when ESPN cannot be reached.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class SportsShowcaseTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private sealed interface Screen
    private class Home(val scores: Boolean) : Screen
    private class Match(val e: SportsEvent, val details: MatchDetails?, val scores: Boolean) : Screen

    @Test
    fun drawsTheSportsScreensWithRealGames() {
        val zone = ZoneId.of("Europe/London")
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        fun <T> off0(block: () -> T): T = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) { block() }
        // Built off the main thread: making a TLS client is a slow call the debug build refuses there.
        val http = off0 { OkHttpClient() }
        val today = LocalDate.now(zone)
        fun <T> off(block: () -> T): T = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) { block() }
        val fixtures: List<Fixture> = off { runCatching { fetchEspnFixtures(http, listOf(today.minusDays(1), today, today.plusDays(1))) }.getOrDefault(emptyList()) }
        assumeTrue("ESPN not reachable", fixtures.isNotEmpty())
        println("showcase: ${fixtures.size} ESPN fixtures")
        val now = System.currentTimeMillis()
        val events = fixtures.filter { it.id != null }.map { f ->
            SportsEvent("espn:${f.id}", "${f.home} v ${f.away}", f.league, f.home to f.away, f.startsAt, listOf("a:${f.id}", "b:${f.id}"), true, f)
        }.sortedBy { it.startsAt }
        // A finished Premier League game for the lineups, scorers and stats; the next one for the page before kick-off.
        val finished = events.filter { it.league == "epl" && it.fixture?.state == "post" }.maxByOrNull { (it.fixture?.homeScore?.toIntOrNull() ?: 0) + (it.fixture?.awayScore?.toIntOrNull() ?: 0) }
        val next = events.firstOrNull { it.league == "epl" && it.fixture?.state != "post" }
        val finishedDetails = finished?.fixture?.let { off { runCatching { fetchMatchDetails(http, it) }.getOrNull() } }
        val nextDetails = next?.fixture?.let { off { runCatching { fetchMatchDetails(http, it) }.getOrNull() } }
        println("showcase: finished ${finished != null} lineups ${finishedDetails?.lineups?.size} stats ${finishedDetails?.stats?.size}, next ${next != null}")

        // Crests come over the network; hardware bitmaps cannot be drawn into a test's screenshot.
        SingletonImageLoader.setUnsafe { context -> ImageLoader.Builder(context).allowHardware(false).components { add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = { http })); add(coil3.decode.BitmapFactoryDecoder.Factory()) }.build() }
        var screen by mutableStateOf<Screen>(Home(false))
        val favourites = listOf("epl", "championship", "scottish-premiership", "uefa")
        // The viewer follows the next Premier League game's home side, so their games lead the page.
        val prefs = com.evcalex.testcard.core.sports.SportsPrefs(teams = listOfNotNull(next?.fixture?.let { com.evcalex.testcard.core.sports.FollowedTeam(it.home, it.homeLogo) }))
        val options = listOf(
            WatchOption("a", "Sky Sports Premier League", "FHD"),
            WatchOption("b", "Sky Sports Main Event", "HD"),
            WatchOption("c", "Prime CA 007", null),
        )
        rule.setContent {
            TestcardTheme {
                Box(Modifier.fillMaxSize().background(Palette.background)) {
                    when (val s = screen) {
                        is Home -> SportsHome(events, prefs.copy(showScores = s.scores), favourites, now, zone, mutableMapOf<String, FocusRequester>(), { _, _ -> }, {}, { _, _ -> })
                        is Match -> MatchPageContent(s.e, now, zone, s.scores, options, s.details, {}, {}, follows = { prefs.follows(it) })
                    }
                    TabsLikeTheApp()
                }
            }
        }
        fun settle() = repeat(40) { Thread.sleep(250); rule.mainClock.advanceTimeBy(50); rule.waitForIdle() }
        settle()
        Screens.shoot(rule, "showcase-1-home")
        screen = Home(true); settle()
        Screens.shoot(rule, "showcase-2-home-scores")
        if (finished != null) {
            screen = Match(finished, finishedDetails, true); settle()
            Screens.shoot(rule, "showcase-3-match-scores")
            screen = Match(finished, finishedDetails, false); settle()
            Screens.shoot(rule, "showcase-4-match-no-scores")
        }
        if (next != null) {
            screen = Match(next, nextDetails, false); settle()
            Screens.shoot(rule, "showcase-5-match-before")
        }
    }
}

/** The app's top bar as it sits over the Sports tab, so the shots read as the app's. Drawn here: the shell needs a provider. */
@androidx.compose.runtime.Composable
private fun TabsLikeTheApp() {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().padding(start = 64.dp, end = 44.dp, top = 28.dp)) {
        androidx.compose.foundation.layout.Row(Modifier.align(androidx.compose.ui.Alignment.TopStart).padding(top = 10.dp)) {
            AppText("test", 30, Palette.foreground, FontWeight.SemiBold, letterSpacing = -0.5f)
            AppText("card", 30, Palette.accent, FontWeight.SemiBold, letterSpacing = -0.5f)
        }
        androidx.compose.foundation.layout.Row(
            Modifier.align(androidx.compose.ui.Alignment.TopCenter).background(androidx.compose.ui.graphics.Color(0x14FFFFFF), androidx.compose.foundation.shape.CircleShape).padding(6.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp),
        ) {
            for (tab in listOf("Home", "Live TV", "Sports", "Movies", "Series")) {
                val on = tab == "Sports"
                androidx.compose.foundation.layout.Box(Modifier.background(if (on) androidx.compose.ui.graphics.Color(0x33FFFFFF) else androidx.compose.ui.graphics.Color.Transparent, androidx.compose.foundation.shape.CircleShape).padding(horizontal = 26.dp, vertical = 12.dp)) {
                    AppText(tab, 24, if (on) Palette.foreground else Palette.muted, FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}
