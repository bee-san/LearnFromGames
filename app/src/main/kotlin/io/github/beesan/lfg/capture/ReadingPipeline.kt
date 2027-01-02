// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.graphics.Bitmap
import android.util.Log
import io.github.beesan.lfg.core.Blocks
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.DialogueBox
import io.github.beesan.lfg.core.Held
import io.github.beesan.lfg.core.InterfaceText
import io.github.beesan.lfg.core.KeptLine
import io.github.beesan.lfg.core.LineSorter
import io.github.beesan.lfg.core.LookPace
import io.github.beesan.lfg.core.Part
import io.github.beesan.lfg.core.Perf
import io.github.beesan.lfg.core.SettleDetector
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.core.TreeText
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.data.LineStore
import io.github.beesan.lfg.ocr.KanaRepair
import io.github.beesan.lfg.ocr.TextClean
import io.github.beesan.lfg.ocr.Bands
import io.github.beesan.lfg.ocr.Frame
import io.github.beesan.lfg.ocr.Vote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** What was read from one frame: the lines on screen, their rows in the store, and the frame itself. */
data class Reading(
    val game: Game,
    val displayId: Int,
    val lines: List<TextLine>,
    /** The row of each line, in the same order. */
    val saved: List<GameLine>,
    val framePath: String?,
    val atMs: Long,
    /** When each line began to appear on screen, which is before it settled and was read. */
    val appearedAtMs: List<Long> = emptyList(),
    /** What was read in the game's choice box: for the route guide only, never kept as lines. */
    val choices: List<TextLine> = emptyList(),
) {
    /** Whether [other] has the same story text, give or take how it was read: a menu's text does not count. */
    fun sameStory(other: Reading?): Boolean = other != null && game.id == other.game.id && sameLetters(story(), other.story())

    private fun story() = lines.filterIndexed { i, _ -> saved.getOrNull(i)?.interfaceText != true }.joinToString("\n") { it.text }
}

/**
 * Frame in, lines out. Every picture goes through the cheap probe; only a
 * frame whose text has changed and then held still is read properly. The text
 * is therefore ready before a word is asked for.
 *
 * A line is kept once: what was read is sorted ([LineSorter]) into lines
 * still on screen, lines read before and shown again, more of a line already
 * kept, a menu's text, and what is new; only the new is saved.
 *
 * A game with a dialogue box ([DialogueBox]) is probed and read inside it
 * only; the picture kept for a line is still the whole screen.
 */
