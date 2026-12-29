// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import android.graphics.Bitmap
import io.github.beesan.lfg.capture.ChangeProbe
import io.github.beesan.lfg.capture.Picture
import io.github.beesan.lfg.capture.ReadingPipeline
import io.github.beesan.lfg.capture.TextReader
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.LineSorter
import io.github.beesan.lfg.core.ReadingStats
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.data.LfgDatabase
import io.github.beesan.lfg.data.LineDao
import io.github.beesan.lfg.data.LineStore
import io.github.beesan.lfg.games.GameTitle
import io.github.beesan.lfg.michi.MichiAddress
import io.github.beesan.lfg.michi.MichiAnswer
import io.github.beesan.lfg.michi.MichiClient
import io.github.beesan.lfg.michi.MichiLink
import io.github.beesan.lfg.michi.MichiStatus
import io.github.beesan.lfg.michi.MichiSync
import io.github.beesan.lfg.michi.MichiWords
import io.github.beesan.lfg.ocr.Frame
import io.github.beesan.lfg.ui.michiStatus
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

/** What goes to Michi, by the rules of shared/MICHI.md, which a second app keeps too. */
class SharedMichiTest {
    @Test
    fun characters() = each<JsonObject>("michi_characters.json") { case ->
        case.getValue("characters").jsonPrimitive.int to ReadingStats.characters(case.text("text"))
    }

    @Test
    fun lookAlikes() {
        var at = 0
        each<JsonPrimitive>("michi_look_alikes.json") { case -> case.text to LineSorter.LOOK_ALIKE.getOrNull(at++) }
        assertEquals(at, LineSorter.LOOK_ALIKE.size)
    }

    @Test
    fun titles() = each<JsonObject>("michi_titles.json") { case -> case.text("title") to GameTitle.clean(case.text("name")) }

    @Test
    fun addresses() = each<JsonObject>("michi_address.json") { case ->
        val read = MichiAddress.read(case.text("typed"))
        (case["address"]?.let { MichiAddress.Good(it.text) } ?: MichiAddress.Bad(case.text("why"))) to read
    }

    @Test
    fun answers() = each<JsonObject>("michi_answers.json") { case ->
        MichiAnswer.Trouble(case.text("why"), case.yes("again")) to when (val status = case.text("status").toInt()) {
            0 -> MichiClient.NO_ANSWER
            200 -> MichiClient.NOT_MICHI
            else -> MichiClient.refusal(status, case.text("error"))
        }
    }

    @Test
    fun status() = each<JsonObject>("michi_status.json") { case ->
        val at = case.text("at")
        val status = MichiStatus(if (at.isEmpty()) 0 else 1, case.text("trouble"), case.yes("again"), case.text("left out"))
        (case.text("says") to case.yes("wrong")) to michiStatus(MichiLink("https://michi.example.com", on = case.yes("on")), status, case.yes("sending")) { at }
    }

    @Test
    fun words() {
        val ours = mapOf(
            "address" to MichiWords.ADDRESS, "address detail" to MichiWords.ADDRESS_DETAIL, "no address" to MichiWords.NO_ADDRESS, "test" to MichiWords.TEST,
            "send" to MichiWords.SEND, "send detail" to MichiWords.SEND_DETAIL, "text" to MichiWords.TEXT, "now" to MichiWords.NOW, "what" to MichiWords.WHAT,
            "lines" to MichiWords.LINES, "lines with text" to MichiWords.LINES_WITH_TEXT, "cards" to MichiWords.CARDS,
        )
        each<JsonObject>("michi_words.json") { case -> case.text("words") to ours[case.text("for")] }
    }

    /** What is in Michi of the rows [db] has for it: the last of each. */
    private fun sent(db: MichiSyncTest.Tables, text: Boolean = false, body: () -> Unit): List<JsonObject> {
        val rows = LinkedHashMap<String, JsonObject>()
        val sync = MichiSync(
            MichiSyncTest.Memory(MichiLink("https://michi.example.com", on = true, text = text)), db, own = "own", appsCount = { true },
            send = { _, sent ->
                for (row in Json.parseToJsonElement(sent.decodeToString()).jsonObject.getValue("rows").jsonArray) rows["${row.jsonObject["table"]} ${row.jsonObject["id"]}"] = row.jsonObject
                MichiAnswer.Taken()
            },
            check = { MichiAnswer.Taken() }, clock = { START + 100_000_000L },
        )
        body()
        assertEquals(MichiSync.Result.DONE, runBlocking { sync.run(asked = false) })
        return rows.values.toList()
    }

