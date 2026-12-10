import { useEffect, useRef } from 'react';
import { nativePhoneSettingsHide, nativePhoneSettingsShow, onNativePhoneSettingsAction } from '../plex-client/nativePhoneSettings';

/** Anything the web page opens on top (option menus, pickers, dialogs): the native screen steps aside so it shows. */
const OVERLAY = '[data-tv-item-menu="1"], [data-tv-select-menu="1"], [data-tv-resume-dialog="1"], [data-tv-version-dialog="1"], [data-tv-track-dialog="1"], [data-tv-settings-dialog="1"], [data-native-player-open="1"], [role="dialog"], .player-phone-sheet, [data-player-mobile-context], .fixed.inset-0[class*="z-["]';

const ROOT = '[data-tv-settings="1"]';

const clean = (value: string | null | undefined) => String(value || '').replace(/\s+/g, ' ').trim();
const shown = (el: Element) => getComputedStyle(el).display !== 'none';
const px = (value: string) => Number.parseFloat(value) || 0;

type Kind = 'toggle' | 'choice' | 'heart' | 'btn' | 'tab' | 'save' | 'input';

/**
 * Phone Settings drawn natively (NativePhoneSettingsPlugin). The web page stays the source of truth: it is scanned into
 * typed rows (header, tabs, section headings, toggles, option rows, buttons, Save / Discard) and every native tap runs
 * by clicking the matching web element. Rows the native screen cannot draw yet (text boxes, reorder lists) are skipped
 * and listed as `unsupported`, so the screen falls back to the web page for that tab.
 */
