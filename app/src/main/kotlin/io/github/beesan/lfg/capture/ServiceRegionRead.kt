// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Display
import io.github.beesan.lfg.core.Blocks
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.BoxSuggestion
import io.github.beesan.lfg.core.DialogueBox
import io.github.beesan.lfg.core.LookPace
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.core.TreeText
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.data.LineStore
import io.github.beesan.lfg.lookup.LookupLine
import io.github.beesan.lfg.ocr.Frame
import io.github.beesan.lfg.ocr.KanaRepair
import io.github.beesan.lfg.ocr.TextClean
import io.github.beesan.lfg.overlay.PickFor
import io.github.beesan.lfg.overlay.Picked
import io.github.beesan.lfg.overlay.guideOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Whether a reading asked for is up, for the tiles. */
internal fun LfgAccessibilityService.setAsked(next: LfgAccessibilityService.Asked?) {
    asked?.takeIf { it !== next }?.frame?.recycle()
    asked = next
    LfgAccessibilityService._asking.value = next?.continuous == true
}

internal fun LfgAccessibilityService.askImpl(region: Box?, continuous: Boolean, thenController: Boolean, collapse: Boolean) {
    Log.i(LfgAccessibilityService.TAG, "reading asked for: region=${region != null} continuous=$continuous controller=$thenController")
    scope.launch {
        endAsked()
        // From a quick settings tile the shade is still down, and would be read instead of the app.
        if (collapse) {
            performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            delay(LfgAccessibilityService.SHADE_MS)
        }
        val playing = findFront().also { front = it }
        if (playing != null && region == null) {
            // A game is read by itself; asking only reads it again.
            pipeline.forget()
            toast("LFG already reads this game automatically.")
            return@launch
        }
        // A region of a game (a fullscreen video player counts as one) is read as asked, in its own row.
        val target = playing?.let { LfgAccessibilityService.Ordinary(it.game.packageName, it.displayId, it.windowId, it.bounds) } ?: ordinaryFront ?: run {
            toast("No app is open to read.")
            return@launch
        }
        val game = playing?.game ?: withContext(Dispatchers.IO) { app.lines.gameFor(target.packageName, titleOf(target.packageName), app = true) }
        if (game.reading == Game.READ_OFF) {
            toast("Reading is off for ${game.title} in Settings › Games and apps.")
            return@launch
        }
        if (continuous && region != null) {
            startContinuous(game, target, region)
        } else {
            // The read button comes back however the reading ends.
            try {
                readOnce(game, target, region, thenController)
            } finally {
                shooting = false
            }
        }
    }
}

internal suspend fun LfgAccessibilityService.readOnce(game: Game, target: LfgAccessibilityService.Ordinary, region: Box?, thenController: Boolean) {
    // Nothing of ours may be in the picture, or on the text the tree is asked about.
    controller.clear()
    overlays.onScreen(target.displayId, false, false)
    // Read or not, what was taken off the screen for the picture comes back: the reading's, or the game's as it was.
    var shown = false
    try {
        shown = readAndShow(game, target, region, thenController)
    } finally {
        if (!shown && scope.isActive) overlays.onScreen(front?.displayId ?: target.displayId, true, front != null)
    }
}

