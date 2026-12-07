package com.evcalex.testcard.core

import com.evcalex.testcard.core.db.query
import com.evcalex.testcard.core.db.run
import com.evcalex.testcard.core.sync.PullResponse
import com.evcalex.testcard.core.sync.RemoteApply
import com.evcalex.testcard.core.sync.WireFavourite
import com.evcalex.testcard.core.sync.WireProgress
import com.evcalex.testcard.core.sync.WireRecent
import com.evcalex.testcard.core.sync.applyRemoteChanges
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Whether a pull changed anything here. The server sends a device's own pushes back on the next pull: that may not
 * count as a change, or every screen re-reads and the guides are looked at again once a minute for good.
 */
class RemoteApplyTest {
    private val key = ByteArray(32)

    private fun withMovie(block: (com.evcalex.testcard.core.db.Db) -> Unit) {
        val db = tempDb()
        runBlocking {
            db.write {
                it.run("INSERT INTO sources (id, kind, name, base_url, created_at, remote_key) VALUES ('s', 'xtream', 'S', 'http://x', 0, 'sk')")
                it.run("INSERT INTO movie_categories (id, source_id, provider_id, raw_name) VALUES ('c', 's', '1', 'Films')")
                it.run("INSERT INTO movies (id, source_id, category_id, provider_stream_id, name, first_seen_at, last_seen_at, remote_key) VALUES ('m', 's', 'c', '9', 'A Film', 0, 0, 'mk')")
            }
        }
        block(db)
    }

    private fun apply(db: com.evcalex.testcard.core.db.Db, pull: PullResponse): RemoteApply = runBlocking {
        db.write { it.applyRemoteChanges(pull, key, { _, _, _, _ -> false }, { _, _ -> false }) }
    }

    @Test fun `a favourite this device pushed, coming back, is no change`() = withMovie { db ->
        val pull = PullResponse(movieFavourites = listOf(WireFavourite("mk", updatedAt = 100, addedAt = 100)), serverCursor = 100)
        assertTrue(apply(db, pull).changed, "first time it is new here")
        assertFalse(apply(db, pull).changed, "the same row again changes nothing")
    }

    @Test fun `progress already here is no change, newer progress is`() = withMovie { db ->
        val first = PullResponse(progress = listOf(WireProgress("mk", updatedAt = 100, itemType = "movie", positionSecs = 60, durationSecs = 600, watched = false)), serverCursor = 100)
        assertTrue(apply(db, first).changed)
        assertFalse(apply(db, first).changed)
        val newer = PullResponse(progress = listOf(WireProgress("mk", updatedAt = 200, itemType = "movie", positionSecs = 90, durationSecs = 600, watched = false)), serverCursor = 200)
        assertTrue(apply(db, newer).changed)
    }

    @Test fun `a title not here waits, and is no change`() = withMovie { db ->
        val pull = PullResponse(
            movieRecents = listOf(WireRecent("not-here", updatedAt = 50, playedAt = 50)),
            channelRecents = listOf(WireRecent("no-such-channel", updatedAt = 60, playedAt = 60)),
            serverCursor = 60,
        )
        repeat(3) { assertFalse(apply(db, pull).changed) }
        val waiting = runBlocking { db.read { it.query("SELECT kind, remote_key FROM pending_title_sync") { r -> r.getText(0) to r.getText(1) } } }
        assertEquals(listOf("movie_recent" to "not-here"), waiting)
    }

    @Test fun `removing a favourite that is here is a change, removing it again is not`() = withMovie { db ->
        apply(db, PullResponse(movieFavourites = listOf(WireFavourite("mk", updatedAt = 100, addedAt = 100)), serverCursor = 100))
        val removal = PullResponse(movieFavourites = listOf(WireFavourite("mk", updatedAt = 200, deletedAt = 200, addedAt = 100)), serverCursor = 200)
        assertTrue(apply(db, removal).changed)
        assertFalse(apply(db, removal).changed)
    }

    @Test fun `an empty pull is no change`() = withMovie { db ->
        assertFalse(apply(db, PullResponse(serverCursor = 0)).changed)
    }
}
