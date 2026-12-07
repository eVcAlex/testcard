import { describe, expect, it } from "vitest";
import Database from "better-sqlite3";
import { migrateDatabase } from "../db/migrateDatabase.js";
import { movieHome, seriesHome, titleKey } from "../db/homeQueries.js";

function seed() {
  const db = migrateDatabase(new Database(":memory:"));
  const now = Date.now();
  for (const id of ["a", "b"]) db.prepare("INSERT INTO sources (id, kind, name, base_url, created_at) VALUES (?, 'xtream', ?, 'http://x', ?)").run(id, id, now);
  const category = db.prepare("INSERT INTO movie_categories (id, source_id, provider_id, raw_name, genre, tags) VALUES (?, ?, ?, ?, ?, ?)");
  category.run("a:1", "a", "1", "ACTION", "action", "");
  category.run("a:2", "a", "2", "COMEDY", "comedy", "");
  category.run("a:3", "a", "3", "XXX", "action", "adult");
  category.run("b:1", "b", "1", "DRAMA", "drama", "");
  category.run("a:4", "a", "4", "ASIA MOVIES (MULTI-SUBS)", null, "");
  category.run("a:5", "a", "5", "FR - COMEDIE", "comedy", "");
  db.prepare("UPDATE movie_categories SET language = 'fr' WHERE id = 'a:5'").run();
  db.prepare("UPDATE movie_categories SET language = 'en' WHERE id = 'a:2'").run();
  const movie = db.prepare("INSERT INTO movies (id, source_id, category_id, provider_stream_id, name, poster_url, rating, first_seen_at, last_seen_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)");
  let n = 0;
  const add = (source: string, cat: string, name: string, poster: string | null, rating: string | null, seenAt = now) => {
    n += 1;
    movie.run(`${source}:m${n}`, source, cat, String(n), name, poster, rating, seenAt, seenAt);
  };
  for (let i = 1; i <= 10; i += 1) add("a", "a:1", `Action Film ${i} (2020)`, "http://p", String(5 + i / 5), now + i);
  for (let i = 1; i <= 10; i += 1) add("a", "a:2", `Comedy Film ${i}`, "http://p", null, now + 100 + i);
  add("a", "a:1", "4K-TOP - Action Film 10 (2020)", "http://p", "9.8"); // same film in another quality
  add("a", "a:1", "No Poster", null, "9.5");
  for (let i = 1; i <= 8; i += 1) add("a", "a:3", `Adult ${i}`, "http://p", "9");
  for (let i = 1; i <= 8; i += 1) add("b", "b:1", `Drama Film ${i}`, "http://p", "7");
  for (let i = 1; i <= 8; i += 1) add("a", "a:4", `Asian Film ${i}`, "http://p", "8.5");
  for (let i = 1; i <= 8; i += 1) add("a", "a:5", `Film Francais ${i}`, "http://p", "8.4");
  add("a", "a:2", "Single Vote Wonder", "http://p", "10");
  for (let i = 1; i <= 4; i += 1) add("b", "b:1", `Fresh Film ${i} (2026)`, "http://p", String(6 + i / 2), now - 1000);
  for (let i = 1; i <= 4; i += 1) add("b", "b:1", `Last Year Film ${i} (2025)`, "http://p", String(9 - i / 4), now + 5000);
  add("b", "b:1", "Classic (2001)", "http://p", "9.5");
  return db;
}

describe("titleKey", () => {
  it("treats a quality-tagged copy as the same title", () => {
    expect(titleKey("4K-TOP - The Film (2020)")).toBe(titleKey("The Film (2020)"));
    expect(titleKey("The Film (2020)")).not.toBe(titleKey("The Film (2021)"));
  });
});

