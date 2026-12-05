import { apiErrorMessage, apiFetch, PORTAL_CSRF_HEADER, PORTAL_CSRF_VALUE } from '../shared/api';
import { portalUrl } from '../shared/basePath';
import { msSinceRemoteInput, whenRemoteQuiet } from '../shared/remoteActivity';
import { DISCOVER_NETWORKS, DISCOVER_NETWORKS_EXTRA, DISCOVER_STUDIOS, DISCOVER_STUDIOS_EXTRA } from '../discovery/discoverConstants';
import { pickTmdbPersonMatch, personCreditYear, splitPersonCredits } from '../discovery/personCredits';
import { preferStudioBrowseLogos } from '../../lib/media-player/studioBrowse.js';
import {
    NETWORK_BROWSE_PRIORITY,
    STUDIO_BROWSE_PRIORITY,
    sortStudioBrowseCards,
    studioBrowseDedupeKey,
} from './studioBrowsePlate.js';
import { PLAYER_API_ROOT } from './paths';
import {
    clearPlayerItemCache,
    invalidatePlayerHomeCache,
    PLAYER_METADATA_REFRESHED_EVENT,
    readPlayerItemCache,
    writePlayerItemCache,
    writePlayerHomeCache,
    writeHeroSlidesCache,
    writePlayerLibrariesCache,
    playerHomeHasRows,
    playerHomeNeedsFull,
    PLAYER_SERVERS_EVENT,
} from './playerMemory';
import { applyRememberedProgress, browserPlaybackCaps, forgetPlayerPoster, noteItemWatched, pausePlayerWarming, plexBackdropUrl, plexImageUrl, plexLogoUrl, PLAYER_POSTER_QUALITY, prefetchPlayerImages, resumePlayerWarming, warmPlayerBackdrop, warmPlayerPoster, withWatchedProgress } from './playerUtils';
import { matchDiscoverCompanyByName } from './studioLogo.js';
import type {
    PlayerHome,
    PlayerItem,
    PlayerItemPage,
    PlayerLibraryFilters,
    PlayerLibraryHome,
    PlayerLibraryPage,
    PlayerLibraryStudios,
    PlayerPlaySession,
    PlayerPersonBundle,
    PlayerPersonCredit,
    PlayerPersonCreditRow,
    PlayerPersonPage,
    PlayerPersonProfile,
    PlayerProfile,
    PlayerSection,
    PlayerStudioBrowseCard,
    LibraryMediaFilters,
} from './types';
import { LIBRARY_MEDIA_FILTER_KEYS } from './types';

const prefetchItemBackdrop = (item?: { art?: string | null; backdropArt?: string | null; thumb?: string | null; logo?: string | null } | null) => {
    const art = item?.backdropArt || item?.art || item?.thumb;
    if (art) warmPlayerBackdrop(plexBackdropUrl(art));
    if (item?.logo) warmPlayerPoster(plexLogoUrl(item.logo));
};

/**
 * Warm what a title page shows first — season posters / episode stills and cast photos —
 * at the exact URLs MediaPlayerDetails requests, so they're cached when the page opens
 * instead of popping in one by one.
 */
const prefetchItemPageImages = (
    item?: { type?: string | null; thumb?: string | null; cast?: Array<{ thumb?: string | null }> | null } | null,
    children: Array<{ type?: string | null; thumb?: string | null }> = [],
) => {
    if (!item) return;
    const phone = typeof document !== 'undefined' && document.documentElement?.dataset?.phone === '1';
    const urls: string[] = [];
    for (const row of children.slice(0, 12)) {
        if (row.type === 'season') {
            urls.push(plexImageUrl(row.thumb || item.thumb, 300, 450, { quality: PLAYER_POSTER_QUALITY }));
        } else if (row.type === 'episode' && row.thumb) {
            urls.push(phone
                ? plexImageUrl(row.thumb, 320, 180, { quality: PLAYER_POSTER_QUALITY })
                : plexImageUrl(row.thumb, 720, 405, { quality: PLAYER_POSTER_QUALITY }));
        }
    }
    for (const person of (item.cast || []).slice(0, 12)) {
        if (person?.thumb) urls.push(plexImageUrl(person.thumb, 240, 240, { quality: 60 }));
    }
    prefetchPlayerImages(urls, 24);
};

const prefetchHeroBackdrops = (items?: Array<{ art?: string | null } | null>) => {
    const list = (items || []).filter((item) => item?.art).slice(0, 3);
    const urls: string[] = [];
    list.forEach((item) => {
        urls.push(plexBackdropUrl(item.art));
    });
    prefetchPlayerImages(urls, 3);
};

let meInflight: Promise<PlayerProfile> | null = null;
let meCache: PlayerProfile | null = null;

export const fetchMediaPlayerMe = () => {
    if (meCache) return Promise.resolve(meCache);
    if (meInflight) return meInflight;
    meInflight = (apiFetch(`${PLAYER_API_ROOT}/me`) as Promise<PlayerProfile>)
        .then((data) => {
            meCache = data;
            return data;
        })
        .finally(() => {
            meInflight = null;
        });
    return meInflight;
};

let homeInflight: Promise<PlayerHome> | null = null;
let homeInflightAt = 0;
let homeFullInflight: Promise<PlayerHome> | null = null;
/**
 * Bumped when the chosen servers change. A Home load that started before (the sign-in warm-up
 * runs while first-run setup is still open) answers with every server and every library; it must
 * not be joined by later calls or written to the Home cache after the choice was made.
 */
let homeGeneration = 0;
export const discardPendingHomeLoads = () => {
    homeGeneration += 1;
    homeInflight = null;
    homeFullInflight = null;
};
if (typeof window !== 'undefined') {
    window.addEventListener(PLAYER_SERVERS_EVENT, discardPendingHomeLoads);
}

/**
 * fresh: do not join a request that started a while ago. One begun during playback
 * (a live update) otherwise answered the refresh on the way back to Home with
 * Continue Watching as it was mid-episode.
 */
export const fetchMediaPlayerHome = (opts: { fresh?: boolean } = {}) => {
    if (homeInflight && !(opts.fresh && Date.now() - homeInflightAt > 1500)) return homeInflight;
    homeInflightAt = Date.now();
    const generation = homeGeneration;
    const request = (apiFetch(`${PLAYER_API_ROOT}/home`) as Promise<PlayerHome>)
        .then((data) => {
            if (!data?.partial && generation === homeGeneration) writePlayerHomeCache(data);
            return data;
        })
        .finally(() => {
            if (homeInflight === request) homeInflight = null;
        });
    homeInflight = request;
    return request;
};

/** Second pass for direct mode: Plex hubs, after the fast rows are already on screen. */
export const fetchMediaPlayerHomeFull = () => {
    if (homeFullInflight) return homeFullInflight;
    const request = (apiFetch(`${PLAYER_API_ROOT}/home?full=1`) as Promise<PlayerHome>)
        .finally(() => {
            if (homeFullInflight === request) homeFullInflight = null;
        });
    homeFullInflight = request;
    return request;
};

/** Kick off nav + home during auth/boot so the first paint rarely waits on cold fetches. */
export const prefetchMediaPlayerHome = () => {
    void fetchMediaPlayerLibraries().catch(() => undefined);
    void fetchMediaPlayerMe().catch(() => undefined);
    // Always warm/refresh Home in the background; UI paints from cache when present.
    const generation = homeGeneration;
    void fetchMediaPlayerHome()
        .then((data) => {
            if (generation === homeGeneration && data && playerHomeHasRows(data)) writePlayerHomeCache(data);
        })
        .catch(() => undefined);
    void fetchMediaPlayerHomeFull()
        .then((full) => {
            if (generation === homeGeneration && full && playerHomeHasRows(full)) writePlayerHomeCache(full);
        })
        .catch(() => undefined);
    const tvBoot = typeof document !== 'undefined' && (
        document.documentElement?.dataset?.tv === '1'
        || (typeof window !== 'undefined' && window.__PLEX_CLIENT__?.isTv === true)
    );
    if (tvBoot) return;
    void fetchMediaPlayerHomeHero()
        .then((data) => {
            const items = data?.enabled && Array.isArray(data.items) ? data.items : [];
            if (items.length) {
                writeHeroSlidesCache(items);
                prefetchHeroBackdrops(items);
            }
        })
        .catch(() => undefined);
};

export type MediaPlayerHomeHeroPayload = {
    enabled: boolean;
    mode?: string;
    effectiveMode?: string;
    refreshedAt?: number | null;
    expiresAt?: number | null;
    items: Array<{
        ratingKey: string;
        title: string;
        type: string;
        year?: number | null;
        summary?: string;
        thumb?: string | null;
        art?: string | null;
        logo?: string | null;
        backdropUrl?: string | null;
        posterUrl?: string | null;
        tmdbId?: number | null;
        canPlay?: boolean;
    }>;
    reason?: string;
};

export const fetchMediaPlayerHomeHero = () => (
    (apiFetch(`${PLAYER_API_ROOT}/home-hero`) as Promise<MediaPlayerHomeHeroPayload>)
        .then((data) => {
            if (data?.enabled && Array.isArray(data.items)) prefetchHeroBackdrops(data.items);
            return data;
        })
);

export const fetchMediaPlayerHomeHeroRefresh = () => (
    apiFetch(`${PLAYER_API_ROOT}/home-hero?refresh=1`) as Promise<MediaPlayerHomeHeroPayload>
);

export const fetchMediaPlayerHomeHeroConfig = () => (
    apiFetch(`${PLAYER_API_ROOT}/home-hero-config`) as Promise<{
        mode: string;
        seasonalInWindowOnly: boolean;
        continueWatchingSeasonPoster?: boolean;
    }>
);

export const saveMediaPlayerHomeHeroConfig = (payload: {
    mode: string;
    seasonalInWindowOnly: boolean;
    continueWatchingSeasonPoster?: boolean;
}) => (
    apiFetch(`${PLAYER_API_ROOT}/home-hero-config`, {
        method: 'PUT',
        body: JSON.stringify(payload),
    }) as Promise<{
        mode: string;
        seasonalInWindowOnly: boolean;
        continueWatchingSeasonPoster?: boolean;
        saved?: boolean;
    }>
);

