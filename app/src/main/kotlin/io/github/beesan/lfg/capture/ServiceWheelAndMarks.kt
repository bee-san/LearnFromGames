// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityWindowInfo
import io.github.beesan.lfg.anki.AnkiStatus
import io.github.beesan.lfg.anki.CardContent
import io.github.beesan.lfg.anki.CardResult
import io.github.beesan.lfg.anki.DictionaryKind
import io.github.beesan.lfg.ask.Asker
import io.github.beesan.lfg.core.FoundWord
import io.github.beesan.lfg.core.Furigana
import io.github.beesan.lfg.dict.LineWords
import io.github.beesan.lfg.core.Knowing
import io.github.beesan.lfg.core.KnownWordList
import io.github.beesan.lfg.core.LineMarks
import io.github.beesan.lfg.core.LookupPress
import io.github.beesan.lfg.core.OneScreenTile
import io.github.beesan.lfg.core.Perf
import io.github.beesan.lfg.core.Ruby
import io.github.beesan.lfg.core.Shortcut
import io.github.beesan.lfg.core.ShortcutHold
import io.github.beesan.lfg.core.WheelAction
import io.github.beesan.lfg.core.WheelSlice
import io.github.beesan.lfg.core.markWords
import io.github.beesan.lfg.lookup.Heard
import io.github.beesan.lfg.lookup.LookupLine
import io.github.beesan.lfg.ui.GameSounds
import io.github.beesan.lfg.ui.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The button of a one-button shortcut. While a game is in front, or lookup
 * is on, it starts and stops lookup and the game never receives it;
 * anywhere else it is the app's as ever.
 */
internal fun LfgAccessibilityService.oneButton(event: KeyEvent): Boolean {
    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
        // A face button keeps its own work in lookup and in a card from the wheel (A adds, B closes, X and Y theirs).
        val faceAtWork = event.keyCode in Shortcut.FACE && (controller.state.value.controllerMode || overlays.cardFor != null)
        oneButtonOurs = !faceAtWork && (controller.state.value.controllerMode || front != null || asked != null)
        if (oneButtonOurs) shortcutDown(anyApp = false)
    } else if (event.action == KeyEvent.ACTION_UP) {
        if (oneButtonOurs) shortcutUp(anyApp = false)
        return oneButtonOurs.also { oneButtonOurs = false }
    }
    return oneButtonOurs
}

/**
 * The shortcut went down. Over a game it waits to see whether it is held,
 * which opens the wheel, and is a tap only when let go soon; anywhere else
 * it acts at once, as it always has.
 */
internal fun LfgAccessibilityService.shortcutDown(anyApp: Boolean) {
    holdJob?.cancel()
    // Hide LFG, from the wheel, lasts until the shortcut: this press brings everything back, and is then what it always is.
    overlays.hidden = false
    when {
        // A box being drawn, or the wheel waiting to be pointed at: the shortcut puts it away.
        overlays.picking -> overlays.closePicker()
        overlays.wheelShown -> closeOverlay()
        overlays.canOpenWheel -> {
            shortcutHold.press(SystemClock.uptimeMillis())
            holdJob = scope.launch {
                delay(app.settings.prefs.value.wheelHoldMs.toLong())
                if (shortcutHold.holdReached(SystemClock.uptimeMillis()) && !overlays.openWheel()) shortcutHold.cancelHold()
                else if (overlays.wheelShown) LfgAccessibilityService._practice.update { it.copy(wheels = it.wheels + 1) }
            }
        }
        // The wheel, or a card from it: nothing else opens over it.
        overlays.wheelUp -> closeOverlay()
        // The question over a new game is answered first.
        overlays.askingVn -> Unit
        else -> toggleLookup(anyApp)
    }
}

/** The shortcut was let go: a tap turns lookup on or off, or closes the box from the wheel with it; a hold picks on the wheel. */
internal fun LfgAccessibilityService.shortcutUp(anyApp: Boolean) {
    holdJob?.cancel()
    when (shortcutHold.release()) {
        ShortcutHold.Release.TAP -> if (overlays.wheelUp) closeOverlay() else if (!overlays.askingVn) toggleLookup(anyApp)
        ShortcutHold.Release.HOLD -> overlays.letGoWheel()
        ShortcutHold.Release.NONE -> Unit
    }
}

/** The shortcut closes what it opened: the wheel or the box it opened, and lookup under them. */
internal fun LfgAccessibilityService.closeOverlay() {
    overlays.putAwayWheel()
    if (controller.state.value.controllerMode) controller.exitControllerMode()
}

