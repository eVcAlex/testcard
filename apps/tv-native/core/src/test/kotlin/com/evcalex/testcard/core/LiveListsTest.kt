package com.evcalex.testcard.core

import com.evcalex.testcard.core.db.Db
import com.evcalex.testcard.core.db.HomeLiveList
import com.evcalex.testcard.core.db.LiveList
import com.evcalex.testcard.core.db.LiveTopic
import com.evcalex.testcard.core.db.browseLiveList
import com.evcalex.testcard.core.db.homeLiveLists
import com.evcalex.testcard.core.db.channelsByIds
import com.evcalex.testcard.core.db.listLiveLists
import com.evcalex.testcard.core.db.liveListId
import com.evcalex.testcard.core.db.liveScopeOf
import com.evcalex.testcard.core.db.parseLiveListId
import com.evcalex.testcard.core.db.run
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Live TV by country and subject, read out of the provider's group names (LiveLists.kt). */
class LiveListsTest {
    private fun scope(name: String, tags: String = "") = liveScopeOf(name, tags).let { it.country to it.topic }

    @Test fun `reads the country after a region tag, and the subject after the country`() {
        assertEquals("UK" to LiveTopic.Sports, scope("EU | UK SPORT"))
        assertEquals("UK" to LiveTopic.Entertainment, scope("EU | UK GENERAL "))
        assertEquals("UK" to LiveTopic.Entertainment, scope("EU | UK ENTERTAIMENT"))
        assertEquals("IE" to LiveTopic.Entertainment, scope("EU | IRELAND"))
        assertEquals("US" to LiveTopic.News, scope("AM | USA NEWS"))
        assertEquals("CA" to LiveTopic.Kids, scope("AM | CANADA KIDS"))
        assertEquals("UK" to LiveTopic.Sports, scope("UK| SPORT ᴴᴰ"))
    }

    @Test fun `tells channels from event feeds, and pay-per-view from both`() {
        assertEquals("US" to LiveTopic.Sports, scope("AM | USA ESPN"))
        assertEquals("US" to LiveTopic.Events, scope("AM | USA ESPN PLUS"))
        assertEquals("US" to LiveTopic.Events, scope("AM | USA NHL"))
        assertEquals("US" to LiveTopic.Events, scope("AM | USA MAX PPV"))
        assertEquals("UK" to LiveTopic.Events, scope("EU | UK FOOTBALL EVENTS"))
        assertEquals("CA" to LiveTopic.Sports, scope("AM | CANADA SPORTS/EVENTS"))
        assertEquals(null to LiveTopic.Events, scope("VIP | UFC PPV"))
        assertEquals(null to LiveTopic.Events, scope("VIP | F1 and MotoGP"))
        assertEquals("UK" to LiveTopic.Events, scope("UK| DARTS", "ppv"))
    }

    @Test fun `knows networks, services and the rest`() {
        assertEquals("US" to LiveTopic.Local, scope("AM | USA NBC"))
        assertEquals("US" to LiveTopic.Local, scope("AM | USA METV & ION"))
        assertEquals("US" to LiveTopic.Sports, scope("AM | USA NBC SPORT"))
        assertEquals("US" to LiveTopic.Streaming, scope("AM | USA HBO MAX"))
        assertEquals("US" to LiveTopic.Movies, scope("AM | USA CINEMANIA"))
        assertEquals("US" to LiveTopic.Spanish, scope("AM | USA TELEMUNDO"))
        assertEquals("US" to LiveTopic.AlwaysOn, scope("AM | USA 24/7 ON-DEMAND"))
        assertEquals(null to LiveTopic.AlwaysOn, scope("24/7 | ENGLISH"))
        assertEquals(null to LiveTopic.Holiday, scope("VIP | CHRISTMAS"))
        assertEquals("UK" to LiveTopic.International, scope("EU | UK INDIA CHANNELS"))
        assertEquals("US" to LiveTopic.Kids, scope("AM | USA KIDS&FAMLIY"))
    }

    @Test fun `an account notice is no list, and a word inside another is no country`() {
        assertNull(liveScopeOf("Accout Information").topic)
        assertNull(liveScopeOf("AT&T SPORTSNET").country)
        assertNull(liveScopeOf("ITV").country)
    }

