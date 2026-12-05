/**
 * Bridge to native ExoPlayer (Android / Android TV) via Capacitor plugin.
 * Capacitor is loaded dynamically so the portal Docker/esbuild bundle does not
 * need @capacitor/core (that dep lives only under plex-client/).
 */

import { readPlayerSettings } from '../media-player/playerSettings';

export type NativePlayerTrackOption = {
    id: string;
    label: string;
    url?: string;
    language?: string | null;
    languageTag?: string | null;
    codec?: string | null;
    /** Audio only: Plex channel count (2, 6, 8 …) for the codec pill's 2.0 / 5.1 / 7.1. */
    channels?: number | null;
    embeddedOrdinal?: number | null;
    /** OpenSubtitles hit PMS still has to download (url is empty until then). */
    downloadKey?: string;
};
export type NativePlayerVersionOption = { id: string; label: string; mediaIndex?: number };

export type NativePlayerSessionPayload = {
    ratingKey?: string;
    showKey?: string;
    qualityId?: string;
    audioStreamId?: string;
    subtitleStreamId?: string;
    mediaIndex?: number;
    durationMs?: number;
    qualities?: NativePlayerTrackOption[];
    audioTracks?: NativePlayerTrackOption[];
    subtitles?: NativePlayerTrackOption[];
    versions?: NativePlayerVersionOption[];
    markers?: {
        intro?: { startMs: number; endMs: number } | null;
        credits?: { startMs: number; endMs?: number } | null;
    };
    nextItem?: { ratingKey: string; title?: string; thumb?: string; meta?: string; summary?: string } | null;
    previousItem?: { ratingKey: string; title?: string; thumb?: string } | null;
    /** Credits-end “More like this” strip (native Up Next panel when no next episode). */
    relatedItems?: Array<{ ratingKey: string; title: string; thumb?: string }>;
    /** Second Down on the OSD: who is in this title (episode guests first, then the show's cast). */
    cast?: NativePlayerCastMember[];
    /** Who's on screen: the longer list it matches faces against (the strip uses `cast`). */
    faceCast?: NativePlayerCastMember[];
    /** Per-show A/V delay in ms. */
    audioDelayMs?: number;
    playbackMode?: 'directPlay' | 'directStream' | 'transcode' | string;
    source?: {
        videoCodec?: string | null;
        audioCodec?: string | null;
        container?: string | null;
        height?: number | null;
        width?: number | null;
        videoResolution?: string | null;
        bitrate?: number | null;
    } | null;
    autoplayNext?: boolean;
    autoSkipIntro?: boolean;
    autoSkipCredits?: boolean;
    skipIntroMode?: 'off' | 'manual' | 'auto';
    skipCreditsMode?: 'off' | 'manual' | 'auto';
    rewindOnResumeSec?: number;
    audioBoost?: number;
    burnSubtitles?: 'auto' | 'always' | 'image';
    subtitleDelayMs?: number;
    subtitleAutoSync?: boolean;
    /** Reply to onSubtitleDownload: the picked hit's playable URL, or failed. */
    sidecarResolved?: { id: string; url: string; failed?: boolean } | null;
    /** Server has voice-activity data for this title (auto-sync usable). */
    subtitleAutoSyncAvailable?: boolean;
    /** Computed auto-sync offset applied on top of manual subtitleDelayMs. */
    subtitleAutoSyncOffsetMs?: number;
    audioPassthrough?: boolean;
    /** Step quality down automatically when buffering (Settings → Playback). */
    autoQuality?: boolean;
    cinemaTrailerCount?: number;
    title?: string;
    subtitle?: string;
    /** Episode/movie meta under the title, e.g. "S1 · E8 · Show · 1 hour 59 minutes". */
    meta?: string;
    /** The title block as parts the player styles itself: episode code tag, episode name, muted details. */
    metaParts?: { code: string; name: string; details: string[] } | null;
    logoUrl?: string;
    posterUrl?: string;
    /** Music: the artist picture printed on the spinning CD. */
    discUrl?: string;
    /** Music: "Track 4 · Disc 2" for the player's info line. */
    trackLine?: string;
    /** Music: the song is loved (Plex rating 10). */
    loved?: boolean;
    /** Music: the album, for its other artwork on the open sleeve. */
    albumKey?: string;
    /** Android TV home "Continue Watching" row. Native downloads artUrl once and serves it token-free. */
    watchNext?: {
        serverId?: string;
        type: 'movie' | 'episode';
        title: string;
        episodeTitle?: string;
        seasonNumber?: number;
        episodeNumber?: number;
        artUrl?: string;
        artHeaders?: Record<string, string>;
    } | null;
    music?: boolean;
    /** Live TV tune — native OSD shows LIVE instead of Direct Play. */
    live?: boolean;
    liveDebug?: string;
    chapters?: Array<{ startMs: number; title?: string }>;
    previewThumbTemplate?: string | null;
    frameRate?: number | null;
    nightMode?: boolean;
    whoIsOnScreen?: boolean;
    whoIsOnScreenManual?: boolean;
    /** Settings > Player info chips (Direct Play, resolution, codecs, buffered time). */
    infoChips?: boolean;
    matchFrameRate?: boolean;
    showChapters?: boolean;
    subtitleStyle?: {
        size?: number;
        color?: string;
        background?: string;
        position?: string;
    };
    /** Direct PMS timeline so Now Playing still updates while ExoPlayer covers the WebView. */
    timeline?: {
        origin?: string;
        token?: string;
        clientId?: string;
        product?: string;
        version?: string;
        platform?: string;
        device?: string;
        deviceName?: string;
        sessionId?: string;
    };
};

