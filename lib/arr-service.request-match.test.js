import assert from 'node:assert/strict';
import test from 'node:test';
import { addRadarrMovie, addSonarrSeries } from './arr-service.js';
import { findWrongArrAdds } from './portal-request/findWrongArrAdds.js';

const sonarr = { id: 'sonarr-1', type: 'sonarr', name: 'Sonarr', url: 'http://sonarr.local', apiKey: 'k', enabled: true };
const radarr = { ...sonarr, id: 'radarr-1', type: 'radarr', url: 'http://radarr.local' };

/** Fake Sonarr/Radarr/TMDB. `terms` maps a lookup term to its rows. TMDB ids are unique per test (cached). */
const fake = ({ terms = {}, tvdbOfTmdb = null, movie = null } = {}) => {
    const posts = [];
    const fetchImpl = async (url, options = {}) => {
        const target = new URL(String(url));
        let body = [];
        if (target.host === 'api.themoviedb.org') body = { tvdb_id: tvdbOfTmdb };
        else if (options.method === 'POST' && /\/(series|movie)$/.test(target.pathname)) {
            posts.push(JSON.parse(options.body));
            body = { id: 50, ...posts.at(-1) };
        } else if (target.pathname.endsWith('/series/lookup')) body = terms[target.searchParams.get('term')] || [];
        else if (target.pathname.endsWith('/movie/lookup/tmdb')) body = movie;
        return {
            ok: true,
            status: 200,
            headers: { get: () => 'application/json' },
            json: async () => body,
            text: async () => JSON.stringify(body),
        };
    };
    return { posts, fetchImpl };
};

const add = (fetchImpl, extra) => addSonarrSeries(sonarr, {
    qualityProfileId: 1,
    rootFolderPath: '/tv',
    config: { tmdbApiKey: 'x' },
    search: false,
    fetchImpl,
    ...extra,
});

const wanted = { title: 'Wanted Show', tvdbId: 100, tmdbId: 7001, year: 2024, seasons: [] };
const other = { title: 'Other Show', tvdbId: 200, tmdbId: 8888, year: 1999, seasons: [] };

test('a wrong TMDB → TVDB link does not override Sonarr\'s exact TMDB match', async () => {
    const { posts, fetchImpl } = fake({ tvdbOfTmdb: 200, terms: { 'tmdb:7001': [wanted], 'tvdb:200': [other] } });
    const result = await add(fetchImpl, { tmdbId: 7001, title: 'Wanted Show', year: '2024' });
    assert.equal(result.ok, true);
    assert.deepEqual(posts.map((p) => p.tvdbId), [100]);
});

test('a TVDB id naming a different show is refused with a clear reason', async () => {
    const { posts, fetchImpl } = fake({ tvdbOfTmdb: 200, terms: { 'tvdb:200': [other] } });
    const result = await add(fetchImpl, { tmdbId: 7002, title: 'Wanted Show', year: '2024' });
    assert.equal(result.ok, false);
    assert.match(result.reason, /Nothing was added.*Other Show.*Wanted Show/);
    assert.equal(posts.length, 0);
});

test('unrelated search results are never added', async () => {
    const { posts, fetchImpl } = fake({ terms: { 'tmdb:7003': [other] } });
    const result = await add(fetchImpl, { tmdbId: 7003, title: 'Wanted Show' });
    assert.equal(result.ok, false);
    assert.equal(posts.length, 0);
});

test('a show without a TMDB id in Sonarr is added only when title and year agree', async () => {
    const row = { title: 'Wanted Show (2024)', tvdbId: 300, year: 2024, seasons: [] };
    const good = fake({ tvdbOfTmdb: 300, terms: { 'tvdb:300': [row] } });
    assert.equal((await add(good.fetchImpl, { tmdbId: 7004, title: 'Wanted Show', year: '2024' })).ok, true);
    assert.equal(good.posts.length, 1);

    const remake = fake({ tvdbOfTmdb: 300, terms: { 'tvdb:300': [{ ...row, year: 2004 }] } });
    assert.equal((await add(remake.fetchImpl, { tmdbId: 7004, title: 'Wanted Show', year: '2024' })).ok, false);
    assert.equal(remake.posts.length, 0);
});

test('a same-named show already in Sonarr is not claimed for the request', async () => {
    const older = { id: 9, title: 'Wanted Show', tvdbId: 400, tmdbId: 4000, seasons: [] };
    const { posts, fetchImpl } = fake({ tvdbOfTmdb: 100, terms: { 'tmdb:7005': [{ ...wanted, tmdbId: 7005 }], 'Wanted Show': [older] } });
    const result = await add(fetchImpl, { tmdbId: 7005, title: 'Wanted Show' });
    assert.equal(result.created, true);
    assert.deepEqual(posts.map((p) => p.tvdbId), [100]);
});

test('Radarr refuses a movie with a different TMDB id', async () => {
    const { posts, fetchImpl } = fake({ movie: { title: 'Other Film', tmdbId: 2 } });
    const result = await addRadarrMovie(radarr, { tmdbId: 1, qualityProfileId: 1, rootFolderPath: '/m', search: false, fetchImpl });
    assert.equal(result.ok, false);
    assert.equal(posts.length, 0);
});

test('the report lists only requests whose library entry is a different title', () => {
    const record = (id, entityId) => ({ id, tmdbId: 7001, title: 'Wanted Show', meta: { arrEntityId: entityId, arrInstanceId: 'sonarr-1' } });
    const libraries = new Map([['sonarr-1', [{ id: 1, title: 'Wanted Show', tmdbId: 7001 }, { id: 2, title: 'Other Show', tmdbId: 8888 }]]]);
    const findings = findWrongArrAdds([record('a', 1), record('b', 2), record('c', 3)], libraries);
    assert.deepEqual(findings.map((f) => [f.requestId, f.verdict]), [['b', 'WRONG']]);
});
