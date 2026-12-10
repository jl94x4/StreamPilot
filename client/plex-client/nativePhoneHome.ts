/** Native phone Home (beta): poster rows drawn by Java below the web header. Touch only. */
/** Device px rect of the web search input, plus what the native box shows. */
export type PhoneSearchFieldOpts = {
    x: number; y: number; w: number; h: number;
    text: string; placeholder: string; accent: string; focus: boolean;
};

type PhoneHomePlugin = {
    show: (opts: { rows: string; top: number }) => Promise<void>;
    hide: () => Promise<void>;
    showGrid: (opts: { items: string; top: number; right: number; collapse: number; reset: boolean }) => Promise<void>;
    hideGrid: () => Promise<void>;
    setSearchField: (opts: PhoneSearchFieldOpts) => Promise<void>;
    hideSearchField: () => Promise<void>;
    setSkeleton: (opts: { rects: string }) => Promise<void>;
    hideSkeleton: () => Promise<void>;
    setEmpty: (opts: { data: string }) => Promise<void>;
    hideEmpty: () => Promise<void>;
    addListener: (event: 'open' | 'longPress' | 'gridOpen' | 'gridLongPress' | 'gridEnd' | 'gridScroll' | 'searchText', cb: (data: { rowId?: string; key?: string }) => void) => Promise<{ remove: () => Promise<void> }>;
};

// Wrapped in an object: a Capacitor plugin proxy must never be returned from a promise (JS would call .then on it).
type Holder = { plugin: PhoneHomePlugin | null };
let pluginPromise: Promise<Holder> | null = null;

const load = (): Promise<Holder> => {
    if (pluginPromise) return pluginPromise;
    pluginPromise = (async () => {
        try {
            const cap = await import('@capacitor/core');
            if (!cap.Capacitor?.isNativePlatform?.()) return { plugin: null };
            return { plugin: cap.registerPlugin<PhoneHomePlugin>('NativePhoneHome') };
        } catch {
            return { plugin: null };
        }
    })();
    return pluginPromise;
};

/** The phone app (not a TV) running natively. */
export const isNativePhoneHomeSupported = (): boolean => {
    if (typeof window === 'undefined') return false;
    const cap = (window as unknown as { Capacitor?: { isNativePlatform?: () => boolean } }).Capacitor;
    if (!cap?.isNativePlatform?.()) return false;
    return document.documentElement?.dataset?.tv !== '1'
        && (window as unknown as { __PLEX_CLIENT__?: { isTv?: boolean } }).__PLEX_CLIENT__?.isTv !== true;
};

/** Device px of the bottom of the web header, where the native rows start. */
export const phoneHomeTop = (): number => {
    const bar = document.querySelector<HTMLElement>('.player-phone-topbar');
    const bottom = bar ? bar.getBoundingClientRect().bottom : 0;
    return Math.round(bottom * (window.devicePixelRatio || 1));
};

export const nativePhoneHomeShow = async (rowsJson: string, top?: number): Promise<boolean> => {
    const { plugin } = await load();
    if (!plugin) return false;
    try {
        await plugin.show({ rows: rowsJson, top: top ?? phoneHomeTop() });
        return true;
    } catch {
        return false;
    }
};

export const nativePhoneHomeHide = async (): Promise<void> => {
    const { plugin } = await load();
    try {
        await plugin?.hide();
    } catch {
        /* plugin gone */
    }
};

export const nativePhoneGridShow = async (itemsJson: string, top: number, right: number, collapse: number, reset: boolean): Promise<boolean> => {
    const { plugin } = await load();
    if (!plugin) return false;
    try {
        await plugin.showGrid({ items: itemsJson, top, right, collapse, reset });
        return true;
    } catch {
        return false;
    }
};

export const nativePhoneGridHide = async (): Promise<void> => {
    const { plugin } = await load();
    try {
        await plugin?.hideGrid();
    } catch {
        /* plugin gone */
    }
};

export const onNativePhoneGridEvent = (event: 'gridOpen' | 'gridLongPress' | 'gridEnd' | 'gridScroll', cb: (data: { key?: string }) => void): (() => void) => {
    let removed = false;
    let handle: { remove: () => Promise<void> } | null = null;
    void load().then(async ({ plugin }) => {
        if (!plugin || removed) return;
        handle = await plugin.addListener(event, cb);
        if (removed) void handle.remove();
    });
    return () => {
        removed = true;
        if (handle) void handle.remove();
    };
};

export const onNativePhoneHomeOpen = (cb: (data: { rowId?: string; key?: string }) => void, event: 'open' | 'longPress' = 'open'): (() => void) => {
    let removed = false;
    let handle: { remove: () => Promise<void> } | null = null;
    void load().then(async ({ plugin }) => {
        if (!plugin || removed) return;
        handle = await plugin.addListener(event, cb);
        if (removed) void handle.remove();
    });
    return () => {
        removed = true;
        if (handle) void handle.remove();
    };
};

export const nativePhoneSearchFieldSet = (opts: PhoneSearchFieldOpts): void => {
    void load().then(({ plugin }) => plugin?.setSearchField(opts).catch(() => undefined));
};

export const nativePhoneSearchFieldHide = (): void => {
    void load().then(({ plugin }) => plugin?.hideSearchField().catch(() => undefined));
};

/** The native search box's text, after every edit. */
export const onNativePhoneSearchText = (cb: (text: string) => void): (() => void) => {
    let removed = false;
    let handle: { remove: () => Promise<void> } | null = null;
    void load().then(async ({ plugin }) => {
        if (!plugin || removed) return;
        handle = await plugin.addListener('searchText', (data) => cb(String(data.key ?? '')));
        if (removed) void handle.remove();
    });
    return () => {
        removed = true;
        if (handle) void handle.remove();
    };
};

/** Loading placeholders: [[x, y, w, h, radius], ...] in device px, drawn above the page. */
export const nativePhoneSkeletonSet = (rects: string): void => {
    void load().then(({ plugin }) => plugin?.setSkeleton({ rects }).catch(() => undefined));
};

export const nativePhoneSkeletonHide = (): void => {
    void load().then(({ plugin }) => plugin?.hideSkeleton().catch(() => undefined));
};

/** Empty / notice panels: {boxes: [{x,y,w,h,r,fill,stroke,sw}], texts: [{x,y,w,h,t,size,weight,color}]} in device px. */
export const nativePhoneEmptySet = (data: string): void => {
    void load().then(({ plugin }) => plugin?.setEmpty({ data }).catch(() => undefined));
};

export const nativePhoneEmptyHide = (): void => {
    void load().then(({ plugin }) => plugin?.hideEmpty().catch(() => undefined));
};
