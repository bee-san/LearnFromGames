package io.github.beesan.lfg.core

/**
 * Which screen is a two-screen handheld's other one, if any.
 *
 * Plugged into a monitor (the AYN Thor docked), the handheld is played on one screen: the monitor shows the
 * game, mirrored or moved there, and its own screens are only what is left. So a monitor, by cable or
 * wireless, means one screen, and only a built-in screen is ever the other one.
 */
object Screens {
    enum class Kind { BUILT_IN, MONITOR, UNKNOWN }

    data class Screen(val id: Int, val on: Boolean, val private: Boolean, val kind: Kind)

    /**
     * The other screen beside [game], or null for one screen. [oneScreen]: LFG keeps to the game's
     * screen, as on a phone, so the screen beside it is the game's alone.
     */
    fun other(screens: List<Screen>, game: Int, oneScreen: Boolean = false): Int? {
        if (oneScreen) return null
        val seen = screens.filter { it.on && !it.private }
        if (seen.any { it.kind == Kind.MONITOR }) return null
        // Where Android says nothing of a screen's kind: a handheld has two, so a third is a monitor.
        if (seen.any { it.kind == Kind.UNKNOWN } && seen.size > 2) return null
        return seen.firstOrNull { it.id != game }?.id
    }

    /**
     * Whether something shown on a screen hides every app on it: Peanuts Native keeps a page of its own on
     * the second screen, above the apps there, LFG's too. [shown] is that kind of window, [all] every window there.
     */
    fun covered(shown: List<Box>, all: List<Box>): Boolean {
        val screen = all.reduceOrNull(Box::union) ?: return false
        return shown.any { it.left <= screen.left && it.top <= screen.top && it.right >= screen.right && it.bottom >= screen.bottom }
    }
}
