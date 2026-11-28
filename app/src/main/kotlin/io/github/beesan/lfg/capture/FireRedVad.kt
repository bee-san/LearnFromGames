// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin

/**
 * FireRedVAD's non-streaming 16 kHz DFSMN voice activity detector, implemented
 * directly in Kotlin without ONNX Runtime.
 *
 * Audio is converted into 80-bin Kaldi log-mel filterbank features (25 ms window,
 * 10 ms hop, pre-emphasis 0.97, Povey window, 512-point FFT) normalised with the
 * published CMVN stats, then passed through the 8-block bidirectional DFSMN
 * (20-frame lookback and 20-frame lookahead per block) to produce per-frame
 * (10 ms) speech probabilities.
 *
 * Weights and CMVN are exported from the official model by `tools/export_firered.py`
 * (80+80 float32 CMVN followed by 588,417 float16 weights, ~1.18 MB total).
 */
class FireRedVad private constructor(
    private val cmvnMeans: FloatArray,
    private val cmvnInvStd: FloatArray,
    weights: Weights,
) {
    private class Weights(private val all: FloatArray) {
        init {
            require(all.size == WEIGHT_FLOATS) { "FireRedVAD weights: ${all.size} floats, expected $WEIGHT_FLOATS" }
        }

        private var at = 0
        fun take(n: Int) = all.copyOfRange(at, at + n).also { at += n }

        /** Takes `[PROJ, KERNEL]` filter weights and transposes them to `[KERNEL, PROJ]` for contiguous inner loops. */
        fun takeFilter(): FloatArray {
            val raw = take(PROJ * KERNEL)
            val out = FloatArray(KERNEL * PROJ)
            for (c in 0 until PROJ) {
                for (k in 0 until KERNEL) out[k * PROJ + c] = raw[c * KERNEL + k]
            }
            return out
        }
    }

    private class DfsmnBlock(weights: Weights) {
        val wFc1 = weights.take(HIDDEN * PROJ)
        val bFc1 = weights.take(HIDDEN)
        val wFc2 = weights.take(PROJ * HIDDEN)
        val lookback = weights.takeFilter()
        val lookahead = weights.takeFilter()
    }

    private val wFc1 = weights.take(HIDDEN * NBINS)
    private val bFc1 = weights.take(HIDDEN)
    private val wFc2 = weights.take(PROJ * HIDDEN)
    private val bFc2 = weights.take(PROJ)
    private val lb1 = weights.takeFilter()
    private val la1 = weights.takeFilter()
    private val blocks = Array(BLOCKS) { DfsmnBlock(weights) }
    private val wDnn = weights.take(HIDDEN * PROJ)
    private val bDnn = weights.take(HIDDEN)
    private val wOut = weights.take(HIDDEN)
    private val bOut = weights.take(1)[0]

    /**
     * Extracts CMVN-normalised 80-bin Kaldi log-mel filterbank features from 16 kHz
     * audio on the int16 scale (`-32768f..32767f`), returning a flat `[numFrames, 80]` array.
     */
    fun extractFeatures(pcm16: FloatArray): FloatArray {
        val numFrames = frameCount(pcm16.size)
        if (numFrames == 0) return FloatArray(0)
        val out = FloatArray(numFrames * NBINS)
        val frame = FloatArray(WINDOW)
        val re = FloatArray(NFFT)
        val im = FloatArray(NFFT)
        val power = FloatArray(NFFT / 2)
        for (t in 0 until numFrames) {
            val offset = t * HOP
            var mean = 0.0
            for (i in 0 until WINDOW) {
                val s = pcm16[offset + i]
                frame[i] = s
                mean += s
            }
            val dc = (mean / WINDOW).toFloat()
            for (i in 0 until WINDOW) frame[i] -= dc
            for (i in WINDOW - 1 downTo 1) frame[i] -= PREEMPH * frame[i - 1]
            frame[0] *= (1f - PREEMPH)

            re.fill(0f)
            im.fill(0f)
            for (i in 0 until WINDOW) re[REVERSED[i]] = frame[i] * POVEY[i]
            fft(re, im)
            for (k in 0 until NFFT / 2) power[k] = re[k] * re[k] + im[k] * im[k]

            val base = t * NBINS
            for (b in 0 until NBINS) {
                val start = MEL_START[b]
                val end = MEL_END[b]
                val w = MEL_WEIGHTS[b]
                var energy = 0f
                for (i in start until end) energy += power[i] * w[i - start]
                val logEnergy = ln(maxOf(energy, FLT_EPS))
                out[base + b] = (logEnergy - cmvnMeans[b]) * cmvnInvStd[b]
            }
        }
        return out
    }

    /**
     * Runs the DFSMN network on pre-extracted CMVN-normalised `[numFrames, 80]` features
     * and returns one speech probability in `[0, 1]` per 10 ms frame.
     */
    fun runFeatures(features: FloatArray, numFrames: Int): FloatArray {
        if (numFrames <= 0) return FloatArray(0)
        require(features.size == numFrames * NBINS) { "expected ${numFrames * NBINS} feature floats, got ${features.size}" }
        val h = FloatArray(numFrames * HIDDEN)
        val p = FloatArray(numFrames * PROJ)
        val y = FloatArray(numFrames * PROJ)

        linearRelu(features, numFrames, NBINS, wFc1, bFc1, HIDDEN, h)
        linearRelu(h, numFrames, HIDDEN, wFc2, bFc2, PROJ, p)
        fsmn(p, numFrames, lb1, la1, y, addResidual = false)

        for (blk in blocks) {
            linearRelu(y, numFrames, PROJ, blk.wFc1, blk.bFc1, HIDDEN, h)
            linear(h, numFrames, HIDDEN, blk.wFc2, PROJ, p)
            fsmn(p, numFrames, blk.lookback, blk.lookahead, y, addResidual = true)
        }

        linearRelu(y, numFrames, PROJ, wDnn, bDnn, HIDDEN, h)
        return FloatArray(numFrames) { t ->
            sigmoid(bOut + dot(wOut, 0, h, t * HIDDEN, HIDDEN))
        }
    }

    /** Speech probability for each 10 ms frame of 16 kHz audio on the int16 scale (`-32768f..32767f`). */
    fun probabilities(pcm16: FloatArray): FloatArray {
        val numFrames = frameCount(pcm16.size)
        if (numFrames == 0) return FloatArray(0)
        return runFeatures(extractFeatures(pcm16), numFrames)
    }

    companion object {
        const val RATE = 16_000
        const val WINDOW = 400
        const val HOP = 160
        const val STEP_MS = 10
        const val NBINS = 80

        private const val NFFT = 512
        private const val HIDDEN = 256
        private const val PROJ = 128
        private const val KERNEL = 20
        private const val BLOCKS = 7
        private const val PREEMPH = 0.97f
        private const val LOW_FREQ = 20.0
        private const val FLT_EPS = 1.1920929e-7f

        const val CMVN_FLOATS = 2 * NBINS
        const val WEIGHT_FLOATS =
            HIDDEN * NBINS + HIDDEN +
                PROJ * HIDDEN + PROJ +
                2 * PROJ * KERNEL +
                BLOCKS * (HIDDEN * PROJ + HIDDEN + PROJ * HIDDEN + 2 * PROJ * KERNEL) +
                HIDDEN * PROJ + HIDDEN +
                HIDDEN + 1
        const val FILE_BYTES = CMVN_FLOATS * 4 + WEIGHT_FLOATS * 2

        fun frameCount(sampleCount: Int): Int = if (sampleCount < WINDOW) 0 else 1 + (sampleCount - WINDOW) / HOP

        /** Loads the exported binary (CMVN float32 + weights float16, little-endian). */
        fun load(stream: InputStream): FireRedVad {
            val bytes = stream.readBytes()
            require(bytes.size == FILE_BYTES) { "FireRedVAD file: ${bytes.size} bytes, expected $FILE_BYTES" }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val means = FloatArray(NBINS) { buf.float }
            val invStd = FloatArray(NBINS) { buf.float }
            val weights = FloatArray(WEIGHT_FLOATS) { halfToFloat(buf.short.toInt() and 0xFFFF) }
            return FireRedVad(means, invStd, Weights(weights))
        }

        /** IEEE 754 binary16 -> binary32 conversion, free of Android APIs. */
        internal fun halfToFloat(bits: Int): Float {
            val sign = (bits and 0x8000) shl 16
            val exp = (bits ushr 10) and 0x1F
            val mant = bits and 0x03FF
            val out = when (exp) {
                0 -> {
                    if (mant == 0) {
                        sign
                    } else {
                        var m = mant
                        var e = 127 - 14
                        while ((m and 0x0400) == 0) {
                            m = m shl 1
                            e--
                        }
                        sign or (e shl 23) or ((m and 0x03FF) shl 13)
                    }
                }
                31 -> sign or 0x7F800000 or (mant shl 13)
                else -> sign or ((exp + (127 - 15)) shl 23) or (mant shl 13)
            }
            return java.lang.Float.intBitsToFloat(out)
        }

        private val POVEY = FloatArray(WINDOW) { n ->
            (0.5 - 0.5 * cos(2.0 * PI * n / (WINDOW - 1))).pow(0.85).toFloat()
        }

        private val COS = FloatArray(NFFT / 2) { cos(2.0 * PI * it / NFFT).toFloat() }
        private val SIN = FloatArray(NFFT / 2) { sin(2.0 * PI * it / NFFT).toFloat() }
        private val REVERSED = IntArray(NFFT) { Integer.reverse(it) ushr (32 - 9) }

        // Sparse Kaldi triangular mel filterbank (80 bins, 20 Hz .. 8000 Hz, FFT bins 0..255).
        private val MEL_START = IntArray(NBINS)
        private val MEL_END = IntArray(NBINS)
        private val MEL_WEIGHTS: Array<FloatArray>

        init {
            fun mel(f: Double) = 1127.0 * ln(1.0 + f / 700.0)
            val melLow = mel(LOW_FREQ)
            val melHigh = mel(RATE / 2.0)
            val delta = (melHigh - melLow) / (NBINS + 1)
            val binWidth = RATE.toDouble() / NFFT
            MEL_WEIGHTS = Array(NBINS) { b ->
                val left = melLow + b * delta
                val center = melLow + (b + 1) * delta
                val right = melLow + (b + 2) * delta
                var first = -1
                var last = 0
                val dense = FloatArray(NFFT / 2)
                for (i in 0 until NFFT / 2) {
                    val m = mel(binWidth * i)
                    if (m > left && m < right) {
                        dense[i] = (if (m <= center) (m - left) / (center - left) else (right - m) / (right - center)).toFloat()
                        if (first < 0) first = i
                        last = i + 1
                    }
                }
                if (first < 0) {
                    MEL_START[b] = 0
                    MEL_END[b] = 0
                    FloatArray(0)
                } else {
                    MEL_START[b] = first
                    MEL_END[b] = last
                    dense.copyOfRange(first, last)
                }
            }
        }

        private fun fft(re: FloatArray, im: FloatArray) {
            var size = 2
            while (size <= NFFT) {
                val half = size / 2
                val step = NFFT / size
                var start = 0
                while (start < NFFT) {
                    for (k in 0 until half) {
                        val wr = COS[k * step]
                        val wi = -SIN[k * step]
                        val a = start + k
                        val b = a + half
                        val tr = wr * re[b] - wi * im[b]
                        val ti = wr * im[b] + wi * re[b]
                        re[b] = re[a] - tr
                        im[b] = im[a] - ti
                        re[a] += tr
                        im[a] += ti
                    }
                    start += size
                }
                size *= 2
            }
        }

        private fun linearRelu(x: FloatArray, frames: Int, inDim: Int, w: FloatArray, b: FloatArray, outDim: Int, out: FloatArray) {
            for (t in 0 until frames) {
                val xOff = t * inDim
                val oOff = t * outDim
                for (o in 0 until outDim) {
                    val v = b[o] + dot(w, o * inDim, x, xOff, inDim)
                    out[oOff + o] = if (v > 0f) v else 0f
                }
            }
        }

        private fun linear(x: FloatArray, frames: Int, inDim: Int, w: FloatArray, outDim: Int, out: FloatArray) {
            for (t in 0 until frames) {
                val xOff = t * inDim
                val oOff = t * outDim
                for (o in 0 until outDim) {
                    out[oOff + o] = dot(w, o * inDim, x, xOff, inDim)
                }
            }
        }

        /**
         * Bidirectional FSMN memory block:
         * `m[t, c] = p[t, c] + sum_{k=0..19} lb[k, c] * p[t - 19 + k, c] + sum_{k=0..19} la[k, c] * p[t + 1 + k, c]`.
         * When [addResidual] is true, adds `m` into [out] (`y = y + m`); otherwise writes `m` into [out].
         */
        private fun fsmn(p: FloatArray, frames: Int, lb: FloatArray, la: FloatArray, out: FloatArray, addResidual: Boolean) {
            for (t in 0 until frames) {
                val oOff = t * PROJ
                if (addResidual) {
                    for (c in 0 until PROJ) out[oOff + c] += p[oOff + c]
                } else {
                    System.arraycopy(p, oOff, out, oOff, PROJ)
                }
                val lbStart = maxOf(0, KERNEL - 1 - t)
                for (k in lbStart until KERNEL) {
                    val pOff = (t - (KERNEL - 1) + k) * PROJ
                    val wOff = k * PROJ
                    for (c in 0 until PROJ) out[oOff + c] += lb[wOff + c] * p[pOff + c]
                }
                val laEnd = minOf(KERNEL, frames - 1 - t)
                for (k in 0 until laEnd) {
                    val pOff = (t + 1 + k) * PROJ
                    val wOff = k * PROJ
                    for (c in 0 until PROJ) out[oOff + c] += la[wOff + c] * p[pOff + c]
                }
            }
        }

        private fun sigmoid(x: Float) = 1f / (1f + exp(-x))

        /** Dot product of [n] floats (multiple of 4), unrolled 4-way for ILP. */
        private fun dot(a: FloatArray, aAt: Int, b: FloatArray, bAt: Int, n: Int): Float {
            var s0 = 0f
            var s1 = 0f
            var s2 = 0f
            var s3 = 0f
            var k = 0
            while (k < n) {
                s0 += a[aAt + k] * b[bAt + k]
                s1 += a[aAt + k + 1] * b[bAt + k + 1]
                s2 += a[aAt + k + 2] * b[bAt + k + 2]
                s3 += a[aAt + k + 3] * b[bAt + k + 3]
                k += 4
            }
            return (s0 + s1) + (s2 + s3)
        }
    }
}
