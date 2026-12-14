@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.evcalex.testcard.tv.ui.sections

import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.evcalex.testcard.core.db.ChannelRow
import com.evcalex.testcard.core.db.channelsByIds
import com.evcalex.testcard.core.nowMs
import com.evcalex.testcard.core.sports.COMPETITIONS
import com.evcalex.testcard.core.sports.Fixture
import com.evcalex.testcard.core.sports.Lineup
import com.evcalex.testcard.core.sports.MatchDetails
import com.evcalex.testcard.core.sports.OTHER_COMPETITION
import com.evcalex.testcard.core.sports.ServiceZones
import com.evcalex.testcard.core.sports.SportsEvent
import com.evcalex.testcard.core.sports.buildSportsEvents
import com.evcalex.testcard.core.sports.competitionOf
import com.evcalex.testcard.core.sports.defaultFavourites
import com.evcalex.testcard.core.sports.durationOf
import com.evcalex.testcard.core.sports.eventSlots
import com.evcalex.testcard.core.sports.fetchEspnFixtures
import com.evcalex.testcard.core.sports.fetchMatchDetails
import com.evcalex.testcard.core.sports.fileByFixtures
import com.evcalex.testcard.core.sports.learnServiceZones
import com.evcalex.testcard.core.sports.SportsPrefs
import com.evcalex.testcard.core.sports.sameSide
import com.evcalex.testcard.core.sports.Meeting
import com.evcalex.testcard.core.sports.TableRow
import com.evcalex.testcard.core.sports.TeamForm
import com.evcalex.testcard.core.sports.isInPlay
import com.evcalex.testcard.core.sports.watchRank
import com.evcalex.testcard.tv.ui.components.Glyph
import com.evcalex.testcard.tv.ui.components.GlyphIcon
import com.evcalex.testcard.tv.ui.components.OptionsSheet
import com.evcalex.testcard.tv.ui.components.SheetOption
import com.evcalex.testcard.tv.ui.components.AppText
import com.evcalex.testcard.tv.ui.components.Focusable
import com.evcalex.testcard.tv.ui.components.GlidingRow
import com.evcalex.testcard.tv.ui.components.RowHeading
import com.evcalex.testcard.tv.ui.components.Toast
import com.evcalex.testcard.tv.ui.components.trapFocus
import com.evcalex.testcard.tv.ui.shell.SectionContext
import com.evcalex.testcard.tv.ui.theme.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun isLive(e: SportsEvent, now: Long): Boolean {
    if (e.replay) return false
    val state = e.fixture?.state
    if (state == "in") return true
    if (state == "post" || !e.timeKnown) return false
    val at = e.startsAt ?: return false
    return at - 10 * 60_000L <= now && now < at + durationOf(e.league)
}

/** "Today 17:30", "Tue 16 Dec 20:00", "Sat 20 Dec · TBC". */
private fun whenText(e: SportsEvent, now: Long, zone: ZoneId): String {
    val at = e.startsAt ?: return "Time TBC"
    val time = Instant.ofEpochMilli(at).atZone(zone)
    val days = time.toLocalDate().toEpochDay() - LocalDate.ofInstant(Instant.ofEpochMilli(now), zone).toEpochDay()
    val day = when (days) { 0L -> "Today"; 1L -> "Tomorrow"; else -> time.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK)) }
    val at2 = if (e.timeKnown) "$day  ${time.format(DateTimeFormatter.ofPattern("HH:mm"))}" else "$day  ·  TBC"
    return if (e.replay) "Replay  ·  $at2" else at2
}

/** One shelf of the page: a heading and its games. */
private class Shelf(val key: String, val title: String, val games: List<SportsEvent>)

/**
 * Sports (Sports hub, step 2): the games on the viewer's event channels as shelves of match cards, like Home: the game to watch now at
 * the top, then Live now, each of the viewer's competitions, Later today and every other competition. OK on a card opens the match
 * page: the channels showing it, the lineups once announced and, with scores on, the score and key moments. Hold OK on a card adds
 * its competition to the viewer's, or takes it out. ESPN's fixtures add crests, venues, kick-off times and lineups.
 */
