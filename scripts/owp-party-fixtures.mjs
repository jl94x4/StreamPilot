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


// ---- part two: matching and following ----
const gj = (extra = [], room = {}) => [["join", "K7MQ2X"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg({ room: guestRoom({ rev: 2, epoch: 1, phase: "paused", positionMs: 0, atMs: 100, ...room }), media: movie() })], ["advance", 100], ["pongLast", 0, 0], ["advance", 100], ...extra];
const R = (cands, o = {}) => ({ delayMs: 130, candidates: cands, ...o });
const A = { a1: { rate: true, durationMs: 10200000 }, a2: { rate: false, durationMs: 10200000 }, slow: { rate: true, durationMs: 10200000, cmdDelayMs: 700 }, nodur: { rate: true }, blocked: { rate: true, durationMs: 10200000, failPlay: true }, coarse: { rate: true, durationMs: 10200000, seekAccuracyMs: 1200 } };
const addp = (name, extra, steps) => add(name, { ...pub(), ...extra }, steps);
const full = { tag: "f1", durationMs: 10200000, name: "heat.mkv" };
const playRoom = (rev, positionMs, atMs, o = {}) => ["recv", 0, roomMsg(guestRoom({ rev, epoch: 1, phase: "playing", positionMs, atMs, ...o }), { action: { kind: "play", by: "host" } })];

addp("matchByDuration", { resolver: R([full]) }, gj([["advance", 300], ["attach", "a1", "f1"], ["advance", 600], ["adapterSet", "a1", { buffering: true }], ["playerChanged"], ["advance", 700], ["adapterSet", "a1", { buffering: false }], ["advance", 600]]));
addp("matchWithinTolerance", { resolver: R([{ tag: "f1", durationMs: 10201400 }]) }, gj([["advance", 300]]));
addp("matchOutsideTolerance", { resolver: R([{ tag: "f1", durationMs: 10201600 }]) }, gj([["advance", 300], ["cmd", "acceptMismatch"], ["attach", "a1", "f1"], ["advance", 600]]));
addp("matchByProbe", { resolver: R([{ tag: "p1", probe: { delayMs: 400, value: 10200500 } }]) }, gj([["advance", 200], ["advance", 600]]));
addp("matchProbeFails", { resolver: R([{ tag: "p1", probe: { delayMs: 100, error: true } }, { tag: "p2", probe: { delayMs: 100, value: null } }, { tag: "p3", probe: { delayMs: 100, value: -4 } }]) }, gj([["advance", 1200]]));
addp("matchRankedWalk", { resolver: R([{ tag: "far", durationMs: 9000000 }, { tag: "near", durationMs: 10000000 }, { tag: "p1", probe: { delayMs: 200, value: 10200000 } }, { tag: "name", durationMs: 8000000, name: "HEAT.MKV" }]) }, gj([["advance", 1200]]));
addp("matchProbeLimit", { resolver: R([1, 2, 3, 4, 5, 6].map((n) => ({ tag: "p" + n, probe: { delayMs: 100, value: 5000000 + n } }))) }, gj([["advance", 2000]]));
addp("matchProbeBudget", { resolver: R([{ tag: "p1", probe: { delayMs: 40000, value: 5000000 } }, { tag: "p2", probe: { delayMs: 40000, value: 5000001 } }, { tag: "p3", probe: { delayMs: 10, value: 10200000 } }]) }, gj([["advance", 70000]]));
addp("matchResolverFails", { resolver: R([], { error: true }) }, gj([["advance", 400]]));
addp("matchResolverSilent", { resolver: R([], { never: true }) }, gj([["advance", 31000]]));
addp("matchResolverEmpty", { resolver: R([]) }, gj([["advance", 400], ["cmd", "resolveAgain"], ["advance", 400]]));
addp("matchMismatchAccept", { resolver: R([{ tag: "m1", durationMs: 10500000 }]) }, gj([["advance", 300], ["attach", "a1", "m1"], ["advance", 200], ["cmd", "acceptMismatch"], ["advance", 800], ["cmd", "acceptMismatch"]]));
addp("matchMismatchDecline", { resolver: R([{ tag: "m1", durationMs: 10500000 }]) }, gj([["advance", 300], ["cmd", "declineMismatch"], ["advance", 600], ["cmd", "resolveAgain"], ["advance", 400]]));
addp("matchEpochChangeCancels", { resolver: R([{ tag: "p1", probe: { delayMs: 5000, value: 10200000 } }]) }, gj([["advance", 400], ["recv", 0, roomMsg(guestRoom({ rev: 3, epoch: 2, phase: "paused" }), { media: other(), action: { kind: "setMedia", by: "host" } })], ["advance", 6000]]));
addp("matchLeaveCancels", { resolver: R([{ tag: "p1", probe: { delayMs: 5000, value: 10200000 } }]) }, gj([["advance", 400], ["cmd", "leave"], ["advance", 6000]]));
addp("chooseKnownDuration", { resolver: R([]) }, gj([["advance", 400], ["choose", { tag: "c1", durationMs: 10200000 }], ["advance", 100], ["choose", { tag: "c2", durationMs: 10250000 }], ["advance", 100], ["attach", "a1", "c2"], ["advance", 600]]));
addp("chooseProbed", { resolver: R([]) }, gj([["advance", 400], ["choose", { tag: "c1", probe: { delayMs: 300, value: 10200100 } }], ["advance", 500], ["choose", { tag: "c2", probe: { delayMs: 300, error: true } }], ["advance", 500], ["choose", { tag: "c3" }], ["advance", 100]]));
addp("chooseSuperseded", { resolver: R([]) }, gj([["advance", 400], ["choose", { tag: "c1", probe: { delayMs: 500, value: 10200000 } }], ["advance", 100], ["choose", { tag: "c2", probe: { delayMs: 200, value: 10200000 } }], ["advance", 800]]));
addp("chooseCancelledByNewMedia", { resolver: R([]) }, gj([["advance", 400], ["choose", { tag: "c1", probe: { delayMs: 800, value: 10200000 } }], ["advance", 100], ["recv", 0, roomMsg(guestRoom({ rev: 3, epoch: 2 }), { media: other(), action: { kind: "setMedia", by: "host" } })], ["advance", 1000]]));
addp("chooseNoMedia", { resolver: R([]) }, [["join", "K7MQ2X"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg({ room: guestRoom({ rev: 2 }), media: null })], ["advance", 100], ["choose", { tag: "c1", durationMs: 5 }], ["advance", 100]]);
addp("resolveAgainWithChoice", { resolver: R([full, { tag: "g2", durationMs: 10200200 }]) }, gj([["advance", 400], ["cmd", "resolveAgain"], ["advance", 400]]));

