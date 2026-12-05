// Runs the real TypeScript WatchParty (openwatchparty SDK) through scripted sessions on fake sockets and a fake clock,
// and writes what it did (messages sent, state changes, events, outcomes) to
// plex-client/android/app/src/test/resources/owp/party.json. OwpPartyTest replays the same scripts through the Kotlin port.
// Run from the repository root: node scripts/owp-party-fixtures.mjs
import { writeFileSync } from "node:fs";
import { mock } from "node:test";
import { WatchParty } from "../node_modules/openwatchparty/dist/party.js";
import { Relays } from "../node_modules/openwatchparty/dist/relays.js";

globalThis.WebSocket ??= { OPEN: 1 };

const TOKEN = "A".repeat(43);
const movie = () => ({ kind: "movie", title: "Heat", year: 1995, durationMs: 10200000, ids: { imdb: "tt0113277" }, file: { sizeBytes: 123, oshash: "0123456789abcdef", name: "heat.mkv" } });
const other = () => ({ kind: "movie", title: "Ronin", year: 1998, durationMs: 7200000, ids: { imdb: "tt0122690" } });
const P = (id, host, extra = {}) => ({ peerId: id, name: "N" + id, client: "App/1", host, connected: true, player: "idle", match: null, offsetMs: 0, ...extra });
const roomOf = (o = {}) => ({ rev: 1, code: "K7MQ2X", epoch: 0, phase: "idle", positionMs: 0, atMs: 0, rate: 1, control: "host", locked: false, waitingOn: [], participants: [P("me", true)], ...o });
const joinedMsg = (o = {}) => ({ type: "joined", code: o.code ?? "K7MQ2X", you: { peerId: o.peerId ?? "me", token: TOKEN }, serverTime: 1000, room: roomOf(o.room ?? {}), media: o.media ?? null });
const roomMsg = (room, extra = {}) => ({ type: "room", ...room, ...extra });
const err = (re, code, message = "no") => ({ type: "error", re, code, message });
const guestRoom = (o = {}) => roomOf({ code: "K7MQ2X", participants: [P("host", true), P("me", false)], ...o });

const scenarios = [];
const add = (name, opts, steps) => scenarios.push({ name, opts, steps });
const custom = { relays: "custom", base: "https://relay.example.com" };
const pub = (http = []) => ({ relays: "public", http });

add("createSingle", custom, [
  ["create"], ["open", 0], ["advance", 100], ["recv", 0, joinedMsg()], ["advance", 100], ["pongLast", 0, 5000], ["advance", 1500],
  ["cmd", "play"], ["cmd", "setControl", "bogus"], ["cmd", "setMedia", { kind: "movie" }, "r", 0], ["cmd", "setMedia", movie(), "ref-1", 5000], ["advance", 100],
  ["recv", 0, roomMsg(roomOf({ rev: 2, epoch: 1, phase: "paused", positionMs: 5000, atMs: 6000 }), { media: movie(), action: { kind: "setMedia", by: "me" } })], ["advance", 800],
  ["cmd", "roomPositionMs"], ["cmd", "play"], ["recv", 0, roomMsg(roomOf({ rev: 3, epoch: 1, phase: "playing", positionMs: 5000, atMs: 7000 }), { action: { kind: "play", by: "me" } })], ["advance", 2000],
  ["cmd", "roomPositionMs"], ["cmd", "seek", -1], ["cmd", "seek", 20000], ["advance", 300], ["recv", 0, err("seek", "forbidden")], ["cmd", "setRate", 3], ["cmd", "setRate", 1.5],
  ["cmd", "pause"], ["advance", 2500], ["cmd", "setOffset", 99999999999], ["cmd", "setOffset", 1500], ["advance", 600], ["cmd", "setControl", "everyone"], ["cmd", "lock", true], ["cmd", "kick", "nobody"],
  ["recv", 0, roomMsg(roomOf({ rev: 4, epoch: 1, phase: "paused", positionMs: 9000, atMs: 12000, control: "everyone", participants: [P("me", true, { player: "loading" }), P("g1", false)] }), { action: { kind: "pause", by: "me" } })],
  ["advance", 400], ["cmd", "transferHost", "g1"], ["cmd", "clearMedia"], ["advance", 16000], ["cmd", "leave"], ["advance", 100], ["cmd", "play"], ["cmd", "leave"],
]);

