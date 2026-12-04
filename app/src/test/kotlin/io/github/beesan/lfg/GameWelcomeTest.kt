// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.core.GameWelcome
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.names.VnMatch
import io.github.beesan.lfg.names.VnResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameWelcomeTest {
    private val own = "io.github.beesan.lfg"

    private fun game(
        pkg: String = "com.example.game",
        title: String = "Steins;Gate",
        detected: String = "",
        reading: Int = Game.READ_AUTO,
        welcomed: Boolean = false,
        vndb: String = "",
    ) = Game(
        id = "g1",
        packageName = pkg,
        title = title,
        detected = detected,
        reading = reading,
        welcomed = welcomed,
        vndb = vndb,
    )

    @Test
    fun asksForNewAndExistingUnwelcomedGames() {
        assertTrue(
            GameWelcome.shouldAsk(
                game = game(welcomed = false),
                ownPackage = own,
                setupDone = true,
                hasSteamConfigured = false,
                settling = false,
                snoozed = false,
                alreadyOpen = false,
            ),
        )
        assertTrue(
            GameWelcome.shouldAsk(
                game = game(welcomed = false, vndb = "v2002"),
                ownPackage = own,
                setupDone = true,
                hasSteamConfigured = false,
                settling = false,
                snoozed = false,
                alreadyOpen = false,
            ),
        )
    }

    @Test
    fun skipsWelcomedDeclinedOnDemandTutorialAndBeforeSetup() {
        assertFalse(GameWelcome.shouldAsk(game(welcomed = true), own, true, false, false, false, false))
        assertFalse(GameWelcome.shouldAsk(game(reading = Game.READ_OFF), own, true, false, false, false, false))
        assertFalse(GameWelcome.shouldAsk(game(reading = Game.READ_ON_DEMAND), own, true, false, false, false, false))
        assertFalse(GameWelcome.shouldAsk(game(pkg = own), own, true, false, false, false, false))
        assertFalse(GameWelcome.shouldAsk(game(), own, setupDone = false, false, false, false, false))
        assertFalse(GameWelcome.shouldAsk(game(), own, true, false, false, snoozed = true, alreadyOpen = false))
        assertFalse(GameWelcome.shouldAsk(game(), own, true, false, false, snoozed = false, alreadyOpen = true))
    }

    @Test
    fun waitsForSteamAndSettlingEmulatorsButAsksOnceNamed() {
        val bareSteam = game(pkg = "com.droiddeck.launcher", title = "DroidDeck", detected = "")
        assertFalse(GameWelcome.shouldAsk(bareSteam, own, true, hasSteamConfigured = true, settling = false, snoozed = false, alreadyOpen = false))

        val namedSteam = bareSteam.copy(title = "Steins;Gate", detected = "steinsgate")
        assertTrue(GameWelcome.shouldAsk(namedSteam, own, true, hasSteamConfigured = true, settling = true, snoozed = false, alreadyOpen = false))

        val bareEmu = game(pkg = "dev.eden.eden_emulator", title = "Eden", detected = "")
        assertFalse(GameWelcome.shouldAsk(bareEmu, own, true, hasSteamConfigured = false, settling = true, snoozed = false, alreadyOpen = false))
        assertTrue(GameWelcome.shouldAsk(bareEmu, own, true, hasSteamConfigured = false, settling = false, snoozed = false, alreadyOpen = false))
    }

    @Test
    fun initialSelectionPrefersLinkedThenMatchThenNone() {
        val results = listOf(
            VnResult(id = "v2002", title = "STEINS;GATE"),
            VnResult(id = "v17", title = "Ever17"),
        )
        assertEquals("v17", GameWelcome.initialSelection("v17", VnMatch.Link("v2002", Game.HOW_TITLE), results))
        assertEquals("v2002", GameWelcome.initialSelection(null, VnMatch.Link("v2002", Game.HOW_STEAM), results))
        assertEquals("v2002", GameWelcome.initialSelection(null, VnMatch.Suggest("v2002"), results))
        assertNull(GameWelcome.initialSelection(null, VnMatch.None, results))
        assertNull(GameWelcome.initialSelection(null, VnMatch.Suggest("v999"), results))
    }

    @Test
    fun howAndBadgesReflectMatchKind() {
        val link = VnMatch.Link("v2002", Game.HOW_STEAM)
        val suggest = VnMatch.Suggest("v17")
        assertEquals(Game.HOW_STEAM, GameWelcome.howFor("v2002", link))
        assertEquals(Game.HOW_HAND, GameWelcome.howFor("v17", link))
        assertEquals(Game.HOW_SUGGESTED, GameWelcome.howFor("v17", suggest))

        assertEquals("Linked · Ready", GameWelcome.badgeFor("v2002", "v2002", VnMatch.None, ready = true))
        assertEquals("Linked", GameWelcome.badgeFor("v2002", "v2002", VnMatch.None, ready = false))
        assertEquals("Best match", GameWelcome.badgeFor("v2002", null, link, ready = false))
        assertEquals("Possible match", GameWelcome.badgeFor("v17", null, suggest, ready = false))
        assertNull(GameWelcome.badgeFor("v99", null, suggest, ready = false))
    }

    @Test
    fun anOrdinaryAppIsNotAsked() {
        assertFalse(
            GameWelcome.shouldAsk(
                game = game().copy(app = true), ownPackage = own, setupDone = true, hasSteamConfigured = false,
                settling = false, snoozed = false, alreadyOpen = false,
            ),
        )
    }
}
