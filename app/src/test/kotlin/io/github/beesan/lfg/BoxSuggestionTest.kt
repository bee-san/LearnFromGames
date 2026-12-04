package io.github.beesan.lfg

import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.BoxSuggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoxSuggestionTest {
    private val w = 1920
    private val h = 1080

    /** A visual novel's lines, one or two rows, along the bottom of the screen. */
    private val dialogue = listOf(
        Box(200, 820, 1500, 870), Box(200, 820, 1700, 930), Box(200, 820, 1100, 870),
        Box(200, 820, 1600, 930), Box(200, 820, 1400, 870), Box(200, 820, 1650, 930),
    )

    @Test
    fun theBoxIsWhereTheLinesHaveBeenWithRoomRound() {
        val box = BoxSuggestion.from(dialogue, w, h)!!
        assertEquals(Box(164, 784, 1736, 966), box)
    }

    @Test
    fun aMenuReadOnceDoesNotMoveIt() {
        val box = BoxSuggestion.from(dialogue + Box(80, 60, 400, 110), w, h)!!
        assertTrue(box.top > 700)
    }

    @Test
    fun tooFewScatteredOrWholeScreenLinesOfferNothing() {
        assertNull(BoxSuggestion.from(dialogue.take(3), w, h))
        val scattered = listOf(Box(50, 50, 400, 100), Box(1400, 200, 1800, 250), Box(600, 500, 900, 550), Box(100, 900, 500, 950), Box(1500, 950, 1800, 1000), Box(800, 100, 1100, 150))
        assertNull(BoxSuggestion.from(scattered, w, h))
        val big = List(6) { Box(100, 100, 1800, 1000) }
        assertNull(BoxSuggestion.from(big, w, h))
    }
}
