// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import io.github.beesan.lfg.App
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.CaptureProof
import io.github.beesan.lfg.core.GameArrivals
import io.github.beesan.lfg.core.GameStats
import io.github.beesan.lfg.core.GameWelcome
import io.github.beesan.lfg.core.LookPace
import io.github.beesan.lfg.core.LookupPress
import io.github.beesan.lfg.core.Perf
import io.github.beesan.lfg.core.ReadingStats
import io.github.beesan.lfg.core.ScreenshotLimit
import io.github.beesan.lfg.core.ShortcutHold
import io.github.beesan.lfg.core.Updates
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.dict.FoldedDictionaries
import io.github.beesan.lfg.games.Hosts
import io.github.beesan.lfg.lookup.CardButton
import io.github.beesan.lfg.lookup.LookupController
import io.github.beesan.lfg.lookup.LookupLine
import io.github.beesan.lfg.overlay.GuideCommand
import io.github.beesan.lfg.overlay.OverlayHost
import io.github.beesan.lfg.overlay.earlierLine
import io.github.beesan.lfg.overlay.guideOn
import io.github.beesan.lfg.overlay.onGuide
import io.github.beesan.lfg.overlay.tell
import io.github.beesan.lfg.ui.GameSounds
import io.github.beesan.lfg.ui.GameWelcomeActivity
import io.github.beesan.lfg.ui.MainActivity
import io.github.beesan.lfg.widget.StatsWidgets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.ZoneId
import java.util.concurrent.Executors

/**
 * The one switch. This service takes pictures of the game's screen, draws the
 * strips, mark, popup and panel over it, and hears controller buttons, all
 * without a further prompt.
 */
