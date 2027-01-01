import test from 'node:test';
import assert from 'node:assert/strict';
import { transformSync } from 'esbuild';
import fs from 'node:fs';
import vm from 'node:vm';

const load = () => {
    const source = fs.readFileSync(new URL('./posterSetsDashboardUtils.ts', import.meta.url), 'utf8');
    const code = transformSync(source, { loader: 'ts', format: 'cjs', target: 'es2020' }).code;
    const sandbox = { module: { exports: {} } };
    vm.runInNewContext(`(function(module){${code}\n})(module)`, sandbox);
    return sandbox.module.exports;
};

test('Discover Search hides leftover TPDB recently-added catalogs', () => {
    const { shouldShowSearchSetGrid, isTpdbDiscoverCatalogContext } = load();
    assert.equal(isTpdbDiscoverCatalogContext('ThePosterDB · Recently added'), true);
    assert.equal(isTpdbDiscoverCatalogContext('ThePosterDB · Following'), true);
    assert.equal(isTpdbDiscoverCatalogContext('ted lasso'), false);

    assert.equal(shouldShowSearchSetGrid({
        searchMode: 'title',
        setCount: 12,
        searchContext: 'ThePosterDB · Recently added',
    }), false);
    assert.equal(shouldShowSearchSetGrid({
        searchMode: 'recent',
        setCount: 12,
        searchContext: 'ThePosterDB · Recently added',
    }), false);
    assert.equal(shouldShowSearchSetGrid({
        searchMode: 'title',
        setCount: 8,
        searchContext: 'ted lasso',
    }), true);
    assert.equal(shouldShowSearchSetGrid({
        searchMode: 'creator',
        setCount: 4,
        searchContext: '@kaster',
    }), true);
    assert.equal(shouldShowSearchSetGrid({
        searchMode: 'title',
        setCount: 0,
        searchContext: 'ted lasso',
    }), false);
});

test('Discover Search filters by media type and sorts sets', () => {
    const { filterAndSortSearchSets, normalizeSearchSetsMediaFilter, normalizeSearchSetsSort } = load();
    const sets = [
        { setId: '100', title: 'b movie', mediaType: 'movie', posterCount: 3 },
        { setId: '300', title: 'A show', mediaType: 'show', posterCount: 12 },
        { setId: '200', title: 'c tv', mediaType: 'tv', posterCount: 5 },
        { setId: '400', title: 'Marvel boxset', mediaType: 'collection', posterCount: 8 },
        { setId: 'x', title: 'mystery', mediaType: null, posterCount: null },
    ];
    const ids = (list) => Array.from(list, (set) => set.setId);
    assert.deepEqual(ids(filterAndSortSearchSets(sets, 'all', 'default')), ['100', '300', '200', '400', 'x']);
    assert.deepEqual(ids(filterAndSortSearchSets(sets, 'show', 'default')), ['300', '200']);
    assert.deepEqual(ids(filterAndSortSearchSets(sets, 'movie', 'default')), ['100', '400']);
    assert.deepEqual(ids(filterAndSortSearchSets(sets, 'all', 'newest')), ['400', '300', '200', '100', 'x']);
    assert.deepEqual(ids(filterAndSortSearchSets(sets, 'all', 'oldest')), ['100', '200', '300', '400', 'x']);
    assert.deepEqual(ids(filterAndSortSearchSets(sets, 'all', 'title')), ['300', '100', '200', '400', 'x']);
    assert.deepEqual(ids(filterAndSortSearchSets(sets, 'all', 'posters')), ['300', '400', '200', '100', 'x']);
    assert.equal(sets.length, 5, 'input is not mutated');
    assert.equal(normalizeSearchSetsMediaFilter('bogus'), 'all');
    assert.equal(normalizeSearchSetsSort('bogus'), 'default');
});

test('a failed job finds the watch for its set url', () => {
    const { findWatchForSetUrl } = load();
    const watches = [
        { id: 'a', url: 'https://mediux.io/tv/1399' },
        { id: 'b', url: 'https://theposterdb.com/set/440211' },
    ];
    assert.equal(findWatchForSetUrl(watches, 'https://theposterdb.com/set/440211/?ref=x')?.id, 'b');
    assert.equal(findWatchForSetUrl(watches, 'HTTPS://MEDIUX.IO/tv/1399/')?.id, 'a');
    assert.equal(findWatchForSetUrl(watches, 'https://theposterdb.com/set/1'), null);
    assert.equal(findWatchForSetUrl(watches, ''), null);
    assert.equal(findWatchForSetUrl([], 'https://mediux.io/tv/1399'), null);
});
