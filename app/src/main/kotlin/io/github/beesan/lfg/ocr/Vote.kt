// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ocr

import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.TextLine

/**
 * A vote between readings of one picture. ScreenAI has read it and so has VOCR, which looks at every
 * picture anyway: where the two give a row the same text it is taken as it is, and where they do not
 * ScreenAI reads that part a second time ([again]) and the text two of the three agree on is kept.
 * When all three differ, ScreenAI's first stays.
 *
 * Columns are ScreenAI's alone: VOCR reads none, so there is nobody to agree with.
 *
 * Every reading is given cleaned ([TextClean]), so that two readers are not taken to differ over the width of a mark.
 *
 * Measured on 1,610 rows of 679 real screens of games VOCR never learnt from: see the README, "How well it reads real games".
 */
object Vote {
    /** A place on the picture the readers do not agree on: the rows of the first reading there, and VOCR's. */
    class Doubt(val first: List<TextLine>, val second: List<TextLine>) {
        val box: Box = (first + second).map { it.box }.reduce(Box::union)
    }

    /**
     * Where [first], ScreenAI's rows, and [second], VOCR's, differ. The two cut rows differently (a name
     * and what is said beside it are one row to one of them), so what lies on the same row of the screen
     * is compared together. A row only one of them saw is no doubt: a second look at it has nobody to agree with.
     */
    fun doubts(first: List<TextLine>, second: List<TextLine>): List<Doubt> {
        val rows = first.filter { !it.vertical }
        val others = second.filter { !it.vertical && it.text.isNotBlank() }.toMutableList()
        val out = ArrayList<Doubt>()
        val left = rows.toMutableList()
        while (left.isNotEmpty()) {
            val mine = arrayListOf(left.removeAt(0))
            val theirs = ArrayList<TextLine>()
            // Each row found on either side may bring in another of the other's.
            do {
                val more = others.filter { o -> mine.any { sameRow(it.box, o.box) } }
                others.removeAll(more)
                theirs += more
                val also = left.filter { l -> theirs.any { sameRow(it.box, l.box) } }
                left.removeAll(also)
                mine += also
            } while (more.isNotEmpty() || also.isNotEmpty())
            if (theirs.isNotEmpty() && spelt(mine) != spelt(theirs)) out += Doubt(mine, theirs)
        }
        return out
    }

    /**
     * [first] with each of [doubts] settled by [third], the second reading of those places: its rows
     * go in where they say what VOCR did. They are ScreenAI's, so every character has its box.
     */
    fun settled(first: List<TextLine>, doubts: List<Doubt>, third: List<TextLine>): List<TextLine> {
        val rows = first.toMutableList()
        for (doubt in doubts) {
            val there = third.filter { t -> !t.vertical && doubt.second.any { sameRow(it.box, t.box) } }
            if (there.isEmpty() || spelt(there) != spelt(doubt.second)) continue
            val at = rows.indexOfFirst { it === doubt.first.first() }
            rows.removeAll { row -> doubt.first.any { it === row } }
            rows.addAll(at.coerceIn(0, rows.size), there)
        }
        return rows
    }

    /**
     * The second reading of [doubts] on [frame]: one piece of it round them all, with [ROOM] about it, given to
     * [read] and moved back to where it was. It must not see just what the first did, or it only says the same
     * again: the first is of bands cut close to the text and looked at in the text's size ([Bands]), and this is of a
     * wider cut at the detector's own size. [into] is a buffer to cut into, used when it is large enough.
     */
    inline fun again(frame: Frame, doubts: List<Doubt>, into: IntArray? = null, read: (Frame) -> List<TextLine>): List<TextLine> {
        val all = doubts.map { it.box }.reduce(Box::union)
        val left = (all.left - ROOM).coerceIn(0, frame.width - 1)
        val top = (all.top - ROOM).coerceIn(0, frame.height - 1)
        val right = (all.right + ROOM).coerceIn(left + 1, frame.width)
        val bottom = (all.bottom + ROOM).coerceIn(top + 1, frame.height)
        return read(frame.cut(left, top, right - left, bottom - top, into)).map { it.moved(left, top) }
    }

    /** The room left round what is read again, in pixels: cut closer, ScreenAI reads worse (issue 23). */
    const val ROOM = 60

    /**
     * [rows] without those VOCR saw no text at or near ([found], its boxes): signs, and shapes in the picture that
     * ScreenAI took for text. Near is within the height of the text found, because VOCR often misses the short name
     * over a line it does see. A column stays: VOCR is not to be asked about those.
     */
    fun seen(rows: List<TextLine>, found: List<Box>): List<TextLine> {
        val places = found.map { box ->
            val room = minOf(box.width, box.height)
            Box(box.left - room, box.top - room, box.right + room, box.bottom + room)
        }
        return rows.filter { row -> row.vertical || places.any(row.box::intersects) }
    }

    /** What [rows], all on one row of the screen, say from left to right. A space is no text: VOCR gives none. */
    private fun spelt(rows: List<TextLine>) = rows.sortedBy { it.box.left }.joinToString("") { it.text }.filterNot(Char::isWhitespace)

    /** Whether [a] and [b] are on one row of the screen and share some of it: half the height of the lower one at least. */
    private fun sameRow(a: Box, b: Box): Boolean =
        a.left < b.right && b.left < a.right && 2 * (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)) >= minOf(a.height, b.height)
}
