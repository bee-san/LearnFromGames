package io.github.beesan.lfg

import io.github.beesan.lfg.capture.FrameRing
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.ocr.Frame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class FrameRingTest {
    @Test
    fun subsamplePreservesEndpointsAndCapsCount() {
        val items = (0 until 80).toList()
        val sampled = FrameRing.subsample(items, 50)
        assertEquals(50, sampled.size)
        assertEquals(0, sampled.first())
        assertEquals(79, sampled.last())
        assertEquals(sampled.distinct(), sampled)
    }

    @Test
    fun subsampleKeepsShortListsUntouched() {
        val items = listOf(1, 2, 3, 4)
        assertEquals(items, FrameRing.subsample(items, 50))
    }

    @Test
    fun frameDurationsClampAndHoldLastFrame() {
        val durations = FrameRing.frameDurations(listOf(1000L, 1100L, 1120L, 3500L))
        assertArrayEquals(intArrayOf(100, 50, 1000, 1000), durations)
    }

    @Test
    fun evenBoxProducesEvenDimensionsWithinBounds() {
        val box = FrameRing.evenBox(Box(3, 5, 102, 54), 120, 80)
        assertEquals(0, box.width % 2)
        assertEquals(0, box.height % 2)
        assertEquals(98, box.width)
        assertEquals(48, box.height)
    }

    @Test
    fun cropRgbAndRgbToArgbRoundTrip() {
        // 4x2 image, pixel (x, y) has R=x*10, G=y*20, B=5
        val rgb = ByteArray(4 * 2 * 3)
        for (y in 0 until 2) {
            for (x in 0 until 4) {
                val i = (y * 4 + x) * 3
                rgb[i] = (x * 10).toByte()
                rgb[i + 1] = (y * 20).toByte()
                rgb[i + 2] = 5.toByte()
            }
        }
        val cropped = FrameRing.cropRgb(rgb, 4, Box(1, 0, 3, 2))
        val argb = FrameRing.rgbToArgb(cropped, 2, 2)
        assertEquals(0xFF0A0005.toInt(), argb[0]) // (1, 0)
        assertEquals(0xFF140005.toInt(), argb[1]) // (2, 0)
        assertEquals(0xFF0A1405.toInt(), argb[2]) // (1, 1)
        assertEquals(0xFF141405.toInt(), argb[3]) // (2, 1)
    }

    @Test
    fun aFrameLikeTheLastIsKeptOnce() {
        FrameRing.enabled = true
        try {
            FrameRing.clear()
            val still = Frame(8, 4, IntArray(32) { 0xFF102030.toInt() })
            FrameRing.offer(still, 1_000)
            FrameRing.offer(Frame(8, 4, still.argb.copyOf()), 1_100)
            assertEquals(1, FrameRing.kept)
            FrameRing.offer(Frame(8, 4, IntArray(32) { 0xFF405060.toInt() }), 1_200)
            assertEquals(2, FrameRing.kept)
            FrameRing.offer(still, 1_300)
            assertEquals(3, FrameRing.kept)
        } finally {
            FrameRing.enabled = false
        }
        assertEquals(0, FrameRing.kept)
    }
}
