# SPTV: our own TV guide, built from the Plex library

Status: plan agreed, Phase 0 (spike) started 28 Dec 2026. Branch `native`. Owner decisions are in section 11 (answered).

## 1. What it is, in one paragraph

A "channel" is a saved recipe (which shows, which filters, which play order). The app turns each recipe into a **stored schedule**: a list of programmes with exact start and end times, always at least 12 hours ahead, topped up by 6 hours at a time. The schedule shows in the existing Live TV guide as one more tab. Pressing OK on a channel joins the programme that is on *now*, at the right offset, and the next programme follows by itself. It is a virtual channel: nothing is recorded, transcoded or served to other apps. Playback is the normal direct play from the user's own Plex server.

Not goals: recording broadcast TV, appearing in Plex's own Live TV, other apps seeing the channels, any non-Plex data source.

## 2. What already exists (checked in the code, 28 Dec)

| Need | Existing piece | Use |
|---|---|---|
| Guide grid, tabs, hero, hold-OK channel menu | `NativeLiveTv.kt`, `NativeLiveTvView.java`, tab ids like `freeIds`, favourite / hide / rename menu | Channels become another source tab with the same grid, rows and look |
| Guide data model | `LiveTv.mapLiveTvAiring` (airing JSON), `XmltvGuide` / `EpgEntry` | Produce airings in the same JSON, so the grid needs no new drawing code |
| Playing a library title at an offset | `PlayerLauncher.intent(... offsetMs, askResume, pickVersion)`, `directIntent` | Join a programme part-way through |
| Queue of titles and next / previous | `PlayQueue`, `PlayerLauncher.queueNeighbors` | Auto-advance to the next scheduled programme |
| Channel up / down and now / next banner | `stepChannel`, `liveNeighbours`, `liveNowNext`, `LiveBanner.java` | Reuse for channel surfing, need a channel-context variant |
| Settings and per-profile storage | `AppPrefs`, `NativeUserData`, `PlayerSettingsStore` | Store channels and cursors |
| Seeded shuffle and clocks in tests | the parity tests already inject both | Same style for the engine tests |

Not found (so new): a schedule generator, play-order cursors, a filter builder, a channel editor, and a way to play without reporting progress to Plex.

## 3. Data model

- **Channel**: `id`, `name`, `number`, `logo` (poster of its first show, or chosen), `sources[]`, `order`, `gap` (continuous or time slots, section 5), `fillers` (on by default), `seed`, `created`.
- **Source** (one per row in the editor): a show, a season, a collection, a playlist, or a saved **filter** (library, type, genre, year range, rating, content rating, studio, label, unwatched only, runtime range, added within N days). Each source has its own play order, a weight (how often it comes up), and its server id.
- **Programme**: `channelId`, `startMs`, `endMs`, `ratingKey`, `serverId`, title, show title, `SxEy`, `durationMs`.
- **Cursor** (per channel and source): the next episode position, or the remaining "bag" for no-repeat shuffle. Kept next to the schedule and advanced **when a programme is scheduled**, as if it had aired.

## 4. Play orders (per source)

1. **Sequential from a random start**: pick any episode once (seeded), then S02E03, S02E04 and so on, wrapping at the end. The cursor survives restarts, so the next time the show comes up it continues.
2. **Sequential from the start** (or from the first unwatched).
3. **Random, no repeats until everything has aired** (a persisted shuffled bag).
4. **Fully random** (repeats allowed).
5. **Newest first / oldest first** for added-date driven channels.
6. **Movies**: random or by runtime fit.

**Channel mix ("random shows, each in order"), owner's example 28 Dec:** a channel can hold any number of shows (3, 10, 30), added one by one or by a filter / collection that expands into its shows. Each show has its **own cursor**. The channel picks *which show is next* at random, then plays *that show's next episode in order*:

    12:00  Show 1  S02E03
    13:00  Show 2  S13E08
    14:00  Show 1  S02E04   (follows S02E03, whenever Show 1 comes up again)
    15:00  Show 3  S01E01
    16:00  Show 2  S13E09

