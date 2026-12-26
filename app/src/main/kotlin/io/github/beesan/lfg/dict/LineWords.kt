// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.dict

import io.github.beesan.lfg.core.Furigana
import io.github.beesan.lfg.core.Language

/**
 * A line cut into the words the dictionaries know, the longest match at each place, as stepping by word
 * does; and those words as an AI prompt is told them, so readings come from the dictionaries and not the model.
 */
object LineWords {
    /** A word of the line: where it is, its dictionary form and reading, and the dictionaries that have it. */
    class Word(val start: Int, val end: Int, val expression: String, val reading: String, val sources: List<String> = emptyList())

    /** [text] cut into words; [lookup] gives the best entry for the text starting at a place, or null. */
    suspend fun split(text: String, language: Language, lookup: suspend (String) -> Entry?): List<Word> {
        val found = ArrayList<Word>()
        // Japanese is looked up from any kana or kanji; another language from a letter, or, where spaces or the pack mark words, only from a word's start.
        fun starts(at: Int) = if (language.japanese) Furigana.japanese(text[at]) else
            Character.isLetter(text[at]) && (!(language.wordStart || language.spaced) || at == 0 || !Character.isLetterOrDigit(text[at - 1]))
        var i = 0
        while (i < text.length) {
            if (!starts(i)) {
                i++
                continue
            }
            val entry = lookup(text.substring(i))
            val length = entry?.matched?.length ?: 0
            if (entry == null || length == 0 || !text.startsWith(entry.matched, i)) {
                i++
                continue
            }
            found += Word(i, i + length, entry.expression, entry.reading, entry.sources)
            i += length
        }
        return found
    }

    /** Languages whose writing does not show how a word is said, so the readings are worth sending. */
    fun readable(language: Language) = language == Language.JAPANESE || language == Language.CHINESE

    /** Most words one prompt is told. */
    const val MOST = 40

    /**
     * The words of [text] that have kanji or hanzi, as a prompt's block: each as written, its dictionary form when
     * it differs, and its reading. Empty for a language whose writing shows how it is said, or with nothing to tell.
     */
    fun block(text: String, words: List<Word>, language: Language): String {
        if (!readable(language)) return ""
        val told = words.filter { w -> w.reading.isNotBlank() && text.substring(w.start, w.end).any(Furigana::isKanji) }
            .distinctBy { text.substring(it.start, it.end) }.take(MOST)
        if (told.isEmpty()) return ""
        return buildString {
            append("\n\nThe line's words as LFG's dictionaries read them: as written, its dictionary form after → where that differs, ")
            append("and its reading in 【】. They are usually right: use these readings unless the line plainly reads a word another way.\n<words>\n")
            for (w in told) {
                val surface = text.substring(w.start, w.end)
                append(surface)
                if (w.expression.isNotBlank() && w.expression != surface) append(" → ").append(w.expression)
                append(" 【").append(w.reading).append("】\n")
            }
            append("</words>")
        }
    }
}
