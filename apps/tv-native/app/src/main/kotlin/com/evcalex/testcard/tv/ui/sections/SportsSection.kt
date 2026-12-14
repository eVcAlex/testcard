@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.evcalex.testcard.tv.ui.sections

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.evcalex.testcard.core.nowMs
import com.evcalex.testcard.core.sports.COMPETITIONS
import com.evcalex.testcard.core.sports.OTHER_COMPETITION
import com.evcalex.testcard.core.sports.SPORTS
import com.evcalex.testcard.core.sports.SportsEvent
import com.evcalex.testcard.core.sports.competitionOf
import com.evcalex.testcard.core.sports.defaultFavourites
import com.evcalex.testcard.core.sports.durationOf
import com.evcalex.testcard.core.sports.Fixture
import com.evcalex.testcard.core.sports.ServiceZones
import com.evcalex.testcard.core.sports.buildSportsEvents
import com.evcalex.testcard.core.sports.eventSlots
import com.evcalex.testcard.core.sports.fetchEspnFixtures
import com.evcalex.testcard.core.sports.fileByFixtures
import com.evcalex.testcard.core.sports.learnServiceZones
import com.evcalex.testcard.tv.ui.components.AppText
import com.evcalex.testcard.tv.ui.components.Focusable
import com.evcalex.testcard.tv.ui.components.Toast
import com.evcalex.testcard.tv.ui.shell.SectionContext
import com.evcalex.testcard.tv.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val ALL_GAMES = "all"
private const val LIVE_NOW = "live"
private const val DAYS_AHEAD = 6

/** A line of the rail: All games, Live now, or a competition, with its live and total counts for the day. */
private class SportsLine(val id: String, val name: String, val country: String, val mark: String, val live: Int, val total: Int, val favourite: Boolean)

private fun isLive(e: SportsEvent, now: Long): Boolean { if (!e.timeKnown) return false; val at = e.startsAt ?: return false; return at - 10 * 60_000L <= now && now < at + durationOf(e.league) }

/**
 * Sports: the games on the viewer's event channels, by day and competition (Sports hub step 2). A day strip and sport chips at the
 * top; a rail of All games, Live now, favourite competitions and every other competition A–Z by country, each with its live and total
 * counts; the chosen line's games on the right. OK on a game plays its first channel, Up and Down in the player move between the
 * channels showing it; hold OK on a competition adds it to (or takes it out of) the favourites.
 */
