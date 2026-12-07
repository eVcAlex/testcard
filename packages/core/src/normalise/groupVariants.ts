import type { Channel, ChannelVariant } from "../source/types.js";
import { channelDisplayName } from "./displayName.js";
import { dropOfflineMark, parseName } from "./parseName.js";

/** The shape a source adapter hands in before quality-variant grouping. */
export interface RawChannelEntry {
  readonly sourceId: string;
  readonly categoryId: string;
  readonly providerStreamId: string;
  readonly rawName: string;
  readonly logoUrl?: string;
  readonly channelNumber?: number;
  readonly tvgId?: string;
  readonly catchup?: { readonly type: string; readonly days: number };
}

/**
 * Turns raw playlist entries into Channels, one per name the provider lists: "TNT Sports 1 (1080p50)" and
 * "TNT Sports 1 (720p25)" are two Channels, as are "Sky Sports Main Event ᵁᴴᴰ" and "Sky Sports Main Event", so the
 * viewer sees and picks every quality the provider offers. Entries with the very same name (the provider listing one
 * stream twice) are Variants of one Channel, and an "(OFFLINE)" entry joins the Channel of the same name, or else the
 * family's lead (below).
 *
 * Ids: the family key is (sourceId, categoryId, normalisedName, country), which is what ids keyed on when every quality
 * was folded into one Channel. The family's lead — the Channel holding its best-quality stream, which is what that one
 * Channel used to play — keeps the family key, so existing Favourites and synced keys still point at it. Every other
 * Channel of the family keys on the family key plus its own name. Two genuinely different channels that happen to
 * normalise to the same name in different categories are kept separate (categoryId is part of the key).
 *
 * `makeId` lets callers inject deterministic id generation (e.g. content-hash based, so
 * ids are stable across a re-import of the same playlist) instead of random ids.
 */
export function groupVariants(
  entries: readonly RawChannelEntry[],
  makeId: (key: string) => string = (key) => key,
): Channel[] {
  // family key -> name -> the entries listed under that name, in playlist order.
  const families = new Map<string, Map<string, { entry: RawChannelEntry; parsed: ReturnType<typeof parseName> }[]>>();
  const offline: { familyKey: string; name: string; entry: RawChannelEntry; parsed: ReturnType<typeof parseName> }[] = [];

  for (const entry of entries) {
    const parsed = parseName(entry.rawName);
    const familyKey = [entry.sourceId, entry.categoryId, parsed.normalised, parsed.country ?? ""].join("\u0000");
    const name = dropOfflineMark(entry.rawName);
    let family = families.get(familyKey);
    if (family === undefined) {
      family = new Map();
      families.set(familyKey, family);
    }
    if (parsed.isOffline) {
      offline.push({ familyKey, name, entry, parsed });
      continue;
    }
    const listed = family.get(name);
    if (listed) listed.push({ entry, parsed });
    else family.set(name, [{ entry, parsed }]);
  }

  // The lead of each family: the name holding its best stream, the first listed on a tie.
  const leads = new Map<string, string>();
  for (const [familyKey, family] of families) {
    let lead: string | undefined;
    let leadRank = -Infinity;
    for (const [name, listed] of family) {
      const rank = Math.max(...listed.map(({ parsed }) => qualityRank(parsed.quality)));
      if (rank > leadRank) {
        lead = name;
        leadRank = rank;
      }
    }
    if (lead !== undefined) leads.set(familyKey, lead);
  }

  // An offline entry goes with the live entries of its own name, else with its family's lead, else stands alone.
  for (const item of offline) {
    const family = families.get(item.familyKey)!;
    const target = family.has(item.name) ? item.name : (leads.get(item.familyKey) ?? item.name);
    const listed = family.get(target);
    if (listed) listed.push({ entry: item.entry, parsed: item.parsed });
    else {
      family.set(target, [{ entry: item.entry, parsed: item.parsed }]);
      if (!leads.has(item.familyKey)) leads.set(item.familyKey, target);
    }
  }

  const channels: Channel[] = [];
  for (const [familyKey, family] of families) {
    // The family's first non-empty tvg-id, for a quality the provider left without one: they are one channel's guide.
    const familyTvgId = [...family.values()].flat().find(({ entry }) => entry.tvgId !== undefined && entry.tvgId !== "")?.entry.tvgId;
    for (const [name, listed] of family) {
      const key = name === leads.get(familyKey) ? familyKey : `${familyKey}\u0000${name}`;
      const variants: ChannelVariant[] = [];
      for (const { entry, parsed } of listed) {
        const variant: ChannelVariant = {
          // Scoped to the channel, not just the stream URL: playlists routinely list the same URL under several
          // group-titles (and point dead channels at a shared placeholder URL), which land in different channels
          // here — a URL-only id would collide across them.
          id: makeId(`variant:${key}:${entry.providerStreamId}`),
          sourceId: entry.sourceId,
          providerStreamId: entry.providerStreamId,
          ...(parsed.quality !== undefined ? { quality: parsed.quality } : {}),
          isOffline: parsed.isOffline,
        };
        // The same URL can also appear twice under one name; keep one variant per id.
        if (!variants.some((v) => v.id === variant.id)) variants.push(variant);
      }
      // First non-empty tvg-id wins: providers routinely leave it blank on the duplicate that happens to be listed
      // first, so the first entry isn't reliably the one carrying it.
      const tvgId = listed.find(({ entry }) => entry.tvgId !== undefined && entry.tvgId !== "")?.entry.tvgId ?? familyTvgId;
      const { entry, parsed } = listed[0]!;
      channels.push({
        id: makeId(`channel:${key}`),
        sourceId: entry.sourceId,
        categoryId: entry.categoryId,
        // Stored for display and search; ids key on parseName and the listed name, never on this.
        normalisedName: channelDisplayName(entry.rawName),
        rawName: entry.rawName,
        ...(parsed.country !== undefined ? { country: parsed.country } : {}),
        ...(entry.logoUrl !== undefined ? { logoUrl: entry.logoUrl } : {}),
        ...(entry.channelNumber !== undefined ? { channelNumber: entry.channelNumber } : {}),
        ...(tvgId !== undefined ? { tvgId } : {}),
        variants: sortVariantsByQuality(variants),
        ...(entry.catchup !== undefined ? { catchup: entry.catchup } : {}),
      });
    }
  }
  return channels;
}

