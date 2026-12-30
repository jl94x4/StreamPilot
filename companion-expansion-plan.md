# Companion expansion plan (29 Dec 2026)

Builds on `companion-remote-plan.md` (phone remote, Show/Play on TV). All ten ideas signed off ("yes"), with the owner's notes below. Plex data only; nothing here tells Plex about SPTV viewing.

| # | Idea | How it works | Owner's note → decision |
|---|------|--------------|-------------------------|
| 1 | Search on the remote | A search box at the top of the remote. Results from the phone's own Plex search; each card has Send and Play. | Yes. |
| 2 | Type for the TV | The TV reports "a text box is focused" in its state. The remote then shows a slim "Type on phone" bar (never a pop-up). Tap it, type, and the TV's box fills as you type. | "Not annoying" → nothing opens by itself; the bar only appears while the TV is asking for text. |
| 3 | Trackpad / D-pad | A "Pad" button on the remote swaps the volume pad for a swipe surface (swipe = arrows, tap = OK) with Back, Home and Menu buttons. | Behind a button, as asked. |
| 4 | Move playback | "Move to phone" / "Move to TV" from the remote's now-playing strip, resuming at the same spot. | Setting in Settings > Account > Companion devices: **When I send a title** = Ask each time / Show on TV / Play on TV. Tapping a Continue Watching poster on the remote uses it. |
| 5 | Play next on TV | A small queue held on the TV; titles play in order when the current one ends. Add from the remote ("Play next"). | Yes. |
| 6 | Theme sync | Part of 7. | Yes. |
| 7 | Sync everything | One button, **Send my settings to <device>** and **Get settings from <device>**, covering look and feel (theme, accent, nav style), Home layout and player options. Never account, server, portal or pairing data. Applied only when pressed. | "A button that syncs everything, not each setting as set." |
| 8 | Sleep timer | Sleep button on the remote: 15 / 30 / 60 / end of episode, runs on the TV. | Yes. |
| 9 | Lock-screen controls | Optional (Settings, off by default): a now-playing notification on the phone with play/pause/seek back, shown while the TV is playing. | Yes. |
| 10 | Now playing on TV | No new bar. The header "TV remote" pill shows the title (small) while the TV is playing. | "Not intrusive on Home" → pill only. |

## Build order
A: 1, 3, 8, 10 · B: 4, 5 · C: 2 · D: 6/7 · E: 9.

## Built
All ten are in the code (debug build, 29 Dec 2026), uncommitted and unreleased.
- Checked on the emulators: remote search with Next / Show / Play (Show opens the title on the TV), Pad button swaps the volume pad for the trackpad with Back and Menu, Sleep picker (shows "Sleep in 15 min" on the remote), Sleep and Subtitles buttons only while something plays.
- Built but not checked by hand: type-for-TV bar, Play next queue (tap Next on a result; the TV plays the list after the current title), "When I send a title" setting, Sync settings (Send mine / Get theirs), lock-screen notification (off by default, needs the notification permission), title on the header pill.
- Settings sync copies a fixed list of look, Home and playback keys (see `CompanionSettings.kt`); account, servers, portal, pairing, screensaver and hardware options never travel.
