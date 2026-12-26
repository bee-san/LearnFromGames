// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.core.EntryLook
import io.github.beesan.lfg.core.EntryStyle
import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EntryLookTest {
    private val folder = File("src/main/assets/looks")
    private fun file(look: EntryLook) = File(folder, "${look.id}.css").readText()

    private fun app(scheme: String, dark: Boolean) = Palette.of(scheme, if (dark) Palette.THEME_DARK else Palette.THEME_LIGHT, systemDark = dark)

    /** Every look in every colour it can be drawn in, by hand and with the app's. */
    private fun everyStyle(strong: Boolean): Map<String, EntryStyle> = buildMap {
        for ((scheme, _) in Palette.SCHEMES) for (dark in listOf(true, false)) for (chosen in EntryLook.entries.map { it.id } + EntryLook.MATCH) {
            put("$chosen in $scheme ${if (dark) "dark" else "light"}", EntryStyle.of(chosen, scheme, app(scheme, dark), strong))
        }
    }

    @Test
    fun theLookGoesWithTheAppsColoursUnlessOneIsPicked() {
        assertEquals(EntryLook.MATCH, Prefs().entryLook)
        val pink = app(Palette.PINK, dark = true)
        assertEquals(EntryStyle(EntryLook.CARDS, pink), EntryStyle.of(EntryLook.MATCH, Palette.PINK, pink))
        // Matched, the colours are always the app's, whatever the look has of its own.
        val bunko = app(Palette.BUNKO, dark = false)
        assertEquals(EntryStyle(EntryLook.BOOK, bunko), EntryStyle.of(EntryLook.MATCH, Palette.BUNKO, bunko))
        assertEquals(EntryLook.PLAIN, EntryLook.matching(Palette.MONO))
        assertEquals(EntryLook.PLAIN, EntryLook.matching(Palette.KON))
        // Picked by hand it stays, whatever the colours.
        for ((scheme, _) in Palette.SCHEMES) assertEquals(EntryLook.LARGE, EntryStyle.of("large", scheme, pink).look)
        // One a later version had, in a backup: the one that goes with the colours.
        assertEquals(EntryLook.CARDS, EntryStyle.of("gone", Palette.PINK, pink).look)
        assertNull(EntryLook.named(EntryLook.MATCH))
    }

    @Test
    fun aLookPickedByHandBringsItsColoursAndTheOthersTakeTheApps() {
        val dark = app(Palette.PINK, dark = true)
        val light = app(Palette.PINK, dark = false)
        for (look in listOf(EntryLook.CARDS, EntryLook.COMPACT, EntryLook.LARGE, EntryLook.PLAIN)) assertSame(dark, look.palette(dark))
        // Book is light or dark as the app is; Black is black in either.
        assertTrue(EntryLook.BOOK.palette(dark).dark)
        assertFalse(EntryLook.BOOK.palette(light).dark)
        assertEquals(EntryLook.BLACK.palette(dark), EntryLook.BLACK.palette(light))
        assertTrue(EntryLook.BLACK.palette(light).dark)
    }

    @Test
    fun everyLookIsOneStylesheetThatKeepsItsNotice() {
        assertEquals(EntryLook.entries.filter { it != EntryLook.CARDS }.map { "${it.id}.css" }.toSet(), folder.list()!!.toSet())
        for (look in EntryLook.entries - EntryLook.CARDS) {
            val text = file(look)
            assertTrue(look.id, text.startsWith("/* SPDX-FileCopyrightText: Readers contributors\n"))
            assertTrue(look.id, text.contains("SPDX-License-Identifier: GPL-2.0-or-later"))
            assertTrue(look.id, text.contains("Adapted from Furoshiki's"))
            val css = EntryHtml.lookCss(text)
            assertFalse(look.id, css.contains("*/") || css.contains("</") || css.contains("url("))
            assertEquals(look.id, css.count { it == '{' }, css.count { it == '}' })
            // Colours are the palette's, or named at the top of the sheet: none is hidden in a rule.
            assertFalse(look.id, Regex("#[0-9a-fA-F]{3,8}\\b|rgba?\\(").containsMatchIn(css.replace(Regex("^:root\\{[^}]*\\}"), "")))
        }
    }

    @Test
    fun theLooksSheetGoesAfterTheAppsAndBeforeTheDictionaries() {
        val style = EntryStyle.of("book", Palette.PINK, app(Palette.PINK, dark = false))
        val own = listOf(EntryHtml.Style("JMdict", ".x{color:red}"))
        val css = EntryHtml.lookCss(file(EntryLook.BOOK))
        for (page in listOf(EntryHtml.listHead(own, style, css), EntryHtml.page(Entry(expression = "光"), own, look = style, css = css))) {
            assertTrue(page.contains(":root{color-scheme:light;--bg:#f5efe1;"))
            val order = listOf(EntryHtml.BASE_CSS, css, "[data-dictionary=\"JMdict\"] .x").map { page.indexOf(it) }
            assertTrue("$order", order[0] > 0 && order == order.sorted())
        }
    }

    @Test
    fun everyLookCanBeReadInEveryColour() {
        for ((name, style) in everyStyle(strong = false)) {
            val p = style.palette
            for (ground in listOf(p.bg, p.surface)) for (c in listOf(p.text, p.dim, p.accent)) {
                assertTrue("$name: %06x on %06x".format(c and 0xFFFFFF, ground and 0xFFFFFF), Palette.contrast(c, ground) >= 4.5)
            }
        }
        // The looks' own colours and the newest schemes, over a game that shows through as much as it does unless changed, at its brightest or darkest.
        val seen = listOf("book in pink dark", "book in pink light", "black in pink dark", "cards in solarized dark", "cards in solarized light", "cards in kon dark")
        val styles = everyStyle(strong = false)
        for (name in seen) {
            val p = styles.getValue(name).palette
            val ground = Palette.mix(p.bg, Palette.c(if (p.dark) 0xFFFFFF else 0x000000), Prefs().popupSeeThrough)
            for (c in listOf(p.text, p.dim, p.accent, p.ok)) assertTrue("$name: %06x through".format(c and 0xFFFFFF), Palette.contrast(c, ground) >= 4.5)
        }
    }

    @Test
    fun highContrastMakesEveryLookStandOut() {
        for ((name, style) in everyStyle(strong = true)) {
            assertTrue(name, style.strong)
            val p = style.palette
            assertEquals(name, if (p.dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(), p.text)
            for (ground in listOf(p.bg, p.surface, p.chip)) for (c in listOf(p.text, p.dim, p.border)) assertTrue(name, Palette.contrast(c, ground) >= Palette.STRONG)
            for (ground in listOf(p.bg, p.surface, p.soft)) assertTrue(name, Palette.contrast(p.accent, ground) >= Palette.STRONG)
            for (ground in listOf(p.bg, p.surface, p.okSoft)) assertTrue(name, Palette.contrast(p.ok, ground) >= Palette.STRONG)
            assertTrue(name, Palette.contrast(p.freqNameText, p.freqName) >= Palette.STRONG)
        }
        // The colours a sheet names itself do as they are.
        val black = EntryLook.BLACK.palette(app(Palette.PINK, dark = true))
        val named = Regex("--[a-z]+:#([0-9a-f]{6})").findAll(file(EntryLook.BLACK)).map { Palette.c(it.groupValues[1].toLong(16)) }.toList()
        assertEquals(5, named.size)
        for (c in named) assertTrue(Palette.contrast(c, black.bg) >= Palette.STRONG)
        assertEquals(21.0, Palette.contrast(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 0.001)
        // The page's own fixed colours change with it.
        val page = EntryHtml.listHead(emptyList(), EntryStyle.of("cards", Palette.PINK, app(Palette.PINK, dark = true), strong = true))
        assertTrue(page.contains(".lfg-graph[data-pitch]{color:var(--text)!important}"))
    }
}
