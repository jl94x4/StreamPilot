import React, { useEffect, useState } from 'react';
import {
    isNativeHomeSupported,
    nativeDetailRailFocus,
    nativeLibManagerHide,
    nativeLibManagerSet,
    onNativeHomeEvent,
} from '../plex-client/nativeHome';
import { mirrorNativeCardFocus } from '../plex-client/useTvRemote';
import { PERF_FLAGS_EVENT, readPerfFlags } from './PlayerPerfOverlay';
import { svgPaths } from './nativeScan';
import { nativeRectVw } from '../shared/ui';

/**
 * Android TV "All libraries" panel: drawn by NativeLibManager. The web panel stays mounted (invisible, laid out,
 * focusable) and stays the source of truth: its measured boxes, text and icons are sent down, and a native press
 * clicks the matching web button, so the hearts, the reordering and the saving behave exactly as before.
 * Renders nothing.
 */

const ROOT = '[data-tv-library-manager="1"]';
const PREFIX = 'lm~';

const num = (value: string | null | undefined, fallback: number) => {
    const n = Number.parseFloat(String(value || ''));
    return Number.isFinite(n) ? n : fallback;
};
/** The element's text with a line break wherever the page wrapped it, so the native copy breaks at the same words. */
const wrapped = (el: HTMLElement): string => {
    const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
    const lines: string[] = [];
    let current = '';
    let lastTop = Number.NaN;
    const range = document.createRange();
    for (let node = walker.nextNode(); node; node = walker.nextNode()) {
        const text = node.textContent || '';
        for (let i = 0; i < text.length; i += 1) {
            range.setStart(node, i);
            range.setEnd(node, i + 1);
            const rect = range.getClientRects()[0];
            if (rect && rect.width > 0) {
                if (Number.isFinite(lastTop) && Math.abs(rect.top - lastTop) > rect.height * 0.6) {
                    lines.push(current.trim());
                    current = '';
                }
                lastTop = rect.top;
            }
            current += text[i];
        }
    }
    lines.push(current.trim());
    return lines.filter(Boolean).join(String.fromCharCode(10));
};

const f = (n: number) => Math.round(n * 100) / 100;
const clean = (value: string | null | undefined) => String(value || '').replace(/\s+/g, ' ').trim();

const argb = (value: string): number => {
    const m = String(value || '').match(/rgba?\(([^)]+)\)/);
    if (!m) return 0;
    const parts = m[1].split(/[ ,/]+/).filter(Boolean).map(Number);
    if (parts.length < 3 || parts.some((n) => !Number.isFinite(n))) return 0;
    const a = Math.round((parts.length > 3 ? parts[3] : 1) * 255);
    if (a <= 0) return 0;
    return ((a << 24) | (parts[0] << 16) | (parts[1] << 8) | parts[2]) | 0;
};

/** Visual size over layout size: the page's zoom, so CSS lengths can be put in the same units as the measured boxes. */
const visualScale = (el: HTMLElement, r: DOMRect) => {
    const h = el.offsetHeight;
    if (h > 0 && r.height > 0) return r.height / h;
    const w = el.offsetWidth;
    return w > 0 && r.width > 0 ? r.width / w : 1;
};

