# Fully native app (phone + TV) — remove the WebView

Started 2 Dec 2026. This is the **living master plan**; `native-phone-plan.md` stays as the detailed log of the phone screens already built. Update the "Progress log" and the status columns after every stage (see "How we keep this current").

## Goal and definition of done

The Android app (phone and TV) runs with **no WebView at all**: no Capacitor, no bundled web assets, no JavaScript. Done means:
- `capacitor.config.json`, `plex-client/dist`, the `webDir` build and every `@capacitor/*` dependency are gone from the APK.
- Every screen the user can reach (phone and TV) is a native view, with the same look and features as today.
- All logic the web app ran (Plex API, Portal API, auth, settings, watch memory, spoilers, ratings, search, downloads, Watch Together) runs natively.
- Existing users keep their sign-in, settings, watch memory and downloads across the update.

## Where we start (measured 2 Dec)

| Layer | Today |
|---|---|
| Web app in the APK | `MediaPlayerDashboard` + `plex-client/` shell: about 55k lines in `client/media-player`, plus `plexDirect.ts` (about 10k, the direct Plex API client), `useTvRemote.ts` (3.3k, D-pad), `ApkWhatsNew.tsx` (6.4k, release notes), auth / first-run screens |
| Native (Java) | about 35k lines. `PlayerActivity` (8k) already plays video natively. Phone: Home, Library browse, Search, Title page, Settings, rate / resume / version / More / confirm sheets. TV: native Home, menu chrome, browse grid, search, settings, billboard, detail rails, screensaver, auth |
| Who feeds native screens | the web page (data + logic); native draws and sends taps back. The Title page now builds from item data, but item data still comes from the web layer |
| Backends | Plex servers directly (`plexDirect`) and the Portal server (`/api/player/*` home, hero, insights, settings, watchlist, playlists; `/api/discovery/*` ratings, facts, search, requests; `/api/auth/*`) |

The real work is not drawing screens (much of that exists). It is **moving the data and logic out of JavaScript** so native screens stop depending on the web layer.

## Principles

- **TV first (decided 2 Dec).** The whole TV app goes fully native before the phone. The phone follows with the same data layer.
- **Pixel parity is the acceptance test.** Every native TV screen must look exactly like today's: same layout, sizes, fonts, focus rings, motion. A screen is finished only when a before/after screenshot pair on the TV emulator shows no difference, and the D-pad behaves the same.

- One stage = one commit; the app keeps working after every stage (phone and TV).
- **Strangler approach**: the WebView stays until the very last screen is native. Each native piece ships behind a switch with the web path as fallback, until proven; only then is the web code deleted.
- **Logic before screens**: build the native data layer first (Plex client, Portal client, auth, settings, memory), then screens read from it. Screens drawn on top of web data are a stepping stone, not the end state.
- Parity is checked by recording: capture the web layer's output for a title / page, build the same in native, diff (this is how Stage 3 of the Title page worked: zero differences before switching).
- TV performance is a priority: measure work done on key presses, defer to idle. Lag loses users.
- No fake image fill; look and features stay identical; settings must be honoured on every native screen (see Settings parity in `native-phone-plan.md`).
- Test on the emulator (debug APK), not the Fire TV stick; also run a TV emulator profile for D-pad work. Type-check and build, commit. No Claude co-author trailers. An ApkWhatsNew note for every shipped version (the notes screen itself becomes native in the last phase).

## Target architecture

1. **Native data layer** (Kotlin, plain JVM-testable): Plex client (servers, connections / plex.direct / LAN rewrite, libraries, hubs, metadata, children, search, timeline, play queues, watchlist, ratings, collections, playlists, mark watched), Portal client, auth and session, image URLs and cache, HTTP cache.
2. **Native state**: settings store, watch memory / progress, spoiler rules, download store. Replaces `playerSettings.ts`, `playerMemory.ts`, `localStorage`.
3. **Domain logic**: home composition, library filters / sort, search, Title payload (already data-driven in JS: port `nativeTitleData` / `nativeBuild`), resume / next-up rules, ratings pills.
4. **Screens**: phone views and TV views (D-pad focus) on top of the layers above.
5. **Services**: playback and timeline reporting (exists), downloads (exists), Watch Together, screensaver, Watch Next, notifications.

