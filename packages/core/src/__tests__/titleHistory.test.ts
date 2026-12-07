import { describe, expect, it } from "vitest";
import Database from "better-sqlite3";
import { migrateDatabase } from "../db/migrateDatabase.js";
import { applyTitleHistory, type PulledTitleRows } from "../sync/titleHistory.js";

function seed() {
  const db = migrateDatabase(new Database(":memory:"));
  db.prepare("INSERT INTO sources (id, kind, name, base_url, created_at, remote_key) VALUES ('s1', 'xtream', 'One', 'http://x', 1, 'key-s1')").run();
  db.prepare("INSERT INTO movie_categories (id, source_id, provider_id, raw_name) VALUES ('s1:mc', 's1', '1', 'Films')").run();
  db.prepare("INSERT INTO series_categories (id, source_id, provider_id, raw_name) VALUES ('s1:sc', 's1', '1', 'Shows')").run();
  db.prepare("INSERT INTO series (id, source_id, category_id, provider_series_id, name, first_seen_at, last_seen_at, remote_key) VALUES ('sr1', 's1', 's1:sc', '1', 'Show', 1, 1, 'sk1')").run();
  return db;
}

const none: PulledTitleRows = { movieFavourites: [], movieRecents: [], seriesFavourites: [], seriesRecents: [], progress: [] };
const favourite = (remoteKey: string, updatedAt: number, deletedAt: number | null = null) => ({ remoteKey, addedAt: updatedAt, updatedAt, deletedAt });
const position = (remoteKey: string, updatedAt: number, itemType: "movie" | "episode" = "episode") => ({ remoteKey, itemType, positionSecs: 60, durationSecs: 600, watched: false, updatedAt, deletedAt: null });
const waiting = (db: Database.Database) => db.prepare("SELECT kind, remote_key AS remoteKey, updated_at AS updatedAt FROM pending_title_sync ORDER BY kind").all();

function addMovie(db: Database.Database) {
  db.prepare("INSERT INTO movies (id, source_id, category_id, provider_stream_id, name, first_seen_at, last_seen_at, remote_key) VALUES ('m1', 's1', 's1:mc', '1', 'Film', 1, 1, 'mk1')").run();
}

function addEpisode(db: Database.Database) {
  db.prepare("INSERT INTO seasons (id, series_id, season_number) VALUES ('se1', 'sr1', 1)").run();
  db.prepare("INSERT INTO episodes (id, season_id, series_id, provider_episode_id, episode_number, name, remote_key) VALUES ('e1', 'se1', 'sr1', '9', 1, 'Pilot', 'ek1')").run();
}

describe("applyTitleHistory", () => {
  it("applies a row whose title is here, and says so", () => {
    const db = seed();
    expect(applyTitleHistory(db, { ...none, seriesFavourites: [favourite("sk1", 5)] })).toBe(true);
    expect(db.prepare("SELECT series_id AS id FROM series_favourites").all()).toEqual([{ id: "sr1" }]);
    // The same row again (this device's own push coming back) changes nothing.
    expect(applyTitleHistory(db, { ...none, seriesFavourites: [favourite("sk1", 5)] })).toBe(false);
  });

  it("keeps a row for a title that is not here, and applies it once the title arrives", () => {
    const db = seed();
    expect(applyTitleHistory(db, { ...none, movieFavourites: [favourite("mk1", 5)] })).toBe(false);
    expect(waiting(db)).toEqual([{ kind: "movie_favourite", remoteKey: "mk1", updatedAt: 5 }]);
    addMovie(db);
    expect(applyTitleHistory(db, none)).toBe(true);
    expect(db.prepare("SELECT movie_id AS id, added_at AS addedAt FROM movie_favourites").all()).toEqual([{ id: "m1", addedAt: 5 }]);
    expect(waiting(db)).toEqual([]);
  });

  it("waits for an episode until its series is opened and its episodes fetched", () => {
    const db = seed();
    applyTitleHistory(db, { ...none, progress: [position("ek1", 5)] });
    expect(waiting(db)).toEqual([{ kind: "episode_progress", remoteKey: "ek1", updatedAt: 5 }]);
    // Nothing about the titles changed: the waiting row is not looked at again.
    applyTitleHistory(db, none);
    expect(waiting(db)).toHaveLength(1);
    addEpisode(db);
    applyTitleHistory(db, none);
    expect(db.prepare("SELECT item_id AS id, position_secs AS at FROM playback_progress").all()).toEqual([{ id: "e1", at: 60 }]);
    expect(waiting(db)).toEqual([]);
  });

  it("keeps the newest waiting copy of a row", () => {
    const db = seed();
    applyTitleHistory(db, { ...none, progress: [position("ek1", 9)] });
    applyTitleHistory(db, { ...none, progress: [position("ek1", 5)] });
    expect(waiting(db)).toEqual([{ kind: "episode_progress", remoteKey: "ek1", updatedAt: 9 }]);
    applyTitleHistory(db, { ...none, progress: [position("ek1", 12)] });
    expect(waiting(db)).toEqual([{ kind: "episode_progress", remoteKey: "ek1", updatedAt: 12 }]);
  });

  it("drops a waiting row when the account removes it", () => {
    const db = seed();
    applyTitleHistory(db, { ...none, movieFavourites: [favourite("mk1", 5)] });
    applyTitleHistory(db, { ...none, movieFavourites: [favourite("mk1", 8, 8)] });
    expect(waiting(db)).toEqual([]);
    addMovie(db);
    applyTitleHistory(db, none);
    expect(db.prepare("SELECT COUNT(*) AS n FROM movie_favourites").get()).toEqual({ n: 0 });
  });

  it("tells a film's position from an episode's with the same key", () => {
    const db = seed();
    applyTitleHistory(db, { ...none, progress: [position("same", 5, "movie"), position("same", 6, "episode")] });
    expect(waiting(db)).toEqual([
      { kind: "episode_progress", remoteKey: "same", updatedAt: 6 },
      { kind: "movie_progress", remoteKey: "same", updatedAt: 5 },
    ]);
  });

  it("lets a row go after 90 days without its title", () => {
    const db = seed();
    applyTitleHistory(db, { ...none, movieFavourites: [favourite("mk1", 5)] });
    db.prepare("UPDATE pending_title_sync SET received_at = ?").run(Date.now() - 91 * 24 * 60 * 60 * 1000);
    applyTitleHistory(db, none);
    expect(waiting(db)).toEqual([]);
  });
});
