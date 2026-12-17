#!/usr/bin/env node
// A stand-in Xtream Codes server for developing and testing the app's IPTV client. It exists only so the feature can be built and
// checked without anyone's real subscription: the app itself talks to whatever server the user types in, and nothing here ships.
// All names, channels and titles are invented. No dependencies.
//
//   node scripts/mock-xtream.mjs [--port 8081] [--backup-port 8082] [--channels 20000] [--movies 3000] [--series 400]
//                                [--latency 0] [--clock-skew <seconds>] [--log] [--stream-url <http(s) url to redirect every stream to>]
//
// Accounts:  demo / demo (active, 2 connections)   expired / demo (expired)   anything else -> auth 0
// On the Android emulator use http://10.0.2.2:<port>.  --backup-port serves the same account on a second port, so failover can be
// tested by stopping and starting only the primary (pass --primary-down-after <seconds> to have the primary refuse after a delay).
import http from "node:http";
import zlib from "node:zlib";

// a plain coloured poster (200x300 PNG) so the grids have pictures to draw
function poster(n) {
  const w = 200, h = 300, hue = (n * 47) % 360, c = (k) => Math.round(80 + 100 * Math.sin((hue + k) * Math.PI / 180) ** 2);
  const row = Buffer.alloc(1 + w * 3); for (let x = 0; x < w; x++) { row[1 + x * 3] = c(0); row[2 + x * 3] = c(120); row[3 + x * 3] = c(240); }
  const raw = Buffer.concat(Array.from({ length: h }, () => row));
  const chunk = (t, d) => { const b = Buffer.alloc(12 + d.length); b.writeUInt32BE(d.length, 0); b.write(t, 4); d.copy(b, 8); b.writeUInt32BE(zlib.crc32(b.subarray(4, 8 + d.length)) >>> 0, 8 + d.length); return b; };
  const ihdr = Buffer.alloc(13); ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 2;
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk("IHDR", ihdr), chunk("IDAT", zlib.deflateSync(raw)), chunk("IEND", Buffer.alloc(0))]);
}

const args = Object.fromEntries(process.argv.slice(2).reduce((acc, v, i, all) => (v.startsWith("--") ? [...acc, [v.slice(2), all[i + 1] && !all[i + 1].startsWith("--") ? all[i + 1] : "true"]] : acc), []));
const PORT = Number(args.port || 8081);
const BACKUP = args["backup-port"] ? Number(args["backup-port"]) : 0;
const N_CH = Number(args.channels || 20000);
const N_MOVIES = Number(args.movies || 3000);
const N_SERIES = Number(args.series || 400);
const LATENCY = Number(args.latency || 0);
const STREAM_URL = args["stream-url"] || "";
const EXT = (list) => (STREAM_URL ? STREAM_URL.split("?")[0].split(".").pop() : list); // a redirected stream is announced with its real container
const SKEW = Number(args["clock-skew"] || 0) * 1000; // ms added to the server clock (an emulator whose date is off)
const LOG = args.log === "true"; // print each request (path and action only, never the login)
const DOWN_AFTER = Number(args["primary-down-after"] || 0);
const MAX_CONN = 2;

// ---- deterministic fixtures ------------------------------------------------------------------------
let seed = 42;
const rnd = () => (seed = (seed * 1664525 + 1013904223) % 4294967296) / 4294967296;
const pick = (a) => a[Math.floor(rnd() * a.length)];
const COUNTRIES = ["UK", "US", "DE", "FR", "ES", "IT", "NL", "PL"];
const GENRES = ["NEWS", "SPORT", "MOVIES", "KIDS", "MUSIC", "DOCUMENTARY", "ENTERTAINMENT", "LIFESTYLE"];
const WORDS = ["Harbour", "Summit", "Meridian", "Ember", "Lantern", "Cascade", "Orbit", "Willow", "Granite", "Beacon", "Velvet", "Atlas", "Juniper", "Falcon", "Mosaic", "Nimbus", "Quartz", "Saffron", "Tundra", "Zephyr"];
const QUALITY = ["", " HD", " FHD", " 4K", " SD", " ᴴᴰ", " RAW"];
const PREFIX = (c) => pick([`${c}| `, `|${c}| `, `[${c}] `, `${c}: `, ""]);

