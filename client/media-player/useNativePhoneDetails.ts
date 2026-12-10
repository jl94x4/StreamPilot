import { buildNativePayload, captureNativeProfile, hasNativeProfile } from './nativeBuild';
import { isWebless, setWebless } from './nativeWebless';
import { flowify, nativeDataEnabled, nativeFlowEnabled } from './nativeFlow';
import { checkNativeTitleData } from './nativeTitleData';
import { useEffect, useLayoutEffect, useRef } from 'react';
import { readPlayerSettings } from './playerSettings';
import { PLAYER_SCROLL_ID } from './paths';
import { nativePhoneDetailsHide, nativePhoneDetailsShow, onNativePhoneDetailsAction } from '../plex-client/nativePhoneDetails';

/** Anything the web page opens on top (menus, pickers, dialogs): the native page steps aside so it shows. */
const OVERLAY = '[data-tv-item-menu="1"], [data-tv-select-menu="1"], [data-tv-resume-dialog="1"], [data-tv-version-dialog="1"], [data-tv-track-dialog="1"], [data-native-player-open="1"], [role="dialog"], .player-phone-sheet, [data-player-mobile-context], .fixed.inset-0[class*="z-["]';

const PAGE = '.media-details-page';

const FLAG = 'data-native-phone-details';
const STYLE_ID = 'native-phone-details-style';

/**
 * While native draws the title page, the web page underneath is only a data source: keep it laid out (the scrape reads
 * its text and boxes) but do not paint, animate or let it take touches.
 */
const setWebPageQuiet = (quiet: boolean): void => {
    try {
        if (quiet && !document.getElementById(STYLE_ID)) {
            const style = document.createElement('style');
            style.id = STYLE_ID;
            // The page and its scroller paint a colour of their own (the web tint): hold them at the same dark as native's
            // loading state, so the only colour change a viewer sees is dark -> the final page colour, once.
            style.textContent = `html[${FLAG}="1"] #${PLAYER_SCROLL_ID},html[${FLAG}="1"] [data-tv-details="1"]{background:#07080c!important}`
                + `html[${FLAG}="1"] .media-details-page{opacity:0!important;pointer-events:none!important}`
                + `html[${FLAG}="1"] .media-details-page *{animation:none!important;transition:none!important}`;
            document.head.appendChild(style);
        }
        if (quiet) document.documentElement.setAttribute(FLAG, '1');
        else document.documentElement.removeAttribute(FLAG);
    } catch {
        /* the page just stays visible under native */
    }
};

const pngCache = new Map<string, string>();

/** A page icon drawn to a PNG (3x) in the given colour, so native shows the very same glyph. */
export const svgToPng = (svg: SVGElement | null, color: string): Promise<string> => {
    if (!svg) return Promise.resolve('');
    const rect = svg.getBoundingClientRect();
    const size = Math.max(8, Math.round(rect.width || 24));
    const clone = svg.cloneNode(true) as SVGElement;
    clone.setAttribute('width', String(size * 3));
    clone.setAttribute('height', String(size * 3));
    if (svg.classList.contains('fill-current')) clone.setAttribute('fill', color);
    clone.removeAttribute('class');
    clone.removeAttribute('style');
    if (!clone.getAttribute('xmlns')) clone.setAttribute('xmlns', 'http://www.w3.org/2000/svg');
    const markup = new XMLSerializer().serializeToString(clone).replace(/currentColor/g, color);
    return markupToPng(markup, size, color);
};

/** SVG markup (already sized size*3, colour applied) drawn to a PNG, cached. */
export const markupToPng = (markup: string, size: number, color: string): Promise<string> => {
    const key = `${color}|${size}|${markup}`;
    const hit = pngCache.get(key);
    if (hit !== undefined) return Promise.resolve(hit);
    return new Promise((resolve) => {
        const img = new Image();
        img.onload = () => {
            try {
                const canvas = document.createElement('canvas');
                canvas.width = size * 3;
                canvas.height = size * 3;
                canvas.getContext('2d')?.drawImage(img, 0, 0, canvas.width, canvas.height);
                const data = canvas.toDataURL('image/png').split(',')[1] || '';
                pngCache.set(key, data);
                resolve(data);
            } catch {
                resolve('');
            }
        };
        img.onerror = () => resolve('');
        img.src = `data:image/svg+xml;charset=utf-8,${encodeURIComponent(markup)}`;
    });
};

