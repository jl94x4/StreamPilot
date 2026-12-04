import React, { useCallback, useEffect, useRef, useState } from 'react';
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
import { fetchMediaPlayerStudio, setMediaPlayerWatched } from './api';
import { PlayerPosterCard } from './PlayerPosterCard';
import { PlayerItemMenu, type PlayerItemMenuHandle } from './PlayerItemMenu';
import { loadKotlinStudioScreen, nativeScreenOn } from '../plex-client/nativePlexClient';
import { PlayerTvStatusPanel } from './PlayerTvStatusPanel';
import { useNativeBrowseGrid } from './useNativeBrowseGrid';
import { usePhoneNativeList } from './usePhoneNativeList';
import { usePlayerSettings } from './usePlayerSettings';
import { newSeasonInfo, premiereLineText } from './playerUtils';
import type { PlayerItem, PlayerPlayOptions } from './types';

type Props = {
    studioKey: string;
    name?: string;
    sectionKey?: string;
    mediaType?: 'movie' | 'show';
    /** Other Plex tags of the same brand, searched together. */
    alts?: string[];
    onBack: () => void;
    onOpenItem: (item: PlayerItem) => void;
    onPlay: (item: PlayerItem, opts?: PlayerPlayOptions) => void;
};

export const MediaPlayerStudio: React.FC<Props> = ({
    studioKey,
    name,
    sectionKey,
    mediaType,
    alts,
    onBack,
    onOpenItem,
    onPlay,
}) => {
    const { t } = useDiscoverI18n();
    const [gridSize, setGridSize] = useDiscoverGridSize();
    const [title, setTitle] = useState(name || (mediaType === 'show' ? t('mediaPlayerPage.network') : t('media.studio')));
    const [items, setItems] = useState<PlayerItem[]>([]);
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState<string | null>(null);
    const [attempt, setAttempt] = useState(0);
    const retry = () => setAttempt((n) => n + 1);
    const tvShell = typeof document !== 'undefined' && (
        document.documentElement?.dataset?.tv === '1' || window.__PLEX_CLIENT__?.isTv === true
    );
    const eyebrow = mediaType === 'show' ? t('mediaPlayerPage.network') : t('media.studio');

    // Stable effect key for the alt tags (the array is rebuilt on every route read).
    const altList = (alts || []).join('\n');

    const [settings] = usePlayerSettings();

    // The poster grid is drawn by the native view on Android TV (Native Home on); the page keeps its own copy for actions,
    // unless smpNativeScreens has 'studio': then Kotlin builds the heading, cards and layout and the page keeps no cards.
    const kotlinScreen = nativeScreenOn('studio');
    const [nativeDrawn, setNativeDrawn] = useState(false);
    const noCopy = kotlinScreen && nativeDrawn;
    const [menuItem, setMenuItem] = useState<PlayerItem | null>(null);
    const menuRef = useRef<PlayerItemMenuHandle | null>(null);
    useEffect(() => {
        if (!menuItem) return undefined;
        const id = window.setTimeout(() => menuRef.current?.openAt(), 0);
        return () => window.clearTimeout(id);
    }, [menuItem]);
    useEffect(() => {
        if (!noCopy) setMenuItem(null);
    }, [noCopy]);
    const kotlinCards = useCallback(
        () => loadKotlinStudioScreen(studioKey, { name, sectionKey, mediaType, alts: altList ? altList.split('\n') : [], eyebrow }),
        [studioKey, name, sectionKey, mediaType, altList, eyebrow],
    );
    useNativeBrowseGrid({
        kotlinCards: kotlinScreen ? kotlinCards : undefined,
        onTitleDrawn: setNativeDrawn,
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
        resetKey: `studio:${studioKey}`,
        onOpenItem,
        kotlinHeading: kotlinScreen ? { title, eyebrow } : undefined,
        statusMessage: error || t('mediaPlayerPage.emptyStudio'),
        retryLabel: t('common.retry'),
        onRetry: retry,
    });
    // Phone: the native phone grid (beta setting); cards stay on the page for layout.
    const phoneList = usePhoneNativeList({ tvShell, loading, error: Boolean(error), items, resetKey: `studio:${studioKey}`, onOpenItem, onPlay });

    useEffect(() => {
        let cancelled = false;
        setLoading(true);
        fetchMediaPlayerStudio(studioKey, { name, sectionKey, mediaType, alts: altList ? altList.split('\n') : [] })
            .then((data) => {
                if (cancelled) return;
                setTitle(data.studio?.name || name || eyebrow);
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
    }, [altList, eyebrow, mediaType, name, sectionKey, studioKey, t, attempt]);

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

    return (
        <div className="flex flex-col gap-5 pb-8" data-tv-browse-root={tvShell ? '1' : undefined} data-tv-browse-layout={phoneList.phoneNative ? '1' : undefined}>
            <div className="flex flex-wrap items-end justify-between gap-3">
                <div>
                    <button
                        type="button"
                        onClick={onBack}
                        className="player-page-back mb-2 inline-flex items-center gap-2 text-sm font-bold text-muted hover:text-text"
                    >
                        <ArrowLeft className="h-4 w-4" />
                        {t('mediaPlayerPage.back')}
                    </button>
                    <p className={discoveryTheme.personalEyebrow} style={noCopy ? { visibility: 'hidden' } : undefined}>{eyebrow}</p>
                    <h1 className={discoveryTheme.heading} style={noCopy ? { visibility: 'hidden' } : undefined}>{title}</h1>
                </div>
                {phoneList.phoneShown ? null : <DiscoverGridSizeSelect value={gridSize} onChange={setGridSize} />}
            </div>

            {loading ? (
                <div style={noCopy ? { visibility: 'hidden' } : undefined}>
                <PosterGridSkeleton
                    className={upgraderPosterGridClass(gridSize)}
                    style={upgraderPosterGridStyle(gridSize)}
                    {...(tvShell ? { count: 24, variant: 'home' as const } : {})}
                />
                </div>
            ) : error && tvShell ? (
                <div style={noCopy ? { visibility: 'hidden' } : undefined}><PlayerTvStatusPanel title={error} onRetry={retry} onBack={onBack} /></div>
            ) : error ? (
                <div className={discoveryTheme.emptyState}>
                    <p className={discoveryTheme.emptyTitle}>{error}</p>
                </div>
            ) : !items.length ? (
                <div className={discoveryTheme.emptyState} style={noCopy ? { visibility: 'hidden' } : undefined}>
                    <p className={discoveryTheme.emptyTitle}>{t('mediaPlayerPage.emptyStudio')}</p>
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
                    {noCopy ? null : items.map((item, index) => (
                        <PlayerPosterCard
                            key={item.ratingKey}
                            browseIndex={tvShell ? index : undefined}
                            item={item}
                            onOpenItem={onOpenItem}
                            onPlay={onPlay}
                            onToggleWatched={toggleWatched}
                        />
                    ))}
                    {noCopy && menuItem ? (
                        <PlayerItemMenu
                            key={String(menuItem.ratingKey)}
                            ref={menuRef}
                            hideTrigger
                            item={menuItem}
                            onOpenItem={onOpenItem}
                            onPlay={onPlay}
                        />
                    ) : null}
                    {phoneList.menu}
                </div>
            )}
        </div>
    );
};
