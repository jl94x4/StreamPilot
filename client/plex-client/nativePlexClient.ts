/**
 * The Kotlin Plex client (`PlexClient` Capacitor plugin), used so far only to shadow-compare Home with this
 * file's JS client. Off unless localStorage `smpNativeHomeShadow` is '1'. Nothing the user sees changes.
 */
type HomePayload = { hubs?: Array<{ identifier?: string; heroRow?: boolean; items?: Array<{ ratingKey?: string; heroArt?: string | null }> }>; libraries?: Array<{ key?: string }>; continueWatching?: Array<{ ratingKey?: string }>; partial?: boolean };

type CapPlexClient = {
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

/** localStorage `smpNativeHomeSource` = 'kotlin': Home comes from the Kotlin client (experimental; no hero art or because-you-watched rows yet). */
export const nativeHomeSourceKotlin = () => {
    try { return localStorage.getItem('smpNativeHomeSource') === 'kotlin'; } catch { return false; }
};

/** The Kotlin Home payload, or null when the plugin is missing or fails (the caller then uses the JS client). */
export const loadKotlinHome = async (options: { full: boolean; sort: string; picks: Record<string, boolean>; seasonPoster: boolean; phone: boolean; libraryNavOrder: string[] }) => {
    try {
        const { Capacitor, registerPlugin } = await import('@capacitor/core');
        if (!Capacitor.isNativePlatform()) return null;
        const answer = await registerPlugin<CapPlexClient>('PlexClient').home(options);
        const payload = JSON.parse(answer.json) as HomePayload & Record<string, unknown>;
        return Array.isArray(payload.hubs) ? payload : null;
    } catch {
        return null;
    }
};
