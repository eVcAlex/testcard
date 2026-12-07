import { hiddenForSource } from "./hidden.js";
import { applyChannelHistory, collectChannelHistory } from "./channelHistory.js";
import { applyTitleHistory } from "./titleHistory.js";
import type Database from "better-sqlite3";
import { decryptCredentials, decryptJson, encryptCredentials, encryptJson } from "./credentialCrypto.js";
import { keyPrefix, MAIN_PROFILE } from "../db/profiles.js";
import { remoteKeyFor, remoteKeyForPlaylist } from "./remoteKey.js";
import { pinsForSource, skipsForSource } from "./sourcePins.js";
import { ProfilePayloadSchema } from "@testcard/sync-schema";
import type {
  SourceCredentialsPayload,
  SyncProfile,
  SourceSkip,
  SyncFavourite,
  SyncPullResponse,
  SyncPushRequest,
  SyncRecent,
  SyncSource,
} from "@testcard/sync-schema";

export interface SyncState {
  readonly lastPulledAt: number;
  readonly lastPushedAt: number;
}

export function getSyncState(db: Database.Database): SyncState {
  const row = db.prepare(`SELECT last_pulled_at AS lastPulledAt, last_pushed_at AS lastPushedAt FROM sync_state WHERE id = 1`).get() as
    | SyncState
    | undefined;
  if (row) return row;
  db.prepare(`INSERT INTO sync_state (id, last_pulled_at, last_pushed_at) VALUES (1, 0, 0)`).run();
  return { lastPulledAt: 0, lastPushedAt: 0 };
}

export function setSyncState(db: Database.Database, patch: Partial<SyncState>): void {
  getSyncState(db); // ensures the singleton row exists
  if (patch.lastPulledAt !== undefined) db.prepare(`UPDATE sync_state SET last_pulled_at = ? WHERE id = 1`).run(patch.lastPulledAt);
  if (patch.lastPushedAt !== undefined) db.prepare(`UPDATE sync_state SET last_pushed_at = ? WHERE id = 1`).run(patch.lastPushedAt);
}

interface FavouriteOrRecentRow {
  readonly remote_key: string | null;
  readonly added_at?: number;
  readonly played_at?: number;
  readonly updated_at: number | null;
}

function collectFavouritesOrRecents(
  db: Database.Database,
  table: string,
  timestampColumn: "added_at" | "played_at",
  sinceMs: number,
): readonly (SyncFavourite | SyncRecent)[] {
  const rows = db
    .prepare(`SELECT remote_key, ${timestampColumn}, updated_at FROM ${table} WHERE updated_at > ? AND remote_key IS NOT NULL`)
    .all(sinceMs) as FavouriteOrRecentRow[];
  return rows.map((row) => ({
    remoteKey: row.remote_key as string,
    ...(timestampColumn === "added_at" ? { addedAt: row.added_at as number } : { playedAt: row.played_at as number }),
    updatedAt: row.updated_at as number,
    deletedAt: null,
  })) as readonly (SyncFavourite | SyncRecent)[];
}

/** Same shape as `packages/core/src/source/xtream/client.ts`'s existing `CredentialsLookup`. */
export type SyncCredentialsLookup = (sourceId: string) => Promise<{ baseUrl: string; username: string; password: string }>;

/**
 * Sources added before they were syncable (M3U ones never were) have no `remote_key` /
 * `sync_updated_at`; give them one so the next push picks them up.
 */
async function backfillSourceKeys(db: Database.Database, getCredentials: SyncCredentialsLookup): Promise<void> {
  const rows = db
    .prepare(`SELECT id, kind, playlist_url AS playlistUrl, base_url AS baseUrl FROM sources WHERE remote_key IS NULL OR sync_updated_at IS NULL`)
    .all() as { id: string; kind: "xtream" | "m3u"; playlistUrl: string | null; baseUrl: string | null }[];
  for (const row of rows) {
    let remoteKey: string;
    if (row.kind === "m3u") {
      if (row.playlistUrl === null || row.playlistUrl === "") continue;
      remoteKey = await remoteKeyForPlaylist(row.playlistUrl);
    } else {
      remoteKey = await remoteKeyFor(row.baseUrl ?? (await getCredentials(row.id)).baseUrl, "source");
    }
    db.prepare(`UPDATE sources SET remote_key = COALESCE(remote_key, ?), sync_updated_at = COALESCE(sync_updated_at, ?) WHERE id = ?`).run(
      remoteKey,
      Date.now(),
      row.id,
    );
  }
}