@Composable
fun SportsSection(ctx: SectionContext) {
    val app = ctx.app
    val zone = remember { ZoneId.systemDefault() }
    var events by remember { mutableStateOf<List<SportsEvent>?>(null) }
    var now by remember { mutableStateOf(nowMs()) }
    val reload = app.sources.sumOf { it.channels }
    LaunchedEffect(ctx.active, ctx.sourceId, reload) {
        if (!ctx.active) return@LaunchedEffect
        while (true) {
            now = nowMs()
            // The channel names first, so the page fills at once; then with ESPN's fixtures (crests, competitions, replays).
            if (events == null && !app.sports.hasFixtures) events = app.sports.fromNames(ctx.sourceId, now)
            events = app.sports.events(ctx.sourceId, now, zone)
            // Live games every half minute (their scores, clocks, kick-offs and final whistles); otherwise every minute.
            delay(if (app.sports.inPlay) 30_000 else 60_000)
        }
    }
    val prefs = app.sportsPrefs
    val favourites = prefs.competitions ?: remember(zone) { defaultFavourites(viewerCountry(zone)) }
    val showScores = prefs.showScores
    var open by remember { mutableStateOf<SportsEvent?>(null) }
    var sheet by remember { mutableStateOf<SportsEvent?>(null) }
    var hint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(hint) { if (hint != null) { delay(2500); hint = null } }

    val all = events.orEmpty()
    val cardFocus = remember { mutableMapOf<String, FocusRequester>() }
    var returnTo by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(open, sheet) {
        val key = returnTo
        if (open == null && sheet == null && key != null) { withFrameNanos { }; withFrameNanos { }; runCatching { cardFocus[key]?.requestFocus() }; returnTo = null }
    }
    fun openMatch(e: SportsEvent, from: String) { returnTo = from; open = e }
    fun toggleCompetition(e: SportsEvent) {
        val key = competitionOf(e).key
        if (key == OTHER_COMPETITION) return
        val name = COMPETITIONS.getValue(key).name
        val on = key !in favourites
        app.updateSportsPrefs { it.copy(competitions = if (on) favourites + key else favourites - key) }
        hint = if (on) "$name added to your competitions" else "$name taken out of your competitions"
    }
    fun toggleTeam(side: String, logo: String?) {
        val on = !prefs.follows(side)
        app.updateSportsPrefs { it.toggleTeam(side, logo) }
        hint = if (on) "Following $side: their games go under Your teams" else "No longer following $side"
    }
    val scope = rememberCoroutineScope()
    val country = remember(zone) { viewerCountry(zone) }
    fun play(e: SportsEvent, channelId: String? = null) {
        if (channelId != null) { ctx.actions.playChannel(channelId, e.title, e.channelIds.map { it to e.title }); return }
        // The best of the game's channels: the sharpest picture, the viewer's own country's.
        scope.launch {
            val names = withContext(Dispatchers.IO) { app.db.read { it.channelsByIds(e.channelIds) } }.associate { it.id to it.rawName }
            val order = e.channelIds.sortedByDescending { watchRank(names[it] ?: "", country) }
            ctx.actions.playChannel(order.first(), e.title, order.map { it to e.title })
        }
    }

    Box(Modifier.fillMaxSize()) {
        val covered = open != null || sheet != null
        Box(Modifier.fillMaxSize().then(if (covered) Modifier.focusProperties { canFocus = false; enter = { FocusRequester.Cancel } }.focusGroup() else Modifier)) {
            when {
                events == null -> AppText("Finding games…", 26, Palette.muted, modifier = Modifier.align(Alignment.Center))
                all.isEmpty() -> AppText("No games on your channels this week.", 26, Palette.muted, modifier = Modifier.align(Alignment.Center))
                else -> SportsHome(
                    all, prefs, favourites, now, zone, cardFocus,
                    onOpen = { e, from -> openMatch(e, from) }, onPlay = { play(it) }, onMenu = { e, from -> returnTo = from; sheet = e },
                )
            }
        }
        sheet?.let { e ->
            val sides = e.sides
            val competition = competitionOf(e)
            val options = buildList {
                add(SheetOption("details", "Match details"))
                if (sides != null) for ((i, side) in listOf(sides.first, sides.second).withIndex()) add(SheetOption("follow:$i", if (prefs.follows(side)) "Unfollow $side" else "Follow $side"))
                if (competition.key != OTHER_COMPETITION) add(SheetOption("competition", if (competition.key in favourites) "Take ${competition.name} out of your competitions" else "Add ${competition.name} to your competitions"))
                add(SheetOption("scores", if (showScores) "Hide scores" else "Show scores"))
            }
            OptionsSheet(e.title, options, onChoose = { id ->
                when {
                    id == "details" -> open = e
                    id.startsWith("follow:") && sides != null -> {
                        val i = id.removePrefix("follow:").toInt()
                        toggleTeam(if (i == 0) sides.first else sides.second, if (i == 0) e.fixture?.homeLogo else e.fixture?.awayLogo)
                    }
                    id == "competition" -> toggleCompetition(e)
                    id == "scores" -> { app.updateSportsPrefs { it.copy(showScores = !it.showScores) }; hint = if (showScores) "Scores hidden" else "Scores shown" }
                }
            }, onClose = { sheet = null })
        }
        // The open game as the feed has it now: its score and clock move on while the page is up.
        open?.let { o -> all.firstOrNull { it.key == o.key } ?: o }?.let { e ->
            BackHandler { open = null }
            MatchPage(
                app, e, now, zone, showScores, country, onScores = { app.updateSportsPrefs { it.copy(showScores = !it.showScores) } }, onPlay = { channel -> play(e, channel) },
                follows = { prefs.follows(it) }, onFollow = { side, logo -> toggleTeam(side, logo) },
            )
        }
        hint?.let { Toast(it, Modifier.align(Alignment.BottomCenter)) }
    }
}

/**
 * The tab's page with its games: the hero, then the shelves of match cards. Apart from the
 * loading so it can be shown with any games (the Sports showcase test draws it with ESPN's own).
 */
@Composable
internal fun SportsHome(
    all: List<SportsEvent>, prefs: SportsPrefs, favourites: List<String>, now: Long, zone: ZoneId, cardFocus: MutableMap<String, FocusRequester>,
    onOpen: (SportsEvent, String) -> Unit, onPlay: (SportsEvent) -> Unit, onMenu: (SportsEvent, String) -> Unit,
) {
    val showScores = prefs.showScores
    val hero = remember(all, favourites, now, prefs.teams) {
        // The viewer's own team first, live or next; then their competitions; then any live game the feed knows.
        all.firstOrNull { isLive(it, now) && prefs.followsAny(it) }
            ?: all.firstOrNull { !it.replay && prefs.followsAny(it) && (it.startsAt ?: 0) > now }
            ?: all.firstOrNull { isLive(it, now) && it.league in favourites && it.fixture != null }
            ?: all.firstOrNull { !it.replay && it.league in favourites && it.fixture != null && (it.startsAt ?: 0) > now }
            ?: all.firstOrNull { isLive(it, now) && it.fixture != null }
            ?: all.firstOrNull { isLive(it, now) }
    }
    val shelves = remember(all, favourites, now, prefs.teams, hero) { shelvesOf(all, favourites, prefs, now, zone, hero) }
    // Below the tabs, not behind them: a list reaching up under the tabs is not found by Down from a tab.
    LazyColumn(Modifier.fillMaxSize().padding(top = 100.dp), rememberLazyListState(), contentPadding = PaddingValues(top = 28.dp, bottom = 60.dp)) {
        if (hero != null) item("hero") {
            val requester = cardFocus.getOrPut("hero") { FocusRequester() }
            Hero(hero, now, zone, showScores, requester, onWatch = { onPlay(hero) }, onDetails = { onOpen(hero, "hero") })
        }
        items(shelves, key = { it.key }) { shelf ->
            Column(Modifier.padding(top = 26.dp)) {
                RowHeading(shelf.title, false, Modifier.padding(start = 24.dp))
                val state = rememberLazyListState()
                // Down or Up into a shelf lands where the viewer last was in it, or on its first card on screen.
                val entry = remember { FocusRequester() }
                GlidingRow(state, modifier = Modifier.focusRestorer(entry)) {
                    itemsIndexed(shelf.games, key = { _, it -> it.key }) { index, e ->
                        val id = "${shelf.key}:${e.key}"
                        val requester = cardFocus.getOrPut(id) { FocusRequester() }
                        val first = if (index == state.firstVisibleItemIndex) Modifier.focusRequester(entry) else Modifier
                        MatchCard(e, now, zone, showScores, mixed = shelf.key == "live" || shelf.key == "later" || shelf.key == "teams", requester, first, prefs, onOpen = { onOpen(e, id) }, onLongPress = { onMenu(e, id) })
                    }
                }
            }
        }
    }
}