/** A one-off reading (a box, or the whole screen) of the game in front, rather than of an ordinary app. */
internal fun LfgAccessibilityService.askedOverGame(): Boolean {
    val now = asked ?: return false
    return !now.continuous && front?.game?.packageName == now.packageName
}

/** The two buttons of the lookup shortcut, the same one twice for a shortcut of one button. */
internal fun LfgAccessibilityService.shortcutKeys(): Pair<Int, Int> = Shortcut.keys(app.settings.prefs.value.shortcut)

internal fun LfgAccessibilityService.ankiConnected(): Boolean {
    val now = SystemClock.uptimeMillis()
    if (ankiAskedAt == 0L || now - ankiAskedAt > 3_000) {
        ankiAskedAt = now
        ankiReady = runCatching { app.anki.status() == AnkiStatus.READY }.getOrDefault(false)
    }
    return ankiReady
}

/** Why a tile done here cannot act now, said in the wheel's middle; null when it can. */
internal fun LfgAccessibilityService.tileWhyNot(slice: WheelSlice, line: LookupLine?): String? = when (slice.action) {
    WheelAction.CARD, WheelAction.HEAR, WheelAction.ALOUD, WheelAction.COPY, WheelAction.LOOKUP ->
        "Nothing read on this screen yet".takeIf { line == null }
    // Your own list of known words marks words with no AnkiDroid.
    WheelAction.KNOWN -> "Connect AnkiDroid in Settings › Anki".takeIf {
        !app.settings.prefs.value.knownWords && !ankiConnected() && app.knownWords.keys(app.settings.prefs.value.learning.tag).isEmpty()
    }
    WheelAction.PROFILE -> "Add a second profile in Settings › Profiles".takeIf { app.profiles.list.value.size < 2 }
    else -> null
}

/** What a switch says of itself in the wheel's middle. */
internal fun LfgAccessibilityService.tileNote(slice: WheelSlice): String? {
    fun said(on: Boolean) = if (on) "On · pick to turn off" else "Off · pick to turn on"
    return when (slice.action) {
        WheelAction.FURIGANA -> said(app.settings.prefs.value.furigana)
        WheelAction.KNOWN -> said(app.settings.prefs.value.knownWords)
        WheelAction.PAUSE -> if (front?.game?.id in paused) "Paused · pick to resume" else null
        // Which profile is in use, and which a pick changes to.
        WheelAction.PROFILE -> app.profiles.list.value.let { all ->
            val at = all.indexOfFirst { it.inUse }
            if (all.size < 2 || at < 0) null else "${all[at].shown} · switch to ${all[(at + 1) % all.size].shown}"
        }
        else -> null
    }
}

