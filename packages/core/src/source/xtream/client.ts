import { fetchAll } from "../inTurn.js";
import type { Category, Channel, ChannelVariant, Source, SourceAdapter } from "../types.js";
import type { XtreamCredentials } from "./detect.js";
import { groupVariants, numberAcrossCategories, type RawChannelEntry } from "../../normalise/groupVariants.js";
import { fetchResponding } from "../fetchResponding.js";
import { asReplyList } from "./reply.js";

/** Looks up a Source's credentials from wherever the caller is storing secrets (the OS keychain in the desktop app). */
export type CredentialsLookup = (sourceId: string) => Promise<XtreamCredentials>;

interface XtreamCategoryDTO {
  readonly category_id: string;
  readonly category_name: string;
}

interface XtreamLiveStreamDTO {
  readonly stream_id: number;
  readonly name: string;
  readonly category_id: string;
  readonly stream_icon?: string;
  readonly num?: number;
  readonly epg_channel_id?: string;
  readonly tv_archive?: number;
  readonly tv_archive_duration?: number;
}

function idFor(...parts: string[]): string {
  return parts.join(":");
}

/**
 * A whole account's channels in one reply is a few MB; past this it is not read, and the channels are asked for a category at a
 * time instead (as `ALL_LIVE_MAX_CHARS` in the native TV app).
 */
const ALL_LIVE_MAX_CHARS = 6_000_000;

function channelsOf(source: Source, category: Category, dtos: readonly XtreamLiveStreamDTO[]): readonly Channel[] {
  const entries: RawChannelEntry[] = dtos.map((dto) => ({
    sourceId: source.id,
    categoryId: category.id,
    providerStreamId: String(dto.stream_id),
    rawName: dto.name,
    ...(dto.epg_channel_id !== undefined && dto.epg_channel_id !== "" ? { tvgId: dto.epg_channel_id } : {}),
    ...(dto.stream_icon !== undefined && dto.stream_icon !== "" ? { logoUrl: dto.stream_icon } : {}),
    ...(dto.num !== undefined ? { channelNumber: dto.num } : {}),
    ...(dto.tv_archive === 1
      ? { catchup: { type: "xtream", days: dto.tv_archive_duration ?? 0 } }
      : {}),
  }));
  return groupVariants(entries, (key) => idFor(source.id, key));
}

