// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.core.BatteryCheck
import io.github.beesan.lfg.core.BatteryMoment
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.ControllerTest
import io.github.beesan.lfg.core.ControllerTest.Step
import io.github.beesan.lfg.core.DeviceCheck
import io.github.beesan.lfg.core.DeviceCheck.Answer
import io.github.beesan.lfg.core.DeviceCheck.Outcome
import io.github.beesan.lfg.core.DeviceCheck.Part
import io.github.beesan.lfg.core.DeviceReport
import io.github.beesan.lfg.core.SoundCheck
import io.github.beesan.lfg.core.WindowCheck
import io.github.beesan.lfg.core.WindowCheck.Drawn
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceCheckTest {
    private fun result(vararg answers: Pair<Part, Answer>, note: String = "") = DeviceCheck.Result(mapOf(*answers), note)

    // ── outcomes and the report ──────────────────────────────────────────────

    @Test
    fun `a check passes only when all its parts have`() {
        val check = DeviceCheck.OVERLAYS
        assertEquals(Outcome.NOT_RUN, check.outcome(null))
        val half = result(Part.WINDOWS to Answer(true))
        assertEquals(Outcome.NOT_RUN, check.outcome(half))
        assertTrue(check.unfinished(half))
        assertEquals(Outcome.PASS, check.outcome(result(Part.WINDOWS to Answer(true), Part.WINDOWS_SEEN to Answer(true))))
    }

    @Test
    fun `one failed part fails the check, whatever is still to do`() {
        assertEquals(Outcome.FAIL, DeviceCheck.OVERLAYS.outcome(result(Part.WINDOWS to Answer(false))))
        assertEquals(Outcome.FAIL, DeviceCheck.OVERLAYS.outcome(result(Part.WINDOWS to Answer(true), Part.WINDOWS_SEEN to Answer(false))))
        assertFalse(DeviceCheck.OVERLAYS.unfinished(result(Part.WINDOWS to Answer(false))))
    }

    @Test
    fun `a part belongs to one check`() {
        val parts = DeviceCheck.entries.flatMap { it.parts }
        assertEquals(parts.size, parts.toSet().size)
        assertEquals(Part.entries.toSet(), parts.toSet())
    }

    @Test
    fun `the report names every check, with numbers and notes`() {
        val text = DeviceReport.text(
            listOf("Device" to "AYN Thor", "Build" to "ayn/thor:13"),
            mapOf(
                DeviceCheck.DISPLAYS to result(Part.SCREENS to Answer(true, listOf("Screen 0: 1920 x 1080", "Screen 4: 1240 x 1080"))),
                DeviceCheck.ANKI to result(Part.ANKI to Answer(false, listOf("Adding the card: no answer in 60 s")), note = " It asked for storage \n"),
                DeviceCheck.READING to result(Part.READER to Answer(true, listOf("one\ntwo\n"))),
            ),
        )
        assertTrue(text, text.startsWith("LFG device check\n\nDevice: AYN Thor\nBuild: ayn/thor:13\n\n1 pass, 1 fail, 8 not run of 10 checks\n"))
        for (check in DeviceCheck.entries) assertTrue(check.title, "\n${check.title}: " in text && check.question in text)
        assertTrue(text, "\nScreens: PASS\n" in text)
        assertTrue(text, "    Screen 4: 1240 x 1080\n" in text)
        assertTrue(text, "\nAnkiDroid after a force stop: FAIL\n" in text)
        assertTrue(text, "  Note: It asked for storage\n" in text)
        // Each line of a longer answer keeps to its place, and what is still to do is said.
        assertTrue(text, "\nReading speed: NOT RUN (not finished)\n" in text)
        assertTrue(text, "  Reader and screenshots: pass\n    one\n    two\n  Reading speed test: not run\n" in text)
    }

    @Test
    fun `results come back from their file as they were`() {
        val kept = mapOf(DeviceCheck.BATTERY to result(Part.READING_ON to Answer(null, listOf("a"), mapOf("mAhPerHour" to 1.5)), note = "warm"))
        assertEquals(kept, Json.decodeFromString<Map<DeviceCheck, DeviceCheck.Result>>(Json.encodeToString(kept)))
    }

    // ── the controller ───────────────────────────────────────────────────────

    /** A press at [at] that LFG hears, and that comes to the game's screen when [comes]. */
    private fun ControllerTest.press(at: Long, comes: Boolean) {
        heard(at)
        if (comes) got(at + 5)
        tick(at + 2_000)
    }

    @Test
    fun `a controller that stays passes after three touches`() {
        val test = ControllerTest()
        test.press(0, comes = true)
        for (i in 1..3) {
            assertEquals(Step.TOUCH_OTHER, test.step)
            assertEquals(i, test.round)
            test.touchedOther(i * 10_000L)
            assertEquals(Step.PRESS_AGAIN, test.step)
            test.press(i * 10_000L + 800, comes = true)
        }
        assertEquals(Step.DONE, test.step)
        assertEquals(true, test.answer().ok)
        assertEquals("The game's screen kept the controller after 3 of 3 touches", test.answer().lines.first())
        assertEquals("Touch 1: a press 805 ms later reached the game's screen", test.answer().lines[1])
    }

    @Test
    fun `a press that goes elsewhere after a touch is a failure, and the page is touched before the next`() {
        val test = ControllerTest()
        test.press(0, comes = true)
        test.touchedOther(10_000)
        test.focus(false)
        test.press(10_500, comes = false)
        assertEquals(Step.TOUCH_HERE, test.step)
        test.touchedHere()
        test.press(15_000, comes = true)
        assertEquals(2, test.round)
        assertEquals(Step.TOUCH_OTHER, test.step)
        val answer = test.answer()
        assertEquals(false, answer.ok)
        assertEquals("The game's screen kept the controller after 0 of 1 touches", answer.lines[0])
        assertEquals("Touch 1: a press 500 ms later did not reach the game's screen, whose window had lost focus", answer.lines[1])
        assertEquals("Stopped before the end", answer.lines.last())
    }

    @Test
    fun `a press gone astray before any touch is not held against the touch`() {
        val test = ControllerTest(rounds = 1)
        test.press(0, comes = false)
        assertEquals(Step.TOUCH_HERE, test.step)
        test.touchedHere()
        test.press(5_000, comes = true)
        test.touchedOther(8_000)
        test.press(9_000, comes = true)
        assertEquals(true, test.answer().ok)
        assertTrue(test.answer().lines.last().startsWith("Before a touch, presses went elsewhere 1 time"))
    }

    @Test
    fun `stopped before anything went wrong, it was not run`() {
        val test = ControllerTest()
        test.press(0, comes = true)
        assertNull(test.answer().ok)
        // A touch of the lines out of turn is no step.
        val fresh = ControllerTest()
        fresh.touchedOther(5)
        assertEquals(Step.PRESS_FIRST, fresh.step)
    }

    // ── windows ──────────────────────────────────────────────────────────────

    private val strip = Drawn("tap strip", Box(100, 800, 900, 860))
    private val entry = Drawn("entry", Box(200, 300, 700, 780))

    @Test
    fun `windows where they should be, a pixel or two off, are right`() {
        val seen = listOf(Box(200, 300, 700, 781), Box(101, 799, 900, 861), Box(0, 0, 1, 1))
        assertTrue(WindowCheck.compare(listOf(strip, entry), seen, emptyList()).none)
    }

    @Test
    fun `a window not there is missing and one left there is stuck`() {
        val old = Box(300, 100, 1000, 160)
        val difference = WindowCheck.compare(listOf(strip, entry), listOf(entry.box, old), emptyList())
        assertEquals(listOf(strip), difference.missing)
        assertEquals(listOf(old), difference.stuck)
    }

    @Test
    fun `another app's window is not ours, and one under our own is not missed`() {
        val theirs = Box(0, 0, 60, 60)
        val whole = Drawn("lookup window", Box(0, 0, 1920, 1080))
        assertTrue(WindowCheck.compare(listOf(whole, strip), listOf(whole.box, theirs), listOf(theirs)).none)
        // Two of theirs alike where there was one: the second is new.
        assertEquals(listOf(theirs), WindowCheck.compare(emptyList(), listOf(theirs, theirs), listOf(theirs)).stuck)
    }

    @Test
    fun `the share of a picture that changed`() {
        val before = IntArray(100 * 100) { 0xFF101820.toInt() }
        val after = before.copyOf()
        for (y in 0 until 50) for (x in 0 until 100) after[y * 100 + x] = 0xFFE05090.toInt()
        assertEquals(0.5, WindowCheck.changed(before, after, 100, Box(0, 0, 100, 100)), 0.001)
        assertEquals(1.0, WindowCheck.changed(before, after, 100, Box(10, 10, 40, 40)), 0.0)
        assertEquals(0.0, WindowCheck.changed(before, after, 100, Box(0, 50, 100, 100)), 0.0)
        // A shade nobody would see is no change.
        assertEquals(0.0, WindowCheck.changed(before, IntArray(100 * 100) { 0xFF121A22.toInt() }, 100, Box(0, 0, 100, 100)), 0.0)
        assertEquals(0.0, WindowCheck.changed(before, after, 100, Box(5, 5, 5, 5)), 0.0)
    }

    // ── the battery ──────────────────────────────────────────────────────────

    private val quarter = 15 * 60_000L

    private fun play(usedUah: Long?, hot: Double, plugged: Boolean = false, playing: Int = 60, ms: Long = quarter, cpu: Double = 0.1) = (0..60).map { i ->
        BatteryMoment(
            atMs = 1_000 + ms * i / 60, chargeUah = usedUah?.let { 4_000_000 - it * i / 60 }, percent = 80.0 - i / 30.0, tempC = 30 + (hot - 30) * i / 60, plugged = plugged && i == 30,
            gameInFront = i <= playing, screenOn = true, thermal = if (i == 60) 1 else 0, cpuMs = (ms * i / 60 * cpu).toLong(),
        )
    }

    @Test
    fun `a session gives what it cost an hour`() {
        val answer = BatteryCheck.session(play(200_000, 38.0), quarter)
        assertEquals(true, answer.ok)
        assertEquals(
            listOf(
                "15.0 min, a game in front for 100% of it", "Battery: 200.0 mAh used, 800.0 mAh an hour", "Battery: 80.0% to 78.0%, 8.0% an hour",
                "Temperature: 30.0 °C to 38.0 °C, 38.0 °C at most", "LFG's processor time: 10.0% of one core", "Android's heat level: light at most",
            ),
            answer.lines,
        )
    }

    @Test
    fun `a session on the charger, cut short or not played says nothing`() {
        assertNull(BatteryCheck.session(play(200_000, 38.0, plugged = true), quarter).ok)
        assertNull(BatteryCheck.session(play(200_000, 38.0, ms = 5 * 60_000L), quarter).ok)
        assertNull(BatteryCheck.session(play(200_000, 38.0, playing = 20), quarter).ok)
        assertNull(BatteryCheck.session(emptyList(), quarter).ok)
    }

    @Test
    fun `reading costs the difference of the two sessions`() {
        val on = BatteryCheck.session(play(200_000, 38.0), quarter)
        val off = BatteryCheck.session(play(150_000, 39.5), quarter)
        assertEquals(listOf("Reading costs: +200.0 mAh an hour, +0.0% an hour, −1.5 °C at the hottest"), BatteryCheck.difference(on, off))
        assertEquals(emptyList<String>(), BatteryCheck.difference(on, null))
        assertEquals(emptyList<String>(), BatteryCheck.difference(on, Answer(null)))
        // A device that does not count its charge still says its percentage.
        val uncounted = BatteryCheck.session(play(null, 38.0), quarter)
        assertEquals(true, uncounted.ok)
        assertFalse(uncounted.lines.any { "mAh" in it })
        assertEquals(listOf("Reading costs: +0.0% an hour, +0.0 °C at the hottest"), BatteryCheck.difference(uncounted, on))
    }

    // ── sound ────────────────────────────────────────────────────────────────

    @Test
    fun `silence is told from sound`() {
        assertTrue(SoundCheck.level(ShortArray(44_100), 44_100).silent)
        assertTrue(SoundCheck.level(ShortArray(44_100) { (it % 3 - 1).toShort() }, 44_100).silent)
        assertTrue(SoundCheck.level(ShortArray(0), 44_100).silent)
        // Half a second of a tone in five: a tenth of it.
        val some = SoundCheck.level(ShortArray(44_100 * 5) { if (it < 22_050) (8_000 * kotlin.math.sin(it / 20.0)).toInt().toShort() else 0 }, 44_100)
        assertFalse(some.silent)
        assertEquals(0.1, some.heard, 0.001)
        // A square wave at full height is as loud as there is.
        assertEquals(0.0, SoundCheck.level(ShortArray(44_100) { if (it / 50 % 2 == 0) 32_767 else -32_767 }, 44_100).loudness, 0.01)
    }
}
