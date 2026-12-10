import { useEffect, useRef } from 'react';
import { isNativeHomeSupported, nativeAuthHide, nativeAuthSet, onNativeHomeEvent } from './nativeHome';
import { isNativePhoneHomeSupported } from './nativePhoneHome';
import { readPlayerSettings } from '../media-player/playerSettings';

export type NativeAuthButton = { k: string; l: string; p?: boolean };
export type NativeAuthUser = { id: string; name: string; thumb?: string | null; prot?: boolean; /** A small line under the name ("Watching", "Auto sign-in"). */ tag?: string; cur?: boolean };
export type NativeAuthPayload = {
    stage: 'text' | 'profiles' | 'setup';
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
    /** First-run setup ("setup" stage). */
    count?: string;
    loading?: boolean;
    loadingLabel?: string;
    serversLabel?: string;
    libsLabel?: string;
    empty?: string;
    servers?: { id: string; name: string; enabled: boolean }[];
    libs?: { title: string; sub: string; type: string; shown: boolean }[];
};

/** True on the Android TV app, where the sign-in and profile picker are drawn natively over the page. */
export const nativeAuthSupported = (): boolean => isNativeHomeSupported();

/** The phone app with native phone screens on: the "Who's watching?" picker is drawn natively there too. */
export const nativeAuthPhoneSupported = (): boolean => !nativeAuthSupported() && isNativePhoneHomeSupported() && readPlayerSettings().nativePhoneUi === true;

/**
 * Sends the screen to the native view while mounted and feeds its key presses to onPick
 * ("auth-plex", "start-over", "back", "user:<id>", "user:<id>:<pin>").
 */
export const useNativeAuth = (payload: NativeAuthPayload | null, onPick: (key: string) => void, allowPhone = false): void => {
    const pickRef = useRef(onPick);
    pickRef.current = onPick;
    const supported = () => nativeAuthSupported() || (allowPhone && nativeAuthPhoneSupported());
    const json = payload && supported() ? JSON.stringify(payload) : '';

    useEffect(() => {
        if (!supported()) return undefined;
        if (!json) {
            nativeAuthHide();
            return undefined;
        }
        // One tick late: when one screen replaces another (picker -> setup) the old screen's hide must not land after this set.
        const id = window.setTimeout(() => nativeAuthSet(json), 0);
        return () => window.clearTimeout(id);
    }, [json]);

    useEffect(() => {
        if (!supported()) return undefined;
        const off = onNativeHomeEvent('authPick', (data) => {
            if (data?.key) pickRef.current(String(data.key));
        });
        return () => {
            off();
            nativeAuthHide();
        };
    }, []);
};
