import { useEffect } from 'react';
import { readDocumentZoom, readRectZoom } from '../shared/ui';
import { isAndroidTvUi } from './config';
import {
    PLAYER_APP_BASE,
    PLAYER_NAVIGATE_EVENT,
    PLAYER_SCROLL_ID,
    PLAYER_TV_HOME_READY_EVENT,
    PLAYER_TV_NAV_EVENT,
    TRAILER_COLLAPSE_EVENT,
    TRAILER_EXPAND_EVENT,
    TRAILER_TOGGLE_EVENT,
} from '../media-player/paths';
import {
    PLAYER_SEARCH_CLEAR_EVENT,
    PLAYER_SEARCH_INPUT_ID,
    readPersistedTvFocus,
    requestPlayerHomeReset,
    requestPlayerSearchFocus,
    writePersistedTvFocus,
} from '../media-player/playerMemory';
import { requestBrowseFocusAbs } from '../media-player/playerUtils';
import { TV_SCREENSAVER_DISMISS_EVENT } from '../media-player/PlayerTvScreensaver';
import { PLAYER_EXIT_PROMPT_EVENT } from '../media-player/PlayerExitDialog';
import { showNativePlayer } from './nativePlayer';
import { playNavSound } from '../media-player/navSounds';
import {
    browseGridMove,
    nearestByMiddleY,
    pickSpatialIndex,
    rankRowsInDirection,
    searchFocusPlan,
} from './tvSpatial.js';
import { nativeDetailRailFocus, nativeHomeReleaseFocus, nativeRailFocus } from './nativeHome';

const TV_ITEM = '[data-tv-item="1"]';
const TV_RAIL = '[data-tv-rail="1"]';
const TV_NAV_ROOT = '[data-tv-nav-root="1"]';
const TV_NAV_ITEM = '[data-tv-nav="1"]';
const TV_POSTER_BTN = '[data-tv-poster-btn="1"]';
const TV_COVER_BTN = '[data-tv-poster-btn="1"], [data-tv-extra-btn="1"], [data-tv-episode-btn="1"], [data-tv-season-poster-btn="1"]';

const isEditableTarget = (target: EventTarget | null) => {
    const el = target as HTMLElement | null;
    if (!el) return false;
    const tag = String(el.tagName || '').toLowerCase();
    if (tag === 'textarea') return !(el as HTMLTextAreaElement).readOnly && !(el as HTMLTextAreaElement).disabled;
    if (tag === 'select') return !(el as HTMLSelectElement).disabled;
    if (tag === 'input') {
        const input = el as HTMLInputElement;
        if (input.readOnly || input.disabled) return false;
        return true;
    }
    return el.isContentEditable === true;
};

/**
 * True when the element actually has layout. getClientRects() is empty when the
 * element OR ANY ANCESTOR is display:none — critical because the dashboard keeps
 * the home screen mounted (hidden) under other views, and computed style on
 * those descendants still reports their own display value. Focusing an element
 * without layout silently fails, which bricked D-pad nav on details pages.
 */
const hasLayout = (el: HTMLElement) => el.getClientRects().length > 0;

const focusableTvItems = (root: ParentNode = document) => {
    // The now-playing widget is the LAST stop going Up on any page: it is only reached through nowPlayingStep,
    // never as an ordinary spatial candidate (it sits top-right, so it kept winning Up from anywhere on the page).
    const onWidget = Boolean(document.activeElement?.closest?.('[data-np-root="1"]'));
    return Array.from(root.querySelectorAll<HTMLElement>(TV_ITEM)).filter((el) => {
        if (!onWidget && el.closest('[data-np-root="1"]')) return false;
        if (el.hasAttribute('disabled')) return false;
        if (el.getAttribute('aria-hidden') === 'true') return false;
        if (el.closest('[inert]')) return false;
        if (el.closest(TV_NAV_ROOT)) return false;
        if (!hasLayout(el)) return false;
        return el.tabIndex !== -1;
    });
};

/** Ordered content rails (excludes side nav and hidden screens). */
const visibleContentRails = () => {
    const root: ParentNode = document.getElementById(PLAYER_SCROLL_ID) || document;
    return Array.from(root.querySelectorAll<HTMLElement>(TV_RAIL)).filter((rail) => {
        if (rail.closest(TV_NAV_ROOT)) return false;
        if (!hasLayout(rail)) return false;
        return focusableTvItems(rail).length > 0;
    });
};

const TV_OVERLAY = '[data-tv-exit-dialog="1"], [data-tv-item-menu="1"], [data-tv-select-menu="1"], [data-tv-resume-dialog="1"], [data-tv-season-watch-dialog="1"], [data-tv-still-watching-dialog="1"], [data-tv-whats-new="1"], [data-tv-home-switch="1"], [data-tv-library-manager="1"], [data-tv-version-dialog="1"], [data-tv-track-dialog="1"], [data-tv-settings-dialog="1"], [data-tv-playback="1"], [data-tv-playback-overlay="1"]';
const TV_AUTH = '[data-tv-auth="1"]';
const TV_WHATS_NEW_SCROLL = '[data-tv-whats-new-scroll="1"]';

/** D-pad pans the What's New notes body (Continue is the only focusable control). */
const scrollWhatsNewNotes = (dir: 'up' | 'down') => {
    const body = document.querySelector<HTMLElement>(TV_WHATS_NEW_SCROLL);
    if (!body) return false;
    const maxScroll = Math.max(0, body.scrollHeight - body.clientHeight);
    if (maxScroll < 4) return false;
    const zoom = Math.max(0.01, readDocumentZoom());
    const step = Math.max(96, Math.round(body.clientHeight * 0.55)) / zoom;
    const before = body.scrollTop;
    if (dir === 'down') {
        if (before >= maxScroll - 2) return false;
        body.scrollTop = Math.min(maxScroll, before + step);
    } else {
        if (before <= 2) return false;
        body.scrollTop = Math.max(0, before - step);
    }
    return Math.abs(body.scrollTop - before) >= 1;
};

/** Prefer a real menu; a playback cover still owns the remote even with no buttons. */
const tvOverlayRoot = () => (
    Array.from(document.querySelectorAll<HTMLElement>(TV_OVERLAY)).find((node) => (
        focusableTvItems(node).length > 0
        || node.getAttribute('data-tv-playback-overlay') === '1'
        || node.getAttribute('data-tv-playback') === '1'
    )) || null
);

type SpatialDir = 'left' | 'right' | 'up' | 'down';

const isAuthScreen = () => Boolean(document.querySelector(TV_AUTH));

const inputCaretAtEdge = (input: HTMLInputElement | HTMLTextAreaElement, dir: SpatialDir) => {
    const start = input.selectionStart ?? 0;
    const end = input.selectionEnd ?? 0;
    if (dir === 'left') return start === 0 && end === 0;
    if (dir === 'right') return start === input.value.length && end === input.value.length;
    return true;
};

const activateFocusedTvItem = (event: KeyboardEvent): boolean => {
    const focused = document.activeElement as HTMLElement | null;
    const item = focused?.closest?.<HTMLElement>(TV_ITEM) || null;
    if (!item || item.hasAttribute('disabled')) return false;
    const tag = String(item.tagName || '').toLowerCase();
    const clickable = tag === 'button'
        || tag === 'a'
        || item.getAttribute('role') === 'button'
        || item.getAttribute('data-tv-action') === '1';
    if (!clickable) return false;
    event.preventDefault();
    event.stopPropagation();
    item.click();
    return true;
};

const isOverlayItem = (el: HTMLElement) => !!el.closest(TV_OVERLAY);

/** Keep a focused overlay row visible inside the overlay only — never pan the page. */
const scrollOverlayOnly = (el: HTMLElement) => {
    const scroller = (
        el.closest<HTMLElement>('[data-tv-overlay-scroll="1"]')
        || el.closest<HTMLElement>(TV_OVERLAY)
    );
    if (!scroller) return;
    const box = scroller.getBoundingClientRect();
    const row = el.getBoundingClientRect();
    // Rects are on-screen px but scrollTop is layout px: under the TV zoom (< 1) the raw
    // difference scrolled too little and left the focused row half cut off. Keep a margin
    // for the focus ring and a peek of the next row.
    const zoom = Math.max(0.01, readRectZoom());
    const margin = Math.min(box.height / 3, row.height * 0.6 + 10);
    if (row.top - margin < box.top) scroller.scrollTop -= (box.top - row.top + margin) / zoom;
    else if (row.bottom + margin > box.bottom) scroller.scrollTop += (row.bottom + margin - box.bottom) / zoom;
};

/**
 * Keep a focused sidebar library visible inside its own list. A long list (dozens of libraries) must
 * follow focus down and up on any remote, including held-down presses, so this sets the position
 * outright (no smooth scroll to be interrupted) and never moves the page.
 */
const keepNavItemVisible = (scroller: HTMLElement, el: HTMLElement) => {
    const box = scroller.getBoundingClientRect();
    const row = el.getBoundingClientRect();
    const zoom = Math.max(0.01, readRectZoom());
    const margin = Math.min(box.height / 4, row.height * 0.5);
    let delta = 0;
    if (row.top - margin < box.top) delta = (row.top - margin - box.top) / zoom;
    else if (row.bottom + margin > box.bottom) delta = (row.bottom + margin - box.bottom) / zoom;
    if (!delta) return;
    const top = Math.max(0, Math.min(scroller.scrollHeight - scroller.clientHeight, scroller.scrollTop + delta));
    scroller.scrollTo({ top, behavior: 'instant' as ScrollBehavior });
    if (Math.abs(scroller.scrollTop - top) > 2) scroller.scrollTop = top;
};

const PEEK_PX = 72;
const SLOT_PEEK_PX = 40;

const OVERFLOW_RAIL_SEL = '[data-tv-poster-rail="1"], [data-tv-rail="1"], .media-details-episode-cast';

/** Innermost horizontal scroller. Skip wrappers like section[data-tv-rail] around a carousel. */
const overflowXRailOf = (el: HTMLElement): HTMLElement | null => {
    const marked: HTMLElement[] = [];
    let node: HTMLElement | null = el;
    while (node && node !== document.documentElement) {
        if (node.id === PLAYER_SCROLL_ID) break;
        if (node.matches?.(OVERFLOW_RAIL_SEL)) marked.push(node);
        node = node.parentElement;
    }
    return marked.find((rail) => rail.scrollWidth > rail.clientWidth + 8) || marked[0] || null;
};

/** Item position inside a rail in layout px (CSS zoom divides visual rects). */
const offsetInScroller = (scroller: HTMLElement, node: HTMLElement) => {
    const zoom = Math.max(0.01, readRectZoom());
    const s = scroller.getBoundingClientRect();
    const n = node.getBoundingClientRect();
    if (n.width > 1 || n.height > 1) {
        return {
            left: scroller.scrollLeft + (n.left - s.left) / zoom,
            top: scroller.scrollTop + (n.top - s.top) / zoom,
            width: n.width / zoom,
            height: n.height / zoom,
        };
    }
    return {
        left: node.offsetLeft,
        top: node.offsetTop,
        width: Math.max(1, node.offsetWidth),
        height: Math.max(1, node.offsetHeight),
    };
};

/** Left/right inside a 1D overflow row, including people clipped off-screen. */
const stepOverflowRail = (from: HTMLElement, dir: 'left' | 'right'): HTMLElement | null => {
    const rail = overflowXRailOf(from);
    if (!rail) return null;
    const items = Array.from(rail.querySelectorAll<HTMLElement>(TV_ITEM)).filter((el) => (
        !el.hasAttribute('disabled')
        && el.getAttribute('aria-hidden') !== 'true'
        && el.tabIndex !== -1
    ));
    const idx = items.indexOf(from);
    if (idx < 0) return null;
    return (dir === 'right' ? items[idx + 1] : items[idx - 1]) || null;
};

/** Keep page overflow frozen until the episode pan finishes (rapid L/R safe). */
let panEpisodeRailUnlockTimer = 0;
let panEpisodeRailRaf = 0;
let lastEpisodePanAt = 0;
/** Hold / key-repeat must jump — overlapping smooth pans bounce two cards. */
let episodePanForceInstant = false;
/** Single-step ease — shorter than browser scrollIntoView('smooth'). */
const EPISODE_PAN_MS = 170;

const cancelEpisodeRailTween = () => {
    if (panEpisodeRailRaf) {
        window.cancelAnimationFrame(panEpisodeRailRaf);
        panEpisodeRailRaf = 0;
    }
};

/**
 * Episode cards are ~3 per screen, so inline:nearest never moves the rail until
 * the focused card would clip. CSS zoom also ignores scrollLeft. Slide the
 * focused card flush to the rail's visible left edge without letting
 * scrollIntoView drag the page. Single steps use a short tween; held / rapid
 * L/R jumps so pans never fight.
 */
const panEpisodeRail = (el: HTMLElement) => {
    const rail = overflowXRailOf(el);
    const card = (el.closest('.media-details-episode-card') as HTMLElement | null) || el;
    if (!rail) return;
    const page = document.getElementById(PLAYER_SCROLL_ID);
    const max = Math.max(0, rail.scrollWidth - rail.clientWidth);
    // Flush to the padded content edge — NOT the clip edge. Using box.left alone
    // scrolls the card under padding-left and chops off the left ring/badge.
    const box = offsetInScroller(rail, card);
    const padL = Number.parseFloat(getComputedStyle(rail).paddingLeft) || 0;
    const next = Math.max(0, Math.min(max, box.left - padL));
    const now = Date.now();
    const instant = episodePanForceInstant || (now - lastEpisodePanAt < 220);
    lastEpisodePanAt = now;

    if (panEpisodeRailUnlockTimer) {
        window.clearTimeout(panEpisodeRailUnlockTimer);
        panEpisodeRailUnlockTimer = 0;
    }
    cancelEpisodeRailTween();
    if (page) page.style.overflowY = 'hidden';

    const unlockPage = () => {
        if (page) page.style.overflowY = '';
    };

    const jumpTo = () => {
        rail.scrollLeft = next;
        if (Math.abs(rail.scrollLeft - next) <= 2) return;
        const prevPad = rail.style.getPropertyValue('scroll-padding-left');
        const prevPri = rail.style.getPropertyPriority('scroll-padding-left');
        // Keep the focus pad — 0px scroll-padding flushes under the left clip.
        rail.style.setProperty('scroll-padding-left', `${Math.round(padL)}px`, 'important');
        try {
            card.scrollIntoView({ inline: 'start', block: 'nearest', behavior: 'auto' });
        } catch {
            try {
                card.scrollIntoView(true);
            } catch {
                /* ignore */
            }
        }
        if (prevPad) rail.style.setProperty('scroll-padding-left', prevPad, prevPri);
        else rail.style.removeProperty('scroll-padding-left');
    };

    if (instant || Math.abs(rail.scrollLeft - next) < 0.5) {
        jumpTo();
        unlockPage();
        return;
    }

    // Short ease instead of browser smooth (often 300–500ms and feels laggy on hold).
    const from = rail.scrollLeft;
    const start = performance.now();
    const tick = (t: number) => {
        const p = Math.min(1, (t - start) / EPISODE_PAN_MS);
        const eased = 1 - (1 - p) ** 3;
        rail.scrollLeft = from + (next - from) * eased;
        if (p < 1) {
            panEpisodeRailRaf = window.requestAnimationFrame(tick);
            return;
        }
        panEpisodeRailRaf = 0;
        jumpTo();
        unlockPage();
    };
    panEpisodeRailRaf = window.requestAnimationFrame(tick);
    panEpisodeRailUnlockTimer = window.setTimeout(() => {
        panEpisodeRailUnlockTimer = 0;
        if (panEpisodeRailRaf) {
            cancelEpisodeRailTween();
            jumpTo();
        }
        unlockPage();
    }, EPISODE_PAN_MS + 40);
};

export const revealTvEpisodeCard = (el: HTMLElement) => panEpisodeRail(el);

/**
 * Bring a focused poster/cast back into its overflow-x rail. CSS zoom ignores
 * scrollLeft, so off-screen restore must use scrollIntoView with the page frozen.
 */
export const revealTvRailItem = (el: HTMLElement) => {
    const rail = overflowXRailOf(el);
    if (!rail || rail.scrollWidth <= rail.clientWidth + 8) return;
    const card = (el.closest('[data-tv-poster-card="1"], [data-tv-poster-btn="1"], [data-tv-cast="1"]') as HTMLElement | null) || el;
    const railBox = rail.getBoundingClientRect();
    const cardBox = card.getBoundingClientRect();
    if (cardBox.width < 2 && cardBox.height < 2) return;
    const slop = 8;
    if (cardBox.left >= railBox.left - slop && cardBox.right <= railBox.right + slop) return;
    const fullyOutside = cardBox.right < railBox.left + slop || cardBox.left > railBox.right - slop;
    const page = document.getElementById(PLAYER_SCROLL_ID);
    const prevY = page?.style.overflowY ?? '';
    const prevPad = rail.style.scrollPaddingLeft;
    const padL = Number.parseFloat(getComputedStyle(rail).paddingLeft) || 0;
    if (page) page.style.overflowY = 'hidden';
    rail.style.scrollPaddingLeft = `${Math.round(padL)}px`;
    try {
        card.scrollIntoView({
            inline: fullyOutside ? 'start' : 'nearest',
            block: 'nearest',
            behavior: 'auto',
        });
    } catch {
        try {
            card.scrollIntoView(fullyOutside);
        } catch {
            /* ignore */
        }
    }
    rail.style.scrollPaddingLeft = prevPad;
    if (page) page.style.overflowY = prevY;
};

const freezePageForRail = (_rail: HTMLElement, fn: () => void) => {
    const page = document.getElementById(PLAYER_SCROLL_ID);
    const prevY = page?.style.overflowY ?? '';
    if (page) page.style.overflowY = 'hidden';
    try {
        fn();
    } finally {
        if (page) page.style.overflowY = prevY;
    }
};

