package com.servermanagerportal.mediaplayer

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.ItemChips
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlayerMemory
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The Play press's two questions (resume or start over, which version) asked from Kotlin with no page: the web's
 * `PlayerResumeDialog` / `PlayerVersionDialog` payloads, drawn by the same native views the page used (TV: `NativeDialogView`
 * through `showDialogJson`; phone: the `resume` / `versions` bottom sheets). Used by both navigators and by `PlexClient.playEntry`.
 * The answer arrives as the plugin's own event ([offerTv] / [offerPhone], called before any navigator sees it).
 */
object PlayPrompts {
    @Volatile private var latch: CountDownLatch? = null
    @Volatile private var answer = ""
    @Volatile private var kind = ""
    @Volatile private var shownAt = 0L

    private fun isTv(context: Context): Boolean =
        (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

    /** TV: a `dialogPick` while a prompt is open. True when the prompt took it. */
    @JvmStatic
    fun offerTv(event: String, key: String): Boolean {
        val l = latch ?: return false
        if (event != "dialogPick" || kind != "tv") return false
        // The key-up of the Select press that started the prompt must not answer it.
        if (System.currentTimeMillis() - shownAt < 700) { android.util.Log.i("PlayPrompts", "ignored early pick '$key'"); return true }
        android.util.Log.i("PlayPrompts", "answered '$key'")
        answer = key
        NativeHomePlugin.instance?.showDialogJson(null)
        l.countDown()
        return true
    }

    /** Phone: a sheet id while a prompt is open. */
    @JvmStatic
    fun offerPhone(id: String): Boolean {
        val l = latch ?: return false
        if (kind != "phone") return false
        android.util.Log.i("PlayPrompts", "answered '$id'")
        answer = id
        l.countDown()
        return true
    }

    private fun strings(context: Context) = Strings.forLocale(context, CapacitorPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")

    private fun abs(url: String) = if (Regex("^https?://").containsMatchIn(url)) url else ""

    /** Blocking (off the UI thread): shows the prompt, waits for the press. "" = closed without a pick. */
    private fun ask(context: Context, tvPayload: JSONObject, phoneSpec: JSONObject): String {
        val l = CountDownLatch(1)
        answer = ""
        val tv = isTv(context)
        kind = if (tv) "tv" else "phone"
        shownAt = System.currentTimeMillis()
        android.util.Log.i("PlayPrompts", "asking (${kind})")
        latch = l
        if (tv) NativeHomePlugin.instance?.showDialogJson(tvPayload.toString())
        else {
            val p = NativePhoneDetailsPlugin.instance
            if (p == null || !p.sheetShown(phoneSpec.toString())) { latch = null; return "" }
        }
        l.await(180, TimeUnit.SECONDS)
        latch = null
        if (tv) NativeHomePlugin.instance?.showDialogJson(null)
        return answer
    }

    private fun episodeLine(item: JSONObject): Pair<String, String> {
        val season = Js.number(item.opt("parentIndex")); val ep = Js.number(item.opt("index"))
        val code = if (!season.isNaN() && season > 0 && !ep.isNaN() && ep > 0) "S${season.toInt()} · E${ep.toInt()}" else ""
        return Pair(code, "")
    }

    /** `PlayerResumeDialog`: art, logo, title, episode lines, meta, summary, the progress bar and the three buttons. */
    private fun resumePayload(context: Context, item: JSONObject, offsetMs: Long, durationMs: Long): Pair<JSONObject, JSONObject> {
        val t = strings(context)
        val episode = item.optString("type") == "episode"
        val code = episodeLine(item).first
        val heading = (if (episode) Js.str(item.opt("showTitle")).ifEmpty { Js.str(item.opt("grandparentTitle")) }.ifEmpty { Js.str(item.opt("title")) } else Js.str(item.opt("title")))
        val episodeName = if (episode) Js.str(item.opt("episodeTitle")).ifEmpty { Js.str(item.opt("title")) }.trim() else ""
        val episodeTitleLine = if (episodeName.isNotEmpty() && episodeName != heading) episodeName else ""
        val seasonTitle = Js.str(item.opt("seasonTitle"))
        val episodeLine = if (episode) listOf(if (seasonTitle.isNotEmpty() && code.isEmpty()) seasonTitle else "", code).filter { it.isNotEmpty() }.joinToString(" · ") else ""
        val still = if (episode) Js.str(item.opt("episodeThumb")).ifEmpty { Js.str(item.opt("thumb")) } else ""
        val artSrc = still.ifEmpty { Js.str(item.opt("art")) }.ifEmpty { Js.str(item.opt("heroArt")) }.ifEmpty { Js.str(item.opt("thumb")) }
        val art = abs(PlayerLauncher.resize(artSrc, 960, 540, 80))
        val logo = abs(Js.str(item.opt("logo")))
        val timeLeft = if (durationMs > offsetMs) durationMs - offsetMs else 0L
        val pct = if (durationMs > 0 && offsetMs > 0) Math.min(100.0, Math.max(2.0, offsetMs.toDouble() / durationMs * 100)) else 0.0
        val airedRaw = Js.str(item.opt("originallyAvailableAt"))
        val aired = try {
            if (airedRaw.isEmpty()) "" else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault())
                .format(java.time.LocalDate.parse(airedRaw.take(10)))
        } catch (_: Exception) { "" }
        val airedLabel = aired.ifEmpty { Js.str(item.opt("year")).takeIf { it != "0" }.orEmpty() }
        val rating = Js.number(item.opt("audienceRating"))
        val meta = listOf(airedLabel, Js.str(item.opt("contentRating")).replace(Regex("^[a-z]{2}/", RegexOption.IGNORE_CASE), ""),
            if (!rating.isNaN() && rating > 0) "★ " + String.format(Locale.US, "%.1f", rating) else "", ItemChips.duration(durationMs)).filter { it.isNotEmpty() }
        val endsAt = if (timeLeft > 0) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.getDefault()).format(Instant.ofEpochMilli(System.currentTimeMillis() + timeLeft).atZone(ZoneId.systemDefault())) else ""
        val left = t.t("mediaPlayerPage.resumeFrom", mapOf("time" to PlayerLauncher.clock(offsetMs)))
        val right = if (timeLeft > 0) "${ItemChips.duration(timeLeft)} ${t.t("mediaPlayerPage.remaining")}" + (if (endsAt.isNotEmpty()) " · Ends $endsAt" else "") else ""
        val summary = Js.str(item.opt("summary")).trim()
        val tv = JSONObject().put("eyebrow", t.t("mediaPlayerPage.resumeTitle")).put("art", art).put("logo", logo).put("title", heading)
            .put("subtitle", listOf(episodeLine, episodeTitleLine).filter { it.isNotEmpty() }.joinToString(" · ")).put("meta", meta.joinToString(" · ")).put("summary", summary)
            .put("progress", JSONObject().put("pct", if (durationMs > 0) pct else 0.0).put("l", left).put("r", right))
            .put("row", true).put("focus", "resume")
            .put("buttons", JSONArray()
                .put(JSONObject().put("k", "resume").put("l", t.t("mediaPlayerPage.resume")).put("p", true))
                .put(JSONObject().put("k", "start").put("l", t.t("mediaPlayerPage.startOver")))
                .put(JSONObject().put("k", "back").put("l", t.t("common.close"))))
        val phone = JSONObject().put("kind", "resume").put("eyebrow", tv.optString("eyebrow")).put("art", art).put("logo", logo).put("title", heading)
            .put("subtitle", tv.optString("subtitle")).put("meta", tv.optString("meta")).put("summary", summary)
            .put("pct", if (durationMs > 0) pct else 0.0).put("left", left).put("right", right)
            .put("resumeLabel", t.t("mediaPlayerPage.resume")).put("startLabel", t.t("mediaPlayerPage.startOver"))
        return Pair(tv, phone)
    }

