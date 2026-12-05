# Kotlin-owned page model (design, 5 Dec 2026)

Status: **design only, nothing built.** This is gap A2 in `native-everything-plan.md`: who owns the state behind a screen. Written from the code as it is today (`MediaPlayerDetails.tsx` 5.8k lines, `ItemPage.kt`, `PlexWrites.kt`, `PlexRoutes.kt`, `PlayerGetCache.kt`), not from a prototype. Nothing here changes behaviour until a stage below is built and checked on the emulator.

## 1. The problem in one paragraph

A native screen today is a *picture* of a web page. The web page stays mounted (hidden with `visibility: hidden`), fetches the item, holds the state, measures its own DOM, and sends Kotlin the content plus the measured geometry; Kotlin lays it out (`ItemPage.page`). When the user presses a button on the native page, the native view sends an event (`railOpen`, key `act~<id>`) and the web page clicks its own hidden button. The handler then changes the web state (`setItem({...item, watched: next})`), calls a write (`setMediaPlayerWatched`, which is already Kotlin through `PlexRoutes`) and rolls back on failure. So **reads and writes are Kotlin, but state, derivation of what to show, handlers, navigation and optimistic updates are JS.** Removing the WebView means all of that moves.

## 2. What the web page owns today (title page, from the code)

| Kind | Examples (all in `MediaPlayerDetails.tsx`) |
|---|---|
| Fetched data | item (`fetchMediaPlayerItem`), children / season episodes, related hubs, extras, cast, neighbours, watchlist state, playlists list, artist facts |
| User state, optimistic | `watched`, `viewOffsetMs`, `viewedLeafCount` (`paintWatched`, `onWatchedPress`), `watchlisted` (`onWatchlistPress`), `userRating` (rating popup), remembered progress (`applyRememberedProgress`, `PlayerMemory`) |
| Derived "what to show" | which action buttons exist and in what order, their labels / icons / accent (`canPlay`, `resumeFraction`, `showStartFromBeginning`, `watchedTarget`, `trailer`, `settings.showPlaylists`, `canShuffle`, `playbackActive`, watchlist state), chips, rating pills, tech pills |
| Handlers | `onPlayPress` (version picker, resume question, show / season target), `onStartFromBeginning`, `onShufflePress`, `onWatchedPress` (episode vs season vs item rules, season confirm dialog), `onWatchlistPress`, rate, add to playlist, Watch Together |
| Navigation | open another item / person / library, Back, remembered focus |
| Cross-screen effects | the optimistic change must also reach Home rows, Watchlist, Library grids (today by cache clear plus each page re-fetching on mount) |

Other screens are smaller versions of the same thing: Collection / Playlist / Hub toggle watched on a list item; Person has the bio expand state; Insights has detail sheets.

## 3. Target shape

One small Kotlin layer per screen kind, built from three parts, none of which knows about views:

```
            +-------------------+
 events --> |  reducer          | --> new State
 (press,    |  (pure function)  | --> list of Effects
  load,     +-------------------+
  result)           |
                    v
            +-------------------+       +-----------------------+
            |  effect runner    | ----> | PlexWrites, ItemService,|
            |  (one coroutine   |       | PlayerLauncher,         |
            |   scope / screen) | <---- | Navigator, Toast        |
            +-------------------+ results as events
                    |
                    v
            view spec = derive(State)  --> NativePageView (existing JSON spec)
```

- **State** is a plain immutable data class per screen (`ItemPageState`): the item and its children as the mapper already returns them (JSON for now, typed later), the user state, the loading / error status, which sheet or dialog is open, and a per-key "pending write" record for rollback.
- **Events** are what can happen: `Loaded(item, children, related…)`, `ActionPressed(id)`, `WriteSucceeded(op)`, `WriteFailed(op, error)`, `ProgressChanged(key, offset)` (from the player), `ItemChangedElsewhere(key, patch)` (from the shared store, section 5), `DialogAnswered(id, choice)`.
- **Effects** are descriptions, not actions: `Write(WatchedOp)`, `Fetch(itemKey)`, `StartPlayback(target, options)`, `OpenItem(key)`, `ShowToast(text)`, `ShowDialog(kind)`. The runner executes them and turns the outcome back into events. That keeps the reducer testable on the JVM with no Android and no network (the same way `PlexParityTest` and the unit tests work today).
- **derive(State)** is the function that today lives partly in JS (which buttons, labels, pills) and partly in `ItemPage.kt` (layout). It returns the *same JSON spec* `NativePageView` already draws. The view does not change.