Rules: (1) which show comes next is random, (2) the episode is never random: it is always the one after that show's last scheduled episode, even across days, restarts and 6-hour top-ups, (3) each show's first episode is chosen once (a random start, or from the beginning, per show), (4) the same show is not picked twice in a row unless it is the only one, (5) the show pick is a **shuffled rotation** by default (every show comes up once per round, in a new random order each round, so a 30-show channel does not leave a show out for days) with a "true random" alternative, and weights let some shows come up more often, (6) at the end of a show the cursor wraps to its first episode (or the channel can drop the show, a per-channel choice), (7) episodes the library gains later are picked up when the cursor reaches them.
A channel can also be one show, or a pool of movies, using any order above.

## 5. The schedule engine

A pure Kotlin object with no Android types, so it can be unit-tested with a fake clock and seed:

`extend(channel, state, nowMs, library) -> new programmes + new state`

- **Horizon rule**: on app start and every time Live TV opens, ensure the schedule runs at least 12 hours past now; when it gets within 12 hours of the end, add 6 hours. Programmes older than 6 hours are dropped (the guide scrolls back a little).
- **Deterministic**: the same channel, seed, cursor and library gives the same extension, so a crash halfway never produces a different guide.
- **Stable**: a programme already in the guide never changes. If its file has since vanished, playback skips to the next one (section 7).
- **Fillers**: between programmes the schedule can add a short break of trailers and extras from the owner's own library (Plex data only), so a channel feels like TV. A break is a real entry in the guide (so the guide stays exact), is sized to the gap (continuous mode: a short fixed break, e.g. 2 to 5 minutes; time-slot mode: whatever fills the gap to the next :00 / :30), and never repeats the same filler back to back. Per-channel switch: fillers on (default) or off.
- **Gap policy**: *continuous*: each programme starts when the last (plus its break) ends. *Time slots* (later phase): round starts to :00 / :30 and let the break fill the gap.
- **Always current**: once a schedule is set the guide must never be stale or empty. It is topped up when the app starts, when Live TV opens, and while a channel is playing (a timer a few minutes before the end of the horizon); a failed top-up keeps the guide that exists and retries.
- **Library lists** per source (episode keys, durations, ordinal numbers) are fetched once with a small number of filtered queries and cached on disk, refreshed when extending and at most once a day. Never one request per programme.
- Runs on a background thread and, on the TV, only when the main thread is idle (TV performance rule).

## 6. Filters

Use Plex's own query filters on `/library/sections/<id>/all` (genre, year, rating, contentRating, studio, label, unwatched, duration, addedAt) and `/library/collections/<id>/children`. The editor shows a live count and "about N hours of content" so an empty or tiny channel is obvious before saving. No outside data.

## 7. Playing a channel

1. OK on a channel: find the programme where `start <= now < end`, play it at `offset = now - start` (clamped; if less than ~60 s remain, start the next one).
2. The player gets the next few scheduled programmes as its queue, so the end of one rolls into the next. If the schedule has run out or a file is gone, rebuild from the guide and continue.
3. Channel up / down in the player jumps to the neighbouring channel's current programme (same shape as the Live TV step, new channel-context variant).
4. **Plex is never told**: channel sessions never post timeline updates and never mark anything watched, so SPTV does not touch Continue Watching, On Deck or watched ticks. There is no switch for this (owner decision, 28 Dec).
5. The player's in-menu "now / next" uses the schedule instead of a Live TV tune.

## 8. Screens and the easy way in

- **Live TV tab "SPTV"**: the existing guide grid, one row per channel, now / next, the hero shows the programme. Hold OK on a channel: Edit, Rename, Move, Delete, Reset where I am (clears cursors), Rebuild guide.
- **Create channel**, four short steps, each skippable:
  1. **Start from**: one-tap templates (a show marathon, "Sitcoms", "Movie night", "Kids", "Recently added", "Unwatched TV", "Blank").
  2. **Content**: add sources; pick a show, collection or a filter. Preview count shown.
  3. **Order**: a plain-language choice (Continue in order from anywhere / Random without repeats / True random / Newest first).
  4. **Review**: name, number, logo, report-progress switch, estimated hours. Save.
