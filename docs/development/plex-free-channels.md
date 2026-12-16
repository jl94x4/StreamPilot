# Plex free channels (cloud Live TV): quick check and findings

Checked 2026-12-16, read-only, with the signed-in account's Plex token from a GB connection. No recording, no writes.

## Verdict

**Usable by a third-party app.** The channels, guide and streams come from Plex's own EPG provider with the ordinary account token. The streams are plain HLS with `drm:false`. No special partner key is needed.

## Hosts and auth

| What | Host / path | Auth |
|---|---|---|
| Provider description | `GET https://epg.provider.plex.tv/` (`tv.plex.provider.epg`, protocol `livetv`) | token |
| Channels for the account's region | `GET /lineups/plex/channels` (title `Plex Channels in GB`, 370 channels) | token |
| Featured channels | `GET /lineups/plex/channels/featured` (14) | token |
| By genre | `GET /lineups/plex/channels?genre=news` (also movies, crime, kids-family ...; the keys are in the provider description) | token |
| One channel's guide for a day | `GET /grid?channelGridKey=<gridKey>&date=YYYY-MM-DD` | token |
| Curated On Now | `GET /hubs/sections/home/whatsOnNow` (16 entries; `airingNowOnYourFavorites` was empty) | token |
| Stream | `GET <Part.key>` from the channel, e.g. `/library/parts/<id>.m3u8` | token (header or `X-Plex-Token` query; 401 without) |

The token is the usual `X-Plex-Token`. Both the header and the query form work. `X-Plex-Client-Identifier`, `X-Plex-Product`, `X-Plex-Platform` and `X-Plex-Device` are sent as for other Plex calls.

## Region

The region comes from the caller's IP; the channel list title names it. `GET /lineups?country=GB` lists the lineups for a country code (uppercase two letters; lowercase or three letters give 400). I could not test a region with no channels from here. The app treats an empty list, a 4xx or no token as "not available" and hides the source.

## Response shapes

`/lineups/plex/channels`: `MediaContainer.Channel[]` with `id` (`<provider>-<gridKey>`), `gridKey`, `title`, `callSign`, `thumb` (logo), `art`, `coverPoster`, `summary`, `isHd`, `hidden`, `genreRatingKeys`, `vcn` (always `"000"`, so the app numbers channels itself) and `Media[0].Part[0].key` (the playlist path).

`/grid`: `MediaContainer.Metadata[]`, one entry per airing, **not in time order**. Each is an episode or movie (`title`, `grandparentTitle`, `index`, `parentIndex`, `summary`, `contentRating`, `Image[]`, `Genre[]`) with `Media[0]` holding `beginsAt`, `endsAt` (Unix seconds), `duration`, `premiere`, `onAir`, `live`, `videoResolution`. A date returns a whole day's schedule (about 30 airings); the day is taken in UTC. `date` must be `YYYY-MM-DD` (epoch values and several channels at once, comma separated, are rejected with 400).

`whatsOnNow` entries carry the same `Metadata` plus `Media[0].channelIdentifier` (the channel `id`), `channelTitle`, `channelThumb`.

## Playing

`GET https://epg.provider.plex.tv/library/parts/<id>.m3u8?X-Plex-Token=...` returns an HLS multivariant playlist (240p to 1080p H.264/AAC, an English subtitle track). Its variant URLs point back at `epg.provider.plex.tv` with a long query holding Plex's own session ids (and the account token), which Plex's server turns into the ad-stitched playout stream. So:

- Ads are part of the stream (server-side stitched). The client plays what it is handed; no ad SDK is involved. There are no `#EXT-X-CUE` or `DATERANGE` markers in the playlist.
- The player needs no headers after the first URL. The app sends none, so the Plex token never goes to the playout CDN (`*.playouts.now.amagi.tv`).
- Nothing needs starting or stopping on a server (no tuner, no session). The app does not report a timeline for these streams.

## Not done / limits

- Favourites: Plex keeps favourite channels per account, but the app keeps its own list (the `freeChannelFavorites` key in the native prefs): hold OK on a free channel's programme in the TV guide to star or unstar it. Starred channels sort first, then Plex's featured ones.
- The guide is one request per channel and day, so the first 60 channels come with the guide and the rest load behind it, 60 at a time (six requests at a time, cached for 15 minutes); the TV view is re-sent once when they have all arrived.
- Free channels are numbered after the highest numeric DVR channel, so the two lists never repeat a number. On TV the guide has three tabs: Guide (your own channels), Plex (free channels, shown only when there are any) and On Now (both).
- Terms: this uses the same endpoints and token as Plex's own clients and no DRM is involved, but it is an undocumented API and can change.

## In the app

`data/PlexFreeTv.kt` (source, channels, guide, On Now, tune), merged into `LiveTvService` as a second source with id `plexfree`. Settings > Home rows > "Plex free channels in Live TV" (on by default; the source only shows when the region has channels).
