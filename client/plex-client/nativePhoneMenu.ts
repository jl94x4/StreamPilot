/** Native phone navigation menu (beta): drawn by Java; the page scrapes its (hidden) menu and sends the rows here. */
type MenuPlugin = {
    show: (opts: { spec: string }) => Promise<void>;
    hide: () => Promise<void>;
    showBar: (opts: { spec: string }) => Promise<void>;
    hideBar: () => Promise<void>;
    addListener: (event: 'action', cb: (data: { id?: string }) => void) => Promise<{ remove: () => Promise<void> }>;
};

// Wrapped in an object: a Capacitor plugin proxy must never be returned from a promise (JS would call .then on it).
type Holder = { plugin: MenuPlugin | null };
let pluginPromise: Promise<Holder> | null = null;

const load = (): Promise<Holder> => {
    if (pluginPromise) return pluginPromise;
    pluginPromise = (async () => {
        try {
            const cap = await import('@capacitor/core');
            if (!cap.Capacitor?.isNativePlatform?.()) return { plugin: null };
            return { plugin: cap.registerPlugin<MenuPlugin>('NativePhoneMenu') };
        } catch {
            return { plugin: null };
        }
    })();
    return pluginPromise;
};

export const nativePhoneMenuShow = async (specJson: string): Promise<boolean> => {
    const { plugin } = await load();
    if (!plugin) return false;
    try {
        await plugin.show({ spec: specJson });
        return true;
    } catch {
        return false;
    }
};

export const nativePhoneMenuHide = async (): Promise<void> => {
    const { plugin } = await load();
    try {
        await plugin?.hide();
    } catch {
        /* plugin gone */
    }
};

export const onNativePhoneMenuAction = (cb: (id: string) => void): (() => void) => {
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

export const nativePhoneBarShow = async (specJson: string): Promise<boolean> => {
    const { plugin } = await load();
    if (!plugin) return false;
    try {
        await plugin.showBar({ spec: specJson });
        return true;
    } catch {
        return false;
    }
};

export const nativePhoneBarHide = async (): Promise<void> => {
    const { plugin } = await load();
    try {
        await plugin?.hideBar();
    } catch {
        /* plugin gone */
    }
};
