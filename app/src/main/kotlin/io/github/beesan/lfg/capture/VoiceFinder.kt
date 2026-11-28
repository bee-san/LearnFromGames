// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import java.io.InputStream

/**
 * Finds the voice in a clip of game sound with FireRedVAD, so the music and
 * sound effects around a line are cut away. Games play music under nearly
 * every line, so trimming by loudness alone keeps the whole clip. Free of
 * Android, so it is tested on the build machine with the real model.
 */
class VoiceFinder(private val vad: FireRedVad) {

    /** The chance of speech in each 10 ms frame of a 16 kHz clip (normalised `-1..1` or int16 scale). */
    @Synchronized
    fun probabilities(clip: FloatArray): FloatArray = vad.probabilities(clip)

    /**
     * The clip from the start of its first speech to the end of its last, with
     * a short margin; empty when there is no speech in it.
     */
    fun trim(samples: ShortArray, sampleRate: Int, marginMs: Int = 150): ShortArray {
        val span = speechSpan(probabilities(resampleInt16(samples, sampleRate))) ?: return ShortArray(0)
        val margin = sampleRate.toLong() * marginMs / 1000
        val from = (span.first.toLong() * HOP * sampleRate / RATE - margin).coerceIn(0, samples.size.toLong()).toInt()
        val to = ((span.last.toLong() * HOP + WINDOW) * sampleRate / RATE + margin).coerceIn(0, samples.size.toLong()).toInt()
        return if (to > from) samples.copyOfRange(from, to) else ShortArray(0)
    }

    companion object {
        const val RATE = FireRedVad.RATE
        const val WINDOW = FireRedVad.WINDOW
        const val HOP = FireRedVad.HOP
        const val STEP_MS = FireRedVad.STEP_MS

        /** Where the model's weights and CMVN are kept among the app's assets. */
        const val ASSET = "vad/firered_vad_16k.bin"

        /** A finder with the model's weights read from [weights]. */
        fun load(weights: InputStream) = VoiceFinder(FireRedVad.load(weights))

        /** FireRedVAD postprocessor defaults (smooth_window_size=5, prob_threshold=0.4, min_speech=200ms, min_silence=100ms). */
        const val SMOOTH_WINDOW = 5
        const val THRESHOLD = 0.4f
        const val MIN_SPEECH_MS = 200
        const val MIN_SILENCE_MS = 100

        /** 16-bit samples at any rate resampled to 16 kHz on the int16 scale (`-32768f..32767f`) expected by FireRedVAD's Fbank. */
        fun resampleInt16(samples: ShortArray, fromRate: Int): FloatArray {
            if (samples.isEmpty()) return FloatArray(0)
            if (fromRate == RATE) return FloatArray(samples.size) { samples[it].toFloat() }
            val n = (samples.size.toLong() * RATE / fromRate).toInt()
            return FloatArray(n) { i ->
                val at = i.toDouble() * fromRate / RATE
                val a = at.toInt().coerceAtMost(samples.size - 1)
                val b = (a + 1).coerceAtMost(samples.size - 1)
                val t = (at - a).toFloat()
                samples[a] * (1f - t) + samples[b] * t
            }
        }

        /**
         * Frames `[first, last)` from the start of the first stretch of speech to
         * the end of the last, matching FireRedVAD's VadPostprocessor:
         * 5-frame causal moving average, threshold at [THRESHOLD], state machine
         * requiring [MIN_SPEECH_MS] of speech and [MIN_SILENCE_MS] of silence,
         * and shifting speech starts back by [SMOOTH_WINDOW] to undo smoothing lag.
         */
        fun speechSpan(probabilities: FloatArray): IntRange? {
            if (probabilities.isEmpty()) return null
            val smoothed = FloatArray(probabilities.size)
            var sum = 0.0
            for (i in probabilities.indices) {
                sum += probabilities[i]
                if (i >= SMOOTH_WINDOW) sum -= probabilities[i - SMOOTH_WINDOW]
                val count = minOf(i + 1, SMOOTH_WINDOW)
                smoothed[i] = (sum / count).toFloat()
            }
            val minSpeech = MIN_SPEECH_MS / STEP_MS
            val minSilence = MIN_SILENCE_MS / STEP_MS
            var first = -1
            var last = -1
            var state = 0 // 0=silence, 1=possible_speech, 2=speech, 3=possible_silence
            var speechStart = -1
            var silenceStart = -1
            for (t in smoothed.indices) {
                val isSpeech = smoothed[t] >= THRESHOLD
                when (state) {
                    0 -> if (isSpeech) {
                        state = 1
                        speechStart = t
                    }
                    1 -> if (isSpeech) {
                        if (t - speechStart >= minSpeech) {
                            state = 2
                            if (first < 0) first = (speechStart - SMOOTH_WINDOW).coerceAtLeast(0)
                            last = t + 1
                        }
                    } else {
                        state = 0
                        speechStart = -1
                    }
                    2 -> if (!isSpeech) {
                        state = 3
                        silenceStart = t
                    } else {
                        last = t + 1
                    }
                    3 -> if (!isSpeech) {
                        if (t - silenceStart >= minSilence) {
                            state = 0
                            speechStart = -1
                            silenceStart = -1
                        }
                    } else {
                        state = 2
                        silenceStart = -1
                        last = t + 1
                    }
                }
            }
            return if (first >= 0 && last > first) first until last else null
        }
    }
}
