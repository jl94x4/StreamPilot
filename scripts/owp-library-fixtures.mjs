// Runs the app's real owpRoom.ts glue (describePlayerItem, owpLibraryResolver) against a scripted library and writes what it
// described, resolved and asked for to plex-client/android/app/src/test/resources/owp/library.json. OwpLibraryTest replays
// the same cases through the Kotlin port. Run from the repository root: node scripts/owp-library-fixtures.mjs
import { build } from "esbuild";
import { writeFileSync, mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { pathToFileURL } from "node:url";

const stub = {
  name: "stub-api",
  setup(b) {
    b.onResolve({ filter: /^\.\/api$/ }, () => ({ path: "api", namespace: "stub" }));
    b.onLoad({ filter: /.*/, namespace: "stub" }, () => ({
      contents: "export const fetchMediaPlayerItem = (...a) => globalThis.__lib.page(...a); export const resolveWatchTogetherLocalItem = (...a) => globalThis.__lib.local(...a);",
      loader: "js",
    }));
  },
};
const out = await build({ entryPoints: ["client/media-player/owpRoom.ts"], bundle: true, format: "esm", platform: "node", write: false, plugins: [stub], logLevel: "silent" });
const dir = mkdtempSync(join(tmpdir(), "owp-lib-"));
const file = join(dir, "owpRoom.mjs");
writeFileSync(file, out.outputFiles[0].text);
const { describePlayerItem, owpLibraryResolver } = await import(pathToFileURL(file).href);

const clone = (v) => JSON.parse(JSON.stringify(v));
let calls = [];
const setLib = (lib) => {
  calls = [];
  globalThis.__lib = {
    page: async (key, opts) => { calls.push(["page", key, opts ?? null]); const p = lib.pages?.[key]; if (!p || lib.throwPages?.includes(key)) throw new Error("no page"); return clone(p); },
    local: async (q) => {
      calls.push(["local", q]);
      if (lib.throwLocal) throw new Error("boom");
      const hit = (lib.local ?? []).find((e) => (q.guids ?? []).some((g) => (e.guids ?? []).includes(g)) || (e.title && q.title && e.title.toLowerCase() === String(q.title).toLowerCase() && e.type === q.mediaType));
      return { item: hit ? clone(hit.item) : null };
    },
  };
};

const movieItem = (o = {}) => ({ ratingKey: "100", serverId: "s1", type: "movie", title: "Heat", year: 1995, durationMs: 10200000, canPlay: true, ...o });
const epItem = (o = {}) => ({ ratingKey: "200", serverId: "s1", type: "episode", title: "Pilot", episodeTitle: "The Pilot", showTitle: "Show X", grandparentRatingKey: "50", parentIndex: 2, index: 5, durationMs: 2700000, canPlay: true, ...o });
const showPage = (o = {}) => ({ item: { ratingKey: "50", serverId: "s1", type: "show", title: "Show X", year: 2010, plexGuid: "plex://show/abc", externalIds: { tvdb: "tvdb://81189", imdb: "tt0903747" }, ...o }, children: [] });

const describeCases = [];
const dcase = async (name, item, lib = {}) => { setLib(lib); const res = await describePlayerItem(clone(item)); describeCases.push({ name, item, lib, out: res === null ? null : clone(res), calls: clone(calls) }); };
await dcase("movie", movieItem({ externalIds: { imdb: "imdb://tt0113277", tmdb: 949, tvdb: "tvdb://1234" }, plexGuid: "plex://movie/xyz" }));
await dcase("movieNoIds", movieItem());
await dcase("movieBadIds", movieItem({ externalIds: { imdb: "nope", tmdb: -3, tvdb: "abc" }, plexGuid: "local://1", tmdbId: 77 }));
await dcase("movieNoYear", movieItem({ year: 0 }));
await dcase("movieControlChars", movieItem({ title: "  He\u0001a‎t ‮ Two\n\tlines  " }));
await dcase("movieLongTitle", movieItem({ title: "x".repeat(300) }));
await dcase("movieEmptyTitle", movieItem({ title: "   " }));
await dcase("tooShort", movieItem({ durationMs: 0 }));
await dcase("tooLong", movieItem({ durationMs: 604800001 }));
await dcase("durationFraction", movieItem({ durationMs: 1234.9 }));
await dcase("durationString", movieItem({ durationMs: "5000" }));
await dcase("videoKind", movieItem({ type: "clip", year: 2001 }));
await dcase("videoUpper", movieItem({ type: "VIDEO" }));
await dcase("episode", epItem(), { pages: { 50: showPage() } });
await dcase("episodeShowFails", epItem(), { pages: {} });
await dcase("episodeNoShowKey", epItem({ grandparentRatingKey: "" }), {});
await dcase("episodeNoIndexes", epItem({ parentIndex: undefined, index: null }), { pages: { 50: showPage() } });
await dcase("episodeSeasonZero", epItem({ parentIndex: 0, index: 0 }), { pages: { 50: showPage() } });
await dcase("episodeNegative", epItem({ parentIndex: -1, index: 2.7 }), { pages: { 50: showPage() } });
await dcase("episodeShowPlexGuidFromItem", epItem({ showPlexGuid: "plex://show/fromitem" }), { pages: { 50: showPage({ plexGuid: "plex://show/page" }) } });
await dcase("episodeNoTitleFallbacks", epItem({ episodeTitle: "", title: "", showTitle: "" }), { pages: { 50: showPage({ title: "", year: 0 }) } });
await dcase("episodeServerless", epItem({ serverId: undefined }), { pages: { 50: showPage() } });

const resolveCases = [];
const rcase = async (name, media, lib = {}) => { setLib(lib); const res = await owpLibraryResolver.resolve(clone(media), new AbortController().signal); resolveCases.push({ name, media, lib, out: clone(res), calls: clone(calls) }); };
const heat = { kind: "movie", title: "Heat", year: 1995, ids: { imdb: "tt0113277", tmdb: "949", plex: "plex://movie/xyz" }, durationMs: 10200000 };
const local = [{ guids: ["imdb://tt0113277"], type: "movie", title: "Heat", item: movieItem() }, { guids: [], type: "show", title: "Show X", item: showPage().item }];
await rcase("movieByGuid", heat, { local });
await rcase("movieByTitle", { ...heat, ids: {} }, { local });
await rcase("movieMissing", { ...heat, title: "Nope", ids: { tmdb: "1" } }, { local });
await rcase("movieUnplayable", heat, { local: [{ guids: ["imdb://tt0113277"], item: movieItem({ canPlay: false, type: "season" }) }] });
await rcase("movieNoRatingKey", heat, { local: [{ guids: ["imdb://tt0113277"], item: movieItem({ ratingKey: "" }) }] });
await rcase("movieThrows", heat, { throwLocal: true });
await rcase("videoKind", { kind: "video", title: "Clip", durationMs: 5000 }, { local: [{ guids: [], type: "video", title: "Clip", item: movieItem({ type: "video", title: "Clip" }) }] });
await rcase("movieAllIds", { kind: "movie", title: "Heat", ids: { imdb: "tt1", tmdb: "5", tvdb: "6", plex: "plex://movie/q" }, durationMs: 9 }, { local: [] });
const children = (arr) => ({ item: {}, children: arr });
const seasonPage = { item: {}, children: [{ ratingKey: "201", serverId: "s1", type: "episode", index: 4, durationMs: 1, canPlay: true }, { ratingKey: "202", serverId: "s1", type: "episode", index: 5, durationMs: 2700000, canPlay: true }] };
const ep = { kind: "episode", title: "Pilot", series: { title: "Show X", year: 2010, ids: { tvdb: "81189", imdb: "tt0903747", plex: "plex://show/abc" } }, season: 2, episode: 5, durationMs: 2700000 };
const pages = { 50: children([{ ratingKey: "60", serverId: "s1", type: "season", index: 1 }, { ratingKey: "61", serverId: "s1", type: "season", index: 2 }]), 61: seasonPage };
await rcase("episodeFound", ep, { local, pages });
await rcase("episodeNoSeries", { ...ep, series: undefined }, { local, pages });
await rcase("episodeNoSeason", { ...ep, season: undefined }, { local, pages });
await rcase("episodeNoEpisodeNumber", { ...ep, episode: null }, { local, pages });
await rcase("episodeShowMissing", { ...ep, series: { title: "Other", ids: {} } }, { local, pages });
await rcase("episodeSeasonMissing", { ...ep, season: 9 }, { local, pages });
await rcase("episodeMissing", { ...ep, episode: 9 }, { local, pages });
await rcase("episodeSeasonPageFails", ep, { local, pages: { 50: pages[50] } });
await rcase("episodeShowPageFails", ep, { local, pages: {} });
await rcase("episodeUnplayable", ep, { local, pages: { ...pages, 61: { item: {}, children: [{ ratingKey: "202", serverId: "s1", type: "season", index: 5 }] } } });
await rcase("episodeSeasonServer", ep, { local: [{ guids: ["tvdb://81189"], item: showPage({ serverId: undefined }).item }], pages: { 50: { item: {}, children: [{ ratingKey: "61", serverId: "s2", type: "season", index: 2 }] }, 61: seasonPage } });

writeFileSync("plex-client/android/app/src/test/resources/owp/library.json", JSON.stringify({ describe: describeCases, resolve: resolveCases }));
console.log({ describe: describeCases.length, describeNull: describeCases.filter((c) => c.out === null).length, resolve: resolveCases.length, resolveHits: resolveCases.filter((c) => c.out.length).length });