/** A thing to do with the game, drawn like the channel rows above it: its icon lit and a tick at the end when it is on. */
@Composable
private fun ActionRow(glyph: Glyph, label: String, on: Boolean, onClick: () -> Unit) {
    Focusable(onClick, Modifier.fillMaxWidth().height(58.dp), RoundedCornerShape(12.dp), ring = false, background = Palette.card, focusedBackground = Palette.accent) { focused ->
        Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(glyph, if (focused) Palette.accentInk else if (on) Palette.accent else Palette.muted, 22.dp)
            Spacer(Modifier.width(12.dp))
            AppText(label, 21, if (focused) Palette.accentInk else Palette.foreground, FontWeight.Medium, Modifier.weight(1f), maxLines = 1)
            if (on) GlyphIcon(Glyph.Check, if (focused) Palette.accentInk else Palette.accent, 22.dp)
        }
    }
}

/** The shelves, in order: Your teams, Live now, each of the viewer's competitions, Later today, then every other competition by country and name. */
private fun shelvesOf(all: List<SportsEvent>, favourites: List<String>, prefs: SportsPrefs, now: Long, zone: ZoneId, hero: SportsEvent? = null): List<Shelf> {
    val out = ArrayList<Shelf>()
    // The viewer's teams first: live, then soonest; replays after.
    val teams = all.filter { prefs.followsAny(it) && it.key != hero?.key }
    if (teams.isNotEmpty()) out += Shelf("teams", "Your teams", ordered(teams, now))
    // Games the feed knows first, then other games, then shows with no sides (a podcast, a studio show) at the end.
    val live = all.filter { isLive(it, now) }.sortedBy { if (it.fixture != null) 0 else if (it.sides != null) 1 else 2 }
    if (live.isNotEmpty()) out += Shelf("live", "Live now", live)
    val byCompetition = all.groupBy { competitionOf(it).key }
    for (key in favourites) byCompetition[key]?.let { games -> out += Shelf("fav:$key", COMPETITIONS.getValue(key).name, ordered(games, now)) }
    val endOfDay = LocalDate.ofInstant(Instant.ofEpochMilli(now), zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val later = all.filter { !isLive(it, now) && !it.replay && it.timeKnown && (it.startsAt ?: Long.MAX_VALUE) in now until endOfDay }
    if (later.isNotEmpty()) out += Shelf("later", "Later today", later.sortedByDescending { it.fixture != null }.take(40).sortedBy { it.startsAt })
    val rest = byCompetition.keys.filter { it !in favourites && it != OTHER_COMPETITION }.map { COMPETITIONS.getValue(it) }
        .sortedWith(compareBy({ it.country.lowercase() }, { it.name.lowercase() }))
    for (c in rest) out += Shelf("c:${c.key}", if (c.country.isNotEmpty() && c.country != "World") "${c.name}  ·  ${c.country}" else c.name, ordered(byCompetition.getValue(c.key), now))
    byCompetition[OTHER_COMPETITION]?.let { out += Shelf("other", "Other events", ordered(it, now)) }
    return out
}

private fun ordered(games: List<SportsEvent>, now: Long) =
    games.sortedWith(compareBy<SportsEvent> { !isLive(it, now) }.thenBy { it.replay }.thenBy { !it.timeKnown }.thenBy { it.startsAt ?: Long.MAX_VALUE })

/** The viewer's country, for the competitions a new viewer starts with: a UK time zone counts, since a Fire TV is often set to US English. */
private fun viewerCountry(zone: ZoneId): String? = when (zone.id) {
    "Europe/London", "Europe/Belfast" -> "GB"
    "Europe/Dublin" -> "IE"
    else -> Locale.getDefault().country.ifEmpty { null }
}

/** A team's crest, or its initials in a disc until the crest loads, or when the feed has none. */
@Composable
private fun Crest(name: String, url: String?, size: Int, disc: Boolean = false) {
    var loaded by remember(url) { mutableStateOf(false) }
    // On a light disc a dark crest (Spurs' navy) shows as well as a bright one; the crest sits inside it with room round.
    Box(Modifier.size(size.dp).then(if (disc && url != null) Modifier.background(Color(0xFFF4F1EA), CircleShape).padding((size * 0.16f).dp) else Modifier), contentAlignment = Alignment.Center) {
        if (!loaded) {
            val initials = name.split(' ').filter { it.isNotEmpty() && it[0].isLetter() }.take(2).joinToString("") { it.take(1).uppercase() }
            Box(Modifier.fillMaxSize().background(Palette.cardActive, CircleShape), contentAlignment = Alignment.Center) {
                AppText(initials.ifEmpty { "•" }, (size * 0.36f).toInt(), Palette.muted, FontWeight.Bold, maxLines = 1)
            }
        }
        if (url != null) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, onSuccess = { loaded = true })
    }
}

/** A club colour from the feed ("e20520"), or null when it has none or it would not show on the dark page. */
private fun clubColor(hex: String?): Color? {
    val v = hex?.removePrefix("#")?.toLongOrNull(16) ?: return null
    val c = Color(0xFF000000 or v)
    return c
}

private fun Color.luma() = 0.299f * red + 0.587f * green + 0.114f * blue

/** The two sides' colours, told apart: the away side's own, or white, when the two clash. */
private fun sideColors(f: Fixture?): Pair<Color, Color> {
    val home = clubColor(f?.homeColor) ?: Color(0xFF3B6FD8)
    var away = clubColor(f?.awayColor) ?: Color(0xFFD8D3C8)
    val close = Math.abs(home.red - away.red) + Math.abs(home.green - away.green) + Math.abs(home.blue - away.blue) < 0.35f
    if (close) away = if (home.luma() > 0.6f) Color(0xFF20242A) else Color(0xFFF2EEE7)
    return home to away
}

@Composable
private fun StatusLabel(e: SportsEvent, now: Long, zone: ZoneId, size: Int) {
    val f = e.fixture
    when {
        isLive(e, now) -> Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.background(Palette.live, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                AppText("LIVE", size - 4, Color.White, FontWeight.Bold, maxLines = 1)
            }
            f?.clock?.takeIf { it.isNotBlank() && it != "0'" && it != "0:00" }?.let { AppText("  $it", size, Palette.live, FontWeight.SemiBold, maxLines = 1) }
        }
        f?.state == "post" && !e.replay -> AppText("Full time", size, Palette.muted, FontWeight.SemiBold, maxLines = 1)
        else -> AppText(whenText(e, now, zone), size, Palette.accent, FontWeight.SemiBold, maxLines = 1)
    }
}

private fun score(e: SportsEvent, show: Boolean): Pair<String, String>? {
    val f = e.fixture ?: return null
    val h = f.homeScore
    val a = f.awayScore
    if (!show || f.state == "pre" || h == null || a == null) return null
    return h to a
}