export type NativePlayerOpenOptions = {
    url: string;
    title?: string;
    logoUrl?: string;
    offsetMs?: number;
    headers?: Record<string, string>;
    speed?: number;
    autoplayNext?: boolean;
    autoSkipIntro?: boolean;
    autoSkipCredits?: boolean;
    session?: NativePlayerSessionPayload;
    onClose?: (result: NativePlayerCloseResult) => void;
    onProgress?: (event: NativePlayerProgressEvent) => void;
    onStreamChange?: (event: NativePlayerStreamChangeEvent) => void | Promise<void>;
    onPlayNext?: (event: { ratingKey: string }) => void;
    onPlayRelated?: (event: { ratingKey: string }) => void;
    /** Live TV: CH+/CH- (or Up/Down) in the player. +1 next channel, -1 previous. */
    onLiveChannel?: (event: { direction: number }) => void;
    onSpeed?: (event: { speed: number }) => void;
    onError?: (event: { message?: string }) => void;
    onMinimized?: (event: NativePlayerProgressEvent) => void;
    onRestored?: (event: { state?: string }) => void;
    onSubtitleSearch?: (event: { ratingKey?: string }) => void;
    onSubtitleDownload?: (event: { ratingKey?: string; id?: string; key?: string }) => void;
    /** In-player Settings cog changed a persisted preference. */
    onSettings?: (patch: Record<string, unknown>) => void;
    /** Native asked JS to compute voice-activity subtitle auto-sync offset. */
    onSubtitleAutoSync?: (event: { ratingKey?: string; subtitleStreamId?: string; sidecarUrl?: string }) => void;
};

export type NativePlayerCastMember = { id: string; name: string; role?: string; thumb?: string };

export type NativePlayerCloseResult = {
    /** OK on a cast card: leave the player for that person's page. */
    openPerson?: NativePlayerCastMember;
    ended: boolean;
    positionMs: number;
    error?: boolean;
    playNext?: boolean;
    nextRatingKey?: string;
    playPrevious?: boolean;
    previousRatingKey?: string;
    /** The native player marked it watched (or PMS already had): do not scrobble again. */
    watchedHandled?: boolean;
};

const parseOpenPerson = (raw: unknown): NativePlayerCastMember | undefined => {
    if (!raw) return undefined;
    try {
        const row = typeof raw === 'string' ? JSON.parse(raw) : raw;
        const name = String(row?.name || '').trim();
        if (!name) return undefined;
        return { id: String(row?.id || name), name, thumb: row?.thumb ? String(row.thumb) : undefined };
    } catch {
        return undefined;
    }
};

