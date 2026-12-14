package com.evcalex.testcard.core

import com.evcalex.testcard.core.db.Db
import com.evcalex.testcard.core.db.run
import com.evcalex.testcard.core.sports.EventSlot
import com.evcalex.testcard.core.sports.Fixture
import com.evcalex.testcard.core.sports.ServiceZones
import com.evcalex.testcard.core.sports.buildSportsEvents
import com.evcalex.testcard.core.sports.byLeague
import com.evcalex.testcard.core.sports.eventSlots
import com.evcalex.testcard.core.sports.laterToday
import com.evcalex.testcard.core.sports.learnServiceZones
import com.evcalex.testcard.core.sports.liveNow
import com.evcalex.testcard.core.sports.parseEventName
import com.evcalex.testcard.core.sports.sameSide
import com.evcalex.testcard.core.sports.sideKey
import com.evcalex.testcard.core.sports.sportsEvents
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Made-up names in the shapes providers use; never a real provider's names. */
class SportsEventsTest {
    private val utc = ZoneId.of("UTC")
    private fun at(text: String, zone: ZoneId = utc) = ZonedDateTime.of(LocalDateTime.parse(text), zone).toInstant().toEpochMilli()

    @Test fun `reads a bracketed game with a league label, two sides and a stamp`() {
        val n = parseEventName("XX| Northside Pass 012 [NHL: Lakeview Owls vs Harbor Seals (2026-12-14 19:00:00)]", "Event Pass")!!
        assertEquals("xx| northside pass", n.service)
        assertEquals("NHL", n.label)
        assertEquals("Lakeview Owls" to "Harbor Seals", n.sides)
        assertEquals(LocalDateTime.of(2026, 12, 14, 19, 0), n.stamp)
        assertEquals(listOf("nhl"), n.leagues)
        assertEquals("Lakeview Owls vs Harbor Seals", n.title)
    }

    @Test fun `keeps a card name as part of the title, and reads v, @ and x as sides`() {
        val n = parseEventName("XX| Fight Night 03 [FN 210: Alpha Smith vs Beta Jones (2026-12-14 22:00:00)]")!!
        assertEquals("FN 210: Alpha Smith vs Beta Jones", n.title)
        assertEquals("Riverton" to "Eastport Rovers", parseEventName("UK| Matchday 4: Riverton v Eastport Rovers 3pm")!!.sides)
        assertEquals("Hawks" to "Bears", parseEventName("XX| Pass 07 [Hawks @ Bears 8:15 PM ET]")!!.sides)
        assertEquals("Santos Azul" to "Vila Nova", parseEventName("XX| Pass 01 [Santos Azul x Vila Nova (2026-12-14 20:00:00)]")!!.sides)
    }

    @Test fun `reads a clock time with its zone`() {
        val n = parseEventName("US| Hoops 05 [Lakeview vs Harbor 7:30 pm]")!!
        assertEquals(LocalTime.of(19, 30), n.clock)
        assertNull(n.clockZone)
        val et = parseEventName("XX| Pass 07 [Hawks @ Bears 8:15 PM ET]")!!
        assertEquals(LocalTime.of(20, 15), et.clock)
        assertEquals("ET", et.clockZone)
        assertEquals(LocalTime.of(12, 0), parseEventName("XX| Pass 02 [Riverton vs Eastport 12pm UK]")!!.clock)
    }

    @Test fun `drops a leading date and keeps a game with only a title`() {
        val n = parseEventName("XX| Pass 012 [Dec 14 - Winter Classic Show (2026-12-14 18:00:00)]")!!
        assertEquals("Winter Classic Show", n.title)
        assertNull(n.sides)
        val plain = parseEventName("XX| Pass 012 [Grand Slam Darts Final]")!!
        assertEquals("Grand Slam Darts Final", plain.title)
        assertFalse(plain.timed)
    }

    @Test fun `is null for placeholders, empty slots and plain stations`() {
        assertNull(parseEventName("XX| Pass 012 [No Event Streaming]"))
        assertNull(parseEventName("XX| Pass 012 []"))
        assertNull(parseEventName("XX| Pass 012"))
        assertNull(parseEventName("UK| Sports Channel 1 HD"))
        assertNull(parseEventName("##### EVENTS #####"))
        assertNull(parseEventName("XX| Pass 012 [ 012 ]"))
    }