const liveCats = [];
const liveStreams = [];
let catId = 1;
for (const c of COUNTRIES) for (const g of GENRES) liveCats.push({ category_id: String(catId++), category_name: `${pick([c + "| ", "|" + c + "| ", c + " - "])}${g}${pick(["", " FHD", " HD"])}`, parent_id: 0, _c: c, _g: g });
liveCats.splice(5, 0, { category_id: String(catId++), category_name: "####### EVENTS #######", parent_id: 0, _c: "UK", _g: "SPORT" });
for (let i = 1; i <= N_CH; i++) {
  const cat = pick(liveCats);
  const name = `${PREFIX(cat._c)}${pick(WORDS)} ${pick(WORDS)} ${pick(["One", "Two", "Plus", "Live", "TV", "Channel", "Now"])}${pick(QUALITY)}`;
  liveStreams.push({ num: i, name, stream_type: "live", stream_id: i, stream_icon: `ICON/${i % 50}.png`, epg_channel_id: rnd() < 0.7 ? `ch${i}.mock` : "", added: String(1700000000 + i), is_adult: "0", category_id: cat.category_id, category_ids: [Number(cat.category_id)], custom_sid: "", tv_archive: rnd() < 0.2 ? 1 : 0, direct_source: "", tv_archive_duration: 3 });
}
if (liveStreams.length > 2) { liveStreams[1].name = "####### SEPARATOR #######"; liveStreams[2].name = ""; }

const vodCats = ["Action", "Comedy", "Drama", "Thriller", "Family", "Documentary"].map((n, i) => ({ category_id: String(100 + i), category_name: n, parent_id: 0 }));
const vods = [];
for (let i = 1; i <= N_MOVIES; i++) vods.push({ num: i, name: `${pick(WORDS)} ${pick(WORDS)} (${1980 + (i % 45)})`, stream_type: "movie", stream_id: 10000 + i, stream_icon: `ICON/${i % 50}.png`, rating: (4 + rnd() * 5).toFixed(1), rating_5based: 3, added: String(1700000000 + i), category_id: pick(vodCats).category_id, container_extension: STREAM_URL ? EXT() : pick(["mkv", "mp4"]), custom_sid: "", direct_source: "" });
const serCats = ["Crime", "Sci-Fi", "Reality", "Kids"].map((n, i) => ({ category_id: String(200 + i), category_name: n, parent_id: 0 }));
const series = [];
for (let i = 1; i <= N_SERIES; i++) series.push({ num: i, name: `${pick(WORDS)} ${pick(WORDS)}`, series_id: 20000 + i, cover: `ICON/${i % 50}.png`, plot: "An invented series for testing.", cast: "A. Actor, B. Actor", director: "C. Director", genre: "Drama", releaseDate: `${2000 + (i % 25)}-01-01`, last_modified: String(1700000000 + i), rating: "7.5", rating_5based: 3.5, backdrop_path: [], youtube_trailer: "", episode_run_time: "45", category_id: pick(serCats).category_id });

const b64 = (s) => Buffer.from(s, "utf8").toString("base64");
const PNG = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==", "base64");

// ---- accounts and connections ------------------------------------------------------------------------
const active = new Map(); // conn id -> user
let connSeq = 0;
const account = (u, p) => {
  if (p !== "demo" || (u !== "demo" && u !== "expired")) return null;
  const expired = u === "expired";
  return { user_info: { username: u, password: p, message: "Welcome (mock)", auth: 1, status: expired ? "Expired" : "Active", exp_date: String(expired ? 1600000000 : 2000000000), is_trial: "0", active_cons: String([...active.values()].filter((x) => x === u).length), created_at: "1600000000", max_connections: String(MAX_CONN), allowed_output_formats: ["m3u8", "ts"] }, server_info: { url: "mock", port: String(PORT), https_port: "", server_protocol: "http", rtmp_port: "", timezone: "UTC", timestamp_now: Math.floor(Date.now() / 1000), time_now: new Date().toISOString() } };
};

const epgFor = (id, limit, past = 0) => {
  const now = Math.floor((Date.now() + SKEW) / 1000);
  const slot = 1800;
  const start = Math.floor(now / slot) * slot;
  const out = [];
  const archived = (liveStreams[id - 1] || {}).tv_archive === 1;
  for (let k = -past; k < limit; k++) {
    const s = start + k * slot;
    out.push({ id: String(id * 1000 + k), epg_id: String(id), title: b64(`Show ${id}-${k + (Math.floor(now / 86400) % 7)}`), lang: "en", start: new Date(s * 1000).toISOString().replace("T", " ").slice(0, 19), end: new Date((s + slot) * 1000).toISOString().replace("T", " ").slice(0, 19), description: b64(`An invented programme on channel ${id}.`), channel_id: `ch${id}.mock`, start_timestamp: String(s), stop_timestamp: String(s + slot), now_playing: k === 0 ? 1 : 0, has_archive: k < 0 && archived ? 1 : 0 });
  }
  return out;
};