@Composable
private fun Hero(e: SportsEvent, now: Long, zone: ZoneId, showScores: Boolean, requester: FocusRequester, onWatch: () -> Unit, onDetails: () -> Unit) {
    val (home, away) = e.sides ?: (e.title to "")
    val f = e.fixture
    val (homeColor, awayColor) = sideColors(f)
    val s = score(e, showScores)
    val live = isLive(e, now)
    Box(
        Modifier.padding(horizontal = 44.dp).fillMaxWidth().height(320.dp).clip(RoundedCornerShape(26.dp))
            .background(Brush.horizontalGradient(0f to homeColor.copy(alpha = 0.75f), 0.42f to Color(0xFF12161B), 0.58f to Color(0xFF12161B), 1f to awayColor.copy(alpha = 0.6f))),
    ) {
        // The two crests large and faint, bleeding off the edges, behind everything.
        if (f?.homeLogo != null) AsyncImage(f.homeLogo, null, Modifier.size(420.dp).align(Alignment.CenterStart).offset(x = (-110).dp).graphicsLayer { alpha = 0.13f }, contentScale = ContentScale.Fit)
        if (f?.awayLogo != null) AsyncImage(f.awayLogo, null, Modifier.size(420.dp).align(Alignment.CenterEnd).offset(x = 110.dp).graphicsLayer { alpha = 0.13f }, contentScale = ContentScale.Fit)
        // A shade from the bottom, so the text sits on something.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x8C0B0E12)))))
        Row(Modifier.fillMaxSize().padding(horizontal = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Crest(home, f?.homeLogo, 150, disc = true)
                AppText(home, 36, Palette.foreground, FontWeight.Bold, Modifier.padding(top = 14.dp), maxLines = 1)
            }
            Column(Modifier.width(580.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                AppText(listOfNotNull(competitionOf(e).name.takeIf { e.league != null }, f?.venue).joinToString("  ·  ").uppercase(Locale.UK), 16, Color(0xB3F2EEE7), FontWeight.SemiBold, maxLines = 1, letterSpacing = 1.4f)
                Spacer(Modifier.height(10.dp))
                when {
                    s != null -> AppText("${s.first}  –  ${s.second}", 76, Palette.foreground, FontWeight.Bold, maxLines = 1)
                    live -> AppText("LIVE", 64, Palette.foreground, FontWeight.Bold, maxLines = 1, letterSpacing = 2f)
                    e.startsAt != null && e.timeKnown -> AppText(DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(e.startsAt!!).atZone(zone)), 76, Palette.foreground, FontWeight.Bold, maxLines = 1)
                    else -> AppText("v", 56, Color(0x99F2EEE7), FontWeight.Medium, maxLines = 1)
                }
                HeroStatus(e, now, zone)
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Focusable(onWatch, Modifier.height(58.dp).focusRequester(requester), CircleShape, ring = false, background = Palette.foreground, focusedBackground = Palette.accent, lift = 1.05f) { focused ->
                        Row(Modifier.align(Alignment.Center).padding(horizontal = 30.dp), verticalAlignment = Alignment.CenterVertically) {
                            GlyphIcon(Glyph.Play, if (focused) Palette.accentInk else Palette.background, 26.dp)
                            AppText(if (live) "Watch live" else "Watch", 22, if (focused) Palette.accentInk else Palette.background, FontWeight.SemiBold, Modifier.padding(start = 8.dp), maxLines = 1)
                        }
                    }
                    Focusable(onDetails, Modifier.height(58.dp), CircleShape, ring = false, background = Color(0x2EFFFFFF), focusedBackground = Palette.accent, lift = 1.05f) { focused ->
                        AppText(if (f != null) "Lineups & details" else "Details", 22, if (focused) Palette.accentInk else Palette.foreground, FontWeight.SemiBold, Modifier.align(Alignment.Center).padding(horizontal = 30.dp), maxLines = 1)
                    }
                }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                if (away.isNotEmpty()) {
                    Crest(away, f?.awayLogo, 150, disc = true)
                    AppText(away, 36, Palette.foreground, FontWeight.Bold, Modifier.padding(top = 14.dp), maxLines = 1)
                }
            }
        }
    }
}

/** Under the hero's big time or score: the live clock, "Full time", or how long until kick-off. */
@Composable
private fun HeroStatus(e: SportsEvent, now: Long, zone: ZoneId) {
    val f = e.fixture
    val at = e.startsAt
    when {
        isLive(e, now) -> Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).background(Palette.live, CircleShape))
            AppText(f?.clock?.takeIf { it.isNotBlank() && it != "0'" && it != "0:00" }?.let { "  $it" } ?: "  On now", 24, Palette.live, FontWeight.SemiBold, maxLines = 1)
        }
        f?.state == "post" && !e.replay -> AppText("Full time", 24, Palette.muted, FontWeight.SemiBold, maxLines = 1)
        at != null && e.timeKnown && at > now && at - now < 12 * 3_600_000L -> {
            val mins = ((at - now) / 60_000L).toInt()
            AppText(if (mins < 60) "Kick-off in $mins min" else "Kick-off in ${mins / 60} h ${mins % 60} min", 24, Palette.accent, FontWeight.SemiBold, maxLines = 1)
        }
        else -> AppText(whenText(e, now, zone), 24, Palette.accent, FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun MatchCard(e: SportsEvent, now: Long, zone: ZoneId, showScores: Boolean, mixed: Boolean, requester: FocusRequester, extra: Modifier, prefs: SportsPrefs, onOpen: () -> Unit, onLongPress: () -> Unit) {
    val f = e.fixture
    val sides = e.sides
    val score = score(e, showScores)
    val (homeColor, awayColor) = sideColors(f)
    val live = isLive(e, now)
    Focusable(
        onOpen, extra.width(380.dp).height(176.dp).focusRequester(requester), RoundedCornerShape(18.dp),
        onLongClick = onLongPress, background = Palette.card, focusedBackground = Palette.cardActive, lift = 1.06f,
    ) {
        // The two clubs' colours washed across the card, when the feed knows the game.
        if (f != null) Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(homeColor.copy(alpha = 0.30f), Color.Transparent, awayColor.copy(alpha = 0.22f)))))
        Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusLabel(e, now, zone, 17)
                Spacer(Modifier.weight(1f))
                if (mixed && e.league != null) AppText(competitionOf(e).name.uppercase(Locale.UK), 13, Color(0x99F2EEE7), FontWeight.SemiBold, maxLines = 1, letterSpacing = 1f)
            }
            Spacer(Modifier.height(14.dp))
            if (sides != null) {
                for ((i, side) in listOf(sides.first, sides.second).withIndex()) {
                    val mine = score?.let { if (i == 0) it.first else it.second }
                    val theirs = score?.let { if (i == 0) it.second else it.first }
                    val won = mine != null && theirs != null && (mine.toIntOrNull() ?: 0) > (theirs.toIntOrNull() ?: 0)
                    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Crest(side, if (i == 0) f?.homeLogo else f?.awayLogo, 42, disc = true)
                        Row(Modifier.weight(1f).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            AppText(side, 24, if (score == null || won) Palette.foreground else Palette.muted, FontWeight.SemiBold, Modifier.weight(1f, fill = false), maxLines = 1)
                            if (prefs.follows(side)) GlyphIcon(Glyph.Star, Palette.accent, 18.dp, Modifier.padding(start = 8.dp))
                        }
                        mine?.let { AppText(it, 28, if (won) Palette.foreground else Palette.muted, FontWeight.Bold, maxLines = 1) }
                    }
                }
            } else {
                AppText(e.title, 24, Palette.foreground, FontWeight.SemiBold, maxLines = 3, lineHeight = 30)
            }
        }
        // How far into a live football game: a bar along the foot of the card.
        val minute = f?.clock?.takeIf { live && it.endsWith("'") }?.substringBefore("'")?.substringBefore("+")?.trim()?.toIntOrNull()
        if (minute != null) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x1FFFFFFF))) {
            Box(Modifier.fillMaxWidth((minute / 90f).coerceIn(0.02f, 1f)).fillMaxHeight().background(Palette.live))
        }
    }
}

