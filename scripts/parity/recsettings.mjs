// Records what normalizePlayerSettings (client/media-player/playerSettings.ts) returns for a spread of stored values,
// for the Kotlin port to replay (PlayerSettingsModelTest). Run: node scripts/parity/recsettings.mjs
import { build } from 'esbuild';
import { writeFileSync, mkdirSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const out = join(tmpdir(), 'smp-settings-bundle.mjs');
await build({ entryPoints: ['client/media-player/playerSettings.ts'], bundle: true, format: 'esm', platform: 'node', outfile: out, logLevel: 'error' });
const { normalizePlayerSettings, DEFAULT_PLAYER_SETTINGS } = await import(pathToFileURL(out).href);

const full = { ...DEFAULT_PLAYER_SETTINGS };
const cases = {
    nothing: null,
    empty: {},
    defaults: full,
    junk_types: Object.fromEntries(Object.keys(full).map((k) => [k, k.length % 2 ? 7 : 'zzz'])),
    nulls: Object.fromEntries(Object.keys(full).map((k) => [k, null])),
    wrong_bools: { mixLibraries: 'true', autoplayNext: 0, showClock: null, nightMode: 1, reduceMotion: 'yes', showHistory: false },
    numbers_edges: { stillWatchingAfter: 99, seekBackSec: '30', seekForwardSec: 31, controlsTimeoutSec: 15.0, screensaverDelayMin: '5', screensaverSlideSec: 60, rewindOnResumeSec: 15, audioBoost: '300', subtitleDelayMs: 1260, subtitleSize: 20 },
    numbers_edges2: { stillWatchingAfter: -4, subtitleDelayMs: -2750, subtitleSize: 250.5, cinemaTrailerCount: 9, audioBoost: 150, rewindOnResumeSec: 7 },
    numbers_edges3: { stillWatchingAfter: 2.9, subtitleDelayMs: 'abc', subtitleSize: 0, cinemaTrailerCount: 0, cinemaTrailers: true },
    legacy_trailers: { cinemaTrailers: true },
    legacy_skip: { autoSkipIntro: true, autoSkipCredits: true },
    legacy_skip_mode_wins: { autoSkipIntro: true, skipIntroMode: 'off', autoSkipCredits: false, skipCreditsMode: 'auto' },
    sort_old: { continueWatchingSort: 'title', continueWatchingSortVersion: 1 },
    sort_new: { continueWatchingSort: 'title', continueWatchingSortVersion: 2 },
    sort_bad: { continueWatchingSort: 'nope', continueWatchingSortVersion: 2 },
    strings: { audioLanguage: ' EN_us ', subtitleMode: 'always', defaultQualityId: '720-4', remoteQualityId: '1080-8', burnSubtitles: 'image', screensaverWeatherCity: `  ${'x'.repeat(100)}  `, subtitleColor: '#AbCdEf', subtitleBackground: 'solid', subtitlePosition: 'top' },
    strings_bad: { audioLanguage: 'english', subtitleMode: 'maybe', defaultQualityId: '4k', remoteQualityId: 'auto', burnSubtitles: 'sometimes', subtitleColor: 'red', subtitleBackground: 'x', subtitlePosition: 'left' },
    enums: { dateFormat: 'iso', rowMarker: 'bolt', accentColor: 'teal', navigationSound: 'retro', posterCorners: 'rounded', focusRingWidth: 'thick', textSize: 'large', navStyle: 'icons', navClosedStyle: 'panel', viewMoreStyle: 'deck', appFont: 'circular', watchedTickPosition: 'top-right', screensaverStyle: 'clock', screensaverSource: 'trailers', screensaverInfo: 'details', screensaverClockPos: 'center', screensaverClockSize: 'large', screensaverWeather: 'forecast', screensaverWeatherUnit: 'f', screensaverWeatherPos: 'bottomLeft', screensaverDim: 'dark', screensaverTransition: 'instant', homeTrailers: 'both', homeTrailersArt: 'plex', continueWatchingLayout: 'title', libraryStartTab: 'browse', libraryDefaultSort: 'titleSort:desc' },
    enums_bad: { dateFormat: 'x', rowMarker: 3, accentColor: 'GOLD', navigationSound: [], posterCorners: {}, appFont: 7, viewMoreStyle: 'Deck', navStyle: 'Icons', libraryStartTab: 'x', libraryDefaultSort: '' },
    lists: { homeTrailersSources: ['soon', 'trending', 'bogus', 'soon'], hiddenNavItems: ['search', 'history', 'x', 'search'], spoilerShows: [' a ', 'a', '', 'b', 0, null, 'c'], searchExcludedLibraries: ['1', 2, null, '', 'srv::3', true] },
    lists_empty_sources: { homeTrailersSources: ['bogus'] },
    home_order: { homeRowOrder: ['recent:movie', 'recent:abc', 'onNow', 'bogus', 'continueWatching', 'libraries', 'playlists', 'onNow', 'recents', ' recent:xyz '] },
    nav_order: { libraryNavOrder: ['1', '2', '1', 'srv::5', 'bad key', 'srv::x', ''], homeRowOrder: ['recent:9'] },
    nav_order_from_rows: { homeRowOrder: ['recent:movie', 'recent:9', 'recent:srv::3', 'recent:5', 'recent:9'] },
    nav_order_empty_list: { libraryNavOrder: [], homeRowOrder: ['recent:7', 'recent:8'] },
    rating_sources: { ratingSources: { imdb: false, rtCritics: 0, tmdb: false } },
    rating_sources_bad: { ratingSources: 'x' },
    home_libs: { homeLibraries: { 's1::3': false, 's1::4': true, 'bad': true, 's2::5': 'no', 's::x': false, 'a b::1': false } },
    home_libs_bad: { homeLibraries: [true, false] },
    sparse_user: { accentColor: 'blue', posterCorners: 'square', focusRingWidth: 'thin', showClock: false, defaultQualityId: '1080-12', subtitleMode: 'off', hiddenNavItems: ['downloads'], homeTrailers: 'tv', searchExcludedLibraries: ['srv::2'] },
};

const recorded = Object.fromEntries(Object.entries(cases).map(([name, raw]) => [name, { raw, normalized: JSON.parse(JSON.stringify(normalizePlayerSettings(raw))) }]));
const dir = 'plex-client/android/app/src/test/resources/fixtures';
mkdirSync(dir, { recursive: true });
writeFileSync(join(dir, 'settings.json'), JSON.stringify({ defaults: JSON.parse(JSON.stringify(DEFAULT_PLAYER_SETTINGS)), cases: recorded }, null, 1));
console.log(`recorded ${Object.keys(recorded).length} cases`);
