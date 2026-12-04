// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

/**
 * Whether a line read is in the language being learnt, from what ML Kit's Language ID makes of it
 * (https://developers.google.com/ml-kit/language/identification): with "Every line" on, a line in another
 * language (a Japanese game's English menus, a romanised name) is not sent to be translated.
 *
 * Only a line it is sure of is let go. A short line, one it cannot place, and one the language being learnt
 * is among its guesses for are all translated as before; so is every line of a language it does not know.
 */
object LineLanguage {
    /** Fewer letters than this and Language ID only guesses. */
    const val FEWEST_LETTERS = 4

    /** A guess at least this sure that the line could be the language being learnt keeps it. */
    const val ENOUGH = 0.1f

    /** The tags Language ID gives [language], or null where it does not know the language and is not asked. */
    fun tags(language: Language): Set<String>? = when (language) {
        Language.SERBO_CROATIAN -> setOf("hr", "sr", "bs")
        Language.TAGALOG -> setOf("fil", "tl")
        // Ancient Greek reads as Greek to it, and is close enough to be kept.
        Language.ANCIENT_GREEK -> setOf("el")
        Language.ASSYRIAN_NEO_ARAMAIC, Language.OLD_IRISH -> null
        // He and iw are the same language under two tags.
        else -> setOf(language.tag)
    }

    /**
     * The line is in another language than [learning], by [guesses] (Language ID's tags with how sure it is of each,
     * surest first): it is not translated by itself.
     */
    fun elsewhere(text: String, learning: Language, guesses: List<Pair<String, Float>>): Boolean {
        val ours = tags(learning) ?: return false
        if (text.count { it.isLetter() } < FEWEST_LETTERS) return false
        val top = guesses.firstOrNull()?.first ?: return false
        if (top == "und") return false
        if (guesses.any { (tag, sure) -> tag in ours && sure >= ENOUGH }) return false
        if (learning == Language.JAPANESE) {
            // Kana is Japanese's own; kanji alone is taken for Chinese.
            if (text.any { it in 'ぁ'..'ヿ' }) return false
            if (top == "zh") return false
        }
        return true
    }
}