let librariesSerial = 0;

const delayMs = (ms: number) => new Promise<void>((resolve) => {
    window.setTimeout(resolve, ms);
});

/** Nav library list — retries briefly so a cold PMS does not leave the side rail empty. */
export const fetchMediaPlayerLibraries = async () => {
    const serial = ++librariesSerial;
    let lastError: unknown;
    for (let attempt = 0; attempt < 3; attempt += 1) {
        if (serial !== librariesSerial) {
            return { libraries: [] as PlayerSection[], stale: true };
        }
        try {
            const data = await (apiFetch(`${PLAYER_API_ROOT}/libraries`) as Promise<{ libraries: PlayerSection[] }>);
            if (serial !== librariesSerial) return { ...data, stale: true };
            const libraries = Array.isArray(data?.libraries) ? data.libraries : [];
            if (libraries.length) writePlayerLibrariesCache(libraries);
            return { ...data, libraries };
        } catch (error) {
            lastError = error;
            if (attempt < 2 && serial === librariesSerial) {
                await delayMs(450 * (attempt + 1));
                continue;
            }
        }
    }
    throw lastError || new Error('Failed to load libraries');
};

export type LibraryQueryOptions = {
        sort?: string;
        genre?: string;
        decade?: string;
        year?: string;
        contentRating?: string;
        resolution?: string;
        studio?: string;
        network?: string;
        country?: string;
        collection?: string;
        audioLanguage?: string;
        subtitleLanguage?: string;
        actor?: string;
        director?: string;
        writer?: string;
        producer?: string;
        label?: string;
        unwatched?: boolean;
        inProgress?: boolean;
        hdr?: boolean;
        duplicate?: boolean;
        letter?: string;
        media?: LibraryMediaFilters;
};

/** The filter / sort / letter part of a library page request (everything but start and size). */
export const libraryQueryParams = (opts: LibraryQueryOptions = {}): URLSearchParams => {
    const qs = new URLSearchParams();
    for (const key of LIBRARY_MEDIA_FILTER_KEYS) {
        const value = String(opts.media?.[key] || '').trim();
        if (value) qs.set(key, value);
    }
    if (opts.sort) qs.set('sort', opts.sort);
    if (opts.genre) qs.set('genre', opts.genre);
    if (opts.decade) qs.set('decade', opts.decade);
    if (opts.year) qs.set('year', opts.year);
    if (opts.contentRating) qs.set('contentRating', opts.contentRating);
    if (opts.resolution) qs.set('resolution', opts.resolution);
    if (opts.studio) qs.set('studio', opts.studio);
    if (opts.network) qs.set('network', opts.network);
    if (opts.country) qs.set('country', opts.country);
    if (opts.collection) qs.set('collection', opts.collection);
    if (opts.audioLanguage) qs.set('audioLanguage', opts.audioLanguage);
    if (opts.subtitleLanguage) qs.set('subtitleLanguage', opts.subtitleLanguage);
    if (opts.actor) qs.set('actor', opts.actor);
    if (opts.director) qs.set('director', opts.director);
    if (opts.writer) qs.set('writer', opts.writer);
    if (opts.producer) qs.set('producer', opts.producer);
    if (opts.label) qs.set('label', opts.label);
    if (opts.inProgress) qs.set('inProgress', '1');
    else if (opts.unwatched) qs.set('unwatched', '1');
    if (opts.hdr) qs.set('hdr', '1');
    if (opts.duplicate) qs.set('duplicate', '1');
    if (opts.letter) qs.set('letter', opts.letter);
    return qs;
};

export const fetchMediaPlayerLibrary = (
    sectionKey: string,
    start = 0,
    size = 50,
    opts: LibraryQueryOptions = {},
) => {
    const qs = new URLSearchParams({ start: String(start), size: String(size) });
    libraryQueryParams(opts).forEach((value, key) => qs.set(key, value));
    return apiFetch(`${PLAYER_API_ROOT}/libraries/${encodeURIComponent(sectionKey)}?${qs}`) as Promise<PlayerLibraryPage>;
};

export const fetchMediaPlayerLibraryHome = (sectionKey: string, opts: { fast?: boolean } = {}) => (
    apiFetch(
        `${PLAYER_API_ROOT}/libraries/${encodeURIComponent(sectionKey)}/home${opts.fast ? '?fast=1' : ''}`,
    ) as Promise<PlayerLibraryHome>
);

export const fetchMediaPlayerLibraryFilters = (sectionKey: string) => (
    apiFetch(`${PLAYER_API_ROOT}/libraries/${encodeURIComponent(sectionKey)}/filters`) as Promise<PlayerLibraryFilters>
);

export const fetchMediaPlayerCollections = (sectionKey: string) => (
    apiFetch(`${PLAYER_API_ROOT}/libraries/${encodeURIComponent(sectionKey)}/collections`) as Promise<{ title: string; items: PlayerItem[] }>
);

export const fetchMediaPlayerLibraryStudios = async (sectionKey: string) => {
    const data = await apiFetch(
        `${PLAYER_API_ROOT}/libraries/${encodeURIComponent(sectionKey)}/studios`,
    ) as PlayerLibraryStudios;
    const attachLogo = (
        cards: PlayerStudioBrowseCard[] | undefined,
        catalog: Array<{ name: string; logoPath: string }>,
        priority: string[],
    ) => sortStudioBrowseCards(
        preferStudioBrowseLogos(
            (Array.isArray(cards) ? cards : []).map((card) => {
                const hit = matchDiscoverCompanyByName(card.title, catalog);
                const logoPath = hit?.logoPath ? String(hit.logoPath) : (card.logoPath || '');
                return {
                    ...card,
                    // Prefer the catalog display name when we matched a brand logo.
                    title: hit?.name ? String(hit.name) : card.title,
                    logoPath: logoPath || undefined,
                };
            }),
            undefined,
            studioBrowseDedupeKey,
        ),
        priority,
    );
    return {
        networks: attachLogo(data?.networks, [...DISCOVER_NETWORKS, ...DISCOVER_NETWORKS_EXTRA], NETWORK_BROWSE_PRIORITY),
        studios: attachLogo(data?.studios, [...DISCOVER_STUDIOS, ...DISCOVER_STUDIOS_EXTRA], STUDIO_BROWSE_PRIORITY),
    } as PlayerLibraryStudios;
};

export const fetchMediaPlayerCollection = (ratingKey: string, sectionKey?: string) => {
    const qs = sectionKey ? `?section=${encodeURIComponent(sectionKey)}` : '';
    return apiFetch(`${PLAYER_API_ROOT}/collection/${encodeURIComponent(ratingKey)}${qs}`) as Promise<PlayerItemPage>;
};

/** Title-art covers (Heroes rows) for titles on a View more page, keyed by ratingKey. */
export const fetchMediaPlayerHeroArt = async (items: Array<{ ratingKey?: string; serverId?: string | null }>) => {
    const byServer = new Map<string, string[]>();
    for (const item of items) {
        const key = String(item.ratingKey || '').trim();
        if (!key) continue;
        const server = String(item.serverId || '');
        byServer.set(server, [...(byServer.get(server) || []), key]);
    }
    const art: Record<string, string> = {};
    for (const [server, keys] of byServer) {
        for (let index = 0; index < keys.length; index += 40) {
            const qs = new URLSearchParams({ keys: keys.slice(index, index + 40).join(',') });
            if (server) qs.set('server', server);
            try {
                const data = await apiFetch(`${PLAYER_API_ROOT}/hero-art?${qs.toString()}`) as { art?: Record<string, string> };
                Object.assign(art, data?.art || {});
            } catch { /* a missing cover just keeps the plain still */ }
        }
    }
    return art;
};

type HubPage = { title: string; items: PlayerItem[]; hasMore?: boolean; nextStart?: number; random?: boolean };
/**
 * The View more card fetches its row's full list for the posters behind it; the View more page
 * asks for the same list. Share one request (and keep the answer briefly) so opening the page is
 * instant and the server is asked once.
 */
const hubFetches = new Map<string, { at: number; promise: Promise<HubPage> }>();
const HUB_CACHE_TTL_MS = 2 * 60_000;

export const fetchMediaPlayerHub = (path: string, opts: { title?: string; identifier?: string; limit?: number; start?: number; size?: number } = {}) => {
    const qs = new URLSearchParams({ path });
    if (opts.title) qs.set('title', opts.title);
    if (opts.identifier) qs.set('identifier', opts.identifier);
    if (opts.limit) qs.set('limit', String(opts.limit));
    // Next page of the list: where the last one stopped, and how many more.
    if (opts.size) {
        qs.set('start', String(Math.max(0, opts.start || 0)));
        qs.set('size', String(opts.size));
    }
    const key = qs.toString();
    const hit = hubFetches.get(key);
    if (hit && Date.now() - hit.at < HUB_CACHE_TTL_MS) return hit.promise;
    const promise = apiFetch(`${PLAYER_API_ROOT}/hub?${key}`) as Promise<HubPage>;
    hubFetches.set(key, { at: Date.now(), promise });
    // A failure is not worth keeping: the next ask tries again.
    promise.catch(() => { if (hubFetches.get(key)?.promise === promise) hubFetches.delete(key); });
    return promise;
};

let historyInflight: Promise<{ items: PlayerItem[] }> | null = null;

/** This profile's watch history, newest first (one request per library, never cached). */
export const fetchMediaPlayerHistory = () => {
    if (historyInflight) return historyInflight;
    historyInflight = apiFetch(`${PLAYER_API_ROOT}/history`)
        .then((data: { items?: PlayerItem[] }) => ({ items: Array.isArray(data?.items) ? data.items : [] }))
        .finally(() => { historyInflight = null; });
    return historyInflight;
};

type InsightsData = { items: PlayerItem[]; incomplete: boolean };
let insightsInflight: Promise<InsightsData> | null = null;
let insightsCache: { at: number; items: PlayerItem[] } | null = null;
const INSIGHTS_CACHE_TTL_MS = 3 * 60_000;

