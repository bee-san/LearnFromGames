// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.core.PadKeys
import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.lookup.EntryPager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PadHintsTest {
    @Test
    fun theButtonsAreNamedAsThePadHasThem() {
        assertEquals(PadKeys("A", "Y"), PadKeys.of(0, swapConfirm = false))
        // Settings can make B the button that confirms.
        assertEquals("B", PadKeys.of(0, swapConfirm = true).confirm)
        // A PlayStation pad has shapes.
        assertEquals(PadKeys("✕", "△"), PadKeys.of(PadKeys.SONY, swapConfirm = false))
        assertEquals("○", PadKeys.of(PadKeys.SONY, swapConfirm = true).confirm)
    }

    @Test
    fun theListsButtonsCarryAMarkThatOnlyTheControllerFills() {
        val listed = EntryHtml.body(Entry(expression = "灯台", reading = "とうだい"), audio = true, index = 0)
        for (name in listOf("listen", "card", "update")) assertTrue(name, listed.contains("""<span class="lfg-key" data-k="$name" aria-hidden="true"></span>"""))
        // A page of one entry has no controller on it.
        assertFalse(EntryHtml.body(Entry(expression = "灯台", reading = "とうだい"), audio = true).contains("lfg-key"))
        // Unseen until the page is told a controller drives, and then only on the controller's entry.
        assertTrue(EntryHtml.BASE_CSS.contains(".lfg-key{display:none;"))
        assertTrue(EntryHtml.BASE_CSS.contains("html[data-pad] .lfg-entry[data-current] .lfg-key:not(:empty){display:grid}"))
        assertEquals("""lfgPad({"listen":"Y","card":"A","update":"Start"});""", EntryHtml.padScript(PadKeys.of(0, swapConfirm = false)))
        assertEquals("lfgPad(null);", EntryHtml.padScript(null))
        val head = EntryHtml.listHead(emptyList(), Palette.of(Palette.PINK, Palette.THEME_DARK, systemDark = true))
        assertTrue(head.contains("function lfgPad"))
    }

    @Test
    fun theRowAlongTheTopSaysWhichEntryAShoulderButtonStepsTo() {
        val entries = listOf(Entry(expression = "灯台", reading = "とうだい"), Entry(expression = "灯", reading = "あかり"), Entry(expression = "灯", reading = "ひ"), Entry(expression = "台", reading = "だい"))
        // Entries written the same go by their readings.
        assertEquals(EntryPager.Row(listOf("灯台", "あかり", "ひ", "台"), 0), EntryPager.row(entries, 0))
        // It starts one before the controller's entry, so that one is never cut off the end.
        assertEquals(EntryPager.Row(listOf("あかり", "ひ", "台"), 1), EntryPager.row(entries, 2))
        assertEquals("3 of 4", EntryPager.count(entries, 2))
        // One entry has nothing to step to.
        assertNull(EntryPager.row(entries.take(1), 0))
        assertNull(EntryPager.row(emptyList(), 0))
    }

    @Test
    fun aSchemeThatComesOneWayIsThatWayInEitherTheme() {
        // Miku has both.
        assertNull(Palette.fixed(Palette.MIKU))
        assertTrue(Palette.of(Palette.MIKU, Palette.THEME_DARK, systemDark = false).dark)
        assertFalse(Palette.of(Palette.MIKU, Palette.THEME_LIGHT, systemDark = true).dark)
        for (scheme in listOf(Palette.BUNKO, Palette.ISLAND)) {
            assertEquals(false, Palette.fixed(scheme))
            assertFalse(scheme, Palette.of(scheme, Palette.THEME_DARK, systemDark = true).dark)
        }
        for (scheme in listOf(Palette.PHANTOM, Palette.SHEIKAH)) {
            assertEquals(true, Palette.fixed(scheme))
            assertTrue(scheme, Palette.of(scheme, Palette.THEME_LIGHT, systemDark = false).dark)
        }
        assertNull(Palette.fixed(Palette.PINK))
        // A name unknown is pink.
        assertEquals(Palette.of(Palette.PINK, Palette.THEME_DARK, systemDark = true), Palette.of("gone", Palette.THEME_DARK, systemDark = true))
    }

    /** WCAG contrast of two ARGB colours. */
    private fun contrast(a: Int, b: Int): Double {
        fun channel(v: Int): Double = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        fun light(c: Int) = 0.2126 * channel(c shr 16 and 0xFF) + 0.7152 * channel(c shr 8 and 0xFF) + 0.0722 * channel(c and 0xFF)
        val (hi, lo) = listOf(light(a), light(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test
    fun theNewSchemesCanBeRead() {
        val schemes = listOf(Palette.MIKU, Palette.BUNKO, Palette.PHANTOM, Palette.SHEIKAH, Palette.ISLAND)
        val palettes = schemes.flatMap { listOf(Palette.of(it, Palette.THEME_DARK, systemDark = true), Palette.of(it, Palette.THEME_LIGHT, systemDark = false)) }.distinct()
        assertEquals(6, palettes.size)
        for (p in palettes) {
            val name = "bg %06x".format(p.bg and 0xFFFFFF)
            for (ground in listOf(p.bg, p.surface)) {
                assertTrue("$name text", contrast(p.text, ground) >= 4.5)
                assertTrue("$name dim", contrast(p.dim, ground) >= 4.5)
                assertTrue("$name accent", contrast(p.accent, ground) >= 4.5)
            }
            // The card button's and a dictionary's name: the accent on its soft ground.
            assertTrue("$name accent on soft", contrast(p.accent, p.soft) >= 4.5)
            assertTrue("$name button", contrast(p.onFill, p.fill) >= 4.5)
            assertTrue("$name frequency", contrast(p.freqNameText, p.freqName) >= 4.5)
            assertTrue("$name chip", contrast(p.text, p.chip) >= 4.5)
            // The mark on a button: the ground's colour on the text's.
            assertTrue("$name key", contrast(p.bg, p.text) >= 4.5)
        }
    }
}
