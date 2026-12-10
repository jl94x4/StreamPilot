// Writes the UI catalogs the page uses (client/discovery/i18n/<locale>.ts) as flat dotted-key JSON for the Android app:
// plex-client/android/app/src/main/assets/i18n/<locale>.json. The native `Strings` source reads them (same lookup rules as
// createDiscoverTranslate: dotted path, `_plural` when count != 1, {name} placeholders, English then the key as fallbacks).
import { build } from 'esbuild';
import { mkdirSync, writeFileSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

const root = resolve(new URL('..', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const locales = ['en', 'fr', 'de', 'es', 'pt-BR', 'it', 'ja', 'pl', 'nl', 'ru'];
const outDir = join(root, 'plex-client', 'android', 'app', 'src', 'main', 'assets', 'i18n');
mkdirSync(outDir, { recursive: true });
const tmp = mkdtempSync(join(tmpdir(), 'i18n-'));

const flatten = (node, prefix, out) => {
    for (const [k, v] of Object.entries(node || {})) {
        const key = prefix ? `${prefix}.${k}` : k;
        if (typeof v === 'string') out[key] = v;
        else if (v && typeof v === 'object') flatten(v, key, out);
    }
    return out;
};

let total = 0;
for (const code of locales) {
    const name = code;
    const exportName = code === 'pt-BR' ? 'ptBR' : code;
    const outfile = join(tmp, `${code}.mjs`);
    await build({ entryPoints: [join(root, 'client', 'discovery', 'i18n', `${name}.ts`)], bundle: true, format: 'esm', outfile, logLevel: 'silent' });
    const mod = await import(pathToFileURL(outfile).href);
    const catalog = mod[exportName] || mod[Object.keys(mod)[0]];
    const flat = flatten(catalog, '', {});
    writeFileSync(join(outDir, `${code}.json`), JSON.stringify(flat));
    total += Object.keys(flat).length;
}
rmSync(tmp, { recursive: true, force: true });
console.log(`i18n: ${locales.length} catalogs, ${total} strings -> ${outDir}`);
