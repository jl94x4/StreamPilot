package com.servermanagerportal.mediaplayer

import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.HeroCoverStore
import com.servermanagerportal.mediaplayer.data.HeroEnrichment
import com.servermanagerportal.mediaplayer.data.HeroRowCache
import com.servermanagerportal.mediaplayer.data.HomeLibraries
import com.servermanagerportal.mediaplayer.data.HomeService
import com.servermanagerportal.mediaplayer.data.HomeSettings
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.HttpUrlBodySender
import com.servermanagerportal.mediaplayer.data.HttpUrlPoster
import com.servermanagerportal.mediaplayer.data.HttpUrlSender
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.PlexRoutes
import org.json.JSONObject

/**
 * The Kotlin Plex client, offered to the web layer while the WebView still exists. Sign-in state is read from the
 * JS-mirrored Capacitor Preferences (read-only). So far it is only used to shadow-compare Home with the JS client.
 */
@CapacitorPlugin(name = "PlexClient")
class PlexClientPlugin : Plugin() {
    private companion object {
        /** What earlier Home loads learned, kept for the life of the process (the JS kept it in localStorage). */
        val heroCache = HeroRowCache()
        val heroCovers = HeroCoverStore()
        @Volatile var heroRestored = false
        @Volatile var heroSaved = -1
    }

    /** {full?: bool, sort?: string, picks?: object, seasonPoster?: bool, phone?: bool} -> {json: "<the /home payload>"}. */
    @PluginMethod
    fun home(call: PluginCall) {
        Thread {
            try {
                val state = MirroredPlexState(CapacitorPrefs(context))
                val client = PlexClient(state, HttpUrlTransport())
                val settings = HomeSettings(
                    continueWatchingSort = call.getString("sort", "plex") ?: "plex",
                    homeLibraryPicks = HomeLibraries.normalizePicks(call.getObject("picks")),
                    continueWatchingSeasonPoster = call.getBoolean("seasonPoster", false) == true,
                    phone = call.getBoolean("phone", false) == true,
                    libraryNavOrder = call.getArray("libraryNavOrder")?.toList<Any?>()?.map { it.toString() } ?: emptyList(),
                )
                val servers = state.enabledServers()
                val transport = HttpUrlTransport()
                val seasonPoster = settings.continueWatchingSeasonPoster
                val enrichmentFor = { server: com.servermanagerportal.mediaplayer.data.PlexServer ->
                    HeroEnrichment(client, server, servers.size > 1, heroCache, heroCovers, transport, state::clientId,
                        { listOf(state.ownerToken(), state.sessionToken(), server.accessToken) }, seasonPoster)
                }
                // What earlier runs learned about the collections (hero label, order, library) is read back, as the JS read its localStorage copy.
                val heroPrefs = context.getSharedPreferences("smp_hero_rows", android.content.Context.MODE_PRIVATE)
                synchronized(heroCache) { if (!heroRestored) { heroCache.restore(heroPrefs.getString("rows", null)); heroRestored = true } }
                val payload = HomeService(client, servers, settings, heroCache, enrichmentFor).load(call.getBoolean("full", false) == true)
                val learned = heroCache.hero.size
                if (learned != heroSaved) { heroSaved = learned; heroPrefs.edit().putString("rows", heroCache.toJson()).apply() }
                call.resolve(JSObject().put("json", payload.toString()))
            } catch (e: Exception) {
                call.reject(e.message ?: "home failed")
            }
        }.start()
    }

    /** {} -> what importing the exported user data would do right now ({ran, reason, imported[], kept[]}); writes nothing. */
    @PluginMethod
    fun importUserDataDryRun(call: PluginCall) {
        try {
            call.resolve(JSObject(com.servermanagerportal.mediaplayer.data.NativeUserData.toJson(
                com.servermanagerportal.mediaplayer.data.NativeUserData.dryRun(CapacitorPrefs(context))).toString()))
        } catch (e: Exception) {
            call.reject(e.message ?: "dry run failed")
        }
    }

