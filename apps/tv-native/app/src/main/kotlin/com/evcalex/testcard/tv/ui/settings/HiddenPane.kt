package com.evcalex.testcard.tv.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.evcalex.testcard.core.db.HiddenEntry
import com.evcalex.testcard.core.db.listHidden
import com.evcalex.testcard.core.db.unhide
import com.evcalex.testcard.tv.AppController
import com.evcalex.testcard.tv.ui.components.AppText
import com.evcalex.testcard.tv.ui.theme.Palette
import kotlinx.coroutines.launch

internal fun hiddenKind(kind: String) = when (kind) { "live" -> "Live TV category"; "movies" -> "Movies category"; "series" -> "Series category"; else -> "Channel" }

/**
 * What was hidden, on any device, one row each: OK shows it again. The list is lazy, as it can run to hundreds of channels,
 * and the remote stays at the same place in it when a row goes.
 */
@Composable
internal fun HiddenPane(app: AppController) {
    val entries by produceState<List<HiddenEntry>?>(null, app.version) { value = app.db.read { it.listHidden() } }
    val mixed = app.sources.size > 1
    val scope = rememberCoroutineScope()
    // The place in the list of the row just shown again, for the remote to land on whatever moved up into it.
    var refocus by remember { mutableStateOf<Int?>(null) }
    val again = remember { FocusRequester() }
    LaunchedEffect(entries) {
        if (refocus == null || entries.isNullOrEmpty()) return@LaunchedEffect
        withFrameNanos { }
        runCatching { again.requestFocus() }
        refocus = null
    }
    Column(Modifier.fillMaxSize().padding(start = 8.dp, end = 44.dp, top = 40.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        AppText("Hidden", 40, Palette.foreground, FontWeight.Bold)
        val list = entries ?: return@Column
        AppText(
            if (list.isEmpty()) "Nothing is hidden. Hide a category from its page in Browse all, or a channel from its options."
            else "These are left out of every list, row and search, on all your devices. OK on one shows it again.",
            22, Palette.muted,
        )
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 8.dp, bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(list, key = { _, entry -> "${entry.sourceId}|${entry.kind}|${entry.key}" }) { index, entry ->
                ValueRow(
                    entry.label,
                    {
                        refocus = minOf(index, list.size - 2)
                        scope.launch {
                            app.db.write { it.unhide(entry.sourceId, entry.kind, entry.key) }
                            app.sync.notifyLocalChange()
                            app.bump()
                        }
                    },
                    value = "Show again",
                    lines = listOf(RowLine(if (mixed) "${hiddenKind(entry.kind)}  ·  ${entry.sourceName}" else hiddenKind(entry.kind))),
                    focusRequester = if (index == refocus) again else null,
                )
            }
        }
    }
}
