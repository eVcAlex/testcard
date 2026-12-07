package com.evcalex.testcard.core.sync

import androidx.sqlite.SQLiteConnection
import com.evcalex.testcard.core.db.atomic
import com.evcalex.testcard.core.db.changes
import com.evcalex.testcard.core.db.one
import com.evcalex.testcard.core.db.query
import com.evcalex.testcard.core.db.run
import com.evcalex.testcard.core.nowMs

/**
 * Film and series favourites, recents and playback positions from the account (already this profile's, prefix off),
 * matched to this device's titles by `remote_key` (`titleHistory.ts`). A row can arrive before this device has its
 * title: a source still importing, or an episode whose series has not been opened here yet. Such a row waits in
 * `pending_title_sync` and is applied once the title is here, rather than holding the pull cursor back on it, which made
 * every pull fetch the same rows again for as long as the title stayed away.
 */

/** How long a row for a title this device does not have waits before it is let go. */
private const val PENDING_FOR_MS = 90L * 24 * 60 * 60 * 1000

private sealed class TitleEntry(val kind: String, val remoteKey: String, val updatedAt: Long, val deletedAt: Long?) {
    abstract fun json(): String
    class Favourite(kind: String, val row: WireFavourite) : TitleEntry(kind, row.remoteKey, row.updatedAt, row.deletedAt) {
        override fun json() = wireJson.encodeToString(WireFavourite.serializer(), row)
    }
    class Recent(kind: String, val row: WireRecent) : TitleEntry(kind, row.remoteKey, row.updatedAt, row.deletedAt) {
        override fun json() = wireJson.encodeToString(WireRecent.serializer(), row)
    }
    class Progress(kind: String, val row: WireProgress) : TitleEntry(kind, row.remoteKey, row.updatedAt, row.deletedAt) {
        override fun json() = wireJson.encodeToString(WireProgress.serializer(), row)
    }
    val isProgress get() = this is Progress
    val titleTable get() = when (kind) {
        "movie_favourite", "movie_recent", "movie_progress" -> "movies"
        "series_favourite", "series_recent" -> "series"
        else -> "episodes"
    }
}

private fun decode(kind: String, json: String): TitleEntry = when (kind) {
    "movie_favourite", "series_favourite" -> TitleEntry.Favourite(kind, wireJson.decodeFromString(WireFavourite.serializer(), json))
    "movie_recent", "series_recent" -> TitleEntry.Recent(kind, wireJson.decodeFromString(WireRecent.serializer(), json))
    else -> TitleEntry.Progress(kind, wireJson.decodeFromString(WireProgress.serializer(), json))
}

/** Changes whenever the titles do: a source added, removed or imported again, or a series' episodes fetched. */
private fun SQLiteConnection.titleStamp(): String = one(
    """SELECT COUNT(*) AS n, COALESCE(MAX(last_refreshed_at), 0) AS at, COALESCE(SUM(LENGTH(id)), 0) AS ids,
         (SELECT COUNT(*) FROM movies) AS movies, (SELECT COUNT(*) FROM series) AS series, (SELECT COUNT(*) FROM episodes) AS episodes
       FROM sources""",
) { (0 until 6).map { i -> it.getLong(i) } }!!.joinToString(":")

/** Writes one row for a title that is here. Answers whether anything changed. */
private fun SQLiteConnection.write(entry: TitleEntry, id: String): Boolean {
    when (entry) {
        is TitleEntry.Favourite -> {
            val (table, column) = if (entry.kind == "movie_favourite") "movie_favourites" to "movie_id" else "series_favourites" to "series_id"
            run(
                """INSERT INTO $table ($column, added_at, remote_key, updated_at) VALUES (?, ?, ?, ?)
                   ON CONFLICT($column) DO UPDATE SET added_at = excluded.added_at, updated_at = excluded.updated_at
                   WHERE excluded.updated_at > $table.updated_at""",
                id, entry.row.addedAt, entry.row.remoteKey, entry.row.updatedAt,
            )
        }
        is TitleEntry.Recent -> {
            val (table, column) = if (entry.kind == "movie_recent") "movie_recents" to "movie_id" else "series_recents" to "series_id"
            run(
                """INSERT INTO $table ($column, played_at, remote_key, updated_at) VALUES (?, ?, ?, ?)
                   ON CONFLICT($column) DO UPDATE SET played_at = excluded.played_at, updated_at = excluded.updated_at
                   WHERE excluded.updated_at > $table.updated_at""",
                id, entry.row.playedAt, entry.row.remoteKey, entry.row.updatedAt,
            )
        }
        is TitleEntry.Progress -> {
            val row = entry.row
            run(
                """INSERT INTO playback_progress (item_type, item_id, position_secs, duration_secs, watched, updated_at, remote_key, deleted_at)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                   ON CONFLICT(item_type, item_id) DO UPDATE SET
                     position_secs = excluded.position_secs, duration_secs = excluded.duration_secs,
                     watched = excluded.watched, updated_at = excluded.updated_at, deleted_at = excluded.deleted_at
                   WHERE excluded.updated_at > playback_progress.updated_at""",
                row.itemType, id, row.positionSecs, row.durationSecs, if (row.watched) 1 else 0, row.updatedAt, row.remoteKey, row.deletedAt,
            )
        }
    }
    return changes() > 0
}

