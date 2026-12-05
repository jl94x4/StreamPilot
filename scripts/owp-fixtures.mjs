// Runs the TypeScript SDK (openwatchparty) over generated cases and writes the answers, so the Kotlin port can be checked
// against them: node scripts/owp-fixtures.mjs
import { writeFileSync } from "node:fs";
import { parseRoomMessage, parseJoined, parseRelayError } from "../node_modules/openwatchparty/dist/messages.js";
import { checkMedia, receivedMedia } from "../node_modules/openwatchparty/dist/media.js";
import { sameTitle, rankCandidates, walkCandidates } from "../node_modules/openwatchparty/dist/matching.js";
import { reconcile } from "../node_modules/openwatchparty/dist/reconcile.js";

function rng(seed) { let a = seed; return () => { a |= 0; a = (a + 0x6d2b79f5) | 0; let t = Math.imul(a ^ (a >>> 15), 1 | a); t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; }; }
const R = rng(20261205);
const pick = (xs) => xs[Math.floor(R() * xs.length)];
const int = (lo, hi) => lo + Math.floor(R() * (hi - lo + 1));
const clone = (v) => JSON.parse(JSON.stringify(v));
const jsonOut = (v) => (v === null || v === undefined ? null : JSON.parse(JSON.stringify(v)));

// ---- rooms ----
const peer = (id, host, extra = {}) => ({ peerId: id, name: "Ann " + id, client: "App/1", host, connected: true, player: "ready", match: null, offsetMs: 0, ...extra });
const baseRoom = () => ({ type: "room", rev: 3, code: "K7MQ2X", epoch: 1, phase: "paused", positionMs: 1234, atMs: 99, rate: 1, control: "host", locked: false, waitingOn: [], participants: [peer("a1", true), peer("b2", false, { match: { state: "matched", deltaMs: -20 } })], action: { kind: "pause", by: "a1" } });
const roomMuts = [
  (m) => m, (m) => { delete m.action; }, (m) => { m.action = { kind: "seek", by: null }; }, (m) => { m.action = { kind: "", by: null }; }, (m) => { m.action = { kind: "x" }; },
  (m) => { m.action = { kind: "x", by: "bad id!" }; }, (m) => { m.rev = 0; }, (m) => { m.rev = 1.5; }, (m) => { m.code = "K7MQ2I"; }, (m) => { m.epoch = -1; },
  (m) => { m.phase = "stopped"; }, (m) => { m.phase = "idle"; }, (m) => { m.phase = "idle"; m.positionMs = 0; }, (m) => { m.positionMs = -1; },
  (m) => { m.positionMs = 604800001; }, (m) => { m.atMs = "1"; }, (m) => { m.rate = 0.4; }, (m) => { m.rate = 2.5; }, (m) => { m.rate = 0.5; }, (m) => { m.rate = 1.25; },
  (m) => { m.control = "all"; }, (m) => { m.control = "everyone"; }, (m) => { m.locked = "no"; }, (m) => { m.waitingOn = ["b2"]; }, (m) => { m.phase = "waiting"; m.waitingOn = ["b2"]; },
  (m) => { m.phase = "waiting"; m.waitingOn = ["b2", "b2"]; }, (m) => { m.phase = "waiting"; m.waitingOn = [3]; }, (m) => { m.participants = []; }, (m) => { m.participants[1].host = true; },
  (m) => { m.participants[0].host = false; }, (m) => { m.participants[1].peerId = "has space"; }, (m) => { m.participants[1].name = ""; }, (m) => { m.participants[1].name = "x".repeat(33); },
  (m) => { m.participants[1].client = "noslash"; }, (m) => { m.participants[1].client = "a/"; }, (m) => { m.participants[1].connected = 1; }, (m) => { m.participants[1].offsetMs = 604800001; },
  (m) => { m.participants[1].offsetMs = -604800000; }, (m) => { m.participants[1].player = "gone"; }, (m) => { m.participants[1].player = "buffering"; }, (m) => { delete m.participants[1].match; },
  (m) => { m.participants[1].match = { state: "searching" }; }, (m) => { m.participants[1].match = { state: "matched", deltaMs: "x" }; }, (m) => { m.participants[1].match = { state: "weird" }; },
  (m) => { m.participants[1].match = "m"; }, (m) => { m.extra = { more: 1 }; }, (m) => { m.participants.push(peer("c3", false)); }, (m) => { m.participants[1].name = "bad\u0001"; },
];
const rooms = roomMuts.map((f) => { const m = baseRoom(); f(m); return { input: clone(m), out: jsonOut(parseRoomMessage(clone(m))) }; });

