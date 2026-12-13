// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.guide

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.core.downloadProblem
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.names.CastMember
import io.github.beesan.lfg.names.Portraits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One route of a guide, as the routes wheel shows it: its [face], a path, when it is one character's. */
data class RouteChoice(val id: String, val title: String, val reviewed: Boolean, val face: String = "")

/**
 * The route guide of the game in front, as the overlay shows it. [following]
 * false: not followed, and [routes] are those of VN-Guide's guide for it, to
 * follow one of; none when it has none.
 */
data class RouteView(
    val gameId: String,
    val following: Boolean,
    val routes: List<RouteChoice> = emptyList(),
    /** The route followed. */
    val routeId: String = "",
    val routeTitle: String = "",
    val index: Int = 0,
    val total: Int = 0,
    val text: String = "",
    val kind: StepKind? = null,
    /** What to save before the current choice is made. */
    val saves: List<String> = emptyList(),
    /** Where the current choice is on the screen now; null when it is not there. */
    val seen: ChoiceRow? = null,
    val complete: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
) {
    /** What the note over the game says: a save or load to make now; null for none. */
    val note: String?
        get() = when {
            !following || complete || loading || error != null -> null
            kind == StepKind.LOAD -> "Load your save"
            kind == StepKind.SAVE || saves.isNotEmpty() -> "Save now"
            else -> null
        }

    /** The note's detail: the guide's own words for the save or load, if it has any. */
    val noteDetail: String
        get() = if (kind == StepKind.SAVE || kind == StepKind.LOAD) text else saves.lastOrNull().orEmpty()
}

/** How the settings show a game's guide. */
data class GuideInfo(
    /** VN-Guide's guide for the game's visual novel on VNDB, if it has one. */
    val found: GuideGame?,
    /** The guide followed, which may be one picked by hand. */
    val followed: GuideGame?,
    val routes: List<GuideRoute> = emptyList(),
    val routeId: String = "",
    val index: Int = 0,
    val total: Int = 0,
    val error: String? = null,
)

/**
 * Route guides for games, from VN-Guide: which game follows which guide and
 * route, how far it is, and the guide of the game in front, moved on by
 * what is read ([onReading]). Each game's choice is its own, kept in the
 * `route_guides` store; nothing is followed until the player picks a route.
 */
