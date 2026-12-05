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

    /** The other screen beside [game], or null for one screen. */
    fun other(screens: List<Screen>, game: Int): Int? {
        val seen = screens.filter { it.on && !it.private }
        if (seen.any { it.kind == Kind.MONITOR }) return null
        // Where Android says nothing of a screen's kind: a handheld has two, so a third is a monitor.
        if (seen.any { it.kind == Kind.UNKNOWN } && seen.size > 2) return null
        return seen.firstOrNull { it.id != game }?.id
    }
}