// ---- media ----
const movie = () => ({ kind: "movie", title: "Heat", year: 1995, durationMs: 10200000, ids: { imdb: "tt0113277", tmdb: "949" }, file: { sizeBytes: 123, oshash: "0123456789abcdef", name: "heat.mkv" } });
const episode = () => ({ kind: "episode", title: "Pilot", durationMs: 2700000, ids: { tvdb: "55" }, series: { title: "Show", year: 2010, ids: { tvdb: "7", imdb: "tt1" } }, season: 1, episode: 2 });
const mediaMuts = [
  (m) => m, (m) => { m.kind = "song"; }, (m) => { m.title = ""; }, (m) => { m.title = "a\u0007"; }, (m) => { m.year = 1.5; }, (m) => { m.ids = []; }, (m) => { m.ids.imdb = ""; },
  (m) => { m.ids.imdb = 7; }, (m) => { delete m.durationMs; }, (m) => { m.durationMs = 0; }, (m) => { m.durationMs = 604800001; }, (m) => { m.durationMs = 604800000; },
  (m) => { m.file.oshash = "ABCDEF0123456789"; }, (m) => { m.file.name = "a/b"; }, (m) => { m.file.name = ".."; }, (m) => { m.file.sizeBytes = -1; }, (m) => { m.file = "x"; },
  (m) => { m.ext = { "app.thing": { a: 1 } }; }, (m) => { m.ext = { bad: 1 }; }, (m) => { m.ext = { "a.b": "x".repeat(1100) }; }, (m) => { m.title = "t".repeat(5000); },
  (m) => { m.unknown = 1; m.ids.other = 5; }, (m) => { m.season = -1; }, (m) => { m.series = 3; },
];
const media = [];
for (const base of [movie, episode]) for (const f of mediaMuts) { const m = base(); try { f(m); } catch { continue; } media.push({ input: clone(m), check: checkMedia(clone(m)), received: jsonOut(receivedMedia(clone(m))) }); }
{ const m = episode(); delete m.series; media.push({ input: m, check: checkMedia(clone(m)), received: jsonOut(receivedMedia(clone(m))) }); }

// ---- joined ----
const baseJoined = () => ({ type: "joined", code: "K7MQ2X", you: { peerId: "a1", token: "A".repeat(43) }, serverTime: 55, room: (() => { const r = baseRoom(); delete r.type; delete r.action; return r; })(), media: movie() });
const joinedMuts = [
  (m) => m, (m) => { m.media = null; }, (m) => { delete m.media; }, (m) => { m.media = { kind: "x" }; }, (m) => { m.you.token = "short"; }, (m) => { m.you.peerId = "no good"; },
  (m) => { m.serverTime = -1; }, (m) => { m.code = "abc"; }, (m) => { m.room.rev = 0; }, (m) => { delete m.room; }, (m) => { m.you = 3; },
];
const joined = joinedMuts.map((f) => { const m = baseJoined(); f(m); return { input: clone(m), out: jsonOut(parseJoined(clone(m))) }; });

// ---- relay errors ----
const errs = [{ code: "no_room", message: "x", re: null }, { code: "no_room", message: "x", re: "join" }, { code: "", message: "x", re: null }, { code: "a", message: 3, re: null }, { code: "a", message: "m" }, { code: "a", message: "m", re: 5 }];
const errors = errs.map((m) => { const e = parseRelayError(clone(m)); return { input: m, out: e === null ? null : { code: e.code, message: e.message, re: e.re } }; });

