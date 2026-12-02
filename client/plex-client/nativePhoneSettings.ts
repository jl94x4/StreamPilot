/** Native phone Settings (beta): drawn by Java; the page scrapes its rows and sends them here. Touch only. */
type SettingsPlugin = {
    show: (opts: { page: string; top: number }) => Promise<void>;
    hide: () => Promise<void>;
    addListener: (event: 'action', cb: (data: { id?: string }) => void) => Promise<{ remove: () => Promise<void> }>;
};

// Wrapped in an object: a Capacitor plugin proxy must never be returned from a promise (JS would call .then on it).
type Holder = { plugin: SettingsPlugin | null };
let pluginPromise: Promise<Holder> | null = null;

const load = (): Promise<Holder> => {
    if (pluginPromise) return pluginPromise;
    pluginPromise = (async () => {
        try {
            const cap = await import('@capacitor/core');
            if (!cap.Capacitor?.isNativePlatform?.()) return { plugin: null };
            return { plugin: cap.registerPlugin<SettingsPlugin>('NativePhoneSettings') };
        } catch {
            return { plugin: null };
        }
    })();
    return pluginPromise;
};

export const nativePhoneSettingsShow = async (pageJson: string, top: number): Promise<boolean> => {
    const { plugin } = await load();
    if (!plugin) return false;
    try {
        await plugin.show({ page: pageJson, top });
        return true;
    } catch {
        return false;
    }
};

export const nativePhoneSettingsHide = async (): Promise<void> => {
    const { plugin } = await load();
    try {
        await plugin?.hide();
    } catch {
        /* plugin gone */
    }
};

export const onNativePhoneSettingsAction = (cb: (id: string) => void): (() => void) => {
    let removed = false;
    let handle: { remove: () => Promise<void> } | null = null;
    void load().then(async ({ plugin }) => {
        if (!plugin || removed) return;
        handle = await plugin.addListener('action', (data) => cb(String(data.id || '')));
        if (removed) void handle.remove();
    });
    return () => {
        removed = true;
        if (handle) void handle.remove();
    };
};
