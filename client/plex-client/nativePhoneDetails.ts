/** Native phone title page (beta): drawn by Java; the page scrapes what it shows and sends it here. Touch only. */
type DetailsPlugin = {
    show: (opts: { page: string }) => Promise<void>;
    hide: () => Promise<void>;
    sheet: (opts: { spec: string }) => Promise<void>;
    dismissSheet: () => Promise<void>;
    addListener: (event: 'action', cb: (data: { id?: string }) => void) => Promise<{ remove: () => Promise<void> }>;
};

// Wrapped in an object: a Capacitor plugin proxy must never be returned from a promise (JS would call .then on it).
type Holder = { plugin: DetailsPlugin | null };
let pluginPromise: Promise<Holder> | null = null;

const load = (): Promise<Holder> => {
    if (pluginPromise) return pluginPromise;
    pluginPromise = (async () => {
        try {
            const cap = await import('@capacitor/core');
            if (!cap.Capacitor?.isNativePlatform?.()) return { plugin: null };
            return { plugin: cap.registerPlugin<DetailsPlugin>('NativePhoneDetails') };
        } catch {
            return { plugin: null };
        }
    })();
    return pluginPromise;
};

export const nativePhoneDetailsShow = async (pageJson: string): Promise<boolean> => {
    const { plugin } = await load();
    if (!plugin) return false;
    try {
        await plugin.show({ page: pageJson });
        return true;
    } catch {
        return false;
    }
};

/** Opens a native bottom sheet (e.g. the rating stars) over the native title page. False when it could not open. */
export const nativePhoneDetailsSheet = async (spec: Record<string, unknown>): Promise<boolean> => {
    const { plugin } = await load();
    if (!plugin) return false;
    try {
        await plugin.sheet({ spec: JSON.stringify(spec) });
        return true;
    } catch {
        return false;
    }
};

export const nativePhoneDetailsHide = async (): Promise<void> => {
    const { plugin } = await load();
    try {
        await plugin?.hide();
    } catch {
        /* plugin gone */
    }
};

export const onNativePhoneDetailsAction = (cb: (id: string) => void): (() => void) => {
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

/** Closes an open native sheet without a result (its owner went away). */
export const nativePhoneDetailsDismissSheet = async (): Promise<void> => {
    const { plugin } = await load();
    try {
        await plugin?.dismissSheet();
    } catch {
        /* plugin gone */
    }
};
