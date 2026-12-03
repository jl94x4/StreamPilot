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
| 0.1 | Full audit of every reachable screen and dialog, phone and TV (what is web, what is native, what depends on web data). Result: "Audit findings" and "Screen inventory" below | ✔ (2 Dec). TV rows walked on the TV emulator for Home, Watchlist, Settings, movie / show / season / episode, library home and Browse (person is web on TV); search, studio, collection, playlist, hub view-more, dialogs and screensaver are still from the code |
| 0.2 | Add Kotlin to the Android module; unit-test setup for the data layer (JVM tests, no emulator needed) | ✔ (2 Dec: Kotlin 2.2.0, jvmTarget 17, `data/PlexImages.kt` + JVM test; also repaired the stale `PlayerKeyHandlerTest` fake so the whole suite runs) |
| 0.3 | Decide how native reads today's JS-held state during the transition (plugin bridge) and how it is retired | ✔ decided and built (3 Dec): no bridge needed, see Phase 0.3 / 0.4 decisions |
| 0.4 | Migration plan for existing user data (localStorage settings / memory / auth) into native storage; test with a real upgraded install before any WebView removal | ◐ designed (3 Dec), manifest in code; exporter and importer not written, upgrade test not run |

### Phase 1 — Auth, session, config
Plex sign-in (PIN), Plex Home profile switch, server list and connection choice (LAN / relay / plex.direct), Portal URL, first-run setup, boot flow. `NativeAuthView` and the boot splash already exist; the logic behind them is still web. State: ◐

### Phase 2 — Plex client in Kotlin (replaces `plexDirect.ts`)
State: ◐ (started 2 Dec; libraries, servers, item mapper and the first layers of Home done and verified)

`plexDirect.ts` is a Portal-API emulator (`handlePlayer`, about 55 `/api/media-player/*` routes over Plex). The Kotlin `PlexClient` exposes the same routes with the same JSON, so native screens and the JS fallback read identical data. Code lives in `plex-client/android/app/src/main/java/com/servermanagerportal/mediaplayer/data/`, tests in the matching `src/test` folder (JVM, no emulator).

**Rule: a route is done only when a recording of the real JS client matches the Kotlin output** (`scripts/parity/`, `PlexParityTest`). Hand-written unit tests cover what a recording cannot (shuffles, clocks, rare quirks).

**Verified against real recordings (two-server account, TV emulator):**

| Piece | Kotlin | Check |
|---|---|---|
| `GET /libraries` (multi-server keys, duplicate-title names) | `PlexClient.libraries`, `mapSections` | identical to JS |
| `GET/POST /servers`, `GET /servers/status` | `PlexClient.servers`, `serversStatus`, `enabledOf` | identical to JS |
| `mapItem` (movie, show, season, episode) | `PlexItemMapper` | identical to JS |
| `hubsFrom` on `/hubs/promoted` (9 hubs: Continue Watching, On Deck, Recently Added, collections, music) | `HomeHubBuilder.hubsFrom` | identical to JS |
| `pinnedHubs` filling 6 empty pinned shells (6 Plex requests replayed: Continue Watching, On Deck, 4 collections) | `HomeHubFiller.pinnedHubs`, `fillPlexHomeHub` | identical to JS, same requests |
| `loadRecentFallbackHubs` (2 libraries, Recently Added paged and collapsed) | `HomeHubFiller.loadRecentFallbackHubs`, `loadCollapsedRecentlyAdded` | identical to JS, same requests |

**Ported with unit tests only (no recording yet):** plumbing (`PlexServer`, `PlexHeaders`, `PlexQuery` with URLSearchParams semantics, `PlexRequests.guardSectionAll` server-crash guard, `PlexTransport`, `plexErrorMessage`), `PlexImages` (image URLs, byte-identical), `Js` (JS `Number` / `String` rules), `PlexMapping` (art / thumb stamping, hero backdrop, clear logo, cover art, external ids, ratings, Common Sense Media), `SubtitleLabel`, `HomeHubs` (hub identity, dedupe, same-title / same-label merge), `HomeHubBuilder` helpers (`plexListPath`, random-order detection, `withPlexSortParam`, `collapseRecentShows`, `asRecentlyAddedItem`, `asContinueWatchingItem`, section stamping). 54 JVM tests in `data/` (counted 3 Dec), 8 of them real-data parity tests.

**Home (`loadServerHome` 5178-5375 and `/home` 6809-6886, about 2,000 lines of helpers), by layer:**
1. ✔ Hub identity and merge helpers (`HomeHubs`).
2. ✔ Hub fetch and fill (`HomeHubBuilder`, `HomeHubFiller`): `hubsFrom`, `fillPlexHomeHub`, `pinnedHubs`, `sectionPinnedHubs`, `mapPool`, `loadCollapsedRecentlyAdded`, `topUpRecentShows`, `expandRecentSections`, `enrichThinRecentHubs`, `loadRecentFallbackHubs`. The paging edge cases (list that repeats, one-show bulk add, top-up) are covered by unit tests with a fake server, since the recordings only hit the early exit.
3. ✔ Continue Watching (`ContinueWatching`): `plexContinueWatchingItems` and `refreshContinueEpisodeThumbs` (with the fresh-meta `asContinueWatchingItem`) identical to JS on a real recording with the same Plex requests; `onDeckWeeks` / `withinOnDeckWeeks` and `stampShowLatestAired` unit-tested with an injected clock (the recording ran inside the 1.5 s weeks window and got no answer, so the weeks setting has no recording).
4. ✔ Home settings it reads (`HomeLibraries` = `homeLibraries.ts`; `HomeSettings` carries sort, home library picks, season-poster and phone flags, so Home needs no settings store yet). The hero config is read only for the season-poster flag; the hero mode itself belongs to layer 5.
5. ◐ Enrichment (`HeroEnrichment`, a `HomeEnrichment`): `enrichThinRecentHubs` (via `HomeHubFiller`), `stampHeroRows` (collection labels / random order / library, cached in a process-wide `HeroRowCache`, in memory only; the JS also persisted it), `attachHeroCoverArt` (inline coverArt, then metadata.provider.plex.tv with owner / account / server tokens, 2.5 s budget, misses remembered), `attachBecauseYouWatched` (up to 3 rows seeded from random Continue Watching titles, in the background, cached for the next pass like the JS) and `hydrateHubsBrandMeta` (network, studio, TMDB ids). 10 unit tests. On the real two-server Home the 4 hero rows and their cover-art counts match the JS exactly, and a later fast pass has 31 rows with 3 because-you-watched rows of 16 on both sides (different random seeds). Left: persisting the hero caches across launches.
6. ◐ `HomeLoader.load` = `loadServerHome` for one server, and `HomeService` = `GET /home` (own server awaited, 1.5 s / 4 s grace for the others, last good rows kept for late or pin-less servers, same-title / same-label merge, repeat-title drop). `HomeLoader` fast pass is identical to the JS on a real recording (pins did not answer in time, so it covers the Recently Added fallback, Continue Watching assembly, sections and the same Plex requests). `HomeService` has 6 unit tests. `LibraryNavOrder` (= `applyLibraryNavOrderToHubs` and helpers) is ported and applied by `HomeService` (5 unit tests; on the real two-server Home the 22 rows both sides share come in the same order). Left: the 45 s `/home` response cache, a recording where the pin lists do answer, a recording of the full pass (needs enrichment), and a two-server merge recording.