export type NativePlayerProgressEvent = {
    state: string;
    positionMs: number;
    durationMs: number;
    ratingKey?: string;
};

export type NativePlayerStreamChangeEvent = {
    qualityId?: string;
    audioStreamId?: string;
    subtitleStreamId?: string;
    mediaIndex?: number;
    positionMs?: number;
    reason?: string;
    /** The player already swapped to `src` itself; the page only keeps its state in step. */
    handled?: boolean;
    src?: string;
};

export type NativePlayerUpdateSrcOptions = {
    url: string;
    headers?: Record<string, string>;
    offsetMs?: number;
    session?: NativePlayerSessionPayload;
};

type CapNativeMediaPlayerPlugin = {
    isAvailable(): Promise<{ value: boolean }>;
    open(opts: Record<string, unknown>): Promise<NativePlayerCloseResult>;
    updateSrc(opts: Record<string, unknown>): Promise<{ ok: boolean }>;
    updateSession(opts: { sessionJson: string }): Promise<{ ok: boolean }>;
    seek(opts: { positionMs: number }): Promise<{ ok: boolean }>;
    setSpeed(opts: { speed: number }): Promise<{ ok: boolean }>;
    setPaused(opts: { paused: boolean }): Promise<{ ok: boolean }>;
    skipNext(): Promise<{ ok: boolean }>;
    queueNext(opts: Record<string, unknown>): Promise<{ ok: boolean }>;
    show(): Promise<{ ok: boolean }>;
    close(): Promise<{ ok: boolean }>;
    addListener(event: string, cb: (data: Record<string, unknown>) => void): Promise<{ remove: () => void }> | { remove: () => void };
};

type NativeMediaPlayerBridge = {
    isAvailable: () => boolean | Promise<boolean>;
    open: (opts: NativePlayerOpenOptions) => Promise<NativePlayerCloseResult>;
    updateSrc: (opts: NativePlayerUpdateSrcOptions) => Promise<boolean>;
    updateSession: (session: NativePlayerSessionPayload) => Promise<boolean>;
    seek: (positionMs: number) => Promise<boolean>;
    setSpeed: (speed: number) => Promise<boolean>;
    setPaused: (paused: boolean) => Promise<boolean>;
    skipNext: () => Promise<boolean>;
    queueNext?: (opts: { url: string; headers?: Record<string, string>; session: NativePlayerSessionPayload }) => Promise<boolean>;
    show: () => Promise<boolean>;
    close: () => Promise<boolean>;
    addListener: CapNativeMediaPlayerPlugin['addListener'];
};

declare global {
    interface Window {
        NativeMediaPlayer?: NativeMediaPlayerBridge;
    }
}

let installPromise: Promise<void> | null = null;
let capPlugin: CapNativeMediaPlayerPlugin | null = null;

const loadCapacitorCore = async (): Promise<{
    Capacitor: { isNativePlatform: () => boolean };
    registerPlugin: <T>(name: string) => T;
} | null> => {
    try {
        return await import('@capacitor/core');
    } catch {
        return null;
    }
};

