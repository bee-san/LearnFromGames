// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.os.Build

/**
 * Pictures of the game from the screen capture that sentence audio and animated pictures already run
 * ([SoundService], [ScreenRelay]), which Android does not hold to one every 333 ms as it does screenshots.
 * Only to Android 13: from 14 a picture of the game's window alone is the better one.
 */
internal object ScreenPictures {
    val possible = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    /**
     * They are asked for in Settings, and a game is read that they show: screen capture sees the default screen alone.
     * Told to [onWanted], as screen capture is set up otherwise for them, and at a price while a game runs ([ScreenRelay]).
     */
    @Volatile
    var wanted = false
        set(value) {
            val now = value && possible
            if (field == now) return
            field = now
            onWanted?.invoke()
        }

    @Volatile
    var onWanted: (() -> Unit)? = null

    /** Where they come from, while screen capture runs that is set up for them. */
    @Volatile
    var relay: ScreenRelay? = null
        set(value) {
            field = value
            if (value != null) begun++
        }

    /** Counts the times screen capture was set up: what is found out about its pictures holds for one of them. */
    @Volatile
    var begun = 0
        private set

    /** What was last found out about them, for the report. */
    @Volatile
    var said = ""

    /** Where the game's pictures come from, in words. */
    fun describe() = when {
        !possible -> "from screenshots: this Android gives no others"
        !wanted -> "from screenshots: not asked for, or furigana or known words are on"
        relay == null -> "from screenshots: screen capture is not running"
        else -> said.ifEmpty { "not compared yet" }
    }
}
