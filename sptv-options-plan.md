# SPTV options plan (for sign-off)

Status: draft written 29 Dec 2026. Nothing here is built. Tick one box per item: **Yes**, **No** or **Later**. Branch `native`.
Rules that hold for every item: Plex data only (no TMDB or other sources), SPTV never tells Plex anything, per-profile storage, programmes play back to back (no trailers or filler), the maker follows the app's look, and every shipped version gets What's New notes (no IPTV wording).

## 1. What Tunarr and QuasiTV offer (research, 29 Dec)

**Tunarr** (server app that makes channels from Plex/Jellyfin/Emby): Time Slots (a show at a fixed clock time, optionally per weekday), Random Slots (each show gets a share of the time and a block length), Slot Editor (blocks by length, not clock), Block Shuffle (N episodes of one show, then the next show), Cyclic Shuffle (rotate shows but keep each show's episode order), Random Shuffle, tools to sort the lineup (by release date, alphabetical, movies to the bottom), Flex time (gaps) and Filler lists (commercials, bumpers), mid-roll breaks inside long programmes, per-channel logo and number, duplicate a channel.

**QuasiTV** (Android TV app): channels made for you from your library (by network or studio, and by movie genre), your own channels from shows, collections and playlists (10 free, unlimited paid), a TV-style guide, profiles (paid), channel up and down. Users ask for more shuffle choices than it has, and for channel ordering in the guide.

## 2. What SPTV already has (checked in the code)

Per-profile channels. Sources: one show, several shows, a library filter (genre, decade, rating, recent, short films, 4K, unwatched, collection). Orders: in order from a random start, from the start, from the first unwatched, shuffle with no repeats, fully random, newest first, oldest first. Each show keeps its own episode order. Channel name and number, delete, reset where I am, edit. Join in progress, auto-advance by the guide, channel up and down, the guide tab with full details, posters in the maker. The engine already supports show **weights** and a **random vs rotation** show pick, but the maker does not show them.

Not doing (you removed or decided against): trailers and filler between programmes, half-hour slots that need filler, mid-roll breaks, flex time, "consolidate" tools.

## 3. Proposed options

Each item says what you would see, how it works and the cost. Effort: S = under a day, M = a day or two, L = several days.

### A. Quick wins from what the engine already does

**A1. How often each show plays (weights).** Review screen row "Show mix": Even, or per show "More often / Normal / Less often". Uses the existing weights. Effort S. [ ] Yes [ ] No [ ] Later

**A2. Show order: rotate or random.** Row "Which show is next": "Take turns" (default) or "Any show, any time". Uses the existing pick mode. Effort S. [ ] Yes [ ] No [ ] Later

**A3. Block size (Tunarr "Block Shuffle").** Row "Episodes in a row": 1 (default), 2, 3, 4, 6. Plays that many episodes of one show before moving to the next. Each show still keeps its order. Effort M (engine change plus tests). [ ] Yes [ ] No [ ] Later

**A4. Hide watched.** Toggle "Skip what I have watched" for any channel (uses Plex's watched flag, only read). Effort S. [ ] Yes [ ] No [ ] Later

**A5. Skip specials and very short or very long episodes.** Toggle "Ignore specials" (already ignored) plus "Only episodes between X and Y minutes". Effort S. [ ] Yes [ ] No [ ] Later

### B. More ways to build a channel (QuasiTV-style)

**B1. Auto channels.** Maker option "Make channels for me": pick a library, then tick from a list (each network or studio with at least N shows, each genre, each decade). It creates all ticked channels in one go with numbers filled in. Uses the studio and genre tags Plex already holds. Effort M. [ ] Yes [ ] No [ ] Later

**B2. Plex playlists as a source.** "A playlist" next to "A collection". The engine already reads playlists; only the picker is missing. Effort S. [ ] Yes [ ] No [ ] Later

**B3. Mix shows and films in one channel.** "Add films" on a channel of shows (a film every N programmes, or by weight). Effort M. [ ] Yes [ ] No [ ] Later

**B4. Network or studio as a filter** for shows and films ("everything from HBO"), beside genre and decade. Effort S. [ ] Yes [ ] No [ ] Later

**B5. More film filters:** by actor, director, content rating (PG, 15), and "added by label". Effort S each. [ ] Yes [ ] No [ ] Later

### C. Scheduling like real TV (Tunarr Time Slots and Random Slots)

**C1. Dayparts.** Split the day into blocks (for example 06:00 to 12:00 Cartoons, 12:00 to 18:00 Comedy, 18:00 to 24:00 Drama). Each block uses its own set of shows and order, and programmes still run back to back inside a block. A block can be set for weekdays or weekends. Effort L. [ ] Yes [ ] No [ ] Later

**C2. A show at a set time.** "The News at 18:00 every day": one show pinned to a clock time, filling around it. Because we do not use filler, the programme before it is chosen to fit, or the pinned show starts at the next programme change after that time. You pick which in settings. Effort L. [ ] Yes [ ] No [ ] Later

**C3. Same schedule every day (rerun the day).** Toggle "Repeat today's lineup tomorrow". Same programmes at the same times each day, like a real channel. Effort M. [ ] Yes [ ] No [ ] Later

**C4. Themed nights.** One weekday with a different source ("Friday is Movie Night"). A light version of C1. Effort M. [ ] Yes [ ] No [ ] Later

### D. Order and sorting (Tunarr sort tools)

**D1. More orders:** by release or air date, by alphabetical title, by rating (best first), by duration (short first). Effort S. [ ] Yes [ ] No [ ] Later

**D2. Season order options:** play seasons in a random order but episodes in order inside each season, or "latest season first". Effort M. [ ] Yes [ ] No [ ] Later

**D3. Seed control.** "Shuffle again" in the hold-OK menu (new random start and order without deleting the channel). Reset already does this and also resets where I am. Effort S. [ ] Yes [ ] No [ ] Later

### E. Managing channels

**E1. Reorder and renumber** channels (move up or down, swap numbers). Effort S. [ ] Yes [ ] No [ ] Later

**E2. Duplicate a channel** (copy, then change it). Effort S. [ ] Yes [ ] No [ ] Later

**E3. Channel logo.** Pick one of the channel's show posters, or "none" (today it uses the first show's poster). No outside images. Effort S. [ ] Yes [ ] No [ ] Later

**E4. Favourites and hide.** Star a channel to pin it first; hide one without deleting it. Effort S. [ ] Yes [ ] No [ ] Later

**E5. Preview before saving.** On the review screen, "What would play": the next 8 programmes this channel would make. Effort M. [ ] Yes [ ] No [ ] Later

### F. Watching

**F1. Channel banner on change.** When you press channel up or down, a short banner shows number, name, now and next, like TV. Effort M. [ ] Yes [ ] No [ ] Later

**F2. Type a channel number** (press 5, wait, it tunes channel 5) in the player. Effort S. [ ] Yes [ ] No [ ] Later

**F3. Last channel.** One key jumps back to the previous channel. Effort S. [ ] Yes [ ] No [ ] Later

**F4. Now and next strip in the player** while a channel plays, hidden after a few seconds. Effort M. [ ] Yes [ ] No [ ] Later

### G. Phone

**G1. SPTV on the phone app:** the same tab and maker on phone layouts. Effort L. [ ] Yes [ ] No [ ] Later

## 4. Suggested order (if you say yes to everything)

1. **Round 1, small and safe:** A1, A2, A4, B2, E1, E2, E3, D3.
2. **Round 2, more ways to fill a channel:** A3, A5, B1, B3, B4, D1, E5.
3. **Round 3, watching:** F1, F2, F3, F4, E4.
4. **Round 4, scheduling:** C3, C4, then C1 and C2, which change the engine most.
5. **Round 5:** B5, D2, G1.

Each round ends with a debug APK for you to try, unit tests for the engine changes, a check on the emulator, and plan and What's New notes. Nothing is committed or pushed until you say so.

## 5. Answers (29 Dec)

1. C2: yes, a pinned show starts at the next programme change after its time.
2. B1: confirm when more than 10 channels would be made.
3. F1 to F4: SPTV only to start (recommended). The Plex and free channels use a different player path and are not part of this plan. They can be added later if wanted.
4. A3: block size is offered both ways, as an either/or: "Episodes in a row" or "Minutes in a row" (about that long of one show, then the next show; an episode is never cut short).

Item sign-off (29 Dec): **Yes:** A1, A2, A3 (block size both ways, episodes or minutes), A4 (optional toggle, off by default), B1 (an option, never automatic), B2, B3, B4, B5. **Not answered, treated as Later:** A5, C1 to C4, D1 to D3, E1 to E5, F1 to F4, G1.

Build order for the approved items: (1) A1, A2, A4, B2, B4; (2) A3, B5; (3) B3, B1.

Built 29 Dec: A1, A2, A4, B2, B4 (round 1) and A3, B1 (genre and decade only, not network), B3, B5 (round 2).

Sign-off, second batch (29 Dec): **Yes:** C1, C2, C3, C4, D1, D3, E1, E2, E4, E5, F1, F2, F3, F4, G1 (phone, to be built last). **No:** E3. **Not sure what it means:** D2 (explained in chat, stays Later until the owner decides). A5 was never answered (Later).

Built 29 Dec (round 3): C1, C2, C3, C4, D1, D3, E1, E2, E4, E5, F1, F2, F3, F4, G1. Open: D2, A5.
D2: yes (built 29 Dec: "Latest season first" and "Seasons in a random order" among the show orders). A5: no.
