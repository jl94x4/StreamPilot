import { createSheetSwipe } from './sheetSwipe';
import React, { forwardRef, useEffect, useImperativeHandle, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { askConfirm } from '../shared/confirm';
import { createPortal } from 'react-dom';
import {
    Activity,
    AlignLeft,
    Bookmark,
    BookmarkCheck,
    Captions,
    CheckCircle2,
    ChevronRight,
    Circle,
    Disc,
    Download,
    Eye,
    EyeOff,
    FolderPlus,
    History,
    Image as ImageIcon,
    Info,
    Layers,
    Link2,
    ListPlus,
    ListVideo,
    MoreVertical,
    Music,
    Pencil,
    Play,
    RefreshCw,
    RotateCcw,
    Settings2,
    Shield,
    ShieldCheck,
    Shuffle,
    Star,
    Trash2,
    Tv,
    Volume2,
    XCircle,
    Users,
} from 'lucide-react';
import { useDiscoverI18n } from './host';
import { rectToFixedPixels } from '../shared/ui';
import {
    addMediaPlayerCollectionItem,
    addMediaPlayerPlaylistItem,
    analyzeManageItem,
    createMediaPlayerCollection,
    createMediaPlayerPlaylist,
    deleteMediaPlayerItem,
    fetchMediaPlayerCollectionTargets,
    fetchMediaPlayerItem,
    fetchMediaPlayerPlaylists,
    type CollectionTarget,
    refreshMediaPlayerItemMetadata,
    removeMediaPlayerProgress,
    setMediaPlayerRating,
    setMediaPlayerWatched,
    setMediaPlayerWatchlisted,
    setSeasonEpisodesWatched,
    resolveMediaPlayerDownloadSource,
    startMediaPlayerDownload,
    refreshAfterManageChange,
} from './api';
import { PLAYER_SCROLL_ID } from './paths';
import type { PlayerItem, PlayerPlayOptions } from './types';
import { PlayerClearLogo } from './PlayerClearLogo';
import { PlayerFileInfo } from './PlayerFileInfo';
import { PlayerMoreDetails } from './PlayerMoreDetails';
import { PlayerManageDialog } from './PlayerManageDialog';
import { portalShield } from './portalShield';
import type { ManageView } from './PlayerManageDialog';
import { PlayerSeasonWatchDialog } from './PlayerSeasonWatchDialog';
import { noteFinishedPlayback, playerHasSeveralServers, playerServerNameFor, readPlayerItemCache } from './playerMemory';
import { readPlayerSettings } from './playerSettings';
import { isNativePhoneHomeSupported } from '../plex-client/nativePhoneHome';
import { nativePhoneDetailsDismissSheet, nativePhoneDetailsSheet, onNativePhoneDetailsAction } from '../plex-client/nativePhoneDetails';
import { scrapeMenuSheet } from './phoneMenuScrape';
import { nativeManageOpen, onNativeHomeEvent } from '../plex-client/nativeHome';
import { nativePhonePrompt, nativePhoneSheetHide, nativePhoneSheetShow, onNativePhoneSheet } from '../plex-client/nativePhoneDialog';
import { isSpoilerShow, spoilerShowKey, toggleSpoilerShow } from './spoilers';
import { applyRememberedProgress, isMusicPlayerItem, plexLogoUrl, shouldOfferResume, withShowPoster } from './playerUtils';
import {
    cancelMediaDownload,
    deleteMediaDownload,
    getMediaDownload,
    isMediaDownloadsSupported,
    mediaDownloadsAvailable,
    onMediaDownloadChange,
    startMediaDownload,
    type MediaDownloadItem,
} from '../plex-client/mediaDownloads';
import { isPhoneUi } from '../plex-client/config';
import { nativeOwpEnabled } from '../plex-client/nativePlexClient';
import { portalUrl } from '../shared/basePath';
import { TvButton } from '../shared/TvButton';

export type PlayerItemMenuHandle = {
    openAt: (clientX?: number, clientY?: number) => void;
};

const TV_MENU_CLOSE_EVENT = 'smp-tv-menu-close';

type Props = {
    item: PlayerItem;
    isAdmin?: boolean;
    playlistsEnabled?: boolean;
    showRemoveFromContinueWatching?: boolean;
    variant?: 'poster' | 'toolbar';
    /** TV opens this from a long-press. The trigger stays out of the D-pad path. */
    hideTrigger?: boolean;
    onOpenItem?: (item: PlayerItem) => void;
    onPlay?: (item: PlayerItem, opts?: PlayerPlayOptions) => void;
    onPlayNext?: (item: PlayerItem) => void;
    /** Opens the Watch Together lobby for this title (phone, experimental native room only). */
    onWatchTogether?: (item: PlayerItem) => void;
    onWatchedChange?: (item: PlayerItem, watched: boolean) => void;
    /** Page model stage 2: when set, Mark watched / unwatched on the page's own item goes to the page's Kotlin reducer instead of this menu's own write. */
    onWatchSet?: (watched: boolean) => void;
    onRemovedFromContinueWatching?: (item: PlayerItem) => void;
    onDeleted?: (item: PlayerItem) => void;
    onToast?: (message: string, type?: 'success' | 'error' | 'info') => void;
    /** Version and audio currently chosen on the title page, so File Info matches them. */
    mediaIndex?: number;
    audioStreamId?: string;
    subtitleStreamId?: string;
    audioTracks?: Array<{ id: string; label: string }>;
    subtitleTracks?: Array<{ id: string; label: string }>;
    onAudioChange?: (id: string) => void;
    onSubtitleChange?: (id: string) => void;
};

type MenuMode = 'main' | 'playlist' | 'collection' | 'manage' | 'download';

const MENU_MIN_WIDTH = 220;
const MENU_MAX_WIDTH = 420;

const rowClass = 'flex w-full items-center gap-3.5 px-4 py-3 text-left text-[1.02rem] font-semibold tracking-tight text-white/95 hover:bg-white/[0.06] disabled:opacity-50';
const compactRowClass = 'flex w-full items-center gap-2.5 px-3.5 py-2.5 text-left font-semibold hover:bg-white/10 disabled:opacity-50';
const mobileRowClass = 'flex w-full items-center gap-4 px-5 py-3 text-left text-[0.92rem] font-medium text-white active:bg-white/[0.08] disabled:opacity-50';

const isPhonePosterUi = () => {
    if (typeof window === 'undefined') return false;
    try {
        if (document.documentElement?.dataset?.tv === '1' || window.__PLEX_CLIENT__?.isTv === true) return false;
        if (document.documentElement?.dataset?.phone === '1') return true;
        return window.matchMedia('(hover: none) and (pointer: coarse)').matches
            || window.matchMedia('(max-width: 767px)').matches;
    } catch {
        return false;
    }
};

/** Download sizes: original file, or a smaller copy PMS transcodes while saving. */
const DOWNLOAD_QUALITIES: { id: string; label: string; short: string; mbps: number }[] = [
    { id: 'original', label: 'Original quality', short: 'Original', mbps: 0 },
    { id: '1080-8', label: '1080p · 8 Mbps', short: '1080p', mbps: 8 },
    { id: '720-4', label: '720p · 4 Mbps', short: '720p', mbps: 4 },
    { id: '480-1.5', label: '480p · 1.5 Mbps', short: '480p', mbps: 1.5 },
    { id: '360-0.7', label: '360p · 0.7 Mbps', short: '360p', mbps: 0.72 },
];

const formatDownloadSize = (bytes: number) => {
    if (!Number.isFinite(bytes) || bytes <= 0) return '';
    if (bytes < 1024 * 1024 * 1024) return `${Math.max(1, Math.round(bytes / (1024 * 1024)))} MB`;
    return `${(bytes / (1024 * 1024 * 1024)).toFixed(1)} GB`;
};

export const PlayerItemMenu = forwardRef<PlayerItemMenuHandle, Props>(({
    item,
    isAdmin = false,
    playlistsEnabled = true,
    showRemoveFromContinueWatching = false,
    variant = 'poster',
    hideTrigger = false,
    onOpenItem,
    onPlay,
    onPlayNext,
    onWatchTogether,
    onWatchedChange,
    onWatchSet,
    onRemovedFromContinueWatching,
    onDeleted,
    onToast,
    mediaIndex = 0,
    audioStreamId = '',
    subtitleStreamId = '',
    audioTracks = [],
    subtitleTracks = [],
    onAudioChange,
    onSubtitleChange,
}, ref) => {
    const { t } = useDiscoverI18n();
    const triggerRef = useRef<HTMLButtonElement | null>(null);
    const menuRef = useRef<HTMLDivElement | null>(null);
    const [open, setOpen] = useState(false);
    const openedAtRef = useRef(0);
    const [mode, setMode] = useState<MenuMode>('main');
    const [pos, setPos] = useState({ top: 0, left: 0, maxHeight: 0 });
    const [playlists, setPlaylists] = useState<PlayerItem[]>([]);
    const [newPlaylistName, setNewPlaylistName] = useState('');
    const [collectionTargets, setCollectionTargets] = useState<CollectionTarget[]>([]);
    const [collectionsLoading, setCollectionsLoading] = useState(false);
    const [newCollectionName, setNewCollectionName] = useState('');
    const [fileInfoItem, setFileInfoItem] = useState<PlayerItem | null>(null);
    const [fileInfoLoading, setFileInfoLoading] = useState(false);
    const [moreDetailsOpen, setMoreDetailsOpen] = useState(false);
    const [manageView, setManageView] = useState<ManageView | null>(null);
    const [trackPicker, setTrackPicker] = useState<'audio' | 'subtitles' | null>(null);
    const [seasonWatchOpen, setSeasonWatchOpen] = useState(false);
    const [seasonWatchBusy, setSeasonWatchBusy] = useState(false);
    const [sheetLogoFailed, setSheetLogoFailed] = useState(false);
    const [sheetSeasons, setSheetSeasons] = useState<PlayerItem[]>([]);
    const sheetLogoUrl = plexLogoUrl(item.logo);
    // Only worth a line when there is more than one server to tell apart.
    const menuServerName = useMemo(
        () => (playerHasSeveralServers() ? playerServerNameFor(item.serverId) : ''),
        [item.serverId],
    );
    const tvShell = typeof document !== 'undefined' && (
        document.documentElement?.dataset?.tv === '1'
        || window.__PLEX_CLIENT__?.isTv === true
    );
    const [phoneUi, setPhoneUi] = useState(() => isPhonePosterUi());
    useEffect(() => {
        if (tvShell) return undefined;
        const mq = window.matchMedia('(hover: none) and (pointer: coarse), (max-width: 767px)');
        const apply = () => setPhoneUi(isPhonePosterUi());
        apply();
        mq.addEventListener?.('change', apply);
        return () => mq.removeEventListener?.('change', apply);
    }, [tvShell]);

    useEffect(() => {
        setSheetLogoFailed(false);
    }, [item.ratingKey, sheetLogoUrl]);

    const canWatchToggle = item.type === 'movie' || item.type === 'episode' || item.type === 'show' || item.type === 'season';
    const musicItem = isMusicPlayerItem(item);
    const canPlayNext = !!onPlayNext
        && (
            (item.canPlay !== false && (item.type === 'movie' || item.type === 'episode' || item.type === 'clip' || item.type === 'trailer' || item.type === 'track'))
            || item.type === 'album'
            || item.type === 'artist'
        );
    const canWatchTogether = !!onWatchTogether && isPhoneUi() && nativeOwpEnabled() && (item.type === 'movie' || item.type === 'episode') && item.canPlay !== false;
    const canShuffle = !!onPlay && (item.type === 'show' || item.type === 'season' || item.type === 'playlist' || item.type === 'collection'
        || item.type === 'album' || item.type === 'artist');
    const canPlayFromHere = !!onPlay && (item.type === 'episode' || item.type === 'track');
    const canRate = item.type === 'movie' || item.type === 'show' || item.type === 'episode' || item.type === 'season';
    const ratingStars = Math.max(0, Math.min(5, Math.round(Number(item.userRating || 0) / 2)));
    const canPlaylist = playlistsEnabled
        && (item.type === 'movie' || item.type === 'episode' || item.type === 'show' || item.type === 'season');
    // Collections are edited with the server owner's token, so only the admin sees this, and only in
    // the app (the portal has no route for it).
    const canCollection = isAdmin
        && typeof window !== 'undefined' && !!window.__PLEX_CLIENT__
        && (item.type === 'movie' || item.type === 'show');
    const isTv = typeof document !== 'undefined' && (
        document.documentElement?.dataset?.tv === '1'
        || window.__PLEX_CLIENT__?.isTv === true
    );
    const useContextSheet = isTv;
    // Phones: the page's More button and a long-press both open the Plex-style bottom sheet.
    const useMobileModal = !isTv && phoneUi;
    // TV: the page's ⋯ menu and a Select-hold on the same title must offer the same options.
    const fullMenu = variant !== 'toolbar' || isTv || useMobileModal;
    // Poster cards open the sheet from a long-press; the page's toolbar keeps its visible More button.
    const hidePosterTrigger = useMobileModal && variant !== 'toolbar';
    const canFileInfo = fullMenu
        && (item.type === 'movie' || item.type === 'episode' || item.type === 'clip' || item.type === 'trailer');
    const canRefreshMetadata = fullMenu
        && !!String(item.ratingKey || '').replace(/^\d+::/, '').replace(/\D/g, '')
        && (
            item.type === 'movie'
            || item.type === 'show'
            || item.type === 'season'
            || item.type === 'episode'
            || item.type === 'artist'
            || item.type === 'album'
            || item.type === 'track'
            || item.type === 'collection'
        );
    // Manage (edit metadata / artwork / match / history) changes the real server, so only the admin gets it, and only in the app
    // (the portal has no route for it). Plex itself refuses anyone who is not the owner.
    const canManage = isAdmin
        && typeof window !== 'undefined' && !!window.__PLEX_CLIENT__
        && fullMenu
        && (item.type === 'movie' || item.type === 'show' || item.type === 'season' || item.type === 'episode')
        && !!String(item.ratingKey || '').replace(/^\d+::/, '').replace(/\D/g, '');
    // Track pickers need the title's streams; only the page's own title passes them.
    const canPickAudio = (variant === 'toolbar' || isTv) && audioTracks.length > 0 && !!onAudioChange;
    const canPickSubtitles = (variant === 'toolbar' || isTv) && !!onSubtitleChange
        && (item.type === 'movie' || item.type === 'episode');
    const phoneDownloads = !isTv && isMediaDownloadsSupported() && isPhoneUi();
    const canOfflineDownload = phoneDownloads
        && (item.type === 'movie' || item.type === 'episode');
    const canAdminFileDownload = !isTv
        && !phoneDownloads
        && isAdmin
        && (item.type === 'movie' || item.type === 'episode' || item.type === 'clip' || item.type === 'trailer');
    const [downloadRow, setDownloadRow] = useState<MediaDownloadItem | null>(null);
    const [downloadBusy, setDownloadBusy] = useState(false);
    const [downloadPickerOpen, setDownloadPickerOpen] = useState(false);
    const downloadOptionsEndRef = useRef<HTMLDivElement | null>(null);
    useEffect(() => {
        if (!downloadPickerOpen) return;
        // Bring the quality choices into view: they open below the fold of the sheet.
        const timer = window.setTimeout(() => {
            downloadOptionsEndRef.current?.scrollIntoView({ block: 'end', behavior: 'smooth' });
        }, 60);
        return () => window.clearTimeout(timer);
    }, [downloadPickerOpen]);

    useEffect(() => {
        if (!canOfflineDownload || !item.ratingKey) {
            setDownloadRow(null);
            return undefined;
        }
        let cancelled = false;
        void mediaDownloadsAvailable().then((ok) => {
            if (!ok || cancelled) return;
            return getMediaDownload({ ratingKey: item.ratingKey });
        }).then((row) => {
            if (!cancelled) setDownloadRow(row);
        }).catch(() => {
            if (!cancelled) setDownloadRow(null);
        });
        const off = onMediaDownloadChange((next) => {
            if (String(next.ratingKey || '') === String(item.ratingKey || '')) {
                setDownloadRow(next);
            }
        });
        return () => {
            cancelled = true;
            off();
        };
    }, [canOfflineDownload, item.ratingKey]);
    const canPrimaryOpen = !!onOpenItem && variant !== 'toolbar'
        && (item.type === 'movie' || item.type === 'episode' || item.type === 'show' || item.type === 'season'
            || item.type === 'clip' || item.type === 'trailer' || item.type === 'album' || item.type === 'artist');
    const canPrimaryWatch = !!onPlay
        && (
            (item.canPlay !== false && (item.type === 'movie' || item.type === 'episode' || item.type === 'clip' || item.type === 'trailer'))
            || ((item.type === 'album' || item.type === 'artist' || item.type === 'track') && variant !== 'toolbar')
        );
    const showKey = item.type === 'episode'
        ? String(item.grandparentRatingKey || '')
        : item.type === 'season'
            ? String(item.parentRatingKey || '')
            : '';
    const showName = (item.type === 'season'
        ? (item.showTitle || item.seasonTitle || '')
        : (item.showTitle || '')).trim();
    const seasonKey = item.type === 'episode' ? String(item.parentRatingKey || '') : '';
    const seasonName = (
        item.seasonTitle
        || (item.parentIndex != null ? `Season ${item.parentIndex}` : '')
    ).trim();
    const artistKey = item.type === 'album'
        ? String(item.parentRatingKey || '')
        : item.type === 'track'
            ? String(item.grandparentRatingKey || '')
            : '';
    const artistName = (item.type === 'album' || item.type === 'track' ? (item.showTitle || '') : '').trim();
    const albumKey = item.type === 'track' ? String(item.parentRatingKey || '') : '';
    const albumName = (item.type === 'track' ? (item.seasonTitle || '') : '').trim();
    const resumeItem = applyRememberedProgress(item);
    const primaryWatchLabel = musicItem
        ? t('mediaPlayerPage.play')
        : shouldOfferResume(resumeItem)
            ? t('mediaPlayerPage.resume')
            : t('mediaPlayerPage.watch');
    // Picking Resume from the menu is already a choice: no second resume / start-over popup.
    const canResumeNow = !musicItem && shouldOfferResume(resumeItem);
    const playPrimary = () => {
        if (canResumeNow) {
            onPlay?.(resumeItem, { skipResume: true, offsetMs: Number(resumeItem.viewOffsetMs || 0) });
        } else {
            onPlay?.(resumeItem);
        }
    };
    const canGoShow = Boolean(onOpenItem && showKey);
    const canGoSeason = Boolean(onOpenItem && seasonKey);
    const canGoArtist = Boolean(onOpenItem && artistKey);
    const canGoAlbum = Boolean(onOpenItem && albumKey);
    const canMarkSeasonWatched = item.type === 'episode' && !!seasonKey;
    // Plex watchlist is movie/show only — episode/season menus add the parent show.
    const watchlistTarget: PlayerItem | null = item.type === 'movie' || item.type === 'show'
        ? item
        : (item.type === 'episode' || item.type === 'season') && showKey
            ? {
                ...item,
                ratingKey: showKey,
                type: 'show',
                title: showName || item.title,
                plexGuid: item.showPlexGuid || (
                    String(item.plexGuid || '').startsWith('plex://show/') ? item.plexGuid : null
                ),
                discoverRatingKey: item.discoverRatingKey || null,
                watchlisted: item.watchlisted,
            }
            : null;
    const canWatchlist = !!watchlistTarget;
    const [watchlisted, setWatchlisted] = useState(!!item.watchlisted);
    useEffect(() => {
        setWatchlisted(!!item.watchlisted);
    }, [item.ratingKey, item.watchlisted]);
    const goShowLabel = t('mediaPlayerPage.goToShow');
    const goSeasonLabel = seasonName
        ? t('mediaPlayerPage.goToNamed', { title: seasonName })
        : t('mediaPlayerPage.goToSeason');
    const showSeasonQuickLinks = useContextSheet && item.type === 'show' && !!onOpenItem;
    const itemClass = useContextSheet ? rowClass : (useMobileModal ? mobileRowClass : compactRowClass);
    const iconClass = useContextSheet
        ? 'h-[1.15rem] w-[1.15rem] shrink-0 opacity-90'
        : useMobileModal
            ? 'h-5 w-5 shrink-0'
            : 'h-4 w-4 shrink-0 opacity-80';

    useEffect(() => {
        if (!open || !showSeasonQuickLinks || !item.ratingKey) {
            setSheetSeasons([]);
            return undefined;
        }
        const cached = readPlayerItemCache(item.ratingKey, item.serverId);
        const fromCache = (cached?.children || []).filter((row) => row.type === 'season');
        if (fromCache.length) setSheetSeasons(fromCache);
        let cancelled = false;
        void fetchMediaPlayerItem(item.ratingKey, { core: true, serverId: item.serverId || null })
            .then((page) => {
                if (cancelled) return;
                setSheetSeasons((page.children || []).filter((row) => row.type === 'season'));
            })
            .catch(() => {
                if (!cancelled && !fromCache.length) setSheetSeasons([]);
            });
        return () => { cancelled = true; };
    }, [open, showSeasonQuickLinks, item.ratingKey, item.serverId]);

    const close = () => {
        setOpen(false);
        setMode('main');
        setNewPlaylistName('');
        setNewCollectionName('');
        try {
            delete document.documentElement.dataset.tvMenuOpen;
        } catch {
            /* ignore */
        }
        if (isTv) {
            if (variant === 'toolbar' && !hideTrigger && triggerRef.current) {
                triggerRef.current.focus({ preventScroll: true });
                return;
            }
            const key = String(item.ratingKey || '');
            const poster = key
                ? document.querySelector<HTMLElement>([
                    `[data-tv-poster-btn="1"][data-tv-key="${CSS.escape(key)}"]`,
                    `[data-tv-season-poster-btn="1"][data-tv-key="${CSS.escape(key)}"]`,
                    `[data-tv-episode-btn="1"][data-tv-key="${CSS.escape(key)}"]`,
                    `[data-tv-extra-btn="1"][data-tv-key="${CSS.escape(key)}"]`,
                ].join(', '))
                : null;
            poster?.focus({ preventScroll: true });
        }
    };

    const placeMenu = (clientX?: number, clientY?: number) => {
        if (useContextSheet || useMobileModal) return;
        const pad = 10;
        const linkRows = mode === 'main'
            ? (canGoShow ? 1 : 0) + (canGoSeason ? 1 : 0) + (canGoArtist ? 1 : 0) + (canGoAlbum ? 1 : 0)
            : 0;
        const height = (mode === 'playlist' || mode === 'collection' ? 280 : 340) + linkRows * 44;
        const rect = triggerRef.current?.getBoundingClientRect();
        const box = rect ? rectToFixedPixels(rect) : null;
        const zoom = box?.zoom || 1;
        const viewportW = (typeof window !== 'undefined' ? window.innerWidth : MENU_MIN_WIDTH) / zoom;
        const viewportH = (typeof window !== 'undefined' ? window.innerHeight : height) / zoom;
        const measured = menuRef.current
            ? Math.min(MENU_MAX_WIDTH, Math.max(MENU_MIN_WIDTH, menuRef.current.offsetWidth))
            : MENU_MIN_WIDTH;
        const hasPoint = clientX != null && clientY != null && Number.isFinite(clientX) && Number.isFinite(clientY);
        const alignEnd = variant === 'toolbar' && !hasPoint;
        let left = hasPoint
            ? Number(clientX) / zoom
            : (box ? (alignEnd ? box.left + box.width - measured : box.left) : 0);
        let top = hasPoint ? Number(clientY) / zoom : (box ? box.bottom + 6 : 0);
        left = Math.min(Math.max(pad, left), Math.max(pad, viewportW - measured - pad));
        const spaceBelow = Math.max(0, viewportH - top - pad);
        const spaceAbove = box ? Math.max(0, box.top - pad) : 0;
        if (spaceBelow < Math.min(height, 220) && spaceAbove > spaceBelow) {
            top = Math.max(pad, (box ? box.top : height) - Math.min(height, spaceAbove));
        }
        const maxHeight = Math.max(160, viewportH - top - pad);
        top = Math.min(Math.max(pad, top), Math.max(pad, viewportH - Math.min(height, maxHeight) - pad));
        setPos({ top, left, maxHeight });
    };

    const openAt = (clientX?: number, clientY?: number) => {
        openedAtRef.current = Date.now();
        setMode('main');
        placeMenu(clientX, clientY);
        setOpen(true);
        if (isTv) {
            try {
                document.documentElement.dataset.tvMenuOpen = '1';
            } catch {
                /* ignore */
            }
        }
    };

    useImperativeHandle(ref, () => ({
        openAt: (x, y) => openAt(x, y),
    }), [useMobileModal, isTv]);

    useLayoutEffect(() => {
        if (!open || useContextSheet || useMobileModal) return undefined;
        placeMenu();
        const id = window.requestAnimationFrame(() => placeMenu());
        return () => window.cancelAnimationFrame(id);
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [mode, open, variant, useContextSheet, useMobileModal]);

    useEffect(() => {
        if (!trackPicker) return undefined;
        const closePicker = () => setTrackPicker(null);
        window.addEventListener('smp-tv-overlay-close', closePicker);
        const id = window.setTimeout(() => {
            const el = document.querySelector<HTMLElement>('[data-tv-track-primary="1"]')
                || document.querySelector<HTMLElement>('[data-tv-track-dialog="1"] [data-tv-item="1"]');
            el?.focus({ preventScroll: true });
            el?.scrollIntoView({ block: 'nearest', inline: 'nearest' });
        }, 40);
        return () => {
            window.removeEventListener('smp-tv-overlay-close', closePicker);
            window.clearTimeout(id);
        };
    }, [trackPicker]);

    useEffect(() => {
        if (!open) return undefined;
        const openedAt = Date.now();
        const onKey = (event: KeyboardEvent) => {
            if (event.key === 'Escape') close();
        };
        const onPointer = (event: MouseEvent | TouchEvent) => {
            if (Date.now() - openedAt < (useMobileModal ? 600 : 400)) return;
            const target = event.target as Node | null;
            if (menuRef.current?.contains(target) || triggerRef.current?.contains(target)) return;
            close();
        };
        const onTvClose = () => close();
        window.addEventListener('keydown', onKey);
        window.addEventListener('mousedown', onPointer);
        window.addEventListener('touchstart', onPointer, { passive: true });
        window.addEventListener(TV_MENU_CLOSE_EVENT, onTvClose);
        window.addEventListener('smp-tv-overlay-close', onTvClose);
        return () => {
            window.removeEventListener('keydown', onKey);
            window.removeEventListener('mousedown', onPointer);
            window.removeEventListener('touchstart', onPointer);
            window.removeEventListener(TV_MENU_CLOSE_EVENT, onTvClose);
            window.removeEventListener('smp-tv-overlay-close', onTvClose);
            // Unmount / navigate-away while open must not leave Back stuck closing a ghost menu.
            try {
                delete document.documentElement.dataset.tvMenuOpen;
            } catch {
                /* ignore */
            }
        };
    }, [open]);

    useEffect(() => {
        if (!open || !isTv) return undefined;
        let cancelled = false;
        let focusTimer = 0;
        const focusFirst = () => {
            if (cancelled) return;
            const first = menuRef.current?.querySelector<HTMLElement>('[data-tv-item="1"]');
            first?.focus({ preventScroll: true });
        };
        // Wait for Select release after a long-press so focus+keyup doesn't fire Watch.
        const onKeyUp = (event: KeyboardEvent) => {
            if (event.key !== 'Enter' && event.key !== ' ' && event.keyCode !== 23 && event.keyCode !== 66) return;
            window.removeEventListener('keyup', onKeyUp, true);
            if (focusTimer) window.clearTimeout(focusTimer);
            focusTimer = window.setTimeout(focusFirst, 40);
        };
        window.addEventListener('keyup', onKeyUp, true);
        // Fallback if the hold already ended before the menu mounted.
        focusTimer = window.setTimeout(focusFirst, 450);
        return () => {
            cancelled = true;
            window.removeEventListener('keyup', onKeyUp, true);
            if (focusTimer) window.clearTimeout(focusTimer);
        };
    }, [open, mode, isTv]);

    useEffect(() => {
        if (!open) return undefined;
        const scroller = document.getElementById(PLAYER_SCROLL_ID);
        if (!scroller) return undefined;
        const frozen = scroller.scrollTop;
        const hold = () => {
            if (scroller.scrollTop !== frozen) scroller.scrollTop = frozen;
        };
        scroller.addEventListener('scroll', hold);
        return () => scroller.removeEventListener('scroll', hold);
    }, [open]);

    // Phone with native screens on: the sheet is drawn natively over the native title page, mirroring the rows this
    // (hidden) menu renders; a tap clicks the same web row. 'failed' (native could not open it) shows the web sheet.
    const nativeMenuWanted = useMobileModal && isNativePhoneHomeSupported() && readPlayerSettings().nativePhoneUi === true;
    const menuOnMain = open && mode === 'main' && nativeMenuWanted;
    const [nativeMenu, setNativeMenu] = useState<'idle' | 'failed'>('idle');
    // Add to playlist / Add to collection: the same native bottom sheet the Filters list uses (rows, Back, a Create row that asks for the
    // name in the native prompt). The hidden web list stays the source of truth: a tap clicks the matching web row.
    const subOn = open && nativeMenuWanted && (mode === 'playlist' || mode === 'collection' || mode === 'manage' || mode === 'download') && nativeMenu !== 'failed';
    const hideWebMenu = (menuOnMain && nativeMenu !== 'failed') || subOn;
    useEffect(() => {
        if (!open) setNativeMenu('idle');
    }, [open]);
    useEffect(() => {
        if (!menuOnMain) return undefined;
        let cancelled = false;
        let scraped: Awaited<ReturnType<typeof scrapeMenuSheet>> = null;
        const off = onNativePhoneDetailsAction((id) => {
            if (id === 'sheet:close') {
                close();
                return;
            }
            const row = /^sheet:menu:(\d+)$/.exec(id);
            if (row) scraped?.items[Number(row[1])]?.click();
            const star = /^sheet:menustar:(\d)$/.exec(id);
            if (star) (Number(star[1]) === 0 ? scraped?.clear : scraped?.stars[Number(star[1]) - 1])?.click();
        });
        void (async () => {
            await new Promise<void>((resolve) => window.requestAnimationFrame(() => resolve()));
            const root = menuRef.current;
            scraped = root ? await scrapeMenuSheet(root).catch(() => null) : null;
            if (cancelled) return;
            const ok = scraped ? await nativePhoneDetailsSheet(scraped.spec) : false;
            if (!cancelled && !ok) setNativeMenu('failed');
        })();
        return () => {
            cancelled = true;
            off();
            void nativePhoneDetailsDismissSheet();
        };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [menuOnMain]);

    const manageLabels = [
        t('mediaPlayerPage.manageEditMetadata'),
        t('mediaPlayerPage.manageChangeArtwork'),
        ...(item.type === 'movie' || item.type === 'show' ? [t('mediaPlayerPage.manageFixMatch')] : []),
        t('mediaPlayerPage.refreshMetadata'),
        t('mediaPlayerPage.manageAnalyze'),
        t('mediaPlayerPage.managePlayHistory'),
    ];
    const downloadRows = DOWNLOAD_QUALITIES.map((option) => {
        const estimate = option.mbps && Number(item.durationMs) > 0
            ? formatDownloadSize((Number(item.durationMs) / 1000) * (option.mbps * 1000 + 128) * 1000 / 8)
            : '';
        return { id: `row:${option.id}`, label: option.label, ...(estimate ? { value: `~${estimate}` } : {}) };
    });
    const subRows = mode === 'download'
        ? downloadRows
        : mode === 'manage'
        ? manageLabels.map((label, index) => ({ id: `row:${index}`, label }))
        : mode === 'collection'
        ? collectionTargets.map((target) => ({ id: `row:${target.ratingKey}`, label: target.title, check: Boolean(target.hasItem), on: Boolean(target.hasItem) }))
        : playlists.map((playlist) => ({ id: `row:${playlist.ratingKey}`, label: playlist.title }));
    const subSpec = subOn ? JSON.stringify({
        title: mode === 'download' ? t('mediaPlayerPage.download') : mode === 'manage' ? t('mediaPlayerPage.manage') : mode === 'collection' ? t('mediaPlayerPage.addToCollection') : t('mediaPlayerPage.addToPlaylist'),
        back: true,
        accent: getComputedStyle(document.documentElement).getPropertyValue('--color-plex').trim() || '247 198 0',
        keepScroll: true,
        rows: [
            ...subRows,
            ...(mode === 'manage' || mode === 'download' ? [] : [{ id: 'create', label: mode === 'collection' ? t('mediaPlayerPage.createCollection') : t('mediaPlayerPage.createPlaylist'), chev: true }]),
        ],
    }) : '';
    useEffect(() => {
        if (!subOn) return undefined;
        void nativePhoneSheetShow(subSpec);
        return undefined;
    }, [subOn, subSpec]);
    useEffect(() => () => { if (subOn) void nativePhoneSheetHide(); }, [subOn]);
    const subActions = useRef<(id: string) => void>(() => undefined);
    subActions.current = (rawId: string) => {
        // The native sheet reports a tapped row as 'row:' + the row's own id.
        const id = rawId.startsWith('row:') ? rawId.slice(4) : rawId;
        if (id === 'dismiss') { close(); return; }
        if (id === 'back') { setMode('main'); return; }
        const root = menuRef.current;
        if (id === 'create') {
            const isCollection = mode === 'collection';
            void nativePhonePrompt({
                title: isCollection ? t('mediaPlayerPage.createCollection') : t('mediaPlayerPage.createPlaylist'),
                value: '',
                ok: isCollection ? t('mediaPlayerPage.createCollection') : t('mediaPlayerPage.createPlaylist'),
                cancel: t('common.cancel'),
            }).then((name) => {
                const title = String(name || '').trim();
                if (!title) return;
                if (isCollection) setNewCollectionName(title); else setNewPlaylistName(title);
                window.setTimeout(() => root?.querySelector('form')?.requestSubmit(), 80);
            });
            return;
        }
        if (!id.startsWith('row:')) return;
        const index = subRows.findIndex((row) => row.id === id);
        const buttons = Array.from(root?.querySelectorAll<HTMLElement>('[data-tv-overlay-scroll="1"] [data-tv-menu-item="1"]') || []);
        buttons[index]?.click();
    };
    useEffect(() => {
        if (!subOn) return undefined;
        return onNativePhoneSheet((id) => subActions.current(id));
    }, [subOn]);

    // Edit metadata / Change artwork / Fix match / Play history on the phone: the native Manage dialog (same one the TV page uses).
    // 'manageClosed' brings the page back; a change refreshes the item like the web dialog does.
    const manageNative = nativeMenuWanted && manageView !== null;
    const manageNativeFailed = useRef(false);
    useEffect(() => {
        if (!manageNative || !manageView) return undefined;
        let live = true;
        manageNativeFailed.current = false;
        const off = onNativeHomeEvent('manageClosed', (data) => {
            if (!live) return;
            if (data.key === '1') void refreshAfterManageChange(item.ratingKey, { serverId: item.serverId, baseline: item });
            setManageView(null);
        });
        void nativeManageOpen({
            view: manageView,
            key: String(item.ratingKey),
            serverId: String(item.serverId || ''),
            item,
            title: String(item.title || ''),
            logo: '',
        }).then((ok) => {
            if (!ok && live) { manageNativeFailed.current = true; setNativeManageFailed(true); }
        });
        return () => { live = false; off(); };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [manageNative, manageView]);
    const [nativeManageFailed, setNativeManageFailed] = useState(false);

    // Select Audio / Select Subtitles on the phone: the same native sheet, ticked row = current track. A tap runs the web row's change.
    const trackOn = nativeMenuWanted && trackPicker !== null && !open;
    const trackRows = trackPicker === 'audio'
        ? audioTracks
        : [{ id: '0', label: t('mediaPlayerPage.subtitlesOff') }, ...subtitleTracks];
    const trackSpec = trackOn ? JSON.stringify({
        title: trackPicker === 'audio' ? t('mediaPlayerPage.selectAudio') : t('mediaPlayerPage.selectSubtitles'),
        back: false,
        accent: getComputedStyle(document.documentElement).getPropertyValue('--color-plex').trim() || '247 198 0',
        rows: trackRows.map((row) => {
            const selected = trackPicker === 'audio'
                ? String(row.id) === String(audioStreamId || audioTracks[0]?.id)
                : String(row.id) === String(subtitleStreamId || '0');
            return { id: `track:${row.id}`, label: row.label, check: selected, on: selected };
        }),
    }) : '';
    useEffect(() => {
        if (!trackOn) return undefined;
        void nativePhoneSheetShow(trackSpec);
        return undefined;
    }, [trackOn, trackSpec]);
    useEffect(() => () => { if (trackOn) void nativePhoneSheetHide(); }, [trackOn]);
    const trackActions = useRef<(id: string) => void>(() => undefined);
    trackActions.current = (rawId: string) => {
        const id = rawId.startsWith('row:') ? rawId.slice(4) : rawId;
        if (id === 'dismiss' || id === 'back') { setTrackPicker(null); return; }
        const m = /^track:(.*)$/.exec(id);
        if (!m) return;
        if (trackPicker === 'audio') onAudioChange?.(m[1]); else onSubtitleChange?.(m[1]);
        setTrackPicker(null);
    };
    useEffect(() => {
        if (!trackOn) return undefined;
        return onNativePhoneSheet((id) => trackActions.current(id));
    }, [trackOn]);

    // More details / File Info on the phone: a native sheet of read-only text rows (the hidden web dialog stays the source of truth for File Info's lines).
    const infoKind = nativeMenuWanted && !open ? (moreDetailsOpen ? 'details' : fileInfoItem ? 'file' : null) : null;
    const [infoRows, setInfoRows] = useState<Array<{ k: string; label: string; val: string }>>([]);
    useEffect(() => {
        if (infoKind !== 'file') return undefined;
        const id = window.setTimeout(() => {
            const copy = document.querySelector('[data-tv-file-info-copy="1"]');
            if (!copy) return;
            const rows: Array<{ k: string; label: string; val: string }> = [];
            copy.querySelectorAll('p').forEach((p) => {
                const clone = p.cloneNode(true) as HTMLElement;
                const first = clone.querySelector(':scope > span:first-child');
                const badge = clone.querySelector('span[class*="bg-plex"]');
                const badgeText = badge ? (badge.textContent || '').trim() : '';
                badge?.remove();
                let label = '';
                if (first) { label = (first.textContent || '').trim(); first.remove(); }
                let val = (clone.textContent || '').replace(/^\s*:\s*/, '').replace(/\s+/g, ' ').trim();
                if (!label && !p.hasAttribute('data-tv-file-info-summary')) {
                    const at = val.indexOf(': ');
                    if (at > 0 && at < 24) { label = val.slice(0, at); val = val.slice(at + 2); }
                }
                if (badgeText) label = label + ' · ' + badgeText;
                if (val) rows.push({ k: 'text', label, val });
            });
            setInfoRows(rows);
        }, 60);
        return () => window.clearTimeout(id);
    }, [infoKind, fileInfoLoading, fileInfoItem]);
    const infoSpec = infoKind ? JSON.stringify({
        title: infoKind === 'details' ? t('mediaPlayerPage.moreDetails') : t('mediaPlayerPage.fileInfo'),
        back: true,
        accent: getComputedStyle(document.documentElement).getPropertyValue('--color-plex').trim() || '247 198 0',
        rows: infoKind === 'details'
            ? [
                ...(String(item.tagline || '').trim() ? [{ k: 'text', label: '', val: String(item.tagline).trim() }] : []),
                { k: 'text', label: '', val: String(item.summary || '').trim() || t('mediaPlayerPage.noDescription') },
            ]
            : infoRows,
    }) : '';
    useEffect(() => {
        if (!infoKind) return undefined;
        document.documentElement.dataset.nativeInfoSheet = '1';
        return () => { delete document.documentElement.dataset.nativeInfoSheet; };
    }, [infoKind]);
    useEffect(() => {
        if (!infoKind) return undefined;
        void nativePhoneSheetShow(infoSpec);
        return undefined;
    }, [infoKind, infoSpec]);
    useEffect(() => () => { if (infoKind) void nativePhoneSheetHide(); }, [infoKind]);
    const infoActions = useRef<(id: string) => void>(() => undefined);
    infoActions.current = (id: string) => {
        if (id !== 'dismiss' && id !== 'back') return;
        if (infoKind === 'details') setMoreDetailsOpen(false); else setFileInfoItem(null);
    };
    useEffect(() => {
        if (!infoKind) return undefined;
        return onNativePhoneSheet((id) => infoActions.current(id));
    }, [infoKind]);

    const loadPlaylists = async () => {
        try {
            const data = await fetchMediaPlayerPlaylists();
            setPlaylists(Array.isArray(data.items) ? data.items : []);
        } catch {
            setPlaylists([]);
        }
    };

    const loadCollectionTargets = async () => {
        setCollectionsLoading(true);
        setCollectionTargets([]);
        try {
            const data = await fetchMediaPlayerCollectionTargets(item.ratingKey, item.serverId);
            setCollectionTargets(Array.isArray(data.items) ? data.items : []);
        } catch {
            setCollectionTargets([]);
        } finally {
            setCollectionsLoading(false);
        }
    };

    const toast = (message: string, type: 'success' | 'error' | 'info' = 'success') => {
        onToast?.(message, type);
    };

    const openFileInfo = () => {
        setOpen(false);
        setMode('main');
        setNewPlaylistName('');
        try {
            delete document.documentElement.dataset.tvMenuOpen;
        } catch {
            /* ignore */
        }
        setFileInfoItem(item);
        if ((item.mediaInfo || []).length) {
            setFileInfoLoading(false);
            return;
        }
        setFileInfoLoading(true);
        void fetchMediaPlayerItem(item.ratingKey, { core: true })
            .then((data) => {
                if (data?.item) setFileInfoItem(data.item);
            })
            .catch(() => {
                toast(t('mediaPlayerPage.actionError'), 'error');
            })
            .finally(() => setFileInfoLoading(false));
    };

    const openManage = (view: ManageView) => {
        setOpen(false);
        setMode('main');
        try {
            delete document.documentElement.dataset.tvMenuOpen;
        } catch {
            /* ignore */
        }
        setManageView(view);
    };

    const choose = (action: () => void | Promise<void>) => {
        close();
        void Promise.resolve()
            .then(action)
            .catch(() => {
                toast(t('mediaPlayerPage.actionError'), 'error');
            });
    };

    const runWatchChange = (next: boolean) => {
        if (onWatchSet) { close(); onWatchSet(next); return; }
        if (item.type === 'season' && next) {
            close();
            setSeasonWatchOpen(true);
            return;
        }
        choose(async () => {
            if (item.type === 'season') await setSeasonEpisodesWatched(item.ratingKey, next, item.serverId);
            else await setMediaPlayerWatched(item.ratingKey, next, item);
            onWatchedChange?.(item, next);
            toast(next ? t('mediaPlayerPage.markedWatched') : t('mediaPlayerPage.markedUnwatched'));
        });
    };

    /** TV matches Plex Web: both Mark Watched and Mark Unwatched stay listed. */
    const markWatchedBtn = canWatchToggle ? (
        <TvButton
            type="button"
            role="menuitem"
            data-tv-item="1"
            data-tv-menu-item="1"
            className={itemClass}
            onClick={() => runWatchChange(true)}
        >
            {useContextSheet ? <CheckCircle2 className={iconClass} /> : <Eye className={iconClass} />}
            {t('mediaPlayerPage.markWatched')}
        </TvButton>
    ) : null;

    const markUnwatchedBtn = canWatchToggle ? (
        <TvButton
            type="button"
            role="menuitem"
            data-tv-item="1"
            data-tv-menu-item="1"
            className={itemClass}
            onClick={() => runWatchChange(false)}
        >
            {useContextSheet ? <Circle className={iconClass} /> : <EyeOff className={iconClass} />}
            {t('mediaPlayerPage.markUnwatched')}
        </TvButton>
    ) : null;

    const watchToggle = canWatchToggle ? (
        useContextSheet ? (
            <>
                {markWatchedBtn}
                {markUnwatchedBtn}
            </>
        ) : (
            <TvButton
                type="button"
                role="menuitem"
                data-tv-item="1"
                data-tv-menu-item="1"
                className={itemClass}
                onClick={() => runWatchChange(!item.watched)}
            >
                {item.watched ? <EyeOff className={iconClass} /> : <Eye className={iconClass} />}
                {item.watched ? t('mediaPlayerPage.markUnwatched') : t('mediaPlayerPage.markWatched')}
            </TvButton>
        )
    ) : null;

    // Per show: blur unwatched episode stills and hide their summaries.
    const spoilerKey = spoilerShowKey(item);
    const spoilersHidden = isSpoilerShow(readPlayerSettings(), spoilerKey);
    const spoilerBtn = spoilerKey ? (
        <TvButton
            type="button"
            role="menuitem"
            data-tv-item="1"
            data-tv-menu-item="1"
            className={itemClass}
            onClick={() => choose(() => {
                const on = toggleSpoilerShow(spoilerKey);
                toast(on ? t('mediaPlayerPage.spoilerHidden') : t('mediaPlayerPage.spoilersShow'), 'info');
            })}
        >
            {spoilersHidden ? <ShieldCheck className={iconClass} /> : <Shield className={iconClass} />}
            {spoilersHidden ? t('mediaPlayerPage.spoilersShow') : t('mediaPlayerPage.spoilersHide')}
        </TvButton>
    ) : null;

    const watchlistBtn = canWatchlist && watchlistTarget ? (
        <TvButton
            type="button"
            role="menuitem"
            data-tv-item="1"
            data-tv-menu-item="1"
            className={itemClass}
            onClick={() => choose(async () => {
                const next = !watchlisted;
                await setMediaPlayerWatchlisted(watchlistTarget, next);
                setWatchlisted(next);
                toast(next ? t('mediaPlayerPage.addedToWatchlist') : t('mediaPlayerPage.removedFromWatchlist'));
            })}
        >
            {watchlisted ? <BookmarkCheck className={iconClass} /> : <Bookmark className={iconClass} />}
            {watchlisted ? t('mediaPlayerPage.removeFromWatchlist') : t('mediaPlayerPage.addToWatchlist')}
        </TvButton>
    ) : null;

    const goToShowBtn = canGoShow ? (
        <TvButton
            type="button"
            role="menuitem"
            data-tv-item="1"
            data-tv-menu-item="1"
            className={itemClass}
            onClick={() => choose(() => {
                onOpenItem?.({
                    ratingKey: showKey,
                    type: 'show',
                    title: showName,
                    showTitle: showName,
                    thumb: item.thumb,
                    art: item.art,
                    serverId: item.serverId,
                    canPlay: false,
                });
            })}
        >
            <Tv className={iconClass} />
            <span className="whitespace-nowrap">{goShowLabel}</span>
        </TvButton>
    ) : null;
    const goToSeasonBtn = canGoSeason ? (
        <TvButton
            type="button"
            role="menuitem"
            data-tv-item="1"
            data-tv-menu-item="1"
            className={itemClass}
            onClick={() => choose(() => {
                onOpenItem?.({
                    ratingKey: seasonKey,
                    type: 'season',
                    title: seasonName,
                    showTitle: showName,
                    seasonTitle: seasonName,
                    parentRatingKey: showKey || null,
                    thumb: item.thumb,
                    art: item.art,
                    serverId: item.serverId,
                    canPlay: false,
                });
            })}
        >
            <Layers className={iconClass} />
            <span className="whitespace-nowrap">{goSeasonLabel}</span>
        </TvButton>
    ) : null;
    const markSeasonBtn = canMarkSeasonWatched ? (
        <TvButton
            type="button"
            role="menuitem"
            data-tv-item="1"
            data-tv-menu-item="1"
            className={itemClass}
            onClick={() => {
                close();
                setSeasonWatchOpen(true);
            }}
        >
            <CheckCircle2 className={iconClass} />
            <span className="whitespace-nowrap">
                {seasonName
                    ? t('mediaPlayerPage.markSeasonWatchedNamed', { title: seasonName })
                    : t('mediaPlayerPage.markSeasonWatched')}
            </span>
        </TvButton>
    ) : null;

    // TV sheet: Rate sits directly under Resume / Play; elsewhere it stays in the list.
    const rateRow = canRate ? (
        <div className="px-4 py-1.5" data-tv-rail="1" data-menu-rate="1">
            <p className="px-2.5 pb-1 text-[11px] font-bold uppercase tracking-[0.16em] text-white/45">
                {t('mediaPlayerPage.rate')}
            </p>
            <div className="flex items-center gap-0.5 px-1">
                {[1, 2, 3, 4, 5].map((star) => (
                    <TvButton
                        key={star}
                        type="button"
                        data-menu-star={star}
                        data-tv-item="1"
                        data-tv-menu-item="1"
                        title={t('mediaPlayerPage.rate')}
                        aria-label={`${star}`}
                        className="inline-flex h-10 w-10 items-center justify-center rounded-lg text-white/40 hover:bg-white/[0.06]"
                        onClick={() => choose(async () => {
                            const rating = star * 2;
                            await setMediaPlayerRating(item.ratingKey, rating, item.serverId);
                            toast(t('mediaPlayerPage.ratingSaved'));
                        })}
                    >
                        <Star
                            className={`h-5 w-5 ${ratingStars >= star ? 'fill-plex text-plex' : 'text-white/35'}`}
                        />
                    </TvButton>
                ))}
                {ratingStars > 0 ? (
                    <TvButton
                        type="button"
                        data-menu-clear="1"
                        data-tv-item="1"
                        data-tv-menu-item="1"
                        className="ml-1 px-2 text-xs font-semibold text-white/55 hover:text-white"
                        onClick={() => choose(async () => {
                            await setMediaPlayerRating(item.ratingKey, 0, item.serverId);
                            toast(t('mediaPlayerPage.ratingCleared'));
                        })}
                    >
                        {t('mediaPlayerPage.clearRating')}
                    </TvButton>
                ) : null}
            </div>
        </div>
    ) : null;

    const removeCwBtn = showRemoveFromContinueWatching ? (
        <TvButton
            type="button"
            role="menuitem"
            data-tv-item="1"
            data-tv-menu-item="1"
            className={itemClass}
            onClick={() => choose(async () => {
                await removeMediaPlayerProgress(item.ratingKey, item.serverId);
                // Keep it out of Continue Watching even if a Home answer (or Home's saved
                // copy) from before the removal arrives later; watching it again brings it back.
                noteFinishedPlayback(item.ratingKey, item.serverId);
                onRemovedFromContinueWatching?.(item);
                toast(t('mediaPlayerPage.removedFromContinueWatching'));
            })}
        >
            <XCircle className={iconClass} />
            {t('mediaPlayerPage.removeFromContinueWatching')}
        </TvButton>
    ) : null;

    // A Trailers-row card is not a library item: its menu is just Watch Trailer and the watchlist.
    const trailerRows = item.trailer ? (
        <>
            <TvButton
                type="button"
                role="menuitem"
                data-tv-item="1"
                data-tv-menu-item="1"
                className={itemClass}
                onClick={() => choose(() => onOpenItem?.(item))}
            >
                <Play className={iconClass} />
                {t('mediaPlayerPage.watchTrailer')}
            </TvButton>
            {watchlistBtn}
        </>
    ) : null;

    const renderDownloadOptions = () => DOWNLOAD_QUALITIES.map((option) => {
                                const estimate = option.mbps && Number(item.durationMs) > 0
                                    ? formatDownloadSize((Number(item.durationMs) / 1000) * (option.mbps * 1000 + 128) * 1000 / 8)
                                    : '';
                                return (
                                    <TvButton
                                        key={option.id}
                                        type="button"
                                        role="menuitem"
                                        data-tv-item="1"
                                        data-tv-menu-item="1"
                                        className={`${itemClass} pl-10`}
                                        disabled={downloadBusy}
                                        onClick={() => choose(async () => {
                                            setDownloadBusy(true);
                                            try {
                                                const source = await resolveMediaPlayerDownloadSource(item.ratingKey, {
                                                    mediaIndex: mediaIndex || 0,
                                                    serverId: item.serverId || null,
                                                    quality: option.id,
                                                });
                                                const started = await startMediaDownload({
                                                    url: source.url,
                                                    headers: source.headers || {},
                                                    ratingKey: source.ratingKey || item.ratingKey,
                                                    title: source.title || item.title,
                                                    type: source.type || item.type,
                                                    serverId: source.serverId || String(item.serverId || ''),
                                                    plexGuid: source.plexGuid || item.plexGuid || '',
                                                    fileName: source.fileName,
                                                    thumbUrl: source.thumb
                                                        ? portalUrl(source.thumb)
                                                        : (item.thumb ? portalUrl(item.thumb) : ''),
                                                    bytes: source.bytes || 0,
                                                    meta: {
                                                        showTitle: item.showTitle || '',
                                                        showRatingKey: item.grandparentRatingKey || '',
                                                        seasonTitle: item.seasonTitle || '',
                                                        seasonIndex: Number(item.parentIndex) || 0,
                                                        episodeIndex: Number(item.index) || 0,
                                                        episodeTitle: item.episodeTitle || (item.type === 'episode' ? item.title : ''),
                                                        year: Number(item.year) || 0,
                                                        summary: String(item.summary || '').slice(0, 600),
                                                        durationMs: Number(item.durationMs) || 0,
                                                        quality: option.short,
                                                        qualityId: option.id,
                                                        airDate: item.originallyAvailableAt || '',
                                                        contentRating: item.contentRating || '',
                                                        showPoster: item.type === 'episode' ? String(withShowPoster({ ...item, preferSeasonPoster: false }).thumb || '') : '',
                                                        seasonPoster: item.type === 'episode' ? String(withShowPoster({ ...item, preferSeasonPoster: true }).thumb || '') : '',
                                                    },
                                                });
                                                setDownloadRow(started);
                                                setDownloadPickerOpen(false);
                                                toast(t('mediaPlayerPage.downloadStarted'));
                                            } catch (error: any) {
                                                toast(String(error?.message || t('mediaPlayerPage.downloadError')), 'error');
                                            } finally {
                                                setDownloadBusy(false);
                                            }
                                        })}
                                    >
                                        <span className="flex-1 text-left">{option.label}</span>
                                        {estimate ? <span className="text-xs text-white/50">~{estimate}</span> : null}
                                    </TvButton>
                                );
                            });

    const actionRows = trailerRows && mode === 'main' ? trailerRows : mode === 'main' ? (
        <>
            {useContextSheet ? removeCwBtn : null}
            {!useContextSheet && isTv ? watchToggle : null}
            {useContextSheet ? watchlistBtn : null}
            {spoilerBtn}
            {canResumeNow && canPrimaryWatch ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(() => onPlay?.(resumeItem, { skipResume: true, offsetMs: 0 }))}
                >
                    <RotateCcw className={iconClass} />
                    {t('mediaPlayerPage.startOver')}
                </TvButton>
            ) : null}
            {canPlayNext ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(() => {
                        onPlayNext?.(item);
                        toast(t('mediaPlayerPage.playNextQueued', { title: item.title }));
                    })}
                >
                    <ListVideo className={iconClass} />
                    {t('mediaPlayerPage.playNext')}
                </TvButton>
            ) : null}
            {canWatchTogether ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(() => onWatchTogether?.(item))}
                >
                    <Users className={iconClass} />
                    {t('mediaPlayerPage.watchTogether')}
                </TvButton>
            ) : null}
            {canShuffle ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(() => onPlay?.(item, { shuffle: true, skipResume: true, offsetMs: 0 }))}
                >
                    <Shuffle className={iconClass} />
                    {t('mediaPlayerPage.shufflePlay')}
                </TvButton>
            ) : null}
            {canShuffle && (item.type === 'show' || item.type === 'season') ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(() => onPlay?.(item, {
                        shuffleUnwatched: true,
                        skipResume: true,
                        offsetMs: 0,
                    }))}
                >
                    <Shuffle className={iconClass} />
                    {t('mediaPlayerPage.shuffleUnwatched')}
                </TvButton>
            ) : null}
            {canPlayFromHere ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(() => onPlay?.(item, { playFromHere: true }))}
                >
                    <Play className={iconClass} />
                    {t('mediaPlayerPage.playFromHere')}
                </TvButton>
            ) : null}
            {canPlayFromHere && item.type === 'episode' ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(() => onPlay?.(item, {
                        playUnwatchedFromHere: true,
                        skipResume: true,
                        offsetMs: 0,
                    }))}
                >
                    <Play className={iconClass} />
                    {t('mediaPlayerPage.playUnwatchedFromHere')}
                </TvButton>
            ) : null}
            {onPlay && (item.type === 'movie' || item.type === 'episode') && (item.versions?.length || 0) > 1 ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(() => onPlay?.(item, { pickVersion: true, skipResume: true }))}
                >
                    <Layers className={iconClass} />
                    {t('mediaPlayerPage.playVersion')}
                </TvButton>
            ) : null}
            {useContextSheet && (item.type === 'episode' || item.type === 'season') ? (
                <>
                    {goToShowBtn}
                    {goToSeasonBtn}
                    {markSeasonBtn}
                </>
            ) : null}
            {!useContextSheet ? watchlistBtn : null}
            {!useContextSheet ? rateRow : null}
            {!useContextSheet ? removeCwBtn : null}
            {canPlaylist ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => {
                        setMode('playlist');
                        void loadPlaylists();
                    }}
                >
                    <ListPlus className={iconClass} />
                    <span className="min-w-0 flex-1 whitespace-nowrap">{t('mediaPlayerPage.addToPlaylist')}</span>
                    <ChevronRight className="h-3.5 w-3.5 shrink-0 opacity-60" />
                </TvButton>
            ) : null}
            {canCollection ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => {
                        setMode('collection');
                        void loadCollectionTargets();
                    }}
                >
                    <FolderPlus className={iconClass} />
                    <span className="min-w-0 flex-1 whitespace-nowrap">{t('mediaPlayerPage.addToCollection')}</span>
                    <ChevronRight className="h-3.5 w-3.5 shrink-0 opacity-60" />
                </TvButton>
            ) : null}
            {useContextSheet || !isTv ? watchToggle : null}
            {canGoShow || canGoSeason || canGoArtist || canGoAlbum ? (
                useContextSheet
                    ? null
                    : <div className="my-1.5 border-t border-white/10" />
            ) : null}
            {!(useContextSheet && (item.type === 'episode' || item.type === 'season')) ? (
                <>
                    {goToShowBtn}
                    {goToSeasonBtn}
                </>
            ) : null}
            {canGoArtist ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(() => {
                        onOpenItem?.({
                            ratingKey: artistKey,
                            type: 'artist',
                            title: artistName || t('mediaPlayerPage.goToArtist'),
                            showTitle: artistName,
                            thumb: item.thumb,
                            art: item.art,
                            serverId: item.serverId,
                            canPlay: true,
                        });
                    })}
                >
                    <Music className={iconClass} />
                    <span className="whitespace-nowrap">
                        {artistName ? t('mediaPlayerPage.goToNamed', { title: artistName }) : t('mediaPlayerPage.goToArtist')}
                    </span>
                </TvButton>
            ) : null}
            {canGoAlbum ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(() => {
                        onOpenItem?.({
                            ratingKey: albumKey,
                            type: 'album',
                            title: albumName || t('mediaPlayerPage.goToAlbum'),
                            showTitle: artistName,
                            parentRatingKey: artistKey || null,
                            thumb: item.thumb,
                            art: item.art,
                            serverId: item.serverId,
                            canPlay: true,
                        });
                    })}
                >
                    <Disc className={iconClass} />
                    <span className="whitespace-nowrap">
                        {albumName ? t('mediaPlayerPage.goToNamed', { title: albumName }) : t('mediaPlayerPage.goToAlbum')}
                    </span>
                </TvButton>
            ) : null}
            {canPickAudio ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => {
                        setOpen(false);
                        setMode('main');
                        try {
                            delete document.documentElement.dataset.tvMenuOpen;
                        } catch {
                            /* ignore */
                        }
                        setTrackPicker('audio');
                    }}
                >
                    <Volume2 className={iconClass} />
                    {t('mediaPlayerPage.selectAudio')}
                </TvButton>
            ) : null}
            {canPickSubtitles ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => {
                        setOpen(false);
                        setMode('main');
                        try {
                            delete document.documentElement.dataset.tvMenuOpen;
                        } catch {
                            /* ignore */
                        }
                        setTrackPicker('subtitles');
                    }}
                >
                    <Captions className={iconClass} />
                    {t('mediaPlayerPage.selectSubtitles')}
                </TvButton>
            ) : null}
            {String(item.summary || '').trim() ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => {
                        setOpen(false);
                        setMode('main');
                        try {
                            delete document.documentElement.dataset.tvMenuOpen;
                        } catch {
                            /* ignore */
                        }
                        setMoreDetailsOpen(true);
                    }}
                >
                    <AlignLeft className={iconClass} />
                    {t('mediaPlayerPage.moreDetails')}
                </TvButton>
            ) : null}
            {canRefreshMetadata ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(async () => {
                        toast(t('mediaPlayerPage.metadataRefreshStarted'), 'info');
                        const result = await refreshMediaPlayerItemMetadata(item.ratingKey, {
                            serverId: item.serverId || null,
                            baseline: item,
                        });
                        toast(
                            result.updated
                                ? t('mediaPlayerPage.metadataRefreshUpdated')
                                : t('mediaPlayerPage.metadataRefreshPending'),
                            result.updated ? 'success' : 'info',
                        );
                    })}
                >
                    <RefreshCw className={iconClass} />
                    {t('mediaPlayerPage.refreshMetadata')}
                </TvButton>
            ) : null}
            {canManage ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => setMode('manage')}
                >
                    <Settings2 className={iconClass} />
                    <span className="min-w-0 flex-1 whitespace-nowrap">{t('mediaPlayerPage.manage')}</span>
                    <ChevronRight className="h-3.5 w-3.5 shrink-0 opacity-60" />
                </TvButton>
            ) : null}
            {canOfflineDownload ? (
                <>
                    {!useContextSheet ? <div className="my-1.5 border-t border-white/10" /> : null}
                    {downloadRow?.status === 'complete' ? (
                        <TvButton
                            type="button"
                            role="menuitem"
                            data-tv-item="1"
                            data-tv-menu-item="1"
                            className={itemClass}
                            disabled={downloadBusy}
                            onClick={() => choose(async () => {
                                setDownloadBusy(true);
                                try {
                                    await deleteMediaDownload({
                                        id: downloadRow.id,
                                        ratingKey: item.ratingKey,
                                    });
                                    setDownloadRow(null);
                                    toast(t('mediaPlayerPage.downloadRemoved'));
                                } catch {
                                    toast(t('mediaPlayerPage.downloadError'), 'error');
                                } finally {
                                    setDownloadBusy(false);
                                }
                            })}
                        >
                            <Trash2 className={iconClass} />
                            {t('mediaPlayerPage.downloadRemove')}
                        </TvButton>
                    ) : downloadRow?.status === 'downloading' || downloadRow?.status === 'queued' ? (
                        <TvButton
                            type="button"
                            role="menuitem"
                            data-tv-item="1"
                            data-tv-menu-item="1"
                            className={itemClass}
                            disabled={downloadBusy}
                            onClick={() => choose(async () => {
                                setDownloadBusy(true);
                                try {
                                    if (downloadRow.id) await cancelMediaDownload(downloadRow.id);
                                    setDownloadRow((prev) => (prev ? { ...prev, status: 'cancelled' } : prev));
                                    toast(t('mediaPlayerPage.downloadCancelled'));
                                } catch {
                                    toast(t('mediaPlayerPage.downloadError'), 'error');
                                } finally {
                                    setDownloadBusy(false);
                                }
                            })}
                        >
                            <Download className={iconClass} />
                            {downloadRow.totalBytes && downloadRow.bytes
                                ? t('mediaPlayerPage.downloadProgress', {
                                    percent: Math.min(99, Math.round((Number(downloadRow.bytes) / Number(downloadRow.totalBytes)) * 100)),
                                })
                                : t('mediaPlayerPage.downloadCancel')}
                        </TvButton>
                    ) : (
                        <>
                            <TvButton
                                type="button"
                                role="menuitem"
                                data-tv-item="1"
                                data-tv-menu-item="1"
                                className={itemClass}
                                disabled={downloadBusy}
                                onClick={() => (nativeMenuWanted ? setMode('download') : setDownloadPickerOpen((open) => !open))}
                            >
                                <Download className={iconClass} />
                                {nativeMenuWanted ? <span className="min-w-0 flex-1 whitespace-nowrap">{t('mediaPlayerPage.download')}</span> : t('mediaPlayerPage.download')}
                                {nativeMenuWanted ? <ChevronRight className="h-3.5 w-3.5 shrink-0 opacity-60" /> : null}
                            </TvButton>
                            {downloadPickerOpen ? renderDownloadOptions() : null}
                            {downloadPickerOpen ? <div ref={downloadOptionsEndRef} aria-hidden className="h-px" /> : null}
                        </>
                    )}
                </>
            ) : null}
            {isAdmin ? (
                <>
                    {!useContextSheet && !canOfflineDownload ? <div className="my-1.5 border-t border-white/10" /> : null}
                    {canAdminFileDownload ? (
                        <TvButton
                            type="button"
                            role="menuitem"
                            data-tv-item="1"
                            data-tv-menu-item="1"
                            className={itemClass}
                            onClick={() => choose(async () => {
                                await startMediaPlayerDownload(item.ratingKey);
                                toast(t('mediaPlayerPage.downloadStarted'));
                            })}
                        >
                            <Download className={iconClass} />
                            {t('mediaPlayerPage.download')}
                        </TvButton>
                    ) : null}
                    {readPlayerSettings().allowMenuDelete ? (
                    <TvButton
                        type="button"
                        role="menuitem"
                        data-tv-item="1"
                        data-tv-menu-item="1"
                        className={`${itemClass} text-red-300 hover:bg-red-500/15`}
                        onClick={async () => {
                            close();
                            const ok = await askConfirm(t('mediaPlayerPage.deleteConfirm', { title: item.title }), { danger: true, confirmLabel: t('common.delete') });
                            if (!ok) return;
                            void deleteMediaPlayerItem(item.ratingKey).then(() => {
                                onDeleted?.(item);
                                toast(t('mediaPlayerPage.deletedTitle', { title: item.title }));
                            }).catch(() => {
                                toast(t('mediaPlayerPage.actionError'), 'error');
                            });
                        }}
                    >
                        <Trash2 className={iconClass} />
                        {t('mediaPlayerPage.delete')}
                    </TvButton>
                    ) : null}
                </>
            ) : null}
            {canFileInfo ? (
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={openFileInfo}
                >
                    <Info className={iconClass} />
                    {t('mediaPlayerPage.fileInfo')}
                </TvButton>
            ) : null}
        </>
    ) : mode === 'download' ? (
        <div className={`flex flex-col ${useContextSheet ? 'min-h-0 flex-1' : 'max-h-72'}`}>
            <TvButton
                type="button"
                data-tv-item="1"
                data-tv-menu-item="1"
                className={useContextSheet
                    ? 'mb-1 flex items-center gap-2 px-4 py-2.5 text-left text-sm font-bold uppercase tracking-wider text-white/55 hover:bg-white/[0.06]'
                    : 'flex items-center gap-2 px-3.5 py-2 text-left text-xs font-bold uppercase tracking-wider text-muted hover:bg-white/5'}
                onClick={() => setMode('main')}
            >
                {t('mediaPlayerPage.back')}
            </TvButton>
            <div className="min-h-0 flex-1 overflow-y-auto custom-scrollbar" data-tv-overlay-scroll="1">
                {renderDownloadOptions()}
            </div>
        </div>
    ) : mode === 'manage' ? (
        <div className={`flex flex-col ${useContextSheet ? 'min-h-0 flex-1' : 'max-h-72'}`}>
            <TvButton
                type="button"
                data-tv-item="1"
                data-tv-menu-item="1"
                className={useContextSheet
                    ? 'mb-1 flex items-center gap-2 px-4 py-2.5 text-left text-sm font-bold uppercase tracking-wider text-white/55 hover:bg-white/[0.06]'
                    : 'flex items-center gap-2 px-3.5 py-2 text-left text-xs font-bold uppercase tracking-wider text-muted hover:bg-white/5'}
                onClick={() => setMode('main')}
            >
                {t('mediaPlayerPage.back')}
            </TvButton>
            <div className="min-h-0 flex-1 overflow-y-auto custom-scrollbar" data-tv-overlay-scroll="1">
                <TvButton type="button" role="menuitem" data-tv-item="1" data-tv-menu-item="1" className={itemClass} onClick={() => openManage('edit')}>
                    <Pencil className={iconClass} />
                    {t('mediaPlayerPage.manageEditMetadata')}
                </TvButton>
                <TvButton type="button" role="menuitem" data-tv-item="1" data-tv-menu-item="1" className={itemClass} onClick={() => openManage('artwork')}>
                    <ImageIcon className={iconClass} />
                    {t('mediaPlayerPage.manageChangeArtwork')}
                </TvButton>
                {item.type === 'movie' || item.type === 'show' ? (
                    <TvButton type="button" role="menuitem" data-tv-item="1" data-tv-menu-item="1" className={itemClass} onClick={() => openManage('match')}>
                        <Link2 className={iconClass} />
                        {t('mediaPlayerPage.manageFixMatch')}
                    </TvButton>
                ) : null}
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(async () => {
                        toast(t('mediaPlayerPage.metadataRefreshStarted'), 'info');
                        const result = await refreshMediaPlayerItemMetadata(item.ratingKey, {
                            serverId: item.serverId || null,
                            baseline: item,
                        });
                        toast(
                            result.updated
                                ? t('mediaPlayerPage.metadataRefreshUpdated')
                                : t('mediaPlayerPage.metadataRefreshPending'),
                            result.updated ? 'success' : 'info',
                        );
                    })}
                >
                    <RefreshCw className={iconClass} />
                    {t('mediaPlayerPage.refreshMetadata')}
                </TvButton>
                <TvButton
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(async () => {
                        await analyzeManageItem(item.ratingKey, item.serverId);
                        toast(t('mediaPlayerPage.manageAnalyzeStarted'), 'info');
                    })}
                >
                    <Activity className={iconClass} />
                    {t('mediaPlayerPage.manageAnalyze')}
                </TvButton>
                <TvButton type="button" role="menuitem" data-tv-item="1" data-tv-menu-item="1" className={itemClass} onClick={() => openManage('history')}>
                    <History className={iconClass} />
                    {t('mediaPlayerPage.managePlayHistory')}
                </TvButton>
            </div>
        </div>
    ) : mode === 'collection' ? (
        <div className={`flex flex-col ${useContextSheet ? 'min-h-0 flex-1' : 'max-h-72'}`}>
            <TvButton
                type="button"
                data-tv-item="1"
                data-tv-menu-item="1"
                className={useContextSheet
                    ? 'mb-1 flex items-center gap-2 px-4 py-2.5 text-left text-sm font-bold uppercase tracking-wider text-white/55 hover:bg-white/[0.06]'
                    : 'flex items-center gap-2 px-3.5 py-2 text-left text-xs font-bold uppercase tracking-wider text-muted hover:bg-white/5'}
                onClick={() => setMode('main')}
            >
                {t('mediaPlayerPage.back')}
            </TvButton>
            <div className="min-h-0 flex-1 overflow-y-auto custom-scrollbar" data-tv-overlay-scroll="1">
                {collectionsLoading ? (
                    <p className="px-4 py-3 text-sm text-white/55">{t('mediaPlayerPage.loading')}</p>
                ) : null}
                {collectionTargets.map((target) => (
                    <TvButton
                        key={target.ratingKey}
                        type="button"
                        data-tv-item="1"
                        data-tv-menu-item="1"
                        className={itemClass}
                        onClick={() => choose(async () => {
                            if (target.hasItem) {
                                toast(t('mediaPlayerPage.alreadyInCollection', { name: target.title }), 'info');
                                return;
                            }
                            await addMediaPlayerCollectionItem(target.ratingKey, item.ratingKey, item.serverId);
                            toast(t('mediaPlayerPage.addedToCollection', { name: target.title }));
                        })}
                    >
                        <span className="min-w-0 flex-1 truncate">{target.title}</span>
                        {target.hasItem ? <CheckCircle2 className="h-4 w-4 shrink-0 text-plex" aria-hidden /> : null}
                    </TvButton>
                ))}
            </div>
            <form
                className={`flex gap-1 ${useContextSheet ? 'mt-2 border-t border-white/10 pt-3' : 'border-t border-white/10 p-2'}`}
                onSubmit={(event) => {
                    event.preventDefault();
                    const title = newCollectionName.trim();
                    if (!title) return;
                    choose(async () => {
                        await createMediaPlayerCollection(title, item.ratingKey, item.serverId);
                        toast(t('mediaPlayerPage.addedToCollection', { name: title }));
                    });
                }}
            >
                <input
                    value={newCollectionName}
                    onChange={(event) => setNewCollectionName(event.target.value)}
                    placeholder={t('mediaPlayerPage.collectionName')}
                    className="min-w-0 flex-1 rounded-lg border border-white/15 bg-white/5 px-2 py-1.5 text-xs text-white"
                />
                <button type="submit" className="rounded-lg bg-plex px-2 py-1.5 text-[10px] font-black text-black">
                    {t('mediaPlayerPage.createCollection')}
                </button>
            </form>
        </div>
    ) : (
        <div className={`flex flex-col ${useContextSheet ? 'min-h-0 flex-1' : 'max-h-72'}`}>
            <TvButton
                type="button"
                data-tv-item="1"
                data-tv-menu-item="1"
                className={useContextSheet
                    ? 'mb-1 flex items-center gap-2 px-4 py-2.5 text-left text-sm font-bold uppercase tracking-wider text-white/55 hover:bg-white/[0.06]'
                    : 'flex items-center gap-2 px-3.5 py-2 text-left text-xs font-bold uppercase tracking-wider text-muted hover:bg-white/5'}
                onClick={() => setMode('main')}
            >
                {t('mediaPlayerPage.back')}
            </TvButton>
            <div className="min-h-0 flex-1 overflow-y-auto custom-scrollbar" data-tv-overlay-scroll="1">
                {playlists.map((playlist) => (
                    <TvButton
                        key={playlist.ratingKey}
                        type="button"
                        data-tv-item="1"
                        data-tv-menu-item="1"
                        className={itemClass}
                        onClick={() => choose(async () => {
                            await addMediaPlayerPlaylistItem(playlist.ratingKey, item.ratingKey);
                            toast(t('mediaPlayerPage.addedToPlaylist', { name: playlist.title }));
                        })}
                    >
                        <span className="truncate">{playlist.title}</span>
                    </TvButton>
                ))}
            </div>
            <form
                className={`flex gap-1 ${useContextSheet ? 'mt-2 border-t border-white/10 pt-3' : 'border-t border-white/10 p-2'}`}
                onSubmit={(event) => {
                    event.preventDefault();
                    const title = newPlaylistName.trim();
                    if (!title) return;
                    choose(async () => {
                        const created = await createMediaPlayerPlaylist(title, item.ratingKey);
                        toast(t('mediaPlayerPage.addedToPlaylist', { name: created.item?.title || title }));
                    });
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
    );

    const showSeasonLinks = showSeasonQuickLinks ? (
        <>
            <div className="my-2 border-t border-white/10" />
            <TvButton
                type="button"
                role="menuitem"
                data-tv-item="1"
                data-tv-menu-item="1"
                className={itemClass}
                onClick={() => choose(() => onOpenItem?.(item))}
            >
                <Tv className={iconClass} />
                <span className="whitespace-nowrap">{t('mediaPlayerPage.goToShow')}</span>
            </TvButton>
            {sheetSeasons.map((season) => (
                <TvButton
                    key={season.ratingKey}
                    type="button"
                    role="menuitem"
                    data-tv-item="1"
                    data-tv-menu-item="1"
                    className={itemClass}
                    onClick={() => choose(() => {
                        onOpenItem?.({
                            ...season,
                            thumb: season.thumb || item.thumb,
                            art: season.art || item.art,
                            showTitle: season.showTitle || item.title || item.showTitle,
                            parentRatingKey: item.ratingKey,
                            serverId: season.serverId || item.serverId,
                            canPlay: false,
                        });
                    })}
                >
                    <Layers className={iconClass} />
                    <span className="min-w-0 flex-1 truncate">
                        {season.title || (season.index != null ? t('mediaPlayerPage.goToNamed', { title: `Season ${season.index}` }) : t('mediaPlayerPage.goToSeason'))}
                    </span>
                </TvButton>
            ))}
        </>
    ) : null;

    const stopBubble = {
        onClick: (event: React.MouseEvent) => event.stopPropagation(),
        onClickCapture: (event: React.MouseEvent) => {
            if (Date.now() - openedAtRef.current < 450) {
                event.preventDefault();
                event.stopPropagation();
            }
        },
        onContextMenu: (event: React.MouseEvent) => event.preventDefault(),
    };

    const menuShell = open ? (
        useContextSheet ? (
            <div
                className="fixed inset-0 z-[3500] flex justify-end bg-black/35"
                data-tv-context-backdrop="1"
                onClick={(event) => {
                    if (event.target === event.currentTarget) close();
                }}
            >
                <div
                    ref={menuRef}
                    role="menu"
                    data-tv-item-menu="1"
                    data-tv-context-sheet="1"
                    tabIndex={-1}
                    className="player-context-sheet flex max-h-full w-[min(30rem,48vw)] min-w-[22rem] flex-col overflow-hidden outline-none"
                    {...stopBubble}
                >
                    {mode === 'main' ? (
                        <>
                            {sheetLogoUrl && !sheetLogoFailed ? (
                                <div className="player-context-logo mb-5 flex w-full shrink-0 items-center justify-center px-1 pt-1">
                                    {/* A set height (not just a ceiling) so small logos are not left at their tiny
                                        natural size; tall / padded marks are grown a little (growSmall). */}
                                    <PlayerClearLogo
                                        src={sheetLogoUrl}
                                        alt={item.title || t('mediaPlayerPage.unknownTitle')}
                                        center
                                        growSmall
                                        className="mx-auto h-[min(6.5rem,calc(3.75rem*var(--logo-scale,1)))] w-auto max-w-[90%] object-contain object-center drop-shadow-[0_6px_18px_rgba(0,0,0,0.45)]"
                                        onError={() => setSheetLogoFailed(true)}
                                    />
                                </div>
                            ) : (
                                <h2 className="shrink-0 truncate px-4 pb-4 pt-1 text-[1.35rem] font-bold leading-tight tracking-tight text-white">
                                    {item.title || t('mediaPlayerPage.unknownTitle')}
                                </h2>
                            )}
                            {menuServerName ? (
                                <p className="-mt-2 mb-4 shrink-0 truncate px-4 text-center text-[0.8rem] font-semibold uppercase tracking-[0.14em] text-white/45">
                                    {menuServerName}
                                </p>
                            ) : null}
                            {(canPrimaryOpen || canPrimaryWatch || (mode === 'main' && rateRow)) ? (
                                <div className="mb-4 flex w-full shrink-0 flex-col gap-2.5">
                                    {canPrimaryWatch ? (
                                        <TvButton
                                            type="button"
                                            role="menuitem"
                                            data-tv-item="1"
                                            data-tv-menu-item="1"
                                            data-tv-menu-watch="1"
                                            className="flex w-full items-center justify-center gap-2.5 rounded-full bg-white px-5 py-3.5 text-[1.08rem] font-bold text-zinc-900 outline-none"
                                            onClick={() => choose(playPrimary)}
                                        >
                                            <Play className="h-5 w-5 fill-current" />
                                            {primaryWatchLabel}
                                        </TvButton>
                                    ) : null}
                                    {mode === 'main' ? rateRow : null}
                                    {canPrimaryOpen ? (
                                        <TvButton
                                            type="button"
                                            role="menuitem"
                                            data-tv-item="1"
                                            data-tv-menu-item="1"
                                            data-tv-menu-watch="1"
                                            className="flex w-full items-center justify-center gap-2.5 rounded-full bg-white px-5 py-3.5 text-[1.08rem] font-bold text-zinc-900 outline-none"
                                            onClick={() => choose(() => onOpenItem?.(item))}
                                        >
                                            {t('mediaPlayerPage.moreInfo')}
                                        </TvButton>
                                    ) : null}
                                </div>
                            ) : null}
                            {/* TV remote scrolls the nearest overlay-scroll; the sheet itself is overflow-hidden. */}
                            <div className="min-h-0 flex-1 overflow-y-auto overscroll-contain hide-scrollbar" data-tv-overlay-scroll="1">
                                {actionRows}
                                {showSeasonLinks}
                            </div>
                        </>
                    ) : (
                        <div className="flex min-h-0 flex-1 flex-col overflow-y-auto overscroll-contain hide-scrollbar" data-tv-overlay-scroll="1">
                            {actionRows}
                        </div>
                    )}
                </div>
            </div>
        ) : useMobileModal ? (
            <div
                // While the native list is up this copy is only a data source: hidden, and without the markers that
                // make the native title page step aside for an open web menu.
                className={hideWebMenu ? 'pointer-events-none invisible fixed inset-0 z-40 flex items-end' : 'fixed inset-0 z-[3500] flex items-end bg-black/60'}
                data-player-mobile-context={hideWebMenu ? undefined : '1'}
                onClick={(event) => {
                    if (event.target === event.currentTarget) close();
                }}
            >
                <div
                    ref={menuRef}
                    role={hideWebMenu ? undefined : 'menu'}
                    data-tv-item-menu={hideWebMenu ? undefined : '1'}
                    className="player-mobile-context-modal flex max-h-[62dvh] w-full flex-col overflow-hidden rounded-t-[1.75rem] bg-black pb-[max(0.75rem,env(safe-area-inset-bottom))] shadow-[0_-12px_60px_rgba(0,0,0,0.7)]"
                    {...stopBubble}
                    {...createSheetSwipe(close)}
                >
                    <button
                        type="button"
                        aria-label={t('common.close')}
                        className="flex shrink-0 justify-center pb-3 pt-3"
                        onClick={close}
                    >
                        <span className="h-1 w-11 rounded-full bg-white/35" />
                    </button>
                    <div className="shrink-0 px-6 pb-4 text-center" data-menu-head="1">
                        <p className="truncate text-[1.1rem] font-bold leading-tight text-white">
                            {(item.type === 'episode' ? (item.showTitle || item.title) : item.title) || t('mediaPlayerPage.unknownTitle')}
                        </p>
                        {item.type === 'episode' && item.parentIndex != null && item.index != null ? (
                            <p className="mt-0.5 text-sm text-white/60">{`S${item.parentIndex} • E${item.index}`}</p>
                        ) : null}
                    </div>
                    <div data-sheet-list="1" className="min-h-0 flex-1 overflow-y-auto overscroll-contain">
                        {mode === 'main' && canPrimaryWatch ? (
                            <button
                                type="button"
                                role="menuitem"
                                className={itemClass}
                                onClick={() => choose(playPrimary)}
                            >
                                <Play className="h-6 w-6 shrink-0 fill-current" />
                                {primaryWatchLabel}
                            </button>
                        ) : null}
                        {actionRows}
                    </div>
                </div>
            </div>
        ) : (
            <div
                ref={menuRef}
                role="menu"
                data-tv-item-menu="1"
                className="player-popup-surface player-context-menu fixed z-[3500] w-max min-w-[220px] max-w-[min(calc(100vw-1.25rem),26rem)] overflow-y-auto overscroll-contain rounded-lg py-1.5 text-sm text-white shadow-[0_12px_40px_rgba(0,0,0,0.55)]"
                style={{ top: pos.top, left: pos.left, maxHeight: pos.maxHeight || undefined }}
                {...stopBubble}
            >
                {actionRows}
            </div>
        )
    ) : null;

    const menu = !menuShell
        ? menuShell
        : createPortal(menuShell, document.body);

    return (
        <div className={variant === 'toolbar' ? 'relative media-details-action-slot' : ''}>
            <TvButton
                ref={triggerRef}
                type="button"
                tabIndex={hideTrigger || hidePosterTrigger ? -1 : undefined}
                data-tv-item={variant === 'toolbar' && !hideTrigger ? '1' : undefined}
                data-tv-action={variant === 'toolbar' && !hideTrigger ? '1' : undefined}
                data-tv-key={variant === 'toolbar' && !hideTrigger ? `more:${item.ratingKey}` : undefined}
                aria-hidden={hideTrigger || hidePosterTrigger ? true : undefined}
                aria-label={t('mediaPlayerPage.moreActions')}
                aria-haspopup="menu"
                aria-expanded={open}
                className={hideTrigger || hidePosterTrigger
                    ? 'sr-only'
                    : variant === 'toolbar'
                    ? 'inline-flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border border-white/15 bg-white/5 text-white transition-colors hover:border-plex/40 hover:bg-white/10'
                    : 'pointer-events-auto absolute bottom-1.5 right-1.5 z-30 hidden h-8 w-8 items-center justify-center rounded-full bg-black/70 text-white transition hover:bg-black md:flex md:opacity-0 md:group-hover:opacity-100'}
                onClick={(event) => {
                    event.preventDefault();
                    event.stopPropagation();
                    if (open) close();
                    else openAt();
                }}
            >
                <MoreVertical className="h-4 w-4" />
                {variant === 'toolbar' ? <span className="media-details-action-label">{t('mediaPlayerPage.actionMore')}</span> : null}
            </TvButton>
            {menu}
            {moreDetailsOpen ? <PlayerMoreDetails item={item} onClose={() => setMoreDetailsOpen(false)} /> : null}
            {manageView && !(manageNative && !nativeManageFailed) ? (
                <PlayerManageDialog
                    item={item}
                    view={manageView}
                    onClose={() => setManageView(null)}
                    onToast={onToast}
                />
            ) : null}
            {fileInfoItem ? (
                <PlayerFileInfo
                    item={fileInfoItem}
                    loading={fileInfoLoading}
                    mediaIndex={mediaIndex}
                    audioStreamId={audioStreamId}
                    onClose={() => setFileInfoItem(null)}
                />
            ) : null}
            {trackPicker && typeof document !== 'undefined' ? createPortal(
                <div
                    className={`fixed inset-0 z-[3600] flex items-center justify-center bg-black/85 p-4${trackOn ? ' invisible' : ''}`}
                    role="dialog"
                    aria-modal="true"
                    data-tv-track-dialog="1"
                    {...portalShield}
                >
                    <div className="player-popup-surface flex max-h-[min(78vh,44rem)] w-full max-w-lg flex-col rounded-2xl border border-white/10 p-5 shadow-2xl">
                        <p className="shrink-0 text-xs font-black uppercase tracking-widest text-muted">
                            {trackPicker === 'audio' ? t('mediaPlayerPage.selectAudio') : t('mediaPlayerPage.selectSubtitles')}
                        </p>
                        <h2 className="mt-2 shrink-0 truncate text-lg font-bold text-text">{item.title}</h2>
                        <div
                            className="mt-4 min-h-0 flex-1 overflow-y-auto overscroll-contain hide-scrollbar"
                            data-tv-rail="1"
                            data-tv-overlay-scroll="1"
                        >
                            <div className="flex flex-col gap-3 py-1">
                                {(trackPicker === 'audio'
                                    ? audioTracks
                                    : [{ id: '0', label: t('mediaPlayerPage.subtitlesOff') }, ...subtitleTracks]
                                ).map((row) => {
                                    const selected = trackPicker === 'audio'
                                        ? String(row.id) === String(audioStreamId || audioTracks[0]?.id)
                                        : String(row.id) === String(subtitleStreamId || '0');
                                    return (
                                        <TvButton
                                            key={row.id}
                                            type="button"
                                            data-tv-item="1"
                                            data-tv-action="1"
                                            data-tv-menu-item="1"
                                            aria-checked={selected}
                                            data-tv-track-primary={selected ? '1' : undefined}
                                            onClick={() => {
                                                if (trackPicker === 'audio') onAudioChange?.(row.id);
                                                else onSubtitleChange?.(row.id);
                                                setTrackPicker(null);
                                            }}
                                            className={`player-track-option flex items-center justify-between gap-3 rounded-xl border px-4 py-3 text-left text-sm font-bold outline-none ${
                                                selected
                                                    ? 'is-selected border-white/10 bg-white/5 text-plex'
                                                    : 'border-white/10 bg-white/5 text-text hover:border-plex/40 hover:bg-white/10'
                                            }`}
                                        >
                                            <span className="min-w-0 truncate">{row.label}</span>
                                            {/* A tick, not a fill: a filled row read as a second focus ring on TV. */}
                                            {selected ? <CheckCircle2 className="h-4 w-4 shrink-0" aria-hidden data-nm-skip="1" /> : null}
                                        </TvButton>
                                    );
                                })}
                            </div>
                        </div>
                        <TvButton
                            type="button"
                            data-tv-item="1"
                            data-tv-action="1"
                            onClick={() => setTrackPicker(null)}
                            className="mt-3 shrink-0 rounded-xl px-4 py-2.5 text-sm font-bold text-muted hover:text-text outline-none"
                        >
                            {t('common.close')}
                        </TvButton>
                    </div>
                </div>,
                document.body,
            ) : null}
            {seasonWatchOpen && (item.type === 'season' || canMarkSeasonWatched) ? (
                <PlayerSeasonWatchDialog
                    episodeCount={item.type === 'season' ? Number(item.leafCount || 0) : 0}
                    busy={seasonWatchBusy}
                    tvShell={tvShell}
                    onConfirm={() => {
                        if (seasonWatchBusy) return;
                        const seasonRatingKey = item.type === 'season' ? item.ratingKey : seasonKey;
                        if (!seasonRatingKey) return;
                        setSeasonWatchBusy(true);
                        void setSeasonEpisodesWatched(seasonRatingKey, true, item.serverId)
                            .then(() => {
                                onWatchedChange?.(item, true);
                                toast(t('mediaPlayerPage.markedWatched'));
                                setSeasonWatchOpen(false);
                            })
                            .catch(() => {
                                toast(t('mediaPlayerPage.actionError'), 'error');
                            })
                            .finally(() => setSeasonWatchBusy(false));
                    }}
                    onClose={() => { if (!seasonWatchBusy) setSeasonWatchOpen(false); }}
                />
            ) : null}
        </div>
    );
});

PlayerItemMenu.displayName = 'PlayerItemMenu';