const follow = [["advance", 300], ["attach", "a1", "f1"], ["advance", 300]];
addp("followPaused", { resolver: R([full]) }, gj([...follow, ["adapterSet", "a1", { positionMs: 5000 }], ["playerChanged"], ["advance", 1500], ["recv", 0, roomMsg(guestRoom({ rev: 3, epoch: 1, phase: "paused", positionMs: 60000, atMs: 3000 }), { action: { kind: "seek", by: "host" } })], ["advance", 1500]]));
addp("followPlaying", { resolver: R([full]) }, gj([...follow, playRoom(3, 0, 1200), ["advance", 3000], ["adapterSet", "a1", { positionMs: 4800 }], ["advance", 3000]]));
addp("followNudge", { resolver: R([full]) }, gj([...follow, playRoom(3, 0, 700), ["advance", 2000], ["adapterSet", "a1", { positionMs: 1100 }], ["advance", 3000], ["adapterSet", "a1", { positionMs: 5200 }], ["advance", 3000]]));
addp("followNoRate", { resolver: R([full]) }, gj([["advance", 300], ["attach", "a2", "f1"], playRoom(3, 0, 700), ["advance", 2000], ["adapterSet", "a2", { positionMs: 1400 }], ["advance", 3000]]));
addp("followFutureStart", { resolver: R([full]) }, gj([...follow, playRoom(3, 2000, 3400), ["advance", 4000]]));
addp("followBlocked", { resolver: R([full]) }, gj([["advance", 300], ["attach", "blocked", "f1"], playRoom(3, 0, 500), ["advance", 2500], ["recv", 0, roomMsg(guestRoom({ rev: 4, epoch: 1, phase: "paused", positionMs: 2000, atMs: 3000 }), { action: { kind: "pause", by: "host" } })], ["advance", 1500]]));
addp("followCoarseSeek", { resolver: R([full]) }, gj([["advance", 300], ["attach", "coarse", "f1"], ["adapterSet", "coarse", { positionMs: 1000 }], ["advance", 1500]]));
addp("followNoFirstFrame", { resolver: R([full]) }, gj([["advance", 300], ["attach", "a1", "f1"], ["adapterSet", "a1", { firstFrame: false }], ["advance", 1000], ["adapterSet", "a1", { firstFrame: true }], ["advance", 1000]]));
addp("followNoDuration", { resolver: R([full]) }, gj([["advance", 300], ["attach", "nodur", "f1"], playRoom(3, 0, 500), ["advance", 2500]]));
addp("followWrongRef", { resolver: R([full]) }, gj([["advance", 300], ["attach", "a1", "other"], ["advance", 600], ["attach", "a1", "f1"], ["advance", 600]]));
addp("followOffset", { resolver: R([full]) }, gj([...follow, ["cmd", "setOffset", 2000], playRoom(3, 0, 900), ["advance", 3000], ["cmd", "setOffset", -500], ["advance", 2000]]));
addp("followWaiting", { resolver: R([full]) }, gj([...follow, ["recv", 0, roomMsg(guestRoom({ rev: 3, epoch: 1, phase: "waiting", positionMs: 3000, atMs: 800, waitingOn: ["me"] }), { action: { kind: "buffer", by: null } })], ["advance", 1500], ["adapterSet", "a1", { positionMs: 3000 }], ["advance", 1000]]));
addp("followEnded", { resolver: R([full]) }, gj([...follow, playRoom(3, 10190000, 700), ["advance", 3000]]));
addp("detachAndReattach", { resolver: R([full]) }, gj([...follow, ["detach", "a1"], ["advance", 800], ["attach", "a1", "f1"], ["advance", 800], ["detach", null], ["advance", 600], ["detach", "a1"], ["advance", 600]]));
addp("swapAdapters", { resolver: R([full]) }, gj([["advance", 300], ["attach", "slow", "f1"], ["advance", 300], playRoom(3, 0, 700), ["advance", 2000], ["adapterSet", "slow", { positionMs: 1400 }], ["advance", 1500], ["attach", "a1", "f1"], ["advance", 1500]]));
addp("hostWithAdapter", { resolver: R([]) }, [
  ["create"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg()], ["advance", 100], ["pongLast", 0, 0], ["advance", 300],
  ["cmd", "setMedia", movie(), "own-1", 4000], ["attach", "a1", "own-1"], ["advance", 100],
  ["recv", 0, roomMsg(roomOf({ rev: 2, epoch: 1, phase: "paused", positionMs: 4000, atMs: 700 }), { media: movie(), action: { kind: "setMedia", by: "me" } })], ["advance", 1500],
  ["cmd", "play"], ["recv", 0, roomMsg(roomOf({ rev: 3, epoch: 1, phase: "playing", positionMs: 4000, atMs: 2400 }), { action: { kind: "play", by: "me" } })], ["advance", 2500],
  ["adapterSet", "a1", { positionMs: 20000 }], ["cmd", "seek", 20000], ["advance", 600], ["cmd", "setRate", 1.5], ["advance", 400], ["cmd", "pause"], ["advance", 2200],
  ["recv", 0, roomMsg(roomOf({ rev: 4, epoch: 1, phase: "paused", positionMs: 21000, atMs: 6500 }), { action: { kind: "pause", by: "me" } })], ["advance", 1500],
]);
addp("hostSetMediaPending", { resolver: R([]) }, [
  ["create"], ["open", 0], ["advance", 50], ["recv", 0, joinedMsg({ room: roomOf({ rev: 2, epoch: 1, phase: "paused" }), media: other() })], ["advance", 100], ["pongLast", 0, 0], ["advance", 300],
  ["attach", "a1", "x"], ["cmd", "setMedia", movie(), "x", 0], ["advance", 300], ["recv", 0, err("setMedia", "forbidden")], ["advance", 300],
]);
addp("resumeWhileFollowing", { resolver: R([full]) }, gj([...follow, playRoom(3, 0, 700), ["advance", 1500], ["serverClose", 0, 1006], ["advance", 800], ["open", 1], ["advance", 50],
  ["recv", 1, joinedMsg({ room: guestRoom({ rev: 6, epoch: 1, phase: "playing", positionMs: 0, atMs: 700 }), media: movie() })], ["advance", 100], ["pongLast", 1, 0], ["advance", 2000]]));
