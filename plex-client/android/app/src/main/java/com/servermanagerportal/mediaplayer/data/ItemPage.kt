package com.servermanagerportal.mediaplayer.data

import com.servermanagerportal.mediaplayer.NativeTheme
import org.json.JSONArray
import org.json.JSONObject

/**
 * The TV movie page for the shared native page container (stage 1 of the Title page): backdrop, logo or title, meta line,
 * rating pills, synopsis, the action buttons, the technical pills and the cast / related rails. The page's own derivations
 * (chips, ratings, summary, buttons read from its action row, rails) come in as `extras`; the layout is worked out here.
 *
 * extras: {accent, backdrop, logo, title, premiere, tagline, chips:[{l,a}], pills:[{k,s}], summary,
 *          tabs:[{key,label,active}], heading, episodes:[{key,img,label,watched}], keep (refresh without scrolling back),
 *          actions:[{key,label,primary}], tech:[label], rails:[{title,kind:"cast"|"poster",cards:[{key,img,title,sub,watched}]}], focusKey}
 * Keys: `act~<action key>`, `cast~<id>`, `rel~<ratingKey>`, `tab~<key>`, `ep~<ratingKey>` (focus on an episode is reported).
 */
class ItemPage {
    private val muted = "#B3FFFFFF"
    private val soft = "#8CFFFFFF"

    private fun rgba(rgb: String): String {
        val q = rgb.trim().split(Regex("[ ,]+")).mapNotNull { it.toIntOrNull() }
        val (r, g, b) = if (q.size >= 3) Triple(q[0], q[1], q[2]) else NativeTheme.rgbOf(NativeTheme.gold)
        return String.format("#FF%02X%02X%02X", r, g, b)
    }

    private fun text(t: String, size: Double, weight: Int, color: String, line: Double, top: Double = 0.0, maxLines: Int = 0, align: String = "", spacing: Double = 0.0, italic: Boolean = false, shadow: Boolean = false, minLines: Int = 0, maxW: Double = 0.0) =
        JSONObject().put("type", "text").put("text", t).put("size", size).put("weight", weight).put("color", color).put("line", line).put("top", top)
            .apply {
                if (italic) put("italic", true); if (shadow) put("shadow", true); if (minLines > 0) put("minLines", minLines); if (maxW > 0) put("maxW", maxW); if (maxLines > 0) put("maxLines", maxLines); if (align.isNotEmpty()) put("align", align); if (spacing != 0.0) put("spacing", spacing) }

