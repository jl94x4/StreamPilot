/**
 * The Kotlin Plex client (`PlexClient` Capacitor plugin), used so far only to shadow-compare Home with this
 * file's JS client. Off unless localStorage `smpNativeHomeShadow` is '1'. Nothing the user sees changes.
 */
type HomePayload = { hubs?: Array<{ identifier?: string; heroRow?: boolean; items?: Array<{ ratingKey?: string; heroArt?: string | null }> }>; libraries?: Array<{ key?: string }>; continueWatching?: Array<{ ratingKey?: string }>; partial?: boolean };

type CapPlexClient = {
    playEntry: (options: { item: Record<string, unknown>; opts: Record<string, unknown> }) => Promise<{ started: boolean; cancelled?: boolean }>;
    playTitle: (options: { ratingKey: string; serverId?: string; offsetMs?: number; askResume?: boolean; queue?: string[]; mediaIndex?: number; audioStreamId?: string; subtitleStreamId?: string }) => Promise<{ started: boolean }>;
    playLive: (options: { item: Record<string, unknown> }) => Promise<{ started: boolean }>;
    route: (options: { path: string; method?: string; query?: string; body?: unknown; groups?: string[]; searchExcluded?: string[]; context?: Record<string, unknown> }) => Promise<{ handled: boolean; json?: string }>;
    settingsRows: (options: { tab: string; settings: string; libraries: string; cwSeasonPoster?: boolean; perf?: string; locale?: string; account?: string }) => Promise<{ json: string }>;
    settingsPress: (options: { tab: string; rowKey: string; value?: string; index?: number; settings: string; libraries: string; cwSeasonPoster?: boolean; perf?: string; locale?: string }) => Promise<{ json: string }>;
    textPrompt: (options: { title: string; value: string; hint?: string; ok?: string; cancel?: string }) => Promise<{ text: string; cancelled: boolean }>;
    settingsAccountPress: (options: { rowKey: string; account: string; locale: string }) => Promise<{ json: string }>;
    settingsSave: (options: { state: string }) => Promise<{ json: string }>;
    settingsCommit: (options: { state: string }) => Promise<{ json: string }>;
    itemPage: (options: { extras: string }) => Promise<{ json: string }>;
    itemWrite: (options: { input: string }) => Promise<{ json: string }>;
    insightDetail: (options: { items: string; strings: string; locale: string; kind: string; accent: string; extras?: string }) => Promise<{ json: string }>;
    downloadsPage: (options: { rows: string; strings: string; extras: string }) => Promise<{ json: string }>;
    liveTvPage: (options: { data: string; strings: string; extras: string }) => Promise<{ json: string }>;
    watchTogetherPage: (options: { data: string; strings: string; extras: string }) => Promise<{ json: string }>;
    firstRunPage: (options: { data: string; strings: string; extras: string }) => Promise<{ json: string }>;
    watchTogetherCreate: (options: { name: string; labels: string; ratingKey: string; serverId?: string; positionMs?: number }) => Promise<void>;
    watchTogetherJoin: (options: { name: string; code: string; labels: string }) => Promise<void>;
    watchTogetherLeave: () => Promise<void>;
    watchTogetherOffer: (options: { accept: boolean }) => Promise<void>;
    watchTogetherStart: () => Promise<{ started: boolean }>;
    addListener: (event: string, cb: (data: { json: string }) => void) => Promise<{ remove: () => void }> | { remove: () => void };
    insightsPage: (options: { items: string; strings: string; locale: string; extras: string }) => Promise<{ json: string }>;
    navOpen: (options: { ratingKey: string; serverId?: string; from?: string }) => Promise<{ shown: boolean }>;
    personPage: (options: { name: string; profile: string; items: string; filmography: string; strings: string; locale: string; bioExpanded: boolean; menuOpen: boolean; extras: string }) => Promise<{ json: string }>;
    watchlistCards: (options: { source?: string; menuOpen?: boolean; title?: string; state?: 'loading' | 'empty' | 'failed'; message?: string; retry?: string }) => Promise<{ json: string }>;
    collectionCards: (options: { ratingKey: string; sectionKey?: string; menuOpen?: boolean; eyebrow?: string; title?: string; playlist?: boolean }) => Promise<{ json: string }>;
    studioCards: (options: { studioKey: string; name?: string; sectionKey?: string; mediaType?: string; alts?: string[]; menuOpen?: boolean; eyebrow?: string }) => Promise<{ json: string }>;
    libraryState: (options: { libraryKey: string; state?: Record<string, unknown>; patch?: Record<string, unknown>; action?: Record<string, unknown> }) => Promise<{ state: string }>;
    libraryCards: (options: { libraryKey: string; query: Record<string, string>; state?: Record<string, unknown>; letter?: string; playOne?: string; playMany?: string }) => Promise<{ json: string }>;
    home: (options: { full?: boolean; sort?: string; picks?: Record<string, boolean>; seasonPoster?: boolean; phone?: boolean; libraryNavOrder?: string[] }) => Promise<{ json: string }>;
};