addp("leaveReleasesNudgedAdapter", { resolver: R([full]) }, gj([...follow, playRoom(3, 0, 700), ["advance", 2000], ["adapterSet", "a1", { positionMs: 1100 }], ["advance", 800], ["cmd", "leave"], ["advance", 800]]));
addp("closeWaitsForSlowAdapter", { resolver: R([full]) }, gj([["advance", 300], ["attach", "slow", "f1"], playRoom(3, 0, 700), ["advance", 1200]]));


// ---- run ----
function summary(s) {
  return {
    connection: s.connection, peerId: s.peerId, endReason: s.endReason, rev: s.room?.rev ?? null, epoch: s.room?.epoch ?? null, phase: s.room?.phase ?? null,
    host: s.isHost, ctl: s.canControl, match: s.match ? { state: s.match.state, deltaMs: s.match.deltaMs ?? null } : null, player: s.player, offsetMs: s.offsetMs,
    media: s.media ? s.media.title : null, choice: s.choice ? { id: s.choice.id, ref: s.choice.ref ?? null, d: s.choice.durationMs ?? null } : null, n: s.room?.participants.length ?? null,
    cands: s.candidates.map((e) => ({ t: e.candidate.id, d: e.deltaMs })), mis: s.mismatch ? { t: s.mismatch.candidate.id, d: s.mismatch.deltaMs } : null,
  };
}
function eventSummary(e) {
  switch (e.type) {
    case "participantJoined": case "participantLeft": return { type: e.type, peerId: e.participant.peerId };
    case "action": return { type: e.type, kind: e.kind, by: e.byPeerId, byMe: e.byMe, rev: e.room.rev };
    case "error": return { type: e.type, code: e.error.code, re: e.error.re ?? null };
    case "ended": return { type: e.type, reason: e.reason, error: e.error?.code ?? null };
    case "resolveFailed": return { type: e.type, name: e.error?.name ?? "Error" };
    default: return { type: e.type };
  }
}
const flush = () => new Promise((r) => setImmediate(r));

