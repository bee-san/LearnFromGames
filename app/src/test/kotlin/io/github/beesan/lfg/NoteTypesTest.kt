package io.github.beesan.lfg

import io.github.beesan.lfg.anki.CardContent
import io.github.beesan.lfg.anki.Family
import io.github.beesan.lfg.anki.NoteTypes
import io.github.beesan.lfg.anki.NoteTypes.Candidate
import io.github.beesan.lfg.anki.OwnNoteType
import io.github.beesan.lfg.anki.Slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NoteTypesTest {
    private val lapis = listOf(
        "Expression", "ExpressionFurigana", "ExpressionReading", "ExpressionAudio", "SelectionText", "MainDefinition",
        "DefinitionPicture", "Sentence", "SentenceFurigana", "SentenceAudio", "Picture", "Glossary", "Hint",
        "IsWordAndSentenceCard", "IsClickCard", "IsSentenceCard", "IsAudioCard", "PitchPosition", "PitchCategories",
        "Frequency", "FreqSort", "MiscInfo",
    )
    private val senren = listOf(
        "word", "reading", "sentence", "sentenceFurigana", "sentenceTranslation", "sentenceCard", "audioCard", "notes",
        "hint", "picture", "wordAudio", "sentenceAudio", "selectionText", "definition", "glossary", "pitchAccents",
        "pitchPositions", "pitchCategories", "frequencies", "freqSort", "miscInfo", "dictionaryPreference",
    )
    private val own = OwnNoteType.read { File("../shared/assets/anki/$it").inputStream() }

    /** The app's own note type as it was first made, before SentenceTranslation. */
    private val first = own.fields - own.addedLater.toSet()
    private val content = CardContent(
        expression = "不思議", reading = "ふしぎ", sentence = "森の奥で不思議な光を見たんだ。", spanStart = 4, spanEnd = 7,
        senses = listOf("wonderful; strange", "wonder; mystery"), gameName = "PPSSPP Gold",
    )

    @Test
    fun familyNameMustLeadAndEndAtAWordBoundary() {
        assertEquals(Family.KIKU, NoteTypes.family("Kiku v2"))
        assertEquals(Family.LAPIS, NoteTypes.family("  lapis 1.4"))
        assertEquals(Family.SENREN, NoteTypes.family("Senren"))
        assertEquals(Family.LAPIS, NoteTypes.family("Lapis-JP"))
        assertNull(NoteTypes.family("Kikuchi"))
        assertNull(NoteTypes.family("My Kiku"))
        assertNull(NoteTypes.family("Lapis2"))
        assertNull(NoteTypes.family("Basic"))
    }

    @Test
    fun aNamesakeWithoutTheFieldsIsNotEligible() {
        assertTrue(NoteTypes.coreMapped(Family.LAPIS, lapis))
        assertTrue(NoteTypes.coreMapped(Family.SENREN, senren))
        assertTrue(NoteTypes.coreMapped(Family.SENREN, listOf("Word", "Reading", "Sentence", "Glossary")))
        assertFalse(NoteTypes.coreMapped(Family.LAPIS, listOf("Expression", "Meaning")))
        assertFalse(NoteTypes.coreMapped(Family.KIKU, listOf("Front", "Back")))
        assertNull(NoteTypes.choose(listOf(Candidate(1, "Kiku", listOf("Front", "Back"), 900), Candidate(2, "Basic", lapis, 50))))
    }

    @Test
    fun theNoteTypeWithMostNotesWins() {
        val choice = NoteTypes.choose(
            listOf(Candidate(10, "Lapis", lapis, 120), Candidate(11, "Senren", senren, 800), Candidate(12, "Kiku", lapis, 3)),
        )!!
        assertEquals("Senren", choice.candidate.name)
        assertEquals(Family.SENREN, choice.family)
    }

    @Test
    fun aTieGoesToTheOlderNoteTypeAndAnUnusedOneIsStillUsed() {
        assertEquals(10L, NoteTypes.choose(listOf(Candidate(11, "Kiku", lapis, 5), Candidate(10, "Lapis", lapis, 5)))!!.candidate.id)
        assertEquals("Lapis", NoteTypes.choose(listOf(Candidate(10, "Lapis", lapis, 0)))!!.candidate.name)
    }

    @Test
    fun lapisFieldsAreFilledInTheNoteTypesOwnOrder() {
        val values = NoteTypes.fill(Family.LAPIS, lapis, content, "<img src=\"lfg_1.webp\">")
        val byName = lapis.zip(values.toList()).toMap()
        assertEquals(lapis.size, values.size)
        assertEquals("不思議", byName["Expression"])
        assertEquals("ふしぎ", byName["ExpressionReading"])
        assertEquals("不思議[ふしぎ]", byName["ExpressionFurigana"])
        assertEquals("森の奥で<b>不思議</b>な光を見たんだ。", byName["Sentence"])
        assertEquals("<ol><li>wonderful; strange</li><li>wonder; mystery</li></ol>", byName["MainDefinition"])
        assertEquals("", byName["Glossary"])
        assertEquals("<img src=\"lfg_1.webp\">", byName["Picture"])
        assertEquals("PPSSPP Gold", byName["MiscInfo"])
        assertEquals("", byName["SentenceAudio"])
        assertEquals("", byName["IsSentenceCard"])
    }

    @Test
    fun senrenGetsItsOwnSentenceMarkup() {
        val byName = senren.zip(NoteTypes.fill(Family.SENREN, senren, content).toList()).toMap()
        assertEquals("不思議", byName["word"])
        assertEquals(
            "<span class=\"group\">森の奥で<span class=\"highlight\">不思議</span>な光を見たんだ。</span>",
            byName["sentence"],
        )
        assertEquals("<ol><li>wonderful; strange</li><li>wonder; mystery</li></ol>", byName["definition"])
        assertEquals("", byName["sentenceFurigana"])
    }

    @Test
    fun theAppsOwnNoteTypeUsesLapisNames() {
        assertTrue(NoteTypes.coreMapped(Family.LAPIS, own.fields))
        val byName = own.fields.zip(NoteTypes.fill(Family.OWN, own.fields, content.copy(senses = listOf("light"))).toList()).toMap()
        assertEquals("light", byName["MainDefinition"])
        assertEquals("不思議", byName["Expression"])
    }

    @Test
    fun theAppsOwnNoteTypeKeepsTheLinesTranslation() {
        val filled = NoteTypes.fill(Family.OWN, own.fields, content, translation = "I saw a strange light.")
        assertEquals("I saw a strange light.", filled[own.fields.indexOf("SentenceTranslation")])
        assertEquals(own.fields.indexOf("SentenceTranslation"), NoteTypes.translationField(Family.OWN, own.fields))
        // One made before it had the field is still the app's own, with nowhere to put it.
        assertNull(NoteTypes.translationField(Family.OWN, first))
    }

    @Test
    fun theAppsOwnNoteTypeIsKnownByItsNameAndFirstFields() {
        assertTrue(own.isThis("LFG", own.fields))
        assertTrue(own.isThis("LFG", first))
        assertTrue(own.isThis("LFG", listOf("Mine") + own.fields))
        // What a sync calls the second of two made apart.
        assertTrue(own.isThis("LFG+", own.fields))
        assertFalse(own.isThis("LFG", first - "MiscInfo"))
        assertFalse(own.isThis("LFG copy", own.fields))
        assertFalse(own.isThis("Lapis", own.fields))
    }

    @Test
    fun aNoteTypeWithOnlyAGlossaryFieldStillGetsTheDefinition() {
        val fields = listOf("word", "reading", "sentence", "glossary")
        val byName = fields.zip(NoteTypes.fill(Family.SENREN, fields, content.copy(senses = listOf("light"))).toList()).toMap()
        assertEquals("light", byName["glossary"])
    }

    @Test
    fun gameTag() {
        assertEquals("Game::PPSSPP_Gold", NoteTypes.gameTag("PPSSPP Gold"))
        assertEquals("Game::a_b", NoteTypes.gameTag(" a::b "))
        assertEquals("Game", NoteTypes.gameTag("  "))
    }

    @Test
    fun customNoteTypeGuessesCommonFields() {
        val fields = listOf("Vocab", "Kana", "Context", "Meaning", "Image", "Audio", "Notes")
        val guessed = NoteTypes.defaultMapping(Family.CUSTOM, fields)
        assertEquals("Vocab", guessed[Slot.EXPRESSION.name])
        assertEquals("Kana", guessed[Slot.READING.name])
        assertEquals("Context", guessed[Slot.SENTENCE.name])
        assertEquals("Meaning", guessed[Slot.DEFINITION.name])
        assertEquals("Image", guessed[Slot.PICTURE.name])
        assertEquals("Audio", guessed[Slot.AUDIO.name])
        assertEquals("Notes", guessed[Slot.MISC.name])
    }

    @Test
    fun customMappingFillsFieldsAndJoinsSharedFields() {
        val basic = listOf("Front", "Back")
        val mapping = mapOf(
            Slot.EXPRESSION.name to "Front",
            Slot.SENTENCE.name to "Front",
            Slot.DEFINITION.name to "Back",
            Slot.PICTURE.name to "Back",
            Slot.AUDIO.name to "Back",
        )
        val values = NoteTypes.fill(Family.CUSTOM, basic, content.copy(senses = listOf("strange")), "<img src=\"a.avif\">", mapping = mapping)
        assertEquals("不思議<br>森の奥で<b>不思議</b>な光を見たんだ。", values[0])
        assertEquals("strange<br><img src=\"a.avif\">", values[1])
        assertEquals(1, NoteTypes.pictureField(Family.CUSTOM, basic, mapping))
        assertEquals(1, NoteTypes.audioField(Family.CUSTOM, basic, mapping))
        assertTrue(NoteTypes.slotSharesField(Family.CUSTOM, basic, mapping, Slot.AUDIO))
        assertFalse(NoteTypes.hasWordAudioField(Family.CUSTOM, basic, mapping))
    }

    @Test
    fun builtInFamilyCanOverrideSingleField() {
        val fields = listOf("Expression", "ExpressionReading", "MainDefinition", "Sentence", "Notes", "MiscInfo")
        val mapping = NoteTypes.defaultMapping(Family.LAPIS, fields) + (Slot.MISC.name to "Notes")
        val byName = fields.zip(NoteTypes.fill(Family.LAPIS, fields, content, mapping = mapping).toList()).toMap()
        assertEquals("PPSSPP Gold", byName["Notes"])
        assertEquals("", byName["MiscInfo"])
        assertEquals(4, NoteTypes.miscField(Family.LAPIS, fields, mapping))
    }

    @Test
    fun sentenceTranslationGoesWhereKikuAndSenrenKeepIt() {
        val kiku = lapis + "SentenceTranslation"
        val filled = NoteTypes.fill(Family.KIKU, kiku, content, translation = "I saw a <strange> light.")
        assertEquals("I saw a &lt;strange&gt; light.", filled[kiku.indexOf("SentenceTranslation")])
        assertEquals(kiku.indexOf("SentenceTranslation"), NoteTypes.translationField(Family.KIKU, kiku))
        assertEquals(senren.indexOf("sentenceTranslation"), NoteTypes.translationField(Family.SENREN, senren))
        assertEquals("I saw it.", NoteTypes.fill(Family.SENREN, senren, content, translation = "I saw it.")[senren.indexOf("sentenceTranslation")])
        // Lapis before it had the field: nowhere to put it.
        assertNull(NoteTypes.translationField(Family.LAPIS, lapis))
        assertEquals("Translation", NoteTypes.defaultMapping(Family.CUSTOM, listOf("Front", "Back", "Translation"))[Slot.TRANSLATION.name])
    }

    @Test
    fun aCardGivenAnotherLineTakesTheLinesFieldsAndKeepsTheWords() {
        val kiku = lapis + "SentenceTranslation"
        fun names(fields: List<String>, places: List<Int>) = places.map { fields[it] }.toSet()
        assertEquals(
            setOf("Sentence", "SentenceAudio", "Picture", "MiscInfo", "SentenceTranslation"),
            names(kiku, NoteTypes.lineFields(Family.KIKU, kiku)),
        )
        // A line with no picture leaves the card the one it has; meanings picked for it are its definition.
        assertEquals(
            setOf("Sentence", "SentenceAudio", "MiscInfo", "MainDefinition"),
            names(lapis, NoteTypes.lineFields(Family.LAPIS, lapis, picture = false, definition = true)),
        )
        assertEquals(setOf("sentence", "sentenceTranslation", "sentenceAudio", "picture", "miscInfo"), names(senren, NoteTypes.lineFields(Family.SENREN, senren)))
        // A field of the note type's that the mapping gives to a line's slot, and one given a single dictionary, which keeps what it has.
        val fields = listOf("Front", "Back", "Example", "Shot", "Daijirin")
        val mapping = mapOf(Slot.EXPRESSION.name to "Front", Slot.DEFINITION.name to "Back", Slot.SENTENCE.name to "Example", Slot.PICTURE.name to "Shot", Slot.MISC.name to "Daijirin")
        assertEquals(listOf(2, 3), NoteTypes.lineFields(Family.CUSTOM, fields, mapping, dictionaryFields = mapOf("Daijirin" to "大辞林")))
        // A field holding the sentence with the word's own things is taken whole, the word's sound with it.
        val two = listOf("Front", "Back")
        val onBack = mapOf(Slot.EXPRESSION.name to "Front", Slot.DEFINITION.name to "Back", Slot.SENTENCE.name to "Back", Slot.WORD_AUDIO.name to "Back")
        assertEquals(listOf(1), NoteTypes.lineFields(Family.CUSTOM, two, onBack))
        assertEquals(1, NoteTypes.wordAudioField(Family.CUSTOM, two, onBack))
        assertTrue(NoteTypes.fill(Family.CUSTOM, two, content, wordAudio = "[sound:w.mp3]", mapping = onBack)[1].contains("[sound:w.mp3]"))
        // What the card takes is what a new card of the line would have there.
        val fresh = NoteTypes.fill(Family.KIKU, kiku, content, pictureHtml = "<img src=\"new.avif\">", translation = "I saw a light.")
        val taken = NoteTypes.lineFields(Family.KIKU, kiku).associate { kiku[it] to fresh[it] }
        assertEquals("森の奥で<b>不思議</b>な光を見たんだ。", taken["Sentence"])
        assertEquals("<img src=\"new.avif\">", taken["Picture"])
        assertEquals("I saw a light.", taken["SentenceTranslation"])
        assertEquals("PPSSPP Gold", taken["MiscInfo"])
        // Its voice comes after, as a new card's does: until then the field is empty, not the old line's.
        assertEquals("", taken["SentenceAudio"])
    }

    @Test
    fun aCardGivenAnotherLineIsTaggedWithThatLinesGame() {
        assertEquals(setOf("Kanji", "mine", "LFG", "Game::Steins_Gate"), NoteTypes.tagsAfter(setOf("LFG", "Game::PPSSPP_Gold", "Kanji", "mine"), "Steins Gate"))
        // A note made elsewhere is the app's too once it quotes a line of its; a game with no name has the bare tag.
        assertEquals(setOf("yomitan", "LFG", "Game::Steins_Gate"), NoteTypes.tagsAfter(setOf("yomitan", "game::Other", "Game"), "Steins Gate"))
        assertEquals(setOf("LFG", "Game"), NoteTypes.tagsAfter(emptySet(), " "))
    }
}