export const nativeHomeShadowEnabled = () => {
    try { return localStorage.getItem('smpNativeHomeShadow') === '1'; } catch { return false; }
};

const summary = (home: HomePayload) => ({
    partial: !!home.partial,
    libraries: (home.libraries || []).map((row) => String(row.key)),
    continueWatching: (home.continueWatching || []).map((row) => String(row.ratingKey)),
    hubs: (home.hubs || []).map((hub) => ({ id: String(hub.identifier), keys: (hub.items || []).map((item) => String(item.ratingKey)), hero: !!hub.heroRow, art: (hub.items || []).filter((item) => item.heroArt).length })),
});

const sameSet = (a: string[], b: string[]) => a.length === b.length && [...a].sort().join('|') === [...b].sort().join('|');

/** Ask Kotlin for the same Home and record how it differs. Result is on `window.__nativeHomeShadow`. */
export const shadowCompareHome = async (
    js: HomePayload,
    options: { full: boolean; sort: string; picks: Record<string, boolean>; seasonPoster: boolean; phone: boolean; libraryNavOrder: string[] },
) => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return;
        const plugin = registerPlugin<CapPlexClient>('PlexClient');
        const started = Date.now();
        const answer = await plugin.home(options);
        const kotlin = JSON.parse(answer.json) as HomePayload;
        const a = summary(js);
        const b = summary(kotlin);
        const diffs: string[] = [];
        if (!sameSet(a.libraries, b.libraries)) diffs.push(`libraries js=${a.libraries.join(',')} kotlin=${b.libraries.join(',')}`);
        if (a.continueWatching.join() !== b.continueWatching.join()) diffs.push(`continueWatching js=${a.continueWatching.length} kotlin=${b.continueWatching.length}`);
        if (!sameSet(a.hubs.map((hub) => hub.id), b.hubs.map((hub) => hub.id))) diffs.push(`hubs js=${a.hubs.map((hub) => hub.id).join(',')} kotlin=${b.hubs.map((hub) => hub.id).join(',')}`);
        else if (a.hubs.map((hub) => hub.id).join() !== b.hubs.map((hub) => hub.id).join()) diffs.push('hub order differs');
        for (const hub of a.hubs) {
            const other = b.hubs.find((row) => row.id === hub.id);
            if (other && !sameSet(hub.keys, other.keys)) diffs.push(`${hub.id} items js=${hub.keys.length} kotlin=${other.keys.length}`);
            if (other && hub.hero !== other.hero) diffs.push(`${hub.id} heroRow js=${hub.hero} kotlin=${other.hero}`);
            if (other && hub.art !== other.art) diffs.push(`${hub.id} heroArt js=${hub.art} kotlin=${other.art}`);
        }
        (window as unknown as { __nativeHomeShadow?: unknown }).__nativeHomeShadow = { at: Date.now(), ms: Date.now() - started, full: options.full, diffs, js: a, kotlin: b };
        console.info(`[native-home-shadow] ${options.full ? 'full' : 'fast'} ${Date.now() - started}ms ${diffs.length ? `DIFF ${diffs.join(' | ')}` : 'identical sets'}`);
    } catch (error) {
        (window as unknown as { __nativeHomeShadow?: unknown }).__nativeHomeShadow = { at: Date.now(), error: String(error) };
    }
};

