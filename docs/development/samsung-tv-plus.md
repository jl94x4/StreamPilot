# Samsung TV Plus free channels (Live TV tab)

Added next to Plex and Pluto as the `samsungtv` free source (`data/SamsungTv.kt`, tab "Samsung", Settings > Live TV switch `showSamsungChannels`, default on).

## How it works
- Samsung publishes no API. The lineup comes from the community mirror `https://i.mjh.nz/SamsungTVPlus/.channels.json`: one JSON file with `regions.gb.channels`, keyed by Samsung's channel id (`GBBD3100003J5`). Each entry has `name`, `chno`, `logo`, `description`, `group` (Documentaries, Sport, Kids ... which become the genre chips) and `programs: [[startEpoch, title], ...]` (about 8 hours).
- The mirror has no end times, so each programme ends where the next begins and the last one is dropped.
- About 22 of 284 UK channels carry a `license_url` (Widevine DRM). They are skipped; the rest are clear HLS.
- Streams: `GET https://jmp2.uk/stvp-<channelId>` answers 302 with Samsung's own HLS master (amagi / cloudfront, ads stitched in server-side) and leaves `{PSID}`-style placeholders in the query. `SamsungTv.resolve` follows the redirect itself, blanks the placeholders and hands the player that address. ExoPlayer cannot use the redirector address directly: it has no `.m3u8` and answers `text/html`, so it is sniffed as progressive and fails.
- The player sends no headers and reports nothing back for free channels (`free: true` on the tune answer, `PlayerLauncher.liveStart`).
- Channel numbers carry on after Pluto's.

## Limits
- Depends on a hobbyist mirror and redirector. If either disappears the tab hides itself (the lineup comes back empty; a failed refresh keeps the last good lineup).
- UK only (`REGION = "gb"`). The mirror also has at, ca, ch, de, es, fr, in, it, kr and us.
- Not yet verified: whether Samsung's own geo check blocks a non-UK connection (the mirror serves the list regardless).

## UK broadcasters (not built)
BBC One/Two/Three/Four and the news channels have unauthenticated live streams through the iPlayer mediaselector from a UK IP, but BBC's own response calls any use outside iPlayer circumvention of content protection. ITVX, Channel 4 and My5 need a login and Widevine. Left out until the owner decides.
