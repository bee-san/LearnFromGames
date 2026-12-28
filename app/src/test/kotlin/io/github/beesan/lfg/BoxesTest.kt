// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.anki.AnkiBridge
import io.github.beesan.lfg.anki.CardMaker
import io.github.beesan.lfg.core.EntryLook
import io.github.beesan.lfg.core.EntryStyle
import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.data.LineStore
import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.dict.Glossary
import io.github.beesan.lfg.lookup.Heard
import io.github.beesan.lfg.lookup.LookupController
import io.github.beesan.lfg.lookup.LookupLine
import io.github.beesan.lfg.lookup.SensePicks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The boxes (`<details>`) in a definition, opened with the controller: L2 and R2 stop at them, A opens and closes them. */
class BoxesTest {
    private fun box(name: String, vararg inside: String, open: Boolean = false) =
        """{"tag":"details",${if (open) "\"open\":true," else ""}"content":[{"tag":"summary","content":"$name"},${(inside.toList() + "\"$name's text\"").joinToString(",")}]}"""

    private fun rich(vararg content: String) = """[{"type":"structured-content","content":["a meaning",${content.joinToString(",")}]}]"""

    // 0 Photo, 1 Kanji (2 Readings (3 Rare), 4 Words), 5 Source; then the second dictionary's 6 Notes, open, with 7 More in it.
    private val entry = Entry(
        expression = "灯台", reading = "とうだい", matched = "灯台",
        glossaries = listOf(
            Glossary("Lamps", rich(box("Photo"), box("Kanji", box("Readings", box("Rare")), box("Words")))),
            Glossary("Towers", """["lighthouse"]"""),
            Glossary("Lamps", rich(box("Source"))),
            Glossary("Towers", rich(box("Notes", box("More"), open = true))),
        ),
    )

    private fun name(dictionary: String) = SensePicks.Stop.Name(dictionary)
    private fun sense(place: Int) = SensePicks.Stop.Sense(place)
    private fun at(box: Int) = SensePicks.Stop.Box(box)

    @Test
    fun aClosedBoxIsOneStopAndAnOpenOneHasTheBoxesInItAfterIt() {
        val closed = listOf(name("Lamps"), sense(0), at(0), at(1), sense(2), at(5), name("Towers"), sense(1), sense(3), at(6), at(7))
        assertEquals(closed, SensePicks.stops(entry))
        // One opened by hand: the boxes straight in it, not what is in those.
        val kanji = listOf(name("Lamps"), sense(0), at(0), at(1), at(2), at(4), sense(2), at(5), name("Towers"), sense(1), sense(3), at(6), at(7))
        assertEquals(kanji, SensePicks.stops(entry, turned = mapOf(1 to true)))
        assertEquals(kanji.take(5) + at(3) + kanji.drop(5), SensePicks.stops(entry, turned = mapOf(1 to true, 2 to true)))
        // Open in a closed one: out of sight with it.
        assertEquals(closed, SensePicks.stops(entry, turned = mapOf(2 to true)))
        // One its dictionary has open, closed by hand.
        assertEquals(closed.dropLast(1), SensePicks.stops(entry, turned = mapOf(6 to false)))
        // A dictionary folded away is still its name alone.
        assertEquals(listOf(name("Lamps")) + closed.drop(6), SensePicks.stops(entry, setOf("Lamps"), mapOf(1 to true)))
    }

    @Test
    fun thePageAndTheControllerCountTheSameBoxes() {
        val html = EntryHtml.listBody(listOf(Entry(expression = "光"), entry)) { false }
        // Each box as it is written, with its summary: the number on it is its place in boxes().
        val written = Regex("""<details class="gloss-sc-details"( open)? data-b="1:(\d+)"( data-o)?><summary class="gloss-sc-summary">([^<]+)</summary>""").findAll(html).toList()
        assertEquals(listOf("Photo", "Kanji", "Readings", "Rare", "Words", "Source", "Notes", "More"), written.map { it.groupValues[4] })
        val boxes = EntryHtml.boxes(entry)
        assertEquals(boxes.indices.toList(), written.map { it.groupValues[2].toInt() })
        assertEquals(boxes.map { it.open }, written.map { it.groupValues[1].isNotEmpty() })
        assertEquals(boxes.map { it.open }, written.map { it.groupValues[3].isNotEmpty() })
        assertEquals(listOf(null, null, 1, 2, 1, null, null, 6), boxes.map { it.within })
        assertEquals(listOf(0, 0, 0, 0, 0, 2, 3, 3), boxes.map { it.place })
        // A page of one entry has no controller, and its boxes no numbers.
        assertFalse(EntryHtml.page(entry, emptyList()).contains("data-b="))
    }

    @Test
    fun thePageIsToldWhichBoxIsMarkedAndWhichAreOpen() {
        assertEquals("""lfgAt(0,null,-1,3,"B");""", EntryHtml.atScript(0, null, emptySet(), box = 3, key = "B"))
        assertEquals("lfgBoxes({\"0:1\":true,\"2:6\":false});", EntryHtml.boxScript(mapOf(0 to mapOf(1 to true), 2 to mapOf(6 to false))))
        assertEquals("lfgBoxes({});", EntryHtml.boxScript(emptyMap()))
    }

    @Test
    fun theButtonOnTheMarkedBoxIsOutsideTheDictionary() {
        // In the box, a dictionary that hides what leaves its boxes (`overflow: hidden`) cut it off.
        val head = EntryHtml.listHead(emptyList(), EntryStyle(EntryLook.CARDS, Palette.of(Palette.PINK, Palette.THEME_DARK, systemDark = true)))
        assertTrue(head.contains("c.id='lfg-here'"))
        assertTrue(head.contains("document.body.appendChild(c)"))
        assertFalse(head.contains("t.appendChild(c)"))
    }

