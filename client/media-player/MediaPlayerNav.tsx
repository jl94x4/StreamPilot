import { isPhoneUi } from '../plex-client/config';
import { NativePhoneSkeletonBridge } from './NativePhoneSkeletonBridge';
import { NativePhoneEmptyBridge } from './NativePhoneEmptyBridge';
import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { listMediaDownloads, mediaDownloadsAvailable, onMediaDownloadChange } from '../plex-client/mediaDownloads';
import {
    ChevronRight,
    CircleAlert,
    Clapperboard,
    Bookmark,
    BarChart3,
    Download,
    Home,
    Image as ImageIcon,
    Library,
    ListMusic,
    LogOut,
    Menu,
    Music,
    Radio,
    Search,
    Settings,
    Users,
    TvMinimal,
    User,
    X,
} from 'lucide-react';
import {
    apiFetch,
    exitToPortal,
    lockBackgroundScroll,
    logoutMediaPlayer,
    portalUrl,
    PlexHomeSwitchModal,
    useDiscoverI18n,
    type PlexHomeProfile,
} from './host';
import { fetchMediaPlayerMe } from './api';
import { homeLibraryShown, type HomeLibraryPicks } from './homeLibraries';
import { applyLibraryNavOrder, PLAYER_SETTINGS_DRAFT_EVENT, PLAYER_SETTINGS_EVENT, readPlayerSettings, type PlayerNavItem, type PlayerSettings } from './playerSettings';
import { clearHeroSlidesCache, clearPlayerLibrariesCache, invalidatePlayerHomeCache } from './playerMemory';
import { PLAYER_TV_NAV_EVENT } from './paths';
import { PlayerLibraryManager } from './PlayerLibraryManager';
import { argb, NativeChromeBridge, svgPaths } from './NativeChromeBridge';
import { isNativePhoneHomeSupported } from '../plex-client/nativePhoneHome';
import { nativePhoneBarHide, nativePhoneBarShow, nativePhoneMenuHide, nativePhoneMenuShow, onNativePhoneMenuAction } from '../plex-client/nativePhoneMenu';
import { PERF_FLAGS_EVENT, readPerfFlags } from './PlayerPerfOverlay';
import { isNativeHomeSupported, nativeHomeSetBlocked } from '../plex-client/nativeHome';
import { nativeAuthPhoneSupported, nativeAuthSupported, useNativeAuth } from '../plex-client/useNativeAuth';
import { TvButton } from '../shared/TvButton';
import type { PlayerProfile, PlayerSection } from './types';
import { focusTvContent, hasRememberedTvFocus, restoreTvFocusWhenReady } from '../plex-client/useTvRemote';

type NavPage = 'home' | 'watchlist' | 'history' | 'livetv' | 'downloads' | 'playlists' | 'library' | 'settings' | 'other';

type Props = {
    libraries: PlayerSection[];
    libraryOrder: string[];
    page: NavPage;
    activeLibraryKey?: string;
    expanded: boolean;
    onToggleExpanded: () => void;
    onHome: () => void;
    onWatchlist: () => void;
    /** History page; omitted when hidden in Settings. */
    onHistory?: () => void;
    onLiveTv?: () => void;
    onDownloads?: () => void;
    onSearch: () => void;
    onOpenLibrary: (section: PlayerSection) => void;
    onOpenPlaylists?: () => void;
    onOpenSettings: () => void;
    /** Phone Watch Together join form, offered only while the native room (smpNativeOwp) is on. */
    onOpenWatchTogetherJoin?: () => void;
    playlistsEnabled?: boolean;
    offline?: boolean;
    /** Server ids currently unreachable — orange ! on matching library rows. */
    offlineServerIds?: string[];
    /** TV: open the menu as icons only (Settings → Side menu). */
    iconsOnly?: boolean;
    /** TV: keep the dark panel behind the closed menu (Settings → Closed side menu). */
    closedPanel?: boolean;
};

/** Fixed slot so every row’s glyph shares one vertical column (Lucide viewBoxes differ). */
const NAV_ICON_SLOT = 'inline-flex h-5 w-5 shrink-0 items-center justify-center';
const NAV_ICON_CLASS = 'h-4 w-4';

/** Titles currently downloading or queued, kept live from the native downloader. */
const useActiveDownloadCount = (enabled: boolean) => {
    const [count, setCount] = useState(0);
    useEffect(() => {
        if (!enabled) {
            setCount(0);
            return undefined;
        }
        let cancelled = false;
        const refresh = async () => {
            try {
                if (!(await mediaDownloadsAvailable())) return;
                const rows = await listMediaDownloads();
                if (cancelled) return;
                setCount(rows.filter((row) => row.status === 'downloading' || row.status === 'queued').length);
            } catch {
                /* keep the last count */
            }
        };
        void refresh();
        // Progress events fire every few hundred ms: re-read at most about once a second, always
        // ending on the latest state (a status change must never be swallowed).
        let timer = 0;
        const off = onMediaDownloadChange(() => {
            if (timer) return;
            timer = window.setTimeout(() => {
                timer = 0;
                void refresh();
            }, 900);
        });
        return () => {
            cancelled = true;
            if (timer) window.clearTimeout(timer);
            off();
        };
    }, [enabled]);
    return count;
};

const NavIcon: React.FC<{ children: React.ReactNode }> = ({ children }) => (
    <span className={NAV_ICON_SLOT} aria-hidden>
        {children}
    </span>
);

const libraryIcon = (type: string) => {
    if (type === 'show') return TvMinimal;
    if (type === 'artist') return Music;
    if (type === 'photo') return ImageIcon;
    return Clapperboard;
};

