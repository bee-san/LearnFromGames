// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.guide

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.core.downloadProblem
import io.github.beesan.lfg.data.Game
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The route guide of the game in front, as the overlay shows it. [following]
 * false: not followed, and [offer] is VN-Guide's guide for it, or null.
 */
data class RouteView(
    val gameId: String,
    val following: Boolean,
    val offer: GuideGame? = null,
    val guideTitle: String = "",
    val routeTitle: String = "",
    val reviewed: Boolean = true,
    val index: Int = 0,
    val start: Int = 0,
    val total: Int = 0,
    val text: String = "",
    val english: String = "",
    val kind: StepKind? = null,
    val saves: List<String> = emptyList(),
    /** The current choice is on the screen now. */
    val detected: Boolean = false,
    /** Moved on by what was read; Back undoes it. */
    val tentative: Boolean = false,
    val recoveredFrom: Int? = null,
    val complete: Boolean = false,
    val nextRoute: GuideRoute? = null,
    /** The choice just taken as made, said for a moment. */
    val chose: String? = null,
    /** Hidden over the game until the next choice shows. */
    val dismissed: Boolean = false,
    /** Shown over the game at every step, not only at a choice. */
    val always: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
) {
    /** Whether the hint shows over the game: always, or only at a choice, a save or load to make, and a choice just made. */
    fun showing(): Boolean = following && !loading && error == null && !dismissed &&
        (always || detected || chose != null || kind != StepKind.CHOICE)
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
 * `route_guides` store; nothing is followed until the player says so.
 */
class RouteGuides(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: () -> Prefs,
    /** A game's row, read from the database. */
    private val gameById: suspend (String) -> Game?,
    val library: GuideLibrary = GuideLibrary(File(context.filesDir, "vn-guide")),
) {
    private val store = context.getSharedPreferences("route_guides", Context.MODE_PRIVATE)

    private class Loaded(
        val gameId: String,
        val game: GuideGame,
        val guide: Guide,
        val route: GuideRoute,
        val steps: List<GuideStep>,
        val fingerprint: String,
        val tracker: GuideTracker,
    )

    private val lock = Any()
    private var frontId: String? = null
    private var loaded: Loaded? = null
    private var offer: GuideGame? = null
    private var loading = false
    private var error: String? = null
    private var dismissed = false
    private var chose: String? = null
    private var choseJob: Job? = null
    private var loadJob: Job? = null

    private val _view = MutableStateFlow<RouteView?>(null)

    /** The guide of the game in front; null when it has none and none is offered. */
    val view: StateFlow<RouteView?> = _view

    private val _changed = MutableStateFlow(0)

    /** Changes whenever a game's guide, route or place does, for the settings to show it again. */
    val changed: StateFlow<Int> = _changed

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

    /** Whether the game's hint shows at every step, not only at a choice. */
    fun always(gameId: String): Boolean = store.getBoolean(KEY_ALWAYS + gameId, false)

    fun setAlways(gameId: String, on: Boolean) {
        store.edit().putBoolean(KEY_ALWAYS + gameId, on).apply()
        _changed.value++
        if (gameId == synchronized(lock) { frontId }) publish()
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
        store.edit().putString("$KEY_AT${l.game.slug}/${l.route.id}", "${l.tracker.index}:${l.fingerprint}").apply()
        _changed.value++
    }

    // ── the game in front ───────────────────────────────────────────────

    /** The game in front, or null for none: its guide is loaded. */
    fun onFront(game: Game?) {
        synchronized(lock) {
            if (game?.id == frontId) return
            frontId = game?.id
            loaded?.tracker?.forget()
        }
        reload()
    }

    private fun reload() {
        val gameId = synchronized(lock) {
            loadJob?.cancel()
            loaded = null
            offer = null
            error = null
            dismissed = false
            chose = null
            loading = frontId != null
            frontId
        }
        publish()
        if (gameId == null) return
        loadJob = scope.launch(Dispatchers.IO) {
            val game = gameById(gameId)
            val result = runCatching { load(gameId, game) }
            if (result.exceptionOrNull() is CancellationException) return@launch
            synchronized(lock) {
                if (frontId != gameId) return@launch
                loading = false
                result.onSuccess { loaded = it }.onFailure { error = downloadProblem(it as? Exception ?: Exception(it), "The route guide couldn't be fetched.") }
            }
            if (result.getOrNull() == null && game != null) {
                val found = foundFor(game)
                synchronized(lock) { if (frontId == gameId && loaded == null) offer = found }
            }
            publish()
        }
    }

    private fun load(gameId: String, game: Game?): Loaded? {
        val (slug, route) = following(gameId) ?: return null
        val guide = library.guide(slug)
        val chosen = guide.routes.firstOrNull { it.id == route } ?: guide.routes.first()
        val steps = library.steps(slug, chosen.id)
        val fingerprint = GuideLibrary.fingerprint(steps)
        val entry = GuideGame(slug, game?.linkedVn.orEmpty(), guide.title)
        // A copy more than a day old is fetched again behind the game, for the next time it is opened.
        if (library.stale(slug, chosen.id) && networkAllowed()) scope.launch(Dispatchers.IO) {
            runCatching {
                library.guide(slug, refresh = true)
                library.steps(slug, chosen.id, refresh = true)
            }.onFailure { Log.i(TAG, "guide not refreshed: ${it.message}") }
        }
        return Loaded(gameId, entry, guide, chosen, steps, fingerprint, GuideTracker(steps, savedIndex(slug, chosen.id, steps)))
    }

    /** A reading of the game in front: [lines] read on its screen, [width] by [height]. */
    fun onReading(gameId: String, lines: List<TextLine>, width: Int, height: Int, nowMs: Long = System.currentTimeMillis()) {
        val changed = synchronized(lock) {
            val l = loaded?.takeIf { it.gameId == gameId && frontId == gameId } ?: return
            val before = l.tracker.index
            val wasSeen = l.tracker.detected
            val step = l.tracker.current
            l.tracker.observe(Choices.rows(lines, width, height), nowMs, autoAdvance = true)
            if (l.tracker.index != before) {
                dismissed = false
                if (!l.tracker.detected && step?.kind == StepKind.CHOICE && l.tracker.recoveredFrom == null) said(step.text)
                save(l)
            }
            if (l.tracker.detected && !wasSeen) {
                // A choice seen is shown even after the hint was hidden.
                dismissed = false
                chose = null
            }
            l.tracker.index != before || l.tracker.detected != wasSeen
        }
        if (changed) publish()
    }

    /** Says for a moment that [text] was taken as chosen. */
    private fun said(text: String) {
        chose = text
        choseJob?.cancel()
        choseJob = scope.launch {
            delay(CHOSE_MS)
            synchronized(lock) { chose = null }
            publish()
        }
    }

    private fun step(move: (GuideTracker) -> Unit) {
        synchronized(lock) {
            val l = loaded ?: return
            move(l.tracker)
            dismissed = false
            chose = null
            save(l)
        }
        publish()
    }

    /** The next step: the save or load done, or the choice made. At a route's end, the route after it. */
    fun next() {
        val l = synchronized(lock) { loaded } ?: return
        if (l.tracker.complete) {
            val after = l.guide.routes.getOrNull(l.guide.routes.indexOf(l.route) + 1) ?: return
            setRoute(l.gameId, after.id)
            return
        }
        step { it.next() }
    }

    fun back() = step { it.back() }

    /** Hides the hint over the game until the next choice shows; or shows it again. */
    fun toggleHidden() {
        synchronized(lock) { dismissed = !dismissed }
        publish()
    }

    /** Follows the guide offered for the game in front. */
    fun followOffered() {
        val (gameId, found) = synchronized(lock) { frontId to offer }
        if (gameId != null && found != null) follow(gameId, found)
    }

    private fun publish() {
        _view.value = synchronized(lock) {
            val gameId = frontId ?: return@synchronized null
            val l = loaded
            when {
                l != null -> {
                    val t = l.tracker
                    val at = l.guide.routes.indexOf(l.route)
                    RouteView(
                        gameId, following = true, guideTitle = l.guide.title, routeTitle = l.route.title, reviewed = l.route.reviewed,
                        index = t.index, start = t.startIndex, total = l.steps.size,
                        text = t.current?.text.orEmpty(), english = t.current?.english.orEmpty(), kind = t.current?.kind,
                        saves = t.saveInstructions, detected = t.detected, tentative = t.tentative, recoveredFrom = t.recoveredFrom,
                        complete = t.complete, nextRoute = l.guide.routes.getOrNull(at + 1).takeIf { t.complete },
                        chose = chose, dismissed = dismissed, always = always(gameId),
                    )
                }
                loading || error != null -> RouteView(gameId, following = following(gameId) != null, loading = loading, error = error)
                offer != null -> RouteView(gameId, following = false, offer = offer)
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
        private const val KEY_ALWAYS = "always."

        /** How long "chosen" is said after a choice is taken as made. */
        const val CHOSE_MS = 4_000L
    }
}
