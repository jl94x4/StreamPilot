(async () => {
  const FN = '__FN__';
  const SHELLS = __SHELLS__;
  const raw = localStorage.getItem('plexClient.plexServers') || '';
  const list = (() => { try { return JSON.parse(raw).servers || []; } catch { return []; } })();
  const tokens = list.map((s) => s.accessToken).filter(Boolean);
  const mask = (t) => tokens.reduce((acc, tok) => acc.split(tok).join('TOKEN'), String(t));
  const I = window.__plexDirectInternals;
  const server = I.readServer();
  const many = I.enabledServers().length > 1;
  let input;
  if (FN === 'pinnedHubs') {
    const all = await I.pms('/hubs/promoted?count=40&includeGuids=1', server, 30000);
    const hubs = all.MediaContainer.Hub.filter((h) => !/library\/sections\/\d+\/all/.test(String(h.key))).slice(0, SHELLS).map((h) => { const c = { ...h }; delete c.Metadata; delete c.Video; delete c.Directory; return c; });
    input = { MediaContainer: { Hub: hubs } };
  } else {
    const sec = await I.pms('/library/sections', server, 30000);
    const dirs = (sec.MediaContainer.Directory || []).filter((d) => ['movie', 'show', 'artist'].includes(d.type)).slice(0, SHELLS);
    input = { MediaContainer: { Directory: dirs } };
  }
  const log = [];
  const orig = window.fetch;
  window.fetch = async (...args) => {
    const url = String(args[0] && args[0].url || args[0]);
    const res = await orig.apply(window, args);
    try { log.push({ url: mask(url), status: res.status, body: mask(await res.clone().text()) }); } catch (e) { /* ignore */ }
    return res;
  };
  let result, error = null;
  try { result = FN === 'pinnedHubs' ? await I.pinnedHubs(input, server, many) : await I.loadRecentFallbackHubs(server, many, input); } catch (e) { error = String(e); }
  window.fetch = orig;
  return JSON.stringify({
    route: FN,
    server: { id: server.id, name: server.name, uri: server.uri, local: server.local },
    servers: list.map((s) => ({ id: s.id, name: s.name, uri: s.uri, local: s.local })),
    many,
    seasonPoster: !!I.readHeroConfig().continueWatchingSeasonPoster,
    input: JSON.parse(mask(JSON.stringify(input))),
    requests: log.filter((r) => /^https?:/.test(r.url)),
    result: JSON.parse(mask(JSON.stringify(result === undefined ? null : result))),
    error,
  });
})()
