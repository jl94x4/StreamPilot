/**
 * Background upkeep: retry unfinished episodes every few hours and refresh recent fills daily.
 */

import { isMetadataFillEnabled } from './job.js';
import { processRetryQueue } from './retryQueue.js';
import { refreshRecentFills } from './refresh.js';
import { getMetadataFillOptions } from './settings.js';

const TICK_MS = 60 * 60 * 1000;
const RETRY_EVERY_MS = 6 * 60 * 60 * 1000;
const REFRESH_EVERY_MS = 24 * 60 * 60 * 1000;

export const startMetadataFillAuto = ({ loadConfig, resolvePlex }) => {
    let refreshedAt = 0;
    let busy = false;
    const tick = async () => {
        if (busy) return;
        busy = true;
        try {
            const config = await loadConfig();
            if (!isMetadataFillEnabled(config)) return;
            const plex = await resolvePlex(config);
            if (!plex?.baseUrl || !plex?.token) return;
            const target = { config, baseUrl: plex.baseUrl, token: plex.token, rewrite: plex.rewrite || [] };
            const options = getMetadataFillOptions(config);
            if (options.autoRetry) {
                // Each item waits six hours between tries; hourly ticks spread a long queue out.
                await processRetryQueue({ ...target, limit: 50, minAgeMs: RETRY_EVERY_MS });
            }
            if (options.autoRefresh && Date.now() - refreshedAt >= REFRESH_EVERY_MS) {
                refreshedAt = Date.now();
                await refreshRecentFills(target);
            }
        } catch (error) {
            console.warn('[metadata-fill] background upkeep failed:', error?.message || error);
        } finally {
            busy = false;
        }
    };
    const timer = setInterval(() => { void tick(); }, TICK_MS);
    timer.unref?.();
    return { tick, stop: () => clearInterval(timer) };
};
