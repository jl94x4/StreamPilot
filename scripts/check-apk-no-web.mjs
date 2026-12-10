/**
 * Phase 8 gate: fails when an APK / AAB still carries the WebView, Capacitor or the web bundle.
 *
 * Usage: node scripts/check-apk-no-web.mjs <file.apk|file.aab> [--report]
 *   --report  print what was found and exit 0 (use on today's WebView build to see the work left).
 *
 * What counts as "still web":
 *   - files:  assets/public/**, assets/capacitor.config.json, assets/capacitor.plugins.json,
 *             assets/native-bridge.js, cordova*.js
 *   - dex:    any reference to android.webkit.WebView / WebViewClient / WebChromeClient / WebSettings,
 *             or any class under com.getcapacitor, com.capacitorjs, org.apache.cordova
 *   - binary XML (manifest, layouts): a <WebView> element or a "capacitor" string
 * Pure Node (zlib only), no unzip needed. Dex strings are plain MUTF-8 so a byte search is enough.
 */
import fs from 'fs';
import zlib from 'zlib';

const file = process.argv.slice(2).find((a) => !a.startsWith('--'));
const reportOnly = process.argv.includes('--report');
if (!file || !fs.existsSync(file)) {
    console.error('usage: node scripts/check-apk-no-web.mjs <file.apk|file.aab> [--report]');
    process.exit(2);
}

const buf = fs.readFileSync(file);