/** Everything this profile has watched, for the Insights page. Kept a few minutes between visits. */
export const fetchMediaPlayerInsights = (opts: { force?: boolean; quick?: boolean } = {}) => {
    if (opts.quick) {
        // Only the newest page of every library: enough to open the page at once.
        return (apiFetch(`${PLAYER_API_ROOT}/insights?depth=quick`) as Promise<{ items?: PlayerItem[]; incomplete?: boolean }>)
            .then((data) => ({ items: Array.isArray(data?.items) ? data.items : [], incomplete: data?.incomplete === true }));
    }
    if (!opts.force && insightsCache && Date.now() - insightsCache.at < INSIGHTS_CACHE_TTL_MS) {
        return Promise.resolve({ items: insightsCache.items, incomplete: false });
    }
    if (insightsInflight) return insightsInflight;
    insightsInflight = (apiFetch(`${PLAYER_API_ROOT}/insights`) as Promise<{ items?: PlayerItem[]; incomplete?: boolean }>)
        .then((data) => {
            const items = Array.isArray(data?.items) ? data.items : [];
            const incomplete = data?.incomplete === true;
            // A partial answer is not kept: the next visit asks again.
            insightsCache = incomplete ? null : { at: Date.now(), items };
            return { items, incomplete };
        })
        .finally(() => { insightsInflight = null; });
    return insightsInflight;
};

let playlistsInflight: Promise<{ items: PlayerItem[] }> | null = null;
let playlistsCache: { at: number; items: PlayerItem[] } | null = null;
const PLAYLISTS_CACHE_TTL_MS = 60_000;

export const fetchMediaPlayerPlaylists = (opts: { force?: boolean } = {}) => {
    if (!opts.force && playlistsCache && Date.now() - playlistsCache.at < PLAYLISTS_CACHE_TTL_MS) {
        return Promise.resolve({ items: playlistsCache.items });
    }
    if (!opts.force && playlistsInflight) return playlistsInflight;
    playlistsInflight = apiFetch(`${PLAYER_API_ROOT}/playlists`)
        .then((data: { items?: PlayerItem[] }) => {
            const items = Array.isArray(data?.items) ? data.items : [];
            playlistsCache = { at: Date.now(), items };
            return { items };
        })
        .finally(() => {
            playlistsInflight = null;
        });
    return playlistsInflight;
};

export const fetchMediaPlayerPlaylist = (ratingKey: string) => (
    apiFetch(`${PLAYER_API_ROOT}/playlists/${encodeURIComponent(ratingKey)}`) as Promise<PlayerItemPage>
);

export const createMediaPlayerPlaylist = async (title: string, ratingKey?: string) => {
    const created = await apiFetch(`${PLAYER_API_ROOT}/playlists`, {
        method: 'POST',
        body: JSON.stringify({ title, ratingKey }),
    }) as { item: PlayerItem };
    playlistsCache = null;
    return created;
};

export const addMediaPlayerPlaylistItem = (playlistKey: string, ratingKey: string) => (
    apiFetch(`${PLAYER_API_ROOT}/playlists/${encodeURIComponent(playlistKey)}/items`, {
        method: 'POST',
        body: JSON.stringify({ ratingKey }),
    })
);

export type CollectionTarget = { ratingKey: string; title: string; hasItem: boolean };

/** The title's library collections it could go into (manual ones only). Owner-only, app only. */
export const fetchMediaPlayerCollectionTargets = (ratingKey: string, serverId?: string | null) => {
    const qs = new URLSearchParams({ ratingKey });
    if (serverId) qs.set('serverId', serverId);
    return apiFetch(`${PLAYER_API_ROOT}/collection-targets?${qs.toString()}`) as Promise<{ items: CollectionTarget[] }>;
};

export const addMediaPlayerCollectionItem = (collectionKey: string, ratingKey: string, serverId?: string | null) => (
    apiFetch(`${PLAYER_API_ROOT}/collections/${encodeURIComponent(collectionKey)}/items`, {
        method: 'POST',
        body: JSON.stringify({ ratingKey, serverId: serverId || undefined }),
    })
);

export const createMediaPlayerCollection = (title: string, ratingKey: string, serverId?: string | null) => (
    apiFetch(`${PLAYER_API_ROOT}/collections`, {
        method: 'POST',
        body: JSON.stringify({ title, ratingKey, serverId: serverId || undefined }),
    })
);

export const setMediaPlayerWatched = async (
    ratingKey: string,
    watched: boolean,
    item?: PlayerItem | null,
    opts?: { skipNote?: boolean },
) => {
    const serverQuery = item?.serverId ? `?server=${encodeURIComponent(item.serverId)}` : '';
    await apiFetch(`${PLAYER_API_ROOT}/${watched ? 'scrobble' : 'unscrobble'}/${encodeURIComponent(ratingKey)}${serverQuery}`, {
        method: 'POST',
    });
    if (opts?.skipNote) return;
    let continueWith: PlayerItem | null = null;
    let restoreContinue: PlayerItem | null = null;
    const advanceContinue = watched && (item?.type === 'episode' || item?.type === 'show' || item?.type === 'season');
    if (watched && item?.type === 'episode') {
        try {
            const data = await fetchMediaPlayerNext(ratingKey, item?.serverId);
            continueWith = data?.item?.type === 'episode' && !data.item.watched ? data.item : null;
        } catch {
            continueWith = null;
        }
    }
    if (watched && (item?.type === 'show' || item?.type === 'season')) {
        try {
            const page = await fetchMediaPlayerItem(ratingKey, { core: true, serverId: item.serverId || null });
            continueWith = page.onDeck && !page.onDeck.watched ? page.onDeck : null;
        } catch {
            continueWith = null;
        }
    }
    if (!watched && item?.type === 'episode') {
        restoreContinue = { ...item, watched: false, viewOffsetMs: 0 };
    }
    if (!watched && (item?.type === 'show' || item?.type === 'season')) {
        try {
            const page = await fetchMediaPlayerItem(ratingKey, { core: true, serverId: item.serverId || null });
            restoreContinue = page.onDeck || null;
        } catch {
            restoreContinue = null;
        }
    }
    noteItemWatched(ratingKey, watched, continueWith, advanceContinue, restoreContinue);
};

/** Scrobble every episode in a season, then the season itself so leaf counts match. */
export const setSeasonEpisodesWatched = async (seasonKey: string, watched: boolean, serverId?: string | null) => {
    const page = await fetchMediaPlayerItem(seasonKey, { core: true, serverId: serverId || null });
    const episodeKeys = (page.children || [])
        .filter((row) => row.type === 'episode' && row.ratingKey)
        .map((row) => row.ratingKey);
    const keys = [...new Set([...episodeKeys, seasonKey])];
    const queue = keys.slice();
    let failed = false;
    const workers = Array.from({ length: Math.min(4, Math.max(queue.length, 1)) }, async () => {
        while (queue.length && !failed) {
            const key = queue.shift();
            if (!key) return;
            try {
                await setMediaPlayerWatched(key, watched, undefined, { skipNote: true });
            } catch {
                failed = true;
            }
        }
    });
    await Promise.all(workers);
    if (failed) throw new Error('Could not update every episode.');
    let restoreContinue: PlayerItem | null = null;
    let continueWith: PlayerItem | null = null;
    try {
        const fresh = await fetchMediaPlayerItem(seasonKey, { core: true, serverId: serverId || null });
        if (watched) continueWith = fresh.onDeck && !fresh.onDeck.watched ? fresh.onDeck : null;
        else restoreContinue = fresh.onDeck || null;
    } catch {
        restoreContinue = page.onDeck || null;
    }
    noteItemWatched(seasonKey, watched, continueWith, watched && !!continueWith, restoreContinue);
    return episodeKeys.length;
};

/** serverId: with several servers the same id exists on each, so say which one owns it. */
export const removeMediaPlayerProgress = (ratingKey: string, serverId?: string | null) => (
    apiFetch(`${PLAYER_API_ROOT}/progress/${encodeURIComponent(ratingKey)}${serverId ? `?server=${encodeURIComponent(serverId)}` : ''}`, {
        method: 'DELETE',
    })
);

export const deleteMediaPlayerItem = (ratingKey: string) => (
    apiFetch(`${PLAYER_API_ROOT}/item/${encodeURIComponent(ratingKey)}`, {
        method: 'DELETE',
    })
);

const metadataFingerprint = (item: PlayerItem | null | undefined) => {
    if (!item) return '';
    return [
        item.thumb,
        item.art,
        item.logo,
        item.title,
        item.showTitle,
        item.year,
        String(item.summary || '').slice(0, 160),
        (item as { thumbPath?: string | null }).thumbPath,
    ].map((value) => String(value || '')).join('\0');
};

const sleepMs = (ms: number) => new Promise<void>((resolve) => {
    window.setTimeout(resolve, ms);
});

export type MetadataRefreshResult = {
    ok: boolean;
    /** True when Plex metadata visibly changed vs the pre-refresh snapshot. */
    updated: boolean;
    item?: PlayerItem | null;
};

/** Libraries being scanned right now: a second press while one runs is ignored (a scan storm can stall a busy server). */
const libraryScansRunning = new Set<string>();

/**
 * Ask Plex to scan a library for new / changed files (Plex "Scan Library Files"), or with `refresh` to refresh all
 * of its metadata. Plex only allows the server's owner / admins. Resolves false when a scan of that library was
 * already started from here a moment ago.
 */
export const scanMediaPlayerLibrary = async (libraryId: string, opts: { refresh?: boolean } = {}): Promise<boolean> => {
    const id = String(libraryId || '').trim();
    if (!id) throw new Error('Library not found.');
    const slot = `${id}|${opts.refresh ? 'refresh' : 'scan'}`;
    if (libraryScansRunning.has(slot)) return false;
    libraryScansRunning.add(slot);
    try {
        await apiFetch(`${PLAYER_API_ROOT}/library/${encodeURIComponent(id)}/scan`, {
            method: 'POST',
            body: JSON.stringify({ refresh: opts.refresh === true }),
        });
    } catch (error) {
        libraryScansRunning.delete(slot);
        throw error;
    }
    // Plex runs the scan in the background; keep repeat presses off for a short while.
    window.setTimeout(() => libraryScansRunning.delete(slot), 30_000);
    return true;
};

/**
 * Ask Plex to refresh metadata, then poll until art/title/etc change (or timeout).
 * On change: drop caches, warm new posters, and notify Home / Details.
 */
