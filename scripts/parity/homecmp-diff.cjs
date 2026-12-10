// usage: node homecmp-diff.cjs <out.json>  -- hub ids, order and counts, JS against Kotlin
const r = JSON.parse(require('fs').readFileSync(process.argv[2], 'utf8'));
const short = (s) => s.replace(/[0-9a-f]{40}/g, (m) => m.slice(0, 4));
const a = r.js.hubs.map(short), b = r.kt.hubs.map(short);
const id = (s) => s.replace(/#\d+H?$/, '');
console.log(`full=${r.full} js ${r.jsMs}ms kotlin ${r.ktMs}ms partial js=${r.js.partial} kt=${r.kt.partial} hubs js=${a.length} kt=${b.length} cw js=${r.js.cw} kt=${r.kt.cw} libs same=${r.js.libs.join() === r.kt.libs.join()}`);
console.log('ids+order identical:', a.map(id).join() === b.map(id).join());
const n = Math.max(a.length, b.length);
for (let i = 0; i < n; i++) if (a[i] !== b[i]) console.log(i, 'js', a[i], '| kt', b[i]);
