import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { Check, X } from 'lucide-react';
import { useDiscoverI18n } from './host';
import { TvButton } from '../shared/TvButton';
import { portalShield } from './portalShield';
import {
    applyManageMatch,
    fetchManageArtwork,
    fetchManageFields,
    fetchManageHistory,
    fetchManageMatches,
    fetchMediaPlayerItem,
    refreshAfterManageChange,
    saveManageFields,
    setManageArtwork,
    unmatchManageItem,
} from './api';
import type {
    ManageArtworkKind,
    ManageArtworkRow,
    ManageFields,
    ManageHistoryRow,
    ManageMatchRow,
} from './api';
import { plexLogoUrl } from './playerUtils';
import type { PlayerItem } from './types';

export type ManageView = 'artwork' | 'edit' | 'match' | 'history';

type Props = {
    item: PlayerItem;
    view: ManageView;
    onClose: () => void;
    onToast?: (message: string, type?: 'success' | 'error' | 'info') => void;
};

const fieldClass = 'w-full rounded-2xl border border-white/10 bg-white/[0.05] px-4 py-3 text-base text-white outline-none transition placeholder:text-white/30 focus:border-white/40 focus:bg-white/[0.08] focus:ring-2 focus:ring-plex/60';
const buttonClass = 'inline-flex min-h-[2.75rem] items-center justify-center gap-2 rounded-full border border-white/10 bg-white/[0.07] px-5 py-2.5 text-sm font-bold text-white outline-none transition hover:bg-white/15 focus:bg-white focus:text-black focus-visible:bg-white focus-visible:text-black disabled:opacity-50';
const primaryClass = 'inline-flex min-h-[2.75rem] items-center justify-center gap-2 rounded-full bg-plex px-6 py-2.5 text-sm font-black text-black outline-none transition hover:brightness-110 focus:bg-white focus:ring-4 focus:ring-plex/50 disabled:opacity-50';
// Tabs sit in one soft track; the chosen one is a white pill (the same look as the settings switches).
const tabTrackClass = 'mb-5 inline-flex max-w-full gap-1 overflow-x-auto rounded-full border border-white/10 bg-white/[0.05] p-1 hide-scrollbar';
const tabClass = (on: boolean) => `smp-manage-tab${on ? ' is-on' : ''} shrink-0 whitespace-nowrap rounded-full px-4 py-2 text-sm font-bold outline-none transition focus:bg-white focus:text-black ${on ? 'bg-white text-black' : 'text-white/70 hover:text-white'}`;
const tileClass = 'group relative block overflow-hidden rounded-2xl bg-white/[0.04] p-0 text-left outline-none ring-1 ring-white/10 transition duration-150 hover:ring-white/30 focus:z-10 focus:scale-[1.03] focus:ring-[3px] focus:ring-white';
const actionBarClass = 'sticky bottom-0 z-10 -mx-5 mt-6 flex flex-wrap items-center gap-3 border-t border-white/10 bg-[#101216]/95 px-5 py-4 backdrop-blur sm:-mx-8 sm:px-8';
const mutedClass = 'py-10 text-center text-sm text-white/50';

const errorText = (error: unknown) => {
    const message = error instanceof Error ? error.message : '';
    return message && message.length < 160 ? message : '';
};

const kindLabelKey: Record<ManageArtworkKind, string> = {
    poster: 'mediaPlayerPage.manageArtworkPoster',
    art: 'mediaPlayerPage.manageArtworkBackground',
    logo: 'mediaPlayerPage.manageArtworkLogo',
};

