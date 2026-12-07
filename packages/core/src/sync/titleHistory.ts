import type Database from "better-sqlite3";
import type { SyncFavourite, SyncProgress, SyncRecent } from "@testcard/sync-schema";

/**
 * Film and series favourites, recents and playback positions from the account (already this profile's, prefix off),
 * matched to this device's titles by `remote_key`. A row can arrive before this device has its title: a source still
 * importing, or an episode whose series has not been opened here yet (episodes are fetched when a series is opened).
 * Such a row waits in `pending_title_sync` and is applied once the title is here, rather than holding the pull cursor
 * back on it, which made every pull fetch the same rows again for as long as the title stayed away.
 */

export type TitleKind = "movie_favourite" | "movie_recent" | "series_favourite" | "series_recent" | "movie_progress" | "episode_progress";

type Entry =
  | { readonly kind: "movie_favourite" | "series_favourite"; readonly row: SyncFavourite }
  | { readonly kind: "movie_recent" | "series_recent"; readonly row: SyncRecent }
  | { readonly kind: "movie_progress" | "episode_progress"; readonly row: SyncProgress };

/** How long a row for a title this device does not have waits before it is let go. */
const PENDING_FOR_MS = 90 * 24 * 60 * 60 * 1000;

const TITLE_TABLE: Record<TitleKind, string> = {
  movie_favourite: "movies",
  movie_recent: "movies",
  movie_progress: "movies",
  series_favourite: "series",
  series_recent: "series",
  episode_progress: "episodes",
};

/** Changes whenever the titles do: a source added, removed or imported again, or a series' episodes fetched. */
function titleStamp(db: Database.Database): string {
  const row = db
    .prepare(
      `SELECT COUNT(*) AS n, COALESCE(MAX(last_refreshed_at), 0) AS at, COALESCE(SUM(LENGTH(id)), 0) AS ids,
         (SELECT COUNT(*) FROM movies) AS movies, (SELECT COUNT(*) FROM series) AS series, (SELECT COUNT(*) FROM episodes) AS episodes
       FROM sources`,
    )
    .get() as { n: number; at: number; ids: number; movies: number; series: number; episodes: number };
  return `${row.n}:${row.at}:${row.ids}:${row.movies}:${row.series}:${row.episodes}`;
}

/** Writes one row for a title that is here. Answers whether anything changed. */
function write(db: Database.Database, entry: Entry, id: string): boolean {
  switch (entry.kind) {
    case "movie_favourite":
    case "series_favourite": {
      const [table, column] = entry.kind === "movie_favourite" ? ["movie_favourites", "movie_id"] : ["series_favourites", "series_id"];
      return (
        db
          .prepare(
            `INSERT INTO ${table} (${column}, added_at, remote_key, updated_at) VALUES (?, ?, ?, ?)
             ON CONFLICT(${column}) DO UPDATE SET added_at = excluded.added_at, updated_at = excluded.updated_at
             WHERE excluded.updated_at > ${table}.updated_at`,
          )
          .run(id, entry.row.addedAt, entry.row.remoteKey, entry.row.updatedAt).changes > 0
      );
    }
    case "movie_recent":
    case "series_recent": {
      const [table, column] = entry.kind === "movie_recent" ? ["movie_recents", "movie_id"] : ["series_recents", "series_id"];
      return (
        db
          .prepare(
            `INSERT INTO ${table} (${column}, played_at, remote_key, updated_at) VALUES (?, ?, ?, ?)
             ON CONFLICT(${column}) DO UPDATE SET played_at = excluded.played_at, updated_at = excluded.updated_at
             WHERE excluded.updated_at > ${table}.updated_at`,
          )
          .run(id, entry.row.playedAt, entry.row.remoteKey, entry.row.updatedAt).changes > 0
      );
    }
    case "movie_progress":
    case "episode_progress": {
      const row = entry.row;
      return (
        db
          .prepare(
            `INSERT INTO playback_progress (item_type, item_id, position_secs, duration_secs, watched, updated_at, remote_key, deleted_at)
             VALUES (?, ?, ?, ?, ?, ?, ?, ?)
             ON CONFLICT(item_type, item_id) DO UPDATE SET
               position_secs = excluded.position_secs, duration_secs = excluded.duration_secs,
               watched = excluded.watched, updated_at = excluded.updated_at, deleted_at = excluded.deleted_at
             WHERE excluded.updated_at > playback_progress.updated_at`,
          )
          .run(row.itemType, id, row.positionSecs, row.durationSecs, row.watched ? 1 : 0, row.updatedAt, row.remoteKey, row.deletedAt).changes > 0
      );
    }
  }
}

