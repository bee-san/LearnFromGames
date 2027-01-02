// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import android.app.Application
import android.content.Context
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.beesan.lfg.App
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.anki.AnkiModel
import io.github.beesan.lfg.anki.AnkiStatus
import io.github.beesan.lfg.anki.Family
import io.github.beesan.lfg.anki.NoteTypes
import io.github.beesan.lfg.anki.Slot
import io.github.beesan.lfg.ask.Explainer
import io.github.beesan.lfg.ask.OpenRouter
import io.github.beesan.lfg.backup.Backup
import android.content.Intent
import io.github.beesan.lfg.ask.Recap
import io.github.beesan.lfg.games.GameNameSources
import io.github.beesan.lfg.data.QuestionRow
import io.github.beesan.lfg.data.RecapRow
import kotlinx.serialization.json.Json
import io.github.beesan.lfg.ask.Translator
import io.github.beesan.lfg.anki.AnkiTarget
import io.github.beesan.lfg.anki.CardContent
import io.github.beesan.lfg.anki.CardResult
import io.github.beesan.lfg.capture.LfgAccessibilityService
import io.github.beesan.lfg.core.DialogueBox
import io.github.beesan.lfg.core.GameStats
import io.github.beesan.lfg.core.Language
import io.github.beesan.lfg.core.LineSearch
import io.github.beesan.lfg.core.ReadingStats
import io.github.beesan.lfg.core.SearchHistory
import io.github.beesan.lfg.data.Card
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.data.LineStore
import io.github.beesan.lfg.data.PictureKeeper
import io.github.beesan.lfg.Diagnostics
import io.github.beesan.lfg.dict.DictState
import io.github.beesan.lfg.dict.DictionarySource
import io.github.beesan.lfg.dict.DictionaryWorker
import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.lookup.CardButton
import io.github.beesan.lfg.lookup.LookupController
import io.github.beesan.lfg.lookup.LookupLine
import io.github.beesan.lfg.ocr.ModelState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import io.github.beesan.lfg.capture.DialogueSamples
import io.github.beesan.lfg.core.ShizukuGrants
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

data class SetupState(
    val serviceOn: Boolean = false,
    /** Installed by tapping an APK: Android greys out the switch until restricted settings are allowed. */
    val installedFromFile: Boolean = false,
    val anki: AnkiStatus = AnkiStatus.NOT_INSTALLED,
    val ankiTarget: AnkiTarget? = null,
    val ankiBusy: Boolean = false,
    val ankiError: String? = null,
    /** AnkiDroid has never synced: a first sync later keeps only one side, so it should happen before the first card. */
    val ankiNeverSynced: Boolean = false,
    /** Shizuku is running and can switch reading on with one tap. */
    val shizukuReady: Boolean = false,
) {
    fun complete(dictionary: DictState, reader: ModelState) =
        serviceOn && dictionary is DictState.Ready && reader is ModelState.Ready &&
            (anki == AnkiStatus.NOT_INSTALLED || (anki == AnkiStatus.READY && ankiTarget != null))
}

/** [progress] says how adding is going when there is more to say than "Adding…" (a Rubi dictionary's conversion). */
data class DictionariesState(val busy: Boolean = false, val error: String? = null, val progress: String? = null)

data class StatsState(
    val days: List<ReadingStats.DayTotals> = emptyList(),
    /** Each game's days, and every session. */
    val summary: ReadingStats.Summary = ReadingStats.Summary(emptyList(), emptyMap(), emptyList()),
    val cards: List<GameStats.CardMade> = emptyList(),
    val streaks: ReadingStats.Streaks = ReadingStats.Streaks(0, 0),
    /** The lines have been counted: until then an empty [days] means not yet, not nothing read. */
    val loaded: Boolean = false,
)

