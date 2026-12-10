import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { ArrowLeft, Check, ChevronDown, ChevronRight, ChevronUp, Loader2, Save } from 'lucide-react';
import { CustomSelect, discoveryTheme, MediaPlayerBetaBanner, SettingsToggleRow, StickySaveBar, useDiscoverI18n } from './host';
import { HomeLibraryHearts } from './HomeLibraryHearts';
import { fetchMediaPlayerHomeHeroConfig, fetchMediaPlayerLibraries, fetchMediaPlayerServers, saveMediaPlayerHomeHeroConfig, saveMediaPlayerServers, saveMediaPlayerSettings } from './api';
import { clearHeroSlidesCache, invalidatePlayerHomeCache, notifyPlayerServersChanged, PLAYER_SERVERS_EVENT } from './playerMemory';
import type { HomeLibraryPicks } from './homeLibraries';
import {
    PLAYER_AUDIO_LANGUAGES,
    PLAYER_QUALITY_CHOICES,
    PLAYER_SCREENSAVER_SOURCE_LABEL_KEYS,
    PLAYER_SCREENSAVER_SOURCES,
    PLAYER_DATE_FORMATS,
    PLAYER_ROW_MARKERS,
    PLAYER_ACCENT_COLORS,
    PLAYER_NAVIGATION_SOUNDS,
    PLAYER_POSTER_CORNERS,
    PLAYER_FOCUS_RING_WIDTHS,
    PLAYER_RATING_SOURCE_KEYS,
    PLAYER_TEXT_SIZES,
    PLAYER_SEEK_STEPS,
    PLAYER_CONTROLS_TIMEOUTS,
    PLAYER_SCREENSAVER_DELAYS,
    PLAYER_SCREENSAVER_SLIDE_SECONDS,
    PLAYER_SCREENSAVER_STYLES,
    PLAYER_SCREENSAVER_INFO,
    PLAYER_SCREENSAVER_CLOCK_POS,
    PLAYER_SCREENSAVER_CLOCK_SIZES,
    PLAYER_SCREENSAVER_WEATHER,
    PLAYER_SCREENSAVER_WEATHER_UNITS,
    PLAYER_SCREENSAVER_WEATHER_POS,
    PLAYER_SCREENSAVER_DIMS,
    PLAYER_SCREENSAVER_TRANSITIONS,
    PLAYER_SUBTITLE_SIZES,
    applyHomeRowOrder,
    applyLibraryNavOrder,
    defaultHomeRowIds,
    moveHomeRow,
    type PlayerContinueWatchingSort,
    type PlayerDateFormat,
    type PlayerRowMarker,
    type PlayerAccentColor,
    type PlayerNavigationSound,
    type PlayerPosterCorners,
    type PlayerFocusRingWidth,
    type PlayerTextSize,
    type PlayerNavStyle,
    type PlayerNavClosedStyle,
    type PlayerViewMoreStyle,
    PLAYER_VIEW_MORE_STYLES,
    type PlayerAppFont,
    PLAYER_APP_FONTS,
    PLAYER_APP_FONT_FAMILY,
    type PlayerScreensaverStyle,
    type PlayerScreensaverSource,
    type PlayerSubtitleMode,
    PLAYER_NAV_ITEMS,
    type PlayerNavItem,
    readPlayerSettings,
    writePlayerSettings,
    PLAYER_HOME_TRAILER_SOURCES,
    PLAYER_SETTINGS_EVENT,
    PLAYER_SETTINGS_KEY,
    normalizePlayerSettings,
} from './playerSettings';
import { loadKotlinSettingsCommit, nativeScreenOn } from '../plex-client/nativePlexClient';
import { usePlayerSettings } from './usePlayerSettings';
import { formatPlayerDate } from './playerUtils';
import { RowHeaderMark } from '../shared/RowHeaderMark';
import type { PlayerSection } from './types';
import {
    isPlexClientApp,
    isPhoneUi,
    isPlexDirectMode,
    normalizePortalBaseUrl,
    readHomeAutoSignIn,
    readStoredPortalBaseUrl,
    readStoredWtRelayUrl,
    writeStoredPortalBaseUrl,
    writeHomeAutoSignIn,
    writeStoredWtRelayUrl,
} from '../plex-client/config';
import { PLAYER_APP_BASE, PLAYER_NAVIGATE_EVENT } from './paths';
import { isWatchTogetherAvailable } from './watchTogetherClient';
import { readPerfFlags, writePerfFlags } from './PlayerPerfOverlay';
import { NativeSettingsBridge } from './NativeSettingsBridge';
import { useNativePhoneSettings } from './useNativePhoneSettings';
import { isNativePhoneHomeSupported } from '../plex-client/nativePhoneHome';
import { readDocumentZoom, readRectZoom } from '../shared/ui';
import { isNativeHomeSupported, nativeToast } from '../plex-client/nativeHome';
import { playerAccentCss } from './playerAppearance';
import { previewNavSound } from './navSounds';
import { TvButton } from '../shared/TvButton';
import { ToastContainer, pushToast } from '../shared/toast';
import type { ToastMessage } from '../shared/types';
import { clearLogs, formatLogLine, getLogs, logEvent, subscribeLogs, type AppLogEntry } from './appLogs';

type Props = {
    onBack: () => void;
    isAdmin?: boolean;
};

const sectionClass = 'w-full overflow-hidden rounded-2xl border border-border bg-card';

const isTvShell = () => {
    try {
        return document.documentElement?.dataset?.tv === '1'
            || window.__PLEX_CLIENT__?.isTv === true;
    } catch {
        return false;
    }
};

const readAppVersion = (): string => {
    try {
        const fromWindow = String(window.__PLEX_CLIENT__?.appVersion || '').trim();
        if (fromWindow) return fromWindow;
    } catch {
        /* ignore */
    }
    try {
        return String(process.env.PLEX_CLIENT_APP_VERSION || '').trim();
    } catch {
        return '';
    }
};

const tvRowClass = 'smp-settings-row flex w-full items-center justify-between gap-6 rounded-[1.4rem] border border-white/10 bg-gradient-to-b from-white/[0.06] to-white/[0.02] px-6 py-4 text-left outline-none';

type TvToggleRowProps = {
    title: string;
    description?: string;
    checked: boolean;
    onChange: (next: boolean) => void;
};

/** Diagnostics: frame meter and switches to compare row-change cost on a real TV. */
const PerfDiagnosticsRows: React.FC = () => {
    const { t } = useDiscoverI18n();
    const [flags, setFlags] = useState(() => readPerfFlags());
    const set = (patch: Parameters<typeof writePerfFlags>[0]) => setFlags(writePerfFlags(patch));
    return (
        <>
            <TvToggleRow
                title={t('mediaPlayerPage.perfOverlay')}
                description={t('mediaPlayerPage.perfOverlayHint')}
                checked={flags.overlay}
                onChange={(checked) => set({ overlay: checked })}
            />
            {flags.overlay ? (
                <>
                    <TvToggleRow
                        title={t('mediaPlayerPage.perfNoBillboard')}
                        description={t('mediaPlayerPage.perfNoBillboardHint')}
                        checked={flags.noBillboard}
                        onChange={(checked) => set({ noBillboard: checked })}
                    />
                    <TvToggleRow
                        title={t('mediaPlayerPage.perfNoFocusFx')}
                        description={t('mediaPlayerPage.perfNoFocusFxHint')}
                        checked={flags.noFocusFx}
                        onChange={(checked) => set({ noFocusFx: checked })}
                    />
                </>
            ) : null}
        </>
    );
};

const TvToggleRow: React.FC<TvToggleRowProps> = ({ title, description, checked, onChange }) => {
    const { t } = useDiscoverI18n();
    return (
        <TvButton
            type="button"
            data-tv-item="1"
            data-tv-action="1"
            data-tv-row="1"
            onClick={() => onChange(!checked)}
            className={tvRowClass}
        >
            <span className="min-w-0">
                <span className="block text-[1.1rem] font-bold leading-tight text-text">{title}</span>
                {description ? <span className="mt-1 block text-sm leading-snug text-muted">{description}</span> : null}
            </span>
            <span className="inline-flex shrink-0 items-center gap-3">
                <span className={`text-sm font-black uppercase tracking-[0.12em] ${checked ? 'text-plex' : 'text-muted'}`}>
                    {checked ? t('mediaPlayerPage.settingsOn') : t('mediaPlayerPage.settingsOff')}
                </span>
                <span className="smp-switch" data-on={checked ? '1' : undefined} aria-hidden>
                    <span className="smp-switch-knob" />
                </span>
            </span>
        </TvButton>
    );
};

/** fontFamily: show the label in that face (App font picker). */
type TvChoice = { value: string; label: string; icon?: React.ReactNode; fontFamily?: string };

const ChoiceLabel: React.FC<{ row: TvChoice | undefined }> = ({ row }) => (
    row?.fontFamily
        // Menu sheets force their own face with !important; the preview rule reads this variable.
        ? <span data-font-preview="1" style={{ ['--preview-font' as string]: row.fontFamily }}>{row.label}</span>
        : <>{row?.label || '—'}</>
);

type TvChoiceRowProps = {
    title: string;
    description?: string;
    value: string;
    options: TvChoice[];
    onChange: (value: string) => void;
};

const TvChoiceRow: React.FC<TvChoiceRowProps> = ({ title, description, value, options, onChange }) => {
    const [open, setOpen] = useState(false);
    const triggerRef = useRef<HTMLButtonElement | null>(null);
    const selected = options.find((row) => row.value === value) || options[0];

    const closePicker = useCallback(() => {
        setOpen(false);
        try {
            delete document.documentElement.dataset.tvMenuOpen;
        } catch {
            /* ignore */
        }
        // Portal unmount drops focus to body; put it back on the settings row.
        window.requestAnimationFrame(() => {
            triggerRef.current?.focus({ preventScroll: true });
        });
    }, []);

    const openPicker = useCallback(() => {
        setOpen(true);
        try {
            document.documentElement.dataset.tvMenuOpen = '1';
        } catch {
            /* ignore */
        }
    }, []);

    useEffect(() => {
        if (!open) return undefined;
        const id = window.setTimeout(() => {
            const sheet = document.querySelector('[data-tv-settings-choice="1"]');
            const target = sheet?.querySelector<HTMLElement>('[data-tv-settings-primary="1"]')
                || sheet?.querySelector<HTMLElement>('[data-tv-item="1"]');
            target?.focus({ preventScroll: true });
            const scroller = sheet?.querySelector<HTMLElement>('[data-tv-overlay-scroll="1"]');
            if (scroller) scroller.scrollTop = 0;
        }, 30);
        const close = () => closePicker();
        window.addEventListener('smp-tv-overlay-close', close);
        return () => {
            window.clearTimeout(id);
            window.removeEventListener('smp-tv-overlay-close', close);
        };
    }, [open, closePicker]);

    return (
        <>
            <TvButton
                ref={triggerRef}
                type="button"
                data-tv-item="1"
                data-tv-action="1"
                data-tv-row="1"
                onClick={openPicker}
                className={tvRowClass}
            >
                <span className="min-w-0">
                    <span className="block text-[1.1rem] font-bold leading-tight text-text">{title}</span>
                    {description ? <span className="mt-1 block text-sm leading-snug text-muted">{description}</span> : null}
                </span>
                <span className="smp-settings-chip inline-flex shrink-0 items-center gap-2 rounded-full px-4 py-1.5 text-base font-bold text-white/90">
                    {selected?.icon}
                    <ChoiceLabel row={selected} />
                    <ChevronRight className="h-[1.1em] w-[1.1em] opacity-60" strokeWidth={2.5} aria-hidden />
                </span>
            </TvButton>
            {open && typeof document !== 'undefined' ? createPortal(
                <div
                    className="fixed inset-0 z-[3500] flex justify-end bg-black/35"
                    data-tv-context-backdrop="1"
                    data-tv-settings-dialog="1"
                    onClick={(event) => {
                        if (event.target === event.currentTarget) closePicker();
                    }}
                >
                    <div
                        role="menu"
                        aria-label={title}
                        data-tv-item-menu="1"
                        data-tv-context-sheet="1"
                        data-tv-settings-choice="1"
                        className="player-context-sheet flex max-h-full w-[min(30rem,48vw)] min-w-[22rem] flex-col overflow-hidden outline-none"
                        onClick={(event) => event.stopPropagation()}
                    >
                        <div className="shrink-0 px-1 pb-3 pt-1">
                            <h2 className="truncate text-[1.35rem] font-bold leading-tight tracking-tight text-white">
                                {title}
                            </h2>
                            {description ? (
                                <p className="mt-1.5 text-sm leading-snug text-white/50">{description}</p>
                            ) : null}
                        </div>
                        <div
                            className="min-h-0 flex-1 overflow-y-auto overscroll-contain hide-scrollbar"
                            data-tv-overlay-scroll="1"
                        >
                            {options.map((row) => {
                                const isSelected = row.value === value;
                                return (
                                    <TvButton
                                        key={row.value}
                                        type="button"
                                        role="menuitem"
                                        className={`flex w-full items-center justify-between gap-3 px-3.5 py-3 text-left text-[1.02rem] font-semibold tracking-tight outline-none ${
                                            isSelected ? 'text-white' : 'text-white/90'
                                        }`}
                                        data-tv-item="1"
                                        data-tv-menu-item="1"
                                        data-tv-action="1"
                                        data-tv-settings-primary={isSelected ? '1' : undefined}
                                        aria-checked={isSelected}
                                        onClick={() => {
                                            onChange(row.value);
                                            closePicker();
                                        }}
                                    >
                                        <span className="inline-flex min-w-0 items-center gap-2.5 truncate">
                                            {row.icon}
                                            <ChoiceLabel row={row} />
                                        </span>
                                        {isSelected ? (
                                            <Check className="h-5 w-5 shrink-0" strokeWidth={2.75} aria-hidden />
                                        ) : (
                                            <span className="h-5 w-5 shrink-0" aria-hidden />
                                        )}
                                    </TvButton>
                                );
                            })}
                        </div>
                    </div>
                </div>,
                document.body,
            ) : null}
        </>
    );
};

type TvReorderItem = { id: string; label: string };

const TvReorderList: React.FC<{
    title: string;
    description?: string;
    items: TvReorderItem[];
    onMove: (index: number, delta: -1 | 1) => void;
    onReset?: () => void;
    resetLabel?: string;
}> = ({ title, description, items, onMove, onReset, resetLabel }) => {
    const { t } = useDiscoverI18n();
    if (!items.length) return null;
    return (
        <section className="flex flex-col gap-3" data-tv-row="1">
            <div className="flex items-start justify-between gap-3 px-1">
                <div className="min-w-0">
                    <h2 className="text-xs font-black uppercase tracking-widest text-muted">{title}</h2>
                    {description ? <p className="mt-1 text-sm text-muted">{description}</p> : null}
                </div>
                {onReset ? (
                    <TvButton
                        type="button"
                        data-tv-item="1"
                        data-tv-action="1"
                        onClick={onReset}
                        className="shrink-0 rounded-lg border border-white/10 bg-white/5 px-3 py-1.5 text-xs font-bold text-muted outline-none"
                    >
                        {resetLabel || t('mediaPlayerPage.homeRowReset')}
                    </TvButton>
                ) : null}
            </div>
            <div className="flex flex-col gap-2">
                {items.map((item, index) => (
                    <div
                        key={item.id}
                        data-ns-reorder="1"
                        className="flex items-center gap-3 rounded-[1.4rem] border border-white/10 bg-gradient-to-b from-white/[0.06] to-white/[0.02] px-4 py-3"
                    >
                        <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-white/10 text-sm font-bold tabular-nums text-white/80">
                            {index + 1}
                        </span>
                        <p className="min-w-0 flex-1 truncate text-base font-bold text-text">{item.label}</p>
                        <TvButton
                            type="button"
                            data-tv-item="1"
                            data-tv-action="1"
                            disabled={index === 0}
                            data-ns-up="1"
                            onClick={() => onMove(index, -1)}
                            className="rounded-full border border-white/10 bg-white/5 p-2.5 text-muted outline-none disabled:opacity-30"
                            aria-label={t('mediaPlayerPage.homeRowMoveUp')}
                        >
                            <ChevronUp className="h-4 w-4" />
                        </TvButton>
                        <TvButton
                            type="button"
                            data-tv-item="1"
                            data-tv-action="1"
                            disabled={index === items.length - 1}
                            data-ns-down="1"
                            onClick={() => onMove(index, 1)}
                            className="rounded-full border border-white/10 bg-white/5 p-2.5 text-muted outline-none disabled:opacity-30"
                            aria-label={t('mediaPlayerPage.homeRowMoveDown')}
                        >
                            <ChevronDown className="h-4 w-4" />
                        </TvButton>
                    </div>
                ))}
            </div>
        </section>
    );
};

const copyText = async (text: string): Promise<boolean> => {
    try {
        await navigator.clipboard.writeText(text);
        return true;
    } catch {
        try {
            const area = document.createElement('textarea');
            area.value = text;
            area.style.position = 'fixed';
            area.style.opacity = '0';
            document.body.appendChild(area);
            area.select();
            const ok = document.execCommand('copy');
            area.remove();
            return ok;
        } catch {
            return false;
        }
    }
};

