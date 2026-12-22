import React, { useCallback, useEffect, useMemo, useState } from 'react';
import {
    ChevronLeft, ChevronRight, FileText, Loader2, Play, RefreshCw, RotateCcw, Search, Square, Unlock, Wand2,
} from 'lucide-react';
import { apiFetch } from '../shared/api';
import { portalUrl } from '../shared/basePath';
import { DashboardHero, DashboardPageShell } from '../shared/dashboard/DashboardChrome';

type FillLogRow = {
    id?: string;
    at?: string;
    ok?: boolean;
    skipped?: boolean;
    dryRun?: boolean;
    reverted?: boolean;
    unlocked?: boolean;
    reason?: string;
    showTitle?: string;
    title?: string;
    seasonNumber?: number;
    episodeNumber?: number;
    sources?: string[];
    report?: Record<string, string>;
    source?: string;
    ratingKey?: string;
    before?: { title?: string; summary?: string; originallyAvailableAt?: string };
    after?: { title?: string; summary?: string; originallyAvailableAt?: string };
    airDate?: string;
    reversible?: boolean;
    kind?: string;
    error?: string;
    libraryTitle?: string;
    type?: string;
    thumb?: { added?: boolean; url?: string; reason?: string; error?: string };
};

type ShowHit = {
    ratingKey: string;
    title: string;
    year?: number | null;
    type?: string;
    tmdbId?: string | null;
    tvdbId?: string | null;
    thumb?: string | null;
};

type LibraryRow = { key: string; title: string; type?: string };

type ClearlogoCandidate = {
    ratingKey?: string;
    provider?: string;
    thumb?: string;
    selected?: boolean;
};

type ClearlogoPreviewRow = {
    ratingKey: string;
    title?: string;
    year?: number | null;
    type?: string;
    libraryKey?: string;
    libraryTitle?: string;
    thumb?: string | null;
    status?: string;
    candidateCount?: number;
    candidates?: ClearlogoCandidate[];
    bestCandidate?: ClearlogoCandidate | null;
    selectedCandidate?: ClearlogoCandidate | null;
    external?: {
        url?: string;
        filePath?: string;
        language?: string | null;
        source?: string;
        tmdbId?: string | null;
    } | null;
    source?: string;
    hasLogoApplied?: boolean;
    applied?: boolean;
    dryRun?: boolean;
    error?: string | null;
};

type ClearlogoTableFilter = 'available' | 'externalAvailable' | 'hasLogo' | 'none' | 'all';

type ClearlogoTitleHit = ShowHit & { type?: string };

type HyphenTitlePreviewRow = {
    ratingKey: string;
    plexTitle?: string;
    tmdbTitle?: string | null;
    tmdbId?: string | null;
    year?: number | null;
    thumb?: string | null;
    libraryTitle?: string;
    status?: 'available' | 'matched' | 'applied' | 'skipped' | 'noTmdbId' | 'failed' | string;
    reason?: string;
    applied?: boolean;
    dryRun?: boolean;
    error?: string | null;
};

type HyphenTitleTableFilter = 'available' | 'matched' | 'all';

type HyphenTitleScanState = {
    status?: string;
    dryRun?: boolean;
    cancelRequested?: boolean;
    inProcess?: boolean;
    cursor?: {
        libraryIndex?: number;
        itemStart?: number;
        libraryTitle?: string;
        title?: string | null;
    } | null;
    stats?: {
        scanned?: number;
        available?: number;
        matched?: number;
        skipped?: number;
        applied?: number;
        failed?: number;
        noTmdbId?: number;
    };
    preview?: HyphenTitlePreviewRow[];
    libraries?: LibraryRow[];
    selectedLibraryKeys?: string[];
    error?: string | null;
    updatedAt?: string | null;
    startedAt?: string | null;
    finishedAt?: string | null;
};

type ClearlogoScanState = {
    status?: string;
    dryRun?: boolean;
    inProcess?: boolean;
    cancelRequested?: boolean;
    stats?: {
        scanned?: number;
        hasLogo?: number;
        available?: number;
        externalAvailable?: number;
        none?: number;
        applied?: number;
        skipped?: number;
        failed?: number;
    };
    cursor?: {
        libraryTitle?: string;
        title?: string;
        libraryIndex?: number;
        itemStart?: number;
    };
    preview?: ClearlogoPreviewRow[];
    libraries?: LibraryRow[];
    selectedLibraryKeys?: string[];
    error?: string | null;
    startedAt?: string | null;
    finishedAt?: string | null;
    updatedAt?: string | null;
};

type FillFields = {
    title: boolean;
    summary: boolean;
    originallyAvailableAt: boolean;
    thumb: boolean;
};

type AuditItem = {
    ratingKey: string;
    showRatingKey?: string;
    showTitle?: string;
    libraryTitle?: string | null;
    seasonNumber?: number;
    episodeNumber?: number;
    title?: string;
};

type RetryItem = {
    id: string;
    showTitle?: string | null;
    seasonNumber?: number | null;
    episodeNumber?: number | null;
    lastError?: string | null;
    attempts?: number;
    enqueuedAt?: string;
};

type ScanState = {
    status?: string;
    dryRun?: boolean;
    inProcess?: boolean;
    cancelRequested?: boolean;
    stats?: {
        scanned?: number;
        needingFill?: number;
        previewed?: number;
        filled?: number;
        skipped?: number;
        failed?: number;
    };
    cursor?: {
        libraryTitle?: string;
        showTitle?: string;
        libraryIndex?: number;
        showStart?: number;
    };
    preview?: Array<{
        ratingKey: string;
        ok?: boolean;
        skipped?: boolean;
        reason?: string;
        showTitle?: string;
        seasonNumber?: number;
        episodeNumber?: number;
        title?: string;
        airDate?: string;
        sources?: string[];
        before?: FillLogRow['before'];
        after?: FillLogRow['after'];
    }>;
    libraries?: Array<{ key: string; title: string }>;
    error?: string | null;
    startedAt?: string | null;
    finishedAt?: string | null;
};

type Status = {
    enabled: boolean;
    autoImport: boolean;
    autoRetry: boolean;
    autoRefresh: boolean;
    fields: FillFields;
    sourcePreference: 'auto' | 'tmdb' | 'tvdb';
    requireTitleAgreement: boolean;
    libraryKeys: string[];
    libraries: LibraryRow[];
    clearlogoLibraries: LibraryRow[];
    movieLibraries: LibraryRow[];
    librariesError?: string | null;
    tmdbConfigured: boolean;
    tvdbConfigured: boolean;
    tvmazeConfigured: boolean;
    traktConfigured: boolean;
    omdbConfigured: boolean;
    log: FillLogRow[];
    retryQueue: RetryItem[];
    scan: ScanState | null;
    clearlogoScan: ClearlogoScanState | null;
    hyphenTitleScan: HyphenTitleScanState | null;
};

const plexThumbUrl = (path?: string | null, width = 80, height = 120) => {
    const raw = String(path || '').trim();
    if (!raw) return '';
    if (raw.startsWith('http://') || raw.startsWith('https://') || raw.startsWith('data:')) return raw;
    return portalUrl(`/api/plex/image?path=${encodeURIComponent(raw)}&width=${width}&height=${height}`);
};

type LogoLightboxItem = {
    kind: 'set' | 'candidate' | 'external';
    candidateKey: string;
    src: string;
    label: string;
};

/** Every logo shown in a clearlogo row's preview cell, in display order, at lightbox size. */
const clearlogoLightboxItems = (row: ClearlogoPreviewRow): LogoLightboxItem[] => {
    const items: LogoLightboxItem[] = [];
    const isSet = row.status === 'hasLogo' || row.status === 'applied' || !!row.hasLogoApplied || !!row.applied;
    const selectedKey = String(row.selectedCandidate?.ratingKey || '').trim();
    const setThumb = row.selectedCandidate?.thumb || row.selectedCandidate?.ratingKey || '';
    if (isSet && setThumb) {
        items.push({
            kind: 'set',
            candidateKey: selectedKey,
            src: plexThumbUrl(setThumb, 1200, 450),
            label: `Currently applied${row.selectedCandidate?.provider ? ` · ${row.selectedCandidate.provider}` : ''}`,
        });
    }
    (row.candidates || []).slice(0, 8).forEach((c) => {
        const candKey = String(c.ratingKey || '').trim();
        if (isSet && candKey && candKey === selectedKey) return;
        const src = plexThumbUrl(c.thumb || c.ratingKey, 1200, 450);
        if (!src) return;
        items.push({ kind: 'candidate', candidateKey: candKey, src, label: c.provider || 'Plex candidate' });
    });
    const externalUrl = String(row.external?.url || '').trim();
    if (row.status === 'externalAvailable' && !row.applied && externalUrl) {
        items.push({
            kind: 'external',
            candidateKey: '',
            src: externalUrl,
            label: `TMDB PNG${row.external?.language ? ` · ${row.external.language}` : ''}`,
        });
    }
    return items;
};

const ClearlogoLightbox = ({
    row,
    index,
    picked,
    defaultBest,
    canPick,
    onIndex,
    onPick,
    onClose,
}: {
    row: ClearlogoPreviewRow;
    index: number;
    picked: string;
    defaultBest: string;
    canPick: boolean;
    onIndex: (index: number) => void;
    onPick: (candidateKey: string) => void;
    onClose: () => void;
}) => {
    const items = useMemo(() => clearlogoLightboxItems(row), [row]);
    const [darkBg, setDarkBg] = useState(true);
    const count = items.length;
    const safeIndex = count ? Math.min(Math.max(0, index), count - 1) : 0;
    const item = items[safeIndex];

    useEffect(() => {
        const onKey = (e: KeyboardEvent) => {
            if (e.key === 'Escape') onClose();
            else if (e.key === 'ArrowLeft' && count > 1) onIndex((safeIndex - 1 + count) % count);
            else if (e.key === 'ArrowRight' && count > 1) onIndex((safeIndex + 1) % count);
        };
        window.addEventListener('keydown', onKey);
        return () => window.removeEventListener('keydown', onKey);
    }, [count, safeIndex, onIndex, onClose]);

    if (!item) return null;
    const isPicked = item.kind === 'candidate' && !!item.candidateKey && picked === item.candidateKey;
    const isDefault = item.kind === 'candidate' && !picked && !!item.candidateKey && item.candidateKey === defaultBest;

    return (
        <div
            className="fixed inset-0 z-[100] flex items-center justify-center bg-black/80 p-4"
            onClick={onClose}
            role="dialog"
            aria-modal="true"
        >
            <div
                className="w-full max-w-3xl rounded-2xl border border-white/10 bg-background p-4 shadow-2xl space-y-3"
                onClick={(e) => e.stopPropagation()}
            >
                <div className="flex items-start justify-between gap-3">
                    <div className="min-w-0">
                        <p className="truncate text-sm font-semibold text-text">
                            {row.title || 'Untitled'}{row.year ? ` (${row.year})` : ''}
                        </p>
                        <p className="text-[11px] text-muted">
                            {item.label}
                            {isPicked ? ' · selected' : (isDefault ? ' · default pick' : '')}
                            {count > 1 ? ` · ${safeIndex + 1} of ${count}` : ''}
                        </p>
                    </div>
                    <div className="flex shrink-0 items-center gap-1.5">
                        <button
                            type="button"
                            onClick={() => setDarkBg((v) => !v)}
                            className="rounded-lg border border-white/10 px-2 py-1 text-[11px] font-bold text-text"
                            title="Toggle preview background"
                        >
                            {darkBg ? 'Light bg' : 'Dark bg'}
                        </button>
                        <button
                            type="button"
                            onClick={onClose}
                            className="rounded-lg border border-white/10 px-2 py-1 text-[11px] font-bold text-text"
                        >
                            Close
                        </button>
                    </div>
                </div>
                <div className="relative">
                    <div
                        className={`flex h-[min(50vh,22rem)] items-center justify-center rounded-xl p-6 ring-1 ring-white/10 ${
                            darkBg ? 'bg-gradient-to-br from-zinc-900 via-zinc-800 to-black' : 'bg-white'
                        }`}
                    >
                        <img src={item.src} alt="" className="max-h-full max-w-full object-contain" />
                    </div>
                    {count > 1 && (
                        <>
                            <button
                                type="button"
                                onClick={() => onIndex((safeIndex - 1 + count) % count)}
                                className="absolute left-2 top-1/2 -translate-y-1/2 rounded-full border border-white/15 bg-black/60 p-1.5 text-white"
                                aria-label="Previous logo"
                            >
                                <ChevronLeft className="h-4 w-4" />
                            </button>
                            <button
                                type="button"
                                onClick={() => onIndex((safeIndex + 1) % count)}
                                className="absolute right-2 top-1/2 -translate-y-1/2 rounded-full border border-white/15 bg-black/60 p-1.5 text-white"
                                aria-label="Next logo"
                            >
                                <ChevronRight className="h-4 w-4" />
                            </button>
                        </>
                    )}
                </div>
                {count > 1 && (
                    <div className="flex flex-wrap gap-2">
                        {items.map((it, i) => (
                            <button
                                key={`${it.kind}-${it.candidateKey}-${i}`}
                                type="button"
                                onClick={() => onIndex(i)}
                                className={`rounded-md border bg-white/90 p-1 ${
                                    i === safeIndex ? 'ring-2 ring-plex border-plex/50' : 'ring-1 ring-white/10 border-transparent'
                                }`}
                            >
                                <img src={it.src} alt="" className="h-8 w-[4.5rem] object-contain" />
                            </button>
                        ))}
                    </div>
                )}
                {item.kind === 'candidate' && item.candidateKey && (
                    <div className="flex justify-end">
                        <button
                            type="button"
                            disabled={!canPick}
                            onClick={() => onPick(item.candidateKey)}
                            className="rounded-lg border border-plex/40 bg-plex/15 px-3 py-1.5 text-xs font-bold text-plex disabled:opacity-40"
                            title={canPick ? undefined : 'Wait for the scan to finish to choose a logo'}
                        >
                            {isPicked ? 'Unselect' : 'Use this logo'}
                        </button>
                    </div>
                )}
            </div>
        </div>
    );
};

const defaultFields = (): FillFields => ({
    title: true,
    summary: true,
    originallyAvailableAt: true,
    thumb: true,
});

type LogFilter = 'all' | 'filled' | 'failed' | 'preview' | 'skipped' | 'reverted';
type PreviewFilter = 'all' | 'ok' | 'failed' | 'skipped';

const LOG_PAGE_SIZE = 25;
const CLEARLOGO_PAGE_SIZE = 40;
const HYPHEN_TITLE_PAGE_SIZE = 40;

