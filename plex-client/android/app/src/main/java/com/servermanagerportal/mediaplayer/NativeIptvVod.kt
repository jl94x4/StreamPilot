package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.iptv.Episode
import com.servermanagerportal.mediaplayer.data.iptv.IptvAccounts
import com.servermanagerportal.mediaplayer.data.iptv.IptvAdult
import com.servermanagerportal.mediaplayer.data.iptv.XtreamSource
import com.servermanagerportal.mediaplayer.data.iptv.IptvProgress
import com.servermanagerportal.mediaplayer.data.iptv.SportsGame
import com.servermanagerportal.mediaplayer.data.iptv.SportsLogos
import com.servermanagerportal.mediaplayer.data.iptv.SportsLeague
import com.servermanagerportal.mediaplayer.data.iptv.FootyLogos
import com.servermanagerportal.mediaplayer.data.iptv.IptvVod
import com.servermanagerportal.mediaplayer.data.iptv.KeystoreCipher
import com.servermanagerportal.mediaplayer.data.iptv.LiveCategory
import com.servermanagerportal.mediaplayer.data.iptv.VodInfo
import com.servermanagerportal.mediaplayer.data.iptv.VodItem
import com.servermanagerportal.mediaplayer.data.iptv.VodKind
import com.servermanagerportal.mediaplayer.data.iptv.XtreamAccount
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * The IPTV page (developer mode): Movies and Series from the user's own Xtream account as poster grids with category chips, a title
 * page (Play / Resume, seasons and episodes) and playback in the native player. Live channels (with the provider or XMLTV guide, favourites, lists and the hold-OK menu) are the first pill; IPTV is not in Live TV at all.
 * Where each title was left is kept on this device only ([IptvProgress]). English only; nothing here is logged with a login.
 */
object NativeIptvVod {
    @Volatile var open = false
        private set
    private var activity: Activity? = null
    private var root: Root? = null
    private var mode = "movies"
    private var u = 1f

    private var account: XtreamAccount? = null
    private var vod: IptvVod? = null
    private var progress: IptvProgress? = null
    private var cats: List<LiveCategory> = emptyList()
    private var catId = ""
    private var shown: List<VodItem> = emptyList()
    private var gen = 0
    private var leagues: List<SportsLeague> = emptyList()
    private var games: List<SportsGame> = emptyList()
    private var sFavs = com.servermanagerportal.mediaplayer.data.iptv.SportsFavs() // the leagues and teams followed on the Sports page
    private val FAV_ID = "__favourites"
    private val channelsFound = HashMap<String, SportsGame>() // games already searched this visit, so opening one again is instant
    private var sportsToken = 0
    private var logos: SportsLogos? = null
    private fun footy(c: Context): FootyLogos? = try { FootyLogos(c.assets.open("footylogos-slugs.txt").bufferedReader().use { it.readLines() }) } catch (_: Exception) { null }
    private fun logo(kind: String, name: String, league: String = ""): String {
        val c = activity?.applicationContext ?: return ""
        return if (SportsLogos.enabled(AppPrefs(c))) logos?.peek(kind, name, league).orEmpty() else ""
    }

    /** Looks up badges for the league on screen in the background (a name is only ever asked once); the cards refill as answers arrive. */
    private fun resolveLogos() {
        val c = activity?.applicationContext ?: return
        if (!SportsLogos.enabled(AppPrefs(c))) return
        val l = logos ?: SportsLogos(AppPrefs(c), HttpUrlTransport(), { Thread.sleep(it) }, footy(c)).also { logos = it }
        val token = sportsToken; val cur = catId
        // the section on screen first, then every other section, so a club is known before it is scrolled to
        val items = leagues.sortedByDescending { it.name == cur }.flatMap { l -> l.games.filter { it.leagueLogo.isEmpty() }.map { it.league }.distinct().map { Triple("league", it, "") } + l.games.flatMap { g -> (if (g.homeLogo.isEmpty()) listOf(g.home, g.away).filter { it.isNotEmpty() }.map { Triple("team", it, g.sport) } else emptyList()) + (if (g.venue.isNotEmpty()) listOf(Triple("venue", g.venue, "")) else emptyList()) } }
        Thread { l.resolve(items, { !open }) { ui.post { if (open && mode == "sports") refreshVisible() } } }.also { it.isDaemon = true; it.name = "iptv-logos" }.start()
    }
    private var detail: View? = null
    private var detailItem: VodItem? = null
    private var gridPos = 0
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var title: TextView
    private lateinit var pills: LinearLayout
    private lateinit var chipRow: LinearLayout
    private lateinit var chipScroll: HorizontalScrollView
    private lateinit var status: TextView
    private lateinit var grid: RecyclerView
    private lateinit var adapter: CardAdapter

    private fun px(n: Float) = (n * u).toInt().coerceAtLeast(1)
    private fun kind() = when (mode) { "series" -> VodKind.SERIES; "live" -> VodKind.LIVE; else -> VodKind.MOVIES }
    private var nowOn: Map<Long, String> = emptyMap()
    private fun favs(c: Context) = com.servermanagerportal.mediaplayer.data.PlexFreeTv.readFavorites(AppPrefs(c))
    private fun favKey(id: Long) = com.servermanagerportal.mediaplayer.data.FreeTv.favoriteKey(XtreamSource.SOURCE_ID, id.toString())

    /** Favourite channels first (the list keeps its own order otherwise). */
    private fun decorate(items: List<VodItem>): List<VodItem> {
        if (mode != "live") return items
        val f = favs(activity?.applicationContext ?: return items)
        return items.filter { favKey(it.id) in f } + items.filter { favKey(it.id) !in f }
    }

    /** What is on now for the first channels on screen, read in the background (a playlist's XMLTV file or the provider's short guide). */
    private fun loadNow(g: Int) {
        if (mode != "live") return
        val a = activity ?: return; val c = a.applicationContext; val cat = catId
        Thread {
            try {
                AppPrefs(c).put(XtreamSource.KEY_CATEGORY, cat)
                val src = XtreamSource.forStore(AppPrefs(c), KeystoreCipher(), HttpUrlTransport(), { true }, { favs(c) })
                val t = System.currentTimeMillis() / 1000
                val out = HashMap<Long, String>()
                // the XMLTV file is read in the background on the first ask, so ask again a few times
                for (attempt in 0 until 4) {
                    for (row in src.guideRows(t, t + 3600, 1, 0, 40)) {
                        val id = row.optJSONObject("channel")?.optString("id")?.toLongOrNull() ?: continue
                        val air = row.optJSONArray("airings")?.optJSONObject(0) ?: continue
                        fun f(k: String) = air.optString(k).takeIf { it != "null" }.orEmpty()
                        val title = if (f("showTitle").isNotEmpty() && f("episodeTitle").isNotEmpty()) f("showTitle") else f("episodeTitle").ifEmpty { f("title") }
                        if (title.isNotEmpty()) out[id] = title
                    }
                    if (out.isNotEmpty() || g != gen || !open) break
                    Thread.sleep(6000)
                }
                if (out.isNotEmpty()) a.runOnUiThread { if (g == gen && open && mode == "live") { nowOn = out; adapter.notifyDataSetChanged() } }
            } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
        }.start()
    }