add("createRace", pub(), [
  ["create"], ["open", 0], ["open", 1], ["open", 2], ["advance", 200], ["pongLast", 1, 3000], ["advance", 100], ["recv", 1, joinedMsg({ code: "9ABCDE" })], ["advance", 1000], ["recv", 0, { type: "pong", id: 1, serverTime: 5 }],
  ["advance", 6000], ["cmd", "end"], ["recv", 1, { type: "closed", reason: "ended" }], ["advance", 500], ["create"],
]);

add("createRaceAllFail", pub(), [["create"], ["fail", 0], ["fail", 1], ["advance", 100], ["fail", 2], ["advance", 100], ["create"], ["advance", 100]]);
add("createRaceTimeout", pub(), [["create"], ["open", 0], ["advance", 11000], ["create"], ["advance", 11000]]);

add("createRelayFull", pub(), [
  ["create"], ["open", 0], ["open", 1], ["open", 2], ["pongLast", 0, 100], ["advance", 100], ["recv", 0, err("create", "relay_full")], ["advance", 100], ["open", 3], ["advance", 100],
  ["recv", 3, err("create", "relay_full")], ["advance", 100], ["open", 4], ["advance", 100], ["recv", 4, err("create", "relay_full")], ["advance", 200],
]);

add("createRelayFullThenOk", pub(), [
  ["create"], ["open", 0], ["open", 1], ["open", 2], ["pongLast", 2, 100], ["advance", 100], ["recv", 2, err("create", "relay_full")], ["advance", 100], ["open", 3], ["advance", 100],
  ["recv", 3, joinedMsg({ code: "2ABCDE" })], ["advance", 1200], ["pongLast", 3, 0], ["advance", 1000],
]);

add("createOtherError", custom, [["create"], ["open", 0], ["advance", 100], ["recv", 0, err("create", "rate_limited")], ["advance", 100], ["create"], ["open", 1], ["advance", 11000]]);
add("createClosedBeforeAnswer", custom, [["create"], ["open", 0], ["advance", 100], ["serverClose", 0, 1006], ["advance", 100]]);
add("createMalformedJoined", custom, [["create"], ["open", 0], ["advance", 100], ["recv", 0, { type: "joined", code: "K7MQ2X" }], ["advance", 100]]);
add("createCancelledBeforeSend", custom, [["create"], ["cmd", "leave"], ["open", 0], ["advance", 100], ["create"], ["advance", 100]]);
add("createCancelledAfterSend", custom, [["create"], ["open", 0], ["advance", 100], ["cmd", "leave"], ["advance", 100], ["recv", 0, joinedMsg()], ["advance", 100]]);
add("createCancelledThenError", custom, [["create"], ["open", 0], ["advance", 100], ["cmd", "leave"], ["recv", 0, err("create", "rate_limited")], ["advance", 100]]);
add("createCancelledTimeout", custom, [["create"], ["open", 0], ["advance", 100], ["cmd", "leave"], ["advance", 11000]]);

add("joinGuest", pub(), [
  ["join", "k7m-q2x"], ["open", 0], ["advance", 100], ["recv", 0, joinedMsg({ room: guestRoom({ rev: 4, epoch: 2, phase: "paused", positionMs: 3000, atMs: 900 }), media: movie() })],
  ["advance", 100], ["pongLast", 0, 2500], ["advance", 600], ["cmd", "play"], ["cmd", "kick", "me"], ["cmd", "end"], ["cmd", "roomPositionMs"], ["cmd", "acceptMismatch"], ["cmd", "declineMismatch"],
  ["recv", 0, roomMsg(guestRoom({ rev: 5, epoch: 2, participants: [P("host", true), P("me", false), P("x9", false)] }), { action: { kind: "join", by: "x9" } })], ["advance", 300],
  ["recv", 0, roomMsg(guestRoom({ rev: 5, epoch: 2 }))],
  ["recv", 0, roomMsg(guestRoom({ rev: 6, epoch: 2, phase: "playing", positionMs: 3000, atMs: 4000, participants: [P("host", true), P("me", false, { player: "idle", match: { state: "unavailable" } })] }), { action: { kind: "play", by: "host" } })],
  ["advance", 1000], ["recv", 0, roomMsg(guestRoom({ rev: 7, epoch: 3, phase: "paused", positionMs: 0 }), { media: other(), action: { kind: "setMedia", by: "host" } })], ["advance", 600],
  ["recv", 0, roomMsg(guestRoom({ rev: 8, epoch: 4 }))], ["advance", 100], ["recv", 0, roomMsg(guestRoom({ rev: 8, epoch: 3 }), { action: { kind: "x" } })],
  ["recv", 0, roomMsg(guestRoom({ rev: 9, epoch: 5 }), { media: { kind: "bad" } })], ["advance", 100], ["join", "K7MQ2X"],
]);