// ---- sameTitle ----
const ids = (o) => o;
const titles = [];
const kinds = [movie(), episode(), { kind: "video", title: "Clip", durationMs: 5000, file: { sizeBytes: 9, oshash: "0123456789abcdef", name: "Clip.MP4" } }];
const variants = (m) => {
  const out = [clone(m)];
  for (const f of [(x) => { x.ids = { imdb: "tt0113277" }; }, (x) => { x.ids = { imdb: "other" }; }, (x) => { x.ids = { imdb: "tt0113277", tmdb: "1" }; }, (x) => { x.ids = { custom: "1" }; }, (x) => { delete x.ids; },
    (x) => { if (x.series) x.series.ids = { tvdb: "7" }; }, (x) => { if (x.series) x.series.ids = { tvdb: "8" }; }, (x) => { x.season = 2; }, (x) => { x.episode = 3; }, (x) => { if (x.series) delete x.series; },
    (x) => { if (x.file) x.file = { oshash: "0123456789ABCDEF" }; }, (x) => { if (x.file) x.file = { sizeBytes: 9, name: "clip.mp4" }; }, (x) => { if (x.file) x.file = { sizeBytes: 9, name: "other.mp4" }; }, (x) => { x.kind = x.kind === "movie" ? "episode" : "movie"; }]) { const x = clone(m); try { f(x); out.push(x); } catch { /* skip */ } }
  return out;
};
for (const a of kinds) for (const va of variants(a)) for (const vb of variants(a)) titles.push({ a: va, b: vb, out: sameTitle(va, vb) });
const titlesTrim = titles.filter((_, i) => i % 7 === 0);

// ---- rank + walk ----
const cand = (i) => { const c = { tag: i }; if (R() < 0.6) c.durationMs = pick([10200000, 10201000, 10205000, 9000000, 0, -5, 1.5, null, 700000000]); if (R() < 0.5) c.sizeBytes = pick([123, 124, undefined]); if (R() < 0.4) c.oshash = pick(["0123456789ABCDEF", "ffffffffffffffff"]); if (R() < 0.4) c.name = pick(["HEAT.MKV", "other.mkv"]); if (R() < 0.4) c.probe = { p: i }; return c; };
const ranks = [];
const walks = [];
for (let n = 0; n < 60; n++) {
  const m = movie(); const cs = Array.from({ length: int(0, 7) }, (_, i) => cand(i));
  const ranked = rankCandidates(m, cs);
  ranks.push({ media: m, candidates: cs, out: ranked.map((c) => c.tag) });
  const outcomes = {}; for (const c of ranked) if (c.probe) outcomes[c.tag] = R() < 0.2 ? "missed" : { durationMs: pick([10200000, 10199000, 9000000, null, 0, 10300000]), tookMs: int(100, 30000) };
  const learned = [];
  const w = await walkCandidates(m, ranked, async (c) => outcomes[c.tag], (i, d) => learned.push([i, d]));
  walks.push({ media: m, ranked, outcomes, out: { probed: w.probed.map((c) => c.tag), result: w.result, choice: w.choice === null ? null : w.choice.tag, deltaMs: w.deltaMs, learned } });
}

// ---- reconcile ----
const recs = [];
for (let n = 0; n < 500; n++) {
  const phase = pick(["idle", "paused", "waiting", "playing", "playing", "playing"]);
  const duration = pick([60000, 2700000, 10200000]);
  const room = { phase, positionMs: int(0, duration), atMs: int(0, 5000), rate: pick([0.5, 1, 1, 1.25, 2]) };
  const serverNowMs = int(0, 9000);
  const offsetMs = pick([0, 0, 200, -300, -2000, 50000]);
  const target = Math.max(0, Math.floor(room.positionMs + Math.max(0, serverNowMs - room.atMs) * room.rate) + offsetMs);
  const player = { positionMs: Math.max(0, target + pick([0, 100, -200, 400, -400, 1200, -1500, 2500, -3000, 100000])), paused: R() < 0.3, buffering: R() < 0.1, durationMs: pick([null, duration, duration - 5000]), canSetRate: R() < 0.7, rate: pick([1, 1, 1.04, 0.96, room.rate]), seekAccuracyMs: pick([0, 0, 100, 3000]) };
  const input = { room, durationMs: duration, serverNowMs, offsetMs, player, nudging: R() < 0.4, sinceSeekMs: pick([null, 0, 1999, 2000, 5000]) };
  recs.push({ input, out: jsonOut(reconcile(clone(input))) });
}

writeFileSync("plex-client/android/app/src/test/resources/owp/fixtures.json", JSON.stringify({ rooms, media, joined, errors, titles: titlesTrim, ranks, walks, recs }));
console.log({ rooms: rooms.length, media: media.length, joined: joined.length, titles: titlesTrim.length, ranks: ranks.length, walks: walks.length, recs: recs.length, roomNull: rooms.filter((r) => r.out === null).length, mediaBad: media.filter((m) => m.check).length, matched: walks.filter((w) => w.out.result === "matched").length });
