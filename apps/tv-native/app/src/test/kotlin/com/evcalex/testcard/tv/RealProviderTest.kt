package com.evcalex.testcard.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.evcalex.testcard.core.db.one
import com.evcalex.testcard.core.db.saveMovieHome
import com.evcalex.testcard.core.db.saveSeriesHome
import com.evcalex.testcard.core.db.savedMovieHome
import com.evcalex.testcard.core.db.savedSeriesHome
import com.evcalex.testcard.tv.ui.home.buildStartRows
import com.evcalex.testcard.tv.ui.home.movieShelvesFor
import com.evcalex.testcard.tv.ui.home.seriesShelvesFor
import com.evcalex.testcard.core.db.homeLiveLists
import com.evcalex.testcard.core.db.resolveHomeFocus
import com.evcalex.testcard.core.sync.SourceDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The app against a real provider, on a machine that can reach it: set PROVIDER_URL, PROVIDER_USER and PROVIDER_PASS in
 * the environment (skipped otherwise, so CI never runs it). The login is read here and handed to the app in memory only;
 * nothing prints it, and screenshots stay in app/build. Prints counts and timings only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class RealProviderTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun theRealProvider() {
        val url = System.getenv("PROVIDER_URL"); val user = System.getenv("PROVIDER_USER"); val pass = System.getenv("PROVIDER_PASS")
        assumeTrue("PROVIDER_URL, PROVIDER_USER and PROVIDER_PASS not set", !url.isNullOrBlank() && !user.isNullOrBlank() && !pass.isNullOrBlank())
        val app = (rule.activity.application as TestApp).controller
        rule.waitUntil(20_000) { app.ready }
        app.changeLocalMode(true)
        val started = System.currentTimeMillis()
        runBlocking(Dispatchers.IO) { app.saveSource(null, SourceDraft("xtream", "Provider", if (url!!.startsWith("http")) url else "http://$url", user!!, pass!!)) }
        Screens.settle(rule, 1500)
        Screens.shoot(rule, "provider-00-importing")
        rule.waitUntil(600_000) { app.sources.firstOrNull()?.let { it.channels > 0 && it.movies > 0 && it.series > 0 } == true }
        val imported = System.currentTimeMillis() - started
        Screens.settle(rule, 5000)
        Screens.shoot(rule, "provider-01-home")
        // A refresh while Live TV opens: the screen must not wait for the import (on a TV it once sat blank for a minute).
        run {
            fun texts() = rule.onAllNodes(androidx.compose.ui.test.hasText("", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size
            val refresh = app.scope.launch { app.refreshSource(app.sources.single().id) }
            val at = System.currentTimeMillis()
            Screens.openSection(rule, 1, settleMs = 100)
            var shown = -1L
            while (System.currentTimeMillis() - at < 180_000) {
                Screens.settle(rule, 500)
                val n = texts()
                if (n > 25) { shown = System.currentTimeMillis() - at; break }
            }
            println("Live TV showed ${shown}ms into a refresh (refresh done: ${refresh.isCompleted})")
            Screens.shoot(rule, "provider-01b-live-during-refresh")
            org.junit.Assert.assertTrue("Live TV waited for the import", shown in 0..15_000)
            runBlocking { refresh.join() }
            Screens.back(rule, 800)
            Screens.press(rule, listOf(Key.DirectionLeft), settleMs = 300)
            Screens.press(rule, listOf(Key.DirectionCenter), settleMs = 3000)
        }
        Screens.openSection(rule, 1)
        Screens.shoot(rule, "provider-02-live")
        Screens.press(rule, listOf(Key.DirectionDown, Key.DirectionDown), settleMs = 800)
        Screens.shoot(rule, "provider-03-live-down")
        // A reminder coming up: within moments the card is over the screen, the remote on Watch.
        val channel = runBlocking { app.db.read { c -> c.one("SELECT id FROM channels ORDER BY id LIMIT 1") { it.getText(0) } } }!!
        val soon = com.evcalex.testcard.core.nowMs() + 30_000
        rule.runOnUiThread { app.toggleReminder(com.evcalex.testcard.core.db.Reminder(channel, "Test channel", "The programme you asked about", soon, soon + 30 * 60_000)) }
        Screens.settle(rule, 7000)
        Screens.shoot(rule, "provider-03e-reminder-card")
        org.junit.Assert.assertNotNull("The reminder showed", app.dueReminder)
        rule.runOnUiThread { app.finishReminder() }
        Screens.settle(rule, 1000)
        // The lists, by country and subject.
        Screens.press(rule, listOf(Key.DirectionLeft, Key.DirectionLeft, Key.DirectionLeft), settleMs = 1200)
        Screens.shoot(rule, "provider-03b-live-lists")
        Screens.back(rule, 800)
        Screens.openSection(rule, 1)
        Screens.shoot(rule, "provider-04-movies")
        // Into the first row and along it: the focused poster and the row gliding under it.
        Screens.press(rule, listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionRight, Key.DirectionRight, Key.DirectionRight, Key.DirectionRight), settleMs = 1200)
        Screens.shoot(rule, "provider-06-movies-row")
        Screens.press(rule, listOf(Key.DirectionDown), settleMs = 1200)
        Screens.shoot(rule, "provider-07-movies-next-row")
        // A film's page (its details and picture are fetched from the provider on open); it has no More like this.
        Screens.press(rule, listOf(Key.DirectionCenter), settleMs = 6000)
        Screens.shoot(rule, "provider-08-movie-page")
        Screens.back(rule, 1500)
        Screens.openSection(rule, 1)
        Screens.shoot(rule, "provider-05-series")
        // A show's page (its episodes are fetched from the provider on open), then down to its episodes (it has no More like this).
        Screens.press(rule, listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter), settleMs = 8000)
        Screens.shoot(rule, "provider-10-series-page")
        Screens.press(rule, listOf(Key.DirectionDown), settleMs = 1500)
        Screens.shoot(rule, "provider-11-series-episodes")
        Screens.press(rule, listOf(Key.DirectionDown, Key.DirectionDown), settleMs = 1500)
        Screens.shoot(rule, "provider-12-series-more")
        Screens.back(rule, 1500)
        // Settings, Home: from Automatic (live TV first for a new profile, as provider-01 shows) to films and series first.
        // The list of settings, then Home's own page: OK opens it, the remote lands on its first choice, Back comes back.
        Screens.openSection(rule, 2)
        Screens.press(rule, listOf(Key.DirectionDown), settleMs = 800)
        Screens.shoot(rule, "provider-13a-settings")
        Screens.press(rule, listOf(Key.DirectionCenter), settleMs = 800)
        Screens.press(rule, listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter), settleMs = 800)
        Screens.shoot(rule, "provider-13-settings-home")
        org.junit.Assert.assertEquals(com.evcalex.testcard.core.db.HomeFocus.Watch, app.homeFocus)
        Screens.back(rule, 800)
        Screens.shoot(rule, "provider-13b-settings-back")
        // Sources: a row per source (OK on one opens its actions in a dialog window, which this harness's keys do not reach).
        Screens.press(rule, listOf(Key.DirectionUp, Key.DirectionCenter), settleMs = 1500)
        Screens.shoot(rule, "provider-13c-settings-sources")
        Screens.back(rule, 800)
        // Account and updates, the last row, five down from Sources.
        Screens.press(rule, listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter), settleMs = 1000)
        Screens.shoot(rule, "provider-13e-settings-account")
        Screens.back(rule, 800)
        // Back to pages already visited (Settings is one right of Series): they are kept built, so OK on the tab shows the page at once.
        for ((steps, name) in listOf(-2 to "movies", 1 to "series", -2 to "live", 2 to "series")) {
            Screens.back(rule)
            Screens.press(rule, if (steps >= 0) List(steps) { Key.DirectionRight } else List(-steps) { Key.DirectionLeft })
            val at = System.nanoTime()
            Screens.press(rule, listOf(Key.DirectionCenter), settleMs = 0)
            rule.waitForIdle()
            println("Switched to $name in ${(System.nanoTime() - at) / 1_000_000}ms")
        }
        Screens.shoot(rule, "provider-13f-series-again")
        Screens.openSection(rule, -3, settleMs = 1500)
        // The hero asks for the focused film's details after a short rest, timed on Compose's clock, which this harness only moves when told.
        // Down lands on the first film, whose details an earlier visit fetched: a few along is one never looked at.
        Screens.press(rule, listOf(Key.DirectionRight, Key.DirectionRight, Key.DirectionRight), settleMs = 0)
        val before = runBlocking { app.db.read { c -> c.one("SELECT COUNT(*) FROM movies WHERE details_fetched_at IS NOT NULL") { r -> r.getLong(0) } } }!!
        rule.mainClock.advanceTimeBy(1000)
        Screens.settle(rule, 5000)
        Screens.shoot(rule, "provider-14-home-films-first")
        val after = runBlocking { app.db.read { c -> c.one("SELECT COUNT(*) FROM movies WHERE details_fetched_at IS NOT NULL") { r -> r.getLong(0) } } }!!
        org.junit.Assert.assertTrue("Home's hero fetched the focused film's details", after > before)
        // A channel full screen: it opens with the slim banner (number, logo, now and next), and down changes channel keeping it.
        Screens.openSection(rule, 1, settleMs = 2000)
        Screens.press(rule, listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionCenter), settleMs = 5000)
        Screens.shoot(rule, "provider-15-channel-banner")
        Screens.press(rule, listOf(Key.DirectionDown), settleMs = 5000)
        Screens.shoot(rule, "provider-16-channel-banner-next")
        // Quick presses go straight through: the channel being passed shows its name, and only the last one connects.
        Screens.press(rule, listOf(Key.DirectionDown, Key.DirectionDown, Key.DirectionDown), settleMs = 100)
        Screens.shoot(rule, "provider-16b-quick-zap")
        Screens.press(rule, listOf(Key.DirectionUp, Key.DirectionUp), settleMs = 5000)
        Screens.shoot(rule, "provider-16c-quick-zap-landed")
        // Any other key trades the banner for the full controls.
        Screens.press(rule, listOf(Key.DirectionCenter), settleMs = 1500)
        Screens.shoot(rule, "provider-17-player-controls")
        // Back hides the controls; then Left opens the channel list over the picture, and OK on another channel changes to it.
        Screens.back(rule, 1000)
        Screens.press(rule, listOf(Key.DirectionLeft), settleMs = 4000)
        Screens.shoot(rule, "provider-18-channel-list")
        Screens.press(rule, listOf(Key.DirectionDown, Key.DirectionDown), settleMs = 3000)
        Screens.shoot(rule, "provider-19-channel-list-moved")
        Screens.press(rule, listOf(Key.DirectionCenter), settleMs = 5000)
        Screens.shoot(rule, "provider-20-channel-from-list")
        // The controls' next-channel key: the next channel opens in the player, and OK after it stays in the player.
        Screens.press(rule, listOf(Key.DirectionCenter), settleMs = 1500)
        Screens.press(rule, listOf(Key.DirectionRight, Key.DirectionCenter), settleMs = 300)
        Screens.shoot(rule, "provider-21-next-channel-at-once")
        Screens.settle(rule, 4000)
        Screens.shoot(rule, "provider-22-next-channel")
        Screens.press(rule, listOf(Key.DirectionCenter), settleMs = 1500)
        Screens.shoot(rule, "provider-23-next-channel-ok")
        // Live rewind with no pause first: Up from the keys to the bar of recorded minutes, then Left goes 30 seconds back.
        Screens.press(rule, listOf(Key.DirectionUp), settleMs = 1000)
        Screens.shoot(rule, "provider-24-rewind-bar")
        Screens.press(rule, listOf(Key.DirectionLeft), settleMs = 4000)
        Screens.shoot(rule, "provider-25-rewind-back")
        // The sleep timer, in the options row: the controls again (Back hides them, OK brings them back on Play), Down to the
        // options, along to Sleep, and OK sets 30 minutes.
        Screens.back(rule, 1000)
        Screens.press(rule, listOf(Key.DirectionCenter), settleMs = 1000)
        Screens.press(rule, listOf(Key.DirectionDown), settleMs = 800)
        Screens.press(rule, List(4) { Key.DirectionRight } + listOf(Key.DirectionCenter), settleMs = 800)
        Screens.shoot(rule, "provider-26-sleep-option")
        org.junit.Assert.assertEquals(com.evcalex.testcard.core.playback.SleepChoice.Min30, app.sleepChoice)
        // On to "End of programme", here 50 seconds away: the minute's warning is over the picture at once.
        rule.runOnUiThread { repeat(4) { app.cycleSleep(com.evcalex.testcard.core.nowMs() + 50_000) } }
        Screens.settle(rule, 2500)
        Screens.shoot(rule, "provider-27-sleep-warning")
        org.junit.Assert.assertEquals(com.evcalex.testcard.core.playback.SleepChoice.EndOfProgramme, app.sleepChoice)
        rule.runOnUiThread { app.cancelSleep() }
        Screens.settle(rule, 1000)
        // Home pressed mid-channel: the player closes (nothing plays unseen), and back in the app the remote is on the guide block the
        // channel was opened from.
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        Screens.settle(rule, 1500)
        rule.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        Screens.settle(rule, 2500)
        Screens.shoot(rule, "provider-28-back-from-home")
        // What Home reads on a cold start, step by step, on the stored catalogue (nothing cached).
        runBlocking(Dispatchers.IO) {
            val id = app.sources.single().id
            fun <T> timed(name: String, block: () -> T): T { val at = System.nanoTime(); val r = block(); println("Home step $name: ${(System.nanoTime() - at) / 1_000_000}ms"); return r }
            for (sourceId in listOf(null, id)) {
                val movies = timed("movie shelves") { runBlocking { app.db.read { it.movieShelvesFor(sourceId) } } }
                val series = timed("series shelves") { runBlocking { app.db.read { it.seriesShelvesFor(sourceId) } } }
                val focus = timed("focus") { runBlocking { app.db.read { it.resolveHomeFocus(app.homeFocus) } } }
                val onNow = timed("on now") { runBlocking { app.db.read { it.homeLiveLists(sourceId, "GB") } } }
                timed("start rows") { runBlocking { app.db.read { it.buildStartRows(sourceId, movies, series, focus, onNow) } } }
                runBlocking { app.db.write { it.saveMovieHome(sourceId, "timing", movies); it.saveSeriesHome(sourceId, "timing", series) } }
                val savedMovies = timed("saved movie shelves") { runBlocking { app.db.read { it.savedMovieHome(sourceId, "timing") } } }
                val savedSeries = timed("saved series shelves") { runBlocking { app.db.read { it.savedSeriesHome(sourceId, "timing") } } }
                org.junit.Assert.assertEquals(movies.map { sh -> sh.items.map { it.id } }, savedMovies!!.map { sh -> sh.items.map { it.id } })
                org.junit.Assert.assertEquals(series.map { sh -> sh.items.map { it.id } }, savedSeries!!.map { sh -> sh.items.map { it.id } })
            }
        }
        val s = app.sources.single()
        println("provider imported in ${imported}ms: ${s.channels} channels, ${s.movies} movies, ${s.series} series")
    }
}
