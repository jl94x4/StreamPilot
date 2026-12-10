(async () => {
  const raw = localStorage.getItem('plexClient.plexServers') || '';
  const list = (() => { try { return JSON.parse(raw).servers || []; } catch { return []; } })();
  const tokens = list.map((s) => s.accessToken).filter(Boolean);
  const mask = (t) => tokens.reduce((acc, tok) => acc.split(tok).join('TOKEN'), String(t));
  const I = window.__plexDirectInternals;
  const server = I.readServer();
  const many = I.enabledServers().length > 1;
  const seasonPoster = !!I.readHeroConfig().continueWatchingSeasonPoster;
  const log = [];
  const orig = window.fetch;
  window.fetch = async (...args) => {
    const url = String(args[0] && args[0].url || args[0]);
    const res = await orig.apply(window, args);
    try { log.push({ url: mask(url), status: res.status, body: mask(await res.clone().text()) }); } catch (e) { /* ignore */ }
    return res;
  };
  let input, items, refreshed, weeks, error = null;
  try {
    input = await I.pms(I.PLEX_CONTINUE_WATCHING_PATH, server, 30000);
    input.MediaContainer.Metadata = (input.MediaContainer.Metadata || []).slice(0, 6);
    items = I.plexContinueWatchingItems(input, seasonPoster);
    refreshed = await I.refreshContinueEpisodeThumbs(items, server, seasonPoster);
    weeks = await I.onDeckWeeks(server);
  } catch (e) { error = String(e); }
  window.fetch = orig;
  return JSON.stringify({
    route: 'continue',
    server: { id: server.id, name: server.name, uri: server.uri, local: server.local },
    servers: list.map((s) => ({ id: s.id, name: s.name, uri: s.uri, local: s.local })),
    many, seasonPoster,
    input: JSON.parse(mask(JSON.stringify(input === undefined ? null : input))),
    requests: log.filter((r) => /^https?:/.test(r.url)),
    result: { items: JSON.parse(mask(JSON.stringify(items === undefined ? null : items))), refreshed: JSON.parse(mask(JSON.stringify(refreshed === undefined ? null : refreshed))), weeks: weeks === undefined ? null : weeks },
    error,
  });
})()