    @Test
    fun lines() = each<JsonObject>("michi_lines.json") { case ->
        val said = case.getValue("screen").jsonArray.map { it.jsonArray[0].jsonPrimitive.long to it.jsonArray[1].text }
        val kept = Reader().read(said)
        val db = MichiSyncTest.Tables()
        val rows = sent(db) {
            db.game("g", "One")
            for (line in kept) db.line(line.id, "g", line.lineText, at = Math.round(line.timestamp * 1000), menu = line.interfaceText)
        }.filter { it.text("table") == "game_lines" }.sortedBy { it.getValue("timestamp").jsonPrimitive.double }
        db.close()
        val stamps = rows.map { ReadingStats.Stamp(it.getValue("timestamp").jsonPrimitive.double, it.getValue("chars").jsonPrimitive.int, "g") }
        val seconds = ReadingStats.credit(stamps).sumOf { it.us ?: 0L } / 1e6
        Triple(case.getValue("characters").jsonArray.map { it.jsonPrimitive.int }, case.getValue("between").jsonArray.map { it.jsonPrimitive.long }, case.getValue("seconds").jsonPrimitive.double) to
            Triple(stamps.map { it.chars }, stamps.zipWithNext { a, b -> (b.us - a.us) / 1000 }, seconds)
    }

    @Test
    fun cards() = each<JsonObject>("michi_cards.json") { case ->
        val states = case.getValue("card").texts
        val db = MichiSyncTest.Tables()
        db.game("g", "One")
        db.line("a", "g", "はい。")
        var made = 0
        for ((i, state) in states.withIndex()) {
            // CardMaker makes no card of a word Anki has; WaitingCards takes the note that is there for the one that waited.
            val kept = when (state) {
                "waiting" -> "pending"
                "already there" -> if (i == 0) null else "added"
                "removed" -> "failed"
                else -> state
            } ?: continue
            if (i == 0) db.card(1, "a", kept) else db.run("UPDATE cards SET state = '$kept'")
            made = sent(db) {}.count { it.text("table") == "cards" && it.text("state") !in listOf("failed", "refused") && it.text("game_id") == "g" }
        }
        db.close()
        case.getValue("counts").jsonPrimitive.int to made
    }

    /** Reads a screen as the app does, from the look at it to the lines kept. */
    private class Reader {
        private val lines = ArrayList<GameLine>()
        private var screen = ""

        private val dao = Proxy.newProxyInstance(LineDao::class.java.classLoader, arrayOf(LineDao::class.java)) { _, method, given ->
            when (method.name) {
                "lastLines" -> emptyList<GameLine>()
                "insert" -> lines.add(given[0] as GameLine).let { }
                "byId" -> lines.firstOrNull { it.id == given[0] }
                "lineOf" -> lines.lastOrNull { it.lineText == given[1] }
                "savedTimes" -> lines.filter { it.lineText == given[1] }.map { it.createdAt }
                "interfaceTexts" -> emptyList<String>()
                "grow" -> lines.replaceAll { if (it.id == given[0]) it.copy(lineText = given[1] as String) else it }
                "setCrop" -> Unit
                else -> error("${method.name} is not for this test")
            }
        } as LineDao

        private class Lines(val dao: LineDao) : LfgDatabase() {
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

        private inline fun <reified T> made(): T {
            val unsafe = Class.forName("sun.misc.Unsafe")
            val it = unsafe.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null)
            return unsafe.getMethod("allocateInstance", Class::class.java).invoke(it, T::class.java) as T
        }

        private val bitmap = made<Bitmap>()

        private val pipeline = ReadingPipeline(
            LineStore(made<Lines>().also { room -> Lines::class.java.getDeclaredField("dao").apply { isAccessible = true }.set(room, dao) }), File("unused"),
            reader = {
                object : TextReader {
                    override val name = "test"
                    override suspend fun read(frame: Frame, textHeight: Int) = listOf(TextLine(screen, Box(0, 0, 40, 10), emptyList()))
                }
            },
            probe = { object : ChangeProbe { override suspend fun signature(frame: Frame) = screen } },
        )

        /** [said] is what the screen shows, and from when. It is looked at as each text comes, and every tenth of a second for a while. */
        fun read(said: List<Pair<Long, String>>): List<GameLine> = runBlocking {
            for ((i, shown) in said.withIndex()) {
                val (at, text) = shown
                val until = minOf(at + 1_000, said.getOrNull(i + 1)?.first ?: Long.MAX_VALUE)
                screen = text
                for (now in at until until step 100) {
                    val picture = object : Picture {
                        override val width = 40
                        override val height = 10
                        override fun pixelsInto(out: IntArray) = true
                        override fun bitmap() = bitmap
                    }
                    pipeline.onFrame(now + 1, picture, Game(id = "g", packageName = "game", title = "One"), 0, START + now)
                }
            }
            lines
        }
    }

    private companion object {
        /** 2026-12-18, 20:00 UTC. */
        const val START = 1_797_624_000_000L
    }
}