/** [readOnce] with ours off the screen: true once the lines read are on it, false when there were none. */
internal suspend fun LfgAccessibilityService.readAndShow(game: Game, target: LfgAccessibilityService.Ordinary, region: Box?, thenController: Boolean): Boolean {
    shooting = true
    overlays.showReadButton(null)
    delay(LfgAccessibilityService.OVERLAY_SETTLE_MS)
    delay(oursOffAt() - SystemClock.uptimeMillis())

    val window = windowsOnAllDisplays.let { all ->
        (0 until all.size()).asSequence().flatMap { all.valueAt(it).asSequence() }.firstOrNull { it.id == target.windowId }
    }
    val tree = withContext(Dispatchers.IO) { TreeReader.read(window?.root) }
    val screen = Box(target.bounds.left, target.bounds.top, target.bounds.right, target.bounds.bottom)
    val treeLines = TreeText.lines(tree.nodes, screen)

    // Android gives a service about three screenshots a second; one it gave none for is tried again once.
    val shot = if (Readers.reader != null) {
        delay(screenshotLimit.soonest - SystemClock.uptimeMillis())
        shoot(target)?.takeIf { it.bitmap != null || it.secure } ?: run {
            delay(LookPace.PAUSE_MS)
            shoot(target)
        }
    } else {
        null
    }
    val reader = Readers.reader
    // Our notice on a picture of the whole screen is not the app's text.
    val ours = if (shot?.whole == true) listOfNotNull(overlays.noticeOn(target.displayId), overlays.guideOn(target.displayId)) else emptyList()
    val ocrLines = if (shot?.bitmap != null && reader != null) {
        withContext(Dispatchers.Default) { readPixels(reader, shot.bitmap, shot.offsetX, shot.offsetY, region, ours) }
    } else {
        emptyList()
    }
    var lines = TreeText.preferTree(treeLines, ocrLines, tree.sensitive)
    if (region != null) lines = TreeText.within(lines, region)
    shooting = false
    // Counts only: what an app shows can be private, and the log is readable by anyone with adb.
    Log.i(LfgAccessibilityService.TAG, "read on demand: ${treeLines.size} from the tree, ${ocrLines.size} by OCR, ${tree.sensitive.size} sensitive, kept ${lines.size}, secure=${shot?.secure}")
    if (lines.isEmpty()) {
        shot?.bitmap?.recycle()
        // The game's own lines were taken away for this reading: they come back.
        if (front != null) gameReadsAgain()
        toast(
            when {
                reader == null && treeLines.isEmpty() -> "Can't read the screen yet — the text reader isn't ready."
                shot == null && treeLines.isEmpty() -> "Couldn't take a screenshot. Try again."
                shot?.secure != true -> "No text found here."
                shot.bitmap == null -> "This app blocks screenshots and doesn't share text here."
                else -> "The screenshot came back black. This app may block screenshots, or the screen was dark."
            },
        )
        return false
    }
    if (shot?.secure == true && shot.bitmap == null) toast("This app blocks screenshots; only the text it shares was read.")

    val fromTree = treeLines.toHashSet()
    val now = LfgAccessibilityService.Asked(game, target.packageName, target.displayId, target.windowId, continuous = false, frame = shot?.bitmap, framePath = null)
    // A game's text read once is its lines; an ordinary app's are kept only when asked.
    val keep = !game.app || app.settings.prefs.value.keepAppLines
    val saved = if (keep) withContext(Dispatchers.IO) {
        now.framePath = now.frame?.let { writeFrame(it) }
        val nowMs = System.currentTimeMillis()
        lines.map { line ->
            val source = if (line in fromTree) LineStore.SOURCE_TREE else LineStore.SOURCE_OCR
            // A box read again while its text stays, or a line the game's reading kept already, is that line, not a new one.
            app.lines.lineOf(game, line.text)?.takeIf { nowMs - it.createdAt < LfgAccessibilityService.SAME_LINE_MS } ?: app.lines.saveLine(
                game, line.text, source, if (source == LineStore.SOURCE_OCR) reader?.name.orEmpty() else "",
                now.framePath, target.displayId, line.box,
            )
        }
    } else {
        null
    }
    setAsked(now)
    controller.setLines(
        lines.mapIndexed { i, line ->
            LookupLine(
                line.text, saved?.getOrNull(i)?.id, now.framePath, game.title, line,
                fromApp = true, source = if (line in fromTree) LineStore.SOURCE_TREE else LineStore.SOURCE_OCR, gameId = game.id,
            )
        },
    )
    overlays.onScreen(target.displayId, true, true, asking = true, overGame = !game.app)
    if (thenController) controller.enterControllerMode()
    return true
}

