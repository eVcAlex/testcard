import type Database from "better-sqlite3";
import { categoryShown } from "../sync/hidden.js";
import { GENRE_LABELS, SERVICE_LABELS } from "../normalise/genres.js";
import { titleKey } from "../normalise/titleKey.js";
import { MOVIE_COLUMNS, type MovieRow } from "./vodQueries.js";
import { SERIES_COLUMNS, type SeriesRow } from "./seriesQueries.js";

/** One row on the Movies or Series landing page. */
export interface HomeShelf<T> {
  readonly key: string;
  readonly label: string;
  readonly items: T[];
}

export interface HomeOptions {
  readonly sourceId?: string;
  /** Titles per row. */
  readonly perShelf?: number;
  /** How many genre rows follow the service rows. */
  readonly genres?: number;
  /** How many streaming service rows ("Netflix", "Prime Video") follow "Top rated", biggest first. */
  readonly services?: number;
  /** A row with fewer titles than this (after de-duplication) is left out. */
  readonly minTitles?: number;
  /** The viewer's language, ISO 639-1 ("en"). Categories labelled with a different language stay off the page; unlabelled and multi-language ones stay on. */
  readonly language?: string;
  /** The current year. Enables the "this year" rows, which go by the year in each title, newest first. */
  readonly year?: number;
}

/**
 * Regions the landing page steers away from: categories whose name says they are Asian catalogues. This is
 * only the shop window. Browse all still lists every category, so nothing is hidden from the viewer.
 */
const AVOID_NAMES = ["asia", "chinese", "korean", "japan", "bollywood", "hindi", "thai", "anime", "crunchyroll"];

interface Kind {
  readonly table: "movies" | "series";
  readonly alias: string;
  readonly categories: "movie_categories" | "series_categories";
  readonly columns: string;
}

const MOVIES: Kind = { table: "movies", alias: "m", categories: "movie_categories", columns: MOVIE_COLUMNS };
const SERIES: Kind = { table: "series", alias: "sr", categories: "series_categories", columns: SERIES_COLUMNS };

/** Over-fetch by this much, since duplicates (quality variants of one title) are dropped afterwards. */
const SPARE = 5;

export { titleKey };

