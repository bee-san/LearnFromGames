// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

/**
 * When Android gives a screenshot next. It refuses one asked for 333 ms or less after the last it
 * granted, whoever in the service asked, so all of them are noted here. A refused one does not count:
 * the wait still runs from the last one granted.
 *
 * Times are uptimes in milliseconds. Used on the main thread only.
 */
class ScreenshotLimit {
    private var askedAt = NEVER
    private var askedBefore = NEVER
    private var refusedAt = NEVER

    /** One was asked for. [now] is once Android has been told, so that its own clock cannot be behind. */
    fun asked(now: Long) {
        askedBefore = askedAt
        askedAt = now
    }

    /** The one asked for last came too soon. */
    fun refused(now: Long) {
        askedAt = askedBefore
        refusedAt = now
    }

    fun askedSince(ms: Long) = askedAt >= ms

    fun refusedSince(ms: Long) = refusedAt >= ms

    /** The earliest the next one is worth asking for. */
    val soonest: Long get() = maxOf(askedAt + GAP_MS, refusedAt + RETRY_MS)

    companion object {
        internal const val NEVER = Long.MIN_VALUE / 2

        /** From one screenshot to the next: a little over what Android asks for. */
        const val GAP_MS = 340L

        /** How soon a refused one is asked for again: the last one granted cannot be long past the limit. */
        const val RETRY_MS = 40L
    }
}

/**
 * How long the pause between two looks at the game is.
 *
 * While text is new, looks come as fast as Android gives pictures, counted from one picture to the next.
 * Once there has been no new text for [QUIET_AFTER] looks, the pause is counted from the end of each
 * look's work; and when the picture has not changed either, it is twice as long. A button given to the
 * game, or a change on a screen that was still, cuts the pause short.
 *
 * Times are uptimes in milliseconds. Used on the main thread only.
 */
class LookPace(private val limit: ScreenshotLimit) {
    /** Looks in a row that found the same picture, and that found no new text. */
    private var same = 0
    private var quiet = 0

    /** When a pause was last cut short, when the look it was cut short for is due, and how long the pause was to be. */
    private var wokenAt = ScreenshotLimit.NEVER
    private var wokenFor = ScreenshotLimit.NEVER
    private var wokenPause = 0L

    /** How long the screen must have been still for a change on it to end the long pause. */
    private var lull = LULL_MS

    /** The screen has not changed for so long that it is looked at half as often. */
    val resting: Boolean get() = same >= QUIET_AFTER

    /** The pause after a look's work, or 0 while the next look is as soon as can be. */
    private val pause: Long get() = if (resting) LONG_MS else if (quiet >= QUIET_AFTER) PAUSE_MS else 0L

    /** A look is over: it found the picture as it was when [unchanged], and text not seen before when [news]. */
    fun looked(unchanged: Boolean, news: Boolean) {
        same = if (unchanged) same + 1 else 0
        quiet = if (news) 0 else quiet + 1
        if (news) lull = LULL_MS
    }

    /** The game was given a button, which may turn its page. */
    fun button(now: Long) = wake(now, now + TURN_MS)

    /**
     * The screen has changed, after being still for [stillMs]. Whether that is a reason to look. Something that moves
     * now and then (a clock, a character who blinks) would end every pause, so until there is new text the
     * screen has to have been still for twice as long each time.
     */
    fun changed(now: Long, stillMs: Long): Boolean {
        if (stillMs < lull) return false
        lull *= 2
        wake(now, now)
        return true
    }

    private fun wake(now: Long, due: Long) {
        // The look a button just before this one asked for is not put off by it.
        val awaited = wokenFor > now
        wokenPause = if (awaited) maxOf(wokenPause, pause) else pause
        wokenAt = now
        wokenFor = if (awaited) minOf(wokenFor, due) else due
        same = 0
        quiet = 0
    }

    /** When the next look is due, after one from [beganAt] to [endedAt]. Asked again after [button] or [changed]. */
    fun next(beganAt: Long, endedAt: Long): Long {
        val woken = wokenAt >= endedAt
        val pause = if (woken) maxOf(pause, wokenPause) else pause
        val due = when {
            limit.refusedSince(beganAt) -> limit.soonest
            pause > 0L -> endedAt + pause
            !limit.askedSince(beganAt) -> endedAt + PAUSE_MS
            // Where a look takes long, as much time is left to the game as it took.
            else -> endedAt + minOf(endedAt - beganAt, PAUSE_MS)
        }
        return maxOf(if (woken) minOf(due, wokenFor) else due, limit.soonest)
    }

    companion object {
        /** From the end of one look to the next, when no new text is about or no picture was taken. */
        const val PAUSE_MS = 350L
        private const val LONG_MS = PAUSE_MS * 2

        /** Looks with nothing new, about ten seconds of them, before they come less often. */
        const val QUIET_AFTER = 28

        /** From a button to the look it brings: a game takes a few frames to show the page it turns to. */
        const val TURN_MS = 100L

        /** How long a screen has been still when a change on it says something: longer than most things that keep moving stop for. */
        const val LULL_MS = 1_000L
    }
}
