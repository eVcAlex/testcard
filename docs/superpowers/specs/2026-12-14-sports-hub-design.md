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

Redesigned 2026-12-14 after the viewer called the rail-and-list version poor: shelves of match cards, laid out like Home, so the
tab looks like the rest of the app and every game shows its two sides at a glance.

- **Hero** at the top: the game to watch now: a live game in one of the viewer's competitions, else their next one, else any live
  game ESPN knows. Competition and venue, both sides with crests, the kick-off or LIVE with the match clock, **Watch** (plays the
  best channel) and **Match details**.
- **Shelves**, in order: **Live now** (games ESPN knows first, shows with no sides last), each of the viewer's competitions (marked
  Pinned, in their order), **Later today**, then every other competition by country and name, then **Other events**.
- **Match card**: LIVE with the clock, or "Today 20:00", "Sat 20 Dec · TBC", "Replay · Today 17:45"; both sides with their crests
  (initials until the crest loads, or when ESPN has none); the competition on mixed shelves; how many channels show it. Scores only
  with scores on.
- **OK on a card** opens the match page. **Hold OK** adds the card's competition to the viewer's competitions, or takes it out.

Any competition can be one of the viewer's. On first open they are seeded by the viewer's country (a UK time zone counts as UK, since
a Fire TV is often set to US English): UK: Premier League, Championship, Scottish Premiership, UEFA competitions; US: NFL, NBA, NHL,
MLB, college football. Hidden competitions, reordering and syncing them like channel favourites come later.

Competitions come from a native competitions table in `core/sports/` (key, name, country, sport, ESPN slug), wider than the Live TV
league lists: every ESPN league we fetch plus the English and Scottish pyramids and cups.

### Match page

Left: competition and venue, both crests and names, "v" (or the score with scores on) and the time or LIVE with the clock. **Watch
on**: every channel showing the game, by its service name ("ESPN+ 005", "NCAAB 01") with its quality (4K, FHD, HD), OK plays it;
the first takes focus. **Show scores / Hide scores**.

Right: **Lineups** from ESPN's game summary once announced (about an hour before the start): each side's formation, the starting
eleven with shirt numbers and positions, the bench. With scores on, **Key moments**: goals and cards with the minute and the team.
Back returns to the card the viewer came from.

Later: **Remind me**, **Watch in Multi view**, **Follow** a side; a formation drawn on a pitch, the stats ESPN gives (possession, shots), each side's last five games and the table.

### Replays

Many slots show a game again under today's date. A slot is a **replay**, never live and never the hero, when its two sides played each
other in the three days before (a finished ESPN game), or when a side played in those days and has no game near the slot's time. A
replay keeps the game's crests and lineups and shows "Replay · Today 17:45". The three days before are fetched from ESPN once.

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
2. **Competitions table** (UK pyramids and cups, ESPN leagues, sports) and the **Sports tab**: day strip, sport chips, rail with All games, Live now, Favourite competitions (seeded by country, any can be added) and Competitions A–Z with live and total counts; games list; OK plays the best channel; hold OK sheet with channels and Remind me.
3. Follow teams (+ sync of teams, favourite and hidden competitions), "Your teams" line, Multi view from the sheet, player banner.
4. ESPN fixtures via the sync worker; scores behind the setting.

Each step: provider test screenshots, the usual suites, strings check.

## Decisions (2026-12-14)

1. Fixtures: ESPN public endpoints, UK and US leagues as listed above.
2. Scores: a setting, off by default.
3. Sports is **its own top tab**, between Live TV and Movies. Live TV stays a channel guide; Sports is organised by game, not channel,
   and has its own rows, follows and settings, which would crowd the guide. A "Sports" category in Live TV still works as today.
