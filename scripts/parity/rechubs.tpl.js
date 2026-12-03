(async () => {
  const PATH = '__PATH__';
  const raw = localStorage.getItem('plexClient.plexServers') || '';
  const list = (() => { try { return JSON.parse(raw).servers || []; } catch { return []; } })();
  const tokens = list.map((s) => s.accessToken).filter(Boolean);
  const mask = (t) => tokens.reduce((acc, tok) => acc.split(tok).join('TOKEN'), String(t));
  const I = window.__plexDirectInternals;
  const server = I.readServer();
  const many = I.enabledServers().length > 1;
  const data = await I.pms(PATH, server, 30000);
  const result = I.hubsFrom(data, server, many);
  return JSON.stringify({
    route: 'hubsFrom:' + PATH,
    server: { id: server.id, name: server.name, uri: server.uri, local: server.local },
    servers: list.map((s) => ({ id: s.id, name: s.name, uri: s.uri, local: s.local })),
    many,
    seasonPoster: !!I.readHeroConfig().continueWatchingSeasonPoster,
    data: JSON.parse(mask(JSON.stringify(data))),
    result: JSON.parse(mask(JSON.stringify(result))),
  });
})()
