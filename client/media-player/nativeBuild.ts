import { getNativeFact } from '../discovery/nativeFact';
import { getNativeSurface, getNativeTitleData, type NativeTitleText } from './nativeTitleData';
import { buildNativeBlocks, buildNativePayloadTop } from './nativePayload';
import { iconPng, nativeIcons, playRingPng } from './nativeIcons';
import { Play, Users } from 'lucide-react';
import { flowify } from './nativeFlow';
import { markupToPng } from './useNativePhoneDetails';
import { readPlayerSettings } from './playerSettings';

/**
 * Stage 3j of the web-free Title page: the whole native payload built from item data (nativeTitleData), constants
 * (nativePayload), icons (nativeIcons), image URLs and a geometry profile, with no read of the page's DOM.
 *
 * The geometry profile holds the few numbers that depend on screen width and text size (card sizes per rail kind,
 * episode-row layout, tick positions, logo size). It is captured from a scrape the first time a device shows each
 * kind of block and stored per screen size / text size / app build; until a kind is in the profile the scrape stays
 * the source for that page, so nothing is ever drawn with guessed sizes.
 */
type Kind = NativeTitleText['rails'][number]['kind'];

export type NativeProfile = {
    key: string;
    logo?: { w: number; h: number; br: number };
    rails: Partial<Record<Kind, { item: Record<string, any>; gap: number; left: number }>>;
    eps?: { row: Record<string, any>; badge: Record<string, any>; tick: Record<string, any> };
    kvLw?: number;
};

const STORE = 'smpNativeProfile';

export const profileKey = (): string => {
    let build = '';
    try {
        build = String((window as unknown as { __PLEX_CLIENT__?: { versionName?: string } }).__PLEX_CLIENT__?.versionName || '');
    } catch { /* ignore */ }
    const rem = typeof document !== 'undefined' ? getComputedStyle(document.documentElement).fontSize : '';
    return `${window.innerWidth}x${rem}|${build}`;
};

const readProfile = (): NativeProfile => {
    try {
        const raw = JSON.parse(localStorage.getItem(STORE) || 'null') as NativeProfile | null;
        if (raw && raw.key === profileKey()) return raw;
    } catch { /* ignore */ }
    return { key: profileKey(), rails: {} };
};

const saveProfile = (p: NativeProfile): void => {
    try {
        localStorage.setItem(STORE, JSON.stringify(p));
    } catch { /* ignore */ }
};

const ITEM_GEO = ['w', 'h', 'cw', 'fx', 'fy', 'phSize'];

/** True when a profile is stored for this screen size / text size / build. */
export const hasNativeProfile = (): boolean => {
    const p = readProfile();
    return !!p.logo || Object.keys(p.rails).length > 0 || !!p.eps;
};

