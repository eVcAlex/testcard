# Sports hub (native TV) — design

Status: draft for review, 2026-12-14.

## Goal

A **Sports** tab where a viewer sees what is on now and later today, picks a game, and lands on a channel that is showing it, without
scrolling 5,000 sports channels and 18 event categories.

## What the provider gives us (measured on the user's Xtream account, counts only)

| | |
|---|---|
| Live channels | 8,832 in 96 categories |
| Sports channels (by category or name) | ~4,970 in 58 categories, **10% with a guide id**, none with catch-up |
| Event / PPV categories | 18, holding 2,793 channels, **4% with a guide id** |
| Event channel names carrying a time | 41% |
| … a date | 39% |
| … both sides ("X vs Y", "X @ Y") | 18% |
| Account streams at once | 1 |

So the guide (XMLTV) cannot carry a sports hub on its own, as it can on a cable-style service. **The event channels' own names are the
richest source**, and the national sports channels (Sky Sports, TNT, ESPN, DAZN…) are where a fixtures feed's broadcaster list helps.

## Examples looked at

- **TivEPG** (Apple TV): a Sports Hub of today's fixtures by competition, live scores, team/league favourites synced across devices, fixture
  and goal notifications, and the key part: picking a fixture *searches the playlist and guide for channels showing it, official
  broadcasters first*. Scores are delayed to match the stream so they don't spoil. Data: an unnamed sports API.
- **TIVRA** (Android/Fire TV): "today's games" with live scores for 72 leagues, each matched to the provider's channels by rights holder and
  region; hold OK for the channel list and box score; four games in Multi view.
- **Apple TV app**: live games with scores, favourite teams surface their live games in Up Next, and scores can be switched off.
- **YouTube TV / Fubo**: a sports tab split live vs upcoming, favourite teams, Key Plays and Multiview as the headline features.

What we take: one screen of **live now → later today → by league**; **one press plays the best channel**, hold OK for the others;
**favourite teams**; **reminders**; **Multi view for several games**; **scores off by default** (an IPTV stream runs behind, and a score
can spoil). What we don't: box scores, lineups and stats (a lot of screen for a lean-back TV app, and paid data).

## The screens

### Sports tab (new top tab, between Live TV and Movies)

Rows, top to bottom; an empty row is left out:

1. **Live now** — events on air, soonest-started first. Card: league mark, "Arsenal v Chelsea", "Live · 2nd half" or "Live · started
   19:30", how many channels show it.
2. **Your teams** — upcoming and live games of followed teams (and leagues), next 7 days.
3. **Later today** — by start time; "20:00 · in 2 h".
4. **One row per league with events** — NFL, Premier League, NBA, UFC, F1… in the order the viewer last opened them.
5. **Sports channels** — the existing league lists (`league:<key>`) as tiles, so the 24/7 channels are still a press away.

OK on an event plays the **best channel** (see Matching): HD before SD, an official broadcaster before an event slot, the last one the
viewer picked for this league first. **Hold OK** opens the event sheet.

### Event sheet

The event's channels (best first, quality shown), then: **Remind me** (the existing reminders), **Watch in Multi view** (adds to the
queue), **Follow Arsenal** / **Follow Chelsea** / **Follow Premier League**.

### League page

OK on a league in row 5 (or a league heading): its events for today, tomorrow and the week, then its channels.

### In the player

The banner shows the event title instead of "No programme guide for this channel" when the channel is showing a known event.

## Data

### Phase 1 — from the playlist alone (no outside service)

Built on the device after each import, kept in the database like the tidy lists:

- **Event channels → events.** Parse each event channel's name (in event/PPV categories): league (`leaguesOf`, already used for the league
  lists), the two sides ("vs", "v", "@", "-"), the start time and date with its zone ("8:00 PM ET", "20:00 UK", "(12/14)"), and drop
  placeholders ("No event", empty slots). Channels whose parsed events agree (same league, same sides or title, same start ±30 min) become
  one event with several channels.
- **Guide programmes.** On the 10% of sports channels with guide data, programmes whose titles read as a fixture ("Premier League:
  Arsenal v Chelsea", "Live NFL") become events too, merged with the above.
- An event shows from 2 hours before its start until 4 hours after (its guide end when known); one with no time shows while its channel
  name carries it, under "On now" only if the provider marks it live.
- The parser is pinned by test vectors written in the style of real names (never the provider's actual list).

### Phase 2 — fixtures from a sports data service (optional, needs a decision)

For the big leagues, a fixtures feed adds games that only the national sports channels carry (no event slot), proper start times and,
if wanted, scores. Matching uses the feed's **broadcaster names** against channel names in the viewer's country ("Sky Sports Main
Event", "TNT Sports 1", "ESPN"), plus the event channels from Phase 1.

| Option | Cost | Notes |
|---|---|---|
| ESPN public scoreboard endpoints | free, no key | many leagues, includes broadcasters; undocumented, can change without notice |
| TheSportsDB | free key (30 req/min, results trimmed) or ~$9/month | TV listings per event in the paid tier; commercial use needs the paid plan |
| football-data.org | free key, 12 football competitions | no broadcasters |

Requests carry only league and date (no account, no channel list), go through our sync worker so the key stays off devices and one cached
answer serves every viewer, and refresh every 15 minutes while live games are on.

### Settings

Sports: **Show scores** (off), **Favourite teams** (also from the sheet), **Hide leagues**. Favourite teams and hidden leagues sync like
favourites do.

## Build order

1. **Core:** event-name parser + vectors; `sports_events` table filled after import; merging; queries for each row. (`core/sports/`)
2. **Sports tab** with rows 1, 3, 4, 5; OK plays the best channel; hold OK sheet with channels and Remind me.
3. Follow teams/leagues (+ sync), "Your teams" row, Multi view from the sheet, league page, player banner.
4. Phase 2 feed via the sync worker, if chosen; scores behind the setting.

Each step: provider test screenshots, the usual suites, strings check.

## Open questions

1. Phase 2: use an outside fixtures service at all, and which one?
2. Scores: never, or behind a setting (off by default)?
3. The Sports tab as its own top tab, or a section inside Live TV?
