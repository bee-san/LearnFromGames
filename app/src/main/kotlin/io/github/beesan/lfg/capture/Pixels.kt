// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.hardware.HardwareBuffer
import android.util.Log

/** A screen's pixels read where Android keeps them (lfg_pixels.cpp), without a copy into Java. */
object Pixels {
    init {
        System.loadLibrary("lfg")
    }

    /** A fingerprint of every [step]th row of an ARGB_8888 [bitmap]; 0 when it cannot be read. */
    fun rowsHash(bitmap: Bitmap, step: Int): Long = nativeRowsHash(bitmap, step)

    /**
     * [bitmap]'s pixels as they are stored, each 0xAARRGGBB, written into
     * [out], which must hold them all. For an opaque sRGB picture that is
     * what [Bitmap.getPixels] gives; a wide-gamut screen's colours are left
     * as the screen has them, where getPixels converts each to sRGB, which no
     * reader of text needs. False when the picture cannot be read this way:
     * the caller then asks getPixels.
     *
     * The first picture of a run is read both ways and what was found is
     * logged: how long each took and whether they agree.
     */
    fun argb(bitmap: Bitmap, out: IntArray): Boolean {
        if (bitmap.config != Bitmap.Config.ARGB_8888) return false
        val started = System.nanoTime()
        val kind = nativeArgb(bitmap, out)
        if (kind == 0) return false
        if (!compared) {
            compared = true
            val took = System.nanoTime() - started
            val proof = IntArray(bitmap.width * bitmap.height)
            val before = System.nanoTime()
            bitmap.getPixels(proof, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val slow = System.nanoTime() - before
            val differ = proof.indices.count { proof[it] != out[it] }
            Log.i(
                TAG,
                "%d x %d, %s, %s: read here in %.1f ms, by getPixels in %.1f ms, %d pixels differ".format(
                    bitmap.width, bitmap.height, bitmap.colorSpace?.name, if (kind == 1) "opaque" else "see-through somewhere",
                    took / 1e6, slow / 1e6, differ,
                ),
            )
        }
        return true
    }

    /**
     * A screenshot's pixels read from its graphics buffer into [out], as [argb] reads a Bitmap's,
     * with no Bitmap made: one picture of the screen copied out is 8 MB at 1080p. False when the
     * buffer cannot be read this way; the caller then copies it out as before.
     *
     * The first buffer of a run is also copied out and read the old way: when the two differ, or
     * reading the buffer is the slower (graphics memory the processor reads uncached), buffers are
     * not read again this run. What was found is logged.
     */
    fun argb(buffer: HardwareBuffer, colorSpace: ColorSpace?, out: IntArray): Boolean {
        if (!bufferReads) return false
        val started = System.nanoTime()
        val kind = try {
            nativeBufferArgb(buffer, out)
        } catch (e: Throwable) {
            Log.w(TAG, "could not read a screenshot's buffer", e)
            0
        }
        val took = System.nanoTime() - started
        if (kind == 0) {
            bufferReads = false
            Log.i(TAG, "screenshots are copied out: their buffer cannot be read (format ${buffer.format}, usage ${buffer.usage})")
            return false
        }
        if (!bufferCompared) {
            bufferCompared = true
            val before = System.nanoTime()
            val copy = try {
                Bitmap.wrapHardwareBuffer(buffer, colorSpace)?.let { hardware -> hardware.copy(Bitmap.Config.ARGB_8888, false).also { hardware.recycle() } }
            } catch (_: Exception) {
                null
            }
            val proof = IntArray(buffer.width * buffer.height)
            val read = copy != null && argb(copy, proof)
            val slow = System.nanoTime() - before
            copy?.recycle()
            if (read) {
                val differ = proof.indices.count { proof[it] != out[it] }
                bufferReads = differ == 0 && took <= slow
                // This picture is read as it always was.
                if (differ != 0) System.arraycopy(proof, 0, out, 0, proof.size)
                Log.i(
                    TAG,
                    "%d x %d: buffer read in %.1f ms, copied out and read in %.1f ms, %d pixels differ: %s".format(
                        buffer.width, buffer.height, took / 1e6, slow / 1e6, differ, if (bufferReads) "buffers are read" else "screenshots are copied out",
                    ),
                )
            }
        }
        return true
    }

    @Volatile
    private var bufferReads = true

    @Volatile
    private var bufferCompared = false

    private const val TAG = "LfgPixels"

    @Volatile
    private var compared = false

    /**
     * A still lossy WebP, or null. [method] trades size for speed, 0 to 6: Android's own
     * Bitmap.compress always takes the slowest.
     */
    fun webp(bitmap: Bitmap, quality: Int, method: Int = FAST): ByteArray? = nativeEncodeWebp(bitmap, quality, method)

    /** On 40 of the OCR bench's 1080p game screens (PixelsBench): 127 ms and 128 KB a screen, against 337 ms and 123 KB for Bitmap.compress. */
    const val FAST = 2

    @JvmStatic
    private external fun nativeRowsHash(bitmap: Bitmap, step: Int): Long

    @JvmStatic
    private external fun nativeArgb(bitmap: Bitmap, out: IntArray): Int

    @JvmStatic
    private external fun nativeBufferArgb(buffer: HardwareBuffer, out: IntArray): Int

    @JvmStatic
    private external fun nativeEncodeWebp(bitmap: Bitmap, quality: Int, method: Int): ByteArray?
}
