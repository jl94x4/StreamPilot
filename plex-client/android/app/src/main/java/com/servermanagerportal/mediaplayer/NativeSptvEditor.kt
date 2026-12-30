package com.servermanagerportal.mediaplayer

import android.app.Activity
import com.servermanagerportal.mediaplayer.sptv.Choice
import com.servermanagerportal.mediaplayer.sptv.Days
import com.servermanagerportal.mediaplayer.sptv.Daypart
import com.servermanagerportal.mediaplayer.sptv.Draft
import com.servermanagerportal.mediaplayer.sptv.Pin
import com.servermanagerportal.mediaplayer.sptv.Library
import com.servermanagerportal.mediaplayer.sptv.Order
import com.servermanagerportal.mediaplayer.sptv.PickMode
import com.servermanagerportal.mediaplayer.sptv.SourceKind
import com.servermanagerportal.mediaplayer.sptv.SourceRef
import com.servermanagerportal.mediaplayer.sptv.SptvController
import com.servermanagerportal.mediaplayer.NativeSptvUi.Option
import com.servermanagerportal.mediaplayer.sptv.SptvEditor

/**
 * Making and changing SPTV channels with the remote only: short lists to pick from (the app's own list dialog, like the IPTV menus), one
 * question at a time, and a review screen to change anything before saving. All Plex reading runs on a worker with a "Working" box that
 * Back or Cancel closes.
 */
object NativeSptvEditor {
    private fun ui(a: Activity, f: () -> Unit) = a.runOnUiThread { if (!a.isFinishing) f() }

    /** Runs [task] on a worker behind a busy box; [then] gets its answer on the UI thread (null when it failed, nothing when cancelled). */
    private fun <T> work(a: Activity, title: String, text: String, task: () -> T?, then: (T?) -> Unit) {
        var cancelled = false
        val box = NativeSptvUi.busy(a, KICK, title, text) { cancelled = true }
        Thread {
            val r = try { task() } catch (e: Exception) { android.util.Log.w("SptvEditor", "$title failed: ${SpLog.msg(e)}"); null }
            ui(a) { if (!cancelled) { box.dismiss(); then(r) } }
        }.start()
    }

    private fun toast(a: Activity, text: String) = AppToast.show(a, text, false)

    /** The small gold label on every screen: "New channel" while making one, "Edit channel" while changing one. */
    private var KICK = "New channel"

    private fun pick(a: Activity, title: String, labels: List<String>, onPick: (Int) -> Unit) =
        NativeSptvUi.screen(a, KICK, title, "", labels.map { Option(it) }, 0, 56f, onPick = onPick)

    private fun ask(a: Activity, title: String, current: String, numeric: Boolean, done: (String) -> Unit) =
        NativeSptvUi.ask(a, KICK, title, if (numeric) "Use a number from 1 up." else "", current, numeric, done)

    /** The short name and one line about each way a channel can play, shown on the review screen and in the picker. */
    private fun orderInfo(o: Order, films: Boolean): Pair<String, String> = when (o) {
        Order.SEQ_RANDOM_START -> "In order, random start" to "Jumps in at a random episode, then carries on in order."
        Order.SEQ_FROM_START -> "In order, from the start" to "Starts at the first episode and works through."
        Order.SEQ_FROM_UNWATCHED -> "In order, unwatched first" to "Starts at the first episode you have not watched."
        Order.SHUFFLE_BAG -> "Shuffle, no repeats" to "Random ${if (films) "films" else "episodes"}; nothing repeats until it has all played."
        Order.RANDOM -> "Fully random" to "Random picks; repeats can happen."
        Order.NEWEST_FIRST -> "Newest first" to "The most recently added films come first."
        Order.OLDEST_FIRST -> "Oldest first" to "The oldest additions come first."
        Order.RELEASE_NEWEST -> "Newest release first" to "Films in order of release, newest first."
        Order.RELEASE_OLDEST -> "Oldest release first" to "Films in order of release, oldest first."
        Order.ALPHABETICAL -> "A to Z" to "Films by title."
        Order.BEST_RATED -> "Best rated first" to "Highest audience rating first."
        Order.LATEST_SEASON_FIRST -> "Latest season first" to "Starts with the newest season; each season plays in order."
        Order.SEASONS_SHUFFLED -> "Seasons shuffled" to "Seasons come in a random order; each plays in order."
        Order.SHORTEST_FIRST -> "Shortest first" to "The shortest films come first."
    }

    // ---- picking things from Plex ----

    private fun pickLibrary(a: Activity, type: String, onPick: (Library) -> Unit) {
        work(a, "Your libraries", "Looking", { SptvController.browser(a.applicationContext).libraries(SptvController.servers(a.applicationContext)).filter { it.type == type } }) { libs ->
            when {
                libs == null -> toast(a, "Could not reach your server.")
                libs.isEmpty() -> toast(a, if (type == "show") "No TV libraries found." else "No film libraries found.")
                libs.size == 1 -> onPick(libs[0])
                else -> NativeSptvUi.screen(a, KICK, if (type == "show") "Which TV library?" else "Which film library?", "Pick where to look.", libs.map { Option(it.title, it.serverName) }, 0, 56f) { onPick(libs[it]) }
            }
        }
    }