const seriesInfo = (id) => {
  const base = series.find((s) => s.series_id === id) || series[0];
  const episodes = {};
  for (let s = 1; s <= 3; s++) episodes[String(s)] = Array.from({ length: 6 }, (_, e) => ({ id: String(id * 100 + s * 10 + e), episode_num: e + 1, title: `${base.name} S${s}E${e + 1}`, container_extension: STREAM_URL ? EXT() : "mkv", info: { duration_secs: 2700, duration: "00:45:00", plot: "An invented episode.", movie_image: "" }, season: s }));
  return { seasons: [1, 2, 3].map((n) => ({ season_number: n, name: `Season ${n}`, episode_count: 6, air_date: "2020-01-01" })), info: { ...base, backdrop_path: [] }, episodes };
};

// ---- http ------------------------------------------------------------------------------------------------
const startedAt = Date.now();
const send = (res, code, body, type = "application/json") => { res.writeHead(code, { "content-type": type, "access-control-allow-origin": "*" }); const text = typeof body === "string" || Buffer.isBuffer(body) ? body : JSON.stringify(body).replaceAll("ICON/", "http://" + res.req.headers.host + "/ICON/"); res.end(text); };
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

function handler(isPrimary) {
  return async (req, res) => {
    if (isPrimary && DOWN_AFTER && Date.now() - startedAt > DOWN_AFTER * 1000) return req.socket.destroy(); // simulates the primary host going away
    if (LATENCY) await wait(LATENCY);
    const url = new URL(req.url, "http://x");
    const parts = url.pathname.split("/").filter(Boolean);
    if (LOG) console.log(new Date().toISOString().slice(11, 19), isPrimary ? "primary" : "backup", parts[0] || "", url.searchParams.get("action") || "", url.searchParams.get("stream_id") || "");
    if (parts[0] === "ICON") return send(res, 200, poster(parseInt(parts[1]) || 0), "image/png");
    if (url.pathname === "/player_api.php") {
      const acc = account(url.searchParams.get("username") || "", url.searchParams.get("password") || "");
      if (!acc) return send(res, 200, { user_info: { auth: 0 } });
      const a = url.searchParams.get("action") || "";
      const cat = url.searchParams.get("category_id");
      const byCat = (list) => (cat ? list.filter((x) => x.category_id === cat) : list);
      switch (a) {
        case "": return send(res, 200, acc);
        case "get_live_categories": return send(res, 200, liveCats.map(({ _c, _g, ...c }) => c));
        case "get_live_streams": return send(res, 200, byCat(liveStreams));
        case "get_vod_categories": return send(res, 200, vodCats);
        case "get_vod_streams": return send(res, 200, byCat(vods));
        case "get_vod_info": { const id = Number(url.searchParams.get("vod_id")); const v = vods.find((x) => x.stream_id === id) || vods[0]; return send(res, 200, { info: { movie_image: "", plot: "An invented film.", cast: "A. Actor", director: "C. Director", genre: "Drama", releasedate: "2020-01-01", duration_secs: 6000, duration: "01:40:00", rating: v.rating }, movie_data: { stream_id: v.stream_id, name: v.name, container_extension: v.container_extension } }); }
        case "get_series_categories": return send(res, 200, serCats);
        case "get_series": return send(res, 200, byCat(series));
        case "get_series_info": return send(res, 200, seriesInfo(Number(url.searchParams.get("series_id"))));
        case "get_short_epg": return send(res, 200, { epg_listings: epgFor(Number(url.searchParams.get("stream_id")), Number(url.searchParams.get("limit") || 4)) });
        case "get_simple_data_table": return send(res, 200, { epg_listings: epgFor(Number(url.searchParams.get("stream_id")), 24, 96) });
        default: return send(res, 200, []);
      }
    }
    if (url.pathname === "/xmltv.php") {
      const rows = ["<?xml version=\"1.0\" encoding=\"UTF-8\"?><tv generator-info-name=\"mock\">"];
      for (let i = 1; i <= Math.min(N_CH, 200); i++) rows.push(`<channel id="ch${i}.mock"><display-name>Mock ${i}</display-name></channel>`);
      const now = Math.floor((Date.now() + SKEW) / 1800000) * 1800;
      const f = (s) => new Date(s * 1000).toISOString().replace(/[-:T]/g, "").slice(0, 14) + " +0000";
      // sport channels get two-hour games ("League: A v B"); channels with the same id modulo 8 carry the same games, so a game is on several channels
      const TEAMS = ["Arsenal", "Chelsea", "Everton", "Fulham", "Leeds", "Wolves", "Spurs", "Villa"], LEAGUES = ["Premier League", "Champions League", "NBA"];
      const sportCat = new Set(liveCats.filter((x) => /SPORT/.test(x.category_name)).map((x) => x.category_id));
      const g2 = Math.floor((Date.now() + SKEW) / 7200000) * 7200;
      for (const c of liveStreams.slice(0, 2000)) if (sportCat.has(c.category_id) && c.epg_channel_id) {
        for (let k = -1; k < 18; k++) {
          const n = (k + 5) * 8 + (c.stream_id % 8), home = TEAMS[n % 8], away = TEAMS[(n * 5 + 3) % 8 === n % 8 ? (n + 1) % 8 : (n * 5 + 3) % 8];
          rows.push(`<programme start="${f(g2 + k * 7200)}" stop="${f(g2 + (k + 1) * 7200)}" channel="${c.epg_channel_id}"><title>${LEAGUES[n % 3]}: ${home} v ${away}</title><desc>Invented game.</desc></programme>`);
        }
      }
      for (const c of liveStreams.slice(0, 2000)) if (!sportCat.has(c.category_id)) for (let k = 0; k < 6; k++) rows.push(`<programme start="${f(now + k * 1800)}" stop="${f(now + (k + 1) * 1800)}" channel="${c.epg_channel_id}"><title>Guide ${c.stream_id}-${k}</title><desc>Invented.</desc></programme>`);
      rows.push("</tv>");
      return send(res, 200, rows.join("\n"), "application/xml");
    }
    if (url.pathname === "/get.php") {
      const lines = ["#EXTM3U"];
      for (const c of liveStreams.slice(0, 2000)) lines.push(`#EXTINF:-1 tvg-id="${c.epg_channel_id}" tvg-name="${c.name}" tvg-logo="http://${req.headers.host}/${c.stream_icon}" group-title="${liveCats.find((x) => x.category_id === c.category_id)?.category_name}",${c.name}`, `http://${req.headers.host}/live/demo/demo/${c.stream_id}.ts`);
      return send(res, 200, lines.join("\n"), "audio/x-mpegurl");
    }
    if (url.pathname.startsWith("/ICON/")) return send(res, 200, PNG, "image/png");
    // streams: /live|movie|series/<user>/<pass>/<id>.<ext>  and  /timeshift/<user>/<pass>/<minutes>/<start>/<id>.ts
    if (["live", "movie", "series", "timeshift"].includes(parts[0])) {
      const acc = account(parts[1], parts[2]);
      if (!acc || acc.user_info.status !== "Active") return send(res, 403, "forbidden", "text/plain");
      if ([...active.values()].filter((x) => x === parts[1]).length >= MAX_CONN) return send(res, 509, "max connections", "text/plain");
      if (STREAM_URL) return (res.writeHead(302, { location: STREAM_URL }), res.end());
      const id = ++connSeq;
      active.set(id, parts[1]);
      res.writeHead(200, { "content-type": parts[parts.length - 1].endsWith(".m3u8") ? "application/vnd.apple.mpegurl" : "video/mp2t" });
      const tick = setInterval(() => res.write(Buffer.alloc(188, 0x47)), 500); // placeholder bytes: this server has no video, only the connection accounting
      const done = () => { clearInterval(tick); active.delete(id); };
      req.on("close", done); res.on("error", done);
      return;
    }
    if (url.pathname === "/_status") return send(res, 200, { active: active.size });
    send(res, 404, "not found", "text/plain");
  };
};

http.createServer(handler(true)).listen(PORT, "0.0.0.0", () => console.log(`mock xtream primary on :${PORT} (${N_CH} channels, ${N_MOVIES} movies, ${N_SERIES} series)`));
if (BACKUP) http.createServer(handler(false)).listen(BACKUP, "0.0.0.0", () => console.log(`mock xtream backup on :${BACKUP}`));
