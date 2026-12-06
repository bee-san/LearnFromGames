// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.lookup

import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.GlossaryText

/**
 * Senses picked in an entry before its card is made, as Yomitan's {selected-glossary}: a tap picks one or lets it
 * go, L2 and R2 step one picked sense through the entry. A pick is a place in [Entry.glossaries].
 */
/** The game's earlier lines, not on screen, that Up past the top of the screen steps through. */
object EarlierLines {
    /**
     * Of [newestFirst] (line ids), the one before [from] when [older], else the one after it. With no line
     * stepped into yet ([inside] false), Up gives the newest and Down nothing. Null when there is none.
     */
    fun step(newestFirst: List<String>, from: String?, inside: Boolean, older: Boolean): String? {
        if (!inside) return if (older) newestFirst.firstOrNull() else null
        val at = newestFirst.indexOf(from).takeIf { it >= 0 } ?: return null
        return newestFirst.getOrNull(if (older) at + 1 else at - 1)
    }
}

/** A word a definition's link pointed at, looked up ([LookupController.followLink]). */
object Linked {
    /**
     * Of a lookup of a link's word, the entries that are that word's: those that matched most of it. A lookup also
     * finds the shorter words its text starts with, which the link did not point at.
     */
    fun whole(entries: List<Entry>): List<Entry> {
        val most = entries.maxOfOrNull { it.matched.length } ?: return emptyList()
        return entries.filter { it.matched.length == most }
    }
}

object SensePicks {
    /** The places that can be picked: meanings, not a word's written forms or the player's own notes. */
    fun choosable(entry: Entry): List<Int> {
        val meanings = entry.meanings.toSet()
        return entry.glossaries.indices.filter { entry.glossaries[it] in meanings }
    }

    private const val PER_ENTRY = 100_000

    /** An entry and a place in it as one number, for a link that carries one ([io.github.beesan.lfg.ui.EntryLink.SENSE]). */
    fun link(entry: Int, place: Int): Int = entry * PER_ENTRY + place
    fun entryOf(link: Int): Int = link / PER_ENTRY
    fun placeOf(link: Int): Int = link % PER_ENTRY

    /** The kanji of a headword, each once, in its order: what X steps through. */
    fun kanjiOf(headword: String): List<Int> = headword.codePoints().toArray().filter { Character.isIdeographic(it) }.distinct()

    fun toggle(now: Set<Int>, place: Int): Set<Int> = if (place in now) now - place else now + place

    /** One sense picked at a time, further on or back; past either end, none. */
    fun step(choosable: List<Int>, now: Set<Int>, step: Int): Set<Int> {
        if (choosable.isEmpty()) return emptySet()
        val at = now.singleOrNull()?.let { choosable.indexOf(it) } ?: -1
        val next = if (at < 0) (if (step > 0) 0 else choosable.size - 1) else at + step
        return if (next in choosable.indices) setOf(choosable[next]) else emptySet()
    }

    /** The picked senses as a card's definition takes them, in the entry's order. */
    fun senses(entry: Entry, picked: Set<Int>): List<String> =
        picked.sorted().mapNotNull { entry.glossaries.getOrNull(it) }.flatMap { GlossaryText.senses(it.glossary) }
}
