// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.graphics.Bitmap

/**
 * A picture for [ReadingPipeline]: its size at once, its pixels and a Bitmap of it only when asked
 * for. Most pictures are only probed, which needs the pixels alone; a Bitmap is made for one whose
 * lines are kept, to save it.
 */
interface Picture {
    val width: Int
    val height: Int

    /** Its pixels, each 0xAARRGGBB, into [out], which holds [width] x [height]; false when they cannot be had. */
    fun pixelsInto(out: IntArray): Boolean

    /** A software Bitmap of it, still the picture's own: not recycled by the caller. Null when there is none. */
    fun bitmap(): Bitmap?

    companion object {
        /** A Bitmap already made. */
        fun of(bitmap: Bitmap): Picture = object : Picture {
            override val width get() = bitmap.width
            override val height get() = bitmap.height
            override fun bitmap() = bitmap
            override fun pixelsInto(out: IntArray): Boolean {
                if (!Pixels.argb(bitmap, out)) bitmap.getPixels(out, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                return true
            }
        }
    }
}
