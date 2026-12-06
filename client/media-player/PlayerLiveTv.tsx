import React, { forwardRef, useCallback, useEffect, useImperativeHandle, useMemo, useRef, useState } from 'react';
import { Play, Radio, X } from 'lucide-react';
import { useDiscoverI18n } from './host';
import { fetchLiveTvBackdrop, fetchLiveTvGuide, fetchLiveTvOnNow, fetchLiveTvSources } from './api';
import { plexImageUrl } from './playerUtils';
import { isLivePosterArtUrl } from '../../lib/media-player/liveTv.js';
import { isLanHttpImage, loadLanImage } from './lanImage';
import { PlayerTvStatusPanel } from './PlayerTvStatusPanel';
import { useNativeFailPanel } from './useNativeFailPanel';
import { isPhoneUi } from '../plex-client/config';
import { isNativePhoneHomeSupported, phoneHomeTop } from '../plex-client/nativePhoneHome';
import { isNativeHomeSupported, nativeLiveTvArt, nativeLiveTvFocus, nativeLiveTvHide, nativeLiveTvSet, nativePageHide, nativePageSet, onNativeHomeEvent } from '../plex-client/nativeHome';
import { useNativeDialog } from '../plex-client/useNativeDialog';
import { loadKotlinLiveTvPage } from '../plex-client/nativePlexClient';
import { usePlayerSettings } from './usePlayerSettings';
import type { PlayerItem, PlayerPlayOptions } from './types';
import { PLAYER_SCROLL_ID } from './paths';

type GuideRow = {
    channel: {
        id: string;
        number: string;
        title: string;
        callSign: string;
        thumb?: string | null;
        dvrId: string;
        serverId: string;
    };
    airings: PlayerItem[];
};

const clock = (unix: number) => {
    const date = new Date(unix * 1000);
    return `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`;
};

const pct = (value: number, start: number, end: number) => (
    Math.max(0, Math.min(100, ((value - start) / Math.max(1, end - start)) * 100))
);

const onAir = (airing: PlayerItem, nowSec: number) => (
    Number(airing.liveStartsAt || 0) <= nowSec && Number(airing.liveEndsAt || 0) > nowSec
);

/**
 * "1 British TV" on channel 1 reads as "British TV": the number is shown on its own. Plex's
 * channelTitle is "<number> <callSign>" and Tunarr's call sign starts with the number too,
 * so it can be there twice ("1 1 British TV").
 */
const channelName = (title?: string | null, number?: string | null) => {
    let name = String(title || '').trim();
    const num = String(number || '').trim();
    while (num && name.startsWith(`${num} `) && name.length > num.length + 1) {
        name = name.slice(num.length + 1).trim();
    }
    return name;
};

const LiveImg: React.FC<{
    src?: string | null;
    className?: string;
    fallback?: React.ReactNode;
    lazy?: boolean;
}> = ({ src, className, fallback = null, lazy = false }) => {
    const raw = String(src || '');
    const lan = isLanHttpImage(raw);
    const [resolved, setResolved] = useState(() => (lan ? '' : raw));
    const [failed, setFailed] = useState(false);
    useEffect(() => {
        setFailed(false);
        if (!lan) {
            setResolved(raw);
            return undefined;
        }
        let live = true;
        setResolved('');
        loadLanImage(raw).then((url) => { if (live) setResolved(url); }, () => { if (live) setFailed(true); });
        return () => { live = false; };
    }, [raw, lan]);
    if (!raw || failed) return <>{fallback}</>;
    if (!resolved) return null;
    return (
        <img
            className={className}
            src={resolved}
            alt=""
            aria-hidden
            loading={lazy ? 'lazy' : undefined}
            decoding="async"
            onError={() => setFailed(true)}
        />
    );
};

/**
 * Guide Up / Down: the cell in the neighbouring channel that is on at the same moment as the
 * focused one (its visible start), like a TV guide. Plain spatial nav picked the nearest box,
 * often a programme that had already ended at the left edge.
 */
const cellAt = (airings: PlayerItem[], at: number) => {
    const index = airings.findIndex((airing) => (
        Number(airing.liveStartsAt || 0) <= at && Number(airing.liveEndsAt || 0) > at
    ));
    if (index >= 0) return index;
    const after = airings.findIndex((airing) => Number(airing.liveStartsAt || 0) >= at);
    return after >= 0 ? after : Math.max(0, airings.length - 1);
};

const airingTitle = (airing: PlayerItem) => (
    airing.showTitle && airing.episodeTitle ? airing.showTitle : (airing.episodeTitle || airing.title)
);

type HeroHandle = { show: (airing: PlayerItem | null) => void };

