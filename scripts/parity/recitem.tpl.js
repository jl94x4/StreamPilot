(async () => {
  const KEY = '__KEY__';
  const list = (() => { try { return JSON.parse(localStorage.getItem('plexClient.plexServers')).servers || []; } catch { return []; } })();
  const tokens = list.map((s) => s.accessToken).filter(Boolean);
  const mask = (t) => tokens.reduce((acc, tok) => acc.split(tok).join('TOKEN'), String(t));
  const I = window.__plexDirectInternals;
  const meta = await I.metadata(KEY);
  const mapped = I.mapItem(meta);
  return JSON.stringify({
    route: 'mapItem:' + KEY,
    server: (() => { const s = I.readServer(); return { id: s.id, name: s.name, uri: s.uri, local: s.local }; })(),
    servers: list.map((s) => ({ id: s.id, name: s.name, uri: s.uri, local: s.local })),
    meta: JSON.parse(mask(JSON.stringify(meta))),
    result: JSON.parse(mask(JSON.stringify(mapped === undefined ? null : mapped))),
  });
})()
