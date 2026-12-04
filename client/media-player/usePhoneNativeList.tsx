import React, { useEffect, useRef, useState } from 'react';
import { isPhoneUi } from '../plex-client/config';
import { isNativePhoneHomeSupported } from '../plex-client/nativePhoneHome';
import { PlayerItemMenu, type PlayerItemMenuHandle } from './PlayerItemMenu';
import { phoneCaptionLines } from './PlayerPosterCard';
import { newSeasonInfo, premiereLineText } from './playerUtils';
import { useDiscoverI18n } from './host';
import { useNativePhoneBrowseGrid } from './useNativePhoneBrowseGrid';
import { usePlayerSettings } from './usePlayerSettings';
import type { PlayerItem, PlayerPlayOptions } from './types';

type Options = {
    tvShell: boolean;
    loading: boolean;
    error: boolean;
    items: PlayerItem[];
    resetKey: string;
    onOpenItem: (item: PlayerItem) => void;
    onPlay: (item: PlayerItem, opts?: PlayerPlayOptions) => void;
    onPlayNext?: (item: PlayerItem) => void;
    onToast?: (message: string, type?: 'success' | 'error' | 'info') => void;
    isAdmin?: boolean;
    playlistsEnabled?: boolean;
};

/**
 * A list screen (Playlists, Hub view more, Studio, Collection) on the native phone grid: the same wiring as the Watchlist.
 * Only on the phone with the beta setting "Native phone screens" on. The page keeps its own hidden card copy for layout;
 * the poster caption is the web card's second line; a long press opens the page's item menu (`menu` goes inside the grid).
 * Put `data-tv-browse-layout` on the page wrapper and `data-tv-browse-grid` on the grid when `phoneNative`; hide the Size slider when `phoneShown`.
 */
export const usePhoneNativeList = ({ tvShell, loading, error, items, resetKey, onOpenItem, onPlay, onPlayNext, onToast, isAdmin = false, playlistsEnabled = true }: Options) => {
    const { t } = useDiscoverI18n();
    const [settings] = usePlayerSettings();
    const phoneNative = !tvShell && isPhoneUi() && settings.nativePhoneUi && isNativePhoneHomeSupported();
    const [menuItem, setMenuItem] = useState<PlayerItem | null>(null);
    const menuRef = useRef<PlayerItemMenuHandle | null>(null);
    useEffect(() => {
        if (!menuItem) return undefined;
        const id = window.setTimeout(() => menuRef.current?.openAt(), 0);
        return () => window.clearTimeout(id);
    }, [menuItem]);
    const phoneShown = useNativePhoneBrowseGrid({
        enabled: phoneNative,
        active: true,
        loading,
        error,
        items,
        square: false,
        subtitle: (item) => phoneCaptionLines(item)[1],
        note: (item) => (settings.showNewSeasonBadge && !item.heroCard ? premiereLineText(newSeasonInfo(item), t) || '' : ''),
        resetKey,
        onOpenItem,
        onLongPress: (item) => {
            if (item.type === 'collection' || item.type === 'artist' || item.type === 'album' || item.type === 'playlist' || item.type === 'person') return;
            setMenuItem(item);
        },
    });
    useEffect(() => {
        if (!phoneShown) setMenuItem(null);
    }, [phoneShown]);
    const menu = phoneShown && menuItem ? (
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
    ) : null;
    return { phoneNative, phoneShown, menu };
};
