package com.evcalex.testcard.tv.ui.sections

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.evcalex.testcard.tv.ui.components.AppText
import com.evcalex.testcard.tv.ui.components.Focusable
import com.evcalex.testcard.tv.ui.components.Glyph
import com.evcalex.testcard.tv.ui.components.GlyphIcon
import com.evcalex.testcard.tv.ui.components.trapFocus
import com.evcalex.testcard.tv.ui.theme.Palette
import kotlinx.coroutines.delay

/** One list the guide can show: "favourites", "recent", a category id, or "all". */
internal class GuideList(val id: String, val label: String, val count: Int, val mark: RailMark, /** The source it belongs to, when the rail is sectioned by source. */ val group: String? = null)

/** Whether the list is a source's (or everything's) "All channels", which has no category to pin or hide. */
internal fun GuideList.isAll() = id == "all" || id.startsWith("all:")

/** Whether the list is built from several provider categories or from the guide (a "TV Guide" or tidy list): there is no one category to pin or hide. */
internal fun GuideList.isDerived() = id.startsWith("guide:") || id.startsWith("tidy:") || id.startsWith("league:") || id.startsWith("local:") || id.startsWith("live:")

/**
 * The lists the rail draws: those in a collapsed section are left out, except [current], which stays so the remote has
 * somewhere to rest and the viewer can see where they are.
 */
internal fun visibleLists(lists: List<GuideList>, collapsed: Set<String>, current: String): List<GuideList> =
    lists.filter { it.group == null || it.group !in collapsed || it.id == current }

/** Where a list is among the rail's items: the separator after "recent" and each section heading are items of their own. */
internal fun railItemIndex(lists: List<GuideList>, id: String, collapsed: Set<String> = emptySet()): Int {
    var index = 0
    var group: String? = null
    for (item in visibleLists(lists, collapsed, id)) {
        if (item.group != null && item.group != group) { group = item.group; index++ }
        if (item.id == id) return index
        index++
        if (item.id == "recent") index++
    }
    return 0
}

/** The section headings in rail order, with how many lists each holds. */
internal fun sectionsOf(lists: List<GuideList>): List<Pair<String, Int>> =
    lists.mapNotNull { it.group }.groupingBy { it }.eachCount().entries.map { it.key to it.value }

/** A section's key: its heading is "Pinned" or the source name; a pinned one in a source's rail reads "Pinned · Source". */
internal const val PINNED_SECTION = "Pinned"
internal const val GUIDE_SECTION = "TV Guide"
/** The section of lists with no country ("VIP | UFC PPV", "24/7 | ENGLISH"). */
internal const val WORLDWIDE_SECTION = "Worldwide"
/** The provider's own groups, kept at the foot of the rail and folded away once the app has sorted them by country and subject. */
internal const val PROVIDER_SECTION = "Provider groups"

/** What the guide's heading says it is showing: "🇬🇧 UK · Sports" for a country's subject, else the list's own name. */
internal fun listTitle(lists: List<GuideList>, id: String?): String {
    val list = lists.firstOrNull { it.id == id } ?: return ""
    return if (com.evcalex.testcard.core.db.parseLiveListId(list.id) != null && list.group != null) "${list.group} · ${list.label}" else list.label
}

/** What the collapsed rail draws for a list. */
internal sealed interface RailMark {
    class Icon(val glyph: Glyph) : RailMark
    class Letters(val text: String) : RailMark
    /** Nothing: the section heading above it says enough ("Sports" under "🇬🇧 UK"). */
    data object None : RailMark
}

internal const val RAIL_COLLAPSED_W = 110
internal const val RAIL_OPEN_W = 440
private const val RAIL_ITEM_H = 60
private const val PICK_DELAY_MS = 250L

/**
 * The Live TV list rail. Collapsed: a strip of marks, not focusable. Open: names and counts over the guide, focus held
 * inside; resting on an item for [PICK_DELAY_MS] calls `onPick`; OK or Right calls `onClose(id)` with the item under the
 * remote; Back is handled by the caller. A separator follows "recent".
 */
