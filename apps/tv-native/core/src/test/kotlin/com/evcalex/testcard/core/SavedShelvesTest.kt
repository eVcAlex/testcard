package com.evcalex.testcard.core

import com.evcalex.testcard.core.db.HomeOptions
import com.evcalex.testcard.core.db.run
import com.evcalex.testcard.core.db.saveSeriesHome
import com.evcalex.testcard.core.db.savedSeriesHome
import com.evcalex.testcard.core.db.seriesHome
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The landing page's shelves saved by id, so a launch on the same catalogue does not rank it all again. */
class SavedShelvesTest {
    @Test
    fun readsBackTheSameRowsInTheSameOrderAndOnlyUnderTheSameStamp() = runBlocking {
        val db = tempDb()
        val built = db.write { c ->
            c.run("INSERT INTO sources (id, kind, name, base_url, created_at) VALUES ('a', 'xtream', 'a', 'http://x', 1)")
            c.run("INSERT INTO series_categories (id, source_id, provider_id, raw_name, genre, tags) VALUES ('a:1', 'a', '1', 'SERIES', NULL, ''), ('a:2', 'a', '2', 'KIDS', 'kids', '')")
            var n = 0
            fun add(category: String, name: String, genres: String?, rating: String?) {
                n += 1
                c.run(
                    "INSERT INTO series (id, source_id, category_id, provider_series_id, name, poster_url, rating, genres, first_seen_at, last_seen_at) VALUES (?, 'a', ?, ?, ?, 'http://p', ?, ?, 1, 1)",
                    "a:s$n", category, n.toString(), name, rating, genres,
                )
            }
            for (i in 1..5) add("a:1", "Crime Show $i", " crime drama ", "${i + 3}")
            for (i in 1..4) add("a:2", "Cartoon $i", " animation ", null)
            val shelves = c.seriesHome(HomeOptions(perShelf = 10, minTitles = 3))
            assertNull(c.savedSeriesHome(null, "one"))
            c.saveSeriesHome(null, "one", shelves)
            shelves
        }
        val back = db.read { it.savedSeriesHome(null, "one") }!!
        assertEquals(built.map { it.key }, back.map { it.key })
        assertEquals(built.map { it.label }, back.map { it.label })
        assertEquals(built.map { s -> s.items.map { it.id } }, back.map { s -> s.items.map { it.id } })
        assertEquals(built.flatMap { s -> s.items.map { it.name } }, back.flatMap { s -> s.items.map { it.name } })
        // Another catalogue, or the same one for one source only, is a miss.
        assertNull(db.read { it.savedSeriesHome(null, "two") })
        assertNull(db.read { it.savedSeriesHome("a", "one") })
    }
}