/**
 * Channel numbers across a source's categories, fetched one category at a time. Many panels number each category's
 * reply from 1 again, so every category has a channel 1. When at least two categories start at 1, each category's
 * numbers are moved up past the highest number of the categories before it, in the provider's order, which gives
 * back the numbers of the provider's own full list. Numbers that are already unique across the source are kept.
 */
export function numberAcrossCategories<T extends { readonly channelNumber?: number }>(pages: readonly (readonly T[])[]): T[][] {
  const lowest = pages.map((channels) => Math.min(...channels.flatMap((c) => (c.channelNumber === undefined ? [] : [c.channelNumber]))));
  if (lowest.filter((n) => n === 1).length < 2) return pages.map((channels) => [...channels]);
  let offset = 0;
  return pages.map((channels) => {
    let highest = 0;
    const renumbered = channels.map((channel) => {
      if (channel.channelNumber === undefined) return channel;
      highest = Math.max(highest, channel.channelNumber);
      return { ...channel, channelNumber: channel.channelNumber + offset };
    });
    offset += highest;
    return renumbered;
  });
}

/** Highest resolution/framerate first, so the default-selected variant is the best one. */
function sortVariantsByQuality(variants: readonly ChannelVariant[]): ChannelVariant[] {
  return [...variants].sort((a, b) => qualityRank(b.quality) - qualityRank(a.quality));
}

function qualityRank(quality: string | undefined): number {
  if (quality === undefined) return -1;
  const match = /(\d{3,4})p(\d{0,3})/.exec(quality);
  if (match?.[1] !== undefined) {
    const height = Number(match[1]);
    const fps = match[2] ? Number(match[2]) : 0;
    return height * 1000 + fps;
  }
  const named: Record<string, number> = { "4k": 2160000, uhd: 2160000, fhd: 1080000, hd: 720000, sd: 480000 };
  return named[quality] ?? 0;
}