export function createXtreamAdapter(getCredentials: CredentialsLookup): SourceAdapter {
  async function call<T>(source: Source, action: string, params: Record<string, string> = {}, maxChars?: number): Promise<T> {
    if (source.kind !== "xtream") throw new Error(`createXtreamAdapter used with a non-xtream source: ${source.kind}`);
    const credentials = await getCredentials(source.id);
    const url = new URL(`${credentials.baseUrl}/player_api.php`);
    url.searchParams.set("username", credentials.username);
    url.searchParams.set("password", credentials.password);
    url.searchParams.set("action", action);
    for (const [key, value] of Object.entries(params)) url.searchParams.set(key, value);

    const response = await fetchResponding(url.toString());
    if (!response.ok) {
      // The provider's own words ("blocked", "too many connections") are what tell a user why. Never the URL: it carries the login.
      const reason = (await response.text().catch(() => "")).replace(/<[^>]*>/g, " ").replace(/\s+/g, " ").trim().slice(0, 100);
      throw new Error(`Xtream ${action} failed: HTTP ${response.status}${reason === "" ? "" : ` (${reason})`}`);
    }
    if (maxChars === undefined) return (await response.json()) as T;
    const text = await response.text();
    if (text.length > maxChars) throw new Error(`Xtream ${action} reply too large`);
    return JSON.parse(text) as T;
  }

  /**
   * Every live channel in one request, grouped by category: one ~0.3 s reply where a request per category took about 0.8 s each
   * (96 categories: 19 s). Undefined when the provider will not list them all at once (an error, an empty or too large reply), so
   * the caller falls back to a request per category.
   */
  async function allLiveAtOnce(source: Source, categories: readonly Category[]): Promise<(readonly Channel[])[] | undefined> {
    let reply: unknown;
    try {
      reply = await call<unknown>(source, "get_live_streams", {}, ALL_LIVE_MAX_CHARS);
    } catch {
      return undefined;
    }
    if (!Array.isArray(reply) || reply.length === 0) return undefined;
    const byCategory = new Map<string, XtreamLiveStreamDTO[]>();
    for (const dto of reply as XtreamLiveStreamDTO[]) {
      const key = String(dto.category_id);
      const list = byCategory.get(key);
      if (list === undefined) byCategory.set(key, [dto]);
      else list.push(dto);
    }
    return categories.map((category) => channelsOf(source, category, byCategory.get(category.providerId) ?? []));
  }

  return {
    kind: "xtream",

    async fetchCategories(source) {
      const reply = await call<unknown>(source, "get_live_categories");
      const dtos = asReplyList<XtreamCategoryDTO>(reply, "its channels");
      return dtos.map(
        (dto): Category => ({
          id: idFor(source.id, dto.category_id),
          sourceId: source.id,
          providerId: dto.category_id,
          rawName: dto.category_name,
        }),
      );
    },

    async fetchChannels(source, category) {
      const dtos = await call<XtreamLiveStreamDTO[]>(source, "get_live_streams", {
        category_id: category.providerId,
      });
      return channelsOf(source, category, dtos);
    },

    async buildStreamUrl(source, variant: ChannelVariant) {
      if (source.kind !== "xtream") throw new Error("buildStreamUrl(xtream) used with a non-xtream source");
      const credentials = await getCredentials(source.id);
      // Standard Xtream live stream URL shape; container is usually .ts for live channels.
      return `${credentials.baseUrl}/live/${credentials.username}/${credentials.password}/${variant.providerStreamId}.ts`;
    },

    async probeEpgUrl(source) {
      if (source.kind !== "xtream") return undefined;
      // Full XMLTV for the account. Credential-bearing — the caller fetches it and must not
      // persist or log it (same contract as buildStreamUrl).
      const credentials = await getCredentials(source.id);
      const url = new URL(`${credentials.baseUrl}/xmltv.php`);
      url.searchParams.set("username", credentials.username);
      url.searchParams.set("password", credentials.password);
      return url.toString();
    },

    async *importAll(source) {
      // Each call below is already a cheap, independent player_api.php request — unlike the
      // M3U adapter there's no whole-playlist re-fetch to avoid, so this is a thin wrapper. A few at once.
      const categories = await this.fetchCategories(source);
      const atOnce = await allLiveAtOnce(source, categories);
      const pages =
        atOnce !== undefined
          ? categories.map((category, at) => ({ category, channels: atOnce[at] ?? [] }))
          : await fetchAll(categories, async (category) => ({ category, channels: await this.fetchChannels(source, category) }));
      // Numbered from 1 in every category by many panels: give back the numbers of the provider's full list.
      const numbered = numberAcrossCategories(pages.map((page) => page.channels));
      yield* pages.map((page, at) => ({ category: page.category, channels: numbered[at] ?? page.channels }));
    },
  };
}

/** Fetches the next `limit` programmes for a single stream (now and next by default). Kept separate from SourceAdapter — it's read on demand per row, not during import. */
export async function fetchShortEpg(
  source: Source,
  streamId: string,
  getCredentials: CredentialsLookup,
  limit = 2,
): Promise<{ readonly title: string; readonly start: Date; readonly end: Date }[]> {
  if (source.kind !== "xtream") throw new Error("fetchShortEpg used with a non-xtream source");
  const credentials = await getCredentials(source.id);
  const url = new URL(`${credentials.baseUrl}/player_api.php`);
  url.searchParams.set("username", credentials.username);
  url.searchParams.set("password", credentials.password);
  url.searchParams.set("action", "get_short_epg");
  url.searchParams.set("stream_id", streamId);
  url.searchParams.set("limit", String(limit));

  const response = await fetchResponding(url.toString());
  if (!response.ok) return [];
  const body = (await response.json()) as {
    epg_listings?: readonly { title: string; start_timestamp: string; stop_timestamp: string }[];
  };

  return (body.epg_listings ?? []).map((listing) => ({
    title: base64Decode(listing.title),
    start: new Date(Number(listing.start_timestamp) * 1000),
    end: new Date(Number(listing.stop_timestamp) * 1000),
  }));
}

// Xtream base64-encodes EPG text fields. Uses the web-standard atob (available globally in
// Node 18+ and in the renderer) rather than Buffer, so this file stays portable.
export function base64Decode(value: string): string {
  try {
    const binary = atob(value);
    const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0));
    return new TextDecoder("utf-8").decode(bytes);
  } catch {
    return value;
  }
}
