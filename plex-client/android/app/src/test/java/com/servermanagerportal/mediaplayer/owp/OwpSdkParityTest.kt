package com.servermanagerportal.mediaplayer.owp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Replays what the TypeScript SDK answered (scripts/owp-fixtures.mjs writes `owp/fixtures.json`) through the Kotlin port. */
class OwpSdkParityTest {
    private val fx: JSONObject = JSONObject(javaClass.getResourceAsStream("/owp/fixtures.json")!!.readBytes().toString(Charsets.UTF_8))

    private fun cases(name: String): List<JSONObject> = fx.getJSONArray(name).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun canon(v: Any?) = OwpJson.stringify(v, true)
    private fun nullable(o: JSONObject, k: String): Any? = if (!o.has(k) || o.isNull(k)) null else o.get(k)
    private fun list(a: JSONArray) = (0 until a.length()).map { a.get(it) }

    @Test fun roomMessages() {
        var valid = 0
        for (c in cases("rooms")) {
            val got = OwpMessages.parseRoomMessage(c.getJSONObject("input"))
            val expected = nullable(c, "out")
            if (expected == null) { assertEquals(c.toString(), null, got); continue }
            valid++
            val e = expected as JSONObject
            assertEquals(c.toString(), canon(e.getJSONObject("room")), canon(got!!.room.toJson()))
            val ea = nullable(e, "action") as JSONObject?
            assertEquals(c.toString(), ea?.getString("kind"), got.action?.kind)
            assertEquals(c.toString(), if (ea == null || ea.isNull("by")) null else ea.getString("by"), got.action?.by)
        }
        assertTrue(valid >= 8)
    }

    @Test fun joined() {
        for (c in cases("joined")) {
            val got = OwpMessages.parseJoined(c.getJSONObject("input"))
            val expected = nullable(c, "out") as JSONObject?
            if (expected == null) { assertEquals(c.toString(), null, got); continue }
            assertEquals(expected.getString("code"), got!!.code)
            assertEquals(expected.getString("peerId"), got.peerId)
            assertEquals(expected.getString("token"), got.token)
            assertEquals(canon(expected.getJSONObject("room")), canon(got.room.toJson()))
            assertEquals(canon(nullable(expected, "media")), canon(got.media))
        }
    }

    @Test fun relayErrors() {
        for (c in cases("errors")) {
            val got = OwpMessages.parseRelayError(c.getJSONObject("input"))
            val e = nullable(c, "out") as JSONObject?
            if (e == null) { assertEquals(c.toString(), null, got); continue }
            assertEquals(e.getString("code"), got!!.first); assertEquals(e.getString("message"), got.second); assertEquals(nullable(e, "re"), got.third)
        }
    }

    @Test fun media() {
        var ok = 0
        for (c in cases("media")) {
            val input = c.get("input")
            assertEquals(c.toString(), nullable(c, "check"), OwpMedia.check(input))
            val got = OwpMedia.received(input)
            val expected = nullable(c, "received")
            assertEquals(c.toString(), canon(expected), canon(got))
            if (got != null) ok++
        }
        assertTrue(ok >= 6)
    }

    @Test fun sameTitle() {
        var yes = 0
        for (c in cases("titles")) {
            val got = OwpMatching.sameTitle(c.getJSONObject("a"), c.getJSONObject("b"))
            assertEquals(c.toString(), c.getBoolean("out"), got)
            if (got) yes++
        }
        assertTrue(yes > 3)
    }

    private fun candidate(o: JSONObject): Candidate = Candidate(
        durationMs = (nullable(o, "durationMs") as? Number)?.toDouble(), sizeBytes = (nullable(o, "sizeBytes") as? Number)?.toDouble(),
        oshash = nullable(o, "oshash") as? String, name = nullable(o, "name") as? String, hasProbe = nullable(o, "probe") != null, tag = o.getInt("tag"),
    )

    @Test fun ranking() {
        for (c in cases("ranks")) {
            val cands = cases2(c.getJSONArray("candidates")).map { candidate(it) }
            val got = OwpMatching.rank(c.getJSONObject("media"), cands).map { it.tag }
            assertEquals(c.toString(), list(c.getJSONArray("out")), got)
        }
    }

    private fun cases2(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }

