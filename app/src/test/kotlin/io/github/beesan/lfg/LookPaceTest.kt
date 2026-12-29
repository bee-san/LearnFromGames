// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.core.LookPace
import io.github.beesan.lfg.core.ScreenshotLimit
import io.github.beesan.lfg.core.SettleDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the screen is looked at, by a clock of the test's own. */
class LookPaceTest {
    private val limit = ScreenshotLimit()
    private val pace = LookPace(limit)

    /** When the last look began and ended. */
    private var began = 0L
    private var ended = 0L

    /** When the next look is due. */
    private val next get() = pace.next(began, ended)

    /** One look at [at], whose work is over [work] ms later. */
    private fun look(at: Long, work: Long = 60, same: Boolean = false, news: Boolean = false) {
        began = at
        limit.asked(at)
        ended = at + work
        pace.looked(same, news)
    }

    /** Looks one after the other, each when it is due: from one to the next. */
    private fun gaps(count: Int, work: Long = 60, same: Boolean = false, news: Boolean = false) =
        List(count) { next.also { look(it, work, same, news) } }.zipWithNext { a, b -> b - a }

    /** A page read and then left alone until the long pause. */
    private fun rested(work: Long = 60) {
        look(1_000, work, news = true)
        gaps(LookPace.QUIET_AFTER, work, same = true)
        assertTrue(pace.resting)
    }

    @Test
    fun `while there is news the pause runs from picture to picture`() {
        look(1_000, news = true)
        assertEquals(List(9) { 340L }, gaps(10, work = 60, news = true))
        // However long the work took, as long as it leaves half of the time.
        assertEquals(List(9) { 340L }, gaps(10, work = 170, news = true))
        // More is not taken from the game than that, and the pause is never longer than it was.
        assertEquals(List(9) { 500L }, gaps(10, work = 250, news = true))
        assertEquals(List(9) { 1_350L }, gaps(10, work = 1_000, news = true))
    }

    @Test
    fun `nothing new costs no more than it did`() {
        // The same picture: 350 ms, and 700 once it has been so for a while, after the work as before.
        rested()
        assertEquals(List(9) { 760L }, gaps(10, same = true))
        // A picture that moves with the same text on it.
        look(next, news = true)
        assertFalse(pace.resting)
        assertEquals(List(LookPace.QUIET_AFTER - 1) { 340L } + List(10) { 410L }, gaps(LookPace.QUIET_AFTER + 10))
        assertFalse(pace.resting)
        // Text again.
        look(next, news = true)
        assertEquals(began + 340, next)
    }

    @Test
    fun `a line after the long pause keeps its opening sound and still waits to be read`() {
        rested()
        val detector = SettleDetector()
        detector.offer("前の行。", began)
        val seen = next
        assertFalse(detector.offer("こ", seen, afterRest = pace.resting))
        assertEquals(seen, detector.stillSinceMs)
        assertFalse(detector.offer("こんにちは。", seen + 340))
        assertTrue(detector.offer("こんにちは。", seen + 680))
        assertEquals(seen - 350, detector.changeStartedMs)
    }

    @Test
    fun `a turn that took no picture is followed by a pause`() {
        look(1_000, news = true)
        began = 1_340
        ended = 1_342
        assertEquals(1_692, next)
    }

    @Test
    fun `a button ends the long pause`() {
        rested()
        val due = next
        assertEquals(ended + 700, due)
        pace.button(ended + 200)
        assertEquals(ended + 200 + LookPace.TURN_MS, next)
        assertFalse(pace.resting)
        // The looks after it come fast, for a page that takes its time.
        look(next, same = true)
        assertEquals(List(9) { 340L }, gaps(10, same = true))
    }

    @Test
    fun `a button never puts a look off, nor asks for a picture too soon`() {
        rested()
        val due = next
        pace.button(due - 30)
        assertEquals(due, next)
        look(due, same = true)
        // Right after a look, the next picture is still the limit's.
        rested()
        pace.button(ended + 10)
        assertEquals(began + 340, next)
        // Buttons mashed do not put off the look the first of them asked for.
        rested()
        val first = ended + 400
        for (at in first..first + 90 step 30) {
            pace.button(at)
            assertEquals(first + LookPace.TURN_MS, next)
        }
    }