/** Remember the geometry this scrape shows, for the kinds it contains. */
export const captureNativeProfile = (page: Record<string, any>): void => {
    const data = getNativeTitleData();
    if (!data) return;
    const profile = readProfile();
    let changed = false;
    if (page.logo && page.logo.w) {
        const next = { w: page.logo.w, h: page.logo.h, br: page.logo.br || 0 };
        if (JSON.stringify(profile.logo) !== JSON.stringify(next)) { profile.logo = next; changed = true; }
    }
    const rails = ((page.blocks || []) as Array<Record<string, any>>).filter((b) => b.k === 'rail');
    if (rails.length === data.rails.length) {
        rails.forEach((b, i) => {
            const kind = data.rails[i].kind;
            const first = (b.items || []).find((it: any) => (it.lines || []).length && it.w);
            if (!first) return;
            const item: Record<string, any> = {};
            ITEM_GEO.forEach((k) => { item[k] = first[k]; });
            if (first.tick) item.tick = { x: first.tick.x, y: first.tick.y, s: first.tick.s };
            const next = { item, gap: b.gap, left: b.left };
            if (JSON.stringify(profile.rails[kind]) !== JSON.stringify(next)) { profile.rails[kind] = next; changed = true; }
        });
    }
    const eps = ((page.blocks || []) as Array<Record<string, any>>).find((b) => b.k === 'eps');
    const row = (eps?.rows || []).find((r: any) => r.badge && r.tx);
    if (row) {
        const rowGeo: Record<string, any> = {};
        ['ax', 'ay', 'aw', 'ah', 'tx', 'tw'].forEach((k) => { rowGeo[k] = row[k]; });
        rowGeo.ay = row.ay - (row.bt || 0);
        const tickRow = (eps?.rows || []).find((r: any) => r.tick);
        const next = {
            row: rowGeo,
            badge: { w: row.badge.w, h: row.badge.h, x: row.badge.x, y: row.badge.y - (row.bt || 0), br: row.badge.br },
            tick: tickRow ? { x: tickRow.tick.x, y: tickRow.tick.y - (tickRow.bt || 0), s: tickRow.tick.s } : (profile.eps?.tick || { x: 4.8, y: 61.6, s: 16 }),
        };
        if (JSON.stringify(profile.eps) !== JSON.stringify(next)) { profile.eps = next; changed = true; }
    }
    const kv = ((page.blocks || []) as Array<Record<string, any>>).find((b) => b.k === 'kv');
    if (kv?.lw && profile.kvLw !== kv.lw) { profile.kvLw = kv.lw; changed = true; }
    if (changed) saveProfile(profile);
};

const RT_SIZE = 20;
const rtMarkup = (audience: boolean, fresh: boolean): string => {
    const fill = fresh ? '#fa320a' : '#6b7280';
    const body = audience
        ? `<path d="M6 10h12v8a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2v-8z" fill="${fill}"/><circle cx="8" cy="8" r="2" fill="#fbbf24"/><circle cx="12" cy="7" r="2.2" fill="#fde047"/><circle cx="16" cy="8" r="2" fill="#fbbf24"/><circle cx="10" cy="5.5" r="1.6" fill="#fde047"/><circle cx="14" cy="5.5" r="1.6" fill="#fbbf24"/>`
        : `<circle cx="12" cy="13" r="8" fill="${fill}"/><ellipse cx="12" cy="6" rx="3" ry="1.5" fill="#166534"/><path d="M9 5c0-2 1.5-3 3-3s3 1 3 3" stroke="#166534" stroke-width="1.5" fill="none"/>`;
    return `<svg xmlns="http://www.w3.org/2000/svg" width="${RT_SIZE * 3}" height="${RT_SIZE * 3}" viewBox="0 0 24 24" aria-hidden="true">${body}</svg>`;
};

