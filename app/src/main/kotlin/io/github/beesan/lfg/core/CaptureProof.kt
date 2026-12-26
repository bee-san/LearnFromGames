// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

/**
 * Whether screen capture's pictures may stand in for Android's screenshots: only once one of each has been
 * held against the other and they were the same, pixel for pixel.
 *
 * A screenshot is taken between two pictures of screen capture. Where those two are alike the screen stood
 * still, and there the screenshot must be the same as they are. A screen that moves all over says nothing,
 * and is tried again later.
 *
 * Times are uptimes in milliseconds. Used on the main thread only, but for [compare].
 */
class CaptureProof {
    enum class State { UNKNOWN, SAME, GIVEN_UP }

    var state = State.UNKNOWN
        private set

    /** What the last comparison found, or why it was given up; for the report. */
    var said = "not compared yet"
        private set

    private var nextAt = 0L
    private var wait = AGAIN_MS
    private var missing = 0
    private var different = 0

    /** Whether one of each is to be compared at the next look that can spare the time. */
    fun due(now: Long) = state == State.UNKNOWN && now >= nextAt

    /** Screen capture has begun afresh. */
    fun reset() {
        state = State.UNKNOWN
        said = "not compared yet"
        nextAt = 0L
        wait = AGAIN_MS
        missing = 0
        different = 0
    }

    fun compared(found: Compared, now: Long) {
        said = found.toString()
        when (found.same) {
            true -> state = State.SAME
            // Once may be a scene that changed in that very moment.
            false -> if (++different == DIFFERENT_MOST) state = State.GIVEN_UP else again(now)
            null -> again(now)
        }
    }

    /** A picture was asked of screen capture, and it [came] or did not. A few in a row that did not are the last. */
    fun asked(came: Boolean) {
        missing = if (came) 0 else missing + 1
        if (missing < MISSING_MOST) return
        state = State.GIVEN_UP
        said = "screen capture gave no picture $missing times in a row"
    }

    /** Screen capture gave black where the screenshot after it was not: it is compared again before it is used. */
    fun black(now: Long) {
        said = "screen capture gave a black picture of a screen that was not"
        again(now)
    }

    private fun again(now: Long) {
        state = State.UNKNOWN
        nextAt = now + wait
        wait = (wait * 2).coerceAtMost(AGAIN_MOST_MS)
    }

    /**
     * What a comparison found: of [all] pixels, [still] did not change meanwhile, [shown] of them other than
     * black. [differ] of the still ones were not the same in the screenshot, by [most] of 255 at the most.
     */
    class Compared(val all: Int, val still: Int, val shown: Int, val differ: Int, val most: Int) {
        /** Null when it cannot be told: too much moved, or there was nothing to see. */
        val same: Boolean? = when {
            still < all / STILL_LEAST || shown < all / SHOWN_LEAST -> null
            // A cursor that blinked in between was the same before and after.
            differ <= still / BLINK_MOST -> true
            differ >= still / DIFFERENT_LEAST -> false
            else -> null
        }

        override fun toString() = when (same) {
            true -> "the same as a screenshot"
            false -> "not the same as a screenshot"
            null -> "not known yet if the same as a screenshot"
        } + ": $still of $all pixels stood still, $differ of them differ" + if (differ > 0) ", by $most of 255 at most" else ""
    }

    companion object {
        /** Pictures that did not come, in a row, before no more are asked for. */
        const val MISSING_MOST = 3

        /** Comparisons that found another picture before no more are made. */
        const val DIFFERENT_MOST = 2

        /** From a comparison that told nothing to the next, twice as long each time. */
        const val AGAIN_MS = 5_000L
        const val AGAIN_MOST_MS = 80_000L

        private const val STILL_LEAST = 4
        private const val SHOWN_LEAST = 100
        private const val BLINK_MOST = 1_000
        private const val DIFFERENT_LEAST = 20

        /** The [screenshot] against screen capture's pictures from just [before] and just [after] it, each 0xAARRGGBB. */
        fun compare(before: IntArray, screenshot: IntArray, after: IntArray): Compared {
            // Another size: nothing of it is the same.
            if (before.size != screenshot.size || after.size != screenshot.size) return Compared(1, 1, 1, 1, 255)
            var still = 0
            var shown = 0
            var differ = 0
            var most = 0
            for (i in screenshot.indices) {
                val a = before[i]
                if (a != after[i]) continue
                still++
                val b = screenshot[i]
                if ((a or b) and 0xFFFFFF != 0) shown++
                if (a == b) continue
                differ++
                for (shift in 0..24 step 8) most = maxOf(most, kotlin.math.abs((a ushr shift and 0xFF) - (b ushr shift and 0xFF)))
            }
            return Compared(screenshot.size, still, shown, differ, most)
        }
    }
}
