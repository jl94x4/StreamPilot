import test from 'node:test';
import assert from 'node:assert/strict';
import { fetchEpisodeMetadata, mergeEpisodeMetadata } from './sources.js';
import { pickSeriesByTitle, resolveSeriesIds } from './seriesIds.js';
import { parseOmdbDate } from './extraSources.js';
import { fillOneEpisode } from './job.js';
import { createPlexMetadataClient } from './plexWrite.js';
import { applyMetadataFillSettingsPatch } from './settings.js';
import { recentFills, refreshRecentFills } from './refresh.js';

const json = (body, status = 200) => ({
    ok: status >= 200 && status < 300,
    status,
    json: async () => body,
    text: async () => JSON.stringify(body),
});

/** Beast Games season 3 as the public APIs describe it: show 249522 / tt31812476 / tvdb 447806. */
const beastGames = (calls = [], { tmdbEpisodes = {}, omdb = null } = {}) => async (input) => {
    const url = new URL(String(input));
    calls.push(url.hostname + url.pathname);
    const { hostname, pathname } = url;
    if (hostname === 'api.themoviedb.org') {
        if (pathname === '/3/tv/249522/external_ids') return json({ tvdb_id: 447806, imdb_id: 'tt31812476' });
        const episode = /^\/3\/tv\/249522\/season\/3\/episode\/(\d+)$/.exec(pathname);
        if (episode && tmdbEpisodes[episode[1]]) return json(tmdbEpisodes[episode[1]]);
    }
    if (hostname === 'api.tvmaze.com' && pathname === '/lookup/shows') return json({ id: 75430 });
    if (hostname === 'www.omdbapi.com' && omdb) return json(omdb);
    return json({}, 404);
};

const E2 = { name: '$500,000 to Betray Your Team', overview: 'Gladiator duels.', air_date: '2026-12-16' };
const E4 = { name: 'Episode 4', overview: '', air_date: '2026-12-23' };

/** A Plex episode as allLeaves?includeGuids=1 returns it: its guids are the EPISODE's. */
const plexEpisode = (index) => ({
    ratingKey: `90${index}`,
    type: 'episode',
    grandparentRatingKey: '500',
    grandparentTitle: 'Beast Games',
    parentIndex: 3,
    index,
    title: `Episode ${index}`,
    summary: '',
    guid: 'plex://episode/abc',
    Guid: [{ id: 'imdb://tt39999999' }, { id: 'tmdb://7000001' }, { id: 'tvdb://11000001' }],
});

const fakePlex = () => {
    const real = createPlexMetadataClient({ baseUrl: 'http://plex.test', token: 't' });
    return {
        extractIdsFromMeta: real.extractIdsFromMeta,
        getMetadata: async () => ({
            ratingKey: '500',
            type: 'show',
            title: 'Beast Games',
            year: 2024,
            Guid: [{ id: 'tmdb://249522' }],
        }),
    };
};

const config = { tmdbApiKey: 'k' };

test('fill asks sources about the show, not the episode guids Plex returns', async () => {
    const calls = [];
    const result = await fillOneEpisode({
        config,
        plex: fakePlex(),
        episode: plexEpisode(2),
        dryRun: true,
        logActivity: false,
        enqueueRetry: false,
        fetchImpl: beastGames(calls, { tmdbEpisodes: { 2: E2 } }),
    });
    assert.equal(result.title, E2.name);
    assert.equal(result.summaryWritten, true);
    assert.equal(result.airDate, '2026-12-16');
    assert.ok(calls.includes('api.themoviedb.org/3/tv/249522/season/3/episode/2'));
    assert.ok(!calls.some((call) => /7000001|11000001/.test(call)));
});

test('a source placeholder title is never written', async () => {
    const result = await fillOneEpisode({
        config,
        plex: fakePlex(),
        episode: plexEpisode(4),
        dryRun: true,
        logActivity: false,
        enqueueRetry: false,
        fetchImpl: beastGames([], { tmdbEpisodes: { 4: E4 } }),
    });
    assert.equal(result.title, undefined);
    assert.equal(result.fields.title, false);
    assert.equal(result.fields.summary, false);
});

test('series ids are cross-referenced from a single TMDB id', async () => {
    const ids = await resolveSeriesIds(config, { tmdbId: '249522' }, { fetchImpl: beastGames() });
    assert.deepEqual(ids, { tmdbId: 249522, tvdbId: 447806, imdbId: 'tt31812476', tvmazeId: 75430 });
});

test('OMDb is asked when the other sources leave a gap', async () => {
    const meta = await fetchEpisodeMetadata(
        { ...config, metadataFillOmdbApiKey: 'o' },
        { tmdbId: 249522, seasonNumber: 3, episodeNumber: 3 },
        {
            fetchImpl: beastGames([], {
                omdb: { Response: 'True', Title: 'The Price of Power', Plot: 'N/A', Released: '16 Dec 2026' },
            }),
        },
    );
    assert.equal(meta.title, 'The Price of Power');
    assert.equal(meta.summary, null);
    assert.equal(meta.originallyAvailableAt, '2026-12-16');
    assert.deepEqual(meta.sources, ['omdb']);
});

test('a title two sources agree on beats a lone preferred one', () => {
    const merged = mergeEpisodeMetadata(
        { title: 'Odd One Out' },
        { title: 'Real Name' },
        { title: 'Real name!' },
    );
    assert.equal(merged.title, 'Real Name');
    assert.equal(merged.titleConflict, false);
});

