// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

import java.text.Normalizer
import java.util.Locale

/**
 * Finding kept lines by their text, for search on the Lines page. Capitals,
 * accents and full or half width make no difference (`ＨＰ` is "hp", `ﾈｺ` is
 * ネコ); か and が stay two letters. SQLite's own LIKE knows capitals of
 * English alone. No Android in it, so tests can run it.
 */
object LineSearch {
    /** How many lines a search shows, as many as the page does without one. */
    const val LIMIT = 300

    /** A kept line as search reads it. */
    class Entry(val id: String, val gameId: String, val text: String) {
        val folded = fold(text)
    }

    /** What a search found: the lines' ids in the order given, and whether there are more than [LIMIT]. */
    data class Found(val ids: List<String>, val more: Boolean)

    /** The lines of [entries] with every word of [query] in them, of one game when [gameId] is given. */
    fun search(entries: List<Entry>, query: String, gameId: String? = null): Found {
        val words = words(query)
        if (words.isEmpty()) return Found(emptyList(), false)
        val ids = entries.asSequence()
            .filter { gameId == null || it.gameId == gameId }
            // The quick look first: where in the line it is, letter by letter, only for the few that pass.
            .filter { entry -> words.all { it in entry.folded } && places(entry.text, words) != null }
            .map { it.id }.take(LIMIT + 1).toList()
        return Found(ids.take(LIMIT), ids.size > LIMIT)
    }

    /** Where the words of [query] are in [text], to mark them; empty when one of them is not there. */
    fun marks(text: String, query: String): List<IntRange> = places(text, words(query)).orEmpty()

    private fun words(query: String): List<String> = fold(query).split(' ').filter { it.isNotEmpty() }

    /** Every place in [text] of each of [words], or null when one has none. */
    private fun places(text: String, words: List<String>): List<IntRange>? {
        val flat = StringBuilder()
        // For each letter of [flat], where the character it came from starts in [text].
        val from = ArrayList<Int>(text.length)
        each(text) { at, letters ->
            flat.append(letters)
            repeat(letters.length) { from += at }
        }
        // Whole characters only: が folds to か and its mark, and is not found by か.
        fun edge(i: Int) = i == 0 || i == flat.length || from[i] != from[i - 1]
        val found = mutableListOf<IntRange>()
        for (word in words) {
            val before = found.size
            var at = flat.indexOf(word)
            while (at >= 0) {
                val end = at + word.length
                val whole = edge(at) && edge(end)
                if (whole) found += from[at] until (if (end == flat.length) text.length else from[end])
                at = flat.indexOf(word, if (whole) end else at + 1)
            }
            if (found.size == before) return null
        }
        return found
    }

    private fun fold(text: String): String = buildString(text.length) { each(text) { _, letters -> append(letters) } }

    private inline fun each(text: String, take: (at: Int, letters: String) -> Unit) {
        var at = 0
        while (at < text.length) {
            val char = text.codePointAt(at)
            take(at, if (char < seen.size) seen[char] ?: folded(char).also { seen[char] = it } else folded(char))
            at += Character.charCount(char)
        }
    }

    /** Each character folded once: a long history is hundreds of thousands of them, and a few thousand different ones. */
    private val seen = arrayOfNulls<String>(0x10000)

    private fun folded(char: Int): String {
        if (Character.isWhitespace(char) || Character.isSpaceChar(char)) return " "
        val apart = Normalizer.normalize(String(Character.toChars(char)), Normalizer.Form.NFKD).filterNot(::accent)
        // Up, then down: ς and σ are one letter, and ß is ss.
        return apart.uppercase(Locale.ROOT).lowercase(Locale.ROOT)
    }

    /** Accents, and the vowel marks Arabic and Hebrew are mostly written without. Not kana's ゛ and ゜, which make another letter. */
    private fun accent(char: Char) = char in '\u0300'..'\u036F' || char in '\u064B'..'\u065F' || char in '\u0591'..'\u05C7'
}
