import React, { useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { Sparkles } from 'lucide-react';
import { useDiscoverI18n } from '../media-player/host';
import { readApkWhatsNewSeen, writeApkWhatsNewSeen } from '../media-player/playerMemory';
import { getPlexClientAppVersion, isPhoneUi } from './config';
import { isNativePhoneHomeSupported } from './nativePhoneHome';
import { nativePhoneDialogHide, nativePhoneDialogShow, onNativePhoneDialogAction } from './nativePhoneDialog';
import { readPlayerSettings } from '../media-player/playerSettings';
import { isNativeHomeSupported, nativeHomeReleaseFocus } from './nativeHome';

type WhatsNewSection = { title: string; items: string[] };
type WhatsNewRelease = { version: string; sections: WhatsNewSection[] };

const parseVersionParts = (version: string): number[] =>
    String(version || '')
        .trim()
        .replace(/^v/i, '')
        .split(/[.+-]/)
        .map((part) => Number.parseInt(part, 10) || 0);

const compareAppVersions = (a: string, b: string) => {
    const left = parseVersionParts(a);
    const right = parseVersionParts(b);
    const len = Math.max(left.length, right.length);
    for (let i = 0; i < len; i += 1) {
        const diff = (left[i] || 0) - (right[i] || 0);
        if (diff) return diff;
    }
    return 0;
};

/** True when `newer` is exactly one patch above `older` (same major.minor). */
const isPriorPatchVersion = (newer: string, older: string) => {
    const left = parseVersionParts(newer);
    const right = parseVersionParts(older);
    if (left.length < 3 || right.length < 3) return false;
    return left[0] === right[0]
        && left[1] === right[1]
        && left[2] === right[2] + 1;
};

/**
 * Up to `limit` newest note milestones at or below the running app version,
 * but only a contiguous patch run (e.g. 1.0.261 → 1.0.260 → 1.0.259).
 * Stops at the first gap so distant archives like 1.0.215 never pad the list.
 */
const recentWhatsNewReleases = (currentVersion: string, limit = 10): WhatsNewRelease[] => {
    if (!currentVersion) return [];
    const versions = Object.keys(NOTES_BY_VERSION)
        .filter((version) => compareAppVersions(version, currentVersion) <= 0)
        .sort((a, b) => compareAppVersions(b, a));
    if (!versions.length) return [];
    const run: WhatsNewRelease[] = [];
    for (let i = 0; i < versions.length && run.length < limit; i += 1) {
        const version = versions[i];
        const sections = NOTES_BY_VERSION[version] || [];
        if (!sections.length) continue;
        if (run.length > 0 && !isPriorPatchVersion(run[run.length - 1].version, version)) break;
        run.push({ version, sections });
    }
    return run;
};

/** Fingerprint of the notes shown for this app version — reappears when they change. */
const currentNotesSeenKey = (currentVersion: string): string => {
    try {
        return `notes:${JSON.stringify(recentWhatsNewReleases(currentVersion, 10))}`;
    } catch {
        return 'notes:';
    }
};

/**
 * Release notes keyed by the versionName that shipped them.
 * The app's What's New shows the last 100 changes (items) across these releases.
 * When you ship new notes, add a new top key and leave the previous ones in place.
 */
const NOTES_BY_VERSION: Record<string, WhatsNewSection[]> = {
    '1.0.958': [
        {
            title: 'Fixed',
            items: [
                'Fixed: opening a title from the screensaver and pressing Back left a black Home screen',
            ],
        },
    ],
    '1.0.957': [
        {
            title: 'Fixed',
            items: [
                'Fixed: Did you know on the screensaver was dropping most of the facts it found, so many titles showed none',
                'Fixed: the title text on Home redraws itself if it ever goes blank under the focused card',
            ],
        },
    ],
    '1.0.956': [
        {
            title: 'New',
            items: [
                'New: the View More card at the end of a row is now a clean accent tile instead of a blurred copy of the poster beside it',
            ],
        },
        {
            title: 'Changed',
            items: [
                'Changed: the tab bars (Live TV, season tabs, genre chips) now look and behave like the library page tabs',
                'Changed: the side menu, context menus and dialogs use the same deep navy as the Live TV header',
                'Changed: File Info now shows only the file, no longer the description and release date',
                'Changed: Continue Watching is always fetched live when the app starts, never from an old cache',
                'New: Settings > Account has an Allow plain http to public addresses switch, off by default, for a server you reach over plain http on the internet',
            ],
        },
        {
            title: 'Fixed',
            items: [
                'Fixed: text in the selected Live TV tab was off centre',
                'Fixed: every saved server address is checked at every start, and when the IP of a server changes the app finds the new address (home network, direct or Plex relay) instead of waiting on the old one',
                'Fixed: pressing down on a menu with only a Back button no longer loses the highlight',
                'Fixed: the last minutes of a title no longer stutter while credits are checked',
                'Fixed: stored sign-in details are now encrypted on the device and plain http to public addresses is blocked',
            ],
        },
    ],
    '1.0.955': [
        {
            title: 'New',
            items: [
                'New: On Now is now a live hub. It gathers channels from every tab into shelves: on now, your favourites, starting soon, new, by genre, your own channels and up next',
                'New: each poster on On Now says which service the channel comes from',
            ],
        },
        {
            title: 'Changed',
            items: [
                'Changed: the top box on every Live TV tab is now the same size as On Now',
                'Changed: the LIVE and channel number badges on On Now posters are smaller',
            ],
        },
    ],
    '1.0.954': [
        {
            title: 'Changed',
            items: [
                'Changed: pressing OK on any live channel shows what is on and next first. Press OK again for the controls',
                'Fixed: the SPTV guide now scrolls past four hours. Press Right at the last programme to slide it along, Left to come back',
            ],
        },
    ],
    '1.0.953': [
        {
            title: 'Changed',
            items: [
                'Fixed: pressing OK while watching an SPTV channel shows what is on and next first. Press OK again for the controls',
                'Fixed: SPTV no longer drops back to the guide between programmes. It stays on a black loading screen until the next one starts',
                'Fixed: SPTV no longer shows Skip intro or Skip credits',
            ],
        },
    ],
    '1.0.952': [
        {
            title: 'New',
            items: [
                'New: SPTV, your own TV channels built from your library. Open Live TV, pick the SPTV tab and choose + New channel',
                'New: make a channel from one show, several shows, a genre, a collection, a movie night or recently added shows',
                'New: channels play on in a guide, join where the programme is on air, and Up / Down change channel with a Now / Next banner',
                'New: hold OK on a channel to edit it, reset where it is up to, or delete it. Channels are kept per profile',
                'New: pair your phone with your TV (Settings > Account > Companion devices) to use it as a remote, send titles to the TV, search, type for the TV and share your SPTV channels',
                'New: Library grid in Settings picks 6, 8 or 10 posters across on Browse. 8 is the new default',
                'New: Browse titles can be shown, hidden or shown only on the poster you are on. Names get smaller as posters do',
                'New: hold OK on a Live TV tab, then Left / Right, to move it. OK drops it. The order is kept per profile',
                'Note: watching SPTV never marks anything watched or touches Continue Watching',
            ],
        },
        {
            title: 'Changed',
            items: [
                'Changed: the title count on Browse sits in a soft pill, so it does not look like a button',
                'Changed: On Now and Up next posters use the corner shape set in Settings, like Home',
                'Changed: the side menu has a line above More, and a lighter Switch User button with a bigger profile picture on the left',
                'Changed: Library pages settings now sit above the order lists in Menu & libraries',
            ],
        },
    ],
    '1.0.950': [
        {
            title: 'Changed',
            items: [
                'Fixed: a poster, background or logo changed in Change artwork now updates on Home straight away',
            ],
        },
    ],
    '1.0.949': [
        {
            title: 'Changed',
            items: [
                'Fixed: changing a poster, background or logo now shows on Home and on the title page straight away',
                'Changed: the Fire TV launcher now shows the full 16:9 StreamPilot banner',
                'Fixed: a poster menu\'s Manage and other sub-lists look like the menu they opened from again',
            ],
        },
    ],
    '1.0.948': [
        {
            title: 'Changed',
            items: [
                'Improved: holding Left, Right, Up or Down on Home moves at an even pace and slides smoothly instead of stuttering',
            ],
        },
    ],
    '1.0.947': [
        {
            title: 'Changed',
            items: [
                "Fixed: the logo and description on Home and in libraries could stay on the title you had just left, most often after a trailer. They now always follow the card you are on",
                "Fixed: Manage > Change artwork from a poster's menu on Home could vanish a moment after opening and leave the remote with nothing selected",
            ],
        },
    ],
    '1.0.945': [
        {
            title: 'Changed',
            items: [
                'New: a Discussions row on title pages with what the Plex community is talking about. Press OK to read one and its comments (turn it off in Settings)',
                'New: reviews now show their Comments underneath',
                'Changed: the buttons on a review page open to their names as you move onto them',
                'Changed: the times on reviews follow your language',
                'Fixed: the Retry panel when a library fails to load no longer sits over the library name and tabs',
            ],
        },
    ],
    '1.0.944': [
        {
            title: 'Changed',
            items: [
                'New: a Ratings & Reviews row on title pages with what people on Plex wrote. Press OK on one to read it on a page of its own (turn it off in Settings)',
                'Changed: the side menu and library tabs now look like Plex, with a fade at the bottom and an outline on the page you are on',
                'Changed: library Browse shows bigger posters with centred names and larger captions',
                'Changed: season tabs light up white like the library tabs and no longer get cut off at the ends',
                'Changed: trailer and review cards follow your corner roundness setting',
                'Changed: menus that pop up now have the same border as the side menu',
                'Fixed: a title page could be drawn over the library grid',
            ],
        },
    ],
    '1.0.943': [
        {
            title: 'Changed',
            items: [
                'New: IBM Plex Sans and DM Sans fonts, and a font you pick now shows in Settings before you save',
                'Changed: the font list is now Inter, Roboto, Circular Std, IBM Plex Sans and DM Sans',
                'Changed: posters show the film or show name, with the film\'s Edition underneath (or its year)',
                'Changed: no fade when you leave a title on phones',
                'Changed: a library\'s Recommended tab on phones shows a loading outline',
                'Fixed: the screensaver\'s "Did you know?" now has facts for many more shows',
            ],
        },
    ],
    '1.0.942': [
        {
            title: 'Changed',
            items: [
                'New: "Where was I?" on TV. See what played in the last 24 hours and go back to the right spot (side menu, or hold Play/Pause)',
                'New: when there is a scene after the credits, a Skip to the scene button takes you straight to it',
                'New: a TV-style Live TV guide on phones, upright and sideways',
                'New: pull down to refresh on phone pages',
                'Changed: smoother page changes on phones, with a loading outline when a page takes a moment',
                'Changed: the library tabs on phones fit on one row',
                'Fixed: Live TV on phones could sit on Loading',
                'Fixed: the phone menu button could sit under the status bar',
                'Fixed: Home could draw over the page you had moved to',
            ],
        },
    ],
    '1.0.941': [
        {
            title: 'Changed',
            items: [
                'New: a new end of episode design. A small Next button appears in the corner; press Down to see Up next, or ignore it and keep watching',
                'New: films get Skip credits and More like this at the end (turn the button off in Settings > Playback)',
                'New: when Plex has no credits marker, the app looks for the credits itself so Next appears when they start',
                'New: theme music volume and a subtitle preview in Settings',
                'Changed: while watching, OK now shows the player controls first and pauses on the next press',
                'Changed: a shorter details line on Home with smaller, thinner rating boxes',
                'Changed: the Skip intro button sits lower when the controls are hidden',
                'Fixed: preview pictures while scrubbing could disappear a few seconds after playback started',
                'Fixed: saved Home rows keep their details',
            ],
        },
    ],
    '1.0.940': [
        {
            title: 'Changed',
            items: [
                'Fixed: the episode title and description now change as soon as you move along a season, without waiting for the server',
                'Fixed: the remote could be left with nothing highlighted, for example after quickly leaving and reopening the side menu',
                'Fixed: Settings and other screens could stop responding to the remote after reloading',
            ],
        },
    ],
    '1.0.939': [
        {
            title: 'Changed',
            items: [
                'New: wide Continue Watching cards, with episode pictures and a progress bar (Settings > Home > Continue Watching layout > Title cards)',
                'New: choose which version plays when a title has more than one, such as 4K and 1080p (Settings > Playback > Version to play)',
            ],
        },
    ],
    '1.0.938': [
        {
            title: 'Changed',
            items: [
                'TV: the screensaver now also starts when a video is paused; the first press wakes it without leaving the video',
            ],
        },
    ],
    '1.0.937': [
        {
            title: 'Changed',
            items: [
                'New: Add to Continue Watching, on the ⋯ menu and when you hold a poster',
                'Fixed: no stray “Rate” heading on the poster menu, and no TVDB popularity score shown as a percentage',
                'Fixed: Mark unwatched clears the progress bar at once, only marks the episode you are on, and leaves the show in Continue Watching',
                'Fixed: the title details and logo stay up while you scroll, on Home and along a season\'s episodes',
                'Fixed: Home could lose its highlight after quick presses',
            ],
        },
    ],
    '1.0.936': [
        {
            title: 'Changed',
            items: [
                'Music: a second player screen with your queue beside the cover (the player\'s Settings > Music screen > Queue)',
                'TV: the now-playing widget is back while music plays behind the pages, with the album picture and a clearer, solid look.',
                'Plex-style row changes is now on by default (Settings > Home turns it off)',
                'A new Who\'s watching screen on TV: larger pictures and PIN pad, padlocks on PIN-protected profiles, and a background that takes the colour of the profile you are on',
                'Your picture in the TV side menu now offers View Profile or Switch User. The profile page shows your followers, watch counts, watch history, ratings, watchlist and who you follow, as the Plex app does',
                'Change artwork has a new screen: move between the show, any season and its episodes, pick Poster, Background or Logo, and see which picture is in use. Back goes up one step',
                'A whole season added at once now shows the show\'s logo, description, ratings and cast on Home, with the season number',
                'Play next and Play version in the menus are now Watch next and Watch version',
                'The details under a title are laid out like the Plex app: genres, the rating in a box with the resolution, and the age advice on its own pill beside the ratings, with new IMDb, Rotten Tomatoes and TMDB marks',
                'The Plex More Context Menu now matches the Plex app: its own icons, the current audio and subtitles under each, and no repeats of the page\'s buttons',
                'All context menus share the same dark background',
                'What\'s New keeps the last 100 changes, in a narrower box with a smaller Continue button',
                'More in the TV side menu now sits above Settings and opens All Libraries beside the menu, laid out like the Plex app: your server and its connection, hearts to choose what the menu and Home show, and Reorder Favourites',
                'The side menu and context menus have the same thin border as the Plex app',
                'On TV the app now connects to your server over your home network when it can, as the Plex app does',
            ],
        },
        {
            title: 'Fixed',
            items: [
                'Some studio logos above the title were all but invisible, or sat on a black box',
                'Pressing Back in the description box now closes it instead of opening the full menu',
                'The Watchlist row on Home now updates as soon as you add to it, and picks up titles added on other devices',
                'A title you added to the Watchlist could show as not added when you went back to it',
                'The quality, audio and subtitle buttons on a title are easier to read over bright artwork',
            ],
        },
    ],
    '1.0.935': [
        {
            title: 'New',
            items: [
                'Settings > Home > Plex-style row changes (off by default): the title, the rows and the background move up and down together',
            ],
        },
        {
            title: 'Changed',
            items: [
                'Moving through episodes now works like the official Plex app: the highlight stays put and the row slides under it',
                'A show\'s page opens on its first season, and the season names are smaller',
                'Home loads the artwork for the next rows before you get there, so titles arrive with their logos',
                'A long line of details under a title on Home shrinks to fit, so the age rating is not cut off',
            ],
        },
        {
            title: 'Fixed',
            items: [
                'Home\'s title could stick on a Continue Watching show while the server was still answering',
                'When a new title slid into the spot you were on, the logo, description and background did not change with it',
                'The ring around a poster blinked when going Back to Home',
            ],
        },
    ],
    '1.0.934': [
        {
            title: 'New',
            items: [
                'An actor\'s page shows their signature in a Signature tile when one is on file (well-known actors mostly)',
            ],
        },
        {
            title: 'Changed',
            items: [
                'An actor\'s page now opens on About, which is the first tab, with On this server second',
                'Going Back from a cast member or a poster on an actor\'s page, or from an episode, puts you back on the one you pressed, with the row scrolled to it',
            ],
        },
    ],
    '1.0.933': [
        {
            title: 'Changed',
            items: [
                'Dolby Vision now plays by what your TV and player support: on a TV without Dolby Vision it plays the HDR10 picture, profile 7 plays as it is when the player takes it and as profile 8.1 when it does not, and a player that fails on a Dolby Vision file gets one more try before anything else',
                'On Dolby Vision, extra HDR10+ data is left out so the two no longer fight over the picture',
            ],
        },
        {
            title: 'Fixed',
            items: [
                'A file whose sound the TV would not open (for example TrueHD 7.1 on a 4K Dolby Vision film) stopped with an audio error; the server now converts just the sound and the picture stays untouched',
                'Moving a title to a server stream after a playback problem could be refused with a 400 error; the server is now asked first, as the old app did',
            ],
        },
    ],
    '1.0.932': [
        {
            title: 'New',
            items: [
                'Press and hold on a trailer card on Home opens a menu: Watch Trailer, or Add to / Remove from your Watchlist',
                'Library menus (Filters, each filter\'s values, Sort and the ... options) now open as the same menu as pressing and holding a poster',
            ],
        },
        {
            title: 'Changed',
            items: [
                'Opening a library shows its title and buttons at once, with placeholder boxes laid out like the real grid, instead of waiting',
                'The Filters menu opens straight away on big libraries; each list (Genre, Year, Actor...) loads when you open it',
                'Going Back from a title returns a library to the same poster and scroll place it was opened from, instead of the top',
                'The Filters button is no longer cut off on larger TVs',
                'A playback error now says which request failed, so a report shows where it went wrong',
            ],
        },
        {
            title: 'Fixed',
            items: [
                'The wide 16:9 rows on Home could stay on plain backdrops after a slow or dropped connection; the cover art is now asked for again on the next refresh',
            ],
        },
    ],
    '1.0.931': [
        {
            title: 'New',
            items: [
                'What to Watch opens on shelves made from your own libraries: "Gathering dust", "Critics got these wrong", "So close to finished", "Left halfway", more with an actor or director you keep watching, and picks that suit the time of day. It has the same logo, ratings and description as Home',
                'A "Quick picks" row at the top: Duel (pick between two posters, round after round, and the winner opens), and one card per mood or length, like Make me laugh, Date night, Scary night, Under 90 minutes or 2 hours plus. Each opens its own page of shelves',
                'Duel now starts with a set-up screen: choose a show, genre, era, length, rating or something you like, see how many titles fit, and start. Or press Surprise me for a bracket that shares a theme and is different every time',
                'Dolby Vision profile 7 files (from UHD Blu-ray rips) now play in Dolby Vision on TVs and streamers that only handle profile 8, by converting them on the fly',
                'Three new seasonal themes, each with its own garland instead of tinsel: St Patrick\'s Day (clovers), Lunar New Year (lanterns) and Summer (bunting and bubbles)',
                'Settings now previews a theme live as you move along the list, and puts it back if you leave without saving',
            ],
        },
        {
            title: 'Changed',
            items: [
                'What to Watch is off in the side menu until you turn it on in Settings > Side menu',
                'Posters on the What to Watch page are smaller, eight across',
                'A poster you changed on Plex now shows in Continue Watching too, instead of the old one lingering',
                'Older Android TVs and Fire OS 6 devices no longer crash on screens that use dates',
                'The shadow behind the description, ratings and release date on Home and title pages is lighter, so the text looks cleaner over bright pictures',
            ],
        },
    ],
    '1.0.930': [
        {
            title: 'New',
            items: [
                'What to Watch is now a full page: choose a mood and a length with the chips across the top and the picks change underneath. More filters adds Movies or Shows, a lowest rating, an age (Family, up to teens, Adults), when it came out, a genre and the order (best match, top rated, recently added, shortest first)',
            ],
        },
        {
            title: 'Fixed',
            items: [
                'Home\'s logo, ratings and description no longer get stuck on an old title after you come back from another screen, or when a slow rating arrives after you have moved on',
            ],
        },
    ],
    '1.0.929': [
        {
            title: 'New',
            items: [
                'What to Watch is a new entry in the side menu (turn it off in Settings > Side menu). Pick a mood and how long you have, and it lists titles from your own libraries: For you (your taste, the time of day and the holiday on now), More like what you\'ve watched lately, Just added, Almost finished, Hidden gems, Comfort rewatch, Movie night, Binge a series, Date night, Family night, Make me laugh, Feel-good, Scary night, Mind-benders, Documentary night and a Throwback decade. Holidays and seasons has Christmas, Halloween, Easter, Valentine\'s, Thanksgiving, summer and more, and the one on now (or about to start) is offered first. Settings > Home > Holiday picks turns the holiday suggestions off',
                'Four new themes in Settings > Appearance > Theme: Diwali (diya lamps and rising sparks), Eid (crescents and falling stars), Hanukkah (stars and silver-blue lights) and Birthday (balloons, confetti and fireworks)',
                'Subtitle delay now has fine steps of 100, 200 and 300 ms either side of zero, for subtitles that are only slightly out of sync',
                'Settings > Title pages > Episode order: list the episodes of a season oldest first (the default) or newest first, for every show',
                'Settings > Home > Home greeting: an optional Good morning, afternoon or evening line at the top left of Home, with your name if you like. Off by default',
                'Picking a season from the pills at the top of a title page now puts the cursor on its first unwatched episode. Settings > Title pages > Focus the next episode turns it off',
                'History cards now say when you watched each title, for example 3 days ago',
                'Auto now runs Diwali and Eid around their dates, and the new Birthday theme setting makes Auto show Birthday on the day you pick. Hanukkah is chosen by hand because it overlaps Christmas',
            ],
        },
    ],
    '1.0.928': [
        {
            title: 'New',
            items: [
                'The Disney+ mark on the Home screen is white instead of blue, and CBeebies shows its real logo',
                'Opening a library no longer flashes empty dark tiles first: the first screen of posters is ready when the page appears',
                'Cast and crew pages open at once with their name and photo while the titles load, and the photo now always shows',
                'Cast and crew pages: the tabs and the 4K, 1080p and 720p chips are the app\'s own pill buttons, centred under the photo and name, and the posters match the library grid',
            ],
        },
    ],
    '1.0.927': [
        {
            title: 'New',
            items: [
                'Cleaner cast and crew pages: tap a performer and their titles on your server come first as a poster grid with the year and picture quality under each, with 4K, 1080p and 720p chips to narrow it; the biography and facts moved to an About tab',
                'Samsung TV Plus channels: a Samsung tab in Live TV with about 260 free UK channels, its own genre chips and guide, and a Settings switch (Settings, Live TV); it relies on a community mirror of Samsung\'s lineup, so it can stop working if that goes away',
                'Channel banner in the Live TV player: changing channel shows a cable-style strip with the channel logo and number, what is on now with a progress bar and time left, and what is next',
                'Best quality for free channels (Settings, Live TV, on by default): Plex, Pluto and Samsung channels start on the highest quality they offer instead of working up to it',
                'Settings now has a Live TV tab holding the On Now, Plex, Pluto and Samsung channel switches',
                'Streamlined TV guide (Settings, Live TV): a slimmer Live TV guide with a smaller header and shorter rows, so about ten channels fit on screen instead of five',
            ],
        },
    ],
    '1.0.926': [
        {
            title: 'New',
            items: [
                'Plex free channels in Live TV: the free, ad-supported channels now sit after your own tuner in the guide and On Now, and play in the app with their ads (turn them off in Settings, Home)',
                'Genre chips above the Plex guide (Sports, Crime, Kids, Movies and more) narrow the free channels to one kind of programme; the first tab is now called Local, and free channels show their proper posters in the header',
                'Pluto TV channels: a Pluto tab in Live TV with its own genre chips, guide and Settings switch (Settings, Home); it only shows where Pluto TV is available from your connection',
                'Favourite free channels: hold OK on a free channel in the Live TV guide to star it; starred channels move to the top',
            ],
        },
        {
            title: 'Improved',
            items: [
                'Live TV guide: every free channel now loads, not just the first 60, and free channel numbers carry on after your tuner\'s instead of repeating them',
                'Live TV on TV: OK on a guide cell or On Now poster now tunes and plays, and channel up and down zap in the player',
            ],
        },
    ],
    '1.0.925': [
        {
            title: 'Improved',
            items: [
                'Theme decorations: the tinsel, lights and banner step aside while you scroll down a page, and come back at the top',
            ],
        },
        {
            title: 'Fixed',
            items: [
                'Trailer on Up: pressing Up on a scrolled-down title page goes back to the top first instead of starting the trailer',
            ],
        },
    ],
    '1.0.924': [
        {
            title: 'New',
            items: [
                'Four new seasonal themes, switched on automatically by Theme: Auto (or pick one in Settings > Appearance > Theme)',
                'Valentine\'s Day (7-14 February): ribbons of hearts instead of tinsel, drifting hearts and a HAPPY VALENTINE\'S banner',
                'Easter (Palm Sunday to Easter Monday): straw with pastel eggs nestled in it, falling blossom and a HAPPY EASTER banner',
                'Halloween (24-31 October): cobwebs on the posters, spiders crawling over the picture and dangling on threads, bats, and orange and purple lights',
                'Bonfire Night (1-6 November): fireworks, rising embers, copper and gold tinsel',
                'New Decorations setting (Settings > Appearance): Full, No moving effects (tinsel, lights and banners stay, nothing moves) or Lights only',
            ],
        },
        {
            title: 'Improved',
            items: [
                'Title pages load once instead of twice when you have more than one server (faster, and less work for the server)',
                'Cast pages: the selected credit is highlighted in your accent colour and slides right, like before',
                'Show and Season tabs spaced like the original design',
            ],
        },
    ],
    '1.0.923': [
        {
            title: 'Fixed',
            items: [
                'Holding Select on a poster: rows like Manage, Select Audio and More details now open inside the same menu instead of it vanishing and coming back',
                'Play version only shows for titles with more than one file',
                'Watch Together in a title\'s menu now opens the lobby',
                'Back could stop working on a title page after using a poster\'s menu on Home',
            ],
        },
    ],
    '1.0.922': [
        {
            title: 'New',
            items: [
                'New Year theme (Settings > Appearance > Theme): fireworks over Home and the title pages, some bursting into the new year, falling confetti, a HAPPY NEW YEAR banner, gold and silver tinsel and sparkling lights, and a midnight-blue background',
                'Theme on Auto switches to New Year from 27 December to 1 January',
            ],
        },
    ],
    '1.0.921': [
        {
            title: 'Fixes',
            items: [
                'The remote can no longer end up with nothing selected: if a screen ever drops the selection, it comes straight back (on the page, or the side menu)',
                'Devices that updated from the old web-based version free up the space its leftover files used (on a well-used install, a few hundred MB of old image cache)',
            ],
        },
    ],
    '1.0.920': [
        {
            title: 'Improvements',
            items: [
                'Press and hold a Continue Watching poster to remove it from Continue Watching (top of the list, above Add to Watchlist)',
            ],
        },
    ],
    '1.0.919': [
        {
            title: 'Fixes',
            items: [
                'On a library page the side menu moves the page across by the same amount as Home, with no gap beside the menu',
            ],
        },
    ],
    '1.0.918': [
        {
            title: 'Fixes',
            items: [
                'On a library page the side menu pushes the whole page across (title, tabs, posters and letters together), as on Home',
                'Pressing Left always reaches the side menu, even if it lost track of being open',
                'What\'s new opens as soon as the app starts instead of after Home has finished loading',
            ],
        },
    ],
    '1.0.917': [
        {
            title: 'Fixes',
            items: [
                'Opening the side menu on a library page no longer pushes the posters across and leaves a big gap',
                'A library page opened while Home is still loading no longer turns into Home\'s rows under the library\'s header',
            ],
        },
    ],
    '1.0.916': [
        {
            title: 'Fixes',
            items: [
                'Library pages show the whole library name and title count instead of cutting them off',
                'Left and Right on a library\'s Sort and Filters buttons no longer jump down the page: Left opens the side menu and Right stays put',
            ],
        },
    ],
    '1.0.915': [
        {
            title: 'Fixes',
            items: [
                'Recently Released Episodes rows on Home keep their name instead of showing as a second Recently Added row for the library',
            ],
        },
    ],
    '1.0.914': [
        {
            title: 'TV',
            items: [
                'What\'s new can be opened any time from Settings > Account',
            ],
        },
    ],
    '1.0.913': [
        {
            title: 'TV',
            items: [
                'What\'s new shows again when the app updates',
                'New setting Theme (Settings > Appearance): Auto (the default) turns the Christmas theme on from 1 to 26 December, Default never shows a theme, and Christmas keeps it on until you change it. Christmas brings falling snow, tinsel on posters, episode cards and cast photos, twinkling fairy lights round the side menu, context menus, season bar and clock, a garland along the top of every screen, and red or green page fades. Buttons keep their usual colours',
                'The Show / Season bar on title pages sits a little lower',
                "Home's posters no longer show the watched tick (library pages still do)",
                'New setting Liquid glass menu (Settings > Menu & libraries, off by default): the side menu floats over the page as see-through glass that bends the picture at its edge, with a bright rim and a glass highlight on the selected row',
            ],
        },
    ],
    '1.0.912': [
        {
            title: 'Fixes',
            items: [
                'Shows whose episodes were all added at once now show their description and year on Home instead of nothing',
                'Side menu labels are no longer cut off',
                'Trailers can be seeked, and start in the best quality available',
            ],
        },
        {
            title: 'TV',
            items: [
                'Inter is now the default font',
                'Title and episode descriptions are slightly bigger and can be selected to open the full text',
                'Episode pages show Directed by',
                'Movie title logos are bigger',
                'The Back button on More details and File Info closes the popup',
                'The "1 Season" heading above a show\'s season posters is gone',
                'The side menu uses the same grey as the context menus',
                'Home trailers stay put until you next open the app instead of reshuffling',
            ],
        },
    ],
    '1.0.911': [
        {
            title: 'Fixes',
            items: [
                'Marking something watched or unwatched takes it off Continue Watching straight away, like the Plex app',
            ],
        },
        {
            title: 'TV',
            items: [
                'New setting Plex Video Player Layout (Settings > Playback, off by default): the player looks like the Plex app',
                'New setting Plex More Context Menu (Settings > Title page, off by default): the ⋯ menu looks like the Plex app',
                'All context menus use the same softer grey background',
                'Episode file pills (resolution and codec) are off by default',
            ],
        },
    ],
    '1.0.910': [
        {
            title: 'Fixes',
            items: [
                'Daily shows (late-night and game shows) opened from Home\'s Recently Added no longer say "Couldn\'t load this"',
                'Browse no longer mixes in another library (anime in Movies) when you scroll far down, and the letter jump works again',
                'The sign-in and loading screens show the StreamPilot logo again',
            ],
        },
        {
            title: 'TV',
            items: [
                'Recommended opens straight away with the same layout as Home, with placeholders instead of a black page while it loads',
                'Pressing Up on the library tab row stays on that row',
                'Season names under the season posters are larger',
                'The 20th Century Fox logo is the gold artwork without the background',
            ],
        },
    ],
    '1.0.909': [
        {
            title: 'Libraries',
            items: [
                'With Default sort set to "Where I left it", each library now keeps its sort order after the app is closed and reopened',
            ],
        },
    ],
    '1.0.908': [
        {
            title: 'TV',
            items: [
                'Moving between episodes keeps the page where you scrolled it instead of jumping back to the top',
            ],
        },
    ],
    '1.0.907': [
        {
            title: 'TV',
            items: [
                'Cinematic intro no longer jumps when a title page opens: the picture pushes in smoothly',
                'Pictures in 16:9 rows (Trailers, episodes) load sooner as you scroll along them',
            ],
        },
    ],
    '1.0.906': [
        {
            title: 'TV',
            items: [
                'The buttons on movie, show and episode pages are 10% larger',
                'Pressing Down from the episodes always goes to the Watch button row, not the cast',
            ],
        },
    ],
    '1.0.905': [
        {
            title: 'Home',
            items: [
                'Continue Watching refreshes first when the app opens, so it is no longer out of date while the rest of Home loads',
            ],
        },
        {
            title: 'Phone',
            items: [
                'Menus on the phone are dark grey instead of black',
                'The first-time "Make Home yours" setup now has a proper phone layout',
            ],
        },
    ],
    '1.0.904': [
        {
            title: 'Home',
            items: [
                'Continue Watching updates sooner after you watch something, on the phone and on TV (including when you played it from a title page)',
                'The title pages for Home cards open faster, with their pictures ready',
            ],
        },
    ],
    '1.0.903': [
        {
            title: 'Phone',
            items: [
                'Opening a title is much faster: the cards on Home are prepared ahead, and the page no longer sits on a black screen waiting for its picture',
                'Actors open at once with their photo and name, with no black screen or spinner in between',
                'Poster corners (Square, Slightly rounded, Rounded) now match the TV on the phone',
                'Cast members without a photo show the placeholder picture',
            ],
        },
    ],
    '1.0.902': [
        {
            title: 'Phone',
            items: [
                'Downloads work on the phone: Download is in a title\'s More menu and the long-press menu, a season can be downloaded in one go, and Retry carries on from where a failed copy stopped',
                'Albums open as a track list with Play and Shuffle, and the player moves on to the next track',
                'History is in the menu, the A-Z jump lands on the letter you pick, and Recommended appears in a few seconds',
                'Watch Together opens its lobby on the phone',
            ],
        },
    ],
    '1.0.901': [
        {
            title: 'Phone',
            items: [
                'The phone app is now fully native: Home, library browsing with filters and A-Z, search, Watchlist, Playlists, History, Insights, Downloads, Live TV and Settings all open instantly from the menu',
                'Home paints your saved layout as soon as the app opens, then refreshes in the background',
                'Switch User is in the menu, and cast cards open a person page with their titles on your server',
                'Settings no longer shows the TV-only Screensaver tab, and the screensaver never runs on phones',
                'Phones and tablets can now install the app (the Leanback requirement is gone)',
            ],
        },
    ],
    '1.0.900': [
        {
            title: 'TV',
            items: [
                'A studio, network or streaming mark now sits above the title on Home and on title pages (Streaming, then Studio, then Network), found through TMDB for far more shows',
                'Settings > Display > Coloured studio / network logos keeps the marks in their own colours instead of white',
                'The server menus (Available on) list each copy with its video, audio, subtitle and file details, English first',
                'Cast & Crew now includes directors, writers and producers, as Plex does',
                'On a season or episode page the logo, ratings and description sit lower, closer to the episode row',
                'The ratings line fades in without moving the text, and leaving the app with Back now closes it cleanly',
                'The screensaver shows its picture source above the clock again, brings back Did you know? facts, and keeps the clock close to the logo',
                'The screensaver can show the city name under the weather, and crops pictures so faces stay in frame',
                'Settings: Save and Discard float at the bottom, appearance changes preview live, and focus no longer drifts',
                'Poster corners now differ clearly (Square, Slightly rounded, Rounded) and apply to episode cards too',
                'Home row order, Recently Added poster, studio logo switch, clock shift and Search in libraries now take effect',
                'Home stays still while you browse it and refreshes only on launch or a Home press; new and finished titles slide into Continue Watching and Recently Added',
            ],
        },
    ],
    '1.0.899': [
        {
            title: 'TV',
            items: [
                'The screensaver shows its artwork again (it was blank because the pictures were looked up at the wrong address)',
                'Continue Watching shows its backdrop again for the same reason',
            ],
        },
    ],
    '1.0.898': [
        {
            title: 'TV',
            items: [
                'Home loads much faster: your last Home is shown the moment the app opens while the fresh rows load, and if the pinned rows are slow to arrive the app asks again instead of leaving only Recently added',
                'The Trailers row on Home works again, with 16:9 art (TMDB\'s best picture when you have a key), the release date and where to watch (streaming service or In cinemas), and Enter plays the trailer',
                'Settings rows show their description at all times, "Trailer on Up" has its proper name, and "Episode file info" is now "Resolution and codec on episodes"',
                'Show pages are lifted so the whole season poster fits on screen, the season name is bigger and centred, and the Show tab opens faster',
            ],
        },
    ],
    '1.0.897': [
        {
            title: 'TV',
            items: [
                'Search results are grouped under Movies, TV, Actors, Music and Episodes, each with its own card shape; actors open their page, and your recent searches are kept under the keyboard',
                'Trailer preview behind movie and show pages is back, with an Up arrow to watch it full screen (or turn on "Trailer on Up" to show only the arrow)',
                'Change artwork can be moved through poster by poster, and searching no longer loses the highlight at the end of the results',
                'Tighter spacing between the details, ratings and description on Home and title pages',
            ],
        },
    ],
    '1.0.887': [
        {
            title: 'TV',
            items: [
                'Posters, episode pictures and backdrops are sharper (full HD backdrops on every TV)',
                'Opening a show or movie from Home is much quicker once you have rested on it, and Home\'s picture now melts into the title page instead of flashing',
                'The side menu stays on title pages: press Left at the start of a row to slide it in, Right to slide it away',
                'Season tabs have a new Glassy look that takes the colour of the page (Appearance, Glassy season tabs, on by default)',
                '"Heroes" rows show Plex\'s widescreen cover art',
                'A cast member without a photo, and an episode without a picture, now show a placeholder icon',
                'Watch Together: join a friend\'s room with a code from Settings',
            ],
        },
    ],
    '1.0.886': [
        {
            title: 'TV',
            items: [
                'The app is now fully native: the built-in web page is gone, so it starts and moves faster and is smaller. Your sign-in, profile, settings and watch history carry over when you update',
                'Opening a title from Home is quicker, especially the first one after launch, and title pages now fade in instead of snapping on',
                'Log out is back: open Switch User and choose Log out (it also works on an account with a single profile)',
                'A system search or a Watch Next card opened while the app is starting no longer has Home painted over it',
                'Text on the Home billboard (such as Directed by) shows properly again',
            ],
        },
    ],
    '1.0.885': [
        {
            title: 'TV',
            items: [
                'A title opened from a card no longer loses the remote after about 30 seconds, and its picture and logo are no longer repainted by the page underneath',
                'Screensaver: Up and every other button now respond, and the remote reaches it even when a page holds focus',
                'Cast names on the title page are slightly smaller, and What’s New takes the remote as soon as it opens',
                'Title page: Watch Together opens the lobby, and Play asks which version when a title has more than one file',
                'Settings: every row on every tab is now worked out natively, and Save is written natively too, so a change shows everywhere at once; clearing the portal address now sticks',
            ],
        },
        {
            title: 'Phone',
            items: [
                'More menu on a title: Watch Together opens the lobby for that title',
            ],
        },
    ],
    '1.0.884': [
        {
            title: 'TV',
            items: [
                'Native screens are now on by default for Home, titles, episodes, cast and search',
                'Season bar on shows with many seasons keeps its width, hugs the labels and stops at its last season',
                'Episode, show, movie and cast pages: Up, Down, Left and Right now move exactly as before, and the last card keeps focus at the end of a row',
                'Cast page lists one credit per row and keeps the actor photo; the title page picture now moves with the page and fades into it',
                'Opening a title no longer shows the previous picture while the new one loads',
            ],
        },
    ],
    '1.0.883': [
        {
            title: 'Phone',
            items: [
                'Native Title page: the Rate stars, the Resume playback card, the Select version list and the More menu are now drawn natively over the page instead of opening web sheets',
                'Native Title page: Watch, Start over, Watchlist, Mark watched, Rate and Trailer now act directly, with no hidden web button behind them',
                'Native Title page: starts from the poster you tapped while the rest of the page is still loading',
            ],
        },
        {
            title: 'TV',
            items: [
                'Show and movie descriptions wrap over as many lines as they need (up to eight) instead of being cut off, and end about half way across the screen',
                'Play, Resume, Start over, Shuffle and trailers now start the player straight from the app, with the same resume, version, audio and subtitle choices as before',
            ],
        },
    ],
    '1.0.882': [
        {
            title: 'Phone',
            items: [
                'Native Title page: opens straight from the poster you tapped, shows once, and keeps one colour with no second load',
                'Native Title page: the web page behind it is silent (no flashing colours or edge glow) and the page waits until the layout has settled before showing',
            ],
        },
    ],
    '1.0.881': [
        {
            title: 'Phone',
            items: [
                'Native Title page: opens once in its final colour (taken from the artwork) instead of loading twice and changing colour, with a longer, smoother fade, the backdrop no longer cut off at the top, and the title and details sitting a little lower',
                'Native Title page: rows such as Cast, Extras and Related run to the edge of the screen instead of ending in a hard line',
                'Native Home and Library: long-press a poster for the item menu (Watch, Play next, Watchlist, Mark watched, and more)',
                'Native Home and Library: the New Season premiere line shows under posters when Settings > New season badge is on',
            ],
        },
        {
            title: 'TV',
            items: [
                'Trailers row cards now use textless TMDB pictures; the clear logo stays on the billboard',
                'Trailers row no longer refreshes while you scroll it, and focus returns to the row after opening the menu and coming back',
            ],
        },
    ],
    '1.0.880': [
        {
            title: 'New',
            items: [
                'Trailers row on Home (Settings > Home > Trailers row, off by default): trailers from Plex under Continue Watching, on phone and TV. Choose TV, movies or both, hide titles already in your library, or show only upcoming releases. Trailers play inside the app',
                'TV: the Trailers row uses Plex’s 16:9 cover art, and the billboard shows the clear logo, description, Movie or TV show, release date, and whether it is in theatres or only on a streaming service (for example Only on Netflix)',
                'Trailers row: choose which Plex lists feed it (Trending, New, Upcoming Blockbusters, From Your Watchlist, Coming Soon). The row is shuffled each time you come back to Home, and long-press on a trailer now offers just Watch Trailer and Add to Watchlist',
                'Trailers row pictures come from TMDB by default: full HD backgrounds and covers with the title on. Switch to Plex-only pictures in Settings > Home > Trailer pictures. The billboard also shows the tagline, director and cast',
                'Screensaver: new Trailers source. Press Down on a trailer slide to play it',
                'Removed the shadow behind the Watched pill on the TV billboard',
                'Phone: poster rows on the native Home show titles under the posters again',
            ],
        },
    ],
    '1.0.879': [
        {
            title: 'Phone',
            items: [
                'Native phone screens (beta) now cover TV show, season and episode pages: episode list, season and episode pickers, start over, and swipe left or right on an episode to go to the next or previous one',
                'Native phone Settings (beta): all tabs, switches, option rows, the library order list and the Portal URL box, with the same Save and Discard bar',
                'Media Info on episode pages no longer cuts off its first row',
            ],
        },
    ],
    '1.0.878': [
        {
            title: 'Fixes',
            items: [
                'Episode and season pages no longer draw the title over the season tabs on lower-density screens (Fire TV Stick)',
                'Episodes and cast no longer skip one on a single Left / Right press with some remotes',
                'Opening a movie or show no longer flashes a flat dark screen before the picture appears: the Home picture stays up and the title page fades in over it',
                'New setting, Home: Plex-style navigation. Moves around the rows like the official Plex app: the poster you are on stays at the left edge while the row slides, and Up and Down take you to the poster each row was last on (the first one on a row you have not visited). Off by default',
                'The text on the left of Home and title-page pictures reads more clearly: the left-hand fade is slightly stronger where bright artwork ran under the words',
                'Backing out of a title no longer blinks to an empty screen before Home fades back in: the picture stays up until Home takes over',
                'Home no longer stays pushed to the right (as if the side menu were open) when the side menu is not on screen',
                'Going Back to Home from a title page no longer bounces around or lands on the wrong poster: the Watchlist and On Now rows stay put while you are away, so nothing shifts under the remembered spot',
                'Rewind and fast forward no longer race ahead from a single press on remotes that report presses slowly',
                'Home no longer blinks and jumps back to the first poster when the rows finish loading while you are moving along them',
                'Search: Clear history no longer leaves an "a" in the search box',
                'Long File info is no longer cut off at the bottom; Up and Down scroll it',
                'Larger profile pictures on Who’s watching, with a ring on the chosen one',
                'Playlists no longer all show the watched tick',
                'Backgrounds on Home and title pages no longer smear into streaks at the right-hand edge',
                'The text over Home and title-page pictures has a shadow in the picture’s own colour instead of black, so bright backdrops no longer look smudged',
                'Live TV guide: the details at the top and the time bar stay put while you scroll down the channels, and the selected channel stays near the middle',
                'Collections are ordered by their Plex sort title',
                'Choosing the subtitle option that is already on no longer restarts the video',
                'Changing subtitles, audio or quality on a server stream no longer jumps to the wrong time (or saves the wrong resume point)',
                'What’s New now always has the remote when it opens, even while Home is still loading',
                'The sign-in screen has its moving poster wall back, with larger text and a centred profile picker whose pictures and names are no longer cut off',
                'The screensaver now starts on any page after the set idle time, not only on Home',
                'Screensaver: the soft shading behind the clock, Did you know? and the weather is back, and Settings → Screensaver → Shading (Light, Medium, Dark) works again',
                'Library pages: a tall title no longer runs up into the library name and tabs, and the library name now lines up with the tabs',
                'Pop-up boxes (Resume, Exit and others) are a little smaller, with slimmer buttons',
                'New look for short messages such as Settings saved: the app’s own style, with a tick (or a red mark when something goes wrong)',
            ],
        },
        {
            title: 'New options',
            items: [
                'Continue Watching and Recently Added: choose the series poster or the season poster',
                'Libraries open on: where you left it, Recommended or Browse; and a default sort for Browse',
                'Search in: choose which libraries search looks in',
                'Delete in menus: turn it off so a title cannot be deleted by accident',
                'Player info chips: hide Direct Play, resolution, codecs and the buffered time on the player',
                'Who’s on screen: Off, Automatically on pause, or a Button on pause',
                'Voice search key on the search keyboard',
                'Subtitles button (CC) on the player controls, next to Settings: one press opens the subtitle list',
                'Home: the ratings row (Rotten Tomatoes, IMDb, TMDB) now shows under the date line, the same as on title pages',
            ],
        },
    ],
    '1.0.877': [
        {
            title: 'Fixes',
            items: [
                'TV screens are now always drawn natively: the Native Home (BETA) switch is gone, and TVs that had it saved as off are switched over',
                'Fixed slower TV sticks and boxes sometimes starting in the phone layout (very small pages, no side menu, remote not working), especially on the first start after installing',
            ],
        },
    ],
    '1.0.876': [
        {
            title: 'Fixes',
            items: [
                'Settings → Logs now records why a TV shows the plain Settings page instead of the native one, to help track down display problems on some devices',
            ],
        },
    ],
    '1.0.875': [
        {
            title: 'Fixes',
            items: [
                'Fixed oversized Settings rows, dialogs and other screens running off the edge on devices with an older Android System WebView (such as some NVIDIA Shields)',
                'Settings → Logs now shows the Android System WebView version under This device',
            ],
        },
    ],
    '1.0.874': [
        {
            title: 'Under the hood',
            items: [
                'Leaner app build: unused library code is now stripped out of the Play Store version',
            ],
        },
    ],
    '1.0.872': [
        {
            title: 'Audio enhancements',
            items: [
                'New Boost dialog and Normalize loudness switches in Settings → Playback, the same Plex server features as the official apps',
                'Boost dialog brings speech forward; Normalize loudness evens out very loud scenes (needs the server to have analysed the title, Plex Pass)',
                'The server does the work, so the stream goes through Plex rather than Direct Play while either is on; the audio is copied when the server can and re-encoded when it has to',
                'A pill in the player shows "Dialog boost" and/or "Normalized" while the server is applying them',
            ],
        },
        {
            title: 'Music',
            items: [
                'New live Now Playing widget at the top right of every page while music plays: album art, title, artist, progress, Pause and Next',
                'Music keeps playing as you browse the app; press Up from the top of a page to reach the widget',
                'Album and artist pages have a stronger fade over the backdrop so the text is easier to read',
                'Music library page: album rows are square again and no longer overlap the title details above them',
                'Up from any poster on the top row jumps straight to the Now Playing widget while music plays',
                'Music no longer appears in Continue Watching',
                'Less lag while music plays: the widget updates once a second instead of on every playback tick',
                'Now Playing widget shows the time played and the time left on the track',
                'Search (TV): the search icon is no longer clipped, and result titles, years and resolutions are a little larger',
                'Much less lag with the Now Playing widget up: it no longer redraws the whole screen or rescans the page every second, and title pages scroll normally with it showing',
                'Title pages with music playing: Up now walks back through the page (extras, cast, buttons) before reaching the Now Playing widget, which is always the last stop going Up',
                'Title pages with music playing no longer break when scrolling (the page stayed scroll-locked by the minimized player); the widget scrolls away with the page, Up from Play reaches it, Down goes back to Play',
                'Music no longer shows watched ticks, "Watched" labels or progress bars on artists, albums and tracks',
                'Artist pages show a Known For list of the artist’s 10 most popular tracks above the albums (the same song on several albums is listed once); select one to play it',
                'Artist and album pages keep the description to a few lines instead of a wall of text',
                'Track lists on album and artist pages: each track is its own rounded, outlined dark-grey card with larger text',
                'Artist, album and track pages use a dark grey page instead of near-black',
                'Starting playback: the loading spinner before the player opens is now the same size and colour as the player’s own, so it no longer jumps from a tiny grey spinner to a big one',
                'Album and artist pages: tighter spacing between the artist, title, details and description, with a dot between the date and track count',
                'Genre pills are colour-coded, each genre with its own colour',
                'Music player: the album now comes in a CD jewel case that swings open, with the booklet in the lid and the disc spinning in the tray while it plays (it winds down when you pause)',
                'The CD is printed with the artist’s picture (the cover stays in the case lid)',
                'Music playback no longer shows the Up Next card near the end of a track; it just moves on to the next song',
                'Lyrics: songs with Plex lyrics show them in time with the music under the CD (switch them off in the player’s Settings)',
                'Radio: a new Radio button on artist, album and track pages plays a mix of that artist’s best songs and similar artists (Plex’s sonic analysis)',
                'Vinyl: pick Player → Vinyl in the music player’s Settings for a turntable, with the record sliding out of its sleeve and the tonearm swinging in',
                'Beat pulse: soft rings pulse around the spinning disc while music plays (switch off in the player’s Settings)',
                'Crossfade: fade songs into each other over 3 or 6 seconds (music player Settings)',
                'Album pages: Disc 1 / Disc 2 headings on multi-disc albums, play counts on tracks, and a heart beside each track to love it in Plex',
                'Music playback no longer shows the "Audio only" message',
                'Artist pages: born date and age (or when a band formed) with the place, active since, and the artist’s styles and moods as tags (birth and formed dates from MusicBrainz)',
                'Search: music now has its own rows (Artists, Albums and Songs) with square artwork; picking a song plays it',
                'Search: Up and Down between result rows are much quicker, Episodes now sit near the bottom, and the focus border matches Home (also on title-page rows)',
                'Search: People are round photos like the cast on title pages, with the usual placeholder when there is no photo',
                'Home: rows no longer flash when the app refreshes them in the background (only the posters that changed update, and keep their old picture until the new one is ready)',
                'Music player: the track number under the artist, and the file’s quality in a pill under the seek bar (for example FLAC 24-bit / 96 kHz · Hi-Res)',
                'Music player: a heart beside Next loves the playing song in Plex',
                'Music player: the open sleeve shows another of the album’s pictures when Plex has one',
                'Artist and album pages: album anniversaries, for example "Camino Palmero turned 25 on July 10"',
                'Gapless music: the next song is lined up in the player before the current one ends, so albums play straight through with no gap',
                'Fixed: songs could skip to the next track up to two minutes before they finished',
                'Native TV pages are now on by default (Settings → Playback diagnostics to turn off)',
            ],
        },
        {
            title: 'Fixes',
            items: [
                'Manage: the clear logo now replaces the title in the header, the first available picture is focused when it opens or you switch tabs, and a picture that would not load falls back to the original file',
                'Screensaver: the bottom-left clock no longer wraps onto two lines',
                'Library Browse: the focus border is now the same thickness as on Home',
                'New Settings → Playback switch, Skip the resume box (off by default): carries straight on from where you left off',
                'Title pages: cast and actor names, and their character names, are larger on the TV',
                'Search: movie and episode results show their resolution (for example 4K or 1080p) so you can pick the right copy',
                'Settings (TV): Down now walks the tab list instead of jumping into the first setting; Right enters the page',
                'Title pages: the backdrop comes back after you back out of a movie',
                'Resume, Select version and the other player dialogs are a bit bigger on the TV, with the logo centred',
                'Home: coming back out of the sidebar keeps checking that a poster has the remote, so focus is not left on nothing on slower TVs',
            ],
        },
    ],
    '1.0.871': [
        {
            title: 'Manage',
            items: [
                'Change artwork, Edit metadata, Fix match and Play history have a new, cleaner look: rounded panels, pill tabs, tidier artwork tiles and a Save bar that stays in view',
                'On the TV they now fill the screen instead of a small box',
                'On phones they slide up from the bottom as a sheet',
                'Fixed phones getting stuck after opening Manage, where touching it opened other titles or menus behind it and the menu could not be closed',
                'Fixed the TV menu giving the remote back to the rows while a dialog opened from it was showing',
            ],
        },
    ],
    '1.0.870': [
        {
            title: 'Dialogs and screensaver',
            items: [
                'On the TV, Resume, Select version, Mark season watched and Watch Together are now drawn natively, so they open instantly',
                'On the TV, the screensaver (slideshow, pan and zoom, gallery, spotlight, poster wall and clock) is now drawn natively, so it runs smoothly and wakes straight away',
            ],
        },
    ],
    '1.0.869': [
        {
            title: 'Dialogs',
            items: [
                'On the TV, the "Exit StreamPilot?" and "Still watching?" boxes are now drawn natively, so they open instantly and respond straight away',
            ],
        },
    ],
    '1.0.868': [
        {
            title: 'Sign-in and profiles',
            items: [
                'On the TV, the sign-in screen, the link code and "Who’s watching?" (including the PIN pad) are now drawn natively, so they open instantly and respond straight away',
                'On phones, the sign-in screen now sits higher up the page instead of at the bottom',
            ],
        },
    ],
    '1.0.867': [
        {
            title: 'Loading screen',
            items: [
                'The loading screen when the app starts is now drawn natively, so it appears at once and its animation stays smooth while the app loads',
            ],
        },
        {
            title: 'Directors',
            items: [
                'The Home banner and the title page now show "Directed by" the director name (the banner shows it on a line above the cast, the title page next to Top Cast)',
            ],
        },
    ],
    '1.0.863': [
        {
            title: 'Screensaver',
            items: [
                'Saving Settings now shows a "Settings saved" message',
                'Screensaver weather: type your city in Settings if the automatic place is wrong',
                'Screensaver: the Clock style can now sit in the top left, top right or bottom right, and the weather sits beside it when both are in the same bottom corner (left of a right clock, right of a left clock)',
                'Screensaver weather has a position setting: bottom right or bottom left',
                'New Weather option for the TV screensaver: shows the weather where you are in the bottom right, found from your internet connection',
                'Five looks to choose from in Settings > Screensaver > Weather: Minimal, Glass card, Round badge, Big temperature and a 3-day forecast',
                'Temperature unit can be Auto, Celsius or Fahrenheit',
            ],
        },
    ],
    '1.0.861': [
        {
            title: 'Title pages',
            items: [
                'Fixed a harmless "Preferences.then() is not implemented" error that appeared in Logs on every launch',
                'Phone: this What\'s New list is much smaller so more of it fits on screen, and its Continue button is a black round button like the rest of the app',
                'Logs tab: server error pages are shown as plain text, and Save and Discard are hidden on that tab',
                'New Logs tab in Settings (phone and TV): what each Home load received, failed server requests and errors, with Copy and Clear, for easier troubleshooting',
                'Phone: Settings tabs are centred and round like the TV ones, and Save now comes before Discard',
                'Phone: Settings rows, switches and tabs are smaller, and the item menu text is smaller',
                'Phone: the Change artwork, Edit and Match screens no longer run under the status bar',
                'Phone: Continue Watching waits longer for a slow server before giving up',
                'Watch Together: your own profile picture now shows in the room list',
                'Settings: Save and Discard are now matching round buttons, white when highlighted',
                'Settings has a new layout: sections on the left, settings on the right, descriptions show when a row is highlighted',
                'Watch Together: the button now asks whether to host a party or join one, so you no longer need Settings to join',
                'The description now shows up to five lines instead of three',
                'New "More details" entry in the item menu shows the full description',
                'File Info now sits at the bottom of the item menu',
                'Settings now shows the screen and drawing resolution under the app version, so you can check whether the interface is rendering in 4K',
                'Seeking forward to the very end of a film or episode now finishes it (and moves on to the next episode) instead of leaving the player stuck on the last second',
                'Browse: the watched marker on posters is much smaller, and Back from deep in a library now scrolls to the top and the tabs instead of seeming to do nothing',
                'New app font: Circular Std, the typeface Plex itself uses (Settings > App font)',
                'The app gold is now Plex yellow (#F7C600) everywhere: buttons, highlights, focus rings and progress bars',
            ],
        },
    ],
    '1.0.845': [
        {
            title: 'Home',
            items: [
                'A backdrop that fails to load now shows a plain black background instead of the picture from the title before',
                'Behind the scenes: failures that used to be silently ignored are now logged, held scrubbing skips out-of-date preview frames, and the app no longer allows Android to back up its data',
            ],
        },
        {
            title: 'Video player',
            items: [
                'Scrubbing now shows a strip of frames either side of the preview, so you can see what is coming up (when your server has video preview thumbnails)',
                'New Settings option: Chapters (on by default) shows or hides the Chapters button, chapter name and chapter marks on the player controls',
            ],
        },
        {
            title: 'Title page',
            items: [
                'New option in Settings > Title page (TV): Cinematic title pages (off by default). The picture drifts in slowly and the logo and text fade up when a title opens',
            ],
        },
        {
            title: 'Phone app',
            items: [
                'Tapping an episode in a show now opens that episode’s page (with its details and Watch button) instead of starting it straight away, like the Plex app',
            ],
        },
        {
            title: 'Did you know?',
            items: [
                'The Did you know box now hides itself when there is nothing to show instead of saying there is no trivia',
                'Many more facts from more sources: TVmaze (cast roles, air dates, alternative names, guest stars for the episode you are on) and Wikidata (filming locations, source material, composers, awards), plus facts from your own library (directors, writers, guest stars, runtime, air date)',
            ],
        },
        {
            title: 'Manage',
            items: [
                'New Manage option on the ... menu for the server owner (phone and TV): edit metadata (title, summary, release date and more), change posters, backgrounds and logos, fix a wrong match, analyze, refresh and see play history',
            ],
        },
    ],
    '1.0.835': [
        {
            title: 'Home',
            items: [
                'Continue Watching now shows a poster you changed in Plex (it was holding on to the old one while Recently Added updated)',
                'Recently added and Continue Watching now update in place within about half a minute of a change on your server, and a changed cover or poster is picked up too (the check now notices artwork changes, runs every 30 seconds instead of 90, and reacts faster)',
            ],
        },
        {
            title: 'Menus',
            items: [
                'The title in the ... menu is now centred (when there is no logo)',
            ],
        },
        {
            title: 'Watched status',
            items: [
                'Marking an episode or title unwatched now clears its resume point too: the Resume button, progress bar and Start over entry go away',
            ],
        },
        {
            title: 'Title page',
            items: [
                'The title page now stays in view beside the ... menu (the episode cards, text and buttons used to disappear while it was open)',
            ],
        },
        {
            title: 'Video player',
            items: [
                'New Chapters button next to Settings on the player controls, and the current chapter name shows above the seek bar (clear of the other info)',
                'Phones and tablets get 10 second back / forward buttons beside play / pause',
                'The seek bar marks where each chapter starts, and scrubbing shows the chapter name above the preview',
                'Seeking with the remote now shows the preview thumbnail too',
                'The Chapters list opens on the chapter you are in (the tick was stuck on Chapter 1) and shows a frame for each chapter when your server has video preview thumbnails',
            ],
        },
    ],
    '1.0.833': [
        {
            title: 'Title page',
            items: [
                'New option in Settings > Title page > Button names (off by default): the icon buttons next to Watch open up to show what they do (Mark as watched, Watch Together, File Info...) when you move onto them',
            ],
        },
    ],
    '1.0.832': [
        {
            title: 'Phone app',
            items: [
                'The side menu no longer shows the More entry',
            ],
        },
    ],
    '1.0.831': [
        {
            title: 'Home and library pages',
            items: [
                'The last row now moves up into the same place as every other row, instead of stopping short with the row above it still showing',
            ],
        },
    ],
    '1.0.830': [
        {
            title: 'Leaving the app',
            items: [
                'Back on Home opens the side menu, and Back again asks "Exit StreamPilot?" with Cancel selected, so you can close the app from the remote without quitting by accident',
            ],
        },
        {
            title: 'Scan your libraries (server admins)',
            items: [
                'A new ⋯ button next to Recommended / Browse / Collections on a library page lets you scan the library for new files or refresh all of its metadata',
                'Hold OK (or press Menu) on a library in the side menu for the same options',
                'A message confirms the scan has started, and pressing it again while a scan is running is ignored',
            ],
        },
    ],
    '1.0.829': [
        {
            title: 'Home and title pages',
            items: [
                'The description is a little narrower, and the fade now sits only behind the text (which has a soft shadow): the rest of the picture shows in its full colour and contrast, no longer washed out',
                'Pictures moved right to keep faces clear of the text no longer show a hard line where they begin: their edge blends into the background',
                'Pictures with plain sky above the people are no longer raised so far that heads get cut off at the top',
                'The fade now matches the picture\'s own colour instead of always going dark: a yellow picture fades into yellow, a blue one into blue',
                'Rows that two servers share (a collection with the same name on both) now always show your copy of a title, with your artwork, instead of sometimes picking the other server\'s copy at random',
                'Opening a title from Search no longer leaves the search results and keyboard drawn over the title page, and Back puts you straight back on the results with the remote working',
                'Movie and show overviews show up to three lines (like Home), so a long one no longer pushes the seasons off the bottom of the screen',
            ],
        },
    ],
    '1.0.828': [
        {
            title: 'Navigation',
            items: [
                'When the side menu opens, each name now stays put next to its icon instead of sliding away from it',
            ],
        },
    ],
    '1.0.827': [
        {
            title: 'Show pages',
            items: [
                'Season posters are a little bigger, and the "Seasons" heading above them is larger and easier to read',
            ],
        },
    ],
    '1.0.826': [
        {
            title: 'Menus',
            items: [
                'Long-press menu text is a little smaller again (about 10% under the original size)',
            ],
        },
    ],
    '1.0.825': [
        {
            title: 'Menus',
            items: [
                'Long-press menus use slightly smaller text (about 5%), so more fits without feeling cramped',
            ],
        },
    ],
    '1.0.824': [
        {
            title: 'Episode pages',
            items: [
                'Moving left and right along the episodes no longer jumps the highlight up to "Show" in the season bar when the next episode has different artwork',
            ],
        },
    ],
    '1.0.823': [
        {
            title: 'Player',
            items: [
                'When your server stops playback (for example "stop playback paused for X minutes", or an admin pressing Stop), the player now stops and shows the server\'s message, like the official Plex apps',
                'Next episode (the player\'s skip button, Skip Credits or autoplay) goes straight to the next episode on a black loading screen, instead of flashing the episode list in between',
                'The whole player now uses your app font (clock, times, badges, menus, Skip intro, cast), and the cast photos’ focus ring uses your focus ring colour and thickness',
                'The player clock matches Home: same place, size and pill, and it follows your 24-hour clock setting',
                'Skip intro / Skip credits moves up with the controls when the cast strip is open, instead of covering the cast',
                'The Resume and Still watching boxes always take the remote when they open, so the buttons can be pressed and nothing moves behind them',
                'New title block in the player: logo, an accent S1 · E2 tag with the episode name, then runtime and date, all lined up on the left in your app font over a soft corner fade, so it stays readable on bright scenes',
            ],
        },
        {
            title: 'Clear logos',
            items: [
                'Logos on Home, title pages and the long-press menu are drawn at their exact on-screen size, so their edges are smooth instead of jagged',
                'The same for network, studio and streaming service logos (Paramount+, Universal, Marvel...) on Home and title pages',
            ],
        },
        {
            title: 'Title pages',
            items: [
                'Opening a movie or show lands on Watch / Resume again, even if you last left that page on a season or cast card',
                'Episode cards are no longer cut off at the bottom',
                'The info row (rating, date, runtime, age rating, episode count) no longer squashes its last item',
                'Descriptions are the same size as on Home, and summaries with blank lines in them no longer show a gap mid-text',
                'A little more space between the posters and their titles in the related rows',
                'Switching season with the season bar goes straight to the new season: no flick back to "Show" and no blank loading page in between',
                'Cast on episode and season pages, and the cast strip in the player (press Down), are now the same size and spacing as on movie pages',
            ],
        },
        {
            title: 'Appearance',
            items: [
                'Roboto is now the default app font. Switzer, the previous default, is still in Settings → App font',
                'Cast profile pages: the name is centered under the photo, the bio uses the same text size as Home, and opening "More" no longer draws a white box around it',
            ],
        },
    ],
    '1.0.821': [
        {
            title: 'Clear logos',
            items: [
                'Title logos are sharp again on Home, title pages, menus and the player: large logos are now shrunk smoothly instead of coming out jagged or blocky',
            ],
        },
    ],
    '1.0.820': [
        {
            title: 'Settings',
            items: [
                'Settings are regrouped so related options sit together, each tab split into headed sections: Home (Continue Watching, Rows on Home), Menu & libraries (side menu, order, Home libraries), Playback (Player, Quality, Up next, Picture), Audio & Subtitles, Title pages (theme music, trailer preview, ratings), Appearance (colour and text, posters and rows, clock and dates, sound and performance), Screensaver and Account',
                'Nothing was removed or reset: every setting keeps its value, it has just moved to where you would look for it',
            ],
        },
    ],
    '1.0.819': [
        {
            title: 'Fixes',
            items: [
                'Settings → Coloured fade now covers Home too: with it off, Home fades into black like title pages instead of a colour taken from the artwork',
            ],
        },
    ],
    '1.0.818': [
        {
            title: 'Fixes',
            items: [
                'Changing settings on the Display tab (font, colours, corners) no longer blanks the screen',
            ],
        },
    ],
    '1.0.817': [
        {
            title: 'Title pages',
            items: [
                'Movie, show, season and episode pages now fade like Home, into a colour taken from the artwork',
                'Turn it off in Settings (Coloured fade on title pages) to fade into black instead',
            ],
        },
    ],
    '1.0.816': [
        {
            title: 'Home',
            items: [
                'Back from a title keeps Home exactly as it was: same rows, same order, focus on the poster you opened',
                'Shuffled rows and Because you watched rows only change when you pick Home in the menu',
            ],
        },
    ],
    '1.0.815': [
        {
            title: 'Fixes',
            items: [
                'Title logos no longer show twice, slightly offset',
                'Back to Home lands on the poster you opened, scrolled into view, with its own backdrop and title',
                'Opening a title no longer moves focus onto the hidden Home posters behind it',
            ],
        },
    ],
    '1.0.814': [
        {
            title: 'Home',
            items: [
                'Going Back from a show or episode page always puts focus back on the poster you came from',
            ],
        },
    ],
    '1.0.813': [
        {
            title: 'Season tabs',
            items: [
                'Up from any episode now goes straight to the season you are in on the top bar, instead of losing focus',
            ],
        },
    ],
    '1.0.812': [
        {
            title: 'Fixes',
            items: [
                'Going Back to Home and straight into another title no longer leaves the Home rows showing behind the title page',
            ],
        },
    ],
    '1.0.811': [
        {
            title: 'Show, season and episode pages',
            items: [
                'Up and Down between the episodes, Watch and the cast now move straight away, like on movie pages',
                'Up from an episode to the season tabs works first time',
            ],
        },
    ],
    '1.0.810': [
        {
            title: 'Smoother title pages',
            items: [
                'The big background picture now moves exactly with the page instead of trailing it while you scroll',
                'Handing the remote between the page and the cast / related rows no longer stalls the screen for a moment',
                'The old highlight no longer lingers on the row you just left',
                'The tick on watched related titles is visible again',
            ],
        },
    ],
    '1.0.809': [
        {
            title: 'Cast',
            items: [
                'Cast role names under the actor are no longer cut off at the bottom',
            ],
        },
    ],
    '1.0.808': [
        {
            title: 'Title page',
            items: [
                'Only one highlight at a time when moving up and down between rows (the old one lingered)',
                'Cast role lines are no longer cut off at the bottom',
            ],
        },
    ],
    '1.0.807': [
        {
            title: 'Smoother scrolling',
            items: [
                'Fixed the small backwards jerk at the start of each scroll on title pages',
            ],
        },
    ],
    '1.0.806': [
        {
            title: 'Faster title pages',
            items: [
                'Moving up and down between Resume, cast and related is now instant, with no lag before the highlight follows you',
                'Pressing Up on Resume no longer flashes',
            ],
        },
    ],
    '1.0.805': [
        {
            title: 'Title page fixes',
            items: [
                'The watched tick on related titles is back to a sensible size',
                'Less flicker on the cast photos and the Resume button',
                'The page no longer jumps to the top before landing on Related',
            ],
        },
    ],
    '1.0.804': [
        {
            title: 'Smoother scrolling',
            items: [
                'Moving up and down on title and actor pages now glides instead of snapping',
            ],
        },
    ],
    '1.0.803': [
        {
            title: 'Watched',
            items: [
                'Marking an episode watched or unwatched no longer says something went wrong when you have two servers',
            ],
        },
    ],
    '1.0.802': [
        {
            title: 'Browse A-Z',
            items: [
                'Picking a letter now lands on the first title of that letter (it could open on the letter before)',
                'Pressing Up on "All" in the A-Z bar stays put instead of jumping to the tabs',
            ],
        },
    ],
    '1.0.801': [
        {
            title: 'Library',
            items: [
                'The sort and Filters buttons are now native too, and move in step with the library header as you scroll',
                'Collection and Studio pages now use the smooth native poster grid',
                'More space between posters, and the focus outline stays inside the poster so it no longer clashes with its neighbour',
            ],
        },
    ],
    '1.0.800': [
        {
            title: 'Filters menu',
            items: [
                'Filters menu is wider so nothing is cut off, unset filters simply say "All", and there is a gap before each arrow',
            ],
        },
    ],
    '1.0.799': [
        {
            title: 'Fixes',
            items: [
                'The library Filters menu shows each filter and its current value separately again (Sort by … Title)',
            ],
        },
    ],
    '1.0.798': [
        {
            title: 'Library header',
            items: [
                'The library title and tabs (Recommended, Browse, Collections, Studios) are now native, and move in step with the poster grid as you scroll',
            ],
        },
    ],
    '1.0.797': [
        {
            title: 'Watchlist',
            items: [
                'Your Watchlist is now native: the poster grid scrolls smoothly, and coming back from a title returns instantly without reloading',
            ],
        },
    ],
    '1.0.796': [
        {
            title: 'Side menu',
            items: [
                'The side menu and the clock are now native: the menu opens and moves instantly, with the same look as before',
            ],
        },
    ],
    '1.0.795': [
        {
            title: 'Backdrops',
            items: [
                'Fire TV Stick and other low-memory devices now get the same full-colour backdrops as everything else (smooth fades, no banding)',
            ],
        },
    ],
    '1.0.793': [
        {
            title: 'Search',
            items: [
                'Search is now native: the on-screen keyboard and the results rows are drawn natively, so typing and moving about are much smoother',
                'A leftover search (one you picked from history) is cleared the moment you press a key, so you start fresh',
            ],
        },
    ],
    '1.0.792': [
        {
            title: 'Backdrops',
            items: [
                'Faces that would sit under the description text now slide right so they are clear of it',
            ],
        },
    ],
    '1.0.791': [
        {
            title: 'Backdrops',
            items: [
                'Pictures only lift or slide sideways when there is a lot of empty room at the top or right - everything else stays put',
            ],
        },
    ],
    '1.0.790': [
        {
            title: 'Backdrops',
            items: [
                'Backdrop fades now use the dominant colour of the picture (a white poster fades grey, a blue one blue) - no more muddy brown',
                'Pictures with a group of people and empty space on the right slide further right so everyone is in view',
            ],
        },
    ],
    '1.0.788': [
        {
            title: 'Backdrops',
            items: [
                'Artwork with black bars along its edges is cropped, so no hard line shows at the top or sides',
                'Where a picture starts part-way across the screen, its edge is now blended in with no visible line',
            ],
        },
    ],
    '1.0.787': [
        {
            title: 'Backdrops',
            items: [
                'Home and library backdrops now fade out over a much longer, softer distance, with no hard edge where the picture starts',
            ],
        },
    ],
    '1.0.786': [
        {
            title: 'Backdrops',
            items: [
                'Home backdrop fades now take their colour from the picture itself (no more brown fade over a blue or red image)',
                'Faces and the main action are kept in view, no longer clipped at the right edge',
            ],
        },
    ],
    '1.0.785': [
        {
            title: 'Settings',
            items: [
                'The Settings screen is now drawn natively, so moving through tabs and long lists is smoother. Every setting works as before: switches, pickers, reorder arrows, library hearts, text fields and Save / Discard',
                'Pickers open on the value that is on now',
            ],
        },
    ],
    '1.0.784': [
        {
            title: 'Episode pages',
            items: [
                'The episode title, details line, ratings and description are now drawn natively, so they swap cleanly (no ghosting) as you move between episodes',
            ],
        },
    ],
    '1.0.783': [
        {
            title: 'Episode rows',
            items: [
                'The highlight border around an episode card no longer flickers when you move between episodes',
            ],
        },
    ],
    '1.0.782': [
        {
            title: 'Smoother details pages',
            items: [
                'The buttons, text, cast rows and season bar now move with the page while you scroll, so details pages no longer flicker',
                'Switching backdrops is lighter on memory, especially on Fire TV sticks',
            ],
        },
    ],
    '1.0.781': [
        {
            title: 'Backdrops',
            items: [
                'Backdrops are now full 1080p at quality 95 everywhere, Fire TV included, and a cut-off picture is downloaded again instead of showing coloured lines',
            ],
        },
    ],
    '1.0.780': [
        {
            title: 'Android TV test',
            items: [
                'Native season bar on episode and season pages (Show, Season 1, Season 2 ...)',
            ],
        },
    ],
    '1.0.779': [
        {
            title: 'Android TV test',
            items: [
                'Native details buttons: Play / Resume, restart, watched, watch together, info and more are drawn natively on movie, show and episode pages',
            ],
        },
    ],
    '1.0.778': [
        {
            title: 'Android TV test',
            items: [
                'Native Home billboard: the age rating icon and the studio, network and streaming logos are back, and tall billboards are no longer cut off',
                'Native movie and show pages: the logo, date / runtime chips, rating pills and synopsis are drawn natively',
            ],
        },
    ],
    '1.0.777': [
        {
            title: 'Android TV test',
            items: [
                'Native Home: the billboard (logo, episode line, synopsis, cast) is now drawn natively, following the focused poster and the sidebar',
            ],
        },
    ],
    '1.0.776': [
        {
            title: 'Android TV test',
            items: [
                'Hide spoilers: the blurred episode stills are now smooth instead of pixelated',
                'Hide spoilers now also hides an episode you have only part watched, until you finish it',
            ],
        },
    ],
    '1.0.775': [
        {
            title: 'Android TV test',
            items: [
                'Hide spoilers now works in Native Home: unwatched episode stills are blurred on the episode rail and on Home, and the rail stays native',
            ],
        },
    ],
    '1.0.774': [
        {
            title: 'Android TV test',
            items: [
                'Native Home now follows your Display settings: poster corners, row marker, text size and the View more card (Backdrop, Mosaic, Deck, Minimal)',
                'Settings always opens on the Home tab, so the remote never starts on a stray row',
            ],
        },
    ],
    '1.0.773': [
        {
            title: 'Android TV test',
            items: [
                'The clear logo no longer shows a white box behind it when a show or movie page opens',
                'The native episode rail now hides while a video is playing',
            ],
        },
    ],
    '1.0.772': [
        {
            title: 'Android TV test',
            items: [
                'Very bright posters (like Lady) now give a calmer, toned down Home backdrop',
                'The Native Home switch in Settings is now marked BETA',
                'Episode pages: the fade now carries on under the cast photos',
            ],
        },
    ],
    '1.0.771': [
        {
            title: 'Android TV test',
            items: [
                'Changing the app font now previews live on the page text while you are in Settings',
            ],
        },
    ],
    '1.0.770': [
        {
            title: 'Android TV test',
            items: [
                'New Native Home (test) switch in Settings, Display: draws Home with native TV graphics for smoother left and right. Off by default',
                'Native Home also draws the Recommended page of each library, the backdrop on movie, show and episode pages, and the season episode rail',
                'Native Home also draws the Browse grid of each library, with the same scrolling, A to Z bar and filters',
                'Native Home also draws the Collections tab, and the cast, guest star and related rails on movie and show pages',
                'Thick focus rings on Browse and the rails now stay inside the gap between posters instead of covering the next title',
                'Movie and show pages: the backdrop now scrolls and fades into the page colour all the way down, with the fade drawn natively so it no longer flickers while scrolling',
                'Episode pages: the episode rail now always appears and takes focus on the episode you are up to when the page opens',
                'Episode rail: focus no longer drops while scrolling quickly, and the focus ring stays put when you select an episode instead of flashing',
                "The What's New window now takes the remote straight away on launch, instead of the Home rows moving behind it",
                'Stepping through episodes no longer blinks the title and details: the text swaps at once instead of fading in from nothing',
                'Episode and cast rails: the focus ring no longer drops out and returns a moment after you land on a card',
                'Studios tab: the network and studio tiles now draw natively, so scrolling them is smoother, and Back lands on the tile you opened',
                'Title menus (hold Select on a poster, or the ⋯ button) now open natively, so they appear instantly and scroll smoothly',
                'Home and library backdrops now find the people in the picture and slide them into view instead of leaving them behind the text',
                'The app font setting now applies to the native rows, menus, Studios and cast / episode rails too, not just the page text',
                'Native posters follow your Settings: accent colour and focus ring thickness',
            ],
        },
    ],
    '1.0.768': [
        {
            title: 'Fire TV',
            items: [
                'Smoother Home on Fire TV sticks: the Home picture and its shading are now drawn as one layer instead of two',
                'Pressing left and right does less work on a Fire TV: remembering your spot and fetching title details now wait until you pause',
            ],
        },
    ],
    '1.0.767': [
        {
            title: 'Sound on TV',
            items: [
                'With Passthrough on, films now play untunneled on TV (like Kodi) so the remote volume keeps working on a Shield',
            ],
        },
    ],
    '1.0.766': [
        {
            title: 'Home rows',
            items: [
                'A title no longer shows twice in the same row (for example a movie on two servers)',
            ],
        },
    ],
    '1.0.765': [
        {
            title: 'Home rows',
            items: [
                'The loading placeholders on a Heroes View more page are now wide 16:9 tiles too',
            ],
        },
    ],
    '1.0.764': [
        {
            title: 'Home rows',
            items: [
                'Heroes View more pages now show the cover art of each title, like the Home row',
                'On TV, going up to the top of a collection page no longer cuts off its title',
            ],
        },
    ],
    '1.0.763': [
        {
            title: 'Home rows',
            items: [
                'View more on a Heroes row now keeps the wide 16:9 tiles instead of switching to posters',
            ],
        },
    ],
    '1.0.762': [
        {
            title: 'Sound',
            items: [
                'Multichannel AAC and HE-AAC (5.1) keep all their channels instead of being downmixed to stereo by the TV decoder',
            ],
        },
    ],
    '1.0.761': [
        {
            title: 'Sound',
            items: [
                'Multichannel AAC and HE-AAC (5.1) keep all their channels: the app decodes AAC itself instead of using your TV decoder, which downmixed it to stereo',
                'Bitstream: TrueHD / Atmos is now offered to your TV or receiver for any channel layout, not only the ones Android lists',
            ],
        },
    ],
    '1.0.760': [
        {
            title: 'Sound',
            items: [
                'TrueHD and Atmos now go out as the real bitstream when Bitstream is on, even if your TV or receiver does not list TrueHD, instead of being turned into PCM 7.1',
            ],
        },
    ],
    '1.0.759': [
        {
            title: 'Continue Watching',
            items: [
                'Continue Watching now refreshes on first load: titles you finished or removed elsewhere no longer linger',
                'Remove from Continue Watching is now the first option under the rating in the ⋯ menu',
            ],
        },
    ],
    '1.0.758': [
        {
            title: 'Downloads',
            items: [
                'Downloads keep going after a dropped connection or a Plex hiccup: they reconnect and pick up where they stopped',
                'Retry continues a half-finished download instead of starting again',
                'Converted downloads start a fresh Plex session each try, which fixes the random "400 Bad Request"',
                'The Downloads page now looks like the library: Movies and TV tabs, posters, season pills and episodes',
            ],
        },
    ],
    '1.0.757': [
        {
            title: 'Ratings',
            items: [
                'Episodes missing their IMDb or Rotten Tomatoes score now get it from Plex, like the Plex app',
            ],
        },
    ],
    '1.0.756': [
        {
            title: 'Play version',
            items: [
                'Play version in the ⋯ menu to choose between 4K, 1080p and other files; your pick is remembered for that movie or show',
                'The first time you play a title with several versions it asks once, then Play just uses your choice',
            ],
        },
    ],
    '1.0.755': [
        {
            title: 'Skip intro and credits',
            items: [
                'Auto skip now shows the Skip button with a 5 second countdown first, like the official app',
                'A Manual or Off choice is no longer overridden by an old auto-skip setting',
            ],
        },
    ],
    '1.0.754': [
        {
            title: 'Choosing a version',
            items: [
                'Playing a title with more than one file (4K and 1080p) asks which one, from Home, Continue Watching and the Resume prompt too',
            ],
        },
    ],
    '1.0.753': [
        {
            title: 'Downloads',
            items: [
                'Starting a new download queues it behind the current one instead of failing it',
            ],
        },
    ],
    '1.0.752': [
        {
            title: 'TV ratings',
            items: [
                'New Plain ratings setting shows IMDb, TMDB and other scores without the coloured boxes',
            ],
        },
    ],
    '1.0.751': [
        {
            title: 'Downloads',
            items: [
                'Tapping Download scrolls to the quality options',
                'Tidier spacing on the Downloads page',
            ],
        },
    ],
    '1.0.750': [
        {
            title: 'Downloads',
            items: [
                'A round pill on the Downloads button shows how many are in progress',
            ],
        },
    ],
    '1.0.749': [
        {
            title: 'Downloads',
            items: [
                'Fixed downloads failing with a smaller quality selected, and failure messages now say why',
            ],
        },
    ],
    '1.0.748': [
        {
            title: 'Downloads',
            items: [
                'Retry button on a failed download',
            ],
        },
    ],
    '1.0.747': [
        {
            title: 'Downloads',
            items: [
                'Downloads keep going when the app is in the background, with a notification',
            ],
        },
    ],
    '1.0.746': [
        {
            title: 'Downloads',
            items: [
                'Downloads are organised like a library: Show, Season, then Episodes, with Movies on their own',
            ],
        },
    ],
    '1.0.745': [
        {
            title: 'Downloads',
            items: [
                'Pick a quality (including smaller converted copies) before downloading, with an estimated size',
            ],
        },
    ],
    '1.0.744': [
        {
            title: 'TV',
            items: [
                'Season bar: even spacing at the start and reliable left and right movement along it',
            ],
        },
    ],
    '1.0.743': [
        {
            title: 'Resume and details',
            items: [
                'Resume prompt is wider and shows the episode still, air date, rating and summary',
                'Details for a title no longer in the library open its show instead of a blank card',
            ],
        },
    ],
    '1.0.742': [
        {
            title: 'Screensaver',
            items: [
                'Did you know? facts under the picture on the TV screensaver, from Wikipedia, TMDB and your own Plex data (Settings, Screensaver, on by default)',
                'The clock and logo now stay in the same spot on every slide, however wide the logo is',
            ],
        },
        {
            title: 'Did you know?',
            items: [
                'Cleaner facts with no wiki headings or list junk, and much stricter matching so a fact is never about the wrong show',
                'Many more facts per title, with a TMDB source added',
            ],
        },
        {
            title: 'Premiere dates',
            items: [
                'Premiere dates can now be turned on from phone Settings too',
                'Titles page layout on phones fixed for long release dates',
            ],
        },
        {
            title: 'Fonts',
            items: [
                'New app fonts: Creato Display, Liberation Sans, Altone, Codec, Just Sans and Times New Romance',
            ],
        },
        {
            title: 'Home and fixes',
            items: [
                'Continue Watching now follows the Weeks to consider for Continue Watching setting on your Plex server',
                'Fewer app restarts when pausing on TV: the face scan uses less memory and skips itself when the TV is short on memory',
            ],
        },
    ],
    '1.0.722': [
        {
            title: 'Rows',
            items: [
                'View more shows a Loading more spinner while it fetches, and End of list when there is nothing left',
                'Random-order rows now keep loading more titles as you scroll too',
            ],
        },
    ],
    '1.0.721': [
        {
            title: 'Rows',
            items: [
                'View more now keeps loading titles as you scroll, on Home and on library Recommended rows',
                'Library Recommended rows on TV now end with a View more tile',
            ],
        },
    ],
    '1.0.720': [
        {
            title: 'Dates',
            items: [
                'A release date still to come now reads Releasing on, in orange',
            ],
        },
    ],
    '1.0.719': [
        {
            title: 'Overview',
            items: [
                'The movie tagline now shows under the logo on the overview page',
            ],
        },
    ],
    '1.0.718': [
        {
            title: 'Premiere dates',
            items: [
                'New optional setting, Premiere dates (off by default): shows Premieres Today and similar under a title when a new season or release has just landed',
                'The overview page shows the full release date, orange when it is still to come',
            ],
        },
    ],
    '1.0.717': [
        {
            title: 'Multiple servers',
            items: [
                'Fixed missing or cropped posters on Recently Added rows from your second server',
            ],
        },
    ],
    '1.0.716': [
        {
            title: 'Multiple servers',
            items: [
                'The server name now shows reliably in File info and the long-press menu when you use more than one server',
            ],
        },
        {
            title: 'Home rows',
            items: [
                'Collections labelled PMM, Overlay or Trending are no longer merged into one row just because they share that label',
            ],
        },
    ],
    '1.0.715': [
        {
            title: 'Multiple servers',
            items: [
                'File info and the long-press menu now show which server an item is on (the menu line appears when you have more than one server)',
            ],
        },
        {
            title: 'Fixes',
            items: [
                'The clock no longer sits on top of the close button on the File info screen',
            ],
        },
    ],
    '1.0.714': [
        {
            title: 'Look and feel',
            items: [
                'Menu rows have more room between the text and the highlight, so long-press menus no longer look cramped',
            ],
        },
    ],
    '1.0.713': [
        {
            title: 'Collections',
            items: [
                'Server admins can now add a movie or show to a collection from its menu, or create a new collection with it',
            ],
        },
    ],
    '1.0.712': [
        {
            title: 'Connection',
            items: [
                'A banner now tells you when a server cannot be reached, with a Retry button on phone, and it clears itself once the server is back',
            ],
        },
        {
            title: 'Look and feel',
            items: [
                'A new start-up screen with an orange glow, speed streaks and a loading line',
            ],
        },
    ],
    '1.0.711': [
        {
            title: 'Look and feel',
            items: [
                'TV Settings tabs now look like the Browse tabs',
                'The focused profile in Switch User keeps just the orange ring, with no grey card behind it',
            ],
        },
    ],
    '1.0.710': [
        {
            title: 'Look and feel',
            items: [
                'Redesigned Switch User: larger profile tiles, clear Watching and Auto sign-in tags, a proper switch for automatic sign-in and a clearer Log out',
                'Redesigned TV Settings: tabs now match the Browse pills, toggles are switches and choices show their current value in a pill',
            ],
        },
    ],
    '1.0.709': [
        {
            title: 'Home',
            items: [
                'On TV the app now lands on the first card when it opens, even after Home finishes loading',
                'View more keeps loading more titles as you scroll, instead of stopping after one batch',
            ],
        },
    ],
    '1.0.708': [
        {
            title: 'Performance',
            items: [
                'Smoother TV animations: the Home banner dots no longer animate their size, and spinners run on their own layer',
            ],
        },
    ],
    '1.0.707': [
        {
            title: 'Home',
            items: [
                'Home no longer gets stuck on just Continue Watching and Watchlist when your server is slow to list its pinned rows: the app waits for them and shows Recently Added meanwhile',
                'Reordering libraries from More no longer reloads Home',
            ],
        },
    ],
    '1.0.706': [
        {
            title: 'Menu',
            items: [
                'The libraries button is now called More, and its panel is smaller, matches the side menu colour and splits libraries by server',
            ],
        },
    ],
    '1.0.705': [
        {
            title: 'Menu',
            items: [
                'Log out moved into Switch User: open it and press Log out under the profiles',
                'Manage libraries now opens as a panel beside the side menu, like Plex: heart, reorder and open libraries, split by server',
            ],
        },
    ],
    '1.0.704': [
        {
            title: 'Libraries',
            items: [
                'New Manage libraries button in the side menu: heart libraries to show or hide them and move them up or down, right there, no trip to Settings',
                'Libraries are split by server, and every change applies straight away',
            ],
        },
    ],
    '1.0.703': [
        {
            title: 'Home',
            items: [
                'Tap to resume now works on the Continue Watching row on TV too',
            ],
        },
    ],
    '1.0.702': [
        {
            title: 'Home',
            items: [
                'With Tap to resume on, tapping any Continue Watching episode or movie plays it, including a new or next-up episode, which starts from the beginning',
            ],
        },
    ],
    '1.0.701': [
        {
            title: 'Home',
            items: [
                'Tap to resume is off by default: tapping a Continue Watching title opens its page again, and you can switch tap to resume on in Settings',
            ],
        },
    ],
    '1.0.700': [
        {
            title: 'Home',
            items: [
                'New setting Tap to resume (off by default): tapping a Continue Watching title resumes it straight away, and holding it still gives Start over, the title page and more',
                'Resume from the hold menu no longer shows a second Resume / Start over popup, and Start over is now in that menu',
            ],
        },
        {
            title: 'Player',
            items: [
                'If the audio output fails mid-playback (AudioTrack write failed), the player now rebuilds it and carries on instead of showing an error',
                'Back while a playback error is showing leaves the player straight away',
                'File info shows which server the title is on',
            ],
        },
    ],
    '1.0.699': [
        {
            title: 'Phone',
            items: [
                'Live TV guide on phones scrolls sideways with a readable width per hour, keeps the channel column pinned, and opens at the current time',
                'The minutes left label on the Live TV card no longer wraps',
            ],
        },
    ],
    '1.0.698': [
        {
            title: 'Player',
            items: [
                'The More like this card at the end only shows when nothing is left to play (the last episode of a season or series, or a movie), and it has a Keep watching button to put it away',
            ],
        },
    ],
    '1.0.697': [
        {
            title: 'Phone',
            items: [
                'Title pages use the Square Art from Plex as the cover when a movie or show has one, and the cover image shows more before it fades',
                'The movie tagline sits under the clear logo',
                'The Watchlist button just says Watchlist, and Related rows use the same poster size and caption size as Home',
            ],
        },
    ],
    '1.0.696': [
        {
            title: 'Phone',
            items: [
                'The More and Rate sheets slide up from the bottom and can be swiped back down; More is shorter, and Rate now covers the full width',
                'Browse shows three posters across by default, loads the whole library as you scroll, and has an A to Z strip down the right edge that you can slide your thumb along',
                'Library tabs look like the TV pills, poster sizes match between Home, Browse and Collections, and the server name sits at the end of each row title',
                'Continue Watching shows once when you have more than one server, and Home keeps retrying until every server rows arrive',
                'The first-run library picker is smaller, the menu border is softer and the app icon fills its shape',
            ],
        },
        {
            title: 'Libraries',
            items: [
                'TV show libraries can be sorted by Last episode date added, so shows with new episodes come first',
            ],
        },
    ],
    '1.0.695': [
        {
            title: 'Phone',
            items: [
                'Playback works on phones again (it stopped on Playback is starting and then showed Could not start playback)',
                'Title pages show Watchlist, Trailer, Rate, Mark watched and More under Watch, like Plex, and More opens as a bottom sheet',
                'The player controls in portrait no longer overlap: the Direct Play and resolution chips sit on their own line',
                'Did you know shows its full text, and the actor page is tidier',
            ],
        },
    ],
    '1.0.694': [
        {
            title: 'Libraries',
            items: [
                'Library Recommended is remembered between launches, so every row is there instantly and refreshes quietly in the background',
                'New items now appear on the Recommended rows of a library while you are looking at them, not only after you reopen it',
            ],
        },
    ],
    '1.0.693': [
        {
            title: 'Libraries',
            items: [
                'Library Recommended now waits for Plex to build all of its rows (big TV libraries could take longer than the app allowed and showed only three), and shows Recently Added straight away while it loads',
                'The big background on Home and Recommended no longer flips to a different picture a moment after you land on a title',
            ],
        },
    ],
    '1.0.692': [
        {
            title: 'Home and libraries',
            items: [
                'Moving up and down between rows now returns you to the title you were on in that row, instead of jumping to the same title as the row you left',
            ],
        },
    ],
    '1.0.691': [
        {
            title: 'Libraries',
            items: [
                'Recommended in a library now remembers where you were on each row, like Home does, instead of jumping back to a title further along when you move up or down',
            ],
        },
    ],
    '1.0.690': [
        {
            title: 'Insights',
            items: [
                'Opening the side menu on Insights no longer throws you back to the top of the page',
            ],
        },
    ],
    '1.0.689': [
        {
            title: 'Insights',
            items: [
                'On TV, Recently watched is now a set of rows like Home, one per month, so Up and Down always show a bit of the next row and nothing goes blank',
            ],
        },
    ],
    '1.0.688': [
        {
            title: 'Insights',
            items: [
                'On TV, the Recently watched list only draws the group you are on and the ones next to it, so the page no longer shows blank areas under the row you are on',
            ],
        },
    ],
    '1.0.687': [
        {
            title: 'Insights',
            items: [
                'Moving down the history rows now jumps like Home does, keeping a sliver of the rows above and below in view',
            ],
        },
    ],
    '1.0.686': [
        {
            title: 'Insights',
            items: [
                'Down through the Fun facts now steps through each line of boxes instead of jumping past them to the next row',
                'The last rows on the page no longer scroll up to the top of an empty screen; they stop at the bottom with the rows above still showing',
            ],
        },
    ],
    '1.0.685': [
        {
            title: 'Insights',
            items: [
                'Moving up and down the rows now centres the row you are on, so the one above and the one below always peek in and you can see where you are',
                'More stats: age ratings and countries of what you watch, plus new fun facts (average film length, newest film, busiest hour, most watched studio, the show you spent longest on, your average rating and shows still going)',
                'Every new box opens its own detail panel',
            ],
        },
    ],
    '1.0.683': [
        {
            title: 'Screensaver',
            items: [
                'Show backgrounds follow the one picked in Plex everywhere (Home, Continue Watching, screensaver), instead of an older cached picture',
                'The screensaver picks up a show\'s current background each time it starts, instead of the one from when the app opened',
            ],
        },
    ],
    '1.0.682': [
        {
            title: 'People',
            items: [
                'A person with no photo shows their initials on a dark circle instead of a blank white one',
                'A person page no longer borrows the biography, birth and death of an unrelated person with the same name (a TV narrator showing a Danish painter)',
            ],
        },
    ],
    '1.0.681': [
        {
            title: 'Player',
            items: [
                'The player cast strip lists people in the same order as the episode page (guest stars first)',
                'Cast members with no photo show their initials in a circle instead of an empty one',
            ],
        },
    ],
    '1.0.680': [
        {
            title: 'Player',
            items: [
                'Cast names and roles in the player are a little smaller',
            ],
        },
    ],
    '1.0.679': [
        {
            title: 'Player',
            items: [
                'The cast strip in the player now circles just the selected photo with a thin accent line, instead of filling the whole card white',
            ],
        },
    ],
    '1.0.678': [
        {
            title: 'Insights',
            items: [
                'Selected Insights boxes no longer turn their text dark: just the accent outline, with the text staying white',
            ],
        },
    ],
    '1.0.677': [
        {
            title: 'Insights',
            items: [
                'Selected Insights boxes keep their text readable and get a slightly thicker accent outline',
            ],
        },
    ],
    '1.0.676': [
        {
            title: 'Insights',
            items: [
                'Selected Insights boxes keep a thin accent outline only, never a white fill',
                'The corner clock is hidden on the Insights page',
                'The loading placeholder now matches the page: stat tiles, breakdown cards, the viewing-times chart and facts, instead of a poster grid',
            ],
        },
    ],
    '1.0.675': [
        {
            title: 'Insights',
            items: [
                'Boxes on the Insights page show a thin accent outline when selected, and no longer fill in',
            ],
        },
    ],
    '1.0.674': [
        {
            title: 'Look',
            items: [
                'Posters are now slightly rounded by default (change it in Settings → Appearance)',
            ],
        },
        {
            title: 'Player',
            items: [
                'Who is on screen: each cast member is circled in your accent colour with just their name, instead of a big white box',
            ],
        },
    ],
    '1.0.673': [
        {
            title: 'Screensaver',
            items: [
                'A small arrow pulses at the top of the screensaver: press Up on the remote to open the title that is showing',
            ],
        },
    ],
    '1.0.672': [
        {
            title: 'Player',
            items: [
                'Some MKV files (often older TrueHD / DTS remuxes) were treated as unable to seek, so resuming or seeking switched them to a server transcode. They now Direct Play, resume and seek normally',
            ],
        },
    ],
    '1.0.671': [
        {
            title: 'Player',
            items: [
                'Left and Right seek straight away, without bringing the controls up first. The controls appear as you seek, and further presses keep seeking',
                'Quick presses add up: press three times to jump 30 seconds in one go. The on-screen number shows the total',
                'Hold Left or Right and seeking speeds up the longer you hold',
            ],
        },
    ],
    '1.0.670': [
        {
            title: 'Library Browse',
            items: [
                'Press OK on the sort you already have to flip it between ascending and descending. An arrow on the Sort button and in the list shows which way it is sorted, and the list stays open so you can flip it straight away (Back closes it)',
                'When Browse is sorted by something other than title or year, each poster shows that value after the year: bitrate, file size, duration, resolution, rating, date added, last played, release date or play count',
            ],
        },
    ],
    '1.0.669': [
        {
            title: 'Library Browse',
            items: [
                'Sort and filters are simpler with the remote: two buttons, Sort and Filters, open the same side panel. Up and down to move, OK to pick, Back to close. Sort by is also at the top of the Filters panel, so you can change it at any time, filters or not',
                'New filters for films: Bitrate, Video codec, Audio codec, Audio channels, Dolby Vision, HDR10+ and Dolby Atmos. Films can also be sorted by Bitrate or File size',
                'Active filters are listed beside the buttons instead of as extra buttons, and Down from the library tabs now always lands on Sort',
            ],
        },
    ],
    '1.0.668': [
        {
            title: 'Big 4K remuxes',
            items: [
                'Films with only TrueHD or DTS / DTS-HD audio, like most 4K remuxes, now Direct Play. The app decodes that audio itself when your TV or receiver cannot take it, as Kodi does, so nothing is sent to your server to transcode. Before, they failed with a playback error on servers with transcoding turned off',
                'If your TV or receiver supports TrueHD / DTS, turn on Settings → Bitstream audio to send it untouched for Atmos and DTS:X',
                'The player now keeps far more of a big file in memory when the app talks to Plex directly, so short network dips no longer stop playback',
                'Seeking in the rare file written without a seek index now switches to a stream that starts where you asked, instead of jumping back to the beginning',
            ],
        },
    ],
    '1.0.667': [
        {
            title: 'Fixes',
            items: [
                'Opening the side menu on a title page no longer pushes the page twice as far as it should, which left a large empty gap between the menu and the title',
                'The StreamPilot logo on the loading screen no longer shows as a broken image when the app reloads while on a title page, and the app fonts load properly in that case too',
            ],
        },
    ],
    '1.0.666': [
        {
            title: 'Faster remote',
            items: [
                'The quicker remote from the last update now covers title pages too (Watch and the buttons beside it, seasons, episodes, cast and extras), plus Settings, library tabs and filters, Search and the hold-OK menu on a poster',
            ],
        },
    ],
    '1.0.665': [
        {
            title: 'Faster remote',
            items: [
                'Moving along rows, between rows and in and out of the side menu does much less work per press. After every press, Android was searching the whole page for a text box to decide what the on-screen keyboard\'s Next button should do, even with no keyboard open. Posters and side menu entries no longer set that search off, which roughly halves the work behind each press',
            ],
        },
    ],
    '1.0.664': [
        {
            title: 'Playback',
            items: [
                'Very large files such as 4K remuxes buffer far less. The player used to keep only a few seconds of a 100 Mbps file in memory, so any short network dip stopped playback. It now sizes its buffer from the file\'s bitrate and the memory your device has, and waits a moment longer before starting heavy files so playback has something in hand',
                'The stats overlay shows the right bitrate for files above 100 Mbps',
            ],
        },
    ],
    '1.0.662': [
        {
            title: 'Libraries',
            items: [
                'The library hearts under Settings → Home layout now apply the moment you tap them, with no need to press Save. Before, a heart changed on the TV and left with Back was never saved, so the library stayed in the sidebar and on Home',
                'An empty heart drops the library from the sidebar, the library row along the top and its rows on Home straight away; filling it again brings them all back without restarting the app',
            ],
        },
    ],
    '1.0.661': [
        {
            title: 'Phone title pages',
            items: [
                'Show pages list their seasons again ("8 Seasons" with the posters), like the Plex app',
                'A season page has "Season 2" with a down arrow under the logo: tap it to jump to any other season from a sheet with each season poster and episode count',
                'Tapping an episode title now opens a proper episode sheet: each episode with its still, episode number, air date and summary, the one you are on highlighted, and Go to Season and Go to Show side by side at the bottom',
                'The round buttons under Watch are smaller, all the same width and centred with even spacing, with lighter labels. File Info and Add to Playlist live in the More menu',
                'Lighter text throughout, a "Directed by" line under the summary in place of the long credits block, bigger cast photos and wider trailer stills',
            ],
        },
    ],
    '1.0.660': [
        {
            title: 'Phone title pages',
            items: [
                'Movie, show and episode pages on a phone now follow the Plex app layout: the back button floats over the artwork and becomes a bar with the title as you scroll, the year, length, genre and rating sit on one plain line under the logo, and the Watch button has the start-over circle beside it',
                'The round action buttons now have a label under each one and scroll sideways, so none are cut off: Add to Watchlist, Watch Trailer, Mark as Watched, Watch Together, File Info and More',
                'The summary shows three lines with a Read more, and the Video, Audio and Subtitles rows read as a quiet list with the chosen subtitles in your accent colour',
                'A show with several seasons lists the episodes right on its page under a Season picker: tap Season 2 to switch seasons from a bottom sheet. Episode rows have a still, an episode badge, the date and a short summary, with a line between each',
                'On an episode page, tap the episode title to open a sheet of every episode in the season, with Go to Season and Go to Show underneath',
                'Cast, trailers and related rails have bolder headings and smaller cast photos',
            ],
        },
    ],
    '1.0.659': [
        {
            title: 'Libraries',
            items: [
                'The hearts under Settings → Libraries to show now also decide which libraries appear in the sidebar and in the library row along the top of Home: an empty heart hides a library from all of them. This replaces the separate per-library sidebar switches added in the last version',
                'Browsing a library on a phone is tidier: the long block of filter dropdowns is now one Filters button next to the sort, like on the TV. Pick a filter from the list, and the filters you have on show as chips you can tap to remove',
            ],
        },
    ],
    '1.0.658': [
        {
            title: 'Libraries',
            items: [
                'A library now opens on the tab you left it on, so a library you browse stays on Browse instead of going back to Recommended each time, even after the app is closed',
                'A library keeps its sort order (Title, Date Added and so on) between visits, including after the app is closed',
                'Choose which libraries show in the sidebar: Settings has a switch for each library, next to the other sidebar switches. A library you turn off still shows on Home and in Search',
                'The sidebar list of libraries follows the remote smoothly all the way down, however many libraries you have',
            ],
        },
    ],
    '1.0.657': [
        {
            title: 'Insights',
            items: [
                'Insights now shows your series as well as your films reliably: it opens straight away on your newest titles from every library, then reads the rest of your history behind it. If a library is slow, the page says so instead of leaving it out',
                'Fixed series that went missing from Insights on some servers (the server hands back shorter pages than asked for, and the rest of the history was being skipped)',
                'The remote now walks Insights box by box in every direction, no longer jumps to the middle of the page, and every box can be selected; the page opens on its first box',
                'Closing a pop-up on Insights no longer bounces the page back to the top: you stay on the box you opened',
            ],
        },
    ],
    '1.0.656': [
        {
            title: 'Insights',
            items: [
                'Select any box on Insights to see the detail behind it: hours watched break down into films and series with where the time went, genres list every genre with its top titles, decades and studios show the titles behind each bar, when you watch shows every hour and day, and each fun fact opens to its own list',
                'Pick a title in any of those lists to open it',
                'Insights can be turned off in Settings (Home tab, Show Insights in the menu), and nothing is loaded for it while it is off',
            ],
        },
    ],
    '1.0.655': [
        {
            title: 'Insights',
            items: [
                'History is now Insights: your watching in numbers. Hours watched, titles, episodes, shows finished and movies rewatched, your top genres, decades and studios, when you watch, fun facts, and the shows and films you come back to most',
                'Your recently watched list is still there, at the bottom of the page',
                'Hours are estimated from run times and play counts, and times of day count each title once, when you last watched it',
            ],
        },
        {
            title: 'Screensaver',
            items: [
                'The screensaver picture is brighter: the default shading is lighter, and the Light shading option is lighter still',
            ],
        },
    ],
    '1.0.654': [
        {
            title: 'Screensaver',
            items: [
                'Three new screensaver styles: Gallery (each picture framed with its title below), Spotlight (full picture with the title, details and summary), and Poster wall (rows of posters drifting across the screen)',
                'New screensaver settings: what to show with the art, clock position (any corner, centre or off), clock size, shading, instant or fade between pictures, and whether to show the picture source',
            ],
        },
    ],
    '1.0.653': [
        {
            title: 'Watch Together',
            items: [
                'The Watch Together setup screen text can now be translated like the rest of the app',
                'The Join Watch Together hint in Settings no longer says a relay does the work, which is not true for rooms hosted on a device',
            ],
        },
    ],
    '1.0.652': [
        {
            title: 'Watchlist',
            items: [
                'With more than one server, removing a title from the Watchlist can no longer hide a different title from another server that shares its id',
            ],
        },
    ],
    '1.0.651': [
        {
            title: 'Player',
            items: [
                'Picture in picture now works properly: press Home while something is playing and it shrinks to a small window instead of stopping',
                'The window takes the shape of the film or episode and has its own play / pause button. Closing it ends playback and saves your place',
            ],
        },
    ],
    '1.0.650': [
        {
            title: 'Watchlist',
            items: [
                'Removing a title from your Watchlist now takes it out of the Watchlist row on Home, and off the Watchlist page, straight away instead of after the next refresh',
            ],
        },
    ],
    '1.0.649': [
        {
            title: 'Fire TV',
            items: [
                'The Home screen colour follows the artwork again on Fire TV: the fade at the bottom of the billboard matches the title in focus. It changes instantly rather than animating, so Home stays smooth',
            ],
        },
    ],
    '1.0.648': [
        {
            title: 'Menus',
            items: [
                'The clear logo at the top of the title menu is bigger and easier to read',
            ],
        },
    ],
    '1.0.647': [
        {
            title: 'Phone',
            items: [
                'Phone Settings now has the same tabs as the TV app, in the same places: Home, Home layout, Playback, Audio & subtitles, Display and Account. TV-only options are left out, and Save and Discard stay at the bottom of the screen',
                'Poster corners, Text size and Accent colour now actually change things on a phone',
                'Film and episode pages on a phone have a tidy action area: the Resume button with the next-episode button beside it, then one even row of round icons. Start from beginning is now a round icon like on TV',
            ],
        },
    ],
    '1.0.646': [
        {
            title: 'Phone',
            items: [
                'The Home loading screen on phones now matches the real Home: no big banner, small library chips, a wide Continue Watching row and three-across poster rows',
                'Settings → Titles on phones now has Poster corners, Text size and App font, which were only on TV',
            ],
        },
    ],
    '1.0.645': [
        {
            title: 'Watch Together',
            items: [
                'Finding your router to open the port is more reliable on phones: it asks over Wi-Fi specifically, asks the router directly, and tries each local address',
                'If no router answers, the message now says which address it looked from and what it heard, so the problem is easy to pin down',
            ],
        },
    ],
    '1.0.644': [
        {
            title: 'Watch Together',
            items: [
                'People in a Watch Together room now show their profile picture instead of just a letter',
            ],
        },
    ],
    '1.0.643': [
        {
            title: 'Watch Together',
            items: [
                'Fixed Watch Together sitting on "Connecting" forever when you start a room on your own device',
                'Starting a room now shows what it is doing, step by step, on a proper full-screen page with the film behind it. If it takes too long you get a message and a Try again button',
                'Pause and play now stay in sync on the TV player: when one person pauses or resumes, everyone else does too',
            ],
        },
    ],
    '1.0.642': [
        {
            title: 'Setup',
            items: [
                'First-run setup now keeps your choices: servers and libraries you switch off no longer come back on Home',
                'A server that connects slowly can no longer re-enable itself after you turned it off during setup',
            ],
        },
    ],
    '1.0.641': [
        {
            title: 'Screensaver',
            items: [
                'Clear logos on the screensaver are bigger and have a minimum size, so small or square ones like Ali G and the Idaho murders are easy to read',
            ],
        },
    ],
    '1.0.640': [
        {
            title: 'Details pages',
            items: [
                'Cleaner action row: Start from beginning and Trailer are now round icon buttons, and the Resume button is wider with slightly smaller text so "Resume • 33m left" stays on one line',
            ],
        },
    ],
    '1.0.639': [
        {
            title: 'Fire TV',
            items: [
                'Backdrops on Fire TV devices with 2 GB of memory now load at full 1080p, so they are as sharp as on other TVs. Devices with 1 GB keep the smaller size to stay smooth',
            ],
        },
    ],
    '1.0.638': [
        {
            title: 'Fire TV',
            items: [
                'Backdrops on Fire TV sticks are sharper: they load at a higher size and quality than before, while Home keeps its smooth, instant switching',
            ],
        },
    ],
    '1.0.637': [
        {
            title: 'Compatibility',
            items: [
                'The app can be installed again on Ethernet-only boxes and TVs that have no Wi-Fi radio',
            ],
        },
    ],
    '1.0.636': [
        {
            title: 'Details pages',
            items: [
                'The Resume button now has a progress ring at the start, like Plex, showing how far through you are',
            ],
        },
    ],
    '1.0.635': [
        {
            title: 'Details pages',
            items: [
                'The Resume button now shows how long is left, like Plex does: "Resume • 1h 39m left". On a show it follows the episode you are on',
            ],
        },
    ],
    '1.0.634': [
        {
            title: 'Profiles',
            items: [
                'Long profile names on the Who\'s watching screen now show in full, and the profile tiles are a little bigger',
            ],
        },
    ],
    '1.0.633': [
        {
            title: 'Profiles',
            items: [
                'Long profile names on the Who\'s watching screen now show in full instead of being cut off with "...", and the profile tiles are a little bigger',
            ],
        },
    ],
    '1.0.632': [
        {
            title: 'Watch Together',
            items: [
                'Watch Together no longer needs a relay: your device can host the room itself. Start a watch party and share the invite code; friends type it in and connect straight to you',
                'The app opens a port on your router by itself (UPnP) so friends outside your home can join. If your router does not allow that, friends on your Wi-Fi can still join, and the app tells you plainly how far the invite reaches',
                'If you have a relay set up and your device cannot be reached from outside, the relay is used instead so everyone can still join',
            ],
        },
    ],
    '1.0.631': [
        {
            title: 'Playback',
            items: [
                'Autoplay now moves on to the next episode at the end even when the player does not report the end of the stream (the Up Next card used to sit there until you pressed Play now)',
                'Fixed the top-left info sometimes showing the previous episode after the next one starts: a late update for the old episode can no longer overwrite the new one',
                'That same stale update could also report progress against the old episode, leaving it looking half watched until you refreshed the page',
            ],
        },
    ],
    '1.0.630': [
        {
            title: 'Screensaver',
            items: [
                'Continue Watching screensaver: movies now use their real background instead of the designed card picture, which could show as black',
                'A screensaver picture that fails to load is skipped instead of leaving a black screen',
            ],
        },
    ],
    '1.0.629': [
        {
            title: 'Libraries',
            items: [
                'Opening a library for the first time (Recommended tab) shows its rows much sooner: the rows appear first and the cover art, brand logos and extra details fill in right after',
            ],
        },
    ],
    '1.0.628': [
        {
            title: 'Home',
            items: [
                'Fixed the top of the studio or network logo being cut off above the title for shows with a lot of details (long synopsis, cast line, episode line); the details now have room to grow upward',
            ],
        },
    ],
    '1.0.627': [
        {
            title: 'Setup',
            items: [
                'First-time setup: pressing Left from the library list now moves to Continue to Home, so the setup can be finished with the remote',
            ],
        },
    ],
    '1.0.626': [
        {
            title: 'Smoother Home',
            items: [
                'Moving between titles and rows does much less work: studio and network logos are matched once instead of on every move, row positions are no longer measured on every press, and Home pages no longer re-render for nothing',
                'Title-page photos (cast and season pictures) are only loaded for the title you stop on, instead of for every nearby title, which cut about 70 image requests on every row change',
                'Background loading (title details, Home refreshes) now waits until the remote has been still for a moment, so it no longer lands in the middle of a row change',
            ],
        },
    ],
    '1.0.625': [
        {
            title: 'Home',
            items: [
                'Moving down from a 16:9 row to a poster row (or the other way) now slides smoothly into place instead of jumping and snapping',
            ],
        },
    ],
    '1.0.624': [
        {
            title: 'Home',
            items: [
                'Pressing Home in the side menu from far down the page now jumps straight back to the top row instead of flickering through every row on the way',
            ],
        },
    ],
    '1.0.623': [
        {
            title: 'Home',
            items: [
                'Continue Watching is refreshed from the server every time Home opens, so it can no longer get stuck on an old list (seen on Fire TV sticks, where the slower full refresh never finished)',
            ],
        },
    ],
    '1.0.622': [
        {
            title: 'Home',
            items: [
                'Fire TV sticks and low-memory TVs now move between Home rows instantly, with no slide or fades, so the rows can no longer jump or stutter there. Other TVs keep the full Plex-style glide',
                'Fixed the whole Home column (details and rows) getting dragged up the screen so the row below showed far too much: the Home area can no longer be scrolled by focus moves',
                'Home rows line up with the title and details again instead of sitting a long way to the right',
                'Going down a row now matches going up: the row you leave disappears at once instead of flying up the screen',
                'Fixed Home going down a row: the row you left no longer jumps to the top of the screen while it fades, it slides up smoothly with the rest',
                'Fixed the rows jumping up and down (and the row below popping in) as you move left and right between titles: the details above the rows no longer change where the rows sit',
                'On Fire TV sticks the Home background, details and colour now change together instead of one after another',
                'Fire TV sticks load a lighter background image, which stops backdrops drawing in torn or blocky strips when the stick runs short of graphics memory',
            ],
        },
    ],
    '1.0.621': [
        {
            title: 'Home',
            items: [
                'Fixed Home rows bouncing back and forth on Fire TV sticks and other slower TVs when moving up and down: the slide now carries on from exactly where it is, even when several presses arrive quickly',
                'Moving between titles no longer redraws every row of posters, which stalled the slide on slower sticks',
            ],
        },
    ],
    '1.0.620': [
        {
            title: 'Smoother on slower TVs',
            items: [
                'The Home background art cross-fades on the graphics chip instead of redrawing the whole screen on every frame, so moving between titles judders far less',
                'Posters and backgrounds are kept on the TV when you sign in through your portal too, so titles you have seen show instantly, even after a restart',
                'TVs that draw the app below 1080p, or have 2 GB of memory or less, load a lighter background image that looks the same on their screen',
                'Title logos remember their sizing between launches, so they appear straight away instead of popping in',
            ],
        },
    ],
    '1.0.619': [
        {
            title: 'Home',
            items: [
                'Rows now move like the official Plex app: the whole list glides up or down together, the row you leave fades away over the details, and the next row stays full size peeking in at the bottom',
            ],
        },
    ],
    '1.0.618': [
        {
            title: 'Home',
            items: [
                'Rows slide in fully drawn instead of fading in, and the row you leave clears straight away',
            ],
        },
    ],
    '1.0.617': [
        {
            title: 'Home',
            items: [
                'The row slide stays smooth when you press up or down quickly',
            ],
        },
    ],
    '1.0.616': [
        {
            title: 'Home',
            items: [
                'Moving up and down Home now glides: the next row slides smoothly into place while the one you left slides away and fades',
            ],
        },
    ],
    '1.0.615': [
        {
            title: 'Player',
            items: [
                'Skip intro stays on screen for the whole intro instead of disappearing after 10 seconds',
            ],
        },
    ],
    '1.0.614': [
        {
            title: 'View more',
            items: [
                'Moving back up to the top row brings the page title fully back into view',
            ],
        },
    ],
    '1.0.613': [
        {
            title: 'View more',
            items: [
                'View more pages (like Continue Watching) show full-size posters, the same size as on Home',
                'Episodes show their show’s poster there instead of a small still',
            ],
        },
    ],
    '1.0.612': [
        {
            title: 'Watch progress',
            items: [
                'Finished episodes and films now stay watched in Plex, instead of coming back as part-watched',
                'Stopping part-way saves your spot properly, so Resume and Continue Watching pick up where you left off',
                'Continue Watching moves on to the next episode after you finish one, matching Plex',
            ],
        },
    ],
    '1.0.611': [
        {
            title: 'Photos',
            items: [
                'Profile pictures show on Who’s watching again, with Plex’s default avatar when someone has no photo',
                'Cast photos load on title pages again',
            ],
        },
    ],
    '1.0.610': [
        {
            title: 'Google Play',
            items: [
                'StreamPilot is on Google Play for Android TV, Google TV and Shield',
            ],
        },
    ],
    '1.0.609': [
        {
            title: 'Housekeeping',
            items: [
                'Behind-the-scenes preparation for the Google Play release',
            ],
        },
    ],
    '1.0.608': [
        {
            title: 'Housekeeping',
            items: [
                'Small tidy-up to the more-than-one-server library fix from 1.0.602',
            ],
        },
    ],
    '1.0.607': [
        {
            title: 'Home',
            items: [
                'New titles and Continue Watching changes show up by themselves within about a minute and a half, without refreshing Home',
                'A title removed from Continue Watching stays removed until you watch it again, on Home and in libraries',
            ],
        },
    ],
    '1.0.606': [
        {
            title: 'More than one server',
            items: [
                'Home and the Watchlist are quick again: your own server\'s rows no longer wait for a friend\'s slower server, whose rows fill in moments later',
            ],
        },
        {
            title: 'Who\'s on screen',
            items: [
                'Faces it doesn\'t know show as "Who is this?": press OK to pick the person, and they\'re recognised from then on',
                'Hold OK on a name to correct it',
                'Matches against the show\'s whole cast, and lines faces up before comparing, so more people are named correctly',
            ],
        },
        {
            title: 'Settings',
            items: [
                'Turn off sidebar items you don\'t use: Watchlist, History, Live TV, Downloads and Search',
            ],
        },
    ],
    '1.0.605': [
        {
            title: 'Player',
            items: [
                'Audio and subtitles picked on the title page are the ones that play, instead of a language remembered by the player',
                'The controls stay up while you scroll through the cast strip',
                'Who\'s on screen only names someone when it is sure, so people missing from the cast list are no longer given a cast member\'s name',
            ],
        },
    ],
    '1.0.604': [
        {
            title: 'Subtitles',
            items: [
                'A title set to an external subtitle file (such as English SRT External) now plays with it, instead of the first subtitle inside the file',
            ],
        },
    ],
    '1.0.603': [
        {
            title: 'Libraries',
            items: [
                'All of a library\'s pinned rows load again: rows such as Recently Released, Top Rated or a genre were left out',
            ],
        },
    ],
    '1.0.602': [
        {
            title: 'More than one server',
            items: [
                'Fixed libraries opening as "This library is empty" with more than one server: the library address was read without decoding, so the app asked the wrong server for it',
            ],
        },
    ],
    '1.0.601': [
        {
            title: 'More than one server',
            items: [
                'Fixed every library showing empty with a friend\'s server added: servers took turns loading, and a library page stacked several 4-second waits until it gave up',
                'Servers load side by side again; each server\'s results are still pointed at that server, and anything not tied to a server goes to your own',
            ],
        },
    ],
    '1.0.600': [
        {
            title: 'More than one server',
            items: [
                'Fixed missing backdrops, clear logos and screensaver art with a friend\'s server added: your titles\' images were being pointed at the other server',
                'Every server\'s results now always link to that server\'s own address and access',
            ],
        },
    ],
    '1.0.599': [
        {
            title: 'More than one server',
            items: [
                'Your own servers now always come first; a friend\'s server listed first became the default for posters, item lookups and saved library links, and if it was slow or out of reach they all came back empty',
                'On start-up the app waits for one of your own servers instead of the first server to answer, so it no longer starts on a friend\'s server alone',
            ],
        },
    ],
    '1.0.598': [
        {
            title: 'More than one server',
            items: [
                'Fixed nothing loading from any server once you had access to a friend\'s server as well as your own',
                'Each server\'s rows, posters and playback now always go to that server: loading several at once had been mixing up their addresses and access keys',
            ],
        },
    ],
    '1.0.597': [
        {
            title: 'Who\'s on screen & cast strip',
            items: [
                'After opening an actor from the player, Back takes you straight back into the film where you left off (no resume prompt)',
                'Going somewhere else from the actor\'s page instead (another film, say) doesn\'t restart it',
            ],
        },
    ],
    '1.0.596': [
        {
            title: '4K playback fix',
            items: [
                'Fixed 4K (including Dolby Vision) failing with a decoding error while Who\'s on screen was on: the feature switched off the TV\'s tunneled video mode, which some 4K files need to play',
                'Who\'s on screen now leaves 4K films alone (they always play in the TV\'s best mode) and simply doesn\'t run on them; it still works on 1080p and below',
            ],
        },
    ],
    '1.0.595': [
        {
            title: 'Gentler on your server',
            items: [
                'Playback progress is reported to Plex at most every 3 seconds (always with the latest position); skipping through a film sent up to one report a second, which can stall a weak server',
                'Stopping still reports straight away',
            ],
        },
        {
            title: 'Emulator',
            items: [
                'The Android TV emulator runs the app natively again (the face libraries had forced it into ARM translation), which is the likely cause of 4K failing there',
            ],
        },
    ],
    '1.0.594': [
        {
            title: 'Player Back button',
            items: [
                'Back with the controls showing now hides them instead of leaving the film, on newer Android (16) too, where Back skipped the player and went straight to the overview',
                'The same fix makes Back close menus, the cast strip and the face labels one step at a time again',
            ],
        },
    ],
    '1.0.593': [
        {
            title: 'Player memory',
            items: [
                'Fixed the app restarting when you left the player after Who\'s on screen: it used so much memory that Android threw away the main screen',
                'Cast photos (strip and face matching) are now loaded at the size they\'re shown instead of full size, and the face model is read straight from the app rather than copied into memory',
                'The face model is unloaded when you leave the player',
            ],
        },
    ],
    '1.0.592': [
        {
            title: 'Who\'s on screen',
            items: [
                'No longer a test: pause and the actors in the picture are circled and named (Settings → Playback → Who\'s on screen)',
                'Left/Right pick someone (their label stays white, the rest dim) and OK opens their page; your place is saved',
                'OK with no one picked still resumes, and Up/Down still bring back the controls for seeking',
                'Cleaner look: no scores or timings, just a small "Finding who\'s on screen…" while it works and "No one recognised" when there\'s nobody to name',
            ],
        },
    ],
    '1.0.591': [
        {
            title: 'Who\'s on screen (test)',
            items: [
                'Only confident names are shown, all in the same clean style: no more dashed "?" guesses',
                'Names faces a little more readily, so people looking down or with eyes closed still get named',
                'Cast photos that fail to load are no longer re-downloaded on every pause',
            ],
        },
    ],
    '1.0.590': [
        {
            title: 'Who\'s on screen (test)',
            items: [
                'Much faster first pause: cast photos are shrunk before reading and use the quick face finder, and a shot with no faces skips the cast entirely',
                'Each actor\'s face is remembered on the device, so it is learned once ever rather than every time the app starts',
                'Shows progress while it learns ("learning the cast 5/17")',
            ],
        },
    ],
    '1.0.589': [
        {
            title: 'Settings',
            items: [
                'Who\'s on screen (test) is now in Settings → Playback on TV (it had landed in the Audio tab)',
            ],
        },
    ],
    '1.0.588': [
        {
            title: 'Who\'s on screen (test)',
            items: [
                'Shows a message the moment you pause ("paused, starting…") and at every later step, so it\'s clear where it stops',
                'Writes each step to the device log for troubleshooting',
            ],
        },
    ],
    '1.0.587': [
        {
            title: 'Who\'s on screen (test) fix',
            items: [
                'Fixed 4K films failing with a decoding error while the test was on: it decoded the film a second time, and TVs that allow one 4K decoder took the player\'s away',
                'It now copies the paused picture straight off the screen, only after you pause (never while a film is starting), and works with any stream, not just Direct Play',
                'With the test on, the player skips tunneled playback so the picture can be read; it takes effect from the next film you start',
            ],
        },
        {
            title: 'Player controls',
            items: [
                'If the controls ever stop responding (cog and seek bar unreachable), they now recover on the next press instead of staying stuck',
                'Back while the face labels are showing clears them instead of leaving the player',
            ],
        },
    ],
    '1.0.586': [
        {
            title: 'Playback fix',
            items: [
                'Fixed "This title cannot be played" and stuttering playback: starting a film or episode no longer loads the whole details page (seasons, extras and more) in the background for the cast strip',
                'The cast strip now uses the cast the app already has, and fetches any missing names with one small request 30 seconds into playback',
            ],
        },
    ],
    '1.0.585': [
        {
            title: 'Who\'s on screen (test)',
            items: [
                'New test setting under Playback: when you pause, the player looks at the picture and circles the actors it recognises from the cast photos, with their character',
                'Everything runs on the TV with your own Plex data; it needs Direct Play, and the first pause in a title takes a few seconds while it learns the cast',
                'A readout shows how long each step took, and faces it isn\'t sure of get a dashed circle with its best guess, so we can tune it',
            ],
        },
    ],
    '1.0.584': [
        {
            title: 'Player',
            items: [
                'Cast strip: with the controls showing, press Down again from the play/pause row to see who\'s in the film or episode, without pausing',
                'Episodes show that episode\'s guest stars first, then the show\'s main cast',
                'Left/Right move along it, Up, Down or Back close it, and OK opens that person\'s page (your place is saved)',
            ],
        },
    ],
    '1.0.583': [
        {
            title: 'Continue Watching',
            items: [
                'Continue Watching updates live again: after you watch something, or a new episode lands, it reorders to match Plex without touching Settings',
                'It only holds still while you\'re moving along the row, so cards never jump under the cursor',
            ],
        },
    ],
    '1.0.582': [
        {
            title: 'Continue Watching',
            items: [
                'Continue Watching now matches Plex\'s own order by default, so it shows the same titles as the Plex web app and official apps',
                'Every device switches to Match Plex once; pick another order in Settings → Continue Watching order and it sticks',
            ],
        },
    ],
    '1.0.581': [
        {
            title: 'History',
            items: [
                'New History page in the side menu: everything this profile has watched, newest first, grouped into Today, Yesterday, This week, Earlier this month, then by month',
                'TV shows appear once, dated by the last episode you watched',
                'Hide it with Settings → Show history',
            ],
        },
    ],
    '1.0.580': [
        {
            title: 'Memory',
            items: [
                'Live TV artwork loaded straight from a tuner and stacked studio logos now keep only the most recently used images, so long sessions don\'t keep growing',
            ],
        },
    ],
    '1.0.579': [
        {
            title: 'Speed',
            items: [
                'Library Recommended decodes each new background before swapping it in, like Home, so browsing never stalls on a big image',
                'Clear logos decode off the main thread',
                'The music chip updates once a second instead of four times',
            ],
        },
    ],
    '1.0.578': [
        {
            title: 'Errors',
            items: [
                'Collections, studio and network pages, cast pages and Live TV now show Retry and Back buttons when something fails to load, instead of a line of text with nothing to select',
            ],
        },
    ],
    '1.0.577': [
        {
            title: 'Loading',
            items: [
                'Collections, single playlists, "view all" pages and cast pages show skeletons while they load on TV instead of a blank screen',
            ],
        },
        {
            title: 'Focus',
            items: [
                'Buttons, menus, season tabs, choice sheets, the PIN pad and Live TV now highlight with a white fill and black text, like the nav, instead of an orange ring',
                'The picked season tab is a soft grey when not focused, so only the focused tab is white',
            ],
        },
        {
            title: 'Speed',
            items: [
                'Moving along a season\'s episodes only redraws the two cards that change, not the whole season',
                'Live TV: the info updates on every press, but the big background waits until you stop, so flicking through the guide stays smooth',
                'The performance meter (Settings → Display) now times every remote press on any page',
            ],
        },
    ],
    '1.0.576': [
        {
            title: 'Playlists',
            items: [
                'The Playlists page shows skeleton posters while it loads instead of a blank screen',
            ],
        },
    ],
    '1.0.575': [
        {
            title: 'Playlists',
            items: [
                'Playlists show a cover again: Plex\'s mosaic of the playlist\'s titles when it has no poster of its own',
            ],
        },
    ],
    '1.0.574': [
        {
            title: 'Live TV',
            items: [
                'Guide rows are slightly taller so two-line names have room to breathe',
            ],
        },
    ],
    '1.0.573': [
        {
            title: 'Live TV',
            items: [
                'Guide programme names wrap onto two lines so longer names show in full',
            ],
        },
    ],
    '1.0.572': [
        {
            title: 'Live TV',
            items: [
                'The Live TV banner background is framed higher so faces show instead of shirts',
            ],
        },
    ],
    '1.0.571': [
        {
            title: 'Player',
            items: [
                'The episode details now sit right under a smaller title logo instead of leaving a gap',
            ],
        },
    ],
    '1.0.570': [
        {
            title: 'Player',
            items: [
                'Very wide title logos in the player are smaller still (about a third of their old size)',
            ],
        },
    ],
    '1.0.569': [
        {
            title: 'Player',
            items: [
                'Wide title logos in the player are smaller again, about half their old size',
            ],
        },
    ],
    '1.0.568': [
        {
            title: 'Player',
            items: [
                'Very wide title logos in the player (like Gogglebox) are now sized the same way as on title pages instead of spanning half the screen',
            ],
        },
    ],
    '1.0.567': [
        {
            title: 'Home',
            items: [
                'Continue Watching catches up after you stop watching: it checks Plex again a few seconds later, so finished episodes drop off and progress updates even on slower servers',
            ],
        },
    ],
    '1.0.566': [
        {
            title: 'Screensaver',
            items: [
                'The Continue Watching screensaver now shows each show\'s current background instead of old artwork',
            ],
        },
    ],
    '1.0.565': [
        {
            title: 'Watchlist',
            items: [
                'Pressing Left from the first poster of any Watchlist row now opens the side menu instead of jumping to the row above',
            ],
        },
    ],
    '1.0.564': [
        {
            title: 'Home',
            items: [
                'Each library\'s Recently Added row now sits with that library\'s other rows, in your Library order',
            ],
        },
    ],
    '1.0.563': [
        {
            title: 'Home',
            items: [
                'Library order now sorts Home pins when they load (including collection rows), matching Settings → Layout',
            ],
        },
    ],
    '1.0.562': [
        {
            title: 'Home',
            items: [
                'Library order now places collection pins under the correct library (TV vs Movies and per-library)',
            ],
        },
    ],
    '1.0.561': [
        {
            title: 'Home',
            items: [
                'Library order in Settings now correctly regroups pinned Home rows (including collection pins)',
            ],
        },
    ],
    '1.0.560': [
        {
            title: 'Home',
            items: [
                'Collections that share only a “Streaming” Label no longer merge into one Home row',
            ],
        },
    ],
    '1.0.559': [
        {
            title: 'Common Sense Media',
            items: [
                'Movies use the same Plex Common Sense Media lookup as TV shows (including when the age is only on Plex’s metadata provider)',
            ],
        },
    ],
    '1.0.558': [
        {
            title: 'Common Sense Media',
            items: [
                'TV shows now show the Common Sense Media age rating on the title page and Home spotlight',
            ],
        },
    ],
    '1.0.557': [
        {
            title: 'Common Sense Media',
            items: [
                'Age rating uses the official Common Sense Media check and “age 7+” label style',
            ],
        },
    ],
    '1.0.556': [
        {
            title: 'Home',
            items: [
                'Spotlight description now uses the same width as the title-page synopsis (wider, fewer wrap lines)',
            ],
        },
    ],
    '1.0.555': [
        {
            title: 'Home',
            items: [
                'Spotlight synopsis matches the title-page description width so it wraps onto fewer lines',
            ],
        },
    ],
    '1.0.554': [
        {
            title: 'Home',
            items: [
                'Spotlight synopsis uses the same wider measure as title-page descriptions',
            ],
        },
    ],
    '1.0.553': [
        {
            title: 'Home & title pages',
            items: [
                'Spotlight and title-page meta / synopsis text is a little smaller',
            ],
        },
    ],
    '1.0.552': [
        {
            title: 'Home',
            items: [
                'Common Sense Media age rating now shows in the Home spotlight next to the content rating',
            ],
        },
    ],
    '1.0.551': [
        {
            title: 'Title pages',
            items: [
                'Common Sense Media uses the official open-ring check mark again (not the old closed circle)',
                'The year / runtime / rating row is slightly smaller',
            ],
        },
    ],
    '1.0.550': [
        {
            title: 'Home',
            items: [
                'Spotlight synopsis is one line shorter so studio and streaming logos are not cut off at the top',
            ],
        },
    ],
    '1.0.549': [
        {
            title: 'Title pages',
            items: [
                'Movie and show descriptions are a bit wider so more of the synopsis fits on one line',
            ],
        },
    ],
    '1.0.548': [
        {
            title: 'Title pages',
            items: [
                'Common Sense Media check mark shows again next to the age rating',
            ],
        },
    ],
    '1.0.547': [
        {
            title: 'Actor pages',
            items: [
                'Down on a person\'s filmography now moves through each title instead of jumping to the next decade',
                'Full filmography and on-server catalogues are no longer cut short',
            ],
        },
    ],
    '1.0.546': [
        {
            title: 'Title pages',
            items: [
                'Related-title posters match the Home row size again',
            ],
        },
    ],
    '1.0.545': [
        {
            title: 'Title pages',
            items: [
                'Common Sense Media uses its official icon',
            ],
        },
    ],
    '1.0.544': [
        {
            title: 'Title pages',
            items: [
                'Episode rating chips keep their spacing after the left-align fix',
            ],
        },
    ],
    '1.0.543': [
        {
            title: 'Title pages',
            items: [
                'Episode rating / date chips align to the left of the overview',
            ],
        },
    ],
    '1.0.542': [
        {
            title: 'Home',
            items: [
                'When several episodes of a show arrive together, the spotlight shows the show\'s overview instead of an empty description',
            ],
        },
    ],
    '1.0.541': [
        {
            title: 'Title pages',
            items: [
                'The episode / rating / date / runtime row on title pages is now the same larger size as on the home spotlight',
            ],
        },
    ],
    '1.0.540': [
        {
            title: 'Home',
            items: [
                'Long episode names in the spotlight show about nine more letters before they cut off',
            ],
        },
    ],
    '1.0.539': [
        {
            title: 'Home',
            items: [
                'The spotlight\'s episode / date line is now slightly larger than the description',
            ],
        },
    ],
    '1.0.538': [
        {
            title: 'Display',
            items: [
                '21 app fonts now: added Roboto (Google\'s Android font), Cinzel, Merriweather, Dancing Script, Fredoka, Special Elite (typewriter), Permanent Marker and Bangers (comic)',
                'Outfit was removed (it looked too much like the other sans fonts); if you had it, the app is back on the default font',
            ],
        },
    ],
    '1.0.537': [
        {
            title: 'Display',
            items: [
                'Seven more app fonts with very different styles: Playfair Display (elegant serif), Roboto Slab, JetBrains Mono (monospace), Oswald (condensed), Comfortaa (rounded), Orbitron (futuristic) and Caveat (handwritten)',
            ],
        },
    ],
    '1.0.536': [
        {
            title: 'Display',
            items: [
                'The App font picker now shows every font name in its own font, so you can see each style before choosing',
            ],
        },
    ],
    '1.0.535': [
        {
            title: 'Display',
            items: [
                'New App font setting: choose Inter, Outfit, Nunito, Montserrat, Lexend or Lora (or keep the default). Each choice previews in its own font',
            ],
        },
    ],
    '1.0.534': [
        {
            title: 'Display',
            items: [
                'The clock setting has a new choice, "On, no background": just the time in the corner, without the dark pill',
            ],
        },
    ],
    '1.0.533': [
        {
            title: 'Watchlist',
            items: [
                'The Watchlist page shows a skeleton poster grid while it loads instead of a blank screen',
            ],
        },
    ],
    '1.0.532': [
        {
            title: 'Settings',
            items: [
                'New Home layout tab: library order, home row order and which libraries show on Home now live together in their own tab',
            ],
        },
    ],
    '1.0.531': [
        {
            title: 'Home',
            items: [
                'Collections labelled "Network" are no longer merged into one home row',
            ],
        },
    ],
    '1.0.530': [
        {
            title: 'Settings',
            items: [
                'Settings options highlight like the side menu: a white fill with dark text instead of a ring (toggles keep their orange On)',
            ],
        },
    ],
    '1.0.529': [
        {
            title: 'Settings',
            items: [
                'The settings tabs across the top highlight the same way',
            ],
        },
    ],
    '1.0.528': [
        {
            title: 'Home',
            items: [
                'Small spotlight logos are another 15% bigger',
            ],
        },
    ],
    '1.0.527': [
        {
            title: 'Home',
            items: [
                'Small or square title logos in the home spotlight (like Match of the Day) are shown up to twice as big',
            ],
        },
    ],
    '1.0.526': [
        {
            title: 'Title pages',
            items: [
                'Very wide title logos (like Gogglebox) are shown smaller so they no longer dominate the page; normal logos are unchanged',
            ],
        },
    ],
    '1.0.525': [
        {
            title: 'Menus',
            items: [
                'Renamed the episode play options to "Play all from here" and "Play unwatched only" so the difference is clear',
            ],
        },
    ],
    '1.0.524': [
        {
            title: 'Menus',
            items: [
                'Rate now sits directly under the Resume / Play button in the TV menus',
            ],
        },
    ],
    '1.0.523': [
        {
            title: 'Episodes',
            items: [
                'Holding Select on the episode you\'re viewing now opens the exact same menu as its ⋯ button, including Go to show and Go to season',
            ],
        },
    ],
    '1.0.522': [
        {
            title: 'Episodes',
            items: [
                'Holding Select on an episode now opens the same menu as its ⋯ button: audio, subtitles, file info, refresh metadata and the rest in one place',
            ],
        },
    ],
    '1.0.521': [
        {
            title: 'Libraries',
            items: [
                'Studio and network pages show a skeleton poster grid while they load instead of a blank page',
            ],
        },
    ],
    '1.0.520': [
        {
            title: 'Libraries',
            items: [
                'Fixed studio logos that never appeared (20th Century) and Sony\'s logo losing its detail',
                'A slow or stuck logo now falls back to a plain white version instead of an empty tile',
            ],
        },
    ],
    '1.0.519': [
        {
            title: 'Libraries',
            items: [
                'Studio and network pages now include every label the brand files films under: Disney picks up Walt Disney Pictures, Lucasfilm, Touchstone and more; Prime Video picks up Amazon Studios and Amazon MGM',
                'Studio logos load much faster, and appear instantly after the first time',
            ],
        },
    ],
    '1.0.518': [
        {
            title: 'Libraries',
            items: [
                'White studio logos no longer turn into blank white boxes: solid backgrounds are removed and badges like DC keep their lettering',
            ],
        },
    ],
    '1.0.517': [
        {
            title: 'Libraries',
            items: [
                'Opening a library highlights the tab you land on (Recommended), not the last tab you used',
            ],
        },
    ],
    '1.0.516': [
        {
            title: 'Libraries',
            items: [
                'Studios no longer leaves a huge gap between the Networks and Studios rows',
                'Studio and network logos are white again',
                'The library tabs drop the underline; the current tab is the bright one',
            ],
        },
    ],
    '1.0.515': [
        {
            title: 'Libraries',
            items: [
                'Opening a studio or network from Studios now lists its titles (it was always empty on TV)',
                'Studios loads more reliably on slower servers and offers a retry instead of showing only a few tiles',
                'The library tabs highlight like the side menu: a white pill with dark text',
            ],
        },
    ],
    '1.0.514': [
        {
            title: 'Libraries',
            items: [
                'Studio and network logos keep their original colours instead of being turned white',
                'Movie libraries now show a Networks row on Studios too: Netflix, Prime Video, Apple TV+ and the other streamers your films come from',
            ],
        },
    ],
    '1.0.513': [
        {
            title: 'Libraries',
            items: [
                'Browse shows a skeleton poster grid while it loads, sized to match your grid',
            ],
        },
    ],
    '1.0.512': [
        {
            title: 'Performance',
            items: [
                'Moving through Browse is lighter: title details only load for the poster you stop on, not every poster you pass',
                'The Browse grid scrolls without repainting every poster on each step',
            ],
        },
    ],
    '1.0.511': [
        {
            title: 'Libraries',
            items: [
                'Studios now shows only the big studios, networks and streaming services, biggest first, instead of every studio A–Z',
                'Fixed big names like Warner Bros., Universal and Paramount missing from Studios on large libraries',
            ],
        },
    ],
    '1.0.510': [
        {
            title: 'Libraries',
            items: [
                'Recommended shows skeleton rows while it loads instead of a spinner',
                'Studios loads with placeholder tiles shaped like the studio grid',
            ],
        },
    ],
    '1.0.509': [
        {
            title: 'Libraries',
            items: [
                'The focus ring on the library tabs is no longer clipped at the top of the screen',
            ],
        },
    ],
    '1.0.508': [
        {
            title: 'Libraries',
            items: [
                'Fixed the library header still scrolling away on some TVs; pressing Up to the tabs always brings the header back into view',
            ],
        },
    ],
    '1.0.507': [
        {
            title: 'Libraries',
            items: [
                'The library header now stays fixed on every TV: only the area below it scrolls, so Up from the top row always lands on the tabs',
            ],
        },
    ],
    '1.0.506': [
        {
            title: 'Libraries',
            items: [
                'The library header now really stays pinned on TV (Browse, Collections and Studios), so Up from the top row always lands on a visible tab',
            ],
        },
    ],
    '1.0.505': [
        {
            title: 'Libraries',
            items: [
                'The library name, tabs and Browse toolbar stay pinned at the top; only the posters below scroll',
                'Pressing Up on Studios (and other poster grids) moves up one row instead of jumping to the tabs',
            ],
        },
    ],
    '1.0.504': [
        {
            title: 'Libraries',
            items: [
                'Studios tiles are smaller (four across) with no shadow on the logos',
                'Over 100 more studio, network and streaming logos (Lucasfilm, Touchstone, StudioCanal, FX, Syfy, Crunchyroll, Sky One and more)',
                'Scrolling down through Studios no longer gets stuck on the third row',
            ],
        },
    ],
    '1.0.503': [
        {
            title: 'Libraries',
            items: [
                'Studios is now a grid of wide tiles like Plex\'s Categories: each studio or network logo over a colour-washed backdrop from one of its titles',
                'Studios with a recognised logo come first (no more rows of obscure names), and each brand appears once',
            ],
        },
    ],
    '1.0.502': [
        {
            title: 'Libraries',
            items: [
                'Browse has a cleaner, Plex-style top: the library name and tabs on one line, then sort, Filters and the number of titles',
                'Every filter (genre, year, studio, actor and more, plus Unwatched, In progress, HDR and Duplicates) is in one Filters panel; active filters show as chips you can press to remove',
                'The filter row is no longer cut off at the left edge',
            ],
        },
    ],
    '1.0.501': [
        {
            title: 'TV',
            items: [
                'On View more and other poster grids, Left from the first poster in a row opens the side menu instead of jumping to the row above',
            ],
        },
    ],
    '1.0.500': [
        {
            title: 'Customise',
            items: [
                'New View more card setting: Blurred backdrop (new default), Poster mosaic, Stacked posters or Minimal',
                'The View more card now shows how many more titles are in the row',
            ],
        },
    ],
    '1.0.499': [
        {
            title: 'TV',
            items: [
                'View more opens straight away with the row\'s posters, then fills in the rest (no more blank screen)',
                'The full list is fetched once and shared with the View more card, so it is often instant',
            ],
        },
    ],
    '1.0.498': [
        {
            title: 'Live TV',
            items: [
                'The big panel no longer shows the poster behind it first: the backdrop fades in on its own',
            ],
        },
    ],
    '1.0.497': [
        {
            title: 'Live TV',
            items: [
                'Programme backdrops now come from Plex itself (your Plex sign-in), so they show without any extra setup',
            ],
        },
    ],
    '1.0.496': [
        {
            title: 'Live TV',
            items: [
                'The big panel at the top shows the programme\'s wide backdrop behind it, not a stretched poster, when one can be found',
            ],
        },
    ],
    '1.0.495': [
        {
            title: 'Display',
            items: [
                'Closed side menu: blend into the background (default) or keep the dark panel (Settings → Display)',
            ],
        },
    ],
    '1.0.494': [
        {
            title: 'TV',
            items: [
                'The side menu blends into the background while closed, and turns dark only when you open it',
                'With the side menu set to icons only, opening it no longer pushes the page across',
            ],
        },
    ],
    '1.0.493': [
        {
            title: 'TV',
            items: [
                'The side menu is back to the small rounded pill',
                'Poster corners only changes posters and episode cards, not spacing elsewhere',
            ],
        },
    ],
    '1.0.492': [
        {
            title: 'TV',
            items: [
                'Starts up a little faster: title pages now load in the background after Home is ready',
            ],
        },
    ],
    '1.0.491': [
        {
            title: 'Display',
            items: [
                'Choose which ratings show on title pages: IMDb, Rotten Tomatoes critics, Rotten Tomatoes audience, TMDB and TVDB, each on or off (Settings → Display)',
            ],
        },
    ],
    '1.0.490': [
        {
            title: 'Display',
            items: [
                'Focus ring thickness: thin, normal or thick (Settings → Display)',
            ],
        },
    ],
    '1.0.489': [
        {
            title: 'Display',
            items: [
                'Accent colour now only changes the ring around the poster, episode or setting you are on; everything else keeps its usual colours',
                'The clock is hidden on the Settings pages',
            ],
        },
    ],
    '1.0.488': [
        {
            title: 'Make it yours (Settings → Display)',
            items: [
                'Poster corners: square, slightly rounded or rounded',
                'Text size: small, medium or large (posters keep their size)',
                'Side menu: icons and names, or icons only',
                'Show or hide the clock',
            ],
        },
        {
            title: 'Player (Settings → Playback)',
            items: [
                'Choose how far Left and Right skip: 5, 10, 15, 30 or 60 seconds, set separately',
                'Choose how long the controls stay up: 3, 5, 10 or 15 seconds',
            ],
        },
        {
            title: 'Screensaver',
            items: [
                'New styles: Pan and zoom, and Clock only',
                'Choose when it starts (1 to 30 minutes) and how long each picture stays up',
            ],
        },
    ],
    '1.0.487': [
        {
            title: 'Make it yours',
            items: [
                'The accent colour now also changes the focus ring round posters and episodes, menus, tabs and row markers',
                'New White accent colour',
                'Progress bars always stay orange, whatever accent you pick',
            ],
        },
    ],
    '1.0.486': [
        {
            title: 'Make it yours',
            items: [
                'Accent colour: pick gold, orange, red, pink, purple, blue, teal or green for focus, buttons and progress bars, in the app and the player (Settings → Display)',
                'Navigation sounds: Soft, Click, Pop, Chime or Retro when you move, select and go back. Off unless you turn them on',
            ],
        },
        {
            title: 'Player',
            items: [
                'A new Up Next card: the episode still, season and episode, runtime, a short synopsis and a countdown ring',
            ],
        },
    ],
    '1.0.485': [
        {
            title: 'TV',
            items: [
                'The PIN screen has a solid background, instead of the screen behind showing through split in half',
            ],
        },
    ],
    '1.0.484': [
        {
            title: 'Continue Watching',
            items: [
                'The row re-sorts each time you come back to Home or a library, so what you just watched moves to its place',
                '"Match Plex" puts new episodes where Plex does, instead of at the end',
                'Next Up episodes sort correctly under "Recently watched", "Watched longest ago" and Movies / TV first',
            ],
        },
    ],
    '1.0.483': [
        {
            title: 'TV',
            items: [
                'Focus no longer jumps back for a moment after a screen opens while you are already moving with the remote',
            ],
        },
        {
            title: 'App',
            items: [
                'Information messages show in grey instead of red, so they no longer look like errors',
            ],
        },
    ],
    '1.0.482': [
        {
            title: 'Home',
            items: [
                'Continue Watching on a library page now matches Home (Plex\'s own list, just that library\'s titles)',
            ],
        },
        {
            title: 'TV',
            items: [
                'Home tries again by itself if your rows fail to load, spaced out so a busy server is not overloaded',
            ],
        },
        {
            title: 'Live TV',
            items: [
                'Change channel without leaving the player: CH+ / CH− on the remote, or Up / Down while the controls are hidden',
            ],
        },
    ],
    '1.0.481': [
        {
            title: 'TV',
            items: [
                'Recently Added rows (e.g. "Recently Added in Movies") no longer appear twice on Home',
            ],
        },
    ],
    '1.0.480': [
        {
            title: 'TV',
            items: [
                'Test build: work on repeated Recently Added rows on Home',
            ],
        },
    ],
    '1.0.479': [
        {
            title: 'TV',
            items: [
                'Test build: work on repeated Recently Added rows on Home',
            ],
        },
    ],
    '1.0.478': [
        {
            title: 'Home',
            items: [
                'Continue Watching shows the same list and order as the official Plex apps, including Next Up episodes',
            ],
        },
    ],
    '1.0.477': [
        {
            title: 'App',
            items: [
                'Back to the 1.0.474 build while Continue Watching was reworked',
            ],
        },
    ],
    '1.0.476': [
        {
            title: 'Home',
            items: [
                'Test build: Continue Watching from Plex\'s own list',
            ],
        },
    ],
    '1.0.475': [
        {
            title: 'Home',
            items: [
                'Test build: Continue Watching from Plex\'s own list',
            ],
        },
    ],
    '1.0.474': [
        {
            title: 'TV',
            items: [
                'Match frame rate no longer knocks audio out of sync (uses display mode instead of forced HDMI renegotiation)',
            ],
        },
    ],
    '1.0.473': [
        {
            title: 'TV',
            items: [
                'Plex Home PIN pad feels snappier when entering digits',
            ],
        },
    ],
    '1.0.472': [
        {
            title: 'TV',
            items: [
                'Audio stays in sync more reliably (tunneled playback, fewer HDMI refresh switches, resync after long rebuffers)',
            ],
        },
    ],
    '1.0.471': [
        {
            title: 'TV',
            items: [
                'Play bar seek keeps working after a scrub (no more one-shot seek)',
            ],
        },
    ],
    '1.0.470': [
        {
            title: 'TV',
            items: [
                'Play bar seek works more than once (forward and back)',
            ],
        },
    ],
    '1.0.469': [
        {
            title: 'TV',
            items: [
                'Play bar seek works more than once (forward and back)',
            ],
        },
    ],
    '1.0.468': [
        {
            title: 'Phone',
            items: [
                'Scrollbars stay hidden in the app (WebView chrome too)',
                'Home and library row titles are smaller',
            ],
        },
    ],
    '1.0.467': [
        {
            title: 'TV',
            items: [
                '16:9 hero cards are a little larger',
            ],
        },
    ],
    '1.0.466': [
        {
            title: 'Phone',
            items: [
                '16:9 hero cards and the Home hero are a little larger',
                'Scrollbars stay hidden while you still scroll',
            ],
        },
    ],
    '1.0.465': [
        {
            title: 'TV',
            items: [
                'Theme tunes play once instead of looping',
                'Home billboard descriptions stop after four lines so logos stay clear; the title page still shows the full synopsis',
                'On Now Home billboard uses the show or movie backdrop instead of a stretched poster',
                'Next Home row title sits a little farther below the row above',
                'Home left and right is smoother on TV sticks',
            ],
        },
    ],
    '1.0.464': [
        {
            title: 'TV',
            items: [
                'Theme tunes play once instead of looping',
            ],
        },
    ],
    '1.0.463': [
        {
            title: 'TV',
            items: [
                'Home billboard descriptions stop after four lines so logos stay clear; the title page still shows the full synopsis',
            ],
        },
    ],
    '1.0.462': [
        {
            title: 'TV',
            items: [
                'Home billboard descriptions are no longer cut off mid-sentence',
            ],
        },
    ],
    '1.0.461': [
        {
            title: 'TV',
            items: [
                'On Now Home billboard uses the show or movie backdrop instead of a stretched poster',
                'Next Home row title sits a little farther below the row above',
            ],
        },
    ],
    '1.0.460': [
        {
            title: 'TV',
            items: [
                'Home billboard description text is a little larger',
            ],
        },
    ],
    '1.0.459': [
        {
            title: 'TV',
            items: [
                'Home left and right is smoother on TV sticks: fewer disk writes while scrubbing, less work checking backdrop readiness, and no duplicate title metadata fetches',
            ],
        },
    ],
    '1.0.458': [
        {
            title: 'TV',
            items: [
                'Episode screens show loading placeholders while the season list is fetching',
                'Episode and title pages show season, rating, date, and length as plain text, with pills kept on IMDb and TMDB',
                'Home left and right is lighter on TV sticks',
            ],
        },
    ],
    '1.0.457': [
        {
            title: 'TV',
            items: [
                'Home left and right is lighter: fewer images warm ahead of time, and moving across a row no longer rebuilds the whole page',
            ],
        },
    ],
    '1.0.456': [
        {
            title: 'TV',
            items: [
                'Home up and down is back to the previous row layout',
            ],
        },
    ],
    '1.0.455': [
        {
            title: 'TV',
            items: [
                'Episode screens show loading placeholders in the same size as episode stills while the season list is fetching',
                'Episode and title pages show season, rating, date, and length as plain text, with pills kept on IMDb and TMDB',
            ],
        },
    ],
    '1.0.450': [
        {
            title: 'TV',
            items: [
                'Episode and title pages show season, rating, date, and length as plain text, with pills kept on IMDb and TMDB',
            ],
        },
    ],
    '1.0.449': [
        {
            title: 'TV',
            items: [
                'Episode screens show loading placeholders in the same size as episode stills while the season list is fetching',
            ],
        },
    ],
    '1.0.447': [
        {
            title: 'Home',
            items: [
                'Continue Watching updates after you finish or stop watching, without restarting the app',
            ],
        },
    ],
    '1.0.446': [
        {
            title: 'Home',
            items: [
                'Random rows keep their order while you browse, and only reshuffle when you open Home or pull to refresh',
            ],
        },
    ],
    '1.0.445': [
        {
            title: 'Phone',
            items: [
                'Title pages drop the line of text under the logo that the pills already show',
            ],
        },
    ],
    '1.0.444': [
        {
            title: 'Phone',
            items: [
                'Opening a Recently Added row shows its titles instead of "This library is empty"',
                'The title page button says Watch, in the same font as the TV app',
                'Poster names on Home are a little smaller',
                'Match page colour to artwork can be switched on or off in Settings',
            ],
        },
    ],
    '1.0.443': [
        {
            title: 'Phone',
            items: [
                'Home is poster rows only, like Plex mobile: bigger row titles in the TV font, the server name under library rows, and posters that run to the edge of the screen',
                'Posters show the show and episode (S1 • E1) or the rating and resolution for movies',
                'Title pages have round action buttons and smaller pills, without the IMDb / TMDB / TVDB links',
                'Settings switches line up next to their labels, and the 24-hour clock can be set on phones',
                '"Did you know?" trivia loads more reliably',
            ],
        },
    ],
    '1.0.442': [
        {
            title: 'Playback',
            items: [
                'Updated the video player engine (Media3 1.11) for the latest playback fixes and format support',
            ],
        },
    ],
    '1.0.441': [
        {
            title: 'Playback',
            items: [
                'The audio pill in the player bar shows the channel layout too, for example AC3 5.1 or AAC 2.0',
            ],
        },
    ],
    '1.0.440': [
        {
            title: 'Playback',
            items: [
                'Finishing an episode or movie counts as one play on your server, not three',
                'The player bar shows the video and audio codec (for example HEVC and EAC3) after the resolution',
            ],
        },
    ],
    '1.0.439': [
        {
            title: 'Playback',
            items: [
                'Finished episodes no longer show the last part left to watch when your server is slow to keep up',
            ],
        },
    ],
    '1.0.437': [
        {
            title: 'Playback',
            items: [
                'Playback no longer starts paused when the OK press that opened the player is released inside it',
                'A paused player stops sending your server a progress update every second, which could slow or stall busy servers',
            ],
        },
    ],
    '1.0.436': [
        {
            title: 'Playback',
            items: [
                'TV episodes start playing instead of opening paused from leftover Play/OK or show theme audio',
            ],
        },
        {
            title: 'Subtitles',
            items: [
                'Movie and episode pages follow your Subtitles setting: with Always on, a full subtitle track is picked (and played) instead of showing Off',
                'Playback errors now say what actually failed (for example a connection reset), to help track down Direct Play problems',
            ],
        },
    ],
    '1.0.434': [
        {
            title: 'App',
            items: [
                'Updated for current Google Play Android requirements (Android 7 or newer)',
            ],
        },
    ],
    '1.0.433': [
        {
            title: 'People',
            items: [
                'Actor profiles use the matching person for bio, dates, and filmography instead of mixing in someone with a similar name',
            ],
        },
    ],
    '1.0.432': [
        {
            title: 'Home',
            items: [
                'On Now can be moved in Settings → Home row order, with Continue Watching and Recently Added',
            ],
        },
    ],
    '1.0.431': [
        {
            title: 'Home',
            items: [
                'On Now posters on Home show Tunarr artwork instead of Poster Not Found',
            ],
        },
    ],
    '1.0.430': [
        {
            title: 'Home',
            items: [
                'On Now posters on Home load Tunarr artwork over http on the LAN (they used to stay blank on https)',
                'Pressing an On Now card on TV Home starts the channel instead of opening a details page',
            ],
        },
    ],
    '1.0.427': [
        {
            title: 'Continue Watching',
            items: [
                'More Continue Watching orders (Settings → Home): Z to A, Oldest released, Watched longest ago, Recently added, Almost finished, Just started, Least time left, Movies first and TV shows first',
                'Remove from Continue Watching now really removes it on your Plex server, so it no longer comes back when Home reloads',
            ],
        },
    ],
    '1.0.426': [
        {
            title: 'Live TV',
            items: ['The Guide has a small gap between shows in each channel row'],
        },
    ],
    '1.0.425': [
        {
            title: 'Live TV',
            items: [
                'The Live TV billboard shows much more about each programme: age rating, times, length, genres, picture quality, season and episode, a New tag for premieres, the summary and who stars in it',
                'The Guide billboard now shows the summary too, and minutes left sit beside the progress bar',
            ],
        },
    ],
    '1.0.424': [
        {
            title: 'Live TV',
            items: [
                'New Live TV look: a big billboard for whatever you are on (live badge, minutes left, summary, progress, poster)',
                'On Now shows a poster for every channel, then an Up next row; OK on an On Now poster starts the channel',
                'Remote: Down from Guide / On Now goes straight to the first programme; Up and Down in the guide move to what is on at the same time on the next channel',
                'Programme posters show properly (episodes showed the channel logo), and channel names no longer repeat the number',
            ],
        },
    ],
    '1.0.423': [
        {
            title: 'Live TV',
            items: [
                'Live TV channels play again (they stopped with ERROR_CODE_IO_BAD_HTTP_STATUS): the stream now asks your server for the live feed under the same name the tune used',
            ],
        },
    ],
    '1.0.422': [
        {
            title: 'Subtitles',
            items: [
                'PGS subtitles stay on when the stream transcodes (for example 720p): they are burned into the picture, because HLS cannot carry PGS',
            ],
        },
        {
            title: 'Player',
            items: [
                'The black loading screen now says Playback is starting..., not Loading the next episode',
                'Seeking while transcoding works again, forwards and backwards: the picture holds for a moment, then plays from where you seeked to instead of carrying on from before',
            ],
        },
    ],
    '1.0.421': [
        {
            title: 'Player',
            items: [
                'The bottom bar now shows three matching pills in the centre: Direct Play, resolution, and the subtitle format in use (PGS, SRT, and so on)',
                'The subtitle pill hides when subtitles are Off',
            ],
        },
    ],
    '1.0.420': [
        {
            title: 'Subtitles',
            items: [
                'PGS tracks now show in Select Subtitles, labelled like English (PGS), including when Plex only tags them as S_HDMV/PGS',
                'This app tells Plex it can Direct Play PGS and VobSub, so those tracks are no longer hidden from the list',
            ],
        },
    ],
    '1.0.415': [
        {
            title: 'Subtitles',
            items: [
                'PGS, VobSub and DVB subtitles now Direct Play: the TV draws them itself like Plex does, so no more transcoding the whole film for subtitles',
                'The subtitle picked in Plex for a film or episode is used by default, and the movie page shows it instead of Off',
                'Settings → Burn-in → Image still burns picture subtitles in, for TVs that draw them badly',
            ],
        },
    ],
    '1.0.414': [
        {
            title: 'Trailers',
            items: [
                'While a trailer plays behind a movie or show page, an arrow pulses at the top. Press Up from the Watch row to watch it full screen, carrying straight on with no buffering',
                'Full screen: OK pauses, Back or Down goes back to the page',
            ],
        },
    ],
    '1.0.413': [
        {
            title: 'Live TV',
            items: [
                'Live TV channels now play: the stream goes through your server the same way Plex does it',
                'The guide shows each channel’s name and logo from your server, with its programmes',
            ],
        },
    ],
    '1.0.412': [
        {
            title: 'Track picker',
            items: [
                'The Select Subtitles / Select Audio box on TV is much taller, and the focused row no longer ends up half cut off while you scroll',
                'The chosen track has a tick instead of a filled row, so it no longer looks like a second focus ring',
            ],
        },
    ],
    '1.0.411': [
        {
            title: 'Subtitles',
            items: [
                'Picking a PGS or other picture subtitle (like English Forced) now plays that track. Before, only SRT choices were kept',
                'Subtitle lists show the format, e.g. English Forced (PGS) or English (SRT)',
                'Forced subtitles turn on even when the film only has them as PGS',
            ],
        },
    ],
    '1.0.410': [
        {
            title: 'Movie pages',
            items: [
                'Movie pages on TV show the file and track pills (resolution, codecs, audio and subtitles) at the end of the Watch row, the same as episodes',
            ],
        },
    ],
    '1.0.409': [
        {
            title: 'Fixes',
            items: [
                'Search shows matching shows and movies first, then people, then episodes',
                'On episode and season pages the show logo no longer overlaps the network logo above it',
            ],
        },
    ],
    '1.0.408': [
        {
            title: 'Lighter billboard',
            items: [
                'Settings → Display → Lighter billboard: for slower TV sticks, the Home art switches instantly instead of fading, keeps one background colour and loads a smaller image',
                'Home art now finishes decoding before it swaps in, so the swap frame is lighter on every device',
            ],
        },
    ],
    '1.0.407': [
        {
            title: 'Smoother rows',
            items: [
                'Moving up and down rows on Home and library homes does about half the work: only the new row slides in, and the background colour changes in a few steps instead of repainting the whole screen every frame',
                'The performance meter now also notices the Android Remove animations setting',
            ],
        },
    ],
    '1.0.406': [
        {
            title: 'Diagnostics',
            items: [
                'Settings → Display → Performance meter shows how smooth each row change is (slowest frame and dropped frames), with test switches to hide the billboard art or the poster grow',
            ],
        },
    ],
    '1.0.405': [
        {
            title: 'Performance',
            items: [
                'Moving up and down between rows on Home and library pages is much smoother: the rows either side are built while the remote is still, so a press only slides them into place',
                'Long-press menus are only created when you open one, so each row has far less to set up',
                'The billboard waits for a row to finish sliding before changing its picture and colour, so the TV is not doing everything at once',
                'Library pages hold off loading artwork while you are still moving, like Home',
            ],
        },
        {
            title: 'Look',
            items: [
                'Long-press and options menus use the same font as the clock on every page',
            ],
        },
    ],
    '1.0.400': [
        {
            title: 'Live TV',
            items: [
                'Live channels play through your Plex server, instead of trying to reach the tuner directly (which failed with a connection error)',
            ],
        },
    ],
    '1.0.399': [
        {
            title: 'Live TV',
            items: [
                'The Guide now asks your Plex server for the right guide, so programmes and channel names should appear',
                'Watching a channel finds the live stream in Plex’s reply, and tries each of the channel’s ids if the first is refused',
            ],
        },
    ],
    '1.0.398': [
        {
            title: 'Live TV',
            items: [
                'New Live TV in the sidebar when your Plex server has a DVR (Tunarr, HDHomeRun or similar): a Guide with channels, logos and a now line, plus an On Now row',
                'The Guide reads programmes straight from your Plex Media Server’s guide, so it matches what Plex shows',
                'Pick a programme for its details, then Watch to tune the channel',
            ],
        },
    ],
    '1.0.395': [
        {
            title: 'Playback',
            items: [
                'The "Select version" box matches the new Resume box: the title’s artwork and logo, and one row per file showing its resolution, video / HDR / audio formats and bitrate',
            ],
        },
    ],
    '1.0.394': [
        {
            title: 'Playback',
            items: [
                'The "Resume playback?" box is redesigned: the title’s artwork and logo, a progress bar with where you left off and the time left, and Resume, Start over and close in one row',
            ],
        },
    ],
    '1.0.393': [
        {
            title: 'Look',
            items: [
                'The titles and details under Extras use the same font as the rest of the title page',
            ],
        },
    ],
    '1.0.392': [
        {
            title: 'Player',
            items: [
                'Next to the time, the player shows how far ahead it has buffered (for example "42s buffered"); on a long film the band on the seek bar is too short to see',
            ],
        },
    ],
    '1.0.391': [
        {
            title: 'Player',
            items: [
                'The selected play and settings buttons are no longer cut off at the edges when they grow',
            ],
        },
    ],
    '1.0.390': [
        {
            title: 'Player',
            items: [
                'The seek bar shows how far ahead the video has buffered, as a lighter band past the playhead',
            ],
        },
    ],
    '1.0.389': [
        {
            title: 'Look',
            items: [
                'The Trailer button and the cast names and roles on title pages use the same font as Resume and Start from beginning',
            ],
        },
    ],
    '1.0.388': [
        {
            title: 'Player',
            items: [
                'Much easier to see where you are with the remote: the selected button turns solid white and grows a little, and the seek bar thickens with a bigger, glowing handle when it is selected',
            ],
        },
    ],
    '1.0.387': [
        {
            title: 'Profiles',
            items: [
                'Picking a profile gets you to Home much faster: the server that worked last time is checked first, and a slow or offline server no longer holds everything up (it joins when it answers)',
            ],
        },
    ],
    '1.0.386': [
        {
            title: 'Player',
            items: [
                'The badge at the bottom now shows what is really happening: Direct Play, Direct Stream, or what Plex is transcoding (for example "Transcoding video, audio, subs")',
                'It no longer says Direct Play when the player has switched to a transcode',
                'The close button under the clock is gone; Back closes the player',
            ],
        },
    ],
    '1.0.385': [
        {
            title: 'Episodes',
            items: [
                'On an episode or season page, the watched button marks only the episode you are on. Marking a whole season or show is in the season and show menus',
                'The E1, E2… badges on episode cards use the same font as the clock',
            ],
        },
    ],
    '1.0.384': [
        {
            title: 'Player',
            items: [
                'A resolution badge (4K, 1080p, 720p…) sits next to Direct Play, showing what is actually playing; both badges are centred at the bottom',
                'The title and episode line in the top left use the same font as the clock on Home',
            ],
        },
    ],
    '1.0.383': [
        {
            title: 'Look',
            items: [
                'The info line on Home, the info and score pills, the video / audio / subtitle pills and the Cast & Crew heading on episode pages all use the clock font',
            ],
        },
    ],
    '1.0.382': [
        {
            title: 'Look',
            items: [
                'The Watched pill on Home and the episode name under the logo on episode pages use the same font as the clock',
            ],
        },
    ],
    '1.0.381': [
        {
            title: 'Performance',
            items: [
                'The app starts faster again: Settings, library browsing, people pages and the web player now load after Home instead of before it',
                'Working out the billboard colour uses a small copy of the artwork instead of a full-size one, so moving around Home uses less memory',
                'The clock updates once a minute instead of every second',
            ],
        },
    ],
    '1.0.380': [
        {
            title: 'Home',
            items: [
                'The billboard keeps up better when you move between posters: the artwork and the fade colour change faster',
            ],
        },
    ],
    '1.0.379': [
        {
            title: 'Home',
            items: [
                'The billboard fade no longer flashes brighter for a moment when it changes colour between titles: it now eases straight to the new colour',
            ],
        },
    ],
    '1.0.378': [
        {
            title: 'Look',
            items: [
                'Studio, network and streaming service logos no longer have a drop shadow either',
            ],
        },
    ],
    '1.0.377': [
        {
            title: 'Look',
            items: [
                'Title logos no longer have a drop shadow behind them, on Home, title pages and the screensaver',
            ],
        },
    ],
    '1.0.376': [
        {
            title: 'Title pages',
            items: [
                'Episode and season pages show the same info pills as shows and movies (episode, rating, air date, runtime, scores), following the episode you are on',
            ],
        },
    ],
    '1.0.375': [
        {
            title: 'Title pages',
            items: [
                'The info pills (rating, year, runtime, scores) have bigger text, so they are easier to read on a TV',
                'Play, Resume, Start and Start from beginning use the same font as the clock',
            ],
        },
    ],
    '1.0.374': [
        {
            title: 'Home',
            items: [
                'No more hard line under the first row while the billboard changes: the artwork now fades smoothly into the background',
            ],
        },
        {
            title: 'Search',
            items: [
                'Search is redesigned: a compact A–Z keyboard on the left, results on the right as you type',
                'With nothing typed, search shows everything you have searched before, plus the titles you opened from search; pick one to search it again, or clear the history',
                'Right from the keyboard goes straight into the results, and Left or Back returns to the key you were on',
            ],
        },
    ],
    '1.0.373': [
        {
            title: 'Performance',
            items: [
                'Styles that were defined twice are now defined once, so the app has less to load and match on every screen, with no change to how anything looks',
            ],
        },
    ],
    '1.0.372': [
        {
            title: 'Performance',
            items: [
                'Moving between titles on Home is smoother on slower devices: the billboard colour now cross-fades instead of redrawing the whole screen on every frame',
                'The app’s stylesheet is about a third smaller, so screens update with less work',
            ],
        },
    ],
    '1.0.371': [
        {
            title: 'Performance',
            items: [
                'The app starts faster: it now loads about a third as much code before Home, with other languages and the web video player fetched only when needed',
                'Opening a title is lighter on slower devices: the backdrop fade and the season tabs no longer use costly graphics effects, with the same look',
            ],
        },
    ],
    '1.0.370': [
        {
            title: 'Home',
            items: [
                'The row peeking in at the bottom of Home now reaches the bottom of the screen, with everything above it in the same place',
            ],
        },
    ],
    '1.0.369': [
        {
            title: 'Home',
            items: [
                'The rows on Home sit back in their original place, with the next row peeking in at the bottom as before',
            ],
        },
    ],
    '1.0.368': [
        {
            title: 'Home',
            items: [
                'The rows on Home are back in their usual place; only the bottom row now runs on to the edge of the screen',
            ],
        },
    ],
    '1.0.367': [
        {
            title: 'Home',
            items: [
                'The row peeking at the bottom of Home now runs to the bottom edge of the screen instead of stopping short',
            ],
        },
    ],
    '1.0.366': [
        {
            title: 'Home',
            items: [
                'Hide spoilers no longer blurs show posters on Home — only an unwatched episode’s own still image is blurred',
            ],
        },
    ],
    '1.0.365': [
        {
            title: 'TV',
            items: [
                'Who’s watching?: the selected profile just gets the orange ring round its picture, no extra box',
            ],
        },
    ],
    '1.0.364': [
        {
            title: 'TV',
            items: [
                'Make Home yours: switching a server on or off keeps the focus on that server instead of jumping to Continue',
            ],
        },
    ],
    '1.0.363': [
        {
            title: 'Home',
            items: [
                'The billboard fade reaches further across, so the title, details and description stay easy to read on bright artwork',
            ],
        },
    ],
    '1.0.362': [
        {
            title: 'TV',
            items: [
                'Make Home yours: Continue gets a white outline when selected, and the remote can reach Clear all / Heart all',
            ],
        },
    ],
    '1.0.361': [
        {
            title: 'TV',
            items: [
                'A restyled "Who’s watching?" profile picker to match sign-in and the PIN pad: big round avatars, no boxes',
            ],
        },
    ],
    '1.0.360': [
        {
            title: 'Sign in',
            items: [
                'The first-run setup is redesigned: bold library cards with hearts, a live count, Heart all, over the poster wall',
            ],
        },
    ],
    '1.0.359': [
        {
            title: 'TV',
            items: [
                'A simpler Plex Home PIN pad: round number keys, four dots, no border — it signs in on the 4th digit',
            ],
        },
    ],
    '1.0.358': [
        {
            title: 'Sign in',
            items: [
                'A brand-new sign-in screen: a moving poster wall, a bold headline and a clear Sign in with Plex button',
            ],
        },
    ],
    '1.0.357': [
        {
            title: 'Sign in',
            items: [
                'Sign in is Plex only — the StreamPilot portal option is gone',
                'The sign-in button uses the same font as the clock',
            ],
        },
    ],
    '1.0.356': [
        {
            title: 'Home',
            items: [
                'After signing in, choose which servers to use and heart the libraries you want on Home — like the Plex app',
                'Settings → Home → Libraries on Home: an empty heart keeps that library’s pinned collections and Recently Added off Home (Home still follows what is pinned in Plex)',
            ],
        },
    ],
    '1.0.355': [
        {
            title: 'Multiple servers',
            items: [
                'With more than one Plex server, a poster no longer shows or opens a different title from another server that happens to share its ID',
            ],
        },
    ],
    '1.0.354': [
        {
            title: 'TV',
            items: [
                'The audio and subtitle chips on an episode show what will actually play — your choice for the show (e.g. subtitles Off), then your language and subtitle settings',
            ],
        },
    ],
    '1.0.353': [
        {
            title: 'Movies & shows',
            items: [
                'Top Cast and guest stars run all the way to the edge of the screen instead of stopping short',
            ],
        },
    ],
    '1.0.352': [
        {
            title: 'Home',
            items: [
                'Rows with 16:9 hero covers load much faster, stay cached, and the artwork is smooth instead of jagged',
            ],
        },
    ],
    '1.0.351': [
        {
            title: 'Home',
            items: [
                'Continue Watching on Latest released ranks shows by their newest aired episode, so a show that just aired something comes first',
                'The billboard details line stays on one row — a long episode title is shortened instead of pushing the rating down',
            ],
        },
    ],
    '1.0.350': [
        {
            title: 'TV',
            items: [
                'The billboard details line has a separator between episode, title, date and length',
            ],
        },
        {
            title: 'Home',
            items: [
                'Continue Watching sorted by Latest released puts newly arrived titles and episodes in their place instead of at the end',
            ],
        },
    ],
    '1.0.349': [
        {
            title: 'Home',
            items: [
                'Continue Watching no longer brings back something you just finished, or shows it with old progress',
            ],
        },
    ],
    '1.0.348': [
        {
            title: 'TV',
            items: [
                'Opening the app highlights the first Continue Watching card, ready to play',
            ],
        },
    ],
    '1.0.347': [
        {
            title: 'Movies & shows',
            items: [
                'With Trailer preview on, Trailer opens the trailer playing behind the page full screen, carrying on from where it was',
            ],
        },
    ],
    '1.0.346': [
        {
            title: 'TV',
            items: [
                'Opening a title from Home keeps the backdrop already on screen — no reload',
                "Home's billboard fade takes each title's colour (Artwork tint), so the title page opens in the same colour",
                'The backdrop stays exactly in place as the title page opens',
            ],
        },
    ],
    '1.0.345': [
        {
            title: 'Playback',
            items: [
                'ASS/SSA subtitles Direct Play again and show on screen instead of playing without subs',
                'When the next episode starts on its own, the finished one leaves Continue Watching straight away',
            ],
        },
        {
            title: 'TV',
            items: [
                'Press and hold on an episode opens its menu again',
            ],
        },
    ],
    '1.0.344': [
        {
            title: 'Movies & shows',
            items: [
                'Title pages open with the artwork and fade already in place instead of fading up from black',
                'No more second reload after a title page opens',
            ],
        },
    ],
    '1.0.343': [
        {
            title: 'TV Home',
            items: [
                'Holding a direction moves at a steady pace, and the top billboard waits until you stop instead of loading every title you pass',
                'The billboard text and artwork change with a quick, simple fade',
                'Faster row changes',
            ],
        },
    ],
    '1.0.342': [
        {
            title: 'TV Home',
            items: [
                'Smoother row changes on slower TV sticks: less is drawn and loaded while a row slides in',
            ],
        },
    ],
    '1.0.341': [
        {
            title: 'Speed',
            items: [
                'Images are cached on your device like the official Plex app: anything you\'ve seen loads instantly, even after restarting',
                'Up / down on TV Home reacts the moment you press, with less work on each move',
            ],
        },
    ],
    '1.0.340': [
        {
            title: 'TV Home',
            items: [
                'Moving up and down rows is quicker and more responsive',
                'Rows now slide in from the direction you moved instead of swapping instantly',
                'Home rows load sooner: posters are fetched for the rows near you first instead of every row at once',
            ],
        },
    ],
    '1.0.339': [
        {
            title: 'Movies & shows',
            items: [
                'Title pages load much more smoothly: posters, episode images and cast photos are fetched ahead of time and fade in instead of popping',
                'The artwork and page colour no longer jump into place after the page opens',
                'Cast rows run all the way to the edge of the screen',
            ],
        },
    ],
    '1.0.338': [
        {
            title: 'Movies & shows',
            items: [
                'Theme tunes play again on movie, show, season and episode pages (turn them off in Settings → Display → Play theme tunes)',
            ],
        },
    ],
    '1.0.337': [
        {
            title: 'Playback',
            items: [
                'New Away quality: a separate quality for when you\'re away from home or on mobile data',
                'New Auto-lower quality when buffering (off by default): steps the quality down by itself instead of asking',
            ],
        },
        {
            title: 'Shows',
            items: [
                'Hide spoilers per show from the long-press menu: unwatched episodes get a blurred image and no summary',
            ],
        },
        {
            title: 'Movies & shows',
            items: [
                'New Trailer preview (off by default): the trailer quietly plays behind the artwork after a few seconds',
            ],
        },
    ],
    '1.0.336': [
        {
            title: 'Home',
            items: [
                'Home is live: new episodes and movies slide into the rows as soon as Plex adds them, without reloading',
                'Continue Watching and watched ticks update when you stop watching on another device',
            ],
        },
        {
            title: 'TV',
            items: [
                'The screensaver hides the side menu',
                'Back, Select or any button closes the screensaver and leaves you exactly where you were',
            ],
        },
    ],
    '1.0.335': [
        {
            title: 'Playback',
            items: [
                'ASS and other in-file text subtitles show on Direct Play again, on the exact track you picked',
                'OpenSubtitles results show the file name, and picking one downloads it and plays it',
                'Subtitles use the same regular-weight font as Plex',
                'Subtitle size now goes down to 50%',
                'The airdate (or a movie\'s year) shows on its own line under the title in the player',
                'Up Next and Skip Intro / Skip Credits match the player settings style',
                'Moving to the next episode updates the details under the title',
            ],
        },
        {
            title: 'TV',
            items: [
                'Settings reorganised into Home, Playback, Audio & Subtitles, Display, Screensaver and Account',
                'New "Sign me in automatically" (Settings → Account) skips the PIN when the app opens',
                'Episode pages show the selected audio (e.g. English EAC3 5.1) and subtitles next to the file info',
                'Season tabs and the clock use a lighter, Plex-style font',
                'The long-press menu scrolls as you move down it',
                'Slightly bigger cast photos',
            ],
        },
        {
            title: 'Dates & rows',
            items: [
                'Dates use the full month, e.g. October 21, 2026',
                'New Date format setting with 9 styles, including 21st October 2026',
                'Episode cards show their airdate, and upcoming dates are orange',
                'New Row marker setting: 10 shapes before row titles, including the classic bar, or none',
            ],
        },
        {
            title: 'Sign-in',
            items: [
                'Phones sign in with one tap on Plex\'s own page, with no code to type',
                'A wrong Plex Home PIN now says so and clears the entry',
                'No more entering your PIN twice on first sign-in',
            ],
        },
        {
            title: 'Phone',
            items: [
                'Home layout fixed: the top bar no longer shows content behind it, and rows don\'t scroll up and down',
                'Rows below Continue Watching load reliably on slower connections, and the hero loads faster',
                'Pull down on Home to refresh',
            ],
        },
        {
            title: 'Speed',
            items: [
                'Seasons open faster',
            ],
        },
    ],
    '1.0.310': [
        {
            title: 'Home',
            items: [
                'Hub requests retry once on a slow server, with a longer timeout — fewer empty rows on startup',
                'Play-button icon before each row title instead of the yellow bar',
                'Play icon pulses while skeleton rows are loading',
            ],
        },
        {
            title: 'Libraries',
            items: [
                'Skeleton poster rows while the library home loads, instead of a spinning circle',
            ],
        },
    ],
    '1.0.298': [
        {
            title: 'Home (TV)',
            items: [
                'A collection labeled Hero or Heroes shows as a 16:9 row',
            ],
        },
    ],
    '1.0.297': [
        {
            title: 'Home (TV)',
            items: [
                'Back from a title highlights the show or movie you just opened',
            ],
        },
    ],
    '1.0.296': [
        {
            title: 'Home (TV)',
            items: [
                'Heros and Heroes rows use the Plex 16:9 cover, not the backdrop',
            ],
        },
    ],
    '1.0.295': [
        {
            title: 'Home (TV)',
            items: [
                'Home and library backdrops move up so the subject sits closer to the top',
            ],
        },
    ],
    '1.0.294': [
        {
            title: 'Home (TV)',
            items: [
                'Home and library backdrops sit higher in the frame',
            ],
        },
    ],
    '1.0.293': [
        {
            title: 'Home (TV)',
            items: [
                'Rows labeled Heros or Heroes use the Plex 16:9 hero poster instead of the backdrop',
            ],
        },
    ],
    '1.0.292': [
        {
            title: 'Home (TV)',
            items: [
                'Recently Added TV rows fill with the other shows in that library after a bulk add',
            ],
        },
    ],
    '1.0.291': [
        {
            title: 'Home (TV)',
            items: [
                'Bulk-adding a show no longer leaves Recently Added as a single poster. The rest of that library stays on the row',
            ],
        },
    ],
    '1.0.290': [
        {
            title: 'Home (TV)',
            items: [
                'Recently Added rows keep the rest of the library when one show was added in a big batch',
            ],
        },
    ],
    '1.0.289': [
        {
            title: 'Home (TV)',
            items: [
                'Title logos, details, and the description sit higher so they clear the row name',
            ],
        },
    ],
    '1.0.288': [
        {
            title: 'Home (TV)',
            items: [
                'The row name sits above its posters again',
                'Moving between rows keeps the focus ring with the row',
                'Recently Added stays as one row per library, with your Plex pins, from the first paint',
                'Settings can switch the corner clock between 24-hour and 12-hour',
            ],
        },
    ],
    '1.0.287': [
        {
            title: 'Home (TV)',
            items: [
                'The row name sits under the title logo and description, with a clear gap',
            ],
        },
    ],
    '1.0.286': [
        {
            title: 'Home (TV)',
            items: [
                'Title logos and description sit higher so they stay clear of the row name',
            ],
        },
    ],
    '1.0.285': [
        {
            title: 'Home (TV)',
            items: [
                'Title details sit above the row name instead of overlapping it',
            ],
        },
    ],
    '1.0.284': [
        {
            title: 'Home (TV)',
            items: [
                'Title logos, details, and the backdrop sit a little higher so they no longer cover the row name',
            ],
        },
    ],
    '1.0.283': [
        {
            title: 'Home (TV)',
            items: [
                'Home posters stay on every row. They are already there when you move, with no blank cards and no pop-in',
            ],
        },
    ],
    '1.0.282': [
        {
            title: 'Home (TV)',
            items: [
                'Home rows always load first. Last visit appears immediately, then Plex fills the pins. The current and next row backgrounds start right away so changing rows does not wait',
            ],
        },
        {
            title: 'Playback (TV)',
            items: [
                'Leaving playback returns to Home or the title page instead of a black screen',
            ],
        },
    ],
    '1.0.281': [
        {
            title: 'Playback (TV)',
            items: [
                'Playback keeps a larger buffer, so brief network hiccups no longer stall the picture for a few seconds',
            ],
        },
    ],
    '1.0.280': [
        {
            title: 'Home (TV)',
            items: [
                'Backgrounds are 1080p so Plex is not overloaded',
                'Posters load at 90% quality',
                'Opening a title stops the row preload so the logo, background, and episodes can load',
            ],
        },
    ],
    '1.0.279': [
        {
            title: 'Home (TV)',
            items: [
                'Posters appear whole, instead of filling in halfway',
                'The background, logo, and description update sooner when you move along a row',
            ],
        },
    ],
    '1.0.278': [
        {
            title: 'Home (TV)',
            items: [
                'Coming back to Home starts each row on its first poster',
                'Apple TV and HBO logos are white, and the DC logo is blue',
            ],
        },
    ],
    '1.0.277': [
        {
            title: 'Home (TV)',
            items: [
                'Backgrounds load the full-quality picture first, instead of a soft preview',
            ],
        },
    ],
    '1.0.276': [
        {
            title: 'Home (TV)',
            items: [
                'Home loads the rows pinned in Plex again, instead of stopping at Continue Watching and Watchlist',
            ],
        },
    ],
    '1.0.275': [
        {
            title: 'Home (TV)',
            items: [
                'Moving back to a row keeps the show you were on in the same place',
                'The Continue Watching screensaver uses the shows on that row',
                'Continue Watching backgrounds use the full-quality picture',
            ],
        },
    ],
    '1.0.274': [
        {
            title: 'Home (TV)',
            items: [
                'Home reliably loads the collections currently pinned in Plex',
                'Episodes from one show added within 24 hours appear as one Recently Added card',
            ],
        },
    ],
    '1.0.273': [
        {
            title: 'Home (TV)',
            items: [
                'Home, library Recommended, and Browse show their first rows sooner',
                'Scrolling a row stays on each show instead of jumping ahead',
            ],
        },
    ],
    '1.0.272': [
        {
            title: 'Home (TV)',
            items: [
                'Home shows every row Plex has pinned, and loads them again each time you come back',
                'Recently Added lists every episode, so a big add to one show fills the row',
            ],
        },
        {
            title: 'Playback',
            items: [
                'Resume stays on the open file. A second Plex session no longer starts on top of it',
            ],
        },
    ],
    '1.0.271': [
        {
            title: 'Home (TV)',
            items: [
                'Recently watched Continue Watching puts the show you just finished at the front of the row',
                'Resuming an episode starts playback, and previous and next show up',
                'The next episode shows that it is loading instead of sitting on a blank screen',
            ],
        },
    ],
    '1.0.270': [
        {
            title: 'Home (TV)',
            items: [
                'Continue Watching uses the same full-quality background as the show page',
            ],
        },
    ],
    '1.0.269': [
        {
            title: 'Home (TV)',
            items: [
                'Continue Watching uses the current background after you change it in Plex',
            ],
        },
    ],
    '1.0.268': [
        {
            title: 'Home (TV)',
            items: [
                'Continue Watching uses the current background after you change it in Plex',
            ],
        },
    ],
    '1.0.267': [
        {
            title: 'Home (TV)',
            items: [
                'The screensaver clock stays still',
                'Settings can shift the clock on each slide for OLED screens',
            ],
        },
    ],
    '1.0.266': [
        {
            title: 'Home (TV)',
            items: [
                'The screensaver uses the background currently set in Plex, including after you change a movie like Wonka',
            ],
        },
    ],
    '1.0.265': [
        {
            title: 'Home (TV)',
            items: [
                'Search episodes sit further apart',
                'Episodes are listed in season order',
                'The side menu stays the height of its items when Search opens',
            ],
        },
    ],
    '1.0.264': [
        {
            title: 'Home (TV)',
            items: [
                'Search episodes wrap into a grid and scroll down',
                'Each episode shows its own picture and its own name',
                'Recent searches stay fully on screen, and popular searches sit underneath',
            ],
        },
    ],
    '1.0.263': [
        {
            title: 'Home (TV)',
            items: [
                'Search puts the name under each show, movie, and episode',
                'Episode results use that episode’s image',
                'Shows, movies, and episodes each sit in their own row',
            ],
        },
    ],
    '1.0.262': [
        {
            title: 'Home (TV)',
            items: [
                'The search box and keyboard are a little smaller, so more of the rows fit',
                'Search rows stay fully on screen, and recent searches keep the finished word',
                'What’s New lists the last 10 versions',
            ],
        },
    ],
    '1.0.261': [
        {
            title: 'Home (TV)',
            items: [
                'Search shows Movies under TV Shows',
                'The first row title and the first poster stay fully on screen',
            ],
        },
    ],
    '1.0.260': [
        {
            title: 'Home (TV)',
            items: [
                'The search bar stays on screen while you type',
                'Down from the keyboard moves through the rows, and back up again',
            ],
        },
    ],
    '1.0.259': [
        {
            title: 'Home (TV)',
            items: [
                'Search opens an on-screen keyboard you can move with the remote',
                'Screensaver slides are shuffled, whichever art source you picked',
                'Screensaver backgrounds are sharper, and the clock shifts a little each slide',
            ],
        },
    ],
    '1.0.258': [
        {
            title: 'Home (TV)',
            items: [
                'A show with no network logo uses its studio logo, then a streaming logo',
                'The screensaver uses the show’s current background after you change it in Plex',
            ],
        },
    ],
    '1.0.257': [
        {
            title: 'Player (TV)',
            items: [
                'Holding seek forward or back keeps stepping through the file',
            ],
        },
    ],
    '1.0.256': [
        {
            title: 'Player (TV)',
            items: [
                'Seeking stays on the current file instead of buffering into a new stream',
            ],
        },
    ],
    '1.0.255': [
        {
            title: 'Player (TV)',
            items: [
                'The episode page no longer flashes through while the player is opening',
            ],
        },
    ],
    '1.0.254': [
        {
            title: 'Player (TV)',
            items: [
                'Starting a title no longer pauses itself or switches off Direct Play',
            ],
        },
    ],
    '1.0.253': [
        {
            title: 'Player (TV)',
            items: [
                'Pause and play work again after you pause',
                'Previous and next episode buttons are back beside play',
            ],
        },
    ],
    '1.0.252': [
        {
            title: 'Player (TV)',
            items: [
                'Resume starts the file playing, then jumps to the saved time, so Direct Play no longer sticks on one frame',
            ],
        },
    ],
    '1.0.251': [
        {
            title: 'Player (TV)',
            items: [
                'Playback is restored to the 1.0.210 player',
            ],
        },
    ],
    '1.0.250': [
        {
            title: 'Player (TV)',
            items: [
                'Start and resume use the 1.0.220 Direct Play path again',
            ],
        },
    ],
    '1.0.249': [
        {
            title: 'Player (TV)',
            items: [
                'Resume Direct Plays the original file again instead of transcoding',
            ],
        },
    ],
    '1.0.248': [
        {
            title: 'Player (TV)',
            items: [
                'Resume starts a stream at the saved time instead of seeking inside the file, which was sticking on that frame',
            ],
        },
    ],
    '1.0.247': [
        {
            title: 'Home (TV)',
            items: [
                'Continue Watching keeps the season poster after you leave an episode',
            ],
        },
    ],
    '1.0.246': [
        {
            title: 'Player (TV)',
            items: [
                'Resume starts from the saved position. Starting in the middle of a file no longer sticks on that frame',
            ],
        },
    ],
    '1.0.245': [
        {
            title: 'Player (TV)',
            items: [
                'If a movie or episode sticks on the first frame, playback switches to a stream this TV can play, and play/pause starts it again',
            ],
        },
    ],
    '1.0.244': [
        {
            title: 'Player (TV)',
            items: [
                'Previous and next episode buttons sit on either side of play/pause',
            ],
        },
    ],
    '1.0.243': [
        {
            title: 'Player (TV)',
            items: [
                'The playback line shows the episode name (S1 · E4 · Episode title), not the show name again',
            ],
        },
    ],
    '1.0.242': [
        {
            title: 'Home (TV)',
            items: [
                'Moving between titles updates the backdrop and description right away, without waiting on a metadata lookup',
                'Pinned rows show up with the rest of Home instead of waiting on the slower recommendation lookups',
            ],
        },
        {
            title: 'Player (TV)',
            items: [
                'Up next / Watch credits appears at the credits marker or about two minutes before the end — whichever is sooner',
                'Hold left/right to keep seeking; it no longer drops repeats while the stream restarts',
                'Pause stays paused when you pause and play several times in a row',
                'Returning from an episode no longer leaves a long black screen before the episode page',
            ],
        },
    ],
    '1.0.241': [
        {
            title: 'Home (TV)',
            items: [
                'What’s New shows the last three app versions in order (e.g. 1.0.241 → 1.0.240 → 1.0.239)',
            ],
        },
    ],
    '1.0.240': [
        {
            title: 'Home (TV)',
            items: [
                'Pressing Home in the side nav while already on Home jumps back to Continue Watching at the top',
                'What’s New panel uses more of the screen — scroll with Up/Down for the full list',
            ],
        },
    ],
    '1.0.239': [
        {
            title: 'Home (TV)',
            items: [
                'Restored 1.0.229-era image loading — posters and cast art use working Plex image URLs again (post-229 blank-art experiments removed)',
                'Home keeps posters warm in memory for ~3 minutes so scrolling back up a row stays snappy; a Plex cover swap changes the URL stamp so new art loads immediately',
                'Continue Watching also warms episode stills and detail backdrops in the background so opening an episode feels ready',
                'Back from a title returns focus to the Continue Watching poster you opened (no more jumping to a different show)',
                '“Because you watched” rows show again at the bottom of Home when the setting is on',
            ],
        },
    ],
    '1.0.238': [
        {
            title: 'Home (TV)',
            items: [
                'Continue Watching pulls the live show poster from Plex (no more stuck Netflix / old art after you swap posters)',
                'Recently Added TV shows SxxExx, episode title and synopsis — OK opens that episode (same as Plex)',
                'Optional season posters on Recently Added (show posters stay the default)',
                'Screensaver: pick the art pool in Settings (Continue Watching, Watchlist, Recommended, Trending, Popular, New releases, Recently added, Most watched, Something new, Completely random)',
                'Screensaver cycles in random order and shows the chosen pool name above the clock',
            ],
        },
        {
            title: 'Player (TV)',
            items: [
                'Up next card is usable with the remote (OK / left-right) instead of opening the OSD',
                'Back on Up next (or when playback has ended) returns straight to the episode overview — no blank wait through credits',
            ],
        },
    ],
    '1.0.215': [
        {
            title: 'Details (TV)',
            items: [
                'Related Shows now includes genre rows from this show’s library (e.g. Drama, Reality)',
                'Optional: skip the seasons page for single-season shows (Settings → Titles, off by default)',
                'Shuffle stays as an icon chip; Shuffle unwatched lives in the ⋯ menu',
                'Show and movie synopses show in full — no mid-sentence cutoff',
            ],
        },
        {
            title: 'Home (phone)',
            items: [
                'Home loads faster — first paint no longer waits on every pinned row and brand lookup',
                'Tighter spacing between rows so less empty space between shelves',
            ],
        },
    ],
    '1.0.190': [
        {
            title: 'Player settings',
            items: [
                'In-player Settings cog matches Plex playback options: subtitle look, burn-in, sync delay, night mode, frame rate, passthrough, and media info',
                'Skip intro/credits: Off, Manual, or Automatic; rewind on resume; audio boost; cinema trailer count 0–5',
                'Subtitle auto-sync when the server has voice analysis; otherwise greyed out with manual delay still available',
            ],
        },
    ],
    '1.0.185': [
        {
            title: 'Player',
            items: [
                'Minimal playback chrome: clearlogo + episode meta, remaining time, and when the title ends',
                'All quality / audio / subtitle / playback options live in a Settings tree behind the cog',
                'Left/Right seek ±10s with on-screen flash; hold to scrub continuously',
                'Satoshi type on the player and on Home / library titles',
            ],
        },
    ],
    '1.0.183': [
        {
            title: 'Home & playback',
            items: [
                'Idle screensaver on Home cycles Continue Watching art with a large clock in the bottom left',
                'Shuffle unwatched for shows and seasons',
                'If playback buffers for a while, you can lower quality in one tap',
            ],
        },
    ],
    '1.0.182': [
        {
            title: 'Playback',
            items: [
                'Sleep timer: after 1–2 more episodes, or stop at credits (plus the existing timed / end-of-episode options)',
                'Play unwatched from here on episode menus — skips later watched episodes and continues into the next season',
                'A/V delay remembered per show; brief Direct Play / Transcode chip when playback starts',
                'More like this at credits when there is no next episode (or after Watch credits)',
            ],
        },
    ],
    '1.0.181': [
        {
            title: 'Playback',
            items: [
                'After an episode ends, Back works again during the next-episode handoff (no multi-minute black screen trap)',
                'Autoplay-next returns to the app immediately instead of lingering on a black player window',
            ],
        },
    ],
    '1.0.180': [
        {
            title: 'Home',
            items: [
                'Disney+ and Universal billboard logos render white on dark stills (easier to read)',
                'Home spot synopsis and cast no longer clip mid-line above the poster row',
            ],
        },
    ],
    '1.0.179': [
        {
            title: 'Home',
            items: [
                'Far more billboard logos: hub rows now always pull TMDB ids (studio text alone used to skip them)',
                'If TMDB has no studio/network mark, fall back to the streaming service logo (Netflix, Disney+, …)',
            ],
        },
    ],
    '1.0.178': [
        {
            title: 'Home',
            items: [
                'Billboards use real studio logos from TMDB (Marvel red plate, Universal globe, …) — not plain text labels',
                'Movies pick the production studio listed on TMDB and map it to bundled logo art',
            ],
        },
    ],
    '1.0.177': [
        {
            title: 'Home',
            items: [
                'Marvel Studios and other dark studio wordmarks invert to white on billboards again',
                'Major studio logos (Disney, Warner, Universal, …) ship in the APK so more movies show a mark without TMDB CDN',
            ],
        },
    ],
    '1.0.175': [
        {
            title: 'Home',
            items: [
                'Network logos (Channel 4, BBC, …) render on Fire TV / Android again — text SVGs were blank in WebView; billboards resolve Plex Network marks immediately',
            ],
        },
    ],
    '1.0.174': [
        {
            title: 'Home',
            items: [
                'TV logos follow Plex Network tags (same as Advanced Filters) — Gogglebox shows Channel 4, not a Netflix Label/watch-provider',
            ],
        },
    ],
    '1.0.173': [
        {
            title: 'Home',
            items: [
                'TV logos follow Plex Network tags (same as Advanced Filters) — Gogglebox shows Channel 4, not a Netflix Label/watch-provider',
            ],
        },
    ],
    '1.0.172': [
        {
            title: 'Home',
            items: [
                'TV logos follow Plex Network tags (same as Advanced Filters) — Gogglebox shows Channel 4, not a Netflix Label/watch-provider',
            ],
        },
    ],
    '1.0.171': [
        {
            title: 'Home',
            items: [
                'Home and library rows pull Plex Network tags (Channel 4, ITVX, …) so billboard logos match the same filters as Plex',
            ],
        },
    ],
    '1.0.170': [
        {
            title: 'Home',
            items: [
                'Continue Watching episodes (e.g. Gogglebox) load the show network again — Channel 4 / BBC were missing before',
            ],
        },
    ],
    '1.0.169': [
        {
            title: 'Home',
            items: [
                'Movies show studio logos; TV shows show network logos — maximum coverage without wrong streamer badges',
            ],
        },
    ],
    '1.0.164': [
        {
            title: 'Home',
            items: [
                'Channel 4 / BBC shows no longer show Netflix when a watch-provider lists them — broadcaster wins',
            ],
        },
    ],
    '1.0.163': [
        {
            title: 'Home',
            items: [
                'Discovery+ mark keeps the coloured D icon with white “discovery+” text',
            ],
        },
    ],
    '1.0.162': [
        {
            title: 'Home',
            items: [
                'Prime Video / Netflix exclusives show the streamer mark (Amazon Studios → Prime); full synopsis no longer clipped by a fixed-height panel',
            ],
        },
    ],
    '1.0.161': [
        {
            title: 'Home',
            items: [
                'Studio / network logos are always white on the billboard; full description text (no mid-sentence cut-off)',
            ],
        },
    ],
    '1.0.157': [
        {
            title: 'Home',
            items: [
                'Discovery+ mark is text-only (no icon) so it reads cleanly as white on dark art',
            ],
        },
    ],
    '1.0.156': [
        {
            title: 'Home',
            items: [
                'TV logos prefer the broadcast network (Channel 4, BBC, …) over “also on Netflix” watch-provider badges',
            ],
        },
    ],
    '1.0.155': [
        {
            title: 'Home',
            items: [
                'More titles show studio/network logos — Channel 4 / ITVX / BBC / Netflix and movies that only had IMDb IDs in Plex',
            ],
        },
    ],
    '1.0.154': [
        {
            title: 'Home',
            items: [
                'Marvel Studios (and similar filled-colour marks) keep brand colours — forced white was turning MARVEL into a blank block',
            ],
        },
    ],
    '1.0.152': [
        {
            title: 'Home',
            items: [
                'Studio / network logos above titles are forced white on dark art (Paramount and other black marks were invisible before)',
            ],
        },
    ],
    '1.0.151': [
        {
            title: 'Home',
            items: [
                'Major UK/US brands in the logo catalog — ITVX, BBC, Channel 4/5, CBeebies, Sky Originals, Netflix, Disney+, Prime, Paramount+, Discovery+, NBC, CBS, Cartoon Network, Pixar, and more',
            ],
        },
    ],
    '1.0.150': [
        {
            title: 'Settings',
            items: [
                'New Titles toggle: Studio / network logos — turn off the streaming, studio, and network marks above titles (on by default)',
            ],
        },
    ],
    '1.0.149': [
        {
            title: 'Home',
            items: [
                'Channel 4 / Netflix and other network logos above Continue Watching titles — UK Channel 4 is in the catalog, and episodes use the parent show’s network (not a broken episode TMDB id)',
            ],
        },
    ],
    '1.0.148': [
        {
            title: 'Home',
            items: [
                'Studio logos show on far more movies — plain white marks (no broken duotone), TMDB ids on home rows, and studio preferred over streaming for films',
            ],
        },
    ],
    '1.0.147': [
        {
            title: 'Home',
            items: [
                'Many more titles show a studio or streaming logo — better name matching, TMDB studio fallback, and retry if an image fails',
            ],
        },
    ],
    '1.0.146': [
        {
            title: 'Home',
            items: [
                'Streaming / studio / network logo now appears above the clearlogo on the Home focus spotlight (not only on title details)',
            ],
        },
    ],
    '1.0.144': [
        {
            title: 'Details',
            items: [
                'Brand logo above the clearlogo is fixed — studio/network tags resolve again, and marks stay visible on dark art',
            ],
        },
    ],
    '1.0.143': [
        {
            title: 'Details',
            items: [
                'One brand logo above the title clearlogo — streaming first, then studio, then network (never more than one)',
            ],
        },
    ],
    '1.0.142': [
        {
            title: 'Browse',
            items: [
                'Long-press menu now lists Mark Watched and Mark Unwatched separately (movies, shows, seasons, episodes)',
                'Add to Watchlist sits near the top of the context menu — episodes and seasons add the parent show',
            ],
        },
    ],
    '1.0.141': [
        {
            title: 'Watch Together',
            items: [
                'Friends join from Settings → Connection → Join Watch Together, then enter your invite code',
                'Everyone must use the same StreamPilot portal URL; each person plays from their own Plex library',
            ],
        },
    ],
    '1.0.140': [
        {
            title: 'Watch Together',
            items: [
                'Settings → Connection lets you add or change your StreamPilot portal URL without signing out',
                'Portal URL is required for Watch Together when you use Plex-direct sign-in',
            ],
        },
    ],
    '1.0.138': [
        {
            title: 'Watch Together',
            items: [
                'Watch the same title with friends — play, pause, and seek stay in sync over your StreamPilot portal',
                'Works with portal sign-in and Plex-direct when the app has a StreamPilot portal URL',
            ],
        },
        {
            title: 'Browse',
            items: [
                'Up from the top Browse row reaches filters or the Recommended/Browse/Collections tabs (no dead end)',
                'Back from a title keeps the poster or View more control you opened from',
            ],
        },
        {
            title: 'Search',
            items: [
                'Back steps results → search field → clears search (no longer opens the side menu while search is open)',
                'Up/Down between search result groups and the search field works again',
            ],
        },
        {
            title: 'Watchlist & Playlists',
            items: [
                'Opening Watchlist or Playlists lands the orange ring on the first poster',
                'Empty and error states are remote-friendly with a focused Back action',
                'Playlist titles open correctly — Select no longer did nothing on playlist items',
            ],
        },
        {
            title: 'Navigation',
            items: [
                'Library names in the side menu load more reliably — failed refreshes no longer wipe the list, and a slow server is retried',
                'Libraries show an orange warning when their Plex server is offline (like the official app)',
            ],
        },
    ],
    '1.0.137': [
        {
            title: 'Libraries',
            items: [
                'Continue Watching is back on Library Recommended — section On Deck is fetched like the portal, not only when /hubs/sections includes it',
            ],
        },
    ],
    '1.0.136': [
        {
            title: 'Home',
            items: [
                'Continue Watching is back — On Deck is no longer dropped when pinned collection rails load',
                'Pinned Plex collections always load on Home (empty shells are filled every refresh, not only on a lucky full pass)',
            ],
        },
    ],
    '1.0.126': [
        {
            title: 'Playback',
            items: [
                'EAC3 / Dolby Digital Plus Direct Plays like official Plex — no more AAC audio convert; AC3/EAC3 never need Bitstream (that is TrueHD/DTS only)',
            ],
        },
    ],
    '1.0.125': [
        {
            title: 'Playback',
            items: [
                'Resume matches official Plex audio again — Direct Play selects the safe track (AC3/AAC), not default TrueHD/DTS; remux only if seek truly stalls',
            ],
        },
    ],
    '1.0.124': [
        {
            title: 'Browse',
            items: [
                'Short Select on Home opens the title again — context menu is long-press only',
            ],
        },
    ],
    '1.0.123': [
        {
            title: 'Playback',
            items: [
                'Prefer Direct Play/Stream again — resume no longer forces HLS; TrueHD/DTS without Bitstream uses an AC3/AAC track instead of audio transcode',
            ],
        },
    ],
    '1.0.122': [
        {
            title: 'Details',
            items: [
                'Episode cards play like Watch/Resume for that episode (resume dialog, no “play from here” queue)',
            ],
        },
    ],
    '1.0.121': [
        {
            title: 'Browse',
            items: [
                'Leaving playback returns to the screen you started from (Home stays Home — no jump into the movie library)',
            ],
        },
    ],
    '1.0.120': [
        {
            title: 'Playback',
            items: [
                'Fix play stuck paused after open — toggle uses play-when-ready, re-prepares after stream swap, debounce OK/click',
            ],
        },
    ],
    '1.0.119': [
        {
            title: 'Playback',
            items: [
                'Seek on unseekable Direct Play always remuxes to HLS (fixes play dying after scrub / resume)',
                'Bitstream audio (TrueHD/DTS) Direct Play is opt-in — avoids MediaCodec crashes on TVs without passthrough',
            ],
        },
    ],
    '1.0.118': [
        {
            title: 'Playback',
            items: [
                'Fix hard crash when opening play with burn-in / non–Direct Play AV prefs (defer prepare until stream rebuild)',
                'Safer stream swaps: stop ExoPlayer before replacing media; keep DP→HLS fallback stage across native retries',
            ],
        },
    ],
    '1.0.117': [
        {
            title: 'Details',
            items: [
                'Episode row no longer scrolls E1 under the left clip — full card + ring visible',
            ],
        },
    ],
    '1.0.116': [
        {
            title: 'Details',
            items: [
                'Episode zoom no longer overlaps neighbors; E1 flush with Watch and clear of the Watch button',
            ],
        },
    ],
    '1.0.115': [
        {
            title: 'Details',
            items: [
                'First episode card stays level with Watch (left-origin zoom + ring pad; no previous-card peek)',
            ],
        },
    ],
    '1.0.114': [
        {
            title: 'Details',
            items: [
                'Selected episode cards zoom again (center scale + orange ring; gutter peek still fixed)',
            ],
        },
    ],
    '1.0.113': [
        {
            title: 'Details',
            items: [
                'Episode focus ring visible again (inset ring was hidden under the artwork)',
            ],
        },
    ],
    '1.0.112': [
        {
            title: 'Details',
            items: [
                'Episode row no longer inherits the home poster gutter — previous cards stay off-screen when you scroll',
            ],
        },
    ],
    '1.0.111': [
        {
            title: 'Details',
            items: [
                'Episode focus no longer scales (no overlapping neighbors) and previous cards cannot peek',
            ],
        },
    ],
    '1.0.110': [
        {
            title: 'Details',
            items: [
                'Episode row flush fix actually sticks (APK styles no longer leave a previous-card peek)',
            ],
        },
    ],
    '1.0.109': [
        {
            title: 'Details',
            items: [
                'Removed the native New Episode tag on episode cards',
                'Episode row no longer peeks the previous card when you step left or right',
            ],
        },
    ],
    '1.0.108': [
        {
            title: 'Details',
            items: [
                'Episode row no longer peeks the previous card when you step left or right',
            ],
        },
    ],
    '1.0.107': [
        {
            title: 'Playback',
            items: [
                'Direct Play rules match between portal and the app (codec, subs, passthrough)',
                'Quality / seek rebuilds are steadier; failed streams step DP → HLS → 1080p',
                'Image subtitles show a Burning… overlay with Cancel while Plex burns them in',
            ],
        },
        {
            title: 'Phone',
            items: [
                'Larger transport and quality chips on phone; settings and long-press menus are easier to tap',
            ],
        },
    ],
    '1.0.106': [
        {
            title: 'Libraries',
            items: [
                'Library Recommended loads much faster after the first open — collection labels are cached instead of re-fetched every time',
            ],
        },
    ],
    '1.0.105': [
        {
            title: 'Home',
            items: [
                'Kometa and ColleXions labels are ignored for home-row merging (use a themed label like Halloween to merge)',
            ],
        },
    ],
    '1.0.104': [
        {
            title: 'Home',
            items: [
                'Pinned collections that share the same Plex Label merge into one home row titled with that label',
            ],
        },
    ],
    '1.0.103': [
        {
            title: 'Home',
            items: [
                'View More poster shelf fills the whole tile and only uses titles that are not already on that row',
            ],
        },
    ],
    '1.0.102': [
        {
            title: 'Home',
            items: [
                'View More tiles show a faded poster shelf from that row behind the button',
            ],
        },
    ],
    '1.0.101': [
        {
            title: 'Home',
            items: [
                'Every home row ends with a View More tile — Recently Added opens months of titles, other rows open the full collection',
            ],
        },
    ],
    '1.0.100': [
        {
            title: 'Playback',
            items: [
                'Switching Original ↔ 720p after a rewind no longer sticks on the transcode',
                'Quality changes reuse one Now Playing session instead of spawning ghosts',
                'Direct and burned-in subtitles no longer stack while the stream switches',
            ],
        },
    ],
    '1.0.99': [
        {
            title: 'Home',
            items: [
                'Focused-title description is no longer cut off mid-line',
            ],
        },
    ],
    '1.0.98': [
        {
            title: 'TV',
            items: [
                'Opening an episode from Continue Watching focuses it with the orange ring again',
            ],
        },
    ],
    '1.0.97': [
        {
            title: 'TV',
            items: [
                'Episode Left/Right is snappier — especially when holding or tapping quickly',
            ],
        },
    ],
    '1.0.96': [
        {
            title: 'TV',
            items: [
                'Holding Left/Right on episode cards no longer bounces between two episodes',
            ],
        },
    ],
    '1.0.95': [
        {
            title: 'TV',
            items: [
                'Audio / subtitle picker focus ring is no longer clipped at the edges',
            ],
        },
    ],
    '1.0.94': [
        {
            title: 'TV',
            items: [
                'Back works again — one press no longer opens then instantly closes the side menu',
                'Library Back reaches the tab row on Recommended, then Home on the next press',
            ],
        },
    ],
    '1.0.93': [
        {
            title: 'Home',
            items: [
                'Row title fade is smoother — no more bounce before the swap',
            ],
        },
    ],
    '1.0.92': [
        {
            title: 'TV',
            items: [
                'Clock hides while the item options sheet is open',
            ],
        },
    ],
    '1.0.91': [
        {
            title: 'Home',
            items: [
                'Row-to-row title fade no longer gets cancelled when focus lands on the new row',
            ],
        },
    ],
    '1.0.90': [
        {
            title: 'Library',
            items: [
                'Recommended clearlogo and synopsis sit back in their usual spot above the poster row',
            ],
        },
    ],
    '1.0.89': [
        {
            title: 'Playback',
            items: [
                'Seeking while transcoding clears the old session (timeline + transcoder) before starting the next — fewer ghost Now Playing rows',
            ],
        },
    ],
    '1.0.88': [
        {
            title: 'Playback',
            items: [
                'Seeking while transcoding no longer spawns a pile of ghost Now Playing sessions',
            ],
        },
    ],
    '1.0.87': [
        {
            title: 'Episodes',
            items: [
                'Episode hub feels closer to Plex: focused cards scale up, the rail eases between titles, and episode art / title / summary crossfade with focus',
            ],
        },
    ],
    '1.0.86': [
        {
            title: 'Details',
            items: [
                'Start from beginning uses the same pill shape as Resume',
            ],
        },
    ],
    '1.0.85': [
        {
            title: 'Details',
            items: [
                'Down from an episode card goes to Resume instead of jumping back to the first episode',
            ],
        },
    ],
    '1.0.84': [
        {
            title: 'Details',
            items: [
                'Select Audio / Subtitles / Version dialogs no longer show page text bleeding through',
            ],
        },
    ],
    '1.0.83': [
        {
            title: 'Playback',
            items: [
                'Text subtitles (SRT/ASS) Direct Play again instead of burning a transcode — seeking stays smooth',
                'Image subtitles (PGS/VobSub) still burn-in when selected',
            ],
        },
    ],
    '1.0.82': [
        {
            title: 'Home',
            items: [
                'Title block only fades on up/down row changes — left/right focus swaps instantly',
            ],
        },
    ],
    '1.0.81': [
        {
            title: 'Home',
            items: [
                'Smoother title-block fade when changing Home rows (less overlap / stutter)',
            ],
        },
    ],
    '1.0.80': [
        {
            title: 'Home',
            items: [
                'Title block drifts off the top of the screen more slowly when you change Home rows',
            ],
        },
    ],
    '1.0.79': [
        {
            title: 'Home',
            items: [
                'Title block now travels fully off the top of the screen when you move to the next row',
            ],
        },
    ],
    '1.0.78': [
        {
            title: 'Home',
            items: [
                'Title block fades up like Plex when you move to the next Home row',
            ],
        },
    ],
    '1.0.77': [
        {
            title: 'Home',
            items: [
                'Loading skeleton matches the Home stage (backdrop, title block, rails) and shimmers while waiting',
            ],
        },
    ],
    '1.0.76': [
        {
            title: 'Playback',
            items: [
                'Fixed Unable to start player caused by missing PiP / Chapters button wiring',
            ],
        },
    ],
    '1.0.75': [
        {
            title: 'Playback',
            items: [
                'Direct Play failures on TV fall back to Plex HLS instead of showing Playback failed',
            ],
        },
    ],
    '1.0.74': [
        {
            title: 'Libraries',
            items: [
                'Recommended shows a simple spinner while loading instead of poster skeletons',
            ],
        },
    ],
    '1.0.73': [
        {
            title: 'Browse',
            items: [
                'Filter focus rings no longer clip on the dropdown chips',
            ],
        },
    ],
    '1.0.72': [
        {
            title: 'Browse',
            items: [
                'Filters closer to Plex: actor, director, writer, producer, label, network, HDR, and duplicates',
                'Filter dropdowns and toggles match the Recommended / Browse / Collections pill shape',
            ],
        },
    ],
    '1.0.71': [
        {
            title: 'Libraries',
            items: [
                'Recommended shows a poster-row loading hint instead of a blank stage',
            ],
        },
    ],
    '1.0.70': [
        {
            title: 'Navigation',
            items: [
                'Sidebar icons line up in one vertical column across Home, Libraries, Settings, and Switch User',
            ],
        },
    ],
    '1.0.69': [
        {
            title: 'Browse',
            items: [
                'Filters match Plex: decade, year, rating, resolution, studio/network, country, collection, audio & subtitle language',
                'More sort options: title Z–A, critic rating, duration, resolution',
                'Clock is hidden on Browse so it stays out of the way of the A–Z bar',
            ],
        },
    ],
    '1.0.68': [
        {
            title: 'Plex Home',
            items: [
                'Switch User PIN keypad fits fully on TV — 0, Del, and OK are no longer cut off',
            ],
        },
    ],
    '1.0.67': [
        {
            title: 'Branding',
            items: [
                'New StreamPilot speed logo across the app, splash, and launcher icons',
                'Loading screen drops the orange glow and whooshes the logo into center',
            ],
        },
    ],
    '1.0.66': [
        {
            title: 'Plex Home',
            items: [
                'Switch User lists every Home profile with the correct name and avatar (not the Home title)',
            ],
        },
    ],
    '1.0.65': [
        {
            title: 'Browse',
            items: [
                'A–Z jumps into the full title list at that letter, with previous letters above and next letters below',
            ],
        },
    ],
    '1.0.64': [
        {
            title: 'Libraries',
            items: [
                'Back from a library row focuses Recommended/Browse/Collections; Back again returns Home',
            ],
        },
    ],
    '1.0.63': [
        {
            title: 'Libraries',
            items: [
                'Down moves focus to the next Recommended row in one press',
                'Recommended / Browse / Collections pills match the clock shape',
            ],
        },
    ],
    '1.0.62': [
        {
            title: 'Libraries',
            items: [
                'Heros / Heroes collection labels render as widescreen rows on Library Recommended (same as Home)',
            ],
        },
    ],
    '1.0.61': [
        {
            title: 'UI',
            items: [
                'Watched shows as an orange pill on Home/Library stage',
                'Recommended / Browse / Collections tabs match the clock pill shape',
            ],
        },
    ],
    '1.0.60': [
        {
            title: 'Libraries',
            items: [
                'Down between Recommended rows keeps the focus ring on the next row (no blank beat)',
            ],
        },
    ],
    '1.0.59': [
        {
            title: 'Libraries',
            items: [
                'Down from Recommended/Browse/Collections moves focus onto the poster row again',
            ],
        },
    ],
    '1.0.58': [
        {
            title: 'UI',
            items: [
                'Clock pill background is more see-through',
            ],
        },
    ],
    '1.0.57': [
        {
            title: 'Home',
            items: [
                'Hold Select tip goes away for good after you leave Home (no need to find Got it)',
            ],
        },
    ],
    '1.0.56': [
        {
            title: 'Libraries',
            items: [
                'Recommended no longer flashes “empty” while hubs load',
                'Library Recommended uses the same TV stage layout as Home (backdrop, one active row, next-row peek)',
            ],
        },
    ],
    '1.0.55': [
        {
            title: 'Fixes',
            items: [
                'What’s New Continue button takes remote focus so you can dismiss it',
            ],
        },
    ],
    '1.0.54': [
        {
            title: 'Playback',
            items: [
                'Leaving playback (Back or finished) returns to the movie/episode overview instead of a blank black Home pause',
                'Autoplay still chains to the next episode without flashing Home',
            ],
        },
    ],
    '1.0.53': [
        {
            title: 'Browse',
            items: [
                'Focus returns to the same poster after you leave a title or finish playback',
                'Home warms sooner from cache so cold starts feel faster',
                'Empty rows no longer show View All',
            ],
        },
        {
            title: 'Playback',
            items: [
                'Still watching prompt is adjustable in Settings',
                'Back dismisses Up Next so you can watch credits',
                'Audio track picker works from the native player OSD',
                'Remembered file/version choice per title',
            ],
        },
        {
            title: 'Menus',
            items: [
                'Hold Select tip on Home (once)',
                'Mark season watched from an episode menu',
                'Go to show / season pinned higher for episodes',
            ],
        },
    ],
};

export const ApkWhatsNew: React.FC = () => {
    const { t } = useDiscoverI18n();
    const version = useMemo(() => getPlexClientAppVersion() || '', []);
    const [open, setOpen] = useState(false);
    const tvNativeNotes = isNativeHomeSupported();
    const buttonRef = useRef<HTMLButtonElement>(null);
    const releases = useMemo(() => recentWhatsNewReleases(version, 10), [version]);
    const seenKey = useMemo(() => currentNotesSeenKey(version), [version]);

    useEffect(() => {
        if (!version || !releases.length) return;
        // Fingerprint of the note cards — reappears when they change, not on every APK bump.
        if (readApkWhatsNewSeen() === seenKey) return;
        setOpen(true);
    }, [releases.length, seenKey, version]);

    useEffect(() => {
        if (!open || tvNativeNotes) return undefined;
        const focusContinue = () => {
            const btn = buttonRef.current
                || document.querySelector<HTMLElement>('[data-tv-whats-new-primary="1"]');
            if (!btn) return false;
            try {
                btn.focus({ preventScroll: true });
            } catch {
                btn.focus();
            }
            return document.activeElement === btn;
        };
        // Native Home holds the Android focus on first launch: hand it to the page so the dialog gets the keys.
        void nativeHomeReleaseFocus().then(focusContinue);
        focusContinue();
        let attempts = 24;
        const timer = window.setInterval(() => {
            if (focusContinue() || attempts-- <= 0) window.clearInterval(timer);
        }, 40);
        // For as long as it is open: native Home finishing its first load can take the remote back (the page then
        // still shows Continue focused, but the WebView has lost Android focus and the keys go to the rows behind).
        const guard = window.setInterval(() => {
            const inside = !!(document.activeElement as HTMLElement | null)?.closest?.('[data-tv-whats-new="1"]');
            if (inside && document.hasFocus()) return;
            void nativeHomeReleaseFocus().then(focusContinue);
        }, 400);
        const onFocusIn = (event: FocusEvent) => {
            const target = event.target as HTMLElement | null;
            if (target?.closest?.('[data-tv-whats-new="1"]')) return;
            focusContinue();
        };
        document.addEventListener('focusin', onFocusIn, true);
        return () => {
            window.clearInterval(timer);
            window.clearInterval(guard);
            document.removeEventListener('focusin', onFocusIn, true);
        };
    }, [open, tvNativeNotes]);

    const dismiss = () => {
        writeApkWhatsNewSeen(seenKey);
        setOpen(false);
    };
    const dismissRef = useRef(dismiss);
    dismissRef.current = dismiss;

    // Phone (beta setting "Native phone screens"): the notes are drawn by the native dialog; the web modal below stays mounted, hidden.
    const phoneNative = (isPhoneUi() && readPlayerSettings().nativePhoneUi === true && isNativePhoneHomeSupported()) || tvNativeNotes;
    const [nativeShown, setNativeShown] = useState(false);
    useEffect(() => {
        if (!phoneNative || !open || !releases.length) {
            void nativePhoneDialogHide();
            setNativeShown(false);
            return undefined;
        }
        const spec = {
            tv: tvNativeNotes,
            accent: getComputedStyle(document.documentElement).getPropertyValue('--color-plex').trim() || '247 198 0',
            eyebrow: t('mediaPlayerPage.apkWhatsNewTitle'),
            title: version,
            latest: 'Latest',
            button: t('mediaPlayerPage.apkWhatsNewContinue'),
            releases: releases.map((release) => ({
                version: release.version,
                showVersion: releases.length > 1,
                latest: release.version === releases[0]?.version,
                sections: release.sections,
            })),
        };
        void nativePhoneDialogShow(JSON.stringify(spec)).then((ok) => { if (ok) setNativeShown(true); });
        const off = onNativePhoneDialogAction(() => dismissRef.current());
        return () => off();
    }, [phoneNative, open, releases, version, t]);
    useEffect(() => () => { void nativePhoneDialogHide(); }, []);

    if (!open || !releases.length) return null;

    const modal = (
        <div
            className="fixed inset-0 z-[4200] flex items-center justify-center bg-black/70 p-5 sm:p-8"
            style={phoneNative && nativeShown ? { visibility: 'hidden' } : undefined}
            role="dialog"
            aria-modal="true"
            aria-labelledby="apk-whats-new-title"
            data-tv-whats-new="1"
            data-tv-rail="1"
        >
            <div
                className="absolute inset-0"
                aria-hidden
                onClick={dismiss}
            />
            <div
                className="player-popup-surface relative z-10 flex w-full max-w-3xl flex-col overflow-hidden rounded-3xl border border-white/10 shadow-[0_28px_90px_rgba(0,0,0,0.55)]"
                style={{ height: 'min(calc(100vh / var(--tv-zoom, 1) - 3rem), 56rem)' }}
            >
                <div data-wn-head="1" className="shrink-0 px-7 pb-3 pt-7">
                    <div className="mb-4 flex items-center gap-2 text-plex">
                        <Sparkles className="h-5 w-5 shrink-0" />
                        <span className="text-xs font-bold uppercase tracking-[0.2em]">
                            {t('mediaPlayerPage.apkWhatsNewTitle')}
                        </span>
                    </div>
                    <h2 id="apk-whats-new-title" className="text-2xl font-black tracking-tight text-white">
                        {version}
                    </h2>
                </div>
                <div
                    data-tv-whats-new-scroll="1"
                    className="min-h-0 flex-1 space-y-6 overflow-y-auto overscroll-contain px-7 pb-2 pr-8"
                >
                    {releases.map((release) => (
                        <div key={release.version} className="space-y-4">
                            {releases.length > 1 ? (
                                <p className="text-sm font-bold tracking-tight text-white/70">
                                    {release.version}
                                    {release.version === releases[0]?.version ? (
                                        <span className="ml-2 text-[0.7rem] font-bold uppercase tracking-[0.16em] text-plex">
                                            Latest
                                        </span>
                                    ) : null}
                                </p>
                            ) : null}
                            {release.sections.map((section) => (
                                <div key={`${release.version}:${section.title}`}>
                                    <h3 className="text-xs font-bold uppercase tracking-[0.18em] text-plex">
                                        {section.title}
                                    </h3>
                                    <ul className="mt-2 space-y-2">
                                        {section.items.map((item) => (
                                            <li
                                                key={`${release.version}:${item}`}
                                                className="relative pl-4 text-sm leading-relaxed text-white/85"
                                            >
                                                <span className="absolute left-0 text-plex" aria-hidden>•</span>
                                                {item}
                                            </li>
                                        ))}
                                    </ul>
                                </div>
                            ))}
                        </div>
                    ))}
                </div>
                <div data-wn-foot="1" className="shrink-0 border-t border-white/10 px-7 py-5">
                    <button
                        ref={buttonRef}
                        type="button"
                        data-tv-item="1"
                        data-tv-action="1"
                        data-tv-whats-new-primary="1"
                        onClick={dismiss}
                        className="flex w-full min-h-[3.25rem] items-center justify-center rounded-full border border-white/15 bg-[#1c1e24] px-5 py-3.5 text-base font-bold text-white outline-none transition-colors hover:border-white hover:bg-white hover:text-[#111] focus:border-white focus:bg-white focus:text-[#111] focus-visible:border-white focus-visible:bg-white focus-visible:text-[#111]"
                    >
                        {t('mediaPlayerPage.apkWhatsNewContinue')}
                    </button>
                </div>
            </div>
        </div>
    );

    if (typeof document === 'undefined') return modal;
    return createPortal(modal, document.body);
};