// A season page's menu belongs to the season, but the picture people want to change is usually an episode's card,
// so a season gets a second tab that lists its episodes and opens the same picker for the one chosen.
const SeasonArtwork: React.FC<{ item: PlayerItem; toast: NonNullable<Props['onToast']> }> = ({ item, toast }) => {
    const { t } = useDiscoverI18n();
    const [tab, setTab] = useState<'season' | 'episodes'>('season');
    const [episodes, setEpisodes] = useState<PlayerItem[] | null>(null);
    const [episode, setEpisode] = useState<PlayerItem | null>(null);

    useEffect(() => {
        if (tab !== 'episodes' || episodes) return;
        let cancelled = false;
        fetchMediaPlayerItem(item.ratingKey, { core: true, serverId: item.serverId || null })
            .then((page) => { if (!cancelled) setEpisodes((page?.children || []).filter((row) => row.type === 'episode')); })
            .catch(() => { if (!cancelled) setEpisodes([]); });
        return () => { cancelled = true; };
    }, [tab, episodes, item.ratingKey, item.serverId]);

    if (episode) {
        return (
            <>
                <div className="mb-5 flex items-center gap-3" data-tv-rail="1">
                    <TvButton type="button" data-tv-item="1" className={buttonClass} onClick={() => setEpisode(null)}>
                        {t('mediaPlayerPage.back')}
                    </TvButton>
                    <span className="min-w-0 truncate text-sm font-semibold text-white/70">{episode.title}</span>
                </div>
                <ArtworkView key={episode.ratingKey} item={episode} toast={toast} />
            </>
        );
    }
    return (
        <>
            <div className={tabTrackClass} data-tv-rail="1">
                <TvButton type="button" data-tv-item="1" className={tabClass(tab === 'season')} onClick={() => setTab('season')}>
                    {item.title}
                </TvButton>
                <TvButton type="button" data-tv-item="1" className={tabClass(tab === 'episodes')} onClick={() => setTab('episodes')}>
                    {t('mediaPlayerPage.manageArtworkEpisodes')}
                </TvButton>
            </div>
            {tab === 'season' ? <ArtworkView item={item} toast={toast} /> : null}
            {tab === 'episodes' && !episodes ? <p className={mutedClass}>{t('mediaPlayerPage.loading')}</p> : null}
            {tab === 'episodes' && episodes ? (
                <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4" data-tv-rail="1">
                    {episodes.map((row) => (
                        <TvButton
                            key={row.ratingKey}
                            type="button"
                            data-tv-item="1"
                            onClick={() => setEpisode(row)}
                            className={tileClass}
                        >
                            {row.thumb ? <img src={row.thumb} alt="" loading="lazy" className="aspect-video w-full object-cover" /> : <div className="aspect-video w-full bg-white/5" />}
                            <span className="block truncate px-3 py-2.5 text-sm font-semibold">{row.index ? `${row.index}. ` : ''}{row.title}</span>
                        </TvButton>
                    ))}
                </div>
            ) : null}
        </>
    );
};