/** A tile picked on the wheel, with the line the wheel acts on. */
internal fun LfgAccessibilityService.wheelTile(slice: WheelSlice, line: LookupLine?) {
    val playing = front
    val prefs = app.settings.prefs.value
    when (slice.action) {
        WheelAction.READ_SCREEN -> {
            // A game read in a box is read on its whole screen this once; one read whole is read again now.
            val screen = playing?.let { overlays.screen(it.displayId) }
            if (playing != null && screen != null && dialogueBox(playing.game, playing.displayId) != null) {
                // Read once, with lookup on it: closing lookup brings the game's own reading back.
                ask(screen, thenController = true)
            } else if (asked != null) {
                // Over a box read once, the whole screen is read again as the game is by itself.
                endAsked()
            } else {
                controller.setLines(emptyList())
                pipeline.forget()
                pipeline.readNext()
            }
        }
        WheelAction.READ_REGION -> pickRegion(pad = true, region = true)
        WheelAction.LOOKUP -> if (!controller.state.value.controllerMode && controller.state.value.lines.isNotEmpty()) lookUpScreen()
        WheelAction.FURIGANA -> {
            app.settings.update { it.copy(furigana = !it.furigana) }
            overlays.say(if (prefs.furigana) "Furigana off" else "Furigana on")
        }
        WheelAction.KNOWN -> {
            app.settings.update { it.copy(knownWords = !it.knownWords) }
            overlays.say(if (prefs.knownWords) "Known words off" else "Known words on: grey = mature, amber = learning, highlight = new, thick = the line's only new word")
        }
        WheelAction.CARD -> line?.let { lineCard(it) }
        WheelAction.LAST_CARD -> scope.launch {
            val picture = (line?.framePath ?: pipeline.latest.value?.framePath)?.let(::File)
            overlays.say(app.cards.pictureToLast(picture))
        }
        WheelAction.HEAR -> line?.let { hear(it) }
        WheelAction.ALOUD -> line?.let { spoken ->
            scope.launch { if (!app.speech.say(spoken.text)) overlays.say("This device has no ${app.settings.prefs.value.learning.title} voice installed.") }
        }
        WheelAction.COPY -> line?.let { copied ->
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("Line", copied.text))
            // Android 13 and later show their own notice of what was copied.
        }
        WheelAction.STATS -> overlays.openPage(MainActivity.PAGE_STATS, playing?.game?.id)
        WheelAction.NAMES -> overlays.openPage(MainActivity.PAGE_NAMES, playing?.game?.id)
        WheelAction.SEARCH -> overlays.openPage(MainActivity.PAGE_SEARCH, playing?.game?.id)
        WheelAction.SETTINGS -> overlays.openPage(MainActivity.PAGE_SETTINGS, playing?.game?.id)
        WheelAction.PROFILE -> app.profiles.next()?.let { overlays.say("Profile: ${it.shown}") }
        WheelAction.OTHER_SCREEN -> {
            app.settings.update { it.copy(secondScreenPanel = !it.secondScreenPanel) }
            overlays.say(if (prefs.secondScreenPanel) "Other screen panel off" else "Other screen panel on")
            overlays.onScreen(playing?.displayId ?: Display.INVALID_DISPLAY, true, playing != null)
        }
        // The game's own switch, as Settings › Games and apps sets it: its two screens stay the game's, LFG on one.
        WheelAction.ONE_SCREEN -> playing?.game?.let { game ->
            val on = !game.oneScreen
            val updated = game.copy(oneScreen = on)
            // Seen at once, so the wheel and the lines answer to it now; saved for the next time the game opens.
            front = playing.copy(game = updated)
            games.replaceAll { _, g -> if (g.id == updated.id) updated else g }
            namedGames.replaceAll { _, g -> if (g.id == updated.id) updated else g }
            scope.launch {
                withContext(Dispatchers.IO) { app.database.games().update(updated) }
                LfgAccessibilityService.gamesChanged = true
            }
            overlays.say(OneScreenTile.said(on))
            overlays.onScreen(playing.displayId, true, true)
        }
        WheelAction.PAUSE -> playing?.game?.let { game ->
            if (!paused.remove(game.id)) {
                paused += game.id
                if (controller.state.value.controllerMode) controller.exitControllerMode()
                controller.setLines(emptyList())
                overlays.say("Paused reading ${game.title}. Pick Pause reading again to resume.")
            } else {
                pipeline.forget()
                pipeline.readNext()
                overlays.say("Resumed reading ${game.title}.")
            }
        }
        else -> Unit
    }
}

/** An Anki card of the whole line, with its picture and voice, and its translation if it has one. */
internal fun LfgAccessibilityService.lineCard(line: LookupLine) {
    scope.launch {
        val ready = if (line.lineId != null) line else prepareLine(line)
        val id = ready.lineId ?: return@launch overlays.say("Couldn't save the line.")
        val translation = withContext(Dispatchers.IO) { app.database.lines().byId(id)?.translation }?.ifBlank { null }
        val content = CardContent(
            expression = ready.text, reading = "", sentence = ready.text, spanStart = 0, spanEnd = 0,
            senses = listOfNotNull(translation), gameName = ready.gameName, picturePath = ready.framePath,
            lineStartMs = ready.appearedAtMs.takeUnless { ready.fromApp }, fromApp = ready.fromApp,
        )
        val result = app.cards.add(id, content)
        when (result) {
            is CardResult.Added, is CardResult.Waiting -> GameSounds.play(Heard.CARD_MADE)
            is CardResult.Failed -> GameSounds.play(Heard.CARD_FAILED)
            // A line's card is only ever made new: its word is the line itself.
            CardResult.Duplicate, CardResult.Updated -> Unit
        }
        overlays.say(
            when (result) {
                is CardResult.Added -> "Card added"
                CardResult.Duplicate, CardResult.Updated -> "This line is already in Anki"
                is CardResult.Waiting -> "${result.reason} The card is saved in LFG until AnkiDroid is ready."
                is CardResult.Failed -> result.reason
            },
        )
    }
}

