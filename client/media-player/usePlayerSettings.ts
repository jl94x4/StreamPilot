import { useCallback, useEffect, useRef, useState } from 'react';
import { fetchMediaPlayerSettings, saveMediaPlayerSettings } from './api';
import {
    DEFAULT_PLAYER_SETTINGS,
    PLAYER_SETTINGS_EVENT,
    normalizePlayerSettings,
    playerSettingsEqual,
    publishPlayerSettingsDraft,
    readPlayerSettings,
    writePlayerSettings,
    type PlayerSettings,
} from './playerSettings';

/**
 * One read of the server's copy of the settings per half minute, shared by every screen / row that mounts this hook (each mount
 * used to ask again and push the local copy back: 50-250 reads and writes while one page opened). Resolves with the settings to
 * apply, or null when the local ones stay (and were pushed once).
 */
let remoteSync: { at: number; promise: Promise<ReturnType<typeof normalizePlayerSettings> | null> } | null = null;
const syncRemoteSettings = () => {
    if (remoteSync && Date.now() - remoteSync.at < 30000) return remoteSync.promise;
    const promise = fetchMediaPlayerSettings().then((data) => {
        if (!data) return null;
        const remote = normalizePlayerSettings(data);
        if (data.saved === true) return remote;
        const local = readPlayerSettings();
        if (!playerSettingsEqual(local, DEFAULT_PLAYER_SETTINGS)) void saveMediaPlayerSettings(local).catch(() => undefined);
        return null;
    });
    remoteSync = { at: Date.now(), promise };
    promise.catch(() => { if (remoteSync?.promise === promise) remoteSync = null; });
    return promise;
};

export const usePlayerSettings = () => {
    const [saved, setSaved] = useState<PlayerSettings>(() => readPlayerSettings());
    const [draft, setDraft] = useState<PlayerSettings>(() => readPlayerSettings());
    const [saving, setSaving] = useState(false);
    const savedRef = useRef(saved);
    const draftRef = useRef(draft);
    savedRef.current = saved;
    draftRef.current = draft;

    useEffect(() => {
        const sync = () => {
            const next = readPlayerSettings();
            setSaved(next);
            setDraft((current) => (playerSettingsEqual(current, savedRef.current) ? next : current));
        };
        window.addEventListener(PLAYER_SETTINGS_EVENT, sync);
        window.addEventListener('storage', sync);
        return () => {
            window.removeEventListener(PLAYER_SETTINGS_EVENT, sync);
            window.removeEventListener('storage', sync);
        };
    }, []);

    useEffect(() => {
        let cancelled = false;
        syncRemoteSettings()
            .then((remote) => {
                if (cancelled || !remote) return;
                if (!playerSettingsEqual(readPlayerSettings(), remote)) writePlayerSettings(remote);
                setSaved(remote);
                setDraft((current) => (playerSettingsEqual(current, savedRef.current) ? remote : current));
            })
            .catch(() => undefined);
        return () => { cancelled = true; };
    }, []);

    const updateSettings = useCallback((patch: Partial<PlayerSettings>) => {
        setDraft((current) => {
            const next = normalizePlayerSettings({ ...current, ...patch });
            publishPlayerSettingsDraft(next);
            return next;
        });
    }, []);

    const discardSettings = useCallback(() => {
        const next = savedRef.current;
        setDraft(next);
        publishPlayerSettingsDraft(next);
    }, []);

    const saveSettings = useCallback(async () => {
        const next = normalizePlayerSettings(draftRef.current);
        setSaving(true);
        try {
            await saveMediaPlayerSettings(next);
            writePlayerSettings(next);
            setSaved(next);
            setDraft(next);
        } finally {
            setSaving(false);
        }
    }, []);

    return [
        draft,
        updateSettings,
        {
            dirty: !playerSettingsEqual(draft, saved),
            saving,
            saveSettings,
            discardSettings,
        },
    ] as const;
};