const ArtworkView: React.FC<{ item: PlayerItem; toast: NonNullable<Props['onToast']> }> = ({ item, toast }) => {
    const { t } = useDiscoverI18n();
    const [kind, setKind] = useState<ManageArtworkKind>('poster');
    const [rows, setRows] = useState<ManageArtworkRow[]>([]);
    const [loading, setLoading] = useState(true);
    const [busy, setBusy] = useState(false);
    const [url, setUrl] = useState('');
    const [reload, setReload] = useState(0);
    const fileRef = useRef<HTMLInputElement | null>(null);
    const isTv = typeof document !== 'undefined' && (document.documentElement?.dataset?.tv === '1' || window.__PLEX_CLIENT__?.isTv === true);

    useEffect(() => {
        let cancelled = false;
        setLoading(true);
        setRows([]);
        fetchManageArtwork(item.ratingKey, kind, item.serverId)
            .then((data) => { if (!cancelled) setRows(Array.isArray(data?.items) ? data.items : []); })
            .catch((error) => { if (!cancelled) toast(errorText(error) || t('mediaPlayerPage.actionError'), 'error'); })
            .finally(() => { if (!cancelled) setLoading(false); });
        return () => { cancelled = true; };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [item.ratingKey, item.serverId, kind, reload]);

    // Opening the screen or switching Poster / Background / Logo lands on the first picture that can be picked.
    useEffect(() => {
        if (loading || !rows.length) return undefined;
        const id = window.setTimeout(() => {
            document.querySelector<HTMLElement>('[data-manage-tile="1"]:not([disabled])')?.focus({ preventScroll: true });
        }, 60);
        return () => window.clearTimeout(id);
    }, [loading, rows]);

    const choose = async (choice: { id?: string; url?: string; data?: string; contentType?: string }) => {
        if (busy) return;
        setBusy(true);
        try {
            await setManageArtwork(item.ratingKey, kind, choice, item.serverId);
            toast(t('mediaPlayerPage.manageArtworkApplied'));
            await refreshAfterManageChange(item.ratingKey, { serverId: item.serverId, baseline: item });
            setUrl('');
            setReload((n) => n + 1);
        } catch (error) {
            toast(errorText(error) || t('mediaPlayerPage.actionError'), 'error');
        } finally {
            setBusy(false);
        }
    };

    const upload = (file: File | null | undefined) => {
        if (!file || busy) return;
        if (file.size > 8 * 1024 * 1024) {
            toast(t('mediaPlayerPage.manageArtworkTooBig'), 'error');
            return;
        }
        const reader = new FileReader();
        reader.onload = () => {
            const text = String(reader.result || '');
            const data = text.slice(text.indexOf(',') + 1);
            if (data) void choose({ data, contentType: file.type });
        };
        reader.readAsDataURL(file);
    };

    // Episode images are 16:9 title cards; only show/season/movie posters are portrait.
    const tall = kind === 'poster' && item.type !== 'episode';
    return (
        <>
            <div className={tabTrackClass} data-tv-rail="1">
                {((item.type === 'episode' ? ['poster'] : ['poster', 'art', 'logo']) as ManageArtworkKind[]).map((id) => (
                    <TvButton key={id} type="button" data-tv-item="1" className={tabClass(kind === id)} onClick={() => setKind(id)}>
                        {id === 'poster' && item.type === 'episode' ? t('mediaPlayerPage.manageArtworkEpisode') : t(kindLabelKey[id])}
                    </TvButton>
                ))}
            </div>
            {!isTv ? (
                <div className="mb-6">
                    <input
                        ref={fileRef}
                        type="file"
                        accept="image/jpeg,image/png,image/webp"
                        className="hidden"
                        onChange={(event) => {
                            upload(event.target.files?.[0]);
                            event.target.value = '';
                        }}
                    />
                    <TvButton type="button" data-tv-item="1" disabled={busy} className={buttonClass} onClick={() => fileRef.current?.click()}>
                        {t('mediaPlayerPage.manageArtworkUpload')}
                    </TvButton>
                </div>
            ) : null}
            {loading ? <p className={mutedClass}>{t('mediaPlayerPage.loading')}</p> : null}
            {!loading && !rows.length ? <p className={mutedClass}>{t('mediaPlayerPage.manageNoArtwork')}</p> : null}
            <div
                className={`grid gap-3 sm:gap-4 ${isTv ? (tall ? 'grid-cols-7' : 'grid-cols-4') : tall ? 'grid-cols-3 sm:grid-cols-4 lg:grid-cols-6' : 'grid-cols-2 sm:grid-cols-3 lg:grid-cols-4'}`}
                data-tv-rail="1"
            >
                {[...rows].sort((a, b) => Number(!!b.selected) - Number(!!a.selected)).map((row) => (
                    <TvButton
                        key={row.id}
                        type="button"
                        data-tv-item="1"
                        data-manage-tile="1"
                        disabled={busy || row.selected}
                        onClick={() => void choose({ id: row.id })}
                        className={`${tileClass} disabled:opacity-100 ${row.selected ? '!ring-[3px] !ring-emerald-400' : ''}`}
                        aria-label={row.provider || t(kindLabelKey[kind])}
                    >
                        <img
                            src={row.thumb}
                            alt=""
                            loading="lazy"
                            onError={(event) => {
                                // A resized copy that Plex can't make (e.g. the current custom picture): use the original file.
                                const img = event.currentTarget;
                                if (row.full && img.dataset.fallback !== '1') {
                                    img.dataset.fallback = '1';
                                    img.src = row.full;
                                }
                            }}
                            className={`w-full ${tall ? 'aspect-[2/3] object-cover' : kind === 'logo' ? 'aspect-[5/2] bg-white/5 object-contain p-2' : 'aspect-video object-cover'}`}
                        />
                        {row.selected ? (
                            <span className="absolute right-2 top-2 rounded-full bg-emerald-400 p-1 text-black shadow-lg"><Check className="h-4 w-4" /></span>
                        ) : null}
                    </TvButton>
                ))}
            </div>
            <form
                className="mt-8 flex flex-wrap items-center gap-3 border-t border-white/10 pt-6"
                onSubmit={(event) => {
                    event.preventDefault();
                    const value = url.trim();
                    if (value) void choose({ url: value });
                }}
            >
                <input
                    data-tv-item="1"
                    value={url}
                    onChange={(event) => setUrl(event.target.value)}
                    placeholder={t('mediaPlayerPage.manageArtworkUrl')}
                    inputMode="url"
                    className={`${fieldClass} min-w-0 flex-1`}
                />
                <TvButton type="submit" data-tv-item="1" className={primaryClass} disabled={busy || !url.trim()}>
                    {t('mediaPlayerPage.manageArtworkAddUrl')}
                </TvButton>
            </form>
        </>
    );
};

const FIELD_ROWS: Array<{ key: keyof ManageFields; label: string; area?: boolean; types?: string[] }> = [
    { key: 'title', label: 'mediaPlayerPage.manageFieldTitle' },
    { key: 'titleSort', label: 'mediaPlayerPage.manageFieldSortTitle', types: ['movie', 'show', 'episode', 'season'] },
    { key: 'originallyAvailableAt', label: 'mediaPlayerPage.manageFieldReleased', types: ['movie', 'show', 'episode', 'season'] },
    { key: 'tagline', label: 'mediaPlayerPage.manageFieldTagline', types: ['movie', 'show'] },
    { key: 'studio', label: 'mediaPlayerPage.manageFieldStudio', types: ['movie', 'show'] },
    { key: 'contentRating', label: 'mediaPlayerPage.manageFieldRating', types: ['movie', 'show', 'episode'] },
    { key: 'summary', label: 'mediaPlayerPage.manageFieldSummary', area: true },
];

const EditView: React.FC<{ item: PlayerItem; toast: NonNullable<Props['onToast']>; onDone: () => void }> = ({ item, toast, onDone }) => {
    const { t } = useDiscoverI18n();
    const [type, setType] = useState('');
    const [original, setOriginal] = useState<ManageFields | null>(null);
    const [draft, setDraft] = useState<ManageFields | null>(null);
    const [busy, setBusy] = useState(false);

    useEffect(() => {
        let cancelled = false;
        fetchManageFields(item.ratingKey, item.serverId)
            .then((data) => {
                if (cancelled) return;
                setType(data.type);
                setOriginal(data.fields);
                setDraft(data.fields);
            })
            .catch((error) => { if (!cancelled) toast(errorText(error) || t('mediaPlayerPage.actionError'), 'error'); });
        return () => { cancelled = true; };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [item.ratingKey, item.serverId]);

    const save = async () => {
        if (!draft || !original || busy) return;
        const changed: Partial<ManageFields> = {};
        (Object.keys(draft) as Array<keyof ManageFields>).forEach((key) => {
            if (draft[key] !== original[key]) changed[key] = draft[key];
        });
        if (changed.originallyAvailableAt && !/^\d{4}-\d{2}-\d{2}$/.test(changed.originallyAvailableAt)) {
            toast(t('mediaPlayerPage.manageDateFormat'), 'error');
            return;
        }
        if (!Object.keys(changed).length) {
            onDone();
            return;
        }
        setBusy(true);
        try {
            await saveManageFields(item.ratingKey, changed, item.serverId);
            toast(t('mediaPlayerPage.manageSaved'));
            await refreshAfterManageChange(item.ratingKey, { serverId: item.serverId, baseline: item });
            onDone();
        } catch (error) {
            toast(errorText(error) || t('mediaPlayerPage.actionError'), 'error');
        } finally {
            setBusy(false);
        }
    };

    if (!draft) return <p className={mutedClass}>{t('mediaPlayerPage.loading')}</p>;
    return (
        <form
            className="grid grid-cols-1 gap-5 sm:grid-cols-2"
            onSubmit={(event) => {
                event.preventDefault();
                void save();
            }}
        >
            {FIELD_ROWS.filter((row) => !row.types || row.types.includes(type)).map((row) => (
                <label key={row.key} className={`flex flex-col gap-2 ${row.area || row.key === 'title' ? 'sm:col-span-2' : ''}`}>
                    <span className="text-[11px] font-black uppercase tracking-[0.18em] text-white/50">{t(row.label)}</span>
                    {row.area ? (
                        <textarea
                            data-tv-item="1"
                            rows={5}
                            value={draft[row.key]}
                            onChange={(event) => setDraft({ ...draft, [row.key]: event.target.value })}
                            className={fieldClass}
                        />
                    ) : (
                        <input
                            data-tv-item="1"
                            value={draft[row.key]}
                            onChange={(event) => setDraft({ ...draft, [row.key]: event.target.value })}
                            placeholder={row.key === 'originallyAvailableAt' ? 'YYYY-MM-DD' : undefined}
                            className={fieldClass}
                        />
                    )}
                </label>
            ))}
            <p className="text-xs leading-relaxed text-white/40 sm:col-span-2">{t('mediaPlayerPage.manageLockNote')}</p>
            <div className={`${actionBarClass} sm:col-span-2`} data-tv-rail="1">
                <TvButton type="submit" data-tv-item="1" className={primaryClass} disabled={busy}>{t('mediaPlayerPage.manageSave')}</TvButton>
                <TvButton type="button" data-tv-item="1" className={buttonClass} onClick={onDone}>{t('mediaPlayerPage.manageCancel')}</TvButton>
            </div>
        </form>
    );
};

const MatchView: React.FC<{ item: PlayerItem; toast: NonNullable<Props['onToast']>; onDone: () => void }> = ({ item, toast, onDone }) => {
    const { t } = useDiscoverI18n();
    const [title, setTitle] = useState(String(item.type === 'episode' ? (item.showTitle || item.title) : item.title || ''));
    const [year, setYear] = useState(item.year ? String(item.year) : '');
    const [rows, setRows] = useState<ManageMatchRow[]>([]);
    const [loading, setLoading] = useState(false);
    const [picked, setPicked] = useState<ManageMatchRow | null>(null);
    const [confirmUnmatch, setConfirmUnmatch] = useState(false);
    const [busy, setBusy] = useState(false);
    const searchRef = useRef(0);

    const search = useCallback(async () => {
        const run = ++searchRef.current;
        setLoading(true);
        setPicked(null);
        try {
            const data = await fetchManageMatches(item.ratingKey, title.trim(), year.trim(), item.serverId);
            if (run === searchRef.current) setRows(Array.isArray(data?.items) ? data.items : []);
        } catch (error) {
            if (run === searchRef.current) toast(errorText(error) || t('mediaPlayerPage.actionError'), 'error');
        } finally {
            if (run === searchRef.current) setLoading(false);
        }
    // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [item.ratingKey, item.serverId, title, year]);

    useEffect(() => {
        void search();
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, []);

    const apply = async () => {
        if (!picked || busy) return;
        setBusy(true);
        try {
            await applyManageMatch(item.ratingKey, { guid: picked.guid, name: picked.name, year: picked.year }, item.serverId);
            toast(t('mediaPlayerPage.manageMatchApplied'));
            window.setTimeout(() => { void refreshAfterManageChange(item.ratingKey, { serverId: item.serverId, baseline: item }); }, 4000);
            onDone();
        } catch (error) {
            toast(errorText(error) || t('mediaPlayerPage.actionError'), 'error');
        } finally {
            setBusy(false);
        }
    };

    const unmatch = async () => {
        if (busy) return;
        setBusy(true);
        try {
            await unmatchManageItem(item.ratingKey, item.serverId);
            toast(t('mediaPlayerPage.manageUnmatched'));
            void refreshAfterManageChange(item.ratingKey, { serverId: item.serverId, baseline: item });
            onDone();
        } catch (error) {
            toast(errorText(error) || t('mediaPlayerPage.actionError'), 'error');
        } finally {
            setBusy(false);
        }
    };

    return (
        <>
            <form
                className="mb-5 flex flex-wrap items-center gap-3"
                onSubmit={(event) => {
                    event.preventDefault();
                    void search();
                }}
            >
                <input data-tv-item="1" value={title} onChange={(event) => setTitle(event.target.value)} placeholder={t('mediaPlayerPage.manageFieldTitle')} className={`${fieldClass} min-w-0 flex-1`} />
                <input data-tv-item="1" value={year} onChange={(event) => setYear(event.target.value)} placeholder={t('mediaPlayerPage.manageFieldYear')} inputMode="numeric" className={`${fieldClass} !w-28`} />
                <TvButton type="submit" data-tv-item="1" className={primaryClass} disabled={loading}>{t('mediaPlayerPage.manageSearch')}</TvButton>
            </form>
            {loading ? <p className={mutedClass}>{t('mediaPlayerPage.loading')}</p> : null}
            {!loading && !rows.length ? <p className={mutedClass}>{t('mediaPlayerPage.manageNoMatches')}</p> : null}
            <div className="flex flex-col gap-2.5" data-tv-rail="1">
                {rows.map((row) => (
                    <TvButton
                        key={row.guid}
                        type="button"
                        data-tv-item="1"
                        onClick={() => setPicked(row)}
                        className={`flex w-full items-center gap-4 rounded-2xl p-3 text-left outline-none ring-1 transition focus:scale-[1.01] focus:ring-[3px] focus:ring-white ${picked?.guid === row.guid ? 'bg-plex/10 ring-2 ring-plex' : 'bg-white/[0.04] ring-white/10 hover:ring-white/30'}`}
                    >
                        {row.thumb ? <img src={row.thumb} alt="" loading="lazy" className="h-20 w-14 shrink-0 rounded-lg object-cover" /> : <span className="h-20 w-14 shrink-0 rounded-lg bg-white/10" />}
                        <span className="min-w-0 flex-1">
                            <span className="block text-base font-bold text-white">{row.name}{row.year ? ` (${row.year})` : ''}</span>
                            {row.summary ? <span className="mt-0.5 line-clamp-2 block text-sm text-white/60">{row.summary}</span> : null}
                        </span>
                        {row.score ? <span className="shrink-0 rounded-full bg-plex/15 px-3 py-1 text-xs font-black text-plex">{Math.round(row.score)}%</span> : null}
                    </TvButton>
                ))}
            </div>
            <div className={actionBarClass} data-tv-rail="1">
                {picked ? (
                    <>
                        <span className="text-sm text-white/80">{t('mediaPlayerPage.manageMatchConfirm', { name: `${picked.name}${picked.year ? ` (${picked.year})` : ''}` })}</span>
                        <TvButton type="button" data-tv-item="1" className={primaryClass} disabled={busy} onClick={() => void apply()}>{t('mediaPlayerPage.manageApplyMatch')}</TvButton>
                        <TvButton type="button" data-tv-item="1" className={buttonClass} onClick={() => setPicked(null)}>{t('mediaPlayerPage.manageCancel')}</TvButton>
                    </>
                ) : confirmUnmatch ? (
                    <>
                        <span className="text-sm text-white/80">{t('mediaPlayerPage.manageUnmatchConfirm')}</span>
                        <TvButton type="button" data-tv-item="1" className={primaryClass} disabled={busy} onClick={() => void unmatch()}>{t('mediaPlayerPage.manageUnmatch')}</TvButton>
                        <TvButton type="button" data-tv-item="1" className={buttonClass} onClick={() => setConfirmUnmatch(false)}>{t('mediaPlayerPage.manageCancel')}</TvButton>
                    </>
                ) : (
                    <TvButton type="button" data-tv-item="1" className={buttonClass} onClick={() => setConfirmUnmatch(true)}>{t('mediaPlayerPage.manageUnmatch')}</TvButton>
                )}
            </div>
        </>
    );
};

const HistoryView: React.FC<{ item: PlayerItem; toast: NonNullable<Props['onToast']> }> = ({ item, toast }) => {
    const { t } = useDiscoverI18n();
    const [rows, setRows] = useState<ManageHistoryRow[] | null>(null);
    useEffect(() => {
        let cancelled = false;
        fetchManageHistory(item.ratingKey, item.serverId)
            .then((data) => { if (!cancelled) setRows(Array.isArray(data?.items) ? data.items : []); })
            .catch((error) => {
                if (cancelled) return;
                setRows([]);
                toast(errorText(error) || t('mediaPlayerPage.actionError'), 'error');
            });
        return () => { cancelled = true; };
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [item.ratingKey, item.serverId]);
    if (!rows) return <p className={mutedClass}>{t('mediaPlayerPage.loading')}</p>;
    if (!rows.length) return <p className={mutedClass}>{t('mediaPlayerPage.manageNoHistory')}</p>;
    return (
        <div className="flex flex-col gap-2" data-tv-overlay-scroll="1">
            {rows.map((row, index) => {
                const who = String(row.user || '').trim();
                return (
                    <div key={`${row.viewedAt}-${index}`} className="flex items-center gap-4 rounded-2xl border border-white/[0.07] bg-white/[0.04] px-4 py-3">
                        <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full bg-white/10 text-sm font-black uppercase text-white/80">
                            {who ? who.slice(0, 1) : '·'}
                        </span>
                        <span className="min-w-0 flex-1">
                            <span className="block truncate text-base font-semibold text-white">{row.title}</span>
                            <span className="block truncate text-sm text-white/50">{[row.user, row.device].filter(Boolean).join(' · ')}</span>
                        </span>
                        <span className="shrink-0 text-right text-xs leading-snug text-white/60">
                            {row.viewedAt ? new Date(row.viewedAt).toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' }) : ''}
                            <span className="block text-white/40">{row.viewedAt ? new Date(row.viewedAt).toLocaleTimeString(undefined, { hour: 'numeric', minute: '2-digit' }) : ''}</span>
                        </span>
                    </div>
                );
            })}
        </div>
    );
};

const TITLE_KEY: Record<ManageView, string> = {
    artwork: 'mediaPlayerPage.manageChangeArtwork',
    edit: 'mediaPlayerPage.manageEditMetadata',
    match: 'mediaPlayerPage.manageFixMatch',
    history: 'mediaPlayerPage.managePlayHistory',
};

/** One screen for the Manage actions that need more than a button: artwork, metadata, match and play history. */
export const PlayerManageDialog: React.FC<Props> = ({ item, view, onClose, onToast }) => {
    const { t } = useDiscoverI18n();
    const toast = useMemo(() => onToast || (() => undefined), [onToast]);
    const closeRef = useRef<HTMLButtonElement | null>(null);

    useEffect(() => {
        document.documentElement.setAttribute('data-manage-open', '1');
        return () => document.documentElement.removeAttribute('data-manage-open');
    }, []);

    useEffect(() => {
        window.addEventListener('smp-tv-overlay-close', onClose);
        const onKey = (event: KeyboardEvent) => {
            if (event.key === 'Escape') onClose();
        };
        window.addEventListener('keydown', onKey);
        const focusId = window.setTimeout(() => {
            // Forms start on Close: focusing a text field would pop the on-screen keyboard over the form straight away.
            const first = view === 'artwork'
                ? '[data-tv-manage="1"] [data-tv-item="1"]:not([data-tv-manage-close="1"]):not(input):not(textarea)'
                : '[data-tv-manage-close="1"]';
            document.querySelector<HTMLElement>(first)?.focus({ preventScroll: true });
        }, 120);
        return () => {
            window.removeEventListener('smp-tv-overlay-close', onClose);
            window.removeEventListener('keydown', onKey);
            window.clearTimeout(focusId);
        };
    }, [onClose, view]);

    if (typeof document === 'undefined') return null;
    const isTv = document.documentElement?.dataset?.tv === '1' || window.__PLEX_CLIENT__?.isTv === true;
    const [headerLogoFailed, setHeaderLogoFailed] = useState(false);
    const headerLogo = item.type === 'episode' ? '' : (plexLogoUrl(item.logo) || '');
    const heading = item.type === 'episode' ? `${item.showTitle || ''} · ${item.title}`.replace(/^ · /, '') : item.title;
    return createPortal(
        <div
            className={`fixed inset-0 z-[3600] flex items-end justify-center bg-black/70 backdrop-blur-md sm:items-center ${isTv ? 'p-6' : 'sm:p-6'}`}
            role="dialog"
            aria-modal="true"
            aria-label={t(TITLE_KEY[view])}
            data-tv-select-menu="1"
            data-tv-manage="1"
            {...portalShield}
            onClick={(event) => {
                event.stopPropagation();
                if (event.target === event.currentTarget) onClose();
            }}
        >
            <div className={`player-resume-dialog-enter flex w-full flex-col overflow-hidden border border-white/10 bg-[#101216]/[0.97] text-white shadow-[0_30px_90px_rgba(0,0,0,0.6)] ${
                isTv
                    ? 'h-full max-w-none rounded-[1.75rem]'
                    : 'max-h-[92dvh] max-w-5xl rounded-t-[1.75rem] sm:max-h-[88vh] sm:rounded-[1.75rem]'
            }`}>
                <div className="mx-auto mt-2.5 h-1 w-10 shrink-0 rounded-full bg-white/20 sm:hidden" aria-hidden />
                <div className="flex shrink-0 items-center justify-between gap-4 px-5 pb-3 pt-3 sm:px-8 sm:pb-4 sm:pt-6">
                    <div className="min-w-0">
                        <p className="text-[11px] font-black uppercase tracking-[0.22em] text-plex">{t(TITLE_KEY[view])}</p>
                        {headerLogo && !headerLogoFailed ? (
                            <img
                                src={headerLogo}
                                alt={heading}
                                className="mt-2 max-h-14 max-w-[60vw] object-contain object-left sm:max-h-16"
                                onError={() => setHeaderLogoFailed(true)}
                            />
                        ) : (
                            <h2 className="mt-1 truncate text-xl font-bold tracking-tight sm:text-2xl">{heading}</h2>
                        )}
                    </div>
                    <TvButton
                        ref={closeRef}
                        type="button"
                        data-tv-item="1"
                        data-tv-manage-close="1"
                        className="flex h-11 w-11 shrink-0 items-center justify-center rounded-full bg-white/[0.08] text-white outline-none transition hover:bg-white/20 focus:bg-white focus:text-black"
                        onClick={onClose}
                        aria-label={t('common.close')}
                    >
                        <X className="h-5 w-5" />
                    </TvButton>
                </div>
                <div className="min-h-0 flex-1 overflow-y-auto overscroll-contain px-5 pb-6 pt-2 sm:px-8" data-tv-overlay-scroll="1">
                    {view === 'artwork' ? (item.type === 'season' ? <SeasonArtwork item={item} toast={toast} /> : <ArtworkView item={item} toast={toast} />) : null}
                    {view === 'edit' ? <EditView item={item} toast={toast} onDone={onClose} /> : null}
                    {view === 'match' ? <MatchView item={item} toast={toast} onDone={onClose} /> : null}
                    {view === 'history' ? <HistoryView item={item} toast={toast} /> : null}
                </div>
            </div>
        </div>,
        document.body,
    );
};