    @Test fun `matches team names without club words, accents or case`() {
        assertEquals("riverton", sideKey("Riverton FC"))
        assertTrue(sameSide("Atlético Norte", "atletico norte"))
        assertTrue(sameSide("Harbor Seals", "Harbor"))
        assertFalse(sameSide("Harbor Seals", "Lakeview Owls"))
        assertFalse(sameSide("FC", "AFC"))
    }

    @Test fun `gathers the slots of one game, whichever side comes first, and keeps every channel`() {
        val now = at("2026-12-14T23:30")
        val slots = listOf(
            EventSlot("a", parseEventName("XX| Pass 01 [NHL: Lakeview Owls vs Harbor Seals (2026-12-14 19:00:00)]")!!),
            EventSlot("b", parseEventName("XX| Pass 02 [Harbor Seals @ Lakeview Owls (2026-12-14 19:15:00)]", "NHL")!!),
            EventSlot("c", parseEventName("XX| Pass 03 [NHL: Ridge Elk vs Bay Gulls (2026-12-14 19:00:00)]")!!),
        )
        val events = buildSportsEvents(slots, ServiceZones(), now)
        assertEquals(2, events.size)
        val owls = events.first { it.channelIds.contains("a") }
        assertEquals(listOf("a", "b"), owls.channelIds)
        assertEquals("nhl", owls.league)
        assertEquals(at("2026-12-14T19:00", ZoneId.of("America/New_York")), owls.startsAt)
    }

    @Test fun `drops the idle text many slots share, stale games and games over a week ahead`() {
        val now = at("2026-12-14T20:00")
        val slots = (1..10).map { EventSlot("idle$it", parseEventName("XX| Pass $it [Next event coming up]")!!) } + listOf(
            EventSlot("old", parseEventName("XX| Pass 20 [Old A vs Old B (2026-12-01 19:00:00)]")!!),
            EventSlot("far", parseEventName("XX| Pass 21 [Far A vs Far B (2027-01-30 19:00:00)]")!!),
            EventSlot("ok", parseEventName("XX| Pass 22 [Near A vs Near B (2026-12-15 19:00:00)]")!!),
        )
        assertEquals(listOf("ok"), buildSportsEvents(slots, ServiceZones(), now).flatMap { it.channelIds })
    }

    @Test fun `sorts games into live now, later today and leagues`() {
        val zone = ZoneId.of("Europe/London")
        val now = at("2026-12-14T15:30")
        val slots = listOf(
            EventSlot("live", parseEventName("UK| Pass 01 [Premier League: Riverton vs Eastport (2026-12-14 10:00:00)]")!!),
            EventSlot("later", parseEventName("UK| Pass 02 [Premier League: Northby vs Southby (2026-12-14 14:30:00)]")!!),
            EventSlot("over", parseEventName("UK| Pass 03 [Premier League: Westham Town vs Easton (2026-12-14 07:00:00)]")!!),
        )
        val events = buildSportsEvents(slots, ServiceZones(), now)
        assertEquals(listOf("live"), liveNow(events, now).flatMap { it.channelIds })
        assertEquals(listOf("later"), laterToday(events, now, zone).flatMap { it.channelIds })
        assertEquals(listOf("epl"), byLeague(events, now).map { it.first })
    }

    @Test fun `learns a service's zone from fixtures and keeps the default without them`() {
        val uk = parseEventName("UK| Pass 01 [Riverton vs Eastport (2026-12-14 15:00:00)]")!!
        val uk2 = parseEventName("UK| Pass 02 [Northby vs Southby (2026-12-14 17:30:00)]")!!
        val us = parseEventName("US| Hoops 01 [Lakeview vs Harbor (2026-12-14 19:00:00)]")!!
        val us2 = parseEventName("US| Hoops 02 [Ridge vs Bay (2026-12-14 21:00:00)]")!!
        val fixtures = listOf(
            Fixture("epl", "Riverton", "Eastport", at("2026-12-14T15:00")),
            Fixture("epl", "Northby", "Southby", at("2026-12-14T17:30")),
            Fixture("nba", "Harbor", "Lakeview", at("2026-12-15T00:00")),
            Fixture("nba", "Ridge", "Bay", at("2026-12-15T02:00")),
        )
        val zones = learnServiceZones(listOf(uk, uk2, us, us2), fixtures)
        assertEquals(ZoneId.of("Europe/London"), zones.zoneOf("uk| pass"))
        assertEquals(ZoneId.of("America/New_York"), zones.zoneOf("us| hoops"))
        assertFalse("us| hoops" in zones.learnt)
        assertTrue(learnServiceZones(listOf(uk, uk2), emptyList()).learnt.isEmpty())
    }

