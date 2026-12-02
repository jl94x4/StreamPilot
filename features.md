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

### Data
- Source: the portal's discovery proxy that the web Discover pages already use (`/api/discovery/proxy/discover/trending`, `.../movies/upcoming`, availability flags in `discoverAvailability.ts`). This is an **outside source** (TMDB behind the portal). It is the owner's decision for this feature, an exception to the usual "Plex data only" rule.
- "Hide movies in my library" uses the availability state already attached to each item (`isMediaAvailableInLibrary`, `shouldHideAvailableItem`), so no second lookup.
- "Only release after today" compares the release date to the device date.
- The feed is fetched only when the row is on, only when Home is shown, cached for a few hours, and never fetched during startup (the server is fragile: no floods).

### Playing a trailer (decided: in the app, not YouTube)
- The trailer plays inside the app in the native player (same player as normal playback: full screen, remote / touch controls, Back to leave). No YouTube embed, no hand-off to another app.
- That needs a direct video stream, so the open job is **where the stream comes from**. YouTube links cannot be used. Spike this first, before any row work:
  1. Plex's own online catalogue (the Discover / metadata provider the Plex apps use) carries Extras with trailers hosted by Plex. If it exposes a playable URL for titles not in the library, this is the best source: it is Plex data, and it plays like any other stream.
  2. The portal fetches and serves the stream itself (a server-side extraction proxied to the app). Works for any title but depends on a third party and may break or break terms: only if option 1 fails, and the owner decides.
  3. Titles that are in the library already have a local trailer extra (used today by the Trailer preview setting): play that one directly.
- If no stream is found for a title, its card is simply left out of the row (never a dead card).
- Fetch the stream link only when a card is opened, not for the whole row.

### Screensaver
- New screensaver option: use the row's trailer art (backdrops) as slides.
- Pressing Down on the screensaver opens that title's trailer directly in the in-app player.
- Follows the existing screensaver style and delay settings.

### Build order
1. Settings keys in `playerSettings.ts` + the four controls on the Home tab (phone native Settings and TV Settings both read the same keys).
2. Data hook with cache, the "not in library" and "after today" filters, and a single error path (row hidden on failure, never a broken row).
3. TV row (placed under Continue Watching).
4. Phone native row (placed under Continue Watching).
5. Trailer stream spike (do this first, before steps 3-4), then in-app playback in the native player.
6. Screensaver art + Down-to-open.
7. What's New notes, and a Settings parity check against the audit in `native-phone-plan.md`.

### Check first
- Which Discover endpoint gives trailer links (the detail call carries related videos) and what it costs per title: one call per card would be too many, so fetch the link only when a card is opened.
- Whether users without the portal's discovery service get a clean "not available" instead of a dead setting (hide the setting when the service is not reachable).

---

## Why this is parked behind native phone

The owner's priority is to finish the native phone app so the WebView code can be removed: the WebView is causing a lot of problems on some phone setups and reports from many people would look bad. See `native-phone-plan.md` (stages S5 Settings, S6 tab bar, S7 player, S8 remove old phone web code). Build this feature on the native side from the start.