    /** Lists the programmes the provider still holds for the channel and plays the one picked, from its start. */
    private fun catchUp(item: VodItem) {
        val a = activity ?: return; val v = vod ?: return
        AppToast.show(a, "Looking for earlier programmes...", false)
        Thread {
            val list = try { v.archive(item) } catch (_: Exception) { emptyList() }
            a.runOnUiThread {
                if (!open) return@runOnUiThread
                if (list.isEmpty()) { AppToast.show(a, "No earlier programmes are available for this channel.", false); return@runOnUiThread }
                val fmt = java.text.SimpleDateFormat("EEE d MMM  HH:mm", java.util.Locale.getDefault())
                val labels = list.take(120).map { fmt.format(java.util.Date(it.start * 1000)) + "   " + it.title }
                NativeIptvDialog.list(a, item.title + " - catch-up", labels) { i ->
                    val e = list[i]
                    launch(v.archiveUrl(item, e), item.title + "  " + e.title, "iptv:c:" + item.id, 0L)
                }
            }
        }.start()
    }

    /** Tunes the channel and opens the player on it (the provider is asked now, and only now). */
    private fun playChannel(item: VodItem) {
        val a = activity ?: return
        Thread {
            try {
                val json = org.json.JSONObject().put("type", "liveAiring").put("liveDvrId", XtreamSource.SOURCE_ID).put("serverId", XtreamSource.SOURCE_ID)
                    .put("liveChannelId", item.id.toString()).put("liveChannelNumber", "").put("liveChannelTitle", item.title).put("title", item.title).put("thumb", item.image)
                val intent = PlayerLauncher.liveIntent(a.applicationContext, json)
                if (intent == null) { a.runOnUiThread { AppToast.show(a, "Could not tune that channel.", false) }; return@Thread }
                a.runOnUiThread { PlayerBridge.get().setPlayerForeground(true); a.startActivity(intent); a.overridePendingTransition(0, 0) }
            } catch (e: Exception) { a.runOnUiThread { AppToast.show(a, "Could not tune that channel.", false) } }
        }.start()
    }
    private fun accent() = NativeTheme.accent

    fun open(activity: Activity, startMode: String = "live") {
        val c = activity.applicationContext
        val acc = IptvAccounts(AppPrefs(c), KeystoreCipher()).active()
        if (acc == null) { NativeSettingsScreen.open(activity, NativeChrome.libraries(), "iptv"); return }
        this.activity = activity
        u = activity.resources.displayMetrics.widthPixels / 1920f
        account = acc
        val rulesKey = "iptv.rules." + acc.id
        vod = IptvVod(acc, HttpUrlTransport(), { IptvAdult.withFilter(AppPrefs(c).get(rulesKey).orEmpty(), IptvAdult.shown(AppPrefs(c))) }, lists = { val l = com.servermanagerportal.mediaplayer.data.iptv.IptvLists(AppPrefs(c), acc.id); l.names().associateWith { l.ids(it).toSet() } })
        progress = IptvProgress(AppPrefs(c), acc.id)
        if (root == null || root?.context !== activity) root = build(activity)
        mode = AppPrefs(c).get("iptv.lastMode").orEmpty().takeIf { it in setOf("live", "sports", "movies", "series") } ?: startMode // the tab you were last on
        open = true; detail?.let { (root as ViewGroup).removeView(it) }; detail = null
        NativeHomePlugin.instance?.showExternalScreen(root)
        restylePills(); loadCategories(false)
    }

    /** The lists changed (cache cleared, adult switch): read them again if the page is on screen. */
    fun reload() { if (open) loadCategories(true) }

    fun close() { if (!open) return; open = false; root?.visibility = View.GONE; detail = null }

    /** Back: the title page first, then the page itself. */
    fun handle(event: String, key: String): Boolean {
        if (!open) return false
        if (event == "back") {
            if (detail != null) { closeDetail(); return true }
            close(); NativeHomePlugin.instance?.restoreHome(); NativeChrome.setActive("Home"); return true
        }
        return false
    }

    /** The remote goes back to the page (the side menu closed over it). */
    fun focus() { ui.post { (detail?.findViewWithTag<View>("first") ?: grid.getChildAt(0) ?: chipRow.getChildAt(0) ?: pills.getChildAt(0))?.requestFocus() } }

    // ---- data ----

    private fun loadCategories(keepCat: Boolean) {
        val v = vod ?: return
        (grid.layoutManager as GridLayoutManager).spanCount = if (mode == "sports") 5 else 7
        if (mode == "sports") { loadSports(keepCat); return }
        val g = ++gen
        val prefKey = "iptv.vodCat.$mode"
        status("Loading " + mode + "...")
        title.text = "IPTV"
        Thread {
            try {
                val list = v.categories(kind())
                val saved = if (keepCat) catId else activity?.let { AppPrefs(it.applicationContext).get(prefKey) }.orEmpty()
                val sel = list.firstOrNull { it.id == saved } ?: list.firstOrNull()
                val items = decorate(if (sel == null) emptyList() else v.items(kind(), sel.id))
                activity?.runOnUiThread { if (g == gen && open) { cats = list; catId = sel?.id.orEmpty(); shown = items; nowOn = emptyMap(); loadNow(g); drawChips(); adapter.notifyDataSetChanged(); status(if (list.isEmpty()) "Nothing here. The provider has no " + mode + ", or your rules hide them all." else ""); focusFirstCard() } }
            } catch (e: Exception) {
                activity?.runOnUiThread { if (g == gen && open) { cats = emptyList(); shown = emptyList(); drawChips(); adapter.notifyDataSetChanged(); status("Could not load " + mode + " from the server.") } }
            }
        }.start()
    }

