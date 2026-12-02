import React, { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { X } from 'lucide-react';
import { useDiscoverI18n } from './host';
import { TvButton } from '../shared/TvButton';
import {
    detectPlayerHdrLabel,
    formatBitrateMbps,
    formatPlayerResolution,
    plexBackdropUrl,
    plexImageUrl,
    plexLogoUrl,
} from './playerUtils';
import { useNativeDialog } from '../plex-client/useNativeDialog';
import { usePhoneNativeSheet } from './usePhoneNativeSheet';
import type { PlayerItem, PlayerVersion } from './types';

type Props = {
    item: PlayerItem;
    tvShell?: boolean;
    /** Index of the version remembered for this title, shown as Current. */
    currentIndex?: number | null;
    onPick: (mediaIndex: number) => void;
    onClose: () => void;
};

/**
 * "Select version" for a title that has more than one file (e.g. 4K and 1080p), shown
 * whenever Play is pressed from anywhere that did not already pick one.
 */
export const PlayerVersionDialog: React.FC<Props> = ({ item, tvShell = false, currentIndex = null, onPick, onClose }) => {
    const { t } = useDiscoverI18n();
    const [logoFailed, setLogoFailed] = useState(false);
    const choices: PlayerVersion[] = item.versions || [];
    const episode = item.type === 'episode';
    const stillPath = episode ? (item.episodeThumb || item.thumb) : '';
    const backdropUrl = plexBackdropUrl(stillPath || item.art || item.heroArt || item.thumb);
    const logoUrl = plexLogoUrl(item.logo);
    const showLogo = Boolean(logoUrl) && !logoFailed;
    const heading = episode ? (item.showTitle || item.title) : item.title;

    useEffect(() => {
        window.addEventListener('smp-tv-overlay-close', onClose);
        const focusId = window.setTimeout(() => {
            document.querySelector<HTMLElement>('[data-tv-version-primary="1"]')?.focus();
        }, 40);
        return () => {
            window.removeEventListener('smp-tv-overlay-close', onClose);
            window.clearTimeout(focusId);
        };
    }, [onClose]);

    const parts = (row: PlayerVersion) => {
        const media = (item.mediaInfo || [])[row.mediaIndex];
        const resolution = row.resolution || formatPlayerResolution(row.height || media?.height, media?.videoResolution) || row.label;
        const hdr = detectPlayerHdrLabel({ mediaInfo: item.mediaInfo, mediaIndex: row.mediaIndex });
        const codec = (value?: string | null) => String(value || '').trim().toUpperCase();
        const detail = [codec(row.videoCodec || media?.videoCodec), hdr, codec(row.audioCodec || media?.audioCodec), codec(row.container || media?.container)]
            .filter(Boolean)
            .join(' · ');
        return { resolution, detail, bitrate: formatBitrateMbps(row.bitrate || media?.bitrate) };
    };
    const label = (row: PlayerVersion) => {
        const p = parts(row);
        return [p.resolution, p.bitrate].filter(Boolean).join(' · ') || row.label;
    };

    const abs = (url: string) => (/^https?:\/\//.test(url) ? url : '');
    const native = useNativeDialog(
        {
            eyebrow: t('mediaPlayerPage.selectVersion'),
            art: abs(plexImageUrl(stillPath || item.art || item.heroArt || item.thumb, 960, 540, { quality: 80 })),
            logo: abs(logoUrl || ''),
            title: heading,
            focus: 'v0',
            buttons: [
                ...choices.map((row, index) => {
                    const p = parts(row);
                    return {
                        k: `v${index}`,
                        l: p.resolution || row.label,
                        d: p.detail || row.label,
                        r: [p.bitrate, currentIndex === row.mediaIndex ? t('mediaPlayerPage.currentVersion') : ''].filter(Boolean).join(' · '),
                    };
                }),
                { k: 'back', l: t('common.close') },
            ],
        },
        (key) => {
            const match = /^v(\d+)$/.exec(key);
            if (match && choices[Number(match[1])]) onPick(choices[Number(match[1])].mediaIndex);
            else onClose();
        },
    );

    // Phone with native screens on: drawn natively over the native title page (see usePhoneNativeSheet).
    const phoneSheet = usePhoneNativeSheet({
        kind: 'versions',
        eyebrow: t('mediaPlayerPage.selectVersion'),
        art: abs(plexImageUrl(stillPath || item.art || item.heroArt || item.thumb, 960, 540, { quality: 80 })),
        logo: abs(logoUrl || ''),
        title: heading,
        closeLabel: t('common.close'),
        rows: choices.map((row) => {
            const p = parts(row);
            return {
                id: String(row.mediaIndex),
                res: p.resolution || row.label,
                detail: p.detail || row.label,
                rate: p.bitrate,
                current: currentIndex === row.mediaIndex,
                currentLabel: t('mediaPlayerPage.currentVersion'),
            };
        }),
    }, (id) => {
        const match = /^sheet:version:(\d+)$/.exec(id);
        if (match) onPick(Number(match[1]));
        else if (id === 'sheet:close') onClose();
    }, !tvShell);

    if (typeof document === 'undefined') return null;
    return createPortal(
        <div
            className={`smp-resume smp-version-dialog${tvShell ? ' is-tv' : ''}${native || phoneSheet !== 'web' ? ' invisible' : ''}`}
            // Without these the hidden copy would count as an open web dialog and hide the native title page.
            role={phoneSheet === 'web' ? 'dialog' : undefined}
            aria-modal={phoneSheet === 'web' ? 'true' : undefined}
            aria-labelledby="player-version-title"
            data-tv-version-dialog={phoneSheet === 'web' ? '1' : undefined}
        >
            <div className="smp-resume-scrim" aria-hidden onClick={onClose} />
            <div className="smp-resume-card player-resume-dialog-enter">
                {backdropUrl ? <img className="smp-resume-art" src={backdropUrl} alt="" aria-hidden /> : null}
                <div className="smp-resume-fade" aria-hidden />
                <div className="smp-resume-body smp-version-body">
                    <p className="smp-resume-eyebrow">{t('mediaPlayerPage.selectVersion')}</p>
                    {showLogo ? (
                        <img
                            className="smp-resume-logo"
                            src={logoUrl || ''}
                            alt={heading || ''}
                            onError={() => setLogoFailed(true)}
                        />
                    ) : null}
                    <h2 id="player-version-title" className={showLogo ? 'sr-only' : 'smp-resume-title'}>
                        {heading}
                    </h2>
                    <div className="smp-version-list" data-tv-rail="1">
                        {choices.map((row, index) => {
                            const p = parts(row);
                            return (
                                <TvButton
                                    key={row.id || row.mediaIndex}
                                    type="button"
                                    data-tv-item="1"
                                    data-tv-action="1"
                                    data-tv-version-primary={index === 0 ? '1' : undefined}
                                    onClick={() => onPick(row.mediaIndex)}
                                    className="smp-version-row"
                                    aria-label={label(row)}
                                >
                                    <span className="smp-version-res">{p.resolution}</span>
                                    <span className="smp-version-detail">{p.detail || row.label}</span>
                                    {p.bitrate ? <span className="smp-version-rate">{p.bitrate}</span> : null}
                                    {currentIndex === row.mediaIndex ? <span className="smp-version-rate">{t('mediaPlayerPage.currentVersion')}</span> : null}
                                </TvButton>
                            );
                        })}
                    </div>
                    <div className="smp-resume-actions">
                        <TvButton
                            type="button"
                            data-tv-item="1"
                            data-tv-action="1"
                            onClick={onClose}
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
    );
};