Stack decision (open, recommendation): keep **Java/Kotlin native Views** (matches the 35k lines already written and the pixel-exact work); write the new data and logic layers in **Kotlin**; do not move to Compose mid-way.

## Phases

Status: ☐ not started · ◐ partly · ✔ done. Phone / TV columns are about the screen being native (draws without the web page), not about its data.

### Phase 0 — Foundations and audit
| # | Task | State |
|---|---|---|
| 0.1 | Full audit of every reachable screen and dialog, phone and TV (what is web, what is native, what depends on web data). Result: "Audit findings" and "Screen inventory" below | ✔ (2 Dec; TV rows are from code, not yet walked on a TV emulator) |
| 0.2 | Add Kotlin to the Android module; unit-test setup for the data layer (JVM tests, no emulator needed) | ✔ (2 Dec: Kotlin 2.2.0, jvmTarget 17, `data/PlexImages.kt` + JVM test; also repaired the stale `PlayerKeyHandlerTest` fake so the whole suite runs) |
| 0.3 | Decide how native reads today's JS-held state during the transition (plugin bridge) and how it is retired | ☐ |
| 0.4 | Migration plan for existing user data (localStorage settings / memory / auth) into native storage; test with a real upgraded install before any WebView removal | ☐ |

### Phase 1 — Auth, session, config
Plex sign-in (PIN), Plex Home profile switch, server list and connection choice (LAN / relay / plex.direct), Portal URL, first-run setup, boot flow. `NativeAuthView` and the boot splash already exist; the logic behind them is still web. State: ◐

### Phase 2 — Plex client in Kotlin (replaces `plexDirect.ts`)
Port by endpoint family, each with recorded-response parity checks against the JS client: libraries and sections, hubs and home rows, metadata and children, search, images, watchlist, ratings, collections, playlists, mark watched / unwatched, timeline, play queue. State: ☐


Note: `plexDirect.ts` is a Portal-API emulator (`handlePlayer`, about 55 `/api/media-player/*` routes over Plex). The Kotlin `PlexClient` exposes the same routes with the same JSON, so native screens and the JS fallback read identical data. Port order: plumbing, libraries, home / hubs, library browse, item + children, search, person / studio / collection, then writes (watched, rate, timeline, playlists, collections), then Live TV.

Progress (2 Dec): plumbing + `/libraries` done in `data/` (`PlexServer`, `PlexHeaders`, `PlexQuery`, `PlexRequests.guardSectionAll`, `PlexTransport`, `PlexClient.pms` / `libraries` / `mapSections`, `PlexImages`), 11 JVM tests. Also done: `Js` (JS number / string coercion rules) and `PlexMapping` (stamped art / thumb paths, hero backdrop, clear logo, cover art, external ids, ratings, Common Sense Media), 8 more tests. Also done: `PlexItemMapper` (`mapItem`, `mapStreams`, `mapMarkers`, `mapTheme`, `personThumb`, `mapList`, type normalisation) and `SubtitleLabel` (port of `lib/media-player/subtitleLabel.js`), 20 more tests. Not yet ported from the mapper area: provider enrichment (Common Sense Media / ratings from `metadata.provider.plex.tv`), `mapExtrasList`, `mapFirstCharacters`, `mapFilterFacet`. Also done: `/servers` (list, enable / disable) and `/servers/status` (identity probe, two tries, parallel), verified against recordings. Home port breakdown (`loadServerHome` 5178-5375 + `/home` 6809-6886 in `plexDirect.ts`, about 2,000 lines of helpers; port in layers, each with tests):
  1. ✔ Hub identity and merge helpers (`HomeHubs`: continue / because / playlist / content / pinned tests, shell keys, `uniquifyHubs`, `mergeHomeHubs`, `dropRepeatTitles`, `mergeSameTitleHubs`, `mergeSameLabelHubs`). Shuffle is injectable so tests are deterministic.
  2. ◐ Hub fetch and fill. Done (`HomeHubBuilder`): `hubsFrom`, `plexListPath`, `isRandomOrderSource`, `withPlexSortParam`, `collapseRecentShows`, `asRecentlyAddedItem`, `stampMappedHubSection` and the section-id helpers; `hubsFrom` is identical to the JS on a real `/hubs/promoted` recording (9 hubs incl. Continue Watching, On Deck, collections, music). Left: `fillPlexHomeHub`, `pinnedHubs`, `mapPool`, `loadCollapsedRecentlyAdded`, `topUpRecentShows`, `expandRecentSections`, `loadRecentFallbackHubs` (these page Plex and need a network-order replay).
  3. ◐ Continue Watching (`asContinueWatchingItem` done for the no-refreshed-meta case, covered by the `hubsFrom` recording; left: `plexContinueWatchingItems`, `onDeckWeeks` / `withinOnDeckWeeks`, `stampShowLatestAired`, `refreshContinueEpisodeThumbs`).
  4. ☐ Home settings it reads (`readHeroConfig`, home library picks, library nav order) from the native settings store, so Phase 4 (settings) has to land first or alongside.
  5. ☐ Enrichment (`enrichThinRecentHubs`, `stampHeroRows`, `attachHeroCoverArt`, `attachBecauseYouWatched`, `hydrateHubsBrandMeta`): these also feed the hero, so they follow the hero decision.
  6. ☐ `loadServerHome` itself, the multi-server merge in `/home` (own server first, 1.5s / 4s grace for others, last-good rows kept), and the 45s cache.
