(async () => {
  const S = '__SERVER__';
  const raw = localStorage.getItem('plexClient.plexServers') || '';
  const list = (() => { try { return JSON.parse(raw).servers || []; } catch { return []; } })();
  const tokens = list.map((s) => s.accessToken).filter(Boolean);
  const mask = (t) => tokens.reduce((acc, tok) => acc.split(tok).join('TOKEN'), String(t));
  const TUNE_OK = { MediaContainer: { size: 1, Metadata: [{ ratingKey: 'rk-live-1', key: '/livetv/sessions/abc123def456/stuff', duration: 7200000, Media: [{ duration: 7100000, Part: [{ key: '/livetv/sessions/abc123def456/0/index.m3u8' }] }] }] } };
  const item = { title: '5 WWE', liveChannelNumber: '5', liveStartsAt: 1796261400, liveEndsAt: 1796264078, durationMs: 1000 };
  const base = { dvrId: '53', channelId: 'C5.53.tunarr.com', serverId: S, item };
  const cases = [
    ['tune ok', '/api/media-player/livetv/tune', 'POST', base, 'ok'],
    ['tune second candidate', '/api/media-player/livetv/tune', 'POST', { ...base, channelNumber: '5' }, 'firstfails'],
    ['tune all fail', '/api/media-player/livetv/tune', 'POST', base, 'allfail'],
    ['tune empty reply', '/api/media-player/livetv/tune', 'POST', { dvrId: '53', channelKey: 'x y/z', serverId: S }, 'empty'],
    ['tune start 400 once', '/api/media-player/livetv/tune', 'POST', { dvrId: '53', channelId: 'C5.53.tunarr.com', title: 'Live now' }, 'start400'],
    ['tune no channel', '/api/media-player/livetv/tune', 'POST', { dvrId: '53', serverId: S }, 'ok'],
    ['stop', '/api/media-player/livetv/stop', 'POST', { sessionId: 'abc123def456', serverId: S }, 'ok'],
    ['stop no session', '/api/media-player/livetv/stop', 'POST', { serverId: S }, 'ok'],
  ];
  const orig = window.fetch;
  const out = [];
  for (const [name, route, method, body, mode] of cases) {
    const log = [];
    let starts = 0;
    window.fetch = async (...args) => {
      const url = String(args[0] && args[0].url || args[0]);
      const init = args[1] || {};
      const m = String(init.method || 'GET').toUpperCase();
      if (m === 'GET' && /\/livetv\/dvrs\/53\?/.test(url)) {
        const res = await orig.apply(window, args);
        log.push({ url: mask(url), method: m, status: res.status, body: mask(await res.clone().text()), real: true });
        return res;
      }
      let status = 200, text = '#EXTM3U\n#EXT-X-VERSION:3', type = 'application/vnd.apple.mpegurl';
      if (/\/tune\?/.test(url)) {
        type = 'application/json';
        if (mode === 'allfail' || (mode === 'firstfails' && /channels\/C5\.53/.test(url))) { status = 500; text = '{"errors":[{"message":"Tuner busy"}]}'; }
        else if (mode === 'empty') text = '{"MediaContainer":{"size":0}}';
        else text = JSON.stringify(TUNE_OK);
      } else if (/start\.m3u8/.test(url) && mode === 'start400' && (starts += 1) === 1) { status = 400; text = 'bad'; type = 'text/plain'; }
      else if (/decision|\/stop/.test(url)) { type = 'application/json'; text = '{"MediaContainer":{"size":0}}'; }
      log.push({ url: mask(url), method: m, status, body: mask(text) });
      return new Response(text, { status, headers: { 'content-type': type } });
    };
    let result = null, error = null;
    try { result = await window.__plexDirectRequest(route, { method, body: body ? JSON.stringify(body) : undefined }); } catch (e) { error = String(e && e.message || e); }
    out.push({ name, route, method, body, mode, result: JSON.parse(mask(JSON.stringify(result === undefined ? null : result))), error, requests: log });
  }
  window.fetch = orig;
  return JSON.stringify({ servers: list.map((s) => ({ id: s.id, name: s.name, uri: s.uri })), clientId: (window.__plexDirectInternals && window.__plexDirectInternals.clientId && window.__plexDirectInternals.clientId()) || null, cases: out });
})()
