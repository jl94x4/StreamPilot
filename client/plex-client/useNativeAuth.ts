import { useEffect, useRef } from 'react';
import { isNativeHomeSupported, nativeAuthHide, nativeAuthSet, onNativeHomeEvent } from './nativeHome';

export type NativeAuthButton = { k: string; l: string; p?: boolean };
export type NativeAuthUser = { id: string; name: string; thumb?: string | null; prot?: boolean };
export type NativeAuthPayload = {
    stage: 'text' | 'profiles';
    eyebrow?: string;
    title?: string;
    titleAccent?: string;
    subtitle?: string;
    code?: string;
    codeHint?: string;
    /** Feature chips under the subtitle (sign-in screen). */
    features?: string[];
    status?: string;
    note?: string;
    error?: string;
    buttons?: NativeAuthButton[];
    users?: NativeAuthUser[];
};

/** True on the Android TV app, where the sign-in and profile picker are drawn natively over the page. */
export const nativeAuthSupported = (): boolean => isNativeHomeSupported();

/**
 * Sends the screen to the native view while mounted and feeds its key presses to onPick
 * ("auth-plex", "start-over", "back", "user:<id>", "user:<id>:<pin>").
 */
export const useNativeAuth = (payload: NativeAuthPayload | null, onPick: (key: string) => void): void => {
    const pickRef = useRef(onPick);
    pickRef.current = onPick;
    const json = payload && nativeAuthSupported() ? JSON.stringify(payload) : '';

    useEffect(() => {
        if (!nativeAuthSupported()) return undefined;
        if (json) nativeAuthSet(json);
        else nativeAuthHide();
        return undefined;
    }, [json]);

    useEffect(() => {
        if (!nativeAuthSupported()) return undefined;
        const off = onNativeHomeEvent('authPick', (data) => {
            if (data?.key) pickRef.current(String(data.key));
        });
        return () => {
            off();
            nativeAuthHide();
        };
    }, []);
};