    /** Asks for words to search for, finds shows and lets one be picked. */
    private fun pickShow(a: Activity, onPick: (SourceRef) -> Unit) {
        NativeSptvUi.ask(a, KICK, "Search for a show", "Type part of its name.", "", false) { q ->
            if (q.isBlank()) return@ask
            val servers = SptvController.servers(a.applicationContext)
            work(a, "Searching", q, { SptvController.browser(a.applicationContext).searchShows(servers.map { it.first }, q) }) { shows ->
                when {
                    shows == null -> toast(a, "The search failed.")
                    shows.isEmpty() -> { toast(a, "No shows found for \"$q\"."); pickShow(a, onPick) }
                    else -> NativeSptvUi.screen(a, KICK, "Pick the show", "Found for \"$q\".", shows.map { s -> Option(s.title, if (servers.size > 1) servers.firstOrNull { it.first == s.serverId }?.second.orEmpty() else "", thumb = SptvController.poster(a.applicationContext, s)) }, 0, 56f) { onPick(shows[it]) }
                }
            }
        }
    }

    /** The shows behind a filter or a collection, up to [SptvEditor.MAX_SHOWS]. */
    private fun expand(a: Activity, ref: SourceRef, name: String, random: Boolean, onDone: (String, List<SourceRef>) -> Unit) {
        work(a, "Finding shows", name, { SptvController.browser(a.applicationContext).showsFor(ref, SptvEditor.MAX_SHOWS, System.nanoTime(), random) }) { shows ->
            when {
                shows == null -> toast(a, "Could not read the shows.")
                shows.isEmpty() -> toast(a, "Nothing matched.")
                else -> onDone(name, shows)
            }
        }
    }

    private fun pickChoice(a: Activity, lib: Library, genres: Boolean, onPick: (Choice) -> Unit) {
        work(a, if (genres) "Genres" else "Collections", lib.title, {
            val b = SptvController.browser(a.applicationContext); if (genres) b.genres(lib) else b.collections(lib)
        }) { list ->
            when {
                list == null -> toast(a, "Could not reach your server.")
                list.isEmpty() -> toast(a, if (genres) "No genres in that library." else "No collections in that library.")
                else -> NativeSptvUi.screen(a, KICK, if (genres) "Which genre?" else "Which collection?", lib.title, list.map { Option(it.title) }, 0, 56f) { onPick(list[it]) }
            }
        }
    }

    private fun pickCertificate(a: Activity, lib: Library, onPick: (Choice) -> Unit) {
        work(a, "Age ratings", lib.title, { SptvController.browser(a.applicationContext).certificates(lib) }) { list ->
            when {
                list == null -> toast(a, "Could not reach your server.")
                list.isEmpty() -> toast(a, "No age ratings in that library.")
                else -> NativeSptvUi.screen(a, KICK, "Which age rating?", lib.title, list.map { Option(it.title) }, 0, 56f) { i -> onPick(list[i]) }
            }
        }
    }

    /** A library holds thousands of studios: type part of a name, then pick from what matches. */
    private fun pickStudio(a: Activity, lib: Library, onPick: (Choice) -> Unit) {
        NativeSptvUi.ask(a, KICK, "Which studio or network?", "Type part of its name, like \"warner\" or \"hbo\".", "", false) { q ->
            if (q.isBlank()) return@ask
            work(a, "Studios", q, { SptvController.browser(a.applicationContext).studios(lib) }) { list ->
                val found = list?.filter { it.title.contains(q, ignoreCase = true) }?.sortedBy { it.title.lowercase() }?.take(40)
                when {
                    list == null -> toast(a, "Could not reach your server.")
                    found.isNullOrEmpty() -> { toast(a, "No studio matches \"$q\"."); pickStudio(a, lib, onPick) }
                    else -> NativeSptvUi.screen(a, KICK, "Pick one", "Matching \"$q\" in ${lib.title}.", found.map { Option(it.title) }, 0, 56f) { n -> onPick(found[n]) }
                }
            }
        }
    }

    /** About how many films the pool being made holds (null for shows). */
    private var poolCount: Int? = null

    // ---- making a channel ----

