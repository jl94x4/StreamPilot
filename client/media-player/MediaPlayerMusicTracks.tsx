import React, { useState } from 'react';
import { Heart } from 'lucide-react';
import { useDiscoverI18n } from './host';
import { formatPlayerDuration } from './playerUtils';
import { setMediaPlayerRating } from './api';
import type { PlayerItem } from './types';
import { TvButton } from '../shared/TvButton';

type Props = {
    tracks: PlayerItem[];
    activeKey?: string | null;
    onPlayTrack: (item: PlayerItem) => void;
    /** Heading over the list (default "Tracks"). */
    title?: string;
    /** Rank the rows 1..n and show each track's album (an artist's Popular list). */
    ranked?: boolean;
    rowId?: string;
};

/** Plex's "loved" rating: 10 (five stars). */
const LOVED = 10;

export const MediaPlayerMusicTracks: React.FC<Props> = ({ tracks, activeKey, onPlayTrack, title, ranked = false, rowId = 'music-tracks' }) => {
    const { t } = useDiscoverI18n();
    // Hearts toggled here, ahead of the server answering.
    const [loved, setLoved] = useState<Record<string, boolean>>({});
    if (!tracks.length) return null;

    // Multi-disc albums get "Disc 1", "Disc 2" headings (a track's parentIndex is its disc).
    const discs = new Set(tracks.map((row) => Number(row.parentIndex) || 1));
    const showDiscs = !ranked && discs.size > 1;

    const isLoved = (row: PlayerItem) => {
        const key = String(row.ratingKey || '');
        if (key in loved) return loved[key];
        return Number(row.userRating || 0) >= LOVED;
    };
    const toggleLove = (row: PlayerItem) => {
        const key = String(row.ratingKey || '');
        if (!key) return;
        const next = !isLoved(row);
        setLoved((prev) => ({ ...prev, [key]: next }));
        void setMediaPlayerRating(key, next ? LOVED : 0, row.serverId).catch(() => {
            setLoved((prev) => ({ ...prev, [key]: !next }));
        });
    };

    let lastDisc = -1;
    return (
        <section className="player-music-tracks mt-6" data-tv-row="1" data-tv-row-id={rowId}>
            <h3 className="mb-3 text-xs font-black uppercase tracking-[0.2em] text-muted">
                {title || t('mediaPlayerPage.tracks')}
            </h3>
            <div className="player-music-track-list flex flex-col" data-tv-list="1">
                {tracks.map((row, index) => {
                    const active = String(row.ratingKey) === String(activeKey || '');
                    const number = ranked ? index + 1 : row.index || index + 1;
                    const disc = Number(row.parentIndex) || 1;
                    const discHeading = showDiscs && disc !== lastDisc
                        ? <p className="player-music-disc-heading">{t('mediaPlayerPage.discNumber', { number: disc })}</p>
                        : null;
                    lastDisc = disc;
                    const plays = Number(row.viewCount || 0);
                    const heart = isLoved(row);
                    return (
                        <React.Fragment key={row.ratingKey || `${row.title}-${index}`}>
                            {discHeading}
                            <div className="player-music-track-row flex items-stretch gap-2">
                                <TvButton
                                    type="button"
                                    data-tv-item="1"
                                    data-tv-key={row.ratingKey}
                                    data-tv-music-track="1"
                                    onClick={() => onPlayTrack(row)}
                                    className={`player-music-track flex min-w-0 flex-1 items-center gap-3 rounded-xl px-3 py-2.5 text-left outline-none ${
                                        active ? 'bg-white/10 text-white' : 'text-white/90 hover:bg-white/[0.06]'
                                    }`}
                                >
                                    <span className="player-music-track-num w-8 shrink-0 text-right text-sm font-bold tabular-nums text-white/45">
                                        {number}
                                    </span>
                                    {ranked && row.seasonTitle ? (
                                        <span className="flex min-w-0 flex-1 flex-col">
                                            <span className="player-music-track-title truncate text-[0.98rem] font-semibold">{row.title}</span>
                                            <span className="player-music-track-sub truncate text-xs font-semibold text-white/50">{row.seasonTitle}</span>
                                        </span>
                                    ) : (
                                        <span className="player-music-track-title min-w-0 flex-1 truncate text-[0.98rem] font-semibold">
                                            {row.title}
                                        </span>
                                    )}
                                    {plays > 0 ? (
                                        <span className="player-music-track-plays shrink-0 text-xs font-semibold tabular-nums text-white/45">
                                            {t(plays === 1 ? 'mediaPlayerPage.playCount' : 'mediaPlayerPage.playCount_plural', { count: plays })}
                                        </span>
                                    ) : null}
                                    <span className="player-music-track-time shrink-0 text-sm font-semibold tabular-nums text-white/45">
                                        {formatPlayerDuration(row.durationMs) || ''}
                                    </span>
                                </TvButton>
                                <TvButton
                                    type="button"
                                    data-tv-item="1"
                                    data-tv-list-skip="1"
                                    data-tv-key={`love:${row.ratingKey}`}
                                    aria-pressed={heart}
                                    aria-label={heart ? t('mediaPlayerPage.unlove') : t('mediaPlayerPage.love')}
                                    onClick={() => toggleLove(row)}
                                    className={`player-music-love flex shrink-0 items-center justify-center rounded-xl outline-none ${heart ? 'is-loved' : ''}`}
                                >
                                    <Heart className={`h-5 w-5 ${heart ? 'fill-current' : ''}`} />
                                </TvButton>
                            </div>
                        </React.Fragment>
                    );
                })}
            </div>
        </section>
    );
};
