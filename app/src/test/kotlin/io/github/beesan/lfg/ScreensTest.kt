package io.github.beesan.lfg

import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.Screens
import io.github.beesan.lfg.core.Screens.Kind.BUILT_IN
import io.github.beesan.lfg.core.Screens.Kind.MONITOR
import io.github.beesan.lfg.core.Screens.Kind.UNKNOWN
import io.github.beesan.lfg.core.Screens.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreensTest {
    private val top = Screen(0, on = true, private = false, kind = BUILT_IN)
    private val bottom = Screen(4, on = true, private = false, kind = BUILT_IN)
    private val monitor = Screen(7, on = true, private = false, kind = MONITOR)

    @Test fun aHandheldsTwoScreens() = assertEquals(4, Screens.other(listOf(top, bottom), 0))

    @Test fun oneScreenLeavesTheOtherOneToTheGame() {
        assertNull(Screens.other(listOf(top, bottom), 0, oneScreen = true))
        // Off, both are LFG's as before.
        assertEquals(4, Screens.other(listOf(top, bottom), 0, oneScreen = false))
    }

    @Test fun useOneScreenIsOffByDefaultForEveryGameAndForAGame() {
        assertFalse(Prefs().oneScreenEveryGame)
        assertFalse(io.github.beesan.lfg.data.Game(id = "g", packageName = "com.example.game", title = "Game").oneScreen)
    }

    @Test fun useOneScreenForEveryGameIsSharedWithEveryProfile() {
        // Turned on in the settings in use, another profile takes it on with what every profile shares.
        assertTrue(Prefs(language = "es").withShared(Prefs(oneScreenEveryGame = true)).oneScreenEveryGame)
        // One left on in a profile no longer in use is not the setting in use.
        assertFalse(Prefs(oneScreenEveryGame = true).withShared(Prefs()).oneScreenEveryGame)
    }

    @Test fun aGamesOwnOneScreenIsItsOwn() {
        val game = io.github.beesan.lfg.data.Game(id = "g", packageName = "com.example.game", title = "Game", oneScreen = true)
        assertTrue(game.oneScreen)
        assertFalse(game.copy(oneScreen = false).oneScreen)
    }

    @Test fun aMonitorMirroringTheGameIsOneScreen() = assertNull(Screens.other(listOf(top, bottom, monitor), 0))

    @Test fun aGameMovedToTheMonitorIsOneScreen() = assertNull(Screens.other(listOf(top, bottom, monitor), 7))

    @Test fun aScreenSwitchedOffIsNotTheOther() = assertNull(Screens.other(listOf(top, bottom.copy(on = false)), 0))

    @Test fun aRecordingIsNotTheOther() = assertNull(Screens.other(listOf(top, Screen(9, true, private = true, kind = UNKNOWN)), 0))

    @Test fun unknownKindsCountedAsAHandheldHasThem() {
        val a = top.copy(kind = UNKNOWN)
        val b = bottom.copy(kind = UNKNOWN)
        assertEquals(4, Screens.other(listOf(a, b), 0))
        assertNull(Screens.other(listOf(a, b, monitor.copy(kind = UNKNOWN)), 0))
    }

    /** The Thor's second screen with Peanuts Native in front: its page, LFG's page, the navigation bar. */
    private val whole = Box(0, 0, 1240, 1080)

    @Test fun aPageOverTheWholeScreenCoversIt() =
        assertTrue(Screens.covered(listOf(whole), listOf(Box(0, 1025, 1240, 1080), whole, whole)))

    @Test fun aSmallWindowDoesNotCoverTheScreen() =
        assertFalse(Screens.covered(listOf(Box(100, 100, 600, 300)), listOf(Box(100, 100, 600, 300), whole)))

    @Test fun nothingShownCoversNothing() {
        assertFalse(Screens.covered(emptyList(), listOf(whole)))
        assertFalse(Screens.covered(emptyList(), emptyList()))
    }
}
