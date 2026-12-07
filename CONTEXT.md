# Testcard — domain context

A dark, watermark-free IPTV player for Windows. Talks to Xtream Codes and M3U providers,
plays back through an embedded `mpv`, stores everything locally.

## Glossary

- **Source** — one configured provider account (an Xtream login, or a plain M3U + optional
  XMLTV URL). A user may have several, managed from their own full-pane "Sources" screen (a
  sidebar tab, not a dialog) rather than a dialog or a sidebar row. Editable and removable in
  place: an edit keeps the same internal id, so Favourites/Recents survive it; `kind` (Xtream
  vs M3U) can never change on an existing Source — there's no UI for it, and it isn't a
  supported edit. Adding one offers two entry paths (an M3U/M3U8 URL or a pasted Xtream
  `get.php` link, vs. structured Xtream host/username/password fields) that both still end up
  as the same normalised shape below; the app never special-cases "Xtream" vs "M3U" outside
  `packages/core/src/source/`.
- **Source pick** — on the TV app, which Source every page shows: "All sources" (the default) or one. A single
  setting for Home, Live TV, Movies, Series and Search, your own rows (Continue watching, favourites, pins)
  included; kept on the device across launches, not synced. Chosen from a list under the nav bar's Source button,
  which only appears with two or more Sources.
- **Caption preferences** — on the TV app, how captions look (size, colour, background, edge) and whether films
  and episodes start with them on, in a chosen language (never another: wrong-language captions are worse than none).
  Kept on the device, not synced, beside the Source pick; set from the Settings tab or the player's captions panel.
  The look reaches the native player through a `captionStyle` prop added by `patches/expo-video@57.0.4.patch`.
  expo-video ships a precompiled Android library that would ignore the patch, so `apps/mobile/package.json` has
  autolinking build it from source (`buildFromSource`).
- **Profile** — one person who watches, on the account (synced, encrypted), so it is on every device. Each has their
  own Continue watching, favourites, recents and progress (synced under `p.<id>.` keys; Main, the account's own
  profile, keeps the plain keys older devices used), and on each TV their own Home pins and caption and audio
  settings. Rows are swapped in and out of the usual tables rather than keyed by profile. The desktop app switches
  profiles too, but treats the PC as trusted: it never prompts for a PIN, and its own UI never sets one — that stays
  a TV setting. See `docs/adr/0011-tv-profiles.md`.
- **Player options row** — below the TV player's transport keys, reached with Down: Audio (the soundtrack, whose
  language is picked again on the next film), Picture (Fit, Fill or Stretch, kept per channel) and Speed (never kept).
- **Next episode offer** — when an episode ends, the next one is offered and starts after a short countdown. There is
  no Skip intro or Watch credits: guessed from the viewer's own skips, they came up mid-episode, so they were removed.
- **Update offer** — a new Fire TV build is offered in a dialog listing what changed (the commit subjects since the
  build before), checked shortly after launch and every six hours unless switched off. See ADR 0010.
- **Channel** — one logical live-TV channel as a human thinks of it — "TNT Sports 1". Has a
  **stable internal id** that survives playlist refreshes, independent of whatever id the
  provider assigns.
- **Web player** — Testcard in a browser at `/watch` (ADR 0015), for iPhone and any computer without the app. Signs in with the account and opens
  the sources in the browser; video goes through the Worker's `/watch/p` proxy because browsers cannot call providers. Off until `WEB_PLAYER` is
  "on". Browses live, films and series, with favourites, recents, resume and profiles synced with the apps; no local catalogue, and a daily streaming cap per account.
- **Channel Variant** — one concrete stream a provider offers for a Channel — a specific
  resolution/framerate ("1080p50", "720p25") each with its own provider stream id and URL.
  A Channel has one or more Variants: the entries a provider lists under the very same name
  (one stream listed twice). Each quality a provider lists ("TNT Sports 1 (1080p50)",
  "TNT Sports 1 (720p25)", "Sky Sports Main Event ᵁᴴᴰ") is its own Channel, so the viewer sees and
  picks every one; an "(OFFLINE)" entry joins the Channel of its name, or else the family's lead.
  The qualities of one channel form a family keyed on the Normalised name; the family's lead (its
  best stream) keeps the family key as its id, which is what ids were when a family was one Channel.
