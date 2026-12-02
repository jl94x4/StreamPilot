import { useEffect, useRef, useState } from 'react';
import { nativePhoneGridHide, nativePhoneGridShow, onNativePhoneGridEvent } from '../plex-client/nativePhoneHome';
import { nativeCardImage } from './nativeHomePayload';
import { isMusicPlayerItem, progressPercent } from './playerUtils';
import { readPlayerSettings } from './playerSettings';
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
    /** The accent-coloured premiere line under a poster (New Season setting). */
    note?: (item: PlayerItem) => string;
    /** Changes when a different library / sort starts: the grid goes back to the top. */
    resetKey: string;
    onOpenItem: (item: PlayerItem) => void;
    /** Long press on a native cell: the page opens its item menu (the native grid has no web posters in front of it). */
    onLongPress?: (item: PlayerItem) => void;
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

/** The page's header blocks (title, tabs, sort / filters) that sit above the grid: they slide up as the native grid scrolls. */
const headerBlocks = (): HTMLElement[] => {
    const layout = document.querySelector<HTMLElement>('[data-tv-browse-layout="1"]');
    const out: HTMLElement[] = [];
    let node: HTMLElement | null = layout;
    while (node && node.parentElement) {
        const parent: HTMLElement = node.parentElement;
        let sibling = parent.firstElementChild as HTMLElement | null;
        while (sibling && sibling !== node) {
            out.push(sibling);
            sibling = sibling.nextElementSibling as HTMLElement | null;
        }
        if (parent.matches('[data-tv-library-scroll="1"], #' + 'player-scroll') || parent === document.body) break;
        node = parent;
    }
    // The fixed phone top bar can live inside one of these blocks: a transformed ancestor would carry it along, so slide that block's other children instead.
    const topbar = document.querySelector<HTMLElement>('.player-phone-topbar');
    const expand = (el: HTMLElement): HTMLElement[] => {
        if (!topbar || !el.contains(topbar) || el === topbar) return el === topbar ? [] : [el];
        return (Array.from(el.children) as HTMLElement[]).flatMap(expand);
    };
    return out.flatMap(expand);
};

const slideHeader = (cssPx: number) => {
    const value = cssPx > 0.5 ? `translate3d(0, ${-cssPx}px, 0)` : '';
    // Header content that spills right (the tab row, the title count) must not show over the A-Z strip.
    const alpha = document.querySelector<HTMLElement>('[data-tv-alpha="1"]');
    const left = alpha ? alpha.getBoundingClientRect().left : 0;
    const strip = left > 0 ? Math.max(0, window.innerWidth - left) : 0;
    const clip = cssPx > 0.5 && strip > 0 ? `inset(0 ${strip}px 0 0)` : '';
    headerBlocks().forEach((el) => {
        if (el.style.transform !== value) el.style.transform = value;
        if (el.style.clipPath !== clip) el.style.clipPath = clip;
    });
};

/**
 * Phone Library browse grid drawn natively (NativePhoneGridView) below the page's header. The page keeps its own
 * hidden copy and still does the paging: the native grid only reports that the end is near.
 */
export const useNativePhoneBrowseGrid = ({ enabled, active, loading, error, items, square, subtitle, resetKey, onOpenItem, onLongPress, note }: Options): boolean => {
    const [navOpen, setNavOpen] = useState(false);
    useEffect(() => {
        if (!enabled) return undefined;
        const read = () => setNavOpen(Boolean(document.querySelector('.player-phone-nav-panel, [data-tv-item-menu="1"], [role="dialog"]')));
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
    const longRef = useRef(onLongPress);
    longRef.current = onLongPress;
    const noteRef = useRef(note);
    noteRef.current = note;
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
            slideHeader(0);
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
            const dpr = window.devicePixelRatio || 1;
            // Transforms do not move layout, so the measurements below hold while the header is slid up.
            const top = Math.round(grid.getBoundingClientRect().top * dpr);
            // The web A-Z bar stays visible and live in its own strip to the right of the grid.
            const alpha = document.querySelector<HTMLElement>('[data-tv-alpha="1"]');
            const alphaLeft = alpha ? alpha.getBoundingClientRect().left : 0;
            const right = alphaLeft > 0 ? Math.max(0, Math.round((window.innerWidth - alphaLeft) * dpr)) : 0;
            const bar = document.querySelector<HTMLElement>('.player-phone-topbar');
            const collapse = Math.max(0, top - Math.round((bar ? bar.getBoundingClientRect().bottom : 0) * dpr));
            const json = JSON.stringify({
                square,
                items: itemsRef.current.map((item) => ({
                    key: String(item.ratingKey || ''),
                    img: nativeCardImage(item, square ? 'square' : '2/3'),
                    title: item.title || '',
                    note: noteRef.current?.(item) || '',
                    sub: subRef.current(item),
                    progress: isMusicPlayerItem(item) ? 0 : Math.round(progressPercent(item)) / 100,
                    watched: item.watched === true && !isMusicPlayerItem(item),
                    tick: item.type === 'episode' ? 'top-right' : readPlayerSettings().watchedTickPosition,
                })),
            });
            const reset = lastKeyRef.current !== resetKey;
            lastKeyRef.current = resetKey;
            void nativePhoneGridShow(json, top, right, collapse, reset);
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
        const offLong = onNativePhoneGridEvent('gridLongPress', (data) => {
            const item = itemsRef.current.find((candidate) => String(candidate.ratingKey || '') === data.key);
            if (item) longRef.current?.(item);
        });
        const offEnd = onNativePhoneGridEvent('gridEnd', () => {
            window.dispatchEvent(new CustomEvent('smp-browse-need-more'));
        });
        const offScroll = onNativePhoneGridEvent('gridScroll', (data) => {
            slideHeader(Number(data.key || 0) / (window.devicePixelRatio || 1));
        });
        return () => {
            offOpen();
            offLong();
            offEnd();
            offScroll();
            slideHeader(0);
            void nativePhoneGridHide();
            unlock();
        };
    }, [enabled]);

    return showing;
};
