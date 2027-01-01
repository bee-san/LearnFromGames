// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

/**
 * The app's colours, as ARGB ints, for one colour scheme in light or dark.
 * Dark is true black in the first four, for AMOLED screens. Every surface
 * draws from one of these: the app's screens, the views over a game, the
 * entry pages and the widgets. The pitch-accent colours are not here: they
 * mean something, so they stay the same in every scheme.
 *
 * A scheme named after something comes as that thing is: Bunko and Island
 * are light only, Phantom, Sheikah and Kon dark only ([fixed]), whatever the
 * theme says. Blood, Miku and Solarized have both.
 */
data class Palette(
    val dark: Boolean,
    val bg: Int,
    /** Cards and other raised areas. */
    val surface: Int,
    /** Wells below the background, such as a text field. */
    val sunken: Int,
    val border: Int,
    val borderStrong: Int,
    val text: Int,
    val dim: Int,
    /** Links, the marked word, outlined buttons. */
    val accent: Int,
    /** A primary button, and the text on it. Its edge is [edge]. */
    val fill: Int,
    val onFill: Int,
    /** A disabled button, and the card button's ground. */
    val soft: Int,
    val ok: Int,
    val okSoft: Int,
    val warn: Int,
    val error: Int,
    /** The Today widget's rings, outside in: time, characters, cards. */
    val ringTime: Int,
    val ringChars: Int,
    val ringCards: Int,
    /** Small grey chips: the audio button, a frequency's value. */
    val chip: Int,
    /** A frequency dictionary's name chip. */
    val freqName: Int,
    val freqNameText: Int,
) {
    /** The accent at a quarter strength: behind the marked word. */
    val wash: Int get() = (accent and 0x00FFFFFF) or (0x3D shl 24)

    /** The edge of what [fill] fills: the accent where the fill itself hardly stands out (Miku and Island in light). */
    val edge: Int get() = if (listOf(bg, surface, sunken).all { contrast(fill, it) >= CONTROL }) fill else accent

    /**
     * The same colours for someone who asked Android for high contrast: text
     * in black or white, and every other colour that words or edges are drawn
     * in brought towards that until it stands out [STRONG] to 1 from each
     * ground it is on.
     */
    fun strong(): Palette {
        val ink = c(if (dark) 0xFFFFFF else 0x000000)
        fun clear(colour: Int, vararg grounds: Int): Int =
            (0..100 step 5).map { mix(colour, ink, it) }.first { now -> now == ink || grounds.all { contrast(now, it) >= STRONG } }
        val quiet = clear(dim, bg, surface, soft, chip)
        return copy(
            text = ink, dim = quiet, border = quiet, borderStrong = quiet, accent = clear(accent, bg, surface, soft),
            ok = clear(ok, bg, surface, okSoft), warn = clear(warn, bg, surface), error = clear(error, bg, surface),
            freqName = chip, freqNameText = ink,
        )
    }

    companion object {
        const val BLOOD = "blood"
        const val PINK = "pink"
        const val MONO = "mono"
        const val AMBER = "amber"
        const val TEAL = "teal"
        const val PURPLE = "purple"
        const val MIKU = "miku"
        const val BUNKO = "bunko"
        const val PHANTOM = "phantom"
        const val SHEIKAH = "sheikah"
        const val ISLAND = "island"
        const val SOLARIZED = "solarized"
        const val KON = "kon"

        /** The least contrast of words with what they are on, and of what a control is seen by: WCAG's AA. */
        const val WORDS = 4.5
        const val CONTROL = 3.0

        /** The least contrast of what [strong] draws: WCAG's AAA. */
        const val STRONG = 7.0

        /** WCAG's contrast of two colours, from 1 to 21. */
        fun contrast(a: Int, b: Int): Double {
            fun channel(v: Int): Double = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
            fun light(c: Int) = 0.2126 * channel(c shr 16 and 0xFF) + 0.7152 * channel(c shr 8 and 0xFF) + 0.0722 * channel(c and 0xFF)
            val one = light(a)
            val other = light(b)
            return (maxOf(one, other) + 0.05) / (minOf(one, other) + 0.05)
        }

        /** [a] with [percent] of [b] in it. */
        fun mix(a: Int, b: Int, percent: Int): Int {
            fun part(shift: Int) = ((a shr shift and 0xFF) * (100 - percent) + (b shr shift and 0xFF) * percent) / 100 shl shift
            return (0xFF shl 24) or part(16) or part(8) or part(0)
        }

        /** The schemes in the order Settings lists them, with their names. */
        val SCHEMES = listOf(
            BLOOD to "Blood", PINK to "Pink", MONO to "Mono", AMBER to "Amber", TEAL to "Teal", PURPLE to "Purple",
            MIKU to "Miku", BUNKO to "Bunko", PHANTOM to "Phantom", SHEIKAH to "Sheikah", ISLAND to "Island",
            SOLARIZED to "Solarized", KON to "Kon",
        )

        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"

        /** [theme] is one of the THEME_ values; [systemDark] is what the system is set to, for [THEME_SYSTEM]. */
        fun of(scheme: String, theme: String, systemDark: Boolean): Palette {
            val dark = when (theme) {
                THEME_LIGHT -> false
                THEME_DARK -> true
                else -> systemDark
            }
            val asked = if (dark) DARK else LIGHT
            // A scheme that comes one way only is that way in either theme.
            return asked[scheme] ?: (if (dark) LIGHT else DARK)[scheme] ?: asked.getValue(PINK)
        }

        /** True for a scheme that is always dark, false for one always light, null for one that follows the theme. */
        fun fixed(scheme: String): Boolean? = when {
            scheme in DARK && scheme in LIGHT -> null
            scheme in DARK -> true
            scheme in LIGHT -> false
            else -> null
        }

        internal fun c(hex: Long) = (hex or 0xFF000000).toInt()

        private val DARK = mapOf(
            // Black, grey and blood red, the same as the desktop app's Blood.
            BLOOD to Palette(
                true, c(0x0A0A0A), c(0x161616), c(0x101010), c(0x2B2B2B), c(0x666666), c(0xF2F2F2), c(0xA2A2A2),
                c(0xFF4258), c(0xEA2440), c(0x0A0A0A), c(0x311217), c(0x7FA58D), c(0x16211A), c(0xC29A65), c(0xFF4258),
                c(0xFF4258), c(0xF2F2F2), c(0x8A8A8A), c(0x232323), c(0x2B2B2B), c(0xF2F2F2),
            ),
            PINK to Palette(
                true, c(0x000000), c(0x0F0D0E), c(0x000000), c(0x2E2A2C), c(0x645D61), c(0xF5EFF2), c(0xA39AA0),
                c(0xFF85B8), c(0xFF85B8), c(0x2A0614), c(0x2A0E1B), c(0x5FD38D), c(0x0E2117), c(0xE0B46A), c(0xF08A8C),
                c(0xFF85B8), c(0xFFC46B), c(0x7AB8FF), c(0x1C181A), c(0x3A1426), c(0xFFD1E6),
            ),
            MONO to Palette(
                true, c(0x000000), c(0x0C0C0D), c(0x000000), c(0x2A2A2D), c(0x5E5E62), c(0xF2F2F2), c(0x9A9AA0),
                c(0xF2F2F2), c(0xF2F2F2), c(0x000000), c(0x1C1C1E), c(0x5FD38D), c(0x0E2117), c(0xE0B46A), c(0xF08A8C),
                c(0xF2F2F2), c(0xA1A1A6), c(0x5C5C61), c(0x1C1C1E), c(0x2A2A2D), c(0xF2F2F2),
            ),
            AMBER to Palette(
                true, c(0x000000), c(0x0E0E0F), c(0x000000), c(0x2A2A2E), c(0x605E61), c(0xF0EEE9), c(0x9D9B96),
                c(0xF5A524), c(0xF5A524), c(0x1A1100), c(0x241906), c(0x4CC38A), c(0x0C2117), c(0xE0B46A), c(0xF08A8C),
                c(0xF5A524), c(0x2EC4B6), c(0x6AA6FF), c(0x1A1A1C), c(0x0F3A35), c(0xC9F5EF),
            ),
            TEAL to Palette(
                true, c(0x000000), c(0x0D0F10), c(0x000000), c(0x263033), c(0x546261), c(0xEEF2F2), c(0x95A0A2),
                c(0x3DD6C6), c(0x3DD6C6), c(0x00201D), c(0x072421), c(0x9BE37A), c(0x13220C), c(0xE0B46A), c(0xF08A8C),
                c(0x3DD6C6), c(0xF5A524), c(0xFF7A6B), c(0x16191A), c(0x3A2A0C), c(0xFFD79A),
            ),
            // The colours the app had before schemes: Hachidori's default theme.
            PURPLE to Palette(
                true, c(0x22232C), c(0x2B2B36), c(0x1D1E26), c(0x454653), c(0x747586), c(0xE8E5EB), c(0xAAA8B2),
                c(0xB1A5EE), c(0xA89CE4), c(0x211D30), c(0x353247), c(0x8BB79B), c(0x2B3530), c(0xD1AA71), c(0xD28A8C),
                c(0xB1A5EE), c(0x8BB79B), c(0x6CB8F5), c(0x2F303B), c(0x347D35), c(0xFFFFFF),
            ),
            // Teal and pink on slate, after Hatsune Miku.
            MIKU to Palette(
                true, c(0x1D2224), c(0x262C2F), c(0x171B1D), c(0x244B4A), c(0x3B7F7C), c(0xEEF7F6), c(0x9FB4B3),
                c(0x39C5BB), c(0x39C5BB), c(0x0C2422), c(0x213C3C), c(0x5FD38D), c(0x163326), c(0xE0B46A), c(0xF08A8C),
                c(0x39C5BB), c(0xFF9CCB), c(0x7AB8FF), c(0x2A3033), c(0x482339), c(0xFF9CCB),
            ),
            // Red, black and white, after Persona 5. Dark only.
            PHANTOM to Palette(
                true, c(0x0D0D0D), c(0x1A1A1A), c(0x000000), c(0x333333), c(0xFFFFFF), c(0xFFFFFF), c(0xB0B0B0),
                c(0xFF4D5A), c(0xE60012), c(0xFFFFFF), c(0x3A0A0F), c(0x5FD38D), c(0x0E2117), c(0xE0B46A), c(0xF08A8C),
                c(0xFF4D5A), c(0xFFFFFF), c(0x8A8A8A), c(0x262626), c(0xFFFFFF), c(0x0D0D0D),
            ),
            // Cyan and orange on blue-black, after Breath of the Wild's Sheikah Slate. Dark only.
            SHEIKAH to Palette(
                true, c(0x0E1A22), c(0x142731), c(0x0A141A), c(0x1E3F4C), c(0x37778B), c(0xE6F4F8), c(0x8FB0BD),
                c(0x5FD4F4), c(0x5FD4F4), c(0x06222C), c(0x19343F), c(0x5FD38D), c(0x0E2A22), c(0xE0B46A), c(0xF08A8C),
                c(0x5FD4F4), c(0xF09A3E), c(0xC9A0FF), c(0x1F2A31), c(0x3B3428), c(0xF7B76D),
            ),
            // Ethan Schoonover's Solarized, its greys and its yellow lightened until they can be read.
            SOLARIZED to Palette(
                true, c(0x002B36), c(0x073642), c(0x00212B), c(0x17505E), c(0x6A7D81), c(0xEEE8D5), c(0xA8B5B5),
                c(0xDCAA20), c(0xDCAA20), c(0x231A00), c(0x0B4250), c(0x5FD38D), c(0x0A3B35), c(0xE0B46A), c(0xF59C9D),
                c(0xDCAA20), c(0x35BDB2), c(0x6CB4F0), c(0x0B4250), c(0x0F4A52), c(0xA9E5DF),
            ),
            // Cream on deep indigo (紺): Furoshiki's Kon (its shared/popup/themes/kon.css). Dark only.
            KON to Palette(
                true, c(0x101A3A), c(0x18244D), c(0x0B132C), c(0x35406A), c(0x656F93), c(0xECE5D3), c(0xB0B8D4),
                c(0xFFFFFF), c(0xECE5D3), c(0x101A3A), c(0x24315F), c(0x5FD38D), c(0x15363F), c(0xE0B46A), c(0xF59C9D),
                c(0xECE5D3), c(0x8FB4FF), c(0xE8A0A8), c(0x1E2A57), c(0x2B396D), c(0xDCE3FF),
            ),
        )

        private val LIGHT = mapOf(
            // Blood's light version: pale grey and red, the desktop app's colours on white.
            BLOOD to Palette(
                false, c(0xF4F4F4), c(0xFFFFFF), c(0xEAEAEA), c(0xDCDCDC), c(0x858585), c(0x141414), c(0x5C5C5C),
                c(0xC0132D), c(0xDC1F3A), c(0xFFFFFF), c(0xFBE7EA), c(0x1B6B3F), c(0xE5F4EA), c(0x7A5000), c(0xB3261E),
                c(0xDC1F3A), c(0x141414), c(0x8A8A8A), c(0xECECEC), c(0xE2E2E2), c(0x141414),
            ),
            PINK to Palette(
                false, c(0xF8F2F5), c(0xFFFFFF), c(0xEFE6EB), c(0xEADDE3), c(0x8E8287), c(0x1F1A1D), c(0x675E63),
                c(0xC2185B), c(0xC2185B), c(0xFFFFFF), c(0xFDE7F0), c(0x1B7743), c(0xE5F4EA), c(0x8A5A00), c(0xB3261E),
                c(0xE6508F), c(0xD99000), c(0x2F7FE0), c(0xF6EEF2), c(0xFCD9E8), c(0x7A1240),
            ),
            MONO to Palette(
                false, c(0xF2F2F2), c(0xFFFFFF), c(0xE8E8E8), c(0xDEDEDE), c(0x848487), c(0x111111), c(0x5C5C63),
                c(0x111111), c(0x111111), c(0xFFFFFF), c(0xF0F0F0), c(0x1B7743), c(0xE5F4EA), c(0x8A5A00), c(0xB3261E),
                c(0x111111), c(0x6E6E73), c(0xB4B4B8), c(0xF0F0F0), c(0xE2E2E4), c(0x111111),
            ),
            AMBER to Palette(
                false, c(0xF4F2EE), c(0xFFFFFF), c(0xEAE6DF), c(0xE2DFD8), c(0x86837B), c(0x1D1B16), c(0x66625A),
                c(0x975900), c(0xA86300), c(0xFFFFFF), c(0xFFF3DF), c(0x1B7643), c(0xE3F5EA), c(0x8A5A00), c(0xB3261E),
                c(0xE08E00), c(0x0F9488), c(0x2F6FE0), c(0xF3F1EC), c(0xD5F2EE), c(0x0B4F48),
            ),
            TEAL to Palette(
                false, c(0xF0F4F4), c(0xFFFFFF), c(0xE3EAEA), c(0xD9E1E2), c(0x7E8788), c(0x121718), c(0x5B6567),
                c(0x0B756C), c(0x0B7A70), c(0xFFFFFF), c(0xE0F5F2), c(0x44751A), c(0xEBF5E3), c(0x8A5A00), c(0xB3261E),
                c(0x14A89A), c(0xD98A00), c(0xE0533F), c(0xEEF2F2), c(0xFBE7C4), c(0x5A3D00),
            ),
            PURPLE to Palette(
                false, c(0xF4F3F8), c(0xFFFFFF), c(0xE9E7F1), c(0xDCDAE6), c(0x858391), c(0x1E1D26), c(0x5F5D6B),
                c(0x5B4BC4), c(0x5B4BC4), c(0xFFFFFF), c(0xEEEBFB), c(0x297649), c(0xE6F4EC), c(0x8A5A00), c(0xB3261E),
                c(0x6B5BD2), c(0x2F8F5B), c(0x2A7BD4), c(0xF0EFF5), c(0x2F7D4F), c(0xFFFFFF),
            ),
            MIKU to Palette(
                false, c(0xF3FBFA), c(0xFFFFFF), c(0xE3F4F2), c(0xD5EFEC), c(0x62938E), c(0x1D2A2C), c(0x526A6C),
                c(0x0B6B64), c(0x39C5BB), c(0x06302D), c(0xD5F2F0), c(0x1B7743), c(0xE5F4EA), c(0x8A5A00), c(0xB3261E),
                c(0x39C5BB), c(0xE12885), c(0x2F7FE0), c(0xE3F4F2), c(0xC81F74), c(0xFFFFFF),
            ),
            // Parchment, walnut ink and burnt sienna: Furoshiki's Bunko (its shared/popup/themes/bunko.css). Light only.
            BUNKO to Palette(
                false, c(0xF0E6D2), c(0xF5EFE2), c(0xE6DAC2), c(0xD8CAB0), c(0x8E795B), c(0x2E241B), c(0x685949),
                c(0x7D4520), c(0x7D4520), c(0xFFFFFF), c(0xE4D2BB), c(0x275C3C), c(0xD5D5BF), c(0x7A5200), c(0xA3271E),
                c(0x9C5A2D), c(0x2F6B47), c(0x4A6A8C), c(0xE2D8C5), c(0xE6D5BE), c(0x7D4520),
            ),
            // Cream, brown, teal and yellow, after Animal Crossing. Light only.
            ISLAND to Palette(
                false, c(0xF8F4E3), c(0xFDFCF7), c(0xEFE8D0), c(0xE8DFC6), c(0x8F846C), c(0x4F3D2A), c(0x6F5C47),
                c(0x066A62), c(0x14B5A6), c(0x06302D), c(0xD4EAD9), c(0x1B7743), c(0xE5F4EA), c(0x8A5A00), c(0xB3261E),
                c(0x14B5A6), c(0xE0A800), c(0xE0533F), c(0xEFE8D0), c(0xF5C33B), c(0x4F3D2A),
            ),
            SOLARIZED to Palette(
                false, c(0xFDF6E3), c(0xFFFBF0), c(0xF1EAD5), c(0xE6DFC8), c(0x8A8676), c(0x073642), c(0x4A5D64),
                c(0x6E5200), c(0x6E5200), c(0xFFFFFF), c(0xF3E9C9), c(0x19653D), c(0xE6EFD6), c(0x7A5000), c(0xA8231B),
                c(0xB58900), c(0x2AA198), c(0x268BD2), c(0xEEE8D5), c(0xD8EBE2), c(0x0D4F4A),
            ),
        )
    }
}
