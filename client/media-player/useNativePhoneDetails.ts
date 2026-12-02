import { useEffect, useRef } from 'react';
import { nativePhoneDetailsHide, nativePhoneDetailsShow, onNativePhoneDetailsAction } from '../plex-client/nativePhoneDetails';

/** Anything the web page opens on top (menus, pickers, dialogs): the native page steps aside so it shows. */
const OVERLAY = '[data-tv-item-menu="1"], [data-tv-select-menu="1"], [data-tv-resume-dialog="1"], [data-tv-version-dialog="1"], [data-tv-track-dialog="1"], [data-native-player-open="1"], [role="dialog"], .player-phone-sheet, [data-player-mobile-context], .fixed.inset-0[class*="z-["]';

const PAGE = '.media-details-page';

const pngCache = new Map<string, string>();

/** A page icon drawn to a PNG (3x) in the given colour, so native shows the very same glyph. */
const svgToPng = (svg: SVGElement | null, color: string): Promise<string> => {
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

/** What the title page shows right now, as the native page needs it. Null until the page is on screen. */
const scrape = async (): Promise<Record<string, unknown> | null> => {
    const root = document.querySelector<HTMLElement>(PAGE);
    if (!root) return null;
    const cs = (el: Element) => getComputedStyle(el);
    const surface = cs(root).getPropertyValue('--tv-details-surface').trim() || '7 8 12';
    const backdropImg = Array.from(root.querySelectorAll<HTMLImageElement>('.media-details-hero-backdrop img')).filter((img) => img.currentSrc || img.src).pop();
    const logoEl = root.querySelector<HTMLImageElement>('img.media-details-clearlogo');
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
    const chipEls = Array.from(root.querySelectorAll<HTMLElement>('.media-details-action-chips button[data-tv-key]')).filter(visible);
    const chips = await Promise.all(chipEls.map(async (el) => ({
        key: el.getAttribute('data-tv-key') || '',
        label: text(el.querySelector('.media-details-action-label')) || el.getAttribute('aria-label') || '',
        icon: await svgToPng(el.querySelector('svg'), '#ffffff'),
    })));
    const backSvg = root.querySelector<SVGElement>('.media-details-phone-bar-btn svg');
    return {
        surface,
        title: text(root.querySelector('.media-details-phone-bar-title')),
        backIcon: await svgToPng(backSvg, '#ffffff'),
        backdrop: backdropImg ? (backdropImg.currentSrc || backdropImg.src) : '',
        logo: logoEl && logoEl.src ? { url: logoEl.currentSrc || logoEl.src, w: logoRect?.width || 171, h: logoRect?.height || 76 } : null,
        tagline: text(tagline), taglineColor: tagline ? cs(tagline).color : '',
        date: text(dateP), dateColor: dateP ? cs(dateP).color : '',
        meta, pills, play, chips,
        summary: text(root.querySelector('.media-overview-summary')),
        directed: text(root.querySelector('.media-details-phone-directed')),
    };
};

/**
 * Phone title page drawn natively (NativePhoneDetailsPlugin). The web page keeps running underneath: this reads what
 * it rendered, sends it over, and turns native taps into clicks on the page's own buttons.
 */
export const useNativePhoneDetails = (enabled: boolean, signal: unknown): void => {
    const lastRef = useRef('');
    const shownRef = useRef(false);

    useEffect(() => {
        if (!enabled) return undefined;
        let timer = 0;
        let cancelled = false;
        const run = async () => {
            if (document.querySelector(OVERLAY) !== null) {
                if (shownRef.current) {
                    shownRef.current = false;
                    lastRef.current = '';
                    void nativePhoneDetailsHide();
                }
                return;
            }
            const page = await scrape();
            if (cancelled || !page) return;
            const json = JSON.stringify(page);
            if (json === lastRef.current && shownRef.current) return;
            lastRef.current = json;
            shownRef.current = true;
            void nativePhoneDetailsShow(json);
        };
        const queue = () => {
            window.clearTimeout(timer);
            timer = window.setTimeout(() => void run(), 120);
        };
        const observer = new MutationObserver(queue);
        observer.observe(document.body, { childList: true, subtree: true, attributes: true, characterData: true });
        queue();
        const late = window.setTimeout(queue, 600);
        return () => {
            cancelled = true;
            observer.disconnect();
            window.clearTimeout(timer);
            window.clearTimeout(late);
            lastRef.current = '';
            shownRef.current = false;
            void nativePhoneDetailsHide();
        };
    }, [enabled, signal]);

    useEffect(() => {
        if (!enabled) return undefined;
        return onNativePhoneDetailsAction((id) => {
            const root = document.querySelector<HTMLElement>(PAGE);
            if (!root) return;
            let target: HTMLElement | null = null;
            if (id === 'back') target = root.querySelector('.media-details-phone-bar-btn');
            else if (id === 'play') target = root.querySelector('[data-tv-play="1"]');
            else if (id.startsWith('chip:')) target = root.querySelector(`[data-tv-key="${CSS.escape(id.slice(5))}"]`);
            target?.click();
        });
    }, [enabled]);
};
