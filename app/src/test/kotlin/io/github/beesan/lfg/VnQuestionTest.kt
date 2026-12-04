package io.github.beesan.lfg

import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.names.CharacterNames
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a game is asked, over it, which visual novel VNDB found it to be. */
class VnQuestionTest {
    private val found = Game(id = "g", packageName = "org.ppsspp.ppsspp", title = "Steins;Gate", welcomed = true, vndbSuggested = "v2002")

    @Test
    fun aFoundVisualNovelIsAskedUntilAnswered() {
        assertTrue(CharacterNames.asks(found, japanese = true))
        assertFalse(CharacterNames.asks(found.copy(vndbAsked = true), japanese = true))
        assertFalse(CharacterNames.asks(found.copy(vndb = "v2002"), japanese = true))
        assertFalse(CharacterNames.asks(found.copy(vndb = Game.VNDB_NONE), japanese = true))
        assertFalse(CharacterNames.asks(found.copy(vndbSuggested = ""), japanese = true))
    }

    @Test
    fun notBeforeTheFirstQuestionNorForAGameLeftAlone() {
        // The first-time question checks VNDB itself; nothing is asked over it.
        assertFalse(CharacterNames.asks(found.copy(welcomed = false), japanese = true))
        assertFalse(CharacterNames.asks(found.copy(reading = Game.READ_OFF), japanese = true))
        assertFalse(CharacterNames.asks(found.copy(app = true), japanese = true))
        assertFalse(CharacterNames.asks(found, japanese = false))
    }
}