const px = (value: string) => Number.parseFloat(value) || 0;
const text = (el: Element | null | undefined) => String((el as HTMLElement | null)?.innerText ?? el?.textContent ?? '').replace(/\s+/g, ' ').trim();
const visible = (el: Element) => {
    const r = el.getBoundingClientRect();
    return r.width > 1 && r.height > 1;
};

type Rel = { top: number; h: number };

/** A block's place on the page (css px from the page top). */
const rel = (el: Element, pageTop: number): Rel => {
    const r = el.getBoundingClientRect();
    return { top: r.top - pageTop, h: r.height };
};

/** The rails of the lower page (cast, extras, related titles): header, item sizes, captions. Click order = index order. */
const RAIL = ':is(.media-details-lower, .media-details-seasons) .overflow-x-auto[data-tv-rail="1"]';

/** Any CSS colour (oklab, color-mix, rgb) as plain rgba(), via a 1x1 canvas. */
const normColor = (c: string): string => {
    try {
        const cv = document.createElement('canvas');
        cv.width = 1;
        cv.height = 1;
        const g = cv.getContext('2d', { willReadFrequently: true })!;
        g.clearRect(0, 0, 1, 1);
        g.fillStyle = '#000';
        g.fillStyle = c;
        g.fillRect(0, 0, 1, 1);
        const [r, gg, b, a] = g.getImageData(0, 0, 1, 1).data;
        return `rgba(${r}, ${gg}, ${b}, ${(a / 255).toFixed(3)})`;
    } catch {
        return c;
    }
};

const railTargets = (root: ParentNode): HTMLElement[][] => Array.from(root.querySelectorAll<HTMLElement>(RAIL)).map((rail) => (
    Array.from(rail.children).map((child) => (
        (child.matches('button, a') ? child : child.querySelector<HTMLElement>('button[data-tv-item], a, [data-tv-item]') || child) as HTMLElement
    ))
));

/**
 * The "Did you know?" fact rotates every few seconds and changes the card's height. Native keeps the first fact it saw
 * for a title: every change rebuilt the whole native page, which read as the page reloading over and over.
 */
let dykFrozen: { key: string; text: string; h: number } | null = null;