describe("movieHome", () => {
  it("builds top rated, recently added and genre rows", () => {
    const shelves = movieHome(seed(), { perShelf: 4, minTitles: 3 });
    expect(shelves.map((shelf) => shelf.key)).toEqual(expect.arrayContaining(["top", "genre:comedy", "genre:drama"]));
  });

  it("shows each title once across the whole page", () => {
    const ids = movieHome(seed()).flatMap((shelf) => shelf.items.map((item) => titleKey(item.name)));
    expect(new Set(ids).size).toBe(ids.length);
  });

  it("leaves out adult categories and titles without a poster", () => {
    const names = movieHome(seed()).flatMap((shelf) => shelf.items.map((item) => item.name));
    expect(names.some((name) => name.startsWith("Adult"))).toBe(false);
    expect(names).not.toContain("No Poster");
  });

  it("puts the best rated first", () => {
    const top = movieHome(seed()).find((shelf) => shelf.key === "top");
    expect(top?.items[0]?.name).toBe("4K-TOP - Action Film 10 (2020)");
  });

  it("steers away from Asian catalogues, but not from other titles", () => {
    const names = movieHome(seed()).flatMap((shelf) => shelf.items.map((item) => item.name));
    expect(names.some((name) => name.startsWith("Asian"))).toBe(false);
    expect(names.some((name) => name.startsWith("Drama Film"))).toBe(true);
  });

  it("drops categories labelled with another language than the viewer's", () => {
    const seededAll = movieHome(seed()).flatMap((shelf) => shelf.items.map((item) => item.name));
    expect(seededAll.some((name) => name.startsWith("Film Francais"))).toBe(true);
    const english = movieHome(seed(), { language: "en" }).flatMap((shelf) => shelf.items.map((item) => item.name));
    expect(english.some((name) => name.startsWith("Film Francais"))).toBe(false);
    expect(english.some((name) => name.startsWith("Comedy Film"))).toBe(true);
  });

  it("does not trust a perfect 10 as a top rating", () => {
    const top = movieHome(seed()).find((shelf) => shelf.key === "top");
    expect(top?.items.map((item) => item.name)).not.toContain("Single Vote Wonder");
  });

  it("builds this-year rows from the year in each title", () => {
    const shelves = movieHome(seed(), { year: 2026, perShelf: 4, minTitles: 2 });
    expect(shelves.map((shelf) => shelf.key).slice(0, 3)).toEqual(["top", "new", "rated"]);
    const top = shelves.find((shelf) => shelf.key === "top");
    expect(top?.label).toBe("Top 10 this year");
    expect(top?.items.every((item) => /((2026|2025))/.test(item.name))).toBe(true);
    expect(top?.items.map((item) => item.name)).not.toContain("Classic (2001)");
  });

  it("puts the newest year first in New releases, whatever the provider added first", () => {
    const fresh = movieHome(seed(), { year: 2026, perShelf: 4, minTitles: 2 }).find((shelf) => shelf.key === "new");
    expect(fresh?.items[0]?.name).toMatch(/(2026)/);
  });

  it("scopes to one source", () => {
    const shelves = movieHome(seed(), { sourceId: "b" });
    expect(shelves.flatMap((shelf) => shelf.items).every((item) => item.source_id === "b")).toBe(true);
    expect(shelves.length).toBeGreaterThan(0);
  });

  it("drops rows too small to fill", () => {
    expect(movieHome(seed(), { minTitles: 50 })).toEqual([]);
  });
});

describe("seriesHome", () => {
  it("returns nothing for an empty catalogue", () => {
    expect(seriesHome(migrateDatabase(new Database(":memory:")))).toEqual([]);
  });

  it("builds this-year rows from the provider's release year when the title has none", () => {
    const db = migrateDatabase(new Database(":memory:"));
    const now = Date.now();
    db.prepare("INSERT INTO sources (id, kind, name, base_url, created_at) VALUES ('a', 'xtream', 'a', 'http://x', ?)").run(now);
    db.prepare("INSERT INTO series_categories (id, source_id, provider_id, raw_name, genre, tags) VALUES ('a:1', 'a', '1', 'DRAMA', 'drama', '')").run();
    const show = db.prepare("INSERT INTO series (id, source_id, category_id, provider_series_id, name, poster_url, rating, release_year, first_seen_at, last_seen_at) VALUES (?, 'a', 'a:1', ?, ?, 'http://p', ?, ?, ?, ?)");
    let n = 0;
    const add = (name: string, rating: string, year: number | null, seenAt = now) => {
      n += 1;
      show.run(`a:s${n}`, String(n), name, rating, year, seenAt, seenAt);
    };
    for (let i = 1; i <= 3; i += 1) add(`Old Show ${i}`, "9", 2010, now + 100);
    for (let i = 1; i <= 3; i += 1) add(`Last Year Show ${i}`, "8", 2025, now + 50);
    for (let i = 1; i <= 3; i += 1) add(`New Show ${i}`, "7", 2026);
    add("Undated Show", "8.5", null);
    const shelves = seriesHome(db, { year: 2026, perShelf: 4, minTitles: 2 });
    const top = shelves.find((shelf) => shelf.key === "top");
    expect(top?.label).toBe("Top 10 this year");
    expect(top?.items.map((item) => item.name).every((name) => /^(New|Last Year) Show/.test(name))).toBe(true);
    const fresh = shelves.find((shelf) => shelf.key === "new");
    expect(fresh?.items[0]?.name).toMatch(/^New Show/);
  });

  it("builds genre rows from each series' own genres when its category is a catch-all", () => {
    const db = migrateDatabase(new Database(":memory:"));
    const now = Date.now();
    db.prepare("INSERT INTO sources (id, kind, name, base_url, created_at) VALUES ('a', 'xtream', 'a', 'http://x', ?)").run(now);
    db.prepare("INSERT INTO series_categories (id, source_id, provider_id, raw_name, genre, tags) VALUES ('a:1', 'a', '1', 'SERIES', NULL, '')").run();
    db.prepare("INSERT INTO series_categories (id, source_id, provider_id, raw_name, genre, tags) VALUES ('a:2', 'a', '2', 'KIDS', 'kids', '')").run();
    const show = db.prepare("INSERT INTO series (id, source_id, category_id, provider_series_id, name, poster_url, rating, genres, first_seen_at, last_seen_at) VALUES (?, 'a', ?, ?, ?, 'http://p', NULL, ?, ?, ?)");
    let n = 0;
    const add = (category: string, name: string, genres: string | null) => {
      n += 1;
      show.run(`a:s${n}`, category, String(n), name, genres, now, now);
    };
    for (let i = 1; i <= 5; i += 1) add("a:1", `Crime Show ${i}`, " crime drama ");
    add("a:1", "Whodunnit", " crime ");
    for (let i = 1; i <= 3; i += 1) add("a:1", `Comedy Show ${i}`, " comedy ");
    for (let i = 1; i <= 2; i += 1) add("a:1", `Plain Show ${i}`, null);
    for (let i = 1; i <= 4; i += 1) add("a:2", `Cartoon ${i}`, " animation ");
    const shelves = seriesHome(db, { perShelf: 10, minTitles: 3 });
    expect(shelves.map((shelf) => shelf.key)).toEqual(["genre:crime", "genre:kids", "genre:comedy"]);
    expect(shelves[0]?.label).toBe("Crime & mystery");
    expect(shelves[0]?.items).toHaveLength(6);
    // Drama would repeat the crime row's shows, so it has nothing new to show.
    expect(shelves.some((shelf) => shelf.key === "genre:drama")).toBe(false);
  });
});

