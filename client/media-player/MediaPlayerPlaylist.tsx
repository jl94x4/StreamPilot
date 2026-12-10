import React, { useCallback, useEffect, useState } from 'react';
import { ArrowLeft } from 'lucide-react';
import {
    DiscoverGridSizeSelect,
    discoveryTheme,
    PosterGridSkeleton,
    upgraderPosterGridClass,
    upgraderPosterGridStyle,
    useDiscoverGridSize,
    useDiscoverI18n,
} from './host';
import { fetchMediaPlayerPlaylist, fetchMediaPlayerPlaylists, setMediaPlayerWatched } from './api';
import { PlayerPosterCard } from './PlayerPosterCard';
import { PlayerTvStatusPanel } from './PlayerTvStatusPanel';
import { useNativeFailPanel } from './useNativeFailPanel';
import { loadKotlinCollectionScreen, nativeScreenOn } from '../plex-client/nativePlexClient';
import { useNativeBrowseGrid } from './useNativeBrowseGrid';
import { usePlayerSettings } from './usePlayerSettings';
import { formatEpisodeCode } from './playerUtils';
import type { PlayerItem, PlayerPlayOptions } from './types';

type Props = {
    ratingKey: string;
    onBack: () => void;
    onOpenItem: (item: PlayerItem) => void;
    onPlay: (item: PlayerItem, opts?: PlayerPlayOptions) => void;
    onPlayNext?: (item: PlayerItem) => void;
    onToast?: (message: string, type?: 'success' | 'error' | 'info') => void;
    isAdmin?: boolean;
    playlistsEnabled?: boolean;
};

