# Features for later

Ideas that are decided but not built. Each one says what it is, the settings, how it would be built, and what to ask first. Move an item to a plan file when work starts.

---

## 1. Trailers row (phone AND TV)

A Home row of "what is out or coming" trailers, like the TMDB site's **Trending** and **Latest Trailers** strips. Off by default and fully customisable.

**Applies to both:** phone (native Home, `NativePhoneHome*`) and TV (native TV rows). One setting, one data feed, drawn by each platform's own row code. Do not build it only in the web layer: the phone app is moving to native views so the WebView code can be removed.

### Settings (Settings → Home)
| Setting | Options | Default |
|---|---|---|
| Trailers row | Off / TV trailers / Movie trailers / TV and movie trailers | Off |
| Hide movies already in my library | yes / no | no |
| Only show titles that release after today | yes / no | no |
| Screensaver: show art from this row | yes / no | no |

"Off" turns the whole feature off: nothing is fetched and nothing is drawn.

### What the row shows
- **Position: directly below Continue Watching** on Home, on phone and TV. It does not move with the row-order setting unless the user reorders it; if Continue Watching is hidden or empty, it takes the top spot.
- A rail of **16:9** trailer cards (landscape still filling the tile, play icon, title, one-line tagline under it), sized like the other landscape rails on Home. Same on phone and TV.
- Optional tab pills over the rail like the site (Popular / Streaming / On TV / For Rent / In Theatres). First version: no tabs, one list. Tabs later.
- A second row "Trending" (Today / This Week) with posters is a possible follow-up; not part of v1.

### Data (spike done: Plex's own Discover feed, no TMDB, no portal, no YouTube)
Checked on the emulator account (2026-12-02). Plex Discover (`discover.provider.plex.tv`, the same service the Home hero's "Most Watchlisted" already uses with the signed-in Plex token) has trailer hubs:
- `/hubs/sections/home/trending-trailers` ("Trending Trailers", ~58 clips)
- `/hubs/sections/home/recently-released-trailers` ("New Trailers", ~115)
- `/hubs/sections/home/blockbuster-trailers` ("Upcoming Blockbusters", ~24)
- `/hubs/sections/home/new-trailers` ("New Trailers from Your Watchlist"), `/hubs/sections/home/coming-soon`

Each item is a `clip` with the film or show it belongs to (`title`, `year`, `tagline`, `originallyAvailableAt`, `primaryGuid` like `plex://movie/<id>`, 16:9 `art` / `Image` type `background`, `parentTitle` / `parentType` for shows) and a playable **HLS stream hosted by Plex** (`Media[0].Part[0].key` = `/library/metadata/<id>/extras/<id>/parts/hls.m3u8`, h264/aac, up to 1080p). Fetching `https://discover.provider.plex.tv<key>?X-Plex-Token=...` returns an HLS master playlist (variants at `vod-content.plexvideos.com`). So trailers play in the native player with no YouTube.

Settings map to hubs: TV trailers = items whose film/show type is show; Movie trailers = type movie; both = all. Source for v1 is "Trending Trailers" first, then "New Trailers" to fill, de-duplicated by `primaryGuid`.
- **Hide movies already in my library:** one `/library/all?guid=<primaryGuid>` call per card on each enabled server (the app already does this in `matchLibraryByGuids`), lazily for the first ~24 cards, cached per session. Never run when the setting is off.
- **Only titles releasing after today:** compare `originallyAvailableAt` to the device date.
- Fetch only when the row is on and Home is shown, cache a few hours, never during startup (server is fragile; Discover is Plex's cloud, not the user's PMS).
- If Discover returns nothing or errors, the row is hidden, never broken.

### Playing a trailer (decided: in the app, not YouTube)
- Plays in the native player, full screen, with the usual controls; Back leaves. HLS is supported by the app's player (media3 HLS).
- The stream URL is resolved when the card is opened (token appended), not for the whole row.

### Screensaver
- New screensaver option: use the row's trailer art (backdrops) as slides.
- Pressing Down on the screensaver opens that title's trailer directly in the in-app player.
- Follows the existing screensaver style and delay settings.

### Build order
1. Settings keys in `playerSettings.ts` + the four controls on the Home tab (phone native Settings and TV Settings both read the same keys).
2. Data hook with cache, the "not in library" and "after today" filters, and a single error path (row hidden on failure, never a broken row).
3. TV row (placed under Continue Watching).
4. Phone native row (placed under Continue Watching).
5. In-app playback of the HLS trailer in the native player (spike done, see Data).
6. Screensaver art + Down-to-open.
7. What's New notes, and a Settings parity check against the audit in `native-phone-plan.md`.

### Check first
- No Plex account token (e.g. local-only login): the setting is shown but the row stays hidden, with a one-line hint.
- Whether the native player (phone and TV) can open an HLS master playlist with only a token query parameter; if it needs headers, add them in the native launch call.

---

## Why this is parked behind native phone

The owner's priority is to finish the native phone app so the WebView code can be removed: the WebView is causing a lot of problems on some phone setups and reports from many people would look bad. See `native-phone-plan.md` (stages S5 Settings, S6 tab bar, S7 player, S8 remove old phone web code). Build this feature on the native side from the start.
