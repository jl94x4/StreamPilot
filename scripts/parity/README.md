# Parity recordings

Records what the JS client (`client/plex-client/plexDirect.ts`) returns on a real device, so the Kotlin client can be
tested against it (`PlexParityTest`).

1. Install a debug APK on an emulator that is signed in, open the app, let Home finish loading (a busy app skews `mapServer`).
2. `bash scripts/parity/rec.sh <adb-serial> <name> </api/route>` records a route and the PMS responses behind it.
   `bash scripts/parity/recitem.sh <adb-serial> <name> <ratingKey>` records raw metadata and the JS `mapItem` output.
   `bash scripts/parity/rechubs.sh <adb-serial> <name> "/hubs/promoted?count=6&includeMeta=1&includeGuids=1"` records a raw hubs response and the JS `hubsFrom` rows (trim big recordings before `fixture.py`).
   `bash scripts/parity/recfill.sh <adb-serial> <name> pinnedHubs 6` (or `loadRecentFallbackHubs 2`) records the Plex requests the JS makes while filling rows and the rows it returns.
   Needs `WSMOD` pointing at node_modules/ws (the script sets it for this repo).
3. `python scripts/parity/fixture.py scripts/parity/out/<name>.json <name>` masks hosts and ids and writes
   `plex-client/android/app/src/test/resources/fixtures/<name>.json`. The token is already `TOKEN`.
4. Add a case to `PlexParityTest`.

Fixtures hold real library titles: keep them out of any public push.
