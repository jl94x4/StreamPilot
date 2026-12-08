import { useEffect, useRef, useState } from 'react';
import {
    isNativeHomeSupported,
    nativeBrowseFocus,
    nativeBrowseSet,
    nativeDetailsHandOverToHome,
    nativeHomeExitApp,
    nativeHomeHide,
    nativeHomeReleaseFocus,
    nativeHomeSetBlocked,
    nativeHomeSetShift,
    onNativeHomeEvent,
    setNativeHomeStageClear,
} from '../plex-client/nativeHome';
import { openTvSideNav, peekRememberedTvFocusKey, rememberTvFocusKey, setNativeBrowseFocusKey, restoreTvFocusWhenReady, setTvBrowseReturnPoster } from '../plex-client/useTvRemote';
import { loadKotlinWatchlistScreen, loadKotlinWatchlistState, placeNativeTitle, type KotlinLibraryPage, type KotlinWatchlistScreen } from '../plex-client/nativePlexClient';
import { buildNativeBrowsePayload, measureBrowseLayout, type BrowseCaptions, type BrowseLayoutMeasure } from './nativeBrowsePayload';
import { measureStudiosLayout, buildStudiosPayload, type StudioSection } from './nativeStudiosPayload';
import { whiteLogoDataUrl } from './PlayerWhiteLogo';
import { PERF_FLAGS_EVENT, readPerfFlags } from './PlayerPerfOverlay';
import { PLAYER_APP_BASE } from './paths';
import { visibleEl } from './nativeScan';
import { TV_FLOOR_RGB } from './tvSurface';
import type { PlayerItem } from './types';
import { rectZoomFix } from '../shared/ui';

const OWNER = 'browse';
const GRID = '[data-tv-browse-grid="1"]';
const ROOT = '[data-tv-library="1"], [data-tv-watchlist="1"], [data-tv-browse-root="1"]';
export const NATIVE_BROWSE_FOCUS_EVENT = 'smp-browse-native-focus';
const TV_OVERLAY_OPEN = '[data-tv-item-menu="1"], [data-tv-select-menu="1"], [data-tv-resume-dialog="1"], [data-tv-season-watch-dialog="1"], [data-tv-still-watching-dialog="1"], [data-tv-whats-new="1"], [data-tv-home-switch="1"], [data-tv-library-manager="1"], [data-tv-version-dialog="1"], [data-tv-track-dialog="1"], [data-tv-settings-dialog="1"], [data-tv-filter-sheet="1"], [role="dialog"]';

/** The library last drawn: coming back to it (from a title) keeps the poster you were on. */
let lastDrawnKey = '';

type Options = {
    /** Browse tab of a TV library, page showing. */
    active: boolean;
    loading: boolean;
    error: boolean;
    items: PlayerItem[];
    /** Studios tab: tiles in titled sections instead of posters (items is ignored). */
    studios?: StudioSection[];
    onOpenTile?: (key: string) => void;
    captions: BrowseCaptions;
    tickPosition: string;
    /** Changes when a setting the cards depend on changes (spoiler shows): the grid asks Kotlin for its cards again. */
    redrawKey?: string;
    /** Changes when a different library starts. */
    resetKey: string;
    onOpenItem: (item: PlayerItem) => void;
    /** Watchlist with `smpNativeScreens=watchlist`: cards and layout come from the Kotlin client, not the page. */
    kotlinWatchlist?: boolean;
    /** With kotlinWatchlist: the screen heading (translated); Kotlin draws it and the page hides its own. */
    kotlinTitle?: string;
    /** Collection: the cards, heading and layout come from Kotlin through this (null = the page's own build). Like kotlinWatchlist but no skeleton / panels. */
    kotlinCards?: () => Promise<KotlinWatchlistScreen | null>;
    /** Collection / Studio with the Kotlin screen: the heading the loading boxes and the empty / failed panel sit under (also needs statusMessage, retryLabel, onRetry). */
    kotlinHeading?: { title: string; /** Empty: the plain one-line heading (Hub, like the Watchlist). */ eyebrow: string };
    /** Whether the native grid is up with its own heading (the page can then hide its copy). */
    onTitleDrawn?: (drawn: boolean) => void;
    /** With kotlinWatchlist: the empty / failed panel is drawn natively (message, Retry label, what Retry does). */
    statusMessage?: string;
    retryLabel?: string;
    onRetry?: () => void;
    /** The page keeps no copy of the grid: a long-press hands the item to this (one menu host), and Up / Right just stay on the card. */
    onLongPressItem?: (item: PlayerItem) => void;
    /**
     * Library Browse with the grid paging itself (stage 2): the first window comes from Kotlin (cards for exactly the page's own items),
     * the page's measured layout is kept, and the native grid fetches the windows after (and before) it. `pager` is what the grid needs
     * to ask Kotlin for them (library key, the filter / sort object as JSON, window size, how many rows ahead to fetch, UI strings).
     */
    kotlinWindow?: {
        load: (start: number, size: number, menuOpen: boolean) => Promise<KotlinLibraryPage | null>;
        start: number;
        pager: { key: string; query: string; size: number; lead: number; strings: string };
    };
    /** With kotlinWindow: whether the native grid is paging by itself now (the page then stops fetching more). */
    onPagerDrawn?: (on: boolean) => void;
};

