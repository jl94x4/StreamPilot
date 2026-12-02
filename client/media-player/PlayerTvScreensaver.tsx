import React, { useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { fetchMediaPlayerScreensaver, fetchMediaPlayerWatchlist } from './api';
import { buildPlayDeck } from './screensaverDeck.js';
import { formatPlayerDuration, isWeakTvDevice, plexImageUrl, plexLogoUrl, plexScreensaverBackdropUrl } from './playerUtils';
import { PlayerClearLogo } from './PlayerClearLogo';
import { PlayerScreensaverWeatherBlock } from './PlayerScreensaverWeather';
import { cachedWeather, formatTemp, loadWeather, wantsFahrenheit, type WeatherNow } from './screensaverWeather';
import { isNativeHomeSupported, nativeScreensaverHide, nativeScreensaverSet, onNativeHomeEvent } from '../plex-client/nativeHome';
import { apiFetch } from '../shared/api';
import type {
    PlayerScreensaverClockPos,
    PlayerScreensaverClockSize,
    PlayerScreensaverDim,
    PlayerScreensaverInfo,
    PlayerScreensaverSource,
    PlayerScreensaverStyle,
    PlayerScreensaverTransition,
    PlayerScreensaverWeather,
    PlayerScreensaverWeatherUnit,
    PlayerScreensaverWeatherPos,
} from './playerSettings';
import type { PlayerItem } from './types';

const IDLE_MS = 120_000;
const SLIDE_MS = 14_000;
const CROSSFADE_MS = 1400;

const formatClock = (date: Date) => {
    const hours = String(date.getHours()).padStart(2, '0');
    const minutes = String(date.getMinutes()).padStart(2, '0');
    return `${hours}:${minutes}`;
};

/** A few pixels each slide so the clock does not sit on the same OLED pixels. */
const CLOCK_NUDGES = [
    { x: 0, y: 0 },
    { x: 16, y: -10 },
    { x: -12, y: 14 },
    { x: 20, y: 8 },
    { x: -18, y: -8 },
    { x: 10, y: 16 },
    { x: -8, y: 6 },
    { x: 14, y: -14 },
];

type Slide = {
    key: string;
    artUrl: string;
    title: string;
    logoUrl: string;
    /** Year, rating, runtime and genres on one line (Spotlight, Gallery). */
    meta: string;
    summary: string;
    /** Small poster for the Poster wall. */
    posterUrl: string;
    /** The title behind the picture: Up on the remote opens it. */
    item: PlayerItem;
    factType: 'movie' | 'tv';
    factTitle: string;
    factYear: number | null;
    /** Facts from Plex's own data about the title (always available). */
    plexFacts: string[];
};

const factCache = new Map<string, string[]>();
const loadFacts = async (slide: Slide): Promise<string[]> => {
    const key = `${slide.factType}:${slide.factTitle}:${slide.factYear || ''}`;
    const hit = factCache.get(key);
    if (hit) return hit;
    let facts: string[] = [];
    try {
        const params = new URLSearchParams({ mediaType: slide.factType, mediaId: '0', title: slide.factTitle });
        if (slide.factYear) params.set('year', String(slide.factYear));
        const res = await apiFetch(`/api/discovery/fact?${params.toString()}`) as { facts?: string[]; fact?: string | null };
        facts = (Array.isArray(res?.facts) && res.facts.length ? res.facts : (res?.fact ? [res.fact] : []))
            .map((row) => String(row || '').trim())
            .filter((row) => row.length >= 40 && row.length <= 230);
    } catch {
        facts = [];
    }
    facts = [...facts, ...slide.plexFacts];
    factCache.set(key, facts);
    return facts;
};

const plexFactsFor = (item: PlayerItem): string[] => {
    const row = item as PlayerItem & { studio?: string; directors?: string[]; leafCount?: number | null; childCount?: number | null; audienceRating?: number | null };
    const out: string[] = [];
    const name = String(item.showTitle || item.title || '').trim();
    const isShow = item.type === 'show' || item.type === 'episode' || item.type === 'season';
    const studio = String(row.studio || '').trim();
    if (studio) out.push(`${name} is from ${studio}.`);
    if (row.directors?.length) out.push(`Directed by ${row.directors.slice(0, 2).join(' and ')}.`);
    if (item.year) out.push(`${name} ${isShow ? 'first aired' : 'was released'} in ${item.year}.`);
    if (isShow && row.childCount && row.childCount > 0) out.push(`${name} has ${row.childCount} season${row.childCount === 1 ? '' : 's'} in your library${row.leafCount ? `, ${row.leafCount} episodes in all` : ''}.`);
    if (!isShow && item.durationMs) out.push(`${name} runs ${formatPlayerDuration(item.durationMs)}.`);
    if (Array.isArray(item.genres) && item.genres.length > 1) out.push(`${name} is filed under ${item.genres.slice(0, 3).join(', ')}.`);
    if (item.contentRating) out.push(`${name} is rated ${item.contentRating}.`);
    if (row.audienceRating && row.audienceRating > 0) out.push(`Audiences score ${name} ${Number(row.audienceRating).toFixed(1)} out of 10.`);
    return out;
};

const metaLineFor = (item: PlayerItem) => [
    item.year ? String(item.year) : '',
    item.contentRating ? String(item.contentRating) : '',
    item.durationMs ? formatPlayerDuration(item.durationMs) : '',
    Array.isArray(item.genres) ? item.genres.slice(0, 3).join(', ') : '',
].filter(Boolean).join('   ·   ');

const posterFor = (item: PlayerItem) => {
    const thumb = item.type === 'episode'
        ? String((item as { grandparentThumb?: string }).grandparentThumb || item.thumb || '')
        : String(item.thumb || '');
    return thumb ? plexImageUrl(thumb, 300, 450) : '';
};

const slidesFromItems = (items: PlayerItem[]): Slide[] => {
    const seen = new Set<string>();
    const out: Slide[] = [];
    for (const item of items) {
        // The real background first. heroArt is the designed 16:9 card (title and logo baked in, often a
        // dark or mostly empty picture): Continue Watching movies carry it, and starting on it gave
        // black screensaver slides. It is only used when there is no background at all.
        const art = String(
            (item as { backdropArt?: string | null }).backdropArt
            || (item as { backdropUrl?: string }).backdropUrl
            || item.art
            || item.heroArt
            || item.thumb
            || '',
        ).trim();
        if (!art) continue;
        const artUrl = plexScreensaverBackdropUrl(art);
        if (!artUrl) continue;
        const dedupe = String(
            item.grandparentRatingKey
            || (item.type === 'episode' ? item.showTitle : '')
            || item.ratingKey
            || '',
        ).trim() || artUrl;
        if (seen.has(dedupe)) continue;
        seen.add(dedupe);
        out.push({
            key: dedupe,
            artUrl,
            title: String(item.showTitle || item.title || '').trim(),
            logoUrl: plexLogoUrl(item.logo) || '',
            meta: metaLineFor(item),
            summary: String(item.tagline || item.summary || '').trim().slice(0, 320),
            posterUrl: posterFor(item),
            item,
            factType: item.type === 'movie' ? 'movie' : 'tv',
            factTitle: String(item.type === 'episode' || item.type === 'season' ? (item.showTitle || item.title) : item.title || '').trim(),
            plexFacts: plexFactsFor(item),
            factYear: (item.type === 'movie' || item.type === 'show') && item.year ? Number(item.year) || null : null,
        });
        if (out.length >= 24) break;
    }
    return out;
};

const poolFingerprint = (items: PlayerItem[]) => (
    items
        .map((item) => `${item.ratingKey || ''}:${item.art || item.thumb || ''}`)
        .filter(Boolean)
        .join('|')
);

type Props = {
    /** When false, screensaver never activates (e.g. left Home). */
    enabled: boolean;
    /** Continue Watching fallback / default pool. */
    continueWatchingItems: PlayerItem[];
    /** Because-you-watched hub items for the Recommended source. */
    recommendedItems?: PlayerItem[];
    source: PlayerScreensaverSource;
    /** Localized label shown as a watermark above the clock. */
    sourceLabel: string;
    /** Nudge the clock on each slide. Off leaves it stationary. */
    shiftClock?: boolean;
    /** Idle time before it starts (Settings → Screensaver delay). */
    delayMs?: number;
    /** How long each picture stays up. */
    slideMs?: number;
    /** Crossfading art, slow pan and zoom, a framed Gallery, a Spotlight, a Poster wall or a clock. */
    look?: PlayerScreensaverStyle;
    /** What appears with the art. */
    info?: PlayerScreensaverInfo;
    clockPos?: PlayerScreensaverClockPos;
    clockSize?: PlayerScreensaverClockSize;
    weather?: PlayerScreensaverWeather;
    weatherUnit?: PlayerScreensaverWeatherUnit;
    weatherCity?: string;
    weatherPos?: PlayerScreensaverWeatherPos;
    dim?: PlayerScreensaverDim;
    transition?: PlayerScreensaverTransition;
    /** Show the picture source above the clock. */
    showSource?: boolean;
    /** A Did you know? fact about the title under the picture. */
    showFacts?: boolean;
    /** Up on the remote while the screensaver is showing opens that title. */
    onOpenItem?: (item: PlayerItem) => void;
};

/** useTvRemote fires this when the native Back arrives while the screensaver is up. */
export const TV_SCREENSAVER_DISMISS_EVENT = 'smp-tv-screensaver-dismiss';

/**
 * TV Home idle ambient: cycles art from the chosen screensaver pool with a large
 * bottom-left clock. Any remote key / pointer dismisses and resets the idle timer.
 * Play order is always a shuffled deck, for every screensaver source.
 * Each new pass is shuffled again and does not open on the slide that just played.
 */
export const PlayerTvScreensaver: React.FC<Props> = ({
    enabled,
    continueWatchingItems,
    recommendedItems = [],
    source,
    sourceLabel,
    shiftClock = false,
    delayMs = IDLE_MS,
    slideMs = SLIDE_MS,
    look = 'slideshow',
    info = 'title',
    clockPos = 'bottomLeft',
    clockSize = 'medium',
    weather = 'off',
    weatherUnit = 'auto',
    weatherCity = '',
    weatherPos = 'bottomRight',
    dim = 'medium',
    transition = 'fade',
    showSource = true,
    showFacts = false,
    onOpenItem,
}) => {
    const onOpenItemRef = useRef(onOpenItem);
    onOpenItemRef.current = onOpenItem;
    const [remoteItems, setRemoteItems] = useState<PlayerItem[]>([]);
    const fetchGen = useRef(0);
    const continueWatchingRef = useRef(continueWatchingItems);
    continueWatchingRef.current = continueWatchingItems;
    const recommendedRef = useRef(recommendedItems);
    recommendedRef.current = recommendedItems;

    useEffect(() => {
        if (!enabled) return undefined;
        const gen = fetchGen.current + 1;
        fetchGen.current = gen;
        let cancelled = false;

        const apply = (items: PlayerItem[]) => {
            if (cancelled || fetchGen.current !== gen) return;
            setRemoteItems(Array.isArray(items) ? items : []);
        };

        if (source === 'continue_watching') {
            // Start on the Home row straight away, then swap in the screensaver pool: it carries
            // each show's current background (the Home cards can hold art from an earlier load).
            // An empty or failed pool keeps the Home row, never another library.
            apply(continueWatchingRef.current);
            void fetchMediaPlayerScreensaver(source)
                .then((data) => {
                    const items = data?.items || [];
                    if (items.length) apply(items);
                })
                .catch(() => undefined);
            return () => { cancelled = true; };
        }
        if (source === 'recommended' && recommendedRef.current.length) apply(recommendedRef.current);

        const load = source === 'watchlist'
            ? fetchMediaPlayerWatchlist(true).then((data) => data?.items || [])
            : fetchMediaPlayerScreensaver(source).then((data) => data?.items || []);
        void load
            .then((items) => {
                if (items.length) apply(items);
                else apply(continueWatchingRef.current);
            })
            .catch(() => {
                apply(continueWatchingRef.current);
            });

        return () => { cancelled = true; };
    }, [
        enabled,
        source,
        source === 'continue_watching'
            ? continueWatchingItems.map((item) => item.ratingKey || '').join('|')
            : '',
    ]);

    // The pool is otherwise fetched once per session, so a background changed on a show since then
    // kept showing the old picture. Each time the screensaver starts, quietly pull a fresh pool.
    const activeForRefresh = useRef(false);
    const [activeFlag, setActiveFlag] = useState(false);
    useEffect(() => {
        if (!enabled || !activeFlag || activeForRefresh.current) return undefined;
        if (source === 'watchlist' || source === 'recommended') return undefined;
        activeForRefresh.current = true;
        let cancelled = false;
        void fetchMediaPlayerScreensaver(source)
            .then((data) => {
                const items = data?.items || [];
                if (!cancelled && items.length) setRemoteItems(items);
            })
            .catch(() => undefined);
        return () => { cancelled = true; };
    }, [enabled, activeFlag, source]);
    useEffect(() => {
        if (!activeFlag) activeForRefresh.current = false;
    }, [activeFlag]);

    const poolItems = useMemo(() => {
        if (remoteItems.length) return remoteItems;
        if (source === 'recommended' && recommendedItems.length) return recommendedItems;
        return continueWatchingItems;
    }, [continueWatchingItems, recommendedItems, remoteItems, source]);

    const poolKey = useMemo(() => poolFingerprint(poolItems), [poolItems]);
    const poolItemsRef = useRef(poolItems);
    poolItemsRef.current = poolItems;

    // Slides whose picture failed to load are left out for the rest of the session: a broken one
    // showed as a black screen. The "pool changed" effect below then moves on to another slide.
    const [brokenKeys, setBrokenKeys] = useState<string[]>([]);
    // Pool contents only. Play order is a fresh shuffle each time the screensaver starts.
    const slides = useMemo(
        () => slidesFromItems(poolItemsRef.current).filter((slide) => !brokenKeys.includes(slide.key)),
        [poolKey, brokenKeys],
    );
    const slidesRef = useRef(slides);
    slidesRef.current = slides;

    const [active, setActive] = useState(false);
    const activeRef = useRef(false);
    activeRef.current = active;
    useEffect(() => { setActiveFlag(active); }, [active]);
    const [clock, setClock] = useState(() => formatClock(new Date()));
    const [frame, setFrame] = useState<{
        current: Slide;
        outgoing: Slide | null;
        gen: number;
    } | null>(null);
    const currentKeyRef = useRef('');
    const deckRef = useRef<Slide[]>([]);
    const deckIndexRef = useRef(0);

    const freshSlide = (slide: Slide | null | undefined): Slide | null => {
        if (!slide) return null;
        return slidesRef.current.find((row) => row.key === slide.key) || slide;
    };

    const startDeck = (avoidKey = '') => {
        const deck = buildPlayDeck(slidesRef.current, avoidKey) as Slide[];
        deckRef.current = deck;
        deckIndexRef.current = 0;
        return deck[0] ? freshSlide(deck[0]) : null;
    };

    useEffect(() => {
        if (!enabled || slides.length === 0) {
            setActive(false);
            setFrame(null);
            currentKeyRef.current = '';
            return undefined;
        }

        let idleTimer = 0;
        let cancelled = false;

        const clearIdle = () => {
            if (idleTimer) window.clearTimeout(idleTimer);
            idleTimer = 0;
        };

        const armIdle = () => {
            clearIdle();
            idleTimer = window.setTimeout(() => {
                if (cancelled) return;
                // Watching a trailer full screen is not idle.
                if (document.documentElement.dataset.trailerExpanded === '1') {
                    armIdle();
                    return;
                }
                const start = startDeck('');
                if (!start) return;
                currentKeyRef.current = start.key;
                setFrame({ current: start, outgoing: null, gen: 0 });
                setActive(true);
            }, delayMs);
        };

        const dismiss = () => {
            setActive(false);
            setFrame(null);
            currentKeyRef.current = '';
            armIdle();
        };

        // Native Back can follow the WebView keydown; useTvRemote treats a Back this
        // soon after closing as part of the same press (see SCREENSAVER_BACK_GRACE_MS).
        const markClosed = () => {
            try {
                document.documentElement.dataset.tvScreensaverClosedAt = String(Date.now());
            } catch {
                /* ignore */
            }
        };

        // Any key leaves the screensaver, but only closes it: the press (Back, Select, arrows)
        // must not also navigate or press whatever was focused on the page underneath.
        let swallowKeyUp = '';
        const onKeyDown = (event: KeyboardEvent) => {
            if (cancelled || document.visibilityState === 'hidden') return;
            if (activeRef.current) {
                const shownNow = slidesRef.current.find((row) => row.key === currentKeyRef.current);
                // A trailer slide also opens on Down (Up opens a library title, Down plays the trailer).
                const downOnTrailer = (event.key === 'ArrowDown' || event.keyCode === 40) && Boolean(shownNow?.item?.trailer);
                if (((event.key === 'ArrowUp' || event.keyCode === 38) || downOnTrailer) && onOpenItemRef.current) {
                    const shown = shownNow;
                    if (shown) {
                        const open = onOpenItemRef.current;
                        event.preventDefault();
                        event.stopImmediatePropagation();
                        swallowKeyUp = event.key || String(event.keyCode);
                        markClosed();
                        dismiss();
                        window.setTimeout(() => open(shown.item), 0);
                        return;
                    }
                }
                event.preventDefault();
                event.stopImmediatePropagation();
                swallowKeyUp = event.key || String(event.keyCode);
                markClosed();
            }
            dismiss();
        };
        const onKeyUp = (event: KeyboardEvent) => {
            if (!swallowKeyUp || (event.key || String(event.keyCode)) !== swallowKeyUp) return;
            swallowKeyUp = '';
            event.preventDefault();
            event.stopImmediatePropagation();
        };
        const onActivity = () => {
            if (cancelled) return;
            if (document.visibilityState === 'hidden') return;
            dismiss();
        };
        const onBackDismiss = () => {
            if (cancelled || !activeRef.current) return;
            markClosed();
            dismiss();
        };

        armIdle();
        window.addEventListener('keydown', onKeyDown, true);
        window.addEventListener('keyup', onKeyUp, true);
        window.addEventListener(TV_SCREENSAVER_DISMISS_EVENT, onBackDismiss);
        window.addEventListener('pointerdown', onActivity, true);
        window.addEventListener('wheel', onActivity, { capture: true, passive: true });
        const onVisibility = () => {
            if (document.visibilityState === 'hidden') {
                setActive(false);
                setFrame(null);
                currentKeyRef.current = '';
                clearIdle();
                return;
            }
            armIdle();
        };
        document.addEventListener('visibilitychange', onVisibility);

        // TV app: the screensaver is drawn natively and takes the remote, so its keys arrive here as one event.
        const offNative = isNativeHomeSupported()
            ? onNativeHomeEvent('screensaverPick', (data) => {
                if (cancelled || !activeRef.current) return;
                const shown = slidesRef.current.find((row) => row.key === currentKeyRef.current);
                const open = onOpenItemRef.current;
                markClosed();
                dismiss();
                if (data?.key === 'up' && open && shown) window.setTimeout(() => open(shown.item), 0);
            })
            : null;

        return () => {
            offNative?.();
            cancelled = true;
            clearIdle();
            window.removeEventListener('keydown', onKeyDown, true);
            window.removeEventListener('keyup', onKeyUp, true);
            window.removeEventListener(TV_SCREENSAVER_DISMISS_EVENT, onBackDismiss);
            window.removeEventListener('pointerdown', onActivity, true);
            window.removeEventListener('wheel', onActivity, true);
            document.removeEventListener('visibilitychange', onVisibility);
        };
    }, [enabled, slides.length, delayMs]);

    // Walk the shuffled deck. A finished pass is shuffled again and does not
    // repeat the slide that just played. Source order is never the play order.
    useEffect(() => {
        if (!active || slides.length <= 1) return undefined;
        const id = window.setInterval(() => {
            const pool = slidesRef.current;
            if (pool.length <= 1) return;
            const currentKey = currentKeyRef.current;
            const outgoing = pool.find((row) => row.key === currentKey) || null;
            const inPool = (slide: Slide | null | undefined) => (
                slide ? pool.find((row) => row.key === slide.key) || null : null
            );
            let deck = deckRef.current;
            let nextIndex = deckIndexRef.current + 1;
            let next: Slide | null = null;
            while (nextIndex < deck.length && !next) {
                const candidate = inPool(deck[nextIndex]);
                if (candidate && candidate.key !== currentKey) next = candidate;
                else nextIndex += 1;
            }
            if (!next) {
                next = startDeck(currentKey);
                nextIndex = 0;
                if (next && next.key === currentKey) return;
            }
            if (!next) return;
            deckIndexRef.current = nextIndex;
            currentKeyRef.current = next.key;
            setFrame((prev) => ({
                current: next as Slide,
                outgoing: outgoing || prev?.current || null,
                gen: (prev?.gen || 0) + 1,
            }));
        }, slideMs);
        return () => window.clearInterval(id);
    }, [active, slides.length, slideMs]);

    // Drop the outgoing layer after the crossfade finishes.
    useEffect(() => {
        if (!frame?.outgoing) return undefined;
        const timer = window.setTimeout(() => {
            setFrame((prev) => (prev ? { ...prev, outgoing: null } : prev));
        }, CROSSFADE_MS);
        return () => window.clearTimeout(timer);
    }, [frame?.gen, frame?.outgoing]);

    // If the pool reshuffles while active, keep the same title but pick up a new background.
    useEffect(() => {
        if (!active || !slides.length) return;
        const match = slides.find((row) => row.key === currentKeyRef.current);
        if (!match) {
            const start = startDeck('');
            if (!start) return;
            currentKeyRef.current = start.key;
            setFrame({ current: start, outgoing: null, gen: 0 });
            return;
        }
        setFrame((prev) => {
            if (prev?.current?.key === match.key && prev.current.artUrl === match.artUrl) return prev;
            return {
                current: match,
                outgoing: prev?.current && prev.current.artUrl !== match.artUrl ? prev.current : null,
                gen: (prev?.gen || 0) + 1,
            };
        });
    }, [active, slides]);

    useEffect(() => {
        if (!active || !frame?.current) return undefined;
        const upcoming = deckRef.current[deckIndexRef.current + 1];
        const url = upcoming
            ? (slides.find((row) => row.key === upcoming.key)?.artUrl || upcoming.artUrl)
            : '';
        if (!url || url === frame.current.artUrl) return undefined;
        const img = new Image();
        img.decoding = 'async';
        img.src = url;
        return undefined;
    }, [active, frame, slides]);

    useEffect(() => {
        if (!active || isNativeHomeSupported()) return undefined;
        const tick = () => setClock(formatClock(new Date()));
        tick();
        const id = window.setInterval(tick, 1000);
        return () => window.clearInterval(id);
    }, [active]);

    const [fact, setFact] = useState('');
    const factSlide = frame?.current || null;
    const factKey = factSlide ? factSlide.key : '';
    useEffect(() => {
        setFact('');
        if (!active || !showFacts || !factSlide || !factSlide.factTitle) return undefined;
        let cancelled = false;
        void loadFacts(factSlide).then((facts) => {
            if (cancelled || !facts.length) return;
            setFact(facts[Math.floor(Math.random() * facts.length)]);
        });
        return () => { cancelled = true; };
    }, [active, showFacts, factKey]);

    // TV app: send the current frame to the native view.
    const native = isNativeHomeSupported();
    const [weatherNow, setWeatherNow] = useState<WeatherNow | null>(() => (native && weather !== 'off' ? cachedWeather(weatherCity) : null));
    useEffect(() => {
        if (!native || !active || weather === 'off') return undefined;
        let cancelled = false;
        const pull = () => { void loadWeather(weatherCity).then((next) => { if (!cancelled && next) setWeatherNow(next); }); };
        pull();
        const id = window.setInterval(pull, 10 * 60_000);
        return () => { cancelled = true; window.clearInterval(id); };
    }, [native, active, weather, weatherCity]);
    useEffect(() => {
        if (!native) return undefined;
        if (!active || !frame?.current) {
            nativeScreensaverHide();
            return undefined;
        }
        const cur = frame.current;
        const isClockLook = look === 'clock';
        const isGal = look === 'gallery';
        const isSpot = look === 'spotlight';
        const isWallLook = look === 'posters';
        const nativePos: PlayerScreensaverClockPos = isClockLook
            ? (clockPos === 'topLeft' || clockPos === 'topRight' || clockPos === 'bottomRight' ? clockPos : 'bottomLeft')
            : ((isGal || isSpot) && clockPos === 'bottomLeft' ? 'topRight' : clockPos);
        const upcoming = deckRef.current[deckIndexRef.current + 1];
        const nextArt = upcoming ? (slides.find((row) => row.key === upcoming.key)?.artUrl || upcoming.artUrl) : '';
        const nudge = shiftClock ? CLOCK_NUDGES[Math.abs(frame.gen) % CLOCK_NUDGES.length] : null;
        const f = wantsFahrenheit(weatherUnit);
        const sameCorner = weather !== 'off' && ((weatherPos === 'bottomRight' && nativePos === 'bottomRight') || (weatherPos === 'bottomLeft' && nativePos === 'bottomLeft' && !isClockLook));
        const weatherPayload = weather !== 'off' && weatherNow ? {
            pos: weatherPos,
            raised: sameCorner,
            temp: formatTemp(weatherNow.tempC, f),
            text: weather === 'minimal' || weather === 'badge' ? '' : weatherNow.text,
            city: weather === 'glass' || weather === 'stacked' || weather === 'forecast' ? (weatherNow.city || '') : '',
            days: weather === 'forecast'
                ? weatherNow.days.map((day, i) => ({ l: day.label, hi: formatTemp(i === 0 ? weatherNow.tempC : day.hi, f), lo: formatTemp(day.lo, f) }))
                : [],
        } : null;
        nativeScreensaverSet(JSON.stringify({
            look,
            dim,
            size: clockSize,
            transition,
            slideMs,
            gen: frame.gen,
            art: cur.artUrl,
            nextArt,
            logo: cur.logoUrl,
            title: cur.title,
            meta: cur.meta,
            summary: cur.summary,
            details: info === 'details' || isSpot,
            showTitle: !isClockLook && !isWallLook && info !== 'clock',
            posters: isWallLook ? slides.filter((slide) => slide.posterUrl).map((slide) => slide.posterUrl) : [],
            rows: isWallLook && isWeakTvDevice() ? 2 : 3,
            clockPos: nativePos,
            showClock: isClockLook || nativePos !== 'off',
            watermark: showSource ? String(sourceLabel || '').trim() : '',
            nudge,
            fact,
            canOpen: Boolean(onOpenItem),
            trailer: Boolean(cur.item?.trailer),
            weather: weatherPayload,
        }));
    }, [native, active, frame, look, dim, clockSize, transition, slideMs, info, clockPos, shiftClock, showSource, sourceLabel, fact, weather, weatherPos, weatherUnit, weatherNow, slides, onOpenItem]);
    useEffect(() => {
        if (!native) return undefined;
        return () => nativeScreensaverHide();
    }, [native]);

    if (!active || !frame?.current) return null;
    if (native) {
        // The page keeps a hidden marker: other code looks for it to know the screensaver is up.
        return createPortal(<div data-tv-screensaver="1" aria-hidden className="invisible fixed left-0 top-0 h-px w-px" />, document.body);
    }

    const { current, gen } = frame;
    // An instant swap has no outgoing picture to fade out.
    const outgoing = transition === 'instant' ? null : frame.outgoing;
    const watermark = showSource ? String(sourceLabel || '').trim() : '';
    const clockNudge = shiftClock ? CLOCK_NUDGES[Math.abs(gen) % CLOCK_NUDGES.length] : null;

    const isClockStyle = look === 'clock';
    const isWall = look === 'posters';
    const isGallery = look === 'gallery';
    const isSpotlight = look === 'spotlight';
    // Gallery and Spotlight keep the bottom-left for the picture's details: the clock goes top right.
    const pos: PlayerScreensaverClockPos = isClockStyle
        ? (clockPos === 'topLeft' || clockPos === 'topRight' || clockPos === 'bottomRight' ? clockPos : 'bottomLeft')
        : ((isGallery || isSpotlight) && clockPos === 'bottomLeft' ? 'topRight' : clockPos);
    const showClock = isClockStyle || pos !== 'off';
    const clockInFooter = showClock && pos === 'bottomLeft';
    const clockFloats = showClock && pos !== 'bottomLeft' && pos !== 'off';
    const showTitle = !isClockStyle && !isWall && info !== 'clock';
    const showDetails = showTitle && (info === 'details' || isSpotlight);

    // Weather and clock in the same bottom corner share a row: weather left of a right clock, right of a left one.
    const weatherOn = weather !== 'off';
    const weatherBeside = weatherOn && (
        (clockFloats && pos === 'bottomRight' && weatherPos === 'bottomRight')
        || (clockInFooter && weatherPos === 'bottomLeft')
    );
    const weatherAlone = weatherOn && !weatherBeside;
    const weatherNode = (inline: boolean) => (
        <PlayerScreensaverWeatherBlock style={weather as Exclude<PlayerScreensaverWeather, 'off'>} unit={weatherUnit} city={weatherCity} inline={inline} />
    );

    const clockBlock = (
        <>
            {watermark ? <p className="player-tv-screensaver-watermark">{watermark}</p> : null}
            <p
                className="player-tv-screensaver-clock"
                style={clockNudge ? { transform: `translate(${clockNudge.x}px, ${clockNudge.y}px)` } : undefined}
            >
                {clock}
            </p>
        </>
    );

    const picture = (
        <>
            {outgoing ? (
                <img
                    key={`out-${outgoing.key}-${gen}`}
                    alt=""
                    className="player-tv-screensaver-slide player-tv-screensaver-slide--exit"
                    src={outgoing.artUrl}
                    draggable={false}
                />
            ) : null}
            <img
                key={`cur-${current.key}-${gen}`}
                alt=""
                className={`player-tv-screensaver-slide${outgoing ? ' player-tv-screensaver-slide--enter' : ''}${
                    look === 'panZoom' ? (gen % 2 ? ' player-tv-screensaver-slide--pan-b' : ' player-tv-screensaver-slide--pan-a') : ''
                }`}
                src={current.artUrl}
                draggable={false}
                onError={() => setBrokenKeys((prev) => (prev.includes(current.key) ? prev : [...prev, current.key]))}
            />
        </>
    );

    // Poster wall: a few rows of posters drifting in opposite directions. Fewer on a slow stick.
    const wallPosters = isWall ? slides.filter((slide) => slide.posterUrl) : [];
    const weak = isWall && isWeakTvDevice();
    const wallRows = weak ? 2 : 3;
    // Half a row (one copy) must be wider than the screen, or the loop shows a gap: 28vh posters
    // are about 0.19 of the screen height wide each, so ten always cover it.
    const perRow = 10;
    const wall = isWall ? (
        <div className="player-tv-screensaver-wall" aria-hidden>
            {Array.from({ length: wallRows }, (_, rowIndex) => {
                const row = wallPosters.length
                    ? Array.from({ length: perRow }, (_, i) => wallPosters[(rowIndex * 3 + i) % wallPosters.length])
                    : [];
                return (
                    <div
                        key={rowIndex}
                        className={`player-tv-screensaver-wall-row${rowIndex % 2 ? ' is-reverse' : ''}`}
                        style={{ '--ss-row-ms': `${70_000 + rowIndex * 14_000}ms` } as React.CSSProperties}
                    >
                        {[...row, ...row].map((slide, i) => (
                            <img key={`${slide.key}-${i}`} alt="" className="player-tv-screensaver-wall-poster" src={slide.posterUrl} draggable={false} />
                        ))}
                    </div>
                );
            })}
        </div>
    ) : null;

    const infoBlock = showTitle ? (
        <>
            {current.logoUrl ? (
                <PlayerClearLogo
                    src={current.logoUrl}
                    alt={current.title}
                    className="player-tv-screensaver-logo"
                    growSmall
                />
            ) : current.title ? (
                <p className="player-tv-screensaver-title">{current.title}</p>
            ) : null}
            {showDetails && current.meta ? <p className="player-tv-screensaver-meta">{current.meta}</p> : null}
            {showDetails && current.summary ? <p className="player-tv-screensaver-summary">{current.summary}</p> : null}
        </>
    ) : null;

    // Portal to <body>: inside Home a parent stacking context let the nav rail draw on top.
    // --ss-slide-ms: pan and zoom lasts exactly one picture (its direction alternates per slide).
    return createPortal((
        <div
            className={`player-tv-screensaver player-tv-screensaver--${look} player-tv-screensaver--dim-${dim} player-tv-screensaver--size-${clockSize}${
                transition === 'instant' ? ' player-tv-screensaver--instant' : ''
            }`}
            data-tv-screensaver="1"
            aria-hidden
            style={{ '--ss-slide-ms': `${slideMs}ms` } as React.CSSProperties}
        >
            {isWall ? wall : (isGallery ? <div className="player-tv-screensaver-frame">{picture}</div> : picture)}
            <div className="player-tv-screensaver-scrim" />
            {onOpenItem ? (
                <div className="player-tv-screensaver-up" aria-hidden>
                    <svg viewBox="0 0 24 24" width="44" height="44" fill="none" stroke="currentColor" strokeWidth="2.6" strokeLinecap="round" strokeLinejoin="round">
                        <path d="M5 15l7-7 7 7" />
                    </svg>
                </div>
            ) : null}
            {clockFloats ? (
                <div className={`player-tv-screensaver-float player-tv-screensaver-float--${pos}`}>
                    {weatherBeside && pos === 'bottomRight' ? (
                        <div className="ss-clock-row">{weatherNode(true)}<div className="ss-clock-col">{clockBlock}</div></div>
                    ) : clockBlock}
                </div>
            ) : null}
            {fact && showTitle ? (
                <p className="player-tv-screensaver-fact">
                    <span>Did you know?</span>
                    {fact}
                </p>
            ) : null}
            {weatherAlone && weatherPos === 'bottomRight' ? weatherNode(false) : null}
            <div className="player-tv-screensaver-footer">
                {clockInFooter ? (
                    weatherBeside ? <div className="ss-clock-row">
                        <div className="ss-clock-col">{clockBlock}</div>
                        {weatherNode(true)}
                    </div> : clockBlock
                ) : null}
                {infoBlock}
                {weatherAlone && weatherPos === 'bottomLeft' ? weatherNode(true) : null}
            </div>
        </div>
    ), document.body);
};
