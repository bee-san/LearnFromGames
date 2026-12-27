// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.michi

/**
 * When what is read goes to Michi, by a [clock] it is given that runs on in sleep, in milliseconds. Android is asked
 * for two things ([MichiWorker]): to send [AFTER_MS] after the last line, put off again while more come, and to send
 * [MEANWHILE_MS] after the first one, which nothing puts off.
 */
class MichiPace(private val clock: () -> Long) {
    /** When something was last read, and when Android was last asked. */
    @Volatile
    private var lastNews = NEVER

    @Volatile
    private var lastAsked = NEVER

    /** A line was read or a card made. True when Android is to be asked: behind every line would be too often. */
    fun news(on: Boolean): Boolean {
        val now = clock()
        lastNews = now
        if (!on || now - lastAsked < ASK_MS) return false
        lastAsked = now
        return true
    }

    /** With something read this lately, sending waits, but for the one that goes meanwhile. */
    fun reading(): Boolean = clock() - lastNews < READING_MS

    companion object {
        /** From the last line to sending. */
        const val AFTER_MS = 10 * 60_000L

        /** How often reading asks Android: well under [AFTER_MS], or that would pass with reading still going on. */
        const val ASK_MS = 4 * 60_000L

        /** A pause longer than this is no longer reading. */
        const val READING_MS = 2 * 60_000L

        /**
         * From asking to sending while reading goes on. A line left out of the send before ([MichiSync.SETTLE_MS]) is
         * asked for with the first line after [ASK_MS], a pause later at most: it is there after half an hour all the same.
         */
        const val MEANWHILE_MS = 30 * 60_000L - MichiSync.SETTLE_MS - ASK_MS - READING_MS

        /** Long before the device started. */
        private const val NEVER = Long.MIN_VALUE / 2
    }
}
