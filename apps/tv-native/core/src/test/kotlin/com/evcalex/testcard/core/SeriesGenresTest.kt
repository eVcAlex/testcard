package com.evcalex.testcard.core

import com.evcalex.testcard.core.db.movieHome
import com.evcalex.testcard.core.db.run
import com.evcalex.testcard.core.db.seriesHome
import com.evcalex.testcard.core.normalise.titleGenres
import com.evcalex.testcard.core.xtream.XCategory
import com.evcalex.testcard.core.xtream.mapSeriesDto
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** `vod.test.ts` "reads its genres" and `homeQueries.test.ts` genre rows and top rows. */
class SeriesGenresTest {
    @Test
    fun readsASeriesGenresIntoTheKeysTheGenreRowsUse() {
        assertEquals(" crime drama ", titleGenres("Crime, Drama, Mystery"))
        assertEquals(" scifi action ", titleGenres("Sci-Fi &amp; Fantasy, Action &amp; Adventure"))
        assertEquals(" action ", titleGenres("War & Politics / Western"))
        assertEquals(" drama comedy ", titleGenres("Drame, Comédie"))
        assertEquals(" reality ", titleGenres("Talk, Reality"))
        assertEquals(" kids animation ", titleGenres("Kids | Family | Animation"))
        for (genre in listOf("", "Politics", "TV-Show", "null")) assertNull(titleGenres(genre), genre)
        val category = XCategory("a:20", "a", "20", "SERIES")
        val show = mapSeriesDto(Json.parseToJsonElement("""{"series_id":904,"name":"Show","genre":"Crime, Drama"}""").jsonObject, "a", category)
        assertEquals(" crime drama ", show.genres)
        assertNull(mapSeriesDto(Json.parseToJsonElement("""{"series_id":905,"name":"Show","genre":null}""").jsonObject, "a", category).genres)
    }

    @Test
    fun buildsGenreRowsFromEachSeriesOwnGenresWhenItsCategoryIsACatchAll() = runBlocking {
        val db = tempDb()
        val shelves = db.write { c ->
            c.run("INSERT INTO sources (id, kind, name, base_url, created_at) VALUES ('a', 'xtream', 'a', 'http://x', 1)")
            c.run("INSERT INTO series_categories (id, source_id, provider_id, raw_name, genre, tags) VALUES ('a:1', 'a', '1', 'SERIES', NULL, ''), ('a:2', 'a', '2', 'KIDS', 'kids', '')")
            var n = 0
            fun add(category: String, name: String, genres: String?) {
                n += 1
                c.run(
                    "INSERT INTO series (id, source_id, category_id, provider_series_id, name, poster_url, rating, genres, first_seen_at, last_seen_at) VALUES (?, 'a', ?, ?, ?, 'http://p', NULL, ?, 1, 1)",
                    "a:s$n", category, n.toString(), name, genres,
                )
            }
            for (i in 1..5) add("a:1", "Crime Show $i", " crime drama ")
            add("a:1", "Whodunnit", " crime ")
            for (i in 1..3) add("a:1", "Comedy Show $i", " comedy ")
            for (i in 1..2) add("a:1", "Plain Show $i", null)
            for (i in 1..4) add("a:2", "Cartoon $i", " animation ")
            c.seriesHome(com.evcalex.testcard.core.db.HomeOptions(perShelf = 10, minTitles = 3))
        }
        assertEquals(listOf("genre:crime", "genre:kids", "genre:comedy"), shelves.map { it.key })
        assertEquals("Crime & mystery", shelves[0].label)
        assertEquals(6, shelves[0].items.size)
        // Drama would repeat the crime row's shows, so it has nothing new to show.
        assertFalse(shelves.any { it.key == "genre:drama" })
    }

    @Test
    fun serviceRowsAreOnePerServiceAcrossEverySourceEachTitleOnce() = runBlocking {
        val db = tempDb()
        val (all, one) = db.write { c ->
            c.run("INSERT INTO sources (id, kind, name, base_url, created_at) VALUES ('a', 'xtream', 'a', 'http://x', 1), ('b', 'xtream', 'b', 'http://x', 1)")
            c.run(
                "INSERT INTO movie_categories (id, source_id, provider_id, raw_name, service, tags) VALUES " +
                    "('a:1', 'a', '1', 'NETFLIX', 'netflix', ''), ('b:1', 'b', '1', 'EN| NETFLIX MOVIES', 'netflix', ''), " +
                    "('b:2', 'b', '2', 'PRIME', 'prime', ''), ('b:3', 'b', '3', 'DAZN', 'dazn', '')",
            )
            var n = 0
            fun add(source: String, category: String, name: String) {
                n += 1
                c.run(
                    "INSERT INTO movies (id, source_id, category_id, provider_stream_id, name, poster_url, rating, first_seen_at, last_seen_at) VALUES (?, ?, ?, ?, ?, 'http://p', NULL, 1, 1)",
                    "$source:m$n", source, category, n.toString(), name,
                )
            }
            for (i in 1..3) add("a", "a:1", "Stream Film $i (2020)")
            for (i in 1..3) add("b", "b:1", "Stream Film $i (2020)") // the same films at the other provider
            for (i in 4..5) add("b", "b:1", "Stream Film $i (2020)")
            for (i in 1..4) add("b", "b:2", "Prime Film $i (2021)")
            for (i in 1..9) add("b", "b:3", "Match $i")
            c.movieHome(com.evcalex.testcard.core.db.HomeOptions(perShelf = 10, minTitles = 3)) to
                c.movieHome(com.evcalex.testcard.core.db.HomeOptions(perShelf = 10, minTitles = 3, sourceId = "a"))
        }
        assertEquals(listOf(Triple("service:netflix", "Netflix", 5), Triple("service:prime", "Prime Video", 4)), all.map { Triple(it.key, it.label, it.items.size) })
        // One source alone shows only its own titles.
        assertEquals(listOf("service:netflix" to 3), one.map { it.key to it.items.size })
    }

    @Test
    fun theTopRowsLeaveOutSportsEventsAndConcerts() = runBlocking {
        val db = tempDb()
        val shelves = db.write { c ->
            c.run("INSERT INTO sources (id, kind, name, base_url, created_at) VALUES ('a', 'xtream', 'a', 'http://x', 1)")
            c.run("INSERT INTO movie_categories (id, source_id, provider_id, raw_name, genre, tags) VALUES ('a:1', 'a', '1', 'SPORTS', 'sports', ''), ('a:2', 'a', '2', 'DRAMA', 'drama', '')")
            fun film(id: String, category: String, name: String, rating: String) = c.run(
                "INSERT INTO movies (id, source_id, category_id, provider_stream_id, name, poster_url, rating, first_seen_at, last_seen_at) VALUES (?, 'a', ?, ?, ?, 'http://p', ?, 1, 1)",
                id, category, id, name, rating,
            )
            for (i in 1..4) film("a:f$i", "a:1", "Fight Night $i", "9.5")
            for (i in 1..4) film("a:d$i", "a:2", "Drama Film $i", "7")
            c.movieHome(com.evcalex.testcard.core.db.HomeOptions(perShelf = 4, minTitles = 3))
        }
        assertEquals((1..4).map { "Drama Film $it" }, shelves.first { it.key == "top" }.items.map { it.name })
        assertEquals(4, shelves.first { it.key == "genre:sports" }.items.size)
    }
}
