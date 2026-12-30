// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.core.ListenAgain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a new recorder is begun, by a clock of the test's own. */
class ListenAgainTest {
    private val again = ListenAgain()

    /** A recorder begun at 10,000 with [count] sounds playing. */
    private fun listening(count: Int) {
        again.playing(count, 9_000)
        again.begun(10_000)
    }

    @Test
    fun `a game that opens its sounds again is not a new sound`() {
        listening(2)
        // Peanuts Native on the Thor: each sound is opened again beside the one cut off, or after it, three times over.
        for (t in listOf(10_150L, 10_350L, 10_560L)) {
            again.playing(1, t)
            assertEquals(11_000L, again.playing(2, t + 20))
            again.playing(3, t + 40)
            again.playing(2, t + 60)
        }
        assertFalse(again.due())
    }

    @Test
    fun `a sound begun later is listened for at once`() {
        listening(1)
        assertEquals(15_000L, again.playing(2, 15_000))
        assertTrue(again.due())
    }

    @Test
    fun `a voice in the place of one that ended is a new sound`() {
        listening(2)
        assertNull(again.playing(1, 13_000))
        assertEquals(15_000L, again.playing(2, 15_000))
        assertTrue(again.due())
    }

    @Test
    fun `a sound begun while others come back is listened for once they have`() {
        listening(1)
        again.playing(0, 10_150)
        again.playing(1, 10_200)
        assertEquals(11_000L, again.playing(2, 10_400))
        assertTrue(again.due())
        // And that recorder is the last.
        again.begun(11_000)
        again.playing(0, 11_150)
        again.playing(2, 11_300)
        assertFalse(again.due())
    }

    @Test
    fun `a sound that was over before things settled is not listened for`() {
        listening(1)
        again.playing(2, 10_300)
        again.playing(1, 10_700)
        assertFalse(again.due())
    }
}
