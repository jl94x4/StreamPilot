(async () => {
  const ROUTE = '__ROUTE__';
  const raw = localStorage.getItem('plexClient.plexServers') || '';
  const list = (() => { try { return JSON.parse(raw).servers || []; } catch { return []; } })();
  const enabledIds = (() => { try { return JSON.parse(raw).enabledIds || []; } catch { return []; } })();
  const tokens = [...list.map((s) => s.accessToken), localStorage.getItem('plexClient.sessionToken'), localStorage.getItem('plexClient.plexOwnerToken')].filter(Boolean);
  const mask = (t) => tokens.reduce((acc, tok) => acc.split(tok).join('TOKEN'), String(t));
  const log = [];
  const orig = window.fetch;
  window.fetch = async (...args) => {
    const url = String(args[0] && args[0].url || args[0]);
    const res = await orig.apply(window, args);
    try {
      const body = await res.clone().text();
      log.push({ url: mask(url), status: res.status, body: mask(body) });
    } catch (e) { log.push({ url: mask(url), error: String(e) }); }
    return res;
  };
  const at = Date.now();
  let result, error = null;
  try { result = await window.__plexDirectRequest(ROUTE); } catch (e) { error = String(e); }
  window.fetch = orig;
  return JSON.stringify({
    route: ROUTE,
    at,
    enabledIds,
    servers: list.map((s) => ({ id: s.id, name: s.name, uri: s.uri, local: s.local })),
    requests: log.filter((r) => /^https?:/.test(r.url)),
    result: JSON.parse(mask(JSON.stringify(result === undefined ? null : result))),
    error,
  });
})()
