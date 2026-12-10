import React, { useEffect, useRef, useState } from 'react';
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
import { fetchMediaPlayerWatchlist, PLAYER_WATCHLIST_EVENT, sameWatchlistEntry, setMediaPlayerWatched, type PlayerWatchlistChange } from './api';
import { isPhoneUi } from '../plex-client/config';
import { isNativePhoneHomeSupported } from '../plex-client/nativePhoneHome';
import { nativeScreenOn } from '../plex-client/nativePlexClient';
import { PlayerPosterCard, phoneCaptionLines } from './PlayerPosterCard';
import { PlayerItemMenu, type PlayerItemMenuHandle } from './PlayerItemMenu';
import { PlayerTvStatusPanel } from './PlayerTvStatusPanel';
import { useNativeBrowseGrid } from './useNativeBrowseGrid';
import { useNativePhoneBrowseGrid } from './useNativePhoneBrowseGrid';
import { usePlayerSettings } from './usePlayerSettings';
import { newSeasonInfo, premiereLineText } from './playerUtils';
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

/** Last list shown: coming back from a title paints it at once (no skeleton) and refreshes behind it. */
let cachedItems: PlayerItem[] | null = null;

const isTvShell = () => {
    try {
        return document.documentElement?.dataset?.tv === '1'
            || window.__PLEX_CLIENT__?.isTv === true;
    } catch {
        return false;
    }
};

