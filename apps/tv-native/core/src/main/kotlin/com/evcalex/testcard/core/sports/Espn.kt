package com.evcalex.testcard.core.sports

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Fixtures from ESPN's public scoreboards (free, no key, undocumented: it can change without notice, and then the tab carries on
 * from the channel names alone). A request carries only the league and the date. ESPN answers a single day, not a range.
 */
val ESPN_LEAGUES: Map<String, String> = linkedMapOf(
    "soccer/eng.1" to "epl", "soccer/eng.2" to "championship", "soccer/eng.3" to "league-one", "soccer/eng.4" to "league-two",
    "soccer/eng.fa" to "fa-cup", "soccer/eng.league_cup" to "efl-cup",
    "soccer/sco.1" to "scottish-premiership", "soccer/sco.2" to "scottish-championship", "soccer/sco.tennents" to "scottish-cup",
    "soccer/sco.cis" to "scottish-league-cup",
    "soccer/uefa.champions" to "uefa", "soccer/uefa.europa" to "uefa", "soccer/uefa.europa.conf" to "uefa",
    "soccer/esp.1" to "laliga", "soccer/ita.1" to "seriea", "soccer/ger.1" to "bundesliga", "soccer/fra.1" to "ligue1", "soccer/usa.1" to "mls",
    "soccer/por.1" to "primeira-liga", "soccer/ned.1" to "eredivisie", "soccer/tur.1" to "super-lig", "soccer/bel.1" to "belgian-pro-league",
    "soccer/sau.1" to "saudi-pro-league", "soccer/mex.1" to "liga-mx", "soccer/bra.1" to "brasileirao", "soccer/arg.1" to "liga-profesional",
    "basketball/wnba" to "wnba",
    "football/nfl" to "nfl", "football/college-football" to "ncaaf", "basketball/nba" to "nba", "basketball/mens-college-basketball" to "ncaab",
    "hockey/nhl" to "nhl", "baseball/mlb" to "mlb", "mma/ufc" to "ufc",
)

/** The games of one ESPN scoreboard answer, filed under [league]; anything it cannot read is skipped. */
fun parseEspnScoreboard(json: String, league: String?, path: String? = null): List<Fixture> {
    val events = runCatching { Json.parseToJsonElement(json).jsonObject["events"]?.jsonArray }.getOrNull() ?: return emptyList()
    return events.mapNotNull { e ->
        runCatching {
            val o = e.jsonObject
            val at = OffsetDateTime.parse(o["date"]!!.jsonPrimitive.content).toInstant().toEpochMilli()
            val competition = o["competitions"]!!.jsonArray[0].jsonObject
            val competitors = competition["competitors"]!!.jsonArray.map { it.jsonObject }
            fun name(c: JsonObject): String {
                val team = c["team"] as? JsonObject
                val athlete = c["athlete"] as? JsonObject
                return (team?.get("shortDisplayName") ?: team?.get("displayName") ?: athlete?.get("displayName"))?.jsonPrimitive?.content ?: ""
            }
            fun logo(c: JsonObject) = ((c["team"] as? JsonObject)?.get("logo") ?: ((c["athlete"] as? JsonObject)?.get("flag") as? JsonObject)?.get("href"))?.jsonPrimitive?.content
            fun color(c: JsonObject) = (c["team"] as? JsonObject)?.str("color")
            fun score(c: JsonObject) = c["score"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
            if (competitors.size != 2) return@runCatching null
            // Home first, as fixtures are said in Britain ("Arsenal v Chelsea" is at Arsenal).
            val (home, away) = competitors.firstOrNull { it.str("homeAway") == "home" }?.let { h -> h to competitors.first { it !== h } } ?: (competitors[0] to competitors[1])
            val status = (o["status"] as? JsonObject)
            val type = status?.get("type") as? JsonObject
            if (name(home).isBlank() || name(away).isBlank()) null
            else Fixture(
                league, name(home), name(away), at, o.str("id"), path, logo(home), logo(away),
                ((competition["venue"] as? JsonObject)?.str("fullName")), type?.str("state"), status?.str("displayClock"), score(home), score(away), color(home), color(away),
            )
        }.getOrNull()
    }
}

/**
 * The days' fixtures of the leagues in [paths] (all of [ESPN_LEAGUES] by default); a league that fails is left out. The requests go eight
 * at a time. Blocking: call off the main thread.
 */
fun fetchEspnFixtures(http: OkHttpClient, days: List<LocalDate>, paths: Collection<String> = ESPN_LEAGUES.keys): List<Fixture> {
    val jobs = paths.flatMap { path -> days.map { day -> path to day } }
    if (jobs.isEmpty()) return emptyList()
    val pool = Executors.newFixedThreadPool(minOf(8, jobs.size))
    try {
        return pool.invokeAll(jobs.map { (path, day) ->
            Callable {
                val url = "https://site.api.espn.com/apis/site/v2/sports/$path/scoreboard?dates=${day.format(DateTimeFormatter.BASIC_ISO_DATE)}"
                val body = runCatching { http.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body?.string() else null } }.getOrNull()
                if (body == null) emptyList() else parseEspnScoreboard(body, ESPN_LEAGUES[path], path)
            }
        }).flatMap { runCatching { it.get() }.getOrDefault(emptyList()) }
    } finally {
        pool.shutdown()
    }
}

