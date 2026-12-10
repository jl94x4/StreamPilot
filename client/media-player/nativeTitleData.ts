import { checkNativeIcons } from './nativeIcons';
import { diffNativeBlocks, diffNativePayloadTop } from './nativePayload';
import { getNativeFact } from '../discovery/nativeFact';
/**
 * Stage 3 of the web-free Title page (see native-phone-plan.md): the text the native page shows, worked out from the
 * Plex item the page already holds instead of read back from the DOM.
 *
 * MediaPlayerDetails calls `setNativeTitleData` on every render with values it has already computed for its own
 * markup (same variables, so same wording and same conditionals). Until native switches over, the scrape stays the
 * source and `checkNativeTitleData` only compares the two, so any difference shows up (window.__nativeDataDiff and a
 * console warning) before the web page is allowed to stop rendering.
 */
export type NativeTitleText = {
    /** Text under the logo: the title the bar shows. */
    title: string;
    tagline: string;
    /** Long release date line ("Releasing on ..." when it is still to come); empty for episodes. */
    date: string;
    /** Meta line, in order: plain items and boxed ones (rating, resolution). */
    meta: Array<{ t: string; box: boolean }>;
    summary: string;
    directed: string;
    playLabel: string;
    pills: Array<{ mark: string; text: string; kind: 'rt-fresh' | 'rt-rotten' | 'imdb' | 'tmdb' | 'tvdb'; audience?: boolean }>;
    /** The release date line is orange (still to come). */
    dateFuture: boolean;
    /** Watch button: null when the page has none. */
    play: { label: string; disabled: boolean; ring: number } | null;
    startOver: boolean;
    /** Season / episode picker label, null when the page shows none. */
    picker: string | null;
    /** Image URLs (absolute, LAN-aware) the native page loads itself. */
    urls: { backdrop: string; logo: string; posterMode: boolean };
    chips: Array<{ key: string; label: string }>;
    info: Array<{ l: string; v: string }>;
    /** Rails in page order: header, small text beside it, and each card's text lines. */
    rails: Array<{ kind: 'seasons' | 'cast' | 'extras' | 'related'; head: string; aside: string; items: string[][]; state: Array<{ img: boolean; watched: boolean; progress: number }>; imgs: string[] }>;
    /** Phone episode list (shows / seasons): heading and one entry per row; null when the page draws none. */
    episodes: { head: string; rows: Array<{ img: string; badge: string; title: string; date: string; summary: string; watched: boolean; progress: number; spoiler: boolean }> } | null;
};

let current: NativeTitleText | null = null;
let surface = '';

/** The page colour picked from the artwork ("r g b"), as the page's own code settles on it. */
export const setNativeSurface = (rgb: string): void => {
    surface = String(rgb || '').trim();
};
export const getNativeSurface = (): string => surface;

export const setNativeTitleData = (data: NativeTitleText | null): void => {
    current = data;
};

export const getNativeTitleData = (): NativeTitleText | null => current;

const clean = (value: unknown) => String(value ?? '').replace(/\s+/g, ' ').trim();

type ScrapedText = {
    title?: unknown;
    tagline?: unknown;
    date?: unknown;
    meta?: Array<{ t?: unknown; box?: unknown }>;
    summary?: unknown;
    directed?: unknown;
    play?: { label?: unknown } | null;
    pills?: Array<{ mark?: unknown; text?: unknown }>;
    chips?: Array<{ key?: unknown; label?: unknown }>;
    blocks?: Array<{ k?: string; rows?: Array<any>; header?: { t?: unknown; aside?: unknown } | null; items?: Array<{ img?: unknown; progress?: unknown; tick?: unknown; lines?: Array<{ t?: unknown }> }>; t?: unknown; }>;
};

