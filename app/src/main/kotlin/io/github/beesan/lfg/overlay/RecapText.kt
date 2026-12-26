// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.overlay

import io.github.beesan.lfg.ask.Recap
import io.github.beesan.lfg.ask.Recapper
import kotlinx.serialization.json.Json

/*
 * A recap as it is told over a game: which of the Recapper's answers each choice is, and what the wheel's card
 * and the lines' screen say while it is written and after.
 */

/** Asks for the recap [what] tells. The scene and what to do go to [onText] as they are written; the story, which comes as JSON, does not. */
internal suspend fun Recapper.tell(what: OverlayHost.RecapOf, gameId: String, gameName: String, onText: (String) -> Unit): String = when (what) {
    OverlayHost.RecapOf.SCENE -> scene(gameId, gameName, onText)
    OverlayHost.RecapOf.NEXT -> next(gameId, gameName, onText)
    OverlayHost.RecapOf.LAST -> Json.decodeFromString<Recap>(write(gameId, gameName).json).last
    OverlayHost.RecapOf.STORY -> Recapper.storyText(Json.decodeFromString<Recap>(write(gameId, gameName).json))
}.ifBlank { error("The recap came back empty. Try again.") }

/**
 * What the recap chosen says: what went wrong, what is written of it so far, or the whole of it. One written again
 * keeps the text it had in sight until there is something new, dimmed, under a word that it is being written.
 */
internal fun recapSays(answer: OverlayHost.Answer?): Pair<String, Tone> = when {
    answer?.error != null -> answer.error to Tone.ACCENT
    answer?.writing != null -> answer.writing!! to Tone.TEXT
    answer?.text != null -> if (answer.busy) "$WRITING\n\n${answer.text}" to Tone.DIM else answer.text to Tone.TEXT
    else -> WRITING to Tone.DIM
}

/** What "What am I meant to do?" says; [waiting] while a recap being written is let finish first. */
internal fun nextSays(answer: OverlayHost.Answer?, waiting: Boolean): Pair<String, Tone> = when {
    waiting -> THINKING to Tone.DIM
    answer?.writing != null -> answer.writing!! to Tone.TEXT
    answer?.busy == true -> THINKING to Tone.DIM
    answer?.error != null -> answer.error to Tone.ACCENT
    answer?.text != null -> answer.text to Tone.TEXT
    else -> THINKING to Tone.DIM
}

/** The colour of a tone on a card over the game. */
internal val Tone.ink: Int
    get() = when (this) {
        Tone.TEXT -> Ink.TEXT
        Tone.DIM -> Ink.DIM
        Tone.ACCENT -> Ink.ACCENT
    }

private const val WRITING = "Writing…"
private const val THINKING = "Thinking…"
