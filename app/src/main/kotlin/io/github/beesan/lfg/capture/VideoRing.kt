// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.Surface

/**
 * The last seconds of the screen as H.264, made by the phone's own video encoder from the
 * screen-capture display's surface: what [FrameRing] keeps for a card's moving picture, a few
 * hundred kilobytes where the frames themselves were 31 MB, with nothing copied for each frame.
 * Only when a card is made are those seconds decoded ([frames]) and handed to the picture's encoder.
 *
 * The encoder is given a frame only when the screen changes, so every frame out of it is also
 * word that the screen did ([onChange]), which the reading loop uses to skip a screenshot of a
 * screen that has not.
 *
 * Its own thread ([handler]) runs the encoder's callbacks; [frames] runs on the caller's.
 */
internal class VideoRing private constructor(
    private val encoder: MediaCodec,
    val surface: Surface,
    val width: Int,
    val height: Int,
) {
    private class Sample(val data: ByteArray, val ptsUs: Long, val key: Boolean, val paused: Boolean)

    /** SPS and PPS: what a decoder needs before the first frame. */
    @Volatile
    private var config: ByteArray? = null

    private val samples = ArrayDeque<Sample>()
    private var bytes = 0L

    /** Frames from before this (uptime, µs) are not shown: the game changed ([clear]). */
    private var notBeforeUs = 0L

    @Volatile
    private var released = false

    /** Called on the encoder's thread whenever a frame comes out: the screen changed. */
    @Volatile
    var onChange: (() -> Unit)? = null

    /** Whether frames are kept for a card, or only told of. */
    @Volatile
    var keeping = false
        set(value) {
            field = value
            if (!value) synchronized(this) {
                samples.clear()
                bytes = 0
            }
        }

    private val callback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            try {
                if (info.size > 0) {
                    val buffer = codec.getOutputBuffer(index)
                    if (buffer != null) {
                        val data = ByteArray(info.size)
                        buffer.position(info.offset)
                        buffer.get(data, 0, info.size)
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                            config = data
                        } else {
                            onChange?.invoke()
                            if (keeping) add(Sample(data, uptimeUs(info.presentationTimeUs), info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0, FrameRing.paused))
                        }
                    }
                }
                codec.releaseOutputBuffer(index, false)
            } catch (e: IllegalStateException) {
                // Released meanwhile.
                if (!released) Log.w(TAG, "an encoded frame was lost", e)
            }
        }

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
            Log.w(TAG, "the screen's encoder failed", e)
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
            // Some encoders give SPS and PPS here rather than as a buffer of their own.
            val sps = format.getByteBuffer("csd-0") ?: return
            val pps = format.getByteBuffer("csd-1")
            val out = ByteArray(sps.remaining() + (pps?.remaining() ?: 0))
            sps.duplicate().get(out, 0, sps.remaining())
            pps?.duplicate()?.get(out, sps.remaining(), pps.remaining())
            if (config == null) config = out
        }
    }

    /** What is added to the encoder's times to make them uptime; null until its first frame. */
    private var shiftUs: Long? = null

    /**
     * A frame's time as uptime (µs). Frames from a display carry the uptime clock's time already; an
     * encoder that counts from its own start instead is put right by its first frame's arrival.
     */
    private fun uptimeUs(ptsUs: Long): Long {
        val shift = shiftUs ?: run {
            val now = SystemClock.uptimeMillis() * 1000
            (if (kotlin.math.abs(now - ptsUs) > CLOCK_SLACK_US) now - ptsUs else 0L).also { shiftUs = it }
        }
        return ptsUs + shift
    }

    @Synchronized
    private fun add(sample: Sample) {
        samples.addLast(sample)
        bytes += sample.data.size
        // The newest key frame and all after it stay, whatever their age: a frame needs the key frame before it.
        val oldest = sample.ptsUs - KEEP_US
        while (true) {
            val second = samples.indexOfFirst(1) { it.key }
            if (second < 0) break
            if (samples[second].ptsUs > oldest && bytes <= MAX_BYTES) break
            repeat(second) { bytes -= samples.removeFirst().data.size }
        }
    }

    private fun <T> ArrayDeque<T>.indexOfFirst(from: Int, test: (T) -> Boolean): Int {
        for (i in from until size) if (test(this[i])) return i
        return -1
    }

    /** What was kept is not shown again; the next frame is a key frame, so nothing after it needs what came before. */
    @Synchronized
    fun clear() {
        notBeforeUs = SystemClock.uptimeMillis() * 1000
        requestKeyFrame()
    }

    private fun requestKeyFrame() {
        try {
            encoder.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (_: IllegalStateException) {
        }
    }

    fun release() {
        released = true
        runCatching { encoder.stop() }
        runCatching { encoder.release() }
        runCatching { surface.release() }
    }

    /**
     * The frames shown from [fromUptimeMs] to [toUptimeMs], decoded, as RGB at [width] x [height], each
     * with its time (uptime ms). A frame the same as the one before it is left out: it was only shown
     * for longer. Frames taken while LFG covered the game are left out. Empty when there are none or
     * they cannot be decoded.
     */
    fun frames(fromUptimeMs: Long, toUptimeMs: Long): List<Pair<Long, ByteArray>> {
        val config = config ?: return emptyList()
        val (chosen, notBefore) = synchronized(this) {
            val from = maxOf(fromUptimeMs * 1000, notBeforeUs)
            val to = toUptimeMs * 1000
            // From the last key frame at or before the start: the frames before it in the window are not needed.
            var first = samples.indexOfLast { it.key && it.ptsUs <= from }
            if (first < 0) first = samples.indexOfFirst { it.key && it.ptsUs <= to }
            if (first < 0) return emptyList()
            samples.drop(first).filter { it.ptsUs <= to } to from
        }
        if (chosen.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Long, ByteArray>>()
        val decoder = try {
            MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        } catch (e: Exception) {
            Log.w(TAG, "no decoder for the screen's video", e)
            return emptyList()
        }
        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            }
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            val paused = chosen.filter { it.paused }.mapTo(HashSet()) { it.ptsUs }
            var fed = -1 // -1: the config is still to go; chosen.size: the end
            var inputDone = false
            var ended = false
            var last: ByteArray? = null
            var before: ByteArray? = null
            fun emit(ptsUs: Long, rgb: ByteArray) {
                if (last?.contentEquals(rgb) == true) return
                out += ptsUs / 1000 to rgb
                last = rgb
            }
            val started = SystemClock.uptimeMillis()
            while (!ended && SystemClock.uptimeMillis() - started < DECODE_MS) {
                if (!inputDone) {
                    val index = decoder.dequeueInputBuffer(WAIT_US)
                    if (index >= 0) {
                        val input = decoder.getInputBuffer(index)!!
                        input.clear()
                        if (fed < 0) {
                            input.put(config)
                            decoder.queueInputBuffer(index, 0, config.size, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
                        } else if (fed < chosen.size) {
                            val sample = chosen[fed]
                            input.put(sample.data)
                            decoder.queueInputBuffer(index, 0, sample.data.size, sample.ptsUs, if (sample.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        } else {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        }
                        fed++
                    }
                }
                val index = decoder.dequeueOutputBuffer(info, WAIT_US)
                if (index < 0) continue
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) ended = true
                if (info.size > 0 && info.presentationTimeUs !in paused) {
                    decoder.getOutputImage(index)?.use { image ->
                        val rgb = rgbOf(image, decoder.outputFormat) ?: return@use
                        if (info.presentationTimeUs < notBefore) {
                            // What the screen showed as the window opened: shown from its start.
                            before = rgb
                        } else {
                            before?.let { emit(notBefore, it) }
                            before = null
                            emit(info.presentationTimeUs, rgb)
                        }
                    }
                }
                decoder.releaseOutputBuffer(index, false)
            }
            before?.let { emit(notBefore, it) }
        } catch (e: Exception) {
            Log.w(TAG, "could not decode the screen's video", e)
            return emptyList()
        } finally {
            runCatching { decoder.stop() }
            runCatching { decoder.release() }
        }
        return out
    }

    /** [image] (YUV 4:2:0, any layout) as RGB at [width] x [height]; null for another size. */
    private fun rgbOf(image: Image, format: MediaFormat): ByteArray? {
        val crop = image.cropRect
        if (crop.width() < width || crop.height() < height) return null
        val full = format.containsKey(MediaFormat.KEY_COLOR_RANGE) && format.getInteger(MediaFormat.KEY_COLOR_RANGE) == MediaFormat.COLOR_RANGE_FULL
        val bt709 = format.containsKey(MediaFormat.KEY_COLOR_STANDARD) && format.getInteger(MediaFormat.KEY_COLOR_STANDARD) == MediaFormat.COLOR_STANDARD_BT709
        val planes = image.planes
        val y = planes[0]
        val u = planes[1]
        val v = planes[2]
        val yRow = ByteArray(y.rowStride)
        val uRow = ByteArray(u.rowStride)
        val vRow = ByteArray(v.rowStride)
        val rgb = ByteArray(width * height * 3)
        // Integer YUV to RGB, scaled by 1024.
        val rv = if (bt709) 1613 else 1436
        val gu = if (bt709) 192 else 352
        val gv = if (bt709) 479 else 731
        val bu = if (bt709) 1901 else 1815
        val yScale = if (full) 1024 else 1192
        val yOffset = if (full) 0 else 16
        var dst = 0
        for (row in 0 until height) {
            val sy = crop.top + row
            y.buffer.position(sy * y.rowStride)
            y.buffer.get(yRow, 0, minOf(y.rowStride, y.buffer.remaining()))
            if (row % 2 == 0) {
                val cy = sy / 2
                u.buffer.position(cy * u.rowStride)
                u.buffer.get(uRow, 0, minOf(u.rowStride, u.buffer.remaining()))
                v.buffer.position(cy * v.rowStride)
                v.buffer.get(vRow, 0, minOf(v.rowStride, v.buffer.remaining()))
            }
            for (col in 0 until width) {
                val sx = crop.left + col
                val yy = ((yRow[sx * y.pixelStride].toInt() and 0xFF) - yOffset) * yScale
                val cu = (uRow[(sx / 2) * u.pixelStride].toInt() and 0xFF) - 128
                val cv = (vRow[(sx / 2) * v.pixelStride].toInt() and 0xFF) - 128
                rgb[dst++] = clamp((yy + rv * cv) shr 10)
                rgb[dst++] = clamp((yy - gu * cu - gv * cv) shr 10)
                rgb[dst++] = clamp((yy + bu * cu) shr 10)
            }
        }
        return rgb
    }

    private fun clamp(value: Int): Byte = value.coerceIn(0, 255).toByte()

    companion object {
        private const val TAG = "LfgVideo"

        /** Seconds kept: FrameRing's window before and after a line, and a little over. */
        private const val KEEP_US = 10_000_000L

        /** However much the screen moves, no more than this is kept. */
        private const val MAX_BYTES = 8L shl 20

        private const val WAIT_US = 10_000L

        /** An encoder's times further than this from the uptime clock are its own count. */
        private const val CLOCK_SLACK_US = 60_000_000L
        private const val DECODE_MS = 10_000L

        /**
         * An encoder for a [width] x [height] screen at no more than 10 frames a second, its frames
         * kept from [handler]'s thread; null when the phone has none for that size, and the caller
         * goes on as before.
         */
        fun start(width: Int, height: Int, handler: Handler): VideoRing? {
            var encoder: MediaCodec? = null
            var surface: Surface? = null
            return try {
                val (name, size) = supported(width, height) ?: return null
                val (w, h) = size
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                    setInteger(MediaFormat.KEY_FRAME_RATE, FrameRing.FPS)
                    setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, FrameRing.FPS.toFloat())
                    setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, 1f)
                    // Not in real time: a game's frames come first.
                    setInteger(MediaFormat.KEY_PRIORITY, 1)
                    // Each frame out as soon as it is in, none held back to wait for the next: a frame out is also
                    // word that the screen changed, and a screen that changed once may not change again for a while.
                    setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                    setInteger(MediaFormat.KEY_LATENCY, 1)
                }
                encoder = MediaCodec.createByCodecName(name)
                val ring = arrayOfNulls<VideoRing>(1)
                encoder.setCallback(object : MediaCodec.Callback() {
                    override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit
                    override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
                        ring[0]?.callback?.onOutputBufferAvailable(codec, index, info) ?: runCatching { codec.releaseOutputBuffer(index, false) }
                    }
                    override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
                        ring[0]?.callback?.onError(codec, e)
                    }
                    override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
                        ring[0]?.callback?.onOutputFormatChanged(codec, format)
                    }
                }, handler)
                encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                surface = encoder.createInputSurface()
                VideoRing(encoder, surface, w, h).also {
                    ring[0] = it
                    encoder.start()
                }
            } catch (e: Exception) {
                Log.w(TAG, "no encoder for the screen at $width x $height: frames are copied as before", e)
                runCatching { encoder?.release() }
                runCatching { surface?.release() }
                null
            }
        }

        /**
         * The H.264 encoder to use, the phone's own hardware first, and the size it takes: [width] x [height],
         * else that rounded down to whole blocks of 16. Null when there is none.
         */
        private fun supported(width: Int, height: Int): Pair<String, Pair<Int, Int>>? {
            val info = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) } }
                .sortedByDescending { it.isHardwareAccelerated }
                .firstOrNull() ?: return null
            val caps = info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities ?: return null
            if (caps.isSizeSupported(width, height)) return info.name to (width to height)
            val w = width and 15.inv()
            val h = height and 15.inv()
            return if (w >= 16 && h >= 16 && caps.isSizeSupported(w, h)) info.name to (w to h) else null
        }

        /** Plenty for 480 pixels across at 10 frames a second: text stays sharp. */
        private const val BIT_RATE = 1_500_000
    }
}