**Not started:** provider enrichment from `metadata.provider.plex.tv`, `mapExtrasList`, `mapFirstCharacters`, `mapFilterFacet`, library filters / home / collections routes, the `/item` sub-routes (subtitles, cast, more, rate, refresh, manage),  playlists and the Manage dialogs, Live TV, server discovery from plex.tv.

7. ◐ Library browse (`LibraryBrowse` = `GET /libraries/{key}`): facets, inProgress / unwatched, hdr / duplicate, media filters, type pin and the A-Z letter jump (binary search, origin cache) ported; 9 unit tests plus parity with real recordings (`libpage` filtered page, `libletter` A-Z jump on an 8.9k-title library): identical to the JS, same Plex requests.

8. ✔ `/item/{key}` (`ItemService`): metadata, show art / network / ids borrowed for seasons and episodes, children (all-episodes season dropped, playlist fallback), extras (library, embedded, provider), next-up episode, provider IMDb / RT ratings and Common Sense age rating. Identical to the JS on real recordings of a movie, show, season and episode (`itm_*`), same Plex requests (provider URLs matched on path). Not wired to a plugin method yet; the cross-server URL rewrite (`rebindToServer`) is not needed because the mapper is bound to its server per call.

9. ✔ Search (`SearchService` = `GET /search?q=`): Plex hub search on every enabled server in parallel, people first then titles, media-info backfill, "Search in" exclusions (passed in; the setting lives in the WebView settings until Phase 0.4), identical to the JS on a real two-server recording (`srch`).

10. ✔ Studio / network page, collection page and person page (`LibraryPages`): identical to the JS on real recordings (`pg_studio`, `pg_coll`, `pg_person` with two servers). The person profile (biography, dates) comes from Plex Discover and Wikipedia, not Plex data: `LibraryPages` takes it through a `profileFor` seam (the parity test feeds it the recorded profile), and `PersonProfiles` is now that loader (3 Dec, parity on 5 recordings, routed). Random-order collections are shuffled by an injectable shuffler.

11. ✔ Watch history, Insights (quick and full paging, retry, `incomplete`) and the Watchlist (`ActivityPages`): identical to the JS on real recordings (`act_hist`, `act_ins` quick, `act_wl` with 96 titles over two servers). Watchlist matching by guid then title, friend-server cache (10 min) and the 2.5 s wait are ported; Discover URLs are matched on path in the test. Watchlist add/remove (writes) still JS. The three fixtures are about 5 MB together.

12. ✔ Writes (`PlexWrites`): playback timeline, watched / unwatched, rating, remove from Continue Watching (with the clear-progress fallback), library scan, metadata refresh, collection targets / create / add, Watchlist add and remove. Checked by `PlexWritesTest` against requests the JS client made for 18 calls, recorded with `scripts/parity/recwrite.sh` (fetch stubbed, so nothing reached Plex): same method, URL and session header. That test also found the Plex.tv query helper encoding `*` where the JS does not (fixed, `ItemService.withPlexQuery`). Needs a non-GET sender (`PlexSender`, `HttpUrlSender`).

13. ✔ Live TV reads (`LiveTv`, `LiveTvService`): sources (DVRs, EPG prefix discovery, channels), guide (grid query forms tried in order, cached winner, window clipping) and on-now (watchnow, library backdrop borrowing). Identical to the JS on real recordings (`ltv_src`, `ltv_guide`, `ltv_onnow`). Not ported: the TMDB / Discover backdrop route (tune / stop are item 18). Deliberate difference: thumbs use each server's own image mapper (the JS used the primary's).

14. ✔ Playlists (`Playlists`): the video playlist list and a playlist's items on the primary server, identical to the JS on real recordings (`pl_list`, `pl_items`, 77 items). Playlist create / edit is not a route in the JS client either.

15. ✔ Item sub-routes (`ItemSubRoutes`): cast, popular tracks, radio, voice activity, subtitle search and `/more` (extras, related rails, on deck, genre rails with the facet lookup). Identical to the JS on real recordings (`sub_more_movie`, `sub_more_show`, `sub_cast_movie`, `sub_voice_movie`, `sub_subs_movie`, `sub_pop_artist`, `sub_radio_artist`); radio shuffles in both, so its test compares the first track and the set of songs. The voice-activity binary probe goes through a seam (not exercised: the recording needed none).