/** Install window.NativeMediaPlayer when running inside Capacitor Android. */
export const installNativeMediaPlayerBridge = () => {
    if (typeof window === 'undefined') return;
    if (installPromise) return;
    installPromise = (async () => {
        const cap = await loadCapacitorCore();
        if (!cap?.Capacitor?.isNativePlatform?.() || !cap.registerPlugin) return;
        const CapNativeMediaPlayer = cap.registerPlugin<CapNativeMediaPlayerPlugin>('NativeMediaPlayer');
        capPlugin = CapNativeMediaPlayer;
        window.NativeMediaPlayer = {
            isAvailable: async () => {
                try {
                    const result = await CapNativeMediaPlayer.isAvailable();
                    return !!result?.value;
                } catch {
                    return false;
                }
            },
            open: async (opts) => {
                const playerPrefs = readPlayerSettings();
                // The native rails sit above the page: hide them while the player screen is up.
                document.documentElement.dataset.nativePlayerOpen = '1';
                let result: Awaited<ReturnType<typeof CapNativeMediaPlayer.open>>;
                try {
                result = await CapNativeMediaPlayer.open({
                    url: opts.url,
                    title: opts.title,
                    logoUrl: opts.logoUrl || '',
                    offsetMs: opts.offsetMs || 0,
                    headers: opts.headers,
                    speed: opts.speed ?? 1,
                    autoplayNext: opts.autoplayNext !== false,
                    autoSkipIntro: opts.autoSkipIntro === true,
                    autoSkipCredits: opts.autoSkipCredits === true,
                    // Settings → Accent colour; the player picks its theme overlay from it.
                    seekBackSec: playerPrefs.seekBackSec,
                    seekForwardSec: playerPrefs.seekForwardSec,
                    controlsTimeoutSec: playerPrefs.controlsTimeoutSec,
                    showClock: playerPrefs.showClock,
                    sessionJson: opts.session ? JSON.stringify(opts.session) : '',
                });
                } finally {
                    delete document.documentElement.dataset.nativePlayerOpen;
                }
                return {
                    ended: !!result?.ended,
                    positionMs: Math.max(0, Math.floor(Number(result?.positionMs) || 0)),
                    error: !!result?.error,
                    playNext: !!result?.playNext,
                    nextRatingKey: result?.nextRatingKey ? String(result.nextRatingKey) : undefined,
                    playPrevious: !!result?.playPrevious,
                    previousRatingKey: result?.previousRatingKey ? String(result.previousRatingKey) : undefined,
                    watchedHandled: !!result?.watchedHandled,
                    openPerson: parseOpenPerson(result?.openPerson),
                };
            },
            queueNext: async (opts) => {
                try {
                    const result = await CapNativeMediaPlayer.queueNext({
                        url: opts.url,
                        headers: opts.headers,
                        sessionJson: JSON.stringify(opts.session),
                    });
                    return !!result?.ok;
                } catch {
                    return false;
                }
            },
            updateSrc: async (opts) => {
                try {
                    const result = await CapNativeMediaPlayer.updateSrc({
                        url: opts.url,
                        headers: opts.headers,
                        offsetMs: opts.offsetMs || 0,
                        sessionJson: opts.session ? JSON.stringify(opts.session) : undefined,
                    });
                    return !!result?.ok;
                } catch {
                    return false;
                }
            },
            updateSession: async (session) => {
                try {
                    const result = await CapNativeMediaPlayer.updateSession({
                        sessionJson: JSON.stringify(session || {}),
                    });
                    return !!result?.ok;
                } catch {
                    return false;
                }
            },
            seek: async (positionMs) => {
                try {
                    const result = await CapNativeMediaPlayer.seek({ positionMs: Math.max(0, Math.floor(positionMs)) });
                    return !!result?.ok;
                } catch {
                    return false;
                }
            },
            setSpeed: async (speed) => {
                try {
                    const result = await CapNativeMediaPlayer.setSpeed({ speed });
                    return !!result?.ok;
                } catch {
                    return false;
                }
            },
            setPaused: async (paused) => {
                try {
                    const result = await CapNativeMediaPlayer.setPaused({ paused });
                    return !!result?.ok;
                } catch {
                    return false;
                }
            },
            skipNext: async () => {
                try {
                    const result = await CapNativeMediaPlayer.skipNext();
                    return !!result?.ok;
                } catch {
                    return false;
                }
            },
            show: async () => {
                try {
                    const result = await CapNativeMediaPlayer.show();
                    return !!result?.ok;
                } catch {
                    return false;
                }
            },
            close: async () => {
                try {
                    const result = await CapNativeMediaPlayer.close();
                    return !!result?.ok;
                } catch {
                    return false;
                }
            },
            addListener: (event, cb) => CapNativeMediaPlayer.addListener(event, cb),
        };
    })().catch(() => {
        /* web / missing plugin */
    });
};

export const isNativePlayerAvailable = async (): Promise<boolean> => {
    if (typeof window === 'undefined') return false;
    if (window.__PLEX_CLIENT__?.nativePlayer === false) return false;
    installNativeMediaPlayerBridge();
    if (installPromise) await installPromise;
    const bridge = window.NativeMediaPlayer;
    if (!bridge?.isAvailable || !bridge?.open) return false;
    try {
        return !!(await bridge.isAvailable());
    } catch {
        return false;
    }
};