Parity caveat: shuffled rows and `Date.now()` caches cannot match a recording exactly; those pieces are tested with injected randomness and clocks, and the recording compares everything else.
### Phase 3 — Portal client in Kotlin
`/api/player/*` (home, hero, insights, settings sync, watchlist, playlists, search/popular), `/api/discovery/*` (facts, ratings, search, requests as used by the app), `/api/auth/*`. State: ☐

### Phase 4 — Settings and memory native
Native settings store with the same keys and defaults, watch memory, spoiler rules, theme and look settings (accent, font, corner and text size). One-time import from WebView storage. State: ☐

### Phase 5 — Phone screens
| Screen | Web size | Native today | To do |
|---|---|---|---|
| Home | `MediaPlayerHome` 3.9k | ✔ drawn (data from web) | data from native layer |
| Library browse + A–Z + filters | `MediaPlayerLibrary` 2.1k | ✔ grid, header; filter sheet web | native filter / sort sheet, Collections and Studios tabs |
| Search | in Dashboard | ✔ results | native input, recent / popular |
| Title page (movie, show, season, episode) | `MediaPlayerDetails` 5.3k | ✔ drawn, built from item data, web page inert | fetch item data natively; gaps: related placeholders, poster mode, header service marks, RT icons |
| Item menus (More, rate, resume, versions, confirm) | `PlayerItemMenu` 2k | ✔ main sheets; sub-views web | Add to playlist / collection, Manage, file info, audio / subtitle pickers, More details |
| Settings | `MediaPlayerSettings` 3.1k | ◐ scan-drawn, Logs tab web | settings drawn from the native store, all tabs |
| Person, Studio, Collection, Playlist(s), Hub "view more" | about 1.1k | ☐ | all |
| Watchlist, History | about 0.4k | ☐ | all |
| Downloads | 0.5k | ☐ (service exists) | screen |
| Insights | 0.7k | ☐ | screen |
| Live TV | 0.8k + `plan.md` | ☐ | screen |
| Watch Together (lobby / invite) | web + `watchTogetherHost` | ☐ | screen + client |
| Tab bar / navigation | web menu | ☐ | native navigation |
| What's New, onboarding, exit / still-watching dialogs | `ApkWhatsNew` 6.4k etc. | ☐ | native |

### Phase 6 — TV screens
Same screen list with D-pad focus. Native pieces exist for Home, menu chrome, browse grid, search, settings, billboard, detail rails, screensaver and auth; the TV Title page, library header / filters, person / studio / collection / playlist screens, downloads, insights, Live TV and dialogs still need the audit (0.1) and work. `useTvRemote.ts` (3.3k) logic moves to native key handling. State: ◐ (unaudited)