    @Test
    fun `a button over a picture that moves is given the same moment`() {
        look(1_000, news = true)
        gaps(LookPace.QUIET_AFTER + 5)
        // 350 ms after the work; a look in the very moment of the button would show the page before.
        assertEquals(ended + 350, next)
        pace.button(ended + 290)
        assertEquals(ended + 350, next)
        look(next)
        gaps(LookPace.QUIET_AFTER + 5)
        pace.button(ended + 200)
        assertEquals(ended + 200 + LookPace.TURN_MS, next)
        look(next)
        assertEquals(began + 340, next)
    }

    @Test
    fun `a button during a look makes the next one come fast`() {
        rested()
        began = next
        limit.asked(began)
        pace.button(began + 20)
        ended = began + 60
        pace.looked(unchanged = true, news = false)
        assertEquals(began + 340, next)
    }

    @Test
    fun `a change on a still screen ends the long pause at once`() {
        rested()
        assertFalse("something that keeps moving", pace.changed(ended + 300, stillMs = 900))
        assertTrue(pace.changed(ended + 400, stillMs = 20_000))
        assertEquals(ended + 400, next)
        // While looks come fast it brings none sooner.
        look(next, news = true)
        pace.changed(ended + 10, stillMs = 20_000)
        assertEquals(began + 340, next)
    }

    @Test
    fun `a page slower than the look its button brought is seen when the screen changes`() {
        rested()
        pace.button(ended + 200)
        // Screen capture says nothing has changed yet, so no picture is taken.
        began = next
        ended = began + 2
        pace.looked(unchanged = true, news = false)
        assertEquals(ended + 350, next)
        assertTrue(pace.changed(ended + 50, stillMs = 20_000))
        assertEquals(ended + 50, next)
    }

    @Test
    fun `something that moves now and then does not keep the looks fast`() {
        look(1_000, news = true)
        var woken = 0
        var looks = 0
        // Ten minutes on one page with something that moves every three seconds.
        var moved = 3_000L
        while (ended < 600_000) {
            if (moved < next) {
                if (pace.changed(moved, stillMs = 3_000)) woken++
                moved += 3_000
            } else {
                look(next, same = true)
                looks++
            }
        }
        assertEquals("after 1 s and 2 s of stillness, then not", 2, woken)
        assertTrue("$looks looks", looks < 600_000 / 760 * 1.1)
        // New text, and it is listened to again.
        look(next, news = true)
        gaps(LookPace.QUIET_AFTER, same = true)
        assertTrue(pace.changed(ended + 400, stillMs = 1_000))
    }

    @Test
    fun `a refused picture is asked for again soon and does not count`() {
        look(1_000, news = true)
        // Some other reading's picture was granted at 1290, which this one was not told of in time.
        began = 1_340
        limit.asked(1_341)
        limit.refused(1_345)
        ended = 1_346
        assertEquals(1_345 + ScreenshotLimit.RETRY_MS, next)
        assertTrue(limit.refusedSince(began))
        look(next, news = true)
        assertFalse(limit.refusedSince(began))
        assertEquals(began + 340, next)
        // A long pause is not started over by one either.
        rested()
        began = next
        limit.asked(began)
        limit.refused(began + 4)
        ended = began + 5
        assertEquals(began + 4 + ScreenshotLimit.RETRY_MS, next)
    }

    /** A look at a picture of screen capture. */
    private fun captured(at: Long, work: Long = 40, same: Boolean = false, news: Boolean = false, read: Boolean = false, settlesAt: Long = LookPace.NOT_SETTLING) {
        began = at
        pace.captured(at)
        ended = at + work
        pace.looked(same, news, read, settlesAt)
    }

    @Test
    fun `with screen capture new text is looked at every 100 ms, up to when it has held still`() {
        pace.capture = true
        captured(1_000, news = true, settlesAt = 1_400)
        val looks = ArrayList<Long>()
        while (looks.lastOrNull() != 1_400L) next.let { looks += it; captured(it, news = true, settlesAt = 1_400) }
        assertEquals(listOf(1_100L, 1_200L, 1_300L, 1_400L), looks)
        // Looks that take long leave as much time to the game, and the last still comes when it is due.
        captured(5_000, work = 150, news = true, settlesAt = 5_400)
        assertEquals(5_400, next)
        captured(6_000, work = 90, news = true, settlesAt = 6_400)
        assertEquals(6_180, next)
        // Read, there is no hurry: as with screenshots.
        captured(7_000, news = true, read = true)
        captured(next)
        assertEquals(began + 340, next)
    }

