// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import android.app.Application
import io.github.beesan.lfg.core.Language
import io.github.beesan.lfg.anki.AnkiBridge
import io.github.beesan.lfg.anki.CardMaker
import io.github.beesan.lfg.anki.MediaAttacher
import io.github.beesan.lfg.anki.Speech
import io.github.beesan.lfg.data.LfgDatabase
import io.github.beesan.lfg.games.GameFinder
import io.github.beesan.lfg.data.LineStore
import io.github.beesan.lfg.dict.DictState
import io.github.beesan.lfg.dict.DictionaryRepository
import io.github.beesan.lfg.dict.WordAudio
import io.github.beesan.lfg.dict.DictionaryWorker
import io.github.beesan.lfg.ocr.ModelStore
import io.github.beesan.lfg.ocr.ScreenAi
import io.github.beesan.lfg.data.PictureKeeper
import io.github.beesan.lfg.widget.StatsWidgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.Intent
import io.github.beesan.lfg.ask.OpenRouter
import io.github.beesan.lfg.backup.BackupWorker
import io.github.beesan.lfg.ask.Asker
import io.github.beesan.lfg.ask.Recapper
import io.github.beesan.lfg.ask.Translator
import io.github.beesan.lfg.ask.PromptContext
import io.github.beesan.lfg.dict.LineWords
import io.github.beesan.lfg.names.Cast
import java.io.File