/** Plex slot: focused title sits at the left of the row, with a sliver of the previous poster. */
export const pinTvRailItemToSlot = (el: HTMLElement) => {
    // Episode hubs: flush the focused card — no previous-title peek.
    if (el.closest('[data-tv-episode-btn="1"], .media-details-episodes')) {
        panEpisodeRail(el);
        return;
    }
    const rail = overflowXRailOf(el);
    if (!rail) return;
    const card = (el.closest('[data-tv-poster-card="1"], [data-tv-poster-btn="1"], [data-tv-cast="1"]') as HTMLElement | null) || el;
    const items = Array.from(rail.querySelectorAll<HTMLElement>(TV_ITEM)).filter((node) => (
        !node.hasAttribute('disabled')
        && node.getAttribute('aria-hidden') !== 'true'
        && node.tabIndex !== -1
    ));
    const idx = items.indexOf(el) >= 0
        ? items.indexOf(el)
        : items.findIndex((node) => node.contains(el) || el.contains(node));
    if (idx <= 0 || rail.scrollWidth <= rail.clientWidth + 8) {
        rail.scrollLeft = 0;
        return;
    }
    const box = offsetInScroller(rail, card);
    const padL = Number.parseFloat(getComputedStyle(rail).paddingLeft) || 0;
    const max = Math.max(0, rail.scrollWidth - rail.clientWidth);
    const next = Math.max(0, Math.min(max, box.left - padL - SLOT_PEEK_PX));
    rail.scrollLeft = next;
    if (Math.abs(rail.scrollLeft - next) <= 2) return;
    const prevPad = rail.style.scrollPaddingLeft;
    rail.style.scrollPaddingLeft = `${Math.round(padL + SLOT_PEEK_PX)}px`;
    freezePageForRail(rail, () => {
        try {
            card.scrollIntoView({ inline: 'start', block: 'nearest', behavior: 'auto' });
        } catch {
            try {
                card.scrollIntoView(true);
            } catch {
                /* ignore */
            }
        }
    });
    rail.style.scrollPaddingLeft = prevPad;
};

/** Unfocused rows rewind so they are not left scrolled/extended. */
const rewindUnfocusedPosterRail = (from: HTMLElement, to: HTMLElement | null) => {
    if (!to) return;
    const fromRail = from.closest<HTMLElement>('[data-tv-poster-rail="1"]');
    const toRail = to.closest<HTMLElement>('[data-tv-poster-rail="1"]');
    if (!fromRail || fromRail === toRail) return;
    if (fromRail.closest('.player-home-stage')) return;
    // Season/episode hubs: keep the episode rail scrolled. Rewinding to E1 while
    // moving down to Resume looks like focus jumped back to the first card.
    if (fromRail.closest('.media-details-episodes')) return;
    fromRail.scrollLeft = 0;
};

/** One horizontal pan of a poster / cast rail. Never pair with scrollIntoView on the same item. */
const revealNeighbor = (el: HTMLElement, dir: SpatialDir | undefined) => {
    if (!dir) return;
    if (dir !== 'left' && dir !== 'right') return;
    if (el.closest('[data-tv-episode-btn="1"], .media-details-episodes')) {
        panEpisodeRail(el);
        return;
    }
    const rail = overflowXRailOf(el);
    if (!rail || rail.scrollWidth <= rail.clientWidth + 8) return;

    const card = (el.closest('[data-tv-poster-card="1"], [data-tv-poster-btn="1"]') as HTMLElement | null) || el;
    const box = offsetInScroller(rail, card);
    const max = Math.max(0, rail.scrollWidth - rail.clientWidth);
    const peek = rail.getAttribute('data-tv-poster-rail') === '1' ? PEEK_PX : 36;
    const posterRail = rail.getAttribute('data-tv-poster-rail') === '1';
    let next = rail.scrollLeft;

    if (dir === 'right') {
        const wantRight = box.left + box.width + peek;
        const visibleRight = rail.scrollLeft + rail.clientWidth;
        if (wantRight > visibleRight + 0.5) {
            next = Math.min(max, wantRight - rail.clientWidth);
        }
    } else {
        const wantLeft = Math.max(0, box.left - peek);
        if (wantLeft < rail.scrollLeft - 0.5) {
            next = wantLeft;
        }
        // Near the start of a poster rail — settle flush left (no half-step snap-back).
        if (posterRail && box.left < rail.clientWidth * 0.55) {
            next = 0;
        }
    }

    if (Math.abs(next - rail.scrollLeft) < 0.5) return;

    // Prefer scrollLeft. Under CSS zoom Chromium sometimes ignores it — then one
    // scrollIntoView with temporary peek padding (never a second pass).
    rail.scrollLeft = next;
    if (Math.abs(rail.scrollLeft - next) <= 1) return;

    const prevPadL = rail.style.scrollPaddingLeft;
    const prevPadR = rail.style.scrollPaddingRight;
    rail.style.scrollPaddingLeft = dir === 'left' ? `${peek}px` : '0px';
    rail.style.scrollPaddingRight = dir === 'right' ? `${peek}px` : '0px';
    try {
        card.scrollIntoView({ inline: 'nearest', block: 'nearest', behavior: 'auto' });
    } catch {
        try {
            card.scrollIntoView(false);
        } catch {
            /* ignore */
        }
    }
    rail.style.scrollPaddingLeft = prevPadL;
    rail.style.scrollPaddingRight = prevPadR;
};

/** Play / Open / title actions — not seasons, cast, or poster rails. */
const isHeaderControl = (el: HTMLElement) => {
    if (el.closest('[data-tv-season-pill="1"], .media-details-season-pills')) return true;
    if (el.closest('[data-tv-row="1"], [data-tv-poster-rail="1"], [data-tv-season-poster-btn="1"], [data-tv-episode-btn="1"], [data-tv-extra-btn="1"], [data-tv-episode-neighbor="1"]')) {
        return false;
    }
    return Boolean(el.closest('.player-home-hero, [data-tv-action-row="1"], .media-details-hero-row, .media-details-hero-content'));
};

const pageTopFor = (from: HTMLElement) => {
    const details = from.closest<HTMLElement>('[data-tv-details="1"]');
    if (details) {
        return details.querySelector<HTMLElement>('[data-tv-page-top="1"]') || details;
    }
    return from.closest<HTMLElement>('.player-home-hero, [data-tv-page-top="1"]');
};

/** One rail / section. Never the whole page. */
const focusedRow = (el: HTMLElement) => {
    if (isHeaderControl(el)) {
        return pageTopFor(el) || el;
    }
    const named = el.closest<HTMLElement>('.player-rail-enter, [data-tv-row="1"]');
    if (named) return named;
    const rail = el.closest<HTMLElement>('[data-tv-poster-rail="1"]');
    if (rail && rail.scrollWidth > rail.clientWidth + 8) {
        return (rail.closest<HTMLElement>('section') || rail.parentElement || rail) as HTMLElement;
    }
    const page = document.getElementById(PLAYER_SCROLL_ID);
    const section = el.closest<HTMLElement>('section');
    if (section && page && section.offsetHeight < page.clientHeight * 1.1) return section;
    return el;
};

let pinTopRaf = 0;
const pinTopTimers: number[] = [];

const clearPinTopFollowup = () => {
    if (pinTopRaf) {
        window.cancelAnimationFrame(pinTopRaf);
        pinTopRaf = 0;
    }
    while (pinTopTimers.length) {
        window.clearTimeout(pinTopTimers.pop());
    }
};

const firstDetailsRowItem = (details: ParentNode) => (
    Array.from(details.querySelectorAll<HTMLElement>('[data-tv-music-track="1"]')).find(hasLayout)
    || Array.from(details.querySelectorAll<HTMLElement>('[data-tv-episode-btn="1"]')).find(hasLayout)
    || Array.from(details.querySelectorAll<HTMLElement>(
        '[data-tv-season-poster-btn="1"]'
    )).find(hasLayout)
    || Array.from(details.querySelectorAll<HTMLElement>('[data-tv-episode-neighbor-btn="1"]')).find(hasLayout)
    || Array.from(details.querySelectorAll<HTMLElement>('[data-tv-cast="1"]')).find(hasLayout)
    || null
);

const detailsPlayButton = (details: ParentNode) => {
    const items = focusableTvItems(details);
    return items.find((el) => el.getAttribute('data-tv-play') === '1')
        || items.find((el) => Boolean(el.closest('[data-tv-action-row="1"]')))
        || null;
};

const detailsSeasonPill = (details: ParentNode) => {
    const pills = details.querySelector<HTMLElement>('.media-details-season-pills');
    if (!pills) return null;
    const active = pills.querySelector<HTMLElement>('[data-tv-season-pill="1"].is-active');
    if (active && hasLayout(active)) return active;
    return Array.from(pills.querySelectorAll<HTMLElement>('[data-tv-season-pill="1"]')).find(hasLayout) || null;
};

const detailsSpotlightEpisode = (details: ParentNode) => {
    const current = details.querySelector<HTMLElement>('.media-details-episode-card.is-current [data-tv-episode-btn="1"]');
    if (current && hasLayout(current)) return current;
    return Array.from(details.querySelectorAll<HTMLElement>('[data-tv-episode-btn="1"]')).find(hasLayout) || null;
};

const revealSeasonPill = (el: HTMLElement) => {
    const rail = el.closest<HTMLElement>('.media-details-season-pills');
    if (!rail) return;
    const box = rail.getBoundingClientRect();
    const rect = el.getBoundingClientRect();
    // Rects are visual px; scrollLeft is layout px (they differ under the TV zoom).
    const zoom = Math.max(0.01, readRectZoom());
    const peek = 24 * zoom;
    if (rect.left < box.left + peek) rail.scrollLeft -= (box.left + peek - rect.left) / zoom;
    else if (rect.right > box.right - peek) rail.scrollLeft += (rect.right - box.right + peek) / zoom;
};

/** Left / Right along the season bar: pills past the visible edge are still next in line. */
const stepSeasonPill = (from: HTMLElement, dir: 'left' | 'right'): HTMLElement | null => {
    const rail = from.closest<HTMLElement>('.media-details-season-pills');
    if (!rail) return null;
    const items = Array.from(rail.querySelectorAll<HTMLElement>('[data-tv-season-pill="1"]')).filter(hasLayout);
    const idx = items.indexOf(from);
    if (idx < 0) return null;
    return (dir === 'right' ? items[idx + 1] : items[idx - 1]) || null;
};

const sameDetailsEntryRow = (current: HTMLElement, firstBelow: HTMLElement) => {
    if (current === firstBelow || current.contains(firstBelow) || firstBelow.contains(current)) return true;
    const currentRow = current.closest<HTMLElement>('[data-tv-row="1"], [data-tv-episode-neighbor="1"]');
    return Boolean(currentRow && currentRow.contains(firstBelow));
};

const applyPinTvDetailsTop = (): boolean => {
    const scroller = document.getElementById(PLAYER_SCROLL_ID);
    const details = scroller?.querySelector<HTMLElement>('[data-tv-details="1"]');
    const marker = details?.querySelector<HTMLElement>('[data-tv-page-top="1"]') || details || null;
    if (!scroller || !marker || !details) return true;

    const focused = document.activeElement as HTMLElement | null;
    const focusedItem = focused?.closest?.<HTMLElement>(TV_ITEM);
    if (focusedItem && details.contains(focusedItem) && !isHeaderControl(focusedItem)) {
        return true;
    }

    const zoom = Math.max(0.01, readRectZoom());
    const gap = () => marker.getBoundingClientRect().top - scroller.getBoundingClientRect().top;

    scroller.scrollTop = 0;
    try {
        details.scrollIntoView({ block: 'start', inline: 'nearest', behavior: 'auto' });
    } catch {
        try { marker.scrollIntoView(true); } catch { /* ignore */ }
    }

    let delta = gap();
    if (Math.abs(delta) >= 2) {
        scroller.scrollTop = Math.max(0, scroller.scrollTop + delta / zoom);
        try {
            marker.scrollIntoView({ block: 'start', inline: 'nearest', behavior: 'auto' });
        } catch {
            /* ignore */
        }
    }
    return Math.abs(gap()) < 2;
};

/**
 * CSS zoom ignores scrollTop and makes one scrollIntoView miss.
 * Repeat until the details sentinel sits on the scrollport’s top edge
 * so the poster/title are not shoved under the bezel.
 */
export const pinTvDetailsTop = () => {
    clearPinTopFollowup();
    if (applyPinTvDetailsTop()) return;
    pinTopRaf = window.requestAnimationFrame(() => {
        if (applyPinTvDetailsTop()) return;
        pinTopRaf = window.requestAnimationFrame(() => {
            applyPinTvDetailsTop();
        });
        pinTopTimers.push(window.setTimeout(applyPinTvDetailsTop, 48));
        pinTopTimers.push(window.setTimeout(applyPinTvDetailsTop, 140));
    });
};

/** CSS zoom on TV makes element.scrollTop a no-op. Native scrollIntoView is what actually moves the page. */
let glideRaf = 0;
let glideTo = 0;

/**
 * Title / actor pages scroll the window. A scrollIntoView there snaps a whole row (up to a screen) in one frame, and the
 * native layers drawn above it (backdrop, rails) follow a frame later: juddery. Work out where the browser would land,
 * put the page back, and glide there instead (the native layers get a scroll event every frame).
 */
let lastOwnScrollAt = 0;
let lastGoodY = 0;
let guardInstalled = false;
let guardPath = '';
const syncGuardPath = () => {
    const p = window.location.pathname;
    if (p !== guardPath) {
        guardPath = p;
        lastGoodY = 0;
    }
};
/**
 * Handing focus between the native views and the page makes the WebView blur/refocus and, on title pages, the window
 * can briefly report scrollY 0 with nobody having scrolled. Put the page back so it doesn't flash to the top.
 */
const installScrollGuard = () => {
    if (guardInstalled) return;
    guardInstalled = true;
    window.addEventListener(
        'scroll',
        () => {
            syncGuardPath();
            const y = window.scrollY;
            const onPage = !!document.querySelector('[data-tv-details="1"], [data-tv-person="1"]');
            if (!onPage || document.documentElement.dataset.tv !== '1') return;
            if (y < 1 && lastGoodY > 50 && performance.now() - lastOwnScrollAt > 300) {
                window.scrollTo(0, lastGoodY);
                return;
            }
            lastGoodY = y;
        },
        { passive: true },
    );
};

const glideWindowTo = (to: number) => {
    window.cancelAnimationFrame(glideRaf);
    glideTo = to;
    const from = window.scrollY < 1 && lastGoodY > 50 && performance.now() - lastOwnScrollAt > 300 ? lastGoodY : window.scrollY;
    lastOwnScrollAt = performance.now();
    const dist = to - from;
    if (Math.abs(dist) < 2) return;
    const start = performance.now();
    const ms = Math.max(200, Math.min(380, 150 + Math.abs(dist) * 0.3));
    const step = (now: number) => {
        const t = Math.max(0, Math.min(1, (now - start) / ms)); // rAF timestamps can precede performance.now(): a negative t made the first frame jump backwards
        const eased = 1 - (1 - t) ** 3;
        lastOwnScrollAt = performance.now();
        window.scrollTo(0, from + dist * eased);
        if (t < 1) glideRaf = window.requestAnimationFrame(step);
        else glideRaf = 0;
    };
    glideRaf = window.requestAnimationFrame(step);
};

const scrollEl = (node: HTMLElement, block: ScrollLogicalPosition, behavior: ScrollBehavior | 'css' = 'auto') => {
    if (document.documentElement.dataset.tv === '1' && node.closest('[data-tv-details="1"], [data-tv-person="1"]')) {
        installScrollGuard();
        syncGuardPath();
        try {
            const glitched = !glideRaf && window.scrollY < 1 && lastGoodY > 50 && performance.now() - lastOwnScrollAt > 300;
            if (glitched) window.scrollTo(0, lastGoodY);
            const was = glideRaf ? glideTo : window.scrollY;
            const from = window.scrollY;
            node.scrollIntoView({ inline: 'nearest', block, behavior: 'auto' });
            const to = window.scrollY;
            window.scrollTo(0, from);
            lastOwnScrollAt = performance.now();
            if (Math.abs(to - from) > 1 || Math.abs(was - from) > 1) {
                glideWindowTo(to);
                return;
            }
        } catch {
            /* fall through to the plain scroll */
        }
    }
    try {
        if (behavior === 'css') {
            // Omit behavior so #media-player-scroll's scroll-behavior: smooth applies.
            node.scrollIntoView({ inline: 'nearest', block });
        } else {
            node.scrollIntoView({ inline: 'nearest', block, behavior });
        }
    } catch {
        try {
            node.scrollIntoView(block === 'start');
        } catch {
            /* ignore */
        }
    }
};

/** Vertical row moves must not pan overflow-x rails — that clips the first poster / glow. */
const scrollRowWithoutPanningRails = (
    row: HTMLElement,
    block: ScrollLogicalPosition,
    behavior: ScrollBehavior | 'css' = 'auto',
) => {
    const rails = row.querySelectorAll<HTMLElement>('[data-tv-poster-rail="1"], [data-tv-rail="1"]');
    const prevOverflow: string[] = [];
    const prevScroll: number[] = [];
    rails.forEach((rail) => {
        prevOverflow.push(rail.style.overflowX);
        prevScroll.push(rail.scrollLeft);
        rail.style.overflowX = 'hidden';
    });
    scrollEl(row, block, behavior);
    rails.forEach((rail, i) => {
        rail.style.overflowX = prevOverflow[i] || '';
        // Zoom / scrollIntoView can nudge scrollLeft even while overflow was hidden.
        rail.scrollLeft = prevScroll[i] ?? 0;
    });
};

/** Home: center the focused row so half the previous and next rails peek in view. */
let homePeekRaf = 0;

const clearHomePeekFollowup = () => {
    if (homePeekRaf) {
        window.cancelAnimationFrame(homePeekRaf);
        homePeekRaf = 0;
    }
};

const scrollHomeRowWithPeek = (row: HTMLElement, _dir: 'up' | 'down') => {
    // Rapid Down must not stack smooth scrolls — that is what made home feel broken.
    clearHomePeekFollowup();
    const page = document.getElementById(PLAYER_SCROLL_ID);

    // Balanced insets so block:center leaves half a rail above and below.
    // Unfocused rails rewind separately; this pass only moves the page.
    if (page) {
        const zoom = Math.max(0.01, readDocumentZoom());
        const edge = Math.round(48 / zoom);
        page.style.scrollPaddingTop = `${edge}px`;
        page.style.scrollPaddingBottom = `${edge}px`;
    }

    const frame = () => {
        scrollRowWithoutPanningRails(row, 'center', 'auto');
    };
    frame();
    // One zoom follow-up only (some TV WebViews miss the first pass).
    homePeekRaf = window.requestAnimationFrame(() => {
        homePeekRaf = 0;
        frame();
    });
};