16. ✔ Manage dialogs (`ManageService`): analyze, artwork (list, pick, add by URL, upload from the gallery), edit fields, match search / match / unmatch and play history. Reads are identical to the JS on real recordings (`mg_art_poster`, `mg_art_art`, `mg_art_logo`, `mg_fields`, `mg_matches`, `mg_history`). Writes are checked by `ManageServiceTest` against requests the JS made for 21 calls with fetch stubbed (`scripts/parity/recmanage.tpl.js`, `TPL=recmanage.tpl.js OUT=manage recwrite.sh`), including the upload's body bytes and content type and every error message. Found and fixed `PlexImages.imageUrl(original=true)` dropping an existing query's re-serialisation. Thumbs use the item's own server (the JS used the primary's). History fixture has no rows (this account's item had no plays); the join with account and device names is covered by code only.

17. ✔ Artist facts and subtitle download (in `ItemSubRoutes`): artist facts (Plex styles and moods, MusicBrainz kind, dates and area, 503 retry, session cache) identical to the JS on a real recording (`af_artist`); the subtitle download sends the same PUT and polls the same metadata reads as the JS (`subdl`, recorded with fetch stubbed and the new stream injected after the PUT). Both waits go through a sleep seam. MusicBrainz is sent with a plain `StreamPilot` User-Agent (the WebView sent its own).

18. ✔ Live TV tune and stop (`LiveTvTune`): tries each id a channel can have (lineup, device, key, number), reads the tune reply however PMS nests it, then asks the universal transcoder for its decision and start (retrying once on a 400) before returning the playlist address. Checked against the requests and replies the JS produced for 8 cases (`ltune`, recorded with fetch stubbed so no tuner was touched), including the second-candidate retry, every error message and the 400 retry. The JS's no-session branch can never run (a rating key always yields a session) so it is not ported. Needs a POST that returns its body (`PlexPoster`). The playlist-wait helper is JS-only dead code once a session exists, so it is not ported either.

20. ✔ Play route (`PlayService`, group `play`): picks the media, audio and subtitle track (language, forced / always, Plex's own pick), applies the resume rules, decides Direct Play or a transcode (the native codec / container rules, burn-in policy, audio boost / dialog / loudness, Away quality), builds the stream address (direct file, or the video / music universal transcoder URL), saves the track pick on the part, warms the transcoder, and returns the payload the native player starts from. Identical to the JS for 19 recorded titles and settings (`play`: movie default, 1080p, setting-driven quality, forced HLS, resume and small offsets, subtitles always / off / burn, audio boost, dialog boost, audio language, second version, episode, show and season resolving to an episode, an artist's first track, a random session, unknown title), with the writes and warm-up requests compared. Also identical on the TV emulator with the real settings (movie, episode, show; the account's default quality made all three transcodes). The web layer still supplies two things the app does not hold natively yet: the playback settings (two localStorage stores) and the connection type; the route takes them as context. Not ported: clip trailers' exact-offset path is ported but not recorded; `extraMetaByKey` (opening a remote extra that is not in the library) falls back to the JS.

21. ✔ Account routes (`AccountService`, group `account`): `/me` (name, avatar, admin flag from the chosen Plex Home profile or the account), Plex Home profile parsing (JSON in every shape Plex uses, XML, v2 then v1 fallbacks, avatar synthesis), `GET /servers` (saved servers and their switches) and `/servers/status` (parallel `/identity` probes, 4.5 s then 6 s). Identical to the JS on recordings (`acct_me` scrubbed of email, pin and tokens; `acct_servers`, `acct_servers_status`) and identical live on the TV emulator with the flag on vs off. Read-only: switching servers (`POST /servers`) and finding servers (discovery) are not ported.
22. ✔ Server discovery (`ServerDiscovery`, not wired yet): lists the account's servers from plex.tv (own servers first, Plex Media Servers only) and picks one answering address each: the address that worked last time on its own, then secure local and secure remote together, then any local / any direct, then the relay. Same wait rule as the JS (go on once one of your own servers answers plus a 1.5 s grace; a slow server joins later through a callback, keeping the person's unticked servers off). Tested on synthetic resources for every branch (7 tests); not recorded against the JS because the winner of an address race depends on timing. It has no caller until native code owns the server list (the JS writes it while the WebView exists); `save` is the seam for that.
23. ✔ Sign-in (`PlexAuthService`, `ServerStore`; not wired, for the day native owns the writes): Plex PIN login (long or `plex.tv/link` short code), the poll that turns an entered code into a saved session and a server search (a failed search signs back out), the Home profile picker data, profile switch with PIN (tries the three plex.tv addresses, reads the token from JSON or XML, retries the server search once after a correct PIN), session check (offline with a saved server still counts as signed in) and logout. Writes the same keys as the JS (`plexClient.sessionToken`, `plexOwnerToken`, `plexHomeUserId`, `plexServers`, `plexServer`) so either side reads a sign-in made by the other. Tested against stubbed plex.tv replies (15 tests, every message string and branch of the JS); not recorded, because a recording would need a real sign-in. Remaining sign-in work: the `POST /servers` switch write, first-run setup, and a native sign-in screen driving this.
19. ◐ Wired in, opt-in (3 Dec): `PlexRoutes` maps the media-player routes onto the services above and the `PlexClient` plugin has a `route` method; `plexDirect.ts` `handlePlayer` asks it first when localStorage `smpNativeRoutes` lists groups (`browse`, `item`, `search`, `pages`, `activity`, `playlists`, `livetv`, `writes`, `manage`, or `all`). Anything not ported (servers write, settings) or in a group that is off falls through to the JS. Checked live on the TV emulator (debug APK, two servers) with the flag on vs off: item (movie), cast, search (652 KB), Live TV sources and playlists return the same JSON as the JS client; `PlexRoutesTest` checks the routing against the recordings. Caveats: the JS caches (home pins, the 45 s player GET cache, item owners) are not touched by Kotlin-handled routes, and `/libraries` is cached outside `handlePlayer` so the flag does not reach it. **On by default since 3 Dec** (unset `smpNativeRoutes` = `all`; `off` or `none` turns it off; a list picks groups). The caveats were dealt with: this file's 45 s GET cache already sits in front of `handlePlayer` (and so also covers `/libraries`), so Kotlin skips its own when the web layer passes `webCache`; item owners are now remembered from the items Kotlin answers with. Checked on the TV emulator, default vs `off`: libraries, me, servers, servers/status, playlists, history, watchlist, search and a library page return identical JSON, Home renders.

**Recorder tooling:** `window.__plexDirectRequest` and `__plexDirectInternals` (debug hook at the end of `plexDirect.ts`), `scripts/parity/{rec,recitem,rechubs,recfill}.sh`, `fixture.py` (masks hosts and ids, token is `TOKEN`). Fixtures hold real library titles: keep them out of any public push. Record only once Home has finished loading, or the JS global `mapServer` skews the result.

**Finding (3 Dec): the JS fill path can download a whole library.** For a pinned Recently Added row that arrives without inline items, `fillPlexHomeHub` asks `/library/sections/6/all?sort=addedAt:desc&X-Plex-Container-Size=36&count=36&type=1` with no `X-Plex-Container-Start`. Plex then ignores the size and returned all 8,908 movies (20 MB, one request). The Kotlin port copies this for parity; the native client should add `X-Plex-Container-Start=0` once parity is recorded. Worth fixing in the JS too.

**Parity caveats:** shuffled rows and `Date.now()` caches cannot match a recording exactly; they are tested with injected randomness and clocks. `/hubs/home` returns 404 on SubZero (the JS tolerates it; so does the Kotlin).

### Phase 3 — Portal client in Kotlin
`/api/player/*` (home, hero, insights, settings sync, watchlist, playlists, search/popular), `/api/discovery/*` (facts, ratings, search, requests as used by the app), `/api/auth/*`. State: ◐
1. ◐ (3 Dec) `PortalClient` ports every call `plexDirect.ts` makes to the user's own Portal: `/api/discovery/proxy/...` (`tmdbCall`, search, find), `/api/public/media-player/trending-week`, `/api/public/media-player/service-logos` (public first, then the proxy). Null on no address, no answer or non-JSON, so callers fall through as the JS does; the optional TMDB-key legs stay with the caller. `PlexRoutes` group `discovery` answers `GET /api/discovery/proxy/find/{id}` and `/proxy/{movie|tv}/{id}` from it (null = JS carries on). 6 tests with a scripted Portal (no recording: the Portal address is the user's own). The JS asks the plugin first for `find` and the service-logo detail route (group `discovery`, off unless `smpNativeRoutes` lists it; checked on the TV emulator: no Portal address gives `handled:false`, a blank id gives the empty shape, group off gives `handled:false`). The router's 45 s GET cache is now process-wide (the plugin builds a router per call, so the per-instance cache never hit). Note: plexDirect.ts has no `/api/player/*` calls, it emulates that API; the Portal is only used for the calls above.