/** Whether a fixture is being played, or is about to be: its scoreboard is fetched again every half minute while the tab is open. */
fun isInPlay(f: Fixture, now: Long): Boolean =
    f.state == "in" || (f.state == "pre" && f.startsAt <= now + 5 * 60_000L && f.startsAt > now - 4 * 3_600_000L)

/**
 * [fixtures] with the games being played brought up to date: the scoreboards of their leagues for [day] fetched again, each game
 * replaced by its new state (score, clock, started or finished). The rest are kept as they are.
 */
fun refreshInPlay(http: OkHttpClient, fixtures: List<Fixture>, now: Long, day: LocalDate): List<Fixture> {
    val paths = fixtures.filter { isInPlay(it, now) }.mapNotNull { it.path }.toSet()
    if (paths.isEmpty()) return fixtures
    val fresh = fetchEspnFixtures(http, listOf(day), paths).filter { it.id != null }.associateBy { "${it.path}|${it.id}" }
    return fixtures.map { f -> fresh["${f.path}|${f.id}"] ?: f }
}

/**
 * Files games the channel names left without a competition under the one a fixture of the same two sides, starting within three hours,
 * belongs to ("Birmingham City v Liverpool" → Championship). A slot of two sides that played each other, finished, in the three days
 * before is a replay of that game: it keeps the slot's time, is never live, and has the game's crests and lineups.
 */
fun fileByFixtures(events: List<SportsEvent>, fixtures: List<Fixture>): List<SportsEvent> = mergeSameGame(fileEach(events, fixtures))

private fun fileEach(events: List<SportsEvent>, fixtures: List<Fixture>): List<SportsEvent> = events.map { e ->
    val sides = e.sides
    val at = e.startsAt
    if (sides == null || at == null) return@map e
    fun same(f: Fixture) = (sameSide(sides.first, f.home) && sameSide(sides.second, f.away)) || (sameSide(sides.first, f.away) && sameSide(sides.second, f.home))
    val match = fixtures.firstOrNull { f -> Math.abs(f.startsAt - at) <= (if (e.timeKnown) 3 else 14) * 3_600_000L && same(f) }
    // The feed's names and order (home first) read better than a slot's ("Man Utd @ Arsenal 3pm").
    if (match != null) return@map SportsEvent(e.key, "${match.home} v ${match.away}", e.league ?: match.league, match.home to match.away, match.startsAt, e.channelIds, true, match)
    val past = fixtures.filter { f -> f.state == "post" && f.startsAt < at - 3 * 3_600_000L && f.startsAt > at - 3 * 86_400_000L }
    val played = past.filter { same(it) }.maxByOrNull { it.startsAt }
    if (played != null) return@map SportsEvent(e.key, "${played.home} v ${played.away}", e.league ?: played.league, played.home to played.away, at, e.channelIds, e.timeKnown, played, replay = true)
    // An older game shown again: a side that played in the last three days and has no game near the slot's time is not playing now.
    // One side alone is a weak hint, so it must be the very name: "Warrington Wolves" is not Wolverhampton's "Wolves".
    fun plays(f: Fixture) = listOf(f.home, f.away).any { sideKey(sides.first) == sideKey(it) || sideKey(sides.second) == sideKey(it) }
    val recent = past.firstOrNull { plays(it) } ?: return@map e
    if (fixtures.any { f -> Math.abs(f.startsAt - at) <= 12 * 3_600_000L && plays(f) }) return@map e
    SportsEvent(e.key, e.title, e.league ?: recent.league, sides, at, e.channelIds, e.timeKnown, null, replay = true)
}

/**
 * One game, one card: slots the feed matched to the same game (several services showing it, their names stamped at different times)
 * become one event with all their channels, at the first slot's place.
 */