/**
 * Home comes from the Kotlin client unless localStorage `smpNativeHomeSource` = 'js' (the way back to the JS client).
 * Checked against the JS Home on two servers (scripts/parity/homecmp.sh): same hub ids, order, libraries and
 * continue-watching; only random-order rows and the sampled because-you-watched seeds differ, in both clients.
 */
export const nativeHomeSourceKotlin = () => {
    try { return localStorage.getItem('smpNativeHomeSource') !== 'js'; } catch { return true; }
};

/** The Kotlin Home payload, or null when the plugin is missing or fails (the caller then uses the JS client). */
export const loadKotlinHome = async (options: { full: boolean; sort: string; picks: Record<string, boolean>; seasonPoster: boolean; phone: boolean; libraryNavOrder: string[] }) => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').home(options);
        const payload = JSON.parse(answer.json) as HomePayload & Record<string, unknown>;
        // `nativeHome` tells the Home page that the rows (thin Recently Added refill included) were built in Kotlin.
        return Array.isArray(payload.hubs) ? { ...payload, nativeHome: true } : null;
    } catch {
        return null;
    }
};

/**
 * localStorage `smpNativeRoutes`: comma-separated route groups the Kotlin client answers instead of this file's JS
 * client (browse, item, search, pages, activity, playlists, livetv, writes, manage, play, account, discovery (Portal find / service logos); `all` for every group). Unset
 * = all groups; localStorage 'off' = none. Experimental: the JS-side caches (home pins, player GET cache, item owners) are not touched by
 * Kotlin-handled routes.
 */
export const nativeRouteGroups = (): string[] => {
    try {
        const raw = localStorage.getItem('smpNativeRoutes');
        // Unset = every group on. 'off' (or 'none') turns the Kotlin routes off; any other list picks groups.
        if (raw === null || raw.trim() === '') return ['all'];
        const groups = raw.split(',').map((part) => part.trim()).filter(Boolean);
        return groups.some((part) => part === 'off' || part === 'none') ? [] : groups;
    } catch {
        return ['all'];
    }
};

/** Ask the Kotlin client for a media-player route. `handled: false` means "use the JS client"; a Plex error is thrown. */
export const loadKotlinRoute = async (
    path: string,
    method: string,
    query: URLSearchParams,
    body: unknown,
    searchExcluded: string[],
    context: Record<string, unknown> = {},
): Promise<{ handled: false } | { handled: true; value: unknown }> => {
    const groups = nativeRouteGroups();
    if (!groups.length) return { handled: false };
    let plugin: CapPlexClient;
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return { handled: false };
        plugin = registerPlugin<CapPlexClient>('PlexClient');
    } catch {
        return { handled: false };
    }
    const answer = await plugin.route({ path, method, query: query.toString(), body: body ?? undefined, groups, searchExcluded, context });
    if (!answer.handled || !answer.json) return { handled: false };
    return { handled: true, value: JSON.parse(answer.json) };
};

/**
 * The TV screens drawn by Kotlin (cards, layout and page built natively) instead of being measured and built from the web page.
 * On by default (9 Dec). localStorage `smpNativeScreens` overrides: a comma list picks screens (it may add `pagewrites`, the
 * page-model write reducer, still experimental), `off` / `none` returns every screen to the web page.
 */
const DEFAULT_NATIVE_SCREENS = ['collection', 'hub', 'insights', 'item', 'library', 'person', 'playlists', 'settingsInput', 'settingsPress', 'settingsSave', 'studio', 'watchlist', 'watchtogether'];
export const nativeScreenOn = (name: string): boolean => {
    try {
        const raw = localStorage.getItem('smpNativeScreens');
        if (raw === null) return DEFAULT_NATIVE_SCREENS.includes(name);
        const parts = raw.split(',').map((part) => part.trim()).filter(Boolean);
        if (parts.includes('off') || parts.includes('none')) return false;
        return parts.includes(name);
    } catch {
        return false;
    }
};