### Phase 7 — Player surfaces
`PlayerActivity` plays natively already. Remaining web surfaces around playback (`MediaPlayerVideo` 3.6k: pickers, subtitle search / sync, info panels, Live TV, Watch Together sync) move native. State: ◐

### Phase 8 — Remove the WebView
Delete Capacitor, web build, `dist`, `plex-client` web sources, and the web phone / TV UI code (the old S8 stage). Audit the APK for any remaining `WebView`. Upgrade-path test from the last WebView release. State: ☐

## Audit findings (2 Dec 2026, from the code)

1. **TV is a hybrid, not native screens.** The TV "native" pieces (`NativeChromeBridge`, `NativeDetailRail`, `NativeDetailActionsBridge`, `NativeDetailsTextBridge`, `NativeSeasonTabsBridge`, `NativeSearchBridge`, `NativeSettingsBridge`, `NativeLibHeaderBridge`) draw **over web-laid-out pages**: the web page lays out the screen, reports rectangles (`nativeDetailRailRect`, `nativeSearchRect` ...), and native views are placed on those rectangles. Only the Home rows, Browse grid, menu and context menu are standalone native views. So TV needs real screens built, not just more bridges. D-pad key routing is in JS (`useTvRemote.ts`, 3.3k lines) plus native key events handed back and forth (`railHandoff`, `edgeLeft` ...).
2. **Phone is nearer.** Phone native screens (Home rows, Browse grid, Search, Title, Settings, sheets) are real native views, but every one is fed by the web page (data) and sends taps back as web clicks or handler calls. The Title page is the only one that now builds from item data.
3. **The native player is fed by the web.** `PlayerActivity` plays natively but takes a session payload built in JS (`NativePlayerSessionPayload`: stream choices, audio / subtitle tracks, versions, resume position, next-up). Stream URL building, track choice, version choice, OpenSubtitles download and the next-episode / credits logic need a native source. The web `<video>` + HLS path (`MediaPlayerVideo`) is only a fallback on Android.
4. **Two backends.** `plexDirect.ts` (about 10k lines) talks to Plex directly; the Portal server is also called (`/api/player/*`: home, hero, insights, settings, watchlist, playlists, search/popular; `/api/discovery/*`: facts, ratings, search; `/api/auth/*`). Both clients must exist natively.
5. **User data is in WebView `localStorage`**, except sign-in: the auth keys (`plexClient.sessionToken`, portal URL, Plex servers / owner token / Home user, client id, auth mode, Home auto-sign-in) are already mirrored to Capacitor Preferences (native `SharedPreferences`), so sign-in survives. Everything else must be exported and imported: player settings (`portal-media-player-settings`), watch memory / finished marks (`playerMemory`), home / hero / libraries caches, last library path, scroll positions, recent searches, long-press hint, What's New seen version, first-run setup flag, UI locale, collections / library prefs. Caches can be dropped; settings, memory and the seen-flags cannot.
6. **Shared web UI pieces the APK still pulls in:** `TvButton`, `ui`, `toast`, `PlexHomeSwitchModal`, `StickySaveBar`, skeletons, `MediaRatingPills`, `DiscoveryFactWidget`, `PersonProfileHeader`, `Carousel`, grid-size select, locale select. Each needs a native equivalent or to be dropped with its screen.
7. **Text, locale and release notes:** all UI strings come from the web i18n (`discovery/i18n`, about 7k lines for two locales); `ApkWhatsNew.tsx` (6.4k lines) is the release notes screen. Native needs a string source (Android resources) and a way to carry the What's New notes.

## Screen inventory

Phone / TV columns: **N** = native view (draws itself), **N+W** = native drawn but the web page still lays out / feeds it, **W** = web only, **-** = not reachable on that device. Data = who supplies the data today.

