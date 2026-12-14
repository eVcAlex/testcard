package com.evcalex.testcard.core.sports

import androidx.sqlite.SQLiteConnection
import com.evcalex.testcard.core.db.CategoryKind
import com.evcalex.testcard.core.db.categoryShown
import com.evcalex.testcard.core.db.channelShown
import com.evcalex.testcard.core.db.query
import com.evcalex.testcard.core.db.textOrNull
import com.evcalex.testcard.core.epg.LEAGUES
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/**
 * The games on a provider's event channels, gathered from their names (Sports hub, Phase 1): one [SportsEvent] per game, with every channel
 * showing it, the best first. Nothing here leaves the device.
 */
class SportsEvent(
    /** Stable while the game is listed: its league, sides and start. */
    val key: String,
    val title: String,
    /** A [LEAGUES] key, or null when the names say none. */
    val league: String?,
    val sides: Pair<String, String>?,
    /** Epoch ms, or null when no channel says when. */
    val startsAt: Long?,
    val channelIds: List<String>,
    /** False when the channels say only the day: [startsAt] is then midday of that day, and the time is to be confirmed. */
    val timeKnown: Boolean = true,
    /** The feed's game it is, when one matched: crests, venue, lineups. */
    val fixture: Fixture? = null,
    /** A showing again of a game already played, on an earlier day: [startsAt] is then the showing's time, the fixture the game's. */
    val replay: Boolean = false,
)

/** One event channel and what its name says. */
class EventSlot(val channelId: String, val name: EventName)

/**
 * A game from a fixtures feed (ESPN): who plays and when, in epoch ms, and what the feed says about it: its id and scoreboard path (for
 * the lineups), crests, venue, state ("pre", "in", "post"), the match clock and the score (shown only when the viewer asks for scores).
 */
class Fixture(
    val league: String?, val home: String, val away: String, val startsAt: Long,
    val id: String? = null, val path: String? = null, val homeLogo: String? = null, val awayLogo: String? = null, val venue: String? = null,
    val state: String? = null, val clock: String? = null, val homeScore: String? = null, val awayScore: String? = null,
    /** The clubs' colours, "e20520" (no #), for the shirts on the lineup pitch and the hero's wash. */
    val homeColor: String? = null, val awayColor: String? = null,
)

/** The zone most providers write event times in (measured: four of five services on the test account). */
val DEFAULT_EVENT_ZONE: ZoneId = ZoneId.of("America/New_York")

private val CANDIDATE_ZONES = listOf("America/New_York", "Europe/London", "America/Chicago", "America/Los_Angeles", "Europe/Paris", "America/Denver").map(ZoneId::of)

private val CLOCK_ZONES = mapOf(
    "ET" to "America/New_York", "EST" to "America/New_York", "EDT" to "America/New_York",
    "CT" to "America/Chicago", "CST" to "America/Chicago", "CDT" to "America/Chicago",
    "MT" to "America/Denver", "PT" to "America/Los_Angeles", "PST" to "America/Los_Angeles", "PDT" to "America/Los_Angeles",
    "UK" to "Europe/London", "GMT" to "Europe/London", "BST" to "Europe/London", "CET" to "Europe/Paris", "CEST" to "Europe/Paris",
)

/** The zone each service writes its times in; one the fixtures could not place is in [DEFAULT_EVENT_ZONE]. */
class ServiceZones(private val zones: Map<String, ZoneId> = emptyMap()) {
    fun zoneOf(service: String): ZoneId = zones[service] ?: DEFAULT_EVENT_ZONE
    val learnt: Map<String, ZoneId> get() = zones
}

/** A slot's stamp sits at the kick-off or up to 90 minutes before it (a pre-game show), give or take a quarter of an hour. */
private const val BEFORE_MS = 90 * 60_000L
private const val AFTER_MS = 15 * 60_000L

/**
 * Works out each service's zone from games a fixtures feed also lists: the zone that puts the most of its stamps just at or before the
 * real kick-off. A service needs two such games, and must beat the default, to move off it.
 */
fun learnServiceZones(names: List<EventName>, fixtures: List<Fixture>): ServiceZones {
    if (fixtures.isEmpty()) return ServiceZones()
    val byService = names.filter { it.stamp != null && it.sides != null }.groupBy { it.service }
    val out = HashMap<String, ZoneId>()
    for ((service, stamped) in byService) {
        val pairs = ArrayList<Pair<LocalDateTime, Long>>()
        for (name in stamped) {
            val (a, b) = name.sides!!
            val roughly = name.stamp!!.atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
            val fixture = fixtures.firstOrNull { f ->
                Math.abs(f.startsAt - roughly) < 15 * 3_600_000L &&
                    ((sameSide(a, f.home) && sameSide(b, f.away)) || (sameSide(a, f.away) && sameSide(b, f.home)))
            } ?: continue
            pairs += name.stamp to fixture.startsAt
        }
        if (pairs.size < 2) continue
        fun score(zone: ZoneId) = pairs.count { (stamp, kickoff) ->
            val at = stamp.atZone(zone).toInstant().toEpochMilli()
            at in (kickoff - BEFORE_MS)..(kickoff + AFTER_MS)
        }
        val best = CANDIDATE_ZONES.maxBy(::score)
        if (score(best) >= 2 && score(best) > score(DEFAULT_EVENT_ZONE)) out[service] = best
    }
    return ServiceZones(out)
}

