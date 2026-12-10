import { createElement, type ComponentType } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import { ArrowLeft, Bookmark, BookmarkCheck, Check, ChevronDown, CircleCheck, Film, Lightbulb, MoreVertical, Play, RotateCcw, Star } from 'lucide-react';
import { markupToPng } from './useNativePhoneDetails';
import { getNativeTitleData } from './nativeTitleData';

/**
 * Stage 3h of the web-free Title page: the icons the native page draws, made from the lucide icon data instead of
 * cloned from the page's SVG elements. Same pipeline as the scrape (SVG at 3x -> canvas -> PNG), so a matching
 * glyph gives matching bytes; `checkNativeIcons` compares them with what the scrape produced.
 */
type IconProps = { size?: number | string; color?: string; fill?: string; strokeWidth?: number | string };

export const iconPng = (Icon: ComponentType<IconProps>, size: number, color: string, filled = false): Promise<string> => {
    const markup = renderToStaticMarkup(createElement(Icon, { size: size * 3, color, ...(filled ? { fill: color } : {}) }));
    const withNs = markup.includes('xmlns=') ? markup : markup.replace('<svg', '<svg xmlns="http://www.w3.org/2000/svg"');
    return markupToPng(withNs, size, color);
};

/** Icon sizes in css px as the page's CSS draws them (the chips' glyph is scaled up by the stylesheet). */
const SIZE = { back: 20, play: 16, startOver: 20, picker: 20, chip: 41, dyk: 16, epTick: 10, cardTick: 8 } as const;

/** The Watch button's progress ring (shown instead of the play triangle while there is something to resume). */
export const playRingPng = (fraction: number, color = '#111111'): Promise<string> => {
    const markup = `<svg xmlns="http://www.w3.org/2000/svg" width="48" height="48" viewBox="0 0 20 20" aria-hidden="true">`
        + `<circle cx="10" cy="10" r="8" fill="none" stroke="${color}" stroke-opacity="0.3" stroke-width="3"/>`
        + `<circle cx="10" cy="10" r="8" fill="none" stroke="${color}" stroke-width="3" stroke-linecap="round" stroke-dasharray="${(fraction * 50.27).toFixed(2)} 50.27"/></svg>`;
    return markupToPng(markup, 16, color);
};

export const nativeIcons = async (d: { chips: Array<{ key: string }> }): Promise<{
    back: string; play: string; startOver: string; picker: string; chips: Record<string, string>; dyk: string; epTick: string; cardTick: string;
}> => {
    const chips: Record<string, string> = {};
    for (const chip of d.chips) {
        const kind = chip.key.split(':')[0];
        const Icon = kind === 'watchlist' ? Bookmark : kind === 'trailer' ? Film : kind === 'rate' ? Star : kind === 'watched' ? CircleCheck : MoreVertical;
        chips[chip.key] = await iconPng(Icon, SIZE.chip, '#ffffff');
    }
    return {
        back: await iconPng(ArrowLeft, SIZE.back, '#ffffff'),
        play: await iconPng(Play, SIZE.play, '#111111', true),
        startOver: await iconPng(RotateCcw, SIZE.startOver, '#ffffff'),
        picker: await iconPng(ChevronDown, SIZE.picker, '#ffffff'),
        chips,
        dyk: await iconPng(Lightbulb, SIZE.dyk, 'rgb(247, 198, 0)'),
        epTick: await iconPng(Check, SIZE.epTick, '#111111'),
        cardTick: await iconPng(Check, SIZE.cardTick, 'rgb(9, 9, 11)'),
    };
};

// Keep BookmarkCheck reachable for the watchlisted state (the scrape draws the same chip icon either way today).
export const WATCHLISTED_ICON = BookmarkCheck;

/** Dev check: which icons differ from the scrape's. Result on window.__nativeIconDiff. */
export const checkNativeIcons = async (scraped: Record<string, any>, chips: Array<{ key: string }>): Promise<void> => {
    const mine = await nativeIcons({ chips });
    const diff: string[] = [];
    const cmp = (name: string, a: unknown, b: unknown) => { if (a && a !== b) diff.push(name); };
    cmp('back', scraped.backIcon, mine.back);
    const ring = getNativeTitleData()?.play?.ring || 0;
    cmp('play', scraped.play?.icon, ring > 0 ? await playRingPng(ring) : mine.play);
    cmp('startOver', scraped.startOver?.icon, mine.startOver);
    cmp('picker', scraped.picker?.icon, mine.picker);
    (scraped.chips || []).forEach((c: any) => cmp(`chip ${c.key.split(':')[0]}`, c.icon, mine.chips[c.key]));
    const dyk = (scraped.blocks || []).find((b: any) => b.k === 'dyk');
    cmp('dyk', dyk?.icon, mine.dyk);
    const eps = (scraped.blocks || []).find((b: any) => b.k === 'eps');
    const et = (eps?.rows || []).find((r: any) => r.tick);
    cmp('epTick', et?.tick?.icon, mine.epTick);
    for (const b of (scraped.blocks || [])) {
        const t = (b.items || []).find((i: any) => i.tick);
        if (t) { cmp('cardTick', t.tick.icon, mine.cardTick); break; }
    }
    try {
        (window as unknown as { __nativeIconDiff?: string[] }).__nativeIconDiff = diff;
    } catch { /* not a browser */ }
};
