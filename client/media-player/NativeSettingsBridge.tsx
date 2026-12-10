import React, { useEffect } from 'react';
import {
    nativeDetailRailFocus,
    nativeDetailRailSuppressed,
    nativeHomeReleaseFocus,
    nativeSettingsHide,
    nativeSettingsRect,
    nativeSettingsSet,
    onNativeHomeEvent,
} from '../plex-client/nativeHome';
import { mirrorNativeCardFocus } from '../plex-client/useTvRemote';
import { loadKotlinSettingsPress, loadKotlinSettingsRows, loadKotlinSettingsSave, loadKotlinAccountPress, nativeScreenOn, nativeTextPrompt } from '../plex-client/nativePlexClient';
import { readPerfFlags } from './PlayerPerfOverlay';
import { nativeRectVh, nativeRectVw } from '../shared/ui';

/**
 * Android TV Settings: the header, tabs, rows and Save / Discard are drawn by NativeSettingsView. The web page stays
 * mounted (invisible) and stays the source of truth: it is scraped into a typed payload, and every action runs by
 * clicking the matching web element. Renders nothing.
 */

const ROOT = '[data-tv-settings="1"]';
const PREFIX = 'settings~';
const OVERLAY = '[data-tv-item-menu="1"], [data-tv-select-menu="1"], [data-tv-resume-dialog="1"], [data-tv-season-watch-dialog="1"], [data-tv-still-watching-dialog="1"], [data-tv-whats-new="1"], [data-tv-home-switch="1"], [data-tv-library-manager="1"], [data-tv-version-dialog="1"], [data-tv-track-dialog="1"], [data-tv-settings-dialog="1"], [data-native-player-open="1"], [role="dialog"]';

type Kind = 'toggle' | 'choice' | 'heart' | 'input' | 'btn' | 'reorder' | 'tab' | 'save';

const clean = (value: string | null | undefined) => String(value || '').replace(/\s+/g, ' ').trim();
const shown = (el: Element) => getComputedStyle(el).display !== 'none';
const isOff = (el: Element) => el.hasAttribute('disabled') || el.getAttribute('aria-disabled') === 'true';