add("joinKicked", pub(), [
  ["join", "K7MQ2X"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg({ room: guestRoom(), media: null })], ["advance", 1000], ["pongLast", 0, 0], ["advance", 300],
  ["recv", 0, { type: "closed", reason: "kicked" }], ["advance", 100], ["join", "K7MQ2X"], ["open", 1], ["advance", 50], ["recv", 1, joinedMsg({ room: guestRoom() })], ["advance", 100],
  ["recv", 1, { type: "closed", reason: "" }], ["recv", 1, { type: "closed", reason: "expired" }], ["advance", 100],
]);

add("joinBufferedMessages", pub(), [
  ["join", "K7MQ2X"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg({ room: guestRoom({ rev: 2 }) })], ["recv", 0, roomMsg(guestRoom({ rev: 3, phase: "paused" }), { action: { kind: "pause", by: "host" } })],
  ["advance", 200], ["pongLast", 0, 0], ["advance", 100],
]);

add("joinBadCode", pub(), [["join", "xx"], ["advance", 10], ["join", "ZZZZZZ"], ["advance", 100], ["join", "I00000"], ["advance", 100]]);
add("joinUnownedRefreshes", pub(["{\"relays\":[{\"id\":\"all\",\"name\":\"All\",\"url\":\"wss://all.example/v1/ws\",\"prefixes\":\"23456789ABCDEFGHJKMNPQRSTUVWXYZ\"}]}"]), [
  ["join", "KZZZZZ"], ["advance", 100], ["open", 0], ["advance", 100], ["recv", 0, joinedMsg({ code: "KZZZZZ", room: guestRoom({ code: "KZZZZZ" }) })], ["advance", 100],
]);
add("joinUnownedStillUnowned", pub(), [["join", "ZZZZZZ"], ["advance", 100], ["join", "ZZZZZZ"], ["advance", 100]]);
add("joinNotFoundMoved", pub(["{\"relays\":[{\"id\":\"na\",\"name\":\"NA\",\"url\":\"wss://na.relay.openwatch.party/v1/ws\",\"prefixes\":\"2345678\"},{\"id\":\"eu\",\"name\":\"EU\",\"url\":\"wss://eu.relay.openwatch.party/v1/ws\",\"prefixes\":\"9ABCDEF\"},{\"id\":\"mv\",\"name\":\"Moved\",\"url\":\"wss://mv.example/v1/ws\",\"prefixes\":\"GHJKMNP\"}]}"]), [
  ["join", "K7MQ2X"], ["open", 0], ["advance", 50], ["recv", 0, err("join", "room_not_found")], ["advance", 100], ["open", 1], ["advance", 50], ["recv", 1, joinedMsg({ room: guestRoom() })], ["advance", 100],
]);
add("joinNotFoundSame", pub(), [["join", "K7MQ2X"], ["open", 0], ["advance", 50], ["recv", 0, err("join", "room_not_found")], ["advance", 100], ["join", "K7MQ2X"], ["open", 1], ["advance", 50], ["recv", 1, err("join", "room_locked")], ["advance", 100]]);
add("joinWithCreate", custom, [["join", "K7MQ2X", true], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg()], ["advance", 100], ["cmd", "leave"]]);
add("joinCancelledDuringRefresh", pub(), [["join", "ZZZZZZ"], ["advance", 10], ["cmd", "leave"], ["advance", 100], ["join", "K7MQ2X"], ["advance", 100]]);
add("joinLinkFails", pub(), [["join", "K7MQ2X"], ["fail", 0], ["advance", 100]]);
add("joinConnectTimeout", pub(), [["join", "K7MQ2X"], ["advance", 11000], ["join", "K7MQ2X"], ["open", 1], ["advance", 11000]]);
add("alreadyInRoom", custom, [["create"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg()], ["advance", 100], ["create"], ["join", "K7MQ2X"], ["advance", 100], ["cmd", "leave"], ["create"], ["create"]]);

