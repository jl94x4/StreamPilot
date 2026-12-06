import { isPhoneUi } from '../plex-client/config';
import { isNativePhoneHomeSupported } from '../plex-client/nativePhoneHome';
import { useNativePhoneBrowseGrid } from './useNativePhoneBrowseGrid';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { ArrowLeft } from 'lucide-react';
import {
    Carousel,
    CustomSelect,
    DiscoverGridSizeSelect,
    DiscoverSectionHeader,
    DiscoveryLogo,
    discoveryTheme,
    PlayerHomeRowSkeleton,
    PosterGridSkeleton,
    homeRailPosterDensity,
    posterGridScaleRem,
    upgraderPosterGridClass,
    upgraderPosterGridStyle,
    useDiscoverGridSize,
    useDiscoverI18n,
} from './host';
import {
    fetchMediaPlayerCollections,
    fetchMediaPlayerLibrary,
    fetchMediaPlayerLibraryFilters,
    fetchMediaPlayerLibraryHome,
    fetchMediaPlayerLibraryStudios,
    setMediaPlayerWatched,
} from './api';
import { useNativeFailPanel } from './useNativeFailPanel';
import { loadKotlinLibraryPage,
    setKotlinLibraryState, nativeScreenOn } from '../plex-client/nativePlexClient';
import { discoveryLogoUrl } from '../discovery/discoveryLogoUtils';
import { studioBrowsePlateBackground } from './studioBrowsePlate.js';
import type { PlayerStudioBrowseCard } from './types';
import { keepCurrentContinueItems, readLibraryBrowseState, readLibraryHomeCache, writeLibraryBrowseState, writeLibraryHomeCache } from './playerMemory';
import { PLAYER_HOME_LIVE_EVENT, PLAYER_SCROLL_ID } from './paths';
import { PlayerLibraryFilterSheet, type LibraryFilterGroup, type LibraryFilterToggle } from './PlayerLibraryFilterSheet';
import { PlayerPosterCard } from './PlayerPosterCard';
import { PlayerItemMenu, type PlayerItemMenuHandle } from './PlayerItemMenu';
import { PlayerStudioTiles, PlayerStudioTilesSkeleton } from './PlayerStudioTiles';
import { studioTileKey } from './nativeStudiosPayload';
import { PlayerRail } from './PlayerRail';
import { viewMoreShelfFromHub } from './PlayerViewMoreCard';
import { PlayerTvHubStage, type PlayerTvHubStageRow } from './PlayerTvHubStage';
import { PlayerTvStatusPanel } from './PlayerTvStatusPanel';
import { classifyPlayerHomeHub, continueWatchingRailAspect, stabilizeContinueWatchingOrder } from './playerSettings';
import { usePlayerSettings } from './usePlayerSettings';
import {
    applyRememberedProgress,
    BROWSE_FOCUS_ABS_EVENT,
    clearPrefetchedPlayerImages,
    heroRowCardItem,
    newSeasonInfo,
    premiereLineText,
    hideWatchedPlayerItems,
    isMusicPlayerItem,
    asRecentlyAddedPlayerItem,
    mapContinueWatchingItemsForLayout,
    playerCardImageUrl,
    PLAYER_PROGRESS_EVENT,
    prefetchPlayerImages,
    replaceFamilyContinueSlot,
    restoreContinueSlot,
    continueWatchingRowFocused,
    stampFamilyLastViewed,
    watchTargetTouches,
    withShowPoster,
} from './playerUtils';
import type { PlayerItem, PlayerLibraryHome, PlayerLibraryHub, PlayerPlayOptions } from './types';
import { TvButton } from '../shared/TvButton';
import { openLibraryOptions } from './LibraryOptionsSheet';
import { NATIVE_BROWSE_FOCUS_EVENT, setNativeBrowseJumpKey, useNativeBrowseGrid } from './useNativeBrowseGrid';
import { NativeLibHeaderBridge } from './NativeLibHeaderBridge';

type LibraryTab = 'home' | 'browse' | 'collections' | 'studios';

type Props = {
    sectionKey: string;
    tab: LibraryTab;
    active?: boolean;
    onBack: () => void;
    onOpenItem: (item: PlayerItem) => void;
    onOpenCollection: (sectionKey: string, item: PlayerItem) => void;
    onOpenHub?: (hub: PlayerLibraryHub) => void;
    onOpenStudio?: (studio: { key: string; name: string; sectionKey?: string; mediaType?: 'movie' | 'show'; alts?: string[] }) => void;
    onChangeTab: (tab: LibraryTab) => void;
    onPlay: (item: PlayerItem, opts?: PlayerPlayOptions) => void;
    onPlayNext?: (item: PlayerItem) => void;
    onToast?: (message: string, type?: 'success' | 'error' | 'info') => void;
    isAdmin?: boolean;
    playlistsEnabled?: boolean;
};

/** Browse loads this many poster rows, then the next batch while several rows are still ahead. */
const BROWSE_PAGE_ROWS = 7;
const BROWSE_PREFETCH_LEAD = 8;
const BROWSE_MAX_PAGE = 80;
const STATIC_ALPHA = ['#', ...'ABCDEFGHIJKLMNOPQRSTUVWXYZ'].map((title) => ({ key: title, title }));

/** Plex title sort files "The Matrix" under M. */
const browseLetterOf = (title?: string | null) => {
    const trimmed = String(title || '').trim().replace(/^(the|a|an)\s+/i, '');
    const ch = trimmed.charAt(0).toUpperCase();
    if (ch >= 'A' && ch <= 'Z') return ch;
    return '#';
};

const estimateBrowseColumns = (size: Parameters<typeof posterGridScaleRem>[0]) => {
    if (size === 'list' || typeof document === 'undefined') return 1;
    const rem = posterGridScaleRem(size);
    // Phones lay Browse out as a fixed column count (see browseGridStyle), so use the same number.
    if (isPhoneUi()) return Math.max(2, Math.min(6, Math.round(24.75 / rem)));
    const rootPx = parseFloat(getComputedStyle(document.documentElement).fontSize) || 16;
    const gapRem = rem < 6.25 ? 0.375 : rem < 8.25 ? 0.5 : rem < 11.5 ? 0.625 : 0.75;
    const col = rem * rootPx;
    const gap = gapRem * rootPx;
    const scroller = document.getElementById(PLAYER_SCROLL_ID);
    const width = scroller?.clientWidth || window.innerWidth || col;
    if (col <= 0) return 1;
    return Math.max(1, Math.floor((width + gap) / (col + gap)));
};

/** TV libraries scroll their own body under the pinned header; elsewhere the page scrolls. */
const libraryScroller = () => (
    document.querySelector<HTMLElement>('[data-tv-library-scroll="1"]')
    || document.getElementById(PLAYER_SCROLL_ID)
);

const isContinueWatchingHub = (hub: PlayerLibraryHub) => (
    /continue\s*watch|ondeck|on[.\s_-]?deck|in[.\s_-]?progress/i.test(`${hub.identifier || ''} ${hub.title || ''}`)
);

const hubBlob = (hub: PlayerLibraryHub) => `${hub.identifier || ''} ${hub.title || ''}`;
const isRecentHub = (hub: PlayerLibraryHub) => /recently\s*added|recentlyadded/i.test(hubBlob(hub));
const isReleasedHub = (hub: PlayerLibraryHub) => /recently\s*released|recentlyreleased/i.test(hubBlob(hub));

const itemHead = (items: PlayerItem[] = []) => items.slice(0, 8).map((row) => row.ratingKey).join('|');

const isTvShell = () => {
    try {
        return document.documentElement?.dataset?.tv === '1'
            || window.__PLEX_CLIENT__?.isTv === true;
    } catch {
        return false;
    }
};

/** Paint library rows from the section list while the slower hub request is still in flight. */
const withLibraryListRows = (prev: PlayerLibraryHub[], recentItems: PlayerItem[], releasedItems: PlayerItem[]) => {
    const next = prev.slice();
    let insertAt = next.filter(isContinueWatchingHub).length;
    const push = (identifier: string, title: string, items: PlayerItem[]) => {
        if (!items.length) return;
        if (identifier === 'recentlyAdded' && next.some(isRecentHub)) return;
        if (identifier === 'recentlyReleased' && (next.some(isReleasedHub) || itemHead(items) === itemHead(recentItems))) return;
        if (next.some((hub) => hub.identifier === identifier)) return;
        next.splice(insertAt, 0, { identifier, title, items });
        insertAt += 1;
    };
    push('recentlyAdded', 'Recently Added', recentItems);
    push('recentlyReleased', 'Recently Released', releasedItems);
    return next;
};

const mergeServerLibraryHubs = (serverHubs: PlayerLibraryHub[], prev: PlayerLibraryHub[]) => {
    const server = serverHubs || [];
    const extras: PlayerLibraryHub[] = [];
    if (!server.some(isRecentHub)) {
        const row = prev.find((hub) => hub.identifier === 'recentlyAdded');
        if (row?.items?.length) extras.push(row);
    }
    const recentItems = extras[0]?.items || server.find(isRecentHub)?.items || [];
    if (!server.some(isReleasedHub)) {
        const row = prev.find((hub) => hub.identifier === 'recentlyReleased');
        if (row?.items?.length && itemHead(row.items) !== itemHead(recentItems)) extras.push(row);
    }
    if (!extras.length) return server;
    const seen = new Set(server.map((hub) => hub.identifier));
    return [...server, ...extras.filter((hub) => !seen.has(hub.identifier))];
};

const SORT_IDS = [
    'titleSort',
    'titleSort:desc',
    'addedAt:desc',
    'year:desc',
    'originallyAvailableAt:desc',
    'audienceRating:desc',
    'rating:desc',
    'lastViewedAt:desc',
    'viewCount:desc',
    'duration:desc',
    'mediaHeight:desc',
] as const;

type FilterOption = { key: string; title: string };

const shortDate = (value: number | string | null | undefined) => {
    if (value == null || value === '') return '';
    const date = new Date(typeof value === 'number' ? value : String(value));
    if (Number.isNaN(date.getTime())) return '';
    return date.toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' });
};

const fileSizeLabel = (bytes: number) => {
    if (!(bytes > 0)) return '';
    if (bytes >= 1e12) return `${(bytes / 1e12).toFixed(2)} TB`;
    if (bytes >= 1e9) return `${(bytes / 1e9).toFixed(1)} GB`;
    return `${Math.max(1, Math.round(bytes / 1e6))} MB`;
};

const runtimeLabel = (ms: number) => {
    const minutes = Math.round(ms / 60000);
    if (!(minutes > 0)) return '';
    const hours = Math.floor(minutes / 60);
    return hours ? `${hours}h ${minutes % 60}m` : `${minutes}m`;
};

/**
 * Browse caption extra: the value the grid is sorted by, shown after the year ("2001 · 88.9 Mbps").
 * Title and Year sorts add nothing — the caption already says it.
 */
const sortCaptionNote = (
    sort: string,
    item: PlayerItem,
    t: (key: string, vars?: Record<string, string | number>) => string,
): string => {
    const media = item.mediaInfo?.[0];
    switch (String(sort || '').replace(/:(asc|desc)$/, '')) {
        case 'mediaBitrate': {
            const kbps = Number(media?.bitrate || item.versions?.[0]?.bitrate || 0);
            return kbps > 0 ? `${(kbps / 1000).toFixed(1)} Mbps` : '';
        }
        case 'mediaSize':
            return fileSizeLabel((media?.parts || []).reduce((sum, part) => sum + (Number(part.size) || 0), 0));
        case 'duration':
            return runtimeLabel(Number(item.durationMs || media?.durationMs || 0));
        case 'mediaHeight':
            return String(item.versions?.[0]?.resolution || media?.videoResolution || '').toUpperCase().replace(/(\d)P$/, '$1p');
        case 'audienceRating':
            return item.audienceRating != null && item.audienceRating > 0 ? `★ ${item.audienceRating.toFixed(1)}` : '';
        case 'rating': {
            const critic = item.ratings?.rottenTomatoes;
            return critic?.percent != null ? `${Math.round(critic.percent)}%` : '';
        }
        case 'addedAt':
            return shortDate(item.addedAt);
        case 'lastViewedAt':
            return shortDate(item.lastViewedAt);
        case 'originallyAvailableAt':
            return shortDate(item.originallyAvailableAt);
        case 'viewCount':
            return item.viewCount ? t('mediaPlayerPage.playCountCaption', { count: item.viewCount }) : '';
        default:
            return '';
    }
};