const reasonLabel = (reason?: string) => {
    switch (String(reason || '')) {
        case 'no-source-data': return 'no metadata from sources';
        case 'no-usable-fields': return 'nothing useful left to write';
        case 'title-source-conflict': return 'title sources disagree';
        case 'already-filled': return 'already filled';
        case 'missing-season-episode': return 'missing season/episode numbers';
        case 'bad-episode-index': return 'bad episode index';
        case 'nothing-to-write': return 'nothing to write';
        default: return reason || '';
    }
};

const SOURCE_LABELS: Record<string, string> = {
    tmdb: 'TMDB', tvdb: 'TVDB', tvmaze: 'TVmaze', trakt: 'Trakt', omdb: 'OMDb',
};

const SOURCE_STATUS_LABELS: Record<string, string> = {
    ok: 'found',
    'ok-by-date': 'found by air date',
    'no-episode': 'episode not listed',
    'no-details': 'no real title or summary yet',
    'no-show': 'show not matched',
    'wrong-date': 'ignored, air date differs',
};

/** "TMDB: no real title or summary yet · TVmaze: found"; sources with no key are left out. */
const sourceReport = (report?: Record<string, string>) => Object.entries(report || {})
    .filter(([, status]) => status !== 'no-key')
    .map(([name, status]) => `${SOURCE_LABELS[name] || name}: ${SOURCE_STATUS_LABELS[status] || status}`)
    .join(' · ');

const statusLabel = (row: FillLogRow) => {
    if (row.unlocked) return 'Unlocked';
    if (row.reverted) return 'Reverted';
    if (row.ok === false) return 'Error';
    if (row.dryRun) return 'Preview';
    if (row.skipped) return 'Left alone';
    return 'Filled';
};

const statusClass = (row: FillLogRow) => {
    if (row.unlocked || row.reverted) return 'text-amber-300';
    if (row.ok === false) return 'text-red-300';
    if (row.dryRun) return 'text-sky-300';
    if (row.skipped) return 'text-orange-300';
    return 'text-green-300';
};