describe("the service rows", () => {
  it("make one row per service across every source, each title once, biggest first", () => {
    const db = migrateDatabase(new Database(":memory:"));
    const now = Date.now();
    for (const id of ["a", "b"]) db.prepare("INSERT INTO sources (id, kind, name, base_url, created_at) VALUES (?, 'xtream', ?, 'http://x', ?)").run(id, id, now);
    const category = db.prepare("INSERT INTO movie_categories (id, source_id, provider_id, raw_name, service, tags) VALUES (?, ?, ?, ?, ?, '')");
    category.run("a:1", "a", "1", "NETFLIX", "netflix");
    category.run("b:1", "b", "1", "EN| NETFLIX MOVIES", "netflix");
    category.run("b:2", "b", "2", "PRIME", "prime");
    category.run("b:3", "b", "3", "DAZN", "dazn");
    const movie = db.prepare("INSERT INTO movies (id, source_id, category_id, provider_stream_id, name, poster_url, rating, first_seen_at, last_seen_at) VALUES (?, ?, ?, ?, ?, 'http://p', NULL, ?, ?)");
    let n = 0;
    const add = (source: string, cat: string, name: string) => {
      n += 1;
      movie.run(`${source}:m${n}`, source, cat, String(n), name, now, now);
    };
    for (let i = 1; i <= 3; i += 1) add("a", "a:1", `Stream Film ${i} (2020)`);
    for (let i = 1; i <= 3; i += 1) add("b", "b:1", `Stream Film ${i} (2020)`); // the same films at the other provider
    for (let i = 4; i <= 5; i += 1) add("b", "b:1", `Stream Film ${i} (2020)`);
    for (let i = 1; i <= 4; i += 1) add("b", "b:2", `Prime Film ${i} (2021)`);
    for (let i = 1; i <= 9; i += 1) add("b", "b:3", `Match ${i}`);
    const shelves = movieHome(db, { perShelf: 10, minTitles: 3 });
    expect(shelves.map((shelf) => [shelf.key, shelf.label, shelf.items.length])).toEqual([
      ["service:netflix", "Netflix", 5],
      ["service:prime", "Prime Video", 4],
    ]);
    // One source alone shows only its own titles.
    expect(movieHome(db, { perShelf: 10, minTitles: 3, sourceId: "a" }).map((shelf) => [shelf.key, shelf.items.length])).toEqual([["service:netflix", 3]]);
  });
});

describe("the top rows", () => {
  it("leave out sports events and concerts", () => {
    const db = migrateDatabase(new Database(":memory:"));
    const now = Date.now();
    db.prepare("INSERT INTO sources (id, kind, name, base_url, created_at) VALUES ('a', 'xtream', 'a', 'http://x', ?)").run(now);
    const category = db.prepare("INSERT INTO movie_categories (id, source_id, provider_id, raw_name, genre, tags) VALUES (?, 'a', ?, ?, ?, '')");
    category.run("a:1", "1", "SPORTS", "sports");
    category.run("a:2", "2", "DRAMA", "drama");
    const movie = db.prepare("INSERT INTO movies (id, source_id, category_id, provider_stream_id, name, poster_url, rating, first_seen_at, last_seen_at) VALUES (?, 'a', ?, ?, ?, 'http://p', ?, ?, ?)");
    for (let i = 1; i <= 4; i += 1) movie.run(`a:f${i}`, "a:1", String(i), `Fight Night ${i}`, "9.5", now, now);
    for (let i = 1; i <= 4; i += 1) movie.run(`a:d${i}`, "a:2", String(10 + i), `Drama Film ${i}`, "7", now, now);
    const shelves = movieHome(db, { perShelf: 4, minTitles: 3 });
    expect(shelves.find((shelf) => shelf.key === "top")?.items.map((item) => item.name)).toEqual(["Drama Film 1", "Drama Film 2", "Drama Film 3", "Drama Film 4"]);
    expect(shelves.find((shelf) => shelf.key === "genre:sports")?.items).toHaveLength(4);
  });
});
