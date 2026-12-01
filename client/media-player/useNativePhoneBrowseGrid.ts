import { useEffect, useRef, useState } from 'react';
import { nativePhoneGridHide, nativePhoneGridShow, onNativePhoneGridEvent } from '../plex-client/nativePhoneHome';
import { nativeCardImage } from './nativeHomePayload';
import { isMusicPlayerItem, progressPercent } from './playerUtils';
import type { PlayerItem } from './types';

type Options = {
    /** Phone, native phone screens on, supported. */
    enabled: boolean;
    /** The Browse tab is showing. */
    active: boolean;
    loading: boolean;
    error: boolean;
    items: PlayerItem[];
    square: boolean;
    subtitle: (item: PlayerItem) => string;
    /** Changes when a different library / sort starts: the grid goes back to the top. */
    resetKey: string;
    onOpenItem: (item: PlayerItem) => void;
};

const GRID = '[data-tv-browse-grid="1"]';

/** Scrollable ancestor of the page's own grid: held still while the native grid is up. */
const scrollParent = (el: HTMLElement | null): HTMLElement | null => {
    let node = el?.parentElement || null;
    while (node) {
        const overflow = getComputedStyle(node).overflowY;
        if ((overflow === 'auto' || overflow === 'scroll') && node.scrollHeight > node.clientHeight) return node;
        node = node.parentElement;
    }
    return null;
};

/**
 * Phone Library browse grid drawn natively (NativePhoneGridView) below the page's header. The page keeps its own
 * hidden copy and still does the paging: the native grid only reports that the end is near.
 */
export const useNativePhoneBrowseGrid = ({ enabled, active, loading, error, items, square, subtitle, resetKey, onOpenItem }: Options): boolean => {
    const [navOpen, setNavOpen] = useState(false);
    useEffect(() => {
        if (!enabled) return undefined;
        const read = () => setNavOpen(Boolean(document.querySelector('.player-phone-nav-panel')));
        const observer = new MutationObserver(read);
        observer.observe(document.body, { childList: true, subtree: true });
        read();
        return () => observer.disconnect();
    }, [enabled]);
    const showing = enabled && active && !loading && !error && !navOpen && items.length > 0;
    const itemsRef = useRef(items);
    itemsRef.current = items;
    const openRef = useRef(onOpenItem);
    openRef.current = onOpenItem;
    const subRef = useRef(subtitle);
    subRef.current = subtitle;
    const lastKeyRef = useRef('');
    const lockedRef = useRef<{ el: HTMLElement; overflow: string } | null>(null);

    const unlock = () => {
        const locked = lockedRef.current;
        if (!locked) return;
        locked.el.style.overflowY = locked.overflow;
        lockedRef.current = null;
    };

    useEffect(() => {
        if (!showing) {
            if (enabled) void nativePhoneGridHide();
            unlock();
            return undefined;
        }
        const draw = () => {
            const grid = document.querySelector<HTMLElement>(GRID);
            if (!grid) return;
            if (!lockedRef.current) {
                const scroller = scrollParent(grid);
                if (scroller) {
                    scroller.scrollTop = 0;
                    lockedRef.current = { el: scroller, overflow: scroller.style.overflowY };
                    scroller.style.overflowY = 'hidden';
                }
            }
            const top = Math.round(grid.getBoundingClientRect().top * (window.devicePixelRatio || 1));
            const json = JSON.stringify({
                square,
                items: itemsRef.current.map((item) => ({
                    key: String(item.ratingKey || ''),
                    img: nativeCardImage(item, square ? 'square' : '2/3'),
                    title: item.title || '',
                    sub: subRef.current(item),
                    progress: isMusicPlayerItem(item) ? 0 : Math.round(progressPercent(item)) / 100,
                })),
            });
            const reset = lastKeyRef.current !== resetKey;
            lastKeyRef.current = resetKey;
            void nativePhoneGridShow(json, top, reset);
        };
        draw();
        // The header may still be laying out: measure again once it has.
        const timer = window.setTimeout(draw, 300);
        return () => window.clearTimeout(timer);
    }, [showing, enabled, items, square, resetKey]);

    useEffect(() => {
        if (!enabled) return undefined;
        const offOpen = onNativePhoneGridEvent('gridOpen', (data) => {
            const item = itemsRef.current.find((candidate) => String(candidate.ratingKey || '') === data.key);
            if (item) openRef.current(item);
        });
        const offEnd = onNativePhoneGridEvent('gridEnd', () => {
            window.dispatchEvent(new CustomEvent('smp-browse-need-more'));
        });
        return () => {
            offOpen();
            offEnd();
            void nativePhoneGridHide();
            unlock();
        };
    }, [enabled]);

    return showing;
};
