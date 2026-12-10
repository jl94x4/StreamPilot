import { getNativeFact } from '../discovery/nativeFact';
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
    chk('play', scraped.play ? { label: scraped.play.label, disabled: scraped.play.disabled } : null, built.play ? { label: built.play.label, disabled: built.play.disabled } : null);
    chk('startOver', scraped.startOver ? { ...scraped.startOver, icon: undefined } : null, built.startOver);
    chk('picker', scraped.picker ? { label: scraped.picker.label } : null, built.picker);
    chk('chips', (scraped.chips || []).map((c: any) => ({ key: c.key, label: c.label })), built.chips);
    chk('summary', scraped.summary, built.summary);
    chk('directed', scraped.directed, built.directed);
    return out;
};

/* ---- blocks (Did-you-know, Media info, episodes, rails): text, flags and look values, no geometry ---- */

const WHITE = 'rgb(255, 255, 255)';
const WHITE60 = 'rgba(255, 255, 255, 0.6)';
const GREY = 'rgb(201, 209, 217)';
const MUTED = 'rgb(139, 148, 158)';
const TICK_BG = 'rgb(247, 198, 0)';

type RailLine = { t: string; fs: number; fw: number; col: string };

const railLineStyles = (kind: NativeTitleText['rails'][number]['kind']): Array<Omit<RailLine, 't'>> => {
    if (kind === 'cast') return [{ fs: 14, fw: 400, col: WHITE }, { fs: 13, fw: 400, col: WHITE60 }];
    if (kind === 'related') return [{ fs: 12.8, fw: 500, col: GREY }, { fs: 11.52, fw: 400, col: MUTED }];
    return [{ fs: 15, fw: 400, col: GREY }, { fs: 13, fw: 400, col: WHITE60 }];
};

/** Blocks as the native page reads them, without any position or size. */
export const buildNativeBlocks = (d: NativeTitleText): Array<Record<string, any>> => {
    const out: Array<Record<string, any>> = [];
    const fact = getNativeFact();
    if (fact) {
        out.push({
            k: 'dyk', label: fact.label.toUpperCase(), labelCol: 'rgb(247, 198, 0)', text: fact.text, textCol: 'rgba(201, 209, 217, 0.8)',
            bg: 'rgba(242, 204, 0, 0.078)', bc: 'rgba(247, 199, 0, 0.251)', br: 12,
        });
    }
    if (d.info.length) {
        out.push({
            k: 'kv', rows: d.info.map((r) => ({ l: r.l, v: r.v })), title: '', tfs: 12, tcol: MUTED, tls: 2.4, lup: false, lfw: 400, lls: 0, vfw: 400,
            lfs: 15, lcol: WHITE60, vfs: 15, vcol: WHITE, colGap: 8, rowGap: 10.4,
        });
    }
    if (d.episodes) {
        out.push({ k: 'epshead', t: d.episodes.head, fs: 18.4, fw: 700, col: WHITE, ls: -0.184 });
        out.push({
            k: 'eps',
            rows: d.episodes.rows.map((r, i) => ({
                bt: i > 0 ? 1 : 0, bc: i > 0 ? 'rgba(255, 255, 255, 0.102)' : 'rgba(255, 255, 255, 1.000)', spoiler: r.spoiler,
                abr: 7.2, abg: 'rgba(0, 0, 0, 0.349)',
                badge: r.badge ? { t: r.badge, fs: 12, fw: 500, col: WHITE, bg: 'rgba(0, 0, 0, 0.722)' } : null,
                tick: r.watched ? { bg: 'rgba(247, 198, 0, 1.000)' } : null,
                progress: r.progress,
                title: r.title, tfs: 15, tfw: 500, tcol: WHITE, tlh: 19.5,
                date: r.date, dfs: 13, dcol: r.date ? WHITE60 : '', dlh: 16.9,
                summary: r.summary, sfs: 13, scol: r.summary ? WHITE60 : '', slh: 16.9, smt: r.summary ? 0.8 : 0, sclamp: 2,
                label: r.title,
            })),
        });
    }
    d.rails.forEach((rail) => {
        const styles = railLineStyles(rail.kind);
        out.push({
            k: 'rail',
            header: {
                t: rail.head, fs: 18.4, fw: 700, col: WHITE, ls: -0.184, upper: false, aside: rail.aside,
                asideCol: rail.aside ? (rail.kind === 'cast' ? 'rgba(139, 148, 158, 0.8)' : MUTED) : '',
                asideFs: rail.aside ? (rail.kind === 'cast' ? 12 : 12.48) : 12,
            },
            items: rail.items.map((lines, i) => ({
                spoiler: false, round: rail.kind === 'cast', br: rail.kind === 'cast' ? 9999 : 12,
                lines: lines.map((t, li) => ({ t, ...styles[Math.min(li, 1)] })),
                progress: rail.state[i]?.progress || 0,
                tick: rail.state[i]?.watched ? { bg: TICK_BG } : null,
            })),
        });
    });
    return out;
};

const GEO = new Set(['top', 'h', 'w', 'cw', 'fx', 'fy', 'left', 'x', 'y', 'ax', 'ay', 'aw', 'ah', 'tx', 'tw', 's', 'gap', 'idx', 'img', 'icon', 'ph', 'phSize', 'mark', 'markSize', 'iconBg', 'lw', 'br2']);

const norm = (v: any, key = ''): any => {
    if (Array.isArray(v)) return v.map((x) => norm(x));
    if (v && typeof v === 'object') {
        const o: Record<string, any> = {};
        Object.keys(v).sort().forEach((k) => {
            if (GEO.has(k)) return;
            // The badge corner radius is a CSS shorthand string; the tick and row radii are rounded alike.
            if (k === 'br' && typeof v[k] === 'string') return;
            o[k] = norm(v[k], k);
        });
        return o;
    }
    if (key === 'progress') return Math.round(Number(v || 0) * 100);
    if (key === 'tick' && v && typeof v === 'object') return v;
    return v;
};

/** Differences between the built blocks and the scrape's blocks (geometry, icons and images ignored). */
export const diffNativeBlocks = (scraped: Record<string, any>): string[] => {
    const data = getNativeTitleData();
    if (!data) return [];
    const built = buildNativeBlocks(data);
    const sBlocks = ((scraped.blocks || []) as Array<Record<string, any>>).map((b) => {
        if (b.k === 'rail') return { ...b, items: (b.items || []).filter((i: any) => (i.lines || []).length) };
        if (b.k === 'dyk') return { ...b, text: getNativeFact()?.text ?? b.text };
        if (b.k === 'kv') return { ...b, rows: (b.rows || []).map((r: any) => ({ l: r.l, v: r.v })) };
        return b;
    });
    // The scrape of lazily mounted rails may hold fewer cards than the data: compare the cards it has.
    const out: string[] = [];
    if (sBlocks.length !== built.length) {
        out.push(`blocks: scrape [${sBlocks.map((b) => b.k).join(',')}] vs built [${built.map((b) => b.k).join(',')}]`);
        return out;
    }
    sBlocks.forEach((sb, i) => {
        const bb = built[i];
        const bn = bb.k === 'rail' ? { ...bb, items: bb.items.slice(0, sb.items.length) } : bb;
        const a = JSON.stringify(norm(sb));
        const b = JSON.stringify(norm(bn));
        if (a !== b) out.push(`block ${i} (${sb.k}): scrape ${a.slice(0, 600)} vs built ${b.slice(0, 600)}`);
    });
    return out;
};