    /** {items, strings, locale, extras} (JSON strings) -> {json}: the native Insights page for the shared page container (numbers and layout in Kotlin). */
    @PluginMethod
    fun insightsPage(call: PluginCall) {
        try {
            val items = org.json.JSONArray(call.getString("items") ?: "[]").let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
            val strings = org.json.JSONObject(call.getString("strings") ?: "{}")
            val map = if (strings.length() > 0) strings.keys().asSequence().associateWith { strings.optString(it) }
                else com.servermanagerportal.mediaplayer.data.InsightsStrings.forPage(com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, call.getString("locale")))
            val page = com.servermanagerportal.mediaplayer.data.InsightsScreen().page(items, map, call.getString("locale") ?: "en", org.json.JSONObject(call.getString("extras") ?: "{}"))
            call.resolve(JSObject().put("json", page.toString()))
        } catch (e: Exception) {
            call.reject(e.message ?: "insightsPage failed")
        }
    }

    /** The page's own `strings` when it sends them, else the words from the native string source in the saved language. */
    private fun pageStrings(call: PluginCall, build: (com.servermanagerportal.mediaplayer.data.Strings) -> Map<String, String>): Map<String, String> {
        val strings = org.json.JSONObject(call.getString("strings") ?: "{}")
        if (strings.length() > 0) return strings.keys().asSequence().associateWith { strings.optString(it) }
        val locale = call.getString("locale") ?: CapacitorPrefs(context).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale")
        return build(com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, locale))
    }

    /** {data, strings, extras} (JSON strings) -> {json}: the phone first-run setup page for the shared page container. */
    @PluginMethod
    fun firstRunPage(call: PluginCall) {
        try {
            val map = pageStrings(call) { com.servermanagerportal.mediaplayer.data.ScreenStrings.firstRun(it) }
            call.resolve(JSObject().put("json", com.servermanagerportal.mediaplayer.data.FirstRunScreen().page(org.json.JSONObject(call.getString("data") ?: "{}"), map, org.json.JSONObject(call.getString("extras") ?: "{}")).toString()))
        } catch (e: Exception) {
            call.reject(e.message ?: "firstRunPage failed")
        }
    }

    /** {data, strings, extras} (JSON strings) -> {json}: the phone Watch Together lobby for the shared page container. */
    @PluginMethod
    fun watchTogetherPage(call: PluginCall) {
        try {
            val map = pageStrings(call) { com.servermanagerportal.mediaplayer.data.ScreenStrings.watchTogether(it) }
            call.resolve(JSObject().put("json", com.servermanagerportal.mediaplayer.data.WatchTogetherScreen().page(org.json.JSONObject(call.getString("data") ?: "{}"), map, org.json.JSONObject(call.getString("extras") ?: "{}")).toString()))
        } catch (e: Exception) {
            call.reject(e.message ?: "watchTogetherPage failed")
        }
    }

    private fun wtLabels(call: PluginCall): Map<String, String> {
        val o = org.json.JSONObject(call.getString("labels") ?: "{}")
        return o.keys().asSequence().associateWith { o.optString(it) }
    }

    private fun wtPush() {
        notifyListeners("watchTogetherLobby", JSObject().put("json", com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.lobbyNow(wtLabelsNow).toString()))
    }

    @Volatile private var wtLabelsNow: Map<String, String> = emptyMap()

    /** Experimental (native Open Watch Party): `{name, labels, ratingKey, serverId?, positionMs?}` creates a room as host on the public relay; changes arrive as `watchTogetherLobby` events `{json}`. */
    @PluginMethod
    fun watchTogetherCreate(call: PluginCall) {
        wtLabelsNow = wtLabels(call)
        com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.createRoom(context, call.getString("name") ?: "", call.getString("ratingKey") ?: "", call.getString("serverId") ?: "", call.getLong("positionMs") ?: 0L, ::wtPush)
        call.resolve()
    }

    /** Experimental: `{name, code, labels}` joins a room on the public relay. */
    @PluginMethod
    fun watchTogetherJoin(call: PluginCall) {
        wtLabelsNow = wtLabels(call)
        com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.joinRoom(context, call.getString("name") ?: "", call.getString("code") ?: "", ::wtPush)
        call.resolve()
    }

    /** Opens the native player on this viewer's copy of the room's title, at the room's position; rejects when there is none. Plays like `playTitle`. */
    @PluginMethod
    fun watchTogetherStart(call: PluginCall) {
        Thread {
            try {
                val own = com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.awaitChoice(15000)
                val key = own?.optString("ratingKey").orEmpty()
                if (own == null || key.isEmpty()) { call.reject("not_in_library"); return@Thread }
                val offset = com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.roomPositionMs()
                val intent = PlayerLauncher.intent(context, key, own.optString("serverId").ifEmpty { null }, offset, DialogChooser(activity), true, false)
                if (intent == null) { call.reject("This title cannot be played natively"); return@Thread }
                activity.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    activity.startActivity(intent)
                    activity.overridePendingTransition(0, 0)
                    call.resolve(JSObject().put("started", true))
                }
            } catch (e: Exception) {
                call.reject(e.message ?: "start failed")
            }
        }.start()
    }

    /** Experimental: `{action, value?}` sends a room command (play, pause, seek ms, rate, control 0/1 = host/all, lock 0/1, end). Rejects with the party's message. */
    @PluginMethod
    fun watchTogetherCommand(call: PluginCall) {
        try {
            com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.command(call.getString("action") ?: "", call.getDouble("value") ?: 0.0)
            call.resolve()
        } catch (e: Exception) {
            call.reject(com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.describeError(e))
        }
    }

    /** `{accept}`: answers the lobby's offer of a copy whose length differs from the host's. */
    @PluginMethod
    fun watchTogetherOffer(call: PluginCall) {
        com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.answerOffer(call.getBoolean("accept", false) == true)
        call.resolve()
    }

    /** Leaves and closes the native room. */
    @PluginMethod
    fun watchTogetherLeave(call: PluginCall) {
        com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.leaveRoom()
        call.resolve()
    }

    /** `{labels}` -> `{json}`: the lobby data for the room now (also pushed on every change). */
    @PluginMethod
    fun watchTogetherState(call: PluginCall) {
        wtLabelsNow = wtLabels(call)
        call.resolve(JSObject().put("json", com.servermanagerportal.mediaplayer.owp.WatchTogetherSession.lobbyNow(wtLabelsNow).toString()))
    }

    /** {data, strings, extras} (JSON strings) -> {json}: the phone Live TV page for the shared page container. */
    @PluginMethod
    fun liveTvPage(call: PluginCall) {
        try {
            val map = pageStrings(call) { com.servermanagerportal.mediaplayer.data.ScreenStrings.liveTv(it) }
            call.resolve(JSObject().put("json", com.servermanagerportal.mediaplayer.data.LiveTvScreen().page(org.json.JSONObject(call.getString("data") ?: "{}"), map, org.json.JSONObject(call.getString("extras") ?: "{}")).toString()))
        } catch (e: Exception) {
            call.reject(e.message ?: "liveTvPage failed")
        }
    }

    /** {rows, strings, extras} (JSON strings) -> {json}: the phone Downloads page for the shared page container. */
    @PluginMethod
    fun downloadsPage(call: PluginCall) {
        try {
            val rows = org.json.JSONArray(call.getString("rows") ?: "[]").let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
            val map = pageStrings(call) { com.servermanagerportal.mediaplayer.data.ScreenStrings.downloads(it) }
            call.resolve(JSObject().put("json", com.servermanagerportal.mediaplayer.data.DownloadsScreen().page(rows, map, org.json.JSONObject(call.getString("extras") ?: "{}")).toString()))
        } catch (e: Exception) {
            call.reject(e.message ?: "downloadsPage failed")
        }
    }

    /** {input} (JSON string {state, event}) -> {json} {state, effects}: the title page's watched / watchlist / rating reducer (page model stage 2). */
    @PluginMethod
    fun itemWrite(call: PluginCall) {
        try {
            val input = org.json.JSONObject(call.getString("input") ?: "{}")
            android.util.Log.d("ItemWrite", "event=" + input.optJSONObject("event")?.optString("type"))
            call.resolve(JSObject().put("json", com.servermanagerportal.mediaplayer.data.ItemWritesJson.run(input).toString()))
        } catch (e: Exception) {
            call.reject(e.message ?: "itemWrite failed")
        }
    }

    /** Shadow mode (page model stage 1): compare Kotlin's action row with the web's measured one and log any difference. Never changes the page. */
    private fun shadowActions(extras: org.json.JSONObject): org.json.JSONArray? {
        try {
            val input = extras.optJSONObject("actionsInput") ?: return null
            val arr = extras.optJSONArray("actions")
            val keys = (0 until (arr?.length() ?: 0)).map { arr!!.optJSONObject(it)?.optString("key").orEmpty() }
            val parsed = com.servermanagerportal.mediaplayer.data.ItemActions.fromJson(input)
            val d = com.servermanagerportal.mediaplayer.data.ItemActions.diff(parsed, keys)
            // the visible Play label (stage 4: the label text comes from the native string source)
            val webPlay = (0 until (arr?.length() ?: 0)).mapNotNull { arr!!.optJSONObject(it) }.firstOrNull { it.optString("key").startsWith("play") }?.optJSONObject("label")?.optString("t")
            val ctx = context
            val label = if (ctx == null) null else com.servermanagerportal.mediaplayer.data.ItemActions.actionsFor(parsed).firstOrNull { it.id == "play" }
                ?.let { com.servermanagerportal.mediaplayer.data.ItemActions.labelText(it, parsed, com.servermanagerportal.mediaplayer.data.Strings.forLocale(ctx, input.optString("locale"))) }
            val labelNote = if (webPlay == null || label == null) "" else if (webPlay.replace(Regex("""\s+"""), " ") == label) " label='$label'" else " LABEL kotlin='$label' web='$webPlay'"
            android.util.Log.i("ActionsShadow", if (d == null) "same ${keys.joinToString(",")}$labelNote" else "DIFF $d$labelNote")
            if (ctx != null && arr != null) {
                val rk = keys.firstOrNull { it.startsWith("play") }?.substringAfter(':').orEmpty()
                val synth = com.servermanagerportal.mediaplayer.data.ItemActions.rows(parsed, rk, com.servermanagerportal.mediaplayer.data.Strings.forLocale(ctx, input.optString("locale")))
                val rd = com.servermanagerportal.mediaplayer.data.ItemActions.rowsDiff(synth, arr)
                val hs = (0 until arr.length()).map { arr.optJSONObject(it)?.optDouble("h") }.distinct()
                val bws = (0 until arr.length()).map { arr.optJSONObject(it)?.optDouble("bw") }.distinct()
                android.util.Log.i("ActionRowShadow", (if (rd.isEmpty()) "same ${synth.length()} buttons" else "DIFF ${rd.take(8).joinToString("; ")}") + " gap=${extras.optDouble("actionGap")} h=$hs bw=$bws")
                return if (rd.isEmpty()) synth else null
            }
            return null
        } catch (e: Exception) {
            android.util.Log.w("ActionsShadow", "failed: ${e.message}")
        }
        return null
    }

    /** Page model stage 4a shadow: derive the plain extras from the item facts the page used and log any field that differs from the page's own. */
    /** Page model stage 7 shadow: the episode / season page's derived parts against Kotlin's `ItemHub`. Logs only. */
    private fun shadowHub(extras: org.json.JSONObject, facts: org.json.JSONObject, hub: org.json.JSONObject) {
        val ctx = this.context
        val strings = com.servermanagerportal.mediaplayer.data.Strings.forLocale(ctx, facts.optString("locale"))
        val t = { k: String, v: Map<String, Any?> -> strings.t(k, v) }
        val env = com.servermanagerportal.mediaplayer.data.ItemChips.Env(t, facts.optString("locale"), facts.optString("dateFormat"))
        val item = hub.getJSONObject("item"); val focus = hub.getJSONObject("hub")
        val spoilers = hub.optJSONArray("spoilerShows")
        val rows = hub.optJSONArray("rows") ?: org.json.JSONArray()
        val seasons = (0 until (hub.optJSONArray("seasons")?.length() ?: 0)).mapNotNull { hub.optJSONArray("seasons")!!.optJSONObject(it) }
        val H = com.servermanagerportal.mediaplayer.data.ItemHub
        val own = org.json.JSONObject()
            .put("heading", focus.optString("title"))
            .put("summary", H.summary(focus, H.hideSpoilers(spoilers, focus), t("mediaPlayerPage.spoilerSummaryHidden", emptyMap())))
            .put("chips", H.chips(item, focus, env))
            .put("pills", com.servermanagerportal.mediaplayer.data.ItemChips.ratingPills(
                (focus.optJSONObject("ratings") ?: item.optJSONObject("ratings")), facts.optJSONObject("ratingSources"), focus.optJSONObject("ratings")))
            .put("tabs", H.tabs(hub.optString("showKey"), seasons, hub.optString("activeKey"), t))
            .put("episodes", H.episodes((0 until rows.length()).mapNotNull { rows.optJSONObject(it) }, spoilers))
            .put("cast", H.cast(focus))
            .put("techSpec", H.techSpec(focus, com.servermanagerportal.mediaplayer.data.NativeSettings(com.servermanagerportal.mediaplayer.data.CapacitorPrefs(ctx)).player(),
                com.servermanagerportal.mediaplayer.data.PlayerMemory(com.servermanagerportal.mediaplayer.data.CapacitorPrefs(ctx), com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix())))
        val d = H.diff(own, extras)
        val hubKey = facts.optString("key")
        if (hubKey.isNotEmpty()) {
            val focusKey = focus.optString("ratingKey")
            val pageExtras = org.json.JSONObject(extras.toString())
            val id = "$hubKey|$focusKey"
            if (ownHubBuilt.putIfAbsent(id, org.json.JSONObject()) == null) Thread {
                try {
                    val ownHub = NativeHubExtras.build(ctx, hubKey, facts.optString("serverId").ifEmpty { null }, focusKey)
                    if (ownHub != null) ownHubBuilt[id] = ownHub else ownHubBuilt.remove(id)
                } catch (e: Exception) { ownHubBuilt.remove(id); android.util.Log.w("OwnHub", "failed: ${e.message}") }
            }.start()
            ownHubBuilt[id]?.takeIf { it.length() > 0 }?.let { oh ->
                val od = com.servermanagerportal.mediaplayer.data.ItemHub.diff(oh, pageExtras)
                android.util.Log.i("OwnHub", if (od.isEmpty()) "same '${focus.optString("title").take(30)}' spotlight=${oh.optString("spotlight")} eps=${oh.optJSONArray("episodes")?.length()}" else "DIFF '${focus.optString("title").take(30)}' ${od.take(8).joinToString("; ")}")
            }
        }
        android.util.Log.i("HubShadow", if (d.isEmpty()) "same ${focus.optString("type")} '${focus.optString("title").take(30)}' chips=${own.optJSONArray("chips")?.length()} tabs=${own.optJSONArray("tabs")?.length()} eps=${own.optJSONArray("episodes")?.length()} cast=${own.optJSONArray("cast")?.length()} tech=${own.optJSONObject("techSpec")?.optJSONArray("pills")?.length()}/${own.optJSONObject("techSpec")?.optString("audio")}/${own.optJSONObject("techSpec")?.optString("subs")}" else "DIFF '${focus.optString("title").take(30)}' ${d.take(8).joinToString("; ")}")
    }

    private val ownHubBuilt = java.util.concurrent.ConcurrentHashMap<String, org.json.JSONObject>()
    private val ownBuilt = java.util.concurrent.ConcurrentHashMap<String, org.json.JSONObject>()

    private fun shadowItemExtras(extras: org.json.JSONObject) {
        try {
            val facts = extras.optJSONObject("itemShadow") ?: return
            facts.optJSONObject("hub")?.let { shadowHub(extras, facts, it); return }
            val mine = com.servermanagerportal.mediaplayer.data.ItemExtras.derive(
                facts.getJSONObject("item"), facts.optJSONArray("related") ?: org.json.JSONArray(), facts.optString("castTitle"), facts.optString("directedBy"),
                device = facts.optJSONObject("device")?.let { com.servermanagerportal.mediaplayer.data.ItemImages.Device.fromJson(it) },
            )
            val d = com.servermanagerportal.mediaplayer.data.ItemExtras.diff(mine, extras).toMutableList()
            val ctx = this.context
            facts.optJSONObject("chips")?.let { c ->
                val strings = com.servermanagerportal.mediaplayer.data.Strings.forLocale(ctx, c.optString("locale"))
                val env = com.servermanagerportal.mediaplayer.data.ItemChips.Env({ k, v -> strings.t(k, v) }, c.optString("locale"), c.optString("dateFormat"))
                val chips = com.servermanagerportal.mediaplayer.data.ItemChips.derive(c.getJSONObject("item"), c.optJSONArray("hdrMedia"), c.optInt("mediaIndex"), env)
                d.addAll(com.servermanagerportal.mediaplayer.data.ItemChips.diff(chips, extras.optJSONArray("chips")))
                val premiere = com.servermanagerportal.mediaplayer.data.ItemChips.premiere(c.getJSONObject("item"), c.optBoolean("showNewSeasonBadge"), env, java.util.Locale.forLanguageTag(c.optString("dayLocale", "en")))
                if (premiere != extras.optString("premiere")) d.add("premiere kotlin='$premiere' page='${extras.optString("premiere")}'")
                d.addAll(com.servermanagerportal.mediaplayer.data.ItemChips.pillsDiff(com.servermanagerportal.mediaplayer.data.ItemChips.ratingPills(c.optJSONObject("ratings"), c.optJSONObject("ratingSources")), extras.optJSONArray("pills")))
            }
            facts.optJSONObject("tech")?.let { t ->
                val spec = com.servermanagerportal.mediaplayer.data.ItemExtras.techSpec(t.getJSONObject("item"), t.optJSONObject("audio"), t.optJSONObject("sub"))
                d.addAll(com.servermanagerportal.mediaplayer.data.ItemExtras.techDiff(spec, extras.optJSONObject("techSpec")))
            }
            android.util.Log.i("ItemShadow", if (d.isEmpty()) "same title='${mine.optString("title")}' rails=${mine.optJSONArray("rails")?.length()} chips=${extras.optJSONArray("chips")?.length() ?: 0} pills=${extras.optJSONArray("pills")?.length() ?: 0} tech=${extras.optJSONObject("techSpec")?.optJSONArray("pills")?.length() ?: "-"}/${if (facts.has("tech")) "checked" else "n/a"}" else "DIFF title='${mine.optString("title")}' ${d.take(8).joinToString("; ")}")
            val ownKey = facts.optString("key")
            val appCtx = this.context
            if (ownKey.isNotEmpty() && appCtx != null) {
                val pageExtras = org.json.JSONObject(extras.toString())
                Thread {
                    try {
                        // built once per title (it fetches from the server); every page extras after that is compared to it
                        val own = ownBuilt[ownKey] ?: synchronized(ownBuilt) { ownBuilt[ownKey] ?: NativeItemExtras.build(appCtx, ownKey, facts.optString("serverId").ifEmpty { null })?.also { ownBuilt[ownKey] = it } }
                        if (own == null) { android.util.Log.i("OwnItem", "skipped $ownKey (not a movie / show or not loadable)"); return@Thread }
                        val od = NativeItemExtras.diff(own, pageExtras)
                        android.util.Log.i("OwnItem", if (od.isEmpty()) "same title='${own.optString("title")}' rails=${own.optJSONArray("rails")?.length()} chips=${own.optJSONArray("chips")?.length()}" else "DIFF title='${own.optString("title")}' ${od.take(8).joinToString("; ")}")
                    } catch (e: Exception) {
                        android.util.Log.w("OwnItem", "failed: ${e.message}")
                    }
                }.start()
            }
        } catch (e: Exception) {
            android.util.Log.w("ItemShadow", "failed: ${e.message}")
        }
    }

    /** Page model stage 3a shadow: Kotlin's play-request answers for Watch / Start over / Shuffle against what the page's handlers would pass to onPlay. Logs only. */
    private fun shadowPlay(extras: org.json.JSONObject) {
        try {
            val shadow = extras.optJSONObject("playShadow") ?: return
            val facts = com.servermanagerportal.mediaplayer.data.PlayRequests.factsFromJson(shadow.getJSONObject("facts"))
            val web = shadow.getJSONObject("web")
            val parts = listOf("play" to com.servermanagerportal.mediaplayer.data.PlayAction.PLAY, "startOver" to com.servermanagerportal.mediaplayer.data.PlayAction.START_OVER, "shuffle" to com.servermanagerportal.mediaplayer.data.PlayAction.SHUFFLE)
            val diffs = parts.mapNotNull { (key, action) ->
                val k = com.servermanagerportal.mediaplayer.data.PlayRequests.resolve(facts, action)
                val w = com.servermanagerportal.mediaplayer.data.PlayRequests.decisionFromJson(web.getJSONObject(key))
                com.servermanagerportal.mediaplayer.data.PlayRequests.diff(k, w)?.let { "$key: $it" }
            }
            android.util.Log.i("PlayShadow", if (diffs.isEmpty()) "same item=${facts.itemKey} ${facts.itemType} versions=${facts.versionCount}" else "DIFF item=${facts.itemKey} ${diffs.joinToString("; ")}")
        } catch (e: Exception) {
            android.util.Log.w("PlayShadow", "failed: ${e.message}")
        }
    }

    /** Debug entry for native navigation (stage 5): {ratingKey, serverId?} shows that movie / show page with no web page involved. */
    /** Debug: `{on}` turns on opening Home cards in the native navigator. */
    @PluginMethod
    fun navEnable(call: PluginCall) {
        NativeNavigator.appContext = context.applicationContext
        NativeNavigator.homeHook = call.getBoolean("on", true) == true
        call.resolve()
    }

    /** Debug: `{on}` turns on opening phone Home / Library cards in the native phone navigator. */
    @PluginMethod
    fun phoneNavEnable(call: PluginCall) {
        PhoneNavigator.enable(context, call.getBoolean("on", true) == true)
        call.resolve()
    }

    /** Debug: `{ratingKey, serverId?}` draws that title in the native phone navigator. */
    @PluginMethod
    fun phoneNavOpen(call: PluginCall) {
        val key = call.getString("ratingKey", "") ?: ""
        val server = call.getString("serverId")?.ifEmpty { null }
        val ctx = context
        PhoneNavigator.enable(ctx, true)
        Thread { try { call.resolve(JSObject().put("shown", PhoneNavigator.open(ctx, key, server))) } catch (e: Exception) { call.reject(e.message ?: "phoneNavOpen failed") } }.start()
    }

    /** {ratingKey, serverId?} -> {data}: the phone title page's text data from Kotlin's own loads (shadow check against the page). */
    @PluginMethod
    fun phoneTitleData(call: PluginCall) {
        val key = call.getString("ratingKey", "") ?: ""
        val server = call.getString("serverId")?.ifEmpty { null }
        val ctx = context
        Thread {
            try {
                val data = NativeItemExtras.phoneData(ctx, key, server)
                call.resolve(JSObject().put("data", if (data == null) null else JSObject(data.toString())))
            } catch (e: Exception) {
                call.reject(e.message ?: "phoneTitleData failed")
            }
        }.start()
    }

    /** {names} -> {icons}: the phone title page's icons drawn by Kotlin (base64 PNG per name), for the on-device comparison with the web's. */
    @PluginMethod
    fun phoneIcons(call: PluginCall) {
        val icons = PhoneTitleIcons()
        val out = JSObject()
        val names = call.getArray("names")
        for (i in 0 until (names?.length() ?: 0)) { val n = names!!.getString(i); out.put(n, icons.get(n)) }
        call.resolve(JSObject().put("icons", out))
    }

    @PluginMethod
    fun navOpen(call: PluginCall) {
        val key = call.getString("ratingKey", "") ?: ""
        val server = call.getString("serverId")?.ifEmpty { null }
        val ctx = context
        val epoch0 = NativeNavigator.epoch
        Thread {
            try {
                val from = call.getString("from") ?: ""
                val shown = if (from.isNotEmpty()) NativeNavigator.openFromScreen(ctx, key, server, from) else NativeNavigator.openProgressive(ctx, key, server)
                call.resolve(JSObject().put("shown", shown))
            } catch (e: Exception) {
                val from = call.getString("from") ?: ""
                if (NativeNavigator.epoch == epoch0) NativeNavigator.failPanel { retryNavOpen(ctx, key, server, from) }
                call.reject(e.message ?: "navOpen failed")
            }
        }.start()
    }

    /** The failed panel's Retry: open the title again the same way, and show the panel again if it fails again. */
    private fun retryNavOpen(ctx: android.content.Context, key: String, server: String?, from: String) {
        val epoch0 = NativeNavigator.epoch
        Thread {
            try {
                if (from.isNotEmpty()) NativeNavigator.openFromScreen(ctx, key, server, from) else NativeNavigator.openProgressive(ctx, key, server)
                // The title is up: make sure the failed panel is not left drawn over it.
                NativeNavigator.hideFailPanel()
            } catch (_: Exception) {
                // An offline failure comes back at once: let the closing panel finish handing the remote back before the next one asks for it.
                try { Thread.sleep(700) } catch (_: InterruptedException) { }
                if (NativeNavigator.epoch == epoch0) NativeNavigator.failPanel { retryNavOpen(ctx, key, server, from) }
            }
        }.start()
    }

    /** {extras} -> {json}: the TV movie page (backdrop, identity, meta, buttons, rails) for the shared native page container. */
    @PluginMethod
    fun itemPage(call: PluginCall) {
        try {
            val extras = org.json.JSONObject(call.getString("extras") ?: "{}")
            // stage 4: when Kotlin's own action row equals the page's measured one, the native page draws Kotlin's (no rects from the hidden row)
            if (extras.optBoolean("actionRowKotlin", true)) shadowActions(extras)?.let { extras.put("actions", it).put("actionGap", 4.5) } else shadowActions(extras)
            shadowPlay(extras)
            shadowItemExtras(extras)
            extras.optJSONObject("itemShadow")?.let { f -> if (f.optBoolean("adopt")) ownBuilt[f.optString("key")]?.let { NativeItemExtras.adopt(extras, it) } }
            call.resolve(JSObject().put("json", com.servermanagerportal.mediaplayer.data.ItemPage().page(extras).toString()))
        } catch (e: Exception) {
            call.reject(e.message ?: "itemPage failed")
        }
    }

    /** {items, strings, locale, kind, accent} -> {json}: one Insights detail sheet as a page for the shared native page container. */
    @PluginMethod
    fun insightDetail(call: PluginCall) {
        try {
            val items = org.json.JSONArray(call.getString("items") ?: "[]").let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
            val strings = org.json.JSONObject(call.getString("strings") ?: "{}")
            val locale = call.getString("locale") ?: "en"
            val map = if (strings.length() > 0) strings.keys().asSequence().associateWith { strings.optString(it) }
                else com.servermanagerportal.mediaplayer.data.InsightsStrings.forDetail(com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, locale))
            val ins = com.servermanagerportal.mediaplayer.data.WatchInsights.build(items, locale = locale)
            val d = com.servermanagerportal.mediaplayer.data.InsightDetails(map, locale)
            call.resolve(JSObject().put("json", d.page(d.build(call.getString("kind") ?: "", ins), call.getString("accent") ?: "247 198 0", org.json.JSONObject(call.getString("extras") ?: "{}")).toString()))
        } catch (e: Exception) {
            call.reject(e.message ?: "insightDetail failed")
        }
    }

    /**
     * {name, profile?, items, filmography, strings, locale, bioExpanded?, menuOpen?} (JSON strings for the objects) -> {json}: the native Person
     * page for the shared page container. Nothing is fetched: the page's own data goes in, the derivations (life facts, glance tiles,
     * biography preview, decades) and the layout come out.
     */
    @PluginMethod
    fun personPage(call: PluginCall) {
        try {
            fun list(key: String): List<org.json.JSONObject> {
                val arr = org.json.JSONArray(call.getString(key) ?: "[]")
                return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            }
            val strings = org.json.JSONObject(call.getString("strings") ?: "{}")
            // No `strings` from the page: the words come from the native string source (the page's own build of them is optional).
            val map = if (strings.length() > 0) strings.keys().asSequence().associateWith { strings.optString(it) }
                else com.servermanagerportal.mediaplayer.data.PersonStrings.forPage(com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, call.getString("locale")), call.getString("name") ?: "")
            val profile = call.getString("profile")?.takeIf { it.isNotBlank() && it != "null" }?.let { org.json.JSONObject(it) }
            val page = com.servermanagerportal.mediaplayer.data.PersonScreen().page(call.getString("name") ?: "", profile, list("items"), list("filmography"),
                map, call.getString("locale") ?: "en", call.getBoolean("bioExpanded", false) == true, call.getBoolean("menuOpen", false) == true,
                org.json.JSONObject(call.getString("extras") ?: "{}"))
            call.resolve(JSObject().put("json", page.toString()))
        } catch (e: Exception) {
            call.reject(e.message ?: "personPage failed")
        }
    }

    /**
     * {tab, settings, libraries, cwSeasonPoster?, perf?, locale?} (JSON strings for the objects) -> {json}: the rows of a TV Settings tab built from
     * the page's own draft settings (`SettingsSchema`). Used to check the native rows against the page's scan before anything is drawn from them.
     */
    @PluginMethod
    fun settingsRows(call: PluginCall) {
        try {
            val locale = call.getString("locale") ?: "en"
            val strings = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, locale)
            val draft = com.servermanagerportal.mediaplayer.data.PlayerSettingsModel.normalize(org.json.JSONObject(call.getString("settings") ?: "{}"))
            val schema = com.servermanagerportal.mediaplayer.data.SettingsSchema(draft, strings)
            val libs = org.json.JSONArray(call.getString("libraries") ?: "[]").let { a ->
                (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
                    com.servermanagerportal.mediaplayer.data.SettingsSchema.Library(o.optString("key"), o.optString("title"), o.optString("type"), o.optString("serverId"), o.optString("serverName"))
                } }
            }
            val perf = org.json.JSONObject(call.getString("perf") ?: "{}").let {
                com.servermanagerportal.mediaplayer.data.SettingsSchema.PerfFlags(it.optBoolean("overlay"), it.optBoolean("noBillboard"), it.optBoolean("noFocusFx"))
            }
            val rows = when (call.getString("tab")) {
                "home" -> schema.home(call.getBoolean("cwSeasonPoster", false) == true)
                "layout" -> schema.layout(libs)
                "playback" -> schema.playback()
                "audio" -> schema.audio()
                "titles" -> schema.titles()
                "display" -> schema.display(java.util.Locale.forLanguageTag(locale), perf)
                "screensaver" -> schema.screensaver()
                "account" -> org.json.JSONObject(call.getString("account") ?: "{}").let { o ->
                    val servers = o.optJSONArray("servers") ?: org.json.JSONArray()
                    schema.account(com.servermanagerportal.mediaplayer.data.SettingsSchema.AccountInfo(
                        o.optBoolean("showAutoSignIn"), o.optBoolean("autoSignIn"),
                        (0 until servers.length()).map { i -> servers.getJSONObject(i).let { x -> com.servermanagerportal.mediaplayer.data.SettingsSchema.Server(x.optString("id"), x.optString("name"), x.optBoolean("enabled")) } },
                        o.optBoolean("showPortal"), o.optString("portalUrl"), o.optBoolean("portalSaved"), o.optString("portalError"), o.optBoolean("joinAvailable")))
                }
                else -> { call.resolve(JSObject().put("json", "")); return }
            }
            call.resolve(JSObject().put("json", rows.toString()))
        } catch (e: Exception) {
            call.reject("settingsRows failed: ${e.message}")
        }
    }

    /**
     * {tab, rowKey, value?, settings, libraries, cwSeasonPoster?, perf?, locale?} -> {json: "{settings, cwSeasonPoster, perf?, immediate, sound?}"} (empty when the row has no action):
     * what one press on a Settings row changes, computed natively (`SettingsSchema.press`). Used to check the native draft against the page's own.
     */
    @PluginMethod
    fun settingsPress(call: PluginCall) {
        try {
            val locale = call.getString("locale") ?: "en"
            val strings = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, locale)
            val draft = com.servermanagerportal.mediaplayer.data.PlayerSettingsModel.normalize(org.json.JSONObject(call.getString("settings") ?: "{}"))
            val schema = com.servermanagerportal.mediaplayer.data.SettingsSchema(draft, strings)
            val libs = org.json.JSONArray(call.getString("libraries") ?: "[]").let { a ->
                (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
                    com.servermanagerportal.mediaplayer.data.SettingsSchema.Library(o.optString("key"), o.optString("title"), o.optString("type"), o.optString("serverId"), o.optString("serverName"))
                } }
            }
            val perf = org.json.JSONObject(call.getString("perf") ?: "{}").let {
                com.servermanagerportal.mediaplayer.data.SettingsSchema.PerfFlags(it.optBoolean("overlay"), it.optBoolean("noBillboard"), it.optBoolean("noFocusFx"))
            }
            val cw = call.getBoolean("cwSeasonPoster", false) == true
            val tab = call.getString("tab") ?: ""
            val rowKey = call.getString("rowKey") ?: ""
            val loc = java.util.Locale.forLanguageTag(locale)
            // "index": the picked option's place in the picker (the web option that was pressed), turned into its value here
            val index = call.getInt("index", -1) ?: -1
            val value = if (index >= 0) schema.choices(tab, rowKey, libs, cw, perf, loc).getOrNull(index) ?: run { call.resolve(JSObject().put("json", "")); return } else call.getString("value") ?: ""
            val patch = schema.press(tab, rowKey, value, libs, cw, perf, loc)
            if (patch == null) { call.resolve(JSObject().put("json", "")); return }
            val out = org.json.JSONObject().put("settings", patch.settings).put("cwSeasonPoster", patch.cwSeasonPoster ?: cw).put("immediate", patch.immediate)
            patch.sound?.let { out.put("sound", it) }
            // the perf meter flags live outside the draft: the page keeps those rows
            patch.perf?.let { out.put("perf", true) }
            call.resolve(JSObject().put("json", out.toString()))
        } catch (e: Exception) {
            call.reject("settingsPress failed: ${e.message}")
        }
    }

    /**
     * {title, value, hint?} -> {text} (empty `text` and `cancelled: true` when dismissed): Android's own text box and keyboard for a Settings input row
     * (weather city, portal address, relay address), so the typing happens natively instead of in the hidden web input.
     */
    @PluginMethod
    fun textPrompt(call: PluginCall) {
        val act = activity
        if (act == null) { call.reject("no activity"); return }
        val title = call.getString("title") ?: ""
        val value = call.getString("value") ?: ""
        val hint = call.getString("hint") ?: ""
        val cancel = call.getString("cancel") ?: "Cancel"
        val ok = call.getString("ok") ?: "OK"
        act.runOnUiThread {
            val input = android.widget.EditText(act)
            input.setSingleLine(true)
            input.setText(value)
            input.setSelection(value.length)
            input.hint = hint
            input.setTextColor(android.graphics.Color.WHITE)
            input.setHintTextColor(android.graphics.Color.argb(120, 255, 255, 255))
            input.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            val box = android.widget.FrameLayout(act)
            val pad = (24 * act.resources.displayMetrics.density).toInt()
            box.setPadding(pad, pad / 2, pad, 0)
            box.addView(input)
            var answered = false
            fun done(cancelled: Boolean) {
                if (answered) return
                answered = true
                call.resolve(JSObject().put("text", if (cancelled) "" else input.text.toString()).put("cancelled", cancelled))
            }
            val dlg = android.app.AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title).setView(box)
                .setPositiveButton(ok) { _, _ -> done(false) }
                .setNegativeButton(cancel) { _, _ -> done(true) }
                .setOnCancelListener { done(true) }
                .create()
            input.setOnEditorActionListener { _, _, _ -> done(false); dlg.dismiss(); true }
            dlg.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0xFF14181F.toInt()))
            dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            dlg.show()
            input.requestFocus()
        }
    }

    /**
     * {rowKey, account, locale} -> {json: "{autoSignIn?, serverIds?, clearPortal, navigate?}"} (empty when the row has no action): what a press on an Account row does
     * (`SettingsSchema.accountPress`), used to check the native logic against the page's own.
     */
    @PluginMethod
    fun settingsAccountPress(call: PluginCall) {
        try {
            val locale = call.getString("locale") ?: "en"
            val strings = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, locale)
            val schema = com.servermanagerportal.mediaplayer.data.SettingsSchema(com.servermanagerportal.mediaplayer.data.PlayerSettingsModel.defaults(), strings)
            val o = org.json.JSONObject(call.getString("account") ?: "{}")
            val servers = o.optJSONArray("servers") ?: org.json.JSONArray()
            val info = com.servermanagerportal.mediaplayer.data.SettingsSchema.AccountInfo(
                o.optBoolean("showAutoSignIn"), o.optBoolean("autoSignIn"),
                (0 until servers.length()).map { i -> servers.getJSONObject(i).let { x -> com.servermanagerportal.mediaplayer.data.SettingsSchema.Server(x.optString("id"), x.optString("name"), x.optBoolean("enabled")) } },
                o.optBoolean("showPortal"), o.optString("portalUrl"), o.optBoolean("portalSaved"), o.optString("portalError"), o.optBoolean("joinAvailable"))
            val e = schema.accountPress(info, call.getString("rowKey") ?: "")
            if (e == null) { call.resolve(JSObject().put("json", "")); return }
            val out = org.json.JSONObject().put("clearPortal", e.clearPortal)
            e.autoSignIn?.let { out.put("autoSignIn", it) }
            e.serverIds?.let { out.put("serverIds", org.json.JSONArray(it)) }
            e.navigate?.let { out.put("navigate", it) }
            call.resolve(JSObject().put("json", out.toString()))
        } catch (e: Exception) {
            call.reject("settingsAccountPress failed: ${e.message}")
        }
    }

    /**
     * {state} -> {json: "{ok, field?, error?, writes}"}: what Save would write for the page's Settings draft, worked out natively (`SettingsSave`) on an
     * in-memory copy of the stores, so the bridge can compare it with what the page really wrote. `state` carries the draft and saved player settings, the
     * direct store as it is now, the hero draft and saved values, and the two address drafts and saved values. `writes` maps each localStorage key to its new value.
     */
    @PluginMethod
    fun settingsSave(call: PluginCall) {
        try {
            call.resolve(JSObject().put("json", runSettingsSave(call, commit = false).toString()))
        } catch (e: Exception) {
            call.reject("settingsSave failed: ${e.message}")
        }
    }

    /**
     * {state} -> {json: "{ok, field?, error?, writes, committed}"}: the real Save. Same work as [settingsSave], and when the draft is valid the writes also go to the
     * stores native code reads (`SettingsCommit`), so a native screen sees the new settings at once. The caller (the page) applies the same `writes` to its own `localStorage`.
     */
    @PluginMethod
    fun settingsCommit(call: PluginCall) {
        try {
            call.resolve(JSObject().put("json", runSettingsSave(call, commit = true).toString()))
        } catch (e: Exception) {
            call.reject("settingsCommit failed: ${e.message}")
        }
    }

    private fun runSettingsSave(call: PluginCall, commit: Boolean): org.json.JSONObject {
        val st = org.json.JSONObject(call.getString("state") ?: "{}")
        val mem = object : com.servermanagerportal.mediaplayer.data.KeyValueWriter {
            val map = linkedMapOf<String, String>()
            override fun get(key: String) = map[key]
            override fun put(key: String, value: String) { map[key] = value }
            override fun remove(key: String) { map.remove(key) }
        }
        val direct = st.optString("direct")
        if (direct.isNotEmpty()) mem.put(com.servermanagerportal.mediaplayer.data.NativeSettings.DIRECT_KEY, direct)
        // The saved addresses are in the copy too, so clearing one shows up as a removal in `writes`.
        st.optString("portalSaved").takeIf { it.isNotEmpty() }?.let { mem.put(com.servermanagerportal.mediaplayer.data.SettingsSave.KEY_PORTAL, it) }
        st.optString("relaySaved").takeIf { it.isNotEmpty() }?.let { mem.put(com.servermanagerportal.mediaplayer.data.SettingsSave.KEY_RELAY, it) }
        val before = LinkedHashMap(mem.map)
        val hero = st.optJSONObject("hero") ?: org.json.JSONObject()
        val d = com.servermanagerportal.mediaplayer.data.SettingsDraft(
            st.optJSONObject("saved") ?: org.json.JSONObject(), hero.optBoolean("savedCw"), hero.optString("savedMode", "trending_week"), hero.optBoolean("savedSeasonal"),
            st.optString("portalSaved"), st.optString("relaySaved"))
        d.apply(com.servermanagerportal.mediaplayer.data.SettingsSchema.Patch(st.optJSONObject("draft") ?: org.json.JSONObject(), hero.optBoolean("cw"), null))
        d.setHeroMode(hero.optString("mode", "trending_week")); d.setHeroSeasonalOnly(hero.optBoolean("seasonal"))
        d.portalUrl = st.optString("portal"); d.wtRelayUrl = st.optString("relay")
        val r = com.servermanagerportal.mediaplayer.data.SettingsSave(mem, "").save(d)
        val writes = org.json.JSONObject()
        mem.map.forEach { (k, v) -> if (before[k] != v) writes.put(k, v) }
        before.keys.filter { it !in mem.map }.forEach { writes.put(it, org.json.JSONObject.NULL) }
        var committed = 0
        if (commit && r.ok) {
            val asMap = linkedMapOf<String, String?>()
            writes.keys().forEach { k -> asMap[k] = if (writes.isNull(k)) null else writes.getString(k) }
            committed = com.servermanagerportal.mediaplayer.data.SettingsCommit.apply(com.servermanagerportal.mediaplayer.data.CapacitorPrefs(context), asMap).size
        }
        return org.json.JSONObject().put("ok", r.ok).put("field", r.field).put("error", r.error).put("writes", writes).put("committed", committed)
    }

    /** {menuOpen?: bool, title?: string, state?: 'loading' | 'empty' | 'failed', message?: string, retry?: string} -> {json: "{count, cards, layout, vw}"}: the native Watchlist screen's cards and layout, from Plex and the native settings only. */
    @PluginMethod
    fun watchlistCards(call: PluginCall) {
        Thread {
            try {
                val state = MirroredPlexState(CapacitorPrefs(context))
                val transport = HttpUrlTransport()
                val activity = com.servermanagerportal.mediaplayer.data.ActivityPages(PlexClient(state, transport), state, transport,
                    accountToken = { state.sessionToken().ifEmpty { state.ownerToken() } })
                val settings = NativeSettings(CapacitorPrefs(context))
                // source "playlists": the Playlists page (same grid and states; no new-season notes under its cards).
                val playlists = call.getString("source") == "playlists"
                val screen = if (playlists) {
                    val lists = com.servermanagerportal.mediaplayer.data.Playlists(PlexClient(state, transport), state)
                    com.servermanagerportal.mediaplayer.data.WatchlistScreen(lists::list, { settings.player().put("showNewSeasonBadge", false) })
                } else com.servermanagerportal.mediaplayer.data.WatchlistScreen(activity::watchlist, settings::player)
                val menuOpen = call.getBoolean("menuOpen", false) == true
                val title = call.getString("title") ?: "Watchlist"
                // A screen with the two-line heading (Collection, Studio): "eyebrow" switches to its own states.
                val eyebrow = call.getString("eyebrow")
                if (eyebrow != null) {
                    val headed = com.servermanagerportal.mediaplayer.data.CollectionScreen({ _, _ -> org.json.JSONObject() }, settings::player)
                    call.resolve(JSObject().put("json", headed.state(call.getString("state") ?: "loading", title, eyebrow, call.getString("message") ?: "",
                        call.getString("retry") ?: "Retry", menuOpen).toString()))
                    return@Thread
                }
                // state "loading": the heading and the placeholder boxes, nothing fetched (answers at once)
                val message = call.getString("message") ?: ""
                val out = when (call.getString("state")) {
                    "loading" -> screen.loading(menuOpen, title)
                    "empty" -> screen.empty(menuOpen, title, message.ifEmpty { "Your watchlist is empty" })
                    "failed" -> screen.failed(message.ifEmpty { "Could not load" }, call.getString("retry") ?: "Retry", menuOpen)
                    else -> screen.load(menuOpen, title, message.ifEmpty { "Your watchlist is empty" })
                }
                call.resolve(JSObject().put("json", out.toString()))
            } catch (e: Exception) {
                call.reject(e.message ?: "watchlist failed")
            }
        }.start()
    }

    /** {ratingKey, sectionKey?, menuOpen?, eyebrow?, title?} -> {json: "{count, cards, title, layout, layouts, vw}"}: the native Collection page's heading, cards and layout. */
    @PluginMethod
    fun collectionCards(call: PluginCall) {
        Thread {
            try {
                val state = MirroredPlexState(CapacitorPrefs(context))
                val transport = HttpUrlTransport()
                val pages = com.servermanagerportal.mediaplayer.data.LibraryPages(PlexClient(state, transport), state)
                val settings = NativeSettings(CapacitorPrefs(context))
                val screen = com.servermanagerportal.mediaplayer.data.CollectionScreen(pages::collection, settings::player)
                if (call.getBoolean("playlist", false) == true) {
                    // A playlist: its items from the primary server, named from the playlists list (the item route answers "Playlist").
                    val lists = com.servermanagerportal.mediaplayer.data.Playlists(PlexClient(state, transport), state)
                    val key = call.getString("ratingKey") ?: ""
                    val name = com.servermanagerportal.mediaplayer.data.Js.list(lists.list().opt("items")).firstOrNull { com.servermanagerportal.mediaplayer.data.Js.str(it.opt("ratingKey")) == key }
                        ?.let { com.servermanagerportal.mediaplayer.data.Js.str(it.opt("title")) }.orEmpty().ifEmpty { call.getString("title") ?: "Playlist" }
                    val rows = com.servermanagerportal.mediaplayer.data.Js.list(lists.playlist(key).opt("children"))
                    call.resolve(JSObject().put("json", screen.fromItems(rows, name, call.getString("eyebrow") ?: "Playlists", call.getBoolean("menuOpen", false) == true).toString()))
                    return@Thread
                }
                val out = screen.load(call.getString("ratingKey") ?: "", call.getString("sectionKey") ?: "", call.getBoolean("menuOpen", false) == true,
                    call.getString("eyebrow") ?: "Collections", call.getString("title") ?: "Collections")
                call.resolve(JSObject().put("json", out.toString()))
            } catch (e: Exception) {
                call.reject(e.message ?: "collection failed")
            }
        }.start()
    }

    /** {studioKey, name?, sectionKey?, mediaType?, alts?, eyebrow?, menuOpen?} -> {json}: the native Studio / Network page's heading, cards and layout. */
    @PluginMethod
    fun studioCards(call: PluginCall) {
        Thread {
            try {
                val state = MirroredPlexState(CapacitorPrefs(context))
                val transport = HttpUrlTransport()
                val pages = com.servermanagerportal.mediaplayer.data.LibraryPages(PlexClient(state, transport), state)
                val settings = NativeSettings(CapacitorPrefs(context))
                val screen = com.servermanagerportal.mediaplayer.data.StudioScreen(pages::studio, settings::player)
                val alts = call.getArray("alts")?.toList<Any?>()?.map { it.toString() } ?: emptyList()
                val out = screen.load(call.getString("studioKey") ?: "", call.getString("name") ?: "", call.getString("sectionKey") ?: "",
                    call.getString("mediaType") ?: "", alts, call.getString("eyebrow") ?: "Studio", call.getBoolean("menuOpen", false) == true)
                call.resolve(JSObject().put("json", out.toString()))
            } catch (e: Exception) {
                call.reject(e.message ?: "studio failed")
            }
        }.start()
    }

    /** {libraryKey, state?, patch?, action?} -> {state}: the native browse state of a library (sort, filters, switches, media); `state` replaces it, `patch` merges into it, neither reads it. */
    @PluginMethod
    fun libraryState(call: PluginCall) {
        val key = call.getString("libraryKey") ?: ""
        call.getObject("state")?.let { com.servermanagerportal.mediaplayer.data.LibraryStates.put(key, it) }
        // {action: {kind: pick|toggle|sort|clear, id?, value?}}: a pick in the Sort / Filters sheet, applied by LibraryFilterLogic to the stored state.
        call.getObject("action")?.let { act -> com.servermanagerportal.mediaplayer.data.LibraryStates.put(key, com.servermanagerportal.mediaplayer.data.LibraryFilterLogic.apply(com.servermanagerportal.mediaplayer.data.LibraryStates.get(key) ?: org.json.JSONObject(), org.json.JSONObject(act.toString()))) }
        call.getObject("patch")?.let { com.servermanagerportal.mediaplayer.data.LibraryStates.patch(key, it) }
        call.resolve(JSObject().put("state", com.servermanagerportal.mediaplayer.data.LibraryStates.get(key)?.toString() ?: "null"))
    }

    /** {libraryKey, query: {start, size, ...}, state?: browse state, letter?, playOne?, playMany?} -> {json: "{title, type, total, offset, count, square, cards}"}: one window of a library's Browse grid as native cards (stage 1 of the native Library). */
    @PluginMethod
    fun libraryCards(call: PluginCall) {
        Thread {
            try {
                val state = MirroredPlexState(CapacitorPrefs(context))
                val transport = HttpUrlTransport()
                val browse = com.servermanagerportal.mediaplayer.data.LibraryBrowse(PlexClient(state, transport), state)
                val settings = NativeSettings(CapacitorPrefs(context))
                val one = call.getString("playOne") ?: "{count} play"
                val many = call.getString("playMany") ?: "{count} plays"
                val screen = com.servermanagerportal.mediaplayer.data.LibraryScreen(browse::browse, settings::player, posterSize = { settings.posterSize() },
                    playCount = { n -> (if (n == 1) one else many).replace("{count}", n.toString()) })
                val q = call.getObject("query") ?: JSObject()
                val query = HashMap<String, String>()
                // {state} = the page's browse state, turned into the query here; {query} is the old ready-made form.
                call.getObject("state")?.let { query.putAll(com.servermanagerportal.mediaplayer.data.LibraryQueryState.query(it, call.getString("letter") ?: "")) }
                for (k in q.keys()) query[k] = q.optString(k)
                call.resolve(JSObject().put("json", screen.page(call.getString("libraryKey") ?: "", query, call.getObject("grid")).toString()))
            } catch (e: Exception) {
                call.reject(e.message ?: "library failed")
            }
        }.start()
    }

    /**
     * {path, method?, query?, body?, groups?: string[], searchExcluded?: string[]} -> {handled:true, json} when Kotlin
     * owns the route, {handled:false} when the caller should use its own client (route not ported, or its group is off).
     * A Plex error rejects with Plex's own message.
     */
    @PluginMethod
    fun route(call: PluginCall) {
        Thread {
            try {
                val state = MirroredPlexState(CapacitorPrefs(context))
                val transport = HttpUrlTransport()
                val groups = call.getArray("groups")?.toList<Any?>()?.map { it.toString() }?.toSet() ?: emptySet()
                val excluded = call.getArray("searchExcluded")?.toList<Any?>()?.map { it.toString() }?.toSet() ?: emptySet()
                val routes = PlexRoutes(PlexClient(state, transport), state, transport, HttpUrlSender(), HttpUrlBodySender(), HttpUrlPoster(),
                    PlexRoutes.PlexTokens(state::sessionToken, state::ownerToken, state::homeUserId, state::portalUrl), { excluded }, NativeSettings(CapacitorPrefs(context)), CapacitorPrefs(context))
                val body = call.getObject("body")?.let { JSONObject(it.toString()) } ?: JSONObject()
                val result = routes.handle(call.getString("path", "") ?: "", call.getString("method", "GET") ?: "GET", call.getString("query", "") ?: "", body, groups,
                    call.getObject("context")?.let { JSONObject(it.toString()) } ?: JSONObject())
                call.resolve(if (result == null) JSObject().put("handled", false) else JSObject().put("handled", true).put("json", result.toString()))
            } catch (e: Exception) {
                call.reject(e.message ?: "route failed")
            }
        }.start()
    }

    /**
     * Starts playback of a title straight from Kotlin (experimental, see [PlayerLauncher]): `{ratingKey, serverId?, offsetMs?}`.
     * Nothing is sent to Plex by the call itself beyond what opening the player does: stream decision, then the player's own timeline.
     */
    @PluginMethod
    fun playTitle(call: PluginCall) {
        val key = call.getString("ratingKey", "") ?: ""
        if (key.isEmpty()) { call.reject("ratingKey is required"); return }
        val serverId = call.getString("serverId")
        val offset = (call.data.opt("offsetMs") as? Number)?.toLong()
        val queue = call.getArray("queue")?.toList<Any?>()?.map { it.toString() }?.filter { it.isNotEmpty() }
        android.util.Log.d("PlayTitle", "key=$key queue=${queue?.size ?: 0} mediaIndex=${call.getInt("mediaIndex")} offset=$offset")
        // A song while a native song is already playing (even minimised): swap to it inside that player.
        val running = PlayerBridge.get().activity()
        if (running != null && running.isNativeMusicSession) {
            running.runOnUiThread { running.swapToSong(key, queue?.let { org.json.JSONArray(it).toString() }) }
            call.resolve(JSObject().put("started", true))
            return
        }
        Thread {
            try {
                // No chooser: the page asks the version and resume questions with its own sheets and sends the answers.
                val intent = PlayerLauncher.intent(context, key, serverId, offset, null, true, false, queue,
                    PlayerLauncher.Picks(call.getInt("mediaIndex"), call.getString("audioStreamId"), call.getString("subtitleStreamId")))
                if (intent == null) { call.reject("This title cannot be played natively"); return@Thread }
                activity.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    activity.startActivity(intent)
                    PlayerLauncher.prefetchRelated(context, intent)
                    activity.overridePendingTransition(0, 0)
                    call.resolve(JSObject().put("started", true))
                }
            } catch (e: Exception) {
                call.reject(e.message ?: "play failed")
            }
        }.start()
    }

    /**
     * The page's whole Play entry in Kotlin (`playItem` + `startPlayback`): `{item, opts}` in the page's own shapes. Queue, resume and version
     * questions, cinema trailers and the music swap are answered here (`PlayEntry`); `{started:true}` when the player opened or the person closed a
     * question, `{started:false}` for what stays the page's (a playlist, Live TV, Watch Together, a download).
     */
    @PluginMethod
    fun playEntry(call: PluginCall) {
        val item = call.getObject("item")
        if (item == null) { call.reject("item is required"); return }
        val opts = call.getObject("opts") ?: JSObject()
        val running = PlayerBridge.get().activity()
        Thread {
            try {
                val plan = PlayEntry.plan(context, org.json.JSONObject(item.toString()), org.json.JSONObject(opts.toString()), running != null && running.isNativeMusicSession)
                when (plan.result) {
                    PlayEntry.Result.WEB -> call.resolve(JSObject().put("started", false))
                    PlayEntry.Result.CANCELLED -> call.resolve(JSObject().put("started", true).put("cancelled", true))
                    PlayEntry.Result.STARTED -> {
                        if (plan.swapKey != null && running != null) {
                            running.runOnUiThread { running.swapToSong(plan.swapKey, plan.swapQueue?.let { org.json.JSONArray(it).toString() }) }
                            call.resolve(JSObject().put("started", true))
                        } else activity.runOnUiThread {
                            PlayerBridge.get().setPlayerForeground(true)
                            activity.startActivity(plan.intent)
                            PlayerLauncher.prefetchRelated(context, plan.intent!!)
                            activity.overridePendingTransition(0, 0)
                            call.resolve(JSObject().put("started", true))
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("PlayEntry", "play entry failed: ${e.message}")
                call.resolve(JSObject().put("started", false))
            }
        }.start()
    }

    /** Tunes a Live TV channel (or the channel of a programme card) and opens the native player on it. Experimental, with `playTitle`. */
    @PluginMethod
    fun playLive(call: PluginCall) {
        val item = call.getObject("item")
        if (item == null) { call.reject("item is required"); return }
        Thread {
            try {
                val intent = PlayerLauncher.liveIntent(context, org.json.JSONObject(item.toString()))
                if (intent == null) { call.reject("This channel cannot be tuned natively"); return@Thread }
                activity.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    activity.startActivity(intent)
                    activity.overridePendingTransition(0, 0)
                    call.resolve(JSObject().put("started", true))
                }
            } catch (e: Exception) {
                call.reject(e.message ?: "tune failed")
            }
        }.start()
    }
}

/** The resume and version questions as plain Android dialogs (the page's styled sheets come with the native Play buttons). */
private class DialogChooser(private val activity: android.app.Activity) : PlayerLauncher.Chooser {
    private fun ask(build: (android.app.AlertDialog.Builder, (Int) -> Unit) -> Unit): Int {
        val latch = java.util.concurrent.CountDownLatch(1)
        var answer = -1
        activity.runOnUiThread {
            val builder = android.app.AlertDialog.Builder(activity)
            build(builder) { answer = it; latch.countDown() }
        }
        latch.await()
        return answer
    }

    override fun resume(title: String, offsetMs: Long, durationMs: Long): Int = ask { b, done ->
        b.setTitle(title).setMessage("Resume from ${PlayerLauncher.clock(offsetMs)}?")
            .setPositiveButton("Resume") { _, _ -> done(0) }
            .setNegativeButton("Start over") { _, _ -> done(1) }
            .setNeutralButton("Close") { _, _ -> done(-1) }
            .setOnCancelListener { done(-1) }.show()
    }

    override fun version(title: String, labels: List<String>): Int = ask { b, done ->
        b.setTitle(title).setItems(labels.toTypedArray()) { _, i -> done(i) }.setOnCancelListener { done(-1) }.show()
    }
}
