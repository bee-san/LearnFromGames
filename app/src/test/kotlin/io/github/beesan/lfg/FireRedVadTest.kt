package io.github.beesan.lfg

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import io.github.beesan.lfg.capture.FireRedVad
import io.github.beesan.lfg.capture.VoiceFinder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * The app's own pure-Kotlin FireRedVAD (with float16 weights) against the
 * published float32 ONNX model run by ONNX Runtime, frame by frame on the same
 * features and audio.
 */
class FireRedVadTest {
    // Float16 weight quantisation introduces at most ~1e-3 drift in sigmoid probabilities.
    private val tolerance = 5e-3f

    private fun port() = File("src/main/assets/${VoiceFinder.ASSET}").inputStream().use { FireRedVad.load(it) }

    private class Reference : AutoCloseable {
        val env: OrtEnvironment = OrtEnvironment.getEnvironment()
        val session: OrtSession = env.createSession(javaClass.getResourceAsStream("/vad/fireredvad_vad.onnx")!!.readBytes())

        fun run(features: FloatArray, numFrames: Int): FloatArray {
            val shape = longArrayOf(1L, numFrames.toLong(), FireRedVad.NBINS.toLong())
            return OnnxTensor.createTensor(env, FloatBuffer.wrap(features), shape).use { x ->
                session.run(mapOf("feat" to x)).use { result ->
                    @Suppress("UNCHECKED_CAST")
                    val out = result[0].value as Array<Array<FloatArray>>
                    FloatArray(numFrames) { t -> out[0][t][0] }
                }
            }
        }

        override fun close() {
            session.close()
        }
    }

    /** The test voice, 16 kHz, on the int16 scale (`-32768..32767`). */
    private fun voice(): FloatArray {
        val bytes = javaClass.getResourceAsStream("/sound/voice.s16le")!!.readBytes()
        val shorts = ShortArray(bytes.size / 2).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
        return FloatArray(shorts.size) { shorts[it].toFloat() }
    }

    private fun noise(samples: Int, amplitude: Float): FloatArray {
        val random = Random(7)
        return FloatArray(samples) { (random.nextFloat() * 2f - 1f) * amplitude }
    }

    private fun voiceOverMusic(): FloatArray {
        val voice = voice()
        return FloatArray(voice.size + 16_000) { i ->
            val t = i / 16_000.0
            val music = 4500.0 * (sin(2 * PI * 220 * t) + sin(2 * PI * 277.18 * t) + sin(2 * PI * 329.63 * t)) / 3.0
            val v = if (i - 8_000 in voice.indices) voice[i - 8_000] else 0f
            (music + v).toFloat().coerceIn(-32768f, 32767f)
        }
    }

    private fun compare(clip: FloatArray): Float {
        val vad = port()
        val numFrames = FireRedVad.frameCount(clip.size)
        val feat = vad.extractFeatures(clip)
        val ours = vad.runFeatures(feat, numFrames)
        var worst = 0f
        Reference().use { ref ->
            val theirs = ref.run(feat, numFrames)
            assertEquals(theirs.size, ours.size)
            for (t in ours.indices) {
                val diff = abs(ours[t] - theirs[t])
                assertEquals("frame $t", theirs[t], ours[t], tolerance)
                worst = maxOf(worst, diff)
            }
        }
        return worst
    }

    @Test
    fun `matches the published model on a spoken line`() {
        val worst = compare(voice())
        println("FireRedVAD port, voice: largest difference $worst")
    }

    @Test
    fun `matches the published model on a line over music`() {
        val worst = compare(voiceOverMusic())
        println("FireRedVAD port, voice over music: largest difference $worst")
    }

    @Test
    fun `matches the published model on noise and silence`() {
        println("FireRedVAD port, noise: largest difference ${compare(noise(16_000 * 3, 16000f))}")
        println("FireRedVAD port, quiet noise: largest difference ${compare(noise(16_000 * 2, 300f))}")
        println("FireRedVAD port, silence: largest difference ${compare(FloatArray(16_000 * 2))}")
    }

    @Test
    fun `speed on a spoken clip`() {
        val clip = voiceOverMusic()
        val vad = port()
        repeat(3) { vad.probabilities(clip) }
        val start = System.nanoTime()
        val rounds = 5
        repeat(rounds) { vad.probabilities(clip) }
        val ms = (System.nanoTime() - start) / 1e6 / rounds
        println("FireRedVAD port: %.1f ms for %.1f s of audio".format(ms, clip.size / 16_000.0))
        assertTrue("FireRedVAD ran slowly: $ms ms", ms < 5000.0)
    }
}
