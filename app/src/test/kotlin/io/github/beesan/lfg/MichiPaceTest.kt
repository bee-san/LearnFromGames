// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.michi.MichiAnswer
import io.github.beesan.lfg.michi.MichiLink
import io.github.beesan.lfg.michi.MichiPace
import io.github.beesan.lfg.michi.MichiSync
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** When lines get to Michi, over hours of reading on a clock the test sets. Android's part is played by [works]. */
class MichiPaceTest {
    private val db = MichiSyncTest.Tables()
    private val memory = MichiSyncTest.Memory(MichiLink("https://michi.example.com", on = true))
    private var clock = START
    private var online = true
    private val pace = MichiPace { clock }

    /** When each send was made, and when each line and card first got there. */
    private val calls = mutableListOf<Long>()
    private val there = mutableMapOf<String, Long>()
    private val texts = mutableListOf<Int>()
    private val sync = MichiSync(
        memory, db, "io.github.beesan.lfg", { true },
        send = { _, body ->
            calls += clock
            if (online) for (row in Json.parseToJsonElement(body.decodeToString()).jsonObject["rows"]!!.jsonArray.map { it.jsonObject }) {
                there.putIfAbsent(row["id"]!!.jsonPrimitive.content, clock)
                row["chars"]?.let { texts += it.jsonPrimitive.content.toInt() }
            }
            if (online) MichiAnswer.Taken() else MichiAnswer.Trouble("No answer.", again = true)
        },
        check = { throw AssertionError("asked for nothing") },
        clock = { clock },
    )

    /** Work that waits, by its name, and when it is due: as MichiWorker leaves it with Android. */
    private val works = mutableMapOf<String, Long>()

    /** When each line was read. */
    private val read = mutableMapOf<String, Long>()

    @After
    fun close() = db.close()

    private fun line(text: String = "夏の海は、青いね。") {
        val id = "l${read.size}"
        read[id] = clock
        db.line(id, "g", text, at = clock)
        news()
    }

    private fun news() {
        if (!pace.news(on = true)) return
        works["soon"] = clock + MichiPace.AFTER_MS
        works.putIfAbsent("meanwhile", clock + MichiPace.MEANWHILE_MS)
    }

    /** Lets time go by up to [until], doing the work that comes due. */
    private fun pass(until: Long) {
        while (true) {
            val (name, due) = works.entries.minByOrNull { it.value }?.takeIf { it.value <= until } ?: break
            clock = due
            works.remove(name)
            val sent = runBlocking { sync.run(asked = false, pace::reading, meanwhile = name == "meanwhile") }
            if (sent == MichiSync.Result.LATER && name == "soon") works[name] = clock + MichiPace.AFTER_MS
        }
        clock = until
    }

    private fun readFor(minutes: Int, gap: () -> Long) {
        val end = clock + minutes * MINUTE
        while (true) {
            line()
            val next = clock + gap()
            if (next > end) return
            pass(next)
        }
    }

    private fun longestWait() = read.maxOf { (id, at) -> there.getValue(id) - at }

    @Test
    fun `while reading goes on, each line is there within half an hour`() {
        db.game("g", "One")
        for (seed in 1..20) {
            val random = Random(seed)
            val before = calls.size
            readFor(180) { random.nextLong(1_000, if (seed % 2 == 0) 30_000 else MichiPace.READING_MS) }
            val sends = calls.size
            assertTrue("$sends", calls.size - before in 6..8)
            pass(clock + 12 * 60 * MINUTE)
            // One more for the end, and not one without news in the hours after it.
            assertEquals(sends + 1, calls.size)
            assertEquals(read.keys, there.keys - "g")
            assertTrue("${longestWait() / 1000} s", longestWait() <= 30 * MINUTE)
        }
    }

    @Test
    fun `after the end, the rest goes in about ten minutes`() {
        db.game("g", "One")
        readFor(50) { 7_000 }
        val last = read.values.max()
        pass(clock + 60 * MINUTE)
        assertTrue(there.getValue(read.keys.last()) - last in 1..10 * MINUTE)
    }

    @Test
    fun `a short read goes once, after its end`() {
        db.game("g", "One")
        readFor(5) { 7_000 }
        pass(clock + 12 * 60 * MINUTE)
        // Android is asked every few minutes, so it can be a little less than ten after the last line.
        assertTrue(calls.single() - read.values.max() in 6 * MINUTE..10 * MINUTE)
    }

    @Test
    fun `without anything read, nothing is sent`() {
        db.game("g", "One")
        pass(clock + 24 * 60 * MINUTE)
        assertTrue(calls.isEmpty())
        // Read, but nothing that counts.
        repeat(400) {
            db.line("menu$it", "g", "はじめから", menu = true, at = clock)
            news()
            pass(clock + 10_000)
        }
        pass(clock + 60 * MINUTE)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `a line just read is left for the next time, when it is all there`() {
        db.game("g", "One")
        readFor(20) { 5_000 }
        pass(START + MichiPace.MEANWHILE_MS - 3_000)
        line("夏の")
        val id = read.keys.last()
        pass(clock + 3_000)
        assertEquals(1, calls.size)
        assertTrue(id !in there)
        db.run("UPDATE game_lines SET line_text = '夏の海はとても青くて広い', last_modified = last_modified + 1 WHERE id = '$id'")
        pass(clock + 60 * MINUTE)
        assertTrue(id in there)
        assertTrue("never half of it", 2 !in texts)
    }

    @Test
    fun `with no answer while reading, it asks again half an hour later`() {
        db.game("g", "One")
        online = false
        readFor(89) { 10_000 }
        assertEquals(3, calls.size)
        assertTrue(there.isEmpty())
        online = true
        readFor(30) { 10_000 }
        assertTrue(there.size > 500)
        pass(clock + 60 * MINUTE)
        assertEquals(read.keys, there.keys - "g")
    }

    private companion object {
        const val MINUTE = 60_000L

        /** 2026-12-18, 20:00 UTC. */
        const val START = 1_797_624_000_000L
    }
}
