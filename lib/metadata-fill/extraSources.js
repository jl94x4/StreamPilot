/**
 * Optional episode sources used to cross-reference TMDB / TVDB / TVmaze.
 * Trakt needs a client id (metadataFillTraktClientId); OMDb an API key (metadataFillOmdbApiKey).
 */

const TIMEOUT_MS = 10_000;
const USER_AGENT = 'StreamPilot-MetadataFill/1.0 (+https://github.com/jl94x4/StreamPilot)';
const MONTHS = ['jan', 'feb', 'mar', 'apr', 'may', 'jun', 'jul', 'aug', 'sep', 'oct', 'nov', 'dec'];

const text = (value) => {
    const out = String(value || '').trim();
    return out && out.toUpperCase() !== 'N/A' ? out : null;
};

const getJson = async (fetchImpl, url, headers = {}) => {
    const res = await fetchImpl(url, {
        headers: { Accept: 'application/json', 'User-Agent': USER_AGENT, ...headers },
        signal: AbortSignal.timeout(TIMEOUT_MS),
    });
    return res.ok ? res.json() : null;
};

export const fetchTraktEpisode = async (config, ids, { fetchImpl = fetch } = {}) => {
    const clientId = String(config?.metadataFillTraktClientId || '').trim();
    if (!clientId) return null;
    const headers = { 'trakt-api-version': '2', 'trakt-api-key': clientId };
    let showId = ids.imdbId || null;
    if (!showId && (ids.tmdbId || ids.tvdbId)) {
        const [kind, id] = ids.tmdbId ? ['tmdb', ids.tmdbId] : ['tvdb', ids.tvdbId];
        const found = await getJson(fetchImpl, `https://api.trakt.tv/search/${kind}/${id}?type=show`, headers);
        showId = found?.[0]?.show?.ids?.trakt || null;
    }
    if (!showId) return null;
    const raw = await getJson(
        fetchImpl,
        `https://api.trakt.tv/shows/${showId}/seasons/${ids.seasonNumber}/episodes/${ids.episodeNumber}?extended=full`,
        headers,
    );
    if (!raw) return null;
    return {
        title: text(raw.title),
        summary: text(raw.overview),
        originallyAvailableAt: text(raw.first_aired)?.slice(0, 10) || null,
        still: null,
        source: 'trakt',
    };
};

/** OMDb dates look like "16 Dec 2026". */
export const parseOmdbDate = (value) => {
    const match = /^(\d{1,2}) ([A-Za-z]{3}) (\d{4})$/.exec(String(value || '').trim());
    if (!match) return null;
    const month = MONTHS.indexOf(match[2].toLowerCase()) + 1;
    if (!month) return null;
    return `${match[3]}-${String(month).padStart(2, '0')}-${match[1].padStart(2, '0')}`;
};

export const fetchOmdbEpisode = async (config, ids, { fetchImpl = fetch } = {}) => {
    const apiKey = String(config?.metadataFillOmdbApiKey || '').trim();
    if (!apiKey || !ids.imdbId) return null;
    const query = new URLSearchParams({
        apikey: apiKey,
        i: ids.imdbId,
        Season: String(ids.seasonNumber),
        Episode: String(ids.episodeNumber),
        plot: 'full',
    });
    const raw = await getJson(fetchImpl, `https://www.omdbapi.com/?${query}`);
    if (!raw || raw.Response === 'False') return null;
    return {
        title: text(raw.Title),
        summary: text(raw.Plot),
        originallyAvailableAt: parseOmdbDate(raw.Released),
        still: null,
        source: 'omdb',
    };
};
