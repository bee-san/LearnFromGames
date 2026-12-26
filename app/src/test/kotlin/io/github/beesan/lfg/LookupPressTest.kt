// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.capture.sameLetters
import io.github.beesan.lfg.core.Held
import io.github.beesan.lfg.core.KeptLine
import io.github.beesan.lfg.core.LineSorter
import io.github.beesan.lfg.core.LookPace
import io.github.beesan.lfg.core.LookupPress
import io.github.beesan.lfg.core.LookupPress.Answer
import io.github.beesan.lfg.core.Part
import io.github.beesan.lfg.core.ScreenshotLimit
import io.github.beesan.lfg.core.SettleDetector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A press of the lookup shortcut while the text on the screen is newer than what was read of it. */
class LookupPressTest {
    /**
     * A game showing [text] at each moment, read as the service reads one, by a clock of the test's own: a look
     * as [LookPace] paces them, each done 60 ms after its picture; for a press that waits, as soon as Android gives a picture.
     */
    private class Played(val text: (Long) -> String) {
        private val detector = SettleDetector()
        private val sorter = LineSorter()
        private val press = LookupPress()
        private val rows = ArrayList<KeptLine>()

        /** The lines read last, as they are on the screen. */
        private var lines = emptyList<String>()
        private var last = ""
        private val limit = ScreenshotLimit()
        private val pace = LookPace(limit)
        private var pictureAt = 0L
        private var doneAt = 0L
        private var now = 0L

        /** What lookup opened on, and when; null while it is closed. */
        var opened: String? = null
        var openedAt = 0L

        /** Every line kept, in the order they were first read. */
        val kept get() = rows.map { it.text }

        fun until(ms: Long) {
            while (true) {
                val at = if (press.waiting) maxOf(now, limit.soonest) else if (doneAt == 0L) 0L else maxOf(now, pace.next(pictureAt, doneAt))
                if (press.waiting && press.sinceMs + LookupPress.WAIT_MS <= minOf(at + 60, ms)) {
                    now = press.sinceMs + LookupPress.WAIT_MS
                    endPress()
                    if (lines.isNotEmpty()) open()
                    continue
                }
                if (at + 60 > ms) break
                look(at)
            }
            now = maxOf(now, ms)
        }

        fun button(ms: Long) {
            until(ms)
            press.button(ms)
            pace.button(ms)
        }

        fun shortcut(ms: Long) {
            until(ms)
            if (opened != null) {
                opened = null
                return
            }
            when (press.press(ms, lines.isNotEmpty())) {
                Answer.OPEN -> open()
                Answer.WAIT -> detector.settleNext(LineSorter.LONG)
                Answer.CANCELLED -> endPress()
            }
        }

        private fun endPress() {
            press.cancel()
            detector.settleAsEver()
        }

        private fun open() {
            opened = lines.joinToString("\n")
            openedAt = now
        }

        private fun look(at: Long) {
            pictureAt = at
            limit.asked(at)
            now = at + 60
            doneAt = now
            val seen = text(at)
            val same = seen == last
            last = seen
            val before = lines
            if (detector.offer(seen, at)) lines = read(seen, at)
            if (seen.isEmpty()) lines = emptyList()
            if (lines != before) press.read(at)
            val unread = detector.pending && !sameLetters(detector.showingNow, detector.settledLast)
            press.looked(at, unread, same)
            pace.looked(same, news = unread || lines != before)
            if (press.ready(lines.isNotEmpty())) {
                endPress()
                open()
            }
        }

        private fun read(seen: String, at: Long): List<String> = runBlocking {
            val pieces = seen.split('\n')
            val sorted = sorter.sort(pieces, rows.asReversed().toList(), recheck = detector.confirming)
            val held = pieces.zip(sorted.parts).map { (piece, parts) ->
                parts.map { part ->
                    val said = piece.substring(part.from, part.to)
                    val id = when (part) {
                        is Part.Same -> part.id
                        is Part.Grown -> part.id.also { id -> rows.replaceAll { if (it.id == id) KeptLine(id, part.head + said, it.savedAtMs) else it } }
                        is Part.New -> "r${rows.size}".also { rows += KeptLine(it, said, at) }
                    }
                    Held(part.from, part.to, id, rows.first { it.id == id }.text)
                }
            }
            sorter.shown(pieces, held, sorted.menu)
            pieces
        }
    }

