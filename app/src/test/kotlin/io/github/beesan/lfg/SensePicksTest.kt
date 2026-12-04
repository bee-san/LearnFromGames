package io.github.beesan.lfg

import io.github.beesan.lfg.anki.CardContent
import io.github.beesan.lfg.anki.DictionarySenses
import io.github.beesan.lfg.anki.Family
import io.github.beesan.lfg.anki.NoteTypes
import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.dict.Glossary
import io.github.beesan.lfg.lookup.SensePicks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Senses picked in an entry before the card: Yomitan's {selected-glossary}. */
class SensePicksTest {
    private val entry = Entry(
        expression = "光", reading = "ひかり",
        glossaries = listOf(
            Glossary("JMdict", "[\"光\",\"ひかり\"]", definitionTags = "forms"),
            Glossary("JMdict", "[\"light\"]"),
            Glossary("JMdict", "[\"hope\"]"),
            Glossary(Entry.MY_NOTES, "[\"my note\"]"),
            Glossary("大辞林", "[\"光ること\"]"),
        ),
    )

    @Test
    fun onlyMeaningsArePickedAndThePadStepsOneAtATime() {
        assertEquals(listOf(1, 2, 4), SensePicks.choosable(entry))
        val all = SensePicks.choosable(entry)
        assertEquals(setOf(1), SensePicks.step(all, emptySet(), +1))
        assertEquals(setOf(2), SensePicks.step(all, setOf(1), +1))
        assertEquals(setOf(4), SensePicks.step(all, emptySet(), -1))
        // Past either end, nothing is picked.
        assertEquals(emptySet<Int>(), SensePicks.step(all, setOf(4), +1))
        assertEquals(emptySet<Int>(), SensePicks.step(all, setOf(1), -1))
        assertEquals(setOf(1, 4), SensePicks.toggle(setOf(1), 4))
        assertEquals(setOf(4), SensePicks.toggle(setOf(1, 4), 1))
        assertEquals(listOf("light", "光ること"), SensePicks.senses(entry, setOf(4, 1)))
        val link = SensePicks.link(3, 4)
        assertEquals(3, SensePicks.entryOf(link))
        assertEquals(4, SensePicks.placeOf(link))
    }

    @Test
    fun theListMarksMeaningsAsTappable() {
        val html = EntryHtml.listBody(listOf(entry)) { false }
        assertTrue(html.contains("data-e=\"0\" data-g=\"2\" onclick=\"lfgPick(this)\""))
        assertTrue(!html.contains("data-g=\"0\"") && !html.contains("data-g=\"3\""))
        assertEquals("lfgPicked([\"0:1\",\"2:4\"]);", EntryHtml.pickedScript(mapOf(0 to setOf(1), 2 to setOf(4))))
    }

    @Test
    fun whatIsPickedIsTheDefinitionAndTheWholeEntryTheGlossary() {
        val fields = listOf("Expression", "ExpressionReading", "Sentence", "MainDefinition", "Glossary")
        val dictionaries = listOf(DictionarySenses("JMdict", listOf("light", "hope"), "bi"), DictionarySenses("大辞林", listOf("光ること")))
        val content = CardContent(
            expression = "光", reading = "ひかり", sentence = "光", spanStart = 0, spanEnd = 1,
            senses = dictionaries.flatMap { it.senses }, gameName = "G", dictionaries = dictionaries, selected = listOf("hope"),
        )
        val values = fields.zip(NoteTypes.fill(Family.LAPIS, fields, content).toList()).toMap()
        assertEquals("hope", values["MainDefinition"])
        assertEquals("<ol><li>light</li><li>hope</li><li>光ること</li></ol>", values["Glossary"])
        // Nothing picked: as it was.
        val unpicked = fields.zip(NoteTypes.fill(Family.LAPIS, fields, content.copy(selected = emptyList())).toList()).toMap()
        assertEquals("<ol><li>light</li><li>hope</li></ol>", unpicked["MainDefinition"])
    }

    @Test
    fun xStepsThroughEachKanjiOfTheHeadwordOnce() {
        val of = SensePicks.kanjiOf("見る見物")
        assertEquals(listOf("見".codePointAt(0), "物".codePointAt(0)), of)
        assertEquals(emptyList<Int>(), SensePicks.kanjiOf("ひかり"))
    }
}