export const refreshMediaPlayerItemMetadata = async (
    ratingKey: string,
    opts?: { serverId?: string | null; baseline?: PlayerItem | null },
): Promise<MetadataRefreshResult> => {
    const key = String(ratingKey || '').trim();
    if (!key) throw new Error('Invalid title.');
    const serverId = opts?.serverId || null;
    const baseline = opts?.baseline || readPlayerItemCache(key)?.item || null;
    const before = metadataFingerprint(baseline);
    if (baseline?.thumb) forgetPlayerPoster(baseline.thumb);
    if (baseline?.art) forgetPlayerPoster(baseline.art);

    await apiFetch(withServerQuery(`${PLAYER_API_ROOT}/item/${encodeURIComponent(key)}/refresh`, serverId), {
        method: 'POST',
    });

    const startedAt = Date.now();
    const deadline = startedAt + 90_000;
    let last: PlayerItem | null = null;
    while (Date.now() < deadline) {
        await sleepMs(2000);
        clearPlayerItemCache(key);
        try {
            const page = await fetchMediaPlayerItem(key, { core: true, serverId });
            last = page?.item || null;
            if (!last) continue;
            const changed = before
                ? metadataFingerprint(last) !== before
                : Date.now() >= startedAt + 4000;
            if (!changed) continue;
            invalidatePlayerHomeCache();
            if (last.thumb) prefetchPlayerImages([last.thumb], 1);
            if (typeof window !== 'undefined') {
                window.dispatchEvent(new CustomEvent(PLAYER_METADATA_REFRESHED_EVENT, {
                    detail: { ratingKey: key, serverId, item: last },
                }));
            }
            return { ok: true, updated: true, item: last };
        } catch {
            /* keep polling while Plex agents run */
        }
    }

    if (last) {
        invalidatePlayerHomeCache();
        if (typeof window !== 'undefined') {
            window.dispatchEvent(new CustomEvent(PLAYER_METADATA_REFRESHED_EVENT, {
                detail: { ratingKey: key, serverId, item: last },
            }));
        }
    }
    return { ok: true, updated: false, item: last };
};

export const mediaPlayerDownloadUrl = (ratingKey: string, mediaIndex = 0) => {
    const qs = new URLSearchParams({ download: '1' });
    if (mediaIndex) qs.set('mediaIndex', String(mediaIndex));
    return `${PLAYER_API_ROOT}/file/${encodeURIComponent(ratingKey)}?${qs}`;
};

/** Absolute PMS/portal part URL + headers for phone in-app offline downloads. */
export const resolveMediaPlayerDownloadSource = (
    ratingKey: string,
    opts: { mediaIndex?: number; serverId?: string | null; quality?: string } = {},
) => {
    const params = new URLSearchParams();
    if (opts.mediaIndex != null) params.set('mediaIndex', String(opts.mediaIndex));
    if (opts.quality && opts.quality !== 'original') params.set('quality', opts.quality);
    if (opts.serverId) params.set('server', opts.serverId);
    const qs = params.toString() ? `?${params}` : '';
    return apiFetch(`${PLAYER_API_ROOT}/download-source/${encodeURIComponent(ratingKey)}${qs}`) as Promise<{
        url: string;
        headers: Record<string, string>;
        fileName: string;
        bytes: number;
        ratingKey: string;
        title: string;
        type: string;
        thumb?: string | null;
        serverId?: string;
        plexGuid?: string | null;
    }>;
};

/** Trigger a browser file download without navigating away (large media-safe). */
export const startMediaPlayerDownload = async (ratingKey: string, mediaIndex = 0) => {
    const href = portalUrl(mediaPlayerDownloadUrl(ratingKey, mediaIndex));
    const probe = await fetch(href, {
        method: 'GET',
        credentials: 'same-origin',
        cache: 'no-store',
        headers: {
            Accept: '*/*',
            Range: 'bytes=0-0',
            [PORTAL_CSRF_HEADER]: PORTAL_CSRF_VALUE,
        },
    });
    if (!probe.ok && probe.status !== 206) {
        const text = await probe.text().catch(() => '');
        throw new Error(apiErrorMessage(probe.status, text));
    }
    try {
        if (probe.body && typeof probe.body.cancel === 'function') await probe.body.cancel();
    } catch {
        /* ignore */
    }

    // Prefer a real navigation download. Keep the element briefly — removing it
    // immediately can cancel the browser's download in some engines.
    const anchor = document.createElement('a');
    anchor.href = href;
    anchor.target = '_blank';
    anchor.rel = 'noopener';
    anchor.style.display = 'none';
    document.body.appendChild(anchor);
    anchor.click();
    window.setTimeout(() => {
        try { anchor.remove(); } catch { /* ignore */ }
    }, 2000);
};

const withServerQuery = (path: string, serverId?: string | null) => {
    const id = String(serverId || '').trim();
    if (!id) return path;
    return `${path}${path.includes('?') ? '&' : '?'}server=${encodeURIComponent(id)}`;
};

export const fetchMediaPlayerNext = (ratingKey: string, serverId?: string | null) => (
    apiFetch(withServerQuery(`${PLAYER_API_ROOT}/next/${encodeURIComponent(ratingKey)}`, serverId)) as Promise<{ item: PlayerItem | null }>
);

export const fetchMediaPlayerNeighbors = (ratingKey: string, serverId?: string | null) => (
    apiFetch(withServerQuery(`${PLAYER_API_ROOT}/neighbors/${encodeURIComponent(ratingKey)}`, serverId)) as Promise<{
        previous: PlayerItem | null;
        next: PlayerItem | null;
    }>
);

const itemInflight = new Map<string, Promise<PlayerItemPage>>();

const castCache = new Map<string, PlayerPersonCredit[]>();

/** Cast only (one small metadata read), remembered for the session. For the player's cast strip. */
export const fetchMediaPlayerCast = async (ratingKey: string, serverId?: string | null): Promise<PlayerPersonCredit[]> => {
    const key = `${serverId || ''}|${ratingKey}`;
    const hit = castCache.get(key);
    if (hit) return hit;
    const qs = serverId ? `?server=${encodeURIComponent(serverId)}` : '';
    const data = await apiFetch(`${PLAYER_API_ROOT}/item/${encodeURIComponent(ratingKey)}/cast${qs}`) as { cast?: PlayerPersonCredit[] };
    const cast = Array.isArray(data?.cast) ? data.cast : [];
    castCache.set(key, cast);
    return cast;
};

export type ArtistFacts = {
    styles?: string[];
    moods?: string[];
    activeSince?: number;
    kind?: 'person' | 'group' | '';
    begin?: string;
    end?: string;
    beginArea?: string;
};
/** Style / mood tags, active since, and born or formed (date and place) for an artist page. */
export const fetchArtistFacts = async (ratingKey: string, serverId?: string | null): Promise<ArtistFacts> => {
    const qs = serverId ? `?server=${encodeURIComponent(serverId)}` : '';
    return (await apiFetch(`${PLAYER_API_ROOT}/item/${encodeURIComponent(ratingKey)}/artist-facts${qs}`) as ArtistFacts) || {};
};

/** A radio mix seeded by a track, album or artist (Plex's sonic analysis and similar artists). */
export const fetchMusicRadio = async (ratingKey: string, serverId?: string | null): Promise<PlayerItem[]> => {
    const qs = serverId ? `?server=${encodeURIComponent(serverId)}` : '';
    const data = await apiFetch(`${PLAYER_API_ROOT}/item/${encodeURIComponent(ratingKey)}/radio${qs}`) as { items?: PlayerItem[] };
    return Array.isArray(data?.items) ? data.items : [];
};

/** An artist's ten most popular tracks (Plex's popularity, then plays), remembered for the session. */
const popularTracksCache = new Map<string, PlayerItem[]>();
export const fetchArtistPopularTracks = async (ratingKey: string, serverId?: string | null): Promise<PlayerItem[]> => {
    const key = `${serverId || ''}|${ratingKey}`;
    const hit = popularTracksCache.get(key);
    if (hit) return hit;
    const qs = serverId ? `?server=${encodeURIComponent(serverId)}` : '';
    const data = await apiFetch(`${PLAYER_API_ROOT}/item/${encodeURIComponent(ratingKey)}/popular-tracks${qs}`) as { tracks?: PlayerItem[] };
    const tracks = Array.isArray(data?.tracks) ? data.tracks : [];
    popularTracksCache.set(key, tracks);
    return tracks;
};

export const fetchMediaPlayerItem = (ratingKey: string, opts: { core?: boolean; serverId?: string | null } = {}) => {
    const key = `${opts.serverId || ''}|${ratingKey}|${opts.core ? '1' : '0'}`;
    const existing = itemInflight.get(key);
    if (existing) return existing;
    const params = new URLSearchParams();
    if (opts.core) params.set('core', '1');
    if (opts.serverId) params.set('server', opts.serverId);
    const qs = params.toString() ? `?${params}` : '';
    const promise = (apiFetch(`${PLAYER_API_ROOT}/item/${encodeURIComponent(ratingKey)}${qs}`) as Promise<PlayerItemPage>)
        .then((data) => {
            const prev = readPlayerItemCache(ratingKey, opts.serverId);
            const children = (data.children || []).map((row) => applyRememberedProgress(row));
            const item = applyRememberedProgress(withWatchedProgress(data.item, children));
            const page = {
                ...data,
                item,
                children,
            };
            writePlayerItemCache(ratingKey, {
                item,
                children,
                extras: data.extras?.length ? data.extras : (prev?.extras || []),
                related: data.related?.length ? data.related : (prev?.related || []),
                onDeck: data.onDeck !== undefined ? data.onDeck : (prev?.onDeck ?? null),
            }, opts.serverId || item?.serverId);
            prefetchItemBackdrop(item);
            // Home's lightweight (core) fetches run for every nearby card as the remote moves; warming
            // each one's season stills and cast photos was 70+ image requests per row change. Those
            // are warmed for the card the remote rests on (prefetchMediaPlayerItem) or on a full fetch.
            if (!opts.core) prefetchItemPageImages(item, children);
            return page;
        })
        .finally(() => {
            itemInflight.delete(key);
        });
    itemInflight.set(key, promise);
    return promise;
};