/** A channel showing a game: its id, its service name and its picture quality. */
internal class WatchOption(val id: String, val name: String, val quality: String?)

private val QUALITY = Regex("""\b(4K|UHD|FHD|HD|SD|720p|1080p|HEVC|RAW)\b""", RegexOption.IGNORE_CASE)

/** The channel by its service ("UEFA 19", "Prime CA 007"), without the game the slot's name repeats or its country prefix. */
private fun watchOption(ch: ChannelRow) = WatchOption(
    ch.id,
    ch.rawName.substringBefore('[').substringBefore(':').let { if ('|' in it) it.substringAfter('|') else it }.trim().ifEmpty { ch.normalisedName },
    QUALITY.find(ch.rawName)?.value?.uppercase(Locale.UK),
)

/** The match page: loads the channels and ESPN's summary, then draws [MatchPageContent]. */
@Composable
private fun MatchPage(
    app: com.evcalex.testcard.tv.AppController, e: SportsEvent, now: Long, zone: ZoneId, showScores: Boolean, country: String?, onScores: () -> Unit, onPlay: (String) -> Unit,
    follows: (String) -> Boolean, onFollow: (String, String?) -> Unit,
) {
    var options by remember(e.key) { mutableStateOf<List<WatchOption>>(emptyList()) }
    var details by remember(e.key) { mutableStateOf<MatchDetails?>(null) }
    LaunchedEffect(e.key) {
        val rows = withContext(Dispatchers.IO) { app.db.read { it.channelsByIds(e.channelIds) } }.associateBy { it.id }
        // The best channel first: the sharpest picture, the viewer's own country's.
        options = e.channelIds.mapNotNull { rows[it] }.sortedByDescending { watchRank(it.rawName, country) }.map { watchOption(it) }
    }
    val fixture = e.fixture
    val playing = fixture != null && isInPlay(fixture, now)
    LaunchedEffect(e.key, playing) {
        if (fixture == null) return@LaunchedEffect
        // A game being played is asked for again every half minute: its goals, cards and stats as they happen.
        while (true) {
            withContext(Dispatchers.IO) { runCatching { fetchMatchDetails(app.http, fixture) }.getOrNull() }?.let { details = it }
            if (!playing) break
            delay(30_000)
        }
    }
    MatchPageContent(e, now, zone, showScores, options, details, onScores, onPlay, follows, onFollow)
}

/** Each side's goals, scorer by scorer: "Ødegaard 52' (pen), 75'". */
private fun scorers(details: MatchDetails?, team: String): List<String> {
    val goals = details?.keyEvents.orEmpty().filter { it.scoring && it.team == team && it.players.isNotEmpty() }
    return goals.groupBy { it.players.first() }.map { (name, list) ->
        val minutes = list.joinToString(", ") { g -> g.clock + when { g.kind.contains("Own", true) -> " (og)"; g.kind.contains("Penalty", true) -> " (pen)"; else -> "" } }
        "${name.substringAfterLast(' ')} $minutes"
    }
}

/**
 * The match page: a band across the top with both crests, the score (with scores on) and who scored; then the channels showing the
 * game, the lineups on a pitch and, with scores on, the match stats.
 */
