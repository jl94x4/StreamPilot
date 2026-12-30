# SPTV channel sync between phone and TV

Owner answers (29 Dec): share **channels only**; devices find each other on the **same Wi-Fi, paired once**; **newest change wins**; **same Plex profile** on both.

## What it does

Make a channel on the phone and it appears on the TV, and the other way round. Edits, stars, hides, copies and deletes travel too. Each device builds its own guide from the same channel recipe. The recipe includes the random seed, so both devices make the same lineup.

## How it works

1. **Pair once.** On the TV: SPTV tab, "Sync with another device". It shows a 6 digit code. On the phone: the same entry lists TVs it finds on the Wi-Fi (automatic discovery). Pick the TV, type the code. Both keep a shared secret. A device can be unpaired from the same screen.
2. **Sync.** The phone opens a small connection to the TV, they swap a list of channels (id, last change time, deleted or not), then send each other only what the other lacks or has older. Newest change wins per channel. A deleted channel is remembered as deleted so it does not come back.
3. **When.** "Sync now" in the SPTV tab, and automatically when the SPTV tab opens and a paired device is on the Wi-Fi.
4. **What travels:** channel recipes only (name, number, shows or films by server and Plex key, order, settings, time blocks, star and hide). No guide, no Plex login, no tokens, no watch history.
5. **Privacy:** both devices must be on the same network and know the pairing secret. Every message is signed with it. Nothing goes to the internet and no server is involved.

## What it needs

- A last-changed time and a "deleted" marker on each channel (small change to the saved format).
- A small server on the TV side while the app is open, plus discovery on the local network.
- Permission for nearby devices on newer Android on the phone.
- A "Sync with another device" screen on both (the TV one with a remote, the phone one with touch).

## Limits to know

- Works at home only. A channel made on the phone while away reaches the TV next time both are on the same Wi-Fi.
- Both devices need the same Plex servers signed in, since channels point at titles by server and key. A channel using a server the other device does not have shows as not ready there.
- Guest or mesh Wi-Fi that blocks devices from seeing each other will stop it. The code screen says so if nothing is found.
- I can test the sync rules and the pairing with unit tests, and the TV and phone emulators can talk through a forwarded port. Real discovery on your own Wi-Fi I can only check once you try it.

## Later (not in this plan)

Phone as a remote: pick a channel or programme on the phone and the TV plays it, with a now-playing strip.

## Sign-off

Signed off 29 Dec: yes, build it.

## Built (29 Dec)
Pair once (code on one device, typed on the other, or a typed address when the Wi-Fi hides devices), then channels sync by newest change, deletes remembered. SPTV tab syncs on open (at most once a minute). The TV shows a "Phone connected" pill on every screen while a paired phone's app is open (the phone pings every 15 s; the pill goes after 40 s of silence). Tested on the two emulators over a forwarded port (pairing, channel arrived on the phone, pill on the TV Home); unit tests cover the merge, signing and storage. Not tested on a real Wi-Fi: automatic discovery.
