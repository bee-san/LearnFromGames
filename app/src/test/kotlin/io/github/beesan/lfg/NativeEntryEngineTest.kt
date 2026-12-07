package io.github.beesan.lfg

import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.dict.Frequency
import io.github.beesan.lfg.dict.FrequencyValue
import io.github.beesan.lfg.dict.Glossary
import io.github.beesan.lfg.dict.Pitch
import io.github.beesan.lfg.dict.PitchValue
import io.github.beesan.lfg.entry.Cascade
import io.github.beesan.lfg.entry.Element
import io.github.beesan.lfg.entry.Html
import io.github.beesan.lfg.entry.Len
import io.github.beesan.lfg.entry.Selector
import io.github.beesan.lfg.entry.Stylesheet
import io.github.beesan.lfg.entry.Units
import io.github.beesan.lfg.entry.Values
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The native entry's HTML and CSS engine reads the page EntryHtml makes as a browser would. */
class NativeEntryEngineTest {
    private val jitendexCss = """
        span[data-sc-class="tag"] { border-radius: 0.3em; font-size: 0.8em; padding: 0.2em 0.3em; }
        li[data-sc-content="sense"] {
            padding-left: 0.25em;
            & ul[data-sc-content="glossary"] { list-style-type: none; padding-left: 0.25em; }
        }
        div[data-sc-class="extra-box"] { border-width: calc(3em / var(--font-size-no-units, 14)); border-style: none none none solid; }
        div[data-sc-content="info-gloss"] { border-color: green; background-color: color-mix(in srgb, green 5%, transparent); }
        td[data-sc-class="form-pri"] > span { color: white; &::before { content: "△"; } }
        @media (prefers-color-scheme: dark) { span[data-sc-content="misc-info"] { color: pink } }
    """.trimIndent()

    private val structured = """[{"type":"structured-content","content":[{"tag":"ul","data":{"content":"sense-groups"},"content":[
        {"tag":"li","data":{"content":"sense"},"content":[{"tag":"span","data":{"class":"tag","content":"misc-info"},"content":"uk"},
        {"tag":"ul","data":{"content":"glossary"},"content":[{"tag":"li","content":"to see"},{"tag":"li","content":"to look"}]},
        {"tag":"div","data":{"class":"extra-box","content":"info-gloss"},"content":"note"},
        {"tag":"table","content":[{"tag":"tr","content":[{"tag":"td","data":{"class":"form-pri"},"content":{"tag":"span","content":"見る"}}]}]},
        {"tag":"a","href":"?query=観る","content":"観る"}]}]}]}]"""

    private val entry = Entry(
        expression = "見る", reading = "みる",
        glossaries = listOf(Glossary("Jitendex", structured, "★"), Glossary("JMdict", "[\"to see\",\"to watch\"]", "v1")),
        frequencies = listOf(Frequency("JPDB", listOf(FrequencyValue(120)))),
        pitches = listOf(Pitch("NHK", listOf(PitchValue(1)))),
    )

    private fun page(dark: Boolean = true): Element {
        val styles = listOf(EntryHtml.Style("Jitendex", jitendexCss))
        val palette = io.github.beesan.lfg.core.Palette.of(io.github.beesan.lfg.core.Palette.PINK, if (dark) io.github.beesan.lfg.core.Palette.THEME_DARK else io.github.beesan.lfg.core.Palette.THEME_LIGHT, systemDark = dark)
        val html = EntryHtml.listHead(styles, palette) + EntryHtml.listBody(listOf(entry)) { true } + EntryHtml.LIST_END
        return Html.document(html)
    }

    private fun Element.find(test: (Element) -> Boolean): Element {
        var found: Element? = null
        walk { if (found == null && test(it)) found = it }
        return found ?: error("not found")
    }

    private fun styled(doc: Element, zoom: Float = 1f, dark: Boolean = true): Element {
        val css = doc.find { it.tag == "style" }.textContent()
        Cascade(listOf(Cascade.uaSheet, Stylesheet.parse(css)), zoom, dark, 360f).style(doc)
        return doc
    }

    @Test
    fun theMarkupParsesIntoTheTreeABrowserWouldMake() {
        val doc = page()
        val term = doc.find { it.hasClass("lfg-term") }
        assertEquals("ja", term.attrs["lang"])
        val ruby = term.find { it.tag == "ruby" }
        assertEquals("み", ruby.find { it.tag == "rt" }.textContent())
        // Every kanji of the headword is a link.
        assertEquals("lfgdict://kanji/35211", term.find { it.hasClass("lfg-kanji") }.attrs["href"])
        val graph = doc.find { it.hasClass("lfg-graph") }
        assertEquals("svg", graph.tag)
        assertTrue(graph.elements.any { it.tag == "polyline" })
        assertEquals("0 0 40 24", graph.attrs["viewBox"])
        val card = doc.find { it.hasClass("lfg-card") }
        assertEquals("add", card.attrs["data-state"])
        assertEquals("lfgdict://card/0", card.attrs["href"])
        val find = doc.find { it.tag == "a" && it.attrs["href"]?.startsWith("lfgdict://find/") == true }
        assertEquals("event.stopPropagation()", find.attrs["onclick"])
        assertEquals("観る", find.textContent())
    }

