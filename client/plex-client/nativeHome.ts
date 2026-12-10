/**
 * Bridge to the native TV Home (NativeHomeView / NativeHomePlugin) on Android TV.
 * The web Home still owns the data and every action; the native view only draws the rows
 * and moves focus. Capacitor is loaded dynamically (same as nativePlayer.ts) so the portal
 * bundle does not need @capacitor/core.
 */

import { nativeRectVw } from '../shared/ui';
import { logEvent } from '../media-player/appLogs';

const logNativeError = (what: string) => (err: unknown) => {
    logEvent('error', `Native ${what} failed: ${err instanceof Error ? err.message : String(err)}`);
};

export type NativeHomeEvent = 'open' | 'longPress' | 'back' | 'edgeLeft' | 'focus' | 'activity' | 'holdEnd'
    | 'edgeUp' | 'browseOpen' | 'browseLongPress' | 'browseFocus' | 'browseHandoff' | 'browseScroll' | 'browseWindow' | 'railOpen' | 'railLongPress' | 'railFocus' | 'railHandoff' | 'railVertical' | 'railActivity' | 'detailsSurface' | 'railHoldEnd' | 'menuPick' | 'menuBack' | 'authPick' | 'manageKey' | 'bootAuthDone' | 'dialogPick' | 'screensaverPick' | 'liveTvKey' | 'navBack' | 'navPage' | 'navRoute' | 'manageClosed';
/** rowId carries the key direction ('up' | 'down' | 'left') on railHandoff. */
export type NativeHomeEventData = { rowId?: string; key?: string };