/** When a slot's game starts, in epoch ms: its stamp in its service's zone, or a bare clock time at its nearest occurrence to [now]. */
fun startOf(name: EventName, zones: ServiceZones, now: Long): Long? {
    name.stamp?.let { stamp ->
        val at = if (name.dateOnly) stamp.toLocalDate().atTime(12, 0) else stamp
        return at.atZone(zones.zoneOf(name.service)).toInstant().toEpochMilli()
    }
    val clock = name.clock ?: return null
    val zone = name.clockZone?.let { CLOCK_ZONES[it] }?.let(ZoneId::of) ?: zones.zoneOf(name.service)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return listOf(today.minusDays(1), today, today.plusDays(1))
        .map { ZonedDateTime.of(it, clock, zone).toInstant().toEpochMilli() }
        .minBy { Math.abs(it - now) }
}

/** How long a game of a league runs, to know when it is over. */
fun durationOf(league: String?): Long = 60_000L * when (league) {
    "epl", "laliga", "seriea", "bundesliga", "ligue1", "uefa", "mls" -> 120
    "nfl", "ncaaf" -> 210
    "nba", "wnba", "ncaab", "nhl" -> 165
    "mlb", "milb" -> 200
    "ufc", "boxing", "wrestling" -> 300
    "f1", "motorsport" -> 150
    "golf", "cricket", "tennis" -> 480
    "rugby", "afl" -> 120
    else -> 180
}

/** An untimed text on this many slots is the provider's idle message, not a game. */
private const val IDLE_REPEATS = 8
/** Games that started longer ago than this, or start further ahead, are left out. */
private const val STALE_MS = 8 * 3_600_000L
private const val AHEAD_MS = 8 * 24 * 3_600_000L
/** Two slots are one game when their sides match and they start within this of each other. */
private const val SAME_GAME_MS = 45 * 60_000L

private class Draft(val slot: EventSlot, val startsAt: Long?) {
    val dateOnly: Boolean = slot.name.dateOnly
    val league: String? = slot.name.leagues.firstOrNull()
    val titleKey: String = sideKey(slot.name.title)
}

private fun sameGame(a: Draft, b: Draft): Boolean {
    val near = if (a.startsAt == null || b.startsAt == null) a.startsAt == b.startsAt
        else Math.abs(a.startsAt - b.startsAt) <= if (a.dateOnly || b.dateOnly) 14 * 3_600_000L else SAME_GAME_MS
    if (!near) return false
    val x = a.slot.name.sides
    val y = b.slot.name.sides
    if (x != null && y != null) {
        return (sameSide(x.first, y.first) && sameSide(x.second, y.second)) || (sameSide(x.first, y.second) && sameSide(x.second, y.first))
    }
    return a.titleKey.isNotEmpty() && a.titleKey == b.titleKey
}

/**
 * Gathers event slots into games (`SportsEvent`s), soonest first: idle texts and stale or far-off slots are dropped, and slots that show
 * the same game (same sides, or the same title, starting within 45 minutes) become one, keeping every channel in slot order.
 */
fun buildSportsEvents(slots: List<EventSlot>, zones: ServiceZones, now: Long): List<SportsEvent> {
    val idle = slots.filter { !it.name.timed && it.name.sides == null }.groupingBy { it.name.body }.eachCount().filterValues { it >= IDLE_REPEATS }.keys
    val drafts = slots.asSequence()
        .filter { it.name.body !in idle }
        .map { Draft(it, startOf(it.name, zones, now)) }
        .filter { it.startsAt == null || (it.startsAt + STALE_MS >= now && it.startsAt <= now + AHEAD_MS) }
        .filter { it.startsAt == null || now < it.startsAt + if (it.dateOnly) 14 * 3_600_000L else durationOf(it.league) + 30 * 60_000L }
        .toList()
    val groups = ArrayList<MutableList<Draft>>()
    for (draft in drafts) {
        val group = groups.firstOrNull { g -> sameGame(g[0], draft) }
        if (group != null) group += draft else groups += mutableListOf(draft)
    }
    return groups.map { group ->
        val lead = group.maxBy { score(it) }
        val league = group.mapNotNull { it.league }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val timed = group.filter { !it.dateOnly }
        val timeKnown = group.isEmpty() || timed.isNotEmpty() || group.all { it.startsAt == null }
        val startsAt = (if (timed.isNotEmpty()) timed else group).mapNotNull { it.startsAt }.minOrNull()
        val sides = lead.slot.name.sides
        val key = listOf(league ?: "", sides?.let { listOf(sideKey(it.first), sideKey(it.second)).sorted().joinToString("|") } ?: lead.titleKey, startsAt?.let { it / 60_000 } ?: "")
            .joinToString("~")
        SportsEvent(key, lead.slot.name.title, league, sides, startsAt, group.map { it.slot.channelId }.distinct(), timeKnown)
    }.sortedWith(compareBy<SportsEvent> { it.startsAt == null }.thenBy { it.startsAt ?: 0L }.thenBy { it.title.lowercase(Locale.ROOT) })
}