    private val old = "駅前の本屋で新しい小説を買いました。"
    private val new = "窓を開けると冷たい風が部屋に入ってきた"

    /** [new] typed from [from] on, [ms] a character, over [before]. */
    private fun typed(from: Long, ms: Long, line: String): (Long) -> String = { t -> if (t < from) old else line.take(((t - from) / ms).toInt() + 1) }

    @Test
    fun `settled text opens at once`() {
        val game = Played { old }
        game.shortcut(3_000)
        assertEquals(old, game.opened)
        assertEquals(3_000, game.openedAt)
        // And closed and opened again.
        game.shortcut(3_100)
        assertNull(game.opened)
        game.shortcut(3_200)
        assertEquals(3_200, game.openedAt)
    }

    @Test
    fun `while text settles lookup opens on the new line`() {
        // Whole at once, with nothing to say that it has ended, and pressed at every moment after a look has seen it.
        for (pressed in 5_000L..5_300L step 20) {
            val game = Played { if (it < 4_500) old else new }
            game.until(4_990)
            game.shortcut(pressed)
            assertNull("not on the old line", game.opened.takeIf { it == old })
            game.until(pressed + 1_500)
            assertEquals(new, game.opened)
            assertTrue("${game.openedAt - pressed} ms", game.openedAt - pressed <= 410)
            assertEquals(listOf(old, new), game.kept)
        }
    }

    @Test
    fun `a line caught half typed becomes the whole line`() {
        // The last letters of a line are within what is allowed for noise, on a long line more of them.
        val long = "夏休みになったら家族みんなで北海道へ旅行に行くつもりだと言っていたのに誰も覚えていなかった"
        for (line in listOf(new, long, "$new。", "$long……", "「$new」")) for (ms in listOf(20L, 35L, 60L, 90L)) for (pressed in 4_700L..4_600 + line.length * ms step 10) {
            val what = "$ms ms a character, pressed at $pressed"
            val game = Played(typed(4_500, ms, line))
            game.button(4_480)
            game.shortcut(pressed)
            game.until(pressed + LookupPress.WAIT_MS)
            assertTrue("$what: ${game.opened}", line.startsWith(game.opened!!))
            game.until(pressed + 6_000)
            assertEquals(what, listOf(old, line), game.kept)
        }
    }

    @Test
    fun `right after a button the next picture is waited for`() {
        val game = Played { if (it < 4_550) old else new }
        game.until(4_510)
        game.button(4_520)
        // No look has seen the new page yet.
        game.shortcut(4_560)
        assertNull(game.opened)
        game.until(5_000)
        assertEquals(new, game.opened)
        // A button that turned no page costs one look, and lookup opens on the line there is.
        val still = Played { old }
        still.button(4_520)
        still.shortcut(4_560)
        still.until(5_000)
        assertEquals(old, still.opened)
        assertTrue(still.openedAt - 4_560 <= 410)
    }

    @Test
    fun `an empty screen is waited on for about a second`() {
        // The text comes in time.
        val game = Played { if (it < 3_600) "" else new }
        game.shortcut(3_000)
        assertNull(game.opened)
        game.until(6_000)
        assertEquals(new, game.opened)
        assertTrue(game.openedAt in 3_600..4_200)
        // Not in time: nothing opens, then or later, and the text is waited on to hold still as ever.
        val late = Played { if (it < 4_500) "" else new }
        late.shortcut(3_000)
        late.until(8_000)
        assertNull(late.opened)
        assertEquals(listOf(new), late.kept)
        // The page goes for a moment between two lines.
        val turned = Played { if (it < 4_500) old else if (it < 5_200) "" else new }
        turned.button(4_490)
        turned.shortcut(4_800)
        turned.until(7_000)
        assertEquals(new, turned.opened)
    }

    @Test
    fun `a name plate alone is not the line`() {
        val game = Played { if (it < 3_300) "" else "ユイ\n" + new.take(((it - 3_300) / 35).toInt()) }
        game.shortcut(3_100)
        game.until(8_000)
        assertTrue(game.opened!!, game.opened!!.length > 3 + LineSorter.LONG)
        assertEquals(listOf("ユイ", new), game.kept)
    }

    @Test
    fun `a second press takes back the first`() {
        val game = Played { if (it < 4_500) old else new }
        game.until(5_000)
        game.shortcut(5_010)
        game.shortcut(5_050)
        game.until(9_000)
        assertNull(game.opened)
        // The next one is a press like any other.
        game.shortcut(9_100)
        assertEquals(new, game.opened)
        assertEquals(9_100, game.openedAt)
    }