type CapNativeHome = {
    startVoiceSearch: () => Promise<void>;
    show: (opts: { rows: string; focus?: boolean }) => Promise<{ rows?: number }>;
    hide: () => Promise<void>;
    exitApp: () => Promise<void>;
    releaseFocus: () => Promise<void>;
    focusRows: () => Promise<void>;
    setBlocked: (opts: { blocked: boolean }) => Promise<void>;
    setPlaybackCover: (opts: { on: boolean }) => Promise<void>;
    setBrowse: (opts: { data: string; vw: number; fresh: boolean; rgb: string; focus?: boolean }) => Promise<void>;
    focusBrowse: (opts: { key: string }) => Promise<void>;
    setRing: (opts: { rgb: string; scale: number }) => Promise<void>;
    setFont: (opts: { key: string }) => Promise<{ reset?: boolean } | void>;
    setLook: (opts: { radius: number; marker: string; textScale: number; viewMore: string; plexNav: boolean; accent?: string; tick?: string }) => Promise<void>;
    setSurface: (opts: { rgb: string }) => Promise<void>;
    enterDetails: (opts: { url: string; rgb: string; tint?: boolean; focus?: boolean; cinematic?: boolean }) => Promise<void>;
    setDetailsScroll: (opts: { y: number; h?: number; vw?: number; sy?: number }) => Promise<void>;
    setRail: (opts: { rail: string; focus?: string }) => Promise<void>;
    setRailRect: (opts: { x: number; y: number; w: number; h: number; vw: number }) => Promise<void>;
    hideRail: () => Promise<void>;
    setRowsShift: (opts: { px: number }) => Promise<void>;
    setRailSuppressed: (opts: { on: boolean }) => Promise<void>;
    focusRail: (opts: { key: string }) => Promise<void>;
    setDetailRail: (opts: { id: string; data: string; focus?: string }) => Promise<void>;
    setDetailRailRect: (opts: { sy?: number; id: string; x: number; y: number; w: number; h: number; vw: number }) => Promise<void>;
    hideDetailRail: (opts: { id: string }) => Promise<void>;
    setDetailsText: (opts: { data: string }) => Promise<void>;
    setDetailsTextRect: (opts: { sy?: number; x: number; y: number; w: number; h: number; vw: number }) => Promise<void>;
    hideDetailsText: () => Promise<void>;
    setDetailActions: (opts: { data: string }) => Promise<void>;
    setDetailActionsRect: (opts: { sy?: number; x: number; y: number; w: number; h: number; vw: number }) => Promise<void>;
    hideDetailActions: () => Promise<void>;
    setSettings: (opts: { data: string }) => Promise<void>;
    setSettingsRect: (opts: { x: number; y: number; w: number; h: number; vw: number }) => Promise<void>;
    hideSettings: () => Promise<void>;
    setPage: (opts: { data: string; touch?: boolean; top?: number }) => Promise<void>;
    hidePage: () => Promise<void>;
    showBanner: (opts: { title: string; sub: string; retrying: string }) => Promise<void>;
    hideBanner: () => Promise<void>;
    setLiveTv: (opts: { data: string }) => Promise<void>;
    setLiveTvArt: (opts: { a: number; url: string }) => Promise<void>;
    focusLiveTv: () => Promise<void>;
    focusPage: () => Promise<void>;
    hideLiveTv: () => Promise<void>;
    showFailPanel: (opts: { title: string; message: string; retry: string; close: string }) => Promise<void>;
    hideFailPanel: () => Promise<void>;
    showToast: (opts: { text: string; kind?: string }) => Promise<void>;
    hideBootSplash: () => Promise<void>;
    setSearch: (opts: { data: string }) => Promise<void>;
    setSearchRect: (opts: { x: number; y: number; w: number; h: number; vw: number }) => Promise<void>;
    hideSearch: () => Promise<void>;
    setDialog: (opts: { data: string }) => Promise<void>;
    hideDialog: () => Promise<void>;
    setScreensaver: (opts: { data: string }) => Promise<void>;
    hideScreensaver: () => Promise<void>;
    setPerfOverlay: (opts: { on: boolean; flags: string }) => Promise<void>;
    setAuth: (opts: { data: string }) => Promise<void>;
    hideAuth: () => Promise<void>;
    setChrome: (opts: { data: string }) => Promise<{ ok?: boolean } | void>;
    hideChrome: () => Promise<void>;
    setLibHeader: (opts: { data: string }) => Promise<void>;
    hideLibHeader: () => Promise<void>;
    setLibManager: (opts: { data: string }) => Promise<void>;
    hideLibManager: () => Promise<void>;
    setSeasonTabs: (opts: { data: string }) => Promise<void>;
    setSeasonTabsRect: (opts: { sy?: number; x: number; y: number; w: number; h: number; vw: number }) => Promise<void>;
    hideSeasonTabs: () => Promise<void>;
    setDetailRailSuppressed: (opts: { on: boolean }) => Promise<void>;
    focusDetailRail: (opts: { key: string }) => Promise<{ found?: boolean }>;
    injectKey: (opts: { dir: string }) => Promise<void>;
    setMenu: (opts: { data: string }) => Promise<void>;
    openManage: (opts: { view: string; key: string; serverId: string; item: string; title: string; logo: string }) => Promise<void>;
    setBillboard: (opts: { data: string }) => Promise<void>;
    clearBillboard: () => Promise<void>;
    hideMenu: (opts: { focusWeb: boolean }) => Promise<void>;
    addListener: (
        event: NativeHomeEvent,
        cb: (data: NativeHomeEventData) => void,
    ) => Promise<{ remove: () => Promise<void> }>;
};

// registerPlugin() returns a Proxy; resolving a promise with it makes Capacitor throw
// "X.then() is not implemented", so the plugin travels inside a holder object.
type PluginHolder = { plugin: CapNativeHome | null };
let pluginPromise: Promise<PluginHolder> | null = null;

const loadHolder = (): Promise<PluginHolder> => {
    if (pluginPromise) return pluginPromise;
    pluginPromise = (async () => {
        try {
            const cap = await import('@capacitor/core');
            if (!cap.Capacitor?.isNativePlatform?.()) return { plugin: null };
            return { plugin: cap.registerPlugin<CapNativeHome>('NativeHome') };
        } catch (err) {
            logNativeError('plugin load')(err);
            return { plugin: null };
        }
    })();
    return pluginPromise;
};