/** The slot that names the game best: two sides, a label and a time. */
private fun score(draft: Draft): Int {
    val name = draft.slot.name
    return (if (name.sides != null) 4 else 0) + (if (name.label != null) 2 else 0) + (if (name.timed) 1 else 0)
}

/** On now: started (or starting within 10 minutes) and not over. */
fun liveNow(events: List<SportsEvent>, now: Long): List<SportsEvent> =
    events.filter { e -> !e.replay && e.timeKnown && e.startsAt != null && e.startsAt - 10 * 60_000L <= now && now < e.startsAt + durationOf(e.league) }

/** Later today: starts after the next 10 minutes and before the end of the viewer's day (or within 12 hours, late at night). */
fun laterToday(events: List<SportsEvent>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<SportsEvent> {
    val endOfDay = LocalDate.ofInstant(Instant.ofEpochMilli(now), zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val until = maxOf(endOfDay, now + 12 * 3_600_000L)
    return events.filter { e -> e.timeKnown && e.startsAt != null && e.startsAt - 10 * 60_000L > now && e.startsAt < until }
}

/** The games of each league, live or to come, leagues in [LEAGUES] order; games with no league are left to the other rows. */
fun byLeague(events: List<SportsEvent>, now: Long): List<Pair<String, List<SportsEvent>>> {
    val upcoming = events.filter { e -> e.league != null && (e.startsAt == null || now < e.startsAt + durationOf(e.league)) }.groupBy { it.league!! }
    return LEAGUES.mapNotNull { league -> upcoming[league.key]?.let { league.key to it } }
}

private val EVENT_CATEGORY = Regex("""\bppv\b|\bevents?\b|match ?day|game ?pass|league pass|espn\s*\+|\bflo|peacock|paramount|\bdazn\b""", RegexOption.IGNORE_CASE)

/**
 * The event slots of the viewer's live channels: those in sports or pay-per-view categories, or categories named like an events
 * group, whose names carry a game. Hidden categories and channels are left out.
 */
fun SQLiteConnection.eventSlots(sourceId: String? = null): List<EventSlot> {
    class Category(val id: String, val raw: String)
    val categories = query(
        """SELECT cat.id, cat.raw_name, cat.genre, cat.tags FROM categories cat
           WHERE ${categoryShown("cat", CategoryKind.Live)}${if (sourceId != null) " AND cat.source_id = ?" else ""}""",
        *listOfNotNull(sourceId).toTypedArray(),
    ) { row ->
        val raw = row.getText(1)
        val genre = row.textOrNull(2)
        val tags = (row.textOrNull(3) ?: "").split(" ")
        val hidden = tags.any { it == "junk" || it == "separator" || it == "adult" }
        if (!hidden && (genre == "sports" || "ppv" in tags || EVENT_CATEGORY.containsMatchIn(raw))) Category(row.getText(0), raw) else null
    }.filterNotNull()
    if (categories.isEmpty()) return emptyList()
    val rawOf = categories.associate { it.id to it.raw }
    val out = ArrayList<EventSlot>()
    for (part in categories.map { it.id }.chunked(400)) {
        query(
            """SELECT c.id, c.raw_name, c.category_id FROM channels c
               WHERE c.category_id IN (${part.joinToString(",") { "?" }}) AND ${channelShown("c")}
               ORDER BY c.rowid""",
            *part.toTypedArray(),
        ) { row ->
            parseEventName(row.getText(1), rawOf[row.getText(2)] ?: "")?.let { EventSlot(row.getText(0), it) }
        }.forEach { if (it != null) out += it }
    }
    return out
}

/** The games on the viewer's event channels now and in the next week, soonest first. */
fun SQLiteConnection.sportsEvents(now: Long, zones: ServiceZones = ServiceZones(), sourceId: String? = null): List<SportsEvent> =
    buildSportsEvents(eventSlots(sourceId), zones, now)
