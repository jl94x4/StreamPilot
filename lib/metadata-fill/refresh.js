/**
 * Re-check recent fills. Filled fields are locked, so Plex never improves them;
 * this updates a value we wrote when the sources now say something better.
 * A field someone has since edited is left alone.
 */

import { fetchEpisodeMetadata } from './sources.js';
import { createPlexMetadataClient } from './plexWrite.js';
import { appendMetadataFillLog, readMetadataFillLog } from './store.js';
import { showIdsForEpisode } from './job.js';
import { getMetadataFillOptions } from './settings.js';
import { RETRY_WINDOW_MS } from './retryQueue.js';

const FIELDS = ['title', 'summary', 'originallyAvailableAt'];

const comparable = (field, value) => (
    field === 'originallyAvailableAt'
        ? String(value || '').slice(0, 10)
        : String(value || '').replace(/\r\n/g, '\n').trim()
);

/**
 * From the activity log (newest first): what we wrote to each episode first
 * filled within the window. A revert or unlock ends our claim on the episode.
 */
export const recentFills = (log = [], now = Date.now()) => {
    const byKey = new Map();
    for (let i = log.length - 1; i >= 0; i -= 1) {
        const row = log[i];
        const key = String(row?.ratingKey || '');
        if (!key || row.dryRun) continue;
        if (row.reverted || row.unlocked) {
            byKey.delete(key);
        } else if (row.ok && !row.skipped && row.fields && row.after) {
            const entry = byKey.get(key) || { ratingKey: key, at: row.at, written: {}, sources: [] };
            for (const field of FIELDS) {
                if (row.fields[field]) entry.written[field] = row.after[field];
            }
            entry.sources = row.sources || entry.sources;
            byKey.set(key, entry);
        }
    }
    return [...byKey.values()].filter((entry) => now - Date.parse(entry.at) <= RETRY_WINDOW_MS);
};

export const refreshRecentFills = async ({
    config,
    baseUrl,
    token,
    rewrite = [],
    fetchImpl = fetch,
    plex = createPlexMetadataClient({ baseUrl, token, fetchImpl, rewrite }),
    log,
    record = appendMetadataFillLog,
} = {}) => {
    const options = getMetadataFillOptions(config);
    const entries = recentFills(log || await readMetadataFillLog());
    let updated = 0;
    for (const entry of entries) {
        try {
            const episode = await plex.getMetadata(entry.ratingKey);
            if (!episode || String(episode.type || '') !== 'episode') continue;
            const ours = FIELDS.filter((field) => (
                options.fields[field]
                && entry.written[field] !== undefined
                && comparable(field, episode[field]) === comparable(field, entry.written[field])
            ));
            if (!ours.length) continue;
            const ids = await showIdsForEpisode(plex, episode);
            const patch = await fetchEpisodeMetadata(config, ids, { fetchImpl });
            // A source that is down today must not swap a good value for a weaker one.
            const degraded = Object.values(patch.report || {}).some((status) => status.startsWith('error'))
                || entry.sources.some((name) => !patch.sources.includes(name));
            if (degraded) continue;
            const fields = {};
            for (const field of FIELDS) {
                fields[field] = ours.includes(field)
                    && !!patch[field]
                    && !(field === 'title' && options.requireTitleAgreement && patch.titleConflict)
                    && comparable(field, patch[field]) !== comparable(field, episode[field]);
            }
            if (!FIELDS.some((field) => fields[field])) continue;
            const before = Object.fromEntries(FIELDS.map((field) => [field, comparable(field, episode[field])]));
            const after = Object.fromEntries(FIELDS.map((field) => [field, fields[field] ? patch[field] : before[field]]));
            await plex.writeEpisodeFields(entry.ratingKey, patch, fields);
            await record({
                ok: true,
                ratingKey: entry.ratingKey,
                showRatingKey: String(episode.grandparentRatingKey || '') || null,
                showTitle: ids.showTitle,
                seasonNumber: ids.seasonNumber,
                episodeNumber: ids.episodeNumber,
                title: fields.title ? patch.title : before.title,
                summaryWritten: fields.summary,
                airDate: fields.originallyAvailableAt ? patch.originallyAvailableAt : undefined,
                sources: patch.sources,
                report: patch.report,
                fields,
                before,
                after,
                source: 'refresh',
                reversible: true,
            });
            updated += 1;
        } catch {
            // One unreadable episode must not stop the rest.
        }
    }
    return { ok: true, checked: entries.length, updated };
};