const attachTransientListeners = async (opts: NativePlayerOpenOptions) => {
    const bridge = window.NativeMediaPlayer;
    if (!bridge?.addListener) return () => undefined;
    const removers: Array<() => void> = [];
    const add = async (event: string, handler: (data: Record<string, unknown>) => void) => {
        try {
            const handle = await bridge.addListener(event, handler);
            removers.push(() => {
                try { handle.remove(); } catch { /* ignore */ }
            });
        } catch {
            /* older capacitor */
        }
    };
    if (opts.onProgress) {
        await add('progress', (data) => {
            opts.onProgress?.({
                state: String(data.state || 'playing'),
                positionMs: Math.max(0, Math.floor(Number(data.positionMs) || 0)),
                durationMs: Math.max(0, Math.floor(Number(data.durationMs) || 0)),
                ratingKey: data.ratingKey ? String(data.ratingKey) : undefined,
            });
        });
    }
    if (opts.onStreamChange) {
        await add('streamChange', (data) => {
            void opts.onStreamChange?.({
                qualityId: data.qualityId != null ? String(data.qualityId) : undefined,
                audioStreamId: data.audioStreamId != null ? String(data.audioStreamId) : undefined,
                subtitleStreamId: data.subtitleStreamId != null ? String(data.subtitleStreamId) : undefined,
                mediaIndex: data.mediaIndex != null ? Number(data.mediaIndex) : undefined,
                positionMs: data.positionMs != null ? Math.max(0, Math.floor(Number(data.positionMs) || 0)) : undefined,
                reason: data.reason != null ? String(data.reason) : undefined,
                handled: data.handled === true ? true : undefined,
                src: data.src != null ? String(data.src) : undefined,
            });
        });
    }
    if (opts.onPlayNext) {
        await add('playNext', (data) => {
            const key = data.ratingKey ? String(data.ratingKey) : '';
            if (key) opts.onPlayNext?.({ ratingKey: key });
        });
    }
    if (opts.onPlayRelated) {
        await add('playRelated', (data) => {
            const key = data.ratingKey ? String(data.ratingKey) : '';
            if (key) opts.onPlayRelated?.({ ratingKey: key });
        });
    }
    if (opts.onLiveChannel) {
        await add('liveChannel', (data) => {
            const direction = Number(data.direction) < 0 ? -1 : 1;
            opts.onLiveChannel?.({ direction });
        });
    }
    if (opts.onSpeed) {
        await add('speed', (data) => {
            opts.onSpeed?.({ speed: Number(data.speed) || 1 });
        });
    }
    if (opts.onError) {
        await add('error', (data) => {
            opts.onError?.({ message: data.message ? String(data.message) : undefined });
        });
    }
    if (opts.onMinimized) {
        await add('minimized', (data) => {
            opts.onMinimized?.({
                state: String(data.state || 'playing'),
                positionMs: Math.max(0, Math.floor(Number(data.positionMs) || 0)),
                durationMs: Math.max(0, Math.floor(Number(data.durationMs) || 0)),
                ratingKey: data.ratingKey ? String(data.ratingKey) : undefined,
            });
        });
    }
    if (opts.onRestored) {
        await add('restored', (data) => {
            opts.onRestored?.({ state: data.state ? String(data.state) : undefined });
        });
    }
    if (opts.onSubtitleSearch) {
        await add('subtitleSearch', (data) => {
            opts.onSubtitleSearch?.({ ratingKey: data.ratingKey ? String(data.ratingKey) : undefined });
        });
    }
    if (opts.onSubtitleDownload) {
        await add('subtitleDownload', (data) => {
            opts.onSubtitleDownload?.({
                ratingKey: data.ratingKey ? String(data.ratingKey) : undefined,
                id: data.id ? String(data.id) : undefined,
                key: data.key ? String(data.key) : undefined,
            });
        });
    }
    if (opts.onSettings) {
        await add('settings', (data) => {
            opts.onSettings?.(data || {});
        });
    }
    if (opts.onSubtitleAutoSync) {
        await add('subtitleAutoSync', (data) => {
            opts.onSubtitleAutoSync?.({
                ratingKey: data.ratingKey ? String(data.ratingKey) : undefined,
                subtitleStreamId: data.subtitleStreamId != null ? String(data.subtitleStreamId) : undefined,
                sidecarUrl: data.sidecarUrl != null ? String(data.sidecarUrl) : undefined,
            });
        });
    }
    if (opts.onClose) {
        await add('closed', (data) => {
            opts.onClose?.({
                ended: !!data.ended,
                positionMs: Math.max(0, Math.floor(Number(data.positionMs) || 0)),
                error: !!data.error,
                playNext: !!data.playNext,
                nextRatingKey: data.nextRatingKey ? String(data.nextRatingKey) : undefined,
                playPrevious: !!data.playPrevious,
                previousRatingKey: data.previousRatingKey ? String(data.previousRatingKey) : undefined,
                watchedHandled: !!data.watchedHandled,
                openPerson: parseOpenPerson(data.openPerson),
            });
        });
    }
    return () => {
        for (const remove of removers) remove();
    };
};

