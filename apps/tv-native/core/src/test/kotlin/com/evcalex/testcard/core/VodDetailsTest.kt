package com.evcalex.testcard.core

import com.evcalex.testcard.core.db.getMovieBackdrop
import com.evcalex.testcard.core.db.listMoreLikeMovie
import com.evcalex.testcard.core.db.listMoreLikeSeries
import com.evcalex.testcard.core.db.run
import com.evcalex.testcard.core.xtream.backdropOf
import com.evcalex.testcard.core.xtream.mapVodDetails
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** `vod.test.ts` `mapVodDetailsDto`: the film's wide art. */
class VodDetailsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun takesTheFirstWebAddressOfABackdropList() {
        val details = mapVodDetails(json("""{"info":{"plot":"A plot","duration_secs":"5400","backdrop_path":["","https://img/wide.jpg","https://img/other.jpg"]}}"""))
        assertEquals("A plot", details.plot)
        assertEquals(5400.0, details.durationSecs)
        assertEquals("https://img/wide.jpg", details.backdropUrl)
    }

    @Test
    fun takesASingleAddressAndLeavesOutWhatIsNotOne() {
        assertEquals("http://img/one.jpg", mapVodDetails(json("""{"info":{"backdrop_path":" http://img/one.jpg "}}""")).backdropUrl)
        assertEquals("https://image.tmdb.org/t/p/w1280/abc123.jpg", backdropOf(json("""{"a":"/abc123.jpg"}""")["a"]))
        val bad = json("""{"a":["","/x/../y"],"b":[],"c":null,"d":[42,"ftp://x"]}""")
        for (key in listOf("a", "b", "c", "d")) assertNull(backdropOf(bad[key]), key)
        assertNull(backdropOf(null))
        assertNull(mapVodDetails(json("""{"info":{}}""")).backdropUrl)
    }

    @Test
    fun moreLikeAFilmIsItsShelfWithoutItself() = kotlinx.coroutines.runBlocking {
        val db = tempDb()
        db.write { c ->
            c.run("INSERT INTO sources (id, kind, name, base_url, created_at) VALUES ('s', 'xtream', 's', 'http://x', 1)")
            c.run("INSERT INTO movie_categories (id, source_id, provider_id, raw_name, tags) VALUES ('s:1', 's', '1', 'Action', ''), ('s:2', 's', '2', 'Drama', '')")
            fun film(id: String, cat: String, name: String, poster: String?, rating: String?) = c.run(
                "INSERT INTO movies (id, source_id, category_id, provider_stream_id, name, poster_url, rating, first_seen_at, last_seen_at) VALUES (?, 's', ?, ?, ?, ?, ?, 0, 0)",
                id, cat, id, name, poster, rating,
            )
            film("s:a", "s:1", "Heat (1995)", "http://p", "8")
            film("s:b", "s:1", "Heat (1995)", "http://p", "9") // another copy of the same film
            film("s:c", "s:1", "Ronin (1998)", null, "9") // no poster: last
            film("s:d", "s:1", "Collateral (2004)", "http://p", "7")
            film("s:e", "s:1", "Thief (1981)", "http://p", "8.5")
            film("s:f", "s:2", "Other (2000)", "http://p", "9")
        }
        val ids = db.read { it.listMoreLikeMovie("s:a") }.map { it.id }
        assertEquals(listOf("s:e", "s:d", "s:c"), ids)
        assertEquals(null, db.read { it.getMovieBackdrop("s:a") })
    }

    @Test
    fun moreLikeASeriesIsItsShelfWithoutItself() = kotlinx.coroutines.runBlocking {
        val db = tempDb()
        db.write { c ->
            c.run("INSERT INTO sources (id, kind, name, base_url, created_at) VALUES ('s', 'xtream', 's', 'http://x', 1)")
            c.run("INSERT INTO series_categories (id, source_id, provider_id, raw_name, tags) VALUES ('s:1', 's', '1', 'Crime', ''), ('s:2', 's', '2', 'Comedy', '')")
            fun show(id: String, cat: String, name: String, poster: String?, rating: String?) = c.run(
                "INSERT INTO series (id, source_id, category_id, provider_series_id, name, poster_url, rating, first_seen_at, last_seen_at) VALUES (?, 's', ?, ?, ?, ?, ?, 0, 0)",
                id, cat, id, name, poster, rating,
            )
            show("s:a", "s:1", "The Wire (2002)", "http://p", "9")
            show("s:b", "s:1", "The Wire (2002)", "http://p", "9") // another copy of the same show
            show("s:c", "s:1", "Luther (2010)", null, "9") // no poster: last
            show("s:d", "s:1", "Fargo (2014)", "http://p", "8.9")
            show("s:e", "s:1", "Narcos (2015)", "http://p", "6")
            show("s:f", "s:2", "Other (2000)", "http://p", "9")
            show("s:g", "s:1", "Punirunes", "http://p", "5") // a show without a year, listed twice: shown once
            show("s:h", "s:1", "Punirunes", "http://p", "5")
        }
        assertEquals(listOf("s:d", "s:e", "s:g", "s:c"), db.read { it.listMoreLikeSeries("s:a") }.map { it.id })
        assertEquals(emptyList<String>(), db.read { it.listMoreLikeSeries("missing") }.map { it.id })
    }
}
