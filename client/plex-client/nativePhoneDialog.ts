/** Native phone navigation menu (beta): drawn by Java; the page scrapes its (hidden) menu and sends the rows here. */
type DialogPlugin = {
    show: (opts: { spec: string }) => Promise<void>;
    hide: () => Promise<void>;
    sheetShow: (opts: { spec: string }) => Promise<void>;
    sheetHide: () => Promise<void>;
    prompt: (opts: { title: string; value: string; ok: string; cancel: string; code?: boolean; max?: number }) => Promise<{ value?: string; cancelled?: boolean }>;
    addListener: (event: 'action' | 'sheet', cb: (data: { id?: string }) => void) => Promise<{ remove: () => Promise<void> }>;
};

// Wrapped in an object: a Capacitor plugin proxy must never be returned from a promise (JS would call .then on it).
type Holder = { plugin: DialogPlugin | null };
let pluginPromise: Promise<Holder> | null = null;

const load = (): Promise<Holder> => {
    if (pluginPromise) return pluginPromise;
    pluginPromise = (async () => {
        try {
            const cap = await import('@capacitor/core');
            if (!cap.Capacitor?.isNativePlatform?.()) return { plugin: null };
            return { plugin: cap.registerPlugin<DialogPlugin>('NativePhoneDialog') };
        } catch {
            return { plugin: null };
        }
    })();
    return pluginPromise;
};

export const nativePhoneDialogShow = async (specJson: string): Promise<boolean> => {
    const { plugin } = await load();
    if (!plugin) return false;
    try {
        await plugin.show({ spec: specJson });
        return true;
    } catch {
        return false;
    }
};

export const nativePhoneDialogHide = async (): Promise<void> => {
    const { plugin } = await load();
    try {
        await plugin?.hide();
    } catch {
        /* plugin gone */
    }
};

export const onNativePhoneDialogAction = (cb: (id: string) => void): (() => void) => {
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


/** Native one-line text prompt; resolves the typed text, or null when cancelled or unavailable. */
export const nativePhonePrompt = async (opts: { title: string; value: string; ok: string; cancel: string; code?: boolean; max?: number }): Promise<string | null> => {
    const { plugin } = await load();
    if (!plugin) return null;
    try {
        const r = await plugin.prompt(opts);
        return r.cancelled ? null : String(r.value ?? '');
    } catch {
        return null;
    }
};

/** Native bottom sheet of rows (title, optional back, rows). Taps arrive through `onNativePhoneSheet` as `row:<id>`, `back` or `dismiss`. */
export const nativePhoneSheetShow = async (specJson: string): Promise<boolean> => {
    const { plugin } = await load();
    if (!plugin) return false;
    try {
        await plugin.sheetShow({ spec: specJson });
        return true;
    } catch {
        return false;
    }
};

export const nativePhoneSheetHide = async (): Promise<void> => {
    const { plugin } = await load();
    try {
        await plugin?.sheetHide();
    } catch {
        /* plugin gone */
    }
};

export const onNativePhoneSheet = (cb: (id: string) => void): (() => void) => {
    let removed = false;
    let handle: { remove: () => Promise<void> } | null = null;
    void load().then(async ({ plugin }) => {
        if (!plugin || removed) return;
        handle = await plugin.addListener('sheet', (data) => cb(String(data.id || '')));
        if (removed) void handle.remove();
    });
    return () => {
        removed = true;
        if (handle) void handle.remove();
    };
};