/** The app's few long-lived parts, shared by the screens and the accessibility service. */
class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val database by lazy { LfgDatabase.open(this) }
    val lines by lazy {
        LineStore(database, language = { settings.prefs.value.learning.tag }) { line ->
            // The reading speed test's lines are nobody's reading: not counted, and not sent to be translated.
            if (line.source == LineStore.SOURCE_PRACTICE) return@LineStore
            StatsWidgets.requestUpdate(this)
            michi.onNews()
            // "Every line": each new line is translated as it is read, behind the reading. A menu label is not a line.
            val prefs = settings.prefs.value
            if (!line.interfaceText && prefs.translate == Prefs.TRANSLATE_EVERY && prefs.translateReady) {
                scope.launch {
                    // A line in another language (a Japanese game's English menu, a romanised name) is not sent by itself.
                    // Asked for by hand, it is translated all the same.
                    if (languageId.elsewhere(line.lineText, Language.orJapanese(line.language))) return@launch
                    try {
                        translator.translate(line)
                    } catch (_: OpenRouter.Failure) {
                        // The line stays untranslated; "Translate" on it says what went wrong.
                    }
                }
            }
        }
    }
    val languageId by lazy { io.github.beesan.lfg.ask.LineLanguageId() }
    val translator: Translator by lazy {
        Translator(database.lines(), io.github.beesan.lfg.ask.OfflineTranslator(), { settings.prefs.value }, promptContext) { lineId, before -> cards.refreshTranslation(lineId, before) }
    }
    val explainer by lazy {
        io.github.beesan.lfg.ask.Explainer(database, { settings.prefs.value }, promptContext) { lineId -> cards.refreshExplained(lineId) }
            .also { made -> scope.launch(Dispatchers.IO) { made.load() } }
    }
    val recapper by lazy { Recapper(database.lines(), database.recaps(), { settings.prefs.value }, extra = promptContext) }
    val asker by lazy { Asker(database, { settings.prefs.value }, extra = promptContext) }

    /** The characters lines name, and a line's words with their readings, for the AI prompts. */
    val promptContext: PromptContext by lazy {
        object : PromptContext {
            override suspend fun cast(gameId: String, lines: List<String>): String = told("cast") {
                Cast.block(Cast.named(characterNames.cast(gameId), lines.joinToString("\n")))
            }

            override suspend fun askCast(gameId: String, lines: List<String>, question: String): String = told("cast") {
                if (!settings.prefs.value.namesSpoilers) return@told cast(gameId, lines)
                Cast.block(Cast.forAsk(characterNames.cast(gameId), lines.joinToString("\n"), question), "Characters of this game")
            }

            override suspend fun words(line: io.github.beesan.lfg.data.GameLine): String = told("words") {
                val language = Language.orJapanese(line.language)
                // The dictionaries are only the language being learnt's.
                if (!LineWords.readable(language) || language != settings.prefs.value.learning) return@told ""
                val vn = characterNames.vnFor(line.gameId)
                LineWords.block(line.lineText, LineWords.split(line.lineText, language) { dictionaries.lookup(it, vn, maxResults = 1).firstOrNull() }, language)
            }

            /** A block that could not be made is left out: the question is still worth asking without it. */
            private suspend fun told(what: String, make: suspend () -> String): String = try {
                make()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("LfgPrompts", "the prompt's $what were left out", e)
                ""
            }
        }
    }
    val dictionaries by lazy {
        DictionaryRepository(this, { Language.of(settings.prefs.value.language) }) { old, new ->
            // The kanji dictionary picked by hand is the same one after its update.
            if (settings.prefs.value.kanjiDictionary == old) settings.update { it.copy(kanjiDictionary = new) }
        }
    }
    val wordAudio by lazy { WordAudio(this) }
    val anki by lazy { AnkiBridge(this) }
    val knownWords by lazy { KnownWords(this) }
    val settings by lazy { Settings(this) }
    val dialogueBoxes by lazy { DialogueBoxes(this) }
    val extraBoxes by lazy { ExtraBoxes(this) }
    val choiceBoxes by lazy { DialogueBoxes(this, DialogueBoxes.CHOICES) }
    val wheels by lazy { Wheels(this) }
    val profiles by lazy { Profiles(this, settings, anki, scope) }
    val speech by lazy { Speech(this) { settings.prefs.value.learning } }
    val media by lazy { MediaAttacher(this, scope, anki, database, { settings.prefs.value }, speech) }
    val lineAsker by lazy { io.github.beesan.lfg.ask.LineAsker(database, promptContext) { settings.prefs.value } }
    val cards: CardMaker by lazy {
        CardMaker(
            anki, database, lines, { settings.prefs.value }, media, File(filesDir, "media"), wordAudio, { translator },
            onCard = { StatsWidgets.requestUpdate(this); michi.onNews() }, kindOf = { dictionaries.kindOf(it).code },
        )
    }
    val models by lazy { ModelStore(this) }
    val pictures by lazy { PictureKeeper(database, filesDir) }
    val gameFinder by lazy { GameFinder(this, scope) { settings.prefs.value } }
    val routeGuides by lazy {
        io.github.beesan.lfg.guide.RouteGuides(this, scope, { settings.prefs.value }, { database.games().byId(it) }, { characterNames.castWithFaces(it) })
    }
    val characterNames by lazy { io.github.beesan.lfg.names.CharacterNames(this, database, dictionaries, scope, { settings.prefs.value }, onBuilt = { deviceChecks.onNames(it) }) }

    /** Sending the reading history to a Michi (Settings › Michi). */
    val michi by lazy { io.github.beesan.lfg.michi.Michi(this) }

    /** What the device check found (Settings › Help and diagnostics). */
    val deviceChecks by lazy { io.github.beesan.lfg.capture.DeviceChecks(this) }

    /** Puts an entry's word on the list of known words of the language being learnt, or takes it off. */
    fun markKnown(entry: io.github.beesan.lfg.dict.Entry) = knownWords.toggle(settings.prefs.value.learning.tag, entry)

    override fun onCreate() {
        super.onCreate()
        // A reading service a force-stop took off goes back on, where LFG has the grant for it; Shizuku is looked for.
        io.github.beesan.lfg.core.Grants.onAppStart(this)
        io.github.beesan.lfg.core.ShizukuGrants.init(this)
        // The dictionaries are already downloading when the set-up screen first shows; any that failed are tried again.
        val readerMissing = !models.screenAiReads(Language.of(settings.prefs.value.language)) && ScreenAi.available()
        if (dictionaries.state.value is DictState.Missing || dictionaries.defaultsPending() || readerMissing) DictionaryWorker.start(this, wifiOnly = settings.prefs.value.wifiOnly)
        scope.launch(Dispatchers.IO) { models.forgetMeiki() }
        // Android is shown the quick settings tile of each profile there is.
        scope.launch { profiles.syncTiles() }
        // Another language to learn, at set-up or in Settings: its dictionaries are the ones in use, and are fetched if it has none.
        scope.launch {
            settings.prefs.map { it.language }.distinctUntilChanged().drop(1).collect {
                dictionaries.onLanguage()
                // A language in a script the reader's files do not hold yet has those fetched too.
                val readerMissing = !models.screenAiReads(Language.of(it)) && ScreenAi.available()
                if (dictionaries.state.value is DictState.Missing || readerMissing) DictionaryWorker.start(this@App, replace = true, wifiOnly = settings.prefs.value.wifiOnly)
            }
        }
        // With a key, lines get translated: what translating them with no internet needs is fetched while there is some.
        scope.launch {
            settings.prefs.map { listOf(it.aiReady, it.language, it.translateInto, it.wifiOnly, it.translate) }.distinctUntilChanged().collect { translator.prepareOffline() }
        }
        // The app's own sounds: read once, and as loud as Settings › Appearance says.
        scope.launch(Dispatchers.IO) { io.github.beesan.lfg.ui.GameSounds.load(this@App) }
        io.github.beesan.lfg.ui.Headphones.follow(this)
        scope.launch {
            settings.prefs.map { it.gameSounds to it.soundVolume }.distinctUntilChanged().collect { (on, volume) ->
                io.github.beesan.lfg.ui.GameSounds.enabled = on
                io.github.beesan.lfg.ui.GameSounds.level = volume / 100f
                io.github.beesan.lfg.ui.ButtonSounds.level = volume / 100f
            }
        }
        // The widgets measure against the goals and draw in the chosen colours, so they redraw as soon as one changes.
        scope.launch { settings.prefs.map { listOf(it.goals, it.goalCards, it.colours, it.theme, it.widgetSize, it.appsInReadingTime, it.interfaceApart) }.distinctUntilChanged().drop(1).collect { StatsWidgets.update(this@App) } }
        // WorkManager keeps the automatic backup across restarts; it changes only when the setting does.
        scope.launch {
            var first = true
            settings.prefs.map { it.backupEvery }.distinctUntilChanged().collect { every ->
                // At start only made sure of: a restore brings the setting without its schedule.
                if (first) withContext(Dispatchers.IO) { BackupWorker.ensure(this@App, every) } else BackupWorker.schedule(this@App, every)
                first = false
            }
        }
        // A backup folder LFG may no longer write to, as after settings put back on another device, is asked for again.
        scope.launch(Dispatchers.IO) { forgetLostBackupFolder() }
        scope.launch { settings.prefs.map { it.learning.tag }.distinctUntilChanged().collect { io.github.beesan.lfg.dict.EntryHtml.lang = it } }
        // Sentence audio and animated pictures both off: screen capture stops, and Android's notification of it goes.
        scope.launch {
            settings.prefs.map { it.sentenceAudio || it.animatedPicture }.distinctUntilChanged().collect { on ->
                if (!on && io.github.beesan.lfg.capture.SoundCapture.running.value) io.github.beesan.lfg.capture.SoundCapture.stop(this@App)
            }
        }
        // The same for the daily look for newer dictionaries, which is also set going on a first start.
        scope.launch { settings.prefs.map { it.updateDictionaries to it.wifiOnly }.distinctUntilChanged().collect { (on, wifi) -> io.github.beesan.lfg.dict.DictionaryUpdateWorker.schedule(this@App, on, wifi) } }
        scope.launch(Dispatchers.IO) { michi.start() }
        // And for the daily look for a newer LFG. It is fetched, and waits for a tap to be installed.
        scope.launch { settings.prefs.map { it.updateApp to it.wifiOnly }.distinctUntilChanged().collect { (on, wifi) -> io.github.beesan.lfg.update.UpdateWorker.schedule(this@App, on, wifi) } }
    }

    /**
     * The backup folder goes when Android keeps no leave for LFG to write to it: the automatic backup would fail there
     * every night unseen. The Backup page then asks for a folder.
     */
    private fun forgetLostBackupFolder() {
        val folder = settings.prefs.value.backupFolder
        if (folder.isEmpty()) return
        // When Android cannot say, the folder stays.
        val leave = runCatching { contentResolver.persistedUriPermissions.any { it.isWritePermission && it.uri.toString() == folder } }.getOrDefault(true)
        if (!leave) settings.update { if (it.backupFolder == folder) it.copy(backupFolder = "") else it }
    }

    /** Starts the app again from its first screen: after a restore, which replaced the database under it. */
    fun restart() {
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        }
        Runtime.getRuntime().exit(0)
    }
}