const droppedBase = (extra = []) => [["create"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg({ room: roomOf({ rev: 2, epoch: 1, phase: "paused" }), media: movie() })], ["advance", 100], ["pongLast", 0, 0], ["advance", 400], ...extra];

add("resumeOk", custom, droppedBase([
  ["serverClose", 0, 1006], ["advance", 100], ["advance", 600], ["open", 1], ["advance", 50], ["recv", 1, joinedMsg({ room: roomOf({ rev: 5, epoch: 1, phase: "paused", participants: [P("me", true), P("n2", false)] }), media: movie() })],
  ["advance", 100], ["pongLast", 1, 0], ["advance", 600], ["cmd", "roomPositionMs"],
]));
add("resumeFirstFailsThenOk", custom, droppedBase([
  ["serverClose", 0, 1006], ["advance", 700], ["fail", 1], ["advance", 1500], ["open", 2], ["advance", 50], ["recv", 2, err("resume", "rate_limited")], ["advance", 3500], ["open", 3], ["advance", 50],
  ["recv", 3, joinedMsg({ room: roomOf({ rev: 6, epoch: 1, phase: "paused" }), media: movie() })], ["advance", 100], ["pongLast", 3, 0], ["advance", 500],
]));
add("resumeFailedEnds", custom, droppedBase([["serverClose", 0, 1006], ["advance", 700], ["open", 1], ["advance", 50], ["recv", 1, err("resume", "resume_failed")], ["advance", 100], ["cmd", "play"]]));
add("resumeClientBlocked", custom, droppedBase([["serverClose", 0, 1006], ["advance", 700], ["open", 1], ["advance", 50], ["recv", 1, err("resume", "client_blocked")], ["advance", 100]]));
add("resumeNewEpoch", custom, droppedBase([
  ["serverClose", 0, 1006], ["advance", 700], ["open", 1], ["advance", 50], ["recv", 1, joinedMsg({ room: roomOf({ rev: 9, epoch: 4, phase: "paused" }), media: other() })], ["advance", 100], ["pongLast", 1, 0], ["advance", 500],
]));
add("resumeNoSampleTimeout", custom, droppedBase([["serverClose", 0, 1006], ["advance", 700], ["open", 1], ["advance", 50], ["recv", 1, joinedMsg({ room: roomOf({ rev: 6, epoch: 1 }), media: movie() })], ["advance", 11000], ["advance", 3000]]));
add("resumeCancelledByLeave", custom, droppedBase([["serverClose", 0, 1006], ["advance", 700], ["open", 1], ["advance", 50], ["cmd", "leave"], ["recv", 1, joinedMsg({ room: roomOf({ rev: 6, epoch: 1 }), media: movie() })], ["advance", 100]]));
add("resumeDeadline", custom, droppedBase([["serverClose", 0, 1006], ["advance", 300000], ["advance", 2000]]));
add("resumeReplaced", custom, droppedBase([["serverClose", 0, 4000], ["advance", 100]]));
add("resumeJoinedMalformed", custom, droppedBase([["serverClose", 0, 1006], ["advance", 700], ["open", 1], ["advance", 50], ["recv", 1, { type: "joined" }], ["advance", 100]]));
add("resumeDuringPendingSetMedia", custom, [
  ["create"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg({ room: roomOf({ rev: 2, epoch: 1, phase: "paused" }), media: other() })], ["advance", 100], ["pongLast", 0, 0], ["advance", 400],
  ["cmd", "setMedia", movie(), "ref-m", 0], ["serverClose", 0, 1006], ["advance", 700], ["open", 1], ["advance", 50],
  ["recv", 1, joinedMsg({ room: roomOf({ rev: 3, epoch: 1, phase: "paused" }), media: other() })], ["advance", 100], ["pongLast", 1, 0], ["advance", 500],
  ["recv", 1, err("setMedia", "forbidden")], ["advance", 300],
]);
add("resumeGuestDropsPendingSetMedia", custom, [
  ["create"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg({ room: roomOf({ rev: 2, epoch: 1, phase: "paused" }), media: other() })], ["advance", 100], ["pongLast", 0, 0], ["advance", 400],
  ["cmd", "setMedia", movie(), "ref-m", 0], ["serverClose", 0, 1006], ["advance", 700], ["open", 1], ["advance", 50],
  ["recv", 1, joinedMsg({ room: roomOf({ rev: 3, epoch: 1, phase: "paused", participants: [P("n2", true), P("me", false)] }), media: other() })], ["advance", 100], ["pongLast", 1, 0], ["advance", 500],
]);
add("ownMediaRoundTrip", custom, [
  ["create"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg()], ["advance", 100], ["pongLast", 0, 0], ["advance", 400], ["cmd", "setMedia", movie(), "ref-own", 1000], ["advance", 100],
  ["recv", 0, roomMsg(roomOf({ rev: 2, epoch: 1, phase: "paused", positionMs: 1000, atMs: 700 }), { media: movie(), action: { kind: "setMedia", by: "me" } })], ["advance", 600],
  ["recv", 0, roomMsg(roomOf({ rev: 3, epoch: 2, phase: "paused" }), { media: other(), action: { kind: "setMedia", by: "me" } })], ["advance", 600],
  ["recv", 0, roomMsg(roomOf({ rev: 4, epoch: 3, phase: "paused" }), { media: movie(), action: { kind: "setMedia", by: "me" } })], ["advance", 600],
]);
add("statusThrottle", custom, [
  ["create"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg({ room: roomOf({ rev: 2, epoch: 1 }), media: movie() })], ["advance", 100], ["pongLast", 0, 0], ["advance", 100],
  ["cmd", "setOffset", 100], ["cmd", "setOffset", 200], ["cmd", "setOffset", 300], ["advance", 100], ["advance", 200], ["cmd", "setOffset", 400], ["advance", 600],
  ["advance", 15000], ["advance", 15000],
]);
add("commandHold", custom, [
  ["create"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg({ room: roomOf({ rev: 2, epoch: 1 }), media: movie() })], ["advance", 100], ["pongLast", 0, 0], ["advance", 100],
  ["cmd", "seek", 1000], ["cmd", "seek", 2000], ["advance", 2100], ["cmd", "setRate", 2], ["recv", 0, err("rate", "forbidden")], ["advance", 100],
]);
add("guestForbidden", pub(), [
  ["join", "K7MQ2X"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg({ room: guestRoom({ rev: 2, epoch: 1 }), media: movie() })], ["advance", 100], ["pongLast", 0, 0], ["advance", 100],
  ["cmd", "play"], ["cmd", "pause"], ["cmd", "seek", 5], ["cmd", "setRate", 1], ["cmd", "setMedia", movie(), "r", 0], ["cmd", "clearMedia"], ["cmd", "setControl", "everyone"], ["cmd", "transferHost", "host"], ["cmd", "kick", "host"], ["cmd", "lock", true], ["cmd", "end"],
  ["recv", 0, roomMsg(guestRoom({ rev: 3, epoch: 1, control: "everyone" }))], ["advance", 100], ["cmd", "play"], ["cmd", "seek", 7000], ["cmd", "setRate", 0.5], ["advance", 100], ["cmd", "leave"],
]);
add("invalidMessagesIgnored", custom, [
  ["create"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg({ room: roomOf({ rev: 2, epoch: 1 }), media: movie() })], ["advance", 100], ["pongLast", 0, 0], ["advance", 100],
  ["recv", 0, "not json"], ["recv", 0, { type: "room", rev: 1 }], ["recv", 0, roomMsg(roomOf({ rev: 2 }))], ["recv", 0, roomMsg(roomOf({ rev: 1 }))], ["recv", 0, { type: "error", code: 5 }], ["recv", 0, { type: "error", code: "x", message: "m", re: null }],
  ["recv", 0, { type: "closed" }], ["recv", 0, { type: "mystery" }], ["advance", 100],
]);

