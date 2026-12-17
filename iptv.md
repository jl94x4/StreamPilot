# IPTV (dev mode): Xtream Codes client and playlist sorter

Status: written 17 Dec 2026 on the `native` branch. **Phases 0 to 10 are built** (mock server, dev mode, Xtream client with backup failover, encrypted account store, Settings > IPTV accounts screen and the IPTV side-menu entry). Phase 3 differences from the plan: backup servers use the main login (the client supports a separate login per backup, but the form has no fields for it yet), and the side-menu IPTV entry opens Settings > IPTV until the IPTV page exists (phase 4). Phase 4 differences from the plan: IPTV channels were first built as a tab inside Live TV, which the owner then replaced with the IPTV page (see phase 8); the guide shows one category at a time (the chips are the account's categories; the choice is remembered) and each visible channel's now/next is loaded from the provider four at a time and cached 10 minutes; On Now does not list IPTV; a favourites star works as for the other free channels. The side-menu IPTV entry opens that tab (or Settings > IPTV when there is no account). Phase 5 (sorter v1) differences from the plan: the rules live in Settings > IPTV > Playlist sorter (per account, stored as JSON in the preferences, no login in them) rather than on a page of their own. Rule types: remove country prefixes, remove quality tags, tidy spaces / Title Case, remove text, hide categories, only show categories, hide channels (words or regular expression), hide channels with no guide, pin categories, sort categories (name, size, provider order). Each rule can be turned off, reordered and deleted, and shows how many items it changes; a header shows the provider's totals against the totals after the rules, with before/after name examples. Separator rows (###) are always removed, and categories that end up with the same name (UK| NEWS, DE| NEWS) merge into one. Rules apply when the lists are read, so the provider's data is never altered. Quick clean-up adds the three tidy rules. Not in v1: saved profiles, per-category rename, duplicate-channel merging and drag reorder (phase 7). Phase 6 (Movies and Series) differences from the plan: the side-menu IPTV entry now opens an IPTV page with pills Live / Movies / Series (Live hands over to the IPTV tab of Live TV). Movies and Series are poster grids with category chips (the chosen category is remembered per kind), and the sorter rules apply to them too (same-name categories merge, prefixes and quality tags go). A title page shows the plot, year, genre, cast and length from the provider (films) or seasons and an episode list (series); Play / Resume / Start over / Mark watched. Where each film or episode was left is kept on this device per account and never sent to the provider ("Resume" badge on the card; a tick when watched). Playback uses the native player with a plain address and nothing reported to Plex. Not in v6: autoplay of the next episode (the list opens on the first unwatched one), the provider's own "continue watching", search inside IPTV, and a poster-less placeholder style. Phase 7 (Sorter v2) differences from the plan: new rules Merge duplicate channels (same station and category in HD / FHD / 4K / SD / RAW becomes one, keep the best or the lowest quality, judged from the provider's own names even when a clean-up rule renames them first) and Rename a category. Hold OK on an IPTV channel in Live TV opens a menu (favourite, hide, rename, add to a list, remove from the list being shown); on a film or series in the IPTV page it offers hide and rename. Hide and rename are ordinary sorter rules (kind live / movies / series), so the menu and the sorter screen are one system. My lists are named channel collections kept per account, shown as star chips in the IPTV tab and managed (rename, delete) in the sorter screen. Rules and lists are saved to and loaded from one text file in the app's files folder (no login or server address in it). Not in v7: drag reorder of categories (use pin and sort rules), EPG mapping, profiles, film and series lists. Phase 8 onward is not started. Phase 8 (M3U, XMLTV, adult filter, cache) and the page change: IPTV has its own page and side-menu link and is no longer a tab in Live TV (owner decision, 17 Dec). The page has Live, Movies and Series. Live lists the account's categories as chips (your lists first as star chips) and channel cards with logo, a star for favourites and what is on now (provider guide or XMLTV); OK plays the channel (in-player zapping still steps through the IPTV list) and holding OK opens the favourite / hide / rename / lists menu. Playlist accounts (an M3U address, optional guide address, url-tvg read from the header) go through the same sorter; XMLTV is streamed from the guide address (or the provider's xmltv.php), gzip supported, only now minus 2 h to plus 36 h kept in memory, refreshed every 6 h; Settings > IPTV has an adult-category toggle (hidden by default, optional PIN stored salted and hashed) and Clear cached lists and guide with sizes. Not done from the plan: SQLite (an in-memory window is used), catch-up links (phase 9), translations. Phase 9 (catch-up): in the IPTV page's Live mode, hold OK on a channel the provider archives (`tv_archive`) and pick Catch-up; the list is the provider's guide table for the channel, newest first, limited to programmes that have ended, are marked archived and fall inside the channel's archive days; picking one plays `/timeshift/U/P/<minutes>/<YYYY-MM-DD:HH-mm>/<id>.ts` from its start in the player, nothing is remembered. Channels without archive, and playlist accounts, show no option. Not done: a past-programme picker inside the Live TV guide look, and a fallback for panels that want a different timeshift address. Phase 10 (Sports): a Sports button on the IPTV page. Games are found in the guide data the provider already gives (no outside schedule): a programme titled "A v B" (also vs, versus, @) or an event of a known kind (Formula 1, UFC, boxing, golf, tennis, cricket and so on), 45 minutes to 12 hours long, on a sport channel or naming a known league; replays, highlights and studio shows are skipped. Leagues are the chips (live ones first, with a dot and a count); games are cards (LIVE or the start time, channel count); OK on a game lists every playlist channel showing it, best picture first (4K, FHD, HD, SD from the name), and plays the one picked. Needs a guide file (XMLTV): without one the page says so. Only as good as the provider's guide: titles that do not say who plays cannot be matched, and the window is the next 36 hours. Club and league logos come from TheSportsDB (free key, only names sent, answers kept on the device, switch in Settings > IPTV > Sports); a club is looked up inside its game's league, and no badge is shown rather than a wrong one (an initials circle instead). Update (17 Dec): the Sports page now starts from real fixtures. ESPN's public scoreboard pages (no key, unofficial) give each league's games with crests for the football leagues (about 35 competitions), NBA, NFL, NHL and Formula 1 sessions; a fixture is listed only when a guide programme near its kick-off names both sides (Formula 1: names the race and says Formula 1 or Grand Prix), so only games the playlist carries appear. Pills are one per football league plus NBA, NFL, Hockey and Formula 1; cards are 16:9, five across, badge v badge. Crests come from the feed, else footylogos.com (names matched offline against a list shipped in the app), else TheSportsDB, else initials. If the feed cannot be reached the old guide-title method is used. UK channels: the public football and sport pages of tvguideuk.com (robots file allows them; read at most every 30 minutes, nothing about the user sent) say which UK channel shows which game, and the playlist channels with that name (prefixes and quality tags ignored) are added as confirmed channels; sports channels the guide says nothing about are offered under 'More sports channels (no guide data)'. Home-ground photos behind the cards come from the club's stadium in TheSportsDB and the stadium's Wikipedia picture. Known gaps: the on-now line fills in a few seconds after the grid shows; hideItems / renameItems in Movies and Series now use their own kind.

**About the "mock" server:** it is only a test stand-in used while building, because we have no provider account to test against. The app itself never contains or uses it: it talks to whatever real server, username and password the user enters in Settings > IPTV, exactly like any IPTV player.

## 1. What we are building

A hidden, opt-in section of the native TV app for people who have their own IPTV subscription:

1. **Dev mode.** Settings > Logs > "Build number" becomes a button. Five presses unlock it (like Android's own developer options).
2. **IPTV** appears as a new tab in Settings and a new entry in the side menu, only while dev mode is on.
3. The IPTV page logs in to one or more **Xtream Codes** accounts (server URL, username, password), and shows **Live**, **Movies** and **Series** from them.
4. A **playlist sorter**: filters, renames, ordering, hiding, favourites, custom groups and de-duplication of the provider's (usually messy, tens of thousands of entries) lists, saved as reusable rules.
5. Playback in the existing native player, with the same channel banner, zapping and prefetch we built for Live TV.

**Is it achievable? Yes.** Xtream's API is plain HTTP and JSON, the player already plays MPEG-TS / HLS, and Live TV already has the guide, banner and zapping we need. The work is mostly (a) data volume, (b) the sorter and its UI, and (c) VOD/series screens. Nothing needs a new native library.

### Ground rules

- **No content, no providers, no default lists ship with the app.** The user types in their own provider details. The app is a generic client, like any IPTV player.
- Hidden behind dev mode; no What's New note, no Settings text mentioning it until unlocked.
- Credentials are secrets (section 8): never logged, never exported, never sent anywhere but the provider they belong to, never written into a doc or commit.
- Same rules as the rest of the app: native-only (no WebView), TV performance first (nothing heavy on the key-press frame), English-only strings until translations are done, `native-everything-plan.md` updated in the same commit as each change.

## 2. How Xtream Codes works (what we call)

All calls are `GET http(s)://<host:port>/player_api.php?username=U&password=P[&action=...]`.

| Purpose | Call |
| --- | --- |
| Login / account | no `action`: returns `user_info` (status, `exp_date`, `max_connections`, `active_cons`, `is_trial`) and `server_info` (url, port, `server_protocol`, timezone) |
| Live categories | `action=get_live_categories` |
| Live channels | `action=get_live_streams[&category_id=N]` (`stream_id`, `name`, `stream_icon`, `epg_channel_id`, `category_id`, `num`, `tv_archive`, `tv_archive_duration`) |
| Short EPG (one channel) | `action=get_short_epg&stream_id=ID&limit=N` (titles and descriptions are **base64**) |
| Full EPG (one channel) | `action=get_simple_data_table&stream_id=ID` |
| Whole EPG | `GET /xmltv.php?username=U&password=P` (XMLTV, can be 50-200 MB, usually gzip-able) |
| Movies | `get_vod_categories`, `get_vod_streams[&category_id]`, `get_vod_info&vod_id=ID` |
| Series | `get_series_categories`, `get_series[&category_id]`, `get_series_info&series_id=ID` (seasons and episodes) |
| M3U playlist | `GET /get.php?username=U&password=P&type=m3u_plus&output=ts` (same data as a file) |

Stream URLs are built, not returned:

- Live: `<base>/live/U/P/<stream_id>.ts` (or `.m3u8` for HLS; prefer HLS when the account allows it, `.ts` otherwise)
- Movie: `<base>/movie/U/P/<id>.<container_extension>`
- Episode: `<base>/series/U/P/<id>.<container_extension>`
- Catch-up (when `tv_archive` is set): `<base>/timeshift/U/P/<minutes>/<YYYY-MM-DD:HH-mm>/<stream_id>.ts` (later phase)

Realities to design for:

- **Size.** `get_live_streams` for a big provider is 10-30k channels (10-30 MB of JSON). VOD lists can be larger. Parsing with `org.json` would be slow and memory hungry: use `android.util.JsonReader` (streaming) and write straight to local storage.
- **Connection limits.** Accounts allow 1-5 simultaneous streams (`max_connections`). Only the playing stream counts. We must never open a second stream to "preload" a channel: our prefetch is EPG calls only, and a stream is closed when the player closes or zaps.
- **Cleartext HTTP.** Most providers are `http://`. The manifest already allows cleartext traffic.
- **Backup servers.** Providers often run several hostnames for one account. Failover rules: API calls and stream starts use the first reachable server (connect timeout 6 s, then an HTTP 5xx, refused or DNS failure moves to the next); the working server is remembered for the session and used for every stream URL built from then on; the primary is retried in the background every few minutes and wins again as soon as it answers; a 401 / "account expired" answer is **not** a reason to fail over (every host shares the account); a mid-stream failure on a live channel retries once on the next server before showing an error. Cached lists are keyed by account, not host, so failing over does not refetch them.
- **Provider quirks.** Some need a specific `User-Agent`, some rate limit, some return strings where numbers are expected, `epg_channel_id` is often empty or wrong. Parse leniently, set a configurable UA (default a generic player UA).
- **Bad names.** Category and channel names carry prefixes and tags (`UK| BBC One FHD`, `|UK| Sky Sports ᴴᴰ`, `####### SPORT #######` separator rows). The sorter exists mainly to clean this up.

## 3. Dev mode unlock

- `NativeSettingsScreen` Logs tab (`logsRows()`) already shows `Version x.y.z`. Add a **Build number** row as a focusable button showing the build code (e.g. `926`).
- Press OK on it. Counting rules (copying Android): after the 2nd press show a toast "3 more presses to unlock developer mode"; at 5, toast "Developer mode unlocked" and set the flag; presses further apart than ~3 s reset the count. Already unlocked: "Developer mode is already on."
- Stored in the native prefs as `devMode` (boolean). Not part of `PlayerSettingsModel`, not exported to the user-data export, not synced.
- Settings > Logs gains **Developer mode** switch (to turn it off again, which hides the IPTV tab and nav entry; the accounts and rules stay stored).
- Everything IPTV checks `devMode` before showing a tab, menu entry or route. With it off the code path is dead: no network calls, no background work.

Acceptance: five presses within 3 s unlock; four do not; the toast counts down; turning it off removes both entries without a restart.

## 4. Architecture

Everything below is native Kotlin under `plex-client/android/app/src/main/java/com/servermanagerportal/mediaplayer/`, matching the Live TV code.

```
data/iptv/
  XtreamClient.kt      HTTP: login + every call in section 2 (injectable PlexTransport-style interface, so it is unit-testable)
  XtreamModels.kt      Account, Category, LiveChannel, Movie, Series, Episode, EpgEntry (plain data classes)
  XtreamStreams.kt     stream URL builder (live / movie / episode / timeshift), container + .ts/.m3u8 choice
  IptvStore.kt         accounts + cached lists + rules on disk (see 5)
  IptvRepository.kt    "give me the lists for account A": cache first, refresh in the background, never on the main thread
  IptvRules.kt         the sorter: rule model + engine (see 6)
  M3uParser.kt         #EXTINF parser (tvg-id, tvg-name, tvg-logo, group-title) for plain playlist URLs / files
  IptvEpg.kt           short EPG on demand, XMLTV import (optional)
NativeIptv.kt          controller (like NativeLiveTv.kt): tabs, data pushes, key actions
NativeIptvView.java    canvas view for the page (like NativeLiveTvView.java)
NativeIptvManage.kt    accounts and rules screens (settings-style rows via SettingsSchema where possible)
```

Hooks into existing code:

- **Settings:** `NativeSettingsScreen.tabs` gets `"iptv" to "settingsTabIptv"` only when `devMode`; its rows come from a new `SettingsSchema.iptv()` (accounts list, add account, active account, the default quality / container / UA, cache controls, "Clear IPTV data").
- **Side menu:** `NativeChrome` adds an "IPTV" item after Live TV when `devMode` (same way `off("livetv")` gates Live TV).
- **Player:** live channels reuse the free-source path. Make `XtreamSource : FreeTvSource` per account (`id = "iptv:<accountId>"`): it then gets the guide rows, tune, On Now, favourites, the channel banner, zapping and the 5-ahead / 5-behind prefetch with no player changes (`PlayerLauncher.liveStart` already sends no headers and reports nothing for free sources; `FreeTv.isFreeSrc` gets one more check). Movies and episodes are ordinary `PlayerLauncher.intent`-style launches with a direct URL, local resume position only (never written to any Plex server).
- **Do not** add IPTV channels to the normal Live TV tabs by default. A later option can surface "an IPTV tab inside Live TV" once the sorter has trimmed the list to something sane.

## 5. Storage

| What | Where | Notes |
| --- | --- | --- |
| Account list (primary and backup hosts, user, password, name, UA override) | Android Keystore backed encryption (AES-GCM, key in the Keystore, ciphertext in app-private prefs) | needs no new library: `javax.crypto` + `AndroidKeyStore`. Password never in plain prefs |
| Rules and favourites | JSON in app-private files, one per account | small, human-readable for debugging, **no secrets** |
| Cached lists (categories, channels, movies, series) | files or SQLite under `cacheDir/iptv/<accountId>/` | streamed in with `JsonReader`; SQLite (via `android.database`, no dependency) recommended once lists pass ~5k rows, for category-filtered and searched queries without loading everything |
| EPG | SQLite (programmes by channel and time) when XMLTV is on; otherwise short EPG only, in memory with a short TTL | |
| Resume positions (VOD / episodes) | prefs, keyed `iptv:<account>:<id>` | local only |

TTLs: categories 1 h, channel and VOD lists 6 h (or manual refresh), short EPG 10 min, account info on open. A stale cache is shown first and refreshed behind it.

## 6. The playlist sorter (rules)

The point of the feature. Rules are per account (and optionally "applies to all") and are applied in order to the provider's raw lists to produce the lists the UI shows. Raw data is never modified; turning a rule off restores it.

**Rule types**

1. **Category rules:** hide / show, rename, reorder (manual or alphabetical), merge several categories into one, pin to top, "only show these".
2. **Name clean-up:** strip prefixes and suffixes by pattern (`UK|`, `|UK|`, `[UK]`, trailing `FHD`/`HD`/`SD`/`4K`/`ᴴᴰ`), collapse repeated spaces, title-case, drop separator rows (`####`, `----`, empty names). Presets plus a free "find / replace (regex)" rule with a live preview.
3. **Include / exclude filters:** keyword or regex on channel name, category name, or `epg_channel_id`; by country or language tag; by container (`ts`, `m3u8`, `mkv`...); "hide channels with no EPG id"; "hide adult" (category keywords, off by default, with PIN).
4. **Quality handling:** detect quality from the name (4K / FHD / HD / SD / RAW), then **de-duplicate**: group channels that are the same station (normalised name + country) and keep the best, or keep all and show the quality as a chip, or keep the one the user ranks first.
5. **Ordering:** by provider `num`, name, category then name, favourites first, recently watched first, custom order (move up / down with the remote).
6. **Custom groups ("My lists"):** named collections of channels or titles the user builds by pressing a key on an item (same gesture as Live TV favourites: hold OK), reorderable, shown as a category.
7. **EPG mapping:** when `epg_channel_id` is missing or wrong, pick a channel to take its guide from (remembered per channel).
8. **Numbering:** keep provider numbers, renumber 1..N after filtering, or start at a chosen number.

**Engine**

- Rules are a list of typed JSON objects (`{"type":"hideCategory","match":{"name":"regex"...}}`) evaluated by a pure Kotlin function `apply(raw, rules) -> view` with no Android dependencies, so it is fully unit-testable (the test suite already runs on the JVM for the schema and settings code).
- Output is stable and cached per `(account, rules hash, raw list version)`, so the UI never recomputes on a key press.
- Rule sets can be **exported / imported as a text file** (no credentials in them) so they can be shared between devices.
- A **dry-run counter** beside every rule: "hides 4,212 of 18,930 channels", so the user sees the effect before saving.

**On-page customisation** (the "highly customisable page"): a filter bar over the list (search box via the on-screen keyboard, category chip row, quality chips, "favourites only", "has EPG", sort selector), plus a long-press / hold-OK menu on any item (favourite, hide this channel, hide this category, add to list, map EPG, rename). Hide and rename from there just create rules, so the sorter and the page are one system.

## 7. Screens

All drawn like the Live TV page (canvas view, 1920-unit layout, same fonts, gold focus ring, tab pill, no `<button>` or WebView).

- **IPTV home:** account switcher (top left), tab pill **Live / Movies / Series / Lists / Manage**.
- **Live:** reuses the Live TV guide look: category chips along the top, channel rows with logo, number, name, now/next cells from short EPG (loaded for the visible rows only, 20 at a time, with the same rate-limit care as Plex free channels). Banner and zapping come from the player.
- **Movies / Series:** poster grids with category chips (the Library grid view is the model), title page with plot, rating, cast, duration (`get_vod_info`), Play / Resume. Series: season picker and episode list (`get_series_info`), next-episode autoplay through the existing queue mechanism.
- **Lists:** the user's custom groups.
- **Manage:** accounts (add / edit / delete / test connection / account status: expiry date, connections used, trial), rules (list, reorder, add, preview, import / export), cache (size, refresh, clear), advanced (user agent, preferred container, HLS vs TS, timeout, EPG source).
- **Where the login lives: Settings > IPTV (dev mode only).** That tab is the single home for accounts, like every other configuration in the app; the IPTV page's **Manage** tab just opens it (no second copy of the form). An IPTV page with no account shows one "Add an account" button that opens the same form.
- **Add / edit account form** (existing on-screen text rows): **Name**, **Server URL** (`http://host:port`), **Username**, **Password** (show / hide), **Backup server URLs** (a list, "Add backup server" adds a row, reorder with up / down, same credentials unless a backup has its own username / password), and under Advanced the **User agent**, **preferred container** (HLS or TS) and **timeout**. A **Test connection** button tries the primary then each backup and shows, per server: reachable or not, account status, expiry date, connections used / allowed, before saving.

## 8. Security and privacy

- Credentials are encrypted at rest (section 5), held in memory only while needed, and **redacted wherever they could leak**: stream URLs contain the username and password, so `SpLog` / `NativeAppLog` must mask `/live/U/P/`, `/movie/`, `/series/` and `username=`/`password=` in anything written, including the "Logs" screen, ExoPlayer error text ("Playback error ... plex free channel" style lines print the URL today for some errors; the IPTV path must not), and crash reports.
- Excluded from `userDataExport` / any sync, backup (`android:allowBackup` rules), screenshots in docs, notes and commits. The test provider used in development is a local mock (section 11), never a real account.
- Requests go only to the account's own host. No analytics, no third-party lookups, nothing about the Plex account or server is ever sent to an IPTV host and vice versa.
- Player headers: a configurable User-Agent only; never the Plex token (the free-source path already guarantees no Plex headers).
- Adult-content categories hidden by default and, if shown, behind a PIN.
- Because many Xtream services are unlicensed resellers, the app stays a neutral client: no bundled lists, no provider names in the UI, no recommendations, no discovery. The feature is unadvertised (hidden behind dev mode) and not in release notes.

## 9. Performance

- All parsing and sorting on background threads; the UI only ever receives an already-sorted page (a few hundred rows at most) and loads more by paging, as the free-channel guide does.
- Streaming parse and SQLite keep memory flat for 30k-row lists. Never hold the raw list as an `org.json` tree.
- Images: logos come from provider URLs of widely varying quality and many fail; reuse `NativeHomeImages` (disk + memory LRU) with a short failure cache like Live TV, and tiny decode sizes for rows.
- Nothing on the key-press frame: no sorting, regex or EPG work in `onKeyDown`; defer to idle.
- A first load of a big account may take tens of seconds: show progress per list, make everything usable as each list lands, and keep the cache so later opens are instant.

## 10. Phases

Each phase ends in a commit with its `native-everything-plan.md` bullet, and is checked on the emulator against the mock server (section 11).

| # | Phase | Delivers | Check |
| --- | --- | --- | --- |
| 0 | Mock server | `scripts/mock-xtream.mjs`: serves every call in section 2 from fixture JSON (200 categories, 20k channels with messy names, movies, series, EPG, an `xmltv.php`), enforces `max_connections`, can simulate slow, wrong-password and expired accounts, and a second "backup" port that serves the same account so failover can be tested by killing the primary | `curl` smoke tests; emulator reaches it at `10.0.2.2` |
| 1 | Dev mode | Build number button, 5-press unlock, Developer mode switch, `devMode` flag | unit test for the counter; emulator |
| 2 | Client and storage | `XtreamClient`, models, stream URLs, encrypted account store, streamed caches | JVM unit tests against the mock fixtures (login, parse a 20k list, base64 EPG, URL building, primary-down failover to a backup and back) |
| 3 | Accounts UI | IPTV Settings tab, add / test / delete account, account status, side menu entry | add the mock account on the emulator, wrong password shows an error, status shows expiry and connections |
| 4 | Live | IPTV Live page with categories, rows, short EPG, play, banner, zapping, favourites via `XtreamSource : FreeTvSource` | play a mock channel, zap, banner shows now/next, connection count never exceeds 1 |
| 5 | Sorter v1 | rule engine + unit tests, category hide / rename / reorder, include / exclude, name clean-up presets, dry-run counts, rules screen | 20k messy channels become a clean list; rules survive restart |
| 6 | Movies and Series | grids, title pages, play / resume, seasons and episodes, next episode | play, resume, finish an episode and roll into the next |
| 7 | Sorter v2 | quality de-duplication, custom lists, on-page hold-OK menu (hide / rename / list / EPG map), export / import rules | duplicates collapse; a rule file round-trips between emulator installs |
| 8 | EPG and polish | XMLTV import to SQLite (optional), catch-up links where `tv_archive` is set, M3U / playlist URL accounts, PIN for adult, cache controls, translations stub | full-guide view for a category; M3U file loads through the same sorter |
| 9 | Catch-up | `tv_archive` channels: pick a past programme in the guide, play it through the timeshift URL, show the archive window per channel | play a mock programme from 2 h ago; channels without archive show no option |

Rough size: phases 0-4 are the core of "log in and watch live TV" (about as much work as the Samsung / Pluto sources plus the banner); 5 is the largest single piece (engine and UI); 6 is comparable to a Library plus title page; 7-8 are refinements. Each phase can be shipped on its own.

## 11. Testing without a real provider

We have no IPTV account and will not use anyone's. Phase 0's mock server is the test provider: deterministic fixtures, adjustable size and latency, a counter for simultaneous streams, `.ts` and `.m3u8` endpoints that serve a short looping test clip. It runs locally (`node scripts/mock-xtream.mjs`), is checked in with only generated fake data (invented channel names), and the emulator uses `http://10.0.2.2:<port>`. Unit tests (JVM) cover the client, the stream URL builder, the M3U parser, the rule engine and the unlock counter; emulator checks cover screens and playback. `npm test` stays skipped as instructed; the Kotlin unit tests for new code are run with Gradle directly.

## 12. Decisions (owner, 17 Dec 2026) and what they mean

1. **Entry point: both.** A separate IPTV page is the main home. An optional **"IPTV" tab inside Live TV** (Settings > IPTV switch, off by default) shows one chosen account's sorted channels there too, once the sorter has trimmed them.
2. **TV only.** No phone screens, no phone settings rows.
3. **Watched state and resume: local only, per account.** Stored in app-private prefs keyed `iptv:<account>:<id>`, removed when the account is deleted. Reasons: these titles are not in the Plex library, so Plex has nothing to attach progress to; writing them to the user's Plex server would pollute it (the app never writes to the server for free or external content); and local state needs no extra account or network. Later, an optional "export / import progress" file can move it between devices.
4. **Catch-up / timeshift: planned.** Added as phase 9 (needs `tv_archive` channels and a way to pick a past programme from the guide; no recording, only provider-side archive).
5. **Distribution: both builds (APK and AAB).** Still hidden behind dev mode in both. Note the risk plainly: a Play Store listing that contains an IPTV client can fall foul of store policy depending on how the store reviewer sees it, and we cannot control what services users connect. Mitigation kept in the plan: no bundled content or provider names, no mention in store text or What's New, and a single build flag `IPTV_ENABLED` so the AAB can drop the feature in one line if the store objects.

## 13. Risks

- **Provider variety** is the main unknown: malformed JSON, numbers as strings, throttling, geo or UA locks. Mitigation: lenient parsing, fixtures covering known oddities, per-account advanced settings.
- **Scale:** 30k channels in a canvas list needs paging and category-first navigation; the guide must load EPG only for visible rows.
- **Secrets in logs and URLs:** the single most important thing to get right; redaction is a phase 2 deliverable with unit tests, not a later cleanup.
- **Store policy and legality** (open question 6): the app ships no content or providers, but the feature is only as legitimate as the service the user connects it to.
- **Maintenance:** the Xtream API is informal and varies by panel version; keep the client small and the parsing tolerant.

## 14. Sports 2.0: a tracker first, channels only when you open a game (plan, 17 Dec 2026)

Feedback from two testers: the idea of a sports section is good, but the page should work like a sports tracker app. All sports and games are always there, you favourite what you follow, and the app only looks for channels when you open a game. Today the page does the opposite: it reads the whole guide and matches every game to every channel up front (slow, and minutes on a weak device).

**What changes**
1. **Fixtures first.** The page shows ESPN's fixtures straight away (a few small requests, seconds not minutes). A card shows the teams, league, time, LIVE state and, where tvguideuk.com lists it, the UK channel name (for example "Sky Sports Football"). The guide is no longer parsed to draw the page.
2. **Channels found on open.** Selecting a game runs the channel search for that one game: UK-listing channel names first, then the guide programmes around kick-off, then the playlist channels whose names match (including the 'no guide data' sports channels). The result is the same chooser as now, with the best quality first, and it is remembered for the game. The guide parse moves to the background and only feeds this search.
3. **Favourites.** A star on a league chip or a game card (menu: 'Favourite this league / this team'). Stored on the device. A **Favourites** chip always sits first on the row and is where the page opens when there are favourites. It lists the favourite leagues' games plus any game with a favourite team, in time order, with LIVE games first. Nothing favourited shows a short hint and the full list.
4. **Browse everything.** The league chips stay, so every league is reachable. The list of sports can grow later (tennis, rugby, cricket, UFC) because a game no longer needs a matching channel to be listed.
5. **Keep both uses.** Some people follow teams; others just look at what is on and pick. The all-games view stays the default for anyone with no favourites, the Favourites chip is the tracker.

**Phases**
- A. (done 17 Dec) Fixtures-first page: list every fixture (not only ones with channels); show UK channel names from the listings; no guide work to draw it. Cards keep the crest layout and ground photos.
- B. (basic version done with A: channels are found when a game is opened; a game with no channel says so) Find channels on open: per-game search (UK listing, guide window, playlist names) with the themed chooser; cache per game for the session.
- C. (done 17 Dec: leagues and teams, hold OK on a game or a league chip; Favourites chip first and the page opens on it; stored on the device) Favourites: store, star in the card and chip menus, Favourites chip and view, first-open behaviour.
- D. (done 17 Dec, extra sports not added: the owner limited Sports to the five on purpose; live games already sort first, games searched once open instantly, What's New updated) Polish: live-now ordering, 'nothing on' messages, optional extra sports, What's New note.

**Decisions to confirm with the owner**
- Cards no longer show 'N ch' (the count needs the full match); they show the UK channel name instead. OK?
- Favourite teams as well as leagues, or leagues only to start?
- Add more sports (tennis, rugby, cricket, UFC) in phase D, or keep the five?

**Refresh and reach (17 Dec, tester feedback):** a game three days away has no guide listing yet, so the guide window is now 72 hours and the Sports page lists the next three days; a game still without a listing offers all sports channels as 'no guide listing for this game yet'. Settings > IPTV > Cache has 'Refresh the guide and channels': each time IPTV opens (5 minutes at most), or every 1, 2, 3 or 6 hours (default 1 hour); while the page stays open it refreshes in the background on that schedule. The saved guide file and channel lists use the same age. Fixed a duplicated 'Sports' block in the IPTV settings.
