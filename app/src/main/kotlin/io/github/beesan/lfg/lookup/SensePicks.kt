// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.lookup

import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.dict.GlossaryText

/**
 * Senses picked in an entry before its card is made, as Yomitan's {selected-glossary}: a tap picks one or lets it
 * go, L2 and R2 step one picked sense through the entry, stopping at each dictionary's name and box on the way. A pick is a
 * place in [Entry.glossaries].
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
    /** The places that can be picked: meanings, not a word's written forms. */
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

    /**
     * Where L2 and R2 stop in an entry: a dictionary's name, where A folds it away or opens it, one of its senses, by its
     * place, or a box in it, by its place in [EntryHtml.boxes], where A opens or closes it.
     */
    sealed interface Stop {
        data class Name(val dictionary: String) : Stop
        data class Sense(val place: Int) : Stop
        data class Box(val box: Int) : Stop
    }

    /**
     * Each dictionary's name and then its senses, each with the boxes in it after it, in the order the entry shows them.
     * A dictionary [folded] away is its name alone, and a closed box is one stop, whatever is in it. [turned]: the
     * boxes opened or closed by hand, the rest being as their dictionary has them.
     */
    fun stops(entry: Entry, folded: Set<String> = emptySet(), turned: Map<Int, Boolean> = emptyMap()): List<Stop> {
        val choosable = choosable(entry).toSet()
        val boxes = EntryHtml.boxes(entry)
        fun inSight(box: Int): Boolean = boxes[box].within?.let { isOpen(boxes, it, turned) && inSight(it) } ?: true
        val shown = boxes.indices.filter(::inSight).groupBy { boxes[it].place }
        return entry.glossaries.indices.groupBy { entry.glossaries[it].dictionary }.flatMap { (dictionary, places) ->
            listOf(Stop.Name(dictionary)) + if (dictionary in folded) emptyList() else places.flatMap { place ->
                (if (place in choosable) listOf(Stop.Sense(place)) else emptyList()) + shown[place].orEmpty().map { Stop.Box(it) }
            }
        }
    }

    fun isOpen(boxes: List<EntryHtml.Box>, box: Int, turned: Map<Int, Boolean>): Boolean = turned[box] ?: boxes[box].open

    /** Whether [box] is somewhere inside the box [outer]. */
    fun isIn(boxes: List<EntryHtml.Box>, box: Int, outer: Int): Boolean = generateSequence(boxes[box].within) { boxes[it].within }.any { it == outer }

    /** The stop after [at], or the one before; from none, the first or the last; past either end, none. */
    fun step(stops: List<Stop>, at: Stop?, step: Int): Stop? {
        val from = at?.let { stops.indexOf(it) } ?: -1
        return stops.getOrNull(if (from < 0) (if (step > 0) 0 else stops.size - 1) else from + step)
    }

    /** The picked senses as a card's definition takes them, in the entry's order. */
    fun senses(entry: Entry, picked: Set<Int>): List<String> =
        picked.sorted().mapNotNull { entry.glossaries.getOrNull(it) }.flatMap { GlossaryText.senses(it.glossary) }
}
