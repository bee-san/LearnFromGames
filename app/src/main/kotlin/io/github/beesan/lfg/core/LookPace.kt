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
 * With pictures from screen capture ([capture]), which Android does not hold back, looks at text that is
 * still coming or being waited on to hold still are [HURRY_MS] apart ([mayHurry]), and a change ends the pause
 * after a much shorter stillness. All else is paced as it is with screenshots.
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

    /** Pictures are screen capture's for now, and come whenever they are asked for. */
    var capture = false
        set(value) {
            if (field != value) {
                field = value
                lull = lullFrom
                spent = 0
            }
        }

    /** When screen capture was last asked for a picture that came. */
    private var capturedAt = ScreenshotLimit.NEVER

    /** The last look's news, whether it was one past something of ours on the game, and when its text will have held still. */
    private var news = false
    private var watched = false
    private var settlesAt = NOT_SETTLING

    /** Looks hurried since text was last read, or the screen last stood still. */
    private var spent = 0

    /**
     * Whether looks at new text are [HURRY_MS] apart. Not for ever: a picture that moves behind the text, and
     * never lets it hold still, is looked at as often as with screenshots after [HURRY_MOST] looks.
     */
    val mayHurry: Boolean get() = capture && spent < HURRY_MOST

    /** The next look is one of those. */
    val hurried: Boolean get() = mayHurry && news && !watched

    private val lullFrom: Long get() = if (capture) CAPTURE_LULL_MS else LULL_MS

    /** How long the screen must have been still for a change on it to end the long pause. */
    var lull = LULL_MS
        private set

    /** The screen has not changed for so long that it is looked at half as often. */
    val resting: Boolean get() = same >= QUIET_AFTER

    /** The pause after a look's work, or 0 while the next look is as soon as can be. */
    private val pause: Long get() = if (resting) LONG_MS else if (quiet >= QUIET_AFTER) PAUSE_MS else 0L

    /** Screen capture gave a picture, asked for at [now]. */
    fun captured(now: Long) {
        capturedAt = now
    }

    /** The earliest a picture can be had, of whichever kind they are now. */
    val soonest: Long get() = if (capture) capturedAt + HURRY_MS else limit.soonest

    /**
     * A look is over: it found the picture as it was when [unchanged], and text not seen before when [news].
     * [read]: text that had held still was read from it. [watched]: something of ours was over the game, and
     * the next look has to show that the text held still between the two. [settlesAt]: when the text now
     * waited on will have held still, if it does.
     */
    fun looked(unchanged: Boolean, news: Boolean, read: Boolean = false, watched: Boolean = false, settlesAt: Long = NOT_SETTLING) {
        same = if (unchanged) same + 1 else 0
        quiet = if (news) 0 else quiet + 1
        if (news) lull = lullFrom
        if (hurried) spent++
        if (read || (unchanged && !news)) spent = 0
        this.news = news
        this.watched = watched
        this.settlesAt = settlesAt
    }

    /** The game was given a button, which may turn its page. */
    fun button(now: Long) {
        // Screen capture tells of the page as it turns, however lately something else moved.
        if (capture) lull = 0L
        wake(now, now + TURN_MS)
    }

    /**
     * The screen has changed, after being still for [stillMs]. Whether that is a reason to look. Something that moves
     * now and then (a clock, a character who blinks) would end every pause, so until there is new text the
     * screen has to have been still for twice as long each time.
     */
    fun changed(now: Long, stillMs: Long): Boolean {
        if (stillMs < lull) return false
        lull = maxOf(lull * 2, lullFrom)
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
        val captured = capturedAt >= beganAt
        // While text is new or something just happened, the next picture is screen capture's, which Android does not hold back.
        val soonest = when {
            // Past something of ours, text that held still is told by two pictures alike: they stay as far apart as screenshots.
            capture && watched -> maxOf(limit.soonest, capturedAt + ScreenshotLimit.GAP_MS)
            capture && (hurried || woken) && !limit.refusedSince(beganAt) -> capturedAt + HURRY_MS
            else -> limit.soonest
        }
        val due = when {
            limit.refusedSince(beganAt) -> limit.soonest
            pause > 0L -> endedAt + pause
            !captured && !limit.askedSince(beganAt) -> endedAt + PAUSE_MS
            hurried -> maxOf(worked(beganAt, endedAt), beganAt + HURRY_MS)
            captured -> maxOf(worked(beganAt, endedAt), capturedAt + ScreenshotLimit.GAP_MS)
            else -> worked(beganAt, endedAt)
        }
        // The look that finds the text has held still comes just as it has, not a little later, nor while one before it is at work.
        // Only once: after a turn that took no picture (the game has gone), or one as late as that, it would be due for ever.
        if (hurried && !woken && captured && settlesAt > capturedAt && settlesAt <= due + maxOf(HURRY_MS / 2, endedAt - beganAt)) return maxOf(settlesAt, endedAt)
        return maxOf(if (woken) minOf(due, wokenFor) else due, soonest)
    }

    /** Where a look takes long, as much time is left to the game as it took. */
    private fun worked(beganAt: Long, endedAt: Long) = endedAt + minOf(endedAt - beganAt, PAUSE_MS)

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

        /** The same with pictures from screen capture, where a look too many costs less than a line seen late. */
        const val CAPTURE_LULL_MS = 300L

        /** From one picture of screen capture to the next while text is new. */
        const val HURRY_MS = 100L

        /** Six seconds of such looks: as long as [SettleDetector] waits for text that never holds still. */
        const val HURRY_MOST = 60

        /**
         * How long text must hold still, looked at every [HURRY_MS]. With screenshots it is 300 ms, but in truth a whole
         * look, 340; at that, a rest in the middle of a page would be taken for its end three times as often.
         */
        const val HURRIED_STILL_MS = 400L

        /** No text is waited on. */
        const val NOT_SETTLING = Long.MAX_VALUE
    }
}
