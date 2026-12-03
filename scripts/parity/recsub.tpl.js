(async () => {
  const S = '__SERVER__';
  const raw = localStorage.getItem('plexClient.plexServers') || '';
  const list = (() => { try { return JSON.parse(raw).servers || []; } catch { return []; } })();
  const tokens = list.map((s) => s.accessToken).filter(Boolean);
  const accountTokens = [localStorage.getItem('plexClient.plexOwnerToken'), window.__PLEX_CLIENT__ && window.__PLEX_CLIENT__.sessionToken].concat(Object.keys(localStorage).filter((k) => /token/i.test(k)).map((k) => localStorage.getItem(k))).map((v) => String(v || '').trim()).filter((v) => v.length >= 8 && v.length < 400 && !v.includes('{'));
  const mask = (t) => tokens.concat(accountTokens).reduce((acc, tok) => acc.split(tok).join('TOKEN'), String(t));
  const cases = [
    ['download', '/api/media-player/item/740885/subtitles/download?server=' + S, 'POST', { key: '/library/streams/subtitle-hit-1?lang=en' }],
    ['download no key', '/api/media-player/item/740885/subtitles/download?server=' + S, 'POST', {}],
  ];
  let injected = false;
  const orig = window.fetch;
  const out = [];
  for (const [name, route, method, body] of cases) {
    const log = [];
    injected = false;
    window.fetch = async (...args) => {
      const url = String(args[0] && args[0].url || args[0]);
      const init = args[1] || {};
      const m = String(init.method || 'GET').toUpperCase();
      const passThrough = m === 'GET' && /\/library\/metadata\/\d+\?|\/library\/sections(\?|$)/.test(url) && !/\/refresh|\/analyze/.test(url);
      if (passThrough) {
        const res = await orig.apply(window, args);
        let text = await res.clone().text();
        if (injected && /\/library\/metadata\/\d+\?/.test(url)) {
          const j = JSON.parse(text);
          const media = j.MediaContainer.Metadata[0].Media[0];
          media.Part[0].Stream = (media.Part[0].Stream || []).concat([{ id: 987654, streamType: 3, codec: 'srt', key: '/library/streams/987654' }]);
          text = JSON.stringify(j);
          log.push({ url: mask(url), method: m, status: 200, body: mask(text), real: true });
          return new Response(text, { status: 200, headers: { 'content-type': 'application/json' } });
        }
        log.push({ url: mask(url), method: m, status: res.status, body: mask(text), real: true });
        return res;
      }
      if (m === 'PUT' && /\/subtitles\?/.test(url)) injected = true;
      const h = init.headers || {};
      const bodyInfo = init.body instanceof Uint8Array ? { bodyB64: btoa(String.fromCharCode(...init.body)), contentType: (init.headers || {})['Content-Type'] } : {};
      log.push({ ...bodyInfo, url: mask(url), method: m, headers: Object.keys(h).filter((k) => /session/i.test(k)).reduce((a, k) => ({ ...a, [k]: h[k] }), {}), status: 200, body: '{"MediaContainer":{"size":0}}' });
      return new Response('{"MediaContainer":{"size":0}}', { status: 200, headers: { 'content-type': 'application/json' } });
    };
    let result = null, error = null;
    try { result = await window.__plexDirectRequest(route, { method, body: body ? JSON.stringify(body) : undefined }); } catch (e) { error = String(e && e.message || e); }
    out.push({ name, route, method, body, result: JSON.parse(mask(JSON.stringify(result === undefined ? null : result))), error, requests: log });
  }
  window.fetch = orig;
  return JSON.stringify({ servers: list.map((s) => ({ id: s.id, name: s.name, uri: s.uri })), cases: out });
})()
