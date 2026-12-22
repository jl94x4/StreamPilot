/**
 * Cross-reference a show's ids (TMDB / TVDB / IMDb) so every source can be asked
 * about the same series, whichever id the Plex library happens to carry.
 */

import { createTmdbClient } from '../portal-request/tmdbClient.js';
import { createTvmazeClient } from '../portal-request/tvmazeClient.js';

const CACHE_MS = 10 * 60 * 1000;
const CACHE_MAX = 500;
const caches = new WeakMap();

const positiveId = (value) => {
    const n = Number(value);
    return Number.isFinite(n) && n > 0 ? n : null;
};

const imdbOrNull = (value) => {
    const text = String(value || '').trim();
    return /^tt\d+$/i.test(text) ? text : null;
};

const titleKey = (value) => String(value || '')
    .normalize('NFKD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/&/g, ' and ')
    .replace(/\(\d{4}\)\s*$/, '')
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim();

/** Only an unambiguous exact-title (and, when known, year) hit counts. */
export const pickSeriesByTitle = (candidates = [], { title, year } = {}) => {
    const wanted = titleKey(title);
    if (!wanted) return null;
    const wantedYear = positiveId(year);
    const hits = candidates.filter((row) => {
        if (!row.names.some((name) => titleKey(name) === wanted)) return false;
        const rowYear = Number(String(row.premiered || '').slice(0, 4));
        return !wantedYear || !rowYear || Math.abs(rowYear - wantedYear) <= 1;
    });
    return hits.length === 1 ? hits[0] : null;
};

const lookup = async (config, ids, fetchImpl) => {
    let tmdbId = positiveId(ids.tmdbId);
    let tvdbId = positiveId(ids.tvdbId);
    let imdbId = imdbOrNull(ids.imdbId);
    const title = String(ids.showTitle || '').trim();
    const year = ids.showYear;
    const safe = (promise) => promise.catch(() => null);

    if (String(config?.tmdbApiKey || '').trim()) {
        const tmdb = createTmdbClient({ tmdbApiKey: config.tmdbApiKey, fetchImpl });
        const findByExternal = async (externalId, source) => {
            const found = await safe(tmdb.rawGet(`/find/${externalId}`, { external_source: source }));
            return positiveId(found?.tv_results?.[0]?.id);
        };
        if (!tmdbId && tvdbId) tmdbId = await findByExternal(tvdbId, 'tvdb_id');
        if (!tmdbId && imdbId) tmdbId = await findByExternal(imdbId, 'imdb_id');
        if (!tmdbId && !tvdbId && !imdbId && title) {
            const found = await safe(tmdb.rawGet('/search/tv', { query: title }));
            const hit = pickSeriesByTitle((found?.results || []).map((row) => ({
                id: row.id,
                names: [row.name, row.original_name],
                premiered: row.first_air_date,
            })), { title, year });
            tmdbId = positiveId(hit?.id);
        }
        if (tmdbId && (!tvdbId || !imdbId)) {
            const external = await safe(tmdb.rawGet(`/tv/${tmdbId}/external_ids`));
            tvdbId = tvdbId || positiveId(external?.tvdb_id);
            imdbId = imdbId || imdbOrNull(external?.imdb_id);
        }
    }

    const tvmaze = createTvmazeClient({ fetchImpl });
    let tvmazeId = tvdbId || imdbId
        ? await safe(tvmaze.lookupShowId({ tvdbId, imdbId }))
        : null;
    if (!tvmazeId && !tvdbId && !imdbId && title) {
        const shows = await safe(tvmaze.searchShows(title));
        const hit = pickSeriesByTitle((shows || []).map((show) => ({
            id: show.id,
            names: [show.name],
            premiered: show.premiered,
            externals: show.externals,
        })), { title, year });
        if (hit) {
            tvmazeId = positiveId(hit.id);
            tvdbId = positiveId(hit.externals?.thetvdb);
            imdbId = imdbOrNull(hit.externals?.imdb);
        }
    }

    return { tmdbId, tvdbId, imdbId, tvmazeId };
};

/** Cached per show for a few minutes so a season fill resolves the series once. */
export const resolveSeriesIds = (config, ids = {}, { fetchImpl = fetch } = {}) => {
    let cache = caches.get(fetchImpl);
    if (!cache) {
        cache = new Map();
        caches.set(fetchImpl, cache);
    }
    const key = JSON.stringify([
        ids.tmdbId || null, ids.tvdbId || null, ids.imdbId || null,
        ids.showTitle || '', ids.showYear || null, !!config?.tmdbApiKey,
    ]);
    const cached = cache.get(key);
    if (cached && Date.now() - cached.at < CACHE_MS) return cached.value;
    if (cache.size >= CACHE_MAX) cache.clear();
    const value = lookup(config, ids, fetchImpl);
    cache.set(key, { at: Date.now(), value });
    // A lookup that found nothing may have been a network blip: ask again next time.
    value.then((found) => {
        if (!Object.values(found).some(Boolean)) cache.delete(key);
    }, () => cache.delete(key));
    return value;
};
