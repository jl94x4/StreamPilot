(async () => {
  const S = '__SERVER__';
  const raw = localStorage.getItem('plexClient.plexServers') || '';
  const list = (() => { try { return JSON.parse(raw).servers || []; } catch { return []; } })();
  const tokens = list.map((s) => s.accessToken).filter(Boolean);
  const mask = (t) => tokens.reduce((acc, tok) => acc.split(tok).join('TOKEN'), String(t));
  const KEY_A = 'plexClient.directSettings';
  const KEY_B = 'portal-media-player-settings';
  const saved = [localStorage.getItem(KEY_A), localStorage.getItem(KEY_B)];
  const R = (id, extra = '') => `/api/media-player/play/${id}?server=${S}&sessionId=smp-parity-0001${extra}`;
  const cases = [
    ['movie default', R('740885'), {}, {}],
    ['movie 1080 8', R('740885', '&qualityId=1080-8'), {}, {}],
    ['movie auto quality setting', R('740885'), { defaultQualityId: '720-4' }, {}],
    ['movie hls delivery', R('740885', '&delivery=hls'), {}, {}],
    ['movie resume offset', R('740885', '&offsetMs=3600000'), {}, {}],
    ['movie small offset', R('740885', '&offsetMs=3000'), {}, {}],
    ['movie subs always', R('740885'), { subtitleMode: 'always' }, {}],
    ['movie subs off explicit', R('740885', '&subtitleStreamId=0'), { subtitleMode: 'always' }, {}],
    ['movie burn always', R('740885', '&qualityId=original'), { subtitleMode: 'always' }, { burnSubtitles: 'always' }],
    ['movie audio boost', R('740885', '&qualityId=1080-12'), {}, { audioBoost: 200, boostDialog: true }],
    ['movie dialog boost', R('740885'), {}, { boostDialog: true }],
    ['movie audio language', R('740885'), { audioLanguage: 'fr' }, {}],
    ['movie media index', R('740885', '&mediaIndex=1'), {}, {}],
    ['episode default', R('175047'), {}, {}],
    ['show resolves episode', R('175014'), {}, {}],
    ['season resolves episode', R('175046'), {}, {}],
    ['artist plays first track', R('615759'), {}, {}],
    ['random session', `/api/media-player/play/740885?server=${S}`, {}, {}],
    ['unknown title', R('99999999'), {}, {}],
  ];
  const orig = window.fetch;
  const out = [];
  for (const [name, route, a, b] of cases) {
    const log = [];
    localStorage.setItem(KEY_A, JSON.stringify(a));
    localStorage.setItem(KEY_B, JSON.stringify(b));
    window.fetch = async (...args) => {
      const url = String(args[0] && args[0].url || args[0]);
      const init = args[1] || {};
      const m = String(init.method || 'GET').toUpperCase();
      const real = m === 'GET' && /\/(library|hubs)\//.test(url) && !/\/transcode\//.test(url);
      if (real) {
        const res = await orig.apply(window, args);
        log.push({ url: mask(url), method: m, status: res.status, body: mask(await res.clone().text()), real: true });
        return res;
      }
      const headers = init.headers || {};
      const text = /decision/.test(url) ? '{"MediaContainer":{"size":0}}' : '#EXTM3U\n#EXT-X-VERSION:3';
      log.push({ url: mask(url), method: m, status: 200, body: text });
      return new Response(text, { status: 200, headers: { 'content-type': /decision/.test(url) ? 'application/json' : 'application/vnd.apple.mpegurl' } });
    };
    let result = null, error = null;
    try { result = await window.__plexDirectRequest(route); await new Promise((r) => setTimeout(r, 300)); } catch (e) { error = String(e && e.message || e); }
    out.push({ name, route, settings: { ...a, ...b }, result: JSON.parse(mask(JSON.stringify(result === undefined ? null : result))), error, requests: log });
  }
  window.fetch = orig;
  if (saved[0] == null) localStorage.removeItem(KEY_A); else localStorage.setItem(KEY_A, saved[0]);
  if (saved[1] == null) localStorage.removeItem(KEY_B); else localStorage.setItem(KEY_B, saved[1]);
  return JSON.stringify({ servers: list.map((s) => ({ id: s.id, name: s.name, uri: s.uri, local: s.local })), cases: out });
})()
