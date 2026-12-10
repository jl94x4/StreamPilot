/**
 * Watch Together over Open Watch Party (https://openwatch.party), an open protocol with public relays.
 * Everyone plays their own copy; the relay only carries room state (play, pause, seek, rate).
 *
 * This file is the glue between the SDK and the app: describing a title for a room, finding the viewer's
 * own copy of the room's title in their Plex libraries, and shaping the SDK's party state into the
 * room state the rest of Watch Together already uses.
 */
import { PartyError, Relays, WatchParty, formatCode, type Candidate, type Media, type PartyState, type Resolver } from 'openwatchparty';
import { fetchMediaPlayerItem, resolveWatchTogetherLocalItem } from './api';
import type { PlayerItem } from './types';
import type { WtRoomState } from './watchTogetherClient';

// The SDK uses Promise.withResolvers (Chrome 119). Older TV WebViews lack it.
if (typeof (Promise as any).withResolvers !== 'function') {
    (Promise as any).withResolvers = function withResolvers<T>() {
        let resolve!: (value: T | PromiseLike<T>) => void;
        let reject!: (reason?: unknown) => void;
        const promise = new Promise<T>((res, rej) => { resolve = res; reject = rej; });
        return { promise, resolve, reject };
    };
}

export type OwpParty = WatchParty<PlayerItem>;

let sharedRelays: Relays | null = null;
/** One relay list for the whole app (the public Open Watch Party relays). */
export const getOwpRelays = (): Relays => {
    if (!sharedRelays) sharedRelays = Relays.public();
    return sharedRelays;
};

const clean = (text: unknown, max = 200): string => (
    String(text ?? '')
        .replace(/[\u0000-\u001f\u007f-\u009f؜‎‏‪-‮⁦-⁩]/g, ' ')
        .replace(/\s+/g, ' ')
        .trim()
        .slice(0, max)
);

/** Display name for the room: 1–32 characters. */
export const owpDisplayName = (name: string): string => clean(name, 32) || 'Guest';