| Screen / dialog | Web owner | Phone | TV | Data today |
|---|---|---|---|---|
| Boot splash, sign-in (Plex PIN), Home profile switch | `AuthScreen`, `PlexHomeSwitchModal`, `useNativeAuth` | N+W (sign-in drawn native; profile switch web) | N+W (native auth view) | web |
| First-run setup | `FirstRunSetup` | W | W | web |
| Side menu / navigation | `MediaPlayerNav` | W | N+W (`NativeChromeView`) | web |
| Home | `MediaPlayerHome` | N+W | N+W (rows native) | web |
| Home hero / billboard | `MediaPlayerHomeHero` | W | N+W (`NativeBillboardView` draws artwork; hero logo and text are web; walked) | web |
| Search | in `MediaPlayerHome` | N+W | N+W | web |
| Library (Browse / Collections / Studios tabs, A-Z, filters) | `MediaPlayerLibrary` | N+W (Browse grid + header); Collections / Studios tabs W | N+W (library home rails, Browse grid + header native; A-Z letter rail web-only; walked) | web |
| Library filter / options / manager sheets | `PlayerLibraryFilterSheet`, `LibraryOptionsSheet`, `PlayerLibraryManager` | W | W | web |
| Title page: movie, show, season, episode | `MediaPlayerDetails` | N (built from item data; the item data itself still comes from the web) | N+W (walked: movie = text, buttons, cast rail native, tech pills web; show = text + buttons native, season rail web; season / episode = tabs, text, buttons, episode rail native, logo + tech pills + cast web) | web |
| Item menu (More) and sub-views (playlist, collection, Manage, file info, tracks, More details) | `PlayerItemMenu`, `PlayerManageDialog`, `PlayerFileInfo`, `PlayerMoreDetails` | N (main list) + W (sub-views) | N+W (native list; the web sheet is the source of truth) | web |
| Dialogs: resume, version, season-watch confirm, Watch Together choice | `PlayerResumeDialog`, `PlayerVersionDialog`, `PlayerSeasonWatchDialog`, `WatchTogetherChoice` | N (resume, version, confirm); Watch Together choice via `useNativeDialog` | N via `useNativeDialog` | web |
| Dialogs: exit, still watching, perf overlay, offline banner | `PlayerExitDialog`, `PlayerStillWatchingDialog`, `PlayerPerfOverlay`, `PlayerOfflineBanner` | W | W | web |
| Person | `MediaPlayerPerson` | W | **W** (walked: blank with the web hidden, code said rails) | web + discovery API |
| Studio | `MediaPlayerStudio` | W | N+W (browse grid) | web |
| Collection | `MediaPlayerCollection` | W | N+W (browse grid) | web |
| Playlists / Playlist | `MediaPlayerPlaylists`, `MediaPlayerPlaylist` | W | W | web |
| Hub "view more" | `MediaPlayerHub` | W | N+W (`PlayerTvHubStage`) | web |
| Watchlist | `MediaPlayerWatchlist` | W | N+W (browse grid) | web |
| History | `MediaPlayerHistory` | W | W | web |
| Downloads | `MediaPlayerDownloads` (service + plugin are native) | W | - (confirm) | native store, web screen |
| Insights | `MediaPlayerInsights` | W | W | Portal API |
| Live TV | `PlayerLiveTv` | W | W | web (`plan.md`) |
| Settings (8 tabs, Logs, Save / Discard) | `MediaPlayerSettings` | N+W (scan-drawn; Logs tab W) | N+W (`NativeSettingsBridge`) | web (`localStorage`) |
| Watch Together lobby / invite | `WatchTogetherLobby`, `watchTogetherClient` | W | W | web + native host plugin |
| Screensaver | `PlayerTvScreensaver` | - | N+W (`NativeScreensaverView`) | web |
| What's New | `ApkWhatsNew` | W | W | web (bundled notes) |
| Video player | `MediaPlayerVideo` | N (`PlayerActivity`, payload from web) | N (same) | web builds the payload |
| Now-playing chip, pull-to-refresh, long-press hint | `MediaPlayerNowPlayingChip`, `PlayerPullToRefresh` | W | - | web |

## Next audit steps (before any logic moves)

- Walk each TV row on a TV emulator profile and correct the TV column where the code and the screen disagree.
- List every string the native views already carry vs. read from i18n (for the native string source).
- Write the localStorage export format for settings and memory (0.4) from the key list in finding 5.