    private fun showLeague(id: String) {
        val now = System.currentTimeMillis() / 1000
        val l = if (id == FAV_ID) null else leagues.firstOrNull { it.name == id } ?: leagues.firstOrNull()
        catId = if (id == FAV_ID) FAV_ID else l?.name.orEmpty()
        games = if (id == FAV_ID) leagues.flatMap { it.games }.filter { sFavs.matches(it) }.sortedWith(compareByDescending<SportsGame> { it.live(now) }.thenBy { it.start }.thenBy { it.title }) else l?.games.orEmpty()
        shown = games.mapIndexed { i, g -> VodItem(i.toLong(), g.title, "", "", catId, "", "") }
        activity?.let { AppPrefs(it.applicationContext).put("iptv.vodCat.sports", catId) }
        for (i in 0 until chipRow.childCount) (chipRow.getChildAt(i) as Pill).let { p -> p.chosen = p.tag == catId; p.restyle() }
        adapter.notifyDataSetChanged(); grid.scrollToPosition(0)
        status(if (shown.isEmpty()) (if (catId == FAV_ID) "No games coming up for your favourites." else "No games in this league.") else "")
        resolveLogos()
    }

    /** The Sports page: leagues as chips, games as cards; OK on a game lists the channels showing it. The guide file is read in the background, so this asks again while it is loading. */
    private fun loadSports(keepCat: Boolean, retry: Boolean = false) {
        val a = activity ?: return; val c = a.applicationContext
        val token = ++sportsToken; ++gen
        if (!retry) { channelsFound.clear(); status("Looking for games..."); title.text = "IPTV"; cats = emptyList(); shown = emptyList(); drawChips(); adapter.notifyDataSetChanged() } // the last mode's chips and cards go; a retry leaves the text alone (it flashed)
        Thread {
            val res = try { XtreamSource.forStore(AppPrefs(c), KeystoreCipher(), HttpUrlTransport(), { true }, { favs(c) }).sportsFixtures() } catch (_: Exception) { null }
            a.runOnUiThread {
                if (!open || mode != "sports" || token != sportsToken) return@runOnUiThread
                when {
                    res == null -> { leagues = emptyList(); cats = emptyList(); shown = emptyList(); drawChips(); adapter.notifyDataSetChanged(); status("Could not load the channel list from the server.") }
                    res.state == "offline" -> { leagues = emptyList(); cats = emptyList(); shown = emptyList(); drawChips(); adapter.notifyDataSetChanged(); status("Could not reach the sports feed. Check the connection and open Sports again.") }
                    else -> {
                        val now = System.currentTimeMillis() / 1000
                        leagues = res.leagues
                        sFavs = com.servermanagerportal.mediaplayer.data.iptv.SportsFavs.parse(AppPrefs(c).get("iptv.sportsFavs"))
                        cats = sportsCats(now)
                        val saved = if (keepCat) catId else if (!sFavs.isEmpty) FAV_ID else AppPrefs(c).get("iptv.vodCat.sports").orEmpty()
                        catId = if (saved == FAV_ID && !sFavs.isEmpty) FAV_ID else leagues.firstOrNull { it.name == saved }?.name ?: leagues.firstOrNull()?.name.orEmpty()
                        if (sFavs.isEmpty && leagues.isNotEmpty() && AppPrefs(c).get("iptv.sportsFavHint").isNullOrEmpty()) { AppPrefs(c).put("iptv.sportsFavHint", "1"); android.widget.Toast.makeText(a, "Tip: hold OK on a game or a league to add it to your Favourites", android.widget.Toast.LENGTH_LONG).show() }
                        drawChips(); showLeague(catId)
                        if (leagues.isEmpty()) status("No games coming up in the next few days.") else focusFirstCard()
                    }
                }
            }
        }.start()
    }

    /** The league chips: Favourites first once anything is followed, a star on followed leagues, a dot on leagues with a game on now. */
    private fun sportsCats(now: Long): List<LiveCategory> {
        val base = leagues.map { LiveCategory(it.name, (if (it.name in sFavs.leagues) "\u2605 " else "") + (if (it.liveCount(now) > 0) "\u25CF " else "") + it.name + "  " + it.games.size) }
        if (sFavs.isEmpty) return base
        return listOf(LiveCategory(FAV_ID, "\u2605 Favourites  " + leagues.sumOf { l -> l.games.count { sFavs.matches(it) } })) + base
    }

    /** Follows or stops following a league or team, then redraws the chips and the list (focus stays on [focusId] when it is a chip). */
    private fun changeFavs(next: com.servermanagerportal.mediaplayer.data.iptv.SportsFavs, focusId: String? = null) {
        val a = activity ?: return
        sFavs = next
        AppPrefs(a.applicationContext).put("iptv.sportsFavs", next.toJson())
        if (catId == FAV_ID && next.isEmpty) catId = leagues.firstOrNull()?.name.orEmpty()
        cats = sportsCats(System.currentTimeMillis() / 1000)
        drawChips(); showLeague(catId)
        if (focusId != null) (0 until chipRow.childCount).map { chipRow.getChildAt(it) }.firstOrNull { it.tag == focusId }?.requestFocus()
    }

    /** Hold OK on a game: follow or unfollow its league or either team. */
    private fun favMenu(g: SportsGame) {
        val a = activity ?: return
        val sec = com.servermanagerportal.mediaplayer.data.iptv.SportsFavs.sectionOf(g)
        val opts = ArrayList<Pair<String, () -> Unit>>()
        opts.add((if (sec in sFavs.leagues) "Remove " + sec + " from favourites" else "\u2605 Favourite " + sec) to { changeFavs(sFavs.toggleLeague(sec)) })
        for (t in listOf(g.home, g.away).filter { it.isNotEmpty() }) opts.add((if (sFavs.isTeam(t)) "Remove " + t + " from favourites" else "\u2605 Favourite " + t) to { changeFavs(sFavs.toggleTeam(t)) })
        NativeIptvDialog.list(a, g.title, opts.map { it.first }) { i -> opts[i].second() }
    }

    /** Puts the focus on card [p], scrolling to it first when it is not on screen. */
    private fun focusCard(p: Int) {
        gridPos = p
        val v = grid.findViewHolderForAdapterPosition(p)?.itemView
        if (v != null) { v.requestFocus(); return }
        grid.scrollToPosition(p)
        grid.post { grid.findViewHolderForAdapterPosition(p)?.itemView?.requestFocus() ?: grid.post { grid.findViewHolderForAdapterPosition(p)?.itemView?.requestFocus() } }
    }

