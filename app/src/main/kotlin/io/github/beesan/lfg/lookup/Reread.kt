// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.lookup

/** A line read again, its text a little different: a 。 found or lost, one character read as another. */
internal object Reread {
    /** How many characters along a word may have moved and still be the same one. */
    private const val MOVED = 3

    /**
     * Where the word from [start] to [end] of [before] is in [now], the same line read again: the nearest
     * place it is written, no more than [MOVED] characters off; -1 when it is not there.
     */
    fun at(now: String, before: String, start: Int, end: Int): Int {
        if (start < 0 || end <= start || end > before.length) return -1
        val length = end - start
        return (start - MOVED..start + MOVED)
            .filter { it >= 0 && it + length <= now.length && now.regionMatches(it, before, start, length) }
            .minByOrNull { kotlin.math.abs(it - start) } ?: -1
    }
}
