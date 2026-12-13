import assert from 'node:assert/strict';
import test from 'node:test';
import { createLibraryAvailability } from './libraryAvailability.js';

// #235: a search / browse list of titles must never ask Sonarr to look each one up (series/lookup reaches Skyhook; a
// list fanned that out all at once and stalled / crashed Sonarr).
test('enrichItems on a list of shows makes no per-title Sonarr lookups', async () => {
    const calls = [];
    const fetchImpl = async (url) => {
        const text = String(url);
        calls.push(text);
        const body = /\/series(\?|$)/.test(text) && !/lookup/.test(text) ? [] : [];
        return { ok: true, status: 200, json: async () => body, text: async () => JSON.stringify(body), headers: { get: () => 'application/json' } };
    };
    const config = { arrInstances: [{ id: 's1', type: 'sonarr', name: 'Sonarr', url: 'http://sonarr.test', apiKey: 'key', enabled: true }] };
    const library = createLibraryAvailability(config, { resolveUrl: (u) => u, fetchImpl, upgraderItems: [], catalogTimeoutMs: 2000 });
    const items = Array.from({ length: 30 }, (_, i) => ({ mediaType: 'tv', id: 1000 + i, tmdbId: 1000 + i, name: `Show ${i}`, firstAirDate: '2020-01-01' }));
    const out = await library.enrichItems(items, { blockForCatalog: true });
    assert.equal(out.length, 30);
    assert.deepEqual(calls.filter((url) => /lookup/i.test(url)), []);
});