### Phase 4 — Settings and memory native
Native settings store with the same keys and defaults, watch memory, spoiler rules, theme and look settings (accent, font, corner and text size). One-time import from WebView storage. State: ◐
1. ✔ Settings read natively (3 Dec): `userDataExport.ts` (the 0.4 exporter, started a few seconds after boot, then on a settings change or when the app is left; only changed keys are written, never on the press path) copies the 15 `MIGRATE` keys (now including `plexClient.directSettings`, which was unclassified) into Capacitor Preferences as `smp.export.v1.<key>` and sets `smp.export.v1.done`. Checked on the TV emulator: all keys and `done` appear after launch. `PlayerSettingsModel` ports `DEFAULT_PLAYER_SETTINGS` and `normalizePlayerSettings` (about 120 settings; legacy skip and cinema-trailer switches, the one-off Continue Watching sort reset, list clean-ups, home-row and library order rules); identical to the JS (recorded with esbuild + node, `scripts/parity/recsettings.mjs`) on 30 stored-value cases including junk types, nulls and legacy values. `NativeSettings` reads the exported blobs (`player()`, `direct()`, `forPlay()`); `/play` uses the web layer's context when it has one and the exported settings otherwise. Read-only: JS still owns writes. 3. ✔ Memory stores (`PlayerMemory`, 3 Dec): the audio / subtitle choice per show (read, write, delay, rematch across episodes by language, the language alias table), recent searches (with the shorter-typing rule) and titles opened from search, titles just finished (24 h, so Continue Watching does not bring them back), the tab each library was left on (with the Settings override), the long-press and What's New seen-flags, first-run-setup pending, the Home billboard config, UI locale, last seen version. Same stored JSON as the JS; replayed against a 115-step scripted run recorded from the real `playerMemory.ts` (`scripts/parity/recmemory.mjs` bundles it in node), answers and stored values compared after every step. Reads the exported copy (`EXPORT_PREFIX`, read only) now, the native copy (`NATIVE_PREFIX`) later. Left out on purpose: the version pick (`media-index`, classed DROP), the local-playback and library-state stores (still REVIEW), and the Now Playing companion watchlist (Portal feature, Phase 3). Differences: the JS keeps its finished list in memory after first load; Kotlin re-reads it, so an entry older than 24 h drops on read instead of on the next note.
2. ✔ Importer (`UserDataImporter`, not called yet): copies each exported key to `smp.native.v1.<key>` once, only after the exporter finished a pass, never over a native value, and marks `smp.native.v1.imported`; `CapacitorPrefs` can now write. It runs on the first native-only launch. Not done: the other MIGRATE stores' readers and native writes of settings; Not done (original list): native writes, and the other MIGRATE stores (finished marks, A/V choices, library prefs, searches, local watchlist). Fixed in the same pass: the first wiring merged the defaults over the player settings, so burn-in, audio boost, passthrough, dialog boost and loudness never reached the Kotlin `/play`; the JS `/play` itself was right (it reads those from the player settings). Both the web hook (`playSettingsForNative`) and `NativeSettings.forPlay` now take those five from the player settings.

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

## First fully native TV screen: Watchlist (design, 3 Dec 2026)

Chosen with the user: TV Watchlist, behind a flag, nothing changes until it matches the web page pixel for pixel. Baseline screenshot: `scripts/parity/out/watchlist-tv-baseline.png` (1920x1080, emulator, 96 items; untracked, it shows real titles).

**What exists today.** `MediaPlayerWatchlist` (web) fetches the list, draws the "Watchlist" title in the DOM and keeps an invisible copy of the grid for actions; `useNativeBrowseGrid` measures that copy (`measureBrowseLayout`) and sends cards plus layout numbers to `NativeBrowseGrid` inside `NativeHomeView`, and the page's hidden cards handle open / long-press / menus. So the native grid is positioned by web layout, and the item menu, focus return and back all live in the web page.

**Baseline numbers** (web page at CSS zoom 0.5, so multiply by 2 for screen px on a 1920x1080 TV): title "Watchlist" at x 121.5, y 24.3 px, 54 px / weight 900 / line 72 px / letter-spacing -1.35 px, white, SMP Circular Std. Grid at x 121.5, y 82.8: 8 columns, card 211.6 px wide, poster 317.4 px tall (2:3), column and row gap 22.5 px, content width 1771.5 px. Caption: top gap 12.8 px under the poster, title 30.6 px / weight 500 / line 38.3 px, sub line 25.2 px / line 45 px (`sub` = year; `note` = new-season notice when the setting is on). Row pitch 373 px. The focus ring is the Browse ring already measured (stroke = density x 1.5 x scale + 1).

**Slices.**
1. Native data: a plugin method (or `route`) that returns the card payload for a list (Kotlin: `nativeCardImage`, captions incl. `premiereLineText` and its strings, progress, watched, tick position) so the screen no longer needs the web items. Parity: the same JSON as `buildNativeBrowsePayload` on recorded items.
2. Layout constants: the numbers above as a native layout (no `measureBrowseLayout`), scaled by the screen, checked against the baseline.
3. Native title, empty and error states (`PlayerTvStatusPanel` look), loading skeleton.
4. Actions: open (emit to web, as `browseOpen` does), long-press item menu (web item menu opened from the item key, no hidden cards), back and left-to-menu hand-off, focus return from a title.
5. Flag `smpNativeScreens=watchlist` in the web page: it mounts nothing but a placeholder and tells native to show the screen; compare screenshots, then default on.