const NavAvatar: React.FC<{ profile: PlayerProfile | null; sizeClass: string }> = ({ profile, sizeClass }) => {
    const [failed, setFailed] = useState(false);
    const src = profile?.thumb && !failed ? portalUrl(profile.thumb) : '';
    const initial = String(profile?.username || '?').trim().charAt(0).toUpperCase() || '?';
    if (src) {
        return (
            <img
                src={src}
                alt=""
                className={`${sizeClass} shrink-0 rounded-full object-cover bg-white/10 ring-1 ring-white/20`}
                onError={() => setFailed(true)}
            />
        );
    }
    return (
        <span className={`inline-flex ${sizeClass} shrink-0 items-center justify-center rounded-full bg-white/10 text-xs font-black text-white ring-1 ring-white/20`}>
            {profile?.username ? initial : <User className="h-4 w-4" />}
        </span>
    );
};

const navButtonClass = (active: boolean, expanded: boolean, tv = false) => (
    `flex items-center text-left text-sm font-semibold transition-colors ${
        expanded
            ? 'w-full gap-3 rounded-full px-3 py-2.5'
            : 'h-9 w-9 justify-center rounded-full'
    } ${
        active && expanded && !tv
            ? 'bg-white text-zinc-900 shadow-lg shadow-black/25'
            // TV: no hover fill — Android WebView sticks :hover on library rows after D-pad.
            : (tv ? 'text-white/80' : 'text-white/80 hover:bg-white/10 hover:text-white')
    }`
);

const tvNavProps = (isTvShell: boolean, expanded: boolean, active = false) => ({
    'data-tv-item': '1' as const,
    'data-tv-nav': '1' as const,
    ...(active ? { 'data-tv-nav-active': '1' as const } : {}),
    tabIndex: isTvShell && !expanded ? -1 : 0,
});