/** One region of the app read on every settled change, as a game is, until it is turned off. */
internal fun LfgAccessibilityService.startContinuous(game: Game, target: LfgAccessibilityService.Ordinary, region: Box) {
    val regional = ReadingPipeline(
        app.lines, File(filesDir, "frames"), matchLength = { app.dictionaries.matchLength(it) },
        japanese = { app.settings.prefs.value.learning.japanese }, spaced = { app.settings.prefs.value.learning.spaced },
        vote = { app.settings.prefs.value.readTwice },
    )
    setAsked(LfgAccessibilityService.Asked(game, target.packageName, target.displayId, target.windowId, continuous = true, frame = null, framePath = null))
    toast("Reading this box until you turn it off.", avoid = region)
    // The box was picked over text already showing: it is read at once, not after a second picture.
    regional.readNext()
    val reading = scope.launch {
        regional.latest.collect { r ->
            if (r == null || asked?.continuous != true) return@collect
            controller.setLines(
                r.lines.mapIndexed { i, line ->
                    // A game's region, read as its subtitles come, has the game's sound and its moving picture as the game's own reading does.
                    LookupLine(
                        line.text, r.saved.getOrNull(i)?.id, r.framePath, r.game.title, line, r.appearedAtMs.getOrNull(i),
                        fromApp = r.game.app, gameId = r.game.id,
                    )
                },
            )
            overlays.onScreen(r.displayId, true, true, asking = true, overGame = !r.game.app)
            // A new subtitle ends the sound of the one before, as a line of the game's own reading does; a label does not.
            if (!r.game.app) {
                r.appearedAtMs.filterIndexed { i, _ -> r.saved.getOrNull(i)?.interfaceText != true }.maxOrNull()?.let { app.media.onNextLine(it) }
            }
        }
    }
    val looking = scope.launch {
        var blackSince = 0L
        // Paced as the game's own reading is, but never at rest: a button is not listened for here.
        val pace = LookPace(screenshotLimit)
        var turnAt = SystemClock.uptimeMillis()
        while (isActive && asked?.continuous == true) {
            delay(maxOf(pace.next(turnAt, SystemClock.uptimeMillis()), oursOffAt()) - SystemClock.uptimeMillis())
            turnAt = SystemClock.uptimeMillis()
            if (Readers.reader == null || controller.state.value.controllerMode) continue
            val shotAtMs = SystemClock.uptimeMillis()
            val shot = shoot(target, quiet = true) ?: continue
            if (shot.secure) {
                shot.bitmap?.recycle()
                // Android 14 says when a window is secure; before it, a secure window is only black,
                // and so is a fade, a loading screen or a dark scene. Black for a while is the app's doing.
                if (blackSince == 0L) blackSince = shotAtMs
                if (shot.bitmap == null || shotAtMs - blackSince >= LfgAccessibilityService.BLACK_GIVE_UP_MS) {
                    toast("This app blocks screenshots, so LFG can't read it.")
                    endAsked()
                    break
                }
                continue
            }
            blackSince = 0L
            val whole = shot.bitmap ?: continue
            // A picture of the whole screen shows the readings over the text, which the region is watched past.
            val drawn = if (shot.whole) overlays.drawnOn(target.displayId) else emptyList()
            // Ours left the screen as it was taken, or a moment before, and may be in it still; or a mark or an entry
            // came up as it was taken. Either way it is not read.
            if (shot.whole && (if (drawn.isEmpty()) shotAtMs - overlays.oursGoneAt < LfgAccessibilityService.OURS_GONE_MS else !overlays.onlyTextMarks)) {
                whole.recycle()
                continue
            }
            val left = (region.left - shot.offsetX).coerceIn(0, whole.width - 1)
            val top = (region.top - shot.offsetY).coerceIn(0, whole.height - 1)
            val width = (region.right - shot.offsetX).coerceIn(left + 1, whole.width) - left
            val height = (region.bottom - shot.offsetY).coerceIn(top + 1, whole.height) - top
            val cut = try {
                Bitmap.createBitmap(whole, left, top, width, height)
            } catch (_: Exception) {
                null
            }
            try {
                // A whole-screen picture has our notice in it.
                val notice = if (shot.whole) listOfNotNull(overlays.noticeOn(target.displayId), overlays.guideOn(target.displayId)) else emptyList()
                if (cut != null && drawn.isNotEmpty()) {
                    // Furigana and the known words' strokes: when the text under them changes, they go until the new
                    // text is read, as over a game.
                    val changed = withContext(Dispatchers.Default) {
                        regional.watch(0L, Picture.of(cut), left + shot.offsetX, top + shot.offsetY, emptyList(), drawn + notice)
                    }
                    if (changed) {
                        regionMarksAside = true
                        overlays.textMarksAside = true
                    }
                    pace.looked(unchanged = false, news = changed || regional.unread)
                } else if (cut != null) {
                    regional.endWatch()
                    val before = regional.latest.value
                    withContext(Dispatchers.Default) {
                        regional.onFrame(cut, game, target.displayId, wallClock(shotAtMs), left + shot.offsetX, top + shot.offsetY, ours = notice)
                    }
                    pace.looked(unchanged = false, news = regional.unread || regional.latest.value !== before)
                    // The text has held still, and was read if it was new: the readings come back over it.
                    if (overlays.textMarksAside && !regional.settling) {
                        regionMarksAside = false
                        overlays.textMarksAside = false
                    }
                }
            } catch (e: Exception) {
                Log.w(LfgAccessibilityService.TAG, "reading a region failed", e)
            } finally {
                if (cut !== whole) cut?.recycle()
                whole.recycle()
            }
        }
    }
    askedJobs = listOf(reading, looking)
}