    @Test fun `ids read back`() {
        val ref = parseLiveListId(liveListId("UK", LiveTopic.Sports, "s1"))!!
        assertEquals(Triple("UK", LiveTopic.Sports, "s1"), Triple(ref.country, ref.topic, ref.sourceId))
        assertNull(parseLiveListId(liveListId(null, LiveTopic.Events))!!.country)
        assertNull(parseLiveListId("tidy:x"))
    }

    private fun seeded(): Db = runBlocking {
        val db = tempDb()
        db.write { c ->
            c.run("INSERT INTO sources (id, kind, name, base_url, created_at, epg_optimise) VALUES ('s', 'xtream', 's', 'http://x', 1, 1)")
            var n = 0
            fun group(name: String, vararg channels: String) {
                n += 1
                c.run("INSERT INTO categories (id, source_id, provider_id, raw_name, tags) VALUES (?, 's', ?, ?, '')", "s:$n", "$n", name)
                for (channel in channels) c.run(
                    "INSERT INTO channels (id, source_id, category_id, normalised_name, raw_name, first_seen_at, last_seen_at) VALUES (?, 's', ?, ?, ?, 1, 1)",
                    "s:$n:$channel", "s:$n", channel, channel,
                )
            }
            group("Accout Information", "Expires soon")
            group("AM | USA NEWS", "CNN", "Fox News")
            group("EU | UK GENERAL", "BBC One", "BBC Two", "ITV1")
            group("EU | UK SPORT", "Sky Sports Main Event", "Sky Sports F1")
            group("EU | UK ENTERTAINMENT", "BBC One HD", "Dave", "Gold")
            group("EU | UK SPORT 50 FPS", "Sky Sports Main Event 50FPS", "##### DIVIDER #####")
        }
        db
    }

    @Test fun `lists a country's subjects, the viewer's country first, gathering groups that mean the same`() {
        val db = seeded()
        val lists = runBlocking { db.read { it.listLiveLists(preferred = "GB") } }
        assertEquals(listOf("UK" to LiveTopic.Entertainment, "UK" to LiveTopic.Sports, "US" to LiveTopic.News), lists.map { it.country to it.topic })
        assertEquals(listOf(6, 3, 2), lists.map { it.count })
        val us = runBlocking { db.read { it.listLiveLists(preferred = "US") } }
        assertEquals("US", us.first().country)
    }

    @Test fun `keeps the provider's order, with a station's copies beside it`() {
        val db = seeded()
        val names = runBlocking { db.read { c -> c.browseLiveList(liveListId("UK", LiveTopic.Entertainment)).map { it.normalisedName } } }
        assertEquals(listOf("BBC One", "BBC One HD", "BBC Two", "ITV1", "Dave", "Gold"), names)
    }

    @Test fun `a source not tidied keeps its provider's categories only`() {
        val db = seeded()
        runBlocking { db.write { it.run("UPDATE sources SET epg_optimise = 0") } }
        assertEquals(emptyList<LiveList>(), runBlocking { db.read { it.listLiveLists(preferred = "GB") } })
        assertEquals(emptyList<HomeLiveList>(), runBlocking { db.read { it.homeLiveLists(preferred = "GB") } })
        assertEquals(0, runBlocking { db.read { c -> c.browseLiveList(liveListId("UK", LiveTopic.Entertainment)).size } })
    }

    @Test fun `Home's on-now rows are the viewer's country, each station once`() {
        val db = seeded()
        val rows = runBlocking { db.read { it.homeLiveLists(preferred = "GB") } }
        assertEquals(listOf(LiveTopic.Entertainment, LiveTopic.Sports), rows.map { it.list.topic })
        val names = runBlocking { db.read { c -> c.channelsByIds(rows[0].channelIds).map { it.normalisedName } } }
        assertEquals(listOf("BBC One", "BBC Two", "ITV1", "Dave", "Gold"), names)
        // The US has news, but it is not the viewer's country.
        val us = runBlocking { db.read { it.homeLiveLists(preferred = "US") } }
        assertEquals(listOf("US" to LiveTopic.News), us.map { it.list.country to it.list.topic })
    }
}
