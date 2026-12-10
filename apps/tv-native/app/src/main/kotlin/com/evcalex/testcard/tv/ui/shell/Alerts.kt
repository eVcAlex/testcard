package com.evcalex.testcard.tv.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.evcalex.testcard.core.db.Reminder
import com.evcalex.testcard.core.playback.clock24
import com.evcalex.testcard.core.nowMs
import com.evcalex.testcard.tv.ui.components.AppButton
import com.evcalex.testcard.tv.ui.components.AppText
import com.evcalex.testcard.tv.ui.components.Glyph
import com.evcalex.testcard.tv.ui.components.GlyphIcon
import com.evcalex.testcard.tv.ui.components.Modal
import com.evcalex.testcard.tv.ui.components.trapFocus
import com.evcalex.testcard.tv.ui.theme.Palette
import kotlinx.coroutines.delay

/** A reminder left unanswered goes away after this; it is not shown again. */
private const val REMINDER_SHOWN_MS = 90_000L

/**
 * "Starting now": a programme the viewer asked to be reminded of, over whatever is on screen (the player too). The remote is on
 * Watch; Back or Not now puts it away.
 */
@Composable
fun ReminderCard(reminder: Reminder, onWatch: () -> Unit, onDismiss: () -> Unit) {
    val watch = remember { FocusRequester() }
    LaunchedEffect(reminder.key) {
        runCatching { watch.requestFocus() }
        delay(REMINDER_SHOWN_MS)
        onDismiss()
    }
    var now by remember { mutableLongStateOf(nowMs()) }
    LaunchedEffect(reminder.key) { while (true) { now = nowMs(); delay(5_000) } }
    val when_ = if (now < reminder.start) "Starts at ${clock24(reminder.start)}" else "Started at ${clock24(reminder.start)}"
    Modal(onDismiss) {
        CornerCard {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.Bell, Palette.accent, 26.dp)
                AppText("Reminder · $when_", 20, Palette.muted, FontWeight.Medium, maxLines = 1)
            }
            AppText(reminder.title, 32, Palette.foreground, FontWeight.SemiBold, maxLines = 2)
            AppText(reminder.channelName, 22, Palette.muted, maxLines = 1)
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AppButton("Watch", onWatch, primary = true, focusRequester = watch)
                AppButton("Not now", onDismiss)
            }
        }
    }
}

/** "Still watching?": the sleep timer is about to stop the picture. Any choice here keeps it going. */
@Composable
fun SleepCard(stopsAt: Long, onKeepWatching: () -> Unit) {
    val keep = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { keep.requestFocus() } }
    var now by remember { mutableLongStateOf(nowMs()) }
    LaunchedEffect(stopsAt) { while (true) { now = nowMs(); delay(1_000) } }
    val left = Math.max(0L, (stopsAt - now + 999) / 1000)
    Modal(onKeepWatching) {
        CornerCard {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.Moon, Palette.accent, 26.dp)
                AppText("Sleep timer", 20, Palette.muted, FontWeight.Medium, maxLines = 1)
            }
            AppText("Still watching?", 32, Palette.foreground, FontWeight.SemiBold, maxLines = 1)
            AppText("The picture stops in $left s.", 22, Palette.muted, maxLines = 1)
            Row(Modifier.padding(top = 10.dp)) { AppButton("Keep watching", onKeepWatching, primary = true, focusRequester = keep) }
        }
    }
}

@Composable
private fun CornerCard(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = 56.dp, bottom = 56.dp).width(560.dp).trapFocus()
                .background(Palette.raised, RoundedCornerShape(24.dp)).border(1.dp, Palette.border, RoundedCornerShape(24.dp)).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { content() }
    }
}