    @Test
    fun selectorsMatchAsInABrowser() {
        val doc = page()
        val key = doc.find { it.hasClass("lfg-key") && it.attrs["data-k"] == "card" }
        val sel = Selector.parse("html[data-pad] .lfg-entry[data-current] .lfg-key:not(:empty)")!!
        assertTrue(!sel.matches(key))
        doc.attrs["data-pad"] = ""
        doc.find { it.hasClass("lfg-entry") }.attrs["data-current"] = ""
        key.setText("A")
        assertTrue(sel.matches(key))
        val li = doc.find { it.tag == "li" && it.parent?.hasClass("gloss-list") == true }
        assertTrue(Selector.parse("ul>li:not(:last-child)")!!.matches(li))
        assertTrue(Selector.parse(":lang(ja)")!!.matches(doc.find { it.hasClass("lfg-term") }.find { it.tag == "rt" }))
    }

    @Test
    fun theCascadeGivesTheAppsOwnLook() {
        val doc = styled(page(), zoom = 1.12f)
        val term = doc.find { it.hasClass("lfg-term") }.style!!
        assertEquals(16f * 1.12f * 1.75f, term.fontSize, 0.01f)
        assertEquals(650, term.fontWeight)
        assertEquals(1.2f, term.lineHeightFactor!!, 0f)
        assertTrue(term.family.contains("Noto Sans CJK JP"))
        val head = doc.find { it.hasClass("lfg-head") }.style!!
        assertEquals("flex", head.display)
        assertEquals("flex-end", head.alignItems)
        // The second card button shows only while the word is in Anki.
        val update = doc.find { it.hasClass("lfg-update") }
        assertEquals("none", update.style!!.display)
        doc.find { it.hasClass("lfg-card") }.attrs["data-state"] = "in-anki"
        styled(doc)
        assertEquals("inline-flex", update.style!!.display)
        // A folded dictionary shows its name alone.
        val dict = doc.find { it.hasClass("lfg-dict") }
        dict.attrs["data-folded"] = ""
        styled(doc)
        assertEquals("none", dict.find { it.hasClass("lfg-senses") }.style!!.display)
        assertEquals("flex", dict.find { it.hasClass("lfg-fold") }.style!!.display)
        assertEquals(0f, dict.find { it.hasClass("lfg-chevron") }.style!!.rotate, 0f)
        assertNotNull(dict.style!!.shadows.singleOrNull())
    }

    @Test
    fun aDictionarysOwnStylesheetAppliesScopedToItsBlock() {
        val doc = styled(page(dark = true), dark = true)
        val tag = doc.find { it.attrs["data-sc-class"] == "tag" }
        assertEquals(0.8f * 16f, tag.style!!.fontSize, 0.01f)
        // Nested rule: `li[...] { & ul[...] {…} }`.
        val glossary = doc.find { it.tag == "ul" && it.attrs["data-sc-content"] == "glossary" }
        assertEquals("none", glossary.style!!.listStyleType)
        // The page's own rule makes a glossary one line with "; " between its meanings.
        assertEquals("inline", glossary.style!!.display)
        val first = glossary.elements.first()
        assertEquals("\"; \"", first.after!!.content)
        assertNull(glossary.elements.last().after)
        // calc() with a var() that falls back.
        val box = doc.find { it.attrs["data-sc-content"] == "info-gloss" }
        assertEquals(3f * 16f / 14f, box.style!!.borderWidth[3], 0.01f)
        assertEquals("solid", box.style!!.borderStyle[3])
        assertEquals("none", box.style!!.borderStyle[0])
        assertEquals(0x0D008000, box.style!!.background)
        // A nested `&::before` with content.
        val span = doc.find { it.attrs["data-sc-class"] == "form-pri" }.elements.first()
        assertEquals("\"△\"", span.before!!.content)
        assertEquals(0xFFFFFFFF.toInt(), span.style!!.color)
        // @media (prefers-color-scheme: dark).
        assertEquals(Values.color("pink", 0), tag.style!!.color)
        // Rules of one dictionary do not reach another's block.
        val other = doc.find { it.attrs["data-dictionary"] == "JMdict" }
        other.walk { assertTrue(it.style!!.listStyleType != "none" || it.tag != "ul") }
    }

    @Test
    fun valuesAreReadAsCssReadsThem() {
        val u = Units(20f, 16f)
        assertEquals(Len(30f), Values.length("1.5em", u))
        assertEquals(Len(8f, 50f), Values.length("calc(50% + 0.5rem)", u))
        assertEquals(Len(0f), Values.length("0", u))
        assertNull(Values.length("auto", u))
        assertEquals(0xFF112233.toInt(), Values.color("#123", 0))
        assertEquals(0x80FF0000.toInt(), Values.color("rgba(255, 0, 0, .5)", 0))
        assertEquals(0x9E595959.toInt() and 0x00FFFFFF or (Values.color("rgba(89,89,89,.62)", 0)!! and 0xFF000000.toInt()), Values.color("rgba(89,89,89,.62)", 0))
        assertEquals("#333", Values.substitute("var(--text-color, var(--fg, #333))", emptyMap()))
        assertEquals("red", Values.substitute("var(--x)", mapOf("--x" to "red")))
        assertNull(Values.substitute("var(--x)", emptyMap()))
    }
}