Rules:
1. The reducer never does I/O and never reads the clock or settings directly (they arrive in State or in the event), so replaying a recorded event list reproduces the screen.
2. The optimistic change is part of the reducer: `ActionPressed(watched)` returns State with `watched = true` and `pending = [WatchedOp]` plus effect `Write(WatchedOp)`. `WriteFailed` reverts using the op's recorded previous value and emits `ShowToast`. This is exactly what `onWatchedPress` does today, written once.
3. One screen kind = one reducer. The season / show / episode / movie differences (the long `watchedTarget` logic) are branches inside it, covered by tests that come straight from the JS cases.

## 4. The action row first (it is the smallest real piece)

Gap B's "Title page handlers" is the largest TV item, and the action row is where it starts. Stage the row as data before touching behaviour:

```
data class ActionSpec(
  val id: String,            // "play", "start-over", "trailer", "watched", "watchlist", "playlist", "shuffle", "info", "wt"…
  val kind: Kind,            // PRIMARY_PILL | GLASS_ICON | GLASS_PILL
  val icon: String,          // a NativeActionIcons name, or "ring" with fraction
  val label: String?,        // resolved string (from the native string source)
  val enabled: Boolean, val state: ActionState?  // watched on/off, watchlisted on/off, resume fraction
)
fun actionsFor(state: ItemPageState, settings: PlayerSettings, playback: PlaybackState): List<ActionSpec>
```

`ItemPage.kt` already draws these from the measured copy (`actions`: key, primary, w/h, icon, label). `actionsFor` replaces the measurement: it must produce the same list, in the same order, with the same labels and icons, for the same items. That is checkable now: log the web's measured list and Kotlin's `actionsFor` for a set of recorded items (movie, show, season, episode, resumed, watched, trailer, playlist-less, music) and diff them. Only when they are equal is the measured copy dropped.

## 5. Cross-screen consistency: one shared item store

The web today relies on cache clearing plus each page refetching on mount. Native screens drawn from Kotlin need the same property without a page remounting. Add a process-wide `ItemStore` (Kotlin, in `data/`):

- Holds the latest known user state per item key and server (`watched`, `viewOffsetMs`, `viewedLeafCount`, `watchlisted`, `userRating`), seeded by every mapper result and updated by every write.
- `PlexWrites` publishes a `UserStateChanged(key, patch)` after a successful write (and the reducer publishes the optimistic patch immediately, with a revert on failure).
- Every screen model subscribes: Title page, Home rows, Watchlist, Library grid, Collection, Playlist, Hub, Person's "on this server" rail. A grid card re-renders its tick and progress bar from the store instead of from its own copy.
- `PlayerGetCache` stays as the network cache; the store is the in-memory user state on top of it. A write clears the cache as it does now and updates the store.
- Playback feeds it too: the native player's progress reports (`PlexTimelineReporter`) publish `viewOffsetMs`, so Back from the player shows the new resume bar with no refetch.

This is also the answer to "Back from a title shows stale ticks", which today is solved screen by screen.

## 6. Navigation and playback boundaries

Introduce two small interfaces so the model never imports views or the web router:

- `Navigator`: `openItem(key)`, `openPerson(id)`, `openLibrary(…)`, `back()`. Today implemented by "tell the web router" (a bridge event; the web page still routes), later by a native back stack. The reducer only emits `OpenItem`.
- `PlaybackPort`: `start(target, options)`, `state` (is something playing, which key). Implemented today by `PlayerLauncher` (native play entry, exists; flag `smpNativeLaunch`).

That makes the order of work independent of the router rewrite: the page model can be Kotlin-owned while the web router still exists, and the router can be replaced later without touching the models.

## 7. Staging (each stage ships behind a flag, web path stays until the last)