/** Sync check for showing the setting: the Android TV app only. */
export const isNativeHomeSupported = (): boolean => {
    if (typeof window === 'undefined') return false;
    const cap = (window as unknown as { Capacitor?: { isNativePlatform?: () => boolean } }).Capacitor;
    if (!cap?.isNativePlatform?.()) return false;
    return document.documentElement?.dataset?.tv === '1'
        || (window as unknown as { __PLEX_CLIENT__?: { isTv?: boolean } }).__PLEX_CLIENT__?.isTv === true;
};

/** Home and a library's Recommended page share the one native view: whoever showed it last owns it. */
let nativeOwner = '';
export const nativeHomeOwner = () => nativeOwner;

export const nativeHomeShow = async (payloadJson: string, focus = true, owner = 'home'): Promise<boolean> => {
    const { plugin } = await loadHolder();
    if (!plugin) return false;
    nativeOwner = owner;
    try {
        if (lastRing) await plugin.setRing(lastRing).catch(() => undefined);
        if (lastFont) await plugin.setFont({ key: lastFont }).catch(() => undefined);
        if (lastLook) await plugin.setLook(lastLook).catch(() => undefined);
        // A title page opened while the calls above were in flight (Back to Home, then straight into another title):
        // showing the rows now would put Home back under that page.
        if (nativeOwner !== owner) return false;
        await plugin.show({ rows: payloadJson, focus });
        // The billboard copy may have been sent before the view existed (or belong to another screen).
        if (owner === 'home' && lastBillboard) await plugin.setBillboard({ data: lastBillboard }).catch(() => undefined);
        else if (owner !== 'home') await plugin.clearBillboard().catch(() => undefined);
        return true;
    } catch {
        return false;
    }
};

/**
 * Fade the native view out. With an owner, only if that owner still has it (another screen may have taken it
 * over in the same moment); resolves false when it was left alone.
 */
/** Home just opened a title page: its native view must stay up (no fade out and back) until that page claims it. */
let detailsExpectedAt = 0;
export const nativeExpectDetails = (): void => {
    detailsExpectedAt = Date.now();
};

export const nativeHomeHide = async (owner = ''): Promise<boolean> => {
    if (owner && nativeOwner && owner !== nativeOwner) return false;
    if (owner === 'home' && Date.now() - detailsExpectedAt < 1500) {
        // Leaving Home for a title page: hiding the view now and re-showing it when the page loads flashed an empty
        // screen for a third of a second. Wait (briefly) for the page to take it over instead.
        const until = detailsExpectedAt + 1500;
        while (Date.now() < until && nativeOwner !== 'details') {
            await new Promise<void>((resolve) => window.setTimeout(resolve, 40));
        }
        if (nativeOwner === 'details') return false;
    }
    const { plugin } = await loadHolder();
    if (owner && nativeOwner && owner !== nativeOwner) return false;
    try {
        await plugin?.hide();
    } catch {
        /* plugin gone */
    }
    if (owner && nativeOwner && owner !== nativeOwner) return false;
    return true;
};

export const nativeHomeReleaseFocus = async (): Promise<void> => {
    const { plugin } = await loadHolder();
    try {
        await plugin?.releaseFocus();
    } catch {
        /* plugin gone */
    }
};

/** The Home billboard copy last sent ('' = none), replayed when the native view is (re)shown. */
let lastBillboard = '';

export const nativeBillboardSet = async (json: string): Promise<void> => {
    if (json === lastBillboard) return;
    lastBillboard = json;
    const { plugin } = await loadHolder();
    try {
        await plugin?.setBillboard({ data: json });
    } catch {
        /* plugin gone */
    }
};

export const nativeBillboardClear = async (): Promise<void> => {
    lastBillboard = '';
    const { plugin } = await loadHolder();
    try {
        await plugin?.clearBillboard();
    } catch {
        /* plugin gone */
    }
};

/** Settings: focus ring colour ("r g b", '' = native default) and thickness factor (1 = normal). */
let lastRing: { rgb: string; scale: number } | null = null;

/** Settings: the app font key ('default' = the built-in look) for the native screens. */
let lastFont = '';

/** Settings → Display: poster corner radius, row marker, text scale and View more card for the native screens. */
export type NativeLook = { radius: number; marker: string; textScale: number; viewMore: string; plexNav: boolean; accent?: string; tick?: string };
let lastLook: NativeLook | null = null;