class ReadingPipeline(
    private val store: LineStore,
    private val framesDir: File,
    private val reader: () -> TextReader? = { Readers.reader },
    private val probe: () -> ChangeProbe = { Readers.probe },
    private val detector: SettleDetector = SettleDetector(),
    /** Whether menu labels, a HUD's words and name plates are told apart from lines ([InterfaceText]). */
    private val apart: () -> Boolean = { false },
    /** Where each new line's whole screen is also kept, for good, to train a better reader; null when not asked to. */
    private val dialogueDir: () -> File? = { null },
    /** How many characters of a text its longest dictionary word covers, 0 for none; for [KanaRepair]. */
    private val matchLength: suspend (String) -> Int = { 0 },
    /** The language being read is Japanese: its text is cleaned and its kana repaired as Japanese ([TextClean], [KanaRepair]). */
    private val japanese: () -> Boolean = { true },
    /** The language being read spaces its words: rows of a wrapped sentence are joined with a space ([Blocks.group]). */
    private val spaced: () -> Boolean = { false },
    /** Rows the probe reads differently are read again, and what two of the three readings say is kept ([Vote]). */
    private val vote: () -> Boolean = { false },
    /** On a whole screen, rows where the probe saw no text are taken for scenery and left out ([Vote.seen]); what is in a box the player drew never is. */
    private val seenOnly: () -> Boolean = { false },
) {
    private val _latest = MutableStateFlow<Reading?>(null)
    val latest: StateFlow<Reading?> = _latest

    /**
     * What was read of the text last settled ([SettleDetector.settledLast]), shown or not; null when that is not known.
     * That text is not read a second time, so these are its lines when it comes back after a screen with no text.
     */
    private var lastRead: Reading? = null

    private var lastGame = ""

    /** The boxes the last picture was read in, or none for the whole of it. */
    private var lastAreas: List<Box> = emptyList()

    /** The game's choice box, as last given to [onFrame]. */
    private var choiceAreas: List<Box> = emptyList()

    /** Reused between frames, as [buffer] is: the part of the picture a dialogue box has read. */
    private var cutBuffer: IntArray? = null

    private val interfaceText = InterfaceText()

    /** What is remembered of one game between readings, so that a line is kept once. */
    private class Kept {
        val sorter = LineSorter()

        /** The game's last lines, newest first; null until read from the store, and again when the game comes back to the front. */
        var recent: ArrayDeque<GameLine>? = null

        /** The rows on screen lately, which the sorter may name, and when each began to appear. */
        val rows = HashMap<String, GameLine>()
        val appeared = HashMap<String, Long>()

        /** The interface text kept in this run, by its text: a menu opened again adds no rows. */
        val menus = HashMap<String, GameLine>()

        /** The size of the type of the last few long lines kept: the story's, which scenery is small beside. */
        val types = ArrayDeque<Int>()

        /** The story's type size, once a few of its lines have been seen; 0 before. */
        fun storyType(): Int = if (types.size < STORY_LINES) 0 else types.sorted()[types.size / 2]

        /** Where the last few long lines kept were: the story's text box, which a sign in the picture is out of. */
        val places = ArrayDeque<Box>()

        /** The part of the screen the story is told in, once a few of its lines have been seen; null before. */
        fun storyArea(): Box? = if (places.size < STORY_LINES) null else places.reduce { a, b -> a.union(b) }
    }

    /** By game: going to another app and back does not make the line on screen a new one. */
    private val kept = HashMap<String, Kept>()

    /** The texts found to be interface text in [knownFor]'s game, loaded the first time it is read. */
    private val interfaceKnown = HashSet<String>()
    private var knownFor = ""

    /** Reused between frames: eight megabytes three times a second is too much to hand the collector. */
    private var buffer: IntArray? = null
    private var bufferAtMs = 0L

    /** The picture before [buffer]'s, and when it was taken: read when the text on it went before it was read. */
    private var previous: IntArray? = null
    private var previousAtMs = 0L

    /** The last picture's fingerprint, to tell a screen that has not changed at all. */
    private var lastHash = 0L

    /** What the probe made of the last picture; null when the next one must be probed whatever it shows. */
    private var lastSignature: String? = null

    /**
     * What the probe made of the last picture probed and of the one before it, in the pixels of the part looked
     * at: the reader is given only the rows around what it found ([Bands]). Null for the whole of it.
     */
    private var lastLook: Look? = null
    private var previousLook: Look? = null

    /** Reused between readings, as [buffer] is: the bands of a picture, stacked. */
    private var bandBuffer: IntArray? = null

    /** Pictures are written behind the reading: the text is tappable before its picture is on disk. */
    private val pictures = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Where each line's own picture goes, beside the frames. */
    private val cropsDir = File(framesDir.parentFile, "crops")

    /**
     * Whether [bitmap] is the last picture again, by a fingerprint of every fourth row of it, read
     * where Android keeps the pixels (about 1 ms against 15 for copying the rows out). Text is
     * taller than four rows, so no change to it can hide between them.
     */
    private fun unchanged(hash: Long): Boolean {
        val same = hash != 0L && hash == lastHash
        lastHash = hash
        return same
    }

    /**
     * Whether [line] runs through [box]: shares its rows, or its columns for vertical text. A line
     * the blanked box cut in two reads as pieces either side of it, which touch the box only so.
     */
    private fun across(line: TextLine, box: Box): Boolean =
        if (line.vertical) box.left < line.box.right && line.box.left < box.right else box.top < line.box.bottom && line.box.top < box.bottom

    /**
     * The part of a picture looked at for [areas]: [box], round them all, in the picture's pixels;
     * and with several, each one's place in it ([keep]), outside which it is painted black, so that
     * the game between them is neither read nor taken for a change.
     */
    class Cut(val box: Box, private val keep: List<Box>?) {
        fun of(whole: Frame, into: IntArray?): Frame =
            whole.cut(box.left, box.top, box.width, box.height, into).also { part -> keep?.let(part::keepOnly) }
    }

    private fun cutFor(areas: List<Box>, offsetX: Int, offsetY: Int, width: Int, height: Int): Cut? {
        val (box, each) = DialogueBox.reading(areas.map { it.moved(-offsetX, -offsetY) }, width, height) ?: return null
        return Cut(box, each.takeIf { it.size > 1 }?.map { it.moved(-box.left, -box.top) })
    }

    /** Paints [box] (frame pixels) black. */
    private fun blank(frame: Frame, box: Box) {
        val left = box.left.coerceIn(0, frame.width)
        val right = box.right.coerceIn(left, frame.width)
        for (y in box.top.coerceAtLeast(0) until box.bottom.coerceAtMost(frame.height)) {
            java.util.Arrays.fill(frame.argb, y * frame.width + left, y * frame.width + right, 0xFF000000.toInt())
        }
    }

    /** A Bitmap of [pixels], or null when there is no memory for one. */
    private fun bitmapOf(pixels: IntArray, width: Int, height: Int): Bitmap? = try {
        Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    } catch (_: Throwable) {
        null
    }

    /** How the next new text is read: at once; at once, if there is enough of it to know the line by later; or as ever. */
    private enum class Next { AT_ONCE, HALF_TYPED, AS_EVER }

    /** Set by [readNext]; handed to the detector once the first frame's resets are past. */
    @Volatile private var next: Next? = null

    /** The next text seen is read at once, without waiting for a second picture of it: text asked for that is already showing. */
    fun readNext() {
        next = Next.AT_ONCE
    }

    /**
     * The same for a press of the shortcut, over text that may be still being typed. What is read of it is kept, and
     * grows to the whole line later ([Part.Grown]), so it has to be long enough for that ([SettleDetector.settleNext]).
     */
    fun readNextHalfTyped() {
        next = Next.HALF_TYPED
    }

    /** Neither is wanted any more: new text is waited on to hold still. */
    fun readAsEver() {
        next = Next.AS_EVER
    }

    /**
     * Whether the last look saw other text than was last read, and it has not been read yet. By its letters, so that a
     * blinking cursor or the grain of the picture does not count. Asked between looks.
     */
    val unread: Boolean
        get() = watchLast?.let { watchChanged(it) && !alike(it, watchFirst.orEmpty()) } == true ||
            (detector.pending && !alike(detector.showingNow, detector.settledLast))

    /** Whether [now] is more of the line last read, which was caught half typed: one letter more is not noise then. */
    private fun caughtMoreOf(now: String, before: String) = detector.caught && SettleDetector.grew(now, before)

    private fun alike(now: String, before: String) = sameLetters(now, before) && !caughtMoreOf(now, before)

    /** Whether new text has been seen that is still waited for to hold still. */
    val settling: Boolean get() = detector.pending

    /** The text now on screen has long enough held still to be read at this time of day, if it does; null when none is waited on. */
    val settlesAtMs: Long? get() = if (detector.pending) detector.stillSinceMs + detector.stillMs else null

    /** Whether the text last read never held still and was read for having changed too long. */
    val restless: Boolean get() = detector.restless

    /** Looks come as fast as screen capture gives pictures, so text has to hold still for longer ([LookPace.HURRIED_STILL_MS]). */
    fun hurry(on: Boolean) {
        detector.stillMs = if (on) LookPace.HURRIED_STILL_MS else SettleDetector.STILL_MS
    }

    /**
     * Whether the next look must take a picture even of a screen known not to have changed: text is
     * waited on to hold still (which a second picture of it shows), was asked for, or what was on the
     * screen was forgotten or never seen.
     */
    val wantsPicture: Boolean get() = (next != null && next != Next.AS_EVER) || forgetting || detector.pending || lastSignature == null

    /** What [watch] goes by: the picture last watched, what of ours was on it, and the text around ours as last read and at the last look. */
    private var watchHash = 0L
    private var watchOurs: List<Box> = emptyList()
    private var watchFirst: String? = null
    private var watchLast: String? = null

    /** Whether the last look was the one ours moved at, whose picture may have them in two places. */
    private var watchMoved = false

    /** Where the probe found text on the picture [watchFirst] is of, and at the last look. */
    private var watchFirstFound: List<Box>? = null
    private var watchLastFound: List<Box>? = null

    /** What the probe took for a change while ours stayed where they are, and the reader read as the same text. */
    private val watchAlike = ArrayDeque<String>()

    /** The pictures watched are copied here: [buffer] keeps the last clean one, which they are held against. */
    private var watchBuffer: IntArray? = null

    /** The picture the lines of [latest] were read from, which [buffer] may be past: newer text, or noise, was still settling on it. */
    private var readBuffer: IntArray? = null

    /**
     * A look at a picture that has our own mark and entry on it ([ours], display pixels), which cannot
     * be read as it is: whether the text around them is no longer the text of the last clean picture,
     * and has held still for two looks (the same picture again is one) or come whole. The caller then
     * takes them off the screen for a clean picture, which [onFrame] reads. Nothing here is kept or
     * settled: the pipeline's own state stays at the last clean picture.
     *
     * Both pictures are compared with ours painted out of them, so what is under the entry counts for
     * nothing either way; when ours move, the clean picture is painted afresh. A picture taken as they
     * moved has them in two places and looks changed: the next look does not agree with it, and it is
     * let go.
     *
     * Only the story's text is watched ([telling]): what the probe makes of a picture that moves (a
     * floor of water, people walking by) is a few characters, other ones at each look, and taken for
     * a change it had the entry blink away and back every few seconds.
     *
     * The probe reads the story itself a little differently too, over a picture that moves behind a
     * see-through box or with a cursor blinking at its end, and one character is a change to it. So
     * what it takes for a change is read by the reader on both pictures ([readsAlike]), and ours
     * only go from the screen when that differs as well.
     */
    suspend fun watch(
        hash: Long, picture: Picture, offsetX: Int = 0, offsetY: Int = 0, areas: List<Box> = emptyList(), ours: List<Box>,
        choices: List<Box> = emptyList(),
    ): Boolean {
        val engine = reader() ?: return false
        forgetNow()
        val moved = ours != watchOurs
        val again = !moved && hash != 0L && hash == watchHash
        if (again) {
            ReadingSpeed.recorder?.saw(watchLast.orEmpty())
            // The same picture again: the text on it has held still. After the look ours moved at, the first such
            // picture only shows that look was not taken as they moved, and the next one is waited for.
            if (watchMoved) {
                watchMoved = false
                return false
            }
            if (!watchChanged(watchLast ?: return false)) return false
        }
        val size = picture.width * picture.height
        val pixels = watchBuffer?.takeIf { it.size == size } ?: IntArray(size).also { watchBuffer = it }
        val whole = Frame(picture.width, picture.height, pixels)
        val cut = cutFor(areas, offsetX, offsetY, picture.width, picture.height)
        // Where the lines being looked up are: those of the last clean picture that are lines, not a menu's text.
        val story = _latest.value?.let { reading ->
            reading.lines.filterIndexed { i, _ -> reading.saved.getOrNull(i)?.interfaceText != true }
        }.orEmpty()
        val dx = offsetX + (cut?.box?.left ?: 0)
        val dy = offsetY + (cut?.box?.top ?: 0)
        fun withoutOurs(): Frame {
            for (box in ours) blank(whole, box.moved(-offsetX, -offsetY))
            return if (cut == null) whole else cut.of(whole, cutBuffer).also { cutBuffer = it.argb }
        }
        // Text seen since the last reading and not yet read may be new, or only the probe's noise: what the lines
        // shown were read from tells which. Without it, it has changed.
        val clean = (if (detector.pending) readBuffer.takeIf { story.isNotEmpty() } else buffer)?.takeIf { it.size == size }
        suspend fun readsAlike(): Boolean {
            if (clean == null) return false
            // The same rows at the same scale on both, so that nothing but the pictures can differ.
            val first = watchFirstFound
            val last = watchLastFound
            val found = if (first == null || last == null) null else first + last
            suspend fun text(): String {
                // Furigana is no text here either, and the entry's edge may run through it.
                val rows = cleaned(readRows(engine, withoutOurs(), found)).let { all -> all.filter { row -> all.none { Blocks.isFuriganaOf(row, it) } } }
                return telling(Look(rows.joinToString("\n") { it.text }, null, rows.map { Seen(it.text, it.box) }), story, dx, dy, choices)
            }
            return Perf.measure("watch.read") {
                // No pixels to read: taken as the same text, so ours stay where they are.
                if (!picture.pixelsInto(pixels)) return@measure true
                val now = text()
                System.arraycopy(clean, 0, pixels, 0, size)
                alike(now, text())
            }
        }
        suspend fun differs(now: String): Boolean {
            if (readsAlike()) {
                watchAlike.addLast(now)
                while (watchAlike.size > WATCH_ALIKE) watchAlike.removeFirst()
                return false
            }
            endWatch()
            return true
        }
        if (again) return differs(watchLast ?: return false)
        if (moved || watchFirst == null) {
            watchOurs = ours
            watchLast = null
            watchAlike.clear()
            watchFirstFound = null
            watchFirst = if (clean == null) "" else {
                System.arraycopy(clean, 0, pixels, 0, size)
                val look = Perf.measure("watch") { probe().look(withoutOurs()) }
                watchFirstFound = look.found
                telling(look, story, dx, dy, choices)
            }
        }
        if (!picture.pixelsInto(pixels)) return false
        val look = Perf.measure("watch") { probe().look(withoutOurs()) }
        val now = telling(look, story, dx, dy, choices)
        ReadingSpeed.recorder?.saw(now)
        watchLastFound = look.found
        watchHash = hash
        val changed = watchChanged(now)
        val last = watchLast
        val held = last?.let { SettleDetector.same(now, it) && !caughtMoreOf(now, it) } == true
        // Text that came whole and ends where a sentence does is not waited on for a second look, as in
        // [SettleDetector]: Android gives a picture every third of a second at most, and that look is one.
        // Not on the look ours moved at: a picture of them in two places has the entry's own text in it.
        val growing = !last.isNullOrEmpty() && now != last && now.startsWith(last)
        val atOnce = !moved && last != null && !growing && SettleDetector.ended(now, watchFirst ?: "")
        watchLast = now
        watchMoved = moved
        return changed && (held || atOnce) && differs(now)
    }

    /** Whether [now] is neither what the clean picture was seen as nor anything the reader has read as the same. */
    private fun watchChanged(now: String): Boolean =
        (!SettleDetector.same(now, watchFirst ?: "") || caughtMoreOf(now, watchFirst ?: "")) && watchAlike.none { SettleDetector.same(now, it) && !caughtMoreOf(now, it) }

    /** Ours are off the screen: the next watch starts from what it sees. */
    fun endWatch() {
        watchHash = 0L
        watchOurs = emptyList()
        watchFirst = null
        watchLast = null
        watchFirstFound = null
        watchLastFound = null
        watchAlike.clear()
        watchMoved = false
    }

    /** Set by [forget] on the main thread; what it clears is cleared on the reading's own, at its next look. */
    @Volatile private var forgetting = false

    /** The game whose kept lines are forgotten with it, by id: their rows have been deleted. */
    @Volatile private var forgetGame: String? = null

    /**
     * Forget what was on screen, so the next settled frame is read even if it is the same text. Called on the main
     * thread while a look may be under way on another: the state is only cleared by that thread ([forgetNow]), and a
     * look under way when it is called publishes nothing. [game]: the id of one to remember nothing of at all.
     */
    fun forget(game: String? = null) {
        if (game != null) forgetGame = game
        forgetting = true
        _latest.value = null
    }

    private fun forgetNow() {
        if (!forgetting) return
        forgetting = false
        detector.reset()
        lastRead = null
        interfaceText.reset()
        lastSignature = null
        lastLook = null
        previousLook = null
        _latest.value = null
        // The lines may have been changed meanwhile, in the app's own screens.
        kept.values.forEach { it.recent = null }
        forgetGame?.let { kept.remove(it) }
        forgetGame = null
    }

    /**
     * Takes ownership of nothing: the caller recycles [bitmap] afterwards.
     * [offsetX] and [offsetY] place the picture on its display, for a picture
     * of one window rather than of the whole screen.
     */
    suspend fun onFrame(
        bitmap: Bitmap, game: Game, displayId: Int, nowMs: Long, offsetX: Int = 0, offsetY: Int = 0,
        covered: List<Box> = emptyList(), ours: List<Box> = emptyList(),
    ): Boolean = onFrame(0L, Picture.of(bitmap), game, displayId, nowMs, offsetX, offsetY, covered, emptyList(), ours)

    /**
     * The same, for a picture not yet copied out of graphics memory: [hash] is
     * its fingerprint (Thumbnails), or 0 for none, and [picture] gives its pixels
     * only when they are needed, and a Bitmap of it only when its lines are kept.
     * A screen found as it was is never copied.
     *
     * [areas] are the game's dialogue box and any box read beside it, in the display's pixels, or
     * none for a game read on its whole screen: only text in them is looked for and read.
     *
     * [ours] is where this app draws on the picture (a notice), in display pixels: it is blanked out
     * before anything looks at the pixels, so it is neither read nor taken for a change, and no line
     * running through it is kept.
     *
     * [choices] is the game's choice box, in display pixels, if it has one: read beside [areas], and
     * what is in it is published as [Reading.choices], not kept as lines.
     */
    suspend fun onFrame(
        hash: Long, picture: Picture, game: Game, displayId: Int, nowMs: Long, offsetX: Int = 0, offsetY: Int = 0,
        covered: List<Box> = emptyList(), areas: List<Box> = emptyList(), ours: List<Box> = emptyList(), choices: List<Box> = emptyList(),
        afterRest: Boolean = false,
    ): Boolean {
        val engine = reader() ?: return false
        forgetNow()
        if (game.id != lastGame) {
            // A different app in front: whatever settled before is not on this screen.
            detector.reset()
            lastRead = null
            interfaceText.reset()
            lastSignature = null
            lastLook = null
            previousLook = null
            lastGame = game.id
            kept[game.id]?.recent = null
        } else if (areas != lastAreas || choices != choiceAreas) {
            // The box was drawn, moved or taken away: what the probe made of the old part says nothing of this one.
            detector.reset()
            lastRead = null
            lastSignature = null
            lastLook = null
            previousLook = null
        }
        lastAreas = areas
        choiceAreas = choices
        when (next.also { next = null }) {
            Next.AT_ONCE -> detector.settleNext()
            Next.HALF_TYPED -> detector.settleNext(LineSorter.LONG)
            Next.AS_EVER -> detector.settleAsEver()
            null -> Unit
        }
        val fingerprint = if (hash != 0L) hash else picture.bitmap()?.let { Perf.measure("same?") { Pixels.rowsHash(it, 4) } } ?: return false
        val still = unchanged(fingerprint)
        val known = lastSignature
        if (still && known != null) ReadingSpeed.recorder?.saw(known)
        // The same picture has the same text: only the clock has moved. Nothing is copied or probed
        // unless that text has now been still long enough to read.
        if (still && known != null && !detector.offer(known, nowMs)) return true
        val width = picture.width
        val height = picture.height
        val size = width * height
        val fresh = !(still && known != null)
        // A fresh picture goes where the one before last was, and the last becomes the previous one.
        val pixels = (if (fresh) previous else buffer)?.takeIf { it.size == size } ?: IntArray(size)
        if (!Perf.measure("pixels") { picture.pixelsInto(pixels) }) {
            // Not read after all: the next picture is looked at afresh, and text that had just held still
            // on this one settles again, so that it is read.
            lastHash = 0L
            if (still && known != null) detector.reset()
            return still
        }
        if (fresh) {
            previous = buffer
            previousAtMs = bufferAtMs
            bufferAtMs = nowMs
        }
        buffer = pixels
        val whole = Frame(width, height, pixels)
        // What is probed and read: the whole picture, or the part the game's dialogue box is in, and its choice box.
        val cut = cutFor(if (areas.isEmpty()) areas else areas + choices, offsetX, offsetY, width, height)
        val frame by lazy(LazyThreadSafetyMode.NONE) {
            if (cut == null) whole else Perf.measure("cut") {
                cut.of(whole, cutBuffer).also { cutBuffer = it.argb }
            }
        }
        for (box in ours) blank(whole, box.moved(-offsetX, -offsetY))
        if (fresh) {
            Perf.measure("ring") { FrameRing.offer(whole, nowMs) }
            val look = Perf.measure("probe") { probe().look(frame) }
            val signature = look.signature
            ReadingSpeed.recorder?.saw(signature)
            lastSignature = signature
            previousLook = lastLook
            lastLook = look
            detector.dotEnds = !japanese()
            if (signature.isEmpty()) {
                // The text has gone (a scene change, a menu): nothing is on screen to tap.
                detector.offer(signature, nowMs)
                readMissed(engine, game, displayId, width, height, offsetX, offsetY, covered, cut, areas, ours)
                interfaceText.onReading(emptyList())
                if (!forgetting && (_latest.value?.lines?.isNotEmpty() == true || _latest.value?.choices?.isNotEmpty() == true)) {
                    _latest.value = Reading(game, displayId, emptyList(), emptyList(), null, nowMs)
                }
                // A game going on with no text in it, as at the look before, is as good as a still screen
                // and is looked at as seldom: an emulator needs the processor more. A line appearing ends that.
                return known != null && known.isEmpty()
            }
            val settled = detector.offer(signature, nowMs, afterRest)
            readMissed(engine, game, displayId, width, height, offsetX, offsetY, covered, cut, areas, ours)
            if (!settled) {
                // The text last read is on the screen again, after a fade or with the game's text box shown again.
                if (!detector.pending && !forgetting) lastRead?.let { _latest.value = it }
                return false
            }
        }
        ReadingSpeed.recorder?.settled()
        // How long the settled text waited to be read: since it last changed, or since it began for text that never held still.
        if (detector.restless) Perf.add("settle.restless", (nowMs - detector.changeStartedMs) * 1_000_000)
        else Perf.add("settle.still", (nowMs - detector.stillSinceMs) * 1_000_000)
        val appearedNow = detector.changeStartedMs.takeIf { it in 1..nowMs } ?: nowMs
        // Only now is a Bitmap made, to save the picture the lines came from, and beside the reading, which need not
        // wait for it. Without one, the pixels read stand in for it, with ours painted out of them. The scope ends
        // when the copy has: the picture is never closed under it.
        var made: Bitmap? = null
        val done = try {
            coroutineScope {
                val copy = async(Dispatchers.Default) { picture.bitmap() ?: bitmapOf(pixels, width, height).also { made = it } }
                keep(
                    engine, frame, lastLook, copy::await, game, displayId, nowMs, appearedNow, offsetX, offsetY,
                    covered, cut, areas, ours, detector.confirming, publish = true,
                )
            }
        } finally {
            made?.recycle()
        }
        if (!done) return still
        val read = readBuffer?.takeIf { it.size == size } ?: IntArray(size).also { readBuffer = it }
        System.arraycopy(pixels, 0, read, 0, size)
        return still
    }

    /** The rows of [frame] as the reader gives them, only those around what the probe [found] ([Bands]); all of them for null. */
    private suspend fun readRows(engine: TextReader, frame: Frame, found: List<Box>?): List<TextLine> {
        val bands = found?.let { Bands.around(it, frame.width, frame.height) }
        val textHeight = found?.let(Bands::textHeight) ?: 0
        return if (bands == null) engine.read(frame, textHeight)
        else bands.unstack(engine.read(bands.stack(frame, bandBuffer).also { bandBuffer = it.argb }, textHeight))
    }

    /**
     * The rows of [frame], cleaned. Where the probe read a row otherwise, it is read again and what two of the
     * three say is kept ([Vote]); with [scenery] off, a row is left out where it saw no text.
     */
    private suspend fun rowsOf(engine: TextReader, frame: Frame, look: Look?, scenery: Boolean): List<TextLine> {
        val rows = cleaned(Perf.measure("read") { readRows(engine, frame, look?.found) })
        val second = look?.second ?: return rows
        val doubts = if (vote()) Vote.doubts(rows, cleaned(second)) else emptyList()
        val settled = if (doubts.isEmpty()) rows else {
            val again = Perf.measure("read.again") { Vote.again(frame, doubts, bandBuffer) { bandBuffer = it.argb; engine.read(it) } }
            Vote.settled(rows, doubts, cleaned(again))
        }
        return if (scenery) settled else Vote.seen(settled, second.map { it.box })
    }

    /** [rows] with the reader's forms made the game's own, and what is not the game's text dropped ([TextClean]). */
    private fun cleaned(rows: List<TextLine>): List<TextLine> =
        japanese().let { ja -> rows.mapNotNull { TextClean.line(it, ja) } }.filter { it.text.isNotBlank() }

    /**
     * The picture before this one, read for its text: text that ended a sentence went from the
     * screen before it held still long enough to be read ([SettleDetector.missed]). Its lines are
     * kept, but are not what is on screen to tap.
     */
    private suspend fun readMissed(
        engine: TextReader, game: Game, displayId: Int, width: Int, height: Int, offsetX: Int, offsetY: Int,
        covered: List<Box>, cut: Cut?, areas: List<Box>, ours: List<Box>,
    ) {
        if (!detector.missed) return
        lastRead = null
        val pixels = previous?.takeIf { it.size == width * height } ?: return
        val whole = Frame(width, height, pixels)
        val frame = if (cut == null) whole else cut.of(whole, null)
        val picture = bitmapOf(pixels, width, height) ?: return
        try {
            keep(
                engine, frame, previousLook, { picture }, game, displayId, previousAtMs, previousAtMs, offsetX, offsetY, covered, cut, areas, ours,
                recheck = false, publish = false,
            )
        } finally {
            picture.recycle()
        }
    }

    /**
     * Reads [frame], the part of [picture] looked at, and keeps what is new. [publish]: these are the
     * lines on screen now, to tap. [look] is what the probe made of [frame], or null: only the rows around
     * what it found are read ([Bands]). [picture] is asked for once there are lines to keep, and may still be
     * being copied then; false when there turns out to be none, and nothing was kept.
     */
    private suspend fun keep(
        engine: TextReader, frame: Frame, look: Look?, picture: suspend () -> Bitmap?, game: Game, displayId: Int, nowMs: Long, appearedNow: Long,
        offsetX: Int, offsetY: Int, covered: List<Box>, cut: Cut?, areas: List<Box>, ours: List<Box>, recheck: Boolean, publish: Boolean,
    ): Boolean {
        lastRead = null
        if (publish) ReadingSpeed.recorder?.readFrom()
        val read = rowsOf(engine, frame, look, scenery = !seenOnly() || areas.isNotEmpty() || choiceAreas.isNotEmpty())
        if (publish) ReadingSpeed.recorder?.readTo()
        val allRows = read
            // A kana read as its lookalike put right by the dictionary (KanaRepair).
            .let { rows -> if (japanese()) Perf.measure("repair") { rows.map { KanaRepair.line(it, matchLength) } } else rows }
            .map { it.moved(offsetX + (cut?.box?.left ?: 0), offsetY + (cut?.box?.top ?: 0)) }
            // Text under another window (a system dialog on a whole-screen picture) is not the game's.
            .filter { line -> covered.none { it.intersects(line.box) } && ours.none { across(line, it) } }
        // Box 1 (and any always-read boxes) keep everything read inside them even when the choice box overlaps;
        // rows in the choice box are passed to the route guide as well, without interfering with Box 1.
        val (rows, choices) = splitChoiceRows(allRows, if (cut != null) areas else emptyList(), choiceAreas)
        // A reader returns rows; the game shows sentences. From here on a piece is a whole piece of text.
        val pieces = Perf.measure("group") { Blocks.group(rows, spaced()) }
        if (pieces.isEmpty()) {
            interfaceText.onReading(emptyList())
            // Nothing of the game's text is on screen now: the lines before are not there to tap.
            if (publish && !forgetting && (_latest.value?.lines?.isNotEmpty() == true || _latest.value?.choices != choices)) {
                _latest.value = Reading(game, displayId, emptyList(), emptyList(), null, nowMs, choices = choices)
            }
            return true
        }
        val bitmap = picture() ?: return false
        val telling = apart()
        if (!telling) {
            interfaceKnown.clear()
            knownFor = ""
            // Turned off, every row is a line again: none is a menu's to use again.
            kept.values.forEach { it.menus.clear() }
        } else if (knownFor != game.id) {
            interfaceKnown.clear()
            interfaceKnown += store.interfaceTexts(game)
            knownFor = game.id
        }
        val memory = kept.getOrPut(game.id) { Kept() }
        val recent = memory.recent ?: ArrayDeque(store.recentLines(game, LineSorter.RECENT)).also { memory.recent = it }
        val byId = HashMap(memory.rows)
        recent.forEach { byId[it.id] = it }
        // Each piece is a line still on screen, one read before, more of one, a menu's text, or new: only the new is saved.
        memory.sorter.dotEnds = !japanese()
        val sorted = Perf.measure("sort") {
            memory.sorter.sort(
                pieces.map { it.text }, recent.map { KeptLine(it.id, it.lineText, it.createdAt) }, interfaceKnown, telling, pieces.map { it.box },
                recheck,
                // What is in a box the player drew beside box 1 is a line, and no part of a menu's crowd.
                drawn = pieces.indices.filterTo(HashSet()) { i -> areas.drop(1).any { it.intersects(pieces[i].box) } },
            ) { text ->
                store.lineOf(game, text)?.let { byId[it.id] = it; KeptLine(it.id, it.lineText, it.createdAt) }
            }
        }
        // What stays on screen while the text around it changes is told by the text it is kept as: a sign in
        // the picture read a little differently at each look is still the one piece staying.
        val found = interfaceText.onReading(
            pieces.zip(sorted.parts).map { (piece, parts) -> (parts.singleOrNull() as? Part.Same)?.let { byId[it.id]?.lineText } ?: piece.text },
        )
        // A screen with new text in a game, never an ordinary app's, is kept for the reader's training when asked.
        val dialogue = dialogueDir()?.takeIf { !game.app && !ReadingSpeed.tests(game) && sorted.parts.any { parts -> parts.any { it !is Part.Same } } }
            ?.let { dir -> Dialogue(dir, DialogueSamples.labels(game.title, engine.name, pieces, offsetX, offsetY, nowMs)) }
        // The frame is taken before any mark is drawn on the game, so it is the card's picture as is.
        val framePath = Perf.measure("save.picture") { saveFrame(bitmap, dialogue) }
        if (framePath != null && ReadingSpeed.tests(game)) ReadingSpeed.recorder?.picture(framePath)
        val fresh = ArrayList<Pair<GameLine, Box>>()
        // Interface text found on this reading: a label that stayed, or one come back again.
        val newly = if (telling) found.filterTo(LinkedHashSet()) { it !in interfaceKnown } else LinkedHashSet()
        val lines = ArrayList<TextLine>()
        val saved = ArrayList<GameLine>()
        val appeared = ArrayList<Long>()
        val held = ArrayList<List<Held>>()
        // A box the player drew beside box 1 is read for its text: what is read in it is always a line.
        val drawn = areas.drop(1)
        val inDrawn = HashSet<String>()
        for ((piece, parts) in pieces.zip(sorted.parts)) {
            held += parts.map { part ->
                // A page that has grown by a sentence is several lines, each with its own row.
                val line = if (part.from == 0 && part.to == piece.text.length) piece else piece.slice(part.from, part.to)
                val alone = parts.size == 1
                val mine = drawn.any { it.intersects(line.box) }
                if (mine) inDrawn += line.text
                var began = appearedNow
                val row = when (part) {
                    is Part.Same -> (byId[part.id] ?: store.line(part.id))?.also { began = memory.appeared[it.id] ?: it.createdAt }
                    is Part.Grown -> (byId[part.id] ?: store.line(part.id))?.let { old ->
                        began = memory.appeared[old.id] ?: appearedNow
                        store.grow(old, part.head + line.text, line.box, framePath, nowMs).also { grown ->
                            fresh += grown to line.box
                            recent.indexOfFirst { it.id == grown.id }.takeIf { it >= 0 }?.let { recent[it] = grown }
                        }
                    }
                    is Part.New -> null
                }?.takeUnless { mine && it.interfaceText } ?: run {
                    val isInterface = telling && !mine && (
                        (part as? Part.New)?.interfaceText == true || InterfaceText.lone(line.text) || (alone && line.text in found) ||
                            // Words in the picture: short, and set far smaller than the story is.
                            (alone && !long(line) && InterfaceText.small(line.typeSize, memory.storyType()))
                                .also { if (it) Log.i(TAG, "scenery: type of ${line.typeSize} px beside the story's ${memory.storyType()}") } ||
                            // Words in the picture: short, and away from where the story is told, as a sign or a shop's name is.
                            (alone && !long(line) && memory.storyArea()?.intersects(line.box) == false)
                                .also { if (it) Log.i(TAG, "scenery: ${line.box} is out of the story's ${memory.storyArea()}") } ||
                            (alone && InterfaceText.short(line.text) && InterfaceText.comesBack(line.text, store.savedTimes(game, line.text), nowMs))
                                .also { if (it) newly += line.text }
                        )
                    (if (isInterface) memory.menus[line.text] else null) ?: store.saveLine(
                        game = game, text = line.text, engine = engine.name,
                        source = if (ReadingSpeed.tests(game)) LineStore.SOURCE_PRACTICE else LineStore.SOURCE_OCR,
                        screenshotPath = framePath, displayId = displayId, box = line.box, nowMs = nowMs, interfaceText = isInterface,
                    ).also {
                        fresh += it to line.box
                        if (isInterface) {
                            memory.menus[line.text] = it
                            interfaceKnown += line.text
                        } else {
                            recent.addFirst(it)
                            while (recent.size > LineSorter.RECENT) recent.removeLast()
                            if (long(line) && line.typeSize > 0) {
                                memory.types.addLast(line.typeSize)
                                while (memory.types.size > TYPE_LINES) memory.types.removeFirst()
                            }
                            if (long(line)) {
                                memory.places.addLast(line.box)
                                while (memory.places.size > TYPE_LINES) memory.places.removeFirst()
                            }
                        }
                    }
                }
                lines += line
                saved += row
                appeared += began
                Held(part.from, part.to, row.id, row.lineText, row.interfaceText)
            }
        }
        newly.removeAll(inDrawn)
        // Found once, it is interface text in this game before and after: the lines saved of it already go too.
        for (text in newly) {
            store.markInterface(game, text, nowMs)
            interfaceKnown += text
            recent.removeAll { it.lineText == text }
        }
        // And on screen, as the store has them now: not the story's lines (one a card was made from stays a line).
        if (newly.isNotEmpty()) for (i in saved.indices) {
            val row = saved[i]
            if (row.lineText in newly && !row.interfaceText && row.noteIds.isEmpty()) saved[i] = row.copy(interfaceText = true)
        }
        // What was marked just now is interface text to the sorter too.
        val shown = if (newly.isEmpty()) held else held.map { parts -> parts.map { if (it.text in newly) it.copy(interfaceText = true) else it } }
        memory.sorter.shown(pieces.map { it.text }, shown, sorted.menu, pieces.map { it.box })
        saved.forEachIndexed { i, row ->
            memory.rows[row.id] = row
            memory.appeared[row.id] = appeared[i]
        }
        // Only what the sorter may still name is remembered.
        val named = memory.sorter.held()
        memory.rows.keys.retainAll(named)
        memory.appeared.keys.retainAll(named)
        Perf.measure("save.crops") { saveCrops(bitmap, fresh, offsetX, offsetY) }
        val reading = Reading(game, displayId, lines, saved, framePath, nowMs, appeared, choices)
        lastRead = reading
        if (publish && !forgetting) {
            // Told first: the main thread may have put the words in place before this one gets to say so.
            ReadingSpeed.recorder?.published(lines.joinToString("\n") { it.text })
            _latest.value = reading
        }
        return true
    }

    /**
     * Where the picture of this frame will be. It is compressed and written behind the reading,
     * which takes longer than reading the text did; a card made in that fifth of a second goes
     * without, as it does when the picture has been cleared away.
     */
    /**
     * A picture of each new line alone, cut from [frame] and written behind
     * the reading like the frame's. It is kept when the frame's picture is
     * cleared, so an old line can still go on a card, and a crop beside its
     * text is what a reader learns from.
     */
    private fun saveCrops(frame: Bitmap, fresh: List<Pair<GameLine, Box>>, offsetX: Int, offsetY: Int) {
        for ((line, box) in fresh) {
            val crop = try {
                val left = (box.left - offsetX - CROP_PAD).coerceIn(0, frame.width)
                val top = (box.top - offsetY - CROP_PAD).coerceIn(0, frame.height)
                val right = (box.right - offsetX + CROP_PAD).coerceIn(left, frame.width)
                val bottom = (box.bottom - offsetY + CROP_PAD).coerceIn(top, frame.height)
                if (right - left <= 0 || bottom - top <= 0) continue
                Bitmap.createBitmap(frame, left, top, right - left, bottom - top)
            } catch (_: Throwable) {
                continue
            }
            val file = File(cropsDir, "${line.id}.webp")
            pictures.launch {
                try {
                    cropsDir.mkdirs()
                    write(file, crop, 90)
                    store.setCrop(line.id, file.path)
                } catch (_: Exception) {
                    file.delete()
                } finally {
                    if (crop !== frame) crop.recycle()
                }
            }
        }
    }

    /** A still WebP through libwebp at a quick setting; Android's own encoder if that fails. */
    private fun write(file: File, bitmap: Bitmap, quality: Int) {
        val bytes = Pixels.webp(bitmap, quality)
        if (bytes != null) file.writeBytes(bytes) else file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, quality, it) }
    }

    /** A screen kept for training: where it goes, and what was read from it. */
    private class Dialogue(val dir: File, val labels: String)

    private fun saveFrame(frame: Bitmap, dialogue: Dialogue? = null): String? {
        val copy = try {
            frame.copy(Bitmap.Config.ARGB_8888, false)
        } catch (_: Throwable) {
            null
        } ?: return null
        val file = File(framesDir, "${UUID.randomUUID()}.webp")
        pictures.launch {
            try {
                framesDir.mkdirs()
                Perf.measure("picture.write") { write(file, copy, 85) }
            } catch (_: Exception) {
                file.delete()
            }
            try {
                // Finer than the frame's own, so the strokes a reader learns from are not smudged.
                if (dialogue != null) DialogueSamples.save(dialogue.dir, file.nameWithoutExtension, dialogue.labels) { write(it, copy, 95) }
            } catch (_: Exception) {
            } finally {
                copy.recycle()
            }
        }
        return file.path
    }
}

