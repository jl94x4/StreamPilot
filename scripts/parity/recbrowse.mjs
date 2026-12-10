// Records the card list buildNativeBrowsePayload (client/media-player/nativeBrowsePayload.ts) makes for items, for the
// Kotlin port to replay (BrowseCardsTest). Items: real watchlist items (scripts/parity/out/watchlist_items.json, tokens
// masked) plus hand-made edge cases. Run: node scripts/parity/recbrowse.mjs
import { build } from 'esbuild';
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const store = new Map();
const ls = { getItem: (k) => (store.has(k) ? store.get(k) : null), setItem: (k, v) => store.set(k, String(v)), removeItem: (k) => store.delete(k) };
const noop = () => {};
globalThis.window = { localStorage: ls, sessionStorage: { getItem: () => null, setItem: noop, removeItem: noop }, innerWidth: 1920, innerHeight: 1080, addEventListener: noop, removeEventListener: noop, dispatchEvent: noop, matchMedia: () => ({ matches: false }), location: { href: 'https://localhost/media-player/watchlist', origin: 'https://localhost', pathname: '/media-player/watchlist' }, scrollX: 0, scrollY: 0 };
globalThis.localStorage = ls;
globalThis.document = { documentElement: { style: {}, dataset: {} }, getElementById: () => null, addEventListener: noop, querySelector: () => null, querySelectorAll: () => [] };
Date.now = () => 1_800_000_000_000;

const out = join(tmpdir(), 'smp-browse-bundle.mjs');
await build({ entryPoints: ['client/media-player/nativeBrowsePayload.ts'], bundle: true, format: 'esm', platform: 'node', outfile: out, logLevel: 'error', loader: { '.css': 'empty' }, external: [] });
const m = await import(pathToFileURL(out).href);
const { newSeasonInfo, premiereLineText } = await import(pathToFileURL((await (async () => {
    const o = join(tmpdir(), 'smp-utils-bundle.mjs');
    await build({ entryPoints: ['client/media-player/playerUtils.ts'], bundle: true, format: 'esm', platform: 'node', outfile: o, logLevel: 'error', loader: { '.css': 'empty' } });
    return o;
})())).href);

const real = JSON.parse(readFileSync('scripts/parity/out/watchlist_items.json', 'utf8')).items;
const T = 'https://1-2-3-4.abc.plex.direct:32400/photo/:/transcode?width=300&height=450&minSize=1&upscale=0&quality=90&url=';
const th = (k) => `${T}${encodeURIComponent(`/library/metadata/${k}/thumb/17`)}&X-Plex-Token=TOKEN`;
const NOW = new Date(2026, 11, 3, 12, 0, 0);
const ymd = (offsetDays) => { const d = new Date(NOW.getFullYear(), NOW.getMonth(), NOW.getDate() + offsetDays); return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`; };
const edge = [
    { ratingKey: '9001', type: 'movie', title: 'Today Movie', year: 2026, thumb: th(9001), originallyAvailableAt: ymd(0), viewOffsetMs: 0, durationMs: 7000000 },
    { ratingKey: '9002', type: 'show', title: 'Soon Show', year: 2026, thumb: th(9002), originallyAvailableAt: ymd(-3) },
    { ratingKey: '9003', type: 'episode', title: 'S2 Opener', parentIndex: 2, index: 1, thumb: th(9003), originallyAvailableAt: ymd(1), viewOffsetMs: 100, durationMs: 100000 },
    { ratingKey: '9004', type: 'season', title: 'Season 3', index: 3, thumb: th(9004), originallyAvailableAt: ymd(5) },
    { ratingKey: '9005', type: 'movie', title: 'Half Watched', year: 2020, thumb: th(9005), viewOffsetMs: 3500000, durationMs: 7000000, watched: true },
    { ratingKey: '9006', type: 'movie', title: 'Barely Started', year: '2019', thumb: th(9006), viewOffsetMs: 10, durationMs: 7000000 },
    { ratingKey: '9007', type: 'album', title: 'An Album', year: 1999, thumb: th(9007), viewOffsetMs: 10, durationMs: 100, watched: true },
    { ratingKey: '9008', type: 'track', title: 'A Track', thumb: '/library/metadata/9008/thumb/5' },
    { ratingKey: '9009', type: 'movie', title: 'Relative API image', year: 2001, thumb: '/api/plex/image?path=%2Flibrary%2Fmetadata%2F9009%2Fthumb&width=100&height=100&quality=50' },
    { ratingKey: '9010', type: 'movie', title: 'Plain library path', thumb: '/library/metadata/9010/thumb' },
    { ratingKey: '9011', type: 'movie', title: '', thumb: '' },
    { ratingKey: '9012', type: 'episode', title: 'Landscape Ep', parentIndex: 1, index: 4, thumb: th(9012), episodeThumb: th(9012), cardAspect: '16/9' },
    { ratingKey: '9014', type: 'artist', title: 'Artist', thumb: th(9014), viewOffsetMs: 5, durationMs: 10 },
    { ratingKey: '9015', type: 'movie', title: 'Square pick', thumb: th(9015), cardAspect: 'square' },
];
const items = [...real.slice(0, 30), ...edge];
const t = (key, vars) => ({ 'mediaPlayerPage.premieresToday': 'Premieres Today', 'mediaPlayerPage.premieredYesterday': 'Premiered Yesterday', 'mediaPlayerPage.premieresOn': `Premieres ${vars?.day}`, 'mediaPlayerPage.premieredOn': `Premiered ${vars?.day}` }[key] || key);

const layout = { cols: 8, cardW: 211.6, colGap: 22.5, rowGap: 22.5, posterH: 317.4, radius: 12, padL: 121.5, padT: 82.8, capTop: 12.8, capLeft: 0, titleSize: 30.6, titleLine: 38.3, subSize: 25.2, subLine: 45, subTop: 0, bottomPad: 80, square: false };
const cases = {};
for (const [name, opts] of Object.entries({
    posters_notes_on: { square: false, notes: true, tick: 'bottom-left' },
    posters_notes_off: { square: false, notes: false, tick: 'top-right' },
    square_grid: { square: true, notes: true, tick: 'bottom-right' },
})) {
    const json = m.buildNativeBrowsePayload(items, { ...layout, square: opts.square }, {
        sub: (item) => (item.year ? String(item.year) : ''),
        note: (item) => (opts.notes && !item.heroCard ? premiereLineText(newSeasonInfo(item, NOW), t) || '' : ''),
    }, opts.tick);
    cases[name] = { opts, items: JSON.parse(json).items };
}
const dir = 'plex-client/android/app/src/test/resources/fixtures';
mkdirSync(dir, { recursive: true });
const anon = (s) => s.replace(/https:\/\/[0-9-]+\.[0-9a-f]{32}\.plex\.direct:32400/g, 'https://1-2-3-4.abc.plex.direct:32400').replace(/"serverId":"[0-9a-f]{32,40}"/g, '"serverId":"srv1"');
const anonItems = JSON.parse(anon(JSON.stringify(items)));
const anonCases = JSON.parse(anon(JSON.stringify(cases)));
writeFileSync(join(dir, 'browse_cards.json'), JSON.stringify({ now: NOW.getTime(), items: anonItems, cases: anonCases }));
console.log(`recorded ${Object.keys(cases).length} cases x ${items.length} items`);
