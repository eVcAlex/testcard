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
    "football/nfl" to "nfl", "football/college-football" to "ncaaf", "basketball/nba" to "nba", "basketball/mens-college-basketball" to "ncaab",
    "hockey/nhl" to "nhl", "baseball/mlb" to "mlb", "mma/ufc" to "ufc",
)

/** The games of one ESPN scoreboard answer, filed under [league]; anything it cannot read is skipped. */
fun parseEspnScoreboard(json: String, league: String?): List<Fixture> {
    val events = runCatching { Json.parseToJsonElement(json).jsonObject["events"]?.jsonArray }.getOrNull() ?: return emptyList()
    return events.mapNotNull { e ->
        runCatching {
            val o = e.jsonObject
            val at = OffsetDateTime.parse(o["date"]!!.jsonPrimitive.content).toInstant().toEpochMilli()
            val sides = o["competitions"]!!.jsonArray[0].jsonObject["competitors"]!!.jsonArray.map { c ->
                val team = c.jsonObject["team"] as? JsonObject
                val athlete = c.jsonObject["athlete"] as? JsonObject
                (team?.get("shortDisplayName") ?: team?.get("displayName") ?: athlete?.get("displayName"))?.jsonPrimitive?.content ?: ""
            }
            if (sides.size == 2 && sides.all { it.isNotBlank() }) Fixture(league, sides[1], sides[0], at) else null
        }.getOrNull()
    }
}

/** Today's and the next days' fixtures of every league in [ESPN_LEAGUES]; a league that fails is left out. Blocking: call off the main thread. */
fun fetchEspnFixtures(http: OkHttpClient, days: List<LocalDate>): List<Fixture> {
    val out = ArrayList<Fixture>()
    for ((path, league) in ESPN_LEAGUES) for (day in days) {
        val url = "https://site.api.espn.com/apis/site/v2/sports/$path/scoreboard?dates=${day.format(DateTimeFormatter.BASIC_ISO_DATE)}"
        val body = runCatching { http.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body?.string() else null } }.getOrNull() ?: continue
        out += parseEspnScoreboard(body, league)
    }
    return out
}

/**
 * Files games the channel names left without a competition under the one a fixture of the same two sides, starting within three hours,
 * belongs to ("Birmingham City v Liverpool" → Championship).
 */
fun fileByFixtures(events: List<SportsEvent>, fixtures: List<Fixture>): List<SportsEvent> = events.map { e ->
    val sides = e.sides
    val at = e.startsAt
    if (e.league != null || sides == null || at == null) return@map e
    val match = fixtures.firstOrNull { f ->
        f.league != null && Math.abs(f.startsAt - at) <= (if (e.timeKnown) 3 else 14) * 3_600_000L &&
            ((sameSide(sides.first, f.home) && sameSide(sides.second, f.away)) || (sameSide(sides.first, f.away) && sameSide(sides.second, f.home)))
    } ?: return@map e
    SportsEvent(e.key, e.title, match.league, sides, if (e.timeKnown) at else match.startsAt, e.channelIds, true)
}