/** A removed favourite or recent goes by its key alone: there is no title to look up for it. */
function removeByKey(db: Database.Database, kind: TitleKind, remoteKey: string): boolean {
  const table = { movie_favourite: "movie_favourites", movie_recent: "movie_recents", series_favourite: "series_favourites", series_recent: "series_recents" }[
    kind as "movie_favourite" | "movie_recent" | "series_favourite" | "series_recent"
  ];
  return db.prepare(`DELETE FROM ${table} WHERE remote_key = ?`).run(remoteKey).changes > 0;
}

export interface PulledTitleRows {
  readonly movieFavourites: readonly SyncFavourite[];
  readonly movieRecents: readonly SyncRecent[];
  readonly seriesFavourites: readonly SyncFavourite[];
  readonly seriesRecents: readonly SyncRecent[];
  readonly progress: readonly SyncProgress[];
}

/**
 * Applies pulled film and series rows, last write wins, together with any that were waiting for their title. Never
 * holds the pull cursor: a row whose title is not here waits instead. Answers whether anything changed here.
 */
export function applyTitleHistory(db: Database.Database, pulled: PulledTitleRows): boolean {
  const now = Date.now();
  db.prepare(`DELETE FROM pending_title_sync WHERE received_at < ?`).run(now - PENDING_FOR_MS);
  const incoming: Entry[] = [
    ...pulled.movieFavourites.map((row) => ({ kind: "movie_favourite" as const, row })),
    ...pulled.movieRecents.map((row) => ({ kind: "movie_recent" as const, row })),
    ...pulled.seriesFavourites.map((row) => ({ kind: "series_favourite" as const, row })),
    ...pulled.seriesRecents.map((row) => ({ kind: "series_recent" as const, row })),
    ...pulled.progress.map((row) => ({ kind: row.itemType === "movie" ? ("movie_progress" as const) : ("episode_progress" as const), row })),
  ];
  // Waiting rows can only match once the titles change, so they are looked at again only then.
  const stamp = titleStamp(db);
  const recheck = db.prepare(`SELECT value FROM schema_meta WHERE key = 'pending_title_stamp'`).get() as { value: string } | undefined;
  const waiting: Entry[] =
    recheck?.value === stamp
      ? []
      : (db.prepare(`SELECT kind, row FROM pending_title_sync`).all() as { kind: TitleKind; row: string }[]).map((entry) => ({ kind: entry.kind, row: JSON.parse(entry.row) }) as Entry);
  db.prepare(`INSERT OR REPLACE INTO schema_meta (key, value) VALUES ('pending_title_stamp', ?)`).run(stamp);
  if (incoming.length === 0 && waiting.length === 0) return false;

  let changed = false;
  const apply = db.transaction((entries: readonly Entry[], fromWaiting: boolean) => {
    for (const entry of entries) {
      const { kind, row } = entry;
      const isProgress = kind === "movie_progress" || kind === "episode_progress";
      // An older waiting copy of the same row is superseded by a newer one from the account, whatever happens to it.
      if (!fromWaiting) db.prepare(`DELETE FROM pending_title_sync WHERE kind = ? AND remote_key = ? AND updated_at <= ?`).run(kind, row.remoteKey, row.updatedAt);
      if (row.deletedAt !== null && !isProgress) {
        if (removeByKey(db, kind, row.remoteKey)) changed = true;
        continue;
      }
      const title = db.prepare(`SELECT id FROM ${TITLE_TABLE[kind]} WHERE remote_key = ?`).get(row.remoteKey) as { id: string } | undefined;
      if (title === undefined) {
        // Not here: a cleared position has nothing to clear; anything else waits for its title (a waiting row stays).
        if (row.deletedAt === null && !fromWaiting) {
          db.prepare(
            `INSERT INTO pending_title_sync (kind, remote_key, row, updated_at, received_at) VALUES (?, ?, ?, ?, ?)
             ON CONFLICT(kind, remote_key) DO UPDATE SET row = excluded.row, updated_at = excluded.updated_at, received_at = excluded.received_at
             WHERE excluded.updated_at > pending_title_sync.updated_at`,
          ).run(kind, row.remoteKey, JSON.stringify(row), row.updatedAt, now);
        }
        continue;
      }
      if (fromWaiting) db.prepare(`DELETE FROM pending_title_sync WHERE kind = ? AND remote_key = ?`).run(kind, row.remoteKey);
      if (write(db, entry, title.id)) changed = true;
    }
  });
  apply(waiting, true);
  apply(incoming, false);
  return changed;
}
