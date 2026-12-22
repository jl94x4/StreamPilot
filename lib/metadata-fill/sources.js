/**
 * Fetch episode metadata from TMDB, TVDB, TVmaze, Trakt and OMDb, cross-check the
 * answers against each other, then merge them (preferred source first).
 */

import { createTmdbClient } from '../portal-request/tmdbClient.js';
import { createTvdbClient } from '../portal-request/tvdbClient.js';
import { createTvmazeClient } from '../portal-request/tvmazeClient.js';
import { isPlaceholderTitle } from './detect.js';
import { fetchOmdbEpisode, fetchTraktEpisode } from './extraSources.js';
import { resolveSeriesIds } from './seriesIds.js';
import { normalizeMetadataFillSourcePreference } from './settings.js';

const pickText = (...values) => {
    for (const value of values) {
        const text = String(value || '').trim();
        if (text) return text;
    }
    return null;
};

const pickDate = (...values) => {
    for (const value of values) {
        const day = String(value || '').trim().slice(0, 10);
        if (/^\d{4}-\d{2}-\d{2}$/.test(day) && !day.startsWith('0000')) return day;
    }
    return null;
};

/** Air dates further apart than this mean two sources are numbering different episodes. */
const AIR_DATE_TOLERANCE_DAYS = 7;

const hasGaps = (merged = {}) => (
    !merged.title || !merged.summary || !merged.originallyAvailableAt
);