/** Null when the profile does not yet hold the sizes this page needs (the caller then keeps the scrape). */
export const buildNativePayload = async (): Promise<Record<string, any> | null> => {
    const data = getNativeTitleData();
    if (!data || data.urls.posterMode) return null;
    const profile = readProfile();
    if (!profile.logo && data.urls.logo) return null;
    for (const rail of data.rails) if (!profile.rails[rail.kind]) return null;
    if (data.episodes && !profile.eps) return null;

    const accent = 'rgb(247, 198, 0)';
    const top = buildNativePayloadTop(data, accent);
    const icons = await nativeIcons({ chips: data.chips });
    const ringIcon = data.play && data.play.ring > 0 ? await playRingPng(data.play.ring) : icons.play;

    const pills = await Promise.all(data.pills.map(async (p, i) => {
        const base = top.pills[i] as Record<string, any>;
        let icon = '';
        if (!p.mark) {
            icon = await markupToPng(rtMarkup(!!p.audience, p.kind === 'rt-fresh'), RT_SIZE, `${p.kind}${p.audience ? '-a' : ''}`);
        }
        return { ...base, icon };
    }));

    const castPh = data.rails.some((r) => r.kind === 'cast' && r.imgs.some((u) => !u)) ? await iconPng(Users, 48, 'rgb(113, 113, 122)') : '';
    const extraPh = data.rails.some((r) => r.kind === 'extras' && r.imgs.some((u) => !u)) ? await iconPng(Play, 32, 'rgba(255, 255, 255, 0.7)', true) : '';
    const blocks = buildNativeBlocks(data);
    let railIdx = 0;
    const outBlocks = blocks.map((b) => {
        if (b.k === 'dyk') return { ...b, icon: icons.dyk, iconBg: 'rgba(248, 201, 0, 0.149)' };
        if (b.k === 'kv') return { ...b, lw: profile.kvLw || 116 };
        if (b.k === 'eps') {
            const geo = profile.eps!;
            return {
                ...b,
                rows: b.rows.map((r: any, i: number) => ({
                    ...r,
                    img: data.episodes?.rows[i]?.img || '',
                    ...geo.row,
                    ay: geo.row.ay + r.bt,
                    badge: r.badge ? { ...r.badge, ...geo.badge, y: geo.badge.y + r.bt } : null,
                    tick: r.tick ? { ...r.tick, x: geo.tick.x, y: geo.tick.y + r.bt, s: geo.tick.s, icon: icons.epTick } : null,
                })),
            };
        }
        if (b.k === 'rail') {
            const rail = data.rails[railIdx];
            const geo = profile.rails[rail.kind]!;
            const idx = railIdx;
            railIdx += 1;
            const header = { ...b.header, mark: '', markSize: 0, h: rail.kind === 'related' ? 22.08 : 24 };
            return {
                ...b,
                idx,
                header,
                gap: geo.gap,
                left: geo.left,
                items: b.items.map((it: any, i: number) => ({
                    ...it,
                    ...geo.item,
                    img: rail.imgs[i] || '',
                    ...(!rail.imgs[i] && rail.kind === 'cast' ? { ph: castPh, phSize: 48 } : {}),
                    ...(!rail.imgs[i] && rail.kind === 'extras' ? { ph: extraPh, phSize: 32 } : {}),
                    tick: it.tick && geo.item.tick ? { ...it.tick, ...geo.item.tick, icon: icons.cardTick } : null,
                })),
            };
        }
        return b;
    });

    const page: Record<string, any> = {
        surface: getNativeSurface() || '7 8 12',
        tint: readPlayerSettings().detailsArtworkTint !== false,
        title: top.title,
        backIcon: icons.back,
        backdrop: data.urls.backdrop,
        logo: data.urls.logo && profile.logo ? { url: data.urls.logo, ...profile.logo } : null,
        tagline: top.tagline,
        taglineColor: top.taglineColor,
        date: top.date,
        dateColor: top.dateColor,
        meta: top.meta,
        pills,
        play: top.play ? { ...top.play, icon: ringIcon } : null,
        startOver: top.startOver ? { ...top.startOver, icon: icons.startOver } : null,
        picker: top.picker ? { ...top.picker, icon: icons.picker } : null,
        chips: top.chips.map((c) => ({ ...c, icon: icons.chips[c.key] || '' })),
        summary: top.summary,
        directed: top.directed,
        directedBottom: 0,
        blocks: outBlocks,
    };
    return flowify(page);
};


/** Debug: the inputs and the result of the data-built phone title page, for recording fixtures (window.__smpPhoneTitle()). */
if (typeof window !== 'undefined') {
    (window as unknown as { __smpPhoneTitle?: () => Promise<unknown> }).__smpPhoneTitle = async () => ({
        data: getNativeTitleData(), profile: readProfile(), fact: getNativeFact(), surface: getNativeSurface(),
        tint: readPlayerSettings().detailsArtworkTint !== false, payload: await buildNativePayload(),
    });
}