## Risks

- **Size**: this is a rewrite of the app's logic (tens of thousands of lines); expect many stages and releases. Order by user impact and by what unblocks removal.
- **Fidelity drift**: web and native versions must stay identical until the web path is deleted; keep the recorded-parity checks.
- **User data loss on upgrade**: sign-in, settings, memory live in WebView storage today. Migration (0.4) is a hard gate.
- **Portal dependency**: some features need the Portal server; the native Portal client must handle offline / unreachable the way the web does.
- **TV performance and focus**: native TV views must keep D-pad latency low; test on emulator, then spot-check the stick before releasing.
- **Emulator-only testing**: sign-in and Plex Home flows need a real account on the emulator; do not clear app data casually (it signs the test device out).

## How we keep this current

- **Every commit that changes native work carries its plan update in the same commit** (State, Progress log line, new findings). No batching. A commit without the plan edit is incomplete; check `git show --stat` includes `native-everything-plan.md` before moving on.
- After every stage: set its State, add one line to the Progress log (what changed, commit), and note anything newly discovered (new screens, new dependencies).
- Detailed per-screen history stays in `native-phone-plan.md` (phone) and new `native-tv-plan.md` when TV work starts.
- Release steps (version bump, ApkWhatsNew note) are logged here when a native milestone ships.

## Progress log

- 3 Dec 2026: Phase 2: Home layer 2 started: `HomeHubBuilder` (`hubsFrom` + helpers) identical to JS on real hub data; 6 unit tests. Recorder gained `rechubs.sh`; debug hook now exposes `pms`, `hubsFrom`, `readHeroConfig`, `enabledServers`. `/hubs/home` returns 404 on SubZero (JS already tolerates it).
- 2 Dec 2026: Phase 2: Home layer 1 ported (`HomeHubs`, 8 tests); Home broken into 6 layers in the Phase 2 notes.
- 2 Dec 2026: Phase 2: `/servers` and `/servers/status` ported; both identical to JS on recordings (`PlexClient.servers` / `serversStatus`, `enabledOf`). Recorder now also captures `enabledIds`.
- 2 Dec 2026: rule added: plan updated in the same commit as every change.
- 2 Dec 2026: Phase 2: parity recorder built; `/libraries` and `mapItem` verified identical to JS on real server data.
- 2 Dec 2026: Phase 2: `mapItem` and subtitle labels ported (`PlexItemMapper`, `SubtitleLabel`).
- 2 Dec 2026: Phase 2: pure mapping helpers ported (`Js`, `PlexMapping`).
- 2 Dec 2026: Phase 2 started: Kotlin `PlexClient` plumbing and `/libraries` ported with tests. Clarified that on TV the native views are drawn over a web page that still lays out, feeds data and routes keys.
- 2 Dec 2026: Phase 0.2 done: Kotlin in the module, first data-layer port (`PlexImages.imageUrl`, byte-identical to the JS, 4 tests), full unit suite green, debug APK builds. Direction set: TV first, pixel parity.
- 2 Dec 2026: Phase 0.1b TV walk on `Television_1080p` (web layer hidden via CDP): Home, Watchlist, Settings, movie / show / season / episode Title pages, library home and Browse walked and the table corrected. Person is fully web on TV. Not yet walked (still from code): search, studio, collection, playlist, hub view-more, dialogs, screensaver.
- 2 Dec 2026: Phase 0.1 audit done from the code (findings and screen inventory above). Main discoveries: TV is native views over web-laid-out pages; the native player and every native screen still take data from the web; auth keys are already mirrored to native prefs, all other user data is localStorage only.
- 2 Dec 2026: plan created. Starting point recorded above. Phone Title page: built from item data, web page inert, default on (`7e78d2e5`, `253a1d52`).

## Next three steps (proposed)

1. Phase 0.1b: walk the TV rows on a TV emulator and fix the inventory's TV column.
2. Phase 0.4: write the user-data export / import design (keys in audit finding 5) before any logic moves.
3. Start Phase 2 with the Plex client for the endpoints the Title page and Home need most, with parity checks.