async function run(scn) {
  mock.timers.enable({ apis: ["setTimeout"], now: 0 });
  const log = []; let now = 0; const sockets = [];
  const http = [...(scn.opts.http ?? [])];
  const relays = scn.opts.relays === "public" ? Relays.public({ httpGet: async (url) => { log.push(["http", now, url]); return http.length ? http.shift() : ""; } }) : Relays.at(scn.opts.base);
  const timer = (ms, f) => setTimeout(f, ms);
  const probeOf = (c) => (signal) => new Promise((res, rej) => {
    log.push(["probeStart", now, c.tag]);
    const t = timer(c.probe.delayMs, () => (c.probe.error ? rej(new Error("probe")) : res(c.probe.value)));
    signal.addEventListener("abort", () => { clearTimeout(t); log.push(["probeAbort", now, c.tag]); }, { once: true });
  });
  const candOf = (c) => ({ id: c.tag, ref: c.tag, ...(c.durationMs !== undefined ? { durationMs: c.durationMs } : {}), ...(c.sizeBytes !== undefined ? { sizeBytes: c.sizeBytes } : {}), ...(c.oshash ? { oshash: c.oshash } : {}), ...(c.name ? { name: c.name } : {}), ...(c.probe ? { probe: probeOf(c) } : {}) });
  const spec = scn.opts.resolver;
  const resolver = spec ? {
    resolve: (media, signal) => new Promise((res, rej) => {
      log.push(["resolveStart", now, media.title]);
      if (spec.never) { signal.addEventListener("abort", () => log.push(["resolveAbort", now]), { once: true }); return; }
      const t = timer(spec.delayMs, () => (spec.error ? rej(new Error("resolver")) : res(spec.candidates.map(candOf))));
      signal.addEventListener("abort", () => { clearTimeout(t); log.push(["resolveAbort", now]); }, { once: true });
    }),
  } : undefined;
  const adapters = {};
  const adapterOf = (name) => {
    const sp = A[name]; let base = 0, t0 = 0, paused = true, rate = 1, buffering = false, firstFrame = true;
    const pos = () => (paused ? base : base + (now - t0) * rate);
    const done = (f) => new Promise((res, rej) => { const run = () => { try { res(f()); } catch (e) { rej(e); } }; if (sp.cmdDelayMs) timer(sp.cmdDelayMs, run); else run(); });
    const ad = {
      get positionMs() { return pos(); }, get paused() { return paused; }, get buffering() { return buffering; }, get firstFrameShown() { return firstFrame; },
      get durationMs() { return sp.durationMs; }, seekAccuracyMs: sp.seekAccuracyMs,
      play() { log.push(["acmd", now, name, "play"]); if (sp.failPlay) return done(() => { throw new Error("blocked"); }); base = pos(); t0 = now; paused = false; return done(() => {}); },
      pause() { log.push(["acmd", now, name, "pause"]); base = pos(); paused = true; return done(() => {}); },
      seek(p) { log.push(["acmd", now, name, "seek", p]); base = p; t0 = now; return done(() => {}); },
      set(o) { if (o.positionMs !== undefined) { base = o.positionMs; t0 = now; } if (o.buffering !== undefined) buffering = o.buffering; if (o.firstFrame !== undefined) firstFrame = o.firstFrame; },
    };
    if (sp.rate) ad.setRate = (r) => { log.push(["acmd", now, name, "setRate", r]); base = pos(); t0 = now; rate = r; return done(() => {}); };
    return ad;
  };
  const party = new WatchParty({
    relays, resolver, client: "Test/1.0", name: "Ann", random: () => 0.5, nowMs: () => now,
    connect: (url) => {
      const i = sockets.length;
      const ws = { i, url, readyState: 0, send(m) { log.push(["sent", now, i, JSON.parse(m)]); }, close(code) { log.push(["wsclose", now, i, code]); ws.readyState = 3; } };
      sockets.push(ws); log.push(["connect", now, i, url]); return ws;
    },
  });
  party.on("state", (s) => log.push(["state", now, summary(s)]));
  party.on("event", (e) => log.push(["event", now, eventSummary(e)]));
  const settled = (what) => (p) => p.then((v) => log.push(["settled", now, what, "ok", typeof v === "string" ? v : null]), (e) => log.push(["settled", now, what, e.code ?? "Error", null]));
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
    } else if (op === "attach") { adapters[a[0]] ??= adapterOf(a[0]); party.attachPlayer(adapters[a[0]], a[1]);
    } else if (op === "detach") { settled("detach#" + n++)(a[0] === null ? party.detachPlayer() : party.detachPlayer(adapters[a[0]]));
    } else if (op === "adapterSet") { adapters[a[0]].set(a[1]);
    } else if (op === "playerChanged") { party.playerChanged();
    } else if (op === "choose") { settled("choose#" + n++)(party.choose(candOf(a[0])).then((v) => String(v)));
    } else if (op === "advance") { for (let t = 0; t < a[0]; t += 50) { now += 50; mock.timers.tick(50); await flush(); } }
    else if (op === "cmd") {
      const [name, ...args] = a; let r = null; let error = null;
      try { r = party[name](...args) ?? null; } catch (e) { error = e.code ?? "Error"; }
      log.push(["cmd", now, name, error === null ? { ok: r } : { error }]);
    }
    await flush(); await flush();
  }
  log.push(["final", now, summary(party.state)]);
  party.close().then(() => log.push(["closed", now]));
  await flush();
  for (let t = 0; t < 1000; t += 50) { now += 50; mock.timers.tick(50); await flush(); }
  mock.timers.reset();
  return log;
}

const out = [];
for (const scn of scenarios) out.push({ name: scn.name, opts: scn.opts, steps: scn.steps, log: await run(scn) });
writeFileSync("plex-client/android/app/src/test/resources/owp/party.json", JSON.stringify(out));
console.log(out.map((s) => `${s.name}: ${s.log.length}`).join("\n"));