const idsOf = (item: Pick<PlayerItem, 'externalIds' | 'tmdbId' | 'plexGuid'> | null | undefined, plexGuid?: string | null): Record<string, string> => {
    const ids: Record<string, string> = {};
    if (!item) return ids;
    const external = (item as any).externalIds || {};
    const imdb = String(external.imdb || '').replace(/^imdb:\/\//, '').trim();
    if (/^tt\d+$/.test(imdb)) ids.imdb = imdb;
    const tmdb = Number(external.tmdb || (item as any).tmdbId || 0);
    if (Number.isFinite(tmdb) && tmdb > 0) ids.tmdb = String(Math.floor(tmdb));
    const tvdb = String(external.tvdb || '').replace(/^tvdb:\/\//, '').trim();
    if (/^\d+$/.test(tvdb)) ids.tvdb = tvdb;
    const guid = String(plexGuid ?? item.plexGuid ?? '').trim();
    if (guid.startsWith('plex://')) ids.plex = guid;
    return ids;
};

const guidsOf = (ids: Readonly<Record<string, string>> | undefined): string[] => {
    const out: string[] = [];
    if (!ids) return out;
    if (ids.plex) out.push(ids.plex);
    if (ids.imdb) out.push(`imdb://${ids.imdb}`);
    if (ids.tmdb) out.push(`tmdb://${ids.tmdb}`, `themoviedb://${ids.tmdb}`);
    if (ids.tvdb) out.push(`tvdb://${ids.tvdb}`, `thetvdb://${ids.tvdb}`);
    return out;
};

/** How a title is described to a room, or null when it can't be (no length, or not a movie/episode/video). */
export const describePlayerItem = async (item: PlayerItem): Promise<Media | null> => {
    const durationMs = Math.floor(Number(item.durationMs) || 0);
    if (durationMs < 1 || durationMs > 604800000) return null;
    const type = String(item.type || '').toLowerCase();
    const kind = type === 'episode' ? 'episode' : type === 'movie' ? 'movie' : 'video';
    const title = clean(kind === 'episode' ? (item.episodeTitle || item.title) : item.title) || 'Untitled';
    const year = Number(item.year) > 0 ? Math.floor(Number(item.year)) : undefined;
    if (kind !== 'episode') {
        return {
            kind,
            title,
            ...(kind === 'movie' && year ? { year } : {}),
            ...(kind === 'movie' ? { ids: idsOf(item) } : {}),
            durationMs,
        };
    }
    let showItem: PlayerItem | null = null;
    const showKey = String(item.grandparentRatingKey || '').trim();
    if (showKey) {
        try {
            showItem = (await fetchMediaPlayerItem(showKey, { core: true, serverId: item.serverId || null })).item;
        } catch {
            showItem = null;
        }
    }
    const showTitle = clean(showItem?.title || item.showTitle) || 'Unknown show';
    const showYear = Number(showItem?.year) > 0 ? Math.floor(Number(showItem?.year)) : undefined;
    const season = Number(item.parentIndex);
    const episode = Number(item.index);
    return {
        kind: 'episode',
        title,
        series: {
            title: showTitle,
            ...(showYear ? { year: showYear } : {}),
            ids: idsOf(showItem, item.showPlexGuid || showItem?.plexGuid),
        },
        ...(Number.isFinite(season) && season >= 0 ? { season: Math.floor(season) } : {}),
        ...(Number.isFinite(episode) && episode >= 0 ? { episode: Math.floor(episode) } : {}),
        durationMs,
    };
};

const candidateOf = (item: PlayerItem): Candidate<PlayerItem> => ({
    id: `${item.serverId || ''}:${item.ratingKey}`,
    ref: item,
    ...(Number(item.durationMs) > 0 ? { durationMs: Math.floor(Number(item.durationMs)) } : {}),
});

const usable = (item: PlayerItem | null | undefined): item is PlayerItem => Boolean(
    item?.ratingKey && (item.canPlay || item.type === 'movie' || item.type === 'episode' || item.type === 'video'),
);

/** Finds the viewer's own copy of the room's title in their Plex libraries. */
export const owpLibraryResolver: Resolver<PlayerItem> = {
    async resolve(media) {
        try {
            if (media.kind === 'episode') {
                const series = media.series;
                if (!series || media.season == null || media.episode == null) return [];
                const found = await resolveWatchTogetherLocalItem({
                    guids: guidsOf(series.ids),
                    tmdbId: series.ids?.tmdb ? Number(series.ids.tmdb) : null,
                    year: series.year ?? null,
                    title: series.title,
                    mediaType: 'show',
                });
                const show = found?.item;
                if (!show?.ratingKey) return [];
                const showPage = await fetchMediaPlayerItem(show.ratingKey, { serverId: show.serverId || null });
                const season = (showPage.children || []).find((row) => Number(row.index) === media.season);
                if (!season?.ratingKey) return [];
                const seasonPage = await fetchMediaPlayerItem(season.ratingKey, { serverId: show.serverId || season.serverId || null });
                const episode = (seasonPage.children || []).find((row) => Number(row.index) === media.episode);
                return usable(episode) ? [candidateOf(episode)] : [];
            }
            const found = await resolveWatchTogetherLocalItem({
                guids: guidsOf(media.ids),
                tmdbId: media.ids?.tmdb ? Number(media.ids.tmdb) : null,
                year: media.year ?? null,
                title: media.title,
                mediaType: media.kind === 'movie' ? 'movie' : 'video',
            });
            return usable(found?.item) ? [candidateOf(found.item as PlayerItem)] : [];
        } catch {
            return [];
        }
    },
};

/** The room as the rest of Watch Together sees it. */
export const roomStateOfParty = (state: PartyState<PlayerItem>, positionMs: number | null): WtRoomState | null => {
    const room = state.room;
    if (!room) return null;
    const media = state.media;
    const host = room.participants.find((row) => row.host);
    const choice = state.choice?.ref || null;
    const code = formatCode(room.code);
    return {
        roomId: code,
        inviteCode: code,
        hostUserId: host?.peerId || '',
        ratingKey: choice?.ratingKey || '',
        serverId: String(choice?.serverId || ''),
        title: media?.title || choice?.title || 'Watch Together',
        mediaType: media?.kind || 'movie',
        thumb: choice?.thumb || null,
        playing: room.phase === 'playing',
        positionMs: Math.max(0, Math.floor(positionMs ?? room.positionMs ?? 0)),
        participants: room.participants.map((row) => ({
            userId: row.peerId,
            displayName: row.name,
            clientId: row.peerId,
            buffering: row.player === 'buffering',
        })),
    };
};

/** A person-readable reason for a failed room action. */
export const owpErrorMessage = (error: unknown): string => {
    const code = error instanceof PartyError ? String((error as any).code || '') : '';
    switch (code) {
        case 'room_not_found': return 'No room with that code. Check it and try again.';
        case 'room_full': return 'That room is full.';
        case 'invalid_code': return 'That code does not look right. Codes are six letters and numbers.';
        case 'locked': return 'The host has locked that room.';
        case 'unreachable': return 'Could not reach the Watch Together relay. Check your internet connection.';
        case 'relay_full': return 'The Watch Together relay is busy. Try again in a moment.';
        default: return error instanceof Error && error.message ? error.message : 'Could not start Watch Together.';
    }
};

export const OWP_CLIENT_NAME = 'StreamPilot/1.0';
export const createOwpParty = (name: string): OwpParty => new WatchParty<PlayerItem>({
    relays: getOwpRelays(),
    client: OWP_CLIENT_NAME,
    name: owpDisplayName(name),
    resolver: owpLibraryResolver,
});
