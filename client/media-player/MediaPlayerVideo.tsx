import React, { useCallback, useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import {
    Loader2,
    Maximize,
    Minimize,
    Minimize2,
    Pause,
    PictureInPicture2,
    Play,
    SkipBack,
    SkipForward,
    Volume2,
    VolumeX,
    X,
} from 'lucide-react';
import type Hls from 'hls.js';
import { loadHls } from './loadHls';
import {
    lockBackgroundScroll,
    PORTAL_CSRF_HEADER,
    PORTAL_CSRF_VALUE,
    portalUrl,
    useDiscoverI18n,
} from './host';
import {
    formatClock,
    formatEpisodeCode,
    formatNativePlayerMeta,
    formatNativePlayerMetaParts,
    formatPlayerDate,
    isFuturePlayerDate,
    formatPlayerResolution,
    newPlaySessionId,
    playSessionIdFromSrc,
    buildNativePlaybackSrc,
    buildPlaybackSrc,
    canUseNativeHls,
    isHlsPlaybackSrc,
    isFilePlaybackSrc,
    isPlexPartPlaybackSrc,
    isPlexNativePlayback,
    nativeDirectPlayEligible,
    nativeSafeQualityId,
    offsetMsFromSrc,
    playbackModeFromSrc,
    isMusicPlayerItem,
    MUSIC_NOW_PLAYING_EVENT,
    plexImageUrl,
    PLAYER_POSTER_QUALITY,
    plexLogoUrl,
    resizePlexArtUrl,
    isPlaybackFinished,
    rememberPlaybackProgress,
    PLAYBACK_SPEEDS,
    audioStreamIdFromSrc,
    subtitleStreamIdFromSrc,
} from './playerUtils';
import { downloadMediaPlayerSubtitle, fetchLiveTvSources, fetchMediaPlayerCast, fetchMediaPlayerItem, fetchMediaPlayerItemMore,fetchMediaPlayerNeighbors, fetchMediaPlayerSubtitleSearch, fetchMediaPlayerVoiceActivity, pausePlayerBackgroundLoads, reportMediaPlayerTimeline, resumePlayerBackgroundLoads, saveMediaPlayerSettings, setMediaPlayerWatched, startMediaPlayerPlayback, stopMediaPlayerTranscode } from './api';
import { usePlayerSettings } from './usePlayerSettings';
import { normalizePlayerSettings, readPlayerSettings, writePlayerSettings } from './playerSettings';
import { computeSubtitleSyncOffsetMs, parseSrtCueStartsMs } from './subtitleAutoSync.js';
import { PlayerSeekBar } from './PlayerSeekBar';
import { PlayerSkipBackIcon, PlayerSkipForwardIcon } from './PlayerSkipIcons';
import {
    clampMiniPlayerWidth,
    DEFAULT_MINI_PLAYER_WIDTH,
    MIN_MINI_PLAYER_WIDTH,
    readAvChoice,
    readLocalPlaybackPrefs,
    writeAvChoiceFromTracks,
    writeVersionChoice,
    readMiniPlayerWidth,
    readPlayerItemCache,
    writeLocalPlaybackPrefs,
    writeMiniPlayerWidth,
} from './playerMemory';
import type { PlayerItem, PlayerPersonCredit, PlayerPlayOptions, PlayerPlaySession } from './types';
import { PlayerClearLogo } from './PlayerClearLogo';
import {
    closeNativePlayer,
    isNativePlayerAvailable,
    openNativePlayer,
    seekNativePlayer,
    setNativePlayerPaused,
    updateNativePlayerSrc,
    updateNativePlayerSession,
    queueNativePlayerNext,
    type NativePlayerCloseResult,
    type NativePlayerSessionPayload,
    type NativePlayerTrackOption,
} from '../plex-client/nativePlayer';
import { getSessionToken, isAndroidTvUi, isPlexDirectMode } from '../plex-client/config';
import { restoreTvFocusWhenReady } from '../plex-client/useTvRemote';
import type { PlayerAdapter } from 'openwatchparty';
import { getWatchTogetherClient } from './watchTogetherClient';

export type PlayerCloseMeta = {
    /** True when another episode/title is about to start. */
    playNext?: boolean;
    /** Chosen from the native cast strip: open this person once the player closes. */
    openPerson?: { id: string; name: string; thumb?: string | null };
    /** Where playback stopped (for resuming after a visit to a person's page). */
    positionMs?: number;
    ended?: boolean;
    item?: PlayerItem;
};

type Props = {
    session: PlayerPlaySession;
    /** When true, play/pause/seek/report sync through the portal Watch Together relay. */
    watchTogether?: boolean;
    onClose: (meta?: PlayerCloseMeta) => void;
    autoplayNext?: boolean;
    autoSkipIntro?: boolean;
    autoSkipCredits?: boolean;
    playNextQueue?: PlayerItem[];
    onConsumePlayNext?: () => void;
    onPlayItem?: (item: PlayerItem, opts?: PlayerPlayOptions) => void;
    /** Music, gapless: get the next track's stream ready ahead (no UI change). */
    onPrepareGapless?: (item: PlayerItem) => Promise<PlayerPlaySession | null>;
    /** Music, gapless: the player moved on to the lined-up track by itself; take it as the playing session. */
    onAdoptGapless?: (session: PlayerPlaySession) => void;
    onPlaybackError?: (message: string) => void;
};

type PickerOption = { id: string; label: string };

type FullscreenDocument = Document & {
    webkitFullscreenElement?: Element | null;
    webkitExitFullscreen?: () => Promise<void> | void;
};

type FullscreenElement = HTMLElement & {
    webkitRequestFullscreen?: () => Promise<void> | void;
};

type IosVideo = HTMLVideoElement & {
    webkitEnterFullscreen?: () => void;
    webkitDisplayingFullscreen?: boolean;
};

type PipVideo = HTMLVideoElement & {
    webkitSupportsPresentationMode?: (mode: string) => boolean;
    webkitSetPresentationMode?: (mode: string) => void;
    webkitPresentationMode?: string;
};

const canUsePictureInPicture = (video: HTMLVideoElement | null) => {
    if (typeof document === 'undefined') return false;
    if (document.pictureInPictureEnabled) return true;
    const pip = video as PipVideo | null;
    return !!(pip?.webkitSetPresentationMode || pip?.webkitSupportsPresentationMode?.('picture-in-picture'));
};

const isInPictureInPicture = (video: HTMLVideoElement | null) => {
    if (typeof document !== 'undefined' && document.pictureInPictureElement === video) return true;
    return (video as PipVideo | null)?.webkitPresentationMode === 'picture-in-picture';
};

const nativePlaybackAuth = (src: string) => {
    const absolute = portalUrl(src);
    let parsed: URL | null = null;
    try {
        parsed = new URL(absolute, window.location.href);
    } catch {
        parsed = null;
    }
    const plexServerUrl = !!(
        parsed
        && parsed.origin !== window.location.origin
        && !parsed.pathname.includes('/api/media-player/')
    );
    if (plexServerUrl && parsed) {
        const token = parsed.searchParams.get('X-Plex-Token') || parsed.searchParams.get('access_token') || '';
        let clientIdentifier = 'streampilot-android';
        try {
            clientIdentifier = localStorage.getItem('plexClient.plexClientId') || clientIdentifier;
        } catch {
            /* ignore */
        }
        const headers: Record<string, string> = {
            'X-Plex-Product': 'StreamPilot',
            'X-Plex-Platform': 'Android',
            'X-Plex-Device': 'Android TV',
            'X-Plex-Client-Identifier': clientIdentifier,
        };
        if (token) headers['X-Plex-Token'] = token;
        return { url: parsed.toString(), headers };
    }
    const token = getSessionToken();
    if (!token) return { url: absolute, headers: { [PORTAL_CSRF_HEADER]: PORTAL_CSRF_VALUE } as Record<string, string> };
    let withToken = absolute;
    try {
        const url = parsed || new URL(absolute, window.location.href);
        if (!url.searchParams.get('access_token')) url.searchParams.set('access_token', token);
        withToken = url.toString();
    } catch {
        /* keep absolute */
    }
    return {
        url: withToken,
        headers: {
            [PORTAL_CSRF_HEADER]: PORTAL_CSRF_VALUE,
            Authorization: `Bearer ${token}`,
        },
    };
};

const requestPictureInPicture = async (video: HTMLVideoElement | null) => {
    if (!video) return;
    const pip = video as PipVideo;
    if (pip.webkitSetPresentationMode && pip.webkitPresentationMode !== 'picture-in-picture') {
        pip.webkitSetPresentationMode('picture-in-picture');
        return;
    }
    if (video.requestPictureInPicture) await video.requestPictureInPicture();
};

const exitPictureInPicture = async (video: HTMLVideoElement | null) => {
    const pip = video as PipVideo | null;
    if (pip?.webkitSetPresentationMode && pip.webkitPresentationMode === 'picture-in-picture') {
        pip.webkitSetPresentationMode('inline');
        return;
    }
    if (typeof document !== 'undefined' && document.pictureInPictureElement) {
        await document.exitPictureInPicture();
    }
};

const fullscreenElement = () => {
    const doc = document as FullscreenDocument;
    return doc.fullscreenElement || doc.webkitFullscreenElement || null;
};

const requestPlayerFullscreen = async (shell: HTMLElement | null, video: HTMLVideoElement | null) => {
    if (shell) {
        const el = shell as FullscreenElement;
        const request = el.requestFullscreen || el.webkitRequestFullscreen;
        if (request) {
            await request.call(el);
            return;
        }
    }
    const ios = video as IosVideo | null;
    if (ios?.webkitEnterFullscreen) ios.webkitEnterFullscreen();
};

const exitPlayerFullscreen = async () => {
    if (!fullscreenElement()) return;
    const doc = document as FullscreenDocument;
    const exit = doc.exitFullscreen || doc.webkitExitFullscreen;
    if (exit) await exit.call(doc);
};

const hlsErrorMessage = (data: { response?: { code?: number; text?: string; data?: unknown } }, fallback: string) => {
    const raw = String(data?.response?.text || (typeof data?.response?.data === 'string' ? data.response.data : '') || '').trim();
    if (raw) {
        try {
            const parsed = JSON.parse(raw);
            if (parsed?.error) {
                return parsed.detail ? `${parsed.error} ${String(parsed.detail).slice(0, 160)}` : String(parsed.error);
            }
        } catch {
            if (!raw.includes('#EXTM3U') && raw.length < 180) return raw;
        }
    }
    const code = Number(data?.response?.code);
    if (Number.isFinite(code) && code > 0) return `${fallback} (${code})`;
    return fallback;
};

// The DVR channel list for in-player channel changes. Cached so flicking through channels
// does not re-read the lineup from Plex on every press.
let liveSourcesCache: { at: number; data: Awaited<ReturnType<typeof fetchLiveTvSources>> } | null = null;
const LIVE_SOURCES_TTL_MS = 5 * 60 * 1000;

/** The channel `steps` away from the one `item` is on (wraps round), as a tunable item. */
const liveChannelStepItem = async (item: PlayerItem, steps: number): Promise<PlayerItem | null> => {
    if (!liveSourcesCache || Date.now() - liveSourcesCache.at > LIVE_SOURCES_TTL_MS) {
        liveSourcesCache = { at: Date.now(), data: await fetchLiveTvSources() };
    }
    const sources = liveSourcesCache.data?.sources || [];
    const dvrId = String(item.liveDvrId || '').trim();
    const source = sources.find((row) => dvrId && String(row.id) === dvrId)
        || sources.find((row) => !item.serverId || String(row.serverId) === String(item.serverId));
    const channels = source?.channels || [];
    if (!channels.length) return null;
    const ids = [item.liveChannelId, item.liveChannelNumber]
        .map((value) => String(value || '').trim())
        .filter(Boolean);
    const index = channels.findIndex((row) => ids.includes(row.id) || ids.includes(row.number));
    const from = index >= 0 ? index : 0;
    const channel = channels[(((from + steps) % channels.length) + channels.length) % channels.length];
    if (!channel) return null;
    const label = [channel.number, channel.title || channel.callSign].filter(Boolean).join(' ');
    return {
        ...item,
        ratingKey: `live:${channel.dvrId || source?.id}:${channel.id}`,
        title: label || 'Live TV',
        thumb: channel.thumb || item.thumb,
        type: 'liveAiring',
        serverId: channel.serverId || source?.serverId || item.serverId,
        liveDvrId: String(channel.dvrId || source?.id || dvrId),
        liveChannelId: channel.id,
        liveChannelNumber: channel.number,
        liveChannelTitle: channel.title,
        liveStartsAt: null,
        liveEndsAt: null,
        durationMs: null,
    } as PlayerItem;
};

const stopPlaybackSession = (
    sessionId?: string | null,
    serverId?: string | null,
    ratingKey?: string | null,
    opts?: { timeMs?: number; durationMs?: number; live?: boolean },
) => {
    const id = String(sessionId || '').trim();
    if (!id) return Promise.resolve();
    const key = String(ratingKey || '').trim();
    // Only report a stop when the caller knows where playback is. "Stopped at 0" from a
    // stream swap or a native close overwrote the real resume point on the server.
    const stopWork = Promise.all([
        key && !opts?.live && opts?.timeMs != null
            ? reportMediaPlayerTimeline({
                ratingKey: key,
                sessionId: id,
                state: 'stopped',
                timeMs: Math.max(0, Math.floor(opts?.timeMs || 0)),
                durationMs: Math.max(0, Math.floor(opts?.durationMs || 0)),
                serverId,
            })
            : Promise.resolve(),
        stopMediaPlayerTranscode(id, { serverId, ratingKey: key || null, live: opts?.live === true }),
    ]).then(() => undefined);
    return Promise.race([
        stopWork,
        new Promise<void>((resolve) => window.setTimeout(resolve, 4000)),
    ]);
};

const TrackPicker: React.FC<{
    label: string;
    value: string;
    options: PickerOption[];
    open: boolean;
    onToggle: () => void;
    onChange: (id: string) => void;
}> = ({ label, value, options, open, onToggle, onChange }) => {
    if (!options.length) return null;
    const selected = options.find((row) => row.id === value)?.label || label;
    return (
        <div className="relative" onClick={(event) => event.stopPropagation()}>
            <button
                type="button"
                onClick={(event) => {
                    event.stopPropagation();
                    onToggle();
                }}
                className="inline-flex max-w-[9.5rem] items-center truncate rounded-full bg-white/10 px-3 py-1.5 text-white hover:bg-white/20"
                aria-haspopup="listbox"
                aria-expanded={open}
                aria-label={label}
            >
                <span className="truncate">{selected}</span>
            </button>
            {open ? (
                <div
                    className="absolute bottom-full left-0 z-20 mb-2 max-h-56 min-w-[13rem] overflow-y-auto rounded-xl border border-white/15 bg-black/95 py-1 shadow-2xl"
                    role="listbox"
                    aria-label={label}
                >
                    <p className="px-3 py-1 text-[10px] font-black uppercase tracking-widest text-white/45">{label}</p>
                    {options.map((row) => (
                        <button
                            key={row.id || 'off'}
                            type="button"
                            role="option"
                            aria-selected={row.id === value}
                            onClick={() => onChange(row.id)}
                            className={`block w-full px-3 py-2 text-left text-xs font-bold hover:bg-white/10 ${row.id === value ? 'text-plex' : 'text-white'}`}
                        >
                            {row.label}
                        </button>
                    ))}
                </div>
            ) : null}
        </div>
    );
};

const seekBy = (video: HTMLVideoElement | null, deltaSeconds: number) => {
    if (!video) return;
    const next = Math.max(0, video.currentTime + deltaSeconds);
    const duration = Number.isFinite(video.duration) && video.duration > 0 ? video.duration : next;
    video.currentTime = Math.min(duration, next);
};

const skipChapter = (
    video: HTMLVideoElement | null,
    chapters: Array<{ startMs: number; title?: string }> | undefined,
    direction: 1 | -1,
) => {
    if (!video || !chapters?.length) return;
    const posMs = Math.max(0, Math.floor((video.currentTime || 0) * 1000));
    const starts = chapters
        .map((row) => Number(row.startMs) || 0)
        .filter((ms) => ms >= 0)
        .sort((a, b) => a - b);
    if (direction > 0) {
        const next = starts.find((ms) => ms > posMs + 1200);
        if (next != null) video.currentTime = next / 1000;
        return;
    }
    const previous = [...starts].reverse().find((ms) => ms < posMs - 1200);
    video.currentTime = (previous != null ? previous : 0) / 1000;
};

/** Missing cast is fetched this long into playback, never while the stream is starting. */
const CAST_FETCH_DELAY_MS = 30_000;

/** Native cast strip: up to 24 people, photos sized for its round cards. */
const NATIVE_CAST_MAX = 24;
/** Who's on screen compares against this many (the strip still shows 24): a show's whole roster. */
const NATIVE_FACE_CAST_MAX = 100;
const nativeCastPayload = (people: PlayerPersonCredit[], max = NATIVE_CAST_MAX) => people
    .filter((row) => row?.name)
    .slice(0, max)
    .map((row) => ({
        id: String(row.id || row.name),
        name: row.name,
        role: row.role || '',
        thumb: row.thumb
            ? portalUrl(resizePlexArtUrl(plexImageUrl(row.thumb, 200, 300, { quality: PLAYER_POSTER_QUALITY }), 200, 300))
            : '',
    }));

/** Episode guests first, then the show's main cast, one card per person. */
const mergeCast = (...lists: Array<PlayerPersonCredit[] | null | undefined>) => {
    const seen = new Set<string>();
    const out: PlayerPersonCredit[] = [];
    for (const list of lists) {
        for (const row of list || []) {
            const key = String(row?.name || '').trim().toLowerCase();
            if (!key || seen.has(key)) continue;
            seen.add(key);
            out.push(row);
        }
    }
    return out;
};

/** The episode page's order: people only in this episode first (guest stars), then the regular cast. */
const castLikeTitlePage = (own: PlayerPersonCredit[], show: PlayerPersonCredit[]) => {
    const showNames = new Set(show.map((row) => String(row?.name || '').trim().toLowerCase()));
    const guests = own.filter((row) => !showNames.has(String(row?.name || '').trim().toLowerCase()));
    const guestNames = new Set(guests.map((row) => String(row?.name || '').trim().toLowerCase()));
    return mergeCast(guests, own.filter((row) => !guestNames.has(String(row?.name || '').trim().toLowerCase())), show);
};

/** The native player's session for a music track (title, artist, art, disc print, track line, heart). */
const nativeMusicSession = (item: PlayerItem, nextItem?: PlayerItem | null): NativePlayerSessionPayload => {
    const poster = item.thumb ? plexImageUrl(item.thumb, 600, 600, { quality: 70 }) : '';
    const disc = artistDiscImage(item);
    return {
        ratingKey: item.ratingKey,
        title: item.title,
        subtitle: item.showTitle || item.seasonTitle || '',
        meta: '',
        metaParts: null,
        music: true,
        posterUrl: poster ? nativePlaybackAuth(poster).url : '',
        trackLine: musicTrackLine(item),
        loved: Number(item.userRating || 0) >= 10,
        albumKey: String(item.parentRatingKey || ''),
        discUrl: disc ? nativePlaybackAuth(disc).url : '',
        durationMs: item.durationMs || 0,
        nextItem: nativeNextItemPayload(nextItem || null),
    };
};

const nativeNextItemPayload = (item?: PlayerItem | null) => {
    if (!item?.ratingKey) return { ratingKey: '', title: '' as string | undefined, thumb: '' };
    const thumb = item.thumb
        ? portalUrl(resizePlexArtUrl(plexImageUrl(item.thumb, 480, 270, { quality: PLAYER_POSTER_QUALITY }), 480, 270))
        : '';
    // Up Next card: "S2 · E5 · 42m" (or "2024 · 1h 52m") and a short synopsis.
    const minutes = Math.round((Number(item.durationMs) || 0) / 60000);
    const runtime = minutes >= 60 ? `${Math.floor(minutes / 60)}h ${minutes % 60}m` : (minutes > 0 ? `${minutes}m` : '');
    const code = item.type === 'episode' && item.parentIndex != null && item.index != null
        ? `S${item.parentIndex} · E${item.index}`
        : (item.year ? String(item.year) : '');
    const meta = [code, runtime].filter(Boolean).join(' · ');
    const summary = String(item.summary || '').trim().slice(0, 260);
    return { ratingKey: item.ratingKey, title: item.title, thumb, meta, summary };
};

const bufferedRanges = (video: HTMLVideoElement | null) => {
    const ranges: Array<{ startMs: number; endMs: number }> = [];
    if (!video) return ranges;
    try {
        for (let i = 0; i < video.buffered.length; i += 1) {
            ranges.push({ startMs: video.buffered.start(i) * 1000, endMs: video.buffered.end(i) * 1000 });
        }
    } catch {
        /* ignore */
    }
    return ranges;
};

/** Music: "Track 4" (and "Disc 2" on a multi-disc album) for the player's info line. */
const musicTrackLine = (item: PlayerItem) => {
    const track = Number(item.index) || 0;
    const disc = Number(item.parentIndex) || 0;
    return [track ? `Track ${track}` : '', disc > 1 ? `Disc ${disc}` : ''].filter(Boolean).join(' · ');
};

/** The artist's picture for the CD print (music): the track's Plex image URL with the artist's thumb path swapped in. */
const artistDiscImage = (item: PlayerItem): string => {
    const path = String((item as PlayerItem & { grandparentThumbPath?: string | null }).grandparentThumbPath || '').trim();
    if (!path || !item.thumb) return '';
    try {
        const url = new URL(plexImageUrl(item.thumb, 600, 600, { quality: 70 }), window.location.href);
        if (!url.searchParams.has('url')) return '';
        url.searchParams.set('url', path);
        url.searchParams.set('width', '600');
        url.searchParams.set('height', '600');
        return url.toString();
    } catch {
        return '';
    }
};

export const MediaPlayerVideo: React.FC<Props> = ({
    session,
    watchTogether = false,
    onClose,
    autoplayNext = false,
    autoSkipIntro = false,
    autoSkipCredits = false,
    playNextQueue = [],
    onConsumePlayNext,
    onPlayItem,
    onPrepareGapless,
    onAdoptGapless,
    onPlaybackError,
}) => {
    const { t } = useDiscoverI18n();
    const [playerSettings] = usePlayerSettings();
    useEffect(() => {
        pausePlayerBackgroundLoads();
        return () => resumePlayerBackgroundLoads();
    }, []);
    const videoRef = useRef<HTMLVideoElement>(null);
    const overlayRef = useRef<HTMLDivElement>(null);
    const hlsRef = useRef<Hls | null>(null);
    const localPrefs = useRef(readLocalPlaybackPrefs());
    const [error, setError] = useState<string | null>(null);
    const [paused, setPaused] = useState(true);
    const [ready, setReady] = useState(false);
    const [fullscreen, setFullscreen] = useState(false);
    const [chrome, setChrome] = useState<'theater' | 'mini'>('theater');
    const [pip, setPip] = useState(false);
    const [pipSupported, setPipSupported] = useState(false);
    const [currentMs, setCurrentMs] = useState(0);
    const [durationMs, setDurationMs] = useState(session.item.durationMs || 0);
    const [buffered, setBuffered] = useState<Array<{ startMs: number; endMs: number }>>([]);
    const [playbackSrc, setPlaybackSrc] = useState(session.src);
    const [nativeExclusive, setNativeExclusive] = useState(() => isPlexNativePlayback());
    const [nativeCover, setNativeCover] = useState(() => isPlexNativePlayback());
    const [nativeMinimized, setNativeMinimized] = useState(false);
    const [qualityId, setQualityId] = useState(session.qualityId || '');
    const [audioStreamId, setAudioStreamId] = useState(session.audioStreamId || '');
    const [subtitleStreamId, setSubtitleStreamId] = useState(session.subtitleStreamId || '');
    const [openMenu, setOpenMenu] = useState<'quality' | 'audio' | 'subtitles' | 'speed' | 'version' | 'chapters' | null>(null);
    const [muted, setMuted] = useState(localPrefs.current.muted);
    const [volume, setVolume] = useState(localPrefs.current.volume);
    const [speed, setSpeed] = useState(localPrefs.current.speed);
    const [playbackMode, setPlaybackMode] = useState(session.playbackMode || playbackModeFromSrc(session.src, session.qualityId, session.canCopyOriginal));
    const [nextItem, setNextItem] = useState<PlayerItem | null>(null);
    const [previousItem, setPreviousItem] = useState<PlayerItem | null>(null);
    const [skippedIntro, setSkippedIntro] = useState(false);
    const [skippedCredits, setSkippedCredits] = useState(false);
    const [dismissedUpNext, setDismissedUpNext] = useState(false);
    const [upNextIn, setUpNextIn] = useState(10);
    const [relatedItems, setRelatedItems] = useState<PlayerItem[]>([]);
    const relatedItemsRef = useRef<PlayerItem[]>([]);
    /** Cast for the native strip; starts with the session item's own and grows with the show's. */
    const castRef = useRef<PlayerPersonCredit[]>(session.item.cast || []);
    relatedItemsRef.current = relatedItems;
    const [controlsVisible, setControlsVisible] = useState(true);
    const currentMsRef = useRef(0);
    const durationMsRef = useRef(session.item.durationMs || 0);
    const volumeRef = useRef(localPrefs.current.volume);
    const mutedRef = useRef(localPrefs.current.muted);
    const speedRef = useRef(localPrefs.current.speed);
    const applyingRemoteRef = useRef(false);
    const lastSeekIdRef = useRef<string | null>(null);
    /** Suppress WT buffering reports after a remote seek (avoids PMS rebuild storms). */
    const wtRemoteSeekGuardUntilRef = useRef(0);
    const watchTogetherRef = useRef(watchTogether);
    watchTogetherRef.current = watchTogether;
    const sendTimelineRef = useRef<(
        state: 'playing' | 'paused' | 'buffering' | 'stopped',
        timeMs?: number,
        extra?: { ended?: boolean; watchedHandled?: boolean },
    ) => void>(() => {});
    const onPlayItemRef = useRef(onPlayItem);
    const onConsumePlayNextRef = useRef(onConsumePlayNext);
    const queuedNextKeyRef = useRef<string | null>(null);
    const playNextQueueRef = useRef(playNextQueue);
    playNextQueueRef.current = playNextQueue;
    const autoplayNextRef = useRef(autoplayNext);
    autoplayNextRef.current = autoplayNext;
    const nextItemRef = useRef<PlayerItem | null>(null);
    const previousItemRef = useRef<PlayerItem | null>(null);
    const queuedNext = playNextQueue[0] || null;
    const upNextItem = queuedNext || nextItem;
    const fallbackUsedRef = useRef(false);
    /** 0 = none, 1 = DP→HLS done, 2 = HLS→1080p done (matches ExoPlayer ladder). */
    const streamFallbackStageRef = useRef(0);
    const nativeFileHlsFallbackRef = useRef(false);
    const clickTimerRef = useRef<number>(0);
    const lastTapRef = useRef<{ at: number; x: number } | null>(null);
    const hideTimerRef = useRef<number>(0);
    const streamRestartGenRef = useRef(0);
    /** Cancels superseded native stream rebuilds (seek / track / quality) so ghosts don't pile up. */
    const streamChangeGenRef = useRef(0);
    /** Blocks timeline pings while stop→start rebuild runs (avoids resurrecting stopped sessions). */
    const streamRebuildInFlightRef = useRef(false);
    const voiceActivityAvailableRef = useRef(false);
    const pausePositionMsRef = useRef(-1);
    const playbackSrcRef = useRef(session.src);
    const nativeExclusiveRef = useRef(nativeExclusive);
    nativeExclusiveRef.current = nativeExclusive;
    const nativeTimelineStateRef = useRef<'playing' | 'paused' | 'buffering'>('playing');
    /** Watch Together: the last settled play/pause state of the native player (buffering does not count). */
    const wtNativeStateRef = useRef<'playing' | 'paused'>('playing');
    /** The native player's last reported state, for the Open Watch Party adapter to read. */
    const owpNativeRef = useRef<{ state: 'playing' | 'paused' | 'buffering'; seen: boolean }>({ state: 'paused', seen: false });
    const onCloseRef = useRef(onClose);
    onCloseRef.current = onClose;
    const onPlaybackErrorRef = useRef(onPlaybackError);
    onPlaybackErrorRef.current = onPlaybackError;
    const nativeClosedRef = useRef(false);
    const nativeLiveRef = useRef(false);
    const nativeMinimizedRef = useRef(false);
    const sessionRef = useRef(session);
    sessionRef.current = session;
    // Live TV channel presses gathered until the remote goes quiet: one tune per stop.
    // `target` is the channel last asked for, so a press during a tune steps from there.
    const liveZapRef = useRef<{ steps: number; timer: number; target: PlayerItem | null }>({ steps: 0, timer: 0, target: null });
    const musicPublishRef = useRef<{ sig: string; at: number } | null>(null);
    const publishMusicNowPlaying = (minimized = nativeMinimizedRef.current) => {
        if (typeof window === 'undefined') return;
        const item = sessionRef.current.item;
        if (!minimized || !isMusicPlayerItem(item) || nativeClosedRef.current) {
            musicPublishRef.current = null;
            window.dispatchEvent(new CustomEvent(MUSIC_NOW_PLAYING_EVENT, { detail: null }));
            return;
        }
        // Position ticks arrive many times a second; the widget only shows whole seconds, so repeat
        // publishes of the same track and state are spread out (each one re-renders the widget and
        // makes the native chrome rescan, which made the app feel laggy while music played).
        const paused = nativeTimelineStateRef.current === 'paused';
        const sig = `${item.ratingKey}|${paused ? 1 : 0}`;
        const now = Date.now();
        const last = musicPublishRef.current;
        if (last && last.sig === sig && now - last.at < 4000) return;
        musicPublishRef.current = { sig, at: now };
        window.dispatchEvent(new CustomEvent(MUSIC_NOW_PLAYING_EVENT, {
            detail: {
                item,
                paused: nativeTimelineStateRef.current === 'paused',
                positionMs: currentMsRef.current,
                durationMs: durationMsRef.current,
                minimized: true,
            },
        }));
    };
    const publishMusicNowPlayingRef = useRef(publishMusicNowPlaying);
    publishMusicNowPlayingRef.current = publishMusicNowPlaying;
    const nativeOpenGenRef = useRef(0);
    const qualityIdRef = useRef(qualityId);
    const audioStreamIdRef = useRef(audioStreamId);
    const subtitleStreamIdRef = useRef(subtitleStreamId);
    qualityIdRef.current = qualityId;
    audioStreamIdRef.current = audioStreamId;
    subtitleStreamIdRef.current = subtitleStreamId;
    const [miniWidth, setMiniWidth] = useState(() => readMiniPlayerWidth());
    const [miniResizing, setMiniResizing] = useState(false);
    const [chromeLogoFailed, setChromeLogoFailed] = useState(false);
    const [chromeLogoReady, setChromeLogoReady] = useState(false);
    const miniDragRef = useRef<{
        pointerId: number;
        startX: number;
        startY: number;
        startWidth: number;
        axis: 'both' | 'x' | 'y';
        previousCursor: string;
        previousUserSelect: string;
    } | null>(null);

    const qualities = session.qualities || [];
    const audioTracks = session.audioTracks || [];
    const subtitles = session.subtitles || [];
    const versions = session.versions || [];
    const markers = session.markers || { intro: null, credits: null };
    const mediaIndex = String(session.mediaIndex || 0);
    const chromeLogoUrl = plexLogoUrl(session.item.logo);
    const showChromeLogo = Boolean(chromeLogoUrl) && !chromeLogoFailed && chromeLogoReady;
    // Top-left details under the title: "S1 · E1 · July 26, 2026" (year for movies).
    const chromeDetails = (isMusicPlayerItem(session.item) ? [] : [
        { text: session.item.type === 'episode' ? formatEpisodeCode(session.item) : '', future: false },
        session.item.type === 'episode'
            ? {
                text: formatPlayerDate(session.item.originallyAvailableAt),
                future: isFuturePlayerDate(session.item.originallyAvailableAt),
            }
            : { text: session.item.type === 'movie' ? String(session.item.year || '').trim() : '', future: false },
    ]).filter((part) => part.text);

    useEffect(() => {
        onPlayItemRef.current = onPlayItem;
    }, [onPlayItem]);
    const onPrepareGaplessRef = useRef(onPrepareGapless);
    onPrepareGaplessRef.current = onPrepareGapless;
    const onAdoptGaplessRef = useRef(onAdoptGapless);
    onAdoptGaplessRef.current = onAdoptGapless;
    /** Music, gapless: the next track lined up in the player (its session, ready to take over). */
    const gaplessRef = useRef<{ key: string; session: PlayerPlaySession; fromQueue: boolean } | null>(null);
    useEffect(() => {
        const bridge = typeof window !== 'undefined' ? window.NativeMediaPlayer : undefined;
        if (!bridge?.addListener || !bridge.queueNext) return undefined;
        const handles: Array<{ remove: () => void }> = [];
        let disposed = false;
        const listen = async (event: string, cb: (data: Record<string, unknown>) => void) => {
            const handle = await bridge.addListener(event, cb);
            if (disposed) handle.remove();
            else handles.push(handle);
        };
        // The player is ~25 s from the end of a song: get the next one's stream and line it up.
        void listen('prepareNext', (data) => {
            const key = String(data.ratingKey || '').trim();
            if (!key || gaplessRef.current?.key === key) return;
            const queued = playNextQueueRef.current[0];
            const neighbor = nextItemRef.current;
            const item = queued?.ratingKey === key ? queued : (neighbor?.ratingKey === key ? neighbor : null);
            if (!item || !isMusicPlayerItem(item) || !onPrepareGaplessRef.current) return;
            void (async () => {
                const next = await onPrepareGaplessRef.current!(item).catch(() => null);
                if (!next || disposed) return;
                const src = buildNativePlaybackSrc(item.ratingKey, next, {
                    qualityId: nativeSafeQualityId(next.qualityId),
                    audioStreamId: next.audioStreamId || '',
                    subtitleStreamId: '',
                    mediaIndex: next.mediaIndex || 0,
                    offsetMs: 0,
                });
                const auth = nativePlaybackAuth(src);
                const after = queued?.ratingKey === key ? playNextQueueRef.current[1] : null;
                gaplessRef.current = { key, session: next, fromQueue: queued?.ratingKey === key };
                await queueNativePlayerNext({ url: auth.url, headers: auth.headers, session: nativeMusicSession(next.item, after) });
            })();
        });
        // The player moved on to the lined-up song by itself: it is now the playing one (no new stream).
        void listen('advanced', (data) => {
            const key = String(data.ratingKey || '').trim();
            const ready = gaplessRef.current;
            gaplessRef.current = null;
            if (!ready || ready.key !== key) return;
            if (ready.fromQueue) onConsumePlayNextRef.current?.();
            onAdoptGaplessRef.current?.({ ...ready.session, gaplessAdopted: true });
        });
        return () => {
            disposed = true;
            handles.forEach((handle) => handle.remove());
        };
    }, []);
    useEffect(() => {
        onConsumePlayNextRef.current = onConsumePlayNext;
    }, [onConsumePlayNext]);
    useEffect(() => {
        queuedNextKeyRef.current = queuedNext?.ratingKey || null;
    }, [queuedNext?.ratingKey]);
    useEffect(() => {
        nextItemRef.current = upNextItem;
    }, [upNextItem]);
    useEffect(() => {
        if (!nativeLiveRef.current) return;
        const next = upNextItem;
        void updateNativePlayerSession({
            nextItem: nativeNextItemPayload(next),
        });
    }, [upNextItem]);
    useEffect(() => {
        previousItemRef.current = previousItem;
    }, [previousItem]);
    useEffect(() => {
        if (queuedNext) setDismissedUpNext(false);
    }, [queuedNext?.ratingKey]);
    useEffect(() => {
        currentMsRef.current = currentMs;
    }, [currentMs]);
    useEffect(() => {
        if (!watchTogether) return undefined;
        const client = getWatchTogetherClient();
        let reportTimer = 0;
        let seekCooldownTimer = 0;
        let lastRemoteSeekAt = 0;
        let pendingSeekMs: number | null = null;
        const WT_SEEK_COOLDOWN_MS = 2500;
        const WT_MAX_STALE_REWIND_MS = 30000;
        const markRemoteSeek = () => {
            lastRemoteSeekAt = Date.now();
            wtRemoteSeekGuardUntilRef.current = lastRemoteSeekAt + 4000;
        };
        const applyPosition = async (positionMs: number) => {
            if (streamRebuildInFlightRef.current) return;
            const next = Math.max(0, Math.floor(positionMs || 0));
            currentMsRef.current = next;
            setCurrentMs(next);
            markRemoteSeek();
            if (nativeLiveRef.current) {
                await seekNativePlayer(next);
                return;
            }
            const video = videoRef.current;
            if (video) video.currentTime = next / 1000;
        };
        const schedulePosition = (positionMs: number, force: boolean) => {
            const next = Math.max(0, Math.floor(positionMs || 0));
            const elapsed = Date.now() - lastRemoteSeekAt;
            if (!force && elapsed < WT_SEEK_COOLDOWN_MS) {
                pendingSeekMs = next;
                if (!seekCooldownTimer) {
                    seekCooldownTimer = window.setTimeout(() => {
                        seekCooldownTimer = 0;
                        const queued = pendingSeekMs;
                        pendingSeekMs = null;
                        if (queued != null) void applyPosition(queued);
                    }, WT_SEEK_COOLDOWN_MS - elapsed);
                }
                return;
            }
            pendingSeekMs = null;
            void applyPosition(next);
        };
        const applyPaused = async (shouldPause: boolean) => {
            setPaused(shouldPause);
            if (nativeLiveRef.current) {
                // Remember it first, so the native player's next progress report is not mistaken
                // for this person pressing pause and sent back to everyone.
                wtNativeStateRef.current = shouldPause ? 'paused' : 'playing';
                await setNativePlayerPaused(shouldPause);
                return;
            }
            const video = videoRef.current;
            if (!video) return;
            if (shouldPause) video.pause();
            else void video.play().catch(() => undefined);
        };
        if (client.isOwp) {
            // Open Watch Party: hand the SDK a player it can read and command. It follows the room's play,
            // pause, seek and rate itself (and waits for slow players); presses here go to the room through
            // client.play / pause / seek.
            const guard = async (run: () => Promise<void> | void) => {
                applyingRemoteRef.current = true;
                try {
                    await run();
                } finally {
                    window.setTimeout(() => { applyingRemoteRef.current = false; }, 600);
                }
            };
            const adapter: PlayerAdapter = {
                get positionMs() {
                    if (nativeLiveRef.current) return Math.max(0, Math.floor(currentMsRef.current || 0));
                    const video = videoRef.current;
                    return video ? Math.max(0, Math.floor((video.currentTime || 0) * 1000)) : Math.max(0, Math.floor(currentMsRef.current || 0));
                },
                get durationMs() {
                    const known = Math.floor(durationMsRef.current || 0);
                    return known > 0 ? known : null;
                },
                get paused() {
                    if (nativeLiveRef.current) return owpNativeRef.current.state === 'paused';
                    return videoRef.current ? videoRef.current.paused : true;
                },
                get buffering() {
                    if (nativeLiveRef.current) return owpNativeRef.current.state === 'buffering';
                    const video = videoRef.current;
                    return Boolean(video && !video.paused && video.readyState < 3);
                },
                get firstFrameShown() {
                    if (nativeLiveRef.current) return owpNativeRef.current.seen;
                    return Boolean(videoRef.current && videoRef.current.readyState >= 2);
                },
                seekAccuracyMs: 700,
                play: () => guard(() => applyPaused(false)),
                pause: () => guard(() => applyPaused(true)),
                seek: (positionMs) => guard(() => applyPosition(positionMs)),
            };
            const attach = () => {
                const ref = client.owpChoice;
                if (ref) client.attachOwpPlayer(adapter, ref);
            };
            attach();
            // The match can change (a new title, or the library search finishing): follow it.
            const offChoice = client.onState(() => attach());
            const nudge = window.setInterval(() => client.owpPlayerChanged(), 1500);
            return () => {
                offChoice();
                window.clearInterval(nudge);
                client.detachOwpPlayer(adapter);
                window.clearTimeout(seekCooldownTimer);
            };
        }
        const off = client.onState((state) => {
            if (!state) return;
            // Own non-corrective updates: still ack seek barrier, but do not
            // re-apply pause/seek (solo buffering used to seek us to 0 → BAD_HTTP).
            if (state.originClientId && state.originClientId === client.localClientId && !state.corrective) {
                if (state.waitingForSeekReady && state.seekId) {
                    client.seekReady(state.seekId);
                }
                return;
            }
            applyingRemoteRef.current = true;
            void (async () => {
                try {
                    if (state.waitingForSeekReady && state.seekId) {
                        if (lastSeekIdRef.current !== state.seekId) {
                            lastSeekIdRef.current = state.seekId;
                            schedulePosition(state.positionMs, true);
                        }
                        client.seekReady(state.seekId);
                        return;
                    }
                    const local = Math.max(0, Math.floor(currentMsRef.current || 0));
                    const remote = Math.max(0, Math.floor(state.positionMs || 0));
                    // Refuse stale rewinds (room stuck at 0) unless this is an
                    // explicit seek barrier — those restarts spam PMS hard.
                    const staleRewind = !state.waitingForSeekReady
                        && local > WT_MAX_STALE_REWIND_MS
                        && remote < local - WT_MAX_STALE_REWIND_MS;
                    if (!staleRewind && (state.corrective || Math.abs(local - remote) >= 1500)) {
                        schedulePosition(remote, !!state.corrective);
                    }
                    await applyPaused(!state.playing);
                } finally {
                    window.setTimeout(() => {
                        applyingRemoteRef.current = false;
                    }, 250);
                }
            })();
        });
        reportTimer = window.setInterval(() => {
            if (!watchTogetherRef.current || applyingRemoteRef.current) return;
            if (nativeLiveRef.current) return; // native onProgress already reports
            const video = videoRef.current;
            const pos = video
                ? Math.max(0, Math.floor((video.currentTime || 0) * 1000))
                : Math.max(0, Math.floor(currentMsRef.current || 0));
            client.report(pos, false);
        }, 2000);
        return () => {
            off();
            window.clearInterval(reportTimer);
            window.clearTimeout(seekCooldownTimer);
        };
    }, [watchTogether]);
    useEffect(() => {
        durationMsRef.current = durationMs;
    }, [durationMs]);
    useEffect(() => {
        volumeRef.current = volume;
    }, [volume]);
    useEffect(() => {
        mutedRef.current = muted;
    }, [muted]);
    useEffect(() => {
        speedRef.current = speed;
    }, [speed]);
    useEffect(() => {
        writeLocalPlaybackPrefs({ volume, muted, speed });
    }, [muted, speed, volume]);

    useEffect(() => {
        streamRestartGenRef.current += 1;
        playbackSrcRef.current = session.src;
        setPlaybackSrc(session.src);
        setQualityId(session.qualityId || '');
        setAudioStreamId(session.audioStreamId || '');
        setSubtitleStreamId(session.subtitleStreamId || '');
        setOpenMenu(null);
        currentMsRef.current = session.offsetMs || 0;
        durationMsRef.current = session.item.durationMs || 0;
        nativeTimelineStateRef.current = 'playing';
        setCurrentMs(session.offsetMs || 0);
        setDurationMs(session.item.durationMs || 0);
        setPlaybackMode(session.playbackMode || playbackModeFromSrc(session.src, session.qualityId, session.canCopyOriginal));
        setSkippedIntro(false);
        setSkippedCredits(false);
        setDismissedUpNext(false);
        setUpNextIn(10);
        setError(null);
        setBuffered([]);
        setControlsVisible(true);
        fallbackUsedRef.current = false;
        nativeFileHlsFallbackRef.current = false;
        streamFallbackStageRef.current = 0;
        setNativeExclusive(isPlexNativePlayback());
        setNativeCover(isPlexNativePlayback() && !nativeMinimizedRef.current);
    }, [session.sessionId]);

    useEffect(() => {
        setChromeLogoFailed(false);
        setChromeLogoReady(false);
        if (!chromeLogoUrl) {
            setChromeLogoFailed(true);
            return undefined;
        }
        let cancelled = false;
        const img = new Image();
        const finish = (ok: boolean) => {
            if (cancelled) return;
            if (ok && img.naturalWidth > 0) setChromeLogoReady(true);
            else setChromeLogoFailed(true);
        };
        img.onload = () => finish(true);
        img.onerror = () => finish(false);
        img.src = chromeLogoUrl;
        if (img.complete) finish(img.naturalWidth > 0);
        return () => { cancelled = true; };
    }, [chromeLogoUrl, session.item.ratingKey]);

    // Capacitor ExoPlayer: prefer native decode when the plugin is present.
    useEffect(() => {
        if (typeof window === 'undefined' || !window.__PLEX_CLIENT__) return undefined;
        let cancelled = false;
        let nativeOpenGen = 0;
        let coverTimer = 0;

        const offlineLocal = !!session.offlineLocal;

        const absoluteWithAuth = (src: string) => {
            if (/^file:|^content:/i.test(String(src || ''))) {
                return { url: String(src), headers: {} as Record<string, string> };
            }
            const absolute = portalUrl(src);
            let parsed: URL | null = null;
            try {
                parsed = new URL(absolute, window.location.href);
            } catch {
                parsed = null;
            }
            const plexServerUrl = !!(
                parsed
                && parsed.origin !== window.location.origin
                && !parsed.pathname.includes('/api/media-player/')
            );
            if (plexServerUrl && parsed) {
                const token = parsed.searchParams.get('X-Plex-Token') || parsed.searchParams.get('access_token') || '';
                let clientIdentifier = 'streampilot-android';
                try {
                    clientIdentifier = localStorage.getItem('plexClient.plexClientId') || clientIdentifier;
                } catch {
                    /* ignore */
                }
                const headers: Record<string, string> = {
                    'X-Plex-Product': 'StreamPilot',
                    'X-Plex-Platform': 'Android',
                    'X-Plex-Device': 'Android TV',
                    'X-Plex-Client-Identifier': clientIdentifier,
                };
                if (token) headers['X-Plex-Token'] = token;
                return { url: parsed.toString(), headers };
            }
            const token = getSessionToken();
            if (!token) return { url: absolute, headers: { [PORTAL_CSRF_HEADER]: PORTAL_CSRF_VALUE } as Record<string, string> };
            let withToken = absolute;
            try {
                const url = parsed || new URL(absolute, window.location.href);
                if (!url.searchParams.get('access_token')) url.searchParams.set('access_token', token);
                withToken = url.toString();
            } catch {
                /* keep absolute */
            }
            return {
                url: withToken,
                headers: {
                    [PORTAL_CSRF_HEADER]: PORTAL_CSRF_VALUE,
                    Authorization: `Bearer ${token}`,
                },
            };
        };

        const logoSrc = plexLogoUrl(session.item.logo);
        const logoAuthUrl = logoSrc ? absoluteWithAuth(logoSrc).url : '';
        const sidecarSubs: NativePlayerTrackOption[] = [];

        const nativeWatchNextPayload = (item: PlayerItem): NativePlayerSessionPayload['watchNext'] => {
            if (item.type !== 'movie' && item.type !== 'episode') return null;
            const episode = item.type === 'episode';
            // Launcher cards are 16:9: the episode still, or the movie backdrop.
            const artPath = episode ? (item.episodeThumb || item.thumb) : (item.art || item.thumb);
            const art = artPath ? absoluteWithAuth(plexImageUrl(artPath, 640, 360, { quality: 75 })) : null;
            return {
                serverId: item.serverId || undefined,
                type: episode ? 'episode' : 'movie',
                title: episode ? (item.showTitle || item.title) : item.title,
                episodeTitle: episode ? item.title : undefined,
                seasonNumber: episode && item.parentIndex ? item.parentIndex : undefined,
                episodeNumber: episode && item.index ? item.index : undefined,
                artUrl: art?.url || undefined,
                artHeaders: art?.headers,
            };
        };

        const timelineFromPlaybackUrl = (src: string, fallbackSessionId: string) => {
            try {
                const parsed = new URL(src, window.location.href);
                if (parsed.pathname.includes('/api/media-player/')) return undefined;
                const token = parsed.searchParams.get('X-Plex-Token')
                    || parsed.searchParams.get('access_token')
                    || '';
                if (!token) return undefined;
                let clientIdentifier = parsed.searchParams.get('X-Plex-Client-Identifier') || '';
                if (!clientIdentifier) {
                    try {
                        clientIdentifier = localStorage.getItem('plexClient.plexClientId') || 'streampilot-android';
                    } catch {
                        clientIdentifier = 'streampilot-android';
                    }
                }
                return {
                    origin: parsed.origin,
                    token,
                    clientId: clientIdentifier,
                    product: parsed.searchParams.get('X-Plex-Product') || 'StreamPilot',
                    version: parsed.searchParams.get('X-Plex-Version') || '1.0.0',
                    platform: parsed.searchParams.get('X-Plex-Platform') || 'Android',
                    device: parsed.searchParams.get('X-Plex-Device') || 'Android TV',
                    deviceName: parsed.searchParams.get('X-Plex-Device-Name') || 'StreamPilot',
                    sessionId: parsed.searchParams.get('X-Plex-Session-Identifier')
                        || parsed.searchParams.get('session')
                        || fallbackSessionId,
                };
            } catch {
                return undefined;
            }
        };

        const buildNativeSession = (item: PlayerItem | null, opts?: {
            qualityId?: string;
            audioStreamId?: string;
            subtitleStreamId?: string;
            mediaIndex?: number;
        }): NativePlayerSessionPayload => ({
            ratingKey: session.item.ratingKey,
            showKey: session.item.grandparentRatingKey || session.item.parentRatingKey || '',
            qualityId: opts?.qualityId ?? qualityIdRef.current ?? session.qualityId ?? '',
            audioStreamId: opts?.audioStreamId ?? audioStreamIdRef.current ?? session.audioStreamId ?? '',
            subtitleStreamId: opts?.subtitleStreamId ?? subtitleStreamIdRef.current ?? session.subtitleStreamId ?? '',
            mediaIndex: opts?.mediaIndex ?? session.mediaIndex ?? 0,
            durationMs: session.item.durationMs || durationMsRef.current || 0,
            qualities: (session.qualities || []).map((row) => ({ id: row.id, label: row.label })),
            audioTracks: (session.audioTracks || []).map((row) => ({
                id: row.id,
                label: row.label,
                language: row.language || row.languageTag || null,
                languageTag: row.languageTag || row.language || null,
                codec: row.codec || null,
                channels: row.channels || null,
            })),
            subtitles: [
                ...(session.subtitles || []).map((row) => ({
                    id: row.id,
                    label: row.label,
                    language: row.language || row.languageTag || null,
                    // Native matches Exo tracks on this ("en"); language is Plex's display name ("English").
                    languageTag: row.languageTag || row.language || null,
                    codec: row.codec || null,
                    embeddedOrdinal: row.embeddedOrdinal ?? null,
                    url: row.url || undefined,
                })),
                ...sidecarSubs,
            ],
            versions: (session.versions || []).map((row) => ({
                id: String(row.mediaIndex),
                label: row.label,
                mediaIndex: row.mediaIndex,
            })),
            markers: session.markers || { intro: null, credits: null },
            cast: nativeCastPayload(castRef.current),
            faceCast: nativeCastPayload(castRef.current, NATIVE_FACE_CAST_MAX),
            nextItem: nativeNextItemPayload(item),
            previousItem: nativeNextItemPayload(previousItemRef.current),
            relatedItems: relatedItemsRef.current.slice(0, 5).map((row) => ({
                ratingKey: row.ratingKey,
                title: row.title,
                thumb: row.thumb || undefined,
            })),
            audioDelayMs: readAvChoice(
                session.item.grandparentRatingKey || session.item.parentRatingKey,
                session.item.ratingKey,
            )?.audioDelayMs,
            playbackMode: session.playbackMode || playbackModeFromSrc(
                playbackSrcRef.current || session.src,
                opts?.qualityId ?? qualityIdRef.current ?? session.qualityId,
                session.canCopyOriginal,
            ),
            source: session.source || null,
            autoplayNext,
            autoSkipIntro: playerSettings.skipIntroMode === 'auto' || autoSkipIntro,
            autoSkipCredits: playerSettings.skipCreditsMode === 'auto' || autoSkipCredits,
            skipIntroMode: playerSettings.skipIntroMode,
            skipCreditsMode: playerSettings.skipCreditsMode,
            rewindOnResumeSec: playerSettings.rewindOnResumeSec,
            audioBoost: playerSettings.audioBoost,
            burnSubtitles: playerSettings.burnSubtitles,
            subtitleDelayMs: playerSettings.subtitleDelayMs,
            subtitleAutoSync: playerSettings.subtitleAutoSync,
            subtitleAutoSyncAvailable: voiceActivityAvailableRef.current,
            audioPassthrough: playerSettings.audioPassthrough,
            autoQuality: playerSettings.autoQuality,
            cinemaTrailerCount: playerSettings.cinemaTrailerCount,
            title: session.item.title,
            subtitle: session.item.showTitle || session.item.seasonTitle || '',
            meta: isMusicPlayerItem(session.item) ? '' : formatNativePlayerMeta(session.item),
            metaParts: isMusicPlayerItem(session.item) ? null : formatNativePlayerMetaParts(session.item),
            logoUrl: isMusicPlayerItem(session.item) ? '' : logoAuthUrl,
            posterUrl: isMusicPlayerItem(session.item) && session.item.thumb
                ? absoluteWithAuth(resizePlexArtUrl(plexImageUrl(session.item.thumb, 600, 600, { quality: 70 }), 600, 600)).url
                : '',
            watchNext: isMusicPlayerItem(session.item) ? null : nativeWatchNextPayload(session.item),
            music: isMusicPlayerItem(session.item),
            trackLine: isMusicPlayerItem(session.item) ? musicTrackLine(session.item) : '',
            loved: isMusicPlayerItem(session.item) ? Number(session.item.userRating || 0) >= 10 : false,
            albumKey: isMusicPlayerItem(session.item) ? String(session.item.parentRatingKey || '') : '',
            discUrl: isMusicPlayerItem(session.item) && artistDiscImage(session.item)
                ? absoluteWithAuth(artistDiscImage(session.item)).url
                : '',
            live: session.live === true,
            liveDebug: session.liveDebug || '',
            chapters: (session.item.chapters || []).map((row) => ({ startMs: row.startMs, title: row.title })),
            previewThumbTemplate: session.previewThumbTemplate || null,
            frameRate: session.item.frameRate || null,
            nightMode: playerSettings.nightMode,
            whoIsOnScreen: playerSettings.whoIsOnScreen,
            whoIsOnScreenManual: playerSettings.whoIsOnScreen && playerSettings.whoIsOnScreenButton,
            infoChips: playerSettings.playerInfoChips,
            matchFrameRate: playerSettings.matchFrameRate,
            showChapters: playerSettings.showChapters,
            subtitleStyle: {
                size: playerSettings.subtitleSize,
                color: playerSettings.subtitleColor,
                background: playerSettings.subtitleBackground,
                position: playerSettings.subtitlePosition,
            },
            timeline: offlineLocal
                ? undefined
                : timelineFromPlaybackUrl(
                    playbackSrcRef.current || session.src || '',
                    playSessionIdFromSrc(playbackSrcRef.current || session.src) || session.sessionId,
                ),
        });

        (async () => {
            if (!(await isNativePlayerAvailable())) {
                if (!cancelled) {
                    onPlaybackErrorRef.current?.('Native player unavailable on this device.');
                    onCloseRef.current({ ended: false, item: session.item });
                }
                return;
            }
            if (cancelled) return;
            nativeLiveRef.current = true;
            setNativeExclusive(true);
            setNativeCover(!nativeMinimizedRef.current);
            window.clearTimeout(coverTimer);
            coverTimer = window.setTimeout(() => {
                if (!cancelled) setNativeCover(false);
            }, 450);
            const qualityForNative = nativeSafeQualityId(qualityIdRef.current || session.qualityId);
            if (qualityForNative !== (qualityIdRef.current || session.qualityId || '')) {
                qualityIdRef.current = qualityForNative;
                setQualityId(qualityForNative);
            }
            const nativeAudioId = audioStreamIdRef.current || session.audioStreamId || '';
            const nativeSrc = offlineLocal
                ? String(session.src || '')
                : buildNativePlaybackSrc(session.item.ratingKey, session, {
                    qualityId: qualityForNative,
                    audioStreamId: nativeAudioId,
                    subtitleStreamId: subtitleStreamIdRef.current ?? session.subtitleStreamId ?? '',
                    mediaIndex: session.mediaIndex || 0,
                    offsetMs: session.offsetMs || 0,
                });
            playbackSrcRef.current = nativeSrc;
            setPlaybackSrc(nativeSrc);
            currentMsRef.current = session.offsetMs || 0;
            durationMsRef.current = session.item.durationMs || durationMsRef.current || 0;
            nativeTimelineStateRef.current = 'playing';
            wtNativeStateRef.current = 'playing';
            // No "playing" report from here: the native player sends its own as it starts.
            const auth = absoluteWithAuth(nativeSrc);
            const gen = ++nativeOpenGen;
            nativeOpenGenRef.current = gen;
            nativeClosedRef.current = false;
            const completeNativeSession = (result: NativePlayerCloseResult | null) => {
                if (nativeClosedRef.current || cancelled || gen !== nativeOpenGenRef.current) return;
                nativeClosedRef.current = true;
                const positionMs = Math.max(
                    0,
                    Math.floor(Number(result?.positionMs) || currentMsRef.current || 0),
                );
                const durationMs = Math.max(0, Math.floor(durationMsRef.current || 0));
                const reportMs = result?.ended && durationMs > 0 ? Math.max(positionMs, durationMs) : positionMs;
                currentMsRef.current = reportMs;
                const sendStopped = sendTimelineRef.current;
                const queued = playNextQueueRef.current[0];
                const neighbor = nextItemRef.current;
                const previous = previousItemRef.current;
                // Chain when native asked. If the native side says playNext but
                // didn't have the ratingKey (session update arrived too late),
                // fall back to the JS-side queue or neighbor.
                const nativeNextKey = result?.nextRatingKey ? String(result.nextRatingKey) : '';
                const jsNextKey = queued?.ratingKey || neighbor?.ratingKey || '';
                const nextKey = (
                    !result?.error && result?.playNext
                ) ? (nativeNextKey || jsNextKey) : '';
                const previousKey = (
                    !result?.error
                    && !nextKey
                    && result?.playPrevious
                    && result.previousRatingKey
                ) ? String(result.previousRatingKey) : '';
                const willPlayNext = Boolean(nextKey);
                const willPlayPrevious = Boolean(previousKey);
                const willChain = willPlayNext || willPlayPrevious;
                if (result?.error) {
                    onPlaybackErrorRef.current?.('Playback failed. Check your connection and try again.');
                }
                nativeLiveRef.current = false;
                nativeMinimizedRef.current = false;
                setNativeMinimized(false);
                publishMusicNowPlayingRef.current(false);
                // Unmount via onClose. Do not flip nativeExclusive off first — that
                // paints the web theater (full-screen black) for a frame before the
                // parent drops the session.
                if (willChain) setNativeCover(true);
                else setNativeCover(false);
                onCloseRef.current({
                    playNext: willChain,
                    ended: !!result?.ended,
                    item: session.item,
                    openPerson: !willChain && result?.openPerson ? result.openPerson : undefined,
                    positionMs: reportMs,
                });
                sendStopped('stopped', reportMs, { ended: !!result?.ended, watchedHandled: !!result?.watchedHandled });
                if (!willChain) return;
                const chainKey = willPlayPrevious ? previousKey : nextKey;
                const known = willPlayPrevious
                    ? (previous?.ratingKey === chainKey ? previous : null)
                    : (queued?.ratingKey === chainKey
                        ? queued
                        : (neighbor?.ratingKey === chainKey ? neighbor : null));
                const fromQueue = !willPlayPrevious && queued?.ratingKey === chainKey;
                const playChain = onPlayItemRef.current;
                const consumeChain = onConsumePlayNextRef.current;
                const chainServerId = session.item.serverId;
                void (async () => {
                    let item = known;
                    if (!item && chainKey) {
                        try {
                            const page = await fetchMediaPlayerItem(chainKey, { core: true, serverId: chainServerId });
                            item = page?.item?.ratingKey ? page.item : null;
                        } catch {
                            item = null;
                        }
                    }
                    if (!item) {
                        onPlaybackErrorRef.current?.('Could not start the next episode.');
                        onCloseRef.current?.({ playNext: false, ended: !!result?.ended, item: session.item });
                        return;
                    }
                    const resolved = item;
                    const go = () => {
                        if (fromQueue) consumeChain?.();
                        playChain?.(resolved, {
                            offsetMs: 0,
                            skipResume: true,
                            fromAutoplay: !willPlayPrevious,
                        });
                    };
                    // Let the current player finish closing when the episode is already known.
                    if (known) window.setTimeout(go, 80);
                    else go();
                })();
            };
            try {
                try {
                    const voice = await fetchMediaPlayerVoiceActivity(session.item.ratingKey, {
                        serverId: session.item.serverId,
                    });
                    voiceActivityAvailableRef.current = !!voice?.available;
                } catch {
                    voiceActivityAvailableRef.current = false;
                }
                const result = await openNativePlayer({
                    url: auth.url,
                    title: session.item.title,
                    logoUrl: logoAuthUrl,
                    offsetMs: session.offsetMs || 0,
                    headers: auth.headers,
                    speed: speedRef.current || 1,
                    autoplayNext,
                    autoSkipIntro: playerSettings.skipIntroMode === 'auto' || autoSkipIntro,
                    autoSkipCredits: playerSettings.skipCreditsMode === 'auto' || autoSkipCredits,
                    session: buildNativeSession(nextItemRef.current || upNextItem),
                    onClose: completeNativeSession,
                    onSettings: (patch) => {
                        if (cancelled) return;
                        const next = normalizePlayerSettings({ ...readPlayerSettings(), ...patch });
                        writePlayerSettings(next);
                        void saveMediaPlayerSettings(next).catch(() => undefined);
                    },
                    onSubtitleAutoSync: ({ ratingKey: syncKey, sidecarUrl }) => {
                        if (cancelled || gen !== nativeOpenGenRef.current) return;
                        const key = String(syncKey || session.item.ratingKey || '');
                        void (async () => {
                            let cueStarts: number[] = [];
                            const side = String(sidecarUrl || '').trim();
                            if (side) {
                                try {
                                    const res = await fetch(side, { cache: 'no-store' });
                                    if (res.ok) cueStarts = parseSrtCueStartsMs(await res.text());
                                } catch { /* ignore */ }
                            }
                            const voice = await fetchMediaPlayerVoiceActivity(key, {
                                serverId: session.item.serverId,
                            }).catch(() => ({ available: false, speechMs: [] as number[] }));
                            voiceActivityAvailableRef.current = !!voice?.available;
                            const speech = Array.isArray(voice?.speechMs) ? voice.speechMs : [];
                            const offsetMs = computeSubtitleSyncOffsetMs(cueStarts, speech);
                            const next = normalizePlayerSettings({
                                ...readPlayerSettings(),
                                subtitleAutoSync: true,
                            });
                            writePlayerSettings(next);
                            void saveMediaPlayerSettings(next).catch(() => undefined);
                            if (cancelled || gen !== nativeOpenGenRef.current) return;
                            await updateNativePlayerSession({
                                ...buildNativeSession(nextItemRef.current || upNextItem),
                                subtitleAutoSync: true,
                                subtitleAutoSyncAvailable: !!voice?.available,
                                subtitleAutoSyncOffsetMs: offsetMs,
                            });
                        })();
                    },
                    onPlayNext: ({ ratingKey }) => {
                        if (cancelled || gen !== nativeOpenGenRef.current) return;
                        const queued = playNextQueueRef.current[0];
                        const neighbor = nextItemRef.current;
                        const matched = (queued && queued.ratingKey === ratingKey)
                            ? queued
                            : (neighbor && neighbor.ratingKey === ratingKey)
                                ? neighbor
                                : null;
                        const start = (next: PlayerItem) => {
                            if (queued && queued.ratingKey === next.ratingKey) {
                                onConsumePlayNextRef.current?.();
                            }
                            onPlayItemRef.current?.(next, { offsetMs: 0, skipResume: true, fromAutoplay: true });
                        };
                        if (matched) {
                            start(matched);
                            return;
                        }
                        const key = String(ratingKey || '').trim();
                        if (!key) return;
                        void fetchMediaPlayerItem(key, { core: true, serverId: session.item.serverId })
                            .then((page) => {
                                if (cancelled || gen !== nativeOpenGenRef.current) return;
                                if (page?.item?.ratingKey) start(page.item);
                            })
                            .catch(() => undefined);
                    },
                    onLiveChannel: ({ direction }) => {
                        if (cancelled || gen !== nativeOpenGenRef.current) return;
                        const zap = liveZapRef.current;
                        zap.steps += direction;
                        window.clearTimeout(zap.timer);
                        // Each tune starts a tuner + transcode on the server; flicking through
                        // five channels must cost one, not five.
                        zap.timer = window.setTimeout(() => {
                            const steps = zap.steps;
                            zap.steps = 0;
                            if (cancelled || gen !== nativeOpenGenRef.current) return;
                            const current = zap.target || sessionRef.current.item;
                            void (async () => {
                                const target = steps
                                    ? await liveChannelStepItem(current, steps).catch(() => null)
                                    : null;
                                if (cancelled || gen !== nativeOpenGenRef.current) return;
                                if (steps && !target) onPlaybackErrorRef.current?.('Could not change channel.');
                                zap.target = target || current;
                                // The player stopped the old stream on the press: tune the new
                                // channel, or the same one again if there is nowhere to go.
                                onPlayItemRef.current?.(target || current, { offsetMs: 0, skipResume: true });
                            })();
                        }, 700);
                    },
                    onPlayRelated: ({ ratingKey }) => {
                        if (cancelled || gen !== nativeOpenGenRef.current) return;
                        const related = relatedItemsRef.current.find((row) => row.ratingKey === ratingKey);
                        if (!related) return;
                        onPlayItemRef.current?.(related, { offsetMs: 0, skipResume: true });
                    },
                    onMinimized: (event) => {
                        if (cancelled || gen !== nativeOpenGenRef.current) return;
                        nativeMinimizedRef.current = true;
                        setNativeMinimized(true);
                        setNativeCover(false);
                        // The page is back on screen: its native rails, menu and now-playing widget draw again.
                        delete document.documentElement.dataset.nativePlayerOpen;
                        currentMsRef.current = event.positionMs;
                        setCurrentMs(event.positionMs);
                        if (event.durationMs > 0) {
                            durationMsRef.current = event.durationMs;
                            setDurationMs(event.durationMs);
                        }
                        if (event.state === 'paused') nativeTimelineStateRef.current = 'paused';
                        publishMusicNowPlayingRef.current(true);
                        // Return D-pad focus to the browse surface that started play.
                        if (isAndroidTvUi()) {
                            window.setTimeout(() => restoreTvFocusWhenReady(), 140);
                        }
                    },
                    onRestored: () => {
                        if (cancelled || gen !== nativeOpenGenRef.current) return;
                        nativeMinimizedRef.current = false;
                        setNativeMinimized(false);
                        setCurrentMs(currentMsRef.current);
                        setDurationMs(durationMsRef.current);
                        document.documentElement.dataset.nativePlayerOpen = '1';
                        publishMusicNowPlayingRef.current(false);
                    },
                    onProgress: (event) => {
                        if (cancelled || gen !== nativeOpenGen) return;
                        if (!nativeMinimizedRef.current) setNativeCover(false);
                        currentMsRef.current = event.positionMs;
                        // Minimized music: nothing on screen reads these, and a state change every second re-rendered
                        // this whole (huge, hidden) player screen - the lag while music played. Refs only until it is back.
                        if (!nativeMinimizedRef.current) setCurrentMs(event.positionMs);
                        if (event.durationMs > 0) {
                            const known = Math.max(0, durationMsRef.current || session.item.durationMs || 0);
                            const next = event.durationMs >= known * 0.8 ? event.durationMs : Math.max(known, event.durationMs);
                            durationMsRef.current = next;
                            if (!nativeMinimizedRef.current) setDurationMs(next);
                        }
                        if (event.state === 'stopped') return;
                        if (streamRebuildInFlightRef.current) return;
                        const state = event.state === 'paused' || event.state === 'buffering'
                            ? event.state
                            : 'playing';
                        if (watchTogetherRef.current) {
                            const before = owpNativeRef.current;
                            owpNativeRef.current = { state, seen: true };
                            if (before.state !== state || !before.seen) getWatchTogetherClient().owpPlayerChanged();
                        }
                        // Native progress arrives every second; send only state changes here.
                        // The 5s timer sends routine position (per-second sends flooded PMS).
                        const changed = nativeTimelineStateRef.current !== state;
                        nativeTimelineStateRef.current = state;
                        if (changed) sendTimelineRef.current(state, event.positionMs);
                        // Watch Together: this person paused or resumed in the native player, so
                        // everyone else does the same. (Buffering is not a press.)
                        if (watchTogetherRef.current && state !== 'buffering' && wtNativeStateRef.current !== state) {
                            wtNativeStateRef.current = state;
                            if (!applyingRemoteRef.current) {
                                const at = Math.max(0, Math.floor(event.positionMs || 0));
                                if (state === 'paused') getWatchTogetherClient().pause(at);
                                else getWatchTogetherClient().play(at);
                            }
                        }
                        if (watchTogetherRef.current && !applyingRemoteRef.current) {
                            const buffering = event.state === 'buffering'
                                && Date.now() >= wtRemoteSeekGuardUntilRef.current;
                            getWatchTogetherClient().report(
                                Math.max(0, Math.floor(event.positionMs || 0)),
                                buffering,
                            );
                        }
                        if (nativeMinimizedRef.current) publishMusicNowPlayingRef.current(true);
                    },
                    onStreamChange: async (event) => {
                        if (cancelled || gen !== nativeOpenGen) return;
                        const nextQuality = event.qualityId ?? qualityIdRef.current ?? session.qualityId ?? '';
                        const nextAudio = event.audioStreamId ?? audioStreamIdRef.current ?? session.audioStreamId ?? '';
                        const nextSub = event.subtitleStreamId !== undefined
                            ? (event.subtitleStreamId || '')
                            : (subtitleStreamIdRef.current ?? session.subtitleStreamId ?? '');
                        const nextMediaIndex = event.mediaIndex != null ? event.mediaIndex : (session.mediaIndex || 0);
                        if (event.mediaIndex != null) {
                            writeVersionChoice(session.item, nextMediaIndex);
                        }
                        if (event.qualityId != null) {
                            setQualityId(event.qualityId);
                            qualityIdRef.current = event.qualityId;
                        }
                        if (event.audioStreamId != null) {
                            setAudioStreamId(event.audioStreamId);
                            audioStreamIdRef.current = event.audioStreamId;
                        }
                        if (event.subtitleStreamId !== undefined) {
                            setSubtitleStreamId(nextSub);
                            subtitleStreamIdRef.current = nextSub;
                        }
                        if (event.subtitleStreamId !== undefined || event.audioStreamId != null) {
                            writeAvChoiceFromTracks(
                                session.item.grandparentRatingKey || session.item.parentRatingKey,
                                session.item.ratingKey,
                                nextAudio,
                                nextSub,
                                session.audioTracks || [],
                                session.subtitles || [],
                            );
                        }
                        // In-place text-track switch on Direct Play — no stream rebuild / seek break.
                        if (event.reason === 'tracks') return;
                        if (event.handled && event.src) {
                            // The player rebuilt the stream itself (Kotlin /play); keep the page's state in step.
                            streamFallbackStageRef.current = 0;
                            nativeFileHlsFallbackRef.current = false;
                            playbackSrcRef.current = event.src;
                            setPlaybackSrc(event.src);
                            setPlaybackMode(playbackModeFromSrc(event.src, nextQuality, session.canCopyOriginal));
                            return;
                        }
                        const changeGen = ++streamChangeGenRef.current;
                        streamRebuildInFlightRef.current = true;
                        // Intentional rebuild — allow DP→HLS→1080 fallbacks again.
                        streamFallbackStageRef.current = 0;
                        nativeFileHlsFallbackRef.current = false;
                        const offset = Math.max(0, Math.floor(event.positionMs ?? currentMsRef.current ?? 0));
                        const previous = playSessionIdFromSrc(playbackSrcRef.current) || session.sessionId;
                        const serverId = session.item.serverId;
                        const ratingKey = session.item.ratingKey;
                        const durationHint = Math.max(0, Math.floor(durationMsRef.current || session.item.durationMs || 0));
                        // Reuse after stop for seek AND quality/audio rebuilds — one Now Playing row.
                        const reuseSessionId = previous || '';
                        const abandonStarted = (startedId: string) => {
                            // Never stop a reused id on cancel — a newer rebuild still owns it.
                            if (startedId && startedId !== reuseSessionId) {
                                void stopPlaybackSession(startedId, serverId, ratingKey, {
                                    timeMs: offset,
                                    durationMs: durationHint,
                                });
                            }
                        };
                        // Seek restarts the same transcode (decision + start at the new
                        // offset). Stopping first kills that session; PMS then 400s the
                        // reused start and Exo buffers forever.
                        if (previous && event.reason !== 'seek') {
                            await stopPlaybackSession(previous, serverId, ratingKey, {
                                timeMs: offset,
                                durationMs: durationHint,
                            });
                        }
                        if (cancelled || gen !== nativeOpenGenRef.current || changeGen !== streamChangeGenRef.current) {
                            if (changeGen === streamChangeGenRef.current) streamRebuildInFlightRef.current = false;
                            return;
                        }
                        const safeQuality = nativeSafeQualityId(nextQuality);
                        let nextSrc = '';
                        let startedId = '';
                        const currentSrc = String(playbackSrcRef.current || '');
                        const currentlyHls = isHlsPlaybackSrc(currentSrc)
                            || /\/hls\//i.test(currentSrc)
                            || /\/video\/:\/transcode\//i.test(currentSrc)
                            || /\/transcode\//i.test(currentSrc);
                        if (isPlexDirectMode()) {
                            // Seek remux always needs HLS. Ladder quality switches stay on HLS.
                            // Returning to Original must NOT force HLS — that blocks Direct Play
                            // (Tautulli keeps showing Transcode after 720→Original).
                            const wantOriginal = safeQuality === 'original';
                            // Seek stays on the open Direct Play. Forcing HLS here starts a
                            // new transcode session for every scrub.
                            // unseekable: the Direct Play file has no seek index (Exo jumps to 0), so
                            // seeking / resuming needs an HLS stream that starts at the offset.
                            const unseekable = event.reason === 'unseekable';
                            const forceHls = (currentlyHls && !wantOriginal) || unseekable;
                            // Fresh session when leaving a capped HLS ladder for Original so PMS
                            // does not keep the prior 720/1080 decision on the reused session id.
                            const sessionForStart = (currentlyHls && wantOriginal)
                                ? newPlaySessionId()
                                : (reuseSessionId || undefined);
                            const startOpts = {
                                offsetMs: offset,
                                qualityId: safeQuality,
                                mediaIndex: nextMediaIndex,
                                audioStreamId: nextAudio,
                                subtitleStreamId: nextSub,
                                serverId,
                                delivery: forceHls ? 'hls' as const : undefined,
                                sessionId: sessionForStart,
                            };
                            let fresh = await startMediaPlayerPlayback(ratingKey, startOpts).catch(() => null);
                            // Original←transcode sometimes races stop; retry Direct Play first.
                            if (!fresh?.src && wantOriginal && !unseekable) {
                                for (const waitMs of [250, 600]) {
                                    await new Promise<void>((resolve) => window.setTimeout(resolve, waitMs));
                                    if (cancelled || gen !== nativeOpenGenRef.current || changeGen !== streamChangeGenRef.current) {
                                        if (changeGen === streamChangeGenRef.current) streamRebuildInFlightRef.current = false;
                                        return;
                                    }
                                    fresh = await startMediaPlayerPlayback(ratingKey, {
                                        ...startOpts,
                                        delivery: undefined,
                                        sessionId: newPlaySessionId(),
                                    }).catch(() => null);
                                    if (fresh?.src) break;
                                }
                            }
                            // Last resort for Original: remux HLS if Direct Play still refused.
                            if (!fresh?.src && wantOriginal) {
                                fresh = await startMediaPlayerPlayback(ratingKey, {
                                    ...startOpts,
                                    delivery: 'hls',
                                    sessionId: newPlaySessionId(),
                                }).catch(() => null);
                            }
                            nextSrc = String(fresh?.src || '');
                            startedId = String(fresh?.sessionId || playSessionIdFromSrc(nextSrc) || '');
                        }
                        if (cancelled || gen !== nativeOpenGenRef.current || changeGen !== streamChangeGenRef.current) {
                            abandonStarted(startedId);
                            if (changeGen === streamChangeGenRef.current) streamRebuildInFlightRef.current = false;
                            return;
                        }
                        if (!nextSrc && !(isPlexDirectMode() && event.reason === 'seek' && currentlyHls)
                            && event.reason !== 'unseekable') {
                            nextSrc = buildNativePlaybackSrc(ratingKey, {
                                ...session,
                                src: playbackSrcRef.current || session.src,
                                playbackMode: safeQuality === 'original' && session.canDirectPlay
                                    ? 'directPlay'
                                    : 'transcode',
                                qualityId: safeQuality,
                                canDirectPlay: session.canDirectPlay,
                            }, {
                                sessionId: reuseSessionId || newPlaySessionId(),
                                offsetMs: offset,
                                qualityId: safeQuality,
                                audioStreamId: nextAudio,
                                subtitleStreamId: nextSub,
                                mediaIndex: nextMediaIndex,
                            });
                            startedId = playSessionIdFromSrc(nextSrc) || reuseSessionId;
                        }
                        if (!nextSrc && isPlexDirectMode() && event.reason !== 'unseekable') {
                            const forced = await startMediaPlayerPlayback(ratingKey, {
                                offsetMs: offset,
                                qualityId: safeQuality,
                                mediaIndex: nextMediaIndex,
                                audioStreamId: nextAudio,
                                subtitleStreamId: nextSub,
                                serverId,
                                delivery: safeQuality === 'original' ? undefined : 'hls',
                                sessionId: newPlaySessionId(),
                            }).catch(() => null);
                            nextSrc = String(forced?.src || '');
                            startedId = String(forced?.sessionId || playSessionIdFromSrc(nextSrc) || '');
                        }
                        if (cancelled || gen !== nativeOpenGenRef.current || changeGen !== streamChangeGenRef.current) {
                            abandonStarted(startedId);
                            if (changeGen === streamChangeGenRef.current) streamRebuildInFlightRef.current = false;
                            return;
                        }
                        if (!nextSrc) {
                            // Stay on the current stream rather than loading an empty URL.
                            // Re-assert current src so native clears the buffering spinner.
                            const stay = String(playbackSrcRef.current || '');
                            if (stay) {
                                const stayAuth = absoluteWithAuth(stay);
                                await updateNativePlayerSrc({
                                    url: stayAuth.url,
                                    headers: stayAuth.headers,
                                    offsetMs: offset,
                                    session: buildNativeSession(nextItemRef.current, {
                                        qualityId: qualityIdRef.current || session.qualityId,
                                        audioStreamId: nextAudio,
                                        subtitleStreamId: nextSub,
                                        mediaIndex: nextMediaIndex,
                                    }),
                                }).catch(() => false);
                            }
                            streamRebuildInFlightRef.current = false;
                            return;
                        }
                        const nextAuth = absoluteWithAuth(nextSrc);
                        // Native first so JS timeline doesn't switch session while Exo still pings the old URL.
                        await updateNativePlayerSrc({
                            url: nextAuth.url,
                            headers: nextAuth.headers,
                            offsetMs: offset,
                            session: buildNativeSession(nextItemRef.current, {
                                qualityId: nextQuality,
                                audioStreamId: nextAudio,
                                subtitleStreamId: nextSub,
                                mediaIndex: nextMediaIndex,
                            }),
                        });
                        if (cancelled || gen !== nativeOpenGenRef.current || changeGen !== streamChangeGenRef.current) {
                            abandonStarted(startedId);
                            if (changeGen === streamChangeGenRef.current) streamRebuildInFlightRef.current = false;
                            return;
                        }
                        playbackSrcRef.current = nextSrc;
                        setPlaybackSrc(nextSrc);
                        setPlaybackMode(playbackModeFromSrc(nextSrc, nextQuality, session.canCopyOriginal));
                        streamRebuildInFlightRef.current = false;
                    },
                    onSubtitleSearch: ({ ratingKey }) => {
                        if (cancelled || gen !== nativeOpenGen) return;
                        const key = String(ratingKey || session.item.ratingKey || '');
                        if (!key) return;
                        void fetchMediaPlayerSubtitleSearch(key, {
                            language: playerSettings.audioLanguage || 'en',
                            serverId: session.item.serverId,
                        }).then(async (data) => {
                            // The episode may have changed while this was loading: a stale full session
                            // would put the old title and info on the next episode.
                            if (cancelled || gen !== nativeOpenGenRef.current) return;
                            sidecarSubs.splice(0, sidecarSubs.length, ...(data.items || []));
                            await updateNativePlayerSession(buildNativeSession(nextItemRef.current || upNextItem));
                        }).catch(() => {
                            if (cancelled || gen !== nativeOpenGenRef.current) return;
                            sidecarSubs.splice(0, sidecarSubs.length);
                            void updateNativePlayerSession(buildNativeSession(nextItemRef.current || upNextItem));
                        });
                    },
                    onSubtitleDownload: ({ ratingKey, id, key: downloadKey }) => {
                        if (cancelled || gen !== nativeOpenGen || !id || !downloadKey) return;
                        const key = String(ratingKey || session.item.ratingKey || '');
                        const reply = (sidecarResolved: NativePlayerSessionPayload['sidecarResolved']) => {
                            if (cancelled || gen !== nativeOpenGen) return;
                            void updateNativePlayerSession({
                                ...buildNativeSession(nextItemRef.current || upNextItem),
                                sidecarResolved,
                            });
                        };
                        void downloadMediaPlayerSubtitle(key, downloadKey, { serverId: session.item.serverId })
                            .then((data) => {
                                const row = sidecarSubs.find((sub) => sub.id === id);
                                if (row) {
                                    row.url = data.url;
                                    row.codec = data.codec || row.codec || null;
                                    row.downloadKey = '';
                                }
                                reply({ id, url: data.url });
                            })
                            .catch(() => reply({ id, url: '', failed: true }));
                    },
                    onSpeed: ({ speed: nextSpeed }) => {
                        speedRef.current = nextSpeed;
                        setSpeed(nextSpeed);
                    },
                    onError: () => {
                        if (cancelled || gen !== nativeOpenGen || nativeClosedRef.current) return;
                        if (session.live) return;
                        const current = playbackSrcRef.current;
                        // Match ExoPlayer: DP→HLS, then HLS Original→1080p. Do not open the web player.
                        const absolutePms = /^https?:\/\//i.test(String(current || ''))
                            && !String(current || '').includes('/api/media-player/');
                        const onDirect = isFilePlaybackSrc(current)
                            || isPlexPartPlaybackSrc(current)
                            || (isPlexDirectMode() && absolutePms && !isHlsPlaybackSrc(current));
                        const onHls = isHlsPlaybackSrc(current)
                            || String(current || '').includes('/hls/')
                            || String(current || '').includes('/video/:/transcode/');
                        const stage = streamFallbackStageRef.current;
                        if (onDirect && stage < 1) {
                            streamFallbackStageRef.current = 1;
                            nativeFileHlsFallbackRef.current = true;
                        } else if (onHls && stage < 2) {
                            streamFallbackStageRef.current = 2;
                        } else {
                            return;
                        }
                        const fallbackStage = streamFallbackStageRef.current;
                        void (async () => {
                            const offset = Math.max(0, Math.floor(currentMsRef.current || session.offsetMs || 0));
                            const previous = playSessionIdFromSrc(current) || session.sessionId;
                            if (previous) {
                                await stopPlaybackSession(previous, session.item.serverId, session.item.ratingKey);
                            }
                            if (cancelled || gen !== nativeOpenGenRef.current || nativeClosedRef.current) return;
                            const qualityForStage = fallbackStage >= 2
                                ? '1080-12'
                                : nativeSafeQualityId(qualityIdRef.current || session.qualityId);
                            if (fallbackStage >= 2) {
                                setQualityId(qualityForStage);
                                qualityIdRef.current = qualityForStage;
                            }
                            let hlsSrc = '';
                            if (isPlexPartPlaybackSrc(current) || isPlexDirectMode() || absolutePms || onHls) {
                                const fresh = await startMediaPlayerPlayback(session.item.ratingKey, {
                                    offsetMs: offset,
                                    qualityId: qualityForStage,
                                    audioStreamId: audioStreamIdRef.current || session.audioStreamId,
                                    subtitleStreamId: subtitleStreamIdRef.current ?? session.subtitleStreamId ?? '',
                                    mediaIndex: session.mediaIndex || 0,
                                    serverId: session.item.serverId,
                                    delivery: 'hls',
                                    sessionId: previous || undefined,
                                }).catch(() => null);
                                hlsSrc = String(fresh?.src || '');
                            }
                            if (!hlsSrc) {
                                hlsSrc = buildPlaybackSrc(session.item.ratingKey, {
                                    sessionId: previous || newPlaySessionId(),
                                    offsetMs: offset,
                                    qualityId: qualityForStage,
                                    audioStreamId: audioStreamIdRef.current || session.audioStreamId,
                                    subtitleStreamId: subtitleStreamIdRef.current ?? session.subtitleStreamId ?? '',
                                    directFile: false,
                                    copy: fallbackStage < 2 && session.canCopyOriginal !== false,
                                    mediaIndex: session.mediaIndex || 0,
                                });
                            }
                            if (!hlsSrc || cancelled || gen !== nativeOpenGenRef.current || nativeClosedRef.current) return;
                            playbackSrcRef.current = hlsSrc;
                            setPlaybackSrc(hlsSrc);
                            setPlaybackMode(playbackModeFromSrc(hlsSrc, qualityForStage, session.canCopyOriginal));
                            const nextAuth = absoluteWithAuth(hlsSrc);
                            await updateNativePlayerSrc({
                                url: nextAuth.url,
                                headers: nextAuth.headers,
                                offsetMs: offset,
                                session: buildNativeSession(nextItemRef.current || upNextItem),
                            });
                        })();
                    },
                });
                if (cancelled || gen !== nativeOpenGenRef.current) return;
                if (!nativeClosedRef.current && result) completeNativeSession(result);
                return;
            } catch (err: any) {
                if (!cancelled && !nativeClosedRef.current) {
                    nativeClosedRef.current = true;
                    onPlaybackErrorRef.current?.(String(err?.message || 'Playback failed. Check your connection and try again.'));
                    onCloseRef.current({ ended: false, item: session.item });
                }
                return;
            }
            if (!cancelled) {
                setError('Native player unavailable on this device.');
                setNativeExclusive(false);
            }
        })();
        return () => {
            cancelled = true;
            window.clearTimeout(coverTimer);
            window.clearTimeout(liveZapRef.current.timer);
            nativeOpenGen += 1;
            nativeOpenGenRef.current = nativeOpenGen;
            nativeLiveRef.current = false;
            nativeMinimizedRef.current = false;
            publishMusicNowPlayingRef.current(false);
            if (!nativeClosedRef.current) void closeNativePlayer();
        };
        // Native player stays open across track swaps; updateSrc handles the rest.
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, []);

    useEffect(() => {
        if (!nativeLiveRef.current || nativeClosedRef.current) return undefined;
        const live = session;
        const qualityForNative = nativeSafeQualityId(qualityIdRef.current || live.qualityId);
        const nativeAudioId = audioStreamIdRef.current || live.audioStreamId || '';
        const nativeSrc = buildNativePlaybackSrc(live.item.ratingKey, live, {
            qualityId: qualityForNative,
            audioStreamId: nativeAudioId,
            subtitleStreamId: subtitleStreamIdRef.current ?? live.subtitleStreamId ?? '',
            mediaIndex: live.mediaIndex || 0,
            offsetMs: live.offsetMs || 0,
        });
        playbackSrcRef.current = nativeSrc;
        setPlaybackSrc(nativeSrc);
        // Gapless: the player is already playing this track (it moved on by itself); just tell it what comes next.
        if (live.gaplessAdopted) {
            currentMsRef.current = 0;
            void updateNativePlayerSession({
                ratingKey: live.item.ratingKey,
                nextItem: nativeNextItemPayload(playNextQueueRef.current[0] || nextItemRef.current),
            });
            publishMusicNowPlayingRef.current();
            return undefined;
        }
        let cancelled = false;
        (async () => {
            const auth = nativePlaybackAuth(nativeSrc);
            const poster = isMusicPlayerItem(live.item) && live.item.thumb
                ? plexImageUrl(live.item.thumb, 600, 600, { quality: 70 })
                : '';
            await updateNativePlayerSrc({
                url: auth.url,
                headers: auth.headers,
                offsetMs: live.offsetMs || 0,
                session: {
                    ratingKey: live.item.ratingKey,
                    title: live.item.title,
                    subtitle: live.item.showTitle || live.item.seasonTitle || '',
                    // Without this the next item kept the previous one's line (and airdate).
                    meta: isMusicPlayerItem(live.item) ? '' : formatNativePlayerMeta(live.item),
                    metaParts: isMusicPlayerItem(live.item) ? null : formatNativePlayerMetaParts(live.item),
                    music: isMusicPlayerItem(live.item),
                    posterUrl: poster ? nativePlaybackAuth(poster).url : '',
                    trackLine: isMusicPlayerItem(live.item) ? musicTrackLine(live.item) : '',
                    loved: isMusicPlayerItem(live.item) ? Number(live.item.userRating || 0) >= 10 : false,
                    albumKey: isMusicPlayerItem(live.item) ? String(live.item.parentRatingKey || '') : '',
                    discUrl: isMusicPlayerItem(live.item) && artistDiscImage(live.item)
                        ? nativePlaybackAuth(artistDiscImage(live.item)).url
                        : '',
                    durationMs: live.item.durationMs || 0,
                    nextItem: nativeNextItemPayload(playNextQueueRef.current[0] || nextItemRef.current),
                },
            });
            if (!cancelled) publishMusicNowPlayingRef.current();
        })();
        return () => {
            cancelled = true;
        };
        // Live TV re-tunes keep the same session id (it is this client's id), so a channel
        // change is told apart by its stream.
    }, [session.sessionId, session.live ? session.src : '']);

    useEffect(() => {
        if (!nativeExclusive) return undefined;
        let leftForNative = false;
        const dropCover = () => setNativeCover(false);
        const onVisibility = () => {
            if (document.visibilityState === 'hidden') leftForNative = true;
            if (document.visibilityState !== 'visible' || !leftForNative) return;
            dropCover();
        };
        document.addEventListener('visibilitychange', onVisibility);
        window.addEventListener('smp-native-player-returned', dropCover);
        return () => {
            document.removeEventListener('visibilitychange', onVisibility);
            window.removeEventListener('smp-native-player-returned', dropCover);
        };
    }, [nativeExclusive, session.sessionId]);

    useEffect(() => {
        const close = () => {
            // Minimized music: Back should keep browsing / navigating, not kill audio.
            if (nativeMinimizedRef.current && isMusicPlayerItem(sessionRef.current.item)) {
                return false;
            }
            void closeNativePlayer();
            // The native player reports its own stop and the watched mark: a scrobble from here as well would add a second play.
            sendTimelineRef.current('stopped', undefined, nativeExclusiveRef.current ? { watchedHandled: true } : undefined);
            onCloseRef.current({ ended: false, item: sessionRef.current.item });
            return true;
        };
        window.__SMP_CLOSE_PLAYBACK__ = close;
        return () => {
            if (window.__SMP_CLOSE_PLAYBACK__ === close) delete window.__SMP_CLOSE_PLAYBACK__;
        };
    }, []);

    useEffect(() => {
        playbackSrcRef.current = playbackSrc;
    }, [playbackSrc]);

    const swapPlaybackSrc = (nextSrc: string, nextMode?: typeof playbackMode) => {
        const previous = playSessionIdFromSrc(playbackSrcRef.current);
        const gen = ++streamRestartGenRef.current;
        if (nextMode) setPlaybackMode(nextMode);
        void stopPlaybackSession(previous, session.item.serverId, session.item.ratingKey).finally(() => {
            if (streamRestartGenRef.current !== gen) return;
            playbackSrcRef.current = nextSrc;
            setPlaybackSrc(nextSrc);
        });
    };

    useEffect(() => {
        if (session.item.type !== 'episode') {
            setNextItem(null);
            setPreviousItem(null);
            return undefined;
        }
        let cancelled = false;
        fetchMediaPlayerNeighbors(session.item.ratingKey, session.item.serverId)
            .then((data) => {
                if (cancelled) return;
                const previous = data.previous || null;
                const next = data.next || null;
                previousItemRef.current = previous;
                nextItemRef.current = next;
                setPreviousItem(previous);
                setNextItem(next);
                if (nativeExclusiveRef.current) {
                    void updateNativePlayerSession({
                        nextItem: nativeNextItemPayload(data.next),
                        previousItem: nativeNextItemPayload(data.previous),
                    });
                }
            })
            .catch(() => {
                if (!cancelled) {
                    previousItemRef.current = null;
                    nextItemRef.current = null;
                    setPreviousItem(null);
                    setNextItem(null);
                }
            });
        return () => { cancelled = true; };
    }, [session.item.ratingKey, session.item.type, session.item.serverId]);

    useEffect(() => {
        // Minimized music: the app is browsable again, so the page must scroll normally. Kept locked, title pages
        // scrolled the body instead of the page and the native title text / buttons lost their place (blank hero,
        // overlapping rows, Up "not working").
        if (chrome !== 'theater' || nativeMinimized) return undefined;
        return lockBackgroundScroll();
    }, [chrome, nativeMinimized]);

    useEffect(() => {
        const video = videoRef.current;
        setPipSupported(canUsePictureInPicture(video));
        if (!video) return undefined;
        const syncPip = () => setPip(isInPictureInPicture(video));
        syncPip();
        video.addEventListener('enterpictureinpicture', syncPip);
        video.addEventListener('leavepictureinpicture', syncPip);
        video.addEventListener('webkitpresentationmodechanged', syncPip);
        return () => {
            video.removeEventListener('enterpictureinpicture', syncPip);
            video.removeEventListener('leavepictureinpicture', syncPip);
            video.removeEventListener('webkitpresentationmodechanged', syncPip);
        };
    }, [playbackSrc]);

    useEffect(() => {
        const sync = () => {
            const ios = videoRef.current as IosVideo | null;
            setFullscreen(!!fullscreenElement() || !!ios?.webkitDisplayingFullscreen);
        };
        document.addEventListener('fullscreenchange', sync);
        document.addEventListener('webkitfullscreenchange', sync);
        videoRef.current?.addEventListener('webkitbeginfullscreen', sync);
        videoRef.current?.addEventListener('webkitendfullscreen', sync);
        sync();
        return () => {
            document.removeEventListener('fullscreenchange', sync);
            document.removeEventListener('webkitfullscreenchange', sync);
            videoRef.current?.removeEventListener('webkitbeginfullscreen', sync);
            videoRef.current?.removeEventListener('webkitendfullscreen', sync);
            void exitPlayerFullscreen();
        };
    }, []);

    useEffect(() => {
        if (!openMenu) return undefined;
        const close = () => setOpenMenu(null);
        const timer = window.setTimeout(() => window.addEventListener('click', close), 0);
        return () => {
            window.clearTimeout(timer);
            window.removeEventListener('click', close);
        };
    }, [openMenu]);

    useEffect(() => {
        if (nativeExclusive || isPlexNativePlayback()) return undefined;
        const video = videoRef.current;
        if (!video) return undefined;
        const src = portalUrl(playbackSrc);
        let cancelled = false;
        setError(null);
        setReady(false);
        setPaused(true);

        const startAt = isHlsPlaybackSrc(playbackSrc) ? 0 : offsetMsFromSrc(playbackSrc) / 1000;
        const applyLocalPlayback = () => {
            video.volume = volumeRef.current * (playerSettings.nightMode ? 0.55 : 1);
            video.muted = mutedRef.current;
            video.playbackRate = speedRef.current;
        };
        const onReady = () => {
            if (cancelled) return;
            if (startAt > 1 && Math.abs(video.currentTime - startAt) > 1) {
                video.currentTime = startAt;
            }
            applyLocalPlayback();
            setReady(true);
            void video.play().then(() => {
                if (!cancelled) setPaused(false);
            }).catch(() => {
                if (!cancelled) setPaused(true);
            });
        };

        const fail = (message?: string) => {
            if (cancelled) return;
            if (session.live) {
                setError(message || t('mediaPlayerPage.playError'));
                return;
            }
            const offset = Math.max(
                0,
                Math.floor(((video.currentTime || 0) * 1000) || currentMsRef.current || session.offsetMs || 0),
            );
            // Browser: force AAC remux (copy=false) — EAC3 Direct Stream HLS is unplayable in hls.js.
            // Native Exo keeps copy when possible (handled on the native onError path).
            if (streamFallbackStageRef.current < 1) {
                streamFallbackStageRef.current = 1;
                fallbackUsedRef.current = true;
                const nextSrc = buildPlaybackSrc(session.item.ratingKey, {
                    sessionId: newPlaySessionId(),
                    offsetMs: offset,
                    qualityId: qualityId || session.qualityId || 'original',
                    audioStreamId,
                    subtitleStreamId,
                    directFile: false,
                    copy: false,
                    mediaIndex: session.mediaIndex || 0,
                });
                if (nextSrc !== playbackSrc) {
                    swapPlaybackSrc(nextSrc, 'transcode');
                    return;
                }
            }
            if (streamFallbackStageRef.current < 2) {
                streamFallbackStageRef.current = 2;
                const nextSrc = buildPlaybackSrc(session.item.ratingKey, {
                    sessionId: newPlaySessionId(),
                    offsetMs: offset,
                    qualityId: '1080-12',
                    audioStreamId,
                    subtitleStreamId,
                    directFile: false,
                    copy: false,
                    mediaIndex: session.mediaIndex || 0,
                });
                if (nextSrc !== playbackSrc) {
                    setQualityId('1080-12');
                    qualityIdRef.current = '1080-12';
                    swapPlaybackSrc(nextSrc, 'transcode');
                    return;
                }
            }
            setError(message || t('mediaPlayerPage.playError'));
        };

        const startPlain = () => {
            video.src = src;
            video.addEventListener('loadedmetadata', onReady, { once: true });
            video.addEventListener('error', () => fail(), { once: true });
        };

        // hls.js loads on first use; a browser without MSE falls back to the plain element.
        const startHlsJs = (unsupported: () => void) => {
            void loadHls().then((HlsJs) => {
                if (cancelled) return;
                if (!HlsJs.isSupported()) { unsupported(); return; }
                attachHlsJs(HlsJs);
            }).catch(() => { if (!cancelled) fail(); });
        };

        const attachHlsJs = (HlsJs: typeof Hls) => {
            const hls = new HlsJs({
                enableWorker: false,
                lowLatencyMode: false,
                manifestLoadingTimeOut: 60_000,
                levelLoadingTimeOut: 60_000,
                fragLoadingTimeOut: 60_000,
                manifestLoadingMaxRetry: 2,
                levelLoadingMaxRetry: 2,
                fragLoadingMaxRetry: 3,
                xhrSetup: (xhr) => {
                    xhr.withCredentials = true;
                    try {
                        xhr.setRequestHeader(PORTAL_CSRF_HEADER, PORTAL_CSRF_VALUE);
                    } catch {
                        /* ignore forbidden header environments */
                    }
                },
            });
            hlsRef.current = hls;
            hls.loadSource(src);
            hls.attachMedia(video);
            hls.on(HlsJs.Events.MANIFEST_PARSED, onReady);
            hls.on(HlsJs.Events.ERROR, (_event, data) => {
                if (!data?.fatal) return;
                try { hls.destroy(); } catch { /* ignore */ }
                hlsRef.current = null;
                fail(hlsErrorMessage(data, t('mediaPlayerPage.playError')));
            });
        };

        const nativeHls = canUseNativeHls();
        if (isHlsPlaybackSrc(playbackSrc) && nativeHls) {
            video.src = src;
            video.addEventListener('loadedmetadata', onReady, { once: true });
            video.addEventListener('error', () => {
                if (cancelled) return;
                video.removeAttribute('src');
                startHlsJs(() => fail());
            }, { once: true });
        } else if (isHlsPlaybackSrc(playbackSrc)) {
            startHlsJs(startPlain);
        } else {
            startPlain();
        }

        return () => {
            cancelled = true;
            video.removeEventListener('loadedmetadata', onReady);
            hlsRef.current?.destroy();
            hlsRef.current = null;
            video.removeAttribute('src');
            video.load();
            if (!nativeExclusiveRef.current) {
                void stopMediaPlayerTranscode(playSessionIdFromSrc(playbackSrc));
            }
        };
    }, [playbackSrc, t, nativeExclusive]);

    useEffect(() => {
        const ratingKey = session.item.ratingKey;
        const sessionId = playSessionIdFromSrc(playbackSrc) || session.sessionId;
        if (!ratingKey || !sessionId) return undefined;
        if (session.offlineLocal) {
            sendTimelineRef.current = () => {};
            return () => { sendTimelineRef.current = () => {}; };
        }
        const send = (
            state: 'playing' | 'paused' | 'buffering' | 'stopped',
            timeOverride?: number,
            extra?: { ended?: boolean; watchedHandled?: boolean },
        ) => {
            // Rebuild owns stop/start — don't revive the old session mid-swap.
            if (state !== 'stopped' && streamRebuildInFlightRef.current) return;
            if (session.live) {
                if (state === 'stopped') {
                    void stopPlaybackSession(sessionId, session.item.serverId, ratingKey, { live: true });
                    return;
                }
                void reportMediaPlayerTimeline({
                    ratingKey,
                    sessionId,
                    state,
                    timeMs: Math.max(0, Math.floor(timeOverride ?? currentMsRef.current ?? 0)),
                    durationMs: 0,
                    serverId: session.item.serverId,
                });
                return;
            }
            // The native player reports its own session to Plex (direct to PMS, or the portal),
            // with the real position, the final stop and the watched mark. Reporting it from here
            // as well raced it: these pings come from a position copy that lags while the WebView
            // sits behind the player, and one landing after the native stop rolled the resume
            // point back (finished episodes showed part-watched). Here we only keep local state.
            const nativeReports = nativeExclusive;
            if (nativeReports && state !== 'stopped') return;
            const video = nativeExclusive ? null : videoRef.current;
            const timeMs = timeOverride != null
                ? Math.max(0, Math.floor(timeOverride))
                : Math.max(0, Math.floor((video ? video.currentTime * 1000 : currentMsRef.current) || 0));
            const nextDuration = Math.max(
                0,
                Math.floor((video && Number.isFinite(video.duration) && video.duration > 0
                    ? video.duration * 1000
                    : durationMsRef.current) || session.item.durationMs || 0),
            );
            const creditsStartMs = Number(session.markers?.credits?.startMs);
            const finished = state === 'stopped' && isPlaybackFinished(timeMs, nextDuration, {
                ended: extra?.ended === true,
                creditsStartMs: Number.isFinite(creditsStartMs) && creditsStartMs > 0 ? creditsStartMs : null,
            });
            if (state === 'stopped') {
                const queued = playNextQueueRef.current[0];
                const neighbor = nextItemRef.current;
                const next = session.item.type === 'episode'
                    ? (queued?.ratingKey && queued.ratingKey !== session.item.ratingKey ? queued : neighbor)
                    : null;
                rememberPlaybackProgress(session.item, timeMs, nextDuration, next, {
                    ended: extra?.ended === true,
                    creditsStartMs: Number.isFinite(creditsStartMs) && creditsStartMs > 0 ? creditsStartMs : null,
                });
                // Native already marked it watched (or PMS did): a second scrobble adds a play.
                if (finished && !extra?.watchedHandled) {
                    void setMediaPlayerWatched(ratingKey, true, session.item, { skipNote: true });
                }
                // Ends the transcode. The web player's stop carries its position; the native
                // player already sent its own.
                void stopPlaybackSession(
                    sessionId,
                    session.item.serverId,
                    ratingKey,
                    nativeReports ? undefined : { timeMs: finished ? 0 : timeMs, durationMs: nextDuration },
                );
                return;
            }
            void reportMediaPlayerTimeline({
                ratingKey,
                sessionId,
                state,
                timeMs: finished ? 0 : timeMs,
                durationMs: nextDuration,
                audioStreamId: audioStreamIdFromSrc(playbackSrc) || audioStreamId,
                subtitleStreamId: isFilePlaybackSrc(playbackSrc) ? '' : subtitleStreamIdFromSrc(playbackSrc),
                serverId: session.item.serverId,
            });
        };
        sendTimelineRef.current = send;
        // Live TV keeps its own reporting here; the native player owns everything else.
        if (nativeExclusive && !session.live) {
            return () => { sendTimelineRef.current = () => {}; };
        }
        const seedState = nativeExclusive ? nativeTimelineStateRef.current : 'playing';
        send(seedState, nativeExclusive ? (currentMsRef.current || session.offsetMs || 0) : undefined);
        const timer = window.setInterval(() => {
            if (nativeExclusive) {
                send(nativeTimelineStateRef.current, currentMsRef.current);
                return;
            }
            const video = videoRef.current;
            send(video && !video.paused ? 'playing' : 'paused');
        }, 5000);
        return () => {
            window.clearInterval(timer);
            sendTimelineRef.current = () => {};
            if (!nativeExclusiveRef.current) send('stopped');
        };
    }, [session.item.ratingKey, session.sessionId, session.offlineLocal, playbackSrc, audioStreamId, nativeExclusive]);

    useEffect(() => {
        if (!('mediaSession' in navigator)) return undefined;
        const thumb = session.item.thumb ? plexImageUrl(session.item.thumb, 300, 450, { quality: PLAYER_POSTER_QUALITY }) : '';
        navigator.mediaSession.metadata = new MediaMetadata({
            title: session.item.title,
            artist: session.item.showTitle || 'Media Player',
            album: session.item.seasonTitle || '',
            artwork: thumb ? [{ src: thumb, sizes: '512x512', type: 'image/jpeg' }] : [],
        });
        const playCurrent = (item: PlayerItem | null) => {
            if (!item) return;
            if (queuedNextKeyRef.current && queuedNextKeyRef.current === item.ratingKey) {
                onConsumePlayNextRef.current?.();
            }
            onPlayItemRef.current?.(item, { offsetMs: 0, skipResume: true });
        };
        try {
            navigator.mediaSession.setActionHandler('play', () => { void videoRef.current?.play(); });
            navigator.mediaSession.setActionHandler('pause', () => { videoRef.current?.pause(); });
            navigator.mediaSession.setActionHandler('seekbackward', () => seekBySynced(-10));
            navigator.mediaSession.setActionHandler('seekforward', () => seekBySynced(10));
            navigator.mediaSession.setActionHandler('previoustrack', () => {
                if (previousItemRef.current) playCurrent(previousItemRef.current);
                else seekBySynced(-10);
            });
            navigator.mediaSession.setActionHandler('nexttrack', () => playCurrent(nextItemRef.current));
        } catch {
            /* older browsers reject some handlers */
        }
        return () => {
            navigator.mediaSession.metadata = null;
            for (const action of ['play', 'pause', 'seekbackward', 'seekforward', 'previoustrack', 'nexttrack']) {
                try { navigator.mediaSession.setActionHandler(action as MediaSessionAction, null); } catch { /* ignore */ }
            }
        };
    }, [session.item.ratingKey, session.item.title, session.item.showTitle, session.item.seasonTitle, session.item.thumb]);

    const toggleFullscreen = () => {
        if (fullscreenElement()) return exitPlayerFullscreen();
        return requestPlayerFullscreen(overlayRef.current, videoRef.current);
    };

    const closePlayer = () => {
        void exitPlayerFullscreen();
        void exitPictureInPicture(videoRef.current);
        onClose({ ended: false, item: session.item });
    };

    const enterMini = () => {
        void exitPlayerFullscreen();
        setOpenMenu(null);
        setMiniWidth(readMiniPlayerWidth());
        setChrome('mini');
    };

    const enterTheater = () => {
        void exitPictureInPicture(videoRef.current);
        setChrome('theater');
    };

    const togglePip = async () => {
        const video = videoRef.current;
        if (!video) return;
        try {
            if (isInPictureInPicture(video)) {
                await exitPictureInPicture(video);
                return;
            }
            await requestPictureInPicture(video);
            setChrome('mini');
        } catch {
            /* unsupported or gesture blocked */
        }
    };

    const remaining = Math.max(0, durationMs - currentMs);
    const skipIntroMode = playerSettings.skipIntroMode || (autoSkipIntro ? 'auto' : 'manual');
    const skipCreditsMode = playerSettings.skipCreditsMode || (autoSkipCredits ? 'auto' : 'manual');
    const inIntroRange = !!(markers.intro && !skippedIntro && currentMs >= markers.intro.startMs && currentMs < markers.intro.endMs);
    const inCreditsRange = !!(markers.credits && !skippedCredits && currentMs >= markers.credits.startMs);
    const inIntro = skipIntroMode !== 'off' && inIntroRange;
    const inCredits = skipCreditsMode !== 'off' && inCreditsRange;
    const creditsStartMs = markers.credits && markers.credits.startMs > 0 ? markers.credits.startMs : -1;
    // Same window as the TV player: credits marker, or two minutes before the end.
    const upNextAtMs = durationMs > 30000
        ? Math.min(
            creditsStartMs >= 0 ? creditsStartMs : Number.POSITIVE_INFINITY,
            Math.max(0, durationMs - 120_000),
        )
        : Number.POSITIVE_INFINITY;
    const nearEnd = Number.isFinite(upNextAtMs) && currentMs >= upNextAtMs;
    const showUpNext = !!upNextItem && !dismissedUpNext && durationMs > 30000 && (
        !!queuedNext || session.item.type === 'episode' || session.item.type === 'track'
    ) && (
        inCredits || nearEnd
    );
    const showMoreLikeThis = !showUpNext
        && relatedItems.length > 0
        && durationMs > 30000
        && (inCredits || nearEnd || dismissedUpNext)
        && (session.item.type === 'movie' || session.item.type === 'episode' || !upNextItem);

    const playUpNext = useCallback((item: PlayerItem | null) => {
        if (!item) return;
        if (queuedNext && queuedNext.ratingKey === item.ratingKey) {
            onConsumePlayNextRef.current?.();
        }
        onPlayItem?.(item, { offsetMs: 0, skipResume: true });
    }, [onPlayItem, queuedNext]);

    useEffect(() => {
        // Music never counts down to the next song: the player moves on when the song really ends (gapless when it
        // can). This countdown started two minutes before the end and cut songs short.
        if (!showUpNext || !autoplayNext || !upNextItem || isMusicPlayerItem(session.item)) {
            setUpNextIn(10);
            return undefined;
        }
        setUpNextIn(10);
        const timer = window.setInterval(() => {
            setUpNextIn((n) => {
                if (n <= 1) {
                    window.clearInterval(timer);
                    const next = nextItemRef.current;
                    if (next) {
                        if (queuedNextKeyRef.current && queuedNextKeyRef.current === next.ratingKey) {
                            onConsumePlayNextRef.current?.();
                        }
                        onPlayItemRef.current?.(next, { offsetMs: 0, skipResume: true, fromAutoplay: true });
                    }
                    return 0;
                }
                return n - 1;
            });
        }, 1000);
        return () => window.clearInterval(timer);
    }, [showUpNext, autoplayNext, upNextItem, session.item.type]); // eslint-disable-line react-hooks/exhaustive-deps

    // Cast strip: the title's own cast plus, for an episode, the show's. Taken from what the details
    // page already loaded. Anything missing is one small cast-only read each, and only once playback
    // has settled: the full item load here hit the server as the stream started and broke playback.
    useEffect(() => {
        let cancelled = false;
        const item = session.item;
        const showKey = item.type === 'episode' ? String(item.grandparentRatingKey || '') : '';
        const cachedOwn = item.cast?.length
            ? item.cast
            : (readPlayerItemCache(item.ratingKey, item.serverId)?.item?.cast || []);
        const cachedShow = showKey ? (readPlayerItemCache(showKey, item.serverId)?.item?.cast || []) : [];
        castRef.current = castLikeTitlePage(cachedOwn, cachedShow);
        const publish = () => {
            if (cancelled || !castRef.current.length || !nativeExclusiveRef.current) return;
            void updateNativePlayerSession({
                cast: nativeCastPayload(castRef.current),
                faceCast: nativeCastPayload(castRef.current, NATIVE_FACE_CAST_MAX),
            });
        };
        publish();
        // A page's cast stops at 24. A full one was probably cut short: re-read it (up to 100)
        // so Who's on screen gets the whole roster.
        const needOwn = !cachedOwn.length || cachedOwn.length >= NATIVE_CAST_MAX;
        const needShow = Boolean(showKey) && (!cachedShow.length || cachedShow.length >= NATIVE_CAST_MAX);
        if (!needOwn && !needShow) return () => { cancelled = true; };
        const timer = window.setTimeout(() => {
            void (async () => {
                const own = needOwn ? await fetchMediaPlayerCast(item.ratingKey, item.serverId).catch(() => []) : cachedOwn;
                const show = needShow ? await fetchMediaPlayerCast(showKey, item.serverId).catch(() => []) : cachedShow;
                if (cancelled) return;
                castRef.current = castLikeTitlePage(own, show);
                publish();
            })();
        }, CAST_FETCH_DELAY_MS);
        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
    }, [session.item.ratingKey]); // eslint-disable-line react-hooks/exhaustive-deps

    // Prefetch related hubs near the end for “More like this” (prefer show key for episodes).
    useEffect(() => {
        const key = String(
            session.item.grandparentRatingKey
            || session.item.ratingKey
            || '',
        ).trim();
        if (!key || relatedItemsRef.current.length) return undefined;
        const nearCredits = markers.credits
            ? currentMs >= Math.max(0, markers.credits.startMs - 120_000)
            : remaining > 0 && remaining <= 180_000;
        if (!nearCredits && !inCredits) return undefined;
        let cancelled = false;
        void fetchMediaPlayerItemMore(key, session.item.serverId).then((more) => {
            if (cancelled) return;
            const rows = (more?.related || [])
                .flatMap((hub) => hub.items || [])
                .filter((row) => row?.ratingKey && row.ratingKey !== session.item.ratingKey)
                .slice(0, 5);
            if (!rows.length) return;
            setRelatedItems(rows);
            if (nativeExclusiveRef.current) {
                void updateNativePlayerSession({
                    relatedItems: rows.map((row) => ({
                        ratingKey: row.ratingKey,
                        title: row.title,
                        thumb: row.thumb || undefined,
                    })),
                });
            }
        }).catch(() => undefined);
        return () => { cancelled = true; };
    }, [
        currentMs,
        inCredits,
        markers.credits,
        remaining,
        session.item.grandparentRatingKey,
        session.item.ratingKey,
        session.item.serverId,
    ]);

    useEffect(() => {
        const onKey = (event: KeyboardEvent) => {
            const tag = String((event.target as HTMLElement | null)?.tagName || '').toLowerCase();
            if (tag === 'input' || tag === 'select' || tag === 'textarea') return;
            if (chrome === 'mini' && !overlayRef.current?.contains(event.target as Node)) return;
            if (event.key === 'Escape' || event.key === 'BrowserBack' || event.key === 'GoBack') {
                if (openMenu) {
                    event.preventDefault();
                    setOpenMenu(null);
                    return;
                }
                if (showUpNext) {
                    event.preventDefault();
                    setDismissedUpNext(true);
                    return;
                }
                if (fullscreenElement()) return;
                if (chrome === 'mini') return;
                closePlayer();
            }
            if (event.key === ' ') {
                event.preventDefault();
                togglePlayback();
            }
            if (event.key === 'ArrowLeft') {
                event.preventDefault();
                seekBySynced(-10);
            }
            if (event.key === 'ArrowRight') {
                event.preventDefault();
                seekBySynced(10);
            }
            if (event.key === 'MediaTrackNext' || event.key === 'PageDown') {
                event.preventDefault();
                skipChapter(videoRef.current, session.item.chapters, 1);
            }
            if (event.key === 'MediaTrackPrevious' || event.key === 'PageUp') {
                event.preventDefault();
                skipChapter(videoRef.current, session.item.chapters, -1);
            }
            if ((event.key === 'm' || event.key === 'M') && !event.metaKey && !event.ctrlKey) {
                event.preventDefault();
                const video = videoRef.current;
                if (!video) return;
                video.muted = !video.muted;
                setMuted(video.muted);
            }
            if ((event.key === 'f' || event.key === 'F') && !event.metaKey && !event.ctrlKey && !event.altKey) {
                event.preventDefault();
                if (chrome === 'mini') enterTheater();
                else void toggleFullscreen();
            }
        };
        window.addEventListener('keydown', onKey);
        return () => window.removeEventListener('keydown', onKey);
    }, [chrome, onClose, openMenu, session.item.chapters, showUpNext]);

    const applyStreamChange = (patch: {
        qualityId?: string;
        audioStreamId?: string;
        subtitleStreamId?: string | null;
    }) => {
        const nextQuality = patch.qualityId ?? qualityId;
        const nextAudio = patch.audioStreamId ?? audioStreamId;
        const nextSub = patch.subtitleStreamId !== undefined ? (patch.subtitleStreamId || '') : subtitleStreamId;
        if (nextQuality === qualityId && nextAudio === audioStreamId && nextSub === subtitleStreamId) {
            setOpenMenu(null);
            return;
        }
        if (patch.qualityId != null) setQualityId(patch.qualityId);
        if (patch.audioStreamId != null) setAudioStreamId(patch.audioStreamId);
        if (patch.subtitleStreamId !== undefined) setSubtitleStreamId(nextSub);
        if (patch.subtitleStreamId !== undefined || patch.audioStreamId != null) {
            writeAvChoiceFromTracks(
                session.item.grandparentRatingKey || session.item.parentRatingKey,
                session.item.ratingKey,
                nextAudio,
                nextSub,
                audioTracks,
                subtitles,
            );
        }
        setOpenMenu(null);
        const offset = Math.max(
            0,
            Math.floor(((videoRef.current?.currentTime || 0) * 1000) || currentMsRef.current || 0),
        );
        const audioUnchanged = !nextAudio || nextAudio === (session.audioStreamId || audioStreamId);
        const directFile = audioUnchanged && nativeDirectPlayEligible({
            canDirectPlay: session.canDirectPlay,
            playbackMode: session.playbackMode,
            qualityId: nextQuality,
            audioStreamId: nextAudio,
            subtitleStreamId: nextSub,
            audioTracks,
            subtitles,
            source: session.source,
        }, { qualityId: nextQuality, audioStreamId: nextAudio, subtitleStreamId: nextSub });
        const nextSrc = buildPlaybackSrc(session.item.ratingKey, {
            sessionId: newPlaySessionId(),
            offsetMs: offset,
            qualityId: nextQuality,
            audioStreamId: nextAudio,
            subtitleStreamId: nextSub,
            directFile,
            copy: nextQuality !== 'original' || session.canCopyOriginal !== false,
            mediaIndex: session.mediaIndex || 0,
        });
        fallbackUsedRef.current = false;
        setError(null);
        swapPlaybackSrc(nextSrc, playbackModeFromSrc(nextSrc, nextQuality, session.canCopyOriginal));
    };

    const togglePlayback = () => {
        const video = videoRef.current;
        const rewindSec = Number(playerSettings.rewindOnResumeSec) || 0;
        if (nativeLiveRef.current) {
            const nextPaused = !paused;
            // Native PlayerActivity applies rewind-on-resume itself.
            void setNativePlayerPaused(nextPaused);
            setPaused(nextPaused);
            if (watchTogetherRef.current && !applyingRemoteRef.current) {
                const pos = Math.max(0, Math.floor(currentMsRef.current || 0));
                if (nextPaused) getWatchTogetherClient().pause(pos);
                else getWatchTogetherClient().play(pos);
            }
            return;
        }
        if (!video) return;
        if (video.paused) {
            if (rewindSec > 0 && pausePositionMsRef.current >= 0) {
                const target = Math.max(0, pausePositionMsRef.current - rewindSec * 1000);
                video.currentTime = target / 1000;
                pausePositionMsRef.current = -1;
            }
            void video.play();
            setPaused(false);
            if (watchTogetherRef.current && !applyingRemoteRef.current) {
                getWatchTogetherClient().play(Math.max(0, Math.floor((video.currentTime || 0) * 1000)));
            }
        } else {
            pausePositionMsRef.current = Math.max(0, Math.floor((video.currentTime || 0) * 1000));
            video.pause();
            setPaused(true);
            if (watchTogetherRef.current && !applyingRemoteRef.current) {
                getWatchTogetherClient().pause(Math.max(0, Math.floor((video.currentTime || 0) * 1000)));
            }
        }
    };

    const skipIntro = () => {
        const video = videoRef.current;
        if (!video || !markers.intro) return;
        video.currentTime = markers.intro.endMs / 1000;
        setSkippedIntro(true);
        sendTimelineRef.current('playing');
    };

    const skipCredits = () => {
        setSkippedCredits(true);
        if (upNextItem) {
            playUpNext(upNextItem);
            return;
        }
        const video = videoRef.current;
        if (!video) return;
        video.currentTime = Math.max(0, (durationMs - 1000) / 1000);
    };

    // Auto: the Skip intro button counts down 5s (playback time) before it jumps, like the official app.
    const introAutoFromRef = useRef(-1);
    if (skipIntroMode === 'auto' && inIntroRange && ready) {
        if (introAutoFromRef.current < 0 || currentMs < introAutoFromRef.current) introAutoFromRef.current = currentMs;
    } else {
        introAutoFromRef.current = -1;
    }
    const introCountdown = introAutoFromRef.current >= 0
        ? Math.max(0, Math.ceil((5000 - (currentMs - introAutoFromRef.current)) / 1000))
        : null;
    useEffect(() => {
        if (introCountdown !== 0) return;
        skipIntro();
    }, [introCountdown]);

    useEffect(() => {
        if (skipCreditsMode !== 'auto' || !inCreditsRange || !ready) return;
        skipCredits();
    }, [skipCreditsMode, inCreditsRange, upNextItem, ready]);

    const theater = chrome === 'theater';
    const showBars = !theater || controlsVisible || paused || !!error || !!openMenu;
    const bumpControls = useCallback(() => {
        setControlsVisible(true);
        window.clearTimeout(hideTimerRef.current);
        if (chrome !== 'theater' || paused || error || openMenu) return;
        hideTimerRef.current = window.setTimeout(() => setControlsVisible(false), 2800);
    }, [chrome, error, openMenu, paused]);

    useEffect(() => {
        const onWindowResize = () => setMiniWidth((width) => clampMiniPlayerWidth(width));
        window.addEventListener('resize', onWindowResize);
        return () => window.removeEventListener('resize', onWindowResize);
    }, []);

    useEffect(() => {
        const restoreBody = () => {
            const drag = miniDragRef.current;
            document.body.style.cursor = drag?.previousCursor || '';
            document.body.style.userSelect = drag?.previousUserSelect || '';
        };
        const onMove = (event: PointerEvent) => {
            const drag = miniDragRef.current;
            if (!drag || event.pointerId !== drag.pointerId) return;
            event.preventDefault();
            const dx = drag.startX - event.clientX;
            const dy = drag.startY - event.clientY;
            const delta = drag.axis === 'x'
                ? dx
                : drag.axis === 'y'
                    ? dy * (16 / 9)
                    : Math.max(dx, dy * (16 / 9));
            setMiniWidth(clampMiniPlayerWidth(drag.startWidth + delta));
        };
        const onUp = (event: PointerEvent) => {
            const drag = miniDragRef.current;
            if (!drag || event.pointerId !== drag.pointerId) return;
            restoreBody();
            miniDragRef.current = null;
            setMiniResizing(false);
            setMiniWidth((width) => {
                const next = clampMiniPlayerWidth(width);
                writeMiniPlayerWidth(next);
                return next;
            });
        };
        window.addEventListener('pointermove', onMove, { passive: false });
        window.addEventListener('pointerup', onUp);
        window.addEventListener('pointercancel', onUp);
        return () => {
            window.removeEventListener('pointermove', onMove);
            window.removeEventListener('pointerup', onUp);
            window.removeEventListener('pointercancel', onUp);
            restoreBody();
        };
    }, []);

    const beginMiniResize = (event: React.PointerEvent, axis: 'both' | 'x' | 'y' = 'both') => {
        if (theater) return;
        event.preventDefault();
        event.stopPropagation();
        miniDragRef.current = {
            pointerId: event.pointerId,
            startX: event.clientX,
            startY: event.clientY,
            startWidth: miniWidth,
            axis,
            previousCursor: document.body.style.cursor,
            previousUserSelect: document.body.style.userSelect,
        };
        setMiniResizing(true);
        document.body.style.userSelect = 'none';
        document.body.style.cursor = axis === 'x' ? 'ew-resize' : axis === 'y' ? 'ns-resize' : 'nwse-resize';
        try {
            event.currentTarget.setPointerCapture(event.pointerId);
        } catch {
            /* capture is optional */
        }
    };

    const nudgeMiniWidth = (delta: number) => {
        setMiniWidth((width) => {
            const next = clampMiniPlayerWidth(width + delta);
            writeMiniPlayerWidth(next);
            return next;
        });
    };

    const resetMiniWidth = () => {
        const next = clampMiniPlayerWidth(DEFAULT_MINI_PLAYER_WIDTH);
        setMiniWidth(next);
        writeMiniPlayerWidth(next);
    };

    useEffect(() => {
        bumpControls();
        return () => window.clearTimeout(hideTimerRef.current);
    }, [bumpControls]);

    const qualityChip = String(qualityId || session.qualityId || '').trim();
    const qualityShort = qualityChip === 'original' || !qualityChip
        ? ''
        : qualityChip.replace(/-/g, 'p · ').replace(/^(\d+)p/, '$1p');
    const modeLabel = session.live
        ? t('mediaPlayerPage.playbackLive')
        : playbackMode === 'directPlay'
        ? t('mediaPlayerPage.playbackDirectPlay')
        : playbackMode === 'directStream'
            ? t('mediaPlayerPage.playbackDirectStream')
            : [
                t('mediaPlayerPage.playbackTranscode'),
                qualityShort || (streamFallbackStageRef.current >= 2 ? '1080p' : ''),
            ].filter(Boolean).join(' · ');
    const sourceRes = formatPlayerResolution(session.source?.height, session.source?.videoResolution);
    const sourceCodec = String(session.source?.videoCodec || '').toUpperCase();
    const seekTo = (ms: number) => {
        const next = Math.max(0, Math.min(durationMs || Number.MAX_SAFE_INTEGER, ms));
        if (nativeLiveRef.current) {
            void seekNativePlayer(next);
            setCurrentMs(next);
            currentMsRef.current = next;
            if (watchTogetherRef.current && !applyingRemoteRef.current) {
                getWatchTogetherClient().seek(next, !paused);
            }
            bumpControls();
            return;
        }
        const video = videoRef.current;
        if (!video || !durationMs) return;
        video.currentTime = next / 1000;
        setCurrentMs(next);
        sendTimelineRef.current('playing');
        if (watchTogetherRef.current && !applyingRemoteRef.current) {
            getWatchTogetherClient().seek(next, !video.paused);
        }
        bumpControls();
    };
    const seekBySynced = (deltaSeconds: number) => {
        if (nativeLiveRef.current) {
            const next = Math.max(0, Math.min(
                durationMsRef.current || Number.MAX_SAFE_INTEGER,
                (currentMsRef.current || 0) + (deltaSeconds * 1000),
            ));
            seekTo(next);
            return;
        }
        const video = videoRef.current;
        if (!video) return;
        seekBy(video, deltaSeconds);
        if (watchTogetherRef.current && !applyingRemoteRef.current) {
            getWatchTogetherClient().seek(
                Math.max(0, Math.floor((video.currentTime || 0) * 1000)),
                !video.paused,
            );
        }
    };
    const retryPlayback = () => {
        setError(null);
        fallbackUsedRef.current = false;
        const offset = Math.max(0, Math.floor(currentMsRef.current || session.offsetMs || 0));
        fallbackUsedRef.current = false;
        swapPlaybackSrc(buildPlaybackSrc(session.item.ratingKey, {
            sessionId: newPlaySessionId(),
            offsetMs: offset,
            qualityId: qualityId || session.qualityId || 'original',
            audioStreamId,
            subtitleStreamId,
            directFile: nativeDirectPlayEligible({
                canDirectPlay: session.canDirectPlay,
                playbackMode: session.playbackMode,
                qualityId: qualityId || session.qualityId,
                audioStreamId,
                subtitleStreamId,
                audioTracks: session.audioTracks,
                subtitles: session.subtitles,
                source: session.source,
            }, { qualityId: qualityId || session.qualityId, audioStreamId, subtitleStreamId }),
            copy: (qualityId || session.qualityId) !== 'original' || session.canCopyOriginal !== false,
            mediaIndex: session.mediaIndex || 0,
        }));
    };
    const handleVideoClick = (event: React.MouseEvent<HTMLVideoElement>) => {
        bumpControls();
        if ((event.nativeEvent as PointerEvent).pointerType === 'touch') return;
        if (event.detail >= 2) {
            window.clearTimeout(clickTimerRef.current);
            return;
        }
        window.clearTimeout(clickTimerRef.current);
        clickTimerRef.current = window.setTimeout(() => togglePlayback(), 220);
    };
    const handleVideoDoubleClick = (event: React.MouseEvent<HTMLVideoElement>) => {
        event.preventDefault();
        window.clearTimeout(clickTimerRef.current);
        if (chrome === 'mini') enterTheater();
        else void toggleFullscreen();
    };
    const handleVideoPointerUp = (event: React.PointerEvent<HTMLVideoElement>) => {
        if (event.pointerType !== 'touch') return;
        const rect = event.currentTarget.getBoundingClientRect();
        const x = event.clientX - rect.left;
        const now = Date.now();
        const last = lastTapRef.current;
        bumpControls();
        if (last && now - last.at < 280 && Math.abs(x - last.x) < 90) {
            lastTapRef.current = null;
            window.clearTimeout(clickTimerRef.current);
            const third = rect.width / 3;
            if (x < third) seekBySynced(-10);
            else if (x > third * 2) seekBySynced(10);
            else togglePlayback();
            return;
        }
        lastTapRef.current = { at: now, x };
    };
    const playNeighbor = (item: PlayerItem | null) => {
        playUpNext(item);
    };

    if (nativeExclusive) {
        if (nativeMinimized && !error) return null;
        const showCover = !!error || nativeCover;
        return createPortal(
            <div
                className={`fixed inset-0 z-[4000] flex items-center justify-center ${showCover ? 'bg-black' : 'bg-transparent pointer-events-none'}`}
                {...(showCover ? { 'data-tv-playback-overlay': '1' } : {})}
                aria-hidden={!error}
            >
                {error ? (
                    <div className="max-w-md px-6 text-center text-sm text-white/90" data-tv-playback="1">
                        <p>{error}</p>
                        <button
                            type="button"
                            data-tv-item="1"
                            data-tv-action="1"
                            className="player-page-back mt-4 rounded-lg bg-white/15 px-4 py-2 font-semibold text-white"
                            onClick={() => onClose()}
                        >
                            {t('mediaPlayerPage.back')}
                        </button>
                    </div>
                ) : nativeCover ? (
                    // Same spinner as the native player's (43dp, accent colour, centred), so the hand-over to the
                    // player screen is seamless instead of a tiny grey spinner swapping for a big one.
                    <Loader2
                        className="animate-spin text-plex"
                        strokeWidth={2.4}
                        style={{ width: 'calc(43px / var(--tv-zoom, 1))', height: 'calc(43px / var(--tv-zoom, 1))' }}
                    />
                ) : null}
            </div>,
            document.body,
        );
    }

    const overlay = (
        <div
            ref={overlayRef}
            className={`${theater
                ? `fixed inset-0 z-[4000] flex h-full w-full flex-col bg-black ${showBars ? '' : 'cursor-none'}`
                : `fixed bottom-4 right-4 z-[3200] flex flex-col overflow-hidden rounded-2xl border border-white/15 bg-black shadow-2xl ${miniResizing ? 'cursor-nwse-resize' : ''}`}`}
            style={theater ? undefined : { width: miniWidth }}
            role={theater ? 'dialog' : 'region'}
            aria-modal={theater}
            aria-label={session.item.title}
            onMouseMove={bumpControls}
            onPointerDown={bumpControls}
        >
            {!theater ? (
                <>
                    <div
                        className="absolute inset-y-0 left-0 z-20 w-2 cursor-ew-resize touch-none"
                        onPointerDown={(event) => beginMiniResize(event, 'x')}
                    />
                    <div
                        className="absolute inset-x-8 top-0 z-20 h-2 cursor-ns-resize touch-none"
                        onPointerDown={(event) => beginMiniResize(event, 'y')}
                    />
                    <div
                        role="slider"
                        tabIndex={0}
                        aria-label={t('mediaPlayerPage.resizeMiniplayer')}
                        aria-orientation="horizontal"
                        aria-valuemin={MIN_MINI_PLAYER_WIDTH}
                        aria-valuemax={960}
                        aria-valuenow={miniWidth}
                        className="absolute left-0 top-0 z-30 h-10 w-10 cursor-nwse-resize touch-none"
                        onPointerDown={(event) => beginMiniResize(event, 'both')}
                        onDoubleClick={(event) => {
                            event.preventDefault();
                            event.stopPropagation();
                            resetMiniWidth();
                        }}
                        onKeyDown={(event) => {
                            if (event.key === 'ArrowRight' || event.key === 'ArrowUp') {
                                event.preventDefault();
                                nudgeMiniWidth(24);
                            } else if (event.key === 'ArrowLeft' || event.key === 'ArrowDown') {
                                event.preventDefault();
                                nudgeMiniWidth(-24);
                            } else if (event.key === 'Home') {
                                event.preventDefault();
                                const next = clampMiniPlayerWidth(MIN_MINI_PLAYER_WIDTH);
                                setMiniWidth(next);
                                writeMiniPlayerWidth(next);
                            } else if (event.key === 'End') {
                                event.preventDefault();
                                const next = clampMiniPlayerWidth(960);
                                setMiniWidth(next);
                                writeMiniPlayerWidth(next);
                            }
                        }}
                    >
                        <span className="pointer-events-none absolute left-1.5 top-1.5 h-3.5 w-3.5 rounded-tl-md border-l-2 border-t-2 border-white/85 drop-shadow-[0_1px_2px_rgba(0,0,0,0.85)]" />
                    </div>
                </>
            ) : null}
            <div className={`absolute inset-x-0 top-0 z-10 flex items-center justify-between gap-3 transition-opacity ${theater ? 'bg-gradient-to-b from-black/80 to-transparent p-4' : 'bg-black/80 py-2 pr-2 pl-9'} ${showBars ? 'opacity-100' : 'pointer-events-none opacity-0'}`}>
                <div className="min-w-0">
                    {showChromeLogo ? (
                        <>
                            {session.item.showTitle ? (
                                <p className="truncate text-sm font-bold text-white">{session.item.title}</p>
                            ) : (
                                <span className="sr-only">{session.item.title}</span>
                            )}
                            <PlayerClearLogo
                                src={chromeLogoUrl}
                                alt={session.item.showTitle || session.item.title}
                                className={`${theater ? 'h-10 sm:h-12' : 'h-7'} w-auto max-w-[min(100%,18rem)] object-contain object-left drop-shadow-[0_8px_18px_rgba(0,0,0,0.75)]`}
                                onError={() => setChromeLogoFailed(true)}
                            />
                        </>
                    ) : (
                        <>
                            <p className="truncate text-sm font-bold text-white">{session.item.title}</p>
                            {session.item.showTitle ? (
                                <p className="truncate text-xs text-white/70">{session.item.showTitle}</p>
                            ) : null}
                        </>
                    )}
                    {chromeDetails.length ? (
                        <p className="truncate text-xs font-semibold text-white/70">
                            {chromeDetails.map((part, index) => (
                                <React.Fragment key={part.text}>
                                    {index ? ' · ' : null}
                                    <span className={part.future ? 'text-plex' : undefined}>{part.text}</span>
                                </React.Fragment>
                            ))}
                        </p>
                    ) : null}
                    {theater ? (
                        <p className="mt-1 inline-flex max-w-full items-center truncate rounded-full bg-white/10 px-2 py-0.5 text-[10px] font-black uppercase tracking-widest text-white/80">
                            {[modeLabel, sourceRes, sourceCodec].filter(Boolean).join(' · ')}
                        </p>
                    ) : null}
                </div>
                <div className="flex shrink-0 items-center gap-1">
                    {theater ? (
                        <button
                            type="button"
                            onClick={enterMini}
                            className="inline-flex items-center gap-2 rounded-full bg-white/10 px-3 py-2 text-sm font-bold text-white hover:bg-white/20"
                            aria-label={t('mediaPlayerPage.miniplayer')}
                        >
                            <Minimize2 className="h-4 w-4" />
                            <span className="hidden sm:inline">{t('mediaPlayerPage.miniplayer')}</span>
                        </button>
                    ) : (
                        <button
                            type="button"
                            onClick={enterTheater}
                            className="inline-flex items-center rounded-full bg-white/10 p-2 text-white hover:bg-white/20"
                            aria-label={t('mediaPlayerPage.expandPlayer')}
                        >
                            <Maximize className="h-4 w-4" />
                        </button>
                    )}
                    <button
                        type="button"
                        onClick={closePlayer}
                        className={`inline-flex items-center gap-2 rounded-full bg-white/10 text-sm font-bold text-white hover:bg-white/20 ${theater ? 'px-3 py-2' : 'p-2'}`}
                        aria-label={t('mediaPlayerPage.closePlayer')}
                    >
                        <X className="h-4 w-4" />
                        {theater ? t('common.close') : null}
                    </button>
                </div>
            </div>

            <div className={`relative ${theater ? 'h-full w-full' : 'aspect-video w-full'}`}>
                <style>
                    {`video::cue {
                        color: ${playerSettings.subtitleColor};
                        font-size: ${Math.round(18 * (playerSettings.subtitleSize / 100))}px;
                        background: ${playerSettings.subtitleBackground === 'solid'
                            ? 'rgba(0,0,0,0.85)'
                            : playerSettings.subtitleBackground === 'dim'
                                ? 'rgba(0,0,0,0.45)'
                                : 'transparent'};
                    }`}
                </style>
                <video
                    ref={videoRef}
                    className="h-full w-full bg-black object-contain"
                    controls={false}
                    playsInline
                    autoPlay
                    disablePictureInPicture={false}
                    onClick={handleVideoClick}
                    onDoubleClick={handleVideoDoubleClick}
                    onPointerUp={handleVideoPointerUp}
                    onPlay={() => {
                        setPaused(false);
                        sendTimelineRef.current('playing');
                    }}
                    onPause={() => {
                        setPaused(true);
                        sendTimelineRef.current('paused');
                    }}
                    onTimeUpdate={(event) => {
                        setCurrentMs(event.currentTarget.currentTime * 1000);
                        setBuffered(bufferedRanges(event.currentTarget));
                    }}
                    onProgress={(event) => setBuffered(bufferedRanges(event.currentTarget))}
                    onRateChange={(event) => setSpeed(event.currentTarget.playbackRate || 1)}
                    onVolumeChange={(event) => {
                        setVolume(event.currentTarget.volume);
                        setMuted(event.currentTarget.muted);
                    }}
                    onDurationChange={(event) => {
                        const next = event.currentTarget.duration;
                        if (Number.isFinite(next) && next > 0) setDurationMs(next * 1000);
                    }}
                    onEnded={() => {
                        sendTimelineRef.current('stopped', undefined, { ended: true });
                        if (autoplayNext && upNextItem) {
                            playUpNext(upNextItem);
                            return;
                        }
                        onClose({ ended: true, item: session.item });
                    }}
                />

                {pip ? (
                    <div className="pointer-events-none absolute inset-0 flex items-center justify-center bg-black/80 p-4 text-center">
                        <p className="text-xs font-bold uppercase tracking-widest text-white/80">{t('mediaPlayerPage.playingInPip')}</p>
                    </div>
                ) : null}

                {error ? (
                    <div className="absolute inset-0 z-30 flex items-center justify-center bg-black/80 p-6 text-center" data-tv-playback="1">
                        <div>
                            <p className="font-bold text-white">{error}</p>
                            <p className="mt-2 text-sm text-white/70">
                                {t('mediaPlayerPage.retryPlaybackHint', { time: formatClock(currentMsRef.current || session.offsetMs || 0) })}
                            </p>
                            <div className="mt-4 flex flex-wrap justify-center gap-2">
                                <button type="button" data-tv-item="1" data-tv-action="1" onClick={retryPlayback} className="rounded-lg bg-plex px-4 py-2 text-sm font-black text-black">
                                    {t('mediaPlayerPage.retryPlayback')}
                                </button>
                                <button type="button" data-tv-item="1" data-tv-action="1" onClick={closePlayer} className="rounded-lg bg-white/10 px-4 py-2 text-sm font-bold text-white">
                                    {t('common.close')}
                                </button>
                            </div>
                        </div>
                    </div>
                ) : null}

                {!error && !ready ? (
                    <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center gap-3">
                        <Loader2 className="h-10 w-10 animate-spin text-white/80" />
                        <p className="text-xs font-bold uppercase tracking-widest text-white/70">{t('mediaPlayerPage.buffering')}</p>
                    </div>
                ) : null}

                {inIntro ? (
                    <button
                        type="button"
                        onClick={skipIntro}
                        className={`absolute z-20 rounded-full bg-white font-black text-black shadow-lg ${theater ? 'right-4 bottom-28 px-4 py-2 text-sm' : 'right-2 bottom-2 px-2.5 py-1 text-xs'}`}
                    >
                        {t('mediaPlayerPage.skipIntro')}{introCountdown ? ` (${introCountdown})` : ''}
                    </button>
                ) : null}

                {inCredits && !showUpNext ? (
                    <button
                        type="button"
                        onClick={skipCredits}
                        className={`absolute z-20 rounded-full bg-white font-black text-black shadow-lg ${theater ? 'right-4 bottom-28 px-4 py-2 text-sm' : 'right-2 bottom-2 px-2.5 py-1 text-xs'}`}
                    >
                        {t('mediaPlayerPage.skipCredits')}
                    </button>
                ) : null}

                {showUpNext && upNextItem && theater ? (
                    <div className="absolute right-4 bottom-28 z-20 w-72 overflow-hidden rounded-2xl border border-white/15 bg-black/90 shadow-2xl">
                        {upNextItem.thumb ? (
                            <img src={plexImageUrl(upNextItem.thumb, 426, 240, { quality: PLAYER_POSTER_QUALITY })} alt="" className="aspect-video w-full object-cover" />
                        ) : null}
                        <div className="p-3">
                            <p className="text-[10px] font-black uppercase tracking-widest text-white/50">{t('mediaPlayerPage.upNext')}</p>
                            <p className="mt-1 truncate text-sm font-bold text-white">{upNextItem.title}</p>
                            {autoplayNext ? (
                                <p className="text-xs text-white/70">{t('mediaPlayerPage.nextEpisodeIn', { seconds: upNextIn })}</p>
                            ) : null}
                            <div className="mt-3 flex gap-2">
                                <button
                                    type="button"
                                    onClick={() => playUpNext(upNextItem)}
                                    className="rounded-lg bg-plex px-3 py-1.5 text-xs font-black text-black"
                                >
                                    {t('mediaPlayerPage.playNow')}
                                </button>
                                <button
                                    type="button"
                                    onClick={() => setDismissedUpNext(true)}
                                    className="rounded-lg bg-white/10 px-3 py-1.5 text-xs font-bold text-white"
                                >
                                    {t('mediaPlayerPage.watchCredits')}
                                </button>
                            </div>
                        </div>
                    </div>
                ) : null}

                {showMoreLikeThis && theater ? (
                    <div className="absolute right-4 bottom-28 z-20 w-80 overflow-hidden rounded-2xl border border-white/15 bg-black/90 shadow-2xl">
                        <div className="p-3">
                            <p className="text-[10px] font-black uppercase tracking-widest text-white/50">
                                {t('mediaPlayerPage.moreLikeThis')}
                            </p>
                            <div className="mt-2 flex flex-col gap-1.5">
                                {relatedItems.slice(0, 4).map((row) => (
                                    <button
                                        key={row.ratingKey}
                                        type="button"
                                        data-tv-item="1"
                                        onClick={() => onPlayItem?.(row, { offsetMs: 0, skipResume: true })}
                                        className="flex items-center gap-2 rounded-lg bg-white/5 px-2 py-1.5 text-left hover:bg-white/15"
                                    >
                                        {row.thumb ? (
                                            <img
                                                src={plexImageUrl(row.thumb, 80, 120, { quality: 50 })}
                                                alt=""
                                                className="h-12 w-8 shrink-0 rounded object-cover"
                                            />
                                        ) : (
                                            <span className="h-12 w-8 shrink-0 rounded bg-white/10" />
                                        )}
                                        <span className="min-w-0 truncate text-xs font-bold text-white">{row.title}</span>
                                    </button>
                                ))}
                            </div>
                        </div>
                    </div>
                ) : null}
            </div>

            <div className={`z-10 transition-opacity ${theater ? 'absolute inset-x-0 bottom-0 bg-gradient-to-t from-black/85 to-transparent px-4 pb-5 pt-10' : 'bg-black px-3 pb-3 pt-1'} ${showBars ? 'opacity-100' : 'pointer-events-none opacity-0'}`}>
                <PlayerSeekBar
                    currentMs={currentMs}
                    durationMs={durationMs}
                    buffered={buffered}
                    markers={markers}
                    previewThumbTemplate={session.previewThumbTemplate}
                    label={session.item.title}
                    onSeek={seekTo}
                />
                <div className="mt-2 flex flex-wrap items-center justify-between gap-2 text-xs font-bold text-white/80">
                    <div className="flex min-w-0 flex-wrap items-center gap-2">
                        {theater && previousItem ? (
                            <button
                                type="button"
                                onClick={() => playNeighbor(previousItem)}
                                className="inline-flex items-center gap-1 rounded-full bg-white/10 px-2.5 py-1.5 text-white hover:bg-white/20"
                                aria-label={t('mediaPlayerPage.previousEpisode')}
                            >
                                <SkipBack className="h-4 w-4" />
                                <span className="hidden sm:inline">{t('mediaPlayerPage.previousEpisode')}</span>
                            </button>
                        ) : null}
                        <button
                            type="button"
                            onClick={togglePlayback}
                            className="inline-flex items-center gap-2 rounded-full bg-white/10 px-3 py-1.5 text-white hover:bg-white/20"
                        >
                            {paused ? <Play className="h-4 w-4" /> : <Pause className="h-4 w-4" />}
                            {theater ? (paused ? t('mediaPlayerPage.play') : t('mediaPlayerPage.pause')) : null}
                        </button>
                        {theater && upNextItem ? (
                            <button
                                type="button"
                                onClick={() => playNeighbor(upNextItem)}
                                className="inline-flex items-center gap-1 rounded-full bg-white/10 px-2.5 py-1.5 text-white hover:bg-white/20"
                                aria-label={t('mediaPlayerPage.nextEpisode')}
                            >
                                <SkipForward className="h-4 w-4" />
                                <span className="hidden sm:inline">{t('mediaPlayerPage.nextEpisode')}</span>
                            </button>
                        ) : null}
                        {theater ? (
                            <>
                                <button
                                    type="button"
                                    onClick={() => seekBySynced(-10)}
                                    className="inline-flex h-9 w-9 items-center justify-center rounded-full bg-white/10 text-white hover:bg-white/20"
                                    aria-label={t('mediaPlayerPage.skipBack')}
                                >
                                    <PlayerSkipBackIcon className="h-6 w-6" />
                                </button>
                                <button
                                    type="button"
                                    onClick={() => seekBySynced(10)}
                                    className="inline-flex h-9 w-9 items-center justify-center rounded-full bg-white/10 text-white hover:bg-white/20"
                                    aria-label={t('mediaPlayerPage.skipForward')}
                                >
                                    <PlayerSkipForwardIcon className="h-6 w-6" />
                                </button>
                                {(session.item.chapters || []).length ? (
                                    <>
                                        <button
                                            type="button"
                                            onClick={() => skipChapter(videoRef.current, session.item.chapters, -1)}
                                            className="inline-flex items-center rounded-full bg-white/10 px-2.5 py-1.5 text-xs font-bold text-white hover:bg-white/20"
                                            aria-label={t('mediaPlayerPage.chapterPrevious')}
                                        >
                                            {t('mediaPlayerPage.chapterPrevious')}
                                        </button>
                                        <button
                                            type="button"
                                            onClick={() => skipChapter(videoRef.current, session.item.chapters, 1)}
                                            className="inline-flex items-center rounded-full bg-white/10 px-2.5 py-1.5 text-xs font-bold text-white hover:bg-white/20"
                                            aria-label={t('mediaPlayerPage.chapterNext')}
                                        >
                                            {t('mediaPlayerPage.chapterNext')}
                                        </button>
                                    </>
                                ) : null}
                                <button
                                    type="button"
                                    onClick={() => {
                                        const video = videoRef.current;
                                        if (!video) return;
                                        video.muted = !video.muted;
                                        setMuted(video.muted);
                                    }}
                                    className="inline-flex items-center rounded-full bg-white/10 px-2.5 py-1.5 text-white hover:bg-white/20"
                                    aria-label={muted ? t('mediaPlayerPage.unmute') : t('mediaPlayerPage.mute')}
                                >
                                    {muted || volume === 0 ? <VolumeX className="h-4 w-4" /> : <Volume2 className="h-4 w-4" />}
                                </button>
                                <input
                                    type="range"
                                    min={0}
                                    max={1}
                                    step={0.05}
                                    value={muted ? 0 : volume}
                                    onChange={(event) => {
                                        const video = videoRef.current;
                                        const next = Number(event.target.value);
                                        if (video) {
                                            video.volume = next;
                                            video.muted = next === 0;
                                        }
                                        setVolume(next);
                                        setMuted(next === 0);
                                    }}
                                    className="w-20 accent-plex"
                                    aria-label={t('mediaPlayerPage.volume')}
                                />
                                <TrackPicker
                                    label={t('mediaPlayerPage.speed')}
                                    value={String(speed)}
                                    options={PLAYBACK_SPEEDS.map((rate) => ({ id: String(rate), label: `${rate}×` }))}
                                    open={openMenu === 'speed'}
                                    onToggle={() => setOpenMenu((current) => current === 'speed' ? null : 'speed')}
                                    onChange={(id) => {
                                        const next = Number(id) || 1;
                                        const video = videoRef.current;
                                        if (video) video.playbackRate = next;
                                        setSpeed(next);
                                        setOpenMenu(null);
                                    }}
                                />
                                {versions.length > 1 ? (
                                    <TrackPicker
                                        label={t('mediaPlayerPage.version')}
                                        value={mediaIndex}
                                        options={versions.map((row) => ({ id: String(row.mediaIndex), label: row.label }))}
                                        open={openMenu === 'version'}
                                        onToggle={() => setOpenMenu((current) => current === 'version' ? null : 'version')}
                                        onChange={(id) => {
                                            setOpenMenu(null);
                                            const nextIndex = Number(id) || 0;
                                            writeVersionChoice(session.item, nextIndex);
                                            onPlayItem?.(session.item, {
                                                offsetMs: Math.floor(currentMsRef.current || 0),
                                                mediaIndex: nextIndex,
                                                skipResume: true,
                                            });
                                        }}
                                    />
                                ) : null}
                                <TrackPicker
                                    label={t('mediaPlayerPage.quality')}
                                    value={qualityId}
                                    options={qualities}
                                    open={openMenu === 'quality'}
                                    onToggle={() => setOpenMenu((current) => current === 'quality' ? null : 'quality')}
                                    onChange={(id) => applyStreamChange({ qualityId: id })}
                                />
                                <TrackPicker
                                    label={t('mediaPlayerPage.audio')}
                                    value={audioStreamId}
                                    options={audioTracks}
                                    open={openMenu === 'audio'}
                                    onToggle={() => setOpenMenu((current) => current === 'audio' ? null : 'audio')}
                                    onChange={(id) => applyStreamChange({ audioStreamId: id })}
                                />
                                {subtitles.length ? (
                                    <TrackPicker
                                        label={t('mediaPlayerPage.subtitles')}
                                        value={subtitleStreamId}
                                        options={[
                                            { id: '', label: t('mediaPlayerPage.subtitlesOff') },
                                            ...subtitles,
                                        ]}
                                        open={openMenu === 'subtitles'}
                                        onToggle={() => setOpenMenu((current) => current === 'subtitles' ? null : 'subtitles')}
                                        onChange={(id) => applyStreamChange({ subtitleStreamId: id })}
                                    />
                                ) : null}
                                {(session.item.chapters || []).length ? (
                                    <TrackPicker
                                        label={t('mediaPlayerPage.chapters')}
                                        value=""
                                        options={(session.item.chapters || []).map((row, index) => ({
                                            id: String(row.startMs),
                                            label: row.title || `${t('mediaPlayerPage.chapters')} ${index + 1}`,
                                        }))}
                                        open={openMenu === 'chapters'}
                                        onToggle={() => setOpenMenu((current) => current === 'chapters' ? null : 'chapters')}
                                        onChange={(id) => {
                                            setOpenMenu(null);
                                            seekTo(Number(id) || 0);
                                        }}
                                    />
                                ) : null}
                            </>
                        ) : null}
                    </div>
                    <div className="flex shrink-0 items-center gap-2">
                        <span>{formatClock(currentMs)}{theater ? ` / ${formatClock(durationMs)}` : ''}</span>
                        {pipSupported ? (
                            <button
                                type="button"
                                onClick={() => { void togglePip(); }}
                                className="inline-flex items-center gap-2 rounded-full bg-white/10 px-2.5 py-1.5 text-white hover:bg-white/20"
                                aria-label={pip ? t('mediaPlayerPage.exitPictureInPicture') : t('mediaPlayerPage.pictureInPicture')}
                            >
                                <PictureInPicture2 className="h-4 w-4" />
                                {theater ? (
                                    <span className="hidden sm:inline">{pip ? t('mediaPlayerPage.exitPictureInPicture') : t('mediaPlayerPage.pictureInPicture')}</span>
                                ) : null}
                            </button>
                        ) : null}
                        {theater ? (
                            <button
                                type="button"
                                onClick={() => { void toggleFullscreen(); }}
                                className="inline-flex items-center gap-2 rounded-full bg-white/10 px-3 py-1.5 text-white hover:bg-white/20"
                                aria-label={fullscreen ? t('mediaPlayerPage.exitFullscreen') : t('mediaPlayerPage.fullscreen')}
                            >
                                {fullscreen ? <Minimize className="h-4 w-4" /> : <Maximize className="h-4 w-4" />}
                                <span className="hidden sm:inline">{fullscreen ? t('mediaPlayerPage.exitFullscreen') : t('mediaPlayerPage.fullscreen')}</span>
                            </button>
                        ) : null}
                    </div>
                </div>
            </div>
        </div>
    );

    if (typeof document === 'undefined') return null;
    return createPortal(overlay, document.body);
};
