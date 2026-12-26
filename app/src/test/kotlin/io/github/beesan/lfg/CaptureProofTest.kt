// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.core.CaptureProof
import io.github.beesan.lfg.core.CaptureProof.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whether screen capture's pictures are taken for as good as screenshots. */
class CaptureProofTest {
    private val proof = CaptureProof()
    private val picture = IntArray(10_000) { 0xFF000000.toInt() or (it * 7919 and 0xFFFFFF) }

    private fun picture(change: (Int, Int) -> Int) = IntArray(picture.size) { change(it, picture[it]) }

    private fun compare(before: IntArray, screenshot: IntArray, after: IntArray, now: Long = 0) = proof.compared(CaptureProof.compare(before, screenshot, after), now)

    @Test
    fun `the same picture three times is proof`() {
        assertTrue(proof.due(0))
        compare(picture, picture.copyOf(), picture.copyOf())
        assertEquals(State.SAME, proof.state)
        assertFalse(proof.due(1_000_000))
    }

    @Test
    fun `other colours are not the same, however little they are off`() {
        val off = picture { _, p -> p xor 1 }
        compare(picture, off, picture)
        // Not after one: a whole scene may have changed just then.
        assertEquals(State.UNKNOWN, proof.state)
        compare(picture, off, picture)
        assertEquals(State.GIVEN_UP, proof.state)
        assertTrue(proof.said, "by 1 of 255" in proof.said)
        assertFalse(proof.due(1_000_000))
        proof.reset()
        assertTrue(proof.due(0))
    }

    @Test
    fun `a picture that moves in part is compared where it stood still`() {
        // Six in ten move between the pictures, and a cursor was gone for the screenshot alone.
        val shot = picture { i, p -> if (i % 10 < 6) p xor 0x111111 else if (i == 9) p xor 0xFFFFFF else p }
        val after = picture { i, p -> if (i % 10 < 6) p xor 0x222222 else p }
        compare(picture, shot, after)
        assertEquals(proof.said, State.SAME, proof.state)
    }

    @Test
    fun `one that moves all over, or is black, says nothing and is tried again later`() {
        val after = picture { i, p -> if (i % 10 < 9) p xor 0x222222 else p }
        compare(picture, picture, after, now = 1_000)
        assertEquals(State.UNKNOWN, proof.state)
        assertFalse(proof.due(1_000 + CaptureProof.AGAIN_MS - 1))
        assertTrue(proof.due(1_000 + CaptureProof.AGAIN_MS))
        val black = IntArray(picture.size) { 0xFF000000.toInt() }
        compare(black, black, black, now = 10_000)
        assertEquals(State.UNKNOWN, proof.state)
        // Less and less often.
        assertFalse(proof.due(10_000 + CaptureProof.AGAIN_MS))
        assertTrue(proof.due(10_000 + 2 * CaptureProof.AGAIN_MS))
    }

    @Test
    fun `black where the screenshot is not, or another size, is not the same`() {
        val black = IntArray(picture.size) { 0xFF000000.toInt() }
        repeat(2) { compare(black, picture, black) }
        assertEquals(State.GIVEN_UP, proof.state)
        proof.reset()
        repeat(2) { compare(IntArray(100), picture, IntArray(100)) }
        assertEquals(State.GIVEN_UP, proof.state)
    }

    @Test
    fun `pictures that do not come are given up on, one now and then is not`() {
        repeat(20) { proof.asked(came = it % 3 == 2) }
        assertEquals(State.UNKNOWN, proof.state)
        repeat(CaptureProof.MISSING_MOST) { proof.asked(came = false) }
        assertEquals(State.GIVEN_UP, proof.state)
    }

    @Test
    fun `gone black, it is compared again before it is used`() {
        compare(picture, picture, picture)
        proof.black(now = 1_000)
        assertEquals(State.UNKNOWN, proof.state)
        assertFalse(proof.due(1_000))
        assertTrue(proof.due(1_000 + CaptureProof.AGAIN_MS))
        compare(picture, picture, picture)
        assertEquals(State.SAME, proof.state)
        // The same when a later screenshot shows another picture than it does.
        compare(picture, picture { _, p -> p xor 0xFF }, picture)
        assertEquals(State.UNKNOWN, proof.state)
    }
}
