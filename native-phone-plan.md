# Native phone app — plan and progress

Goal: the **phone** app runs natively (Java views), screen by screen, with the **exact look and features** of the web UI. The web phone UI stays as the fallback behind the off-by-default setting **"Native phone screens (beta)"** until each native screen is proven. Only then is the old web phone code stripped.

Rules we work by
- One stage = one commit. The phone keeps working after every stage.
- The web page stays the **data and logic layer**. Native views draw; taps go back to the page, which runs the existing web logic (play, resume dialogs, pickers, rating). Features stay identical because nothing is rewritten.
- Test on the emulator (emulator-5554 / 5556, debug APK), not the Fire TV stick. No `npm test`; type-check, build, commit.
- No Claude co-author trailers on commits or PRs in this repo.
- Add an ApkWhatsNew note for every shipped version.
- Never fake image fill (no blur/stretch). Phone native views are touch-only (the TV native views are D-pad specific).

Technique notes
- Native views sit **above the WebView** (parent is a CoordinatorLayout: use `ViewGroup.MarginLayoutParams`). Plugins are registered in `MainActivity`.
- Never return a Capacitor plugin proxy from an async function (wrap it in `{ plugin }`).
- Images: `NativeHomeImages.load(url, view, w, h, missing)`; a failed load clears the tag so the next bind retries.
- Exact look: measure the live web page over CDP (adb forward `webview_devtools_remote_<pid>`, script `scratchpad/cdp/ev.cjs`), copy sizes / colours / fonts. 1 dp = 1 CSS px on the emulator (density 3, 448 css px wide).
- For the title page: **scrape the rendered DOM** (text, computed colours, icons rasterised to PNG) and send it to native, so content and icons match the web exactly.

---

## Done

| Stage | What | Commit |
|---|---|---|
| 0 | Baseline + off-by-default "Native phone screens (beta)" setting | `61a527d4` |
| 1 | Native phone **Home** poster rows | `4e59cb05` |
| 2 | Native **Library Browse** grid (touch scroll, A–Z strip kept live, header slides away, paging) | `c32243ec`, fixes `7c4bfe87` (stale posters, header remnants, paging jump) |
| 3 | Native **Search** results: poster rows with title + year, round cast photos | `7e1e2733` |

## In progress — Title page (movies + TV, exact look and features)

Approach: one native scrolling page (`NativePhoneDetailsPlugin`, `DetailsView`); page scraped from the web DOM; actions sent back as `action` events and turned into clicks on the web buttons (`[data-tv-play]`, `[data-tv-key="watchlist:…"]` etc.). Native hides while any web dialog / menu is open so it shows on top.

Measured web layout (css px, Otto, 448 wide): hero 323 high; logo y233 (171×76); tagline y317 (15.2px italic, 85% white); date line (15.2px semibold); meta y375 (14px) with boxed rating / resolution; rating pills y406 h26; Watch y446 h44 (white, radius full); round action chips y508 (50.4 circle, 83 wide cells, 12px labels); summary y599 (15px, 3 lines); Directed by y667 (13px, 60% white); Did-you-know y699 h84; Media info y800. Page colour = tinted artwork surface (`--tv-details-surface`).

| Stage | Scope | State |
|---|---|---|
| T1 | Movie: hero backdrop + scrim, back button + solid bar with title on scroll, logo / title, tagline, date, meta chips, rating pills, Watch, action chips, summary, Directed by | ✔ built and checked on emulator: matches the web page; Rate / More sheets open from the web on top of the native page (native steps aside). Still to check: Watch → resume dialog, Watchlist / Mark watched refresh, back, `phoneOverviewPoster` mode |
| T2 | Did you know?, Media info table, Cast & Crew (round), More Like This, Extras | ✔ built, checked on emulator (movies): all sections render and items tap through to the web page. Still to tune: Media info label caps/weight, poster/extra radius from settings |
| T3 | Show page: hero, Resume + start-over, seasons rail, cast, related | done (season/episode pages = T4) |
| T4 | Season + episode pages: episode list rows, tappable season/episode picker | done |
| T5 | Polish (see list below) | in progress |


