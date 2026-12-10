import { useEffect, useRef } from 'react';
import { isNativeHomeSupported, nativeDialogHide, nativeDialogSet, onNativeHomeEvent } from './nativeHome';

/** True in the Android TV app, where dialogs are drawn natively. */
export const nativeDialogsSupported = (): boolean => isNativeHomeSupported();

/**
 * Draw a dialog natively while `payload` is set. The component keeps its logic: `onKey` gets the pressed button's key,
 * or "back". Mount it only while the dialog is open (it hides the native box on unmount).
 */
export const useNativeDialog = (payload: Record<string, unknown> | null, onKey: (key: string) => void): boolean => {
    const supported = nativeDialogsSupported();
    const keyRef = useRef(onKey);
    keyRef.current = onKey;
    const json = supported && payload ? JSON.stringify(payload) : '';
    useEffect(() => {
        if (json) nativeDialogSet(json);
    }, [json]);
    useEffect(() => {
        if (!supported) return undefined;
        const off = onNativeHomeEvent('dialogPick', (data) => {
            if (data?.key) keyRef.current(String(data.key));
        });
        return () => {
            off();
            nativeDialogHide();
        };
    }, [supported]);
    return supported;
};