/** The screen heading at the grid's left edge (it moves with the menu); a small line above it (Collection / Studio) moves with it, half a unit to the left. */
export const placeNativeTitle = (title: Record<string, unknown> | undefined, layout: unknown): Record<string, unknown> | undefined => {
    if (!title) return undefined;
    const x = (layout as { padL?: number } | null)?.padL ?? (title.x as number);
    const eyebrow = title.eyebrow as Record<string, unknown> | undefined;
    return { ...title, x, ...(eyebrow ? { eyebrow: { ...eyebrow, x: x - 0.5 } } : {}) };
};

export type KotlinWatchlistScreen = { count: number; cards: unknown[]; title?: Record<string, unknown>; layouts: { closed: Record<string, unknown>; open: Record<string, unknown> }; vw: number };

/** The Watchlist grid's cards and both layouts from the Kotlin client, or null (plugin missing or failed: the caller keeps its own). */
export const loadKotlinWatchlistScreen = async (title?: string, source?: string, message?: string): Promise<KotlinWatchlistScreen | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').watchlistCards({ menuOpen: false, title, source, message });
        const out = JSON.parse(answer.json) as KotlinWatchlistScreen;
        return Array.isArray(out.cards) && out.layouts ? out : null;
    } catch {
        return null;
    }
};

let warmed = false;
/** Once per app run: have Kotlin build (and keep for 45 s) the Watchlist list, so the first visit to the screen is not a cold one. */
export const warmKotlinWatchlist = async (): Promise<void> => {
    if (warmed) return;
    warmed = true;
    await loadKotlinWatchlistScreen();
};

/**
 * A Watchlist screen without cards, from Kotlin (nothing is fetched, it answers at once): loading (heading + placeholder boxes),
 * empty (heading + message) or failed (message + Retry). The payload is ready for the native grid.
 */
export const loadKotlinWatchlistState = async (
    state: 'loading' | 'empty' | 'failed',
    options: { source?: string; title?: string; message?: string; retry?: string; menuOpen?: boolean; /** Collection / Studio: the small line above the heading; Kotlin then answers its two-line-heading states. */ eyebrow?: string } = {},
): Promise<string | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').watchlistCards({ state, ...options, menuOpen: options.menuOpen === true });
        const out = JSON.parse(answer.json) as { layout?: Record<string, unknown>; title?: Record<string, unknown>; skeleton?: Record<string, unknown>; status?: Record<string, unknown> };
        if (!out.layout) return null;
        const title = placeNativeTitle(out.title, out.layout);
        return JSON.stringify({ items: [], layout: out.layout, title, skeleton: out.skeleton, status: out.status });
    } catch {
        return null;
    }
};

/** The Insights page's spec for the native page container (numbers and layout in Kotlin), or null (plugin missing / failed). */
export const loadKotlinInsightsPage = async (input: { items: unknown[]; strings?: Record<string, string>; locale: string; extras: Record<string, unknown> }): Promise<string | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').insightsPage({
            items: JSON.stringify(input.items), strings: JSON.stringify(input.strings ?? {}), locale: input.locale, extras: JSON.stringify(input.extras),
        });
        return answer.json || null;
    } catch {
        return null;
    }
};

/** The phone first-run setup page's spec for the native page container, or null (plugin missing / failed). */
export const loadKotlinFirstRunPage = async (input: { data: unknown; strings?: Record<string, string>; extras: Record<string, unknown> }): Promise<string | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').firstRunPage({ data: JSON.stringify(input.data), strings: JSON.stringify(input.strings ?? {}), extras: JSON.stringify(input.extras) });
        return answer.json || null;
    } catch {
        return null;
    }
};

/** The phone Watch Together lobby's spec for the native page container, or null (plugin missing / failed). */
export const loadKotlinWatchTogetherPage = async (input: { data: unknown; strings?: Record<string, string>; extras: Record<string, unknown> }): Promise<string | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').watchTogetherPage({ data: JSON.stringify(input.data), strings: JSON.stringify(input.strings ?? {}), extras: JSON.stringify(input.extras) });
        return answer.json || null;
    } catch {
        return null;
    }
};

/** The phone Live TV page's spec for the native page container, or null (plugin missing / failed). */
export const loadKotlinLiveTvPage = async (input: { data: unknown; strings?: Record<string, string>; extras: Record<string, unknown> }): Promise<string | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').liveTvPage({ data: JSON.stringify(input.data), strings: JSON.stringify(input.strings ?? {}), extras: JSON.stringify(input.extras) });
        return answer.json || null;
    } catch {
        return null;
    }
};