    /** The first screen: where to start. Ends in the review screen, then a saved channel. */
    fun create(a: Activity, done: () -> Unit) {
        KICK = "New channel"
        val opts = listOf(
            Option("One show on repeat", "Pick a show and it plays on a loop, in order."),
            Option("Several shows I pick", "Mix your favourites into one channel."),
            Option("A mix of shows", "By genre, rating, decade or what is new."),
            Option("Shows from a collection", "Everything in one of your Plex collections."),
            Option("A playlist", "A Plex playlist, played in its own order."),
            Option("Movie night", "Films only: by genre, rating, decade, length and more."),
            Option("Make channels for me", "One channel for each genre or decade. You check the list first."),
            Option("Sync with another device", "Share your channels with your phone or TV on the same Wi-Fi."),
        ) + (SptvController.store(a.applicationContext).channels().count { it.hidden }.takeIf { it > 0 }?.let { listOf(Option("Hidden channels", "$it hidden. Bring one back.")) } ?: emptyList())
        NativeSptvUi.screen(a, "SPTV", "Make a channel", "Your own TV channel, built from your library. Where should it start?", opts, 0, 64f) { i ->
            when (i) {
                0 -> pickShow(a) { s -> next(a, s.title, listOf(s), done) }
                1 -> several(a, emptyList(), done)
                2 -> pickLibrary(a, "show") { lib -> showMix(a, lib, done) }
                3 -> pickLibrary(a, "show") { lib -> pickChoice(a, lib, false) { c ->
                    expand(a, SourceRef(SourceKind.COLLECTION, lib.serverId, c.key, c.title), c.title, true) { n, s -> next(a, n, s, done) } } }
                4 -> playlist(a, done)
                5 -> movies(a, done)
                6 -> autoChannels(a, done)
                7 -> NativeSptvSyncUi.open(a, done)
                8 -> hiddenChannels(a, done)
            }
        }
    }

    private fun hiddenChannels(a: Activity, done: () -> Unit) {
        val c = a.applicationContext
        val hidden = SptvController.store(c).channels().filter { it.hidden }.sortedBy { it.number }
        if (hidden.isEmpty()) { done(); return }
        NativeSptvUi.screen(a, KICK, "Hidden channels", "Pick one to show in the guide again.", hidden.map { Option(it.name, "Channel ${it.number}") }, 0, 56f) { i ->
            SptvController.setFlags(c, hidden[i].id, hidden = false); toast(a, "${hidden[i].name} is back."); done()
        }
    }

    /** One channel per genre or decade of a library. Shows the list first; nothing is made until it is confirmed. */
    private fun autoChannels(a: Activity, done: () -> Unit) {
        NativeSptvUi.screen(a, KICK, "Make channels for me", "What should the channels be made from?", listOf(Option("My TV shows", "Each channel plays shows of one kind."), Option("My films", "Each channel plays films of one kind.")), 0, 56f) { t ->
            val type = if (t == 0) "show" else "movie"
            pickLibrary(a, type) { lib ->
                NativeSptvUi.screen(a, KICK, "One channel for each...", lib.title, listOf(Option("Genre", "Comedy, Crime, Drama and so on."), Option("Decade", "The 80s, the 90s and so on.")), 0, 56f) { g ->
                    work(a, "Looking", lib.title, { if (g == 0) SptvController.browser(a.applicationContext).genres(lib) else emptyList() }) { found ->
                        val list = if (found == null) emptyList() else if (g == 0) SptvEditor.autoGenres(found).map { it.title to SptvEditor.filterQuery(it.key, false, null) }
                            else SptvEditor.decades(thisYear).map { SptvEditor.decadeLabel(it) to SptvEditor.decadeQuery(it) }
                        if (list.isEmpty()) { toast(a, "Nothing to make channels from."); return@work }
                                                val names = list.joinToString(", ") { it.first }
                        val head = if (list.size > 10) "That makes ${list.size} channels" else "${list.size} channel${if (list.size == 1) "" else "s"}"
                        NativeSptvUi.screen(a, KICK, head, names + ". Empty ones are skipped. You can edit or remove any later.",
                            listOf(Option("Make them", "Adds them to SPTV.", primary = true), Option("Cancel")), 1, 56f) { ok ->
                            if (ok == 0) makeAuto(a, lib, type, list, done)
                        }
                    }
                }
            }
        }
    }

    private fun makeAuto(a: Activity, lib: Library, type: String, groups: List<Pair<String, String>>, done: () -> Unit) {
        val c = a.applicationContext
        work(a, "Making channels", "${groups.size} to make", {
            val browser = SptvController.browser(c)
            var made = 0
            for ((label, query) in groups) {
                val name = label + if (type == "show") " shows" else " films"
                val ref = SourceRef(SourceKind.MOVIE_FILTER, lib.serverId, lib.key, name, query)
                val sources = if (type == "show") browser.showsFor(ref, SptvEditor.MAX_SHOWS, System.nanoTime(), true).orEmpty()
                    else if ((browser.count(ref, false) ?: 0) > 0) listOf(ref) else emptyList()
                if (sources.isEmpty()) continue
                val number = SptvEditor.nextNumber(SptvController.store(c).channels())
                val draft = Draft(name, number, sources, SptvEditor.defaultOrder(type != "show"))
                SptvController.saveChannel(c, SptvEditor.channel(draft, "c" + System.currentTimeMillis().toString(36) + made, System.nanoTime()), false)
                made++
            }
            made
        }) { n ->
            toast(a, if (n == null || n == 0) "No channels were made." else "$n channel${if (n == 1) "" else "s"} made.")
            done()
        }
    }

