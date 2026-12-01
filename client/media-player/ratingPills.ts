import type { PlayerRatingSources } from './playerSettings';
import type { PlayerItem } from './types';

/** One score in the ratings row: rt (critics), rta (audience), imdb, tmdb, tvdb. {@code f}: fresh / upright. */
export type RatingPill = { k: string; s: string; f?: boolean };

/**
 * The ratings row a native screen draws (title pages, Home's billboard): Rotten Tomatoes critics and audience and
 * IMDb as Settings → Rating sources allows, then TMDB and TVDB, in the same order and wording as the title page.
 */
export const ratingPills = (item: PlayerItem | null | undefined, sources: PlayerRatingSources): RatingPill[] => {
    const ratings = item?.ratings;
    if (!ratings) return [];
    const pills: RatingPill[] = [];
    const critics = sources.rtCritics ? ratings.rottenTomatoes : null;
    const audience = sources.rtAudience ? ratings.popcorn : null;
    if (critics?.percent != null && Number.isFinite(Number(critics.percent))) {
        pills.push({ k: 'rt', s: `${critics.percent}%`, f: critics.fresh !== false });
    }
    if (audience?.percent != null && Number.isFinite(Number(audience.percent))) {
        pills.push({ k: 'rta', s: `${audience.percent}%`, f: audience.fresh !== false });
    }
    if (sources.imdb && ratings.imdb?.value != null) {
        const v = ratings.imdb.value > 10 ? ratings.imdb.value / 10 : ratings.imdb.value;
        pills.push({ k: 'imdb', s: Number.isInteger(v) ? String(v) : v.toFixed(1) });
    }
    if (ratings.tmdb?.percent != null) pills.push({ k: 'tmdb', s: `${ratings.tmdb.percent}%` });
    const tvdb = ratings.tvdb?.value;
    if (tvdb != null) pills.push({ k: 'tvdb', s: tvdb <= 10 ? tvdb.toFixed(1) : `${ratings.tvdb?.percent ?? Math.round(tvdb)}%` });
    return pills;
};
