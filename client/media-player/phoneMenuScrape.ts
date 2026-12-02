import { svgToPng } from './useNativePhoneDetails';

// textContent, not innerText: the web copy is visibility:hidden while native shows, and innerText is empty then.
const label = (el: Element | null | undefined) => String(el?.textContent ?? '').replace(/\s+/g, ' ').trim();

/**
 * The phone "More" sheet as the native list needs it, read from the web menu that rendered it (hidden):
 * every row in order (plain item, the star rating row, hairline), each with its text, icon (as a PNG) and whether it
 * opens something further. Taps go back by index and click the same web row, so every action keeps its web logic.
 * Null when the menu has no list to mirror.
 */
export const scrapeMenuSheet = async (root: HTMLElement): Promise<{ spec: Record<string, unknown>; items: HTMLElement[]; stars: HTMLElement[]; clear: HTMLElement | null } | null> => {
    const list = root.querySelector<HTMLElement>('[data-sheet-list="1"]');
    if (!list) return null;
    const items = Array.from(root.querySelectorAll<HTMLElement>('[role="menuitem"]'));
    if (!items.length) return null;
    const stars = Array.from(root.querySelectorAll<HTMLElement>('[data-menu-star]'));
    const clear = root.querySelector<HTMLElement>('[data-menu-clear="1"]');
    const rows: Array<Record<string, unknown>> = [];
    const els = Array.from(list.querySelectorAll<HTMLElement>('[role="menuitem"], [data-menu-rate="1"], div.border-t'));
    for (const el of els) {
        if (el.matches('[role="menuitem"]')) {
            const svg = Array.from(el.querySelectorAll<SVGElement>('svg')).find((s) => !s.classList.contains('lucide-chevron-right')) || null;
            rows.push({
                k: 'item',
                id: items.indexOf(el),
                label: label(el),
                icon: await svgToPng(svg, '#ffffff'),
                chevron: Boolean(el.querySelector('svg.lucide-chevron-right')),
                disabled: (el as HTMLButtonElement).disabled === true,
            });
        } else if (el.matches('[data-menu-rate="1"]')) {
            rows.push({
                k: 'rate',
                label: label(el.querySelector('p')),
                stars: stars.filter((s) => s.querySelector('svg.fill-plex')).length,
                clearLabel: clear ? label(clear) : '',
            });
        } else if (rows.length && rows[rows.length - 1].k !== 'line') {
            rows.push({ k: 'line' });
        }
    }
    const head = Array.from(root.querySelectorAll('[data-menu-head="1"] p'));
    return {
        spec: { kind: 'menu', title: label(head[0]), subtitle: label(head[1]), rows },
        items,
        stars,
        clear,
    };
};