/** The phone Downloads page's spec for the native page container, or null (plugin missing / failed). */
export const loadKotlinDownloadsPage = async (input: { rows: unknown[]; strings?: Record<string, string>; extras: Record<string, unknown> }): Promise<string | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').downloadsPage({ rows: JSON.stringify(input.rows), strings: JSON.stringify(input.strings ?? {}), extras: JSON.stringify(input.extras) });
        return answer.json || null;
    } catch {
        return null;
    }
};

/** The TV movie page's spec for the native page container (layout in Kotlin), or null (plugin missing / failed). */
/** Page model stage 2: the title page's write reducer in Kotlin. {state, event} in, {state, effects} out; null when Kotlin cannot answer. */
export const kotlinItemWrite = async (input: Record<string, unknown>): Promise<{ state: Record<string, any>; effects: Array<Record<string, any>> } | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').itemWrite({ input: JSON.stringify(input) });
        return JSON.parse(answer.json);
    } catch {
        return null;
    }
};

export const loadKotlinItemPage = async (extras: Record<string, unknown>): Promise<string | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').itemPage({ extras: JSON.stringify(extras) });
        return answer.json || null;
    } catch {
        return null;
    }
};

/** One Insights detail sheet as a page spec for the native page container, or null (plugin missing / failed). */
export const loadKotlinInsightDetail = async (input: { items: unknown[]; strings?: Record<string, string>; locale: string; kind: string; accent: string; extras?: Record<string, unknown> }): Promise<string | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').insightDetail({
            extras: JSON.stringify(input.extras || {}),
            items: JSON.stringify(input.items), strings: JSON.stringify(input.strings ?? {}), locale: input.locale, kind: input.kind, accent: input.accent,
        });
        return answer.json || null;
    } catch {
        return null;
    }
};

/** Open a title in the native navigator from a web-driven screen (`from` = the native card to refocus on Back); false: the page opens it itself. */
export const nativeNavOpenFrom = async (ratingKey: string, from: string, serverId?: string): Promise<boolean> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return false;
        return Boolean((await registerPlugin<CapPlexClient>('PlexClient').navOpen({ ratingKey, from, ...(serverId ? { serverId } : {}) })).shown);
    } catch (e) {
        // Kotlin tried and the load failed: it is already showing its own "Couldn't load this" panel with Retry, so the page must not open its web item page on top.
        const text = String((e as { message?: string } | null)?.message || e || '');
        return /plugin is not implemented|not implemented|UNIMPLEMENTED/i.test(text) ? false : true;
    }
};

/** The Person page's spec for the native page container (derivations and layout in Kotlin), or null (plugin missing / failed). */
export const loadKotlinPersonPage = async (input: {
    name: string; profile: unknown; items: unknown[]; filmography: unknown[]; strings?: Record<string, string>; locale: string; bioExpanded: boolean; menuOpen: boolean; extras: Record<string, unknown>;
}): Promise<string | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').personPage({
            name: input.name, profile: JSON.stringify(input.profile ?? null), items: JSON.stringify(input.items), filmography: JSON.stringify(input.filmography),
            strings: JSON.stringify(input.strings ?? {}), locale: input.locale, bioExpanded: input.bioExpanded, menuOpen: input.menuOpen, extras: JSON.stringify(input.extras),
        });
        return answer.json || null;
    } catch {
        return null;
    }
};

/** A Collection page's heading (name + small "COLLECTIONS" line), cards and both layouts from Kotlin, or null (plugin missing, failed, empty or a music collection: the page keeps its own). */
export const loadKotlinCollectionScreen = async (ratingKey: string, sectionKey: string, eyebrow: string, title: string, playlist = false): Promise<KotlinWatchlistScreen | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const out = JSON.parse((await registerPlugin<CapPlexClient>('PlexClient').collectionCards({ ratingKey, sectionKey, menuOpen: false, eyebrow, title, ...(playlist ? { playlist: true } : {}) })).json) as KotlinWatchlistScreen & { music?: boolean };
        return Array.isArray(out.cards) && out.cards.length > 0 && out.layouts && !out.music ? out : null;
    } catch {
        return null;
    }
};

