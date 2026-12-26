// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.core.EntryLook
import io.github.beesan.lfg.core.EntryStyle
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
        val head = EntryHtml.listHead(emptyList(), EntryStyle(EntryLook.CARDS, Palette.of(Palette.PINK, Palette.THEME_DARK, systemDark = true)))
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
        // Miku and Solarized have both.
        assertNull(Palette.fixed(Palette.MIKU))
        assertNull(Palette.fixed(Palette.SOLARIZED))
        assertTrue(Palette.of(Palette.MIKU, Palette.THEME_DARK, systemDark = false).dark)
        assertFalse(Palette.of(Palette.MIKU, Palette.THEME_LIGHT, systemDark = true).dark)
        for (scheme in listOf(Palette.BUNKO, Palette.ISLAND)) {
            assertEquals(false, Palette.fixed(scheme))
            assertFalse(scheme, Palette.of(scheme, Palette.THEME_DARK, systemDark = true).dark)
        }
        for (scheme in listOf(Palette.PHANTOM, Palette.SHEIKAH, Palette.KON)) {
            assertEquals(true, Palette.fixed(scheme))
            assertTrue(scheme, Palette.of(scheme, Palette.THEME_LIGHT, systemDark = false).dark)
        }
        assertNull(Palette.fixed(Palette.PINK))
        // A name unknown is pink.
        assertEquals(Palette.of(Palette.PINK, Palette.THEME_DARK, systemDark = true), Palette.of("gone", Palette.THEME_DARK, systemDark = true))
    }

    private fun contrast(a: Int, b: Int): Double = Palette.contrast(a, b)

    @Test
    fun whatWentWrongCanBeReadInEveryScheme() {
        for ((scheme, _) in Palette.SCHEMES) for (dark in listOf(true, false)) {
            val p = Palette.of(scheme, Palette.THEME_SYSTEM, dark)
            assertTrue("$scheme $dark", contrast(p.warn, p.surface) >= 4.5)
        }
    }

    @Test
    fun theNewSchemesCanBeRead() {
        val schemes = listOf(Palette.MIKU, Palette.BUNKO, Palette.PHANTOM, Palette.SHEIKAH, Palette.ISLAND, Palette.SOLARIZED, Palette.KON)
        val palettes = schemes.flatMap { listOf(Palette.of(it, Palette.THEME_DARK, systemDark = true), Palette.of(it, Palette.THEME_LIGHT, systemDark = false)) }.distinct()
        assertEquals(9, palettes.size)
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