/** Normalize titles for disagreement checks. */
export const normalizeComparableTitle = (value) => String(value || '')
    .normalize('NFKD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, ' ')
    .trim();

export const titlesDisagree = (a, b) => {
    const left = normalizeComparableTitle(a);
    const right = normalizeComparableTitle(b);
    if (!left || !right) return false;
    return left !== right;
};

const SOURCE_NAMES = ['tmdb', 'tvdb', 'tvmaze', 'trakt', 'omdb'];

const datesAgree = (a, b) => (
    Math.abs(Date.parse(a) - Date.parse(b)) <= AIR_DATE_TOLERANCE_DAYS * 86_400_000
);

/** "Episode 4" or "TBA" from a source is not a title. */
const cleanRow = (row) => {
    if (!row) return null;
    const title = String(row.title || '').trim();
    return { ...row, title: isPlaceholderTitle(title) ? null : title };
};

/**
 * The date to judge sources by: Plex's own when at least one source backs it,
 * otherwise one that two or more sources share.
 */
const referenceAirDate = (rows, airDate) => {
    const dates = rows.map(([, row]) => pickDate(row.originallyAvailableAt)).filter(Boolean);
    const known = pickDate(airDate);
    if (known && !known.startsWith('1970-01-01') && dates.some((day) => datesAgree(day, known))) {
        return known;
    }
    const support = (day) => dates.filter((other) => datesAgree(day, other)).length;
    const best = dates.reduce((top, day) => (!top || support(day) > support(top) ? day : top), null);
    return best && support(best) > 1 ? best : null;
};

/**
 * Merge with the preferred source first. A source whose air date contradicts the
 * reference is dropped, and a title two sources agree on beats a lone one.
 * `prefer: 'auto'|'tmdb'` → TMDB, TVDB, TVmaze, Trakt, OMDb.
 * @returns {{ title: string|null, summary: string|null, originallyAvailableAt: string|null, sources: string[], rejectedSources: string[], titleConflict: boolean, titles: object }}
 */
export const mergeEpisodeMetadata = (
    tmdb = null,
    tvdb = null,
    tvmaze = null,
    { prefer = 'auto', trakt = null, omdb = null, airDate = null } = {},
) => {
    const preference = normalizeMetadataFillSourcePreference(prefer);
    const given = { tmdb, tvdb, tvmaze, trakt, omdb };
    const all = SOURCE_NAMES
        .map((name) => [name, cleanRow(given[name])])
        .filter(([, row]) => row);
    const reference = referenceAirDate(all, airDate);
    const rejected = all.filter(([, row]) => {
        const day = pickDate(row.originallyAvailableAt);
        return reference && day && !datesAgree(day, reference);
    }).map(([name]) => name);
    const kept = all.filter(([name]) => !rejected.includes(name));
    const order = preference === 'tvdb'
        ? ['tvdb', 'tmdb', 'tvmaze', 'trakt', 'omdb']
        : SOURCE_NAMES;
    const ordered = order
        .map((name) => kept.find(([source]) => source === name)?.[1])
        .filter(Boolean);

    const titled = ordered.filter((row) => row.title);
    const support = (title) => titled.filter((row) => !titlesDisagree(row.title, title)).length;
    const title = titled.reduce(
        (top, row) => (!top || support(row.title) > support(top) ? row.title : top),
        null,
    );
    const titles = {};
    for (const name of SOURCE_NAMES) titles[name] = all.find(([source]) => source === name)?.[1].title || null;

    return {
        title,
        summary: pickText(...ordered.map((row) => row.summary)),
        originallyAvailableAt: pickDate(...ordered.map((row) => row.originallyAvailableAt)),
        thumbUrl: pickText(...ordered.map((row) => (/^https:\/\//i.test(String(row.still || '')) ? row.still : null))),
        sources: kept.map(([name]) => name),
        rejectedSources: rejected,
        // Conflict only when the chosen title has no majority behind it.
        titleConflict: !!title
            && titled.some((row) => titlesDisagree(row.title, title))
            && support(title) * 2 <= titled.length,
        titles,
    };
};

/**
 * @param {object} config portal config
 * @param {{ tmdbId?: string|number|null, tvdbId?: string|number|null, imdbId?: string|null, showTitle?: string, showYear?: number, airDate?: string, seasonNumber: number, episodeNumber: number }} ids
 *   The ids are the SHOW's, never the episode's.
 */
export const fetchEpisodeMetadata = async (config, ids, { fetchImpl = fetch } = {}) => {
    const seasonNumber = Number(ids.seasonNumber);
    const episodeNumber = Number(ids.episodeNumber);
    if (!Number.isFinite(seasonNumber) || !Number.isFinite(episodeNumber)) {
        return {
            title: null,
            summary: null,
            originallyAvailableAt: null,
            sources: [],
            titleConflict: false,
            titles: {},
            error: 'bad-episode-index',
        };
    }

    const series = await resolveSeriesIds(config, ids, { fetchImpl });
    const { tmdbId, tvdbId, tvmazeId } = series;
    const query = { ...series, seasonNumber, episodeNumber };
    const prefer = normalizeMetadataFillSourcePreference(config?.metadataFillSourcePreference);
    const safe = async (run) => {
        try {
            return await run();
        } catch {
            return null;
        }
    };

    const [tmdb, tvdb, tvmaze, trakt] = await Promise.all([
        safe(async () => {
            if (!tmdbId || !String(config?.tmdbApiKey || '').trim()) return null;
            const client = createTmdbClient({ tmdbApiKey: config.tmdbApiKey, fetchImpl });
            return client.tvEpisode(tmdbId, seasonNumber, episodeNumber);
        }),
        safe(async () => {
            if (!tvdbId || !String(config?.tvdbApiKey || '').trim()) return null;
            const client = createTvdbClient(config, { fetchImpl });
            return client.enabled ? client.getEpisode(tvdbId, seasonNumber, episodeNumber) : null;
        }),
        safe(async () => (tvmazeId
            ? createTvmazeClient({ fetchImpl }).getEpisodeByShowId(tvmazeId, seasonNumber, episodeNumber)
            : null)),
        safe(() => fetchTraktEpisode(config, query, { fetchImpl })),
    ]);

    const options = { prefer, trakt, airDate: ids.airDate };
    let merged = mergeEpisodeMetadata(tmdb, tvdb, tvmaze, options);
    // OMDb's free tier is capped per day, so only ask when the others leave a gap or disagree.
    if (hasGaps(merged) || merged.titleConflict) {
        const omdb = await safe(() => fetchOmdbEpisode(config, query, { fetchImpl }));
        if (omdb) merged = mergeEpisodeMetadata(tmdb, tvdb, tvmaze, { ...options, omdb });
    }

    if (!merged.title && !merged.summary && !merged.originallyAvailableAt) {
        return { ...merged, error: 'no-source-data' };
    }
    return merged;
};
