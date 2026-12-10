import { isNativePhoneHomeSupported } from '../plex-client/nativePhoneHome';
import { readDiscoverUiLocale } from '../discovery/i18n/types';
import { setNativeDetailActions, useNativePhoneDetails } from './useNativePhoneDetails';
import { setNativeSurface, setNativeTitleData } from './nativeTitleData';
import { ratingPillTexts } from '../discovery/MediaRatingPills';
import { rowServerName } from './PlayerRail';
import { phoneCaptionLines } from './PlayerPosterCard';
import { nativePhoneDetailsSheet } from '../plex-client/nativePhoneDetails';
import React, { useCallback, useContext, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { createSheetSwipe } from './sheetSwipe';
import { ArrowLeft, Bookmark, BookmarkCheck, Calendar, Captions, Check, CircleCheck, ChevronDown, ChevronUp, Clock, Eye, EyeOff, Film, Info, ListPlus, Loader2, Play, Radio, RotateCcw, Shuffle, SkipForward, Star, Users, Volume2, X } from 'lucide-react';
import { isWatchTogetherAvailable } from './watchTogetherClient';
import { WatchTogetherChoice } from './WatchTogetherChoice';
import { PLAYER_APP_BASE, PLAYER_NAVIGATE_EVENT } from './paths';
import {
    Carousel,
    DiscoverHomeRowSkeleton,
    DiscoveryFactWidget,
    MediaRatingPills,
    NoPosterPlaceholder,
    homeRailPosterDensity,
    useDiscoverGridSize,
    useDiscoverI18n,
    type CombinedRatings,
} from './host';
import { addMediaPlayerPlaylistItem, createMediaPlayerPlaylist, fetchArtistFacts, fetchArtistPopularTracks, fetchMusicRadio, type ArtistFacts, fetchMediaPlayerItem, fetchMediaPlayerItemMore, fetchMediaPlayerNeighbors, fetchMediaPlayerPlaylists, fetchMediaPlayerWatchlist, pausePlayerBackgroundLoads, resumePlayerBackgroundLoads, setMediaPlayerRating, setMediaPlayerWatched, setMediaPlayerWatchlisted, setSeasonEpisodesWatched } from './api';
import { MediaPlayerThemeTune } from './MediaPlayerThemeTune';
import {
    OVERVIEW_FACT_WIDTH_CLASS,
    OVERVIEW_SPOTLIGHT_CARD_SHELL_CLASS,
    OverviewFacts,
    OverviewFactsSpotlight,
    OverviewGenres,
    OverviewLinks,
    OverviewSummary,
    genreHue as genreHueOf,
} from './MediaPlayerOverview';
import { PlayerBackdropImage } from './PlayerBackdropImage';
import { NativeDetailActionsBridge, num as actNum, rasterSvg, rgbOf as actRgb } from './NativeDetailActionsBridge';
import { NativeSeasonTabsBridge } from './NativeSeasonTabsBridge';
import { NativeDetailsTextBridge, useNativeBrandMark, type NativeDetailsTextContent } from './NativeDetailsTextBridge';
import { nativeOverlayOpen, watchNativeMenuFlag } from './nativeOverlay';
import { kotlinItemWrite, loadKotlinItemPage, nativeScreenOn } from '../plex-client/nativePlexClient';
import { nativePageHide, nativePageSet } from '../plex-client/nativeHome';
import { isNativeDetailsActive, isNativeHomeSupported, nativeDetailsEnter, nativeDetailsLeave, nativeDetailsScroll, nativeHomeReleaseFocus, nativeHomeSetSurface, nativeRailFocus, nativeRailHide, nativeRailInjectKey, nativeRailRect, nativeRailSet, nativeRailSuppressed, onNativeHomeEvent, setNativeHomeStageClear } from '../plex-client/nativeHome';
import { nativeAbsoluteUrl, nativeCardImage } from './nativeHomePayload';
import { NativeDetailRail, type DetailRailItem } from './NativeDetailRail';
import { readPerfFlags } from './PlayerPerfOverlay';
import { PlayerClearLogo } from './PlayerClearLogo';
import { PlayerFileInfo } from './PlayerFileInfo';
import { PlayerVersionDialog } from './PlayerVersionDialog';
import { PlayerItemMenu, type PlayerItemMenuHandle } from './PlayerItemMenu';
import { PlayerSeasonWatchDialog } from './PlayerSeasonWatchDialog';
import { nativeDialogsSupported } from '../plex-client/useNativeDialog';
import { CommonSenseMediaIcon } from './CommonSenseMediaIcon';
import { PlayerServiceBrandMark } from './PlayerServiceBrandMark';
import { PlayerRail } from './PlayerRail';
import { MediaPlayerMusicTracks } from './MediaPlayerMusicTracks';
import { PlayerTvStatusPanel } from './PlayerTvStatusPanel';
import { watchedTickPositionClass, type PlayerRatingSources } from './playerSettings';
import { usePlayerSettings } from './usePlayerSettings';
import {
    detectPlayerHdrLabel,
    formatBitrateMbps,
    formatEpisodeCode,
    fileInfoPills,
    formatMediaAudioLine,
    formatMediaVideoLine,
    formatPlayerDate,
    newSeasonInfo,
    premiereLineText,
    formatPlayerDuration,
    formatPlayerResolution,
    isFuturePlayerDate,
    playerHdrBadgeTitle,
    remainingWatchMs,
    type FileInfoPill,
    isPlayerTrailer,
    isMusicPlayerItem,
    MUSIC_NOW_PLAYING_EVENT,
    type MusicNowPlayingDetail,
    plexImageUrl,
    PLAYER_POSTER_QUALITY,
    resizePlexArtUrl,
    billboardBackdropFor,
    plexBackdropUrl,
    plexSquareArtUrl,
    plexLogoUrl,
    applyRememberedProgress,
    PLAYER_PROGRESS_EVENT,
    progressPercent,
    shouldOfferResume,
    subtitleCodecNeedsBurn,
    watchTargetTouches,
    titleCaseProfile,
    withWatchedProgress,
} from './playerUtils';
import { isLanHttpImage, loadLanImage } from './lanImage';
import { WeblessContext, setWebless, useWeblessState } from './nativeWebless';
import { nativeDataEnabled } from './nativeFlow';
import { hasNativeProfile } from './nativeBuild';
import { answerNativeVertical, recheckTwinFocus, focusSeasonEpisodeWhenReady, hasRememberedTvFocus, nativeVerticalActive, mirrorNativeEpisodeFocus, nativeEpisodeCardOf, pinTvDetailsTop, revealTvEpisodeCard } from '../plex-client/useTvRemote';
import { nativeRectVw, readRectZoom, rectZoomFix } from '../shared/ui';
import { PLAYER_SCROLL_ID } from './paths';
import {
    DEFAULT_BACKDROP_SURFACE_RGB,
    formatTvDetailsBackdropPosition,
    formatWebDetailsBackdropPosition,
    peekImageFocalPoint,
    peekSurfaceColor,
    resolveImageFocalPoint,
    sampleBackdropSurfaceColor,
    samplePosterSurfaceColor,
} from '../shared/imageFocalPoint';
import {
    writePlayerScrollTop,
    PLAYER_METADATA_REFRESHED_EVENT,
    readPlayerItemCache,
    takePlayerItemSeed,
    writePlayerItemCache,
    readAvChoice,
    readMediaIndexChoice,
    readVersionChoice,
    resolveAvChoiceForTracks,
    writeAvChoiceFromTracks,
    writeMediaIndexChoice,
    writeVersionChoice,
} from './playerMemory';
import type { PlayerItem, PlayerLibraryHub, PlayerMediaPartInfo, PlayerMediaStreamInfo, PlayerPlayOptions, PlayerRatings, PlayerVersion } from './types';
import { hideEpisodeSpoilers } from './spoilers';
import {
    TrailerPreview,
    TRAILER_COLLAPSE_EVENT,
    TRAILER_EXPAND_EVENT,
    TRAILER_TOGGLE_EVENT,
    type TrailerPreviewHandle,
} from './TrailerPreview';
import { softenSurfaceRgb, TV_FLOOR_RGB, tvTintSurfaceRgb } from './tvSurface';
import { TvButton } from '../shared/TvButton';

/** Airdate text, orange when the episode hasn't aired yet. */
const airdateNode = (value: string | number | null | undefined, locale: string) => {
    const text = formatPlayerDate(value, locale);
    if (!text) return null;
    return isFuturePlayerDate(value)
        ? <span key="airdate" className="text-plex">{text}</span>
        : text;
};

/** Join meta bits (strings or nodes) with a separator, dropping empty ones. */
const joinMeta = (parts: React.ReactNode[], separator: string) => parts
    .filter((part) => part !== null && part !== undefined && part !== false && part !== '')
    .map((part, index) => (
        <React.Fragment key={index}>
            {index ? separator : null}
            {part}
        </React.Fragment>
    ));

const isPhoneDetailsUi = () => {
    try {
        return document.documentElement?.dataset?.phone === '1';
    } catch {
        return false;
    }
};


/** Horizontal-only rail pan. scrollIntoView also moves the page under CSS zoom. */
const panTvOverflowX = (scroller: HTMLElement, node: HTMLElement, mode: 'nearest' | 'center' = 'nearest') => {
    if (scroller.scrollWidth <= scroller.clientWidth + 8) return;
    const zoom = Math.max(0.01, readRectZoom());
    const s = scroller.getBoundingClientRect();
    const n = node.getBoundingClientRect();
    const left = scroller.scrollLeft + (n.left - s.left) / zoom;
    const width = n.width / zoom;
    const max = Math.max(0, scroller.scrollWidth - scroller.clientWidth);
    if (mode === 'center') {
        scroller.scrollLeft = Math.max(0, Math.min(max, left + width / 2 - scroller.clientWidth / 2));
        return;
    }
    const peek = 72;
    let next = scroller.scrollLeft;
    if (left < scroller.scrollLeft + peek) next = Math.max(0, left - peek);
    else if (left + width + peek > scroller.scrollLeft + scroller.clientWidth) {
        next = Math.min(max, left + width + peek - scroller.clientWidth);
    }
    scroller.scrollLeft = next;
};

const episodeHasMediaInfo = (ep?: PlayerItem | null) => Boolean(
    ep?.mediaInfo?.[0]?.parts?.[0]?.video
    || ep?.mediaInfo?.[0]?.videoCodec,
);

const episodeTechPills = (ep?: PlayerItem | null): FileInfoPill[] => (
    ep ? fileInfoPills(ep).filter((pill) => pill.label) : []
);

const channelLayoutLabel = (channels?: number | null) => {
    const n = Number(channels || 0);
    if (n === 1) return 'Mono';
    if (n === 2) return '2.0';
    if (n === 6) return '5.1';
    if (n === 8) return '7.1';
    return n > 0 ? `${n}ch` : '';
};

const trackLanguage = (stream?: PlayerMediaStreamInfo | null) => (
    String(stream?.language || stream?.languageTag || '').trim()
);

const trackCodec = (stream?: PlayerMediaStreamInfo | null) => (
    String(stream?.codec || '').replace(/_/g, '-').toUpperCase()
);

type TrackChipPrefs = {
    audioLanguage?: string | null;
    subtitleMode?: string | null;
    burnSubtitles?: string | null;
};

/**
 * Plex-style "what will play" chips, e.g. "English (EAC3 5.1)" and "English (ASS)" / "Off".
 * They show what pressing the episode will actually play, picked the way playback picks:
 * the track you chose for this show in the player (saved per show), then the audio
 * language and subtitle mode settings, then Plex's own selection.
 */
const episodeTrackChips = (ep?: PlayerItem | null, prefs: TrackChipPrefs = {}) => {
    const part = ep?.mediaInfo?.[0]?.parts?.[0];
    // Season /children rows carry no streams until the spotlight fetch lands — don't claim "Off".
    if (!part || !(part.audio || []).length) return null;
    const audioRows = part.audio || [];
    const subRows = part.subtitles || [];
    const saved = readAvChoice(ep?.grandparentRatingKey || ep?.parentRatingKey, ep?.ratingKey);
    const resolved = resolveAvChoiceForTracks(
        saved,
        audioRows.filter((row) => row.id) as Array<{ id?: string | null; language?: string | null; languageTag?: string | null }>,
        subRows.filter((row) => row.id) as Array<{ id?: string | null; language?: string | null; languageTag?: string | null }>,
    );
    const byId = <T extends { id?: string | null }>(rows: T[], id?: string) => (
        id ? rows.find((row) => String(row.id || '') === String(id)) || null : null
    );
    const lang = String(prefs.audioLanguage || '').toLowerCase().trim();
    const langBase = lang.split(/[-_]/)[0];
    const audioByLang = lang
        ? audioRows.find((row) => {
            const blob = String(row.languageTag || row.language || '').toLowerCase();
            return blob === lang || (!!langBase && (blob.startsWith(langBase) || blob.includes(langBase)));
        }) || null
        : null;
    const audio = byId(audioRows, resolved.audioStreamId)
        || audioByLang
        || audioRows.find((row) => row.selected)
        || audioRows[0]
        || null;
    let sub: (typeof subRows)[number] | null = null;
    if (resolved.subtitleStreamId === '0') {
        sub = null;
    } else if (resolved.subtitleStreamId) {
        sub = byId(subRows, resolved.subtitleStreamId);
    } else {
        // Same default as starting playback: Plex's selection, then the Subtitles mode.
        const mode = String(prefs.subtitleMode || 'forced');
        const plexPick = subRows.find((row) => row.selected) || null;
        if (mode === 'off' || !subRows.length) sub = null;
        else if (plexPick) sub = plexPick;
        else sub = defaultSubtitleForMode(subRows, mode, prefs.burnSubtitles);
    }
    return trackChipLabels(audio, sub);
};

type ChipTrack = { codec?: string | null; channels?: number | null; language?: string | null; languageTag?: string | null; forced?: boolean | null };

/** "English (EAC3 5.1)" / "English Forced (PGS)" / "Off" for the chosen audio and subtitle. */
const trackChipLabels = (audio?: ChipTrack | null, sub?: ChipTrack | null) => {
    const audioDetail = [trackCodec(audio), channelLayoutLabel(audio?.channels)].filter(Boolean).join(' ');
    const audioLabel = audio
        ? [trackLanguage(audio) || 'Unknown', audioDetail ? `(${audioDetail})` : ''].filter(Boolean).join(' ')
        : '';
    const subName = sub ? [trackLanguage(sub) || 'Unknown', sub.forced ? 'Forced' : ''].filter(Boolean).join(' ') : '';
    const subLabel = sub ? [subName, trackCodec(sub) ? `(${trackCodec(sub)})` : ''].filter(Boolean).join(' ') : 'Off';
    return { audio: audioLabel, subtitles: subLabel };
};

/**
 * The subtitle the Subtitles setting picks when neither this app nor Plex chose one:
 * Always -> the first full track (not a forced-only one), text first; Forced -> a forced track;
 * Off -> none. Same rule as pickSubtitleId in plexDirect, so the page and playback agree.
 */
const defaultSubtitleForMode = <T extends { codec?: string | null; forced?: boolean | null }>(
    rows: T[],
    mode?: string | null,
    burnSubtitles?: string | null,
): T | null => {
    const value = String(mode || 'forced');
    if (value === 'off' || !rows.length) return null;
    const text = rows.filter((row) => !subtitleCodecNeedsBurn(row.codec, burnSubtitles || 'auto'));
    if (value === 'forced') return text.find((row) => row.forced) || rows.find((row) => row.forced) || null;
    return text.find((row) => !row.forced) || rows.find((row) => !row.forced) || text[0] || rows[0] || null;
};

/** tvTint: TV "Match page colour to artwork" is on. Off keeps the black #060a10 floor. */
const applyTvDetailsSurface = (rgb: string, tvTint = false) => {
    const tv = typeof document !== 'undefined' && (
        document.documentElement?.dataset?.tv === '1'
        || window.__PLEX_CLIENT__?.isTv === true
    );
    const tvSurface = tvTint ? tvTintSurfaceRgb(rgb) : TV_FLOOR_RGB;
    const softened = isPhoneDetailsUi() ? rgb : (tv ? tvSurface : softenSurfaceRgb(rgb));
    setNativeSurface(softened);
    const paint = `rgb(${softened})`;
    const root = document.querySelector<HTMLElement>('[data-tv-details="1"]');
    // The native view is drawing the picture and the page colour underneath: keep the page see-through
    // and hand it the colour instead of painting over it.
    const native = isNativeDetailsActive();
    // Native picks the colour from the picture itself (Home's fade) and hands it over: do not overwrite it.
    if (native && tvTint && document.documentElement.dataset.nativeFade === '1') return;
    root?.style.setProperty('--tv-details-surface', softened);
    if (root && !native) root.style.backgroundColor = paint;
    root?.querySelector<HTMLElement>('.media-details-hero-backdrop')
        ?.style.setProperty('--tv-details-surface', softened);
    const scroll = document.getElementById(PLAYER_SCROLL_ID);
    scroll?.style.setProperty('--tv-details-surface', softened);
    if (scroll && !native) scroll.style.backgroundColor = paint;
    if (native) void nativeHomeSetSurface(softened);
};

/** The native view let go: paint the page colour the page held back while native drew it. */
const repaintTvDetailsSurface = () => {
    const root = document.querySelector<HTMLElement>('[data-tv-details="1"]');
    if (!root) return;
    const rgb = root.style.getPropertyValue('--tv-details-surface').trim() || TV_FLOOR_RGB;
    const paint = `rgb(${rgb})`;
    root.style.backgroundColor = paint;
    const scroll = document.getElementById(PLAYER_SCROLL_ID);
    if (scroll) scroll.style.backgroundColor = paint;
};

const clearTvDetailsSurface = () => {
    const root = document.querySelector<HTMLElement>('[data-tv-details="1"]');
    root?.style.removeProperty('--tv-details-surface');
    if (root) root.style.backgroundColor = '';
    root?.querySelector<HTMLElement>('.media-details-hero-backdrop')
        ?.style.removeProperty('--tv-details-surface');
    const scroll = document.getElementById(PLAYER_SCROLL_ID);
    scroll?.style.removeProperty('--tv-details-surface');
    if (scroll) scroll.style.backgroundColor = '';
};

type Props = {
    ratingKey: string;
    serverId?: string | null;
    onBack: () => void;
    onOpenItem: (item: PlayerItem, opts?: { replace?: boolean }) => void;
    onOpenPerson: (person: { id: string; name: string; thumb?: string | null }) => void;
    onOpenStudio: (studio: { key: string; name: string; sectionKey?: string; mediaType?: 'movie' | 'show' }) => void;
    onPlay: (item: PlayerItem, opts?: PlayerPlayOptions) => void;
    onPlayNext?: (item: PlayerItem) => void;
    onWatchTogether?: (item: PlayerItem) => void;
    onToast?: (message: string, type?: 'success' | 'error' | 'info') => void;
    isAdmin?: boolean;
    playlistsEnabled?: boolean;
    playing?: boolean;
    playbackActive?: boolean;
};

const SectionHeading: React.FC<{ children: React.ReactNode; aside?: string }> = ({ children, aside }) => (
    <div className="flex items-center gap-3 mb-4 pr-16">
        <h3 className="text-xs font-black text-muted uppercase tracking-[0.2em]">{children}</h3>
        {aside ? <span className="text-xs font-semibold text-muted/80 whitespace-nowrap">{aside}</span> : null}
        <div className="h-px flex-1 bg-gradient-to-r from-border to-transparent" />
    </div>
);

/**
 * <img> that fades in once loaded — unless it is already in the cache, in which case it
 * shows on the first paint (the ref sees `complete` during commit), so nothing flashes.
 */
const FadeImg: React.FC<React.ImgHTMLAttributes<HTMLImageElement>> = ({ className = '', onLoad, src, ...rest }) => {
    const webless = useContext(WeblessContext);
    const [loadedSrc, setLoadedSrc] = useState('');
    const key = String(src || '');
    const ref = useCallback((node: HTMLImageElement | null) => {
        if (node?.complete && node.naturalWidth > 0) setLoadedSrc(key);
    }, [key]);
    return (
        <img
            {...rest}
            ref={ref}
            src={webless ? undefined : src}
            decoding="async"
            className={`${className} player-fade-img${loadedSrc === key ? ' is-loaded' : ''}`}
            onLoad={(event) => {
                setLoadedSrc(key);
                onLoad?.(event);
            }}
        />
    );
};

const CastAvatar: React.FC<{ name: string; thumb?: string | null }> = ({ name, thumb }) => {
    const [failed, setFailed] = useState(false);
    const [lanSrc, setLanSrc] = useState<string | null>(null);
    useEffect(() => {
        setFailed(false);
        setLanSrc(null);
    }, [thumb]);
    const webless = useContext(WeblessContext);
    const resolved = thumb && !failed && !webless ? plexImageUrl(thumb, 240, 240, { quality: 60 }) : '';
    useEffect(() => {
        const raw = String(resolved || '').trim();
        if (!isLanHttpImage(raw)) {
            setLanSrc(null);
            return undefined;
        }
        let live = true;
        loadLanImage(raw).then((url) => {
            if (live) setLanSrc(url);
        }, () => {
            if (live) setLanSrc(null);
        });
        return () => { live = false; };
    }, [resolved]);
    const src = lanSrc || resolved;
    return (
        <div
            data-tv-cast-avatar="1"
            className="relative w-40 h-40 rounded-full bg-white/5 border-2 border-border overflow-hidden transition-transform group-hover:scale-[1.03] group-hover:border-plex"
        >
            {src ? (
                <FadeImg
                    src={src}
                    alt=""
                    className="w-full h-full object-cover"
                    onError={() => setFailed(true)}
                />
            ) : (
                <div className="w-full h-full flex items-center justify-center text-muted bg-white/5" aria-hidden>
                    <Users className="w-12 h-12" />
                    <span className="sr-only">{name}</span>
                </div>
            )}
        </div>
    );
};

/** Bottom sheet for the phone pickers (season, episode): a handle, a title, rows, optional footer buttons. */
const PhoneSheet: React.FC<{
    title: string;
    onClose: () => void;
    footer?: React.ReactNode;
    children: React.ReactNode;
}> = ({ title, onClose, footer, children }) => {
    useEffect(() => {
        const onKey = (event: KeyboardEvent) => {
            if (event.key === 'Escape') onClose();
        };
        window.addEventListener('keydown', onKey);
        window.addEventListener('smp-tv-overlay-close', onClose);
        return () => {
            window.removeEventListener('keydown', onKey);
            window.removeEventListener('smp-tv-overlay-close', onClose);
        };
    }, [onClose]);
    useEffect(() => {
        document.querySelector<HTMLElement>('.phone-sheet [aria-current="true"]')?.scrollIntoView({ block: 'center' });
    }, []);
    if (typeof document === 'undefined') return null;
    return createPortal(
        <div className="phone-sheet-backdrop" onClick={onClose}>
            <div className="phone-sheet" role="dialog" aria-modal="true" aria-label={title} onClick={(event) => event.stopPropagation()}>
                <div className="phone-sheet-handle" aria-hidden />
                <p className="phone-sheet-title">{title}</p>
                <div className="phone-sheet-body">{children}</div>
                {footer ? <div className="phone-sheet-footer">{footer}</div> : null}
            </div>
        </div>,
        document.body,
    );
};

/** One episode row as the Plex app draws it: 16:9 still with the episode badge, title, date, two lines of summary. */
const PhoneEpisodeRow: React.FC<{
    row: PlayerItem;
    locale: string;
    label: string;
    current?: boolean;
    spoiler?: boolean;
    onPress: () => void;
}> = ({ row, locale, label, current = false, spoiler = false, onPress }) => {
    const aired = airdateNode(row.originallyAvailableAt, locale);
    return (
        <button
            type="button"
            onClick={onPress}
            className={`phone-episode-row${current ? ' is-current' : ''}`}
            aria-label={label}
            aria-current={current ? 'true' : undefined}
        >
            <span className="phone-episode-row-art">
                {row.thumb ? (
                    <FadeImg
                        src={plexImageUrl(row.thumb, 320, 180, { quality: PLAYER_POSTER_QUALITY })}
                        alt=""
                        className={`aspect-video w-full object-cover${spoiler ? ' player-spoiler-img' : ''}`}
                    />
                ) : (
                    <span className="block aspect-video w-full bg-white/5" />
                )}
                {row.index != null ? <span className="phone-episode-row-badge">E{row.index}</span> : null}
                {row.watched ? (
                    <span className="phone-episode-row-tick" aria-hidden>
                        <Check className="h-2.5 w-2.5 stroke-[3]" />
                    </span>
                ) : null}
                {progressPercent(row) > 0 ? (
                    <span className="phone-episode-row-progress">
                        <span style={{ width: `${progressPercent(row)}%` }} />
                    </span>
                ) : null}
            </span>
            <span className="phone-episode-row-text">
                <span className="phone-episode-row-title">{row.title}</span>
                {aired ? <span className="phone-episode-row-date">{aired}</span> : null}
                {row.summary && !spoiler ? <span className="phone-episode-row-summary">{row.summary}</span> : null}
            </span>
        </button>
    );
};

const PhoneEpisodeList: React.FC<{
    rows: PlayerItem[];
    heading: string;
    locale: string;
    playLabel: string;
    resumeLabel: string;
    onPlayEpisode: (row: PlayerItem) => void;
    /** Per-show spoiler hiding: blur this episode's still. */
    hideSpoiler?: (row: PlayerItem) => boolean;
}> = ({ rows, heading, locale, playLabel, resumeLabel, onPlayEpisode, hideSpoiler }) => (
    <section className="media-details-episodes media-details-episode-list mt-2">
        <h3 className="phone-section-heading">{heading}</h3>
        <div className="phone-episode-rows">
            {rows.map((raw) => {
                const row = applyRememberedProgress(raw);
                const action = shouldOfferResume(row) ? resumeLabel : playLabel;
                return (
                    <PhoneEpisodeRow
                        key={row.ratingKey}
                        row={row}
                        locale={locale}
                        label={row.title}
                        spoiler={!!hideSpoiler?.(row)}
                        onPress={() => onPlayEpisode(row)}
                    />
                );
            })}
        </div>
    </section>
);

/** "Did you know?" facts built only from the item's own Plex data, so a title or episode always has something to show. */
const plexTriviaFacts = (item: PlayerItem): string[] => {
    const out: string[] = [];
    const clean = (rows?: Array<string | null | undefined>) => (rows || []).map((row) => String(row || '').trim()).filter(Boolean);
    const join = (names: string[]) => (names.length <= 1
        ? (names[0] || '')
        : `${names.slice(0, -1).join(', ')} and ${names[names.length - 1]}`);
    const date = (iso?: string | null) => {
        const d = new Date(`${String(iso || '').slice(0, 10)}T12:00:00Z`);
        return Number.isNaN(d.getTime())
            ? ''
            : d.toLocaleDateString('en-GB', { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' });
    };
    const minutes = item.durationMs ? Math.round(Number(item.durationMs) / 60000) : 0;
    const directors = clean(item.directors).slice(0, 3);
    const writers = clean(item.writers).slice(0, 3);
    const genres = clean(item.genres).slice(0, 3);
    const countries = clean(item.countries).slice(0, 2);
    const studio = clean([item.studio, ...(item.networkLabels || []), ...(item.studioLabels || [])])[0] || '';
    const producers = clean((item.producers || []).map((row) => row.name)).slice(0, 3);
    const roleLines = (rows: PlayerItem['cast'] | undefined, verb: string, where: string, limit: number) => (rows || [])
        .filter((row) => row?.name && row?.role)
        .slice(0, limit)
        .map((row) => `${row.name} ${verb} ${row.role} ${where}`.trim() + '.');
    if (item.type === 'episode') {
        const show = String(item.showTitle || '').trim();
        const name = String(item.title || '').trim();
        const label = name ? `"${name}"` : 'This episode';
        if (name && item.parentIndex != null && item.index != null) {
            out.push(`${label} is episode ${item.index} of season ${item.parentIndex}${show ? ` of ${show}` : ''}.`);
        }
        const aired = date(item.originallyAvailableAt);
        if (aired) out.push(`${label} first aired on ${aired}.`);
        if (directors.length) out.push(`${label} was directed by ${join(directors)}.`);
        if (writers.length) out.push(`${label} was written by ${join(writers)}.`);
        if (minutes > 0) out.push(`${label} runs about ${minutes} minutes.`);
        out.push(...roleLines(item.guestStars, 'guest stars as', `in ${label}`, 5));
        const guests = clean((item.guestStars || []).map((row) => row.name)).slice(0, 4);
        if (guests.length >= 2) out.push(`Guest stars in ${label} include ${join(guests)}.`);
        out.push(...roleLines(item.cast, 'plays', show ? `in ${show}` : '', 4));
        if (studio && show) out.push(`${show} comes from ${studio}.`);
        return out;
    }
    const name = String(item.title || '').trim();
    if (!name) return out;
    const premiered = date(item.originallyAvailableAt);
    if (item.type === 'movie') {
        if (premiered) out.push(`${name} was first released on ${premiered}.`);
        if (minutes > 0) out.push(`${name} runs ${minutes >= 60 ? `${Math.floor(minutes / 60)}h ${minutes % 60}m` : `${minutes} minutes`}.`);
        if (directors.length) out.push(`${name} was directed by ${join(directors)}.`);
        if (writers.length) out.push(`${name} was written by ${join(writers)}.`);
        if (producers.length) out.push(`${name} was produced by ${join(producers)}.`);
        if (studio) out.push(`${name} comes from ${studio}.`);
    } else {
        if (premiered) out.push(`${name} first aired on ${premiered}.`);
        if (item.childCount && item.childCount > 0) out.push(`${name} has ${item.childCount} season${item.childCount === 1 ? '' : 's'} in your library.`);
        if (item.leafCount && item.leafCount > 0) out.push(`There are ${item.leafCount} episodes of ${name} in your library.`);
        if (minutes > 0) out.push(`An episode of ${name} runs about ${minutes} minutes.`);
        if (studio) out.push(`${name} comes from ${studio}.`);
        if (directors.length) out.push(`${name} has been directed by ${join(directors)}.`);
        if (writers.length) out.push(`${name} has been written by ${join(writers)}.`);
    }
    if (genres.length >= 2) out.push(`${name} is filed under ${join(genres)}.`);
    if (countries.length) out.push(`${name} comes from ${join(countries)}.`);
    if (item.contentRating) out.push(`${name} is rated ${item.contentRating}.`);
    out.push(...roleLines(item.cast, 'plays', `in ${name}`, 6));
    const stars = clean((item.cast || []).map((row) => row.name)).slice(0, 4);
    if (stars.length >= 3) out.push(`${name} stars ${join(stars)}.`);
    return out;
};

const hasDetailsHero = (row?: PlayerItem | null) => Boolean(
    String(row?.thumb || '').trim() || String(row?.art || '').trim(),
);

const TV_EPISODE_SKELETON_COUNT = 8;

const seedTvSeasonEpisodes = (row: PlayerItem | null | undefined, sid: string): PlayerItem[] => {
    if (!row || row.type !== 'episode' || !row.parentRatingKey) return [];
    return (readPlayerItemCache(row.parentRatingKey, sid)?.children || [])
        .filter((child) => child.type === 'episode')
        .map((child) => applyRememberedProgress(child));
};

type EpisodeCardActions = {
    spotlight: (key: string, immediate?: boolean) => void;
    play: (row: PlayerItem) => void;
};

const sameFields = (a: object, b: object) => {
    if (a === b) return true;
    const keys = Object.keys(a);
    if (keys.length !== Object.keys(b).length) return false;
    return keys.every((key) => (a as Record<string, unknown>)[key] === (b as Record<string, unknown>)[key]);
};

type DetailsEpisodeCardProps = {
    row: PlayerItem;
    isCurrent: boolean;
    isTvShell: boolean;
    playLabel: string;
    settings: ReturnType<typeof usePlayerSettings>[0];
    locale: string;
    actions: React.MutableRefObject<EpisodeCardActions>;
};

/**
 * One card in the details episode rail. Rows are compared field by field (remembered progress
 * makes a fresh copy each render), so moving focus re-renders only the two cards whose
 * highlight changes instead of the whole season.
 */
const DetailsEpisodeCard = React.memo(({ row, isCurrent, isTvShell, playLabel, settings, locale, actions }: DetailsEpisodeCardProps) => {
    const { t } = useDiscoverI18n();
    const filePills = settings.showEpisodeFilePills ? fileInfoPills(row) : [];
    return (
                <div className={`media-details-episode-card group w-[17rem] shrink-0 snap-start sm:w-[20rem]${isCurrent ? ' is-current' : ''}`}>
                    <TvButton
                        type="button"
                        data-tv-item="1"
                        data-tv-episode-btn="1"
                        data-tv-watched={row.watched ? '1' : '0'}
                        data-tv-key={row.ratingKey}
                        onFocus={() => {
                            if (isTvShell) actions.current.spotlight(String(row.ratingKey));
                        }}
                        onClick={() => {
                            if (isTvShell) actions.current.spotlight(String(row.ratingKey), true);
                            actions.current.play(row);
                        }}
                        className="relative z-0 block w-full overflow-visible rounded-[12px] border-0 bg-transparent p-0 text-left outline-none"
                        aria-label={`${playLabel}: ${row.title}`}
                    >
                        <div
                            data-tv-episode-art="1"
                            className="player-poster-frame relative overflow-hidden rounded-[12px] border border-white/10 bg-black/30"
                        >
                            {row.thumb ? (
                                <FadeImg
                                    src={plexImageUrl(row.thumb, 720, 405, { quality: PLAYER_POSTER_QUALITY })}
                                    alt=""
                                    className={`aspect-video w-full object-cover transition-transform group-hover:scale-[1.03]${
                                        hideEpisodeSpoilers(settings, row) ? ' player-spoiler-img' : ''
                                    }`}
                                />
                            ) : (
                                <div className="flex aspect-video items-center justify-center text-[10px] font-bold uppercase tracking-widest text-muted">
                                    {t('mediaPlayerPage.episodes')}
                                </div>
                            )}
                            {isTvShell && row.index != null ? (
                                <span className="player-episode-index">E{row.index}</span>
                            ) : null}
                            {row.watched ? (
                                <span
                                    title={t('mediaPlayerPage.watched')}
                                    className="player-watched-tick absolute right-1.5 top-1.5 z-10 flex h-6 w-6 items-center justify-center rounded-full bg-plex text-zinc-950 shadow-md"
                                >
                                    <Check className="h-3 w-3 stroke-[2.5]" />
                                </span>
                            ) : null}
                            {progressPercent(row) > 0 ? (
                                <div className="player-watch-bar absolute inset-x-0 bottom-0 z-10 h-0.5 bg-black/50">
                                    <div className="h-full bg-progress" style={{ width: `${progressPercent(row)}%` }} />
                                </div>
                            ) : null}
                        </div>
                    </TvButton>
                    <div className="player-episode-title mt-2 truncate text-sm font-bold text-text group-hover:text-plex group-focus-within:text-plex">{row.title}</div>
                    {(row.index != null || row.durationMs || row.originallyAvailableAt) ? (
                        // Wraps instead of truncating, so a full date in any format is never cut off.
                        <div className="player-episode-meta mt-0.5 text-sm font-bold leading-snug text-text">
                            {joinMeta([
                                row.index != null ? `Episode ${row.index}` : '',
                                row.durationMs ? formatPlayerDuration(row.durationMs) : '',
                                airdateNode(row.originallyAvailableAt, locale),
                            ], ' · ')}
                        </div>
                    ) : null}
                    {filePills.length ? (
                        <div
                            className="player-file-pills"
                            aria-label={filePills.map((pill) => pill.label).join(' ')}
                        >
                            {filePills.map((pill) => (
                                <span
                                    key={pill.key}
                                    className={`player-file-pill player-file-pill--${pill.tone}`}
                                >
                                    {pill.label}
                                </span>
                            ))}
                        </div>
                    ) : null}
                </div>
    );
}, (prev, next) => prev.isCurrent === next.isCurrent
    && prev.isTvShell === next.isTvShell
    && prev.playLabel === next.playLabel
    && prev.settings === next.settings
    && prev.locale === next.locale
    && prev.actions === next.actions
    && sameFields(prev.row, next.row));

/** Whole years between two YYYY[-MM[-DD]] dates (the end defaults to today). */
const yearsBetween = (from: string, to?: string) => {
    const a = new Date(from.length === 4 ? `${from}-07-01` : from);
    const b = to ? new Date(to.length === 4 ? `${to}-07-01` : to) : new Date();
    if (Number.isNaN(a.getTime()) || Number.isNaN(b.getTime())) return null;
    let years = b.getFullYear() - a.getFullYear();
    if (b.getMonth() < a.getMonth() || (b.getMonth() === a.getMonth() && b.getDate() < a.getDate())) years -= 1;
    return years >= 0 ? years : null;
};
const factDate = (value: string, locale: string) => {
    if (/^\d{4}$/.test(value)) return value;
    const d = new Date(value.length === 7 ? `${value}-01` : value);
    if (Number.isNaN(d.getTime())) return value;
    return value.length === 7
        ? d.toLocaleDateString(locale, { month: 'long', year: 'numeric' })
        : d.toLocaleDateString(locale, { day: 'numeric', month: 'long', year: 'numeric' });
};
/** Born (age) / died, or formed / split, and active since, as detail chips on an artist page. */
/**
 * Album anniversaries: an album that is a round number of years old this year (10, 15, 20 …), e.g.
 * "Camino Palmero turns 25 on 17 July". The biggest one wins. Album page: about itself, without the name.
 */
const anniversaryLabel = (albums: PlayerItem[], locale: string, own = false) => {
    const now = new Date();
    const thisYear = now.getFullYear();
    let best: { age: number; title: string; date: Date | null } | null = null;
    for (const album of albums) {
        const raw = String(album.originallyAvailableAt || '');
        const year = Number(raw.slice(0, 4)) || Number(album.year) || 0;
        const age = thisYear - year;
        if (!year || age < 10 || age % 5 !== 0) continue;
        const date = /^\d{4}-\d{2}-\d{2}/.test(raw) ? new Date(`${thisYear}${raw.slice(4, 10)}T12:00:00`) : null;
        if (!best || age > best.age) best = { age, title: String(album.title || ''), date };
    }
    if (!best) return null;
    const subject = own ? 'Turns' : `${best.title} turns`;
    if (!best.date) return `${own ? 'Turns' : subject} ${best.age} this year`;
    const when = best.date.toLocaleDateString(locale, { day: 'numeric', month: 'long' });
    const passed = best.date.getTime() < now.getTime() - 86_400_000;
    if (passed) return `${own ? 'Turned' : `${best.title} turned`} ${best.age} on ${when}`;
    return `${subject} ${best.age} on ${when}`;
};

const artistFactChips = (facts: ArtistFacts, locale: string) => {
    const chips: Array<{ icon: React.ReactNode; label: string; title?: string }> = [];
    if (facts.kind === 'person' && facts.begin) {
        const where = facts.beginArea ? ` in ${facts.beginArea}` : '';
        if (facts.end) {
            const age = yearsBetween(facts.begin, facts.end);
            chips.push({ icon: null, label: `${factDate(facts.begin, locale)} – ${factDate(facts.end, locale)}${age != null ? ` (aged ${age})` : ''}` });
        } else {
            const age = yearsBetween(facts.begin);
            chips.push({ icon: null, label: `Born ${factDate(facts.begin, locale)}${where}${age != null ? ` (${age})` : ''}` });
        }
    } else if (facts.kind === 'group' && facts.begin) {
        const where = facts.beginArea ? ` in ${facts.beginArea}` : '';
        chips.push({ icon: null, label: `Formed ${facts.begin.slice(0, 4)}${where}${facts.end ? ` · split ${facts.end.slice(0, 4)}` : ''}` });
    }
    // A band's "Formed" year already says when they started; "Active since" is for solo artists and unknowns.
    if (facts.activeSince && !(facts.kind === 'group' && facts.begin)) {
        chips.push({ icon: null, label: `Active since ${facts.activeSince}` });
    }
    return chips;
};

/** Artist / album bios can run to thousands of characters: keep the first few lines, ending on a sentence. */
const MUSIC_SUMMARY_MAX = 520;
const shortMusicSummary = (text: string) => {
    const clean = text.replace(/\s+/g, ' ').trim();
    if (clean.length <= MUSIC_SUMMARY_MAX) return clean;
    const head = clean.slice(0, MUSIC_SUMMARY_MAX);
    const sentenceEnd = Math.max(head.lastIndexOf('. '), head.lastIndexOf('! '), head.lastIndexOf('? '));
    if (sentenceEnd > MUSIC_SUMMARY_MAX * 0.5) return head.slice(0, sentenceEnd + 1);
    const word = head.lastIndexOf(' ');
    return `${head.slice(0, word > 0 ? word : MUSIC_SUMMARY_MAX).replace(/[,;:\s]+$/, '')}…`;
};

const NATIVE_RAIL_OVERLAY = '[data-tv-item-menu="1"], [data-tv-select-menu="1"], [data-tv-resume-dialog="1"], [data-tv-season-watch-dialog="1"], [data-tv-still-watching-dialog="1"], [data-tv-whats-new="1"], [data-tv-home-switch="1"], [data-tv-library-manager="1"], [data-tv-version-dialog="1"], [data-tv-track-dialog="1"], [data-tv-settings-dialog="1"], [data-native-player-open="1"], [role="dialog"]';
const NATIVE_RAIL_SELECTOR = '[data-tv-details="1"] .media-details-episodes [data-tv-poster-rail="1"]';

/**
 * Android TV: the episode rail is drawn by NativeEpisodeRail at the web rail's rect. The web rail stays in the page
 * (invisible, still focusable) so spotlight, the held menu, Enter and Up / Down navigation keep running on it;
 * native owns Left / Right and hands every other key back (see nativeHome.ts). Renders nothing.
 */
const NativeEpisodeRailBridge: React.FC<{
    rows: PlayerItem[];
    focusKey: string;
    actions: React.MutableRefObject<EpisodeCardActions>;
    /** Per-show spoiler hiding: this episode's still is drawn blurred. */
    hideSpoiler: (row: PlayerItem) => boolean;
}> = ({ rows, focusKey, actions, hideSpoiler }) => {
    const focusKeyRef = useRef(focusKey);
    focusKeyRef.current = focusKey;
    const payload = JSON.stringify({
        items: rows.map((raw) => {
            const row = raw.type === 'episode' ? applyRememberedProgress(raw) : raw;
            return {
                key: String(row.ratingKey),
                img: row.thumb ? nativeAbsoluteUrl(plexImageUrl(row.thumb, 720, 405, { quality: PLAYER_POSTER_QUALITY })) : '',
                label: row.index != null ? `E${row.index}` : '',
                progress: Math.round(progressPercent(row)) / 100,
                watched: row.watched === true,
                spoiler: hideSpoiler(row),
            };
        }),
    });
    const sentRef = useRef('');
    useEffect(() => {
        if (payload === sentRef.current) return;
        sentRef.current = payload;
        nativeRailSet(payload, focusKeyRef.current);
    }, [payload]);

    useEffect(() => {
        let frame = 0;
        let last = '';
        const send = () => {
            frame = 0;
            const rail = document.querySelector<HTMLElement>(NATIVE_RAIL_SELECTOR);
            if (!rail) return;
            const r = rail.getBoundingClientRect();
            if (r.width < 2 || r.height < 2) return;
            const sig = `${r.left}|${r.top}|${r.width}|${r.height}`;
            if (sig === last) return;
            last = sig;
            nativeRailRect(r.left, r.top, r.width, r.height, nativeRectVw());
        };
        const queue = () => {
            if (!frame) frame = window.requestAnimationFrame(send);
        };
        document.documentElement.dataset.nativeEps = '1';
        const scroller = document.getElementById(PLAYER_SCROLL_ID);
        scroller?.addEventListener('scroll', queue, { passive: true });
        window.addEventListener('scroll', queue, { passive: true });
        window.addEventListener('resize', queue);
        const root = document.querySelector<HTMLElement>('[data-tv-details="1"]');
        const rail = document.querySelector<HTMLElement>(NATIVE_RAIL_SELECTOR);
        const observer = typeof ResizeObserver === 'function' ? new ResizeObserver(queue) : null;
        if (observer) {
            if (root) observer.observe(root);
            if (rail) observer.observe(rail);
            const stage = rail?.closest('.media-details-episodes-stage');
            if (stage) observer.observe(stage);
        }
        root?.addEventListener('transitionend', queue, true);
        root?.addEventListener('animationend', queue, true);
        // Layout settles for a moment after mount (hub meta, fonts, images).
        const settle = [0, 120, 400, 1000, 2000].map((ms) => window.setTimeout(queue, ms));
        queue();
        // A menu / dialog or the sidebar over the page: the rail (above the WebView) must not draw over it.
        let suppressed = false;
        const syncSuppressed = () => {
            const on = nativeOverlayOpen(NATIVE_RAIL_OVERLAY);
            if (on === suppressed) return;
            suppressed = on;
            nativeRailSuppressed(on);
        };
        // Also re-measure: the rail can appear (or move) after the first measurements, when the season list arrives.
        const overlayObserver = new MutationObserver(() => {
            syncSuppressed();
            queue();
        });
        overlayObserver.observe(document.body, { childList: true, subtree: true });
        const stopMenuFlag = watchNativeMenuFlag(syncSuppressed);
        // The sidebar slides the page (and the rail) sideways: follow it frame by frame while it moves.
        let burstUntil = 0;
        const burst = () => {
            queue();
            if (performance.now() < burstUntil) window.requestAnimationFrame(burst);
        };
        const navObserver = new MutationObserver(() => {
            burstUntil = performance.now() + 700;
            burst();
        });
        navObserver.observe(document.documentElement, { attributes: true, attributeFilter: ['data-tv-nav-open'] });
        // The player screen opening hides the native rail; it comes back when the player closes.
        const playerObserver = new MutationObserver(() => syncSuppressed());
        playerObserver.observe(document.documentElement, { attributes: true, attributeFilter: ['data-native-player-open'] });
        syncSuppressed();
        return () => {
            overlayObserver.disconnect();
            stopMenuFlag();
            navObserver.disconnect();
            playerObserver.disconnect();
            if (frame) window.cancelAnimationFrame(frame);
            settle.forEach((id) => window.clearTimeout(id));
            scroller?.removeEventListener('scroll', queue);
            window.removeEventListener('scroll', queue);
            window.removeEventListener('resize', queue);
            root?.removeEventListener('transitionend', queue, true);
            root?.removeEventListener('animationend', queue, true);
            observer?.disconnect();
            delete document.documentElement.dataset.nativeEps;
            nativeRailHide();
        };
    }, []);

    useEffect(() => {
        let handoffUntil = 0;
        let bounceTimer = 0;
        const offFocus = onNativeHomeEvent('railFocus', (data) => {
            const key = String(data.key || '');
            if (!key || !mirrorNativeEpisodeFocus(key)) return;
            actions.current.spotlight(key);
        });
        const offOpen = onNativeHomeEvent('railOpen', (data) => {
            const el = nativeEpisodeCardOf(String(data.key || ''));
            if (!el) return;
            // The page has the remote for the open (a player / menu follows).
            void nativeHomeReleaseFocus().then(() => el.click());
        });
        const offLong = onNativeHomeEvent('railLongPress', (data) => {
            const key = String(data.key || '');
            const poster = nativeEpisodeCardOf(key);
            if (!poster) return;
            window.dispatchEvent(new CustomEvent('smp-tv-poster-menu', { detail: { ratingKey: key, poster, handled: false } }));
        });
        const offActivity = onNativeHomeEvent('railActivity', () => {
            window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Unidentified', keyCode: 0, cancelable: true }));
        });
        const offHoldEnd = onNativeHomeEvent('railHoldEnd', () => {
            if (document.documentElement.dataset.nativeMenu === '1') return; // the native menu holds the keys
            void nativeHomeReleaseFocus().then(() => {
                window.dispatchEvent(new KeyboardEvent('keyup', { key: 'Enter', keyCode: 13, cancelable: true }));
            });
        });
        // Up / Down / Left at the first card: the page focuses the hidden card, then the key runs through its own navigation.
        const handoff = (data: { rowId?: string; key?: string }) => {
            const key = String(data.key || '');
            const dir = String(data.rowId || '');
            if (!mirrorNativeEpisodeFocus(key)) return;
            handoffUntil = Date.now() + 600;
            void nativeRailInjectKey(dir).then(() => {
                window.clearTimeout(bounceTimer);
                // The key found nowhere to go: the remote belongs on the rail again.
                bounceTimer = window.setTimeout(() => {
                    const active = document.activeElement as HTMLElement | null;
                    const card = active?.closest<HTMLElement>('[data-tv-details="1"] [data-tv-episode-btn="1"]');
                    if (!card) return;
                    if (document.querySelector(NATIVE_RAIL_OVERLAY)) return;
                    if (document.documentElement.getAttribute('data-tv-nav-open') === '1') return;
                    void nativeRailFocus(card.getAttribute('data-tv-key') || key);
                }, 400);
            });
        };
        const offHandoff = onNativeHomeEvent('railHandoff', handoff);
        // Up / Down: straight to the row the page would reach (Watch below, the spotlight episode from Watch, cast ...).
        const offVertical = onNativeHomeEvent('railVertical', (data) => {
            const key = String(data.key || '');
            const from = nativeEpisodeCardOf(key);
            if (!from) return; // another native view's key
            const dir = String(data.rowId || '');
            if (answerNativeVertical(from, dir, () => { void nativeRailFocus(key); })) {
                handoffUntil = Date.now() + 500;
                return;
            }
            // The WebView settles its own focus for a moment after taking the remote: run the key once it has.
            void nativeHomeReleaseFocus().then(() => window.setTimeout(() => handoff(data), 60));
        });
        // Web focus landed on a hidden episode card (Up from Watch, the sidebar closing, the page opening): native takes over.
        const onFocusIn = (event: FocusEvent): void => {
            const card = (event.target as HTMLElement | null)?.closest?.<HTMLElement>('[data-tv-details="1"] [data-tv-episode-btn="1"]');
            if (!card) return;
            if (Date.now() < handoffUntil || nativeVerticalActive()) {
                recheckTwinFocus(event.target as HTMLElement, handoffUntil, onFocusIn);
                return;
            }
            if (document.querySelector(NATIVE_RAIL_OVERLAY)) return;
            if (document.documentElement.getAttribute('data-tv-nav-open') === '1') return;
            const key = card.getAttribute('data-tv-key') || '';
            if (!key) return;
            void nativeRailFocus(key);
        };
        document.addEventListener('focusin', onFocusIn, true);
        return () => {
            document.removeEventListener('focusin', onFocusIn, true);
            window.clearTimeout(bounceTimer);
            offFocus();
            offOpen();
            offLong();
            offActivity();
            offHoldEnd();
            offHandoff();
            offVertical();
        };
    }, [actions]);
    return null;
};

/**
 * Android TV: the cast, guest-star and related rails of a movie / show page are drawn natively (NativeDetailRail).
 * The web rails stay in the page, invisible, for navigation and actions. Renders nothing itself.
 */
const DetailsNativeRails: React.FC<{
    itemKey: string;
    cast: PlayerItem['cast'];
    guests: PlayerItem['guestStars'];
    related: Array<{ identifier?: string; title: string; items: PlayerItem[] }>;
}> = ({ itemKey, cast, guests, related }) => {
    const personItems = (rows: PlayerItem['cast']): DetailRailItem[] => (rows || []).slice(0, 15).map((actor) => ({
        key: String(actor.id || actor.name),
        img: actor.thumb ? nativeAbsoluteUrl(plexImageUrl(actor.thumb, 240, 240, { quality: 60 })) : '',
        title: actor.name || '',
        sub: actor.role || '',
    }));
    const castItems = useMemo(() => personItems(cast), [cast]);
    const guestItems = useMemo(() => personItems(guests), [guests]);
    const relatedItems = useMemo(() => related.map((hub) => hub.items.map((row): DetailRailItem => ({
        key: String(row.ratingKey),
        img: nativeCardImage(row, '2/3'),
        title: row.title || '',
        sub: row.year ? String(row.year) : '',
        progress: 0,
        watched: row.watched === true,
    }))), [related]);
    return (
        <>
            {castItems.length ? <NativeDetailRail railId="cast" rowId={`cast:${itemKey}`} kind="cast" items={castItems} /> : null}
            {guestItems.length ? <NativeDetailRail railId="guests" rowId={`guests:${itemKey}`} kind="cast" items={guestItems} /> : null}
            {related.map((hub, index) => (relatedItems[index]?.length ? (
                <NativeDetailRail
                    key={`rel${index}-${hub.identifier || hub.title}`}
                    railId={`rel${index}`}
                    rowId={`rail:${hub.title}`}
                    kind="poster"
                    items={relatedItems[index]}
                />
            ) : null))}
        </>
    );
};

type NativeTextChip = { icon: React.ReactNode; label: string; accent?: boolean };

/**
 * Android TV movie page on the shared native page container (smpNativeScreens=item): Kotlin lays the whole page out from
 * what this page derived (chips, rating pills, summary, tech pills, rails) and the buttons it rendered in its action row.
 * The web page stays mounted (hidden) so every click, menu and dialog keeps running on its own buttons.
 */
let lastItemOpened: { itemKey: string; key: string } | null = null;
const chipIconKind = (node: React.ReactNode) => {
    const type = (node as { type?: unknown } | null)?.type;
    if (type === Calendar) return 'cal';
    if (type === Clock) return 'clock';
    if (type === Star) return 'star';
    if (type === CommonSenseMediaIcon) return 'csm';
    return '';
};

/** CSS colour -> #AARRGGBB ('' when transparent). */
const cssArgb = (value: string): string => {
    const m = String(value || '').match(/rgba?\(\s*([\d.]+)[ ,]+([\d.]+)[ ,]+([\d.]+)(?:[ ,/]+([\d.]+))?\s*\)/);
    if (!m) return '';
    const a = m[4] == null ? 1 : Number(m[4]);
    if (!(a > 0)) return '';
    const h = (n: number) => Math.max(0, Math.min(255, Math.round(n))).toString(16).padStart(2, '0');
    return `#${h(a * 255)}${h(Number(m[1]))}${h(Number(m[2]))}${h(Number(m[3]))}`.toUpperCase();
};

/**
 * One web row (meta chips, rating marks, technical pills) copied as it is laid out in the hidden page: every box (fill,
 * border, radius), text (size, weight, colour) and icon (drawn to a png) at its measured place, so the native page draws
 * the same thing the web does.
 */
const mirrorRow = async (row: HTMLElement | null, accent: string, extras: Array<Element | null> = []): Promise<{ h: number; w: number; kids: Array<Record<string, unknown>> } | null> => {
    if (!row) return null;
    const base = row.getBoundingClientRect();
    if (base.width < 2 || base.height < 2) return null;
    const zoom = (actNum(getComputedStyle(document.documentElement).zoom, 1) || 1) * rectZoomFix();
    const kids: Array<Record<string, unknown>> = [];
    const jobs: Array<Promise<void>> = [];
    const rel = (r: DOMRect) => ({ ix: r.left - base.left, iy: r.top - base.top, icw: r.width, ich: r.height });
    const visit = (el: Element) => {
        const cs = getComputedStyle(el);
        if (cs.display === 'none' || Number(cs.opacity) === 0) return;
        const r = el.getBoundingClientRect();
        if (r.width < 0.5 || r.height < 0.5) return;
        if (el instanceof SVGSVGElement) {
            const slot = kids.length;
            kids.push({ type: 'mpng', ...rel(r) });
            jobs.push(rasterSvg(el, cs.color, accent).then((png) => { kids[slot].ico = png; }));
            return;
        }
        let fill = cssArgb(cs.backgroundColor);
        let fillEnd = '';
        if (!fill && cs.backgroundImage.startsWith('linear-gradient(')) {
            // a left-to-right fade (the heading's rule): its first colour into the same colour at the last one's strength
            const stops = cs.backgroundImage.match(/rgba?\([^)]*\)/g) || [];
            if (stops.length >= 2) {
                fill = cssArgb(stops[0]);
                const last = cssArgb(stops[stops.length - 1]);
                // a fully clear last stop (cssArgb gives '') keeps the first colour's rgb at no strength
                if (fill) fillEnd = last || `#00${fill.slice(3)}`;
            }
        }
        const bw = actNum(cs.borderTopWidth, 0) * zoom;
        const bc = cssArgb(cs.borderTopColor);
        if (fill || (bw > 0 && bc)) {
            kids.push({ type: 'mrect', ...rel(r), fill, fillEnd, border: bw, borderColor: bc, radius: actNum(cs.borderTopLeftRadius, 0) * zoom });
        }
        // a heading's accent bar (a ::before with a vertical gradient), drawn at the start of the heading
        const pb = getComputedStyle(el, '::before');
        const pw = actNum(pb.width, 0) * zoom;
        const ph = actNum(pb.height, 0) * zoom;
        if (pb.content !== 'none' && pb.content !== 'normal' && pw > 0.5 && ph > 0.5 && pb.backgroundImage.startsWith('linear-gradient(')) {
            const stops = pb.backgroundImage.match(/rgba?\([^)]*\)/g) || [];
            const first = cssArgb(stops[0] || '');
            const last = cssArgb(stops[stops.length - 1] || '');
            if (first && stops.length >= 2) kids.push({ type: 'mrect', ix: r.left - base.left, iy: r.top - base.top + (r.height - ph) / 2, icw: pw, ich: ph, fill: first, fillEnd: last || first, vert: true, border: 0, borderColor: '', radius: pw / 2 });
        }
        for (const node of Array.from(el.childNodes)) {
            if (node.nodeType !== 3) continue;
            const text = (node.textContent || '').trim();
            if (!text) continue;
            const range = document.createRange();
            range.selectNodeContents(node);
            const tr = range.getBoundingClientRect();
            if (tr.width <= 0) continue;
            kids.push({ type: 'mtext', text: cs.textTransform === 'uppercase' ? text.replace(/\s+/g, ' ').toUpperCase() : cs.textTransform === 'capitalize' ? text.replace(/\s+/g, ' ').replace(/(^|\s)(\S)/g, (_m, sp: string, ch: string) => sp + ch.toUpperCase()) : text.replace(/\s+/g, ' '), ...rel(tr), size: actNum(cs.fontSize, 16) * zoom, weight: Math.round(actNum(cs.fontWeight, 500)), color: cssArgb(cs.color) || '#FFFFFFFF', spacing: actNum(cs.letterSpacing, 0) / Math.max(1, actNum(cs.fontSize, 16)) });
        }
        Array.from(el.children).forEach(visit);
    };
    Array.from(row.children).forEach(visit);
    extras.forEach((el) => { if (el) visit(el); });
    await Promise.all(jobs);
    return { h: base.height, w: base.width, kids: kids.filter((k) => k.type !== 'mpng' || k.ico) };
};

const DetailsNativePage: React.FC<{
    item: PlayerItem;
    /** The web page found the clear logo unusable: it shows the title as text, and so does this page. */
    logoFailed?: boolean;
    chips: NativeTextChip[];
    ratings: ReturnType<typeof toCombinedRatings> | null;
    tmdbScore: string | null;
    tvdbScore: string | null;
    premiere: string;
    summary: string;
    tech: string[];
    /** The technical pills (label and colour tone) and the audio / subtitle chips the page shows, for the native row. */
    /** The heading aside on a movie / show cast shelf ("Directed by ..."). */
    castSub?: string;
    techSpec?: { pills: Array<{ l: string; tone: string }>; audio: string; subs: string; tracks: boolean };
    /** The audio / subtitle track the chips describe (movie pages), handed to the native shadow check. */
    techTracks?: { audio: unknown; sub: unknown };
    /** What the chips derive from (media for the HDR badge, locale, date format), handed to the native shadow check. */
    /** Episode / season pages: the focused episode, show seasons and episode rows the page derived from, for the native shadow check. */
    hubFacts?: Record<string, unknown>;
    chipFacts?: { hdrMedia: unknown; mediaIndex: number; locale: string; dateFormat: string; ratingSources: unknown; showNewSeasonBadge: boolean };
    cast: PlayerItem['cast'];
    related: Array<{ identifier?: string; title: string; items: PlayerItem[] }>;
    castTitle: string;
    onOpenItem: (item: PlayerItem) => void;
    onOpenPerson: (person: { id: string; name: string; thumb?: string | null }) => void;
    /** Season / episode pages: the focused episode's title, the season tabs, the episode rail and the card to start on. */
    heading?: string;
    tabs?: Array<{ key: string; label: string; active: boolean; onOpen: () => void }>;
    episodes?: Array<{ key: string; img: string; label: string; watched: boolean; progress: number; spoiler?: boolean }>;
    initialFocus?: string;
    onSpotlight?: (key: string) => void;
    /** Trailers and other extras (movie / show pages): drawn as a rail between the cast and the related shelves. */
    extraCards?: Array<{ key: string; img: string; title: string; sub: string }>;
}> = ({ item, logoFailed, chips, ratings, tmdbScore, tvdbScore, premiere, summary, tech, techSpec, techTracks, chipFacts, hubFacts, castSub, cast, related, castTitle, onOpenItem, onOpenPerson, heading, tabs, episodes, initialFocus, onSpotlight, extraCards }) => {
    const itemKey = String(item.ratingKey);
    const brand = useNativeBrandMark(item);
    const tabsRef = useRef(tabs);
    tabsRef.current = tabs;
    const spotlightRef = useRef(onSpotlight);
    spotlightRef.current = onSpotlight;
    const setOnceRef = useRef('');
    const [actionsTick, setActionsTick] = useState(0);
    // A web dialog or menu on top of the page (file info, versions, resume ...): the native page steps aside until it closes.
    const [overlayOpen, setOverlayOpen] = useState(false);
    useEffect(() => {
        const OVERLAY = '[data-tv-select-menu="1"], [data-tv-resume-dialog="1"], [data-tv-season-watch-dialog="1"], [data-tv-still-watching-dialog="1"], [data-tv-version-dialog="1"], [data-tv-track-dialog="1"], [data-tv-settings-dialog="1"], [data-native-player-open="1"], [role="dialog"]';
        let timer = 0;
        const check = () => { window.clearTimeout(timer); timer = window.setTimeout(() => setOverlayOpen(!!document.querySelector(OVERLAY)), 60); };
        const observer = new MutationObserver(check);
        observer.observe(document.body, { childList: true, subtree: true });
        observer.observe(document.documentElement, { attributes: true, attributeFilter: ['data-native-player-open'] });
        check();
        return () => { observer.disconnect(); window.clearTimeout(timer); };
    }, []);
    const ROW = '[data-tv-details="1"] [data-tv-action-row="1"]';
    const BTN = '[data-tv-action="1"][data-tv-key]';
    // The action row's buttons change (watched, watchlist ...): read them again whenever the row does.
    useEffect(() => {
        let observer: MutationObserver | null = null;
        let timer = 0;
        const bump = () => { window.clearTimeout(timer); timer = window.setTimeout(() => setActionsTick((n) => n + 1), 120); };
        const attach = () => {
            const row = document.querySelector(ROW);
            if (!row) { timer = window.setTimeout(attach, 150); return; }
            observer = new MutationObserver(bump);
            observer.observe(row, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ['aria-label', 'class', 'data-tv-key'] });
            bump();
        };
        attach();
        return () => { observer?.disconnect(); window.clearTimeout(timer); };
    }, [itemKey]);
    const content = useMemo(() => {
        const logo = item.logo && !logoFailed ? nativeAbsoluteUrl(plexLogoUrl(item.logo)) : '';
        const pills: Array<{ k: string; s: string }> = [];
        const rtCritics = Number(ratings?.rt?.criticsScore);
        const rtAudience = Number(ratings?.rt?.audienceScore);
        if (Number.isFinite(rtCritics)) pills.push({ k: 'rt', s: `${rtCritics}%`, f: ratings?.rt?.criticsRating !== 'Rotten' } as { k: string; s: string });
        if (Number.isFinite(rtAudience)) pills.push({ k: 'rta', s: `${rtAudience}%`, f: ratings?.rt?.audienceRating !== 'Spilled' } as { k: string; s: string });
        const imdb = ratings?.imdb?.criticsScore;
        if (imdb != null && String(imdb) !== '') pills.push({ k: 'imdb', s: typeof imdb === 'number' ? (Number.isInteger(imdb) ? String(imdb) : imdb.toFixed(1)) : String(imdb) });
        if (tmdbScore) pills.push({ k: 'tmdb', s: tmdbScore });
        if (tvdbScore) pills.push({ k: 'tvdb', s: tvdbScore });
        const person = (rows: PlayerItem['cast']) => (rows || []).slice(0, 15).map((actor) => ({
            key: String(actor.id || actor.name),
            img: actor.thumb ? nativeAbsoluteUrl(plexImageUrl(actor.thumb, 240, 240, { quality: 60 })) : '',
            title: actor.name || '',
            sub: actor.role || '',
        }));
        const rails: Array<Record<string, unknown>> = [];
        const castCards = person(cast);
        // a show's seasons come first, then its cast, then the other shelves
        const afterCast = (hub: (typeof related)[number]) => hub.identifier !== 'seasons';
        const addHub = (hub: (typeof related)[number]) => {
            if (!hub.items.length) return;
            rails.push({
                title: hub.title,
                seasons: hub.identifier === 'seasons',
                kind: 'poster',
                cards: hub.items.map((row) => ({ key: String(row.ratingKey), img: nativeCardImage(row, '2/3'), title: row.title || '', sub: row.year ? String(row.year) : '', watched: row.watched === true })),
            });
        };
        related.filter((hub) => !afterCast(hub)).forEach(addHub);
        if (castCards.length) rails.push({ title: castTitle, kind: 'cast', cards: castCards });
        if (extraCards?.length) rails.push({ title: 'Extras', kind: 'extra', cards: extraCards });
        related.filter(afterCast).forEach(addHub);
        return {
            accent: getComputedStyle(document.documentElement).getPropertyValue('--tv-accent').trim() || '247 198 0',
            backdrop: nativeAbsoluteUrl(plexBackdropUrl(item.art || item.thumb) || ''),
            logo,
            title: item.title || '',
            premiere,
            tagline: String(item.tagline || ''),
            chips: chips.map((chip) => ({ l: chip.label, i: chipIconKind(chip.icon), a: chip.accent === true })),
            season: item.type === 'season',
            svc: { url: brand.svc, data: brand.svcData, color: brand.svcColor },
            pills,
            summary,
            tech,
            techSpec,
            castSub: castSub || '',
            rails,
            heading: heading || '',
            tabs: (tabs || []).map((tab) => ({ key: tab.key, label: tab.label, active: tab.active })),
            episodes: episodes || [],
        };
    }, [item, chips, ratings, tmdbScore, tvdbScore, premiere, summary, tech, JSON.stringify(techSpec || null), castSub, cast, related, castTitle, heading, tabs, episodes, extraCards, logoFailed, brand.svc, brand.svcData, brand.svcColor]);
    useEffect(() => {
        let cancelled = false;
        if (overlayOpen) {
            void nativePageHide();
            const root = document.querySelector<HTMLElement>('[data-tv-details="1"]');
            if (root) root.style.visibility = '';
            return undefined;
        }
        const buttons = Array.from(document.querySelectorAll<HTMLElement>(`${ROW} ${BTN}`)).filter((el) => el.offsetParent !== null || el.getClientRects().length > 0);
        const rowEl = document.querySelector<HTMLElement>(ROW);
        const rowRect = rowEl?.getBoundingClientRect();
        const rootEl = document.documentElement;
        const accentRgb = actRgb(getComputedStyle(rootEl).getPropertyValue('--color-plex'));
        const zoom = (actNum(getComputedStyle(rootEl).zoom, 1) || 1) * rectZoomFix();
        const measure = async (el: HTMLElement): Promise<Record<string, unknown>> => {
            const r = el.getBoundingClientRect();
            const primary = el.hasAttribute('data-tv-play');
            const out: Record<string, unknown> = {
                key: el.getAttribute('data-tv-key') || '',
                primary,
                w: r.width,
                h: r.height,
                bw: actNum(getComputedStyle(el).borderTopWidth, 1) * zoom,
                left: r.left,
            };
            const svg = el.querySelector<SVGSVGElement>('svg');
            if (svg) {
                const sr = svg.getBoundingClientRect();
                // a Lucide glyph or the resume ring is drawn natively as vector paths (NativeActionIcons); anything else stays a raster
                const lucide = /(?:^|\s)lucide-([a-z0-9-]+)/.exec(svg.getAttribute('class') || '');
                const ringDash = svg.querySelectorAll('circle').length === 2 ? parseFloat((svg.querySelectorAll('circle')[1].getAttribute('stroke-dasharray') || '').split(' ')[0]) : NaN;
                const vec = lucide ? lucide[1] : Number.isFinite(ringDash) ? 'ring' : '';
                const geo = { x: sr.left - r.left, y: sr.top - r.top, w: sr.width, h: sr.height };
                if (vec) out.icon = { ...geo, v: vec, frac: Number.isFinite(ringDash) ? ringDash / 50.27 : 0 };
                else {
                    const [n, f] = await Promise.all([rasterSvg(svg, primary ? 'rgb(17,17,17)' : 'rgb(255,255,255)', accentRgb), rasterSvg(svg, primary ? 'rgb(17,17,17)' : 'rgb(11,11,13)', accentRgb)]);
                    out.icon = { ...geo, n, f };
                }
            }
            const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
            for (let node = walker.nextNode(); node; node = walker.nextNode()) {
                const text = (node.textContent || '').trim();
                const parent = node.parentElement;
                if (!text || !parent) continue;
                const cs = getComputedStyle(parent);
                if (cs.display === 'none') continue;
                const range = document.createRange();
                range.selectNodeContents(node);
                const tr = range.getBoundingClientRect();
                if (tr.width <= 0) continue;
                out.label = { t: text.replace(/\s+/g, ' '), x: tr.left - r.left, size: actNum(cs.fontSize, 16) * zoom, weight: Math.round(actNum(cs.fontWeight, 500)) };
                break;
            }
            return out;
        };
        void rowRect;
        const opened = lastItemOpened && lastItemOpened.itemKey === itemKey ? lastItemOpened.key : '';
        // The first draw of a page starts on its card (the episode in focus); later refreshes keep wherever the remote is.
        // (an episode page waits for its rail before starting on the episode).
        const ready = !initialFocus || !!episodes?.some((e) => `ep~${e.key}` === initialFocus);
        const first = setOnceRef.current !== itemKey && ready;
        const focusKey = opened || (first ? initialFocus || '' : '');
        // (marked as drawn only once it is sent: a redraw that cancels this one must still start on the card)
        const details = document.querySelector<HTMLElement>('[data-tv-details="1"]');
        const chipRow = details?.querySelector<HTMLElement>('.player-meta-chip')?.parentElement || null;
        const ratingRow = details?.querySelector<HTMLElement>('.player-rating-mark')?.closest<HTMLElement>('span.inline-flex')?.parentElement || null;
        const techRow = details?.querySelector<HTMLElement>('.media-details-episode-tech') || null;
        const castHeadRow = Array.from(details?.querySelectorAll<HTMLElement>('h3') || []).find((h) => (h.textContent || '').trim() === castTitle)?.parentElement || null;
        const extrasSection = details?.querySelector<HTMLElement>('[data-tv-row-id^="extras:"]') || null;
        const movieOrShow = item.type === 'movie' || item.type === 'show';
        // related shelves are laid out natively (stage 4b): nothing is measured from the hidden page for them any more
        const hubEls: Array<{ title: string; row: HTMLElement | null; sec: Element | null; card: HTMLElement | null }> = [];
        void Promise.all([Promise.resolve(chipRow && null), Promise.resolve(ratingRow && null), mirrorRow(techRow, accentRgb), mirrorRow(movieOrShow ? castHeadRow : null, accentRgb, [castHeadRow?.closest('section')?.querySelector('.player-rail-arrows') || null]), mirrorRow(movieOrShow ? extrasSection?.querySelector('h3')?.parentElement || null : null, accentRgb, [extrasSection?.querySelector('.player-rail-arrows') || null]), ...hubEls.map((e) => mirrorRow(e.row, accentRgb, [e.sec?.querySelector('.player-rail-arrows') || null])), ...buttons.filter((el) => el.getAttribute('data-tv-key')).map(measure)]).then(([chipsM, ratingsM, techM, castHeadM, extrasHeadM, ...rest]) => {
            if (cancelled) return null;
            const hubHeads = rest.slice(0, hubEls.length) as Array<unknown>;
            const measured = rest.slice(hubEls.length) as Array<Record<string, unknown>>;
            const hubGeo = hubEls.map((e, i) => {
                const hr = e.row?.getBoundingClientRect();
                const cr = e.card?.getBoundingClientRect();
                const sr = e.sec?.getBoundingClientRect();
                return hr && cr && hubHeads[i] ? { title: e.title, head: hubHeads[i], headTop: hr.top, secTop: sr ? sr.top : hr.top, cardTop: cr.top, cardLeft: cr.left } : null;
            }).filter(Boolean);
            const mirror = { chips: chipsM, ratings: ratingsM, tech: techM };
            const sorted = measured.sort((a, b) => Number(a.left) - Number(b.left));
            const actions = sorted.map((m) => m);
            const gap = sorted.length > 1 ? Number(sorted[1].left) - Number(sorted[0].left) - Number(sorted[0].w) : 6;
            // Page model stage 4a shadow: the facts the page derived its plain extras from, for Kotlin to derive and compare (movie / show pages).
            const itemShadow = hubFacts && heading != null ? { hub: hubFacts, key: (() => { try { return localStorage.getItem('smpOwnItemShadow') === '1' ? String(item.ratingKey) : ''; } catch { return ''; } })(), serverId: (item as { serverId?: string }).serverId || '', locale: chipFacts?.locale || 'en', dateFormat: chipFacts?.dateFormat || 'long', ratingSources: chipFacts?.ratingSources || null } : (item.type === 'movie' || item.type === 'show') && !heading ? {
                // Kotlin's own load of this title for a second shadow check (extra server requests, so opt-in: smpOwnItemShadow=1)
                key: (() => { try { return localStorage.getItem('smpOwnItemShadow') === '1' || localStorage.getItem('smpOwnItemPage') === '1' ? String(item.ratingKey) : ''; } catch { return ''; } })(),
                // the native page draws Kotlin's own extras once they are ready (smpOwnItemPage=1)
                adopt: (() => { try { return localStorage.getItem('smpOwnItemPage') === '1'; } catch { return false; } })(), serverId: (item as { serverId?: string }).serverId || '',
                item: { art: item.art || '', thumb: item.thumb || '', logo: logoFailed ? '' : (item.logo || ''), title: item.title || '', tagline: item.tagline || '', summary: item.summary || '', directors: item.directors || [], guestStars: (item.guestStars || []).map((g) => ({ name: g.name })), cast: item.cast || [] },
                related: related.map((hub) => ({ identifier: hub.identifier || '', title: hub.title, items: hub.items.map((row) => ({ ratingKey: row.ratingKey, title: row.title || '', year: row.year, watched: row.watched === true, thumb: row.thumb || '', type: row.type || '', heroCard: row.heroCard === true })) })),
                // what the page reads from the device to pick artwork sizes
                device: (() => {
                    const nav = navigator as Navigator & { deviceMemory?: number };
                    const ds = document.documentElement?.dataset;
                    const drawn = Math.max(window.screen?.width || 0, window.innerWidth || 0) * (window.devicePixelRatio || 1);
                    return { tv: ds?.tv === '1', phone: ds?.phone === '1', lite: ds?.liteBillboardArt === '1', drawn, memory: Number(nav.deviceMemory || 0), weak: /; AFT[A-Z0-9]+[ ;)]|Fire ?TV|AmazonWebAppPlatform/.test(nav.userAgent || '') || (Number(nav.deviceMemory || 0) > 0 && Number(nav.deviceMemory || 0) <= 1) };
                })(),
                castTitle,
                // the page's localised line with the names put back as {names}, so Kotlin re-picks the names itself
                directedBy: (castSub || '').replace((item.directors || []).filter(Boolean).slice(0, 2).join(', '), '{names}'),
                chips: {
                    item: { type: item.type, contentRating: item.contentRating || '', originallyAvailableAt: item.originallyAvailableAt ?? null, year: item.year ?? null, durationMs: item.durationMs ?? null, leafCount: item.leafCount ?? null, viewedLeafCount: item.viewedLeafCount ?? null, audienceRating: item.audienceRating ?? null, commonSenseMedia: item.commonSenseMedia?.ageLabel ? { ageLabel: item.commonSenseMedia.ageLabel } : null },
                    hdrMedia: (chipFacts?.hdrMedia as Array<{ parts?: Array<{ fileName?: string; video?: Record<string, unknown> }> }> | undefined || []).map((m) => ({ parts: (m.parts || []).map((part) => ({ fileName: part.fileName || '', video: part.video ? { displayTitle: part.video.displayTitle, videoDynamicRange: part.video.videoDynamicRange, videoDynamicRangeType: part.video.videoDynamicRangeType, colorTrc: part.video.colorTrc, colorPrimaries: part.video.colorPrimaries, DOVIPresent: part.video.DOVIPresent, DOVIProfile: part.video.DOVIProfile } : null })) })),
                    mediaIndex: chipFacts?.mediaIndex || 0,
                    ratings: item.ratings || null,
                    showNewSeasonBadge: chipFacts?.showNewSeasonBadge === true,
                    dayLocale: (() => { try { return new Intl.DateTimeFormat().resolvedOptions().locale; } catch { return 'en'; } })(),
                    ratingSources: chipFacts?.ratingSources || null,
                    locale: chipFacts?.locale || 'en',
                    dateFormat: chipFacts?.dateFormat || 'long',
                },
                tech: item.type === 'movie' && techSpec ? {
                    item: { versions: (item.versions || []).slice(0, 1), mediaInfo: (item.mediaInfo || []).slice(0, 1).map((m) => ({ height: m.height, videoResolution: m.videoResolution, scanType: m.scanType, videoCodec: m.videoCodec, audioCodec: m.audioCodec })) },
                    audio: techTracks?.audio || null,
                    sub: techTracks?.sub || null,
                } : undefined,
            } : undefined;
            return loadKotlinItemPage({ ...content, itemShadow, actionRowKotlin: (() => { try { return localStorage.getItem('smpActionRowKotlin') !== '0'; } catch { return true; } })(), actionsInput: shadowActionsInput, playShadow: shadowPlayInput, hubGeo, mirror, castHeading: castHeadM, extrasHeading: extrasHeadM, actions, actionGap: Math.max(0, gap), focusKey, keep: setOnceRef.current === itemKey && !first && !opened });
        }).then((json) => {
            if (cancelled || !json) return;
            nativePageSet(json);
            if (first) setOnceRef.current = itemKey;
            if (lastItemOpened && lastItemOpened.itemKey === itemKey) lastItemOpened = null;
            const root = document.querySelector<HTMLElement>('[data-tv-details="1"]');
            if (root) root.style.visibility = 'hidden';
        });
        return () => { cancelled = true; };
    }, [content, actionsTick, itemKey, overlayOpen, initialFocus, castTitle]);
    useEffect(() => () => {
        void nativePageHide();
        const root = document.querySelector<HTMLElement>('[data-tv-details="1"]');
        if (root) root.style.visibility = '';
    }, []);
    useEffect(() => {
        const mine = (data: { key?: string }) => { const k = String(data.key || ''); return k.startsWith('page~') ? k.slice(5) : ''; };
        const offOpen = onNativeHomeEvent('railOpen', (data) => {
            const key = mine(data);
            if (!key) return;
            if (key.startsWith('act~')) {
                const id = key.slice(4);
                const button = Array.from(document.querySelectorAll<HTMLElement>(`${ROW} ${BTN}`)).find((el) => el.getAttribute('data-tv-key') === id);
                button?.click();
                return;
            }
            if (key.startsWith('tab~')) {
                const tab = (tabsRef.current || []).find((entry) => entry.key === key.slice(4));
                if (tab) { lastItemOpened = { itemKey, key }; tab.onOpen(); }
                return;
            }
            if (key.startsWith('ep~')) {
                const card = nativeEpisodeCardOf(key.slice(3));
                if (card) { lastItemOpened = { itemKey, key }; card.click(); }
                return;
            }
            if (key.startsWith('rel~')) {
                const ratingKey = key.slice(4);
                for (const hub of related) {
                    const match = hub.items.find((row) => String(row.ratingKey) === ratingKey);
                    if (match) { lastItemOpened = { itemKey, key }; onOpenItem(match); return; }
                }
                return;
            }
            if (key.startsWith('ext~')) {
                const id = key.slice(4);
                const btn = Array.from(document.querySelectorAll<HTMLElement>('[data-tv-extra-btn="1"]')).find((el) => el.getAttribute('data-tv-key') === id);
                if (btn) { lastItemOpened = { itemKey, key }; btn.click(); }
                return;
            }
            if (key.startsWith('cast~')) {
                const id = key.slice(5);
                const actor = (cast || []).find((row) => String(row.id || row.name) === id);
                if (actor) { lastItemOpened = { itemKey, key }; onOpenPerson({ id: String(actor.id || ''), name: actor.name || '', thumb: actor.thumb }); }
            }
        });
        const offFocus = onNativeHomeEvent('railFocus', (data) => {
            const key = mine(data);
            if (key.startsWith('ep~')) spotlightRef.current?.(key.slice(3));
        });
        const offHandoff = onNativeHomeEvent('railHandoff', (data) => {
            if (!mine(data) || String(data.rowId || '') !== 'left') return;
            void nativeHomeReleaseFocus().then(() => window.setTimeout(() => {
                const init = { key: 'ArrowLeft', code: 'ArrowLeft', keyCode: 37, which: 37, bubbles: true, cancelable: true };
                (document.activeElement || document.body).dispatchEvent(new KeyboardEvent('keydown', init));
            }, 60));
        });
        return () => { offOpen(); offFocus(); offHandoff(); };
    }, [related, cast, itemKey, onOpenItem, onOpenPerson]);
    return null;
};


