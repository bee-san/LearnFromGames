// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.lookup

import io.github.beesan.lfg.anki.AnkiBridge
import io.github.beesan.lfg.anki.AnkiStatus
import io.github.beesan.lfg.anki.CardContent
import io.github.beesan.lfg.anki.sensesByDictionary
import io.github.beesan.lfg.anki.CardMaker
import io.github.beesan.lfg.anki.CardResult
import io.github.beesan.lfg.core.CursorPos
import io.github.beesan.lfg.core.Selectable
import io.github.beesan.lfg.core.Selection
import io.github.beesan.lfg.core.TextCursor
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.core.rightToLeft
import io.github.beesan.lfg.data.LineStore
import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.dict.KanjiEntry
import io.github.beesan.lfg.dict.Pronunciation
import io.github.beesan.lfg.dict.WordAudio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class CardButton { ADD, ADDING, IN_ANKI, WAITING }

/** What a lookup does that can be heard: a step to another word, a card asked for, and the card made or not. */
enum class Heard { STEP, CARD_ASKED, CARD_MADE, CARD_FAILED }

/** A line that can be looked up in: on screen now (with [geometry]) or from the store (without). */
data class LookupLine(
    val text: String,
    /** Its row in `game_lines`; a card and a lookup are recorded against it. */
    val lineId: String?,
    val framePath: String?,
    val gameName: String,
    val geometry: TextLine? = null,
    /** When the line began to appear on screen, for sentence audio; null for a line from the store. */
    val appearedAtMs: Long? = null,
    /** Read from an ordinary app rather than a game: its card gets no sentence audio and no moving picture. */
    val fromApp: Boolean = false,
    /** [LineStore.SOURCE_OCR], [LineStore.SOURCE_TREE] or another source, for the row it is saved as. */
    val source: String = LineStore.SOURCE_OCR,
    /** The game's row, whose visual novel's character names are looked in first; null for none. */
    val gameId: String? = null,
    /** Kept as a menu's or a label's text, not the story's: the wheel acts on a line of the story first. */
    val menu: Boolean = false,
    /** Its row as the reading saved it, when it has one: its translation and cards with it. */
    val row: io.github.beesan.lfg.data.GameLine? = null,
)

/** The line the wheel and the panel act on with nothing picked: the story's newest on screen, else any kept line there. */
fun List<LookupLine>.storyLine(): LookupLine? =
    lastOrNull { it.geometry != null && it.lineId != null && !it.menu } ?: lastOrNull { it.geometry != null && it.lineId != null }

data class LookupState(
    val lines: List<LookupLine> = emptyList(),
    /** -1 when nothing is selected. */
    val line: Int = -1,
    /** The word looked up: where the lookup started, and where its match ends. A card marks this in its sentence. */
    val spanStart: Int = 0,
    val spanEnd: Int = 0,
    /**
     * Where the mark drawn from [spanStart] ends: the match in Whole word
     * selection, the one character in Character selection, and the one
     * character while there is no entry.
     */
    val markEnd: Int = 0,
    val entries: List<Entry> = emptyList(),
    /** The entry the controller is on: what A adds and Y says. */
    val entryIndex: Int = 0,
    /** Each entry's card button, in the order of [entries]. */
    val buttons: List<CardButton> = emptyList(),
    val message: String? = null,
    /** The controller drives the app and the game receives nothing. */
    val controllerMode: Boolean = false,
    /** The headword whose kanji the [entries] are, tapped there; null while they are the word's own. */
    val kanjiFrom: String? = null,
    /**
     * The word the [entries] are of when a link in another entry's definition led to them ([LookupController.followLink]),
     * and [linkFrom] the headword of that entry; both null otherwise.
     */
    val linked: String? = null,
    val linkFrom: String? = null,
    /** Senses picked for the card ([SensePicks]), by entry: they hold only for the [entries] they were picked in ([picksOf]). */
    val picks: Map<Int, Set<Int>> = emptyMap(),
    val picksOf: List<Entry>? = null,
    /** The entry and the dictionary's name or the box in it that L2 or R2 stopped at; it holds as [picks] do, and only in that entry ([stop]). */
    val stopAt: Pair<Int, SensePicks.Stop>? = null,
    /** The boxes in definitions opened (true) or closed by hand, by entry and place in [EntryHtml.boxes]; they hold as [picks] do ([turned]). */
    val boxes: Map<Int, Map<Int, Boolean>> = emptyMap(),
    /** How many times the pad folded a dictionary away or opened it: the entries are drawn again for each. */
    val folds: Int = 0,
    /** How many times a word was put on your list of known words or taken off it: its button is drawn again for each. */
    val knownTurns: Int = 0,
) {
    val picked: Map<Int, Set<Int>> get() = if (picksOf === entries) picks else emptyMap()
    val turned: Map<Int, Map<Int, Boolean>> get() = if (picksOf === entries) boxes else emptyMap()

    /** What the pad is on in the controller's entry that A opens and closes: a dictionary's name or a box. Null on a sense or nothing. */
    val stop: SensePicks.Stop? get() = stopAt?.takeIf { picksOf === entries && it.first == entryIndex }?.second

    /** The dictionary whose name the pad is on, or the box, by its place in [EntryHtml.boxes]; null on anything else. */
    val onName: String? get() = (stop as? SensePicks.Stop.Name)?.dictionary
    val onBox: Int? get() = (stop as? SensePicks.Stop.Box)?.box

    /** This with what is picked, turned and stopped at in the [entries] shown; what was so in others is let go. */
    internal fun marked(
        picked: Map<Int, Set<Int>> = this.picked, turned: Map<Int, Map<Int, Boolean>> = this.turned,
        stopAt: Pair<Int, SensePicks.Stop>? = this.stopAt.takeIf { picksOf === entries },
    ) = copy(picks = picked, boxes = turned, stopAt = stopAt, picksOf = entries)

    /** The headword the [entries] were reached from, one of its kanji or a link in its entry followed: where Back goes. Null for the word's own. */
    val backTo: String? get() = kanjiFrom ?: linkFrom
    val entry: Entry? get() = entries.getOrNull(entryIndex)
    val button: CardButton get() = buttons.getOrNull(entryIndex) ?: CardButton.ADD
    val selected: Boolean get() = line in lines.indices
    val selectedLine: LookupLine? get() = lines.getOrNull(line)
}

