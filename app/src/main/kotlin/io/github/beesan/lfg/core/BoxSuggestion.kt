// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

/**
 * The dialogue box LFG offers the first time a game is read, as Rubi offers one: where the game's lines have been.
 * Asked once, after a few lines read on the whole screen: Keep, and the game is read in it from then on.
 */
object BoxSuggestion {
    /** Lines read on the whole screen before a box is offered. */
    const val LINES = 6

    /** Of the lines looked at, at least this share must sit in the one place: a game whose text moves about is left whole. */
    private const val SHARE = 0.65

    /** A box larger than this share of the screen saves nothing over reading it whole. */
    private const val MOST_OF_SCREEN = 0.6

    /**
     * The box to offer for a game whose last lines were read at [boxes] on a screen [width] by [height], or null when
     * they are too few, scattered, or already fill most of the screen. The box has a little room round the lines.
     */
    fun from(boxes: List<Box>, width: Int, height: Int): Box? {
        if (boxes.size < LINES || width <= 0 || height <= 0) return null
        // Each line with those it shares rows or columns with: the largest such group is the dialogue's place.
        val group = boxes.map { b -> boxes.filter { near(b, it, height) } }.maxBy { it.size }
        if (group.size < boxes.size * SHARE) return null
        val round = group.reduce(Box::union)
        val room = height / ROOM
        val box = Box(
            (round.left - room).coerceAtLeast(0), (round.top - room).coerceAtLeast(0),
            (round.right + room).coerceAtMost(width), (round.bottom + room).coerceAtMost(height),
        )
        if (box.width < DialogueBox.MIN || box.height < DialogueBox.MIN) return null
        if (box.width.toLong() * box.height > width.toLong() * height * MOST_OF_SCREEN) return null
        return box
    }

    /** Two lines are in the same place when they overlap, or one is just under the other, as a dialogue's rows are. */
    private fun near(a: Box, b: Box, height: Int): Boolean {
        val gap = height / ROOM
        val across = a.left < b.right && b.left < a.right
        val down = a.top - gap < b.bottom && b.top - gap < a.bottom
        return across && down
    }

    /** The room round the lines is the screen's height over this. */
    private const val ROOM = 30
}