- **Multi view** — several live channels on one screen, on the TV app (ADR 0014). The pick is made one channel at a time from the Live
  TV guide's channel sheet. How many pictures play is `planTiles`: the device's cap (memory and hardware decoder), and per source the
  streams its account has free; each picture plays the Variant that fits its size, and one with sound (the others are muted with
  their audio track off). A picture that keeps stalling is lowered, then stopped, by `TileGovernor`. Up to four pictures. **Layouts** (`MultiLayout`) are
  the screen variants; the choice is kept on the device. Channels can be added or swapped from inside the view.
- **Channel feed** — one way to play a Channel when its first Variant won't: its other Variants,
  then the same channel listed elsewhere in the same Country ("BBC One 4K" → "BBC One HD"),
  matched on the Display name less its quality words (`listChannelFeeds`). Worked out when
  playback needs it; never stored, and never merges Channels in lists.
- **Category** — a provider's `group-title` (Xtream: `get_live_categories`), e.g.
  `UK| TNT Sports`. Raw categories are flat strings; the sidebar tree in the UI is a
  presentation-layer grouping by parsed **Country** prefix, not a separate domain concept.
  Shown as `categoryDisplayName`: the tidied name with the provider's first real emoji kept in front ("⚽ Sports",
  "🇬🇧 Movies"); text-style symbols (★ ● ✓) are decoration and go. The desktop app bundles a flags-only font, since
  Windows draws flag emoji as letters.
- **Category classification** — advisory metadata (`genre`, `language`, `service`, `tags`) derived
  from a Category's name by the pure `classifyCategory` rules and stored beside the untouched
  provider name. Never authoritative: unknown is `null`, and flags like `junk`/`separator` mark
  rather than hide. Recomputed on open when `CLASSIFIER_VERSION` changes. TypeSafe/Jev is used
  only by the developer to audit these rules — never at runtime. See
  `docs/adr/0007-category-classification-and-dev-time-ai.md`.
- **M3U films and episodes** — an M3U playlist is flat, so `classifyEntry` (`source/m3u/classifyEntry.ts`)
  decides per entry whether it is live, a film or an episode from the stream URL (`/movie/`,
  `/series/`, a video-file extension, never `/live/`) and an `S01E02` / `1x02` marker in the title.
  Films and episodes are stored in the same `movies` / `series` / `seasons` / `episodes` tables as
  Xtream VOD, with the direct stream URL as `provider_stream_id` / `provider_episode_id`, ids derived
  from the title (so a rotating token never orphans a favourite) and no lazy detail fetch. Anything
  unrecognised stays a live channel. See `docs/adr/0008-m3u-films-and-episodes.md`.
- **Country** — parsed from a leading `XX|` prefix on a category name (`UK|`, `CA|`), when
  present. Absent for categories with no such prefix — those sit outside the country tree.
- **Normalised name** — a Channel's name with unicode styling stripped (`ᵁᴴᴰ`,
  `ᴳᴬᴺᴶᴬ`, `ᴴᴰᴿ`, etc.), the quality suffix that identifies a Variant removed, and the
  country prefix separated out (`parseName`). Channel families and ids key on it, so
  its rules are frozen: changing them would move ids and orphan Favourites.
- **Display name** — how a Channel or Category name is shown and searched (`displayName`),
  written to cope with any provider's house style: country/language prefixes in any
  bracket or separator, borders and emoji, fancy lettering, branding tags and SHOUTING
  tidied away; quality tags kept, a "(720p25)"-style one put back at the end. Stored in `channels.normalised_name` (the column predates
  the split) and redone on open when `DISPLAY_NAME_VERSION` changes; never part of an id.
- **Now/Next** — the current and following Programme for a Channel, resolved from EPG data
  at read time (`nowNextForChannels` / `resolveNowNext`). Not stored as its own concept;
  derived from `Programme` rows by time. Drives the channel-card second line + progress bar.