/**
 * Search list only. scrollIntoView on the whole results section overshoots
 * under CSS zoom and parks the list in the empty gap under the keyboard.
 * Move the search scroller by the card's overflow, and skip it when the
 * card is already on screen.
 */
const scrollSearchBodyTo = (el: HTMLElement, body: HTMLElement) => {
    const card = (el.closest('[data-tv-poster-card="1"], [data-tv-poster-btn="1"]') as HTMLElement | null) || el;
    const pad = 16;
    // The poster plus the title / year line under it: a card scrolled to the bottom edge used to hide its caption.
    const cardRect = () => {
        const box = card.getBoundingClientRect();
        const caption = card.nextElementSibling as HTMLElement | null;
        if (!caption) return box;
        const cap = caption.getBoundingClientRect();
        if (cap.height < 2) return box;
        return { top: box.top, bottom: Math.max(box.bottom, cap.bottom), height: Math.max(box.bottom, cap.bottom) - box.top, width: box.width } as DOMRect;
    };
    const fits = () => {
        const bodyBox = body.getBoundingClientRect();
        const cardBox = cardRect();
        if (cardBox.height < 2 && cardBox.width < 2) return true;
        return cardBox.top >= bodyBox.top + 2 && cardBox.bottom <= bodyBox.bottom - 2;
    };
    if (fits()) return;
    const bodyBox = body.getBoundingClientRect();
    const cardBox = cardRect();
    const delta = cardBox.top < bodyBox.top + pad
        ? cardBox.top - (bodyBox.top + pad)
        : cardBox.bottom - (bodyBox.bottom - pad);
    const zoom = Math.max(0.01, readRectZoom());
    const max = Math.max(0, body.scrollHeight - body.clientHeight);
    const next = Math.max(0, Math.min(max, body.scrollTop + delta / zoom));
    const before = body.scrollTop;
    body.scrollTop = next;
    if (Math.abs(body.scrollTop - before) > 1 || fits()) return;

    const page = document.getElementById(PLAYER_SCROLL_ID);
    const prevY = page?.style.overflowY ?? '';
    const prevMargin = card.style.scrollMargin;
    if (page) page.style.overflowY = 'hidden';
    card.style.scrollMargin = '12px';
    try {
        card.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'auto' });
    } catch {
        try { card.scrollIntoView(false); } catch { /* ignore */ }
    }
    card.style.scrollMargin = prevMargin;
    if (page) page.style.overflowY = prevY;
    if (fits()) return;
    const again = body.getBoundingClientRect();
    const cardAgain = cardRect();
    const fix = cardAgain.top < again.top + pad
        ? cardAgain.top - (again.top + pad)
        : cardAgain.bottom - (again.bottom - pad);
    const fixed = Math.max(0, Math.min(max, body.scrollTop + fix / zoom));
    body.scrollTop = fixed;
};

const focusItem = (el: HTMLElement, block: ScrollLogicalPosition = 'nearest', dir?: SpatialDir) => {
    try {
        el.focus({ preventScroll: true });
    } catch {
        el.focus();
    }
    syncPosterFocusAttr();
    const navList = el.closest<HTMLElement>('[data-tv-nav-libraries-scroll="1"]');
    if (navList) {
        keepNavItemVisible(navList, el);
        return;
    }
    const stickyHeader = el.closest<HTMLElement>('[data-tv-sticky-header="1"]');
    if (stickyHeader) {
        scrollEl(stickyHeader, 'start');
        return;
    }
    if (el.closest('[data-tv-search="1"]')) {
        const body = el.closest<HTMLElement>('[data-tv-search-body="1"]');
        // Query and keyboard stay pinned. Vertical moves scroll the list only —
        // panning the row here shoves the first poster under the left edge.
        if (!body) return;
        const rail = el.closest<HTMLElement>('[data-tv-poster-rail="1"]');
        if (rail && (dir === 'left' || dir === 'right')) {
            revealNeighbor(el, dir);
            return;
        }
        if (rail) {
            const first = rail.querySelector<HTMLElement>(TV_ITEM);
            if (first && (first === el || first.contains(el) || el.contains(first))) rail.scrollLeft = 0;
        }
        scrollSearchBodyTo(el, body);
        return;
    }
    const alphaBar = el.closest<HTMLElement>('[data-tv-alpha="1"]');
    if (alphaBar) {
        const barRect = alphaBar.getBoundingClientRect();
        const rect = el.getBoundingClientRect();
        if (rect.top < barRect.top) alphaBar.scrollTop -= barRect.top - rect.top;
        else if (rect.bottom > barRect.bottom) alphaBar.scrollTop += rect.bottom - barRect.bottom;
        return;
    }
    if (isOverlayItem(el)) {
        const page = document.getElementById(PLAYER_SCROLL_ID);
        const frozen = page?.scrollTop ?? 0;
        scrollOverlayOnly(el);
        if (page) page.scrollTop = frozen;
        return;
    }
    if (el.getAttribute('data-tv-music-track') === '1' || el.closest('[data-tv-list="1"]')) {
        scrollEl(el, 'nearest', 'css');
        return;
    }
    // Insights boxes: scroll only as far as the box needs (centering threw the page to the middle),
    // and bring the heading back when the first band is reached.
    const insightsBand = el.closest<HTMLElement>('[data-tv-insights-band]');
    if (insightsBand) {
        if (insightsBand.getAttribute('data-tv-insights-band') === 'first') {
            // scrollTop is a no-op under the TV zoom; scrolling the page's first element into view works.
            const top = el.closest<HTMLElement>('[data-tv-insights-root="1"]');
            if (top) scrollEl(top, 'start', 'css');
        } else {
            scrollEl(insightsBand, 'nearest', 'css');
        }
        return;
    }
    if (isHeaderControl(el)) {
        if (el.closest('[data-tv-details="1"]')) {
            pinTvDetailsTop();
            window.requestAnimationFrame(pinTvDetailsTop);
            if (el.closest('[data-tv-season-pill="1"], .media-details-season-pills')) revealSeasonPill(el);
            return;
        }
        const top = pageTopFor(el);
        if (top) {
            scrollEl(top, 'start');
            return;
        }
    }
    const settingsRoot = el.closest<HTMLElement>('[data-tv-settings="1"]');
    if (settingsRoot) {
        // Any tab, or the first row in the active panel, should pin the page
        // header back into view — not only the very first tab button (Home).
        const onTab = Boolean(el.closest('[data-tv-settings-tabs="1"]'));
        const panel = settingsRoot.querySelector<HTMLElement>('[data-tv-settings-panel="1"]');
        const firstPanel = panel ? focusableTvItems(panel)[0] : null;
        const atSettingsTop = onTab
            || Boolean(firstPanel && (el === firstPanel || firstPanel.contains(el)));
        if (atSettingsTop) {
            const top = settingsRoot.querySelector<HTMLElement>('[data-tv-page-top="1"]') || settingsRoot;
            scrollEl(top, 'start');
            return;
        }
        if (dir === 'up' || dir === 'down') {
            const block = el.closest('[data-tv-settings-actions="1"]') ? 'end' : 'nearest';
            scrollRowWithoutPanningRails(focusedRow(el), block, 'css');
            return;
        }
    }
    const details = Boolean(el.closest('[data-tv-details="1"]'));
    const personPage = Boolean(el.closest('[data-tv-person="1"]'));
    const posterGrid = el.closest<HTMLElement>('[data-tv-poster-grid="1"], .upgrader-poster-grid');
    const posterCard = el.closest<HTMLElement>('[data-tv-poster-card="1"]')
        || (el.getAttribute('data-tv-poster-btn') === '1' ? el.parentElement : null);
    // Insights poster rows and history groups: centre the whole group (heading and posters) so the
    // row above and the row below both peek in and you can see where you are on the page. A group
    // taller than the screen centres the focused line of posters instead.
    if ((dir === 'up' || dir === 'down') && el.closest('[data-tv-insights-root="1"]')) {
        const row = focusedRow(el);
        const group = row.closest<HTMLElement>('section') || row;
        const port = document.getElementById(PLAYER_SCROLL_ID)?.getBoundingClientRect();
        const fitsOnScreen = !port || group.getBoundingClientRect().height <= port.height * 0.7;
        // Same recipe as Home: balanced edge insets so centring leaves a sliver of the rows above
        // and below, and an instant jump (stacked smooth scrolls left the page part-drawn).
        const page = document.getElementById(PLAYER_SCROLL_ID);
        if (page) {
            const edge = Math.round(48 / Math.max(0.01, readDocumentZoom()));
            page.style.scrollPaddingTop = `${edge}px`;
            page.style.scrollPaddingBottom = `${edge}px`;
        }
        const target = fitsOnScreen ? group : (posterCard || el);
        scrollRowWithoutPanningRails(target, 'center', 'auto');
        window.requestAnimationFrame(() => scrollRowWithoutPanningRails(target, 'center', 'auto'));
        return;
    }
    // Wrapping poster grids (actor, library, hub): keep the whole card — art + title —
    // in the safe area. Centering the last row otherwise clips it on the bezel.
    if (posterGrid && posterCard) {
        // Top row of a page-level grid (View more): bring the page title back with it.
        const gridTop = posterGrid.closest<HTMLElement>('[data-tv-grid-top="1"]');
        const firstCard = posterGrid.firstElementChild as HTMLElement | null;
        if (gridTop && firstCard
            && Math.abs(posterCard.getBoundingClientRect().top - firstCard.getBoundingClientRect().top) < 4) {
            scrollEl(gridTop, 'start', 'css');
            return;
        }
        const cardBox = posterCard.getBoundingClientRect();
        const port = document.getElementById(PLAYER_SCROLL_ID)?.getBoundingClientRect();
        const clippedBottom = Boolean(port && cardBox.bottom > port.bottom - 12);
        scrollEl(posterCard, clippedBottom ? 'end' : 'nearest', 'css');
        return;
    }
    // Title pages have a tall hero. Centering the seasons/episodes/cast row
    // chops the poster to a sliver. Park the row at the bottom instead.
    if (dir === 'up' || dir === 'down') {
        const row = focusedRow(el);
        if (!details && isPlayerHomePath() && row) {
            // Stage Home slides its own row column (PlayerTvRowStack); scrolling here would
            // shove the clipped stage boxes under it.
            if (!el.closest('.player-home-stage')) scrollHomeRowWithPeek(row, dir);
            pinTvRailItemToSlot(el);
            return;
        }
        // Person page: hero controls pin the page top; filmography rows scroll
        // the focused row itself (centering a tall decade group would not move).
        if (personPage) {
            if (el.closest('[data-tv-person-hero="1"]')) {
                const top = el.closest<HTMLElement>('[data-tv-page-top="1"]');
                if (top) scrollEl(top, 'start');
                return;
            }
            if (el.closest('[data-tv-poster-rail="1"]') && row) {
                scrollRowWithoutPanningRails(row, 'center', 'auto');
                return;
            }
            scrollEl(el, 'center', 'auto');
            return;
        }
        // Live TV: the billboard stays on screen. Rows marked data-tv-scroll-top keep the page at
        // the top; the rest scroll only as far as needed (centering made the guide jump).
        if (el.closest('[data-tv-live="1"]')) {
            if (el.closest('[data-tv-scroll-top="1"]')) {
                document.getElementById(PLAYER_SCROLL_ID)?.scrollTo({ top: 0 });
            } else if (row) {
                scrollRowWithoutPanningRails(row, 'nearest', 'css');
            }
            revealTvRailItem(el);
            return;
        }
        scrollRowWithoutPanningRails(row, details ? 'end' : 'center', 'css');
        if (el.closest('[data-tv-poster-rail="1"]')) pinTvRailItemToSlot(el);
        else revealTvRailItem(el);
        return;
    }
    // Left/right on a poster/cast rail: revealNeighbor alone. scrollEl + revealNeighbor
    // both pan the same overflow-x scroller and produce the visible rebound.
    if ((dir === 'left' || dir === 'right') && overflowXRailOf(el)) {
        const detailsKind = el.closest('[data-tv-details="1"]')?.getAttribute('data-tv-kind') || '';
        const posterRail = el.closest('[data-tv-poster-rail="1"]');
        // Episode/season hubs already fill the viewport. A vertical scrollIntoView
        // here fights the rail pan under CSS zoom and makes the row hitch.
        if (details && posterRail && detailsKind !== 'episode' && detailsKind !== 'season') {
            scrollRowWithoutPanningRails(focusedRow(el), 'end');
        }
        revealNeighbor(el, dir);
        return;
    }
    if (details && el.closest('[data-tv-row="1"]')) {
        const detailsKind = el.closest('[data-tv-details="1"]')?.getAttribute('data-tv-kind') || '';
        if (detailsKind === 'episode' || detailsKind === 'season') return;
        scrollEl(focusedRow(el), 'end');
        return;
    }
    scrollEl(el, block);
};

let focusedPosterEl: HTMLElement | null = null;

const syncPosterFocusAttr = () => {
    const active = document.activeElement as HTMLElement | null;
    const next = (active?.closest?.(TV_COVER_BTN) as HTMLElement | null)
        || (active?.matches?.(TV_COVER_BTN) ? active : null);
    if (focusedPosterEl && focusedPosterEl !== next) {
        focusedPosterEl.removeAttribute('data-tv-focused');
    }
    if (next && next !== focusedPosterEl) next.setAttribute('data-tv-focused', '1');
    focusedPosterEl = next;
};

const currentPath = () => String(window.location.pathname || '').replace(/\/+$/, '') || '/';

type TvFocusSnapshot = { key: string; railScroll?: number };

const tvFocusByPath = new Map<string, TvFocusSnapshot>();
/** Last focused poster within a home/library rail — restored when re-entering the row. */
const tvRowFocusById = new Map<string, TvFocusSnapshot>();

/** Debounce disk writes while scrubbing; Maps stay current in RAM for restore. */
const TV_FOCUS_PERSIST_MS = 500;
let persistTvFocusTimer = 0;

const flushTvFocusMaps = () => {
    if (typeof window !== 'undefined' && persistTvFocusTimer) {
        window.clearTimeout(persistTvFocusTimer);
        persistTvFocusTimer = 0;
    }
    const byPath: Record<string, TvFocusSnapshot> = {};
    const byRow: Record<string, TvFocusSnapshot> = {};
    tvFocusByPath.forEach((value, key) => { byPath[key] = value; });
    tvRowFocusById.forEach((value, key) => { byRow[key] = value; });
    writePersistedTvFocus({ byPath, byRow });
};

const persistTvFocusMaps = (immediate = false) => {
    if (typeof window === 'undefined') return;
    if (immediate) {
        flushTvFocusMaps();
        return;
    }
    if (persistTvFocusTimer) window.clearTimeout(persistTvFocusTimer);
    persistTvFocusTimer = window.setTimeout(() => {
        persistTvFocusTimer = 0;
        flushTvFocusMaps();
    }, TV_FOCUS_PERSIST_MS);
};

if (typeof window !== 'undefined') {
    const flushOnLeave = () => {
        if (persistTvFocusTimer) flushTvFocusMaps();
    };
    window.addEventListener('pagehide', flushOnLeave);
    document.addEventListener('visibilitychange', () => {
        if (document.visibilityState === 'hidden') flushOnLeave();
    });
}

const hydrateTvFocusMaps = () => {
    if (tvFocusByPath.size || tvRowFocusById.size) return;
    const stored = readPersistedTvFocus();
    Object.entries(stored.byPath || {}).forEach(([path, snap]) => {
        if (snap?.key) tvFocusByPath.set(path, snap);
    });
    Object.entries(stored.byRow || {}).forEach(([rowId, snap]) => {
        if (snap?.key) tvRowFocusById.set(rowId, snap);
    });
};

hydrateTvFocusMaps();

const rowFocusIdOf = (row: HTMLElement | null) => {
    if (!row) return '';
    const named = row.getAttribute('data-tv-row-id');
    if (named) return named;
    const title = row.querySelector('h2, .player-row-header-title')?.textContent?.trim();
    if (title) return `title:${title}`;
    const firstKey = row.querySelector('[data-tv-key]')?.getAttribute('data-tv-key');
    return firstKey ? `key:${firstKey}` : '';
};

export const hasRememberedTvFocus = (path = currentPath()) => Boolean(tvFocusByPath.get(path)?.key);

/** Last remembered poster key for a path (Home restore must prefer this over stale row refs). */
export const peekRememberedTvFocusKey = (path = currentPath()) => (
    String(tvFocusByPath.get(path)?.key || '').trim()
);

export const peekRememberedRowFocusKey = (rowId: string) => (
    String(tvRowFocusById.get(String(rowId || '').trim())?.key || '').trim()
);

/** Drop Home's remembered poster so the next visit starts on the first card of each row. */
export const forgetHomePosterFocus = (rowIds: string[] = []) => {
    let changed = false;
    [PLAYER_APP_BASE, '/', ''].forEach((path) => {
        const id = String(path || '').replace(/\/+$/, '') || '/';
        if (tvFocusByPath.delete(id)) changed = true;
        if (path && path !== id && tvFocusByPath.delete(path)) changed = true;
    });
    const here = currentPath();
    if ((here === PLAYER_APP_BASE || here === '/' || here === '') && tvFocusByPath.delete(here)) {
        changed = true;
    }
    rowIds.forEach((rowId) => {
        const id = String(rowId || '').trim();
        if (!id) return;
        if (tvRowFocusById.delete(id)) changed = true;
        if (!id.startsWith('hub:') && tvRowFocusById.delete(`hub:${id}`)) changed = true;
    });
    if (changed) persistTvFocusMaps(true);
};

/**
 * Opening a page fresh (not coming Back to it): drop what was focused on an earlier visit, so the page lands on
 * its default (Play / Resume, the right episode). The remembered key is persisted, and a stale one (a season or
 * cast card from days ago) stopped the page focusing anything at all.
 */
export const forgetTvFocusFor = (path: string) => {
    const id = String(path || '').replace(/\/+$/, '');
    if (!id || !tvFocusByPath.delete(id)) return;
    persistTvFocusMaps();
};

export const rememberTvFocusKey = (key: string, path = currentPath(), railScroll?: number) => {
    const id = String(key || '').trim();
    if (!id || !path) return;
    const prev = tvFocusByPath.get(path);
    const next: TvFocusSnapshot = {
        key: id,
        railScroll: railScroll ?? (prev?.key === id ? prev.railScroll : undefined),
    };
    if (prev?.key === next.key && prev?.railScroll === next.railScroll) return;
    tvFocusByPath.set(path, next);
    persistTvFocusMaps();
};

