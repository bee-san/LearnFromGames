// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import android.graphics.Bitmap
import io.github.beesan.lfg.capture.Picture
import io.github.beesan.lfg.data.LfgDatabase
import io.github.beesan.lfg.data.LineDao

/** One that was never set up: nothing here gets as far as asking it. */
internal inline fun <reified T> made(): T {
    val unsafe = Class.forName("sun.misc.Unsafe")
    val it = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
    return unsafe.getMethod("allocateInstance", Class::class.java).invoke(it, T::class.java) as T
}

/** The database as a test that only reads lines uses it: nothing else here answers. */
internal class Lines : LfgDatabase() {
    lateinit var dao: LineDao
    override fun lines() = dao
    override fun games() = error("unused")
    override fun lookups() = error("unused")
    override fun cards() = error("unused")
    override fun recaps() = error("unused")
    override fun questions() = error("unused")
    override fun explanations() = error("unused")
    override fun michi() = error("unused")
    override fun clearAllTables() = Unit
    override fun createInvalidationTracker() = error("unused")
}

/** A picture whose pixels are only asked for as a bitmap: a look at a screen, cheaply. */
internal fun testPicture(bitmap: Bitmap) = object : Picture {
    override val width = 40
    override val height = 10
    override fun pixelsInto(out: IntArray) = true
    override fun bitmap() = bitmap
}