const scrapeBlocks = async (root: HTMLElement, pageTop: number): Promise<Array<Record<string, unknown>>> => {
    const cs = (el: Element) => getComputedStyle(el);
    const blocks: Array<Record<string, unknown>> = [];
    const dyk = root.querySelector('.media-details-did-you-know');
    if (dyk && visible(dyk)) {
        const card = dyk.firstElementChild || dyk;
        const labelEl = dyk.querySelector('span');
        const body = dyk.querySelector('p');
        const iconSvg = dyk.querySelector<SVGElement>('svg');
        const dykKey = text(root.querySelector('.media-details-phone-bar-title')) || String(root.getAttribute('data-rating-key') || '');
        const dykRect = rel(dyk, pageTop);
        let dykText = text(body);
        if (dykText) {
            if (!dykFrozen || dykFrozen.key !== dykKey) dykFrozen = { key: dykKey, text: dykText, h: dykRect.h };
            dykText = dykFrozen.text;
            dykRect.h = dykFrozen.h;
        }
        blocks.push({
            k: 'dyk', ...dykRect, label: text(labelEl), labelCol: labelEl ? cs(labelEl).color : '',
            text: dykText, textCol: body ? cs(body).color : '',
            bg: normColor(cs(card).backgroundImage !== 'none' ? 'rgba(247, 198, 0, 0.08)' : cs(card).backgroundColor), bc: normColor(cs(card).borderTopColor), br: px(cs(card).borderTopLeftRadius),
            icon: await svgToPng(iconSvg, iconSvg ? cs(iconSvg).color : '#f7c600'),
            iconBg: iconSvg?.parentElement ? normColor(cs(iconSvg.parentElement).backgroundColor) : '',
        });
    }
    const info = root.querySelector('.media-details-media-info');
    if (info && visible(info)) {
        const grid = info.querySelector('.grid');
        const cells = Array.from(grid?.children || []);
        const rows: Array<{ l: string; v: string }> = [];
        for (let i = 0; i + 1 < cells.length; i += 2) rows.push({ l: text(cells[i]), v: text(cells[i + 1]) });
        const l0 = cells[0];
        const v0 = cells[1];
        const h3 = info.querySelector('h3');
        blocks.push({
            k: 'kv', ...rel(info, pageTop), rows,
            title: h3 && visible(h3) ? text(h3) : '', tfs: h3 ? px(cs(h3).fontSize) : 12, tcol: h3 ? cs(h3).color : '', tls: h3 ? px(cs(h3).letterSpacing) : 0,
            lw: l0 ? l0.getBoundingClientRect().width : 90, lup: l0 ? cs(l0).textTransform === 'uppercase' : false,
            lfw: l0 ? Number.parseInt(cs(l0).fontWeight, 10) || 400 : 400, lls: l0 ? px(cs(l0).letterSpacing) : 0,
            vfw: v0 ? Number.parseInt(cs(v0).fontWeight, 10) || 400 : 400,
            lfs: l0 ? px(cs(l0).fontSize) : 12, lcol: l0 ? cs(l0).color : '', vfs: v0 ? px(cs(v0).fontSize) : 14, vcol: v0 ? cs(v0).color : '',
            colGap: grid ? px(cs(grid).columnGap) : 24, rowGap: grid ? px(cs(grid).rowGap) : 6,
        });
    }
    const epSec = root.querySelector<HTMLElement>('.media-details-episodes');
    const epEls = epSec ? Array.from(epSec.querySelectorAll<HTMLElement>('.phone-episode-row')).filter(visible) : [];
    if (epSec && epEls.length) {
        const h3 = epSec.querySelector('h3');
        if (h3) {
            blocks.push({
                k: 'epshead', ...rel(h3, pageTop), t: text(h3), fs: px(cs(h3).fontSize), fw: Number.parseInt(cs(h3).fontWeight, 10) || 700,
                col: cs(h3).color, ls: px(cs(h3).letterSpacing),
            });
        }
        const r0 = epEls[0].getBoundingClientRect();
        const rows = await Promise.all(epEls.map(async (row) => {
            const rr = row.getBoundingClientRect();
            const art = row.querySelector<HTMLElement>('.phone-episode-row-art');
            const img = row.querySelector<HTMLImageElement>('img');
            const badge = row.querySelector<HTMLElement>('.phone-episode-row-badge');
            const tick = row.querySelector<HTMLElement>('.phone-episode-row-tick');
            const textBox = row.querySelector<HTMLElement>('.phone-episode-row-text');
            const ttl = row.querySelector<HTMLElement>('.phone-episode-row-title');
            const dat = row.querySelector<HTMLElement>('.phone-episode-row-date');
            const sum = row.querySelector<HTMLElement>('.phone-episode-row-summary');
            const ar = art?.getBoundingClientRect();
            const tr = tick?.getBoundingClientRect();
            const br2 = badge?.getBoundingClientRect();
            const bar = row.querySelector<HTMLElement>('.player-watch-bar > div, .phone-episode-row-progress > span');
            const tx = textBox?.getBoundingClientRect();
            return {
                top: rr.top - r0.top, h: rr.height,
                bt: px(cs(row).borderTopWidth), bc: normColor(cs(row).borderTopColor),
                img: img ? (img.currentSrc || img.src) : '', spoiler: Boolean(img?.classList.contains('player-spoiler-img')),
                ax: ar ? ar.left - rr.left : 0, ay: ar ? ar.top - rr.top : 0, aw: ar?.width || 125, ah: ar?.height || 70,
                abr: art ? px(cs(art).borderTopLeftRadius) : 7, abg: art ? normColor(cs(art).backgroundColor) : '',
                badge: badge && br2 ? { t: text(badge), fs: px(cs(badge).fontSize), fw: Number.parseInt(cs(badge).fontWeight, 10) || 500, col: cs(badge).color, bg: normColor(cs(badge).backgroundColor), w: br2.width, h: br2.height, x: br2.left - rr.left, y: br2.top - rr.top, br: cs(badge).borderRadius } : null,
                tick: tick && tr ? { x: tr.left - rr.left, y: tr.top - rr.top, s: tr.width, bg: normColor(cs(tick).backgroundColor), icon: await svgToPng(tick.querySelector('svg'), cs(tick).color) } : null,
                progress: bar ? px(bar.style.width) / 100 : 0,
                tx: tx ? tx.left - rr.left : 138, tw: tx?.width || 270,
                title: text(ttl), tfs: ttl ? px(cs(ttl).fontSize) : 15, tfw: ttl ? Number.parseInt(cs(ttl).fontWeight, 10) || 500 : 500, tcol: ttl ? cs(ttl).color : '', tlh: ttl ? px(cs(ttl).lineHeight) : 19.5,
                date: text(dat), dfs: dat ? px(cs(dat).fontSize) : 13, dcol: dat ? cs(dat).color : '', dlh: dat ? px(cs(dat).lineHeight) : 16.9,
                summary: text(sum), sfs: sum ? px(cs(sum).fontSize) : 13, scol: sum ? cs(sum).color : '', slh: sum ? px(cs(sum).lineHeight) : 16.9, smt: sum ? px(cs(sum).marginTop) : 0,
                sclamp: sum ? Number.parseInt(cs(sum).webkitLineClamp || '2', 10) || 2 : 2,
                label: row.getAttribute('aria-label') || '',
            };
        }));
        const last = epEls[epEls.length - 1].getBoundingClientRect();
        blocks.push({ k: 'eps', top: r0.top - pageTop, h: last.bottom - r0.top, rows });
    }
    const lower = root.querySelector('.media-details-lower');
    const seenSections = new Set<Element>();
    const rails = Array.from(root.querySelectorAll<HTMLElement>(RAIL));
    for (let ri = 0; ri < rails.length; ri += 1) {
        const rail = rails[ri];
        const section = rail.closest('section');
        if (section && lower?.contains(section) && !seenSections.has(section) && String(section.className).includes('border-t') && px(cs(section).borderTopWidth) > 0) {
            seenSections.add(section);
            blocks.push({ k: 'line', ...rel(section, pageTop), h: 1, col: normColor(cs(section).borderTopColor) });
        }
        const headRow = rail.parentElement?.parentElement?.previousElementSibling || null;
        const head = headRow?.querySelector('h2, h3') || null;
        let header: Record<string, unknown> | null = null;
        if (head) {
            const row = headRow as Element;
            const aside = Array.from(row.querySelectorAll('p, span')).find((e) => !head.contains(e) && !e.contains(head) && text(e) && !e.querySelector('svg')) || null;
            const markSvg = row.querySelector<SVGElement>('svg.player-row-header-mark');
            const fill = markSvg ? cs(markSvg).fill : '';
            header = {
                ...rel(row, pageTop), t: text(head), fs: px(cs(head).fontSize), fw: Number.parseInt(cs(head).fontWeight, 10) || 700,
                col: cs(head).color, ls: px(cs(head).letterSpacing), upper: cs(head).textTransform === 'uppercase',
                aside: aside && aside !== head && !head.contains(aside) ? text(aside) : '',
                asideCol: aside ? cs(aside).color : '', asideFs: aside ? px(cs(aside).fontSize) : 12,
                mark: markSvg ? await svgToPng(markSvg, fill && fill !== 'none' ? fill : '#f59e0b') : '',
                markSize: markSvg ? markSvg.getBoundingClientRect().width : 0,
            };
        }
        const kids = Array.from(rail.children) as HTMLElement[];
        const items = await Promise.all(kids.map(async (child) => {
            const img = child.querySelector<HTMLImageElement>('img');
            const frame0 = child.querySelector('[data-tv-poster], [data-tv-extra-art], [data-tv-season-art], [data-tv-cast-avatar]') || img;
            const ir = (frame0 || child).getBoundingClientRect();
            const cr = child.getBoundingClientRect();
            const leaves = Array.from(child.querySelectorAll<HTMLElement>('*')).filter((el) => (
                el.children.length === 0 && text(el) && !el.closest('[data-tv-poster], [data-tv-extra-art], [data-tv-season-art], [data-tv-cast-avatar], svg, .player-watch-bar')
            ));
            const lines = leaves.map((el) => ({ t: text(el), fs: px(cs(el).fontSize), fw: Number.parseInt(cs(el).fontWeight, 10) || 400, col: cs(el).color }));
            const bar = child.querySelector<HTMLElement>('.player-watch-bar > div');
            const tick = child.querySelector<HTMLElement>('.player-watched-tick');
            const tr = tick?.getBoundingClientRect();
            const frame = child.querySelector('[data-tv-poster], [data-tv-extra-art], [data-tv-season-art], [data-tv-cast-avatar]') || img;
            const fr = (frame || child).getBoundingClientRect();
            return {
                img: img ? (img.currentSrc || img.src) : '', w: ir.width, h: ir.height, cw: cr.width, fx: fr.left - cr.left, fy: fr.top - cr.top,
                ph: !img && frame ? await svgToPng(frame.querySelector('svg'), (() => { const v = frame.querySelector('svg'); return v ? cs(v).color : 'rgba(255,255,255,0.35)'; })()) : '',
                phSize: !img && frame ? (frame.querySelector('svg')?.getBoundingClientRect().width || 48) : 0,
                spoiler: Boolean(img?.classList.contains('player-spoiler-img')), round: Boolean(child.querySelector('[data-tv-cast-avatar]')), br: frame ? px(cs(frame).borderTopLeftRadius) : 8, lines,
                progress: bar ? px(bar.style.width) / 100 : 0,
                tick: tick && tr ? {
                    x: tr.left - fr.left, y: tr.top - fr.top, s: tr.width, bg: cs(tick).backgroundColor,
                    icon: await svgToPng(tick.querySelector('svg'), cs(tick).color),
                } : null,
            };
        }));
        const gap = kids.length > 1 ? kids[1].getBoundingClientRect().left - kids[0].getBoundingClientRect().right : 16;
        const rr = rail.getBoundingClientRect();
        blocks.push({ k: 'rail', ...rel(rail, pageTop), header, items, gap, left: rr.left, idx: ri });
    }
    return blocks;
};