private const val TAG = "LfgLines"

/**
 * Splits OCR [rows] into `(storyRows, choiceRows)` for [areas] (Box 1 and always-read boxes) and
 * [choiceAreas] (the route guide's choice box). When [areas] is non-empty, everything inside [areas]
 * stays in `storyRows` even where [choiceAreas] overlaps it, while everything in [choiceAreas] is
 * also delivered in `choiceRows` so the two boxes never interfere with each other.
 */
internal fun splitChoiceRows(rows: List<TextLine>, areas: List<Box>, choiceAreas: List<Box>): Pair<List<TextLine>, List<TextLine>> {
    val choices = if (choiceAreas.isEmpty()) emptyList() else TreeText.within(rows, choiceAreas)
    val story = if (areas.isNotEmpty()) TreeText.within(rows, areas) else rows
    return story to choices
}

/**
 * What of [look] says whether the story's text has changed, while the lines in [story] (display pixels) are
 * being looked up; the look's frame starts at ([dx], [dy]) of the display. A row counts when it is where
 * the story is, within a row's height of one of its lines (the line itself, the row typed under it, the
 * name over it), or when it is as long as a line is ([LineSorter.LONG] characters). A short row anywhere
 * else is a label, or what the probe makes of the picture, and is read when the entry is put away.
 * Everything counts when there is no story to go by, or the probe cannot say where its rows are.
 */