export const nativeHomeSetLook = async (look: NativeLook): Promise<void> => {
    if (lastLook && lastLook.radius === look.radius && lastLook.marker === look.marker
        && lastLook.textScale === look.textScale && lastLook.viewMore === look.viewMore && lastLook.plexNav === look.plexNav && lastLook.accent === look.accent && lastLook.tick === look.tick) return;
    lastLook = look;
    const { plugin } = await loadHolder();
    try {
        await plugin?.setLook(look);
    } catch {
        /* plugin gone */
    }
};

export const nativeHomeSetFont = async (key: string): Promise<void> => {
    lastFont = key || 'default';
    const { plugin } = await loadHolder();
    try {
        const res = await plugin?.setFont({ key: lastFont });
        // The native screens were built with the old font and have been taken down: reload so every one is rebuilt
        // (the route is kept). Only after a saved change - drafts never reach here.
        if (res && (res as { reset?: boolean }).reset) window.location.reload();
    } catch {
        /* plugin gone */
    }
};

export const nativeHomeSetRing = async (rgb: string, scale: number): Promise<void> => {
    lastRing = { rgb, scale };
    const { plugin } = await loadHolder();
    try {
        await plugin?.setRing({ rgb, scale });
    } catch {
        /* plugin gone */
    }
};

/** A library's Browse grid: cards + the page's layout numbers ("<json>"), vw = the page's layout width. */
export const nativeBrowseSet = async (data: string, vw: number, fresh: boolean, rgb: string, focus: boolean): Promise<boolean> => {
    const { plugin } = await loadHolder();
    if (!plugin) return false;
    nativeOwner = 'browse';
    try {
        if (lastRing) await plugin.setRing(lastRing).catch(() => undefined);
        if (lastFont) await plugin.setFont({ key: lastFont }).catch(() => undefined);
        if (lastLook) await plugin.setLook(lastLook).catch(() => undefined);
        await plugin.setBrowse({ data, vw, fresh, rgb, focus });
        return true;
    } catch {
        return false;
    }
};

export const nativeBrowseFocus = async (key: string): Promise<void> => {
    const { plugin } = await loadHolder();
    try {
        await plugin?.focusBrowse({ key });
    } catch {
        /* plugin gone */
    }
};

/** The sidebar (or a menu) is open over the rows: the native rows take no keys and hold no focus. */
export const nativeHomeSetBlocked = async (blocked: boolean): Promise<void> => {
    const { plugin } = await loadHolder();
    try {
        await plugin?.setBlocked({ blocked });
    } catch {
        /* plugin gone */
    }
};

/** The native black "starting next episode" cover (the player raises it when it closes for play-next). */
export const nativePlaybackCover = async (on: boolean): Promise<void> => {
    if (!isNativeHomeSupported()) return;
    const { plugin } = await loadHolder();
    try {
        await plugin?.setPlaybackCover({ on });
    } catch {
        /* plugin gone / older shell */
    }
};

export const nativeHomeSetShift = async (px: number): Promise<void> => {
    const { plugin } = await loadHolder();
    try {
        await plugin?.setRowsShift({ px });
    } catch {
        /* plugin gone */
    }
};

export const nativeHomeFocusRows = async (): Promise<void> => {
    const { plugin } = await loadHolder();
    try {
        await plugin?.focusRows();
    } catch {
        /* plugin gone */
    }
};

/** The billboard fade colour (per-artwork tint), "r g b". */
export const nativeHomeSetSurface = async (rgb: string): Promise<void> => {
    const { plugin } = await loadHolder();
    try {
        await plugin?.setSurface({ rgb });
    } catch {
        /* plugin gone */
    }
};

/**
 * Details pages (movie / show): the native view keeps the backdrop picture (the page's own scrims stay on
 * top), so opening a title from Home does not reload it.
 */
let detailsActive = false;
let detailsLeaveTimer = 0;
export const isNativeDetailsActive = () => detailsActive;

