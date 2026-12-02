import { useEffect, useRef, useState } from 'react';
import { isNativePhoneHomeSupported } from '../plex-client/nativePhoneHome';
import { nativePhoneDetailsDismissSheet, nativePhoneDetailsSheet, onNativePhoneDetailsAction } from '../plex-client/nativePhoneDetails';
import { nativeDialogsSupported } from '../plex-client/useNativeDialog';
import { readPlayerSettings } from './playerSettings';

/**
 * Phone with native screens on: a dialog is drawn natively over the native title page instead of in the web page.
 * 'pending' until native says whether it could open the sheet, then 'native' (keep the web copy invisible and free of
 * dialog markers) or 'web' (native could not: show the web dialog as before). Mount only while the dialog is open.
 * `onResult` gets the sheet's ids: "sheet:close" or whatever the sheet kind reports.
 */
export const usePhoneNativeSheet = (
    spec: Record<string, unknown>,
    onResult: (id: string) => void,
    enabled = true,
): 'pending' | 'native' | 'web' => {
    const wanted = enabled && !nativeDialogsSupported() && isNativePhoneHomeSupported() && readPlayerSettings().nativePhoneUi === true;
    const [state, setState] = useState<'pending' | 'native' | 'web'>(wanted ? 'pending' : 'web');
    const resultRef = useRef(onResult);
    resultRef.current = onResult;
    const specRef = useRef(spec);
    specRef.current = spec;
    useEffect(() => {
        if (!wanted) return undefined;
        let cancelled = false;
        const off = onNativePhoneDetailsAction((id) => {
            if (id.startsWith('sheet:')) resultRef.current(id);
        });
        void nativePhoneDetailsSheet(specRef.current).then((ok) => {
            if (!cancelled) setState(ok ? 'native' : 'web');
        });
        return () => {
            cancelled = true;
            off();
            void nativePhoneDetailsDismissSheet();
        };
    }, [wanted]);
    return state;
};