    @Test fun `reads the event slots of sports and pay-per-view categories only, and leaves out hidden ones`() = runBlocking {
        val db: Db = tempDb()
        db.write { c ->
            c.run("INSERT INTO sources (id, kind, name, base_url, created_at) VALUES ('s', 'xtream', 's', 'http://x', 1)")
            c.run("INSERT INTO categories (id, source_id, provider_id, raw_name, genre, tags) VALUES ('s:ev', 's', '1', 'XX| EVENT PASS', NULL, '')")
            c.run("INSERT INTO categories (id, source_id, provider_id, raw_name, genre, tags) VALUES ('s:ppv', 's', '2', 'XX| FIGHTS', NULL, 'ppv')")
            c.run("INSERT INTO categories (id, source_id, provider_id, raw_name, genre, tags) VALUES ('s:mov', 's', '3', 'XX| MOVIES', 'movies', '')")
            for ((id, cat, name) in listOf(
                Triple("e1", "s:ev", "XX| Pass 01 [Lakeview vs Harbor (2026-12-14 19:00:00)]"),
                Triple("e2", "s:ev", "XX| Pass 02 [No Event Streaming]"),
                Triple("p1", "s:ppv", "XX| Fights 01 [FN 210: Alpha vs Beta (2026-12-14 22:00:00)]"),
                Triple("m1", "s:mov", "XX| Film 01 [Alpha vs Beta (2026-12-14 22:00:00)]"),
            )) {
                c.run(
                    "INSERT INTO channels (id, source_id, category_id, normalised_name, raw_name, first_seen_at, last_seen_at) VALUES (?, 's', ?, ?, ?, 1, 1)",
                    id, cat, name, name,
                )
            }
        }
        assertEquals(listOf("e1", "p1"), db.read { it.eventSlots() }.map { it.channelId })
        assertEquals(2, db.read { it.sportsEvents(at("2026-12-14T23:00")) }.size)
    }

    @Test fun `a stamp at midnight says the day but not a time, and such a game is never live`() {
        val n = parseEventName("XX| Pass 01 [Ridge Elk vs Bay Gulls (2026-12-17 00:00:00)]")!!
        assertTrue(n.dateOnly)
        assertFalse(parseEventName("XX| Pass 01 [Ridge Elk vs Bay Gulls (2026-12-17 00:30:00)]")!!.dateOnly)
        val now = at("2026-12-17T15:00")
        val events = buildSportsEvents(listOf(EventSlot("a", n), EventSlot("b", parseEventName("XX| Pass 02 [Bay Gulls vs Ridge Elk (2026-12-17 19:00:00)]")!!)), ServiceZones(), now)
        assertEquals(1, events.size)
        assertTrue(events[0].timeKnown)
        assertEquals(listOf("a", "b"), events[0].channelIds)
        val alone = buildSportsEvents(listOf(EventSlot("a", n)), ServiceZones(), now)
        assertFalse(alone[0].timeKnown)
        assertTrue(liveNow(alone, now).isEmpty())
    }

    @Test fun `drops trailing dates and repeated clocks from titles, and a slot that is only a date`() {
        assertEquals("Lakeview" to "Harbor", parseEventName("XX| Pass 01 [Lakeview v Harbor @ Dec 13 (2026-12-13 13:50:00)]")!!.sides)
        assertEquals("The Winter Open", parseEventName("XX| Pass 02 [The Winter Open Dec 14 10:00AM ET (2026-12-14 15:00:00)]")!!.title)
        assertNull(parseEventName("XX| Pass 03 [Dec. 14 (2026-12-14 14:00:00)]"))
        assertEquals("Big Fight Night", parseEventName("XX| Pass 04 [Big Fight Night: Dec. 14 (2026-12-14 20:00:00)]")!!.title)
    }