const rememberRowFocus = (item: HTMLElement | null) => {
    if (!item) return;
    const row = item.closest<HTMLElement>('[data-tv-row="1"]');
    const rowId = rowFocusIdOf(row);
    const key = tvKeyOf(item);
    if (!rowId || !key) return;
    const rail = item.closest<HTMLElement>('[data-tv-poster-rail="1"]');
    const next: TvFocusSnapshot = { key, railScroll: rail?.scrollLeft };
    const prev = tvRowFocusById.get(rowId);
    if (prev?.key === next.key && prev?.railScroll === next.railScroll) return;
    tvRowFocusById.set(rowId, next);
    persistTvFocusMaps();
};

/**
 * Remembering where focus is reads layout and queries the row. Doing it inside every focus move cost
 * about 13 ms per press on a Fire TV, so it waits until focus rests (and runs at once on Select / Back,
 * or before a navigation captures the spot).
 */
const REMEMBER_FOCUS_DELAY_MS = 140;
let rememberFocusTimer = 0;
let rememberFocusTarget: HTMLElement | null = null;
let rememberFocusPath = '';

export const flushRememberedFocus = () => {
    if (rememberFocusTimer) {
        window.clearTimeout(rememberFocusTimer);
        rememberFocusTimer = 0;
    }
    const el = rememberFocusTarget;
    rememberFocusTarget = null;
    if (!el || !el.isConnected) return;
    const key = tvKeyOf(el);
    if (!key) return;
    const rail = el.closest<HTMLElement>('[data-tv-poster-rail="1"]');
    rememberTvFocusKey(key, rememberFocusPath, rail?.scrollLeft);
    rememberRowFocus(el);
};

const scheduleRememberFocus = (el: HTMLElement) => {
    rememberFocusTarget = el;
    rememberFocusPath = currentPath();
    if (rememberFocusTimer) window.clearTimeout(rememberFocusTimer);
    rememberFocusTimer = window.setTimeout(flushRememberedFocus, REMEMBER_FOCUS_DELAY_MS);
};

// The card the remote is on in the native poster grid (the page has no focused element for it: on Library Browse the
// page's own focus is a tab), so opening a title does not remember the tab instead of the card.
let nativeBrowseKey = '';
export const setNativeBrowseFocusKey = (key: string) => { nativeBrowseKey = key; };

/** Remember the focused poster and horizontal rail scroll before playback or navigation. */
export const captureTvFocusSnapshot = () => {
    flushRememberedFocus();
    if (nativeBrowseKey && document.documentElement.dataset.nativeBrowse === '1') {
        rememberTvFocusKey(nativeBrowseKey, currentPath());
        return;
    }
    const active = document.activeElement as HTMLElement | null;
    const item = active?.closest?.<HTMLElement>(TV_ITEM) || active;
    const key = tvKeyOf(item);
    if (!key) return;
    const rail = item?.closest?.<HTMLElement>('[data-tv-poster-rail="1"]');
    rememberTvFocusKey(key, currentPath(), rail?.scrollLeft);
    rememberRowFocus(item);
};

const tvKeyOf = (el: HTMLElement | null) => {
    if (!el) return '';
    const own = el.getAttribute('data-tv-key');
    if (own) return own;
    return el.closest('[data-tv-key]')?.getAttribute('data-tv-key') || '';
};

const findTvItemByKey = (key: string) => (
    focusableTvItems().find((el) => tvKeyOf(el) === key) || null
);

/** Restore the last focused poster on this page. Retries until the kept-alive home rail has layout. */
export const restoreTvFocus = (): boolean => {
    // Insights always opens on its first box: a remembered poster far down the page threw the view to the middle.
    if (document.querySelector('[data-tv-insights-band]')) return false;
    const snapshot = tvFocusByPath.get(currentPath());
    const key = snapshot?.key;
    if (!key) return false;
    let match = findTvItemByKey(key);
    // Library tabs: come back to the tab this page is on, not whichever tab was last focused.
    if (key.startsWith('library-tab-')) {
        const current = Array.from(document.querySelectorAll<HTMLElement>(
            '[data-tv-library-tabs="1"] [aria-current="page"]',
        )).find((el) => hasLayout(el) && !el.closest('[hidden]'));
        if (current) match = current;
    }
    if (!match) return false;
    focusItem(match, 'center');
    if (match.closest('[data-tv-poster-rail="1"]')) pinTvRailItemToSlot(match);
    else revealTvRailItem(match);
    requestAnimationFrame(syncPosterFocusAttr);
    return true;
};

const focusTvContentWhenReady = (attempts = 40) => {
    if (focusTvContent()) return;
    if (attempts <= 0) return;
    window.setTimeout(() => focusTvContentWhenReady(attempts - 1), 40);
};

export const restoreTvFocusWhenReady = () => {
    if (isPlayerItemPath()) {
        // Episode/season hubs must land on the episode card (orange ring). A stale
        // remembered play:* key — or timing out to Watch before the season list
        // paints — left Continue Watching entries with no focus ring.
        focusSeasonEpisodeWhenReady();
        return;
    }
    if (isPlayerSettingsPath()) {
        // Settings always opens on its first tab (Home), whatever row was focused the last time.
        tvFocusByPath.delete(currentPath());
        focusTvSettingsWhenReady();
        return;
    }
    if ((isPlayerHomePath() || isPlayerLibraryPath()) && hasRememberedTvFocus()) {
        if (restoreTvFocus()) return;
        let attempts = 30;
        const tick = () => {
            if (restoreTvFocus()) return;
            if (attempts-- > 0) {
                window.setTimeout(tick, 40);
                return;
            }
            if (isPlayerHomePath()) focusTvHeroWhenReady();
            else focusTvContent();
        };
        window.setTimeout(tick, 40);
        return;
    }
    if (isPlayerHomePath() && !tvFocusByPath.get(currentPath())?.key) {
        focusTvHeroWhenReady();
        return;
    }
    // Watchlist / Playlists / Collection / Hub / etc. — always land a ring even
    // with no remembered key (first open after side-nav).
    if (!tvFocusByPath.get(currentPath())?.key) {
        focusTvContentWhenReady();
        return;
    }
    if (restoreTvFocus()) return;
    let attempts = 12;
    const tick = () => {
        if (restoreTvFocus()) return;
        if (attempts-- > 0) {
            window.setTimeout(tick, 40);
            return;
        }
        focusTvContent();
    };
    window.setTimeout(tick, 40);
};

const isConfirmKey = (event: KeyboardEvent) => (
    event.key === 'Enter'
    || event.key === ' '
    || event.key === 'NumpadEnter'
    || event.key === 'Select'
    || event.keyCode === 23
);

const dirOfKey = (key: string): SpatialDir | null => {
    if (key === 'ArrowLeft') return 'left';
    if (key === 'ArrowRight') return 'right';
    if (key === 'ArrowUp') return 'up';
    if (key === 'ArrowDown') return 'down';
    return null;
};

/** When moving up/down into another poster row, restore that row's last poster. */
const snapVerticalRowEntry = (from: HTMLElement, el: HTMLElement | null): HTMLElement | null => {
    if (!el) return el;
    const fromRow = from.closest<HTMLElement>('[data-tv-row="1"]');
    const toRow = el.closest<HTMLElement>('[data-tv-row="1"]');
    if (!toRow || toRow === fromRow) return el;

    if (el.getAttribute('data-tv-cast') === '1' || toRow.querySelector('[data-tv-cast="1"]')) {
        const rail = toRow.querySelector<HTMLElement>('[data-tv-poster-rail="1"], [data-tv-rail="1"], .overflow-x-auto');
        if (rail) rail.scrollLeft = 0;
        const items = focusableTvItems(toRow).filter(hasLayout);
        return items[0] || el;
    }

    const fromPosterRail = from.closest('[data-tv-poster-rail="1"]');
    const toPosterRail = toRow.querySelector('[data-tv-poster-rail="1"]');
    if (fromPosterRail && toPosterRail) {
        const rowId = rowFocusIdOf(toRow);
        const saved = rowId ? tvRowFocusById.get(rowId) : null;
        if (saved?.key) {
            const match = focusableTvItems(toRow).find((node) => tvKeyOf(node) === saved.key);
            if (match) {
                // Do not restore railScroll — unfocused rows rewind, then this
                // title jumps into the left slot like official Plex.
                window.requestAnimationFrame(() => pinTvRailItemToSlot(match));
                return match;
            }
        }
        // Keep geometric target (same column) — do not force first poster.
        return el;
    }
    return el;
};

/**
 * Geometric spatial navigation (LRUD): pick the nearest focusable in the pressed
 * direction. Vertical moves never skip a closer row (e.g. Top Cast) just because
 * a later rail lines up with the focused control.
 */
const spatialRootFor = (from: HTMLElement, root?: ParentNode): ParentNode => {
    if (root) return root;
    const row = from.closest('[data-tv-row="1"]');
    const scroller = document.getElementById(PLAYER_SCROLL_ID);
    // Prefer the focused row for horizontal moves; scroll port for vertical so we
    // still see the next rail without scanning the whole document (hidden home).
    return row || scroller || document;
};

const findSpatialTarget = (from: HTMLElement, dir: SpatialDir, root?: ParentNode): HTMLElement | null => {
    const fromRect = from.getBoundingClientRect();
    if (fromRect.width <= 0 && fromRect.height <= 0) return null;
    const searchRoot = dir === 'left' || dir === 'right'
        ? spatialRootFor(from, root)
        : (root || document.getElementById(PLAYER_SCROLL_ID) || document);

    const items: HTMLElement[] = [];
    const rects: DOMRect[] = [];
    for (const el of focusableTvItems(searchRoot)) {
        if (el === from || el.contains(from) || from.contains(el)) continue;
        items.push(el);
        rects.push(el.getBoundingClientRect());
    }
    const index = pickSpatialIndex(fromRect, rects, dir);
    if (index < 0) return null;
    return dir === 'left' || dir === 'right' ? items[index] : snapVerticalRowEntry(from, items[index]);
};

/**
 * Up/down only measures the next few rows. Scanning every poster on the page
 * forces layout on each D-pad press, which stalls Fire Stick WebView.
 */
const nearestVerticalRow = (from: HTMLElement, dir: 'up' | 'down'): HTMLElement | null => {
    const scroller = document.getElementById(PLAYER_SCROLL_ID);
    if (!scroller || !scroller.contains(from)) return null;
    const fromRect = from.getBoundingClientRect();
    const rows = Array.from(scroller.querySelectorAll<HTMLElement>('[data-tv-row="1"]'))
        .filter((row) => !row.contains(from));
    const order = rankRowsInDirection(fromRect, rows.map((row) => row.getBoundingClientRect()), dir);
    for (const i of order) {
        const hit = findSpatialTarget(from, dir, rows[i]);
        if (hit) return hit;
    }
    return null;
};

let lastBrowsePoster: HTMLElement | null = null;
/** The native Browse grid leaves for the filters / A–Z bar: Left from the bar comes back to this card. */
export const setTvBrowseReturnPoster = (poster: HTMLElement | null) => {
    lastBrowsePoster = poster;
};
let browseColCache = { count: 0, cols: 0 };

const browseAbsIndex = (el: HTMLElement) => {
    const raw = el.closest('[data-browse-index]')?.getAttribute('data-browse-index');
    const index = raw != null ? Number(raw) : NaN;
    return Number.isFinite(index) ? index : null;
};

/** Column count from the first painted row. Cached until the poster count changes. */
const browseColumnCount = (grid: HTMLElement) => {
    const cards = grid.querySelectorAll<HTMLElement>('[data-browse-index]');
    if (cards.length > 0 && cards.length === browseColCache.count && browseColCache.cols > 0) {
        return browseColCache.cols;
    }
    let cols = 1;
    if (cards.length > 1) {
        const top = cards[0].offsetTop;
        for (let i = 1; i < cards.length; i += 1) {
            if (Math.abs(cards[i].offsetTop - top) > 2) break;
            cols += 1;
        }
    }
    browseColCache = { count: cards.length, cols };
    return cols;
};

const browsePosterAt = (grid: HTMLElement, abs: number) => {
    const card = grid.querySelector<HTMLElement>(`[data-browse-index="${abs}"]`);
    const button = card?.querySelector<HTMLElement>(TV_POSTER_BTN) || null;
    return button && hasLayout(button) ? button : null;
};

const searchKeyAt = (row: number, col: number): HTMLElement | null => {
    const el = document.querySelector<HTMLElement>(
        `[data-tv-search-pad="1"] [data-search-row="${row}"][data-search-col="${col}"]`,
    );
    return el && hasLayout(el) ? el : null;
};

const searchRowLength = (row: number) => (
    Array.from(document.querySelectorAll<HTMLElement>(`[data-tv-search-pad="1"] [data-search-row="${row}"]`))
        .filter(hasLayout).length
);

const nearestSearchKey = (row: number, col: number): HTMLElement | null => {
    const count = searchRowLength(row);
    if (!count) return null;
    return searchKeyAt(row, Math.max(0, Math.min(col, count - 1)));
};

/** The key you left the keyboard from: Left / Back out of the right panel return to it. */
let lastSearchKey: HTMLElement | null = null;

const searchKeyToReturnTo = (): HTMLElement | null => {
    if (lastSearchKey && lastSearchKey.isConnected && hasLayout(lastSearchKey)) return lastSearchKey;
    return searchKeyAt(0, 0);
};

const searchPanel = () => document.querySelector<HTMLElement>('[data-tv-search-body="1"]');

/** Right from the keyboard: the panel item level with the key, else the panel's first item. */
const searchPanelEntry = (from: HTMLElement): HTMLElement | null => {
    const panel = searchPanel();
    if (!panel) return null;
    return findSpatialTarget(from, 'right', panel) || focusableTvItems(panel)[0] || null;
};

type SearchPlanStep = ReturnType<typeof searchFocusPlan>[number];

/** First target in a tvSpatial search plan that is on screen. */
const resolveSearchPlan = (plan: SearchPlanStep[], self: HTMLElement): HTMLElement | null => {
    for (const step of plan) {
        if (step.kind === 'none') return null;
        if (step.kind === 'self') return self;
        let hit: HTMLElement | null | undefined = null;
        if (step.kind === 'key') hit = searchKeyAt(step.row, step.col) || nearestSearchKey(step.row, step.col);
        else if (step.kind === 'panel') hit = searchPanelEntry(self);
        if (hit) return hit;
    }
    return null;
};

/**
 * TV search: keyboard on the left, history / results panel on the right.
 * undefined = focus is not in TV search.
 */
const searchKeyboardStep = (current: HTMLElement, dir: SpatialDir): HTMLElement | null | undefined => {
    const screen = current.closest<HTMLElement>('[data-tv-search="1"]')
        || document.querySelector<HTMLElement>('[data-tv-search="1"]');
    if (!screen || !hasLayout(screen) || !current.closest('[data-tv-search="1"]')) return undefined;

    const key = current.closest<HTMLElement>('[data-tv-search-key]');
    if (key) {
        lastSearchKey = key;
        const row = Number(key.getAttribute('data-search-row') || '0');
        const col = Number(key.getAttribute('data-search-col') || '0');
        return resolveSearchPlan(searchFocusPlan({ row, col }, dir), key);
    }

    const body = current.closest<HTMLElement>('[data-tv-search-body="1"]')
        || current.closest<HTMLElement>('[data-tv-search-results="1"]');
    if (body) {
        const grid = current.closest<HTMLElement>('[data-tv-poster-grid="1"]');
        if (grid && (dir === 'left' || dir === 'right')) {
            const items = focusableTvItems(grid);
            const idx = items.findIndex((el) => el === current || el.contains(current));
            if (idx >= 0) {
                if (dir === 'right') return items[idx + 1] || current;
                return idx > 0 ? items[idx - 1] : null;
            }
        }
        const next = findSpatialTarget(current, dir, body);
        // Left off the panel's edge goes back to the keyboard, not the nav.
        if (dir === 'left' && !next) return searchKeyToReturnTo() || current;
        return next || current;
    }
    return undefined;
};

/** Browse up/down stays inside the poster window. The letter bar is its own column. */
const browseGridStep = (current: HTMLElement, dir: SpatialDir): HTMLElement | null | undefined => {
    const alpha = current.closest<HTMLElement>('[data-tv-alpha="1"]');
    const grid = current.closest<HTMLElement>('[data-tv-browse-grid="1"]')
        || document.querySelector<HTMLElement>('[data-tv-browse-grid="1"]');
    if (current.closest('[data-tv-browse-grid="1"]')) lastBrowsePoster = current;
    if (!alpha && !current.closest('[data-tv-browse-grid="1"]')) return undefined;

    const filterButton = () => {
        const filters = document.querySelector<HTMLElement>('[data-tv-library-filters="1"]');
        return filters ? focusableTvItems(filters)[0] || null : null;
    };
    const nearestLetter = (from: HTMLElement) => {
        const bar = document.querySelector<HTMLElement>('[data-tv-alpha="1"]');
        const letters = bar ? focusableTvItems(bar) : [];
        if (!letters.length) return null;
        const mid = from.getBoundingClientRect().top + from.getBoundingClientRect().height / 2;
        return letters[nearestByMiddleY(mid, letters.map((el) => el.getBoundingClientRect()))];
    };

    if (alpha) {
        const items = focusableTvItems(alpha);
        const idx = items.findIndex((el) => el === current || el.contains(current));
        if (dir === 'up') {
            // "All" is the top of the bar: nothing above it, so the remote stays on it.
            return idx > 0 ? items[idx - 1] : current;
        }
        if (dir === 'down') return idx >= 0 && idx < items.length - 1 ? items[idx + 1] : current;
        if (dir === 'right') return current;
        if (lastBrowsePoster && lastBrowsePoster.isConnected && hasLayout(lastBrowsePoster)) return lastBrowsePoster;
        const posters = grid ? Array.from(grid.querySelectorAll<HTMLElement>(TV_POSTER_BTN)).filter(hasLayout) : [];
        return posters[0] || null;
    }

    if (!grid) return undefined;
    const absIndex = browseAbsIndex(current);
    const cols = browseColumnCount(grid);
    if (absIndex != null && cols > 0) {
        const absStart = Number(grid.getAttribute('data-browse-abs-start') || '0');
        const move = browseGridMove(absIndex, cols, dir, absStart);
        if (move.type === 'none') return null;
        if (move.type === 'letter') return nearestLetter(current);
        if (move.type === 'before') {
            window.dispatchEvent(new Event('smp-browse-need-before'));
            return current;
        }
        if (move.type === 'above') return filterButton() || libraryTabForFocus() || null;
        const poster = browsePosterAt(grid, move.index);
        if (poster) return poster;
        if (move.fallback === 'letter') return nearestLetter(current);
        if (move.fallback === 'stay') return current;
        if (move.fallback === 'load') {
            // Next row is not mounted yet. Fetch it and stay put until it exists.
            requestBrowseFocusAbs(move.index);
            return current;
        }
        return null;
    }
    if (dir === 'up' || dir === 'down') {
        const next = findSpatialTarget(current, dir, grid);
        if (next) return next;
        if (dir === 'up') return filterButton() || libraryTabForFocus() || null;
        return current;
    }
    const next = findSpatialTarget(current, dir, grid);
    if (next) return next;
    if (dir === 'right') return nearestLetter(current);
    return null;
};