class RouteGuides(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: () -> Prefs,
    /** A game's row, read from the database. */
    private val gameById: suspend (String) -> Game?,
    /** The visual novel a game is linked to and its cast, for faces; null for none. */
    private val castOf: suspend (String) -> Pair<String, List<CastMember>>? = { null },
    val library: GuideLibrary = GuideLibrary(File(context.filesDir, "vn-guide")),
    private val faces: RouteFaces = RouteFaces(File(context.filesDir, "faces")),
) {
    private val store = context.getSharedPreferences("route_guides", Context.MODE_PRIVATE)

    private class Loaded(
        val gameId: String,
        val guide: Guide,
        val route: GuideRoute,
        val steps: List<GuideStep>,
        val fingerprint: String,
        val tracker: GuideTracker,
        val slug: String,
    )

    private class ScreenReading(val gameId: String, val lines: List<TextLine>, val choices: List<TextLine>?, val width: Int, val height: Int)

    private val lock = Any()
    private var frontId: String? = null
    private var loaded: Loaded? = null
    private var offer: GuideGame? = null
    private var offered: Guide? = null
    private var routeFaces: Map<String, String> = emptyMap()
    private var lastReading: ScreenReading? = null
    private var loading = false
    private var error: String? = null
    private var loadJob: Job? = null

    private val _view = MutableStateFlow<RouteView?>(null)

    /** The guide of the game in front; null when it has none and none is offered. */
    val view: StateFlow<RouteView?> = _view

    private val _changed = MutableStateFlow(0)

    /** Changes whenever a game's guide, route or place does, for the settings to show it again. */
    val changed: StateFlow<Int> = _changed

    private val keeping = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var keptAt = 0L

    init {
        // Guides copied over USB to Android/data/<app>/files/vn-guide-import, for a device with no internet.
        scope.launch(Dispatchers.IO) {
            val from = context.getExternalFilesDir(null)?.let { File(it, "vn-guide-import") } ?: return@launch
            val taken = runCatching { library.importFrom(from) }.onFailure { Log.i(TAG, "guides not imported: ${it.message}") }.getOrDefault(0)
            if (taken > 0) {
                Log.i(TAG, "guides imported: $taken files")
                reload()
            }
        }
        // Every guide is kept on the device, so one works offline even if it was never opened online:
        // as the app starts, and again whenever the internet comes back if that failed.
        keepGuides()
        runCatching {
            context.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) {
                    if (caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) keepGuides()
                }
            })
        }
    }

    private fun keepGuides() {
        if (System.currentTimeMillis() - keptAt < GuideLibrary.REFRESH_MS) return
        if (!keeping.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                if (!networkAllowed()) return@launch
                runCatching { library.keepAll() }
                    .onSuccess { keptAt = System.currentTimeMillis(); Log.i(TAG, "guides kept: $it fetched") }
                    .onFailure { Log.i(TAG, "guides not kept: ${it.message}") }
            } finally {
                keeping.set(false)
            }
        }
    }

    // ── what each game follows ──────────────────────────────────────────

    /** The guide's folder and route a game follows; null for none. */
    fun following(gameId: String): Pair<String, String>? =
        store.getString(KEY_FOLLOW + gameId, null)?.takeIf { GuideFormat.safeId(it) }?.let { it to store.getString(KEY_ROUTE + gameId, "").orEmpty() }

    /** Follows [game]'s guide in the game of [gameId], from its first route unless [routeId] is given; null follows none. */
    fun follow(gameId: String, game: GuideGame?, routeId: String = "") {
        store.edit().apply {
            if (game == null) {
                remove(KEY_FOLLOW + gameId)
                remove(KEY_ROUTE + gameId)
            } else {
                putString(KEY_FOLLOW + gameId, game.slug)
                putString(KEY_ROUTE + gameId, routeId)
                putString(KEY_TITLE + game.slug, game.title)
            }
        }.apply()
        changedFor(gameId)
    }

    fun setRoute(gameId: String, routeId: String) {
        if (following(gameId) == null || !GuideFormat.safeId(routeId)) return
        store.edit().putString(KEY_ROUTE + gameId, routeId).apply()
        changedFor(gameId)
    }

    /** The game's route from its first step again. */
    fun restart(gameId: String) {
        val (slug, route) = following(gameId) ?: return
        val routeId = route.ifEmpty { runCatching { library.guide(slug).routes.first().id }.getOrNull() } ?: return
        store.edit().remove("$KEY_AT$slug/$routeId").apply()
        changedFor(gameId)
    }

    private fun changedFor(gameId: String) {
        _changed.value++
        if (gameId == frontId) reload()
    }

    /** VN-Guide's games, for picking one by hand. */
    suspend fun catalogue(refresh: Boolean = false): List<GuideGame> = withContext(Dispatchers.IO) { library.catalogue(refresh && networkAllowed()) }

    /** VN-Guide's guide for [game]'s visual novel on VNDB, or null. Offline with nothing kept, null. */
    suspend fun foundFor(game: Game): GuideGame? {
        val vn = game.linkedVn ?: return null
        return withContext(Dispatchers.IO) {
            try {
                // Looked for as a game comes to the front: on a metered network with Wi-Fi only, in the list kept alone.
                library.catalogue(online = networkAllowed()).firstOrNull { it.vndbId == vn }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    /** What the settings show of [game]'s guide. */
    suspend fun info(game: Game): GuideInfo = withContext(Dispatchers.IO) {
        val found = foundFor(game)
        val (slug, route) = following(game.id) ?: return@withContext GuideInfo(found, null)
        val followed = found?.takeIf { it.slug == slug }
            ?: runCatching { library.catalogue().firstOrNull { it.slug == slug } }.getOrNull()
            ?: GuideGame(slug, "", store.getString(KEY_TITLE + slug, slug).orEmpty())
        try {
            val guide = library.guide(slug)
            val chosen = guide.routes.firstOrNull { it.id == route } ?: guide.routes.first()
            val steps = library.steps(slug, chosen.id)
            GuideInfo(found, followed, guide.routes, chosen.id, savedIndex(slug, chosen.id, steps), steps.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            GuideInfo(found, followed, error = downloadProblem(e, "The guide couldn't be fetched."))
        }
    }

    private fun savedIndex(slug: String, routeId: String, steps: List<GuideStep>): Int {
        val saved = store.getString("$KEY_AT$slug/$routeId", null) ?: return 0
        val index = saved.substringBefore(':').toIntOrNull() ?: return 0
        // A route changed upstream starts again.
        return if (saved.substringAfter(':') == GuideLibrary.fingerprint(steps) && index in 0..steps.size) index else 0
    }

    private fun save(l: Loaded) {
        store.edit().putString("$KEY_AT${l.slug}/${l.route.id}", "${l.tracker.index}:${l.fingerprint}").apply()
        _changed.value++
    }

    // ── the game in front ───────────────────────────────────────────────

    /** The game in front, or null for none: its guide is loaded. */
    fun onFront(game: Game?) {
        synchronized(lock) {
            if (game?.id == frontId) return
            frontId = game?.id
            lastReading = null
            loaded?.tracker?.forget()
        }
        reload()
    }

    private fun reload() {
        val gameId = synchronized(lock) {
            loadJob?.cancel()
            loaded = null
            offer = null
            offered = null
            routeFaces = emptyMap()
            error = null
            loading = frontId != null
            frontId
        }
        publish()
        if (gameId == null) return
        loadJob = scope.launch(Dispatchers.IO) {
            val game = gameById(gameId)
            val result = runCatching { load(gameId) }
            if (result.exceptionOrNull() is CancellationException) return@launch
            synchronized(lock) {
                if (frontId != gameId) return@launch
                loading = false
                result.onSuccess { l ->
                    loaded = l
                    // A choice menu already on screen when the player picks a route is matched at once.
                    val screen = lastReading?.takeIf { l != null && it.gameId == gameId }
                    if (l != null && screen != null) applyReading(l, screen.lines, screen.choices, screen.width, screen.height, System.currentTimeMillis())
                }.onFailure { error = downloadProblem(it as? Exception ?: Exception(it), "The route guide couldn't be fetched.") }
            }
            if (result.getOrNull() == null && result.isSuccess && game != null) {
                // Not followed: the routes of VN-Guide's guide for it, to pick one of on the wheel.
                val found = foundFor(game)
                val guide = found?.let { runCatching { library.guide(it.slug) }.getOrNull() }
                synchronized(lock) {
                    if (frontId == gameId && loaded == null && guide != null) {
                        offer = found
                        offered = guide
                    }
                }
            }
            publish()
            facesFor(gameId)
        }
    }

    private fun load(gameId: String): Loaded? {
        val (slug, route) = following(gameId) ?: return null
        val guide = library.guide(slug)
        val chosen = guide.routes.firstOrNull { it.id == route } ?: guide.routes.first()
        val steps = library.steps(slug, chosen.id)
        val fingerprint = GuideLibrary.fingerprint(steps)
        // A copy more than a day old is fetched again behind the game, for the next time it is opened.
        if (library.stale(slug, chosen.id) && networkAllowed()) scope.launch(Dispatchers.IO) {
            runCatching {
                library.guide(slug, refresh = true)
                library.steps(slug, chosen.id, refresh = true)
            }.onFailure { Log.i(TAG, "guide not refreshed: ${it.message}") }
        }
        return Loaded(gameId, guide, chosen, steps, fingerprint, GuideTracker(steps, savedIndex(slug, chosen.id, steps)), slug)
    }

    /**
     * The routes' faces, kept the first time they are needed: VN-Guide's portrait for a route
     * (kept with the guides, so offline too), else the face of the one character it is named for.
     */
    private suspend fun facesFor(gameId: String) {
        val (routes, slug) = synchronized(lock) { (loaded?.guide ?: offered)?.routes.orEmpty() to (loaded?.slug ?: offer?.slug) }
        if (routes.isEmpty()) return
        val online = networkAllowed()
        val found = HashMap<String, String>()
        if (slug != null) {
            for (route in routes) {
                if (route.portrait.isEmpty()) continue
                val file = faces.kept(slug, route.portrait) ?: runCatching {
                    library.portrait(slug, route.portrait, online)?.let { faces.keep(slug, route.portrait, it) }
                }.getOrNull()
                file?.let { found[route.id] = it.path }
            }
        }
        val (vn, cast) = castOf(gameId) ?: (null to emptyList())
        for (route in routes) {
            if (route.id in found || vn == null) continue
            val member = RouteFaces.whose(route.title, cast) ?: continue
            val file = faces.kept(vn, member) ?: member.image.takeIf { it.isNotEmpty() && networkAllowed() }?.let { url ->
                runCatching { Portraits.fetch(url)?.let { faces.keep(vn, member, it.bytes) } }.getOrNull()
            }
            file?.let { found[route.id] = it.path }
        }
        if (found.isEmpty()) return
        synchronized(lock) { if (frontId == gameId) routeFaces = found else return }
        publish()
    }

    /**
     * A reading of the game in front: [lines] read on its screen, [width] by [height]. [choices] is what
     * was read in its choice box, or null for a game without one: then only it is looked in for answers.
     */
    fun onReading(gameId: String, lines: List<TextLine>, choices: List<TextLine>?, width: Int, height: Int, nowMs: Long = System.currentTimeMillis()) {
        val changed = synchronized(lock) {
            if (frontId == gameId) lastReading = ScreenReading(gameId, lines, choices, width, height)
            val l = loaded?.takeIf { it.gameId == gameId && frontId == gameId } ?: return
            applyReading(l, lines, choices, width, height, nowMs)
        }
        if (changed) publish()
    }

    private fun applyReading(l: Loaded, lines: List<TextLine>, choices: List<TextLine>?, width: Int, height: Int, nowMs: Long): Boolean {
        val before = l.tracker.index
        val wasSeen = l.tracker.seen
        val rows = if (choices == null) Choices.rows(lines, width, height) else Choices.rows(choices, width, height, boxed = true)
        // With a choice box, an empty box is a menu gone; only a screen with nothing on it says nothing.
        if (rows.isEmpty() && (choices == null || lines.isEmpty())) return false
        l.tracker.observe(rows, nowMs, autoAdvance = true, blank = false)
        if (l.tracker.index != before) save(l)
        return l.tracker.index != before || l.tracker.seen != wasSeen
    }

    private fun step(move: (GuideTracker) -> Unit) {
        synchronized(lock) {
            val l = loaded ?: return
            move(l.tracker)
            save(l)
        }
        publish()
    }

    /** Back a step: a choice taken as made by mistake, or one to make again. */
    fun back() = step { it.back() }

    /** On a step by hand: a save made, or a choice the screen did not show. */
    fun next() = step { it.next() }

    /** Follows the route [routeId] of the game in front: of the guide it follows, or of the one found for it. */
    fun pickRoute(routeId: String) {
        val (gameId, found) = synchronized(lock) { frontId to offer }
        if (gameId == null) return
        when {
            following(gameId) != null -> setRoute(gameId, routeId)
            found != null -> follow(gameId, found, routeId)
        }
    }

    /** Stops following a guide in the game in front. */
    fun off() {
        val gameId = synchronized(lock) { frontId } ?: return
        follow(gameId, null)
    }

    private fun publish() {
        _view.value = synchronized(lock) {
            val gameId = frontId ?: return@synchronized null
            val l = loaded
            fun choices(guide: Guide) = guide.routes.map { RouteChoice(it.id, it.title, it.reviewed, routeFaces[it.id].orEmpty()) }
            when {
                l != null -> {
                    val t = l.tracker
                    RouteView(
                        gameId, following = true, routes = choices(l.guide), routeId = l.route.id, routeTitle = l.route.title,
                        index = t.index, total = l.steps.size, text = t.current?.text.orEmpty(), kind = t.current?.kind,
                        saves = t.saveInstructions, seen = t.seen, complete = t.complete,
                    )
                }
                loading || error != null -> RouteView(gameId, following = following(gameId) != null, loading = loading, error = error)
                offered != null -> RouteView(gameId, following = false, routes = choices(offered!!))
                else -> null
            }
        }
    }

    private fun networkAllowed(): Boolean {
        if (!prefs().wifiOnly) return true
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return true
        return !connectivity.isActiveNetworkMetered
    }

    companion object {
        private const val TAG = "LfgGuide"
        private const val KEY_FOLLOW = "follow."
        private const val KEY_ROUTE = "route."
        private const val KEY_TITLE = "title."
        private const val KEY_AT = "at."
    }
}
