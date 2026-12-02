import React, { useEffect, useMemo, useRef, useState } from 'react';
import { Play, RotateCcw, X } from 'lucide-react';
import { useDiscoverI18n } from './host';
import {
    formatClock,
    formatEpisodeCode,
    formatPlayerDuration,
    plexBackdropUrl,
    plexImageUrl,
    plexLogoUrl,
    progressPercent,
} from './playerUtils';
import { nativeDialogsSupported, useNativeDialog } from '../plex-client/useNativeDialog';
import { isNativePhoneHomeSupported } from '../plex-client/nativePhoneHome';
import { nativePhoneDetailsDismissSheet, nativePhoneDetailsSheet, onNativePhoneDetailsAction } from '../plex-client/nativePhoneDetails';
import { readPlayerSettings } from './playerSettings';
import type { PlayerItem } from './types';

type Props = {
    item: PlayerItem;
    offsetMs: number;
    tvShell?: boolean;
    onResume: () => void;
    onStartOver: () => void;
    onClose: () => void;
};

/**
 * "Resume playback?" — a small billboard: the title's art fading into the card, its logo,
 * where you left off, then Resume / Start over / close in one row (title-page buttons).
 */
export const PlayerResumeDialog: React.FC<Props> = ({
    item,
    offsetMs,
    tvShell = false,
    onResume,
    onStartOver,
    onClose,
}) => {
    const { t } = useDiscoverI18n();
    const [logoFailed, setLogoFailed] = useState(false);
    const [artFailed, setArtFailed] = useState(false);
    const durationMs = Number(item.durationMs || 0);
    const progress = useMemo(() => {
        if (durationMs > 0 && offsetMs > 0) {
            return Math.min(100, Math.max(2, (offsetMs / durationMs) * 100));
        }
        return progressPercent({ ...item, viewOffsetMs: offsetMs });
    }, [durationMs, item, offsetMs]);

    const episode = item.type === 'episode';
    const episodeCode = formatEpisodeCode(item);
    const heading = episode ? (item.showTitle || item.title) : item.title;
    const episodeName = episode ? String(item.episodeTitle || item.title || '').trim() : '';
    const episodeTitleLine = episodeName && episodeName !== heading ? episodeName : '';
    const episodeLine = episode ? [item.seasonTitle && !episodeCode ? item.seasonTitle : '', episodeCode].filter(Boolean).join(' · ') : '';
    // An episode shows its own still as the backdrop; the show art is only the fallback.
    const stillPath = episode ? (item.episodeThumb || item.thumb) : '';
    const artUrl = plexBackdropUrl(stillPath || item.art || item.heroArt || item.thumb);
    const logoUrl = plexLogoUrl(item.logo);
    const showLogo = Boolean(logoUrl) && !logoFailed;
    const timeLeftMs = durationMs > offsetMs ? durationMs - offsetMs : 0;
    const aired = item.originallyAvailableAt ? new Date(item.originallyAvailableAt) : null;
    const airedLabel = aired && Number.isFinite(aired.getTime())
        ? aired.toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' })
        : (item.year ? String(item.year) : '');
    const rating = Number(item.audienceRating);
    const metaBits = [
        airedLabel,
        String(item.contentRating || '').replace(/^[a-z]{2}\//i, ''),
        Number.isFinite(rating) && rating > 0 ? `★ ${rating.toFixed(1)}` : '',
        formatPlayerDuration(durationMs),
    ].filter(Boolean);
    const endsAt = timeLeftMs > 0
        ? new Date(Date.now() + timeLeftMs).toLocaleTimeString(undefined, { hour: 'numeric', minute: '2-digit' })
        : '';
    const summary = String(item.summary || '').trim();

    const abs = (url: string) => (/^https?:\/\//.test(url) ? url : '');
    const dialogPayload = {
            eyebrow: t('mediaPlayerPage.resumeTitle'),
            art: abs(plexImageUrl(stillPath || item.art || item.heroArt || item.thumb, 960, 540, { quality: 80 })),
            logo: abs(logoUrl || ''),
            title: heading,
            subtitle: [episodeLine, episodeTitleLine].filter(Boolean).join(' · '),
            meta: metaBits.join(' · '),
            summary,
            progress: {
                pct: durationMs > 0 ? progress : 0,
                l: t('mediaPlayerPage.resumeFrom', { time: formatClock(offsetMs) }),
                r: timeLeftMs > 0 ? `${formatPlayerDuration(timeLeftMs)} ${t('mediaPlayerPage.remaining')}${endsAt ? ` · Ends ${endsAt}` : ''}` : '',
            },
            row: true,
            focus: 'resume',
            buttons: [
                { k: 'resume', l: t('mediaPlayerPage.resume'), p: true },
                { k: 'start', l: t('mediaPlayerPage.startOver') },
                { k: 'back', l: t('common.close') },
            ],
    };
    const native = useNativeDialog(
        dialogPayload,
        (key) => {
            if (key === 'resume') onResume();
            else if (key === 'start') onStartOver();
            else onClose();
        },
    );

    // Phone with native screens on: the card is drawn natively over the native title page. The web card stays as the
    // fallback and is kept invisible until we know whether native could open it.
    const phoneNativeWanted = !tvShell && !nativeDialogsSupported() && isNativePhoneHomeSupported() && readPlayerSettings().nativePhoneUi === true;
    const [phoneSheet, setPhoneSheet] = useState<'pending' | 'native' | 'web'>(phoneNativeWanted ? 'pending' : 'web');
    const handlersRef = useRef({ onResume, onStartOver, onClose });
    handlersRef.current = { onResume, onStartOver, onClose };
    const specRef = useRef<Record<string, unknown>>({});
    specRef.current = {
        kind: 'resume',
        eyebrow: dialogPayload.eyebrow,
        art: dialogPayload.art,
        logo: dialogPayload.logo,
        title: dialogPayload.title,
        subtitle: dialogPayload.subtitle,
        meta: dialogPayload.meta,
        summary: dialogPayload.summary,
        pct: dialogPayload.progress.pct,
        left: dialogPayload.progress.l,
        right: dialogPayload.progress.r,
        resumeLabel: t('mediaPlayerPage.resume'),
        startLabel: t('mediaPlayerPage.startOver'),
    };
    useEffect(() => {
        if (!phoneNativeWanted) return undefined;
        let cancelled = false;
        const off = onNativePhoneDetailsAction((id) => {
            if (id === 'sheet:resume:resume') handlersRef.current.onResume();
            else if (id === 'sheet:resume:start') handlersRef.current.onStartOver();
            else if (id === 'sheet:close') handlersRef.current.onClose();
        });
        void nativePhoneDetailsSheet(specRef.current).then((ok) => {
            if (!cancelled) setPhoneSheet(ok ? 'native' : 'web');
        });
        return () => {
            cancelled = true;
            off();
            void nativePhoneDetailsDismissSheet();
        };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [phoneNativeWanted]);

    return (
        <div
            className={`smp-resume${tvShell ? ' is-tv' : ''}${native || phoneSheet !== 'web' ? ' invisible' : ''}`}
            // Without these the hidden copy would count as an open web dialog and hide the native title page.
            role={phoneSheet === 'web' ? 'dialog' : undefined}
            aria-modal={phoneSheet === 'web' ? 'true' : undefined}
            aria-labelledby="player-resume-title"
            data-tv-resume-dialog={phoneSheet === 'web' ? '1' : undefined}
        >
            <div className="smp-resume-scrim" aria-hidden />
            <div className="smp-resume-card player-resume-dialog-enter">
                {artUrl && !artFailed ? (
                    <img
                        className="smp-resume-art"
                        src={artUrl}
                        alt=""
                        aria-hidden
                        onError={() => setArtFailed(true)}
                    />
                ) : null}
                <div className="smp-resume-fade" aria-hidden />
                <div className="smp-resume-body">
                    <p className="smp-resume-eyebrow">{t('mediaPlayerPage.resumeTitle')}</p>
                    {showLogo ? (
                        <img
                            className="smp-resume-logo"
                            src={logoUrl || ''}
                            alt={heading || ''}
                            onError={() => setLogoFailed(true)}
                        />
                    ) : null}
                    <h2 id="player-resume-title" className={showLogo ? 'sr-only' : 'smp-resume-title'}>
                        {heading}
                    </h2>
                    {episodeLine ? <p className="smp-resume-episode">{episodeLine}</p> : null}
                    {episodeTitleLine ? <p className="smp-resume-episode-title">{episodeTitleLine}</p> : null}
                    {metaBits.length ? <p className="smp-resume-meta">{metaBits.join(' · ')}</p> : null}
                    {summary ? <p className="smp-resume-summary">{summary}</p> : null}

                    {durationMs > 0 ? (
                        <div className="smp-resume-progress">
                            <div className="smp-resume-bar">
                                <span style={{ width: `${progress}%` }} />
                            </div>
                            <div className="smp-resume-times">
                                <span>{t('mediaPlayerPage.resumeFrom', { time: formatClock(offsetMs) })}</span>
                                {timeLeftMs > 0 ? (
                                    <span>{formatPlayerDuration(timeLeftMs)} {t('mediaPlayerPage.remaining')}{endsAt ? ` · Ends ${endsAt}` : ''}</span>
                                ) : null}
                            </div>
                        </div>
                    ) : (
                        <p className="smp-resume-episode">{t('mediaPlayerPage.resumeFrom', { time: formatClock(offsetMs) })}</p>
                    )}

                    {/* One remote row: Left / Right move between the three. */}
                    <div className="smp-resume-actions" data-tv-rail="1" data-tv-row="1">
                        <button
                            type="button"
                            data-tv-item="1"
                            data-tv-action="1"
                            data-tv-resume-primary="1"
                            onClick={onResume}
                            className="smp-resume-btn is-primary"
                        >
                            <Play className="h-5 w-5 shrink-0 fill-current" />
                            {t('mediaPlayerPage.resume')}
                        </button>
                        <button
                            type="button"
                            data-tv-item="1"
                            data-tv-action="1"
                            onClick={onStartOver}
                            className="smp-resume-btn"
                        >
                            <RotateCcw className="h-[18px] w-[18px] shrink-0" />
                            {t('mediaPlayerPage.startOver')}
                        </button>
                        <button
                            type="button"
                            data-tv-item="1"
                            data-tv-action="1"
                            onClick={onClose}
                            className="smp-resume-btn is-icon"
                            aria-label={t('common.close')}
                            title={t('common.close')}
                        >
                            <X className="h-5 w-5 shrink-0" />
                        </button>
                    </div>
                </div>
            </div>
        </div>
    );
};
