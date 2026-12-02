# Parity recordings

Records what the JS client (`client/plex-client/plexDirect.ts`) returns on a real device, so the Kotlin client can be
tested against it (`PlexParityTest`).

1. Install a debug APK on an emulator that is signed in, open the app, let Home finish loading (a busy app skews `mapServer`).
2. `bash scripts/parity/rec.sh <adb-serial> <name> </api/route>` records a route and the PMS responses behind it.
   `bash scripts/parity/recitem.sh <adb-serial> <name> <ratingKey>` records raw metadata and the JS `mapItem` output.
   Needs `WSMOD` pointing at node_modules/ws (the script sets it for this repo).
3. `python scripts/parity/fixture.py scripts/parity/out/<name>.json <name>` masks hosts and ids and writes
   `plex-client/android/app/src/test/resources/fixtures/<name>.json`. The token is already `TOKEN`.
4. Add a case to `PlexParityTest`.

Fixtures hold real library titles: keep them out of any public push.