function build<T extends { readonly id: string; readonly name: string }>(db: Database.Database, kind: Kind, opts: HomeOptions): HomeShelf<T>[] {
  const perShelf = opts.perShelf ?? 16;
  const minTitles = opts.minTitles ?? 6;
  const a = kind.alias;
  // Only titles with a poster, and never divider, junk or adult categories: this page is the shop window.
  const clean = [
    `${a}.poster_url IS NOT NULL AND ${a}.poster_url != ''`,
    `(' ' || c.tags || ' ') NOT LIKE '% adult %' AND (' ' || c.tags || ' ') NOT LIKE '% junk %' AND (' ' || c.tags || ' ') NOT LIKE '% separator %'`,
    ...AVOID_NAMES.map((word) => `lower(c.raw_name) NOT LIKE '%${word}%'`),
    categoryShown(db, "c", kind.table === "movies" ? "movies" : "series"),
    ...(opts.language !== undefined ? [`(c.language IS NULL OR c.language = 'multi' OR c.language = @language)`] : []),
    ...(opts.sourceId !== undefined ? [`${a}.source_id = @source`] : []),
  ];
  const params = { ...(opts.sourceId !== undefined ? { source: opts.sourceId } : {}), ...(opts.language !== undefined ? { language: opts.language } : {}) };
  const from = `FROM ${kind.table} ${a} JOIN ${kind.categories} c ON c.id = ${a}.category_id`;
  // A perfect 10 is almost always a title with a single vote, so it says nothing about quality.
  const rated = `CAST(${a}.rating AS REAL) > 0 AND CAST(${a}.rating AS REAL) < 9.9`;

  // One title shows once on the whole page, so the genre rows do not repeat what Top rated already showed.
  const seen = new Set<string>();
  const take = (rows: T[]): T[] => {
    const out: T[] = [];
    for (const row of rows) {
      const key = titleKey(row.name);
      if (seen.has(key)) continue;
      seen.add(key);
      out.push(row);
      if (out.length === perShelf) break;
    }
    return out;
  };
  const shelves: HomeShelf<T>[] = [];
  const add = (key: string, label: string, rows: T[]) => {
    const items = take(rows);
    if (items.length >= minTitles) shelves.push({ key, label, items });
    else for (const item of items) seen.delete(titleKey(item.name));
  };
  const limit = perShelf * SPARE;

  const ratedOrder = `CAST(${a}.rating AS REAL) DESC, ${a}.rowid`;
  // Providers put the release year in the title, "Heat (2025)" or "Heat - 2025". That is what "new" means here: not
  // when the provider happened to add it, which for a fresh import is everything at once.
  const years = opts.year !== undefined ? [Math.trunc(opts.year), Math.trunc(opts.year) - 1] : [];
  // A series also has the year it first aired, from the provider's release date, which most series titles lack.
  const releaseYear = (year: number) => (kind.table === "series" ? ` OR ${a}.release_year = ${year}` : "");
  const hasYear = (year: number) => `(${a}.name LIKE '%(${year})%' OR ${a}.name LIKE '% - ${year}' OR ${a}.name LIKE '% - ${year} %'${releaseYear(year)})`;
  const inYears = `(${years.map(hasYear).join(" OR ")})`;
  const newestFirst = `CASE ${years.map((year, index) => `WHEN ${hasYear(year)} THEN ${years.length - index}`).join(" ")} ELSE 0 END DESC, ${a}.first_seen_at DESC, ${a}.rowid DESC`;
  const pick = (extra: string[], order: string) => db.prepare(`SELECT ${kind.columns} ${from} WHERE ${[...clean, ...extra].join(" AND ")} ORDER BY ${order} LIMIT ${limit}`).all(params) as T[];

  // Sports events and concerts have their own rows; in the top rows they crowd out the films and shows.
  const notEvents = `(c.genre IS NULL OR c.genre NOT IN ('sports', 'music'))`;
  if (years.length > 0) {
    add("top", "Top 10 this year", pick([rated, inYears, notEvents], ratedOrder));
    add("new", "New releases", pick([inYears, notEvents], newestFirst));
    add("rated", "Top rated", pick([rated, notEvents], ratedOrder));
  } else {
    add("top", "Top rated", pick([rated, notEvents], ratedOrder));
  }

  // A row per streaming service the categories belong to, biggest first, across every source the page shows: one
  // provider's "NETFLIX" and another's "EN| NETFLIX SERIES" make one Netflix row, each title once.
  const services = db
    .prepare(`SELECT c.service AS service, COUNT(*) AS n ${from} WHERE ${[...clean, "c.service IS NOT NULL"].join(" AND ")} GROUP BY c.service ORDER BY n DESC, c.service`)
    .all(params) as { service: string; n: number }[];
  let serviceShelves = 0;
  for (const { service } of services) {
    const label = SERVICE_LABELS[service];
    if (label === undefined) continue;
    if (serviceShelves === (opts.services ?? 4)) break;
    const before = shelves.length;
    add(
      `service:${service}`,
      label,
      db
        .prepare(`SELECT ${kind.columns} ${from} WHERE ${[...clean, "c.service = @service"].join(" AND ")} ORDER BY (CAST(${a}.rating AS REAL) > 0) DESC, CAST(${a}.rating AS REAL) DESC, ${a}.rowid LIMIT ${limit}`)
        .all({ ...params, service }) as T[],
    );
    if (shelves.length > before) serviceShelves += 1;
  }

  // A series also has its own genres (series.genres), since providers file most series under catch-alls like "SERIES".
  const titleGenres = kind.table === "series";
  const inGenre = titleGenres ? `(c.genre = @genre OR ${a}.genres LIKE '% ' || @genre || ' %')` : "c.genre = @genre";
  // Every genre counted in one pass over the series (the keys are our own words, so they are written into the SQL).
  const counted = () => {
    const keys = Object.keys(GENRE_LABELS);
    const sums = keys.map((genre, index) => `SUM(c.genre = '${genre}' OR ${a}.genres LIKE '% ${genre} %') AS g${index}`).join(", ");
    const row = db.prepare(`SELECT ${sums} ${from} WHERE ${clean.join(" AND ")}`).get(params) as Record<string, number | null>;
    return keys.map((genre, index) => ({ genre, n: row[`g${index}`] ?? 0 }));
  };
  const genres = titleGenres
    ? counted()
        .filter((row) => row.n > 0)
        .sort((x, y) => y.n - x.n)
    : (db
        .prepare(`SELECT c.genre AS genre, COUNT(*) AS n ${from} WHERE ${[...clean, "c.genre IS NOT NULL"].join(" AND ")} GROUP BY c.genre ORDER BY n DESC`)
        .all(params) as { genre: string; n: number }[]);
  let genreShelves = 0;
  for (const { genre } of genres) {
    const label = GENRE_LABELS[genre];
    if (label === undefined) continue;
    if (genreShelves === (opts.genres ?? 8)) break;
    const before = shelves.length;
    add(
      `genre:${genre}`,
      label,
      db
        .prepare(`SELECT ${kind.columns} ${from} WHERE ${[...clean, inGenre].join(" AND ")} ORDER BY (CAST(${a}.rating AS REAL) > 0) DESC, CAST(${a}.rating AS REAL) DESC, ${a}.rowid LIMIT ${limit}`)
        .all({ ...params, genre }) as T[],
    );
    if (shelves.length > before) genreShelves += 1;
  }
  return shelves;
}

/** The Movies landing page's rows: Top rated, Recently added, then a row per genre. Cheap enough to run once per sync. */
export function movieHome(db: Database.Database, opts: HomeOptions = {}): HomeShelf<MovieRow>[] {
  return build<MovieRow>(db, MOVIES, opts);
}

/** The Series landing page's rows; see `movieHome`. */
export function seriesHome(db: Database.Database, opts: HomeOptions = {}): HomeShelf<SeriesRow>[] {
  return build<SeriesRow>(db, SERIES, opts);
}

export interface ContinueEntry {
  readonly kind: "movie" | "series";
  readonly id: string;
  readonly playedAt: number;
}

/** Everything watched lately, films and shows together, the most recent first. */
export function listWatchedLately(db: Database.Database, limit = 60): ContinueEntry[] {
  return db
    .prepare(
      `SELECT kind, id, playedAt FROM (
         SELECT 'movie' AS kind, r.movie_id AS id, r.played_at AS playedAt FROM movie_recents r JOIN movies m ON m.id = r.movie_id
         UNION ALL
         SELECT 'series' AS kind, r.series_id AS id, r.played_at AS playedAt FROM series_recents r JOIN series s ON s.id = r.series_id
       ) ORDER BY playedAt DESC LIMIT ?`,
    )
    .all(limit) as ContinueEntry[];
}