/**
 * Android TV movie / show page: the identity (service mark + clear logo), meta chips + rating pills and the synopsis are
 * drawn natively (NativeDetailsText); the web blocks stay in the layout, hidden. Renders nothing itself.
 */
const DetailsNativeText: React.FC<{
    item: PlayerItem;
    chips: NativeTextChip[];
    ratings: ReturnType<typeof toCombinedRatings> | null;
    tmdbScore: string | null;
    tvdbScore: string | null;
    premiere: string;
    summary: string;
    /** Episode / season page: the episode's title line + no service mark / tagline. */
    heading?: string;
}> = ({ item, chips, ratings, tmdbScore, tvdbScore, premiere, summary, heading }) => {
    const brand = useNativeBrandMark(item);
    const logo = item.logo ? plexLogoUrl(item.logo) : '';
    const iconKind = (node: React.ReactNode) => {
        const type = (node as { type?: unknown } | null)?.type;
        if (type === Calendar) return 'cal';
        if (type === Clock) return 'clock';
        if (type === Star) return 'star';
        if (type === CommonSenseMediaIcon) return 'csm';
        return '';
    };
    const pills: Array<{ k: string; s: string; f?: boolean }> = [];
    const rtCritics = Number(ratings?.rt?.criticsScore);
    const rtAudience = Number(ratings?.rt?.audienceScore);
    if (Number.isFinite(rtCritics)) pills.push({ k: 'rt', s: `${rtCritics}%`, f: ratings?.rt?.criticsRating !== 'Rotten' });
    if (Number.isFinite(rtAudience)) pills.push({ k: 'rta', s: `${rtAudience}%`, f: ratings?.rt?.audienceRating !== 'Spilled' });
    const imdb = ratings?.imdb?.criticsScore;
    if (imdb != null && String(imdb) !== '') {
        pills.push({ k: 'imdb', s: typeof imdb === 'number' ? (Number.isInteger(imdb) ? String(imdb) : imdb.toFixed(1)) : String(imdb) });
    }
    if (tmdbScore) pills.push({ k: 'tmdb', s: tmdbScore });
    if (tvdbScore) pills.push({ k: 'tvdb', s: tvdbScore });
    const episodePage = heading != null;
    const content: NativeDetailsTextContent = {
        identity: episodePage ? null : { logo, title: item.title || '', ...brand },
        heading: episodePage && heading ? { text: heading, ep: true } : null,
        meta: {
            premiere,
            tagline: episodePage ? '' : String(item.tagline || ''),
            chips: chips.map((chip) => ({ l: chip.label, i: iconKind(chip.icon), a: chip.accent === true })),
            pills,
        },
        synopsis: summary ? { text: summary, ep: episodePage } : null,
    };
    return <NativeDetailsTextBridge content={content} />;
};

