import test from 'node:test';
import assert from 'node:assert/strict';
import {
    groupMainGridModules,
    isMainGridPlacement,
    normalizeHomeModulePlacement,
} from './home-module-placement.js';
import { normalizeHomeCustomModules } from '../home-custom-modules.js';

test('unknown or missing placement falls back to its own row', () => {
    assert.equal(normalizeHomeModulePlacement(undefined), 'section');
    assert.equal(normalizeHomeModulePlacement('middle'), 'section');
    assert.equal(normalizeHomeModulePlacement(' right-top '), 'right-top');
    assert.equal(isMainGridPlacement('left-bottom'), true);
    assert.equal(isMainGridPlacement('section'), false);
});

test('main grid modules are grouped by column and position, hidden ones skipped', () => {
    const modules = [
        { id: 'a', placement: 'right-top' },
        { id: 'b', placement: 'left-bottom' },
        { id: 'c' },
        { id: 'd', placement: 'right-top' },
        { id: 'e', placement: 'left-top' },
    ];
    const groups = groupMainGridModules(modules, ['customModule:e']);
    assert.deepEqual(groups['right-top'].map((m) => m.id), ['a', 'd']);
    assert.deepEqual(groups['left-bottom'].map((m) => m.id), ['b']);
    assert.deepEqual(groups['left-top'], []);
    assert.deepEqual(groups['right-bottom'], []);
});

test('server normalization keeps a grid placement and drops the default', () => {
    const [grid, row, bogus] = normalizeHomeCustomModules([
        { id: 'grid', title: 'Apps', mode: 'html', html: '<p>x</p>', placement: 'right-top' },
        { id: 'row', title: 'Row', mode: 'html', html: '<p>x</p>', placement: 'section' },
        { id: 'bogus', title: 'Bogus', mode: 'html', html: '<p>x</p>', placement: 'sideways' },
    ]);
    assert.equal(grid.placement, 'right-top');
    assert.equal(row.placement, undefined);
    assert.equal(bogus.placement, undefined);
});