export const MediaPlayerLibrary: React.FC<Props> = ({
    sectionKey,
    tab,
    active = true,
    onBack,
    onOpenItem,
    onOpenCollection,
    onOpenHub,
    onOpenStudio,
    onChangeTab,
    onPlay,
    onPlayNext,
    onToast,
    isAdmin = false,
    playlistsEnabled = true,
}) => {
    const { t } = useDiscoverI18n();
    const [settings] = usePlayerSettings();
    const continueWatchingAspect = continueWatchingRailAspect(settings.continueWatchingLayout);
    const cwOrderKeysRef = useRef<string[]>([]);
    const cwOrderSortRef = useRef(settings.continueWatchingSort);
    // Re-sort Continue Watching when the page is opened again or switched to another library.
    const cwOpenedRef = useRef(`${active}:${sectionKey}`);
    if (cwOpenedRef.current !== `${active}:${sectionKey}`) {
        if (active) cwOrderKeysRef.current = [];
        cwOpenedRef.current = `${active}:${sectionKey}`;
    }
    const layoutContinueWatching = useCallback(
        (items: PlayerItem[]) => {
            if (!continueWatchingRowFocused()) cwOrderKeysRef.current = [];
            if (cwOrderSortRef.current !== settings.continueWatchingSort) {
                cwOrderKeysRef.current = [];
                cwOrderSortRef.current = settings.continueWatchingSort;
            }
            const frozen = stabilizeContinueWatchingOrder(
                items.map(stampFamilyLastViewed),
                settings.continueWatchingSort,
                cwOrderKeysRef.current,
            );
            cwOrderKeysRef.current = frozen.keys;
            return mapContinueWatchingItemsForLayout(
                frozen.items,
                settings.continueWatchingLayout,
                'plex',
            );
        },
        [settings.continueWatchingLayout, settings.continueWatchingSort],
    );
    const homeLoadRef = useRef(0);
    const activeRef = useRef(active);
    activeRef.current = active;
    const [gridSize, setGridSize] = useDiscoverGridSize();
    const recommendedPosterDensity = homeRailPosterDensity(gridSize);
    // Phones: Browse, Collections and Studios use the same poster width as the Home rows.
    const phoneGrid = isPhoneUi();
    const gridDensity = phoneGrid ? recommendedPosterDensity : gridSize;
    // Phones: three posters across by default; the Size slider changes the count (bigger = fewer).
    const browseGridStyle = phoneGrid
        ? {
            ...upgraderPosterGridStyle(gridDensity),
            gridTemplateColumns: `repeat(${Math.max(2, Math.min(6, Math.round(24.75 / posterGridScaleRem(gridSize))))}, minmax(0, 1fr))`,
            gap: '0.6rem',
        }
        : upgraderPosterGridStyle(gridSize);
    const [title, setTitle] = useState(t('mediaPlayerPage.libraries'));
    const [libraryType, setLibraryType] = useState(() => readLibraryHomeCache(sectionKey)?.type || '');
    const musicLibrary = libraryType === 'artist';
    const [hubs, setHubs] = useState<PlayerLibraryHub[]>(() => readLibraryHomeCache(sectionKey)?.hubs || []);
    const [items, setItems] = useState<PlayerItem[]>([]);
    const [collections, setCollections] = useState<PlayerItem[]>([]);
    const [studioNetworks, setStudioNetworks] = useState<PlayerStudioBrowseCard[]>([]);
    const [studioStudios, setStudioStudios] = useState<PlayerStudioBrowseCard[]>([]);
    const [total, setTotal] = useState(0);
    const [loading, setLoading] = useState(() => tab === 'home' ? !readLibraryHomeCache(sectionKey)?.hubs?.length : true);
    const [loadingMore, setLoadingMore] = useState(false);
    const [browseHasMore, setBrowseHasMore] = useState(false);
    const [browseAbsStart, setBrowseAbsStart] = useState(0);
    // smpNativeScreens has 'library' and the native grid pages by itself (Kotlin windows): this page stops fetching more.
    const [nativePager, setNativePager] = useState(false);
    const nativePagerRef = useRef(false);
    nativePagerRef.current = nativePager;
    const browseSentinelRef = useRef<HTMLDivElement>(null);
    const browseLoadingRef = useRef(false);
    const browseHasMoreRef = useRef(false);
    const browseGenRef = useRef(0);
    /** Absolute library index after the last loaded browse item (end exclusive). */
    const browseCountRef = useRef(0);
    /** Absolute library index of items[0] in the current browse window. */
    const browseAbsStartRef = useRef(0);
    const browseColumnsRef = useRef(0);
    const browseRowRef = useRef(-1);
    /** Index within the loaded window of the focused browse poster. */
    const browseFocusAbsRef = useRef(-1);
    const itemsLengthRef = useRef(0);
    const itemsRef = useRef(items);
    const scrollLetterRef = useRef('');
    itemsLengthRef.current = items.length;
    itemsRef.current = items;
    const gridSizeRef = useRef(gridSize);
    gridSizeRef.current = gridSize;
    const [error, setError] = useState<string | null>(null);
    const [hydrated, setHydrated] = useState(false);
    const [sort, setSort] = useState<string>('titleSort');
    const [genre, setGenre] = useState('');
    const [decade, setDecade] = useState('');
    const [year, setYear] = useState('');
    const [contentRating, setContentRating] = useState('');
    const [resolution, setResolution] = useState('');
    const [studio, setStudio] = useState('');
    const [network, setNetwork] = useState('');
    const [country, setCountry] = useState('');
    const [collection, setCollection] = useState('');
    const [audioLanguage, setAudioLanguage] = useState('');
    const [subtitleLanguage, setSubtitleLanguage] = useState('');
    const [actor, setActor] = useState('');
    const [director, setDirector] = useState('');
    const [writer, setWriter] = useState('');
    const [producer, setProducer] = useState('');
    const [label, setLabel] = useState('');
    const [unwatched, setUnwatched] = useState(false);
    const [inProgress, setInProgress] = useState(false);
    const [hdr, setHdr] = useState(false);
    const [duplicate, setDuplicate] = useState(false);
    // Movie media filters (codecs, channels, bitrate range, Dolby Vision / HDR10+ / Atmos).
    const [mediaFilters, setMediaFilters] = useState<Record<string, string>>({});
    const [letter, setLetter] = useState('');
    const [scrollLetter, setScrollLetter] = useState('');
    const [letters, setLetters] = useState<FilterOption[]>([]);
    const [genres, setGenres] = useState<FilterOption[]>([]);
    const [decades, setDecades] = useState<FilterOption[]>([]);
    const [years, setYears] = useState<FilterOption[]>([]);
    const [contentRatings, setContentRatings] = useState<FilterOption[]>([]);
    const [resolutions, setResolutions] = useState<FilterOption[]>([]);
    const [studios, setStudios] = useState<FilterOption[]>([]);
    const [networks, setNetworks] = useState<FilterOption[]>([]);
    const [countries, setCountries] = useState<FilterOption[]>([]);
    const [collectionOptions, setCollectionOptions] = useState<FilterOption[]>([]);
    const [audioLanguages, setAudioLanguages] = useState<FilterOption[]>([]);
    const [subtitleLanguages, setSubtitleLanguages] = useState<FilterOption[]>([]);
    const [actors, setActors] = useState<FilterOption[]>([]);
    const [directors, setDirectors] = useState<FilterOption[]>([]);
    const [writers, setWriters] = useState<FilterOption[]>([]);
    const [producers, setProducers] = useState<FilterOption[]>([]);
    const [labels, setLabels] = useState<FilterOption[]>([]);
    const [videoCodecs, setVideoCodecs] = useState<FilterOption[]>([]);
    const [audioCodecs, setAudioCodecs] = useState<FilterOption[]>([]);
    const [audioLayouts, setAudioLayouts] = useState<FilterOption[]>([]);
    const homeHubs = useMemo(() => {
        let keptContinue = false;
        return hubs.map((hub) => (
            // Titles just removed (or finished) stay out even if this answer predates it.
            isContinueWatchingHub(hub) ? { ...hub, items: keepCurrentContinueItems(hub.items) } : hub
        )).filter((hub) => {
            if (!hub.items?.length) return false;
            if (!isContinueWatchingHub(hub)) return true;
            if (keptContinue) return false;
            keptContinue = true;
            return true;
        }).map((hub) => {
            const recent = /recent/i.test(`${hub.identifier || ''} ${hub.title || ''}`);
            if (!recent) return hub;
            const items = settings.hideWatchedFromRecents
                ? hideWatchedPlayerItems(hub.items)
                : (hub.items || []);
            return {
                ...hub,
                items: items.map((item) => asRecentlyAddedPlayerItem(item, {
                    preferSeasonPoster: settings.recentlyAddedSeasonPoster,
                })),
            };
        }).filter((hub) => hub.items?.length);
    }, [hubs, settings.hideWatchedFromRecents, settings.recentlyAddedSeasonPoster]);

    const freezeContinueWatching = useCallback((items: PlayerItem[]) => {
        if (!continueWatchingRowFocused()) cwOrderKeysRef.current = [];
        if (cwOrderSortRef.current !== settings.continueWatchingSort) {
            cwOrderKeysRef.current = [];
            cwOrderSortRef.current = settings.continueWatchingSort;
        }
        const next = stabilizeContinueWatchingOrder(
            items.map(stampFamilyLastViewed),
            settings.continueWatchingSort,
            cwOrderKeysRef.current,
        );
        cwOrderKeysRef.current = next.keys;
        return next.items;
    }, [settings.continueWatchingSort]);

    const tvRecommendedRows = useMemo((): PlayerTvHubStageRow[] => {
        const rows: PlayerTvHubStageRow[] = [];
        for (const hub of homeHubs) {
            const isCw = isContinueWatchingHub(hub);
            const hero = Boolean(hub.heroRow);
            const recent = isRecentHub(hub);
            const items = isCw
                ? freezeContinueWatching(hub.items).map(withShowPoster)
                : hero
                    ? hub.items.map(heroRowCardItem)
                    : recent
                        ? hub.items.map((item) => asRecentlyAddedPlayerItem(item, {
                            preferSeasonPoster: settings.recentlyAddedSeasonPoster,
                        }))
                        : hub.items;
            if (!items.length) continue;
            rows.push({
                id: hub.identifier || `hub:${hub.title}`,
                title: hub.title,
                items,
                aspect: hero
                    ? '16/9'
                    : (isCw || recent
                        ? '2/3'
                        : (musicLibrary
                            || classifyPlayerHomeHub(hub) === 'artist'
                            || hub.items.every((row) => isMusicPlayerItem(row))
                            ? 'square'
                            : '2/3')),
                showProgress: isCw,
                showRemoveFromContinueWatching: isCw,
                onViewAll: (hub.collectionRatingKey || hub.playlistRatingKey || hub.hubKey) && onOpenHub
                    ? () => onOpenHub(hub)
                    : undefined,
                viewMoreShelf: viewMoreShelfFromHub(hub),
            });
        }
        return rows;
    }, [freezeContinueWatching, homeHubs, musicLibrary, onOpenHub, settings.recentlyAddedSeasonPoster]);

    const loadHome = useCallback(async () => {
        const seq = homeLoadRef.current + 1;
        homeLoadRef.current = seq;
        const alive = () => homeLoadRef.current === seq;
        const cached = readLibraryHomeCache(sectionKey);
        if (cached?.hubs?.length) {
            setTitle(cached.title || t('mediaPlayerPage.libraries'));
            if (cached.type) setLibraryType(cached.type);
            setHubs(cached.hubs);
            setLoading(false);
        } else {
            setLoading(true);
        }
        // Extra list calls compete with the home request. Only use them when
        // the home payload is still missing Recently Added / Released.
        const paintLists = async () => {
            try {
                const [recent, released] = await Promise.all([
                    fetchMediaPlayerLibrary(sectionKey, 0, 18, { sort: 'addedAt:desc' }),
                    fetchMediaPlayerLibrary(sectionKey, 0, 18, { sort: 'originallyAvailableAt:desc' }),
                ]);
                if (!alive()) return false;
                if (recent.title) setTitle(recent.title);
                if (recent.type) setLibraryType(recent.type);
                const recentItems = recent.items || [];
                const releasedItems = released.items || [];
                setHubs((prev) => {
                    const next = withLibraryListRows(prev, recentItems, releasedItems);
                    if (next.some((hub) => hub.items?.length && !isContinueWatchingHub(hub))) {
                        writeLibraryHomeCache(sectionKey, {
                            title: recent.title || undefined,
                            type: recent.type || undefined,
                            hubs: next,
                        });
                    }
                    return next;
                });
                setError(null);
                setLoading(false);
                return recentItems.length > 0 || releasedItems.length > 0;
            } catch {
                return false;
            }
        };
        const applyHome = (data: PlayerLibraryHome) => {
            setTitle(data.title || t('mediaPlayerPage.libraries'));
            if (data.type) setLibraryType(data.type);
            const incoming = data.hubs || [];
            // Continue Watching alone is incomplete — keep older richer hubs and
            // still run list fallbacks for Recently Added / Released.
            const hasContentHub = incoming.some((hub) => hub.items?.length && !isContinueWatchingHub(hub));
            setHubs((prev) => {
                // The server could not get Plex's section rows this time: keep the fuller list we have.
                if ((data as { incomplete?: boolean }).incomplete && prev.length > incoming.length) return prev;
                if (hasContentHub && incoming.length > 1) {
                    writeLibraryHomeCache(sectionKey, { ...data, hubs: incoming });
                    return incoming;
                }
                if (prev.length > incoming.length) return prev;
                const next = mergeServerLibraryHubs(incoming, prev);
                if (next.some((hub) => hub.items?.length && !isContinueWatchingHub(hub))) {
                    writeLibraryHomeCache(sectionKey, { ...data, hubs: next });
                }
                return next.length ? next : prev;
            });
            setError(null);
            return hasContentHub;
        };
        // Nothing saved yet: show Recently Added / Released straight away while Plex builds the many
        // pinned rows (a big library can take 10+ seconds), instead of an empty page.
        if (!cached?.hubs?.length) void paintLists();
        try {
            // First open (nothing saved): a quick answer paints the rows, then the full one fills in
            // cover art, brand logos and labels. With a saved copy it is already on screen.
            const data = await fetchMediaPlayerLibraryHome(sectionKey, { fast: !cached?.hubs?.length });
            if (!alive()) return;
            const hasContentHub = applyHome(data);
            if (hasContentHub && data.fast) setLoading(false);
            if (!hasContentHub) await paintLists();
            if ((data as { incomplete?: boolean }).incomplete) {
                // Plex was slow on its section rows: ask again shortly for the full Recommended list.
                window.setTimeout(() => {
                    if (!alive()) return;
                    void fetchMediaPlayerLibraryHome(sectionKey).then((again) => { if (alive()) applyHome(again); }).catch(() => undefined);
                }, 6000);
            }
            if (data.fast && alive()) {
                const full = await fetchMediaPlayerLibraryHome(sectionKey).catch(() => null);
                if (full && alive()) applyHome(full);
            }
        } catch (err: any) {
            const painted = await paintLists();
            if (!alive()) return;
            if (!painted && !cached?.hubs?.length) {
                setError(String(err?.message || t('mediaPlayerPage.loadError')));
            }
        } finally {
            if (alive()) setLoading(false);
        }
    }, [sectionKey, t]);

    // Plex pushed an add / delete / stopped-playback change: reload the rows while you are on them
    // (Home already does this). Debounced, and only on the visible Recommended tab.
    useEffect(() => {
        if (!active || tab !== 'home' || !hydrated) return undefined;
        let timer = 0;
        const onLive = () => {
            window.clearTimeout(timer);
            timer = window.setTimeout(() => { void loadHome(); }, 1500);
        };
        window.addEventListener(PLAYER_HOME_LIVE_EVENT, onLive);
        return () => {
            window.clearTimeout(timer);
            window.removeEventListener(PLAYER_HOME_LIVE_EVENT, onLive);
        };
    }, [active, tab, hydrated, loadHome]);

    const browsePageSize = () => {
        if (!browseColumnsRef.current) {
            browseColumnsRef.current = estimateBrowseColumns(gridSizeRef.current);
        }
        return Math.min(BROWSE_MAX_PAGE, Math.max(1, browseColumnsRef.current) * BROWSE_PAGE_ROWS);
    };

    const loadBrowse = useCallback(async (start: number, append: boolean, prepend = false) => {
        if (append || prepend) {
            if (nativePagerRef.current) return;
            if (browseLoadingRef.current) return;
            if (append && !browseHasMoreRef.current) return;
            if (prepend && browseAbsStartRef.current <= 0) return;
            browseLoadingRef.current = true;
            setLoadingMore(true);
        } else {
            browseGenRef.current += 1;
            browseLoadingRef.current = true;
            browseHasMoreRef.current = false;
            browseCountRef.current = 0;
            browseAbsStartRef.current = 0;
            browseFocusAbsRef.current = -1;
            setBrowseAbsStart(0);
            setBrowseHasMore(false);
            setLoading(true);
            if (activeRef.current) {
                const scroller = libraryScroller();
                if (scroller) scroller.scrollTop = 0;
            }
        }
        const gen = browseGenRef.current;
        const fullPage = browsePageSize();
        const pageSize = !append && !prepend && !isPhoneUi()
            ? Math.min(fullPage, Math.max(8, (browseColumnsRef.current || 4) * 2))
            : fullPage;
        const jumpLetter = !append && !prepend && sort === 'titleSort' ? letter : '';
        const fetchStart = prepend
            ? Math.max(0, browseAbsStartRef.current - pageSize)
            : start;
        const fetchSize = prepend
            ? Math.max(1, browseAbsStartRef.current - fetchStart)
            : pageSize;
        try {
            const data = await fetchMediaPlayerLibrary(sectionKey, fetchStart, fetchSize, {
                sort,
                genre,
                decade,
                year,
                contentRating,
                resolution,
                studio,
                network,
                country,
                collection,
                audioLanguage,
                subtitleLanguage,
                actor,
                director,
                writer,
                producer,
                label,
                unwatched,
                inProgress,
                hdr,
                duplicate,
                letter: jumpLetter,
                media: mediaFilters,
            });
            if (gen !== browseGenRef.current) return;
            const batch = data.items || [];
            const reported = Number(data.total) || 0;
            const offset = Number(data.offset);
            const absStart = Number.isFinite(offset) ? Math.max(0, offset) : Math.max(0, fetchStart);
            const windowEnd = prepend
                ? Math.max(browseCountRef.current, absStart + batch.length)
                : absStart + batch.length;
            const knownTotal = reported > 0 ? reported : 0;
            const hasMore = knownTotal > 0
                ? windowEnd < knownTotal
                : !prepend && batch.length >= pageSize;
            browseHasMoreRef.current = hasMore;
            setTitle(data.title || t('mediaPlayerPage.libraries'));
            if (data.type) setLibraryType(data.type);
            setTotal(knownTotal || reported);
            setBrowseHasMore(hasMore);
            if (prepend) {
                if (batch.length) {
                    browseAbsStartRef.current = absStart;
                    setBrowseAbsStart(absStart);
                    setItems((prev) => {
                        const seen = new Set(batch.map((row) => row.ratingKey));
                        return [...batch, ...prev.filter((row) => !seen.has(row.ratingKey))];
                    });
                } else {
                    browseAbsStartRef.current = 0;
                    setBrowseAbsStart(0);
                }
            } else if (append) {
                browseCountRef.current = windowEnd;
                // New posters go on the end. Do not move scroll or focus — same as Plex.
                setItems((prev) => [...prev, ...batch]);
            } else {
                browseAbsStartRef.current = absStart;
                setBrowseAbsStart(absStart);
                browseCountRef.current = windowEnd;
                const jumped = (jumpLetter && (jumpLetter === '#' || /^[A-Z]$/i.test(jumpLetter)))
                    ? jumpLetter.toUpperCase()
                    : browseLetterOf(batch[0]?.title);
                if (jumped) {
                    scrollLetterRef.current = jumped;
                    setScrollLetter(jumped);
                }
                setItems(batch);
                if (jumpLetter && batch.length) {
                    let focusAt = batch.findIndex((row) => browseLetterOf(row.title) === jumped);
                    if (focusAt < 0) focusAt = 0;
                    browseFocusAbsRef.current = focusAt;
                    browseRowRef.current = -1;
                    if (isTvShell() && batch[focusAt]?.ratingKey) setNativeBrowseJumpKey(String(batch[focusAt].ratingKey));
                    window.setTimeout(() => {
                        const btn = document.querySelector<HTMLElement>(
                            `[data-browse-index="${focusAt}"] [data-tv-poster-btn="1"]`,
                        );
                        btn?.focus();
                    }, 80);
                }
            }
            setError(null);
        } catch (err: any) {
            if (gen !== browseGenRef.current) return;
            setError(String(err?.message || t('mediaPlayerPage.loadError')));
        } finally {
            if (gen === browseGenRef.current) {
                browseLoadingRef.current = false;
                setLoading(false);
                setLoadingMore(false);
            }
        }
    }, [
        actor,
        audioLanguage,
        collection,
        contentRating,
        country,
        decade,
        director,
        duplicate,
        genre,
        hdr,
        inProgress,
        label,
        letter,
        mediaFilters,
        network,
        producer,
        resolution,
        sectionKey,
        sort,
        studio,
        subtitleLanguage,
        t,
        unwatched,
        writer,
        year,
    ]);

    const loadCollections = useCallback(async () => {
        setLoading(true);
        try {
            const data = await fetchMediaPlayerCollections(sectionKey);
            setTitle(data.title || t('mediaPlayerPage.collections'));
            setCollections(data.items || []);
            setError(null);
        } catch (err: any) {
            setError(String(err?.message || t('mediaPlayerPage.loadError')));
        } finally {
            setLoading(false);
        }
    }, [sectionKey, t]);

    const loadStudios = useCallback(async () => {
        setLoading(true);
        try {
            const data = await fetchMediaPlayerLibraryStudios(sectionKey);
            setTitle(t('mediaPlayerPage.studios'));
            setStudioNetworks(data.networks || []);
            setStudioStudios(data.studios || []);
            setError(null);
        } catch (err: any) {
            setError(String(err?.message || t('mediaPlayerPage.loadError')));
            setStudioNetworks([]);
            setStudioStudios([]);
        } finally {
            setLoading(false);
        }
    }, [sectionKey, t]);

    useEffect(() => {
        if (musicLibrary && tab === 'studios') {
            onChangeTab('home');
        }
    }, [musicLibrary, onChangeTab, tab]);

    useEffect(() => {
        if (tab !== 'browse') {
            browseGenRef.current += 1;
            browseLoadingRef.current = false;
            browseRowRef.current = -1;
            setError(null);
            clearPrefetchedPlayerImages();
        }
        // Wait for section hydrate so we don't start+abort a duplicate home fetch.
        if (!hydrated) return;
        if (tab === 'home') void loadHome();
        else if (tab === 'collections') void loadCollections();
        else if (tab === 'studios') void loadStudios();
        else {
            setItems([]);
            clearPrefetchedPlayerImages();
            void loadBrowse(0, false);
        }
    }, [hydrated, loadBrowse, loadCollections, loadHome, loadStudios, tab]);

    useEffect(() => {
        clearPrefetchedPlayerImages();
    }, [sectionKey]);

    useEffect(() => {
        if (tab === 'collections') {
            if (!collections.length) return;
            prefetchPlayerImages(
                collections.slice(0, 12).map((item) => playerCardImageUrl(item.thumb, musicLibrary ? 'square' : '2/3')),
                8,
            );
            return;
        }
        if (tab === 'studios') {
            const cards = [...studioNetworks, ...studioStudios].slice(0, 8);
            if (!cards.length) return;
            prefetchPlayerImages(
                cards.flatMap((card) => [
                    playerCardImageUrl(card.thumb || card.art, '2/3'),
                    card.logoPath ? discoveryLogoUrl(card.logoPath, 300) : null,
                ]),
                8,
            );
            return;
        }
        if (tab !== 'browse' || !items.length) return;
        const cols = Math.max(1, browseColumnsRef.current || estimateBrowseColumns(gridSize));
        const from = Math.max(0, browseFocusAbsRef.current);
        const count = cols * (BROWSE_PAGE_ROWS + BROWSE_PREFETCH_LEAD);
        const slice = items.slice(from, from + count);
        prefetchPlayerImages(
            slice.map((item) => playerCardImageUrl(item.thumb, item.type === 'episode' ? '16/9' : musicLibrary ? 'square' : '2/3')),
            Math.min(16, slice.length),
        );
    }, [collections, gridSize, items, musicLibrary, studioNetworks, studioStudios, tab]);

    useEffect(() => {
        if (!active || tab !== 'browse' || !browseHasMore || !items.length) return;
        const el = libraryScroller();
        if (!el || el.scrollHeight > el.clientHeight + 8) return;
        const paintedEnd = browseAbsStartRef.current + items.length;
        if (browseCountRef.current > paintedEnd) return;
        if (items.length >= browsePageSize() * 2) return;
        void loadBrowse(browseCountRef.current, true);
    }, [active, browseHasMore, items.length, loadBrowse, tab]);

    useEffect(() => {
        if (!active || tab !== 'browse' || !browseHasMore) return undefined;
        const scroller = libraryScroller();
        let measuredCardCount = 0;
        let scrollRaf = 0;
        const measureColumns = (cards: HTMLElement[], force = false) => {
            if (!force && browseColumnsRef.current > 0 && cards.length === measuredCardCount) {
                return browseColumnsRef.current;
            }
            measuredCardCount = cards.length;
            if (cards.length < 2) return browseColumnsRef.current || estimateBrowseColumns(gridSizeRef.current);
            const top = cards[0].offsetTop;
            let cols = 1;
            for (let i = 1; i < cards.length; i += 1) {
                if (Math.abs(cards[i].offsetTop - top) > 2) break;
                cols += 1;
            }
            browseColumnsRef.current = Math.max(1, cols);
            return browseColumnsRef.current;
        };
        const maybeLoad = (rowIndex: number, paintedRows: number, paintedCount: number, movingDown: boolean) => {
            if (!movingDown || rowIndex < 0 || paintedRows <= 0) return;
            const paintedEnd = browseAbsStartRef.current + paintedCount;
            if (browseCountRef.current > paintedEnd) return;
            if (rowIndex + 1 < paintedRows - BROWSE_PREFETCH_LEAD) return;
            void loadBrowse(browseCountRef.current, true);
        };
        let lastScrollTop = scroller?.scrollTop || 0;
        const runScrollPass = () => {
            scrollRaf = 0;
            const el = scroller;
            const grid = document.querySelector<HTMLElement>('[data-tv-browse-grid="1"]');
            if (!el || !grid) return;
            // TV D-pad focus drives paging; skip duplicate scroll work when focus is in-grid.
            const active = document.activeElement as HTMLElement | null;
            if (active?.closest?.('[data-tv-browse-grid="1"]')) return;
            const movingDown = el.scrollTop >= lastScrollTop - 2;
            lastScrollTop = el.scrollTop;
            if (!movingDown) return;
            if (el.scrollHeight <= el.clientHeight + 8) return;
            const cards = Array.from(grid.querySelectorAll<HTMLElement>('[data-browse-index]'));
            if (!cards.length) return;
            const cols = measureColumns(cards);
            const viewBottom = el.getBoundingClientRect().bottom + 4;
            let last = 0;
            for (let i = 0; i < cards.length; i += 1) {
                if (cards[i].getBoundingClientRect().top < viewBottom) last = i;
                else break;
            }
            const absLast = Number(cards[last].closest('[data-browse-index]')?.getAttribute('data-browse-index'));
            const loaded = itemsLengthRef.current;
            maybeLoad(
                Math.floor((Number.isFinite(absLast) ? absLast : last) / cols),
                Math.ceil(loaded / cols),
                loaded,
                true,
            );
        };
        const onScroll = () => {
            if (scrollRaf) return;
            scrollRaf = window.requestAnimationFrame(runScrollPass);
        };
        const onFocus = (event: FocusEvent) => {
            const card = (event.target as HTMLElement | null)?.closest?.('[data-tv-poster-btn="1"]') as HTMLElement | null;
            const grid = card?.closest?.('[data-tv-browse-grid="1"]') as HTMLElement | null;
            if (!card || !grid) return;
            const abs = Number(card.closest('[data-browse-index]')?.getAttribute('data-browse-index'));
            handleFocusedIndex(abs, grid);
        };
        // The native Browse grid reports its focused card by index (the page's own copy is not focused).
        const onNativeFocus = (event: Event) => {
            const abs = Number((event as CustomEvent<{ index?: number }>).detail?.index);
            const reported = (event as CustomEvent<{ title?: string }>).detail?.title;
            if (Number.isFinite(abs)) handleFocusedIndex(abs, document.querySelector<HTMLElement>('[data-tv-browse-grid="1"]'), reported);
        };
        function handleFocusedIndex(abs: number, grid: HTMLElement | null, reportedTitle?: string) {
            let cols = browseColumnsRef.current;
            if (!cols && grid) {
                const cards = Array.from(grid.querySelectorAll<HTMLElement>('[data-browse-index]'));
                cols = measureColumns(cards, true);
            }
            cols = Math.max(1, cols || estimateBrowseColumns(gridSizeRef.current));
            const absIndex = Number.isFinite(abs) ? abs : 0;
            const rowIndex = Math.floor(absIndex / cols);
            const movingDown = browseRowRef.current < 0 || rowIndex >= browseRowRef.current;
            browseRowRef.current = rowIndex;
            browseFocusAbsRef.current = absIndex;
            const loaded = itemsLengthRef.current;
            const nextLetter = browseLetterOf(reportedTitle || itemsRef.current[absIndex]?.title);
            if (nextLetter && nextLetter !== scrollLetterRef.current) {
                scrollLetterRef.current = nextLetter;
                setScrollLetter(nextLetter);
            }
            maybeLoad(rowIndex, Math.ceil(loaded / cols), loaded, movingDown);
        }
        // focusin bubbles: the grid only needs its own listener when the scroller doesn't hold it.
        const found = document.querySelector<HTMLElement>('[data-tv-browse-grid="1"]');
        const grid = found && !scroller?.contains(found) ? found : null;
        scroller?.addEventListener('scroll', onScroll, { passive: true });
        scroller?.addEventListener('focusin', onFocus);
        grid?.addEventListener('focusin', onFocus);
        window.addEventListener(NATIVE_BROWSE_FOCUS_EVENT, onNativeFocus);
        return () => {
            window.removeEventListener(NATIVE_BROWSE_FOCUS_EVENT, onNativeFocus);
            if (scrollRaf) window.cancelAnimationFrame(scrollRaf);
            scroller?.removeEventListener('scroll', onScroll);
            scroller?.removeEventListener('focusin', onFocus);
            grid?.removeEventListener('focusin', onFocus);
        };
    }, [active, browseHasMore, loadBrowse, tab]);

    useEffect(() => {
        if (tab !== 'browse') return undefined;
        const onFocusAbs = (event: Event) => {
            const targetAbs = Number((event as CustomEvent<{ absIndex: number }>).detail?.absIndex);
            if (!Number.isFinite(targetAbs) || targetAbs < 0) return;
            const cols = Math.max(1, browseColumnsRef.current || estimateBrowseColumns(gridSizeRef.current));
            const loaded = itemsLengthRef.current;
            // Next row is not loaded yet — fetch it and leave the current poster selected.
            if (targetAbs >= loaded) {
                if (browseHasMoreRef.current && !browseLoadingRef.current) {
                    void loadBrowse(browseCountRef.current, true);
                }
                return;
            }
            browseRowRef.current = Math.floor(targetAbs / cols);
            browseFocusAbsRef.current = targetAbs;
        };
        const onNeedMore = () => {
            if (!browseHasMoreRef.current || browseLoadingRef.current) return;
            void loadBrowse(browseCountRef.current, true);
        };
        const onNeedBefore = () => {
            if (browseLoadingRef.current || browseAbsStartRef.current <= 0) return;
            void loadBrowse(0, false, true);
        };
        window.addEventListener(BROWSE_FOCUS_ABS_EVENT, onFocusAbs);
        window.addEventListener('smp-browse-need-more', onNeedMore);
        window.addEventListener('smp-browse-need-before', onNeedBefore);
        return () => {
            window.removeEventListener(BROWSE_FOCUS_ABS_EVENT, onFocusAbs);
            window.removeEventListener('smp-browse-need-more', onNeedMore);
            window.removeEventListener('smp-browse-need-before', onNeedBefore);
        };
    }, [loadBrowse, tab]);

    const filtersKey = useRef('');
    const landedKey = useRef('');

    useEffect(() => {
        if (tab !== 'browse') return undefined;
        if (filtersKey.current === sectionKey) return undefined;
        filtersKey.current = sectionKey;
        let started = false;
        let cancelled = false;
        const handle = window.setTimeout(() => {
            started = true;
            fetchMediaPlayerLibraryFilters(sectionKey)
                .then((data) => {
                    if (cancelled) return;
                    setGenres(data.genres || []);
                    setDecades(data.decades || []);
                    setYears(data.years || []);
                    setContentRatings(data.contentRatings || []);
                    setResolutions(data.resolutions || []);
                    setStudios(data.studios || []);
                    setNetworks(data.networks || []);
                    setCountries(data.countries || []);
                    setCollectionOptions(data.collections || []);
                    setAudioLanguages(data.audioLanguages || []);
                    setSubtitleLanguages(data.subtitleLanguages || []);
                    setActors(data.actors || []);
                    setDirectors(data.directors || []);
                    setWriters(data.writers || []);
                    setProducers(data.producers || []);
                    setLabels(data.labels || []);
                    setLetters(data.letters || []);
                    setVideoCodecs(data.videoCodecs || []);
                    setAudioCodecs(data.audioCodecs || []);
                    setAudioLayouts(data.audioLayouts || []);
                })
                .catch(() => {
                    if (cancelled) return;
                    filtersKey.current = '';
                    setGenres([]);
                    setDecades([]);
                    setYears([]);
                    setContentRatings([]);
                    setResolutions([]);
                    setStudios([]);
                    setNetworks([]);
                    setCountries([]);
                    setCollectionOptions([]);
                    setAudioLanguages([]);
                    setSubtitleLanguages([]);
                    setActors([]);
                    setDirectors([]);
                    setWriters([]);
                    setProducers([]);
                    setLabels([]);
                    setLetters([]);
                    setVideoCodecs([]);
                    setAudioCodecs([]);
                    setAudioLayouts([]);
                });
        }, 40);
        return () => {
            cancelled = true;
            window.clearTimeout(handle);
            if (!started && filtersKey.current === sectionKey) filtersKey.current = '';
        };
    }, [sectionKey, tab]);

    const posterReady = tab === 'home'
        ? homeHubs.some((hub) => hub.items?.length)
        : tab === 'collections'
            ? collections.length > 0
            : tab === 'studios'
                ? (studioNetworks.length + studioStudios.length) > 0
                : items.length > 0;

    useEffect(() => {
        if (!isTvShell() || !posterReady) return undefined;
        const token = `${sectionKey}:${tab}`;
        if (landedKey.current === token) return undefined;
        const handle = window.setTimeout(() => {
            landedKey.current = token;
            window.dispatchEvent(new Event('smp-tv-focus-posters'));
        }, 60);
        return () => window.clearTimeout(handle);
    }, [posterReady, sectionKey, tab]);

    useEffect(() => {
        const saved = readLibraryBrowseState(sectionKey);
        const cachedHome = readLibraryHomeCache(sectionKey);
        setHydrated(false);
        setSort(saved.sort);
        setGenre(saved.genre);
        setDecade(saved.decade);
        setYear(saved.year);
        setContentRating(saved.contentRating);
        setResolution(saved.resolution);
        setStudio(saved.studio);
        setNetwork(saved.network);
        setCountry(saved.country);
        setCollection(saved.collection);
        setAudioLanguage(saved.audioLanguage);
        setSubtitleLanguage(saved.subtitleLanguage);
        setActor(saved.actor);
        setDirector(saved.director);
        setWriter(saved.writer);
        setProducer(saved.producer);
        setLabel(saved.label);
        setUnwatched(saved.unwatched);
        setInProgress(saved.inProgress);
        setHdr(saved.hdr);
        setDuplicate(saved.duplicate);
        setMediaFilters(saved.media || {});
        setLetter('');
        setLetters([]);
        filtersKey.current = '';
        if (cachedHome?.hubs?.length) {
            setTitle(cachedHome.title || t('mediaPlayerPage.libraries'));
            setHubs(cachedHome.hubs);
            setLoading(false);
        } else {
            setHubs([]);
            setCollections([]);
            setItems([]);
            // Avoid a blank Recommended frame before loadHome sets busy.
            setLoading(true);
        }
        setHydrated(true);
    }, [sectionKey, t]);

    useEffect(() => {
        if (!hydrated) return;
        writeLibraryBrowseState(sectionKey, {
            sort,
            genre,
            decade,
            year,
            contentRating,
            resolution,
            studio,
            network,
            country,
            collection,
            audioLanguage,
            subtitleLanguage,
            actor,
            director,
            writer,
            producer,
            label,
            unwatched,
            inProgress,
            hdr,
            duplicate,
            media: mediaFilters,
        });
    }, [
        mediaFilters,
        actor,
        audioLanguage,
        collection,
        contentRating,
        country,
        decade,
        director,
        duplicate,
        genre,
        hdr,
        hydrated,
        inProgress,
        label,
        network,
        producer,
        resolution,
        sectionKey,
        sort,
        studio,
        subtitleLanguage,
        unwatched,
        writer,
        year,
    ]);

    useEffect(() => {
        const onProgress = (event: Event) => {
            const detail = (event as CustomEvent<{ ratingKey?: string; dropContinue?: boolean; continueWith?: PlayerItem | null; advanceContinue?: boolean; restoreContinue?: PlayerItem | null; watched?: boolean }>).detail;
            const key = String(detail?.ratingKey || '');
            if (!key || detail?.dropContinue !== true) return;
            const paint = (row: PlayerItem) => (
                watchTargetTouches(row, key) ? applyRememberedProgress(row) : row
            );
            const drop = (list: PlayerItem[]) => {
                if (detail.watched === false) return restoreContinueSlot(list, key, detail.restoreContinue);
                return detail.advanceContinue
                    ? replaceFamilyContinueSlot(list, key, detail.continueWith)
                    : list.filter((row) => !watchTargetTouches(row, key));
            };
            setItems((prev) => (inProgress ? drop(prev) : prev.map(paint)));
            setHubs((prev) => {
                const next = prev.map((hub) => ({
                    ...hub,
                    items: isContinueWatchingHub(hub) ? drop(hub.items) : hub.items.map(paint),
                }));
                if (sectionKey && next.length) {
                    const cached = readLibraryHomeCache(sectionKey);
                    writeLibraryHomeCache(sectionKey, { ...(cached || {}), hubs: next });
                }
                return next;
            });
        };
        window.addEventListener(PLAYER_PROGRESS_EVENT, onProgress);
        return () => window.removeEventListener(PLAYER_PROGRESS_EVENT, onProgress);
    }, [inProgress, sectionKey]);

    const patchWatched = useCallback((ratingKey: string, watched: boolean) => {
        const mapItems = (list: PlayerItem[]) => list.map((row) => (
            row.ratingKey === ratingKey ? { ...row, watched } : row
        ));
        setItems((prev) => mapItems(prev));
        setCollections((prev) => mapItems(prev));
        setHubs((prev) => prev.map((hub) => ({ ...hub, items: mapItems(hub.items) })));
    }, []);

    const removeFromContinueWatching = useCallback((item: PlayerItem) => {
        const key = item.ratingKey;
        const filterItems = (list: PlayerItem[]) => list.filter((row) => row.ratingKey !== key);
        setHubs((prev) => prev.map((hub) => (
            isContinueWatchingHub(hub) ? { ...hub, items: filterItems(hub.items) } : hub
        )));
        setItems((prev) => filterItems(prev));
    }, []);

    const removeItemEverywhere = useCallback((item: PlayerItem) => {
        const key = item.ratingKey;
        const filterItems = (list: PlayerItem[]) => list.filter((row) => row.ratingKey !== key);
        setItems((prev) => filterItems(prev));
        setCollections((prev) => filterItems(prev));
        setHubs((prev) => prev.map((hub) => ({ ...hub, items: filterItems(hub.items) })));
        setTotal((prev) => Math.max(0, prev - 1));
    }, []);

    const onWatchedChange = useCallback((item: PlayerItem, watched: boolean) => {
        patchWatched(item.ratingKey, watched);
    }, [patchWatched]);

    const toggleWatched = useCallback(async (item: PlayerItem) => {
        const next = !item.watched;
        patchWatched(item.ratingKey, next);
        try {
            await setMediaPlayerWatched(item.ratingKey, next, item);
        } catch {
            patchWatched(item.ratingKey, !!item.watched);
        }
    }, [patchWatched]);

    const menuProps = useMemo(() => ({
        onPlayNext,
        onWatchedChange,
        onRemovedFromContinueWatching: removeFromContinueWatching,
        onDeleted: removeItemEverywhere,
        onToast,
        isAdmin,
        playlistsEnabled,
    }), [
        isAdmin,
        onPlayNext,
        onToast,
        onWatchedChange,
        playlistsEnabled,
        removeFromContinueWatching,
        removeItemEverywhere,
    ]);

    const tabs: Array<{ id: LibraryTab; label: string }> = [
        { id: 'home', label: t('mediaPlayerPage.libraryHome') },
        { id: 'browse', label: t('mediaPlayerPage.browse') },
        { id: 'collections', label: t('mediaPlayerPage.collections') },
        ...(!musicLibrary ? [{ id: 'studios' as const, label: t('mediaPlayerPage.studios') }] : []),
    ];

    const sortLabels: Record<string, string> = {
        'addedAt:desc': t('mediaPlayerPage.sortAdded'),
        'episode.addedAt:desc': t('mediaPlayerPage.sortEpisodeAdded'),
        titleSort: t('mediaPlayerPage.sortTitle'),
        'titleSort:desc': t('mediaPlayerPage.sortTitleDesc'),
        'year:desc': t('mediaPlayerPage.sortYear'),
        'originallyAvailableAt:desc': t('mediaPlayerPage.sortReleased'),
        'audienceRating:desc': t('mediaPlayerPage.sortRating'),
        'rating:desc': t('mediaPlayerPage.sortCriticRating'),
        'lastViewedAt:desc': t('mediaPlayerPage.sortLastPlayed'),
        'viewCount:desc': t('mediaPlayerPage.sortPlayCount'),
        'duration:desc': t('mediaPlayerPage.sortDuration'),
        'mediaHeight:desc': t('mediaPlayerPage.sortResolution'),
        'mediaBitrate:desc': t('mediaPlayerPage.sortBitrate'),
        'mediaSize:desc': t('mediaPlayerPage.sortFileSize'),
    };
    const movieLibrary = libraryType === 'movie';
    // Bitrate / file size are per file, so only movie libraries sort by them. Title (Z–A) is
    // Title pressed twice now, so it is not a row of its own.
    const sortIds: string[] = [...SORT_IDS.slice(0, 3), ...(libraryType === 'show' ? ['episode.addedAt:desc'] : []), ...SORT_IDS.slice(3), ...(movieLibrary ? ['mediaBitrate:desc', 'mediaSize:desc'] : [])]
        .filter((id) => id !== 'titleSort:desc');
    const sortOptions = sortIds.map((id) => ({ value: id, label: sortLabels[id] || id }));
    // Phone keeps its dropdown, with Title (Z–A) as its own entry.
    const phoneSortOptions = [...SORT_IDS.slice(0, 3), ...(libraryType === 'show' ? ['episode.addedAt:desc'] : []), ...SORT_IDS.slice(3), ...(movieLibrary ? ['mediaBitrate:desc', 'mediaSize:desc'] : [])]
        .map((id) => ({ value: id, label: sortLabels[id] || id }));
    const sortBase = (value: string) => String(value || '').replace(/:(asc|desc)$/, '');
    const sortDescending = /:desc$/.test(sort);
    const selectedSortOption = sortIds.find((id) => sortBase(id) === sortBase(sort)) || sortIds[0];
    // Picking the selected sort again flips it; a new one starts in its usual direction.
    const changeSort = (value: string) => {
        let next = value;
        if (sortBase(value) === sortBase(sort)) {
            const base = sortBase(sort);
            next = sortDescending ? (base === 'titleSort' ? 'titleSort' : `${base}:asc`) : `${base}:desc`;
        }
        setSort(next);
        if (next !== 'titleSort') setLetter('');
    };
    const tvShell = isTvShell();
    const phoneNativeSheet = !tvShell && settings.nativePhoneUi && isNativePhoneHomeSupported();
    const filterSelectClass = 'player-library-filter-select min-w-[10rem] max-md:min-w-0 max-md:flex-1 max-md:basis-[calc(50%-0.25rem)]';
    const filterTriggerClass = 'rounded-full';
    const filterToggleClass = (on: boolean) => (
        `rounded-full border px-3 py-2 text-xs font-bold ${
            on ? 'border-plex/50 bg-plex/15 text-plex' : 'border-border bg-white/5 text-muted'
        }`
    );
    const tvFilterTrigger = (key: string) => (
        tvShell
            ? { 'data-tv-item': '1' as const, 'data-tv-action': '1' as const, 'data-tv-key': key, className: filterTriggerClass }
            : { className: filterTriggerClass }
    );

    const browseCols = Math.max(1, browseColumnsRef.current || estimateBrowseColumns(gridSize));
    const alphaLetters = letters.length ? letters : STATIC_ALPHA;
    const markedLetter = (scrollLetter || (letter
        ? (alphaLetters.find((row) => row.key === letter)?.title || letter)
        : '')).toUpperCase();
    useEffect(() => {
        if (tab !== 'browse' || !markedLetter) return;
        const bar = document.querySelector<HTMLElement>('[data-tv-alpha="1"]');
        const btn = bar?.querySelector<HTMLElement>('[aria-current="true"]');
        if (!bar || !btn) return;
        const top = btn.offsetTop - (bar.clientHeight - btn.offsetHeight) / 2;
        bar.scrollTop = Math.max(0, top);
    }, [markedLetter, tab, alphaLetters.length]);

    // A new tab or library starts the TV body back at the top.
    useEffect(() => {
        if (!tvShell || !active) return;
        const body = document.querySelector<HTMLElement>('[data-tv-library-scroll="1"]');
        if (body) body.scrollTop = 0;
    }, [active, sectionKey, tab, tvShell]);

    // Stop the page scrolling so only the body under the header does. Set on <html> rather than
    // matched with :has() — older TV WebViews don't support it.
    useEffect(() => {
        if (!tvShell || !active || tab === 'home') return undefined;
        const html = document.documentElement;
        html.dataset.tvLibraryPinned = '1';
        // The page can't scroll by hand, but focus moves can still nudge it; put it back.
        const page = document.getElementById(PLAYER_SCROLL_ID);
        const unnudge = () => {
            if (page && page.scrollTop) page.scrollTop = 0;
        };
        unnudge();
        page?.addEventListener('scroll', unnudge, { passive: true });
        return () => {
            page?.removeEventListener('scroll', unnudge);
            delete html.dataset.tvLibraryPinned;
        };
    }, [active, tab, tvShell]);

    // Phone A-Z: slide a thumb down the strip to scrub through the letters.
    const alphaScrubRef = useRef<{ down: boolean; key: string | null; swallowClick: boolean }>({ down: false, key: null, swallowClick: false });
    const alphaPickAt = (x: number, y: number) => {
        const key = (document.elementFromPoint(x, y) as HTMLElement | null)?.closest?.('[data-alpha-key]')?.getAttribute('data-alpha-key');
        if (!key || key === alphaScrubRef.current.key) return;
        alphaScrubRef.current.key = key;
        setLetter(key === '__all' ? '' : key);
        try { navigator.vibrate?.(6); } catch { /* ignore */ }
    };
    const alphaScrub = tvShell ? {} : {
        onPointerDown: (event: React.PointerEvent<HTMLElement>) => {
            if (event.pointerType !== 'touch') return;
            alphaScrubRef.current = { down: true, key: null, swallowClick: true };
            try { event.currentTarget.setPointerCapture(event.pointerId); } catch { /* ignore */ }
            alphaPickAt(event.clientX, event.clientY);
        },
        onPointerMove: (event: React.PointerEvent<HTMLElement>) => {
            if (!alphaScrubRef.current.down) return;
            alphaPickAt(event.clientX, event.clientY);
        },
        onPointerUp: () => {
            alphaScrubRef.current.down = false;
            window.setTimeout(() => { alphaScrubRef.current.swallowClick = false; }, 400);
        },
        onPointerCancel: () => { alphaScrubRef.current.down = false; alphaScrubRef.current.swallowClick = false; },
        // The touch already picked a letter; the tap's own click must not toggle it off again.
        onClickCapture: (event: React.MouseEvent<HTMLElement>) => {
            if (!alphaScrubRef.current.swallowClick) return;
            alphaScrubRef.current.swallowClick = false;
            event.preventDefault();
            event.stopPropagation();
        },
    };

    const libraryChrome = (
        <div className="player-library-header flex flex-col gap-5">
            {tvShell ? <NativeLibHeaderBridge /> : null}
            <div className="flex flex-wrap items-end justify-between gap-3">
                <div>
                    <button
                        type="button"
                        tabIndex={tvShell ? -1 : undefined}
                        onClick={onBack}
                        className="player-page-back mb-2 inline-flex items-center gap-2 text-sm font-bold text-muted hover:text-text"
                    >
                        <ArrowLeft className="h-4 w-4" />
                        {t('mediaPlayerPage.back')}
                    </button>
                    <h1 className={`${discoveryTheme.heading} player-library-title`}>{title}</h1>
                </div>
                {tvShell ? null : <DiscoverGridSizeSelect value={gridSize} onChange={setGridSize} />}
            </div>

            <div
                className="flex flex-wrap gap-2"
                data-tv-library-tabs="1"
                data-tv-row="1"
                data-tv-rail="1"
            >
                {tabs.map((row) => {
                    const selected = tab === row.id;
                    return (
                        <TvButton
                            key={row.id}
                            type="button"
                            data-tv-item="1"
                            data-tv-action="1"
                            data-tv-key={`library-tab-${row.id}`}
                            aria-current={selected ? 'page' : undefined}
                            onClick={() => onChangeTab(row.id)}
                            className={`player-library-tab-pill rounded-full border px-4 py-2 text-sm font-bold ${
                                selected
                                    ? 'border-plex/50 bg-plex/15 text-plex'
                                    : 'border-border bg-white/5 text-muted hover:text-text'
                            }`}
                        >
                            {row.label}
                        </TvButton>
                    );
                })}
                {isAdmin ? (
                    <TvButton
                        type="button"
                        data-tv-item="1"
                        data-tv-action="1"
                        data-tv-key="library-options"
                        aria-label={t('mediaPlayerPage.libraryOptions')}
                        onClick={(event) => openLibraryOptions({ libraryId: sectionKey, title, opener: event.currentTarget })}
                        className="player-library-tab-pill rounded-full border border-border bg-white/5 px-4 py-2 text-sm font-bold text-muted hover:text-text"
                    >
                        {'⋯'}
                    </TvButton>
                ) : null}
            </div>
        </div>
    );

    // TV Browse: every filter lives in one Plex-style Filters sheet; active ones show as chips.
    const opts = (rows: Array<{ key: string; title: string }>) => rows.map((row) => ({ value: row.key, label: row.title }));
    const setMedia = (key: string, value: string) => setMediaFilters((prev) => {
        const next = { ...prev };
        if (value) next[key] = value;
        else delete next[key];
        return next;
    });
    const bitrateOptions = [
        { value: '-10', label: t('mediaPlayerPage.bitrateUnder', { max: 10 }) },
        { value: '10-20', label: t('mediaPlayerPage.bitrateBetween', { min: 10, max: 20 }) },
        { value: '20-40', label: t('mediaPlayerPage.bitrateBetween', { min: 20, max: 40 }) },
        { value: '40-60', label: t('mediaPlayerPage.bitrateBetween', { min: 40, max: 60 }) },
        { value: '60-80', label: t('mediaPlayerPage.bitrateBetween', { min: 60, max: 80 }) },
        { value: '80-', label: t('mediaPlayerPage.bitrateOver', { min: 80 }) },
    ];
    const mediaGroups: LibraryFilterGroup[] = movieLibrary ? [
        { id: 'bitrate', label: t('mediaPlayerPage.filterBy_bitrate'), allLabel: t('mediaPlayerPage.allBitrates'), value: mediaFilters.bitrate || '', options: bitrateOptions, onChange: (value: string) => setMedia('bitrate', value) },
        { id: 'videoCodec', label: t('mediaPlayerPage.filterBy_videoCodec'), allLabel: t('mediaPlayerPage.allVideoCodecs'), value: mediaFilters.videoCodec || '', options: opts(videoCodecs), onChange: (value: string) => setMedia('videoCodec', value) },
        { id: 'audioCodec', label: t('mediaPlayerPage.filterBy_audioCodec'), allLabel: t('mediaPlayerPage.allAudioCodecs'), value: mediaFilters.audioCodec || '', options: opts(audioCodecs), onChange: (value: string) => setMedia('audioCodec', value) },
        { id: 'audioLayout', label: t('mediaPlayerPage.filterBy_audioLayout'), allLabel: t('mediaPlayerPage.allAudioLayouts'), value: mediaFilters.audioLayout || '', options: opts(audioLayouts), onChange: (value: string) => setMedia('audioLayout', value) },
    ] : [];
    const filterGroups: LibraryFilterGroup[] = [
        { id: 'genre', label: t('mediaPlayerPage.genre'), allLabel: t('mediaPlayerPage.allGenres'), value: genre, options: opts(genres), onChange: setGenre },
        { id: 'resolution', label: t('mediaPlayerPage.resolution'), allLabel: t('mediaPlayerPage.allResolutions'), value: resolution, options: opts(resolutions), onChange: setResolution },
        ...mediaGroups,
        { id: 'decade', label: t('mediaPlayerPage.decade'), allLabel: t('mediaPlayerPage.allDecades'), value: decade, options: opts(decades), onChange: (value: string) => { setDecade(value); if (value) setYear(''); } },
        { id: 'year', label: t('mediaPlayerPage.filterBy_year'), allLabel: t('mediaPlayerPage.allYears'), value: year, options: opts(years), onChange: (value: string) => { setYear(value); if (value) setDecade(''); } },
        { id: 'contentRating', label: t('mediaPlayerPage.filterBy_contentRating'), allLabel: t('mediaPlayerPage.allContentRatings'), value: contentRating, options: opts(contentRatings), onChange: setContentRating },
        { id: 'network', label: t('mediaPlayerPage.filterBy_network'), allLabel: t('mediaPlayerPage.allNetworks'), value: network, options: opts(networks), onChange: setNetwork },
        { id: 'studio', label: t('mediaPlayerPage.filterBy_studio'), allLabel: t('mediaPlayerPage.allStudios'), value: studio, options: opts(studios), onChange: setStudio },
        { id: 'country', label: t('mediaPlayerPage.filterBy_country'), allLabel: t('mediaPlayerPage.allCountries'), value: country, options: opts(countries), onChange: setCountry },
        { id: 'collection', label: t('mediaPlayerPage.filterBy_collection'), allLabel: t('mediaPlayerPage.allCollections'), value: collection, options: opts(collectionOptions), onChange: setCollection },
        { id: 'audioLanguage', label: t('mediaPlayerPage.filterBy_audioLanguage'), allLabel: t('mediaPlayerPage.allAudioLanguages'), value: audioLanguage, options: opts(audioLanguages), onChange: setAudioLanguage },
        { id: 'subtitleLanguage', label: t('mediaPlayerPage.filterBy_subtitleLanguage'), allLabel: t('mediaPlayerPage.allSubtitleLanguages'), value: subtitleLanguage, options: opts(subtitleLanguages), onChange: setSubtitleLanguage },
        { id: 'actor', label: t('mediaPlayerPage.filterBy_actor'), allLabel: t('mediaPlayerPage.allActors'), value: actor, options: opts(actors), onChange: setActor },
        { id: 'director', label: t('mediaPlayerPage.filterBy_director'), allLabel: t('mediaPlayerPage.allDirectors'), value: director, options: opts(directors), onChange: setDirector },
        { id: 'writer', label: t('mediaPlayerPage.filterBy_writer'), allLabel: t('mediaPlayerPage.allWriters'), value: writer, options: opts(writers), onChange: setWriter },
        { id: 'producer', label: t('mediaPlayerPage.filterBy_producer'), allLabel: t('mediaPlayerPage.allProducers'), value: producer, options: opts(producers), onChange: setProducer },
        { id: 'label', label: t('mediaPlayerPage.filterBy_label'), allLabel: t('mediaPlayerPage.allLabels'), value: label, options: opts(labels), onChange: setLabel },
    ].filter((row) => row.options.length || row.value);
    const filterToggles: LibraryFilterToggle[] = [
        { id: 'unwatched', label: t('mediaPlayerPage.unwatched'), on: unwatched, onToggle: () => { setUnwatched((prev) => !prev); setInProgress(false); } },
        { id: 'inProgress', label: t('mediaPlayerPage.inProgress'), on: inProgress, onToggle: () => { setInProgress((prev) => !prev); setUnwatched(false); } },
        ...(!musicLibrary ? [
            { id: 'hdr', label: t('mediaPlayerPage.hdr'), on: hdr, onToggle: () => setHdr((prev) => !prev) },
            ...(movieLibrary ? [
                { id: 'dovi', label: t('mediaPlayerPage.dolbyVision'), on: mediaFilters.dovi === '1', onToggle: () => setMedia('dovi', mediaFilters.dovi === '1' ? '' : '1') },
                { id: 'hdr10plus', label: t('mediaPlayerPage.hdr10Plus'), on: mediaFilters.hdr10plus === '1', onToggle: () => setMedia('hdr10plus', mediaFilters.hdr10plus === '1' ? '' : '1') },
                { id: 'atmos', label: t('mediaPlayerPage.dolbyAtmos'), on: mediaFilters.atmos === '1', onToggle: () => setMedia('atmos', mediaFilters.atmos === '1' ? '' : '1') },
            ] : []),
            { id: 'duplicates', label: t('mediaPlayerPage.duplicates'), on: duplicate, onToggle: () => setDuplicate((prev) => !prev) },
        ] : []),
    ];
    const clearAllFilters = () => {
        for (const row of filterGroups) row.onChange('');
        setUnwatched(false);
        setInProgress(false);
        setHdr(false);
        setDuplicate(false);
        setMediaFilters({});
    };

    // Studios tiles for the native view: two titled sections, tile keys matching the page's own (hidden) tiles.
    const studioSections = useMemo(() => [
        { prefix: 'studio-network', title: t('mediaPlayerPage.browseByNetwork'), cards: studioNetworks },
        { prefix: 'studio-studio', title: t('mediaPlayerPage.browseByStudio'), cards: studioStudios },
    ], [studioNetworks, studioStudios, t]);
    const openStudioTile = useCallback((tileKey: string) => {
        const network = studioNetworks.find((card) => studioTileKey('studio-network', card) === tileKey);
        if (network) {
            onOpenStudio?.({
                key: network.key,
                name: network.title,
                sectionKey,
                mediaType: network.facet === 'studio' ? 'movie' : 'show',
                alts: network.alts,
            });
            return;
        }
        const studio = studioStudios.find((card) => studioTileKey('studio-studio', card) === tileKey);
        if (studio) {
            onOpenStudio?.({
                key: studio.key,
                name: studio.title,
                sectionKey,
                mediaType: 'movie',
                alts: studio.alts,
            });
        }
    }, [onOpenStudio, sectionKey, studioNetworks, studioStudios]);

    // Long press on a native grid cell: the same item menu a web poster opens, hosted once here.
    const [phoneMenu, setPhoneMenu] = useState<{ item: PlayerItem; seq: number } | null>(null);
    const phoneMenuRef = useRef<PlayerItemMenuHandle | null>(null);
    useEffect(() => {
        if (!phoneMenu) return undefined;
        const id = window.setTimeout(() => phoneMenuRef.current?.openAt(), 0);
        return () => window.clearTimeout(id);
    }, [phoneMenu]);

    // Native paging: the same filters / sort the page loads with, as the plain object Kotlin takes (a letter jump is the page's first window only).
    const libraryNativeOn = nativeScreenOn('library') && tvShell && tab === 'browse';
    const kotlinWindow = React.useMemo(() => {
        if (!libraryNativeOn) return undefined;
        // The browse state itself: Kotlin builds the Plex query from it (LibraryQueryState), the page no longer does for this grid.
        const state = {
            sort, genre, decade, year, contentRating, resolution, studio, network, country, collection, audioLanguage, subtitleLanguage,
            actor, director, writer, producer, label, unwatched, inProgress, hdr, duplicate, media: mediaFilters,
        };
        const strings = {
            playOne: t('mediaPlayerPage.playCountCaption', { count: 1 }).replace('1', '{count}'),
            playMany: t('mediaPlayerPage.playCountCaption', { count: 2 }).replace('2', '{count}'),
        };
        return {
            // Plex answers at most BROWSE_MAX_PAGE (80) rows a time: a window the page grew to (several pages) is asked for in chunks.
            load: async (start: number, size: number, menuOpen: boolean) => {
                // The native store holds the state the pager and the (later) native toolbar read: put the page's in before each draw.
                await setKotlinLibraryState(sectionKey, { state });
                let merged: Awaited<ReturnType<typeof loadKotlinLibraryPage>> = null;
                for (let at = 0; at < size; at += BROWSE_MAX_PAGE) {
                    const part = await loadKotlinLibraryPage(sectionKey, { start: String(start + at), size: String(Math.min(BROWSE_MAX_PAGE, size - at)) }, strings, state, at === 0 && !musicLibrary ? { size: gridSize, menuOpen } : undefined);
                    if (!part) return null;
                    merged = merged ? { ...merged, layout: merged.layout, vw: merged.vw, count: merged.count + part.count, cards: [...merged.cards, ...part.cards], items: [...(merged.items || []), ...(part.items || [])] } : part;
                    if (part.count < Math.min(BROWSE_MAX_PAGE, size - at)) break;
                }
                return merged;
            },
            start: browseAbsStart,
            pager: { key: sectionKey, query: JSON.stringify(state), size: browsePageSize(), lead: 4, strings: JSON.stringify(strings) },
        };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [libraryNativeOn, sectionKey, sort, genre, decade, year, contentRating, resolution, studio, network, country, collection, audioLanguage, subtitleLanguage,
        actor, director, writer, producer, label, unwatched, inProgress, hdr, duplicate, mediaFilters, browseAbsStart, t, gridSize, musicLibrary]);
    useEffect(() => {
        if (!libraryNativeOn) setNativePager(false);
    }, [libraryNativeOn]);

    // With native drawing on, a pick in the Sort / Filters sheet is applied by Kotlin (LibraryFilterLogic) on the native state;
    // the page then takes that state back, so its toolbar (and the web sheet's own copy) follow it.
    const applyNativeState = (next: Record<string, unknown>) => {
        const str = (key: string) => String(next[key] || '');
        setSort(str('sort') || 'titleSort');
        setGenre(str('genre')); setDecade(str('decade')); setYear(str('year')); setContentRating(str('contentRating'));
        setResolution(str('resolution')); setStudio(str('studio')); setNetwork(str('network')); setCountry(str('country'));
        setCollection(str('collection')); setAudioLanguage(str('audioLanguage')); setSubtitleLanguage(str('subtitleLanguage'));
        setActor(str('actor')); setDirector(str('director')); setWriter(str('writer')); setProducer(str('producer')); setLabel(str('label'));
        setUnwatched(next.unwatched === true); setInProgress(next.inProgress === true); setHdr(next.hdr === true); setDuplicate(next.duplicate === true);
        const media = (next.media && typeof next.media === 'object' ? next.media : {}) as Record<string, unknown>;
        setMediaFilters(Object.fromEntries(Object.entries(media).filter(([, v]) => typeof v === 'string' && v)) as Record<string, string>);
        if (str('sort') !== 'titleSort') setLetter('');
    };
    const nativeAct = (action: Record<string, unknown>, fallback: () => void) => {
        if (!libraryNativeOn) { fallback(); return; }
        void setKotlinLibraryState(sectionKey, {
            state: {
                sort, genre, decade, year, contentRating, resolution, studio, network, country, collection, audioLanguage, subtitleLanguage,
                actor, director, writer, producer, label, unwatched, inProgress, hdr, duplicate, media: mediaFilters,
            },
            action,
        }).then((next) => { if (next) applyNativeState(next); else fallback(); });
    };
    const sheetGroups = libraryNativeOn ? filterGroups.map((row) => ({ ...row, onChange: (value: string) => nativeAct({ kind: 'pick', id: row.id, value }, () => row.onChange(value)) })) : filterGroups;
    const sheetToggles = libraryNativeOn ? filterToggles.map((row) => ({ ...row, onToggle: () => nativeAct({ kind: 'toggle', id: row.id }, row.onToggle) })) : filterToggles;
    const sheetClearAll = () => nativeAct({ kind: 'clear' }, clearAllFilters);
    const sheetChangeSort = (value: string) => nativeAct({ kind: 'sort', value }, () => changeSort(value));

    // Browse grid drawn by the native view (Android TV, Native Home on); the page keeps its own copy for actions.
    useNativeBrowseGrid({
        kotlinWindow,
        onPagerDrawn: setNativePager,
        onLongPressItem: nativePager ? (item) => {
            if (item.type === 'collection' || item.type === 'artist' || item.type === 'album' || item.type === 'playlist' || item.type === 'person') return;
            setPhoneMenu((prev) => ({ item, seq: (prev?.seq || 0) + 1 }));
        } : undefined,
        active: Boolean(active) && tvShell && (tab === 'browse' || tab === 'collections' || tab === 'studios'),
        loading,
        error: Boolean(error),
        studios: tab === 'studios' ? studioSections : undefined,
        onOpenTile: openStudioTile,
        items: tab === 'collections' ? collections : items,
        captions: {
            sub: (item) => [item.year ? String(item.year) : '', tab === 'collections' ? '' : (sortCaptionNote(sort, item, t) || '')].filter(Boolean).join(' · '),
            note: (item) => {
                if (!settings.showNewSeasonBadge || item.heroCard || musicLibrary) return '';
                return premiereLineText(newSeasonInfo(item), t) || '';
            },
        },
        tickPosition: settings.watchedTickPosition,
        resetKey: `${sectionKey}:${tab === 'collections' ? 'c' : tab === 'studios' ? 's' : 'b'}`,
        onOpenItem: tab === 'collections' ? (item) => onOpenCollection(sectionKey, item) : onOpenItem,
    });

    // Phone Library browse grid drawn natively (beta setting); the page keeps its own copy for paging and actions.
    useNativePhoneBrowseGrid({
        enabled: !tvShell && phoneGrid && settings.nativePhoneUi && isNativePhoneHomeSupported(),
        active: Boolean(active) && tab === 'browse',
        loading,
        error: Boolean(error),
        items,
        square: musicLibrary,
        subtitle: (item) => [item.year ? String(item.year) : '', sortCaptionNote(sort, item, t) || ''].filter(Boolean).join(' · '),
        resetKey: `${sectionKey}:${sort}`,
        note: (item) => (settings.showNewSeasonBadge && !item.heroCard && !musicLibrary ? premiereLineText(newSeasonInfo(item), t) || '' : ''),
        onOpenItem,
        onLongPress: (item) => {
            if (item.type === 'collection' || item.type === 'artist' || item.type === 'album' || item.type === 'playlist' || item.type === 'person') return;
            setPhoneMenu((prev) => ({ item, seq: (prev?.seq || 0) + 1 }));
        },
    });

    // TV app: a failed load is a native full-screen panel (Retry / Close) instead of the web status panel under it.
    const failPanelOn = useNativeFailPanel({
        active: Boolean(active) && tvShell && !loading,
        message: error,
        title: t('mediaPlayerPage.loadError'),
        retry: t('common.retry'),
        close: t('common.back'),
        onRetry: () => {
            setError(null);
            if (tab === 'collections') void loadCollections();
            else if (tab === 'studios') void loadStudios();
            else if (tab === 'home') void loadHome();
            else void loadBrowse(0, false);
        },
        onBack,
    });
    void failPanelOn;

    if (tvShell && tab === 'home') {
        const homeBusy = loading && !tvRecommendedRows.length;
        return (
            <PlayerTvHubStage
                active={active}
                loading={homeBusy}
                rows={tvRecommendedRows}
                allowViewAll
                density={recommendedPosterDensity}
                resetKey={sectionKey}
                ariaLabel={title}
                header={<div className="player-library-stage-chrome">{libraryChrome}</div>}
                emptyTitle={error || t('mediaPlayerPage.emptyLibrary')}
                onEmptyRetry={() => {
                    setError(null);
                    void loadHome();
                }}
                onEmptyBack={onBack}
                onOpenItem={onOpenItem}
                onPlay={onPlay}
                onToggleWatched={toggleWatched}
                {...menuProps}
            />
        );
    }

    return (
        <div className="flex flex-col gap-5 pb-8" data-tv-library="1" data-tv-library-pinned={tvShell ? '1' : undefined}>
            {phoneMenu ? (
                <PlayerItemMenu
                    key={phoneMenu.seq}
                    ref={phoneMenuRef}
                    hideTrigger
                    item={phoneMenu.item}
                    onOpenItem={onOpenItem}
                    onPlay={onPlay}
                    {...menuProps}
                />
            ) : null}
            {tvShell ? (
                <div className="player-library-sticky flex flex-col gap-5" data-tv-sticky-header="1">
                    {libraryChrome}
            {tab === 'browse' ? (
                <div className="player-library-toolbar flex flex-wrap items-center" data-tv-library-filters="1">
                    <PlayerLibraryFilterSheet
                        groups={sheetGroups}
                        toggles={sheetToggles}
                        onClearAll={sheetClearAll}
                        sort={{ value: selectedSortOption, descending: sortDescending, options: sortOptions, onChange: sheetChangeSort }}
                        chips={false}
                    />
                    {total > 0 ? (
                        <span className="player-library-count">
                            {t('mediaPlayerPage.itemCount', { count: total.toLocaleString() })}
                        </span>
                    ) : null}
                </div>
            ) : null}
                </div>
            ) : libraryChrome}
            {!tvShell && tab === 'browse' ? (
                // Phone: the sort and one Filters button (with a chip per active filter) rather than
                // a block of every dropdown; the Filters sheet lists them all, same as on TV.
                <div className="player-library-toolbar-phone flex flex-wrap items-center gap-2" data-tv-library-filters="1">
                    {phoneNativeSheet ? null : (
                        <CustomSelect
                            compact
                            value={sort}
                            onChange={(value) => {
                                setSort(value);
                                if (value !== 'titleSort') setLetter('');
                            }}
                            dropdownClassName="player-filter-menu"
                            className={`${filterSelectClass} min-w-[11rem]`}
                            triggerProps={tvFilterTrigger('library-sort')}
                            options={phoneSortOptions}
                        />
                    )}
                    <PlayerLibraryFilterSheet groups={filterGroups} toggles={filterToggles} onClearAll={clearAllFilters} nativeSheet={phoneNativeSheet}
                        sort={phoneNativeSheet ? { value: phoneSortOptions.find((o) => o.value === sort)?.value || phoneSortOptions.find((o) => sortBase(o.value) === sortBase(sort))?.value || phoneSortOptions[0].value, descending: sortDescending, options: phoneSortOptions, pickClosesSheet: true, onChange: (value: string) => { setSort(value); if (value !== 'titleSort') setLetter(''); } } : undefined} />
                    {total > 0 ? (
                        <span className="player-library-count">
                            {t('mediaPlayerPage.itemCount', { count: total.toLocaleString() })}
                        </span>
                    ) : null}
                </div>
            ) : null}

            <div className="player-library-body flex flex-col gap-5" data-tv-library-scroll={tvShell ? '1' : undefined}>
            {loading && tab === 'home' && !homeHubs.length ? (
                <div className="flex w-full flex-col gap-6 py-2">
                    <PlayerHomeRowSkeleton />
                    <PlayerHomeRowSkeleton />
                    <PlayerHomeRowSkeleton />
                </div>
            ) : loading && tab === 'collections' && !collections.length && !tvShell ? (
                <PosterGridSkeleton
                    className={upgraderPosterGridClass(gridDensity)}
                    style={browseGridStyle}
                />
            ) : loading && tab === 'studios' && !studioNetworks.length && !studioStudios.length ? (
                tvShell ? (
                    <PlayerStudioTilesSkeleton />
                ) : (
                    <div className="flex flex-col gap-8">
                        <div className="flex gap-3 overflow-hidden">
                            {Array.from({ length: 5 }).map((_, i) => (
                                <div key={`net-skel-${i}`} className="h-52 w-36 flex-shrink-0 animate-pulse rounded-xl bg-white/5" />
                            ))}
                        </div>
                        <div className="flex gap-3 overflow-hidden">
                            {Array.from({ length: 4 }).map((_, i) => (
                                <div key={`stu-skel-${i}`} className="h-28 w-52 flex-shrink-0 animate-pulse rounded-xl bg-white/5" />
                            ))}
                        </div>
                    </div>
                )
            ) : error && tab !== 'browse' ? (
                tvShell ? (
                    <PlayerTvStatusPanel
                        title={error}
                        onRetry={() => {
                            setError(null);
                            if (tab === 'collections') void loadCollections();
                            else if (tab === 'studios') void loadStudios();
                            else if (tab === 'home') void loadHome();
                            else void loadBrowse(0, false);
                        }}
                        onBack={onBack}
                    />
                ) : (
                    <div className={discoveryTheme.emptyState}>
                        <p className={discoveryTheme.emptyTitle}>{error}</p>
                    </div>
                )
            ) : tab === 'home' ? (
                homeHubs.length ? (
                    <div className="tv-poster-rows player-home-rows flex flex-col gap-6">
                        {homeHubs.map((hub) => {
                            const isCw = isContinueWatchingHub(hub);
                            const hero = Boolean(hub.heroRow);
                            const recent = isRecentHub(hub);
                            return (
                            <PlayerRail
                                key={hub.identifier || hub.title}
                                title={hub.title}
                                rowId={`lib:${hub.identifier || hub.title}`}
                                items={isCw
                                    ? layoutContinueWatching(hub.items)
                                    : (hero ? hub.items.map(heroRowCardItem) : hub.items)}
                                density={recommendedPosterDensity}
                                onOpenItem={onOpenItem}
                                onPlay={onPlay}
                                onToggleWatched={toggleWatched}
                                showProgress={isCw}
                                showRemoveFromContinueWatching={isCw}
                                aspect={musicLibrary
                                    || classifyPlayerHomeHub(hub) === 'artist'
                                    || (hub.items?.length
                                        ? hub.items.every((row) => isMusicPlayerItem(row))
                                        : false)
                                    ? 'square'
                                    : (isCw
                                        ? continueWatchingAspect
                                        : (hero ? '16/9' : (recent ? '2/3' : undefined)))}
                                onViewAll={(hub.collectionRatingKey || hub.playlistRatingKey || hub.hubKey) && onOpenHub
                                    ? () => onOpenHub(hub)
                                    : undefined}
                                viewAllLabel={t('common.viewAll')}
                                {...menuProps}
                            />
                            );
                        })}
                    </div>
                ) : (
                    <div className={discoveryTheme.emptyState}>
                        <p className={discoveryTheme.emptyTitle}>{t('mediaPlayerPage.emptyLibrary')}</p>
                    </div>
                )
            ) : tab === 'collections' ? (
                collections.length ? (
                    <div
                        className={upgraderPosterGridClass(gridDensity)}
                        style={browseGridStyle}
                        data-tv-browse-grid={tvShell ? '1' : undefined}
                        data-tv-rail={tvShell ? '1' : undefined}
                        data-tv-poster-rail={tvShell ? '1' : undefined}
                    >
                        {collections.map((item, index) => (
                            <PlayerPosterCard
                                key={item.ratingKey}
                                item={item}
                                browseIndex={tvShell ? index : undefined}
                                aspect={musicLibrary ? 'square' : undefined}
                                imagePriority={index < 12}
                                onOpenItem={() => onOpenCollection(sectionKey, item)}
                            />
                        ))}
                    </div>
                ) : (
                    <div className={discoveryTheme.emptyState}>
                        <p className={discoveryTheme.emptyTitle}>{t('mediaPlayerPage.emptyCollections')}</p>
                    </div>
                )
            ) : tab === 'studios' && tvShell && (studioNetworks.length || studioStudios.length) ? (
                <div className="player-library-studios flex flex-col gap-12 pb-10">
                    <PlayerStudioTiles
                        title={t('mediaPlayerPage.browseByNetwork')}
                        cards={studioNetworks}
                        keyPrefix="studio-network"
                        onOpen={(card) => onOpenStudio?.({
                            key: card.key,
                            name: card.title,
                            sectionKey,
                            mediaType: card.facet === 'studio' ? 'movie' : 'show',
                            alts: card.alts,
                        })}
                    />
                    <PlayerStudioTiles
                        title={t('mediaPlayerPage.browseByStudio')}
                        cards={studioStudios}
                        keyPrefix="studio-studio"
                        onOpen={(card) => onOpenStudio?.({
                            key: card.key,
                            name: card.title,
                            sectionKey,
                            mediaType: 'movie',
                            alts: card.alts,
                        })}
                    />
                </div>
            ) : tab === 'studios' ? (
                (studioNetworks.length || studioStudios.length) ? (
                    <div className="player-library-studios tv-poster-rows player-home-rows flex flex-col gap-12 pb-10">
                        {studioNetworks.length ? (
                            <div
                                data-tv-row="1"
                                data-tv-row-id="lib:networks"
                                className="flex min-w-0 max-w-full flex-col gap-3"
                            >
                                <DiscoverSectionHeader title={t('mediaPlayerPage.browseByNetwork')} />
                                <Carousel posterRow flush>
                                    {studioNetworks.map((card, index) => {
                                        const artUrl = playerCardImageUrl(card.thumb || card.art, '2/3');
                                        return (
                                            <div
                                                key={`net-${card.key}-${card.title}`}
                                                className="player-studio-network-card relative z-0 w-[10.5rem] flex-shrink-0 snap-start sm:w-[12rem]"
                                            >
                                                <TvButton
                                                    type="button"
                                                    data-tv-item={tvShell ? '1' : undefined}
                                                    data-tv-key={tvShell ? `studio-network-${card.key}` : undefined}
                                                    aria-label={card.title}
                                                    onClick={() => onOpenStudio?.({
                                                        key: card.key,
                                                        name: card.title,
                                                        sectionKey,
                                                        mediaType: 'show',
                                                    })}
                                                    className="group flex w-full flex-col overflow-hidden rounded-[1.15rem] bg-[#141414] text-left shadow-[0_10px_28px_rgba(0,0,0,0.55)] transition focus:outline-none focus-visible:ring-2 focus-visible:ring-plex"
                                                >
                                                    {/* Vision: art plane on top, hard-cut dark logo strip — no wash/fade. */}
                                                    <div className="aspect-[4/5] w-full overflow-hidden bg-[#0c0c0c]">
                                                        {artUrl ? (
                                                            <img
                                                                src={artUrl}
                                                                alt=""
                                                                loading={index < 8 ? 'eager' : 'lazy'}
                                                                className="h-full w-full object-cover"
                                                            />
                                                        ) : (
                                                            <div
                                                                className="h-full w-full"
                                                                style={{ background: studioBrowsePlateBackground(card.title) }}
                                                            />
                                                        )}
                                                    </div>
                                                    <div className="flex h-[4.25rem] items-center justify-center bg-[#1a1a1a] px-4 sm:h-[4.6rem]">
                                                        {card.logoPath ? (
                                                            <DiscoveryLogo
                                                                logoPath={card.logoPath}
                                                                alt={card.title}
                                                                width={300}
                                                                tone="light"
                                                                loading={index < 8 ? 'eager' : 'lazy'}
                                                                className="max-h-[2.35rem] max-w-[88%] object-contain sm:max-h-[2.6rem]"
                                                            />
                                                        ) : (
                                                            <span className="line-clamp-2 text-center text-xs font-bold tracking-wide text-white">
                                                                {card.title}
                                                            </span>
                                                        )}
                                                    </div>
                                                </TvButton>
                                            </div>
                                        );
                                    })}
                                </Carousel>
                            </div>
                        ) : null}
                        {studioStudios.length ? (
                            <div
                                data-tv-row="1"
                                data-tv-row-id="lib:studios"
                                className="flex min-w-0 max-w-full flex-col gap-2"
                            >
                                <div className="flex flex-col gap-1">
                                    <DiscoverSectionHeader title={t('mediaPlayerPage.browseByStudio')} />
                                    <p className="player-studio-browse-subtitle pl-5 text-sm font-medium text-white/45">
                                        {t('mediaPlayerPage.browseByStudioSubtitle')}
                                    </p>
                                </div>
                                <Carousel posterRow flush>
                                    {studioStudios.map((card, index) => (
                                        <div
                                            key={`stu-${card.key}-${card.title}`}
                                            className="player-studio-plate-card relative z-0 w-[17.5rem] flex-shrink-0 snap-start sm:w-[20rem]"
                                        >
                                            <TvButton
                                                type="button"
                                                data-tv-item={tvShell ? '1' : undefined}
                                                data-tv-key={tvShell ? `studio-studio-${card.key}` : undefined}
                                                aria-label={card.title}
                                                onClick={() => onOpenStudio?.({
                                                    key: card.key,
                                                    name: card.title,
                                                    sectionKey,
                                                    mediaType: 'movie',
                                                })}
                                                className="group relative flex h-[9.75rem] w-full items-center justify-center overflow-hidden rounded-[1.15rem] px-6 shadow-[0_10px_28px_rgba(0,0,0,0.5)] transition focus:outline-none focus-visible:ring-2 focus-visible:ring-plex sm:h-[10.75rem]"
                                                style={{ background: studioBrowsePlateBackground(card.title) }}
                                            >
                                                {card.logoPath ? (
                                                    <DiscoveryLogo
                                                        logoPath={card.logoPath}
                                                        alt={card.title}
                                                        width={780}
                                                        tone="light"
                                                        loading={index < 8 ? 'eager' : 'lazy'}
                                                        className="relative z-10 max-h-[68%] max-w-[78%] object-contain drop-shadow-[0_6px_20px_rgba(0,0,0,0.4)]"
                                                    />
                                                ) : (
                                                    <span className="relative z-10 line-clamp-2 text-center text-lg font-bold tracking-wide text-white">
                                                        {card.title}
                                                    </span>
                                                )}
                                            </TvButton>
                                        </div>
                                    ))}
                                </Carousel>
                            </div>
                        ) : null}
                    </div>
                ) : (
                    <div className={discoveryTheme.emptyState}>
                        <p className={discoveryTheme.emptyTitle}>{t('mediaPlayerPage.emptyStudios')}</p>
                    </div>
                )
            ) : (
                <div data-tv-browse-layout="1">
                    {sort === 'titleSort' ? (
                        <div data-tv-alpha-track="1">
                            <div
                                data-tv-alpha="1"
                                role="listbox"
                                aria-label={t('mediaPlayerPage.alphaJump')}
                                {...alphaScrub}
                            >
                                <TvButton
                                    type="button"
                                    role="option"
                                    aria-selected={!letter}
                                    data-tv-item={tvShell ? '1' : undefined}
                                    data-tv-alpha-btn={tvShell ? '1' : undefined}
                                    data-alpha-key="__all"
                                    data-tv-key={tvShell ? 'alpha-all' : undefined}
                                    onClick={() => setLetter('')}
                                >
                                    {t('mediaPlayerPage.alphaAll')}
                                </TvButton>
                                {alphaLetters.map((row) => {
                                    const current = row.title.toUpperCase() === markedLetter || (!!letter && row.key === letter);
                                    return (
                                        <TvButton
                                            key={row.key}
                                            type="button"
                                            role="option"
                                            aria-selected={letter === row.key}
                                            aria-current={current ? 'true' : undefined}
                                            data-tv-item={tvShell ? '1' : undefined}
                                            data-tv-alpha-btn={tvShell ? '1' : undefined}
                                            data-alpha-key={row.key}
                                            data-tv-key={tvShell ? `alpha-${row.key}` : undefined}
                                            onClick={() => setLetter(letter === row.key ? '' : row.key)}
                                        >
                                            {row.title}
                                        </TvButton>
                                    );
                                })}
                            </div>
                        </div>
                    ) : null}
                    <div data-tv-browse-main="1">
                        {loading ? (
                            <PosterGridSkeleton
                                className={upgraderPosterGridClass(gridDensity)}
                                style={browseGridStyle}
                                aspect={musicLibrary ? 'square' : '2/3'}
                                {...(tvShell ? { count: browseCols * 3, variant: 'home' as const } : {})}
                            />
                        ) : error ? (
                            tvShell ? (
                                <PlayerTvStatusPanel
                                    title={error}
                                    onRetry={() => {
                                        setError(null);
                                        void loadBrowse(0, false);
                                    }}
                                    onBack={onBack}
                                />
                            ) : (
                                <div className={discoveryTheme.emptyState}>
                                    <p className={discoveryTheme.emptyTitle}>{error}</p>
                                </div>
                            )
                        ) : !items.length ? (
                            <div className={discoveryTheme.emptyState}>
                                <p className={discoveryTheme.emptyTitle}>{t('mediaPlayerPage.emptyLibrary')}</p>
                            </div>
                        ) : (
                            <>
                                <div
                                    className={upgraderPosterGridClass(gridDensity)}
                                    style={browseGridStyle}
                                    data-tv-browse-grid="1"
                                    data-browse-abs-start={browseAbsStart}
                                    data-tv-rail={tvShell ? '1' : undefined}
                                >
                                    {/* Native paging has the grid: the page keeps only the first rows, enough to measure the layout and to land the remote on a first poster. */}
                                    {(nativePager ? items.slice(0, musicLibrary ? Math.max(24, browseCols * 3) : Math.max(8, browseCols)) : items).map((item, index) => {
                                        const eagerCount = Math.max(1, browseCols * 2);
                                        return (
                                            <PlayerPosterCard
                                                key={item.ratingKey}
                                                item={item}
                                                browseIndex={index}
                                                captionNote={sortCaptionNote(sort, item, t) || undefined}
                                                aspect={musicLibrary ? 'square' : undefined}
                                                imagePriority={index < eagerCount}
                                                loading={index < eagerCount ? 'eager' : 'lazy'}
                                                onOpenItem={onOpenItem}
                                                onPlay={onPlay}
                                                onToggleWatched={toggleWatched}
                                                {...menuProps}
                                            />
                                        );
                                    })}
                                </div>
                                {browseHasMore ? (
                                    <div ref={browseSentinelRef} className="flex min-h-16 w-full items-center justify-center py-4">
                                        {loadingMore ? (
                                            <p className="text-sm font-bold text-muted">{t('common.loadingMore')}</p>
                                        ) : null}
                                    </div>
                                ) : null}
                            </>
                        )}
                    </div>
                </div>
            )}
            </div>
        </div>
    );
};
