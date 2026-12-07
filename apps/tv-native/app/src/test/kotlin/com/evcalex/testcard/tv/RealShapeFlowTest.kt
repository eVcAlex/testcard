package com.evcalex.testcard.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.evcalex.testcard.core.sync.SourceDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The app with a source the size and shape of a real provider's (see [RealShape]): how it imports, and how each section looks. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class RealShapeFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun aRealSizedSource() {
        FakeProvider(realShape = true).use { provider ->
            val app = (rule.activity.application as TestApp).controller
            rule.waitUntil(20_000) { app.ready }
            app.changeLocalMode(true)
            val started = System.currentTimeMillis()
            runBlocking(Dispatchers.IO) { app.saveSource(null, SourceDraft("xtream", "Panel", provider.url, "u", "p")) }
            Screens.settle(rule, 1500)
            Screens.shoot(rule, "real-00-importing")
            rule.waitUntil(240_000) { app.sources.firstOrNull()?.let { it.channels > 0 && it.movies > 0 && it.series > 0 } == true }
            val imported = System.currentTimeMillis() - started
            val source = app.sources.single()
            assertEquals(8_830, source.channels)
            assertEquals(33_963, source.movies)
            assertEquals(18_389, source.series)
            Screens.settle(rule, 3000)
            Screens.shoot(rule, "real-01-home")
            // Home -> Live TV -> Movies -> Series, each one tab to the right of the last.
            Screens.openSection(rule, 1)
            Screens.shoot(rule, "real-02-live")
            Screens.press(rule, listOf(Key.DirectionDown, Key.DirectionDown), settleMs = 600)
            Screens.shoot(rule, "real-03-live-down")
            Screens.openSection(rule, 1)
            Screens.shoot(rule, "real-04-movies")
            Screens.openSection(rule, 1)
            Screens.shoot(rule, "real-05-series")
            val requests = provider.requests.size
            println("realShape imported in ${imported}ms; sources=${app.sources.map { "${it.channels} ch, ${it.movies} movies, ${it.series} series" }}; provider requests=$requests")
        }
    }
}
