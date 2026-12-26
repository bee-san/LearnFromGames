// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

/**
 * A press of the lookup shortcut over a game: whether lookup opens at once, on the lines read last, or
 * waits for the next picture of the screen because the text on it may be newer than they are. A press
 * where nothing has been read waits as well, for [WAIT_MS]: the text may be about to come.
 *
 * What the screen shows is only known at each look, so a press goes by the last one, and by what
 * happened since: a button given to the game, or a still screen that changed. On settled text there is
 * neither, and lookup opens at once.
 *
 * Times are uptimes in milliseconds. Used on the main thread only.
 */
class LookupPress {
    enum class Answer { OPEN, WAIT, CANCELLED }

    private var pressedAt = NEVER

    /** Whether a press is waiting for the screen to be read. */
    val waiting: Boolean get() = pressedAt != NEVER

    /** When the press that waits was made. */
    val sinceMs: Long get() = pressedAt

    /** Other text than the lines shown was read since the press. */
    private var readSince = false

    /** When the last picture looked at was taken, whether it showed text not read yet, and how many in a row showed no change at all. */
    private var lookedAt = NEVER
    private var unread = false
    private var still = 0

    /** When the last picture was taken that showed a change. */
    private var movedAt = NEVER

    /** When the picture was taken that the lines shown were first read from. */
    private var readAt = NEVER

    /** When the game was last given a button. */
    private var buttonAt = NEVER

    /** A look is over: its picture was taken at [takenAt], [unread] when it shows text not read yet, [same] when nothing on it had changed. */
    fun looked(takenAt: Long, unread: Boolean, same: Boolean) {
        lookedAt = takenAt
        this.unread = unread
        still = if (same) still + 1 else 0
        if (!same || movedAt == NEVER) movedAt = takenAt
    }

    /** Other lines than before are shown, read from the picture taken at [takenAt]. */
    fun read(takenAt: Long) {
        readAt = takenAt
        readSince = true
    }

    /** The game was given a button, which may have turned its page. */
    fun button(now: Long) {
        buttonAt = now
    }

    /**
     * The shortcut was pressed. [lines]: there are lines to look up in. [changedAt]: when the screen
     * last changed, where that is known (screen capture). A second press takes back one that waits.
     */
    fun press(now: Long, lines: Boolean, changedAt: Long? = null): Answer {
        if (waiting) {
            cancel()
            return Answer.CANCELLED
        }
        if (lines && !newer(changedAt)) return Answer.OPEN
        pressedAt = now
        readSince = false
        return Answer.WAIT
    }

    /** Whether the text on the screen may be newer than the lines read last. */
    private fun newer(changedAt: Long?): Boolean =
        unread ||
            // A button went to the game, and no picture has been taken since its page could have turned.
            (buttonAt != NEVER && buttonAt > readAt && lookedAt < buttonAt + TURNS_MS) ||
            // A screen that was quite still has changed. One with something always moving says nothing by it.
            (changedAt != null && still >= STILL_LOOKS && lookedAt - movedAt >= STILL_MS && changedAt > lookedAt)

    /**
     * Whether lookup opens now for the press that waits: there are [lines], and either they were read
     * since, or a picture taken since shows that they are what is on the screen.
     */
    fun ready(lines: Boolean): Boolean = waiting && lines && (readSince || (lookedAt >= pressedAt && !unread))

    /** The press is done with: lookup opened, or it was not to be. */
    fun cancel() {
        pressedAt = NEVER
    }

    companion object {
        private const val NEVER = Long.MIN_VALUE

        /** How long a press waits for text. Android gives a picture every third of a second, so this is three of them and time to read the last. */
        const val WAIT_MS = 1_200L

        /** How long after a button a game may still show the page before. */
        const val TURNS_MS = 300L

        /** Looks in a row, over a second of them, that found nothing changed: a cursor that blinks does not make as many. */
        const val STILL_LOOKS = 3
        const val STILL_MS = 1_000L
    }
}
