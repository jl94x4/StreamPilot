import type { PosterSetsPreview, PosterSetsSearchTitle } from './types';

export const normalizeRelatedTitle = (value?: string | null) => String(value || '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, ' ')
    .trim();

export const inferPreviewMediaType = (
    preview: PosterSetsPreview | null | undefined,
): 'movie' | 'show' => {
    const metaType = String(preview?.setMeta?.mediaType || '').trim().toLowerCase();
    if (metaType === 'show' || metaType === 'tv' || metaType === 'series') return 'show';
    if (metaType === 'movie' || metaType === 'movies') return 'movie';
    const assets = preview?.assets || [];
    if (assets.some((asset) => asset.kind === 'show')) return 'show';
    if ((preview?.shows || 0) > 0) return 'show';
    return 'movie';
};

export const relatedSetKey = (set: { provider?: string | null; setId?: string | null; url?: string | null }) => {
    const setId = set.setId != null ? String(set.setId).trim() : '';
    const provider = String(set.provider || '').trim().toLowerCase();
    if (provider && setId) return `${provider}:${setId}`;
    const url = String(set.url || '').trim().toLowerCase().replace(/\/+$/, '');
    return url || '';
};

export const pickBestRelatedTitle = (
    titles: PosterSetsSearchTitle[],
    wantTitle: string,
    wantYear?: number | null,
) => {
    const want = normalizeRelatedTitle(wantTitle);
    if (!want || !titles.length) return null;
    let best: PosterSetsSearchTitle | null = null;
    let bestScore = 0;
    for (const title of titles) {
        const normalized = normalizeRelatedTitle(title.title);
        if (!normalized) continue;
        let score = 0;
        if (normalized === want) score += 100;
        else if (normalized.includes(want) || want.includes(normalized)) score += 45;
        else continue;
        if (wantYear && title.year && Number(title.year) === Number(wantYear)) score += 25;
        if (score > bestScore) {
            bestScore = score;
            best = title;
        }
    }
    return bestScore >= 45 ? best : null;
};

const TPDB_RECENT_CONTEXT = 'ThePosterDB · Recently added';
const TPDB_FEED_CONTEXT = 'ThePosterDB · Following';

/** Catalogs that belong on TPDB New / Recent, not Discover Search. */
export const isTpdbDiscoverCatalogContext = (context?: string | null) => {
    const value = String(context || '').trim();
    return value === TPDB_RECENT_CONTEXT || value === TPDB_FEED_CONTEXT;
};

/** Search tab shares `searchSets` with TPDB New; never paint that leftover catalog there. */
export const shouldShowSearchSetGrid = ({
    searchMode,
    setCount,
    searchContext,
}: {
    searchMode: string;
    setCount: number;
    searchContext?: string | null;
}) => {
    if (setCount <= 0) return false;
    if (searchMode === 'recent' || searchMode === 'feed') return false;
    if (isTpdbDiscoverCatalogContext(searchContext)) return false;
    return true;
};

export type SearchSetsMediaFilter = 'all' | 'movie' | 'show';
export type SearchSetsSort = 'default' | 'newest' | 'oldest' | 'title' | 'posters';

export const SEARCH_SETS_MEDIA_FILTER_OPTIONS = [
    { value: 'all', label: 'Movies & series' },
    { value: 'movie', label: 'Movies' },
    { value: 'show', label: 'Series' },
] as const;

export const SEARCH_SETS_SORT_OPTIONS = [
    { value: 'default', label: 'Default order' },
    { value: 'newest', label: 'Newest first' },
    { value: 'oldest', label: 'Oldest first' },
    { value: 'title', label: 'Title A–Z' },
    { value: 'posters', label: 'Most posters' },
] as const;

export const normalizeSearchSetsMediaFilter = (value: unknown): SearchSetsMediaFilter => (
    value === 'movie' || value === 'show' ? value : 'all'
);

export const normalizeSearchSetsSort = (value: unknown): SearchSetsSort => (
    value === 'newest' || value === 'oldest' || value === 'title' || value === 'posters' ? value : 'default'
);

/** Collapse the many mediaType spellings the providers use into movie / show (collections count as movies). */
const searchSetMediaKind = (set: { mediaType?: string | null }): 'movie' | 'show' | null => {
    const raw = String(set.mediaType || '').trim().toLowerCase();
    if (raw === 'show' || raw === 'tv' || raw === 'series') return 'show';
    if (raw === 'movie' || raw === 'movies' || raw === 'collection') return 'movie';
    return null;
};

/**
 * Filter and sort Discover search results. Sets carry no upload date, but MediUX and ThePosterDB
 * set ids only ever increase, so the id is used as the "newest" order.
 * Sets with no known media type are left out while Movies or Series is selected.
 */
export const filterAndSortSearchSets = <T extends { setId?: string | number | null; title?: string | null; posterCount?: number | null; mediaType?: string | null }>(
    sets: readonly T[],
    mediaFilter: SearchSetsMediaFilter,
    sort: SearchSetsSort,
): T[] => {
    const filtered = mediaFilter === 'all'
        ? [...sets]
        : sets.filter((set) => searchSetMediaKind(set) === mediaFilter);
    if (sort === 'default') return filtered;
    const idOf = (set: T) => {
        const id = Number(set.setId);
        return Number.isFinite(id) ? id : null;
    };
    // Array.prototype.sort is stable, so ties keep the default (ranked) order.
    return filtered.sort((a, b) => {
        if (sort === 'title') return String(a.title || '').localeCompare(String(b.title || ''), undefined, { sensitivity: 'base', numeric: true });
        if (sort === 'posters') return (Number(b.posterCount) || 0) - (Number(a.posterCount) || 0);
        const ai = idOf(a);
        const bi = idOf(b);
        if (ai === null && bi === null) return 0;
        if (ai === null) return 1;
        if (bi === null) return -1;
        return sort === 'newest' ? bi - ai : ai - bi;
    });
};

const normalizeWatchUrl = (value?: string | null) => String(value || '')
    .trim()
    .split(/[?#]/)[0]
    .replace(/\/+$/, '')
    .toLowerCase();

/** The watch (if any) that is tracking the set a job applied, matched on the set URL. */
export const findWatchForSetUrl = <T extends { url?: string | null }>(
    watches: readonly T[],
    url?: string | null,
): T | null => {
    const target = normalizeWatchUrl(url);
    if (!target) return null;
    return watches.find((watch) => normalizeWatchUrl(watch.url) === target) || null;
};