    @Test
    fun `a still screen that changed is looked at again, a moving one is not`() {
        fun after(still: Int) = LookupPress().apply {
            read(0)
            looked(0, unread = false, same = false)
            repeat(still) { looked(400L * (it + 1), unread = false, same = true) }
        }
        assertEquals(Answer.WAIT, after(3).press(1_400, lines = true, changedAt = 1_300))
        assertEquals(Answer.OPEN, after(3).press(1_400, lines = true, changedAt = 1_100))
        assertEquals(Answer.OPEN, after(1).press(1_400, lines = true, changedAt = 1_300))
        assertEquals(Answer.OPEN, after(3).press(1_400, lines = true))
    }

    @Test
    fun `a picture from before the press does not answer it unless it was read`() {
        val press = LookupPress()
        press.looked(0, unread = true, same = false)
        assertEquals(Answer.WAIT, press.press(100, lines = true))
        press.looked(90, unread = false, same = false)
        assertFalse(press.ready(lines = true))
        press.read(90)
        assertTrue(press.ready(lines = true))
        assertFalse(press.ready(lines = false))
    }

    @Test
    fun `text asked for by a press must be long enough, whole or still`() {
        fun asked(vararg seen: String) = SettleDetector().run {
            offer(old, 0)
            settleNext(LineSorter.LONG)
            seen.mapIndexed { i, s -> offer(s, 340L * (i + 1)) }
        }
        assertEquals(listOf(true), asked(new.take(10)))
        assertEquals(listOf(false, true), asked(new.take(5), new.take(14)))
        assertEquals(listOf(false, true), asked("はい", "はい"))
        assertEquals(listOf(true), asked("はい。"))
        // Not wanted any more: waited on as ever.
        val d = SettleDetector()
        d.offer(old, 0)
        d.settleNext(LineSorter.LONG)
        d.settleAsEver()
        assertFalse(d.offer(new, 340))
        assertTrue(d.offer(new, 680))
    }

    @Test
    fun `only letters or an end after a row are more of it`() {
        assertTrue(SettleDetector.grew("ユイ\nそのとき彼女は", "ユイ\nそのとき彼女"))
        assertTrue(SettleDetector.grew("ユイ\nそのとき彼女は\nた", "ユイ\nそのとき彼女は"))
        assertFalse(SettleDetector.grew("ユイ\nそのとき彼女は▼", "ユイ\nそのとき彼女は"))
        assertTrue(SettleDetector.grew("ユイ\nそのとき彼女は。", "ユイ\nそのとき彼女は"))
        assertFalse(SettleDetector.grew("ユイ\nそのとき彼女", "ユイ\nそのとき彼女は"))
        assertFalse(SettleDetector.grew("ユイ\nでも、近づいたら", "ユイ\nそのとき彼女は"))
        assertFalse(SettleDetector.grew("そのとき", ""))
    }

    @Test
    fun `text read for a press began when it was first seen`() {
        val d = SettleDetector()
        d.offer(old, 0)
        assertFalse(d.offer(new.take(3), 1_000))
        d.settleNext(LineSorter.LONG)
        assertTrue(d.offer(new.take(12), 1_340))
        assertEquals(1_000, d.changeStartedMs)
        // A sentence seen typing and gone before it was read is still read, from the picture before.
        val gone = SettleDetector()
        gone.offer(old, 0)
        assertFalse(gone.offer("昨日の", 400))
        assertFalse(gone.offer("昨日の夜だ。", 800))
        gone.settleNext(LineSorter.LONG)
        assertTrue(gone.offer(new, 1_200))
        assertTrue(gone.missed)
        assertEquals(1_200, gone.changeStartedMs)
    }

    @Test
    fun `a screen seen still for a moment, by looks that come fast, is not yet one that was still`() {
        val press = LookupPress()
        press.looked(1_000, unread = false, same = false)
        for (at in 1_100L..1_400L step 100) press.looked(at, unread = false, same = true)
        // A cursor that begins to blink is no page turned.
        assertEquals(Answer.OPEN, press.press(1_500, lines = true, changedAt = 1_450))
        for (at in 1_500L..2_000L step 100) press.looked(at, unread = false, same = true)
        assertEquals(Answer.WAIT, press.press(2_100, lines = true, changedAt = 2_050))
    }
}