/** A removed favourite or recent goes by its key alone: there is no title to look up for it. */
private fun SQLiteConnection.removeByKey(kind: String, remoteKey: String): Boolean {
    val table = when (kind) {
        "movie_favourite" -> "movie_favourites"
        "movie_recent" -> "movie_recents"
        "series_favourite" -> "series_favourites"
        else -> "series_recents"
    }
    run("DELETE FROM $table WHERE remote_key = ?", remoteKey)
    return changes() > 0
}

/**
 * Applies pulled film and series rows, last write wins, together with any that were waiting for their title. Never
 * holds the pull cursor: a row whose title is not here waits instead. Answers whether anything changed here.
 */
fun SQLiteConnection.applyTitleHistory(
    movieFavourites: List<WireFavourite>,
    movieRecents: List<WireRecent>,
    seriesFavourites: List<WireFavourite>,
    seriesRecents: List<WireRecent>,
    progress: List<WireProgress>,
): Boolean {
    val now = nowMs()
    run("DELETE FROM pending_title_sync WHERE received_at < ?", now - PENDING_FOR_MS)
    val incoming = movieFavourites.map { TitleEntry.Favourite("movie_favourite", it) } +
        movieRecents.map { TitleEntry.Recent("movie_recent", it) } +
        seriesFavourites.map { TitleEntry.Favourite("series_favourite", it) } +
        seriesRecents.map { TitleEntry.Recent("series_recent", it) } +
        progress.map { TitleEntry.Progress(if (it.itemType == "movie") "movie_progress" else "episode_progress", it) }
    // Waiting rows can only match once the titles change, so they are looked at again only then.
    val stamp = titleStamp()
    val recheck = one("SELECT value FROM schema_meta WHERE key = 'pending_title_stamp'") { it.getText(0) }
    val waiting = if (recheck == stamp) emptyList() else query("SELECT kind, row FROM pending_title_sync") { decode(it.getText(0), it.getText(1)) }
    run("INSERT OR REPLACE INTO schema_meta (key, value) VALUES ('pending_title_stamp', ?)", stamp)
    if (incoming.isEmpty() && waiting.isEmpty()) return false

    var changed = false
    fun apply(entries: List<TitleEntry>, fromWaiting: Boolean) = atomic {
        for (entry in entries) {
            // An older waiting copy of the same row is superseded by a newer one from the account, whatever happens to it.
            if (!fromWaiting) run("DELETE FROM pending_title_sync WHERE kind = ? AND remote_key = ? AND updated_at <= ?", entry.kind, entry.remoteKey, entry.updatedAt)
            if (entry.deletedAt != null && !entry.isProgress) {
                if (removeByKey(entry.kind, entry.remoteKey)) changed = true
                continue
            }
            val id = one("SELECT id FROM ${entry.titleTable} WHERE remote_key = ?", entry.remoteKey) { it.getText(0) }
            if (id == null) {
                // Not here: a cleared position has nothing to clear; anything else waits for its title (a waiting row stays).
                if (entry.deletedAt == null && !fromWaiting) {
                    run(
                        """INSERT INTO pending_title_sync (kind, remote_key, row, updated_at, received_at) VALUES (?, ?, ?, ?, ?)
                           ON CONFLICT(kind, remote_key) DO UPDATE SET row = excluded.row, updated_at = excluded.updated_at, received_at = excluded.received_at
                           WHERE excluded.updated_at > pending_title_sync.updated_at""",
                        entry.kind, entry.remoteKey, entry.json(), entry.updatedAt, now,
                    )
                }
                continue
            }
            if (fromWaiting) run("DELETE FROM pending_title_sync WHERE kind = ? AND remote_key = ?", entry.kind, entry.remoteKey)
            if (write(entry, id)) changed = true
        }
    }
    apply(waiting, true)
    apply(incoming, false)
    return changed
}