    @Test fun walking() {
        for (c in cases("walks")) {
            val ranked = cases2(c.getJSONArray("ranked")).map { candidate(it) }
            val outcomes = c.getJSONObject("outcomes")
            val learned = ArrayList<List<Any?>>()
            val w = OwpMatching.walk(c.getJSONObject("media"), ranked, { cand, _ ->
                val o = outcomes.get(cand.tag.toString())
                if (o is String) OwpMatching.Probe.Missed
                else (o as JSONObject).let { OwpMatching.Probe.Took((nullable(it, "durationMs") as? Number)?.toDouble(), it.getLong("tookMs")) }
            }, { i, d -> learned.add(listOf(i.toLong(), d)) })
            val e = c.getJSONObject("out")
            assertEquals(c.toString(), list(e.getJSONArray("probed")), w.probed.map { it.tag })
            assertEquals(c.toString(), e.getString("result"), w.result)
            assertEquals(c.toString(), nullable(e, "choice"), w.choice?.tag)
            assertEquals(c.toString(), (nullable(e, "deltaMs") as? Number)?.toLong(), w.deltaMs)
            assertEquals(c.toString(), list(e.getJSONArray("learned")).map { (it as JSONArray).let { p -> listOf(p.getLong(0), p.getLong(1)) } }, learned)
        }
    }

    @Test fun reconcileMatchesTheSdk() {
        var withActions = 0; var held = 0
        for (c in cases("recs")) {
            val i = c.getJSONObject("input")
            val r = i.getJSONObject("room"); val p = i.getJSONObject("player")
            val input = OwpReconcile.Input(
                RoomState(r.getString("phase"), r.getLong("positionMs"), r.getLong("atMs"), r.getDouble("rate")),
                i.getDouble("durationMs"), i.getDouble("serverNowMs"), i.getDouble("offsetMs"),
                OwpReconcile.Player(p.getDouble("positionMs"), p.getBoolean("paused"), p.getBoolean("buffering"), (nullable(p, "durationMs") as? Number)?.toDouble(),
                    p.getBoolean("canSetRate"), p.getDouble("rate"), p.getDouble("seekAccuracyMs")),
                i.getBoolean("nudging"), (nullable(i, "sinceSeekMs") as? Number)?.toDouble())
            val got = OwpReconcile.step(input)
            val e = c.getJSONObject("out")
            val ea = e.getJSONArray("actions")
            assertEquals(c.toString(), ea.length(), got.actions.size)
            for (k in 0 until ea.length()) {
                val a = ea.getJSONObject(k)
                assertEquals(c.toString(), a.getString("do"), got.actions[k].kind)
                if (a.has("rate")) assertEquals(c.toString(), a.getDouble("rate"), got.actions[k].rate!!, 1e-9)
                if (a.has("positionMs")) assertEquals(c.toString(), a.getDouble("positionMs"), got.actions[k].positionMs!!, 1e-6)
            }
            assertEquals(c.toString(), e.getBoolean("nudging"), got.nudging)
            assertEquals(c.toString(), (nullable(e, "playInMs") as? Number)?.toDouble(), got.playInMs)
            if (ea.length() > 0) withActions++
            if (got.playInMs != null) held++
        }
        assertTrue(withActions > 100)
        assertTrue(held > 5)
    }

    private fun relaysJson(l: List<RelayInfo>?): Any? = l?.let { JSONArray().apply { it.forEach { r -> put(r.toJson()) } } }

    @Test fun relayLists() {
        var valid = 0
        for (c in cases("lists")) {
            val got = OwpRelayList.parse(c.get("input"))
            val e = nullable(c, "out")
            if (e == null) { assertEquals(c.toString(), null, got); continue }
            valid++
            assertEquals(c.toString(), canon(e), canon(relaysJson(got)))
        }
        assertTrue(valid >= 5)
        assertEquals(canon(cases("lists")[0].get("out")), canon(relaysJson(OwpRelayList.parse(OwpJson.parse(OwpRelayList.PUBLIC_JSON)))))
    }

    @Test fun relayUrls() {
        for (c in cases("urls")) assertEquals(c.toString(), c.getBoolean("out"), OwpRelayList.validUrl(c.getString("url"), c.getBoolean("allowWs")))
    }

    @Test fun relayRouting() {
        val pub = OwpRelays.public(httpGet = { "" })
        for (c in cases("routes")) assertEquals(c.toString(), nullable(c, "out"), pub.relayFor(c.getString("code"))?.id)
    }

    @Test fun selfHostedRelay() {
        for (c in cases("ats")) {
            val e = nullable(c, "out")
            if (e == null) {
                val err = try { OwpRelays.at(c.getString("base")); null } catch (x: PartyException) { x.code }
                assertEquals(c.toString(), c.getString("error"), err)
            } else {
                val r = OwpRelays.at(c.getString("base"))
                assertEquals(c.toString(), canon(e), canon(relaysJson(r.list)))
                assertEquals(c.toString(), nullable(c, "route"), r.relayFor("K7MQ2X")?.id)
            }
        }
    }
}