/** Settings > Logs: what this device is doing and what went wrong, for troubleshooting. */
const LogsPanel: React.FC<{ appVersion: string; displayInfo: string; tvShell: boolean; serverNames: string[] }> = ({
    appVersion,
    displayInfo,
    tvShell,
    serverNames,
}) => {
    const [, setTick] = useState(0);
    const [copied, setCopied] = useState(false);
    useEffect(() => subscribeLogs(() => setTick((n) => n + 1)), []);
    const all = getLogs();
    const limit = tvShell ? 6 : 14;
    const pick = (test: (row: AppLogEntry) => boolean) => all.filter(test).slice(-limit).reverse();
    const home = pick((row) => row.kind === 'home');
    const server = pick((row) => row.kind === 'server');
    const events = pick((row) => row.kind !== 'home' && row.kind !== 'server');
    const device = [
        `Version ${appVersion || 'unknown'}`,
        `${tvShell ? 'TV' : 'Phone or tablet'}${serverNames.length ? `, servers: ${serverNames.join(', ')}` : ''}`,
        displayInfo,
        (() => {
            try {
                const flags = readPerfFlags();
                return `Page ${window.innerWidth}x${window.innerHeight} css px, ratio ${window.devicePixelRatio}, zoom ${readDocumentZoom()} (rects ${readRectZoom()}), native ${flags.nativeHome ? 'on' : 'off'}${isNativeHomeSupported() ? '' : ' (unsupported)'}`;
            } catch {
                return '';
            }
        })(),
    ].filter(Boolean);
    const report = [
        '--- Device ---',
        ...device,
        '--- Home loads ---',
        ...home.map(formatLogLine),
        '--- Server problems ---',
        ...server.map(formatLogLine),
        '--- Events ---',
        ...events.map(formatLogLine),
    ].join('\n');
    const buttonClass = `${tvRowClass} !w-auto`;
    const line = (key: string, text: string) => (
        <p key={key} className="break-words text-sm leading-snug text-muted">{text}</p>
    );
    const section = (title: string, rows: string[], empty: string) => (
        <div className="flex flex-col gap-1.5">
            <h2 className="text-xs font-black uppercase tracking-widest text-muted">{title}</h2>
            {rows.length ? rows.map((text, index) => line(`${title}:${index}`, text)) : line(`${title}:none`, empty)}
        </div>
    );
    return (
        <section className="flex flex-col gap-5">
            <div className="flex flex-wrap gap-3">
                {!tvShell ? (
                    <TvButton
                        type="button"
                        data-tv-item="1"
                        data-tv-action="1"
                        data-tv-row="1"
                        className={buttonClass}
                        onClick={() => {
                            void copyText(report).then((ok) => {
                                setCopied(ok);
                                window.setTimeout(() => setCopied(false), 2500);
                            });
                        }}
                    >
                        {copied ? 'Copied' : 'Copy logs'}
                    </TvButton>
                ) : null}
                <TvButton
                    type="button"
                    data-tv-item="1"
                    data-tv-action="1"
                    data-tv-row="1"
                    className={buttonClass}
                    onClick={() => clearLogs()}
                >
                    Clear logs
                </TvButton>
            </div>
            {section('This device', device, '')}
            {section('Home loads', home.map(formatLogLine), 'Nothing yet. Open Home and come back.')}
            {section('Server problems', server.map(formatLogLine), 'No failed requests recorded.')}
            {section('Events and errors', events.map(formatLogLine), 'Nothing recorded.')}
        </section>
    );
};

/** A titled group of rows on a TV settings tab (the native screen draws the heading too). */
const TvSettingsSection: React.FC<{ title: string; children: React.ReactNode }> = ({ title, children }) => (
    <div className="flex flex-col gap-3">
        <h2 className="text-xs font-black uppercase tracking-widest text-muted">{title}</h2>
        {children}
    </div>
);

// TV uses its own grouping (home / menu & libraries / playback / audio / title pages / appearance / screensaver / account).
type SettingsTabId = 'home' | 'player' | 'titles' | 'servers' | 'connection'
    | 'layout' | 'playback' | 'audio' | 'display' | 'screensaver' | 'account' | 'logs';

const SettingsTabBar: React.FC<{
    tabs: Array<{ id: SettingsTabId; label: string }>;
    value: SettingsTabId;
    onChange: (id: SettingsTabId) => void;
    tv: boolean;
}> = ({ tabs, value, onChange, tv }) => (
    <div
        className="flex flex-wrap justify-center gap-2"
        role="tablist"
        data-tv-settings-tabs={tv ? '1' : undefined}
        data-tv-row={tv ? '1' : undefined}
    >
        {tabs.map((row) => {
            const selected = value === row.id;
            return (
                <TvButton
                    key={row.id}
                    type="button"
                    role="tab"
                    aria-selected={selected}
                    aria-current={selected ? 'page' : undefined}
                    data-tv-item={tv ? '1' : undefined}
                    data-tv-action={tv ? '1' : undefined}
                    data-tv-key={tv ? `settings-tab-${row.id}` : undefined}
                    onClick={() => onChange(row.id)}
                    onFocus={() => { if (tv) onChange(row.id); }}
                    className={tv
                        // TV: the same tabs as the Browse screen (Recommended / Browse / Collections).
                        ? 'player-library-tab-pill rounded-full border px-4 py-2 text-sm font-bold outline-none'
                        : `player-library-tab-pill rounded-full border px-4 py-2 text-sm font-bold outline-none ${
                            selected
                                ? 'border-plex/50 bg-plex/15 text-plex'
                                : 'border-border bg-white/5 text-muted hover:text-text'
                        }`}
                >
                    {row.label}
                </TvButton>
            );
        })}
    </div>
);

const HERO_MODE_VALUES = [
    'off',
    'trending_week',
    'continue_watching',
    'seasonal_halloween',
    'seasonal_christmas',
    'seasonal_nye',
    'seasonal_easter',
    'seasonal_thanksgiving',
    'recently_added',
    'most_watched',
    'unwatched_picks',
    'new_releases',
    'random_spotlight',
] as const;

type HeroMode = typeof HERO_MODE_VALUES[number];