    private val asked = ArrayList<Heard>()
    private val folded = HashSet<String>()

    /** One that was never set up: the controller is given it, and nothing here gets as far as asking it. */
    private inline fun <reified T> unused(): T {
        val unsafe = Class.forName("sun.misc.Unsafe")
        val it = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.getMethod("allocateInstance", Class::class.java).invoke(it, T::class.java) as T
    }

    private fun controller(vararg entries: Entry) = LookupController(
        CoroutineScope(Dispatchers.Unconfined), { _, _ -> entries.toList() }, unused<CardMaker>(), unused<AnkiBridge>(), unused<LineStore>(),
        heard = { asked += it }, folded = { folded }, fold = { dictionary, away -> if (away) folded += dictionary else folded -= dictionary },
    ).apply {
        setLines(listOf(LookupLine("灯台がある", null, null, "G")))
        select(0, 0)
        assertEquals(entries.toList(), state.value.entries)
    }

    private val LookupController.on get() = state.value.stop

    /** How many cards the A button has asked for. */
    private val cards get() = asked.count { it == Heard.CARD_ASKED }

    @Test
    fun aOpensAndClosesTheBoxItIsOnAndPicksNoMeaning() {
        val pad = controller(entry)
        repeat(4) { pad.stepSense(+1) }
        assertEquals(at(1), pad.on)
        assertEquals(1, pad.state.value.onBox)
        assertEquals(emptySet<Int>(), pad.state.value.picked[0])
        pad.press()
        assertEquals(mapOf(0 to mapOf(1 to true)), pad.state.value.turned)
        assertEquals("it stays on the box", at(1), pad.on)
        // In it, a box at a time, and out at the other end.
        pad.stepSense(+1)
        assertEquals(at(2), pad.on)
        pad.stepSense(+1)
        assertEquals(at(4), pad.on)
        pad.stepSense(+1)
        assertNull(pad.on)
        assertEquals(setOf(2), pad.state.value.picked[0])
        repeat(3) { pad.stepSense(-1) }
        assertEquals(at(1), pad.on)
        pad.press()
        assertEquals(mapOf(0 to mapOf(1 to false)), pad.state.value.turned)
        pad.stepSense(+1)
        assertEquals(setOf(2), pad.state.value.picked[0])
        assertEquals("no card was asked for on a box", 0, cards)
    }

    @Test
    fun aOffABoxAddsTheCardOrFoldsTheDictionary() {
        // Nothing stepped to.
        controller(entry).press()
        assertEquals(1, cards)
        // On a meaning.
        controller(entry).run { stepSense(+1); stepSense(+1); assertEquals(setOf(0), state.value.picked[0]); press() }
        assertEquals(2, cards)
        // Past the last stop, a box: on nothing again.
        controller(entry).run { stepSense(-1); assertEquals(at(7), on); stepSense(+1); assertNull(on); press() }
        assertEquals(3, cards)
        // On a dictionary's name.
        controller(entry).run { stepSense(+1); press(); assertEquals(name("Lamps"), on) }
        assertEquals(setOf("Lamps"), folded)
        assertEquals(3, cards)
    }

    @Test
    fun aBoxOutOfSightIsNotOpened() {
        val pad = controller(entry)
        repeat(3) { pad.stepSense(+1) }
        assertEquals(at(0), pad.on)
        // Its dictionary's name tapped: the box went with it, and A is the card button's again.
        folded += "Lamps"
        pad.press()
        assertEquals(emptyMap<Int, Map<Int, Boolean>>(), pad.state.value.turned)
        assertEquals(1, cards)
    }

    @Test
    fun aTapOpensABoxForTheControllerToo() {
        val pad = controller(entry, entry.copy(reading = "ひだい"))
        pad.turnBox(SensePicks.link(0, 1), open = true)
        assertNull("a tap is not a stop", pad.on)
        pad.turnBox(SensePicks.link(0, 2), open = true)
        repeat(6) { pad.stepSense(+1) }
        assertEquals(at(3), pad.on)
        // The box round it tapped closed: the pad is on that one, not on something out of sight.
        pad.turnBox(SensePicks.link(0, 1), open = false)
        assertEquals(at(1), pad.on)
        pad.press()
        assertEquals(mapOf(1 to true, 2 to true), pad.state.value.turned[0])
        // The other entry's boxes are its own, and this one's are as they were left.
        pad.nextEntry()
        assertNull(pad.on)
        pad.stepSense(-1)
        pad.press()
        assertEquals(mapOf(7 to true), pad.state.value.turned[1])
        pad.previousEntry()
        assertEquals(mapOf(1 to true, 2 to true), pad.state.value.turned[0])
        // No such box, and no such entry.
        pad.turnBox(SensePicks.link(0, 99), open = true)
        pad.turnBox(SensePicks.link(9, 0), open = true)
        assertEquals(setOf(0, 1), pad.state.value.turned.keys)
        // Another word: its boxes start as its dictionaries have them.
        pad.clear()
        pad.select(0, 0)
        assertEquals(emptyMap<Int, Map<Int, Boolean>>(), pad.state.value.turned)
        assertNull(pad.on)
    }

    @Test
    fun aHeldButtonStaysOnTheLastStop() {
        val pad = controller(entry)
        var steps = 0
        while (pad.stepSense(+1, held = true)) steps++
        assertEquals(SensePicks.stops(entry).size, steps)
        assertEquals(at(7), pad.on)
        // Pressed there, it goes past it, as before.
        assertTrue(pad.stepSense(+1))
        assertNull(pad.on)
        while (pad.stepSense(-1, held = true)) steps--
        assertEquals(0, steps)
        assertEquals(name("Lamps"), pad.on)
    }
}
