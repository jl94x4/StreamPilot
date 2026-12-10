// usage: node ev.cjs <wsUrl> <jsFile>
const WebSocket = require(process.env.WSMOD);
const fs = require('fs');
const ws = new WebSocket(process.argv[2]);
ws.on('open', () => ws.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate', params: { expression: fs.readFileSync(process.argv[3], 'utf8'), returnByValue: true, awaitPromise: true } })));
ws.on('message', (m) => { const d = JSON.parse(m); if (d.id === 1) { const r = d.result.result; console.log(typeof r.value === 'string' ? r.value : JSON.stringify(r.value ?? d.result, null, 1)); ws.close(); } });