/** {@code focus} false: a backdrop swap on a page already entered; the remote stays on whatever native view has it. */
export const nativeDetailsEnter = async (url: string, rgb: string, tint = true, focus = true, cinematic = false): Promise<boolean> => {
    window.clearTimeout(detailsLeaveTimer);
    // Claim the native view straight away: a Home show still in flight must see it is no longer Home's.
    nativeOwner = 'details';
    const { plugin } = await loadHolder();
    if (!plugin) return false;
    try {
        nativeOwner = 'details';
        await plugin.enterDetails({ url, rgb, tint, focus, cinematic });
        detailsActive = true;
        return true;
    } catch {
        return false;
    }
};

export const nativeDetailsScroll = (y: number, h = 0): void => {
    const vw = nativeRectVw();
    const sy = pageScroll();
    void loadHolder().then(({ plugin }) => plugin?.setDetailsScroll({ y, h, vw, sy }).catch(() => undefined));
};

/**
 * Season / episode pages: the episode rail is drawn natively (NativeEpisodeRail) at the web rail's rect.
 * The web rail stays in the page, invisible, so focus, spotlight and every action keep running on it.
 */
export const nativeRailSet = (rail: string, focus = ''): void => {
    void loadHolder().then(({ plugin }) => plugin?.setRail({ rail, focus }).catch(() => undefined));
};

export const nativeRailRect = (x: number, y: number, w: number, h: number, vw: number): void => {
    void loadHolder().then(({ plugin }) => plugin?.setRailRect({ x, y, w, h, vw }).catch(() => undefined));
};

export const nativeRailSuppressed = (on: boolean): void => {
    void loadHolder().then(({ plugin }) => plugin?.setRailSuppressed({ on }).catch(() => undefined));
};

export const nativeRailHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideRail().catch(() => undefined));
};

export const nativeRailFocus = async (key: string): Promise<void> => {
    const { plugin } = await loadHolder();
    try {
        await plugin?.focusRail({ key });
    } catch {
        /* plugin gone */
    }
};

/** Cast / related rails of a details page, one native rail per id (NativeDetailRail). */
export const nativeDetailRailSet = (id: string, data: string, focus = ''): void => {
    void loadHolder().then(({ plugin }) => plugin?.setDetailRail({ id, data, focus }).catch(() => undefined));
};

/** The page's own scroll (viewport units) at the moment a rect is measured, so native can follow later scrolling. */
const pageScroll = (): number => document.scrollingElement?.scrollTop ?? window.scrollY ?? 0;

export const nativeDetailRailRect = (id: string, x: number, y: number, w: number, h: number, vw: number): void => {
    void loadHolder().then(({ plugin }) => plugin?.setDetailRailRect({ id, x, y, w, h, vw, sy: pageScroll() }).catch(() => undefined));
};

export const nativeDetailRailHide = (id: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideDetailRail({ id }).catch(() => undefined));
};

/** Movie / show page text (identity, chips + ratings, synopsis) drawn natively at the web blocks' places. */
export const nativeDetailsTextSet = (data: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.setDetailsText({ data }).catch(() => undefined));
};

export const nativeDetailsTextRect = (x: number, y: number, w: number, h: number, vw: number): void => {
    void loadHolder().then(({ plugin }) => plugin?.setDetailsTextRect({ x, y, w, h, vw, sy: pageScroll() }).catch(() => undefined));
};

export const nativeDetailsTextHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideDetailsText().catch(() => undefined));
};

/** The action buttons row of a movie / show / episode page, drawn natively at the web row's place. */
export const nativeDetailActionsSet = (data: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.setDetailActions({ data }).catch(() => undefined));
};

export const nativeDetailActionsRect = (x: number, y: number, w: number, h: number, vw: number): void => {
    void loadHolder().then(({ plugin }) => plugin?.setDetailActionsRect({ x, y, w, h, vw, sy: pageScroll() }).catch(() => undefined));
};

export const nativeDetailActionsHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideDetailActions().catch(() => undefined));
};

/** The Settings screen, drawn natively from a payload scraped off the web page. */
export const nativeSettingsSet = (data: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.setSettings({ data }).catch(logNativeError('settings')));
};

