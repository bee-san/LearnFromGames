// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Screen capture at the screen's own size, its frames passed on small to the encoder of [ring]. The newest frame
 * is at hand for the reader ([picture]), as often as it is asked for.
 *
 * One display does both, and does not change its size, for two reasons found on Android 13: a second display of the
 * same consent takes the screen from the first, for good, and one made larger only while pictures are wanted now
 * and then goes on showing the screen at the size it had. So while this runs, Android draws the screen a second
 * time at full size whenever something on it moves: the price of it.
 *
 * Frames come and are passed on on [handler]'s thread.
 */
internal class ScreenRelay(val width: Int, val height: Int, private val ring: VideoRing, private val handler: Handler) {
    /** A frame in graphics memory, for as long as anything uses it: each [use] ends in a [done]. */
    class Frame(val image: Image) {
        private var users = 1

        @Synchronized
        fun use(): Frame? = if (users == 0) null else also { users++ }

        @Synchronized
        fun done() {
            if (--users == 0) image.close()
        }
    }

    private val reader = ImageReader.newInstance(
        width, height, PixelFormat.RGBA_8888, IMAGES, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_CPU_READ_OFTEN,
    )

    /** What screen capture's display draws on. */
    val surface: Surface get() = reader.surface

    private var latest: Frame? = null
    private val first = CompletableDeferred<Unit>()
    private var closed = false

    private var renderer: HardwareRenderer? = null
    private val node = RenderNode("lfg-relay").apply { setPosition(0, 0, ring.width, ring.height) }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var passedAt = 0L
    private var passing = false

    init {
        reader.setOnImageAvailableListener({ came() }, handler)
    }

    /** The newest frame that has come is [latest]. */
    @Synchronized
    private fun takeNewest() {
        val image = (if (closed) null else runCatching { reader.acquireLatestImage() }.getOrNull()) ?: return
        latest?.done()
        latest = Frame(image)
    }

    private fun came() {
        takeNewest()
        first.complete(Unit)
        ScreenChanges.changed()
        passOn()
    }

    /** The newest frame goes to the encoder, no sooner than a tenth of a second after the one before; if frames are kept for cards at all. */
    private fun passOn() {
        synchronized(this) {
            if (closed || passing || !ring.keeping) return
            passing = true
        }
        handler.postAtTime(pass, passedAt + FrameRing.FRAME_INTERVAL_MS)
    }

    private val pass = Runnable {
        passedAt = SystemClock.uptimeMillis()
        val frame = synchronized(this) {
            passing = false
            if (closed) null else latest?.use()
        } ?: return@Runnable
        try {
            frame.image.hardwareBuffer?.use(::draw)
        } catch (e: Exception) {
            Log.w(TAG, "a frame was not passed on", e)
        } finally {
            frame.done()
        }
    }

    private fun draw(buffer: HardwareBuffer) {
        val to = renderer ?: HardwareRenderer().also {
            it.setContentRoot(node)
            it.setSurface(ring.surface)
            renderer = it
        }
        val bitmap = Bitmap.wrapHardwareBuffer(buffer, null) ?: return
        val canvas = node.beginRecording(ring.width, ring.height)
        try {
            canvas.drawBitmap(bitmap, null, Rect(0, 0, ring.width, ring.height), paint)
        } finally {
            node.endRecording()
        }
        // The frame is not let go before it is drawn.
        to.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        bitmap.recycle()
    }

    /** The screen as it is now, or null when screen capture has not shown it yet. The caller is [Frame.done] with it. */
    suspend fun picture(): Frame? {
        withTimeoutOrNull(FIRST_MS) { first.await() }
        // Not the one the frames' thread last saw: that may be busy passing one on, and newer ones wait for it.
        takeNewest()
        return synchronized(this) { latest?.use() }
    }

    /** Before the encoder is gone, and on the thread that set this up. */
    fun close() {
        synchronized(this) {
            closed = true
            latest?.done()
            latest = null
        }
        first.complete(Unit)
        handler.removeCallbacks(pass)
        // The renderer is the frames' thread's own: it may be drawing.
        val gone = java.util.concurrent.CountDownLatch(1)
        handler.post {
            runCatching { renderer?.destroy() }
            renderer = null
            gone.countDown()
        }
        runCatching { gone.await(CLOSE_MS, java.util.concurrent.TimeUnit.MILLISECONDS) }
        runCatching { reader.close() }
    }

    private companion object {
        const val TAG = "LfgPictures"

        /** The newest one, one being read, one being passed on, one coming, and one to be passed over for it. */
        const val IMAGES = 5

        /** The first frame comes within a few of the screen's own; one that has not is not coming. */
        const val FIRST_MS = 250L
        const val CLOSE_MS = 200L
    }
}