/** A Studio / Network page's heading, cards and both layouts from Kotlin, or null (plugin missing, failed, empty or music: the page keeps its own). */
export const loadKotlinStudioScreen = async (
    studioKey: string,
    options: { name?: string; sectionKey?: string; mediaType?: string; alts?: string[]; eyebrow: string },
): Promise<KotlinWatchlistScreen | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const out = JSON.parse((await registerPlugin<CapPlexClient>('PlexClient').studioCards({ studioKey, ...options, menuOpen: false })).json) as KotlinWatchlistScreen & { music?: boolean };
        return Array.isArray(out.cards) && out.cards.length > 0 && out.layouts && !out.music ? out : null;
    } catch {
        return null;
    }
};

export type KotlinLibraryPage = { title: string; type: string; total: number; offset: number; count: number; square: boolean; cards: unknown[]; items?: Array<Record<string, unknown>>; /** With `grid` asked for: the layout Kotlin worked out (not for music). */ layout?: Record<string, unknown>; vw?: number };

/**
 * One window of a library's Browse grid as native cards (Kotlin: Plex query with filters / sort / letter jump, then the web
 * page's captions incl. the sorted-by value), or null (plugin missing or failed). Not used by a screen yet (stage 1 of the native Library).
 */
/** Put a library's browse state into the native store (or merge a patch into it); resolves to the stored state, or null when the plugin is missing. */
export const setKotlinLibraryState = async (
    libraryKey: string,
    change: { state?: Record<string, unknown>; patch?: Record<string, unknown>; action?: Record<string, unknown> },
): Promise<Record<string, unknown> | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        return JSON.parse((await registerPlugin<CapPlexClient>('PlexClient').libraryState({ libraryKey, ...change })).state) as Record<string, unknown> | null;
    } catch {
        return null;
    }
};

export const loadKotlinLibraryPage = async (
    libraryKey: string,
    query: Record<string, string>,
    strings: { playOne?: string; playMany?: string } = {},
    /** The library's browse state (sort, filters, switches, media): Kotlin builds the query from it, `query` then only adds to it (start / size). */
    state?: Record<string, unknown>,
    /** The poster size slider value and whether the left menu is open: Kotlin then answers the grid layout too (`BrowseLayout.tvLibrary`). */
    grid?: { size: number; menuOpen: boolean },
): Promise<KotlinLibraryPage | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const out = JSON.parse((await registerPlugin<CapPlexClient>('PlexClient').libraryCards({ libraryKey, query, ...(state ? { state } : {}), ...(grid ? { grid } : {}), ...strings })).json) as KotlinLibraryPage;
        return Array.isArray(out.cards) ? out : null;
    } catch {
        return null;
    }
};

/**
 * localStorage `smpNativeLaunch` = '1': a plain Play on a film or episode starts the player from Kotlin (`PlayerLauncher`, no page
 * in the loop: stream, tracks, memory, resume / version questions, next-episode hand-over) instead of this page's own launch.
 * On by default (6 Dec); `smpNativeLaunch` = '0' opts out. Resolves true when the player was started; false means "carry on with the page's launch".
 */
export const nativeLaunchEnabled = () => {
    try { return localStorage.getItem('smpNativeLaunch') !== '0'; } catch { return true; }
};

export const launchTitleNatively = async (item: { ratingKey?: string; serverId?: string | null }, opts: { offsetMs?: number; askResume: boolean; queue?: string[]; mediaIndex?: number; audioStreamId?: string | null; subtitleStreamId?: string | null }): Promise<boolean> => {
    if (!nativeLaunchEnabled() || !item.ratingKey) return false;
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return false;
        const plugin = registerPlugin<CapPlexClient>('PlexClient');
        const answer = await plugin.playTitle({
            ratingKey: String(item.ratingKey),
            serverId: item.serverId || undefined,
            offsetMs: opts.offsetMs != null && Number.isFinite(opts.offsetMs) ? Math.max(0, Math.floor(opts.offsetMs)) : undefined,
            askResume: opts.askResume,
            queue: opts.queue?.length ? opts.queue : undefined,
            mediaIndex: opts.mediaIndex != null && Number.isFinite(opts.mediaIndex) ? Math.max(0, Math.floor(opts.mediaIndex)) : undefined,
            audioStreamId: opts.audioStreamId ? String(opts.audioStreamId) : undefined,
            // null / '' = subtitles off, which Plex spells 0; undefined = no pick.
            subtitleStreamId: opts.subtitleStreamId === undefined ? undefined : (String(opts.subtitleStreamId || '').replace(/\D/g, '') || '0'),
        });
        return answer?.started === true;
    } catch {
        return false;
    }
};