const isNavOpen = () => document.documentElement?.dataset?.tvNavOpen === '1';

const openSideNav = (from?: HTMLElement | null) => {
    const key = tvKeyOf(from || null);
    if (key) rememberTvFocusKey(key);
    setNavOpen(true);
    window.setTimeout(focusNavItem, 50);
};

/** The native Home hands Left-from-the-first-poster to the web sidebar. */
export const openTvSideNav = () => openSideNav(null);

const setNavOpen = (open: boolean) => {
    try {
        if (open) document.documentElement.dataset.tvNavOpen = '1';
        else delete document.documentElement.dataset.tvNavOpen;
    } catch {
        /* ignore */
    }
    window.dispatchEvent(new CustomEvent(PLAYER_TV_NAV_EVENT, { detail: { action: open ? 'open' : 'close' } }));
};

const focusNavItem = (attempt = 0) => {
    const root = document.querySelector(TV_NAV_ROOT);
    const items = root
        ? Array.from(root.querySelectorAll<HTMLElement>(TV_NAV_ITEM))
        : [];
    const target = items.find((el) => el.getAttribute('data-tv-nav-active') === '1') || items[0];
    if (!target) {
        if (attempt < 12) window.setTimeout(() => focusNavItem(attempt + 1), 40);
        return;
    }
    target.tabIndex = 0;
    try {
        target.focus({ preventScroll: true });
    } catch {
        target.focus();
    }
    if (document.activeElement !== target && attempt < 12) {
        window.setTimeout(() => focusNavItem(attempt + 1), 40);
    }
};

const TV_HOLD_BTN = '[data-tv-poster-btn="1"], [data-tv-season-poster-btn="1"], [data-tv-episode-btn="1"], [data-tv-extra-btn="1"], [data-tv-home-hero="1"]';

const posterButtonOf = (node: EventTarget | null) => {
    const el = node as HTMLElement | null;
    if (!el?.closest) return null;
    const poster = el.closest<HTMLElement>(TV_HOLD_BTN);
    return poster && hasLayout(poster) ? poster : null;
};

const openPosterMenu = (poster: HTMLElement) => {
    const ratingKey = poster.getAttribute('data-tv-key') || '';
    if (!ratingKey || ratingKey.startsWith('view-more:')) return false;
    const detail = { ratingKey, poster, handled: false };
    window.dispatchEvent(new CustomEvent('smp-tv-poster-menu', { detail }));
    return detail.handled;
};

/** Deliberate hold — short Select must open the title, never the context menu. */
const POSTER_LONG_PRESS_MS = 700;

/** Land on the remembered poster, or the first one in this library. */
export const focusFirstPoster = (root: ParentNode = document) => {
    if (hasRememberedTvFocus() && restoreTvFocus()) return true;
    const poster = Array.from(root.querySelectorAll<HTMLElement>(TV_POSTER_BTN)).find(hasLayout);
    if (!poster) return false;
    focusItem(poster, 'center');
    requestAnimationFrame(syncPosterFocusAttr);
    return true;
};

/** Leave the side nav without jumping the page — same row you were on. */
const leaveNavToContent = () => {
    setNavOpen(false);
    window.setTimeout(() => {
        if (restoreTvFocus()) return;
        focusTvContent();
    }, 40);
};

/** Focus last remembered poster, else the first content control. */
/**
 * Focus the best target on screen. True when it landed on real content; the search box /
 * first-item fallbacks report false so focusTvContentWhenReady keeps trying for content.
 */
export const focusTvContent = (): boolean => {
    if (isAuthScreen()) {
        const active = document.activeElement as HTMLElement | null;
        if (active && (active.tagName === 'INPUT' || active.tagName === 'TEXTAREA') && active.closest(TV_AUTH)) {
            return true;
        }
        const items = focusableTvItems();
        const action = items.find((el) => el.getAttribute('data-tv-action') === '1');
        const target = action || items[0];
        if (target) {
            focusItem(target, 'nearest');
            return true;
        }
    }
    if (isPlayerSettingsPath() && focusTvSettings()) return true;
    if (restoreTvFocus()) return true;
    if (isPlayerItemPath() && focusFirstSeasonEpisode()) return true;
    if (isPlayerItemPath() && focusTvPlayButton()) return true;
    if (isPlayerHomePath() && focusTvHero()) return true;
    const library = document.querySelector<HTMLElement>('[data-tv-library="1"]');
    if (library && hasLayout(library)) {
        const poster = Array.from(library.querySelectorAll<HTMLElement>(TV_POSTER_BTN)).find(hasLayout);
        if (poster) {
            focusItem(poster, 'center');
            requestAnimationFrame(syncPosterFocusAttr);
            return true;
        }
    }
    // Insights opens on its first box, not on whichever poster rail happens to lie lowest.
    const insightsFirst = document.querySelector<HTMLElement>('[data-tv-insights-band="first"]');
    if (insightsFirst && hasLayout(insightsFirst)) {
        const first = focusableTvItems(insightsFirst)[0];
        if (first) {
            focusItem(first, 'nearest');
            return true;
        }
    }
    const rails = visibleContentRails();
    if (rails.length) {
        const items = focusableTvItems(rails[0]);
        if (items[0]) {
            focusItem(items[0], 'center');
            requestAnimationFrame(syncPosterFocusAttr);
            return true;
        }
    }
    const poster = Array.from(document.querySelectorAll<HTMLElement>(TV_POSTER_BTN)).find(hasLayout);
    if (poster) {
        focusItem(poster, 'center');
        requestAnimationFrame(syncPosterFocusAttr);
        return true;
    }
    const search = document.getElementById('media-player-search') as HTMLElement | null;
    if (search && hasLayout(search)) {
        search.focus();
        return false;
    }
    const fallback = focusableTvItems()[0];
    if (fallback) focusItem(fallback, 'nearest');
    return false;
};

const isPlayerHomePath = () => {
    const raw = String(window.location.pathname || '').replace(/\/+$/, '') || '/';
    return raw === PLAYER_APP_BASE || raw === '/' || raw === '';
};

const isPlayerLibraryPath = () => /\/library\/[^/]+/.test(currentPath());

/** Library Recommended / Browse / Collections — not a collection/hub child page. */
const isPlayerLibraryScreenPath = () => (
    /\/library\/[^/]+(?:\/(?:home|browse|collections))?$/.test(currentPath())
);

/** Home keeps a hidden stage mounted under Library — never target that one. */
export const visibleHomeStage = (): HTMLElement | null => (
    Array.from(document.querySelectorAll<HTMLElement>('.player-home-stage')).find((el) => (
        !el.closest('[hidden]')
    )) || null
);

const visibleStageRail = (): HTMLElement | null => (
    visibleHomeStage()?.querySelector<HTMLElement>('.player-home-stage-rail') || null
);

/** First focusable poster in the visible stage rail. */
const visibleStagePoster = (): HTMLElement | null => {
    const rail = visibleStageRail();
    if (!rail) return null;
    return Array.from(rail.querySelectorAll<HTMLElement>('[data-tv-poster-btn="1"]'))
        .find((el) => hasLayout(el) && !el.closest('[inert]'))
        || null;
};

const isPlayerItemPath = () => /\/item\/[^/]+/.test(currentPath());

const isPlayerSettingsPath = () => /\/settings$/.test(currentPath());

/** Vertical lists (album tracks) must walk every item before the next hub row. */
const listStep = (current: HTMLElement, dir: SpatialDir): HTMLElement | null => {
    if (dir !== 'up' && dir !== 'down') return null;
    const list = current.closest<HTMLElement>('[data-tv-list="1"]');
    if (!list) return null;
    // Side buttons in a list row (a track's heart) are not list stops: Up / Down walks the rows themselves.
    if (current.closest('[data-tv-list-skip="1"]')) return null;
    const items = focusableTvItems(list).filter((el) => !el.closest('[data-tv-list-skip="1"]'));
    const idx = items.findIndex((el) => el === current || el.contains(current));
    if (idx < 0) return null;
    return (dir === 'down' ? items[idx + 1] : items[idx - 1]) || null;
};

/** Up with nothing above lands on the now-playing widget (music playing in the background), when there is one. */
let beforeWidget: HTMLElement | null = null;
const nowPlayingStep = (current: HTMLElement): HTMLElement | null => {
    const root = document.querySelector<HTMLElement>('[data-np-root="1"]');
    if (!root || root.contains(current)) return null;
    const card = root.querySelector<HTMLElement>('[data-np="open"]');
    if (card) beforeWidget = current;
    return card;
};

/** Down from the now-playing widget: back where Up came from, else the page's first item. */
const leaveWidgetDown = (): HTMLElement | null => {
    if (beforeWidget?.isConnected && hasLayout(beforeWidget)) return beforeWidget;
    const page = document.getElementById(PLAYER_SCROLL_ID);
    return page ? focusableTvItems(page)[0] || null : null;
};

/** Settings tabs sit in a row. Down enters that section; Down from the last option lands on Save. */
const settingsStep = (current: HTMLElement, dir: SpatialDir): HTMLElement | null => {
    if (dir !== 'up' && dir !== 'down') return null;
    const root = current.closest<HTMLElement>('[data-tv-settings="1"]');
    if (!root) return null;
    const onTab = Boolean(current.closest('[data-tv-settings-tabs="1"]'));
    const panel = root.querySelector<HTMLElement>('[data-tv-settings-panel="1"]');
    const panelItems = panel ? focusableTvItems(panel) : [];
    if (onTab) {
        // Up / Down walk the tab list (Right enters the page, handled by the spatial step).
        const tabs = Array.from(root.querySelectorAll<HTMLElement>('[data-tv-settings-tabs="1"] [data-tv-item="1"]'));
        const at = tabs.findIndex((el) => el === current || el.contains(current));
        if (at < 0) return null;
        return tabs[at + (dir === 'down' ? 1 : -1)] || null;
    }
    if (dir === 'up' && panelItems[0] && (current === panelItems[0] || panelItems[0].contains(current))) {
        const tabs = root.querySelector<HTMLElement>('[data-tv-settings-tabs="1"]');
        return tabs?.querySelector<HTMLElement>('[aria-current="page"]')
            || tabs?.querySelector<HTMLElement>('[data-tv-item="1"]')
            || null;
    }
    const items = focusableTvItems(root);
    const idx = items.findIndex((el) => el === current || el.contains(current));
    if (idx < 0) return null;
    const onActions = Boolean(current.closest('[data-tv-settings-actions="1"]'));
    if (dir === 'down') {
        if (onActions) return null;
        const next = items[idx + 1];
        if (!next) return null;
        if (next.closest('[data-tv-settings-actions="1"]')) {
            return root.querySelector<HTMLElement>('[data-tv-settings-save="1"]') || next;
        }
        return next;
    }
    if (onActions) {
        const firstAction = items.findIndex((el) => el.closest('[data-tv-settings-actions="1"]'));
        return firstAction > 0 ? items[firstAction - 1] : null;
    }
    return items[idx - 1] || null;
};

const focusTvSettings = (): boolean => {
    const root = document.querySelector<HTMLElement>('[data-tv-settings="1"]');
    // The Home tab, always (not whichever control happens to come first in the page).
    const first = root?.querySelector<HTMLElement>('[data-tv-key="settings-tab-home"]')
        || root?.querySelector<HTMLElement>('[data-tv-item="1"]');
    if (!root || !first || !hasLayout(first)) return false;
    const top = root.querySelector<HTMLElement>('[data-tv-page-top="1"]') || root;
    scrollEl(top, 'start');
    try {
        first.focus({ preventScroll: true });
    } catch {
        first.focus();
    }
    return true;
};

const focusTvSettingsWhenReady = () => {
    if (focusTvSettings()) return;
    let attempts = 24;
    const tick = () => {
        if (!isPlayerSettingsPath() || focusTvSettings() || attempts-- <= 0) return;
        window.setTimeout(tick, 40);
    };
    window.setTimeout(tick, 40);
};

/**
 * Season and episode hubs open on the episode row. Prefer the page episode
 * (Continue Watching / deep link), then the spotlight card, then the first.
 */
const focusFirstSeasonEpisode = (): boolean => {
    const details = document.querySelector<HTMLElement>('[data-tv-details="1"]');
    const kind = details?.getAttribute('data-tv-kind') || '';
    if (!details || (kind !== 'season' && kind !== 'episode')) return false;
    const wanted = itemPathKey() || details.getAttribute('data-tv-rating') || '';
    const byKey = wanted
        ? details.querySelector<HTMLElement>(
            `[data-tv-episode-btn="1"][data-tv-key="${CSS.escape(wanted)}"]`,
        )
        : null;
    const current = details.querySelector<HTMLElement>(
        '.media-details-episode-card.is-current [data-tv-episode-btn="1"]',
    );
    const episode = (byKey && hasLayout(byKey))
        ? byKey
        : (current && hasLayout(current))
            ? current
            : Array.from(details.querySelectorAll<HTMLElement>('[data-tv-episode-btn="1"]')).find(hasLayout);
    if (!episode) return false;
    const rail = episode.closest<HTMLElement>('[data-tv-poster-rail="1"]');
    if (rail && !(byKey && hasLayout(byKey)) && !(current && hasLayout(current))) {
        rail.scrollLeft = 0;
    }
    // focusItem sets data-tv-focused (orange ring requires focused + :focus).
    focusItem(episode, 'nearest');
    panEpisodeRail(episode);
    window.requestAnimationFrame(() => {
        if (document.activeElement !== episode) {
            try {
                episode.focus({ preventScroll: true });
            } catch {
                episode.focus();
            }
        }
        syncPosterFocusAttr();
        panEpisodeRail(episode);
    });
    // Season list paint / hub meta swap can steal focus a beat later — re-assert.
    window.setTimeout(() => {
        if (!details.isConnected) return;
        if (document.activeElement === episode && episode.getAttribute('data-tv-focused') === '1') return;
        if (!hasLayout(episode)) return;
        focusItem(episode, 'nearest');
        syncPosterFocusAttr();
        panEpisodeRail(episode);
    }, 120);
    const row = episode.closest<HTMLElement>('[data-tv-row="1"]');
    const port = document.getElementById(PLAYER_SCROLL_ID)?.getBoundingClientRect();
    const box = episode.getBoundingClientRect();
    const low = Boolean(port && box.top > port.top + port.height * 0.55);
    const offscreen = Boolean(port && (box.bottom > port.bottom - 8 || box.top < port.top + 8 || low));
    if (row && offscreen) scrollRowWithoutPanningRails(row, 'end');
    return document.activeElement === episode || episode.contains(document.activeElement);
};

/** The hidden web card behind a native episode rail card. */
export const nativeEpisodeCardOf = (key: string): HTMLElement | null => {
    if (!key) return null;
    return document.querySelector<HTMLElement>(
        `[data-tv-details="1"] [data-tv-episode-btn="1"][data-tv-key="${CSS.escape(key)}"]`,
    );
};

/**
 * The native episode rail moved to this episode: mirror it on the hidden web card (DOM focus, focus marker,
 * remembered spot) without the pan / scroll work, which the native rail already did.
 */
export const mirrorNativeEpisodeFocus = (key: string): HTMLElement | null => {
    const el = nativeEpisodeCardOf(key);
    if (!el) return null;
    if (document.activeElement !== el) {
        try {
            el.focus({ preventScroll: true });
        } catch {
            el.focus();
        }
    }
    syncPosterFocusAttr();
    rememberTvFocusKey(key);
    rememberRowFocus(el);
    return el;
};

/** A native details rail (cast / related) moved to this card: mirror it on the hidden web card. */
export const mirrorNativeCardFocus = (el: HTMLElement | null): HTMLElement | null => {
    if (!el) return null;
    if (document.activeElement !== el) {
        try {
            el.focus({ preventScroll: true });
        } catch {
            el.focus();
        }
    }
    syncPosterFocusAttr();
    const key = el.getAttribute('data-tv-key') || '';
    if (key) rememberTvFocusKey(key);
    rememberRowFocus(el);
    return el;
};

const isEpisodeTwin = (el: HTMLElement) => el.matches('[data-tv-episode-btn="1"]') && document.documentElement.dataset.nativeEps === '1';
const isSeasonTabTwin = (el: HTMLElement) => el.matches('[data-tv-season-pill="1"][data-tv-key]') && document.documentElement.dataset.nativeTabs === '1';
const isNativeTwin = (el: HTMLElement) => Boolean(el.closest('[data-native-rail]') || el.matches('[data-tv-action="1"][data-tv-key]') || isEpisodeTwin(el) || isSeasonTabTwin(el));

/**
 * Title page, native Up / Down between the buttons and the cast / related rails. The page would normally take the remote,
 * mirror focus, run the key through its navigation and hand the remote back (~200ms, with the focus blinking). When the row
 * above / below is made only of native twins the step is obvious, so work it out here: the nearest row, and in it the card
 * closest to where the remote was. Anything else (header controls, season pills, web-only rows) returns null for the old path.
 */
let verticalUntil = 0;
/** A native Up / Down is being answered by the page: its transient focus (the WebView focusing its first element) must not be handed back to native. */
export const markNativeVertical = (ms = 700) => { verticalUntil = Date.now() + ms; };
export const nativeVerticalActive = () => Date.now() < verticalUntil;
/**
 * Web focus can land on a hidden twin while a native Up / Down is still being answered; that focusin is (rightly) ignored, but
 * if the focus is still sitting on that twin once the window is over, nothing native has it (an invisible button the next key
 * has to climb out of). Run the handler again then.
 */
