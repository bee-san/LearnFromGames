// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import io.github.beesan.lfg.anki.Avif
import io.github.beesan.lfg.core.BlackBars
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.ocr.Frame
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer

/**
 * The last few seconds of the game at up to 10 fps, downscaled, for the
 * animated AVIF on a card: the line appearing, as it happened.
 *
 * When screen capture consent is active ([SoundCapture]), the downscaled
 * VirtualDisplay feeds the phone's own video encoder ([VideoRing]): the last
 * seconds are kept as H.264, and decoded only when a card is made. Where there
 * is no such encoder its frames are copied here at 10 fps instead. Without the
 * consent (or on a secondary screen), frames fall back to what the reader
 * captures (~3 fps). Nothing is kept unless animated pictures are switched on.
 *
 * A frame the same as the last is never kept twice: the one before is only
 * shown for longer. Arrays of frames that left the ring are used again.
 */
object FrameRing {
    @Volatile
    var enabled: Boolean = false
        set(value) {
            val changed = field != value
            field = value
            if (!value) clear()
            if (changed) onEnabledChanged?.invoke(value)
        }

    /** True while LFG's own overlay covers the default screen, so MediaProjection skips those frames. */
    @Volatile
    var paused: Boolean = false

    /** Called when [enabled] changes so [SoundService] can start or stop its VirtualDisplay. */
    @Volatile
    var onEnabledChanged: ((Boolean) -> Unit)? = null

    /** Target capture cadence for smooth animation (~10 fps). */
    const val FPS = 10
    const val FRAME_INTERVAL_MS = 1000L / FPS

    /** Maximum width of captured animation frames (kept even for YUV420). */
    const val MAX_WIDTH = 480

    /** How long before and after a line began to appear its animation may run. */
    private const val BEFORE_MS = 1_000L
    private const val AFTER_MS = 6_000L

    /** Rolling buffer capacity (~8 seconds of continuous 10 fps motion). */
    private const val FRAMES = 80

    /** Arrays kept for frames to come. */
    private const val SPARE = 4

    /** Maximum frames encoded into one animated AVIF (keeps encoding fast and files small). */
    internal const val MAX_CLIP_FRAMES = 50

    /** While projection frames arrived within this window, ignore slower accessibility frames. */
    private const val PROJECTION_FRESH_MS = 1_500L

    private class Small(val width: Int, val height: Int, val rgb: ByteArray, val atMs: Long)

    private val frames = ArrayDeque<Small>()
    private var projectionAtMs = 0L

    /** The screen's video, while [SoundService] has one; its frames are then the ones used. */
    @Volatile
    internal var video: VideoRing? = null

    /** Arrays of frames that left the ring, for the next frames of the same size. */
    private val spare = ArrayDeque<ByteArray>()

    @Synchronized
    fun clear() {
        while (frames.isNotEmpty()) recycle(frames.removeFirst().rgb)
        projectionAtMs = 0L
        video?.clear()
    }

    private fun recycle(rgb: ByteArray) {
        if (spare.size < SPARE) spare.addLast(rgb)
    }

    /** An array for a frame of [size] bytes: one used before when there is one. */
    private fun take(size: Int): ByteArray {
        while (spare.isNotEmpty()) {
            val array = spare.removeLast()
            if (array.size == size) return array
        }
        return ByteArray(size)
    }

