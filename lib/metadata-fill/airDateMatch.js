/**
 * When a source numbers a show differently, find the episode by the day it aired.
 * Only a single episode on that exact day counts: two releases a day is ambiguous.
 */

const text = (value) => String(value || '').trim() || null;

const onlyOne = (rows, field, day) => {
    const hits = (rows || []).filter((row) => String(row?.[field] || '').slice(0, 10) === day);
    return hits.length === 1 ? hits[0] : null;
};

/** @param {{ rawGet: Function }} tmdb */
export const findTmdbEpisodeByAirDate = async (tmdb, tmdbId, seasonNumber, day) => {
    const inSeason = async (number) => {
        const season = await tmdb.rawGet(`/tv/${tmdbId}/season/${number}`, { language: 'en' })
            .catch(() => null);
        return onlyOne(season?.episodes, 'air_date', day);
    };
    let hit = await inSeason(seasonNumber);
    if (!hit) {
        // The latest season that had started by that day.
        const show = await tmdb.rawGet(`/tv/${tmdbId}`);
        const season = (show?.seasons || [])
            .filter((row) => row.season_number > 0 && row.air_date && row.air_date <= day)
            .sort((a, b) => b.air_date.localeCompare(a.air_date))[0];
        if (season && season.season_number !== seasonNumber) hit = await inSeason(season.season_number);
    }
    if (!hit) return null;
    return {
        title: text(hit.name),
        summary: text(hit.overview),
        originallyAvailableAt: day,
        still: hit.still_path ? `https://image.tmdb.org/t/p/original${hit.still_path}` : null,
        source: 'tmdb',
    };
};

/** @param {{ getEpisodesByShowId: Function, toEpisode: Function }} tvmaze */
export const findTvmazeEpisodeByAirDate = async (tvmaze, showId, day) => {
    const hit = onlyOne(await tvmaze.getEpisodesByShowId(showId), 'airdate', day);
    return hit ? tvmaze.toEpisode(hit) : null;
};
