// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.lookup

import io.github.beesan.lfg.dict.Entry

/**
 * The row along the top of the popup while the controller drives: the
 * lookup's headwords between L1 and R1, the entry the controller is on
 * marked, so it is seen which entry a shoulder button steps to.
 */
object EntryPager {
    /** The words shown and which of them is the controller's. */
    data class Row(val words: List<String>, val current: Int)

    /**
     * A headword for each entry: its reading where another entry is written the
     * same (灯 as あかり and as ひ). The row starts one before the controller's
     * entry, so that one is never cut off the row's end. Null with fewer than
     * two entries: there is nothing to step to.
     */
    fun row(entries: List<Entry>, current: Int): Row? {
        if (entries.size < 2 || current !in entries.indices) return null
        val shared = entries.groupingBy { it.expression }.eachCount()
        val words = entries.map { e -> if (shared.getValue(e.expression) > 1 && e.reading.isNotEmpty()) e.reading else e.expression }
        val start = (current - 1).coerceAtLeast(0)
        return Row(words.drop(start), current - start)
    }

    /** "2 of 5". */
    fun count(entries: List<Entry>, current: Int): String = "${current + 1} of ${entries.size}"
}
