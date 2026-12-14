package com.evcalex.testcard.tv

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.evcalex.testcard.core.sync.SourceDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Live TV's lists driven hard against the real provider: fast runs of keys through the rail and the guide, during a refresh,
 * the way a viewer browsing categories does. Looks for layout errors (a TV crashed with "Place was called on a node which was
 * placed already"). Skipped without PROVIDER_URL, PROVIDER_USER and PROVIDER_PASS. Prints counts only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = TestApp::class, qualifiers = "w960dp-h540dp-land-xhdpi")
class CategoryStressTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    fun browsingCategoriesFast() {
        val url = System.getenv("PROVIDER_URL"); val user = System.getenv("PROVIDER_USER"); val pass = System.getenv("PROVIDER_PASS")
        assumeTrue("PROVIDER_URL, PROVIDER_USER and PROVIDER_PASS not set", !url.isNullOrBlank() && !user.isNullOrBlank() && !pass.isNullOrBlank())
        val app = (rule.activity.application as TestApp).controller
        rule.waitUntil(20_000) { app.ready }
        app.changeLocalMode(true)
        runBlocking(Dispatchers.IO) { app.saveSource(null, SourceDraft("xtream", "Provider", if (url!!.startsWith("http")) url else "http://$url", user!!, pass!!)) }
        rule.waitUntil(600_000) { app.sources.firstOrNull()?.let { it.channels > 0 } == true }
        Screens.settle(rule, 3000)
        Screens.openSection(rule, 1, settleMs = 3000)
        val random = java.util.Random(7)
        fun key(k: Key, settle: Long) {
            rule.onAllNodes(isRoot()).onFirst().performKeyInput { pressKey(k) }
            if (settle > 0) Screens.settle(rule, settle) else rule.mainClock.advanceTimeByFrame()
        }
        var sent = 0
        repeat(3) { round ->
            // A refresh in the second round: lists change under the remote.
            val refresh = if (round == 1) app.scope.launch { app.refreshSource(app.sources.single().id) } else null
            repeat(40) {
                key(Key.DirectionLeft, 0); sent++
                val steps = 1 + random.nextInt(12)
                val dir = if (random.nextBoolean()) Key.DirectionDown else Key.DirectionUp
                repeat(steps) { key(dir, if (random.nextInt(4) == 0) 60 else 0); sent++ }
                key(Key.DirectionRight, if (random.nextBoolean()) 0 else 120); sent++
                repeat(random.nextInt(6)) { key(if (random.nextBoolean()) Key.DirectionDown else Key.DirectionUp, 0); sent++ }
                if (random.nextInt(5) == 0) { key(Key.DirectionRight, 0); key(Key.DirectionLeft, 0); sent += 2 }
            }
            refresh?.let { runBlocking { it.join() } }
            Screens.settle(rule, 1000)
        }
        println("category stress: $sent keys, no layout error")
        Screens.shoot(rule, "stress-categories-end")
    }
}