export const useNativePhoneSettings = (enabled: boolean): void => {
    const lastRef = useRef('');
    const shownRef = useRef(false);
    const refsRef = useRef(new Map<string, HTMLElement>());

    useEffect(() => {
        if (!enabled) return undefined;
        let timer = 0;
        let cancelled = false;

        const scan = (): { top: number; payload: Record<string, unknown> } | null => {
            const page = document.querySelector<HTMLElement>(ROOT);
            if (!page) return null;
            const cs = (el: Element) => getComputedStyle(el);
            const refs = new Map<string, HTMLElement>();
            const seen = new Map<string, number>();
            const rows: Array<Record<string, unknown>> = [];
            let unsupported = 0;
            const tabEl = page.querySelector<HTMLElement>('[role="tablist"] [aria-current="page"]');
            const tabId = clean(tabEl?.textContent) || 'tab';
            const mk = (kind: string, title: string) => {
                const base = `${tabId}|${kind}|${title}`;
                const n = (seen.get(base) || 0) + 1;
                seen.set(base, n);
                return n > 1 ? `${base}#${n}` : base;
            };
            const reg = (key: string, el: HTMLElement, _kind: Kind) => {
                refs.set(key, el);
            };
            const titleDesc = (el: HTMLElement) => {
                const box = el.querySelector<HTMLElement>(':scope > span.min-w-0') || el.querySelector<HTMLElement>('span.min-w-0');
                const spans = box ? Array.from(box.children) as HTMLElement[] : [];
                return { t: clean(spans[0]?.textContent), d: clean(spans[1]?.textContent), tEl: spans[0] || null, dEl: spans[1] || null };
            };

            const emitItem = (el: HTMLElement) => {
                if (el instanceof HTMLInputElement) {
                    if (!['text', 'url', 'search', 'email', 'number', ''].includes(el.type)) {
                        unsupported += 1;
                        return;
                    }
                    const label = clean(el.closest('label')?.querySelector('span')?.textContent);
                    const key = mk('input', label);
                    reg(key, el, 'input');
                    rows.push({ k: 'input', t: label, v: el.value, ph: el.placeholder || '', key, url: el.inputMode === 'url', num: el.type === 'number' || el.inputMode === 'numeric' });
                    return;
                }
                if (el.querySelector('input') || el.hasAttribute('data-ns-reorder')) {
                    unsupported += 1;
                    return;
                }
                if (el.querySelector('.smp-switch')) {
                    const { t, d } = titleDesc(el);
                    const key = mk('toggle', t);
                    reg(key, el, 'toggle');
                    rows.push({ k: 'toggle', t, d, on: el.querySelector('.smp-switch')?.getAttribute('data-on') === '1', key });
                    return;
                }
                if (el.querySelector('.smp-settings-chip')) {
                    const { t, d } = titleDesc(el);
                    const key = mk('choice', t);
                    reg(key, el, 'choice');
                    rows.push({ k: 'choice', t, d, v: clean(el.querySelector('.smp-settings-chip')?.textContent), key });
                    return;
                }
                if (el.hasAttribute('aria-pressed')) {
                    const { t, d } = titleDesc(el);
                    const key = mk('heart', t);
                    reg(key, el, 'heart');
                    rows.push({ k: 'heart', t, d, on: el.getAttribute('aria-pressed') === 'true', key });
                    return;
                }
                const t = clean(el.textContent) || clean(el.getAttribute('aria-label'));
                const key = mk('btn', t);
                reg(key, el, 'btn');
                rows.push({ k: 'btn', t, accent: /text-plex/.test(el.className), dis: el.hasAttribute('disabled') || el.getAttribute('aria-disabled') === 'true', key });
            };

            const walk = (node: Element) => {
                if (!shown(node)) return;
                const el = node as HTMLElement;
                if (el.hasAttribute('data-ns-reorder')) {
                    const up = el.querySelector<HTMLElement>('[data-ns-up]');
                    const down = el.querySelector<HTMLElement>('[data-ns-down]');
                    if (!up || !down) {
                        unsupported += 1;
                        return;
                    }
                    const label = clean(el.querySelector('p')?.textContent);
                    const base = mk('reorder', label);
                    reg(`${base}~up`, up, 'btn');
                    reg(`${base}~down`, down, 'btn');
                    rows.push({
                        k: 'reorder', t: label, n: Number.parseInt(clean(el.querySelector('span')?.textContent), 10) || 0,
                        up: `${base}~up`, down: `${base}~down`, upDis: up.hasAttribute('disabled'), downDis: down.hasAttribute('disabled'),
                    });
                    return;
                }
                if (el.matches('[data-tv-item="1"]')) {
                    emitItem(el);
                    return;
                }
                // A server row: its name and a checkbox in a label.
                const box = el.querySelector<HTMLInputElement>(':scope > label > input[type="checkbox"]');
                const name = el.querySelector('h4');
                if (box && name) {
                    const t = clean(name.textContent);
                    const key = mk('toggle', t);
                    reg(key, box.closest('label') as HTMLElement, 'toggle');
                    rows.push({ k: 'toggle', t, d: '', on: box.checked, key });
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
                if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') {
                    unsupported += 1;
                    return;
                }
                Array.from(el.children).forEach(walk);
            };

            // Header block: eyebrow, title, hint.
            const h1 = page.querySelector('h1');
            const head = h1?.parentElement || null;
            if (head) {
                const ps = Array.from(head.querySelectorAll('p')).map((p) => clean(p.textContent)).filter(Boolean);
                if (ps[0]) rows.push({ k: 'eyebrow', t: ps[0] });
                if (h1) rows.push({ k: 'title', t: clean(h1.textContent) });
                if (ps[1]) rows.push({ k: 'hint', t: ps[1] });
            }
            const tablist = page.querySelector<HTMLElement>('[role="tablist"]');
            if (tablist) {
                const tabs = Array.from(tablist.querySelectorAll<HTMLElement>('[role="tab"]'));
                const keys: string[] = [];
                const labels: string[] = [];
                let sel = 0;
                tabs.forEach((tab, i) => {
                    const key = `tab:${i}`;
                    reg(key, tab, 'tab');
                    keys.push(key);
                    labels.push(clean(tab.textContent));
                    if (tab.getAttribute('aria-current') === 'page') sel = i;
                });
                rows.push({ k: 'tabs', keys, labels, sel });
            }
            const panel = page.querySelector<HTMLElement>('[data-tv-settings-panel="1"]');
            if (panel) Array.from(panel.children).forEach(walk);
            const ver = Array.from(page.children).find((c) => c.tagName === 'P' && !c.closest('[data-tv-settings-panel="1"]'));
            if (ver && clean(ver.textContent)) rows.push({ k: 'ver', t: clean(ver.textContent) });

            const save = page.querySelector<HTMLElement>('[data-sp-save="1"]') || Array.from(document.querySelectorAll<HTMLElement>('[data-sp-save="1"]'))[0] || null;
            const discard = document.querySelector<HTMLElement>('[data-sp-discard="1"]');
            let bar: Record<string, unknown> | null = null;
            if (save && discard) {
                reg('save', save, 'save');
                reg('discard', discard, 'save');
                const status = document.querySelector<HTMLElement>('[data-sp-status="1"]');
                bar = {
                    save: clean(save.textContent), discard: clean(discard.textContent),
                    saveDis: save.hasAttribute('disabled'), discardDis: discard.hasAttribute('disabled'),
                    status: clean(status?.textContent), statusErr: Boolean(status?.classList.contains('text-red-400')),
                };
            }

            refsRef.current = refs;
            const root = document.documentElement;
            const sample = panel?.querySelector<HTMLElement>('[data-tv-item="1"]') || null;
            const sampleChip = panel?.querySelector<HTMLElement>('.smp-settings-chip') || null;
            const sampleTitle = sample ? titleDesc(sample) : null;
            const tabSel = tablist?.querySelector<HTMLElement>('[aria-current="page"]') || null;
            const tabOff = tablist?.querySelector<HTMLElement>('[role="tab"]:not([aria-current="page"])') || null;
            const style = {
                surface: cs(document.body).backgroundColor,
                accent: cs(root).getPropertyValue('--color-plex').trim() || '247 198 0',
                cardBorder: sample ? cs(sample).borderTopColor : 'rgba(255,255,255,0.1)',
                cardBg: sample ? cs(sample).backgroundColor : 'rgba(0,0,0,0)',
                cardRadius: sample ? px(cs(sample).borderTopLeftRadius) : 16,
                titleCol: sampleTitle?.tEl ? cs(sampleTitle.tEl).color : '', descCol: sampleTitle?.dEl ? cs(sampleTitle.dEl).color : '',
                chipBg: sampleChip ? cs(sampleChip).backgroundColor : '', chipCol: sampleChip ? cs(sampleChip).color : '',
                h1Col: h1 ? cs(h1).color : '', hintCol: head?.querySelector('p:last-of-type') ? cs(head.querySelector('p:last-of-type') as Element).color : '',
                tabOnCol: tabSel ? cs(tabSel).color : '', tabOnBg: tabSel ? cs(tabSel).backgroundColor : '', tabOnBd: tabSel ? cs(tabSel).borderTopColor : '',
                tabOffCol: tabOff ? cs(tabOff).color : '', tabOffBg: tabOff ? cs(tabOff).backgroundColor : '', tabOffBd: tabOff ? cs(tabOff).borderTopColor : '',
            };
            const top = Math.round(page.getBoundingClientRect().top > 0 ? page.getBoundingClientRect().top : 0);
            return { top, payload: { style, rows, bar, unsupported, tab: tabId } };
        };

        const run = () => {
            if (cancelled) return;
            if (document.querySelector(OVERLAY) !== null) {
                if (shownRef.current) {
                    shownRef.current = false;
                    lastRef.current = '';
                    void nativePhoneSettingsHide();
                }
                return;
            }
            const out = scan();
            if (!out) return;
            // A tab with rows native cannot draw yet stays on the web page.
            if (out.payload.unsupported) {
                if (shownRef.current) {
                    shownRef.current = false;
                    lastRef.current = '';
                    void nativePhoneSettingsHide();
                }
                return;
            }
            const json = JSON.stringify(out.payload);
            if (json === lastRef.current && shownRef.current) return;
            lastRef.current = json;
            shownRef.current = true;
            void nativePhoneSettingsShow(json, Math.round(out.top * (window.devicePixelRatio || 1)));
        };
        const queue = () => {
            window.clearTimeout(timer);
            timer = window.setTimeout(run, 100);
        };
        const observer = new MutationObserver(queue);
        observer.observe(document.body, { childList: true, subtree: true, attributes: true, characterData: true });
        observer.observe(document.documentElement, { attributes: true, attributeFilter: ['style', 'data-accent', 'data-app-font'] });
        queue();
        const late = window.setTimeout(queue, 500);
        const off = onNativePhoneSettingsAction((id) => {
            // A typed value: set<U+0001><key><U+0001><text> writes it into the page's own text box the way a keystroke would.
            if (id.startsWith('set\u0001')) {
                const cut = id.indexOf('\u0001', 4);
                const input = refsRef.current.get(id.slice(4, cut));
                if (input instanceof HTMLInputElement) {
                    const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')?.set;
                    setter?.call(input, id.slice(cut + 1));
                    input.dispatchEvent(new Event('input', { bubbles: true }));
                    queue();
                }
                return;
            }
            const el = refsRef.current.get(id);
            if (!el) return;
            el.click();
            queue();
        });
        return () => {
            cancelled = true;
            observer.disconnect();
            off();
            window.clearTimeout(timer);
            window.clearTimeout(late);
            lastRef.current = '';
            shownRef.current = false;
            void nativePhoneSettingsHide();
        };
    }, [enabled]);
};
