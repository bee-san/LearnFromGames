// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Makes a line's voice as loud as every other's, whatever the game's volume:
 * the voiced part of a clip is brought to one loudness, and the few peaks that
 * would then go too far are rounded off rather than holding the whole line down.
 * After Droid Sentence Miner's `AudioPcm.normalize` (WilsonNet/droid-sentence-miner,
 * GPL-3.0). Free of Android, so it is tested on the build machine.
 */
object Loudness {
    /** Where a voice ends up: about -12 LUFS, as voice lines in shared decks are. */
    const val TARGET_DBFS = -14.0

    /** No peak goes over this, -1 dBFS. */
    const val CEILING = 0.89

    /** A stretch of 20 ms quieter than this is a pause, and does not count towards the loudness. */
    private const val GATE_DBFS = -50.0

    /** Peaks may be squeezed by up to this much (6 dB) to let the rest come up. */
    private const val HEADROOM = 2.0

    /** Where, as a share of [CEILING], peaks start being rounded off. */
    private const val KNEE = 0.7

    /** The most a clip is turned up, so a hiss is never made into a roar. */
    private const val MOST_GAIN = 20.0

    /** Mono 16-bit [samples], [rate] a second, as loud as [TARGET_DBFS]; the same array when there is nothing to change. */
    fun even(samples: ShortArray, rate: Int): ShortArray {
        if (samples.isEmpty()) return samples
        val step = (rate / 50).coerceAtLeast(1)
        val gate = Short.MAX_VALUE * 10.0.pow(GATE_DBFS / 20)
        var sum = 0.0
        var count = 0L
        var peak = 0
        var i = 0
        while (i < samples.size) {
            val end = minOf(i + step, samples.size)
            var stretch = 0.0
            for (j in i until end) {
                val v = samples[j].toInt()
                stretch += v.toDouble() * v
                peak = max(peak, abs(v))
            }
            if (sqrt(stretch / (end - i)) >= gate) {
                sum += stretch
                count += end - i
            }
            i = end
        }
        if (count == 0L || peak == 0) return samples
        val gain = minOf(
            Short.MAX_VALUE * 10.0.pow(TARGET_DBFS / 20) / sqrt(sum / count),
            Short.MAX_VALUE * CEILING * HEADROOM / peak,
            MOST_GAIN,
        )
        if (abs(gain - 1.0) < 0.05) return samples
        return ShortArray(samples.size) { k ->
            (roundOff(samples[k] * gain / Short.MAX_VALUE) * Short.MAX_VALUE).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }

    /** As it is below [KNEE] of the ceiling, then bent towards [CEILING] and never past it. */
    private fun roundOff(x: Double): Double {
        val knee = CEILING * KNEE
        val a = abs(x)
        if (a <= knee) return x
        val room = CEILING - knee
        return sign(x) * (knee + room * tanh((a - knee) / room))
    }
}