@Composable
internal fun GuideRail(
    lists: List<GuideList>, current: String, open: Boolean,
    onPick: (String) -> Unit, onClose: (String) -> Unit, onLongPress: (GuideList) -> Unit,
    requesters: Map<String, FocusRequester>, state: LazyListState,
    collapsed: Set<String> = emptySet(), onToggle: (String) -> Unit = {},
) {
    var pending by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(pending) {
        val id = pending ?: return@LaunchedEffect
        delay(PICK_DELAY_MS)
        onPick(id)
    }
    LaunchedEffect(open) { if (!open) pending = null }
    // Closed, the rail takes no room: the guide's heading names the list, and Left from the guide opens the rail.
    if (!open) return
    Box(
        Modifier.fillMaxHeight().width((if (open) RAIL_OPEN_W else RAIL_COLLAPSED_W).dp).zIndex(1f)
            .then(if (open) Modifier.shadow(24.dp) else Modifier)
            .background(Palette.sunken),
    ) {
        LazyColumn(
            Modifier.fillMaxSize().then(if (open) Modifier.trapFocus() else Modifier), state,
            contentPadding = PaddingValues(vertical = 20.dp, horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            var group: String? = null
            val sizes = sectionsOf(lists).toMap()
            for (item in visibleLists(lists, collapsed, current)) {
                if (item.group != null && item.group != group) {
                    group = item.group
                    val name = item.group
                    item("group:$name") {
                        if (open) SectionHeading(name, sizes[name] ?: 0, name in collapsed, onToggle)
                        else Box(Modifier.padding(horizontal = 10.dp, vertical = 8.dp).fillMaxWidth().height(1.dp).background(Palette.border))
                    }
                }
                item(item.id) {
                    if (open) OpenItem(item, item.id == current, onClose, onLongPress, requesters[item.id]) { pending = item.id }
                    else Box(Modifier.fillMaxWidth().height(RAIL_ITEM_H.dp), contentAlignment = Alignment.Center) {
                        Mark(item.mark, if (item.id == current) Palette.accent else Palette.faint)
                    }
                }
                if (item.id == "recent") item("separator") {
                    Box(Modifier.padding(horizontal = 10.dp, vertical = 8.dp).fillMaxWidth().height(1.dp).background(Palette.border))
                }
            }
        }
        Box(Modifier.align(Alignment.CenterEnd).width(1.dp).fillMaxHeight().background(Palette.border))
    }
}

/** A section's heading in the open rail. OK folds the section away (or opens it again), so the next one is a press away. */
@Composable
private fun SectionHeading(name: String, count: Int, folded: Boolean, onToggle: (String) -> Unit) {
    Focusable(
        { onToggle(name) },
        Modifier.fillMaxWidth().height(44.dp).onPreviewKeyEvent { it.type == KeyEventType.KeyDown && it.key == Key.DirectionLeft },
        RoundedCornerShape(10.dp), ring = false, background = Color.Transparent, focusedBackground = Palette.cardActive,
    ) { focused ->
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(44.dp), contentAlignment = Alignment.CenterStart) {
                GlyphIcon(Glyph.ArrowDown, if (focused) Palette.foreground else Palette.faint, 24.dp, Modifier.graphicsLayer { rotationZ = if (folded) -90f else 0f })
            }
            AppText(name, 20, if (name.startsWith(PINNED_SECTION)) Palette.accent else if (focused) Palette.foreground else Palette.faint, FontWeight.SemiBold, Modifier.weight(1f), maxLines = 1, letterSpacing = 0.5f)
            AppText(if (folded) "$count hidden" else count.toString(), 18, Palette.faint, maxLines = 1)
        }
    }
}

@Composable
private fun Mark(mark: RailMark, color: Color) {
    when (mark) {
        is RailMark.Icon -> GlyphIcon(mark.glyph, color, 28.dp)
        is RailMark.Letters -> AppText(mark.text, 20, color, FontWeight.SemiBold, maxLines = 1)
        RailMark.None -> {}
    }
}

@Composable
private fun OpenItem(
    item: GuideList, isCurrent: Boolean, onClose: (String) -> Unit, onLongPress: (GuideList) -> Unit,
    requester: FocusRequester?, onFocused: () -> Unit,
) {
    Focusable(
        { onClose(item.id) },
        Modifier.fillMaxWidth().height(RAIL_ITEM_H.dp).onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) false
            else if (event.key == Key.DirectionRight && event.nativeKeyEvent.repeatCount == 0) { onClose(item.id); true }
            else event.key == Key.DirectionLeft
        },
        RoundedCornerShape(10.dp),
        // "All" is not a category: there is nothing to pin or hide.
        onLongClick = if (item.mark is RailMark.Letters && !item.isAll() && !item.isDerived()) ({ onLongPress(item) }) else null,
        onFocusChange = { if (it) onFocused() }, focusRequester = requester,
        ring = false, background = Color.Transparent, focusedBackground = Palette.accent,
    ) { focused ->
        val ink = if (focused) Palette.accentInk else if (isCurrent) Palette.accent else Palette.muted
        Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(44.dp), contentAlignment = Alignment.CenterStart) { Mark(item.mark, ink) }
            AppText(item.label, 24, if (focused) Palette.accentInk else Palette.foreground, FontWeight.Medium, Modifier.weight(1f), maxLines = 1)
            AppText(item.count.toString(), 19, if (focused) Palette.accentInk else Palette.faint, maxLines = 1)
        }
    }
}