/** The newest [lines] with [query] in them, in one game or ([gameId] null) in all. */
data class FoundLines(
    val query: String,
    val gameId: String?,
    val lines: List<GameLine>,
    /** There are older ones too, not in [lines]. */
    val more: Boolean,
    /** Lines are kept of more than one game, so there is a choice of where to look. */
    val severalGames: Boolean,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    internal val app = application as App
    private val ui = app.getSharedPreferences("ui", Context.MODE_PRIVATE)

    private val _setup = MutableStateFlow(SetupState())
    val setup: StateFlow<SetupState> = _setup

    /** Shizuku, for the two grants it can give once (Settings › Help and diagnostics, and set-up's reading step). */
    val shizuku: StateFlow<ShizukuGrants.State> = ShizukuGrants.state
    private val _shizukuBusy = MutableStateFlow(false)
    val shizukuBusy: StateFlow<Boolean> = _shizukuBusy

    /** What went wrong the last time Shizuku was asked, or null. */
    private val _shizukuError = MutableStateFlow<String?>(null)
    val shizukuError: StateFlow<String?> = _shizukuError

    /** Asks Shizuku for both grants; [then] runs afterwards, given or not. */
    fun grantWithShizuku(then: () -> Unit = {}) {
        if (_shizukuBusy.value) return
        _shizukuBusy.value = true
        _shizukuError.value = null
        viewModelScope.launch {
            val failed = runCatching { ShizukuGrants.grant() }.getOrElse { it.message ?: "It didn't work" }
            _shizukuBusy.value = false
            _shizukuError.value = failed
            refresh()
            then()
        }
    }

    val dictionary: StateFlow<DictState> = app.dictionaries.state
    val fetchingDictionary: StateFlow<DictState?> = app.dictionaries.fetching
    val reader: StateFlow<ModelState> = app.models.screenAi
    val prefs: StateFlow<Prefs> = app.settings.prefs

    /** Settings › Profiles. */
    val profiles: StateFlow<List<io.github.beesan.lfg.Profile>> = app.profiles.list

    /** What came of asking for a profile's quick settings tile. */
    private val _profileMessage = MutableStateFlow<String?>(null)
    val profileMessage: StateFlow<String?> = _profileMessage

    fun useProfile(id: String) {
        _profileMessage.value = null
        app.profiles.use(id)
    }

    fun newProfile(language: io.github.beesan.lfg.core.Language) {
        _profileMessage.value = null
        app.profiles.add(language)
    }

    fun renameProfile(id: String, name: String) = app.profiles.rename(id, name)

    fun removeProfile(id: String) {
        _profileMessage.value = null
        app.profiles.remove(id)
    }

    fun profileTile(message: String?) {
        _profileMessage.value = message
    }

    /** Settings › Games and apps: each game given a profile, and the profile's id. */
    val gameProfiles: StateFlow<Map<String, String>> = app.profiles.games

    fun gameProfile(gameId: String, profileId: String?) = app.profiles.link(gameId, profileId)

    /** The newest lines; null until the store has answered, so an empty list really is empty. */
    private val recentLines: StateFlow<List<GameLine>?> =
        app.database.lines().recent(300).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val lines: StateFlow<List<GameLine>> = recentLines.map { it.orEmpty() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val linesLoaded: StateFlow<Boolean> = recentLines.map { it != null }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** What is searched for on Lines, and the one game it is searched for in; null for all of them. */
    private data class LineQuery(val text: String = "", val gameId: String? = null)

    private val lineQuery = MutableStateFlow(LineQuery())

    fun searchLines(text: String, gameId: String?) {
        lineQuery.value = LineQuery(text, gameId)
    }

    /** What a search on Lines found, newest first; null while nothing is searched for, or not looked for yet. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val foundLines: StateFlow<FoundLines?> = lineQuery.map { it.text.isBlank() }.distinctUntilChanged().flatMapLatest { none ->
        // Every line's text is held only while something is searched for.
        if (none) return@flatMapLatest flowOf(null)
        val all = app.database.lines().texts().map { texts -> texts.map { LineSearch.Entry(it.id, it.gameId, it.text) } }
        combine(all, lineQuery) { entries, query -> entries to query }.mapLatest { (entries, query) ->
            val found = LineSearch.search(entries, query.text, query.gameId)
            FoundLines(query.text, query.gameId, app.database.lines().byIds(found.ids), found.more, entries.any { it.gameId != entries[0].gameId })
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val games: StateFlow<List<Game>> =
        app.database.games().all().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Every game and app, the one read last first; those never read after, by name. */
    val recentGames: StateFlow<List<Game>> = combine(games, app.database.lines().gamesByLastRead()) { all, order ->
        val rank = order.withIndex().associate { (i, id) -> id to i }
        all.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val stats: StateFlow<StatsState> = combine(
        app.database.lines().stamps(), app.database.cards().madeByGame(), app.database.games().appIds(),
        app.settings.prefs.map { it.appsInReadingTime }.distinctUntilChanged(),
    ) { stamps, cards, apps, appsCount ->
        withContext(Dispatchers.Default) {
            val zone = ZoneId.systemDefault()
            val left = if (appsCount) emptySet() else apps.toSet()
            val all = stamps.filter { it.gameId !in left }.map { ReadingStats.Stamp(it.timestamp, ReadingStats.characters(it.text), it.gameId) }
            val summary = ReadingStats.summarise(all, zone)
            val days = summary.days
            StatsState(
                days = days,
                summary = summary,
                cards = cards,
                streaks = ReadingStats.streaks(days.map { it.day }, ReadingStats.dayOf(System.currentTimeMillis() / 1000.0, zone)),
                loaded = true,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatsState())

    /** Lookup in a stored line, for a card made after the session, or in a word typed on Search. */
    val lineLookup = LookupController(viewModelScope, { text, gameId -> app.dictionaries.lookup(text, app.characterNames.vnFor(gameId)) }, app.cards, app.anki, app.lines, app.wordAudio,
        prepare = ::searchLine, selection = { app.settings.prefs.value.picking },
        lookupKanji = { app.dictionaries.lookupKanji(it, app.settings.prefs.value.kanjiDictionary) },
        // A card that fails from a page is heard as over a game; the page's own buttons already click.
        heard = { if (it == io.github.beesan.lfg.lookup.Heard.CARD_MADE || it == io.github.beesan.lfg.lookup.Heard.CARD_FAILED) GameSounds.play(it) },
        markKnown = app::markKnown,
    )

    private val _styles = MutableStateFlow<List<EntryHtml.Style>>(emptyList())
    val styles: StateFlow<List<EntryHtml.Style>> = _styles

    private val _dictionaries = MutableStateFlow(DictionariesState())
    val dictionaries: StateFlow<DictionariesState> = _dictionaries

    private val _sources = MutableStateFlow<List<DictionarySource>>(emptyList())
    val sources: StateFlow<List<DictionarySource>> = _sources

    init {
        viewModelScope.launch { ShizukuGrants.state.collect { state -> _setup.update { it.copy(shizukuReady = state == ShizukuGrants.State.READY) } } }
        viewModelScope.launch { LfgAccessibilityService.running.collect { refresh() } }
        viewModelScope.launch { app.wordAudio.refreshInfo() }
        // Another profile, from here, a tile or the wheel: where its cards go in Anki is its own.
        viewModelScope.launch { app.profiles.list.map { all -> all.firstOrNull { it.inUse }?.id }.distinctUntilChanged().drop(1).collect { refresh() } }
        viewModelScope.launch {
            dictionary.collect {
                _styles.value = app.dictionaries.styles()
                _sources.value = withContext(Dispatchers.IO) { app.dictionaries.sources() }
            }
        }
    }

    /** Cards AnkiDroid refused when it was their turn, until the person tries them again or lets them go. */
    val refusedCards: StateFlow<List<Card>> = app.cards.waiting.refused.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun retryCards(cards: List<Card>) {
        viewModelScope.launch { runCatching { app.cards.waiting.retry(cards) } }
    }

    fun discardCards(cards: List<Card>) {
        viewModelScope.launch { app.cards.waiting.discard(cards) }
    }

    /** Re-reads everything Android or AnkiDroid may have changed while the app was away. */
    fun refresh() {
        ShizukuGrants.refresh()
        val status = app.anki.status()
        _setup.update {
            it.copy(
                serviceOn = LfgAccessibilityService.enabled(app),
                installedFromFile = installedFromFile(),
                anki = status,
                ankiTarget = app.anki.target,
            )
        }
        if (status == AnkiStatus.READY && app.anki.target == null) connectAnki()
        // AnkiDroid back (installed again, or its permission given again): cards made meanwhile go now.
        if (status == AnkiStatus.READY && app.anki.target != null) viewModelScope.launch { runCatching { app.cards.waiting.flush() } }
        if (status == AnkiStatus.READY) {
            viewModelScope.launch {
                val never = withContext(Dispatchers.IO) { runCatching { app.anki.neverSynced() }.getOrDefault(false) }
                _setup.update { it.copy(ankiNeverSynced = never) }
            }
        }
    }

    private fun installedFromFile(): Boolean = try {
        when (app.packageManager.getInstallSourceInfo(app.packageName).packageSource) {
            PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE, PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE -> true
            else -> false
        }
    } catch (_: Exception) {
        false
    }

    fun awaitService() = LfgAccessibilityService.awaitConnection(app)

    /** After the permission dialog, and for "Find automatically": pick where cards go and remember it. */
    fun connectAnki() {
        if (_setup.value.ankiBusy) return
        _setup.update { it.copy(ankiBusy = true, ankiError = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { app.anki.chooseTarget() } }
            _setup.update {
                it.copy(
                    ankiBusy = false,
                    anki = app.anki.status(),
                    ankiTarget = result.getOrNull() ?: it.ankiTarget,
                    ankiError = result.exceptionOrNull()?.let { e -> e.message ?: "AnkiDroid didn't respond." },
                )
            }
            if (result.isSuccess) app.cards.waiting.flush()
        }
    }

    data class AnkiOptions(
        val loading: Boolean = false,
        val models: List<AnkiModel> = emptyList(),
        val decks: List<Pair<Long, String>> = emptyList(),
    )

    private val _ankiOptions = MutableStateFlow(AnkiOptions())
    val ankiOptions: StateFlow<AnkiOptions> = _ankiOptions

    /** Loads all note types and decks installed in AnkiDroid for Settings › Anki. */
    fun loadAnkiOptions() {
        if (app.anki.status() != AnkiStatus.READY) return
        _ankiOptions.update { it.copy(loading = true) }
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { AnkiOptions(false, app.anki.listModels(), app.anki.listDecks()) }
            }
            _ankiOptions.value = loaded.getOrElse { AnkiOptions() }
        }
    }

    /** Switches cards to any AnkiDroid note type, pre-filling smart default field mappings. */
    fun chooseAnkiModel(model: AnkiModel) {
        val current = app.anki.target
        val deckId = current?.deckId ?: _ankiOptions.value.decks.firstOrNull()?.first ?: return
        val deckName = current?.deckName ?: _ankiOptions.value.decks.firstOrNull()?.second ?: app.anki.own.deck
        val family = when {
            app.anki.own.isThis(model.name, model.fields) -> Family.OWN
            else -> NoteTypes.family(model.name)?.takeIf { NoteTypes.coreMapped(it, model.fields) } ?: Family.CUSTOM
        }
        val mapping = if (family == Family.CUSTOM) NoteTypes.defaultMapping(Family.CUSTOM, model.fields) else emptyMap()
        val chosen = AnkiTarget(model.id, model.name, deckId, deckName, family, model.fields, created = false, mapping = mapping, custom = true)
        app.anki.saveTarget(chosen)
        _setup.update { it.copy(ankiTarget = chosen, ankiError = null) }
        viewModelScope.launch { runCatching { app.cards.waiting.flush() } }
    }

    /** Switches which AnkiDroid deck new cards are added to. */
    fun chooseAnkiDeck(deckId: Long, deckName: String) {
        val current = app.anki.target ?: return
        val chosen = current.copy(deckId = deckId, deckName = deckName, custom = true)
        app.anki.saveTarget(chosen)
        _setup.update { it.copy(ankiTarget = chosen, ankiError = null) }
    }

    /** Maps one LFG card slot to a field of the current note type, or clears it when [fieldName] is null. */
    fun setAnkiField(slot: Slot, fieldName: String?) {
        val current = app.anki.target ?: return
        val next = LinkedHashMap(current.mapping.ifEmpty { NoteTypes.defaultMapping(current.family, current.fields) })
        if (fieldName == null) next.remove(slot.name) else next[slot.name] = fieldName
        val chosen = current.copy(mapping = next, custom = true)
        app.anki.saveTarget(chosen)
        _setup.update { it.copy(ankiTarget = chosen, ankiError = null) }
    }

    /** Gives a field of the note type one dictionary's entry alone, or takes it back when [title] is null. */
    fun setAnkiDictionaryField(field: String, title: String?) {
        val current = app.anki.target ?: return
        val next = LinkedHashMap(current.dictionaryFields)
        if (title == null) next.remove(field) else next[field] = title
        val chosen = current.copy(dictionaryFields = next, custom = true)
        app.anki.saveTarget(chosen)
        _setup.update { it.copy(ankiTarget = chosen, ankiError = null) }
    }

    /** Resets field mappings for the current note type back to its defaults. */
    fun resetAnkiMapping() {
        val current = app.anki.target ?: return
        val next = if (current.family == Family.CUSTOM) NoteTypes.defaultMapping(Family.CUSTOM, current.fields) else emptyMap()
        val chosen = current.copy(mapping = next, dictionaryFields = emptyMap())
        app.anki.saveTarget(chosen)
        _setup.update { it.copy(ankiTarget = chosen, ankiError = null) }
    }

    /** The starter set, asked for from Settings › Dictionaries: what is missing of it is downloaded behind the page. */
    fun fetchStarterDictionaries() {
        app.dictionaries.requestDefaults()
        DictionaryWorker.start(app, replace = true, wifiOnly = app.settings.prefs.value.wifiOnly)
    }

    fun starterMissing(): List<String> = app.dictionaries.defaultsMissing().map { it.name }

    /** The starter set's size in MB when all of it is missing; null when only part is, whose size is not known. */
    fun starterMegabytes(): Long? {
        val learning = app.settings.prefs.value.learning
        val missing = app.dictionaries.defaultsMissing()
        return if (missing.size == io.github.beesan.lfg.dict.DefaultDictionaries.of(learning).size) {
            io.github.beesan.lfg.dict.DefaultDictionaries.bytes(learning) / 1_000_000
        } else {
            null
        }
    }

    /** "Check now" on Settings › Dictionaries: every dictionary that can be updated is asked about behind the page. */
    fun checkDictionaryUpdates() = io.github.beesan.lfg.dict.DictionaryUpdateWorker.now(app)

    fun dictionaryUpdatesCheckedAt(): Long = app.dictionaries.updatesCheckedAt()

    fun retryDownloads() = DictionaryWorker.start(app, replace = true, wifiOnly = app.settings.prefs.value.wifiOnly)

    /** Waits for Wi-Fi, or not, from now on; downloads still to do start again under the new rule. */
    fun setWifiOnly(on: Boolean) {
        app.settings.update { it.copy(wifiOnly = on) }
        if (app.dictionaries.defaultsPending() || app.dictionaries.state.value !is DictState.Ready || !app.models.screenAiReads(Language.of(app.settings.prefs.value.language))) {
            DictionaryWorker.start(app, replace = true, wifiOnly = on)
        }
    }

    // ── set-up ───────────────────────────────────────────────────────────────

    /** The controller the device has or is connected to, by its name; null for none. Looked for while set-up asks about one. */
    private val _pad = MutableStateFlow(findPad())
    val pad: StateFlow<String?> = _pad

    fun lookForPad() {
        _pad.value = findPad()
    }

    private fun findPad(): String? {
        val gamepad = android.view.InputDevice.SOURCE_GAMEPAD
        for (id in android.view.InputDevice.getDeviceIds()) {
            val device = android.view.InputDevice.getDevice(id) ?: continue
            if (!device.isVirtual && device.sources and gamepad == gamepad) return device.name?.takeIf { it.isNotBlank() } ?: "a controller"
        }
        return null
    }

    /** The buttons pressed at "Pick your LFG button", as [io.github.beesan.lfg.core.Shortcut] saves them; null before any. */
    private val _shortcutPressed = MutableStateFlow<String?>(null)
    val shortcutPressed: StateFlow<String?> = _shortcutPressed
    private val held = LinkedHashSet<Int>()
    private var chord = emptySet<Int>()

    /**
     * A button went down or up while set-up asks for the shortcut. The answer is every button that was
     * down together, taken when the first of them is let go. Returns whether the press was the answer's:
     * the D-pad is not, so the page can still be moved about. A face button is given here only once it was held
     * ([io.github.beesan.lfg.core.Shortcut.FACE]), with any other button still down.
     */
    fun shortcutKey(code: Int, down: Boolean): Boolean {
        if (!android.view.KeyEvent.isGamepadButton(code) || !io.github.beesan.lfg.core.Shortcut.allowed(code)) return false
        if (down) {
            if (held.isEmpty()) chord = emptySet()
            held += code
            chord = chord + code
        } else {
            held -= code
            if (chord.isNotEmpty()) io.github.beesan.lfg.core.Shortcut.of(chord.take(2))?.let { _shortcutPressed.value = it }
        }
        return true
    }

    /** A face button held at "Pick your LFG button": it is the answer, with whatever other button is down with it. */
    fun shortcutHeld(code: Int) {
        val keys = (held.toList() + code).distinct().take(2)
        io.github.beesan.lfg.core.Shortcut.of(keys)?.let { _shortcutPressed.value = it }
        held.clear()
        chord = emptySet()
    }

    /** The shortcut's step was left: the next visit starts from what is saved. */
    fun forgetShortcutPressed() {
        held.clear()
        chord = emptySet()
        _shortcutPressed.value = null
    }

    // ── lines ────────────────────────────────────────────────────────────────

    /** The stored line open in [lineLookup]. */
    internal var opened: GameLine? = null

    fun openLine(line: GameLine) {
        opened = line
        _translation.value = TranslationState(line.translation)
        _explanation.value = ExplainState(app.explainer.kept(line.id))
        // Explained long ago, it is not in memory: it is read from the line's row.
        viewModelScope.launch {
            val kept = app.explainer.conversation(line.id)
            if (opened?.id == line.id && _explanation.value.talk == null) _explanation.update { it.copy(talk = kept) }
        }
        lineLookup.setLines(listOf(LookupLine(line.lineText, line.id, picture(line), line.gameName, gameId = line.gameId)))
    }

    /** The screen's picture is cleared after two weeks; the line's own picture stays and stands in for it. */
    private fun picture(line: GameLine): String? =
        line.screenshotPath?.takeIf { File(it).isFile } ?: line.cropPath?.takeIf { File(it).isFile }

    // ── translation, explain, ask & recap (methods in MainViewModelAi.kt) ───

    /** The open line's translation: kept, being asked for, or what went wrong. */
    /** [writing]: what the model has written so far, while [busy]. */
    data class TranslationState(val text: String? = null, val busy: Boolean = false, val error: String? = null, val writing: String? = null)

    internal val _translation = MutableStateFlow(TranslationState())
    val translation: StateFlow<TranslationState> = _translation

    /**
     * The open line's explanation and what was asked about it since ([talk]): being explained ([busy]) or
     * why it was not ([error]); the question waiting for its answer ([asking]) or why it got none ([askError]).
     */
    data class ExplainState(
        val talk: Explainer.Conversation? = null,
        val busy: Boolean = false,
        val error: String? = null,
        val asking: String? = null,
        val askError: String? = null,
        /** What has been written so far of the explanation, while [busy]. */
        val writing: String? = null,
        /** What has been written so far of the answer to [asking]. */
        val answering: String? = null,
    )

    /** The lines explained, as far as memory holds them: marked in the list of lines. */
    val explained: StateFlow<Map<String, Explainer.Conversation>> get() = app.explainer.conversations

    internal val _explanation = MutableStateFlow(ExplainState())
    val explanation: StateFlow<ExplainState> = _explanation

    /** What "Test the key" found: a translation of a sample line, or what went wrong. */
    internal val _keyTest = MutableStateFlow<Pair<Boolean, String>?>(null)
    val keyTest: StateFlow<Pair<Boolean, String>?> = _keyTest

    /** What "List models" found for another service: asking, then its names or what went wrong, for [AiModelList.at]. */
    data class AiModelList(val names: List<String> = emptyList(), val asking: Boolean = false, val why: String? = null, val at: String = "")

    internal val _aiModels = MutableStateFlow(AiModelList())
    val aiModels: StateFlow<AiModelList> = _aiModels

    /** A game's questions, newest first, and the one being asked. */
    data class AskState(
        val gameId: String? = null,
        val history: List<QuestionRow> = emptyList(),
        val busy: Boolean = false,
        val error: String? = null,
        /** The question being answered, and what has been written of its answer so far. */
        val question: String? = null,
        val writing: String? = null,
    )

    internal val _asking = MutableStateFlow(AskState())
    val asking: StateFlow<AskState> = _asking

    /** A game's recap: the one kept, or being written, or what went wrong, plus follow-up Q&A. */
    data class RecapState(
        val gameId: String? = null,
        val recap: Recap? = null,
        val model: String = "",
        val writtenAt: Long = 0,
        val busy: Boolean = false,
        val error: String? = null,
        val talk: io.github.beesan.lfg.ask.Recapper.Talk = io.github.beesan.lfg.ask.Recapper.Talk(),
        val asking: String? = null,
        val askError: String? = null,
        val answering: String? = null,
        /** Recap text currently shown on the overlay (such as Scene) when opened from over a game to ask about it. */
        val currentRecap: String? = null,
    )

    internal val _recap = MutableStateFlow(RecapState())
    val recap: StateFlow<RecapState> = combine(_recap, app.recapper.talks) { state, talks ->
        val id = state.gameId
        if (id == null) state else state.copy(talk = talks[id] ?: io.github.beesan.lfg.ask.Recapper.Talk())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RecapState())

    /** The recap being written for each game: the page opened again meanwhile waits for that one, and asks for no other. */
    internal val recapsWriting = HashMap<String, Job>()

    // ── wheel, backup & game names (methods in MainViewModelTools.kt) ───────

    /** Every wheel kept: the shared one under [io.github.beesan.lfg.Wheels.SHARED], and each game's own under its id. */
    val wheels = app.wheels.sets

    /** Whose wheel Settings › Wheel is about: a game's id, or [io.github.beesan.lfg.Wheels.SHARED]. */
    internal val _wheelGame = MutableStateFlow(io.github.beesan.lfg.Wheels.SHARED)
    val wheelGame: StateFlow<String> = _wheelGame

    /** What saving or loading a wheel's file did, or what went wrong. */
    internal val _wheelMessage = MutableStateFlow<String?>(null)
    val wheelMessage: StateFlow<String?> = _wheelMessage

    /** What saving or loading a transfer file for the desktop app did, or what went wrong. */
    internal val _transferMessage = MutableStateFlow<String?>(null)
    val transferMessage: StateFlow<String?> = _transferMessage

    /** What the last backup, export or restore did, or what went wrong. */
    internal val _backupMessage = MutableStateFlow<String?>(null)
    val backupMessage: StateFlow<String?> = _backupMessage

    /** A backup picked to restore from, waiting for "Restore" to be pressed. */
    internal val _pendingRestore = MutableStateFlow<Uri?>(null)
    val pendingRestore: StateFlow<Uri?> = _pendingRestore

    internal val _gameNameStatus = MutableStateFlow<Map<String, String>>(emptyMap())
    /** What each source's folder holds, in words, by source. */
    val gameNameStatus: StateFlow<Map<String, String>> = _gameNameStatus

    internal val _steamTest = MutableStateFlow<String?>(null)
    val steamTest: StateFlow<String?> = _steamTest

    // ── search ───────────────────────────────────────────────────────────────

    /** Looks [text] up from its first character, in [lineLookup], as a word typed on the Search page. */
    fun search(text: String) {
        opened = null
        val word = text.trim()
        lineLookup.setLines(if (word.isEmpty()) emptyList() else listOf(LookupLine(word, null, null, "", fromApp = true, source = LineStore.SOURCE_SELECTION)))
        if (word.isNotEmpty()) lineLookup.select(0, 0)
    }

    /**
     * A card needs its line: a word typed on Search is kept as a line when a card is made of it, and not before, under
     * an app of its own. Not under LFG's own name, which is the tutorial's.
     */
    private suspend fun searchLine(line: LookupLine): LookupLine = withContext(Dispatchers.IO) {
        val game = app.lines.gameFor("${app.packageName}.search", "Search", app = true)
        line.copy(lineId = app.lines.saveLine(game, line.text, LineStore.SOURCE_SELECTION).id, gameName = game.title, gameId = game.id)
    }

    // ── dictionaries ─────────────────────────────────────────────────────────

    /** "Add dictionary…": the picked Yomitan zip, or Rubi .vjdict, is copied in and imported. */
    fun addDictionary(uri: Uri) {
        if (_dictionaries.value.busy) return
        _dictionaries.value = DictionariesState(busy = true)
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                val copy = File(app.cacheDir, "import-${System.currentTimeMillis()}.zip")
                try {
                    app.contentResolver.openInputStream(uri)?.use { input -> copy.outputStream().use { input.copyTo(it) } }
                        ?: return@withContext "Couldn't open the file."
                    app.dictionaries.addPicked(copy, displayName(uri)) { _dictionaries.value = DictionariesState(busy = true, progress = it) }
                } catch (e: Exception) {
                    e.message ?: "Couldn't read the file."
                } finally {
                    copy.delete()
                }
            }
            _dictionaries.value = DictionariesState(error = error)
        }
    }

    /** The picked file's own name (`plaintext.vjdict`), or empty. */
    private fun displayName(uri: Uri): String = try {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    } catch (_: Exception) {
        null
    } ?: ""

    val wordAudio = app.wordAudio.info

    /** "Add word audio…": local-audio-yomichan's android.db, copied in. */
    fun addWordAudio(uri: Uri) {
        if (_dictionaries.value.busy) return
        _dictionaries.value = DictionariesState(busy = true, progress = "Copying word audio…")
        viewModelScope.launch {
            val error = app.wordAudio.install({ app.contentResolver.openInputStream(uri) }) {
                _dictionaries.value = DictionariesState(busy = true, progress = it)
            }
            _dictionaries.value = DictionariesState(error = error)
        }
    }

    fun removeWordAudio() = viewModelScope.launch(Dispatchers.IO) { app.wordAudio.remove() }

    fun moveDictionary(title: String, up: Boolean) = viewModelScope.launch { app.dictionaries.move(title, up) }
    fun removeDictionary(title: String) = viewModelScope.launch { app.dictionaries.remove(title) }

    /** What each dictionary is on cards, by title, as set on its row. */
    val dictionaryKinds = app.dictionaries.kinds

    fun setDictionaryKind(title: String, kind: io.github.beesan.lfg.anki.DictionaryKind) = app.dictionaries.setKind(title, kind)

    fun mediaBlocking(dictionary: String, path: String): ByteArray? = app.dictionaries.mediaBlocking(dictionary, path)

    // ── settings, storage, dialogue, boxes & names (methods in MainViewModelTools.kt) ──

    /** Bumped each time Search is opened from the wheel, so the page starts empty even if it was left open. */
    val searchFresh = MutableStateFlow(0)

    /** The words last looked up on Search in the language being learnt, newest first. */
    val searchHistory = MutableStateFlow(readSearchHistory())

    private fun searchHistoryKey() = "search_history." + app.settings.prefs.value.learning.tag

    private fun readSearchHistory(): List<String> = SearchHistory.read(ui.getString(searchHistoryKey(), null))

    /** Search's list, read again for the language being learnt now. */
    fun refreshSearchHistory() {
        searchHistory.value = readSearchHistory()
    }

    /** [word] was looked up on Search: it goes first in the list. */
    fun rememberSearch(word: String) {
        val next = SearchHistory.add(readSearchHistory(), word)
        ui.edit().putString(searchHistoryKey(), SearchHistory.write(next)).apply()
        searchHistory.value = next
    }

    fun clearSearchHistory() {
        ui.edit().remove(searchHistoryKey()).apply()
        searchHistory.value = emptyList()
    }

    fun updatePrefs(change: (Prefs) -> Prefs) = app.settings.update(change)

    /** Off puts every line found to be interface text back in Lines and the stats; on finds them afresh. */
    fun setInterfaceApart(on: Boolean) {
        app.settings.update { it.copy(interfaceApart = on) }
        if (!on) viewModelScope.launch(Dispatchers.IO) { app.database.lines().forgetInterface() }
    }

    fun downloadScreenAi() = viewModelScope.launch { app.models.ensureScreenAi() }

    /** What each kind of thing LFG keeps takes on this device, and the last clean-up's result. */
    data class StorageState(val usage: PictureKeeper.Usage? = null, val message: String? = null)

    internal val _storage = MutableStateFlow(StorageState())
    val storage: StateFlow<StorageState> = _storage

    /** The dialogue kept for training a better reader: how much, and the zip made to send it. */
    data class DialogueState(
        val kept: DialogueSamples.Kept? = null,
        val busy: Boolean = false,
        val zip: File? = null,
        val message: String? = null,
    )

    internal val _dialogue = MutableStateFlow(DialogueState())
    val dialogue: StateFlow<DialogueState> = _dialogue

    internal val _diagnostics = MutableStateFlow<String?>(null)
    val diagnostics: StateFlow<String?> = _diagnostics

    /** The dialogue box drawn for each game, by its id: box 1. */
    val dialogueBoxes = app.dialogueBoxes.boxes

    /** Each game's boxes after the dialogue box, by its id: box 2 onwards. */
    val extraBoxes = app.extraBoxes.boxes

    /** Each game's choice box, by its id: where the route guide looks for menu answers. */
    val choiceBoxes = app.choiceBoxes.boxes

    /** A box being drawn in Settings: the game, which of its boxes, and the picture it is drawn on. */
    data class BoxDraw(val game: Game, val slot: Int, val path: String?)

    internal val _boxDraw = MutableStateFlow<BoxDraw?>(null)
    val boxDraw: StateFlow<BoxDraw?> = _boxDraw

    /** Character-name builds under way or failed, by VNDB ID. */
    val nameBuilds: StateFlow<Map<String, io.github.beesan.lfg.names.CharacterNames.Build>> = app.characterNames.builds

    /** The search on a game's page for its visual novel. */
    data class VnSearch(
        val gameId: String? = null,
        val searching: Boolean = false,
        val results: List<io.github.beesan.lfg.names.VnResult> = emptyList(),
        val error: String? = null,
        val searched: Boolean = false,
    )

    /** Games that can have a visual novel (not ordinary apps), the one read last first. */
    val namesGames: StateFlow<List<Game>> = recentGames.map { all -> all.filter { !it.app && it.packageName != app.packageName } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    internal val _vnSearch = MutableStateFlow(VnSearch())
    val vnSearch: StateFlow<VnSearch> = _vnSearch

    /** The VNDB search going on: a newer one, or another game's, replaces it, and its late answer is not shown. */
    internal var vnSearching: Job? = null

    companion object {
        fun dayLabel(day: LocalDate, today: LocalDate): String = when (day) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> "${day.dayOfMonth} ${day.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())} ${day.year}"
        }
    }
}