internal fun LfgAccessibilityService.endAskedImpl() {
    if (asked == null) return
    Log.i(LfgAccessibilityService.TAG, "reading asked for ended")
    askedJobs.forEach { it.cancel() }
    askedJobs = emptyList()
    setAsked(null)
    // The readings over a region, put aside for a clean picture of it, come back over whatever is read next.
    if (regionMarksAside) {
        regionMarksAside = false
        overlays.textMarksAside = false
    }
    if (controller.state.value.controllerMode) controller.exitControllerMode()
    controller.setLines(emptyList())
    overlays.onScreen(Display.INVALID_DISPLAY, true, false)
    // Over a game, its own lines come back: the screen is read afresh, as the same reading would not be published again.
    if (front != null) gameReadsAgain()
}

/** The game in front is read again from its next picture, its lines published even if the screen has not changed. */
internal fun LfgAccessibilityService.gameReadsAgain() {
    pipeline.forget()
    pipeline.readNext()
}

internal fun LfgAccessibilityService.pickRegionImpl(
    collapse: Boolean,
    pad: Boolean,
    once: Boolean,
    slot: Int,
    fresh: Boolean,
    region: Boolean,
) {
    scope.launch {
        endAsked()
        if (collapse) {
            performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            delay(LfgAccessibilityService.SHADE_MS)
        }
        val playing = findFront().also { front = it }
        val display = (playing?.displayId ?: ordinaryFront?.displayId) ?: run {
            toast("No app is open to read.")
            overlays.padPickFailed()
            return@launch
        }
        pickingOn = display
        pickingPad = pad
        // A reading asked for, ended just now, took LFG off the game: it is back first, so the box drawn has the controller at once.
        if (playing != null) overlays.onScreen(playing.displayId, true, true)
        overlays.pickRegion(
            // A box read once is none of the game's boxes.
            display,
            playing?.game?.takeIf { !once && !region }?.let {
                val always = app.extraBoxes[it.id].getOrNull(slot - 2)?.always == true
                PickFor(it.id, it.title, if (fresh) null else gameBox(it, display, slot), slot, always)
            },
            lookup = pad, once = once,
        )
    }
}

/**
 * The first time [playing] is read on its whole screen, once it has a few lines, the box they were read in is shown
 * lit on the game with one question, Keep or No, as Rubi offers one. Asked once a game, whatever the answer; not over
 * lookup, the wheel, a box being drawn or a question already up.
 */