export const recheckTwinFocus = (target: HTMLElement | null, until: number, again: (event: FocusEvent) => void) => {
    if (!target) return;
    const wait = Math.max(0, Math.max(until, verticalUntil) - Date.now()) + 60;
    window.setTimeout(() => {
        if (!target.isConnected || document.activeElement !== target) return;
        again({ target } as unknown as FocusEvent);
    }, wait);
};

export type VerticalStep = { el: HTMLElement | null; native: boolean };
export const nativeVerticalTarget = (from: HTMLElement, dir: string): VerticalStep | null => {
    if (dir !== 'up' && dir !== 'down') return null;
    // Title pages, and the search results (their rows are native rails too: stepping straight to the next row skips the
    // slow page round trip that made Down feel laggy there).
    const details = from.closest<HTMLElement>('[data-tv-details="1"]')
        || from.closest<HTMLElement>('[data-tv-search-body="1"]');
    if (!details) return null;
    // Season / episode hubs: the page has explicit rules here (Watch sits under the episode rail by CSS order), so follow them.
    const kind = details.getAttribute('data-tv-kind') || '';
    if (kind === 'episode' || kind === 'season') {
        const onEpisode = from.matches('[data-tv-episode-btn="1"]');
        const onActions = Boolean(from.closest('[data-tv-action-row="1"]'));
        if (onEpisode && dir === 'down') {
            const play = detailsPlayButton(details);
            return play && hasLayout(play) ? { el: play, native: isNativeTwin(play) } : null;
        }
        if (onEpisode && dir === 'up') {
            // Any episode: Up goes to the season tabs (the season being shown), never a neighbour row or nowhere.
            const pill = detailsSeasonPill(details);
            return pill ? { el: pill, native: isNativeTwin(pill) } : null;
        }
        if (onActions && dir === 'up') {
            const episode = detailsSpotlightEpisode(details);
            return episode ? { el: episode, native: isNativeTwin(episode) } : null;
        }
    }
    const fr = from.getBoundingClientRect();
    const fx = fr.left + fr.width / 2;
    const items = focusableTvItems(details).filter((el) => el !== from && !from.contains(el) && !el.contains(from));
    const rows = items
        .map((el) => ({ el, r: el.getBoundingClientRect() }))
        .filter(({ r }) => r.width > 0 && r.height > 0 && (dir === 'down' ? r.top >= fr.bottom - 4 : r.bottom <= fr.top + 4));
    // Nothing above / below: the key only lets the page settle (Up from the buttons brings it back to the top).
    if (!rows.length) return { el: null, native: true };
    const edge = dir === 'down' ? Math.min(...rows.map(({ r }) => r.top)) : Math.max(...rows.map(({ r }) => r.bottom));
    const near = rows.filter(({ r }) => (dir === 'down' ? r.top - edge < 24 : edge - r.bottom < 24));
    if (!near.length || near.some(({ el }) => !isNativeTwin(el) && (isHeaderControl(el) || el.hasAttribute('data-tv-season-pill')))) return null;
    const onScreen = near.filter(({ r }) => r.right > 0 && r.left < window.innerWidth);
    const pool = onScreen.length ? onScreen : near;
    pool.sort((a, b) => Math.abs(a.r.left + a.r.width / 2 - fx) - Math.abs(b.r.left + b.r.width / 2 - fx));
    return { el: pool[0].el, native: isNativeTwin(pool[0].el) };
};

/** Release the remote to the page, then keep the wanted twin focused while the WebView settles (it focuses its first element). */
export const focusTwinAfterRelease = (el: HTMLElement, dir: string) => {
    focusNativeVerticalTarget(el, dir);
    [40, 100, 180].forEach((ms) => window.setTimeout(() => {
        if (!el.isConnected || document.activeElement === el) return;
        try { el.focus({ preventScroll: true }); } catch { /* ignore */ }
        syncPosterFocusAttr();
    }, ms));
};

/** The key native knows a twin by (`<railId>~<key>` for a rail card, `actions~<key>` for a button). */
export const nativeKeyOfTwin = (el: HTMLElement): string => {
    const key = el.getAttribute('data-tv-key') || '';
    if (!key) return '';
    const rail = el.closest<HTMLElement>('[data-native-rail]');
    if (rail) return `${rail.getAttribute('data-native-rail') || ''}~${key}`;
    if (isEpisodeTwin(el)) return `episode~${key}`;
    if (isSeasonTabTwin(el)) return `tabs~${key}`;
    return el.matches('[data-tv-action="1"][data-tv-key]') ? `actions~${key}` : '';
};

/** Hand the remote to the native view that draws this twin. */
export const giveTwinToNative = (el: HTMLElement) => {
    const nativeKey = nativeKeyOfTwin(el);
    if (!nativeKey) return;
    if (nativeKey.startsWith('episode~')) void nativeRailFocus(nativeKey.slice('episode~'.length));
    else void nativeDetailRailFocus(nativeKey);
};

/**
 * A native view's Up / Down on a title page (the railVertical event). Steps straight to the row the page would reach: another native
 * row keeps the remote native; a web row gets the remote. False when the page must run the key itself (the caller's old path).
 */
export const answerNativeVertical = (from: HTMLElement, dir: string, stay: () => void): boolean => {
    const step = nativeVerticalTarget(from, dir);
    if (!step || tvOverlayRoot() || document.documentElement.getAttribute('data-tv-nav-open') === '1') return false;
    markNativeVertical();
    if (!step.el) {
        if (dir === 'up') {
            // Already at the top with music playing: the now-playing widget is the last stop going Up.
            const top = pageTopFor(from);
            const atTop = !top || top.getBoundingClientRect().top >= -4;
            const widget = atTop ? nowPlayingStep(from) : null;
            if (widget) {
                void nativeHomeReleaseFocus().then(() => focusItem(widget, 'nearest', 'up'));
                return true;
            }
            // Nothing that way: stay put (Up from the buttons brings the page back to the top).
            scrollDetailsToTop(from);
        }
        stay();
        return true;
    }
    const target = step.el;
    if (step.native && nativeKeyOfTwin(target)) {
        focusNativeVerticalTarget(target, dir);
        giveTwinToNative(target);
    } else {
        // The WebView may focus its first element when it takes the remote: focus the target after that.
        void nativeHomeReleaseFocus().then(() => focusTwinAfterRelease(target, dir));
    }
    return true;
};

/** Up from the buttons with nothing above: bring the page back to the top, the way the page's own Up does. */
export const scrollDetailsToTop = (from: HTMLElement) => {
    const top = pageTopFor(from);
    if (top) scrollEl(top, 'start');
};

/** Focus the twin the page would have reached, scrolling the way its own Up / Down does. */
export const focusNativeVerticalTarget = (el: HTMLElement, dir: string) => {
    focusItem(el, 'nearest', dir as SpatialDir);
    rememberRowFocus(el);
    const key = el.getAttribute('data-tv-key') || '';
    if (key) rememberTvFocusKey(key);
};

const itemPathKey = () => {
    const match = currentPath().match(/\/item\/([^/]+)/);
    if (!match) return '';
    try { return decodeURIComponent(match[1]); } catch { return match[1]; }
};

export const focusSeasonEpisodeWhenReady = () => {
    let attempts = 100;
    const tick = () => {
        const details = document.querySelector<HTMLElement>('[data-tv-details="1"]');
        const kind = details?.getAttribute('data-tv-kind') || '';
        const shown = details?.getAttribute('data-tv-rating') || '';
        const wanted = itemPathKey();
        const pageReady = Boolean(details && wanted && shown === wanted);
        if (!pageReady) {
            if (attempts-- > 0) window.setTimeout(tick, 40);
            return;
        }
        if (kind === 'season' || kind === 'episode') {
            if (focusFirstSeasonEpisode()) return;
            if (attempts-- > 0) window.setTimeout(tick, 50);
            return;
        }
        focusTvPlayWhenReady();
    };
    tick();
};

/** Title pages open on Play. */
export const focusTvPlayButton = (): boolean => {
    const play = focusableTvItems().find((el) => el.getAttribute('data-tv-play') === '1');
    if (!play) return false;
    try {
        play.focus({ preventScroll: true });
    } catch {
        play.focus();
    }
    if (play.closest('[data-tv-details="1"]')) {
        pinTvDetailsTop();
        window.requestAnimationFrame(pinTvDetailsTop);
        return true;
    }
    focusItem(play, 'nearest');
    return true;
};

const focusTvPlayWhenReady = () => {
    if (focusTvPlayButton()) return;
    let attempts = 60;
    const tick = () => {
        if (focusTvPlayButton() || attempts-- <= 0) return;
        window.setTimeout(tick, 40);
    };
    window.setTimeout(tick, 40);
};

/** Home lands on the whole hero — Left/Right cycle, Select opens. */
const focusTvHero = (): boolean => {
    if (!isPlayerHomePath()) return false;
    const hero = document.querySelector<HTMLElement>('[data-tv-home-hero="1"]')
        || document.querySelector<HTMLElement>('.player-home-hero [data-tv-item="1"]');
    if (hero && hasLayout(hero)) {
        focusItem(hero, 'start');
        return true;
    }
    const poster = Array.from(document.querySelectorAll<HTMLElement>(TV_POSTER_BTN)).find(hasLayout);
    if (!poster) return false;
    focusItem(poster, 'nearest');
    requestAnimationFrame(syncPosterFocusAttr);
    return true;
};

const focusTvHeroWhenReady = () => {
    if (focusTvHero()) return;
    let attempts = 30;
    const tick = () => {
        if (!isPlayerHomePath() || focusTvHero() || attempts-- <= 0) return;
        window.setTimeout(tick, 40);
    };
    window.setTimeout(tick, 40);
};

/**
 * Handle hardware / remote Back. Returns true when consumed (do not finish Activity).
 * Capacitor WebView pushState does not populate canGoBack(), so native Back must
 * be routed here via MainActivity → window.__SMP_HANDLE_BACK__.
 *
 * Android TV often delivers KEYCODE_BACK twice (WebView keydown + OnBackPressed).
 * Without a guard, Home Back opens the side nav then immediately closes it.
 */
let tvBackLockUntil = 0;
const TV_BACK_DEBOUNCE_MS = 320;

const refocusAfterOverlay = () => {
    window.setTimeout(() => {
        if (document.querySelector('[data-tv-select-menu="1"], [data-tv-item-menu="1"], [data-tv-home-switch="1"], [data-tv-library-manager="1"], [data-tv-version-dialog="1"], [data-tv-track-dialog="1"], [data-tv-settings-dialog="1"], [data-tv-file-info="1"], [data-tv-resume-dialog="1"], [data-tv-season-watch-dialog="1"], [data-tv-still-watching-dialog="1"], [data-tv-whats-new="1"], [data-tv-exit-dialog="1"]')) return;
        const active = document.activeElement as HTMLElement | null;
        if (active && active !== document.body && active !== document.documentElement) return;
        // Nothing remembered yet (e.g. What's New on first open): land on the first card.
        if (!restoreTvFocus()) focusTvContent();
    }, 50);
};

const visibleLibraryTab = (): HTMLElement | null => {
    // Recommended uses PlayerTvHubStage (no data-tv-library root); Browse/Collections do.
    const candidates = Array.from(document.querySelectorAll<HTMLElement>(
        '[data-tv-library-tabs="1"] [aria-current="page"], [data-tv-library-tabs="1"] [data-tv-item="1"]',
    ));
    return candidates.find((el) => hasLayout(el) && !el.closest('[hidden]')) || null;
};

/** Browse: Up from the top poster / letter row should reach Recommended/Browse/Collections. */
const libraryTabForFocus = (): HTMLElement | null => visibleLibraryTab();

/** A Back this soon after the screensaver closed is the same press arriving twice. */
const SCREENSAVER_BACK_GRACE_MS = 600;

const handleTvBack = (): boolean => {
    const now = Date.now();
    // Back only wakes the screensaver; the page you were on stays as it was.
    if (document.querySelector('[data-tv-screensaver="1"]')) {
        tvBackLockUntil = now + TV_BACK_DEBOUNCE_MS;
        window.dispatchEvent(new Event(TV_SCREENSAVER_DISMISS_EVENT));
        return true;
    }
    // A full-screen background trailer shrinks back into the page; the page stays.
    if (document.documentElement.dataset.trailerExpanded === '1') {
        if (now < tvBackLockUntil) return true;
        tvBackLockUntil = now + TV_BACK_DEBOUNCE_MS;
        window.dispatchEvent(new Event(TRAILER_COLLAPSE_EVENT));
        return true;
    }
    const closedAt = Number(document.documentElement?.dataset?.tvScreensaverClosedAt || 0);
    if (closedAt && now - closedAt < SCREENSAVER_BACK_GRACE_MS) return true;
    if (now < tvBackLockUntil) return true;
    tvBackLockUntil = now + TV_BACK_DEBOUNCE_MS;

    if (isEditableTarget(document.activeElement)) {
        const field = document.activeElement as HTMLElement;
        if (field.closest('[data-tv-home-switch="1"]')) {
            field.blur();
            window.dispatchEvent(new Event('smp-tv-overlay-close'));
            return true;
        }
        field.blur();
        return true;
    }
    const overlayRoot = document.querySelector(
        '[data-tv-select-menu="1"], [data-tv-item-menu="1"], [data-tv-home-switch="1"], [data-tv-library-manager="1"], [data-tv-version-dialog="1"], [data-tv-track-dialog="1"], [data-tv-settings-dialog="1"]',
    );
    const selectFlag = document.documentElement?.dataset?.tvSelectOpen === '1';
    const menuFlag = document.documentElement?.dataset?.tvMenuOpen === '1';
    if (overlayRoot || selectFlag || menuFlag) {
        window.dispatchEvent(new Event('smp-tv-select-close'));
        window.dispatchEvent(new Event('smp-tv-menu-close'));
        window.dispatchEvent(new Event('smp-tv-overlay-close'));
        if (!overlayRoot) {
            // Stale open flags with no menu in the DOM — clear and keep going.
            try {
                delete document.documentElement.dataset.tvSelectOpen;
                delete document.documentElement.dataset.tvMenuOpen;
            } catch {
                /* ignore */
            }
        } else {
            refocusAfterOverlay();
            return true;
        }
    }
    // "Exit StreamPilot?" is open: Back means Cancel.
    const exitCancel = document.querySelector<HTMLElement>('[data-tv-exit-dialog="1"] [data-tv-exit-cancel="1"]');
    if (exitCancel) {
        exitCancel.click(); // Cancel puts the focus back on the sidebar itself
        return true;
    }
    const whatsNewContinue = document.querySelector<HTMLElement>('[data-tv-whats-new="1"] [data-tv-whats-new-primary="1"]');
    if (whatsNewContinue) {
        whatsNewContinue.click();
        refocusAfterOverlay();
        return true;
    }
    const stillWatchingStop = document.querySelector<HTMLElement>('[data-tv-still-watching-dialog="1"] [data-tv-item="1"]:last-child');
    if (document.querySelector('[data-tv-still-watching-dialog="1"]')) {
        stillWatchingStop?.click();
        refocusAfterOverlay();
        return true;
    }
    const seasonWatchCancel = document.querySelector<HTMLElement>('[data-tv-season-watch-dialog="1"] [data-tv-season-watch-cancel="1"]');
    if (seasonWatchCancel) {
        seasonWatchCancel.click();
        refocusAfterOverlay();
        return true;
    }
    const resumeClose = document.querySelector<HTMLElement>('[data-tv-resume-dialog="1"] [data-tv-item="1"]:last-child');
    if (document.querySelector('[data-tv-resume-dialog="1"]')) {
        // Prefer Close button if present; otherwise click primary cancel path.
        const closeBtn = Array.from(
            document.querySelectorAll<HTMLElement>('[data-tv-resume-dialog="1"] [data-tv-item="1"]')
        ).find((el) => /close|cancel/i.test(el.textContent || '')) || resumeClose;
        closeBtn?.click();
        refocusAfterOverlay();
        return true;
    }
    const authBack = document.querySelector<HTMLElement>(`${TV_AUTH} [data-tv-auth-back="1"]`);
    if (authBack) {
        authBack.click();
        return true;
    }
    if (isNavOpen()) {
        // Home, sidebar open: the second Back asks to leave the app (Back used to close the sidebar, the next one
        // opened it again, and the app could only be left with the Home button). Anywhere else it closes the sidebar.
        const searchScreen = document.querySelector<HTMLElement>('[data-tv-search="1"]');
        if (isPlayerHomePath() && !(searchScreen && hasLayout(searchScreen))) {
            window.dispatchEvent(new Event(PLAYER_EXIT_PROMPT_EVENT));
            return true;
        }
        leaveNavToContent();
        return true;
    }
    // Focused music dock: Back restores the full native player (resume).
    const nowPlayingCard = document.activeElement as HTMLElement | null;
    if (nowPlayingCard?.closest?.('[data-tv-now-playing="1"], .player-home-now-playing')) {
        void showNativePlayer();
        return true;
    }
    if (window.__SMP_CLOSE_PLAYBACK__?.()) {
        return true;
    }
    // Library screen: Back from a row/grid lands on Recommended/Browse/Collections;
    // Back again leaves the library for Home.
    if (isPlayerLibraryScreenPath()) {
        const active = document.activeElement as HTMLElement | null;
        const onTabs = Boolean(active?.closest?.('[data-tv-library-tabs="1"]'));
        if (!onTabs) {
            const tab = visibleLibraryTab();
            if (tab) {
                focusItem(tab, 'start');
                return true;
            }
        }
        requestPlayerHomeReset();
        window.history.replaceState({}, '', PLAYER_APP_BASE);
        window.dispatchEvent(new Event(PLAYER_NAVIGATE_EVENT));
        restoreTvFocusWhenReady();
        return true;
    }
    if (!isPlayerHomePath()) {
        const before = `${window.location.pathname}${window.location.search}`;
        let popped = false;
        const onPop = () => { popped = true; };
        window.addEventListener('popstate', onPop);
        window.history.back();
        window.setTimeout(() => {
            window.removeEventListener('popstate', onPop);
            const nowPath = `${window.location.pathname}${window.location.search}`;
            // Same URL after back can mean a duplicate history entry was popped —
            // that still fired popstate. Only hard-fallback when history did nothing.
            if (!popped && nowPath === before) {
                window.history.replaceState({}, '', PLAYER_APP_BASE);
                window.dispatchEvent(new Event(PLAYER_NAVIGATE_EVENT));
            } else if (popped) {
                window.dispatchEvent(new Event(PLAYER_NAVIGATE_EVENT));
            }
            restoreTvFocusWhenReady();
        }, 80);
        return true;
    }
    // Home search: results → keyboard. Back on the keyboard clears the query, then leaves search.
    const searchScreen = document.querySelector<HTMLElement>('[data-tv-search="1"]');
    if (searchScreen && hasLayout(searchScreen)) {
        const active = document.activeElement as HTMLElement | null;
        const onPad = Boolean(active?.closest?.('[data-tv-search-pad="1"]'));
        const onResults = Boolean(active?.closest?.('[data-tv-search-body="1"], [data-tv-search-results="1"]'));
        if (onResults) {
            const key = searchKeyToReturnTo();
            if (key) {
                focusItem(key, 'start');
                return true;
            }
        }
        if (onPad || !active || active === document.body || active === document.documentElement) {
            const queryEl = searchScreen.querySelector<HTMLElement>('[data-tv-search-query="1"]');
            if (queryEl?.getAttribute('data-empty') !== '1') {
                window.dispatchEvent(new Event(PLAYER_SEARCH_CLEAR_EVENT));
                return true;
            }
            requestPlayerHomeReset();
            window.setTimeout(() => restoreTvFocusWhenReady(), 40);
            return true;
        }
    }
    // Phone search field, or a TV build that still focuses the input.
    const searchInput = document.getElementById(PLAYER_SEARCH_INPUT_ID) as HTMLElement | null;
    if (searchInput && hasLayout(searchInput)) {
        const active = document.activeElement as HTMLElement | null;
        const onField = Boolean(
            active
            && (active === searchInput || searchInput.contains(active)),
        );
        const onResults = Boolean(
            active
            && !onField
            && active !== document.body
            && active !== document.documentElement
            && active.closest?.('[data-tv-poster-btn="1"], [data-tv-poster-card="1"]'),
        );
        if (onResults) {
            focusItem(searchInput, 'start');
            return true;
        }
        requestPlayerHomeReset();
        window.setTimeout(() => restoreTvFocusWhenReady(), 40);
        return true;
    }
    openSideNav(document.activeElement as HTMLElement | null);
    return true;
};

