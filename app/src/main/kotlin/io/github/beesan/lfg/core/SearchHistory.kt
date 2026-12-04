// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

/** The words last looked up on Search, newest first, kept a language each. */
object SearchHistory {
    /** How many are kept. */
    const val MAX = 20

    /** [past] with [word] put first: once only, trimmed, and no more than [MAX]. */
    fun add(past: List<String>, word: String): List<String> {
        val w = word.trim().replace('\n', ' ')
        if (w.isEmpty()) return past
        return (listOf(w) + past.filter { it != w }).take(MAX)
    }

    /** The list as it is kept: one a row. */
    fun write(words: List<String>): String = words.joinToString("\n")

    fun read(kept: String?): List<String> = kept.orEmpty().split('\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX)
}