/** "gb/15" reads as "15"; "TV-PG" stays. */
const ratingLabel = (value?: string | null) => String(value || '').replace(/^[a-z]{2}\//i, '').trim();

const resolutionLabel = (value?: string | null) => {
    const n = Number(String(value || '').replace(/\D/g, ''));
    if (!n) return '';
    if (n >= 2000) return '4K';
    if (n >= 1000) return '1080p';
    if (n >= 700) return '720p';
    return 'SD';
};

const lengthLabel = (seconds: number) => {
    if (!seconds || seconds < 60) return '';
    const minutes = Math.round(seconds / 60);
    const h = Math.floor(minutes / 60);
    const m = minutes % 60;
    return h ? `${h}h${m ? ` ${m}m` : ''}` : `${m}m`;
};

const decodeUrl = (url: string) => {
    try {
        return decodeURIComponent(url);
    } catch {
        return url;
    }
};

/** Real wide art, not the poster stamped into `art` (XMLTV / Tunarr do that), even through the image resizer. */
const hasWideLiveArt = (item: PlayerItem | null) => {
    const art = String(item?.art || '').trim();
    if (!art) return false;
    const thumb = String(item?.thumb || '').trim();
    return !isLivePosterArtUrl(art, thumb) && !isLivePosterArtUrl(decodeUrl(art), decodeUrl(thumb));
};

/** Title → wide backdrop (null: none found). Shared across visits to Live TV. */
const heroBackdrops = new Map<string, string | null>();
const backdropKey = (airing: PlayerItem) => {
    const isShow = Boolean(airing.showTitle || airing.episodeTitle);
    const title = String((isShow ? airing.showTitle : '') || airing.title || '').trim();
    return `${isShow ? 'tv' : 'movie'}:${title.toLowerCase()}`;
};
/** Wait for focus to settle before looking a title up, so flicking through the guide stays light. */
const HERO_BACKDROP_DELAY_MS = 400;
/** The text follows every press; the big art waits this long, so flicking never decodes a backdrop per step. */
const HERO_ART_SETTLE_MS = 180;

/**
 * The big panel at the top of Live TV: whatever is focused below (a poster or a guide cell).
 * It keeps its own state, so moving focus never re-renders the guide grid or poster rows.
 */
const LiveHero = React.memo(forwardRef<HeroHandle, { initial: PlayerItem | null; compact?: boolean }>(
    ({ initial, compact = false }, ref) => {
        const { t } = useDiscoverI18n();
        const [airing, setAiring] = useState<PlayerItem | null>(initial);
        const [nowSec, setNowSec] = useState(() => Math.floor(Date.now() / 1000));
        useImperativeHandle(ref, () => ({ show: (next) => { if (next) setAiring(next); } }), []);
        useEffect(() => { if (initial && !airing) setAiring(initial); }, [initial, airing]);
        const [artAiring, setArtAiring] = useState<PlayerItem | null>(initial);
        useEffect(() => {
            if (!artAiring) {
                setArtAiring(airing);
                return undefined;
            }
            const timer = window.setTimeout(() => setArtAiring(airing), HERO_ART_SETTLE_MS);
            return () => window.clearTimeout(timer);
            // eslint-disable-next-line react-hooks/exhaustive-deps
        }, [airing]);
        useEffect(() => {
            const id = window.setInterval(() => setNowSec(Math.floor(Date.now() / 1000)), 30_000);
            return () => window.clearInterval(id);
        }, []);
        // Guide titles often have only a poster: fetch the show's wide backdrop for behind it.
        const hasWideArt = hasWideLiveArt(artAiring);
        const isShow = Boolean(artAiring?.showTitle || artAiring?.episodeTitle);
        const lookupTitle = artAiring ? String((isShow ? artAiring.showTitle : '') || artAiring.title || '').trim() : '';
        const lookupKey = `${isShow ? 'tv' : 'movie'}:${lookupTitle.toLowerCase()}`;
        const [backdrop, setBackdrop] = useState<string | null>(null);
        useEffect(() => {
            if (hasWideArt || !lookupTitle) {
                setBackdrop(null);
                return undefined;
            }
            if (heroBackdrops.has(lookupKey)) {
                setBackdrop(heroBackdrops.get(lookupKey) || null);
                return undefined;
            }
            setBackdrop(null);
            let cancelled = false;
            const year = artAiring?.year;
            const timer = window.setTimeout(() => {
                void fetchLiveTvBackdrop(lookupTitle, isShow, year)
                    .then((res) => res?.url || null)
                    .catch(() => null)
                    .then((url) => {
                        heroBackdrops.set(lookupKey, url);
                        if (!cancelled) setBackdrop(url);
                    });
            }, HERO_BACKDROP_DELAY_MS);
            return () => {
                cancelled = true;
                window.clearTimeout(timer);
            };
            // eslint-disable-next-line react-hooks/exhaustive-deps
        }, [hasWideArt, lookupKey]);
        if (!airing) return <div className={`smp-live-hero is-empty${compact ? ' is-compact' : ''}`} aria-hidden />;
        const from = Number(airing.liveStartsAt || 0);
        const to = Number(airing.liveEndsAt || 0);
        const live = onAir(airing, nowSec);
        const left = live && to ? Math.max(1, Math.round((to - nowSec) / 60)) : 0;
        const channel = [airing.liveChannelNumber, channelName(airing.liveChannelTitle, airing.liveChannelNumber)]
            .filter(Boolean).join('  ·  ');
        const when = from ? `${clock(from)}${to ? ` – ${clock(to)}` : ''}` : '';
        const episodeLine = airing.showTitle && airing.episodeTitle
            ? [
                airing.parentIndex && airing.index ? `S${airing.parentIndex} · E${airing.index}` : '',
                airing.episodeTitle,
            ].filter(Boolean).join('  ·  ')
            : '';
        const pills = [
            ratingLabel(airing.contentRating),
            when,
            lengthLabel(to - from),
            ...(airing.genres || []).slice(0, 2),
            resolutionLabel(airing.liveResolution),
        ].filter(Boolean);
        const starring = (airing.cast || []).slice(0, 3).map((row) => row.name).filter(Boolean);
        return (
            <section className={`smp-live-hero${compact ? ' is-compact' : ''}`} aria-live="polite">
                {/* Wide art only: the show's backdrop (from the guide, the library or Plex Discover).
                    No backdrop yet, or none at all: the panel stays plain, never the poster. */}
                {hasWideArt || backdrop ? (
                    <LiveImg
                        key={hasWideArt ? artAiring?.art : backdrop}
                        src={hasWideArt ? artAiring?.art : backdrop}
                        className="smp-live-hero-art"
                    />
                ) : null}
                <div className="smp-live-hero-fade" aria-hidden />
                <div className="smp-live-hero-copy">
                    <p className="smp-live-hero-eyebrow">
                        {live ? <span className="smp-live-badge"><i aria-hidden />{t('mediaPlayerPage.liveTvLive')}</span> : null}
                        <span>{channel}</span>
                        {airing.liveIsNew ? <span className="smp-live-new">{t('mediaPlayerPage.liveTvNew')}</span> : null}
                    </p>
                    <h2 className="smp-live-hero-title">{airingTitle(airing)}</h2>
                    {episodeLine ? <p className="smp-live-hero-episode">{episodeLine}</p> : null}
                    {pills.length ? (
                        <div className="smp-live-hero-pills">
                            {pills.map((pill, index) => <span key={`${pill}-${index}`}>{pill}</span>)}
                        </div>
                    ) : null}
                    {airing.summary ? <p className="smp-live-hero-summary">{airing.summary}</p> : null}
                    {starring.length ? (
                        <p className="smp-live-hero-cast">
                            <b>{t('mediaPlayerPage.liveTvStarring')}</b> {starring.join(', ')}
                        </p>
                    ) : null}
                    {live ? (
                        <div className="smp-live-hero-progress">
                            <div className="smp-live-hero-bar" aria-hidden>
                                <span style={{ width: `${pct(nowSec, from, to)}%` }} />
                            </div>
                            <span>{t('mediaPlayerPage.liveTvMinLeft', { n: left })}</span>
                        </div>
                    ) : null}
                </div>
                <LiveImg src={airing.thumb} className="smp-live-hero-poster" />
            </section>
        );
    },
));
LiveHero.displayName = 'LiveHero';

/** A poster for one channel's airing (On now / Up next). */
const LivePoster: React.FC<{
    airing: PlayerItem;
    nowSec: number;
    upNext?: boolean;
    onFocusAiring: (airing: PlayerItem) => void;
    onSelect: (airing: PlayerItem) => void;
}> = ({ airing, nowSec, upNext = false, onFocusAiring, onSelect }) => {
    const { t } = useDiscoverI18n();
    const from = Number(airing.liveStartsAt || 0);
    const to = Number(airing.liveEndsAt || 0);
    const live = !upNext && onAir(airing, nowSec);
    const name = channelName(airing.liveChannelTitle, airing.liveChannelNumber);
    return (
        <button
            type="button"
            data-tv-item="1"
            data-tv-live-poster="1"
            className="smp-live-poster"
            onFocus={() => onFocusAiring(airing)}
            onClick={() => onSelect(airing)}
        >
            <span className="smp-live-poster-art">
                <LiveImg
                    src={airing.thumb}
                    lazy
                    fallback={<span className="smp-live-poster-blank"><Radio className="h-8 w-8" /><b>{airingTitle(airing)}</b></span>}
                />
                {airing.liveChannelNumber ? <span className="smp-live-poster-ch">{airing.liveChannelNumber}</span> : null}
                {live ? <span className="smp-live-badge is-corner"><i aria-hidden />{t('mediaPlayerPage.liveTvLive')}</span> : null}
                {live && to ? (
                    <span className="smp-live-poster-bar" aria-hidden><span style={{ width: `${pct(nowSec, from, to)}%` }} /></span>
                ) : null}
            </span>
            <span className="smp-live-poster-name">{name || airingTitle(airing)}</span>
            <span className="smp-live-poster-time">
                {live
                    ? t('mediaPlayerPage.liveTvMinLeft', { n: Math.max(1, Math.round((to - nowSec) / 60)) })
                    : (from ? t('mediaPlayerPage.liveTvStartsAt', { time: clock(from) }) : '')}
            </span>
        </button>
    );
};

/** The airing sheet on TV: the same card as the web one, drawn by the native dialog. */
const LiveSheetNative: React.FC<{
    sheet: PlayerItem;
    onAir: boolean;
    progress: number;
    onWatch: () => void;
    onClose: () => void;
}> = ({ sheet, onAir: live, progress, onWatch, onClose }) => {
    const { t } = useDiscoverI18n();
    const abs = (url: string) => (/^https?:\/\//.test(url) ? url : '');
    const channel = [sheet.liveChannelNumber, channelName(sheet.liveChannelTitle, sheet.liveChannelNumber)].filter(Boolean).join(' · ');
    const heading = sheet.showTitle && sheet.episodeTitle ? sheet.showTitle : (sheet.episodeTitle || sheet.title);
    const when = sheet.liveStartsAt
        ? `${clock(Number(sheet.liveStartsAt))}${sheet.liveEndsAt ? ` – ${clock(Number(sheet.liveEndsAt))}` : ''}`
        : '';
    useNativeDialog({
        eyebrow: `${channel}${live ? ` · ${t('mediaPlayerPage.liveTvOnAir')}` : ''}`,
        art: abs(plexImageUrl(sheet.art || '', 960, 540, { quality: 80 }) || sheet.art || ''),
        title: heading,
        subtitle: [sheet.showTitle && sheet.episodeTitle ? sheet.episodeTitle : '', when].filter(Boolean).join(' · '),
        summary: sheet.summary || '',
        ...(live ? { progress: { pct: progress, l: '', r: '' } } : {}),
        row: true,
        focus: 'watch',
        buttons: [
            { k: 'watch', l: t('mediaPlayerPage.liveTvWatch'), p: true },
            { k: 'back', l: t('common.close') },
        ],
    }, (key) => {
        if (key === 'watch') onWatch();
        else onClose();
    });
    return null;
};

/**
 * Live TV from the Plex server's DVR: a Guide grid (channels down the side, time across,
 * a now line) and an On Now row. Styled like the rest of the TV app.
 */
export const PlayerLiveTv: React.FC<{
    onBack: () => void;
    onPlay: (item: PlayerItem, opts?: PlayerPlayOptions) => void;
    onToast?: (message: string, type?: 'success' | 'error' | 'info') => void;
}> = ({ onBack, onPlay }) => {
    const { t } = useDiscoverI18n();
    const [tab, setTab] = useState<'guide' | 'onnow'>('guide');
    const [loading, setLoading] = useState(true);
    const [error, setError] = useState('');
    const [startsAt, setStartsAt] = useState(0);
    const [endsAt, setEndsAt] = useState(0);
    const [rows, setRows] = useState<GuideRow[]>([]);
    const [serverName, setServerName] = useState('');
    const [onNow, setOnNow] = useState<PlayerItem[]>([]);
    const [sheet, setSheet] = useState<PlayerItem | null>(null);
    const [nowSec, setNowSec] = useState(() => Math.floor(Date.now() / 1000));
    const watchRef = useRef<HTMLButtonElement>(null);
    const heroRef = useRef<HeroHandle>(null);
    const showInHero = useCallback((airing: PlayerItem) => heroRef.current?.show(airing), []);
    const isTvShell = typeof document !== 'undefined' && (
        document.documentElement?.dataset?.tv === '1'
        || window.__PLEX_CLIENT__?.isTv === true
    );

    const load = useCallback(async () => {
        setLoading(true);
        setError('');
        try {
            const sources = await fetchLiveTvSources();
            if (!sources.available) {
                setRows([]);
                setOnNow([]);
                setError(t('mediaPlayerPage.liveTvEmpty'));
                return;
            }
            const [guide, now] = await Promise.all([
                fetchLiveTvGuide({ hours: 4 }),
                fetchLiveTvOnNow(),
            ]);
            setStartsAt(guide.startsAt);
            setEndsAt(guide.endsAt);
            setRows((guide.guides || []).flatMap((group) => group.rows || []));
            setServerName(String(guide.guides?.[0]?.source?.serverName || ''));
            setOnNow(now.items || []);
        } catch (err: any) {
            setError(err?.message || t('mediaPlayerPage.liveTvError'));
        } finally {
            setLoading(false);
        }
    }, [t]);

    useEffect(() => { void load(); }, [load]);

    // The now line and "on now" tint follow the clock.
    useEffect(() => {
        const id = window.setInterval(() => setNowSec(Math.floor(Date.now() / 1000)), 30_000);
        return () => window.clearInterval(id);
    }, []);

    useEffect(() => {
        if (!sheet) return undefined;
        const id = window.setTimeout(() => watchRef.current?.focus(), 60);
        return () => window.clearTimeout(id);
    }, [sheet]);

    const ticks = useMemo(() => {
        if (!startsAt || !endsAt) return [];
        const out: number[] = [];
        for (let tick = Math.ceil(startsAt / 1800) * 1800; tick < endsAt; tick += 1800) out.push(tick);
        return out;
    }, [startsAt, endsAt]);

    /** Each channel's current and next airing, from the guide (the On Now feed as fallback). */
    const withChannel = (airing: PlayerItem, row: GuideRow): PlayerItem => ({
        ...airing,
        liveChannelId: airing.liveChannelId || row.channel.id,
        liveChannelNumber: airing.liveChannelNumber || row.channel.number,
        liveChannelTitle: airing.liveChannelTitle || row.channel.title,
        liveDvrId: airing.liveDvrId || row.channel.dvrId,
        serverId: airing.serverId || row.channel.serverId,
    });
    const minute = Math.floor(nowSec / 60);
    const nowRow = useMemo(() => {
        const at = minute * 60;
        const fromGuide = rows
            .map((row) => {
                const airing = row.airings.find((entry) => onAir(entry, at));
                return airing ? withChannel(airing, row) : null;
            })
            .filter(Boolean) as PlayerItem[];
        return fromGuide.length ? fromGuide : onNow;
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [rows, onNow, minute]);
    const nextRow = useMemo(() => {
        const at = minute * 60;
        return rows
            .map((row) => {
                const airing = row.airings.find((entry) => Number(entry.liveStartsAt || 0) > at);
                return airing ? withChannel(airing, row) : null;
            })
            .filter(Boolean) as PlayerItem[];
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [rows, minute]);
    const heroSeed = nowRow[0] || nextRow[0] || null;

    const nowPct = startsAt && endsAt && nowSec >= startsAt && nowSec < endsAt ? pct(nowSec, startsAt, endsAt) : null;

    // On phones the guide scrolls sideways: start with "now" just right of the channel column.
    const guideRef = useRef<HTMLDivElement>(null);
    const scrolledToNow = useRef(false);
    useEffect(() => {
        const el = guideRef.current;
        if (!el || scrolledToNow.current || !rows.length || tab !== 'guide') return;
        const line = el.querySelector<HTMLElement>('.smp-live-nowline');
        const corner = el.querySelector<HTMLElement>('.smp-live-ruler-corner');
        if (!line || !corner || el.scrollWidth <= el.clientWidth + 4) return;
        scrolledToNow.current = true;
        el.scrollLeft = Math.max(0, line.offsetLeft - corner.offsetWidth - 16);
    }, [rows.length, tab, nowPct]);

    // TV guide: the page stays put (details panel and time ruler pinned) and only the channel rows scroll,
    // keeping the selected row about the middle of the rows that show. Moving down used to scroll the whole
    // page, so the details panel ran off the top.
    const rowsRef = useRef<HTMLDivElement>(null);
    useEffect(() => {
        const rowsEl = rowsRef.current;
        if (!rowsEl || !isTvShell || tab !== 'guide') return;
        const centre = (target: HTMLElement | null) => {
            const row = target?.closest<HTMLElement>('.smp-live-row');
            if (!row || row.parentElement !== rowsEl) return;
            const next = row.offsetTop - (rowsEl.clientHeight - row.offsetHeight) / 2;
            rowsEl.scrollTop = Math.max(0, Math.min(rowsEl.scrollHeight - rowsEl.clientHeight, next));
            const page = document.getElementById(PLAYER_SCROLL_ID);
            if (page && page.scrollTop !== 0) page.scrollTop = 0;
        };
        const onFocusIn = (event: FocusEvent) => {
            const target = event.target as HTMLElement | null;
            centre(target);
            // The remote's own scrolling runs after focus: settle once more on the next frame.
            window.requestAnimationFrame(() => centre(target));
        };
        rowsEl.addEventListener('focusin', onFocusIn);
        return () => rowsEl.removeEventListener('focusin', onFocusIn);
    }, [isTvShell, tab, rows.length]);

    const openAiring = (airing: PlayerItem, row?: GuideRow) => setSheet({
        ...airing,
        liveChannelId: airing.liveChannelId || row?.channel.id,
        liveChannelNumber: airing.liveChannelNumber || row?.channel.number,
        liveChannelTitle: airing.liveChannelTitle || row?.channel.title,
        liveDvrId: airing.liveDvrId || row?.channel.dvrId,
        serverId: airing.serverId || row?.channel.serverId,
    });

    const watch = (item: PlayerItem) => {
        const row = rows.find((entry) => (
            entry.channel.id === item.liveChannelId
            || entry.channel.number === item.liveChannelNumber
            || entry.channel.dvrId === item.liveDvrId
        ));
        setSheet(null);
        onPlay({
            ...item,
            liveChannelId: item.liveChannelId || row?.channel.id,
            liveChannelNumber: item.liveChannelNumber || row?.channel.number,
            liveChannelTitle: item.liveChannelTitle || row?.channel.title,
            liveDvrId: item.liveDvrId || row?.channel.dvrId,
            serverId: item.serverId || row?.channel.serverId,
            type: 'liveAiring',
            canPlay: true,
        });
    };

    const placeholder = (row: GuideRow): PlayerItem => ({
        ratingKey: `empty-${row.channel.id}`,
        title: row.channel.title || t('mediaPlayerPage.liveTvNoAiring'),
        type: 'liveAiring',
        liveStartsAt: startsAt,
        liveEndsAt: endsAt,
        liveChannelId: row.channel.id,
        liveChannelNumber: row.channel.number,
        liveChannelTitle: row.channel.title,
        liveDvrId: row.channel.dvrId,
        serverId: row.channel.serverId,
        canPlay: true,
    } as PlayerItem);

    const guideRows = rows.slice(0, 120);
    const cellsByRow = guideRows.map((row) => (row.airings.length ? row.airings : [placeholder(row)]));

    // Phone (beta setting "Native phone screens"): the guide and On Now are drawn by the shared native page container; the web copy
    // below stays for layout and for the airing sheet (the native page steps aside while the sheet is open).
    const [settings] = usePlayerSettings();
    const phonePage = !isTvShell && isPhoneUi() && settings.nativePhoneUi && isNativePhoneHomeSupported();
    const [nativeShown, setNativeShown] = useState(false);
    const airings = useMemo(() => {
        const list: PlayerItem[] = [];
        const add = (airing: PlayerItem) => { list.push(airing); return list.length - 1; };
        const range = (airing: PlayerItem) => `${clock(Number(airing.liveStartsAt || startsAt))}${airing.liveEndsAt ? ` – ${clock(Number(airing.liveEndsAt))}` : ''}`;
        const poster = (airing: PlayerItem, upNext: boolean) => {
            const from = Number(airing.liveStartsAt || 0);
            const to = Number(airing.liveEndsAt || 0);
            const live = !upNext && onAir(airing, nowSec);
            return {
                k: add(airing),
                title: channelName(airing.liveChannelTitle, airing.liveChannelNumber) || airingTitle(airing),
                sub: live && to ? t('mediaPlayerPage.liveTvMinLeft', { n: Math.max(1, Math.round((to - nowSec) / 60)) }) : (from ? t('mediaPlayerPage.liveTvStartsAt', { time: clock(from) }) : ''),
                img: plexImageUrl(airing.thumb || '', 240, 360) || airing.thumb || '',
                ...(live && to ? { progress: pct(nowSec, from, to) / 100 } : {}),
            };
        };
        return {
            list,
            data: {
                rows: guideRows.map((row, index) => ({
                    num: row.channel.number,
                    name: channelName(row.channel.title, row.channel.number) || row.channel.callSign,
                    logo: row.channel.thumb ? (plexImageUrl(row.channel.thumb, 120, 120) || row.channel.thumb) : '',
                    cells: cellsByRow[index].filter((airing) => Number(airing.liveEndsAt || 0) > nowSec).slice(0, 10).map((airing) => ({
                        k: add(withChannel(airing, row)),
                        title: airingTitle(airing),
                        time: onAir(airing, nowSec) ? `${t('mediaPlayerPage.liveTvLive')} · ${range(airing)}` : range(airing),
                        live: onAir(airing, nowSec),
                    })),
                })),
                now: nowRow.map((airing) => poster(airing, false)),
                next: nextRow.map((airing) => poster(airing, true)),
            },
        };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [guideRows, cellsByRow, nowRow, nextRow, minute, startsAt, t]);
    useEffect(() => {
        if (!phonePage) return undefined;
        if (sheet) {
            void nativePageHide();
            setNativeShown(false);
            return undefined;
        }
        let cancelled = false;
        const strings: Record<string, string> = {
            liveTv: t('mediaPlayerPage.liveTv'), guide: t('mediaPlayerPage.liveTvGuide'), onNow: t('mediaPlayerPage.liveTvOnNow'), onAir: t('mediaPlayerPage.liveTvOnAir'),
            upNext: t('mediaPlayerPage.liveTvUpNext'), empty: t('mediaPlayerPage.liveTvEmpty'), onNowEmpty: t('mediaPlayerPage.liveTvOnNowEmpty'), loading: t('mediaPlayerPage.loading'),
        };
        const extras = {
            phone: true, vw: window.innerWidth / 2, tab, server: serverName,
            accent: getComputedStyle(document.documentElement).getPropertyValue('--color-plex').trim() || '247 198 0',
            ...(loading && !rows.length ? { state: 'loading' } : error && !rows.length ? { state: 'error', message: error } : {}),
        };
        void loadKotlinLiveTvPage({ data: airings.data, strings, extras }).then((json) => {
            if (cancelled || !json) return;
            nativePageSet(json, { touch: true, top: phoneHomeTop() });
            setNativeShown(true);
        });
        return () => { cancelled = true; };
    }, [phonePage, sheet, airings, tab, loading, error, rows.length, serverName, t]);
    useEffect(() => () => { void nativePageHide(); }, []);
    const nativeActions = useRef<(key: string) => void>(() => undefined);
    nativeActions.current = (key: string) => {
        if (key === 'lt-back') { onBack(); return; }
        const [kind, arg] = key.split('~');
        if (kind === 'tab') { setTab(arg === 'onnow' ? 'onnow' : 'guide'); return; }
        const airing = kind === 'air' ? airings.list[Number(arg)] : null;
        if (!airing) return;
        // An airing on now opens the sheet like the web page; Up next ones do too (the sheet's Watch tunes the channel).
        openAiring(airing);
    };
    useEffect(() => {
        if (!phonePage) return undefined;
        return onNativeHomeEvent('railOpen', (data) => {
            const k = String(data.key || '');
            if (k.startsWith('page~')) nativeActions.current(k.slice(5));
        });
    }, [phonePage]);

    // TV (native shell): the whole screen is NativeLiveTvView. This page keeps the data, the airing sheet and the actions.
    const tvNative = isTvShell && isNativeHomeSupported();
    const tvFailed = Boolean(error) && !rows.length && !loading;
    const tvNativeShown = tvNative && !tvFailed;
    const tvAirs = useMemo(() => {
        if (!tvNativeShown) return null;
        const list: PlayerItem[] = [];
        const json: Record<string, unknown>[] = [];
        const at = minute * 60;
        const add = (airing: PlayerItem) => {
            const starring = (airing.cast || []).slice(0, 3).map((row) => row.name).filter(Boolean);
            const from = Number(airing.liveStartsAt || 0);
            const to = Number(airing.liveEndsAt || 0);
            const isShow = Boolean(airing.showTitle || airing.episodeTitle);
            const wide = hasWideLiveArt(airing)
                ? (plexImageUrl(airing.art || '', 1280, 720) || airing.art || '')
                : (heroBackdrops.get(backdropKey(airing)) || '');
            list.push(airing);
            json.push({
                t: airingTitle(airing),
                ep: isShow ? [airing.parentIndex && airing.index ? `S${airing.parentIndex} · E${airing.index}` : '', airing.episodeTitle].filter(Boolean).join(' · ') : '',
                ch: [airing.liveChannelNumber, channelName(airing.liveChannelTitle, airing.liveChannelNumber)].filter(Boolean).join(' · '),
                sum: airing.summary || '',
                cast: starring.join(', '),
                art: wide,
                poster: plexImageUrl(airing.thumb || '', 320, 480) || airing.thumb || '',
                sub: channelName(airing.liveChannelTitle, airing.liveChannelNumber) || airingTitle(airing),
                name: airing.liveChannelNumber || '',
                pills: [
                    ratingLabel(airing.contentRating),
                    from ? `${clock(from)}${to ? ` – ${clock(to)}` : ''}` : '',
                    lengthLabel(to - from),
                    ...(airing.genres || []).slice(0, 2),
                    resolutionLabel(airing.liveResolution),
                ].filter(Boolean),
                isNew: Boolean(airing.liveIsNew),
                from,
                to,
                needArt: !wide,
            });
            return list.length - 1;
        };
        const now = nowRow.map(add);
        const next = nextRow.map(add);
        const guide = guideRows.map((row, index) => ({
            num: row.channel.number,
            name: channelName(row.channel.title, row.channel.number) || row.channel.callSign,
            logo: row.channel.thumb ? (plexImageUrl(row.channel.thumb, 120, 120) || row.channel.thumb) : '',
            cells: cellsByRow[index].slice(0, 14).map((airing) => {
                const full = withChannel(airing, row);
                const from = Number(airing.liveStartsAt || startsAt);
                const to = Number(airing.liveEndsAt || endsAt);
                return { a: add(full), from, to, time: `${clock(from)}${airing.liveEndsAt ? ` – ${clock(to)}` : ''}` };
            }),
        }));
        const strings = {
            title: t('mediaPlayerPage.liveTv'), guide: t('mediaPlayerPage.liveTvGuide'), onNow: t('mediaPlayerPage.liveTvOnNow'),
            live: t('mediaPlayerPage.liveTvLive'), now: t('mediaPlayerPage.liveTvNow'), onAir: t('mediaPlayerPage.liveTvOnAir'),
            upNext: t('mediaPlayerPage.liveTvUpNext'), minLeft: t('mediaPlayerPage.liveTvMinLeft', { n: '{n}' }),
            startsAt: t('mediaPlayerPage.liveTvStartsAt', { time: '{time}' }), starring: t('mediaPlayerPage.liveTvStarring'),
            isNew: t('mediaPlayerPage.liveTvNew'),
            empty: tab === 'onnow' ? t('mediaPlayerPage.liveTvOnNowEmpty') : t('mediaPlayerPage.liveTvEmpty'),
        };
        return {
            list,
            data: {
                tab, server: serverName, loading: loading && !rows.length, strings,
                accent: getComputedStyle(document.documentElement).getPropertyValue('--color-plex').trim() || '247 198 0',
                start: startsAt, end: endsAt, at,
                hero: now.length ? now[0] : (next.length ? next[0] : -1),
                airs: json, rows: guide, now, next,
            },
        };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [tvNativeShown, rows, nowRow, nextRow, minute, startsAt, endsAt, tab, serverName, loading, t]);
    const tvJson = useMemo(() => (tvAirs ? JSON.stringify(tvAirs.data) : ''), [tvAirs]);
    useEffect(() => {
        if (tvJson) nativeLiveTvSet(tvJson);
    }, [tvJson]);
    useEffect(() => {
        if (tvNative && !tvNativeShown) nativeLiveTvHide();
    }, [tvNative, tvNativeShown]);
    useEffect(() => () => { if (tvNative) nativeLiveTvHide(); }, [tvNative]);
    const [tvFocus, setTvFocus] = useState(-1);
    useEffect(() => {
        const focusIdx = tvFocus >= 0 ? tvFocus : Number((tvAirs?.data as { hero?: number } | undefined)?.hero ?? -1);
        const airing = tvAirs && focusIdx >= 0 ? tvAirs.list[focusIdx] : null;
        if (!airing || hasWideLiveArt(airing)) return undefined;
        const lookupTitle = String((airing.showTitle || airing.title || '')).trim();
        if (!lookupTitle) return undefined;
        const key = backdropKey(airing);
        if (heroBackdrops.has(key)) {
            const cached = heroBackdrops.get(key);
            if (cached) nativeLiveTvArt(focusIdx, cached);
            return undefined;
        }
        let cancelled = false;
        const timer = window.setTimeout(() => {
            void fetchLiveTvBackdrop(lookupTitle, Boolean(airing.showTitle || airing.episodeTitle), airing.year)
                .then((res) => res?.url || null)
                .catch(() => null)
                .then((url) => {
                    heroBackdrops.set(key, url);
                    if (!cancelled && url) nativeLiveTvArt(focusIdx, url);
                });
        }, HERO_BACKDROP_DELAY_MS);
        return () => { cancelled = true; window.clearTimeout(timer); };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [tvFocus, tvAirs]);
    // The web copy is hidden: when the remote lands on it (the sidebar's Right, a Back from the sheet) it goes to the native screen.
    useEffect(() => {
        if (!tvNativeShown || sheet) return undefined;
        const onFocusIn = (event: FocusEvent) => {
            if ((event.target as HTMLElement | null)?.closest?.('[data-tv-live]')) nativeLiveTvFocus();
        };
        document.addEventListener('focusin', onFocusIn);
        const id = window.setTimeout(nativeLiveTvFocus, 250);
        return () => { document.removeEventListener('focusin', onFocusIn); window.clearTimeout(id); };
    }, [tvNativeShown, sheet]);
    const tvActions = useRef<(key: string) => void>(() => undefined);
    tvActions.current = (key: string) => {
        const [kind, arg] = key.split(':');
        if (kind === 'lt-tab') { setTab(arg === 'onnow' ? 'onnow' : 'guide'); return; }
        const airing = tvAirs?.list[Number(arg)];
        if (!airing) return;
        if (kind === 'lt-focus') setTvFocus(Number(arg));
        else if (kind === 'lt-open') openAiring(airing);
        else if (kind === 'lt-watch') watch(airing);
    };
    useEffect(() => {
        if (!tvNative) return undefined;
        return onNativeHomeEvent('liveTvKey', (data) => tvActions.current(String(data.key || '')));
    }, [tvNative]);

    const failPanel = useNativeFailPanel({
        active: isTvShell && !loading && !rows.length,
        message: error || null,
        title: t('mediaPlayerPage.loadError'),
        retry: t('common.retry'),
        close: t('common.back'),
        onRetry: () => { void load(); },
        onBack,
    });
    void failPanel;

    const sheetOnAir = sheet ? onAir(sheet, nowSec) : false;
    const sheetProgress = sheet && sheetOnAir
        ? pct(nowSec, Number(sheet.liveStartsAt), Number(sheet.liveEndsAt))
        : 0;

    return (
        <div className={`smp-live${isTvShell && tab === 'guide' ? ' is-guide-tv' : ''}`} data-tv-live="1" style={(nativeShown && !sheet) || tvNativeShown ? { visibility: 'hidden' } : undefined}>
            <div data-tv-page-top="1" className="h-0 w-full" aria-hidden />
            <header className="smp-live-head">
                <div className="min-w-0">
                    <h1 className="smp-live-title">{t('mediaPlayerPage.liveTv')}</h1>
                    {serverName ? <p className="smp-live-sub">{serverName}</p> : null}
                </div>
                <div
                    className="smp-live-tabs"
                    data-tv-row="1"
                    data-tv-scroll-top="1"
                    role="tablist"
                    // Down lands on the first programme on now, not whatever sits under the tab.
                    data-tv-down-to={tab === 'onnow'
                        ? '[data-tv-row-id="livetv:onnow"] [data-tv-item="1"]'
                        : '.smp-live-rows .smp-live-cell.is-now'}
                >
                    <button
                        type="button"
                        role="tab"
                        aria-selected={tab === 'guide'}
                        data-tv-item="1"
                        className={tab === 'guide' ? 'is-on' : ''}
                        onClick={() => setTab('guide')}
                    >
                        {t('mediaPlayerPage.liveTvGuide')}
                    </button>
                    <button
                        type="button"
                        role="tab"
                        aria-selected={tab === 'onnow'}
                        data-tv-item="1"
                        className={tab === 'onnow' ? 'is-on' : ''}
                        onClick={() => setTab('onnow')}
                    >
                        {t('mediaPlayerPage.liveTvOnNow')}
                    </button>
                    {!isTvShell ? (
                        <button type="button" onClick={onBack}>{t('common.back')}</button>
                    ) : null}
                </div>
            </header>

            {error && !rows.length && !loading && isTvShell ? (
                <PlayerTvStatusPanel title={error} onRetry={() => { void load(); }} onBack={onBack} />
            ) : error && !rows.length && !loading ? (
                <div className="smp-live-empty">
                    <span className="smp-live-empty-icon"><Radio className="h-7 w-7" /></span>
                    <p>{error}</p>
                </div>
            ) : null}

            {!error || rows.length ? (
                <LiveHero key={tab} ref={heroRef} initial={heroSeed} compact={tab === 'guide'} />
            ) : null}

            {tab === 'onnow' ? (
                nowRow.length ? (
                    <>
                        <section className="smp-live-shelf">
                            <h3 className="smp-live-shelf-title">{t('mediaPlayerPage.liveTvOnAir')}</h3>
                            <div
                                className="smp-live-posters"
                                data-tv-row="1"
                                data-tv-rail="1"
                                data-tv-row-id="livetv:onnow"
                                data-tv-scroll-top="1"
                                data-tv-up-to=".smp-live-tabs button.is-on"
                            >
                                {nowRow.map((airing) => (
                                    <LivePoster
                                        key={`now:${airing.liveChannelId || airing.ratingKey}`}
                                        airing={airing}
                                        nowSec={nowSec}
                                        onFocusAiring={showInHero}
                                        onSelect={watch}
                                    />
                                ))}
                            </div>
                        </section>
                        {nextRow.length ? (
                            <section className="smp-live-shelf">
                                <h3 className="smp-live-shelf-title">{t('mediaPlayerPage.liveTvUpNext')}</h3>
                                <div className="smp-live-posters is-next" data-tv-row="1" data-tv-rail="1" data-tv-row-id="livetv:next">
                                    {nextRow.map((airing) => (
                                        <LivePoster
                                            key={`next:${airing.liveChannelId || airing.ratingKey}`}
                                            airing={airing}
                                            nowSec={nowSec}
                                            upNext
                                            onFocusAiring={showInHero}
                                            onSelect={(item) => openAiring(item)}
                                        />
                                    ))}
                                </div>
                            </section>
                        ) : null}
                    </>
                ) : (!loading && !error ? (
                    <div className="smp-live-empty"><p>{t('mediaPlayerPage.liveTvOnNowEmpty')}</p></div>
                ) : null)
            ) : (loading || rows.length) ? (
                <div
                    ref={guideRef}
                    className="smp-live-guide"
                    style={{ ['--live-hours' as string]: String(Math.max(1, (endsAt - startsAt) / 3600 || 4)) } as React.CSSProperties}
                >
                    <div className="smp-live-ruler" aria-hidden>
                        <div className="smp-live-ruler-corner">{nowPct != null ? t('mediaPlayerPage.liveTvNow') : ''}</div>
                        <div className="smp-live-ruler-track">
                            {ticks.map((tick) => (
                                <span key={tick} style={{ left: `${pct(tick, startsAt, endsAt)}%` }}>{clock(tick)}</span>
                            ))}
                        </div>
                    </div>
                    <div className="smp-live-rows" ref={rowsRef}>
                        {nowPct != null ? (
                            <div className="smp-live-nowline" style={{ ['--now' as string]: `${nowPct}` } as React.CSSProperties} aria-hidden />
                        ) : null}
                        {loading && !rows.length ? (
                            Array.from({ length: 5 }, (_, index) => (
                                <div key={index} className="smp-live-row is-skeleton" aria-hidden>
                                    <div className="smp-live-channel"><span className="smp-live-logo" /></div>
                                    <div className="smp-live-track"><span className="smp-live-cell" style={{ left: '0%', width: '62%' }} /></div>
                                </div>
                            ))
                        ) : guideRows.map((row, rowIndex) => {
                            const airings = cellsByRow[rowIndex];
                            return (
                                <div
                                    key={row.channel.id}
                                    className="smp-live-row"
                                    data-tv-row="1"
                                    data-tv-up-to={rowIndex === 0 ? '.smp-live-tabs button.is-on' : undefined}
                                >
                                    <div className="smp-live-channel">
                                        <span className="smp-live-logo">
                                            <LiveImg
                                                src={row.channel.thumb ? (plexImageUrl(row.channel.thumb, 120, 120) || row.channel.thumb) : ''}
                                                fallback={<Radio className="h-5 w-5" />}
                                            />
                                        </span>
                                        <span className="smp-live-channel-text">
                                            <span className="smp-live-channel-number">{row.channel.number}</span>
                                            <span className="smp-live-channel-name">{channelName(row.channel.title, row.channel.number) || row.channel.callSign}</span>
                                        </span>
                                    </div>
                                    <div className="smp-live-track">
                                        {airings.map((airing, cellIndex) => {
                                            const from = Math.max(startsAt, Number(airing.liveStartsAt || startsAt));
                                            const to = Math.min(endsAt, Number(airing.liveEndsAt || endsAt));
                                            const live = onAir(airing, nowSec);
                                            const progress = live ? pct(nowSec, Number(airing.liveStartsAt), Number(airing.liveEndsAt)) : 0;
                                            return (
                                                <button
                                                    key={airing.ratingKey}
                                                    type="button"
                                                    data-tv-item="1"
                                                    id={`smp-live-cell-${rowIndex}-${cellIndex}`}
                                                    data-tv-up-to={rowIndex > 0
                                                        ? `#smp-live-cell-${rowIndex - 1}-${cellAt(cellsByRow[rowIndex - 1], Math.max(startsAt, from, nowSec))}`
                                                        : undefined}
                                                    data-tv-down-to={rowIndex < cellsByRow.length - 1
                                                        ? `#smp-live-cell-${rowIndex + 1}-${cellAt(cellsByRow[rowIndex + 1], Math.max(startsAt, from, nowSec))}`
                                                        : undefined}
                                                    className={`smp-live-cell${live ? ' is-now' : ''}`}
                                                    onFocus={() => showInHero(withChannel(airing, row))}
                                                    style={{
                                                        left: `${pct(from, startsAt, endsAt)}%`,
                                                        // A small gap before the next show; the start edge stays on its time.
                                                        width: `calc(${Math.max(2, pct(to, startsAt, endsAt) - pct(from, startsAt, endsAt))}% - 0.45rem)`,
                                                    }}
                                                    onClick={() => openAiring(airing, row)}
                                                >
                                                    <span className="smp-live-cell-title">{airing.showTitle && airing.episodeTitle ? airing.showTitle : (airing.episodeTitle || airing.title)}</span>
                                                    <span className="smp-live-cell-time">
                                                        {clock(Number(airing.liveStartsAt || startsAt))}
                                                        {airing.liveEndsAt ? ` – ${clock(Number(airing.liveEndsAt))}` : ''}
                                                    </span>
                                                    {live ? <span className="smp-live-cell-progress" style={{ width: `${progress}%` }} aria-hidden /> : null}
                                                </button>
                                            );
                                        })}
                                    </div>
                                </div>
                            );
                        })}
                    </div>
                </div>
            ) : null}

            {sheet && tvNative ? (
                <LiveSheetNative
                    sheet={sheet}
                    onAir={sheetOnAir}
                    progress={sheetProgress}
                    onWatch={() => watch(sheet)}
                    onClose={() => setSheet(null)}
                />
            ) : null}
            {sheet ? (
                <div className={`smp-resume${isTvShell ? ' is-tv' : ''}${tvNative ? ' invisible' : ''}`} role="dialog" aria-modal="true" aria-labelledby="live-sheet-title" data-tv-overlay="1" data-tv-resume-dialog="1">
                    <div className="smp-resume-scrim" aria-hidden onClick={() => setSheet(null)} />
                    <div className="smp-resume-card player-resume-dialog-enter">
                        <LiveImg src={sheet.art} className="smp-resume-art" />
                        <div className="smp-resume-fade" aria-hidden />
                        <div className="smp-resume-body">
                            <p className="smp-resume-eyebrow">
                                {[sheet.liveChannelNumber, channelName(sheet.liveChannelTitle, sheet.liveChannelNumber)].filter(Boolean).join(' · ')}
                                {sheetOnAir ? ` · ${t('mediaPlayerPage.liveTvOnAir')}` : ''}
                            </p>
                            <h2 id="live-sheet-title" className="smp-resume-title">
                                {sheet.showTitle && sheet.episodeTitle ? sheet.showTitle : (sheet.episodeTitle || sheet.title)}
                            </h2>
                            {sheet.showTitle && sheet.episodeTitle ? <p className="smp-resume-episode">{sheet.episodeTitle}</p> : null}
                            {sheet.liveStartsAt ? (
                                <p className="smp-resume-episode">
                                    {clock(Number(sheet.liveStartsAt))}
                                    {sheet.liveEndsAt ? ` – ${clock(Number(sheet.liveEndsAt))}` : ''}
                                </p>
                            ) : null}
                            {sheet.summary ? <p className="smp-live-sheet-summary">{sheet.summary}</p> : null}
                            {sheetOnAir ? (
                                <div className="smp-resume-progress">
                                    <div className="smp-resume-bar"><span style={{ width: `${sheetProgress}%` }} /></div>
                                </div>
                            ) : null}
                            <div className="smp-resume-actions" data-tv-rail="1" data-tv-row="1">
                                <button
                                    ref={watchRef}
                                    type="button"
                                    data-tv-item="1"
                                    data-tv-action="1"
                                    className="smp-resume-btn is-primary"
                                    onClick={() => watch(sheet)}
                                >
                                    <Play className="h-5 w-5 shrink-0 fill-current" />
                                    {t('mediaPlayerPage.liveTvWatch')}
                                </button>
                                <button
                                    type="button"
                                    data-tv-item="1"
                                    data-tv-action="1"
                                    className="smp-resume-btn is-icon"
                                    aria-label={t('common.close')}
                                    onClick={() => setSheet(null)}
                                >
                                    <X className="h-5 w-5 shrink-0" />
                                </button>
                            </div>
                        </div>
                    </div>
                </div>
            ) : null}
        </div>
    );
};