/**
 * The page's whole Play entry in Kotlin (`PlayEntry`): the queue for a show / season / album, shuffle and play-from-here, the resume and
 * version questions (drawn natively), cinema trailers, the music swap, then the player. Resolves true when Kotlin took the press (opened the
 * player, or the person closed a question); false leaves it to the page's own entry (a playlist, Live TV, Watch Together, a download, a web preview).
 */
export const playEntryNatively = async (item: Record<string, unknown>, opts: Record<string, unknown>): Promise<boolean> => {
    if (!nativeLaunchEnabled() || !item?.ratingKey) return false;
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return false;
        const queue = Array.isArray(opts.queue) ? (opts.queue as Array<{ ratingKey?: string }>).map((row) => String(row?.ratingKey || '')).filter(Boolean) : undefined;
        const clean: Record<string, unknown> = {};
        for (const [name, value] of Object.entries(opts)) if (value !== undefined && typeof value !== 'function') clean[name] = value;
        if (queue) clean.queue = queue;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').playEntry({ item: JSON.parse(JSON.stringify(item)), opts: clean });
        return answer?.started === true;
    } catch {
        return false;
    }
};

/** Same flag as `launchTitleNatively`: tune a Live TV channel in Kotlin and open the native player on it (channel changes and the tuner stop stay native). False means "carry on with the page's tune". */
export const launchLiveNatively = async (item: Record<string, unknown>): Promise<boolean> => {
    if (!nativeLaunchEnabled()) return false;
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return false;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').playLive({ item });
        return answer?.started === true;
    } catch {
        return false;
    }
};


/** Native Open Watch Party room (phone and TV lobby): on by default (10 Dec); localStorage `smpNativeOwp` = '0' opts out. */
export const nativeOwpEnabled = () => {
    try { return localStorage.getItem('smpNativeOwp') !== '0'; } catch { return true; }
};

export type NativeLobby = { error?: string; busy?: boolean; offer?: { deltaMs: number }; declined?: boolean; room?: { code: string; roster: Array<{ name: string; thumb?: string; host: boolean }> } };

/** The plugin inside a holder: awaiting a Capacitor plugin itself calls its `then()`, which the plugin does not implement. */
let owpHolder: { plugin: CapPlexClient } | null = null;
const owpPlugin = async (): Promise<{ plugin: CapPlexClient } | null> => {
    if (owpHolder) return owpHolder;
    const { Capacitor, registerPlugin } = await import('@capacitor/core');
    if (!Capacitor.isNativePlatform()) return null;
    owpHolder = { plugin: registerPlugin<CapPlexClient>('PlexClient') };
    return owpHolder;
};

/** Hears the native room's lobby changes; returns the stop function. */
export const nativeOwpOffer = async (accept: boolean): Promise<void> => {
    await (await owpPlugin())?.plugin.watchTogetherOffer({ accept });
};

export const onNativeOwpLobby = async (cb: (lobby: NativeLobby) => void): Promise<() => void> => {
    const held = await owpPlugin();
    if (!held) return () => undefined;
    const handle = await held.plugin.addListener('watchTogetherLobby', (data) => { try { cb(JSON.parse(data.json) as NativeLobby); } catch { /* ignore */ } });
    return () => { void handle.remove(); };
};