export const MediaPlayerNav = React.memo(function MediaPlayerNav({
    libraries,
    libraryOrder,
    page,
    activeLibraryKey,
    expanded,
    onToggleExpanded,
    onHome,
    onWatchlist,
    onHistory,
    onLiveTv,
    onDownloads,
    onSearch,
    onOpenLibrary,
    onOpenPlaylists,
    onOpenSettings,
    onOpenWatchTogetherJoin,
    playlistsEnabled = true,
    offline = false,
    offlineServerIds = [],
    iconsOnly = false,
    closedPanel = false,
}: Props) {
    const { t } = useDiscoverI18n();
    const activeDownloads = useActiveDownloadCount(Boolean(onDownloads));
    const [mobileOpen, setMobileOpen] = useState(false);
    const [profile, setProfile] = useState<PlayerProfile | null>(null);
    const [draftLibraryOrder, setDraftLibraryOrder] = useState<string[] | null>(null);
    // Settings → Sidebar items. Follows the unsaved draft too, so a toggle shows straight away.
    const [hiddenNavItems, setHiddenNavItems] = useState<PlayerNavItem[]>(() => readPlayerSettings().hiddenNavItems);
    const navShown = (item: PlayerNavItem) => !hiddenNavItems.includes(item);
    // The hearts in Settings (Libraries to show): an empty heart leaves a library out of the sidebar too.
    const [libraryPicks, setLibraryPicks] = useState<HomeLibraryPicks>(() => readPlayerSettings().homeLibraries);
    const [manageLibrariesOpen, setManageLibrariesOpen] = useState(false);
    const [homeSwitchOpen, setHomeSwitchOpen] = useState(false);
    const [homeSwitchUsers, setHomeSwitchUsers] = useState<PlexHomeProfile[]>([]);
    const [homeSwitchCurrentId, setHomeSwitchCurrentId] = useState<string | null>(null);
    const [homeSwitchRememberUserId, setHomeSwitchRememberUserId] = useState<string | null>(null);
    const [homeSwitchAvailable, setHomeSwitchAvailable] = useState(false);
    const [homeSwitchBusy, setHomeSwitchBusy] = useState(false);
    const [homeSwitchError, setHomeSwitchError] = useState('');
    const isPlexClient = typeof window !== 'undefined' && Boolean(window.__PLEX_CLIENT__);
    const orderedLibraries = applyLibraryNavOrder(libraries, draftLibraryOrder || libraryOrder)
        .filter((section) => homeLibraryShown(libraryPicks, section.serverId, section.key));
    const offlineServerSet = useMemo(
        () => new Set((offlineServerIds || []).map((id) => String(id || '').trim()).filter(Boolean)),
        [offlineServerIds],
    );
    const libraryServerOffline = useCallback((section: PlayerSection) => {
        if (offline) return true;
        const fromKey = String(section.key || '').includes('::')
            ? String(section.key).split('::')[0]
            : '';
        const serverId = String(section.serverId || fromKey || '').trim();
        return serverId ? offlineServerSet.has(serverId) : false;
    }, [offline, offlineServerSet]);
    const isTvShell = typeof document !== 'undefined' && (
        document.documentElement?.dataset?.tv === '1'
        || window.__PLEX_CLIENT__?.isTv === true
    );
    const [nativeChromeFlag, setNativeChromeFlag] = useState(() => readPerfFlags().nativeHome);
    useEffect(() => {
        const onFlags = () => setNativeChromeFlag(readPerfFlags().nativeHome);
        window.addEventListener(PERF_FLAGS_EVENT, onFlags);
        return () => window.removeEventListener(PERF_FLAGS_EVENT, onFlags);
    }, []);
    const nativeChromeOn = nativeChromeFlag && isNativeHomeSupported();

    const loadHomeProfiles = useCallback(async () => {
        try {
            const data = await apiFetch('/api/auth/plex/home-profiles');
            const users = Array.isArray(data?.users) ? data.users : [];
            const available = !!data?.available && users.length > 1;
            setHomeSwitchUsers(users);
            setHomeSwitchCurrentId(data?.currentUserId || null);
            setHomeSwitchRememberUserId(data?.rememberUserId || null);
            setHomeSwitchAvailable(available);
            return { available, users };
        } catch {
            setHomeSwitchAvailable(false);
            setHomeSwitchUsers([]);
            return { available: false, users: [] as PlexHomeProfile[] };
        }
    }, []);

    useEffect(() => {
        let cancelled = false;
        fetchMediaPlayerMe()
            .then((data) => {
                if (!cancelled) setProfile(data);
            })
            .catch(() => {
                if (!cancelled) setProfile(null);
            });
        return () => { cancelled = true; };
    }, []);

    useEffect(() => {
        if (!isTvShell || !expanded) return undefined;
        const id = window.setTimeout(() => {
            const root = document.querySelector('[data-tv-nav-root="1"]');
            if (!root) return;
            const active = root.querySelector<HTMLElement>('[data-tv-nav="1"][data-tv-nav-active="1"]');
            const first = root.querySelector<HTMLElement>('[data-tv-nav="1"]');
            const target = active || first;
            if (target && !root.contains(document.activeElement)) target.focus({ preventScroll: true });
        }, 30);
        return () => window.clearTimeout(id);
    }, [expanded, isTvShell]);

    useEffect(() => {
        if (isTvShell && !expanded) return undefined;
        void loadHomeProfiles();
        return undefined;
    }, [expanded, isTvShell, loadHomeProfiles]);

    useEffect(() => {
        const onDraft = (event: Event) => {
            const detail = (event as CustomEvent<{ libraryNavOrder?: string[] }>).detail;
            setDraftLibraryOrder(Array.isArray(detail?.libraryNavOrder) ? detail.libraryNavOrder : null);
        };
        const clearDraft = () => setDraftLibraryOrder(null);
        window.addEventListener(PLAYER_SETTINGS_DRAFT_EVENT, onDraft);
        window.addEventListener(PLAYER_SETTINGS_EVENT, clearDraft);
        return () => {
            window.removeEventListener(PLAYER_SETTINGS_DRAFT_EVENT, onDraft);
            window.removeEventListener(PLAYER_SETTINGS_EVENT, clearDraft);
        };
    }, []);

    useEffect(() => {
        const onDraft = (event: Event) => {
            const detail = (event as CustomEvent<Partial<PlayerSettings>>).detail;
            if (Array.isArray(detail?.hiddenNavItems)) setHiddenNavItems(detail.hiddenNavItems);
            if (detail?.homeLibraries && typeof detail.homeLibraries === 'object') setLibraryPicks(detail.homeLibraries);
        };
        const onSaved = () => {
            const saved = readPlayerSettings();
            setHiddenNavItems(saved.hiddenNavItems);
            setLibraryPicks(saved.homeLibraries);
        };
        window.addEventListener(PLAYER_SETTINGS_DRAFT_EVENT, onDraft);
        window.addEventListener(PLAYER_SETTINGS_EVENT, onSaved);
        return () => {
            window.removeEventListener(PLAYER_SETTINGS_DRAFT_EVENT, onDraft);
            window.removeEventListener(PLAYER_SETTINGS_EVENT, onSaved);
        };
    }, []);

    useEffect(() => {
        setDraftLibraryOrder(null);
    }, [libraryOrder]);

    useEffect(() => {
        if (!mobileOpen) return undefined;
        const onKey = (event: KeyboardEvent) => {
            if (event.key === 'Escape') setMobileOpen(false);
        };
        window.addEventListener('keydown', onKey);
        const unlock = lockBackgroundScroll();
        return () => {
            window.removeEventListener('keydown', onKey);
            unlock();
        };
    }, [mobileOpen]);

    const closeMobile = () => setMobileOpen(false);

    // Phone (beta setting "Native phone screens"): the slide-in menu is drawn by the native menu overlay. The web panel stays mounted
    // (hidden) as the source of truth: it is scanned into rows, and every native tap clicks the matching web item.
    const phoneMenu = !isTvShell && isPhoneUi() && readPlayerSettings().nativePhoneUi === true && isNativePhoneHomeSupported();
    const phoneRefs = React.useRef(new Map<string, HTMLElement>());
    useEffect(() => {
        if (!phoneMenu) return undefined;
        if (!mobileOpen) {
            void nativePhoneMenuHide();
            return undefined;
        }
        const timer = window.setTimeout(() => {
            const panel = document.querySelector<HTMLElement>('.player-phone-nav-panel nav');
            if (!panel) return;
            const clean = (v: string | null | undefined) => String(v || '').replace(/\s+/g, ' ').trim();
            const refs = new Map<string, HTMLElement>();
            const rows: Array<Record<string, unknown>> = [];
            let ruled = false;
            panel.querySelectorAll<HTMLElement>('button, p, [aria-live]').forEach((el, index) => {
                if (el.tagName === 'P') {
                    if (el.closest('button')) return;
                    rows.push({ t: 'label', l: clean(el.textContent) });
                    return;
                }
                if (el.tagName !== 'BUTTON') {
                    if (!el.closest('button') && clean(el.textContent)) rows.push({ t: 'note', l: clean(el.textContent) });
                    return;
                }
                if (!ruled && el.closest('.border-t')) {
                    ruled = true;
                    rows.push({ t: 'rule' });
                }
                const label = el.querySelector<HTMLElement>('.player-nav-label');
                const title = clean(label?.textContent) || el.getAttribute('title') || el.getAttribute('aria-label') || `item${index}`;
                const key = `${index}|${title}`;
                refs.set(key, el);
                const img = el.querySelector<HTMLImageElement>('img');
                const fallback = !img ? Array.from(el.querySelectorAll<HTMLElement>('span.rounded-full')).find((x) => !x.querySelector('svg')) : null;
                const badge = Array.from(el.querySelectorAll<HTMLElement>('span')).find((x) => x.className.includes('bg-plex') && !x.className.includes('rounded-full bg-plex/'));
                rows.push({
                    t: 'item', k: key, l: title,
                    a: el.getAttribute('data-tv-nav-active') === '1',
                    badge: badge ? clean(badge.textContent) : '',
                    av: img?.currentSrc || img?.src || '',
                    in: fallback ? clean(fallback.textContent) : '',
                    sh: Array.from(el.querySelectorAll<SVGElement>('svg')).map((svg) => ({
                        d: svgPaths(svg),
                        c: argb(getComputedStyle(svg).color),
                        sw: Number.parseFloat(svg.getAttribute('stroke-width') || '2') || 2,
                        vb: Number((svg.getAttribute('viewBox') || '0 0 24 24').split(/\s+/)[2]) || 24,
                    })),
                });
            });
            phoneRefs.current = refs;
            void nativePhoneMenuShow(JSON.stringify({ accent: getComputedStyle(document.documentElement).getPropertyValue('--color-plex').trim() || '247 198 0', rows }));
        }, 0);
        return () => window.clearTimeout(timer);
    }, [phoneMenu, mobileOpen, activeDownloads, libraries, page, profile]);
    // The top bar itself (the strip and its menu button) is drawn by the same overlay, measured from the web copy (kept in place, hidden).
    const [barShown, setBarShown] = useState(false);
    const showBar = phoneMenu && page !== 'other';
    useEffect(() => {
        if (!showBar) {
            void nativePhoneBarHide();
            setBarShown(false);
            return undefined;
        }
        let cancelled = false;
        const scan = () => {
            const bar = document.querySelector<HTMLElement>('.player-phone-topbar');
            const btn = bar?.querySelector<HTMLElement>('.player-phone-nav-toggle');
            if (!bar || !btn || cancelled) return;
            const dpr = window.devicePixelRatio || 1;
            const bs = getComputedStyle(bar);
            const ns = getComputedStyle(btn);
            const br = bar.getBoundingClientRect();
            const nr = btn.getBoundingClientRect();
            const svg = btn.querySelector<SVGElement>('svg');
            const sr = svg?.getBoundingClientRect();
            const px = (v: number) => Math.round(v * dpr * 100) / 100;
            const spec = {
                x: px(br.left), y: px(br.top), w: px(br.width), h: px(br.height),
                bg: argb(bs.backgroundColor), bd: Number.parseFloat(bs.borderBottomWidth) > 0 ? argb(bs.borderBottomColor) : 0, bw: Number.parseFloat(bs.borderBottomWidth) * dpr || 1,
                btn: {
                    x: px(nr.left - br.left), y: px(nr.top - br.top), w: px(nr.width), h: px(nr.height),
                    bg: argb(ns.backgroundColor), bd: argb(ns.borderTopColor), bw: (Number.parseFloat(ns.borderTopWidth) || 1) * dpr, r: px(Number.parseFloat(ns.borderTopLeftRadius) || 0),
                    icon: svg && sr ? { d: svgPaths(svg), c: argb(getComputedStyle(svg).color), sw: Number.parseFloat(svg.getAttribute('stroke-width') || '2') || 2, vb: Number((svg.getAttribute('viewBox') || '0 0 24 24').split(' ')[2]) || 24, s: px(sr.width) } : null,
                },
            };
            void nativePhoneBarShow(JSON.stringify(spec)).then((ok) => { if (ok && !cancelled) setBarShown(true); });
        };
        const first = window.setTimeout(scan, 0);
        const second = window.setTimeout(scan, 400);
        window.addEventListener('resize', scan);
        return () => {
            cancelled = true;
            window.clearTimeout(first);
            window.clearTimeout(second);
            window.removeEventListener('resize', scan);
        };
    }, [showBar]);
    useEffect(() => () => { void nativePhoneBarHide(); }, []);
    useEffect(() => {
        if (!phoneMenu) return undefined;
        return onNativePhoneMenuAction((id) => {
            if (id === 'bar:menu') { setMobileOpen(true); return; }
            if (id === 'close') { setMobileOpen(false); return; }
            if (id.startsWith('item:')) phoneRefs.current.get(id.slice(5))?.click();
        });
    }, [phoneMenu]);
    useEffect(() => () => { void nativePhoneMenuHide(); }, []);

    const go = (action: () => void) => {
        action();
        closeMobile();
        if (isTvShell) {
            try {
                delete document.documentElement.dataset.tvNavOpen;
            } catch {
                /* ignore */
            }
            window.dispatchEvent(new CustomEvent(PLAYER_TV_NAV_EVENT, { detail: { action: 'close' } }));
            // Home reset remembers Continue Watching before this frame; wait for that
            // poster instead of falling through to the hero while row 0 remounts.
            window.requestAnimationFrame(() => {
                // Settings has no remembered row: it always opens on its Home tab, once the page has mounted.
                if (/\/settings\/?$/.test(window.location.pathname) || hasRememberedTvFocus()) restoreTvFocusWhenReady();
                else focusTvContent();
            });
        }
    };

    // The panel sits beside the side menu, which stays open (TV) / on screen (desktop). Phones close the
    // menu sheet and use a bottom sheet instead.
    const openLibraryManager = () => {
        closeMobile();
        setManageLibrariesOpen(true);
    };

    const closeLibraryManager = () => {
        setManageLibrariesOpen(false);
        if (isTvShell) {
            try {
                delete document.documentElement.dataset.tvNavOpen;
            } catch {
                /* ignore */
            }
            window.dispatchEvent(new CustomEvent(PLAYER_TV_NAV_EVENT, { detail: { action: 'close' } }));
            window.requestAnimationFrame(() => focusTvContent());
        }
    };

    const openHomeSwitcher = async () => {
        setHomeSwitchError('');
        closeMobile();
        if (isTvShell) {
            try {
                delete document.documentElement.dataset.tvNavOpen;
            } catch {
                /* ignore */
            }
            window.dispatchEvent(new CustomEvent(PLAYER_TV_NAV_EVENT, { detail: { action: 'close' } }));
        }
        setHomeSwitchOpen(true);
        const result = await loadHomeProfiles();
        if (!result.users.length) {
            setHomeSwitchError(t('mediaPlayerPage.switchUserError'));
        }
    };

    const handleHomeSwitch = async (user: PlexHomeProfile, pin: string | undefined, remember: boolean) => {
        setHomeSwitchBusy(true);
        setHomeSwitchError('');
        try {
            await apiFetch('/api/auth/plex/home-profiles/switch', {
                method: 'POST',
                body: JSON.stringify({
                    userId: user.id,
                    remember: remember === true,
                    ...(pin ? { pin } : {}),
                }),
            });
            invalidatePlayerHomeCache();
            clearPlayerLibrariesCache();
            clearHeroSlidesCache();
            window.location.reload();
        } catch (err: any) {
            setHomeSwitchError(err?.message || t('mediaPlayerPage.switchUserError'));
            setHomeSwitchBusy(false);
        }
    };

    // The Home profile switcher drawn natively (TV, and the phone with native screens on): the same view as the boot picker. The page keeps the switch itself.
    const nativeSwitch = nativeAuthSupported() || nativeAuthPhoneSupported();
    const [homeSwitchRemember, setHomeSwitchRemember] = useState(false);
    useEffect(() => { if (homeSwitchOpen) setHomeSwitchRemember(!!homeSwitchRememberUserId); }, [homeSwitchOpen, homeSwitchRememberUserId]);
    // While the native switcher is up the native Home rows must not keep the remote or the Back key (the same hold the sidebar takes).
    useEffect(() => {
        if (!nativeSwitch || !homeSwitchOpen || !isTvShell) return undefined;
        void nativeHomeSetBlocked(true);
        return () => { void nativeHomeSetBlocked(false); };
    }, [nativeSwitch, homeSwitchOpen, isTvShell]);
    const isSameHomeProfile = (user: PlexHomeProfile, id?: string | null) => !!id && String(user.id) === String(id);
    useNativeAuth(
        nativeSwitch && homeSwitchOpen
            ? {
                stage: 'profiles',
                title: 'Who’s watching?',
                subtitle: isTvShell ? '' : 'Switch to another profile on this device. PIN-protected profiles need their Home PIN.',
                error: homeSwitchError,
                users: homeSwitchUsers.filter((user) => user?.id).map((user) => ({
                    id: user.id,
                    name: user.title || user.id,
                    thumb: user.thumb,
                    prot: Boolean(user.protected),
                    cur: isSameHomeProfile(user, homeSwitchCurrentId),
                    tag: isSameHomeProfile(user, homeSwitchCurrentId) ? 'Watching' : (isSameHomeProfile(user, homeSwitchRememberUserId) ? 'Auto sign-in' : ''),
                })),
                buttons: [
                    ...(!isTvShell ? [{ k: 'remember', l: `Automatically sign in as this profile next time: ${homeSwitchRemember ? 'On' : 'Off'}` }] : []),
                    ...(isPlexClient ? [{ k: 'logout', l: 'Log out' }] : []),
                ],
            }
            : null,
        (key) => {
            if (!homeSwitchOpen || homeSwitchBusy) return;
            if (key === 'back') {
                setHomeSwitchOpen(false);
                if (isTvShell) window.requestAnimationFrame(() => focusTvContent());
            } else if (key === 'remember') {
                setHomeSwitchRemember((on) => !on);
            } else if (key === 'logout') {
                setHomeSwitchOpen(false);
                void logoutMediaPlayer();
            } else if (key.startsWith('user:')) {
                const [, id, pinValue] = key.split(':');
                const user = homeSwitchUsers.find((row) => String(row.id) === id);
                if (!user) return;
                if (isSameHomeProfile(user, homeSwitchCurrentId)) {
                    setHomeSwitchOpen(false);
                    if (isTvShell) window.requestAnimationFrame(() => focusTvContent());
                    return;
                }
                void handleHomeSwitch(user, pinValue || undefined, homeSwitchRemember);
            }
        },
        true,
    );

    // showAll: every entry (libraries, sign out). Icons-only TV menus show all without labels.
    const renderNav = (showLabels: boolean, desktop = false, showAll = showLabels) => {
        // Collapsed: Home / Search / Settings / avatar only. Libraries + logout appear when expanded.
        const compact = !showLabels;
        return (
        <nav className={`flex max-h-full min-h-0 flex-col ${showLabels ? 'gap-3 px-2.5 py-3' : 'items-center gap-1.5 px-1.5 py-2.5'}`}>
            {desktop && !isTvShell ? (
                <button
                    type="button"
                    className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full text-white/80 hover:bg-white/10 hover:text-white"
                    onClick={onToggleExpanded}
                    title={expanded ? t('mediaPlayerPage.collapseNav') : t('mediaPlayerPage.expandNav')}
                    aria-label={expanded ? t('mediaPlayerPage.collapseNav') : t('mediaPlayerPage.expandNav')}
                >
                    <Menu className={NAV_ICON_CLASS} />
                </button>
            ) : null}
            {offline && showLabels ? (
                <div
                    className="mx-1 rounded-lg border border-amber-400/25 bg-amber-500/10 px-2 py-1.5 text-center text-[10px] font-bold uppercase tracking-[0.14em] text-amber-100/90"
                    aria-live="polite"
                >
                    {t('mediaPlayerPage.offlineBadge')}
                </div>
            ) : null}
            {offline && compact ? (
                <div
                    className="mb-0.5 flex h-7 w-7 items-center justify-center rounded-full border border-amber-400/30 bg-amber-500/15"
                    title={t('mediaPlayerPage.offlineBadge')}
                    aria-label={t('mediaPlayerPage.offlineBadge')}
                    aria-live="polite"
                >
                    <span className="h-1.5 w-1.5 rounded-full bg-amber-400" />
                </div>
            ) : null}
            <div className={`flex shrink-0 flex-col ${showLabels ? 'gap-1' : 'items-center gap-1'}`}>
                <TvButton
                    type="button"
                    {...tvNavProps(isTvShell, expanded, page === 'home')}
                    className={navButtonClass(page === 'home', showLabels, isTvShell)}
                    onClick={() => go(onHome)}
                    title={t('mediaPlayerPage.navHome')}
                >
                    <NavIcon><Home className={NAV_ICON_CLASS} /></NavIcon>
                    {showLabels ? <span className="player-nav-label min-w-0 truncate">{t('mediaPlayerPage.navHome')}</span> : null}
                </TvButton>
                {navShown('watchlist') ? <TvButton
                    type="button"
                    {...tvNavProps(isTvShell, expanded, page === 'watchlist')}
                    className={navButtonClass(page === 'watchlist', showLabels, isTvShell)}
                    onClick={() => go(onWatchlist)}
                    title={t('mediaPlayerPage.navWatchlist')}
                >
                    <NavIcon><Bookmark className={NAV_ICON_CLASS} /></NavIcon>
                    {showLabels ? <span className="player-nav-label min-w-0 truncate">{t('mediaPlayerPage.navWatchlist')}</span> : null}
                </TvButton> : null}
                {onHistory && navShown('history') ? (
                    <TvButton
                        type="button"
                        {...tvNavProps(isTvShell, expanded, page === 'history')}
                        className={navButtonClass(page === 'history', showLabels, isTvShell)}
                        onClick={() => go(onHistory)}
                        title={t('mediaPlayerPage.navInsights')}
                    >
                        <NavIcon><BarChart3 className={NAV_ICON_CLASS} /></NavIcon>
                        {showLabels ? <span className="player-nav-label min-w-0 truncate">{t('mediaPlayerPage.navInsights')}</span> : null}
                    </TvButton>
                ) : null}
                {onLiveTv && navShown('livetv') ? (
                    <TvButton
                        type="button"
                        {...tvNavProps(isTvShell, expanded, page === 'livetv')}
                        className={navButtonClass(page === 'livetv', showLabels, isTvShell)}
                        onClick={() => go(onLiveTv)}
                        title={t('mediaPlayerPage.navLiveTv')}
                    >
                        <NavIcon><Radio className={NAV_ICON_CLASS} /></NavIcon>
                        {showLabels ? <span className="player-nav-label min-w-0 truncate">{t('mediaPlayerPage.navLiveTv')}</span> : null}
                    </TvButton>
                ) : null}
                {onDownloads && !isTvShell && navShown('downloads') ? (
                    <button
                        type="button"
                        className={`${navButtonClass(page === 'downloads', showLabels, isTvShell)} relative`}
                        onClick={() => go(onDownloads)}
                        title={t('mediaPlayerPage.navDownloads')}
                    >
                        <NavIcon><Download className={NAV_ICON_CLASS} /></NavIcon>
                        {showLabels ? <span className="player-nav-label min-w-0 truncate">{t('mediaPlayerPage.navDownloads')}</span> : null}
                        {activeDownloads > 0 ? (
                            <span
                                className={`inline-flex h-5 min-w-5 items-center justify-center rounded-full bg-plex px-1.5 text-[11px] font-extrabold leading-none text-zinc-950 ${showLabels ? 'ml-auto' : 'absolute right-1 top-1'}`}
                                aria-label={`${activeDownloads} downloading`}
                            >
                                {activeDownloads > 99 ? '99+' : activeDownloads}
                            </span>
                        ) : null}
                    </button>
                ) : null}
                {navShown('search') ? <TvButton
                    type="button"
                    {...tvNavProps(isTvShell, expanded, false)}
                    className={navButtonClass(false, showLabels, isTvShell)}
                    onClick={() => go(onSearch)}
                    title={t('mediaPlayerPage.navSearch')}
                >
                    <NavIcon><Search className={NAV_ICON_CLASS} /></NavIcon>
                    {showLabels ? <span className="player-nav-label min-w-0 truncate">{t('mediaPlayerPage.navSearch')}</span> : null}
                </TvButton> : null}
            </div>

            {showAll && (orderedLibraries.length || libraries.length || (playlistsEnabled && onOpenPlaylists)) ? (
                <div
                    data-tv-nav-libraries="1"
                    className={`flex min-h-0 flex-1 flex-col gap-1 ${showLabels ? '' : 'items-center'}`}
                >
                    {!showLabels ? <div className="my-1 h-px w-5 bg-white/15" /> : null}
                    {showLabels && orderedLibraries.length ? (
                        <div className="flex shrink-0 items-center gap-2 px-3 pb-1 pt-1">
                            <p className="text-[10px] font-bold uppercase tracking-[0.18em] text-white/40">
                                {t('mediaPlayerPage.navLibraries')}
                            </p>
                            <div className="h-px min-w-0 flex-1 bg-white/10" />
                        </div>
                    ) : null}
                    <div
                        data-tv-nav-libraries-scroll="1"
                        className={`flex min-h-0 flex-1 flex-col gap-1 overflow-y-auto hide-scrollbar py-0.5 ${showLabels ? '' : 'items-center'}`}
                    >
                        {orderedLibraries.map((section) => {
                            const Icon = libraryIcon(section.type);
                            const active = page === 'library' && String(activeLibraryKey) === String(section.key);
                            const serverOffline = libraryServerOffline(section);
                            const label = serverOffline
                                ? `${section.title} — ${t('mediaPlayerPage.libraryServerOffline')}`
                                : section.title;
                            return (
                                <TvButton
                                    key={section.key}
                                    type="button"
                                    {...tvNavProps(isTvShell, expanded, active)}
                                    className={navButtonClass(active, showLabels, isTvShell)}
                                    onClick={() => go(() => onOpenLibrary(section))}
                                    data-tv-library-id={String(section.key)}
                                    data-tv-library-title={section.title}
                                    title={label}
                                    aria-label={label}
                                >
                                    <NavIcon><Icon className={NAV_ICON_CLASS} /></NavIcon>
                                    {showLabels ? <span className="player-nav-label min-w-0 flex-1 truncate">{section.title}</span> : null}
                                    {serverOffline && showLabels ? (
                                        <CircleAlert
                                            className="h-4 w-4 shrink-0 text-amber-400"
                                            aria-hidden
                                        />
                                    ) : null}
                                </TvButton>
                            );
                        })}
                        {/* More (library manager): not on phones. */}
                        {libraries.length && desktop && !isPhoneUi() ? (
                            <TvButton
                                type="button"
                                {...tvNavProps(isTvShell, expanded, false)}
                                className={navButtonClass(false, showLabels, isTvShell)}
                                onClick={openLibraryManager}
                                title={t('mediaPlayerPage.manageLibraries')}
                            >
                                <NavIcon><Library className={NAV_ICON_CLASS} /></NavIcon>
                                {showLabels ? <span className="player-nav-label min-w-0 truncate">{t('mediaPlayerPage.manageLibraries')}</span> : null}
                            </TvButton>
                        ) : null}
                        {playlistsEnabled && onOpenPlaylists ? (
                            <TvButton
                                type="button"
                                {...tvNavProps(isTvShell, expanded, page === 'playlists')}
                                className={navButtonClass(page === 'playlists', showLabels, isTvShell)}
                                onClick={() => go(onOpenPlaylists)}
                                title={t('mediaPlayerPage.playlists')}
                            >
                                <NavIcon><ListMusic className={NAV_ICON_CLASS} /></NavIcon>
                                {showLabels ? <span className="player-nav-label min-w-0 truncate">{t('mediaPlayerPage.playlists')}</span> : null}
                            </TvButton>
                        ) : null}
                    </div>
                </div>
            ) : null}

            <div className={`flex shrink-0 flex-col ${
                showLabels ? 'gap-1 border-t border-white/10 pt-3' : 'items-center gap-1 pt-1'
            }`}>
                {compact ? <div className="mb-1 h-px w-5 bg-white/15" /> : null}
                {onOpenWatchTogetherJoin ? (
                    <TvButton
                        type="button"
                        {...tvNavProps(isTvShell, expanded, false)}
                        className={navButtonClass(false, showLabels, isTvShell)}
                        onClick={() => go(onOpenWatchTogetherJoin)}
                        title={t('mediaPlayerPage.watchTogetherJoin')}
                    >
                        <NavIcon><Users className={NAV_ICON_CLASS} /></NavIcon>
                        {showLabels ? <span className="player-nav-label min-w-0 truncate">{t('mediaPlayerPage.watchTogetherJoin')}</span> : null}
                    </TvButton>
                ) : null}
                <TvButton
                    type="button"
                    {...tvNavProps(isTvShell, expanded, page === 'settings')}
                    className={navButtonClass(page === 'settings', showLabels, isTvShell)}
                    onClick={() => go(onOpenSettings)}
                    title={t('mediaPlayerPage.navSettings')}
                >
                    <NavIcon><Settings className={NAV_ICON_CLASS} /></NavIcon>
                    {showLabels ? <span className="player-nav-label min-w-0 truncate">{t('mediaPlayerPage.navSettings')}</span> : null}
                </TvButton>
                {showLabels && !isTvShell && !isPlexClient ? (
                    <TvButton
                        type="button"
                        {...tvNavProps(isTvShell, expanded, false)}
                        className={navButtonClass(false, showLabels, isTvShell)}
                        onClick={() => go(exitToPortal)}
                        title={t('mediaPlayerPage.exitToPortal')}
                    >
                        <NavIcon><LogOut className={NAV_ICON_CLASS} /></NavIcon>
                        <span className="player-nav-label min-w-0 truncate">{t('mediaPlayerPage.exitToPortal')}</span>
                    </TvButton>
                ) : null}
                <TvButton
                    type="button"
                    {...tvNavProps(isTvShell, expanded, false)}
                    className={navButtonClass(false, showLabels, isTvShell)}
                    onClick={() => { void openHomeSwitcher(); }}
                    title={t('mediaPlayerPage.switchUser')}
                >
                    <NavIcon>
                        <NavAvatar
                            key={profile?.thumb || profile?.username || 'avatar'}
                            profile={profile}
                            sizeClass="h-5 w-5"
                        />
                    </NavIcon>
                    {showLabels ? (
                        <>
                            <span className="player-nav-label min-w-0 flex-1 truncate">
                                {t('mediaPlayerPage.switchUser')}
                            </span>
                            <ChevronRight className="h-4 w-4 shrink-0 text-white/40" />
                        </>
                    ) : null}
                </TvButton>
            </div>
        </nav>
        );
    };

    return (
        <>
            {phoneMenu ? <NativePhoneSkeletonBridge /> : null}
            {phoneMenu ? <NativePhoneEmptyBridge /> : null}
            {!isTvShell && page !== 'other' ? (
                <div className="player-phone-topbar" style={phoneMenu && barShown ? { visibility: 'hidden' } : undefined}>
                    <button
                        type="button"
                        className="player-phone-nav-toggle"
                        onClick={() => setMobileOpen(true)}
                        aria-label={t('mediaPlayerPage.expandNav')}
                    >
                        <Menu className="h-4 w-4" />
                    </button>
                </div>
            ) : null}

            {isTvShell && nativeChromeOn ? <NativeChromeBridge /> : null}
            <aside
                className={`player-desktop-nav pointer-events-none z-40 pl-3 ${
                    isTvShell
                        ? 'fixed inset-y-0 left-0 flex items-center'
                        : 'absolute inset-y-0 left-0 hidden items-center md:flex'
                }`}
            >
                <div
                    data-tv-nav-root="1"
                    // TV: closed, the icons sit straight on the page unless Closed side menu is set to
                    // the dark panel; opening the menu always brings the panel. Elsewhere it is always there.
                    className={`pointer-events-auto flex max-h-[calc(100%-3rem)] flex-col rounded-[28px] ${
                        !isTvShell || expanded || closedPanel ? 'bg-[#0b1018]/80 backdrop-blur-2xl' : 'bg-transparent'
                    } ${
                        isTvShell ? 'border-0 shadow-none' : 'border border-white shadow-[0_18px_50px_rgba(0,0,0,0.45)] transition-[width] duration-200'
                    } ${
                        isTvShell ? 'overflow-x-visible overflow-y-auto' : 'overflow-hidden'
                    } ${
                        expanded && !iconsOnly ? 'w-[16.25rem]' : 'w-[4.25rem]'
                    }`}
                >
                    {renderNav(expanded && !iconsOnly, true, expanded)}
                </div>
            </aside>

            {mobileOpen ? (
                <div className="player-mobile-nav-sheet fixed inset-0 z-[80]" style={phoneMenu ? { visibility: 'hidden' } : undefined}>
                    <button
                        type="button"
                        className="absolute inset-0 bg-black/60"
                        aria-label={t('mediaPlayerPage.closeNav')}
                        onClick={closeMobile}
                    />
                    <aside className="player-phone-nav-panel relative mx-3 mb-3 mt-[max(0.75rem,env(safe-area-inset-top,0px))] flex max-h-[calc(100%-1.5rem-env(safe-area-inset-top,0px))] w-[min(20rem,86vw)] flex-col overflow-hidden rounded-[28px] border border-white/10 bg-[#0b1018]/95 shadow-[0_18px_50px_rgba(0,0,0,0.45)]">
                        <button
                            type="button"
                            onClick={closeMobile}
                            className="absolute right-2 top-3 z-10 rounded-lg p-2 text-white/60 hover:bg-white/10 hover:text-white"
                            aria-label={t('mediaPlayerPage.closeNav')}
                        >
                            <X className="h-4 w-4" />
                        </button>
                        {renderNav(true)}
                    </aside>
                </div>
            ) : null}

            <PlayerLibraryManager
                open={manageLibrariesOpen}
                libraries={libraries}
                order={libraryOrder}
                picks={libraryPicks}
                navWidthRem={expanded && !iconsOnly ? 16.25 : 4.25}
                offlineServerIds={offlineServerIds}
                onOpenLibrary={(section) => {
                    setManageLibrariesOpen(false);
                    go(() => onOpenLibrary(section));
                }}
                onClose={closeLibraryManager}
            />

            <PlexHomeSwitchModal
                open={homeSwitchOpen && !nativeSwitch}
                users={homeSwitchUsers}
                currentUserId={homeSwitchCurrentId}
                rememberUserId={homeSwitchRememberUserId}
                showRemember={!isTvShell}
                rememberDefault={!!homeSwitchRememberUserId}
                busy={homeSwitchBusy}
                error={homeSwitchError}
                onSelect={handleHomeSwitch}
                onLogOut={isPlexClient ? () => { setHomeSwitchOpen(false); void logoutMediaPlayer(); } : undefined}
                onClose={() => {
                    if (homeSwitchBusy) return;
                    setHomeSwitchOpen(false);
                    if (isTvShell) window.requestAnimationFrame(() => focusTvContent());
                }}
            />
        </>
    );
});