- **Advanced** (inside Edit): weights, gap policy, time slots, per-source order, seed re-roll.
- Wording and layout follow the current Live TV and Settings look, no new visual language.

## 9. Storage and sync

- Channels, schedules and cursors live in the active **profile's** prefs/files (decision 11.2), written atomically, schema-versioned.
- Each device keeps its own schedule. Two TVs on the same profile show different guides unless later given a shared seed. Not in v1.
- Nothing is written to the Plex server.

## 10. Phases and "done" tests

**Phase 0, spike (small, no UI).** Prove, with a throwaway entry point: (a) a library title plays at an offset through the existing player and rolls into a queued next title; (b) a session can be marked "do not report progress"; (c) the Live TV screen accepts a new source tab; (d) the filter queries return what the editor needs on the real server. *Done when* all four are answered in this file. If (a) or (b) is blocked, the plan changes here before any UI is built.

**Phase 1, engine.** Data model, play orders, horizon rule, cursor persistence. *Done when* unit tests cover every order, the 12 h / +6 h rule, restart determinism, wrap-around and a missing episode, all with a fake clock and seed.

**Phase 2, guide + playback.** The Channels tab, join-in-progress, auto-advance, channel up / down, now / next, progress reporting off. Fixed channels created from a debug list. *Done when* seen on the emulator (no server writes), including a restart mid-programme.

**Phase 3, editor.** Templates, source picker, filter builder, preview count, order choice, review, edit, delete, reset pointers. *Done when* a channel can be created and changed with the remote only.

**Phase 4, polish.** Time slots with Next-up filler, logos, empty / failed panels, What's New notes, optional shared seed across devices.

## 11. Decisions for the owner

Answered 28 Dec:
1. Name: **SPTV**.
2. Storage: **per profile**.
3. Report progress to Plex: **never**.
4. Gaps: **trailers / filler content** between programmes (section 5).
5. A channel may mix titles from **more than one server**: yes.
Owner notes: the guide must always be up to date once a schedule is set; the order options (continue in order from anywhere, random, and so on) and the always-populated guide are a selling point for StreamPilot.

## 12. Risks and rules

- Server load: few filtered queries, cached lists, no timeline posts for channels (the server is fragile).
- Fire TV memory and decoding: only one player at a time, schedule held as small rows, not artwork.
- File differs from Plex's duration: the programme ends when the file ends and the next one starts (continuous mode), so the guide may drift slightly; rebuild from "now" on open.
- Clock or timezone change: schedules use epoch milliseconds, display uses the existing local time formatting.
- Library edits (title deleted or replaced): skip on 404, re-sync lists on the next extension.
- Release rules: a What's New note for every shipped version, a bullet in `native-everything-plan.md` in the same commit, no IPTV wording in notes, new options default to off or unchanged, nothing committed or pushed without a yes.

## 13. Phase 0 findings (28 Dec 2026, code reading only, nothing run, no server touched)

**(a) Offset play and auto-advance: possible, one gap.**
- `PlayerLauncher.intent(..., offsetMs, askResume = false, queue = [...])` already starts a library title at an offset and puts the neighbours of a key list in front of the player. Version, audio and subtitle choices are remembered per show as today.
- The advance at the end goes through `PlayerLauncher.chain(context, nextKey, queueJson)`, which **launches a fresh player** for the next key and passes **no server id**. So SPTV needs its own small variant that carries the server id (programmes can be on different servers) and the SPTV flag, and tunes the next programme from the stored schedule rather than from a Plex neighbour lookup. The player restarts between programmes, so filler breaks also hide that short gap.