    @Test fun `reads an ESPN scoreboard and files an unfiled game under its fixture's competition`() {
        val json = """{"events":[{"date":"2026-12-14T20:00Z","competitions":[{"competitors":[{"team":{"shortDisplayName":"Northby"}},{"team":{"shortDisplayName":"Southby"}}]}]},{"date":"bad"}]}"""
        val fixtures = com.evcalex.testcard.core.sports.parseEspnScoreboard(json, "championship")
        assertEquals(1, fixtures.size)
        assertEquals(at("2026-12-14T20:00"), fixtures[0].startsAt)
        val events = buildSportsEvents(listOf(EventSlot("a", parseEventName("UK| Pass 01 [Southby FC v Northby (2026-12-14 15:00:00)]")!!)), ServiceZones(), at("2026-12-14T12:00"))
        assertEquals("championship", com.evcalex.testcard.core.sports.fileByFixtures(events, fixtures)[0].league)
        assertTrue(com.evcalex.testcard.core.sports.parseEspnScoreboard("not json", null).isEmpty())
    }

    @Test fun `reads the lineups and key events of an ESPN summary, home side first`() {
        val json = """{"rosters":[
          {"homeAway":"away","team":{"displayName":"Southby"},"formation":"4-4-2","roster":[{"athlete":{"displayName":"Bo Two","shortName":"B. Two"},"jersey":"9","position":{"abbreviation":"F"},"starter":true,"formationPlace":"11"},{"athlete":{"displayName":"Al One"},"jersey":"1","starter":true,"formationPlace":"1"},{"athlete":{"displayName":"Sub Man"},"starter":false}]},
          {"homeAway":"home","team":{"displayName":"Northby"},"formation":"4-3-3","roster":[{"athlete":{"displayName":"Cy Three"},"starter":true,"formationPlace":"1"}]}],
          "keyEvents":[{"clock":{"displayValue":"9'"},"type":{"text":"Goal"},"text":"Goal! Northby 1, Southby 0.","team":{"displayName":"Northby"},"scoringPlay":true,"participants":[{"athlete":{"displayName":"Cy Three"}}]}],
          "boxscore":{"teams":[{"homeAway":"away","statistics":[{"name":"possessionPct","displayValue":"40"}]},{"homeAway":"home","statistics":[{"name":"possessionPct","displayValue":"60"}]}]},
          "gameInfo":{"venue":{"fullName":"North Park"}}}"""
        val d = com.evcalex.testcard.core.sports.parseEspnSummary(json)
        assertEquals(listOf("Northby", "Southby"), d.lineups.map { it.team })
        assertEquals(listOf("Al One", "Bo Two"), d.lineups[1].starters.map { it.name })
        assertEquals(listOf("Sub Man"), d.lineups[1].bench.map { it.name })
        assertEquals("4-4-2", d.lineups[1].formation)
        assertTrue(d.keyEvents.single().scoring)
        assertEquals("North Park", d.venue)
        assertEquals(listOf("Cy Three"), d.keyEvents.single().players)
        assertEquals("60", d.stats.single().home)
        assertTrue(com.evcalex.testcard.core.sports.parseEspnSummary("{}").lineups.isEmpty())
    }

    @Test fun `a slot of a game played on an earlier day is a replay, never live`() {
        val now = 1_800_000_000_000L
        val slot = com.evcalex.testcard.core.sports.SportsEvent("k", "Northby v Southby", null, "Northby" to "Southby", now, listOf("c1"))
        val played = com.evcalex.testcard.core.sports.Fixture("epl", "Northby", "Southby", now - 2 * 86_400_000L, state = "post")
        val e = com.evcalex.testcard.core.sports.fileByFixtures(listOf(slot), listOf(played)).single()
        assertTrue(e.replay)
        assertEquals("epl", e.league)
        assertEquals(now, e.startsAt)
        assertTrue(com.evcalex.testcard.core.sports.liveNow(listOf(e), now).isEmpty())
        // Today's own game is not a replay.
        val today = com.evcalex.testcard.core.sports.Fixture("epl", "Northby", "Southby", now, state = "pre")
        assertFalse(com.evcalex.testcard.core.sports.fileByFixtures(listOf(slot), listOf(played, today)).single().replay)
        // An older meeting: Northby played someone else yesterday and plays no one now.
        val other = com.evcalex.testcard.core.sports.Fixture("epl", "Westby", "Northby", now - 86_400_000L, state = "post")
        assertTrue(com.evcalex.testcard.core.sports.fileByFixtures(listOf(slot), listOf(other)).single().replay)
    }