/**
 * Prefetch entries are item refs: `serverId::ratingKey` (or a bare key). Rating keys repeat
 * across Plex servers, so a bare key fetched and cached another server's title.
 */
export const playerItemRef = (item?: { ratingKey?: string | number | null; serverId?: string | null } | null) => {
    const key = String(item?.ratingKey || '').trim();
    const server = String(item?.serverId || '').trim();
    return key && server ? `${server}::${key}` : key;
};

const parseItemRef = (ref: string) => {
    const at = ref.lastIndexOf('::');
    return at > 0
        ? { serverId: ref.slice(0, at), ratingKey: ref.slice(at + 2) }
        : { serverId: '', ratingKey: ref };
};

const validItemRef = (ref: string) => /^\d+$/.test(parseItemRef(ref).ratingKey);

const cachedForRef = (ref: string) => {
    const { serverId, ratingKey } = parseItemRef(ref);
    return readPlayerItemCache(ratingKey, serverId || null);
};

/** Warm overview cache while a poster is focused (TV leanback). */
const prefetchQueue: string[] = [];
/** Item refs for the TV row on screen, focused poster first. */
let prefetchRow: string[] = [];
let prefetchRowEpoch = 0;
let prefetchRunning = 0;
let prefetchPaused = false;
let prefetchPauseDepth = 0;
const PREFETCH_CONCURRENCY = 2;
const PREFETCH_CAP = 24;

const itemRequestInflight = (ref: string) => {
    const { serverId, ratingKey } = parseItemRef(ref);
    const core = `|${ratingKey}|1`;
    const full = `|${ratingKey}|0`;
    for (const id of itemInflight.keys()) {
        if (!id.endsWith(core) && !id.endsWith(full)) continue;
        if (!serverId || id.startsWith(`${serverId}|`)) return true;
    }
    return false;
};

const uniquePrefetchKeys = (ratingKeys: string[]) => {
    const seen = new Set<string>();
    const out: string[] = [];
    for (const raw of ratingKeys) {
        const key = String(raw || '').trim();
        if (!key || !validItemRef(key) || seen.has(key)) continue;
        seen.add(key);
        out.push(key);
        if (out.length >= PREFETCH_CAP) break;
    }
    return out;
};

const rebuildPrefetchQueue = () => {
    prefetchQueue.length = 0;
    for (const key of prefetchRow) {
        const cached = cachedForRef(key);
        if (cached?.item) continue;
        if (itemRequestInflight(key)) continue;
        prefetchQueue.push(key);
    }
};

const isTvRemoteBusy = () => msSinceRemoteInput() < 350;
let prefetchWaiting = false;
const runPrefetchQueue = () => {
    if (prefetchPaused) return;
    // Mapping a Plex item answer is real work on a TV stick: do it between presses, not during one.
    if (isTvRemoteBusy() && prefetchQueue.length) {
        if (!prefetchWaiting) {
            prefetchWaiting = true;
            whenRemoteQuiet(() => { prefetchWaiting = false; runPrefetchQueue(); }, 450, 5000);
        }
        return;
    }
    while (prefetchRunning < PREFETCH_CONCURRENCY && prefetchQueue.length) {
        const key = prefetchQueue.shift();
        if (!key) break;
        if (itemRequestInflight(key)) continue;
        const cached = cachedForRef(key);
        if (cached?.item) {
            prefetchItemBackdrop(cached.item);
            continue;
        }
        prefetchRunning += 1;
        const ref = parseItemRef(key);
        void fetchMediaPlayerItem(ref.ratingKey, { core: true, serverId: ref.serverId || null })
            .catch(() => undefined)
            .finally(() => {
                prefetchRunning = Math.max(0, prefetchRunning - 1);
                runPrefetchQueue();
            });
    }
};

const prioritizeTvRowItem = (ref: string) => {
    const key = String(ref || '').trim();
    if (!key || !validItemRef(key)) return;
    const index = prefetchRow.indexOf(key);
    if (index > 0) {
        prefetchRow = prefetchRow.slice(index).concat(prefetchRow.slice(0, index));
    } else if (index < 0) {
        prefetchRow = uniquePrefetchKeys([key, ...prefetchRow]);
    }
    rebuildPrefetchQueue();
    runPrefetchQueue();
};

/** Load logos and descriptions for the whole TV row. The next row replaces this queue. */
export const prefetchTvRowItems = (ratingKeys: string[]) => {
    const epoch = ++prefetchRowEpoch;
    prefetchRow = uniquePrefetchKeys(ratingKeys);
    rebuildPrefetchQueue();
    runPrefetchQueue();
    return () => {
        if (prefetchRowEpoch !== epoch) return;
        prefetchRowEpoch += 1;
        prefetchRow = [];
        prefetchQueue.length = 0;
    };
};

export const pausePlayerBackgroundLoads = () => {
    prefetchPauseDepth += 1;
    prefetchPaused = true;
    prefetchQueue.length = 0;
    pausePlayerWarming();
};

export const resumePlayerBackgroundLoads = () => {
    prefetchPauseDepth = Math.max(0, prefetchPauseDepth - 1);
    resumePlayerWarming();
    if (prefetchPauseDepth > 0) return;
    prefetchPaused = false;
    runPrefetchQueue();
};

export const PLAYER_HOME_ROWS_IDLE_EVENT = 'smp-player-home-rows-idle';
let homeRowsBusy = 0;

export const isHomeRowsBusy = () => homeRowsBusy > 0;

/** Home pin rows own Plex until they are on screen. */
export const beginHomeRowPriority = () => {
    homeRowsBusy += 1;
    pausePlayerBackgroundLoads();
};

export const endHomeRowPriority = () => {
    homeRowsBusy = Math.max(0, homeRowsBusy - 1);
    resumePlayerBackgroundLoads();
    if (homeRowsBusy > 0 || typeof window === 'undefined') return;
    window.dispatchEvent(new Event(PLAYER_HOME_ROWS_IDLE_EVENT));
};

let cancelPageImageWarm: (() => void) | null = null;

export const prefetchMediaPlayerItem = (ratingKey: string, serverId?: string | null) => {
    if (prefetchPaused) return;
    const key = playerItemRef({ ratingKey, serverId });
    if (!key || !validItemRef(key)) return;
    if (prefetchRow.length) {
        prioritizeTvRowItem(key);
        return;
    }
    const cached = cachedForRef(key);
    if (cached?.item) {
        prefetchItemBackdrop(cached.item);
        // Only the card the remote settles on: its title page is the one likely to open next.
        cancelPageImageWarm?.();
        cancelPageImageWarm = whenRemoteQuiet(() => {
            cancelPageImageWarm = null;
            prefetchItemPageImages(cached.item, cached.children || []);
        }, 700, 4000);
        return;
    }
    if (itemRequestInflight(key)) return;
    const existing = prefetchQueue.indexOf(key);
    if (existing >= 0) prefetchQueue.splice(existing, 1);
    prefetchQueue.unshift(key);
    while (prefetchQueue.length > 4) prefetchQueue.pop();
    runPrefetchQueue();
};

export const fetchMediaPlayerItemMore = (ratingKey: string, serverId?: string | null) => (
    apiFetch(withServerQuery(`${PLAYER_API_ROOT}/item/${encodeURIComponent(ratingKey)}/more`, serverId)) as Promise<{
        extras: PlayerItemPage['extras'];
        related: PlayerItemPage['related'];
        onDeck?: PlayerItemPage['onDeck'];
    }>
);

export const fetchMediaPlayerPerson = (actorId: string, name = '') => {
    const qs = new URLSearchParams();
    if (name) qs.set('name', name);
    const suffix = qs.toString() ? `?${qs}` : '';
    return apiFetch(`${PLAYER_API_ROOT}/person/${encodeURIComponent(actorId)}${suffix}`) as Promise<PlayerPersonPage>;
};

export const fetchMediaPlayerStudio = (
    studioKey: string,
    opts: { name?: string; sectionKey?: string; mediaType?: 'movie' | 'show'; alts?: string[] } = {},
) => {
    const qs = new URLSearchParams();
    if (opts.name) qs.set('name', opts.name);
    if (opts.sectionKey) qs.set('section', opts.sectionKey);
    if (opts.mediaType) qs.set('type', opts.mediaType);
    (opts.alts || []).forEach((alt) => qs.append('alt', alt));
    const suffix = qs.toString() ? `?${qs}` : '';
    return apiFetch(`${PLAYER_API_ROOT}/studio/${encodeURIComponent(studioKey)}${suffix}`) as Promise<{
        studio: { key: string; name: string };
        items: PlayerItem[];
    }>;
};

const searchDiscoveryPeople = async (query: string) => {
    const q = String(query || '').trim();
    if (q.length < 2) return [];
    const fromSearch = await apiFetch(`/api/discovery/search?query=${encodeURIComponent(q)}`).catch(() => null);
    const searchRows = Array.isArray(fromSearch?.results) ? fromSearch.results : [];
    if (pickTmdbPersonMatch(searchRows, { name: q })) return searchRows;
    const proxy = await apiFetch(`/api/discovery/proxy/search?query=${encodeURIComponent(q)}`).catch(() => null);
    const proxyRows = Array.isArray(proxy?.results) ? proxy.results : [];
    return proxyRows.length ? proxyRows : searchRows;
};

