package com.evcalex.testcard.tv

import com.evcalex.testcard.core.sports.Fixture
import com.evcalex.testcard.core.sports.ServiceZones
import com.evcalex.testcard.core.sports.SportsEvent
import com.evcalex.testcard.core.sports.buildSportsEvents
import com.evcalex.testcard.core.sports.eventSlots
import com.evcalex.testcard.core.sports.fetchEspnFixtures
import com.evcalex.testcard.core.sports.fileByFixtures
import com.evcalex.testcard.core.sports.isInPlay
import com.evcalex.testcard.core.sports.refreshInPlay
import com.evcalex.testcard.core.sports.learnServiceZones
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The games on the viewer's event channels, for the Sports tab and for reminding the viewer of their teams' games: the channel
 * names read into games, ESPN's fixtures (today and two days on, fetched again after ten minutes, the games being played every half
 * minute; the three days before, once) to
 * set each service's time zone, file games under their competition, bring crests and lineups, and find replays.
 */
class SportsData(private val app: AppController) {
    private val lock = Mutex()
    private var fixtures: List<Fixture>? = null
    private var fixturesAt = 0L
    private var past: List<Fixture>? = null
    private var liveAt = 0L

    /** Whether a game the tab shows is being played or about to start: the tab then asks again every half minute. */
    var inPlay = false
        private set

    /** The games from the channel names alone: quick, for the page's first paint before ESPN answers. */
    suspend fun fromNames(sourceId: String?, now: Long): List<SportsEvent> {
        val slots = withContext(Dispatchers.IO) { app.db.read { it.eventSlots(sourceId) } }
        return withContext(Dispatchers.Default) { buildSportsEvents(slots, ServiceZones(), now) }
    }

    /** Whether ESPN's fixtures have been fetched yet (the first [events] waits for them). */
    val hasFixtures: Boolean get() = fixtures != null

    suspend fun events(sourceId: String?, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<SportsEvent> {
        val slots = withContext(Dispatchers.IO) { app.db.read { it.eventSlots(sourceId) } }
        val (current, before) = lock.withLock {
            val today = LocalDate.ofInstant(Instant.ofEpochMilli(now), zone)
            if (fixtures == null || now - fixturesAt > 10 * 60_000L) {
                fixtures = withContext(Dispatchers.IO) { runCatching { fetchEspnFixtures(app.http, (0..2).map { today.plusDays(it.toLong()) }) }.getOrDefault(emptyList()) }
                fixturesAt = now
                liveAt = now
            } else if (now - liveAt >= 25_000L && fixtures.orEmpty().any { isInPlay(it, now) }) {
                fixtures = withContext(Dispatchers.IO) { runCatching { refreshInPlay(app.http, fixtures.orEmpty(), now, today) }.getOrDefault(fixtures.orEmpty()) }
                liveAt = now
            }
            inPlay = fixtures.orEmpty().any { isInPlay(it, now) }
            if (past == null) past = withContext(Dispatchers.IO) { runCatching { fetchEspnFixtures(app.http, (1..3).map { today.minusDays(it.toLong()) }) }.getOrDefault(emptyList()) }
            fixtures.orEmpty() to past.orEmpty()
        }
        return withContext(Dispatchers.Default) { fileByFixtures(buildSportsEvents(slots, learnServiceZones(slots.map { it.name }, current), now), current + before) }
    }
}