/** What the title page shows right now, as the native page needs it. Null until the page is on screen. */
const scrape = async (): Promise<Record<string, unknown> | null> => {
    const root = document.querySelector<HTMLElement>(PAGE);
    if (!root) return null;
    const cs = (el: Element) => getComputedStyle(el);
    const surface = cs(root).getPropertyValue('--tv-details-surface').trim() || '7 8 12';
    const backdropImg = Array.from(root.querySelectorAll<HTMLImageElement>('.media-details-hero-backdrop img')).filter((img) => img.currentSrc || img.src).pop();
    // "Show poster instead of logo" puts the poster in the same slot.
    const logoEl = root.querySelector<HTMLImageElement>('img.media-details-clearlogo, img.media-details-billboard-poster');
    const logoRect = logoEl?.getBoundingClientRect();
    const tagline = root.querySelector('.media-details-tagline');
    const metaP = root.querySelector('.media-details-phone-meta');
    const dateP = metaP?.previousElementSibling?.tagName === 'P' ? metaP.previousElementSibling : null;
    const meta = Array.from(metaP?.children || []).map((el) => {
        const style = cs(el);
        const box = String(el.className).includes('meta-box');
        return {
            t: text(el), box, fs: px(style.fontSize), bw: px(style.borderTopWidth), col: style.color, bg: style.backgroundColor, bc: style.borderTopColor,
            br: px(style.borderTopLeftRadius), ph: px(style.paddingLeft), pv: px(style.paddingTop),
        };
    });
    const pills = await Promise.all(Array.from(Array.from(root.querySelectorAll('.media-rating-pills')).find(visible)?.children || []).map(async (el) => {
        const label = Array.from(el.querySelectorAll('.leading-none')).filter((x) => !x.classList.contains('player-rating-mark')).pop() || el.lastElementChild || el;
        const mark = el.querySelector('.player-rating-mark');
        const svg = el.querySelector<SVGElement>(':scope > svg');
        const markStyle = mark ? cs(mark) : null;
        return {
            text: text(label), fs: px(cs(label).fontSize), col: cs(label).color,
            icon: await svgToPng(svg, cs(el).color),
            is: svg ? svg.getBoundingClientRect().width : 15.2,
            mark: mark ? text(mark) : '', mfs: markStyle ? px(markStyle.fontSize) : 0, mfg: markStyle?.color || '',
            mbg: markStyle?.backgroundColor || '', mbr: markStyle ? px(markStyle.borderTopLeftRadius) : 0,
        };
    }));
    const playEl = root.querySelector<HTMLButtonElement>('[data-tv-play="1"]');
    const play = playEl ? {
        label: text(playEl), disabled: playEl.disabled, icon: await svgToPng(playEl.querySelector('svg'), '#111111'),
    } : null;
    const soEl = root.querySelector<HTMLButtonElement>('[data-tv-start-over="1"]');
    const soStyle = soEl ? getComputedStyle(soEl) : null;
    const startOver = soEl && visible(soEl) ? {
        w: soEl.getBoundingClientRect().width, h: soEl.getBoundingClientRect().height, disabled: soEl.disabled,
        bg: soStyle ? normColor(soStyle.backgroundColor) : '', bc: soStyle ? normColor(soStyle.borderTopColor) : '',
        br: soStyle ? px(soStyle.borderTopLeftRadius) : 22, icon: await svgToPng(soEl.querySelector('svg'), '#ffffff'),
    } : null;
    const pkEl = root.querySelector<HTMLElement>('.media-details-phone-picker');
    const picker = pkEl && visible(pkEl) ? { label: text(pkEl.querySelector('.truncate') || pkEl), icon: await svgToPng(pkEl.querySelector('svg'), '#ffffff') } : null;
    const chipEls = Array.from(root.querySelectorAll<HTMLElement>('.media-details-action-chips button[data-tv-key]')).filter(visible);
    const chips = await Promise.all(chipEls.map(async (el) => ({
        key: el.getAttribute('data-tv-key') || '',
        label: text(el.querySelector('.media-details-action-label')) || el.getAttribute('aria-label') || '',
        icon: await svgToPng(el.querySelector('svg'), '#ffffff'),
    })));
    const backSvg = root.querySelector<SVGElement>('.media-details-phone-bar-btn svg');
    return {
        surface,
        tint: readPlayerSettings().detailsArtworkTint !== false,
        title: text(root.querySelector('.media-details-phone-bar-title')),
        backIcon: await svgToPng(backSvg, '#ffffff'),
        backdrop: backdropImg ? (backdropImg.currentSrc || backdropImg.src) : '',
        logo: logoEl && logoEl.src ? { url: logoEl.currentSrc || logoEl.src, w: logoRect?.width || 171, h: logoRect?.height || 76, br: logoEl ? px(getComputedStyle(logoEl).borderTopLeftRadius) : 0 } : null,
        tagline: text(tagline), taglineColor: tagline ? cs(tagline).color : '',
        date: text(dateP), dateColor: dateP ? cs(dateP).color : '',
        meta, pills, play, startOver, picker, chips,
        summary: text(root.querySelector('.media-overview-summary')),
        directed: text(root.querySelector('.media-details-phone-directed')),
        directedBottom: (() => { const d = root.querySelector('.media-details-phone-directed') || root.querySelector('.media-overview-summary') || root.querySelector('.media-details-action-chips'); return d ? rel(d, root.getBoundingClientRect().top).top + d.getBoundingClientRect().height : 0; })(),
        blocks: await scrapeBlocks(root, root.getBoundingClientRect().top),
    };
};