export const NativeSettingsBridge: React.FC = () => {
    useEffect(() => {
        const root = document.documentElement;
        let frame = 0;
        let lastSet = '';
        let lastRect = '';
        let sentOnce = false;
        let handoffUntil = 0;
        let mirroring = '';
        let mirroringAt = 0;
        let bounceTimer = 0;
        let reTimer = 0;
        let refs = new Map<string, HTMLElement>();
        let kinds = new Map<string, Kind>();
        let keyOf = new Map<HTMLElement, string>();

        const pageEl = () => document.querySelector<HTMLElement>(ROOT);
        const navOpen = () => root.getAttribute('data-tv-nav-open') === '1';
        const blocked = () => !!document.querySelector(OVERLAY) || navOpen();

        const scan = () => {
            const page = pageEl();
            if (!page) return null;
            const nextRefs = new Map<string, HTMLElement>();
            const nextKinds = new Map<string, Kind>();
            const nextKeyOf = new Map<HTMLElement, string>();
            const rows: Array<Record<string, unknown>> = [];
            const seen = new Map<string, number>();
            const selectedTab = page.querySelector<HTMLElement>('[data-tv-settings-tabs="1"] [aria-current="page"]');
            const tabId = (selectedTab?.getAttribute('data-tv-key') || 'tab').replace('settings-tab-', '');
            const mk = (kind: string, title: string) => {
                const base = `${tabId}|${kind}|${title}`;
                const n = (seen.get(base) || 0) + 1;
                seen.set(base, n);
                return n > 1 ? `${base}#${n}` : base;
            };
            const reg = (key: string, el: HTMLElement, kind: Kind) => {
                nextRefs.set(key, el);
                nextKinds.set(key, kind);
                nextKeyOf.set(el, key);
            };
            const titleDesc = (el: HTMLElement) => {
                const box = el.querySelector<HTMLElement>(':scope > span.min-w-0') || el.querySelector<HTMLElement>('span.min-w-0');
                const spans = box ? Array.from(box.children) as HTMLElement[] : [];
                return { t: clean(spans[0]?.textContent), d: clean(spans[1]?.textContent) };
            };

            const emitItem = (el: HTMLElement) => {
                if (el instanceof HTMLInputElement) {
                    const label = clean(el.closest('label')?.querySelector('span')?.textContent);
                    const key = mk('input', label);
                    reg(key, el, 'input');
                    rows.push({ k: 'input', t: label, v: el.value, d: el.placeholder || '', keys: [key], labels: [label], dis: [false] });
                    return;
                }
                if (el.querySelector('.smp-switch')) {
                    const { t, d } = titleDesc(el);
                    const key = mk('toggle', t);
                    reg(key, el, 'toggle');
                    rows.push({ k: 'toggle', t, d, on: el.querySelector('.smp-switch')?.getAttribute('data-on') === '1', keys: [key], labels: [t], dis: [false] });
                    return;
                }
                if (el.querySelector('.smp-settings-chip')) {
                    const { t, d } = titleDesc(el);
                    const key = mk('choice', t);
                    reg(key, el, 'choice');
                    rows.push({ k: 'choice', t, d, v: clean(el.querySelector('.smp-settings-chip')?.textContent), keys: [key], labels: [t], dis: [false] });
                    return;
                }
                if (el.hasAttribute('aria-pressed')) {
                    const { t, d } = titleDesc(el);
                    const key = mk('heart', t);
                    reg(key, el, 'heart');
                    rows.push({ k: 'heart', t, d, on: el.getAttribute('aria-pressed') === 'true', keys: [key], labels: [t], dis: [false] });
                    return;
                }
                const t = clean(el.textContent) || clean(el.getAttribute('aria-label'));
                const key = mk('btn', t);
                reg(key, el, 'btn');
                rows.push({ k: 'btn', t, style: /text-plex/.test(el.className) ? 'accent' : '', keys: [key], labels: [t], dis: [isOff(el)] });
            };

            const walk = (node: Element) => {
                if (!shown(node)) return;
                const el = node as HTMLElement;
                if (el.hasAttribute('data-ns-reorder')) {
                    const label = clean(el.querySelector('p')?.textContent);
                    const n = Number.parseInt(clean(el.querySelector('span')?.textContent), 10) || 0;
                    const up = el.querySelector<HTMLElement>('[data-ns-up]');
                    const down = el.querySelector<HTMLElement>('[data-ns-down]');
                    if (!up || !down) return;
                    const base = mk('reorder', label);
                    reg(`${base}~up`, up, 'reorder');
                    reg(`${base}~down`, down, 'reorder');
                    rows.push({ k: 'reorder', t: label, n, keys: [`${base}~up`, `${base}~down`], labels: ['up', 'down'], dis: [isOff(up), isOff(down)] });
                    return;
                }
                if (el.matches('[data-tv-item="1"]')) {
                    emitItem(el);
                    return;
                }
                const tag = el.tagName;
                if (tag === 'H2' || tag === 'H3') {
                    const t = clean(el.textContent);
                    if (t) rows.push({ k: 'h', t });
                    return;
                }
                if (tag === 'P') {
                    const t = clean(el.textContent);
                    if (t) rows.push({ k: 'p', t, err: el.classList.contains('text-red-400') });
                    return;
                }
                Array.from(el.children).forEach(walk);
            };

            let headerSeen = 0;
            Array.from(page.children).forEach((child) => {
                const el = child as HTMLElement;
                if (!shown(el) || el.hasAttribute('data-tv-page-top')) return;
                if (el.matches('[data-tv-settings-tabs="1"]')) {
                    const tabs = Array.from(el.querySelectorAll<HTMLElement>('[data-tv-item="1"]'));
                    const keys: string[] = [];
                    const labels: string[] = [];
                    let sel = 0;
                    tabs.forEach((tab, i) => {
                        const id = (tab.getAttribute('data-tv-key') || `t${i}`).replace('settings-tab-', '');
                        const key = `tab:${id}`;
                        reg(key, tab, 'tab');
                        keys.push(key);
                        labels.push(clean(tab.textContent));
                        if (tab.getAttribute('aria-current') === 'page') sel = i;
                    });
                    rows.push({ k: 'tabs', keys, labels, sel, dis: keys.map(() => false) });
                    return;
                }
                if (el.matches('[data-tv-settings-panel="1"]')) {
                    Array.from(el.children).forEach(walk);
                    return;
                }
                if (el.matches('[data-tv-settings-actions="1"]')) {
                    const status = el.querySelector<HTMLElement>(':scope > p');
                    if (status && clean(status.textContent)) {
                        rows.push({ k: 'status', t: clean(status.textContent), err: status.classList.contains('text-red-400') });
                    }
                    const save = el.querySelector<HTMLElement>('[data-tv-settings-save="1"]');
                    const all = Array.from(el.querySelectorAll<HTMLElement>('[data-tv-item="1"]'));
                    const discard = all.find((b) => b !== save);
                    if (save && discard) {
                        reg('save', save, 'save');
                        reg('discard', discard, 'save');
                        rows.push({ k: 'save', keys: ['save', 'discard'], labels: [clean(save.textContent), clean(discard.textContent)], dis: [isOff(save), isOff(discard)] });
                    }
                    return;
                }
                if (el.tagName === 'P') {
                    const t = clean(el.textContent);
                    if (t) rows.push({ k: 'ver', t });
                    return;
                }
                // The header block: eyebrow, title, hint.
                if (headerSeen === 0) {
                    headerSeen += 1;
                    const ps = Array.from(el.querySelectorAll('p')).map((p) => clean(p.textContent)).filter(Boolean);
                    const h1 = clean(el.querySelector('h1')?.textContent);
                    if (ps[0]) rows.push({ k: 'eyebrow', t: ps[0] });
                    if (h1) rows.push({ k: 'title', t: h1 });
                    if (ps[1]) rows.push({ k: 'hint', t: ps[1] });
                    return;
                }
                walk(el);
            });

            refs = nextRefs;
            kinds = nextKinds;
            keyOf = nextKeyOf;
            const active = document.activeElement as HTMLElement | null;
            const editing = active instanceof HTMLInputElement ? (nextKeyOf.get(active) || '') : '';
            const accent = getComputedStyle(root).getPropertyValue('--color-plex').trim() || '247 198 0';
            return { accent, editing, rows };
        };


        // Shadow check (W1): Kotlin builds the same tab's rows from the page's draft; any difference from the scan is logged, nothing is drawn from it.
        let shadowSig = '';
        const COVERED = new Set(['home', 'layout', 'playback', 'audio', 'titles', 'display', 'screensaver', 'account']);
        const shadowCheck = (rows: Array<Record<string, unknown>>) => {
            const info = (window as unknown as { __SMP_SETTINGS_SHADOW?: { settings: unknown; locale: string; cwSeasonPoster: boolean; libraries: unknown; account?: unknown } }).__SMP_SETTINGS_SHADOW;
            const tabsRow = rows.find((row) => row.k === 'tabs') as { keys?: string[]; sel?: number } | undefined;
            const tab = String(tabsRow?.keys?.[tabsRow.sel ?? 0] || '').replace('tab:', '');
            if (!info || !COVERED.has(tab)) return;
            const start = tab === 'account' ? rows.findIndex((row) => row.k === 'tabs') + 1 : rows.findIndex((row) => row.k === 'h');
            let end = rows.findIndex((row, i) => i > start && (row.k === 'status' || row.k === 'save' || row.k === 'ver'));
            if (end < 0) end = rows.length;
            const scanned = rows.slice(start, end);
            const sig = JSON.stringify([tab, info.settings, info.libraries, info.cwSeasonPoster, info.account, scanned]);
            if (sig === shadowSig) return;
            shadowSig = sig;
            void loadKotlinSettingsRows({ tab, settings: info.settings, libraries: info.libraries, cwSeasonPoster: info.cwSeasonPoster, perf: readPerfFlags(), locale: info.locale, account: info.account }).then((mine) => {
                if (!mine) return;
                let at = -1;
                const n = Math.max(mine.length, scanned.length);
                for (let i = 0; i < n; i += 1) {
                    if (JSON.stringify(mine[i]) !== JSON.stringify(scanned[i])) { at = i; break; }
                }
                const out = at < 0
                    ? `same tab=${tab} rows=${scanned.length}`
                    : `DIFF tab=${tab} row=${at} native=${JSON.stringify(mine[at])} page=${JSON.stringify(scanned[at])} counts=${mine.length}/${scanned.length}`;
                (window as unknown as { __settingsShadow?: string }).__settingsShadow = out;
                console.info('SettingsShadow', out);
            });
        };

        // Press shadow (W3): for a press that completes on its own (toggle, heart, arrows, reset), Kotlin computes the changed draft from the draft before the press; after the page has applied the press its draft is compared. Logged only.
        const pressShadow = (key: string) => {
            type Info = { settings: Record<string, unknown>; locale: string; cwSeasonPoster: boolean; libraries: unknown };
            const read = () => (window as unknown as { __SMP_SETTINGS_SHADOW?: Info }).__SMP_SETTINGS_SHADOW;
            const before = read();
            const tab = key.split('|')[0];
            if (!before || !COVERED.has(tab)) return;
            const snap = JSON.parse(JSON.stringify(before)) as Info;
            void loadKotlinSettingsPress({ tab, rowKey: key, settings: snap.settings, libraries: snap.libraries, cwSeasonPoster: snap.cwSeasonPoster, perf: readPerfFlags(), locale: snap.locale }).then((patch) => {
                if (!patch) return;
                window.setTimeout(() => {
                    const after = read();
                    if (!after) return;
                    const canon = (value: unknown): string => JSON.stringify(value, (_k, v) => (v && typeof v === 'object' && !Array.isArray(v)
                        ? Object.fromEntries(Object.entries(v as Record<string, unknown>).sort(([a], [b]) => (a < b ? -1 : 1))) : v));
                    const mine = patch.settings as Record<string, unknown>;
                    const theirs = after.settings;
                    const fields = Array.from(new Set([...Object.keys(mine), ...Object.keys(theirs)])).filter((f) => canon(mine[f]) !== canon(theirs[f]));
                    const out = !fields.length && patch.cwSeasonPoster === after.cwSeasonPoster
                        ? `same key=${key}`
                        : `DIFF key=${key} fields=${fields.map((f) => `${f}: native=${canon(mine[f])} page=${canon(theirs[f])}`).join('; ')} cw=${patch.cwSeasonPoster}/${after.cwSeasonPoster}`;
                    (window as unknown as { __pressShadow?: string }).__pressShadow = out;
                    console.info('SettingsPressShadow', out);
                }, 450);
            });
        };

        // Save shadow: Kotlin works out what Save writes from the page's draft; 1.5 s after the page's own Save the stores are compared (console `SettingsSaveShadow`, `window.__saveShadow`).
        const saveShadow = () => {
            type Info = { settings: Record<string, unknown>; save?: { hero: Record<string, unknown>; portal: string; portalSaved: string; relay: string; relaySaved: string } };
            const info = (window as unknown as { __SMP_SETTINGS_SHADOW?: Info }).__SMP_SETTINGS_SHADOW;
            if (!info?.save) return;
            const KEYS = ['portal-media-player-settings', 'plexClient.directSettings', 'plexClient.homeHeroConfig', 'plexClient.portalBaseUrl', 'plexClient.wtRelayUrl'];
            const get = (k: string) => { try { return localStorage.getItem(k); } catch { return null; } };
            const beforeStore = Object.fromEntries(KEYS.map((k) => [k, get(k)]));
            const state = JSON.parse(JSON.stringify({ draft: info.settings, saved: JSON.parse(beforeStore['portal-media-player-settings'] || '{}'), direct: beforeStore['plexClient.directSettings'] || '', ...info.save }));
            void loadKotlinSettingsSave(state).then((mine) => {
                if (!mine) return;
                window.setTimeout(() => {
                    const canon = (raw: string | null | undefined) => { if (raw == null) return 'null'; try { const v = JSON.parse(raw); return JSON.stringify(v, (_k, x) => (x && typeof x === 'object' && !Array.isArray(x) ? Object.fromEntries(Object.entries(x as Record<string, unknown>).sort(([a], [b]) => (a < b ? -1 : 1))) : x)); } catch { return String(raw); } };
                    const diffs: string[] = [];
                    if (!mine.ok) {
                        const err = mine.field === 'portal' ? 'portal' : 'relay';
                        const unchanged = KEYS.every((k) => get(k) === beforeStore[k]);
                        if (!unchanged) diffs.push(`kotlin refused (${err}: ${mine.error}) but the page wrote`);
                    } else {
                        KEYS.forEach((k) => {
                            const want = k in mine.writes ? mine.writes[k] : beforeStore[k];
                            // Only keys Kotlin writes or the page changed matter; the page's direct store is overlaid, so compare Kotlin's keys inside it.
                            if (canon(want) !== canon(get(k))) diffs.push(`${k}: native=${canon(want).slice(0, 120)} page=${canon(get(k)).slice(0, 120)}`);
                        });
                    }
                    const out = diffs.length ? `DIFF ${diffs.join('; ')}` : 'same';
                    (window as unknown as { __saveShadow?: string }).__saveShadow = out;
                    console.info('SettingsSaveShadow', out);
                }, 1500);
            });
        };

        // Account shadow: Kotlin says what an Account row press does; 700 ms after the page ran it the outcome is compared (console `SettingsAccountShadow`, `window.__accountShadow`).
        const accountShadow = (key: string) => {
            type Acc = { autoSignIn: boolean; servers: Array<{ id: string; enabled: boolean }>; portalUrl: string };
            type Info = { locale: string; account?: Acc };
            const read = () => (window as unknown as { __SMP_SETTINGS_SHADOW?: Info }).__SMP_SETTINGS_SHADOW;
            const before = read();
            if (!before?.account || key.split('|')[0] !== 'account') return;
            const account = JSON.parse(JSON.stringify(before.account)) as Acc;
            const path = window.location.pathname;
            void loadKotlinAccountPress({ rowKey: key, account, locale: before.locale }).then((effect) => {
                if (!effect) return;
                window.setTimeout(() => {
                    const after = read()?.account;
                    if (!after) return;
                    const enabled = (a: Acc) => a.servers.filter((s) => s.enabled).map((s) => s.id).join(',');
                    const diffs: string[] = [];
                    if (effect.autoSignIn !== undefined && after.autoSignIn !== effect.autoSignIn) diffs.push(`autoSignIn native=${effect.autoSignIn} page=${after.autoSignIn}`);
                    if (effect.serverIds && effect.serverIds.join(',') !== enabled(after)) diffs.push(`servers native=${effect.serverIds.join(',')} page=${enabled(after)}`);
                    if (!effect.serverIds && effect.autoSignIn === undefined && !effect.clearPortal && !effect.navigate && enabled(after) !== enabled(account)) diffs.push('native left servers alone but the page changed them');
                    if (effect.clearPortal && after.portalUrl !== '') diffs.push(`portal draft native='' page=${after.portalUrl}`);
                    if (effect.navigate && window.location.pathname !== effect.navigate) diffs.push(`navigate native=${effect.navigate} page=${window.location.pathname} (was ${path})`);
                    const out = diffs.length ? `DIFF key=${key} ${diffs.join('; ')}` : `same key=${key}`;
                    (window as unknown as { __accountShadow?: string }).__accountShadow = out;
                    console.info('SettingsAccountShadow', out);
                }, 700);
            });
        };

        // Kotlin runs the presses (smpNativeScreens=settingsPress): a toggle, heart, arrow, reset or picked option is worked out by SettingsSchema.press and handed to the page as its new draft. Rows Kotlin has no action for (and the perf meter rows) fall back to the web click.
        type Applied = { settings: Record<string, unknown>; cwSeasonPoster: boolean; immediate: boolean; sound?: string; perf?: boolean };
        const kotlinPress = async (key: string, pick?: { index?: number; value?: string }): Promise<boolean> => {
            const info = (window as unknown as { __SMP_SETTINGS_SHADOW?: { settings: Record<string, unknown>; locale: string; cwSeasonPoster: boolean; libraries: unknown } }).__SMP_SETTINGS_SHADOW;
            const apply = (window as unknown as { __SMP_SETTINGS_APPLY?: (patch: Applied) => void }).__SMP_SETTINGS_APPLY;
            const tab = key.split('|')[0];
            // Account rows write at once (device stores, server list) and are not draft presses: the page runs them, Kotlin only shadows them.
            if (!info || !apply || !COVERED.has(tab) || tab === 'account') return false;
            const patch = await loadKotlinSettingsPress({ tab, rowKey: key, index: pick?.index, value: pick?.value, settings: info.settings, libraries: info.libraries, cwSeasonPoster: info.cwSeasonPoster, perf: readPerfFlags(), locale: info.locale });
            if (!patch || patch.perf) return false;
            apply(patch);
            (window as unknown as { __kotlinPresses?: string[] }).__kotlinPresses = [...((window as unknown as { __kotlinPresses?: string[] }).__kotlinPresses || []), pick ? `${key}#${pick.index}` : key];
            return true;
        };
        (window as unknown as { __smpKotlinPress?: unknown }).__smpKotlinPress = kotlinPress; // debug: drive a press without the remote
        // A picker the person opened from a choice row: its options are the page's, the pick is Kotlin's.
        let pickKey = '';
        let pickBypass = false;
        const onPickerClick = (event: MouseEvent) => {
            if (!pickKey || pickBypass) return;
            const item = (event.target as Element | null)?.closest?.('[data-tv-settings-choice="1"] [role="menuitem"]') as HTMLElement | null;
            if (!item) return;
            event.preventDefault();
            event.stopPropagation();
            const key = pickKey;
            pickKey = '';
            const items = Array.from(item.closest('[data-tv-settings-choice="1"]')?.querySelectorAll('[role="menuitem"]') || []);
            void kotlinPress(key, { index: items.indexOf(item) }).then((done) => {
                if (done) {
                    window.dispatchEvent(new Event('smp-tv-overlay-close'));
                    return;
                }
                pickBypass = true;
                item.click();
                pickBypass = false;
            });
        };
        document.addEventListener('click', onPickerClick, true);

        const syncRect = () => {
            const page = pageEl();
            if (!page || !sentOnce) return;
            const r = page.getBoundingClientRect();
            if (r.width < 2) return;
            const sig = `${r.left}|${r.width}|${nativeRectVw()}`;
            if (sig === lastRect) return;
            lastRect = sig;
            nativeSettingsRect(r.left, 0, r.width, nativeRectVh(), nativeRectVw());
        };

        const tick = () => {
            frame = 0;
            const data = scan();
            if (!data || !data.rows.length) return;
            const payload = JSON.stringify(data);
            if (payload !== lastSet) {
                lastSet = payload;
                nativeSettingsSet(payload);
            }
            shadowCheck(data.rows);
            if (!sentOnce) {
                sentOnce = true;
                root.dataset.nativeSettings = '1';
                lastRect = '';
                const active = document.activeElement as HTMLElement | null;
                const key = active ? keyOf.get(active) : '';
                if (key && !blocked()) giveToNative(key);
            }
            syncRect();
        };
        function queue() {
            if (!frame) frame = window.requestAnimationFrame(tick);
        }

        function giveToNative(key: string, tries = 12) {
            if (!key) return;
            void nativeDetailRailFocus(`${PREFIX}${key}`).then((found) => {
                if (found || tries <= 1) return;
                window.setTimeout(() => {
                    const active = document.activeElement as HTMLElement | null;
                    if (!active || keyOf.get(active) !== key) return;
                    giveToNative(key, tries - 1);
                }, 120);
            });
        }

        const regive = (delay: number) => {
            window.clearTimeout(reTimer);
            reTimer = window.setTimeout(() => {
                if (blocked()) return;
                const active = document.activeElement as HTMLElement | null;
                const key = active ? keyOf.get(active) : '';
                if (key) giveToNative(key);
            }, delay);
        };

        window.addEventListener('resize', queue);
        const observer = new MutationObserver(queue);
        const page = pageEl();
        if (page) {
            observer.observe(page, {
                childList: true,
                subtree: true,
                characterData: true,
                attributes: true,
                attributeFilter: ['class', 'aria-pressed', 'aria-current', 'aria-selected', 'aria-disabled', 'disabled', 'data-on'],
            });
            page.addEventListener('input', queue, true);
            page.addEventListener('change', queue, true);
        }
        const settle = [0, 150, 500, 1200, 2500].map((ms) => window.setTimeout(queue, ms));

        let suppressed = false;
        let overlayOpen = false;
        const syncSuppressed = () => {
            // Menus draw over the screen (it stays visible behind them); only the video player hides it.
            const on = root.getAttribute('data-native-player-open') === '1';
            const open = !!document.querySelector(OVERLAY);
            if (on !== suppressed) {
                suppressed = on;
                nativeDetailRailSuppressed(on);
            }
            if (open !== overlayOpen) {
                overlayOpen = open;
                if (!open) regive(140);
            }
        };
        const overlayObserver = new MutationObserver(syncSuppressed);
        overlayObserver.observe(document.body, { childList: true, subtree: true });
        let burstUntil = 0;
        const burst = () => {
            queue();
            syncRect();
            if (performance.now() < burstUntil) window.requestAnimationFrame(burst);
        };
        const navObserver = new MutationObserver(() => {
            burstUntil = performance.now() + 700;
            burst();
            if (!navOpen()) regive(140);
        });
        navObserver.observe(root, { attributes: true, attributeFilter: ['data-tv-nav-open'] });
        const playerObserver = new MutationObserver(syncSuppressed);
        playerObserver.observe(root, { attributes: true, attributeFilter: ['data-native-player-open'] });
        syncSuppressed();

        const mine = (data: { key?: string }) => {
            const key = String(data.key || '');
            return key.startsWith(PREFIX) ? key.slice(PREFIX.length) : '';
        };
        const offFocus = onNativeHomeEvent('railFocus', (data) => {
            const key = mine(data);
            const el = key ? refs.get(key) : null;
            if (!el) return;
            mirroring = key;
            mirroringAt = Date.now();
            mirrorNativeCardFocus(el);
            // A tab opens its section as soon as the remote is on it.
            if (kinds.get(key) === 'tab' && el.getAttribute('aria-current') !== 'page') el.click();
        });
        const offOpen = onNativeHomeEvent('railOpen', (data) => {
            const key = mine(data);
            let el = key ? refs.get(key) : null;
            // The page may have drawn this row again since the last scan (the Clear button appears once a portal address is typed): look it up afresh.
            if (key && el && !el.isConnected) { scan(); el = refs.get(key) || null; }
            if (!el) return;
            const kind = kinds.get(key);
            if (kind === 'input') {
                // Typed natively (smpNativeScreens=settingsInput): Android's text box and keyboard, then the text goes into the page's draft.
                if (nativeScreenOn('settingsInput') && el instanceof HTMLInputElement) {
                    const input = el;
                    const label = clean(input.closest('label')?.querySelector('span')?.textContent);
                    void nativeTextPrompt({ title: label, value: input.value, hint: input.placeholder || '' }).then(async (text) => {
                        if (text === null) { giveToNative(key); return; }
                        // The weather city is a player setting Kotlin owns the rule for (80 characters); the addresses are the page's own drafts.
                        const done = key.startsWith('screensaver|') ? await kotlinPress(key, { value: text }) : false;
                        if (!done) {
                            const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')?.set;
                            setter?.call(input, text);
                            input.dispatchEvent(new Event('input', { bubbles: true }));
                        }
                        (window as unknown as { __typedInputs?: string[] }).__typedInputs = [...((window as unknown as { __typedInputs?: string[] }).__typedInputs || []), `${key}=${text}`];
                        giveToNative(key);
                    });
                    return;
                }
                void nativeHomeReleaseFocus().then(() => {
                    el.focus();
                });
                return;
            }
            accountShadow(key);
            const webPress = () => {
                if (kind === 'btn') pressShadow(key);
                pickKey = kind === 'choice' && nativeScreenOn('settingsPress') ? key : '';
                // A plain button (Clear, Reset, Join) is pressed with native keeping the remote, like a toggle: handing the remote to the page makes it focus
                // its first tab, and a focused tab selects itself, so the row being pressed was gone (the Home tab showing) before the click landed.
                // A choice row opens the page's picker and does need the remote there.
                const press = async () => {
                    let live: HTMLElement | null = el;
                    for (let n = 0; n < 5 && (!live || !live.isConnected); n += 1) {
                        await new Promise((resolve) => window.setTimeout(resolve, 40));
                        scan();
                        live = refs.get(key) || null;
                    }
                    live?.click();
                    // A button that stays on this page (reset, clear): native takes the remote back.
                    window.clearTimeout(reTimer);
                    reTimer = window.setTimeout(() => {
                        if (blocked() || !pageEl()) return;
                        giveToNative(key);
                    }, 380);
                };
                if (kind === 'btn') void press();
                else void nativeHomeReleaseFocus().then(press);
            };
            if (kind === 'choice' || kind === 'btn') {
                if (kind === 'btn' && nativeScreenOn('settingsPress')) void kotlinPress(key).then((done) => { if (!done) webPress(); });
                else webPress();
                return;
            }
            if (key === 'save' && !nativeScreenOn('settingsSave')) saveShadow();
            // Toggles, hearts, reorder arrows, Save / Discard: native keeps the remote.
            if (kind === 'toggle' || kind === 'heart' || kind === 'reorder') {
                if (nativeScreenOn('settingsPress')) {
                    void kotlinPress(key).then((done) => { if (!done) el.click(); });
                    return;
                }
                pressShadow(key);
            }
            el.click();
        });
        const offActivity = onNativeHomeEvent('railActivity', () => {
            if (!sentOnce) return;
            window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Unidentified', keyCode: 0, cancelable: true }));
        });
        const offHandoff = onNativeHomeEvent('railHandoff', (data) => {
            const key = mine(data);
            const dir = String(data.rowId || '');
            const el = key ? refs.get(key) : null;
            if (!el) return;
            handoffUntil = Date.now() + 900;
            if (!mirrorNativeCardFocus(el)) return;
            const codes: Record<string, [string, number]> = { up: ['ArrowUp', 38], down: ['ArrowDown', 40], left: ['ArrowLeft', 37], right: ['ArrowRight', 39] };
            const code = codes[dir];
            if (!code) return;
            window.setTimeout(() => {
                if (!el.isConnected) return;
                if (document.activeElement !== el) mirrorNativeCardFocus(el);
                const init = { key: code[0], code: code[0], keyCode: code[1], which: code[1], bubbles: true, cancelable: true };
                (document.activeElement || document.body).dispatchEvent(new KeyboardEvent('keydown', init));
                window.setTimeout(() => (document.activeElement || document.body).dispatchEvent(new KeyboardEvent('keyup', init)), 40);
                window.clearTimeout(bounceTimer);
                bounceTimer = window.setTimeout(() => {
                    if (blocked()) return;
                    const active = document.activeElement as HTMLElement | null;
                    const k2 = active ? keyOf.get(active) : '';
                    if (k2) giveToNative(k2);
                }, 450);
            }, 80);
        });
        // The web input lost focus (Done on the keyboard, Back): native takes the remote again.
        const onFocusOut = (event: FocusEvent) => {
            const target = event.target as HTMLElement | null;
            if (!(target instanceof HTMLInputElement)) return;
            queue();
            window.setTimeout(() => {
                if (document.activeElement instanceof HTMLInputElement) return;
                const key = keyOf.get(target);
                if (key && !blocked()) giveToNative(key);
            }, 120);
        };
        const onFocusIn = (event: FocusEvent) => {
            if (!sentOnce || Date.now() < handoffUntil) return;
            const target = event.target as HTMLElement | null;
            // Typing in a web input: native shows the text, the web keeps the keys.
            if (!target || target instanceof HTMLInputElement) return;
            const key = keyOf.get(target);
            if (!key || blocked()) return;
            if (key === mirroring && Date.now() - mirroringAt < 400) return;
            giveToNative(key);
        };
        // Typing in a web input: Enter / Up / Down / Back finish it and hand the remote back to the native row.
        const onInputKey = (event: KeyboardEvent) => {
            const target = event.target as HTMLElement | null;
            if (!(target instanceof HTMLInputElement) || !sentOnce) return;
            if (!['Enter', 'ArrowUp', 'ArrowDown', 'Escape', 'GoBack'].includes(event.key)) return;
            event.preventDefault();
            event.stopPropagation();
            const key = keyOf.get(target);
            target.blur();
            if (key) giveToNative(key);
        };
        document.addEventListener('keydown', onInputKey, true);
        document.addEventListener('focusin', onFocusIn, true);
        document.addEventListener('focusout', onFocusOut, true);

        queue();

        return () => {
            delete root.dataset.nativeSettings;
            document.removeEventListener('click', onPickerClick, true);
            document.removeEventListener('focusin', onFocusIn, true);
            document.removeEventListener('keydown', onInputKey, true);
            document.removeEventListener('focusout', onFocusOut, true);
            window.clearTimeout(bounceTimer);
            window.clearTimeout(reTimer);
            if (frame) window.cancelAnimationFrame(frame);
            settle.forEach((id) => window.clearTimeout(id));
            window.removeEventListener('resize', queue);
            page?.removeEventListener('input', queue, true);
            page?.removeEventListener('change', queue, true);
            observer.disconnect();
            overlayObserver.disconnect();
            navObserver.disconnect();
            playerObserver.disconnect();
            offFocus();
            offOpen();
            offActivity();
            offHandoff();
            nativeSettingsHide();
        };
    }, []);

    return null;
};