/** The line's voice again: the clip a card of it has, else the game's sound from when it appeared until the next line. */
internal fun LfgAccessibilityService.hear(line: LookupLine) {
    scope.launch {
        val row = line.lineId?.let { withContext(Dispatchers.IO) { app.database.lines().byId(it) } }
        val kept = row?.audioPath?.let(::File)?.takeIf { it.isFile }
        hearing?.release()
        hearing = null
        hearingTrack?.release()
        hearingTrack = null
        if (kept != null) {
            val player = MediaPlayer()
            hearing = runCatching {
                player.apply {
                    setDataSource(kept.path)
                    setOnCompletionListener { it.release(); if (hearing === it) hearing = null }
                    prepare()
                    start()
                }
            }.onFailure { player.release() }.getOrNull()
            return@launch
        }
        val start = line.appearedAtMs ?: row?.createdAt
        val samples = if (start == null) null else withContext(Dispatchers.IO) {
            // Where the next line began to appear, not when it had settled after typing out.
            val settled = row?.let { app.database.lines().nextAfter(it.gameId, it.createdAt) }?.createdAt
            val next = settled?.let { at -> app.media.appearedAfter(start)?.takeIf { it <= at } ?: at }
            SoundCapture.clip(start - LfgAccessibilityService.HEAR_LEAD_MS, minOf(next ?: System.currentTimeMillis(), start + LfgAccessibilityService.HEAR_MOST_MS))
        }
        if (samples == null || samples.size < SoundCapture.SAMPLE_RATE / 4) {
            overlays.say(
                if (!SoundCapture.running.value) "Game audio isn't being recorded. Try Read aloud instead." else "That line's audio isn't available any more. Try Read aloud instead.",
            )
            return@launch
        }
        hearingTrack = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(SoundCapture.SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(samples.size * 2)
                .build().apply {
                    write(samples, 0, samples.size)
                    play()
                }
        }.getOrNull()
    }
}

/** The line cut into the words the dictionaries know, the best match at each place, as stepping by word does. */
internal suspend fun LfgAccessibilityService.words(line: LookupLine): List<LfgAccessibilityService.Word> {
    val vn = app.characterNames.vnFor(line.gameId)
    val language = app.settings.prefs.value.learning
    // The same text splits otherwise in another language, or with another game's character names first.
    val key = "${language.tag}\u0000$vn\u0000${line.text}"
    synchronized(wordsOf) { wordsOf[key] }?.let { return it }
    val split = LineWords.split(line.text, language) { app.dictionaries.lookup(it, vn, maxResults = 1).firstOrNull() }
    val names = withContext(Dispatchers.IO) { split.flatMap { it.sources }.distinct().filter { app.dictionaries.kindOf(it) == DictionaryKind.NAMES } }
    val found = split.map { LfgAccessibilityService.Word(it.start, it.end, it.expression, it.reading, name = it.sources.isNotEmpty() && names.containsAll(it.sources)) }
    synchronized(wordsOf) { wordsOf[key] = found }
    return found
}

/**
 * What is drawn over each line on screen: readings for its kanji, and each word's Anki card. The cards are the
 * ones kept here ([io.github.beesan.lfg.anki.KnownCards]), read again behind the game when they are old. Only a
 * word looked for in every field of Anki waits for AnkiDroid: [soFar] is given the marks without it first.
 */
