(async () => {
  const S = '__SERVER__';
  const raw = localStorage.getItem('plexClient.plexServers') || '';
  const list = (() => { try { return JSON.parse(raw).servers || []; } catch { return []; } })();
  const tokens = list.map((s) => s.accessToken).filter(Boolean);
  const accountTokens = [localStorage.getItem('plexClient.plexOwnerToken'), window.__PLEX_CLIENT__ && window.__PLEX_CLIENT__.sessionToken].concat(Object.keys(localStorage).filter((k) => /token/i.test(k)).map((k) => localStorage.getItem(k))).map((v) => String(v || '').trim()).filter((v) => v.length >= 8 && v.length < 400 && !v.includes('{'));
  const mask = (t) => tokens.concat(accountTokens).reduce((acc, tok) => acc.split(tok).join('TOKEN'), String(t));
  const cases = [
    ['timeline playing', '/api/media-player/timeline', 'POST', { ratingKey: '740885', state: 'playing', timeMs: 12345.7, durationMs: 7000000, sessionId: 'abc12345-xyz', audioStreamId: 'a88', subtitleStreamId: '99', serverId: S }],
    ['timeline paused bare', '/api/media-player/timeline', 'POST', { ratingKey: '740885', state: 'Paused', timeMs: -5, durationMs: 'x' }],
    ['timeline unknown state', '/api/media-player/timeline', 'POST', { ratingKey: '740885', state: 'weird', timeMs: 5000, durationMs: 100000, sessionId: 'short', serverId: S }],
    ['scrobble', '/api/media-player/scrobble/740885?server=' + S, 'POST', null],
    ['unscrobble', '/api/media-player/unscrobble/740885?server=' + S, 'POST', null],
    ['rate 7.6', '/api/media-player/item/740885/rate?server=' + S, 'POST', { rating: 7.6 }],
    ['rate 0', '/api/media-player/item/740885/rate?server=' + S, 'POST', { rating: 0 }],
    ['rate 99', '/api/media-player/item/740885/rate?server=' + S, 'POST', { rating: 99, serverId: S }],
    ['progress', '/api/media-player/progress/740885?server=' + S, 'DELETE', null],
    ['scan', '/api/media-player/library/' + S + '%3A%3A6/scan', 'POST', {}],
    ['scan refresh', '/api/media-player/library/' + S + '%3A%3A6/scan', 'POST', { refresh: true }],
    ['refresh item', '/api/media-player/item/740885/refresh?server=' + S, 'POST', {}],
    ['collection create', '/api/media-player/collections', 'POST', { title: 'My List & More', ratingKey: '740885', serverId: S }],
    ['collection add', '/api/media-player/collections/831421/items', 'POST', { ratingKey: '740885', serverId: S }],
    ['collection targets', '/api/media-player/collection-targets?ratingKey=740885&serverId=' + S, 'GET', null],
    ['watchlist add guid', '/api/media-player/watchlist', 'POST', { guid: 'plex://movie/5d776c7323d5a3001f51bb22' }],
    ['watchlist remove discover', '/api/media-player/watchlist', 'DELETE', { discoverRatingKey: '5d776c7323d5a3001f51bb22', guid: 'plex://movie/5d776c7323d5a3001f51bb22' }],
    ['watchlist add library', '/api/media-player/watchlist', 'PUT', { ratingKey: '740885', serverId: S }],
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
      log.push({ url: mask(url), method: m, headers: Object.keys(h).filter((k) => /session/i.test(k)).reduce((a, k) => ({ ...a, [k]: h[k] }), {}), status: 200, body: '{"MediaContainer":{"size":0}}' });
      return new Response('{"MediaContainer":{"size":0}}', { status: 200, headers: { 'content-type': 'application/json' } });
    };
    let result = null, error = null;
    try { result = await window.__plexDirectRequest(route, { method, body: body ? JSON.stringify(body) : undefined }); } catch (e) { error = String(e && e.message || e); }
    out.push({ name, route, method, body, result: JSON.parse(mask(JSON.stringify(result === undefined ? null : result))), error, requests: log });
  }
  window.fetch = orig;
  return JSON.stringify({ servers: list.map((s) => ({ id: s.id, name: s.name, uri: s.uri })), cases: out });
})()