    private fun hdrLabel(item: JSONObject, mediaIndex: Int): String = ItemChips.hdrBadge(item.optJSONArray("mediaInfo"), mediaIndex).orEmpty()

    /** `PlayerVersionDialog`: one row per file, "resolution / codec · HDR · audio · container / bitrate". */
    private fun versionPayload(context: Context, item: JSONObject, versions: JSONArray, current: Int?): Pair<JSONObject, JSONObject> {
        val t = strings(context)
        val episode = item.optString("type") == "episode"
        val still = if (episode) Js.str(item.opt("episodeThumb")).ifEmpty { Js.str(item.opt("thumb")) } else ""
        val artSrc = still.ifEmpty { Js.str(item.opt("art")) }.ifEmpty { Js.str(item.opt("heroArt")) }.ifEmpty { Js.str(item.opt("thumb")) }
        val art = abs(PlayerLauncher.resize(artSrc, 960, 540, 80))
        val logo = abs(Js.str(item.opt("logo")))
        val heading = if (episode) Js.str(item.opt("showTitle")).ifEmpty { Js.str(item.opt("grandparentTitle")) }.ifEmpty { Js.str(item.opt("title")) } else Js.str(item.opt("title"))
        val info = item.optJSONArray("mediaInfo")
        fun mbps(b: Double) = if (b.isNaN() || b <= 0) "" else String.format(Locale.US, "%.1f Mbps", if (b >= 100000) b / 1e6 else b / 1000)
        val buttons = JSONArray(); val rows = JSONArray()
        for (i in 0 until versions.length()) {
            val row = versions.optJSONObject(i) ?: continue
            val idx = if (row.has("mediaIndex")) row.optInt("mediaIndex", i) else i
            val media = info?.optJSONObject(idx)
            val res = Js.str(row.opt("resolution")).ifEmpty { Js.str(media?.opt("videoResolution")) }.ifEmpty { Js.str(row.opt("label")) }
            fun up(v: Any?) = Js.str(v).trim().uppercase()
            val detail = listOf(up(row.opt("videoCodec")).ifEmpty { up(media?.opt("videoCodec")) }, hdrLabel(item, idx),
                up(row.opt("audioCodec")).ifEmpty { up(media?.opt("audioCodec")) }, up(row.opt("container")).ifEmpty { up(media?.opt("container")) }).filter { it.isNotEmpty() }.joinToString(" · ")
            val bitrate = mbps(Js.number(row.opt("bitrate")).let { if (it.isNaN() || it <= 0) Js.number(media?.opt("bitrate")) else it })
            val isCur = current == idx
            buttons.put(JSONObject().put("k", "v$i").put("l", res).put("d", detail.ifEmpty { Js.str(row.opt("label")) })
                .put("r", listOf(bitrate, if (isCur) t.t("mediaPlayerPage.currentVersion") else "").filter { it.isNotEmpty() }.joinToString(" · ")))
            rows.put(JSONObject().put("id", idx.toString()).put("res", res).put("detail", detail.ifEmpty { Js.str(row.opt("label")) }).put("rate", bitrate).put("current", isCur).put("currentLabel", t.t("mediaPlayerPage.currentVersion")))
        }
        buttons.put(JSONObject().put("k", "back").put("l", t.t("common.close")))
        val tv = JSONObject().put("eyebrow", t.t("mediaPlayerPage.selectVersion")).put("art", art).put("logo", logo).put("title", heading).put("focus", "v0").put("buttons", buttons)
        val phone = JSONObject().put("kind", "versions").put("eyebrow", tv.optString("eyebrow")).put("art", art).put("logo", logo).put("title", heading)
            .put("closeLabel", t.t("common.close")).put("rows", rows)
        return Pair(tv, phone)
    }

