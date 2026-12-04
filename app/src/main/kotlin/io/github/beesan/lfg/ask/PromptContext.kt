// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ask

import io.github.beesan.lfg.data.GameLine

/**
 * What a prompt is told beside the lines it is about, as blocks to put after them: the characters the
 * lines name, from the game's visual novel on VNDB, so names come out the same each time and the
 * speaker is known; and the line's words as the dictionaries read them, so readings are not guessed.
 * Each is empty when there is nothing to tell, and never throws.
 */
interface PromptContext {
    /** The characters named in [lines] of the game of [gameId]. */
    suspend fun cast(gameId: String, lines: List<String>): String

    /**
     * The characters to tell Ask, which asks of the game as a whole: those [cast] gives, or with spoilers shown in
     * Settings › Character names, those the [question] names and the main cast as well.
     */
    suspend fun askCast(gameId: String, lines: List<String>, question: String): String = cast(gameId, lines)

    /** [line]'s words with their readings, where its writing does not show them. */
    suspend fun words(line: GameLine): String

    /** Nothing told: for tests, and for asking without the app. */
    object None : PromptContext {
        override suspend fun cast(gameId: String, lines: List<String>) = ""
        override suspend fun words(line: GameLine) = ""
    }
}
