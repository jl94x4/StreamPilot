(async () => {
  const I = window.__plexDirectInternals;
  const { registerPlugin } = await import('@capacitor/core').catch(() => ({}));
  const plugin = (window.Capacitor && window.Capacitor.Plugins && window.Capacitor.Plugins.PlexClient) || null;
  const full = __FULL__;
  const phone = document.documentElement.dataset.phone === '1';
  const sum = (h) => ({ partial: !!h.partial, libs: (h.libraries || []).map((l) => String(l.key)), cw: (h.continueWatching || []).length,
    hubs: (h.hubs || []).map((x) => `${x.identifier}#${(x.items || []).length}${x.heroRow ? 'H' : ''}`) });
  const t0 = Date.now();
  const js = await window.__plexDirectRequest('/api/media-player/home' + (full ? '?full=1' : ''));
  const t1 = Date.now();
  const opts = { full, sort: String(I.readPlayerSetting ? I.readPlayerSetting('continueWatchingSort', 'plex') : 'plex'), picks: {}, seasonPoster: !!I.readHeroConfig().continueWatchingSeasonPoster, phone, libraryNavOrder: [] };
  const k = JSON.parse((await plugin.home(opts)).json);
  const t2 = Date.now();
  return JSON.stringify({ full, jsMs: t1 - t0, ktMs: t2 - t1, js: sum(js), kt: sum(k), hasPlugin: !!plugin });
})()