export const MediaPlayerPlaylist: React.FC<Props> = ({
    ratingKey,
    onBack,
    onOpenItem,
    onPlay,
    onPlayNext,
    onToast,
    isAdmin = false,
    playlistsEnabled = true,
}) => {
    const { t } = useDiscoverI18n();
    const [gridSize, setGridSize] = useDiscoverGridSize();
    const [title, setTitle] = useState(t('mediaPlayerPage.playlists'));
    const [items, setItems] = useState<PlayerItem[]>([]);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState<string | null>(null);
    const [settings] = usePlayerSettings();
    const tvShell = typeof document !== 'undefined' && (
        document.documentElement?.dataset?.tv === '1' || window.__PLEX_CLIENT__?.isTv === true
    );

    // The playlist route answers with the placeholder name "Playlist"; the real name is in the playlists list (cached by the client).
    const realName = (data: { item?: { title?: string } }) => {
        const name = data.item?.title;
        if (name && name !== 'Playlist') return;
        void fetchMediaPlayerPlaylists().then((all) => {
            const hit = (all.items || []).find((row) => String(row.ratingKey) === String(ratingKey));
            if (hit?.title) setTitle(hit.title);
        }).catch(() => undefined);
    };

    const load = () => {
        setLoading(true);
        fetchMediaPlayerPlaylist(ratingKey)
            .then((data) => {
                setTitle(data.item?.title || t('mediaPlayerPage.playlists'));
                realName(data);
                setItems(data.children || []);
                setError(null);
            })
            .catch((err) => setError(String(err?.message || t('mediaPlayerPage.loadError'))))
            .finally(() => setLoading(false));
    };

    useEffect(() => {
        let cancelled = false;
        setLoading(true);
        fetchMediaPlayerPlaylist(ratingKey)
            .then((data) => {
                if (cancelled) return;
                setTitle(data.item?.title || t('mediaPlayerPage.playlists'));
                realName(data);
                setItems(data.children || []);
                setError(null);
            })
            .catch((err) => {
                if (cancelled) return;
                setError(String(err?.message || t('mediaPlayerPage.loadError')));
            })
            .finally(() => {
                if (!cancelled) setLoading(false);
            });
        return () => { cancelled = true; };
    }, [ratingKey, t]);

    const toggleWatched = async (item: PlayerItem) => {
        const next = !item.watched;
        setItems((prev) => prev.map((row) => (
            row.ratingKey === item.ratingKey
                ? { ...row, watched: next, viewCount: next ? Math.max(1, row.viewCount || 0) : 0 }
                : row
        )));
        try {
            await setMediaPlayerWatched(item.ratingKey, next, item);
        } catch {
            setItems((prev) => prev.map((row) => (
                row.ratingKey === item.ratingKey ? { ...row, watched: item.watched } : row
            )));
        }
    };

    // The poster grid is drawn by the native view on Android TV (landscape stills for episodes); the page keeps its own copy for focus and actions.
    const episodeLines = (item: PlayerItem) => {
        if (item.type !== 'episode') return { title: '', sub: '' };
        const epName = String(item.episodeTitle || (item.showTitle && item.title && item.title !== item.showTitle ? item.title : '') || '').trim();
        const heading = [formatEpisodeCode(item), epName].filter(Boolean).join(' · ');
        const showName = String(item.showTitle || '').trim();
        return { title: heading || showName || item.title, sub: heading && showName && showName !== epName ? showName : '' };
    };
    // smpNativeScreens has 'playlists': Kotlin builds the heading, cards and layout (landscape stills for an all-episode playlist).
    const kotlinScreen = tvShell && nativeScreenOn('playlists');
    const kotlinCards = useCallback(
        () => loadKotlinCollectionScreen(ratingKey, '', t('mediaPlayerPage.playlists'), t('mediaPlayerPage.playlists'), true),
        [ratingKey, t],
    );
    const [nativeDrawn, setNativeDrawn] = useState(false);
    const headingHidden = kotlinScreen && nativeDrawn;
    useNativeBrowseGrid({
        kotlinCards: kotlinScreen ? kotlinCards : undefined,
        kotlinHeading: kotlinScreen ? { title, eyebrow: t('mediaPlayerPage.playlists') } : undefined,
        onTitleDrawn: setNativeDrawn,
        active: tvShell,
        loading,
        error: Boolean(error),
        items,
        captions: {
            title: (item) => episodeLines(item).title,
            sub: (item) => (item.type === 'episode' ? episodeLines(item).sub : (item.year ? String(item.year) : '')),
            note: () => '',
        },
        tickPosition: settings.watchedTickPosition,
        redrawKey: settings.spoilerShows.join('|'),
        resetKey: `playlist:${ratingKey}`,
        onOpenItem,
        statusMessage: error || t('mediaPlayerPage.emptyPlaylist'),
        retryLabel: t('common.retry'),
        onRetry: load,
    });

    const failPanel = useNativeFailPanel({
        active: !loading,
        message: error || null,
        title: t('mediaPlayerPage.loadError'),
        retry: t('common.retry'),
        close: t('common.back'),
        onRetry: () => { void load(); },
        onBack,
    });
    void failPanel;

    if (tvShell && error) {
        return (
            <PlayerTvStatusPanel
                title={error}
                onRetry={load}
                onBack={onBack}
            />
        );
    }

    if (tvShell && !loading && !items.length && !error) {
        return (
            <div className="flex flex-col gap-5 pb-8" data-tv-playlist="1">
                <div>
                    <p className={discoveryTheme.personalEyebrow}>{t('mediaPlayerPage.playlists')}</p>
                    <h1 className={discoveryTheme.heading}>{title}</h1>
                </div>
                <PlayerTvStatusPanel
                    title={t('mediaPlayerPage.emptyPlaylist')}
                    onBack={onBack}
                />
            </div>
        );
    }

    return (
        <div className="flex flex-col gap-5 pb-8" data-tv-playlist={tvShell ? '1' : undefined} data-tv-grid-top={tvShell ? '1' : undefined} data-tv-browse-root={tvShell ? '1' : undefined}>
            <div className="flex flex-wrap items-end justify-between gap-3">
                <div>
                    {!tvShell ? (
                        <button
                            type="button"
                            onClick={onBack}
                            className="player-page-back mb-2 inline-flex items-center gap-2 text-sm font-bold text-muted hover:text-text"
                        >
                            <ArrowLeft className="h-4 w-4" />
                            {t('mediaPlayerPage.back')}
                        </button>
                    ) : null}
                    <p className={discoveryTheme.personalEyebrow} style={headingHidden ? { visibility: 'hidden' } : undefined}>{t('mediaPlayerPage.playlists')}</p>
                    <h1 className={discoveryTheme.heading} style={headingHidden ? { visibility: 'hidden' } : undefined}>{title}</h1>
                </div>
                {!tvShell ? (
                    <DiscoverGridSizeSelect value={gridSize} onChange={setGridSize} />
                ) : null}
            </div>

            {loading ? (
                <PosterGridSkeleton
                    className={upgraderPosterGridClass(gridSize)}
                    style={upgraderPosterGridStyle(gridSize)}
                    {...(tvShell ? { count: 24, variant: 'home' as const } : {})}
                />
            ) : error ? (
                <div className={discoveryTheme.emptyState}>
                    <p className={discoveryTheme.emptyTitle}>{error}</p>
                </div>
            ) : !items.length ? (
                <div className={discoveryTheme.emptyState}>
                    <p className={discoveryTheme.emptyTitle}>{t('mediaPlayerPage.emptyPlaylist')}</p>
                </div>
            ) : (
                <div
                    className={upgraderPosterGridClass(gridSize)}
                    style={upgraderPosterGridStyle(gridSize)}
                    data-tv-browse-grid={tvShell ? '1' : undefined}
                    data-tv-row={tvShell ? '1' : undefined}
                    data-tv-rail={tvShell ? '1' : undefined}
                    data-tv-poster-grid={tvShell ? '1' : undefined}
                >
                    {items.map((item, index) => (
                        <PlayerPosterCard
                            key={item.ratingKey}
                            browseIndex={tvShell ? index : undefined}
                            item={item}
                            imagePriority={index < 12}
                            onOpenItem={onOpenItem}
                            onPlay={onPlay}
                            onPlayNext={onPlayNext}
                            onToggleWatched={toggleWatched}
                            onToast={onToast}
                            isAdmin={isAdmin}
                            playlistsEnabled={playlistsEnabled}
                        />
                    ))}
                </div>
            )}
        </div>
    );
};
