/**
 * Copies the user's choices from WebView localStorage into Capacitor Preferences (`smp.export.v1.<key>`), where the
 * native Kotlin side reads them. This is the export half of Phase 0.4 (native-everything-plan.md): once the WebView is
 * gone the native app has the settings, without a migration step. JS stays the only writer while the WebView exists.
 *
 * `MIGRATE_KEYS` mirrors `UserDataManifest.MIGRATE` in Kotlin (UserDataManifestTest checks they agree).
 * Cheap on purpose: runs once shortly after boot, then only for keys whose value changed, never on the press path.
 */
export const EXPORT_PREFIX = 'smp.export.v1.';
export const EXPORT_DONE_KEY = 'smp.export.v1.done';

export const MIGRATE_KEYS = [
    'portal-media-player-settings',
    'plexClient.directSettings',
    'portal-media-player-finished',
    'portal-media-player-av-choices',
    'portal-media-player-library-prefs-v1',
    'portal-media-player-last-library-path',
    'portal-media-player-recent-searches-v1',
    'portal-media-player-long-press-hint-v1',
    'portal-media-player-apk-whats-new-v1',
    'portal-media-player-search-opened-v1',
    'plexClient.firstRunSetup',
    'plexClient.homeHeroConfig',
    'discoverUiLocale',
    'portal-last-seen-version',
    'portal-media-player-local-playback',
    'plexClient.tmdbApiKey',
    // The poster size slider (TV / tablet and phone): found by the 4 Dec re-scan, a visible choice.
    'discoveryGridSize.v2',
    'discoveryGridSize.phone.v3',
] as const;

type PreferencesPlugin = (typeof import('@capacitor/preferences'))['Preferences'];

const lastSent = new Map<string, string>();

// Wrapped on the way out: a promise resolved with a Capacitor plugin makes the runtime call `.then` on it, which
// Capacitor rejects ("Preferences.then() is not implemented on android"). authPersistence.ts does the same.
const preferences = async (): Promise<{ plugin: PreferencesPlugin } | null> => {
    const { Capacitor } = await import('@capacitor/core');
    if (!Capacitor.isNativePlatform()) return null;
    return { plugin: (await import('@capacitor/preferences')).Preferences };
};

const readLocal = (key: string): string => {
    try {
        return window.localStorage.getItem(key) || '';
    } catch {
        return '';
    }
};

/** Writes each key whose value differs from what was last exported. Returns how many were written. */
export const exportUserData = async (): Promise<number> => {
    try {
        const api = await preferences();
        if (!api) return 0;
        const plugin = api.plugin;
        let written = 0;
        for (const key of MIGRATE_KEYS) {
            const value = readLocal(key);
            if (lastSent.get(key) === value) continue;
            if (value) await plugin.set({ key: EXPORT_PREFIX + key, value });
            else await plugin.remove({ key: EXPORT_PREFIX + key });
            lastSent.set(key, value);
            written += 1;
        }
        if (!lastSent.has(EXPORT_DONE_KEY)) {
            await plugin.set({ key: EXPORT_DONE_KEY, value: String(Date.now()) });
            lastSent.set(EXPORT_DONE_KEY, 'done');
        }
        return written;
    } catch {
        return 0;
    }
};

let started = false;

/** First export a few seconds after boot (off the startup path), then again after settings change or the app is left. */
export const startUserDataExport = () => {
    if (started || typeof window === 'undefined') return;
    started = true;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const soon = (ms: number) => {
        if (timer) clearTimeout(timer);
        timer = setTimeout(() => { void exportUserData(); }, ms);
    };
    soon(6000);
    window.addEventListener('portal-media-player-settings', () => soon(1500));
    document.addEventListener('visibilitychange', () => {
        if (document.visibilityState === 'hidden') soon(0);
    });
};