export const MediaPlayerSettings: React.FC<Props> = ({ onBack, isAdmin = false }) => {
    const { t, locale } = useDiscoverI18n();
    const tvShell = isTvShell();
    const isNativeHomeSupportedApp = () => Boolean((window as unknown as { Capacitor?: { isNativePlatform?: () => boolean } }).Capacitor?.isNativePlatform?.());
    const nativeSettingsOn = tvShell && readPerfFlags().nativeHome && isNativeHomeSupported();
    useEffect(() => {
        if (nativeSettingsOn || !isNativeHomeSupportedApp()) return;
        logEvent('app', `Settings shown as web page (${tvShell ? 'TV' : 'phone'} layout): native ${readPerfFlags().nativeHome ? 'on' : 'off'}, supported ${isNativeHomeSupported() ? 'yes' : 'no'}, tv mark ${document.documentElement.dataset.tv || 'none'}`);
    }, [tvShell, nativeSettingsOn]);
    const [appVersion, setAppVersion] = useState(readAppVersion);
    const canEditHero = isAdmin || (typeof window !== 'undefined' && Boolean(window.__PLEX_CLIENT__));
    // Phone Home has no hero: its options move out, keeping the Continue Watching poster toggle.
    const phoneUi = !tvShell && isPhoneUi();
    // Native phone Settings (beta): the page below keeps running and feeds it.
    useNativePhoneSettings(phoneUi && readPlayerSettings().nativePhoneUi === true && isNativePhoneHomeSupported());
    // The phone app uses the TV app's tabs and sections, in the same places (touch works on them).
    // TV-only rows (screensaver, focus ring, nav style...) are left out on the phone.
    const tvLayout = tvShell || (phoneUi && isPlexDirectMode());
    const [settings, updateSettings, { dirty: playerDirty, saving: playerSaving, saveSettings, discardSettings }] = usePlayerSettings();
    // Device-only, saved straight away (not part of the synced player settings).
    const [homeAutoSignIn, setHomeAutoSignIn] = useState(readHomeAutoSignIn);
    const showHomeAutoSignIn = tvShell && isPlexDirectMode();
    const [libraries, setLibraries] = useState<PlayerSection[]>([]);
    const [servers, setServers] = useState<Array<{ id: string; name: string; enabled: boolean }>>([]);
    const [saveState, setSaveState] = useState<'idle' | 'saved' | 'error'>('idle');
    const [toasts, setToasts] = useState<ToastMessage[]>([]);
    const toastNode = <ToastContainer toasts={toasts} setToasts={setToasts} />;
    const [settingsTab, setSettingsTab] = useState<SettingsTabId>('home');
    const showPortalUrlField = isPlexClientApp();
    // Watch Together runs on Open Watch Party now: no relay address to enter.
    const showWtRelayField = false;
    const showConnectionTab = showPortalUrlField || showWtRelayField || isWatchTogetherAvailable();
    const [portalUrlDraft, setPortalUrlDraft] = useState(() => readStoredPortalBaseUrl());
    const [portalUrlBaseline, setPortalUrlBaseline] = useState(() => readStoredPortalBaseUrl());
    const [portalError, setPortalError] = useState('');
    const [wtRelayDraft, setWtRelayDraft] = useState(() => readStoredWtRelayUrl());
    const [wtRelayBaseline, setWtRelayBaseline] = useState(() => readStoredWtRelayUrl());
    const [wtRelayError, setWtRelayError] = useState('');
    const [heroMode, setHeroMode] = useState<HeroMode>('trending_week');
    const [heroSeasonalOnly, setHeroSeasonalOnly] = useState(false);
    const [cwSeasonPoster, setCwSeasonPoster] = useState(false);
    const [heroBaseline, setHeroBaseline] = useState<{
        mode: HeroMode;
        seasonalInWindowOnly: boolean;
        continueWatchingSeasonPoster: boolean;
    } | null>(null);
    const [heroSaving, setHeroSaving] = useState(false);
    const qualityOptions = [
        { id: 'auto', label: t('mediaPlayerPage.qualityAuto') },
        { id: 'original', label: t('mediaPlayerPage.qualityOriginal') },
        ...PLAYER_QUALITY_CHOICES.filter((row) => row.id !== 'original').map((row) => ({ id: row.id, label: row.label })),
    ];
    const subtitleOptions: Array<{ id: PlayerSubtitleMode; label: string }> = [
        { id: 'off', label: t('mediaPlayerPage.subtitleModeOff') },
        { id: 'forced', label: t('mediaPlayerPage.subtitleModeForced') },
        { id: 'always', label: t('mediaPlayerPage.subtitleModeAlways') },
    ];
    const heroModeOptions = useMemo(() => ([
        { value: 'off', label: t('mediaPlayerPage.homeHeroModeOff') },
        { value: 'trending_week', label: t('mediaPlayerPage.homeHeroModeTrending') },
        { value: 'continue_watching', label: t('mediaPlayerPage.homeHeroModeContinueWatching') },
        { value: 'seasonal_halloween', label: t('mediaPlayerPage.homeHeroModeHalloween') },
        { value: 'seasonal_christmas', label: t('mediaPlayerPage.homeHeroModeChristmas') },
        { value: 'seasonal_nye', label: t('mediaPlayerPage.homeHeroModeNye') },
        { value: 'seasonal_easter', label: t('mediaPlayerPage.homeHeroModeEaster') },
        { value: 'seasonal_thanksgiving', label: t('mediaPlayerPage.homeHeroModeThanksgiving') },
        { value: 'recently_added', label: t('mediaPlayerPage.homeHeroModeRecentlyAdded') },
        { value: 'most_watched', label: t('mediaPlayerPage.homeHeroModeMostWatched') },
        { value: 'unwatched_picks', label: t('mediaPlayerPage.homeHeroModeUnwatchedPicks') },
        { value: 'new_releases', label: t('mediaPlayerPage.homeHeroModeNewReleases') },
        { value: 'random_spotlight', label: t('mediaPlayerPage.homeHeroModeRandomSpotlight') },
    ]), [t]);

    useEffect(() => {
        let cancelled = false;
        fetchMediaPlayerLibraries()
            .then((data) => {
                if (!cancelled && !data.stale) setLibraries(data.libraries || []);
            })
            .catch(() => {
                if (!cancelled) setLibraries([]);
            });
        return () => { cancelled = true; };
    }, []);

    useEffect(() => {
        const refresh = () => {
            void fetchMediaPlayerLibraries()
                .then((data) => {
                    if (!data.stale) setLibraries(data.libraries || []);
                })
                .catch(() => undefined);
        };
        window.addEventListener(PLAYER_SERVERS_EVENT, refresh);
        return () => window.removeEventListener(PLAYER_SERVERS_EVENT, refresh);
    }, []);

    useEffect(() => {
        if (typeof window === 'undefined' || !window.__PLEX_CLIENT__) return undefined;
        let cancelled = false;
        fetchMediaPlayerServers()
            .then((data) => {
                if (!cancelled) setServers(Array.isArray(data?.servers) ? data.servers : []);
            })
            .catch(() => {
                if (!cancelled) setServers([]);
            });
        return () => { cancelled = true; };
    }, []);

    const toggleServer = async (id: string) => {
        const next = servers.map((server) => (
            server.id === id ? { ...server, enabled: !server.enabled } : server
        ));
        if (!next.some((server) => server.enabled)) return;
        const enabledIds = new Set(next.filter((server) => server.enabled).map((server) => server.id));
        setServers(next);
        const previousLibraries = libraries;
        setLibraries((current) => current.filter((library) => {
            const key = String(library.key || '');
            const cut = key.indexOf('::');
            if (cut <= 0) return true;
            return enabledIds.has(key.slice(0, cut));
        }));
        const saved = await saveMediaPlayerServers(next.filter((server) => server.enabled).map((server) => server.id)).catch(() => null);
        if (saved?.servers) {
            setServers(saved.servers);
            notifyPlayerServersChanged();
        } else {
            setServers(servers);
            setLibraries(previousLibraries);
        }
    };

    const serverSettings = servers.length > 1 ? (
        <div className="mb-4 space-y-2">
            <h2 className="text-xs font-black uppercase tracking-widest text-muted">{t('mediaPlayerPage.plexServers')}</h2>
            <p className="text-sm text-muted">{t('mediaPlayerPage.plexServersHint')}</p>
            {servers.map((server) => (
                tvShell ? (
                    <TvToggleRow
                        key={server.id}
                        title={server.name}
                        checked={server.enabled}
                        onChange={() => { void toggleServer(server.id); }}
                    />
                ) : (
                    <SettingsToggleRow
                        key={server.id}
                        title={server.name}
                        checked={server.enabled}
                        onChange={() => { void toggleServer(server.id); }}
                    />
                )
            ))}
        </div>
    ) : null;

    useEffect(() => {
        if (!canEditHero) return undefined;
        let cancelled = false;
        fetchMediaPlayerHomeHeroConfig()
            .then((data) => {
                if (cancelled) return;
                const mode = HERO_MODE_VALUES.includes(data?.mode as HeroMode)
                    ? (data.mode as HeroMode)
                    : 'trending_week';
                const seasonalInWindowOnly = data?.seasonalInWindowOnly === true;
                const continueWatchingSeasonPoster = data?.continueWatchingSeasonPoster === true;
                setHeroMode(mode);
                setHeroSeasonalOnly(seasonalInWindowOnly);
                setCwSeasonPoster(continueWatchingSeasonPoster);
                setHeroBaseline({ mode, seasonalInWindowOnly, continueWatchingSeasonPoster });
            })
            .catch(() => {
                if (!cancelled) setHeroBaseline(null);
            });
        return () => { cancelled = true; };
    }, [canEditHero]);

    const rowLabels = useMemo(() => ({
        continueWatching: t('mediaPlayerPage.continueWatching'),
        onNow: t('mediaPlayerPage.liveTvOnNow'),
        recents: t('mediaPlayerPage.recents'),
    }), [t]);
    const continueWatchingSortOptions = useMemo(() => ([
        { value: 'releaseDate', label: t('mediaPlayerPage.continueWatchingSortReleaseDate') },
        { value: 'plex', label: t('mediaPlayerPage.continueWatchingSortPlex') },
        { value: 'recentlyWatched', label: t('mediaPlayerPage.continueWatchingSortRecentlyWatched') },
        { value: 'title', label: t('mediaPlayerPage.continueWatchingSortTitle') },
        { value: 'titleDesc', label: t('mediaPlayerPage.continueWatchingSortTitleDesc') },
        { value: 'oldestReleased', label: t('mediaPlayerPage.continueWatchingSortOldestReleased') },
        { value: 'oldestWatched', label: t('mediaPlayerPage.continueWatchingSortOldestWatched') },
        { value: 'recentlyAdded', label: t('mediaPlayerPage.continueWatchingSortRecentlyAdded') },
        { value: 'mostProgress', label: t('mediaPlayerPage.continueWatchingSortMostProgress') },
        { value: 'leastProgress', label: t('mediaPlayerPage.continueWatchingSortLeastProgress') },
        { value: 'timeLeft', label: t('mediaPlayerPage.continueWatchingSortTimeLeft') },
        { value: 'moviesFirst', label: t('mediaPlayerPage.continueWatchingSortMoviesFirst') },
        { value: 'showsFirst', label: t('mediaPlayerPage.continueWatchingSortShowsFirst') },
    ]), [t]);
    const screensaverSourceOptions = useMemo(() => (
        PLAYER_SCREENSAVER_SOURCES.map((value) => ({
            value,
            label: t(PLAYER_SCREENSAVER_SOURCE_LABEL_KEYS[value]),
        }))
    ), [t]);

    const orderedRowIds = applyHomeRowOrder(defaultHomeRowIds(), settings.homeRowOrder);
    const orderedLibraries = applyLibraryNavOrder(libraries, settings.libraryNavOrder);
    // What the native Settings shadow check (NativeSettingsBridge) needs to ask Kotlin for the same rows: the draft on screen and the page's own lists.
    if (tvShell && typeof window !== 'undefined') {
        (window as unknown as { __SMP_SETTINGS_SHADOW?: unknown }).__SMP_SETTINGS_SHADOW = {
            settings,
            locale,
            cwSeasonPoster,
            save: {
                hero: {
                    mode: heroMode, seasonal: heroSeasonalOnly, cw: cwSeasonPoster,
                    savedMode: heroBaseline?.mode ?? heroMode, savedSeasonal: heroBaseline?.seasonalInWindowOnly ?? heroSeasonalOnly, savedCw: heroBaseline?.continueWatchingSeasonPoster ?? cwSeasonPoster,
                },
                portal: showPortalUrlField ? portalUrlDraft : portalUrlBaseline, portalSaved: portalUrlBaseline,
                relay: showWtRelayField ? wtRelayDraft : wtRelayBaseline, relaySaved: wtRelayBaseline,
            },
            libraries: libraries.map((library) => ({ key: library.key, title: library.title, type: library.type, serverId: library.serverId || '', serverName: library.serverName || '' })),
            account: {
                showAutoSignIn: showHomeAutoSignIn,
                autoSignIn: homeAutoSignIn,
                servers: servers.map((server) => ({ id: server.id, name: server.name, enabled: server.enabled })),
                showPortal: showPortalUrlField,
                portalUrl: portalUrlDraft,
                portalSaved: Boolean(portalUrlBaseline),
                portalError,
                joinAvailable: isWatchTogetherAvailable(),
            },
        };
    }
    // Hearts apply the moment they change (sidebar, library row, Home rows): no Save needed.
    // On a TV it is easy to change one and press Back, which used to drop it unsaved.
    const saveLibraryPicks = (next: HomeLibraryPicks) => {
        updateSettings({ homeLibraries: next });
        const saved = { ...readPlayerSettings(), homeLibraries: next };
        writePlayerSettings(saved);
        invalidatePlayerHomeCache();
        void saveMediaPlayerSettings(saved).catch(() => undefined);
    };

    // Kotlin computed what a row press changes (NativeSettingsBridge, smpNativeScreens=settingsPress): take it as the draft, like the row's own onChange would.
    if (tvShell && typeof window !== 'undefined') {
        (window as unknown as { __SMP_SETTINGS_APPLY?: unknown }).__SMP_SETTINGS_APPLY = (patch: { settings: Record<string, unknown>; cwSeasonPoster: boolean; immediate: boolean; sound?: string }) => {
            updateSettings(patch.settings as Partial<typeof settings>);
            if (patch.cwSeasonPoster !== cwSeasonPoster) setCwSeasonPoster(patch.cwSeasonPoster);
            if (patch.immediate) saveLibraryPicks(patch.settings.homeLibraries as HomeLibraryPicks);
            if (patch.sound) previewNavSound(patch.sound as PlayerNavigationSound);
        };
    }

    const hiddenRows = new Set<string>();
    if (!settings.showContinueWatching) hiddenRows.add('continueWatching');
    if (!settings.showOnNowHome) hiddenRows.add('onNow');

    // Away quality: "Same as home" keeps one quality everywhere (the old behaviour).
    const remoteQualityOptions = [
        { value: '', label: t('mediaPlayerPage.remoteQualitySame') },
        ...qualityOptions.map((row) => ({ value: row.id, label: row.label })),
    ];
    // Each shape shows next to its name, drawn the way row headers will draw it.
    // Settings → Sidebar items: one switch per item, on = shown. Downloads only exists off TV.
    const sidebarItemLabels: Record<PlayerNavItem, string> = {
        watchlist: t('mediaPlayerPage.navWatchlist'),
        history: t('mediaPlayerPage.navInsights'),
        livetv: t('mediaPlayerPage.navLiveTv'),
        downloads: t('mediaPlayerPage.navDownloads'),
        search: t('mediaPlayerPage.navSearch'),
    };
    const sidebarItemRows = PLAYER_NAV_ITEMS
        .filter((item) => !(tvShell && item === 'downloads'))
        .map((item) => ({
            item,
            title: t('mediaPlayerPage.sidebarItemShow', { name: sidebarItemLabels[item] }),
            shown: !settings.hiddenNavItems.includes(item),
        }));
    const setSidebarItemShown = (item: PlayerNavItem, shown: boolean) => {
        const hidden = settings.hiddenNavItems.filter((row) => row !== item);
        updateSettings({ hiddenNavItems: shown ? hidden : [...hidden, item] });
    };
    const rowMarkerOptions = useMemo(() => PLAYER_ROW_MARKERS.map((marker) => ({
        value: marker,
        label: t(`mediaPlayerPage.rowMarker_${marker}`),
        icon: marker === 'none' ? undefined : (
            <span className="inline-flex items-center"><RowHeaderMark marker={marker} /></span>
        ),
    })), [t]);
    // Each colour shows as a swatch beside its name.
    const accentColorOptions = useMemo(() => PLAYER_ACCENT_COLORS.map((accent) => ({
        value: accent,
        label: t(`mediaPlayerPage.accentColor_${accent}`),
        icon: (
            <span
                className="inline-block h-4 w-4 rounded-full ring-1 ring-white/25"
                style={{ background: playerAccentCss(accent) }}
                aria-hidden
            />
        ),
    })), [t]);
    const navigationSoundOptions = useMemo(() => PLAYER_NAVIGATION_SOUNDS.map((sound) => ({
        value: sound,
        label: t(`mediaPlayerPage.navigationSound_${sound}`),
    })), [t]);
    const focusRingWidthOptions = useMemo(() => PLAYER_FOCUS_RING_WIDTHS.map((value) => ({
        value,
        label: t(`mediaPlayerPage.focusRingWidth_${value}`),
    })), [t]);
    const posterCornerOptions = useMemo(() => PLAYER_POSTER_CORNERS.map((value) => ({
        value,
        label: t(`mediaPlayerPage.posterCorners_${value}`),
    })), [t]);
    const textSizeOptions = useMemo(() => PLAYER_TEXT_SIZES.map((value) => ({
        value,
        label: t(`mediaPlayerPage.textSize_${value}`),
    })), [t]);
    const appFontOptions = useMemo(() => PLAYER_APP_FONTS.map((value) => ({
        value,
        label: t(`mediaPlayerPage.appFont_${value}`),
        fontFamily: PLAYER_APP_FONT_FAMILY[value],
    })), [t]);
    const viewMoreStyleOptions = useMemo(() => PLAYER_VIEW_MORE_STYLES.map((value) => ({
        value,
        label: t(`mediaPlayerPage.viewMoreStyle_${value}`),
    })), [t]);
    const navClosedStyleOptions = useMemo(() => ([
        { value: 'blend', label: t('mediaPlayerPage.navClosedStyle_blend') },
        { value: 'panel', label: t('mediaPlayerPage.navClosedStyle_panel') },
    ]), [t]);
    const navStyleOptions = useMemo(() => ([
        { value: 'labels', label: t('mediaPlayerPage.navStyle_labels') },
        { value: 'icons', label: t('mediaPlayerPage.navStyle_icons') },
    ]), [t]);
    const secondsOptions = (values: readonly number[]) => values.map((value) => ({
        value: String(value),
        label: t('mediaPlayerPage.secondsValue', { count: value }),
    }));
    const screensaverDelayOptions = useMemo(() => PLAYER_SCREENSAVER_DELAYS.map((value) => ({
        value: String(value),
        label: t('mediaPlayerPage.minutesValue', { count: value }),
    })), [t]);
    const screensaverStyleOptions = useMemo(() => PLAYER_SCREENSAVER_STYLES.map((value) => ({
        value,
        label: t(`mediaPlayerPage.screensaverStyle_${value}`),
    })), [t]);
    const screensaverInfoOptions = useMemo(() => PLAYER_SCREENSAVER_INFO.map((value) => ({
        value,
        label: t(`mediaPlayerPage.screensaverInfo_${value}`),
    })), [t]);
    const screensaverClockPosOptions = useMemo(() => PLAYER_SCREENSAVER_CLOCK_POS.map((value) => ({
        value,
        label: t(`mediaPlayerPage.screensaverClockPos_${value}`),
    })), [t]);
    const screensaverWeatherOptions = useMemo(() => PLAYER_SCREENSAVER_WEATHER.map((value) => ({
        value,
        label: t(`mediaPlayerPage.screensaverWeather_${value}`),
    })), [t]);
    const screensaverWeatherPosOptions = useMemo(() => PLAYER_SCREENSAVER_WEATHER_POS.map((value) => ({
        value,
        label: t(`mediaPlayerPage.screensaverWeatherPos_${value}`),
    })), [t]);
    const screensaverWeatherUnitOptions = useMemo(() => PLAYER_SCREENSAVER_WEATHER_UNITS.map((value) => ({
        value,
        label: t(`mediaPlayerPage.screensaverWeatherUnit_${value}`),
    })), [t]);
    const screensaverClockSizeOptions = useMemo(() => PLAYER_SCREENSAVER_CLOCK_SIZES.map((value) => ({
        value,
        label: t(`mediaPlayerPage.screensaverClockSize_${value}`),
    })), [t]);
    const screensaverDimOptions = useMemo(() => PLAYER_SCREENSAVER_DIMS.map((value) => ({
        value,
        label: t(`mediaPlayerPage.screensaverDim_${value}`),
    })), [t]);
    const screensaverTransitionOptions = useMemo(() => PLAYER_SCREENSAVER_TRANSITIONS.map((value) => ({
        value,
        label: t(`mediaPlayerPage.screensaverTransition_${value}`),
    })), [t]);
    const chooseNavigationSound = (value: string) => {
        const sound = value as PlayerNavigationSound;
        updateSettings({ navigationSound: sound });
        previewNavSound(sound);
    };
    // Each option is labelled with a sample date written in that style.
    const dateFormatOptions = useMemo(() => PLAYER_DATE_FORMATS.map((format) => ({
        value: format,
        label: formatPlayerDate('2026-10-21', locale, format),
    })), [locale]);
    const tvAccountTab = showHomeAutoSignIn || servers.length > 1 || showConnectionTab;
    const settingsTabs = useMemo(() => {
        if (tvLayout) {
            const tvRows: Array<{ id: SettingsTabId; label: string }> = [
                { id: 'home', label: t('mediaPlayerPage.settingsTabHome') },
                { id: 'layout', label: t('mediaPlayerPage.settingsTabMenuLibraries') },
                { id: 'playback', label: t('mediaPlayerPage.settingsTabPlayback') },
                { id: 'audio', label: t('mediaPlayerPage.settingsTabAudioSubtitles') },
                { id: 'titles', label: t('mediaPlayerPage.settingsTabTitlePages') },
                { id: 'display', label: t('mediaPlayerPage.settingsTabAppearance') },
            ];
            // An idle screensaver only exists on TV.
            if (tvShell) tvRows.push({ id: 'screensaver', label: t('mediaPlayerPage.settingsTabScreensaver') });
            if (tvAccountTab) tvRows.push({ id: 'account', label: t('mediaPlayerPage.settingsTabAccount') });
            tvRows.push({ id: 'logs', label: t('mediaPlayerPage.settingsTabLogs') });
            return tvRows;
        }
        const rows: Array<{ id: SettingsTabId; label: string }> = [
            { id: 'home', label: t('mediaPlayerPage.settingsTabHome') },
            { id: 'player', label: t('mediaPlayerPage.settingsTabPlayer') },
            { id: 'titles', label: t('mediaPlayerPage.settingsTabTitles') },
        ];
        if (servers.length > 1) rows.push({ id: 'servers', label: t('mediaPlayerPage.settingsTabServers') });
        if (showConnectionTab) rows.push({ id: 'connection', label: t('mediaPlayerPage.settingsTabConnection') });
        return rows;
    }, [servers.length, showConnectionTab, t, tvAccountTab, tvLayout, tvShell]);

    useEffect(() => {
        if (settingsTab === 'servers' && servers.length < 2) setSettingsTab('home');
        if (settingsTab === 'connection' && !showConnectionTab) setSettingsTab('home');
        if (settingsTab === 'account' && !tvAccountTab) setSettingsTab('home');
        // A tab that this layout does not have (the phone has no Screensaver tab).
        if (!settingsTabs.some((row) => row.id === settingsTab)) setSettingsTab('home');
    }, [servers.length, settingsTab, settingsTabs, showConnectionTab, tvAccountTab]);

    const heroDirty = !!heroBaseline && (
        heroMode !== heroBaseline.mode
        || heroSeasonalOnly !== heroBaseline.seasonalInWindowOnly
        || cwSeasonPoster !== heroBaseline.continueWatchingSeasonPoster
    );
    const portalDirty = showPortalUrlField
        && String(portalUrlDraft || '').trim().replace(/\/+$/, '') !== String(portalUrlBaseline || '').trim().replace(/\/+$/, '');
    const wtRelayDirty = showWtRelayField
        && String(wtRelayDraft || '').trim().replace(/\/+$/, '') !== String(wtRelayBaseline || '').trim().replace(/\/+$/, '');
    const dirty = playerDirty || heroDirty || portalDirty || wtRelayDirty;
    const saving = playerSaving || heroSaving;

    useEffect(() => {
        if (dirty) setSaveState('idle');
    }, [dirty]);

    useEffect(() => {
        const sync = () => {
            const next = readAppVersion();
            setAppVersion((prev) => (prev === next ? prev : next));
        };
        sync();
        const id = window.setInterval(sync, 400);
        const stop = window.setTimeout(() => window.clearInterval(id), 3000);
        return () => {
            window.clearInterval(id);
            window.clearTimeout(stop);
        };
    }, []);

    const discardAll = () => {
        discardSettings();
        if (heroBaseline) {
            setHeroMode(heroBaseline.mode);
            setHeroSeasonalOnly(heroBaseline.seasonalInWindowOnly);
            setCwSeasonPoster(heroBaseline.continueWatchingSeasonPoster);
        }
        if (showPortalUrlField) {
            setPortalUrlDraft(portalUrlBaseline);
            setPortalError('');
        }
        if (showWtRelayField) {
            setWtRelayDraft(wtRelayBaseline);
            setWtRelayError('');
        }
    };

    const persistPortalUrl = (): boolean => {
        if (!showPortalUrlField || !portalDirty) return true;
        const raw = String(portalUrlDraft || '').trim();
        if (!raw) {
            writeStoredPortalBaseUrl('');
            setPortalUrlBaseline('');
            setPortalUrlDraft('');
            setPortalError('');
            return true;
        }
        const normalized = normalizePortalBaseUrl(raw);
        if (!normalized.ok) {
            setPortalError(('error' in normalized ? normalized.error : '') || t('mediaPlayerPage.settingsPortalUrlInvalid'));
            return false;
        }
        writeStoredPortalBaseUrl(normalized.url);
        setPortalUrlBaseline(normalized.url);
        setPortalUrlDraft(normalized.url);
        setPortalError('');
        return true;
    };

    const persistWtRelayUrl = (): boolean => {
        if (!showWtRelayField || !wtRelayDirty) return true;
        const raw = String(wtRelayDraft || '').trim();
        if (!raw) {
            writeStoredWtRelayUrl('');
            setWtRelayBaseline('');
            setWtRelayDraft('');
            setWtRelayError('');
            return true;
        }
        const normalized = normalizePortalBaseUrl(raw);
        if (!normalized.ok) {
            setWtRelayError(('error' in normalized ? normalized.error : '') || t('mediaPlayerPage.settingsWtRelayUrlInvalid'));
            return false;
        }
        writeStoredWtRelayUrl(normalized.url);
        setWtRelayBaseline(normalized.url);
        setWtRelayDraft(normalized.url);
        setWtRelayError('');
        return true;
    };

    // The real Save on a TV (smpNativeScreens=settingsSave): Kotlin (`SettingsSave`) works out the writes and puts them where native code reads them (`SettingsCommit`);
    // the page then applies the same writes to its own localStorage and state, so both copies agree at once. Returns null when Kotlin cannot be asked (the page saves itself).
    const saveWithKotlin = async (): Promise<boolean | null> => {
        const heroLive = canEditHero && heroBaseline;
        const get = (k: string) => { try { return window.localStorage.getItem(k) || ''; } catch { return ''; } };
        const res = await loadKotlinSettingsCommit({
            draft: settings,
            saved: readPlayerSettings(),
            direct: get('plexClient.directSettings'),
            hero: {
                mode: heroLive ? heroMode : heroBaseline?.mode ?? heroMode,
                seasonal: heroLive ? heroSeasonalOnly : heroBaseline?.seasonalInWindowOnly ?? heroSeasonalOnly,
                cw: heroLive ? cwSeasonPoster : heroBaseline?.continueWatchingSeasonPoster ?? cwSeasonPoster,
                savedMode: heroBaseline?.mode ?? heroMode,
                savedSeasonal: heroBaseline?.seasonalInWindowOnly ?? heroSeasonalOnly,
                savedCw: heroBaseline?.continueWatchingSeasonPoster ?? cwSeasonPoster,
            },
            portal: showPortalUrlField ? portalUrlDraft : portalUrlBaseline,
            portalSaved: portalUrlBaseline,
            relay: showWtRelayField ? wtRelayDraft : wtRelayBaseline,
            relaySaved: wtRelayBaseline,
        });
        if (!res) return null;
        if (!res.ok) {
            if (res.field === 'relay') setWtRelayError(res.error || t('mediaPlayerPage.settingsWtRelayUrlInvalid'));
            else setPortalError(res.error || t('mediaPlayerPage.settingsPortalUrlInvalid'));
            return false;
        }
        const w = res.writes;
        const put = (key: string) => { if (key in w) { try { if (w[key] === null) window.localStorage.removeItem(key); else window.localStorage.setItem(key, String(w[key])); } catch { /* ignore */ } } };
        if ('plexClient.wtRelayUrl' in w) {
            writeStoredWtRelayUrl(String(w['plexClient.wtRelayUrl'] || ''));
            const url = readStoredWtRelayUrl();
            setWtRelayBaseline(url); setWtRelayDraft(url); setWtRelayError('');
        }
        if ('plexClient.portalBaseUrl' in w) {
            writeStoredPortalBaseUrl(String(w['plexClient.portalBaseUrl'] || ''));
            const url = readStoredPortalBaseUrl();
            setPortalUrlBaseline(url); setPortalUrlDraft(url); setPortalError('');
        }
        if (PLAYER_SETTINGS_KEY in w || 'plexClient.directSettings' in w) {
            put('plexClient.directSettings');
            put(PLAYER_SETTINGS_KEY);
            window.dispatchEvent(new Event(PLAYER_SETTINGS_EVENT));
            // Off the Plex-direct path the server keeps a copy too (direct mode: the same local merge again).
            try { void saveMediaPlayerSettings(normalizePlayerSettings(JSON.parse(get(PLAYER_SETTINGS_KEY)))).catch(() => undefined); } catch { /* ignore */ }
        }
        if ('plexClient.homeHeroConfig' in w) {
            put('plexClient.homeHeroConfig');
            try {
                const hero = JSON.parse(String(w['plexClient.homeHeroConfig'] || '{}')) as { mode?: string; seasonalInWindowOnly?: boolean; continueWatchingSeasonPoster?: boolean };
                const mode = HERO_MODE_VALUES.includes(hero.mode as HeroMode) ? (hero.mode as HeroMode) : heroMode;
                setHeroMode(mode);
                setHeroSeasonalOnly(hero.seasonalInWindowOnly === true);
                setCwSeasonPoster(hero.continueWatchingSeasonPoster === true);
                setHeroBaseline({ mode, seasonalInWindowOnly: hero.seasonalInWindowOnly === true, continueWatchingSeasonPoster: hero.continueWatchingSeasonPoster === true });
                void saveMediaPlayerHomeHeroConfig({ mode, seasonalInWindowOnly: hero.seasonalInWindowOnly === true, continueWatchingSeasonPoster: hero.continueWatchingSeasonPoster === true }).catch(() => undefined);
            } catch { /* ignore */ }
            clearHeroSlidesCache();
        }
        return true;
    };

    const handleSave = async () => {
        try {
            if (nativeScreenOn('settingsSave')) {
                const done = await saveWithKotlin();
                if (done !== null) {
                    if (!done) { setSaveState('error'); return; }
                    setSaveState('saved');
                    if (tvShell && isNativeHomeSupported()) nativeToast(t('mediaPlayerPage.settingsSaved'));
                    else setToasts((prev) => pushToast(prev, t('mediaPlayerPage.settingsSaved'), 'success'));
                    return;
                }
            }
            if (!persistWtRelayUrl() || !persistPortalUrl()) {
                setSaveState('error');
                return;
            }
            if (playerDirty) await saveSettings();
            if (heroDirty && canEditHero) {
                setHeroSaving(true);
                const saved = await saveMediaPlayerHomeHeroConfig({
                    mode: heroMode,
                    seasonalInWindowOnly: heroSeasonalOnly,
                    continueWatchingSeasonPoster: cwSeasonPoster,
                });
                const mode = HERO_MODE_VALUES.includes(saved?.mode as HeroMode)
                    ? (saved.mode as HeroMode)
                    : heroMode;
                const seasonalInWindowOnly = saved?.seasonalInWindowOnly === true;
                const continueWatchingSeasonPoster = saved?.continueWatchingSeasonPoster === true;
                setHeroMode(mode);
                setHeroSeasonalOnly(seasonalInWindowOnly);
                setCwSeasonPoster(continueWatchingSeasonPoster);
                setHeroBaseline({ mode, seasonalInWindowOnly, continueWatchingSeasonPoster });
                clearHeroSlidesCache();
            }
            setSaveState('saved');
            if (tvShell && isNativeHomeSupported()) nativeToast(t('mediaPlayerPage.settingsSaved'));
            else setToasts((prev) => pushToast(prev, t('mediaPlayerPage.settingsSaved'), 'success'));
        } catch {
            setSaveState('error');
            if (tvShell && isNativeHomeSupported()) nativeToast(t('mediaPlayerPage.settingsSaveError'), 'error');
            else setToasts((prev) => pushToast(prev, t('mediaPlayerPage.settingsSaveError'), 'error'));
        } finally {
            setHeroSaving(false);
        }
    };

    const connectionSettings = showConnectionTab ? (
        <section className={tvShell ? 'flex flex-col gap-3' : sectionClass}>
            {!tvShell ? (
                <div className="border-b border-border px-5 py-4 sm:px-6">
                    <h2 className="text-sm font-black uppercase tracking-widest text-muted">
                        {t('mediaPlayerPage.settingsConnection')}
                    </h2>
                </div>
            ) : null}
            <div className={tvShell ? 'flex flex-col gap-3' : 'px-5 py-4 sm:px-6'}>
                {showWtRelayField ? (
                    <>
                        <label className="block space-y-2">
                            <span className={`block font-bold text-text ${tvShell ? 'text-base' : 'text-sm'}`}>
                                {t('mediaPlayerPage.settingsWtRelayUrl')}
                            </span>
                            <input
                                data-tv-item="1"
                                data-tv-action="1"
                                data-tv-key="settings-wt-relay-url"
                                tabIndex={0}
                                className={
                                    tvShell
                                        ? 'w-full rounded-2xl border border-white/15 bg-black/40 px-5 py-4 text-base text-white outline-none focus:border-plex/70'
                                        : 'w-full max-w-xl rounded-xl border border-border bg-background px-3.5 py-2.5 text-sm text-text outline-none focus:border-plex/60'
                                }
                                value={wtRelayDraft}
                                onChange={(e) => {
                                    setWtRelayDraft(e.target.value);
                                    setWtRelayError('');
                                    setSaveState('idle');
                                }}
                                placeholder={t('mediaPlayerPage.settingsWtRelayUrlPlaceholder')}
                                autoCapitalize="off"
                                autoCorrect="off"
                                spellCheck={false}
                                inputMode="url"
                                autoComplete="url"
                            />
                        </label>
                        {wtRelayError ? (
                            <p className={`font-bold text-red-400 ${tvShell ? 'text-sm' : 'text-xs'}`}>{wtRelayError}</p>
                        ) : wtRelayBaseline ? (
                            <p className={`text-muted ${tvShell ? 'text-sm' : 'text-xs'}`}>
                                {t('mediaPlayerPage.settingsWtRelayUrlSaved')}
                            </p>
                        ) : null}
                        {wtRelayDraft || wtRelayBaseline ? (
                            <TvButton
                                type="button"
                                data-tv-item="1"
                                data-tv-action="1"
                                data-tv-key="settings-wt-relay-url-clear"
                                onClick={() => {
                                    setWtRelayDraft('');
                                    setWtRelayError('');
                                    setSaveState('idle');
                                }}
                                className={
                                    tvShell
                                        ? `${tvRowClass} justify-center text-base font-bold text-muted`
                                        : 'text-xs font-bold text-muted hover:text-text'
                                }
                            >
                                {t('mediaPlayerPage.settingsWtRelayUrlClear')}
                            </TvButton>
                        ) : null}
                    </>
                ) : null}
                {showPortalUrlField ? (
                    <>
                        <label className={`block space-y-2 ${showWtRelayField ? (tvShell ? 'mt-2' : 'mt-4') : ''}`}>
                            <span className={`block font-bold text-text ${tvShell ? 'text-base' : 'text-sm'}`}>
                                {t('mediaPlayerPage.settingsPortalUrl')}
                            </span>
                            <input
                                data-tv-item="1"
                                data-tv-action="1"
                                data-tv-key="settings-portal-url"
                                tabIndex={0}
                                className={
                                    tvShell
                                        ? 'w-full rounded-2xl border border-white/15 bg-black/40 px-5 py-4 text-base text-white outline-none focus:border-plex/70'
                                        : 'w-full max-w-xl rounded-xl border border-border bg-background px-3.5 py-2.5 text-sm text-text outline-none focus:border-plex/60'
                                }
                                value={portalUrlDraft}
                                onChange={(e) => {
                                    setPortalUrlDraft(e.target.value);
                                    setPortalError('');
                                    setSaveState('idle');
                                }}
                                placeholder={t('mediaPlayerPage.settingsPortalUrlPlaceholder')}
                                autoCapitalize="off"
                                autoCorrect="off"
                                spellCheck={false}
                                inputMode="url"
                                autoComplete="url"
                            />
                        </label>
                        {portalError ? (
                            <p className={`font-bold text-red-400 ${tvShell ? 'text-sm' : 'text-xs'}`}>{portalError}</p>
                        ) : portalUrlBaseline ? (
                            <p className={`text-muted ${tvShell ? 'text-sm' : 'text-xs'}`}>
                                {t('mediaPlayerPage.settingsPortalUrlSaved')}
                            </p>
                        ) : (
                            <p className={`text-muted ${tvShell ? 'text-sm' : 'text-xs'}`}>
                                {t('mediaPlayerPage.settingsPortalUrlOptionalHint')}
                            </p>
                        )}
                        {portalUrlDraft || portalUrlBaseline ? (
                            <TvButton
                                type="button"
                                data-tv-item="1"
                                data-tv-action="1"
                                data-tv-key="settings-portal-url-clear"
                                onClick={() => {
                                    setPortalUrlDraft('');
                                    setPortalError('');
                                    setSaveState('idle');
                                }}
                                className={
                                    tvShell
                                        ? `${tvRowClass} justify-center text-base font-bold text-muted`
                                        : 'text-xs font-bold text-muted hover:text-text'
                                }
                            >
                                {t('mediaPlayerPage.settingsPortalUrlClear')}
                            </TvButton>
                        ) : null}
                    </>
                ) : null}
                {isWatchTogetherAvailable() ? (
                    <div className={
                        (showWtRelayField || showPortalUrlField)
                            ? (tvShell ? 'mt-2 flex flex-col gap-2' : 'mt-4 border-t border-border/40 pt-4')
                            : 'flex flex-col gap-2'
                    }>
                        {(showWtRelayField || showPortalUrlField) ? (
                            <p className={`text-muted ${tvShell ? 'text-sm' : 'text-xs'}`}>
                                {t('mediaPlayerPage.settingsWatchTogetherJoinHint')}
                            </p>
                        ) : null}
                        <TvButton
                            type="button"
                            data-tv-item="1"
                            data-tv-action="1"
                            data-tv-key="settings-watch-together-join"
                            onClick={() => {
                                try {
                                    window.history.pushState({}, '', `${PLAYER_APP_BASE}/watch-together/join`);
                                    window.dispatchEvent(new Event(PLAYER_NAVIGATE_EVENT));
                                } catch {
                                    /* ignore */
                                }
                            }}
                            className={
                                tvShell
                                    ? `${tvRowClass} justify-center text-base font-bold text-plex`
                                    : 'inline-flex items-center justify-center rounded-xl border border-plex/40 bg-plex/15 px-4 py-2.5 text-sm font-bold text-plex hover:bg-plex/25'
                            }
                        >
                            {t('mediaPlayerPage.settingsWatchTogetherJoin')}
                        </TvButton>
                    </div>
                ) : null}
            </div>
        </section>
    ) : null;

    const saveLocked = !dirty || saving;
    const saveActions = (
        <div className="flex flex-col gap-3" data-tv-row="1" data-tv-settings-actions="1">
            {dirty ? (
                <p className="text-sm font-bold text-muted">{t('mediaPlayerPage.unsavedSettings')}</p>
            ) : saveState === 'saved' ? (
                <p className="text-sm font-bold text-muted">{t('mediaPlayerPage.settingsSaved')}</p>
            ) : saveState === 'error' ? (
                <p className="text-sm font-bold text-red-400">{t('mediaPlayerPage.settingsSaveError')}</p>
            ) : null}
            <div className="flex flex-wrap items-center gap-3">
                <TvButton
                    type="button"
                    data-tv-item="1"
                    data-tv-action="1"
                    data-tv-settings-save="1"
                    onClick={() => { if (!saveLocked) void handleSave(); }}
                    aria-disabled={saveLocked}
                    className={`inline-flex h-12 items-center justify-center gap-2 rounded-full border border-white/15 bg-white/5 px-6 text-base font-bold text-text outline-none ${saveLocked ? 'opacity-50' : ''}`}
                >
                    {saving ? <Loader2 className="h-5 w-5 animate-spin" /> : <Save className="h-5 w-5" />}
                    {t('mediaPlayerPage.saveSettings')}
                </TvButton>
                <TvButton
                    type="button"
                    data-tv-item="1"
                    data-tv-action="1"
                    onClick={() => { if (!saveLocked) discardAll(); }}
                    aria-disabled={saveLocked}
                    className={`inline-flex h-12 items-center justify-center rounded-full border border-white/15 bg-white/5 px-6 text-base font-bold text-text outline-none ${saveLocked ? 'opacity-40' : ''}`}
                >
                    {t('mediaPlayerPage.discardChanges')}
                </TvButton>
            </div>
        </div>
    );

    // Touch screens: Save / Discard stay on screen at the bottom while you change things.
    const stickySaveBar = (
        <StickySaveBar bare className="!bottom-5">
            {dirty ? (
                <p className="px-2 text-xs font-bold text-muted" data-sp-status="1">{t('mediaPlayerPage.unsavedSettings')}</p>
            ) : saveState === 'saved' ? (
                <p className="px-2 text-xs font-bold text-muted" data-sp-status="1">{t('mediaPlayerPage.settingsSaved')}</p>
            ) : saveState === 'error' ? (
                <p className="px-2 text-xs font-bold text-red-400" data-sp-status="1">{t('mediaPlayerPage.settingsSaveError')}</p>
            ) : null}
            <button
                type="button"
                data-sp-save="1"
                onClick={() => { void handleSave(); }}
                disabled={!dirty || saving}
                className="inline-flex items-center justify-center gap-2 rounded-full border border-white/15 bg-[#1c1e24] px-5 py-2.5 text-sm font-bold text-text transition-colors hover:bg-white hover:text-[#111] focus:bg-white focus:text-[#111] focus:border-white focus-visible:bg-white focus-visible:text-[#111] disabled:text-white/40 disabled:hover:bg-[#1c1e24] disabled:hover:text-white/40"
            >
                {saving ? <Loader2 className="h-4 w-4 animate-spin" /> : <Save className="h-4 w-4" />}
                {t('mediaPlayerPage.saveSettings')}
            </button>
            <button
                type="button"
                data-sp-discard="1"
                onClick={discardAll}
                disabled={!dirty || saving}
                className="inline-flex items-center justify-center gap-2 rounded-full border border-white/15 bg-[#1c1e24] px-5 py-2.5 text-sm font-bold text-text transition-colors hover:bg-white hover:text-[#111] focus:bg-white focus:text-[#111] focus:border-white focus-visible:bg-white focus-visible:text-[#111] disabled:text-white/40 disabled:hover:bg-[#1c1e24] disabled:hover:text-white/40"
            >
                {t('mediaPlayerPage.discardChanges')}
            </button>
        </StickySaveBar>
    );

    const displayInfo = (() => {
        try { return String((window as unknown as { SmpDisplay?: { info?: () => string } }).SmpDisplay?.info?.() || '').trim(); } catch { return ''; }
    })();
    const versionLabel = appVersion ? (
        <p className={tvShell ? 'mt-8 text-sm font-semibold text-muted/70' : 'px-1 text-xs font-bold text-muted/70'}>
            {t('mediaPlayerPage.appVersion', { version: appVersion })}
            {/* The native settings screen reads this as one line: keep the two parts apart there. */}
            {displayInfo ? <span className="sr-only"> · </span> : null}
            {displayInfo ? <span style={{ display: 'block', marginTop: 4, fontWeight: 500, opacity: 0.8 }}>{displayInfo}</span> : null}
        </p>
    ) : null;

    if (tvLayout) {
        return (
            <div className={`flex w-full flex-col pb-16 ${tvShell ? 'gap-8' : 'gap-6 pb-28'}`} data-tv-settings="1">
                {nativeSettingsOn ? <NativeSettingsBridge /> : null}
                <div data-tv-page-top="1" className="h-0 w-full" aria-hidden />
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
                    <p className={discoveryTheme.personalEyebrow}>{t('navigation.mediaPlayer')}</p>
                    <h1 className={discoveryTheme.heading}>{t('mediaPlayerPage.settings')}</h1>
                    <p className="mt-2 text-base text-muted">{tvShell ? t('mediaPlayerPage.settingsHintTv') : t('mediaPlayerPage.settingsHint')}</p>
                </div>

                <SettingsTabBar tabs={settingsTabs} value={settingsTab} onChange={setSettingsTab} tv={tvShell} />

                <div className="flex flex-col gap-3" data-tv-settings-panel="1">
                {settingsTab === 'home' ? (
                <section className="flex flex-col gap-6">
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionContinueWatching')}>
                        <TvToggleRow
                            title={t('mediaPlayerPage.showContinueWatching')}
                            description={t('mediaPlayerPage.showContinueWatchingHint')}
                            checked={settings.showContinueWatching}
                            onChange={(checked) => updateSettings({ showContinueWatching: checked })}
                        />
                        {phoneUi ? (
                            <>
                                <TvChoiceRow
                                    title={t('mediaPlayerPage.continueWatchingLayout')}
                                    description={t('mediaPlayerPage.continueWatchingLayoutHint')}
                                    value={settings.continueWatchingLayout}
                                    options={[
                                        { value: 'poster', label: t('mediaPlayerPage.continueWatchingLayoutPoster') },
                                        { value: 'title', label: t('mediaPlayerPage.continueWatchingLayoutTitle') },
                                    ]}
                                    onChange={(value) => updateSettings({
                                        continueWatchingLayout: value as typeof settings.continueWatchingLayout,
                                    })}
                                />
                                <TvToggleRow
                                    title={t('mediaPlayerPage.mixLibraries')}
                                    description={t('mediaPlayerPage.mixLibrariesHint')}
                                    checked={settings.mixLibraries}
                                    onChange={(checked) => updateSettings({ mixLibraries: checked })}
                                />
                            </>
                        ) : null}
                        <TvChoiceRow
                            title={t('mediaPlayerPage.continueWatchingSort')}
                            description={t('mediaPlayerPage.continueWatchingSortHint')}
                            value={settings.continueWatchingSort}
                            options={continueWatchingSortOptions}
                            onChange={(value) => updateSettings({
                                continueWatchingSort: value as PlayerContinueWatchingSort,
                            })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.continueWatchingPosterChoice')}
                            description={t('mediaPlayerPage.posterChoiceHint')}
                            value={cwSeasonPoster ? 'season' : 'series'}
                            options={[
                                { value: 'series', label: t('mediaPlayerPage.posterChoiceSeries') },
                                { value: 'season', label: t('mediaPlayerPage.posterChoiceSeason') },
                            ]}
                            onChange={(value) => setCwSeasonPoster(value === 'season')}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.continueWatchingTapResumes')}
                            description={t('mediaPlayerPage.continueWatchingTapResumesHint')}
                            checked={settings.continueWatchingTapResumes}
                            onChange={(checked) => updateSettings({ continueWatchingTapResumes: checked })}
                        />
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionHomeRows')}>
                        {tvShell ? (
                            <TvToggleRow
                                title={t('mediaPlayerPage.plexNavigation')}
                                description={t('mediaPlayerPage.plexNavigationHint')}
                                checked={settings.plexNavigation}
                                onChange={(checked) => updateSettings({ plexNavigation: checked })}
                            />
                        ) : null}
                        {!tvShell && isNativeHomeSupported() === false && (window as unknown as { Capacitor?: { isNativePlatform?: () => boolean } }).Capacitor?.isNativePlatform?.() ? (
                            <TvToggleRow
                                title={t('mediaPlayerPage.nativePhoneUi')}
                                description={t('mediaPlayerPage.nativePhoneUiHint')}
                                checked={settings.nativePhoneUi}
                                onChange={(checked) => updateSettings({ nativePhoneUi: checked, nativePhoneUiChosen: true })}
                            />
                        ) : null}
                        <TvToggleRow
                            title={t('mediaPlayerPage.showWatchlist')}
                            description={t('mediaPlayerPage.showWatchlistHint')}
                            checked={settings.showWatchlist}
                            onChange={(checked) => updateSettings({ showWatchlist: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.showOnNowHome')}
                            description={t('mediaPlayerPage.showOnNowHomeHint')}
                            checked={settings.showOnNowHome}
                            onChange={(checked) => updateSettings({ showOnNowHome: checked })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.homeTrailers')}
                            description={t('mediaPlayerPage.homeTrailersHint')}
                            value={settings.homeTrailers}
                            options={[
                                { value: 'off', label: t('mediaPlayerPage.homeTrailers_off') },
                                { value: 'tv', label: t('mediaPlayerPage.homeTrailers_tv') },
                                { value: 'movies', label: t('mediaPlayerPage.homeTrailers_movies') },
                                { value: 'both', label: t('mediaPlayerPage.homeTrailers_both') },
                            ]}
                            onChange={(value) => updateSettings({ homeTrailers: value as typeof settings.homeTrailers })}
                        />
                        {settings.homeTrailers !== 'off' ? (
                            <>
                                <TvChoiceRow
                                    title={t('mediaPlayerPage.homeTrailersArt')}
                                    description={t('mediaPlayerPage.homeTrailersArtHint')}
                                    value={settings.homeTrailersArt}
                                    options={[
                                        { value: 'tmdb', label: t('mediaPlayerPage.homeTrailersArt_tmdb') },
                                        { value: 'plex', label: t('mediaPlayerPage.homeTrailersArt_plex') },
                                    ]}
                                    onChange={(value) => updateSettings({ homeTrailersArt: value === 'plex' ? 'plex' : 'tmdb' })}
                                />
                                {PLAYER_HOME_TRAILER_SOURCES.map((source) => (
                                    <TvToggleRow
                                        key={source}
                                        title={t(`mediaPlayerPage.homeTrailerSource_${source}`)}
                                        description={source === PLAYER_HOME_TRAILER_SOURCES[0] ? t('mediaPlayerPage.homeTrailersSources') : undefined}
                                        checked={settings.homeTrailersSources.includes(source)}
                                        onChange={(checked) => {
                                            const next = PLAYER_HOME_TRAILER_SOURCES.filter((value) => (
                                                value === source ? checked : settings.homeTrailersSources.includes(value)
                                            ));
                                            // At least one list stays on.
                                            if (next.length) updateSettings({ homeTrailersSources: next });
                                        }}
                                    />
                                ))}
                                <TvToggleRow
                                    title={t('mediaPlayerPage.homeTrailersHideOwned')}
                                    description={t('mediaPlayerPage.homeTrailersHideOwnedHint')}
                                    checked={settings.homeTrailersHideOwned}
                                    onChange={(checked) => updateSettings({ homeTrailersHideOwned: checked })}
                                />
                                <TvToggleRow
                                    title={t('mediaPlayerPage.homeTrailersUpcomingOnly')}
                                    description={t('mediaPlayerPage.homeTrailersUpcomingOnlyHint')}
                                    checked={settings.homeTrailersUpcomingOnly}
                                    onChange={(checked) => updateSettings({ homeTrailersUpcomingOnly: checked })}
                                />
                            </>
                        ) : null}
                        <TvToggleRow
                            title={t('mediaPlayerPage.showBecauseYouWatched')}
                            description={t('mediaPlayerPage.showBecauseYouWatchedHint')}
                            checked={settings.showBecauseYouWatched}
                            onChange={(checked) => updateSettings({ showBecauseYouWatched: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.hideWatchedFromRecents')}
                            description={t('mediaPlayerPage.hideWatchedFromRecentsHint')}
                            checked={settings.hideWatchedFromRecents}
                            onChange={(checked) => updateSettings({ hideWatchedFromRecents: checked })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.recentlyAddedPosterChoice')}
                            description={t('mediaPlayerPage.posterChoiceHint')}
                            value={settings.recentlyAddedSeasonPoster ? 'season' : 'series'}
                            options={[
                                { value: 'series', label: t('mediaPlayerPage.posterChoiceSeries') },
                                { value: 'season', label: t('mediaPlayerPage.posterChoiceSeason') },
                            ]}
                            onChange={(value) => updateSettings({ recentlyAddedSeasonPoster: value === 'season' })}
                        />
                    </TvSettingsSection>
                </section>
                ) : null}

                {settingsTab === 'layout' ? (
                <section className="flex flex-col gap-6">
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionSideMenu')}>
                        {sidebarItemRows.map((row) => (
                            <TvToggleRow
                                key={row.item}
                                title={row.title}
                                description={t('mediaPlayerPage.sidebarItemsHint')}
                                checked={row.shown}
                                onChange={(checked) => setSidebarItemShown(row.item, checked)}
                            />
                        ))}
                        <TvToggleRow
                            title={t('mediaPlayerPage.showPlaylists')}
                            description={t('mediaPlayerPage.showPlaylistsHint')}
                            checked={settings.showPlaylists}
                            onChange={(checked) => updateSettings({ showPlaylists: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.showHistory')}
                            description={t('mediaPlayerPage.showHistoryHint')}
                            checked={settings.showHistory}
                            onChange={(checked) => updateSettings({ showHistory: checked })}
                        />
                        {isPlexDirectMode() && tvShell ? (
                            <>
                                <TvChoiceRow
                                    title={t('mediaPlayerPage.navStyle')}
                                    description={t('mediaPlayerPage.navStyleHint')}
                                    value={settings.navStyle}
                                    options={navStyleOptions}
                                    onChange={(value) => updateSettings({ navStyle: value as PlayerNavStyle })}
                                />
                                <TvChoiceRow
                                    title={t('mediaPlayerPage.navClosedStyle')}
                                    description={t('mediaPlayerPage.navClosedStyleHint')}
                                    value={settings.navClosedStyle}
                                    options={navClosedStyleOptions}
                                    onChange={(value) => updateSettings({ navClosedStyle: value as PlayerNavClosedStyle })}
                                />
                            </>
                        ) : null}
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionOrder')}>
                        {orderedLibraries.length ? (
                            <TvReorderList
                                title={t('mediaPlayerPage.libraryNavOrder')}
                                description={t('mediaPlayerPage.libraryNavOrderHint')}
                                items={orderedLibraries.map((library) => ({ id: library.key, label: library.title }))}
                                onMove={(index, delta) => updateSettings({
                                    libraryNavOrder: moveHomeRow(orderedLibraries.map((row) => row.key), index, delta),
                                })}
                                onReset={settings.libraryNavOrder.length
                                    ? () => updateSettings({ libraryNavOrder: [] })
                                    : undefined}
                            />
                        ) : null}
                        <TvReorderList
                            title={t('mediaPlayerPage.homeRowOrder')}
                            description={t('mediaPlayerPage.homeRowOrderHint')}
                            items={orderedRowIds.map((id) => ({ id, label: rowLabels[id] || id }))}
                            onMove={(index, delta) => updateSettings({
                                homeRowOrder: moveHomeRow(orderedRowIds, index, delta),
                            })}
                            onReset={settings.homeRowOrder.length
                                ? () => updateSettings({ homeRowOrder: [] })
                                : undefined}
                        />
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionLibraryPages')}>
                        <TvChoiceRow
                            title={t('mediaPlayerPage.libraryStartTab')}
                            description={t('mediaPlayerPage.libraryStartTabHint')}
                            value={settings.libraryStartTab}
                            options={[
                                { value: 'remember', label: t('mediaPlayerPage.libraryRemember') },
                                { value: 'recommended', label: t('mediaPlayerPage.libraryTabRecommended') },
                                { value: 'browse', label: t('mediaPlayerPage.libraryTabBrowse') },
                            ]}
                            onChange={(value) => updateSettings({ libraryStartTab: value as typeof settings.libraryStartTab })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.libraryDefaultSort')}
                            description={t('mediaPlayerPage.libraryDefaultSortHint')}
                            value={settings.libraryDefaultSort}
                            options={[
                                { value: 'remember', label: t('mediaPlayerPage.libraryRemember') },
                                { value: 'addedAt:desc', label: t('mediaPlayerPage.sortAdded') },
                                { value: 'titleSort', label: t('mediaPlayerPage.sortTitle') },
                                { value: 'year:desc', label: t('mediaPlayerPage.sortYear') },
                                { value: 'originallyAvailableAt:desc', label: t('mediaPlayerPage.sortReleased') },
                                { value: 'audienceRating:desc', label: t('mediaPlayerPage.sortRating') },
                                { value: 'lastViewedAt:desc', label: t('mediaPlayerPage.sortLastPlayed') },
                            ]}
                            onChange={(value) => updateSettings({ libraryDefaultSort: value })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.allowMenuDelete')}
                            description={t('mediaPlayerPage.allowMenuDeleteHint')}
                            checked={settings.allowMenuDelete}
                            onChange={(checked) => updateSettings({ allowMenuDelete: checked })}
                        />
                    </TvSettingsSection>
                    {libraries.length > 1 ? (
                        <TvSettingsSection title={t('mediaPlayerPage.settingsSectionSearchLibraries')}>
                            {libraries
                                .filter((library) => library.type === 'movie' || library.type === 'show' || library.type === 'artist')
                                .map((library) => {
                                    const id = `${library.serverId || ''}:${library.key}`;
                                    const many = new Set(libraries.map((row) => row.serverId || '')).size > 1;
                                    return (
                                        <TvToggleRow
                                            key={id}
                                            title={many && library.serverName ? `${library.title} · ${library.serverName}` : library.title}
                                            checked={!settings.searchExcludedLibraries.includes(id)}
                                            onChange={(checked) => updateSettings({
                                                searchExcludedLibraries: checked
                                                    ? settings.searchExcludedLibraries.filter((row) => row !== id)
                                                    : [...settings.searchExcludedLibraries, id],
                                            })}
                                        />
                                    );
                                })}
                        </TvSettingsSection>
                    ) : null}
                    <div className="flex flex-col gap-2">
                        <h2 className="text-xs font-black uppercase tracking-widest text-muted">{t('mediaPlayerPage.homeLibraries')}</h2>
                        <p className="text-sm text-muted">{t('mediaPlayerPage.homeLibrariesHint')}</p>
                        <HomeLibraryHearts
                            tv
                            libraries={libraries}
                            servers={servers}
                            picks={settings.homeLibraries}
                            onChange={saveLibraryPicks}
                        />
                    </div>
                </section>
                ) : null}

                {settingsTab === 'playback' ? (
                <section className="flex flex-col gap-6">
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionPlayer')}>
                        <TvToggleRow
                            title={t('mediaPlayerPage.playerInfoChips')}
                            description={t('mediaPlayerPage.playerInfoChipsHint')}
                            checked={settings.playerInfoChips}
                            onChange={(checked) => updateSettings({ playerInfoChips: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.skipResumePrompt')}
                            description={t('mediaPlayerPage.skipResumePromptHint')}
                            checked={settings.skipResumePrompt}
                            onChange={(checked) => updateSettings({ skipResumePrompt: checked })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.seekBackSec')}
                            description={t('mediaPlayerPage.seekBackSecHint')}
                            value={String(settings.seekBackSec)}
                            options={secondsOptions(PLAYER_SEEK_STEPS)}
                            onChange={(value) => updateSettings({ seekBackSec: Number(value) })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.seekForwardSec')}
                            description={t('mediaPlayerPage.seekForwardSecHint')}
                            value={String(settings.seekForwardSec)}
                            options={secondsOptions(PLAYER_SEEK_STEPS)}
                            onChange={(value) => updateSettings({ seekForwardSec: Number(value) })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.controlsTimeoutSec')}
                            description={t('mediaPlayerPage.controlsTimeoutSecHint')}
                            value={String(settings.controlsTimeoutSec)}
                            options={secondsOptions(PLAYER_CONTROLS_TIMEOUTS)}
                            onChange={(value) => updateSettings({ controlsTimeoutSec: Number(value) })}
                        />
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionQuality')}>
                        <TvChoiceRow
                            title={t('mediaPlayerPage.defaultQuality')}
                            description={t('mediaPlayerPage.defaultQualityHint')}
                            value={settings.defaultQualityId}
                            options={qualityOptions.map((row) => ({ value: row.id, label: row.label }))}
                            onChange={(value) => updateSettings({ defaultQualityId: value })}
                        />
                        {isPlexDirectMode() ? (
                            <TvChoiceRow
                                title={t('mediaPlayerPage.remoteQuality')}
                                description={t('mediaPlayerPage.remoteQualityHint')}
                                value={settings.remoteQualityId}
                                options={remoteQualityOptions}
                                onChange={(value) => updateSettings({ remoteQualityId: value })}
                            />
                        ) : null}
                        <TvToggleRow
                            title={t('mediaPlayerPage.autoQuality')}
                            description={t('mediaPlayerPage.autoQualityHint')}
                            checked={settings.autoQuality}
                            onChange={(checked) => updateSettings({ autoQuality: checked })}
                        />
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionUpNext')}>
                        <TvToggleRow
                            title={t('mediaPlayerPage.autoplayNext')}
                            description={t('mediaPlayerPage.autoplayNextHint')}
                            checked={settings.autoplayNext}
                            onChange={(checked) => updateSettings({ autoplayNext: checked })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.stillWatchingAfter')}
                            description={t('mediaPlayerPage.stillWatchingAfterHint')}
                            value={String(settings.stillWatchingAfter)}
                            options={[
                                { value: '0', label: t('mediaPlayerPage.stillWatchingAfterOff') },
                                ...[2, 3, 4, 5, 6, 8, 10].map((count) => ({
                                    value: String(count),
                                    label: t('mediaPlayerPage.stillWatchingAfterN', { count }),
                                })),
                            ]}
                            onChange={(value) => updateSettings({ stillWatchingAfter: Number(value) || 0 })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.autoSkipIntro')}
                            description={t('mediaPlayerPage.autoSkipIntroHint')}
                            value={settings.skipIntroMode}
                            options={[
                                { value: 'off', label: t('mediaPlayerPage.skipMarkerOff') },
                                { value: 'manual', label: t('mediaPlayerPage.skipMarkerManual') },
                                { value: 'auto', label: t('mediaPlayerPage.skipMarkerAuto') },
                            ]}
                            onChange={(value) => updateSettings({
                                skipIntroMode: value as typeof settings.skipIntroMode,
                                autoSkipIntro: value === 'auto',
                            })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.autoSkipCredits')}
                            description={t('mediaPlayerPage.autoSkipCreditsHint')}
                            value={settings.skipCreditsMode}
                            options={[
                                { value: 'off', label: t('mediaPlayerPage.skipMarkerOff') },
                                { value: 'manual', label: t('mediaPlayerPage.skipMarkerManual') },
                                { value: 'auto', label: t('mediaPlayerPage.skipMarkerAuto') },
                            ]}
                            onChange={(value) => updateSettings({
                                skipCreditsMode: value as typeof settings.skipCreditsMode,
                                autoSkipCredits: value === 'auto',
                            })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.cinemaTrailers')}
                            description={t('mediaPlayerPage.cinemaTrailersHint')}
                            value={String(settings.cinemaTrailerCount || 0)}
                            options={[0, 1, 2, 3, 4, 5].map((n) => ({
                                value: String(n),
                                label: n === 0 ? t('mediaPlayerPage.skipMarkerOff') : String(n),
                            }))}
                            onChange={(value) => {
                                const n = Math.min(5, Math.max(0, Number(value) || 0));
                                updateSettings({ cinemaTrailerCount: n, cinemaTrailers: n > 0 });
                            }}
                        />
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionPicture')}>
                        <TvToggleRow
                            title={t('mediaPlayerPage.showChapters')}
                            description={t('mediaPlayerPage.showChaptersHint')}
                            checked={settings.showChapters}
                            onChange={(checked) => updateSettings({ showChapters: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.matchFrameRate')}
                            description={t('mediaPlayerPage.matchFrameRateHint')}
                            checked={settings.matchFrameRate}
                            onChange={(checked) => updateSettings({ matchFrameRate: checked })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.whoIsOnScreen')}
                            description={t('mediaPlayerPage.whoIsOnScreenHint')}
                            value={!settings.whoIsOnScreen ? 'off' : settings.whoIsOnScreenButton ? 'button' : 'auto'}
                            options={[
                                { value: 'off', label: t('mediaPlayerPage.whoIsOnScreenOff') },
                                { value: 'auto', label: t('mediaPlayerPage.whoIsOnScreenAuto') },
                                { value: 'button', label: t('mediaPlayerPage.whoIsOnScreenButton') },
                            ]}
                            onChange={(value) => updateSettings({
                                whoIsOnScreen: value !== 'off',
                                whoIsOnScreenButton: value === 'button',
                            })}
                        />
                    </TvSettingsSection>
                </section>
                ) : null}

                {settingsTab === 'audio' ? (
                <section className="flex flex-col gap-6">
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionAudio')}>
                        <TvChoiceRow
                            title={t('mediaPlayerPage.audioLanguage')}
                            description={t('mediaPlayerPage.audioLanguageHint')}
                            value={settings.audioLanguage}
                            options={[
                                { value: '', label: t('mediaPlayerPage.audioLanguageDefault') },
                                ...PLAYER_AUDIO_LANGUAGES.map((row) => ({ value: row.id, label: row.label })),
                            ]}
                            onChange={(value) => updateSettings({ audioLanguage: value })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.audioPassthrough')}
                            description={t('mediaPlayerPage.audioPassthroughHint')}
                            checked={settings.audioPassthrough}
                            onChange={(checked) => updateSettings({ audioPassthrough: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.boostDialog')}
                            description={t('mediaPlayerPage.boostDialogHint')}
                            checked={settings.boostDialog}
                            onChange={(checked) => updateSettings({ boostDialog: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.normalizeLoudness')}
                            description={t('mediaPlayerPage.normalizeLoudnessHint')}
                            checked={settings.normalizeLoudness}
                            onChange={(checked) => updateSettings({ normalizeLoudness: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.nightMode')}
                            description={t('mediaPlayerPage.nightModeHint')}
                            checked={settings.nightMode}
                            onChange={(checked) => updateSettings({ nightMode: checked })}
                        />
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionSubtitles')}>
                        <TvChoiceRow
                            title={t('mediaPlayerPage.subtitleMode')}
                            description={t('mediaPlayerPage.subtitleModeHint')}
                            value={settings.subtitleMode}
                            options={subtitleOptions.map((row) => ({ value: row.id, label: row.label }))}
                            onChange={(value) => updateSettings({ subtitleMode: value as PlayerSubtitleMode })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.subtitleSize')}
                            value={String(settings.subtitleSize)}
                            options={PLAYER_SUBTITLE_SIZES.map((value) => ({ value: String(value), label: `${value}%` }))}
                            onChange={(value) => updateSettings({ subtitleSize: Number(value) })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.subtitleColor')}
                            value={settings.subtitleColor}
                            options={[
                                { value: '#ffffff', label: 'White' },
                                { value: '#ffe566', label: 'Yellow' },
                                { value: '#7dd3fc', label: 'Cyan' },
                            ]}
                            onChange={(value) => updateSettings({ subtitleColor: value })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.subtitleBackground')}
                            value={settings.subtitleBackground}
                            options={[
                                { value: 'none', label: t('mediaPlayerPage.subtitleBackgroundNone') },
                                { value: 'dim', label: t('mediaPlayerPage.subtitleBackgroundDim') },
                                { value: 'solid', label: t('mediaPlayerPage.subtitleBackgroundSolid') },
                            ]}
                            onChange={(value) => updateSettings({ subtitleBackground: value as typeof settings.subtitleBackground })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.subtitlePosition')}
                            value={settings.subtitlePosition}
                            options={[
                                { value: 'bottom', label: t('mediaPlayerPage.subtitlePositionBottom') },
                                { value: 'middle', label: t('mediaPlayerPage.subtitlePositionMiddle') },
                                { value: 'top', label: t('mediaPlayerPage.subtitlePositionTop') },
                            ]}
                            onChange={(value) => updateSettings({ subtitlePosition: value as typeof settings.subtitlePosition })}
                        />
                    </TvSettingsSection>
                </section>
                ) : null}

                {settingsTab === 'titles' ? (
                <section className="flex flex-col gap-6">
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionTitlePage')}>
                        <TvToggleRow
                            title={t('mediaPlayerPage.playThemeTunes')}
                            description={t('mediaPlayerPage.playThemeTunesHint')}
                            checked={settings.playThemeTunes}
                            onChange={(checked) => updateSettings({ playThemeTunes: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.trailerPreview')}
                            description={t('mediaPlayerPage.trailerPreviewHint')}
                            checked={settings.trailerPreview}
                            onChange={(checked) => updateSettings({ trailerPreview: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.skipSingleSeason')}
                            description={t('mediaPlayerPage.skipSingleSeasonHint')}
                            checked={settings.skipSingleSeason}
                            onChange={(checked) => updateSettings({ skipSingleSeason: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.showEpisodeFilePills')}
                            description={t('mediaPlayerPage.showEpisodeFilePillsHint')}
                            checked={settings.showEpisodeFilePills}
                            onChange={(checked) => updateSettings({ showEpisodeFilePills: checked })}
                        />
                        {tvShell ? (
                            <TvToggleRow
                                title={t('mediaPlayerPage.cinematicIntro')}
                                description={t('mediaPlayerPage.cinematicIntroHint')}
                                checked={settings.cinematicIntro}
                                onChange={(checked) => updateSettings({ cinematicIntro: checked })}
                            />
                        ) : null}
                        {tvShell ? (
                            <TvToggleRow
                                title={t('mediaPlayerPage.actionButtonNames')}
                                description={t('mediaPlayerPage.actionButtonNamesHint')}
                                checked={settings.actionButtonNames}
                                onChange={(checked) => updateSettings({ actionButtonNames: checked })}
                            />
                        ) : null}
                        {!tvShell ? (
                            <TvToggleRow
                                title={t('mediaPlayerPage.phoneOverviewPoster')}
                                description={t('mediaPlayerPage.phoneOverviewPosterHint')}
                                checked={settings.phoneOverviewPoster}
                                onChange={(checked) => updateSettings({ phoneOverviewPoster: checked })}
                            />
                        ) : null}
                    </TvSettingsSection>
                    {isPlexDirectMode() ? (
                        <TvSettingsSection title={t('mediaPlayerPage.settingsSectionRatings')}>
                            {PLAYER_RATING_SOURCE_KEYS.map((key) => (
                                <TvToggleRow
                                    key={key}
                                    title={t(`mediaPlayerPage.ratingSource_${key}`)}
                                    description={key === 'imdb' ? t('mediaPlayerPage.ratingSourcesHint') : undefined}
                                    checked={settings.ratingSources[key]}
                                    onChange={(checked) => updateSettings({
                                        ratingSources: { ...settings.ratingSources, [key]: checked },
                                    })}
                                />
                            ))}
                            {tvShell ? (
                                <TvToggleRow
                                    title={t('mediaPlayerPage.flatRatings')}
                                    description={t('mediaPlayerPage.flatRatingsHint')}
                                    checked={settings.flatRatings}
                                    onChange={(checked) => updateSettings({ flatRatings: checked })}
                                />
                            ) : null}
                        </TvSettingsSection>
                    ) : null}
                </section>
                ) : null}

                {settingsTab === 'display' ? (
                <section className="flex flex-col gap-6">
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionColourText')}>
                        {isPlexDirectMode() ? (
                            <>
                                <TvChoiceRow
                                    title={t('mediaPlayerPage.accentColor')}
                                    description={t('mediaPlayerPage.accentColorHint')}
                                    value={settings.accentColor}
                                    options={accentColorOptions}
                                    onChange={(value) => updateSettings({ accentColor: value as PlayerAccentColor })}
                                />
                                <TvChoiceRow
                                    title={t('mediaPlayerPage.appFont')}
                                    description={t('mediaPlayerPage.appFontHint')}
                                    value={settings.appFont}
                                    options={appFontOptions}
                                    onChange={(value) => updateSettings({ appFont: value as PlayerAppFont })}
                                />
                                <TvChoiceRow
                                    title={t('mediaPlayerPage.textSize')}
                                    description={t('mediaPlayerPage.textSizeHint')}
                                    value={settings.textSize}
                                    options={textSizeOptions}
                                    onChange={(value) => updateSettings({ textSize: value as PlayerTextSize })}
                                />
                                {tvShell ? (
                                    <TvChoiceRow
                                        title={t('mediaPlayerPage.focusRingWidth')}
                                        description={t('mediaPlayerPage.focusRingWidthHint')}
                                        value={settings.focusRingWidth}
                                        options={focusRingWidthOptions}
                                        onChange={(value) => updateSettings({ focusRingWidth: value as PlayerFocusRingWidth })}
                                    />
                                ) : null}
                            </>
                        ) : null}
                        <TvToggleRow
                            title={t('mediaPlayerPage.detailsArtworkTint')}
                            description={t('mediaPlayerPage.detailsArtworkTintHint')}
                            checked={settings.detailsArtworkTint}
                            onChange={(checked) => updateSettings({ detailsArtworkTint: checked })}
                        />
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionPostersRows')}>
                        {isPlexDirectMode() ? (
                            <TvChoiceRow
                                title={t('mediaPlayerPage.posterCorners')}
                                description={t('mediaPlayerPage.posterCornersHint')}
                                value={settings.posterCorners}
                                options={posterCornerOptions}
                                onChange={(value) => updateSettings({ posterCorners: value as PlayerPosterCorners })}
                            />
                        ) : null}
                        <TvChoiceRow
                            title={t('mediaPlayerPage.watchedTickPosition')}
                            description={t('mediaPlayerPage.watchedTickPositionHint')}
                            value={settings.watchedTickPosition}
                            options={[
                                { value: 'top-right', label: t('mediaPlayerPage.watchedTickTopRight') },
                                { value: 'top-left', label: t('mediaPlayerPage.watchedTickTopLeft') },
                                { value: 'bottom-right', label: t('mediaPlayerPage.watchedTickBottomRight') },
                                { value: 'bottom-left', label: t('mediaPlayerPage.watchedTickBottomLeft') },
                            ]}
                            onChange={(value) => updateSettings({
                                watchedTickPosition: value as typeof settings.watchedTickPosition,
                            })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.rowMarker')}
                            description={t('mediaPlayerPage.rowMarkerHint')}
                            value={settings.rowMarker}
                            options={rowMarkerOptions}
                            onChange={(value) => updateSettings({ rowMarker: value as PlayerRowMarker })}
                        />
                        {isPlexDirectMode() && tvShell ? (
                            <TvChoiceRow
                                title={t('mediaPlayerPage.viewMoreStyle')}
                                description={t('mediaPlayerPage.viewMoreStyleHint')}
                                value={settings.viewMoreStyle}
                                options={viewMoreStyleOptions}
                                onChange={(value) => updateSettings({ viewMoreStyle: value as PlayerViewMoreStyle })}
                            />
                        ) : null}
                        <TvToggleRow
                            title={t('mediaPlayerPage.showServiceBrandLogos')}
                            description={t('mediaPlayerPage.showServiceBrandLogosHint')}
                            checked={settings.showServiceBrandLogos}
                            onChange={(checked) => updateSettings({ showServiceBrandLogos: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.serviceLogoPlates')}
                            description={t('mediaPlayerPage.serviceLogoPlatesHint')}
                            checked={settings.serviceLogoPlates}
                            onChange={(checked) => updateSettings({ serviceLogoPlates: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.showNewSeasonBadge')}
                            description={t('mediaPlayerPage.showNewSeasonBadgeHint')}
                            checked={settings.showNewSeasonBadge}
                            onChange={(checked) => updateSettings({ showNewSeasonBadge: checked })}
                        />
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionClockDates')}>
                        {isPlexDirectMode() && tvShell ? (
                            <TvChoiceRow
                                title={t('mediaPlayerPage.showClock')}
                                description={t('mediaPlayerPage.showClockHint')}
                                value={!settings.showClock ? 'off' : settings.clockBackground ? 'on' : 'plain'}
                                options={[
                                    { value: 'on', label: t('mediaPlayerPage.clockOn') },
                                    { value: 'plain', label: t('mediaPlayerPage.clockOnPlain') },
                                    { value: 'off', label: t('mediaPlayerPage.clockOff') },
                                ]}
                                onChange={(value) => updateSettings({
                                    showClock: value !== 'off',
                                    clockBackground: value !== 'plain',
                                })}
                            />
                        ) : null}
                        <TvToggleRow
                            title={t('mediaPlayerPage.clock24Hour')}
                            description={t('mediaPlayerPage.clock24HourHint')}
                            checked={settings.clock24Hour}
                            onChange={(checked) => updateSettings({ clock24Hour: checked })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.dateFormat')}
                            description={t('mediaPlayerPage.dateFormatHint')}
                            value={settings.dateFormat}
                            options={dateFormatOptions}
                            onChange={(value) => updateSettings({ dateFormat: value as PlayerDateFormat })}
                        />
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionSoundPerformance')}>
                        {isPlexDirectMode() && tvShell ? (
                            <TvChoiceRow
                                title={t('mediaPlayerPage.navigationSound')}
                                description={t('mediaPlayerPage.navigationSoundHint')}
                                value={settings.navigationSound}
                                options={navigationSoundOptions}
                                onChange={chooseNavigationSound}
                            />
                        ) : null}
                        <TvToggleRow
                            title={t('mediaPlayerPage.reduceMotion')}
                            description={t('mediaPlayerPage.reduceMotionHint')}
                            checked={settings.reduceMotion}
                            onChange={(checked) => updateSettings({ reduceMotion: checked })}
                        />
                        {tvShell ? (
                            <TvToggleRow
                                title={t('mediaPlayerPage.liteBillboard')}
                                description={t('mediaPlayerPage.liteBillboardHint')}
                                checked={settings.liteBillboard}
                                onChange={(checked) => updateSettings({ liteBillboard: checked })}
                            />
                        ) : null}
                        {tvShell ? <PerfDiagnosticsRows /> : null}
                    </TvSettingsSection>
                </section>
                ) : null}

                {settingsTab === 'screensaver' && tvShell ? (
                <section className="flex flex-col gap-6">
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionScreensaverStart')}>
                        <TvChoiceRow
                            title={t('mediaPlayerPage.screensaverDelayMin')}
                            description={t('mediaPlayerPage.screensaverDelayMinHint')}
                            value={String(settings.screensaverDelayMin)}
                            options={screensaverDelayOptions}
                            onChange={(value) => updateSettings({ screensaverDelayMin: Number(value) })}
                        />
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionScreensaverPictures')}>
                        <TvChoiceRow
                            title={t('mediaPlayerPage.screensaverSource')}
                            description={t('mediaPlayerPage.screensaverSourceHint')}
                            value={settings.screensaverSource}
                            options={screensaverSourceOptions}
                            onChange={(value) => updateSettings({
                                screensaverSource: value as PlayerScreensaverSource,
                            })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.screensaverStyle')}
                            description={t('mediaPlayerPage.screensaverStyleHint')}
                            value={settings.screensaverStyle}
                            options={screensaverStyleOptions}
                            onChange={(value) => updateSettings({ screensaverStyle: value as PlayerScreensaverStyle })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.screensaverSlideSec')}
                            description={t('mediaPlayerPage.screensaverSlideSecHint')}
                            value={String(settings.screensaverSlideSec)}
                            options={secondsOptions(PLAYER_SCREENSAVER_SLIDE_SECONDS)}
                            onChange={(value) => updateSettings({ screensaverSlideSec: Number(value) })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.screensaverTransition')}
                            description={t('mediaPlayerPage.screensaverTransitionHint')}
                            value={settings.screensaverTransition}
                            options={screensaverTransitionOptions}
                            onChange={(value) => updateSettings({ screensaverTransition: value as typeof settings.screensaverTransition })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.screensaverDim')}
                            description={t('mediaPlayerPage.screensaverDimHint')}
                            value={settings.screensaverDim}
                            options={screensaverDimOptions}
                            onChange={(value) => updateSettings({ screensaverDim: value as typeof settings.screensaverDim })}
                        />
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionScreensaverOnScreen')}>
                        <TvChoiceRow
                            title={t('mediaPlayerPage.screensaverInfo')}
                            description={t('mediaPlayerPage.screensaverInfoHint')}
                            value={settings.screensaverInfo}
                            options={screensaverInfoOptions}
                            onChange={(value) => updateSettings({ screensaverInfo: value as typeof settings.screensaverInfo })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.screensaverShowSource')}
                            description={t('mediaPlayerPage.screensaverShowSourceHint')}
                            checked={settings.screensaverShowSource}
                            onChange={(checked) => updateSettings({ screensaverShowSource: checked })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.screensaverShowFacts')}
                            description={t('mediaPlayerPage.screensaverShowFactsHint')}
                            checked={settings.screensaverShowFacts}
                            onChange={(checked) => updateSettings({ screensaverShowFacts: checked })}
                        />
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionScreensaverClock')}>
                        <TvChoiceRow
                            title={t('mediaPlayerPage.screensaverClockPos')}
                            description={t('mediaPlayerPage.screensaverClockPosHint')}
                            value={settings.screensaverClockPos}
                            options={screensaverClockPosOptions}
                            onChange={(value) => updateSettings({ screensaverClockPos: value as typeof settings.screensaverClockPos })}
                        />
                        <TvChoiceRow
                            title={t('mediaPlayerPage.screensaverClockSize')}
                            description={t('mediaPlayerPage.screensaverClockSizeHint')}
                            value={settings.screensaverClockSize}
                            options={screensaverClockSizeOptions}
                            onChange={(value) => updateSettings({ screensaverClockSize: value as typeof settings.screensaverClockSize })}
                        />
                        <TvToggleRow
                            title={t('mediaPlayerPage.screensaverShiftClock')}
                            description={t('mediaPlayerPage.screensaverShiftClockHint')}
                            checked={settings.screensaverShiftClock}
                            onChange={(checked) => updateSettings({ screensaverShiftClock: checked })}
                        />
                    </TvSettingsSection>
                    <TvSettingsSection title={t('mediaPlayerPage.settingsSectionScreensaverWeather')}>
                        <TvChoiceRow
                            title={t('mediaPlayerPage.screensaverWeather')}
                            description={t('mediaPlayerPage.screensaverWeatherHint')}
                            value={settings.screensaverWeather}
                            options={screensaverWeatherOptions}
                            onChange={(value) => updateSettings({ screensaverWeather: value as typeof settings.screensaverWeather })}
                        />
                        {settings.screensaverWeather !== 'off' ? (
                            <label className="block space-y-2">
                                <span className={`block font-bold text-text ${tvShell ? 'text-base' : 'text-sm'}`}>
                                    {t('mediaPlayerPage.screensaverWeatherCity')}
                                </span>
                                <input
                                    data-tv-item="1"
                                    data-tv-action="1"
                                    data-tv-key="settings-weather-city"
                                    tabIndex={0}
                                    className={
                                        tvShell
                                            ? 'w-full rounded-2xl border border-white/15 bg-black/40 px-5 py-4 text-base text-white outline-none focus:border-plex/70'
                                            : 'w-full max-w-xl rounded-xl border border-border bg-background px-3.5 py-2.5 text-sm text-text outline-none focus:border-plex/60'
                                    }
                                    value={settings.screensaverWeatherCity}
                                    onChange={(e) => updateSettings({ screensaverWeatherCity: e.target.value.slice(0, 80) })}
                                    placeholder={t('mediaPlayerPage.screensaverWeatherCityPlaceholder')}
                                    autoCapitalize="words"
                                    autoCorrect="off"
                                    spellCheck={false}
                                    autoComplete="off"
                                />
                                <p className={`text-muted ${tvShell ? 'text-sm' : 'text-xs'}`}>{t('mediaPlayerPage.screensaverWeatherCityHint')}</p>
                            </label>
                        ) : null}
                        {settings.screensaverWeather !== 'off' ? (
                            <TvChoiceRow
                                title={t('mediaPlayerPage.screensaverWeatherPos')}
                                description={t('mediaPlayerPage.screensaverWeatherPosHint')}
                                value={settings.screensaverWeatherPos}
                                options={screensaverWeatherPosOptions}
                                onChange={(value) => updateSettings({ screensaverWeatherPos: value as typeof settings.screensaverWeatherPos })}
                            />
                        ) : null}
                        {settings.screensaverWeather !== 'off' ? (
                            <TvChoiceRow
                                title={t('mediaPlayerPage.screensaverWeatherUnit')}
                                description={t('mediaPlayerPage.screensaverWeatherUnitHint')}
                                value={settings.screensaverWeatherUnit}
                                options={screensaverWeatherUnitOptions}
                                onChange={(value) => updateSettings({ screensaverWeatherUnit: value as typeof settings.screensaverWeatherUnit })}
                            />
                        ) : null}
                    </TvSettingsSection>
                </section>
                ) : null}

                {settingsTab === 'logs' ? (
                    <LogsPanel appVersion={appVersion} displayInfo={displayInfo} tvShell={tvShell} serverNames={servers.map((row) => row.name)} />
                ) : null}

                {settingsTab === 'account' ? (
                <section className="flex flex-col gap-3">
                    {showHomeAutoSignIn ? (
                        <TvToggleRow
                            title={t('mediaPlayerPage.homeAutoSignIn')}
                            description={t('mediaPlayerPage.homeAutoSignInHint')}
                            checked={homeAutoSignIn}
                            onChange={(checked) => {
                                writeHomeAutoSignIn(checked);
                                setHomeAutoSignIn(checked);
                            }}
                        />
                    ) : null}
                    {servers.length > 1 ? serverSettings : null}
                    {showConnectionTab ? connectionSettings : null}
                </section>
                ) : null}
                </div>
                {toastNode}
                {tvShell && settingsTab !== 'logs' ? saveActions : null}
                {settingsTab === 'logs' ? null : versionLabel}
                {!tvShell && settingsTab !== 'logs' ? stickySaveBar : null}
            </div>
        );
    }

    return (
        <div className="flex w-full flex-col gap-6 pb-24" data-player-settings="1">
            <MediaPlayerBetaBanner />
            <div>
                <button
                    type="button"
                    onClick={onBack}
                    className="player-page-back mb-2 inline-flex items-center gap-2 text-sm font-bold text-muted hover:text-text"
                >
                    <ArrowLeft className="h-4 w-4" />
                    {t('mediaPlayerPage.back')}
                </button>
                <p className={discoveryTheme.personalEyebrow}>{t('navigation.mediaPlayer')}</p>
                <h1 className={discoveryTheme.heading}>{t('mediaPlayerPage.settings')}</h1>
                <p className="mt-1 text-sm text-muted">{t('mediaPlayerPage.settingsHint')}</p>
            </div>

            <SettingsTabBar tabs={settingsTabs} value={settingsTab} onChange={setSettingsTab} tv={false} />

            {settingsTab === 'home' && canEditHero && !phoneUi ? (
                <section className={sectionClass}>
                    <div className="border-b border-border px-5 py-4 sm:px-6">
                        <div className="flex items-center gap-2">
                            <h2 className="text-sm font-black uppercase tracking-widest text-muted">{t('mediaPlayerPage.homeHeroMode')}</h2>
                            <span className="rounded-md bg-plex/15 px-1.5 py-0.5 text-[10px] font-bold uppercase tracking-wider text-plex">
                                {t('mediaPlayerPage.homeHeroAdminOnly')}
                            </span>
                        </div>
                        <p className="mt-1 text-xs text-muted">{t('mediaPlayerPage.homeHeroModeHint')}</p>
                    </div>
                    <div className="px-5 py-2 sm:px-6">
                        <div className="border-b border-border/40 py-4">
                            <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-home-hero-mode">
                                {t('mediaPlayerPage.homeHeroMode')}
                            </label>
                            <CustomSelect
                                id="media-player-home-hero-mode"
                                value={heroMode}
                                onChange={(value) => setHeroMode(value as HeroMode)}
                                className="max-w-xl"
                                options={heroModeOptions}
                            />
                        </div>
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.homeHeroSeasonalWindow')}
                            description={t('mediaPlayerPage.homeHeroSeasonalWindowHint')}
                            checked={heroSeasonalOnly}
                            onChange={setHeroSeasonalOnly}
                        />
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.continueWatchingSeasonPoster')}
                            description={t('mediaPlayerPage.continueWatchingSeasonPosterHint')}
                            checked={cwSeasonPoster}
                            onChange={setCwSeasonPoster}
                            border={false}
                        />
                    </div>
                </section>
            ) : null}

            {settingsTab === 'servers' ? (
                <section className={sectionClass}>
                    <div className="px-5 py-4 sm:px-6">{serverSettings}</div>
                </section>
            ) : null}

            {settingsTab === 'connection' ? connectionSettings : null}

            {settingsTab === 'home' ? (
            <section className={sectionClass}>
                <div className="border-b border-border px-5 py-4 sm:px-6">
                    <h2 className="text-sm font-black uppercase tracking-widest text-muted">{t('mediaPlayerPage.settingsHome')}</h2>
                    <p className="mt-1 text-xs text-muted">{t('mediaPlayerPage.homeFollowsPlexHint')}</p>
                </div>
                <div className="px-5 py-2 sm:px-6">
                    <div className="border-b border-border/40 py-4">
                        <p className="text-sm font-bold text-text">{t('mediaPlayerPage.homeLibraries')}</p>
                        <p className="mb-3 mt-1 text-xs text-muted">{t('mediaPlayerPage.homeLibrariesHint')}</p>
                        <HomeLibraryHearts
                            libraries={libraries}
                            servers={servers}
                            picks={settings.homeLibraries}
                            onChange={saveLibraryPicks}
                        />
                    </div>
                    <div className="border-b border-border/40 py-4">
                        <div className="mb-3 flex items-start justify-between gap-3">
                            <div>
                                <p className="text-sm font-bold text-text">{t('mediaPlayerPage.libraryNavOrder')}</p>
                                <p className="mt-1 text-xs text-muted">{t('mediaPlayerPage.libraryNavOrderHint')}</p>
                            </div>
                            {settings.libraryNavOrder.length ? (
                                <button
                                    type="button"
                                    onClick={() => updateSettings({ libraryNavOrder: [] })}
                                    className="shrink-0 text-xs font-bold text-muted hover:text-text"
                                >
                                    {t('mediaPlayerPage.homeRowReset')}
                                </button>
                            ) : null}
                        </div>
                        {orderedLibraries.length ? (
                            <div className="flex max-w-xl flex-col gap-2">
                                {orderedLibraries.map((library, index) => (
                                    <div
                                        key={library.key}
                                        className="flex items-center gap-2 rounded-xl border border-border bg-white/[0.03] px-3 py-2"
                                    >
                                        <span className="w-5 shrink-0 text-center text-xs font-bold tabular-nums text-muted">
                                            {index + 1}
                                        </span>
                                        <p className="min-w-0 flex-1 truncate text-sm font-bold text-text">
                                            {library.title}
                                        </p>
                                        <button
                                            type="button"
                                            onClick={() => updateSettings({
                                                libraryNavOrder: moveHomeRow(orderedLibraries.map((row) => row.key), index, -1),
                                            })}
                                            disabled={index === 0}
                                            className="rounded-lg border border-border bg-white/5 p-1.5 text-muted hover:text-text disabled:opacity-30"
                                            aria-label={t('mediaPlayerPage.homeRowMoveUp')}
                                        >
                                            <ChevronUp className="h-4 w-4" />
                                        </button>
                                        <button
                                            type="button"
                                            onClick={() => updateSettings({
                                                libraryNavOrder: moveHomeRow(orderedLibraries.map((row) => row.key), index, 1),
                                            })}
                                            disabled={index === orderedLibraries.length - 1}
                                            className="rounded-lg border border-border bg-white/5 p-1.5 text-muted hover:text-text disabled:opacity-30"
                                            aria-label={t('mediaPlayerPage.homeRowMoveDown')}
                                        >
                                            <ChevronDown className="h-4 w-4" />
                                        </button>
                                    </div>
                                ))}
                            </div>
                        ) : (
                            <p className="text-xs text-muted">{t('mediaPlayerPage.emptyLibrariesNav')}</p>
                        )}
                    </div>
                    <SettingsToggleRow
                        title={t('mediaPlayerPage.mixLibraries')}
                        description={t('mediaPlayerPage.mixLibrariesHint')}
                        checked={settings.mixLibraries}
                        onChange={(checked) => updateSettings({ mixLibraries: checked })}
                    />
                    <SettingsToggleRow
                        title={t('mediaPlayerPage.showContinueWatching')}
                        description={t('mediaPlayerPage.showContinueWatchingHint')}
                        checked={settings.showContinueWatching}
                        onChange={(checked) => updateSettings({ showContinueWatching: checked })}
                    />
                    {phoneUi && canEditHero ? (
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.continueWatchingSeasonPoster')}
                            description={t('mediaPlayerPage.continueWatchingSeasonPosterHint')}
                            checked={cwSeasonPoster}
                            onChange={setCwSeasonPoster}
                        />
                    ) : null}
                    <div className="border-b border-border/40 py-4">
                        <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-cw-layout">
                            {t('mediaPlayerPage.continueWatchingLayout')}
                        </label>
                        <p className="mb-3 text-xs text-muted">{t('mediaPlayerPage.continueWatchingLayoutHint')}</p>
                        <CustomSelect
                            id="media-player-cw-layout"
                            value={settings.continueWatchingLayout}
                            onChange={(value) => updateSettings({
                                continueWatchingLayout: value as typeof settings.continueWatchingLayout,
                            })}
                            className="max-w-xl"
                            options={[
                                { value: 'poster', label: t('mediaPlayerPage.continueWatchingLayoutPoster') },
                                { value: 'title', label: t('mediaPlayerPage.continueWatchingLayoutTitle') },
                            ]}
                        />
                    </div>
                    <div className="border-b border-border/40 py-4">
                        <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-cw-sort">
                            {t('mediaPlayerPage.continueWatchingSort')}
                        </label>
                        <p className="mb-3 text-xs text-muted">{t('mediaPlayerPage.continueWatchingSortHint')}</p>
                        <CustomSelect
                            id="media-player-cw-sort"
                            value={settings.continueWatchingSort}
                            onChange={(value) => updateSettings({
                                continueWatchingSort: value as PlayerContinueWatchingSort,
                            })}
                            className="max-w-xl"
                            options={continueWatchingSortOptions}
                        />
                    </div>
                    <SettingsToggleRow
                        title={t('mediaPlayerPage.showPlaylists')}
                        description={t('mediaPlayerPage.showPlaylistsHint')}
                        checked={settings.showPlaylists}
                        onChange={(checked) => updateSettings({ showPlaylists: checked })}
                    />
                    <SettingsToggleRow
                        title={t('mediaPlayerPage.showHistory')}
                        description={t('mediaPlayerPage.showHistoryHint')}
                        checked={settings.showHistory}
                        onChange={(checked) => updateSettings({ showHistory: checked })}
                    />
                    <SettingsToggleRow
                        title={t('mediaPlayerPage.showWatchlist')}
                        description={t('mediaPlayerPage.showWatchlistHint')}
                        checked={settings.showWatchlist}
                        onChange={(checked) => updateSettings({ showWatchlist: checked })}
                    />
                    <SettingsToggleRow
                        title={t('mediaPlayerPage.showOnNowHome')}
                        description={t('mediaPlayerPage.showOnNowHomeHint')}
                        checked={settings.showOnNowHome}
                        onChange={(checked) => updateSettings({ showOnNowHome: checked })}
                    />
                    <SettingsToggleRow
                        title={t('mediaPlayerPage.showBecauseYouWatched')}
                        description={t('mediaPlayerPage.showBecauseYouWatchedHint')}
                        checked={settings.showBecauseYouWatched}
                        onChange={(checked) => updateSettings({ showBecauseYouWatched: checked })}
                    />
                    <SettingsToggleRow
                        title={t('mediaPlayerPage.continueWatchingTapResumes')}
                        description={t('mediaPlayerPage.continueWatchingTapResumesHint')}
                        checked={settings.continueWatchingTapResumes}
                        onChange={(checked) => updateSettings({ continueWatchingTapResumes: checked })}
                    />
                    <SettingsToggleRow
                        title={t('mediaPlayerPage.hideWatchedFromRecents')}
                        description={t('mediaPlayerPage.hideWatchedFromRecentsHint')}
                        checked={settings.hideWatchedFromRecents}
                        onChange={(checked) => updateSettings({ hideWatchedFromRecents: checked })}
                    />
                    <SettingsToggleRow
                        title={t('mediaPlayerPage.recentlyAddedSeasonPoster')}
                        description={t('mediaPlayerPage.recentlyAddedSeasonPosterHint')}
                        checked={settings.recentlyAddedSeasonPoster}
                        onChange={(checked) => updateSettings({ recentlyAddedSeasonPoster: checked })}
                    />
                    <SettingsToggleRow
                        title={t('mediaPlayerPage.reduceMotion')}
                        description={t('mediaPlayerPage.reduceMotionHint')}
                        checked={settings.reduceMotion}
                        onChange={(checked) => updateSettings({ reduceMotion: checked })}
                    />
                    <div className="border-b border-border/40 py-4">
                        <div className="mb-3 flex items-start justify-between gap-3">
                            <div>
                                <p className="text-sm font-bold text-text">{t('mediaPlayerPage.homeRowOrder')}</p>
                                <p className="mt-1 text-xs text-muted">{t('mediaPlayerPage.homeRowOrderHint')}</p>
                            </div>
                            <button
                                type="button"
                                onClick={() => updateSettings({ homeRowOrder: [] })}
                                className="shrink-0 text-xs font-bold text-muted hover:text-text"
                            >
                                {t('mediaPlayerPage.homeRowReset')}
                            </button>
                        </div>
                        <div className="grid grid-cols-1 gap-2 lg:grid-cols-2">
                            {orderedRowIds.map((id, index) => (
                                <div
                                    key={id}
                                    className={`flex items-center gap-2 rounded-xl border border-border bg-white/[0.03] px-3 py-2 ${hiddenRows.has(id) ? 'opacity-50' : ''}`}
                                >
                                    <p className="min-w-0 flex-1 truncate text-sm font-bold text-text">
                                        {rowLabels[id] || id}
                                    </p>
                                    <button
                                        type="button"
                                        onClick={() => updateSettings({ homeRowOrder: moveHomeRow(orderedRowIds, index, -1) })}
                                        disabled={index === 0}
                                        className="rounded-lg border border-border bg-white/5 p-1.5 text-muted hover:text-text disabled:opacity-30"
                                        aria-label={t('mediaPlayerPage.homeRowMoveUp')}
                                    >
                                        <ChevronUp className="h-4 w-4" />
                                    </button>
                                    <button
                                        type="button"
                                        onClick={() => updateSettings({ homeRowOrder: moveHomeRow(orderedRowIds, index, 1) })}
                                        disabled={index === orderedRowIds.length - 1}
                                        className="rounded-lg border border-border bg-white/5 p-1.5 text-muted hover:text-text disabled:opacity-30"
                                        aria-label={t('mediaPlayerPage.homeRowMoveDown')}
                                    >
                                        <ChevronDown className="h-4 w-4" />
                                    </button>
                                </div>
                            ))}
                        </div>
                    </div>
                </div>
            </section>
            ) : null}

            {settingsTab === 'titles' ? (
                <section className={sectionClass}>
                    <div className="px-5 py-2 sm:px-6">
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.playThemeTunes')}
                            description={t('mediaPlayerPage.playThemeTunesHint')}
                            checked={settings.playThemeTunes}
                            onChange={(checked) => updateSettings({ playThemeTunes: checked })}
                        />
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.trailerPreview')}
                            description={t('mediaPlayerPage.trailerPreviewHint')}
                            checked={settings.trailerPreview}
                            onChange={(checked) => updateSettings({ trailerPreview: checked })}
                        />
                        {typeof document !== 'undefined' && document.documentElement?.dataset?.phone === '1' ? (
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.phoneOverviewPoster')}
                            description={t('mediaPlayerPage.phoneOverviewPosterHint')}
                            checked={settings.phoneOverviewPoster}
                            onChange={(checked) => updateSettings({ phoneOverviewPoster: checked })}
                        />
                        ) : null}
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.showServiceBrandLogos')}
                            description={t('mediaPlayerPage.showServiceBrandLogosHint')}
                            checked={settings.showServiceBrandLogos}
                            onChange={(checked) => updateSettings({ showServiceBrandLogos: checked })}
                        />
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.serviceLogoPlates')}
                            description={t('mediaPlayerPage.serviceLogoPlatesHint')}
                            checked={settings.serviceLogoPlates}
                            onChange={(checked) => updateSettings({ serviceLogoPlates: checked })}
                        />
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.showNewSeasonBadge')}
                            description={t('mediaPlayerPage.showNewSeasonBadgeHint')}
                            checked={settings.showNewSeasonBadge}
                            onChange={(checked) => updateSettings({ showNewSeasonBadge: checked })}
                        />
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.showEpisodeFilePills')}
                            description={t('mediaPlayerPage.showEpisodeFilePillsHint')}
                            checked={settings.showEpisodeFilePills}
                            onChange={(checked) => updateSettings({ showEpisodeFilePills: checked })}
                        />
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.skipSingleSeason')}
                            description={t('mediaPlayerPage.skipSingleSeasonHint')}
                            checked={settings.skipSingleSeason}
                            onChange={(checked) => updateSettings({ skipSingleSeason: checked })}
                        />
                        <div className="py-4">
                            <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-watched-tick">
                                {t('mediaPlayerPage.watchedTickPosition')}
                            </label>
                            <p className="mb-3 text-xs text-muted">{t('mediaPlayerPage.watchedTickPositionHint')}</p>
                            <CustomSelect
                                id="media-player-watched-tick"
                                value={settings.watchedTickPosition}
                                onChange={(value) => updateSettings({
                                    watchedTickPosition: value as typeof settings.watchedTickPosition,
                                })}
                                className="max-w-xl"
                                options={[
                                    { value: 'top-right', label: t('mediaPlayerPage.watchedTickTopRight') },
                                    { value: 'top-left', label: t('mediaPlayerPage.watchedTickTopLeft') },
                                    { value: 'bottom-right', label: t('mediaPlayerPage.watchedTickBottomRight') },
                                    { value: 'bottom-left', label: t('mediaPlayerPage.watchedTickBottomLeft') },
                                ]}
                            />
                        </div>
                        <div className="py-4">
                            <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-date-format">
                                {t('mediaPlayerPage.dateFormat')}
                            </label>
                            <p className="mb-3 text-xs text-muted">{t('mediaPlayerPage.dateFormatHint')}</p>
                            <CustomSelect
                                id="media-player-date-format"
                                value={settings.dateFormat}
                                onChange={(value) => updateSettings({ dateFormat: value as PlayerDateFormat })}
                                className="max-w-xl"
                                options={dateFormatOptions}
                            />
                        </div>
                        {phoneUi ? (
                            <SettingsToggleRow
                                title={t('mediaPlayerPage.detailsArtworkTint')}
                                description={t('mediaPlayerPage.detailsArtworkTintHint')}
                                checked={settings.detailsArtworkTint}
                                onChange={(checked) => updateSettings({ detailsArtworkTint: checked })}
                            />
                        ) : null}
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.clock24Hour')}
                            description={t('mediaPlayerPage.clock24HourHint')}
                            checked={settings.clock24Hour}
                            onChange={(checked) => updateSettings({ clock24Hour: checked })}
                        />
                        <div className="py-4">
                            <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-row-marker">
                                {t('mediaPlayerPage.rowMarker')}
                            </label>
                            <p className="mb-3 text-xs text-muted">{t('mediaPlayerPage.rowMarkerHint')}</p>
                            <CustomSelect
                                id="media-player-row-marker"
                                value={settings.rowMarker}
                                onChange={(value) => updateSettings({ rowMarker: value as PlayerRowMarker })}
                                className="max-w-xl"
                                options={rowMarkerOptions.map(({ value, label }) => ({ value, label }))}
                            />
                        </div>
                        {sidebarItemRows.map((row) => (
                            <SettingsToggleRow
                                key={row.item}
                                title={row.title}
                                description={t('mediaPlayerPage.sidebarItemsHint')}
                                checked={row.shown}
                                onChange={(checked) => setSidebarItemShown(row.item, checked)}
                            />
                        ))}
                        {isPlexDirectMode() ? (
                            <div className="py-4">
                                <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-accent-color">
                                    {t('mediaPlayerPage.accentColor')}
                                </label>
                                <p className="mb-3 text-xs text-muted">{t('mediaPlayerPage.accentColorHint')}</p>
                                <CustomSelect
                                    id="media-player-accent-color"
                                    value={settings.accentColor}
                                    onChange={(value) => updateSettings({ accentColor: value as PlayerAccentColor })}
                                    className="max-w-xl"
                                    options={accentColorOptions.map(({ value, label }) => ({ value, label }))}
                                />
                            </div>
                        ) : null}
                    </div>
                </section>
            ) : null}

            {settingsTab === 'player' ? (
            <div className="flex w-full flex-col gap-6">
                <section className={sectionClass}>
                    <div className="px-5 py-2 sm:px-6">
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.autoplayNext')}
                            description={t('mediaPlayerPage.autoplayNextHint')}
                            checked={settings.autoplayNext}
                            onChange={(checked) => updateSettings({ autoplayNext: checked })}
                        />
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.skipResumePrompt')}
                            description={t('mediaPlayerPage.skipResumePromptHint')}
                            checked={settings.skipResumePrompt}
                            onChange={(checked) => updateSettings({ skipResumePrompt: checked })}
                        />
                    <div className="py-4">
                        <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-still-watching">
                            {t('mediaPlayerPage.stillWatchingAfter')}
                        </label>
                        <p className="mb-3 text-xs text-muted">{t('mediaPlayerPage.stillWatchingAfterHint')}</p>
                        <CustomSelect
                            id="media-player-still-watching"
                            value={String(settings.stillWatchingAfter)}
                            onChange={(value) => updateSettings({ stillWatchingAfter: Number(value) || 0 })}
                            className="max-w-xl"
                            options={[
                                { value: '0', label: t('mediaPlayerPage.stillWatchingAfterOff') },
                                ...[2, 3, 4, 5, 6, 8, 10].map((count) => ({
                                    value: String(count),
                                    label: t('mediaPlayerPage.stillWatchingAfterN', { count }),
                                })),
                            ]}
                        />
                    </div>
                    <div className="py-4">
                        <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-default-quality">
                            {t('mediaPlayerPage.defaultQuality')}
                        </label>
                        <p className="mb-3 text-xs text-muted">{t('mediaPlayerPage.defaultQualityHint')}</p>
                        <CustomSelect
                            id="media-player-default-quality"
                            value={settings.defaultQualityId}
                            onChange={(value) => updateSettings({ defaultQualityId: value })}
                            className="max-w-xl"
                            options={qualityOptions.map((row) => ({ value: row.id, label: row.label }))}
                        />
                    </div>
                    {isPlexDirectMode() ? (
                        <div className="py-4">
                            <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-remote-quality">
                                {t('mediaPlayerPage.remoteQuality')}
                            </label>
                            <p className="mb-3 text-xs text-muted">{t('mediaPlayerPage.remoteQualityHint')}</p>
                            <CustomSelect
                                id="media-player-remote-quality"
                                value={settings.remoteQualityId}
                                onChange={(value) => updateSettings({ remoteQualityId: value })}
                                className="max-w-xl"
                                options={remoteQualityOptions}
                            />
                        </div>
                    ) : null}
                    {isPlexClientApp() ? (
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.autoQuality')}
                            description={t('mediaPlayerPage.autoQualityHint')}
                            checked={settings.autoQuality}
                            onChange={(checked) => updateSettings({ autoQuality: checked })}
                        />
                    ) : null}
                </div>
            </section>
            <div className="grid w-full grid-cols-1 gap-6 xl:grid-cols-2">
                <section className={sectionClass}>
                    <div className="border-b border-border px-5 py-4 sm:px-6">
                        <h2 className="text-sm font-black uppercase tracking-widest text-muted">{t('mediaPlayerPage.settingsAudio')}</h2>
                    </div>
                    <div className="px-5 py-2 sm:px-6">
                        <div className="border-b border-border/40 py-4">
                            <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-audio-language">
                                {t('mediaPlayerPage.audioLanguage')}
                            </label>
                            <p className="mb-3 text-xs text-muted">{t('mediaPlayerPage.audioLanguageHint')}</p>
                            <CustomSelect
                                id="media-player-audio-language"
                                value={settings.audioLanguage}
                                onChange={(value) => updateSettings({ audioLanguage: value })}
                                className="max-w-xl"
                                options={[
                                    { value: '', label: t('mediaPlayerPage.audioLanguageDefault') },
                                    ...PLAYER_AUDIO_LANGUAGES.map((row) => ({ value: row.id, label: row.label })),
                                ]}
                            />
                        </div>
                        <div className="py-4">
                            <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-subtitle-mode">
                                {t('mediaPlayerPage.subtitleMode')}
                            </label>
                            <p className="mb-3 text-xs text-muted">{t('mediaPlayerPage.subtitleModeHint')}</p>
                            <CustomSelect
                                id="media-player-subtitle-mode"
                                value={settings.subtitleMode}
                                onChange={(value) => updateSettings({ subtitleMode: value as PlayerSubtitleMode })}
                                className="max-w-xl"
                                options={subtitleOptions.map((row) => ({ value: row.id, label: row.label }))}
                            />
                        </div>
                        <div className="border-b border-border/40 py-4">
                            <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-subtitle-size">
                                {t('mediaPlayerPage.subtitleSize')}
                            </label>
                            <CustomSelect
                                id="media-player-subtitle-size"
                                value={String(settings.subtitleSize)}
                                onChange={(value) => updateSettings({ subtitleSize: Number(value) })}
                                className="max-w-xl"
                                options={PLAYER_SUBTITLE_SIZES.map((value) => ({ value: String(value), label: `${value}%` }))}
                            />
                        </div>
                        <div className="border-b border-border/40 py-4">
                            <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-subtitle-color">
                                {t('mediaPlayerPage.subtitleColor')}
                            </label>
                            <CustomSelect
                                id="media-player-subtitle-color"
                                value={settings.subtitleColor}
                                onChange={(value) => updateSettings({ subtitleColor: value })}
                                className="max-w-xl"
                                options={[
                                    { value: '#ffffff', label: 'White' },
                                    { value: '#ffe566', label: 'Yellow' },
                                    { value: '#7dd3fc', label: 'Cyan' },
                                ]}
                            />
                        </div>
                        <div className="border-b border-border/40 py-4">
                            <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-subtitle-bg">
                                {t('mediaPlayerPage.subtitleBackground')}
                            </label>
                            <CustomSelect
                                id="media-player-subtitle-bg"
                                value={settings.subtitleBackground}
                                onChange={(value) => updateSettings({ subtitleBackground: value as typeof settings.subtitleBackground })}
                                className="max-w-xl"
                                options={[
                                    { value: 'none', label: t('mediaPlayerPage.subtitleBackgroundNone') },
                                    { value: 'dim', label: t('mediaPlayerPage.subtitleBackgroundDim') },
                                    { value: 'solid', label: t('mediaPlayerPage.subtitleBackgroundSolid') },
                                ]}
                            />
                        </div>
                        <div className="py-4">
                            <label className="mb-2 block text-sm font-bold text-text" htmlFor="media-player-subtitle-pos">
                                {t('mediaPlayerPage.subtitlePosition')}
                            </label>
                            <CustomSelect
                                id="media-player-subtitle-pos"
                                value={settings.subtitlePosition}
                                onChange={(value) => updateSettings({ subtitlePosition: value as typeof settings.subtitlePosition })}
                                className="max-w-xl"
                                options={[
                                    { value: 'bottom', label: t('mediaPlayerPage.subtitlePositionBottom') },
                                    { value: 'middle', label: t('mediaPlayerPage.subtitlePositionMiddle') },
                                    { value: 'top', label: t('mediaPlayerPage.subtitlePositionTop') },
                                ]}
                            />
                        </div>
                    </div>
                </section>

                <section className={sectionClass}>
                    <div className="border-b border-border px-5 py-4 sm:px-6">
                        <h2 className="text-sm font-black uppercase tracking-widest text-muted">{t('mediaPlayerPage.settingsSkipping')}</h2>
                    </div>
                    <div className="px-5 py-2 sm:px-6">
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.nightMode')}
                            description={t('mediaPlayerPage.nightModeHint')}
                            checked={settings.nightMode}
                            onChange={(checked) => updateSettings({ nightMode: checked })}
                        />
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.whoIsOnScreen')}
                            description={t('mediaPlayerPage.whoIsOnScreenHint')}
                            checked={settings.whoIsOnScreen}
                            onChange={(checked) => updateSettings({ whoIsOnScreen: checked })}
                        />
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.showChapters')}
                            description={t('mediaPlayerPage.showChaptersHint')}
                            checked={settings.showChapters}
                            onChange={(checked) => updateSettings({ showChapters: checked })}
                        />
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.matchFrameRate')}
                            description={t('mediaPlayerPage.matchFrameRateHint')}
                            checked={settings.matchFrameRate}
                            onChange={(checked) => updateSettings({ matchFrameRate: checked })}
                        />
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.audioPassthrough')}
                            description={t('mediaPlayerPage.audioPassthroughHint')}
                            checked={settings.audioPassthrough}
                            onChange={(checked) => updateSettings({ audioPassthrough: checked })}
                        />
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.boostDialog')}
                            description={t('mediaPlayerPage.boostDialogHint')}
                            checked={settings.boostDialog}
                            onChange={(checked) => updateSettings({ boostDialog: checked })}
                        />
                        <SettingsToggleRow
                            title={t('mediaPlayerPage.normalizeLoudness')}
                            description={t('mediaPlayerPage.normalizeLoudnessHint')}
                            checked={settings.normalizeLoudness}
                            onChange={(checked) => updateSettings({ normalizeLoudness: checked })}
                        />
                        <div className="flex flex-col gap-1 border-b border-border py-3 sm:flex-row sm:items-center sm:justify-between">
                            <div className="min-w-0 sm:pr-4">
                                <p className="text-sm font-semibold text-ink">{t('mediaPlayerPage.cinemaTrailers')}</p>
                                <p className="mt-0.5 text-xs text-muted">{t('mediaPlayerPage.cinemaTrailersHint')}</p>
                            </div>
                            <CustomSelect
                                value={String(settings.cinemaTrailerCount || 0)}
                                options={[0, 1, 2, 3, 4, 5].map((n) => ({
                                    value: String(n),
                                    label: n === 0 ? t('mediaPlayerPage.skipMarkerOff') : String(n),
                                }))}
                                onChange={(value) => {
                                    const n = Math.min(5, Math.max(0, Number(value) || 0));
                                    updateSettings({ cinemaTrailerCount: n, cinemaTrailers: n > 0 });
                                }}
                            />
                        </div>
                        <div className="flex flex-col gap-1 border-b border-border py-3 sm:flex-row sm:items-center sm:justify-between">
                            <div className="min-w-0 sm:pr-4">
                                <p className="text-sm font-semibold text-ink">{t('mediaPlayerPage.autoSkipIntro')}</p>
                                <p className="mt-0.5 text-xs text-muted">{t('mediaPlayerPage.autoSkipIntroHint')}</p>
                            </div>
                            <CustomSelect
                                value={settings.skipIntroMode}
                                options={[
                                    { value: 'off', label: t('mediaPlayerPage.skipMarkerOff') },
                                    { value: 'manual', label: t('mediaPlayerPage.skipMarkerManual') },
                                    { value: 'auto', label: t('mediaPlayerPage.skipMarkerAuto') },
                                ]}
                                onChange={(value) => updateSettings({
                                    skipIntroMode: value as typeof settings.skipIntroMode,
                                    autoSkipIntro: value === 'auto',
                                })}
                            />
                        </div>
                        <div className="flex flex-col gap-1 py-3 sm:flex-row sm:items-center sm:justify-between">
                            <div className="min-w-0 sm:pr-4">
                                <p className="text-sm font-semibold text-ink">{t('mediaPlayerPage.autoSkipCredits')}</p>
                                <p className="mt-0.5 text-xs text-muted">{t('mediaPlayerPage.autoSkipCreditsHint')}</p>
                            </div>
                            <CustomSelect
                                value={settings.skipCreditsMode}
                                options={[
                                    { value: 'off', label: t('mediaPlayerPage.skipMarkerOff') },
                                    { value: 'manual', label: t('mediaPlayerPage.skipMarkerManual') },
                                    { value: 'auto', label: t('mediaPlayerPage.skipMarkerAuto') },
                                ]}
                                onChange={(value) => updateSettings({
                                    skipCreditsMode: value as typeof settings.skipCreditsMode,
                                    autoSkipCredits: value === 'auto',
                                })}
                            />
                        </div>
                    </div>
                </section>
            </div>
            </div>
            ) : null}

            {versionLabel}
            {toastNode}

            <StickySaveBar bare className="!bottom-5">
                {dirty ? (
                    <p className="px-2 text-xs font-bold text-muted">{t('mediaPlayerPage.unsavedSettings')}</p>
                ) : saveState === 'saved' ? (
                    <p className="px-2 text-xs font-bold text-muted">{t('mediaPlayerPage.settingsSaved')}</p>
                ) : saveState === 'error' ? (
                    <p className="px-2 text-xs font-bold text-red-400">{t('mediaPlayerPage.settingsSaveError')}</p>
                ) : null}
                <button
                    type="button"
                    onClick={() => { void handleSave(); }}
                    disabled={!dirty || saving}
                    className="inline-flex items-center justify-center gap-2 rounded-full border border-white/15 bg-[#1c1e24] px-5 py-2.5 text-sm font-bold text-text transition-colors hover:bg-white hover:text-[#111] focus:bg-white focus:text-[#111] focus:border-white focus-visible:bg-white focus-visible:text-[#111] disabled:text-white/40 disabled:hover:bg-[#1c1e24] disabled:hover:text-white/40"
                >
                    {saving ? <Loader2 className="h-4 w-4 animate-spin" /> : <Save className="h-4 w-4" />}
                    {t('mediaPlayerPage.saveSettings')}
                </button>
                <button
                    type="button"
                    onClick={discardAll}
                    disabled={!dirty || saving}
                    className="inline-flex items-center justify-center gap-2 rounded-full border border-white/15 bg-[#1c1e24] px-5 py-2.5 text-sm font-bold text-text transition-colors hover:bg-white hover:text-[#111] focus:bg-white focus:text-[#111] focus:border-white focus-visible:bg-white focus-visible:text-[#111] disabled:text-white/40 disabled:hover:bg-[#1c1e24] disabled:hover:text-white/40"
                >
                    {t('mediaPlayerPage.discardChanges')}
                </button>
            </StickySaveBar>
        </div>
    );
};