    /**
     * Offers a frame captured by [ReadingPipeline] (accessibility screenshots, ~3 fps).
     * Ignored while smooth MediaProjection frames are actively arriving.
     */
    @Synchronized
    fun offer(frame: Frame, atMs: Long) {
        if (!enabled) {
            clear()
            return
        }
        // The screen's video has every change already, the ones the reader saw among them.
        if (video?.keeping == true) return
        if (projectionAtMs != 0L && atMs - projectionAtMs < PROJECTION_FRESH_MS) return
        val factor = ((frame.width + MAX_WIDTH - 1) / MAX_WIDTH).coerceAtLeast(1)
        val w = (frame.width / factor) and 1.inv()
        val h = (frame.height / factor) and 1.inv()
        if (w < 2 || h < 2) return
        val rgb = take(w * h * 3)
        var dst = 0
        for (y in 0 until h) {
            val row = y * factor * frame.width
            for (x in 0 until w) {
                val p = frame.argb[row + x * factor]
                rgb[dst++] = ((p ushr 16) and 0xFF).toByte()
                rgb[dst++] = ((p ushr 8) and 0xFF).toByte()
                rgb[dst++] = (p and 0xFF).toByte()
            }
        }
        push(w, h, rgb, atMs)
    }

    /**
     * Offers a frame captured by [SoundService]'s downscaled VirtualDisplay (RGBA_8888, ~10 fps).
     */
    @Synchronized
    fun offerProjection(rgba: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int, atMs: Long) {
        if (!enabled || paused) return
        val w = width and 1.inv()
        val h = height and 1.inv()
        if (w < 2 || h < 2 || pixelStride < 3) return
        projectionAtMs = atMs
        val rgb = take(w * h * 3)
        val row = rowBuffer?.takeIf { it.size >= rowStride } ?: ByteArray(rowStride).also { rowBuffer = it }
        var dst = 0
        for (y in 0 until h) {
            rgba.position(y * rowStride)
            val toRead = minOf(rowStride, rgba.remaining())
            if (toRead < w * pixelStride) {
                recycle(rgb)
                return
            }
            rgba.get(row, 0, toRead)
            var src = 0
            for (x in 0 until w) {
                rgb[dst++] = row[src]
                rgb[dst++] = row[src + 1]
                rgb[dst++] = row[src + 2]
                src += pixelStride
            }
        }
        push(w, h, rgb, atMs)
    }

    /** How many frames are kept: for tests. */
    internal val kept: Int @Synchronized get() = frames.size

    /** One row of a projection frame, read before its pixels are picked out. */
    private var rowBuffer: ByteArray? = null

    private fun push(w: Int, h: Int, rgb: ByteArray, atMs: Long) {
        frames.lastOrNull()?.let { if (it.width != w || it.height != h) clear() }
        // A frame identical to the last adds nothing: a static line waiting to be read must not evict how it arrived.
        if (frames.lastOrNull()?.rgb?.contentEquals(rgb) == true) {
            recycle(rgb)
            return
        }
        frames.addLast(Small(w, h, rgb, atMs))
        while (frames.size > FRAMES) recycle(frames.removeFirst().rgb)
    }

    /** The frames from [fromMs] to [toMs] (wall clock), decoded from the screen's video; empty when there is none. */
    private fun fromVideo(fromMs: Long, toMs: Long): List<Small> {
        val ring = video?.takeIf { it.keeping } ?: return emptyList()
        // The video's clock is the uptime one.
        val offset = System.currentTimeMillis() - SystemClock.uptimeMillis()
        return ring.frames(fromMs - offset, toMs - offset).map { (at, rgb) -> Small(ring.width, ring.height, rgb, at + offset) }
    }