const headerNodes = () => {
    const root = visibleEl(ROOT);
    if (!root) return [] as HTMLElement[];
    return Array.from(root.children).filter((el) => !el.classList.contains('player-library-body') && !el.matches(GRID) && !el.querySelector(GRID)) as HTMLElement[];
};

let headerOffset = 0;
const moveHeader = (offset: number) => {
    headerOffset = offset;
    const value = offset > 0.5 ? `translate3d(0, ${-offset}px, 0)` : '';
    headerNodes().forEach((el) => {
        if (el.style.transform !== value) el.style.transform = value;
    });
};

/**
 * A library's Browse grid drawn by the native view (NativeBrowseGrid), behind the page. The page keeps its
 * header, the A-Z bar and its own (invisible) copy of the grid, so menus, paging and every action are unchanged.
 */
// Tile opened last on the Studios tab, so Back from that studio lands on it again.
let studioReturnKey = '';
/** A letter jump on the A-Z bar: the poster to put the remote on once the native grid has the new titles. */
let jumpFocusKey = '';
// When the page last arrived by a history step (Back / Forward): a page with tabs (Library Browse) only hands the remote to
// the remembered card then, not when its tab was just chosen.
let lastPopAt = 0;
if (typeof window !== 'undefined') window.addEventListener('popstate', () => { lastPopAt = Date.now(); });
export const setNativeBrowseJumpKey = (key: string) => {
    jumpFocusKey = key;
};

/** The page's A-Z bar as the numbers the native bar draws from (layout units), or null when there is none (not sorted by Title). */
const measureAlpha = () => {
    const btns = Array.from(document.querySelectorAll<HTMLElement>('[data-tv-alpha="1"] [data-tv-alpha-btn]')).filter((el) => el.getClientRects().length > 0);
    if (btns.length < 3) return null;
    const r0 = btns[0].getBoundingClientRect();
    const r1 = btns[1].getBoundingClientRect();
    const f = (n: number) => Math.round(n * 100) / 100;
    const size = Number.parseFloat(getComputedStyle(btns[0]).fontSize) || 18;
    const zoom = Number.parseFloat(getComputedStyle(document.documentElement).zoom) || 1;
    return {
        cx: f(r0.left + r0.width / 2), top: f(r0.top), pitch: f(r1.top - r0.top), w: f(r0.width), h: f(r0.height), size: f(size * zoom),
        letters: btns.map((el) => ({ key: el.dataset.alphaKey === '__all' ? '' : String(el.dataset.alphaKey || ''), title: (el.textContent || '').trim() })),
    };
};

// Instances that currently have the native grid up: a page's delayed clean-up must not undo a newer one's set-up.
const drawing = new Set<object>();

