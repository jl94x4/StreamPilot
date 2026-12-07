import React, { useEffect } from 'react';
import { nativePhoneEmptyHide, nativePhoneEmptySet } from '../plex-client/nativePhoneHome';

/** "rgb(r, g, b)" / "rgba(r, g, b, a)" as a signed ARGB int (what Java's Color takes). */
const argb = (css: string): number => {
    const m = css.match(/rgba?\(([^)]+)\)/);
    if (!m) return 0;
    const [r, g, b, a] = m[1].split(/[\s,/]+/).filter(Boolean).map(Number);
    return ((Math.round((a ?? 1) * 255) & 255) << 24 | (r & 255) << 16 | (g & 255) << 8 | (b & 255)) | 0;
};

/**
 * Android phone empty / notice panels (`.sp-empty`: the shared emptyState markup): the box, border and the title / body text
 * are drawn by NativePhoneHome from the web layout's measurements. The web panel stays laid out (hidden; an icon inside it
 * stays visible) and keeps owning the copy and the geometry. Renders nothing.
 */
export const NativePhoneEmptyBridge: React.FC = () => {
    useEffect(() => {
        const root = document.documentElement;
        let frame = 0;
        let last = '';
        let shown = false;
        const send = () => {
            frame = 0;
            const dpr = window.devicePixelRatio || 1;
            const vh = window.innerHeight;
            const boxes: unknown[] = [];
            const texts: unknown[] = [];
            document.querySelectorAll<HTMLElement>('.sp-empty').forEach((box) => {
                const r = box.getBoundingClientRect();
                if (r.width < 2 || r.height < 2 || r.bottom < 0 || r.top > vh) return;
                const cs = getComputedStyle(box);
                boxes.push({
                    x: r.left * dpr, y: r.top * dpr, w: r.width * dpr, h: r.height * dpr,
                    r: (Number.parseFloat(cs.borderTopLeftRadius) || 0) * dpr,
                    fill: argb(cs.backgroundColor),
                    stroke: argb(cs.borderTopColor),
                    sw: (Number.parseFloat(cs.borderTopWidth) || 0) * dpr,
                });
                box.querySelectorAll<HTMLElement>('.sp-empty-title, .sp-empty-body').forEach((el) => {
                    const tr = el.getBoundingClientRect();
                    const text = (el.textContent || '').trim();
                    if (!text || tr.width < 2) return;
                    const ts = getComputedStyle(el);
                    texts.push({
                        x: tr.left * dpr, y: tr.top * dpr, w: tr.width * dpr, h: tr.height * dpr,
                        t: text,
                        size: (Number.parseFloat(ts.fontSize) || 16) * dpr,
                        weight: Number.parseInt(ts.fontWeight, 10) || 400,
                        color: argb(ts.color),
                    });
                });
            });
            if (!boxes.length) {
                if (shown) {
                    shown = false;
                    last = '';
                    root.removeAttribute('data-native-empty');
                    nativePhoneEmptyHide();
                }
                return;
            }
            const sig = JSON.stringify({ boxes, texts });
            if (sig === last) return;
            last = sig;
            shown = true;
            root.setAttribute('data-native-empty', '1');
            nativePhoneEmptySet(sig);
        };
        const queue = () => {
            if (!frame) frame = window.requestAnimationFrame(send);
        };
        const observer = new MutationObserver(queue);
        observer.observe(document.body, { childList: true, subtree: true, characterData: true });
        window.addEventListener('scroll', queue, true);
        window.addEventListener('resize', queue);
        queue();
        return () => {
            if (frame) window.cancelAnimationFrame(frame);
            observer.disconnect();
            window.removeEventListener('scroll', queue, true);
            window.removeEventListener('resize', queue);
            root.removeAttribute('data-native-empty');
            nativePhoneEmptyHide();
        };
    }, []);
    return null;
};
