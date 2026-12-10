import { useEffect, useRef } from 'react';
import { readPlayerSettings } from './playerSettings';
import { isNativePhoneHomeSupported } from '../plex-client/nativePhoneHome';
import { isNativeHomeSupported, nativeFailPanelHide, nativeFailPanelShow, onNativeHomeEvent } from '../plex-client/nativeHome';

/**
 * TV, and the phone app with native phone screens on: while `message` is set and the screen is active, a native full-screen "couldn't load" panel (Retry / Close) covers the page.
 * Retry runs onRetry, Close (or Back) runs onBack; the panel hides itself either way.
 */
export const useNativeFailPanel = (opts: { active: boolean; message: string | null; title: string; retry: string; close: string; onRetry: () => void; onBack: () => void }): boolean => {
    const { active, message, title, retry, close } = opts;
    const native = isNativeHomeSupported() || (isNativePhoneHomeSupported() && readPlayerSettings().nativePhoneUi === true);
    const on = native && active && Boolean(message);
    const cb = useRef(opts);
    cb.current = opts;
    useEffect(() => {
        if (!on) return undefined;
        nativeFailPanelShow({ title, message: message || '', retry, close });
        const off = onNativeHomeEvent('manageKey', (data) => {
            const key = String(data?.key || '');
            nativeFailPanelHide();
            if (key === 'fail-retry') cb.current.onRetry();
            else if (key === 'close') cb.current.onBack();
        });
        return () => {
            off();
            nativeFailPanelHide();
        };
    }, [on, message, title, retry, close]);
    return on;
};