// ---- run ----
function summary(s) {
  return {
    connection: s.connection, peerId: s.peerId, endReason: s.endReason, rev: s.room?.rev ?? null, epoch: s.room?.epoch ?? null, phase: s.room?.phase ?? null,
    host: s.isHost, ctl: s.canControl, match: s.match ? { state: s.match.state, deltaMs: s.match.deltaMs ?? null } : null, player: s.player, offsetMs: s.offsetMs,
    media: s.media ? s.media.title : null, choice: s.choice ? { id: s.choice.id, ref: s.choice.ref ?? null, d: s.choice.durationMs ?? null } : null, n: s.room?.participants.length ?? null,
  };
}
function eventSummary(e) {
  switch (e.type) {
    case "participantJoined": case "participantLeft": return { type: e.type, peerId: e.participant.peerId };
    case "action": return { type: e.type, kind: e.kind, by: e.byPeerId, byMe: e.byMe, rev: e.room.rev };
    case "error": return { type: e.type, code: e.error.code, re: e.error.re ?? null };
    case "ended": return { type: e.type, reason: e.reason, error: e.error?.code ?? null };
    default: return { type: e.type };
  }
}
const flush = () => new Promise((r) => setImmediate(r));

async function run(scn) {
  mock.timers.enable({ apis: ["setTimeout"], now: 0 });
  const log = []; let now = 0; const sockets = [];
  const http = [...(scn.opts.http ?? [])];
  const relays = scn.opts.relays === "public" ? Relays.public({ httpGet: async (url) => { log.push(["http", now, url]); return http.length ? http.shift() : ""; } }) : Relays.at(scn.opts.base);
  const party = new WatchParty({
    relays, client: "Test/1.0", name: "Ann", random: () => 0.5, nowMs: () => now,
    connect: (url) => {
      const i = sockets.length;
      const ws = { i, url, readyState: 0, send(m) { log.push(["sent", now, i, JSON.parse(m)]); }, close(code) { log.push(["wsclose", now, i, code]); ws.readyState = 3; } };
      sockets.push(ws); log.push(["connect", now, i, url]); return ws;
    },
  });
  party.on("state", (s) => log.push(["state", now, summary(s)]));
  party.on("event", (e) => log.push(["event", now, eventSummary(e)]));
  const settled = (what) => (p) => p.then((v) => log.push(["settled", now, what, "ok", v ?? null]), (e) => log.push(["settled", now, what, e.code ?? "Error", null]));
  let n = 0;
  for (const step of scn.steps) {
    const [op, ...a] = step;
    if (op === "create") settled("create#" + n++)(party.create());
    else if (op === "join") settled("join#" + n++)(party.join(a[0], a[1] ? { create: true } : undefined));
    else if (op === "open") { const ws = sockets[a[0]]; ws.readyState = 1; ws.onopen(); }
    else if (op === "fail") { const ws = sockets[a[0]]; ws.readyState = 3; ws.onerror(); ws.onclose({ code: 1006 }); }
    else if (op === "recv") { const ws = sockets[a[0]]; if (ws.readyState === 1) ws.onmessage({ data: typeof a[1] === "string" ? a[1] : JSON.stringify(a[1]) }); }
    else if (op === "serverClose") { const ws = sockets[a[0]]; ws.readyState = 3; ws.onclose({ code: a[1] }); }
    else if (op === "pongLast") {
      const ws = sockets[a[0]];
      const pings = log.filter((l) => l[0] === "sent" && l[2] === a[0] && l[3].type === "ping");
      const last = pings[pings.length - 1];
      if (last && ws.readyState === 1) ws.onmessage({ data: JSON.stringify({ type: "pong", id: last[3].id, serverTime: now + a[1] }) });
    } else if (op === "advance") { for (let t = 0; t < a[0]; t += 50) { now += 50; mock.timers.tick(50); await flush(); } }
    else if (op === "cmd") {
      const [name, ...args] = a; let r = null; let error = null;
      try { r = party[name](...args) ?? null; } catch (e) { error = e.code ?? "Error"; }
      log.push(["cmd", now, name, error === null ? { ok: r } : { error }]);
    }
    await flush(); await flush();
  }
  log.push(["final", now, summary(party.state)]);
  party.close();
  await flush();
  mock.timers.reset();
  return log;
}

const out = [];
for (const scn of scenarios) out.push({ name: scn.name, opts: scn.opts, steps: scn.steps, log: await run(scn) });
writeFileSync("plex-client/android/app/src/test/resources/owp/party.json", JSON.stringify(out));
console.log(out.map((s) => `${s.name}: ${s.log.length}`).join("\n"));
