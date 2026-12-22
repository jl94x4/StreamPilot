/**
 * Read-only report of approved requests whose Sonarr/Radarr entry is not the requested title.
 * Only sends GET requests and changes nothing.
 *
 *   node lib/portal-request/findWrongArrAdds.js
 *
 * Uses CONFIG_DIR (the same folder the portal uses).
 */
import fs from 'fs/promises';
import { fileURLToPath } from 'url';
import path from 'path';
import { getArrInstances, isArrInstanceReady } from '../arr-service.js';
import { CONFIG_PATH, REQUESTS_DIR } from '../data-paths.js';
import { createJsonRequestStore } from './requestStore.js';
import { normalizeSeriesTitleKey } from './sonarrSeriesMatch.js';

/**
 * @param {object[]} records stored portal requests
 * @param {Map<string, object[]>} libraries arr instance id → series or movie list
 */
export const findWrongArrAdds = (records = [], libraries = new Map()) => {
    const findings = [];
    for (const record of records) {
        const entityId = Number(record?.meta?.arrEntityId);
        const instanceId = String(record?.meta?.arrInstanceId || record?.arrInstanceId || '');
        const wantedTmdb = Number(record?.tmdbId);
        if (!(entityId > 0) || !(wantedTmdb > 0) || !libraries.has(instanceId)) continue;
        const entity = libraries.get(instanceId).find((row) => Number(row?.id) === entityId);
        if (!entity) continue; // Already removed from the library.
        const foundTmdb = Number(entity.tmdbId) || 0;
        if (foundTmdb === wantedTmdb) continue;
        const keyOf = (value) => normalizeSeriesTitleKey(String(value || '').replace(/\s*\((?:19|20)\d{2}\)\s*$/, ''));
        if (!foundTmdb && keyOf(entity.title) === keyOf(record.title)) continue;
        findings.push({
            verdict: foundTmdb ? 'WRONG' : 'CHECK',
            requestId: record.id,
            requested: `${record.title}${record.year ? ` (${record.year})` : ''} [TMDB ${wantedTmdb}]`,
            found: `${entity.title}${entity.year ? ` (${entity.year})` : ''} [TMDB ${foundTmdb || 'none'}]`,
            path: entity.path || '',
            addedByRequest: record.meta?.arrCreated !== false,
        });
    }
    return findings;
};

const main = async () => {
    const config = JSON.parse(await fs.readFile(CONFIG_PATH, 'utf8'));
    const libraries = new Map();
    for (const instance of getArrInstances(config).filter(isArrInstanceReady)) {
        const resource = { sonarr: 'series', radarr: 'movie' }[instance.type];
        if (!resource) continue;
        const response = await fetch(`${String(instance.url).replace(/\/+$/, '')}/api/v3/${resource}`, {
            headers: { 'X-Api-Key': instance.apiKey, Accept: 'application/json' },
        });
        if (!response.ok) throw new Error(`${instance.name}: HTTP ${response.status}`);
        libraries.set(instance.id, await response.json());
    }
    const records = await createJsonRequestStore({ dataDir: REQUESTS_DIR }).list();
    const findings = findWrongArrAdds(records, libraries);
    console.log(`Checked ${records.length} requests against ${libraries.size} library instance(s): ${findings.length} to look at.`);
    for (const f of findings) {
        console.log(`\n${f.verdict}  request #${f.requestId}: asked for ${f.requested}`);
        console.log(`       library has ${f.found}  ${f.path}`);
        console.log(`       ${f.addedByRequest ? 'Added by this request.' : 'Was already in the library; this request changed its monitoring/tags and started a search.'}`);
    }
};

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
    main().catch((error) => {
        console.error(error.message);
        process.exitCode = 1;
    });
}
