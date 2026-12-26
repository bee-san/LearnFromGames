// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.names

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import android.util.Log
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.core.downloadProblem
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.data.LfgDatabase
import io.github.beesan.lfg.dict.DictionaryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** "Is this the visual novel [title]?", asked over [game], the game of [gameId], about VNDB's [vnId]. */
data class VnQuestion(val gameId: String, val game: String, val vnId: String, val title: String)

/** VNDB candidates and any automatic match for the first-time game screen. */
data class VnCheck(val results: List<VnResult>, val match: VnMatch)

/** What building one visual novel's names took, and how big they are: for the device check. */
class NamesBuilt(
    val title: String, val characters: Int, val portraits: Int,
    val fetchMs: Long, val portraitsMs: Long, val buildMs: Long, val importMs: Long, val zipBytes: Long, val diskBytes: Long,
)

/**
 * A visual novel's character names, for the games linked to it: finding the
 * visual novel on VNDB, building its dictionary on the device, and which
 * dictionary a game's lookups use. LFG talks to VNDB and nothing else for this.
 */
class CharacterNames(
    private val context: Context,
    private val db: LfgDatabase,
    private val dictionaries: DictionaryRepository,
    private val scope: CoroutineScope,
    private val prefs: () -> Prefs,
    private val vndb: Vndb = Vndb(),
    /** A build is done: how long each part of it took. */
    private val onBuilt: (NamesBuilt) -> Unit = {},
) {
    /** A build under way or failed, by VNDB ID; a finished one leaves the map. */
    sealed interface Build {
        data class Running(val stage: String, val done: Int, val total: Int) : Build
        data class Failed(val reason: String) : Build
    }

    private val _builds = MutableStateFlow<Map<String, Build>>(emptyMap())
    val builds: StateFlow<Map<String, Build>> = _builds

    private val store = context.getSharedPreferences("character_names", Context.MODE_PRIVATE)

    /** Each game's linked visual novel, "" for none, so a lookup does not ask the database each time. */
    private val vnByGame = ConcurrentHashMap<String, String>()

    private val _toAsk = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** A game whose visual novel was just found on VNDB, by id: its [question] is ready to ask. */
    val toAsk: SharedFlow<String> = _toAsk

    /** Games looked for on VNDB since the app started: each once, so a failed search is tried again next time only. */
    private val looked = ConcurrentHashMap.newKeySet<String>()

    /** Visual novels whose build was stopped since the app started: built again only when asked, not as their game is seen. */
    private val stopped = ConcurrentHashMap.newKeySet<String>()

    /** The visual novel whose names lead in lookups for the game of [gameId], once its dictionary is in; null for none. */
    suspend fun vnFor(gameId: String?): String? {
        if (gameId == null) return null
        val vn = vnByGame[gameId] ?: withContext(Dispatchers.IO) { db.games().byId(gameId)?.linkedVn.orEmpty() }.also { vnByGame[gameId] = it }
        return vn.ifEmpty { null }
    }

    /** A visual novel's title as last seen on VNDB, for showing; null if never seen. */
    fun title(vnId: String): String? = store.getString(KEY_TITLE + vnId, null)

    private fun rememberTitle(vnId: String, title: String) {
        if (title.isNotBlank()) store.edit().putString(KEY_TITLE + vnId, title).apply()
    }

    /** What the cards are built with now; a dictionary built otherwise is built again when its game is next seen. */
    private fun settings(): DictSettings = prefs().let { DictSettings(showSpoilers = it.namesSpoilers, honorifics = it.namesHonorifics) }

    private fun signature(s: DictSettings) = "h=${s.honorifics};s=${s.showSpoilers}"

    // ── the game in front ───────────────────────────────────────────────

    /** When each game was last looked at by [onGameSeen], so a game in front costs this once a minute at most. */
    private val seenAt = ConcurrentHashMap<String, Long>()

    /**
     * Called whenever a game is in front and read. Builds its visual novel's
     * names if they are missing or were built with other settings, and
     * otherwise, once, looks for its visual novel on VNDB. [steamAppId] is
     * Steam's ID for it, or empty.
     */
    fun onGameSeen(gameId: String, steamAppId: String) {
        // VNDB's names are Japanese: a game played to learn another language is not looked for there.
        if (!prefs().learning.japanese) return
        val now = System.currentTimeMillis()
        val last = seenAt[gameId]
        if (last != null && now - last < SEEN_EVERY_MS) return
        seenAt[gameId] = now
        scope.launch(Dispatchers.IO) {
            val game = db.games().byId(gameId) ?: return@launch
            vnByGame[game.id] = game.linkedVn.orEmpty()
            val linked = game.linkedVn
            if (linked != null) {
                val built = dictionaries.names(linked)
                val stale = built != null && store.getString(KEY_BUILT + linked, null) != signature(settings())
                if ((built == null || stale) && linked !in _builds.value && linked !in stopped) build(linked)
                return@launch
            }
            if (game.vndb.isNotEmpty() || game.vndbSuggested.isNotEmpty() || game.app || game.reading == Game.READ_OFF) return@launch
            if (!prefs().namesAuto || !looked.add(game.id) || !networkAllowed()) return@launch
            try {
                findFor(game, steamAppId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Not found this time; looked for again the next time the app starts.
            }
        }
    }

    private suspend fun findFor(game: Game, steamAppId: String) {
        val platform = VnMatcher.platformFor(game.packageName, ownApp = game.detected.isEmpty())
        val steam = steamAppId.toLongOrNull()?.let { vndb.vnsForSteam(it) }.orEmpty()
        val found = if (steam.size == 1) emptyList() else vndb.search(game.title, platform = null, japaneseOnly = false)
        found.forEach { rememberTitle(it.id, it.alttitle ?: it.title) }
        // Even a sure match is asked about: a game named like a visual novel may not be one.
        val vnId = when (val outcome = VnMatcher.match(game.title, steamAppId.toLongOrNull(), platform, steam, found)) {
            is VnMatch.Link -> outcome.vnId
            is VnMatch.Suggest -> outcome.vnId
            VnMatch.None -> {
                Log.i(TAG, "VNDB has nothing for '${game.title}' (platform $platform, ${steam.size} by Steam, ${found.size} by title)")
                return
            }
        }
        if (title(vnId) == null) {
            runCatching { vndb.fetchVnInfo(vnId) }.getOrNull()?.let { rememberTitle(vnId, it.alttitle.ifEmpty { it.title }) }
        }
        val now = db.games().byId(game.id) ?: return
        if (now.vndb.isNotEmpty() || now.vndbSuggested.isNotEmpty()) return
        db.games().setVn(now.id, "", "", vnId, false)
        Log.i(TAG, "VNDB's $vnId may be '${game.title}': asked over the game")
        _toAsk.tryEmit(now.id)
    }

    // ── the question over the game ──────────────────────────────────────

    /** The question for the game's visual novel found on VNDB, until it is answered; null when there is none. */
    suspend fun question(gameId: String): VnQuestion? {
        val game = db.games().byId(gameId) ?: return null
        if (!asks(game, prefs().learning.japanese)) return null
        return VnQuestion(game.id, game.title, game.vndbSuggested, title(game.vndbSuggested) ?: game.vndbSuggested)
    }

    suspend fun answer(question: VnQuestion, yes: Boolean) {
        val game = db.games().byId(question.gameId) ?: return
        if (game.vndb.isNotEmpty()) return
        if (yes) link(game, question.vnId, Game.HOW_SUGGESTED) else decline(game)
    }

    // ── the game's page ─────────────────────────────────────────────────

    /** Links [game] to [vnId] and builds its names if they are not already here. [title] is remembered for showing. */
    suspend fun link(game: Game, vnId: String, how: String, title: String? = null) {
        title?.let { rememberTitle(vnId, it) }
        db.games().setVn(game.id, vnId, how, "", true)
        vnByGame[game.id] = vnId
        if (dictionaries.names(vnId) == null && vnId !in _builds.value) build(vnId)
    }

    /** The user said the game is not a visual novel: it is never looked for or asked about again. */
    suspend fun decline(game: Game) {
        db.games().setVn(game.id, Game.VNDB_NONE, "", "", true)
        vnByGame[game.id] = ""
    }

    /** Takes the suggestion on the game's page. */
    suspend fun accept(game: Game) {
        if (game.vndbSuggested.isNotEmpty()) link(game, game.vndbSuggested, Game.HOW_SUGGESTED)
    }

    /**
     * Removes a visual novel's names. Every game linked to it is set to "not a
     * visual novel", so they are not built again by themselves.
     */
    suspend fun remove(vnId: String) {
        // A build still going would put them back once it is done.
        CharacterNamesWorker.stop(context, vnId)
        dictionaries.names(vnId)?.let { dictionaries.remove(it.title) }
        for (game in db.games().withVn()) {
            if (game.vndb == vnId) {
                db.games().setVn(game.id, Game.VNDB_NONE, "", "", true)
                vnByGame[game.id] = ""
            }
        }
        _builds.update { it - vnId }
    }

    /** Whether [vnId]'s character dictionary is already installed on this device. */
    fun isBuilt(vnId: String): Boolean = dictionaries.names(vnId) != null

    /**
     * Checks VNDB for [game] on the first-time game screen: tries direct VNDB IDs,
     * Steam app ID (when querying the game's own title), and title search, then ranks
     * the linked/matched/platform entries first.
     */
    suspend fun checkForGame(game: Game, query: String = game.title, steamAppId: String = ""): VnCheck = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        val directId = runCatching { Vndb.parseVnId(trimmed) }.getOrNull()
        if (directId != null) {
            val info = vndb.fetchVnInfo(directId)
            val result = VnResult(id = directId, title = info.title, alttitle = info.alttitle.ifEmpty { null })
            rememberTitle(directId, result.alttitle ?: result.title)
            return@withContext VnCheck(listOf(result), VnMatch.Link(directId, Game.HOW_HAND))
        }
        val platform = VnMatcher.platformFor(game.packageName, ownApp = game.detected.isEmpty())
        val initial = trimmed.equals(game.title.trim(), ignoreCase = true)
        val steamIdLong = if (initial) steamAppId.toLongOrNull() else null
        val steam = steamIdLong?.let { vndb.vnsForSteam(it) }.orEmpty()
        val found = if (trimmed.isEmpty()) emptyList() else vndb.search(trimmed, platform = null, japaneseOnly = false, limit = 8)
        val byId = LinkedHashMap<String, VnResult>()
        for (vn in found) byId[vn.id] = vn
        // Ensure Steam-linked VNs and an already-linked VN appear as full cards even if text search didn't return them.
        val extraIds = buildList {
            if (initial) game.linkedVn?.let(::add)
            addAll(steam)
        }.distinct()
        for (id in extraIds) {
            if (id in byId) continue
            val info = runCatching { vndb.fetchVnInfo(id) }.getOrNull()
            val title = info?.title ?: title(id) ?: id
            val alt = info?.alttitle?.ifEmpty { null }
            byId[id] = VnResult(id = id, title = title, alttitle = alt)
        }
        byId.values.forEach { rememberTitle(it.id, it.alttitle ?: it.title) }
        val match = VnMatcher.match(trimmed, steamIdLong, platform, steam, found)
        val matchedId = when (match) {
            is VnMatch.Link -> match.vnId
            is VnMatch.Suggest -> match.vnId
            VnMatch.None -> null
        }
        val linked = game.linkedVn.takeIf { initial }
        val ordered = byId.values.sortedWith(
            compareByDescending<VnResult> { it.id == linked }
                .thenByDescending { it.id == matchedId }
                .thenByDescending { it.id in steam }
                .thenByDescending { platform != null && platform in it.platforms },
        ).take(6)
        VnCheck(ordered, match)
    }

    /** Visual novels on VNDB for the search on a game's page: a title, a VNDB link, or an ID. */
    suspend fun search(query: String, game: Game?): List<VnResult> = withContext(Dispatchers.IO) {
        val id = runCatching { Vndb.parseVnId(query) }.getOrNull()
        val platform = game?.let { VnMatcher.platformFor(it.packageName, ownApp = it.detected.isEmpty()) }
        val results = if (id != null) {
            val info = vndb.fetchVnInfo(id)
            listOf(VnResult(id = id, title = info.title, alttitle = info.alttitle.ifEmpty { null }))
        } else {
            vndb.search(query.trim(), platform = null, japaneseOnly = false)
        }
        results.forEach { rememberTitle(it.id, it.alttitle ?: it.title) }
        // Those on the game's platform first; VNDB's own order otherwise.
        if (platform == null) results else results.sortedByDescending { platform in it.platforms }
    }

    // ── building ────────────────────────────────────────────────────────

    /** Starts building [vnId]'s names in the background, or again. One stopped before is no longer held back. */
    fun build(vnId: String) {
        stopped -= vnId
        _builds.update { it + (vnId to Build.Running("Waiting for network…", 0, 0)) }
        CharacterNamesWorker.start(context, vnId, prefs().wifiOnly)
    }

    /** Stops a build under way. It is not started again as its game is seen, only when asked. */
    fun stop(vnId: String) {
        stopped += vnId
        CharacterNamesWorker.stop(context, vnId)
        _builds.update { it - vnId }
    }

    /** The build itself, run by [CharacterNamesWorker]. Returns null when done, or what went wrong. */
    internal suspend fun runBuild(vnId: String): String? {
        // VNDB, the portraits and the zip are blocking calls that never look up: a stopped build stops at its next step.
        val job = currentCoroutineContext().job
        // What this run last showed, so it clears or fails only its own: not a newer run's, nor one stopped and cleared.
        var mine: Build? = null
        fun running(stage: String, done: Int = 0, total: Int = 0) {
            job.ensureActive()
            val now = Build.Running(stage, done, total)
            mine = now
            _builds.update { it + (vnId to now) }
        }
        fun fail(reason: String): String {
            _builds.update { if (it[vnId] === mine) it + (vnId to Build.Failed(reason)) else it }
            return reason
        }
        fun clear() = _builds.update { if (it[vnId] === mine) it - vnId else it }
        // A zip of its own: a stopped run still finishing cannot delete a newer run's.
        val zip = File(context.cacheDir, "names-$vnId-${System.nanoTime()}.zip")
        return try {
            val began = SystemClock.elapsedRealtime()
            running("Fetching from VNDB…")
            val info = vndb.fetchVnInfo(vnId)
            val shown = info.alttitle.ifEmpty { info.title }
            rememberTitle(vnId, shown)
            val characters = vndb.fetchCharacters(vnId, info.voiceActors)
            if (characters.isEmpty()) return fail("VNDB doesn't list any characters for this visual novel yet.")
            saveCast(vnId, characters)
            val fetched = SystemClock.elapsedRealtime()
            val settings = settings()
            val withPortraits = if (!settings.showImage) characters else characters.mapIndexed { i, c ->
                running("Downloading portraits…", i, characters.size)
                c.copy(image = c.imageUrl?.let { Portraits.fetch(it) })
            }
            val portrayed = SystemClock.elapsedRealtime()
            running("Building dictionary…", 0, withPortraits.size)
            val title = "$shown (VNDB $vnId)".replace('/', '／').replace('\\', '＼')
            zip.outputStream().buffered(1 shl 16).use { out ->
                CharacterDictionary.write(vnId, info, withPortraits, settings, title, "lfg-$vnId-${System.currentTimeMillis() / 1000}", out) { done, total ->
                    running("Building dictionary…", done, total)
                }
            }
            val written = SystemClock.elapsedRealtime()
            val zipBytes = zip.length()
            running("Importing…", withPortraits.size, withPortraits.size)
            val error = dictionaries.addFromZip(zip, vndb = vnId)
            if (error != null) return fail(error)
            val imported = SystemClock.elapsedRealtime()
            val disk = dictionaries.names(vnId)?.let { d -> File(d.path).walkBottomUp().filter { it.isFile }.sumOf { it.length() } } ?: 0L
            onBuilt(
                NamesBuilt(
                    shown, withPortraits.size, withPortraits.count { it.image != null },
                    fetched - began, portrayed - fetched, written - portrayed, imported - written, zipBytes, disk,
                ),
            )
            store.edit().putString(KEY_BUILT + vnId, signature(settings)).apply()
            clear()
            null
        } catch (e: CancellationException) {
            clear()
            throw e
        } catch (e: Exception) {
            fail(downloadProblem(e, "Couldn't build character names."))
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { zip.delete() }
        }
    }

    private val castDir get() = File(context.filesDir, "cast")

    /** Visual novels whose cast was fetched since the app started, for one built before casts were kept: each once. */
    private val castAsked = ConcurrentHashMap.newKeySet<String>()

    /** The cast of the visual novel the game of [gameId] is linked to, as the AI prompts name it; empty for none. */
    suspend fun cast(gameId: String?): List<CastMember> {
        val vn = vnFor(gameId) ?: return emptyList()
        val file = File(castDir, "$vn.json")
        val kept = withContext(Dispatchers.IO) { runCatching { Cast.read(file.readText()) }.getOrNull() }
        if (kept != null) return kept
        // Built before casts were kept: fetched now, behind, for the next question.
        if (castAsked.add(vn) && networkAllowed()) {
            scope.launch(Dispatchers.IO) {
                runCatching { saveCast(vn, vndb.fetchCharacters(vn)) }.onFailure { castAsked.remove(vn) }
            }
        }
        return emptyList()
    }

    /**
     * The visual novel the game of [gameId] is linked to and its cast, for the route guide's faces; null for none.
     * A cast kept before characters' ids were is fetched again behind, once, for the next time.
     */
    suspend fun castWithFaces(gameId: String?): Pair<String, List<CastMember>>? {
        val vn = vnFor(gameId) ?: return null
        val kept = cast(gameId)
        if (kept.isNotEmpty() && kept.none { it.id.isNotEmpty() } && networkAllowed() && castAsked.add(vn)) {
            scope.launch(Dispatchers.IO) {
                runCatching { saveCast(vn, vndb.fetchCharacters(vn)) }.onFailure { castAsked.remove(vn) }
            }
        }
        return vn to kept
    }

    private fun saveCast(vnId: String, characters: List<Character>) {
        if (characters.isEmpty()) return
        castDir.mkdirs()
        File(castDir, "$vnId.json").writeText(Cast.write(Cast.of(characters)))
    }

    private fun networkAllowed(): Boolean {
        if (!prefs().wifiOnly) return true
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return true
        return !connectivity.isActiveNetworkMetered
    }

    companion object {
        private const val TAG = "LfgNames"

        /**
         * Whether [game] is asked, over it, which visual novel it is: a Japanese learner's game, answered "use LFG" on,
         * with a visual novel found and nothing yet said of it.
         */
        fun asks(game: Game, japanese: Boolean): Boolean =
            japanese && game.welcomed && game.reading != Game.READ_OFF && !game.app &&
                game.vndb.isEmpty() && game.vndbSuggested.isNotEmpty() && !game.vndbAsked

        private const val KEY_TITLE = "title:"
        private const val KEY_BUILT = "built:"
        private const val SEEN_EVERY_MS = 60_000L
    }
}