    /** A Plex playlist as one source: pick the server when there is more than one, then the playlist. */
    private fun playlist(a: Activity, done: () -> Unit) {
        val servers = SptvController.servers(a.applicationContext)
        fun lists(serverId: String) = work(a, "Playlists", "", { SptvController.browser(a.applicationContext).playlists(serverId) }) { list ->
            when {
                list == null -> toast(a, "Could not reach your server.")
                list.isEmpty() -> toast(a, "No video playlists on that server.")
                else -> NativeSptvUi.screen(a, KICK, "Which playlist?", servers.firstOrNull { it.first == serverId }?.second.orEmpty(), list.map { Option(it.title) }, 0, 56f) { i ->
                    next(a, list[i].title, listOf(SourceRef(SourceKind.PLAYLIST, serverId, list[i].key, list[i].title)), done)
                }
            }
        }
        when {
            servers.isEmpty() -> toast(a, "No server is set up.")
            servers.size == 1 -> lists(servers[0].first)
            else -> NativeSptvUi.screen(a, KICK, "Which server?", "", servers.map { Option(it.second) }, 0, 56f) { lists(servers[it].first) }
        }
    }

    private val thisYear get() = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)

    private fun pickDecade(a: Activity, what: String, onPick: (Int) -> Unit) {
        val d = SptvEditor.decades(thisYear)
        NativeSptvUi.screen(a, KICK, "Which decade?", "Made in the $what of...", d.map { Option(SptvEditor.decadeLabel(it)) }, 0, 56f) { onPick(d[it]) }
    }

    /** A mix of shows from a library: ready-made filters, a genre or a decade. Up to 30 shows are picked for the channel. */
    private fun showMix(a: Activity, lib: Library, done: () -> Unit) {
        val presets = SptvEditor.showPresets()
        fun make(name: String, query: String, random: Boolean) =
            expand(a, SourceRef(SourceKind.MOVIE_FILTER, lib.serverId, lib.key, name, query), name, random) { n, s -> next(a, n, s, done) }
        val opts = presets.map { Option(it.title, it.desc) } + listOf(Option("A genre", "Pick one, like Comedy or Crime."), Option("A decade", "Shows from the 80s, 90s and so on."), Option("An age rating", "Shows rated TV-14, 15 and so on."), Option("A network", "Shows from one network or studio, like HBO."))
        NativeSptvUi.screen(a, KICK, "A mix of shows", lib.title, opts, 0, 56f) { i ->
            when {
                i < presets.size -> make(presets[i].name, presets[i].query, presets[i].title != "Recently added")
                i == presets.size -> pickChoice(a, lib, true) { g -> make(g.title, SptvEditor.filterQuery(g.key, false, null), true) }
                i == presets.size + 1 -> pickDecade(a, "shows") { d -> make("${SptvEditor.decadeLabel(d)} shows", SptvEditor.decadeQuery(d), true) }
                i == presets.size + 2 -> pickCertificate(a, lib) { c -> make(c.title + " shows", SptvEditor.certificateQuery(c.key), true) }
                else -> pickStudio(a, lib) { s -> make(s.title + " shows", SptvEditor.studioQuery(s.key), true) }
            }
        }
    }

    private fun several(a: Activity, have: List<SourceRef>, done: () -> Unit) {
        pickShow(a) { s ->
            val all = (have + s).distinctBy { it.serverId + it.key }
            val names = all.joinToString(", ") { it.title }
            NativeSptvUi.screen(a, KICK, "${all.size} show${if (all.size == 1) "" else "s"} so far", names, listOf(Option("Add another show", "Search for one more."), Option("That is all of them", "Carry on to the channel's settings.", primary = true)), 1, 56f,
                all.map { SptvController.poster(a.applicationContext, it) }.filter { it.isNotEmpty() }) { i ->
                if (i == 0) several(a, all, done) else next(a, SptvEditor.defaultName(all), all, done)
            }
        }
    }

    private fun movies(a: Activity, done: () -> Unit) = filmSource(a) { name, ref -> next(a, name, listOf(ref), done) }

    /** Picks a pool of films (a filter, collection...) and hands it to [take] with a name for it. */
    private fun filmSource(a: Activity, take: (String, SourceRef) -> Unit) {
        pickLibrary(a, "movie") { lib ->
            fun pool(name: String, ref: SourceRef) = take(name, ref)
            fun filter(name: String, query: String) = pool(name, SourceRef(SourceKind.MOVIE_FILTER, lib.serverId, lib.key, name, query))
            val presets = SptvEditor.filmPresets(thisYear)
            val opts = presets.map { Option(it.title, it.desc) } + listOf(Option("A genre", "Pick one, like Thriller or Comedy."), Option("A decade", "Films from the 80s, 90s and so on."), Option("An age rating", "Films rated PG, 15 and so on."), Option("A studio", "Films from one studio, like Warner Bros."), Option("A collection", "A Plex collection, like a film series."))
            NativeSptvUi.screen(a, KICK, "Which films?", lib.title, opts, 0, 56f) { i ->
                when {
                    i < presets.size -> filter(presets[i].name, presets[i].query)
                    i == presets.size -> pickChoice(a, lib, true) { g -> filter(g.title + " films", SptvEditor.filterQuery(g.key, false, null)) }
                    i == presets.size + 1 -> pickDecade(a, "films") { d -> filter("${SptvEditor.decadeLabel(d)} films", SptvEditor.decadeQuery(d)) }
                    i == presets.size + 2 -> pickCertificate(a, lib) { c -> filter(c.title + " films", SptvEditor.certificateQuery(c.key)) }
                    i == presets.size + 3 -> pickStudio(a, lib) { s -> filter(s.title + " films", SptvEditor.studioQuery(s.key)) }
                    else -> pickChoice(a, lib, false) { c -> pool(c.title, SourceRef(SourceKind.COLLECTION, lib.serverId, c.key, c.title)) }
                }
            }
        }
    }

    /** Straight to the review with the usual order for what was picked (changeable there). */
    private fun next(a: Activity, name: String, sources: List<SourceRef>, done: () -> Unit) {
        val films = SptvEditor.isFilms(sources)
        val existing = SptvController.store(a.applicationContext).channels()
        val draft = Draft(name, SptvEditor.nextNumber(existing), sources, if (sources.any { it.kind == SourceKind.PLAYLIST }) Order.SEQ_FROM_START else SptvEditor.defaultOrder(films))
        poolCount = null
        if (!films) { review(a, draft, null, done); return }
        // a pool of films: say roughly how many there are, so an empty or tiny one shows before saving
        work(a, "Counting films", name, { SptvController.browser(a.applicationContext).count(sources[0], false) }) { n ->
            if (n == 0) toast(a, "No films match that.") else { poolCount = n; review(a, draft, null, done) }
        }
    }

    // ---- review and edit ----

    private fun summary(d: Draft): String {
        val films = SptvEditor.isFilms(d.sources)
        return if (films) d.sources.firstOrNull()?.title.orEmpty() else "${d.sources.size} show${if (d.sources.size == 1) "" else "s"}"
    }

    /** The review: everything can be changed here before it is saved. [existing] is the channel being edited, null for a new one. */
    private fun review(a: Activity, d: Draft, existing: com.servermanagerportal.mediaplayer.sptv.Channel?, done: () -> Unit, at: Int = 0) {
        KICK = if (existing == null) "New channel" else "Edit channel"
        val filmCount = if (existing == null) poolCount else null
        val films = SptvEditor.isFilms(d.sources)
        val opts = ArrayList<Option>(); val acts = ArrayList<() -> Unit>()
        fun row(o: Option, act: (Int) -> Unit) { val i = opts.size; opts.add(o); acts.add { act(i) } }
        fun again(n: Draft, i: Int) = review(a, n, existing, done, i)
        row(Option(if (existing == null) "Create channel" else "Save changes", if (existing == null) "Builds the guide and adds it to SPTV." else "Keeps your place unless the order changed.", primary = true)) { save(a, d, existing, done) }
        row(Option("Name", "What the guide calls it.", d.name.ifBlank { SptvEditor.defaultName(d.sources) })) { i -> ask(a, "Channel name", d.name, false) { again(d.copy(name = it), i) } }
        row(Option("Channel number", "Where it sits in the guide.", d.number.toString())) { i ->
            ask(a, "Channel number", d.number.toString(), true) { s ->
                val n = s.toIntOrNull()
                val taken = SptvController.store(a.applicationContext).channels().any { it.number == n && it.id != existing?.id }
                if (n == null || n < 1) { toast(a, "Use a number from 1 up."); again(d, i) }
                else if (taken) { toast(a, "Channel $n is already in use."); again(d, i) }
                else again(d.copy(number = n), i)
            }
        }
        row(Option("Plays", "How the next programme is picked.", orderInfo(d.order, films).first)) { i ->
            val c = SptvEditor.orderChoices(films, d.sources.any { it.kind == SourceKind.PLAYLIST })
            val cur = c.indexOfFirst { it.first == d.order }.coerceAtLeast(0)
            NativeSptvUi.screen(a, if (existing == null) KICK else "Edit channel", "How should it play?", "Every show keeps its own episode order either way.", c.map { orderInfo(it.first, films).let { (t, ds) -> Option(t, ds) } }, cur, 56f) { again(d.copy(order = c[it].first), i) }
        }
        if (!films && d.sources.size > 1) {
            row(Option("Which show is next", "Shows take turns, or any show can come up.", if (d.pick == PickMode.ROTATION) "Take turns" else "Any show")) { i -> again(d.copy(pick = if (d.pick == PickMode.ROTATION) PickMode.RANDOM else PickMode.ROTATION), i) }
            row(Option("How long on each show", "Stay on one show before moving to the next.", blockLabel(d))) { i -> block(a, d) { n -> again(n, i) } }
            row(Option("How often each show plays", "Give favourites more of the day.", if (d.sources.all { (d.weights[SptvEditor.trackId(it)] ?: 1) == 1 }) "All the same" else "Changed")) { i -> weights(a, d) { n -> again(n, i) } }
        }
        row(Option("Skip what I have watched", "Anything Plex marks as watched is left out.", if (d.hideWatched) "On" else "Off")) { i -> again(d.copy(hideWatched = !d.hideWatched), i) }
        if (!films) row(Option("Shows in this channel", "Add shows or take some out.", d.sources.size.toString())) { shows(a, d, existing, done) }
        row(Option("Repeat the same day", "Every day plays the same lineup at the same times, like a real channel.", if (d.repeatDay) "On" else "Off")) { i -> again(d.copy(repeatDay = !d.repeatDay), i) }
        if (d.sources.size > 1) {
            row(Option("Times of day and themed nights", "Cartoons in the morning, Friday is Movie Night.", countLabel(d.dayparts.size))) { i -> timeBlocks(a, d) { n -> again(n, i) } }
            row(Option("Shows at set times", "A show that starts at the same time each day.", countLabel(d.pins.size))) { i -> pinsScreen(a, d) { n -> again(n, i) } }
        }
        row(Option("What would play", "The first programmes this channel would make.")) { i ->
            work(a, "Looking ahead", d.name.ifBlank { SptvEditor.defaultName(d.sources) }, { SptvController.preview(a.applicationContext, d) }) { lines ->
                NativeSptvUi.screen(a, KICK, "What would play", "Nothing is saved. Another start is picked each time.",
                    (if (lines.isNullOrEmpty()) listOf("Nothing would play. Check the shows.") else lines).map { Option(it) } + Option("Back", primary = true), 0, 56f) { again(d, i) }
            }
        }
        val bits = ArrayList<String>()
        bits.add("Channel ${d.number}")
        summary(d).takeIf { it != d.name }?.let { bits.add(it) }
        if (filmCount != null) bits.add("about $filmCount film${if (filmCount == 1) "" else "s"}")
        NativeSptvUi.screen(a, if (existing == null) "New channel" else "Edit channel", d.name.ifBlank { SptvEditor.defaultName(d.sources) }, bits.joinToString("  ·  "), opts, at, 60f,
            if (films) emptyList() else d.sources.map { SptvController.poster(a.applicationContext, it) }.filter { it.isNotEmpty() }) { acts[it]() }
    }

    private fun countLabel(n: Int) = if (n == 0) "None" else n.toString()

    private val dayChoices = listOf("Every day" to Days.ALL, "Mon to Fri" to Days.WEEKDAYS, "Weekends" to Days.WEEKEND) +
        listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday").mapIndexed { i, n -> n to Days.bit(i) }

    private fun pickDays(a: Activity, themed: Boolean, onPick: (Int) -> Unit) {
        val list = if (themed) dayChoices.drop(2) else dayChoices
        NativeSptvUi.screen(a, KICK, if (themed) "Which night?" else "Which days?", "", list.map { Option(it.first) }, 0, 56f) { onPick(list[it].second) }
    }

    private fun pickMinute(a: Activity, title: String, from: Int, to: Int, step: Int, at: Int, onPick: (Int) -> Unit) {
        val times = (from..to step step).toList()
        NativeSptvUi.screen(a, KICK, title, "", times.map { Option(if (it >= 1440) "Midnight" else SptvEditor.minuteLabel(it)) }, times.indexOf(at).coerceAtLeast(0), 56f) { onPick(times[it]) }
    }

    /** Pick any of the channel's shows (several allowed), then [done] with their ids. */
    private fun pickTracks(a: Activity, d: Draft, title: String, chosen: List<String>, at: Int = 0, done: (List<String>) -> Unit) {
        val opts = d.sources.map { Option(it.title, "", if (SptvEditor.trackId(it) in chosen) "On" else "", thumb = SptvController.poster(a.applicationContext, it)) } + Option("Done", "", primary = true)
        NativeSptvUi.screen(a, KICK, title, "Select a show to turn it on or off. Pick at least one.", opts, at, 56f) { i ->
            if (i == d.sources.size) { if (chosen.isEmpty()) { toast(a, "Pick at least one."); pickTracks(a, d, title, chosen, i, done) } else done(chosen); return@screen }
            val id = SptvEditor.trackId(d.sources[i])
            pickTracks(a, d, title, if (id in chosen) chosen - id else chosen + id, i, done)
        }
    }

    private fun partLine(d: Draft, p: Daypart): String {
        val names = d.sources.filter { SptvEditor.trackId(it) in p.trackIds }.joinToString(", ") { it.title }
        val whole = p.startMin == p.endMin || (p.startMin == 0 && p.endMin >= 1440)
        return SptvEditor.daysLabel(p.days) + (if (whole) "" else "  " + SptvEditor.minuteLabel(p.startMin) + " to " + (if (p.endMin >= 1440) "midnight" else SptvEditor.minuteLabel(p.endMin))) + "  ·  " + names
    }

    /** Time blocks and themed nights: while one is on, only its shows play. Between blocks the shows that belong to no block play. */
    private fun timeBlocks(a: Activity, d: Draft, back: (Draft) -> Unit) {
        val opts = listOf(Option("Add a time block", "Some shows for part of the day, like mornings."), Option("Add a themed night", "A whole day or weekend with its own shows, like Friday movie night.")) +
            d.dayparts.map { Option(partLine(d, it), "Select to take it out.") } + Option("Done", "", primary = true)
        NativeSptvUi.screen(a, KICK, "Times of day", "Add films or shows to the channel first if a block needs them.", opts, opts.size - 1, 56f) { i ->
            when {
                i == opts.size - 1 -> back(d)
                i < 2 -> {
                    val themed = i == 1
                    pickDays(a, themed) { days ->
                        fun finish(s: Int, e: Int) = pickTracks(a, d, "Which shows play then?", emptyList()) { ids -> timeBlocks(a, d.copy(dayparts = d.dayparts + Daypart(days, s, e, ids)), back) }
                        if (themed) finish(0, 1440)
                        else pickMinute(a, "From what time?", 0, 23 * 60, 60, 6 * 60) { s -> pickMinute(a, "Until?", 60, 24 * 60, 60, 12 * 60) { e -> finish(s, if (e <= s) 1440 else e) } }
                    }
                }
                else -> {
                    val p = d.dayparts[i - 2]
                    NativeSptvUi.screen(a, KICK, partLine(d, p), "Take this block out?", listOf(Option("Take it out", primary = true), Option("Keep it")), 1, 56f) { n ->
                        timeBlocks(a, if (n == 0) d.copy(dayparts = d.dayparts - p) else d, back)
                    }
                }
            }
        }
    }

    /** Shows that start at a set time on set days; a pinned show plays only then. */
    private fun pinsScreen(a: Activity, d: Draft, back: (Draft) -> Unit) {
        fun line(p: Pin) = (d.sources.firstOrNull { SptvEditor.trackId(it) == p.trackId }?.title ?: "A show") + "  ·  " + SptvEditor.daysLabel(p.days) + "  " + SptvEditor.minuteLabel(p.minute)
        val opts = listOf(Option("Add a show at a set time", "It starts at the next programme change after that time.")) + d.pins.map { Option(line(it), "Select to take it out.") } + Option("Done", "", primary = true)
        NativeSptvUi.screen(a, KICK, "Shows at set times", "A pinned show plays only at its times.", opts, opts.size - 1, 56f) { i ->
            when {
                i == opts.size - 1 -> back(d)
                i == 0 -> {
                    val shows = d.sources
                    NativeSptvUi.screen(a, KICK, "Which show?", "", shows.map { Option(it.title, thumb = SptvController.poster(a.applicationContext, it)) }, 0, 56f) { s ->
                        pickDays(a, false) { days -> pickMinute(a, "What time?", 0, 23 * 60 + 30, 30, 18 * 60) { m -> pinsScreen(a, d.copy(pins = d.pins + Pin(SptvEditor.trackId(shows[s]), days, m)), back) } }
                    }
                }
                else -> {
                    val p = d.pins[i - 1]
                    NativeSptvUi.screen(a, KICK, line(p), "Take this out?", listOf(Option("Take it out", primary = true), Option("Keep it")), 1, 56f) { n ->
                        pinsScreen(a, if (n == 0) d.copy(pins = d.pins - p) else d, back)
                    }
                }
            }
        }
    }

    private val blocks = listOf(0 to 0, 2 to 0, 3 to 0, 4 to 0, 6 to 0, 0 to 30, 0 to 60, 0 to 90, 0 to 120)
    private fun blockName(e: Int, m: Int) = when { e > 0 -> "$e episodes in a row"; m > 0 -> "About $m minutes in a row"; else -> "One at a time" }
    private fun blockLabel(d: Draft) = blockName(d.blockEpisodes, d.blockMinutes)

    /** How long the channel stays on one show: a number of episodes, or about so many minutes (an episode is never cut short). */
    private fun block(a: Activity, d: Draft, back: (Draft) -> Unit) {
        val cur = blocks.indexOf(d.blockEpisodes to d.blockMinutes).coerceAtLeast(0)
        NativeSptvUi.screen(a, KICK, "How long on each show?", "Episodes in a row, or about so many minutes. An episode is never cut short.",
            blocks.map { Option(blockName(it.first, it.second)) }, cur, 56f) { back(d.copy(blockEpisodes = blocks[it].first, blockMinutes = blocks[it].second)) }
    }

    private val weightLevels = listOf(1 to "Normal", 2 to "More often", 4 to "A lot more")
    private fun weightLabel(w: Int) = weightLevels.lastOrNull { it.first <= w }?.second ?: "Normal"

    /** How often each show plays: pick a show, then a level. [back] gets the changed draft. */
    private fun weights(a: Activity, d: Draft, at: Int = 0, back: (Draft) -> Unit) {
        val opts = d.sources.map { Option(it.title, "", weightLabel(d.weights[SptvEditor.trackId(it)] ?: 1), thumb = SptvController.poster(a.applicationContext, it)) } + Option("Done", "", primary = true)
        NativeSptvUi.screen(a, KICK, "How often each show plays", "Normal shows get one turn in the rotation; more often gets two or four.", opts, at, 56f) { i ->
            if (i == d.sources.size) { back(d); return@screen }
            val s = d.sources[i]; val id = SptvEditor.trackId(s)
            val cur = weightLevels.indexOfFirst { it.first == (d.weights[id] ?: 1) }.coerceAtLeast(0)
            NativeSptvUi.screen(a, KICK, s.title, "How often should it come up?", weightLevels.map { Option(it.second) }, cur, 56f) { n -> weights(a, d.copy(weights = d.weights + (id to weightLevels[n].first)), i, back) }
        }
    }

    /** The channel's shows: pick one to take out, or add more. */
    private fun shows(a: Activity, d: Draft, existing: com.servermanagerportal.mediaplayer.sptv.Channel?, done: () -> Unit) {
        val opts = listOf(Option("Add a show", "Search for one more.", primary = true), Option("Add films", "Mix a pool of films in between the shows.")) + d.sources.map { Option(it.title, "Select to take it out.", thumb = SptvController.poster(a.applicationContext, it)) }
        NativeSptvUi.screen(a, "Edit channel", "Shows in this channel", "${d.sources.size} source${if (d.sources.size == 1) "" else "s"}.", opts, 0, 56f) { i ->
            if (i == 0) pickShow(a) { s -> review(a, d.copy(sources = (d.sources + s).distinctBy { it.serverId + it.key + it.query }), existing, done) }
            else if (i == 1) filmSource(a) { _, ref -> review(a, d.copy(sources = (d.sources + ref).distinctBy { it.serverId + it.key + it.query }), existing, done) }
            else {
                val s = d.sources[i - 2]
                NativeSptvUi.screen(a, "Edit channel", s.title, "Stop this show playing on the channel?", listOf(Option("Take it out", "It stays in your library.", primary = true), Option("Keep it")), 1, 56f) { n -> if (n == 1) { shows(a, d, existing, done); return@screen }
                    if (d.sources.size < 2) { toast(a, "A channel needs at least one show."); shows(a, d, existing, done) }
                    else shows(a, d.copy(sources = d.sources - s), existing, done)
                }
            }
        }
    }

    private fun save(a: Activity, d: Draft, existing: com.servermanagerportal.mediaplayer.sptv.Channel?, done: () -> Unit) {
        val c = a.applicationContext
        val after = if (existing == null) SptvEditor.channel(d, "c" + System.currentTimeMillis().toString(36), System.nanoTime()) else SptvEditor.apply(existing, d)
        val rebuild = existing != null && SptvEditor.needsRebuild(existing, after)
        work(a, "Making the guide", after.name, { SptvController.saveChannel(c, after, rebuild); true }) { ok ->
            if (ok == true) { toast(a, if (existing == null) "Channel ${after.number} is ready." else "Saved."); done() }
            else { toast(a, "Could not make the guide. Try again."); done() }
        }
    }

    // ---- the hold-OK menu on a channel ----

    fun menu(a: Activity, channelId: String, done: () -> Unit) {
        val c = a.applicationContext
        val ch = SptvController.store(c).channels().firstOrNull { it.id == channelId } ?: return
        val opts = ArrayList<Option>(); val acts = ArrayList<() -> Unit>()
        fun item(o: Option, act: () -> Unit) { opts.add(o); acts.add(act) }
        val title = "Channel ${ch.number}"
        item(Option("Edit channel", "Name, number, shows, order and more.")) { review(a, SptvEditor.draft(ch), ch, done) }
        item(Option("Shuffle again", "A new random run from what is on now. Your place in each show stays.")) {
            work(a, "Shuffling", ch.name, { SptvController.shuffleChannel(c, ch.id); true }) { toast(a, "Shuffled."); done() }
        }
        item(Option("Move up", "One place higher in the guide.")) { SptvController.moveChannel(c, ch.id, -1); done() }
        item(Option("Move down", "One place lower in the guide.")) { SptvController.moveChannel(c, ch.id, 1); done() }
        item(Option(if (ch.favorite) "Unstar" else "Star it", if (ch.favorite) "Stop listing it first." else "List it first in the guide.")) { SptvController.setFlags(c, ch.id, favorite = !ch.favorite); done() }
        item(Option("Hide it", "Takes it out of the guide. Bring it back from Make a channel.")) { SptvController.setFlags(c, ch.id, hidden = true); toast(a, "Hidden."); done() }
        item(Option("Make a copy", "The same shows and settings as a new channel.")) {
            work(a, "Copying", ch.name, { SptvController.duplicateChannel(c, ch.id); true }) { toast(a, "Copied."); done() }
        }
        item(Option("Reset where I am", "Start the channel over with a fresh guide.")) {
            NativeSptvUi.screen(a, title, "Start ${ch.name} again?", "The guide is rebuilt from the beginning.", listOf(Option("Yes, start again", primary = true), Option("Cancel")), 0, 56f) { n -> if (n == 1) return@screen
                work(a, "Making the guide", ch.name, { SptvController.resetChannel(c, ch.id); true }) { done() }
            }
        }
        item(Option("Delete channel", "Removes it from SPTV. Your library is not touched.")) {
            NativeSptvUi.screen(a, title, "Delete ${ch.name}?", "This cannot be undone.", listOf(Option("Yes, delete it", primary = true), Option("Cancel")), 1, 56f) { n -> if (n == 1) return@screen; SptvController.deleteChannel(c, ch.id); toast(a, "Channel deleted."); done() }
        }
        NativeSptvUi.screen(a, title, ch.name, "What would you like to do?", opts, 0, 64f) { acts[it]() }
    }
}
