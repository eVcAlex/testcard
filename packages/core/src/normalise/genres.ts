/**
 * How the advisory category genre from classifyCategory is shown. Kept as plain
 * data (and a string-keyed map, not an import of core's `Genre` type) so the renderer never pulls a
 * value from the core barrel — see MoviesView.tsx on why that crashes.
 */
export const GENRE_LABELS: Readonly<Record<string, string>> = {
  sports: "Sports",
  kids: "Kids & family",
  news: "News",
  documentary: "Documentary",
  music: "Music",
  reality: "Reality & lifestyle",
  comedy: "Comedy",
  drama: "Drama",
  action: "Action & adventure",
  horror: "Horror & thriller",
  scifi: "Sci-fi & fantasy",
  romance: "Romance",
  animation: "Animation & anime",
  holiday: "Holiday",
  crime: "Crime & mystery",
};

/**
 * The streaming services that get a row of their own on the Movies and Series pages, keyed by classifyCategory's
 * `service`. Sports services (DAZN, ESPN) are left out: their categories are live events, not a catalogue.
 */
export const SERVICE_LABELS: Readonly<Record<string, string>> = {
  netflix: "Netflix",
  "disney+": "Disney+",
  prime: "Prime Video",
  apple: "Apple TV+",
  hbo: "HBO",
  "paramount+": "Paramount+",
  peacock: "Peacock",
  hulu: "Hulu",
  "discovery+": "Discovery+",
  viaplay: "Viaplay",
  "osn+": "OSN+",
  showtime: "Showtime",
  nickelodeon: "Nickelodeon",
  sky: "Sky",
  bbc: "BBC",
};

/**
 * A provider's genre words for one title ("Crime, Mystery", "Sci-Fi &amp; Fantasy", "Drame") turned into the keys of
 * GENRE_LABELS. Each word is matched whole after lower-casing, so an unknown word is simply dropped.
 */
const TITLE_GENRE_WORDS: Readonly<Record<string, string>> = {
  drama: "drama", drame: "drama", dramma: "drama", soap: "drama",
  comedy: "comedy", "comédie": "comedy", comedia: "comedy", commedia: "comedy", komedi: "comedy", sitcom: "comedy",
  action: "action", adventure: "action", aventure: "action", aventura: "action", war: "action", western: "action",
  "sci-fi": "scifi", "science fiction": "scifi", "science-fiction": "scifi", fantasy: "scifi", fantastique: "scifi",
  animation: "animation", anime: "animation", animasyon: "animation",
  documentary: "documentary", documentaire: "documentary", documental: "documentary", belgesel: "documentary", history: "documentary",
  crime: "crime", crimen: "crime", mystery: "crime", "mystère": "crime", misterio: "crime", gizem: "crime",
  horror: "horror", thriller: "horror", suspense: "horror",
  reality: "reality", talk: "reality",
  kids: "kids", family: "kids", children: "kids",
  news: "news",
  romance: "romance", romantic: "romance",
  music: "music", musical: "music",
};

/**
 * The genre keys of one series, from the genre text Xtream's get_series list gives each title, stored the way
 * `series.genres` holds them: space-separated with a space at each end (" drama crime "), so `LIKE '% crime %'` finds
 * one. Null when none is recognised.
 */
export function titleGenres(raw: unknown): string | null {
  if (typeof raw !== "string") return null;
  const words = raw.toLowerCase().replace(/&amp;/g, "&").split(/[,/|&;]| and /);
  const keys: string[] = [];
  for (const word of words) {
    const key = TITLE_GENRE_WORDS[word.trim()];
    if (key !== undefined && !keys.includes(key)) keys.push(key);
  }
  return keys.length > 0 ? ` ${keys.join(" ")} ` : null;
}

/** Adult categories stay browsable by their own name but are never promoted to a top-level filter. */
export interface GenreOption {
  readonly genre: string;
  readonly label: string;
  readonly count: number;
}

/**
 * The genres actually present in a list of categories, biggest first, with how many items each
 * holds. Empty (so the filter row is hidden) unless there are at least two — one genre is no filter.
 */
export function genreOptions(categories: readonly { genre: string | null; count: number }[]): GenreOption[] {
  const totals = new Map<string, number>();
  for (const category of categories) {
    if (category.genre === null || GENRE_LABELS[category.genre] === undefined) continue;
    totals.set(category.genre, (totals.get(category.genre) ?? 0) + category.count);
  }
  const options = [...totals].map(([genre, count]) => ({ genre, label: GENRE_LABELS[genre] as string, count }));
  options.sort((a, b) => b.count - a.count || a.label.localeCompare(b.label));
  return options.length >= 2 ? options : [];
}