/**
 * Builds this device's `SyncPushRequest`: every row changed since `sinceMs`, plus every tombstone
 * recorded since the last push (a local delete, e.g. an unfavourite — see Task 6). Xtream source
 * credentials are fetched via `getCredentials` (the actual username/password live in Electron's
 * `safeStorage`-backed store, outside this framework-free module's reach — see `main/credentials.ts`)
 * and encrypted here, right before they leave the device.
 */
/** Skip-intro windows go with the source only when there are some. */
function skipsField(db: Database.Database, sourceId: string): { skips?: SourceSkip[] } {
  const skips = skipsForSource(db, sourceId);
  return skips.length > 0 ? { skips } : {};
}

/** A source's backup server addresses as stored (a JSON array), or none. */
export function parseBackupUrls(value: string | null): string[] {
  if (value === null || value === "") return [];
  try {
    const parsed: unknown = JSON.parse(value);
    return Array.isArray(parsed) ? parsed.filter((entry): entry is string => typeof entry === "string" && entry !== "") : [];
  } catch {
    return [];
  }
}

const blankToNull = (value: string | null) => (value === null || value.trim() === "" ? null : value.trim());

/**
 * Sources given a guide address before it was synced were pushed without one. Once, mark those as changed, so the
 * next push carries it to the other devices.
 */
function resendSourceGuides(db: Database.Database): void {
  if (db.prepare(`SELECT 1 FROM schema_meta WHERE key = 'sync_epg_urls_sent'`).get() !== undefined) return;
  db.prepare(`UPDATE sources SET sync_updated_at = ? WHERE remote_key IS NOT NULL AND epg_url IS NOT NULL AND TRIM(epg_url) <> ''`).run(Date.now());
  db.prepare(`INSERT OR REPLACE INTO schema_meta (key, value) VALUES ('sync_epg_urls_sent', '1')`).run();
}

/** The profiles changed since `sinceMs`, sealed, or as tombstones. */
async function collectProfiles(db: Database.Database, sinceMs: number, accountPassword: string, salt: string): Promise<SyncProfile[]> {
  const rows = db
    .prepare(`SELECT id, name, colour, avatar, pin, position, updated_at AS updatedAt, deleted_at AS deletedAt FROM profiles WHERE updated_at > ?`)
    .all(sinceMs) as { id: string; name: string; colour: number; avatar: string | null; pin: string | null; position: number; updatedAt: number; deletedAt: number | null }[];
  const profiles: SyncProfile[] = [];
  for (const row of rows) {
    if (row.deletedAt !== null) {
      profiles.push({ remoteKey: row.id, blob: null, iv: null, updatedAt: row.updatedAt, deletedAt: row.deletedAt });
      continue;
    }
    const sealed = await encryptJson(ProfilePayloadSchema.parse({ name: row.name, colour: row.colour, avatar: row.avatar, pin: row.pin, position: row.position }), accountPassword, salt);
    profiles.push({ remoteKey: row.id, blob: sealed.blob, iv: sealed.iv, updatedAt: row.updatedAt, deletedAt: null });
  }
  return profiles;
}

/**
 * `profile` is the one whose rows are in the tables now (see `db/profileSwap.ts`). Its favourites, recents,
 * progress and deletes go under its key prefix. Home pins ride in the source's record and are Main's alone, so
 * another profile's are left out (a device that gets no pins keeps the ones it has).
 */