test('a source numbering a different episode is dropped by air date', () => {
    const wrong = { title: 'Holiday Special', summary: 'Wrong plot.', originallyAvailableAt: '2025-12-25' };
    const right = { title: 'Right', originallyAvailableAt: '2026-12-16' };
    const byPlexDate = mergeEpisodeMetadata(wrong, right, null, { airDate: '2026-12-16' });
    assert.equal(byPlexDate.title, 'Right');
    assert.equal(byPlexDate.summary, null);
    assert.deepEqual(byPlexDate.rejectedSources, ['tmdb']);
    const byMajority = mergeEpisodeMetadata(wrong, right, { ...right });
    assert.deepEqual(byMajority.rejectedSources, ['tmdb']);
    // A Plex date no source supports must not throw everything away.
    const badPlexDate = mergeEpisodeMetadata(right, null, null, { airDate: '2001-01-01' });
    assert.equal(badPlexDate.title, 'Right');
});

test('title search only accepts one exact show of the right year', () => {
    const rows = [
        { id: 1, names: ['Beast Games'], premiered: '2024-12-19' },
        { id: 2, names: ['Beast Games'], premiered: '1999-01-01' },
        { id: 3, names: ['Beast Games Extra'], premiered: '2024-01-01' },
    ];
    assert.equal(pickSeriesByTitle(rows, { title: 'Beast Games', year: 2024 }).id, 1);
    assert.equal(pickSeriesByTitle(rows, { title: 'Beast Games' }), null);
});

test('OMDb dates and source keys', () => {
    assert.equal(parseOmdbDate('6 Jan 2027'), '2027-01-06');
    assert.equal(parseOmdbDate('N/A'), null);
    const saved = applyMetadataFillSettingsPatch({}, { traktClientId: ' abc ', omdbApiKey: '' });
    assert.equal(saved.metadataFillTraktClientId, 'abc');
    assert.equal(saved.metadataFillOmdbApiKey, '');
});


test('the log says why each source gave nothing', async () => {
    const base = beastGames([], { tmdbEpisodes: { 4: E4 } });
    const fetchImpl = async (input, init) => (
        String(input).includes('api.tvmaze.com/shows/') ? json({}, 429) : base(input, init)
    );
    const meta = await fetchEpisodeMetadata(
        config, { tmdbId: 249522, seasonNumber: 3, episodeNumber: 4 }, { fetchImpl },
    );
    assert.equal(meta.report.tmdb, 'no-details');
    assert.equal(meta.report.tvmaze, 'error: HTTP 429');
    assert.equal(meta.report.tvdb, 'no-key');
});

/** A daily show Plex numbers by year, while TMDB numbers it as season 30. */
const dailyShow = (episodes) => async (input) => {
    const { hostname, pathname } = new URL(String(input));
    if (hostname !== 'api.themoviedb.org') return json({}, 404);
    if (pathname === '/3/tv/77') return json({ seasons: [{ season_number: 30, air_date: '2026-01-05' }] });
    if (pathname === '/3/tv/77/season/30') return json({ episodes });
    return json({}, 404);
};

test('an episode numbered differently is matched by air date', async () => {
    const ids = { tmdbId: 77, seasonNumber: 2026, episodeNumber: 300, airDate: '2026-12-01' };
    const meta = await fetchEpisodeMetadata(config, ids, {
        fetchImpl: dailyShow([{ name: 'Guest Night', air_date: '2026-12-01' }]),
    });
    assert.equal(meta.title, 'Guest Night');
    assert.equal(meta.report.tmdb, 'ok-by-date');

    const twoThatDay = await fetchEpisodeMetadata(config, ids, {
        fetchImpl: dailyShow([{ name: 'A', air_date: '2026-12-01' }, { name: 'B', air_date: '2026-12-01' }]),
    });
    assert.equal(twoThatDay.title, null);
});

const filled = (at, extra = {}) => ({
    ok: true,
    at,
    ratingKey: '902',
    fields: { title: true, summary: true },
    after: { title: 'Early name', summary: 'Early plot' },
    sources: ['tmdb'],
    ...extra,
});

test('recent fills stop at a revert and after two weeks', () => {
    const now = Date.parse('2026-12-22');
    assert.equal(recentFills([filled('2026-12-20')], now).length, 1);
    assert.equal(recentFills([filled('2026-12-01')], now).length, 0);
    assert.equal(recentFills([{ ratingKey: '902', reverted: true, ok: true }, filled('2026-12-20')], now).length, 0);
});

test('refresh improves what we wrote and leaves a hand edit alone', async () => {
    const writes = [];
    const plex = {
        ...fakePlex(),
        writeEpisodeFields: async (key, patch, fields) => writes.push({ key, patch, fields }),
    };
    const show = plex.getMetadata;
    plex.getMetadata = async (key) => (key === '500' ? show() : {
        ...plexEpisode(2), title: 'Early name', summary: 'My own words', originallyAvailableAt: '2026-12-16',
    });
    const result = await refreshRecentFills({
        config,
        plex,
        fetchImpl: beastGames([], { tmdbEpisodes: { 2: E2 } }),
        log: [filled(new Date().toISOString())],
        record: async () => {},
    });
    assert.equal(result.updated, 1);
    assert.equal(writes[0].patch.title, E2.name);
    assert.deepEqual(writes[0].fields, { title: true, summary: false, originallyAvailableAt: false });
});
