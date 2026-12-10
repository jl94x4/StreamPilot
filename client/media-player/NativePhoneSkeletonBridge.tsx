import React, { useEffect } from 'react';
import { nativePhoneSkeletonHide, nativePhoneSkeletonSet } from '../plex-client/nativePhoneHome';

const SELECTOR = '.skeleton-base';

/**
 * Android phone loading placeholders: every web `.skeleton-base` block is measured and the same rounded rects are drawn by
 * NativePhoneHome above the page (the phone skeleton is static: no shimmer). The web blocks stay laid out (invisible) so
 * every screen keeps its own skeleton markup and layout. Renders nothing.
 */
export const NativePhoneSkeletonBridge: React.FC = () => {
    useEffect(() => {
        const root = document.documentElement;
        let frame = 0;
        let last = '';
        let shown = false;
        const send = () => {
            frame = 0;
            const dpr = window.devicePixelRatio || 1;
            const vh = window.innerHeight;
            const rects: number[][] = [];
            document.querySelectorAll<HTMLElement>(SELECTOR).forEach((el) => {
                const r = el.getBoundingClientRect();
                if (r.width < 2 || r.height < 2 || r.bottom < 0 || r.top > vh) return;
                const radius = Number.parseFloat(getComputedStyle(el).borderTopLeftRadius) || 0;
                rects.push([
                    Math.round(r.left * dpr), Math.round(r.top * dpr),
                    Math.round(r.width * dpr), Math.round(r.height * dpr),
                    Math.round(Math.min(radius, r.height / 2) * dpr),
                ]);
            });
            if (!rects.length) {
                if (shown) {
                    shown = false;
                    last = '';
                    root.removeAttribute('data-native-skel');
                    nativePhoneSkeletonHide();
                }
                return;
            }
            const sig = JSON.stringify(rects);
            if (sig === last) return;
            last = sig;
            shown = true;
            root.setAttribute('data-native-skel', '1');
            nativePhoneSkeletonSet(sig);
        };
        const queue = () => {
            if (!frame) frame = window.requestAnimationFrame(send);
        };
        const observer = new MutationObserver(queue);
        observer.observe(document.body, { childList: true, subtree: true });
        window.addEventListener('scroll', queue, true);
        window.addEventListener('resize', queue);
        queue();
        return () => {
            if (frame) window.cancelAnimationFrame(frame);
            observer.disconnect();
            window.removeEventListener('scroll', queue, true);
            window.removeEventListener('resize', queue);
            root.removeAttribute('data-native-skel');
            nativePhoneSkeletonHide();
        };
    }, []);
    return null;
};
