import { createContext, useEffect, useRef, useState } from 'react';

/**
 * Stage 3j part 2 of the web-free Title page: while native draws the page from item data, the hidden web page
 * must not fetch or decode any artwork. `setWebless(true)` flips this; the page's image components read it through
 * `WeblessContext` and render without a source. Buttons and dialogs stay mounted (native taps still drive them).
 */
const EVENT = 'smp-webless';
let on = false;

export const isWebless = (): boolean => on;

export const setWebless = (next: boolean): void => {
    if (on === next) return;
    on = next;
    try { (window as unknown as { __webless?: boolean }).__webless = next; } catch { /* ignore */ }
    try {
        window.dispatchEvent(new Event(EVENT));
    } catch { /* not a browser */ }
};

export const useWeblessState = (prime = false): boolean => {
    // On the first render of a page that qualifies, start without art (silently: this runs during render).
    const primed = useRef(false);
    if (!primed.current) {
        primed.current = true;
        if (prime && !on) { on = true; try { (window as unknown as { __webless?: boolean }).__webless = true; } catch { /* ignore */ } }
    }
    const [value, setValue] = useState(on);
    useEffect(() => {
        const sync = () => setValue(on);
        window.addEventListener(EVENT, sync);
        sync();
        return () => window.removeEventListener(EVENT, sync);
    }, []);
    return value;
};

export const WeblessContext = createContext(false);
