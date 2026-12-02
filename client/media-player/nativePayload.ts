import { getNativeTitleData, type NativeTitleText } from './nativeTitleData';

/**
 * Stage 3g of the web-free Title page: the part of the native payload that is text, flags and fixed look values,
 * built from item data (nativeTitleData) plus constants instead of read back from the page's CSS. Icons, images,
 * the artwork surface colour and every geometry number (top / h / widths) are not here yet (3h / 3i).
 * `diffNativePayloadTop` checks it field by field against the scrape.
 */
const WHITE92 = 'rgba(255, 255, 255, 0.92)';

export const NATIVE_PILL_STYLE: Record<NativeTitleText['pills'][number]['kind'], { col: string; mfg: string; mbg: string }> = {
    'rt-fresh': { col: 'rgb(220, 252, 231)', mfg: '', mbg: '' },
    'rt-rotten': { col: 'rgb(254, 226, 226)', mfg: '', mbg: '' },
    imdb: { col: 'rgb(255, 255, 255)', mfg: 'rgb(0, 0, 0)', mbg: 'rgb(245, 197, 24)' },
    tmdb: { col: 'rgb(184, 236, 247)', mfg: 'rgb(255, 255, 255)', mbg: 'rgb(1, 180, 228)' },
    tvdb: { col: 'rgb(255, 255, 255)', mfg: 'rgb(0, 0, 0)', mbg: 'rgb(108, 211, 160)' },
};

export type NativePayloadTop = {
    title: string;
    tagline: string;
    taglineColor: string;
    date: string;
    dateColor: string;
    meta: Array<Record<string, unknown>>;
    pills: Array<Record<string, unknown>>;
    play: { label: string; disabled: boolean } | null;
    startOver: { w: number; h: number; disabled: boolean; bg: string; bc: string; br: number } | null;
    picker: { label: string } | null;
    chips: Array<{ key: string; label: string }>;
    summary: string;
    directed: string;
};

export const buildNativePayloadTop = (d: NativeTitleText, accent: string): NativePayloadTop => ({
    title: d.title,
    tagline: d.tagline,
    taglineColor: d.tagline ? 'rgba(255, 255, 255, 0.85)' : '',
    date: d.date,
    dateColor: d.date ? (d.dateFuture ? accent : 'rgba(255, 255, 255, 0.85)') : '',
    meta: d.meta.map((m) => (m.box
        ? { t: m.t, box: true, fs: 13, bw: 0, col: WHITE92, bg: 'rgba(0, 0, 0, 0.38)', bc: 'rgb(229, 231, 235)', br: 7.2, ph: 8, pv: 0.8 }
        : { t: m.t, box: false, fs: 14, bw: 0, col: WHITE92, bg: 'rgba(0, 0, 0, 0)', bc: 'rgb(229, 231, 235)', br: 0, ph: 0, pv: 0 })),
    pills: d.pills.map((p) => ({
        text: p.text, fs: 10.5, col: NATIVE_PILL_STYLE[p.kind].col, is: 15.2, mark: p.mark,
        mfs: p.mark ? 8.5 : 0, mfg: NATIVE_PILL_STYLE[p.kind].mfg, mbg: NATIVE_PILL_STYLE[p.kind].mbg, mbr: p.mark ? 4 : 0,
    })),
    play: d.play,
    startOver: d.startOver ? { w: 44, h: 44, disabled: !!d.play?.disabled, bg: 'rgba(255, 255, 255, 0.161)', bc: 'rgba(255, 255, 255, 1.000)', br: 999 } : null,
    picker: d.picker ? { label: d.picker } : null,
    chips: d.chips,
    summary: d.summary,
    directed: d.directed,
});

const same = (a: unknown, b: unknown) => JSON.stringify(a) === JSON.stringify(b);

/** Differences between the built top part and the scrape, ignoring icons, images, surface and geometry. */
export const diffNativePayloadTop = (scraped: Record<string, any>): string[] => {
    const data = getNativeTitleData();
    if (!data) return [];
    const built = buildNativePayloadTop(data, String(scraped.dateColor || '') || 'rgb(247, 198, 0)');
    const out: string[] = [];
    const chk = (name: string, a: unknown, b: unknown) => { if (!same(a, b)) out.push(`${name}: scrape ${JSON.stringify(a)} vs built ${JSON.stringify(b)}`); };
    chk('title', scraped.title, built.title);
    chk('tagline', [scraped.tagline, scraped.taglineColor], [built.tagline, built.taglineColor]);
    chk('date', [scraped.date, scraped.dateColor ? 'c' : ''], [built.date, built.dateColor ? 'c' : '']);
    chk('meta', scraped.meta, built.meta);
    const trim = (rows: Array<Record<string, any>>) => (rows || []).map((r) => ({ text: r.text, fs: r.fs, col: r.col, is: r.is, mark: r.mark, mfs: r.mfs, mfg: r.mfg, mbg: r.mbg, mbr: r.mbr }));
    chk('pills', trim(scraped.pills), trim(built.pills as Array<Record<string, any>>));
    chk('play', scraped.play ? { label: scraped.play.label, disabled: scraped.play.disabled } : null, built.play);
    chk('startOver', scraped.startOver ? { ...scraped.startOver, icon: undefined } : null, built.startOver);
    chk('picker', scraped.picker ? { label: scraped.picker.label } : null, built.picker);
    chk('chips', (scraped.chips || []).map((c: any) => ({ key: c.key, label: c.label })), built.chips);
    chk('summary', scraped.summary, built.summary);
    chk('directed', scraped.directed, built.directed);
    return out;
};