export const fetchPlayerPersonBundle = async (
    actorId: string,
    name = '',
    thumb?: string | null,
): Promise<PlayerPersonBundle> => {
    const queryName = String(name || '').trim();
    const data = await fetchMediaPlayerPerson(actorId, queryName);
    const items = data.items || [];
    const resolvedName = String(data.person?.name || queryName).trim();
    const fold = (value: string) => value.normalize('NFD').replace(/\p{Diacritic}/gu, '').toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim();
    const serverKeys = new Map(items.map((row) => [fold(row.title), row]));

    const mapCredits = (rows: any[], department: 'cast' | 'crew'): PlayerPersonCreditRow[] => (
        (Array.isArray(rows) ? rows : []).map((row) => {
            const title = String(row?.title || row?.name || '').trim();
            const key = fold(title);
            const onServer = serverKeys.get(key);
            const mediaType = String(row?.mediaType || row?.media_type || '').toLowerCase() === 'tv' ? 'tv' : 'movie';
            const id = String(row?.tmdbId || row?.id || `${mediaType}:${title}`);
            return {
                id,
                title,
                year: personCreditYear(row) || null,
                mediaType,
                role: String(row?.character || row?.job || '').trim() || null,
                department,
                posterPath: row?.posterPath || row?.poster_path || null,
                onServer: Boolean(onServer),
                ratingKey: onServer?.ratingKey || null,
            };
        }).filter((row) => row.title)
    );

    const withFilmography = async (profile: PlayerPersonProfile | null, tmdbId?: number) => {
        let filmography: PlayerPersonCreditRow[] = [];
        if (Number.isFinite(tmdbId) && (tmdbId as number) > 0) {
            const credits = await apiFetch(`/api/discovery/proxy/person/${tmdbId}/combined_credits`).catch(() => null);
            const { cast, crew } = splitPersonCredits(credits || {});
            filmography = [...mapCredits(cast, 'cast'), ...mapCredits(crew, 'crew')]
                .sort((a, b) => String(b.year || '').localeCompare(String(a.year || '')) || a.title.localeCompare(b.title));
        }
        if (!filmography.length && items.length) {
            filmography = items.map((row) => ({
                id: row.ratingKey,
                title: row.title,
                year: row.year != null ? String(row.year) : null,
                mediaType: row.type === 'show' ? 'tv' : 'movie',
                role: null,
                department: 'cast',
                posterPath: null,
                onServer: true,
                ratingKey: row.ratingKey,
            }));
        }
        return {
            person: { name: resolvedName, thumb: thumb || data.person?.thumb || null },
            items,
            profile,
            filmography,
        };
    };

    const knownTitles = items.map((row) => row.title);
    const profileNameOk = (row: PlayerPersonProfile | null) => {
        if (!row?.name || !resolvedName) return true;
        return fold(String(row.name)) === fold(resolvedName);
    };
    const searchTmdbId = async (query: string) => {
        const rows = await searchDiscoveryPeople(query);
        const match = pickTmdbPersonMatch(rows, { name: resolvedName || query, knownTitles });
        const id = Number(match?.id);
        return Number.isFinite(id) && id > 0 ? id : 0;
    };

    const givenTmdb = Number(data.profile?.tmdbId);
    if (Number.isFinite(givenTmdb) && givenTmdb > 0) {
        const tmdbProfile = await apiFetch(`/api/discovery/proxy/person/${givenTmdb}`).catch(() => null) as PlayerPersonProfile | null;
        const profile = tmdbProfile?.name
            ? tmdbProfile
            : (profileNameOk(data.profile || null) ? data.profile || null : null);
        return withFilmography(profile, givenTmdb);
    }

    const serverProfile = profileNameOk(data.profile || null) ? (data.profile || null) : null;
    if (serverProfile?.name || serverProfile?.biography || serverProfile?.birthday || serverProfile?.placeOfBirth) {
        const tmdbId = await searchTmdbId(resolvedName || queryName);
        return withFilmography(serverProfile, tmdbId || undefined);
    }
    let tmdbId = await searchTmdbId(queryName);
    if (!tmdbId && resolvedName && resolvedName.toLowerCase() !== queryName.toLowerCase()) {
        tmdbId = await searchTmdbId(resolvedName);
    }
    const profile = tmdbId
        ? await apiFetch(`/api/discovery/proxy/person/${tmdbId}`).catch(() => null) as PlayerPersonProfile | null
        : null;
    const trusted = profileNameOk(profile) ? profile : null;
    return withFilmography(trusted, trusted ? tmdbId : undefined);
};

export const searchMediaPlayer = (query: string) => (
    apiFetch(`${PLAYER_API_ROOT}/search?q=${encodeURIComponent(query)}`) as Promise<{ results: PlayerItemPage['item'][] }>
);

export const fetchPopularSearches = () => (
    apiFetch(`${PLAYER_API_ROOT}/search/popular`) as Promise<{ queries: string[] }>
);

export const recordPopularSearch = (query: string) => (
    apiFetch(`${PLAYER_API_ROOT}/search/popular`, {
        method: 'POST',
        body: JSON.stringify({ q: query }),
    }) as Promise<{ queries: string[] }>
);

/** Resolve a local library copy for Watch Together join (guid / tmdb / title match). */
export const resolveWatchTogetherLocalItem = (opts: {
    guids?: string[] | null;
    tmdbId?: number | null;
    year?: number | null;
    title?: string | null;
    mediaType?: string | null;
}) => {
    const params = new URLSearchParams();
    const guids = Array.isArray(opts.guids) ? opts.guids.filter(Boolean) : [];
    if (guids.length) params.set('guids', guids.join(','));
    if (opts.tmdbId != null && Number(opts.tmdbId) > 0) params.set('tmdbId', String(Math.floor(Number(opts.tmdbId))));
    if (opts.year != null && Number(opts.year) > 0) params.set('year', String(Math.floor(Number(opts.year))));
    if (opts.title) params.set('title', String(opts.title));
    if (opts.mediaType) params.set('type', String(opts.mediaType));
    return apiFetch(`${PLAYER_API_ROOT}/watch-together/resolve?${params}`) as Promise<{ item: PlayerItem | null }>;
};

export const fetchMediaPlayerServers = () => (
    apiFetch(`${PLAYER_API_ROOT}/servers`) as Promise<{ servers: Array<{ id: string; name: string; enabled: boolean }> }>
)

/** Reachability of each enabled PMS — drives orange offline marks on library rows. */
export const fetchMediaPlayerServerStatus = () => (
    apiFetch(`${PLAYER_API_ROOT}/servers/status`) as Promise<{
        servers: Array<{ id: string; name?: string; online: boolean }>;
    }>
);

export const saveMediaPlayerServers = (enabledIds: string[]) => (
    apiFetch(`${PLAYER_API_ROOT}/servers`, {
        method: 'POST',
        body: JSON.stringify({ enabledIds }),
    }) as Promise<{ servers: Array<{ id: string; name: string; enabled: boolean }> }>
);

export const fetchMediaPlayerSettings = () => (
    apiFetch(`${PLAYER_API_ROOT}/settings`) as Promise<Record<string, unknown>>
);

export const saveMediaPlayerSettings = (settings: Record<string, unknown>) => (
    apiFetch(`${PLAYER_API_ROOT}/settings`, {
        method: 'PUT',
        body: JSON.stringify(settings),
    }) as Promise<Record<string, unknown>>
);

let watchlistCache: Promise<{ items: PlayerItem[] }> | null = null;

export const fetchMediaPlayerSubtitleSearch = (ratingKey: string, opts: { language?: string; serverId?: string | null } = {}) => {
    const params = new URLSearchParams();
    if (opts.language) params.set('language', opts.language);
    if (opts.serverId) params.set('server', opts.serverId);
    const qs = params.toString() ? `?${params}` : '';
    return apiFetch(`${PLAYER_API_ROOT}/item/${encodeURIComponent(ratingKey)}/subtitles${qs}`) as Promise<{
        items: Array<{ id: string; label: string; url: string; downloadKey?: string; codec?: string | null }>;
    }>;
};

/** Have PMS fetch an OpenSubtitles hit; resolves to the attached sidecar's URL. */
export const downloadMediaPlayerSubtitle = (ratingKey: string, key: string, opts: { serverId?: string | null } = {}) => (
    apiFetch(`${PLAYER_API_ROOT}/item/${encodeURIComponent(ratingKey)}/subtitles/download`, {
        method: 'POST',
        body: JSON.stringify({ key, serverId: opts.serverId || undefined }),
    }) as Promise<{ url: string; codec?: string | null }>
);

/** Probe whether PMS has voice-activity data for subtitle auto-sync. */
export const fetchMediaPlayerVoiceActivity = (ratingKey: string, opts: { serverId?: string | null } = {}) => {
    const params = new URLSearchParams();
    if (opts.serverId) params.set('server', opts.serverId);
    const qs = params.toString() ? `?${params}` : '';
    return apiFetch(`${PLAYER_API_ROOT}/item/${encodeURIComponent(ratingKey)}/voice-activity${qs}`) as Promise<{
        available: boolean;
        speechMs?: number[];
    }>;
};

/**
 * Titles added this session that the server's list may not show yet (Plex Discover lags a little): without them the title
 * page read "Add to Watchlist" again after leaving and coming back, until the app restarted. Dropped when the server
 * lists the title, when it is removed, or after ten minutes.
 */
const RECENT_WATCHLIST_ADD_MS = 10 * 60 * 1000;
const recentWatchlistAdds: Array<{ item: PlayerItem; at: number }> = [];

const withRecentAdds = (data: { items: PlayerItem[] }): { items: PlayerItem[] } => {
    const now = Date.now();
    const listed = data?.items || [];
    for (let i = recentWatchlistAdds.length - 1; i >= 0; i -= 1) {
        const entry = recentWatchlistAdds[i];
        if (now - entry.at > RECENT_WATCHLIST_ADD_MS || listed.some((row) => sameWatchlistEntry(row, entry.item))) {
            recentWatchlistAdds.splice(i, 1);
        }
    }
    if (!recentWatchlistAdds.length) return data;
    return { ...data, items: [...recentWatchlistAdds.map((entry) => ({ ...entry.item, watchlisted: true })), ...listed] };
};

export const fetchMediaPlayerWatchlist = (force = false) => {
    if (!force && watchlistCache) return watchlistCache;
    watchlistCache = (apiFetch(`${PLAYER_API_ROOT}/watchlist`) as Promise<{ items: PlayerItem[] }>).then(withRecentAdds);
    watchlistCache.catch(() => { watchlistCache = null; });
    return watchlistCache;
};

/** Home Trailers row: Plex Discover trailer cards, already filtered by the user's settings. */
export const fetchMediaPlayerHomeTrailers = (opts: { kind: string; hideOwned: boolean; upcomingOnly: boolean; sources?: string[] }) => {
    const params = new URLSearchParams({ kind: opts.kind });
    if (opts.sources?.length) params.set('sources', opts.sources.join(','));
    if (opts.hideOwned) params.set('hideOwned', '1');
    if (opts.upcomingOnly) params.set('upcomingOnly', '1');
    return apiFetch(`${PLAYER_API_ROOT}/home-trailers?${params}`) as Promise<{ items: PlayerItem[] }>;
};