export const NativeLibManagerBridge: React.FC = () => {
    const [flag, setFlag] = useState(() => readPerfFlags().nativeHome);
    useEffect(() => {
        const onFlags = () => setFlag(readPerfFlags().nativeHome);
        window.addEventListener(PERF_FLAGS_EVENT, onFlags);
        return () => window.removeEventListener(PERF_FLAGS_EVENT, onFlags);
    }, []);
    const on = flag && isNativeHomeSupported() && document.documentElement.dataset.tv === '1';

    useEffect(() => {
        if (!on) return undefined;
        const html = document.documentElement;
        let frame = 0;
        let last = '';
        let sentOnce = false;
        let timer = 0;
        let mirroring = '';
        let mirroringAt = 0;

        const rootEl = () => document.querySelector<HTMLElement>(ROOT);
        const buttons = () => Array.from(rootEl()?.querySelectorAll<HTMLElement>('[data-tv-key]') || []);
        const twinOf = (key: string) => buttons().find((el) => el.getAttribute('data-tv-key') === key) || null;

        const scan = () => {
            const root = rootEl();
            if (!root) return null;
            const rr = root.getBoundingClientRect();
            if (rr.width < 2) return null;
            const rvs = visualScale(root, rr);
            const rcs = getComputedStyle(root);
            // The scrolling list: what leaves its box is clipped, as on the page.
            const list = root.querySelector<HTMLElement>('.overflow-y-auto');
            const lr = list?.getBoundingClientRect();
            const inList = (el: HTMLElement) => !!list && list.contains(el);
            const texts: Array<Record<string, unknown>> = [];
            const lines: Array<Record<string, unknown>> = [];
            const btns: Array<Record<string, unknown>> = [];
            const push = (el: HTMLElement | null, extra: Record<string, unknown> = {}) => {
                if (!el) return;
                const text = clean(el.textContent);
                if (!text) return;
                const r = el.getBoundingClientRect();
                const cs = getComputedStyle(el);
                const vs = visualScale(el, r);
                const size = num(cs.fontSize, 16) * vs;
                const lined = r.height > num(cs.lineHeight, size * 1.25) * vs * 1.5 ? wrapped(el) : text;
                const lhRaw = num(cs.lineHeight, 0);
                texts.push({
                    t: lined,
                    x: f(r.left), y: f(r.top), w: f(r.width + 8), h: f(r.height),
                    s: f(size),
                    lh: lhRaw > 0 ? f(lhRaw * vs) : f(size * 1.25),
                    wt: Math.round(num(cs.fontWeight, 400)),
                    c: argb(cs.color),
                    sp: f(num(cs.letterSpacing, 0) / Math.max(1, num(cs.fontSize, 16))),
                    up: cs.textTransform === 'uppercase',
                    cl: inList(el),
                    ...extra,
                });
            };
            push(root.querySelector<HTMLElement>('h2'));
            const hint = root.querySelector<HTMLElement>('h2')?.nextElementSibling as HTMLElement | null;
            push(hint);
            push(hint?.nextElementSibling as HTMLElement | null);
            root.querySelectorAll<HTMLElement>('h3').forEach((h) => {
                push(h);
                const row = h.parentElement;
                row?.querySelectorAll<HTMLElement>('.h-px').forEach((rule) => {
                    const r = rule.getBoundingClientRect();
                    lines.push({ x: f(r.left), y: f(r.top), w: f(r.width), h: Math.max(0.5, f(r.height)), c: argb(getComputedStyle(rule).backgroundColor), cl: true });
                });
                row?.querySelectorAll<HTMLElement>('span').forEach((s) => push(s, { off: true }));
            });
            buttons().forEach((btn) => {
                const key = btn.getAttribute('data-tv-key') || '';
                const r = btn.getBoundingClientRect();
                const cs = getComputedStyle(btn);
                const vs = visualScale(btn, r);
                const span = btn.querySelector<HTMLElement>('span');
                const sr = span?.getBoundingClientRect();
                const shapes = Array.from(btn.querySelectorAll<SVGElement>('svg')).map((svg) => {
                    const gr = svg.getBoundingClientRect();
                    const vb = (svg.getAttribute('viewBox') || '0 0 24 24').split(/\s+/).map(Number);
                    const scs = getComputedStyle(svg);
                    return {
                        d: svgPaths(svg),
                        x: f(gr.left), y: f(gr.top), w: f(gr.width), h: f(gr.height),
                        c: argb(scs.color),
                        sw: num(svg.getAttribute('stroke-width'), 2),
                        vb: vb[2] || 24,
                        fill: (svg.getAttribute('fill') || scs.fill || 'none') !== 'none' && scs.fill !== 'none',
                    };
                });
                const sz = span ? num(getComputedStyle(span).fontSize, 14) * visualScale(span, sr as DOMRect) : 0;
                btns.push({
                    k: key,
                    t: span ? clean(span.textContent) : '',
                    x: f(r.left), y: f(r.top), w: f(r.width), h: f(r.height),
                    rad: f(num(cs.borderTopLeftRadius, 0) * vs),
                    bg: argb(cs.backgroundColor),
                    bc: argb(cs.borderTopColor),
                    bw: f(num(cs.borderTopWidth, 0) * vs),
                    dis: (btn as HTMLButtonElement).disabled === true || btn.getAttribute('aria-disabled') === 'true',
                    op: num(cs.opacity, 1),
                    c: span ? argb(getComputedStyle(span).color) : argb(cs.color),
                    s: f(sz),
                    wt: span ? Math.round(num(getComputedStyle(span).fontWeight, 700)) : 700,
                    lx: sr ? f(sr.left) : f(r.left),
                    lw: sr ? f(sr.width) : f(r.width),
                    sh: shapes,
                    cl: inList(btn),
                });
            });
            return {
                vw: nativeRectVw(),
                panel: {
                    x: f(rr.left), y: f(rr.top), w: f(rr.width), h: f(rr.height),
                    rad: f(num(rcs.borderTopLeftRadius, 0) * rvs),
                    bg: argb(rcs.backgroundColor),
                    bc: argb(rcs.borderTopColor),
                    bw: f(num(rcs.borderTopWidth, 0) * rvs),
                },
                clip: lr ? { x: f(lr.left), y: f(lr.top), w: f(lr.width), h: f(lr.height) } : null,
                texts,
                lines,
                btns,
            };
        };

        const tick = () => {
            frame = 0;
            const data = scan();
            if (!data) return;
            const payload = JSON.stringify(data);
            if (payload !== last) {
                last = payload;
                nativeLibManagerSet(payload);
            }
            if (!sentOnce) {
                sentOnce = true;
                html.dataset.nativeLibmgr = '1';
                const first = buttons().find((el) => !(el as HTMLButtonElement).disabled && el.getAttribute('data-tv-key') !== 'lib-manager-close');
                const key = first?.getAttribute('data-tv-key') || '';
                if (key) {
                    const give = (tries: number) => {
                        void nativeDetailRailFocus(`${PREFIX}${key}`).then((found) => {
                            if (found || tries <= 1) return;
                            window.setTimeout(() => give(tries - 1), 120);
                        });
                    };
                    give(12);
                }
            }
        };
        function queue() {
            if (!frame) frame = window.requestAnimationFrame(tick);
        }

        const root = rootEl();
        const observer = new MutationObserver(queue);
        if (root) observer.observe(root, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ['class', 'disabled', 'aria-pressed', 'data-tv-key'] });
        const resize = typeof ResizeObserver === 'function' && root ? new ResizeObserver(queue) : null;
        if (resize && root) resize.observe(root);
        window.addEventListener('resize', queue);
        root?.addEventListener('scroll', queue, true);
        const settle = [0, 150, 500, 1200].map((ms) => window.setTimeout(queue, ms));
        timer = window.setInterval(queue, 1500);

        const mine = (data: { key?: string }) => {
            const key = String(data.key || '');
            return key.startsWith(PREFIX) ? key.slice(PREFIX.length) : '';
        };
        const offFocus = onNativeHomeEvent('railFocus', (data) => {
            const key = mine(data);
            const el = key ? twinOf(key) : null;
            if (!el) return;
            mirroring = key;
            mirroringAt = Date.now();
            mirrorNativeCardFocus(el);
        });
        const offOpen = onNativeHomeEvent('railOpen', (data) => {
            const key = mine(data);
            const el = key ? twinOf(key) : null;
            if (!el) return;
            if (Date.now() - mirroringAt > 400 || mirroring !== key) mirrorNativeCardFocus(el);
            el.click();
            queue();
        });
        const offActivity = onNativeHomeEvent('railActivity', () => {
            if (!sentOnce) return;
            window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Unidentified', keyCode: 0, cancelable: true }));
        });

        queue();

        return () => {
            delete html.dataset.nativeLibmgr;
            window.clearInterval(timer);
            if (frame) window.cancelAnimationFrame(frame);
            settle.forEach((id) => window.clearTimeout(id));
            window.removeEventListener('resize', queue);
            root?.removeEventListener('scroll', queue, true);
            observer.disconnect();
            resize?.disconnect();
            offFocus();
            offOpen();
            offActivity();
            nativeLibManagerHide();
        };
    }, [on]);

    return null;
};