export const MetadataFillPage: React.FC = () => {
    const [status, setStatus] = useState<Status | null>(null);
    const [error, setError] = useState('');
    const [notice, setNotice] = useState('');
    const [loading, setLoading] = useState(true);
    const [query, setQuery] = useState('');
    const [hits, setHits] = useState<ShowHit[]>([]);
    const [searching, setSearching] = useState(false);
    const [fillingKey, setFillingKey] = useState('');
    const [busyToggle, setBusyToggle] = useState('');
    const [scanDryRun, setScanDryRun] = useState(true);
    const [scanBusy, setScanBusy] = useState(false);
    const [clearlogoDryRun, setClearlogoDryRun] = useState(true);
    const [clearlogoBusy, setClearlogoBusy] = useState(false);
    const [clearlogoLibraryKeys, setClearlogoLibraryKeys] = useState<string[]>([]);
    const [clearlogoTableFilter, setClearlogoTableFilter] = useState<ClearlogoTableFilter>('available');
    const [clearlogoPage, setClearlogoPage] = useState(1);
    const [clearlogoRowBusy, setClearlogoRowBusy] = useState('');
    /** Optional per-title clearlogo candidate ratingKey overrides. */
    const [clearlogoPicks, setClearlogoPicks] = useState<Record<string, string>>({});
    const [logoLightbox, setLogoLightbox] = useState<{ row: ClearlogoPreviewRow; index: number } | null>(null);
    const closeLogoLightbox = useCallback(() => setLogoLightbox(null), []);
    const setLogoLightboxIndex = useCallback((index: number) => {
        setLogoLightbox((prev) => (prev ? { ...prev, index } : prev));
    }, []);
    const openLogoLightbox = (row: ClearlogoPreviewRow, kind: LogoLightboxItem['kind'], candidateKey = '') => {
        const items = clearlogoLightboxItems(row);
        const index = items.findIndex((it) => it.kind === kind && (kind !== 'candidate' || it.candidateKey === candidateKey));
        setLogoLightbox({ row, index: Math.max(0, index) });
    };
    const [clearlogoQuery, setClearlogoQuery] = useState('');
    const [clearlogoHits, setClearlogoHits] = useState<ClearlogoTitleHit[]>([]);
    const [clearlogoSearching, setClearlogoSearching] = useState(false);
    const [clearlogoFillBusy, setClearlogoFillBusy] = useState('');
    const [hyphenDryRun, setHyphenDryRun] = useState(true);
    const [hyphenBusy, setHyphenBusy] = useState(false);
    const [hyphenLibraryKeys, setHyphenLibraryKeys] = useState<string[]>([]);
    const [hyphenTableFilter, setHyphenTableFilter] = useState<HyphenTitleTableFilter>('available');
    const [hyphenPage, setHyphenPage] = useState(1);
    const [hyphenRowBusy, setHyphenRowBusy] = useState('');
    const [retryBusy, setRetryBusy] = useState(false);
    const [logFilter, setLogFilter] = useState<LogFilter>('all');
    const [logQuery, setLogQuery] = useState('');
    const [logPage, setLogPage] = useState(1);
    const [previewFilter, setPreviewFilter] = useState<PreviewFilter>('all');
    const [rowBusy, setRowBusy] = useState('');
    const [auditBusy, setAuditBusy] = useState(false);
    const [auditItems, setAuditItems] = useState<AuditItem[]>([]);
    const [bulkBusy, setBulkBusy] = useState('');

    const load = useCallback(async (silent = false) => {
        if (!silent) setLoading(true);
        setError('');
        try {
            const data = await apiFetch('/api/metadata-fill/status');
            const fields = data?.fields && typeof data.fields === 'object'
                ? {
                    title: data.fields.title !== false,
                    summary: data.fields.summary !== false,
                    originallyAvailableAt: data.fields.originallyAvailableAt !== false,
                    thumb: data.fields.thumb !== false,
                }
                : defaultFields();
            const pref = String(data?.sourcePreference || 'auto').toLowerCase();
            setStatus({
                enabled: !!data?.enabled,
                autoImport: data?.autoImport !== false,
                autoRetry: data?.autoRetry !== false,
                autoRefresh: data?.autoRefresh !== false,
                fields,
                sourcePreference: pref === 'tmdb' || pref === 'tvdb' ? pref : 'auto',
                requireTitleAgreement: !!data?.requireTitleAgreement,
                libraryKeys: Array.isArray(data?.libraryKeys) ? data.libraryKeys.map(String) : [],
                libraries: Array.isArray(data?.libraries) ? data.libraries : [],
                clearlogoLibraries: Array.isArray(data?.clearlogoLibraries) ? data.clearlogoLibraries : [],
                movieLibraries: Array.isArray(data?.movieLibraries) ? data.movieLibraries : [],
                librariesError: data?.librariesError ? String(data.librariesError) : null,
                tmdbConfigured: !!data?.tmdbConfigured,
                tvdbConfigured: !!data?.tvdbConfigured,
                tvmazeConfigured: data?.tvmazeConfigured !== false,
                traktConfigured: !!data?.traktConfigured,
                omdbConfigured: !!data?.omdbConfigured,
                log: Array.isArray(data?.log) ? data.log : [],
                retryQueue: Array.isArray(data?.retryQueue) ? data.retryQueue : [],
                scan: data?.scan || null,
                clearlogoScan: data?.clearlogoScan || null,
                hyphenTitleScan: data?.hyphenTitleScan || null,
            });
            if (data?.scan?.dryRun != null) setScanDryRun(!!data.scan.dryRun);
            if (data?.clearlogoScan?.dryRun != null) setClearlogoDryRun(!!data.clearlogoScan.dryRun);
            if (Array.isArray(data?.clearlogoScan?.selectedLibraryKeys)) {
                setClearlogoLibraryKeys(data.clearlogoScan.selectedLibraryKeys.map(String));
            }
            if (data?.hyphenTitleScan?.dryRun != null) setHyphenDryRun(!!data.hyphenTitleScan.dryRun);
            if (Array.isArray(data?.hyphenTitleScan?.selectedLibraryKeys)) {
                setHyphenLibraryKeys(data.hyphenTitleScan.selectedLibraryKeys.map(String));
            }
        } catch (e: any) {
            setError(e?.message || 'Failed to load Metadata Fill');
            if (!silent) setStatus(null);
        } finally {
            if (!silent) setLoading(false);
        }
    }, []);

    useEffect(() => {
        void load();
    }, [load]);

    // inProcess is the live Node flag; disk status alone can be stale after a restart.
    const scanRunning = !!status?.scan?.inProcess;
    const canResume = !scanRunning && !!status?.scan?.cursor && (
        ['interrupted', 'cancelled', 'running'].includes(String(status?.scan?.status || ''))
    );
    const clearlogoRunning = !!status?.clearlogoScan?.inProcess;
    const clearlogoCanResume = !clearlogoRunning && !!status?.clearlogoScan?.cursor && (
        ['interrupted', 'cancelled', 'running'].includes(String(status?.clearlogoScan?.status || ''))
    );
    const hyphenRunning = !!status?.hyphenTitleScan?.inProcess;
    const hyphenCanResume = !hyphenRunning && !!status?.hyphenTitleScan?.cursor && (
        ['interrupted', 'cancelled', 'running'].includes(String(status?.hyphenTitleScan?.status || ''))
    );

    useEffect(() => {
        if (!scanRunning && !clearlogoRunning && !hyphenRunning) return undefined;
        const id = window.setInterval(() => { void load(true); }, 2500);
        return () => window.clearInterval(id);
    }, [scanRunning, clearlogoRunning, hyphenRunning, load]);

    const saveSettings = async (patch: Record<string, unknown>, busyKey = 'settings') => {
        setBusyToggle(busyKey);
        setError('');
        try {
            const data = await apiFetch('/api/metadata-fill/settings', {
                method: 'POST',
                body: JSON.stringify(patch),
            });
            setStatus((prev) => prev ? {
                ...prev,
                enabled: !!data?.enabled,
                autoImport: data?.autoImport !== false,
                autoRetry: data?.autoRetry !== false,
                autoRefresh: data?.autoRefresh !== false,
                fields: data?.fields && typeof data.fields === 'object' ? {
                    title: data.fields.title !== false,
                    summary: data.fields.summary !== false,
                    originallyAvailableAt: data.fields.originallyAvailableAt !== false,
                    thumb: data.fields.thumb !== false,
                } : prev.fields,
                sourcePreference: (data?.sourcePreference === 'tmdb' || data?.sourcePreference === 'tvdb')
                    ? data.sourcePreference
                    : (data?.sourcePreference ? 'auto' : prev.sourcePreference),
                requireTitleAgreement: !!data?.requireTitleAgreement,
                libraryKeys: Array.isArray(data?.libraryKeys) ? data.libraryKeys.map(String) : prev.libraryKeys,
            } : prev);
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Failed to save settings');
        } finally {
            setBusyToggle('');
        }
    };

    const toggleLibraryKey = (key: string) => {
        if (!status) return;
        const set = new Set(status.libraryKeys);
        if (set.has(key)) set.delete(key);
        else set.add(key);
        void saveSettings({ libraryKeys: [...set] }, 'libraries');
    };

    const runSearch = async () => {
        const q = query.trim();
        if (!q) return;
        setSearching(true);
        setError('');
        try {
            const data = await apiFetch(`/api/metadata-fill/search?q=${encodeURIComponent(q)}`);
            setHits(Array.isArray(data?.items) ? data.items : []);
        } catch (e: any) {
            setError(e?.message || 'Search failed');
            setHits([]);
        } finally {
            setSearching(false);
        }
    };

    const fillShow = async (ratingKey: string, dryRun = false) => {
        setFillingKey(`${ratingKey}:${dryRun ? 'preview' : 'fill'}`);
        setError('');
        setNotice('');
        try {
            const result = await apiFetch('/api/metadata-fill/fill-show', {
                method: 'POST',
                body: JSON.stringify({ ratingKey, dryRun }),
            });
            await load(true);
            const still = Array.isArray(result?.stillTba) ? result.stillTba.length : 0;
            if (dryRun) {
                setNotice(`Preview: ${result?.previewed || 0} episode(s) would be filled.`);
            } else if (result?.failed > 0) {
                setError(`Filled ${result.filled || 0}, left alone ${result.skipped || 0}, errors ${result.failed}${still ? `, still TBA ${still}` : ''}.`);
            } else {
                setNotice(`Filled ${result.filled || 0}, left alone ${result.skipped || 0}${still ? `, still TBA ${still}` : ''}.`);
                if (still) setAuditItems(result.stillTba);
            }
        } catch (e: any) {
            setError(e?.message || 'Fill failed');
        } finally {
            setFillingKey('');
        }
    };

    const bulkShow = async (ratingKey: string, mode: 'unlock' | 'revert') => {
        setBulkBusy(`${mode}:${ratingKey}`);
        setError('');
        setNotice('');
        try {
            const result = await apiFetch(`/api/metadata-fill/bulk-${mode}`, {
                method: 'POST',
                body: JSON.stringify({ showRatingKey: ratingKey }),
            });
            await load(true);
            if (mode === 'unlock') {
                setNotice(`Unlocked ${result?.unlocked || 0} episode(s) for this show.`);
            } else {
                setNotice(`Reverted ${result?.reverted || 0} episode(s) for this show.`);
            }
        } catch (e: any) {
            setError(e?.message || `Bulk ${mode} failed`);
        } finally {
            setBulkBusy('');
        }
    };

    const runAudit = async (showRatingKey?: string) => {
        setAuditBusy(true);
        setError('');
        try {
            const result = await apiFetch('/api/metadata-fill/audit', {
                method: 'POST',
                body: JSON.stringify({
                    showRatingKey: showRatingKey || undefined,
                    libraryKeys: status?.libraryKeys?.length ? status.libraryKeys : undefined,
                    limit: 200,
                }),
            });
            const items = Array.isArray(result?.items) ? result.items : [];
            setAuditItems(items);
            setNotice(items.length
                ? `Audit found ${items.length} episode(s) still needing fill${result?.truncated ? ' (truncated)' : ''}.`
                : 'Audit: nothing still TBA in scope.');
        } catch (e: any) {
            setError(e?.message || 'Audit failed');
        } finally {
            setAuditBusy(false);
        }
    };

    const startScan = async (resume = false) => {
        setScanBusy(true);
        setError('');
        setNotice('');
        try {
            await apiFetch('/api/metadata-fill/scan/start', {
                method: 'POST',
                body: JSON.stringify({ dryRun: scanDryRun, resume }),
            });
            setNotice(resume
                ? 'Resumed library scan.'
                : (scanDryRun ? 'Library preview scan started.' : 'Library fill scan started.'));
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Failed to start scan');
        } finally {
            setScanBusy(false);
        }
    };

    const cancelScan = async () => {
        setScanBusy(true);
        setError('');
        try {
            await apiFetch('/api/metadata-fill/scan/cancel', { method: 'POST', body: '{}' });
            setNotice('Cancel requested. Scan will stop after the current episode.');
            setStatus((prev) => (prev?.scan ? {
                ...prev,
                scan: { ...prev.scan, cancelRequested: true },
            } : prev));
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Failed to cancel scan');
        } finally {
            setScanBusy(false);
        }
    };

    const applyPreview = async () => {
        setScanBusy(true);
        setError('');
        try {
            const result = await apiFetch('/api/metadata-fill/scan/apply', {
                method: 'POST',
                body: JSON.stringify({}),
            });
            setNotice(`Applied ${result?.applied || 0} previewed fill(s).`);
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Failed to apply preview');
        } finally {
            setScanBusy(false);
        }
    };

    const toggleClearlogoLibraryKey = (key: string) => {
        setClearlogoLibraryKeys((prev) => {
            const set = new Set(prev);
            if (set.has(key)) set.delete(key);
            else set.add(key);
            return [...set];
        });
    };

    const startClearlogoScan = async (resume = false) => {
        setClearlogoBusy(true);
        setError('');
        setNotice('');
        try {
            await apiFetch('/api/metadata-fill/clearlogos/scan/start', {
                method: 'POST',
                body: JSON.stringify({
                    dryRun: clearlogoDryRun,
                    resume,
                    libraryKeys: clearlogoLibraryKeys.length ? clearlogoLibraryKeys : null,
                }),
            });
            setNotice(resume
                ? 'Resumed clearlogo scan.'
                : (clearlogoDryRun ? 'Clearlogo coverage scan started (dry-run).' : 'Clearlogo scan started (will apply available logos).'));
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Failed to start clearlogo scan');
        } finally {
            setClearlogoBusy(false);
        }
    };

    const cancelClearlogoScan = async () => {
        setClearlogoBusy(true);
        setError('');
        try {
            await apiFetch('/api/metadata-fill/clearlogos/scan/cancel', { method: 'POST', body: '{}' });
            setNotice('Cancel requested. Clearlogo scan will stop after the current title.');
            setStatus((prev) => (prev?.clearlogoScan ? {
                ...prev,
                clearlogoScan: { ...prev.clearlogoScan, cancelRequested: true },
            } : prev));
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Failed to cancel clearlogo scan');
        } finally {
            setClearlogoBusy(false);
        }
    };

    const toggleClearlogoPick = (titleKey: string, candidateKey: string) => {
        const key = String(titleKey || '');
        const cand = String(candidateKey || '').trim();
        if (!key || !cand) return;
        setClearlogoPicks((prev) => {
            if (prev[key] === cand) {
                const next = { ...prev };
                delete next[key];
                return next;
            }
            return { ...prev, [key]: cand };
        });
    };

    const applyClearlogos = async (ratingKeys?: string[]) => {
        const busyKey = ratingKeys?.length === 1 ? `apply:${ratingKeys[0]}` : 'apply-all';
        if (ratingKeys?.length === 1) setClearlogoRowBusy(busyKey);
        else setClearlogoBusy(true);
        setError('');
        setNotice('');
        try {
            const keys = ratingKeys?.length ? ratingKeys : undefined;
            const candidates = Object.fromEntries(
                Object.entries(clearlogoPicks).filter(([titleKey]) => (
                    !keys || keys.includes(titleKey)
                )),
            );
            const result = await apiFetch('/api/metadata-fill/clearlogos/scan/apply', {
                method: 'POST',
                body: JSON.stringify({
                    ratingKeys: keys,
                    candidates: Object.keys(candidates).length ? candidates : undefined,
                }),
            });
            setNotice(`Applied ${result?.applied || 0} clearlogo(s)${result?.failed ? `, ${result.failed} failed` : ''}.`);
            if (keys?.length) {
                setClearlogoPicks((prev) => {
                    const next = { ...prev };
                    for (const k of keys) delete next[k];
                    return next;
                });
            } else {
                setClearlogoPicks({});
            }
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Failed to apply clearlogos');
        } finally {
            setClearlogoBusy(false);
            setClearlogoRowBusy('');
        }
    };

    const runClearlogoSearch = async () => {
        const q = clearlogoQuery.trim();
        if (!q) return;
        setClearlogoSearching(true);
        setError('');
        try {
            const data = await apiFetch(
                `/api/metadata-fill/search?q=${encodeURIComponent(q)}&types=movie,show`,
            );
            setClearlogoHits(Array.isArray(data?.items) ? data.items : []);
        } catch (e: any) {
            setError(e?.message || 'Clearlogo title search failed');
            setClearlogoHits([]);
        } finally {
            setClearlogoSearching(false);
        }
    };

    const fillClearlogoTitle = async (ratingKey: string, dryRun = false) => {
        const busy = `${ratingKey}:${dryRun ? 'preview' : 'fill'}`;
        setClearlogoFillBusy(busy);
        setError('');
        setNotice('');
        try {
            const result = await apiFetch('/api/metadata-fill/clearlogos/fill', {
                method: 'POST',
                body: JSON.stringify({ ratingKey, dryRun }),
            });
            if (dryRun) {
                const statusLabel = String(result?.status || 'none');
                if (statusLabel === 'hasLogo') {
                    setNotice(`Preview: ${result?.title || 'Title'} already has a clearlogo.`);
                } else if (statusLabel === 'available') {
                    setNotice(`Preview: Plex has a clearlogo candidate for ${result?.title || 'title'} (not applied).`);
                } else if (statusLabel === 'external') {
                    setNotice(`Preview: TMDB PNG clearlogo available for ${result?.title || 'title'} (not applied).`);
                } else {
                    setNotice(`Preview: no clearlogo for ${result?.title || 'title'} (Plex or TMDB PNG).`);
                }
            } else if (result?.skipped) {
                setNotice(`Skipped ${result?.title || 'title'}: ${result?.reason || result?.status || 'nothing to do'}.`);
            } else if (result?.status === 'applied') {
                const via = result?.source === 'tmdb' ? 'TMDB PNG upload' : 'Plex candidate';
                setNotice(`Applied clearlogo for ${result?.title || 'title'} via ${via}.`);
            } else {
                setNotice(`Clearlogo fill finished (${result?.status || 'done'}).`);
            }
        } catch (e: any) {
            setError(e?.message || 'Clearlogo fill failed');
        } finally {
            setClearlogoFillBusy('');
        }
    };

    const toggleHyphenLibraryKey = (key: string) => {
        setHyphenLibraryKeys((prev) => {
            if (prev.includes(key)) return prev.filter((k) => k !== key);
            return [...prev, key];
        });
    };

    const startHyphenTitleScan = async (resume = false) => {
        setHyphenBusy(true);
        setError('');
        setNotice('');
        try {
            await apiFetch('/api/metadata-fill/hyphen-titles/scan/start', {
                method: 'POST',
                body: JSON.stringify({
                    dryRun: hyphenDryRun,
                    resume,
                    libraryKeys: hyphenLibraryKeys.length ? hyphenLibraryKeys : null,
                }),
            });
            setNotice(resume
                ? 'Resumed hyphen title scan.'
                : (hyphenDryRun
                    ? 'Hyphen title scan started (dry-run).'
                    : 'Hyphen title scan started (will lock matching TMDB titles).'));
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Failed to start hyphen title scan');
        } finally {
            setHyphenBusy(false);
        }
    };

    const cancelHyphenTitleScan = async () => {
        setHyphenBusy(true);
        setError('');
        try {
            await apiFetch('/api/metadata-fill/hyphen-titles/scan/cancel', { method: 'POST', body: '{}' });
            setNotice('Cancel requested. Hyphen title scan will stop after the current movie.');
            setStatus((prev) => (prev?.hyphenTitleScan ? {
                ...prev,
                hyphenTitleScan: { ...prev.hyphenTitleScan, cancelRequested: true },
            } : prev));
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Failed to cancel hyphen title scan');
        } finally {
            setHyphenBusy(false);
        }
    };

    const applyHyphenTitles = async (ratingKeys?: string[]) => {
        if (ratingKeys?.length === 1) setHyphenRowBusy(`hyphen:${ratingKeys[0]}`);
        else setHyphenBusy(true);
        setError('');
        setNotice('');
        try {
            const result = await apiFetch('/api/metadata-fill/hyphen-titles/scan/apply', {
                method: 'POST',
                body: JSON.stringify({ ratingKeys: ratingKeys || null }),
            });
            setNotice(`Applied ${result?.applied || 0} hyphen title(s)${result?.failed ? `, ${result.failed} failed` : ''}.`);
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Failed to apply hyphen titles');
        } finally {
            setHyphenBusy(false);
            setHyphenRowBusy('');
        }
    };

    const processRetries = async () => {
        setRetryBusy(true);
        setError('');
        try {
            const result = await apiFetch('/api/metadata-fill/retry/process', {
                method: 'POST',
                body: JSON.stringify({ limit: 15 }),
            });
            setNotice(`Retry: ${result?.removed || 0} resolved, ${result?.remaining ?? '?'} remaining.`);
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Retry failed');
        } finally {
            setRetryBusy(false);
        }
    };

    const clearRetries = async () => {
        setRetryBusy(true);
        try {
            await apiFetch('/api/metadata-fill/retry/clear', { method: 'POST', body: '{}' });
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Failed to clear retry queue');
        } finally {
            setRetryBusy(false);
        }
    };

    const revertRow = async (row: FillLogRow) => {
        const key = row.id || row.ratingKey || '';
        setRowBusy(`revert:${key}`);
        setError('');
        try {
            const result = await apiFetch('/api/metadata-fill/revert', {
                method: 'POST',
                body: JSON.stringify({ logId: row.id, ratingKey: row.ratingKey, unlock: true }),
            });
            if (result?.ok === false) setError(result?.reason || 'Revert failed');
            else setNotice('Reverted and unlocked episode fields.');
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Revert failed');
        } finally {
            setRowBusy('');
        }
    };

    const unlockRow = async (row: FillLogRow) => {
        if (!row.ratingKey) return;
        setRowBusy(`unlock:${row.ratingKey}`);
        setError('');
        try {
            await apiFetch('/api/metadata-fill/unlock', {
                method: 'POST',
                body: JSON.stringify({ ratingKey: row.ratingKey }),
            });
            setNotice('Unlocked episode fields in Plex.');
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Unlock failed');
        } finally {
            setRowBusy('');
        }
    };

    const retryRow = async (row: FillLogRow) => {
        if (!row.ratingKey) return;
        setRowBusy(`retry:${row.ratingKey}`);
        setError('');
        try {
            await apiFetch(
                row.kind === 'clearlogo' ? '/api/metadata-fill/clearlogos/fill' : '/api/metadata-fill/fill-episode',
                {
                    method: 'POST',
                    body: JSON.stringify(row.kind === 'clearlogo'
                        ? { ratingKey: row.ratingKey, dryRun: false }
                        : { ratingKey: row.ratingKey }),
                },
            );
            await load(true);
        } catch (e: any) {
            setError(e?.message || 'Retry fill failed');
        } finally {
            setRowBusy('');
        }
    };

    const filteredLog = useMemo(() => {
        let rows = status?.log || [];
        if (logFilter === 'failed') rows = rows.filter((r) => r.ok === false);
        else if (logFilter === 'filled') {
            rows = rows.filter((r) => r.ok && !r.skipped && !r.dryRun && !r.reverted && !r.unlocked);
        } else if (logFilter === 'preview') rows = rows.filter((r) => r.dryRun);
        else if (logFilter === 'skipped') rows = rows.filter((r) => r.skipped);
        else if (logFilter === 'reverted') rows = rows.filter((r) => r.reverted || r.unlocked);
        const q = logQuery.trim().toLowerCase();
        if (q) {
            rows = rows.filter((r) => {
                const hay = [r.showTitle, r.title, r.reason, r.source, r.ratingKey]
                    .map((x) => String(x || '').toLowerCase())
                    .join(' ');
                return hay.includes(q);
            });
        }
        return rows;
    }, [status?.log, logFilter, logQuery]);

    const logPageCount = Math.max(1, Math.ceil(filteredLog.length / LOG_PAGE_SIZE));
    const safeLogPage = Math.min(logPage, logPageCount);
    const pagedLog = useMemo(() => {
        const start = (safeLogPage - 1) * LOG_PAGE_SIZE;
        return filteredLog.slice(start, start + LOG_PAGE_SIZE);
    }, [filteredLog, safeLogPage]);

    useEffect(() => {
        setLogPage(1);
    }, [logFilter, logQuery]);

    useEffect(() => {
        if (logPage > logPageCount) setLogPage(logPageCount);
    }, [logPage, logPageCount]);

    const scan = status?.scan;
    const clearlogoScan = status?.clearlogoScan;
    const filteredPreview = useMemo(() => {
        const rows = scan?.preview || [];
        if (previewFilter === 'failed') return rows.filter((r) => r.ok === false);
        if (previewFilter === 'skipped') return rows.filter((r) => r.skipped);
        if (previewFilter === 'ok') return rows.filter((r) => r.ok !== false && !r.skipped);
        return rows;
    }, [scan?.preview, previewFilter]);
    const stats = scan?.stats;
    const clearlogoStats = clearlogoScan?.stats;
    const clearlogoCounts = useMemo(() => {
        const rows = clearlogoScan?.preview || [];
        let available = 0;
        let externalAvailable = 0;
        let hasLogo = 0;
        let none = 0;
        for (const row of rows) {
            if (row.status === 'available' && !row.applied) available += 1;
            else if (row.status === 'externalAvailable' && !row.applied) externalAvailable += 1;
            else if (row.status === 'hasLogo' || row.status === 'applied' || row.hasLogoApplied || row.applied) hasLogo += 1;
            else if (row.status === 'none') none += 1;
        }
        return { available, externalAvailable, hasLogo, none, all: rows.length };
    }, [clearlogoScan?.preview]);
    const clearlogoTableRows = useMemo(() => {
        const rows = clearlogoScan?.preview || [];
        return rows.filter((row) => {
            const isAvailable = row.status === 'available' && !row.applied;
            const isExternal = row.status === 'externalAvailable' && !row.applied;
            const isSet = row.status === 'hasLogo' || row.status === 'applied' || !!row.hasLogoApplied || !!row.applied;
            const isNone = row.status === 'none';
            if (clearlogoTableFilter === 'available') return isAvailable || row.status === 'failed';
            if (clearlogoTableFilter === 'externalAvailable') return isExternal;
            if (clearlogoTableFilter === 'hasLogo') return isSet;
            if (clearlogoTableFilter === 'none') return isNone;
            return true;
        });
    }, [clearlogoScan?.preview, clearlogoTableFilter]);
    const clearlogoPageCount = Math.max(1, Math.ceil(clearlogoTableRows.length / CLEARLOGO_PAGE_SIZE));
    const safeClearlogoPage = Math.min(clearlogoPage, clearlogoPageCount);
    const pagedClearlogoRows = useMemo(() => {
        const start = (safeClearlogoPage - 1) * CLEARLOGO_PAGE_SIZE;
        return clearlogoTableRows.slice(start, start + CLEARLOGO_PAGE_SIZE);
    }, [clearlogoTableRows, safeClearlogoPage]);
    useEffect(() => {
        setClearlogoPage(1);
    }, [clearlogoTableFilter, clearlogoScan?.updatedAt, clearlogoScan?.finishedAt]);
    useEffect(() => {
        if (clearlogoPage > clearlogoPageCount) setClearlogoPage(clearlogoPageCount);
    }, [clearlogoPage, clearlogoPageCount]);
    // Prefer full scan stats — preview used to be capped at 500 and under-counted Apply all.
    const clearlogoAvailableCount = Math.max(
        clearlogoCounts.available,
        Number(clearlogoStats?.available) || 0,
    );
    const clearlogoExternalCount = Math.max(
        clearlogoCounts.externalAvailable,
        Number(clearlogoStats?.externalAvailable) || 0,
    );
    const clearlogoApplyAllCount = clearlogoAvailableCount + clearlogoExternalCount;

    const hyphenScan = status?.hyphenTitleScan;
    const hyphenStats = hyphenScan?.stats;
    const hyphenCounts = useMemo(() => {
        const rows = hyphenScan?.preview || [];
        let available = 0;
        let matched = 0;
        for (const row of rows) {
            if (row.status === 'available' && !row.applied) available += 1;
            else if (row.status === 'matched' || row.status === 'applied' || row.applied) matched += 1;
        }
        return { available, matched, all: rows.length };
    }, [hyphenScan?.preview]);
    const hyphenTableRows = useMemo(() => {
        const rows = hyphenScan?.preview || [];
        return rows.filter((row) => {
            const isAvailable = (row.status === 'available' || row.status === 'failed') && !row.applied;
            const isMatched = row.status === 'matched' || row.status === 'applied' || !!row.applied;
            if (hyphenTableFilter === 'available') return isAvailable;
            if (hyphenTableFilter === 'matched') return isMatched;
            return true;
        });
    }, [hyphenScan?.preview, hyphenTableFilter]);
    const hyphenPageCount = Math.max(1, Math.ceil(hyphenTableRows.length / HYPHEN_TITLE_PAGE_SIZE));
    const safeHyphenPage = Math.min(hyphenPage, hyphenPageCount);
    const pagedHyphenRows = useMemo(() => {
        const start = (safeHyphenPage - 1) * HYPHEN_TITLE_PAGE_SIZE;
        return hyphenTableRows.slice(start, start + HYPHEN_TITLE_PAGE_SIZE);
    }, [hyphenTableRows, safeHyphenPage]);
    useEffect(() => {
        setHyphenPage(1);
    }, [hyphenTableFilter, hyphenScan?.updatedAt, hyphenScan?.finishedAt]);
    useEffect(() => {
        if (hyphenPage > hyphenPageCount) setHyphenPage(hyphenPageCount);
    }, [hyphenPage, hyphenPageCount]);
    const hyphenAvailableCount = Math.max(
        hyphenCounts.available,
        Number(hyphenStats?.available) || 0,
    );

    return (
        <DashboardPageShell>
            <DashboardHero
                accent="plex"
                eyebrow="Metadata Fill"
                title="Fill TBA episode metadata from TMDB, TVDB, TVmaze, Trakt, and OMDb"
                description="When Plex is slow to scrape, write locked title, summary, and air date on Sonarr On Import, per show, or via a resumable library scan. Preview first, then apply; revert or unlock anytime. Also compare movie titles to TMDB when hyphens are involved."
                icon={<Wand2 className="h-5 w-5" />}
                secondaryBlob
                actions={(
                    <button
                        type="button"
                        onClick={() => { void load(); }}
                        className="inline-flex items-center gap-2 rounded-xl border border-white/10 bg-white/5 px-3 py-2 text-sm font-semibold text-text hover:bg-white/10"
                    >
                        <RefreshCw className={`h-4 w-4 ${loading ? 'animate-spin' : ''}`} />
                        Refresh
                    </button>
                )}
            />

            {error && <p className="mt-4 text-sm text-red-300/90">{error}</p>}
            {notice && !error && <p className="mt-4 text-sm text-green-300/90">{notice}</p>}

            <div className="mt-6 grid gap-4 md:grid-cols-2">
                <section className="rounded-2xl border border-white/10 bg-background/40 p-4 space-y-3">
                    <h2 className="text-sm font-bold uppercase tracking-wider text-muted">Settings</h2>
                    <label className="flex items-center justify-between gap-3 text-sm text-text">
                        <span>Enable Metadata Fill</span>
                        <input
                            type="checkbox"
                            checked={!!status?.enabled}
                            disabled={!!busyToggle || loading}
                            onChange={(e) => { void saveSettings({ enabled: e.target.checked }, 'enabled'); }}
                        />
                    </label>
                    <label className="flex items-center justify-between gap-3 text-sm text-text">
                        <span>Auto-fill on Sonarr On Import</span>
                        <input
                            type="checkbox"
                            checked={status?.autoImport !== false}
                            disabled={!status?.enabled || !!busyToggle || loading}
                            onChange={(e) => { void saveSettings({ autoImport: e.target.checked }, 'auto'); }}
                        />
                    </label>
                    {([
                        ['autoRetry', 'Retry unfinished episodes for 14 days'],
                        ['autoRefresh', 'Improve recent fills for 14 days'],
                    ] as const).map(([field, label]) => (
                        <label key={field} className="flex items-center justify-between gap-3 text-sm text-text">
                            <span>{label}</span>
                            <input
                                type="checkbox"
                                checked={status?.[field] !== false}
                                disabled={!status?.enabled || !!busyToggle || loading}
                                onChange={(e) => { void saveSettings({ [field]: e.target.checked }, field); }}
                            />
                        </label>
                    ))}
                    <div className="pt-1 space-y-2">
                        <p className="text-[11px] font-bold uppercase tracking-wider text-muted">Write fields</p>
                        {([
                            ['title', 'Title'],
                            ['summary', 'Summary'],
                            ['originallyAvailableAt', 'Air date'],
                            ['thumb', 'Title card (when missing)'],
                        ] as const).map(([key, label]) => (
                            <label key={key} className="flex items-center justify-between gap-3 text-sm text-text">
                                <span>{label}</span>
                                <input
                                    type="checkbox"
                                    checked={status?.fields?.[key] !== false}
                                    disabled={!status?.enabled || !!busyToggle}
                                    onChange={(e) => {
                                        void saveSettings({
                                            fields: {
                                                ...(status?.fields || defaultFields()),
                                                [key]: e.target.checked,
                                            },
                                        }, 'fields');
                                    }}
                                />
                            </label>
                        ))}
                    </div>
                    <label className="flex flex-col gap-1 text-sm text-text">
                        <span className="text-[11px] font-bold uppercase tracking-wider text-muted">Source preference</span>
                        <select
                            className="rounded-xl border border-white/10 bg-black/20 px-3 py-2 text-sm"
                            value={status?.sourcePreference || 'auto'}
                            disabled={!status?.enabled || !!busyToggle}
                            onChange={(e) => {
                                void saveSettings({ sourcePreference: e.target.value }, 'source');
                            }}
                        >
                            <option value="auto">Auto (TMDB → TVDB → TVmaze → Trakt → OMDb)</option>
                            <option value="tmdb">Prefer TMDB</option>
                            <option value="tvdb">Prefer TVDB</option>
                        </select>
                    </label>
                    <label className="flex items-center justify-between gap-3 text-sm text-text">
                        <span>Skip title when sources disagree</span>
                        <input
                            type="checkbox"
                            checked={!!status?.requireTitleAgreement}
                            disabled={!status?.enabled || !!busyToggle}
                            onChange={(e) => {
                                void saveSettings({ requireTitleAgreement: e.target.checked }, 'agree');
                            }}
                        />
                    </label>
                    <p className="text-xs text-muted">
                        Sources: TMDB {status?.tmdbConfigured ? 'ready' : 'missing key'}
                        {' · '}TVDB {status?.tvdbConfigured ? 'ready' : 'missing key'}
                        {' · '}TVmaze {status?.tvmazeConfigured !== false ? 'ready (no key)' : 'off'}
                        {' · '}Trakt {status?.traktConfigured ? 'ready' : 'optional'}
                        {' · '}OMDb {status?.omdbConfigured ? 'ready' : 'optional'}
                    </p>
                    {([
                        ['traktClientId', 'Trakt client ID', !!status?.traktConfigured],
                        ['omdbApiKey', 'OMDb API key', !!status?.omdbConfigured],
                    ] as const).map(([field, label, saved]) => (
                        <label key={field} className="flex flex-col gap-1 text-sm text-text">
                            <span className="text-[11px] font-bold uppercase tracking-wider text-muted">{label}</span>
                            <input
                                type="password"
                                autoComplete="off"
                                className="rounded-xl border border-white/10 bg-black/20 px-3 py-2 text-sm"
                                placeholder={saved ? 'Saved (type to replace)' : 'Optional, saves when you leave the box'}
                                disabled={!status?.enabled}
                                onBlur={(e) => {
                                    const value = e.target.value.trim();
                                    if (!value) return;
                                    e.target.value = '';
                                    void saveSettings({ [field]: value }, field);
                                }}
                            />
                        </label>
                    ))}
                </section>

                <section className="rounded-2xl border border-white/10 bg-background/40 p-4 space-y-3">
                    <h2 className="text-sm font-bold uppercase tracking-wider text-muted">Fill this show</h2>
                    <div className="flex gap-2">
                        <input
                            type="search"
                            value={query}
                            onChange={(e) => setQuery(e.target.value)}
                            onKeyDown={(e) => {
                                if (e.key === 'Enter') void runSearch();
                            }}
                            placeholder="Search Plex shows…"
                            disabled={!status?.enabled}
                            className="min-w-0 flex-1 rounded-xl border border-white/10 bg-black/20 px-3 py-2 text-sm text-text"
                        />
                        <button
                            type="button"
                            disabled={!status?.enabled || searching || !query.trim()}
                            onClick={() => { void runSearch(); }}
                            className="inline-flex items-center gap-2 rounded-xl bg-plex px-3 py-2 text-sm font-bold text-background disabled:opacity-40"
                        >
                            {searching ? <Loader2 className="h-4 w-4 animate-spin" /> : <Search className="h-4 w-4" />}
                            Search
                        </button>
                    </div>
                    <ul className="space-y-2 max-h-64 overflow-auto">
                        {hits.map((hit) => (
                            <li
                                key={hit.ratingKey}
                                className="flex items-center justify-between gap-2 rounded-xl border border-white/5 bg-white/[0.03] px-3 py-2"
                            >
                                <div className="min-w-0">
                                    <p className="truncate text-sm font-semibold text-text">
                                        {hit.title}{hit.year ? ` (${hit.year})` : ''}
                                    </p>
                                    <p className="text-[11px] text-muted truncate">
                                        TMDB {hit.tmdbId || '-'} · TVDB {hit.tvdbId || '-'}
                                    </p>
                                </div>
                                <div className="flex shrink-0 flex-wrap justify-end gap-1.5">
                                    <button
                                        type="button"
                                        disabled={!!fillingKey || !!bulkBusy}
                                        onClick={() => { void fillShow(hit.ratingKey, true); }}
                                        className="rounded-lg border border-white/15 px-2 py-1.5 text-[11px] font-bold text-muted"
                                    >
                                        {fillingKey === `${hit.ratingKey}:preview` ? (
                                            <Loader2 className="h-3.5 w-3.5 animate-spin" />
                                        ) : 'Preview'}
                                    </button>
                                    <button
                                        type="button"
                                        disabled={!!fillingKey || !!bulkBusy}
                                        onClick={() => { void fillShow(hit.ratingKey, false); }}
                                        className="rounded-lg border border-plex/40 bg-plex/15 px-2.5 py-1.5 text-xs font-bold text-plex"
                                    >
                                        {fillingKey === `${hit.ratingKey}:fill` ? (
                                            <Loader2 className="h-3.5 w-3.5 animate-spin" />
                                        ) : 'Fill'}
                                    </button>
                                    <button
                                        type="button"
                                        disabled={!!bulkBusy || !status?.enabled}
                                        onClick={() => { void bulkShow(hit.ratingKey, 'unlock'); }}
                                        className="rounded-lg border border-white/15 px-2 py-1.5 text-[11px] font-bold text-muted"
                                        title="Unlock all filled fields for this show"
                                    >
                                        {bulkBusy === `unlock:${hit.ratingKey}` ? '…' : 'Unlock'}
                                    </button>
                                    <button
                                        type="button"
                                        disabled={!!bulkBusy || !status?.enabled}
                                        onClick={() => { void bulkShow(hit.ratingKey, 'revert'); }}
                                        className="rounded-lg border border-amber-400/30 px-2 py-1.5 text-[11px] font-bold text-amber-300"
                                        title="Revert Metadata Fill writes for this show"
                                    >
                                        {bulkBusy === `revert:${hit.ratingKey}` ? '…' : 'Revert'}
                                    </button>
                                </div>
                            </li>
                        ))}
                        {!hits.length && !searching && (
                            <li className="text-xs text-muted">Search a show to preview or fill TBA / empty episodes.</li>
                        )}
                    </ul>
                </section>
            </div>

            <section className="mt-6 rounded-2xl border border-white/10 bg-background/40 p-4 space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-3">
                    <h2 className="text-sm font-bold uppercase tracking-wider text-muted">Library-wide scan</h2>
                    <label className="flex items-center gap-2 text-xs text-text">
                        <input
                            type="checkbox"
                            checked={scanDryRun}
                            disabled={scanRunning || !status?.enabled}
                            onChange={(e) => setScanDryRun(e.target.checked)}
                        />
                        Dry-run / preview only
                    </label>
                </div>
                <p className="text-xs text-muted">
                    Manual start. Walks selected TV libraries (or all if none selected).
                    If interrupted, Resume continues from the last show/episode.
                    Prefer dry-run first, then Apply preview.
                </p>
                {(status?.libraries?.length || 0) > 0 ? (
                    <div className="flex flex-wrap gap-2">
                        {status?.libraries?.map((lib) => {
                            const selected = !status.libraryKeys.length || status.libraryKeys.includes(String(lib.key));
                            const explicitlyOn = status.libraryKeys.includes(String(lib.key));
                            return (
                                <button
                                    key={lib.key}
                                    type="button"
                                    disabled={!status?.enabled || !!busyToggle || scanRunning}
                                    onClick={() => { toggleLibraryKey(String(lib.key)); }}
                                    className={`rounded-lg px-2.5 py-1.5 text-[11px] font-bold ${
                                        (status.libraryKeys.length ? explicitlyOn : selected)
                                            ? 'border border-plex/40 bg-plex/15 text-plex'
                                            : 'border border-white/10 text-muted'
                                    }`}
                                    title={status.libraryKeys.length ? 'Toggle library in scan scope' : 'Click to limit scan to selected libraries'}
                                >
                                    {lib.title}
                                </button>
                            );
                        })}
                        {(status?.libraryKeys?.length || 0) > 0 && (
                            <button
                                type="button"
                                disabled={!!busyToggle || scanRunning}
                                onClick={() => { void saveSettings({ libraryKeys: [] }, 'libraries'); }}
                                className="rounded-lg border border-white/10 px-2.5 py-1.5 text-[11px] font-semibold text-muted"
                            >
                                Clear (scan all)
                            </button>
                        )}
                    </div>
                ) : (
                    <div className="flex flex-wrap items-center gap-2 rounded-xl border border-amber-400/25 bg-amber-400/5 px-3 py-2 text-xs text-amber-100">
                        <span className="min-w-0 flex-1">
                            {status?.librariesError
                                ? `Could not load TV libraries from Plex: ${status.librariesError}`
                                : 'No TV libraries loaded from Plex yet.'}
                        </span>
                        <button
                            type="button"
                            disabled={loading || !!busyToggle}
                            onClick={() => { void load(); }}
                            className="rounded-lg border border-amber-400/40 px-2.5 py-1 text-[11px] font-bold text-amber-200 disabled:opacity-40"
                        >
                            Retry
                        </button>
                    </div>
                )}
                <div className="flex flex-wrap gap-2">
                    <button
                        type="button"
                        disabled={!status?.enabled || scanBusy || scanRunning}
                        onClick={() => { void startScan(false); }}
                        className="inline-flex items-center gap-2 rounded-xl bg-plex px-3 py-2 text-sm font-bold text-background disabled:opacity-40"
                    >
                        {scanBusy && !scanRunning ? <Loader2 className="h-4 w-4 animate-spin" /> : <Play className="h-4 w-4" />}
                        {scanDryRun ? 'Start preview scan' : 'Start fill scan'}
                    </button>
                    {canResume && (
                        <button
                            type="button"
                            disabled={!status?.enabled || scanBusy || scanRunning}
                            onClick={() => { void startScan(true); }}
                            className="inline-flex items-center gap-2 rounded-xl border border-white/15 px-3 py-2 text-sm font-semibold text-text disabled:opacity-40"
                        >
                            Resume
                        </button>
                    )}
                    {scanRunning && (
                        <button
                            type="button"
                            disabled={scanBusy || !!scan?.cancelRequested}
                            onClick={() => { void cancelScan(); }}
                            className="inline-flex items-center gap-2 rounded-xl border border-red-400/40 px-3 py-2 text-sm font-semibold text-red-300 disabled:opacity-50"
                        >
                            <Square className="h-3.5 w-3.5" />
                            {scan?.cancelRequested ? 'Cancelling…' : 'Cancel'}
                        </button>
                    )}
                    {(scan?.preview?.length || 0) > 0 && !scanRunning && (
                        <button
                            type="button"
                            disabled={!status?.enabled || scanBusy}
                            onClick={() => { void applyPreview(); }}
                            className="inline-flex items-center gap-2 rounded-xl border border-plex/40 bg-plex/15 px-3 py-2 text-sm font-bold text-plex disabled:opacity-40"
                        >
                            Apply preview ({scan?.preview?.length})
                        </button>
                    )}
                </div>
                {scan && (
                    <div className="rounded-xl border border-white/5 bg-white/[0.03] px-3 py-2 text-xs text-muted space-y-1">
                        <p>
                            Status: <span className="text-text font-semibold">{scan.status || 'idle'}</span>
                            {scan.dryRun ? ' · dry-run' : ' · write'}
                            {scan.cancelRequested && scanRunning ? ' · cancelling' : ''}
                            {scan.error ? ` · ${scan.error}` : ''}
                        </p>
                        <p>
                            Scanned {stats?.scanned || 0}
                            {' · '}need fill {stats?.needingFill || 0}
                            {' · '}previewed {stats?.previewed || 0}
                            {' · '}filled {stats?.filled || 0}
                            {' · '}left alone {stats?.skipped || 0}
                            {' · '}errors {stats?.failed || 0}
                        </p>
                        {(scan.cursor?.libraryTitle || scan.cursor?.showTitle) && (
                            <p>
                                Cursor: {scan.cursor.libraryTitle || 'Library'}
                                {scan.cursor.showTitle ? ` → ${scan.cursor.showTitle}` : ''}
                            </p>
                        )}
                    </div>
                )}
                {(scan?.preview?.length || 0) > 0 && (
                    <div className="space-y-2">
                        <div className="flex flex-wrap gap-2">
                            {([
                                ['all', 'All', (stats?.previewed || 0) + (stats?.skipped || 0) + (stats?.failed || 0)],
                                ['skipped', 'Left alone', stats?.skipped || 0],
                                ['failed', 'Errors', stats?.failed || 0],
                                ['ok', 'Would fill', stats?.previewed || 0],
                            ] as Array<[PreviewFilter, string, number]>).map(([key, label, count]) => (
                                <button
                                    key={key}
                                    type="button"
                                    onClick={() => setPreviewFilter(key)}
                                    className={`rounded-lg px-2 py-1 text-[11px] font-bold ${
                                        previewFilter === key
                                            ? 'bg-plex/20 text-plex'
                                            : 'border border-white/10 text-muted'
                                    }`}
                                >
                                    {label} ({count})
                                </button>
                            ))}
                        </div>
                        <ul className="max-h-56 space-y-1.5 overflow-auto text-xs">
                            {filteredPreview.slice(-40).reverse().map((row, index) => (
                                <li
                                    key={`${row.ratingKey || 'row'}-${index}`}
                                    className={`rounded-lg border px-2.5 py-1.5 ${
                                        row.ok === false
                                            ? 'border-red-400/25 text-red-200'
                                            : row.skipped
                                                ? 'border-orange-400/20 text-text'
                                                : 'border-white/5 text-text'
                                    }`}
                                >
                                    <span className="font-semibold">
                                        {row.ok === false ? (
                                            <span className="text-red-300">Error · </span>
                                        ) : row.skipped ? (
                                            <span className="text-orange-300">Left alone · </span>
                                        ) : null}
                                        {row.showTitle}
                                        {row.seasonNumber != null && row.episodeNumber != null
                                            ? ` S${String(row.seasonNumber).padStart(2, '0')}E${String(row.episodeNumber).padStart(2, '0')}`
                                            : ''}
                                    </span>
                                    {row.title ? ` → ${row.title}` : ''}
                                    {row.airDate ? ` · ${row.airDate}` : ''}
                                    {row.sources?.length ? ` · ${row.sources.join('+')}` : ''}
                                    {row.reason ? ` · ${reasonLabel(row.reason)}` : ''}
                                </li>
                            ))}
                            {!filteredPreview.length && (
                                <li className="text-muted">No matching preview rows in the recent window.</li>
                            )}
                        </ul>
                    </div>
                )}
            </section>

            <section className="mt-6 rounded-2xl border border-white/10 bg-background/40 p-4 space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-3">
                    <h2 className="text-sm font-bold uppercase tracking-wider text-muted">Hyphen titles (movies)</h2>
                    <label className="flex items-center gap-2 text-xs text-text">
                        <input
                            type="checkbox"
                            checked={hyphenDryRun}
                            disabled={hyphenRunning || !status?.enabled}
                            onChange={(e) => setHyphenDryRun(e.target.checked)}
                        />
                        Dry-run / preview only
                    </label>
                </div>
                <p className="text-xs text-muted">
                    Compare Plex movie titles to TMDB. Only titles whose <span className="text-text">TMDB</span> name
                    contains a hyphen (e.g. Z-O-M-B-I-E-S) and differs from Plex are listed — then lock that TMDB
                    title onto Plex so Poster Sets can match.
                </p>
                {!status?.tmdbConfigured && (
                    <p className="text-xs text-amber-300/90">Configure a TMDB API key in Settings before scanning.</p>
                )}
                {(status?.movieLibraries?.length || 0) > 0 ? (
                    <div className="flex flex-wrap gap-2">
                        {status?.movieLibraries?.map((lib) => {
                            const key = String(lib.key);
                            const explicitlyOn = hyphenLibraryKeys.includes(key);
                            const selected = !hyphenLibraryKeys.length || explicitlyOn;
                            return (
                                <button
                                    key={key}
                                    type="button"
                                    disabled={!status?.enabled || hyphenBusy || hyphenRunning}
                                    onClick={() => { toggleHyphenLibraryKey(key); }}
                                    className={`rounded-lg border px-2.5 py-1 text-xs font-semibold transition ${
                                        (hyphenLibraryKeys.length ? explicitlyOn : selected)
                                            ? 'border-plex/50 bg-plex/15 text-plex'
                                            : 'border-white/10 bg-white/5 text-muted hover:bg-white/10'
                                    }`}
                                    title={hyphenLibraryKeys.length
                                        ? 'Toggle library in hyphen title scan scope'
                                        : 'Click to limit scan to selected libraries'}
                                >
                                    {lib.title}
                                </button>
                            );
                        })}
                        {hyphenLibraryKeys.length > 0 && (
                            <button
                                type="button"
                                disabled={hyphenBusy || hyphenRunning}
                                onClick={() => setHyphenLibraryKeys([])}
                                className="rounded-lg border border-white/10 bg-white/5 px-2.5 py-1 text-xs text-muted hover:bg-white/10"
                            >
                                All movie libraries
                            </button>
                        )}
                    </div>
                ) : (
                    <p className="text-xs text-muted">
                        {status?.librariesError
                            ? `Could not load movie libraries from Plex: ${status.librariesError}`
                            : 'No movie libraries loaded from Plex yet.'}
                    </p>
                )}
                <div className="flex flex-wrap gap-2">
                    <button
                        type="button"
                        disabled={!status?.enabled || !status?.tmdbConfigured || hyphenBusy || hyphenRunning}
                        onClick={() => { void startHyphenTitleScan(false); }}
                        className="inline-flex items-center gap-2 rounded-xl border border-plex/40 bg-plex/15 px-3 py-1.5 text-xs font-bold text-plex disabled:opacity-40"
                    >
                        {hyphenBusy && !hyphenRunning ? <Loader2 className="h-4 w-4 animate-spin" /> : <Play className="h-4 w-4" />}
                        {hyphenDryRun ? 'Scan movie libraries' : 'Scan & apply mismatches'}
                    </button>
                    {hyphenCanResume && (
                        <button
                            type="button"
                            disabled={!status?.enabled || hyphenBusy || hyphenRunning}
                            onClick={() => { void startHyphenTitleScan(true); }}
                            className="inline-flex items-center gap-2 rounded-xl border border-white/10 bg-white/5 px-3 py-1.5 text-xs font-semibold text-text hover:bg-white/10 disabled:opacity-40"
                        >
                            Resume
                        </button>
                    )}
                    {hyphenRunning && (
                        <button
                            type="button"
                            disabled={hyphenBusy || !!hyphenScan?.cancelRequested}
                            onClick={() => { void cancelHyphenTitleScan(); }}
                            className="inline-flex items-center gap-2 rounded-xl border border-red-400/40 bg-red-500/10 px-3 py-1.5 text-xs font-bold text-red-300 disabled:opacity-40"
                        >
                            <Square className="h-3.5 w-3.5" />
                            {hyphenScan?.cancelRequested ? 'Cancelling…' : 'Cancel'}
                        </button>
                    )}
                    {hyphenAvailableCount > 0 && !hyphenRunning && (
                        <button
                            type="button"
                            disabled={!status?.enabled || hyphenBusy}
                            onClick={() => { void applyHyphenTitles(); }}
                            className="inline-flex items-center gap-2 rounded-xl border border-green-400/40 bg-green-500/10 px-3 py-1.5 text-xs font-bold text-green-300 disabled:opacity-40"
                        >
                            Apply all mismatches ({hyphenAvailableCount})
                        </button>
                    )}
                </div>
                {hyphenScan && (
                    <div className="flex flex-wrap items-center gap-2 text-xs text-muted">
                        <span>
                            Status: <span className="font-semibold text-text">{hyphenScan.status || 'idle'}</span>
                            {hyphenScan.dryRun ? ' · dry-run' : ' · write'}
                            {hyphenScan.cancelRequested && hyphenRunning ? ' · cancelling' : ''}
                        </span>
                        <button
                            type="button"
                            onClick={() => setHyphenTableFilter('available')}
                            className={`rounded-md border px-2 py-0.5 ${
                                hyphenTableFilter === 'available'
                                    ? 'border-plex/50 bg-plex/15 text-plex'
                                    : 'border-white/10 text-muted'
                            }`}
                        >
                            Need fix {hyphenStats?.available || 0}
                        </button>
                        <button
                            type="button"
                            onClick={() => setHyphenTableFilter('matched')}
                            className={`rounded-md border px-2 py-0.5 ${
                                hyphenTableFilter === 'matched'
                                    ? 'border-plex/50 bg-plex/15 text-plex'
                                    : 'border-white/10 text-muted'
                            }`}
                        >
                            Already match {hyphenStats?.matched || 0}
                        </button>
                        <button
                            type="button"
                            onClick={() => setHyphenTableFilter('all')}
                            className={`rounded-md border px-2 py-0.5 ${
                                hyphenTableFilter === 'all'
                                    ? 'border-plex/50 bg-plex/15 text-plex'
                                    : 'border-white/10 text-muted'
                            }`}
                        >
                            All listed {hyphenCounts.all}
                        </button>
                        <span>
                            Scanned {hyphenStats?.scanned || 0}
                            {(hyphenStats?.applied || 0) > 0 ? ` · applied ${hyphenStats?.applied}` : ''}
                            {(hyphenStats?.failed || 0) > 0 ? ` · errors ${hyphenStats?.failed}` : ''}
                            {(hyphenStats?.noTmdbId || 0) > 0 ? ` · no TMDB id ${hyphenStats?.noTmdbId}` : ''}
                        </span>
                        {(hyphenScan.cursor?.libraryTitle || hyphenScan.cursor?.title) && hyphenRunning && (
                            <span>
                                {hyphenScan.cursor.libraryTitle || 'Library'}
                                {hyphenScan.cursor.title ? ` → ${hyphenScan.cursor.title}` : ''}
                            </span>
                        )}
                        {hyphenScan.error ? (
                            <span className="text-red-300/90">{hyphenScan.error}</span>
                        ) : null}
                    </div>
                )}
                {hyphenTableRows.length > 0 && (
                    <div className="space-y-2">
                        <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-muted">
                            <span>
                                Showing {(safeHyphenPage - 1) * HYPHEN_TITLE_PAGE_SIZE + 1}
                                –
                                {Math.min(safeHyphenPage * HYPHEN_TITLE_PAGE_SIZE, hyphenTableRows.length)}
                                {' '}of {hyphenTableRows.length}
                            </span>
                            {hyphenPageCount > 1 && (
                                <div className="flex items-center gap-1">
                                    <button
                                        type="button"
                                        disabled={safeHyphenPage <= 1}
                                        onClick={() => setHyphenPage((p) => Math.max(1, p - 1))}
                                        className="rounded border border-white/10 p-1 disabled:opacity-40"
                                    >
                                        <ChevronLeft className="h-3.5 w-3.5" />
                                    </button>
                                    <span>{safeHyphenPage} / {hyphenPageCount}</span>
                                    <button
                                        type="button"
                                        disabled={safeHyphenPage >= hyphenPageCount}
                                        onClick={() => setHyphenPage((p) => Math.min(hyphenPageCount, p + 1))}
                                        className="rounded border border-white/10 p-1 disabled:opacity-40"
                                    >
                                        <ChevronRight className="h-3.5 w-3.5" />
                                    </button>
                                </div>
                            )}
                        </div>
                        <ul className="space-y-1.5">
                            {pagedHyphenRows.map((row) => {
                                const isAvailable = row.status === 'available' && !row.applied;
                                const thumb = plexThumbUrl(row.thumb, 60, 90);
                                return (
                                    <li
                                        key={`hyphen-${row.ratingKey}`}
                                        className="flex flex-wrap items-center gap-3 rounded-xl border border-white/5 bg-black/20 px-2.5 py-2"
                                    >
                                        {thumb ? (
                                            <img src={thumb} alt="" className="h-14 w-9 shrink-0 rounded object-cover" />
                                        ) : (
                                            <div className="flex h-14 w-9 shrink-0 items-center justify-center rounded bg-white/5 text-[9px] text-muted">—</div>
                                        )}
                                        <div className="min-w-0 flex-1">
                                            <div className="truncate text-sm font-semibold text-text">
                                                {row.plexTitle || 'Untitled'}
                                                {row.year ? ` (${row.year})` : ''}
                                            </div>
                                            <div className="truncate text-xs text-muted">
                                                {row.libraryTitle || 'Library'}
                                                {row.tmdbId ? ` · TMDB ${row.tmdbId}` : ''}
                                            </div>
                                            {row.tmdbTitle ? (
                                                <div className="mt-0.5 truncate text-xs text-plex">
                                                    TMDB: {row.tmdbTitle}
                                                </div>
                                            ) : null}
                                            {row.error ? (
                                                <div className="mt-0.5 text-xs text-red-300/90">{row.error}</div>
                                            ) : null}
                                        </div>
                                        <div className="text-[11px] font-bold uppercase tracking-wider text-muted">
                                            {row.status === 'applied' || row.applied
                                                ? 'Applied'
                                                : row.status === 'matched'
                                                    ? 'Match'
                                                    : row.status === 'available'
                                                        ? 'Need fix'
                                                        : row.status || ''}
                                        </div>
                                        {isAvailable && (
                                            <button
                                                type="button"
                                                disabled={!status?.enabled || hyphenBusy || !!hyphenRowBusy || hyphenRunning}
                                                onClick={() => { void applyHyphenTitles([row.ratingKey]); }}
                                                className="inline-flex items-center gap-1.5 rounded-lg border border-green-400/40 bg-green-500/10 px-2.5 py-1 text-xs font-bold text-green-300 disabled:opacity-40"
                                            >
                                                {hyphenRowBusy === `hyphen:${row.ratingKey}` ? (
                                                    <Loader2 className="h-3.5 w-3.5 animate-spin" />
                                                ) : null}
                                                Apply
                                            </button>
                                        )}
                                    </li>
                                );
                            })}
                        </ul>
                    </div>
                )}
                {hyphenScan && !hyphenTableRows.length && (hyphenScan.status === 'done' || hyphenScan.status === 'cancelled') && (
                    <p className="text-xs text-muted">
                        {hyphenTableFilter === 'available'
                            ? 'No hyphen title mismatches in this scan.'
                            : hyphenTableFilter === 'matched'
                                ? 'No already-matching hyphen titles listed for this scan window.'
                                : 'No hyphen title results listed yet.'}
                    </p>
                )}
            </section>

            <section className="mt-6 rounded-2xl border border-white/10 bg-background/40 p-4 space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-3">
                    <h2 className="text-sm font-bold uppercase tracking-wider text-muted">Clear logos</h2>
                    <label className="flex items-center gap-2 text-xs text-text">
                        <input
                            type="checkbox"
                            checked={clearlogoDryRun}
                            disabled={clearlogoRunning || !status?.enabled}
                            onChange={(e) => setClearlogoDryRun(e.target.checked)}
                        />
                        Dry-run / preview only
                    </label>
                </div>
                <p className="text-xs text-muted">
                    Find titles where Plex has clearlogo candidates but none is applied yet.
                    When Plex has none, a TMDB PNG clearlogo can be uploaded (SVG/JPG are skipped).
                    Or search one movie/show below without scanning the whole library.
                </p>
                {!status?.tmdbConfigured ? (
                    <p className="text-[11px] text-amber-200/90">
                        External PNG fallback needs a TMDB API key under Settings → Media Stack.
                    </p>
                ) : null}
                <div className="rounded-xl border border-white/10 bg-white/[0.02] p-3 space-y-2">
                    <p className="text-[11px] font-bold uppercase tracking-wider text-muted">Single title</p>
                    <div className="flex flex-wrap gap-2">
                        <input
                            type="search"
                            value={clearlogoQuery}
                            onChange={(e) => setClearlogoQuery(e.target.value)}
                            onKeyDown={(e) => {
                                if (e.key === 'Enter') void runClearlogoSearch();
                            }}
                            placeholder="Search movie or show…"
                            disabled={!status?.enabled || clearlogoSearching}
                            className="min-w-[12rem] flex-1 rounded-xl border border-white/10 bg-background/60 px-3 py-2 text-sm text-text placeholder:text-muted disabled:opacity-40"
                        />
                        <button
                            type="button"
                            disabled={!status?.enabled || clearlogoSearching || !clearlogoQuery.trim()}
                            onClick={() => { void runClearlogoSearch(); }}
                            className="inline-flex items-center gap-2 rounded-xl border border-white/15 px-3 py-2 text-sm font-semibold text-text disabled:opacity-40"
                        >
                            {clearlogoSearching ? <Loader2 className="h-4 w-4 animate-spin" /> : <Search className="h-4 w-4" />}
                            Search
                        </button>
                    </div>
                    {clearlogoHits.length > 0 && (
                        <ul className="divide-y divide-white/5 rounded-lg border border-white/5 overflow-hidden">
                            {clearlogoHits.map((hit) => (
                                <li key={hit.ratingKey} className="flex flex-wrap items-center justify-between gap-2 px-3 py-2 text-xs">
                                    <div className="min-w-0">
                                        <p className="truncate font-semibold text-text">
                                            {hit.title}
                                            {hit.year ? ` (${hit.year})` : ''}
                                        </p>
                                        <p className="text-muted">
                                            {hit.type || 'title'}
                                            {hit.tmdbId ? ` · TMDB ${hit.tmdbId}` : ''}
                                        </p>
                                    </div>
                                    <div className="flex flex-wrap gap-1.5">
                                        <button
                                            type="button"
                                            disabled={!status?.enabled || !!clearlogoFillBusy}
                                            onClick={() => { void fillClearlogoTitle(hit.ratingKey, true); }}
                                            className="rounded-lg border border-white/15 px-2 py-1 font-semibold text-muted disabled:opacity-40"
                                        >
                                            {clearlogoFillBusy === `${hit.ratingKey}:preview` ? (
                                                <Loader2 className="inline h-3.5 w-3.5 animate-spin" />
                                            ) : 'Preview'}
                                        </button>
                                        <button
                                            type="button"
                                            disabled={!status?.enabled || !!clearlogoFillBusy}
                                            onClick={() => { void fillClearlogoTitle(hit.ratingKey, false); }}
                                            className="rounded-lg border border-plex/40 bg-plex/15 px-2 py-1 font-bold text-plex disabled:opacity-40"
                                        >
                                            {clearlogoFillBusy === `${hit.ratingKey}:fill` ? (
                                                <Loader2 className="inline h-3.5 w-3.5 animate-spin" />
                                            ) : 'Apply clearlogo'}
                                        </button>
                                    </div>
                                </li>
                            ))}
                        </ul>
                    )}
                </div>
                {(status?.clearlogoLibraries?.length || 0) > 0 ? (
                    <div className="flex flex-wrap gap-2">
                        {status?.clearlogoLibraries?.map((lib) => {
                            const key = String(lib.key);
                            const explicitlyOn = clearlogoLibraryKeys.includes(key);
                            const selected = !clearlogoLibraryKeys.length || explicitlyOn;
                            return (
                                <button
                                    key={key}
                                    type="button"
                                    disabled={!status?.enabled || clearlogoBusy || clearlogoRunning}
                                    onClick={() => { toggleClearlogoLibraryKey(key); }}
                                    className={`rounded-lg px-2.5 py-1.5 text-[11px] font-bold ${
                                        (clearlogoLibraryKeys.length ? explicitlyOn : selected)
                                            ? 'border border-plex/40 bg-plex/15 text-plex'
                                            : 'border border-white/10 text-muted'
                                    }`}
                                    title={clearlogoLibraryKeys.length
                                        ? 'Toggle library in clearlogo scan scope'
                                        : 'Click to limit scan to selected libraries'}
                                >
                                    {lib.title}
                                    {lib.type ? ` · ${lib.type}` : ''}
                                </button>
                            );
                        })}
                        {clearlogoLibraryKeys.length > 0 && (
                            <button
                                type="button"
                                disabled={clearlogoBusy || clearlogoRunning}
                                onClick={() => setClearlogoLibraryKeys([])}
                                className="rounded-lg border border-white/10 px-2.5 py-1.5 text-[11px] font-semibold text-muted"
                            >
                                Clear (scan all)
                            </button>
                        )}
                    </div>
                ) : (
                    <div className="flex flex-wrap items-center gap-2 rounded-xl border border-amber-400/25 bg-amber-400/5 px-3 py-2 text-xs text-amber-100">
                        <span className="min-w-0 flex-1">
                            {status?.librariesError
                                ? `Could not load movie/TV libraries from Plex: ${status.librariesError}`
                                : 'No movie/TV libraries loaded from Plex yet.'}
                        </span>
                        <button
                            type="button"
                            disabled={loading || clearlogoBusy}
                            onClick={() => { void load(); }}
                            className="rounded-lg border border-amber-400/40 px-2.5 py-1 text-[11px] font-bold text-amber-200 disabled:opacity-40"
                        >
                            Retry
                        </button>
                    </div>
                )}
                <div className="flex flex-wrap gap-2">
                    <button
                        type="button"
                        disabled={!status?.enabled || clearlogoBusy || clearlogoRunning}
                        onClick={() => { void startClearlogoScan(false); }}
                        className="inline-flex items-center gap-2 rounded-xl bg-plex px-3 py-2 text-sm font-bold text-background disabled:opacity-40"
                    >
                        {clearlogoBusy && !clearlogoRunning ? <Loader2 className="h-4 w-4 animate-spin" /> : <Play className="h-4 w-4" />}
                        {clearlogoDryRun ? 'Scan libraries' : 'Scan & apply available'}
                    </button>
                    {clearlogoCanResume && (
                        <button
                            type="button"
                            disabled={!status?.enabled || clearlogoBusy || clearlogoRunning}
                            onClick={() => { void startClearlogoScan(true); }}
                            className="inline-flex items-center gap-2 rounded-xl border border-white/15 px-3 py-2 text-sm font-semibold text-text disabled:opacity-40"
                        >
                            Resume
                        </button>
                    )}
                    {clearlogoRunning && (
                        <button
                            type="button"
                            disabled={clearlogoBusy || !!clearlogoScan?.cancelRequested}
                            onClick={() => { void cancelClearlogoScan(); }}
                            className="inline-flex items-center gap-2 rounded-xl border border-red-400/40 px-3 py-2 text-sm font-semibold text-red-300 disabled:opacity-50"
                        >
                            <Square className="h-3.5 w-3.5" />
                            {clearlogoScan?.cancelRequested ? 'Cancelling…' : 'Cancel'}
                        </button>
                    )}
                    {clearlogoApplyAllCount > 0 && !clearlogoRunning && (
                        <button
                            type="button"
                            disabled={!status?.enabled || clearlogoBusy}
                            onClick={() => { void applyClearlogos(); }}
                            className="inline-flex items-center gap-2 rounded-xl border border-plex/40 bg-plex/15 px-3 py-2 text-sm font-bold text-plex disabled:opacity-40"
                        >
                            Apply all available ({clearlogoApplyAllCount})
                        </button>
                    )}
                    {clearlogoAvailableCount > clearlogoCounts.available && clearlogoCounts.available > 0 ? (
                        <p className="w-full text-[11px] text-amber-200/90">
                            Scan stats show {clearlogoAvailableCount} available, but only {clearlogoCounts.available} are listed from this run’s saved preview.
                            Re-scan to load the full gap list before Apply all.
                        </p>
                    ) : null}
                </div>
                {clearlogoScan && (
                    <div className="flex flex-wrap gap-2 text-[11px]">
                        <span className="rounded-lg border border-white/10 bg-white/[0.03] px-2.5 py-1 text-muted">
                            Status: <span className="font-semibold text-text">{clearlogoScan.status || 'idle'}</span>
                            {clearlogoScan.dryRun ? ' · dry-run' : ' · write'}
                            {clearlogoScan.cancelRequested && clearlogoRunning ? ' · cancelling' : ''}
                        </span>
                        <button
                            type="button"
                            onClick={() => setClearlogoTableFilter('hasLogo')}
                            className={`rounded-lg border px-2.5 py-1 font-semibold ${
                                clearlogoTableFilter === 'hasLogo'
                                    ? 'border-emerald-400/50 bg-emerald-400/20 text-emerald-100'
                                    : 'border-emerald-400/25 bg-emerald-400/10 text-emerald-200'
                            }`}
                            title="Titles that already have a clearlogo applied in Plex"
                        >
                            Already set {clearlogoStats?.hasLogo || 0}
                        </button>
                        <button
                            type="button"
                            onClick={() => setClearlogoTableFilter('available')}
                            className={`rounded-lg border px-2.5 py-1 font-semibold ${
                                clearlogoTableFilter === 'available'
                                    ? 'border-plex/60 bg-plex/25 text-plex'
                                    : 'border-plex/40 bg-plex/15 text-plex'
                            }`}
                            title="Plex has candidates, but no clearlogo is applied yet"
                        >
                            Available (not applied) {clearlogoStats?.available || 0}
                        </button>
                        <button
                            type="button"
                            onClick={() => setClearlogoTableFilter('externalAvailable')}
                            className={`rounded-lg border px-2.5 py-1 font-semibold ${
                                clearlogoTableFilter === 'externalAvailable'
                                    ? 'border-sky-400/60 bg-sky-400/20 text-sky-100'
                                    : 'border-sky-400/30 bg-sky-400/10 text-sky-200'
                            }`}
                            title="No Plex candidates, but a TMDB PNG clearlogo is available to upload"
                        >
                            TMDB PNG {clearlogoStats?.externalAvailable || 0}
                        </button>
                        <button
                            type="button"
                            onClick={() => setClearlogoTableFilter('none')}
                            className={`rounded-lg border px-2.5 py-1 ${
                                clearlogoTableFilter === 'none'
                                    ? 'border-white/30 bg-white/10 text-text font-semibold'
                                    : 'border-white/10 bg-white/[0.03] text-muted'
                            }`}
                            title="No clearlogo in Plex and no TMDB PNG found"
                        >
                            None {clearlogoStats?.none || 0}
                        </button>
                        <button
                            type="button"
                            onClick={() => setClearlogoTableFilter('all')}
                            className={`rounded-lg border px-2.5 py-1 ${
                                clearlogoTableFilter === 'all'
                                    ? 'border-white/30 bg-white/10 text-text font-semibold'
                                    : 'border-white/10 bg-white/[0.03] text-muted'
                            }`}
                        >
                            All listed {clearlogoCounts.all}
                        </button>
                        <span className="rounded-lg border border-white/10 bg-white/[0.03] px-2.5 py-1 text-muted">
                            Scanned {clearlogoStats?.scanned || 0}
                            {(clearlogoStats?.applied || 0) > 0 ? ` · applied ${clearlogoStats?.applied}` : ''}
                            {(clearlogoStats?.failed || 0) > 0 ? ` · errors ${clearlogoStats?.failed}` : ''}
                        </span>
                        {(clearlogoScan.cursor?.libraryTitle || clearlogoScan.cursor?.title) && clearlogoRunning && (
                            <span className="rounded-lg border border-white/10 px-2.5 py-1 text-muted">
                                {clearlogoScan.cursor.libraryTitle || 'Library'}
                                {clearlogoScan.cursor.title ? ` → ${clearlogoScan.cursor.title}` : ''}
                            </span>
                        )}
                        {clearlogoScan.error ? (
                            <span className="rounded-lg border border-red-400/30 px-2.5 py-1 text-red-300">
                                {clearlogoScan.error}
                            </span>
                        ) : null}
                    </div>
                )}
                <p className="text-[11px] text-muted">
                    Default list is <span className="text-plex font-semibold">Available (not applied)</span> — Plex candidates not selected yet.
                    <span className="text-sky-200 font-semibold"> TMDB PNG</span> covers titles with no Plex candidates but an external PNG.
                    Click a preview logo to choose it (optional); Apply uses your pick, the first agent candidate, or uploads the TMDB PNG.
                </p>
                {clearlogoTableRows.length > 0 && (
                    <div className="space-y-2">
                        <div className="flex flex-wrap items-center justify-between gap-2 text-[11px] text-muted">
                            <span>
                                Showing {(safeClearlogoPage - 1) * CLEARLOGO_PAGE_SIZE + 1}
                                –
                                {Math.min(safeClearlogoPage * CLEARLOGO_PAGE_SIZE, clearlogoTableRows.length)}
                                {' '}of {clearlogoTableRows.length}
                            </span>
                            <div className="flex items-center gap-1">
                                <button
                                    type="button"
                                    disabled={safeClearlogoPage <= 1}
                                    onClick={() => setClearlogoPage((p) => Math.max(1, p - 1))}
                                    className="inline-flex items-center gap-1 rounded-lg border border-white/10 px-2 py-1 font-bold text-text disabled:opacity-40"
                                >
                                    <ChevronLeft className="h-3.5 w-3.5" />
                                    Prev
                                </button>
                                <span className="px-2 font-semibold text-text">
                                    {safeClearlogoPage} / {clearlogoPageCount}
                                </span>
                                <button
                                    type="button"
                                    disabled={safeClearlogoPage >= clearlogoPageCount}
                                    onClick={() => setClearlogoPage((p) => Math.min(clearlogoPageCount, p + 1))}
                                    className="inline-flex items-center gap-1 rounded-lg border border-white/10 px-2 py-1 font-bold text-text disabled:opacity-40"
                                >
                                    Next
                                    <ChevronRight className="h-3.5 w-3.5" />
                                </button>
                            </div>
                        </div>
                    <div className="overflow-auto rounded-xl border border-white/5">
                        <table className="w-full min-w-[760px] text-left text-xs">
                            <thead className="border-b border-white/10 bg-white/[0.03] text-[11px] uppercase tracking-wider text-muted">
                                <tr>
                                    <th className="px-3 py-2.5 font-bold">Title</th>
                                    <th className="px-3 py-2.5 font-bold">Status</th>
                                    <th className="px-3 py-2.5 font-bold">Candidates</th>
                                    <th className="px-3 py-2.5 font-bold">Preview</th>
                                    <th className="px-3 py-2.5 font-bold text-right">Action</th>
                                </tr>
                            </thead>
                            <tbody>
                                {pagedClearlogoRows.map((row) => {
                                    const poster = plexThumbUrl(row.thumb, 120, 180);
                                    const isAvailable = row.status === 'available' && !row.applied;
                                    const isExternal = row.status === 'externalAvailable' && !row.applied;
                                    const isSet = row.status === 'hasLogo' || row.status === 'applied'
                                        || !!row.hasLogoApplied || !!row.applied;
                                    const isNone = row.status === 'none';
                                    const picked = clearlogoPicks[row.ratingKey] || '';
                                    const defaultBest = String(row.bestCandidate?.ratingKey || '').trim();
                                    const statusBadge = isSet
                                        ? (
                                            <span className="inline-flex rounded-md border border-emerald-400/35 bg-emerald-400/15 px-2 py-0.5 text-[11px] font-bold text-emerald-200">
                                                {row.status === 'applied' || row.applied ? 'Applied this scan' : 'Already set'}
                                            </span>
                                        )
                                        : (isAvailable
                                            ? (
                                                <span className="inline-flex rounded-md border border-plex/40 bg-plex/15 px-2 py-0.5 text-[11px] font-bold text-plex">
                                                    Not applied
                                                </span>
                                            )
                                            : (isExternal
                                                ? (
                                                    <span className="inline-flex rounded-md border border-sky-400/40 bg-sky-400/15 px-2 py-0.5 text-[11px] font-bold text-sky-100">
                                                        TMDB PNG
                                                    </span>
                                                )
                                                : (isNone
                                                    ? (
                                                        <span className="inline-flex rounded-md border border-white/15 bg-white/5 px-2 py-0.5 text-[11px] font-semibold text-muted">
                                                            None
                                                        </span>
                                                    )
                                                    : (
                                                        <span className="inline-flex rounded-md border border-red-400/30 bg-red-400/10 px-2 py-0.5 text-[11px] font-semibold text-red-300">
                                                            Error
                                                        </span>
                                                    ))));
                                    const setThumb = row.selectedCandidate?.thumb || row.selectedCandidate?.ratingKey || '';
                                    const externalUrl = String(row.external?.url || '').trim();
                                    return (
                                        <tr key={row.ratingKey} className="border-b border-white/5 align-middle">
                                            <td className="px-3 py-3">
                                                <div className="flex items-center gap-3 min-w-0">
                                                    {poster ? (
                                                        <img
                                                            src={poster}
                                                            alt=""
                                                            className="h-[4.5rem] w-[3rem] shrink-0 rounded-md object-cover bg-black/30 ring-1 ring-white/10"
                                                        />
                                                    ) : (
                                                        <div className="h-[4.5rem] w-[3rem] shrink-0 rounded-md bg-white/5 ring-1 ring-white/10" />
                                                    )}
                                                    <div className="min-w-0">
                                                        <p className="truncate text-sm font-semibold text-text">
                                                            {row.title || 'Untitled'}
                                                            {row.year ? ` (${row.year})` : ''}
                                                        </p>
                                                        <p className="truncate text-[11px] text-muted">
                                                            {row.libraryTitle || ''}
                                                            {row.type ? ` · ${row.type}` : ''}
                                                            {row.error ? ` · ${row.error}` : ''}
                                                        </p>
                                                    </div>
                                                </div>
                                            </td>
                                            <td className="px-3 py-3">
                                                {statusBadge}
                                            </td>
                                            <td className="px-3 py-3 text-sm text-text">
                                                {row.candidateCount ?? 0}
                                            </td>
                                            <td className="px-3 py-3">
                                                <div className="flex flex-wrap items-center gap-2">
                                                    {isSet && setThumb ? (
                                                        <button
                                                            type="button"
                                                            onClick={() => openLogoLightbox(row, 'set')}
                                                            className="rounded-md border border-emerald-400/40 bg-white/90 p-1.5 ring-2 ring-emerald-400/40 hover:brightness-110"
                                                            title="Currently applied clearlogo (click to enlarge)"
                                                        >
                                                            <img
                                                                src={plexThumbUrl(setThumb, 240, 90)}
                                                                alt=""
                                                                className="h-10 w-[5.5rem] object-contain"
                                                            />
                                                        </button>
                                                    ) : null}
                                                    {(row.candidates || []).slice(0, 8).map((c, ci) => {
                                                        const candKey = String(c.ratingKey || '').trim();
                                                        if (isSet && candKey && candKey === String(row.selectedCandidate?.ratingKey || '')) {
                                                            return null;
                                                        }
                                                        const src = plexThumbUrl(c.thumb || c.ratingKey, 240, 90);
                                                        const isPicked = !!candKey && picked === candKey;
                                                        const isDefault = !picked && !!candKey && candKey === defaultBest;
                                                        const ring = isPicked
                                                            ? 'ring-2 ring-plex border-plex/50'
                                                            : (isDefault
                                                                ? 'ring-1 ring-white/25 border-white/15'
                                                                : 'ring-1 ring-white/10 border-transparent');
                                                        return src ? (
                                                            <button
                                                                key={`${row.ratingKey}-c-${ci}`}
                                                                type="button"
                                                                onClick={() => openLogoLightbox(row, 'candidate', candKey)}
                                                                className={`rounded-md border bg-white/90 p-1.5 hover:brightness-110 ${ring}`}
                                                                title={
                                                                    isPicked
                                                                        ? `Selected · ${c.provider || 'logo'} (click to enlarge)`
                                                                        : (isDefault
                                                                            ? `Default pick · ${c.provider || 'logo'} (click to enlarge)`
                                                                            : `${c.provider || 'Logo'} (click to enlarge)`)
                                                                }
                                                            >
                                                                <img
                                                                    src={src}
                                                                    alt=""
                                                                    className="h-10 w-[5.5rem] object-contain"
                                                                />
                                                            </button>
                                                        ) : (
                                                            <div
                                                                key={`${row.ratingKey}-c-${ci}`}
                                                                className="h-10 w-[5.5rem] rounded-md bg-white/10"
                                                            />
                                                        );
                                                    })}
                                                    {isExternal && externalUrl ? (
                                                        <button
                                                            type="button"
                                                            onClick={() => openLogoLightbox(row, 'external')}
                                                            className="rounded-md border border-sky-400/40 bg-white/90 p-1.5 ring-1 ring-sky-400/30 hover:brightness-110"
                                                            title="TMDB PNG clearlogo preview (click to enlarge)"
                                                        >
                                                            <img
                                                                src={externalUrl}
                                                                alt=""
                                                                className="h-10 w-[5.5rem] object-contain"
                                                            />
                                                        </button>
                                                    ) : null}
                                                    {!row.candidates?.length && !setThumb && !externalUrl && (
                                                        <span className="text-muted">—</span>
                                                    )}
                                                </div>
                                            </td>
                                            <td className="px-3 py-3 text-right">
                                                {(isAvailable || isExternal) ? (
                                                    <button
                                                        type="button"
                                                        disabled={!status?.enabled || clearlogoBusy || !!clearlogoRowBusy || clearlogoRunning}
                                                        onClick={() => { void applyClearlogos([row.ratingKey]); }}
                                                        className="rounded-lg border border-plex/40 bg-plex/15 px-2.5 py-1.5 text-[11px] font-bold text-plex disabled:opacity-40"
                                                    >
                                                        {clearlogoRowBusy === `apply:${row.ratingKey}` ? (
                                                            <Loader2 className="inline h-3.5 w-3.5 animate-spin" />
                                                        ) : (isExternal
                                                            ? 'Upload PNG'
                                                            : (picked ? 'Apply selected' : 'Apply'))}
                                                    </button>
                                                ) : isSet ? (
                                                    <span className="text-[11px] font-semibold text-emerald-300/90">Logo set</span>
                                                ) : (
                                                    <span className="text-muted">—</span>
                                                )}
                                            </td>
                                        </tr>
                                    );
                                })}
                            </tbody>
                        </table>
                    </div>
                    {clearlogoTableRows.length > CLEARLOGO_PAGE_SIZE && (
                        <div className="flex justify-end gap-1 text-[11px]">
                            <button
                                type="button"
                                disabled={safeClearlogoPage <= 1}
                                onClick={() => setClearlogoPage((p) => Math.max(1, p - 1))}
                                className="inline-flex items-center gap-1 rounded-lg border border-white/10 px-2 py-1 font-bold text-text disabled:opacity-40"
                            >
                                <ChevronLeft className="h-3.5 w-3.5" />
                                Prev
                            </button>
                            <button
                                type="button"
                                disabled={safeClearlogoPage >= clearlogoPageCount}
                                onClick={() => setClearlogoPage((p) => Math.min(clearlogoPageCount, p + 1))}
                                className="inline-flex items-center gap-1 rounded-lg border border-white/10 px-2 py-1 font-bold text-text disabled:opacity-40"
                            >
                                Next
                                <ChevronRight className="h-3.5 w-3.5" />
                            </button>
                        </div>
                    )}
                    </div>
                )}
                {logoLightbox && (() => {
                    const lbRow = logoLightbox.row;
                    const lbAvailable = lbRow.status === 'available' && !lbRow.applied;
                    return (
                        <ClearlogoLightbox
                            row={lbRow}
                            index={logoLightbox.index}
                            picked={clearlogoPicks[lbRow.ratingKey] || ''}
                            defaultBest={String(lbRow.bestCandidate?.ratingKey || '').trim()}
                            canPick={lbAvailable && !clearlogoBusy && !clearlogoRunning}
                            onIndex={setLogoLightboxIndex}
                            onPick={(candKey) => toggleClearlogoPick(lbRow.ratingKey, candKey)}
                            onClose={closeLogoLightbox}
                        />
                    );
                })()}
                {clearlogoScan && !clearlogoTableRows.length && (clearlogoScan.status === 'done' || clearlogoScan.status === 'cancelled') && (
                    <p className="text-xs text-muted">
                        {clearlogoTableFilter === 'available'
                            ? 'No titles with unapplied Plex clearlogos in this scan. Try “TMDB PNG” or “None”.'
                            : clearlogoTableFilter === 'externalAvailable'
                                ? 'No TMDB PNG fallbacks listed for this scan window.'
                                : clearlogoTableFilter === 'hasLogo'
                                    ? 'No already-set clearlogos listed for this scan window.'
                                    : clearlogoTableFilter === 'none'
                                        ? 'No titles without Plex or TMDB PNG clearlogos in this scan window.'
                                        : 'No clearlogo results listed yet.'}
                    </p>
                )}
            </section>

            <section className="mt-6 rounded-2xl border border-white/10 bg-background/40 p-4 space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-3">
                    <h2 className="text-sm font-bold uppercase tracking-wider text-muted">
                        Still TBA audit
                    </h2>
                    <button
                        type="button"
                        disabled={!status?.enabled || auditBusy}
                        onClick={() => { void runAudit(); }}
                        className="inline-flex items-center gap-2 rounded-xl border border-plex/40 bg-plex/15 px-3 py-1.5 text-xs font-bold text-plex disabled:opacity-40"
                    >
                        {auditBusy ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <Search className="h-3.5 w-3.5" />}
                        Run audit
                    </button>
                </div>
                <p className="text-xs text-muted">
                    Lists episodes that still look like TBA / empty after fill attempts, scoped to selected libraries when set.
                </p>
                <ul className="max-h-48 space-y-1.5 overflow-auto text-xs">
                    {auditItems.slice(0, 80).map((item) => (
                        <li key={item.ratingKey} className="rounded-lg border border-white/5 px-2.5 py-1.5 text-muted">
                            <span className="text-text font-semibold">
                                {item.showTitle || 'Show'}
                                {item.seasonNumber != null && item.episodeNumber != null
                                    ? ` S${String(item.seasonNumber).padStart(2, '0')}E${String(item.episodeNumber).padStart(2, '0')}`
                                    : ''}
                            </span>
                            {item.title ? ` - ${item.title}` : ''}
                            {item.libraryTitle ? ` · ${item.libraryTitle}` : ''}
                        </li>
                    ))}
                    {!auditItems.length && (
                        <li className="text-muted">No audit results yet. Run after a fill or library scan.</li>
                    )}
                </ul>
            </section>

            <section className="mt-6 rounded-2xl border border-white/10 bg-background/40 p-4 space-y-3">
                <div className="flex flex-wrap items-center justify-between gap-3">
                    <h2 className="text-sm font-bold uppercase tracking-wider text-muted">
                        Retry queue ({status?.retryQueue?.length || 0})
                    </h2>
                    <div className="flex gap-2">
                        <button
                            type="button"
                            disabled={!status?.enabled || retryBusy || !(status?.retryQueue?.length)}
                            onClick={() => { void processRetries(); }}
                            className="inline-flex items-center gap-2 rounded-xl border border-plex/40 bg-plex/15 px-3 py-1.5 text-xs font-bold text-plex disabled:opacity-40"
                        >
                            {retryBusy ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <RotateCcw className="h-3.5 w-3.5" />}
                            Process queue
                        </button>
                        <button
                            type="button"
                            disabled={retryBusy || !(status?.retryQueue?.length)}
                            onClick={() => { void clearRetries(); }}
                            className="rounded-xl border border-white/10 px-3 py-1.5 text-xs font-semibold text-muted disabled:opacity-40"
                        >
                            Clear
                        </button>
                    </div>
                </div>
                <ul className="max-h-40 space-y-1.5 overflow-auto text-xs">
                    {(status?.retryQueue || []).slice(0, 30).map((item) => (
                        <li key={item.id} className="rounded-lg border border-white/5 px-2.5 py-1.5 text-muted">
                            <span className="text-text font-semibold">
                                {item.showTitle || 'Show'}
                                {item.seasonNumber != null && item.episodeNumber != null
                                    ? ` S${String(item.seasonNumber).padStart(2, '0')}E${String(item.episodeNumber).padStart(2, '0')}`
                                    : ''}
                            </span>
                            {' · '}
                            {item.lastError || 'pending'}
                            {item.attempts ? ` · attempts ${item.attempts}` : ''}
                        </li>
                    ))}
                    {!status?.retryQueue?.length && (
                        <li className="text-muted">Empty. Unfinished episodes appear here and are retried automatically.</li>
                    )}
                </ul>
            </section>

            <section className="mt-6 rounded-2xl border border-white/10 bg-background/40 p-4">
                <div className="mb-3 flex flex-wrap items-center justify-between gap-3">
                    <h2 className="flex items-center gap-2 text-sm font-bold uppercase tracking-wider text-muted">
                        <FileText className="h-4 w-4" />
                        Activity log
                    </h2>
                    <div className="flex flex-wrap gap-2">
                        <input
                            type="search"
                            value={logQuery}
                            onChange={(e) => setLogQuery(e.target.value)}
                            placeholder="Filter log…"
                            className="w-40 rounded-lg border border-white/10 bg-black/20 px-2 py-1 text-xs text-text"
                        />
                        {([
                            ['all', 'all'],
                            ['filled', 'filled'],
                            ['skipped', 'left alone'],
                            ['failed', 'errors'],
                            ['preview', 'preview'],
                            ['reverted', 'reverted'],
                        ] as Array<[LogFilter, string]>).map(([f, label]) => (
                            <button
                                key={f}
                                type="button"
                                onClick={() => setLogFilter(f)}
                                className={`rounded-lg px-2 py-1 text-[11px] font-bold capitalize ${
                                    logFilter === f
                                        ? 'bg-plex/20 text-plex'
                                        : 'border border-white/10 text-muted'
                                }`}
                            >
                                {label}
                            </button>
                        ))}
                    </div>
                </div>
                <div className="mb-2 flex flex-wrap items-center justify-between gap-2 text-[11px] text-muted">
                    <span>
                        {filteredLog.length
                            ? `Showing ${(safeLogPage - 1) * LOG_PAGE_SIZE + 1}–${Math.min(safeLogPage * LOG_PAGE_SIZE, filteredLog.length)} of ${filteredLog.length}`
                            : 'No matching activity'}
                    </span>
                    <div className="flex items-center gap-1">
                        <button
                            type="button"
                            disabled={safeLogPage <= 1}
                            onClick={() => setLogPage((p) => Math.max(1, p - 1))}
                            className="inline-flex items-center gap-1 rounded-lg border border-white/10 px-2 py-1 font-bold text-text disabled:opacity-40"
                        >
                            <ChevronLeft className="h-3.5 w-3.5" />
                            Prev
                        </button>
                        <span className="px-2 font-semibold text-text">
                            {safeLogPage} / {logPageCount}
                        </span>
                        <button
                            type="button"
                            disabled={safeLogPage >= logPageCount}
                            onClick={() => setLogPage((p) => Math.min(logPageCount, p + 1))}
                            className="inline-flex items-center gap-1 rounded-lg border border-white/10 px-2 py-1 font-bold text-text disabled:opacity-40"
                        >
                            Next
                            <ChevronRight className="h-3.5 w-3.5" />
                        </button>
                    </div>
                </div>
                <ul className="space-y-2 max-h-[28rem] overflow-auto">
                    {pagedLog.map((row, index) => (
                        <li
                            key={`${row.id || row.at || index}-${row.ratingKey || index}`}
                            className="rounded-xl border border-white/5 bg-white/[0.03] px-3 py-2 text-xs"
                        >
                            <div className="flex flex-wrap items-start justify-between gap-2">
                                <div className="min-w-0">
                                    <div className="flex flex-wrap items-center gap-2 text-text">
                                        <span className={statusClass(row)}>{statusLabel(row)}</span>
                                        {row.kind === 'clearlogo' ? (
                                            <span className="font-semibold">
                                                Clear logo
                                                {row.title ? ` - ${row.title}` : ''}
                                            </span>
                                        ) : (
                                            <span className="font-semibold">
                                                {row.showTitle || 'Show'}
                                                {row.seasonNumber != null && row.episodeNumber != null
                                                    ? ` S${String(row.seasonNumber).padStart(2, '0')}E${String(row.episodeNumber).padStart(2, '0')}`
                                                    : ''}
                                                {row.title ? ` - ${row.title}` : ''}
                                            </span>
                                        )}
                                    </div>
                                    <p className="mt-0.5 text-muted">
                                        {row.at ? new Date(row.at).toLocaleString() : ''}
                                        {row.libraryTitle ? ` · ${row.libraryTitle}` : ''}
                                        {row.source ? ` · ${row.source}` : ''}
                                        {row.sources?.length ? ` · ${row.sources.join('+')}` : ''}
                                        {row.reason ? ` · ${reasonLabel(row.reason)}` : ''}
                                        {row.airDate ? ` · air ${row.airDate}` : ''}
                                    </p>
                                    {(row.skipped || row.dryRun) && sourceReport(row.report) && (
                                        <p className="mt-1 break-words text-[11px] text-muted">
                                            {sourceReport(row.report)}
                                        </p>
                                    )}
                                    {row.thumb?.added && (
                                        <p className="mt-1 text-[11px] text-muted">
                                            {row.dryRun ? 'Would add title card.' : 'Title card added.'}
                                        </p>
                                    )}
                                    {row.thumb?.error && (
                                        <p className="mt-1 break-words text-[11px] text-orange-300/80">
                                            Title card failed: {row.thumb.error}
                                        </p>
                                    )}
                                    {row.ok === false && row.error && (
                                        <p className="mt-1 break-words text-[11px] text-red-300/80">{row.error}</p>
                                    )}
                                    {(row.before || row.after) && (
                                        <p className="mt-1 text-[11px] text-muted leading-relaxed">
                                            {row.before?.title != null && row.after?.title != null && row.before.title !== row.after.title && (
                                                <>Title: “{row.before.title || '∅'}” → “{row.after.title}”. </>
                                            )}
                                            {row.before?.summary != null && row.after?.summary != null && row.before.summary !== row.after.summary && (
                                                <>Summary updated. </>
                                            )}
                                            {row.before?.originallyAvailableAt != null
                                                && row.after?.originallyAvailableAt != null
                                                && row.before.originallyAvailableAt !== row.after.originallyAvailableAt && (
                                                <>
                                                    Air: {row.before.originallyAvailableAt || '∅'}
                                                    {' → '}
                                                    {row.after.originallyAvailableAt}.
                                                </>
                                            )}
                                        </p>
                                    )}
                                </div>
                                <div className="flex shrink-0 flex-wrap gap-1">
                                    {row.ok === false && row.ratingKey && (
                                        <button
                                            type="button"
                                            disabled={!!rowBusy || !status?.enabled}
                                            onClick={() => { void retryRow(row); }}
                                            className="rounded-md border border-white/15 px-2 py-1 text-[11px] font-bold text-text disabled:opacity-40"
                                        >
                                            {rowBusy === `retry:${row.ratingKey}` ? '…' : 'Retry'}
                                        </button>
                                    )}
                                    {row.ok && !row.skipped && !row.dryRun && !row.reverted && row.before && (
                                        <button
                                            type="button"
                                            disabled={!!rowBusy || !status?.enabled}
                                            onClick={() => { void revertRow(row); }}
                                            className="inline-flex items-center gap-1 rounded-md border border-amber-400/30 px-2 py-1 text-[11px] font-bold text-amber-300 disabled:opacity-40"
                                        >
                                            <RotateCcw className="h-3 w-3" />
                                            {rowBusy === `revert:${row.id || row.ratingKey}` ? '…' : 'Revert'}
                                        </button>
                                    )}
                                    {row.ratingKey && row.ok && !row.unlocked && !row.dryRun && (
                                        <button
                                            type="button"
                                            disabled={!!rowBusy || !status?.enabled}
                                            onClick={() => { void unlockRow(row); }}
                                            className="inline-flex items-center gap-1 rounded-md border border-white/15 px-2 py-1 text-[11px] font-bold text-muted disabled:opacity-40"
                                        >
                                            <Unlock className="h-3 w-3" />
                                            Unlock
                                        </button>
                                    )}
                                </div>
                            </div>
                        </li>
                    ))}
                    {!pagedLog.length && (
                        <li className="text-xs text-muted">No matching activity.</li>
                    )}
                </ul>
                {filteredLog.length > LOG_PAGE_SIZE && (
                    <div className="mt-2 flex justify-end gap-1 text-[11px]">
                        <button
                            type="button"
                            disabled={safeLogPage <= 1}
                            onClick={() => setLogPage((p) => Math.max(1, p - 1))}
                            className="inline-flex items-center gap-1 rounded-lg border border-white/10 px-2 py-1 font-bold text-text disabled:opacity-40"
                        >
                            <ChevronLeft className="h-3.5 w-3.5" />
                            Prev
                        </button>
                        <button
                            type="button"
                            disabled={safeLogPage >= logPageCount}
                            onClick={() => setLogPage((p) => Math.min(logPageCount, p + 1))}
                            className="inline-flex items-center gap-1 rounded-lg border border-white/10 px-2 py-1 font-bold text-text disabled:opacity-40"
                        >
                            Next
                            <ChevronRight className="h-3.5 w-3.5" />
                        </button>
                    </div>
                )}
            </section>
        </DashboardPageShell>
    );
};

export default MetadataFillPage;