### T5 polish — what is left
- Swipe between episodes: done and verified on the emulator (left swipe S9E3 to S9E4; rails excluded)
- Done: Media Info no longer clips rows when the web heading is hidden; back and Mark watched checked
- Checked, nothing to build: version / audio / subtitle choices (web version dialog shows over the native page; Audio and Subtitles rows are plain text on the web too), theme tunes (web audio keeps playing), Watch → resume dialog, Watchlist toggle refresh
- To decide: trailer preview (web video plays under the native hero, so it is not seen); the phoneOverviewPoster mode, Media Info label caps/weight, pixel comparison
- To check: Watch → resume dialog, Watchlist refresh, `phoneOverviewPoster` mode, Media Info label caps/weight, pixel comparison against the web page
- Not native yet: Live TV, Settings screens

### Stages still to do after the title pages
| Stage | Scope | State |
|---|---|---|
| S5 | Native **Settings** screens: header, 8 tabs, section headings, switches, option rows (open the web sheet), buttons, floating Save / Discard. Text boxes and reorder lists are drawn natively too; a tab with a row the scan cannot draw falls back to the web page. | All 8 tabs viewed on the emulator and draw; Home, Menu (reorder), Account (server toggles, typed Portal URL reaches the page and marks it unsaved) checked. Logs tab reports unsupported rows, so it shows the web page. Save persistence not tested (would change the account), keyboard resize not checked |
| S6 | Native bottom **tab bar** replacing the web side menu on phone | not started, not decided |
| S7 | Player touch-controls check (player is already native) | not started |
| S8 | Remove each screen's old phone web code once its native version is proven | not started; nothing removed yet |
## Title pages with no web page at all (not started)

Today the Title page is **drawn** natively but still **fed** by the web page: the web title page loads invisibly, native scrapes its DOM, and taps are sent back as clicks on web buttons. That hidden web page is why the first show waits for the page to settle. To remove it entirely, native needs its own data and actions.

