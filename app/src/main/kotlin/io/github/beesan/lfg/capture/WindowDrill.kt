// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityWindowInfo
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.CharBox
import io.github.beesan.lfg.core.DeviceCheck.Answer
import io.github.beesan.lfg.core.Language
import io.github.beesan.lfg.core.Spread
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.core.WindowCheck
import io.github.beesan.lfg.core.otherScreen
import io.github.beesan.lfg.lookup.LookupLine
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The device check's windows part: LFG's own strips, mark, entry and lines' screen, put up, moved and put
 * away as fast as a skipped-through game would have them, over a page that never changes. Now and then it
 * stops and holds what Android has on each screen against what should be there. Windows a touch lands on are
 * in Android's list; the mark is not, and is looked for on a picture of the screen.
 *
 * Nothing is read or kept meanwhile ([DeviceRun.drawing]). Main thread.
 */
internal suspend fun LfgAccessibilityService.drillWindows(displayId: Int, language: Language): Answer {
    val screen = overlays.bounds(displayId) ?: return Answer(null, listOf("Screen $displayId is gone"))
    // The page's own strip of words along the top is left out of the pictures.
    val scene = Box(0, screen.height / 4, screen.width, screen.height)
    val other = if (overlays.oneScreen()) null else getSystemService(android.hardware.display.DisplayManager::class.java).otherScreen(displayId)
        .takeIf { it != android.view.Display.INVALID_DISPLAY && app.settings.prefs.value.secondScreenPanel }
    val watched = listOfNotNull(displayId, other)
    val problems = LinkedHashMap<String, Int>()
    val settled = ArrayList<Double>()
    var stops = 0
    var pictures = 0
    var changes = 0
    fun problem(what: String) = problems.merge(what, 1, Int::plus)

    /** One line of the language learnt, at one of the places a game may have it, in rows as tall as [height]. */
    fun lineAt(round: Int): LookupLine {
        val text = language.practice
        val height = screen.height / (14 + round % 3 * 4)
        val each = minOf(height, (screen.width - 80) / text.length).coerceAtLeast(4)
        val left = 20 + (round * 37) % (screen.width - each * text.length - 20).coerceAtLeast(1)
        val top = scene.top + (round * 211) % (scene.height - height - 20).coerceAtLeast(1)
        val box = Box(left, top, left + each * text.length, top + height)
        return LookupLine(text, null, null, "LFG", TextLine(text, box, text.indices.map { CharBox(it, it + 1, Box(left + it * each, top, left + (it + 1) * each, top + height)) }))
    }

    fun listed(display: Int): List<Box> = windowsOnAllDisplays.get(display).orEmpty().filter { it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
        .map { w -> Rect().also(w::getBoundsInScreen).let { Box(it.left, it.top, it.right, it.bottom) } }

    val refusedBefore = overlays.refused
    DeviceRun.drawing = true
    try {
        controller.exitControllerMode()
        controller.setLines(emptyList())
        overlays.onOwnApp(watched.drop(1).toSet())
        overlays.onScreen(displayId, true, true, asking = true, overGame = true)
        delay(SETTLE_MOST_MS)
        val theirs = watched.associateWith { d -> listed(d).filter { it.width > 1 && it.height > 1 } }
        val clean = pixels(displayId)
        if (clean == null) problem("Android gave no picture of the screen")

        /** Waits for Android's list to say what it should, and says what never came right. */
        suspend fun stop(shown: Boolean) {
            stops++
            val from = SystemClock.elapsedRealtime()
            var wrong: Map<Int, WindowCheck.Difference>
            while (true) {
                wrong = watched.associateWith { WindowCheck.compare(overlays.windowsOn(it, touchable = true), listed(it), theirs.getValue(it)) }.filterValues { !it.none }
                if (wrong.isEmpty() || SystemClock.elapsedRealtime() - from > SETTLE_MOST_MS) break
                delay(20)
            }
            if (wrong.isEmpty()) settled += (SystemClock.elapsedRealtime() - from).toDouble()
            for ((display, difference) in wrong) {
                difference.missing.forEach { problem("${it.name} missing on screen $display") }
                difference.stuck.forEach { problem("a window of ${it.width} x ${it.height} left on screen $display") }
            }
            val now = pixels(displayId) ?: return
            if (clean == null || now.size != clean.size) return
            pictures++
            if (!shown) {
                val share = WindowCheck.changed(clean, now, screen.width, scene)
                if (share > LEFT_OVER) problem("${"%.1f".format(java.util.Locale.ROOT, share * 100)}% of the game's screen not clean with everything put away")
            } else {
                val marks = overlays.windowsOn(displayId, touchable = false)
                if (marks.isEmpty()) problem("no mark on the word looked up")
                val entry = overlays.windowsOn(displayId, touchable = true).filter { it.name == "entry" }
                for (mark in marks) {
                    if (entry.any { it.box.intersects(mark.box) }) continue
                    val at = Box(mark.box.left.coerceIn(0, screen.width), mark.box.top.coerceIn(0, screen.height), mark.box.right.coerceIn(0, screen.width), mark.box.bottom.coerceIn(0, screen.height))
                    if (WindowCheck.changed(clean, now, screen.width, at) < MARK_LEAST) problem("the mark not seen on the screen")
                }
            }
        }

        for (round in 1..ROUNDS) {
            // The next line, somewhere else and of another size, with a word looked up in it.
            controller.setLines(listOf(lineAt(round)))
            delay(QUICK_MS)
            controller.select(0, language.practice.indexOf(language.practiceWord).coerceAtLeast(0))
            // The lines' screen goes and comes back, as when a page of LFG opens on it.
            overlays.onOwnApp(if (round % 2 == 0) watched.drop(1).toSet() else emptySet())
            delay(QUICK_MS)
            changes += 3
            if (round % STOP_EVERY == 0) {
                overlays.onOwnApp(emptySet())
                // The lines are back: LFG taps its own window to bring the controller to the game, and an entry closes
                // at a tap outside it. That is as meant, so the word is looked up again once it is over.
                delay(CONTROLLER_MS)
                controller.select(0, language.practice.indexOf(language.practiceWord).coerceAtLeast(0))
                // The word is looked up on another thread: its mark is not late for that.
                withTimeoutOrNull(LOOKUP_MOST_MS) { while (!controller.state.value.selected) delay(20) }
                stop(shown = true)
            }
            controller.clear()
            controller.setLines(emptyList())
            changes++
            delay(QUICK_MS / 2)
            if (round % STOP_EVERY == 0) stop(shown = false)
        }
    } finally {
        controller.clear()
        controller.setLines(emptyList())
        overlays.onScreen(displayId, true, true)
        DeviceRun.drawing = false
    }
    val refused = overlays.refused - refusedBefore
    if (refused > 0) problems["Android refused a window"] = refused
    return Answer(
        problems.isEmpty(),
        listOfNotNull(
            "$changes quick changes, looked at $stops times on ${if (watched.size == 1) "one screen" else "two screens"}, $pictures of them on a picture too",
            Spread.of(settled)?.let { "Android had it right after ${it.text()} ms (median / 95th percentile / worst)" },
        ) + if (problems.isEmpty()) listOf("Nothing missing, nothing left behind") else problems.map { (what, times) -> "$what: $times ${if (times == 1) "time" else "times"}" },
    )
}

/** The pixels of a screen, asked for again when Android says it is too soon. */
private suspend fun LfgAccessibilityService.pixels(displayId: Int): IntArray? {
    repeat(4) {
        delay(screenshotLimit.soonest - SystemClock.uptimeMillis())
        val bitmap: Bitmap = displayScreenshot(displayId) ?: return@repeat
        val out = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(out, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        bitmap.recycle()
        return out
    }
    return null
}

private const val ROUNDS = 48
private const val STOP_EVERY = 6

/** From one change to the next: quicker than anyone turns pages. */
private const val QUICK_MS = 60L

/** The longest [io.github.beesan.lfg.overlay.OverlayHost.bringController] takes. */
private const val CONTROLLER_MS = 800L

/** The longest Android has to catch up. */
private const val SETTLE_MOST_MS = 1_500L

/** The longest a word is waited for: the first lookup opens the dictionaries. */
private const val LOOKUP_MOST_MS = 5_000L

/** The share of the picture that may differ with nothing of ours on it. */
private const val LEFT_OVER = 0.001

/** The least of the mark's place that must look otherwise when it is there. */
private const val MARK_LEAST = 0.05
