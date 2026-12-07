/**
 * IPTV providers prefix every title with a catalogue tag ("4K-TOP - Corina (2025)", "EN| Corina") and suffix the
 * year and tags ("[MULTI-SUB]"). None of it belongs in the title a person reads: the year is metadata, and a 4K tag
 * is the only prefix worth surfacing.
 */
export interface TitleParts {
  readonly title: string;
  readonly year: string | null;
  readonly is4k: boolean;
}

/** "4K-TOP - ", and the pipe form most panels use: "EN| ", "EN |", "4K-EN|". */
const PREFIX = /^([A-Z0-9][A-Z0-9+&]*(?:-[A-Z0-9+&]+)*)(?:\s+-\s+|\s*\|\s*)/;
const YEAR = /\s*\((\d{4})\)\s*$/;
/** The year written after a dash instead of in brackets, as many panels do: "Heat - 1995". */
const DASH_YEAR = /\s+-\s+((?:19|20)\d{2})\s*$/;
/** A trailing country tag, "(US)" or "(IT)", which providers put after the year. */
const COUNTRY = /\s*\([A-Z]{2,3}\)\s*$/;
/** A trailing tag in square brackets: "[MULTI-SUB]", "[4K]", "[EVENT ONLY]". */
const BRACKET_TAG = /\s*\[([^[\]]*)\]\s*$/;

/** The trailing country and bracket tags taken off, in whatever order they come; whether one said 4K. */
function dropTrailingTags(text: string): { rest: string; is4k: boolean } {
  let rest = text;
  let is4k = false;
  for (;;) {
    const bracket = BRACKET_TAG.exec(rest);
    if (bracket !== null && bracket.index > 0) {
      if (/\b4K\b/i.test(bracket[1] ?? "")) is4k = true;
      rest = rest.slice(0, bracket.index);
      continue;
    }
    const country = COUNTRY.exec(rest);
    if (country !== null && country.index > 0) {
      rest = rest.slice(0, country.index);
      continue;
    }
    return { rest, is4k };
  }
}

export function splitTitle(name: string): TitleParts {
  let rest = name.trim();
  let is4k = false;

  const prefix = PREFIX.exec(rest);
  if (prefix && prefix[1] !== undefined && prefix[1].length <= 12) {
    is4k = prefix[1].includes("4K");
    rest = rest.slice(prefix[0].length);
  }

  const before = dropTrailingTags(rest);
  rest = before.rest;

  let year: string | null = null;
  const yearMatch = YEAR.exec(rest) ?? DASH_YEAR.exec(rest);
  if (yearMatch && yearMatch[1] !== undefined) {
    year = yearMatch[1];
    rest = rest.slice(0, yearMatch.index);
  }

  // A tag can sit before the year too: "Dune [4K] (2021)".
  const after = dropTrailingTags(rest);
  rest = after.rest;

  return { title: rest.trim() || name.trim(), year, is4k: is4k || before.is4k || after.is4k };
}