    /**
     * An animated AVIF of the frames from [BEFORE_MS] before [fromMs] to [AFTER_MS] after it, or
     * null when there are too few to move or encoding fails. Falls back to animated WebP if the
     * AVIF encoder is unavailable.
     */
    fun animation(fromMs: Long?, dir: File, name: String, trimBars: Boolean = false): File? {
        if (fromMs == null) return null
        val decoded = fromVideo(fromMs - BEFORE_MS, fromMs + AFTER_MS)
        val snapshot = if (decoded.size >= 2) subsample(decoded, MAX_CLIP_FRAMES) else synchronized(this) {
            // Copied, as the ring's arrays are used again once their frames leave it.
            val chosen = frames.filter { it.atMs >= fromMs - BEFORE_MS && it.atMs <= fromMs + AFTER_MS }
            if (chosen.size < 2) return null
            subsample(chosen, MAX_CLIP_FRAMES).map { Small(it.width, it.height, it.rgb.copyOf(), it.atMs) }
        }
        val durations = frameDurations(snapshot.map { it.atMs })
        val last = snapshot.last()
        val whole = Box(0, 0, last.width, last.height)
        val rawBox = if (trimBars) BlackBars.inside(rgbToArgb(last.rgb, last.width, last.height), last.width, last.height) else whole
        val box = evenBox(rawBox, last.width, last.height)
        val rgbFrames = Array(snapshot.size) { i ->
            if (box == whole) snapshot[i].rgb else cropRgb(snapshot[i].rgb, last.width, box)
        }
        dir.mkdirs()
        val avifFile = File(dir, "$name.avif")
        if (Avif.encodeAnimation(rgbFrames, box.width, box.height, durations, avifFile)) return avifFile
        // Fallback if liblfg_avif is unavailable on this build.
        val bytes = try {
            AnimatedWebp.encode(
                Array(rgbFrames.size) { rgbToArgb(rgbFrames[it], box.width, box.height) },
                box.width, box.height, durations, 70,
            )
        } catch (_: Throwable) {
            null
        } ?: return null
        return File(dir, "$name.webp").apply { writeBytes(bytes) }
    }

    /** Evenly keeps at most [limit] frames while always preserving the first and last frame. */
    internal fun <T> subsample(items: List<T>, limit: Int): List<T> {
        if (items.size <= limit || limit < 2) return items
        return List(limit) { i ->
            val idx = (i.toLong() * (items.size - 1) / (limit - 1)).toInt()
            items[idx]
        }
    }

    /** Duration in ms for each frame from their capture timestamps; the final frame holds for 1 s before looping. */
    internal fun frameDurations(timesMs: List<Long>): IntArray = IntArray(timesMs.size) { i ->
        if (i + 1 < timesMs.size) (timesMs[i + 1] - timesMs[i]).toInt().coerceIn(50, 1000) else 1000
    }

    /** Ensures width and height are even (>= 2) for clean YUV420 encoding. */
    internal fun evenBox(box: Box, maxW: Int, maxH: Int): Box {
        val w = (box.width and 1.inv()).coerceAtLeast(2).coerceAtMost(maxW and 1.inv())
        val h = (box.height and 1.inv()).coerceAtLeast(2).coerceAtMost(maxH and 1.inv())
        val left = box.left.coerceIn(0, maxW - w)
        val top = box.top.coerceIn(0, maxH - h)
        return Box(left, top, left + w, top + h)
    }

    internal fun cropRgb(rgb: ByteArray, srcWidth: Int, box: Box): ByteArray {
        val out = ByteArray(box.width * box.height * 3)
        val rowBytes = box.width * 3
        for (y in 0 until box.height) {
            System.arraycopy(rgb, ((box.top + y) * srcWidth + box.left) * 3, out, y * rowBytes, rowBytes)
        }
        return out
    }

    internal fun rgbToArgb(rgb: ByteArray, width: Int, height: Int): IntArray {
        val out = IntArray(width * height)
        var src = 0
        for (i in out.indices) {
            val r = rgb[src++].toInt() and 0xFF
            val g = rgb[src++].toInt() and 0xFF
            val b = rgb[src++].toInt() and 0xFF
            out[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return out
    }
}

/** libwebp's animation encoder: fallback when the AVIF encoder is unavailable. */
object AnimatedWebp {
    init {
        System.loadLibrary("lfg")
    }

    /** Frames of packed ARGB, all [width] x [height]; each shown for its duration in milliseconds. */
    fun encode(frames: Array<IntArray>, width: Int, height: Int, durationsMs: IntArray, quality: Int): ByteArray? =
        nativeEncode(frames, width, height, durationsMs, quality)

    private external fun nativeEncode(frames: Array<IntArray>, width: Int, height: Int, durationsMs: IntArray, quality: Int): ByteArray?
}
