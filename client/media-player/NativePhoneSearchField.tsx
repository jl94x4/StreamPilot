import React, { useEffect, useRef } from 'react';
import {
    nativePhoneSearchFieldHide,
    nativePhoneSearchFieldSet,
    onNativePhoneSearchText,
} from '../plex-client/nativePhoneHome';

/** Window event the page fires to put the cursor in the native box (the web input cannot take it: it is invisible). */
export const PHONE_SEARCH_FOCUS_EVENT = 'player-phone-search-focus';

const accentOf = (): string => {
    const raw = getComputedStyle(document.documentElement).getPropertyValue('--color-plex').trim() || '245 245 245';
    const [r, g, b] = raw.split(/[\s,]+/).map((n) => Math.max(0, Math.min(255, Number.parseInt(n, 10) || 0)));
    const hex = (n: number) => n.toString(16).padStart(2, '0');
    return `#${hex(r ?? 245)}${hex(g ?? 245)}${hex(b ?? 245)}`;
};

/**
 * Android phone search box: the field, its magnifier and the typing are drawn by NativePhoneHome. The web input stays
 * laid out (invisible) and is only the measuring stick: its rect places the native box, and every edit made there
 * is written back through [onChange]. Renders nothing.
 */
export const NativePhoneSearchField: React.FC<{
    inputId: string;
    query: string;
    placeholder: string;
    visible: boolean;
    onChange: (value: string) => void;
}> = ({ inputId, query, placeholder, visible, onChange }) => {
    const queryRef = useRef(query);
    queryRef.current = query;
    const placeholderRef = useRef(placeholder);
    placeholderRef.current = placeholder;
    const focusRef = useRef(false);
    const sendRef = useRef<() => void>(() => undefined);

    useEffect(() => {
        if (!visible) {
            nativePhoneSearchFieldHide();
            return undefined;
        }
        let frame = 0;
        let last = '';
        const send = () => {
            frame = 0;
            const input = document.getElementById(inputId);
            if (!input) return;
            const r = input.getBoundingClientRect();
            if (r.width < 2 || r.height < 2) return;
            const dpr = window.devicePixelRatio || 1;
            const focus = focusRef.current;
            const opts = {
                x: Math.round(r.left * dpr),
                y: Math.round(r.top * dpr),
                w: Math.round(r.width * dpr),
                h: Math.round(r.height * dpr),
                text: queryRef.current,
                placeholder: placeholderRef.current,
                accent: accentOf(),
                focus,
            };
            focusRef.current = false;
            const sig = JSON.stringify(opts);
            if (sig === last) return;
            last = sig;
            nativePhoneSearchFieldSet(opts);
        };
        const queue = () => {
            if (!frame) frame = window.requestAnimationFrame(send);
        };
        sendRef.current = queue;
        const input = document.getElementById(inputId);
        const resize = typeof ResizeObserver === 'function' && input ? new ResizeObserver(queue) : null;
        if (resize && input) resize.observe(input);
        const onFocus = () => {
            focusRef.current = true;
            last = '';
            queue();
        };
        window.addEventListener(PHONE_SEARCH_FOCUS_EVENT, onFocus);
        window.addEventListener('resize', queue);
        window.addEventListener('scroll', queue, true);
        const settle = [0, 150, 500, 1200].map((ms) => window.setTimeout(queue, ms));
        const off = onNativePhoneSearchText((text) => {
            if (text !== queryRef.current) onChange(text);
        });
        queue();
        return () => {
            sendRef.current = () => undefined;
            if (frame) window.cancelAnimationFrame(frame);
            settle.forEach((id) => window.clearTimeout(id));
            resize?.disconnect();
            window.removeEventListener(PHONE_SEARCH_FOCUS_EVENT, onFocus);
            window.removeEventListener('resize', queue);
            window.removeEventListener('scroll', queue, true);
            off();
            nativePhoneSearchFieldHide();
        };
    }, [visible, inputId, onChange]);

    // The query changed from the page (a recent search picked, cleared by Home): the native box follows.
    useEffect(() => {
        if (visible) sendRef.current();
    }, [query, placeholder, visible]);

    return null;
};