/** The playable HLS address of one trailer ('' when it cannot be played). */
export const fetchMediaPlayerHomeTrailerStream = (streamKey: string) => (
    apiFetch(`${PLAYER_API_ROOT}/home-trailers/stream?key=${encodeURIComponent(streamKey)}`) as Promise<{ url: string }>
);

/** TV screensaver art pool for a chosen source (trending, popular, random, …). */
export const fetchMediaPlayerScreensaver = (source: string) => (
    apiFetch(`${PLAYER_API_ROOT}/screensaver?source=${encodeURIComponent(source)}`) as Promise<{
        source: string;
        items: PlayerItem[];
    }>
);

/** Fired when the Watchlist changes, so every row showing it can follow at once. */
export const PLAYER_WATCHLIST_EVENT = 'smp-watchlist-changed';
export type PlayerWatchlistChange = { item?: PlayerItem; watchlisted?: boolean; refresh?: boolean };

const announceWatchlistChange = (detail: PlayerWatchlistChange) => {
    if (typeof window === 'undefined') return;
    window.dispatchEvent(new CustomEvent<PlayerWatchlistChange>(PLAYER_WATCHLIST_EVENT, { detail }));
};

/** The same title, whichever id the list or the menu knows it by. */
export const sameWatchlistEntry = (a?: Partial<PlayerItem> | null, b?: Partial<PlayerItem> | null) => {
    if (!a || !b) return false;
    // Library ids repeat from one server to the next: two different titles can share one.
    if (a.serverId && b.serverId && String(a.serverId) !== String(b.serverId)) return false;
    const ids = (row: Partial<PlayerItem>) => [row.ratingKey, row.discoverRatingKey, row.plexGuid, row.showPlexGuid]
        .map((value) => String(value || '').trim())
        .filter(Boolean);
    const mine = new Set(ids(a));
    return ids(b).some((id) => mine.has(id));
};

export const setMediaPlayerWatchlisted = (item: PlayerItem, watchlisted: boolean) => {
    for (let i = recentWatchlistAdds.length - 1; i >= 0; i -= 1) {
        if (sameWatchlistEntry(recentWatchlistAdds[i].item, item)) recentWatchlistAdds.splice(i, 1);
    }
    if (!watchlisted && watchlistCache) {
        // Taking something off: drop it from the stored list and tell the rows right now, instead of
        // waiting for the server (which can still list it for a moment) and the next refresh.
        const stored = watchlistCache;
        watchlistCache = stored.then((data) => ({
            ...data,
            items: (data?.items || []).filter((row) => !sameWatchlistEntry(row, item)),
        }));
        watchlistCache.catch(() => { watchlistCache = null; });
    } else {
        watchlistCache = null;
    }
    if (!watchlisted) announceWatchlistChange({ item, watchlisted: false });
    return (apiFetch(`${PLAYER_API_ROOT}/watchlist`, {
        method: watchlisted ? 'POST' : 'DELETE',
        body: JSON.stringify({
            ratingKey: item.ratingKey,
            discoverRatingKey: item.discoverRatingKey || undefined,
            guid: item.plexGuid || item.showPlexGuid || undefined,
            serverId: item.serverId || undefined,
            remove: !watchlisted,
        }),
    }) as Promise<{ ok: boolean }>).then(
        (result) => {
            if (watchlisted) {
                recentWatchlistAdds.unshift({ item, at: Date.now() });
                announceWatchlistChange({ item, watchlisted: true, refresh: true });
            }
            return result;
        },
        (error) => {
            // It did not go through: put the real list back.
            watchlistCache = null;
            announceWatchlistChange({ refresh: true });
            throw error;
        },
    );
};

export const fetchMediaPlayerShuffleQueue = (ratingKey: string, serverId?: string | null) => (
    apiFetch(withServerQuery(`${PLAYER_API_ROOT}/queue/shuffle/${encodeURIComponent(ratingKey)}`, serverId)) as Promise<{ items: PlayerItem[] }>
);

export const fetchMediaPlayerPlayFromQueue = (ratingKey: string, serverId?: string | null) => (
    apiFetch(withServerQuery(`${PLAYER_API_ROOT}/queue/from/${encodeURIComponent(ratingKey)}`, serverId)) as Promise<{ items: PlayerItem[] }>
);

export const setMediaPlayerRating = (ratingKey: string, rating: number, serverId?: string | null) => (
    apiFetch(withServerQuery(`${PLAYER_API_ROOT}/item/${encodeURIComponent(ratingKey)}/rate`, serverId), {
        method: 'POST',
        body: JSON.stringify({ rating, serverId: serverId || undefined }),
    }) as Promise<{ ok: boolean; rating: number }>
);

export const fetchLiveTvSources = () => (
    apiFetch(`${PLAYER_API_ROOT}/livetv/sources`) as Promise<{
        available: boolean;
        sources: Array<{
            id: string;
            serverId: string;
            serverName: string;
            tuners?: number | null;
            channels: Array<{
                id: string;
                number: string;
                title: string;
                callSign: string;
                thumb?: string | null;
                dvrId: string;
                serverId: string;
            }>;
        }>;
    }>
);

export const fetchLiveTvGuide = (opts: { hours?: number; serverId?: string | null; startsAt?: number } = {}) => {
    const qs = new URLSearchParams();
    if (opts.hours) qs.set('hours', String(opts.hours));
    if (opts.startsAt) qs.set('startsAt', String(opts.startsAt));
    if (opts.serverId) qs.set('server', opts.serverId);
    return apiFetch(`${PLAYER_API_ROOT}/livetv/guide?${qs}`) as Promise<{
        startsAt: number;
        endsAt: number;
        guides: Array<{
            source: { id: string; serverId: string; serverName: string; tuners?: number | null };
            startsAt: number;
            endsAt: number;
            rows: Array<{ channel: any; airings: PlayerItem[] }>;
        }>;
    }>;
};

/** A wide backdrop for a guide title that only has a poster (TMDB, cached). */
export const fetchLiveTvBackdrop = (title: string, show: boolean, year?: string | number | null) => {
    const qs = new URLSearchParams({ title, show: show ? '1' : '0' });
    if (year) qs.set('year', String(year));
    return apiFetch(`${PLAYER_API_ROOT}/livetv/backdrop?${qs}`) as Promise<{ url: string | null }>;
};

export const fetchLiveTvOnNow = (serverId?: string | null) => {
    const qs = serverId ? `?server=${encodeURIComponent(serverId)}` : '';
    return apiFetch(`${PLAYER_API_ROOT}/livetv/onnow${qs}`) as Promise<{ items: PlayerItem[] }>;
};

export const tuneLiveTvChannel = (body: {
    serverId?: string | null;
    dvrId: string;
    channelId: string;
    channelNumber?: string | null;
    title?: string;
    item?: PlayerItem | null;
}) => (
    apiFetch(`${PLAYER_API_ROOT}/livetv/tune`, {
        method: 'POST',
        body: JSON.stringify(body),
    }) as Promise<PlayerPlaySession>
);

export const stopLiveTvSession = (sessionId: string, serverId?: string | null) => (
    apiFetch(`${PLAYER_API_ROOT}/livetv/stop`, {
        method: 'POST',
        body: JSON.stringify({ sessionId, serverId: serverId || undefined }),
    }).catch(() => ({ ok: false }))
);

export const startMediaPlayerPlayback = (ratingKey: string, opts: {
    offsetMs?: number | null;
    qualityId?: string;
    mediaIndex?: number;
    audioLanguage?: string;
    subtitleMode?: string;
    audioStreamId?: string | null;
    subtitleStreamId?: string | null;
    serverId?: string | null;
    delivery?: string | null;
    /** Reuse after stop — keeps Now Playing from spawning a new ghost per seek. */
    sessionId?: string | null;
    /**
     * Deprecated: host-stream gate removed (sync-only Watch Together).
     * Kept on the type so older call sites compile; ignored at runtime.
     */
    watchTogether?: string | null;
} = {}) => {
    const caps = browserPlaybackCaps();
    const isNativeApp = typeof window !== 'undefined' && !!window.__PLEX_CLIENT__;
    const qs = new URLSearchParams({ client: isNativeApp ? 'android' : 'web' });
    if (isNativeApp) {
        qs.set('textSubs', '1');
        qs.set('hevc', '1');
        qs.set('ac3', '1');
        // Match Settings → Bitstream so portal Direct Play picks the same audio as Exo.
        try {
            const raw = window.localStorage?.getItem('portal-media-player-settings');
            if (raw && JSON.parse(raw)?.audioPassthrough === true) qs.set('audioPassthrough', '1');
        } catch {
            /* ignore */
        }
    }
    if (opts.offsetMs != null) qs.set('offsetMs', String(opts.offsetMs));
    if (opts.qualityId && opts.qualityId !== 'auto') qs.set('qualityId', opts.qualityId);
    if (opts.mediaIndex != null) qs.set('mediaIndex', String(opts.mediaIndex));
    if (opts.audioLanguage) qs.set('audioLanguage', opts.audioLanguage);
    if (opts.subtitleMode) qs.set('subtitleMode', opts.subtitleMode);
    if (opts.audioStreamId != null && String(opts.audioStreamId).replace(/\D/g, '')) {
        qs.set('audioStreamId', String(opts.audioStreamId).replace(/\D/g, ''));
    }
    if (opts.subtitleStreamId !== undefined) {
        qs.set('subtitleStreamId', String(opts.subtitleStreamId || '').replace(/\D/g, '') || '0');
    }
    if (opts.serverId) qs.set('server', opts.serverId);
    if (opts.delivery) qs.set('delivery', opts.delivery);
    if (opts.sessionId) qs.set('sessionId', String(opts.sessionId).trim());
    if (caps.hevc) qs.set('canPlayHevc', '1');
    if (caps.ac3) qs.set('canPlayAc3', '1');
    if (caps.hls) qs.set('canPlayNativeHls', '1');
    // The app plays TrueHD / DTS itself (bitstream or decoded on the device), so the server
    // must not send those to the transcoder.
    if ('bitstreamAudio' in caps && caps.bitstreamAudio) qs.set('audioPassthrough', '1');
    return apiFetch(`${PLAYER_API_ROOT}/play/${encodeURIComponent(ratingKey)}?${qs}`) as Promise<PlayerPlaySession>;
};