Stages (each one commit, phone keeps working after every stage):
1. ✔ Instant first paint from the item the user tapped: native starts while the web page is still loading (`1d211625`, release 1.0.882).
2. **Native actions first** (was stage 3). Progress: ✔ taps for play / start over / watchlist / watched / rate / trailer call the page's handlers directly (`716d3651`); ✔ Rate sheet drawn natively (`NativePhoneSheet.java`, `59ecf61b`); ✔ resume card ("Resume playback?") drawn natively as a centred card with art, progress and one button row (the web card stays as the fallback and carries no dialog attributes while native owns it). ✔ version picker ("Select version") drawn natively as the same card with one row per file (shared hook `usePhoneNativeSheet`; the Title page now uses `PlayerVersionDialog` on phones; checked with a sample sheet, not yet with a real multi-version title). ✔ More sheet on the phone Title page drawn natively: a native list mirrors the rows the (hidden) web menu renders (`phoneMenuScrape.ts`, icons as PNGs, star row, chevrons, hairlines); a tap clicks the same web row, so every action keeps its web logic; rows that open a sub-view (Add to playlist, Manage, file info, audio / subtitle pickers, More details) hand over to the web sheet. Checked: open, hand-over to Add to playlist, rating 4 stars and clearing from the native list. ✔ season-watch confirm ("Mark season as watched?") drawn natively as a small centred card (`kind: confirm`; Cancel and Mark watched checked with a sample card). Still web: those sub-views and long-press menus on native Home / Browse / Search (the native sheet needs the native Title page under it for now). Known: the Rate chip star icon is not drawn filled after rating (the icon scrape ignores the CSS fill). Original scope: play/resume (with its dialogs), watched, rate, watchlist, version / audio / subtitle pickers, More sheet, trailer, open person / item. Reason found while sizing the old stage 2: every tap today is a click on a real web button, and the dialogs (resume, rate, More, versions) are web sheets. The web page cannot stop mounting until native owns these, so removing the DOM first would break the page.
3. Native data (in progress; scoped 2 Dec). Findings: the payload is ~30 top-level fields plus `dyk`, `kv`, `eps` and `rail` blocks, and most of it is CSS-derived (font sizes, colours, radii) and web layout (`top`/`h`/`w`/`fx`); the Java side places blocks from those web tops (`directedBottom`, `Placed(top, h, ...)`). So the work is: (a) item-derived data for every field, (b) constants for the look values (captured from a real scrape), (c) native spacing instead of web tops, (d) only then stop rendering the web page. Slice 3a ✔ (`nativeTitleData.ts`): title, tagline, release date line, meta line, summary, Directed by and play label are built from the same variables the markup uses, and every scrape compares them (`window.__nativeDataDiff`, console warning). Checked on a movie, two episodes, a season and a show: no differences (the season check caught the missing meta/date on phone seasons). Slice 3b ✔: rating pills (`ratingPillTexts` in `MediaRatingPills.tsx`), action chips (keys + labels) and the Media info rows are in the same check; no differences on a movie, episode, season and show. Slice 3c ✔: rails (seasons, guest stars, cast, extras, related hubs: header, aside, card text lines) are in the check; no differences on a movie, episode, season and show. Slice 3d ✔: the episode list (heading, badge, title, date, summary, watched tick, progress, spoiler) is in the check. It found that the scrape never read the episode-row progress bar (`.phone-episode-row-progress`), so native episode rows had no progress bar; fixed. Slice 3e ✔: Did-you-know: the widget reports the fact it shows (`discovery/nativeFact.ts`); the check compares that the card exists and its label (the fact text itself rotates and native keeps the first). Clean on a movie, episode, season and show. Slice 3f ✔: rail card state (has artwork, watched tick, progress) is in the check, clean on a movie, episode, season and show. Cut-over breakdown (3g, analysed 2 Dec from four captured payloads: movie, episode, season, show): most look values (font sizes, weights, colours, radii, badge/tick sizes, DYK / kv / episode-row styles) are the same on every page, so they become constants in a `buildNativePayload()`. What is not constant and needs its own source: (1) `surface`, set by artwork sampling in `MediaPlayerDetails` (report it like the fact store); (2) every icon (`svgToPng` needs an SVG element: build it from the lucide icon data instead of the DOM); (3) backdrop / logo / card image URLs (resolved by the web `FadeImg` / lan rewrite; use the plain Plex path made absolute like the TV rails); (4) geometry: `top` / `h` of each block and row heights, which depend on viewport width and text wrapping (summary, DYK, episode summaries, card captions). The Java side uses these as absolute offsets (`addBlocks`, `epsView`, `railView`), so either JS computes them (canvas text measuring) or the Java blocks are changed to WRAP_CONTENT with fixed gaps. 3g ✔ (first part): `nativePayload.ts` builds the text / flag / look-value part of the payload (title, tagline, date + colour, meta chips with styles, rating pills with brand colours, play, start over, picker, chips, summary, directed) from item data + constants, and every scrape diffs it field by field (it found that the episode page draws no Start over button). Clean on movie, episode, season and show. 3g part 2 ✔: the blocks (Did-you-know, Media info, episode heading + rows, every rail: header, aside, card lines with per-kind fonts and colours, ticks, progress, round avatars) are built the same way and diffed (geometry, icons and images ignored); clean on movie, episode, season and show. 3h ✔: icons (back, Watch triangle and progress ring, start over, picker chevron, the five chips, Did-you-know bulb, episode and card ticks) are made from the lucide icon data (`nativeIcons.ts`, `react-dom/server` markup through the same SVG -> canvas -> PNG pipeline) and match the scrape byte for byte; the artwork surface colour is reported by the page code (`setNativeSurface`) and matches. 3i ✔ (flow layout, behind the `smpNativeFlow` localStorage flag for now): `nativeFlow.ts` rewrites a payload so blocks sit at fixed gaps (constants from the captured web layouts) and size to their content (height 0 = wrap on the Java side; episode rows wrap; the Did-you-know card keeps a minimum height; rails keep the caption room the web rail had). Checked by scrolling the same movie page in both modes on the emulator: block positions agree within about 2 css px (cast, extras, related and genre rails, Did-you-know, Media info); a season page with episode rows looks right. 3j part 1 ✔ (data mode, behind the `smpNativeData` flag): `nativeBuild.ts` builds the whole payload from item data with no DOM read: text and look constants (3g), icons (3h), image URLs (the same plain Plex paths the TV rails use, made absolute / LAN-aware), the Rotten Tomatoes pill icons (not checked: no test title had them), cast / extras placeholders, flow layout (3i), and a geometry profile (card sizes per rail kind, episode row layout, tick positions, logo size; stored per screen width / text size, captured from the first scrape that shows each kind; until a kind is in the profile the scrape stays the source, so nothing is drawn with guessed sizes). Checked on the emulator: movie page in data mode matches scrape mode (rail positions equal; the Did-you-know fact differs because it rotates), show page (seasons rail, Did-you-know) matches. Still open: related-rail placeholders (no poster), phone poster mode (falls back to scrape), header service marks, then stop rendering the web page (it still renders, invisible, and still feeds the Did-you-know widget, the handlers and the profile). Not yet built: rating-pill brand icons (Rotten Tomatoes), header service marks, images, geometry. Order: 3g constants + builder behind a flag, diffed against the scrape field by field; 3h icons and surface; 3i geometry (Java wraps content); 3j switch the source and stop rendering the web page. Remaining: (image URLs themselves: the scrape reads the browser's resolved URL, native will use the plain Plex path made absolute like the TV rails do; so not compared, only checked on screen at cut-over) (images and watched / progress state for rail cards, then (cast, extras, related, seasons, episodes), then constants + native spacing, then render nothing for the web page. Original text: Build the page payload from Plex data (item, ratings, cast, extras, related, media info, "Did you know?") instead of scraping the DOM. The scrape currently gets dozens of conditionals right for free (play label, resume %, tech pills, trailer chip, premiere / future-release date, Directed by, rating sources). These must be re-implemented one by one with the same output, movies first. Only after this and stage 2 can the web page stop mounting for movies.
4. Shows, seasons, episodes (picker, episode list, spoiler hiding, swipe between episodes).
5. Delete the Title scrape (`useNativePhoneDetails.ts`) and the web phone Title layout once every type is proven.

## Settings parity (high priority — every native screen must honour the user's settings)

Problem found: native screens ignored settings that the web UI honours (e.g. "pages match the colour of the backdrop" is on but native pages stay one fixed dark colour). Rule from now on: **a native screen is not done until the relevant settings work in it.**

Mechanism: every `show` call also sends a **theme** block read from the live page (computed CSS vars + settings), so native follows the web exactly: accent colour, page surface / artwork tint, poster corner radius, text size scale, font, watched-tick position, night mode, reduce motion, rating style.

Audit (settings in `playerSettings.ts` that touch Home / Browse / Search / Title pages on phone). State: ☐ todo, ◐ partly, ✔ done.

| Setting | Effect on web | Native state |
|---|---|---|
| `detailsArtworkTint` ("pages match the backdrop colour") | Title page surface = backdrop's bottom-edge colour | ✔ Title (native samples the drawn picture's bottom edge; longer eased fade); ☐ Home / Browse / Search backgrounds |
| `accentColor` | Highlight colour (ticks, markers, labels; progress bars stay gold by design) | ✔ Home / Grid / Search / Title |
| `posterCorners` | Poster corner radius (phone 0 / 5 / 12 px) | ✔ Home / Grid / Search / Title rails (Title follows the page's computed radius) |
| `textSize` | App text scale | ✔ Home / Grid / Search captions + Title (hard-coded sizes scaled, scraped ones follow the page) |
| `appFont` | Typeface | ✔ all native phone text via NativeFonts (page reload on change rebuilds) |
| `watchedTickPosition` | Where watched ticks sit | ✔ Home rows, Grid, Search (native tick view); Title rails (scraped) |
| `rowMarker` | Shape before row titles | ✔ Home / Search rows (native shapes) and Title rails |
| `viewMoreStyle` | "View more" end card | ◐ Home |
| `ratingSources`, `flatRatings` | Which rating pills, boxed or flat | ✔ Title (scraped from page); ☐ check flat style |
| `phoneOverviewPoster` | Poster on the still instead of clear logo | ✔ Title |
| `showServiceBrandLogos`, `serviceLogoPlates` | Studio / network marks on title | ☐ |
| `spoilerShows` / spoiler hiding | Blurred stills, hidden summaries | ✔ Title season list (blurred stills, no summaries) and episode page ("Summary hidden to avoid spoilers", show backdrop hero) verified on emulator; ☐ Search episode stills |
| `showNewSeasonBadge` | "New Season" ribbon on posters | ✔ Home rows and Library grid (accent premiere line under the caption; verified on Home with a forced line); ☐ Search rows |
| `continueWatchingLayout`, `continueWatchingTapResumes`, `continueWatchingSort` | Continue Watching cards / tap behaviour | ✔ Home (tap-resume on: tapping a native Continue Watching card starts playback from where it stopped; off: opens the title) |
| `hideWatchedFromRecents`, `recentlyAddedSeasonPoster` | Recently Added rows | ✔ data comes from page; ☐ verify |
| `showContinueWatching`, `showWatchlist`, `showBecauseYouWatched`, `homeRowOrder`, `homeLibraries`, `hiddenNavItems` | Which Home rows / order | ✔ rows come from the page |
| `searchExcludedLibraries` | Libraries left out of search | ✔ data comes from page |
| `libraryStartTab`, `libraryDefaultSort` | Library opens on tab / sort | ✔ page decides |
| `nightMode`, `reduceMotion` | Dimming, fewer animations | ☐ |
| `trailerPreview`, `playThemeTunes` | Trailer plays behind art, theme tune | ☐ Title (T5) |
| `skipSingleSeason`, `showEpisodeFilePills` | Show / season pages | ☐ (T3) |
| `allowMenuDelete`, long-press menus | Item menus on posters | ✔ Home rows and search rows (long press opens the web item menu over the native rows, which step aside while it or any dialog is open; trailer cards get Watch Trailer + Add to Watchlist). ✔ Library grid long press too |

Mechanism built: `NativePhoneTheme` (statics + change listeners) fed by `nativeHomeSetLook` (now carries accent + tick position); Title page also re-scrapes when root style / data-accent / data-app-font change. Verified on emulator by changing settings live (square corners, blue accent, large text, diamond marker).

Also done: spoiler blur on native episode stills (Home / Search / Title rails), `phoneOverviewPoster` (rounded poster in the logo slot, checked on emulator).

Not applicable to native phone screens (checked in the web code): night mode (audio only), reduce motion and flat ratings (TV only), service / network logos (Overview screen, not the phone details page), backdrop tint (Home / Browse / Search have no tinted background on the web phone). Premiere dates (`showNewSeasonBadge`) come from the page's own caption text, so Browse / Collections already follow it.

Each stage commit lists which of these it fixed.

## Later

- Native **Collections** and **Studios** tabs (still web inside Library).
- Native **Settings**.
- Native **Watchlist**, **Downloads**, **Live TV**, **Insights**, **Music**.
- Strip the old web phone UI code once every screen is native and proven.
- ApkWhatsNew line per shipped version.

## Known gaps / notes

- Android Back from Search leaves Search for Home (existing app behaviour, not changed).
- `npx tsc --noEmit` runs out of memory here; verify with `npm run build:plex-client` instead.
- `npx cap sync` rewrites `capacitor.build.gradle` and `capacitor.settings.gradle`: do not commit those.
- Live TV plan lives in `plan.md` (separate, untouched).

### Stage 3j part 2 — web page inert (done, behind `smpNativeData`)
With data mode on and a stored geometry profile for this screen, the hidden web Title page starts "webless": `nativeWebless.ts` flag primed on first render, read through `WeblessContext` by FadeImg, CastAvatar, PlayerPosterCard, backdrop, logo, poster. Result on the emulator (movie): 0 `img[src]` in the web page, native page identical, Rate sheet and More menu still work. The flag clears on overlays, fallback (`buildNativePayload()` null), unsupported item types and unmount; geometry is only captured from a page that has its images. Still open: related-rail placeholders, phone poster mode, header service marks, season/episode/RT-icon checks in data mode, then make data mode the default (stage 4/5).

### Data mode is now the default
`smpNativeData` and `smpNativeFlow` are on unless set to `0` in localStorage (opt-out back to the scrape). A device with no stored geometry profile for its screen/text size/build still shows the first Title page from the scrape, which captures the profile; later pages are built from data. Not yet checked in data mode: related-rail placeholders for posterless items, phone poster mode (falls back to the scrape), RT pill icons.
