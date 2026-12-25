// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.capture.LineKind
import io.github.beesan.lfg.capture.ReadingSpeed
import io.github.beesan.lfg.capture.SpeedRecorder
import io.github.beesan.lfg.capture.SpeedResult
import io.github.beesan.lfg.capture.TestLine
import io.github.beesan.lfg.capture.sameLetters
import io.github.beesan.lfg.core.Perf
import io.github.beesan.lfg.core.SettleDetector
import io.github.beesan.lfg.core.Spread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingSpeedTest {
    private var nowMs = 0L
    private val recorder = SpeedRecorder("lfg") { nowMs * 1_000_000 }

    private fun at(ms: Long, what: SpeedRecorder.() -> Unit) {
        nowMs = ms
        recorder.what()
    }

    private val first = TestLine(LineKind.ENDED, "これから読む速さを計ります。")
    private val open = TestLine(LineKind.OPEN, "窓を開けると冷たい風が部屋に入ってきた")
    private val typed = TestLine(LineKind.TYPED, "森の奥へ進むほど道は細くなり、鳥の声も聞こえなくなった。")

    /** A line shown at [from], whole at [whole], seen and read on the look at [look]. */
    private fun readAt(line: TestLine, from: Long, whole: Long, look: Long, text: String = line.text) {
        at(from) { showing(line) }
        recorder.whole(whole * 1_000_000)
        at(look) { look() }
        at(look + 20) { saw(text) }
        at(look + 21) { settled() }
        at(look + 23) { readFrom() }
        at(look + 63) { readTo() }
        at(look + 73) { published(text) }
        at(look + 80) { placed(text) }
    }

    @Test
    fun `median, 95th percentile and worst`() {
        assertNull(Spread.of(emptyList()))
        assertEquals(Spread(1, 7.0, 7.0, 7.0), Spread.of(listOf(7.0)))
        assertEquals(Spread(4, 2.5, 4.0, 4.0), Spread.of(listOf(4.0, 1.0, 3.0, 2.0)))
        // Of nineteen the 95th percentile is the worst; of twenty and more it is not.
        assertEquals(Spread(19, 10.0, 19.0, 19.0), Spread.of((1..19).map { it.toDouble() }))
        assertEquals(Spread(20, 10.5, 19.0, 20.0), Spread.of((1..20).map { it.toDouble() }))
        assertEquals(Spread(100, 50.5, 95.0, 100.0), Spread.of((100 downTo 1).map { it.toDouble() }))
        assertEquals("2.5 / 4.0 / 4.0", Spread.of(listOf(4.0, 1.0, 3.0, 2.0))!!.text(1))
    }

    @Test
    fun `perf keeps every time only while asked`() {
        val samples = Perf.Samples()
        Perf.add("a test's step", 9_000_000)
        Perf.samples = samples
        try {
            for (ms in listOf(5L, 1L, 3L)) Perf.add("a test's step", ms * 1_000_000)
        } finally {
            Perf.samples = null
        }
        Perf.add("a test's step", 9_000_000)
        assertEquals(Spread(3, 3.0, 5.0, 5.0), samples.spread("a test's step"))
        assertNull(samples.spread("another"))
        // The log's line is as it was: every time counts there.
        assertTrue(Perf.report().contains("a test's step 5x 5.4ms (max 9.0)"))
    }

    @Test
    fun `a line is timed from being whole to its words being there, step by step`() {
        readAt(first, 0, 10, 100)
        at(1000) { showing(open) }
        recorder.whole(1010L * 1_000_000)
        // Taken as the line was drawn, and shows the line before.
        at(1012) { look() }
        at(1030) { saw("これから読む速さを計ります") }
        // The first look at it: new, and waited on to hold still. The probe slips by a character.
        at(1300) { look() }
        at(1320) { saw("窓を開けると冷たい凪が部屋に入ってきた") }
        assertFalse(recorder.done())
        at(1710) { look() }
        at(1730) { saw(open.text) }
        at(1731) { settled() }
        at(1733) { readFrom() }
        at(1773) { readTo() }
        at(1790) { published(open.text) }
        assertFalse(recorder.done())
        at(1800) { placed(open.text) }
        assertTrue(recorder.done())
        at(1850) { marked() }
        // Drawn again later: the first time counts.
        at(1900) { placed(open.text); marked() }

        val time = recorder.times().single()
        assertEquals(LineKind.OPEN, time.kind)
        assertEquals(listOf(290.0, 431.0, 2.0, 40.0, 17.0, 10.0, 50.0), listOf(time.seen, time.settled, time.readFrom, time.readTo, time.published, time.placed, time.marks))
        assertEquals(790.0, time.total, 0.0)
        assertEquals(0, recorder.missed())
        assertEquals(0, recorder.early())
    }

    @Test
    fun `a line read half typed is early, and is timed by the reading that has it all`() {
        readAt(first, 0, 10, 100)
        at(1000) { showing(typed) }
        val half = typed.text.take(15)
        at(1500) { look() }
        at(1520) { saw(half); settled(); readFrom(); readTo(); published(half) }
        at(1530) { placed(half) }
        recorder.whole(2000L * 1_000_000)
        assertFalse(recorder.done())
        at(2400) { look() }
        at(2420) { saw(typed.text); settled(); readFrom(); readTo(); published(typed.text) }
        at(2430) { placed(typed.text) }
        assertEquals(430.0, recorder.times().single().total, 0.0)
        assertEquals(1, recorder.early())
        assertEquals(0, recorder.missed())
    }

    @Test
    fun `the line before read once more is not this one read early, and a line not read is missed`() {
        readAt(first, 0, 10, 100)
        at(1000) { showing(typed) }
        at(1005) { look() }
        at(1020) { saw(first.text); settled(); readFrom(); readTo(); published(first.text) }
        recorder.whole(2000L * 1_000_000)
        readAt(open, 9000, 9010, 9100)
        assertEquals(0, recorder.early())
        assertEquals(1, recorder.missed())
        assertEquals(listOf(LineKind.OPEN), recorder.times().map { it.kind })
    }

    @Test
    fun `the report says what was measured, and holds none of the lines`() {
        readAt(first, 0, 10, 100)
        val before = recorder.counts()
        readAt(open, 1000, 1010, 1310)
        readAt(typed, 3000, 4000, 4200)
        at(5000) { quiet(); refused() }
        val samples = Perf.Samples().apply { add("read", 40_000_000); add("read", 44_000_000) }
        val result = SpeedResult.of(recorder, samples, listOf("Measured on a desk"), recorder.counts() - before, wallMs = 4000, cpuMs = 1000)
        assertEquals(listOf(LineKind.OPEN.title, LineKind.TYPED.title, "All lines"), result.rows.map { it.title })
        assertEquals(listOf(380.0, 280.0, 330.0), result.rows.map { it.spread.median })
        assertEquals(0, result.missed)
        for (line in listOf(
            "Measured on a desk", "  Whole line with no 。: 380 / 380 / 380 (1)", "    read finished: 40.0 / 40.0 / 40.0", "  read (ScreenAI reading): 42.0 / 44.0 / 44.0 (2)",
            "Looks: 4 in 4 s, one every 1000 ms; 1 quiet (no picture needed), 1 refused by Android", "Processor time LFG used: 1.0 s, 25.0% of one core, the test's page included",
            "Lines never read whole: 0. Lines read before they were whole: 0.",
        )) assertTrue("$line\nin\n${result.text}", line in result.text.lines())
        assertFalse(open.text in result.text)
    }

    @Test
    fun `the lines are of the kinds they say`() {
        val lines = ReadingSpeed.LINES
        assertEquals(mapOf(LineKind.ENDED to 6, LineKind.OPEN to 6, LineKind.TYPED to 5, LineKind.RESTED to 4), lines.groupingBy { it.kind }.eachCount())
        for (line in lines + ReadingSpeed.FIRST) {
            val ends = line.kind == LineKind.ENDED || line.kind == LineKind.TYPED
            assertEquals(line.text, ends, SettleDetector.ended(line.text, ""))
            // Typed out, no part of it looks like its end.
            assertFalse(line.text, "。" in line.text.dropLast(1))
        }
        // Long enough that LFG sees it growing: two looks at the least, which come up to 0.45 s apart.
        for (line in lines.filter { it.kind == LineKind.TYPED }) assertTrue(line.text, line.text.length * 35 >= 900)
        // No two are taken for each other.
        for (a in lines) for (b in lines) if (a !== b) assertFalse(sameLetters(a.text, b.text))
    }
}