/**
 * Open stream in ExoPlayer when the Capacitor plugin is present.
 * Returns null when native playback is unavailable (caller should use WebView <video>).
 */
export const openNativePlayer = async (
    opts: NativePlayerOpenOptions,
): Promise<NativePlayerCloseResult | null> => {
    if (!(await isNativePlayerAvailable())) return null;
    const bridge = window.NativeMediaPlayer!;
    const detach = await attachTransientListeners(opts);
    try {
        const result = await bridge.open(opts);
        opts.onClose?.(result);
        return result;
    } finally {
        detach();
    }
};

/** Music, gapless: line up the next track in the player so it starts the moment this one ends. */
export const queueNativePlayerNext = async (opts: { url: string; headers?: Record<string, string>; session: NativePlayerSessionPayload }): Promise<boolean> => {
    const bridge = window.NativeMediaPlayer;
    if (!bridge?.queueNext) return false;
    return bridge.queueNext(opts);
};

export const updateNativePlayerSrc = async (opts: NativePlayerUpdateSrcOptions): Promise<boolean> => {
    if (!(await isNativePlayerAvailable())) return false;
    return window.NativeMediaPlayer!.updateSrc(opts);
};

export const updateNativePlayerSession = async (session: NativePlayerSessionPayload): Promise<boolean> => {
    if (!(await isNativePlayerAvailable())) return false;
    const bridge = window.NativeMediaPlayer;
    if (!bridge?.updateSession) return false;
    // Neighbors often return before PlayerActivity exists. A dropped update
    // leaves previous/next hidden for the whole play.
    for (let attempt = 0; attempt < 8; attempt += 1) {
        if (await bridge.updateSession(session)) return true;
        await new Promise((resolve) => window.setTimeout(resolve, 250));
    }
    return false;
};

export const setNativePlayerPaused = async (paused: boolean): Promise<boolean> => {
    const bridge = window.NativeMediaPlayer;
    if (!bridge?.setPaused) return false;
    try {
        return !!(await bridge.setPaused(paused));
    } catch {
        return false;
    }
};

export const seekNativePlayer = async (positionMs: number): Promise<boolean> => {
    const bridge = window.NativeMediaPlayer;
    if (!bridge?.seek) return false;
    try {
        return !!(await bridge.seek(Math.max(0, Math.floor(positionMs))));
    } catch {
        return false;
    }
};

export const skipNativePlayerNext = async (): Promise<boolean> => {
    const bridge = window.NativeMediaPlayer;
    if (!bridge?.skipNext) return false;
    try {
        return !!(await bridge.skipNext());
    } catch {
        return false;
    }
};

export const showNativePlayer = async (): Promise<boolean> => {
    const bridge = window.NativeMediaPlayer;
    if (!bridge?.show) return false;
    try {
        return !!(await bridge.show());
    } catch {
        return false;
    }
};

export const closeNativePlayer = async (): Promise<boolean> => {
    const bridge = window.NativeMediaPlayer;
    if (!bridge?.close) return false;
    try {
        return !!(await bridge.close());
    } catch {
        return false;
    }
};