export const useNativeBrowseGrid = ({
    active,
    loading,
    error,
    items,
    studios,
    onOpenTile,
    captions,
    tickPosition,
    redrawKey = '',
    resetKey,
    onOpenItem,
    kotlinWatchlist = false,
    kotlinTitle,
    kotlinCards,
    kotlinHeading,
    onTitleDrawn,
    statusMessage,
    retryLabel,
    onRetry,
    onLongPressItem,
    kotlinWindow,
    onPagerDrawn,
}: Options): boolean => {
    const [flag, setFlag] = useState(() => readPerfFlags().nativeHome);
    // Bumped when the sidebar opens or closes: the page re-flows its grid (fewer columns), so the native one re-measures.
    const [layoutTick, setLayoutTick] = useState(0);
    useEffect(() => {
        const onFlags = () => setFlag(readPerfFlags().nativeHome);
        window.addEventListener(PERF_FLAGS_EVENT, onFlags);
        return () => window.removeEventListener(PERF_FLAGS_EVENT, onFlags);
    }, []);
    const on = flag && isNativeHomeSupported() && document.documentElement.dataset.tv === '1';
    const tileCount = studios ? studios.reduce((n, section) => n + section.cards.length, 0) : 0;
    const showing = on && active && !loading && !error && (studios ? tileCount > 0 : items.length > 0);
    // Whitened logos (data URLs) for the Studios tiles, filled in as each one is ready. A key with null = no logo.
    const [logoTick, setLogoTick] = useState(0);
    const logosRef = useRef<Map<string, string | null>>(new Map());
    const studiosRef = useRef(studios);
    studiosRef.current = studios;
    const openTileRef = useRef(onOpenTile);
    openTileRef.current = onOpenTile;

    const itemsRef = useRef(items);
    itemsRef.current = items;
    const openRef = useRef(onOpenItem);
    openRef.current = onOpenItem;
    const captionsRef = useRef(captions);
    captionsRef.current = captions;
    // Watchlist with the Kotlin screen: while the list loads, Kotlin's heading and placeholder boxes are up.
    const skeleton = on && active && loading && !error && (kotlinWatchlist || Boolean(kotlinHeading)) && !studios;
    // ... and when it has nothing to show (empty list, or the load failed): the panel is native too.
    const statusKind: 'empty' | 'failed' | null = on && active && !loading && (kotlinWatchlist || Boolean(kotlinHeading)) && !studios && (error || items.length === 0) ? (error ? 'failed' : 'empty') : null;
    const statusRef = useRef(false);
    statusRef.current = statusKind !== null;
    const retryCbRef = useRef(onRetry);
    retryCbRef.current = onRetry;
    const longCbRef = useRef(onLongPressItem);
    longCbRef.current = onLongPressItem;
    const windowRef = useRef(kotlinWindow);
    windowRef.current = kotlinWindow;
    const pagerCbRef = useRef(onPagerDrawn);
    pagerCbRef.current = onPagerDrawn;
    // Items the grid paged in by itself (no page copy): kept by key so open / menu still find them.
    const pagedItemsRef = useRef<Map<string, PlayerItem>>(new Map());
    const skeletonRef = useRef(false);
    const showingRef = useRef(false);
    showingRef.current = showing;
    const shownRef = useRef(false);
    const payloadRef = useRef('');
    const lastKeyRef = useRef('');
    const handoffUntilRef = useRef(0);
    const retryRef = useRef(0);
    const tokenRef = useRef<object>({});
    // Kotlin-built Watchlist cards: fetched once per list of items (the layout for the open and closed menu comes with them).
    const kotlinRef = useRef<{ items: PlayerItem[]; redraw: string; data: KotlinWatchlistScreen | null } | null>(null);
    const drawGenRef = useRef(0);
    const titleCbRef = useRef(onTitleDrawn);
    titleCbRef.current = onTitleDrawn;
    // A draw superseded while Kotlin was still answering must not lose the 'first show' / 'fresh list' of the one that came before.
    const pendingFirstRef = useRef(false);
    const pendingFreshRef = useRef(false);

    useEffect(() => {
        window.clearTimeout(retryRef.current);
        if (skeleton || statusKind) {
            const gen = ++drawGenRef.current;
            const menuOpen = document.documentElement.dataset.tvNavOpen === '1';
            const state = statusKind || 'loading';
            void loadKotlinWatchlistState(state, { title: kotlinHeading ? kotlinHeading.title : kotlinTitle, message: statusMessage, retry: retryLabel, menuOpen, ...(kotlinHeading?.eyebrow ? { eyebrow: kotlinHeading.eyebrow } : {}) }).then((json) => {
                if (!json || gen !== drawGenRef.current) return;
                skeletonRef.current = true;
                shownRef.current = true;
                drawing.add(tokenRef.current);
                nativeDetailsHandOverToHome();
                setNativeHomeStageClear(true, ROOT);
                document.documentElement.dataset.nativeBrowse = '1';
                payloadRef.current = '';
                lastDrawnKey = '';
                // A failed screen has the Retry button: the remote goes to it.
                void nativeBrowseSet(json, 960, true, TV_FLOOR_RGB, statusKind === 'failed').then((ok) => titleCbRef.current?.(ok));
            });
            return;
        }
        const clearDom = () => {
            delete document.documentElement.dataset.nativeBrowse;
        delete document.documentElement.dataset.nativeAlpha;
            moveHeader(0);
        };
        if (!showing) {
            titleCbRef.current?.(false);
            if (shownRef.current) {
                shownRef.current = false;
                drawing.delete(tokenRef.current);
                payloadRef.current = '';
                if (drawing.size === 0) clearDom();
                void nativeHomeHide(OWNER).then((hidden) => {
                    if (!hidden) return;
                    if (drawing.size === 0) setNativeHomeStageClear(false);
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
        // No copy of the grid on the page (Kotlin Watchlist, native actions): nothing to measure, only whether the page is on screen.
        const noCopy = Boolean(longCbRef.current) && (kotlinWatchlist || Boolean(kotlinCards)) && !studios;
        const pageUp = noCopy && Array.from(document.querySelectorAll<HTMLElement>('[data-tv-watchlist="1"], [data-tv-browse-root="1"]')).some((el) => el.getClientRects().length > 0);
        // Library Browse: Kotlin works the layout out (not music), so the page's copy may be gone; keep the measured one as the fallback.
        const libraryUp = Boolean(kotlinWindow) && !studios && Array.from(document.querySelectorAll<HTMLElement>('[data-tv-browse-root="1"]')).some((el) => el.getClientRects().length > 0);
        const measured = noCopy ? (pageUp ? { layout: {}, vw: 960 } : null) : studios ? measureStudiosLayout() : (measureBrowseLayout() || (libraryUp ? { layout: null as unknown as BrowseLayoutMeasure, vw: 960 } : null));
        if (!measured) {
            // Not on screen (a detail page is over this one) or not laid out yet: forget what was drawn and look again shortly,
            // so coming back redraws the grid.
            shownRef.current = false;
            drawing.delete(tokenRef.current);
            payloadRef.current = '';
            retryRef.current = window.setTimeout(() => {
                if (showingRef.current) setLayoutTick((n) => n + 1);
            }, 500);
            return;
        }
        const firstShow = !shownRef.current || skeletonRef.current;
        skeletonRef.current = false;
        shownRef.current = true;
        drawing.add(tokenRef.current);
        nativeDetailsHandOverToHome();
        setNativeHomeStageClear(true, ROOT);
        document.documentElement.dataset.nativeBrowse = '1';
        if (window.scrollY || document.documentElement.scrollTop) window.scrollTo(0, 0);
        const fresh = lastDrawnKey !== resetKey;
        lastDrawnKey = resetKey;
        const jsJson = () => (studios
            ? buildStudiosPayload(studios, measured.layout as Record<string, unknown>, logosRef.current)
            : buildNativeBrowsePayload(items, measured.layout as BrowseLayoutMeasure, captionsRef.current, tickPosition));
        const gen = ++drawGenRef.current;
        if (firstShow) pendingFirstRef.current = true;
        if (fresh) pendingFreshRef.current = true;
        const draw = (json: string, vw: number) => {
            if (gen !== drawGenRef.current || !showingRef.current) return;
            const firstShow = pendingFirstRef.current;
            const fresh = pendingFreshRef.current;
            if (!firstShow && !fresh && json === payloadRef.current) return;
            pendingFirstRef.current = false;
            pendingFreshRef.current = false;
            payloadRef.current = json;
            const back = studios && firstShow ? studioReturnKey : '';
            if (studios) studioReturnKey = '';
            const hasTitle = json.includes('"title":{');
            void nativeBrowseSet(json, vw, fresh, TV_FLOOR_RGB, firstShow).then((ok) => {
                titleCbRef.current?.(ok && hasTitle);
                if (jumpFocusKey) {
                    const want = jumpFocusKey;
                    if (itemsRef.current.some((row) => String(row.ratingKey || '') === want)) {
                        jumpFocusKey = '';
                        void nativeBrowseFocus(want);
                        return;
                    }
                }
                if (back) {
                    void nativeBrowseFocus(back); // Back from a studio lands on the tile you opened
                    return;
                }
                // Library Browse (tabs drawn natively, no page focus to check): Back from a title lands on the card you opened.
                if (firstShow && !studios && !document.querySelector('[data-tv-browse-root="1"]') && Date.now() - lastPopAt < 4000) {
                    const back = peekRememberedTvFocusKey();
                    if (back && (items as Array<{ ratingKey?: string }>).some((row) => String(row.ratingKey || '') === back)) {
                        const land = () => {
                            if (!document.querySelector(TV_OVERLAY_OPEN) && document.documentElement.getAttribute('data-tv-nav-open') !== '1') void nativeBrowseFocus(back);
                        };
                        window.setTimeout(land, 450);
                        window.setTimeout(land, 1100);
                    }
                }
                // Collection / Studio pages have no tabs to hold the focus: the grid takes it when nothing else has.
                if (firstShow && document.querySelector('[data-tv-browse-root="1"]')) {
                    const focused = document.activeElement as HTMLElement | null;
                    const idle = !focused || focused === document.body || focused === document.documentElement || focused.id === 'root';
                    // Back from a title lands on the card you opened (the page's remembered key), else the first card.
                    const kept = peekRememberedTvFocusKey();
                    const keptHere = Boolean(kept) && (items as Array<{ ratingKey?: string }>).some((row) => String(row.ratingKey || '') === kept);
                    const first = studios ? '' : (keptHere ? kept : String((items as Array<{ ratingKey?: string }>)[0]?.ratingKey || ''));
                    if (idle && first) {
                        const take = () => {
                            const now = document.activeElement as HTMLElement | null;
                            const still = !now || now === document.body || now === document.documentElement || now.id === 'root';
                            if (still && !document.querySelector(TV_OVERLAY_OPEN) && document.documentElement.getAttribute('data-tv-nav-open') !== '1') {
                                void nativeBrowseFocus(first);
                            }
                        };
                        window.setTimeout(take, 350);
                        window.setTimeout(take, 900);
                    }
                }
            });
        };
        if (kotlinWindow && !studios) {
            const win = kotlinWindow;
            const gen2 = gen;
            void win.load(win.start, items.length, document.documentElement.dataset.tvNavOpen === '1').then((data) => {
                if (gen2 !== drawGenRef.current) return;
                if (data && data.cards.length === items.length && items.length > 0) {
                    (data.items || []).forEach((row) => pagedItemsRef.current.set(String((row as { ratingKey?: string }).ratingKey || ''), row as unknown as PlayerItem));
                    // The A-Z bar (sort by Title): measured off the page's own bar, then drawn and run by the native grid; the web one is hidden.
                    const alpha = measureAlpha();
                    if (alpha) document.documentElement.dataset.nativeAlpha = '1';
                    else delete document.documentElement.dataset.nativeAlpha;
                    const payload = JSON.stringify({
                        items: data.cards,
                        layout: data.layout || measured.layout,
                        pager: { ...win.pager, offset: data.offset, total: data.total },
                        ...(alpha ? { alpha } : {}),
                    });
                    draw(payload, data.vw || measured.vw);
                    pagerCbRef.current?.(true);
                } else {
                    pagerCbRef.current?.(false);
                    delete document.documentElement.dataset.nativeAlpha;
                    // Kotlin has no answer (or a different list): the page's own build and paging, which needs its measured layout.
                    if (measured.layout) draw(jsJson(), measured.vw);
                    else retryRef.current = window.setTimeout(() => { if (showingRef.current) setLayoutTick((n) => n + 1); }, 400);
                }
            });
            return;
        }
        if ((kotlinWatchlist || kotlinCards) && !studios) {
            const menuOpen = document.documentElement.dataset.tvNavOpen === '1';
            const build = (data: KotlinWatchlistScreen) => {
                const layout = menuOpen ? data.layouts.open : data.layouts.closed;
                const title = placeNativeTitle(data.title, layout);
                draw(JSON.stringify({ items: data.cards, layout, title }), data.vw || measured.vw);
            }
            const have = kotlinRef.current;
            if (have && have.items === items && have.redraw === redrawKey && have.data) {
                build(have.data);
            } else {
                void (kotlinCards ? kotlinCards() : loadKotlinWatchlistScreen(kotlinTitle)).then((data) => {
                    kotlinRef.current = { items, redraw: redrawKey, data };
                    if (data && data.cards.length === items.length) build(data);
                    else draw(jsJson(), measured.vw); // Kotlin has no answer (or a different list): the page's own build
                });
            }
            return;
        }
        draw(jsJson(), measured.vw);
    }, [showing, skeleton, statusKind, statusMessage, retryLabel, items, studios, resetKey, tickPosition, redrawKey, layoutTick, logoTick]);

    // Studios: make the white logos once, then redraw (batched, so a few updates at most).
    useEffect(() => {
        if (!showing || !studios) return undefined;
        let cancelled = false;
        let timer = 0;
        const bump = () => {
            if (timer || cancelled) return;
            timer = window.setTimeout(() => {
                timer = 0;
                if (!cancelled) setLogoTick((n) => n + 1);
            }, 350);
        };
        studios.forEach((section) => section.cards.forEach((card) => {
            const key = card.logoPath || '';
            if (!key || logosRef.current.has(key)) return;
            void whiteLogoDataUrl(key).then((url) => {
                if (cancelled) return;
                logosRef.current.set(key, url);
                bump();
            });
        }));
        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
    }, [showing, studios]);

    useEffect(() => () => {
        if (!shownRef.current) return;
        shownRef.current = false;
        drawing.delete(tokenRef.current);
        if (drawing.size > 0) return;
        // (the cleanup above returns early when another page, the one underneath, draws the grid now: leave it up)
        delete document.documentElement.dataset.nativeBrowse;
        delete document.documentElement.dataset.nativeAlpha;
        moveHeader(0);
        void nativeHomeHide(OWNER).then((hidden) => {
            if (hidden && drawing.size === 0) setNativeHomeStageClear(false);
        });
    }, []);

    useEffect(() => {
        if (!on) return undefined;
        const find = (key: string) => itemsRef.current.find((candidate) => String(candidate.ratingKey || '') === key) || pagedItemsRef.current.get(key) || null;
        const offWindow = onNativeHomeEvent('browseWindow', (data) => {
            try {
                (JSON.parse(String(data.key || '[]')) as PlayerItem[]).forEach((row) => pagedItemsRef.current.set(String(row.ratingKey || ''), row));
            } catch {
                /* ignore */
            }
        });
        const posterFor = (key: string) => Array.from(document.querySelectorAll<HTMLElement>(`${GRID} [data-tv-poster-btn="1"]`))
            .find((el) => el.getAttribute('data-tv-key') === key) || null;
        let rememberTimer = 0;
        const offOpen = onNativeHomeEvent('browseOpen', (data) => {
            const key = String(data.key || '');
            if (key === '__retry') {
                if (statusRef.current) retryCbRef.current?.();
                return;
            }
            if (!showingRef.current) return;
            if (studiosRef.current) {
                studioReturnKey = key;
                openTileRef.current?.(key);
                return;
            }
            const item = find(key);
            if (item) openRef.current(item);
        });
        // The native title page opened from a poster closed (its last Back): the remote goes back to that poster.
        const offNavPage = onNativeHomeEvent('navPage', (data) => {
            if (data.key === '1') document.documentElement.dataset.nativeNavPage = '1';
            else delete document.documentElement.dataset.nativeNavPage;
        });
        const offNavBack = onNativeHomeEvent('navBack', () => {
            if (!showingRef.current) return;
            // The page tore the native grid down when the title page covered it: draw it again, then put the remote on the poster.
            // The redraw focuses the first card, which would overwrite the remembered key: take it now.
            const back = lastKeyRef.current || '';
            payloadRef.current = '';
            shownRef.current = false;
            setLayoutTick((n) => n + 1);
            window.setTimeout(() => { void nativeBrowseFocus(back); }, 450);
            window.setTimeout(() => { void nativeBrowseFocus(back); }, 1100);
        });
        const offFocus = onNativeHomeEvent('browseFocus', (data) => {
            if (!showingRef.current) return;
            const key = String(data.key || '');
            lastKeyRef.current = key;
            setNativeBrowseFocusKey(key);
            const index = Number(data.rowId);
            if (Number.isFinite(index)) {
                window.dispatchEvent(new CustomEvent(NATIVE_BROWSE_FOCUS_EVENT, { detail: { index, title: find(key)?.title } }));
            }
            // Back from a title lands on the same poster: the page's own memory of where you were.
            window.clearTimeout(rememberTimer);
            rememberTimer = window.setTimeout(() => rememberTvFocusKey(key), 250);
        });
        const offLong = onNativeHomeEvent('browseLongPress', (data) => {
            if (!showingRef.current) return;
            const key = String(data.key || '');
            if (!key) return;
            if (longCbRef.current) {
                const picked = find(key);
                if (!picked) return;
                longCbRef.current(picked);
                // No page poster for the menu to hand the focus back to: when it closes, the grid takes it again on the same card.
                const root = document.documentElement;
                let opened = false;
                const watch = new MutationObserver(() => {
                    if (root.dataset.tvMenuOpen === '1') {
                        opened = true;
                    } else if (opened) {
                        watch.disconnect();
                        window.setTimeout(() => { if (showingRef.current) void nativeBrowseFocus(key); }, 60);
                    }
                });
                watch.observe(root, { attributes: true, attributeFilter: ['data-tv-menu-open'] });
                window.setTimeout(() => { if (!opened) watch.disconnect(); }, 4000);
                return;
            }
            const started = Date.now();
            const tryOpen = () => {
                const poster = posterFor(key);
                if (poster) {
                    window.dispatchEvent(new CustomEvent('smp-tv-poster-menu', { detail: { ratingKey: key, poster, handled: false } }));
                    return;
                }
                if (Date.now() - started < 1500) window.setTimeout(tryOpen, 50);
            };
            tryOpen();
        });
        // Up from the first row / Right from the last column: the page runs the key from that poster.
        const offHandoff = onNativeHomeEvent('browseHandoff', (data) => {
            if (!showingRef.current) return;
            // A card the grid paged in has no page poster: the last page poster stands in as the return target.
            const poster = posterFor(String(data.key || ''))
                || (windowRef.current ? Array.from(document.querySelectorAll<HTMLElement>(`${GRID} [data-tv-poster-btn="1"]`)).pop() || null : null);
            const dir = String(data.rowId || '');
            if (!dir) return;
            if (!poster && longCbRef.current) {
                void nativeBrowseFocus(String(data.key || '')); // no copy of the grid and nothing above or beside it: stay put
                return;
            }
            if (!poster) return;
            handoffUntilRef.current = Date.now() + 900;
            setTvBrowseReturnPoster(poster);
            const focusEl = (el: HTMLElement | null) => {
                if (!el) return false;
                try {
                    el.focus({ preventScroll: true });
                } catch {
                    el.focus();
                }
                return true;
            };
            if (dir === 'up') {
                const first = visibleEl('[data-tv-library-filters="1"] [data-tv-item="1"], [data-tv-library-filters="1"] [data-tv-key]');
                const tab = visibleEl(
                    '[data-tv-library-tabs="1"] [aria-current="page"], [data-tv-library-tabs="1"] [data-tv-item="1"]',
                );
                if (!focusEl(first || tab)) void nativeBrowseFocus(String(data.key || '')); // nothing above (Watchlist): stay put
                return;
            }
            if (studiosRef.current) {
                void nativeBrowseFocus(String(data.key || '')); // no A–Z bar here: stay on the tile
                return;
            }
            // Right from the last column: the A–Z bar, on the letter of this title.
            const letters = Array.from(document.querySelectorAll<HTMLElement>('[data-tv-alpha="1"] [data-tv-item="1"]')).filter((el) => el.getClientRects().length > 0);
            const title = String(find(String(data.key || ''))?.title || '').trim().charAt(0).toUpperCase();
            const want = /[A-Z]/.test(title) ? title : '#';
            const pick = letters.find((el) => (el.textContent || '').trim().toUpperCase() === want) || letters[0] || null;
            if (!focusEl(pick)) void nativeBrowseFocus(String(data.key || ''));
        });
        const offBack = onNativeHomeEvent('back', () => {
            if (!showingRef.current && !statusRef.current) return;
            // Scrolled down the grid, the tabs are off the top of the screen: Back used to focus them out of sight (nothing seemed
            // to happen). Bring the grid back to the top first, then put the remote on the tabs.
            const firstKey = String(itemsRef.current[0]?.ratingKey || '');
            if (headerOffset > 0.5 && firstKey) {
                void nativeBrowseFocus(firstKey).then(() => {
                    window.setTimeout(() => {
                        void nativeHomeReleaseFocus().then(() => {
                            const done = typeof window.__SMP_HANDLE_BACK__ === 'function' && window.__SMP_HANDLE_BACK__();
                            if (!done) void nativeHomeExitApp();
                        });
                    }, 220);
                });
                return;
            }
            const handled = typeof window.__SMP_HANDLE_BACK__ === 'function' && window.__SMP_HANDLE_BACK__();
            if (!handled) void nativeHomeExitApp();
        });
        const offHoldEnd = onNativeHomeEvent('holdEnd', () => {
            if (document.documentElement.dataset.nativeMenu === '1') return; // the native menu holds the keys
            if (!showingRef.current) return;
            void nativeHomeReleaseFocus().then(() => {
                window.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', keyCode: 13, cancelable: true }));
            });
        });
        const offEdge = onNativeHomeEvent('edgeLeft', () => {
            if (!showingRef.current) return;
            openTvSideNav();
        });
        const offScroll = onNativeHomeEvent('browseScroll', (data) => {
            if (!showingRef.current) return;
            const zoom = (Number.parseFloat(getComputedStyle(document.documentElement).zoom) || 1) * rectZoomFix();
            // y arrives in the page's layout px; CSS px inside the zoomed page are 1/zoom of that.
            moveHeader(Math.max(0, Number(data.key) || 0) / zoom);
        });
        // The page's own focus calls (a letter jump, back from the header) reach its hidden copy of the poster.
        const onFocusIn = (event: FocusEvent) => {
            const target = event.target as HTMLElement | null;
            const poster = target?.closest?.(`${GRID} [data-tv-poster-btn="1"]`) as HTMLElement | null;
            if (!poster || !showingRef.current) return;
            if (Date.now() < handoffUntilRef.current) return;
            if (document.querySelector(TV_OVERLAY_OPEN)) return;
            const key = String(poster.getAttribute('data-tv-key') || '');
            try {
                poster.blur();
            } catch {
                /* ignore */
            }
            if (key) void nativeBrowseFocus(key);
        };
        document.addEventListener('focusin', onFocusIn, true);
        // A key pressed on the header (tabs, filters) is the user moving again: a quick Down must reach the grid
        // even while the hand-off window from the last Up is still open.
        const onKeyDown = (event: KeyboardEvent) => {
            if (!showingRef.current || handoffUntilRef.current === 0) return;
            if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp' && event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return;
            const focused = document.activeElement as HTMLElement | null;
            if (focused && !focused.closest?.(`${GRID} [data-tv-poster-btn="1"]`) && focused !== document.body) handoffUntilRef.current = 0;
        };
        document.addEventListener('keydown', onKeyDown, true);
        // The page itself must not scroll (the grid's own scroll moves the header with it).
        const onPageScroll = () => {
            if (!showingRef.current) return;
            if (window.scrollY || document.documentElement.scrollTop) window.scrollTo(0, 0);
        };
        window.addEventListener('scroll', onPageScroll, { passive: true });
        let reclaimTimer = 0;
        const reclaimNow = () => {
            if (!shownRef.current || !showingRef.current) return;
            const root = document.documentElement;
            if (root.getAttribute('data-tv-nav-open') === '1') return;
            if (document.querySelector(TV_OVERLAY_OPEN)) return;
            if (Date.now() < handoffUntilRef.current) {
                // Still inside a hand-off: look again once it ends, so a quick Down back off the header can't strand the focus.
                window.clearTimeout(reclaimTimer);
                reclaimTimer = window.setTimeout(reclaimNow, handoffUntilRef.current - Date.now() + 60);
                return;
            }
            const focused = document.activeElement as HTMLElement | null;
            const idle = !focused || focused === document.body || focused === root
                || !!focused.closest?.(`${GRID} [data-tv-poster-btn="1"]`)
                || !!focused.closest?.('[data-tv-nav-root="1"]');
            if (!idle) return;
            void nativeBrowseFocus(lastKeyRef.current);
        };
        const reclaim = () => {
            window.clearTimeout(reclaimTimer);
            reclaimTimer = window.setTimeout(() => {
                reclaimNow();
                reclaimTimer = window.setTimeout(reclaimNow, 350);
            }, 70);
        };
        document.addEventListener('focusout', reclaim, true);
        let blockedNow = false;
        const syncBlocked = () => {
            if (!showingRef.current) return;
            const open = document.documentElement.dataset.tvNavOpen === '1';
            if (open === blockedNow) return;
            blockedNow = open;
            window.setTimeout(() => setLayoutTick((n) => n + 1), 350);
            window.setTimeout(() => setLayoutTick((n) => n + 1), 900);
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
            document.removeEventListener('keydown', onKeyDown, true);
            document.removeEventListener('focusout', reclaim, true);
            window.removeEventListener('scroll', onPageScroll);
            offWindow();
            offOpen();
            offFocus();
            offNavBack();
            offNavPage();
            delete document.documentElement.dataset.nativeNavPage;
            offLong();
            offHandoff();
            offBack();
            offHoldEnd();
            offEdge();
            offScroll();
            navObserver.disconnect();
            blockObserver.disconnect();
            window.clearTimeout(reclaimTimer);
            window.clearTimeout(rememberTimer);
            if (blockedNow) {
                void nativeHomeSetBlocked(false);
                void nativeHomeSetShift(0);
            }
        };
    }, [on]);

    return showing;
};
