package com.evcalex.testcard.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.evcalex.testcard.core.sync.SourceDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The real app, on the JVM, 1080p like the TV: add a source, let it import, look at the screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class FlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun addASourceAndBrowse() {
        FakeProvider().use { provider ->
            val app = (rule.activity.application as TestApp).controller
            rule.waitUntil(20_000) { app.ready }
            Screens.shoot(rule, "00-first-launch")
            app.changeLocalMode(true)
            runBlocking(Dispatchers.IO) { app.saveSource(null, SourceDraft("xtream", "Panel", provider.url, "u", "p")) }
            rule.waitUntil(60_000) { app.sources.firstOrNull()?.channels?.let { it > 0 } == true }
            Screens.settle(rule, 3000)
            Screens.shoot(rule, "01-home")
            Screens.press(rule, listOf(Key.DirectionUp, Key.DirectionRight))
            Screens.shoot(rule, "02-nav-focus")
            Screens.press(rule, listOf(Key.DirectionCenter), settleMs = 2500)
            Screens.shoot(rule, "03-live-tv")
            println("sources=${app.sources.map { "${it.name}: ${it.channels} ch, ${it.movies} movies, ${it.series} series" }}")
        }
    }
}
