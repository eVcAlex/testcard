package com.evcalex.testcard.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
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
            // The app's own window first; a popup (the live preview) opens a second root.
            rule.onAllNodes(isRoot()).onFirst().performKeyInput { pressKey(key) }
            settle(rule, settleMs)
        }
    }

    /** The remote's Back: through the activity, as the TV sends it (a key sent to Compose alone never reaches the app's back handlers). */
    fun back(rule: AndroidComposeTestRule<*, *>, settleMs: Long = 600) {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        settle(rule, settleMs)
    }

    /**
     * Opens another section: Back to the nav bar (onto the open section's tab), across, OK, then Down into the page, so the
     * next Back goes to the bar again rather than asking to leave the app.
     */
    fun openSection(rule: AndroidComposeTestRule<*, *>, stepsRight: Int, settleMs: Long = 2000) {
        back(rule)
        press(rule, if (stepsRight >= 0) List(stepsRight) { Key.DirectionRight } else List(-stepsRight) { Key.DirectionLeft })
        press(rule, listOf(Key.DirectionCenter), settleMs)
        press(rule, listOf(Key.DirectionDown))
    }

    /** The windows open over the app's own that are dialogs (not popups such as the live preview), from Android's list of windows. */
    private fun dialogViews(main: View): List<View> = runCatching {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        @Suppress("UNCHECKED_CAST")
        val views = (global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>).toList()
        views.filter { it !== main && it.isAttachedToWindow && it.visibility == View.VISIBLE && (it.layoutParams as? WindowManager.LayoutParams)?.type == WindowManager.LayoutParams.TYPE_APPLICATION }
    }.getOrDefault(emptyList())

    /** The whole window as the viewer sees it, drawn straight into a bitmap (Compose's own capture waits for real frames, which Robolectric has none of). */
    fun shoot(rule: AndroidComposeTestRule<*, *>, name: String): File {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        view.draw(canvas)
        // And the dialogs over it (the options sheets, a reminder), each where its window sits.
        for (window in dialogViews(view)) {
            val at = IntArray(2).also { window.getLocationOnScreen(it) }
            canvas.save()
            canvas.translate(at[0].toFloat(), at[1].toFloat())
            window.draw(canvas)
            canvas.restore()
        }
        // Off the main thread: the app runs StrictMode with penaltyDeath, which counts a bitmap compress as a slow call.
        return File(dir, "$name.png").also { file -> Thread { file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }.also { it.start() }.join() }
    }
}