@Composable
fun SportsSection(ctx: SectionContext) {
    val app = ctx.app
    val zone = remember { ZoneId.systemDefault() }
    var events by remember { mutableStateOf<List<SportsEvent>?>(null) }
    var fixtures by remember { mutableStateOf<List<Fixture>?>(null) }
    var fixturesAt by remember { mutableStateOf(0L) }
    var now by remember { mutableStateOf(nowMs()) }
    val reload = app.sources.sumOf { it.channels }
    LaunchedEffect(ctx.active, ctx.sourceId, reload) {
        if (!ctx.active) return@LaunchedEffect
        while (true) {
            now = nowMs()
            // The channel names first, so the page fills at once; ESPN's fixtures then set each service's time zone and file games
            // the names leave without a competition. Fetched again every half hour.
            val slots = withContext(Dispatchers.IO) { app.db.read { it.eventSlots(ctx.sourceId) } }
            if (fixtures == null) events = buildSportsEvents(slots, ServiceZones(), now)
            if (fixtures == null || now - fixturesAt > 30 * 60_000L) {
                val days = (0..2).map { LocalDate.ofInstant(Instant.ofEpochMilli(now), zone).plusDays(it.toLong()) }
                fixtures = withContext(Dispatchers.IO) { runCatching { fetchEspnFixtures(app.http, days) }.getOrDefault(emptyList()) }
                fixturesAt = now
            }
            val fx = fixtures.orEmpty()
            events = withContext(Dispatchers.Default) { fileByFixtures(buildSportsEvents(slots, learnServiceZones(slots.map { it.name }, fx), now), fx) }
            delay(60_000)
        }
    }
    var day by rememberSaveable { mutableIntStateOf(0) }
    var sport by rememberSaveable { mutableStateOf<String?>(null) }
    var line by rememberSaveable { mutableStateOf(ALL_GAMES) }
    var favourites by rememberSaveable { mutableStateOf(defaultFavourites(viewerCountry(zone))) }
    var hint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(hint) { if (hint != null) { delay(2500); hint = null } }

    val today = LocalDate.ofInstant(Instant.ofEpochMilli(now), zone)
    val all = events ?: emptyList()
    fun dayOf(e: SportsEvent): Int = e.startsAt?.let { (LocalDate.ofInstant(Instant.ofEpochMilli(it), zone).toEpochDay() - today.toEpochDay()).toInt() } ?: 0
    val ofDay = all.filter { dayOf(it) == day }
    val sportsOfDay = SPORTS.filter { s -> ofDay.any { competitionOf(it).sport == s } }
    val shown = ofDay.filter { sport == null || competitionOf(it).sport == sport }

    val lines = buildList {
        add(SportsLine(ALL_GAMES, "All games", "", "", shown.count { isLive(it, now) }, shown.size, false))
        val live = shown.filter { isLive(it, now) }
        if (day == 0) add(SportsLine(LIVE_NOW, "Live now", "", "", live.size, live.size, false))
        val byCompetition = shown.groupBy { competitionOf(it).key }
        fun lineOf(key: String, favourite: Boolean): SportsLine {
            val c = COMPETITIONS.getValue(key)
            val games = byCompetition[key].orEmpty()
            return SportsLine(key, c.name, c.country, c.mark, games.count { isLive(it, now) }, games.size, favourite)
        }
        for (key in favourites) if (COMPETITIONS.containsKey(key) && (sport == null || COMPETITIONS.getValue(key).sport == sport)) add(lineOf(key, true))
        val rest = byCompetition.keys.filter { it !in favourites && it != OTHER_COMPETITION }
            .map { COMPETITIONS.getValue(it) }
            .sortedWith(compareBy({ it.country.lowercase() }, { it.name.lowercase() }))
        for (c in rest) add(lineOf(c.key, false))
        if (byCompetition.containsKey(OTHER_COMPETITION)) add(lineOf(OTHER_COMPETITION, false))
    }
    val current = lines.firstOrNull { it.id == line } ?: lines.first()
    val games = when (current.id) {
        ALL_GAMES -> shown
        LIVE_NOW -> shown.filter { isLive(it, now) }
        else -> shown.filter { competitionOf(it).key == current.id }
    }.sortedWith(compareBy<SportsEvent> { !isLive(it, now) }.thenBy { !it.timeKnown }.thenBy { it.startsAt ?: Long.MAX_VALUE })

    Box(Modifier.fillMaxSize().padding(top = 104.dp)) {
        Column(Modifier.fillMaxSize()) {
            DayStrip(today, day) { day = it; line = ALL_GAMES }
            LazyRow(
                Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp),
                contentPadding = PaddingValues(horizontal = 44.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item("all") { Chip("All", sport == null) { sport = null } }
                items(sportsOfDay, key = { it }) { s -> Chip(s, sport == s) { sport = s; line = ALL_GAMES } }
            }
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(RAIL_OPEN_W.dp).fillMaxHeight().background(Palette.sunken)) {
                    key(day, sport, favourites) {
                        LazyColumn(
                            Modifier.fillMaxSize().focusRestorer(),
                            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            var heading: String? = null
                            for (l in lines) {
                                val h = when {
                                    l.favourite -> "FAVOURITE COMPETITIONS"
                                    l.id == ALL_GAMES || l.id == LIVE_NOW -> null
                                    else -> "Competitions A–Z"
                                }
                                if (h != null && h != heading) {
                                    heading = h
                                    item("h:$h") {
                                        AppText(h, 17, if (h.startsWith("FAV")) Palette.accent else Palette.faint, FontWeight.SemiBold, Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp), letterSpacing = 0.6f)
                                    }
                                }
                                item(l.id) {
                                    RailLine(l, l.id == current.id, onFocus = { line = l.id }) {
                                        if (l.id == ALL_GAMES || l.id == LIVE_NOW) return@RailLine
                                        favourites = if (l.favourite) favourites - l.id else favourites + l.id
                                        hint = if (l.favourite) "${l.name} taken out of favourites" else "${l.name} added to favourites"
                                    }
                                }
                            }
                        }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight().padding(start = 28.dp, end = 44.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp)) {
                        AppText(current.name, 30, Palette.foreground, FontWeight.SemiBold, maxLines = 1)
                        AppText("  ·  ${dayName(today, day)}", 22, Palette.faint, maxLines = 1)
                    }
                    when {
                        events == null -> AppText("Finding games…", 22, Palette.muted)
                        games.isEmpty() -> AppText("No games here on ${dayName(today, day).lowercase()}.", 22, Palette.muted)
                        else -> key(current.id, day, sport) {
                            LazyColumn(Modifier.fillMaxSize().focusRestorer(), contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(games, key = { it.key }) { e ->
                                    GameRow(e, now, zone, mixed = current.id == ALL_GAMES || current.id == LIVE_NOW) {
                                        val title = e.title
                                        ctx.actions.playChannel(e.channelIds.first(), title, e.channelIds.map { it to title })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        hint?.let { Toast(it, Modifier.align(Alignment.BottomCenter)) }
    }
}

/** The viewer's country, for the favourites a new viewer starts with: a UK time zone counts, since a Fire TV is often set to US English. */
private fun viewerCountry(zone: ZoneId): String? = when (zone.id) {
    "Europe/London", "Europe/Belfast" -> "GB"
    "Europe/Dublin" -> "IE"
    else -> Locale.getDefault().country.ifEmpty { null }
}

private fun dayName(today: LocalDate, offset: Int): String = when (offset) {
    0 -> "Today"
    1 -> "Tomorrow"
    else -> today.plusDays(offset.toLong()).format(DateTimeFormatter.ofPattern("EEEE d MMM", Locale.UK))
}

@Composable
private fun DayStrip(today: LocalDate, day: Int, onPick: (Int) -> Unit) {
    val requesters = remember { List(DAYS_AHEAD + 1) { FocusRequester() } }
    // Down from the nav bar lands on the day showing, not on whichever day sits under the Sports tab.
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 44.dp).focusProperties { enter = { requesters[day] } }.focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (offset in 0..DAYS_AHEAD) {
            val date = today.plusDays(offset.toLong())
            val picked = offset == day
            Focusable(
                { onPick(offset) }, Modifier.weight(1f).height(58.dp), RoundedCornerShape(10.dp),
                onFocusChange = { if (it) onPick(offset) }, focusRequester = requesters[offset], ring = false,
                background = Color.Transparent, focusedBackground = Palette.accent,
            ) { focused ->
                val ink = if (focused) Palette.accentInk else if (picked) Palette.live else Palette.muted
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    AppText(if (offset == 0) "TODAY" else date.format(DateTimeFormatter.ofPattern("EEE", Locale.UK)).uppercase(Locale.UK), 17, ink, FontWeight.SemiBold, maxLines = 1)
                    AppText(date.format(DateTimeFormatter.ofPattern("d.MM", Locale.UK)), 17, ink, maxLines = 1)
                }
                if (picked && !focused) Box(Modifier.align(Alignment.BottomCenter).width(48.dp).height(3.dp).background(Palette.live, RoundedCornerShape(2.dp)))
            }
        }
    }
}

@Composable
private fun Chip(label: String, picked: Boolean, onPick: () -> Unit) {
    Focusable(
        onPick, Modifier.height(40.dp), CircleShape, ring = false,
        background = if (picked) Palette.foreground else Palette.card, focusedBackground = Palette.accent,
    ) { focused ->
        AppText(label, 18, if (focused) Palette.accentInk else if (picked) Palette.background else Palette.muted, FontWeight.Medium, Modifier.align(Alignment.Center).padding(horizontal = 18.dp), maxLines = 1)
    }
}

@Composable
private fun RailLine(l: SportsLine, isCurrent: Boolean, onFocus: () -> Unit, onLongPress: () -> Unit) {
    Focusable(
        onFocus, Modifier.fillMaxWidth().height(64.dp), RoundedCornerShape(10.dp),
        onLongClick = onLongPress, onFocusChange = { if (it) onFocus() }, ring = false,
        background = if (isCurrent) Palette.card else Color.Transparent, focusedBackground = Palette.accent,
    ) { focused ->
        val ink = if (focused) Palette.accentInk else Palette.foreground
        val faint = if (focused) Palette.accentInk else Palette.faint
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(52.dp), contentAlignment = Alignment.CenterStart) {
                val mark = when (l.id) { ALL_GAMES -> "ALL"; LIVE_NOW -> "LIVE"; else -> l.mark.ifEmpty { "•" } }
                AppText(mark, 15, if (l.id == LIVE_NOW && !focused) Palette.live else faint, FontWeight.Bold, maxLines = 1)
            }
            Column(Modifier.weight(1f)) {
                AppText(l.name, 22, ink, if (isCurrent) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                val under = l.country.takeIf { it.isNotEmpty() && !it.equals(l.mark, ignoreCase = true) && it != "World" }
                if (under != null) AppText(under.uppercase(Locale.UK), 14, faint, maxLines = 1, letterSpacing = 0.6f)
            }
            if (l.live > 0 && l.id != LIVE_NOW) {
                Box(Modifier.background(Palette.live, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                    AppText(l.live.toString(), 16, Color.White, FontWeight.SemiBold)
                }
            }
            AppText(l.total.toString(), 18, faint, modifier = Modifier.width(46.dp), maxLines = 1, align = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
}

@Composable
private fun GameRow(e: SportsEvent, now: Long, zone: ZoneId, mixed: Boolean, onPlay: () -> Unit) {
    val live = isLive(e, now)
    val clock = if (!e.timeKnown) null else e.startsAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm")) }
    Focusable(onPlay, Modifier.fillMaxWidth().height(72.dp), RoundedCornerShape(12.dp), background = Palette.raised, focusedBackground = Palette.cardActive) { focused ->
        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(78.dp)) {
                if (live) AppText("LIVE", 18, Palette.live, FontWeight.Bold) else AppText(clock ?: "TBC", 20, Palette.muted, FontWeight.Medium)
            }
            Column(Modifier.weight(1f)) {
                val sides = e.sides
                AppText(if (sides != null) "${sides.first}  v  ${sides.second}" else e.title, 23, Palette.foreground, if (focused) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                val sub = listOfNotNull(
                    if (mixed) competitionOf(e).name else null,
                    if (live && clock != null) "Started $clock" else null,
                ).joinToString("  ·  ")
                if (sub.isNotEmpty()) AppText(sub, 16, Palette.faint, maxLines = 1)
            }
            val n = e.channelIds.size
            AppText(if (n == 1) "1 channel" else "$n channels", 17, Palette.faint, maxLines = 1)
        }
    }
}
