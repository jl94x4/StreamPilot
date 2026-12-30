# Phone as remote

Builds on the paired phone and TV from the sync work (same pairing, same signed messages, same Wi-Fi). The phone controls what the TV is playing and picks what it plays.

## What it does

1. **Now playing strip (phone).** While the TV plays something, the phone shows a card: title, episode, poster, a progress bar, and buttons for play/pause, back 10 s, forward 30 s, next and stop. The progress bar can be dragged to seek.
2. **Volume and tracks.** Volume up/down, plus audio and subtitle pickers that list what the file has.
3. **SPTV channels.** A channel list on the phone with what is on now. Tap one and the TV tunes to it. Channel up/down buttons for flicking through.
4. **Show on TV and Play on TV, from the phone.** Any title the phone shows (search, Home, a title page) gets two buttons. **Show on TV** opens that title's page on the TV, the same page you would reach by pressing OK on it there: poster, details, episodes, the TV's own Play button. **Play on TV** starts it straight away. This is the "search for something to watch" part: you browse with the phone's keyboard and the TV follows.
5. **Wake the screen.** If the TV app is open but idle on a screensaver, a command wakes it.

## Rules

- **Only paired phones can control the TV.** Every command is signed with the pairing secret and carries a timestamp, the same as sync. An unpaired device, or an old recording of a command, is refused.
- **Plex is never told about SPTV.** Playing an SPTV channel from the phone uses the same guarded player as on the TV: no watched marks, no Continue Watching.
- **Play on TV does report to Plex as normal**, exactly as if you had pressed play on the TV.
- **The phone must be on the same Wi-Fi.** At home only, like sync.
- **The TV app has to be open** (it can be on any screen, even the screensaver). The command cannot start the app from off.
- The "Phone connected" pill already shows on the TV while a phone is connected. While a phone is steering, it reads "Phone is controlling".

## How it works

- The TV already listens for the phone (the sync listener). It gets new commands: `play`, `pause`, `seek`, `volume`, `next`, `stop`, `track`, `tune` (an SPTV channel), `open` (a Plex title by server and key), `wake`.
- The TV sends its state back on each ping reply: what is playing, position, length, paused or not. The phone asks every second while the Now playing card is open, otherwise every 15 s as now.
- Commands go to the player the TV already has. For `open`, the TV starts the same playback it starts when you press play on a title, so resume points, audio and subtitle choices behave the same.
- Phone screens: a Remote tab or card on the phone's Live TV page and a "Play on TV" button on title pages; the SPTV channel list reuses the SPTV rows.

## Limits to know

- It is not a general D-pad remote. It controls playback and starting things, not moving around TV menus. (A D-pad pad could come later.)
- Both devices need the same Plex servers signed in, since "Play on TV" sends a server and a title key.
- I can test the commands and signing with unit tests and the two emulators over a forwarded port. Real Wi-Fi discovery and the feel on a real TV remote-free evening I can only confirm once you try it.

## Order I would build it in

1. Commands, signing and state reply on the TV, with unit tests.
2. Now playing card with play/pause, seek, next, stop.
3. SPTV channel list and tune.
4. Play on TV from title pages.
5. Volume, audio and subtitle pickers, wake.

## Sign-off

Reply "yes" to build all five, or tell me which to leave out.

## Built (29 Dec 2026)
- Phone "TV remote" screen: TV name and link light, now-playing strip with seek bar, a round pad (volume up/down, back 10, forward 30, play/pause in the middle), Previous / Stop / Next, Subtitles and Audio when the title has tracks, Channels, Wake, and the SPTV channel list (tap to tune).
- Show on TV / Play on TV from a card's menu and the title page's More menu.
- TV pill ("Phone connected" / "Phone is controlling") now sits in the top row beside the clock so it never covers content.
- TV listens on port 47877 when free; each peer's last address is remembered so reconnecting needs no discovery.
- Checked on emulators: tune, pause, seek, stop, pill text. Not checked: real Wi-Fi discovery, subtitle/audio pickers, Show/Play on TV.