**Slice 1 done (3 Dec).** `BrowseCards` (artwork resize and absolute URL, captions, premiere notice with `newSeasonInfo` rules, progress, watched, tick) is identical to the JS `buildNativeBrowsePayload` cards on 44 items x 3 setups (real watchlist items plus edge cases: new-season notices, music, empty titles, relative art, square grid), recorded with `scripts/parity/recbrowse.mjs` (node + esbuild). `WatchlistScreen` builds the cards from the Watchlist route and the native settings, and the plugin method `PlexClient.watchlistCards` returns them (live on the emulator: 96 cards, keys, titles and art equal to the web items, 4.6 s cold). Hero-rail cards are not supported (a Browse grid has none). Only the English premiere strings exist (the other locales fall back to them in the web too). **Slice 2 done (3 Dec).** `BrowseLayout.tvWatchlist(menuOpen)` holds the layout as constants (captured from the `setBrowse` call the web page really makes, at vw 960 in the page's layout units: menu closed = 8 columns, cardW 106, padL 60.75; menu open = 7 columns, cardW 106.5, padL 166.5; both with padT 41.4, captions 7.65 / 6.3 type, radius 3). `watchlistCards({menuOpen})` now returns `{count, cards, layout, vw}`. Checked pixel for pixel on the TV emulator: pushing the native-built cards and layout into the native grid gives a screenshot with 0 pixels different from the web-measured one, for both the closed and the open menu (and a deliberately wrong layout differs by 1.1 million pixels, so the check can fail). Not yet constants: the "Watchlist" title (x 60.75, y 12.15, 27 / 900 / line 36, letter-spacing -0.675 in the same units), the square variant, other screen widths (the web page is 960 wide at the TV density; a TV with a different logical width is untested). **Slice 3 started (3 Dec): the title.** `BrowseLayout.tvTitle` + the `title` object in `WatchlistScreen.load`, drawn by a new `TitleView` in `NativeBrowseGrid` (scrolls away with the grid; an empty grid reports scroll 0). The measured numbers are x 60.75, y 12.15 and, because the page runs at zoom 0.5, size 13.5 / line 18 / weight 900 (not the CSS 27 / 36). Against the web heading on the emulator the ink box is identical (x 122..235 vs 122..236, y 29..48) but it is NOT pixel-identical: about 470 of 15,000 pixels in the heading area differ at edge level (Android rasterises the font slightly differently; letter-spacing -0.3 and a one-unit baseline nudge were fitted by trial). Menu-open title position (x 166.5) is assumed from the grid padding, not measured. **Slice 3 states (3 Dec):** `NativeBrowseGrid` now has a `StatusView` (payload `status`) and stays visible with zero cards when it has a title or status; `WatchlistScreen.load` adds the empty panel when there are no cards and `failed(message, retry)` gives the Retry panel; layout from `BrowseLayout.tvStatus`. Baselines: the web page could not be pushed into these states by fetch or token overrides, so the web panel markup was measured by injecting it into the live page (zoom 0.5: message 11.25 / line 15.75, Retry 22.5 high, radius 6.75, yellow F7C600; the Back button is hidden on a TV, so the error state is the message and Retry only). Native vs the injected web panel on the emulator: ink boxes within 1 px (Retry button 966..1047 vs 965..1049), about 500 differing pixels in the panel (anti-aliasing); the message size (11.6) and top (one unit up) were fitted because Android sets this font a little narrower and lower. The empty-state position is derived from the error one (the injected empty baseline had a different gap), not measured directly. Not done: loading skeleton (24 placeholder cards), menu-open width, real Retry/Back key handling (slice 4). **Slice 4 done in its first form (3 Dec): flag `smpNativeScreens=watchlist`.** With the flag, the Watchlist's native grid is fed by Kotlin (`PlexClient.watchlistCards`: cards plus both layouts, `loadKotlinWatchlistScreen`) instead of `measureBrowseLayout` + `buildNativeBrowsePayload`; the page's header, hidden poster copy and event wiring stay, so every action is the existing path: open (Right then Enter opened the second title), long-press menu (item menu shown), Back (returns to the grid), Up hand-off (stays put on the Watchlist). Screenshot flag on vs off: 0 pixels different (outside the clock). Back lands on the first poster with the flag off too (existing behaviour, not changed). Costs: the Kotlin fetch is about 6 s cold on the emulator, so the grid appears later than the web-measured one (the Kotlin side needs a shared Watchlist cache before this can be the default); and the page still loads its own items for the hidden copy (a second fetch). The page still owns the title and the empty/error panels (the native ones from slice 3 are not hooked in yet), and the menu/open/back events are still handled in JS: no native action handling yet. Slice 5 (default on, native title/panels hooked in, native action handling) not started.

## Phase 0.3 / 0.4 decisions (3 Dec 2026)

**0.3: reading JS-held state. No plugin bridge.** The server list, client id and tokens are already mirrored by `authPersistence.ts` into Capacitor Preferences, which is the `CapacitorStorage` SharedPreferences file with the keys unchanged. Checked on the TV emulator: `plexServers`, `plexServer`, `plexClientId`, `sessionToken`, `plexOwnerToken`, `authMode`, `plexHomeUserId`, `plexHomeAutoSignIn` are all there. `MirroredPlexState` (a `PlexState`, 6 tests) reads them in place, with the same parsing rules as `readServerList` / `enabledServers` / `readLegacyServer`.
- **Read-only while the WebView exists.** On boot the JS copies localStorage over the mirror when localStorage has a value, so a native write would be overwritten. The JS owns every write until the WebView is removed.
- **Retirement:** when the WebView goes, native code writes the same keys to the same file. Sign-in therefore needs no migration at all.
- The client id is never generated natively (the JS makes it on first run and mirrors it); a missing one reads as the JS fallback `streampilot-android`.

**0.4: everything else (settings, memory, seen-flags).** localStorage lives inside the WebView's own storage, so once the WebView is gone native code cannot read it. Decision: **export in the last release that still has the WebView** (the "bridge release").
1. The bridge release's JS writes every key in `UserDataManifest.MIGRATE` into Capacitor Preferences as `smp.export.v1.<key>` (same file, same plugin as the auth mirror), then sets `smp.export.v1.done`. It re-exports on each launch until the native-only release ships, so later setting changes are not lost.
2. The native-only release imports from those keys into the native store on first launch, then leaves them for one more release as a fallback. Caches (`UserDataManifest.DROP`) are not exported: they rebuild from Plex.
3. Not chosen: a hidden headless WebView in the native-only build to read localStorage once. It keeps the WebView dependency alive and fails in the way we are trying to avoid.
4. Gate: before any WebView removal, install the bridge release over a real used install, check the exported keys against its localStorage, then install the native-only build over it and compare settings, finished marks, A/V choices and the local watchlist.
- `UserDataManifest` classifies each key: AUTH (read in place), MIGRATE (15 keys), DROP (17 cache / scroll / focus keys), REVIEW (5 keys still to check: local playback, library home / state stores, screensaver place, now-playing companion). Anything unlisted reads as "unknown" and must be classified before the exporter ships.
- Open: the portal's own keys (`portal-theme`, collexions and poster-set filters) are not player data and are left out.

## Kotlin Home in the app: shadow mode (3 Dec 2026)

The Kotlin client is now reachable from the app without changing what the user sees. `PlexClientPlugin` (Capacitor plugin `PlexClient`, method `home`) runs `HomeService` on `MirroredPlexState` with the real HTTP transport. When localStorage `smpNativeHomeShadow` is `'1'`, the JS `/home` handler (`nativePlexClient.ts`) asks Kotlin for the same Home after it has built its own, and leaves the difference on `window.__nativeHomeShadow` (and the console). Off by default; no screen uses the Kotlin result yet.

First real run (TV emulator, two servers, full pass, 28 hubs on both sides): same hubs, same 73 Continue Watching items in the same order, same item counts per row. Differences, all understood: (1) hub order, because `applyLibraryNavOrderToHubs` was not ported yet (fixed the same day: `LibraryNavOrder`, rows now in the same relative order); (2) five rows whose items differ because the Plex request is `sort=random` (JS and Kotlin each get a different random 24 / 59). Fast pass: the Kotlin continue and on-deck requests timed out because the JS and Kotlin loads hit the slow server at the same moment, which is a shadow-mode artefact (do not leave it on for normal use; SubZero is fragile).

**Kotlin as the Home source (experimental, hidden).** localStorage `smpNativeHomeSource` = `'kotlin'` makes the `/home` handler return the Kotlin payload instead of loading Home in JS (falls back to the JS client if the plugin is missing or fails). Checked on the TV emulator: Home draws with the billboard, Continue Watching with progress bars and Trailers, and the log shows the plugin being called for every Home load. Remaining differences from the JS Home: no 45 s `/home` response cache and the hero caches are not saved between launches; everything else on the Home path is ported. Off by default; switched off again on the test device. Phone uses the same handler, so it is covered by the same flag but was not looked at.

To use the shadow compare: set the flag over CDP (wait about 20 s before restarting so localStorage flushes), relaunch, read `window.__nativeHomeShadow` after Home finishes.

## Next audit steps

- Walk the TV rows not yet walked: search, studio, collection, playlist, hub view-more, dialogs, screensaver.
- List every string the native views already carry vs. read from i18n (for the native string source).
- Classify the 5 REVIEW keys in `UserDataManifest`, then write the JS exporter and native importer (0.4).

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

- 3 Dec 2026: because-you-watched and brand metadata ported (`HeroEnrichment`); fast pass after a full pass has 31 rows with 3 because rows on both sides.
- 3 Dec 2026 (`bae53e80`): hero enrichment ported (`HeroEnrichment`: hero-row flags, collection facts, hero cover art); 4 hero rows and their art counts match the JS on the real Home. Shadow compare now also checks `heroRow` and `heroArt` counts.
- 3 Dec 2026 (`87a160a8`): Home can be served by the Kotlin client behind hidden flag `smpNativeHomeSource=kotlin` (JS fallback on failure); TV emulator Home draws from it. Enrichment rows missing.
- 3 Dec 2026 (`f8d460e5`): `LibraryNavOrder` ported (Settings library order for Home rows); shadow run shows the same row order as the JS. Plugin and shadow call now pass `libraryNavOrder`.
- 3 Dec 2026 (`c06c84fd`): Kotlin Home reachable in the app in shadow mode (`PlexClientPlugin`, `nativePlexClient.ts`, flag `smpNativeHomeShadow`); first real two-server comparison matches except hub order and random rows.
- 3 Dec 2026 (`f1377159`): Phase 0.3 / 0.4 decided: native reads the mirrored auth keys in place (`MirroredPlexState`, read-only until the WebView goes); other user data is exported by the last WebView release and imported natively (`UserDataManifest`). 9 unit tests.
- 3 Dec 2026 (`d193d013`): Phase 2: `HomeService` (multi-server `/home` merge, late-server handling, last-good rows) with 6 unit tests, and `PlexParityTest.homeFastPass`: `HomeLoader` fast pass identical to the JS on a real recording. Fixture transport now honours recorded HTTP errors. New recorder `rechome.sh`; debug hook also exposes `loadServerHome`, `homePinCache`, `onDeckWeeksCache`.
- 3 Dec 2026 (`1154b9b3`): Phase 2: Home layers 4 and 6 (single server): `HomeLibraries`, `HomeSettings`, `HeroRowCache`, `HomeEnrichment` seam and `HomeLoader.load` (`loadServerHome`); 8 unit tests with a fake Plex. Not yet checked against a recording; enrichment and the `/home` multi-server merge remain.
- 3 Dec 2026 (`1f17047c`): Phase 2: Home layer 3 done: `ContinueWatching.kt` (Plex continue hub with sort-only viewed times, weeks-to-consider cut-off, latest-aired stamp, fresh artwork refresh); `PlexParityTest.continueWatching` matches the JS on a real recording; 8 unit tests. Debug hook also exposes `plexContinueWatchingItems`, `refreshContinueEpisodeThumbs`, `onDeckWeeks`, `withinOnDeckWeeks`; new recorder `reccont.sh`.
- 3 Dec 2026 (`a92a812f`): Phase 2: Home layer 2 finished: `HomeHubFiller` (`fillPlexHomeHub`, `pinnedHubs`, recently-added paging, fallback hubs) identical to JS on two real recordings with the same Plex requests; 7 unit tests for paging edge cases. Found that the JS fill path can fetch a whole library in one request (see Phase 2 finding). Debug hook now also exposes `pinnedHubs`, `loadRecentFallbackHubs`, `fillPlexHomeHub`; new recorder `recfill.sh`.
- 3 Dec 2026 (`0f51edfd`): Phase 2: Home layer 2 started: `HomeHubBuilder` (`hubsFrom` + helpers) identical to JS on real hub data; 6 unit tests. Recorder gained `rechubs.sh`; debug hook now exposes `pms`, `hubsFrom`, `readHeroConfig`, `enabledServers`. `/hubs/home` returns 404 on SubZero (JS already tolerates it).
- 2 Dec 2026 (`7bbae404`): Phase 2: Home layer 1 ported (`HomeHubs`, 8 tests); Home broken into 6 layers in the Phase 2 notes.
- 2 Dec 2026 (`2f6d8863`): Phase 2: `/servers` and `/servers/status` ported; both identical to JS on recordings (`PlexClient.servers` / `serversStatus`, `enabledOf`). Recorder now also captures `enabledIds`.
- 2 Dec 2026 (`2c331050`): rule added: plan updated in the same commit as every change.
- 2 Dec 2026 (`8be26b51`, `615a5d4b`): Phase 2: parity recorder built; `/libraries` and `mapItem` verified identical to JS on real server data.
- 2 Dec 2026 (`4dc1eafd`): Phase 2: `mapItem` and subtitle labels ported (`PlexItemMapper`, `SubtitleLabel`).
- 2 Dec 2026 (`bad1bfa0`): Phase 2: pure mapping helpers ported (`Js`, `PlexMapping`).
- 2 Dec 2026 (`ccdda8bc`): Phase 2 started: Kotlin `PlexClient` plumbing and `/libraries` ported with tests. Clarified that on TV the native views are drawn over a web page that still lays out, feeds data and routes keys.
- 2 Dec 2026 (`275a0e81`): Phase 0.2 done: Kotlin in the module, first data-layer port (`PlexImages.imageUrl`, byte-identical to the JS, 4 tests), full unit suite green, debug APK builds. Direction set: TV first, pixel parity.
- 2 Dec 2026 (`c2dde66b`): Phase 0.1b TV walk on `Television_1080p` (web layer hidden via CDP): Home, Watchlist, Settings, movie / show / season / episode Title pages, library home and Browse walked and the table corrected. Person is fully web on TV. Not yet walked (still from code): search, studio, collection, playlist, hub view-more, dialogs, screensaver.
- 2 Dec 2026 (`67a46e00`): Phase 0.1 audit done from the code (findings and screen inventory above). Main discoveries: TV is native views over web-laid-out pages; the native player and every native screen still take data from the web; auth keys are already mirrored to native prefs, all other user data is localStorage only.
- 2 Dec 2026: plan created. Starting point recorded above. Phone Title page: built from item data, web page inert, default on (`7e78d2e5`, `253a1d52`).

## Next three steps (proposed)

1. Finish Home: library nav order, a recording where the pin lists answer, then enrichment (layer 5) after the hero decision.
2. 45 s `/home` cache and hero cache persistence, then make Kotlin the default Home source on a real device walk (phone and TV); write the 0.4 exporter / importer; then the next Phase 2 routes (library browse, `/item`).
3. Library browse (`/libraries/{id}`, filters, A-Z) and the full `/item` route, since the TV Browse grid and Title page need them next.
- 3 Dec 2026: `LibraryBrowse` Kotlin port of the library page route with unit tests; parity recording against a real library still to do, then `/item`.
- 3 Dec 2026: library browse parity recorded from the emulator (`libpage`, `libletter`); Kotlin identical to JS. Note: `rec.sh` routes with `&` need `\&` (sed).
- 3 Dec 2026: fixed native Browse / detail rail / episode rail focus ring: with the White accent (sent as an empty colour) they fell back to amber instead of the Home ring white. Checked on the emulator (white, thin).
- 3 Dec 2026: `ItemService` Kotlin port of `GET /item/{key}` with parity on four real recordings; next: search, person / studio / collection, then the item sub-routes.
- 3 Dec 2026: `SearchService` Kotlin port of `/search` with parity on a real recording; next: person / studio / collection routes.
- 3 Dec 2026: `LibraryPages` (studio, collection, person) Kotlin port with parity on real recordings; person profile loader (Discover + Wikipedia) deliberately left on the JS side behind a seam.
- 3 Dec 2026: `ActivityPages` (history, insights, watchlist read) Kotlin port with parity on real recordings; next: writes (watched, rate, timeline, playlists, collections), Live TV, then the remaining item sub-routes.
- 3 Dec 2026: `PlexWrites` Kotlin port with request-level parity against stubbed-fetch JS recordings; fixed `*` encoding in the Plex.tv query helper; next: Live TV, playlists, Manage dialogs, item sub-routes.

- 3 Dec 2026: Live TV reads (sources, guide, on-now) Kotlin port with parity on real recordings; grid queries with `<`/`>` are percent-encoded before resolving; next: playlists, Manage dialogs, item sub-routes.
- 3 Dec 2026: `Playlists` Kotlin port with parity on real recordings; next: Manage dialogs, item sub-routes.
- 3 Dec 2026: `ItemSubRoutes` Kotlin port (cast, popular, radio, voice activity, subtitle search, more) with parity on real recordings; next: artist facts, subtitle download, Manage dialogs.
- 3 Dec 2026: `ManageService` Kotlin port (Manage menu reads and writes) with parity; fixed original-image URL query handling; next: artist facts, subtitle download, Live TV tune/stop.
- 3 Dec 2026: artist facts and subtitle download Kotlin ports with parity; next: Live TV tune / stop, then wire the services into the plugin.
- 3 Dec 2026: `LiveTvTune` (tune and stop) Kotlin port with request-level parity on stubbed recordings; next: wire the Kotlin services into the plugin, then the ring thickness.
- 3 Dec 2026: `PlexRoutes` + plugin `route` + `smpNativeRoutes` flag wire the Kotlin services into the app (opt-in); verified live on the emulator against the JS client.
- 3 Dec 2026: `PlayService` (the `/play` route) Kotlin port with parity on 19 recordings and live on the emulator; routed behind `smpNativeRoutes` group `play`; next: server list / sign-in, settings and memory natively (the web layer still feeds `/play` its settings).
- 3 Dec 2026: native settings: `userDataExport.ts` exporter live on the emulator, `PlayerSettingsModel` (defaults + `normalizePlayerSettings`) identical to the JS on 30 recorded cases, `NativeSettings` feeds `/play` when the web layer sends none; fixed the play-settings merge so burn-in / boost settings reach the Kotlin `/play` (my hook's bug, not the JS `/play`'s).
- 3 Dec 2026: Browse grid focus ring thickness matched to Home's: measured on the emulator at 'thin', Browse drew about 1.3px against Home's 2.3px (1px short at 1.0 too); one pixel added, now 2.25px vs 2.34px.
- 3 Dec 2026: `AccountService` (`/me`, `GET /servers`, `/servers/status`) Kotlin port, parity on recordings and live; routed behind group `account`; next: server discovery and the server write, then PIN sign-in.
- 3 Dec 2026: `ServerDiscovery` Kotlin port with branch tests; waiting on the native write path (0.4 importer) before it is called.
- 3 Dec 2026: `UserDataImporter` (0.4 import half) with tests; the gate test on a real install is still to do when a native-only build exists.
- 3 Dec 2026: `PlexAuthService` (PIN sign-in, profile switch, session, logout) and `ServerStore` Kotlin ports with 15 tests; unwired until native owns the auth writes.
- 3 Dec 2026: `PlayerMemory` (A/V choices, searches, finished marks, library tab, flags, hero config) with a 115-step replay of the real JS; fixed a flaky discovery test.
- 3 Dec 2026: Home leftovers: `PlayerGetCache` (45 s, 40 rows, copied in and out, cleared by writes naming watched / timeline / home-hero-config / servers) now sits in front of `PlexRoutes.handle` for `/home` (not `full=1`), `/home-hero`, `/libraries`, `/libraries/{id}/studios`; 5 unit tests. Decision: the persisted home / hero caches (DROP keys) stay in memory only, not carried over. Not wired to server selection changes yet (JS clears its own cache there).
- 3 Dec 2026: Phase 2: `ServerSelection` (`POST /servers`: unknown ids dropped, empty = all, primary key follows the first enabled, cache-clear hook), 3 tests, unrouted while the WebView owns the server keys. First-run setup has no logic left to port except the player-settings write (home library picks via `writePlayerSettings`, still JS); the rest of it is the screen (Phases 5–7), and the `firstRunSetupPending` flag is already in `PlayerMemory`.
- 3 Dec 2026: Phase 4: `PlayerSettingsStore` (`readPlayerSettings` / `writePlayerSettings` on the native store: normalise on write, old Continue Watching version saved back once on read, defaults on unreadable text, change hook for the settings event, `update(patch)`), 6 tests; unused while the WebView owns the settings. Normalise itself already matches the JS (30 recorded cases). `DirectSettingsStore` does the same for the direct-playback store (`plexClient.directSettings`): read = defaults overlaid with the stored object, update = overlay the body and store the whole result, no normalising (as in `plexDirect.ts`), 6 tests; unused while the WebView owns it.
- 3 Dec 2026: Phase 3: `PortalClient` (discovery proxy, trending-week, service logos) and the `discovery` route group, 6 tests; JS hook not added yet.
- 3 Dec 2026: JS hooked to the `discovery` routes; `PlexRoutes` GET cache made process-wide (it was per call, so it never hit).
- 3 Dec 2026: Phase 4: `DirectSettingsStore` (`GET`/`PUT /settings` of the direct-playback store), 6 tests, not wired.
- 3 Dec 2026: Kotlin routes default on (`smpNativeRoutes` unset = all, `off` to disable); web layer passes `webCache`, remembers item owners from Kotlin answers; identical to the JS on 9 routes on the emulator. Live on the emulator with Kotlin on (3 Dec check): `/play` (original quality, fixed session id) identical to the JS; timeline, scrobble / unscrobble and rate applied on the real server (read straight from Plex: viewCount 0→1→0, userRating null→8→null, an unwatched test item, left as found). Item reads stay cached for a while after a write in both the JS and Kotlin clients (same as before, not a regression). Not yet checked: a second server, collections / scan / refresh / progress writes, a real playback session, a physical TV.
- 3 Dec 2026: live check with Kotlin routes on: `/play` matches the JS; timeline, scrobble, unscrobble and rate work on the real server and were restored.
- 3 Dec 2026: Phase 2: person profile. `PersonProfiles` (`loadDiscoverPerson` + `loadWikipediaPerson`: Plex Discover people search, Wikidata facts, Wikipedia biography, exact-name and screen-person rules, bio trimming) behind `LibraryPages.person`, routed in group `pages` (`GET /person/{id}`). Identical to the JS on 5 recordings (Wikipedia fallback, name from Plex, obscure name, unknown id) and live on the emulator (4 people, Kotlin vs `off`: same JSON). Note: Plex Discover's people search answered 400 on every recording, so the Discover-hit path is covered by a synthetic test only.
- 3 Dec 2026: Phase 2: Live TV backdrop. `LiveBackdrop` (Plex Discover search with the account token, then the Portal's proxied search via `pickTmdbBackdrop`; found pictures kept for the process) routed in group `livetv` (`GET /livetv/backdrop`); a title neither source knows answers not-handled so the JS tries its optional TMDB key. Identical to the JS on 4 recordings (show, movie + year, first-row fallback, empty title) and on the emulator (4 titles, Kotlin vs `off`). The Portal leg is covered by a scripted test only.
- 3 Dec 2026: Phase 6: chose TV Watchlist as the first fully native screen; measured the baseline (layout numbers, title, screenshot) and wrote the five-slice design (see "First fully native TV screen"). No screen code yet.
- 3 Dec 2026: Phase 6, Watchlist slice 1: `BrowseCards` + `WatchlistScreen` + plugin `watchlistCards`; identical to the JS card payload on 44 items x 3 setups; live on the emulator.
- 3 Dec 2026: Phase 6, Watchlist slice 2: fixed layout (`BrowseLayout`), 0-pixel difference from the web-measured grid on the emulator, menu closed and open.
- 3 Dec 2026: Phase 6, Watchlist slice 3 (partial): native title (`tvTitle`, `TitleView`), within edge-level antialiasing of the web heading; empty, error and loading states still open. `ServerDiscoveryTest` failed once in a full run and passed on rerun (flaky, unrelated).
- 3 Dec 2026: Phase 6, Watchlist slice 3: native empty and error panels (`StatusView`, `tvStatus`, `failed`), within 1 px of the web panels; loading skeleton still open.
- 3 Dec 2026: Phase 6, Watchlist slice 4 (first form): `smpNativeScreens=watchlist` feeds the grid from Kotlin, 0-pixel difference, open / menu / back / hand-off checked on the emulator; about 6 s slower cold.
