// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.data.MichiCard
import io.github.beesan.lfg.data.MichiDao
import io.github.beesan.lfg.data.MichiGame
import io.github.beesan.lfg.data.MichiLine
import io.github.beesan.lfg.data.MichiSent
import io.github.beesan.lfg.michi.MichiAddress
import io.github.beesan.lfg.michi.MichiAnswer
import io.github.beesan.lfg.michi.MichiClient
import io.github.beesan.lfg.michi.MichiLink
import io.github.beesan.lfg.michi.MichiMemory
import io.github.beesan.lfg.michi.MichiStatus
import io.github.beesan.lfg.michi.MichiSync
import io.github.beesan.lfg.ui.michiStatus
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet

/** What goes to Michi, when, and what happens when it does not get there. */
class MichiSyncTest {
    private val db = Tables()
    private val memory = Memory(MichiLink("https://michi.example.com", "michi_key", on = true))
    private var apps = true
    private var clock = NOW

    /** Each body sent, and what Michi says to the next ones; it takes everything when nothing is lined up. */
    private val sent = mutableListOf<String>()
    private val answers = ArrayDeque<MichiAnswer>()
    private var checks = 0
    private var onSend: () -> Unit = {}
    private val sync = MichiSync(
        memory, db, own = OWN, appsCount = { apps },
        send = { _, body ->
            sent += body.decodeToString()
            onSend()
            answers.removeFirstOrNull() ?: MichiAnswer.Taken()
        },
        check = { checks++; answers.removeFirstOrNull() ?: MichiAnswer.Taken() },
        clock = { clock },
    )

    @After
    fun close() = db.close()

    private fun run(asked: Boolean = false, busy: () -> Boolean = { false }) = runBlocking { sync.run(asked, busy) }

    private fun rows(body: String): List<JsonObject> = Json.parseToJsonElement(body).jsonObject["rows"]!!.jsonArray.map { it.jsonObject }

    private fun JsonObject.of(name: String) = this[name]?.jsonPrimitive?.content

    /** The rows sent since last asked, as `table id`. */
    private fun names(): List<String> = sent.flatMap(::rows).map { "${it.of("table")} ${it.of("id")}" }.also { sent.clear() }

    @Test
    fun `the first send has everything, the next one nothing`() {
        db.game("g", "夏の海")
        db.line("a", "g", "「はい、行こう！」")
        db.card(1, "a", "added")
        assertEquals(MichiSync.Result.DONE, run())
        assertEquals(1, sent.size)
        assertEquals(
            "{\"rows\":[{\"table\":\"games\",\"id\":\"g\",\"title\":\"夏の海\"}," +
                "{\"table\":\"game_lines\",\"id\":\"a\",\"game_id\":\"g\",\"timestamp\":1.797622801E9,\"chars\":5,\"language\":\"ja\"}," +
                "{\"table\":\"cards\",\"id\":1,\"line_id\":\"a\",\"game_id\":\"g\",\"state\":\"added\",\"created_at\":1797622801500}]}",
            sent.single(),
        )
        assertEquals(MichiStatus(sentAt = NOW), memory.status)
        sent.clear()
        clock += 1000
        assertEquals(MichiSync.Result.DONE, run())
        assertTrue(sent.isEmpty())
        // Nothing went, so nothing is said of it.
        assertEquals(MichiStatus(sentAt = NOW), memory.status)
    }

