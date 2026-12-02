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
| 0.1 | Full audit of every reachable screen and dialog, phone and TV (what is web, what is native, what depends on web data). Put the result in the screen inventory below | ☐ |
| 0.2 | Add Kotlin to the Android module; unit-test setup for the data layer (JVM tests, no emulator needed) | ☐ |
| 0.3 | Decide how native reads today's JS-held state during the transition (plugin bridge) and how it is retired | ☐ |
| 0.4 | Migration plan for existing user data (localStorage settings / memory / auth) into native storage; test with a real upgraded install before any WebView removal | ☐ |

### Phase 1 — Auth, session, config
Plex sign-in (PIN), Plex Home profile switch, server list and connection choice (LAN / relay / plex.direct), Portal URL, first-run setup, boot flow. `NativeAuthView` and the boot splash already exist; the logic behind them is still web. State: ◐

### Phase 2 — Plex client in Kotlin (replaces `plexDirect.ts`)
Port by endpoint family, each with recorded-response parity checks against the JS client: libraries and sections, hubs and home rows, metadata and children, search, images, watchlist, ratings, collections, playlists, mark watched / unwatched, timeline, play queue. State: ☐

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

## Screen inventory (fill in during Phase 0.1)

One row per screen and dialog: phone state, TV state, data source (web / native), owner file. Start from the table in Phase 5 and add every TV screen and every dialog found.

## Risks

- **Size**: this is a rewrite of the app's logic (tens of thousands of lines); expect many stages and releases. Order by user impact and by what unblocks removal.
- **Fidelity drift**: web and native versions must stay identical until the web path is deleted; keep the recorded-parity checks.
- **User data loss on upgrade**: sign-in, settings, memory live in WebView storage today. Migration (0.4) is a hard gate.
- **Portal dependency**: some features need the Portal server; the native Portal client must handle offline / unreachable the way the web does.
- **TV performance and focus**: native TV views must keep D-pad latency low; test on emulator, then spot-check the stick before releasing.
- **Emulator-only testing**: sign-in and Plex Home flows need a real account on the emulator; do not clear app data casually (it signs the test device out).

## How we keep this current

- After every stage: set its State, add one line to the Progress log (what changed, commit), and note anything newly discovered (new screens, new dependencies).
- Detailed per-screen history stays in `native-phone-plan.md` (phone) and new `native-tv-plan.md` when TV work starts.
- Release steps (version bump, ApkWhatsNew note) are logged here when a native milestone ships.

## Progress log

- 2 Dec 2026: plan created. Starting point recorded above. Phone Title page: built from item data, web page inert, default on (`7e78d2e5`, `253a1d52`).

## Next three steps (proposed)

1. Phase 0.1 audit: walk every screen and dialog, phone and TV, fill the inventory.
2. Phase 0.4: write the user-data migration design (what is stored where today) before any logic moves.
3. Start Phase 2 with the Plex client for the endpoints the Title page and Home need most, with parity checks.