type PlaybackRequest = NonNullable<Parameters<typeof startMediaPlayerPlayback>[1]>;

const preparedPlaybackKey = (ratingKey: string, opts: PlaybackRequest = {}) => JSON.stringify({
    ratingKey: String(ratingKey || ''),
    offsetMs: opts.offsetMs == null ? null : Math.floor(Number(opts.offsetMs) || 0),
    qualityId: String(opts.qualityId || ''),
    mediaIndex: opts.mediaIndex == null ? null : Math.floor(Number(opts.mediaIndex) || 0),
    audioLanguage: String(opts.audioLanguage || ''),
    subtitleMode: String(opts.subtitleMode || ''),
    audioStreamId: opts.audioStreamId == null ? null : String(opts.audioStreamId),
    subtitleStreamId: opts.subtitleStreamId == null ? null : String(opts.subtitleStreamId),
    serverId: String(opts.serverId || ''),
    delivery: String(opts.delivery || ''),
});

const preparedPlayback = new Map<string, { at: number; promise: Promise<PlayerPlaySession> }>();
const PREPARED_PLAYBACK_TTL_MS = 3 * 60_000;

/**
 * Play decision for a title that is about to start. Do not call this while
 * another file is still open — a second /play mints another PMS session and,
 * when Direct Play is refused, a transcode URL. Opening that on top of the
 * current stream is what crashes the server.
 */
export const prepareMediaPlayerPlayback = (ratingKey: string, opts: PlaybackRequest = {}) => {
    const key = preparedPlaybackKey(ratingKey, opts);
    const existing = preparedPlayback.get(key);
    if (existing && Date.now() - existing.at < PREPARED_PLAYBACK_TTL_MS) return existing.promise;
    const promise = startMediaPlayerPlayback(ratingKey, opts).catch((error) => {
        const current = preparedPlayback.get(key);
        if (current?.promise === promise) preparedPlayback.delete(key);
        throw error;
    });
    preparedPlayback.set(key, { at: Date.now(), promise });
    return promise;
};

/** Hand a prepared play decision to the real start, once. */
export const takePreparedMediaPlayerPlayback = (ratingKey: string, opts: PlaybackRequest = {}) => {
    const key = preparedPlaybackKey(ratingKey, opts);
    const existing = preparedPlayback.get(key);
    if (!existing || Date.now() - existing.at > PREPARED_PLAYBACK_TTL_MS) {
        preparedPlayback.delete(key);
        return null;
    }
    preparedPlayback.delete(key);
    return existing.promise;
};

type TimelinePayload = {
    ratingKey: string;
    sessionId: string;
    state: 'playing' | 'paused' | 'buffering' | 'stopped';
    timeMs: number;
    durationMs: number;
    audioStreamId?: string | null;
    subtitleStreamId?: string | null;
    serverId?: string | null;
};

/**
 * One timeline report per session at most this often. Skipping through a film sent buffering,
 * playing and paused for every step (up to ~1 a second), and a weak server falls over under
 * that. In between, only the latest state is kept and sent when the gap is up.
 */
const TIMELINE_MIN_GAP_MS = 3000;
const timelineLanes = new Map<string, { sentAt: number; pending: TimelinePayload | null; timer: number }>();

const postTimeline = (payload: TimelinePayload) => apiFetch(`${PLAYER_API_ROOT}/timeline`, {
    method: 'POST',
    body: JSON.stringify(payload),
    keepalive: true,
}).catch(() => undefined);

export const reportMediaPlayerTimeline = (payload: TimelinePayload): Promise<unknown> => {
    const key = `${payload.sessionId}|${payload.ratingKey}`;
    const lane = timelineLanes.get(key) || { sentAt: 0, pending: null, timer: 0 };
    timelineLanes.set(key, lane);
    // Stopped always goes now (it ends the session on the server) and drops anything queued.
    if (payload.state === 'stopped') {
        if (lane.timer) window.clearTimeout(lane.timer);
        timelineLanes.delete(key);
        return postTimeline(payload);
    }
    const wait = lane.sentAt + TIMELINE_MIN_GAP_MS - Date.now();
    if (wait <= 0 && !lane.timer) {
        lane.sentAt = Date.now();
        return postTimeline(payload);
    }
    lane.pending = payload;
    if (!lane.timer) {
        lane.timer = window.setTimeout(() => {
            lane.timer = 0;
            const next = lane.pending;
            lane.pending = null;
            if (!next || !timelineLanes.has(key)) return;
            lane.sentAt = Date.now();
            void postTimeline(next);
        }, Math.max(0, wait));
    }
    return Promise.resolve(undefined);
};

export const stopMediaPlayerTranscode = (
    sessionId?: string | null,
    opts: { serverId?: string | null; ratingKey?: string | null; live?: boolean } = {},
) => {
    const id = String(sessionId || '').trim();
    if (!id) return Promise.resolve();
    return apiFetch(`${PLAYER_API_ROOT}/stop`, {
        method: 'POST',
        body: JSON.stringify({
            sessionId: id,
            serverId: opts.serverId || undefined,
            ratingKey: opts.ratingKey || undefined,
            live: opts.live === true,
        }),
        keepalive: true,
    }).catch(() => undefined);
};

// ---- Manage (owner / admin): the calls behind the Manage menu ----------------------------------------------

export type ManageArtworkKind = 'poster' | 'art' | 'logo';
export type ManageArtworkRow = { id: string; thumb: string; full?: string; provider: string; selected: boolean };
export type ManageFields = {
    title: string;
    titleSort: string;
    originallyAvailableAt: string;
    tagline: string;
    summary: string;
    studio: string;
    contentRating: string;
};
export type ManageMatchRow = { guid: string; name: string; year: string; score: number; summary: string; thumb: string };
export type ManageHistoryRow = { title: string; viewedAt: number; user: string; device: string };

const manageUrl = (ratingKey: string, action: string, serverId?: string | null, params?: Record<string, string>) => {
    const qs = params && Object.keys(params).length ? `?${new URLSearchParams(params)}` : '';
    return withServerQuery(`${PLAYER_API_ROOT}/item/${encodeURIComponent(ratingKey)}/manage/${action}${qs}`, serverId);
};

export const fetchManageArtwork = (ratingKey: string, kind: ManageArtworkKind, serverId?: string | null) => (
    apiFetch(manageUrl(ratingKey, 'artwork', serverId, { kind })) as Promise<{ items: ManageArtworkRow[] }>
);

export const setManageArtwork = (
    ratingKey: string,
    kind: ManageArtworkKind,
    choice: { id?: string; url?: string; data?: string; contentType?: string },
    serverId?: string | null,
) => (
    apiFetch(manageUrl(ratingKey, 'artwork', serverId), {
        method: 'POST',
        body: JSON.stringify({ kind, ...choice }),
    })
);

export const fetchManageFields = (ratingKey: string, serverId?: string | null) => (
    apiFetch(manageUrl(ratingKey, 'fields', serverId)) as Promise<{ type: string; fields: ManageFields }>
);

export const saveManageFields = (ratingKey: string, fields: Partial<ManageFields>, serverId?: string | null) => (
    apiFetch(manageUrl(ratingKey, 'fields', serverId), {
        method: 'POST',
        body: JSON.stringify({ fields }),
    }) as Promise<{ ok: boolean; changed?: number }>
);

export const fetchManageMatches = (ratingKey: string, title: string, year: string, serverId?: string | null) => (
    apiFetch(manageUrl(ratingKey, 'matches', serverId, { title, year })) as Promise<{ items: ManageMatchRow[] }>
);

export const applyManageMatch = (ratingKey: string, row: { guid: string; name: string; year: string }, serverId?: string | null) => (
    apiFetch(manageUrl(ratingKey, 'match', serverId), { method: 'POST', body: JSON.stringify(row) })
);

export const unmatchManageItem = (ratingKey: string, serverId?: string | null) => (
    apiFetch(manageUrl(ratingKey, 'unmatch', serverId), { method: 'POST', body: '{}' })
);

export const analyzeManageItem = (ratingKey: string, serverId?: string | null) => (
    apiFetch(manageUrl(ratingKey, 'analyze', serverId), { method: 'POST', body: '{}' })
);

export const fetchManageHistory = (ratingKey: string, serverId?: string | null) => (
    apiFetch(manageUrl(ratingKey, 'history', serverId)) as Promise<{ items: ManageHistoryRow[] }>
);

/** After a Manage change: forget the old pictures and tell Home / the title page to reload this item. */
export const refreshAfterManageChange = async (
    ratingKey: string,
    opts: { serverId?: string | null; baseline?: PlayerItem | null } = {},
) => {
    const key = String(ratingKey || '').trim();
    if (!key) return;
    const baseline = opts.baseline || readPlayerItemCache(key)?.item || null;
    if (baseline?.thumb) forgetPlayerPoster(baseline.thumb);
    if (baseline?.art) forgetPlayerPoster(baseline.art);
    const before = [baseline?.thumb, baseline?.art, baseline?.logo].map((v) => String(v || '')).join(' ');
    try {
        // Plex can take a moment to switch to the new picture, so ask again until its address changes (up to ~8 s).
        let item: PlayerItem | null = null;
        for (let attempt = 0; attempt < 12; attempt += 1) {
            if (attempt) await sleepMs(700);
            clearPlayerItemCache(key);
            invalidatePlayerHomeCache();
            const page = await fetchMediaPlayerItem(key, { core: true, serverId: opts.serverId || null });
            item = page?.item || item;
            const now = [item?.thumb, item?.art, item?.logo].map((v) => String(v || '')).join(' ');
            if (item && (!baseline || now !== before)) break;
        }
        if (item?.thumb) prefetchPlayerImages([item.thumb], 1);
        if (item && typeof window !== 'undefined') {
            window.dispatchEvent(new CustomEvent(PLAYER_METADATA_REFRESHED_EVENT, {
                detail: { ratingKey: key, serverId: opts.serverId || null, item },
            }));
        }
    } catch {
        /* the next visit reloads it */
    }
};