export const MediaPlayerWatchlist: React.FC<Props> = ({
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
    const [items, setItems] = useState<PlayerItem[]>(() => cachedItems || []);
    const [loading, setLoading] = useState(() => !cachedItems);
    const [error, setError] = useState<string | null>(null);
    const tvShell = isTvShell();
    const [settings] = usePlayerSettings();

    // The poster grid is drawn by the native view on Android TV (Native Home on); the page keeps its own copy for actions.
    const kotlinScreen = nativeScreenOn('watchlist');
    const [nativeDrawn, setNativeDrawn] = useState(false);
    const loadRef = useRef<() => void>(() => undefined);
    // With the native grid up there is no page copy of the cards: one item menu, opened for whichever title was long-pressed.
    const noCopy = kotlinScreen && nativeDrawn;
    const phoneNative = !tvShell && isPhoneUi() && settings.nativePhoneUi && isNativePhoneHomeSupported();
    const [menuItem, setMenuItem] = useState<PlayerItem | null>(null);
    const menuRef = useRef<PlayerItemMenuHandle | null>(null);
    useEffect(() => {
        if (!menuItem) return;
        const id = window.setTimeout(() => menuRef.current?.openAt(), 0);
        return () => window.clearTimeout(id);
    }, [menuItem]);
    useEffect(() => {
        if (!noCopy && !phoneNative) setMenuItem(null);
    }, [noCopy, phoneNative]);
    useNativeBrowseGrid({
        onLongPressItem: noCopy ? setMenuItem : undefined,
        active: tvShell,
        loading,
        error: Boolean(error),
        items,
        captions: {
            sub: (item) => (item.year ? String(item.year) : ''),
            note: (item) => (settings.showNewSeasonBadge && !item.heroCard ? premiereLineText(newSeasonInfo(item), t) || '' : ''),
        },
        tickPosition: settings.watchedTickPosition,
        resetKey: 'watchlist',
        onOpenItem,
        kotlinWatchlist: kotlinScreen,
        kotlinTitle: t('mediaPlayerPage.navWatchlist'),
        onTitleDrawn: setNativeDrawn,
        statusMessage: error || t('mediaPlayerPage.watchlistEmpty'),
        retryLabel: t('common.retry'),
        onRetry: () => loadRef.current(),
    });

    // Phone: the poster grid is drawn by the native phone grid (beta setting "Native phone screens"); the page keeps its own hidden copy for layout and actions.
    const phoneShown = useNativePhoneBrowseGrid({
        enabled: phoneNative,
        active: true,
        loading,
        error: Boolean(error),
        items,
        square: false,
        subtitle: (item) => phoneCaptionLines(item)[1],
        note: (item) => (settings.showNewSeasonBadge && !item.heroCard ? premiereLineText(newSeasonInfo(item), t) || '' : ''),
        resetKey: 'watchlist',
        onOpenItem,
        onLongPress: setMenuItem,
    });

    const load = () => {
        setLoading(true);
        fetchMediaPlayerWatchlist(true)
            .then((data) => {
                cachedItems = data.items || [];
                setItems(cachedItems);
                setError(null);
            })
            .catch((err) => setError(String(err?.message || t('mediaPlayerPage.loadError'))))
            .finally(() => setLoading(false));
    };

    loadRef.current = load;

    useEffect(() => {
        let cancelled = false;
        if (!cachedItems) setLoading(true);
        fetchMediaPlayerWatchlist(true)
            .then((data) => {
                if (cancelled) return;
                cachedItems = data.items || [];
                setItems(cachedItems);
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

    // Removed from the item menu (or anywhere else): drop it from this page right away.
    useEffect(() => {
        const onChange = (event: Event) => {
            const detail = (event as CustomEvent<PlayerWatchlistChange>).detail || {};
            if (detail.watchlisted === false && detail.item) {
                const gone = detail.item;
                setItems((prev) => {
                    cachedItems = prev.filter((row) => !sameWatchlistEntry(row, gone));
                    return cachedItems;
                });
            } else if (detail.refresh) {
                fetchMediaPlayerWatchlist(true)
                    .then((data) => setItems(data.items || []))
                    .catch(() => undefined);
            }
        };
        window.addEventListener(PLAYER_WATCHLIST_EVENT, onChange);
        return () => window.removeEventListener(PLAYER_WATCHLIST_EVENT, onChange);
    }, []);

    const toggleWatched = async (item: PlayerItem) => {
        const next = !item.watched;
        setItems((prev) => prev.map((row) => (
            row.ratingKey === item.ratingKey ? { ...row, watched: next } : row
        )));
        try {
            await setMediaPlayerWatched(item.ratingKey, next, item);
        } catch {
            setItems((prev) => prev.map((row) => (
                row.ratingKey === item.ratingKey ? { ...row, watched: item.watched } : row
            )));
        }
    };

    const nativePanel = kotlinScreen && nativeDrawn;
    if (tvShell && error) {
        return (
            <div style={nativePanel ? { visibility: 'hidden' } : undefined}>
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
            <div className="flex flex-col gap-5 pb-8" data-tv-watchlist="1">
                <h1 className={discoveryTheme.heading}>{t('mediaPlayerPage.navWatchlist')}</h1>
                <div style={nativePanel ? { visibility: 'hidden' } : undefined}>
                    <PlayerTvStatusPanel
                        title={t('mediaPlayerPage.watchlistEmpty')}
                        onBack={onBack}
                        autoFocus={!nativePanel}
                    />
                </div>
            </div>
        );
    }

    return (
        <div className="flex flex-col gap-5 pb-8" data-tv-watchlist={tvShell ? '1' : undefined} data-tv-browse-layout={phoneNative ? '1' : undefined}>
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
                    <h1 className={discoveryTheme.heading} style={kotlinScreen && nativeDrawn ? { visibility: 'hidden' } : undefined}>{t('mediaPlayerPage.navWatchlist')}</h1>
                </div>
                {!tvShell && !phoneShown ? (
                    <DiscoverGridSizeSelect value={gridSize} onChange={setGridSize} />
                ) : null}
            </div>

            {loading ? (
                <PosterGridSkeleton
                    className={upgraderPosterGridClass(gridSize)}
                    style={{ ...upgraderPosterGridStyle(gridSize), ...(kotlinScreen && nativeDrawn ? { visibility: 'hidden' as const } : {}) }}
                    {...(tvShell ? { count: 24, variant: 'home' as const } : {})}
                />
            ) : error ? (
                <div className={discoveryTheme.emptyState}>
                    <p className={discoveryTheme.emptyTitle}>{error}</p>
                </div>
            ) : !items.length ? (
                <div className={discoveryTheme.emptyState}>
                    <p className={discoveryTheme.emptyTitle}>{t('mediaPlayerPage.watchlistEmpty')}</p>
                </div>
            ) : (
                <div
                    className={upgraderPosterGridClass(gridSize)}
                    style={upgraderPosterGridStyle(gridSize)}
                    data-tv-browse-grid={tvShell || phoneNative ? '1' : undefined}
                    data-tv-row={tvShell ? '1' : undefined}
                    data-tv-rail={tvShell ? '1' : undefined}
                    data-tv-poster-grid={tvShell ? '1' : undefined}
                >
                    {noCopy ? null : items.map((item, index) => (
                        <PlayerPosterCard
                            key={item.ratingKey}
                            item={item}
                            browseIndex={tvShell ? index : undefined}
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
                    {(noCopy || phoneShown) && menuItem ? (
                        <PlayerItemMenu
                            key={String(menuItem.ratingKey)}
                            ref={menuRef}
                            hideTrigger
                            item={menuItem}
                            isAdmin={isAdmin}
                            playlistsEnabled={playlistsEnabled}
                            onOpenItem={onOpenItem}
                            onPlay={onPlay}
                            onPlayNext={onPlayNext}
                            onToast={onToast}
                        />
                    ) : null}
                </div>
            )}
        </div>
    );
};
