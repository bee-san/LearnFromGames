// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

import io.github.beesan.lfg.core.Palette.Companion.c

/**
 * How a dictionary entry is set: its type, its layout, and for some its
 * colours. Each is a stylesheet over the same page
 * (`assets/looks/<id>.css`, after the entry page's own CSS), adapted from
 * Furoshiki's popup themes. [CARDS] is the page's own CSS alone.
 *
 * [corner] is how round the popup over a game is, in dp: its frame is a view,
 * not part of the page.
 */
enum class EntryLook(
    val id: String, val label: String, val about: String, val corner: Float,
    private val light: Palette? = null, private val dark: Palette? = null,
) {
    CARDS("cards", "Cards", "A card for each dictionary", 14f),
    COMPACT("compact", "Compact", "Small, to fit more", 6f),
    LARGE("large", "Large", "Big text, easy from a distance", 14f),
    PLAIN("plain", "Plain", "Thin lines, no boxes", 0f),
    BOOK("book", "Book", "Like a printed dictionary", 2f, light = PAPER, dark = BROWN),
    BLACK("black", "Black", "A colour for each kind of text", 0f, dark = SHEET),
    ;

    /** The colours the look is drawn in when picked by hand, for an app in [app]'s: its own, or the app's when it has none. */
    fun palette(app: Palette): Palette = (if (app.dark) dark ?: light else light ?: dark) ?: app

    companion object {
        /** The setting's value for the look that goes with the app's colours. */
        const val MATCH = "match"

        /** The look that goes with a colour scheme. */
        fun matching(scheme: String): EntryLook = when (scheme) {
            Palette.BUNKO -> BOOK
            Palette.MONO, Palette.KON -> PLAIN
            else -> CARDS
        }

        /** Null for [MATCH], and for a name this version does not know. */
        fun named(id: String): EntryLook? = entries.firstOrNull { it.id == id }
    }
}

/** Ivory and vermilion: Furoshiki's Shoin, its grey and its red darkened. */
private val PAPER = Palette(
    false, c(0xF5EFE1), c(0xF9F5EA), c(0xEBE3CF), c(0xD8CCB0), c(0x8F8265), c(0x26211A), c(0x5C503D),
    c(0x9A2A18), c(0x9A2A18), c(0xFFFFFF), c(0xEBE1C8), c(0x275C3C), c(0xDDE3CC), c(0x7A5000), c(0xA3271E),
    c(0x9A2A18), c(0x2F6B47), c(0x4A6A8C), c(0xEBE1C8), c(0xE4D8BB), c(0x26211A),
)

/** Cream on brown: Furoshiki's Paper dark, with a light vermilion. */
private val BROWN = Palette(
    true, c(0x2B2119), c(0x33281F), c(0x221A13), c(0x5A4632), c(0x8A7050), c(0xEFE4CF), c(0xC2B395),
    c(0xF0A088), c(0xF0A088), c(0x2B1109), c(0x45362A), c(0xA5D49A), c(0x33402B), c(0xE0B46A), c(0xF4A6A0),
    c(0xF0A088), c(0xA5D49A), c(0x9DB8D6), c(0x3E3023), c(0x4A3A2B), c(0xEFE4CF),
)

/** Furoshiki's Kuro. The look's stylesheet has a few more colours of its own. */
private val SHEET = Palette(
    true, c(0x000000), c(0x0C0C0C), c(0x000000), c(0x3D3D3D), c(0x6A6A6A), c(0xFFFFFF), c(0xB4B4B4),
    c(0x7BC8FF), c(0x7BC8FF), c(0x00131F), c(0x1E2A33), c(0x9BE29B), c(0x14261A), c(0xFFD75E), c(0xFF9E9E),
    c(0x7BC8FF), c(0xFFD75E), c(0xFF9ECB), c(0x1C1C1C), c(0x1C1C1C), c(0xFF9ECB),
)

/**
 * An entry's look and the colours it is drawn in. [strong]: Android is asked
 * for high contrast text. The entry is a web page, whose text Android does
 * not strengthen as it does the app's own, so its colours are made stronger.
 */
data class EntryStyle(val look: EntryLook, val palette: Palette, val strong: Boolean = false) {
    companion object {
        /** [chosen] is the setting: a look's id, or [EntryLook.MATCH] for the one that goes with [scheme], in the [app]'s colours. */
        fun of(chosen: String, scheme: String, app: Palette, strong: Boolean = false): EntryStyle {
            val picked = EntryLook.named(chosen)
            val palette = picked?.palette(app) ?: app
            return EntryStyle(picked ?: EntryLook.matching(scheme), if (strong) palette.strong() else palette, strong)
        }
    }
}