export async function collectLocalChanges(
  db: Database.Database,
  sinceMs: number,
  accountPassword: string,
  salt: string,
  getCredentials: SyncCredentialsLookup,
  profile: string = MAIN_PROFILE,
): Promise<SyncPushRequest> {
  const prefix = keyPrefix(profile);
  const pinsFor = (sourceId: string) => (profile === MAIN_PROFILE ? { pins: pinsForSource(db, sourceId) } : {});
  await backfillSourceKeys(db, getCredentials);
  resendSourceGuides(db);
  const sourceRows = db
    .prepare(
      `SELECT id, kind, playlist_url AS playlistUrl, base_url AS baseUrl, epg_url AS epgUrl, backup_urls AS backupUrls, remote_key, name, sync_updated_at,
              include_live AS live, include_movies AS movies, include_series AS series, sort_order AS position FROM sources
       WHERE kind IN ('xtream', 'm3u') AND remote_key IS NOT NULL AND sync_updated_at > ?`,
    )
    .all(sinceMs) as { id: string; kind: "xtream" | "m3u"; playlistUrl: string | null; baseUrl: string | null; epgUrl: string | null; backupUrls: string | null; remote_key: string; name: string; sync_updated_at: number; live: number; movies: number; series: number; position: number | null }[];

  const sources: SyncSource[] = [];
  for (const row of sourceRows) {
    let payload: SourceCredentialsPayload;
    if (row.kind === "m3u") {
      if (row.playlistUrl === null || row.playlistUrl === "") continue;
      payload = { playlistUrl: row.playlistUrl, content: { live: row.live !== 0, movies: row.movies !== 0, series: row.series !== 0 }, ...(row.position !== null ? { position: row.position } : {}), ...pinsFor(row.id), ...skipsField(db, row.id), epgUrl: blankToNull(row.epgUrl), hidden: hiddenForSource(db, row.id) };
    } else {
      const credentials = await getCredentials(row.id);
      payload = { host: credentials.baseUrl, username: credentials.username, password: credentials.password, backupHosts: parseBackupUrls(row.backupUrls), ...(row.baseUrl !== null ? { keyHost: row.baseUrl } : {}), content: { live: row.live !== 0, movies: row.movies !== 0, series: row.series !== 0 }, ...(row.position !== null ? { position: row.position } : {}), ...pinsFor(row.id), ...skipsField(db, row.id), epgUrl: blankToNull(row.epgUrl), hidden: hiddenForSource(db, row.id) };
    }
    const encrypted = await encryptCredentials(payload, accountPassword, salt);
    sources.push({ remoteKey: row.remote_key, label: row.name, credentialsBlob: encrypted.blob, credentialsIv: encrypted.iv, updatedAt: row.sync_updated_at, deletedAt: null });
  }

  const tombstoneRows = db.prepare(`SELECT table_name, remote_key, deleted_at FROM sync_tombstones`).all() as {
    table_name: string;
    remote_key: string;
    deleted_at: number;
  }[];
  const tombstonesByTable = new Map<string, { remoteKey: string; deletedAt: number }[]>();
  for (const row of tombstoneRows) {
    const list = tombstonesByTable.get(row.table_name) ?? [];
    list.push({ remoteKey: row.remote_key, deletedAt: row.deleted_at });
    tombstonesByTable.set(row.table_name, list);
  }
  /**
   * Appends tombstone rows for `table` to `rows`. Built explicitly (not spread from `rows[0]`,
   * which is `undefined` whenever the only change since last sync was a delete) so the required
   * `addedAt`/`playedAt` field is always present — `SyncFavouriteSchema`/`SyncRecentSchema` require
   * it as a non-negative int. There's no meaningful historical value for a delete, so `t.deletedAt`
   * is reused for it, mirroring the existing choice to use `t.deletedAt` for `updatedAt`.
   */
  function withTombstones<T extends { remoteKey: string; updatedAt: number; deletedAt: number | null }>(
    table: string,
    rows: readonly T[],
    timestampField: "addedAt" | "playedAt",
  ): T[] {
    const tombstones = (tombstonesByTable.get(table) ?? []).map(
      (t) => ({ remoteKey: t.remoteKey, updatedAt: t.deletedAt, deletedAt: t.deletedAt, [timestampField]: t.deletedAt }) as unknown as T,
    );
    return [...rows, ...tombstones];
  }

  // A source removed on this device: tell the others (no credentials go with it).
  for (const tombstone of tombstonesByTable.get("sources") ?? []) {
    sources.push({ remoteKey: tombstone.remoteKey, label: null, credentialsBlob: null, credentialsIv: null, updatedAt: tombstone.deletedAt, deletedAt: tombstone.deletedAt });
  }

  const progressRows = db
    .prepare(
      `SELECT remote_key, item_type, position_secs, duration_secs, watched, updated_at, deleted_at
       FROM playback_progress WHERE updated_at > ? AND remote_key IS NOT NULL`,
    )
    .all(sinceMs) as { remote_key: string; item_type: "movie" | "episode"; position_secs: number; duration_secs: number | null; watched: 0 | 1; updated_at: number; deleted_at: number | null }[];

  const mine = <T extends { remoteKey: string }>(rows: readonly T[]): T[] => rows.map((row) => ({ ...row, remoteKey: `${prefix}${row.remoteKey}` }));
  const channels = collectChannelHistory(db, sinceMs);
  return {
    sources,
    channelFavourites: mine(channels.channelFavourites),
    channelRecents: mine(channels.channelRecents),
    movieFavourites: mine(withTombstones("movie_favourites", collectFavouritesOrRecents(db, "movie_favourites", "added_at", sinceMs) as SyncFavourite[], "addedAt")),
    movieRecents: mine(withTombstones("movie_recents", collectFavouritesOrRecents(db, "movie_recents", "played_at", sinceMs) as SyncRecent[], "playedAt")),
    seriesFavourites: mine(withTombstones("series_favourites", collectFavouritesOrRecents(db, "series_favourites", "added_at", sinceMs) as SyncFavourite[], "addedAt")),
    seriesRecents: mine(withTombstones("series_recents", collectFavouritesOrRecents(db, "series_recents", "played_at", sinceMs) as SyncRecent[], "playedAt")),
    profiles: await collectProfiles(db, sinceMs, accountPassword, salt),
    progress: progressRows.map((row) => ({
      remoteKey: `${prefix}${row.remote_key}`,
      itemType: row.item_type,
      positionSecs: row.position_secs,
      durationSecs: row.duration_secs,
      watched: Boolean(row.watched),
      updatedAt: row.updated_at,
      deletedAt: row.deleted_at,
    })),
  };
}