- **Programme** — one EPG entry for a Channel: title, start, end, description. Imported from
  XMLTV on source refresh (`importEpg`), keyed to Channels by `tvg_id`. Crosses IPC as
  `ProgrammeLite` (unix-ms `startMs`/`endMs`, never a `Date`). The Xtream per-channel
  `get_short_epg` path exists (`fetchShortEpg`) but is not yet wired.
- **Guide** — the timeline view: channels down a sticky gutter, a scrolling time axis, and
  `Programme` blocks on a px-per-minute scale. `epg.window(channelIds, from, to)` feeds it.
- **Category rail** — on the Fire TV Live TV guide, the strip at the left
  listing Favourites, Recently watched, the categories and All channels; Left from the guide's first block opens it
  over the grid.
- **Dead channel** — a Variant that returns no stream data within the 10s playback timeout.
  Expected and frequent at 18k-channel scale; a designed UI state ("Channel didn't
  respond"), not an error.
- **Refresh** — re-fetching a Source's channel/category data, then its EPG. Channels are
  **diff-and-merge** against existing ones (matched by stable internal id), never a
  destructive rebuild — Favourites and Recents survive a renumber/rename. EPG is
  delete-then-insert per source (see `docs/adr/0003`), best-effort: a bad guide URL never
  fails the channel refresh. The EPG URL is the user's explicit one, else auto-detected
  (M3U `url-tvg` header / Xtream `xmltv.php`). The explicit one syncs, inside the source's sealed
  record (`epgUrl`; null for none, absent from older devices). Manual by default; a Source may also set a
  `refresh_interval_hours` (Off/6h/12h/24h), checked every 15 minutes by a background
  scheduler (`main/refreshScheduler.ts`) that's guarded against double-running a Source
  that's already mid-refresh.
- **Tidy playlist** — the same per-source switch ("Tidy playlist and improve TV guide", `sources.epg_optimise`) also adds a **TV Guide** list per
  country to the Live TV rail: the channels with real listings, every copy of a station one after another with the best quality first, over the provider's own groups
  (never rewriting them). See `docs/adr/0021-tidy-playlist.md`.
- **Guide matching** — an optional per-source switch ("Tidy playlist and improve TV guide", `sources.epg_optimise`) that also links channels whose
  `tvg-id` is missing or unknown to the guide channel that is plainly the same one (`matchGuide`), by cleaned name and country. Never
  changes channels or streams; an ambiguous channel is left unlinked. See `docs/adr/0018-guide-matching-by-name.md`.
- **Favourite** — a user-starred Channel. Survives Refresh (see above).
- **Recent** — a Channel the user has played, most-recent-first. Survives Refresh.

## Key decisions

- Playback goes through an embedded `mpv.exe` child process (`--wid` + JSON IPC), not
  Chromium's `<video>` / `mpegts.js`, because the provider serves HEVC video and E-AC-3
  audio on its primary channels — codecs Electron's bundled Chromium does not decode.
  See `docs/adr/0001-mpv-playback-engine.md`.
- `packages/core` has zero dependency on Electron or React. It is the only part of this
  codebase a future Android/Firestick app would reuse — everything else in `apps/desktop`
  is assumed to be rewritten for that platform.
- mpv renders into a **frameless transparent child window** docked over the picture, not a
  child HWND inside the main window — DirectComposition was occluding it. A second such
  window carries the on-video overlay controls. See `docs/adr/0002-video-region-window.md`.
- **Visual language:** "Mist" — a cool-neutral, restrained palette (a quiet teal `--accent`,
  never the old hot pink) laid out as a left sidebar (nav + a scrolling category list), a
  full-width multi-column channel grid, light + dark themes (default dark), and a fullscreen
  player view. Type is bundled Inter (self-hosted woff2). Channel cards show now/next + a
  progress bar from EPG; a timeline Guide tab shows the full grid. Tokens follow a shadcn-style
  semantic pair model (`--background`/`--foreground`, `--card`, `--border`,
  `--accent`/`--accent-foreground`, `--ring`) in `packages/theme/tokens.css`, plus a small
  motion-token layer (`--dur-1/2/3`, `--ease-spring`) for a few hand-ported micro-interactions
  (spring-press buttons, a gliding focus ring, a logo-loading shimmer). See
  `docs/adr/0006-theme-system.md`.
- **EPG import** streams XMLTV on source refresh, batched to keep the app responsive, with
  progress pushed on `IPC_TASK_CHANNEL`. See `docs/adr/0003-epg-import.md`. The parser is plain
  JavaScript (sax's callback parser, fflate's gunzip, gzip told by its magic bytes) so the TV app
  runs it too: `playback/guideImport.ts` reads each source's guide in the background after an
  import and when it is 12 hours old or its address changed, keeping 36 hours ahead. Now/next and
  the guide grid read the imported guide first and fall back to Xtream's `get_short_epg`.
- **Hidden** — a category or channel the viewer hid (`sync/hidden.ts`): left out of every list, row,
  search and the channels the player steps through, on all devices (the set rides in the source's
  sealed record, like pins; account-wide, not per profile). Settings → Hidden brings one back.
- **Copies of a title** — the same dated title in another quality or source (`titleKey`). Lists
  show it once; its page offers "Other versions"; playing a film tries the copies in turn, 4K
  and the first source first (`listMoviePlayOrder`), moving on when one never really starts.
  A series page fills a season its copy lists empty, or lacks, from up to three other copies
  (`withBorrowedSeasons`); empty seasons are not shown.
- **Channel history** — favourite and recently watched channels sync like films' (worker tables
  `channel_favourites` / `channel_recents`, per profile under `p.<id>.`), favourites with their
  order (`favourites.position`). A channel's account key is `ch.` + a 64-bit hash of its
  source's key and the provider's channel key (`sync/channelHistory.ts`). A row for a channel
  not imported here waits in `pending_channel_sync` (30 days) instead of holding the cursor.
