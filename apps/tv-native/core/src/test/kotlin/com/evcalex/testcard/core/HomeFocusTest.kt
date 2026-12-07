package com.evcalex.testcard.core

import com.evcalex.testcard.core.db.HomeFocus
import com.evcalex.testcard.core.db.readHomeFocus
import com.evcalex.testcard.core.db.resolveHomeFocus
import com.evcalex.testcard.core.db.run
import com.evcalex.testcard.core.db.writeHomeFocus
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** What Home leads with (HomeFocus.kt). */
class HomeFocusTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 100 * day

    @Test fun `a choice is kept, and Automatic is the default`() = runBlocking {
        val db = tempDb()
        assertEquals(HomeFocus.Auto, db.read { it.readHomeFocus() })
        db.write { it.writeHomeFocus(HomeFocus.Watch) }
        assertEquals(HomeFocus.Watch, db.read { it.readHomeFocus() })
        assertEquals(HomeFocus.Watch, db.read { it.resolveHomeFocus(now = now) })
        db.write { it.writeHomeFocus(HomeFocus.Auto) }
        assertEquals(HomeFocus.Auto, db.read { it.readHomeFocus() })
        assertEquals(HomeFocus.Auto, HomeFocus.of("nonsense"))
    }

    @Test fun `Automatic follows what was watched lately, live TV when even`() = runBlocking {
        val db = tempDb()
        // A new profile: live TV.
        assertEquals(HomeFocus.Live, db.read { it.resolveHomeFocus(now = now) })
        db.write { c ->
            c.run("INSERT INTO movie_recents (movie_id, played_at) VALUES ('m1', ?), ('m2', ?)", now - day, now - 2 * day)
            c.run("INSERT INTO series_recents (series_id, played_at) VALUES ('s1', ?)", now - day)
            c.run("INSERT INTO recents (channel_id, played_at) VALUES ('c1', ?), ('c2', ?)", now - day, now - 3 * day)
            // Long ago: not counted.
            c.run("INSERT INTO recents (channel_id, played_at) VALUES ('c3', ?), ('c4', ?)", now - 30 * day, now - 40 * day)
        }
        assertEquals(HomeFocus.Watch, db.read { it.resolveHomeFocus(now = now) })
        db.write { it.run("INSERT INTO recents (channel_id, played_at) VALUES ('c5', ?)", now - day) }
        assertEquals(HomeFocus.Live, db.read { it.resolveHomeFocus(now = now) })
        assertEquals(HomeFocus.Watch, db.read { it.resolveHomeFocus(HomeFocus.Watch, now) })
    }
}
