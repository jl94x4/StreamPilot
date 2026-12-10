import React, { useEffect, useState } from 'react';
import { Pause, Play, SkipForward } from 'lucide-react';
import { useDiscoverI18n } from './host';
import { PLAYER_SCROLL_ID } from './paths';
import { MUSIC_NOW_PLAYING_EVENT, plexImageUrl, type MusicNowPlayingDetail } from './playerUtils';
import { setNativePlayerPaused, showNativePlayer, skipNativePlayerNext } from '../plex-client/nativePlayer';

type Props = {
    active?: boolean;
};

export const MediaPlayerNowPlayingChip: React.FC<Props> = ({ active = true }) => {
    const { t } = useDiscoverI18n();
    const [nowPlaying, setNowPlaying] = useState<MusicNowPlayingDetail>(null);
    const [localMs, setLocalMs] = useState(0);

    useEffect(() => {
        const onNowPlaying = (event: Event) => {
            const detail = (event as CustomEvent<MusicNowPlayingDetail>).detail || null;
            setNowPlaying(detail && detail.minimized ? detail : null);
            setLocalMs(detail?.positionMs || 0);
        };
        window.addEventListener(MUSIC_NOW_PLAYING_EVENT, onNowPlaying);
        return () => window.removeEventListener(MUSIC_NOW_PLAYING_EVENT, onNowPlaying);
    }, []);


    const rootRef = React.useRef<HTMLDivElement | null>(null);
    useEffect(() => {
        if (!nowPlaying) return undefined;
        // Title pages: the widget belongs to the top of the page and scrolls away with it (fixed, it sat over
        // the cast and extras as the page moved under it). Other pages keep it pinned.
        let frame = 0;
        let last = 0;
        const place = () => {
            frame = 0;
            const el = rootRef.current;
            if (!el) return;
            const details = document.querySelector<HTMLElement>('[data-tv-details="1"]');
            const page = document.getElementById(PLAYER_SCROLL_ID);
            let dy = 0;
            if (details && page) {
                // Rects are in zoomed pixels; the transform is in the element's own (unzoomed) pixels.
                const zoom = Number.parseFloat(getComputedStyle(document.documentElement).zoom || '1') || 1;
                dy = Math.min(0, details.getBoundingClientRect().top / zoom);
            }
            dy = Math.round(dy);
            if (dy === last) return;
            last = dy;
            el.style.transform = dy ? `translateY(${dy}px)` : '';
            window.dispatchEvent(new CustomEvent('smp-np-moved'));
        };
        const queue = () => {
            if (!frame) frame = window.requestAnimationFrame(place);
        };
        document.addEventListener('scroll', queue, true);
        window.addEventListener('popstate', queue);
        const timer = window.setInterval(queue, 1000);
        queue();
        return () => {
            document.removeEventListener('scroll', queue, true);
            window.removeEventListener('popstate', queue);
            window.clearInterval(timer);
            if (frame) window.cancelAnimationFrame(frame);
        };
    }, [Boolean(nowPlaying)]);

    const playingNow = Boolean(nowPlaying);
    const pausedRef = React.useRef(false);
    pausedRef.current = Boolean(nowPlaying?.paused);
    useEffect(() => {
        if (!playingNow) return undefined;
        // The remote's own media keys steer the music from any page.
        const onKey = (event: KeyboardEvent) => {
            if (event.key === 'MediaPlayPause') {
                event.preventDefault();
                void setNativePlayerPaused(!pausedRef.current);
            } else if (event.key === 'MediaTrackNext') {
                event.preventDefault();
                void skipNativePlayerNext();
            }
        };
        window.addEventListener('keydown', onKey);
        return () => window.removeEventListener('keydown', onKey);
    }, [playingNow]);

    if (!active || !nowPlaying) return null;

    const item = nowPlaying.item;
    const title = item.title || t('mediaPlayerPage.nowPlaying');
    const artist = String(item.showTitle || item.seasonTitle || '').trim();
    const art = item.thumb ? plexImageUrl(item.thumb, 160, 160, { quality: 70 }) : '';
    const duration = Math.max(0, nowPlaying.durationMs || 0);
    const progress = duration > 0 ? Math.min(100, (localMs / duration) * 100) : 0;
    const paused = nowPlaying.paused;

    return (
        <div
            className="player-home-now-playing"
            ref={rootRef}
            data-np-root="1"
            data-np-paused={paused ? '1' : '0'}
            data-np-pos={Math.round(nowPlaying.positionMs || 0)}
            data-np-dur={Math.round(duration)}
            data-np-art={art}
            data-np-title={title}
            data-np-artist={artist}
        >
            <button
                type="button"
                data-tv-item="1"
                data-tv-now-playing="1"
                data-np="open"
                className="player-home-now-playing-card"
                onClick={() => void showNativePlayer()}
                aria-label={`${t('mediaPlayerPage.nowPlaying')}: ${title}`}
            >
                <span className="player-home-now-playing-art" aria-hidden="true">
                    {art ? <img src={art} alt="" /> : <span className="player-home-now-playing-art-empty" />}
                </span>
                <span className="player-home-now-playing-copy">
                    <span className="player-home-now-playing-title">{title}</span>
                    {artist ? <span className="player-home-now-playing-artist">{artist}</span> : null}
                </span>
                <span className="player-home-now-playing-progress" aria-hidden="true">
                    <span style={{ width: `${progress}%` }} />
                </span>
            </button>
            <button
                type="button"
                data-tv-item="1"
                data-np="pause"
                className="player-home-now-playing-btn"
                aria-label={paused ? t('mediaPlayerPage.play') : t('mediaPlayerPage.pause')}
                onClick={() => void setNativePlayerPaused(!paused)}
            >
                {paused
                    ? <Play className="h-5 w-5 fill-current" />
                    : <Pause className="h-5 w-5 fill-current" />}
            </button>
            <button
                type="button"
                data-tv-item="1"
                data-np="next"
                className="player-home-now-playing-btn"
                aria-label={t('mediaPlayerPage.skipTrack')}
                onClick={() => void skipNativePlayerNext()}
            >
                <SkipForward className="h-5 w-5 fill-current" />
            </button>
        </div>
    );
};