/** A page of the shared native page container (Person, Insights): the spec is described in NativePageView.java. */
/** `touch` + `top` (device px below the web header): the phone page, scrolled by finger instead of the D-pad. */
/** Gives the remote to the native page (TV): the web page behind it keeps taking focus back for a moment after it appears. */
export const nativePageFocus = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.focusPage().catch(() => undefined));
};

export const nativePageSet = (data: string, phone?: { touch: boolean; top: number }): void => {
    void loadHolder().then(({ plugin }) => plugin?.setPage(phone ? { data, touch: phone.touch, top: phone.top } : { data }).catch(logNativeError('page')));
};

/** A full-screen failed-load panel (Retry / Close) drawn natively; keys come back as 'manageKey'. */
export const nativeFailPanelShow = (opts: { title: string; message: string; retry: string; close: string }): void => {
    // A raw network error ("Unable to resolve host ...plex.direct") is no help on a TV: say what to check instead.
    const technical = /failed to fetch|networkerror|load failed|unable to resolve host|unknownhost|failed to connect|timed? ?out|econn|network is unreachable|no address associated|socket|ssl|plex\.direct/i.test(opts.message || '');
    const message = technical ? 'Check your connection and that your Plex server is on, then try again.' : opts.message;
    void loadHolder().then(({ plugin }) => plugin?.showFailPanel({ ...opts, message }).catch(() => undefined));
};
export const nativeFailPanelHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideFailPanel().catch(() => undefined));
};

/** The TV Live TV screen, drawn natively (NativeLiveTvView): the page sends one JSON document, keys come back as 'liveTvKey'. */
export const nativeLiveTvSet = (data: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.setLiveTv({ data }).catch(logNativeError('livetv')));
};
export const nativeLiveTvArt = (a: number, url: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.setLiveTvArt({ a, url }).catch(() => undefined));
};
export const nativeLiveTvFocus = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.focusLiveTv().catch(() => undefined));
};
export const nativeLiveTvHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideLiveTv().catch(() => undefined));
};

export const nativeBannerShow = (title: string, sub: string, retrying: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.showBanner({ title, sub, retrying }).catch(() => undefined));
};
export const nativeBannerHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideBanner().catch(() => undefined));
};

export const nativePageHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hidePage().catch(() => undefined));
};

/** A short Android toast: the native Settings screen covers the web page, so web toasts are not seen there. */
/** The search keyboard's mic key: Android's voice input; the words come back as the voice result event. */
export const nativeStartVoiceSearch = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.startVoiceSearch().catch(() => undefined));
};

export const nativeToast = (text: string, kind: 'info' | 'error' = 'info'): void => {
    void loadHolder().then(({ plugin }) => plugin?.showToast({ text, kind }).catch(() => undefined));
};

/** The page has something to show: the native loading screen can go. */
export const nativeBootDone = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideBootSplash().catch(() => undefined));
};

export const nativeSettingsRect = (x: number, y: number, w: number, h: number, vw: number): void => {
    void loadHolder().then(({ plugin }) => plugin?.setSettingsRect({ x, y, w, h, vw }).catch(logNativeError('settings rect')));
};

export const nativeSearchSet = (data: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.setSearch({ data }).catch(() => undefined));
};

export const nativeSearchRect = (x: number, y: number, w: number, h: number, vw: number): void => {
    void loadHolder().then(({ plugin }) => plugin?.setSearchRect({ x, y, w, h, vw }).catch(() => undefined));
};

/** Resolves false when the native side menu / clock could not be drawn (the page then keeps its own). */
export const nativeChromeSet = (data: string): Promise<boolean> => loadHolder()
    .then(({ plugin }) => (plugin ? plugin.setChrome({ data }) : undefined))
    .then((result) => (result as { ok?: boolean } | undefined)?.ok !== false)
    .catch(() => false);

export const nativeLibHeaderSet = (data: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.setLibHeader({ data }).catch(() => undefined));
};

export const nativeLibHeaderHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideLibHeader().catch(() => undefined));
};

/** The "All libraries" panel (TV), drawn natively from boxes measured off the web panel. */
export const nativeLibManagerSet = (data: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.setLibManager({ data }).catch(() => undefined));
};

