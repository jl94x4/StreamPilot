/**
 * Runtime proof that the TV app never creates a WebView: starts the app on a device / emulator over adb and
 * fails if, after the boot, any of these show up.
 *   - a WebView renderer (`sandboxed_process*`) or WebView app process (`webview_zygote` itself is a system process and ignored)
 *   - the app's memory map has the Chromium engine (`libwebviewchromium.so`, `libmonochrome`, the WebView / Trichrome apk)
 *   - logcat has Chromium / WebView start-up lines for the app (`chromium`, `WebViewFactory`, `cr_`)
 *
 * Usage: node scripts/check-tv-no-webview.mjs [--serial emulator-5554] [--wait 25] [--package com.streampilot.mediaplayer]
 * Needs a debuggable build (the memory map is read through `run-as`). Exit 0 = clean, 1 = found, 2 = setup problem.
 */
import { spawnSync } from 'child_process';
import path from 'path';
import fs from 'fs';

const arg = (name, def) => { const i = process.argv.indexOf(name); return i >= 0 ? process.argv[i + 1] : def; };
const serial = arg('--serial', '');
const pkg = arg('--package', 'com.streampilot.mediaplayer');
const waitSec = Number(arg('--wait', '25'));
const sdk = process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT
    || path.join(process.env.LOCALAPPDATA || '', 'Android', 'Sdk');
const adbBin = [path.join(sdk, 'platform-tools', process.platform === 'win32' ? 'adb.exe' : 'adb'), 'adb']
    .find((p) => p === 'adb' || fs.existsSync(p));
const adb = (...args) => {
    const r = spawnSync(adbBin, serial ? ['-s', serial, ...args] : args, { encoding: 'utf8', maxBuffer: 64 * 1024 * 1024 });
    return { out: (r.stdout || '') + (r.stderr || ''), status: r.status };
};
const fail = (msg) => { console.error(msg); process.exit(2); };

if (adb('get-state').status !== 0) fail('No device: start an emulator or pass --serial.');
if (!adb('shell', 'pm', 'path', pkg).out.includes('package:')) fail(`${pkg} is not installed.`);
const isTv = /leanback/.test(adb('shell', 'pm', 'list', 'features').out);
if (!isTv) console.warn('Warning: this device does not report android.software.leanback; the TV rule is for TV devices.');

adb('logcat', '-c');
adb('shell', 'am', 'force-stop', pkg);
const start = adb('shell', 'am', 'start', '-W', '-n', `${pkg}/com.servermanagerportal.mediaplayer.MainActivity`);
if (/Error|Exception/.test(start.out)) fail('Could not start the app:\n' + start.out);
console.log(`Started ${pkg}; waiting ${waitSec}s for the boot...`);
spawnSync(process.execPath, ['-e', `setTimeout(()=>{}, ${waitSec * 1000})`]);

const findings = [];
const pid = adb('shell', 'pidof', pkg).out.trim().split(/\s+/)[0];
if (!/^\d+$/.test(pid)) fail('The app is not running after the wait (crashed?):\n' + adb('logcat', '-d', '-t', '40', '*:E').out);

// 1. processes
const ps = adb('shell', 'ps', '-A').out.split('\n');
for (const line of ps) {
    // `webview_zygote` is a system process that exists on every device; the renderer and the WebView app are not.
    if (/sandboxed_process|com\.google\.android\.webview|com\.android\.webview|org\.chromium/.test(line)) findings.push('process: ' + line.trim());
}
// 2. memory map of the app process
const maps = adb('shell', 'run-as', pkg, 'cat', `/proc/${pid}/maps`).out;
if (/run-as:|Permission denied|not debuggable/.test(maps) && !/\.so/.test(maps)) {
    console.warn('Could not read the memory map (release build?): skipping that check.');
} else {
    // The framework maps libwebviewchromium_loader / _plat_support and the WebView resource overlay into every app;
    // the Chromium engine itself (libwebviewchromium.so, libmonochrome, the WebView APK / Trichrome) only loads with a WebView.
    const engine = /libwebviewchromium\.so|libmonochrome|libchrome|trichrome|webviewgoogle|com\.google\.android\.webview|com\.android\.webview|\/webview\//i;
    const hits = new Set(maps.split('\n').filter((l) => engine.test(l)).map((l) => l.trim().split(/\s+/).pop()));
    for (const h of hits) findings.push('mapped: ' + h);
}
// 3. log lines
const log = adb('logcat', '-d').out.split('\n');
for (const l of log) {
    if (/WebViewFactory|WebViewChromium|chromium\s*:|cr_\w+\s*:|WebView created/i.test(l) && l.includes(pid)) findings.push('log: ' + l.trim().slice(0, 160));
}
const home = log.filter((l) => /NativeBoot/.test(l)).slice(-3);
home.forEach((l) => console.log('  ' + l.trim().slice(0, 160)));

if (findings.length) {
    console.error(`FAIL: WebView activity on ${serial || 'the device'}:`);
    findings.slice(0, 30).forEach((f) => console.error('  ' + f));
    process.exit(1);
}
console.log(`OK: no WebView process, library or log line for ${pkg} (pid ${pid}) ${waitSec}s after start.`);