    @Test
    fun `a picture that never stops moving is not looked at fast for ever`() {
        pace.capture = true
        captured(1_000, news = true, read = true)
        val gaps = List(201) { next.also { captured(it, news = true, settlesAt = it + 400) } }.zipWithNext { a, b -> b - a }
        assertEquals(List(LookPace.HURRY_MOST - 1) { 100L }, gaps.take(LookPace.HURRY_MOST - 1))
        assertEquals(setOf(340L), gaps.drop(LookPace.HURRY_MOST - 1).toSet())
        assertFalse(pace.mayHurry)
        // Until text that held still has been read, or the screen stands still.
        captured(next, news = true, read = true)
        assertTrue(pace.mayHurry)
    }

    @Test
    fun `with screen capture a change is looked at at once, on a screen still for a moment`() {
        pace.capture = true
        captured(1_000, news = true)
        captured(next)
        assertFalse(pace.changed(began + 150, stillMs = 200))
        assertTrue(pace.changed(began + 160, stillMs = 400))
        assertEquals(began + 160, next)
        // A cursor that blinks twice a second brings one look, and then none.
        captured(next)
        assertFalse(pace.changed(began + 200, stillMs = 500))
        // But a page turned by a button is not taken for it.
        pace.button(began + 210)
        assertTrue(pace.changed(began + 230, stillMs = 20))
        assertEquals(began + 230, next)
    }

    @Test
    fun `a turn without a picture is never followed at once by another`() {
        pace.capture = true
        captured(1_000, news = true, settlesAt = 1_120)
        assertEquals(1_120, next)
        // The game closes just then: nothing is looked at, turn after turn.
        repeat(5) {
            began = next
            ended = began
            assertEquals(began + LookPace.PAUSE_MS, next)
        }
        // And a picture as late as the text was to have held still, that did not come to be looked at.
        captured(5_000, news = true, settlesAt = 5_120)
        began = next
        pace.captured(began)
        ended = began + 10
        assertEquals(began + LookPace.HURRY_MS, next)
    }

    @Test
    fun `whatever happens, there are no more than some ten looks a second`() {
        repeat(300) { seed ->
            val random = kotlin.random.Random(seed)
            val limit = ScreenshotLimit()
            val pace = LookPace(limit)
            var now = 10_000L
            val looks = ArrayList<Long>()
            repeat(400) {
                val began = now
                looks += began
                pace.capture = random.nextInt(20) != 0
                when (random.nextInt(4)) {
                    0 -> Unit
                    1 -> if (limit.soonest <= now) limit.asked(now)
                    else -> pace.captured(now)
                }
                now += random.nextLong(0, 60)
                if (random.nextInt(3) != 0) {
                    pace.looked(random.nextBoolean(), random.nextInt(4) != 0, random.nextInt(9) == 0, if (random.nextBoolean()) now + random.nextLong(-400, 400) else LookPace.NOT_SETTLING)
                }
                val ended = now
                now = maxOf(now, pace.next(began, ended))
            }
            // Two may be close together, when the text has just held still, but never a row of them.
            looks.windowed(20) { it.last() - it.first() }.forEach { assertTrue("seed $seed: 20 looks in $it ms", it >= 1_000) }
        }
    }

    @Test
    fun `without screen capture nothing is hurried`() {
        look(1_000, news = true)
        pace.looked(unchanged = false, news = true, settlesAt = 1_100)
        assertEquals(1_340, next)
        assertFalse(pace.mayHurry)
        assertFalse(pace.changed(1_500, stillMs = 900))
        // Screen capture stopped: screenshots again, at once.
        pace.capture = true
        captured(2_000, news = true)
        pace.capture = false
        assertEquals(2_340, next)
    }

    @Test
    fun `two readings share the limit, and neither starves`() {
        // The game's own reading and a region's, taking turns to ask whenever their pause is over: no two
        // pictures come within Android's limit, and both keep coming.
        val paces = listOf(LookPace(limit), LookPace(limit))
        val last = Array(2) { 0L to 0L }
        val asked = ArrayList<Pair<Long, Int>>()
        while (asked.size < 40) {
            val (at, who) = (0..1).map { paces[it].next(last[it].first, last[it].second) to it }.minWith(compareBy({ it.first }, { last[it.second].first }))
            limit.asked(at)
            asked += at to who
            last[who] = at to at + 60
            paces[who].looked(unchanged = false, news = true)
        }
        assertTrue(asked.zipWithNext { a, b -> b.first - a.first }.all { it > 333 })
        assertTrue((0..1).all { who -> asked.count { it.second == who } >= 15 })
    }
}