internal suspend fun LfgAccessibilityService.textMarks(
    lines: List<LookupLine>, furigana: Boolean, known: Boolean, soFar: (List<LineMarks>) -> Unit,
): List<LineMarks> = try {
    val prefs = app.settings.prefs.value
    val ankiOn = known && ankiConnected()
    val target = if (ankiOn) app.anki.target else null
    val everywhere = ankiOn && prefs.knownAllAnki
    val asksAnki = target != null || everywhere
    val noteType = if (everywhere) null else target?.modelId
    if (asksAnki && app.anki.words.stale(noteType)) scope.launch(Dispatchers.IO) { app.anki.words.refresh(noteType) }
    // Your own list: a word on it is known whatever Anki says, and with it words are marked with no AnkiDroid at all.
    val list = if (known) withContext(Dispatchers.IO) { app.knownWords.keys(prefs.learning.tag) } else emptySet()
    val marking = known && (asksAnki || list.isNotEmpty())
    val split = lines.filter { it.geometry != null }.map { line -> line to words(line) }
    // For each line, its words worth marking, as each may be written where it is known.
    val worth = if (!marking) emptyList() else split.map { (line, words) ->
        words.filter { w ->
            val surface = line.text.substring(w.start, w.end)
            // Japanese leaves out its particles and endings, short and all hiragana; another language keeps
            // a word of two letters or more (친구, 학교), or a Han character alone.
            if (prefs.learning.japanese) Furigana.worthKnowing(surface)
            else surface.codePointCount(0, surface.length) >= 2 || surface.any(Furigana::isKanji)
        }.map { it to KnownWordList.forms(it.expression, it.reading, line.text.substring(it.start, it.end)) }
    }
    // Words in no note's first field, which may be in another: AnkiDroid is asked about those of every line at once.
    val first = withContext(Dispatchers.IO) {
        worth.map { words ->
            words.map { (word, forms) ->
                word to when {
                    forms.any { KnownWordList.key(it) in list } -> Knowing.MATURE
                    asksAnki -> app.anki.words.knowing(noteType, forms)
                    else -> Knowing.NEW
                }
            }
        }
    }
    val missing = if (!everywhere) emptySet() else first.flatten().filter { (word, knowing) -> knowing == Knowing.NEW && !word.name }.map { it.first.expression }.toSet()
    fun marks(fields: Map<String, Knowing>) = split.mapIndexed { i, (line, words) ->
        val rubies = if (!furigana) emptyList() else words.flatMap { word ->
            Furigana.of(line.text.substring(word.start, word.end), word.expression, word.reading).map { Ruby(it.start + word.start, it.end + word.start, it.reading) }
        }
        val found = first.getOrNull(i).orEmpty().map { (word, knowing) ->
            FoundWord(word.start, word.end, word.expression, if (word.expression in missing) fields[word.expression] else knowing, word.name)
        }
        LineMarks(line.text, rubies, markWords(found))
    }
    val fields = app.anki.searched(missing)
    if (fields.size == missing.size) marks(fields) else {
        soFar(marks(fields))
        marks(withContext(Dispatchers.IO) { app.anki.searchFields(missing) })
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    // AnkiDroid gone, or a dictionary being replaced: the text is left unmarked.
    Log.w(LfgAccessibilityService.TAG, "marking the text failed", e)
    emptyList()
}

/** A question about the game in front, asked from the wheel. */
internal fun LfgAccessibilityService.askAboutGame(question: String) {
    val game = front?.game ?: run {
        overlays.onGameAnswer(null, "No game is open to ask about.")
        return
    }
    scope.launch {
        val result = withContext(Dispatchers.IO) {
            runCatching { app.asker.ask(game.id, game.title, question, withScreen = false) { text -> scope.launch { overlays.onGameText(text) } } }
        }
        val row = result.getOrNull()
        val sources = row?.let(Asker::sources).orEmpty().map { it.title.ifBlank { Uri.parse(it.url).host ?: it.url } }
        overlays.onGameAnswer(
            row?.let { it.answer + if (sources.isEmpty()) "" else "\n\nFrom " + sources.distinct().joinToString(", ") },
            result.exceptionOrNull()?.let { it.message ?: "That didn't work. Try again." },
        )
    }
}

/**
 * Starts lookup mode, or stops it. With [anyApp], an ordinary app in front
 * is read first. A press over a game may have to wait for its text to be read
 * ([lookUpScreen]), and a second one takes it back. One where nothing is read
 * in time does nothing: the message it used to bring sat over the game's text,
 * which was then not read from under it.
 */
internal fun LfgAccessibilityService.toggleLookup(anyApp: Boolean) {
    val state = controller.state.value
    when {
        // A box is being drawn: the shortcut puts it away, as it would lookup.
        overlays.picking -> overlays.closePicker()
        state.controllerMode -> controller.exitControllerMode()
        (front != null || asked != null) && state.lines.isNotEmpty() || readByItself() -> lookUpScreen()
        // An ordinary app, read on demand: read it now, then hand the controller the cursor. Not a game set to
        // Never: LFG leaves it alone, and the shortcut's buttons are the game's (many use the stick clicks).
        front == null -> if (anyApp && neverFront == null) ask(thenController = true)
        // Nothing read in a game with a dialogue box: the box may be in the wrong place, and with no
        // line there is no lookup to change it from. It is shown, to keep, draw again or take away.
        front?.game?.let { app.dialogueBoxes[it.id] } != null -> pickRegion()
    }
}

/** Whether the game in front is being read as it is played, so that a next picture of it can be waited for. */
private fun LfgAccessibilityService.readByItself() =
    front?.game?.id.let { it != null && it !in paused } && asked == null && Readers.reader != null

/**
 * Lookup on what the game in front shows now. That is the lines read last, and lookup opens at once,
 * unless the text may have changed since or there was none ([LookupPress]): then the next picture is
 * taken as soon as Android gives one, whatever text is on it is read at once, and lookup opens on that
 * ([openIfRead]). Until then nothing is drawn, as it would be in the picture, and the game keeps its buttons.
 */
internal fun LfgAccessibilityService.lookUpScreen() {
    val playing = front
    val state = controller.state.value
    // A word picked by touch is what lookup goes on from, whatever has come since; and what was read when asked is all there is.
    if (playing == null || state.selected || !readByItself()) return controller.enterControllerMode()
    val changedAt = if (ScreenChanges.watching && playing.displayId == Display.DEFAULT_DISPLAY) ScreenChanges.changedAt else null
    when (lookupPress.press(SystemClock.uptimeMillis(), state.lines.isNotEmpty(), changedAt)) {
        LookupPress.Answer.OPEN -> controller.enterControllerMode()
        LookupPress.Answer.CANCELLED -> endPress()
        LookupPress.Answer.WAIT -> {
            pressedOver = playing.game.id
            pipeline.readNextHalfTyped()
            lookNow.trySend(Unit)
            pressRunsOut = scope.launch {
                delay(LookupPress.WAIT_MS)
                pressRunsOut = null
                endPress()
                if (!canLookUp()) return@launch
                // Still changing, or no picture to be had: the lines there are.
                if (controller.state.value.lines.isNotEmpty()) controller.enterControllerMode()
                // Nothing read in a game with a dialogue box, as in [toggleLookup].
                else if (front?.game?.let { app.dialogueBoxes[it.id] } != null) pickRegion()
            }
        }
    }
}

/** A press of the shortcut no longer waits for the screen to be read. */
internal fun LfgAccessibilityService.endPress() {
    lookupPress.cancel()
    pressRunsOut?.cancel()
    pressRunsOut = null
    pipeline.readAsEver()
    endPressAside()
}

/** Whether lookup can still open for a press that waited: nothing else has come up over the game meanwhile. */
private fun LfgAccessibilityService.canLookUp() =
    readByItself() && front?.game?.id == pressedOver && !controller.state.value.controllerMode && !overlays.wheelUp && !overlays.picking && !overlays.askingVn

/** Opens lookup for a press that waited, once the lines on the screen are known to be the ones it was made for. */
internal fun LfgAccessibilityService.openIfRead() {
    // Lines just read are put in place first; this is asked again then.
    if (shownReading !== pipeline.latest.value || !lookupPress.ready(controller.state.value.lines.isNotEmpty())) return
    val waited = SystemClock.uptimeMillis() - lookupPress.sinceMs
    endPress()
    if (!canLookUp()) return
    Perf.add("press", waited * 1_000_000)
    Log.i(LfgAccessibilityService.TAG, "lookup opened $waited ms after the press, once the screen was read")
    controller.enterControllerMode()
}

/**
 * Taps a point of a screen as a finger would, once the window on top
 * there is one of ours. The tap is for the lookup window in the corner of
 * the game's screen; sent a moment before that window was up, it reached
 * the game under it, and a visual novel takes a tap as "next line". If the
 * window never comes, nothing is tapped.
 */
internal fun LfgAccessibilityService.tapOwnWindow(display: Int, x: Int, y: Int) {
    scope.launch {
        repeat(LfgAccessibilityService.TAP_TRIES) {
            if (ownWindowAt(display, x, y)) {
                val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
                val tap = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, 30))
                    .setDisplayId(display)
                    .build()
                if (!dispatchGesture(tap, null, null)) Log.w(LfgAccessibilityService.TAG, "the tap that brings the controller back was refused")
                return@launch
            }
            delay(LfgAccessibilityService.TAP_RETRY_MS)
        }
        Log.w(LfgAccessibilityService.TAG, "the lookup window was not up to be tapped")
    }
}

/** Whether a finger at this point of the screen would touch a window of ours, not the app under it. */
internal fun LfgAccessibilityService.ownWindowAt(display: Int, x: Int, y: Int): Boolean {
    val windows = try {
        windowsOnAllDisplays.get(display)
    } catch (e: Exception) {
        null
    } ?: return false
    val bounds = Rect()
    // Front to back, and only windows a touch can land on: the first one holding the point takes it.
    val top = windows.firstOrNull { w -> w.getBoundsInScreen(bounds).let { bounds.contains(x, y) } } ?: return false
    return top.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
}