    private fun arr(vararg o: JSONObject) = JSONArray().also { a -> o.forEach { a.put(it) } }
    private fun list(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    /** A web row measured in the page: {h, kids:[{t:"mrect"|"mtext"|"mpng", ...}]} drawn as is. */
    private fun mirror(o: JSONObject, top: Double) = JSONObject().put("type", "mirror").put("h", o.optDouble("h", 0.0)).put("top", top).put("children", o.optJSONArray("kids") ?: JSONArray())

    private fun heading(label: String, accent: String, top: Double, more: Boolean = false) =
        JSONObject().put("type", "row").put("widths", JSONArray().put(10.34).put(0.0).put(22.0)).put("gap", 6.3).put("vcenter", true).put("top", top).put("children", arr(
            JSONObject().put("type", "icon").put("url", "play").put("iw", 10.34).put("ih", 10.34).put("color", accent),
            text(label, 13.05, 800, "#FFFFFFFF", 15.66),
            JSONObject().put("type", "arrows").put("h", 10.0).put("on", more)))

    /** A thin rule across the page, as the web draws between its sections. */
    private fun rule(top: Double) = JSONObject().put("type", "box").put("minH", 0.5).put("pad", 0.0).put("radius", 0.0).put("fill", "#40000000").put("top", top)

    // the web page's fixed geometry for a movie / show (CSS px = units): the synopsis box is 342 wide and the button row sits at
    // 319.29 with a three-line synopsis, 1.41 less for each further line (NativePageView shifts the anchors by that)
    private val WEB_SYN_W = 342.0
    private val MOVIE_ROW_TOP = 319.29
    private val MOVIE_SYN_BOTTOM = 305.8
    private val SHOW_LIFT = 45.0
    /** The action buttons (Watch, trailer, mark watched ...) are drawn 10 % larger than the web's. */
    private val BTN = 1.1
    private val RAW_H = 28.34
    private val ACTION_H = RAW_H * BTN
    /** the accent Play / Resume pill: icon and text with the web's 11.34 padding, so its width follows the label */
    private fun isPlay(a: JSONObject) = a.optBoolean("primary", false) && a.optJSONObject("icon")?.optString("v").orEmpty().isNotEmpty() && a.optJSONObject("label")?.optString("t").orEmpty().isNotEmpty()
    /** an icon-only glass button (the web measured it as a 28.34 square with a Lucide glyph) */
    /** Settings > Title page > Button names: a glass button with a name draws as a pill, icon then name */
    private fun named(a: JSONObject, names: Boolean) = names && !a.optBoolean("primary", false) && a.optJSONObject("icon")?.optString("v").orEmpty().isNotEmpty() && a.optJSONObject("label")?.optString("t").orEmpty().isNotEmpty()
    private fun isGlass(a: JSONObject) = !a.optBoolean("primary", false) && a.optJSONObject("icon")?.optString("v").orEmpty().isNotEmpty() && Math.abs(a.optDouble("w", 0.0) - RAW_H) < 1.0
    private val HUB_HEAD_TOP = 369.22
    private val HUB_CARD_TOP = 384.46
    private val HUB_CARD_LEFT = 56.25

    private val REVIEW_W = 250.0

    /** One review of the Ratings & Reviews shelf: the reviewer's round picture, name and age, the score in a pill tinted by how good it is, then the start of what they wrote. */
    private fun reviewCard(c: JSONObject): JSONObject {
        val tone = c.optString("tone", "#F5A524").removePrefix("#")
        val hearts = c.optInt("hearts")
        val age = c.optString("when") + if (hearts > 0) "  ♥ $hearts" else ""
        val who = JSONObject().put("type", "stack").put("gap", 0).put("children", arr(
            text(c.optString("name"), 9.4, 600, "#FFFFFFFF", 12.0, maxLines = 1),
            text(age, 7.8, 500, muted, 10.0, top = 0.5, maxLines = 1)))
        val pill = JSONObject().put("type", "box").put("pad", 3.0).put("hpad", 5.0).put("radius", 7.0).put("fill", "#4D$tone")
            .put("children", arr(text("★ " + c.optString("score"), 8.6, 700, "#FF$tone", 11.0, maxLines = 1, align = "center")))
        val head = JSONObject().put("type", "row").put("widths", JSONArray().put(20.0).put(0.0).put(36.0)).put("gap", 6.0).put("vcenter", true).put("children", arr(
            JSONObject().put("type", "image").put("url", c.optString("img")).put("iw", 20.0).put("ih", 20.0).put("radius", 0.0).put("circle", true).put("align", "center"),
            who, pill))
        return JSONObject().put("type", "box").put("key", "rev~" + c.optString("key")).put("radius", 6.0).put("homeRadius", true).put("pad", 8.0).put("minH", 100.0).put("fill", "#66000000")
            .put("children", arr(head, text(c.optString("text"), 9.4, 400, "#E6FFFFFF", 12.6, top = 8.0, maxLines = 4)))
    }

    /** One discussion of the Discussions shelf: who started it and when, its title, the start of what they wrote, and its comment and heart counts. */
    private fun discussionCard(c: JSONObject): JSONObject {
        val comments = c.optInt("comments")
        val hearts = c.optInt("hearts")
        val foot = "\uD83D\uDCAC $comments" + if (hearts > 0) "   ♥ $hearts" else ""
        val who = JSONObject().put("type", "stack").put("gap", 0).put("children", arr(
            text(c.optString("name"), 9.4, 600, "#FFFFFFFF", 12.0, maxLines = 1),
            text(c.optString("when"), 7.8, 500, muted, 10.0, top = 0.5, maxLines = 1)))
        val head = JSONObject().put("type", "row").put("widths", JSONArray().put(20.0).put(0.0)).put("gap", 6.0).put("vcenter", true).put("children", arr(
            JSONObject().put("type", "image").put("url", c.optString("img")).put("iw", 20.0).put("ih", 20.0).put("radius", 0.0).put("circle", true).put("align", "center"), who))
        return JSONObject().put("type", "box").put("key", "rev~" + c.optString("key")).put("radius", 6.0).put("homeRadius", true).put("pad", 8.0).put("minH", 100.0).put("fill", "#66000000")
            .put("children", arr(head, text(c.optString("heading"), 10.4, 700, "#FFFFFFFF", 13.0, top = 7.0, maxLines = 2),
                text(c.optString("text"), 9.0, 400, "#CCFFFFFF", 12.0, top = 3.0, maxLines = 2), text(foot, 8.2, 600, muted, 10.5, top = 4.0, maxLines = 1)))
    }

    /** One action button (Watch, trailer, mark watched ...) as the title page draws it. */
    private fun actionBox(act: JSONObject, buttonNames: Boolean, rowH: Double): JSONObject {
        return buildBox(act, buttonNames, rowH).put("revealFocus", true)
    }

    private fun buildBox(act: JSONObject, buttonNames: Boolean, rowH: Double): JSONObject {
        val icon = act.optJSONObject("icon")
        val label = act.optJSONObject("label")
        val primary = act.optBoolean("primary", false)
        // a glass button is the web's fixed 28.34 circle with its glyph centred (its size is the web's class: 11.25 for start-over / trailer, else 9);
        // the Play pill's width and label depend on its text, so those stay as measured
        val vec = icon?.optString("v").orEmpty()
        val glass = isGlass(act) && !named(act, buttonNames)
        val box = JSONObject().put("type", "box").put("btn", true).put("strong", act.optString("key").startsWith("trailer-label")).put("key", "act~" + act.optString("key")).put("minH", if (glass) ACTION_H else act.optDouble("h", rowH / BTN) * BTN)
            .put("primary", primary).put("bw", if (glass) 0.5 else act.optDouble("bw", 0.5))
        if (icon != null && glass && icon.optString("n").isNotEmpty()) {
            // the server button: the owner's round picture fills the circle
            val s = 26.4 * BTN
            box.put("ico", icon.optString("n")).put("icoF", icon.optString("f")).put("vec", "").put("ix", (ACTION_H - s) / 2.0).put("iy", (ACTION_H - s) / 2.0).put("icw", s).put("ich", s)
        } else if (icon != null && glass) {
            val s = (if (vec == "rotate-ccw" || vec == "film") 11.25 else 9.0) * BTN
            box.put("vec", vec).put("ix", (ACTION_H - s) / 2.0).put("iy", (ACTION_H - s) / 2.0).put("icw", s).put("ich", s)
        } else if (icon != null && (isPlay(act) || named(act, buttonNames))) {
            box.put("vec", vec).put("vfrac", icon.optDouble("frac", 0.0)).put("ix", 11.34 * BTN).put("iy", (ACTION_H - 9.0 * BTN) / 2.0).put("icw", 9.0 * BTN).put("ich", 9.0 * BTN)
                .put("lbl", label!!.optString("t")).put("lx", (11.34 + 9.0 + 4.5) * BTN).put("lsize", 9.45 * BTN).put("lweight", 500).put("bw", 1.0).put("minH", ACTION_H).put("autoW", true).put("rpad", 11.34 * BTN)
        } else if (icon != null) box.put("ico", icon.optString("n")).put("icoF", icon.optString("f")).put("vec", icon.optString("v")).put("vfrac", icon.optDouble("frac", 0.0)).put("ix", icon.optDouble("x") * BTN).put("iy", icon.optDouble("y") * BTN)
            .put("icw", icon.optDouble("w") * BTN).put("ich", icon.optDouble("h") * BTN)
        if (label != null && !isPlay(act) && !named(act, buttonNames)) box.put("lbl", label.optString("t")).put("lx", label.optDouble("x") * BTN).put("lsize", label.optDouble("size", 8.0) * BTN).put("lweight", label.optInt("weight", 500))
        return box
    }

    /** The action row on its own (a review page shows the same buttons as its title): null when the title has none. */
    fun actionRow(extras: JSONObject, top: Double): JSONObject? {
        val actions = list(extras.optJSONArray("actions"))
        if (actions.isEmpty()) return null
        val buttonNames = extras.optBoolean("buttonNames", false)
        val widths = JSONArray().also { w -> actions.forEach { a -> w.put(if (isGlass(a) && !named(a, buttonNames)) ACTION_H else if (isPlay(a) || named(a, buttonNames)) -2.0 else a.optDouble("w", 40.0) * BTN) }; w.put(0.0) }
        val rowH = actions.maxOf { it.optDouble("h", 28.0) } * BTN
        return JSONObject().put("type", "row").put("widths", widths).put("gap", extras.optDouble("actionGap", 6.0)).put("vcenter", true).put("top", top).put("children", JSONArray().also { a ->
            actions.forEach { a.put(actionBox(it, buttonNames, rowH)) }
            a.put(JSONObject().put("type", "spacer").put("h", 1.0))
        })
    }

    /** The meta chips (age rating, year, runtime, genres) as the title page draws them. */
    fun chipsBlock(extras: JSONObject, top: Double): JSONObject? {
        val rows = list(extras.optJSONArray("chips")).filter { it.optString("l").isNotEmpty() }
        if (rows.isEmpty()) return null
        return JSONObject().put("type", "dchips").put("top", top).put("children", JSONArray().also { a ->
            rows.forEach { c -> a.put(JSONObject().put("type", "x").put("text", c.optString("l")).put("url", c.optString("i")).apply { if (c.optBoolean("a", false)) put("badge", "a") }) }
        })
    }

    /** The rating pills (IMDb, Rotten Tomatoes ...) as the title page draws them. */
    fun pillsBlock(extras: JSONObject, top: Double): JSONObject? {
        val rows = list(extras.optJSONArray("pills"))
        if (rows.isEmpty()) return null
        return JSONObject().put("type", "dpills").put("top", top).put("children", JSONArray().also { a ->
            rows.forEach { p -> a.put(JSONObject().put("type", "x").put("text", p.optString("s")).put("url", p.optString("k")).put("circle", p.optBoolean("f", true))) }
        })
    }

    fun page(extras: JSONObject): JSONObject {
        val accent = rgba(extras.optString("accent", NativeTheme.spaced(NativeTheme.accent)))
        val blocks = JSONArray()
        // hero: a gap so the identity sits low on the backdrop like the web page
        val tabs = list(extras.optJSONArray("tabs"))
        val glass = extras.optBoolean("glassTabs", true)
        val buttonNames = extras.optBoolean("buttonNames", false)
        // a show page keeps its description as narrow as the episode page's
        val isSeason = extras.optBoolean("season", false)
        val isShow = list(extras.optJSONArray("rails")).any { it.optBoolean("seasons") }
        // a movie / show page is laid out up from the web's button row: its top, and where the synopsis ends and how wide it runs
        // a show page lifts everything a little so its whole season poster (and caption) is on screen under the buttons
        val lift = if (isShow) SHOW_LIFT else 0.0
        // the episode / season page: the whole hero copy sits lower, filling the gap above the episode rail (the technical pills stay where they were)
        val dropText = if (tabs.isNotEmpty() && list(extras.optJSONArray("episodes")).isNotEmpty() && extras.optJSONObject("techSpec")?.optJSONArray("pills")?.length().let { (it ?: 0) > 0 }) 52.0 else 0.0
        val lay = if (tabs.isEmpty()) JSONObject().put("rowTop", MOVIE_ROW_TOP - lift).put("synBottom", MOVIE_SYN_BOTTOM - lift) else null
        if (tabs.isNotEmpty()) {
            // the web's season pills: a dark rounded track holding the tabs, the open one a lighter chip. Each tab hugs its label, and
            // the track is at most the web bar's max-width (52rem = 560 units) and scrolls: a show with 72 seasons keeps the same bar.
            // spacing from the web CSS (1rem = 9 units on the TV page): tabs 0 1.15rem padding, 0.15rem apart, inside the track's 0.28rem / 0.32rem padding
            val inner = JSONObject().put("type", "hscroll").put("clip", true).put("gap", 1.35).put("top", 0.0).put("endPad", 0.4).put("minH", 22.0).put("children", JSONArray().also { a ->
                tabs.forEach { t ->
                    val on = t.optBoolean("active", false)
                    // a pill like the library's tabs: white with dark text under the remote, a thin outline when it is the open one
                    a.put(JSONObject().put("type", "box").put("btn", true).put("tabPill", true).put("tabOn", on).put("key", "tab~" + t.optString("key")).put("minH", 22.0).put("autoW", true)
                        .put("lbl", t.optString("label")).put("lx", 10.2).put("rpad", 10.2).put("lsize", 9.4).put("lweight", 500).put("fill", if (on) "#40FFFFFF" else "#00000000"))
                }
            })
            // 17.5 units from the top (was 9.5): the bar sat too close to the screen edge
            blocks.put(JSONObject().put("type", "spacer").put("h", 17.5))
            blocks.put(JSONObject().put("type", "row").put("widths", JSONArray().put(-3.0).put(0.0)).put("gap", 0.0).put("vcenter", false).put("children", JSONArray()
                .put(JSONObject().put("type", "box").put("pad", 2.75).put("maxW", 560.0).put("radius", 14.0).put("lights", true).put("fill", if (glass) "#26FFFFFF" else "#A6000000").put("border", 0.5).put("borderColor", "#4DFFFFFF").put("children", arr(inner)))
                .put(JSONObject().put("type", "spacer").put("h", 1.0))))
        }
        // a movie page has room: its clear logo gets a bigger box (the gap above shrinks by the same amount, so nothing below moves)
        val bigLogo = extras.optString("logo").isNotEmpty() && tabs.isEmpty() && !isSeason
        val logoGrow = if (bigLogo) 20.0 else 0.0
        blocks.put(JSONObject().put("type", "spacer").put("h", if (isSeason) 8.0 else if (tabs.isNotEmpty() || lay != null) 10.0 else 142.0 - logoGrow).apply { if (tabs.isNotEmpty()) put("anchorTo", (if (isSeason) 257.5 else 242.5) + dropText) else if (lay != null) put("anchorTo", lay.optDouble("rowTop")).put("adj", true) })
        val logo = extras.optString("logo")
        val title = extras.optString("title")
        // identity: the service mark, then the clear logo in its slot (the page's 148 .. 192 band) or the title
        val svc = extras.optJSONObject("svc")
        if (svc != null && (svc.optString("url").isNotEmpty() || svc.optString("data").isNotEmpty())) {
            blocks.put(JSONObject().put("type", "image").put("url", svc.optString("url")).put("iw", 120.0).put("ih", 20.0).put("radius", 0.0).put("fit", "contain").put("tint", !svc.optBoolean("color", false)).put("top", 0.0)
                .apply { if (svc.optString("data").isNotEmpty()) put("data", svc.optString("data")) })
        }
        if (logo.isNotEmpty()) blocks.put(JSONObject().put("type", "image").put("url", logo).put("iw", 200.0 + logoGrow * 4).put("ih", 47.5 + logoGrow).put("heroH", if (tabs.isNotEmpty()) 42.5 else 47.5 + logoGrow).put("heroW", if (tabs.isNotEmpty()) 180.0 else 200.0 + logoGrow * 4).put("hero", true).put("radius", 0.0).put("fit", "contain").put("top", if (tabs.isNotEmpty()) 6.9 else 5.9))
        else blocks.put(text(title, 23.0, 800, "#FFFFFFFF", 27.0, maxLines = 2, shadow = true))
        extras.optString("heading").takeIf { it.isNotEmpty() }?.let { blocks.put(text(it, 14.5, 500, "#FFFFFFFF", 18.0, top = if (tabs.isNotEmpty()) 4.0 else 2.5, maxLines = 2, shadow = true)) }
        val mir = extras.optJSONObject("mirror")
        // The hero copy, typed like the Android views the flag-off page draws (NativeDetailsText), at half its 1920-wide sizes.
        extras.optString("premiere").takeIf { it.isNotEmpty() }?.let { blocks.put(text(it, 10.0, 700, accent, 12.5, top = 0.0, maxLines = 1, shadow = true)) }
        extras.optString("tagline").takeIf { it.isNotEmpty() }?.let { blocks.put(text(it, 10.0, 400, "#D9FFFFFF", 12.5, top = 4.0, maxLines = 2, italic = true, shadow = true)) }
        val chipRows = list(extras.optJSONArray("chips")).filter { it.optString("l").isNotEmpty() }
        if (chipRows.isNotEmpty()) blocks.put(JSONObject().put("type", "dchips").put("top", if (tabs.isNotEmpty()) 0.5 else if (extras.optString("tagline").isNotEmpty()) 1.25 else 1.0).put("children", JSONArray().also { a ->
            chipRows.forEach { c -> a.put(JSONObject().put("type", "x").put("text", c.optString("l")).put("url", c.optString("i")).apply { if (c.optBoolean("a", false)) put("badge", "a") }) }
        }))
        val pillRows = list(extras.optJSONArray("pills"))
        if (pillRows.isNotEmpty()) blocks.put(JSONObject().put("type", "dpills").put("top", 0.0).put("children", JSONArray().also { a ->
            pillRows.forEach { p -> a.put(JSONObject().put("type", "x").put("text", p.optString("s")).put("url", p.optString("k")).put("circle", p.optBoolean("f", true))) }
        }))
        extras.optString("summary").takeIf { it.isNotEmpty() }?.let { blocks.put(text(it.split(Regex("[ \t\r\n]+")).filter { w -> w.isNotEmpty() }.joinToString(" "), 11.2, 400, "#C7FFFFFF", if (tabs.isNotEmpty()) 14.3 else 13.8, top = if (tabs.isNotEmpty()) 9.0 else if (extras.optString("tagline").isNotEmpty()) 9.0 else 6.5, maxLines = if (isShow || tabs.isEmpty()) 8 else 3, shadow = true, maxW = if ((tabs.isNotEmpty() && !isSeason) || isShow) 355.0 else (if (tabs.isEmpty()) WEB_SYN_W else 499.0)).apply { put("key", "syn~"); if (isSeason) put("fitLines", 3) }.apply { if (isSeason) put("minH", 69.0) else if (tabs.isEmpty()) put("webLines", true) }) }
        // the director, under the synopsis, as Plex shows it on an episode
        if (list(extras.optJSONArray("episodes")).isNotEmpty()) extras.optString("castSub").takeIf { it.isNotEmpty() }?.let { blocks.put(text(it, 9.0, 400, "#99FFFFFF", 12.0, top = 6.0, maxLines = 1, shadow = true)) }


        val episodes = list(extras.optJSONArray("episodes"))
        // the technical pills and the audio / subtitle chips are built here from the item's labels (NativePageView lays them out)
        val techSpec = extras.optJSONObject("techSpec")?.takeIf { (it.optJSONArray("pills")?.length() ?: 0) > 0 }
        fun techNode(top: Double) = JSONObject().put("type", "mtech").put("top", top).put("pills", techSpec!!.optJSONArray("pills")).put("audio", techSpec.optString("audio")).put("subs", techSpec.optString("subs")).put("tracks", techSpec.optBoolean("tracks"))
        val tech0 = extras.optJSONArray("tech")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty().filter { it.isNotEmpty() }
        if (techSpec != null && episodes.isNotEmpty()) blocks.put(techNode(21.0).put("up", dropText).put("anchorEnd", true).put("align", "end"))
        else if (tech0.isNotEmpty() && episodes.isNotEmpty()) blocks.put(text(tech0.joinToString("   "), 7.5, 800, soft, 10.0, top = 8.0, maxLines = 1, spacing = 0.04))
        if (episodes.isNotEmpty()) {
            val kids = JSONArray()
            val enterAt = episodes.firstOrNull { !it.optBoolean("watched", false) } ?: episodes.first()
            for (e in episodes) {
                val image = JSONObject().put("type", "image").put("url", e.optString("img")).put("iw", 229.0).put("ih", 129.0).put("radius", 4.0).put("homeRadius", true).put("tag", e.optString("label")).put("chips", e.optString("chips")).put("progress", e.optDouble("progress", 0.0))
                    .apply { if (e.optBoolean("watched", false)) put("badge", "etick"); if (e.optBoolean("spoiler", false)) put("spoiler", true) }
                val box = JSONObject().put("type", "box").put("key", "ep~" + e.optString("key")).put("notify", true).put("enter", e === enterAt).put("radius", 4.0).put("homeRadius", true).put("pad", 0.0).put("children", arr(image))
                kids.put(JSONObject().put("type", "stack").put("gap", 0).put("children", arr(box)))
            }
            blocks.put(JSONObject().put("type", "hscroll").put("colW", 229.0).put("gap", 11.0).put("endPad", 5.5).put("top", 14.0).put("children", kids))
        }
        val actions = list(extras.optJSONArray("actions"))
        if (actions.isNotEmpty()) {
            // Each button is the web button's own size, icon and label (measured off the hidden row), drawn as the web's pill.
            // The technical pills (1080P, HEVC ...) sit at the right end of this row on a movie / show page, as on the web.
            val techMirror = if (episodes.isEmpty() && techSpec != null) techNode(0.0) else null
            val widths = JSONArray().also { w -> actions.forEach { a -> w.put(if (isGlass(a) && !named(a, buttonNames)) ACTION_H else if (isPlay(a) || named(a, buttonNames)) -2.0 else a.optDouble("w", 40.0) * BTN) }; w.put(0.0); if (techMirror != null) { w.put(-1.0); w.put(3.0) } }
            val rowH = actions.maxOf { it.optDouble("h", 28.0) } * BTN
            blocks.put(JSONObject().put("type", "row").put("widths", widths).put("gap", extras.optDouble("actionGap", 6.0)).put("vcenter", true).put("top", if (lay != null) Math.max(6.0, lay.optDouble("rowTop") - lay.optDouble("synBottom")) + 7.0 else if (episodes.isEmpty()) 22.0 else 23.0).apply { if (lay != null) put("anchorEnd", true) }.put("children", JSONArray().also { a ->
                actions.forEach { act -> a.put(actionBox(act, buttonNames, rowH)) }
                a.put(JSONObject().put("type", "spacer").put("h", 1.0))
                if (techMirror != null) { a.put(techMirror); a.put(JSONObject().put("type", "spacer").put("h", 1.0)) }
            }))
        }
        val tech = extras.optJSONArray("tech")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty().filter { it.isNotEmpty() }
        if (techSpec != null && episodes.isEmpty() && actions.isNotEmpty()) { /* drawn in the button row */ }
        else if (techSpec != null && episodes.isEmpty()) blocks.put(techNode(8.0))
        else if (tech.isNotEmpty() && episodes.isEmpty()) blocks.put(text(tech.joinToString("   "), 7.5, 800, soft, 10.0, top = 8.0, maxLines = 1, spacing = 0.04))

        // a music page's track list (an artist's Known For, an album's tracks): one focusable row each, number / title / plays / length
        val trackRows = list(extras.optJSONArray("tracks"))
        if (trackRows.isNotEmpty()) {
            blocks.put(rule(12.0))
            blocks.put(heading(extras.optString("tracksTitle"), accent, 24.0))
            trackRows.forEachIndexed { i, t ->
                if (t.optString("disc").isNotEmpty()) blocks.put(text(t.optString("disc"), 8.5, 700, soft, 11.0, top = if (i == 0) 8.0 else 10.0, maxLines = 1, spacing = 0.04))
                val title = arr(text(t.optString("title"), 9.2, 600, "#FFFFFFFF", 12.0, maxLines = 1))
                if (t.optString("sub").isNotEmpty()) title.put(text(t.optString("sub"), 7.0, 500, soft, 9.0, top = 0.5, maxLines = 1))
                val cells = arr(text(t.optString("num"), 8.5, 500, soft, 12.0, maxLines = 1, align = "center"), JSONObject().put("type", "stack").put("gap", 0).put("children", title),
                    text(t.optString("plays"), 7.5, 500, soft, 12.0, maxLines = 1, align = "right"), text(t.optString("time"), 8.5, 500, muted, 12.0, maxLines = 1, align = "right"))
                blocks.put(JSONObject().put("type", "box").put("key", "trk~" + t.optString("key")).put("pad", 3.0).put("hpad", 4.0).put("radius", 5.0).put("top", if (i == 0 || t.optString("disc").isNotEmpty()) 3.0 else 1.0).put("children", arr(
                    JSONObject().put("type", "row").put("widths", JSONArray().put(22.0).put(0.0).put(70.0).put(34.0)).put("gap", 5.0).put("vcenter", true).put("children", cells))))
            }
        }

        var firstShelf = true
        for (rail in list(extras.optJSONArray("rails"))) {
            val cards = list(rail.optJSONArray("cards"))
            if (cards.isEmpty()) continue
            val kind = rail.optString("kind")
            if (kind == "review" || kind == "discussion") {
                blocks.put(rule(if (firstShelf) 12.0 else 7.5))
                firstShelf = false
                blocks.put(heading(rail.optString("title"), accent, 24.0, cards.size * (REVIEW_W + 11.0) > 900.0))
                val kids = JSONArray()
                for (c in cards) kids.put(JSONObject().put("type", "stack").put("gap", 0).put("children", arr(if (kind == "discussion") discussionCard(c) else reviewCard(c))))
                blocks.put(JSONObject().put("type", "hscroll").put("colW", REVIEW_W).put("gap", 11.0).put("top", 16.0).put("children", kids))
                continue
            }
            val cast = kind == "cast"
            val extra = kind == "extra"
            val hm = extras.optJSONObject(if (extra) "extrasHeading" else "castHeading")
            val episodePage = episodes.isNotEmpty()
            val geo: JSONObject? = null // stage 4b: related shelves no longer take their heading / position from the hidden web page (checked pixel-identical on Shrek and Eight Nights for Love)
            // a show's seasons shelf sits at fixed web offsets and its heading is built here; other shelves still copy the web heading
            val seasons = rail.optBoolean("seasons", false) && !episodePage
            // a shelf the web page measured: its rule, heading and first card sit at the web's own y, copied from the hidden page
            if (geo != null || seasons) {
                if (false) {
                    blocks.put(JSONObject().put("type", "spacer").put("h", 0.0).put("top", 0.0).put("absY", HUB_HEAD_TOP).put("adj", true))
                    blocks.put(rule(0.0))
                }
                blocks.put(JSONObject().put("type", "spacer").put("h", 0.0).put("top", 0.0).put("absY", HUB_HEAD_TOP - (if (seasons && isShow) SHOW_LIFT else 0.0)).put("adj", true))
            } else if (!cast && !episodePage) blocks.put(rule(if (firstShelf) 12.0 else 7.5))
            firstShelf = false
            val colW = if (cast) 98.0 else if (extra) 162.0 else 110.0
            val more = cards.size * (colW + 11.0) > 900.0
            if (seasons) { /* no "1 Season" heading above the posters */ }
            else if (false) blocks.put(JSONObject().put("type", "mhead").put("kind", "hub").put("text", rail.optString("title")).put("top", 0.0))
            else if (geo != null) blocks.put(mirror(geo.getJSONObject("head"), 0.0))
            else if ((cast || extra) && !episodePage) blocks.put(JSONObject().put("type", "mhead").put("kind", if (extra) "extra" else "cast").put("text", rail.optString("title")).put("sub", if (cast) extras.optString("castSub") else "").put("top", if (extra) 14.0 else 12.5))
            else if (episodePage) blocks.put(text(rail.optString("title"), 9.5, 600, accent, 12.0, top = 8.0, maxLines = 1))
            else blocks.put(heading(rail.optString("title"), accent, if (cast) 20.0 else 24.0, more))
            val kids = JSONArray()
            for (c in cards) {
                val key = (if (cast) "cast~" else if (extra) "ext~" else "rel~") + c.optString("key")
                val image = JSONObject().put("type", "image").put("url", c.optString("img")).put("iw", if (cast) 90.0 else if (extra) 162.0 else 110.0).put("ih", if (cast) 90.0 else if (extra) 91.0 else if (rail.optBoolean("square")) 110.0 else 165.0)
                    .put("radius", if (cast) 0.0 else if (extra) 6.0 else 4.0).apply { if (!cast) put("homeRadius", true); if (cast) { put("circle", true); put("align", "center") }; if (!cast && !extra && c.optBoolean("watched", false)) put("badge", "tick") }
                val box = JSONObject().put("type", "box").put("key", key).put("radius", if (cast) 40.0 else 6.0).put("pad", 0.0).apply { if (seasons) put("menuEdge", true) }.apply { if (extra && c.optBoolean("trailer")) put("trailer", true) }.apply { if (!cast) put("homeRadius", true) }.put("children", arr(image))
                val stack = arr(box, text(c.optString("title"), if (cast) 9.8 else if (extra) 9.0 else if (seasons) 10.0 else 7.65, if (cast) 600 else if (extra) 700 else if (seasons) 600 else 500, "#FFFFFFFF", if (cast) 12.0 else if (extra) 11.5 else if (seasons) 12.5 else 9.55, top = if (cast) 6.0 else if (extra) 5.0 else if (seasons) 7.0 else 4.95, maxLines = if (extra) 1 else 2, align = if (cast || seasons) "center" else ""))
                if (c.optString("sub").isNotEmpty()) stack.put(text(c.optString("sub"), if (cast) 9.0 else if (extra) 7.75 else 6.3, 500, muted, if (cast) 11.0 else if (extra) 10.0 else 7.5, top = 1.5, maxLines = 1, align = if (cast) "center" else ""))
                kids.put(JSONObject().put("type", "stack").put("gap", 0).put("children", stack))
            }
            if (geo != null || seasons) blocks.put(JSONObject().put("type", "spacer").put("h", 0.0).put("top", 0.0).put("absY", HUB_CARD_TOP - (if (seasons && isShow) SHOW_LIFT else 0.0)).put("adj", true))
            blocks.put(JSONObject().put("type", "hscroll").apply { if (geo != null || seasons) put("dx", HUB_CARD_LEFT - 61.0) }.put("colW", colW).put("gap", 11.0).put("top", if (geo != null || seasons) 0.0 else if (cast) (if (episodePage) 8.5 else 14.5) else if (extra) 20.0 else 16.0).put("children", kids))
        }
        val out = JSONObject().put("vw", BrowseLayout.TV_VW).put("padL", 61.0).put("padT", 0.0).put("padR", 27.0).put("bottomPad", 60.0).put("gap", 0)
            .put("accent", accent).put("blocks", blocks)
        if (!extras.optBoolean("keep", false)) out.put("reset", true)
        // (the picture and its fades come from the native details surface, as on the flag-off page)
        extras.optString("focusKey").takeIf { it.isNotEmpty() }?.let { out.put("focus", it) }
        return out
    }
}