/**
 * The title page's own handlers, registered by MediaPlayerDetails on every render. Native taps call these directly
 * instead of clicking the matching web button, so they no longer depend on that button being in the page.
 * A handler is only present while its button would be enabled; anything not registered still falls back to a click.
 */
export type NativeDetailActionKind = 'play' | 'startover' | 'watchlist' | 'watched' | 'rate' | 'trailer';
export type NativeDetailActions = Partial<Record<NativeDetailActionKind, () => void>> & { rateSet?: (stars: number) => void };
let registeredActions: NativeDetailActions | null = null;
export const setNativeDetailActions = (actions: NativeDetailActions | null): void => {
    registeredActions = actions;
};
const directActionKind = (id: string): NativeDetailActionKind | null => {
    if (id === 'play' || id === 'startover') return id;
    if (!id.startsWith('chip:')) return null;
    const kind = id.slice(5).split(':')[0];
    return kind === 'watchlist' || kind === 'watched' || kind === 'rate' || kind === 'trailer' ? kind : null;
};

/**
 * Phone title page drawn natively (NativePhoneDetailsPlugin). The web page keeps running underneath: this reads what
 * it rendered, sends it over, and turns native taps into clicks on the page's own buttons.
 */
export const useNativePhoneDetails = (enabled: boolean, signal: unknown, pending = false): void => {
    // Quiet the web page before the first paint (a layout effect), and while the item is still loading, so it never flashes before native is up.
    useLayoutEffect(() => {
        if (!pending && !enabled) return undefined;
        setWebPageQuiet(true);
        return () => setWebPageQuiet(false);
    }, [pending, enabled]);
    const mountedAt = useRef(typeof performance !== 'undefined' ? performance.now() : 0);
    const lastRef = useRef('');
    const lastSigRef = useRef('');
    const shownRef = useRef(false);

    useEffect(() => {
        if (!enabled) return undefined;
        let timer = 0;
        let cancelled = false;
        const startedAt = Date.now();
        const enabledAt = performance.now();
        let pendingJson = '';
        let pendingSince = 0;
        // Native draws this page: never let the web version paint before native is up. If native has not shown anything
        // after 3s (plugin missing, scrape failing), give the web page back so the screen is never blank.
        setWebPageQuiet(true);
        // With a stored geometry profile for this screen, native can draw from data alone: keep the hidden web page from loading art.
        setWebless(nativeDataEnabled() && hasNativeProfile());
        const safety = window.setTimeout(() => {
            if (!shownRef.current) {
                setWebPageQuiet(false);
                setWebless(false);
            }
        }, 4500);
        const run = async () => {
            if (document.querySelector(OVERLAY) !== null) {
                setWebPageQuiet(false);
                setWebless(false);
                if (shownRef.current) {
                    shownRef.current = false;
                    lastRef.current = '';
                    lastSigRef.current = '';
                    setWebPageQuiet(false);
                    void nativePhoneDetailsHide();
                }
                return;
            }
            // Webless (art already skipped, geometry known): build straight from item data, no read of the hidden page.
            let page: Record<string, any> | null = null;
            let built: Record<string, any> | null = null;
            if (nativeDataEnabled() && isWebless()) {
                try {
                    built = await buildNativePayload();
                } catch {
                    built = null;
                }
            }
            if (!built) {
                page = await scrape();
                if (cancelled || !page) return;
                checkNativeTitleData(page as Parameters<typeof checkNativeTitleData>[0]);
                // A page drawn without art has different sizes: only learn the geometry from a page that has its images.
                if (!isWebless()) captureNativeProfile(page);
                if (nativeDataEnabled()) {
                    try {
                        built = await buildNativePayload();
                    } catch {
                        built = null;
                    }
                }
            }
            if (cancelled) return;
            setWebless(!!built);
            const json = JSON.stringify(built || (nativeFlowEnabled() ? flowify(page as Record<string, any>) : page));
            // Compare with positions rounded to 4px: sub-pixel layout wobble must not rebuild the native page.
            const sig = built ? json : JSON.stringify(page, (_k, v) => (typeof v === 'number' ? Math.round(v / 4) * 4 : v));
            if (sig === lastSigRef.current && shownRef.current) return;
            if (!shownRef.current && !built) {
                // First show: wait until what the page rendered stops changing, so native opens once with the full page
                // instead of an early partial one that is then rebuilt (that read as the page loading twice).
                const now = Date.now();
                if (sig !== pendingJson) {
                    pendingJson = sig;
                    pendingSince = now;
                }
                if (now - pendingSince < 600 && now - startedAt < 3000) {
                    window.clearTimeout(timer);
                    timer = window.setTimeout(() => void run(), 620 - (now - pendingSince));
                    return;
                }
            }
            if (!shownRef.current) {
                // Dev timing: how long from page mount / item ready to the first native show (window.__nativeTiming).
                try { (window as unknown as { __nativeTiming?: unknown }).__nativeTiming = { data: !!built, sinceMount: Math.round(performance.now() - mountedAt.current), sinceEnabled: Math.round(performance.now() - enabledAt) }; } catch { /* ignore */ }
            }
            lastRef.current = json;
            lastSigRef.current = sig;
            shownRef.current = true;
            setWebPageQuiet(true);
            void nativePhoneDetailsShow(json);
        };
        const queue = () => {
            window.clearTimeout(timer);
            timer = window.setTimeout(() => void run(), 120);
        };
        const observer = new MutationObserver(queue);
        observer.observe(document.body, { childList: true, subtree: true, attributes: true, characterData: true });
        // Look settings (corners, text size, accent, font) are root CSS variables / data attributes: scrape again when they change.
        observer.observe(document.documentElement, { attributes: true, attributeFilter: ['style', 'data-accent', 'data-app-font', 'data-flat-ratings'] });
        queue();
        const late = window.setTimeout(queue, 600);
        return () => {
            cancelled = true;
            observer.disconnect();
            window.clearTimeout(timer);
            window.clearTimeout(late);
            window.clearTimeout(safety);
            lastRef.current = '';
            lastSigRef.current = '';
            shownRef.current = false;
            setWebPageQuiet(false);
            setWebless(false);
            void nativePhoneDetailsHide();
        };
    }, [enabled, signal]);

    useEffect(() => {
        if (!enabled) return undefined;
        return onNativePhoneDetailsAction((id) => {
            if (id.startsWith('sheet:')) {
                // A native sheet (rating stars) reports back; closing it needs nothing.
                if (id.startsWith('sheet:rate:')) registeredActions?.rateSet?.(Number(id.slice(11)) || 0);
                return;
            }
            const direct = directActionKind(id);
            const handler = direct ? registeredActions?.[direct] : undefined;
            if (handler) {
                handler();
                return;
            }
            const root = document.querySelector<HTMLElement>(PAGE);
            if (!root) return;
            let target: HTMLElement | null = null;
            if (id === 'back') target = root.querySelector('.media-details-phone-bar-btn');
            else if (id.startsWith('ep:')) target = (Array.from(root.querySelectorAll<HTMLElement>('.media-details-episodes .phone-episode-row')).filter((e) => { const r = e.getBoundingClientRect(); return r.width > 1 && r.height > 1; }))[Number(id.slice(3))] || null;
            else if (id === 'swipe:next' || id === 'swipe:prev') { window.dispatchEvent(new CustomEvent('sp-episode-swipe', { detail: id.slice(6) })); return; }
            else if (id === 'picker') target = root.querySelector('.media-details-phone-picker');
            else if (id === 'startover') target = root.querySelector('[data-tv-start-over="1"]');
            else if (id === 'play') target = root.querySelector('[data-tv-play="1"]');
            else if (id.startsWith('chip:')) target = root.querySelector(`[data-tv-key="${CSS.escape(id.slice(5))}"]`);
            else if (id.startsWith('item:')) {
                const [, rail, item] = id.split(':');
                target = railTargets(root)[Number(rail)]?.[Number(item)] || null;
            }
            target?.click();
        });
    }, [enabled]);
};