internal suspend fun LfgAccessibilityService.offerBox(playing: LfgAccessibilityService.Front) {
    val game = playing.game
    if (game.packageName == packageName || app.dialogueBoxes[game.id] != null || app.dialogueBoxes.offered(game.id)) return
    if (overlays.picking || overlays.wheelUp || overlays.askingVn || asked != null || controller.state.value.controllerMode) return
    val screen = overlays.screen(playing.displayId) ?: return
    val lines = withContext(Dispatchers.IO) { app.database.lines().before(game.id, Double.MAX_VALUE, BoxSuggestion.LINES * 2) }
        .filter { it.displayId == playing.displayId && !it.interfaceText }
    val all = lines.mapNotNull { Box.decode(it.box) }
    val boxes = all.take(BoxSuggestion.LINES + 2)
    val box = BoxSuggestion.from(boxes, screen.width, screen.height)
    if (box == null) {
        // Text that moves about: after enough lines it is left on its whole screen, and not looked at again.
        if (all.size >= BoxSuggestion.LINES * 2) app.dialogueBoxes.markOffered(game.id)
        return
    }
    if (front?.game?.id != game.id) return
    app.dialogueBoxes.markOffered(game.id)
    Log.i(LfgAccessibilityService.TAG, "a dialogue box is offered for ${game.title}: $box")
    overlays.pickRegion(playing.displayId, PickFor(game.id, game.title, box, offered = true), lookup = app.settings.prefs.value.usesController)
}

/** The game's choice box on this screen, as a list of the one or none, for the reading. */
internal fun LfgAccessibilityService.choiceAreas(game: Game, displayId: Int): List<Box> =
    if (game.packageName == packageName) emptyList() else listOfNotNull(gameBox(game, displayId, PickFor.CHOICE))

/** The game's dialogue box on this screen, or null for a game read on its whole screen. */
internal fun LfgAccessibilityService.dialogueBox(game: Game, displayId: Int): Box? = gameBox(game, displayId, 1)

/**
 * Where the game is read on this screen: its dialogue box and each box read all the time beside it;
 * none, for a game read on its whole screen, which has those boxes in it already.
 */
internal fun LfgAccessibilityService.readingAreas(game: Game, displayId: Int): List<Box> {
    val first = dialogueBox(game, displayId) ?: return emptyList()
    if (game.packageName == packageName) return listOf(first)
    val always = app.extraBoxes[game.id].withIndex().filter { it.value.always }.mapNotNull { gameBox(game, displayId, it.index + 2) }
    return listOf(first) + always
}

/** The game's box [slot] (1, its dialogue box, or 2 onwards) on this screen, or null when it is not drawn. */
internal fun LfgAccessibilityService.gameBox(game: Game, displayId: Int, slot: Int): Box? {
    // The tutorial's screen says where its line is: its own instructions are not the game's text.
    if (game.packageName == packageName) return LfgAccessibilityService.practiceBox.takeIf { slot == 1 }
    val kept = when (slot) {
        PickFor.CHOICE -> app.choiceBoxes[game.id]
        1 -> app.dialogueBoxes[game.id]
        else -> app.extraBoxes[game.id].getOrNull(slot - 2)
    } ?: return null
    val screen = overlays.screen(displayId) ?: return null
    return kept.on(screen.width, screen.height)
}

/** The game's box [slot] picked on the wheel: read once, now, with the cursor on it. */
internal fun LfgAccessibilityService.readBox(slot: Int) {
    val playing = front ?: return
    val box = gameBox(playing.game, playing.displayId, slot) ?: return
    ask(box, thenController = true)
}

/** Removes the game's box [slot] (0 for Choice box, 1+ for Box N) directly from the wheel. */
internal fun LfgAccessibilityService.deleteBox(slot: Int) {
    val game = front?.game ?: return
    when {
        slot == PickFor.CHOICE -> {
            app.choiceBoxes[game.id] = null
            pipeline.readNext()
            toast("Removed Choice box for ${game.title}.")
        }
        slot > 1 -> {
            app.extraBoxes.set(game.id, slot, null)
            pipeline.readNext()
            toast("Removed Box $slot for ${game.title}.")
        }
        else -> {
            app.dialogueBoxes[game.id] = null
            controller.setLines(emptyList())
            pipeline.forget()
            pipeline.readNext()
            toast("Removed Box 1 · now reading the whole screen for ${game.title}.")
        }
    }
}

