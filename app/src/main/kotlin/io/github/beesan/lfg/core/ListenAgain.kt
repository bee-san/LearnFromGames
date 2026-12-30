// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

/**
 * When a new recorder is worth beginning, by how many sounds are playing.
 *
 * One more sound than before may be one the recorder does not hear (see `SoundService`). But a new
 * recorder makes Android cut off the sounds of some games (Peanuts Native's, any that uses AAudio), which
 * open them again at once: the count falls and rises though nothing new plays. Taken for a new sound,
 * that began another recorder, and so on without end, with the game's sound cut several times a second.
 * So for [SETTLE_MS] after a recorder began the count is only watched, and then held against what it was.
 *
 * Times are uptimes in milliseconds. Used on the main thread only.
 */
class ListenAgain {
    private var playing = 0
    private var begunAt = Long.MIN_VALUE / 2

    /** How many were playing when the recorder began. */
    private var before = 0

    /** A sound began that was not one coming back: a new recorder is wanted. */
    private var wanted = false

    /** A recorder begins at [now]. */
    fun begun(now: Long) {
        begunAt = now
        before = playing
        wanted = false
    }

    /** [count] sounds are playing now. Gives when to ask [due], or null when nothing more is playing. */
    fun playing(count: Int, now: Long): Long? {
        val more = count > playing
        playing = count
        if (!more) return null
        val settled = begunAt + SETTLE_MS
        if (now >= settled) wanted = true
        return maxOf(now, settled)
    }

    /** Whether to begin a new recorder, asked at the time [playing] gave. */
    fun due(): Boolean = wanted || playing > before

    companion object {
        /** Peanuts Native's sounds were all back 0.6 s after a recorder began (AYN Thor, 2026-12-30). */
        const val SETTLE_MS = 1_000L
    }
}
