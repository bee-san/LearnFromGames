// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import android.graphics.Bitmap
import io.github.beesan.lfg.capture.ChangeProbe
import io.github.beesan.lfg.capture.Picture
import io.github.beesan.lfg.capture.ReadingPipeline
import io.github.beesan.lfg.capture.TextReader
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.data.LfgDatabase
import io.github.beesan.lfg.data.LineDao
import io.github.beesan.lfg.data.LineStore
import io.github.beesan.lfg.ocr.Frame
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

/** What there is to look up as a game's text goes from the screen and comes back. */
class ReadingPipelineTest {
    private val first = "そのとき彼女は静かに頷いて、窓の外の景色をしばらく眺めていた。"
    private val second = "彼は憂鬱な表情で曖昧に答えた。"
    private val game = Game(id = "g", packageName = "game", title = "Game")

    /** What the game shows, and how often it was read. */
    private var screen = ""
    private var reads = 0
    private var now = 0L

    /** Both lines were kept before, so that none is saved here: that needs Android's pictures. */
    private val kept = listOf(first, second).mapIndexed { i, text ->
        GameLine(id = "r$i", gameId = "g", gameName = "Game", lineText = text, timestamp = i.toDouble(), createdAt = i * 1_000L, lastModified = 0L, source = LineStore.SOURCE_OCR, charCount = text.length)
    }

    private val dao = Proxy.newProxyInstance(LineDao::class.java.classLoader, arrayOf(LineDao::class.java)) { _, method, _ ->
        if (method.name == "lastLines") kept.reversed() else error("${method.name} is not for this test")
    } as LineDao

    private class Lines : LfgDatabase() {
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

    private val pipeline = ReadingPipeline(
        LineStore(made<Lines>().also { it.dao = dao }), File("unused"),
        reader = {
            object : TextReader {
                override val name = "test"
                override suspend fun read(frame: Frame, textHeight: Int): List<TextLine> {
                    reads++
                    return listOf(TextLine(screen, Box(0, 0, 40, 10), emptyList()))
                }
            }
        },
        probe = { object : ChangeProbe { override suspend fun signature(frame: Frame) = screen } },
    )

    /** One that was never set up: nothing here gets as far as asking it. */
    private inline fun <reified T> made(): T {
        val unsafe = Class.forName("sun.misc.Unsafe")
        val it = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
        return unsafe.getMethod("allocateInstance", Class::class.java).invoke(it, T::class.java) as T
    }

    private val bitmap = made<Bitmap>()

    /** Two looks at [text], as the game's screen is looked at. */
    private fun shows(text: String) = runBlocking {
        screen = text
        repeat(2) {
            now += 340
            val picture = object : Picture {
                override val width = 40
                override val height = 10
                override fun pixelsInto(out: IntArray) = true
                override fun bitmap() = bitmap
            }
            pipeline.onFrame(text.hashCode() + 1L, picture, game, 0, now)
        }
    }

    private val lines get() = pipeline.latest.value?.lines?.map { it.text }

    @Test
    fun aLineThatComesBackAfterAnEmptyScreenCanBeLookedUpAgain() {
        shows(first)
        val reading = pipeline.latest.value
        assertEquals(listOf(first), lines)
        shows("")
        assertEquals(emptyList<String>(), lines)
        shows(first)
        assertEquals(listOf(first), lines)
        // The line it was, in the row it was kept in, and not read a second time.
        assertSame(reading, pipeline.latest.value)
        assertEquals(1, reads)
    }

    @Test
    fun anotherLineAfterAnEmptyScreenIsReadAndTheOneBeforeIsGone() {
        shows(first)
        shows("")
        shows(second)
        assertEquals(listOf(second), lines)
        shows("")
        shows(second)
        assertEquals(listOf(second), lines)
        assertEquals(2, reads)
    }

    @Test
    fun whatWasForgottenIsReadAfresh() {
        shows(first)
        shows("")
        pipeline.forget()
        shows(first)
        assertEquals(listOf(first), lines)
        assertEquals(2, reads)
    }
}