enum class Move { LEFT, RIGHT, UP, DOWN }

/**
 * Lookup from a character of a line, by touch or by controller, and the card
 * made from it. One instance serves the game overlays; the Lines screen has
 * its own.
 */
class LookupController(
    private val scope: CoroutineScope,
    /** Entries for the text, in the game of the given id (null for none). */
    private val lookup: suspend (String, String?) -> List<Entry>,
    private val cards: CardMaker,
    private val anki: AnkiBridge,
    private val store: LineStore,
    private val audio: WordAudio? = null,
    /**
     * Gives a line not kept in the store a row and a picture, the moment a
     * card is made from it: lines from apps are kept only when asked, and a
     * card needs the line it quotes.
     */
    private val prepare: suspend (LookupLine) -> LookupLine = { it },
    /** Whole word or Character, and whether only Japanese characters can be picked: Settings › Controls. */
    private val selection: () -> Selection = { Selection() },
    /** The entries for one kanji in the kanji dictionary (Settings › Dictionaries). */
    private val lookupKanji: suspend (String) -> List<Entry> = { emptyList() },
    /**
     * The card button was pressed on a word that is in Anki already. True when that is all there is to do:
     * in the tutorial, where opening AnkiDroid at the card would take the player out of what they are trying.
     */
    private val alreadyInAnki: () -> Boolean = { false },
    /** Something happened that has a sound over a game ([Heard]): only what the player did, never a line arriving by itself. */
    private val heard: (Heard) -> Unit = {},
    /**
     * A kept line of the game that is not on screen: the one before [from] when [older], else the one after it;
     * with [from] null, the newest of them. Null when there is none. Up past the top of the screen steps into them.
     */
    private val earlier: (from: LookupLine?, older: Boolean) -> LookupLine? = { _, _ -> null },
    /** The dictionaries folded away in the entries, by name, and one folded away or opened by the pad. */
    private val folded: () -> Set<String> = { emptySet() },
    private val fold: (dictionary: String, folded: Boolean) -> Unit = { _, _ -> },
    /** Puts an entry's word on your list of known words, or takes it off ([io.github.beesan.lfg.KnownWords.toggle]). */
    private val markKnown: (Entry) -> Unit = {},
) {
    private val _state = MutableStateFlow(LookupState())
    val state: StateFlow<LookupState> = _state

    /** What became of each word carded from each line, so its button reads the same on return. */
    private val done = HashMap<Pair<String?, String>, CardButton>()

    /** The cards on their way to Anki, keyed as [done] is, once for each: a button left Adding by one come back since is Add again. */
    private val making = ArrayList<Pair<String?, String>>()
    private var cursor: TextCursor? = null
    private var selecting: Job? = null
    private var resting: Job? = null

    /**
     * A lookup on its way, the stick resting, or where lookup was last closed:
     * the line it was asked of, that line's place among the lines then, and
     * the character asked for.
     */
    internal class Spot(val line: LookupLine, val index: Int, val at: Int) {
        /** Where its line is among [lines]: the same row, its text the same up to and with the character asked for; -1 when it has gone. */
        fun placeIn(lines: List<LookupLine>): Int {
            val text = line.text
            if (at !in text.indices) return -1
            val upTo = (at + Character.charCount(text.codePointAt(at))).coerceAtMost(text.length)
            // A line with no row (an app's, not kept) is known by its text alone.
            fun same(other: LookupLine) =
                (line.lineId == null || other.lineId == line.lineId) && upTo <= other.text.length && other.text.regionMatches(0, text, 0, upTo)
            // Where it was, when it is there still: two lines alike are told apart by their places.
            if (lines.getOrNull(index)?.let(::same) == true) return index
            return lines.indexOfFirst(::same)
        }

        /** This spot on [lines] when its line is still there and the character can still hold the cursor; null otherwise. */
        fun resumeIn(lines: List<LookupLine>, japaneseOnly: Boolean): CursorPos? {
            val place = placeIn(lines)
            if (place < 0 || !Selectable.at(lines[place].text, at, japaneseOnly)) return null
            return CursorPos(place, at)
        }
    }

    private var pending: Spot? = null

    /** Where lookup was last closed on the screen's lines, so reopening starts where you left it. */
    private var remembered: Spot? = null

    /**
     * A line read earlier that is being looked into beside the ones on screen
     * ([lookIn]). It is the last of the state's lines and has no place on
     * screen; the lines on screen keep theirs, and their tap strips.
     */
    private var away: LookupLine? = null

    /**
     * The lookups gone out from to reach what is shown, a kanji's entry or a linked word's: each as it was
     * when it was left, the last of them what Back shows again.
     */
    private val trail = ArrayList<LookupState>()

    private fun onScreen(state: LookupState) = if (away != null) state.lines.dropLast(1) else state.lines

    /**
     * New text on screen, which is read while a word is looked up too. A word
     * whose line is still there stays chosen; one whose line has gone is
     * replaced by the first word of the new text, so the entry follows the game.
     * A word still on its way is looked up where its own line is now.
     */
    fun setLines(lines: List<LookupLine>) {
        val before = _state.value
        val shown = onScreen(before)
        if (lines.map { it.text } == shown.map { it.text } && lines.map { it.lineId } == shown.map { it.lineId }) {
            // The same lines read again (their boxes may have shifted by a pixel): keep the selection.
            _state.update { it.copy(lines = lines + listOfNotNull(away)) }
            return
        }
        if (remembered?.placeIn(lines)?.let { it < 0 } == true) remembered = null
        // A lookup still on its way, or the stick resting, follows its own line: it was asked for that word, not the one shown.
        val asked = pending?.takeIf { !landed || resting?.isActive == true }
        val picked = before.selectedLine
        if (picked != null) {
            // The word's line as it was up to the word's end, with other lines changed around it or more
            // of itself typed out after it; or the earlier line looked into, which is not on screen at all.
            val still = if (before.line >= shown.size) lines.size else lines.indexOfFirst {
                it.lineId != null && it.lineId == picked.lineId && before.spanEnd <= it.text.length &&
                    it.text.regionMatches(0, picked.text, 0, before.spanEnd)
            }
            if (still >= 0) {
                val next = lines + listOfNotNull(away)
                _state.update { it.copy(lines = next, line = still) }
                // The same lines in the same places, only more typed out: the Rights retraced by Left are kept.
                if (cursor != null) cursor = cursorOver(next).also { fresh -> if (still == before.line) cursor?.let(fresh::carry) }
                asked?.let { follow(it, next) }
                return
            }
            // The same line read a little differently before the word's end: the word is kept where it is now.
            val reread = lines.indexOfFirst { it.lineId != null && it.lineId == picked.lineId }
            val from = if (reread < 0) -1 else Reread.at(lines[reread].text, picked.text, before.spanStart, before.spanEnd)
            if (from >= 0) {
                val next = lines + listOfNotNull(away)
                val by = from - before.spanStart
                _state.update {
                    it.copy(lines = next, line = reread, spanStart = from, spanEnd = it.spanEnd + by, markEnd = it.markEnd + by)
                }
                if (cursor != null) cursor = cursorOver(next)
                asked?.let { follow(it, next) }
                return
            }
        }
        selecting?.cancel()
        resting?.cancel()
        cursor = null
        trail.clear()
        // An earlier line looked into, its word still on its way, stays beside the new text, as it does once the entry has come.
        away = away?.takeIf { asked?.line === it }
        val next = lines + listOfNotNull(away)
        _state.value = LookupState(lines = next, controllerMode = before.controllerMode)
        // The word asked for, its line still here: looked up there, not dropped for the new text's first word.
        val again = asked?.placeIn(next) ?: -1
        if (asked != null && again >= 0) {
            if (before.controllerMode) cursor = cursorOver(next)
            lookUp(again, asked.at)
            return
        }
        pending = null
        if (before.controllerMode) enterControllerMode()
        // A word chosen by touch is followed by the new text's first word too: the entry was up, and stays up.
        else if (picked != null) cursorOver(lines).first()?.let { lookUp(it.line, it.index) }
    }

    /**
     * New lines came while [asked] was on its way: it is asked again where its line is now when that
     * line moved or changed, let go when the line has gone, and left alone when it is as it was.
     */
    private fun follow(asked: Spot, lines: List<LookupLine>) {
        val now = asked.placeIn(lines)
        if (now == asked.index && lines[now].text == asked.line.text) return
        val rested = resting?.isActive == true
        selecting?.cancel()
        resting?.cancel()
        when {
            now < 0 -> pending = null
            // The stick still resting rests on its character where it is now, so a held stick is not looked up at each step.
            rested -> rest(now, asked.at)
            else -> lookUp(now, asked.at)
        }
    }

    /**
     * Looks a word up in [line], which was read earlier, from [index]. The
     * lines on screen stay as they are; if [line] is one of them, the word is
     * picked there.
     */
    fun lookIn(line: LookupLine, index: Int) {
        val state = _state.value
        val shown = onScreen(state)
        val here = shown.indexOfFirst { it.lineId != null && it.lineId == line.lineId }
        if (here >= 0) {
            select(here, index)
            return
        }
        if (away?.lineId != line.lineId || away?.text != line.text) {
            selecting?.cancel()
            resting?.cancel()
            pending = null
            away = line
            _state.value = LookupState(lines = shown + line, controllerMode = state.controllerMode)
            if (state.controllerMode) cursor = cursorOver(_state.value.lines)
        }
        select(shown.size, index)
    }

    /** Looks up the longest word starting at [index] of line [line]: a tap, or the cursor put there. */
    fun select(line: Int, index: Int) {
        val target = _state.value.lines.getOrNull(line) ?: return
        if (!Selectable.at(target.text, index, selection().japaneseOnly)) return
        cursor?.forget()
        resting?.cancel()
        lookUp(line, index)
    }

    /** Whether the last lookup's entries are shown: until then a line moved under it is looked up again in its new place. */
    @Volatile
    private var landed = true

    private fun lookUp(line: Int, at: Int) {
        val target = _state.value.lines.getOrNull(line) ?: return
        if (at !in target.text.indices) return
        // A language looked up by the word: wherever in the word the tap or the cursor is, its first letter.
        val byWord = selection().wordStart
        val index = if (byWord) Selectable.wordStart(target.text, at) else at
        selecting?.cancel()
        trail.clear()
        landed = false
        pending = Spot(target, line, at)
        selecting = scope.launch {
            val entries = io.github.beesan.lfg.core.Perf.measure("lookup") { lookup(target.text.substring(index), target.gameId) }
            val first = entries.firstOrNull()
            val character = (index + Character.charCount(target.text.codePointAt(index))).coerceAtMost(target.text.length)
            // A word no dictionary has is still one word: marked whole, and stepped over whole.
            val unknown = if (byWord) Selectable.wordEnd(target.text, index).coerceAtLeast(character) else character
            val end = if (first == null) unknown else (index + first.matched.length).coerceAtMost(target.text.length)
            landed = true
            pending = null
            var shown = false
            _state.update {
                shown = it.lines.getOrNull(line)?.text == target.text
                if (!shown) return@update it
                it.copy(
                    line = line, spanStart = index, spanEnd = end, markEnd = if (selection().wholeWord) end else character,
                    entries = entries, entryIndex = 0,
                    buttons = entries.map { e -> done[target.lineId to e.expression] ?: CardButton.ADD },
                    message = if (first == null) "No entry" else null,
                    kanjiFrom = null, linked = null, linkFrom = null,
                )
            }
            // Its line changed under it on the way, so none of it was shown: nothing is kept or checked for it.
            if (!shown || first == null) return@launch
            target.lineId?.let { store.recordLookup(it, first.expression, first.reading) }
            // Every entry shows its own button, so each is checked; the first is looked at first.
            for (entry in entries.distinctBy { it.expression }) checkDuplicate(target, entry)
        }
    }

    /**
     * A kanji of a headword was tapped: its entry in the kanji dictionary
     * takes the word's place, with a way back ([backToWord]). Its card button
     * mines the kanji.
     */
    fun lookUpKanji(codePoint: Int) = lookUpKanji(codePoint, null)

    /**
     * X with a controller: the headword's kanji one at a time, in its order, then each word its entry points
     * at ([EntryHtml.links]), and after the last the word again.
     */
    fun stepKanji() {
        val s = _state.value
        val from = s.backTo
        // What is stepped through belongs to the entry gone out from: the one shown, or the one Back goes to.
        val level = if (from == null) s else trail.lastOrNull() ?: return
        val entry = level.entry?.takeIf { from == null || it.expression == from } ?: level.entries.firstOrNull { it.expression == from } ?: return backToWord()
        val kanji = SensePicks.kanjiOf(entry.expression)
        val links = EntryHtml.links(entry)
        val at = when {
            s.kanjiFrom != null -> kanji.indexOf(s.entries.firstOrNull()?.expression?.codePointAt(0) ?: -1)
            s.linked != null -> links.indexOf(s.linked).let { if (it < 0) it else kanji.size + it }
            else -> -1
        }
        // Somewhere X does not go (a kanji of another entry, tapped): back, as after the last.
        if (from != null && at < 0) return backToWord()
        stepTo(entry.expression, kanji, links, at + 1)
    }

    /** X's stop at [place] among a headword's kanji and then its links. One with no entry is passed over; past the last, the word again. */
    private fun stepTo(headword: String, kanji: List<Int>, links: List<String>, place: Int) {
        val next = { stepTo(headword, kanji, links, place + 1) }
        when {
            place < kanji.size -> lookUpKanji(kanji[place], headword, next)
            place < kanji.size + links.size -> find(links[place - kanji.size], headword, stepping = true, onNone = next)
            else -> backToWord()
        }
    }

    /**
     * [headword]: the word whose kanji is looked up, when known; else the first entry with the kanji in it.
     * [onNone] in place of saying that the kanji dictionary has no such kanji.
     */
    private fun lookUpKanji(codePoint: Int, headword: String?, onNone: (() -> Unit)? = null) {
        if (!Character.isValidCodePoint(codePoint)) return
        val kanji = String(Character.toChars(codePoint))
        val before = _state.value
        val line = before.selectedLine ?: return
        selecting?.cancel()
        // A word on its way is let go for the kanji of the one shown.
        pending = null
        selecting = scope.launch {
            val entries = lookupKanji(kanji)
            val shown = _state.value
            if (shown.line != before.line || shown.spanStart != before.spanStart || shown.selectedLine?.text != line.text) return@launch
            if (entries.isEmpty()) {
                if (onNone != null) onNone() else _state.update { it.copy(message = "$kanji is not in the kanji dictionary.") }
                return@launch
            }
            // From one kanji to the next the way back stays the word's; from anything else, what is shown is where Back goes.
            val from = if (shown.kanjiFrom != null) trail.lastOrNull() ?: shown else shown.also { trail += it }
            _state.update {
                it.copy(
                    entries = entries, entryIndex = 0,
                    // A kanji's card is not the card of the one-kanji word of the same spelling.
                    buttons = entries.map { e -> done[line.lineId to KANJI + e.expression] ?: CardButton.ADD },
                    message = null,
                    kanjiFrom = headword ?: from.entries.firstOrNull { kanji in it.expression }?.expression ?: from.entry?.expression ?: kanji,
                    linked = null, linkFrom = null,
                )
            }
            for (entry in entries.distinctBy { it.expression }) checkDuplicate(line, entry, kanji = true)
        }
    }

    /**
     * A link in an entry's definition was tapped ([io.github.beesan.lfg.ui.EntryLink.FIND]): the word it points at
     * takes the entries' place, with a way back ([backToWord]). A link in what a link led to goes one further in,
     * and Back comes out the same way.
     */
    fun followLink(link: Int) {
        val entry = _state.value.entries.getOrNull(SensePicks.entryOf(link)) ?: return
        val word = EntryHtml.links(entry).getOrNull(SensePicks.placeOf(link)) ?: return
        find(word, entry.expression)
    }

    /**
     * [word] looked up as a link from [from]'s entry points at it. [stepping]: X is going from one of an entry's
     * links to the next, so the way back stays the entry's. [onNone] in place of saying that no dictionary has the word.
     */
    private fun find(word: String, from: String, stepping: Boolean = false, onNone: (() -> Unit)? = null) {
        val before = _state.value
        val line = before.selectedLine ?: return
        selecting?.cancel()
        // A word on its way is let go for the one the link points at.
        pending = null
        selecting = scope.launch {
            val entries = Linked.whole(lookup(word, line.gameId))
            val shown = _state.value
            if (shown.line != before.line || shown.spanStart != before.spanStart || shown.selectedLine?.text != line.text) return@launch
            if (entries.isEmpty()) {
                if (onNone != null) onNone() else _state.update { it.copy(message = "No entry for $word") }
                return@launch
            }
            if (!stepping || shown.backTo == null) trail += shown
            _state.update {
                it.copy(
                    entries = entries, entryIndex = 0,
                    buttons = entries.map { e -> done[line.lineId to e.expression] ?: CardButton.ADD },
                    message = null, kanjiFrom = null, linked = word, linkFrom = from,
                )
            }
            for (entry in entries.distinctBy { it.expression }) checkDuplicate(line, entry)
        }
    }

    /** Back from a kanji's entry, or a linked word's, to the entries it was reached from. */
    fun backToWord() {
        if (trail.isEmpty()) return
        val back = trail.removeAt(trail.lastIndex)
        selecting?.cancel()
        val lineId = _state.value.selectedLine?.lineId
        _state.update {
            it.copy(
                entries = back.entries, entryIndex = back.entryIndex,
                buttons = back.entries.mapIndexed { i, e ->
                    // As [done] has it: a kanji's card apart from the one-kanji word's.
                    val key = lineId to (if (back.kanjiFrom != null) KANJI + e.expression else e.expression)
                    // Left Adding by a card that has come back since, and failed: it can be asked for again.
                    done[key] ?: back.buttons.getOrElse(i) { CardButton.ADD }.let { b -> if (b == CardButton.ADDING && key !in making) CardButton.ADD else b }
                },
                message = null, kanjiFrom = back.kanjiFrom, linked = back.linked, linkFrom = back.linkFrom,
                // The senses picked there are picked again, and its boxes open again: what was done on the way does not go back with it.
                picks = back.picks, picksOf = back.picksOf, stopAt = back.stopAt, boxes = back.boxes,
            )
        }
    }

    /** The words with a card in Anki that is not one of the note type cards go to: the first press of Add card says so, the next adds. */
    private val cardElsewhere = HashSet<String>()

    /** [kanji]: the entry is a kanji's, which only a kanji card in Anki is the card of. */
    private suspend fun checkDuplicate(line: LookupLine, entry: Entry, kanji: Boolean = false) {
        if (done.containsKey(line.lineId to (if (kanji) KANJI + entry.expression else entry.expression))) return
        val (duplicate, elsewhere) = withContext(Dispatchers.IO) {
            try {
                val target = anki.target.takeIf { anki.status() == AnkiStatus.READY }
                val here = target != null && anki.isDuplicate(target, entry.expression, kanji)
                here to (target != null && !here && !kanji && anki.hasCard(entry.expression))
            } catch (_: Exception) {
                false to false
            }
        }
        if (elsewhere) cardElsewhere += entry.expression else cardElsewhere -= entry.expression
        if (!duplicate) return
        setButtons(entry.expression, CardButton.IN_ANKI, onlyFrom = CardButton.ADD)
    }

    /** Sets the button of each shown entry with this headword; the same word's entries share a card. */
    private fun setButtons(expression: String, button: CardButton, onlyFrom: CardButton? = null, message: String? = null) = _state.update { s ->
        if (s.entries.none { it.expression == expression }) return@update s
        s.copy(
            buttons = s.entries.mapIndexed { i, e ->
                val now = s.buttons.getOrNull(i) ?: CardButton.ADD
                if (e.expression == expression && (onlyFrom == null || now == onlyFrom)) button else now
            },
            message = message ?: s.message,
        )
    }

    /** Says a shown word, the controller's by default, from the word audio when it is installed. */
    fun playAudio(index: Int = _state.value.entryIndex) {
        _state.value.entries.getOrNull(index)?.let { audio?.play(it) }
    }

    /** Makes the entry at [index] the one A adds and a note is on. */
    fun selectEntry(index: Int) = _state.update { if (index in it.entries.indices) withEntry(it, index) else it }

    /** [state] on entry [index], the word marked on screen as long as that entry matched. */
    private fun withEntry(state: LookupState, index: Int): LookupState {
        val matched = state.entries.getOrNull(index)?.matched.orEmpty()
        val text = state.lines.getOrNull(state.line)?.text
        // A kanji's entry, or a linked word's, matched nothing in the line: the word marked there stays.
        if (state.backTo != null || matched.isEmpty() || text == null) return state.copy(entryIndex = index)
        val end = (state.spanStart + matched.length).coerceAtMost(text.length)
        return state.copy(entryIndex = index, spanEnd = end, markEnd = if (selection().wholeWord) end else state.markEnd)
    }

    fun pickSense(link: Int) = pickSense(SensePicks.entryOf(link), SensePicks.placeOf(link))

    /** A tap on a sense of an entry picks it for the card, or lets it go. */
    fun pickSense(entryIndex: Int, place: Int) = _state.update { s ->
        val entry = s.entries.getOrNull(entryIndex) ?: return@update s
        if (place !in SensePicks.choosable(entry)) return@update s
        s.marked(picked = s.picked + (entryIndex to SensePicks.toggle(s.picked[entryIndex].orEmpty(), place)), stopAt = null)
    }

    private fun stops(state: LookupState, entry: Entry) = SensePicks.stops(entry, folded(), state.turned[state.entryIndex].orEmpty())

    /**
     * L2 and R2: down or up the controller's entry a stop at a time, a dictionary's name and then its senses and boxes.
     * A sense stopped at is the one picked for the card; on a name or a box none is, and A opens or closes that
     * ([press]). Past either end, nothing; but [held], the button stays on the last stop. False when it went nowhere.
     */
    fun stepSense(step: Int, held: Boolean = false): Boolean {
        var moved = false
        _state.update { s ->
            moved = false
            val entry = s.entry ?: return@update s
            val at = s.stop ?: s.picked[s.entryIndex]?.singleOrNull()?.let { SensePicks.Stop.Sense(it) }
            val next = SensePicks.step(stops(s, entry), at, step)
            if (next == null && (held || at == null)) return@update s
            moved = true
            s.marked(
                picked = s.picked + (s.entryIndex to setOfNotNull((next as? SensePicks.Stop.Sense)?.place)),
                stopAt = next?.takeIf { it !is SensePicks.Stop.Sense }?.let { s.entryIndex to it },
            )
        }
        return moved
    }

    /** A on the pad: on a dictionary's name or a box in a definition it opens it, or closes it; anywhere else it is the card button. */
    fun press() {
        val s = _state.value
        when (val stop = s.stop) {
            is SensePicks.Stop.Name -> {
                fold(stop.dictionary, stop.dictionary !in folded())
                _state.update { it.copy(folds = it.folds + 1) }
            }
            is SensePicks.Stop.Box -> {
                val entry = s.entry ?: return
                // Its dictionary was folded away by a tap since: the box is out of sight, and A is not for it.
                if (stop !in stops(s, entry)) return addCard()
                turnBox(s.entryIndex, stop.box, !SensePicks.isOpen(EntryHtml.boxes(entry), stop.box, s.turned[s.entryIndex].orEmpty()))
            }
            else -> addCard()
        }
    }

    /** A box in a definition, by its number in the list's page ([SensePicks.link]), was tapped open or closed there. */
    fun turnBox(link: Int, open: Boolean) = turnBox(SensePicks.entryOf(link), SensePicks.placeOf(link), open)

    private fun turnBox(entryIndex: Int, box: Int, open: Boolean) = _state.update { s ->
        val boxes = EntryHtml.boxes(s.entries.getOrNull(entryIndex) ?: return@update s)
        if (box !in boxes.indices) return@update s
        val turned = s.marked(turned = s.turned + (entryIndex to s.turned[entryIndex].orEmpty() + (box to open)))
        // The pad was on a box in the one closed, which is out of sight now: it is on the closed one.
        val on = turned.stopAt?.takeIf { it.first == entryIndex }?.second as? SensePicks.Stop.Box
        if (!open && on != null && SensePicks.isIn(boxes, on.box, box)) turned.copy(stopAt = entryIndex to SensePicks.Stop.Box(box)) else turned
    }

    fun nextEntry() = stepEntry(+1)
    fun previousEntry() = stepEntry(-1)

    private fun stepEntry(step: Int) = _state.update {
        val index = (it.entryIndex + step).coerceIn(0, (it.entries.size - 1).coerceAtLeast(0))
        if (index == it.entryIndex) return@update it
        withEntry(it, index).copy(message = null)
    }

    /**
     * The card button of a shown entry, the controller's by default: adds the
     * card, or opens it in AnkiDroid when it is there already.
     */
    fun addCard(index: Int = _state.value.entryIndex) {
        val state = _state.value
        val entry = state.entries.getOrNull(index) ?: return
        val shown = state.selectedLine ?: return
        when (state.buttons.getOrNull(index) ?: CardButton.ADD) {
            CardButton.IN_ANKI -> {
                if (alreadyInAnki()) {
                    _state.update { it.copy(message = "This word is already in your Anki deck.") }
                    return
                }
                scope.launch(Dispatchers.IO) {
                    try {
                        anki.target?.let { anki.noteId(it, entry.expression, state.kanjiFrom != null) }?.let { anki.openNote(it) }
                    } catch (_: Exception) {
                        // AnkiDroid is gone, refused, or too old for the link; the card is still there.
                    }
                }
                return
            }
            CardButton.ADD -> if (state.kanjiFrom == null && cardElsewhere.remove(entry.expression)) {
                _state.update { it.copy(message = "${entry.expression} already has a card in Anki. Press again to add another.") }
                return
            }
            else -> return
        }
        make(state, index, entry, shown, update = false)
    }

    /**
     * The Known button of a shown entry, the controller's by default: its word goes on your list of known words, or
     * off it. There only for a word with no card, as one in Anki is known by its card.
     */
    fun toggleKnown(index: Int = _state.value.entryIndex) {
        val state = _state.value
        val entry = state.entries.getOrNull(index) ?: return
        if (state.kanjiFrom != null || (state.buttons.getOrNull(index) ?: CardButton.ADD) != CardButton.ADD) return
        scope.launch {
            withContext(Dispatchers.IO) { markKnown(entry) }
            _state.update { it.copy(knownTurns = it.knownTurns + 1, message = null) }
        }
    }

    /** Start on the pad: the button beside the card button, which is one or the other. */
    fun pressSecond() = if (_state.value.button == CardButton.IN_ANKI) updateCard() else toggleKnown()

    /**
     * The second card button of a shown entry, the controller's by default, there while the word is in Anki: the
     * card it has takes this line for the one it had, with the line's picture, voice and translation
     * ([CardMaker.update]). Nothing for a word with no card.
     */
    fun updateCard(index: Int = _state.value.entryIndex) {
        val state = _state.value
        val entry = state.entries.getOrNull(index) ?: return
        val shown = state.selectedLine ?: return
        if (state.buttons.getOrNull(index) != CardButton.IN_ANKI) return
        // In the tutorial the card is one of the player's own: the practice line is not put on it.
        if (alreadyInAnki()) {
            _state.update { it.copy(message = "This word is already in your Anki deck.") }
            return
        }
        make(state, index, entry, shown, update = true)
    }

    /** The card of [entry] from the line [shown]: a new one, or with [update] the one its word has, given this line. */
    private fun make(state: LookupState, index: Int, entry: Entry, shown: LookupLine, update: Boolean) {
        setButtons(entry.expression, CardButton.ADDING)
        heard(Heard.CARD_ASKED)
        _state.update { it.copy(message = null) }
        val kanji = state.kanjiFrom != null
        // As [done] has it: a kanji's card apart from the one-kanji word's.
        val headword = if (kanji) KANJI + entry.expression else entry.expression
        val asked = shown.lineId to headword
        // What the button goes back to when nothing came of it.
        val unmade = if (update) CardButton.IN_ANKI else CardButton.ADD
        making += asked
        scope.launch {
            var saved: Pair<String?, String>? = null
            try {
                val line = if (shown.lineId != null) shown else prepare(shown).also { ready ->
                    // The line has its row now: a second card from it goes to the same one.
                    _state.update { s -> s.copy(lines = s.lines.map { if (it === shown) ready else it }) }
                }
                val lineId = line.lineId ?: run {
                    heard(Heard.CARD_FAILED)
                    if ((_state.value.kanjiFrom != null) == kanji) setButtons(entry.expression, unmade, message = "The line could not be saved.")
                    return@launch
                }
                saved = (lineId to headword).takeIf { it != asked }?.also { making += it }
                val content = CardContent(
                    expression = entry.expression,
                    reading = if (kanji) KanjiEntry.reading(entry) else entry.reading,
                    sentence = line.text,
                    // The entry picked marks as much of the sentence as it matched, not the first entry's whole span.
                    // A kanji's entry, or a linked word's, matched nothing there: the word looked up stays marked.
                    spanStart = state.spanStart,
                    spanEnd = if (state.backTo != null || entry.matched.isEmpty()) state.spanEnd else (state.spanStart + entry.matched.length).coerceAtMost(line.text.length),
                    senses = if (kanji) KanjiEntry.senses(entry) else entry.senses(),
                    dictionaries = if (kanji) emptyList() else sensesByDictionary(entry),
                    selected = if (kanji) emptyList() else SensePicks.senses(entry, state.picked[index].orEmpty()),
                    pitchPositions = Pronunciation.accents(entry).map { it.position },
                    pitchCategories = Pronunciation.categories(entry),
                    frequencyRank = Pronunciation.frequencyRank(entry),
                    gameName = line.gameName, picturePath = line.framePath, lineStartMs = line.appearedAtMs.takeUnless { line.fromApp },
                    fromApp = line.fromApp, kanji = kanji,
                )
                val result = if (update) cards.update(lineId, content) else cards.add(lineId, content)
                val key = lineId to headword
                when (result) {
                    is CardResult.Added, CardResult.Duplicate, CardResult.Updated -> done[key] = CardButton.IN_ANKI
                    is CardResult.Waiting -> done[key] = CardButton.WAITING
                    is CardResult.Failed -> Unit
                }
                // Heard whichever word is shown by now: the card was made, or was not.
                when (result) {
                    is CardResult.Added, is CardResult.Waiting, CardResult.Updated -> heard(Heard.CARD_MADE)
                    is CardResult.Failed -> heard(Heard.CARD_FAILED)
                    CardResult.Duplicate -> Unit
                }
                // The reply may arrive after another word was chosen, or with the other kind of entry up (the word's,
                // or one of its kanji's, which share a spelling): those buttons are left alone.
                val now = _state.value
                if (now.selectedLine?.lineId != lineId || (now.kanjiFrom != null) != kanji) return@launch
                when (result) {
                    is CardResult.Added -> setButtons(entry.expression, CardButton.IN_ANKI, message = "Card added")
                    CardResult.Updated -> setButtons(entry.expression, CardButton.IN_ANKI, message = "Card updated")
                    CardResult.Duplicate -> setButtons(entry.expression, CardButton.IN_ANKI)
                    is CardResult.Waiting -> setButtons(entry.expression, CardButton.WAITING, message = result.reason + " The card is kept here until it is.")
                    is CardResult.Failed -> setButtons(entry.expression, unmade, message = result.reason)
                }
            } finally {
                making -= asked
                saved?.let { making -= it }
            }
        }
    }

    /** Drops the selection; the lines stay. */
    fun clear() {
        val before = _state.value
        val onScreenCount = onScreen(before).size
        val current = when {
            (!landed || resting?.isActive == true) && pending != null -> pending?.takeIf { it.index < onScreenCount }
            before.selected && before.line < onScreenCount -> before.selectedLine?.let { Spot(it, before.line, before.spanStart) }
            else -> null
        }
        if (current != null) remembered = current
        selecting?.cancel()
        resting?.cancel()
        // A lookup let go is never asked again for new text.
        pending = null
        trail.clear()
        _state.update {
            // The earlier line looked into goes with its word: the lines are the screen's again.
            it.copy(
                lines = onScreen(it), line = -1, spanStart = 0, spanEnd = 0, markEnd = 0,
                entries = emptyList(), entryIndex = 0, message = null, buttons = emptyList(), kanjiFrom = null, linked = null, linkFrom = null,
            )
        }
        if (away != null) {
            away = null
            if (cursor != null) cursor = cursorOver(_state.value.lines)
        }
    }

    private fun cursorOver(lines: List<LookupLine>) = TextCursor(
        lines.map { it.geometry ?: TextLine(it.text, io.github.beesan.lfg.core.Box(0, 0, 0, 0), emptyList()) },
        selection().japaneseOnly,
    )

    /** Where lookup opens: where it was last closed on these lines, or else the first character of the dialogue. */
    private fun resumePos(lines: List<LookupLine>, built: TextCursor): CursorPos? {
        val saved = remembered
        if (saved != null) {
            saved.resumeIn(lines, selection().japaneseOnly)?.let { return it }
            remembered = null
        }
        return built.first()
    }

    /**
     * The shortcut was pressed. The cursor starts where it was last closed on
     * these lines, or on the first character of the dialogue, with the word
     * there already looked up.
     */
    fun enterControllerMode() {
        _state.update { it.copy(controllerMode = true) }
        val built = cursorOver(_state.value.lines)
        cursor = built
        // A word already chosen by touch stays chosen.
        if (!_state.value.selected) resumePos(_state.value.lines, built)?.let { lookUp(it.line, it.index) }
    }

    /**
     * The pad on one of the app's own pages: a cursor over the lines, as in
     * controller mode, without the game's controller mode. A word already
     * chosen stays; otherwise where it was last closed, or the first character.
     */
    fun startCursor() {
        if (cursor != null) return
        val built = cursorOver(_state.value.lines)
        cursor = built
        if (!_state.value.selected) resumePos(_state.value.lines, built)?.let { lookUp(it.line, it.index) }
    }

    fun exitControllerMode() {
        cursor = null
        _state.update { it.copy(controllerMode = false) }
        clear()
    }

    /**
     * A step of the cursor, by Rubi for Vita's rules ([TextCursor]). The
     * D-pad's is looked up at once. The [stick]'s goes a character at a time
     * and is looked up once the cursor has rested [STICK_REST_MS], so a held
     * stick crosses a line without a lookup at each character.
     */
    fun move(move: Move, stick: Boolean = false) {
        val built = cursor ?: return
        var state = _state.value
        if (!state.selected) {
            resumePos(state.lines, built)?.let {
                heard(Heard.STEP)
                lookUp(it.line, it.index)
            }
            return
        }
        // Up and Down through the game's earlier lines, which are not on screen: Up past the top of the screen
        // steps into the newest of them, Up again further back, and Down comes forward and back to the screen.
        if (move == Move.UP || move == Move.DOWN) {
            val inEarlier = away != null && state.line == state.lines.lastIndex
            if (inEarlier) {
                val next = earlier(away, move == Move.UP)
                if (next != null) stepInto(next)
                else if (move == Move.DOWN) backToScreen()
                return
            }
            // On screen, an earlier line left beside it is let go, so Up and Down go only through what is on screen.
            if (away != null) dropAway()
            val onScreen = cursorOver(_state.value.lines)
            val at = CursorPos(state.line, state.spanStart)
            if (move == Move.UP && onScreen.up(at) == at) {
                earlier(null, true)?.let(::stepInto)
                return
            }
        }
        val cursor = cursor ?: return
        state = _state.value
        val from = CursorPos(state.line, state.spanStart)
        // Right goes past the word shown: in Whole word selection, once that word's lookup is in.
        val matchedEnd = if (selection().wholeWord && (state.entries.isNotEmpty() || selection().wordStart)) state.spanEnd else 0
        // A language looked up from the word's start takes any letter of a word back to its first: a step
        // inside the word would come back where it began, so right goes on past the word, by stick too.
        val wordEnd = if (selection().wordStart) state.lines.getOrNull(state.line)?.text?.let { Selectable.wordEnd(it, state.spanStart) } ?: 0 else 0
        // In a row written right to left the arrows go the way they point on screen, as in Android's own text fields:
        // there Left goes on through the text and Right back.
        val here = state.lines[state.line]
        val way = if (here.geometry?.vertical != true && rightToLeft(here.text)) {
            when (move) {
                Move.LEFT -> Move.RIGHT
                Move.RIGHT -> Move.LEFT
                else -> move
            }
        } else {
            move
        }
        val to = when (way) {
            // The stick past the word too, but it never goes round the ends: only the D-pad does.
            Move.RIGHT -> if (wordEnd > state.spanStart) {
                if (stick) cursor.stickRight(from, maxOf(matchedEnd, wordEnd)) else cursor.right(from, maxOf(matchedEnd, wordEnd))
            } else if (stick) cursor.stickRight(from) else cursor.right(from, matchedEnd)
            Move.LEFT -> if (stick) cursor.stickLeft(from) else cursor.left(from)
            Move.UP -> cursor.up(from)
            Move.DOWN -> cursor.down(from)
        }
        if (to == from) return
        heard(Heard.STEP)
        resting?.cancel()
        if (!stick) {
            lookUp(to.line, to.index)
            return
        }
        // Show the cursor at once; look the word up when the stick has rested.
        val text = state.lines[to.line].text
        val character = to.index + Character.charCount(text.codePointAt(to.index))
        selecting?.cancel()
        trail.clear()
        _state.update {
            it.copy(
                line = to.line, spanStart = to.index, spanEnd = character, markEnd = character,
                entries = emptyList(), entryIndex = 0, message = null, buttons = emptyList(), kanjiFrom = null, linked = null, linkFrom = null,
            )
        }
        rest(to.line, to.index)
    }

    /** The cursor goes into [line], an earlier line not on screen, on its first word. */
    private fun stepInto(line: LookupLine) {
        val first = line.text.indices.firstOrNull { Selectable.at(line.text, it, selection().japaneseOnly) } ?: return
        heard(Heard.STEP)
        lookIn(line, first)
        cursor?.forget()
    }

    /** From an earlier line, back to the text on screen: its top row, from the start. */
    private fun backToScreen() {
        dropAway()
        val pos = cursorOver(_state.value.lines).top() ?: return
        heard(Heard.STEP)
        lookUp(pos.line, pos.index)
    }

    /** The earlier line beside the screen's is let go; the word picked on screen stays where it is. */
    private fun dropAway() {
        if (away == null) return
        val shown = onScreen(_state.value)
        away = null
        _state.update { it.copy(lines = shown, line = if (it.line >= shown.size) -1 else it.line) }
        if (cursor != null) cursor = cursorOver(shown)
    }

    /**
     * The stick has stopped on [at] of line [line]: its word is looked up once it has rested there
     * [STICK_REST_MS]. Until then it is a lookup on its way, which new text is followed for.
     */
    private fun rest(line: Int, at: Int) {
        pending = _state.value.lines.getOrNull(line)?.let { Spot(it, line, at) }
        resting = scope.launch {
            delay(STICK_REST_MS)
            lookUp(line, at)
        }
    }

    companion object {
        /** Before a kanji card's headword in what is remembered of cards made: kept apart from the word's. */
        private const val KANJI = "kanji:"

        const val STICK_REST_MS = 200L
    }
}
