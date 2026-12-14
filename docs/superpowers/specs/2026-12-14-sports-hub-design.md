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

### Phase 2 — fixtures from ESPN (decided)

For the big leagues, a fixtures feed adds games that only the national sports channels carry (no event slot), proper kick-off times
and scores. Source: **ESPN's public scoreboard endpoints** (free, no key, undocumented). Checked 2026-12-14, these return fixtures for:

- **UK & Ireland:** Premier League, Championship, League One, League Two, FA Cup, Carabao Cup; Scottish Premiership, Championship,
  League One, League Two, Scottish Cup, League Cup; Welsh, Northern Irish and Irish top flights; Champions League, Europa League;
  rugby (Gallagher Prem, URC, Six Nations); F1.
- **US:** NFL, college football, NBA, NHL, MLB, MLS, UFC.

What we learnt:

- Ask **one date per request** (`?dates=YYYYMMDD`); a date range comes back empty. Today plus the next 3 days per followed league.
- ESPN's broadcaster list is **US channels** (USA Network, Peacock, Paramount+); Scottish games have none. So "where to watch" comes from
  the viewer's own provider: team names matched against Phase 1 event channels and guide programmes, then national sports channels by
  league ("Sky Sports", "TNT Sports", "Premier Sports" for UK football) as a fallback. ESPN broadcasters are used only for US leagues.
- It is unofficial: if a request fails or the shape changes, the tab falls back to Phase 1 alone, with no error to the viewer.

Rejected: Live Soccer TV (best per-country listings, but no API and pages are behind a bot check); TheSportsDB (per-country TV
listings only on the paid key: 1 row on the free key); football-data.org (football only, no broadcasters). TheSportsDB's paid key
could be an optional add-on later for "UK: Sky Sports Main Event" on the event sheet.

Requests carry only league and date (no account, no channel list), go through our sync worker so one cached answer serves every
viewer, and refresh every 15 minutes while live games are on.

### Settings

Sports: **Show scores** (off by default; on shows live scores and results on cards and in the banner), **Favourite teams** (also from
the sheet), **Hide leagues**. Favourite teams and hidden leagues sync like favourites do.

## Build order

1. **Core:** event-name parser + tests; merging; queries for each row (`core/sports/`). Done: built on demand from the channel table (no new table: 0.3 s for 3,656 slots on a PC), each service's time zone learnt from ESPN fixtures (default US Eastern). Real provider: 975 games, 100 on two or more channels.
2. **Sports tab** with rows 1, 3, 4, 5; OK plays the best channel; hold OK sheet with channels and Remind me.
3. Follow teams/leagues (+ sync), "Your teams" row, Multi view from the sheet, league page, player banner.
4. ESPN fixtures via the sync worker; scores behind the setting.

Each step: provider test screenshots, the usual suites, strings check.

## Decisions (2026-12-14)

1. Fixtures: ESPN public endpoints, UK and US leagues as listed above.
2. Scores: a setting, off by default.
3. Sports is **its own top tab**, between Live TV and Movies. Live TV stays a channel guide; Sports is organised by game, not channel,
   and has its own rows, follows and settings, which would crowd the guide. A "Sports" category in Live TV still works as today.
