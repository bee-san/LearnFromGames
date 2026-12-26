// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

import java.util.Locale

/**
 * Your own list of known words, as pasted in Settings › Anki: made into words,
 * and asked whether a word of a line is on it. A word on it is known whatever
 * Anki says. No Android in it, so tests can run it.
 */
object KnownWordList {
    /** What sets pasted words apart: a new line, spaces (an ideographic one too), commas and semicolons, Japanese ones too. */
    private val apart = Regex("[\\s\\u3000,，、;；]+")

    /** The words of pasted text, one a line or apart by spaces or commas: each once, in the order given. */
    fun parse(text: String): List<String> = text.split(apart).filter { it.isNotEmpty() }.distinctBy(::key)

    /** The words as the list's page shows them: one a line. */
    fun format(words: Collection<String>): String = words.joinToString("\n")

    /** The form a word is matched by: capitals do not matter. */
    fun key(word: String): String = word.lowercase(Locale.ROOT)

    /**
     * What a word of a line may be written as where it is known: its dictionary
     * form, as the marks are worked out on; and, when the line writes it in kana
     * alone, its reading, so ありがとう is known where the dictionary's form is
     * 有難う, and as the line writes it, so ネコ is known where the dictionary
     * gives 猫, ねこ.
     */
    fun forms(expression: String, reading: String, surface: String): List<String> =
        if (surface.any(Furigana::isKanji)) listOf(expression) else listOf(expression, reading, surface).filter { it.isNotEmpty() }.distinct()

    /** Whether a word of a line is on the list, whose words are [list] as [key] makes them, in any of its [forms]. */
    fun knows(list: Set<String>, expression: String, reading: String, surface: String): Boolean =
        forms(expression, reading, surface).any { key(it) in list }

    /** The list with the word on it, by its dictionary form; or without it, in any of its [forms], when it was there. */
    fun toggled(words: List<String>, expression: String, reading: String, surface: String): List<String> {
        val forms = forms(expression, reading, surface).mapTo(HashSet(), ::key)
        val without = words.filter { key(it) !in forms }
        return if (without.size < words.size) without else words + expression
    }
}
