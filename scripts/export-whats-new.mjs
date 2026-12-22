// Writes the release notes (NOTES_BY_VERSION in client/plex-client/ApkWhatsNew.tsx) as JSON for the native app:
// plex-client/android/app/src/main/assets/whats-new.json ({ "<version>": [{ title, items }] }). NativeWhatsNew reads it.
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { join, resolve } from 'node:path';

const root = resolve(new URL('..', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const src = readFileSync(join(root, 'client', 'plex-client', 'ApkWhatsNew.tsx'), 'utf8');
const start = src.search(/const NOTES_BY_VERSION[^=]*=\s*\{/);
if (start < 0) throw new Error('NOTES_BY_VERSION not found in ApkWhatsNew.tsx');
const open = src.indexOf('{', src.indexOf('=', start));
// the object literal ends at the first line that is just "};"
const end = src.slice(open).search(/\r?\n\};/);
if (end < 0) throw new Error('end of NOTES_BY_VERSION not found');
const literal = src.slice(open, open + end) + '\n}';
// plain data (strings, arrays, objects): evaluated as a JavaScript expression
const notes = Function(`"use strict"; return (${literal});`)();
// the app shows the last 100 changes: keep the newest releases holding twice that, so the file stays small
const parts = (v) => v.split('.').map((n) => Number.parseInt(n, 10) || 0);
const newer = (a, b) => { const x = parts(a), y = parts(b); for (let i = 0; i < 3; i++) if (x[i] !== y[i]) return y[i] - x[i]; return 0; };
let held = 0;
const kept = {};
for (const v of Object.keys(notes).sort(newer)) {
    if (held >= 200) break;
    kept[v] = notes[v];
    held += notes[v].reduce((n, section) => n + section.items.length, 0);
}
const outDir = join(root, 'plex-client', 'android', 'app', 'src', 'main', 'assets');
mkdirSync(outDir, { recursive: true });
writeFileSync(join(outDir, 'whats-new.json'), JSON.stringify(kept));
console.log(`whats-new: ${Object.keys(kept).length} of ${Object.keys(notes).length} versions -> ${join(outDir, 'whats-new.json')}`);