class LfgAccessibilityService : AccessibilityService() {
    /**
     * A task that throws (a full disk, a database error, AnkiDroid going away) is logged and the
     * rest carries on: uncaught, it would take the whole app down with it, game reading and all.
     */
    internal val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, e -> Log.e(TAG, "a service task failed", e) },
    )
    internal lateinit var app: App
    internal lateinit var pipeline: ReadingPipeline
    internal lateinit var controller: LookupController
    internal lateinit var overlays: OverlayHost

    /** The game in front right now, or null: where its window is, and its row. */
    internal data class Front(
        val game: Game, val displayId: Int, val windowId: Int, val bounds: Rect,
        /** Where other windows lie over the game: a system dialog, the keyboard. Text there is not the game's. */
        val covered: List<Box>,
    )

    internal var front: Front? = null

    /** The game in front, for the panel's heading; null when none is. */
    private val frontGame = MutableStateFlow<Game?>(null)

    /** Which game came to the front last, so its profile ([io.github.beesan.lfg.Profiles.forGame]) is taken up once as it comes. */
    private val arrivals = GameArrivals()

    /** The screens this app's own pages are in front on: the lines' screen gives way to them there. */
    internal var ownAppOn: Set<Int> = emptySet()
    internal val packageOfWindow = HashMap<Int, String>()
    internal val games = HashMap<String, Game>()

    /** Rows of games named inside an emulator, by package and key. */
    internal val namedGames = HashMap<String, Game>()
    internal val unread = HashSet<String>()
    internal val lastFullscreen = HashMap<String, Long>()

    /** Whether a window shows an ordinary app's text items, by window id, with when it was last looked at. */
    internal val textItems = HashMap<Int, Pair<Long, Boolean>>()
    internal var ignored: Set<String> = emptySet()

    private var styles: List<EntryHtml.Style> = emptyList()
    private val down = HashSet<Int>()
    private var chordFired = false

    /** When the shortcut's last button was let go, after a press of both. */
    private var chordEndedAt = 0L

    /** Whether the press of the one-button shortcut now held is ours, so its release is too. */
    internal var oneButtonOurs = false

    /** One of the pair of the shortcut has been let go since the pair was pressed. */
    private var chordLetGo = false

    internal val shortcutHold = ShortcutHold { app.settings.prefs.value.wheelHoldMs.toLong() }
    internal var holdJob: Job? = null

    /** Whether a press of the shortcut opens lookup at once or waits for the screen to be read; the game it was made over, and its time running out. */
    internal val lookupPress = LookupPress()
    internal var pressedOver: String? = null
    internal var pressRunsOut: Job? = null

    /** When Android gives a picture next, whichever reading asks for it; and how long the pause between two looks at the game is. */
    internal val screenshotLimit = ScreenshotLimit()
    private val pace = LookPace(screenshotLimit)

    /** Where the next picture of the game comes from. */
    internal enum class From { SCREENSHOT, CAPTURE, BOTH }

    /** Whether screen capture's pictures are as good as screenshots, and of which run of it that was found out. */
    internal val captureProof = CaptureProof()
    internal var captureBegun = 0

    /** The colours of the screenshot they were held against. */
    @Volatile
    internal var captureColours: ColorSpace? = ColorSpace.get(ColorSpace.Named.SRGB)

    /** The pause between looks is cut short: for a press of the shortcut, or as [pace] says now. */
    internal val lookNow = Channel<Unit>(Channel.CONFLATED)

    /** Games whose reading is paused from the wheel, until the tile is picked again or the service starts anew. */
    internal val paused = HashSet<String>()

    /** Whether AnkiDroid is there to ask, looked up at most every few seconds: the wheel asks as it is drawn. */
    internal var ankiReady = false
    internal var ankiAskedAt = 0L

    internal var hearing: MediaPlayer? = null
    internal var hearingTrack: AudioTrack? = null

    /** The words of a line of text, by the line: looked up once, as the same line is on screen for many readings. */
    internal val wordsOf = object : LinkedHashMap<String, List<Word>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Word>>?) = size > WORDS_KEPT
    }

    /** [name]: only a dictionary of names has it. */
    internal class Word(val start: Int, val end: Int, val expression: String, val reading: String, val name: Boolean)

    /** An ordinary app in front, which is read only when asked: its package, screen and window. */
    internal class Ordinary(val packageName: String, val displayId: Int, val windowId: Int, val bounds: Rect)

    /**
     * A reading asked for over an ordinary app. Its strips stay until a tap
     * lands elsewhere, Back, or the app changes; a [continuous] one reads its
     * region again on each settled change until it is turned off.
     */
    internal class Asked(
        val game: Game, val packageName: String, val displayId: Int, val windowId: Int, val continuous: Boolean,
        /** The picture it was read from, kept in memory until a card wants it written. */
        var frame: Bitmap?,
        var framePath: String?,
        val startedAt: Long = SystemClock.uptimeMillis(),
    )

    /** [whole]: a picture of the whole screen, with whatever of ours is drawn on it. */
    internal class Shot(val bitmap: Bitmap?, val offsetX: Int, val offsetY: Int, val secure: Boolean, val whole: Boolean = false)

    internal var ordinaryFront: Ordinary? = null

    /** A game set to Never is in front, with no other app to read: the shortcut does nothing over it. */
    @Volatile
    internal var neverFront: String? = null
    internal var asked: Asked? = null

    /** While a picture is taken for a reading asked for, the read button stays out of it. */
    internal var shooting = false
    internal var askedJobs: List<Job> = emptyList()

    /** The readings over a region read on every change are off it for a clean picture of it. */
    internal var regionMarksAside = false

    /** The screen a box is being drawn on. */
    internal var pickingOn = Display.INVALID_DISPLAY

    /** The box being drawn is drawn with the controller: what it reads then has the cursor. */
    internal var pickingPad = false

    /**
     * Running while the first lines read may bring lookup back, after a dialogue box was drawn from it.
     * What was done is said when they do, or when the wait is over: said at once, on a screen whose
     * picture is the whole of it, the words would be in the way of the reading they announce.
     */
    internal var afterBox: Job? = null
    internal var boxSaid: String? = null
    internal var boxSaidOf: Box? = null

    /** Screenshots are copied out of the graphics memory here, not on the thread that draws the overlays. */
    internal val shots = Executors.newSingleThreadExecutor()
    internal val shotsDispatcher = shots.asCoroutineDispatcher()

    /** Only the shots thread draws with it. */
    internal val thumbnails = Thumbnails()

    /** Steam games whose header has been asked for since the service started: each once. */
    internal val coversAsked = HashSet<String>()
    internal val declared = HashMap<String, Boolean>()

    /** Never read even when asked: this app, the system's own bars and dialogs, and launchers. */
    internal val neverAsked: Set<String> by lazy {
        val launchers = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .mapNotNull { it.activityInfo?.packageName }
            // DroidDeck offers itself as a home screen too; it is still where the game is.
            .filterNot { Hosts.isEmulator(it) }
        (launchers + listOf(packageName, "com.android.systemui", "android")).toSet()
    }

    internal var lastNamed: String? = null
    internal var hostTitles: Map<String, String>? = null
    internal val unowned = HashSet<Int>()
    internal var hostTitlesAt = 0L

    override fun onServiceConnected() {
        app = application as App
        // LFG has just updated itself, which closed its pages: they open again, as only an app with a service like this may.
        if (Updates.reopens(this)) {
            packageManager.getLaunchIntentForPackage(packageName)?.let { runCatching { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        }
        pipeline = ReadingPipeline(
            app.lines, File(filesDir, "frames"),
            apart = { app.settings.prefs.value.interfaceApart },
            dialogueDir = { if (app.settings.prefs.value.keepDialogue) DialogueSamples.dir(filesDir) else null },
            matchLength = { app.dictionaries.matchLength(it) },
            spaced = { app.settings.prefs.value.learning.spaced },
            japanese = { app.settings.prefs.value.learning.japanese },
            vote = { app.settings.prefs.value.readTwice },
            seenOnly = { app.settings.prefs.value.leaveScenery },
        )
        controller = LookupController(
            scope, { text, gameId -> app.dictionaries.lookup(text, app.characterNames.vnFor(gameId)) }, app.cards, app.anki, app.lines, app.wordAudio, { prepareLine(it) },
            selection = { app.settings.prefs.value.picking },
            lookupKanji = { app.dictionaries.lookupKanji(it, app.settings.prefs.value.kanjiDictionary) },
            // In the tutorial a word already in Anki counts as a card made, and AnkiDroid stays shut.
            alreadyInAnki = {
                (practiceDisplay != Display.INVALID_DISPLAY).also { practising -> if (practising) _practice.update { it.copy(cards = it.cards + 1) } }
            },
            heard = { GameSounds.play(it) },
            // Up past the top of the screen: the game's lines read before, as the lines' screen lists them.
            earlier = { from, older -> if (::overlays.isInitialized) overlays.earlierLine(from, older) else null },
            folded = { FoldedDictionaries.get(this) },
            fold = { dictionary, folded -> FoldedDictionaries.set(this, dictionary, folded) },
            markKnown = app::markKnown,
        )
        overlays = OverlayHost(
            service = this,
            controller = controller,
            prefs = { app.settings.prefs.value },
            chordActive = { chordFired || SystemClock.uptimeMillis() - chordEndedAt < CHORD_AFTER_MS },
            tapOn = { d, x, y -> tapOwnWindow(d, x, y) },
            onTapElsewhere = { if (asked?.continuous == false) endAsked() },
            // While a reading is up, the button takes it away, a region kept reading included.
            onReadButton = { if (asked != null) endAsked() else ask() },
            onReadButtonHeld = { if (asked?.continuous == true) endAsked() else pickRegion() },
            onPicked = { onPicked(it) },
            onPickBox = { pad, once, slot, fresh -> pickRegion(pad = pad || controller.state.value.controllerMode, once = once, slot = slot, fresh = fresh) },
            onReadBox = { readBox(it) },
            onDeleteBox = { deleteBox(it) },
            gameBoxes = { front?.let { f -> (1..1 + app.extraBoxes[f.game.id].size).map { gameBox(f.game, f.displayId, it) } }.orEmpty() },
            gameOneScreen = { front?.game?.oneScreen == true },
            alwaysBoxes = { front?.let { f -> app.extraBoxes[f.game.id].mapIndexedNotNull { i, b -> (i + 2).takeIf { b.always } }.toSet() }.orEmpty() },
            onAskGame = { askAboutGame(it) },
            onAsk = { id, what ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            val line = app.database.lines().byId(id) ?: error("That line isn't saved.")
                            // The answer shows as it is written; each piece is drawn on the main thread.
                            val shows: (String) -> Unit = { text -> scope.launch { overlays.onAnswerText(id, what, text) } }
                            if (what == OverlayHost.Ask.TRANSLATE) app.translator.translate(line, onText = shows) else app.explainer.explain(line, shows).explanation
                        }
                    }
                    overlays.onAnswer(id, what, result.getOrNull(), result.exceptionOrNull()?.let { it.message ?: "That didn't work. Try again." })
                }
            },
            conversation = { app.explainer.kept(it) },
            onAskMore = { id, question ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            app.explainer.ask(app.database.lines().byId(id) ?: error("That line isn't saved."), question) { text ->
                                scope.launch { overlays.onMoreText(id, text) }
                            }
                        }
                    }
                    overlays.onMore(id, result.exceptionOrNull()?.let { it.message ?: "That didn't work. Try again." })
                }
            },
            onRecapAsked = { gameId, name, what ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching { app.recapper.tell(what, gameId, name) { text -> scope.launch { overlays.onRecapText(what, text) } } }
                    }
                    overlays.onRecap(what, result.getOrNull(), result.exceptionOrNull()?.let { it.message ?: "That didn't work. Try again." })
                }
            },
            recapTalk = { app.recapper.talk(it) },
            onAskRecapMore = { gameId, name, question, recapText ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            app.recapper.ask(gameId, name, question, recapText) { text ->
                                scope.launch { overlays.onRecapTalkText(gameId, text) }
                            }
                        }
                    }
                    overlays.onRecapTalk(gameId, result.exceptionOrNull()?.let { it.message ?: "That didn't work. Try again." })
                }
            },
            onClearRecapTalk = { app.recapper.clearTalk(it) },
            styles = { styles },
            media = { dictionary, path -> app.dictionaries.mediaBlocking(dictionary, path) },
            wheels = { app.wheels.of(front?.game?.id, app.settings.prefs.value.wheelPerGame) },
            onTile = { slice, line -> wheelTile(slice, line) },
            tileWhyNot = { slice, line -> tileWhyNot(slice, line) },
            tileNote = { tileNote(it) },
            onWheelOpened = { scope.launch { overlays.onToday(StatsWidgets.load(app).brief) } },
            onAskLine = { id, slice ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            app.lineAsker.ask(app.database.lines().byId(id) ?: error("That line isn't saved."), slice.action, slice.prompt) { text ->
                                scope.launch { overlays.onLineText(id, slice, text) }
                            }
                        }
                    }
                    overlays.onLineAnswer(id, slice, result.getOrNull(), result.exceptionOrNull()?.let { it.message ?: "That didn't work. Try again." })
                }
            },
            onVnAnswer = { question, yes -> scope.launch(Dispatchers.IO) { app.characterNames.answer(question, yes) } },
            guideCommand = { command ->
                when (command) {
                    is GuideCommand.Route -> app.routeGuides.pickRoute(command.id)
                    GuideCommand.Off -> app.routeGuides.off()
                }
            },
            choiceBox = { front?.let { gameBox(it.game, it.displayId, io.github.beesan.lfg.overlay.PickFor.CHOICE) } },
        )
        // A game just given a profile takes it up as it is next in front, though it was the last game played.
        scope.launch { app.profiles.games.drop(1).collect { arrivals.forget() } }
        // Furigana and Known words: worked out again for each new text on screen, and when either is switched,
        // where Known words looks changes, a card is made, or the list of known words is changed.
        scope.launch {
            combine(
                controller.state.map { it.lines }.distinctUntilChanged(),
                app.settings.prefs.map { Triple(it.furigana, it.knownWords, it.knownAllAnki to it.learning) }.distinctUntilChanged(),
                combine(app.anki.words.changed, app.knownWords.changed) { cards, list -> cards to list },
            ) { lines, (furigana, known, _), _ -> Triple(lines, furigana, known) }.collectLatest { (lines, furigana, known) ->
                // Marked with what is known at once, and again if AnkiDroid had to be asked about a word.
                val marks = if (furigana || known) textMarks(lines, furigana, known, soFar = overlays::onTextMarks) else emptyList()
                overlays.onTextMarks(marks)
                if (marks.isNotEmpty()) ReadingSpeed.recorder?.marked()
            }
        }
        scope.launch { app.dictionaries.state.collect { styles = app.dictionaries.styles() } }
        // Conversations read in as the app starts, or added to on the app's own page, show over the game too.
        scope.launch { app.explainer.conversations.collect { overlays.onExplained() } }
        scope.launch { app.recapper.talks.collect { overlays.onRecapTalkChanged() } }
        ignored = ignoredPackages()
        instance = this
        _running.value = true
        // On: after an install or a force-stop, LFG may switch it on again by itself (Grants).
        io.github.beesan.lfg.core.Grants.setWanted(this, true)
        _pipeline.value = pipeline

        // Set-up is waiting on Android's page: come back by ourselves.
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_AWAITING, false)) {
            prefs.edit().putBoolean(KEY_AWAITING, false).apply()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        scope.launch(Dispatchers.IO) {
            app.cards.waiting.flush()
            clearOldPictures()
            // What is left of a reading speed test the app was closed in the middle of.
            if (ReadingSpeed.recorder == null) ReadingSpeed.clear(app)
        }
        // Whatever the settings ask for and the device has, as soon as it changes.
        scope.launch {
            combine(app.settings.prefs, app.models.screenAi) { prefs, _ -> prefs }.collect { prefs ->
                FrameRing.enabled = prefs.animatedPicture
                if (!prefs.readsCapture) ScreenPictures.wanted = false
                val language = prefs.learning
                withContext(Dispatchers.Default) { Readers.refresh(this@LfgAccessibilityService, app.models, language) }
            }
        }
        scope.launch {
            pipeline.latest.collect { reading ->
                if (reading == null) return@collect
                controller.setLines(
                    reading.lines.mapIndexed { i, line ->
                        LookupLine(
                            line.text, reading.saved.getOrNull(i)?.id, reading.framePath, reading.game.title, line,
                            reading.appearedAtMs.getOrNull(i), gameId = reading.game.id, menu = reading.saved.getOrNull(i)?.interfaceText == true,
                            row = reading.saved.getOrNull(i),
                        )
                    },
                )
                // A new line on screen ends the sound of the one before it; a menu's or a label's text does not.
                reading.appearedAtMs.filterIndexed { i, _ -> reading.saved.getOrNull(i)?.interfaceText != true }.maxOrNull()
                    ?.let { app.media.onNextLine(it) }
                if (asideSince != 0L) {
                    Log.i(TAG, "read behind the entry in ${SystemClock.uptimeMillis() - asideSince} ms")
                    // The entry of the text that has gone is not put back for the moment before the new text's.
                    overlays.onState(controller.state.value)
                    // The clean picture the mark and the entry stood aside for has been read: for nothing, if it says the same.
                    endAside(read = !reading.sameStory(asideFrom) || reading.choices != asideFrom?.choices)
                }
                if (!reading.sameStory(shownReading)) lookupPress.read(pictureAt)
                shownReading = reading
                overlays.onScreen(reading.displayId, true, front != null)
                // The route guide watches for its choice in what was read, and for the menu to go.
                overlays.screen(reading.displayId)?.let {
                    val boxed = app.choiceBoxes[reading.game.id] != null && reading.game.packageName != packageName
                    app.routeGuides.onReading(reading.game.id, reading.lines, reading.choices.takeIf { boxed }, it.width, it.height)
                }
                // The box was drawn from lookup: lookup comes back on the first lines read in it.
                if (reading.lines.isNotEmpty() && afterBox?.isActive == true) {
                    afterBox?.cancel()
                    if (front != null && asked == null) controller.enterControllerMode()
                    // Off the box, whose line lookup has just opened on.
                    boxSaid?.let { toast(it, avoid = boxSaidOf) }
                    boxSaid = null
                }
                openIfRead()
            }
        }
        scope.launch {
            var wasLookup = false
            controller.state.collect { state ->
                overlays.onState(state)
                ReadingSpeed.recorder?.placed(state.lines.joinToString("\n") { it.text })
                // What the tutorial watches for, while its screen is the game in front.
                if (practiceDisplay != Display.INVALID_DISPLAY) {
                    _practice.update { seen ->
                        val at = if (state.selected) state.line to state.spanStart else null
                        seen.copy(
                            read = state.lines.isNotEmpty(), lookup = state.controllerMode, word = state.selected && state.entries.isNotEmpty(),
                            moves = if (at != null && seen.at != null && at != seen.at) seen.moves + 1 else seen.moves, at = at,
                            // A press of the card button, not a word found to be in Anki already as its entry opens.
                            cards = if (state.button == CardButton.ADDING && seen.button != CardButton.ADDING && state.selected) seen.cards + 1 else seen.cards,
                            button = if (state.selected) state.button else CardButton.ADD,
                            closes = if (seen.lookup && !state.controllerMode) seen.closes + 1 else seen.closes,
                        )
                    }
                }
                // Over a game, a box or the whole screen read once is done with when lookup on it is closed:
                // the game's own reading comes back, and a stale entry is not left over its next page.
                // Not while the wheel, or a card from it, is up over what was read: that is still being used.
                if (wasLookup && !state.controllerMode && askedOverGame() && !overlays.wheelUp) endAsked()
                wasLookup = state.controllerMode
            }
        }
        // The game in front is asked which visual novel it is once VNDB has found one, each time it comes
        // to the front, until it is answered.
        scope.launch {
            combine(frontGame, app.characterNames.toAsk.onStart { emit("") }) { game, _ -> game }.collectLatest { game ->
                overlays.askVn(game?.let { withContext(Dispatchers.IO) { app.characterNames.question(it.id) } })
            }
        }
        // The route guide of the game in front, over it.
        scope.launch { frontGame.collect { app.routeGuides.onFront(it) } }
        scope.launch { app.routeGuides.view.collect { overlays.onGuide(it) } }
        scope.launch {
            // Enough of every game's newest lines that the lines' screen still has those of the one being played.
            app.database.lines().recent(80).collect(overlays::onHistory)
        }
        // The first time a game is read, once it has a few lines, the box they were read in is offered.
        scope.launch {
            app.database.lines().recent(1).collect { rows ->
                val line = rows.firstOrNull() ?: return@collect
                front?.takeIf { it.game.id == line.gameId }?.let { offerBox(it) }
            }
        }
        // The session still going, on the panel: again with each new line, and each minute so it ends when its gap has passed.
        scope.launch {
            combine(app.database.lines().recent(1), minutes(), frontGame) { rows, _, playing -> rows.firstOrNull() to playing }.collect { (latest, playing) ->
                // A game just opened has no line kept yet: the panel names it, not the game the newest line came from.
                // Its newest line, however old, is what Recap and What am I meant to do? are asked of.
                val front = playing?.let { withContext(Dispatchers.IO) { app.database.lines().before(it.id, Double.MAX_VALUE, 1).firstOrNull() } }
                if (playing != null && latest?.gameId != playing.id) overlays.onSession(playing.title, null, front)
                else overlays.onSession(latest?.gameName, withContext(Dispatchers.IO) { sessionLine(latest) }, front)
            }
        }
        // A change on a screen that has long been still is most likely the next line, however the page was turned.
        ScreenChanges.afterLull = { stillMs ->
            scope.launch(Dispatchers.Main) {
                if (front?.displayId == Display.DEFAULT_DISPLAY && pace.changed(SystemClock.uptimeMillis(), stillMs)) lookNow.trySend(Unit)
                ScreenChanges.lull = pace.lull
            }
        }
        scope.launch { captureLoop() }
    }

    private fun minutes() = flow {
        while (true) {
            emit(Unit)
            delay(60_000)
        }
    }

    /**
     * The newest line's session, while it is still going. Counted from the
     * last [SESSION_LOOK_BACK_S] of lines alone, so the paces start afresh and
     * may differ a little from the Stats screen's, which learns them from all.
     */
    private suspend fun sessionLine(latest: GameLine?): String? {
        val now = System.currentTimeMillis() / 1000.0
        if (latest == null || now - latest.timestamp > ReadingStats.SESSION_GAP_SECONDS) return null
        val left = if (app.settings.prefs.value.appsInReadingTime) emptySet() else app.database.games().appIds().first().toSet()
        val stamps = app.database.lines().stampsSince(now - SESSION_LOOK_BACK_S).filter { it.gameId !in left }
            .map { ReadingStats.Stamp(it.timestamp, ReadingStats.characters(it.text), it.gameId) }
        val session = ReadingStats.summarise(stamps, ZoneId.systemDefault()).sessions
            .lastOrNull { it.gameId == latest.gameId }?.takeIf { GameStats.live(it, now) } ?: return null
        val cards = GameStats.sessionCards(listOf(session), app.database.cards().madeSince((session.start * 1000).toLong()))[session] ?: 0
        return GameStats.strip("", session, cards)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // A window that keeps its contents from accessibility (DroidDeck's game screen) still says whose it is here.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && event.windowId >= 0) {
            event.packageName?.toString()?.takeIf { it.isNotEmpty() }?.let { packageOfWindow[event.windowId] = it }
        }
        val now = asked ?: return
        val from = event.packageName?.toString() ?: return
        if (from == packageName || from == "com.android.systemui") return
        when (event.eventType) {
            // Another app, or another window of this one: the lines read are not on screen any more. The same
            // window reports a change too when it gets focus back from lookup mode; that changes nothing.
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> if (from != now.packageName || (!now.continuous && event.windowId != now.windowId)) endAsked()
            // The text moved under the strips.
            // Some apps report a scroll as they settle after the reading; only a later one is the user's.
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> if (
                from == now.packageName && !now.continuous && SystemClock.uptimeMillis() - now.startedAt > SCROLL_GRACE_MS
            ) {
                endAsked()
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlays.isInitialized) overlays.onSystemTheme()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        // Switched off: by the person, so it stays off. An install or a force-stop ends the process without this.
        io.github.beesan.lfg.core.Grants.setWanted(this, false)
        stop()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stop()
        super.onDestroy()
    }

    private fun stop() {
        if (!_running.value) return
        _running.value = false
        if (instance === this) instance = null
        _asking.value = false
        _pipeline.value = null
        ScreenChanges.afterLull = null
        coveredScreens = emptySet()
        if (::overlays.isInitialized) overlays.destroy()
        scope.cancel()
        // The Hear tile's sound, up to twenty seconds of it held in memory, goes with the service.
        hearing?.release()
        hearing = null
        hearingTrack?.release()
        hearingTrack = null
        shots.execute { thumbnails.close() }
        shots.shutdown()
    }

    // ── the controller ───────────────────────────────────────────────────────

    /**
     * Button presses, heard whatever window has focus. The shortcut starts and
     * stops lookup mode. Android cannot hide a pair of buttons from the game,
     * which is why the default is the two stick clicks: emulators leave them
     * unbound. A shortcut of one button is kept from the game instead
     * ([oneButton]).
     */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        // Set-up is asking which buttons the shortcut should be: every press is its answer, and none is the shortcut.
        if (choosingShortcut || GameWelcomeActivity.showing) return false
        // The controller check hears that a button was pressed; the page standing in for the game hears whether it came.
        DeviceRun.controller?.let { test ->
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) test.heard(SystemClock.uptimeMillis())
            return false
        }
        // Lookup opened in the middle of the reading speed test would be timed with it.
        if (ReadingSpeed.recorder != null && practiceDisplay != Display.INVALID_DISPLAY) return false
        // A button for the game, over a box or screen of it read once: the game goes on, so what was read is gone.
        if (event.action == KeyEvent.ACTION_DOWN && KeyEvent.isGamepadButton(event.keyCode) && askedOverGame() &&
            !controller.state.value.controllerMode && !overlays.wheelUp && event.keyCode !in shortcutKeys().toList()
        ) {
            endAsked()
        }
        // Back first takes away the strips of a reading asked for, before it reaches the app.
        if (event.keyCode == KeyEvent.KEYCODE_BACK && asked?.continuous == false && !controller.state.value.controllerMode) {
            if (event.action == KeyEvent.ACTION_UP) endAsked()
            return true
        }
        val (first, second) = shortcutKeys()
        if (first == second && event.keyCode == first) return oneButton(event)
        if (!KeyEvent.isGamepadButton(event.keyCode) && event.keyCode !in DPAD) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            down += event.keyCode
            if (first != second && first in down && second in down && !chordFired) {
                chordFired = true
                shortcutDown(anyApp = true)
            } else if (event.keyCode != first && event.keyCode != second && event.repeatCount == 0) {
                // A button meant for the game: the word looked up by touch is done with. Not one pointing the wheel.
                val state = controller.state.value
                if (!state.controllerMode && !overlays.wheelUp) {
                    val now = SystemClock.uptimeMillis()
                    lookupPress.button(now)
                    pace.button(now)
                    ScreenChanges.lull = pace.lull
                    // Not from here: the look could begin before the game has its button.
                    scope.launch(Dispatchers.Main) { lookNow.trySend(Unit) }
                }
                if (!state.controllerMode && state.selected && !overlays.wheelUp) controller.clear()
            }
        } else if (event.action == KeyEvent.ACTION_UP) {
            down -= event.keyCode
            // The first of the pair let go ends the press.
            if (chordFired && !chordLetGo && (event.keyCode == first || event.keyCode == second)) {
                chordLetGo = true
                shortcutUp(anyApp = true)
            }
            if (first !in down && second !in down) {
                // Lookup hears this release after the service does: for a moment it still counts as the shortcut's.
                if (chordFired) chordEndedAt = SystemClock.uptimeMillis()
                chordFired = false
                chordLetGo = false
            }
        }
        return false
    }

    // ── readings asked for (public entry points) ─────────────────────────────

    /**
     * Reads the app in front now: the tree where it has text, OCR for the
     * rest. With [region], only that part of the screen; with [continuous],
     * that region again on every settled change, stored as a game's lines are.
     */
    fun ask(region: Box? = null, continuous: Boolean = false, thenController: Boolean = false, collapse: Boolean = false) =
        askImpl(region, continuous, thenController, collapse)

    /** The strips of a reading asked for go, and the app has its taps back. */
    fun endAsked() = endAskedImpl()

    /**
     * Shows where a box can be drawn on the app in front. Over a game it is
     * the game's box [slot]: 1, its dialogue box, which the game is then read
     * in, or 2 onwards, read when picked on the wheel. Over any other app, a
     * region to read once or to keep reading. With [fresh], the box is drawn
     * anew, not shown as it is.
     */
    fun pickRegion(
        collapse: Boolean = false,
        pad: Boolean = controller.state.value.controllerMode,
        once: Boolean = false,
        slot: Int = 1,
        fresh: Boolean = false,
        /** Over a game too, a region to read once or to keep reading, and none of the game's boxes: Read region on the wheel. */
        region: Boolean = false,
    ) = pickRegionImpl(collapse, pad, once, slot, fresh, region)

    // ── pictures ─────────────────────────────────────────────────────────────

    /** Since when the mark and the entry have been off the game's screen for a clean picture of it; 0 when they are not. */
    private var asideSince = 0L

    /** When they last stood aside for nothing: the clean picture had the same text. Not tried again for a while. */
    private var asideForNothing = 0L
        set(value) {
            // Twice as long after each time in a row, until something is read: a screen that keeps looking changed blinks less and less.
            asideWait = if (value == 0L) ASIDE_AGAIN_MS else if (field == 0L) asideWait else (asideWait * 2).coerceAtMost(ASIDE_AGAIN_MOST_MS)
            field = value
        }

    /** The reading shown when they last stood aside. */
    private var asideFrom: Reading? = null

    /** They stand aside for a press of the shortcut, not because the text was seen to change. */
    private var asideForPress = false

    /** How long after standing aside for nothing they do not again. */
    private var asideWait = ASIDE_AGAIN_MS

    /** The reading the readings over the text were over when they last stood aside. */
    private var marksAsideFrom: Reading? = null

    /** [read]: a clean picture was read and gave new text. */
    private fun endAside(read: Boolean = false) {
        if (asideSince == 0L) return
        // A press that found the same text says nothing of how well changes are seen.
        if (read) asideForNothing = 0L else if (!asideForPress) asideForNothing = SystemClock.uptimeMillis()
        asideForPress = false
        asideSince = 0L
        overlays.aside = false
    }

    /** When the last picture of the game was asked for (uptime). */
    private var pictureAt = 0L

    /**
     * The time of day at [uptimeMs]. Text is timed by when its pictures were asked for: they come at an even pace, and
     * how long each takes to arrive does not.
     */
    internal fun wallClock(uptimeMs: Long) = System.currentTimeMillis() - (SystemClock.uptimeMillis() - uptimeMs)

    /** The reading whose lines [controller] has. */
    internal var shownReading: Reading? = null

    /**
     * The pause between two looks: as long as [pace] says, but no longer than it takes a press of the shortcut to come.
     * The look for one is as soon as Android gives a picture, and that picture has nothing of ours on it. [turnAt]: when
     * the last look began, whether or not it came to a picture.
     */
    private suspend fun untilNextLook(turnAt: Long) {
        val overAt = SystemClock.uptimeMillis()
        while (!lookupPress.waiting) {
            val left = maxOf(pace.next(turnAt, overAt), oursOffAt()) - SystemClock.uptimeMillis()
            if (left <= 0) return
            withTimeoutOrNull(left) { lookNow.receive() }
        }
        val display = front?.displayId
        // Before Android 14 a picture is of the whole screen: furigana, marks and the guide's outline go from it first.
        val whole = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        if (lookupPress.waiting && whole && asideSince == 0L && display != null && overlays.drawnOn(display).isNotEmpty()) {
            asideSince = SystemClock.uptimeMillis()
            asideFrom = pipeline.latest.value
            asideForPress = true
            overlays.aside = true
        }
        val soonest = maxOf(
            pace.soonest,
            if (turnAt >= lookupPress.sinceMs && !screenshotLimit.refusedSince(turnAt)) turnAt + (if (pace.capture) LookPace.HURRY_MS else ScreenshotLimit.GAP_MS) else 0L,
            oursOffAt(),
        )
        delay(soonest - SystemClock.uptimeMillis())
    }

    /** When a picture shows for certain nothing of ours that has just left the screen: one of the whole screen taken before that is thrown away. */
    internal fun oursOffAt(): Long = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) overlays.oursGoneAt + OURS_GONE_MS else 0L

    /**
     * A look is over: its picture was taken at [takenAt], shows text not read yet when [unread], and is the [same] as
     * the one before when nothing had changed. [news]: it brought text that was not there before, read by now or not.
     * [read]: it was read, having held still.
     */
    private fun looked(takenAt: Long, unread: Boolean, same: Boolean, news: Boolean = unread, read: Boolean = false) {
        val settlesAt = pipeline.settlesAtMs?.let { it - wallClock(0L) } ?: LookPace.NOT_SETTLING
        pace.looked(same, news, read, settlesAt)
        ScreenChanges.lull = pace.lull
        lookupPress.looked(takenAt, unread, same)
        openIfRead()
    }

    /** Ours, off the screen for the picture a press of the shortcut waited for, come back. */
    internal fun endPressAside() {
        if (asideForPress) endAside()
    }

    private suspend fun captureLoop() {
        var lastFront: String? = null
        // The screen the game in front was on at the last look.
        var lastDisplay = Display.INVALID_DISPLAY
        var missed = 0
        var ticks = 0
        var welcomeAsked: Pair<String, Long>? = null
        var noGameSince = 0L
        // Whether the last picture was read as the game's screen as it is.
        var pictureRead = false
        var turnAt = 0L
        while (scope.isActive) {
            // A screen that has not changed for a while, or has gone on with no text in it, is looked at half
            // as often, until it does or has.
            ReadingSpeed.recorder?.resting = pace.resting
            untilNextLook(turnAt)
            turnAt = SystemClock.uptimeMillis()
            // The device check is drawing LFG's windows itself.
            if (DeviceRun.drawing) continue
            // Whatever became of the clean picture, the mark and the entry are not kept away for long.
            if (asideSince != 0L && SystemClock.uptimeMillis() - asideSince > ASIDE_MS) endAside()
            if (++ticks % PERF_EVERY == 0) Perf.report().takeIf { it.isNotEmpty() }?.let { Log.i("LfgPerf", it) }
            val now = try {
                Perf.measure("front") { findFront() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A database error naming the game: this look is skipped, the next tries again. The game
                // that was in front still is, for all this look can tell.
                Log.w(TAG, "finding the game in front failed", e)
                continue
            }
            // While a word is looked up the controller is ours. One look that misses the game, as a window
            // changes hands, must not hand the buttons back to it mid-press: it takes a few in a row.
            if (now == null && front != null && controller.state.value.controllerMode && ++missed < LOST_LOOKS) continue
            missed = 0
            // The game the shortcut was pressed over has gone.
            if (lookupPress.waiting && now?.game?.id != pressedOver) endPress()
            val uptime = SystemClock.uptimeMillis()
            if (now == null) {
                if (!GameWelcomeActivity.showing) {
                    if (noGameSince == 0L) noGameSince = uptime
                    else if (uptime - noGameSince >= WELCOME_RESET_MS) welcomeSnoozed.clear()
                }
            } else {
                noGameSince = 0L
                welcomeSnoozed.retainAll(setOf(now.game.id))
            }
            val prefs = app.settings.prefs.value
            if (now != null && !now.game.welcomed && now.game.packageName != packageName && prefs.setupDone) {
                front = null
                overlays.onOwnApp(ownAppOn)
                if (lastFront != null) {
                    lastFront = null
                    lastDisplay = Display.INVALID_DISPLAY
                    frontGame.value = null
                    FrameRing.clear()
                    controller.clear()
                    val reading = pipeline.latest.value
                    overlays.onScreen(reading?.displayId ?: Display.INVALID_DISPLAY, true, false)
                }
                val game = now.game
                val recentlyLaunched = welcomeAsked?.let { (id, at) -> id == game.id && uptime - at < WELCOME_DEBOUNCE_MS } == true
                val ask = GameWelcome.shouldAsk(
                    game = game,
                    ownPackage = packageName,
                    setupDone = prefs.setupDone,
                    hasSteamConfigured = app.gameFinder.hasSteamConfigured(game.packageName),
                    settling = app.gameFinder.isSettling(game.packageName),
                    snoozed = game.id in welcomeSnoozed,
                    alreadyOpen = GameWelcomeActivity.showing || recentlyLaunched,
                )
                if (ask && GameWelcomeActivity.launch(this, game.id, now.displayId)) {
                    welcomeAsked = game.id to uptime
                }
                continue
            }
            front = now
            if (now != null && now.game.packageName != packageName) {
                // LFG's own page may be over the lines now: where they were for this game still counts.
                val panelOn = overlays.panelDisplay.takeIf { overlays.panel?.shown == true } ?: DeviceRun.lastGame?.takeIf { it.gameId == now.game.id && it.displayId == now.displayId }?.panelOn
                DeviceRun.lastGame = DeviceRun.Seen(now.game.id, now.game.title, now.game.packageName, now.game.namedBy, now.displayId, panelOn)
            }
            if (practiceDisplay != Display.INVALID_DISPLAY && _practice.value.wheelUp != overlays.wheelUp) _practice.update { it.copy(wheelUp = overlays.wheelUp) }
            overlays.onOwnApp(ownAppOn)
            if (!shooting) overlays.showReadButton(ordinaryFront?.displayId?.takeIf { prefs.readButton && (now == null || asked != null) })
            // A reading asked for owns the overlays until it ends; the game's own reading waits.
            if (asked != null) {
                lastFront = null
                continue
            }
            if (now?.game?.id != lastFront || now?.displayId != lastDisplay) pictureRead = false
            if (now?.game?.id != lastFront) {
                lastFront = now?.game?.id
                lastDisplay = now?.displayId ?: Display.INVALID_DISPLAY
                frontGame.value = now?.game
                FrameRing.clear()
                // The game went behind something else, or came back: the overlays follow at once.
                val reading = pipeline.latest.value
                // The tutorial's screen has just opened: whatever was read before, its line is read now.
                if (now != null && now.game.packageName == packageName) pipeline.forget(now.game.id.takeIf { ReadingSpeed.tests(now.game) })
                if (now == null) controller.clear()
                // A game has come to the front: its sound or smooth animation needs screen capture consent once a session.
                // Not the tutorial's screen, which makes none.
                else if ((prefs.sentenceAudio || prefs.animatedPicture) && !now.game.app && now.game.packageName != packageName) {
                    // Known before screen capture begins, so that it begins at the right size.
                    ScreenPictures.wanted = prefs.readsCapture && now.displayId == Display.DEFAULT_DISPLAY
                    SoundCapture.askOnce(this, now.displayId)
                }
                overlays.onScreen(now?.displayId ?: reading?.displayId ?: Display.INVALID_DISPLAY, true, now != null)
                // A game given a profile has come: that profile is the one in use, as the wheel's Profile tile makes
                // it. Once as it comes, so one changed by hand while it is played stays; never the tutorial's screen.
                val host = now?.let { games[it.game.packageName]?.id }
                if (now != null && now.game.packageName != packageName && arrivals.arrived(now.game.id, host)) {
                    app.profiles.forGame(now.game.id, host)?.let { overlays.say("Profile: ${it.shown}") }
                }
            } else if (now != null && now.displayId != lastDisplay) {
                // The same game, moved to the other screen: what was read of it was where it was. The overlays go
                // with it, and it is read afresh where it is now.
                lastDisplay = now.displayId
                controller.setLines(emptyList())
                pipeline.forget()
                pipeline.readNext()
                overlays.onScreen(now.displayId, true, true)
            }
            // No reader, no picture: nothing is captured until something can read it.
            if (now == null || Readers.reader == null) continue
            // Pause reading, from the wheel.
            if (now.game.id in paused || DeviceRun.notReading) {
                ScreenPictures.wanted = false
                continue
            }
            // A reading asked for is taking its own picture: Android allows only about three a second.
            if (shooting) continue
            FrameRing.paused = overlays.covering || overlays.drawnOn(Display.DEFAULT_DISPLAY).isNotEmpty()
            // Screen capture says the screen has not changed since the last picture, which was read: another would
            // show the same, and none is taken. Not while anything waits on a second picture, or ours are on the game.
            val quiet = pictureRead && ScreenChanges.watching && now.displayId == Display.DEFAULT_DISPLAY &&
                ScreenChanges.changedAt < pictureAt && SystemClock.uptimeMillis() - pictureAt < QUIET_MOST_MS &&
                !pipeline.wantsPicture && asideSince == 0L && !overlays.textMarksAside && !overlays.covering &&
                overlays.drawnOn(now.displayId).isEmpty()
            if (quiet) {
                Perf.add("quiet", 0)
                ReadingSpeed.recorder?.quiet()
                looked(SystemClock.uptimeMillis(), pipeline.unread, same = true)
                continue
            }
            val afterRest = pictureRead && pace.resting && !ScreenChanges.watching && SoundCapture.running.value
            pictureRead = false
            // The game is read while a word is looked up too: text that changes behind the entry is the
            // text the entry should be on (LookupController.setLines moves it there).
            val windowShot = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
            // With something of ours over the game, or just gone from it, pictures are always screenshots: one is made when it
            // is asked for, and screen capture's newest frame may be from before. Watching past ours gains nothing by haste.
            val ours = asideSince != 0L || SystemClock.uptimeMillis() - overlays.oursGoneAt < OURS_AWAY_MS || overlays.drawnOn(now.displayId).isNotEmpty()
            val from = if (windowShot) From.SCREENSHOT else pictureFrom(now.displayId).let { if (ours) From.SCREENSHOT else it }
            // The pause was for screen capture's.
            if (pace.capture && from != From.CAPTURE) delay(screenshotLimit.soonest - SystemClock.uptimeMillis())
            pace.capture = from == From.CAPTURE
            // A screen that is said not to have changed gets a screenshot all the same, if Android gives one now: it shows whether that is so.
            val moved = ScreenChanges.changedAt >= pictureAt || pace.hurried || screenshotLimit.soonest > SystemClock.uptimeMillis()
            var shotAt = System.nanoTime()
            var shotAtMs = SystemClock.uptimeMillis()
            pictureAt = shotAtMs
            val window = if (windowShot) uncopiedShot(now.windowId, null) else null
            // Asked for a moment too soon: the window's picture is worth another try, not one of the whole screen.
            if (screenshotLimit.refusedSince(turnAt)) {
                ReadingSpeed.recorder?.refused()
                continue
            }
            val whole = window == null
            // No picture of the whole screen is any use while a box is being drawn on it, or the wheel is over it.
            if (whole && overlays.covering) continue
            val captured = if (from == From.CAPTURE && moved) capturedShot() else null
            if (captured != null && !captured.black) pace.captured(shotAtMs)
            // One of each, when nothing waits on this look: is screen capture's the same?
            val before = if (from == From.BOTH && captureProof.due(shotAtMs) && !pipeline.wantsPicture && !lookupPress.waiting) capturedShot() else null
            val frame = window ?: captured?.takeIf { !it.black } ?: run {
                // Not screen capture's after all, or not alone: the screenshot has a time of its own.
                shotAt = System.nanoTime()
                shotAtMs = SystemClock.uptimeMillis()
                pictureAt = shotAtMs
                uncopiedShot(null, now.displayId)
            }
            if (captured != null && captured !== frame) {
                // Black for screen capture alone: something it is not shown. A game that fades to black is so for both.
                if (frame != null && !withContext(shotsDispatcher) { thumbnails.black }) captureProof.black(SystemClock.uptimeMillis())
                captured.close()
            }
            if (frame == null) {
                before?.close()
                ReadingSpeed.recorder?.refused()
                continue
            }
            if (before != null) compareCapture(before, frame)
            else if (from == From.CAPTURE && captured == null) checkCapture(frame, shotAtMs)
            Perf.add("shot", System.nanoTime() - shotAt)
            ReadingSpeed.recorder?.look()
            // Where this game's dialogue is, if the player has drawn it, and any box read beside it: only those are read.
            val areas = readingAreas(now.game, now.displayId)
            val choiceBox = choiceAreas(now.game, now.displayId)
            // A picture of the game's window has nothing of ours in it. One of the whole screen (all there is
            // before Android 14) shows our mark and entry, and cannot be read: it is only watched for the text
            // around them changing. When it has, they stand aside for one clean picture, read as any other.
            val drawn = if (whole) overlays.drawnOn(now.displayId) else emptyList()
            // Ours left the screen as this picture was taken, or a moment before: it may show them still (an
            // entry closed that instant was read as the game's text, furigana and all). The next one will not.
            if (whole && drawn.isEmpty() && shotAtMs - overlays.oursGoneAt < OURS_GONE_MS) {
                frame.close()
                continue
            }
            if (drawn.isNotEmpty()) {
                try {
                    // A game whose picture never matches its last clean one would have them blink for ever.
                    val lately = asideForNothing != 0L && SystemClock.uptimeMillis() - asideForNothing < asideWait
                    val changed = !lately && withContext(Dispatchers.Default) {
                        pipeline.watch(
                            frame.hash, frame, 0, 0, if (areas.isEmpty()) areas else areas + choiceBox,
                            drawn + listOfNotNull(overlays.noticeOn(now.displayId), overlays.guideOn(now.displayId)),
                            choices = choiceBox,
                        )
                    }
                    if (changed && overlays.onlyTextMarks) {
                        // Furigana and the known words' strokes alone: they go until the new text is read,
                        // however long it takes to hold still, and are worked out again for it.
                        marksAsideFrom = pipeline.latest.value
                        overlays.textMarksAside = true
                    } else if (changed) {
                        Log.i(TAG, "the text changed behind the entry: reading it")
                        asideSince = SystemClock.uptimeMillis()
                        asideFrom = pipeline.latest.value
                        overlays.aside = true
                        // It has held still already: read on the first clean picture.
                        pipeline.readNext()
                    }
                    // A picture not looked at says nothing of the text on it, but it was no reason to look sooner either.
                    if (lately) pace.looked(unchanged = false, news = false)
                    else looked(shotAtMs, changed || pipeline.unread, same = false)
                } catch (e: Exception) {
                    Log.w(TAG, "watching a frame failed", e)
                } finally {
                    frame.close()
                }
                continue
            }
            pipeline.endWatch()
            val shown = pipeline.latest.value
            pipeline.hurry(pace.mayHurry)
            try {
                val still = withContext(Dispatchers.Default) {
                    Perf.measure("frame") {
                        pipeline.onFrame(
                            frame.hash, frame, now.game, now.displayId, wallClock(shotAtMs),
                            if (whole) 0 else now.bounds.left, if (whole) 0 else now.bounds.top,
                            // A picture of the game's own window has nothing else in it.
                            if (whole) now.covered else emptyList(),
                            areas,
                            // A notice of ours on the screen's picture: cut out, not waited for.
                            if (whole) listOfNotNull(overlays.noticeOn(now.displayId), overlays.guideOn(now.displayId)) else emptyList(),
                            choiceBox, afterRest = afterRest,
                        )
                    }
                }
                pictureRead = true
                // The clean picture showed nothing new to wait for: the mark and the entry come back as they were.
                // When it was read, they come back with its lines, where those are taken up.
                if (asideSince != 0L && !pipeline.settling && pipeline.latest.value === asideFrom) endAside()
                // The same for the readings over the text, which wait as long as the text takes to hold still.
                if (overlays.textMarksAside && !pipeline.settling) {
                    // Nothing new was read after all: the picture differs for another reason, and is left alone a while.
                    val latest = pipeline.latest.value
                    asideForNothing = if (latest === marksAsideFrom || (latest?.sameStory(marksAsideFrom) == true && latest.choices == marksAsideFrom?.choices)) {
                        SystemClock.uptimeMillis()
                    } else {
                        0L
                    }
                    marksAsideFrom = null
                    overlays.textMarksAside = false
                }
                val read = pipeline.latest.value !== shown
                looked(shotAtMs, pipeline.unread, still, news = pipeline.unread || read, read = read && !pipeline.restless)
            } catch (e: Exception) {
                Log.w(TAG, "reading a frame failed", e)
            } finally {
                frame.close()
            }
        }
    }

    /** A picture of a screen left in graphics memory, with its fingerprint; copied out only when asked for. [done]: it has been closed. */
    internal class Uncopied(
        private val buffer: HardwareBuffer, internal val colorSpace: ColorSpace?, val hash: Long,
        /** It is black all over; only looked at for screen capture's. */
        val black: Boolean = false,
        private val done: () -> Unit = {},
    ) : AutoCloseable, Picture {
        private var copied: Bitmap? = null
        private var closed = false

        override val width get() = buffer.width
        override val height get() = buffer.height

        @Synchronized
        override fun bitmap(): Bitmap? = if (closed) null else copied ?: copyOut(buffer, colorSpace)?.also { copied = it }

        /** Read from the buffer where it can be (Pixels.argb), so a picture only probed is never copied out. */
        @Synchronized
        override fun pixelsInto(out: IntArray): Boolean {
            if (closed) return false
            if (copied == null && Perf.measure("shot.buffer") { Pixels.argb(buffer, colorSpace, out) }) return true
            return Picture.of(bitmap() ?: return false).pixelsInto(out)
        }

        @Synchronized
        override fun close() {
            closed = true
            copied?.recycle()
            copied = null
            buffer.close()
            done()
        }
    }

    /** What the tutorial has seen done on its screen: each count only goes up, so a step is done when its count has. */
    data class Practised(
        /** The screen's line has been read: there is something to look up. */
        val read: Boolean = false,
        /** Lookup is on, by the shortcut. */
        val lookup: Boolean = false,
        /** A word with an entry is showing. */
        val word: Boolean = false,
        /** Times the word looked up changed: the cursor moved, or another word was tapped. */
        val moves: Int = 0,
        val cards: Int = 0,
        /** Times lookup was closed again. */
        val closes: Int = 0,
        val wheels: Int = 0,
        /** The wheel, or a card opened from it, is up. */
        val wheelUp: Boolean = false,
        internal val at: Pair<Int, Int>? = null,
        internal val button: CardButton = CardButton.ADD,
    )

    companion object {
        /** A line read again within this long is the one kept, not a new one: a box read once, then again. */
        internal const val SAME_LINE_MS = 10 * 60_000L

        /** How long after the shortcut's last button is let go its release still counts as the shortcut's. */
        private const val CHORD_AFTER_MS = 150L

        internal const val TAG = "LfgService"

        /** The tutorial's row in the games table: this app's own package, as the practice line before it had. */
        const val PRACTICE_GAME = "LFG practice"
        internal const val PRACTICE = "\u0000practice"

        /** The screen the tutorial is showing on, or [Display.INVALID_DISPLAY] when it is not: there this app is read as a game. */
        @Volatile
        internal var practiceDisplay = Display.INVALID_DISPLAY

        /** The screens where another app's page hides every app, LFG's own pages too ([io.github.beesan.lfg.core.Screens.covered]). */
        @Volatile
        internal var coveredScreens: Set<Int> = emptySet()
        internal val _practice = MutableStateFlow(Practised())
        val practice: StateFlow<Practised> = _practice

        /** The tutorial's screen came to the front on [displayId], or left it (null): what was seen done starts afresh. */
        fun practiseOn(displayId: Int?) {
            // Where the line is, is said again by each opening, once it is laid out.
            if (displayId != null && practiceDisplay == Display.INVALID_DISPLAY) practiceBox = null
            practiceDisplay = displayId ?: Display.INVALID_DISPLAY
            if (displayId != null) _practice.value = Practised()
        }

        /** Where the tutorial's line is on its screen, in the screen's pixels: all of it that is read. */
        @Volatile
        var practiceBox: Box? = null

        /** Set-up is asking which buttons the shortcut should be: until it has its answer, no press is the shortcut. */
        @Volatile
        var choosingShortcut = false

        private const val SESSION_LOOK_BACK_S = 12 * 3600.0
        private const val PREFS = "service"
        private const val KEY_AWAITING = "awaiting"

        /** However still screen capture says the screen is, a picture is taken at least this often. */
        private const val QUIET_MOST_MS = 2_000L

        /** The longest the mark and the entry stay off the screen for a clean picture of it. */
        private const val ASIDE_MS = 2_000L

        /** How long after a window of ours left the screen a picture of the whole of it may still show it. */
        internal const val OURS_GONE_MS = 250L

        /** How long after that the game's pictures are not screen capture's. */
        private const val OURS_AWAY_MS = 1_000L

        /** After standing aside for a picture that had nothing new, how long before they do again. */
        private const val ASIDE_AGAIN_MS = 10_000L

        /** The longest that wait grows to, when they stand aside for nothing time after time. */
        private const val ASIDE_AGAIN_MOST_MS = 160_000L

        /** How long a region read waits through a black screen before taking it for an app that blocks pictures. */
        internal const val BLACK_GIVE_UP_MS = 15_000L

        /** Timings go to the log (tag LfgPerf) every this many looks at the screen. */
        private const val PERF_EVERY = 60

        internal const val BARS_GRACE_MS = 8_000L

        /** Text items that make a window an ordinary app's: a game's own menus seldom show this many as items. */
        internal const val TEXT_ITEMS = 5
        internal const val TEXT_ITEMS_MS = 5_000L

        /** How long the names of the installed emulators are trusted: one may be installed while the service runs. */
        internal const val HOST_TITLES_MS = 60_000L

        /** Looks in a row that must miss the game before lookup mode gives it up: about a second. */
        private const val LOST_LOOKS = 3

        /** How long after a dialogue box is drawn from lookup its first lines may bring lookup back: three looks. */
        internal const val LOOKUP_AFTER_BOX_MS = 2000L

        /** Hear, on the wheel: how long before the line appeared its sound starts, and the most of it played. */
        internal const val HEAR_LEAD_MS = 300L
        internal const val HEAR_MOST_MS = 20_000L

        /** How many lines' words are remembered for Furigana and Known words. */
        private const val WORDS_KEPT = 64

        /** How often, and how many times, the lookup window is looked for before its tap: a third of a second in all. */
        internal const val TAP_RETRY_MS = 30L
        internal const val TAP_TRIES = 12

        private val DPAD = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        )

        private val _running = MutableStateFlow(false)
        val running: StateFlow<Boolean> = _running

        /** A quick settings tile's swipe away of the shade takes this long. */
        internal const val SHADE_MS = 450L

        /** Scrolls an app reports this soon after a reading are its own settling, not the user's. */
        private const val SCROLL_GRACE_MS = 800L

        /** Our windows take a frame or two to leave the screen before a picture of it is taken. */
        internal const val OVERLAY_SETTLE_MS = 60L

        /** The service while it runs, for the quick settings tiles. */
        @Volatile
        var instance: LfgAccessibilityService? = null
            private set

        internal val _asking = MutableStateFlow(false)

        /** A region of an app is being read on every change. */
        val asking: StateFlow<Boolean> = _asking

        private val _pipeline = MutableStateFlow<ReadingPipeline?>(null)
        val pipeline: StateFlow<ReadingPipeline?> = _pipeline

        /** Set by the Games page: the service re-reads its rows before the next picture. */
        @Volatile
        var gamesChanged = false

        /** Games whose first-time screen was dismissed without answering: not re-asked until the user leaves the game. */
        private val welcomeSnoozed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        /** How long after launching the first-time screen we wait before allowing another launch for the same game. */
        private const val WELCOME_DEBOUNCE_MS = 3_000L

        /** How long with no game in front before a dismissed first-time screen may ask again on next open. */
        private const val WELCOME_RESET_MS = 10_000L

        fun snoozeWelcome(gameId: String) {
            welcomeSnoozed.add(gameId)
        }

        fun clearSnoozeWelcome(gameId: String) {
            welcomeSnoozed.remove(gameId)
        }

        /** Whether the switch is on in Android's settings, which holds even before the service has connected. */
        fun enabled(context: Context): Boolean {
            val wanted = ComponentName(context, LfgAccessibilityService::class.java)
            val on = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            // Android writes the class name in full or with a leading dot; parsing accepts both.
            return on.split(':').any { ComponentName.unflattenFromString(it) == wanted }
        }

        /** Remember that set-up sent the user to Android's page, so the service brings them back. */
        fun awaitConnection(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_AWAITING, true).apply()
        }
    }
}
