package io.github.beesan.lfg.core

import android.hardware.display.DisplayManager
import android.view.Display

/** The screens Android has now, as [Screens] reads them. */
fun DisplayManager.screens(): List<Screens.Screen> = displays.map {
    val type = typeOf(it)
    // An overlay or a virtual screen (a recording's, sound capture's) is nobody's screen to read.
    val private = it.flags and Display.FLAG_PRIVATE != 0 || type == 4 || type == 5
    Screens.Screen(it.displayId, it.state != Display.STATE_OFF, private, kindOf(type))
}

/** The other screen beside [game], or [Display.INVALID_DISPLAY]; none when LFG keeps to one screen ([oneScreen]). */
fun DisplayManager.otherScreen(game: Int, oneScreen: Boolean = false): Int = Screens.other(screens(), game, oneScreen) ?: Display.INVALID_DISPLAY

// Display.getType is hidden but readable: 1 built in, 2 a cable's monitor, 3 a wireless one.
private val getType by lazy { runCatching { Display::class.java.getMethod("getType") }.getOrNull() }

private fun typeOf(d: Display): Int? = runCatching { getType?.invoke(d) as? Int }.getOrNull()

private fun kindOf(type: Int?): Screens.Kind = when (type) {
    1 -> Screens.Kind.BUILT_IN
    2, 3 -> Screens.Kind.MONITOR
    else -> Screens.Kind.UNKNOWN
}
