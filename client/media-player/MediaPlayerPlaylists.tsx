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
import { fetchMediaPlayerPlaylists } from './api';
import { PlayerPosterCard } from './PlayerPosterCard';
import { PlayerTvStatusPanel } from './PlayerTvStatusPanel';
import { useNativeFailPanel } from './useNativeFailPanel';
import { useNativeBrowseGrid } from './useNativeBrowseGrid';
import { usePhoneNativeList } from './usePhoneNativeList';
import { loadKotlinWatchlistScreen, nativeScreenOn } from '../plex-client/nativePlexClient';
import { usePlayerSettings } from './usePlayerSettings';
import type { PlayerItem, PlayerPlayOptions } from './types';

type Props = {
    onBack: () => void;
    onOpenItem: (item: PlayerItem) => void;
    onPlay: (item: PlayerItem, opts?: PlayerPlayOptions) => void;
    onPlayNext?: (item: PlayerItem) => void;
    onToast?: (message: string, type?: 'success' | 'error' | 'info') => void;
    isAdmin?: boolean;
    playlistsEnabled?: boolean;
};

const isTvShell = () => {
    try {
        return document.documentElement?.dataset?.tv === '1'
            || window.__PLEX_CLIENT__?.isTv === true;
    } catch {
        return false;
    }
};

export const MediaPlayerPlaylists: React.FC<Props> = ({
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
    const [items, setItems] = useState<PlayerItem[]>([]);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState<string | null>(null);
    const tvShell = isTvShell();
    const [settings] = usePlayerSettings();

    const load = () => {
        setLoading(true);
        fetchMediaPlayerPlaylists({ force: true })
            .then((data) => {
                setItems(data.items || []);
                setError(null);
            })
            .catch((err) => setError(String(err?.message || t('mediaPlayerPage.loadError'))))
            .finally(() => setLoading(false));
    };

    // The poster grid is drawn by the native view on Android TV when smpNativeScreens has 'playlists' (off by default). Kotlin builds the
    // heading, cards, layout and the loading / empty / failed panels (the Watchlist screen over the playlists list); the page keeps no cards.
    const nativeOn = tvShell && nativeScreenOn('playlists');
    const emptyText = t('mediaPlayerPage.emptyPlaylists');
    const kotlinCards = useCallback(() => loadKotlinWatchlistScreen(t('mediaPlayerPage.playlists'), 'playlists', emptyText), [t, emptyText]);
    const [nativeDrawn, setNativeDrawn] = useState(false);
    useNativeBrowseGrid({
        active: nativeOn,
        loading,
        error: Boolean(error),
        items,
        captions: { sub: (item) => (item.year ? String(item.year) : ''), note: () => '' },
        tickPosition: settings.watchedTickPosition,
        resetKey: 'playlists',
        onOpenItem,
        kotlinWatchlist: nativeOn,
        kotlinCards: nativeOn ? kotlinCards : undefined,
        kotlinTitle: t('mediaPlayerPage.playlists'),
        onTitleDrawn: setNativeDrawn,
        statusMessage: error || emptyText,
        retryLabel: t('common.retry'),
        onRetry: load,
    });

    // Phone: the native phone grid (beta setting); cards stay on the page for layout.
    const phoneList = usePhoneNativeList({ tvShell, loading, error: Boolean(error), items, resetKey: 'playlists', onOpenItem, onPlay, onPlayNext, onToast, isAdmin, playlistsEnabled });

    useEffect(() => {
        let cancelled = false;
        setLoading(true);
        fetchMediaPlayerPlaylists({ force: true })
            .then((data) => {
                if (cancelled) return;
                setItems(data.items || []);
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
    }, [t]);

    const failPanel = useNativeFailPanel({
        active: tvShell && !loading,
        message: error || null,
        title: t('mediaPlayerPage.loadError'),
        retry: t('common.retry'),
        close: t('common.back'),
        onRetry: () => { void load(); },
        onBack,
    });
    void failPanel;

    const nativePanel = nativeOn && nativeDrawn;
    if (tvShell && error) {
        return (
            <div style={nativePanel ? { visibility: 'hidden' } : undefined} data-tv-browse-root={nativeOn ? '1' : undefined}>
                <PlayerTvStatusPanel
                    title={error}
                    onRetry={load}
                    onBack={onBack}
                    autoFocus={!nativePanel}
                />
            </div>
        );
    }

    if (tvShell && !loading && !items.length && !error) {
        return (
            <div className="flex flex-col gap-5 pb-8" data-tv-playlists="1" data-tv-browse-root={nativeOn ? '1' : undefined}>
                <h1 className={discoveryTheme.heading} style={nativePanel ? { visibility: 'hidden' } : undefined}>{t('mediaPlayerPage.playlists')}</h1>
                <div style={nativePanel ? { visibility: 'hidden' } : undefined}>
                    <PlayerTvStatusPanel
                        title={t('mediaPlayerPage.emptyPlaylists')}
                        onBack={onBack}
                        autoFocus={!nativePanel}
                    />
                </div>
            </div>
        );
    }

    return (
        <div className="flex flex-col gap-5 pb-8" data-tv-playlists={tvShell ? '1' : undefined} data-tv-grid-top={tvShell ? '1' : undefined} data-tv-browse-root={tvShell ? '1' : undefined} data-tv-browse-layout={phoneList.phoneNative ? '1' : undefined}>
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
                    <h1 className={discoveryTheme.heading} style={nativePanel ? { visibility: 'hidden' } : undefined}>{t('mediaPlayerPage.playlists')}</h1>
                </div>
                {!tvShell && !phoneList.phoneShown ? (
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
                    <p className={discoveryTheme.emptyTitle}>{t('mediaPlayerPage.emptyPlaylists')}</p>
                </div>
            ) : (
                <div
                    className={upgraderPosterGridClass(gridSize)}
                    style={upgraderPosterGridStyle(gridSize)}
                    data-tv-browse-grid={tvShell || phoneList.phoneNative ? '1' : undefined}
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
                            onToast={onToast}
                            isAdmin={isAdmin}
                            playlistsEnabled={playlistsEnabled}
                        />
                    ))}
                    {phoneList.menu}
                </div>
            )}
        </div>
    );
};