private fun mergeSameGame(events: List<SportsEvent>): List<SportsEvent> {
    val groups = LinkedHashMap<String, MutableList<SportsEvent>>()
    for (e in events) groups.getOrPut(e.fixture?.id?.let { "${it}|${e.replay}" } ?: "slot|${e.key}") { ArrayList() } += e
    return groups.values.map { same ->
        val first = same.first()
        if (same.size == 1) first
        else SportsEvent(first.key, first.title, first.league ?: same.firstNotNullOfOrNull { it.league }, first.sides, first.startsAt, same.flatMap { it.channelIds }.distinct(), first.timeKnown, first.fixture, first.replay)
    }
}

private fun JsonObject.str(key: String): String? = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content

/** A player in a lineup: name, shirt number, position ("G", "CD-L") and place in the formation (1 the goalkeeper). */
class Player(val name: String, val shortName: String, val number: String?, val position: String?, val place: Int?, val subbedIn: Boolean = false)

/** A team's lineup, once announced (about an hour before kick-off). */
class Lineup(val team: String, val home: Boolean, val formation: String?, val starters: List<Player>, val bench: List<Player>)

/** A moment of the game: "9'", "Penalty - Scored", the line ESPN writes, the team. Says the score, so shown only with scores on. */
class KeyEvent(val clock: String, val kind: String, val text: String, val team: String?, val scoring: Boolean, val players: List<String> = emptyList())

/** What ESPN's game summary adds to a fixture: the lineups and the key events. */
class MatchDetails(
    val lineups: List<Lineup>, val keyEvents: List<KeyEvent>, val venue: String?, val stats: List<Stat> = emptyList(),
    val form: List<TeamForm> = emptyList(), val meetings: List<Meeting> = emptyList(), val table: List<TableRow> = emptyList(),
)

/** A game a team played before this one: W, D or L, whether at home, the opponent's short name and crest, and the score. */
class FormGame(val result: String, val home: Boolean, val opponent: String, val opponentLogo: String?, val score: String)

/** A team's last games, the latest last. */
class TeamForm(val team: String, val games: List<FormGame>)

/** An earlier game between the two sides, newest first. */
class Meeting(val date: String, val home: String, val away: String, val homeScore: String, val awayScore: String)

/** A line of the league table. */
class TableRow(val rank: Int, val team: String, val logo: String?, val played: String, val goalDiff: String, val points: String)

/** One line of the match stats, home and away as ESPN writes them ("53.9", "13"). */
class Stat(val label: String, val home: String, val away: String)

/** The stats shown, in order, by ESPN's name. */
private val STATS = listOf("possessionPct" to "Possession", "totalShots" to "Shots", "shotsOnTarget" to "On target", "wonCorners" to "Corners", "foulsCommitted" to "Fouls", "yellowCards" to "Yellow cards")

