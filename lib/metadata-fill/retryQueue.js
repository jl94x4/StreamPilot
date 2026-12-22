/**
 * Persist failed Metadata Fill jobs for later retry.
 */

import {
    MAX_RETRY,
    newMetadataFillId,
    readRetryQueue,
    writeRetryQueue,
} from './store.js';

const fingerprint = (item = {}) => {
    if (item.ratingKey) return `rk:${item.ratingKey}`;
    const se = `S${item.seasonNumber ?? 'x'}E${item.episodeNumber ?? 'x'}`;
    const id = item.tvdbId || item.tmdbId || item.imdbId || item.showTitle || '';
    return `${id}:${se}:${item.filePath || ''}`;
};

export const enqueueRetryItem = async (item = {}) => {
    const queue = await readRetryQueue();
    const fp = fingerprint(item);
    const existing = queue.items.find((row) => fingerprint(row) === fp);
    if (existing) {
        existing.lastError = item.reason || item.lastError || existing.lastError;
        existing.updatedAt = new Date().toISOString();
        existing.attempts = Number(existing.attempts) || 0;
        await writeRetryQueue(queue);
        return existing;
    }
    const row = {
        id: newMetadataFillId(),
        enqueuedAt: new Date().toISOString(),
        updatedAt: new Date().toISOString(),
        attempts: 0,
        lastError: item.reason || null,
        filePath: item.filePath || null,
        seasonNumber: item.seasonNumber ?? null,
        episodeNumber: item.episodeNumber ?? null,
        tmdbId: item.tmdbId || null,
        tvdbId: item.tvdbId || null,
        imdbId: item.imdbId || null,
        showTitle: item.showTitle || null,
        ratingKey: item.ratingKey ? String(item.ratingKey) : null,
        source: item.source || 'retry',
    };
    queue.items.unshift(row);
    await writeRetryQueue({ items: queue.items.slice(0, MAX_RETRY) });
    return row;
};

export const listRetryQueue = async () => readRetryQueue();

export const removeRetryItem = async (id) => {
    const queue = await readRetryQueue();
    const next = queue.items.filter((row) => String(row.id) !== String(id));
    await writeRetryQueue({ items: next });
    return { ok: true, removed: queue.items.length - next.length };
};

export const clearRetryQueue = async () => {
    await writeRetryQueue({ items: [] });
    return { ok: true };
};

/** How long an unfinished episode is kept being retried. */
export const RETRY_WINDOW_MS = 14 * 24 * 60 * 60 * 1000;

const runRetryPass = async ({
    config,
    baseUrl,
    token,
    rewrite = [],
    limit = 10,
    minAgeMs = 0,
    fetchImpl = fetch,
} = {}) => {
    // Dynamic import avoids circular dependency with job.js (which enqueues retries).
    const { fillEpisodeByFile, fillEpisodeByRatingKey } = await import('./job.js');
    const queue = await readRetryQueue();
    const now = Date.now();
    const lastTried = (item) => Date.parse(item.lastAttemptAt || '') || 0;
    const expired = queue.items.filter((item) => now - Date.parse(item.enqueuedAt || '') > RETRY_WINDOW_MS);
    // Longest-waiting first, so a big queue is worked through rather than its head over and over.
    const batch = queue.items
        .filter((item) => !expired.includes(item) && now - lastTried(item) >= minAgeMs)
        .sort((a, b) => lastTried(a) - lastTried(b))
        .slice(0, Math.min(50, Math.max(1, limit)));
    const results = [];

    for (const item of batch) {
        item.attempts = (Number(item.attempts) || 0) + 1;
        item.lastAttemptAt = new Date().toISOString();
        const shared = {
            config, baseUrl, token, rewrite, fetchImpl,
            source: 'retry-queue',
            enqueueRetry: false,
            quietSkips: true,
        };
        try {
            const result = item.ratingKey
                ? await fillEpisodeByRatingKey({ ...shared, ratingKey: item.ratingKey })
                : await fillEpisodeByFile({
                    ...shared,
                    filePath: item.filePath,
                    seasonNumber: item.seasonNumber,
                    episodeNumber: item.episodeNumber,
                    tmdbId: item.tmdbId,
                    tvdbId: item.tvdbId,
                    imdbId: item.imdbId,
                    showTitle: item.showTitle,
                    initialDelayMs: 0,
                    retries: 2,
                    retryDelayMs: 3000,
                });
            const done = !!result?.ok && !result.pending;
            if (!done) item.lastError = result?.reason || 'still-incomplete';
            results.push({ id: item.id, ok: done, removed: done, result });
        } catch (error) {
            item.lastError = error?.message || String(error);
            results.push({ id: item.id, ok: false, removed: false, error: item.lastError });
        }
        item.updatedAt = new Date().toISOString();
    }

    // Read again: imports may have queued more while this pass ran.
    const latest = await readRetryQueue();
    const drop = new Set([...expired.map((item) => item.id), ...results.filter((r) => r.removed).map((r) => r.id)]);
    const tried = new Map(batch.map((item) => [item.id, item]));
    const remaining = latest.items
        .filter((item) => !drop.has(item.id))
        .map((item) => tried.get(item.id) || item);
    await writeRetryQueue({ items: remaining });

    return {
        ok: true,
        processed: results.length,
        removed: results.filter((r) => r.removed).length,
        expired: expired.length,
        remaining: remaining.length,
        results,
    };
};

let running = null;

/**
 * Process up to `limit` retry items. Finished and expired items are removed.
 * A second caller joins the pass already under way.
 */
export const processRetryQueue = (options = {}) => {
    if (!running) running = runRetryPass(options).finally(() => { running = null; });
    return running;
};