const clickIfPresent = (selector: string) => {
    const node = document.querySelector<HTMLElement>(selector);
    if (!node) return false;
    node.click();
    return true;
};

/** Phone gesture / system Back. True = stay in the app. False = Android may finish. */
export const handlePhoneBack = (): boolean => {
    if (document.querySelector('.player-mobile-nav-sheet')) {
        clickIfPresent('.player-mobile-nav-sheet > button')
            || clickIfPresent('.player-phone-nav-panel button[aria-label]');
        return true;
    }
    const context = document.querySelector<HTMLElement>('[data-player-mobile-context="1"]');
    if (context) {
        context.click();
        return true;
    }
    if (clickIfPresent('[data-tv-resume-dialog="1"] [data-tv-item="1"]:last-child')) return true;
    if (clickIfPresent('[data-tv-season-watch-dialog="1"] [data-tv-season-watch-cancel="1"]')) return true;
    if (clickIfPresent('[data-tv-version-dialog="1"] [data-tv-action="1"]:last-child')) return true;
    if (clickIfPresent('[data-tv-track-dialog="1"] button:last-of-type')) return true;
    if (clickIfPresent('[data-tv-home-switch="1"] button[aria-label], [data-tv-home-switch="1"] [data-tv-item="1"]:last-child')) return true;
    if (clickIfPresent('[data-tv-file-info="1"] button')) return true;
    if (window.__SMP_CLOSE_PLAYBACK__?.()) return true;
    if (document.getElementById(PLAYER_SEARCH_INPUT_ID)) {
        requestPlayerHomeReset();
        return true;
    }
    if (!isPlayerHomePath()) {
        const before = `${window.location.pathname}${window.location.search}`;
        let popped = false;
        const onPop = () => { popped = true; };
        window.addEventListener('popstate', onPop);
        window.history.back();
        window.setTimeout(() => {
            window.removeEventListener('popstate', onPop);
            const now = `${window.location.pathname}${window.location.search}`;
            if (!popped && now === before) {
                window.history.replaceState({}, '', PLAYER_APP_BASE);
                window.dispatchEvent(new Event(PLAYER_NAVIGATE_EVENT));
            } else if (popped) {
                window.dispatchEvent(new Event(PLAYER_NAVIGATE_EVENT));
            }
        }, 80);
        return true;
    }
    return false;
};

export const handleAppBack = (): boolean => {
    flushRememberedFocus();
    try {
        if (isAndroidTvUi()) {
            playNavSound('back');
            return handleTvBack();
        }
        return handlePhoneBack();
    } catch {
        return false;
    }
};

if (typeof window !== 'undefined') {
    window.__SMP_HANDLE_BACK__ = handleAppBack;
}

declare global {
    interface Window {
        __SMP_HANDLE_BACK__?: () => boolean;
        __SMP_CLOSE_PLAYBACK__?: () => boolean;
        __SMP_OPEN_SEARCH__?: () => void;
        __SMP_SEARCH_FOR__?: (query: string) => void;
        __SMP_OPEN_ITEM__?: (ratingKey: string, serverId?: string) => void;
        __SMP_OPEN_ROUTE__?: (path: string) => void;
    }
}

/**
 * Leanback remote layer — same web UI, D-pad moves focus geometrically (nearest
 * focusable in the pressed direction), Back walks history. Left at the left edge
 * opens the side nav.
 */