export const nativeLibManagerHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideLibManager().catch(() => undefined));
};

export const nativeChromeHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideChrome().catch(() => undefined));
};

/** A centred confirm box (exit, still watching), drawn natively over the page (TV). */
export const nativeDialogSet = (data: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.setDialog({ data }).catch(() => undefined));
};

export const nativeDialogHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideDialog().catch(() => undefined));
};

/** The sign-in / profile picker, drawn natively over the page (TV). */
export const nativeAuthSet = (data: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.setAuth({ data }).catch(() => undefined));
};

/** Runs the TV sign-in flow in Kotlin; resolves true when it started (false on an app without it). */
export const nativeBootAuthStart = async (): Promise<boolean> => {
    try {
        const { plugin } = await loadHolder();
        if (!plugin || typeof (plugin as { bootAuthStart?: unknown }).bootAuthStart !== 'function') return false;
        await (plugin as unknown as { bootAuthStart: () => Promise<void> }).bootAuthStart();
        return true;
    } catch {
        return false;
    }
};

export const nativeBootAuthStop = (): void => {
    void loadHolder().then(({ plugin }) => (plugin as unknown as { bootAuthStop?: () => Promise<void> } | undefined)?.bootAuthStop?.().catch(() => undefined));
};

export const nativeAuthHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideAuth().catch(() => undefined));
};

export const nativeSearchHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideSearch().catch(() => undefined));
};

export const nativeSettingsHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideSettings().catch(() => undefined));
};

/** The season bar of an episode / season page, drawn natively at the web bar's place. */
export const nativeSeasonTabsSet = (data: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.setSeasonTabs({ data }).catch(() => undefined));
};

export const nativeSeasonTabsRect = (x: number, y: number, w: number, h: number, vw: number): void => {
    void loadHolder().then(({ plugin }) => plugin?.setSeasonTabsRect({ x, y, w, h, vw, sy: pageScroll() }).catch(() => undefined));
};

export const nativeSeasonTabsHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideSeasonTabs().catch(() => undefined));
};

export const nativeDetailRailSuppressed = (on: boolean): void => {
    void loadHolder().then(({ plugin }) => plugin?.setDetailRailSuppressed({ on }).catch(() => undefined));
};

/** Resolves true when a native rail has that card and took the remote. */
export const nativeDetailRailFocus = async (key: string): Promise<boolean> => {
    const { plugin } = await loadHolder();
    try {
        const res = await plugin?.focusDetailRail({ key });
        return res?.found === true;
    } catch {
        return false;
    }
};

export const nativeRailInjectKey = async (dir: string): Promise<void> => {
    const { plugin } = await loadHolder();
    try {
        await plugin?.injectKey({ dir });
    } catch {
        /* plugin gone */
    }
};

/** The details page went away: wait a beat (the next page may be another title or Home), then let go. */
/**
 * {@code waitMs}: how long the native view stays up before it is let go. Heading back to Home it waits for Home to take
 * the view over (it cancels this): letting go at 160 ms left an empty frame, and Home then faded in from it.
 */
export const nativeDetailsLeave = (afterClear?: () => void, waitMs = 160): void => {
    window.clearTimeout(detailsLeaveTimer);
    detailsLeaveTimer = window.setTimeout(() => {
        detailsActive = false;
        // A poster grid (Collection, Playlist...) already took the native view back (Back from a title): letting go now
        // hid it and made the page opaque again over a grid that was still drawn, leaving a blank screen.
        const gridOwns = () => document.documentElement.dataset.nativeBrowse === '1';
        if (gridOwns()) return;
        void nativeHomeHide().then(() => {
            if (!detailsActive && !gridOwns()) {
                setNativeHomeStageClear(false);
                // The page now showing skipped painting its own colour while the native view had it: paint it.
                afterClear?.();
            }
        });
    }, waitMs);
};

/** Home is taking the native view back: cancel a pending details leave. */
export const nativeDetailsHandOverToHome = (): void => {
    window.clearTimeout(detailsLeaveTimer);
    detailsActive = false;
};