    @Test fun `slots the feed matches to the same game become one card with all their channels`() {
        val now = 1_800_000_000_000L
        val f = com.evcalex.testcard.core.sports.Fixture("serie-a", "Northby", "Southby", now, id = "77", state = "in")
        val a = com.evcalex.testcard.core.sports.SportsEvent("a", "Northby v Southby", null, "Northby" to "Southby", now, listOf("c1"))
        val b = com.evcalex.testcard.core.sports.SportsEvent("b", "Northby vs Southby", null, "Northby" to "Southby", now + 3_600_000L, listOf("c2"))
        val out = com.evcalex.testcard.core.sports.fileByFixtures(listOf(a, b), listOf(f))
        assertEquals(1, out.size, "same game, one card")
        assertEquals(listOf("c1", "c2"), out.single().channelIds)
    }

    @Test fun `following a team picks out its games, either side, and following again unfollows`() {
        fun game(key: String, a: String, b: String) = com.evcalex.testcard.core.sports.SportsEvent(key, "$a v $b", "eng.1", a to b, 0L, listOf("ch-$key"))
        val prefs = com.evcalex.testcard.core.sports.SportsPrefs().toggleTeam("Hull", null)
        assertEquals(listOf("1", "2"), listOf(game("1", "Hull", "Spurs"), game("2", "Leeds", "Hull"), game("3", "Leeds", "Wigan")).filter { prefs.followsAny(it) }.map { it.key })
        assertEquals(false, prefs.toggleTeam("Hull", null).follows("Hull"))
    }

    @Test fun `a slot of several games has no sides, and what follows a bar is not the team`() {
        val several = com.evcalex.testcard.core.sports.parseEventName("US| ESPN+ 12 : QUC vs SHU • JUS vs. NAU @ 7:00 PM ET")
        assertEquals(null, several?.sides)
        val barred = com.evcalex.testcard.core.sports.parseEventName("UK| Event 04 : Warrington Wolves vs Castleford Tigers | Rugby League @ 8:00 PM")
        assertEquals("Castleford Tigers", barred?.sides?.second)
    }

    @Test fun `one side alone files a replay only under its very name`() {
        val now = 1_800_000_000_000L
        val wolves = com.evcalex.testcard.core.sports.Fixture("championship", "Wolves", "Derby", now - 26 * 3_600_000L, id = "1", state = "post")
        val slot = com.evcalex.testcard.core.sports.SportsEvent("a", "Warrington Wolves v Castleford Tigers", null, "Warrington Wolves" to "Castleford Tigers", now, listOf("c1"))
        val out = com.evcalex.testcard.core.sports.fileByFixtures(listOf(slot), listOf(wolves)).single()
        assertEquals(null, out.league)
        assertEquals(false, out.replay)
    }

    @Test fun `the best channel to watch on is the sharpest picture, then the viewers country, backups last`() {
        val names = listOf("US| ESPN SD", "UK| Sky Sports Main Event HD", "US| ESPN FHD", "UK| Sky Sports Main Event FHD BACKUP")
        assertEquals("US| ESPN FHD", names.maxByOrNull { com.evcalex.testcard.core.sports.watchRank(it, "GB") })
        assertEquals("UK| Sky Sports Main Event HD", names.filter { "FHD" !in it }.maxByOrNull { com.evcalex.testcard.core.sports.watchRank(it, "GB") })
    }

    @Test fun `the summary's form, meetings and table are read`() {
        val json = """{"lastFiveGames":[{"team":{"displayName":"Hull City"},"events":[{"gameResult":"W","atVs":"vs","score":"2-0","opponent":{"abbreviation":"BHA"}}]}],
          "seasonseries":[{"type":"head-to-head","events":[{"date":"2017-05-21T14:00:00Z","statusType":{"state":"post"},"competitors":[
            {"homeAway":"home","score":"1","team":{"displayName":"Hull City"}},{"homeAway":"away","score":"7","team":{"displayName":"Tottenham Hotspur"}}]}]}],
          "standings":{"groups":[{"standings":{"entries":[{"team":"Hull City","logo":null,"stats":[{"name":"rank","displayValue":"11"},{"name":"points","displayValue":"21"},{"name":"gamesPlayed","displayValue":"14"},{"name":"pointDifferential","displayValue":"+5"}]}]}}]}}"""
        val d = com.evcalex.testcard.core.sports.parseEspnSummary(json)
        assertEquals("W", d.form.single().games.single().result)
        assertEquals("7", d.meetings.single().awayScore)
        assertEquals(11, d.table.single().rank)
        assertEquals("21", d.table.single().points)
    }
}