/** Clears tombstones with `deleted_at <= beforeMs` — i.e. only ones actually included in a push that just succeeded, not any inserted concurrently during that push's network round-trip. */
export function clearTombstones(db: Database.Database, beforeMs: number): void {
  db.prepare(`DELETE FROM sync_tombstones WHERE deleted_at <= ?`).run(beforeMs);
}

/**
 * Applies a `SyncPullResponse` into local tables, matching each remote row to its local row by
 * `remote_key` (never by local id, which differs per device — see the design spec's "Portable
 * content identity"). A favourite, recent or position with no local match yet (this device has
 * not imported that title, or not opened that series) waits in `pending_title_sync` and applies
 * once the title is here (`titleHistory.ts`), so the caller always advances its pull cursor to
 * the server's. `changed` says whether any of those rows changed anything here. Xtream
 * source credentials are decrypted here, immediately before being written to
 * `credentials.enc.json` by the caller (Task 14) — this function never touches that file
 * directly, keeping `packages/core` free of Electron's `safeStorage`.
 */
export async function applyRemoteChanges(
  db: Database.Database,
  pulled: Omit<SyncPullResponse, "profiles" | "channelFavourites" | "channelRecents"> & {
    readonly profiles?: SyncPullResponse["profiles"];
    readonly channelFavourites?: SyncPullResponse["channelFavourites"];
    readonly channelRecents?: SyncPullResponse["channelRecents"];
  },
  accountPassword: string,
  salt: string,
  onDecryptedSource: (remoteKey: string, label: string, payload: SourceCredentialsPayload, updatedAt: number) => Promise<void>,
  onRemovedSource: (remoteKey: string, deletedAt: number) => Promise<void> = async () => undefined,
  /** Whose rows are in the tables now: only that profile's rows apply, with their key prefix taken off. */
  profile: string = MAIN_PROFILE,
): Promise<{ readonly changed: boolean }> {
  const prefix = keyPrefix(profile);
  // A server that predates profiles sends every row; another profile's are not this one's to apply (and must not
  // hold the cursor back, as a row for a title not here yet does).
  const mine = <T extends { remoteKey: string }>(rows: readonly T[]): T[] =>
    rows.flatMap((row) => (prefix === "" ? (row.remoteKey.startsWith("p.") ? [] : [row]) : row.remoteKey.startsWith(prefix) ? [{ ...row, remoteKey: row.remoteKey.slice(prefix.length) }] : []));
  const response = {
    ...pulled,
    movieFavourites: mine(pulled.movieFavourites),
    movieRecents: mine(pulled.movieRecents),
    seriesFavourites: mine(pulled.seriesFavourites),
    seriesRecents: mine(pulled.seriesRecents),
    progress: mine(pulled.progress),
    channelFavourites: mine(pulled.channelFavourites ?? []),
    channelRecents: mine(pulled.channelRecents ?? []),
  };

  // Profiles: last write wins. A deleted one goes, with its rows on this device, unless it is the one watching now.
  for (const row of pulled.profiles ?? []) {
    const local = db.prepare(`SELECT updated_at AS updatedAt FROM profiles WHERE id = ?`).get(row.remoteKey) as { updatedAt: number } | undefined;
    if (local !== undefined && local.updatedAt >= row.updatedAt) continue;
    if (row.deletedAt !== null || row.blob === null || row.iv === null) {
      if (row.remoteKey === MAIN_PROFILE) continue;
      db.prepare(
        `INSERT INTO profiles (id, name, updated_at, deleted_at) VALUES (?, '', ?, ?)
         ON CONFLICT(id) DO UPDATE SET updated_at = excluded.updated_at, deleted_at = excluded.deleted_at`,
      ).run(row.remoteKey, row.updatedAt, row.deletedAt ?? row.updatedAt);
      if (row.remoteKey !== profile) db.prepare(`DELETE FROM profile_stash WHERE profile_id = ?`).run(row.remoteKey);
      continue;
    }
    const payload = ProfilePayloadSchema.safeParse(await decryptJson({ blob: row.blob, iv: row.iv }, accountPassword, salt));
    if (!payload.success) continue;
    const { name, colour, avatar, pin, position } = payload.data;
    db.prepare(
      `INSERT INTO profiles (id, name, colour, avatar, pin, position, updated_at, deleted_at) VALUES (?, ?, ?, ?, ?, ?, ?, NULL)
       ON CONFLICT(id) DO UPDATE SET name = excluded.name, colour = excluded.colour, avatar = excluded.avatar, pin = excluded.pin,
         position = excluded.position, updated_at = excluded.updated_at, deleted_at = NULL`,
    ).run(row.remoteKey, name, colour, avatar, pin, position, row.updatedAt);
  }

  for (const source of response.sources) {
    // Removed on another device: the caller decides whether this device's copy goes too.
    if (source.deletedAt !== null) {
      await onRemovedSource(source.remoteKey, source.deletedAt);
      continue;
    }
    if (source.label === null || source.credentialsBlob === null || source.credentialsIv === null) continue; // live row always has all three per SyncSourceSchema's refine; defensive skip if ever violated
    const decrypted = await decryptCredentials({ blob: source.credentialsBlob, iv: source.credentialsIv }, accountPassword, salt);
    await onDecryptedSource(source.remoteKey, source.label, decrypted, source.updatedAt);
  }

  // Films, series and positions: a row whose title is not here waits for it (see titleHistory.ts), never holding the cursor.
  const titlesChanged = applyTitleHistory(db, response);
  // Channels: likewise (see channelHistory.ts).
  const channelsChanged = applyChannelHistory(db, response.channelFavourites, response.channelRecents);
  return { changed: titlesChanged || channelsChanged };
}