    @Test
    fun `only what is new or changed goes after that`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        db.line("b", "g", "いい")
        run()
        names()
        db.line("c", "g", "うん")
        db.run("UPDATE game_lines SET line_text = 'いいえ、違う', last_modified = last_modified + 1 WHERE id = 'b'")
        run()
        assertEquals(5, rows(sent.first()).first { it.of("id") == "b" }.of("chars")!!.toInt())
        assertEquals(listOf("game_lines b", "game_lines c"), names())
        db.run("UPDATE games SET title = 'Two'")
        run()
        assertEquals(listOf("games g"), names())
    }

    @Test
    fun `no text, word or path is ever in it`() {
        db.game("g", "One")
        db.line("a", "g", "ひみつの言葉")
        db.card(1, "a", "added")
        run()
        for (secret in listOf("ひみつ", "言葉", "TERM", "READING", "PAYLOAD", "frame.webp", "michi_key", "PACKAGE")) assertFalse(secret, secret in sent.single())
    }

    @Test
    fun `menus, practice, other languages and the tutorial stay here`() {
        db.game("g", "One")
        db.game("own", "LFG", pkg = OWN)
        db.line("yes", "g", "はい")
        db.line("old", "g", "はい", language = "")
        db.line("menu", "g", "はい", menu = true)
        db.line("practice", "g", "はい", source = "practice")
        db.line("korean", "g", "네", language = "ko")
        db.line("tutorial", "own", "はい")
        db.card(1, "korean", "added")
        db.card(2, "practice", "added")
        db.card(3, "yes", "failed")
        db.card(4, "yes", "updated")
        db.card(5, "yes", "pending")
        run()
        assertEquals(listOf("games g", "game_lines yes", "game_lines old", "cards 5"), names())
    }

    @Test
    fun `other apps go only when they count as reading, and are taken out when they no longer do`() {
        db.game("chat", "Chat", app = true)
        db.line("a", "chat", "はい")
        apps = false
        run()
        assertTrue(sent.isEmpty())
        apps = true
        run()
        assertEquals(listOf("games chat", "game_lines a"), names())
        apps = false
        run()
        assertEquals("1", rows(sent.single()).single().of("interface_text"))
        sent.clear()
        run()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `a line found to be a menu's is taken out, and comes back`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        run()
        sent.clear()
        db.run("UPDATE game_lines SET interface_text = 1 WHERE id = 'a'")
        run()
        assertEquals("1", rows(sent.single()).single().of("interface_text"))
        assertEquals("0", rows(sent.single()).single().of("chars"))
        sent.clear()
        run()
        assertTrue(sent.isEmpty())
        // As "leave out menus" switched off does, which changes no time.
        db.run("UPDATE game_lines SET interface_text = 0")
        run()
        assertNull(rows(sent.single()).single().of("interface_text"))
    }

    @Test
    fun `a waiting card that is refused is taken out, and counts once it is taken`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        db.card(1, "a", "pending")
        run()
        sent.clear()
        db.run("UPDATE cards SET state = 'refused'")
        run()
        assertEquals("refused", rows(sent.single()).single().of("state"))
        sent.clear()
        run()
        assertTrue(sent.isEmpty())
        db.run("UPDATE cards SET state = 'added'")
        run()
        assertEquals("added", rows(sent.single()).single().of("state"))
    }

    @Test
    fun `a clock that was wrong loses nothing`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        run()
        names()
        // Read after the battery ran flat, in 1970; and with a clock a year ahead.
        db.line("past", "g", "はい", at = 60_000)
        db.line("future", "g", "はい", at = NOW + 1_000_000)
        run()
        assertEquals(listOf("game_lines past"), names())
        clock += 2_000_000
        run()
        assertEquals(listOf("game_lines future"), names())
    }

    @Test
    fun `a long history goes in parts Michi takes`() {
        db.game("g", "One")
        db.lines(4_500, "g")
        assertEquals(MichiSync.Result.DONE, run())
        assertEquals(3, sent.size)
        assertTrue(sent.all { it.toByteArray().size < MichiSync.MOST_BYTES + 100 })
        val names = names()
        assertEquals(4_501, names.size)
        assertEquals(names.size, names.toSet().size)
    }

    @Test
    fun `titles as long as they come stay under the limit`() {
        repeat(40) { i ->
            db.game("g$i", "長".repeat(30_000))
            db.line("l$i", "g$i", "はい")
        }
        run()
        assertTrue(sent.size > 1)
        assertTrue(sent.all { it.toByteArray().size < 1_000_000 })
        assertEquals(80, names().size)
    }

    @Test
    fun `without an answer it is kept, and tried again`() {
        db.game("g", "One")
        db.lines(2_500, "g")
        answers += listOf(MichiAnswer.Taken(), MichiAnswer.Trouble("No answer.", again = true))
        assertEquals(MichiSync.Result.LATER, run())
        assertEquals(MichiStatus(trouble = "No answer.", again = true), memory.status)
        names()
        assertEquals(MichiSync.Result.DONE, run())
        // Only the part that did not get there.
        assertEquals(501, names().size)
        assertEquals(MichiStatus(sentAt = NOW), memory.status)
    }

    @Test
    fun `a refusal waits for the person`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        answers += MichiClient.refusal(401)
        assertEquals(MichiSync.Result.STOPPED, run())
        assertFalse(memory.status.again)
        assertEquals(1, sent.size)
        assertEquals(MichiSync.Result.STOPPED, run())
        assertEquals(1, sent.size)
        assertEquals(MichiSync.Result.DONE, run(asked = true))
        assertEquals("", memory.status.trouble)
    }

    @Test
    fun `switched off, or without a key, nothing is sent at all`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        for (link in listOf(MichiLink("https://michi.example.com", "k", on = false), MichiLink("https://michi.example.com", "", on = true), MichiLink())) {
            memory.link = link
            assertEquals(MichiSync.Result.STOPPED, run())
            assertEquals(MichiSync.Result.STOPPED, run(asked = true))
        }
        assertTrue(sent.isEmpty())
        assertEquals(0, checks)
        assertEquals(MichiStatus(), memory.status)
    }

    @Test
    fun `switched off halfway, the rest stays`() {
        db.game("g", "One")
        db.lines(4_500, "g")
        onSend = { memory.link = MichiLink(memory.link.address, memory.link.key, on = false) }
        assertEquals(MichiSync.Result.STOPPED, run(asked = true))
        assertEquals(1, sent.size)
    }

    @Test
    fun `it waits while something is read, but not when asked`() {
        db.game("g", "One")
        db.lines(4_500, "g")
        assertEquals(MichiSync.Result.LATER, run { true })
        assertTrue(sent.isEmpty())
        // Reading that begins between two parts puts the rest off.
        assertEquals(MichiSync.Result.LATER, run { sent.isNotEmpty() })
        assertEquals(1, sent.size)
        assertEquals("", memory.status.trouble)
        assertEquals(MichiSync.Result.DONE, run(asked = true) { true })
        assertEquals(3, sent.size)
    }

    @Test
    fun `another Michi gets everything`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        run()
        names()
        memory.link = MichiLink("https://other.example.com", "k", on = true)
        run()
        assertEquals(listOf("games g", "game_lines a"), names())
        // As after a restore, or the key saved again.
        memory.sentTo = ""
        run()
        assertEquals(listOf("games g", "game_lines a"), names())
    }

    @Test
    fun `a key changed during a send notes nothing as sent`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        onSend = {
            memory.link = MichiLink("https://michi.example.com", "another", on = true)
            onSend = {}
        }
        assertEquals(MichiSync.Result.STOPPED, run())
        names()
        run()
        assertEquals(listOf("games g", "game_lines a"), names())
    }

    @Test
    fun `what Michi left out is said, and goes again`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        db.line("b", "g", "はい")
        val said = "game_lines b: “timestamp” is in the future. Check the device’s clock. It was left out."
        answers += MichiAnswer.Taken(listOf(said))
        assertEquals(MichiSync.Result.DONE, run())
        assertEquals(said, memory.status.leftOut)
        names()
        run()
        assertEquals(listOf("game_lines b"), names())
        assertEquals("", memory.status.leftOut)
    }

    @Test
    fun `asked with nothing new, it asks whether Michi is there`() {
        assertEquals(MichiSync.Result.DONE, run(asked = true))
        assertEquals(1, checks)
        assertEquals(NOW, memory.status.sentAt)
        answers += MichiAnswer.Trouble("No answer.", again = true)
        assertEquals(MichiSync.Result.LATER, run(asked = true))
        assertEquals("No answer.", memory.status.trouble)
    }

    @Test
    fun `an address is https, or this device`() {
        fun good(typed: String) = (MichiAddress.read(typed) as? MichiAddress.Good)?.url
        assertEquals("https://michi.example.com", good("https://michi.example.com"))
        assertEquals("https://michi.example.com", good("  Michi.Example.com/ "))
        assertEquals("https://michi.example.com", good("https://michi.example.com:443/api/v1/"))
        assertEquals("https://michi.example.com:8443/michi", good("https://michi.example.com:8443/michi/"))
        assertEquals("http://localhost:27800", good("http://localhost:27800"))
        assertEquals("http://127.0.0.1:27800", good("http://127.0.0.1:27800/"))
        val bad = listOf(
            "", "http://michi.example.com", "http://localhost.example.com", "http://192.168.1.2", "ftp://michi.example.com", "https://",
            "https://me:secret@michi.example.com", "http://localhost@michi.example.com", "https://michi.example.com?a=b", "https://michi.example.com#a", "two words",
        )
        for (typed in bad) assertNull(typed, good(typed))
    }

    @Test
    fun `a key that cannot be one is refused before it is used`() {
        assertNull(MichiAddress.keyProblem(" michi_abc-123 \n"))
        assertNotNull(MichiAddress.keyProblem("michi abc"))
        assertNotNull(MichiAddress.keyProblem("michi\nabc"))
        assertNotNull(MichiAddress.keyProblem("みち"))
    }

    /** A web server of one answer at a time: [reply] is the status and the body, after [wait]. */
    private class Server : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val address = "http://127.0.0.1:${socket.localPort}"
        val seen: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf<String>())

        @Volatile
        var reply = 200 to ""

        @Volatile
        var wait = 0L

        init {
            Thread {
                while (true) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    runCatching { client.use(::answer) }
                }
            }.apply { isDaemon = true }.start()
        }

        private fun answer(client: java.net.Socket) {
            val from = client.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            val head = generateSequence { from.readLine()?.takeIf { it.isNotEmpty() } }.toList()
            fun header(name: String) = head.firstOrNull { it.startsWith("$name:", ignoreCase = true) }?.substringAfter(':')?.trim()
            repeat(header("Content-Length")?.toInt() ?: 0) { from.read() }
            seen += head.first().removeSuffix(" HTTP/1.1") + " " + header("Authorization")
            Thread.sleep(wait)
            val (code, said) = reply
            val body = said.toByteArray()
            val to = client.getOutputStream()
            to.write("HTTP/1.1 $code Said\r\nContent-Length: ${body.size}\r\nLocation: $address/elsewhere\r\nConnection: close\r\n\r\n".toByteArray())
            to.write(body)
            to.flush()
        }

        override fun close() = socket.close()
    }

    @Test
    fun `what each answer means`() {
        val client = MichiClient(connectMs = 2_000, readMs = 500)
        val body = "{\"rows\":[]}".toByteArray()
        val server = Server()
        fun trouble() = client.send(server.address, "michi_key", body) as MichiAnswer.Trouble
        server.use {
            server.reply = 200 to "{\"added\": 1, \"updated\": 0, \"skipped\": 0, \"problems\": [\"a\"], \"note\": \"\", \"new\": {}}"
            assertEquals(MichiAnswer.Taken(listOf("a")), client.send(server.address, "michi_key", body))
            assertEquals("POST /api/v1/ingest/lfg Bearer michi_key", server.seen.last())
            // The same answer is not one to the other question.
            assertFalse((client.check(server.address, "michi_key") as MichiAnswer.Trouble).again)
            assertEquals("GET /api/v1/ingest/status Bearer michi_key", server.seen.last())
            server.reply = 200 to "{\"sources\": []}"
            assertEquals(MichiAnswer.Taken(), client.check(server.address, "michi_key"))
            server.reply = 200 to "<html>Welcome</html>"
            assertFalse(trouble().again)
            server.reply = 401 to "{\"error\": \"…\"}"
            assertTrue(trouble().let { !it.again && "key" in it.why })
            server.reply = 400 to "{\"error\": \"“rows” is 3, for michi_key.\"}"
            assertEquals(MichiAnswer.Trouble("Michi refused this: “rows” is 3, for ….", again = false), trouble())
            for (code in listOf(400, 403, 404, 405, 409, 413, 421, 429)) {
                server.reply = code to ""
                assertFalse("$code", trouble().again)
            }
            for (code in listOf(500, 502, 503)) {
                server.reply = code to "oops"
                assertTrue("$code", trouble().again)
            }
            // A redirect is not followed: the key goes nowhere else.
            for (code in listOf(301, 302, 303, 307, 308)) {
                server.seen.clear()
                server.reply = code to ""
                assertFalse("$code", trouble().again)
                assertEquals(listOf("POST /api/v1/ingest/lfg Bearer michi_key"), server.seen.toList())
            }
            server.wait = 900
            assertTrue(trouble().again)
        }
        assertTrue(trouble().again)
        assertTrue((client.check("https://michi.invalid", "michi_key") as MichiAnswer.Trouble).again)
    }

    @Test
    fun `the status says what is going on`() {
        val on = MichiLink("https://michi.example.com", "k", on = true)
        fun said(status: MichiStatus, link: MichiLink = on, sending: Boolean = false) = michiStatus(link, status, sending) { "today" }
        assertEquals("Off · nothing is sent" to false, said(MichiStatus(sentAt = 5, trouble = "x"), MichiLink()))
        assertEquals("Sending…" to false, said(MichiStatus(), sending = true))
        assertEquals("Nothing sent yet" to false, said(MichiStatus()))
        assertEquals("Last sent today" to false, said(MichiStatus(sentAt = 5)))
        assertEquals("No answer. LFG tries again by itself." to true, said(MichiStatus(5, "No answer.", again = true)))
        assertEquals("Wrong key. Then press Send now." to true, said(MichiStatus(5, "Wrong key.")))
    }

    @Test
    fun `the key is in no text made of the settings`() {
        assertFalse("secret" in "${MichiLink("https://michi.example.com", "secret", on = true)}")
    }

    internal class Memory(override var link: MichiLink) : MichiMemory {
        override var status = MichiStatus()
        override var sentTo = ""
    }

    /** The tables as Room makes them, asked with [MichiDao]'s own queries. */
    internal class Tables : MichiDao {
        private val db = DriverManager.getConnection("jdbc:sqlite::memory:")
        private var at = NOW - 10_000_000

        init {
            val newest = File("schemas/io.github.beesan.lfg.data.LfgDatabase").listFiles()!!.maxBy { it.nameWithoutExtension.toInt() }
            for (table in Json.parseToJsonElement(newest.readText()).jsonObject["database"]!!.jsonObject["entities"]!!.jsonArray.map { it.jsonObject }) {
                val name = table["tableName"]!!.jsonPrimitive.content
                run(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", name))
            }
        }

        fun close() = db.close()

        fun run(sql: String) = db.createStatement().use { it.execute(sql) }

        fun game(id: String, title: String, pkg: String = "PACKAGE.$id", app: Boolean = false) =
            with("INSERT INTO games (id, package, title, tap_strips, reading, app) VALUES (:id, :pkg, :title, 1, 0, :app)", "id" to id, "pkg" to pkg, "title" to title, "app" to app) { it.executeUpdate() }

        fun line(id: String, game: String, text: String, language: String = "ja", source: String = "ocr", menu: Boolean = false, at: Long = NOW_LINES + ++n * 1000L) =
            with(
                "INSERT INTO game_lines (id, game_id, game_name, line_text, timestamp, language, screenshot_path, note_ids, created_at, last_modified, source, engine, char_count, display_id, box, interface_text) " +
                    "VALUES (:id, :game, 'NAME', :text, :seconds, :language, 'frame.webp', '', :at, :at, :source, '', 99, 0, '', :menu)",
                "id" to id, "game" to game, "text" to text, "seconds" to at / 1000.0, "language" to language, "at" to at, "source" to source, "menu" to menu,
            ) { it.executeUpdate() }

        private var n = 0

        fun lines(count: Int, game: String) {
            db.autoCommit = false
            repeat(count) { line("l$it", game, "夏の海は、とても青いね。", at = at + it * 2_000L) }
            db.commit()
            db.autoCommit = true
        }

        fun card(id: Long, line: String, state: String) =
            with(
                "INSERT INTO cards (id, line_id, term, reading, state, created_at, payload) VALUES (:id, :line, 'TERM', 'READING', :state, :at, 'PAYLOAD')",
                "id" to id, "line" to line, "state" to state, "at" to NOW_LINES + 1500,
            ) { it.executeUpdate() }

        override suspend fun lines(after: Long, now: Double, own: String, apps: Boolean, limit: Int) =
            with(MichiDao.LINES, "after" to after, "now" to now, "own" to own, "apps" to apps, "limit" to limit) {
                it.executeQuery().map { MichiLine(getLong("place"), getString("id"), getString("gameId"), getString("text"), getDouble("timestamp"), getLong("modified"), getBoolean("counts")) }
            }

        override suspend fun cards(after: Long, now: Long, limit: Int) = with(MichiDao.CARDS, "after" to after, "now" to now, "limit" to limit) {
            it.executeQuery().map { MichiCard(getLong("place"), getString("lineId"), getString("state"), getLong("madeAt"), getString("gameId"), getBoolean("counts")) }
        }

        override suspend fun games(own: String, apps: Boolean) = with(MichiDao.GAMES, "own" to own, "apps" to apps) {
            it.executeQuery().map { MichiGame(getString("id"), getString("title")) }
        }

        override suspend fun put(sent: List<MichiSent>) = sent.forEach { row ->
            with("INSERT OR REPLACE INTO michi_sent (id, mark) VALUES (:id, :mark)", "id" to row.id, "mark" to row.mark) { it.executeUpdate() }
        }

        override suspend fun drop(ids: List<String>) = ids.forEach { id -> with("DELETE FROM michi_sent WHERE id = :id", "id" to id) { it.executeUpdate() } }

        override suspend fun forget() {
            run("DELETE FROM michi_sent")
        }

        private fun <T> ResultSet.map(read: ResultSet.() -> T): List<T> = buildList { while (next()) add(read()) }

        /** SQLite numbers named values by where each is first named. */
        private fun <T> with(sql: String, vararg values: Pair<String, Any?>, use: (PreparedStatement) -> T): T = db.prepareStatement(sql).use { statement ->
            val given = values.toMap()
            Regex(":(\\w+)").findAll(sql).map { it.groupValues[1] }.distinct().forEachIndexed { i, name -> statement.setObject(i + 1, given.getValue(name)) }
            use(statement)
        }
    }

    private companion object {
        const val OWN = "io.github.beesan.lfg"

        /** 2026-12-18, 20:00 UTC, and when the lines of a test begin. */
        const val NOW = 1_797_624_000_000L
        const val NOW_LINES = 1_797_622_800_000L
    }
}
