// Records what the player memory stores (client/media-player/playerMemory.ts, recentSearch.js) answer for a scripted
// run of operations, with the stored JSON after each, for the Kotlin port to replay (PlayerMemoryTest).
// Run: node scripts/parity/recmemory.mjs
import { build } from 'esbuild';
import { writeFileSync, mkdirSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const store = new Map();
const ls = { getItem: (k) => (store.has(k) ? store.get(k) : null), setItem: (k, v) => store.set(k, String(v)), removeItem: (k) => store.delete(k) };
globalThis.window = { localStorage: ls, sessionStorage: { getItem: () => null, setItem() {}, removeItem() {} }, innerWidth: 1280, addEventListener() {}, removeEventListener() {}, dispatchEvent() {}, matchMedia: () => ({ matches: false }) };
globalThis.localStorage = ls;
globalThis.document = { documentElement: { style: {}, dataset: {} }, getElementById: () => null, addEventListener() {} };
let clock = 1_800_000_000_000;
Date.now = () => clock;

const out = join(tmpdir(), 'smp-memory-bundle.mjs');
await build({ entryPoints: ['client/media-player/playerMemory.ts'], bundle: true, format: 'esm', platform: 'node', outfile: out, logLevel: 'error', loader: { '.css': 'empty' } });
const m = await import(pathToFileURL(out).href);
const { coversSearchQuery } = await import(pathToFileURL(join(process.cwd(), 'client/media-player/recentSearch.js')).href);

const audio = [{ id: '11', language: 'English', languageTag: 'en' }, { id: '12', language: 'French', languageTag: 'fr' }, { id: '13', label: 'Japanese (AAC 5.1)' }];
const subs = [{ id: '21', language: 'English', languageTag: 'en' }, { id: '22', displayTitle: 'Spanish (SRT)' }, { id: '23', language: 'French' }];

const ops = [
    ['clock', 0],
    // A/V choices
    ['readAvChoice', '100', '200'],
    ['writeAvChoice', '100', '200', { audioStreamId: '11', subtitleStreamId: '21', audioLanguage: 'English', subtitleLanguage: 'English' }],
    ['readAvChoice', '100', '999'],
    ['readAvChoice', '', '200'],
    ['readAvChoice', 'show-100x', ''],
    ['writeAvDelayChoice', '100', '200', 350.6],
    ['readAvChoice', '100', '200'],
    ['writeAvDelayChoice', '100', '200', 5000],
    ['writeAvDelayChoice', '77', '78', -40],
    ['writeAvChoiceFromTracks', '300', '301', '12', '22', audio, subs],
    ['writeAvChoiceFromTracks', '300', '302', '13', '0', audio, subs],
    ['writeAvChoiceFromTracks', '', '303', '11', '', audio, subs],
    ['writeAvChoice', null, '55', { audioStreamId: 5, subtitleStreamId: null }],
    ['resolve', '300', '301', audio, subs],
    ['resolve', '300', '302', audio, subs],
    ['resolve', '100', '200', audio, subs],
    ['resolve', '100', '200', [{ id: '9', language: 'German' }], [{ id: '8', language: 'Dutch' }]],
    ['resolve', '555', '556', audio, subs],
    ['langMatch', 'eng', 'en'], ['langMatch', 'English', 'en-US'], ['langMatch', 'fre', 'fr'], ['langMatch', 'Deutsch', 'de'], ['langMatch', 'jpn', 'ja'],
    ['langMatch', 'xx', 'yy'], ['langMatch', '', 'en'], ['langMatch', 'por', 'pt-BR'], ['langMatch', 'Mandarin', 'zh'], ['langMatch', 'zho', 'zh-cn'],
    // recent searches
    ['readRecentSearches'],
    ['rememberRecentSearch', 'spider'],
    ['rememberRecentSearch', 'spiderman'],
    ['rememberRecentSearch', '  Dune   Part  Two '],
    ['rememberRecentSearch', 'a'],
    ['rememberRecentSearch', 'DUNE part two'],
    ['rememberRecentSearch', 'dune'],
    ['rememberRecentSearch', 'batman'],
    ['covers', 'spiderm'], ['covers', 'spiderman 2'], ['covers', 'bat'], ['covers', 'xyz'],
    ...Array.from({ length: 24 }, (_, i) => ['rememberRecentSearch', `movie number ${i}`]),
    ['readRecentSearches'],
    // search opened
    ['rememberSearchOpened', { ratingKey: '1', title: 'One', serverId: 's1', thumb: '/t/1', nested: { a: 1 }, n: 5, flag: true, nothing: null }],
    ['rememberSearchOpened', { ratingKey: '2', title: 'Two', serverId: 's1' }],
    ['rememberSearchOpened', { ratingKey: '1', title: 'One again', serverId: 's1' }],
    ['rememberSearchOpened', { ratingKey: '1', title: 'One elsewhere', serverId: 's2' }],
    ['rememberSearchOpened', { ratingKey: '9', type: 'person', title: 'Somebody' }],
    ['rememberSearchOpened', { title: 'No key' }],
    ...Array.from({ length: 14 }, (_, i) => ['rememberSearchOpened', { ratingKey: `k${i}`, title: `T${i}` }]),
    ['readSearchOpened'],
    // finished playback
    ['clock', 1_800_000_000_000],
    ['noteFinished', '500', 's1'],
    ['noteFinished', '501', null],
    ['keepCurrent', [
        { ratingKey: '500', serverId: 's1', lastViewedAt: 1_700_000_000 },
        { ratingKey: '500', serverId: 's2', lastViewedAt: 1 },
        { ratingKey: '501', lastViewedAt: 1_800_000_000 },
        { ratingKey: '501', lastViewedAt: 1_800_000_000_000 + 300_000 },
        { ratingKey: '502' },
        { ratingKey: '500', serverId: 's1', lastViewedAt: 1_800_000_000_000 + 61_000 },
        { ratingKey: '500', serverId: 's1', lastViewedAt: 1_800_000_060 + 30 },
    ]],
    ['clock', 1_800_000_000_000 + 25 * 3600 * 1000],
    ['noteFinished', '503', 's1'],
    ['keepCurrent', [{ ratingKey: '500', serverId: 's1', lastViewedAt: 1 }, { ratingKey: '503', serverId: 's1', lastViewedAt: 1 }]],
    // library tab / sort
    ['readLibraryTab', 's1::3'],
    ['rememberLibraryTab', 's1::3', 'browse'],
    ['rememberLibraryTab', 's1::3', 'bogus'],
    ['rememberLibraryTab', 's1::4', 'studios'],
    ['readLibraryTab', 's1::3'], ['readLibraryTab', 's1::4'], ['readLibraryTab', 'none'],
    ['setSettings', { libraryStartTab: 'recommended' }],
    ['readLibraryTab', 's1::3'],
    ['setSettings', { libraryStartTab: 'browse' }],
    ['readLibraryTab', 's1::4'],
    ['setSettings', {}],
    ['readLibraryTab', 's1::4'],
    // small flags
    ['readLongPressHintSeen'], ['writeLongPressHintSeen'], ['readLongPressHintSeen'],
    ['readApkWhatsNewSeen'], ['writeApkWhatsNewSeen', '1.0.883'], ['readApkWhatsNewSeen'], ['writeApkWhatsNewSeen', ''], ['readApkWhatsNewSeen'],
];

const run = (op) => {
    const [name, ...a] = op;
    switch (name) {
        case 'clock': clock = a[0] || 1_800_000_000_000; return null;
        case 'readAvChoice': return m.readAvChoice(a[0], a[1]);
        case 'writeAvChoice': m.writeAvChoice(a[0], a[1], a[2]); return null;
        case 'writeAvDelayChoice': m.writeAvDelayChoice(a[0], a[1], a[2]); return null;
        case 'writeAvChoiceFromTracks': m.writeAvChoiceFromTracks(a[0], a[1], a[2], a[3], a[4], a[5]); return null;
        case 'resolve': return m.resolveAvChoiceForTracks(m.readAvChoice(a[0], a[1]), a[2], a[3]);
        case 'langMatch': return m.playerAvLanguageMatches(a[0], a[1]);
        case 'readRecentSearches': return m.readRecentSearches();
        case 'rememberRecentSearch': return m.rememberRecentSearch(a[0]);
        case 'covers': return coversSearchQuery(m.readRecentSearches(), a[0]);
        case 'rememberSearchOpened': return m.rememberSearchOpened(a[0]);
        case 'readSearchOpened': return m.readSearchOpened();
        case 'noteFinished': m.noteFinishedPlayback(a[0], a[1]); return null;
        case 'keepCurrent': return m.keepCurrentContinueItems(a[0]);
        case 'readLibraryTab': return m.readLibraryTab(a[0]);
        case 'rememberLibraryTab': m.rememberLibraryTab(a[0], a[1]); return null;
        case 'setSettings': store.set('portal-media-player-settings', JSON.stringify(a[0])); return null;
        case 'readLongPressHintSeen': return m.readLongPressHintSeen();
        case 'writeLongPressHintSeen': m.writeLongPressHintSeen(); return null;
        case 'readApkWhatsNewSeen': return m.readApkWhatsNewSeen();
        case 'writeApkWhatsNewSeen': m.writeApkWhatsNewSeen(a[0]); return null;
        default: throw new Error(`unknown op ${name}`);
    }
};

const keys = ['portal-media-player-av-choices', 'portal-media-player-recent-searches-v1', 'portal-media-player-search-opened-v1', 'portal-media-player-finished', 'portal-media-player-library-prefs-v1', 'portal-media-player-long-press-hint-v1', 'portal-media-player-apk-whats-new-v1'];
const recorded = ops.map((op) => {
    const result = run(op);
    return { op, result: result === undefined ? null : JSON.parse(JSON.stringify(result)), store: Object.fromEntries(keys.filter((k) => store.has(k)).map((k) => [k, store.get(k)])) };
});
const dir = 'plex-client/android/app/src/test/resources/fixtures';
mkdirSync(dir, { recursive: true });
writeFileSync(join(dir, 'memory.json'), JSON.stringify({ steps: recorded }, null, 0));
console.log(`recorded ${recorded.length} steps`);