export const nativeOwpCreate = async (o: { name: string; ratingKey: string; serverId?: string; positionMs?: number }): Promise<void> => {
    await (await owpPlugin())?.plugin.watchTogetherCreate({ ...o, labels: '{}' });
};
export const nativeOwpJoin = async (o: { name: string; code: string }): Promise<void> => {
    await (await owpPlugin())?.plugin.watchTogetherJoin({ ...o, labels: '{}' });
};
export const nativeOwpLeave = async (): Promise<void> => {
    try { await (await owpPlugin())?.plugin.watchTogetherLeave(); } catch { /* nothing to leave */ }
};
/** Opens the native player on the viewer's copy at the room's position; rejects with `not_in_library` when there is none. */
export const nativeOwpStart = async (): Promise<void> => {
    await (await owpPlugin())?.plugin.watchTogetherStart();
};

/** The rows of a TV Settings tab built by Kotlin from the page's draft settings (`SettingsSchema`); null when Kotlin has none for that tab. */
export const loadKotlinSettingsRows = async (options: { tab: string; settings: unknown; libraries: unknown; cwSeasonPoster: boolean; perf: unknown; locale: string; account?: unknown }): Promise<Array<Record<string, unknown>> | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').settingsRows({
            tab: options.tab,
            settings: JSON.stringify(options.settings),
            libraries: JSON.stringify(options.libraries),
            cwSeasonPoster: options.cwSeasonPoster,
            perf: JSON.stringify(options.perf),
            locale: options.locale,
            account: JSON.stringify(options.account ?? {}),
        });
        return answer.json ? (JSON.parse(answer.json) as Array<Record<string, unknown>>) : null;
    } catch {
        return null;
    }
};

/** What one press on a Settings row changes, computed by Kotlin (`SettingsSchema.press`); null when the row has no native action. */
export const loadKotlinSettingsPress = async (options: { tab: string; rowKey: string; value?: string; index?: number; settings: unknown; libraries: unknown; cwSeasonPoster: boolean; perf: unknown; locale: string }): Promise<{ settings: Record<string, unknown>; cwSeasonPoster: boolean; immediate: boolean; sound?: string; perf?: boolean } | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').settingsPress({
            tab: options.tab,
            rowKey: options.rowKey,
            value: options.value,
            index: options.index,
            settings: JSON.stringify(options.settings),
            libraries: JSON.stringify(options.libraries),
            cwSeasonPoster: options.cwSeasonPoster,
            perf: JSON.stringify(options.perf),
            locale: options.locale,
        });
        return answer.json ? JSON.parse(answer.json) : null;
    } catch {
        return null;
    }
};

/** What Save would write for the page's Settings draft, worked out by Kotlin (`SettingsSave`); null when it cannot say. */
export const loadKotlinSettingsSave = async (state: unknown): Promise<{ ok: boolean; field: string; error: string; writes: Record<string, string | null> } | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').settingsSave({ state: JSON.stringify(state) });
        return answer.json ? JSON.parse(answer.json) : null;
    } catch {
        return null;
    }
};

/**
 * The real Save: Kotlin works out what Save writes (`SettingsSave`) and, when the draft is valid, writes it to the stores native code reads
 * (`SettingsCommit`). The caller applies the same `writes` to the page's own localStorage. Null when Kotlin cannot be asked (the page then saves itself).
 */
export const loadKotlinSettingsCommit = async (state: unknown): Promise<{ ok: boolean; field: string; error: string; writes: Record<string, string | null>; committed: number } | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').settingsCommit({ state: JSON.stringify(state) });
        return answer.json ? JSON.parse(answer.json) : null;
    } catch {
        return null;
    }
};

/** What a press on an Account row does, worked out by Kotlin (`SettingsSchema.accountPress`); null when the row has no native action. */
export const loadKotlinAccountPress = async (options: { rowKey: string; account: unknown; locale: string }): Promise<{ autoSignIn?: boolean; serverIds?: string[]; clearPortal: boolean; navigate?: string } | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').settingsAccountPress({ rowKey: options.rowKey, account: JSON.stringify(options.account), locale: options.locale });
        return answer.json ? JSON.parse(answer.json) : null;
    } catch {
        return null;
    }
};

/** Android's own text box and keyboard; null when the person cancels or the plugin is missing. */
export const nativeTextPrompt = async (options: { title: string; value: string; hint?: string; ok?: string; cancel?: string }): Promise<string | null> => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').textPrompt(options);
        return answer.cancelled ? null : answer.text;
    } catch {
        return null;
    }
};