    private var refreshQueued = false
    /** A logo or ground photo arrived: redraw the cards on screen in place (never rebuild the grid, which would drop the remote's focus), at most twice a second. */
    private fun refreshVisible() {
        if (refreshQueued) return
        refreshQueued = true
        ui.postDelayed({
            refreshQueued = false
            if (!open || mode != "sports") return@postDelayed
            for (i in 0 until grid.childCount) { val v = grid.getChildAt(i); val h = grid.getChildViewHolder(v) as? VH ?: continue; val p = h.bindingAdapterPosition; if (p >= 0) adapter.onBindViewHolder(h, p) }
        }, 500)
    }

    private fun whenText(g: SportsGame): String {
        val now = System.currentTimeMillis() / 1000
        if (g.live(now)) return "On now"
        val day = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
        val d = java.util.Date(g.start * 1000)
        val t = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(d)
        return if (day.format(d) == day.format(java.util.Date())) "Today $t" else java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault()).format(d)
    }

    /** The channels showing a game, best picture first; one channel plays at once. */
    private fun chooseChannel(game: SportsGame) {
        val a = activity ?: return
        channelsFound[game.title + game.start]?.let { showChannels(it); return }
        var cancelled = false
        val box = NativeIptvDialog.busy(a, game.title, "Finding channels") { cancelled = true }
        val c = a.applicationContext
        Thread {
            val found = try { XtreamSource.forStore(AppPrefs(c), KeystoreCipher(), HttpUrlTransport(), { true }, { favs(c) }).channelsFor(game) } catch (_: Exception) { null }
            a.runOnUiThread {
                if (cancelled) return@runOnUiThread
                try { box.dismiss() } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
                if (!open || mode != "sports") return@runOnUiThread
                if (found == null || (found.channels.isEmpty() && found.unconfirmed.isEmpty())) android.widget.Toast.makeText(a, "No channel in your playlist shows this game.", android.widget.Toast.LENGTH_LONG).show()
                else { channelsFound[game.title + game.start] = found; showChannels(found) }
            }
        }.start()
    }

    private fun showChannels(g: SportsGame) {
        val a = activity ?: return
        fun play(i: Int) { val ch = g.channels[i]; playChannel(VodItem(ch.streamId, ch.name, "", "", "", "", "")) }
        val more = g.unconfirmed.isNotEmpty()
        if (g.channels.size == 1 && !more) { play(0); return }
        val title = g.title + "  \u00B7  " + whenText(g)
        val labels = g.channels.map { it.name } + (if (more) listOf(if (g.channels.isEmpty()) "Sports channels (no guide listing for this game yet)..." else "More sports channels (no guide data)...") else emptyList())
        NativeIptvDialog.list(a, title, labels) { i ->
            if (i < g.channels.size) play(i)
            else NativeIptvDialog.list(a, "Sports channels with no guide data", g.unconfirmed.map { it.name }) { j -> val ch = g.unconfirmed[j]; playChannel(VodItem(ch.streamId, ch.name, "", "", "", "", "")) }
        }
    }

    private fun pickCategory(id: String) {
        if (mode == "sports") { showLeague(id); return }
        val v = vod ?: return
        val g = ++gen
        catId = id
        for (i in 0 until chipRow.childCount) (chipRow.getChildAt(i) as Pill).let { p -> p.chosen = p.tag == id; p.restyle() } // the chips stay, so the remote stays on the one pressed
        activity?.let { AppPrefs(it.applicationContext).put("iptv.vodCat.$mode", id) }
        Thread {
            val items = decorate(v.items(kind(), id))
            activity?.runOnUiThread { if (g == gen && open) { shown = items; nowOn = emptyMap(); loadNow(g); adapter.notifyDataSetChanged(); grid.scrollToPosition(0); status(if (items.isEmpty()) "Empty category." else "") } }
        }.start()
    }

    fun onPlayed(ratingKey: String, positionMs: Long, ended: Boolean) {
        val p = progress ?: return
        val parts = ratingKey.split(':')
        if (parts.getOrNull(1) == "c") return // catch-up: nothing is remembered
        val id = parts.getOrNull(2)?.toLongOrNull() ?: return
        p.record(parts[1], id, positionMs, ended)
        ui.post { if (open) { adapter.notifyDataSetChanged(); (detail?.tag as? Runnable)?.run() } }
    }

    // ---- views ----

    private class Root(c: Context) : FrameLayout(c) {
        override fun dispatchKeyEvent(e: KeyEvent): Boolean {
            if (e.action == KeyEvent.ACTION_DOWN && e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT && detail == null) {
                val f = findFocus()
                val n = f?.focusSearch(View.FOCUS_LEFT)
                if (f != null && (n == null || !isDescendant(n))) { NativeChrome.handle("edgeLeft", "", ""); return true }
            }
            return super.dispatchKeyEvent(e)
        }
        private fun isDescendant(v: View): Boolean { var p: View? = v; while (p != null) { if (p === this) return true; p = p.parent as? View }; return false }
    }

    private class Pill(c: Context, label: String, val onPress: () -> Unit) : androidx.appcompat.widget.AppCompatTextView(c) {
        var chosen = false
        var big = false
        init {
            text = label; isFocusable = true; isClickable = true; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setOnClickListener { onPress() }
            onFocusChangeListener = View.OnFocusChangeListener { _, _ -> restyle() }
            restyle()
        }
        fun restyle() {
            val f = isFocused
            setTextSize(TypedValue.COMPLEX_UNIT_PX, px(if (big) 26f else 24f).toFloat())
            setTextColor(if (f) Color.parseColor("#101114") else Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = px(40f).toFloat()
                setColor(if (f) Color.WHITE else if (chosen) Color.argb(95, 255, 255, 255) else Color.argb(32, 255, 255, 255)) // the chosen one stays lit, the focused one goes white
            }
            setPadding(px(26f), px(11f), px(26f), px(11f))
        }
    }

    private class Card(c: Context) : LinearLayout(c) {
        val img = ImageView(c)
        val name = TextView(c)
        val mark = TextView(c)
        val big = TextView(c)
        // the game panel (16:9): league badge top-left, the two clubs side by side with a "v" between, "Home v Away" below
        val game = FrameLayout(c)
        val gLeagueImg = ImageView(c); val gLeagueTxt = TextView(c)
        val gHomeImg = ImageView(c); val gHomeTxt = TextView(c); val gAwayImg = ImageView(c); val gAwayTxt = TextView(c); val gV = TextView(c)
        private fun team(img: ImageView): ImageView { img.scaleType = ImageView.ScaleType.FIT_CENTER; return img }
        init {
            orientation = VERTICAL; isFocusable = true; isClickable = true
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            img.background = GradientDrawable().apply { cornerRadius = px(10f).toFloat(); setColor(Color.argb(60, 255, 255, 255)) }
            img.clipToOutline = true
            val frame = FrameLayout(c); frame.addView(img, FrameLayout.LayoutParams(-1, -1))
            mark.setTextColor(Color.WHITE); mark.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(22f).toFloat()); mark.typeface = Typeface.DEFAULT_BOLD
            mark.setPadding(px(10f), px(2f), px(10f), px(2f)); mark.background = GradientDrawable().apply { cornerRadius = px(8f).toFloat(); setColor(Color.argb(210, 0, 0, 0)) }
            big.setTextColor(Color.WHITE); big.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(34f).toFloat()); big.typeface = Typeface.DEFAULT_BOLD; big.gravity = Gravity.CENTER; big.maxLines = 4; big.ellipsize = TextUtils.TruncateAt.END; big.visibility = View.GONE
            big.setPadding(px(16f), px(40f), px(16f), px(16f))
            frame.addView(big, FrameLayout.LayoutParams(-1, -1))
            gLeagueImg.scaleType = ImageView.ScaleType.FIT_CENTER
            game.addView(gLeagueImg, FrameLayout.LayoutParams(px(38f), px(38f), Gravity.TOP or Gravity.START).apply { setMargins(px(10f), px(8f), 0, 0) })
            val mid = LinearLayout(c); mid.orientation = HORIZONTAL; mid.gravity = Gravity.CENTER
            gV.text = "v"; gV.setTextColor(Color.argb(190, 255, 255, 255)); gV.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(28f).toFloat()); gV.gravity = Gravity.CENTER
            mid.addView(team(gHomeImg), LayoutParams(0, -1, 1f)); mid.addView(gV, LayoutParams(px(40f), -2)); mid.addView(team(gAwayImg), LayoutParams(0, -1, 1f))
            mid.setPadding(px(16f), px(46f), px(16f), px(16f))
            game.addView(mid, FrameLayout.LayoutParams(-1, -1)); game.visibility = View.GONE
            frame.addView(game, FrameLayout.LayoutParams(-1, -1))
            frame.addView(mark, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(0, px(8f), px(8f), 0) })
            addView(frame, LayoutParams(-1, 0, 1f))
            name.setTextColor(Color.WHITE); name.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(21f).toFloat()); name.maxLines = 2; name.ellipsize = TextUtils.TruncateAt.END
            name.setPadding(px(4f), px(8f), px(4f), 0)
            addView(name, LayoutParams(-1, px(64f)))
            setPadding(px(6f), px(6f), px(6f), px(6f))
            onFocusChangeListener = View.OnFocusChangeListener { _, f ->
                background = if (f) GradientDrawable().apply { cornerRadius = px(13f).toFloat(); setStroke(px(3f), Color.WHITE) } else null
                val z = if (f && mode != "sports") 1.04f else 1f // the Sports cards are wide and close to the edges: the ring is drawn inside them instead of growing
                animate().scaleX(z).scaleY(z).setDuration(120).start()
                translationZ = if (f) 20f else 0f // drawn over its neighbours, so the ring is never cut off
            }
        }
    }

    /** A club with no badge (yet): a soft circle with its initials, so the cards keep their shape. */
    private class Initials(name: String) : android.graphics.drawable.Drawable() {
        private val text = name.split(' ').filter { it.isNotEmpty() }.let { w -> if (w.size >= 2) w.take(2).map { it[0] }.joinToString("") else name.take(3) }.uppercase()
        private val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 255, 255, 255) }
        private val fg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD; textAlign = android.graphics.Paint.Align.CENTER }
        override fun draw(c: android.graphics.Canvas) {
            val b = bounds; val r = minOf(b.width(), b.height()) / 2f
            c.drawCircle(b.exactCenterX(), b.exactCenterY(), r * 0.86f, bg)
            fg.textSize = r * 0.62f; c.drawText(text, b.exactCenterX(), b.exactCenterY() + fg.textSize * 0.35f, fg)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(f: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    private class VH(val card: Card) : RecyclerView.ViewHolder(card)

    private class CardAdapter : RecyclerView.Adapter<VH>() {
        override fun getItemCount() = shown.size
        override fun getItemViewType(position: Int) = if (mode == "sports") 1 else 0
        override fun onCreateViewHolder(parent: ViewGroup, t: Int): VH {
            val c = Card(parent.context)
            c.layoutParams = if (mode == "sports") RecyclerView.LayoutParams(px(1730f) / 5, px(1730f) / 5 * 9 / 16 + px(64f) + px(12f)) else RecyclerView.LayoutParams(px(1730f) / 7, px(1730f) / 7 * 3 / 2 + px(64f) + px(12f))
            return VH(c)
        }
        override fun onBindViewHolder(h: VH, pos: Int) {
            val item = shown[pos]; val c = h.card
            if (mode == "sports") {
                val g = games.getOrNull(item.id.toInt()) ?: return
                val live = g.live(System.currentTimeMillis() / 1000)
                val section = g.sport
                c.big.visibility = View.GONE; c.game.visibility = View.VISIBLE
                c.img.setImageDrawable(null); c.img.tag = null
                // behind the crests: the home ground, faded (another ground when this one is not known, so the card is never plain grey)
                val on = SportsLogos.enabled(AppPrefs(c.context))
                val ground = if (!on) "" else (if (g.venue.isNotEmpty()) logos?.peek("venue", g.venue).orEmpty() else "").ifEmpty { logos?.randomStadium(g.title).orEmpty() }
                if (ground.isNotEmpty()) { Images.load(ground, c.img, px(420f)); c.img.setColorFilter(Color.argb(175, 8, 10, 14), android.graphics.PorterDuff.Mode.SRC_ATOP) } else c.img.clearColorFilter()
                val accent = accent()
                c.img.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.argb(if (live) 95 else 70, 255, 255, 255), Color.argb(if (live) 55 else 28, 255, 255, 255))).apply { cornerRadius = px(10f).toFloat() }
                val lu = g.leagueLogo.ifEmpty { logo("league", g.league) }; Images.load(lu, c.gLeagueImg, px(60f)); c.gLeagueImg.visibility = if (lu.isEmpty()) View.GONE else View.VISIBLE
                if (g.home.isNotEmpty()) {
                    c.gV.visibility = View.VISIBLE
                    for ((iv, nm) in listOf(c.gHomeImg to g.home, c.gAwayImg to g.away)) { val u = (if (iv === c.gHomeImg) g.homeLogo else g.awayLogo).ifEmpty { logo("team", nm, section) }; Images.load(u, iv, px(160f)); if (u.isEmpty()) iv.setImageDrawable(Initials(nm)); iv.visibility = View.VISIBLE }
                    c.gAwayImg.visibility = View.VISIBLE
                } else { // an event with no two sides (a race): the league badge, big, in the middle
                    c.gV.visibility = View.GONE; Images.load(g.leagueLogo.ifEmpty { logo("league", g.league) }, c.gHomeImg, px(200f)); c.gHomeImg.visibility = View.VISIBLE; c.gAwayImg.visibility = View.GONE
                }
                c.mark.visibility = View.VISIBLE; c.mark.text = if (live) "LIVE" else whenText(g)
                c.mark.setTextColor(if (live) Color.rgb(17, 17, 17) else Color.WHITE)
                c.mark.background = GradientDrawable().apply { cornerRadius = px(8f).toFloat(); setColor(if (live) accent else Color.argb(210, 0, 0, 0)) }
                c.name.text = (if (sFavs.matches(g)) "\u2605 " else "") + g.title + "\n" + g.league + (if (g.ukChannels.isNotEmpty()) "  \u00B7  " + g.ukChannels[0] + (if (g.ukChannels.size > 1) " +" + (g.ukChannels.size - 1) else "") else "")
                c.setOnClickListener { gridPos = h.bindingAdapterPosition.coerceAtLeast(0); chooseChannel(g) }
                c.setOnLongClickListener { favMenu(g); true }
                // the remote moves by the grid's own arithmetic, never by a focus search (which lost the focus at the last row and at the end of a row)
                c.setOnKeyListener { _, k, e ->
                    if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    val pos = h.bindingAdapterPosition; if (pos < 0) return@setOnKeyListener false
                    val span = (grid.layoutManager as GridLayoutManager).spanCount; val last = shown.size - 1
                    val target = when (k) {
                        KeyEvent.KEYCODE_DPAD_DOWN -> if (pos + span <= last) pos + span else if (pos / span < last / span) last else return@setOnKeyListener true
                        KeyEvent.KEYCODE_DPAD_UP -> if (pos - span >= 0) pos - span else return@setOnKeyListener false
                        KeyEvent.KEYCODE_DPAD_RIGHT -> if (pos < last && (pos + 1) % span != 0) pos + 1 else return@setOnKeyListener true
                        KeyEvent.KEYCODE_DPAD_LEFT -> if (pos % span != 0) pos - 1 else return@setOnKeyListener false
                        else -> return@setOnKeyListener false
                    }
                    focusCard(target); true
                }
                return
            }
            c.img.clearColorFilter()
            c.big.visibility = View.GONE; c.game.visibility = View.GONE; c.mark.setTextColor(Color.WHITE)
            c.mark.background = GradientDrawable().apply { cornerRadius = px(8f).toFloat(); setColor(Color.argb(210, 0, 0, 0)) }
            c.img.background = GradientDrawable().apply { cornerRadius = px(10f).toFloat(); setColor(Color.argb(60, 255, 255, 255)) }
            val live = mode == "live"
            c.name.text = if (live) ((if (favKey(item.id) in favs(c.context)) "\u2605 " else "") + item.title + (nowOn[item.id]?.let { "\n" + it } ?: "")) else item.title
            c.img.scaleType = if (live) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            c.img.setPadding(if (live) px(24f) else 0, if (live) px(24f) else 0, if (live) px(24f) else 0, if (live) px(24f) else 0)
            Images.load(item.image, c.img, px(260f))
            val p = progress?.get(if (mode == "series") "s" else "m", item.id) ?: 0L
            c.mark.text = if (p == IptvProgress.WATCHED) "✓" else "Resume"
            c.mark.visibility = if (mode == "movies" && p != 0L) View.VISIBLE else View.GONE
            c.setOnKeyListener(null)
            c.setOnClickListener { gridPos = h.bindingAdapterPosition.coerceAtLeast(0); if (live) playChannel(item) else openDetail(item) }
            c.setOnLongClickListener {
                val a = activity; val acc = account
                if (a != null && acc != null) {
                    gridPos = h.bindingAdapterPosition.coerceAtLeast(0)
                    if (live) {
                        val cur = if (catId.startsWith(IptvVod.LIST_PREFIX)) catId.removePrefix(IptvVod.LIST_PREFIX) else ""
                        val key = favKey(item.id)
                        NativeIptvMenu.channel(a, acc.id, item.id, item.title, key in favs(a.applicationContext), cur, {
                            com.servermanagerportal.mediaplayer.data.PlexFreeTv.toggleFavorite(AppPrefs(a.applicationContext), key); loadCategories(true)
                        }, { loadCategories(true) }, if (item.ext.isNotEmpty()) ({ catchUp(item) }) else null)
                    } else NativeIptvMenu.item(a, acc.id, mode, item.id, item.title) { loadCategories(true) }
                }
                true
            }
        }
    }

    private fun build(a: Activity): Root {
        com.servermanagerportal.mediaplayer.data.iptv.XmltvFetch.cacheDir = a.applicationContext.cacheDir
        // start reading the guide file in the background a few seconds after the page opens, so Sports is ready (or nearly) when it is pressed
        // then again as often as Settings > IPTV > Refresh says while the page stays open, so the guide and channel list stay current
        fun warm() { Thread { try { XtreamSource.forStore(AppPrefs(a.applicationContext), KeystoreCipher(), HttpUrlTransport(), { true }, { favs(a.applicationContext) }).warmGuide() } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) } }.also { it.isDaemon = true; it.name = "iptv-refresh" }.start() }
        fun again() { ui.postDelayed({ if (open) { warm(); again() } }, maxOf(15L, XtreamSource.refreshMinutes(AppPrefs(a.applicationContext))) * 60_000L) }
        ui.postDelayed({ if (open) { warm(); again() } }, 4000)
        val r = Root(a)
        r.setBackgroundColor(NativeTheme.surface)
        val col = LinearLayout(a); col.orientation = LinearLayout.VERTICAL; col.setPadding(px(130f), px(54f), px(60f), px(10f))
        val head = LinearLayout(a); head.gravity = Gravity.CENTER_VERTICAL
        title = TextView(a); title.text = "IPTV"; title.setTextColor(Color.WHITE); title.typeface = Typeface.DEFAULT_BOLD; title.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(56f).toFloat())
        head.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        pills = LinearLayout(a)
        for ((id, label) in listOf("live" to "Live", "sports" to "Sports", "movies" to "Movies", "series" to "Series")) {
            val p = Pill(a, label) { setMode(id) }; p.tag = id; p.big = true
            pills.addView(p, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(14f) })
        }
        head.addView(pills)
        col.addView(head, LinearLayout.LayoutParams(-1, -2))
        chipScroll = HorizontalScrollView(a); chipScroll.isHorizontalScrollBarEnabled = false; chipScroll.overScrollMode = View.OVER_SCROLL_NEVER
        chipRow = LinearLayout(a); chipRow.setPadding(0, px(16f), 0, px(16f)); chipScroll.addView(chipRow)
        col.addView(chipScroll, LinearLayout.LayoutParams(-1, -2))
        status = TextView(a); status.setTextColor(Color.argb(180, 255, 255, 255)); status.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(26f).toFloat()); status.setPadding(px(6f), px(20f), 0, 0)
        col.addView(status, LinearLayout.LayoutParams(-1, -2))
        adapter = CardAdapter()
        grid = RecyclerView(a); grid.layoutManager = GridLayoutManager(a, 7); grid.adapter = adapter; grid.clipToPadding = false; grid.setPadding(px(8f), px(10f), px(8f), px(40f))
        grid.itemAnimator = null; grid.setHasFixedSize(true); grid.isFocusable = false
        col.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        r.addView(col, FrameLayout.LayoutParams(-1, -1))
        r.visibility = View.GONE
        return r
    }

    private fun status(t: String) { status.text = t; status.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE }

    private fun restylePills() { for (i in 0 until pills.childCount) (pills.getChildAt(i) as Pill).let { it.chosen = it.tag == mode; it.restyle() } }

    private fun setMode(id: String) {
        val a = activity ?: return
        if (a == null) return
        if (id == mode) return
        mode = id; activity?.let { AppPrefs(it.applicationContext).put("iptv.lastMode", id) }
        shown = emptyList(); adapter.notifyDataSetChanged(); restylePills(); loadCategories(false)
    }

    private fun drawChips() {
        chipRow.removeAllViews()
        val host = activity ?: return
        for (c in cats.take(80)) {
            val p = Pill(host, c.name) { pickCategory(c.id) }; p.tag = c.id; p.chosen = c.id == catId; p.restyle()
            // Up from any chip goes to the Live / Sports / Movies / Series buttons (the current mode's one)
            p.setOnKeyListener { _, k, e -> if (k == KeyEvent.KEYCODE_DPAD_UP && e.action == KeyEvent.ACTION_DOWN) { (0 until pills.childCount).map { pills.getChildAt(it) }.firstOrNull { it.tag == mode }?.requestFocus() ?: pills.getChildAt(0)?.requestFocus(); true } else false }
            if (mode == "sports" && c.id != FAV_ID) p.setOnLongClickListener { changeFavs(sFavs.toggleLeague(c.id), c.id); true } // hold OK on a league chip to follow it
            chipRow.addView(p, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = px(12f) })
        }
    }

    private fun focusFirstCard() { ui.postDelayed({ if (open && detail == null) (grid.getChildAt(0) ?: chipRow.getChildAt(0))?.requestFocus() }, 500) }

    // ---- the title page ----

    private fun text(c: Context, size: Float, color: Int = Color.WHITE, bold: Boolean = false) = TextView(c).apply { setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size).toFloat()); if (bold) typeface = Typeface.DEFAULT_BOLD }

    private fun openDetail(item: VodItem) {
        val a = activity ?: return
        val r = root ?: return
        val isSeries = mode == "series"
        val ov = FrameLayout(a); ov.setBackgroundColor(NativeTheme.surface)
        val row = LinearLayout(a); row.setPadding(px(130f), px(70f), px(70f), px(30f))
        val poster = ImageView(a); poster.scaleType = ImageView.ScaleType.CENTER_CROP; poster.clipToOutline = true
        poster.background = GradientDrawable().apply { cornerRadius = px(14f).toFloat(); setColor(Color.argb(60, 255, 255, 255)) }
        Images.load(item.image, poster, px(420f))
        row.addView(poster, LinearLayout.LayoutParams(px(330f), px(495f)))
        val info = LinearLayout(a); info.orientation = LinearLayout.VERTICAL; info.setPadding(px(50f), 0, 0, 0)
        val name = text(a, 46f, bold = true); name.text = item.title; name.maxLines = 2; name.ellipsize = TextUtils.TruncateAt.END
        val meta = text(a, 24f, Color.argb(190, 255, 255, 255)); meta.setPadding(0, px(10f), 0, 0)
        val plot = text(a, 26f, Color.argb(225, 255, 255, 255)); plot.maxLines = 6; plot.ellipsize = TextUtils.TruncateAt.END; plot.setPadding(0, px(18f), 0, px(18f)); plot.text = item.plot
        info.addView(name); info.addView(meta); info.addView(plot)
        meta.text = if (item.rating.isNotEmpty() && item.rating != "0") "Rating " + item.rating else ""
        val kindKey = if (isSeries) "s" else "m"
        val buttons = LinearLayout(a)
        info.addView(buttons)
        val v = vod
        if (!isSeries) {
            fun refresh() {
                buttons.removeAllViews()
                val pos = progress?.get("m", item.id) ?: 0L
                val resume = pos > 0
                val play = Pill(a, if (resume) "Resume " + clock(pos) else "Play") { playMovie(item, if (resume) pos else 0L) }; play.big = true; play.tag = "first"
                buttons.addView(play)
                if (resume) buttons.addView(Pill(a, "Start over") { playMovie(item, 0L) }.also { it.big = true }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(14f) })
                val w = pos == IptvProgress.WATCHED
                buttons.addView(Pill(a, if (w) "Mark unwatched" else "Mark watched") { progress?.set("m", item.id, if (w) 0L else IptvProgress.WATCHED); refresh(); adapter.notifyDataSetChanged() }.also { it.big = true }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = px(14f) })
                play.post { play.requestFocus() }
            }
            ov.tag = Runnable { refresh() }
            refresh()
            Thread {
                val i: VodInfo = v?.movieInfo(item.id) ?: return@Thread
                activity?.runOnUiThread {
                    if (detail === ov) {
                        if (i.plot.isNotEmpty()) plot.text = i.plot
                        val bits = listOf(i.year, i.genre, if (i.durationSec > 0) (i.durationSec / 60).toString() + " min" else "", meta.text.toString()).filter { it.isNotEmpty() }
                        meta.text = bits.joinToString("  ·  ")
                        if (i.cast.isNotEmpty()) plot.text = plot.text.toString() + "\n\nCast: " + i.cast
                    }
                }
            }.start()
        } else {
            val seasonRow = HorizontalScrollView(a); seasonRow.isHorizontalScrollBarEnabled = false
            val seasons = LinearLayout(a); seasonRow.addView(seasons)
            info.addView(seasonRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6f); bottomMargin = px(6f) })
            val list = RecyclerView(a); list.layoutManager = LinearLayoutManager(a); list.isFocusable = false
            info.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
            val loading = text(a, 26f, Color.argb(180, 255, 255, 255)); loading.text = "Loading episodes..."; buttons.addView(loading)
            Thread {
                val map = try { v?.seasons(item.id) ?: emptyMap() } catch (_: Exception) { emptyMap() }
                activity?.runOnUiThread {
                    if (detail !== ov) return@runOnUiThread
                    buttons.removeAllViews()
                    if (map.isEmpty()) { loading.text = "No episodes were listed for this series."; buttons.addView(loading); return@runOnUiThread }
                    var cur = map.keys.first()
                    // open on the season of the first episode that is not watched yet
                    map.entries.firstOrNull { (_, eps) -> eps.any { (progress?.get("e", it.id) ?: 0L) != IptvProgress.WATCHED } }?.let { cur = it.key }
                    var adapterEps: EpisodeAdapter? = null
                    fun show(s: Int) {
                        cur = s
                        for (i in 0 until seasons.childCount) (seasons.getChildAt(i) as Pill).let { p -> p.chosen = p.tag == s; p.restyle() }
                        adapterEps = EpisodeAdapter(item, map[s].orEmpty()); list.adapter = adapterEps
                        list.post { (adapterEps?.firstOpen()?.let { list.getChildAt(it) } ?: list.getChildAt(0))?.requestFocus() }
                    }
                    for (s in map.keys) seasons.addView(Pill(a, "Season $s") { show(s) }.also { it.tag = s }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = px(12f) })
                    ov.tag = Runnable { adapterEps?.notifyDataSetChanged() }
                    show(cur)
                }
            }.start()
        }
        row.addView(info, LinearLayout.LayoutParams(0, -1, 1f))
        ov.addView(row, FrameLayout.LayoutParams(-1, -1))
        (r as ViewGroup).addView(ov, FrameLayout.LayoutParams(-1, -1))
        detail = ov; detailItem = item
        grid.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        chipScroll.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        pills.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    }

    private fun closeDetail() {
        val d = detail ?: return
        (root as ViewGroup).removeView(d); detail = null; detailItem = null
        grid.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        chipScroll.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        pills.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        ui.post { (grid.findViewHolderForAdapterPosition(gridPos)?.itemView ?: grid.getChildAt(0))?.requestFocus() }
    }

    private class EpisodeAdapter(val series: VodItem, val eps: List<Episode>) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        fun firstOpen(): Int = eps.indexOfFirst { (progress?.get("e", it.id) ?: 0L) != IptvProgress.WATCHED }.coerceAtLeast(0)
        override fun getItemCount() = eps.size
        override fun onCreateViewHolder(parent: ViewGroup, t: Int): RecyclerView.ViewHolder {
            val p = Pill(parent.context, "") {}
            p.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            p.layoutParams = RecyclerView.LayoutParams(-1, px(76f)).apply { bottomMargin = px(8f) }
            return object : RecyclerView.ViewHolder(p) {}
        }
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, pos: Int) {
            val e = eps[pos]; val p = h.itemView as Pill
            val saved = progress?.get("e", e.id) ?: 0L
            val tail = when { saved == IptvProgress.WATCHED -> "  ✓"; saved > 0 -> "  ·  Resume " + clock(saved); e.durationSec > 0 -> "  ·  " + (e.durationSec / 60) + " min"; else -> "" }
            p.text = "E" + e.number + "   " + e.title.ifEmpty { "Episode " + e.number } + tail
            p.setOnClickListener { playEpisode(series, e, if (saved > 0) saved else 0L) }
        }
    }

    // ---- playing ----

    private fun clock(ms: Long): String { val s = ms / 1000; return if (s >= 3600) String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format("%d:%02d", s / 60, s % 60) }

    private fun playMovie(m: VodItem, resumeMs: Long) {
        val v = vod ?: return
        launch(v.movieUrl(m), m.title, "iptv:m:" + m.id, resumeMs)
    }

    private fun playEpisode(series: VodItem, e: Episode, resumeMs: Long) {
        val v = vod ?: return
        launch(v.episodeUrl(e), series.title + "  S" + e.season + " E" + e.number + (if (e.title.isNotEmpty()) "  " + e.title else ""), "iptv:e:" + e.id, resumeMs)
    }

    private fun launch(url: String, name: String, ratingKey: String, resumeMs: Long) {
        val a = activity ?: return
        val intent = PlayerLauncher.directIntent(a.applicationContext, url, name, ratingKey, resumeMs)
        PlayerBridge.get().setPlayerForeground(true)
        a.startActivity(intent)
        a.overridePendingTransition(0, 0)
    }

    // ---- pictures ----

    private object Images {
        private val cache = object : LruCache<String, Bitmap>(40 * 1024 * 1024) { override fun sizeOf(k: String, b: Bitmap) = b.byteCount }
        private val pool = Executors.newFixedThreadPool(3) { r -> Thread(r, "iptv-img").also { it.isDaemon = true } }
        private val main = Handler(Looper.getMainLooper())
        fun load(url: String, iv: ImageView, targetW: Int) {
            iv.tag = url
            if (url.isEmpty()) { iv.setImageDrawable(null); return }
            cache.get(url)?.let { iv.setImageBitmap(it); return }
            iv.setImageDrawable(null)
            pool.execute {
                val bmp = try {
                    val c = URL(url).openConnection() as HttpURLConnection
                    c.connectTimeout = 6000; c.readTimeout = 8000
                    val out = ByteArrayOutputStream()
                    c.inputStream.use { s -> val b = ByteArray(8192); var n: Int; while (s.read(b).also { n = it } > 0) { out.write(b, 0, n); if (out.size() > 4_000_000) break } }
                    val bytes = out.toByteArray()
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                    var sample = 1; while (o.outWidth / (sample * 2) >= targetW) sample *= 2
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                } catch (_: Exception) { null }
                if (bmp != null) { cache.put(url, bmp); main.post { if (iv.tag == url) iv.setImageBitmap(bmp) } }
            }
        }
    }
}