    /** The chooser `PlayerLauncher.intent` asks. A version pick is remembered the way the page's `writeVersionChoice` did. */
    @JvmStatic
    fun chooser(context: Context): PlayerLauncher.Chooser = object : PlayerLauncher.Chooser {
        override fun resume(title: String, offsetMs: Long, durationMs: Long): Int = 0
        override fun version(title: String, labels: List<String>): Int = -1

        override fun resumeItem(item: JSONObject?, offsetMs: Long, durationMs: Long): Int {
            val (tv, phone) = resumePayload(context, item ?: JSONObject(), offsetMs, durationMs)
            return when (ask(context, tv, phone)) {
                "resume", "sheet:resume:resume" -> 0
                "start", "sheet:resume:start" -> 1
                else -> -1
            }
        }

        override fun versionItem(item: JSONObject?, versions: JSONArray, current: Int?): Int {
            val it0 = item ?: JSONObject()
            val (tv, phone) = versionPayload(context, it0, versions, current)
            val got = ask(context, tv, phone)
            val picked = Regex("^v(\\d+)$").find(got)?.groupValues?.get(1)?.toIntOrNull() ?: Regex("^sheet:version:(\\d+)$").find(got)?.groupValues?.get(1)?.toIntOrNull() ?: -1
            val index = if (picked in 0 until versions.length()) versions.optJSONObject(picked)?.let { if (it.has("mediaIndex")) it.optInt("mediaIndex", picked) else picked } ?: picked else -1
            if (index >= 0) PlayerMemory(CapacitorPrefs(context), NativeUserData.dataPrefix())
                .writeVersionChoice(Js.str(it0.opt("ratingKey")), Js.str(it0.opt("type")), Js.str(it0.opt("grandparentRatingKey")), index)
            return index
        }
    }
}