/** Same 16:9 still size as TV episode cards (titles are hidden on TV). */
const TvEpisodeRailSkeleton: React.FC<{ label: string }> = ({ label }) => (
    <section
        className="media-details-episodes mt-6 player-tv-home-skel"
        aria-busy="true"
        aria-live="polite"
        aria-label={label}
    >
        <span className="sr-only">{label}</span>
        <div className="media-details-episodes-stage">
            <div className="media-details-episodes-rail">
                <Carousel posterRow flush>
                    {Array.from({ length: TV_EPISODE_SKELETON_COUNT }, (_, index) => (
                        <div
                            key={`tv-ep-skel-${index}`}
                            className="media-details-episode-card group w-[17rem] shrink-0 snap-start sm:w-[20rem]"
                            aria-hidden="true"
                        >
                            <div className="player-poster-frame relative overflow-hidden rounded-[12px] border border-white/10 bg-black/30">
                                <div className="skeleton-base aspect-video w-full" />
                            </div>
                        </div>
                    ))}
                </Carousel>
            </div>
        </div>
    </section>
);

const DetailsHeroSkeleton: React.FC<{ label: string }> = ({ label }) => (
    <div className="animate-fade-in" aria-busy="true" aria-live="polite">
        <span className="sr-only">{label}</span>
        <div className="flex flex-col md:flex-row gap-5 md:gap-6 lg:gap-10" aria-hidden="true">
            <div className="player-poster-frame aspect-[2/3] w-[50%] max-w-[14.4rem] sm:max-w-[16.8rem] md:w-[19.2rem] lg:w-[21.6rem] flex-shrink-0 overflow-hidden rounded-[12px] border border-white/10 bg-white/5 animate-pulse" />
            <div className="flex-1 min-w-0 flex flex-col gap-4 justify-end pb-2">
                <div className="h-3 w-20 rounded bg-white/10 animate-pulse" />
                <div className="h-10 w-2/3 max-w-md rounded-lg bg-white/10 animate-pulse" />
                <div className="h-4 w-24 rounded bg-white/10 animate-pulse" />
                <div className="space-y-2 max-w-xl">
                    <div className="h-4 w-full rounded bg-white/10 animate-pulse" />
                    <div className="h-4 w-5/6 rounded bg-white/10 animate-pulse" />
                    <div className="h-4 w-2/3 rounded bg-white/10 animate-pulse" />
                </div>
                <div className="flex gap-2 mt-1">
                    <div className="h-11 w-28 rounded-xl bg-white/10 animate-pulse" />
                    <div className="h-11 w-11 rounded-xl bg-white/10 animate-pulse" />
                    <div className="h-11 w-11 rounded-xl bg-white/10 animate-pulse" />
                </div>
            </div>
        </div>
    </div>
);

/** Settings → Ratings shown: a switched-off source simply has no score to draw. */
const toCombinedRatings = (
    ratings: PlayerRatings | null | undefined,
    sources: PlayerRatingSources,
): CombinedRatings | null => {
    if (!ratings) return null;
    const critics = sources.rtCritics ? ratings.rottenTomatoes : null;
    const audience = sources.rtAudience ? ratings.popcorn : null;
    return {
        rt: (critics || audience) ? {
            criticsScore: critics?.percent ?? undefined,
            audienceScore: audience?.percent ?? undefined,
            criticsRating: critics?.fresh === false ? 'Rotten' : 'Fresh',
            audienceRating: audience?.fresh === false ? 'Spilled' : 'Upright',
        } : undefined,
        imdb: sources.imdb && ratings.imdb ? {
            criticsScore: ratings.imdb.value > 10 ? ratings.imdb.value / 10 : ratings.imdb.value,
            url: ratings.imdb.url,
        } : undefined,
    };
};

const EPISODE_SWIPE_MIN_DX = 56;
const isCoarseMobileViewport = () => {
    if (typeof window === 'undefined') return false;
    try {
        if (document.documentElement?.dataset?.phone === '1') return true;
    } catch {
        /* ignore */
    }
    return window.matchMedia('(max-width: 767px)').matches;
};

const touchTargetBlocksEpisodeSwipe = (target: EventTarget | null) => {
    if (!(target instanceof Element)) return false;
    return Boolean(target.closest(
        'button, a, input, textarea, select, [role="slider"], [data-no-episode-swipe="1"]',
    ));
};

/** Shadow mode (page model stage 1): written during render by the details page, read when the native page is built. */
let shadowActionsInput: Record<string, unknown> | null = null;
let shadowPlayInput: Record<string, unknown> | null = null;