@Composable
internal fun MatchPageContent(
    e: SportsEvent, now: Long, zone: ZoneId, showScores: Boolean, options: List<WatchOption>, details: MatchDetails?,
    onScores: () -> Unit, onPlay: (String) -> Unit,
    follows: (String) -> Boolean = { false }, onFollow: (String, String?) -> Unit = { _, _ -> },
) {
    val first = remember { FocusRequester() }
    // The first channel takes focus once its row is placed: a few frames after the list has the channels.
    LaunchedEffect(options.isNotEmpty()) { if (options.isNotEmpty()) repeat(4) { withFrameNanos { }; runCatching { first.requestFocus() } } }
    val f = e.fixture
    val (home, away) = e.sides ?: (e.title to "")
    val (homeColor, awayColor) = sideColors(f)
    val s = score(e, showScores)
    val lineups = details?.lineups.orEmpty()
    Box(Modifier.fillMaxSize().background(Palette.background).trapFocus()) {
        Column(Modifier.fillMaxSize().padding(top = 124.dp)) {
            // The band: home at the left, away at the right, the score or the time between.
            Box(
                Modifier.padding(horizontal = 44.dp).fillMaxWidth().height(250.dp).clip(RoundedCornerShape(26.dp))
                    .background(Brush.horizontalGradient(0f to homeColor.copy(alpha = 0.75f), 0.42f to Color(0xFF12161B), 0.58f to Color(0xFF12161B), 1f to awayColor.copy(alpha = 0.6f))),
            ) {
                if (f?.homeLogo != null) AsyncImage(f.homeLogo, null, Modifier.size(380.dp).align(Alignment.CenterStart).offset(x = (-110).dp).graphicsLayer { alpha = 0.13f }, contentScale = ContentScale.Fit)
                if (f?.awayLogo != null) AsyncImage(f.awayLogo, null, Modifier.size(380.dp).align(Alignment.CenterEnd).offset(x = 110.dp).graphicsLayer { alpha = 0.13f }, contentScale = ContentScale.Fit)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x8C0B0E12)))))
                Row(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    TeamBlock(home, f?.homeLogo, if (s != null) scorers(details, lineups.firstOrNull { it.home }?.team ?: home) else emptyList(), Modifier.weight(1f))
                    Column(Modifier.width(520.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        AppText(listOfNotNull(competitionOf(e).name.takeIf { e.league != null }, f?.venue ?: details?.venue).joinToString("  ·  ").uppercase(Locale.UK), 17, Color(0xCCF2EEE7), FontWeight.SemiBold, maxLines = 1, letterSpacing = 1f)
                        Spacer(Modifier.height(6.dp))
                        when {
                            s != null -> AppText("${s.first}  –  ${s.second}", 80, Palette.foreground, FontWeight.Bold, maxLines = 1)
                            isLive(e, now) -> AppText("LIVE", 64, Palette.foreground, FontWeight.Bold, maxLines = 1, letterSpacing = 2f)
                            e.startsAt != null && e.timeKnown && f?.state != "post" -> AppText(DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(e.startsAt!!).atZone(zone)), 72, Palette.foreground, FontWeight.Bold, maxLines = 1)
                            else -> AppText("v", 50, Color(0x99F2EEE7), FontWeight.Medium, maxLines = 1)
                        }
                        HeroStatus(e, now, zone)
                    }
                    if (away.isNotEmpty()) TeamBlock(away, f?.awayLogo, if (s != null) scorers(details, lineups.firstOrNull { !it.home }?.team ?: away) else emptyList(), Modifier.weight(1f))
                    else Spacer(Modifier.weight(1f))
                }
            }
            Row(Modifier.fillMaxSize().padding(start = 44.dp, end = 44.dp, top = 22.dp, bottom = 24.dp)) {
                // Watch on.
                Column(Modifier.width(400.dp).fillMaxHeight()) {
                    AppText("WATCH ON", 16, Palette.accent, FontWeight.SemiBold, letterSpacing = 1.2f)
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(Modifier.weight(1f).focusRestorer(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(options, key = { it.id }) { o ->
                            Focusable(
                                { onPlay(o.id) }, Modifier.fillMaxWidth().height(58.dp).then(if (o.id == options.first().id) Modifier.focusRequester(first) else Modifier),
                                RoundedCornerShape(12.dp), ring = false, background = Palette.card, focusedBackground = Palette.accent,
                            ) { focused ->
                                Row(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                                    AppText("▶", 18, if (focused) Palette.accentInk else Palette.accent, modifier = Modifier.width(30.dp))
                                    AppText(o.name, 21, if (focused) Palette.accentInk else Palette.foreground, FontWeight.Medium, Modifier.weight(1f), maxLines = 1)
                                    o.quality?.let { q ->
                                        Box(Modifier.border(1.dp, if (focused) Palette.accentInk else Palette.faint, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 1.dp)) {
                                            AppText(q, 14, if (focused) Palette.accentInk else Palette.muted, FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                        // What else to do with the game, as rows like the channels': following either side, scores.
                        item("more") {
                            AppText("THIS GAME", 16, Palette.accent, FontWeight.SemiBold, Modifier.padding(top = 22.dp, bottom = 2.dp), letterSpacing = 1.2f)
                        }
                        if (e.sides != null) {
                            item("follow-home") { ActionRow(Glyph.Star, if (follows(home)) "Following $home" else "Follow $home", follows(home)) { onFollow(home, f?.homeLogo) } }
                            if (away.isNotEmpty()) item("follow-away") { ActionRow(Glyph.Star, if (follows(away)) "Following $away" else "Follow $away", follows(away)) { onFollow(away, f?.awayLogo) } }
                        }
                        item("scores") { ActionRow(if (showScores) Glyph.Eye else Glyph.EyeOff, if (showScores) "Scores shown" else "Scores hidden", showScores, onScores) }
                    }
                }
                Spacer(Modifier.width(32.dp))
                // Lineups.
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    AppText("LINEUPS", 16, Palette.accent, FontWeight.SemiBold, letterSpacing = 1.2f)
                    Spacer(Modifier.height(10.dp))
                    when {
                        f == null -> AppText("No lineups for this event.", 20, Palette.faint)
                        details == null -> AppText("Getting the lineups…", 20, Palette.faint)
                        lineups.isEmpty() -> Column {
                            AppText(if (isLive(e, now) || e.replay) "ESPN has no lineups for this game." else "Lineups come out about an hour before the start.", 20, Palette.faint)
                            // Until then, how the two have done against each other.
                            if (details.meetings.isNotEmpty()) {
                                AppText("LAST MEETINGS", 16, Palette.accent, FontWeight.SemiBold, Modifier.padding(top = 30.dp, bottom = 12.dp), letterSpacing = 1.2f)
                                MeetingsBlock(details.meetings)
                            }
                        }
                        else -> LineupPitch(lineups.firstOrNull { it.home }, lineups.firstOrNull { !it.home }, homeColor, awayColor, Modifier.fillMaxWidth().weight(1f))
                    }
                }
                // Stats, with scores on: they tell how the game went. Otherwise (before it, or with scores off) the sides' form and the table.
                val stats = details?.stats.orEmpty()
                val form = details?.form.orEmpty().filter { it.games.isNotEmpty() }
                val table = details?.table.orEmpty()
                val homeNames = listOfNotNull(home, lineups.firstOrNull { it.home }?.team, details?.form?.getOrNull(0)?.team)
                val awayNames = listOfNotNull(away.ifEmpty { null }, lineups.firstOrNull { !it.home }?.team, details?.form?.getOrNull(1)?.team)
                if (showScores && stats.isNotEmpty()) {
                    Spacer(Modifier.width(32.dp))
                    Column(Modifier.width(380.dp).fillMaxHeight()) {
                        AppText("MATCH STATS", 16, Palette.accent, FontWeight.SemiBold, letterSpacing = 1.2f)
                        Spacer(Modifier.height(14.dp))
                        for (st in stats) StatBar(st.label, st.home, st.away, homeColor, awayColor)
                    }
                } else if (form.isNotEmpty() || table.isNotEmpty()) {
                    Spacer(Modifier.width(32.dp))
                    Column(Modifier.width(380.dp).fillMaxHeight()) {
                        if (form.isNotEmpty()) {
                            AppText("FORM", 16, Palette.accent, FontWeight.SemiBold, Modifier.padding(bottom = 12.dp), letterSpacing = 1.2f)
                            FormBlock(form, home to homeNames, away to awayNames)
                        }
                        if (table.isNotEmpty()) {
                            AppText("TABLE", 16, Palette.accent, FontWeight.SemiBold, Modifier.padding(top = 6.dp, bottom = 6.dp), letterSpacing = 1.2f)
                            TableBlock(table, homeNames + awayNames)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TeamBlock(name: String, logo: String?, goals: List<String>, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        // Smaller crest when the scorers need the room.
        Crest(name, logo, if (goals.isEmpty()) 120 else 84, disc = true)
        AppText(name, 30, Palette.foreground, FontWeight.Bold, Modifier.padding(top = 6.dp), maxLines = 1)
        for (g in goals.take(3)) AppText("⚽  $g", 16, Color(0xCCF2EEE7), maxLines = 1)
        if (goals.size > 3) AppText("+ ${goals.size - 3} more", 14, Color(0x99F2EEE7), maxLines = 1)
    }
}

@Composable
private fun StatBar(label: String, home: String, away: String, homeColor: Color, awayColor: Color) {
    val pct = label == "Possession"
    val h = home.toFloatOrNull() ?: 0f
    val a = away.toFloatOrNull() ?: 0f
    val share = if (h + a <= 0f) 0.5f else h / (h + a)
    fun show(v: String) = if (pct) "${v.toFloatOrNull()?.let { Math.round(it) } ?: v}%" else v
    Column(Modifier.padding(bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppText(show(home), 20, Palette.foreground, FontWeight.Bold, Modifier.width(70.dp), maxLines = 1)
            AppText(label, 17, Palette.muted, modifier = Modifier.weight(1f), maxLines = 1, align = TextAlign.Center)
            AppText(show(away), 20, Palette.foreground, FontWeight.Bold, Modifier.width(70.dp), maxLines = 1, align = TextAlign.End)
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().height(8.dp)) {
            if (share > 0f) Box(Modifier.weight(share.coerceAtLeast(0.01f)).fillMaxHeight().background(homeColor, RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp)))
            Spacer(Modifier.width(3.dp))
            if (share < 1f) Box(Modifier.weight((1f - share).coerceAtLeast(0.01f)).fillMaxHeight().background(awayColor, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)))
        }
    }
}

/** How far up the pitch a position plays: 0 the goalkeeper, 1 defence … 5 the forwards. ESPN's codes: "G", "CD-L", "RB", "DM", "AM-R", "F". */
private fun depthOf(position: String?): Int {
    val p = position?.uppercase(Locale.ROOT) ?: return 3
    return when {
        p == "G" || p == "GK" -> 0
        p.startsWith("DM") || p.startsWith("CDM") -> 2
        p.startsWith("CD") || p.startsWith("CB") || p == "RB" || p == "LB" || p.endsWith("WB") || p == "D" || p == "SW" -> 1
        p.startsWith("AM") || p == "RW" || p == "LW" -> 4
        p == "F" || p.startsWith("CF") || p == "ST" || p == "S" || p == "RF" || p == "LF" -> 5
        else -> 3
    }
}

/** Which side of the pitch, from the player's own view: -1 left, 0 centre, 1 right. */
private fun sideOf(position: String?): Int {
    val p = position?.uppercase(Locale.ROOT) ?: return 0
    return when {
        p.endsWith("-L") || (p.length in 2..3 && p.startsWith("L")) -> -1
        p.endsWith("-R") || (p.length in 2..3 && p.startsWith("R")) -> 1
        else -> 0
    }
}

/** The starters in lines from the goalkeeper out, by the formation ("4-2-3-1") when it adds up, else by position. */
private fun linesOf(l: Lineup): List<List<com.evcalex.testcard.core.sports.Player>> {
    val starters = l.starters.take(11)
    val keeper = starters.firstOrNull { depthOf(it.position) == 0 } ?: starters.firstOrNull { it.place == 1 } ?: starters.first()
    val outfield = starters.filter { it !== keeper }.sortedWith(compareBy({ depthOf(it.position) }, { it.place ?: 99 }))
    val counts = l.formation?.split('-')?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()
    val lines = if (counts.isNotEmpty() && counts.sum() == outfield.size) {
        var i = 0
        counts.map { n -> outfield.subList(i, i + n).also { i += n } }
    } else outfield.groupBy { depthOf(it.position) }.toSortedMap().values.toList()
    return listOf(listOf(keeper)) + lines.map { line -> line.sortedWith(compareBy({ sideOf(it.position) }, { it.place ?: 99 })) }
}

/** Both lineups on one pitch, the home side attacking left to right, the away side right to left, in their clubs' colours. */
@Composable
private fun LineupPitch(home: Lineup?, away: Lineup?, homeColor: Color, awayColor: Color, modifier: Modifier) {
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            AppText(listOfNotNull(home?.team, home?.formation).joinToString("  ·  "), 18, Palette.foreground, FontWeight.SemiBold, Modifier.weight(1f), maxLines = 1)
            AppText(listOfNotNull(away?.formation, away?.team).joinToString("  ·  "), 18, Palette.foreground, FontWeight.SemiBold, Modifier.weight(1f), maxLines = 1, align = TextAlign.End)
        }
        androidx.compose.foundation.layout.BoxWithConstraints(
            Modifier.fillMaxWidth().weight(1f).background(Color(0xFF1F5A3A), RoundedCornerShape(14.dp)).border(2.dp, Color(0x40FFFFFF), RoundedCornerShape(14.dp)),
        ) {
            val w = maxWidth
            val h = maxHeight
            val line = Color(0x40FFFFFF)
            // Mown stripes, the halfway line and the centre circle.
            Row(Modifier.fillMaxSize()) { repeat(10) { i -> Box(Modifier.weight(1f).fillMaxHeight().background(if (i % 2 == 0) Color(0x0DFFFFFF) else Color.Transparent)) } }
            Box(Modifier.align(Alignment.Center).width(2.dp).fillMaxHeight().background(line))
            Box(Modifier.align(Alignment.Center).size(h * 0.32f).border(2.dp, line, CircleShape))
            Box(Modifier.align(Alignment.CenterStart).width(w * 0.13f).height(h * 0.56f).border(2.dp, line))
            Box(Modifier.align(Alignment.CenterEnd).width(w * 0.13f).height(h * 0.56f).border(2.dp, line))
            for ((l, color, homeSide) in listOfNotNull(home?.let { Triple(it, homeColor, true) }, away?.let { Triple(it, awayColor, false) })) {
                val lines = linesOf(l)
                lines.forEachIndexed { i, players ->
                    val x = 0.045f + i * (0.405f / (lines.size - 1).coerceAtLeast(1))
                    // Attacking right, a player's left is the top of the pitch; attacking left, the bottom.
                    val ordered = if (homeSide) players else players.reversed()
                    ordered.forEachIndexed { j, p -> PlayerDot(p, color, w * (if (homeSide) x else 1f - x), h * ((j + 1f) / (players.size + 1f))) }
                }
            }
        }
        // The bench, one line a side.
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            AppText(home?.bench?.let { b -> "Bench: " + b.take(7).joinToString(", ") { it.shortName.substringAfterLast(". ") } } ?: "", 14, Palette.faint, modifier = Modifier.weight(1f), maxLines = 1)
            Spacer(Modifier.width(20.dp))
            AppText(away?.bench?.let { b -> "Bench: " + b.take(7).joinToString(", ") { it.shortName.substringAfterLast(". ") } } ?: "", 14, Palette.faint, modifier = Modifier.weight(1f), maxLines = 1, align = TextAlign.End)
        }
    }
}

/** A player on the pitch: a shirt-coloured disc with the number, the surname under it, centred on ([x], [y]). */
@Composable
private fun PlayerDot(p: com.evcalex.testcard.core.sports.Player, color: Color, x: androidx.compose.ui.unit.Dp, y: androidx.compose.ui.unit.Dp) {
    Column(
        Modifier.width(120.dp).absoluteOffset(x - 60.dp, y - 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(40.dp).background(color, CircleShape).border(2.dp, Color(0xCCFFFFFF), CircleShape), contentAlignment = Alignment.Center) {
            AppText(p.number ?: "", 17, if (color.luma() > 0.6f) Color(0xFF111111) else Color.White, FontWeight.Bold, maxLines = 1)
        }
        AppText(p.shortName.substringAfterLast(". "), 14, Color.White, FontWeight.SemiBold, Modifier.padding(top = 2.dp), maxLines = 1)
    }
}

/** Each side's last five games, oldest to latest: a coloured W, D or L over the opponent. */
@Composable
private fun FormBlock(form: List<TeamForm>, home: Pair<String, List<String>>, away: Pair<String, List<String>>) {
    for ((side, names) in listOf(home, away).filter { it.first.isNotEmpty() }) {
        val f = form.firstOrNull { t -> names.any { sameSide(t.team, it) } } ?: continue
        AppText(side, 19, Palette.foreground, FontWeight.SemiBold, Modifier.padding(bottom = 8.dp), maxLines = 1)
        Row(Modifier.padding(bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (g in f.games.takeLast(5)) {
                val color = when (g.result) { "W" -> Color(0xFF2E9E5B); "L" -> Color(0xFFD0453A); else -> Color(0xFF6B7280) }
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(62.dp)) {
                    Box(Modifier.size(40.dp).background(color, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
                        AppText(g.result, 20, Color.White, FontWeight.Bold, maxLines = 1)
                    }
                    AppText((if (g.home) "" else "@") + g.opponent, 13, Palette.muted, modifier = Modifier.padding(top = 4.dp), maxLines = 1)
                }
            }
        }
    }
}

/** The part of the league table around the two sides, theirs lit. */
@Composable
private fun TableBlock(table: List<TableRow>, names: List<String>) {
    val mine = table.filter { r -> names.any { sameSide(r.team, it) } }.map { it.rank }
    if (mine.isEmpty()) return
    val lo = (mine.min() - 2).coerceAtLeast(1)
    val hi = (mine.max() + 2).coerceAtMost(table.size)
    val rows = if (hi - lo <= 7) table.filter { it.rank in lo..hi } else table.filter { r -> mine.any { Math.abs(it - r.rank) <= 1 } }
    Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp)) {
        AppText("", 14, Palette.faint, modifier = Modifier.weight(1f))
        for (h in listOf("P", "GD", "Pts")) AppText(h, 14, Palette.faint, FontWeight.SemiBold, Modifier.width(44.dp), align = TextAlign.End)
    }
    var last = 0
    for (r in rows) {
        if (last != 0 && r.rank != last + 1) Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.border))
        last = r.rank
        val lit = r.rank in mine
        Row(
            Modifier.fillMaxWidth().height(40.dp).background(if (lit) Color(0x26E8D2A8) else Color.Transparent, RoundedCornerShape(8.dp)).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppText("${r.rank}", 16, if (lit) Palette.accent else Palette.muted, FontWeight.SemiBold, Modifier.width(30.dp), maxLines = 1)
            Crest(r.team, r.logo, 24)
            AppText(r.team, 17, if (lit) Palette.foreground else Palette.muted, if (lit) FontWeight.SemiBold else FontWeight.Normal, Modifier.weight(1f).padding(start = 10.dp), maxLines = 1)
            AppText(r.played, 16, Palette.muted, modifier = Modifier.width(44.dp), maxLines = 1, align = TextAlign.End)
            AppText(r.goalDiff, 16, Palette.muted, modifier = Modifier.width(44.dp), maxLines = 1, align = TextAlign.End)
            AppText(r.points, 16, if (lit) Palette.foreground else Palette.muted, FontWeight.Bold, Modifier.width(44.dp), maxLines = 1, align = TextAlign.End)
        }
    }
}

/** The sides' last meetings, newest first. */
@Composable
private fun MeetingsBlock(meetings: List<Meeting>) {
    val fmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)
    for (m in meetings.take(5)) {
        val date = runCatching { java.time.LocalDate.parse(m.date).format(fmt) }.getOrDefault(m.date)
        val h = m.homeScore.toIntOrNull() ?: 0
        val a = m.awayScore.toIntOrNull() ?: 0
        Row(Modifier.fillMaxWidth().height(48.dp).background(Palette.card, RoundedCornerShape(10.dp)).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            AppText(date, 16, Palette.faint, modifier = Modifier.width(130.dp), maxLines = 1)
            AppText(m.home, 18, if (h >= a) Palette.foreground else Palette.muted, FontWeight.Medium, Modifier.weight(1f), maxLines = 1, align = TextAlign.End)
            AppText("${m.homeScore} – ${m.awayScore}", 19, Palette.foreground, FontWeight.Bold, Modifier.width(90.dp), maxLines = 1, align = TextAlign.Center)
            AppText(m.away, 18, if (a >= h) Palette.foreground else Palette.muted, FontWeight.Medium, Modifier.weight(1f), maxLines = 1)
        }
        Spacer(Modifier.height(8.dp))
    }
}