- **Waiting title history** — a synced film or series favourite, recent or position for a title
  this device does not have (a source not imported here, or an episode of a series not opened
  here yet) waits in `pending_title_sync` (90 days) and applies once the title arrives
  (`sync/titleHistory.ts`). The pull cursor always moves on to the server's.
- **Source identity** — an Xtream source's `base_url` is the address its history is matched by
  (its key on the account and every title's key derive from it): the one it was added with,
  synced as `keyHost`. Editing the server changes only the stored login (what is connected to),
  so a provider that moves keeps its favourites and progress. A playlist keeps its key likewise.
- **Backup server addresses** — `sources.backup_urls` (synced as `backupHosts`): other addresses
  for the same login. When the connected one cannot be reached (before a refresh, a failed play
  or episode load, and after launch), the first that answers is used (`state/hosts.ts`) until the
  main one is back; the card says so.
- **Account** (Xtream) — `user_info` from `player_api.php`: expiry, streams allowed and in use.
  Shown on each source's card; a refused stream says when every stream is in use or the
  subscription has expired (`apps/mobile/src/state/account.ts`).
- **Sources on the TV** can be added and edited there too (`state/sourceEdit.ts`, the same checks
  as the desktop form: the login is tried with the provider before it is kept). An edit keeps
  the source's remote key (see Source identity), so the other devices update it rather than add
  another. The web player manages sources and profiles the same way (`docs/adr/0016-*`).
- **Aspect ratio** (fit/fill/16:9/4:3) is an mpv property re-applied per load and persisted
  like volume; **channel logos** are served through the `testcard-logo:` privileged scheme
  backed by a main-process disk cache. See `docs/adr/0004-player-refinements.md`.
- **Schema migrations** are forward-only: `SCHEMA_SQL` always describes the latest shape (a
  fresh install just runs it), and an ordered `MIGRATIONS` list brings an existing database
  up to date. See `docs/adr/0005-migration-runner.md`.
- The raw URL a user pastes to add an Xtream source is deliberately **stored nowhere** — it's a
  `get.php` link with the provider password in its query string, and `sources` briefly kept it
  in a plaintext `original_input` column (removed by migration v3) with no reader to justify the
  risk. Don't re-add it "for reference": credentials only ever live in `credentials.enc.json`.