/** Differences between the item-derived text and what the page rendered (empty when they agree). */
export const diffNativeTitleData = (scraped: ScrapedText): string[] => {
    const want = current;
    if (!want) return ['no item data registered'];
    const out: string[] = [];
    const cmp = (name: string, a: unknown, b: unknown) => {
        if (clean(a) !== clean(b)) out.push(`${name}: scrape "${clean(a)}" vs data "${clean(b)}"`);
    };
    cmp('title', scraped.title, want.title);
    if (getNativeSurface() && clean((scraped as { surface?: unknown }).surface) !== clean(getNativeSurface())) out.push(`surface: scrape "${clean((scraped as { surface?: unknown }).surface)}" vs data "${getNativeSurface()}"`);
    cmp('tagline', scraped.tagline, want.tagline);
    cmp('date', scraped.date, want.date);
    cmp('summary', scraped.summary, want.summary);
    cmp('directed', scraped.directed, want.directed);
    cmp('play', scraped.play?.label ?? '', want.playLabel);
    // The fact itself rotates (native keeps the first one it saw), so only whether the card exists and its label are compared.
    const dyk = (scraped.blocks || []).find((b) => b.k === 'dyk') as { label?: unknown } | undefined;
    const fact = getNativeFact();
    if (Boolean(dyk) !== Boolean(fact)) out.push(`did-you-know: scrape ${dyk ? 'has' : 'no'} card vs data ${fact ? 'has' : 'no'} fact`);
    else if (dyk && fact && clean(dyk.label).toLowerCase() !== clean(fact.label).toLowerCase()) out.push(`did-you-know label: "${clean(dyk.label)}" vs "${clean(fact.label)}"`);
    const sm = (scraped.meta || []).map((m) => `${m.box ? '[' : ''}${clean(m.t)}${m.box ? ']' : ''}`).join('|');
    const wm = want.meta.map((m) => `${m.box ? '[' : ''}${clean(m.t)}${m.box ? ']' : ''}`).join('|');
    if (sm !== wm) out.push(`meta: scrape "${sm}" vs data "${wm}"`);
    const join = (rows: Array<Record<string, unknown>>, f: (r: Record<string, unknown>) => string) => rows.map(f).join(' | ');
    const sp = join((scraped.pills || []) as Array<Record<string, unknown>>, (r) => `${clean(r.mark)} ${clean(r.text)}`);
    const wp = join(want.pills, (r) => `${clean(r.mark)} ${clean(r.text)}`);
    if (sp !== wp) out.push(`pills: scrape "${sp}" vs data "${wp}"`);
    const sc = join((scraped.chips || []) as Array<Record<string, unknown>>, (r) => `${clean(r.key)}=${clean(r.label)}`);
    const wc = join(want.chips, (r) => `${clean(r.key)}=${clean(r.label)}`);
    if (sc !== wc) out.push(`chips: scrape "${sc}" vs data "${wc}"`);
    const kv = (scraped.blocks || []).find((b) => b.k === 'kv');
    const si = join((kv?.rows || []) as Array<Record<string, unknown>>, (r) => `${clean(r.l)}=${clean(r.v)}`);
    const wi = join(want.info, (r) => `${clean(r.l)}=${clean(r.v)}`);
    if (si !== wi) out.push(`info: scrape "${si}" vs data "${wi}"`);
    const sr = (scraped.blocks || []).filter((b) => b.k === 'rail');
    const sRails = sr.map((b) => {
        const cards = (b.items || []).filter((i) => (i.lines || []).length);
        return {
            head: clean(b.header?.t), aside: clean(b.header?.aside),
            items: cards.map((i) => (i.lines || []).map((l) => clean(l.t))),
            state: cards.map((i) => ({ img: Boolean(i.img), watched: Boolean(i.tick), progress: Math.round(Number(i.progress || 0) * 100) })),
        };
    });
    if (sRails.length !== want.rails.length) {
        out.push(`rails: scrape ${sRails.map((r) => r.head).join(' / ')} vs data ${want.rails.map((r) => r.head).join(' / ')}`);
    } else {
        sRails.forEach((r, i) => {
            const w = want.rails[i];
            if (r.head !== clean(w.head)) out.push(`rail ${i} head: "${r.head}" vs "${clean(w.head)}"`);
            if (r.aside !== clean(w.aside)) out.push(`rail ${i} aside: "${r.aside}" vs "${clean(w.aside)}"`);
            // Rails mount their cards lazily: the page may show only the first few.
            r.items.forEach((it, j) => {
                const wi = (w.items[j] || []).map(clean).join(' / ');
                if (it.join(' / ') !== wi) out.push(`rail ${i} item ${j}: "${it.join(' / ')}" vs "${wi}"`);
                const st = r.state[j];
                const ws = w.state[j];
                if (st && ws && (st.img !== ws.img || st.watched !== ws.watched || st.progress !== Math.round(ws.progress))) out.push(`rail ${i} item ${j} state: ${JSON.stringify(st)} vs ${JSON.stringify(ws)}`);
            });
        });
    }
    const eh = (scraped.blocks || []).find((b) => b.k === 'epshead');
    const eb = (scraped.blocks || []).find((b) => b.k === 'eps');
    const sRows = ((eb?.rows || []) as Array<Record<string, any>>);
    const wRows = want.episodes?.rows || [];
    if (clean(eh?.t) !== clean(want.episodes?.head)) out.push(`episodes head: "${clean(eh?.t)}" vs "${clean(want.episodes?.head)}"`);
    if (sRows.length !== wRows.length) out.push(`episodes: scrape ${sRows.length} rows vs data ${wRows.length}`);
    sRows.forEach((r, i) => {
        const w = wRows[i];
        if (!w) return;
        const sig = (x: Record<string, unknown>) => [x.badge, x.title, x.date, x.summary, x.watched, Math.round(Number(x.progress || 0) * 100), x.spoiler].map((v) => clean(v)).join(' | ');
        const a1 = sig({ badge: r.badge?.t || '', title: r.title, date: r.date, summary: r.summary, watched: Boolean(r.tick), progress: r.progress, spoiler: r.spoiler });
        const b1 = sig(w);
        if (a1 !== b1) out.push(`episode ${i}: "${a1}" vs "${b1}"`);
    });
    return out;
};

/** Dev parity check run after each scrape: records differences on window.__nativeDataDiff. */
export const checkNativeTitleData = (scraped: ScrapedText): void => {
    const diff = [...diffNativeTitleData(scraped), ...diffNativePayloadTop(scraped as Record<string, any>), ...diffNativeBlocks(scraped as Record<string, any>)];
    try {
        (window as unknown as { __nativeDataDiff?: string[] }).__nativeDataDiff = diff;
    } catch { /* not a browser */ }
    if (diff.length) console.warn('[native-data] differs from the page:', diff);
    void checkNativeIcons(scraped as Record<string, any>, ((scraped as { chips?: Array<{ key: string }> }).chips || []).map((c) => ({ key: String(c.key) })));
};