| Stage | What | Check | Size |
|---|---|---|---|
| 0 | `ItemStore` + `UserStateChanged` published by `PlexWrites` and the player reports; nothing reads it yet | JVM tests; log the stream next to the web's `smp-playback-progress` | S-M |
| 1 | `actionsFor` (pure) + tests from recorded items; *shadow mode*: the web page still draws, Kotlin computes the list and logs differences (like Home shadow mode, 3 Dec) | Zero diffs on the recorded set and on the emulator for 5+ real titles | M |
| 2 | `ItemPageState` + reducer for **writes only** (watched, watchlist, rating) behind `smpNativePageWrites`: the native page handles its own `act~watched` / `act~watchlist`; the web page is told to refresh (`smp-item-changed`) so the hidden copy stays right | Press on the emulator (needs an OK per write test; use a throwaway title) and unit tests for revert | M |
| 3 | Play / Start over / Trailer / Shuffle through `PlaybackPort`; version picker and resume question as Kotlin dialogs (the dialogs exist natively) | Walk Play on a throwaway title (Shrek, key 680860, once) | M |
| 4 | Load: Kotlin fetches the item (`ItemService`, exists) and holds children, related, extras; the web page no longer fetches for items | Compare page content with web for the recorded set | L |
| 5 | Open item / person / library through `Navigator` natively; remembered focus moves to Kotlin | Back / forward walk on both emulators | M |
| 6 | Drop the hidden web page for items; `ItemStore` subscribers for grids | A3 (own loading / empty / failed) must be done | M |
| 7 | Repeat the pattern for season / episode (the `watchedTarget` rules), then Person, Playlist / Collection toggles, Insights sheets | per screen | L total |

Stages 0-2 fit before any router work and remove the largest part of the gap; 3-5 are the title page and playback; 6-7 are the clean-up.

## 8. Testing strategy

- **Reducer tests on the JVM**, one file per screen kind, built from the cases already in the JS (movie / show / season / episode, resume, season confirm, write failure revert). The existing `PlayerMemory` replay (115 steps of the real JS) is the template: record the JS handler's behaviour for a list of events, replay in Kotlin, compare the resulting item JSON.
- **Shadow mode** for derived output (`actionsFor`, chips, pills): web draws, Kotlin computes, a debug log prints any difference. Same approach as Home (3 Dec).
- **Emulator walks** with the standing rules: no writes to the user's server without an OK (use a named throwaway title), screenshot between D-pad presses on TV, never print the Plex token.
- **Determinism**: effects take their clock, random and settings from an injected `Env`, so replays are stable.

## 9. Risks and open questions

- **Behavioural drift while two owners exist (stages 2-5).** Mitigation: the hidden web page is told about every native-handled write (`smp-item-changed`) and refreshes; each stage is a flag, default off.
- **Season / show watched rules** are the trickiest (season confirm, `viewedLeafCount` maths, "mark only the episode you are on" on TV). They need the JS cases transcribed first; do not rewrite them from memory.
- **Typed state vs JSON.** The mapper returns `JSONObject`. Keep JSON in State for stages 0-5 (cheap, identical to the web), introduce data classes only where a reducer needs invariants. Do not start with a big typed model.
- **Memory / process death.** State is rebuilt from `ItemStore` plus a refetch; nothing is persisted except what is already persisted (settings, memory). Open question: persist the store across launches? Probably no (the web did not).
- **Back stack.** The web router owns it until stage 5; an open question is whether to keep the URL scheme (`/media-player/item/<key>`) as the native route key. Recommendation: yes, it keeps deep links and the remembered-focus keys working.
- **Strings.** `actionsFor` needs resolved labels; it should take them from the native string source (gap E), not from the web page. Until that exists, pass them in like the Insights `strings` argument.
- **Who owns the toast / dialog host.** Reducer effects `ShowToast` / `ShowDialog` need one native host; the phone has one, TV has `useNativeDialog`. Decide before stage 3.

## 10. Recommendation

Start with stage 0 and stage 1 together: the `ItemStore` is small, safe and useful on its own (fresher ticks everywhere), and `actionsFor` in shadow mode proves the derivation with zero user-visible change. Do not start the reducer (stage 2) until `actionsFor` matches on the recorded set. Do not touch the router until stage 5.
