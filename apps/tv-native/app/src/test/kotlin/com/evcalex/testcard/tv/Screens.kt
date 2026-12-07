package com.evcalex.testcard.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import java.io.File

/** Where screenshots land: app/build/screenshots, which the loop reads (docs/agents/ui-loop.md). */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
object Screens {
    val dir = File("build/screenshots").also { it.mkdirs() }

    /** Lets background work finish and the screen redraw: real time passes (the app loads on other threads), the UI is pumped between. */
    fun settle(rule: AndroidComposeTestRule<*, *>, ms: Long = 1500) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { Thread.sleep(100); rule.waitForIdle() }
    }

    /** The remote: each key is sent as the TV would send it (through Compose's own key input), then the screen settles. */
    fun press(rule: AndroidComposeTestRule<*, *>, keys: List<Key>, settleMs: Long = 400) {
        for (key in keys) {
            rule.onRoot().performKeyInput { pressKey(key) }
            settle(rule, settleMs)
        }
    }

    /** The whole window as the viewer sees it, drawn straight into a bitmap (Compose's own capture waits for real frames, which Robolectric has none of). */
    fun shoot(rule: AndroidComposeTestRule<*, *>, name: String): File {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        // Off the main thread: the app runs StrictMode with penaltyDeath, which counts a bitmap compress as a slow call.
        return File(dir, "$name.png").also { file -> Thread { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }.also { it.start() }.join() }
    }
}