**(b) Never telling Plex: possible, needs one flag, about six guard points.**
- `directIntent` (used for outside streams) sets `timeline = null`, but for a Plex URL the player still takes the token from the URL (`absorbTimelineFromUrl`) and pings the server. So `timeline = null` alone is **not** enough.
- Add an intent extra, `EXTRA_NO_REPORT`, set for every SPTV session, and check it at: `pingPlexTimeline` (all states, including "stopped"), `scrobbleWatched` / `serverMarkedWatched` (the watched mark at close), `NativeBoot.playbackStopped` (the app's own Continue Watching refresh after playback), `emitProgress("stopped")`, and the auto-advance (`PlayerLauncher.chain`). Local per-show memory of audio / subtitle / version picks is harmless and stays.
- Without timeline pings Plex never learns a position or a finish, so Continue Watching, On Deck and watched ticks are untouched. Plex may still list the stream under "now playing" on the server dashboard while it plays; that is the server's view of any stream and cannot be avoided without a different playback path.
- Verification for Phase 2: play a channel on the emulator, then confirm on the server (read only) that no view count or offset changed.

**(c) A new guide tab: possible.** `NativeLiveTv.kt` builds its tabs from sources (`freeIds`, the `tabs` array, and `visible` rows per tab), and `NativeLiveTvView.java` draws rows from airing JSON (`liveChannelId`, source id). SPTV is a new source id with its own rows and a handler beside the existing `src == ...SOURCE_ID` branches for OK and hold-OK. The View itself needs no new drawing code.

**(d) Filters and fillers: Plex-only, expected to work, to be proven in Phase 1 with read requests.**
- Library queries with filters (genre, year, rating, content rating, studio, label, unwatched, duration, added) are the same kind the app already makes for genre rails and facet lookups.
- Fillers use the library's own trailers and extras (`/library/metadata/<key>/extras`, the same data the Trailers row and title pages show). Not yet verified against the real server: how many extras it actually has, and their lengths.

**Decision for Phase 2 that Phase 0 raised:** because each programme can be on a different server and the player restarts between them, SPTV, not Plex's queue, decides what plays next. The player is only told "play this key at this offset" and "when it ends, ask SPTV".

## 14. Phase 1 status (28 Dec 2026): engine done, 28 tests pass, not committed

New code in `plex-client/android/app/src/main/java/com/servermanagerportal/mediaplayer/sptv/`:
- `SptvModel.kt`: orders, pick modes, channel, track, programme, cursor, saved state, and the `SptvLibrary` interface the engine reads titles and fillers through.
- `SptvEngine.kt`: `extend` (12 h horizon, +6 h chunks, past entries dropped after 6 h, a stale guide restarts at the current half hour with every show's place kept), `needsExtension`, `onNow` (entry plus offset), `upNext`; shuffled rotation or weighted random between shows, never the same show twice in a row when there are others; every order in section 4; wrap or drop at the end of a show; breaks of trailers / extras after each programme with no back-to-back repeat; a one-Long random generator (SplitMix64) so the guide is reproducible and resumable.
- `SptvStore.kt`: JSON for channels and guides, one entry per profile, reset and delete.
- Tests: `.../test/.../sptv/SptvEngineTest.kt`, covering your example (interleaved shows, each in its own order), the horizon rule, an unbroken timeline, determinism and save / reload mid-way, a vanished or newly added episode, wrap and drop, stale guides, pruning, fillers, and the store.

Engine bug found and fixed by the tests: when a show's last-scheduled episode vanished from the library, the engine skipped the episode that took its place.

Still open for Phase 1: the real `SptvLibrary` (reads shows, seasons, collections and filters from Plex, and trailers / extras for breaks, with a disk cache), and expanding a collection or filter into per-show tracks. These need the server, so they come next and are checked with read requests only.

## 15. Library reader status (28 Dec 2026): done, 41 SPTV tests pass, not committed

New in `.../mediaplayer/sptv/`: `SptvReader.kt` (parsing plus the requests), `SptvLibrary.kt` (`PlexSptvLibrary`: saved lists on disk, refresh, filler pool), `SourceRef` / `SourceKind` on every track (`SptvModel.kt`), and item / source JSON in `SptvStore.kt`.

- **Show episodes**: `/library/metadata/<show>/allLeaves` in pages of 500 (the metadata path; section-wide episode lists stay blocked by the server-protection rule), season order, specials left out, watched flag and added date kept.
- **Film pools**: a library section with the owner's Plex filters (`type=1&...`), a collection's children, or a playlist's items, pages of 80, a ceiling of 800 titles.
- **Expanding a collection or filtered show section** into one source per show (`showsIn`), which the editor turns into tracks.
- **Saved on the device**: each list in its own file (not in preferences), with its time. The engine reads the saved list, however old, and only asks the server when there is none. `refresh(channel)` renews lists older than a day one at a time, and a failed refresh keeps the old list so the guide never empties because the server blinked.
- **Fillers**: a pool of trailers and extras (15 s to 10 min), topped up by asking a few random films for their extras, kept, deduplicated and capped at 150; a fresh, well-filled pool is not asked for again.
- **Requests are polite**: a 150 ms pause between requests, a part-failed read returns nothing instead of half a list, and the real client's request guard is used.

Checked read-only on the emulator's real server (temporary hook, since removed):
- Episodes of a show come back in 12 to 26 ms; a 10-page film pool of 800 in about 2.3 s.
- Trailers exist: of 6 random films, 3 to 5 had extras (32 extras from 5 films in one run), each 85 to 151 seconds, a good break length. So fillers work from the owner's own library with no outside source.
- The server has more than 800 shows and more than 800 unwatched films: a pool over the ceiling only covers its first 800 (alphabetical). Filters (genre, year, collection, label) keep a channel under that. Open question for Phase 3: when a filter matches more than 800, sample at random across pages instead.

Next (Phase 2): the guide tab, join in progress, auto-advance, the "never tell Plex" flag, channel up / down.

## 16. Phase 2 status (28 Dec 2026): guide tab, playing, channel up / down built; not committed

What exists now (TV only; the phone's Live TV is untouched):
- **SPTV tab** in the Live TV screen (`NativeLiveTv.kt`, one more source beside Plex / Pluto / Samsung). Saved channels show at once; the top-up (reading lists, trailers, extending the guide) runs after and redraws. Hero with poster and background, the time grid, the "now" line, and gaps where the trailer breaks sit.
- **Playing**: OK on a channel plays what is on air there from where it is (`SptvController.playChannel`, `PlayerLauncher.sptvIntent`): no resume or version question, direct play from the owner's server.
- **Never tells Plex**: `EXTRA_SPTV_CHANNEL` makes `PlayerActivity` skip the timeline ping (all states, including stopped), the watched mark, the scrobble, `NativeBoot.playbackStopped` and the progress event. Plex's own "next episode" is switched off for these sessions.
- **Auto-advance**: when a programme ends, the player closes into the channel's next entry (`SptvEngine.nextAfter`: from its start when on time or up to 5 minutes late, where it is on air after a longer pause, passing entries already over). The sleep-at-end-of-episode timer still stops it. Back leaves to the guide.
- **Channel up / down**: CH+ / CH- and next / previous (and Up / Down with the controls hidden) move to the next channel by number, wrapping; the channel name and episode show as a toast.
- **Top-up**: when the guide opens and whenever a channel starts or advances, so a guide being watched keeps its 12 hours.
- **Dev seed**: removed in Phase 3 (the editor replaced it).

Checked on the emulator against the real server (read only): the tab and grid draw with poster, background, hero and breaks; a channel starts mid-programme; CH+ re-tunes; Back returns to the guide. 811 unit tests pass (SPTV: 32 engine + 13 reader, including the new next-entry rule).

Not seen yet: a programme running out by itself into the next one (the rule is unit-tested, the launch path is the same one CH+ used; a real run takes a whole episode), a filler playing as a break, a guide with several channels, the top-up while a channel plays for hours, and nothing was checked on a Fire TV. "Never tells Plex" is by reading the code (every report path goes through the guarded methods), not by watching the server; do that check once on a spare title before release.

Open for Phase 3 and later: an editor (the only way to make a channel today is the dev seed), hold-OK menu on a channel, a "now / next" strip inside the player, time slots, phone, What's New notes and a version bump when it ships.

## 17. Phase 3 status (28 Dec 2026): the editor, built; not committed

Remote-only, all in the app's own list dialogs (the IPTV menu look), so nothing new to learn.
- **Make a channel**: the last row of the SPTV tab ("+ New channel", always there, so an empty SPTV tab has a way in). OK opens: One show on repeat / Several shows I pick / Random shows from a genre / Shows from a collection / Movie night / Recently added shows. Shows are found by typing a name (Plex's own search on every server, so one channel can hold shows from more than one server); genres, collections and libraries are read from the server. A genre or collection becomes up to 30 shows, picked at random, one track each, so the "random shows, each in order" rule applies.
- **Movie night**: any film, unwatched films, added in the last 30 days, a genre, or a collection, as one pool.
- **Order**: plain-language choices (in order from a random episode / from the first / from the first unwatched / random without repeats / true random; films: random without repeats / true random / newest / oldest).
- **Review**: Create, Name, Number (a number already in use is refused), Plays, Trailers on / off, Shows in this channel (add, take out). Same screen for editing.
- **Hold OK on a channel**: Edit, Reset where I am (a new random start and show order), Delete. Taking a show out or changing the order starts the guide again; renaming, renumbering and adding shows do not.
- Seen on the emulator against the real server (reads only): created a 30-show genre channel (12 shows interleaved in the first hours, different each time), the hold-OK menu, the delete, and the edit and show list.
- Pure parts tested (`SptvEditorTest`, 9): library, genre, collection and search parsing, filters, naming, numbering, edit keeps tracks, when a rebuild is needed.

Not done: a count of the titles before saving (the review shows the number of shows only), time slots, sample across pages when a film filter matches over 800 (still the first 800), the "Make a channel" cell still carries Live-TV styling (a LIVE badge) in the hero. Nothing was checked on a Fire TV. Typing a name uses the system text box, as the IPTV rename does.

## 18. Phase 4 status (28 Dec 2026): first part built; not committed

Done:
- **Time slots** (per channel, review screen: "Programmes start: On the half hour / Straight after each other"; needs trailers on). Each programme starts on :00 or :30; the gap before it is filled with trailers that fit, never spilling past the next start (what is left is under the shortest trailer). With no trailers in the pool the channel runs back to back instead, so there is never a long empty hole. Changing it starts the guide again. 4 engine tests + 1 editor test.
- **"Guide not ready" row**: a channel whose guide could not be made (server unreachable) shows a cell that says so; OK tries again, instead of the channel vanishing.
- **"Make a channel" cell** no longer shows a LIVE badge or a time in the hero.

Still open: a "next up" cell in the guide for the trailer gap (the gap is an empty stretch for now), logos, a count of hours before saving, sampling across pages for filters over 800, optional shared seed across devices, the phone, What's New notes and a version bump when SPTV ships (never mention IPTV there), and a real Fire TV pass.

Added after the first part: a **"Next: <title>" cell** fills the trailer gap before a programme on a half-hour channel (OK on it plays the trailers), so the guide has no hole; and a **film count** ("about N films") in the review of a movie pool, with "No films match that" when it is empty. Seen on the emulator: channel 5 set to the half hour, its programmes at 13:30, 14:30, 15:30 and 16:00 with Next cells between.

Also: **big filters are sampled**. A film or show filter that matches more than 800 titles no longer takes the first 800 (the start of the alphabet): it reads 10 pages of 80 from random places across the whole list, so a different spread each time the list is refreshed (daily). A pool of 800 or fewer is read as before, without a repeated first request. Unit-tested with a 5000-title fake (reaches beyond the first 800, no duplicates). Not run against the real server yet.

Emulator check, auto-advance (28 Dec): a programme seeked to its last minute closed the player and the channel moved on to a trailer by itself, with no crash. A trailer that played ahead of its clock slot used to repeat (the engine could not find it among entries already started); `nextAfter` now takes the nearest upcoming entry with that key, with a test.

Look pass (28 Dec): the channel maker no longer uses the small list boxes. `NativeSptvUi` draws full screens like the rest of the app: a gold label, a big title and a quieter line on the left, cards on the right (bold title, dim description, value on the right, white when focused, gold for the main action), a matching working screen and text-entry screen. The order question is gone from the making flow (the usual order is picked and can be changed on the review screen). Live TV's loading skeleton now has a hero card, a ruler and varied programme blocks, and the "make a channel" card no longer shows an empty poster box.

More filters and the Up Next fix (28 Dec): the film list now offers Any, Unwatched, Added in 30 days, Top rated (audience rating 7.5+), Recent releases (last two years), Short films (under 90 min), 4K, a genre, a decade and a collection. "A mix of shows" offers Not finished, Top rated (8+), Added in 30 days, Recently added, a genre and a decade (replaces the separate genre and recently-added entries). All are Plex filters. Top rated checked on the real server (about 840 of 8989 films). The player no longer reads the show's "next episode" on an SPTV channel, so no Up Next box and no autoplay or gapless hop to the show's next episode: the guide decides.

Back to back, own random starts, posters (29 Dec): SPTV no longer makes trailer breaks or half-hour slots (channels made earlier are migrated: guide rebuilt without them, new seed). Each show's random start now comes from the channel seed and the show's own id, and any rebuild takes a new seed. The maker shows show posters in the pickers and a poster fan on the review and "so far" screens (SourceRef carries the poster path). Home billboard: when the copy is taller than its box (last cast line cut off), the studio/network mark shrinks first (down to 18 px) before anything is dropped.

Live TV load time (29 Dec): the page waited for every guide source in turn and for "On now" (guide 15 s + On now 24 s on the emulator before anything showed). It now paints from the first source to answer (about 4 s), the rest join at the final push, and "On now" is only fetched when the guide has no rows.

SPTV box details (29 Dec): programmes now carry synopsis, age rating, genres and cast like the other Live TV tabs. SptvDetails reads them from the owner's Plex (an episode borrows its show's genres, cast and, if empty, synopsis), saves each answer, and looks up what is on and the next few per channel after the guide's first paint. Live TV hero: when the copy is taller than its card the gaps tighten first, then the cast line drops, so the channel label is never cut off above the card.

- **29 Dec, options round 1 (signed off in sptv-options-plan.md):** channels gain "Which show is next" (take turns or any show), "How often each show plays" (normal / more often / a lot more), "Skip what I have watched" (read-only, off by default), a Plex playlist as a source (played in its own order, films and episodes), and a studio / network filter for films and shows (type part of the name). Changing any of these rebuilds the guide. Unit tests cover the engine, editor and playlist reader. Not yet built: block size (A3), more film filters (B5), mix films into a show channel (B3), auto channels (B1), and the rest of the sign-off list.

- **29 Dec, options round 2:** "How long on each show" (episodes or about N minutes in a row; an episode is never cut short; read from the end of the guide so it survives restarts), more film filters (1080p, long films, classics, critics' favourites, an age rating for films and shows), "Add films" inside a show channel (shuffled in between the shows), and "Make channels for me" (one channel per genre, up to 12 familiar ones, or per decade, with the list shown first; empty ones skipped). Auto channels by network left out: a library has thousands of studios and no counts.

- **29 Dec, options round 3 (all signed off):** release/A-Z/rating/length film orders; Shuffle again, move up/down, star, hide (brought back from Make a channel), make a copy; "What would play" preview; repeat the same day; time-of-day blocks and themed nights (between blocks only shows that belong to no block play); shows pinned to a time (start at the next programme change after it); in the player: channel banner on start, now/next strip on the INFO key, number keys to type a channel, last-channel key; SPTV tab and maker on the phone (long-press a programme for the channel menu). Left: D2 season order (owner unsure), A5 episode length limits (unanswered), E3 logo (declined).