/** A box was drawn on the app in front, and this chosen for it. */
internal fun LfgAccessibilityService.onPicked(picked: Picked) {
    val lookup = controller.state.value.controllerMode
    when (picked) {
        is Picked.Cancelled -> Unit
        is Picked.Once, is Picked.Keep -> {
            // The lines under lookup are the game's own; the box's take their place, and lookup with them.
            if (lookup) controller.exitControllerMode()
            // Drawn with the controller, from the wheel, what is read once has the cursor too.
            if (picked is Picked.Once) ask(picked.box, thenController = lookup || pickingPad) else ask((picked as Picked.Keep).box, continuous = true)
        }
        is Picked.ForGame -> if (picked.game.slot == PickFor.CHOICE) {
            val screen = overlays.screen(pickingOn) ?: return
            app.choiceBoxes[picked.game.gameId] = DialogueBox(picked.box, screen.width, screen.height)
            pipeline.readNext()
            toast("The route guide now looks for answers in this box.")
            if (lookup) controller.exitControllerMode()
        } else if (picked.game.slot > 1) {
            // Box 2 onwards is read when picked, or all the time beside the dialogue box: either way it was drawn
            // to be read, so it is read now.
            val screen = overlays.screen(pickingOn) ?: return
            app.extraBoxes.set(picked.game.gameId, picked.game.slot, DialogueBox(picked.box, screen.width, screen.height, picked.always))
            if (picked.always && app.dialogueBoxes[picked.game.gameId] == null) toast("The whole screen is already being read. Draw Box 1 first to use extra boxes.")
            if (lookup) controller.exitControllerMode()
            ask(picked.box, thenController = lookup || pickingPad)
        } else {
            val screen = overlays.screen(pickingOn) ?: return
            app.dialogueBoxes[picked.game.gameId] = DialogueBox(picked.box, screen.width, screen.height)
            readAfresh(lookup, "Now reading only inside this box for ${picked.game.title}.", picked.box)
        }
        is Picked.WholeScreen -> if (picked.game.slot == PickFor.CHOICE) {
            app.choiceBoxes[picked.game.gameId] = null
            pipeline.readNext()
            toast("Removed the choice box for ${picked.game.title}.")
        } else if (picked.game.slot > 1) {
            app.extraBoxes.set(picked.game.gameId, picked.game.slot, null)
            pipeline.readNext()
            toast("Removed Box ${picked.game.slot} for ${picked.game.title}.")
        } else {
            app.dialogueBoxes[picked.game.gameId] = null
            readAfresh(lookup, "Now reading the whole screen for ${picked.game.title}.")
        }
    }
}

/**
 * What a game is read in has changed: the lines of the old part go, and the
 * new part is read at once. From lookup, lookup comes back on the first
 * lines read, as Rubi's overlay stays open and reads the new box.
 */
internal fun LfgAccessibilityService.readAfresh(lookup: Boolean, said: String, box: Box? = null) {
    afterBox?.cancel()
    // Nothing is read while lookup holds the screen.
    if (lookup) controller.exitControllerMode()
    controller.setLines(emptyList())
    pipeline.forget()
    // The box was drawn round text already showing: it is read on the first picture, not after a second.
    pipeline.readNext()
    if (!lookup) {
        // Off the box, so the words do not cover what they announce.
        toast(said, avoid = box)
        return
    }
    boxSaid = said
    boxSaidOf = box
    afterBox = scope.launch {
        delay(LfgAccessibilityService.LOOKUP_AFTER_BOX_MS)
        // No text there now: lookup stays closed, and the next line is read as any other.
        boxSaid?.let { toast(it, avoid = boxSaidOf) }
        boxSaid = null
    }
}

/**
 * A card is being made from a line that was not kept: the line gets its
 * row, and the picture it was read from is written, now and not before.
 */
internal suspend fun LfgAccessibilityService.prepareLine(line: LookupLine): LookupLine {
    val now = asked ?: return line
    return withContext(Dispatchers.IO) {
        if (now.framePath == null) now.framePath = now.frame?.let { writeFrame(it) }
        val row = app.lines.saveLine(
            now.game, line.text, line.source, if (line.source == LineStore.SOURCE_OCR) Readers.reader?.name.orEmpty() else "",
            now.framePath, now.displayId, line.geometry?.box,
        )
        line.copy(lineId = row.id, framePath = now.framePath)
    }
}

