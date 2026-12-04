package io.github.beesan.lfg

import io.github.beesan.lfg.anki.CardContent
import io.github.beesan.lfg.anki.DictionaryKind
import io.github.beesan.lfg.anki.DictionarySenses
import io.github.beesan.lfg.anki.Family
import io.github.beesan.lfg.anki.NoteTypes
import io.github.beesan.lfg.anki.Slot
import org.junit.Assert.assertEquals
import org.junit.Test

/** A card's definition split by what each dictionary is on cards (Settings › Dictionaries). */
class CardDefinitionTest {
    private val lapis = listOf("Expression", "ExpressionReading", "Sentence", "MainDefinition", "Glossary")
    private fun content(vararg dictionaries: DictionarySenses) = CardContent(
        expression = "光", reading = "ひかり", sentence = "光", spanStart = 0, spanEnd = 1,
        senses = dictionaries.flatMap { it.senses }, gameName = "G", dictionaries = dictionaries.toList(),
    )
    private fun lapis(content: CardContent) = lapis.zip(NoteTypes.fill(Family.LAPIS, lapis, content).toList()).toMap()

    private val jitendex = DictionarySenses("Jitendex", listOf("light"), "bi")
    private val daijirin = DictionarySenses("大辞林", listOf("光ること"), "mono")
    private val other = DictionarySenses("Other", listOf("shine"))
    private val left = DictionarySenses("Left off", listOf("glow"), "off")

    @Test
    fun theFirstMonolingualAndBilingualMakeTheMainDefinitionAndTheRestTheGlossary() {
        val fields = lapis(content(other, jitendex, daijirin, left))
        assertEquals("<ol><li>光ること</li><li>light</li></ol>", fields["MainDefinition"])
        assertEquals("shine", fields["Glossary"])
    }

    @Test
    fun withNothingMarkedACardIsAsItWasLessWhatIsLeftOff() {
        val fields = lapis(content(other, DictionarySenses("Another", listOf("beam")), left))
        assertEquals("<ol><li>shine</li><li>beam</li></ol>", fields["MainDefinition"])
        assertEquals("", fields["Glossary"])
        // A card made before kinds: every sense.
        assertEquals("<ol><li>a</li><li>b</li></ol>", lapis(content().copy(senses = listOf("a", "b")))["MainDefinition"])
    }

    @Test
    fun customFieldsTakeYomitansMonolingualAndBilingualDictionaries() {
        val fields = listOf("Front", "Mono", "Bi")
        val mapping = mapOf(Slot.EXPRESSION.name to "Front", Slot.MONOLINGUAL.name to "Mono", Slot.BILINGUAL.name to "Bi")
        val values = NoteTypes.fill(Family.CUSTOM, fields, content(other, jitendex, daijirin), mapping = mapping).toList()
        assertEquals(listOf("光", "光ること", "light"), values)
    }

    @Test
    fun theStarterSetIsBilingualWithoutBeingAsked() {
        assertEquals(DictionaryKind.BILINGUAL, DictionaryKind.defaultFor("Jitendex.org [2026-11-30]"))
        assertEquals(DictionaryKind.BILINGUAL, DictionaryKind.defaultFor("JMdict (English)"))
        assertEquals(DictionaryKind.NAMES, DictionaryKind.defaultFor("JMnedict"))
        assertEquals(DictionaryKind.NONE, DictionaryKind.defaultFor("大辞林"))
    }

    private val cast = DictionarySenses("Steins;Gate names", listOf("Okabe Rintarou (main character)"), "names")

    @Test
    fun aNamesEntryEndsTheGlossaryApartAndNeverLeadsTheDefinition() {
        val fields = lapis(content(cast, jitendex))
        assertEquals("light", fields["MainDefinition"])
        assertEquals("<div class=\"names\">Okabe Rintarou (main character)</div>", fields["Glossary"])
    }

    @Test
    fun aWordOnlyTheNamesDictionariesKnowIsDefinedByThem() {
        val fields = lapis(content(cast))
        assertEquals("Okabe Rintarou (main character)", fields["MainDefinition"])
        assertEquals("", fields["Glossary"])
    }

    @Test
    fun aNamesFieldTakesTheNamesAlone() {
        val fields = listOf("Front", "Def", "Who")
        val mapping = mapOf(Slot.EXPRESSION.name to "Front", Slot.DEFINITION.name to "Def", Slot.GLOSSARY.name to "Def", Slot.NAMES.name to "Who")
        val values = NoteTypes.fill(Family.CUSTOM, fields, content(jitendex, cast), mapping = mapping).toList()
        assertEquals("light", values[1].substringBefore("<br>"))
        assertEquals("<div class=\"names\">Okabe Rintarou (main character)</div>", values[2])
    }

    @Test
    fun aFieldGivenADictionaryHoldsItsEntryAloneOrNothing() {
        val fields = listOf("Expression", "ExpressionReading", "Sentence", "MainDefinition", "Glossary")
        val given = mapOf("MainDefinition" to "大辞林")
        val values = fields.zip(NoteTypes.fill(Family.LAPIS, fields, content(other, jitendex, daijirin), dictionaryFields = given).toList()).toMap()
        assertEquals("光ること", values["MainDefinition"])
        assertEquals("光", values["Expression"])
        val without = fields.zip(NoteTypes.fill(Family.LAPIS, fields, content(other, jitendex), dictionaryFields = given).toList()).toMap()
        assertEquals("", without["MainDefinition"])
    }
}