export const MediaPlayerDetails: React.FC<Props> = ({
    ratingKey,
    serverId = '',
    onBack,
    onOpenItem,
    onOpenPerson,
    onOpenStudio,
    onPlay,
    onPlayNext,
    onWatchTogether,
    onToast,
    isAdmin = false,
    playlistsEnabled = true,
    playing = false,
    playbackActive = false,
}) => {
    const { t, locale } = useDiscoverI18n();
    useEffect(() => {
        pausePlayerBackgroundLoads();
        return () => resumePlayerBackgroundLoads();
    }, []);
    const [settings] = usePlayerSettings();
    const [gridSize] = useDiscoverGridSize();
    const [item, setItem] = useState<PlayerItem | null>(() => {
        const cached = readPlayerItemCache(ratingKey, serverId);
        return cached?.item ? withWatchedProgress(cached.item, cached.children || []) : null;
    });
    const [children, setChildren] = useState<PlayerItem[]>(() => (
        (readPlayerItemCache(ratingKey, serverId)?.children || []).map((row) => applyRememberedProgress(row))
    ));
    const [extras, setExtras] = useState<PlayerItem[]>(() => readPlayerItemCache(ratingKey, serverId)?.extras || []);
    const [related, setRelated] = useState<PlayerLibraryHub[]>(() => readPlayerItemCache(ratingKey, serverId)?.related || []);
    const [onDeck, setOnDeck] = useState<PlayerItem | null>(() => readPlayerItemCache(ratingKey, serverId)?.onDeck ?? null);
    const [phoneSeasonEpisodes, setPhoneSeasonEpisodes] = useState<PlayerItem[] | null>(null);
    // Phone, Plex-style: the bar over the art turns solid once the page scrolls.
    const [phoneBarSolid, setPhoneBarSolid] = useState(false);
    const [phoneSeasonList, setPhoneSeasonList] = useState<PlayerItem[]>([]);
    const [phoneSiblings, setPhoneSiblings] = useState<PlayerItem[]>([]);
    const [phonePicker, setPhonePicker] = useState<'season' | 'episode' | null>(null);
    const phoneSeasonCache = useRef(new Map<string, PlayerItem[]>());
    const [neighbors, setNeighbors] = useState<{ previous: PlayerItem | null; next: PlayerItem | null }>({ previous: null, next: null });
    const [nowPlayingTrackKey, setNowPlayingTrackKey] = useState<string | null>(null);
    const [showSeasons, setShowSeasons] = useState<PlayerItem[]>([]);
    const [seasonEpisodes, setSeasonEpisodes] = useState<PlayerItem[]>(() => (
        seedTvSeasonEpisodes(readPlayerItemCache(ratingKey, serverId)?.item, serverId)
    ));
    const [seasonEpisodesReady, setSeasonEpisodesReady] = useState(() => (
        seedTvSeasonEpisodes(readPlayerItemCache(ratingKey, serverId)?.item, serverId).length > 0
    ));
    const [spotlightKey, setSpotlightKey] = useState('');
    const episodeCardActions = useRef<EpisodeCardActions>({ spotlight: () => undefined, play: () => undefined });
    const [spotlightDetail, setSpotlightDetail] = useState<PlayerItem | null>(null);
    const openingSeasonRef = useRef('');
    /** The season tab just picked: highlighted at once while its episode loads (the page then switches to it). */
    const [pendingSeasonKey, setPendingSeasonKey] = useState('');
    // The page moved on (the picked season's episode opened, or another title): the live item says which is active.
    useEffect(() => {
        setPendingSeasonKey('');
    }, [ratingKey]);
    const episodeDetailCache = useRef(new Map<string, PlayerItem>());
    const [loading, setLoading] = useState(() => !readPlayerItemCache(ratingKey, serverId)?.item);
    const [error, setError] = useState<string | null>(null);
    const fallbackOpenRef = useRef<{ ratingKey: string; type: string; title: string } | null>(null);
    const [reloadToken, setReloadToken] = useState(0);
    const [posterFailed, setPosterFailed] = useState(false);
    const [phonePosterFailed, setPhonePosterFailed] = useState(false);
    const [backdropFailed, setBackdropFailed] = useState(false);
    const [posterReady, setPosterReady] = useState(false);
    const [backdropReady, setBackdropReady] = useState(false);
    const [hubArtFront, setHubArtFront] = useState('');
    const [hubArtBack, setHubArtBack] = useState('');
    const [hubArtFrontOn, setHubArtFrontOn] = useState(true);
    const hubArtCurrentRef = useRef('');
    const hubArtPendingRef = useRef('');
    const hubArtFrontOnRef = useRef(true);
    const [logoFailed, setLogoFailed] = useState(false);
    const [logoReady, setLogoReady] = useState(false);
    const [mediaIndex, setMediaIndex] = useState(0);
    const [audioStreamId, setAudioStreamId] = useState('');
    const [subtitleStreamId, setSubtitleStreamId] = useState('');
    const [playlists, setPlaylists] = useState<PlayerItem[]>([]);
    const [playlistOpen, setPlaylistOpen] = useState(false);
    const [newPlaylistName, setNewPlaylistName] = useState('');
    const [playlistMessage, setPlaylistMessage] = useState('');
    const [versionPickerOpen, setVersionPickerOpen] = useState(false);
    const [fileInfoOpen, setFileInfoOpen] = useState(false);
    const [seasonWatchOpen, setSeasonWatchOpen] = useState(false);
    const [seasonWatchBusy, setSeasonWatchBusy] = useState(false);
    const episodeSwipeRef = useRef<{ x: number; y: number } | null>(null);
    const seasonEntryFocusKey = useRef('');
    const spotlightFocusTimerRef = useRef(0);
    const heldMenuRef = useRef<PlayerItemMenuHandle | null>(null);
    const [heldMenuItem, setHeldMenuItem] = useState<PlayerItem | null>(null);
    const [heldMenuToken, setHeldMenuToken] = useState(0);
    const neighborsRef = useRef(neighbors);
    neighborsRef.current = neighbors;
    const isTvShell = typeof document !== 'undefined' && (
        document.documentElement?.dataset?.tv === '1'
        || window.__PLEX_CLIENT__?.isTv === true
    );
    // Opened from TV Home: the billboard art (and colour) already on screen for this title.
    // Same picture, so keep it instead of fetching Plex's other URL for it.
    const homeHandoff = useMemo(
        () => (isTvShell ? billboardBackdropFor(item?.ratingKey, item?.serverId || serverId) : null),
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [isTvShell, item?.ratingKey, item?.serverId, serverId],
    );
    const handoffSurface = isTvShell && settings.detailsArtworkTint ? homeHandoff?.surface || null : null;
    const phoneUi = !isTvShell && isPhoneDetailsUi();
    // Native draws this page from data when it has this screen's geometry: start without art so the hidden web page never loads it.
    const webless = useWeblessState(phoneUi && settings.nativePhoneUi && isNativePhoneHomeSupported() && nativeDataEnabled() && hasNativeProfile());
    // Native phone title page (beta): movies for now; the web page below keeps running and feeds it.
    const nativeTitleType = item?.type === 'movie' || item?.type === 'show' || item?.type === 'episode' || item?.type === 'season';
    const nativeTitleOn = phoneUi && settings.nativePhoneUi && isNativePhoneHomeSupported();
    useNativePhoneDetails(nativeTitleOn && nativeTitleType, item?.ratingKey, nativeTitleOn && !item);
    // The page started without art on the promise of a native page; if this item is not one native draws, give the art back.
    useEffect(() => {
        if (item && !(phoneUi && settings.nativePhoneUi && isNativePhoneHomeSupported() && (item.type === 'movie' || item.type === 'show' || item.type === 'episode' || item.type === 'season'))) setWebless(false);
    }, [item?.type, phoneUi, settings.nativePhoneUi]); // eslint-disable-line react-hooks/exhaustive-deps
    // Native taps call this page's handlers directly. Cleared each render, re-registered below once they exist.
    setNativeDetailActions(null);
    useEffect(() => () => setNativeDetailActions(null), []);
    const openItemRef = useRef(onOpenItem);
    openItemRef.current = onOpenItem;
    const episodeTypeRef = useRef(false);
    episodeTypeRef.current = item?.type === 'episode' && !playing && !playbackActive;
    useEffect(() => {
        const onSwipe = (e: Event) => {
            if (!episodeTypeRef.current) return;
            const dir = (e as CustomEvent<string>).detail;
            const target = dir === 'next' ? neighborsRef.current.next : neighborsRef.current.previous;
            if (target?.ratingKey) openItemRef.current(target);
        };
        window.addEventListener('sp-episode-swipe', onSwipe);
        return () => window.removeEventListener('sp-episode-swipe', onSwipe);
    }, []);

    useEffect(() => {
        const onNowPlaying = (event: Event) => {
            const detail = (event as CustomEvent<MusicNowPlayingDetail>).detail || null;
            const key = detail?.item?.ratingKey ? String(detail.item.ratingKey) : null;
            setNowPlayingTrackKey(key);
        };
        window.addEventListener(MUSIC_NOW_PLAYING_EVENT, onNowPlaying);
        return () => window.removeEventListener(MUSIC_NOW_PLAYING_EVENT, onNowPlaying);
    }, []);

    // Artist pages: the ten most popular tracks, listed under the description above the albums (as Plex does).
    const [popularTracks, setPopularTracks] = useState<PlayerItem[]>([]);
    const isArtistPage = item?.type === 'artist';
    useEffect(() => {
        setPopularTracks([]);
        if (!isArtistPage) return undefined;
        let cancelled = false;
        void fetchArtistPopularTracks(ratingKey, serverId)
            .then((rows) => { if (!cancelled) setPopularTracks(rows); })
            .catch(() => { /* list stays hidden */ });
        return () => { cancelled = true; };
    }, [isArtistPage, ratingKey, serverId]);
    const [artistFacts, setArtistFacts] = useState<ArtistFacts>({});
    useEffect(() => {
        setArtistFacts({});
        if (!isArtistPage) return undefined;
        let cancelled = false;
        void fetchArtistFacts(ratingKey, serverId)
            .then((facts) => { if (!cancelled) setArtistFacts(facts || {}); })
            .catch(() => { /* nothing extra shown */ });
        return () => { cancelled = true; };
    }, [isArtistPage, ratingKey, serverId]);

    const paintWatched = (watched: boolean, season: boolean) => {
        setItem((prev) => {
            if (!prev) return prev;
            const leaves = Number(prev.leafCount || 0);
            return {
                ...prev,
                watched,
                viewOffsetMs: watched ? 0 : prev.viewOffsetMs,
                viewedLeafCount: (season || prev.type === 'show')
                    ? (watched ? (leaves || Number(prev.viewedLeafCount || 0)) : 0)
                    : prev.viewedLeafCount,
            };
        });
        if (!season) return;
        setChildren((rows) => rows.map((row) => (
            row.type === 'episode' ? { ...row, watched, viewOffsetMs: 0 } : row
        )));
    };

    const confirmSeasonWatched = async () => {
        if (!item || seasonWatchBusy) return;
        if (kotlinWrites) { setSeasonWatchOpen(false); void kotlinWriteEvent({ type: 'seasonConfirmed' }); return; }
        setSeasonWatchBusy(true);
        try {
            await setSeasonEpisodesWatched(item.ratingKey, true, item.serverId);
            paintWatched(true, true);
            setSeasonWatchOpen(false);
        } catch {
            onToast?.(t('mediaPlayerPage.actionError'), 'error');
        } finally {
            setSeasonWatchBusy(false);
        }
    };

    // Page model stage 2 (flag smpNativeScreens=pagewrites, TV only): the reducer for watched / watchlist / rating lives in Kotlin
    // (ItemWrites.kt). It returns the new state and the effects; this page applies the state to its own copy and runs the effects.
    const kotlinWrites = isTvShell && nativeScreenOn('pagewrites');
    const writesRef = useRef<Record<string, any> | null>(null);
    const writesState = () => {
        const focused = watchedTarget.type === 'episode' && watchedTarget !== item ? watchedTarget : null;
        const ep = (row: PlayerItem) => ({ key: String(row.ratingKey), watched: !!row.watched, viewOffsetMs: Number(row.viewOffsetMs || 0) });
        return {
            type: item!.type, key: String(item!.ratingKey), watched: !!item!.watched, viewOffsetMs: Number(item!.viewOffsetMs || 0),
            viewedLeafCount: Number(item!.viewedLeafCount || 0), leafCount: Number(item!.leafCount || 0), watchlisted: !!item!.watchlisted,
            userRating: Number(item!.userRating || 0), focusedEpisode: focused ? ep(focused) : null,
            episodes: (item!.type === 'season' ? (seasonEpisodes.length ? seasonEpisodes : children) : []).filter((row) => row.type === 'episode').map(ep),
        };
    };
    const applyWritesState = (next: Record<string, any>) => {
        const byKey = new Map<string, { watched: boolean; viewOffsetMs: number }>((next.episodes || []).map((e: any) => [String(e.key), e]));
        const patch = (row: PlayerItem) => {
            const e = byKey.get(String(row.ratingKey));
            return e ? { ...row, watched: e.watched, viewOffsetMs: e.viewOffsetMs } : row;
        };
        setSeasonEpisodes((rows) => rows.map(patch));
        setChildren((rows) => rows.map(patch));
        setSpotlightDetail((prev) => (prev ? patch(prev) : prev));
        // Keep the same object when nothing about the page's own item changed (an episode elsewhere in the strip was marked), as the old handler did: a new object rebuilds the native page and the strip jumps back to its first card.
        setItem((prev) => {
            if (!prev) return prev;
            const merged = {
                ...patch(prev), watched: next.watched, viewOffsetMs: next.viewOffsetMs, viewedLeafCount: next.viewedLeafCount,
                watchlisted: next.watchlisted, userRating: next.userRating,
            };
            const same = merged.watched === !!prev.watched && merged.viewOffsetMs === Number(prev.viewOffsetMs || 0)
                && merged.viewedLeafCount === Number(prev.viewedLeafCount || 0) && merged.watchlisted === !!prev.watchlisted
                && merged.userRating === Number(prev.userRating || 0);
            return same ? prev : merged;
        });
    };
    // Start effect from the Kotlin reducer: the target and options as text (page model stage 3e). The page still owns the target object
    // (focused episode, remembered progress), so it is looked up by key; the options go back to their typed form.
    const runKotlinStart = (targetKey: string, raw: Record<string, string>) => {
        const opts: Record<string, unknown> = {};
        for (const [k, v] of Object.entries(raw || {})) {
            if (k === 'mediaIndex' || k === 'offsetMs') opts[k] = Number(v);
            else if (k === 'shuffle' || k === 'skipResume' || k === 'playFromHere') opts[k] = v === 'true';
            else opts[k] = v;
        }
        const own = applyRememberedProgress(tvHubPlayTarget());
        const target = String(item?.ratingKey) === targetKey ? (String(own?.ratingKey) === targetKey ? own : (item as PlayerItem)) : own;
        if (opts.shuffle) { onPlay(item as PlayerItem, opts as PlayerPlayOptions); return; }
        if (typeof opts.mediaIndex === 'number' && !opts.skipResume) { startPlay(opts.mediaIndex as number); return; }
        // No options at all is Play on a show or season: the item itself, as the old handler passed it.
        if (!Object.keys(opts).length) { onPlay(item as PlayerItem); return; }
        onPlay(target, opts as PlayerPlayOptions);
    };
    const kotlinWriteEvent = async (event: Record<string, unknown>): Promise<void> => {
        if (!item) return;
        // A press starts from the page's state; the write's outcome continues from the state the reducer last returned (the page copy may not have re-rendered yet).
        const outcome = event.type === 'succeeded' || event.type === 'failed';
        const state = outcome && writesRef.current ? writesRef.current : writesState();
        const answer = await kotlinItemWrite({ state, event });
        if (!answer) { onToast?.(t('mediaPlayerPage.actionError'), 'error'); return; }
        writesRef.current = { ...state, ...answer.state };
        applyWritesState(answer.state);
        for (const effect of answer.effects) {
            if (effect.type === 'confirmSeason') { setSeasonWatchOpen(true); continue; }
            if (effect.type === 'pickVersion') { setVersionPickerOpen(true); continue; }
            if (effect.type === 'start') { runKotlinStart(effect.target, effect.opts); continue; }
            if (effect.type === 'toast') { onToast?.(t(`mediaPlayerPage.${effect.key}`), effect.error ? 'error' : undefined); continue; }
            if (effect.type !== 'write') continue;
            const op = effect.op;
            void (async () => {
                try {
                    if (op.kind === 'watched') {
                        if (op.scope === 'SEASON') await setSeasonEpisodesWatched(op.key, op.next, item.serverId);
                        else await setMediaPlayerWatched(op.key, op.next, op.key === String(item.ratingKey) ? item : ({ ratingKey: op.key, serverId: item.serverId } as PlayerItem));
                    } else if (op.kind === 'watchlist') await setMediaPlayerWatchlisted(item, op.next);
                    else await setMediaPlayerRating(item.ratingKey, op.value, item.serverId);
                    await kotlinWriteEvent({ type: 'succeeded', op });
                } catch {
                    await kotlinWriteEvent({ type: 'failed', op });
                }
            })();
        }
    };

    const onWatchedPress = () => {
        if (!item) return;
        if (kotlinWrites) { void kotlinWriteEvent({ type: 'watched' }); return; }
        // TV episode / season pages: the button marks only the episode you are on. Marking a
        // whole season or show is in the season / show context menus.
        if (watchedTarget.type === 'episode' && watchedTarget !== item) {
            const episode = watchedTarget;
            const next = !episode.watched;
            const same = (row: PlayerItem) => String(row.ratingKey) === String(episode.ratingKey);
            const paint = (watched: boolean) => {
                const patch = (row: PlayerItem) => (same(row)
                    ? { ...row, watched, viewOffsetMs: watched ? 0 : row.viewOffsetMs }
                    : row);
                setSeasonEpisodes((rows) => rows.map(patch));
                setChildren((rows) => rows.map(patch));
                setSpotlightDetail((prev) => (prev && same(prev) ? patch(prev) : prev));
                setItem((prev) => {
                    if (!prev) return prev;
                    if (same(prev)) return patch(prev);
                    if (prev.type !== 'season') return prev;
                    const viewed = Math.max(0, Number(prev.viewedLeafCount || 0) + (watched ? 1 : -1));
                    return { ...prev, viewedLeafCount: viewed, watched: viewed >= Number(prev.leafCount || 0) };
                });
            };
            paint(next);
            void setMediaPlayerWatched(episode.ratingKey, next, episode).catch(() => {
                paint(!next);
                onToast?.(t('mediaPlayerPage.actionError'), 'error');
            });
            return;
        }
        if (item.type === 'season' && !item.watched) {
            setSeasonWatchOpen(true);
            return;
        }
        const next = !item.watched;
        const season = item.type === 'season';
        if (!season) {
            setItem({
                ...item,
                watched: next,
                viewOffsetMs: 0,
                viewedLeafCount: item.type === 'show'
                    ? (next ? Number(item.leafCount || item.viewedLeafCount || 0) : 0)
                    : item.viewedLeafCount,
            });
        }
        void (async () => {
            try {
                if (season) await setSeasonEpisodesWatched(item.ratingKey, next, item.serverId);
                else await setMediaPlayerWatched(item.ratingKey, next, item);
                if (season) paintWatched(next, true);
            } catch {
                if (!season) setItem(item);
                onToast?.(t('mediaPlayerPage.actionError'), 'error');
            }
        })();
    };

    const onWatchedChange = (row: PlayerItem, watched: boolean) => {
        setItem((prev) => {
            if (!prev) return prev;
            const leaves = Number(prev.leafCount || 0);
            return {
                ...prev,
                watched,
                viewOffsetMs: 0,
                viewedLeafCount: (prev.type === 'show' || prev.type === 'season')
                    ? (watched ? (leaves || Number(prev.viewedLeafCount || 0)) : 0)
                    : prev.viewedLeafCount,
            };
        });
        if (row.type === 'season') paintWatched(watched, true);
    };

    useLayoutEffect(() => {
        writePlayerScrollTop(0);
        const cached = readPlayerItemCache(ratingKey, serverId);
        const seed = takePlayerItemSeed(ratingKey);
        // If this title is gone from the library, open its show (or season) instead.
        const gone = seed?.grandparentRatingKey || seed?.parentRatingKey || '';
        fallbackOpenRef.current = gone && String(gone) !== String(ratingKey)
            ? { ratingKey: String(gone), type: seed?.grandparentRatingKey ? 'show' : 'season', title: seed?.title || '' }
            : null;
        if (cached?.item) {
            setItem(applyRememberedProgress(cached.item));
            setChildren((cached.children || []).map((row) => applyRememberedProgress(row)));
            setExtras(cached.extras || []);
            setRelated(cached.related || []);
            setOnDeck(cached.onDeck ?? null);
            setLoading(false);
        } else if (seed && hasDetailsHero(seed)) {
            const painted = applyRememberedProgress(seed);
            setItem(painted);
            setChildren([]);
            setExtras([]);
            setRelated([]);
            setOnDeck(null);
            setLoading(true);
            writePlayerItemCache(ratingKey, { item: painted, children: [], extras: [], related: [], onDeck: null }, serverId);
        } else {
            setItem(null);
            setChildren([]);
            setExtras([]);
            setRelated([]);
            setOnDeck(null);
            setLoading(true);
        }
        setNeighbors({ previous: null, next: null });
        setError(null);
        setPosterFailed(false);
        setBackdropFailed(false);
        setPosterReady(false);
        setBackdropReady(false);
        setHubArtFront('');
        setHubArtBack('');
        setHubArtFrontOn(true);
        hubArtCurrentRef.current = '';
        hubArtPendingRef.current = '';
        hubArtFrontOnRef.current = true;
        setLogoFailed(false);
        setLogoReady(false);
        setMediaIndex(readMediaIndexChoice(ratingKey) ?? 0);
        setAudioStreamId('');
        setSubtitleStreamId('');
        setPlaylistOpen(false);
        setPlaylistMessage('');
        setFileInfoOpen(false);
    }, [ratingKey]);

    useEffect(() => {
        const onOverlayClose = () => {
            setPlaylistOpen(false);
            setFileInfoOpen(false);
        };
        window.addEventListener('smp-tv-overlay-close', onOverlayClose);
        return () => window.removeEventListener('smp-tv-overlay-close', onOverlayClose);
    }, []);

    useEffect(() => {
        const onProgress = (event: Event) => {
            const detail = (event as CustomEvent<{ ratingKey?: string; viewOffsetMs?: number; durationMs?: number; dropContinue?: boolean; watched?: boolean; continueWith?: PlayerItem | null; advanceContinue?: boolean }>).detail;
            const key = String(detail?.ratingKey || '');
            if (!key) return;
            const patch = (row: PlayerItem): PlayerItem => {
                const keyMatch = String(row.ratingKey) === key;
                const family = detail.dropContinue === true && (
                    String(row.parentRatingKey || '') === key || String(row.grandparentRatingKey || '') === key
                );
                if (!keyMatch && !family) return row;
                if (family && !keyMatch) {
                    return { ...row, viewOffsetMs: 0, watched: detail.watched === true };
                }
                return applyRememberedProgress({
                    ...row,
                    viewOffsetMs: Math.max(0, Math.floor(Number(detail.viewOffsetMs) || 0)),
                    durationMs: row.durationMs || detail.durationMs || null,
                    watched: detail.dropContinue ? detail.watched === true : row.watched,
                });
            };
            setItem((prev) => (prev ? patch(prev) : prev));
            setChildren((prev) => prev.map(patch));
            // The season's episode cards (and the one the page is on) carry the resume point too.
            setSeasonEpisodes((prev) => prev.map(patch));
            setSpotlightDetail((prev) => (prev ? patch(prev) : prev));
            setOnDeck((prev) => {
                if (detail.advanceContinue && detail.continueWith && prev && watchTargetTouches(prev, key)) {
                    return applyRememberedProgress({
                        ...detail.continueWith,
                        viewOffsetMs: Number(detail.continueWith.viewOffsetMs || 0),
                        watched: false,
                    });
                }
                return prev ? patch(prev) : prev;
            });
            setHeldMenuItem((prev) => (prev ? patch(prev) : prev));
        };
        window.addEventListener(PLAYER_PROGRESS_EVENT, onProgress);
        return () => window.removeEventListener(PLAYER_PROGRESS_EVENT, onProgress);
    }, []);

    useEffect(() => {
        const onMetadataRefreshed = (event: Event) => {
            const detail = (event as CustomEvent<{ ratingKey?: string; item?: PlayerItem }>).detail;
            const key = String(detail?.ratingKey || '').trim();
            const next = detail?.item;
            if (!key || !next) return;
            // A picture changed on one episode / season in this page's lists: swap it in place straight away.
            const patchRow = (row: PlayerItem) => (String(row.ratingKey) === key
                ? { ...row, thumb: next.thumb || row.thumb, art: next.art || row.art, logo: next.logo || row.logo }
                : row);
            const hasRow = (rows: PlayerItem[] | null | undefined) => !!rows?.some((row) => String(row.ratingKey) === key);
            setChildren((prev) => (hasRow(prev) ? prev.map(patchRow) : prev));
            setSeasonEpisodes((prev) => (hasRow(prev) ? prev.map(patchRow) : prev));
            setPhoneSeasonEpisodes((prev) => (prev && hasRow(prev) ? prev.map(patchRow) : prev));
            if (String(ratingKey) !== key
                && String(item?.ratingKey || '') !== key
                && String(item?.grandparentRatingKey || '') !== key
                && String(item?.parentRatingKey || '') !== key) {
                return;
            }
            setItem((prev) => {
                if (!prev) return applyRememberedProgress(next);
                if (prev.type === 'episode' && next.type !== 'episode') {
                    return applyRememberedProgress({
                        ...prev,
                        thumb: next.thumb || prev.thumb,
                        art: next.art || prev.art,
                        logo: next.logo || prev.logo,
                        showTitle: next.title || prev.showTitle,
                        summary: next.summary || prev.summary,
                    });
                }
                return applyRememberedProgress({ ...prev, ...next, ratingKey: prev.ratingKey, type: prev.type });
            });
            void fetchMediaPlayerItem(ratingKey, { core: true, serverId: serverId || null })
                .then((data) => {
                    const rows = data.children || [];
                    setItem(applyRememberedProgress(withWatchedProgress(data.item, rows)));
                    setChildren(rows);
                })
                .catch(() => undefined);
        };
        window.addEventListener(PLAYER_METADATA_REFRESHED_EVENT, onMetadataRefreshed);
        return () => window.removeEventListener(PLAYER_METADATA_REFRESHED_EVENT, onMetadataRefreshed);
    }, [item?.grandparentRatingKey, item?.parentRatingKey, item?.ratingKey, ratingKey, serverId]);

    useEffect(() => {
        let cancelled = false;
        // Core first (title + seasons/episodes). Extras/related/on-deck land via /more,
        // which starts once core is in — firing both at once made /more's Plex calls
        // queue ahead of the episode list on the browser's few connections per server.
        fetchMediaPlayerItem(ratingKey, { core: true, serverId: serverId || null })
            .then((data) => {
                if (cancelled) return false;
                const rows = data.children || [];
                // The item answer carries no watchlist flag: keep the one the page already has for this title (from the
                // cached copy or the watchlist lookup), or a title on the list read "Add to Watchlist" after a reopen.
                setItem((prev) => {
                    const fresh = applyRememberedProgress(withWatchedProgress(data.item, rows));
                    return prev && String(prev.ratingKey) === String(fresh.ratingKey) && fresh.watchlisted === undefined && prev.watchlisted
                        ? { ...fresh, watchlisted: true, discoverRatingKey: fresh.discoverRatingKey || prev.discoverRatingKey }
                        : fresh;
                });
                setChildren(rows);
                if (data.extras?.length) setExtras(data.extras);
                if (data.related?.length) setRelated(data.related);
                if (data.onDeck) setOnDeck(data.onDeck);
                setError(null);
                setLoading(false);
                return true;
            })
            .catch((err) => {
                if (cancelled) return false;
                const fallback = fallbackOpenRef.current;
                if (fallback && (Number((err as { status?: number })?.status) === 404 || /not found/i.test(String(err?.message || '')))) {
                    fallbackOpenRef.current = null;
                    onOpenItem({ ratingKey: fallback.ratingKey, type: fallback.type, title: fallback.title } as PlayerItem, { replace: true });
                    return false;
                }
                let kept = false;
                setItem((prev) => {
                    if (prev && String(prev.ratingKey) === String(ratingKey)) {
                        kept = true;
                        return prev;
                    }
                    return null;
                });
                if (!kept) setError(String(err?.message || t('mediaPlayerPage.loadError')));
                setLoading(false);
                return false;
            })
            .then(async (ok) => {
                if (!ok || cancelled) return;
                const more = await fetchMediaPlayerItemMore(ratingKey, serverId || null).catch(() => null);
                if (cancelled || !more) return;
                if (more.extras?.length) setExtras(more.extras);
                setRelated(more.related || []);
                if (more.onDeck !== undefined) setOnDeck(more.onDeck || null);
                const prev = readPlayerItemCache(ratingKey, serverId);
                if (prev?.item) {
                    writePlayerItemCache(ratingKey, {
                        ...prev,
                        extras: more.extras?.length ? more.extras : (prev.extras || []),
                        related: more.related || [],
                        onDeck: more.onDeck !== undefined ? more.onDeck : prev.onDeck,
                    }, serverId);
                }
            });
        return () => { cancelled = true; };
        // Intentionally omit `t` — unstable translate refs must not restart the fetch loop.
    }, [ratingKey, reloadToken, serverId]);

    useEffect(() => {
        if (!item || item.type !== 'episode') {
            setNeighbors({ previous: null, next: null });
            return undefined;
        }
        let cancelled = false;
        fetchMediaPlayerNeighbors(item.ratingKey, item.serverId || serverId)
            .then((data) => {
                if (!cancelled) setNeighbors({ previous: data.previous || null, next: data.next || null });
            })
            .catch(() => {
                if (!cancelled) setNeighbors({ previous: null, next: null });
            });
        return () => { cancelled = true; };
    }, [item?.ratingKey, item?.type, item?.serverId, serverId]);

    useEffect(() => {
        if (!isTvShell || !item || (item.type !== 'episode' && item.type !== 'season')) {
            setShowSeasons([]);
            return undefined;
        }
        const parentShowKey = item.type === 'season' ? item.parentRatingKey : item.grandparentRatingKey;
        if (!parentShowKey) {
            setShowSeasons([]);
            return undefined;
        }
        let cancelled = false;
        fetchMediaPlayerItem(parentShowKey, { core: true, serverId: item.serverId || serverId || null })
            .then((page) => {
                if (cancelled) return;
                setShowSeasons((page.children || []).filter((row) => (
                    row.type === 'season'
                    && row.ratingKey
                    && Number(row.index) !== -1
                    && !/^all\s+episodes$/i.test(String(row.title || '').trim())
                )));
            })
            .catch(() => {
                if (!cancelled) setShowSeasons([]);
            });
        return () => { cancelled = true; };
    }, [isTvShell, item?.ratingKey, item?.type, item?.parentRatingKey, item?.grandparentRatingKey, item?.serverId, serverId]);

    useEffect(() => {
        if (!isTvShell || item?.type !== 'episode' || !item.parentRatingKey) {
            setSeasonEpisodes([]);
            setSeasonEpisodesReady(false);
            return undefined;
        }
        let cancelled = false;
        fetchMediaPlayerItem(item.parentRatingKey, { core: true, serverId: item.serverId || serverId || null })
            .then((page) => {
                if (cancelled) return;
                setSeasonEpisodes(
                    (page.children || [])
                        .filter((row) => row.type === 'episode')
                        .map((row) => applyRememberedProgress(row)),
                );
                setSeasonEpisodesReady(true);
            })
            .catch(() => {
                if (!cancelled) {
                    setSeasonEpisodes([]);
                    setSeasonEpisodesReady(true);
                }
            });
        return () => { cancelled = true; };
    }, [isTvShell, item?.type, item?.parentRatingKey, item?.serverId, serverId]);

    useEffect(() => {
        if (!isTvShell || !item) return;
        const activePill = document.querySelector<HTMLElement>('[data-tv-season-pill="1"].is-active');
        const pillRail = activePill?.closest<HTMLElement>('.media-details-season-pills');
        if (activePill && pillRail) panTvOverflowX(pillRail, activePill, 'center');
        const focusKey = item.type === 'episode' ? String(item.ratingKey) : '';
        if (!focusKey) return;
        const currentEp = document.querySelector<HTMLElement>(
            `[data-tv-episode-btn="1"][data-tv-key="${focusKey.replace(/"/g, '')}"]`,
        );
        if (!currentEp) return;
        // Season list arriving mid-scrub must not yank the rail back to the page episode.
        const active = document.activeElement as HTMLElement | null;
        const focusedEp = active?.closest?.('[data-tv-episode-btn="1"]') as HTMLElement | null;
        if (focusedEp && focusedEp !== currentEp) return;
        revealTvEpisodeCard(currentEp);
    }, [isTvShell, item?.ratingKey, item?.type, showSeasons, seasonEpisodes]);

    // Held L/R remounts hub meta every focus — debounce so scrubbing stays smooth.
    const queueTvSpotlight = (key: string, immediate = false) => {
        if (!isTvShell) {
            setSpotlightKey(key);
            return;
        }
        if (spotlightFocusTimerRef.current) {
            window.clearTimeout(spotlightFocusTimerRef.current);
            spotlightFocusTimerRef.current = 0;
        }
        if (immediate) {
            setSpotlightKey(key);
            return;
        }
        spotlightFocusTimerRef.current = window.setTimeout(() => {
            spotlightFocusTimerRef.current = 0;
            setSpotlightKey(key);
        }, 90);
    };

    useEffect(() => () => {
        if (spotlightFocusTimerRef.current) window.clearTimeout(spotlightFocusTimerRef.current);
    }, []);

    useEffect(() => {
        if (!isTvShell || !item || (item.type !== 'episode' && item.type !== 'season')) {
            setSpotlightKey('');
            setSpotlightDetail(null);
            return;
        }
        const rows = item.type === 'episode'
            ? seasonEpisodes
            : children.filter((row) => row.type === 'episode');
        setSpotlightKey((prev) => {
            if (prev && rows.some((row) => String(row.ratingKey) === prev)) return prev;
            if (item.type === 'episode') return String(item.ratingKey);
            const onDeckKey = onDeck?.type === 'episode' ? String(onDeck.ratingKey) : '';
            if (onDeckKey && rows.some((row) => String(row.ratingKey) === onDeckKey)) return onDeckKey;
            return String(rows.find((row) => !row.watched)?.ratingKey || rows[0]?.ratingKey || '');
        });
    }, [isTvShell, item?.ratingKey, item?.type, seasonEpisodes, children, onDeck?.ratingKey]);

    useEffect(() => {
        if (!isTvShell || !spotlightKey) {
            setSpotlightDetail(null);
            return undefined;
        }
        const cached = episodeDetailCache.current.get(spotlightKey);
        if (episodeHasMediaInfo(cached)) {
            setSpotlightDetail(cached);
            return undefined;
        }
        if (item?.type === 'episode' && String(item.ratingKey) === spotlightKey && episodeHasMediaInfo(item)) {
            episodeDetailCache.current.set(spotlightKey, item);
            setSpotlightDetail(item);
            return undefined;
        }
        if (cached) setSpotlightDetail(cached);
        else if (item?.type === 'episode' && String(item.ratingKey) === spotlightKey) {
            setSpotlightDetail(item);
        }
        let cancelled = false;
        fetchMediaPlayerItem(spotlightKey, { core: true, serverId: item?.serverId || serverId || null })
            .then((page) => {
                if (cancelled || !page.item) return;
                const ep = applyRememberedProgress(page.item);
                episodeDetailCache.current.set(spotlightKey, ep);
                setSpotlightDetail(ep);
            })
            .catch(() => {
                if (!cancelled) setSpotlightDetail((prev) => (
                    prev && String(prev.ratingKey) === spotlightKey ? prev : null
                ));
            });
        return () => { cancelled = true; };
    }, [isTvShell, spotlightKey, item?.ratingKey, item?.serverId, serverId]);

    useEffect(() => {
        if (!phoneUi || !settings.skipSingleSeason || item?.type !== 'show') {
            setPhoneSeasonEpisodes(null);
            return undefined;
        }
        const seasons = children.filter((row) => (
            row.type === 'season'
            && Number(row.index) !== -1
            && !/^all\s+episodes$/i.test(String(row.title || '').trim())
        ));
        if (seasons.length !== 1 || !seasons[0].ratingKey) {
            setPhoneSeasonEpisodes(null);
            return undefined;
        }
        let cancelled = false;
        fetchMediaPlayerItem(seasons[0].ratingKey, { serverId: serverId || null })
            .then((page) => {
                if (cancelled) return;
                const episodes = (page.children || [])
                    .filter((row) => row.type === 'episode')
                    .map((row) => applyRememberedProgress(row));
                setPhoneSeasonEpisodes(episodes.length ? episodes : null);
            })
            .catch(() => {
                if (!cancelled) setPhoneSeasonEpisodes(null);
            });
        return () => { cancelled = true; };
    }, [phoneUi, settings.skipSingleSeason, item?.type, item?.ratingKey, children, serverId]);

    useEffect(() => {
        setPhonePicker(null);
        if (!phoneUi) {
            setPhoneBarSolid(false);
            return undefined;
        }
        setPhoneBarSolid(false);
        const onScroll = (event: Event) => {
            const target = event.target as Element | Document | null;
            const page = document.querySelector('.media-details-page');
            // Carousels scroll sideways inside the page; only the page's own scroller counts.
            if (target && target !== document && page && !(target as Element).contains(page)) return;
            const top = target && target !== document && typeof (target as Element).scrollTop === 'number'
                ? (target as Element).scrollTop
                : window.scrollY;
            const next = top > 170;
            setPhoneBarSolid((prev) => (prev === next ? prev : next));
        };
        window.addEventListener('scroll', onScroll, { capture: true, passive: true });
        return () => window.removeEventListener('scroll', onScroll, true);
    }, [phoneUi, ratingKey]);

    // Season page: the show's other seasons, for the "Season 2 ∨" picker under the logo.
    useEffect(() => {
        if (!phoneUi || item?.type !== 'season' || !item.parentRatingKey) {
            setPhoneSeasonList([]);
            return undefined;
        }
        let cancelled = false;
        fetchMediaPlayerItem(String(item.parentRatingKey), { core: true, serverId: item.serverId || serverId || null })
            .then((page) => {
                if (cancelled) return;
                setPhoneSeasonList((page.children || []).filter((row) => (
                    row.type === 'season'
                    && row.ratingKey
                    && Number(row.index) !== -1
                    && !/^all\s+episodes$/i.test(String(row.title || '').trim())
                )));
            })
            .catch(() => {
                if (!cancelled) setPhoneSeasonList([]);
            });
        return () => { cancelled = true; };
    }, [phoneUi, item?.type, item?.ratingKey, item?.parentRatingKey, item?.serverId, serverId]);

    // Episode page: the season's episodes, for the title picker.
    useEffect(() => {
        if (!phoneUi || item?.type !== 'episode' || !item.parentRatingKey) {
            setPhoneSiblings([]);
            return undefined;
        }
        const key = String(item.parentRatingKey);
        const cached = phoneSeasonCache.current.get(key);
        setPhoneSiblings(cached || []);
        let cancelled = false;
        fetchMediaPlayerItem(key, { serverId: item.serverId || serverId || null })
            .then((page) => {
                if (cancelled) return;
                const rows = (page.children || []).filter((row) => row.type === 'episode');
                phoneSeasonCache.current.set(key, rows);
                setPhoneSiblings(rows);
            })
            .catch(() => undefined);
        return () => { cancelled = true; };
    }, [phoneUi, item?.type, item?.ratingKey, item?.parentRatingKey, item?.serverId, serverId]);

    // Non-phone: one-season shows can skip the seasons overview and open the episode hub.
    // Phone keeps the show page and lists episodes inline when this setting is on.
    const skipSingleSeasonRef = useRef<string | null>(null);
    useEffect(() => {
        if (phoneUi || !settings.skipSingleSeason || !item || item.type !== 'show') {
            if (item?.type !== 'show') skipSingleSeasonRef.current = null;
            return;
        }
        const seasons = children.filter((row) => (
            row.type === 'season'
            && row.ratingKey
            && Number(row.index) !== -1
            && !/^all\s+episodes$/i.test(String(row.title || '').trim())
        ));
        if (seasons.length !== 1) return;
        const season = seasons[0];
        const showKey = String(item.ratingKey || '');
        if (!showKey || skipSingleSeasonRef.current === showKey) return;
        skipSingleSeasonRef.current = showKey;
        onOpenItem({
            ...season,
            thumb: season.thumb || item.thumb,
            art: season.art || item.art,
            logo: season.logo || item.logo,
            showTitle: season.showTitle || item.title || item.showTitle,
            serverId: season.serverId || item.serverId || serverId || null,
        }, { replace: true });
    }, [phoneUi, settings.skipSingleSeason, item, children, onOpenItem, serverId]);

    useEffect(() => {
        if (!settings.showPlaylists) {
            setPlaylists([]);
            return undefined;
        }
        let cancelled = false;
        fetchMediaPlayerPlaylists()
            .then((data) => {
                if (!cancelled) setPlaylists((data.items || []).filter((row) => !row.smart));
            })
            .catch(() => {
                if (!cancelled) setPlaylists([]);
            });
        return () => { cancelled = true; };
    }, [settings.showPlaylists]);

    useEffect(() => {
        if (!item || item.ratingKey !== ratingKey) return undefined;
        const src = plexLogoUrl(item.logo);
        setLogoReady(false);
        setLogoFailed(false);
        if (!src) {
            setLogoFailed(true);
            return undefined;
        }
        let cancelled = false;
        const img = new Image();
        const finish = (ok: boolean) => {
            if (cancelled) return;
            if (ok && img.naturalWidth > 0) setLogoReady(true);
            else setLogoFailed(true);
        };
        img.onload = () => finish(true);
        img.onerror = () => finish(false);
        img.src = src;
        if (img.complete) finish(img.naturalWidth > 0);
        return () => { cancelled = true; };
    }, [ratingKey, item?.ratingKey, item?.logo]);

    const trailer = useMemo(() => extras.find(isPlayerTrailer) || extras[0] || null, [extras]);
    // Trailer preview plays a real trailer only, never a featurette standing in for one.
    const previewTrailer = useMemo(() => extras.find(isPlayerTrailer) || null, [extras]);
    const trailerPreviewRef = useRef<TrailerPreviewHandle | null>(null);
    /**
     * With Trailer preview on, Trailer carries on the one already playing behind the page,
     * full screen from where it is. Otherwise (or before it has started) from the top.
     */
    const openTrailer = () => {
        if (!trailer) return;
        const carryOn = settings.trailerPreview
            && previewTrailer
            && String(previewTrailer.ratingKey) === String(trailer.ratingKey)
            ? trailerPreviewRef.current?.positionMs() ?? null
            : null;
        onPlay(trailer, { offsetMs: carryOn ?? 0, skipResume: true });
    };
    const [trailerPreviewPlaying, setTrailerPreviewPlaying] = useState(false);
    /** TV: Up from the Watch row takes the background trailer full screen, in place. */
    const [trailerExpanded, setTrailerExpanded] = useState(false);
    useEffect(() => {
        if (!trailerPreviewPlaying) setTrailerExpanded(false);
    }, [trailerPreviewPlaying]);
    useEffect(() => {
        if (!isTvShell) return undefined;
        const expand = () => { if (trailerPreviewPlaying) setTrailerExpanded(true); };
        const collapse = () => setTrailerExpanded(false);
        const toggle = () => trailerPreviewRef.current?.togglePause();
        window.addEventListener(TRAILER_EXPAND_EVENT, expand);
        window.addEventListener(TRAILER_COLLAPSE_EVENT, collapse);
        window.addEventListener(TRAILER_TOGGLE_EVENT, toggle);
        return () => {
            window.removeEventListener(TRAILER_EXPAND_EVENT, expand);
            window.removeEventListener(TRAILER_COLLAPSE_EVENT, collapse);
            window.removeEventListener(TRAILER_TOGGLE_EVENT, toggle);
        };
    }, [isTvShell, trailerPreviewPlaying]);
    useEffect(() => {
        const root = document.documentElement;
        if (trailerExpanded) root.dataset.trailerExpanded = '1';
        else delete root.dataset.trailerExpanded;
        return () => { delete root.dataset.trailerExpanded; };
    }, [trailerExpanded]);
    useEffect(() => {
        if (!item?.ratingKey) return undefined;
        let cancelled = false;
        fetchMediaPlayerWatchlist()
            .then((data) => {
                if (cancelled) return;
                const hit = (data.items || []).find((row) => String(row.ratingKey) === String(item.ratingKey));
                if (!hit) return;
                setItem((prev) => prev && String(prev.ratingKey) === String(item.ratingKey)
                    ? { ...prev, watchlisted: true, discoverRatingKey: hit.discoverRatingKey || prev.discoverRatingKey }
                    : prev);
            })
            .catch(() => undefined);
        return () => { cancelled = true; };
    }, [item?.ratingKey]);
    const activeMediaPart = useMemo((): PlayerMediaPartInfo | null => {
        const mediaInfo = item?.mediaInfo || [];
        if (!mediaInfo.length) return null;
        const media = mediaInfo[Math.min(Math.max(0, mediaIndex), mediaInfo.length - 1)] || mediaInfo[0];
        return media?.parts?.[0] || null;
    }, [item?.mediaInfo, mediaIndex]);
    const audioTrackOptions = useMemo(
        () => (activeMediaPart?.audio || []).filter((row) => row.id),
        [activeMediaPart],
    );
    const subtitleTrackOptions = useMemo(
        () => (activeMediaPart?.subtitles || []).filter((row) => row.id),
        [activeMediaPart],
    );
    useEffect(() => {
        const preferredAudio = audioTrackOptions.find((row) => row.selected) || audioTrackOptions[0];
        // Plex's pick for this title first, then the Subtitles setting (Always / Forced / Off):
        // a page that said Off with Subtitles set to Always also started playback without them.
        const preferredSub = subtitleTrackOptions.find((row) => row.selected)
            || defaultSubtitleForMode(subtitleTrackOptions, settings.subtitleMode, settings.burnSubtitles);
        const savedAv = readAvChoice(item?.grandparentRatingKey || item?.parentRatingKey, item?.ratingKey);
        const resolved = resolveAvChoiceForTracks(savedAv, audioTrackOptions, subtitleTrackOptions);
        setAudioStreamId(
            resolved.audioStreamId
            || (preferredAudio?.id ? String(preferredAudio.id) : ''),
        );
        setSubtitleStreamId(
            resolved.subtitleStreamId !== undefined
                ? String(resolved.subtitleStreamId)
                : (preferredSub?.id ? String(preferredSub.id) : ''),
        );
    }, [item?.ratingKey, mediaIndex, audioTrackOptions, subtitleTrackOptions, settings.subtitleMode, settings.burnSubtitles]);
    const mediaSummary = useMemo(() => {
        const mediaInfo = item?.mediaInfo || [];
        const first = mediaInfo[Math.min(Math.max(0, mediaIndex), Math.max(0, mediaInfo.length - 1))] || mediaInfo[0];
        const part = first?.parts?.[0] || activeMediaPart;
        if (!first && !part) return null;
        const resolution = formatPlayerResolution(part?.video?.height || first?.height, part?.video?.resolution || first?.videoResolution);
        const bitrate = formatBitrateMbps(part?.video?.bitrate || first?.bitrate);
        const codec = String(part?.video?.codec || first?.videoCodec || '').toUpperCase();
        const profile = titleCaseProfile(part?.video?.profile);
        const videoBits = [codec, profile].filter(Boolean).join(' ');
        const versions = [bitrate, resolution].filter(Boolean).join(', ');
        const selectedAudio = audioTrackOptions.find((row) => String(row.id) === String(audioStreamId))
            || part?.audio?.find((row) => row.selected)
            || part?.audio?.[0];
        const selectedSub = subtitleTrackOptions.find((row) => String(row.id) === String(subtitleStreamId))
            || null;
        return {
            versions: versions ? `${versions}${mediaInfo.length > 1 ? `, ${t('mediaPlayerPage.andMore')}` : ''}` : '',
            video: [resolution, videoBits ? `(${videoBits})` : ''].filter(Boolean).join(' '),
            audio: selectedAudio?.displayTitle || first?.audioCodec || '',
            subtitles: selectedSub?.displayTitle || '',
        };
    }, [activeMediaPart, audioStreamId, audioTrackOptions, item, mediaIndex, subtitleStreamId, subtitleTrackOptions, t]);
    const playOpts = useMemo((): PlayerPlayOptions => {
        // With several versions and none remembered, leave it out so the app asks instead of using file 0.
        const versionCount = item?.versions?.length || 0;
        const savedVersion = item ? readVersionChoice(item) : null;
        const opts: PlayerPlayOptions = versionCount > 1
            ? (savedVersion != null && savedVersion < versionCount ? { mediaIndex: savedVersion } : {})
            : { mediaIndex };
        if (item?.type === 'movie' || item?.type === 'episode') {
            if (audioStreamId) opts.audioStreamId = audioStreamId;
            // Always send an explicit choice once the picker is shown ('' → Off).
            opts.subtitleStreamId = subtitleStreamId || '0';
        }
        return opts;
    }, [audioStreamId, item?.type, item?.ratingKey, item?.versions, mediaIndex, subtitleStreamId]);
    const onAudioTrackChange = (id: string) => {
        setAudioStreamId(id);
        writeAvChoiceFromTracks(
            item?.grandparentRatingKey || item?.parentRatingKey,
            item?.ratingKey,
            id,
            subtitleStreamId || '0',
            audioTrackOptions,
            subtitleTrackOptions,
        );
    };
    const onSubtitleTrackChange = (id: string) => {
        const next = id === '0' ? '' : id;
        setSubtitleStreamId(next);
        writeAvChoiceFromTracks(
            item?.grandparentRatingKey || item?.parentRatingKey,
            item?.ratingKey,
            audioStreamId,
            next || '0',
            audioTrackOptions,
            subtitleTrackOptions,
        );
    };
    const playTarget = onDeck || item;
    const versionChoices = (onDeck?.versions?.length ? onDeck.versions : item?.versions) || [];
    const versionChoiceLabel = (row: PlayerVersion) => {
        const media = ((onDeck || item)?.mediaInfo || [])[row.mediaIndex];
        const resolution = row.resolution || formatPlayerResolution(row.height || media?.height, media?.videoResolution);
        const bitrate = formatBitrateMbps(row.bitrate || media?.bitrate);
        return [resolution, bitrate].filter(Boolean).join(' · ') || row.label;
    };
    /** Version picker row: resolution tile, codec / HDR / audio line, bitrate. */
    const versionChoiceParts = (row: PlayerVersion) => {
        const source = onDeck || item;
        const media = (source?.mediaInfo || [])[row.mediaIndex];
        const resolution = row.resolution || formatPlayerResolution(row.height || media?.height, media?.videoResolution) || row.label;
        const hdr = detectPlayerHdrLabel({ mediaInfo: source?.mediaInfo, mediaIndex: row.mediaIndex });
        const codec = (value?: string | null) => String(value || '').trim().toUpperCase();
        const detail = [codec(row.videoCodec || media?.videoCodec), hdr, codec(row.audioCodec || media?.audioCodec), codec(row.container || media?.container)]
            .filter(Boolean)
            .join(' · ');
        return { resolution, detail, bitrate: formatBitrateMbps(row.bitrate || media?.bitrate) };
    };
    const tvHubPlayTarget = (): PlayerItem => {
        let target = (playTarget || item) as PlayerItem;
        if (isTvShell && (item?.type === 'episode' || item?.type === 'season')) {
            const detailed = (
                spotlightDetail && String(spotlightDetail.ratingKey) === String(spotlightKey)
                    ? spotlightDetail
                    : (spotlightKey ? episodeDetailCache.current.get(spotlightKey) : null)
            );
            const rows = item?.type === 'episode'
                ? seasonEpisodes
                : children.filter((row) => row.type === 'episode');
            const row = rows.find((entry) => String(entry.ratingKey) === String(spotlightKey));
            if (detailed) target = detailed;
            else if (row) target = row;
            else if (item?.type === 'episode') target = item;
        }
        return target;
    };
    /**
     * What the Watch / Start over / Shuffle buttons would hand to `onPlay`, decided in one place (the handlers below run it, and
     * the Kotlin resolver in shadow mode is compared against it). `pick` means "ask which version first"; `index` is set when the
     * press goes through the version / `mediaIndex` bookkeeping of `startPlay`.
     */
    const resolvePlay = (action: 'play' | 'startOver' | 'shuffle'): { kind: 'pick' } | { kind: 'play'; target: PlayerItem; opts?: PlayerPlayOptions; index?: number } => {
        if (action === 'shuffle') {
            return { kind: 'play', target: item as PlayerItem, opts: { shuffle: true, skipResume: true, offsetMs: 0 } };
        }
        if (action === 'startOver') {
            const target = applyRememberedProgress(tvHubPlayTarget());
            return {
                kind: 'play',
                target,
                opts: { ...playOpts, skipResume: true, offsetMs: 0, playFromHere: target.type === 'episode' },
            };
        }
        const withIndex = (index: number) => ({
            kind: 'play' as const,
            target: applyRememberedProgress(tvHubPlayTarget()),
            opts: { ...playOpts, mediaIndex: index },
            index,
        });
        if (versionChoices.length > 1) {
            const saved = item ? readVersionChoice(item) : null;
            return saved != null && saved < versionChoices.length ? withIndex(saved) : { kind: 'pick' };
        }
        if (item?.type === 'show' || item?.type === 'season') return { kind: 'play', target: item as PlayerItem };
        return withIndex(mediaIndex);
    };
    const startPlay = (index = mediaIndex) => {
        setVersionPickerOpen(false);
        setMediaIndex(index);
        if (item) writeVersionChoice(item, index);
        onPlay(applyRememberedProgress(tvHubPlayTarget()), { ...playOpts, mediaIndex: index });
    };
    const playEpisodeTile = (row: PlayerItem) => {
        // Same as Watch/Resume for this episode — not a "play from here" season queue.
        const detailed = (
            (spotlightDetail && String(spotlightDetail.ratingKey) === String(row.ratingKey) ? spotlightDetail : null)
            || episodeDetailCache.current.get(String(row.ratingKey))
            || row
        );
        const playable = applyRememberedProgress({
            ...detailed,
            type: 'episode',
            thumb: detailed.thumb || row.thumb || item?.thumb,
            art: detailed.art || row.art || item?.art,
            showTitle: detailed.showTitle || row.showTitle || item?.title || item?.showTitle,
        });
        // Keep page AV picks only when activating the episode this page is already on.
        onPlay(
            playable,
            String(row.ratingKey) === String(item?.ratingKey) ? { ...playOpts } : undefined,
        );
    };
    const playNextNeighbor = neighbors.next;
    const kotlinPlayEvent = (action: 'play' | 'startOver' | 'shuffle') => {
        const facts = (shadowPlayInput as { facts?: Record<string, unknown> } | null)?.facts;
        if (!facts) return false;
        void kotlinWriteEvent({ type: 'play', action, facts });
        return true;
    };
    const onPlayPress = () => {
        if (kotlinWrites && kotlinPlayEvent('play')) return;
        const decision = resolvePlay('play');
        if (decision.kind === 'pick') {
            setVersionPickerOpen(true);
            return;
        }
        if (decision.index !== undefined) startPlay(decision.index);
        else onPlay(decision.target, decision.opts);
    };
    const onStartFromBeginning = () => {
        if (!item) return;
        setVersionPickerOpen(false);
        if (kotlinWrites && kotlinPlayEvent('startOver')) return;
        const decision = resolvePlay('startOver');
        if (decision.kind === 'play') onPlay(decision.target, decision.opts);
    };
    const canShuffle = item?.type === 'show' || item?.type === 'season' || item?.type === 'playlist' || item?.type === 'collection' || item?.type === 'album' || item?.type === 'artist';
    const onShufflePress = () => {
        if (!item) return;
        if (kotlinWrites && kotlinPlayEvent('shuffle')) return;
        const decision = resolvePlay('shuffle');
        if (decision.kind === 'play') onPlay(decision.target, decision.opts);
    };
    const onWatchlistPress = async () => {
        if (!item) return;
        if (kotlinWrites) { void kotlinWriteEvent({ type: 'watchlist' }); return; }
        const next = !item.watchlisted;
        setItem({ ...item, watchlisted: next });
        try {
            await setMediaPlayerWatchlisted(item, next);
            onToast?.(next ? t('mediaPlayerPage.addedToWatchlist') : t('mediaPlayerPage.removedFromWatchlist'));
        } catch {
            setItem({ ...item, watchlisted: item.watchlisted });
            onToast?.(t('mediaPlayerPage.actionError'), 'error');
        }
    };
    const watchlistChip = item && (item.type === 'movie' || item.type === 'show') ? (
        <TvButton
            type="button"
            data-tv-item="1"
            data-tv-action="1"
            data-tv-key={`watchlist:${item.ratingKey}`}
            onClick={() => { void onWatchlistPress(); }}
            title={item.watchlisted ? t('mediaPlayerPage.removeFromWatchlist') : t('mediaPlayerPage.addToWatchlist')}
            aria-label={item.watchlisted ? t('mediaPlayerPage.removeFromWatchlist') : t('mediaPlayerPage.addToWatchlist')}
            className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10"
        >
            {item.watchlisted ? <BookmarkCheck className="h-4 w-4" /> : <Bookmark className="h-4 w-4" />}
            <span className="media-details-action-label">
                {phoneUi
                    ? t('mediaPlayerPage.navWatchlist')
                    : (item.watchlisted ? t('mediaPlayerPage.removeFromWatchlist') : t('mediaPlayerPage.addToWatchlist'))}
            </span>
        </TvButton>
    ) : null;
    const [wtChoiceOpen, setWtChoiceOpen] = useState(false);
    const watchTogetherChip = item
        && onWatchTogether
        && isWatchTogetherAvailable()
        && (item.type === 'movie' || item.type === 'episode')
        && !isMusicPlayerItem(item)
        ? (
            <>
            <TvButton
                type="button"
                data-tv-item="1"
                data-tv-action="1"
                data-tv-key={`watch-together:${item.ratingKey}`}
                onClick={() => setWtChoiceOpen(true)}
                disabled={playing || playbackActive}
                title={t('mediaPlayerPage.watchTogether')}
                aria-label={t('mediaPlayerPage.watchTogether')}
                className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10 disabled:opacity-50"
            >
                <Users className="h-4 w-4" />
                <span className="media-details-action-label">{t('mediaPlayerPage.watchTogether')}</span>
            </TvButton>
            {wtChoiceOpen ? (
                <WatchTogetherChoice
                    item={item}
                    onClose={() => setWtChoiceOpen(false)}
                    onHost={() => { setWtChoiceOpen(false); onWatchTogether(item); }}
                    onJoin={() => {
                        setWtChoiceOpen(false);
                        try {
                            window.history.pushState({}, '', `${PLAYER_APP_BASE}/watch-together/join`);
                            window.dispatchEvent(new Event(PLAYER_NAVIGATE_EVENT));
                        } catch {
                            /* ignore */
                        }
                    }}
                />
            ) : null}
            </>
        ) : null;
    const [rateOpen, setRateOpen] = useState(false);
    const rateStars = Math.max(0, Math.min(5, Math.round(Number(item?.userRating || 0) / 2)));
    const rateItem = async (stars: number) => {
        if (!item) return;
        setRateOpen(false);
        if (kotlinWrites) { void kotlinWriteEvent({ type: 'rate', stars }); return; }
        try {
            await setMediaPlayerRating(item.ratingKey, stars * 2, item.serverId);
            setItem({ ...item, userRating: stars * 2 });
            onToast?.(stars ? t('mediaPlayerPage.ratingSaved') : t('mediaPlayerPage.ratingCleared'));
        } catch {
            onToast?.(t('mediaPlayerPage.actionError'), 'error');
        }
    };
    const rateChip = item && (item.type === 'movie' || item.type === 'show' || item.type === 'episode' || item.type === 'season') ? (
        <>
            <TvButton
                type="button"
                data-tv-item="1"
                data-tv-action="1"
                data-tv-key={`rate:${item.ratingKey}`}
                onClick={() => setRateOpen(true)}
                title={t('mediaPlayerPage.rate')}
                aria-label={t('mediaPlayerPage.rate')}
                className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10"
            >
                <Star className={`h-4 w-4${rateStars ? ' fill-plex text-plex' : ''}`} />
                <span className="media-details-action-label">{t('mediaPlayerPage.rate')}</span>
            </TvButton>
            {rateOpen && typeof document !== 'undefined' ? createPortal(
                <div
                    className="fixed inset-0 z-[3500] flex items-end bg-black/60"
                    data-player-mobile-context="1"
                    onClick={(event) => { if (event.target === event.currentTarget) setRateOpen(false); }}
                >
                    <div
                        className="player-mobile-context-modal flex w-full flex-col items-center rounded-t-[1.75rem] bg-black px-6 pb-[max(1.25rem,env(safe-area-inset-bottom))] pt-3"
                        {...createSheetSwipe(() => setRateOpen(false))}
                    >
                        <span className="mb-4 h-1 w-11 rounded-full bg-white/35" />
                        <p className="mb-4 text-[1.1rem] font-bold text-white">{item.title}</p>
                        <div className="flex items-center gap-2">
                            {[1, 2, 3, 4, 5].map((star) => (
                                <button key={star} type="button" aria-label={`${star}`} className="p-1.5" onClick={() => { void rateItem(star); }}>
                                    <Star className={`h-9 w-9 ${rateStars >= star ? 'fill-plex text-plex' : 'text-white/40'}`} />
                                </button>
                            ))}
                        </div>
                        {rateStars > 0 ? (
                            <button type="button" className="mt-4 px-4 py-2 text-sm font-semibold text-white/65" onClick={() => { void rateItem(0); }}>
                                {t('mediaPlayerPage.clearRating')}
                            </button>
                        ) : null}
                    </div>
                </div>,
                document.body,
            ) : null}
        </>
    ) : null;
    const tvTrailerButton = isTvShell && trailer && item ? (
        <TvButton
            type="button"
            data-tv-item="1"
            data-tv-action="1"
            data-tv-trailer="1"
            data-tv-key={`trailer-label:${item.ratingKey}`}
            onClick={openTrailer}
            disabled={playing || playbackActive}
            title={t('mediaPlayerPage.trailer')}
            aria-label={t('mediaPlayerPage.trailer')}
            className="inline-flex h-11 items-center justify-center gap-2 rounded-xl border border-white/25 bg-white/10 px-4 text-sm font-bold text-white transition-colors hover:bg-white/16 disabled:opacity-50"
        >
            <Film className="h-5 w-5" />
        </TvButton>
    ) : null;
    const shuffleChip = canShuffle && item ? (
        <TvButton
            type="button"
            data-tv-item="1"
            data-tv-action="1"
            data-tv-key={`shuffle:${item.ratingKey}`}
            onClick={onShufflePress}
            disabled={playing || playbackActive}
            title={t('mediaPlayerPage.shuffle')}
            aria-label={t('mediaPlayerPage.shuffle')}
            className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10 disabled:opacity-50"
        >
            <Shuffle className="h-4 w-4" />
            <span className="media-details-action-label">{t('mediaPlayerPage.shuffle')}</span>
        </TvButton>
    ) : null;

    // Music radio: a mix seeded by this artist, album or track (Plex's sonic analysis and similar artists).
    const [radioBusy, setRadioBusy] = useState(false);
    const onRadioPress = async () => {
        if (!item?.ratingKey || radioBusy) return;
        setRadioBusy(true);
        try {
            const queue = await fetchMusicRadio(item.ratingKey, item.serverId || serverId);
            if (!queue.length) {
                onToast?.(t('mediaPlayerPage.radioEmpty'), 'error');
                return;
            }
            onPlay(queue[0], { queue, skipResume: true, offsetMs: 0 });
        } catch {
            onToast?.(t('mediaPlayerPage.radioEmpty'), 'error');
        } finally {
            setRadioBusy(false);
        }
    };
    const radioChip = item && (item.type === 'artist' || item.type === 'album' || item.type === 'track') ? (
        <TvButton
            type="button"
            data-tv-item="1"
            data-tv-action="1"
            data-tv-key={`radio:${item.ratingKey}`}
            onClick={() => { void onRadioPress(); }}
            disabled={playing || playbackActive || radioBusy}
            title={t('mediaPlayerPage.radio')}
            aria-label={t('mediaPlayerPage.radio')}
            className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10 disabled:opacity-50"
        >
            {radioBusy ? <Loader2 className="h-4 w-4 animate-spin" /> : <Radio className="h-4 w-4" />}
            <span className="media-details-action-label">{t('mediaPlayerPage.radio')}</span>
        </TvButton>
    ) : null;

    useEffect(() => {
        if (!versionPickerOpen) return undefined;
        const close = () => setVersionPickerOpen(false);
        window.addEventListener('smp-tv-overlay-close', close);
        const focusId = window.setTimeout(() => {
            document.querySelector<HTMLElement>('[data-tv-version-primary="1"]')?.focus();
        }, 40);
        return () => {
            window.removeEventListener('smp-tv-overlay-close', close);
            window.clearTimeout(focusId);
        };
    }, [versionPickerOpen]);

    // A new title resets the image state. The same title re-rendering with full details
    // (often a slightly different thumb / art URL) must not: hiding the poster and backdrop
    // again is what made the page load, then visibly load a second time.
    const imageStateKeyRef = useRef('');
    const surfaceTitleRef = useRef('');
    useEffect(() => {
        const key = String(item?.ratingKey || '');
        const sameTitle = key && key === imageStateKeyRef.current;
        imageStateKeyRef.current = key;
        if (sameTitle) {
            setPosterFailed(false);
            setPhonePosterFailed(false);
            setBackdropFailed(false);
            return;
        }
        setPosterReady(false);
        setPosterFailed(false);
        setPhonePosterFailed(false);
        setBackdropReady(false);
        setBackdropFailed(false);
    }, [item?.ratingKey, item?.thumb, item?.art]);

    useLayoutEffect(() => {
        const place = () => {
            if (isTvShell) pinTvDetailsTop();
            const root = document.querySelector<HTMLElement>('[data-tv-details="1"]');
            const anchor = root?.querySelector<HTMLElement>('[data-tv-fade-anchor="1"]');
            const backdrop = root?.querySelector<HTMLElement>('.media-details-hero-backdrop');
            if (!root || !anchor || !backdrop) return;
            const zoom = readRectZoom();
            // Solid colour begins at the title so the synopsis sits on the page, not the still.
            const extra = isTvShell ? 0 : -8;
            const edgeTop = anchor.getBoundingClientRect().top;
            const backdropHeight = backdrop.getBoundingClientRect().height / zoom;
            let fadePx = Math.max(0, Math.round(
                (edgeTop - backdrop.getBoundingClientRect().top) / zoom,
            ) + extra);
            if (!isTvShell && backdropHeight > 0) {
                fadePx = Math.min(fadePx, Math.round(backdropHeight * 0.92));
            }
            const fade = `${fadePx}px`;
            root.style.setProperty('--tv-backdrop-fade-end', fade);
            backdrop.style.setProperty('--tv-backdrop-fade-end', fade);
        };
        place();
        const frame = window.requestAnimationFrame(place);
        const timer = window.setTimeout(place, 120);
        const content = document.querySelector('[data-tv-details="1"] .media-details-hero-content');
        const observer = content ? new ResizeObserver(() => place()) : null;
        if (content) observer.observe(content);
        window.addEventListener('resize', place);
        return () => {
            window.cancelAnimationFrame(frame);
            window.clearTimeout(timer);
            observer?.disconnect();
            window.removeEventListener('resize', place);
        };
    }, [isTvShell, item?.ratingKey, item?.summary, item?.title, backdropReady, posterReady]);

    const onHeldWatchedChange = (row: PlayerItem, watched: boolean) => {
        if (item && row.ratingKey === item.ratingKey) {
            onWatchedChange(row, watched);
            return;
        }
        setChildren((prev) => prev.map((entry) => (
            entry.ratingKey === row.ratingKey ? { ...entry, watched, viewOffsetMs: watched ? 0 : entry.viewOffsetMs } : entry
        )));
        setExtras((prev) => prev.map((entry) => (
            entry.ratingKey === row.ratingKey ? { ...entry, watched, viewOffsetMs: watched ? 0 : entry.viewOffsetMs } : entry
        )));
        setHeldMenuItem((prev) => (prev && prev.ratingKey === row.ratingKey ? { ...prev, watched, viewOffsetMs: watched ? 0 : prev.viewOffsetMs } : prev));
    };

    useEffect(() => {
        if (!isTvShell) return undefined;
        const onOpen = (event: Event) => {
            const detail = (event as CustomEvent).detail || {};
            if (detail.handled) return;
            const poster = detail.poster as HTMLElement | undefined;
            const key = String(detail.ratingKey || '');
            const root = document.querySelector('[data-tv-details="1"]');
            if (!poster || !key || !root?.contains(poster)) return;
            // Episode pages build their row from the season (seasonEpisodes), not `children`
            // (an episode has none) — without them a long-press on an episode card did nothing.
            const row = [...children, ...seasonEpisodes, ...extras].find((entry) => String(entry.ratingKey) === key);
            if (!row) return;
            detail.handled = true;
            setHeldMenuItem(applyRememberedProgress(row));
            setHeldMenuToken((n) => n + 1);
        };
        window.addEventListener('smp-tv-poster-menu', onOpen);
        return () => window.removeEventListener('smp-tv-poster-menu', onOpen);
    }, [isTvShell, children, seasonEpisodes, extras]);

    useEffect(() => {
        if (!heldMenuToken || !heldMenuItem) return undefined;
        const id = window.setTimeout(() => heldMenuRef.current?.openAt(), 30);
        return () => window.clearTimeout(id);
    }, [heldMenuToken, heldMenuItem]);

    useEffect(() => {
        if (!isTvShell || !item?.ratingKey) return undefined;
        if (item.type !== 'season' && item.type !== 'episode') return undefined;
        const episodeRows = item.type === 'episode'
            ? seasonEpisodes
            : children.filter((row) => row.type === 'episode');
        if (!episodeRows.length) return undefined;
        // Re-run when the season list arrives — entry focus often started before
        // episode buttons existed (Continue Watching → episode hub).
        if (seasonEntryFocusKey.current === `${item.ratingKey}:${episodeRows.length}`) return undefined;
        seasonEntryFocusKey.current = `${item.ratingKey}:${episodeRows.length}`;
        focusSeasonEpisodeWhenReady();
        return undefined;
    }, [isTvShell, item?.ratingKey, item?.type, children, seasonEpisodes]);

    useEffect(() => {
        if (!isTvShell || !item?.canPlay || item.type === 'season' || item.type === 'episode') return undefined;
        if (hasRememberedTvFocus()) return undefined;
        let tries = 12;
        const tick = () => {
            const play = document.querySelector<HTMLElement>('[data-tv-play="1"]');
            if (play) {
                play.focus({ preventScroll: true });
                pinTvDetailsTop();
                return;
            }
            if (tries-- <= 0) return;
            window.setTimeout(tick, 40);
        };
        const id = window.requestAnimationFrame(tick);
        return () => window.cancelAnimationFrame(id);
    }, [isTvShell, item?.ratingKey, item?.canPlay]);

    useEffect(() => {
        if (!item?.ratingKey) return undefined;
        const posterSampleUrl = plexImageUrl(item.thumb, 160, 240, { quality: 40 });
        const url = homeHandoff?.url || plexBackdropUrl(item.art || item.thumb);
        if (!posterSampleUrl && !url) return undefined;
        let cancelled = false;
        let framed = false;
        // Movie / show pages tint here. Season and episode pages swap backdrops per
        // episode, so their tint follows episodeHubBackdropUrl in its own effect.
        const tvTint = isTvShell
            && settings.detailsArtworkTint
            && (item.type === 'movie' || item.type === 'show');
        // A colour sampled on an earlier visit paints now; the floor only when there is none.
        // Full details for the title already on screen keep its colour until re-sampled,
        // instead of flashing back to the floor.
        // Phones follow the same "Match page colour to artwork" setting (off = plain page).
        const phoneTintOff = phoneUi && !settings.detailsArtworkTint;
        const knownSurface = (tvTint || (!isTvShell && !phoneTintOff)) ? peekSurfaceColor(url || posterSampleUrl) : null;
        const sameTitle = surfaceTitleRef.current === String(item.ratingKey);
        surfaceTitleRef.current = String(item.ratingKey);
        if (handoffSurface) {
            // Home's fade was already this colour: carry it over rather than re-sample a
            // slightly different one a moment after the page opens.
            applyTvDetailsSurface(handoffSurface, true);
        } else if (knownSurface || !sameTitle) {
            applyTvDetailsSurface(knownSurface || (isTvShell ? TV_FLOOR_RGB : DEFAULT_BACKDROP_SURFACE_RGB), tvTint);
        }
        const artUrl = url;
        const frameArt = (position: string) => {
            if (cancelled || framed) return;
            framed = true;
            const node = document.querySelector<HTMLElement>('[data-tv-details="1"]');
            node?.style.setProperty('--tv-backdrop-position', position);
            node?.querySelector('.media-details-hero-backdrop')?.classList.add('is-framed');
            sampleWhenFramed(position);
        };
        const sampleSurface = async (position: string) => {
            const node = document.querySelector<HTMLElement>('[data-tv-details="1"]');
            const backdrop = node?.querySelector<HTMLElement>('.media-details-hero-backdrop');
            const sampleUrl = artUrl || posterSampleUrl;
            const frame = backdrop && backdrop.clientWidth > 2 && backdrop.clientHeight > 2
                ? { width: backdrop.clientWidth, height: backdrop.clientHeight, position }
                : undefined;
            const fromArt = await sampleBackdropSurfaceColor(sampleUrl, frame);
            if (!cancelled && fromArt) {
                applyTvDetailsSurface(fromArt, tvTint);
                return;
            }
            if (posterSampleUrl) {
                const fromPoster = await samplePosterSurfaceColor(posterSampleUrl);
                if (!cancelled && fromPoster) applyTvDetailsSurface(fromPoster, tvTint);
            }
        };
        const sampleWhenFramed = (position: string) => {
            // TV with the artwork tint off stays on the black floor: nothing to sample.
            if (isTvShell && (!tvTint || handoffSurface)) return;
            if (phoneTintOff) return;
            let tries = 16;
            const tick = () => {
                if (cancelled) return;
                const backdrop = document.querySelector<HTMLElement>('.media-details-hero-backdrop');
                if (backdrop && backdrop.clientWidth > 2 && backdrop.clientHeight > 2) {
                    void sampleSurface(position);
                    return;
                }
                if (tries-- <= 0) {
                    void sampleSurface(position);
                    return;
                }
                window.requestAnimationFrame(tick);
            };
            tick();
        };
        const phone = isPhoneDetailsUi();
        const fallback = isTvShell ? '58% 20%' : (phone ? '50% 18%' : '50% 46%');
        const timer = window.setTimeout(() => frameArt(fallback), 280);
        if (artUrl) {
            void resolveImageFocalPoint(artUrl).then((focal) => {
                window.clearTimeout(timer);
                const position = isTvShell
                    ? formatTvDetailsBackdropPosition(focal)
                    : phone
                        ? `${Math.min(60, Math.max(40, focal.x))}% 18%`
                        : formatWebDetailsBackdropPosition(focal);
                frameArt(position);
            });
        } else {
            window.clearTimeout(timer);
            frameArt(fallback);
        }
        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
    }, [isTvShell, item?.ratingKey, item?.type, item?.art, item?.thumb, settings.detailsArtworkTint, homeHandoff, handoffSurface]);

    // Before the first paint: frame the art and paint any known page colour, so neither
    // shifts in after the images load (the async effect above only refines them).
    useLayoutEffect(() => {
        if (!item?.ratingKey) return;
        const artUrl = homeHandoff?.url || plexBackdropUrl(item.art || item.thumb);
        const focal = peekImageFocalPoint(artUrl);
        const node = document.querySelector<HTMLElement>('[data-tv-details="1"]');
        if (focal && node) {
            const phone = isPhoneDetailsUi();
            const position = isTvShell
                ? formatTvDetailsBackdropPosition(focal)
                : phone
                    ? `${Math.min(60, Math.max(40, focal.x))}% 18%`
                    : formatWebDetailsBackdropPosition(focal);
            node.style.setProperty('--tv-backdrop-position', position);
            node.querySelector('.media-details-hero-backdrop')?.classList.add('is-framed');
        }
        const tvTint = isTvShell && settings.detailsArtworkTint && (item.type === 'movie' || item.type === 'show');
        const known = (tvTint || (!isTvShell && !(phoneUi && !settings.detailsArtworkTint)))
            ? peekSurfaceColor(artUrl || plexImageUrl(item.thumb, 160, 240, { quality: 40 }))
            : null;
        if (handoffSurface) applyTvDetailsSurface(handoffSurface, true);
        else if (known) applyTvDetailsSurface(known, tvTint);
    }, [isTvShell, item?.ratingKey, item?.type, item?.art, item?.thumb, settings.detailsArtworkTint, homeHandoff, handoffSurface]);

    useEffect(() => () => {
        clearTvDetailsSurface();
    }, []);

    const episodeHubBackdropUrl = useMemo(() => {
        if (!isTvShell || !item || (item.type !== 'episode' && item.type !== 'season')) return '';
        const rows = item.type === 'episode' && seasonEpisodes.length
            ? seasonEpisodes
            : children.filter((row) => row.type === 'episode');
        const spotlightRow = rows.find((row) => String(row.ratingKey) === String(spotlightKey)) || null;
        const hub = (
            (spotlightDetail && String(spotlightDetail.ratingKey) === String(spotlightKey) ? spotlightDetail : null)
            || spotlightRow
            || (item.type === 'episode' ? item : null)
        ) || item;
        if (homeHandoff && String(hub.ratingKey) === String(item.ratingKey)) return homeHandoff.url;
        return plexBackdropUrl(hub.art || hub.thumb || item.art || item.thumb) || '';
    }, [isTvShell, item, seasonEpisodes, children, spotlightKey, spotlightDetail, homeHandoff]);

    useEffect(() => {
        if (!episodeHubBackdropUrl) return;
        if (episodeHubBackdropUrl === hubArtCurrentRef.current) return;
        if (!hubArtCurrentRef.current) {
            setHubArtFront(episodeHubBackdropUrl);
            setHubArtBack('');
            hubArtFrontOnRef.current = true;
            setHubArtFrontOn(true);
            hubArtCurrentRef.current = episodeHubBackdropUrl;
            hubArtPendingRef.current = '';
            setBackdropReady(true);
            setBackdropFailed(false);
            return;
        }
        hubArtPendingRef.current = episodeHubBackdropUrl;
        const img = new Image();
        img.onload = () => {
            if (hubArtPendingRef.current !== episodeHubBackdropUrl) return;
            if (hubArtFrontOnRef.current) {
                setHubArtBack(episodeHubBackdropUrl);
                hubArtFrontOnRef.current = false;
                setHubArtFrontOn(false);
            } else {
                setHubArtFront(episodeHubBackdropUrl);
                hubArtFrontOnRef.current = true;
                setHubArtFrontOn(true);
            }
            hubArtCurrentRef.current = episodeHubBackdropUrl;
            setBackdropReady(true);
            setBackdropFailed(false);
        };
        img.onerror = () => {
            if (hubArtPendingRef.current !== episodeHubBackdropUrl) return;
            hubArtPendingRef.current = '';
            setBackdropFailed(true);
        };
        img.src = episodeHubBackdropUrl;
    }, [episodeHubBackdropUrl]);

    // Season / episode pages: the backdrop follows the spotlighted episode, so the
    // artwork tint follows it too. Short delay so scrolling episodes does not resample each step.
    useEffect(() => {
        if (!isTvShell || !settings.detailsArtworkTint || !episodeHubBackdropUrl) return undefined;
        if (handoffSurface && episodeHubBackdropUrl === homeHandoff?.url) {
            applyTvDetailsSurface(handoffSurface, true);
            return undefined;
        }
        let cancelled = false;
        const timer = window.setTimeout(() => {
            const node = document.querySelector<HTMLElement>('[data-tv-details="1"]');
            const backdrop = node?.querySelector<HTMLElement>('.media-details-hero-backdrop');
            const position = node?.style.getPropertyValue('--tv-backdrop-position') || undefined;
            const frame = backdrop && backdrop.clientWidth > 2 && backdrop.clientHeight > 2
                ? { width: backdrop.clientWidth, height: backdrop.clientHeight, position }
                : undefined;
            void sampleBackdropSurfaceColor(episodeHubBackdropUrl, frame).then((rgb) => {
                if (!cancelled && rgb) applyTvDetailsSurface(rgb, true);
            });
        }, 350);
        return () => {
            cancelled = true;
            window.clearTimeout(timer);
        };
    }, [isTvShell, settings.detailsArtworkTint, episodeHubBackdropUrl, homeHandoff, handoffSurface]);

    episodeCardActions.current = { spotlight: queueTvSpotlight, play: playEpisodeTile };

    // Movie / show pages on Android TV with the native Home on: the native view keeps the backdrop picture
    // (already on screen from Home) and the page's own scrims draw over it.
    const nativeArt = isTvShell && !!item
        && (item.type === 'movie' || item.type === 'show' || item.type === 'episode' || item.type === 'season')
        && readPerfFlags().nativeHome && isNativeHomeSupported()
        ? (episodeHubBackdropUrl || homeHandoff?.url || plexBackdropUrl(item.art || item.thumb) || '')
        : '';
    const nativeBackdrop = nativeArt ? nativeAbsoluteUrl(nativeArt) : '';
    const nativeOn = !!nativeBackdrop;
    // Movie page drawn by the shared page container (smpNativeScreens=item): the old native overlays stay out of the way.
    const nativeItemPage = nativeOn && isTvShell && !!item && (item.type === 'movie' || item.type === 'show' || item.type === 'episode' || item.type === 'season') && !loading && nativeScreenOn('item');
    const nativeUrlRef = useRef(nativeBackdrop);
    nativeUrlRef.current = nativeBackdrop;
    const nativeEnteredRef = useRef(false);
    const nativeTintRef = useRef(settings.detailsArtworkTint);
    nativeTintRef.current = settings.detailsArtworkTint;
    const nativeCinematicRef = useRef(settings.cinematicIntro);
    nativeCinematicRef.current = settings.cinematicIntro;
    const nativeSurface = () => {
        const root = document.querySelector<HTMLElement>('[data-tv-details="1"]');
        return (root && getComputedStyle(root).getPropertyValue('--tv-details-surface').trim()) || TV_FLOOR_RGB;
    };
    useEffect(() => {
        if (!nativeOn) return undefined;
        let cancelled = false;
        let frame = 0;
        let scroller: HTMLElement | null = null;
        const heroOf = () => document.querySelector<HTMLElement>('[data-tv-details="1"] .media-details-hero-backdrop');
        const sendScroll = () => {
            frame = 0;
            const rect = heroOf()?.getBoundingClientRect();
            if (!rect || rect.height < 2) return;
            // The picture box is one screen tall: its top edge, in screen heights, is how far the page has scrolled.
            nativeDetailsScroll(rect.top / rect.height, rect.height);
        };
        const onScroll = () => {
            if (!frame) frame = window.requestAnimationFrame(sendScroll);
        };
        // Native draws Home's fade (gradients + colour); the page's own scrims would double it. With the tint on the
        // colour comes from the picture, and the page takes it for everything below.
        document.documentElement.dataset.nativeFade = '1';
        const offSurface = onNativeHomeEvent('detailsSurface', (data) => {
            const rgb = String(data.rowId || '').trim();
            if (!rgb || !nativeTintRef.current) return;
            const root = document.querySelector<HTMLElement>('[data-tv-details="1"]');
            root?.style.setProperty('--tv-details-surface', rgb);
            root?.querySelector<HTMLElement>('.media-details-hero-backdrop')?.style.setProperty('--tv-details-surface', rgb);
            document.getElementById(PLAYER_SCROLL_ID)?.style.setProperty('--tv-details-surface', rgb);
        });
        // See through to the native picture from the first frame (the page used to paint its own colour first).
        setNativeHomeStageClear(true, '[data-tv-details="1"]');
        void (async () => {
            const ok = await nativeDetailsEnter(nativeUrlRef.current, nativeSurface(), nativeTintRef.current, true, nativeCinematicRef.current);
            if (cancelled) return;
            if (!ok) {
                setNativeHomeStageClear(false);
                // No native picture after all: the page's own floor colour comes back under the hero.
                delete document.documentElement.dataset.nativeFade;
                return;
            }
            nativeEnteredRef.current = true;
            setNativeHomeStageClear(true, '[data-tv-details="1"]');
            heroOf()?.style.setProperty('background', 'transparent', 'important');
            scroller = document.getElementById(PLAYER_SCROLL_ID);
            scroller?.addEventListener('scroll', onScroll, { passive: true });
            window.addEventListener('scroll', onScroll, { passive: true });
            sendScroll();
        })();
        return () => {
            cancelled = true;
            offSurface();
            delete document.documentElement.dataset.nativeFade;
            nativeEnteredRef.current = false;
            if (frame) window.cancelAnimationFrame(frame);
            scroller?.removeEventListener('scroll', onScroll);
            window.removeEventListener('scroll', onScroll);
            // Back to Home: keep the picture up until Home claims the native view (it cancels this), not 160 ms.
            const here = String(window.location.pathname || '').replace(/\/+$/, '') || '/';
            nativeDetailsLeave(repaintTvDetailsSurface, here === PLAYER_APP_BASE || here === '/' ? 1800 : 160);
        };
    }, [nativeOn]);
    // Back from the player: the native view may have been hidden while it played. Put the picture back (no focus
    // change, no intro) so the page is never left on its plain dark floor.
    useEffect(() => {
        if (!nativeOn) return undefined;
        const timers: number[] = [];
        const onReturned = () => {
            timers.forEach((id) => window.clearTimeout(id));
            timers.length = 0;
            [120, 700, 1600].forEach((ms) => timers.push(window.setTimeout(() => {
                if (!nativeUrlRef.current || !nativeEnteredRef.current) return;
                if (document.documentElement.getAttribute('data-native-player-open') === '1') return;
                void nativeDetailsEnter(nativeUrlRef.current, nativeSurface(), nativeTintRef.current, false).then((ok) => {
                    if (ok) setNativeHomeStageClear(true, '[data-tv-details="1"]');
                });
            }, ms)));
        };
        window.addEventListener('smp-native-player-returned', onReturned);
        return () => {
            window.removeEventListener('smp-native-player-returned', onReturned);
            timers.forEach((id) => window.clearTimeout(id));
        };
    }, [nativeOn]);
    // Another episode took the spotlight: the native picture cross-fades to its art.
    useEffect(() => {
        if (!nativeOn || !nativeEnteredRef.current) return;
        // Backdrop only: taking the remote here pulled focus off the native episode rail (it landed on "Show").
        void nativeDetailsEnter(nativeBackdrop, nativeSurface(), nativeTintRef.current, false);
    }, [nativeBackdrop]);
    if (loading && !hasDetailsHero(item)) {
        if (isTvShell) {
            const kind = item?.type || '';
            return (
                <div
                    className="media-details-page"
                    data-tv-details="1"
                    data-tv-kind={kind}
                    aria-busy="true"
                    aria-label={t('mediaPlayerPage.loading')}
                >
                    {kind === 'episode' || kind === 'season' ? (
                        <TvEpisodeRailSkeleton label={t('mediaPlayerPage.loading')} />
                    ) : null}
                </div>
            );
        }
        return <DetailsHeroSkeleton label={t('mediaPlayerPage.loading')} />;
    }

    if (error || !item) {
        if (isTvShell) {
            return (
                <PlayerTvStatusPanel
                    title={error || t('mediaPlayerPage.loadError')}
                    onRetry={() => {
                        setError(null);
                        setLoading(true);
                        setReloadToken((n) => n + 1);
                    }}
                    onBack={onBack}
                />
            );
        }
        return (
            <div className="flex flex-col gap-4">
                <button type="button" onClick={onBack} className="player-page-back inline-flex items-center gap-2 text-sm font-bold text-muted hover:text-text">
                    <ArrowLeft className="h-4 w-4" />
                    {t('mediaPlayerPage.back')}
                </button>
                <p className="font-bold text-text">{error || t('mediaPlayerPage.loadError')}</p>
            </div>
        );
    }

    const musicItem = isMusicPlayerItem(item);
    const posterWidth = musicItem ? 480 : item.type === 'episode' ? 640 : 480;
    const posterHeight = musicItem ? 480 : item.type === 'episode' ? 360 : 720;
    const posterUrl = resizePlexArtUrl(plexImageUrl(
        item.thumb,
        posterWidth,
        posterHeight,
        { quality: 70 },
    ), posterWidth, posterHeight);
    const logoUrl = plexLogoUrl(item.logo);
    const logoPending = Boolean(logoUrl) && !logoReady && !logoFailed;
    const showLogo = Boolean(logoUrl) && !logoFailed && logoReady;
    const preplayUi = phoneUi || isTvShell;
    const isBillboardTitle = !musicItem && (
        item.type === 'movie' || item.type === 'show' || item.type === 'season' || item.type === 'episode'
    );
    const showMissingPoster = !loading && (!posterUrl || posterFailed);
    const showPosterPulse = !showMissingPoster && (!posterReady || posterFailed || !posterUrl);
    const isEpisodeGrid = children.some((row) => row.type === 'episode');
    const musicTracks = children.filter((row) => row.type === 'track');
    const musicAlbums = children.filter((row) => row.type === 'album');
    // Same rail width as Home — related used raw gridSize and looked smaller on TV.
    const railPosterDensity = homeRailPosterDensity(gridSize);
    const musicPosterDensity = railPosterDensity;
    const tvEpisodeRows = isTvShell && item.type === 'episode' && seasonEpisodes.length
        ? seasonEpisodes
        : children.filter((row) => row.type === 'episode');
    const showTvEpisodeSkeletons = isTvShell
        && !tvEpisodeRows.length
        && (
            (item.type === 'episode' && !seasonEpisodesReady)
            || (item.type === 'season' && loading)
        );
    const spotlightRow = tvEpisodeRows.find((row) => String(row.ratingKey) === String(spotlightKey)) || null;
    const hubItem = (
        isTvShell && (item.type === 'episode' || item.type === 'season')
            ? ((spotlightDetail && String(spotlightDetail.ratingKey) === String(spotlightKey) ? spotlightDetail : null)
                || spotlightRow
                || (item.type === 'episode' ? item : null))
            : item
    ) || item;
    const isEpisodeHub = isTvShell && (item.type === 'episode' || item.type === 'season');
    /** What the watched button marks: the focused episode on TV episode / season pages. */
    const watchedTarget = isEpisodeHub && hubItem.type === 'episode' ? hubItem : item;
    // Phones: the title's Plex Square Art as the cover background, the normal background when it has none.
    const phoneSquareUrl = !isTvShell && isPhoneDetailsUi() && item.squareArt ? plexSquareArtUrl(item.squareArt) : '';
    const backdropUrl = phoneSquareUrl || episodeHubBackdropUrl || homeHandoff?.url || plexBackdropUrl(item.art || item.thumb);
    const hubTechPills = isTvShell && (item.type === 'episode' || item.type === 'season')
        ? episodeTechPills(hubItem)
        : [];
    const hubTrackChips = isTvShell && (item.type === 'episode' || item.type === 'season')
        ? episodeTrackChips(hubItem, {
            audioLanguage: settings.audioLanguage,
            subtitleMode: settings.subtitleMode,
            burnSubtitles: settings.burnSubtitles,
        })
        : null;
    /** TV movie pages: the same file / track pills as episode pages, at the end of the Watch row. */
    const movieTechPills = isTvShell && item.type === 'movie' ? episodeTechPills(item) : [];
    // What this page will play: the audio / subtitle chosen here (Plex's selection by default).
    const movieTrackChips = movieTechPills.length
        ? trackChipLabels(
            audioTrackOptions.find((row) => String(row.id) === String(audioStreamId)) || audioTrackOptions[0] || null,
            subtitleTrackOptions.find((row) => String(row.id) === String(subtitleStreamId)) || null,
        )
        : null;
    const hubSpoilerHidden = hideEpisodeSpoilers(settings, hubItem.type === 'episode' ? hubItem : null);
    const hubSummary = hubSpoilerHidden
        ? t('mediaPlayerPage.spoilerSummaryHidden')
        : (isTvShell && (item.type === 'episode' || item.type === 'season')
            ? (hubItem.type === 'episode' ? String(hubItem.summary || '') : '')
            : String(hubItem.summary || item.summary || ''));
    const hubGuestStars = (isTvShell && (item.type === 'episode' || item.type === 'season')
        ? hubItem.guestStars
        : item.guestStars) || [];
    const hubGuestNames = new Set(hubGuestStars.map((row) => String(row.name || '').toLowerCase()));
    const hubCastPeople = [
        ...hubGuestStars,
        ...((isTvShell && (item.type === 'episode' || item.type === 'season') ? hubItem.cast : item.cast) || [])
            .filter((row) => !hubGuestNames.has(String(row.name || '').toLowerCase())),
    ].filter((row) => row?.name);
    const canPlay = !!item.canPlay
        || item.type === 'show'
        || item.type === 'season'
        || item.type === 'album'
        || item.type === 'artist'
        || item.type === 'track'
        || !!onDeck;
    const playbackItem = applyRememberedProgress(item);
    const watchedLeaves = Number(item.viewedLeafCount || 0);
    const totalLeaves = Number(item.leafCount || 0);
    const showFullyWatched = item.watched || (totalLeaves > 0 && watchedLeaves >= totalLeaves);
    // Phones say Watch too, matching the TV app.
    const startLabel = (isTvShell || phoneUi) && !musicItem ? t('mediaPlayerPage.watch') : t('mediaPlayerPage.play');
    const playLabel = isTvShell && (item.type === 'episode' || item.type === 'season')
        ? (shouldOfferResume(applyRememberedProgress(tvHubPlayTarget()))
            ? t('mediaPlayerPage.resume')
            : startLabel)
        : item.type === 'show' || item.type === 'season'
            ? (!showFullyWatched && watchedLeaves > 0 ? t('mediaPlayerPage.resume') : startLabel)
            : (shouldOfferResume(playbackItem)
                ? t('mediaPlayerPage.resume')
                : startLabel);
    const playButtonClass = isTvShell
        ? 'inline-flex h-11 items-center justify-center gap-2 rounded-xl bg-plex px-4 text-sm font-bold text-zinc-950 transition-colors disabled:cursor-not-allowed disabled:opacity-50'
        : 'inline-flex h-11 items-center justify-center gap-2 rounded-xl bg-plex px-4 text-sm font-bold text-white shadow-lg shadow-plex/20 transition-colors hover:bg-plex-hover disabled:cursor-not-allowed disabled:opacity-50 max-md:w-full';
    const showStartFromBeginning = playLabel === t('mediaPlayerPage.resume');
    const startOverButtonClass = isTvShell
        ? 'inline-flex h-11 items-center justify-center gap-2 rounded-full border border-white/20 bg-white/5 px-4 text-sm font-bold text-white transition-colors disabled:cursor-not-allowed disabled:opacity-50'
        : 'inline-flex h-11 items-center justify-center gap-2 rounded-xl border border-white/15 bg-white/5 px-4 text-sm font-bold text-white transition-colors hover:border-plex/40 hover:bg-white/10 disabled:cursor-not-allowed disabled:opacity-50 max-md:w-full';
    const startOverButton = showStartFromBeginning ? (
        <TvButton
            type="button"
            data-tv-item="1"
            data-tv-action="1"
            data-tv-start-over="1"
            data-tv-key={`start-over:${item.ratingKey}`}
            onClick={onStartFromBeginning}
            disabled={playing || playbackActive}
            title={t('mediaPlayerPage.startFromBeginning')}
            aria-label={t('mediaPlayerPage.startFromBeginning')}
            className={startOverButtonClass}
        >
            <RotateCcw className={isTvShell || phoneUi ? 'h-5 w-5' : 'h-4 w-4'} />
            {isTvShell || phoneUi ? null : t('mediaPlayerPage.startFromBeginning')}
        </TvButton>
    ) : null;
    if (phoneUi) {
        const busy = playing || playbackActive;
        const isMedia = item.type === 'movie' || item.type === 'episode' || item.type === 'show' || item.type === 'season';
        setNativeDetailActions({
            play: canPlay && !busy ? onPlayPress : undefined,
            startover: showStartFromBeginning && !busy ? onStartFromBeginning : undefined,
            watchlist: item.type === 'movie' || item.type === 'show' ? () => { void onWatchlistPress(); } : undefined,
            watched: isMedia ? onWatchedPress : undefined,
            // The stars sheet is drawn natively over the native page; the web one is the fallback if native cannot open it.
            rate: isMedia ? () => {
                void nativePhoneDetailsSheet({ kind: 'stars', title: item.title, stars: rateStars, clearLabel: t('mediaPlayerPage.clearRating') })
                    .then((ok) => { if (!ok) setRateOpen(true); });
            } : undefined,
            rateSet: (stars: number) => { void rateItem(stars); },
            trailer: !isTvShell && trailer && !busy ? openTrailer : undefined,
        });
    }
    // The button says how much is left ("Resume • 23m left"), on phones, desktop and TV. On TV the
    // target follows the focused episode, same as the Resume decision above.
    const phonePlayTarget = isTvShell && (item.type === 'episode' || item.type === 'season')
        ? applyRememberedProgress(tvHubPlayTarget())
        : applyRememberedProgress(playTarget || playbackItem);
    const phoneLeft = playLabel === t('mediaPlayerPage.resume')
        ? formatPlayerDuration(remainingWatchMs(phonePlayTarget))
        : '';
    const phoneOnDeckCode = (phoneUi && (item.type === 'show' || item.type === 'season'))
        ? formatEpisodeCode(onDeck || phonePlayTarget)
        : '';
    const phonePlayLabel = phoneLeft
        ? (phoneOnDeckCode
            ? `${playLabel} ${phoneOnDeckCode} • ${phoneLeft} ${t('mediaPlayerPage.remaining')}`
            : `${playLabel} • ${phoneLeft} ${t('mediaPlayerPage.remaining')}`)
        : (phoneOnDeckCode ? `${playLabel} ${phoneOnDeckCode}` : playLabel);
    const actionPlayLabel = phonePlayLabel;
    // Plex-style progress ring that replaces the play triangle while there is something to resume.
    const resumeFraction = phoneLeft && Number(phonePlayTarget?.durationMs || 0) > 0
        ? Math.min(1, Math.max(0, Number(phonePlayTarget?.viewOffsetMs || 0) / Number(phonePlayTarget?.durationMs || 1)))
        : 0;
    const playIcon = resumeFraction > 0 ? (
        <svg className="h-4 w-4 -rotate-90" viewBox="0 0 20 20" aria-hidden="true">
            <circle cx="10" cy="10" r="8" fill="none" stroke="currentColor" strokeOpacity="0.3" strokeWidth="3" />
            <circle
                cx="10"
                cy="10"
                r="8"
                fill="none"
                stroke="currentColor"
                strokeWidth="3"
                strokeLinecap="round"
                strokeDasharray={`${(resumeFraction * 50.27).toFixed(2)} 50.27`}
            />
        </svg>
    ) : <Play className="h-4 w-4 fill-current" />;
    // Shadow mode (page model stage 1): the facts Kotlin's actionsFor needs, logged against the measured row. The page itself is unchanged.
    shadowActionsInput = isTvShell ? {
        type: item.type, canPlay: !!item.canPlay, onDeck: !!onDeck, watched: !!watchedTarget.watched, watchlisted: !!item.watchlisted,
        viewedLeafCount: watchedLeaves, leafCount: totalLeaves, itemWatched: !!item.watched,
        resumeOffered: playLabel === t('mediaPlayerPage.resume'),
        playTargetDurationMs: Number(phonePlayTarget?.durationMs || 0), playTargetViewOffsetMs: Number(phonePlayTarget?.viewOffsetMs || 0),
        hasTrailer: !!trailer, showPlaylists: !!settings.showPlaylists, watchTogetherAvailable: !!(onWatchTogether && isWatchTogetherAvailable() && !isMusicPlayerItem(item)),
        busy: !!(playing || playbackActive), tv: true, locale: readDiscoverUiLocale(),
    } : null;
    // Shadow mode (page model stage 3a): the facts Kotlin's play-request resolver needs, and what this page's own handlers would pass to onPlay.
    shadowPlayInput = isTvShell ? (() => {
        const webDecision = (action: 'play' | 'startOver' | 'shuffle') => {
            const d = resolvePlay(action);
            if (d.kind === 'pick') return { kind: 'pick' };
            return { kind: 'play', target: String(d.target.ratingKey || ''), opts: d.opts ? JSON.parse(JSON.stringify(d.opts)) : {} };
        };
        const target = tvHubPlayTarget();
        const saved = readVersionChoice(item);
        return {
            facts: {
                itemKey: String(item.ratingKey || ''), itemType: item.type, targetKey: String(target?.ratingKey || ''), targetType: target?.type || '',
                versionCount: versionChoices.length, savedVersion: saved == null ? null : saved, mediaIndex,
                audioStreamId: audioStreamId || '', subtitleStreamId: subtitleStreamId || '',
                playableType: item.type === 'movie' || item.type === 'episode',
            },
            web: { play: webDecision('play'), startOver: webDecision('startOver'), shuffle: webDecision('shuffle') },
        };
    })() : null;
    const actionWatchedLabel = item.watched ? t('mediaPlayerPage.markUnwatched') : t('mediaPlayerPage.markWatched');
    const actionPlaylistLabel = t('mediaPlayerPage.actionPlaylist');
    const phoneListEpisodes = phoneUi
        ? ((isEpisodeGrid ? children.filter((row) => row.type === 'episode') : null) || phoneSeasonEpisodes || [])
        : [];
    const genres = (item.genres || []).slice(0, 4);
    const episodeCode = formatEpisodeCode(item);
    const metaChips = [
        episodeCode ? { icon: null, label: episodeCode } : null,
        item.contentRating ? { icon: null, label: String(item.contentRating) } : null,
        // Full release date (orange when it is still to come), like the Home spotlight; year if no date.
        formatPlayerDate(item.originallyAvailableAt, locale)
            ? {
                icon: <Calendar className="h-3 w-3" />,
                label: isFuturePlayerDate(item.originallyAvailableAt)
                    ? t('mediaPlayerPage.releasingOn', { date: formatPlayerDate(item.originallyAvailableAt, locale) })
                    : formatPlayerDate(item.originallyAvailableAt, locale),
                accent: isFuturePlayerDate(item.originallyAvailableAt),
            }
            : (item.year ? { icon: <Calendar className="h-3 w-3" />, label: String(item.year) } : null),
        item.durationMs ? { icon: <Clock className="h-3 w-3" />, label: formatPlayerDuration(item.durationMs) } : null,
        (item.type === 'show' || item.type === 'season') && totalLeaves > 0
            ? { icon: null, label: t('mediaPlayerPage.episodeProgressValue', { watched: watchedLeaves, total: totalLeaves }) }
            : null,
        item.type === 'album' && musicTracks.length
            ? { icon: null, label: t(musicTracks.length === 1 ? 'mediaPlayerPage.trackCount' : 'mediaPlayerPage.trackCount_plural', { count: musicTracks.length }) }
            : null,
        item.type === 'artist' && musicAlbums.length
            ? { icon: null, label: t(musicAlbums.length === 1 ? 'mediaPlayerPage.albumCount' : 'mediaPlayerPage.albumCount_plural', { count: musicAlbums.length }) }
            : null,
        item.type === 'artist' && anniversaryLabel(musicAlbums, locale)
            ? { icon: null, label: anniversaryLabel(musicAlbums, locale) as string }
            : null,
        item.type === 'album' && anniversaryLabel([item], locale, true)
            ? { icon: null, label: anniversaryLabel([item], locale, true) as string }
            : null,
        // Active since: the year of the artist's earliest release in this library (Plex's own "first seen" date is when
        // Plex added the artist, not when they started).
        ...(item.type === 'artist' ? artistFactChips({
            ...artistFacts,
            activeSince: (() => {
                const years = musicAlbums.map((row) => Number(row.year) || 0).filter((y) => y > 1900);
                return years.length ? Math.min(...years) : undefined;
            })(),
        }, locale) : []),
        item.audienceRating ? { icon: <Star className="h-3.5 w-3.5 text-plex" />, label: String(item.audienceRating) } : null,
        item.commonSenseMedia?.ageLabel
            ? {
                icon: <CommonSenseMediaIcon />,
                label: item.commonSenseMedia.ageLabel,
                title: item.commonSenseMedia.oneLiner
                    || `Common Sense Media${item.commonSenseMedia.stars != null ? ` · ${item.commonSenseMedia.stars}/5` : ''}`,
            }
            : null,
        (() => {
            const hdrItem = (onDeck?.mediaInfo?.length ? onDeck : item);
            const badge = detectPlayerHdrLabel({
                mediaInfo: hdrItem?.mediaInfo,
                mediaIndex,
            });
            if (!badge) return null;
            return {
                icon: null,
                label: badge,
                title: playerHdrBadgeTitle(badge),
            };
        })(),
    ].filter(Boolean) as Array<{ icon: React.ReactNode; label: string; title?: string; accent?: boolean }>;
    type MetaChip = { icon: React.ReactNode; label: string; title?: string; accent?: boolean };
    // TV episode / season pages: the same pills as a show page, for the episode in focus.
    const hubMetaChips: MetaChip[] = isTvShell && (item.type === 'episode' || item.type === 'season')
        ? ([
            hubItem.type === 'episode'
                ? { icon: null, label: formatEpisodeCode(hubItem) || (hubItem.index != null ? `E${hubItem.index}` : '') }
                : null,
            (hubItem.contentRating || item.contentRating)
                ? { icon: null, label: String(hubItem.contentRating || item.contentRating) }
                : null,
            hubItem.type === 'episode'
                ? (formatPlayerDate(hubItem.originallyAvailableAt, locale)
                    ? { icon: <Calendar className="h-3 w-3" />, label: isFuturePlayerDate(hubItem.originallyAvailableAt) ? t('mediaPlayerPage.releasingOn', { date: formatPlayerDate(hubItem.originallyAvailableAt, locale) }) : formatPlayerDate(hubItem.originallyAvailableAt, locale), accent: isFuturePlayerDate(hubItem.originallyAvailableAt) }
                    : null)
                : (hubItem.year ? { icon: <Calendar className="h-3 w-3" />, label: String(hubItem.year) } : null),
            hubItem.durationMs ? { icon: <Clock className="h-3 w-3" />, label: formatPlayerDuration(hubItem.durationMs) } : null,
            hubItem.type === 'season' && totalLeaves > 0
                ? { icon: null, label: t('mediaPlayerPage.episodeProgressValue', { watched: watchedLeaves, total: totalLeaves }) }
                : null,
            hubItem.audienceRating ? { icon: <Star className="h-3.5 w-3.5 text-plex" />, label: String(hubItem.audienceRating) } : null,
            (() => {
                const csm = hubItem.commonSenseMedia?.ageLabel
                    ? hubItem.commonSenseMedia
                    : item.commonSenseMedia;
                if (!csm?.ageLabel) return null;
                return {
                    icon: <CommonSenseMediaIcon />,
                    label: csm.ageLabel,
                    title: csm.oneLiner
                        || `Common Sense Media${csm.stars != null ? ` · ${csm.stars}/5` : ''}`,
                };
            })(),
        ].filter((chip) => chip && chip.label) as MetaChip[])
        : [];
    const hubTmdbScore = hubItem.ratings?.tmdb?.percent != null ? `${hubItem.ratings.tmdb.percent}%` : null;
    const hubTvdbValue = hubItem.ratings?.tvdb?.value;
    const hubTvdbScore = hubTvdbValue == null
        ? null
        : (hubTvdbValue <= 10 ? hubTvdbValue.toFixed(1) : `${hubItem.ratings?.tvdb?.percent ?? Math.round(hubTvdbValue)}%`);
    const metaChipRow = (chips: MetaChip[], className = '') => (
        <div className={`player-meta-chips flex flex-wrap items-center gap-1.5${className ? ` ${className}` : ''}`}>
            {chips.map((chip) => (
                <div
                    key={chip.label}
                    title={chip.title}
                    className="player-meta-chip inline-flex h-7 items-center gap-1 rounded-md border border-white/10 bg-black/45 px-2 text-[11px] font-semibold leading-none text-white/85 backdrop-blur-md"
                >
                    {chip.icon ? (
                        <span className="player-meta-chip-icon inline-flex shrink-0 items-center justify-center">
                            {chip.icon}
                        </span>
                    ) : null}
                    <span className={chip.accent ? 'leading-none text-plex' : 'leading-none'}>{chip.label}</span>
                </div>
            ))}
        </div>
    );
    const streamRows = (() => {
        const media = (item.mediaInfo || [])[Math.min(Math.max(0, mediaIndex), Math.max(0, (item.mediaInfo || []).length - 1))] || item.mediaInfo?.[0];
        const part = media?.parts?.[0] || activeMediaPart;
        if (!media && !part) return [] as Array<{ label: string; value: string; accent?: boolean }>;
        const rows: Array<{ label: string; value: string; accent?: boolean }> = [];
        const video = formatMediaVideoLine(part?.video || {
            width: media?.width,
            height: media?.height,
            bitrate: media?.bitrate,
            codec: media?.videoCodec,
        });
        if (video) rows.push({ label: t('mediaPlayerPage.video'), value: video });
        const selectedAudio = (part?.audio || []).find((row) => String(row.id || '') === String(audioStreamId))
            || (part?.audio || []).find((row) => row.selected)
            || (part?.audio || [])[0];
        const audioLine = selectedAudio
            ? (formatMediaAudioLine(selectedAudio) || selectedAudio.displayTitle || '')
            : (mediaSummary?.audio || '');
        if (audioLine) rows.push({ label: t('mediaPlayerPage.audio'), value: audioLine });
        const selectedSub = subtitleTrackOptions.find((row) => String(row.id) === String(subtitleStreamId));
        rows.push({
            label: t('mediaPlayerPage.subtitles'),
            value: selectedSub?.displayTitle || t('mediaPlayerPage.subtitlesOff'),
            accent: !!selectedSub,
        });
        return rows;
    })();
    const mediaInfoSection = streamRows.length ? (
        <div className="media-details-media-info flex flex-col gap-3" data-no-episode-swipe="1">
            <h3 className="text-xs font-black uppercase tracking-[0.2em] text-muted">
                {t('mediaPlayerPage.mediaInfo')}
            </h3>
            <div className="grid max-w-3xl grid-cols-[auto_1fr] gap-x-6 gap-y-1.5">
                {streamRows.map((row, index) => (
                    <React.Fragment key={`${row.label}-${index}`}>
                        <span className="pt-0.5 text-xs font-black uppercase tracking-wider text-muted">{row.label}</span>
                        <span className={`break-words text-left text-sm font-semibold text-text${row.accent ? ' media-details-media-accent' : ''}`}>{row.value}</span>
                    </React.Fragment>
                ))}
            </div>
        </div>
    ) : null;
    const guestNames = new Set((item.guestStars || []).map((row) => String(row.name || '').toLowerCase()));
    const cast = (item.cast || []).filter((row) => !guestNames.has(String(row.name || '').toLowerCase()));
    const directedByLine = (item.directors || []).filter(Boolean).length ? t('mediaPlayerPage.directedByNames', { names: (item.directors || []).filter(Boolean).slice(0, 2).join(', ') }) : '';
    const factMediaType = item.type === 'movie'
        ? 'movie'
        : (item.type === 'show' || item.type === 'season' || item.type === 'episode' ? 'tv' : null);
    const factMediaId = Number(
        item.type === 'episode' || item.type === 'season'
            ? (item.showTmdbId || item.externalIds?.tmdb || item.tmdbId)
            : (item.externalIds?.tmdb || item.tmdbId),
    );
    const factTitle = item.type === 'episode' || item.type === 'season'
        ? (item.showTitle || item.title)
        : item.title;
    const didYouKnowWidget = factMediaType ? (
        <DiscoveryFactWidget
            mediaType={factMediaType}
            mediaId={Number.isFinite(factMediaId) && factMediaId > 0 ? factMediaId : 0}
            title={factTitle}
            year={item.year}
            season={item.type === 'episode' ? item.parentIndex : null}
            episode={item.type === 'episode' ? item.index : null}
            extraFacts={plexTriviaFacts(item)}
            className={`${OVERVIEW_FACT_WIDTH_CLASS} ${OVERVIEW_SPOTLIGHT_CARD_SHELL_CLASS} items-center`}
            compact
        />
    ) : null;
    const showKey = item.type === 'season' || item.type === 'album'
        ? item.parentRatingKey
        : item.grandparentRatingKey;
    const seasonKey = item.type === 'episode' || item.type === 'track'
        ? item.parentRatingKey
        : (item.type === 'season' || item.type === 'album' ? item.ratingKey : null);
    const showName = item.type === 'season' || item.type === 'episode' || item.type === 'album' || item.type === 'track'
        ? item.showTitle
        : null;
    const seasonLabel = item.type === 'episode' || item.type === 'track'
        ? (item.seasonTitle || null)
        : (item.type === 'season' ? item.title : null);
    const openCrumb = (nextKey?: string | null) => {
        if (!nextKey || nextKey === item.ratingKey) return;
        const nextType = nextKey === seasonKey
            ? (item.type === 'track' ? 'album' : 'season')
            : (musicItem ? 'artist' : 'show');
        onOpenItem({
            ratingKey: nextKey,
            title: nextType === 'season' || nextType === 'album'
                ? (item.seasonTitle || item.title || '')
                : (item.showTitle || item.title || ''),
            type: nextType,
            thumb: item.thumb,
            art: item.art,
            showTitle: item.showTitle,
            canPlay: nextType === 'album' || nextType === 'artist',
        } as PlayerItem);
    };
    const isAllEpisodesSeason = (row: PlayerItem) => (
        row.type === 'season'
        && (Number(row.index) === -1 || /^all\s+episodes$/i.test(String(row.title || '').trim()))
    );
    const seasonChildren = children.filter((row) => row.type === 'season' && !isAllEpisodesSeason(row));
    const seasonPillLabel = (row: PlayerItem) => {
        if (row.index === 0) return row.title || t('common.specials');
        if (row.title) return row.title;
        if (row.index != null) return t('common.seasonN', { number: row.index });
        return t('mediaPlayerPage.seasons');
    };
    const onSeasonPill = (season: PlayerItem) => {
        const key = String(season.ratingKey || '');
        if (!key) return;
        const currentSeasonKey = String(
            item.type === 'season' ? item.ratingKey : (item.parentRatingKey || ''),
        );
        if (key === currentSeasonKey) return;
        if (openingSeasonRef.current === key) return;
        openingSeasonRef.current = key;
        setPendingSeasonKey(key);
        const sid = item.serverId || serverId || null;
        // Everything the next page draws from is fetched first (the season's episodes, then the episode itself),
        // so it opens straight from the cache: no blank loading layout between the seasons.
        void fetchMediaPlayerItem(key, { core: true, serverId: sid })
            .then(async (page) => {
                if (item.type === 'season') return season;
                const eps = (page.children || []).filter((row) => row.type === 'episode');
                const next = eps.find((row) => !row.watched) || eps[0];
                if (!next) return season;
                await fetchMediaPlayerItem(String(next.ratingKey), { core: true, serverId: sid }).catch(() => null);
                return {
                    ...next,
                    showTitle: next.showTitle || item.showTitle,
                    art: next.art || item.art,
                    logo: next.logo || item.logo,
                } as PlayerItem;
            })
            .catch(() => season)
            .then((target) => {
                if (openingSeasonRef.current !== key) return;
                onOpenItem(target);
            })
            .finally(() => {
                if (openingSeasonRef.current === key) openingSeasonRef.current = '';
            });
    };
    const tmdbScore = item.ratings?.tmdb?.percent != null ? `${item.ratings.tmdb.percent}%` : null;
    const tvdbValue = item.ratings?.tvdb?.value;
    const tvdbScore = tvdbValue == null
        ? null
        : (tvdbValue <= 10 ? tvdbValue.toFixed(1) : `${item.ratings?.tvdb?.percent ?? Math.round(tvdbValue)}%`);
    const posterTickClass = `${watchedTickPositionClass(
        item.type === 'episode' ? 'top-right' : settings.watchedTickPosition,
        { aboveProgress: progressPercent(item) > 0 },
    )} player-watched-tick z-20 flex h-7 w-7 items-center justify-center rounded-full bg-plex text-zinc-950 shadow-lg ring-2 ring-black/30${
        item.type === 'episode'
            ? ''
            : ' opacity-0 transition-opacity duration-200 group-hover:opacity-100 [@media(hover:none)]:opacity-100'
    }`;
    const seasonTickClass = `${watchedTickPositionClass(settings.watchedTickPosition)} player-watched-tick z-10 flex h-6 w-6 items-center justify-center rounded-full bg-plex text-zinc-950 shadow-md opacity-0 transition-opacity duration-200 group-hover:opacity-100 [@media(hover:none)]:opacity-100`;

    const onEpisodeSwipeStart = (event: React.TouchEvent) => {
        if (item.type !== 'episode' || playing || playbackActive) return;
        if (!isCoarseMobileViewport()) return;
        if (touchTargetBlocksEpisodeSwipe(event.target)) return;
        if (!neighborsRef.current.previous && !neighborsRef.current.next) return;
        const touch = event.touches[0];
        if (!touch) return;
        episodeSwipeRef.current = { x: touch.clientX, y: touch.clientY };
    };

    const onEpisodeSwipeEnd = (event: React.TouchEvent) => {
        const start = episodeSwipeRef.current;
        episodeSwipeRef.current = null;
        if (!start || item.type !== 'episode' || playing || playbackActive) return;
        if (!isCoarseMobileViewport()) return;
        const touch = event.changedTouches[0];
        if (!touch) return;
        const dx = touch.clientX - start.x;
        const dy = touch.clientY - start.y;
        if (Math.abs(dx) < EPISODE_SWIPE_MIN_DX) return;
        if (Math.abs(dx) < Math.abs(dy) * 1.2) return;
        const target = dx < 0 ? neighborsRef.current.next : neighborsRef.current.previous;
        if (target?.ratingKey) onOpenItem(target);
    };

    const onEpisodeSwipeCancel = () => {
        episodeSwipeRef.current = null;
    };

    const typeAndGenres = item.type !== 'episode' && genres.length ? (
        <div className="media-details-kicker flex flex-wrap items-center justify-center gap-x-3 gap-y-2">
            <OverviewGenres genres={genres} />
        </div>
    ) : null;

    const premiereLine = settings.showNewSeasonBadge ? premiereLineText(newSeasonInfo(item), t) : '';
    const titleMetaBlock = (
        <>
            {premiereLine ? (
                <p className="text-sm font-bold text-plex drop-shadow-md sm:text-base">{premiereLine}</p>
            ) : null}
            {item.tagline ? (
                <p className="text-sm sm:text-base text-white/80 italic max-w-3xl drop-shadow-md">{item.tagline}</p>
            ) : null}
            {metaChipRow(metaChips)}
            {item.type === 'artist' && ((artistFacts.styles?.length || 0) + (artistFacts.moods?.length || 0)) > 0 ? (
                <div className="player-artist-tags flex flex-wrap items-center gap-2">
                    {(artistFacts.styles || []).map((tag) => (
                        <span key={`s:${tag}`} className="player-genre-pill rounded-lg border px-2.5 py-1 text-xs font-semibold" style={{ ['--genre-h' as string]: String(genreHueOf(tag)) } as React.CSSProperties}>
                            {tag}
                        </span>
                    ))}
                    {(artistFacts.moods || []).map((tag) => (
                        <span key={`m:${tag}`} className="player-mood-pill rounded-lg border px-2.5 py-1 text-xs font-semibold italic">
                            {tag}
                        </span>
                    ))}
                </div>
            ) : null}
            <MediaRatingPills
                ratings={toCombinedRatings(item.ratings, settings.ratingSources)}
                tmdbScore={settings.ratingSources.tmdb ? tmdbScore : null}
                tmdbUrl={item.ratings?.tmdb?.url}
                tvdbScore={settings.ratingSources.tvdb ? tvdbScore : null}
                tvdbUrl={item.ratings?.tvdb?.url}
                interactive={!isTvShell}
            />
        </>
    );

    const titleBlock = (
        <>
            {showName ? (
                showLogo ? (
                    <button
                        type="button"
                        onClick={() => openCrumb(showKey)}
                        disabled={!showKey}
                        className="self-start appearance-none border-0 bg-transparent p-0 text-left shadow-none disabled:cursor-default"
                    >
                        <PlayerClearLogo
                            src={webless ? '' : logoUrl}
                            alt={showName}
                            boostTopMark
                            className={item.type === 'season'
                                ? 'h-14 sm:h-20 lg:h-[6.5rem] w-auto max-w-[min(100%,32rem)] self-start object-contain object-left-top'
                                : 'h-10 sm:h-12 lg:h-16 w-auto max-w-[min(100%,26rem)] self-start object-contain object-left-top'}
                        />
                    </button>
                ) : (
                    <button
                        type="button"
                        onClick={() => openCrumb(showKey)}
                        disabled={!showKey}
                        className="text-sm sm:text-lg font-black text-white/80 hover:text-plex transition-colors text-left disabled:hover:text-white/80 disabled:cursor-default"
                    >
                        {showName}
                    </button>
                )
            ) : null}
            {seasonLabel ? (
                item.type === 'episode' && seasonKey ? (
                    <button
                        type="button"
                        onClick={() => openCrumb(seasonKey)}
                        className="text-sm sm:text-base font-bold text-white/75 hover:text-plex transition-colors text-left"
                    >
                        {seasonLabel}
                    </button>
                ) : (
                    <p className="text-sm sm:text-base font-bold text-white/85">{seasonLabel}</p>
                )
            ) : null}
            {item.type === 'season' ? (
                <h1 className="sr-only">{item.title}</h1>
            ) : showLogo && !showName ? (
                <>
                    <PlayerClearLogo
                        src={webless ? '' : logoUrl}
                        alt={item.title}
                        boostTopMark
                        className="h-14 sm:h-20 lg:h-[6.5rem] w-auto max-w-[min(100%,32rem)] self-start object-contain object-left-top"
                    />
                    <h1 className="sr-only">{item.title}</h1>
                </>
            ) : (
                <h1 className="text-2xl sm:text-3xl lg:text-5xl font-black text-white leading-[1.08] tracking-tight drop-shadow-lg">
                    {item.title}
                </h1>
            )}
            {titleMetaBlock}
        </>
    );

    const mobileBillboardTitle = item.type === 'season' || item.type === 'episode'
        ? (item.showTitle || item.title)
        : item.title;
    const phoneShowClickable = preplayUi && (item.type === 'episode' || item.type === 'season') && !!showKey;
    const phoneSeasonClickable = preplayUi && item.type === 'episode' && !!seasonKey;
    const phoneBillboardMeta = preplayUi ? joinMeta([
        item.type === 'episode' && item.index != null ? `E${item.index}` : '',
        item.type === 'episode' ? airdateNode(item.originallyAvailableAt, locale) : String(item.year || ''),
        formatPlayerDuration(item.durationMs),
        item.type !== 'episode' ? genres.slice(0, 3).join(', ') : '',
        item.contentRating ? String(item.contentRating) : '',
    ], '  ·  ') : [];
    const phoneResolution = (() => {
        const media = (item.mediaInfo || [])[0];
        const w = Number(media?.width || 0);
        const h = Number(media?.height || 0);
        if (w >= 3400 || h >= 2000) return '4K';
        if (w >= 1800 || h >= 1000) return '1080p';
        if (w >= 1200 || h >= 700) return '720p';
        return '';
    })();
    const phoneDirectors = (item.type === 'movie' || item.type === 'episode')
        ? [
            ...((item as { directorPeople?: Array<{ name?: string }> }).directorPeople || []).map((row) => String(row?.name || '')),
            ...(item.directors || []).map(String),
        ].filter(Boolean)
        : [];
    const phoneAired = item.type === 'episode' ? airdateNode(item.originallyAvailableAt, locale) : null;
    // The long release date gets a line of its own so the pills under it do not wrap awkwardly.
    const phoneReleaseDate = item.type !== 'episode' ? formatPlayerDate(item.originallyAvailableAt, locale) : '';
    const phoneReleaseFuture = isFuturePlayerDate(item.originallyAvailableAt);
    const phoneMetaLine = phoneUi && preplayUi ? (
        <>
        {phoneReleaseDate ? (
            <p className={`w-full text-center text-[0.95rem] font-semibold leading-tight ${phoneReleaseFuture ? 'text-plex' : 'text-white/85'}`}>
                {phoneReleaseFuture ? t('mediaPlayerPage.releasingOn', { date: phoneReleaseDate }) : phoneReleaseDate}
            </p>
        ) : null}
        <p className="media-details-phone-meta">
            {item.type === 'episode' && item.parentIndex != null && item.index != null
                ? <span>{`S${item.parentIndex} • E${item.index}`}</span>
                : null}
            {item.type === 'episode'
                ? (phoneAired ? <span>{phoneAired}</span> : null)
                : (!phoneReleaseDate && item.year ? <span>{item.year}</span> : null)}
            {item.durationMs ? <span>{formatPlayerDuration(item.durationMs)}</span> : null}
            {item.type !== 'episode' && genres.length ? <span>{genres.slice(0, 2).join(', ')}</span> : null}
            {(item.type === 'show' || item.type === 'season') && totalLeaves > 0
                ? <span>{t('common.episodeCount', { count: totalLeaves })}</span>
                : null}
            {item.contentRating ? <span className="media-details-phone-meta-box">{String(item.contentRating)}</span> : null}
            {phoneResolution && (item.type === 'movie' || item.type === 'episode')
                ? <span className="media-details-phone-meta-box">{phoneResolution}</span>
                : null}
        </p>
        </>
    ) : null;
    if (phoneUi && preplayUi) {
        // The same values the markup above uses, handed to the native Title page (stage 3: data instead of scrape).
        setNativeTitleData({
            title: String(mobileBillboardTitle || ''),
            tagline: (item.type === 'movie' || item.type === 'show') && item.tagline ? String(item.tagline) : '',
            date: phoneReleaseDate && item.type !== 'season' ? (phoneReleaseFuture ? t('mediaPlayerPage.releasingOn', { date: phoneReleaseDate }) : phoneReleaseDate) : '',
            // A phone season page draws no date / meta line (the pills block is skipped for seasons).
            meta: item.type === 'season' ? [] : [
                ...(item.type === 'episode' && item.parentIndex != null && item.index != null ? [{ t: `S${item.parentIndex} • E${item.index}`, box: false }] : []),
                ...(item.type === 'episode'
                    ? (phoneAired ? [{ t: String(phoneAired), box: false }] : [])
                    : (!phoneReleaseDate && item.year ? [{ t: String(item.year), box: false }] : [])),
                ...(item.durationMs ? [{ t: formatPlayerDuration(item.durationMs), box: false }] : []),
                ...(item.type !== 'episode' && genres.length ? [{ t: genres.slice(0, 2).join(', '), box: false }] : []),
                ...((item.type === 'show' || item.type === 'season') && totalLeaves > 0 ? [{ t: t('common.episodeCount', { count: totalLeaves }), box: false }] : []),
                ...(item.contentRating ? [{ t: String(item.contentRating), box: true }] : []),
                ...(phoneResolution && (item.type === 'movie' || item.type === 'episode') ? [{ t: phoneResolution, box: true }] : []),
            ],
            summary: hubSummary
                ? (musicItem ? shortMusicSummary(hubSummary) : String(hubSummary))
                : (loading || musicItem || item.type === 'season' ? '' : t('media.noDescription')),
            directed: phoneDirectors.length ? `${t('mediaPlayerPage.directedBy')} ${phoneDirectors[0]}` : '',
            playLabel: actionPlayLabel,
            urls: {
                backdrop: backdropUrl ? nativeAbsoluteUrl(backdropUrl) : '',
                logo: logoUrl && !logoFailed ? nativeAbsoluteUrl(logoUrl) : '',
                posterMode: !!(settings.phoneOverviewPoster && (item.type === 'episode' && item.grandparentRatingKey ? true : item.thumb || item.parentRatingKey)),
            },
            dateFuture: !!phoneReleaseFuture,
            play: canPlay ? { label: actionPlayLabel, disabled: !!(playing || playbackActive), ring: resumeFraction } : null,
            // The episode page draws no Start over button (the Watch button is its only play control there).
            startOver: !!showStartFromBeginning && item.type !== 'episode',
            picker: item.type === 'season' && seasonLabel ? String(seasonLabel) : (item.type === 'episode' && seasonKey ? String(item.title || '') : null),
            pills: item.type === 'season' ? [] : ratingPillTexts(toCombinedRatings(hubItem.ratings || item.ratings, settings.ratingSources), settings.ratingSources.tmdb ? tmdbScore : null, settings.ratingSources.tvdb ? tvdbScore : null),
            chips: [
                ...(item.type === 'movie' || item.type === 'show' ? [{ key: `watchlist:${item.ratingKey}`, label: t('mediaPlayerPage.navWatchlist') }] : []),
                ...(trailer ? [{ key: `trailer:${item.ratingKey}`, label: t('mediaPlayerPage.trailer') }] : []),
                ...(item.type === 'movie' || item.type === 'show' || item.type === 'episode' || item.type === 'season' ? [{ key: `rate:${item.ratingKey}`, label: t('mediaPlayerPage.rate') }, { key: `watched:${item.ratingKey}`, label: actionWatchedLabel }] : []),
                { key: `more:${item.ratingKey}`, label: t('mediaPlayerPage.actionMore') },
            ],
            info: streamRows.map((row) => ({ l: row.label, v: row.value })),
            episodes: phoneListEpisodes.length ? {
                head: t('mediaPlayerPage.episodeCountHeading', { count: phoneListEpisodes.length }),
                rows: phoneListEpisodes.map((raw) => {
                    const row = applyRememberedProgress(raw);
                    const spoiler = !!hideEpisodeSpoilers(settings, row);
                    return {
                        img: row.thumb ? nativeAbsoluteUrl(plexImageUrl(row.thumb, 320, 180, { quality: PLAYER_POSTER_QUALITY })) : '',
                        badge: row.index != null ? `E${row.index}` : '',
                        title: String(row.title || ''),
                        date: formatPlayerDate(row.originallyAvailableAt, locale) || '',
                        summary: row.summary && !spoiler ? String(row.summary) : '',
                        watched: !!row.watched,
                        progress: progressPercent(row) > 0 ? progressPercent(row) / 100 : 0,
                        spoiler,
                    };
                }),
            } : null,
            rails: [
                ...(seasonChildren.length && !isEpisodeGrid && !phoneListEpisodes.length && !musicItem
                    ? [{
                        kind: 'seasons' as const,
                        head: t('mediaPlayerPage.seasonCountHeading', { count: seasonChildren.length }),
                        aside: '',
                        items: seasonChildren.map((row) => [String(row.title || ''), ...(row.leafCount ? [t('common.episodeCount', { count: row.leafCount })] : [])]),
                        imgs: seasonChildren.map((row) => (row.thumb || item.thumb ? nativeAbsoluteUrl(plexImageUrl(row.thumb || item.thumb, 300, 450, { quality: PLAYER_POSTER_QUALITY })) : '')),
                        state: seasonChildren.map((row) => ({ img: !!(row.thumb || item.thumb), watched: Boolean(row.watched) || (Number(row.leafCount || 0) > 0 && Number(row.viewedLeafCount || 0) >= Number(row.leafCount || 0)), progress: 0 })),
                    }]
                    : []),
                ...(item.guestStars?.length ? [{
                    kind: 'cast' as const,
                    head: t('mediaPlayerPage.guestStars'), aside: '',
                    items: item.guestStars.slice(0, 15).map((a) => [String(a.name || ''), ...(a.role ? [String(a.role)] : [])]),
                    imgs: item.guestStars.slice(0, 15).map((a) => (a.thumb ? nativeAbsoluteUrl(plexImageUrl(a.thumb, 240, 240, { quality: 60 })) : '')),
                    state: item.guestStars.slice(0, 15).map((a) => ({ img: !!a.thumb, watched: false, progress: 0 })),
                }] : []),
                ...(cast.length ? [{
                    kind: 'cast' as const,
                    head: t('mediaPlayerPage.castAndCrew'), aside: directedByLine || '',
                    items: cast.slice(0, 15).map((a) => [String(a.name || ''), ...(a.role ? [String(a.role)] : [])]),
                    imgs: cast.slice(0, 15).map((a) => (a.thumb ? nativeAbsoluteUrl(plexImageUrl(a.thumb, 240, 240, { quality: 60 })) : '')),
                    state: cast.slice(0, 15).map((a) => ({ img: !!a.thumb, watched: false, progress: 0 })),
                }] : []),
                ...(extras.length ? [{
                    kind: 'extras' as const,
                    head: t('mediaPlayerPage.extras'), aside: '',
                    items: extras.map((x) => [
                        String(x.title || ''),
                        `${isPlayerTrailer(x) ? t('mediaPlayerPage.trailer') : (x.extraSubtype || x.type)}${x.durationMs ? ` · ${formatPlayerDuration(x.durationMs)}` : ''}`,
                    ]),
                    imgs: extras.map((x) => (x.thumb ? nativeAbsoluteUrl(plexImageUrl(x.thumb, 426, 240, { quality: PLAYER_POSTER_QUALITY })) : '')),
                    state: extras.map((x) => ({ img: !!x.thumb, watched: false, progress: 0 })),
                }] : []),
                ...related.filter((hub) => hub.items.length).map((hub) => ({
                    kind: 'related' as const,
                    head: hub.title, aside: rowServerName(hub.items),
                    items: hub.items.map((row) => phoneCaptionLines(row).filter(Boolean)),
                    imgs: hub.items.map((row) => nativeCardImage(row, '2/3')),
                    state: hub.items.map((raw) => {
                        const shown = isMusicPlayerItem(raw) ? { ...raw, watched: false, viewOffsetMs: 0 } : applyRememberedProgress(raw);
                        const watched = !!shown.watched;
                        return { img: !!(raw.thumb || raw.episodeThumb), watched, progress: watched ? 0 : progressPercent(shown) / 100 };
                    }),
                })),
            ],
        });
    } else {
        setNativeTitleData(null);
    }
    const phonePosterPath = item.type === 'episode' && item.grandparentRatingKey
        ? `/library/metadata/${item.grandparentRatingKey}/thumb`
        : item.type === 'season' && item.parentRatingKey
            ? `/library/metadata/${item.parentRatingKey}/thumb`
            : item.thumb;
    const phonePosterUrl = phoneUi && settings.phoneOverviewPoster && phonePosterPath
        ? plexImageUrl(phonePosterPath, 360, 540, { quality: 72 })
        : '';
    const serviceBrandMark = isTvShell ? (
        <PlayerServiceBrandMark item={item} className="media-details-service-logo" />
    ) : null;
    const mobileClearTitleNode = phonePosterUrl && !phonePosterFailed ? (
        <img
            src={webless ? undefined : phonePosterUrl}
            alt={mobileBillboardTitle}
            className="media-details-billboard-poster"
            onError={() => setPhonePosterFailed(true)}
        />
    ) : showLogo ? (
        <PlayerClearLogo
            src={webless ? '' : logoUrl}
            alt={mobileBillboardTitle}
            fillSlot={isTvShell}
            className="media-details-clearlogo h-[4.75rem] w-auto max-w-[min(92%,20rem)] object-contain object-center"
        />
    ) : logoPending && !settings.phoneOverviewPoster ? (
        <div className="h-[4.75rem] w-[12rem]" aria-hidden />
    ) : (
        <span className="media-details-title-text w-full text-center text-[1.85rem] font-black leading-[1.05] tracking-tight text-white drop-shadow-[0_8px_24px_rgba(0,0,0,0.8)]">
            {mobileBillboardTitle}
        </span>
    );
    const mobileShowTitleNode = isTvShell ? (
        <div className="media-details-billboard-title-stack flex w-full flex-col items-start gap-2.5">
            {serviceBrandMark}
            {mobileClearTitleNode}
        </div>
    ) : (
        mobileClearTitleNode
    );
    const mobileBillboardIdentity = (
        <>
            {phoneShowClickable ? (
                <TvButton
                    type="button"
                    className="pointer-events-auto max-w-full"
                    data-tv-item={isTvShell ? '1' : undefined}
                    data-tv-action={isTvShell ? '1' : undefined}
                    data-tv-key={isTvShell ? `preplay-show:${showKey}` : undefined}
                    onClick={() => openCrumb(showKey)}
                    aria-label={t('mediaPlayerPage.goToShow')}
                >
                    {mobileShowTitleNode}
                </TvButton>
            ) : (
                mobileShowTitleNode
            )}
            <h1 className="sr-only">{item.title}</h1>
            {phoneUi && premiereLine ? (
                <p className="mt-2 text-center text-[0.95rem] font-bold text-plex drop-shadow-[0_2px_10px_rgba(0,0,0,0.85)]">{premiereLine}</p>
            ) : null}
            {phoneUi && (item.type === 'movie' || item.type === 'show') && item.tagline ? (
                <p className="media-details-tagline mt-2 max-w-[22rem] text-center text-[0.95rem] font-medium italic leading-snug text-white/85 drop-shadow-[0_2px_10px_rgba(0,0,0,0.85)]">
                    {item.tagline}
                </p>
            ) : null}
            {preplayUi && item.type === 'season' && seasonLabel && !isTvShell ? (
                phoneUi && phoneSeasonList.length > 1 ? (
                    <button
                        type="button"
                        className="media-details-phone-picker pointer-events-auto"
                        onClick={() => setPhonePicker('season')}
                        aria-haspopup="dialog"
                    >
                        <span className="truncate">{seasonLabel}</span>
                        <ChevronDown className="h-5 w-5 shrink-0" aria-hidden />
                    </button>
                ) : (
                    <p className="media-details-phone-picker mt-1 text-[1.05rem] font-bold text-white/90 drop-shadow-[0_6px_16px_rgba(0,0,0,0.75)]">{seasonLabel}</p>
                )
            ) : null}
            {preplayUi && (item.type === 'episode' || (isTvShell && item.type === 'season')) ? (
                isTvShell ? (
                    <div
                        key={String(hubItem.ratingKey || spotlightKey || hubItem.title)}
                        className="media-details-hub-meta-swap"
                    >
                        <p className="media-details-episode-heading">{hubItem.title}</p>
                        {hubMetaChips.length || hubItem.ratings ? (
                            <div className="media-details-billboard-ratings media-details-hub-ratings pointer-events-auto mt-2.5 flex w-full flex-col gap-2">
                                {hubMetaChips.length ? metaChipRow(hubMetaChips) : null}
                                <MediaRatingPills
                                    ratings={toCombinedRatings(hubItem.ratings, settings.ratingSources)}
                                    tmdbScore={settings.ratingSources.tmdb ? hubTmdbScore : null}
                                    tmdbUrl={hubItem.ratings?.tmdb?.url}
                                    tvdbScore={settings.ratingSources.tvdb ? hubTvdbScore : null}
                                    tvdbUrl={hubItem.ratings?.tvdb?.url}
                                    interactive={false}
                                />
                            </div>
                        ) : null}
                        {hubSummary ? (
                            <p className="media-details-billboard-summary">{hubSummary}</p>
                        ) : null}
                    </div>
                ) : phoneSeasonClickable ? (
                    <button
                        type="button"
                        className="media-details-phone-picker pointer-events-auto mt-1 inline-flex max-w-full items-center gap-1 text-[1.05rem] font-bold text-white/90 drop-shadow-[0_6px_16px_rgba(0,0,0,0.75)]"
                        onClick={() => (phoneSiblings.length > 1 ? setPhonePicker('episode') : openCrumb(seasonKey))}
                        aria-label={phoneSiblings.length > 1 ? t('mediaPlayerPage.episodes') : t('mediaPlayerPage.goToSeason')}
                    >
                        <span className="truncate">{item.title}</span>
                        <ChevronDown className="h-5 w-5 shrink-0 opacity-80" />
                    </button>
                ) : (
                    <p className="mt-1 text-[1.05rem] font-bold text-white/90">{item.title}</p>
                )
            ) : null}
            {/* The pill rows below repeat this line (year, length, rating), so it only shows without them. */}
            {!isTvShell && !preplayUi && phoneBillboardMeta.length ? (
                <p className="media-details-billboard-line mt-1.5 max-w-[22rem] text-center text-[12px] font-semibold tracking-wide text-white/75 drop-shadow-[0_4px_12px_rgba(0,0,0,0.7)]">
                    {phoneBillboardMeta}
                </p>
            ) : null}
            {preplayUi && !(isTvShell && (item.type === 'episode' || item.type === 'season')) && !(phoneUi && item.type === 'season') ? (
                <div className="media-details-billboard-ratings pointer-events-auto mt-2.5 flex w-full flex-col items-center gap-2">
                    {/* Under the clear logo, like the Home spotlight: premiere line, then the movie's one-liner. */}
                    {!phoneUi && premiereLine ? (
                        <p className={`w-full ${isTvShell ? 'text-left' : 'text-center'} text-sm font-bold text-plex drop-shadow-md sm:text-base`}>{premiereLine}</p>
                    ) : null}
                    {!phoneUi && item.tagline ? (
                        <p className={`w-full ${isTvShell ? 'text-left' : 'text-center'} text-sm italic text-white/85 drop-shadow-md sm:text-base`}>{item.tagline}</p>
                    ) : null}
                    {phoneUi ? phoneMetaLine : metaChipRow(metaChips, 'justify-center')}
                    <MediaRatingPills
                        ratings={toCombinedRatings(hubItem.ratings || item.ratings, settings.ratingSources)}
                        tmdbScore={settings.ratingSources.tmdb ? tmdbScore : null}
                        tmdbUrl={(hubItem.ratings || item.ratings)?.tmdb?.url}
                        tvdbScore={settings.ratingSources.tvdb ? tvdbScore : null}
                        tvdbUrl={(hubItem.ratings || item.ratings)?.tvdb?.url}
                        interactive={!isTvShell}
                    />
                </div>
            ) : null}
        </>
    );
    const playNextButton = phoneUi && playNextNeighbor ? (
        <button
            type="button"
            className="media-details-play-next inline-flex h-12 w-12 shrink-0 items-center justify-center rounded-full bg-white/12 text-white"
            aria-label={t('mediaPlayerPage.playNext')}
            onClick={() => onPlay(playNextNeighbor, { offsetMs: 0, skipResume: true })}
            disabled={playing || playbackActive}
        >
            <SkipForward className="h-5 w-5 fill-current" />
        </button>
    ) : null;

    return (
        <WeblessContext.Provider value={webless}>
        <div
            key={ratingKey}
            data-tv-details="1"
            data-tv-kind={item.type || ''}
            data-tv-rating={item.ratingKey || ''}
            data-tv-loading={loading ? '1' : '0'}
            className={`media-details-page relative page-bleed-x w-full flex flex-col min-h-screen pb-24 md:pb-16 border-0 shadow-none rounded-none ${
                isTvShell ? 'overflow-x-clip overflow-y-visible' : 'overflow-x-hidden animate-fade-in'
            }`}
            onTouchStart={onEpisodeSwipeStart}
            onTouchEnd={onEpisodeSwipeEnd}
            onTouchCancel={onEpisodeSwipeCancel}
        >
            <div data-tv-page-top="1" className="h-0 w-full" aria-hidden />
            {phoneUi ? (
                <div className={`media-details-phone-bar${phoneBarSolid ? ' is-solid' : ''}`}>
                    <button
                        type="button"
                        className="media-details-phone-bar-btn"
                        onClick={onBack}
                        aria-label={t('mediaPlayerPage.back')}
                    >
                        <ArrowLeft className="h-5 w-5" />
                    </button>
                    <p className="media-details-phone-bar-title" aria-hidden={!phoneBarSolid}>{mobileBillboardTitle}</p>
                    <span className="media-details-phone-bar-spacer" aria-hidden />
                </div>
            ) : null}
            <div className="media-details-hero relative isolate">
                <div className="media-details-hero-backdrop absolute inset-0 overflow-hidden pointer-events-none" aria-hidden>
                    {isEpisodeHub && (hubArtFront || hubArtBack) && !backdropFailed ? (
                        <>
                            {hubArtBack ? (
                                <img
                                    src={webless ? undefined : hubArtBack}
                                    alt=""
                                    className={`media-details-hub-art absolute inset-0 w-full h-full object-cover ${hubArtFrontOn ? 'is-behind' : 'is-front'}`}
                                    decoding="async"
                                />
                            ) : null}
                            {hubArtFront ? (
                                <img
                                    src={webless ? undefined : hubArtFront}
                                    alt=""
                                    className={`media-details-hub-art absolute inset-0 w-full h-full object-cover ${hubArtFrontOn ? 'is-front' : 'is-behind'}`}
                                    decoding="async"
                                    fetchPriority="high"
                                />
                            ) : null}
                        </>
                    ) : backdropUrl && !backdropFailed ? (
                        <PlayerBackdropImage
                            src={webless ? '' : backdropUrl}
                            holdPrevious
                            className="absolute inset-0 w-full h-full object-cover"
                            fetchPriority="high"
                            onLoad={() => setBackdropReady(true)}
                            onError={() => setBackdropFailed(true)}
                        />
                    ) : (
                        <div className="absolute inset-0 bg-black" />
                    )}
                    {/* After the art, before the scrims: the text gradients stay on top. */}
                    {item.type === 'movie' || item.type === 'show' ? (
                        <TrailerPreview
                            ref={trailerPreviewRef}
                            trailer={previewTrailer}
                            enabled={settings.trailerPreview}
                            paused={playing || playbackActive}
                            expanded={trailerExpanded}
                            serverId={item.serverId || serverId || null}
                            onPlayingChange={setTrailerPreviewPlaying}
                        />
                    ) : null}
                    {isTvShell && trailerPreviewPlaying && !trailerExpanded ? (
                        // Slow pulse: press Up to watch this trailer full screen.
                        <div className="media-details-trailer-up" aria-hidden>
                            <ChevronUp className="h-7 w-7" strokeWidth={2.5} />
                        </div>
                    ) : null}
                    <div className="media-details-hero-scrim-mobile absolute inset-0 md:hidden" />
                </div>
                {isBillboardTitle ? (
                    <div className="media-details-billboard-identity pointer-events-none absolute z-[12] hidden">
                        {isTvShell && (item.type === 'episode' || item.type === 'season') && showSeasons.length ? (
                            <div
                                className="media-details-season-pills"
                                data-tv-row="1"
                                data-tv-row-id={`season-tabs:${showKey || item.ratingKey}`}
                            >
                                {showKey ? (
                                    <TvButton
                                        type="button"
                                        data-tv-item="1"
                                        data-tv-season-pill="1"
                                        data-tv-key={`season-tab:show:${showKey}`}
                                        className="media-details-season-pill"
                                        onClick={() => openCrumb(showKey)}
                                    >
                                        Show
                                    </TvButton>
                                ) : null}
                                {showSeasons.map((season) => {
                                    const active = String(season.ratingKey) === String(
                                        pendingSeasonKey
                                        || (item.type === 'season' ? item.ratingKey : (item.parentRatingKey || '')),
                                    );
                                    return (
                                        <TvButton
                                            key={season.ratingKey}
                                            type="button"
                                            data-tv-item="1"
                                            data-tv-season-pill="1"
                                            data-tv-key={`season-tab:${season.ratingKey}`}
                                            className={`media-details-season-pill${active ? ' is-active' : ''}`}
                                            aria-current={active ? 'page' : undefined}
                                            onClick={() => onSeasonPill(season)}
                                        >
                                            {seasonPillLabel(season)}
                                        </TvButton>
                                    );
                                })}
                            </div>
                        ) : null}
                        {mobileBillboardIdentity}
                    </div>
                ) : null}

                <div className={`media-details-hero-content media-details-inset relative z-10 w-full max-w-none mx-0 pr-6 xl:pr-10 pt-2 sm:pt-3 ${
                    isTvShell ? 'md:pt-[150px]' : 'md:pt-[4.5rem] lg:pt-20'
                } ${children.length ? 'pb-5' : 'pb-8'}`}>
                    {!isTvShell ? (
                        <button
                            type="button"
                            onClick={onBack}
                            className="media-details-back player-page-back light-on-media mb-3 md:mb-0 md:absolute md:top-4 lg:top-5 z-20 inline-flex items-center gap-2 text-white/90 hover:text-white transition-colors bg-black/50 px-4 py-2 rounded-full backdrop-blur-md border border-white/10 hover:border-white/20 hover:bg-black/65"
                        >
                            <ArrowLeft className="w-5 h-5" />
                            <span className="font-bold text-sm">{t('mediaPlayerPage.back')}</span>
                        </button>
                    ) : (
                        <div className="media-details-tv-top-spacer mb-3" aria-hidden />
                    )}

                    {item.type === 'episode' || item.type === 'season' ? (
                        <div className="media-details-crumbs player-page-back mb-3 flex flex-wrap items-center gap-2" data-tv-rail="1">
                            {item.type === 'episode' && item.grandparentRatingKey ? (
                                <TvButton
                                    type="button"
                                    data-tv-item="1"
                                    data-tv-action="1"
                                    onClick={() => onOpenItem({ ratingKey: String(item.grandparentRatingKey), type: 'show', title: item.showTitle || '', thumb: item.thumb, art: item.art, canPlay: false } as PlayerItem)}
                                    className="light-on-media inline-flex items-center gap-2 rounded-full border border-white/10 bg-black/50 px-4 py-2 text-sm font-bold text-white/90 backdrop-blur-md transition-colors hover:bg-black/65 focus:border-plex focus:text-white"
                                >
                                    <ArrowLeft className="h-4 w-4" />
                                    <span className="max-w-[24rem] truncate">{item.showTitle || t('mediaPlayerPage.back')}</span>
                                </TvButton>
                            ) : null}
                            {item.type === 'episode' && item.parentRatingKey ? (
                                <TvButton
                                    type="button"
                                    data-tv-item="1"
                                    data-tv-action="1"
                                    onClick={() => onOpenItem({ ratingKey: String(item.parentRatingKey), type: 'season', title: item.seasonTitle || '', thumb: item.thumb, art: item.art, showTitle: item.showTitle, canPlay: false } as PlayerItem)}
                                    className="light-on-media inline-flex items-center gap-2 rounded-full border border-white/10 bg-black/50 px-4 py-2 text-sm font-bold text-white/90 backdrop-blur-md transition-colors hover:bg-black/65 focus:border-plex focus:text-white"
                                >
                                    <span className="max-w-[16rem] truncate">
                                        {item.seasonTitle || (item.parentIndex != null ? `Season ${item.parentIndex}` : t('mediaPlayerPage.seasons'))}
                                    </span>
                                </TvButton>
                            ) : null}
                            {item.type === 'season' && item.parentRatingKey ? (
                                <TvButton
                                    type="button"
                                    data-tv-item="1"
                                    data-tv-action="1"
                                    onClick={() => onOpenItem({ ratingKey: String(item.parentRatingKey), type: 'show', title: item.showTitle || '', thumb: item.thumb, art: item.art, canPlay: false } as PlayerItem)}
                                    className="light-on-media inline-flex items-center gap-2 rounded-full border border-white/10 bg-black/50 px-4 py-2 text-sm font-bold text-white/90 backdrop-blur-md transition-colors hover:bg-black/65 focus:border-plex focus:text-white"
                                >
                                    <ArrowLeft className="h-4 w-4" />
                                    <span className="max-w-[24rem] truncate">{item.showTitle || t('mediaPlayerPage.back')}</span>
                                </TvButton>
                            ) : null}
                        </div>
                    ) : null}

                    <div className={`media-details-hero-row flex flex-col items-start md:flex-row ${
                        isTvShell ? 'gap-5 md:gap-6 lg:gap-10' : 'gap-4 md:gap-5 lg:gap-8'
                    }`}>
                        <div className={`media-details-hero-poster w-full flex-shrink-0 flex flex-col gap-3 ${
                            item.type === 'episode'
                                ? (isTvShell ? 'md:w-[28.8rem] lg:w-[33.6rem]' : 'md:w-[26rem] lg:w-[30rem]')
                                : (isTvShell ? 'md:w-[19.2rem] lg:w-[21.6rem]' : 'md:w-[18rem] lg:w-[21rem]')
                        }`}>
                            <div className={`flex flex-col gap-3 md:gap-4 ${item.type === 'episode' ? 'items-stretch' : 'max-md:items-start md:items-stretch'}`}>
                                <div
                                    className={
                                        item.type === 'episode'
                                            ? `media-details-hero-poster-card player-poster-frame group relative aspect-video w-full max-md:hidden max-md:max-w-none sm:w-full ${isTvShell ? 'sm:max-w-[21.6rem]' : 'sm:max-w-[22rem]'} md:max-w-none flex-shrink-0 overflow-hidden rounded-[12px] border border-white/15 bg-black/50 ring-1 ring-white/10 outline-none`
                                            : musicItem
                                                ? `media-details-hero-poster-card player-poster-frame group relative aspect-square w-[50%] max-w-[14.4rem] max-md:mx-auto max-md:w-[11.25rem] max-md:max-w-[11.25rem] ${isTvShell ? 'sm:max-w-[16.8rem]' : 'sm:max-w-[18rem]'} md:w-full md:max-w-none flex-shrink-0 overflow-hidden rounded-[12px] border border-white/15 bg-black/50 ring-1 ring-white/10 outline-none`
                                                : `media-details-hero-poster-card player-poster-frame group relative aspect-[2/3] w-[50%] max-w-[14.4rem] max-md:hidden max-md:mx-auto max-md:w-[11.25rem] max-md:max-w-[11.25rem] ${isTvShell ? 'sm:max-w-[16.8rem]' : 'sm:max-w-[18rem]'} md:w-full md:max-w-none flex-shrink-0 overflow-hidden rounded-[12px] border border-white/15 bg-black/50 ring-1 ring-white/10 outline-none`
                                    }
                                >
                                    <div data-tv-poster="1" className="pointer-events-none absolute inset-0 z-[5] rounded-[inherit]" aria-hidden />
                                    <div className="absolute -inset-4 bg-plex/10 blur-3xl opacity-40 pointer-events-none" />
                                    {posterUrl && !posterFailed ? (
                                        <img
                                            key={posterUrl}
                                            src={webless ? undefined : posterUrl}
                                            alt=""
                                            className={`absolute inset-0 z-0 h-full w-full object-cover transition-opacity duration-500 ease-out ${
                                                posterReady ? 'opacity-100' : 'opacity-0'
                                            }`}
                                            ref={(node) => {
                                                if (node?.complete && node.naturalWidth > 0) setPosterReady(true);
                                            }}
                                            onLoad={(event) => {
                                                if (event.currentTarget.getAttribute('src') !== posterUrl) return;
                                                if (event.currentTarget.naturalWidth > 0) setPosterReady(true);
                                            }}
                                            onError={(event) => {
                                                if (event.currentTarget.getAttribute('src') !== posterUrl) return;
                                                setPosterFailed(true);
                                            }}
                                        />
                                    ) : null}
                                    {showPosterPulse ? (
                                        <div className="absolute inset-0 z-[1] animate-pulse bg-white/10" aria-hidden />
                                    ) : null}
                                    {showMissingPoster ? (
                                        <NoPosterPlaceholder />
                                    ) : null}
                                    {item.watched ? (
                                        <span
                                            title={t('mediaPlayerPage.watched')}
                                            className={posterTickClass}
                                        >
                                            <Check className="h-3.5 w-3.5 stroke-[2.5]" />
                                        </span>
                                    ) : null}
                                    {progressPercent(playbackItem) > 0 ? (
                                        <div className="player-watch-bar absolute inset-x-0 bottom-0 z-[6] h-1 bg-black/70">
                                            <div className="h-full bg-progress" style={{ width: `${progressPercent(playbackItem)}%` }} />
                                        </div>
                                    ) : null}
                                    {(item.themeKey || item.themeUrl) && settings.playThemeTunes ? (
                                        <div className="relative z-10">
                                            <MediaPlayerThemeTune
                                                themeKey={item.themeKey || ''}
                                                themeUrl={item.themeUrl}
                                                enabled
                                                paused={playing || playbackActive || trailerPreviewPlaying}
                                                playLabel={t('mediaPlayerPage.playTheme')}
                                                muteLabel={t('mediaPlayerPage.mute')}
                                                unmuteLabel={t('mediaPlayerPage.unmute')}
                                            />
                                        </div>
                                    ) : null}
                                </div>
                                {isBillboardTitle ? null : (
                                    <div className="media-details-title-mobile light-on-media w-full min-w-0 flex flex-col items-start justify-start gap-2 md:hidden">
                                        {titleBlock}
                                    </div>
                                )}
                            </div>
                            {typeAndGenres ? (
                                <div className={`media-details-kicker-row light-on-media flex w-full justify-center ${isBillboardTitle ? 'max-md:hidden' : ''}`}>
                                    {typeAndGenres}
                                </div>
                            ) : null}
                        </div>

                        <div className="media-details-hero-info flex-1 min-w-0 flex flex-col gap-4 pb-2">
                            <div className="media-details-title-desktop light-on-media hidden md:flex flex-col items-start gap-2.5">
                                {titleBlock}
                            </div>
                            <div className="pointer-events-none h-0 w-full shrink-0" data-tv-fade-anchor="1" aria-hidden />
                            <div className="media-details-panel flex w-full min-w-0 flex-col gap-5">
                                <div className="media-details-synopsis">
                                {hubSummary ? (
                                    <OverviewSummary text={musicItem ? shortMusicSummary(hubSummary) : hubSummary} />
                                ) : loading ? (
                                    <div className="space-y-2 max-w-xl" aria-hidden="true">
                                        <div className="h-4 w-full rounded bg-white/10 animate-pulse" />
                                        <div className="h-4 w-5/6 rounded bg-white/10 animate-pulse" />
                                        <div className="h-4 w-2/3 rounded bg-white/10 animate-pulse" />
                                    </div>
                                ) : musicItem || (phoneUi && item.type === 'season') ? null : (
                                    <OverviewSummary text={t('media.noDescription')} />
                                )}
                                </div>
                                {phoneUi && phoneDirectors.length ? (
                                    <p className="media-details-phone-directed">
                                        {t('mediaPlayerPage.directedBy')} {phoneDirectors[0]}
                                    </p>
                                ) : null}
                                {phoneUi && didYouKnowWidget ? (
                                    <div className="media-details-did-you-know">{didYouKnowWidget}</div>
                                ) : null}
                                {item.type !== 'episode' ? (
                                <>
                                {(canPlay
                                    || (item.versions || []).length > 1
                                    || trailer
                                    || item.mediaInfo?.length
                                    || (!loading && (
                                        item.type === 'movie'
                                        || item.type === 'episode'
                                        || item.type === 'show'
                                        || item.type === 'season'
                                    ))
                                ) ? (
                                    <div className="media-details-actions flex flex-col gap-2">
                                        <div className="relative z-20 flex flex-wrap items-center gap-2 overflow-visible" data-tv-rail="1" data-tv-row="1" data-tv-row-id={`actions:${item.ratingKey}`} data-tv-action-row="1">
                                            {canPlay ? (
                                                <TvButton
                                                    type="button"
                                                    data-tv-item="1"
                                                    data-tv-action="1"
                                                    data-tv-play="1"
                                                    data-tv-resume={resumeFraction > 0 ? "1" : undefined}
                                                    data-tv-key={`play:${item.ratingKey}`}
                                                    onClick={onPlayPress}
                                                    disabled={playing || playbackActive}
                                                    className={playButtonClass}
                                                >
                                                    {playing || playbackActive ? <Loader2 className="h-4 w-4 animate-spin" /> : playIcon}
                                                    {actionPlayLabel}
                                                </TvButton>
                                            ) : null}
                                            {startOverButton}
                                            {tvTrailerButton}
                                            {playNextButton}
                                            <div className="media-details-action-chips">
                                            {phoneUi ? watchlistChip : null}
                                            {phoneUi ? null : shuffleChip}
                                            {phoneUi ? null : radioChip}
                                            {!isTvShell && trailer ? (
                                                <TvButton
                                                    type="button"
                                                    data-tv-item="1"
                                                    data-tv-action="1"
                                                    data-tv-key={`trailer:${item.ratingKey}`}
                                                    onClick={openTrailer}
                                                    disabled={playing || playbackActive}
                                                    title={t('mediaPlayerPage.trailer')}
                                                    aria-label={t('mediaPlayerPage.trailer')}
                                                    className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10 disabled:opacity-50"
                                                >
                                                    <Film className="h-4 w-4" />
                                                    <span className="media-details-action-label">{t('mediaPlayerPage.trailer')}</span>
                                                </TvButton>
                                            ) : null}
                                            {phoneUi ? rateChip : null}
                                            {item.type === 'movie' || item.type === 'episode' || item.type === 'show' || item.type === 'season' ? (
                                                <TvButton
                                                    type="button"
                                                    data-tv-item="1"
                                                    data-tv-action="1"
                                                    data-tv-key={`watched:${item.ratingKey}`}
                                                    onClick={onWatchedPress}
                                                    title={watchedTarget.watched ? t('mediaPlayerPage.markUnwatched') : t('mediaPlayerPage.markWatched')}
                                                    aria-label={watchedTarget.watched ? t('mediaPlayerPage.markUnwatched') : t('mediaPlayerPage.markWatched')}
                                                    className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10"
                                                >
                                                    {phoneUi ? <CircleCheck className={`h-4 w-4${watchedTarget.watched ? ' text-plex' : ''}`} /> : (watchedTarget.watched ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />)}
                                                    <span className="media-details-action-label">{phoneUi ? actionWatchedLabel : (watchedTarget.watched ? t('mediaPlayerPage.markUnwatched') : t('mediaPlayerPage.markWatched'))}</span>
                                                </TvButton>
                                            ) : null}
                                            {phoneUi ? null : watchlistChip}
                                            {phoneUi ? null : watchTogetherChip}
                                            {settings.showPlaylists
                                                && (item.type === 'movie' || item.type === 'episode' || item.type === 'show' || item.type === 'season') ? (
                                                <div className="relative media-details-action-slot media-details-playlist-slot" style={phoneUi ? { display: 'none' } : undefined}>
                                                    <TvButton
                                                        type="button"
                                                        data-tv-item="1"
                                                        data-tv-action="1"
                                                        data-tv-key={`playlist:${item.ratingKey}`}
                                                        onClick={() => setPlaylistOpen((open) => !open)}
                                                        title={t('mediaPlayerPage.addToPlaylist')}
                                                        aria-label={t('mediaPlayerPage.addToPlaylist')}
                                                        className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10"
                                                    >
                                                        <ListPlus className="h-4 w-4" />
                                                        <span className="media-details-action-label">{phoneUi ? actionPlaylistLabel : t('mediaPlayerPage.addToPlaylist')}</span>
                                                    </TvButton>
                                                    {playlistOpen ? (
                                                        <div
                                                            className="player-popup-surface absolute right-0 z-20 mt-2 w-64 max-w-[min(18rem,calc(100vw-1.5rem))] max-h-64 overflow-y-auto rounded-xl border border-white/15 p-2 shadow-2xl"
                                                            data-tv-select-menu="1"
                                                        >
                                                            {playlists.map((playlist) => (
                                                                <button
                                                                    key={playlist.ratingKey}
                                                                    type="button"
                                                                    onClick={async () => {
                                                                        try {
                                                                            await addMediaPlayerPlaylistItem(playlist.ratingKey, item.ratingKey);
                                                                            setPlaylistMessage(t('mediaPlayerPage.addedToPlaylist', { name: playlist.title }));
                                                                            setPlaylistOpen(false);
                                                                        } catch {
                                                                            setPlaylistMessage(t('mediaPlayerPage.playError'));
                                                                        }
                                                                    }}
                                                                    className="block w-full rounded-lg px-3 py-2 text-left text-xs font-bold text-white hover:bg-white/10"
                                                                >
                                                                    {playlist.title}
                                                                </button>
                                                            ))}
                                                            <form
                                                                className="mt-2 flex gap-1"
                                                                onSubmit={async (event) => {
                                                                    event.preventDefault();
                                                                    const title = newPlaylistName.trim();
                                                                    if (!title) return;
                                                                    try {
                                                                        const created = await createMediaPlayerPlaylist(title, item.ratingKey);
                                                                        if (created.item?.ratingKey) {
                                                                            setPlaylists((prev) => [created.item, ...prev]);
                                                                        }
                                                                        setNewPlaylistName('');
                                                                        setPlaylistMessage(t('mediaPlayerPage.addedToPlaylist', { name: title }));
                                                                        setPlaylistOpen(false);
                                                                    } catch {
                                                                        setPlaylistMessage(t('mediaPlayerPage.playError'));
                                                                    }
                                                                }}
                                                            >
                                                                <input
                                                                    value={newPlaylistName}
                                                                    onChange={(event) => setNewPlaylistName(event.target.value)}
                                                                    placeholder={t('mediaPlayerPage.playlistName')}
                                                                    className="min-w-0 flex-1 rounded-lg border border-white/15 bg-white/5 px-2 py-1.5 text-xs text-white"
                                                                />
                                                                <button type="submit" className="rounded-lg bg-plex px-2 py-1.5 text-[10px] font-black text-black">
                                                                    {t('mediaPlayerPage.createPlaylist')}
                                                                </button>
                                                            </form>
                                                        </div>
                                                    ) : null}
                                                </div>
                                            ) : null}
                                            {item.type === 'movie' || item.type === 'episode' ? (
                                                <TvButton
                                                    type="button"
                                                    data-tv-item="1"
                                                    data-tv-action="1"
                                                    data-tv-key={`info:${item.ratingKey}`}
                                                    style={phoneUi ? { display: 'none' } : undefined}
                                                    onClick={() => setFileInfoOpen(true)}
                                                    title={t('mediaPlayerPage.fileInfo')}
                                                    aria-label={t('mediaPlayerPage.fileInfo')}
                                                    className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10"
                                                >
                                                    <Info className="h-4 w-4" />
                                                    <span className="media-details-action-label">{t('mediaPlayerPage.fileInfo')}</span>
                                                </TvButton>
                                            ) : null}
                                            <PlayerItemMenu
                                                variant="toolbar"
                                                item={item}
                                                onOpenItem={onOpenItem}
                                                isAdmin={isAdmin}
                                                playlistsEnabled={playlistsEnabled && settings.showPlaylists}
                                                mediaIndex={mediaIndex}
                                                audioStreamId={audioStreamId}
                                                subtitleStreamId={subtitleStreamId}
                                                audioTracks={audioTrackOptions.map((row) => ({
                                                    id: String(row.id),
                                                    label: String(row.displayTitle || row.language || t('mediaPlayerPage.audio')),
                                                }))}
                                                subtitleTracks={subtitleTrackOptions.map((row) => ({
                                                    id: String(row.id),
                                                    label: String(row.displayTitle || row.language || t('mediaPlayerPage.subtitles')),
                                                }))}
                                                onAudioChange={onAudioTrackChange}
                                                onSubtitleChange={onSubtitleTrackChange}
                                                onPlay={onPlay}
                                                onPlayNext={onPlayNext}
                                                onWatchTogether={onWatchTogether}
                                                onWatchedChange={onWatchedChange}
                                                onWatchSet={kotlinWrites ? (watched) => { void kotlinWriteEvent({ type: 'watchedSet', next: watched }); } : undefined}
                                                onDeleted={() => onBack()}
                                                onToast={onToast}
                                            />
                                            </div>
                                            {movieTechPills.length ? (
                                                <div className="media-details-episode-tech media-details-movie-tech">
                                                    {movieTechPills.map((pill) => (
                                                        <span
                                                            key={`${pill.key}-${pill.label}`}
                                                            className={`player-file-pill player-file-pill--${pill.tone}`}
                                                        >
                                                            {pill.label}
                                                        </span>
                                                    ))}
                                                    {movieTrackChips?.audio ? (
                                                        <span className="player-track-chip">
                                                            <Volume2 className="h-[1em] w-[1em] shrink-0" aria-hidden />
                                                            {movieTrackChips.audio}
                                                        </span>
                                                    ) : null}
                                                    {movieTrackChips ? (
                                                        <span className="player-track-chip">
                                                            <Captions className="h-[1em] w-[1em] shrink-0" aria-hidden />
                                                            {movieTrackChips.subtitles}
                                                        </span>
                                                    ) : null}
                                                </div>
                                            ) : null}
                                        </div>
                                        {settings.showPlaylists && playlistMessage ? (
                                            <p className="text-[11px] font-bold text-plex">{playlistMessage}</p>
                                        ) : null}
                                    </div>
                                ) : null}
                                {isBillboardTitle ? (
                                    <div className="media-details-billboard-meta light-on-media flex flex-col items-start gap-2 md:hidden">
                                        {seasonLabel ? (
                                            <p className="text-sm font-bold text-white/85">{seasonLabel}</p>
                                        ) : null}
                                        {titleMetaBlock}
                                    </div>
                                ) : null}
                                {phoneUi ? null : (
                                <OverviewFacts
                                    item={item}
                                    onOpenPerson={onOpenPerson}
                                    onOpenItem={onOpenItem}
                                    onOpenStudio={onOpenStudio}
                                    aside={phoneUi ? null : didYouKnowWidget}
                                />
                                )}
                                {phoneUi && (item.type === 'show' || item.type === 'season') ? null : <OverviewLinks item={item} />}
                                {mediaInfoSection}
                                </>
                                ) : null}
                            </div>
                        </div>
                    </div>

                    {item.type === 'episode' ? (
                    <div className="media-details-episode-play media-details-panel mt-5 flex w-full min-w-0 flex-col gap-5">
                        {(canPlay
                            || (item.versions || []).length > 1
                            || trailer
                            || item.mediaInfo?.length
                            || !loading
                        ) ? (
                            <div className="media-details-actions flex flex-col gap-2">
                                <div className="relative z-20 flex flex-wrap items-center gap-2 overflow-visible" data-tv-rail="1" data-tv-row="1" data-tv-row-id={`actions:${item.ratingKey}`} data-tv-action-row="1">
                                    {canPlay ? (
                                        <TvButton
                                            type="button"
                                            data-tv-item="1"
                                            data-tv-action="1"
                                            data-tv-play="1"
                                            data-tv-resume={resumeFraction > 0 ? "1" : undefined}
                                            data-tv-key={`play:${item.ratingKey}`}
                                            onClick={onPlayPress}
                                            disabled={playing || playbackActive}
                                            className={playButtonClass}
                                        >
                                            {playing || playbackActive ? <Loader2 className="h-4 w-4 animate-spin" /> : playIcon}
                                            {actionPlayLabel}
                                        </TvButton>
                                    ) : null}
                                    {!phoneUi ? startOverButton : null}
                                    {tvTrailerButton}
                                    {playNextButton}
                                    <div className="media-details-action-chips">
                                    {phoneUi ? watchlistChip : null}
                                    {phoneUi ? null : shuffleChip}
                                            {phoneUi ? null : radioChip}
                                    {!isTvShell && trailer ? (
                                        <TvButton
                                            type="button"
                                            data-tv-item="1"
                                            data-tv-action="1"
                                            data-tv-key={`trailer:${item.ratingKey}`}
                                            onClick={openTrailer}
                                            disabled={playing || playbackActive}
                                            title={t('mediaPlayerPage.trailer')}
                                            aria-label={t('mediaPlayerPage.trailer')}
                                            className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10 disabled:opacity-50"
                                        >
                                            <Film className="h-4 w-4" />
                                            <span className="media-details-action-label">{t('mediaPlayerPage.trailer')}</span>
                                        </TvButton>
                                    ) : null}
                                    {phoneUi ? rateChip : null}
                                    <TvButton
                                        type="button"
                                        data-tv-item="1"
                                        data-tv-action="1"
                                        data-tv-key={`watched:${item.ratingKey}`}
                                        onClick={onWatchedPress}
                                        title={watchedTarget.watched ? t('mediaPlayerPage.markUnwatched') : t('mediaPlayerPage.markWatched')}
                                        aria-label={watchedTarget.watched ? t('mediaPlayerPage.markUnwatched') : t('mediaPlayerPage.markWatched')}
                                        className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10"
                                    >
                                        {phoneUi ? <CircleCheck className={`h-4 w-4${watchedTarget.watched ? ' text-plex' : ''}`} /> : (watchedTarget.watched ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />)}
                                        <span className="media-details-action-label">{phoneUi ? actionWatchedLabel : (watchedTarget.watched ? t('mediaPlayerPage.markUnwatched') : t('mediaPlayerPage.markWatched'))}</span>
                                    </TvButton>
                                    {phoneUi ? null : watchlistChip}
                                    {phoneUi ? null : watchTogetherChip}
                                    {settings.showPlaylists ? (
                                        <div className="relative media-details-action-slot media-details-playlist-slot" style={phoneUi ? { display: 'none' } : undefined}>
                                            <TvButton
                                                type="button"
                                                data-tv-item="1"
                                                data-tv-action="1"
                                                data-tv-key={`playlist:${item.ratingKey}`}
                                                onClick={() => setPlaylistOpen((open) => !open)}
                                                title={t('mediaPlayerPage.addToPlaylist')}
                                                aria-label={t('mediaPlayerPage.addToPlaylist')}
                                                className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10"
                                            >
                                                <ListPlus className="h-4 w-4" />
                                                <span className="media-details-action-label">{phoneUi ? actionPlaylistLabel : t('mediaPlayerPage.addToPlaylist')}</span>
                                            </TvButton>
                                            {playlistOpen ? (
                                                <div
                                                    className="player-popup-surface absolute right-0 z-20 mt-2 w-64 max-w-[min(18rem,calc(100vw-1.5rem))] max-h-64 overflow-y-auto rounded-xl border border-white/15 p-2 shadow-2xl"
                                                    data-tv-select-menu="1"
                                                >
                                                    {playlists.map((playlist) => (
                                                        <button
                                                            key={playlist.ratingKey}
                                                            type="button"
                                                            onClick={async () => {
                                                                try {
                                                                    await addMediaPlayerPlaylistItem(playlist.ratingKey, item.ratingKey);
                                                                    setPlaylistMessage(t('mediaPlayerPage.addedToPlaylist', { name: playlist.title }));
                                                                    setPlaylistOpen(false);
                                                                } catch {
                                                                    setPlaylistMessage(t('mediaPlayerPage.playError'));
                                                                }
                                                            }}
                                                            className="block w-full rounded-lg px-3 py-2 text-left text-xs font-bold text-white hover:bg-white/10"
                                                        >
                                                            {playlist.title}
                                                        </button>
                                                    ))}
                                                    <form
                                                        className="mt-2 flex gap-1"
                                                        onSubmit={async (event) => {
                                                            event.preventDefault();
                                                            const title = newPlaylistName.trim();
                                                            if (!title) return;
                                                            try {
                                                                const created = await createMediaPlayerPlaylist(title, item.ratingKey);
                                                                if (created.item?.ratingKey) {
                                                                    setPlaylists((prev) => [created.item, ...prev]);
                                                                }
                                                                setNewPlaylistName('');
                                                                setPlaylistMessage(t('mediaPlayerPage.addedToPlaylist', { name: title }));
                                                                setPlaylistOpen(false);
                                                            } catch {
                                                                setPlaylistMessage(t('mediaPlayerPage.playError'));
                                                            }
                                                        }}
                                                    >
                                                        <input
                                                            value={newPlaylistName}
                                                            onChange={(event) => setNewPlaylistName(event.target.value)}
                                                            placeholder={t('mediaPlayerPage.playlistName')}
                                                            className="min-w-0 flex-1 rounded-lg border border-white/15 bg-white/5 px-2 py-1.5 text-xs text-white"
                                                        />
                                                        <button type="submit" className="rounded-lg bg-plex px-2 py-1.5 text-[10px] font-black text-black">
                                                            {t('mediaPlayerPage.createPlaylist')}
                                                        </button>
                                                    </form>
                                                </div>
                                            ) : null}
                                        </div>
                                    ) : null}
                                    <TvButton
                                        type="button"
                                        data-tv-item="1"
                                        data-tv-action="1"
                                        data-tv-key={`info:${item.ratingKey}`}
                                        style={phoneUi ? { display: 'none' } : undefined}
                                        onClick={() => setFileInfoOpen(true)}
                                        title={t('mediaPlayerPage.fileInfo')}
                                        aria-label={t('mediaPlayerPage.fileInfo')}
                                        className="inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10"
                                    >
                                        <Info className="h-4 w-4" />
                                        <span className="media-details-action-label">{t('mediaPlayerPage.fileInfo')}</span>
                                    </TvButton>
                                    <PlayerItemMenu
                                        variant="toolbar"
                                        item={item}
                                        onOpenItem={onOpenItem}
                                        isAdmin={isAdmin}
                                        playlistsEnabled={playlistsEnabled && settings.showPlaylists}
                                        mediaIndex={mediaIndex}
                                        audioStreamId={audioStreamId}
                                        subtitleStreamId={subtitleStreamId}
                                        audioTracks={audioTrackOptions.map((row) => ({
                                            id: String(row.id),
                                            label: String(row.displayTitle || row.language || t('mediaPlayerPage.audio')),
                                        }))}
                                        subtitleTracks={subtitleTrackOptions.map((row) => ({
                                            id: String(row.id),
                                            label: String(row.displayTitle || row.language || t('mediaPlayerPage.subtitles')),
                                        }))}
                                        onAudioChange={onAudioTrackChange}
                                        onSubtitleChange={onSubtitleTrackChange}
                                        onPlay={onPlay}
                                        onPlayNext={onPlayNext}
                                        onWatchTogether={onWatchTogether}
                                        onWatchedChange={onWatchedChange}
                                        onWatchSet={kotlinWrites ? (watched) => { void kotlinWriteEvent({ type: 'watchedSet', next: watched }); } : undefined}
                                        onDeleted={() => onBack()}
                                        onToast={onToast}
                                    />
                                    </div>
                                </div>
                                {settings.showPlaylists && playlistMessage ? (
                                    <p className="text-[11px] font-bold text-plex">{playlistMessage}</p>
                                ) : null}
                            </div>
                        ) : null}
                        {phoneUi ? mediaInfoSection : (
                        <OverviewFacts
                            item={item}
                            onOpenPerson={onOpenPerson}
                            onOpenItem={onOpenItem}
                            onOpenStudio={onOpenStudio}
                            aside={
                                <OverviewFactsSpotlight
                                    item={item}
                                    onOpenStudio={onOpenStudio}
                                    factMediaType={null}
                                    factMediaId={0}
                                    factTitle={factTitle}
                                    previous={neighbors.previous}
                                    next={neighbors.next}
                                    onOpenItem={onOpenItem}
                                    onPlayNeighbor={(row) => onPlay(row)}
                                />
                            }
                            underDetails={mediaInfoSection}
                        />
                        )}
                        {phoneUi ? null : <OverviewLinks item={item} />}
                        {phoneUi ? null : (
                        <p className="player-episode-swipe-hint md:hidden text-center text-[10px] font-semibold uppercase tracking-[0.16em] text-muted">
                            {t('mediaPlayerPage.swipeEpisodesHint')}
                        </p>
                        )}
                    </div>
                    ) : null}

                    {!isTvShell && loading && !children.length && (item.type === 'show' || item.type === 'season') ? (
                        <div className="media-details-episodes mt-6" aria-busy="true" aria-label={t('mediaPlayerPage.loading')}>
                            <DiscoverHomeRowSkeleton />
                        </div>
                    ) : null}

                    {musicTracks.length ? (
                        <MediaPlayerMusicTracks
                            tracks={musicTracks}
                            activeKey={nowPlayingTrackKey || (item.type === 'track' ? item.ratingKey : null)}
                            onPlayTrack={(row) => onPlay(row, { playFromHere: true, skipResume: true, offsetMs: 0 })}
                        />
                    ) : null}

                    {item.type === 'artist' && popularTracks.length ? (
                        <MediaPlayerMusicTracks
                            tracks={popularTracks}
                            title={t('mediaPlayerPage.popularTracks')}
                            ranked
                            rowId={`popular:${item.ratingKey}`}
                            activeKey={nowPlayingTrackKey}
                            onPlayTrack={(row) => onPlay(row, { skipResume: true, offsetMs: 0 })}
                        />
                    ) : null}

                    {musicAlbums.length ? (
                        <div className="mt-6">
                            <PlayerRail
                                title={t('mediaPlayerPage.albums')}
                                rowId={`albums:${item.ratingKey}`}
                                items={musicAlbums}
                                density={musicPosterDensity}
                                aspect="square"
                                onOpenItem={onOpenItem}
                                onPlay={onPlay}
                            />
                        </div>
                    ) : null}

                    {seasonChildren.length && !isEpisodeGrid && !phoneListEpisodes.length && !musicItem ? (
                    <section className="media-details-seasons mt-6" data-tv-row="1" data-tv-row-id={`seasons:${item.ratingKey}`}>
                        <SectionHeading>
                            {phoneUi
                                ? t('mediaPlayerPage.seasonCountHeading', { count: seasonChildren.length })
                                : isTvShell
                                ? t(seasonChildren.length === 1 ? 'common.seasonCount' : 'common.seasonCount_plural', { count: seasonChildren.length })
                                : t('mediaPlayerPage.seasons')}
                        </SectionHeading>
                        <Carousel posterRow flush>
                            {seasonChildren.map((row) => {
                                const leaf = Number(row.leafCount || 0);
                                const viewed = Number(row.viewedLeafCount || 0);
                                const seasonWatched = Boolean(row.watched) || (leaf > 0 && viewed >= leaf);
                                return (
                                <div
                                    key={row.ratingKey}
                                    className="group w-[7.25rem] shrink-0 snap-start sm:w-[8.25rem] lg:w-[9rem]"
                                    data-tv-season-poster="1"
                                >
                                    <TvButton
                                        type="button"
                                        data-tv-item="1"
                                        data-tv-season-poster-btn="1"
                                        data-tv-key={row.ratingKey}
                                        onClick={() => {
                                            if (row.ratingKey) {
                                                void fetchMediaPlayerItem(row.ratingKey, {
                                                    core: true,
                                                    serverId: row.serverId || item.serverId || serverId || null,
                                                });
                                            }
                                            onOpenItem({
                                                ...row,
                                                thumb: row.thumb || item.thumb,
                                                art: row.art || item.art,
                                                showTitle: row.showTitle || item.title || item.showTitle,
                                            });
                                        }}
                                        className="relative z-0 block w-full overflow-visible rounded-[12px] border-0 bg-transparent p-0 text-left outline-none"
                                        aria-label={row.title}
                                    >
                                        <div
                                            data-tv-season-art="1"
                                            className="player-poster-frame relative overflow-hidden rounded-[12px] border border-white/10 bg-black/30"
                                        >
                                            {row.thumb || item.thumb ? (
                                                <FadeImg
                                                    src={plexImageUrl(row.thumb || item.thumb, 300, 450, { quality: PLAYER_POSTER_QUALITY })}
                                                    alt=""
                                                    className="aspect-[2/3] w-full object-cover transition-transform group-hover:scale-[1.03]"
                                                />
                                            ) : (
                                                <NoPosterPlaceholder />
                                            )}
                                            {seasonWatched ? (
                                                <span
                                                    title={t('mediaPlayerPage.watched')}
                                                    className={seasonTickClass}
                                                >
                                                    <Check className="h-3.5 w-3.5 stroke-[2.5]" />
                                                </span>
                                            ) : null}
                                        </div>
                                    </TvButton>
                                    <div className="player-season-title mt-2.5 truncate text-sm font-bold text-text group-hover:text-plex sm:text-[0.95rem]">{row.title}</div>
                                    {row.leafCount ? (
                                        <div className="player-season-count mt-0.5 text-xs text-muted sm:text-[0.8rem]">{t('common.episodeCount', { count: row.leafCount })}</div>
                                    ) : null}
                                </div>
                                );
                            })}
                        </Carousel>
                    </section>
                    ) : null}

                    {phoneListEpisodes.length ? (
                    <PhoneEpisodeList
                        rows={phoneListEpisodes}
                        heading={t('mediaPlayerPage.episodeCountHeading', { count: phoneListEpisodes.length })}
                        locale={locale}
                        playLabel={startLabel}
                        resumeLabel={t('mediaPlayerPage.resume')}
                        onPlayEpisode={(row) => {
                            // Like the Plex app: a tap opens the episode's page (Watch is on it), it does not start playing.
                            if (row.ratingKey) {
                                void fetchMediaPlayerItem(row.ratingKey, {
                                    core: true,
                                    serverId: row.serverId || item.serverId || serverId || null,
                                });
                            }
                            onOpenItem({
                                ...row,
                                thumb: row.thumb || item.thumb,
                                art: row.art || item.art,
                                showTitle: row.showTitle || item.title || item.showTitle,
                            });
                        }}
                        hideSpoiler={(row) => hideEpisodeSpoilers(settings, row)}
                    />
                    ) : showTvEpisodeSkeletons ? (
                    <TvEpisodeRailSkeleton label={t('mediaPlayerPage.loading')} />
                    ) : tvEpisodeRows.length ? (
                    <section className="media-details-episodes mt-6" data-tv-row="1" data-tv-row-id={`episodes:${item.ratingKey}`}>
                        {isTvShell ? null : (
                            <SectionHeading>{t('mediaPlayerPage.episodes')}</SectionHeading>
                        )}
                        <div className="media-details-episodes-stage">
                        {isTvShell && hubTechPills.length ? (
                            <div
                                key={`tech:${hubItem.ratingKey || spotlightKey}`}
                                className="media-details-episode-tech media-details-hub-meta-swap"
                            >
                                {hubTechPills.map((pill) => (
                                    <span
                                        key={`${pill.key}-${pill.label}`}
                                        className={`player-file-pill player-file-pill--${pill.tone}`}
                                    >
                                        {pill.label}
                                    </span>
                                ))}
                                {hubTrackChips?.audio ? (
                                    <span className="player-track-chip">
                                        <Volume2 className="h-[1em] w-[1em] shrink-0" aria-hidden />
                                        {hubTrackChips.audio}
                                    </span>
                                ) : null}
                                {hubTrackChips ? (
                                    <span className="player-track-chip">
                                        <Captions className="h-[1em] w-[1em] shrink-0" aria-hidden />
                                        {hubTrackChips.subtitles}
                                    </span>
                                ) : null}
                            </div>
                        ) : null}
                        <div className="media-details-episodes-rail">
                        {nativeOn && isTvShell && !nativeItemPage ? (
                            <NativeEpisodeRailBridge
                                rows={tvEpisodeRows}
                                hideSpoiler={(row) => hideEpisodeSpoilers(settings, row)}
                                focusKey={String(spotlightKey || item.ratingKey)}
                                actions={episodeCardActions}
                            />
                        ) : null}
                        <Carousel posterRow flush>
                            {tvEpisodeRows.map((raw) => {
                                const row = raw.type === 'episode' ? applyRememberedProgress(raw) : raw;
                                return (
                                    <DetailsEpisodeCard
                                        key={row.ratingKey}
                                        row={row}
                                        isCurrent={isTvShell && String(row.ratingKey) === String(spotlightKey || item.ratingKey)}
                                        isTvShell={isTvShell}
                                        playLabel={shouldOfferResume(row)
                                            ? t('mediaPlayerPage.resume')
                                            : (isTvShell && !musicItem ? t('mediaPlayerPage.watch') : t('mediaPlayerPage.play'))}
                                        settings={settings}
                                        locale={locale}
                                        actions={episodeCardActions}
                                    />
                                );
                            })}
                        </Carousel>
                        </div>
                        </div>
                    </section>
                    ) : null}
                    {isTvShell && (item.type === 'episode' || item.type === 'season') && hubCastPeople.length ? (
                    <section
                        className="media-details-episode-cast-wrap"
                        data-tv-row="1"
                        data-tv-row-id={`cast:${hubItem.ratingKey || item.ratingKey}`}
                    >
                        <h3 className="media-details-episode-cast-heading">{t('mediaPlayerPage.castAndCrew')}</h3>
                        <div className="media-details-episode-cast" data-tv-rail="1">
                            {hubCastPeople.slice(0, 12).map((actor) => (
                                <TvButton
                                    key={`hub-cast-${actor.id || actor.name}`}
                                    type="button"
                                    data-tv-item="1"
                                    data-tv-cast="1"
                                    data-tv-key={`cast:${actor.id || actor.name}`}
                                    // Same card as the movie page's Top Cast (photo, width, text): one size everywhere.
                                    className="media-details-episode-cast-person group flex flex-col items-center gap-3 w-44 flex-shrink-0 snap-start text-center outline-none"
                                    onClick={() => onOpenPerson({
                                        id: actor.id || actor.name,
                                        name: actor.name,
                                        thumb: actor.thumb,
                                    })}
                                >
                                    <CastAvatar name={actor.name} thumb={actor.thumb} />
                                    <div className="w-full px-1">
                                        <div className="media-details-episode-cast-name player-cast-name text-sm font-bold text-text leading-tight line-clamp-2">{actor.name}</div>
                                        {actor.role ? (
                                            <div className="media-details-episode-cast-role player-cast-role text-xs text-muted mt-1 leading-snug line-clamp-2">{actor.role}</div>
                                        ) : null}
                                    </div>
                                </TvButton>
                            ))}
                        </div>
                    </section>
                    ) : null}
                </div>
            </div>

            <div className="media-details-lower media-details-inset relative z-10 w-full mt-2 md:mt-4 flex flex-col gap-8 md:gap-10 bg-transparent max-w-none mx-0 pr-6 xl:pr-10">

                {nativeOn && isTvShell && (item.type === 'episode' || item.type === 'season') && !loading && !nativeItemPage ? (
                    <DetailsNativeText
                        item={item}
                        chips={hubMetaChips}
                        ratings={hubItem.ratings ? toCombinedRatings(hubItem.ratings, settings.ratingSources) : null}
                        tmdbScore={settings.ratingSources.tmdb ? hubTmdbScore : null}
                        tvdbScore={settings.ratingSources.tvdb ? hubTvdbScore : null}
                        premiere=""
                        summary={String(hubSummary || '')}
                        heading={String(hubItem.title || '')}
                    />
                ) : null}

                {nativeOn && isTvShell && (item.type === 'movie' || item.type === 'show') && !loading && !nativeItemPage ? (
                    <DetailsNativeText
                        item={item}
                        chips={metaChips}
                        ratings={toCombinedRatings(hubItem.ratings || item.ratings, settings.ratingSources)}
                        tmdbScore={settings.ratingSources.tmdb ? tmdbScore : null}
                        tvdbScore={settings.ratingSources.tvdb ? tvdbScore : null}
                        premiere={premiereLine}
                        summary={String(hubSummary || '')}
                    />
                ) : null}

                {nativeItemPage ? (
                    <DetailsNativePage
                        item={item}
                        logoFailed={logoFailed}
                        chips={isEpisodeHub ? hubMetaChips : metaChips}
                        ratings={toCombinedRatings(hubItem.ratings || item.ratings, settings.ratingSources)}
                        tmdbScore={settings.ratingSources.tmdb ? (isEpisodeHub ? hubTmdbScore : tmdbScore) : null}
                        tvdbScore={settings.ratingSources.tvdb ? (isEpisodeHub ? hubTvdbScore : tvdbScore) : null}
                        premiere={isEpisodeHub ? "" : premiereLine}
                        summary={String(hubSummary || '')}
                        castSub={directedByLine || undefined}
                        techSpec={(() => {
                            const pills = item.type === 'movie' ? movieTechPills : isEpisodeHub ? hubTechPills : [];
                            const tracks = item.type === 'movie' ? movieTrackChips : isEpisodeHub ? hubTrackChips : null;
                            return { pills: pills.map((pill) => ({ l: pill.label, tone: String(pill.tone || '') })), audio: tracks?.audio || '', subs: tracks?.subtitles || '', tracks: !!tracks };
                        })()}
                        hubFacts={isEpisodeHub ? {
                            item: { type: item.type, ratingKey: item.ratingKey, parentRatingKey: item.parentRatingKey || '', contentRating: item.contentRating || '', leafCount: item.leafCount ?? null, viewedLeafCount: item.viewedLeafCount ?? null, commonSenseMedia: item.commonSenseMedia?.ageLabel ? { ageLabel: item.commonSenseMedia.ageLabel } : null, ratings: item.ratings || null },
                            hub: { type: hubItem.type, ratingKey: hubItem.ratingKey, index: hubItem.index ?? null, parentIndex: hubItem.parentIndex ?? null, title: hubItem.title || '', summary: hubItem.summary || '', contentRating: hubItem.contentRating || '', originallyAvailableAt: hubItem.originallyAvailableAt ?? null, year: hubItem.year ?? null, durationMs: hubItem.durationMs ?? null, audienceRating: hubItem.audienceRating ?? null, watched: hubItem.watched === true, grandparentRatingKey: hubItem.grandparentRatingKey || '', commonSenseMedia: hubItem.commonSenseMedia?.ageLabel ? { ageLabel: hubItem.commonSenseMedia.ageLabel } : null, ratings: hubItem.ratings || null, guestStars: hubItem.guestStars || [], cast: hubItem.cast || [], parentRatingKey: hubItem.parentRatingKey || '', versions: (hubItem.versions || []).slice(0, 1), mediaInfo: (hubItem.mediaInfo || []).slice(0, 1) },
                            showKey: showKey || '',
                            seasons: showSeasons.map((s) => ({ ratingKey: s.ratingKey, title: s.title || '', index: s.index ?? null })),
                            activeKey: String(pendingSeasonKey || (item.type === 'season' ? item.ratingKey : (item.parentRatingKey || ''))),
                            rows: tvEpisodeRows.map((raw) => { const r = raw.type === 'episode' ? applyRememberedProgress(raw) : raw; return { ratingKey: r.ratingKey, type: r.type, thumb: r.thumb || '', index: r.index ?? null, watched: r.watched === true, viewOffsetMs: r.viewOffsetMs ?? null, durationMs: r.durationMs ?? null, grandparentRatingKey: r.grandparentRatingKey || '' }; }),
                            spoilerShows: settings.spoilerShows,
                        } : undefined}
                        chipFacts={{ hdrMedia: (onDeck?.mediaInfo?.length ? onDeck : item)?.mediaInfo, mediaIndex, locale, dateFormat: settings.dateFormat, ratingSources: settings.ratingSources, showNewSeasonBadge: settings.showNewSeasonBadge }}
                        techTracks={item.type === 'movie' ? {
                            audio: audioTrackOptions.find((row) => String(row.id) === String(audioStreamId)) || audioTrackOptions[0] || null,
                            sub: subtitleTrackOptions.find((row) => String(row.id) === String(subtitleStreamId)) || null,
                        } : undefined}
                        tech={item.type === 'movie' ? movieTechPills.map((pill) => pill.label) : isEpisodeHub ? hubTechPills.map((pill) => pill.label) : []}
                        cast={isEpisodeHub ? hubCastPeople : cast}
                        heading={isEpisodeHub ? String(hubItem.title || '') : undefined}
                        tabs={isEpisodeHub && showSeasons.length ? [
                            ...(showKey ? [{ key: `show:${showKey}`, label: 'Show', active: false, onOpen: () => openCrumb(showKey) }] : []),
                            ...showSeasons.map((season) => ({
                                key: `season:${season.ratingKey}`,
                                label: seasonPillLabel(season),
                                active: String(season.ratingKey) === String(pendingSeasonKey || (item.type === 'season' ? item.ratingKey : (item.parentRatingKey || ''))),
                                onOpen: () => onSeasonPill(season),
                            })),
                        ] : undefined}
                        episodes={isEpisodeHub ? tvEpisodeRows.map((raw) => {
                            const row = raw.type === 'episode' ? applyRememberedProgress(raw) : raw;
                            return { key: String(row.ratingKey), img: row.thumb ? nativeAbsoluteUrl(plexImageUrl(row.thumb, 720, 405, { quality: PLAYER_POSTER_QUALITY })) : '', label: row.index != null ? `E${row.index}` : '', watched: row.watched === true, progress: Math.round(progressPercent(row)) / 100, spoiler: !!hideEpisodeSpoilers(settings, row) };
                        }) : undefined}
                        initialFocus={isEpisodeHub ? `ep~${String(spotlightKey || item.ratingKey)}` : undefined}
                        onSpotlight={isEpisodeHub ? (key) => episodeCardActions.current.spotlight(key) : undefined}
                        related={item.type === 'show' && seasonChildren.length
                            ? [{ identifier: 'seasons', title: t(seasonChildren.length === 1 ? 'common.seasonCount' : 'common.seasonCount_plural', { count: seasonChildren.length }), items: seasonChildren.map((row) => ({ ...row, thumb: row.thumb || item.thumb, art: row.art || item.art, showTitle: row.showTitle || item.title || item.showTitle })) }, ...related]
                            : related}
                        extraCards={isEpisodeHub || !extras.length ? undefined : extras.map((x) => ({ key: String(x.ratingKey), img: x.thumb ? nativeAbsoluteUrl(plexImageUrl(x.thumb, 426, 240, { quality: PLAYER_POSTER_QUALITY })) : '', title: String(x.title || ''), sub: `${isPlayerTrailer(x) ? t('mediaPlayerPage.trailer') : (x.extraSubtype || x.type)}${x.durationMs ? ` · ${formatPlayerDuration(x.durationMs)}` : ''}` }))}
                        castTitle={isEpisodeHub ? t('mediaPlayerPage.castAndCrew') : t('media.topCast')}
                        onOpenItem={onOpenItem}
                        onOpenPerson={onOpenPerson}
                    />
                ) : null}

                {nativeOn && isTvShell && !loading && !nativeItemPage ? <NativeDetailActionsBridge /> : null}
                {nativeOn && isTvShell && !loading && !nativeItemPage && (item.type === 'episode' || item.type === 'season') && showSeasons.length ? <NativeSeasonTabsBridge /> : null}

                {nativeOn && isTvShell && !nativeItemPage && !(item.type === 'episode' || item.type === 'season') ? (
                    <DetailsNativeRails
                        itemKey={String(item.ratingKey)}
                        cast={cast}
                        guests={item.guestStars}
                        related={related}
                    />
                ) : null}

                {item.guestStars?.length && !(isTvShell && (item.type === 'episode' || item.type === 'season')) ? (
                    <section className="border-t border-border pt-8" data-tv-rail="1" data-tv-row="1" data-tv-row-id={`guests:${item.ratingKey}`}>
                        <SectionHeading>{t('mediaPlayerPage.guestStars')}</SectionHeading>
                        <Carousel>
                            {item.guestStars.slice(0, 15).map((actor) => (
                                <TvButton
                                    key={`guest-${actor.id}-${actor.name}`}
                                    type="button"
                                    data-tv-item="1"
                                    data-tv-cast="1"
                                    data-tv-key={String(actor.id || actor.name)}
                                    onClick={() => onOpenPerson({
                                        id: actor.id || actor.name,
                                        name: actor.name,
                                        thumb: actor.thumb,
                                    })}
                                    className="group flex flex-col items-center gap-3 w-44 flex-shrink-0 snap-start text-center outline-none"
                                >
                                    <CastAvatar name={actor.name} thumb={actor.thumb} />
                                    <div className="w-full px-1">
                                        <div className="player-cast-name text-sm font-bold text-text leading-tight line-clamp-2 group-hover:text-plex">{actor.name}</div>
                                        {actor.role ? (
                                            <div className="player-cast-role text-xs text-muted mt-1 leading-snug line-clamp-2">{actor.role}</div>
                                        ) : null}
                                    </div>
                                </TvButton>
                            ))}
                        </Carousel>
                    </section>
                ) : null}

                {cast.length && !(isTvShell && (item.type === 'episode' || item.type === 'season')) ? (
                    <section className="media-details-cast border-t border-border pt-8" data-tv-rail="1" data-tv-row="1" data-tv-row-id={`cast:${item.ratingKey}`}>
                        <SectionHeading aside={directedByLine || undefined}>{phoneUi ? t('mediaPlayerPage.castAndCrew') : t('media.topCast')}</SectionHeading>
                        <Carousel>
                            {cast.slice(0, 15).map((actor) => (
                                <TvButton
                                    key={`${actor.id}-${actor.name}`}
                                    type="button"
                                    data-tv-item="1"
                                    data-tv-cast="1"
                                    data-tv-key={String(actor.id || actor.name)}
                                    onClick={() => onOpenPerson({
                                        id: actor.id || actor.name,
                                        name: actor.name,
                                        thumb: actor.thumb,
                                    })}
                                    className="group flex flex-col items-center gap-3 w-44 flex-shrink-0 snap-start text-center outline-none"
                                >
                                    <CastAvatar name={actor.name} thumb={actor.thumb} />
                                    <div className="w-full px-1">
                                        <div className="player-cast-name text-sm font-bold text-text leading-tight line-clamp-2 group-hover:text-plex">{actor.name}</div>
                                        {actor.role ? (
                                            <div className="player-cast-role text-xs text-muted mt-1 leading-snug line-clamp-2">{actor.role}</div>
                                        ) : null}
                                    </div>
                                </TvButton>
                            ))}
                        </Carousel>
                    </section>
                ) : null}

                {extras.length && !(isTvShell && (item.type === 'episode' || item.type === 'season')) ? (
                    <section className="border-t border-border pt-8" data-tv-rail="1" data-tv-row="1" data-tv-row-id={`extras:${item.ratingKey}`}>
                        <SectionHeading>{t('mediaPlayerPage.extras')}</SectionHeading>
                        <Carousel posterRow>
                            {extras.map((extra) => (
                                <div key={extra.ratingKey} className="media-details-extra-card group w-64 sm:w-72 flex-shrink-0 snap-start">
                                    <TvButton
                                        type="button"
                                        data-tv-item="1"
                                        data-tv-extra-btn="1"
                                        data-tv-key={extra.ratingKey}
                                        onClick={() => onPlay(extra, { offsetMs: 0, skipResume: true })}
                                        className="relative z-0 block w-full overflow-visible rounded-[12px] border-0 bg-transparent p-0 text-left outline-none"
                                        aria-label={extra.title}
                                    >
                                        <div
                                            data-tv-extra-art="1"
                                            className="player-poster-frame relative overflow-hidden rounded-[12px] border border-white/10 bg-black/30"
                                        >
                                            {extra.thumb ? (
                                                <FadeImg
                                                    src={plexImageUrl(extra.thumb, 426, 240, { quality: PLAYER_POSTER_QUALITY })}
                                                    alt=""
                                                    className="aspect-video w-full object-cover transition-transform group-hover:scale-[1.03]"
                                                />
                                            ) : (
                                                <div className="flex aspect-video items-center justify-center bg-white/5">
                                                    <Play className="h-8 w-8 text-white/70" />
                                                </div>
                                            )}
                                            <div className="absolute inset-0 flex items-center justify-center bg-black/35 opacity-0 transition-opacity group-hover:opacity-100">
                                                <span className="flex h-12 w-12 items-center justify-center rounded-full bg-plex text-white shadow-lg">
                                                    <Play className="h-5 w-5 fill-current" />
                                                </span>
                                            </div>
                                        </div>
                                    </TvButton>
                                    <div className="player-extra-title mt-2 truncate text-sm font-bold text-text group-hover:text-plex group-focus-within:text-plex">{extra.title}</div>
                                    <div className="player-extra-meta mt-0.5 text-sm text-muted sm:text-[0.95rem]">
                                        {isPlayerTrailer(extra) ? t('mediaPlayerPage.trailer') : (extra.extraSubtype || extra.type)}
                                        {extra.durationMs ? ` · ${formatPlayerDuration(extra.durationMs)}` : ''}
                                    </div>
                                </div>
                            ))}
                        </Carousel>
                    </section>
                ) : null}

                {related.length && !(isTvShell && (item.type === 'episode' || item.type === 'season')) ? (
                    <section className="media-details-related border-t border-border pt-8 pb-4 flex flex-col gap-8">
                        {related.map((hub) => (
                            <PlayerRail
                                key={hub.identifier || hub.title}
                                title={hub.title}
                                items={hub.items}
                                density={railPosterDensity}
                                onOpenItem={onOpenItem}
                                onPlay={onPlay}
                            />
                        ))}
                    </section>
                ) : null}
            </div>
            {phoneUi && phonePicker === 'episode' && item.type === 'episode' && phoneSiblings.length > 1 ? (
                <PhoneSheet
                    title={item.showTitle || item.seasonTitle || t('mediaPlayerPage.episodes')}
                    onClose={() => setPhonePicker(null)}
                    footer={(
                        <>
                            {seasonKey ? (
                                <button
                                    type="button"
                                    className="phone-sheet-pill"
                                    onClick={() => { setPhonePicker(null); openCrumb(seasonKey); }}
                                >
                                    {item.seasonTitle
                                        ? t('mediaPlayerPage.goToNamed', { title: item.seasonTitle })
                                        : t('mediaPlayerPage.goToSeason')}
                                </button>
                            ) : null}
                            {showKey ? (
                                <button
                                    type="button"
                                    className="phone-sheet-pill"
                                    onClick={() => { setPhonePicker(null); openCrumb(showKey); }}
                                >
                                    {t('mediaPlayerPage.goToShow')}
                                </button>
                            ) : null}
                        </>
                    )}
                >
                    {phoneSiblings.map((raw) => {
                        const row = applyRememberedProgress(raw);
                        const current = String(row.ratingKey) === String(item.ratingKey);
                        return (
                            <PhoneEpisodeRow
                                key={row.ratingKey}
                                row={row}
                                locale={locale}
                                label={row.title || ''}
                                current={current}
                                spoiler={hideEpisodeSpoilers(settings, row)}
                                onPress={() => {
                                    setPhonePicker(null);
                                    if (!current) {
                                        onOpenItem({
                                            ...row,
                                            showTitle: row.showTitle || item.showTitle,
                                            art: row.art || item.art,
                                        } as PlayerItem);
                                    }
                                }}
                            />
                        );
                    })}
                </PhoneSheet>
            ) : null}
            {phoneUi && phonePicker === 'season' && item.type === 'season' && phoneSeasonList.length > 1 ? (
                <PhoneSheet title={item.showTitle || t('mediaPlayerPage.seasons')} onClose={() => setPhonePicker(null)}>
                    {phoneSeasonList.map((season) => {
                        const current = String(season.ratingKey) === String(item.ratingKey);
                        const leaf = Number(season.leafCount || 0);
                        return (
                            <button
                                key={season.ratingKey}
                                type="button"
                                className={`phone-season-row${current ? ' is-current' : ''}`}
                                aria-current={current ? 'true' : undefined}
                                onClick={() => {
                                    setPhonePicker(null);
                                    if (current) return;
                                    onOpenItem({
                                        ...season,
                                        thumb: season.thumb || item.thumb,
                                        art: season.art || item.art,
                                        showTitle: season.showTitle || item.showTitle,
                                    } as PlayerItem);
                                }}
                            >
                                <span className="phone-season-row-art">
                                    {season.thumb || item.thumb ? (
                                        <FadeImg
                                            src={plexImageUrl(season.thumb || item.thumb, 120, 180, { quality: PLAYER_POSTER_QUALITY })}
                                            alt=""
                                            className="h-full w-full object-cover"
                                        />
                                    ) : null}
                                </span>
                                <span className="phone-episode-row-text">
                                    <span className="phone-episode-row-title">{seasonPillLabel(season)}</span>
                                    {leaf > 0 ? (
                                        <span className="phone-episode-row-date">{t('common.episodeCount', { count: leaf })}</span>
                                    ) : null}
                                </span>
                                {current ? <Check className="h-5 w-5 shrink-0 text-plex" /> : null}
                            </button>
                        );
                    })}
                </PhoneSheet>
            ) : null}
            {fileInfoOpen ? (
                <PlayerFileInfo
                    item={item}
                    mediaIndex={mediaIndex}
                    audioStreamId={audioStreamId}
                    onClose={() => setFileInfoOpen(false)}
                />
            ) : null}
            {versionPickerOpen && (phoneUi || nativeDialogsSupported()) && item ? (
                // Phone and the TV app: the same dialog the rest of the app uses, drawn natively (the web copy stays invisible).
                <PlayerVersionDialog
                    item={{ ...(onDeck || item), versions: versionChoices }}
                    currentIndex={readVersionChoice(item)}
                    onPick={(index) => startPlay(index)}
                    onClose={() => setVersionPickerOpen(false)}
                />
            ) : null}
            {versionPickerOpen && !phoneUi && !nativeDialogsSupported() && typeof document !== 'undefined' ? createPortal(
                <div
                    className={`smp-resume smp-version-dialog${isTvShell ? ' is-tv' : ''}`}
                    role="dialog"
                    aria-modal="true"
                    aria-labelledby="player-version-title"
                    data-tv-version-dialog="1"
                >
                    <div className="smp-resume-scrim" aria-hidden onClick={() => setVersionPickerOpen(false)} />
                    {/* Same small billboard as the Resume prompt: art, logo, then one row per file. */}
                    <div className="smp-resume-card player-resume-dialog-enter">
                        {backdropUrl ? <img className="smp-resume-art" src={backdropUrl} alt="" aria-hidden /> : null}
                        <div className="smp-resume-fade" aria-hidden />
                        <div className="smp-resume-body smp-version-body">
                            <p className="smp-resume-eyebrow">{t('mediaPlayerPage.selectVersion')}</p>
                            {logoUrl && !logoFailed ? (
                                <img className="smp-resume-logo" src={logoUrl} alt={item.title || ''} />
                            ) : null}
                            <h2 id="player-version-title" className={logoUrl && !logoFailed ? 'sr-only' : 'smp-resume-title'}>
                                {item.title}
                            </h2>
                            <div className="smp-version-list" data-tv-rail="1">
                                {versionChoices.map((row, index) => {
                                    const parts = versionChoiceParts(row);
                                    return (
                                        <TvButton
                                            key={row.id || row.mediaIndex}
                                            type="button"
                                            data-tv-item="1"
                                            data-tv-action="1"
                                            data-tv-version-primary={index === 0 ? '1' : undefined}
                                            onClick={() => startPlay(row.mediaIndex)}
                                            className="smp-version-row"
                                            aria-label={versionChoiceLabel(row)}
                                        >
                                            <span className="smp-version-res">{parts.resolution}</span>
                                            <span className="smp-version-detail">{parts.detail || row.label}</span>
                                            {parts.bitrate ? <span className="smp-version-rate">{parts.bitrate}</span> : null}
                                        </TvButton>
                                    );
                                })}
                            </div>
                            <div className="smp-resume-actions">
                                <TvButton
                                    type="button"
                                    data-tv-item="1"
                                    data-tv-action="1"
                                    onClick={() => setVersionPickerOpen(false)}
                                    className="smp-resume-btn"
                                >
                                    <X className="h-[18px] w-[18px] shrink-0" />
                                    {t('common.close')}
                                </TvButton>
                            </div>
                        </div>
                    </div>
                </div>,
                document.body,
            ) : null}
            {heldMenuItem && item && String(heldMenuItem.ratingKey) === String(item.ratingKey) ? (
                // The title this page is about: the very same menu as its ⋯ button.
                <PlayerItemMenu
                    ref={heldMenuRef}
                    variant="toolbar"
                    hideTrigger
                    item={item}
                    onOpenItem={onOpenItem}
                    isAdmin={isAdmin}
                    playlistsEnabled={playlistsEnabled && settings.showPlaylists}
                    mediaIndex={mediaIndex}
                    audioStreamId={audioStreamId}
                    subtitleStreamId={subtitleStreamId}
                    audioTracks={audioTrackOptions.map((row) => ({
                        id: String(row.id),
                        label: String(row.displayTitle || row.language || t('mediaPlayerPage.audio')),
                    }))}
                    subtitleTracks={subtitleTrackOptions.map((row) => ({
                        id: String(row.id),
                        label: String(row.displayTitle || row.language || t('mediaPlayerPage.subtitles')),
                    }))}
                    onAudioChange={onAudioTrackChange}
                    onSubtitleChange={onSubtitleTrackChange}
                    onPlay={onPlay}
                    onPlayNext={onPlayNext}
                    onWatchTogether={onWatchTogether}
                    onWatchedChange={(row, watched) => {
                        onHeldWatchedChange(row, watched);
                        onWatchedChange?.(row, watched);
                    }}
                    onDeleted={() => onBack()}
                    onToast={onToast}
                />
            ) : heldMenuItem ? (
                <PlayerItemMenu
                    ref={heldMenuRef}
                    hideTrigger
                    item={heldMenuItem}
                    onOpenItem={onOpenItem}
                    onPlay={onPlay}
                    onPlayNext={onPlayNext}
                    onWatchTogether={onWatchTogether}
                    isAdmin={isAdmin}
                    playlistsEnabled={playlistsEnabled && settings.showPlaylists}
                    onWatchedChange={onHeldWatchedChange}
                    onToast={onToast}
                />
            ) : null}
            {seasonWatchOpen && item?.type === 'season' ? (
                <PlayerSeasonWatchDialog
                    episodeCount={Number(item.leafCount || 0) || children.filter((row) => row.type === 'episode').length}
                    busy={seasonWatchBusy}
                    tvShell={isTvShell}
                    onConfirm={() => { void confirmSeasonWatched(); }}
                    onClose={() => { if (!seasonWatchBusy) setSeasonWatchOpen(false); }}
                />
            ) : null}
        </div>
        </WeblessContext.Provider>
    );
};
