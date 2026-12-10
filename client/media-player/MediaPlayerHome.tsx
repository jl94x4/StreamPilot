import { nativeNavOpenFrom, nativeScreenOn, warmKotlinWatchlist } from '../plex-client/nativePlexClient';
import React, { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { buildNativeHomePayload, nativeCardImage } from './nativeHomePayload';
import { PERF_FLAGS_EVENT, readPerfFlags } from './PlayerPerfOverlay';
import { isNativePhoneHomeSupported, nativePhoneHomeHide, nativePhoneHomeShow, onNativePhoneHomeOpen } from '../plex-client/nativePhoneHome';
import { openNativePlayer } from '../plex-client/nativePlayer';
import { nativeHomeOwner, nativeDetailsHandOverToHome, nativeHomeSetBlocked, nativeHomeSetShift, isNativeHomeSupported, nativeDetailRailFocus, nativeHomeExitApp, nativeExpectDetails, nativeHomeFocusRows, nativeHomeHide, nativeHomeReleaseFocus, nativeHomeSetSurface, nativeHomeShow, HOME_SURFACE_EVENT, onNativeHomeEvent, setNativeHomeStageClear, nativeBillboardSet, nativeBillboardClear, NATIVE_HOME_FOCUS_EVENT, type NativeHomeEventData } from '../plex-client/nativeHome';
import { Check, Film, Music, Search, Tv, Users } from 'lucide-react';
import {
    DiscoverGridSizeSelect,
    PlayerHomeHeroSkeleton,
    PlayerHomeSkeleton,
    PlayerTvHomeStageSkeleton,
    DiscoverSectionHeader,
    discoveryTheme,
    useDiscoverGridSize,
    useDiscoverI18n,
    homeRailPosterDensity,
    upgraderLandscapeGridStyle,
    upgraderPosterGridClass,
    upgraderPosterGridStyle,
} from './host';
import { resolveLanImages } from './lanImage';
import { PLAYER_WATCHLIST_EVENT, sameWatchlistEntry, type PlayerWatchlistChange, beginHomeRowPriority, endHomeRowPriority, fetchLiveTvOnNow, fetchMediaPlayerHome, fetchMediaPlayerHomeFull, fetchMediaPlayerHomeHero, fetchMediaPlayerHomeHeroRefresh, fetchMediaPlayerHomeTrailerStream, fetchMediaPlayerHomeTrailers, fetchMediaPlayerItem, fetchMediaPlayerLibrary, fetchMediaPlayerWatchlist, prefetchMediaPlayerItem, recordPopularSearch, searchMediaPlayer, setMediaPlayerWatched } from './api';
import { whenRemoteQuiet } from '../shared/remoteActivity';
import { isPhoneUi, isPlexDirectMode } from '../plex-client/config';
import { PlayerPullToRefresh } from './PlayerPullToRefresh';
import {
    forgetHomePosterFocus,
    peekRememberedTvFocusKey,
    pinTvRailItemToSlot,
    rememberTvFocusKey,
    visibleHomeStage,
    openTvSideNav,
    restoreTvFocusWhenReady,
} from '../plex-client/useTvRemote';
import { PLAYER_APP_BASE, PLAYER_HOME_LIVE_EVENT, PLAYER_SCROLL_ID, PLAYER_TV_HOME_READY_EVENT } from './paths';
import { MediaPlayerHomeHero, type HomeHeroSlide } from './MediaPlayerHomeHero';
import { PlayerPosterCard, phoneCaptionLines } from './PlayerPosterCard';
import { PlayerItemMenu, type PlayerItemMenuHandle } from './PlayerItemMenu';
import { PlayerRail, PlayerTvRowStack } from './PlayerRail';
import { viewMoreShelfFromHub, type ViewMoreShelfSource } from './PlayerViewMoreCard';
import {
    applyHomeRowOrder,
    applyLibraryNavOrder,
    applyLibraryNavOrderToHubs,
    classifyPlayerHomeHub,
    continueWatchingRailAspect,
    PLAYER_SCREENSAVER_SOURCE_LABEL_KEYS,
    PLAYER_SETTINGS_DRAFT_EVENT,
    PLAYER_SETTINGS_EVENT,
    stabilizeContinueWatchingOrder,
} from './playerSettings';
import {
    consumePlayerSearchFocus,
    consumePlayerSearchQuery,
    isHeroSlidesCacheFresh,
    isPlayerHomeCacheFresh,
    mergePlayerHomePayloads,
    PLAYER_HOME_RESET_EVENT,
    PLAYER_SEARCH_CLEAR_EVENT,
    PLAYER_SEARCH_INPUT_ID,
    PLAYER_METADATA_REFRESHED_EVENT,
    PLAYER_SEARCH_OPEN_EVENT,
    PLAYER_VOICE_RESULT_EVENT,
    readRecentSearches,
    rememberRecentSearch,
    clearRecentSearches,
    readSearchOpened,
    rememberSearchOpened,
    coalescePlayerHomeWithCache,
    withFreshContinueWatching,
    withSettledContinueWatching,
    playerHomeHasContentHubs,
    playerHomeHasRows,
    playerHomeNeedsFull,
    readHeroSlidesCache,
    readLongPressHintSeen,
    readPlayerHomeCache,
    readPlayerItemCache,
    readPlayerLibrariesCache,
    usePlayerNetworkStatus,
    writeHeroSlidesCache,
    writeLongPressHintSeen,
    writePlayerHomeCache,
    invalidatePlayerHomeCache,
} from './playerMemory';
import { PlayerTvStatusPanel } from './PlayerTvStatusPanel';
import { CommonSenseMediaIcon } from './CommonSenseMediaIcon';
import { PlayerClearLogo } from './PlayerClearLogo';
import { PlayerServiceBrandMark, useServiceBrandPick } from './PlayerServiceBrandMark';
import { discoveryLogoUrl } from '../discovery/discoveryLogoUtils';
import { PlayerTvScreensaver } from './PlayerTvScreensaver';
import { NativeSearchBridge } from './NativeSearchBridge';
import { NativePhoneSearchField, PHONE_SEARCH_FOCUS_EVENT } from './NativePhoneSearchField';
import { NativeDetailRail, redrawNativeDetailRails, type DetailRailItem } from './NativeDetailRail';
import { nativeAbsoluteUrl } from './nativeHomePayload';
import { PlayerTvSearch, PlayerTvSearchHistory, PlayerTvSearchNotice, TV_SEARCH_FIRST_KEY } from './PlayerTvSearch';
import { itemHasBillboardBrandMeta } from './studioLogo.js';
import { applyRememberedProgress, newSeasonInfo, premiereLineText, plexImageUrl, asRecentlyAddedPlayerItem, rememberBillboardBackdrop, formatPlayerDate, formatPlayerDuration, isFuturePlayerDate, heroRowCardItem, hideWatchedPlayerItems, isMusicPlayerItem, isPlayerBackdropReady, isWeakTvDevice, shouldOfferResume, keepContinueWatchingPoster, mapContinueWatchingItemsForLayout, pickRicherSummary, pinTvNeighborBackdrops, playerItemBackdropUrl, plexBackdropUrl, plexLogoUrl, PLAYER_PROGRESS_EVENT, prefetchContinueWatchingImages, prefetchHomeRowPosters, primeNearbyTvBillboard, replaceFamilyContinueSlot, restoreContinueSlot, shufflePlayerItems, continueWatchingRowFocused, stampFamilyLastViewed, warmPlayerBackdrop, watchTargetTouches, withShowPoster } from './playerUtils';
import { usePlayerSettings } from './usePlayerSettings';
import { ratingPills } from './ratingPills';
import { peekSurfaceColor, sampleBackdropSurfaceColor } from '../shared/imageFocalPoint';
import { TV_FLOOR_RGB, tvTintSurfaceRgb } from './tvSurface';
import { homeHubHiddenByPicks, homeLibraryShown } from './homeLibraries';
import type { PlayerHome, PlayerItem, PlayerLibraryHub, PlayerPlayOptions, PlayerSection } from './types';
import { TvButton } from '../shared/TvButton';

type Props = {
    active?: boolean;
    onOpenItem: (item: PlayerItem) => void;
    onPlay: (item: PlayerItem, opts?: PlayerPlayOptions) => void;
    onOpenLibrary?: (section: PlayerSection) => void;
    onOpenHub?: (hub: PlayerLibraryHub) => void;
    onOpenWatchlist?: () => void;
    onOpenLiveTv?: () => void;
    onPlayNext?: (item: PlayerItem) => void;
    onToast?: (message: string, type?: 'success' | 'error' | 'info') => void;
    isAdmin?: boolean;
    playlistsEnabled?: boolean;
};

/** The poster the native Home rows last reported focused: the billboard follows it, even across a remount. */
let lastNativeHomeFocusKey = '';

/** tvSpotExtra key: rating keys are only unique per Plex server. */
const spotExtraKey = (serverId: string | null | undefined, ratingKey: string) => (
    serverId ? `${serverId}|${ratingKey}` : ratingKey
);

const libraryChipIcon = (type: string) => {
    if (type === 'show') return Tv;
    if (type === 'artist') return Music;
    return Film;
};

const isContinueWatchingHub = (hub: PlayerLibraryHub) => (
    /continue\s*watch|ondeck|on[.\s_-]?deck|in[.\s_-]?progress/i.test(`${hub.identifier || ''} ${hub.title || ''}`)
);

const isPlaylistHub = (hub: PlayerLibraryHub) => (
    Boolean(hub.playlistRatingKey) || /playlist/i.test(`${hub.identifier || ''} ${hub.title || ''}`)
);

const isBecauseYouWatchedHub = (hub: PlayerLibraryHub) => (
    /^because:/.test(String(hub.identifier || ''))
    || /because\s+you\s+watched/i.test(`${hub.identifier || ''} ${hub.title || ''}`)
);

/**
 * Random-order rows (Plex hubs sorted randomly) arrive freshly shuffled on every Home refresh:
 * live updates, the full pass after the fast one, retries. Showing each one made posters jump
 * around while you looked. Keep each row's order and only reshuffle when Home is opened again
 * or pulled to refresh; titles that join later go on the end.
 */
const randomRowOrders = new Map<string, string[]>();
let reshuffleRandomRows = true;

const allowRandomRowReshuffle = () => {
    reshuffleRandomRows = true;
};

// Only the Home button (and a fresh start / pull to refresh) reshuffles: Back from a title keeps Home exactly as it
// was, so the poster you opened is still where you left it.
if (typeof window !== 'undefined') window.addEventListener(PLAYER_HOME_RESET_EVENT, allowRandomRowReshuffle);

/** The 'Because you watched' rows last shown: their seeds are random, so a refresh would swap whole rows. */
let frozenBecauseHubs: PlayerLibraryHub[] = [];

const randomRowItemKey = (item: PlayerItem) => String(item?.ratingKey || item?.title || '');

const stableRandomRows = (next: PlayerHome | null): PlayerHome | null => {
    if (!next?.hubs?.length) return next;
    const reshuffle = reshuffleRandomRows;
    let touched = false;
    let source = next.hubs;
    // 'Because you watched' rows: keep the ones already shown (same rows, same places) until Home is reshuffled.
    if (reshuffle || !frozenBecauseHubs.length) {
        const shown = source.filter(isBecauseYouWatchedHub);
        if (shown.length) frozenBecauseHubs = shown;
    } else {
        let at = 0;
        const swapped = source.map((hub) => (isBecauseYouWatchedHub(hub) && at < frozenBecauseHubs.length ? frozenBecauseHubs[at++] : hub));
        if (at < frozenBecauseHubs.length) swapped.push(...frozenBecauseHubs.slice(at));
        source = swapped;
        touched = true;
    }
    const hubs = source.map((hub) => {
        if (!hub.randomOrder || !hub.items?.length) return hub;
        const id = String(hub.identifier || hub.title || '').trim().toLowerCase();
        const kept = randomRowOrders.get(id);
        let items = hub.items;
        if (reshuffle || !kept) {
            items = shufflePlayerItems(items);
        } else {
            const rank = new Map(kept.map((key, index) => [key, index]));
            items = items
                .map((item, index) => ({ item, index, at: rank.get(randomRowItemKey(item)) }))
                .sort((a, b) => (a.at ?? kept.length + a.index) - (b.at ?? kept.length + b.index))
                .map((row) => row.item);
        }
        randomRowOrders.set(id, items.map(randomRowItemKey));
        touched = true;
        return { ...hub, items };
    });
    if (touched) reshuffleRandomRows = false;
    return touched ? { ...next, hubs } : next;
};

const TV_HOME_ROW_EVENT = 'smp-tv-home-row';
/** Menus and dialogs that own the remote while open: the native rows must not take the keys back. */
const TV_OVERLAY_OPEN = '[data-tv-item-menu="1"], [data-tv-select-menu="1"], [data-tv-resume-dialog="1"], [data-tv-season-watch-dialog="1"], [data-tv-still-watching-dialog="1"], [data-tv-whats-new="1"], [data-tv-home-switch="1"], [data-tv-library-manager="1"], [data-tv-version-dialog="1"], [data-tv-track-dialog="1"], [data-tv-settings-dialog="1"], [role="dialog"]';
/** Fastest row change while Up/Down is held (~6–7 rows a second). */
const TV_ROW_REPEAT_MS = 150;

type TvHomeRow = {
    id: string;
    title: string;
    items: PlayerItem[];
    aspect: '2/3' | '16/9' | 'square';
    showProgress?: boolean;
    showRemoveFromContinueWatching?: boolean;
    onViewAll?: () => void;
    viewMoreShelf?: ViewMoreShelfSource | null;
    /** Native phone Home: a title and a line under each card. */
    caption?: (item: PlayerItem) => { title: string; sub: string };
};

const posterButtonFromTarget = (target: EventTarget | null) => {
    const el = target as HTMLElement | null;
    return (el?.closest?.('[data-tv-poster-btn="1"]') as HTMLElement | null) || null;
};

const backdropFromFocusTarget = (target: EventTarget | null) => {
    const btn = posterButtonFromTarget(target);
    if (!btn) return '';
    return btn.closest('[data-tv-backdrop]')?.getAttribute('data-tv-backdrop') || '';
};

const itemKeyFromFocusTarget = (target: EventTarget | null) => {
    const btn = posterButtonFromTarget(target);
    const key = String(btn?.getAttribute('data-tv-key') || '').trim();
    if (!key || key.startsWith('view-more:')) return '';
    return key;
};

/** Paint the billboard fade colour straight onto the still, so a colour change never re-renders Home. */
const paintHomeSurface = (rgb: string) => {
    window.dispatchEvent(new CustomEvent(HOME_SURFACE_EVENT, { detail: rgb }));
    const still = document.querySelector<HTMLElement>('.player-home-stage .player-home-focus-still');
    if (!still) return;
    const [r, g, b] = rgb.split(/\s+/);
    still.style.setProperty('--tv-home-r', r);
    still.style.setProperty('--tv-home-g', g);
    still.style.setProperty('--tv-home-b', b);
};

/** Focus moves closer together than this count as holding the button. */
const BILLBOARD_HOLD_MS = 240;
/**
 * Moving to another row: the billboard (backdrop cross-fade, fade colour, title) waits for the
 * row's slide-in to finish, so the TV's GPU is not doing every full-screen change at once.
 */
const BILLBOARD_ROW_CHANGE_MS = 230;
/** Fire TV sticks: how long a single tap rests before the billboard picture swaps. */
const BILLBOARD_WEAK_TAP_MS = 160;
/** Fire TV sticks: how long focus rests on a title before its details are fetched for the billboard. */
const BILLBOARD_WEAK_DETAIL_MS = 380;
/** Settle time before sampling a new backdrop's colour: past remote repeat, short enough to keep up. */
const BILLBOARD_TINT_SAMPLE_MS = 120;

const HomeFocusStill: React.FC<{
    enabled: boolean;
    seed?: string;
    onFocusKey?: (key: string) => void;
}> = ({ enabled, seed = '', onFocusKey }) => {
    const [front, setFront] = useState(seed);
    const [back, setBack] = useState('');
    const [frontOn, setFrontOn] = useState(true);
    const frontOnRef = useRef(true);
    const currentRef = useRef(seed);
    const pendingRef = useRef('');

    const show = useCallback((next: string) => {
        if (!next || next === currentRef.current || next === pendingRef.current) return;
        pendingRef.current = next;
        const commit = () => {
            if (pendingRef.current !== next) return;
            if (frontOnRef.current) {
                setBack(next);
                frontOnRef.current = false;
                setFrontOn(false);
            } else {
                setFront(next);
                frontOnRef.current = true;
                setFrontOn(true);
            }
            currentRef.current = next;
        };
        if (isPlayerBackdropReady(next)) {
            commit();
            return;
        }
        const img = new Image();
        img.src = next;
        // decode() finishes off the main thread, so the swap frame does not decode a full image.
        if (typeof img.decode === 'function') img.decode().then(commit, commit);
        else img.onload = commit;
    }, []);

    const showTimerRef = useRef(0);
    const keyTimerRef = useRef(0);
    const primeTimerRef = useRef(0);
    const lastMoveRef = useRef(0);
    /**
     * Plex-style: a single press updates the billboard at once; while the remote repeats
     * (moves closer than BILLBOARD_HOLD_MS) it waits until you stop, so holding a button
     * never queues up artwork swaps, re-renders and fetches behind the focus ring.
     */
    const lastRowRef = useRef('');
    const settleDelay = (target?: EventTarget | null) => {
        const now = performance.now();
        const holding = now - lastMoveRef.current < BILLBOARD_HOLD_MS;
        lastMoveRef.current = now;
        const row = (target as HTMLElement | null)?.closest?.('[data-tv-row-id]')?.getAttribute('data-tv-row-id') || '';
        const rowChanged = Boolean(row && lastRowRef.current && row !== lastRowRef.current);
        if (row) lastRowRef.current = row;
        if (holding) return BILLBOARD_HOLD_MS;
        if (rowChanged) return BILLBOARD_ROW_CHANGE_MS;
        // Fire TV sticks: even a single tap waits a beat, so a run of taps does one picture decode
        // when you stop instead of one per tap (each is 100+ ms of work that stalls the screen).
        return isWeakTvDevice() ? BILLBOARD_WEAK_TAP_MS : 0;
    };
    const showSoon = useCallback((next: string, delay: number) => {
        window.clearTimeout(showTimerRef.current);
        if (!next) return;
        showTimerRef.current = window.setTimeout(() => show(next), delay);
    }, [show]);
    const keySoon = useCallback((key: string, delay: number) => {
        window.clearTimeout(keyTimerRef.current);
        if (!key) return;
        // The focus ring always moves immediately; only the billboard waits.
        keyTimerRef.current = window.setTimeout(() => onFocusKey?.(key), delay);
    }, [onFocusKey]);

    useEffect(() => () => {
        window.clearTimeout(showTimerRef.current);
        window.clearTimeout(keyTimerRef.current);
        window.clearTimeout(primeTimerRef.current);
    }, []);

    useEffect(() => {
        if (enabled && seed) show(seed);
    }, [enabled, seed, show]);

    useEffect(() => {
        if (!enabled) return undefined;
        const onFocus = (event: FocusEvent) => {
            const target = event.target;
            const delay = settleDelay(target);
            // Neighbour prefetch fetches and decodes: also only once you settle.
            window.clearTimeout(primeTimerRef.current);
            primeTimerRef.current = window.setTimeout(
                () => primeNearbyTvBillboard(target),
                delay,
            );
            const next = backdropFromFocusTarget(target);
            if (next) {
                if (!delay && isPlayerBackdropReady(next)) show(next);
                else showSoon(next, delay || 70);
            }
            const key = itemKeyFromFocusTarget(target);
            if (key) keySoon(key, delay);
        };
        document.addEventListener('focusin', onFocus, true);
        const focused = document.activeElement;
        const fromFocus = backdropFromFocusTarget(focused);
        if (fromFocus) show(fromFocus);
        const fromKey = itemKeyFromFocusTarget(focused);
        if (fromKey) keySoon(fromKey, 0);
        return () => document.removeEventListener('focusin', onFocus, true);
    }, [enabled, keySoon, onFocusKey, show, showSoon]);

    const flatRef = useRef<HTMLDivElement | null>(null);
    const flat = isWeakTvDevice();
    useEffect(() => {
        // The flat still lifts its picture 10% of its own height (what translateY(-10%) did to the <img>).
        const node = flatRef.current;
        if (!enabled || !flat || !node) return undefined;
        // Once per mount / resize: reading clientHeight forces a layout, so never on every render.
        const lift = () => node.style.setProperty('--still-lift', `${-0.1 * node.clientHeight}px`);
        lift();
        window.addEventListener('resize', lift);
        return () => window.removeEventListener('resize', lift);
    }, [enabled, flat, Boolean(front || back)]); // eslint-disable-line react-hooks/exhaustive-deps

    if (!enabled) return null;
    const visible = frontOn ? front : back;
    if (!visible && !front && !back) return null;
    if (flat) {
        // Fire TV sticks: the picture and its dark overlay are ONE element (two backgrounds), not an
        // <img> plus a separate full-screen overlay layer. Measured on a Fire TV 4K Max: one full-screen
        // layer less to draw every frame cut dropped frames by about a third.
        return (
            <div
                ref={flatRef}
                className="player-home-focus-still is-flat"
                aria-hidden
                style={visible ? { backgroundImage: `var(--tv-flat-scrim), url("${visible}")` } : undefined}
            />
        );
    }
    return (
        <div className="player-home-focus-still" aria-hidden>
            {back ? (
                <img
                    src={back}
                    alt=""
                    className={frontOn ? 'is-behind' : 'is-front'}
                />
            ) : null}
            {front ? (
                <img
                    src={front}
                    alt=""
                    className={frontOn ? 'is-front' : 'is-behind'}
                />
            ) : null}
        </div>
    );
};

const HomeSpotBody: React.FC<{ item: PlayerItem }> = ({ item }) => {
    const [logoFailed, setLogoFailed] = useState(false);
    const logoKey = String(item.ratingKey || item.logo || '');
    useEffect(() => {
        setLogoFailed(false);
    }, [logoKey]);
    const title = item.type === 'episode' ? (item.showTitle || item.title) : item.title;
    const logoUrl = plexLogoUrl(item.logo);
    const showLogo = Boolean(logoUrl) && !logoFailed;
    const tagline = String(item.tagline || '').trim();
    const summary = String(item.summary || '').trim();
    const season = Number(item.parentIndex);
    const episode = Number(item.index);
    const epCode = item.type === 'episode' && season > 0 && episode > 0 ? `S${season} E${episode}` : '';
    const episodeTitle = item.type === 'episode'
        ? String(
            item.episodeTitle
            || (item.showTitle && item.title && item.title !== item.showTitle ? item.title : '')
            || '',
        ).trim()
        : '';
    const epLine = [epCode, episodeTitle].filter(Boolean).join(' · ');
    const { t } = useDiscoverI18n();
    const dateText = formatPlayerDate(item.originallyAvailableAt);
    const dateIsFuture = isFuturePlayerDate(item.originallyAvailableAt);
    // Not out yet: "Releasing on November 20, 2026" (and orange).
    const date = dateText && dateIsFuture ? t('mediaPlayerPage.releasingOn', { date: dateText }) : dateText;
    const duration = formatPlayerDuration(item.durationMs);
    const rating = String(item.contentRating || '').trim();
    const year = item.type === 'episode' ? '' : (item.year ? String(item.year) : '');
    // Each its own part, so every one gets a separator (S17 E4 · Title · Date · 48m · TV-14).
    const meta = [epCode, episodeTitle, date || year, duration, rating].filter(Boolean);
    const csm = item.commonSenseMedia;
    const csmLabel = String(csm?.ageLabel || '').trim();
    const csmTitle = csm?.oneLiner
        || (csmLabel
            ? `Common Sense Media${csm?.stars != null ? ` · ${csm.stars}/5` : ''}`
            : '');
    const cast = (item.cast || []).slice(0, 4).map((row) => row.name).filter(Boolean).join(', ');
    // Music has no watched state.
    const spotWatched = item.watched === true && !isMusicPlayerItem(item);
    return (
        <>
            <PlayerServiceBrandMark item={item} className="player-home-spot-service-logo" />
            {showLogo ? (
                <>
                    <PlayerClearLogo
                        src={logoUrl}
                        alt={title}
                        className="player-home-spot-logo"
                        trimTop={false}
                        growSmall
                        onError={() => setLogoFailed(true)}
                    />
                    <h2 className="sr-only">{title}</h2>
                </>
            ) : (
                <h2 className="player-home-spot-title">{title}</h2>
            )}
            {/* Episode title lives in meta (SxxExx · Title); keep show tagline only when no episode line. */}
            {!epLine && tagline ? <p className="player-home-spot-tagline">{tagline}</p> : null}
            {spotWatched || meta.length || csmLabel ? (
                <p className="player-home-spot-meta">
                    {spotWatched ? (
                        <span className="player-home-spot-watched">
                            <Check className="h-3.5 w-3.5" strokeWidth={2.5} />
                            Watched
                        </span>
                    ) : null}
                    {meta.map((part, index) => (
                        <React.Fragment key={`${index}:${part}`}>
                            {(index > 0 || spotWatched) ? <span className="player-home-spot-meta-sep" aria-hidden="true">·</span> : null}
                            <span
                            className={part === episodeTitle
                                ? 'player-home-spot-meta-title'
                                : (dateIsFuture && part === date ? 'text-plex' : undefined)}
                        >
                            {part}
                        </span>
                        </React.Fragment>
                    ))}
                    {csmLabel ? (
                        <>
                            {(item.watched || meta.length) ? (
                                <span className="player-home-spot-meta-sep" aria-hidden="true">·</span>
                            ) : null}
                            <span className="player-home-spot-csm" title={csmTitle || undefined}>
                                <CommonSenseMediaIcon />
                                <span>{csmLabel}</span>
                            </span>
                        </>
                    ) : null}
                </p>
            ) : null}
            {summary ? <p className="player-home-spot-summary">{summary}</p> : null}
            {cast ? <p className="player-home-spot-cast">{cast}</p> : null}
        </>
    );
};

/**
 * Native Home: the billboard copy is drawn by NativeBillboardView. This works out the same text the web
 * HomeSpotBody shows and sends it; it renders nothing itself.
 */
const NativeBillboardBridge: React.FC<{ item: PlayerItem | null; rowId: string; rowDir: 'up' | 'down' | null }> = ({ item, rowId, rowDir }) => {
    const { t } = useDiscoverI18n();
    const [billboardSettings] = usePlayerSettings();
    const ratingSources = billboardSettings.ratingSources;
    const pick = useServiceBrandPick(item);
    const rowRef = useRef(rowId);
    const brandPath = pick ? String(pick.preferred.logoPath || '') : '';
    const brandColor = Boolean(pick?.preserveColor);
    const brandStatic = brandPath.startsWith('/static/');
    const brandUrl = brandPath && !brandStatic ? discoveryLogoUrl(brandPath, 300) : '';
    // Bundled marks are SVGs the native side cannot decode: draw one to a small PNG here and send its bytes.
    const [brandBitmap, setBrandBitmap] = useState<{ path: string; data: string }>({ path: '', data: '' });
    useEffect(() => {
        if (!brandStatic) return undefined;
        let cancelled = false;
        const img = new Image();
        img.onload = () => {
            if (cancelled) return;
            try {
                const w = 300;
                const ratio = img.naturalWidth > 0 && img.naturalHeight > 0 ? img.naturalHeight / img.naturalWidth : 0.4;
                const canvas = document.createElement('canvas');
                canvas.width = w;
                canvas.height = Math.max(1, Math.round(w * ratio));
                canvas.getContext('2d')?.drawImage(img, 0, 0, canvas.width, canvas.height);
                setBrandBitmap({ path: brandPath, data: canvas.toDataURL('image/png').split(',')[1] || '' });
            } catch {
                /* no mark */
            }
        };
        img.src = discoveryLogoUrl(brandPath, 300);
        return () => { cancelled = true; };
    }, [brandPath, brandStatic]);
    const brandData = brandStatic && brandBitmap.path === brandPath ? brandBitmap.data : '';
    useEffect(() => {
        if (!item) {
            void nativeBillboardClear();
            return;
        }
        const rowChanged = rowRef.current !== rowId;
        rowRef.current = rowId;
        const title = item.type === 'episode' ? (item.showTitle || item.title) : item.title;
        const season = Number(item.parentIndex);
        const episode = Number(item.index);
        const epCode = item.type === 'episode' && season > 0 && episode > 0 ? `S${season} E${episode}` : '';
        const episodeTitle = item.type === 'episode'
            ? String(item.episodeTitle || (item.showTitle && item.title && item.title !== item.showTitle ? item.title : '') || '').trim()
            : '';
        const dateText = formatPlayerDate(item.originallyAvailableAt);
        const future = isFuturePlayerDate(item.originallyAvailableAt);
        const date = dateText && future ? t('mediaPlayerPage.releasingOn', { date: dateText }) : dateText;
        const year = item.type === 'episode' ? '' : (item.year ? String(item.year) : '');
        const when = date || year;
        const parts: Array<{ t: string; k?: string }> = [];
        if (item.trailer) {
            // A trailer card: Movie / TV show, the year, the release date, then where it can be seen.
            parts.push({ t: t(item.trailer.kind === 'show' ? 'mediaPlayerPage.trailerShow' : 'mediaPlayerPage.trailerMovie') });
            if (year) parts.push({ t: year });
            const rel = formatPlayerDate(item.trailer.releaseDate);
            if (rel) {
                const relFuture = isFuturePlayerDate(item.trailer.releaseDate);
                parts.push({ t: relFuture ? t('mediaPlayerPage.releasingOn', { date: rel }) : rel, k: relFuture ? 'future' : '' });
            }
            if (item.trailer.where === 'streaming' && item.trailer.service) {
                parts.push({ t: t('mediaPlayerPage.trailerOnlyOn', { service: item.trailer.service }) });
            } else if (item.trailer.where === 'theatres') {
                parts.push({ t: t('mediaPlayerPage.trailerInTheatres') });
            }
        } else {
        if (epCode) parts.push({ t: epCode });
        if (episodeTitle) parts.push({ t: episodeTitle, k: 'title' });
        if (when) parts.push({ t: when, k: future && when === date ? 'future' : '' });
        }
        const duration = formatPlayerDuration(item.durationMs);
        if (duration) parts.push({ t: duration });
        const rating = String(item.contentRating || '').trim();
        if (rating) parts.push({ t: rating });
        const payload = {
            key: String(item.ratingKey || ''),
            dir: rowChanged ? (rowDir === 'up' ? 'up' : 'down') : '',
            logo: plexLogoUrl(item.logo) || '',
            title,
            tagline: !(epCode || episodeTitle) ? String(item.tagline || '').trim() : '',
            watched: Boolean(item.watched),
            meta: parts,
            csm: String(item.commonSenseMedia?.ageLabel || '').trim(),
            // The title page's ratings row (Rotten Tomatoes, IMDb, TMDB...), drawn under the date line.
            pills: ratingPills(item, ratingSources),
            summary: String(item.summary || '').trim(),
            cast: [
                (item.directors || []).filter(Boolean).length
                    ? t('mediaPlayerPage.directedByNames', { names: (item.directors || []).filter(Boolean).slice(0, 2).join(', ') })
                    : '',
                (item.cast || []).slice(0, 4).map((row) => row.name).filter(Boolean).join(', '),
            ].filter(Boolean).join('\n'),
            svc: brandUrl,
            svcData: brandData,
            svcColor: brandColor,
        };
        void nativeBillboardSet(JSON.stringify(payload));
    }, [item, rowId, rowDir, t, brandUrl, brandColor, brandData, ratingSources]);
    useEffect(() => () => { void nativeBillboardClear(); }, []);
    return null;
};

type TvHomeBillboardRow = {
    id: string;
    items: PlayerItem[];
};

/**
 * Owns Left/Right focus for the billboard copy and tint. Keeping that state here
 * means a poster move does not re-render the Home row stack.
 */
const TvHomeBillboard: React.FC<{
    enabled: boolean;
    active: boolean;
    row: TvHomeBillboardRow | null;
    rowDir?: 'up' | 'down' | null;
    restoreKey?: string;
    detailsArtworkTint: boolean;
    liteBillboard: boolean;
    /** Native Home draws the copy (NativeBillboardView); the page only works out what it says. */
    nativeBillboard?: boolean;
    onFocusKey: (key: string) => void;
    /** Poster stack stays under the copy column; still sits beside it. */
    stack?: React.ReactNode;
}> = ({
    enabled,
    active,
    row,
    rowDir = null,
    restoreKey = '',
    detailsArtworkTint,
    liteBillboard,
    nativeBillboard = false,
    onFocusKey,
    stack = null,
}) => {
    const [focusKey, setFocusKey] = useState('');
    const [spotExtra, setSpotExtra] = useState<Record<string, PlayerItem>>({});
    const rowId = row?.id || '';

    useEffect(() => {
        if (!row) {
            setFocusKey('');
            return;
        }
        // The native rows may already have reported their poster (Back from a title focuses it before this row
        // mounts): that one wins over the remembered key, which can be stale.
        const inRow = (key: string) => !!key && row.items.some((item) => String(item.ratingKey || '') === key);
        const preferred = inRow(lastNativeHomeFocusKey) ? lastNativeHomeFocusKey : String(restoreKey || '').trim();
        const match = inRow(preferred)
            ? preferred
            : String(row.items[0]?.ratingKey || '').trim();
        setFocusKey(match);
    }, [rowId]); // eslint-disable-line react-hooks/exhaustive-deps -- only reset when the Home row changes

    const noteFocusKey = useCallback((key: string) => {
        const next = String(key || '').trim();
        if (!next) return;
        setFocusKey((prev) => (prev === next ? prev : next));
        onFocusKey(next);
    }, [onFocusKey]);

    // Native Home reports its focused poster; the billboard details follow it.
    useEffect(() => {
        const onNative = (event: Event) => {
            const key = (event as CustomEvent<{ key?: string }>).detail?.key;
            if (key) noteFocusKey(key);
        };
        window.addEventListener(NATIVE_HOME_FOCUS_EVENT, onNative);
        return () => window.removeEventListener(NATIVE_HOME_FOCUS_EVENT, onNative);
    }, [noteFocusKey]);

    const spotMerged = useMemo(() => {
        if (!row) return null;
        const key = focusKey || row.items[0]?.ratingKey || '';
        const base = row.items.find((item) => item.ratingKey === key) || row.items[0] || null;
        const extra = key && base ? spotExtra[spotExtraKey(base.serverId, key)] : (key ? spotExtra[key] : null);
        if (!base) return extra || null;
        if (!extra) return base;
        const episodeBase = base.type === 'episode' || extra.type === 'episode';
        return {
            ...base,
            ...extra,
            thumb: base.thumb || extra.thumb,
            // Keep the billboard on the card's own picture. The focused poster paints art || thumb;
            // taking the fetched details' art when the card has only a thumb gave the billboard a
            // different image (episode still vs show art) and it flipped when the details landed.
            art: base.art || (base.thumb ? undefined : extra.art),
            logo: extra.logo || base.logo,
            type: episodeBase ? 'episode' : (extra.type || base.type),
            title: base.title,
            showTitle: base.showTitle || extra.showTitle || (episodeBase ? extra.showTitle : null),
            episodeTitle: base.episodeTitle
                || extra.episodeTitle
                || (episodeBase && extra.title && extra.title !== (base.showTitle || base.title) ? extra.title : null),
            parentIndex: base.parentIndex ?? extra.parentIndex,
            index: base.index ?? extra.index,
            summary: pickRicherSummary(base.summary, extra.summary),
            commonSenseMedia: extra.commonSenseMedia || base.commonSenseMedia,
            ratingKey: base.ratingKey,
            parentRatingKey: base.parentRatingKey || extra.parentRatingKey,
            grandparentRatingKey: base.grandparentRatingKey || extra.grandparentRatingKey,
        };
    }, [focusKey, row, spotExtra]);

    // Season/episode cards may lack a synopsis or CSM age — borrow those from the show.
    const spotShowKey = spotMerged && (
        !String(spotMerged.summary || '').trim() || !spotMerged.commonSenseMedia?.ageLabel
    )
        ? String((spotMerged.type === 'season' || spotMerged.type === 'episode'
            ? (spotMerged.type === 'season' ? spotMerged.parentRatingKey : spotMerged.grandparentRatingKey)
            : '') || '')
        : '';
    const spotShowMeta = spotShowKey
        ? spotExtra[spotExtraKey(spotMerged?.serverId, spotShowKey)]
        : null;
    const spotShowSummary = String(spotShowMeta?.summary || '').trim();
    const spotShowCsm = spotShowMeta?.commonSenseMedia;
    const spotItem = useMemo(() => {
        if (!spotMerged) return null;
        const next = { ...spotMerged };
        if (!String(next.summary || '').trim() && spotShowSummary) next.summary = spotShowSummary;
        if (!next.commonSenseMedia?.ageLabel && spotShowCsm?.ageLabel) next.commonSenseMedia = spotShowCsm;
        return next;
    }, [spotMerged, spotShowSummary, spotShowCsm]);

    useEffect(() => {
        if (!enabled || !spotShowKey) return undefined;
        const serverId = spotMerged?.serverId || null;
        const extraKey = spotExtraKey(serverId, spotShowKey);
        if (spotExtra[extraKey]) return undefined;
        const cached = readPlayerItemCache(spotShowKey, serverId);
        if (cached?.item) {
            setSpotExtra((prev) => (prev[extraKey] ? prev : { ...prev, [extraKey]: cached.item }));
            return undefined;
        }
        // Give the card's own details a moment first; only fetch the show if it still has no synopsis.
        let cancelled = false;
        const timer = window.setTimeout(() => {
            void fetchMediaPlayerItem(spotShowKey, { core: true, serverId })
                .then((page) => {
                    if (!cancelled && page?.item) setSpotExtra((prev) => ({ ...prev, [extraKey]: page.item }));
                })
                .catch(() => undefined);
        }, 400);
        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [enabled, spotShowKey, spotMerged?.serverId]);

    const stillSeed = playerItemBackdropUrl(spotItem) || '';
    const spotKey = spotItem?.ratingKey ? String(spotItem.ratingKey) : '';
    const spotServer = spotItem?.serverId || null;

    useEffect(() => {
        if (!enabled || !active || !spotKey || !stillSeed) return undefined;
        if (!detailsArtworkTint) {
            rememberBillboardBackdrop(spotKey, stillSeed, null, spotServer);
            paintHomeSurface(TV_FLOOR_RGB);
            return undefined;
        }
        if (liteBillboard) {
            rememberBillboardBackdrop(spotKey, stillSeed, undefined, spotServer);
            paintHomeSurface(TV_FLOOR_RGB);
            return undefined;
        }
        const known = peekSurfaceColor(stillSeed);
        if (known) {
            rememberBillboardBackdrop(spotKey, stillSeed, known, spotServer);
            paintHomeSurface(tvTintSurfaceRgb(known));
            return undefined;
        }
        rememberBillboardBackdrop(spotKey, stillSeed, undefined, spotServer);
        let cancelled = false;
        const timer = window.setTimeout(() => {
            const still = document.querySelector<HTMLElement>('.player-home-stage .player-home-focus-still');
            const frame = still && still.clientWidth > 2 && still.clientHeight > 2
                ? { width: still.clientWidth, height: still.clientHeight, position: '82% 8%' }
                : undefined;
            void sampleBackdropSurfaceColor(stillSeed, frame).then((rgb) => {
                if (cancelled) return;
                rememberBillboardBackdrop(spotKey, stillSeed, rgb || null, spotServer);
                paintHomeSurface(rgb ? tvTintSurfaceRgb(rgb) : TV_FLOOR_RGB);
            });
        }, BILLBOARD_TINT_SAMPLE_MS);
        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
    }, [active, detailsArtworkTint, enabled, liteBillboard, spotKey, spotServer, stillSeed]);

    useEffect(() => {
        const key = String(spotItem?.ratingKey || '');
        if (!enabled || !key) return undefined;
        if (spotItem?.type === 'liveAiring' || spotItem?.liveChannelId) return undefined;
        // A trailer card carries its own summary and logo: there is no library item to look up.
        if (spotItem?.trailer) return undefined;
        const serverId = spotItem?.serverId || null;
        const extraKey = spotExtraKey(serverId, key);
        const cached = readPlayerItemCache(key, serverId);
        if (cached?.item) {
            setSpotExtra((prev) => (prev[extraKey] ? prev : { ...prev, [extraKey]: cached.item }));
            if (cached.item.logo && itemHasBillboardBrandMeta(cached.item) && cached.item.summary) return undefined;
        }
        let cancelled = false;
        const timer = window.setTimeout(() => {
            if (cancelled) return;
            prefetchMediaPlayerItem(key, serverId);
            void fetchMediaPlayerItem(key, { core: true, serverId })
                .then((page) => {
                    if (cancelled || !page?.item) return;
                    setSpotExtra((prev) => ({ ...prev, [extraKey]: page.item }));
                })
                .catch(() => undefined);
            // Fire TV sticks: wait until you rest on a title. Fetching and parsing the details of every
            // title you pass is main-thread work on each press (a request, URL building, a re-render).
        }, isWeakTvDevice() ? BILLBOARD_WEAK_DETAIL_MS : 0);
        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
    }, [enabled, spotItem?.ratingKey, spotItem?.serverId, spotItem?.type, spotItem?.liveChannelId]);

    if (!enabled) return null;
    return (
        <>
            <HomeFocusStill
                enabled={enabled && active}
                seed={stillSeed || ''}
                onFocusKey={noteFocusKey}
            />
            <div className="player-home-stage-copy">
                <HomeSpot item={spotItem} rowId={rowId} rowDir={rowDir} native={nativeBillboard} />
                {stack}
            </div>
        </>
    );
};

/** Plex-style: on row change the old metadata fades up and out; the new block fades in after. */
const HomeSpot: React.FC<{
    item: PlayerItem | null;
    rowId?: string;
    rowDir?: 'up' | 'down' | null;
    native?: boolean;
}> = ({ item, rowId = '', rowDir = null, native = false }) => {
    const [current, setCurrent] = useState<PlayerItem | null>(item);
    const [outgoing, setOutgoing] = useState<PlayerItem | null>(null);
    const [exitDir, setExitDir] = useState<'up' | 'down'>('up');
    const [enterDir, setEnterDir] = useState<'up' | 'down'>('down');
    const [entering, setEntering] = useState(false);
    const [enterEpoch, setEnterEpoch] = useState(0);
    const rowRef = useRef(rowId);
    const currentRef = useRef<PlayerItem | null>(item);
    const itemRef = useRef<PlayerItem | null>(item);
    const rowDirRef = useRef(rowDir);
    const animGenRef = useRef(0);
    const timersRef = useRef({ out: 0, enter: 0 });
    currentRef.current = current;
    itemRef.current = item;
    rowDirRef.current = rowDir;

    const clearAnimTimers = () => {
        window.clearTimeout(timersRef.current.out);
        window.clearTimeout(timersRef.current.enter);
        timersRef.current.out = 0;
        timersRef.current.enter = 0;
    };

    // Row changes own the fade. Do not depend on `item` — focus settle after a row
    // move used to re-enter this effect and fight the animation.
    useEffect(() => {
        const prevRow = rowRef.current;
        const rowChanged = Boolean(rowId && prevRow && rowId !== prevRow);
        rowRef.current = rowId;
        if (!rowChanged) return undefined;

        const prev = currentRef.current;
        const next = itemRef.current;
        const dir = rowDirRef.current === 'up' || rowDirRef.current === 'down'
            ? rowDirRef.current
            : 'down';
        // Fire TV sticks / low-memory TVs: no fade, the new details just replace the old.
        if (!prev || !next || document.documentElement.dataset.simpleMotion === '1') {
            clearAnimTimers();
            animGenRef.current += 1;
            setOutgoing(null);
            setEntering(false);
            setCurrent(next);
            return undefined;
        }

        const gen = animGenRef.current + 1;
        animGenRef.current = gen;
        clearAnimTimers();
        setExitDir(dir === 'down' ? 'up' : 'down');
        setEnterDir(dir === 'down' ? 'down' : 'up');
        setOutgoing(prev);
        setCurrent(next);
        setEnterEpoch(gen);
        setEntering(true);
        timersRef.current.out = window.setTimeout(() => {
            if (animGenRef.current !== gen) return;
            setOutgoing(null);
        }, 220);
        timersRef.current.enter = window.setTimeout(() => {
            if (animGenRef.current !== gen) return;
            setEntering(false);
        }, 300);
        return undefined;
    }, [rowId]);

    // Left/right (and focus settle): refresh copy in place. Never touch outgoing/entering.
    useEffect(() => {
        if (!item) {
            clearAnimTimers();
            animGenRef.current += 1;
            setCurrent(null);
            setOutgoing(null);
            setEntering(false);
            return;
        }
        setCurrent(item);
    }, [item]);

    useEffect(() => () => clearAnimTimers(), []);

    if (native) return <NativeBillboardBridge item={item} rowId={rowId} rowDir={rowDir} />;
    if (!current && !outgoing) return null;
    return (
        <div className="player-home-spot-stage" aria-live="polite">
            {outgoing ? (
                <div
                    className={`player-home-spot is-exit is-exit-${exitDir}`}
                    key={`out-${outgoing.ratingKey}-${exitDir}-${enterEpoch}`}
                    aria-hidden
                >
                    <HomeSpotBody item={outgoing} />
                </div>
            ) : null}
            {current ? (
                <div
                    className={`player-home-spot${entering ? ` is-enter is-enter-${enterDir}` : ''}`}
                    // Epoch bumps only on row change so L/R never remounts / restarts fade.
                    key={`in-${rowId || 'spot'}-${enterEpoch}`}
                >
                    <HomeSpotBody item={current} />
                </div>
            ) : null}
        </div>
    );
};

const isRecentHub = (hub: PlayerLibraryHub) => (
    /recent/i.test(`${hub.identifier || ''} ${hub.title || ''}`)
);

const dedupeItems = (list: PlayerItem[]) => {
    const seen = new Set<string>();
    return list.filter((row) => {
        const key = row.dedupeKey || row.ratingKey || row.title;
        if (!key || seen.has(key)) return false;
        seen.add(key);
        return true;
    }).slice(0, 24);
};

const recentShowIdentity = (item: PlayerItem) => {
    const raw = item.type === 'episode'
        ? item.grandparentRatingKey
        : item.type === 'season'
            ? item.parentRatingKey
            : item.type === 'show'
                ? item.ratingKey
                : '';
    const id = String(raw || '').replace(/\D/g, '');
    if (id) return `id:${id}`;
    const title = String(item.showTitle || item.title || '').trim().toLowerCase();
    return title ? `title:${title}` : '';
};

/** A bulk episode add collapses to one card and used to be the whole row. */
const mergeThinRecentShows = (items: PlayerItem[], extra?: PlayerItem[]) => {
    if (!extra?.length || items.length >= 8) return items;
    const seen = new Set(items.map(recentShowIdentity).filter(Boolean));
    const out = items.slice();
    for (const show of extra) {
        if (out.length >= 24) break;
        if (show.type !== 'show') continue;
        const identity = recentShowIdentity(show);
        if (!identity || seen.has(identity)) continue;
        seen.add(identity);
        out.push(show);
    }
    return out;
};

/** "4K · 1080p": the distinct file resolutions a search hit comes in. */
const searchQualityNote = (row: { versions?: Array<{ resolution?: string | null }> | null }): string => {
    const seen: string[] = [];
    for (const v of row.versions || []) {
        const r = String(v?.resolution || '').trim();
        if (r && !seen.includes(r)) seen.push(r);
    }
    return seen.map((r) => r.replace(/p$/i, 'p').toUpperCase().replace(/(\d)P$/, '$1p')).join(' · ');
};

export const MediaPlayerHome = React.memo(function MediaPlayerHome({
    active = true,
    onOpenItem,
    onPlay,
    onOpenLibrary,
    onOpenHub,
    onOpenWatchlist,
    onOpenLiveTv,
    onPlayNext,
    onToast,
    isAdmin = false,
    playlistsEnabled = true,
}: Props) {
    // With the Kotlin Watchlist screen on, build its list once shortly after Home is up (it takes seconds the first time).
    useEffect(() => {
        if (!nativeScreenOn('watchlist') || document.documentElement.dataset.tv !== '1') return undefined;
        const id = window.setTimeout(() => { void warmKotlinWatchlist(); }, 10000);
        return () => window.clearTimeout(id);
    }, []);

    const { t } = useDiscoverI18n();
    const [settings] = usePlayerSettings();
    const [draftLibraryOrder, setDraftLibraryOrder] = useState<string[] | null>(null);
    const libraryNavOrder = draftLibraryOrder || settings.libraryNavOrder;
    const [gridSize, setGridSize] = useDiscoverGridSize();
    const homePosterDensity = homeRailPosterDensity(gridSize);
    const [longPressHint, setLongPressHint] = useState(() => !readLongPressHintSeen());
    // TV stage focus stays on posters, so "Got it" is easy to miss — leaving Home
    // marks the tip seen so it never comes back.
    useEffect(() => {
        if (active || !longPressHint) return;
        writeLongPressHintSeen();
        setLongPressHint(false);
    }, [active, longPressHint]);
    const [home, setHome] = useState<PlayerHome | null>(() => {
        const cached = readPlayerHomeCache();
        const hasRows = !!cached && (
            (cached.hubs || []).some((hub) => hub.items?.length)
            || cached.continueWatching.length > 0
            || (cached.recentByLibrary || []).some((row) => row.items?.length)
        );
        // A fresh Home (first open or remounted on the way back) shuffles once.
        allowRandomRowReshuffle();
        return hasRows ? stableRandomRows(cached) : null;
    });
    const [heroSlides, setHeroSlides] = useState<HomeHeroSlide[]>(() => readHeroSlidesCache() || []);
    const [heroPending, setHeroPending] = useState(() => !isHeroSlidesCacheFresh());
    const [heroEffectiveMode, setHeroEffectiveMode] = useState<string | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [loading, setLoading] = useState(() => {
        const cached = readPlayerHomeCache();
        const hasRows = !!cached && (
            (cached.hubs || []).some((hub) => hub.items?.length)
            || cached.continueWatching.length > 0
            || (cached.recentByLibrary || []).some((row) => row.items?.length)
        );
        return !hasRows;
    });
    const [watchlistItems, setWatchlistItems] = useState<PlayerItem[]>([]);
    const [trailerItems, setTrailerItems] = useState<PlayerItem[]>([]);
    const [onNowItems, setOnNowItems] = useState<PlayerItem[]>([]);
    const [recentFillBySection, setRecentFillBySection] = useState<Record<string, PlayerItem[]>>({});
    const recentFillLoadedRef = useRef(new Set<string>());
    const networkOnline = usePlayerNetworkStatus();
    const [query, setQuery] = useState('');
    const [recentSearches, setRecentSearches] = useState<string[]>(() => readRecentSearches());
    const [searchOpened, setSearchOpened] = useState<PlayerItem[]>(() => readSearchOpened());
    /** Set when a past search is picked on TV: focus follows into its results once they land. */
    const focusSearchResultsRef = useRef(false);
    const [results, setResults] = useState<PlayerItem[]>([]);
    const [searching, setSearching] = useState(false);
    const [searchActive, setSearchActive] = useState(false);
    const searchRef = useRef<HTMLInputElement>(null);
    /** The typed text is a leftover (a past search, a voice result): the first key replaces it instead of adding to it. */
    const queryFreshRef = useRef(false);
    const isTvShell = typeof document !== 'undefined' && (
        document.documentElement?.dataset?.tv === '1'
        || window.__PLEX_CLIENT__?.isTv === true
    );
    // Phone Home is poster rows only (Plex mobile style): no hero, so it is never fetched.
    const phoneHome = !isTvShell && isPhoneUi();
    // Native phone Home (beta setting): Java draws the poster rows below the web header.
    const nativePhoneOn = phoneHome && settings.nativePhoneUi && isNativePhoneHomeSupported();
    const nativePhoneOnRef = useRef(nativePhoneOn);
    nativePhoneOnRef.current = nativePhoneOn;
    // TV Home is a stacked row that always uses onOpenItem. On Now cards must tune,
    // not open details (there is no library page for a live airing).
    // A Trailers-row card plays its trailer in the app's own player (Plex hosts the stream; no YouTube).
    const playingTrailerRef = useRef(false);
    const playHomeTrailer = useCallback(async (item: PlayerItem) => {
        const streamKey = item.trailer?.streamKey;
        if (!streamKey || playingTrailerRef.current) return;
        playingTrailerRef.current = true;
        const root = document.documentElement;
        try {
            const { url } = await fetchMediaPlayerHomeTrailerStream(streamKey);
            if (!url) return;
            // Same flag the full player sets: the native rows, menu and billboard step aside while it is up.
            root.dataset.nativePlayerOpen = '1';
            await openNativePlayer({ url, title: item.title, autoplayNext: false });
        } catch {
            /* no stream: the card just does nothing */
        } finally {
            delete root.dataset.nativePlayerOpen;
            playingTrailerRef.current = false;
            window.setTimeout(() => restoreTvFocusWhenReady(), 120);
        }
    }, []);
    const openItemOrTune = useCallback((item: PlayerItem) => {
        if (item.trailer) {
            void playHomeTrailer(item);
            return;
        }
        if (item.type === 'liveAiring' || item.liveChannelId) {
            onPlay(item, { skipResume: true });
            return;
        }
        if (item.type === 'movie' || item.type === 'show' || item.type === 'episode') nativeExpectDetails();
        onOpenItem(item);
    }, [onOpenItem, onPlay, playHomeTrailer]);

    // Continue Watching: a tap on any playable item plays it (resuming if half-watched). Long-press
    // still offers Start over and the title page.
    const openContinueItem = useCallback((item: PlayerItem) => {
        const playable = item.type === 'movie' || item.type === 'episode';
        if (settings.continueWatchingTapResumes && playable) {
            // Half-watched: pick up where it stopped. A new / next-up episode starts from the top.
            onPlay(item, { skipResume: true, offsetMs: shouldOfferResume(item) ? Number(item.viewOffsetMs || 0) : 0 });
            return;
        }
        if (item.type === 'movie' || item.type === 'show' || item.type === 'episode') nativeExpectDetails();
        onOpenItem(item);
    }, [onOpenItem, onPlay, settings.continueWatchingTapResumes]);

    useEffect(() => {
        const openSearch = () => {
            queryFreshRef.current = true;
            setSearchActive(true);
            window.setTimeout(() => {
                if (isTvShell) {
                    // The keyboard mounts a render after searchActive flips (slow on a TV box): keep looking for its
                    // first key for a moment instead of giving up, which left the page with nothing focused.
                    let tries = 0;
                    const focusFirstKey = () => {
                        const key = document.querySelector<HTMLElement>(`[data-tv-search-key="${TV_SEARCH_FIRST_KEY}"]`);
                        if (key) { key.focus(); return; }
                        if (++tries < 20) window.setTimeout(focusFirstKey, 60);
                    };
                    focusFirstKey();
                    return;
                }
                if (nativePhoneOnRef.current) {
                    window.dispatchEvent(new Event(PHONE_SEARCH_FOCUS_EVENT));
                    return;
                }
                searchRef.current?.focus({ preventScroll: false });
                searchRef.current?.select();
            }, 40);
        };
        const onOpen = () => openSearch();
        const onVoice = (event: Event) => {
            const query = String((event as CustomEvent<string>).detail || '').trim();
            // Handled live. Drop the copy kept for a Home that was not mounted yet.
            consumePlayerSearchQuery();
            openSearch();
            if (query) setQuery(query);
            queryFreshRef.current = true;
        };
        const pendingQuery = consumePlayerSearchQuery();
        if (pendingQuery) {
            consumePlayerSearchFocus();
            openSearch();
            setQuery(pendingQuery);
            queryFreshRef.current = true;
        } else if (consumePlayerSearchFocus()) {
            openSearch();
        }
        window.addEventListener(PLAYER_SEARCH_OPEN_EVENT, onOpen);
        window.addEventListener(PLAYER_VOICE_RESULT_EVENT, onVoice);
        return () => {
            window.removeEventListener(PLAYER_SEARCH_OPEN_EVENT, onOpen);
            window.removeEventListener(PLAYER_VOICE_RESULT_EVENT, onVoice);
        };
    }, [isTvShell]);

    useEffect(() => {
        const onDraft = (event: Event) => {
            const detail = (event as CustomEvent<{ libraryNavOrder?: string[] }>).detail;
            setDraftLibraryOrder(Array.isArray(detail?.libraryNavOrder) ? detail.libraryNavOrder : null);
        };
        const clearDraft = () => setDraftLibraryOrder(null);
        window.addEventListener(PLAYER_SETTINGS_DRAFT_EVENT, onDraft);
        window.addEventListener(PLAYER_SETTINGS_EVENT, clearDraft);
        return () => {
            window.removeEventListener(PLAYER_SETTINGS_DRAFT_EVENT, onDraft);
            window.removeEventListener(PLAYER_SETTINGS_EVENT, clearDraft);
        };
    }, []);

    useEffect(() => {
        setDraftLibraryOrder(null);
    }, [settings.libraryNavOrder]);

    const homeRefreshGen = useRef(0);
    // Read by delayed full-pass retries: never hit the server once Home is left (playback).
    const homeActiveRef = useRef(active);
    homeActiveRef.current = active;
    const refreshHome = useCallback((opts?: { force?: boolean; quietRetry?: boolean; fullOnly?: boolean }) => {
        const gen = ++homeRefreshGen.current;
        const current = () => gen === homeRefreshGen.current;
        const cachedHome = readPlayerHomeCache();
        const cachedHasRows = playerHomeHasRows(cachedHome);
        const cachedNeedsFull = playerHomeNeedsFull(cachedHome);
        const skipPartial = !opts?.force && cachedHasRows && !!cachedHome && isPlayerHomeCacheFresh();
        if (skipPartial && !cachedNeedsFull) {
            if (current()) {
                setHome(stableRandomRows(cachedHome));
                setLoading(false);
            }
            return Promise.resolve();
        }
        beginHomeRowPriority();
        if (!cachedHasRows) {
            if (current()) setLoading(true);
        } else if (current()) {
            setHome(stableRandomRows(cachedHome));
            setLoading(false);
        }
        const hubIdentity = (hub: { identifier?: string; title?: string }) => (
            String(hub.identifier || hub.title || '').trim().toLowerCase()
        );
        const applyFull = (full: PlayerHome, base: PlayerHome | null, live?: PlayerHome | null) => {
            if (!current()) return;
            const livePins = (full.hubs || []).some((hub) => (
                !!hub.items?.length
                && !isContinueWatchingHub(hub)
                && !isBecauseYouWatchedHub(hub)
                && !/^recentlyadded\./i.test(String(hub.identifier || ''))
            ));
            // The full pass drops pins whose fill timed out. Rows this session's fast pass
            // just got from Plex are still pinned, so keep them rather than blank them.
            const fullKeys = new Set((full.hubs || []).map(hubIdentity));
            const keptLive = livePins && live
                ? (live.hubs || []).filter((hub) => (
                    !!hub.items?.length && !isContinueWatchingHub(hub) && !fullKeys.has(hubIdentity(hub))
                ))
                : [];
            // A successful pin list replaces what was on screen, including rows
            // Collexions has since removed. Merge only when this pass found no pins.
            const mergedRaw = livePins
                ? (keptLive.length ? { ...full, hubs: [...(full.hubs || []), ...keptLive] } : full)
                : (playerHomeHasRows(full)
                    ? mergePlayerHomePayloads(full, base || full)
                    : { ...(base || full), partial: true });
            const merged = withSettledContinueWatching(coalescePlayerHomeWithCache(mergedRaw, readPlayerHomeCache()) || mergedRaw, full);
            if (!playerHomeHasContentHubs(full) && !playerHomeHasContentHubs(merged)) {
                merged.partial = true;
            }
            if (playerHomeHasRows(merged)) writePlayerHomeCache(merged);
            setHome(stableRandomRows(merged));
        };
        const followFull = (base: PlayerHome | null, live?: PlayerHome | null, attempt = 0): Promise<void> => {
            // Phone links drop the full pass often enough that one try left rows missing
            // until the app restarted. Retry a couple of times while it lacks pinned rows.
            // TV retries too, but spaced well apart: a full pass fans out to every pin,
            // and back-to-back passes can stall a busy server into a restart.
            const retry = () => {
                // Phones keep asking longer (a slow second server can take a while to wake); TV stays at two.
                if (attempt >= (isTvShell ? 2 : 5) || !current()) return undefined;
                if (isTvShell) {
                    // Detached, so the first pass ends (and background loads resume) now;
                    // the retry takes row priority only while it runs.
                    window.setTimeout(() => {
                        if (!current() || !homeActiveRef.current) return;
                        // A full pass maps every hub: wait until the remote has been still, so it
                        // does not land in the middle of a row change.
                        whenRemoteQuiet(() => {
                            if (!current() || !homeActiveRef.current) return;
                            beginHomeRowPriority();
                            void followFull(base, live, attempt + 1).finally(endHomeRowPriority);
                        }, 1200, 15000);
                    }, attempt ? 30000 : 10000);
                    return undefined;
                }
                return new Promise<void>((resolve) => { window.setTimeout(resolve, [3000, 8000, 15000, 30000, 60000][Math.min(attempt, 4)]); })
                    .then(() => (current() && homeActiveRef.current ? followFull(base, live, attempt + 1) : undefined));
            };
            return fetchMediaPlayerHomeFull()
                .then((full) => {
                    applyFull(full, base, live);
                    // partial: a server answered without its pinned rows. With several servers the
                    // others' rows made it look complete, so yours stayed missing until a relaunch.
                    return playerHomeHasContentHubs(full) && !full?.partial ? undefined : retry();
                })
                .catch(() => retry());
        };
        if (opts?.fullOnly && cachedHasRows) {
            // Live update over rows already on screen: go straight to the full pass. The fast
            // pass can briefly drop pins that need a fill, which made rows blink out and back.
            return fetchMediaPlayerHomeFull()
                .then((full) => applyFull(full, cachedHome, cachedHome))
                .catch(() => undefined)
                .finally(() => {
                    if (current()) setLoading(false);
                    endHomeRowPriority();
                });
        }
        // Phones take the same two-pass road as TV: the fast answer alone can carry rows from just one of
        // several servers, the full pass brings every server's pinned rows.
        if (isTvShell || isPhoneUi() || (skipPartial && cachedNeedsFull)) {
            // Paint includeMeta pins as soon as they arrive. The full pass still
            // fills empty shells and replaces the list — it must not be the first
            // paint, or opening the app waits on every hub refill.
            setLoading(!cachedHasRows);
            const paintFast = (data: PlayerHome | null) => {
                // The fast Home answer often has one mixed Recently Added row and
                // drops pins that still need a fill. Keep the last real Home on screen.
                if (isTvShell && cachedHasRows && cachedHome && playerHomeHasContentHubs(cachedHome)) {
                    // ...but Continue Watching always comes from this fresh answer. On a slow stick
                    // the full pass can fail every time, which left the saved list on screen for good.
                    const patched = current() ? withFreshContinueWatching(cachedHome, data) : null;
                    if (patched) {
                        writePlayerHomeCache(patched);
                        setHome(stableRandomRows(patched));
                        return patched;
                    }
                    return cachedHome;
                }
                if (!current() || !data || !playerHomeHasRows(data)) return data;
                const cached = readPlayerHomeCache();
                const next = coalescePlayerHomeWithCache(data, cached) || data;
                if (playerHomeHasRows(next)) writePlayerHomeCache(next);
                setHome(stableRandomRows(next));
                setError(null);
                setLoading(false);
                return next;
            };
            return fetchMediaPlayerHome({ fresh: !!opts?.force })
                .then((data) => paintFast(data) || data)
                .catch(() => cachedHasRows ? cachedHome : null)
                .then((base) => followFull(base || (cachedHasRows ? cachedHome : null)))
                .catch((err) => {
                    if (!current() || cachedHasRows) return;
                    setError(String(err?.message || t('mediaPlayerPage.loadError')));
                })
                .finally(() => {
                    if (current()) setLoading(false);
                    endHomeRowPriority();
                });
        }
        return fetchMediaPlayerHome({ fresh: !!opts?.force })
            .then((data) => {
                if (!current()) return undefined;
                const cached = readPlayerHomeCache();
                const next = coalescePlayerHomeWithCache(data, cached) || data;
                if (next && playerHomeHasRows(next)) writePlayerHomeCache(next);
                setHome(stableRandomRows(next));
                setError(null);
                setLoading(false);
                if (!playerHomeNeedsFull(next) && !data?.partial) return undefined;
                return followFull(next, data);
            })
            .catch((err) => {
                if (!current()) return;
                const cached = readPlayerHomeCache();
                if (playerHomeHasRows(cached)) {
                    // Keep showing the last good Home. Never flash "saved library" for a
                    // transient PMS blip — Android TV hits this constantly while LAN is fine.
                    setHome(stableRandomRows(cached));
                    if (!opts?.quietRetry) {
                        window.setTimeout(() => {
                            void refreshHome({ quietRetry: true });
                        }, 2000);
                    }
                } else {
                    setError(String(err?.message || t('mediaPlayerPage.loadError')));
                }
            })
            .finally(() => {
                if (current()) setLoading(false);
                endHomeRowPriority();
            });
    }, [isTvShell, t]);

    // Hearts changed in Settings: reload Home so a library switched back on gets its rows again
    // (rows of a library switched off are dropped at fetch time too).
    const libraryPicksKey = JSON.stringify(settings.homeLibraries || {});
    const libraryPicksSeen = useRef(libraryPicksKey);
    useEffect(() => {
        if (libraryPicksSeen.current === libraryPicksKey) return;
        libraryPicksSeen.current = libraryPicksKey;
        invalidatePlayerHomeCache();
        void refreshHome({ force: true });
    }, [libraryPicksKey, refreshHome]);

    const pullToRefresh = useCallback(() => {
        allowRandomRowReshuffle();
        if (phoneHome) return refreshHome({ force: true });
        const hero = fetchMediaPlayerHomeHeroRefresh()
            .then((data) => {
                if (data?.effectiveMode) setHeroEffectiveMode(String(data.effectiveMode));
                const items = Array.isArray(data?.items) ? data.items.filter((row) => row?.ratingKey && row?.title) : [];
                if (!items.length) return;
                writeHeroSlidesCache(items);
                setHeroSlides(items);
            })
            .catch(() => undefined);
        return Promise.all([refreshHome({ force: true }), hero]);
    }, [phoneHome, refreshHome]);

    // Live Home: Plex pushed an add / delete / stopped-playback change. Refetch the rows
    // in place (cards keep their keys, so focus stays put and new items slide in).
    useEffect(() => {
        if (!active) return undefined;
        const onLive = () => { void refreshHome({ force: true, quietRetry: true, fullOnly: true }); };
        window.addEventListener(PLAYER_HOME_LIVE_EVENT, onLive);
        return () => window.removeEventListener(PLAYER_HOME_LIVE_EVENT, onLive);
    }, [active, refreshHome]);

    // Coming back online (or a flaky Android offline→online flip) should refetch quietly.
    useEffect(() => {
        if (!active || !isTvShell || networkOnline) return undefined;
        const onOnline = () => {
            void refreshHome({ force: true });
        };
        window.addEventListener('online', onOnline);
        return () => window.removeEventListener('online', onOnline);
    }, [active, isTvShell, networkOnline, refreshHome]);

    useEffect(() => {
        if (!active) return undefined;
        const onMetadataRefreshed = (event: Event) => {
            const detail = (event as CustomEvent<{ ratingKey?: string; item?: PlayerItem }>).detail;
            const key = String(detail?.ratingKey || '').trim();
            const next = detail?.item;
            if (!key || !next) {
                void refreshHome({ force: true });
                return;
            }
            const touches = (row: PlayerItem) => (
                String(row.ratingKey || '') === key
                || String(row.grandparentRatingKey || '') === key
                || String(row.parentRatingKey || '') === key
            );
            const mergeRow = (row: PlayerItem): PlayerItem => {
                if (!touches(row)) return row;
                // Keep CW episode identity; swap poster/art/logo from refreshed metadata.
                if (row.type === 'episode' && next.type !== 'episode') {
                    return {
                        ...row,
                        thumb: next.thumb || row.thumb,
                        art: next.art || row.art,
                        logo: next.logo || row.logo,
                        showTitle: next.title || row.showTitle,
                    };
                }
                return { ...row, ...next, ratingKey: row.ratingKey, type: row.type };
            };
            setHome((prev) => {
                if (!prev) return prev;
                const hubs = (prev.hubs || []).map((hub) => ({
                    ...hub,
                    items: (hub.items || []).map(mergeRow),
                }));
                const patched = {
                    ...prev,
                    continueWatching: (prev.continueWatching || []).map(mergeRow),
                    hubs,
                    recentByLibrary: (prev.recentByLibrary || []).map((rail) => ({
                        ...rail,
                        items: (rail.items || []).map(mergeRow),
                    })),
                };
                writePlayerHomeCache(patched);
                return patched;
            });
            setWatchlistItems((prev) => prev.map(mergeRow));
            // Soft full reload so any other rows pick up new stamps from Plex.
            void refreshHome({ force: true });
        };
        window.addEventListener(PLAYER_METADATA_REFRESHED_EVENT, onMetadataRefreshed);
        return () => window.removeEventListener(PLAYER_METADATA_REFRESHED_EVENT, onMetadataRefreshed);
    }, [active, refreshHome]);

    // Coming back to Home (not the first mount) gets the random rows a fresh shuffle.
    const wasActiveRef = useRef(active);
    useEffect(() => {
        // Coming back (Back from a title) keeps the order; only the Home button reshuffles (PLAYER_HOME_RESET_EVENT).
        wasActiveRef.current = active;
    }, [active]);

    useEffect(() => {
        if (!active) return undefined;
        let cancelled = false;
        void refreshHome({ force: true }).then(() => {
            if (cancelled) return;
        });
        if (isTvShell || phoneHome) {
            setHeroSlides([]);
            setHeroPending(false);
            return () => { cancelled = true; };
        }
        const cachedHero = readHeroSlidesCache();
        if (isHeroSlidesCacheFresh() && cachedHero) {
            setHeroSlides(cachedHero);
            setHeroPending(false);
            return () => { cancelled = true; };
        }
        setHeroPending(true);
        fetchMediaPlayerHomeHero()
            .then((data) => {
                if (cancelled) return;
                const mode = data?.effectiveMode ? String(data.effectiveMode) : null;
                if (mode) setHeroEffectiveMode(mode);
                const items = Array.isArray(data?.items) ? data.items.filter((row) => row?.ratingKey && row?.title) : [];
                if (items.length) {
                    writeHeroSlidesCache(items);
                    setHeroSlides(items);
                    setHeroPending(false);
                    return undefined;
                }
                // Off, and Continue Watching with nothing in progress, hide the banner.
                if (mode === 'off' || mode === 'continue_watching') {
                    writeHeroSlidesCache([]);
                    setHeroSlides([]);
                    setHeroPending(false);
                    return undefined;
                }
                if (cachedHero?.length) {
                    setHeroPending(false);
                    return undefined;
                }
                return fetchMediaPlayerHomeHeroRefresh().then((retry) => {
                    if (cancelled) return;
                    if (retry?.effectiveMode) setHeroEffectiveMode(String(retry.effectiveMode));
                    const retryItems = Array.isArray(retry?.items)
                        ? retry.items.filter((row) => row?.ratingKey && row?.title)
                        : [];
                    if (retryItems.length) {
                        writeHeroSlidesCache(retryItems);
                        setHeroSlides(retryItems);
                    }
                }).catch(() => undefined);
            })
            .catch(() => {
                if (!cancelled && !cachedHero?.length) setHeroSlides([]);
            })
            .finally(() => {
                if (!cancelled) setHeroPending(false);
            });
        return () => { cancelled = true; };
    }, [active, refreshHome]);

    useEffect(() => {
        const trimmed = query.trim();
        if (trimmed.length < 2) {
            setResults([]);
            setSearching(false);
            return undefined;
        }
        let cancelled = false;
        setSearching(true);
        const timer = window.setTimeout(() => {
            searchMediaPlayer(trimmed)
                .then((data) => {
                    if (!cancelled) setResults(data.results || []);
                })
                .catch(() => {
                    if (!cancelled) setResults([]);
                })
                .finally(() => {
                    if (!cancelled) setSearching(false);
                });
        }, 280);
        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
    }, [query]);

    useEffect(() => {
        const trimmed = query.trim();
        if (trimmed.length < 2 || searching || !results.length) return undefined;
        const timer = window.setTimeout(() => {
            setRecentSearches(rememberRecentSearch(trimmed));
            void recordPopularSearch(trimmed).catch(() => {});
        }, 900);
        return () => window.clearTimeout(timer);
    }, [query, results, searching]);

    useEffect(() => {
        if (!focusSearchResultsRef.current || searching || query.trim().length < 2) return undefined;
        focusSearchResultsRef.current = false;
        const timer = window.setTimeout(() => {
            const first = document.querySelector<HTMLElement>('[data-tv-search-results="1"] [data-tv-item="1"]')
                || document.querySelector<HTMLElement>(`[data-tv-search-key="${TV_SEARCH_FIRST_KEY}"]`);
            first?.focus();
        }, 60);
        return () => window.clearTimeout(timer);
    }, [query, results, searching]);

    useEffect(() => {
        const onClear = () => setQuery('');
        window.addEventListener(PLAYER_SEARCH_CLEAR_EVENT, onClear);
        return () => window.removeEventListener(PLAYER_SEARCH_CLEAR_EVENT, onClear);
    }, []);

    const orderedLibraries = useMemo(
        () => applyLibraryNavOrder(
            (home?.libraries?.length ? home.libraries : readPlayerLibrariesCache()) || [],
            libraryNavOrder,
        ),
        [home?.libraries, libraryNavOrder],
    );
    /** The library row at the top: only the hearted libraries. */
    const chipLibraries = useMemo(
        () => orderedLibraries.filter((library) => homeLibraryShown(settings.homeLibraries, library.serverId, library.key)),
        [orderedLibraries, settings.homeLibraries],
    );

    const mapRecentItem = useCallback(
        (item: PlayerItem) => asRecentlyAddedPlayerItem(item, {
            preferSeasonPoster: settings.recentlyAddedSeasonPoster,
        }),
        [settings.recentlyAddedSeasonPoster],
    );

    const recentRails = useMemo(() => {
        const rows = home?.recentByLibrary || [];
        const byKey = new Map(rows.map((row) => [String(row.library.key), row]));
        if (!settings.mixLibraries) {
            return orderedLibraries.map((library) => {
                const row = byKey.get(String(library.key));
                return {
                    id: `recent:${library.key}`,
                    title: t('mediaPlayerPage.recentlyAddedIn', { name: library.title }),
                    items: (settings.hideWatchedFromRecents
                        ? hideWatchedPlayerItems(row?.items)
                        : (row?.items || [])).map(mapRecentItem),
                    hubKey: `/library/sections/${library.key}/recentlyAdded`,
                    identifier: 'recentlyAdded',
                };
            }).filter((row) => row.items.length);
        }
        const typeOrder: Array<'movie' | 'show' | 'artist'> = [];
        const seenTypes = new Set<string>();
        for (const library of orderedLibraries) {
            const type = library.type === 'show' ? 'show' : library.type === 'artist' ? 'artist' : 'movie';
            if (seenTypes.has(type)) continue;
            seenTypes.add(type);
            typeOrder.push(type);
        }
        for (const type of ['movie', 'show', 'artist'] as const) {
            if (!seenTypes.has(type)) typeOrder.push(type);
        }
        const buckets: Record<'movie' | 'show' | 'artist', PlayerItem[]> = { movie: [], show: [], artist: [] };
        for (const row of rows) {
            if (row.library.type === 'show') buckets.show.push(...row.items);
            else if (row.library.type === 'artist') buckets.artist.push(...row.items);
            else buckets.movie.push(...row.items);
        }
        const titles = {
            movie: t('mediaPlayerPage.recentlyAddedMovies'),
            show: t('mediaPlayerPage.recentlyAddedShows'),
            artist: t('mediaPlayerPage.recentlyAddedMusic'),
        };
        return typeOrder.map((type) => {
            const library = orderedLibraries.find((row) => {
                const libraryType = row.type === 'show' ? 'show' : row.type === 'artist' ? 'artist' : 'movie';
                return libraryType === type;
            });
            return {
                id: `recent:${type}`,
                title: titles[type],
                items: (settings.hideWatchedFromRecents
                    ? hideWatchedPlayerItems(dedupeItems(buckets[type]))
                    : dedupeItems(buckets[type])).map(mapRecentItem),
                // Hub page pages recentlyAdded for months of titles (home rail stays short).
                hubKey: library ? `/library/sections/${library.key}/recentlyAdded` : undefined,
                identifier: 'recentlyAdded',
            };
        }).filter((row) => row.items.length);
    }, [home, mapRecentItem, orderedLibraries, settings.hideWatchedFromRecents, settings.mixLibraries, t]);

    const hideContinueWatchingRail = !isTvShell && heroEffectiveMode === 'continue_watching';
    const showContinueWatchingRail = settings.showContinueWatching && !hideContinueWatchingRail;
    const showWatchlistRail = settings.showWatchlist;
    // TV used to force "title" (episode stills). That ignored show/season poster
    // updates in Plex and looked wrong next to Plex's own Continue Watching.
    const continueWatchingLayout = settings.continueWatchingLayout;
    const continueWatchingAspect = continueWatchingRailAspect(continueWatchingLayout);
    // Warm CW show posters + episode stills/backdrops so opening an item does not wait on art.
    useEffect(() => {
        if (!active || !home || !showContinueWatchingRail) return undefined;
        const cwHub = (home.hubs || []).find(isContinueWatchingHub);
        const items = (cwHub?.items?.length ? cwHub.items : home.continueWatching) || [];
        if (!items.length) return undefined;
        const timer = window.setTimeout(() => prefetchContinueWatchingImages(items, 24), 0);
        return () => window.clearTimeout(timer);
    }, [active, home, showContinueWatchingRail]);
    const cwOrderKeysRef = useRef<string[]>([]);
    const cwOrderSortRef = useRef(settings.continueWatchingSort);
    const cwShowAiredRef = useRef('');
    // The order holds still while Home is on screen; coming back to Home re-sorts it, so
    // what was just watched (and Plex's new order) shows up.
    const cwWasActiveRef = useRef(active);
    if (active && !cwWasActiveRef.current) cwOrderKeysRef.current = [];
    cwWasActiveRef.current = active;
    const freezeContinueWatching = useCallback((items: PlayerItem[]) => {
        // Watching on TV opens the native player, so Home never counts as left: without this
        // the order stayed frozen until a setting change.
        if (!continueWatchingRowFocused()) cwOrderKeysRef.current = [];
        if (cwOrderSortRef.current !== settings.continueWatchingSort) {
            cwOrderKeysRef.current = [];
            cwOrderSortRef.current = settings.continueWatchingSort;
        }
        // Each show's newest-episode date lands with the full Home pass, after the first
        // paint froze the order. Re-rank once when those dates arrive or change.
        const aired = items
            .map((row) => (row.showLatestAiredAt ? `${row.ratingKey}:${row.showLatestAiredAt}` : ''))
            .filter(Boolean)
            .join(',');
        if (aired && aired !== cwShowAiredRef.current) {
            cwShowAiredRef.current = aired;
            cwOrderKeysRef.current = [];
        }
        const next = stabilizeContinueWatchingOrder(
            items.map(stampFamilyLastViewed),
            settings.continueWatchingSort,
            cwOrderKeysRef.current,
        );
        cwOrderKeysRef.current = next.keys;
        return next.items;
    }, [settings.continueWatchingSort]);
    const layoutContinueWatching = useCallback(
        (items: PlayerItem[]) => mapContinueWatchingItemsForLayout(
            freezeContinueWatching(items),
            continueWatchingLayout,
            'plex',
        ),
        [continueWatchingLayout, freezeContinueWatching],
    );

    const plexHubs = useMemo(() => {
        const directHome = isPlexDirectMode();
        const filtered = (home?.hubs || []).filter((hub) => {
            if (!hub.items?.length) return false;
            // Home libraries (hearts): a library switched off loses its rows at once, even
            // ones the saved Home still holds.
            if (homeHubHiddenByPicks(hub, settings.homeLibraries)) return false;
            // TV Home shows every pinned row, including playlist pins.
            // ...except playlists when Settings has them off.
            if (directHome) return !(isPlaylistHub(hub) && !settings.showPlaylists);
            if (isPlaylistHub(hub)) return false;
            if (!showContinueWatchingRail && isContinueWatchingHub(hub)) return false;
            if (!settings.showBecauseYouWatched && isBecauseYouWatchedHub(hub)) return false;
            return true;
        }).map((hub) => (
            /recent/i.test(`${hub.identifier || ''} ${hub.title || ''}`)
                ? { ...hub, items: hub.items.map(mapRecentItem) }
                : hub
        ));
        // Always regroup by Library order (incl. plex-direct / TV). Pins stay; only stack order changes.
        return applyLibraryNavOrderToHubs(filtered, orderedLibraries, libraryNavOrder);
    }, [home, libraryNavOrder, mapRecentItem, orderedLibraries, showContinueWatchingRail, settings.showBecauseYouWatched, settings.showPlaylists, settings.homeLibraries]);

    useEffect(() => {
        if (!showWatchlistRail) {
            setWatchlistItems([]);
            return undefined;
        }
        // Away on a title page: keep the row. Clearing it and bringing it back on return would shift every row
        // below it, and the focus restore would chase a moving target.
        if (!active) return undefined;
        let cancelled = false;
        fetchMediaPlayerWatchlist()
            .then((data) => {
                if (cancelled) return;
                setWatchlistItems(Array.isArray(data?.items) ? data.items : []);
            })
            .catch(() => {
                if (!cancelled) setWatchlistItems([]);
            });
        return () => { cancelled = true; };
    }, [active, showWatchlistRail]);

    // Joined, so a re-read of the settings (a new array, same lists) does not refetch and reshuffle the row.
    const trailerSourcesKey = settings.homeTrailersSources.join(',');
    // Trailers row (Plex Discover). Off = nothing is fetched. Loaded a moment after Home shows, never at startup.
    const trailersOn = settings.homeTrailers !== 'off' && (isTvShell || nativePhoneOn);
    // A new shuffle only when you come back from another screen (a title, a library, Settings), never when the
    // side menu opens and closes: a reshuffle there rebuilt the row and dropped your place in it.
    const [trailerVisit, setTrailerVisit] = useState(0);
    const trailerHomePathRef = useRef('');
    const trailerLeftRef = useRef(false);
    const trailerActiveRef = useRef(active);
    const trailerPendingRef = useRef<PlayerItem[] | null>(null);
    useEffect(() => { trailerActiveRef.current = active; }, [active]);
    useEffect(() => {
        const here = window.location.pathname;
        if (active) {
            if (trailerLeftRef.current) {
                trailerLeftRef.current = false;
                setTrailerVisit((n) => n + 1);
            }
            trailerHomePathRef.current = here;
        } else if (trailerHomePathRef.current && here !== trailerHomePathRef.current) {
            trailerLeftRef.current = true;
            // Really left Home (not just the side menu): the waiting shuffle goes in now, out of sight.
            if (trailerPendingRef.current) {
                const pending = trailerPendingRef.current;
                trailerPendingRef.current = null;
                setTrailerItems(pending);
            }
        }
    }, [active]);
    useEffect(() => {
        if (!trailersOn) {
            setTrailerItems([]);
            return undefined;
        }
        let cancelled = false;
        const timer = window.setTimeout(() => {
            fetchMediaPlayerHomeTrailers({
                kind: settings.homeTrailers,
                hideOwned: settings.homeTrailersHideOwned,
                upcomingOnly: settings.homeTrailersUpcomingOnly,
                sources: trailerSourcesKey.split(','),
            })
                .then((data) => {
                    if (cancelled) return;
                    const next = Array.isArray(data?.items) ? data.items : [];
                    // Same trailers as before: keep the very same array, so the native row is not rebuilt and focus stays put.
                    // A new shuffle never replaces a row you are looking at (it jumped mid-scroll): while Home is
                    // showing it waits, and is swapped in as you leave, so it is already new when you come back.
                    setTrailerItems((prev) => {
                        if (prev.length === next.length && prev.every((row, index) => row.ratingKey === next[index].ratingKey)) return prev;
                        if (prev.length && (trailerActiveRef.current || window.location.pathname === trailerHomePathRef.current || !trailerHomePathRef.current)) {
                            trailerPendingRef.current = next;
                            return prev;
                        }
                        trailerPendingRef.current = null;
                        return next;
                    });
                })
                .catch(() => {
                    if (!cancelled) setTrailerItems([]);
                });
        }, 1500);
        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
    // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [trailersOn, trailerVisit, settings.homeTrailers, settings.homeTrailersHideOwned, settings.homeTrailersUpcomingOnly, trailerSourcesKey]);

    // Add or remove from anywhere (the item menu, a title page): the row follows at once.
    useEffect(() => {
        if (!showWatchlistRail) return undefined;
        let cancelled = false;
        const onChange = (event: Event) => {
            const detail = (event as CustomEvent<PlayerWatchlistChange>).detail || {};
            if (detail.watchlisted === false && detail.item) {
                const gone = detail.item;
                setWatchlistItems((prev) => prev.filter((row) => !sameWatchlistEntry(row, gone)));
                return;
            }
            if (detail.refresh) {
                void fetchMediaPlayerWatchlist(true)
                    .then((data) => {
                        if (!cancelled) setWatchlistItems(Array.isArray(data?.items) ? data.items : []);
                    })
                    .catch(() => undefined);
            }
        };
        window.addEventListener(PLAYER_WATCHLIST_EVENT, onChange);
        return () => {
            cancelled = true;
            window.removeEventListener(PLAYER_WATCHLIST_EVENT, onChange);
        };
    }, [showWatchlistRail]);

    useEffect(() => {
        if (!settings.showOnNowHome) {
            setOnNowItems([]);
            return undefined;
        }
        if (!active) return undefined;
        let cancelled = false;
        fetchLiveTvOnNow()
            // Tunarr artwork is http:// on the LAN, which the https page can't show directly.
            .then((data) => resolveLanImages(Array.isArray(data?.items) ? data.items : []))
            .then((items) => {
                if (cancelled) return;
                setOnNowItems(items);
            })
            .catch(() => {
                if (!cancelled) setOnNowItems([]);
            });
        return () => { cancelled = true; };
    }, [active, settings.showOnNowHome]);

    const thinRecentShowKeys = useMemo(() => {
        // Kotlin's full pass already refilled thin Recently Added rows (enrichThinRecentHubs); only its fast pass leaves them thin.
        if (!isTvShell || settings.mixLibraries || !home) return [] as Array<{ sectionId: string; libraryKey: string }>;
        if ((home as { nativeHome?: boolean }).nativeHome && !home.partial) return [] as Array<{ sectionId: string; libraryKey: string }>;
        const showLibrary = (library?: { type?: string; title?: string }) => {
            const type = String(library?.type || '').toLowerCase();
            if (type === 'show' || type === 'tv') return true;
            return /\btv\b|show/i.test(String(library?.title || ''));
        };
        const libraryForBare = (sectionId: string) => orderedLibraries.find((library) => {
            const bare = String(library.key || '').split('::').pop();
            return bare === sectionId || String(library.key) === sectionId;
        });
        const out: Array<{ sectionId: string; libraryKey: string }> = [];
        const seen = new Set<string>();
        const add = (sectionId: string, count: number) => {
            if (!sectionId || count >= 8 || seen.has(sectionId)) return;
            const library = libraryForBare(sectionId);
            if (!library || !showLibrary(library)) return;
            seen.add(sectionId);
            out.push({ sectionId, libraryKey: String(library.key) });
        };
        for (const hub of plexHubs) {
            if (!isRecentHub(hub)) continue;
            const groups = new Map<string, number>();
            let grouped = true;
            for (const item of hub.items || []) {
                const id = String(item.librarySectionID || '').trim();
                if (!id) {
                    grouped = false;
                    break;
                }
                groups.set(id, (groups.get(id) || 0) + 1);
            }
            if (grouped && groups.size) {
                for (const [id, count] of groups) add(id, count);
                continue;
            }
            const name = String(hub.title || '').match(/recently added\s*(?:in|·)\s+(.+)/i)?.[1]?.trim().toLowerCase();
            if (!name || (hub.items?.length || 0) >= 8) continue;
            const library = orderedLibraries.find((row) => row.title.trim().toLowerCase() === name);
            if (!library || !showLibrary(library)) continue;
            add(String(library.key || '').split('::').pop() || '', hub.items?.length || 0);
        }
        return out;
    }, [home, isTvShell, orderedLibraries, plexHubs, settings.mixLibraries]);

    useEffect(() => {
        if (!active || !thinRecentShowKeys.length) return undefined;
        const pending = thinRecentShowKeys.filter((row) => !recentFillLoadedRef.current.has(row.sectionId));
        if (!pending.length) return undefined;
        pending.forEach((row) => recentFillLoadedRef.current.add(row.sectionId));
        let cancelled = false;
        void Promise.all(pending.map(async (row) => {
            const load = (sort: string) => fetchMediaPlayerLibrary(row.libraryKey, 0, 40, { sort }).catch(() => null);
            const page = (await load('updatedAt:desc')) || (await load('addedAt:desc'));
            const items = Array.isArray(page?.items) ? page.items : [];
            if (!items.length) recentFillLoadedRef.current.delete(row.sectionId);
            return { sectionId: row.sectionId, items };
        })).then((rows) => {
            if (cancelled) {
                rows.forEach((row) => recentFillLoadedRef.current.delete(row.sectionId));
                return;
            }
            setRecentFillBySection((prev) => {
                const next = { ...prev };
                let changed = false;
                for (const row of rows) {
                    if (!row.items.length || next[row.sectionId]?.length) continue;
                    next[row.sectionId] = row.items;
                    changed = true;
                }
                return changed ? next : prev;
            });
        });
        return () => { cancelled = true; };
    }, [active, thinRecentShowKeys]);

    const tvHomeRows = useMemo((): TvHomeRow[] => {
        if ((!isTvShell && !nativePhoneOn) || !home) return [];
        const continueRows: TvHomeRow[] = [];
        const onNowRows: TvHomeRow[] = [];
        const recentRows: TvHomeRow[] = [];
        const cwHub = plexHubs.find(isContinueWatchingHub);
        const cwItems = freezeContinueWatching(
            ((cwHub?.items?.length ? cwHub.items : home.continueWatching) || []).filter((row) => !isMusicPlayerItem(row)),
        );
        if (showContinueWatchingRail && cwItems.length) {
            continueRows.push({
                id: cwHub?.identifier || 'home.continueWatching',
                title: cwHub?.title || t('mediaPlayerPage.continueWatching'),
                items: cwItems.map(withShowPoster),
                aspect: '2/3',
                showProgress: true,
                showRemoveFromContinueWatching: true,
                onViewAll: onOpenHub ? () => onOpenHub(cwHub || {
                    title: t('mediaPlayerPage.continueWatching'),
                    identifier: 'home.continueWatching',
                    items: cwItems,
                    hubKey: '/library/onDeck',
                }) : undefined,
                viewMoreShelf: viewMoreShelfFromHub(cwHub || {
                    identifier: 'home.continueWatching',
                    hubKey: '/library/onDeck',
                    items: cwItems,
                    title: t('mediaPlayerPage.continueWatching'),
                }),
            });
        }
        if (trailersOn && trailerItems.length) {
            continueRows.push({
                id: 'home.trailers',
                title: t('mediaPlayerPage.homeTrailersTitle'),
                items: trailerItems,
                aspect: '16/9',
                // The film or show under each picture, and its tagline (or the season) below that.
                caption: (row: PlayerItem) => ({
                    title: row.title || '',
                    sub: row.trailer?.subtitle || '',
                }),
            });
        }
        if (showWatchlistRail && watchlistItems.length) {
            continueRows.push({
                id: 'home.watchlist',
                title: t('mediaPlayerPage.navWatchlist'),
                items: watchlistItems,
                aspect: '2/3',
                onViewAll: onOpenWatchlist,
                viewMoreShelf: { watchlist: true },
            });
        }
        if (settings.showOnNowHome && onNowItems.length) {
            onNowRows.push({
                id: 'home.onnow',
                title: t('mediaPlayerPage.liveTvOnNow'),
                items: onNowItems,
                // Live airings only have posters.
                aspect: '2/3',
                onViewAll: onOpenLiveTv,
            });
        }
        const becauseHubs = plexHubs.filter(isBecauseYouWatchedHub);
        const others = plexHubs.filter((hub) => !isContinueWatchingHub(hub) && !isBecauseYouWatchedHub(hub));
        const libraryForSection = (sectionId: string) => orderedLibraries.find((library) => {
            const bare = String(library.key || '').split('::').pop();
            return bare === sectionId || String(library.key) === sectionId;
        });
        for (const hub of others) {
            const hero = Boolean(hub.heroRow);
            const recentItems = isRecentHub(hub) && !settings.mixLibraries
                ? hub.items
                : null;
            const recentGroups = new Map<string, PlayerItem[]>();
            if (recentItems) {
                for (const item of recentItems) {
                    const sectionId = String(item.librarySectionID || '').trim();
                    if (!sectionId) {
                        recentGroups.clear();
                        break;
                    }
                    const list = recentGroups.get(sectionId) || [];
                    list.push(item);
                    recentGroups.set(sectionId, list);
                }
            }
            if (recentGroups.size > 1) {
                const order = orderedLibraries
                    .map((library) => String(library.key || '').split('::').pop() || '')
                    .filter((id) => recentGroups.has(id));
                for (const sectionId of recentGroups.keys()) {
                    if (!order.includes(sectionId)) order.push(sectionId);
                }
                for (const sectionId of order) {
                    const library = libraryForSection(sectionId);
                    const base = settings.hideWatchedFromRecents
                        ? hideWatchedPlayerItems(recentGroups.get(sectionId) || [])
                        : (recentGroups.get(sectionId) || []);
                    const extra = settings.hideWatchedFromRecents
                        ? hideWatchedPlayerItems(recentFillBySection[sectionId])
                        : recentFillBySection[sectionId];
                    const items = mergeThinRecentShows(base, extra).map(mapRecentItem);
                    if (!items.length) continue;
                    const title = library
                        ? t('mediaPlayerPage.recentlyAddedIn', { name: library.title })
                        : hub.title;
                    recentRows.push({
                        id: `recent:${sectionId}`,
                        title,
                        items,
                        aspect: library?.type === 'artist' ? 'square' : '2/3',
                        onViewAll: library && onOpenHub ? () => onOpenHub({
                            title,
                            identifier: 'recentlyAdded',
                            items,
                            hubKey: `/library/sections/${library.key}/recentlyAdded`,
                        }) : undefined,
                        viewMoreShelf: library
                            ? { path: `/library/sections/${library.key}/recentlyAdded`, identifier: 'recentlyAdded' }
                            : viewMoreShelfFromHub(hub),
                    });
                }
                continue;
            }
            const recentSectionId = recentGroups.size === 1
                ? ([...recentGroups.keys()][0] || '')
                : '';
            const titledLibrary = !recentSectionId && isRecentHub(hub)
                ? orderedLibraries.find((row) => row.title.trim().toLowerCase() === String(hub.title || '').match(/recently added\s*(?:in|·)\s+(.+)/i)?.[1]?.trim().toLowerCase())
                : undefined;
            const fillSectionId = recentSectionId || (titledLibrary ? (String(titledLibrary.key || '').split('::').pop() || '') : '');
            const recentBase = isRecentHub(hub)
                ? (settings.hideWatchedFromRecents ? hideWatchedPlayerItems(hub.items) : hub.items)
                : hub.items;
            const recentExtra = fillSectionId
                ? (settings.hideWatchedFromRecents
                    ? hideWatchedPlayerItems(recentFillBySection[fillSectionId])
                    : recentFillBySection[fillSectionId])
                : undefined;
            recentRows.push({
                id: hub.identifier || `hub:${hub.title}`,
                title: hub.title,
                items: hero
                    ? hub.items.map(heroRowCardItem)
                    : (isRecentHub(hub)
                        ? mergeThinRecentShows(recentBase, recentExtra).map(mapRecentItem)
                        : hub.items),
                aspect: hero
                    ? '16/9'
                    : (classifyPlayerHomeHub(hub) === 'artist' || hub.items.every((row) => isMusicPlayerItem(row))
                        ? 'square'
                        : '2/3'),
                onViewAll: (hub.hubKey || hub.collectionRatingKey || hub.playlistRatingKey) && onOpenHub
                    ? () => onOpenHub(hub)
                    : undefined,
                viewMoreShelf: viewMoreShelfFromHub(hub),
            });
        }
        if (!others.some(isRecentHub)) {
            for (const row of recentRails) {
                recentRows.push({
                    id: row.id,
                    title: row.title,
                    items: row.items,
                    aspect: row.id === 'recent:artist' || row.items.every((item) => isMusicPlayerItem(item))
                        ? 'square'
                        : '2/3',
                    onViewAll: row.hubKey && onOpenHub ? () => onOpenHub({
                        title: row.title,
                        identifier: row.identifier || 'recentlyAdded',
                        items: row.items,
                        hubKey: row.hubKey,
                    }) : undefined,
                    viewMoreShelf: row.hubKey
                        ? { path: row.hubKey, identifier: row.identifier || 'recentlyAdded' }
                        : null,
                });
            }
        }
        if (settings.showBecauseYouWatched) {
            for (const hub of becauseHubs) {
                recentRows.push({
                    id: hub.identifier || `hub:${hub.title}`,
                    title: hub.title,
                    items: hub.items,
                    aspect: '2/3',
                    onViewAll: (hub.hubKey || hub.collectionRatingKey || hub.playlistRatingKey) && onOpenHub
                        ? () => onOpenHub(hub)
                        : undefined,
                    viewMoreShelf: viewMoreShelfFromHub(hub),
                });
            }
        }
        // Plex's combined Recently Added row is split per library above ("Recently Added in
        // Movies", "… in Movies - Misc"), and the same libraries' own pinned Recently Added
        // rows carry those titles too. Keep the first row per title so neither shows twice.
        const seenRecentTitles = new Set<string>();
        const uniqueRecentRows = recentRows.filter((row) => {
            if (!/recent/i.test(`${row.id} ${row.title}`)) return true;
            const title = row.title.trim().toLowerCase();
            if (seenRecentTitles.has(title)) return false;
            seenRecentTitles.add(title);
            return true;
        });
        // Splitting Plex's combined Recently Added row lands every library's row in one spot.
        // Re-rank the finished list so each library's rows sit where Library order puts them
        // (same ranking the pinned rows already get; rows are not fetched any differently).
        const rankedRecentRows = applyLibraryNavOrderToHubs(
            uniqueRecentRows.map((row) => ({
                row,
                identifier: row.id,
                title: row.title,
                hubKey: row.viewMoreShelf?.path || null,
                items: row.items,
            })),
            orderedLibraries,
            libraryNavOrder,
        ).map((entry) => entry.row);
        const buckets: Record<string, TvHomeRow[]> = {
            continueWatching: continueRows,
            onNow: onNowRows,
            recents: rankedRecentRows,
        };
        // Native phone Home: the name and "S1 • E1" / "rating • resolution" under each poster, like the web phone Home.
        const phoneCaption = (item: PlayerItem) => {
            if (item.heroCard) return { title: '', sub: '' };
            const [title, sub] = phoneCaptionLines(item);
            // "Premieres Today" etc. in the accent colour, when the New Season setting is on (posters only, like the web).
            const note = settings.showNewSeasonBadge ? premiereLineText(newSeasonInfo(item), t) : '';
            return { title: title || '', sub: sub || '', note };
        };
        return applyHomeRowOrder(['continueWatching', 'onNow', 'recents'], settings.homeRowOrder)
            .flatMap((id) => buckets[id] || [])
            .filter((row) => row.items.length)
            .map((row) => (nativePhoneOn && !isTvShell && !row.caption ? { ...row, caption: phoneCaption } : row));
    }, [
        home,
        isTvShell,
        nativePhoneOn,
        settings.showNewSeasonBadge,
        t,
        onOpenHub,
        onOpenWatchlist,
        onOpenLiveTv,
        freezeContinueWatching,
        mapRecentItem,
        orderedLibraries,
        plexHubs,
        recentRails,
        settings.mixLibraries,
        recentFillBySection,
        settings.hideWatchedFromRecents,
        settings.showBecauseYouWatched,
        showContinueWatchingRail,
        showWatchlistRail,
        t,
        watchlistItems,
        trailerItems,
        trailersOn,
        onNowItems,
        settings.showOnNowHome,
        settings.homeRowOrder,
        libraryNavOrder,
    ]);

    const searchGroups = useMemo(() => {
        const people: PlayerItem[] = [];
        const shows: PlayerItem[] = [];
        const movies: PlayerItem[] = [];
        const episodes: PlayerItem[] = [];
        const artists: PlayerItem[] = [];
        const albums: PlayerItem[] = [];
        const songs: PlayerItem[] = [];
        const more: PlayerItem[] = [];
        for (const row of results) {
            if (row.type === 'person') people.push(row);
            else if (row.type === 'show') shows.push(row);
            else if (row.type === 'movie') movies.push(row);
            else if (row.type === 'episode') episodes.push(row);
            else if (row.type === 'artist') artists.push(row);
            else if (row.type === 'album') albums.push(row);
            else if (row.type === 'track') songs.push(row);
            else more.push(row);
        }
        episodes.sort((a, b) => {
            const showA = String(a.showTitle || '').toLowerCase();
            const showB = String(b.showTitle || '').toLowerCase();
            if (showA !== showB) return showA < showB ? -1 : 1;
            const seasonA = Number(a.parentIndex);
            const seasonB = Number(b.parentIndex);
            const seasonRank = (value: number) => (Number.isFinite(value) && value > 0 ? value : 9999);
            if (seasonRank(seasonA) !== seasonRank(seasonB)) return seasonRank(seasonA) - seasonRank(seasonB);
            const episodeA = Number(a.index);
            const episodeB = Number(b.index);
            const episodeRank = (value: number) => (Number.isFinite(value) && value > 0 ? value : 9999);
            if (episodeRank(episodeA) !== episodeRank(episodeB)) return episodeRank(episodeA) - episodeRank(episodeB);
            const titleA = String(a.episodeTitle || a.title || '').toLowerCase();
            const titleB = String(b.episodeTitle || b.title || '').toLowerCase();
            if (titleA !== titleB) return titleA < titleB ? -1 : 1;
            return 0;
        });
        return [
            { id: 'show', title: t('mediaPlayerPage.searchShows'), items: shows, aspect: '2/3' as const },
            { id: 'movie', title: t('mediaPlayerPage.searchMovies'), items: movies, aspect: '2/3' as const },
            { id: 'person', title: t('mediaPlayerPage.searchPeople'), items: people, aspect: '2/3' as const },
            // Music: artists, albums and songs each get their own square row.
            { id: 'artist', title: t('mediaPlayerPage.searchArtists'), items: artists, aspect: 'square' as const },
            { id: 'album', title: t('mediaPlayerPage.searchAlbums'), items: albums, aspect: 'square' as const },
            { id: 'track', title: t('mediaPlayerPage.searchSongs'), items: songs, aspect: 'square' as const },
            // Episodes (often dozens) sit near the bottom so they do not push everything else down.
            { id: 'episode', title: t('mediaPlayerPage.searchEpisodes'), items: episodes, aspect: '16/9' as const },
            { id: 'more', title: t('mediaPlayerPage.searchMore'), items: more, aspect: '2/3' as const },
        ].filter((group) => group.items.length);
    }, [results, t]);

    const searchNativeItems = useMemo(() => {
        const out: Record<string, DetailRailItem[]> = {};
        for (const group of searchGroups) {
            if (group.id === 'person') {
                // People are round cast photos (as on title pages); no photo shows the cast placeholder.
                out[group.id] = group.items.map((row): DetailRailItem => ({
                    key: String(row.ratingKey),
                    img: row.thumb ? nativeAbsoluteUrl(plexImageUrl(row.thumb, 240, 240, { quality: 60 })) : '',
                    title: row.title || '',
                    sub: '',
                }));
                continue;
            }
            out[group.id] = group.items.map((row): DetailRailItem => ({
                key: String(row.ratingKey),
                img: nativeCardImage(row, group.aspect),
                title: row.title || '',
                // Songs: the artist (and album) under the title; albums: the artist and year.
                sub: row.type === 'track'
                    ? [row.showTitle, row.seasonTitle].filter(Boolean).join(' · ')
                    : row.type === 'album'
                        ? [row.showTitle, row.year ? String(row.year) : ''].filter(Boolean).join(' · ')
                        : [row.year ? String(row.year) : '', searchQualityNote(row)].filter(Boolean).join(' · '),
                progress: 0,
                watched: row.watched === true,
            }));
        }
        return out;
    }, [searchGroups]);

    const hasRails = useMemo(() => (
        !!home && (
            plexHubs.length
            || (showContinueWatchingRail && home.continueWatching.length)
            || recentRails.some((row) => row.items.length)
        )
    ), [home, plexHubs, recentRails, showContinueWatchingRail]);

    const [tvRowIndex, setTvRowIndex] = useState(0);
    const [tvRowDir, setTvRowDir] = useState<'up' | 'down' | null>(null);
    /** Focus key lives in a ref so Left/Right does not re-render the row stack. */
    const tvFocusKeyRef = useRef('');
    const tvRowIndexRef = useRef(0);
    const tvRowsRef = useRef(tvHomeRows);
    const tvRowFocusRef = useRef<Record<string, string>>({});
    /** Sidebar Home starts on the first poster. Back from a title keeps the open card. */
    const landOnFirstRef = useRef(true);
    tvRowIndexRef.current = tvRowIndex;
    tvRowsRef.current = tvHomeRows;
    const noteTvFocusKey = useCallback((key: string) => {
        const next = String(key || '').trim();
        if (!next) return;
        tvFocusKeyRef.current = next;
        if (landOnFirstRef.current) return;
        const row = tvRowsRef.current[tvRowIndexRef.current];
        if (row?.id) tvRowFocusRef.current[row.id] = next;
    }, []);

    const clearHomeRowHighlights = () => {
        const ids = tvRowsRef.current.map((row) => row.id);
        tvRowFocusRef.current = {};
        forgetHomePosterFocus(ids);
        landOnFirstRef.current = true;
    };

    useEffect(() => {
        const onHomeReset = () => {
            setQuery('');
            setResults([]);
            setSearching(false);
            setSearchActive(false);
            searchRef.current?.blur();
            // Sidebar Home (or Back-to-home) while already on Home → first poster of the first row.
            clearHomeRowHighlights();
            landOnFirstRef.current = false;
            setTvRowDir(null);
            setTvRowIndex(0);
            tvFocusKeyRef.current = '';
            const firstRow = tvRowsRef.current[0];
            const firstKey = String(firstRow?.items?.[0]?.ratingKey || '').trim();
            if (firstRow?.id && firstKey) {
                tvFocusKeyRef.current = firstKey;
                tvRowFocusRef.current[firstRow.id] = firstKey;
                rememberTvFocusKey(firstKey, PLAYER_APP_BASE);
            }
            const scroller = document.getElementById(PLAYER_SCROLL_ID);
            if (scroller) {
                try {
                    scroller.scrollTo({ top: 0, behavior: 'auto' });
                } catch {
                    scroller.scrollTop = 0;
                }
            }
            let attempts = 0;
            const focusTop = () => {
                const stage = visibleHomeStage();
                const rail = stage?.querySelector<HTMLElement>('.player-home-stage-rail');
                const match = firstKey && rail
                    ? rail.querySelector<HTMLElement>(`[data-tv-poster-btn="1"][data-tv-key="${CSS.escape(firstKey)}"]`)
                    : null;
                const btn = match || rail?.querySelector<HTMLElement>('[data-tv-poster-btn="1"]');
                if (btn) {
                    try {
                        btn.focus({ preventScroll: true });
                    } catch {
                        btn.focus();
                    }
                    pinTvRailItemToSlot(btn);
                    return;
                }
                if (attempts++ < 24) window.setTimeout(focusTop, 16);
            };
            window.requestAnimationFrame(focusTop);
            window.setTimeout(focusTop, 40);
        };
        window.addEventListener(PLAYER_HOME_RESET_EVENT, onHomeReset);
        return () => window.removeEventListener(PLAYER_HOME_RESET_EVENT, onHomeReset);
    }, []);

    const tvStage = isTvShell && !searchActive;
    // Stable rows for the memoised stack: Left/Right billboard focus stays in TvHomeBillboard,
    // so this array must not be rebuilt on every poster move.
    const tvStackRows = useMemo(() => tvHomeRows.map((row) => ({
        ...row,
        viewAllLabel: row.onViewAll ? t('common.viewMore') : undefined,
    })), [tvHomeRows, t]);
    // Native Home (test): on Android TV the backdrop and poster rows are drawn by NativeHomeView, UNDER
    // this page. The page turns transparent and keeps drawing the sidebar, clock and billboard details
    // (so they stay identical); native reports where focus is and this page follows.
    const [nativeHomeFlag, setNativeHomeFlag] = useState(() => readPerfFlags().nativeHome);
    useEffect(() => {
        const onFlags = () => setNativeHomeFlag(readPerfFlags().nativeHome);
        window.addEventListener(PERF_FLAGS_EVENT, onFlags);
        return () => window.removeEventListener(PERF_FLAGS_EVENT, onFlags);
    }, []);
    const nativeHomeOn = isTvShell && nativeHomeFlag && isNativeHomeSupported();
    // Native phone Home: show the rows while Home is the visible page, hide them for anything else.
    const [phoneNavOpen, setPhoneNavOpen] = useState(false);
    useEffect(() => {
        if (!nativePhoneOn) return undefined;
        const root = document.documentElement;
        const read = () => setPhoneNavOpen(Boolean(document.querySelector('.player-phone-nav-panel, [data-tv-item-menu="1"], [role="dialog"]')) || root.dataset.phoneNavOpen === '1');
        const observer = new MutationObserver(read);
        observer.observe(document.body, { childList: true, subtree: true });
        read();
        return () => observer.disconnect();
    }, [nativePhoneOn]);
    const nativePhoneShowing = nativePhoneOn && active && !searchActive && !phoneNavOpen && tvHomeRows.length > 0;
    useEffect(() => {
        if (!nativePhoneShowing) {
            // While searching, the search results below own the native view.
            if (nativePhoneOn && !searchActive) void nativePhoneHomeHide();
            return undefined;
        }
        const payload = buildNativeHomePayload(tvHomeRows, TV_FLOOR_RGB, '247 198 0', t('common.viewMore'), settings.watchedTickPosition);
        // The header may still be laying out: measure again once it has.
        void nativePhoneHomeShow(payload);
        const timer = window.setTimeout(() => void nativePhoneHomeShow(payload), 300);
        return () => window.clearTimeout(timer);
    }, [nativePhoneShowing, nativePhoneOn, searchActive, tvHomeRows, t, settings.watchedTickPosition]);
    // Native phone search: the results rows (posters with a title) under the page's own search box.
    const searchRowsRef = useRef<Array<{ id: string; items: PlayerItem[] }>>([]);
    const openFromSearchRef = useRef<(item: PlayerItem) => void>(() => undefined);
    const nativeSearchShowing = nativePhoneOn && active && searchActive && !phoneNavOpen && query.trim().length >= 2 && searchGroups.length > 0;
    useEffect(() => {
        if (!nativePhoneOn || !searchActive) return undefined;
        if (!nativeSearchShowing) {
            void nativePhoneHomeHide();
            return undefined;
        }
        const rows = searchGroups.map((group) => ({
            id: `search:${group.id}`,
            title: group.title,
            items: group.items,
            aspect: group.aspect,
            round: group.id === 'person',
            caption: (row: PlayerItem) => ({
                title: row.title || '',
                sub: group.id === 'person' ? '' : row.type === 'track'
                    ? [row.showTitle, row.seasonTitle].filter(Boolean).join(' · ')
                    : row.type === 'album'
                        ? [row.showTitle, row.year ? String(row.year) : ''].filter(Boolean).join(' · ')
                        : [row.year ? String(row.year) : '', searchQualityNote(row)].filter(Boolean).join(' · '),
            }),
        }));
        searchRowsRef.current = rows;
        const payload = buildNativeHomePayload(rows, TV_FLOOR_RGB, '247 198 0', t('common.viewMore'), settings.watchedTickPosition);
        const draw = () => {
            const input = document.getElementById(PLAYER_SEARCH_INPUT_ID);
            const bottom = input ? (input.parentElement || input).getBoundingClientRect().bottom + 10 : 0;
            void nativePhoneHomeShow(payload, Math.round(bottom * (window.devicePixelRatio || 1)));
        };
        draw();
        const timer = window.setTimeout(draw, 300);
        return () => window.clearTimeout(timer);
    }, [nativeSearchShowing, nativePhoneOn, searchActive, searchGroups, t, settings.watchedTickPosition]);
    useEffect(() => {
        if (!nativePhoneOn) return undefined;
        const off = onNativePhoneHomeOpen((data) => {
            if (String(data.rowId || '').startsWith('search:')) {
                const hit = searchRowsRef.current.find((candidate) => candidate.id === data.rowId)
                    ?.items.find((candidate) => String(candidate.ratingKey || '') === data.key);
                if (hit) openFromSearchRef.current(hit);
                return;
            }
            const row = nativeRowsRef.current.find((candidate) => candidate.id === data.rowId);
            if (String(data.key || '').startsWith('view-more:')) {
                row?.onViewAll?.();
                return;
            }
            const item = row?.items.find((candidate) => String(candidate.ratingKey || '') === data.key);
            if (!row || !item) return;
            const actions = nativeActionsRef.current;
            if (row.showRemoveFromContinueWatching) actions.openContinueItem(item);
            else actions.openItemOrTune(item);
        });
        return () => {
            off();
            void nativePhoneHomeHide();
        };
    }, [nativePhoneOn]);
    useEffect(() => {
        if (!nativePhoneOn) return undefined;
        return onNativePhoneHomeOpen((data) => {
            const key = String(data.key || '');
            if (!key || key.startsWith('view-more:')) return;
            const rows = String(data.rowId || '').startsWith('search:') ? searchRowsRef.current : nativeRowsRef.current;
            const row = rows.find((candidate) => candidate.id === data.rowId);
            const item = row?.items.find((candidate) => String(candidate.ratingKey || '') === key);
            if (!row || !item || item.type === 'collection' || item.type === 'artist' || item.type === 'album' || item.type === 'playlist' || item.type === 'person') return;
            setPhoneMenu((prev) => ({ item, remove: Boolean((row as { showRemoveFromContinueWatching?: boolean }).showRemoveFromContinueWatching), seq: (prev?.seq || 0) + 1 }));
        }, 'longPress');
    }, [nativePhoneOn]);
    const nativeHomeShowing = nativeHomeOn && active && !searchActive && tvHomeRows.length > 0;
    const nativeRowsRef = useRef(tvHomeRows);
    nativeRowsRef.current = tvHomeRows;
    // Long press on a native phone poster: the same item menu the web poster opens, hosted once here because the
    // native rows have no web posters behind them.
    const [phoneMenu, setPhoneMenu] = useState<{ item: PlayerItem; remove: boolean; seq: number } | null>(null);
    const phoneMenuRef = useRef<PlayerItemMenuHandle | null>(null);
    useEffect(() => {
        if (!phoneMenu) return;
        const id = window.setTimeout(() => phoneMenuRef.current?.openAt(), 0);
        return () => window.clearTimeout(id);
    }, [phoneMenu]);
    const nativeActionsRef = useRef({ openContinueItem, openItemOrTune });
    nativeActionsRef.current = { openContinueItem, openItemOrTune };
    const nativeShownRef = useRef(false);
    const nativeShowingNowRef = useRef(false);
    nativeShowingNowRef.current = nativeHomeShowing;
    const nativePayloadRef = useRef('');
    const nativeRowOrderRef = useRef(new Map<string, string[]>());
    useEffect(() => {
        if (!nativeHomeShowing) {
            if (nativeShownRef.current) {
                nativeShownRef.current = false;
                void nativeHomeHide('home').then((hidden) => {
                    // A library's Recommended page took the native view over: it is not ours to clear.
                    if (!hidden) return;
                    setNativeHomeStageClear(false);
                    // Handing the remote from the native rows back to the page clears whatever the new screen had
                    // just focused (a library's first tab): put its focus back.
                    window.setTimeout(() => {
                        const focused = document.activeElement as HTMLElement | null;
                        const idle = !focused || focused === document.body || focused === document.documentElement
                            || focused.id === 'root';
                        const here = String(window.location.pathname || '').replace(/\/+$/, '') || '/';
                        if (idle && here !== PLAYER_APP_BASE && here !== '/') restoreTvFocusWhenReady();
                    }, 60);
                });
            }
            return;
        }
        const firstShow = !nativeShownRef.current;
        nativeDetailsHandOverToHome();
        nativeShownRef.current = true;
        setNativeHomeStageClear(true);
        // Same rows as last time: leave the native lists alone (a rebind resets their scroll and focus).
        // A row that comes back with the same titles in another order (a random-order row re-shuffled by a
        // refresh) keeps the order it already shows. A fresh Home (first show) takes the new order.
        if (firstShow) nativeRowOrderRef.current = new Map();
        const orders = nativeRowOrderRef.current;
        const stableRows = tvHomeRows.map((row) => {
            const keys = row.items.map((item) => String(item.ratingKey || ''));
            const prev = orders.get(row.id);
            let items = row.items;
            if (prev && prev.length === keys.length && prev.every((key) => keys.includes(key))) {
                const rank = new Map(prev.map((key, index) => [key, index]));
                items = [...row.items].sort((x, y) => (rank.get(String(x.ratingKey || '')) ?? 0) - (rank.get(String(y.ratingKey || '')) ?? 0));
            }
            orders.set(row.id, items.map((item) => String(item.ratingKey || '')));
            return items === row.items ? row : { ...row, items };
        });
        const payloadJson = buildNativeHomePayload(stableRows, TV_FLOOR_RGB, '247 198 0', t('common.viewMore'), settings.watchedTickPosition);
        if (!firstShow && payloadJson === nativePayloadRef.current) return;
        nativePayloadRef.current = payloadJson;
        void nativeHomeShow(payloadJson, firstShow).then((shown) => {
            if (!shown || !firstShow) return;
            // Back from a title: if the page ended up holding the remote with nothing focused (the title's views let
            // go after the rows took it), hand it to the rows so Home never sits with no focus.
            const reclaim = () => {
                if (!nativeShowingNowRef.current || !document.hasFocus()) return;
                if (document.documentElement.getAttribute('data-tv-nav-open') === '1') return;
                const active = document.activeElement as HTMLElement | null;
                // The sidebar, a menu or a dialog legitimately hold the remote; anything else on Home belongs to the rows.
                if (active?.closest?.('[data-tv-nav-root="1"], [role="dialog"], [data-tv-item-menu="1"], [data-tv-whats-new="1"]')) return;
                void nativeHomeFocusRows();
            };
            window.setTimeout(reclaim, 250);
            window.setTimeout(reclaim, 700);
        });
    }, [nativeHomeShowing, tvHomeRows, t, settings.watchedTickPosition, settings.spoilerShows, settings.detailsArtworkTint]);
    useEffect(() => {
        if (!nativeHomeOn) return undefined;
        const find = (data: NativeHomeEventData) => {
            const row = nativeRowsRef.current.find((candidate) => candidate.id === data.rowId);
            const item = row?.items.find((candidate) => String(candidate.ratingKey || '') === data.key);
            return row && item ? { row, item } : null;
        };
        // Another screen (a library's Recommended page) may own the native view while Home sits kept alive.
        const offOpen = onNativeHomeEvent('open', (data) => {
            if (!nativeShowingNowRef.current) return;
            if (String(data.key || '').startsWith('view-more:')) {
                nativeRowsRef.current.find((candidate) => candidate.id === data.rowId)?.onViewAll?.();
                return;
            }
            const hit = find(data);
            if (!hit) return;
            const actions = nativeActionsRef.current;
            if (hit.row.showRemoveFromContinueWatching) actions.openContinueItem(hit.item);
            else actions.openItemOrTune(hit.item);
        });
        const offFocus = onNativeHomeEvent('focus', (data) => {
            if (!nativeShowingNowRef.current) return;
            const rows = nativeRowsRef.current;
            const index = rows.findIndex((candidate) => candidate.id === data.rowId);
            if (index < 0) return;
            const key = String(data.key || '');
            if (key.startsWith('view-more:')) return;
            tvFocusKeyRef.current = key;
            lastNativeHomeFocusKey = key;
            tvRowFocusRef.current[rows[index].id] = key;
            landOnFirstRef.current = false;
            if (index !== tvRowIndexRef.current) {
                setTvRowDir(index > tvRowIndexRef.current ? 'down' : 'up');
                setTvRowIndex(index);
            }
            window.dispatchEvent(new CustomEvent(NATIVE_HOME_FOCUS_EVENT, { detail: { key, rowId: data.rowId } }));
        });
        // The fade colour follows the artwork on the web Home; the native backdrop takes the same colour.
        const onSurface = (event: Event) => {
            const rgb = String((event as CustomEvent).detail || '');
            if (rgb) void nativeHomeSetSurface(rgb);
        };
        window.addEventListener(HOME_SURFACE_EVENT, onSurface);
        const offLong = onNativeHomeEvent('longPress', (data) => {
            if (!nativeShowingNowRef.current) return;
            // Same menu the web poster opens on a long Select. The page asks for it at once; native keeps the
            // held key until it is released, then hands the remote to the menu. The poster may still be
            // mounting (the row just came into view), so look for it for a moment.
            const key = String(data.key || '');
            if (!key || key.startsWith('view-more:')) return;
            const started = Date.now();
            const tryOpen = () => {
                const poster = Array.from(document.querySelectorAll<HTMLElement>('.player-home-stage [data-tv-poster-btn="1"]'))
                    .find((el) => el.getAttribute('data-tv-key') === key);
                if (poster) {
                    const detail = { ratingKey: key, poster, handled: false };
                    window.dispatchEvent(new CustomEvent('smp-tv-poster-menu', { detail }));
                    return;
                }
                if (Date.now() - started < 1500) window.setTimeout(tryOpen, 50);
            };
            tryOpen();
        });
        const offBack = onNativeHomeEvent('back', () => {
            if (!nativeShowingNowRef.current) return;
            const handled = typeof window.__SMP_HANDLE_BACK__ === 'function' && window.__SMP_HANDLE_BACK__();
            if (!handled) void nativeHomeExitApp();
        });
        // Native key presses never reach the page, so tell its idle timer (screensaver) someone is here.
        const offActivity = onNativeHomeEvent('activity', () => {
            window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Unidentified', keyCode: 0, cancelable: true }));
        });
        // The held Select ended and the page has the remote: let the menu that opened take its first item
        // (it waits for a key-up, which native swallowed).
        const offHoldEnd = onNativeHomeEvent('holdEnd', () => {
            if (document.documentElement.dataset.nativeMenu === '1') return; // the native menu holds the keys
            if (!nativeShowingNowRef.current) return;
            void nativeHomeReleaseFocus().then(() => {
                window.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', keyCode: 13, cancelable: true }));
            });
        });
        // Up on the first row: nothing sits above Home's rows, so the keys go straight back (focus is never lost).
        const offUp = onNativeHomeEvent('edgeUp', () => {
            if (!nativeShowingNowRef.current) return;
            // Music playing in the background: Up from the top row lands on its widget.
            const npCard = document.querySelector<HTMLElement>('[data-np-root="1"] [data-np="open"]');
            if (npCard) {
                void nativeHomeReleaseFocus().then(() => {
                    try {
                        npCard.focus({ preventScroll: true });
                    } catch {
                        npCard.focus();
                    }
                });
                return;
            }
            void nativeHomeFocusRows();
        });
        const offEdge = onNativeHomeEvent('edgeLeft', () => {
            if (!nativeShowingNowRef.current) return;
            // Same as Left on the first poster of the web Home: open the sidebar.
            openTvSideNav();
        });
        // Right from the sidebar lands on a (invisible) web poster: hand the keys back to the native rows.
        const onFocusIn = (event: FocusEvent) => {
            const target = event.target as HTMLElement | null;
            if (!target?.closest?.('.player-home-stage-rail [data-tv-poster-btn="1"]')) return;
            if (!nativeShowingNowRef.current) return;
            if (document.querySelector(TV_OVERLAY_OPEN)) return;
            try {
                target.blur();
            } catch {
                /* ignore */
            }
            void nativeHomeFocusRows();
        };
        document.addEventListener('focusin', onFocusIn, true);
        // Back from a title, or closing the sidebar, leaves the page with nothing focused: give the keys
        // back to the native rows so a poster is always selected.
        let reclaimTimer = 0;
        let lateReclaimTimers: number[] = [];
        const reclaimNow = () => {
            // Leaving Home (a library, a title): the rows are on their way out, do not pull the keys back.
            if (!nativeShownRef.current || !nativeShowingNowRef.current) return;
            const root = document.documentElement;
            if (root.getAttribute('data-tv-nav-open') === '1') return;
            if (document.querySelector(TV_OVERLAY_OPEN)) return;
            const focused = document.activeElement as HTMLElement | null;
            const idle = !focused || focused === document.body || focused === root
                || !!focused.closest?.('.player-home-stage-rail [data-tv-poster-btn="1"]')
                // The sidebar just closed: its item may still hold focus for a moment.
                || !!focused.closest?.('[data-tv-nav-root="1"]')
                // Right from the sidebar can land on a plain, non-interactive wrapper (nothing to select there):
                // that is as good as nothing focused, and left the Trailers row with no highlighted poster.
                || !focused.matches?.('button, a, input, select, textarea, video, [tabindex], [role="button"], [contenteditable="true"]');
            if (!idle) return;
            void nativeHomeFocusRows();
        };
        const reclaim = () => {
            window.clearTimeout(reclaimTimer);
            reclaimTimer = window.setTimeout(() => {
                reclaimNow();
                reclaimTimer = window.setTimeout(reclaimNow, 350);
                // A slow TV can take longer than that to finish closing the sidebar (and the rows to take the remote
                // back): keep checking for a moment. reclaimNow only acts while nothing real holds focus.
                lateReclaimTimers.forEach((id) => window.clearTimeout(id));
                lateReclaimTimers = [800, 1500, 2600].map((ms) => window.setTimeout(reclaimNow, ms));
            }, 70);
        };
        document.addEventListener('focusout', reclaim, true);
        // Sidebar open: the rows must not keep Android focus (they would scroll behind it and the sidebar would not
        // light up). Native lets go and the page takes the remote; the sidebar item is focused once that is done.
        let blockedNow = false;
        const syncBlocked = () => {
            const open = document.documentElement.dataset.tvNavOpen === '1';
            if (!nativeShowingNowRef.current || nativeHomeOwner() !== 'home') {
                // Another screen owns the native view now; only let go of what Home left blocked / shifted.
                if (blockedNow && !open) {
                    blockedNow = false;
                    void nativeHomeSetShift(0);
                    void nativeHomeSetBlocked(false);
                }
                return;
            }
            // Only on a real open/close: the sidebar re-sets its flag while it opens, and acting on every
            // write made the two fight over focus.
            if (open === blockedNow) return;
            blockedNow = open;
            void nativeHomeSetShift(open && document.documentElement.getAttribute('data-tv-nav-icons') !== '1' ? 235 : 0);
            void nativeHomeSetBlocked(open).then(() => {
                if (open && !document.activeElement?.closest?.('[data-tv-nav-root="1"]')) openTvSideNav();
            });
        };
        const blockObserver = new MutationObserver(syncBlocked);
        blockObserver.observe(document.documentElement, { attributes: true, attributeFilter: ['data-tv-nav-open'] });
        const navObserver = new MutationObserver(reclaim);
        navObserver.observe(document.documentElement, { attributes: true, attributeFilter: ['data-tv-nav-open'] });
        return () => {
            document.removeEventListener('focusin', onFocusIn, true);
            offOpen();
            offFocus();
            offBack();
            offLong();
            window.removeEventListener(HOME_SURFACE_EVENT, onSurface);
            offEdge();
            offUp();
            offHoldEnd();
            offActivity();
            document.removeEventListener('focusout', reclaim, true);
            lateReclaimTimers.forEach((id) => window.clearTimeout(id));
            navObserver.disconnect();
            blockObserver.disconnect();
            void nativeHomeSetBlocked(false);
            void nativeHomeSetShift(0);
            window.clearTimeout(reclaimTimer);
        };
    }, [nativeHomeOn]);
    useEffect(() => () => {
        void nativeHomeHide('home').then((hidden) => {
            if (hidden) setNativeHomeStageClear(false);
        });
    }, []);
    const tvRowSafeIndex = Math.min(tvRowIndex, Math.max(0, tvHomeRows.length - 1));
    const tvActiveRow = tvHomeRows[tvRowSafeIndex] || null;
    // TV Home shares one open handler across its rows; a press lands on the active row, so when that
    // is Continue Watching it gets the tap-to-resume behaviour too.
    const tvActiveIsContinue = Boolean(tvActiveRow?.showRemoveFromContinueWatching);
    const openTvItem = useCallback(
        (item: PlayerItem) => (tvActiveIsContinue ? openContinueItem(item) : openItemOrTune(item)),
        [tvActiveIsContinue, openContinueItem, openItemOrTune],
    );
    useEffect(() => {
        if (!tvStage || !active) return undefined;
        // Neighbour backdrops and poster warming decode big images. Wait until the row
        // change has settled so it isn't competing with them on a slow TV stick.
        // Do not depend on the focused title: Left/Right must not re-queue whole-row warms.
        const timer = window.setTimeout(() => {
            const prev = tvHomeRows[tvRowSafeIndex - 1];
            const next = tvHomeRows[tvRowSafeIndex + 1];
            const neighbors = [
                playerItemBackdropUrl(next?.items?.[0]),
                playerItemBackdropUrl(next?.items?.[1]),
                playerItemBackdropUrl(prev?.items?.[0]),
                playerItemBackdropUrl(prev?.items?.[1]),
            ];
            pinTvNeighborBackdrops(neighbors);
            const nextFirst = playerItemBackdropUrl(next?.items?.[0]);
            if (nextFirst) warmPlayerBackdrop(nextFirst, true);
            if (tvHomeRows.length) prefetchHomeRowPosters(tvHomeRows, tvRowSafeIndex);
        }, 450);
        return () => window.clearTimeout(timer);
    }, [active, tvRowSafeIndex, tvActiveRow?.id, tvStage, tvHomeRows]);

    // Rows are on screen: let the remote land the focus ring on the first card if nothing
    // has it yet. Next frame, so the cards exist when it looks for them.
    const tvHasRows = tvHomeRows.length > 0;
    // Home now fills in two passes (fast rows, then the full list), and the second pass can replace the
    // card that held the ring. Re-announce whenever the set of rows changes; the remote ignores it while
    // something already has focus.
    const tvRowsSignature = tvHomeRows.map((row) => row.id).join('|');
    useEffect(() => {
        if (!tvStage || !active || !tvHasRows) return undefined;
        const raf = window.requestAnimationFrame(() => window.dispatchEvent(new Event(PLAYER_TV_HOME_READY_EVENT)));
        return () => window.cancelAnimationFrame(raf);
    }, [active, tvHasRows, tvStage, tvRowsSignature]);

    useEffect(() => {
        if (tvRowIndex >= tvHomeRows.length && tvHomeRows.length) setTvRowIndex(0);
    }, [tvHomeRows.length, tvRowIndex]);

    useEffect(() => {
        // Keep-alive Home must not steal Library Recommended row events.
        if (!tvStage || !active) return undefined;
        let lastRowMoveAt = 0;
        const onRow = (event: Event) => {
            const dir = (event as CustomEvent<{ dir?: 'up' | 'down' }>).detail?.dir;
            const rows = tvRowsRef.current;
            if (!rows.length || (dir !== 'down' && dir !== 'up')) return;
            // Holding Up/Down: a steady pace (like Plex) instead of queuing every key repeat
            // behind re-renders. Extra repeats inside the window are simply dropped.
            const now = performance.now();
            if (now - lastRowMoveAt < TV_ROW_REPEAT_MS) return;
            lastRowMoveAt = now;
            const current = tvRowIndexRef.current;
            const next = dir === 'down'
                ? Math.min(rows.length - 1, current + 1)
                : Math.max(0, current - 1);
            const prev = rows[current];
            // The ref lags the remote (debounced); the focused poster is the truth.
            const liveKey = String((document.activeElement as HTMLElement | null)?.closest?.('[data-tv-key]')?.getAttribute('data-tv-key') || '').trim();
            const focusKey = liveKey && prev?.items.some((item) => String(item.ratingKey || '') === liveKey)
                ? liveKey
                : tvFocusKeyRef.current;
            if (prev && focusKey && !landOnFirstRef.current) {
                tvRowFocusRef.current[prev.id] = focusKey;
            }
            landOnFirstRef.current = false;
            if (next !== current) {
                setTvRowDir(dir);
                setTvRowIndex(next);
            }
        };
        window.addEventListener(TV_HOME_ROW_EVENT, onRow);
        return () => window.removeEventListener(TV_HOME_ROW_EVENT, onRow);
    }, [active, tvStage]);

    useLayoutEffect(() => {
        if (!tvStage || !active || !tvActiveRow) return undefined;
        // Native Home owns poster focus; this would focus a hidden web poster and steal the keys.
        if (nativeHomeShowing) return undefined;
        const rowId = tvActiveRow.id;
        const landOnFirst = landOnFirstRef.current;
        if (landOnFirst && tvRowIndexRef.current !== 0) return undefined;
        const rowHas = (key: string) => Boolean(key) && tvActiveRow.items.some((item) => String(item.ratingKey || '') === key);
        const remembered = landOnFirst ? '' : peekRememberedTvFocusKey();
        // This row's own last poster wins; the path-wide key is the poster from the row just left
        // and the same title can sit in several rows.
        const ownSaved = tvRowFocusRef.current[rowId] || '';
        const saved = (rowHas(ownSaved) ? ownSaved : '')
            || (rowHas(remembered) ? remembered : '')
            || (rowHas(tvFocusKeyRef.current) ? tvFocusKeyRef.current : '');
        let cancelled = false;
        let attempts = 0;
        const focusEl = (btn: HTMLElement) => {
            try {
                btn.focus({ preventScroll: true });
            } catch {
                btn.focus();
            }
            pinTvRailItemToSlot(btn);
            const activeEl = document.activeElement as HTMLElement | null;
            return Boolean(activeEl && (activeEl === btn || btn.contains(activeEl)));
        };
        const focusSaved = () => {
            if (cancelled) return true;
            const stage = visibleHomeStage();
            if (!stage) return false;
            const root = stage.querySelector<HTMLElement>('.player-home-stage-rail');
            if (!root) return false;
            const posters = Array.from(root.querySelectorAll<HTMLElement>('[data-tv-poster-btn="1"]'))
                .filter((el) => !el.closest('[inert]'));
            if (!posters.length) return false;
            const rowMatch = saved
                ? posters.find((el) => el.getAttribute('data-tv-key') === saved) || null
                : null;
            const btn = rowMatch || posters[0];
            const focused = focusEl(btn);
            if (focused && landOnFirst) {
                const key = String(btn.getAttribute('data-tv-key') || '').trim();
                landOnFirstRef.current = false;
                if (key) {
                    noteTvFocusKey(key);
                    rememberTvFocusKey(key, PLAYER_APP_BASE);
                }
            } else if (focused && saved) {
                noteTvFocusKey(saved);
            }
            return focused;
        };
        const tick = () => {
            if (focusSaved()) return;
            if (cancelled || attempts++ >= 48) return;
            window.setTimeout(tick, 16);
        };
        // Position the poster before Chromium paints the rail at scrollLeft=0.
        if (focusSaved()) {
            return () => { cancelled = true; };
        }
        const timer = window.setTimeout(tick, 0);
        window.requestAnimationFrame(tick);
        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
    }, [active, nativeHomeShowing, noteTvFocusKey, tvActiveRow?.id, tvStage]);

    // After a stop / mark, re-read Home from Plex once PMS has taken it in, so Continue
    // Watching shows the server's answer, not only the local patch below.
    const progressRefreshRef = useRef<{ refresh: typeof refreshHome; active: boolean }>({ refresh: refreshHome, active });
    progressRefreshRef.current = { refresh: refreshHome, active };
    useEffect(() => {
        // Plex (small servers especially) can still be applying the stop / scrobble when the
        // first refetch lands, which repainted the old Continue Watching. Check again later.
        const REFRESH_AFTER_MS = [2500, 10_000, 25_000];
        let refreshTimers: number[] = [];
        const clearRefreshTimers = () => {
            refreshTimers.forEach((id) => window.clearTimeout(id));
            refreshTimers = [];
        };
        const onProgress = (event: Event) => {
            const detail = (event as CustomEvent<{ ratingKey?: string; item?: PlayerItem; dropContinue?: boolean; watched?: boolean; continueWith?: PlayerItem | null; advanceContinue?: boolean; restoreContinue?: PlayerItem | null }>).detail;
            const key = String(detail?.ratingKey || '');
            if (!key) return;
            clearRefreshTimers();
            refreshTimers = REFRESH_AFTER_MS.map((delay) => window.setTimeout(() => {
                const { refresh, active: homeActive } = progressRefreshRef.current;
                if (homeActive) void refresh({ force: true, quietRetry: true });
            }, delay));
            const drop = detail?.dropContinue === true;
            const advance = detail?.advanceContinue === true;
            const restore = detail?.watched === false ? (detail.restoreContinue || null) : null;
            setHome((prev) => {
                if (!prev) return prev;
                const paint = (row: PlayerItem) => (
                    watchTargetTouches(row, key) ? applyRememberedProgress(row) : row
                );
                const mapItems = (list: PlayerItem[] = []) => list.map(paint);
                const withoutContinue = (list: PlayerItem[] = []) => {
                    if (restore) return restoreContinueSlot(list, key, restore);
                    if (advance) return replaceFamilyContinueSlot(list, key, detail.continueWith);
                    return drop ? list.filter((row) => !watchTargetTouches(row, key)) : mapItems(list);
                };
                const seed = detail.item
                    ? {
                        ...applyRememberedProgress(detail.item),
                        lastViewedAt: Math.floor(Date.now() / 1000),
                    }
                    : null;
                const bumpContinue = (list: PlayerItem[] = []) => {
                    let nextList = withoutContinue(list);
                    if (!drop && seed && Number(seed.viewOffsetMs || 0) > 0 && !seed.watched) {
                        const familyKey = String(seed.grandparentRatingKey || seed.parentRatingKey || seed.ratingKey);
                        const previous = list.find((row) => (
                            watchTargetTouches(row, key)
                            || watchTargetTouches(row, familyKey)
                            || String(row.ratingKey) === String(seed.ratingKey)
                        ));
                        const card = keepContinueWatchingPoster(seed, previous);
                        const without = nextList.filter((row) => (
                            !watchTargetTouches(row, key)
                            && !watchTargetTouches(row, familyKey)
                            && String(row.ratingKey) !== String(seed.ratingKey)
                        ));
                        nextList = [card, ...without].slice(0, 20);
                    }
                    return nextList;
                };
                const continueWatching = bumpContinue(prev.continueWatching);
                const next = {
                    ...prev,
                    continueWatching,
                    playlists: mapItems(prev.playlists || []),
                    recentByLibrary: prev.recentByLibrary.map((row) => ({ ...row, items: mapItems(row.items) })),
                    hubs: (prev.hubs || []).map((hub) => ({
                        ...hub,
                        items: isContinueWatchingHub(hub) ? bumpContinue((hub.items || []).filter((row) => !isMusicPlayerItem(row))) : mapItems(hub.items),
                    })),
                };
                if (playerHomeHasRows(next)) writePlayerHomeCache(next);
                return next;
            });
        };
        window.addEventListener(PLAYER_PROGRESS_EVENT, onProgress);
        return () => {
            clearRefreshTimers();
            window.removeEventListener(PLAYER_PROGRESS_EVENT, onProgress);
        };
    }, []);

    const patchWatched = useCallback((ratingKey: string, watched: boolean) => {
        setHome((prev) => {
            if (!prev) return prev;
            const mapItems = (list: PlayerItem[]) => list.map((row) => (
                row.ratingKey === ratingKey ? { ...row, watched } : row
            ));
            return {
                ...prev,
                continueWatching: mapItems(prev.continueWatching),
                playlists: mapItems(prev.playlists || []),
                recentByLibrary: prev.recentByLibrary.map((row) => ({ ...row, items: mapItems(row.items) })),
                hubs: (prev.hubs || []).map((hub) => ({ ...hub, items: mapItems(hub.items) })),
            };
        });
        setResults((prev) => prev.map((row) => (row.ratingKey === ratingKey ? { ...row, watched } : row)));
    }, []);

    const removeFromContinueWatching = useCallback((item: PlayerItem) => {
        const key = item.ratingKey;
        setHome((prev) => {
            if (!prev) return prev;
            const filterItems = (list: PlayerItem[]) => list.filter((row) => row.ratingKey !== key);
            const next = {
                ...prev,
                continueWatching: filterItems(prev.continueWatching),
                hubs: (prev.hubs || []).map((hub) => (
                    isContinueWatchingHub(hub) ? { ...hub, items: filterItems(hub.items) } : hub
                )),
            };
            // Home paints from this saved copy first: without it the card came straight back.
            if (playerHomeHasRows(next)) writePlayerHomeCache(next);
            return next;
        });
    }, []);

    const removeItemEverywhere = useCallback((item: PlayerItem) => {
        const key = item.ratingKey;
        setHome((prev) => {
            if (!prev) return prev;
            const filterItems = (list: PlayerItem[]) => list.filter((row) => row.ratingKey !== key);
            return {
                ...prev,
                continueWatching: filterItems(prev.continueWatching),
                playlists: filterItems(prev.playlists || []),
                recentByLibrary: prev.recentByLibrary.map((row) => ({ ...row, items: filterItems(row.items) })),
                hubs: (prev.hubs || []).map((hub) => ({ ...hub, items: filterItems(hub.items) })),
            };
        });
        setResults((prev) => prev.filter((row) => row.ratingKey !== key));
        setHeroSlides((prev) => prev.filter((row) => row.ratingKey !== key));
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

    const railMenuProps = useMemo(() => ({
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

    const hasPlexContentHubs = plexHubs.some((hub) => !isContinueWatchingHub(hub));
    const homeSections = useMemo(() => {
        if (!home) return [];
        const hubRail = (hub: PlayerLibraryHub, hubIndex: number) => {
            const viewAllKey = hub.collectionRatingKey || hub.playlistRatingKey;
            const canViewAll = Boolean(viewAllKey || hub.hubKey);
            const isCw = isContinueWatchingHub(hub);
            const hero = Boolean(hub.heroRow);
            return (
                <PlayerRail
                    key={hub.identifier || `hub:${hub.title}:${hubIndex}`}
                    title={hub.title}
                    rowId={`hub:${hub.identifier || hub.title}`}
                    items={isCw
                        ? layoutContinueWatching(hub.items)
                        : (hero
                            ? hub.items.map(heroRowCardItem)
                            : (isRecentHub(hub) && settings.hideWatchedFromRecents
                                ? hideWatchedPlayerItems(hub.items)
                                : hub.items))}
                    density={homePosterDensity}
                    staggerIndex={hubIndex}
                    onOpenItem={isCw ? openContinueItem : onOpenItem}
                    onPlay={onPlay}
                    onToggleWatched={toggleWatched}
                    showProgress={isCw}
                    showRemoveFromContinueWatching={isCw}
                    aspect={isCw ? continueWatchingAspect : (hero ? '16/9' : (isRecentHub(hub) ? '2/3' : undefined))}
                    onViewAll={hub.items.length && canViewAll && onOpenHub ? () => onOpenHub(hub) : (hub.items.length && viewAllKey ? () => onOpenItem({
                        ratingKey: viewAllKey,
                        title: hub.title,
                        type: hub.collectionRatingKey ? 'collection' : 'playlist',
                    } as PlayerItem) : undefined)}
                    viewAllLabel={hub.items.length && canViewAll ? t('common.viewAll') : undefined}
                    {...railMenuProps}
                />
            );
        };
        const watchlistRail = (staggerIndex: number) => (
            showWatchlistRail && watchlistItems.length ? (
                <PlayerRail
                    key="home.watchlist"
                    title={t('mediaPlayerPage.navWatchlist')}
                    rowId="home:watchlist"
                    items={watchlistItems}
                    density={homePosterDensity}
                    staggerIndex={staggerIndex}
                    onOpenItem={onOpenItem}
                    onPlay={onPlay}
                    onToggleWatched={toggleWatched}
                    aspect="2/3"
                    onViewAll={onOpenWatchlist}
                    viewAllLabel={onOpenWatchlist ? t('common.viewAll') : undefined}
                    {...railMenuProps}
                />
            ) : null
        );
        const onNowRail = (staggerIndex: number) => (
            settings.showOnNowHome && onNowItems.length ? (
                <PlayerRail
                    key="home.onnow"
                    title={t('mediaPlayerPage.liveTvOnNow')}
                    rowId="home:onnow"
                    items={onNowItems}
                    density={homePosterDensity}
                    staggerIndex={staggerIndex}
                    onOpenItem={openItemOrTune}
                    onPlay={onPlay}
                    aspect="2/3"
                    onViewAll={onOpenLiveTv}
                    viewAllLabel={onOpenLiveTv ? t('common.viewAll') : undefined}
                />
            ) : null
        );
        const recentRail = (row: { id: string; title: string; items: PlayerItem[]; hubKey?: string; identifier?: string }, staggerIndex: number) => (
            <PlayerRail
                key={row.id}
                title={row.title}
                rowId={`home:recent:${row.id || row.title}`}
                items={row.items}
                density={homePosterDensity}
                staggerIndex={staggerIndex}
                onOpenItem={onOpenItem}
                onPlay={onPlay}
                onToggleWatched={toggleWatched}
                aspect="2/3"
                onViewAll={row.hubKey && onOpenHub ? () => onOpenHub({
                    title: row.title,
                    identifier: row.identifier || 'recentlyAdded',
                    items: row.items,
                    hubKey: row.hubKey,
                }) : undefined}
                viewAllLabel={row.items.length && row.hubKey ? t('common.viewAll') : undefined}
                {...railMenuProps}
            />
        );

        const orderedHomeBuckets = (buckets: Record<string, React.ReactNode[]>) => (
            applyHomeRowOrder(['continueWatching', 'onNow', 'recents'], settings.homeRowOrder)
                .flatMap((id) => buckets[id] || [])
        );

        if (isTvShell) {
            const continueNodes: React.ReactNode[] = [];
            const onNowNodes: React.ReactNode[] = [];
            const recentNodes: React.ReactNode[] = [];
            let stagger = 0;
            const cwHub = plexHubs.find(isContinueWatchingHub);
            const cwItems = (cwHub?.items?.length ? cwHub.items : home.continueWatching) || [];
            if (showContinueWatchingRail && cwItems.length) {
                continueNodes.push(hubRail(cwHub || {
                    title: t('mediaPlayerPage.continueWatching'),
                    identifier: 'home.continueWatching',
                    items: cwItems,
                    hubKey: '/library/onDeck',
                }, stagger));
                stagger += 1;
            }
            const watchlistNode = watchlistRail(stagger);
            if (watchlistNode) {
                continueNodes.push(watchlistNode);
                stagger += 1;
            }
            const onNowNode = onNowRail(stagger);
            if (onNowNode) {
                onNowNodes.push(onNowNode);
                stagger += 1;
            }
            const becauseHubs = plexHubs.filter(isBecauseYouWatchedHub);
            const others = plexHubs.filter((hub) => !isContinueWatchingHub(hub) && !isBecauseYouWatchedHub(hub));
            for (const hub of others) {
                recentNodes.push(hubRail(hub, stagger));
                stagger += 1;
            }
            if (!others.some(isRecentHub)) {
                for (const row of recentRails) {
                    recentNodes.push(recentRail(row, stagger));
                    stagger += 1;
                }
            }
            if (settings.showBecauseYouWatched) {
                for (const hub of becauseHubs) {
                    recentNodes.push(hubRail(hub, stagger));
                    stagger += 1;
                }
            }
            return orderedHomeBuckets({
                continueWatching: continueNodes,
                onNow: onNowNodes,
                recents: recentNodes,
            });
        }

        if (hasPlexContentHubs) {
            const becauseHubs = plexHubs.filter(isBecauseYouWatchedHub);
            const rest = plexHubs.filter((hub) => !isBecauseYouWatchedHub(hub));
            const hubs = [...rest, ...(settings.showBecauseYouWatched ? becauseHubs : [])];
            const continueNodes: React.ReactNode[] = [];
            const onNowNodes: React.ReactNode[] = [];
            const recentNodes: React.ReactNode[] = [];
            let insertedWatchlist = false;
            // More than one server (or library) can each answer with a Continue Watching hub, often with the
            // same items: show one row with every entry once.
            const cwHubs = hubs.filter(isContinueWatchingHub);
            const mergedCwHub: PlayerLibraryHub | null = cwHubs.length > 1
                ? (() => {
                    const seen = new Set<string>();
                    const items = cwHubs.flatMap((hub) => hub.items || []).filter((row) => {
                        const key = `${row.serverId || ''}:${row.ratingKey}`;
                        if (seen.has(key)) return false;
                        seen.add(key);
                        return true;
                    });
                    return { ...cwHubs[0], items };
                })()
                : null;
            let cwDone = false;
            hubs.forEach((hub, hubIndex) => {
                if (isContinueWatchingHub(hub)) {
                    if (cwDone) return;
                    cwDone = true;
                    continueNodes.push(hubRail(mergedCwHub || hub, hubIndex));
                    const watchlistNode = watchlistRail(hubIndex + 0.5);
                    if (watchlistNode) continueNodes.push(watchlistNode);
                    insertedWatchlist = true;
                } else {
                    recentNodes.push(hubRail(hub, hubIndex));
                }
            });
            if (!insertedWatchlist) {
                const watchlistNode = watchlistRail(0);
                if (watchlistNode) continueNodes.unshift(watchlistNode);
            }
            const onNowNode = onNowRail(0.6);
            if (onNowNode) onNowNodes.push(onNowNode);
            return orderedHomeBuckets({
                continueWatching: continueNodes,
                onNow: onNowNodes,
                recents: recentNodes,
            });
        }
        return applyHomeRowOrder(
            ['continueWatching', 'onNow', 'recents'],
            settings.homeRowOrder,
        ).map((id, rowIndex) => {
            if (id === 'onNow') {
                return <React.Fragment key="onNow">{onNowRail(rowIndex)}</React.Fragment>;
            }
            if (id === 'continueWatching') {
                return (
                    <React.Fragment key="continueWatching">
                        {showContinueWatchingRail ? (
                            <PlayerRail
                                title={t('mediaPlayerPage.continueWatching')}
                                rowId="home:continueWatching"
                                items={layoutContinueWatching(home.continueWatching)}
                                density={homePosterDensity}
                                staggerIndex={rowIndex}
                                onOpenItem={openContinueItem}
                                onPlay={onPlay}
                                onToggleWatched={toggleWatched}
                                showProgress
                                showRemoveFromContinueWatching
                                aspect={continueWatchingAspect}
                                onViewAll={onOpenHub ? () => onOpenHub({
                                    title: t('mediaPlayerPage.continueWatching'),
                                    identifier: 'home.continueWatching',
                                    items: home.continueWatching,
                                    hubKey: '/library/onDeck',
                                }) : undefined}
                                viewAllLabel={t('common.viewAll')}
                                {...railMenuProps}
                            />
                        ) : null}
                        {watchlistRail(rowIndex + 0.5)}
                    </React.Fragment>
                );
            }
            if (id !== 'recents') return null;
            return (
                <React.Fragment key="recents">
                    {recentRails.map((row, recentIndex) => (
                        <PlayerRail
                            key={row.id}
                            title={row.title}
                            rowId={`home:recent:${row.id || row.title}`}
                            items={row.items}
                            density={homePosterDensity}
                            staggerIndex={rowIndex + recentIndex}
                            onOpenItem={onOpenItem}
                            onPlay={onPlay}
                            onToggleWatched={toggleWatched}
                            aspect="2/3"
                            onViewAll={row.hubKey && onOpenHub ? () => onOpenHub({
                                title: row.title,
                                identifier: row.identifier || 'recentlyAdded',
                                items: row.items,
                                hubKey: row.hubKey,
                            }) : undefined}
                            viewAllLabel={row.items.length && row.hubKey ? t('common.viewAll') : undefined}
                            {...railMenuProps}
                        />
                    ))}
                </React.Fragment>
            );
        });
    }, [
        continueWatchingAspect,
        hasPlexContentHubs,
        home,
        homePosterDensity,
        isTvShell,
        layoutContinueWatching,
        onOpenHub,
        onOpenItem,
        openItemOrTune,
        onOpenWatchlist,
        onOpenLiveTv,
        onNowItems,
        onPlay,
        plexHubs,
        railMenuProps,
        recentRails,
        settings.hideWatchedFromRecents,
        settings.homeRowOrder,
        settings.showBecauseYouWatched,
        settings.showPlaylists,
        showContinueWatchingRail,
        showWatchlistRail,
        t,
        toggleWatched,
        watchlistItems,
        onNowItems,
        settings.showOnNowHome,
    ]);

    const waitingForFullHome = Boolean(home?.partial) && !error && !hasRails;
    if ((loading && !home) || waitingForFullHome) {
        if (isTvShell && error) {
            return (
                <PlayerTvStatusPanel
                    title={error}
                    onRetry={() => { setError(null); void refreshHome({ force: true }); }}
                />
            );
        }
        if (!isTvShell) {
            return <PlayerHomeSkeleton />;
        }
        return <PlayerTvHomeStageSkeleton />;
    }

    if (isTvShell && error && !home) {
        return (
            <PlayerTvStatusPanel
                title={error}
                onRetry={() => { setError(null); void refreshHome({ force: true }); }}
            />
        );
    }

    // Opening a result keeps the search (even before the idle timer) and the title it found.
    const openFromSearch = (item: PlayerItem) => {
        const trimmed = query.trim();
        if (trimmed.length >= 2) setRecentSearches(rememberRecentSearch(trimmed));
        setSearchOpened(rememberSearchOpened(item));
        // A song plays straight away (its own page has nothing more to show).
        if (item.type === 'track' && onPlay) {
            onPlay(item, { skipResume: true, offsetMs: 0 });
            return;
        }
        // Android TV: the native navigator draws the title (the page keeps the search state and the recent-search memory above).
        const ratingKey = String(item.ratingKey || '');
        if (nativeHomeOn && /^\d+$/.test(ratingKey) && ['movie', 'show', 'season', 'episode'].includes(String(item.type || ''))) {
            const group = searchGroups.find((candidate) => candidate.items.some((row) => String(row.ratingKey || '') === ratingKey));
            const from = group ? `search-${group.id}~${ratingKey}` : '';
            if (from) {
                void nativeNavOpenFrom(ratingKey, from).then((shown) => { if (!shown) onOpenItem(item); });
                return;
            }
        }
        onOpenItem(item);
    };
    openFromSearchRef.current = openFromSearch;
    // The native title page opened from a search result closed (its last Back): the remote goes back to that card.
    useEffect(() => {
        if (!nativeHomeOn) return undefined;
        const offPage = onNativeHomeEvent('navPage', (data) => {
            if (data.key === '1') document.documentElement.dataset.nativeNavPage = '1';
            else delete document.documentElement.dataset.nativeNavPage;
        });
        const offBack = onNativeHomeEvent('navBack', (data) => {
            const card = String(data.key || '');
            if (!card.startsWith('search-')) return;
            const focus = (tries: number) => {
                void nativeDetailRailFocus(card).then((found) => { if (!found && tries > 1) window.setTimeout(() => focus(tries - 1), 150); });
            };
            redrawNativeDetailRails();
            window.setTimeout(() => focus(8), 350);
        });
        return () => { offPage(); offBack(); };
    }, [nativeHomeOn]);

    const searchResultsNode = query.trim().length >= 2 ? (
        <div
            className="flex flex-col gap-6"
            data-tv-search-results={isTvShell ? '1' : undefined}
        >
            {searching && !results.length ? (
                <DiscoverSectionHeader title={t('common.searching')} />
            ) : null}
            {isTvShell ? searchGroups.map((group) => (
                group.id === 'person' ? (
                    <React.Fragment key={group.id}>
                    {nativeHomeOn ? (
                        <NativeDetailRail
                            railId="search-person"
                            rowId="search:person"
                            kind="cast"
                            items={searchNativeItems[group.id] || []}
                        />
                    ) : null}
                    <section
                        data-tv-row="1"
                        data-tv-row-id="search:person"
                        className="player-search-people flex min-w-0 max-w-full flex-col gap-2"
                    >
                        <DiscoverSectionHeader title={group.title} />
                        <div data-tv-rail="1" className="hide-scrollbar flex gap-6 overflow-x-auto px-3 pb-2 pt-1">
                            {group.items.map((person) => (
                                <TvButton
                                    key={person.ratingKey}
                                    type="button"
                                    data-tv-item="1"
                                    data-tv-cast="1"
                                    data-tv-key={String(person.ratingKey)}
                                    onClick={() => openFromSearch(person)}
                                    className="group flex w-44 flex-shrink-0 flex-col items-center gap-3 text-center outline-none"
                                >
                                    <div
                                        data-tv-cast-avatar="1"
                                        className="relative flex h-40 w-40 items-center justify-center overflow-hidden rounded-full border-2 border-border bg-white/5"
                                    >
                                        {person.thumb ? (
                                            <img src={plexImageUrl(person.thumb, 240, 240, { quality: 60 })} alt="" className="h-full w-full object-cover" />
                                        ) : (
                                            <Users className="h-12 w-12 text-white/35" />
                                        )}
                                    </div>
                                    <div className="w-full px-1">
                                        <div className="player-cast-name text-sm font-bold leading-tight text-text line-clamp-2">{person.title}</div>
                                    </div>
                                </TvButton>
                            ))}
                        </div>
                    </section>
                    </React.Fragment>
                ) : group.id === 'episode' ? (
                    <section
                        key={group.id}
                        data-tv-row="1"
                        data-tv-row-id={`search:${group.id}`}
                        className="flex min-w-0 max-w-full flex-col gap-2"
                    >
                        <DiscoverSectionHeader title={group.title} />
                        <div
                            data-tv-poster-grid="1"
                            className={`${upgraderPosterGridClass(homePosterDensity)} px-3`}
                            style={{
                                ...upgraderLandscapeGridStyle(homePosterDensity),
                                columnGap: '1.5rem',
                                rowGap: '2.25rem',
                            }}
                        >
                            {group.items.map((item) => (
                                <PlayerPosterCard
                                    key={item.ratingKey}
                                    item={item}
                                    aspect={group.aspect}
                                    onOpenItem={openFromSearch}
                                    captionNote={searchQualityNote(item) || undefined}
                                    onPlay={onPlay}
                                    onToggleWatched={toggleWatched}
                                    onPlayNext={onPlayNext}
                                    onWatchedChange={(row, watched) => patchWatched(row.ratingKey, watched)}
                                    onRemovedFromContinueWatching={removeFromContinueWatching}
                                    onDeleted={removeItemEverywhere}
                                    onToast={onToast}
                                    isAdmin={isAdmin}
                                    playlistsEnabled={playlistsEnabled}
                                />
                            ))}
                        </div>
                    </section>
                ) : (
                    <React.Fragment key={group.id}>
                    {nativeHomeOn ? (
                        <NativeDetailRail
                            railId={`search-${group.id}`}
                            rowId={`search:${group.id}`}
                            kind="poster"
                            items={searchNativeItems[group.id] || []}
                        />
                    ) : null}
                    <PlayerRail
                        title={group.title}
                        rowId={`search:${group.id}`}
                        items={group.items}
                        density={homePosterDensity}
                        aspect={group.aspect}
                        onOpenItem={openFromSearch}
                        onPlay={onPlay}
                        onToggleWatched={toggleWatched}
                        onPlayNext={onPlayNext}
                        onWatchedChange={(row, watched) => patchWatched(row.ratingKey, watched)}
                        onRemovedFromContinueWatching={removeFromContinueWatching}
                        onDeleted={removeItemEverywhere}
                        onToast={onToast}
                        isAdmin={isAdmin}
                        playlistsEnabled={playlistsEnabled}
                    />
                    </React.Fragment>
                )
            )) : searchGroups.map((group) => (
                <section
                    key={group.id}
                    className="flex flex-col gap-3"
                >
                    <DiscoverSectionHeader title={group.title} />
                    <div
                        className={upgraderPosterGridClass(gridSize)}
                        style={group.aspect === '16/9' ? upgraderLandscapeGridStyle(gridSize) : upgraderPosterGridStyle(gridSize)}
                    >
                        {group.items.map((item) => (
                            <PlayerPosterCard
                                key={item.ratingKey}
                                item={item}
                                aspect={group.aspect}
                                onOpenItem={openFromSearch}
                                captionNote={searchQualityNote(item) || undefined}
                                onPlay={onPlay}
                                onToggleWatched={toggleWatched}
                                onPlayNext={onPlayNext}
                                onWatchedChange={(row, watched) => patchWatched(row.ratingKey, watched)}
                                onRemovedFromContinueWatching={removeFromContinueWatching}
                                onDeleted={removeItemEverywhere}
                                onToast={onToast}
                                isAdmin={isAdmin}
                                playlistsEnabled={playlistsEnabled}
                            />
                        ))}
                    </div>
                </section>
            ))}
            {!searching && !results.length ? (
                isTvShell ? <PlayerTvSearchNotice query={query} kind="none" /> : (
                    <div className={discoveryTheme.emptyState}>
                        <p className={discoveryTheme.emptyTitle}>{t('mediaPlayerPage.emptySearch')}</p>
                    </div>
                )
            ) : null}
        </div>
    ) : null;

    return (
        <div className={isTvShell
            ? 'tv-poster-rows player-home-page player-home-stage'
            : 'tv-poster-rows player-home-page flex flex-col gap-6 pb-8'
        }>
            <PlayerPullToRefresh
                enabled={!isTvShell && active && !searchActive && isPhoneUi()}
                onRefresh={pullToRefresh}
            />
            {tvStage && !searchActive ? (
                <TvHomeBillboard
                    enabled={tvStage && !searchActive}
                    active={active}
                    row={tvActiveRow}
                    rowDir={tvRowDir}
                    restoreKey={
                        (tvActiveRow && (tvRowFocusRef.current[tvActiveRow.id] || tvFocusKeyRef.current)) || ''
                    }
                    detailsArtworkTint={settings.detailsArtworkTint}
                    // Only the person's own "Lighter billboard" drops the artwork colour. Fire TVs keep
                    // it: the sample is a tiny copy of the image and the colour is applied with no
                    // animation (data-lite-billboard / data-simple-motion), so it costs next to nothing.
                    liteBillboard={settings.liteBillboard}
                    nativeBillboard={nativeHomeShowing}
                    onFocusKey={noteTvFocusKey}
                    stack={home && tvActiveRow ? (
                        <PlayerTvRowStack
                            rows={tvStackRows}
                            activeIndex={tvRowSafeIndex}
                            rowDir={tvRowDir}
                            density={homePosterDensity}
                            restoreFocusById={tvRowFocusRef.current}
                            onOpenItem={openTvItem}
                            onPlay={onPlay}
                            onToggleWatched={toggleWatched}
                            {...railMenuProps}
                        />
                    ) : null}
                />
            ) : null}
            {!isTvShell && !phoneHome && !searchActive && heroSlides.length ? (
                <MediaPlayerHomeHero
                    items={heroSlides}
                    effectiveMode={heroEffectiveMode}
                    active={active}
                    onOpenItem={onOpenItem}
                    onPlay={onPlay}
                />
            ) : !isTvShell && !phoneHome && !searchActive && heroPending ? (
                <PlayerHomeHeroSkeleton />
            ) : null}
            <h1 className="sr-only">{t('mediaPlayerPage.navHome')}</h1>
            {!isTvShell && searchActive && (!orderedLibraries.length || !onOpenLibrary) ? (
                <div className="flex justify-end">
                    <DiscoverGridSizeSelect value={gridSize} onChange={setGridSize} />
                </div>
            ) : null}

            {!searchActive && chipLibraries.length && onOpenLibrary && !isTvShell ? (
                <section className="flex flex-col gap-2" aria-label={t('mediaPlayerPage.jumpToLibrary')}>
                    <div className="flex items-center justify-between gap-3">
                        <p className="min-w-0 text-[10px] font-bold uppercase tracking-[0.18em] text-muted">
                            {t('mediaPlayerPage.jumpToLibrary')}
                        </p>
                        <DiscoverGridSizeSelect className="player-phone-hide shrink-0 max-md:hidden" value={gridSize} onChange={setGridSize} />
                    </div>
                    <div className="player-library-chips flex gap-2 overflow-x-auto hide-scrollbar pb-1">
                        {chipLibraries.map((library) => {
                            const Icon = libraryChipIcon(library.type);
                            return (
                                <TvButton
                                    key={library.key}
                                    type="button"
                                    data-tv-item="1"
                                    onClick={() => onOpenLibrary(library)}
                                    className="inline-flex shrink-0 items-center gap-2 rounded-full border border-border bg-white/[0.04] px-3.5 py-2 text-sm font-bold text-text transition hover:border-plex/40 hover:bg-plex/10 hover:text-plex"
                                >
                                    <Icon className="h-3.5 w-3.5 shrink-0 opacity-80" />
                                    <span className="max-w-[10rem] truncate sm:max-w-[14rem]">{library.title}</span>
                                </TvButton>
                            );
                        })}
                    </div>
                </section>
            ) : null}

            {isTvShell && searchActive ? (
                <div data-tv-search="1">
                    {nativeHomeOn ? <NativeSearchBridge /> : null}
                    <PlayerTvSearch
                        query={query}
                        onChange={setQuery}
                        freshRef={queryFreshRef}
                    />
                    <div data-tv-search-body="1" className="player-tv-search-body">
                        {query.trim().length >= 2 ? searchResultsNode : query.trim() ? (
                            <PlayerTvSearchNotice query={query} kind="short" />
                        ) : (
                            <PlayerTvSearchHistory
                                recent={recentSearches}
                                onPick={(value) => {
                                    // Run it again; focus follows into the results when they land.
                                    focusSearchResultsRef.current = true;
                                    queryFreshRef.current = true;
                                    setSearching(true);
                                    setQuery(value);
                                }}
                                onClear={() => {
                                    setRecentSearches(clearRecentSearches());
                                    setSearchOpened([]);
                                    window.setTimeout(() => {
                                        document.querySelector<HTMLElement>(`[data-tv-search-key="${TV_SEARCH_FIRST_KEY}"]`)?.focus();
                                    }, 40);
                                }}
                                openedRow={searchOpened.length ? (
                                    <PlayerRail
                                        title={t('mediaPlayerPage.searchOpenedFrom')}
                                        rowId="search:opened"
                                        items={searchOpened}
                                        density={homePosterDensity}
                                        aspect="2/3"
                                        onOpenItem={openFromSearch}
                                        onPlay={onPlay}
                                        onToggleWatched={toggleWatched}
                                        onPlayNext={onPlayNext}
                                        onWatchedChange={(row, watched) => patchWatched(row.ratingKey, watched)}
                                        onRemovedFromContinueWatching={removeFromContinueWatching}
                                        onDeleted={removeItemEverywhere}
                                        onToast={onToast}
                                        isAdmin={isAdmin}
                                        playlistsEnabled={playlistsEnabled}
                                    />
                                ) : null}
                            />
                        )}
                    </div>
                </div>
            ) : searchActive ? (
            <div className="relative" style={nativePhoneOn && active && !phoneNavOpen ? { visibility: 'hidden' } : undefined}>
                <Search className="pointer-events-none absolute left-3.5 top-1/2 h-4 w-4 -translate-y-1/2 text-muted" />
                <input
                    id={PLAYER_SEARCH_INPUT_ID}
                    ref={searchRef}
                    value={query}
                    inputMode="search"
                    enterKeyHint="search"
                    aria-label={t('mediaPlayerPage.searchPlaceholder')}
                    onChange={(event) => setQuery(event.target.value)}
                    placeholder={t('mediaPlayerPage.searchPlaceholder')}
                    className={discoveryTheme.searchInput}
                />
            </div>
            ) : null}

            {nativePhoneOn && searchActive && !isTvShell ? (
                <NativePhoneSearchField
                    inputId={PLAYER_SEARCH_INPUT_ID}
                    query={query}
                    placeholder={t('mediaPlayerPage.searchPlaceholder')}
                    visible={active && !phoneNavOpen}
                    onChange={setQuery}
                />
            ) : null}

            {isTvShell && searchActive ? null : searchResultsNode}

            {!isTvShell && error ? (
                <div className={discoveryTheme.emptyState}>
                    <p className={discoveryTheme.emptyTitle}>{error}</p>
                </div>
            ) : null}

            {!searchActive && !query.trim() && home && tvStage && longPressHint ? (
                <div
                    className="player-home-stage-banner mb-2 flex flex-wrap items-center justify-between gap-3 rounded-xl border border-white/10 bg-white/[0.06] px-4 py-3"
                    aria-live="polite"
                >
                    <p className="text-sm text-white/80">{t('mediaPlayerPage.longPressHint')}</p>
                    <TvButton
                        type="button"
                        data-tv-item="1"
                        data-tv-action="1"
                        onClick={() => {
                            writeLongPressHintSeen();
                            setLongPressHint(false);
                        }}
                        className="shrink-0 rounded-lg bg-white/10 px-3 py-1.5 text-xs font-bold text-white outline-none"
                    >
                        {t('mediaPlayerPage.longPressHintDismiss')}
                    </TvButton>
                </div>
            ) : null}

            {!searchActive && !query.trim() && home && !tvStage ? (
                <div className="player-home-rows flex min-w-0 flex-col gap-6 max-md:gap-3">
                    {homeSections}
                </div>
            ) : null}

            {!searchActive && !query.trim() && !error && !hasRails && !home?.partial ? (
                isTvShell ? (
                    <PlayerTvStatusPanel
                        title={t('mediaPlayerPage.emptyHome')}
                        onRetry={() => void refreshHome({ force: true })}
                    />
                ) : (
                    <div className={discoveryTheme.emptyState}>
                        <p className={discoveryTheme.emptyTitle}>{t('mediaPlayerPage.emptyHome')}</p>
                    </div>
                )
            ) : null}

            {phoneMenu ? (
                <PlayerItemMenu
                    key={phoneMenu.seq}
                    ref={phoneMenuRef}
                    hideTrigger
                    item={phoneMenu.item}
                    isAdmin={isAdmin}
                    playlistsEnabled={playlistsEnabled}
                    onOpenItem={openItemOrTune}
                    showRemoveFromContinueWatching={phoneMenu.remove}
                    onPlay={onPlay}
                    onPlayNext={onPlayNext}
                    onWatchedChange={(row, watched) => patchWatched(row.ratingKey, watched)}
                    onRemovedFromContinueWatching={removeFromContinueWatching}
                    onDeleted={removeItemEverywhere}
                    onToast={onToast}
                />
            ) : null}
            {isTvShell && home ? (
                <PlayerTvScreensaver
                    // Any page, not just Home: it starts after the set idle time wherever you are (it is drawn natively
                    // over everything). Held off only while a search is being typed on Home.
                    enabled={Boolean(!active || !query.trim())}
                    continueWatchingItems={
                        tvHomeRows.find((row) => /continue|ondeck/i.test(row.id))?.items
                        || home.continueWatching
                        || []
                    }
                    recommendedItems={
                        plexHubs
                            .filter(isBecauseYouWatchedHub)
                            .flatMap((hub) => hub.items || [])
                    }
                    source={settings.screensaverSource}
                    sourceLabel={t(PLAYER_SCREENSAVER_SOURCE_LABEL_KEYS[settings.screensaverSource])}
                    shiftClock={settings.screensaverShiftClock}
                    delayMs={settings.screensaverDelayMin * 60_000}
                    slideMs={settings.screensaverSlideSec * 1000}
                    look={settings.screensaverStyle}
                    info={settings.screensaverInfo}
                    clockPos={settings.screensaverClockPos}
                    clockSize={settings.screensaverClockSize}
                    weather={settings.screensaverWeather}
                    weatherUnit={settings.screensaverWeatherUnit}
                    weatherCity={settings.screensaverWeatherCity}
                    weatherPos={settings.screensaverWeatherPos}
                    dim={settings.screensaverDim}
                    transition={settings.screensaverTransition}
                    showSource={settings.screensaverShowSource}
                    showFacts={settings.screensaverShowFacts}
                    onOpenItem={openItemOrTune}
                />
            ) : null}
        </div>
    );
});
