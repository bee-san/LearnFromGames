package io.github.beesan.lfg

import io.github.beesan.lfg.core.Loudness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow

class LoudnessTest {
    private val rate = 44_100

    @Test
    fun aQuietVoiceIsBroughtUpAndItsPausesStaySilent() {
        // Half a second of a quiet voice, then half a second of pause, which must not count.
        val quiet = ShortArray(rate) { if (it >= rate / 2) 0 else if (it % 2 == 0) 1000 else -1000 }
        val out = Loudness.even(quiet, rate)
        val target = Short.MAX_VALUE * 10.0.pow(Loudness.TARGET_DBFS / 20)
        assertEquals(target, abs(out[0].toDouble()), target * 0.02)
        assertEquals(0, out[rate - 1].toInt())
    }

    @Test
    fun aLoudVoiceIsTurnedDownNeverClipped() {
        val loud = ShortArray(rate) { if (it % 2 == 0) 30_000 else -30_000 }
        assertTrue(abs(Loudness.even(loud, rate)[0].toInt()) < 30_000)
    }

    @Test
    fun oneLoudPeakDoesNotHoldTheLineDownAndStaysUnderTheCeiling() {
        val voice = ShortArray(rate) { if (it % 2 == 0) 1500 else -1500 }
        voice[rate / 2] = 20_000
        val out = Loudness.even(voice, rate)
        // Held to the peak, the gain would be 0.89 × 32767 / 20000 = 1.46; rounding the peak off allows twice that.
        assertTrue(abs(out[0].toInt()) > 1500 * 2.5)
        val ceiling = Short.MAX_VALUE * Loudness.CEILING
        assertTrue(out.all { abs(it.toInt()) <= ceiling + 1 })
    }

    @Test
    fun silenceAndAVoiceAlreadyRightAreLeftAsTheyAre() {
        val silent = ShortArray(rate)
        assertSame(silent, Loudness.even(silent, rate))
        val level = (Short.MAX_VALUE * 10.0.pow(Loudness.TARGET_DBFS / 20)).toInt()
        val right = ShortArray(rate) { (if (it % 2 == 0) level else -level).toShort() }
        assertSame(right, Loudness.even(right, rate))
    }
}