/** Window event: the web Home picked a new billboard fade colour (detail: "r g b"). */
export const HOME_SURFACE_EVENT = 'smp-home-surface';

export const nativeHomeExitApp = async (): Promise<void> => {
    const { plugin } = await loadHolder();
    try {
        await plugin?.exitApp();
    } catch {
        /* plugin gone */
    }
};

/** The item context menu, drawn natively above the page (the page keeps the actions). */
export const nativeMenuSet = async (data: string): Promise<boolean> => {
    const { plugin } = await loadHolder();
    if (!plugin) return false;
    try {
        await plugin.setMenu({ data });
        return true;
    } catch {
        return false;
    }
};

/** The native Manage dialogs (artwork, metadata, match, history) over the page; a 'manageClosed' event (key '1' = something changed) follows. */
export const nativeManageOpen = async (opts: { view: string; key: string; serverId: string; item: unknown; title: string; logo: string }): Promise<boolean> => {
    const { plugin } = await loadHolder();
    if (!plugin) return false;
    try {
        await plugin.openManage({ ...opts, item: JSON.stringify(opts.item || {}) });
        return true;
    } catch {
        return false;
    }
};

export const nativeMenuHide = async (focusWeb = true): Promise<void> => {
    const { plugin } = await loadHolder();
    try {
        await plugin?.hideMenu({ focusWeb });
    } catch {
        /* plugin gone */
    }
};

/** Subscribe to native Home events. Returns an unsubscribe function. */
export const onNativeHomeEvent = (
    event: NativeHomeEvent,
    cb: (data: NativeHomeEventData) => void,
): (() => void) => {
    let removed = false;
    let handle: { remove: () => Promise<void> } | null = null;
    void loadHolder().then(async ({ plugin }) => {
        if (!plugin || removed) return;
        handle = await plugin.addListener(event, cb);
        if (removed) void handle.remove();
    });
    return () => {
        removed = true;
        if (handle) void handle.remove();
    };
};

/** Window event: the native Home's focused poster changed (detail: { key, rowId }). */
export const NATIVE_HOME_FOCUS_EVENT = 'smp-native-home-focus';

/**
 * Make the page see-through where the native Home draws (backdrop and rows), and hide the web copies.
 * Attributes, not classes: React owns className and would drop them on a re-render.
 */
export const setNativeHomeStageClear = (on: boolean, anchor = '.player-home-stage'): void => {
    if (typeof document === 'undefined') return;
    const root = document.documentElement;
    document.querySelectorAll<HTMLElement>('[data-nh-clear="1"]').forEach((el) => {
        el.removeAttribute('data-nh-clear');
        el.style.removeProperty('background');
        el.style.removeProperty('transition');
    });
    document.body.style.removeProperty('background');
    root.style.removeProperty('background');
    if (!on) {
        delete root.dataset.nativeHome;
        return;
    }
    root.dataset.nativeHome = '1';
    // Inline: the stylesheet's own important rules sit in a cascade layer and would win over ours.
    root.style.setProperty('background', 'transparent', 'important');
    document.body.style.setProperty('background', 'transparent', 'important');
    let el: HTMLElement | null = document.querySelector<HTMLElement>(anchor);
    while (el) {
        el.setAttribute('data-nh-clear', '1');
        el.style.setProperty('background', 'transparent', 'important');
        // No fade: the page's own background transition left the native picture covered for 400 ms on every open.
        el.style.setProperty('transition', 'none', 'important');
        el = el.parentElement;
    }
};

/** The TV screensaver, drawn natively over everything (TV). */
export const nativeScreensaverSet = (data: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.setScreensaver({ data }).catch(() => undefined));
};

/** The TV diagnostics frame meter, drawn natively (TV). */
export const nativePerfOverlaySet = (on: boolean, flags: string): void => {
    void loadHolder().then(({ plugin }) => plugin?.setPerfOverlay({ on, flags }).catch(() => undefined));
};

export const nativeScreensaverHide = (): void => {
    void loadHolder().then(({ plugin }) => plugin?.hideScreensaver().catch(() => undefined));
};