export const useTvRemote = (enabled = true) => {
    useEffect(() => {
        if (!enabled || !isAndroidTvUi()) return undefined;

        window.__SMP_HANDLE_BACK__ = handleAppBack;

        let posterSelectTimer: number | null = null;
        let posterReleaseTimer: number | null = null;
        let posterSelectTarget: HTMLElement | null = null;
        let posterSelectMenuOpened = false;
        let confirmHeld = false;
        let suppressMenuConfirm = false;
        let browseHoldTimer: number | null = null;
        let browseHoldDir: SpatialDir | null = null;
        let episodeHoldTimer: number | null = null;
        let episodeHoldDir: SpatialDir | null = null;

        const stopBrowseHold = () => {
            if (browseHoldTimer != null) {
                window.clearTimeout(browseHoldTimer);
                window.clearInterval(browseHoldTimer);
                browseHoldTimer = null;
            }
            browseHoldDir = null;
        };

        const stopEpisodeHold = () => {
            if (episodeHoldTimer != null) {
                window.clearTimeout(episodeHoldTimer);
                window.clearInterval(episodeHoldTimer);
                episodeHoldTimer = null;
            }
            episodeHoldDir = null;
            episodePanForceInstant = false;
        };

        // Held Up/Down on browse is driven here. TV WebView key-repeat is slow
        // and often stops once focus() moves to the next poster.
        const armBrowseHold = (dir: SpatialDir) => {
            if (dir !== 'up' && dir !== 'down') return;
            if (browseHoldDir === dir) return;
            if (browseHoldDir) stopBrowseHold();
            browseHoldDir = dir;
            browseHoldTimer = window.setTimeout(() => {
                browseHoldTimer = window.setInterval(() => {
                    if (browseHoldDir !== dir) return;
                    const active = document.activeElement as HTMLElement | null;
                    const focused = active && active !== document.body && active !== document.documentElement
                        ? (active.closest<HTMLElement>(TV_ITEM) || active)
                        : null;
                    if (!focused?.closest('[data-tv-browse-grid="1"]')) {
                        stopBrowseHold();
                        return;
                    }
                    const stepped = browseGridStep(focused, dir);
                    if (stepped && stepped !== focused) focusItem(stepped, 'nearest', dir);
                }, 52);
            }, 140);
        };

        // Held L/R on episode hubs: native key-repeat + smooth pan bounce between
        // two cards. Drive steps ourselves with instant pans after the first press.
        const armEpisodeHold = (dir: SpatialDir) => {
            if (dir !== 'left' && dir !== 'right') return;
            if (episodeHoldDir === dir) return;
            if (episodeHoldDir) stopEpisodeHold();
            episodeHoldDir = dir;
            episodeHoldTimer = window.setTimeout(() => {
                episodeHoldTimer = window.setInterval(() => {
                    if (episodeHoldDir !== dir) return;
                    const active = document.activeElement as HTMLElement | null;
                    const focused = active && active !== document.body && active !== document.documentElement
                        ? (active.closest<HTMLElement>('[data-tv-episode-btn="1"]') || null)
                        : null;
                    if (!focused) {
                        stopEpisodeHold();
                        return;
                    }
                    const stepped = stepOverflowRail(focused, dir);
                    if (!stepped || stepped === focused) {
                        stopEpisodeHold();
                        return;
                    }
                    episodePanForceInstant = true;
                    focusItem(stepped, 'nearest', dir);
                    episodePanForceInstant = false;
                }, 55);
            }, 180);
        };

        const clearPosterSelectHold = () => {
            if (posterSelectTimer) {
                window.clearTimeout(posterSelectTimer);
                posterSelectTimer = null;
            }
            if (posterReleaseTimer) {
                window.clearTimeout(posterReleaseTimer);
                posterReleaseTimer = null;
            }
            posterSelectTarget = null;
            posterSelectMenuOpened = false;
        };

        const armPosterHold = (poster: HTMLElement) => {
            posterSelectTarget = poster;
            posterSelectMenuOpened = false;
            if (posterSelectTimer) window.clearTimeout(posterSelectTimer);
            posterSelectTimer = window.setTimeout(() => {
                posterSelectTimer = null;
                if (posterSelectTarget !== poster) return;
                if (poster.getAttribute('data-tv-home-hero') === '1') {
                    poster.dispatchEvent(new CustomEvent('smp-tv-hero-play', { bubbles: true }));
                    posterSelectMenuOpened = true;
                    return;
                }
                openPosterMenu(poster);
                // Long-press completed: never treat the release as a short Select open.
                posterSelectMenuOpened = true;
                suppressMenuConfirm = true;
            }, POSTER_LONG_PRESS_MS);
        };

        const isBackKey = (event: KeyboardEvent) => (
            event.key === 'Escape'
            || event.key === 'BrowserBack'
            || event.key === 'GoBack'
            || event.keyCode === 4
        );

        const onKeyDown = (event: KeyboardEvent) => {
            // Select or Back right after a move: the spot must be remembered before the screen changes.
            if (rememberFocusTarget && (isConfirmKey(event) || isBackKey(event))) flushRememberedFocus();
            // A key while the screensaver is up only wakes it (PlayerTvScreensaver closes it).
            if (document.querySelector('[data-tv-screensaver="1"]')) {
                event.preventDefault();
                return;
            }
            const editable = isEditableTarget(event.target);
            const auth = isAuthScreen();

            // Full-screen trailer: OK pauses, Down shrinks it back (Back goes through handleTvBack).
            if (document.documentElement.dataset.trailerExpanded === '1' && !isBackKey(event)) {
                event.preventDefault();
                event.stopPropagation();
                if (event.repeat) return;
                if (isConfirmKey(event)) window.dispatchEvent(new Event(TRAILER_TOGGLE_EVENT));
                else if (event.key === 'ArrowDown') window.dispatchEvent(new Event(TRAILER_COLLAPSE_EVENT));
                return;
            }
            // Up from a details page's Watch row while its trailer plays behind: full screen.
            if (event.key === 'ArrowUp' && !editable && !event.repeat
                && (document.activeElement as HTMLElement | null)?.closest?.('[data-tv-action-row="1"]')
                && document.querySelector('[data-tv-trailer-expandable="1"]')) {
                event.preventDefault();
                event.stopPropagation();
                window.dispatchEvent(new Event(TRAILER_EXPAND_EVENT));
                return;
            }

            if (editable && isBackKey(event)) {
                const el = event.target as HTMLElement;
                event.preventDefault();
                el.blur();
                if (auth) window.setTimeout(focusTvContent, 0);
                return;
            }

            if (isBackKey(event)) {
                event.preventDefault();
                // KEYCODE_BACK is also delivered via MainActivity → __SMP_HANDLE_BACK__.
                // Handling both without a shared entry point double-fires Back.
                handleAppBack();
                return;
            }

            if (isConfirmKey(event)) {
                confirmHeld = true;
                // The key that opened the menu is still down. Do not run the row it focused.
                if (suppressMenuConfirm) {
                    event.preventDefault();
                    event.stopPropagation();
                    if (posterReleaseTimer) {
                        window.clearTimeout(posterReleaseTimer);
                        posterReleaseTimer = null;
                    }
                    return;
                }
                if (editable) {
                    const form = (event.target as HTMLElement).closest('form');
                    if (form && (auth || (event.target as HTMLElement).closest(TV_OVERLAY))) {
                        event.preventDefault();
                        event.stopPropagation();
                        if (typeof form.requestSubmit === 'function') form.requestSubmit();
                        else form.submit();
                        return;
                    }
                    return;
                }
                if (document.documentElement?.dataset?.tvSelectOpen === '1') return;
                const menuKey = event.key === 'ContextMenu' || event.keyCode === 82;
                if (menuKey && !document.querySelector(TV_OVERLAY)) {
                    const poster = posterButtonOf(event.target) || posterButtonOf(document.activeElement);
                    if (poster) {
                        event.preventDefault();
                        event.stopPropagation();
                        openPosterMenu(poster);
                        return;
                    }
                }
                const posterForHold = posterButtonOf(event.target) || posterButtonOf(document.activeElement);
                if (
                    posterForHold
                    && !document.querySelector(TV_OVERLAY)
                    && document.documentElement?.dataset?.tvSelectOpen !== '1'
                ) {
                    event.preventDefault();
                    event.stopPropagation();
                    if (posterReleaseTimer) {
                        window.clearTimeout(posterReleaseTimer);
                        posterReleaseTimer = null;
                    }
                    // First press arms. Repeats keep the same hold. A flaky keyup may
                    // have cancelled the timer while Select is still held — re-arm then.
                    if (!posterSelectTarget) armPosterHold(posterForHold);
                    else if (!posterSelectTimer && !posterSelectMenuOpened) armPosterHold(posterForHold);
                    return;
                }
                if (activateFocusedTvItem(event)) return;
            }

            if (editable) {
                const leaveDir = dirOfKey(event.key);
                if (!leaveDir || !(auth || (event.target as HTMLElement).closest(TV_OVERLAY))) return;
                const field = event.target as HTMLInputElement;
                if ((leaveDir === 'left' || leaveDir === 'right') && !inputCaretAtEdge(field, leaveDir)) return;
                // Fall through so D-pad can leave the URL / PIN field.
            }

            const overlayMenu = tvOverlayRoot();
            if (overlayMenu && isConfirmKey(event) && document.documentElement?.dataset?.tvSelectOpen !== '1') {
                activateFocusedTvItem(event);
                return;
            }

            const active = document.activeElement as HTMLElement | null;
            const inNav = Boolean(active?.closest?.(TV_NAV_ROOT));
            if (document.documentElement?.dataset?.tvSelectOpen === '1') {
                // Open CustomSelect owns D-pad / Back until closed.
                return;
            }

            const dir = dirOfKey(event.key);
            if (event.key === 'Search' || event.keyCode === 84 || event.keyCode === 231) {
                event.preventDefault();
                event.stopPropagation();
                if (typeof window.__SMP_OPEN_SEARCH__ === 'function') window.__SMP_OPEN_SEARCH__();
                else requestPlayerSearchFocus();
                return;
            }
            if (!dir) return;
            if (browseHoldDir && dir !== browseHoldDir) stopBrowseHold();
            if (episodeHoldDir && dir !== episodeHoldDir) stopEpisodeHold();

            // What's New: Up/Down scrolls the notes before Continue dismisses.
            if (document.querySelector('[data-tv-whats-new="1"]')) {
                event.preventDefault();
                event.stopPropagation();
                if (dir === 'up' || dir === 'down') scrollWhatsNewNotes(dir);
                return;
            }

            const overlayOpen = Boolean(tvOverlayRoot());
            // A page can name where Up / Down lands (data-tv-up-to / data-tv-down-to = selector
            // on the focused item or an ancestor), e.g. Live TV tabs -> the first programme.
            if (!overlayOpen && !inNav && (dir === 'up' || dir === 'down')) {
                const from = document.activeElement as HTMLElement | null;
                const attr = dir === 'down' ? 'data-tv-down-to' : 'data-tv-up-to';
                const holder = from?.closest?.<HTMLElement>(`[${attr}]`);
                const selector = holder?.getAttribute(attr) || '';
                let target: HTMLElement | null = null;
                try {
                    target = selector ? document.querySelector<HTMLElement>(selector) : null;
                } catch {
                    target = null;
                }
                if (target && target !== from && hasLayout(target)) {
                    event.preventDefault();
                    event.stopPropagation();
                    focusItem(target, 'nearest', dir);
                    if (target.closest('[data-tv-scroll-top="1"]')) {
                        document.getElementById(PLAYER_SCROLL_ID)?.scrollTo({ top: 0 });
                    } else {
                        target.scrollIntoView({ block: 'nearest', inline: 'nearest' });
                    }
                    return;
                }
            }
            if (inNav && !overlayOpen) {
                if (dir === 'left') {
                    event.preventDefault();
                    return;
                }
                if (dir === 'right') {
                    event.preventDefault();
                    event.stopPropagation();
                    leaveNavToContent();
                    return;
                }
                const root = document.querySelector(TV_NAV_ROOT);
                if (!root) return;
                const items = Array.from(root.querySelectorAll<HTMLElement>(TV_NAV_ITEM)).filter((el) => el.tabIndex !== -1);
                if (!items.length) return;
                let idx = active ? items.indexOf(active) : -1;
                if (idx < 0 && active) idx = items.findIndex((el) => el.contains(active));
                if (idx < 0) return;
                const nextIdx = dir === 'down' ? idx + 1 : dir === 'up' ? idx - 1 : idx;
                event.preventDefault();
                event.stopPropagation();
                if (nextIdx < 0 || nextIdx >= items.length) return;
                focusItem(items[nextIdx], 'nearest');
                return;
            }

            // Content area: geometric spatial navigation.
            event.preventDefault();
            event.stopPropagation();

            const menuRoot = tvOverlayRoot();
            const current = active && active !== document.body && active !== document.documentElement
                ? (active.closest<HTMLElement>(TV_ITEM) || active)
                : null;
            if (!current || (menuRoot && current && !menuRoot.contains(current))) {
                if (menuRoot) {
                    const first = focusableTvItems(menuRoot)[0];
                    if (first) focusItem(first, 'nearest');
                    return;
                }
                focusTvContent();
                return;
            }

            let target: HTMLElement | null = null;
            if (!menuRoot && current.closest('[data-np-root="1"]')) {
                if (dir === 'up') return; // the widget is the top of every page
                if (dir === 'down') {
                    const back = leaveWidgetDown();
                    if (back) {
                        focusItem(back, 'nearest', dir);
                        return;
                    }
                }
            }
            if (!menuRoot && current.closest('[data-tv-home-hero="1"]')) {
                if (dir === 'left' || dir === 'right') {
                    const heroIdx = Number(current.getAttribute('data-tv-hero-index') || 0);
                    // First slide + Left = open the side nav (same as left-edge posters).
                    if (dir === 'left' && heroIdx <= 0) {
                        const key = tvKeyOf(current);
                        if (key) rememberTvFocusKey(key);
                        setNavOpen(true);
                        window.setTimeout(focusNavItem, 50);
                        return;
                    }
                    current.dispatchEvent(new CustomEvent('smp-tv-hero-cycle', {
                        bubbles: true,
                        detail: { delta: dir === 'left' ? -1 : 1 },
                    }));
                    return;
                }
                if (dir === 'down') {
                    const firstRail = visibleContentRails().find((rail) => !rail.closest('.player-home-hero'));
                    target = firstRail ? focusableTvItems(firstRail)[0] || null : null;
                }
            }
            if (!menuRoot && !target) target = listStep(current, dir);
            if (!menuRoot && !target && dir === 'up' && current.closest('[data-tv-details="1"]')) {
                const details = current.closest('[data-tv-details="1"]') || document;
                // Only jump to Play when Play is actually above this row.
                // Episode hubs keep Play under the cards, so Up goes to season pills.
                const firstBelow = firstDetailsRowItem(details);
                const play = detailsPlayButton(details);
                if (firstBelow && play && sameDetailsEntryRow(current, firstBelow)) {
                    const playRect = play.getBoundingClientRect();
                    const curRect = current.getBoundingClientRect();
                    if (playRect.bottom <= curRect.top + 8) target = play;
                }
            }
            if (!menuRoot && !target && current.closest('[data-tv-details="1"]')) {
                const details = current.closest('[data-tv-details="1"]');
                const kind = details?.getAttribute('data-tv-kind') || '';
                if (details && (kind === 'episode' || kind === 'season')) {
                    const onEpisode = Boolean(current.closest('[data-tv-episode-btn="1"], .media-details-episodes'));
                    const onPill = Boolean(current.closest('[data-tv-season-pill="1"], .media-details-season-pills'));
                    const onActions = Boolean(current.closest('[data-tv-action-row="1"]'));
                    if (dir === 'up' && onEpisode && !onPill) target = detailsSeasonPill(details);
                    if (dir === 'down' && onPill) target = detailsSpotlightEpisode(details);
                    // Resume sits under the episode rail (CSS order). Spatial nav can
                    // miss it and land back on E1 after the rail rewinds — go explicit.
                    if (dir === 'down' && onEpisode && !onActions) {
                        const play = detailsPlayButton(details);
                        if (play && hasLayout(play)) target = play;
                    }
                    if (dir === 'up' && onActions) {
                        const episode = detailsSpotlightEpisode(details);
                        if (episode && hasLayout(episode)) target = episode;
                    }
                }
            }
            const inSearch = Boolean(current.closest('[data-tv-search="1"]'));
            if (!target && !menuRoot && inSearch) {
                const stepped = searchKeyboardStep(current, dir);
                if (stepped) {
                    focusItem(stepped, 'nearest', dir);
                    return;
                }
                if (dir !== 'left') return;
            }
            const inBrowseChrome = Boolean(current.closest('[data-tv-browse-grid="1"], [data-tv-alpha="1"]'));
            // Wrapping poster grids (View more, collections, playlists…): Left from the first
            // poster of a row opens the side menu, not the last poster of the row above.
            if (!target && !menuRoot && dir === 'left' && !inBrowseChrome) {
                const grid = current.closest<HTMLElement>('[data-tv-poster-grid="1"], .upgrader-poster-grid');
                // Some grids (Watchlist) also carry the rail marker; only a real sideways rail
                // inside the grid should keep Left for itself.
                const rail = overflowXRailOf(current);
                const innerRail = rail && grid && rail !== grid && grid.contains(rail) ? rail : null;
                if (grid && !innerRail) {
                    const from = current.getBoundingClientRect();
                    const midY = from.top + from.height / 2;
                    const hasLeftInRow = focusableTvItems(grid).some((el) => {
                        if (el === current || el.contains(current) || current.contains(el)) return false;
                        const r = el.getBoundingClientRect();
                        return r.width > 0 && r.right <= from.left + 1 && r.top < midY && r.bottom > midY;
                    });
                    if (!hasLeftInRow) {
                        const key = tvKeyOf(current);
                        if (key) rememberTvFocusKey(key);
                        setNavOpen(true);
                        window.setTimeout(focusNavItem, 50);
                        return;
                    }
                }
            }
            if (!target && !menuRoot && (dir === 'left' || dir === 'right') && current.closest('.media-details-season-pills')) {
                const pill = stepSeasonPill(current, dir);
                if (pill) {
                    focusItem(pill, 'nearest', dir);
                    return;
                }
                // Last pill: stay put. First pill: Left falls through to the side menu.
                if (dir === 'right') return;
            }
            if (!target && !menuRoot && (dir === 'left' || dir === 'right') && !inBrowseChrome) {
                const onEpisodeRail = Boolean(current.closest('[data-tv-episode-btn="1"]'));
                // Native repeats stack on top of the hold timer and re-trigger smooth pans.
                if (onEpisodeRail && event.repeat) return;
                const railStep = stepOverflowRail(current, dir);
                if (railStep) {
                    focusItem(railStep, 'nearest', dir);
                    if (onEpisodeRail) armEpisodeHold(dir);
                    return;
                }
                const posterRail = current.closest<HTMLElement>('[data-tv-poster-rail="1"]');
                if (posterRail) target = findSpatialTarget(current, dir, posterRail);
            }
            if (!target && !menuRoot) target = settingsStep(current, dir);
            if (!target && !menuRoot && inBrowseChrome) {
                const onBrowseGrid = Boolean(current.closest('[data-tv-browse-grid="1"]'));
                const verticalHold = onBrowseGrid && (dir === 'up' || dir === 'down');
                // Native repeats would double-step on top of the hold timer.
                if (verticalHold && event.repeat) return;
                const stepped = browseGridStep(current, dir);
                if (stepped) {
                    focusItem(stepped, 'nearest', dir);
                    if (verticalHold) armBrowseHold(dir);
                    return;
                }
                if (dir !== 'left') return;
            }
            // Nothing sits above the tabs: Up stays on them (the spatial search would otherwise hop to the
            // hidden web poster under the native rows and bounce focus back down).
            if (!target && !menuRoot && dir === 'up' && current.closest('.player-library-stage-chrome [data-tv-library-tabs="1"]')) return;
            // Library Recommended puts tabs inside the stage chrome. Down from
            // those tabs must land on posters — not fire row-swap (which leaves
            // focus stuck on Recommended with no ring on the cards).
            if (!target && !menuRoot && current.closest('.player-library-stage-chrome') && dir === 'down') {
                const poster = visibleStagePoster();
                if (poster) {
                    focusItem(poster, 'nearest', dir);
                    return;
                }
            }
            // Down from any library tab lands on Sort when Browse shows its toolbar. Spatially the
            // tabs on the right sit over the grid, so Down skipped the toolbar entirely.
            if (!target && !menuRoot && dir === 'down' && current.closest('[data-tv-library-tabs="1"]')) {
                const toolbar = document.querySelector<HTMLElement>('[data-tv-library-filters="1"]');
                const first = toolbar ? focusableTvItems(toolbar)[0] : null;
                if (first) {
                    focusItem(first, 'start');
                    return;
                }
            }
            // The toolbar is one short row: Left / Right stay in it (never off to the letter bar,
            // which then dropped focus into the grid), Down goes to the posters.
            if (!target && !menuRoot && (dir === 'left' || dir === 'right') && current.closest('[data-tv-library-filters="1"]')) {
                const toolbar = current.closest<HTMLElement>('[data-tv-library-filters="1"]');
                const items = toolbar ? focusableTvItems(toolbar) : [];
                const idx = items.findIndex((el) => el === current || el.contains(current));
                if (idx >= 0) {
                    const next = items[idx + (dir === 'right' ? 1 : -1)];
                    if (next) focusItem(next, 'nearest', dir);
                    else if (dir === 'left') {
                        setNavOpen(true);
                        window.setTimeout(focusNavItem, 50);
                    }
                    return;
                }
            }
            // Browse filters sit between tabs and the grid — Up must reach the tab row.
            if (!target && !menuRoot && dir === 'up' && current.closest('[data-tv-library-filters="1"]')) {
                const tab = libraryTabForFocus();
                if (tab) {
                    focusItem(tab, 'start');
                    return;
                }
            }
            // Focus parked on the stage root while a row remounts — land on a
            // poster instead of advancing another row on key repeat.
            if (
                !target
                && !menuRoot
                && current.classList?.contains('player-home-stage')
                && !current.closest('[hidden]')
                && (dir === 'up' || dir === 'down' || dir === 'left' || dir === 'right')
            ) {
                const poster = visibleStagePoster();
                if (poster) {
                    focusItem(poster, 'nearest', dir);
                    return;
                }
            }
            if (
                !target
                && !menuRoot
                && current.closest('.player-home-stage')
                && !current.closest('.player-library-stage-chrome')
                && current.closest('[data-tv-poster-btn="1"], [data-tv-poster-rail="1"]')
                && (dir === 'up' || dir === 'down')
            ) {
                rememberRowFocus(current);
                window.dispatchEvent(new CustomEvent('smp-tv-home-row', { detail: { dir } }));
                return;
            }
            if (!target && !menuRoot && !inBrowseChrome && (dir === 'up' || dir === 'down')) {
                const grid = current.closest<HTMLElement>(
                    '[data-tv-poster-grid="1"], .upgrader-poster-grid, [data-tv-person-credits="1"], [data-tv-wrap-grid="1"]',
                );
                if (grid) target = findSpatialTarget(current, dir, grid);
            }
            if (!target && !menuRoot && !inBrowseChrome && (dir === 'up' || dir === 'down')) {
                target = nearestVerticalRow(current, dir);
            }
            if (!target) target = findSpatialTarget(current, dir, menuRoot || undefined);
            if (!target && !menuRoot && dir === 'up' && isPlayerHomePath()) {
                const hero = document.querySelector<HTMLElement>('[data-tv-home-hero="1"]');
                if (hero && hasLayout(hero) && !current.closest('[data-tv-home-hero="1"]')) {
                    focusItem(hero, 'start');
                    return;
                }
            }
            if (!target && !menuRoot && dir === 'up') {
                const top = pageTopFor(current);
                if (top) {
                    // Already at the top of the page: the now-playing widget is the last stop going Up.
                    const atTop = top.getBoundingClientRect().top >= -4;
                    const widget = atTop ? nowPlayingStep(current) : null;
                    if (widget) {
                        focusItem(widget, 'nearest', dir);
                        return;
                    }
                    scrollEl(top, 'start');
                    return;
                }
            }
            // Nothing else above (rows pages, library): the widget is the last stop.
            if (!target && !menuRoot && dir === 'up') target = nowPlayingStep(current);
            if (target) {
                if (dir === 'up' || dir === 'down') rewindUnfocusedPosterRail(current, target);
                focusItem(target, 'nearest', dir);
                return;
            }
            // An open context menu owns D-pad until closed — do not jump to nav.
            if (menuRoot) return;
            // Setup screen has no side nav — stay put instead of opening an empty rail.
            if (auth) return;
            // No candidate to the left = focus is at the left edge → open side nav.
            if (dir === 'left') {
                const key = tvKeyOf(current);
                if (key) rememberTvFocusKey(key);
                setNavOpen(true);
                window.setTimeout(focusNavItem, 50);
            }
        };

        const onFocusIn = (event: FocusEvent) => {
            syncPosterFocusAttr();
            const target = event.target as HTMLElement | null;
            if (!target) return;
            if (target.closest(TV_NAV_ROOT) && !isNavOpen()) {
                window.setTimeout(() => {
                    if (!isNavOpen() && document.activeElement?.closest?.(TV_NAV_ROOT)) {
                        restoreTvFocusWhenReady();
                    }
                }, 0);
                return;
            }
            if (confirmHeld && target.closest('[data-tv-item-menu="1"]')) {
                suppressMenuConfirm = true;
            }
            const itemEl = target.closest<HTMLElement>(TV_ITEM) || target;
            if (!target.closest(TV_NAV_ROOT)) {
                // Remembering the spot reads layout (scrollLeft) and queries the row: on a Fire TV that was
                // ~13 ms inside every press. Do it once focus rests; Select / Back flush it first.
                scheduleRememberFocus(itemEl);
            }
        };

        const onNavigate = () => restoreTvFocusWhenReady();

        // First open: Home's rows can arrive long after the startup focus retries gave up
        // (sign-in, Plex fetch on a TV stick), which left nothing highlighted.
        const onHomeReady = () => {
            if (!isPlayerHomePath() || isAuthScreen() || isNavOpen()) return;
            if (document.querySelector(TV_OVERLAY) || document.querySelector('[data-tv-screensaver="1"]')) return;
            const active = document.activeElement as HTMLElement | null;
            // A closed nav icon holding focus is not "something selected": land on the first card instead.
            const onClosedNav = !!active?.closest?.(TV_NAV_ROOT);
            if (!onClosedNav && active && active !== document.body && active !== document.documentElement && hasLayout(active)) return;
            if (!restoreTvFocus()) focusTvHeroWhenReady();
        };

        const onFocusPosters = () => {
            const root = document.querySelector('[data-tv-library="1"]') || document;
            focusFirstPoster(root);
        };

        const onKeyUp = (event: KeyboardEvent) => {
            // The release of the key that woke the screensaver must not press the focused item.
            const closedAt = Number(document.documentElement?.dataset?.tvScreensaverClosedAt || 0);
            if (document.querySelector('[data-tv-screensaver="1"]')
                || (closedAt && Date.now() - closedAt < SCREENSAVER_BACK_GRACE_MS)) {
                event.preventDefault();
                return;
            }
            const released = dirOfKey(event.key);
            if (released && released === browseHoldDir) stopBrowseHold();
            if (released && released === episodeHoldDir) stopEpisodeHold();
            if (!isConfirmKey(event)) return;
            confirmHeld = false;
            // Kill the long-press timer immediately. Waiting for the release debounce
            // let a ~450ms timer still fire after a short Select and open the menu.
            if (posterSelectTimer) {
                window.clearTimeout(posterSelectTimer);
                posterSelectTimer = null;
            }
            const heldPoster = posterSelectTarget;
            const openedMenu = posterSelectMenuOpened;
            if (suppressMenuConfirm || openedMenu) {
                event.preventDefault();
                event.stopPropagation();
                const swallow = (clickEvent: MouseEvent) => {
                    const node = clickEvent.target as HTMLElement | null;
                    if (!node) return;
                    const onMenu = Boolean(node.closest?.('[data-tv-item-menu="1"]'));
                    const onHeldPoster = Boolean(
                        heldPoster
                        && (node === heldPoster || heldPoster.contains(node) || node.closest?.(TV_HOLD_BTN) === heldPoster)
                    );
                    if (!onMenu && !onHeldPoster) return;
                    clickEvent.preventDefault();
                    clickEvent.stopPropagation();
                };
                window.addEventListener('click', swallow, true);
                window.setTimeout(() => {
                    window.removeEventListener('click', swallow, true);
                    suppressMenuConfirm = false;
                }, 350);
            }
            if (!posterSelectTarget) return;
            event.preventDefault();
            event.stopPropagation();
            if (posterReleaseTimer) window.clearTimeout(posterReleaseTimer);
            // Some TV WebViews emit keyup between repeats. Wait briefly so the
            // next keydown can keep the hold alive — but only after the long-press
            // timer is already cancelled above.
            posterReleaseTimer = window.setTimeout(() => {
                posterReleaseTimer = null;
                const poster = posterSelectTarget;
                const menuOpened = posterSelectMenuOpened;
                clearPosterSelectHold();
                if (!poster || menuOpened) return;
                if (poster === posterButtonOf(document.activeElement) && hasLayout(poster)) poster.click();
            }, 120);
        };

        const onKeyDownCancelHold = (event: KeyboardEvent) => {
            if (!posterSelectTarget || isConfirmKey(event)) return;
            clearPosterSelectHold();
        };

        window.addEventListener('keydown', onKeyDown, true);
        window.addEventListener('keyup', onKeyUp, true);
        window.addEventListener('keydown', onKeyDownCancelHold, true);
        window.addEventListener('smp-tv-focus-posters', onFocusPosters);
        window.addEventListener(PLAYER_TV_HOME_READY_EVENT, onHomeReady);
        document.addEventListener('focusin', onFocusIn, true);
        window.addEventListener('popstate', onNavigate);
        window.addEventListener(PLAYER_NAVIGATE_EVENT, onNavigate);
        // Do not sync on focusout — WebView activeElement is unreliable mid-blur and
        // was leaving data-tv-focused on the first poster of other rails.
        syncPosterFocusAttr();
        restoreTvFocusWhenReady();
        return () => {
            window.__SMP_HANDLE_BACK__ = handleAppBack;
            clearPosterSelectHold();
            stopBrowseHold();
            stopEpisodeHold();
            window.removeEventListener('keydown', onKeyDown, true);
            window.removeEventListener('keyup', onKeyUp, true);
            window.removeEventListener('keydown', onKeyDownCancelHold, true);
            window.removeEventListener('smp-tv-focus-posters', onFocusPosters);
            window.removeEventListener(PLAYER_TV_HOME_READY_EVENT, onHomeReady);
            document.removeEventListener('focusin', onFocusIn, true);
            window.removeEventListener('popstate', onNavigate);
            window.removeEventListener(PLAYER_NAVIGATE_EVENT, onNavigate);
        };
    }, [enabled]);
};
