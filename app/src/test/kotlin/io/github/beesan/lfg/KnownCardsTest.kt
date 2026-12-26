// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.anki.AnkiWords
import io.github.beesan.lfg.anki.KnownCards
import io.github.beesan.lfg.core.FoundWord
import io.github.beesan.lfg.core.Knowing
import io.github.beesan.lfg.core.KnownWordList
import io.github.beesan.lfg.core.Language
import io.github.beesan.lfg.core.WordMark
import io.github.beesan.lfg.core.markWords
import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.Glossary
import io.github.beesan.lfg.dict.LineWords
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The words with a card in Anki, kept on the device, and the marks they give a line. */
class KnownCardsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { folder.root.resolve("cache/anki-words") }
    private var now = 1_000L

    /** What AnkiDroid holds, by note type, and how often it was read. */
    private val anki = HashMap<Long, List<AnkiWords.Note>>()
    private var mature = emptySet<Long>()
    private var answers = true
    private var reads = 0
    private var whileReading: () -> Unit = {}

    private fun note(id: Long, word: String) = AnkiWords.Note(id, word, AnkiWords.checksum(word))

    private fun cards() = KnownCards(file, { type ->
        reads++
        if (!answers) null else AnkiWords.index((if (type == null) anki.values.flatten() else anki[type].orEmpty()).asSequence(), mature).also { whileReading() }
    }) { now }

    @Test
    fun `the words are read once and then answered without AnkiDroid`() {
        anki[1] = listOf(note(1, "見る"), note(2, "猫"))
        mature = setOf(2)
        val cards = cards()
        assertNull(cards.knowing(1, listOf("見る")))
        cards.refresh(1)
        assertEquals(Knowing.LEARNING, cards.knowing(1, listOf("見る")))
        assertEquals(Knowing.MATURE, cards.knowing(1, listOf("猫")))
        assertEquals(Knowing.NEW, cards.knowing(1, listOf("犬")))
        assertEquals(1, cards.changed.value)
        cards.refresh(1)
        assertEquals("fresh words are not read again", 1, reads)
    }

    @Test
    fun `old words are read again, and only a difference marks the text again`() {
        anki[1] = listOf(note(1, "見る"))
        val cards = cards()
        cards.refresh(1)
        now += 5 * 60_000
        assertTrue(cards.stale(1))
        cards.refresh(1)
        assertEquals(2, reads)
        assertEquals(1, cards.changed.value)
        // A card made in AnkiDroid itself, and one deleted there.
        anki[1] = listOf(note(2, "犬"))
        now += 5 * 60_000
        cards.refresh(1)
        assertEquals(Knowing.LEARNING, cards.knowing(1, listOf("犬")))
        assertEquals(Knowing.NEW, cards.knowing(1, listOf("見る")))
        assertEquals(2, cards.changed.value)
    }

    @Test
    fun `AnkiDroid not answering leaves the words as they were, and is asked again sooner`() {
        anki[1] = listOf(note(1, "見る"))
        val cards = cards()
        cards.refresh(1)
        now += 5 * 60_000
        answers = false
        cards.refresh(1)
        assertEquals(Knowing.LEARNING, cards.knowing(1, listOf("見る")))
        assertFalse(cards.stale(1))
        now += 30_000
        assertTrue(cards.stale(1))
    }

    @Test
    fun `a card made here counts at once, also when AnkiDroid was being read just then`() {
        anki[1] = listOf(note(1, "見る"))
        val cards = cards()
        cards.refresh(1)
        cards.add(1, "犬")
        assertEquals(Knowing.LEARNING, cards.knowing(1, listOf("犬")))
        assertEquals(2, cards.changed.value)
        now += 5 * 60_000
        // Read without 猫, whose card is made before the reading is done.
        anki[1] = listOf(note(1, "見る"), note(2, "犬"))
        whileReading = { now += 10; cards.add(1, "猫") }
        cards.refresh(1)
        assertEquals(Knowing.LEARNING, cards.knowing(1, listOf("猫")))
    }

    @Test
    fun `one note type's words are not another's, and all of them are asked for together`() {
        anki[1] = listOf(note(1, "見る"))
        anki[2] = listOf(note(2, "犬"))
        val cards = cards()
        cards.refresh(1)
        assertEquals(Knowing.NEW, cards.knowing(1, listOf("犬")))
        assertNull(cards.knowing(null, listOf("犬")))
        assertTrue(cards.stale(null))
        cards.refresh(null)
        assertEquals(Knowing.LEARNING, cards.knowing(null, listOf("犬")))
        assertEquals(Knowing.LEARNING, cards.knowing(null, listOf("見る")))
    }

    @Test
    fun `the words are there at the next start, before AnkiDroid is read`() {
        anki[7] = listOf(note(1, "見る"), note(2, "猫"))
        mature = setOf(2)
        cards().refresh(7)
        val next = cards()
        assertEquals(Knowing.LEARNING, next.knowing(7, listOf("見る")))
        assertEquals(Knowing.MATURE, next.knowing(7, listOf("猫")))
        assertTrue(next.stale(7))
        // A file cut short is as none.
        file.writeText("7\n12x")
        assertNull(cards().knowing(7, listOf("見る")))
    }

    @Test
    fun `a note's word is found by its sort field without readings, and by its first field`() {
        val words = AnkiWords.index(
            sequenceOf(
                AnkiWords.Note(1, " 日本[にほん]", AnkiWords.checksum(" 日本[にほん]")),
                // Sorted by its number: the word is its first field.
                AnkiWords.Note(2, "0042", AnkiWords.checksum("犬")),
                note(3, "Haus"),
                // Two notes of one word: the better known one counts, whichever comes first.
                note(4, "猫"), note(5, "猫"), note(6, "猫"),
            ),
            mature = setOf(5),
        )
        assertEquals(Knowing.LEARNING, words[AnkiWords.checksum("日本")])
        assertEquals(Knowing.LEARNING, words[AnkiWords.checksum("犬")])
        assertEquals(Knowing.LEARNING, words[AnkiWords.checksum("haus")])
        assertEquals(Knowing.MATURE, words[AnkiWords.checksum("猫")])
        assertEquals("prop:ivl>=21", AnkiWords.mature(null, 21))
        assertEquals("mid:5 prop:ivl>=21", AnkiWords.mature(5L, 21))
    }

    // As the dictionaries give them: what the line writes, its dictionary form and reading.
    private val dictionary = listOf(
        Triple("昨日", "昨日", "きのう"), Triple("灯台", "灯台", "とうだい"), Triple("を", "を", "を"),
        Triple("見ました", "見る", "みる"), Triple("ありがとう", "有難う", "ありがとう"),
    )

    /** The marks of a line, its words looked up and brought to their dictionary form as the service does. */
    private fun marks(text: String, cards: KnownCards, list: Set<String> = emptySet()): List<WordMark> = runBlocking {
        val words = LineWords.split(text, Language.JAPANESE) { rest ->
            dictionary.firstOrNull { rest.startsWith(it.first) }?.let { (matched, form, reading) -> Entry(matched = matched, expression = form, reading = reading, glossaries = listOf(Glossary("JMdict"))) }
        }
        markWords(words.filter { it.end - it.start > 1 }.map {
            val surface = text.substring(it.start, it.end)
            val knowing = if (KnownWordList.knows(list, it.expression, it.reading, surface)) Knowing.MATURE else cards.knowing(1, KnownWordList.forms(it.expression, it.reading, surface))
            FoundWord(it.start, it.end, it.expression, knowing)
        })
    }

    @Test
    fun `an inflected word is known by the card of its dictionary form`() {
        anki[1] = listOf(note(1, "見る"), note(2, "昨日"), note(3, "ありがとう"))
        val cards = cards().apply { refresh(1) }
        assertEquals(
            listOf(WordMark(0, 2, Knowing.LEARNING), WordMark(2, 4, Knowing.NEW, only = true), WordMark(5, 9, Knowing.LEARNING)),
            marks("昨日灯台を見ました", cards),
        )
        // Written in kana, it is known by a card in kana, where the dictionary's form is 有難う.
        assertEquals(listOf(WordMark(0, 5, Knowing.LEARNING)), marks("ありがとう", cards))
        // The one new word marked as known by hand: nothing in the line is new.
        assertTrue(marks("昨日灯台を見ました", cards, setOf("灯台")).none { it.only || it.knowing == Knowing.NEW })
    }

    private fun word(at: Int, word: String, knowing: Knowing?, name: Boolean = false) = FoundWord(at, at + word.length, word, knowing, name)
    private fun only(vararg words: FoundWord) = markWords(words.toList()).filter { it.only }.map { it.start }

    @Test
    fun `a line is flagged for its one new word`() {
        assertEquals(listOf(2), only(word(0, "昨日", Knowing.MATURE), word(2, "灯台", Knowing.NEW), word(5, "見る", Knowing.LEARNING)))
        assertEquals(emptyList<Int>(), only(word(0, "昨日", Knowing.NEW), word(2, "灯台", Knowing.NEW), word(5, "見る", Knowing.LEARNING)))
        assertEquals(emptyList<Int>(), only(word(0, "昨日", Knowing.MATURE), word(5, "見る", Knowing.LEARNING)))
        // The same new word twice is one word.
        assertEquals(listOf(0, 4), only(word(0, "灯台", Knowing.NEW), word(2, "昨日", Knowing.MATURE), word(4, "灯台", Knowing.NEW)))
        // Alone, it has no line to be learnt from.
        assertEquals(emptyList<Int>(), only(word(0, "灯台", Knowing.NEW)))
    }

    @Test
    fun `a line is not flagged before every word is known of`() {
        val words = markWords(listOf(word(0, "昨日", Knowing.MATURE), word(2, "灯台", Knowing.NEW), word(5, "見る", null)))
        assertEquals(listOf(WordMark(0, 2, Knowing.MATURE), WordMark(2, 4, Knowing.NEW)), words)
    }

    @Test
    fun `a name with no card is neither marked nor counted as a new word`() {
        val words = listOf(word(0, "渚", Knowing.NEW, name = true), word(2, "灯台", Knowing.NEW), word(5, "見る", Knowing.LEARNING))
        assertEquals(listOf(WordMark(2, 4, Knowing.NEW, only = true), WordMark(5, 7, Knowing.LEARNING)), markWords(words))
    }

    @Test
    fun `the Known button puts a word on the list and takes it off`() {
        val on = KnownWordList.toggled(listOf("猫"), "見る", "みる", "見た")
        assertEquals(listOf("猫", "見る"), on)
        assertEquals(listOf("猫"), KnownWordList.toggled(on, "見る", "みる", "見て"))
        // On the list in kana, as pasted: it is taken off as it stands there.
        assertEquals(listOf("猫"), KnownWordList.toggled(listOf("猫", "ありがとう"), "有難う", "ありがとう", "ありがとう"))
    }
}