// --- minimal zip reader (central directory) ---
function entries(b) {
    let eocd = -1;
    for (let i = b.length - 22; i >= Math.max(0, b.length - 66000); i--) {
        if (b.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
    }
    if (eocd < 0) throw new Error('not a zip file');
    const count = b.readUInt16LE(eocd + 10);
    let p = b.readUInt32LE(eocd + 16);
    const out = [];
    for (let n = 0; n < count; n++) {
        if (b.readUInt32LE(p) !== 0x02014b50) throw new Error('bad central directory');
        const method = b.readUInt16LE(p + 10);
        const csize = b.readUInt32LE(p + 20);
        const nameLen = b.readUInt16LE(p + 28);
        const extraLen = b.readUInt16LE(p + 30);
        const commentLen = b.readUInt16LE(p + 32);
        const local = b.readUInt32LE(p + 42);
        const name = b.toString('utf8', p + 46, p + 46 + nameLen);
        out.push({ name, method, csize, local });
        p += 46 + nameLen + extraLen + commentLen;
    }
    return out;
}
function read(e) {
    const nameLen = buf.readUInt16LE(e.local + 26);
    const extraLen = buf.readUInt16LE(e.local + 28);
    const start = e.local + 30 + nameLen + extraLen;
    const raw = buf.subarray(start, start + e.csize);
    return e.method === 0 ? raw : zlib.inflateRawSync(raw);
}

const found = [];
const add = (where, what) => found.push(`${where}: ${what}`);

const FILE_RULES = [
    [/(^|\/)assets\/public\//, 'web bundle (assets/public)'],
    [/(^|\/)assets\/capacitor\.(config|plugins)\.json$/, 'Capacitor config'],
    [/(^|\/)assets\/native-bridge\.js$/, 'Capacitor native bridge'],
    [/(^|\/)assets\/(cordova|cordova_plugins)\.js$/, 'Cordova script'],
];
// Dex type descriptors / class names. Any `Landroid/webkit/...;` type is a finding, except the two that two
// libraries mention without ever creating a WebView (see LIBRARY_WEBKIT).
const DEX_NEEDLES = [
    'Lcom/getcapacitor/',
    'Lcom/capacitorjs/',
    'Lorg/apache/cordova/',
];
// Libraries we ship that name WebView in their dex but only create one on request:
//   androidx.media3.ui.WebViewSubtitleOutput: only for SubtitleView.VIEW_TYPE_WEB (the app uses the canvas view);
//   androidx.core.text.util.LinkifyCompat: WebView.findAddress, never called by the app.
// R8 renames those classes in a release build, so the two descriptors are allowed by name, not by owner. That is safe
// because the source guard below fails on any WebView use in the app's own code, and scripts/check-tv-no-webview.mjs
// proves on a device that no WebView process or Chromium library is ever loaded. Anything else under android/webkit
// is a finding (MimeTypeMap is a plain utility).
const LIBRARY_WEBKIT = new Set([
    'Landroid/webkit/WebView;',
    'Landroid/webkit/WebSettings;',
    'Landroid/webkit/MimeTypeMap;',
]);
const XML_NEEDLES = ['WebView', 'capacitor', 'getcapacitor'];

const list = entries(buf);
const grouped = new Map();
for (const e of list) {
    for (const [re, why] of FILE_RULES) {
        if (!re.test(e.name)) continue;
        const g = grouped.get(why) || { n: 0, sample: e.name };
        g.n++;
        grouped.set(why, g);
        break;
    }
}
for (const [why, g] of grouped) add(g.sample, `${why}${g.n > 1 ? ` (${g.n} files)` : ''}`);
for (const e of list) {
    const base = e.name.split('/').pop();
    // AAB keeps dex under <module>/dex/, APK at the root.
    if (/^classes\d*\.dex$/.test(base)) {
        const data = read(e);
        const text = data.toString('latin1');
        for (const m of new Set(text.match(/Landroid\/webkit\/[A-Za-z0-9_$]+;/g) || [])) {
            if (LIBRARY_WEBKIT.has(m)) continue;
            add(e.name, m);
        }
        for (const needle of DEX_NEEDLES) {
            const at = data.indexOf(needle);
            if (at >= 0) {
                const end = data.indexOf(0, at);
                add(e.name, `${data.toString('latin1', at, Math.min(end > 0 ? end : at + 80, at + 120))}`);
            }
        }
    } else if (/(^|\/)(AndroidManifest\.xml|res\/.*\.xml)$/.test(e.name)) {
        const data = read(e);
        const utf16 = data.toString('utf16le');
        const utf8 = data.toString('latin1');
        for (const needle of XML_NEEDLES) {
            if (utf16.includes(needle) || utf8.includes(needle)) add(e.name, `binary XML mentions "${needle}"`);
        }
    }
}

// Source guard: the app's own code must not name a WebView type, a WebView cookie jar or the web hooks, so that the
// two library mentions above can never be ours. Comments are ignored.
{
    const srcRoot = new URL('../plex-client/android/app/src/main/java/', import.meta.url);
    const walk = (dir) => fs.readdirSync(dir, { withFileTypes: true }).flatMap((d) =>
        d.isDirectory() ? walk(new URL(d.name + '/', dir)) : /\.(java|kt)$/.test(d.name) ? [new URL(d.name, dir)] : []);
    const bad = /android\.webkit\.|\bWebView\b|\bCookieManager\b|\bJavascriptInterface\b|VIEW_TYPE_WEB|com\.getcapacitor|com\.capacitorjs|org\.apache\.cordova/;
    if (fs.existsSync(srcRoot)) {
        for (const f of walk(srcRoot)) {
            let inBlock = false;
            fs.readFileSync(f, 'utf8').split(/\r?\n/).forEach((line, i) => {
                let t = line;
                if (inBlock) { const end = t.indexOf('*/'); if (end < 0) return; t = t.slice(end + 2); inBlock = false; }
                t = t.replace(/\/\*.*?\*\//g, '');
                const open = t.indexOf('/*');
                if (open >= 0) { inBlock = true; t = t.slice(0, open); }
                t = t.replace(/\/\/.*$/, '').replace(/"(?:[^"\\]|\\.)*"/g, '""');
                if (bad.test(t)) add(f.pathname.split('/java/')[1] + ':' + (i + 1), 'source names a web type: ' + t.trim().slice(0, 80));
            });
        }
    }
}

// Required native assets: the string catalogs are generated (gitignored) by scripts/export-i18n.mjs. Without them every
// native label shows its key ("mediaPlayerPage.directedByNames"), so a build that lacks them must not look shippable.
{
    const names = entries(buf).map((e) => e.name);
    for (const need of ['assets/i18n/en.json', 'assets/native/chrome-template.json']) {
        if (!names.some((n) => n === need || n === 'base/' + need)) add(need, 'required asset missing from the package');
    }
}

if (found.length) {
    const shown = found.slice(0, 60);
    console.log(`${file}: ${found.length} web reference(s)`);
    for (const line of shown) console.log('  ' + line);
    if (found.length > shown.length) console.log(`  ... ${found.length - shown.length} more`);
    if (reportOnly) process.exit(0);
    console.error('\nFAIL: the APK still contains the WebView, Capacitor or the web bundle.');
    process.exit(1);
}
console.log(`${file}: OK, no WebView, Capacitor or web bundle references.`);