/** Debug: Kotlin's own text data for a title next to the page's (window.__smpPhoneTitleShadow(ratingKey)). */
if (typeof window !== 'undefined') {
    (window as unknown as { __smpPhoneTitleShadow?: (ratingKey: string) => Promise<unknown> }).__smpPhoneTitleShadow = async (ratingKey: string) => {
        const cap = (window as unknown as { Capacitor?: { Plugins?: Record<string, { phoneTitleData: (o: { ratingKey: string }) => Promise<{ data: unknown }> }> } }).Capacitor?.Plugins?.PlexClient;
        const kotlin = cap ? (await cap.phoneTitleData({ ratingKey })).data : null;
        return { kotlin, page: getNativeTitleData() };
    };
}

/** Debug: the web's icon PNGs next to Kotlin's, as pixel differences per icon (window.__smpIconShadow()). */
if (typeof window !== 'undefined') {
    (window as unknown as { __smpIconShadow?: () => Promise<unknown> }).__smpIconShadow = async () => {
        const kotlin = (window as unknown as { Capacitor?: { Plugins?: Record<string, { phoneIcons: (o: { names: string[] }) => Promise<{ icons: Record<string, string> }> }> } }).Capacitor?.Plugins?.PlexClient;
        const chips = ['watchlist', 'trailer', 'rate', 'watched', 'more'].map((k) => ({ key: `${k}:1` }));
        const web = await nativeIcons({ chips });
        const wanted: Record<string, string> = {
            back: web.back, play: web.play, startOver: web.startOver, picker: web.picker, dyk: web.dyk, epTick: web.epTick, cardTick: web.cardTick,
            castPh: await iconPng(Users, 48, 'rgb(113, 113, 122)'), extraPh: await iconPng(Play, 32, 'rgba(255, 255, 255, 0.7)', true),
            'ring:0.35': await playRingPng(0.35), 'ring:0.8': await playRingPng(0.8),
            'rt:false:true': await markupToPng(rtMarkup(false, true), RT_SIZE, 'rt-fresh'), 'rt:false:false': await markupToPng(rtMarkup(false, false), RT_SIZE, 'rt-rotten'),
            'rt:true:true': await markupToPng(rtMarkup(true, true), RT_SIZE, 'rt-fresh-a'), 'rt:true:false': await markupToPng(rtMarkup(true, false), RT_SIZE, 'rt-rotten-a'),
        };
        chips.forEach((c) => { wanted[`chip:${c.key.split(':')[0]}`] = web.chips[c.key]; });
        const mine = kotlin ? (await kotlin.phoneIcons({ names: Object.keys(wanted) })).icons : {};
        const pixels = async (b64: string) => {
            const img = new Image();
            await new Promise((ok) => { img.onload = ok; img.onerror = ok; img.src = `data:image/png;base64,${b64}`; });
            const c = document.createElement('canvas');
            c.width = img.naturalWidth || 1; c.height = img.naturalHeight || 1;
            const x = c.getContext('2d')!;
            x.drawImage(img, 0, 0);
            return { w: c.width, h: c.height, d: x.getImageData(0, 0, c.width, c.height).data };
        };
        const out: Record<string, string> = {};
        for (const name of Object.keys(wanted)) {
            const a = await pixels(wanted[name]); const b = await pixels(mine[name] || '');
            if (a.w !== b.w || a.h !== b.h) { out[name] = `size web=${a.w}x${a.h} kotlin=${b.w}x${b.h}`; continue; }
            let sum = 0; let max = 0; let alpha = 0; let alphaK = 0;
            for (let i = 0; i < a.d.length; i += 4) {
                const da = Math.abs(a.d[i + 3] - b.d[i + 3]);
                sum += da; if (da > max) max = da; alpha += a.d[i + 3]; alphaK += b.d[i + 3];
            }
            out[name] = `alpha mean diff ${(sum / (a.d.length / 4)).toFixed(2)} max ${max} coverage web ${(alpha / (a.d.length)).toFixed(1)} kotlin ${(alphaK / a.d.length).toFixed(1)}`;
        }
        return out;
    };
}
