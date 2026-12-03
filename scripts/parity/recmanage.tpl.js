(async () => {
  const S = '__SERVER__';
  const raw = localStorage.getItem('plexClient.plexServers') || '';
  const list = (() => { try { return JSON.parse(raw).servers || []; } catch { return []; } })();
  const tokens = list.map((s) => s.accessToken).filter(Boolean);
  const accountTokens = [localStorage.getItem('plexClient.plexOwnerToken'), window.__PLEX_CLIENT__ && window.__PLEX_CLIENT__.sessionToken].concat(Object.keys(localStorage).filter((k) => /token/i.test(k)).map((k) => localStorage.getItem(k))).map((v) => String(v || '').trim()).filter((v) => v.length >= 8 && v.length < 400 && !v.includes('{'));
  const mask = (t) => tokens.concat(accountTokens).reduce((acc, tok) => acc.split(tok).join('TOKEN'), String(t));
  const B = '/api/media-player/item/740885/manage/';
  const Q = '?server=' + S;
  const png = btoa(String.fromCharCode(137, 80, 78, 71, 13, 10, 26, 10, 1, 2, 3, 4));
  const cases = [
    ['analyze', B + 'analyze' + Q, 'POST', {}],
    ['analyze get is unknown', B + 'analyze' + Q, 'GET', null],
    ['pick poster', B + 'artwork' + Q, 'POST', { kind: 'poster', id: 'https://image.tmdb.org/t/p/original/abc.jpg' }],
    ['pick art', B + 'artwork' + Q, 'PUT', { kind: 'art', id: 'upload://posters/xyz' }],
    ['pick logo', B + 'artwork' + Q, 'POST', { kind: 'logo', id: 'metadata://clearLogos/q' }],
    ['add poster url', B + 'artwork' + Q, 'POST', { kind: 'poster', url: 'https://example.com/a b.jpg?x=1&y=2' }],
    ['add bad url', B + 'artwork' + Q, 'POST', { kind: 'art', url: 'ftp://example.com/a.jpg' }],
    ['upload png', B + 'artwork' + Q, 'POST', { kind: 'poster', data: png, contentType: 'image/png' }],
    ['upload odd type', B + 'artwork' + Q, 'POST', { kind: 'unknownkind', data: png, contentType: 'image/gif' }],
    ['nothing chosen', B + 'artwork' + Q, 'POST', { kind: 'poster' }],
    ['fields change', B + 'fields' + Q, 'POST', { fields: { title: 'A New Title', summary: 'Second & "third"', tagline: 'Love can happen at any time.', studio: 5, originallyAvailableAt: '2016-10-14' } }],
    ['fields date only', B + 'fields' + Q, 'PUT', { fields: { originallyAvailableAt: '2017-01-02', contentRating: '' } }],
    ['fields unchanged', B + 'fields' + Q, 'POST', { fields: { title: '1 Night', originallyAvailableAt: '2016-10-14' } }],
    ['fields none', B + 'fields' + Q, 'POST', {}],
    ['match', B + 'match' + Q, 'POST', { guid: 'plex://movie/5f40c4de52f200004169e308', name: 'Night Light', year: '2016' }],
    ['match no year', B + 'match' + Q, 'PUT', { guid: 'plex://movie/5f40c4de52f200004169e308', name: 'Night Light', year: 'x' }],
    ['match nothing', B + 'match' + Q, 'POST', {}],
    ['unmatch', B + 'unmatch' + Q, 'POST', {}],
    ['unknown action', B + 'bogus' + Q, 'POST', {}],
    ['bad key', '/api/media-player/item/abc/manage/analyze' + Q, 'POST', {}],
    ['body server id', B + 'analyze', 'POST', { serverId: S }],
  ];
  const orig = window.fetch;
  const out = [];
  for (const [name, route, method, body] of cases) {
    const log = [];
    window.fetch = async (...args) => {
      const url = String(args[0] && args[0].url || args[0]);
      const init = args[1] || {};
      const m = String(init.method || 'GET').toUpperCase();
      const passThrough = m === 'GET' && /\/library\/metadata\/\d+\?|\/library\/sections(\?|$)/.test(url) && !/\/refresh|\/analyze/.test(url);
      if (passThrough) {
        const res = await orig.apply(window, args);
        const text = await res.clone().text();
        log.push({ url: mask(url), method: m, status: res.status, body: mask(text), real: true });
        return res;
      }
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
