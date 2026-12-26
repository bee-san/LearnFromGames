package io.github.beesan.lfg

import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.dict.Glossary
import io.github.beesan.lfg.lookup.Linked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A link in a definition to another word: followed in a list of entries, and what X steps through after the kanji. */
class LinksTest {
    // As Jitendex writes "see also", and as a monolingual dictionary points at another headword.
    private val seeAlso = """[{"type":"structured-content","content":[{"tag":"span","content":"to eat"},
        {"tag":"div","content":["see: ",{"tag":"a","href":"?query=食う&wildcards=off","content":"食う"},"、",
        {"tag":"a","href":"?query=%E5%96%B0%E3%82%89%E3%81%86&wildcards=off","content":"喰らう"}]},
        {"tag":"a","href":"https://example.org/eat","content":"elsewhere"}]}]"""
    private val again = """[{"type":"structured-content","content":["→",{"tag":"a","href":"?query=食う","content":"くう"},
        {"tag":"a","href":"?query=召し上がる","content":"召し上がる"}]}]"""
    private val entry = Entry(
        expression = "食べる", reading = "たべる",
        glossaries = listOf(Glossary("Jitendex", seeAlso), Glossary("大辞林", again), Glossary("Jitendex", """["to live on"]""")),
    )

    @Test
    fun aLinksWordIsItsQueryAndAWebPageIsNoWord() {
        assertEquals("食べる", EntryHtml.linkQuery("?query=食べる&wildcards=off"))
        assertEquals("喰らう", EntryHtml.linkQuery("?wildcards=off&query=%E5%96%B0%E3%82%89%E3%81%86"))
        // A bare % is the word as it is written, not a broken escape.
        assertEquals("100%", EntryHtml.linkQuery("?query=100%"))
        assertNull(EntryHtml.linkQuery("https://example.org/?query=食べる"))
        assertNull(EntryHtml.linkQuery("?wildcards=off"))
        assertNull(EntryHtml.linkQuery("?query=%20"))
        assertNull(EntryHtml.linkQuery(""))
    }

    @Test
    fun anEntrysLinksAreEachWordOnceInTheOrderTheyAreWrittenOut() {
        // Jitendex's two glossaries come before 大辞林's, as the list groups them: the word both point at counts once.
        assertEquals(listOf("食う", "喰らう", "召し上がる"), EntryHtml.links(entry))
        assertEquals(emptyList<String>(), EntryHtml.links(Entry(expression = "光", glossaries = listOf(Glossary("JMdict", """["light"]""")))))
    }

    @Test
    fun inAListALinkToAWordCarriesItsEntryAndItsPlaceAndIsNotATapOnTheMeaning() {
        val html = EntryHtml.listBody(listOf(Entry(expression = "光"), entry)) { false }
        assertTrue(html, html.contains("""data-href="?query=食う&amp;wildcards=off" href="${EntryHtml.FIND_URL}/1/0" onclick="event.stopPropagation()">食う</a>"""))
        assertTrue(html, html.contains("""href="${EntryHtml.FIND_URL}/1/1" onclick="event.stopPropagation()">喰らう</a>"""))
        // The same word again, in another dictionary, is the same place.
        assertTrue(html, html.contains("""href="${EntryHtml.FIND_URL}/1/0" onclick="event.stopPropagation()">くう</a>"""))
        assertTrue(html, html.contains("""href="${EntryHtml.FIND_URL}/1/2" onclick="event.stopPropagation()">召し上がる</a>"""))
        // Each place is the word that links() gives there.
        val links = EntryHtml.links(entry)
        for (place in Regex(Regex.escape(EntryHtml.FIND_URL) + "/1/(\\d+)").findAll(html).map { it.groupValues[1].toInt() }) assertTrue(place in links.indices)
        // A link to a web page is never followed.
        assertTrue(html, html.contains("""<a class="gloss-sc-a" data-href="https://example.org/eat">elsewhere</a>"""))
    }

    @Test
    fun aPageOfOneEntryFollowsNoLinks() {
        assertFalse(EntryHtml.page(entry, emptyList()).contains(EntryHtml.FIND_URL))
        // Where it points stays written on it, as before, but it goes nowhere.
        assertTrue(EntryHtml.glossary(seeAlso, "Jitendex").contains("""<a class="gloss-sc-a" data-href="?query=食う&amp;wildcards=off">食う</a>"""))
    }

    @Test
    fun aLinkedWordsEntriesAreTheOnesThatMatchedItWhole() {
        val whole = Entry(matched = "食べる", expression = "食べる")
        val alsoWhole = Entry(matched = "食べる", expression = "喰べる")
        val shorter = Entry(matched = "食", expression = "食")
        assertEquals(listOf(whole, alsoWhole), Linked.whole(listOf(whole, shorter, alsoWhole)))
        assertEquals(listOf(shorter), Linked.whole(listOf(shorter)))
        assertEquals(emptyList<Entry>(), Linked.whole(emptyList()))
    }

    @Test
    fun theSecondCardButtonIsInAListAndShowsOnlyBesideAWordInAnki() {
        val listed = EntryHtml.listBody(listOf(entry)) { false }
        // Straight after the card button, which the page's CSS shows it by.
        assertTrue(listed, listed.contains("""</a><a class="lfg-button lfg-update" href="${EntryHtml.UPDATE_URL}/0" aria-label="${EntryHtml.UPDATE_NAME}""""))
        assertTrue(EntryHtml.BASE_CSS.contains(""".lfg-update{display:none"""))
        assertTrue(EntryHtml.BASE_CSS.contains(""".lfg-card[data-state="in-anki"]+.lfg-update{display:inline-flex}"""))
        assertFalse(EntryHtml.page(entry, emptyList()).contains("lfg-update\""))
    }

    @Test
    fun theKnownButtonIsInAListAndShowsOnlyBesideAWordWithNoCard() {
        val listed = EntryHtml.listBody(listOf(entry)) { false }
        assertTrue(listed, listed.contains("""<a class="lfg-button lfg-known" id="k0" role="button" aria-pressed="false" href="${EntryHtml.KNOWN_URL}/0">"""))
        assertTrue(EntryHtml.BASE_CSS.contains(".lfg-known{display:none"))
        assertTrue(EntryHtml.BASE_CSS.contains(""".lfg-card[data-state="add"]~.lfg-known:not([hidden]){display:inline-flex}"""))
        assertFalse(EntryHtml.page(entry, emptyList()).contains("lfg-known\""))
        assertEquals("lfgKnown([true,false]);", EntryHtml.knownScript(listOf(true, false)))
        // A kanji's entries are no words.
        assertEquals("lfgKnown(null);", EntryHtml.knownScript(null))
    }
}