/** Reads ESPN's game summary; empty lists where it has none (no lineups yet). */
fun parseEspnSummary(json: String): MatchDetails {
    val root = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return MatchDetails(emptyList(), emptyList(), null)
    val lineups = (root["rosters"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { t ->
        runCatching {
            val o = t.jsonObject
            val players = (o["roster"] as? kotlinx.serialization.json.JsonArray).orEmpty().map { it.jsonObject }.map { p ->
                val athlete = p["athlete"] as? JsonObject
                val name = athlete?.str("displayName") ?: ""
                p to Player(name, athlete?.str("shortName") ?: name, p.str("jersey"), (p["position"] as? JsonObject)?.str("abbreviation"), p.str("formationPlace")?.toIntOrNull(), p.str("subbedIn") == "true")
            }.filter { it.second.name.isNotBlank() }
            val formation = (o["formation"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: (o["formation"] as? JsonObject)?.str("name")
            Lineup(
                (o["team"] as? JsonObject)?.str("displayName") ?: "", o.str("homeAway") == "home", formation,
                players.filter { (p, _) -> p.str("starter") == "true" }.map { it.second }.sortedBy { it.place ?: 99 },
                players.filter { (p, _) -> p.str("starter") != "true" }.map { it.second },
            )
        }.getOrNull()
    }.filter { it.starters.isNotEmpty() }.sortedBy { if (it.home) 0 else 1 }
    val events = (root["keyEvents"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { k ->
        runCatching {
            val o = k.jsonObject
            KeyEvent(
                (o["clock"] as? JsonObject)?.str("displayValue") ?: "", (o["type"] as? JsonObject)?.str("text") ?: "", o.str("text") ?: "",
                (o["team"] as? JsonObject)?.str("displayName"), o.str("scoringPlay") == "true",
                (o["participants"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("athlete") as? JsonObject)?.str("displayName") },
            )
        }.getOrNull()
    }
    val venue = ((root["gameInfo"] as? JsonObject)?.get("venue") as? JsonObject)?.str("fullName")
    // Box score: one entry a team, home first as the lineups are.
    val teams = ((root["boxscore"] as? JsonObject)?.get("teams") as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    val byTeam = teams.map { t -> (t["statistics"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? JsonObject }.associate { (it.str("name") ?: "") to (it.str("displayValue") ?: "") } }
    val homeFirst = if (teams.size == 2 && teams[1].str("homeAway") == "home") byTeam.reversed() else byTeam
    val stats = if (homeFirst.size != 2) emptyList() else STATS.mapNotNull { (key, label) ->
        val h = homeFirst[0][key]; val a = homeFirst[1][key]
        if (h.isNullOrBlank() || a.isNullOrBlank()) null else Stat(label, h, a)
    }
    return MatchDetails(lineups, events, venue, stats, parseForm(root), parseMeetings(root), parseTable(root))
}

private fun parseForm(root: JsonObject): List<TeamForm> = runCatching {
    root["lastFiveGames"]!!.jsonArray.mapNotNull { t ->
        val o = t.jsonObject
        val team = (o["team"] as? JsonObject)?.str("displayName") ?: return@mapNotNull null
        val games = o["events"]!!.jsonArray.mapNotNull { g ->
            val e = g.jsonObject
            val opp = e["opponent"] as? JsonObject
            val result = e.str("gameResult") ?: return@mapNotNull null
            FormGame(result, e.str("atVs") != "@", opp?.str("abbreviation") ?: opp?.str("displayName") ?: "", e.str("opponentLogo") ?: opp?.str("logo"), e.str("score") ?: "")
        }
        // ESPN lists them oldest first.
        TeamForm(team, games)
    }
}.getOrDefault(emptyList())

private fun parseMeetings(root: JsonObject): List<Meeting> = runCatching {
    val series = root["seasonseries"]!!.jsonArray.map { it.jsonObject }.firstOrNull { it.str("type") == "head-to-head" } ?: return emptyList()
    series["events"]!!.jsonArray.mapNotNull { ev ->
        val o = ev.jsonObject
        if ((o["statusType"] as? JsonObject)?.str("state") != "post") return@mapNotNull null
        val cs = o["competitors"]!!.jsonArray.map { it.jsonObject }
        val h = cs.firstOrNull { it.str("homeAway") == "home" } ?: return@mapNotNull null
        val a = cs.firstOrNull { it.str("homeAway") == "away" } ?: return@mapNotNull null
        fun name(c: JsonObject) = (c["team"] as? JsonObject)?.let { it.str("displayName") ?: it.str("abbreviation") } ?: ""
        Meeting(o.str("date")?.take(10) ?: "", name(h), name(a), h.str("score") ?: "", a.str("score") ?: "")
    }.sortedByDescending { it.date }
}.getOrDefault(emptyList())

private fun parseTable(root: JsonObject): List<TableRow> = runCatching {
    val entries = (root["standings"] as JsonObject)["groups"]!!.jsonArray[0].jsonObject["standings"]!!.jsonObject["entries"]!!.jsonArray
    entries.mapNotNull { en ->
        val o = en.jsonObject
        val stats = o["stats"]!!.jsonArray.map { it.jsonObject }.associate { (it.str("name") ?: "") to (it.str("displayValue") ?: "") }
        val rank = stats["rank"]?.toIntOrNull() ?: return@mapNotNull null
        TableRow(rank, o.str("team") ?: return@mapNotNull null, o.str("logo"), stats["gamesPlayed"] ?: "", stats["pointDifferential"] ?: "", stats["points"] ?: "")
    }.sortedBy { it.rank }
}.getOrDefault(emptyList())

/** A fixture's summary from ESPN, or null when it cannot be had. Blocking: call off the main thread. */
fun fetchMatchDetails(http: OkHttpClient, fixture: Fixture): MatchDetails? {
    val path = fixture.path ?: return null
    val id = fixture.id ?: return null
    val url = "https://site.api.espn.com/apis/site/v2/sports/$path/summary?event=$id"
    val body = runCatching { http.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body?.string() else null } }.getOrNull() ?: return null
    return parseEspnSummary(body)
}
