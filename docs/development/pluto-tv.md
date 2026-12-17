# Pluto TV channels in Live TV

Pluto TV's free channels are a Live TV source (`data/PlutoTv.kt`, a `FreeTvSource` like `PlexFreeTv`) with its own **Pluto** tab. No account is needed. This is Pluto's web player API, not a published one: if it changes, the source hides itself.

## Calls

- `GET https://boot.pluto.tv/v4/start?appName=web&appVersion=8.0.0&deviceVersion=1.0.0&deviceModel=web&deviceMake=chrome&deviceType=web&clientID=<random uuid>&clientModelNumber=1.0.0&serverSideAds=true&constraints=&drmCapabilities=&blockingMode=` starts an anonymous session. The answer has `sessionToken` (a JWT, valid for about an hour), `servers.channels`, `servers.stitcher`, `stitcherParams`, the caller's `countryCode` and `isSuspicious`. The region comes from the caller's IP.
- `GET <servers.channels>/v2/guide/channels?limit=1000&sort=number:asc` with `Authorization: Bearer <JWT>`: the region's channels (`id`, `name`, `number`, `summary`, `featured`, `featuredOrder`, `images[]` with `colorLogoPNG`, `stitched.path`). About 180 channels in GB.
- `GET <servers.channels>/v2/guide/timelines?start=<iso>&channelIds=<a,b,c>&duration=<minutes>` (same Bearer): several channels per call (the app uses 20). Each channel has `timelines[]` with `start`, `stop`, `title` and an `episode` (`name`, `season`, `number`, `description`, `genre`, `rating`, `poster.path`, `featuredImage.path`, `series{name,type}`, `clip.actors`).
- Stream: `<servers.stitcher>/v2<stitched.path>?<stitcherParams>&jwt=<JWT>&masterJWTPassthrough=true`: an HLS master playlist with the ads stitched in server-side. The variants are relative and carry the session, so the player sends no headers.

## What the app does

- Channels: Pluto's featured ones first, then the rest in Pluto's order, with the person's starred channels (`plutotv:<id>` in `freeChannelFavorites`) before them. Numbers carry on after Plex's, which carry on after the DVR's.
- Guide: the first 60 channels come with the guide and the rest load behind it; airings are cached for 15 minutes.
- On Now: the airing now on the first 16 channels.
- Playback: no timeline is reported and no Plex token is sent (`FreeTv.isFreeSrc` covers `*.pluto.tv`).
- The session's IP and location only ever go to Pluto.

## Regions and switches

Settings > Home > "Pluto TV channels in Live TV" turns the source off (on by default). Where Pluto is not available from the connection (a region without it, a refused or VPN-flagged session, no channels in the answer) the source returns no channels, so its tab does not show; a failed lookup is tried again after 5 minutes.

## Not added

Samsung TV Plus, Roku Channel, Tubi and Xumo have no public, no-login API that works from the UK, apart from lists kept by community mirrors (a third-party host the app would depend on). They are left out for now.
