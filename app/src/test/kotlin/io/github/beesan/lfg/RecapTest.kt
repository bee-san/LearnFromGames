// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.ask.OpenRouter
import io.github.beesan.lfg.ask.Recapper
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.data.LineDao
import io.github.beesan.lfg.data.RecapDao
import io.github.beesan.lfg.data.RecapRow
import io.github.beesan.lfg.overlay.OverlayHost.Answer
import io.github.beesan.lfg.overlay.OverlayHost.RecapOf
import io.github.beesan.lfg.overlay.Tone
import io.github.beesan.lfg.overlay.nextSays
import io.github.beesan.lfg.overlay.recapSays
import io.github.beesan.lfg.overlay.tell
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.ZoneOffset

/** Each way to a recap, from the model's answer a piece at a time to what is on the screen meanwhile. */
class RecapTest {
    private val read = (1..200).map { line("$it", "line $it.") }.toMutableList()
    private val kept = mutableListOf<RecapRow>()

    /** What the model was sent, and whether the answer was to come as it is written. */
    private val sent = mutableListOf<Pair<String, Boolean>>()

    /** The model's answer, in the pieces it comes in. */
    private var pieces = listOf<String>()

    /** What was shown of the answer while it was written. */
    private val shown = mutableListOf<String>()

    private val recapper = Recapper(
        object : LineDao by unused<LineDao>() {
            override suspend fun ofGame(gameId: String): List<GameLine> = read.filter { it.gameId == gameId }
            override suspend fun byId(id: String): GameLine? = read.firstOrNull { it.id == id }
        },
        object : RecapDao by unused<RecapDao>() {
            override suspend fun latest(gameId: String): RecapRow? = kept.lastOrNull { it.gameId == gameId }
            override suspend fun insert(recap: RecapRow): Long = kept.size.toLong().also { kept += recap }
        },
        { Prefs(openRouterKey = "key", translateInto = "English") },
        ZoneOffset.UTC,
        request = { _, body, onText, _ ->
            sent += body to (onText != null)
            var clock = 0L
            val events = pieces.map { """data: {"choices":[{"delta":{"content":${JsonPrimitive(it)}}}]}""" }
            OpenRouter.streamed(events.asSequence(), onText ?: {}) { clock += 100; clock }
        },
    )

    private fun tell(what: RecapOf, gameId: String = "g") = runBlocking { recapper.tell(what, gameId, "Quest") { shown += it } }

    @Test
    fun theSceneShowsAsItIsWritten() {
        pieces = listOf("The elder", " waits at", " the bridge.")
        assertEquals("The elder waits at the bridge.", tell(RecapOf.SCENE))
        assertEquals(listOf("The elder", "The elder waits at", "The elder waits at the bridge."), shown)
        assertTrue(sent.single().first.contains("line 200.") && sent.single().first.contains("line 141."))
        assertFalse(sent.single().first.contains("line 140."))
    }

    @Test
    fun whatToDoNextShowsAsItIsWritten() {
        pieces = listOf("Go north", " to the cave.")
        assertEquals("Go north to the cave.", tell(RecapOf.NEXT))
        assertEquals(listOf("Go north", "Go north to the cave."), shown)
        assertTrue(sent.single().first.contains("line 51."))
        assertFalse(sent.single().first.contains("line 50."))
    }

    @Test
    fun aQuestionAboutTheRecapShowsItsAnswerAsItIsWrittenWithoutTheQuestionsOfferedNext() {
        pieces = listOf("The elder", " did.", "\nQUESTIONS\n", "Why did he?\n", "Where is he?")
        val talk = runBlocking { recapper.ask("g", "Quest", "Who sent me?") { shown += it } }
        assertEquals("The elder did.", talk.turns.single().answer)
        assertEquals(listOf("Why did he?", "Where is he?"), talk.suggestions)
        assertEquals("The elder", shown.first())
        assertEquals("The elder did.", shown.last())
        assertFalse(shown.any { it.contains("QUESTIONS") || it.contains("Why") })
        assertEquals(talk, recapper.talk("g"))
    }

    @Test
    fun theStoryAndTheLastSessionNeverShowTheirJson() {
        pieces = listOf("""{"arcs": [{"title": "The village", "summary": "You arrive."}], """, """"last": "You got the sword.", "moments": []}""")
        assertEquals("The village\nYou arrive.", tell(RecapOf.STORY))
        // One recap has both: nothing is asked for twice.
        assertEquals("You got the sword.", tell(RecapOf.LAST))
        assertEquals(emptyList<String>(), shown)
        assertEquals(listOf(false), sent.map { it.second })
        // Lines read since are written on, still with nothing half written to show.
        read += line("201", "line 201.")
        tell(RecapOf.LAST)
        assertEquals(listOf(false, false), sent.map { it.second })
        assertEquals(emptyList<String>(), shown)
    }

    @Test
    fun aRecapWithNothingInItOrNothingReadSaysSo() {
        pieces = listOf("""{"arcs": [{"title": "The village"}], "last": ""}""")
        assertEquals("The recap came back empty. Try again.", assertThrows(IllegalStateException::class.java) { tell(RecapOf.LAST) }.message)
        for (what in RecapOf.entries) {
            assertEquals("Nothing has been read in this game yet.", assertThrows(OpenRouter.Failure::class.java) { tell(what, "another") }.message)
        }
    }

    @Test
    fun aRecapSaysItIsBeingWrittenUntilThereIsSomethingToRead() {
        assertEquals("Writing…" to Tone.DIM, recapSays(Answer(busy = true)))
        assertEquals("Writing…" to Tone.DIM, recapSays(Answer(busy = true, partial = "")))
        assertEquals("The eld" to Tone.TEXT, recapSays(Answer(busy = true, partial = "The eld")))
        assertEquals("The elder waits." to Tone.TEXT, recapSays(Answer("The elder waits.")))
        assertEquals("OpenRouter is busy." to Tone.ACCENT, recapSays(Answer("The elder waits.", error = "OpenRouter is busy.")))
    }

    @Test
    fun aRecapWrittenAgainSaysSoOverTheOneItHad() {
        assertEquals("Writing…\n\nYou arrive." to Tone.DIM, recapSays(Answer("You arrive.", busy = true)))
        assertEquals("The eld" to Tone.TEXT, recapSays(Answer("You arrive.", busy = true, partial = "The eld")))
    }

    @Test
    fun whatToDoNextThinksUntilThereIsSomethingToRead() {
        assertEquals("Thinking…" to Tone.DIM, nextSays(null, waiting = false))
        assertEquals("Thinking…" to Tone.DIM, nextSays(Answer("Go north.", busy = true), waiting = false))
        assertEquals("Go so" to Tone.TEXT, nextSays(Answer("Go north.", busy = true, partial = "Go so"), waiting = false))
        // A recap is being written first.
        assertEquals("Thinking…" to Tone.DIM, nextSays(Answer("Go north."), waiting = true))
        assertEquals("Go north." to Tone.TEXT, nextSays(Answer("Go north."), waiting = false))
        assertEquals("No." to Tone.ACCENT, nextSays(Answer("Go north.", error = "No."), waiting = false))
    }

    private fun line(id: String, text: String) = GameLine(
        id = id, gameId = "g", gameName = "Quest", lineText = text, timestamp = id.toDouble(), createdAt = 0, lastModified = 0, source = "ocr", charCount = text.length,
    )

    internal companion object {
        /** A table of which a test uses only what it writes itself. */
        inline fun <reified T> unused(): T =
            Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> error("${method.name} is not for this test") } as T
    }
}
