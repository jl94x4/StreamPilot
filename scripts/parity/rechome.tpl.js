(async () => {
  const raw = localStorage.getItem('plexClient.plexServers') || '';
  const list = (() => { try { return JSON.parse(raw).servers || []; } catch { return []; } })();
  const tokens = list.map((s) => s.accessToken).filter(Boolean);
  const mask = (t) => tokens.reduce((acc, tok) => acc.split(tok).join('TOKEN'), String(t));
  const I = window.__plexDirectInternals;
  const server = I.readServer();
  const many = I.enabledServers().length > 1;
  const cfg = I.readHeroConfig();
  I.homePinCache.clear();
  I.onDeckWeeksCache.clear();
  const log = [];
  const orig = window.fetch;
  // Keep the recording small: the JS sees the same trimmed answers it logs.
  const trim = (url, text) => {
    let j; try { j = JSON.parse(text); } catch { return text; }
    const mc = j && j.MediaContainer; if (!mc) return text;
    if (Array.isArray(mc.Hub)) { mc.Hub = mc.Hub.slice(0, 5); mc.Hub.forEach((h) => { ['Metadata', 'Video', 'Directory'].forEach((k) => { if (Array.isArray(h[k])) h[k] = h[k].slice(0, 5); }); }); }
    if (Array.isArray(mc.Metadata)) mc.Metadata = mc.Metadata.slice(0, 5);
    return JSON.stringify(j);
  };
  window.fetch = async (...args) => {
    const url = String(args[0] && args[0].url || args[0]);
    const res = await orig.apply(window, args);
    if (!/^https?:/.test(url) || /\/photo\/|transcode|identity/.test(url)) return res;
    try {
      const body = trim(url, await res.clone().text());
      log.push({ url: mask(url), status: res.status, body: mask(body) });
      return new Response(body, { status: res.status, statusText: res.statusText, headers: res.headers });
    } catch (e) { return res; }
  };
  let result, error = null;
  try { result = await I.loadServerHome(server, many, false); } catch (e) { error = String(e); }
  window.fetch = orig;
  return JSON.stringify({
    route: 'home', at: Date.now(),
    server: { id: server.id, name: server.name, uri: server.uri, local: server.local },
    servers: list.map((s) => ({ id: s.id, name: s.name, uri: s.uri, local: s.local })),
    many, seasonPoster: !!cfg.continueWatchingSeasonPoster,
    input: {},
    requests: log,
    result: JSON.parse(mask(JSON.stringify(result === undefined ? null : result))),
    error,
  });
})()