internal fun telling(look: Look, story: List<TextLine>, dx: Int, dy: Int, choices: List<Box> = emptyList()): String {
    val rows = look.rows ?: return look.signature
    if (story.isEmpty()) return look.signature
    val places = story.map { line ->
        val room = line.rows.minOf { if (line.vertical) it.width else it.height }.coerceAtLeast(0)
        Box(line.box.left - room, line.box.top - room, line.box.right + room, line.box.bottom + room)
    } + choices
    return rows.filter { row ->
        row.text.codePointCount(0, row.text.length) >= LineSorter.LONG || row.box.moved(dx, dy).let { box -> places.any(box::intersects) }
    }.joinToString("\n") { it.text }
}

/**
 * Whether [now] is the same text as [before], both as the reader has them. Only letters and digits count: a cursor,
 * the edge of a text box or the grain of the picture is read as marks, when it is read as anything. A letter in six
 * may differ, four at most, one read as another counting as two (or what [SettleDetector.same] allows a long page):
 * the reader may slip on a moving picture, and the next line differs by far more. More than one letter
 * after all of [before] is more text, however long the page is.
 */
internal fun sameLetters(now: String, before: String): Boolean {
    val a = now.filter(Char::isLetterOrDigit)
    val b = before.filter(Char::isLetterOrDigit)
    if (b.isNotEmpty() && a.length > b.length + 1 && a.startsWith(b)) return false
    return SettleDetector.same(a, b) || SettleDetector.same(a, b, oneIn = 6, most = 4)
}

/** Whether a line is long enough to be told from a label by its length alone. */
private fun long(line: TextLine) = line.text.codePointCount(0, line.text.length) >= LineSorter.LONG

/** How many looks the reader found to be the same text are remembered, so that it is not asked of them again. */
private const val WATCH_ALIKE = 8

/** How many long lines must have been kept before the story's type size is known, and how many it is taken from. */
private const val STORY_LINES = 3
private const val TYPE_LINES = 9

/** Pixels kept around a line's box when it is cut out, so no stroke at its edge is lost. */
private const val CROP_PAD = 4