/**
 * A picture of the app's window, or of its screen before Android 14. A
 * window marked secure gives none (Android 14 says so) or a black one.
 */
internal suspend fun LfgAccessibilityService.shoot(target: LfgAccessibilityService.Ordinary, quiet: Boolean = false): LfgAccessibilityService.Shot? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val (bitmap, error) = windowShot(target.windowId)
        if (error == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) return LfgAccessibilityService.Shot(null, 0, 0, secure = true)
        if (error == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) return null
        if (bitmap != null) return LfgAccessibilityService.Shot(bitmap, target.bounds.left, target.bounds.top, secure = isBlack(bitmap))
    }
    // The whole screen: nothing of ours may be drawn on it but the readings over the text, which a region is watched past.
    if (quiet && overlays.drawingOnGame && (overlays.covering || !overlays.onlyTextMarks)) return null
    val bitmap = displayScreenshot(target.displayId) ?: return null
    return LfgAccessibilityService.Shot(bitmap, 0, 0, secure = isBlack(bitmap), whole = true)
}

/** A capture that is black all over: what a secure window gives instead of itself. */
internal fun LfgAccessibilityService.isBlack(bitmap: Bitmap): Boolean {
    val steps = 24
    for (y in 0 until steps) for (x in 0 until steps) {
        val p = bitmap.getPixel((x * 2 + 1) * bitmap.width / (steps * 2), (y * 2 + 1) * bitmap.height / (steps * 2))
        if ((p and 0xFFFFFF) != 0) return false
    }
    return true
}

/** OCR over the picture, or the part of it in [region], as lines in display pixels; none that touches [ours] (display pixels). */
internal suspend fun LfgAccessibilityService.readPixels(reader: TextReader, bitmap: Bitmap, offsetX: Int, offsetY: Int, region: Box?, ours: List<Box> = emptyList()): List<TextLine> {
    val left = region?.let { (it.left - offsetX).coerceIn(0, bitmap.width - 1) } ?: 0
    val top = region?.let { (it.top - offsetY).coerceIn(0, bitmap.height - 1) } ?: 0
    val right = region?.let { (it.right - offsetX).coerceIn(left + 1, bitmap.width) } ?: bitmap.width
    val bottom = region?.let { (it.bottom - offsetY).coerceIn(top + 1, bitmap.height) } ?: bitmap.height
    val width = right - left
    val height = bottom - top
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, left, top, width, height)
    val rows = try {
        reader.read(Frame(width, height, pixels))
    } catch (e: Exception) {
        Log.w(LfgAccessibilityService.TAG, "reading the app failed", e)
        emptyList()
    }
    // Made the game's own and put right as a game's reading is (ReadingPipeline.keep), since these are kept as lines too.
    val ja = app.settings.prefs.value.learning.japanese
    val clean = rows.mapNotNull { TextClean.line(it, ja) }.filter { it.text.isNotBlank() }
        .let { cleaned -> if (ja) cleaned.map { KanaRepair.line(it) { s -> app.dictionaries.matchLength(s) } } else cleaned }
    val placed = clean.map { it.moved(left + offsetX, top + offsetY) }.filter { line -> ours.none { it.intersects(line.box) } }
    return Blocks.group(placed, app.settings.prefs.value.learning.spaced)
}

/** Writes a picture for a card or a kept line, beside the game's frames. */
internal fun LfgAccessibilityService.writeFrame(bitmap: Bitmap): String? {
    val dir = File(filesDir, "frames").apply { mkdirs() }
    val file = File(dir, "${UUID.randomUUID()}.webp")
    return try {
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, it) }
        file.path
    } catch (e: Exception) {
        file.delete()
        null
    }
}

/** A message over the app in front, drawn by us: a toast would be hidden when notifications are off. */
internal fun LfgAccessibilityService.toast(text: String, avoid: Box? = null) {
    // The game's screen before an ordinary app's on the other one: most notices are about the game.
    val display = asked?.displayId ?: front?.displayId ?: ordinaryFront?.displayId ?: Display.DEFAULT_DISPLAY
    overlays.notice(display, text, avoid)
}
