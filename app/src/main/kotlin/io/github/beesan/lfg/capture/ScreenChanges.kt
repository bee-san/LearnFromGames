// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.os.SystemClock
import io.github.beesan.lfg.core.LookPace

/**
 * When the default screen last changed, as screen capture ([SoundService]) sees it: Android
 * composes the capture's display only when something on the screen moved. While it [watching],
 * a look at a screen that has not changed since the last picture need take no picture.
 */
internal object ScreenChanges {
    /** True while a capture of the default screen is running and saying when it changes. */
    @Volatile
    var watching = false
        set(value) {
            field = value
            // Whatever happened while no one watched is taken for a change.
            changed()
        }

    /** Uptime of the last change seen; a change is told a moment after it is on the screen, never before. */
    @Volatile
    var changedAt = 0L
        private set

    /** How long the screen has to have been still for [afterLull] to be told; [LookPace.lull] as it is now. */
    @Volatile
    var lull = LookPace.LULL_MS

    /** Told of a change on a screen that had been still for [lull] or longer, and how long; on whatever thread saw it. */
    @Volatile
    var afterLull: ((stillMs: Long) -> Unit)? = null

    fun changed() {
        val now = SystemClock.uptimeMillis()
        val still = now - changedAt
        changedAt = now
        if (still >= lull) afterLull?.invoke(still)
    }
}
