// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import android.content.SharedPreferences
import io.github.beesan.lfg.data.MichiCard
import io.github.beesan.lfg.data.MichiDao
import io.github.beesan.lfg.data.MichiGame
import io.github.beesan.lfg.data.MichiLine
import io.github.beesan.lfg.data.MichiSent
import io.github.beesan.lfg.michi.Michi
import io.github.beesan.lfg.michi.MichiAddress
import io.github.beesan.lfg.michi.MichiAnswer
import io.github.beesan.lfg.michi.MichiClient
import io.github.beesan.lfg.michi.MichiLink
import io.github.beesan.lfg.michi.MichiMemory
import io.github.beesan.lfg.michi.MichiStatus
import io.github.beesan.lfg.michi.MichiSync
import io.github.beesan.lfg.ui.michiStatus
import io.github.beesan.lfg.ui.michiTextDetail
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private val memory = Memory(MichiLink("https://michi.example.com", on = true))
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
        for (secret in listOf("ひみつ", "言葉", "TERM", "READING", "PAYLOAD", "frame.webp", "PACKAGE")) assertFalse(secret, secret in sent.single())
    }

    /** The text of each line sent since last asked, by its ID; null for a line without. */
    private fun texts(): Map<String?, String?> =
        sent.flatMap(::rows).filter { it.of("table") == "game_lines" }.associate { it.of("id") to it.of("line_text") }.also { sent.clear() }

    private fun text(on: Boolean) {
        memory.link = memory.link.copy(text = on)
    }

    @Test
    fun `the text is off until it is switched on`() {
        assertFalse(MichiLink("https://michi.example.com", on = true).text)
        db.game("g", "One")
        db.line("a", "g", "ひみつの言葉")
        run()
        assertFalse("line_text" in sent.single())
        assertEquals(mapOf<String?, String?>("a" to null), texts())
    }

    @Test
    fun `switched on, the text goes with the same count of characters`() {
        db.game("g", "One")
        db.line("a", "g", "「はい、\n\"行こう\"！」")
        db.line("menu", "g", "はじめから", menu = true)
        db.line("korean", "g", "네", language = "ko")
        db.line("practice", "g", "れんしゅう", source = "practice")
        db.card(1, "a", "added")
        text(on = true)
        run()
        val body = sent.single()
        assertEquals("5", rows(body).first { it.of("table") == "game_lines" }.of("chars"))
        // Nothing more than the text of lines that count.
        for (secret in listOf("はじめから", "네", "れんしゅう", "TERM", "READING", "PAYLOAD", "frame.webp", "PACKAGE")) assertFalse(secret, secret in body)
        assertEquals(mapOf<String?, String?>("a" to "「はい、\n\"行こう\"！」"), texts())
        run()
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `lines sent before go once more with their text, as the same lines`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        db.line("b", "g", "いいえ")
        db.card(1, "a", "added")
        run()
        val first = rows(sent.single()).filter { it.of("table") == "game_lines" }
        sent.clear()
        text(on = true)
        run()
        val again = rows(sent.single())
        // Neither the game nor the card, and each line as it was but for the text: Michi tells it by its ID.
        assertEquals(first, again.map { JsonObject(it - "line_text") })
        assertEquals(mapOf<String?, String?>("a" to "はい", "b" to "いいえ"), texts())
        run()
        assertTrue(sent.isEmpty())
        // One that changed goes again, as it did without its text.
        db.run("UPDATE game_lines SET line_text = 'うん', last_modified = last_modified + 1 WHERE id = 'b'")
        run()
        assertEquals(mapOf<String?, String?>("b" to "うん"), texts())
    }

    @Test
    fun `switched off again, no more text goes, and nothing twice`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        text(on = true)
        run()
        assertEquals(mapOf<String?, String?>("a" to "はい"), texts())
        text(on = false)
        run()
        assertTrue(sent.isEmpty())
        db.line("b", "g", "いいえ")
        run()
        assertEquals(mapOf<String?, String?>("b" to null), texts())
        db.run("UPDATE game_lines SET line_text = 'うん', last_modified = last_modified + 1 WHERE id = 'a'")
        run()
        assertEquals(mapOf<String?, String?>("a" to null), texts())
        // Everything again is without it too.
        memory.sentTo = ""
        run()
        assertEquals(mapOf<String?, String?>("a" to null, "b" to null), texts())
        // And on once more, those that went without.
        db.line("c", "g", "ええ")
        text(on = true)
        run()
        assertEquals(mapOf<String?, String?>("a" to "うん", "b" to "いいえ", "c" to "ええ"), texts())
    }

    @Test
    fun `text switched off halfway stops it, and the rest goes without`() {
        db.game("g", "One")
        db.lines(4_500, "g")
        text(on = true)
        onSend = { text(on = false) }
        assertEquals(MichiSync.Result.STOPPED, run(asked = true))
        assertEquals(1, sent.size)
        val with = texts()
        assertTrue(with.values.none { it == null })
        assertEquals(MichiSync.Result.DONE, run())
        val without = texts()
        assertTrue(without.values.all { it == null })
        assertEquals(4_500, with.size + without.size)
    }

    @Test
    fun `a text Michi did not get goes again`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        run()
        text(on = true)
        answers += MichiAnswer.Trouble("No answer.", again = true)
        assertEquals(MichiSync.Result.LATER, run())
        sent.clear()
        run()
        assertEquals(mapOf<String?, String?>("a" to "はい"), texts())
    }

    @Test
    fun `a line that no longer counts is taken out without its text`() {
        db.game("g", "One")
        db.line("a", "g", "はじめから")
        text(on = true)
        run()
        sent.clear()
        db.run("UPDATE game_lines SET interface_text = 1 WHERE id = 'a'")
        run()
        assertEquals("1", rows(sent.single()).single().of("interface_text"))
        assertEquals(mapOf<String?, String?>("a" to null), texts())
    }

    @Test
    fun `the text needs sending itself to be on`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        for (link in listOf(MichiLink("https://michi.example.com", on = false, text = true), MichiLink("", on = true, text = true))) {
            memory.link = link
            assertEquals(MichiSync.Result.STOPPED, run(asked = true))
        }
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `next to the switch is where the text goes`() {
        val link = MichiLink("https://michi.example.com")
        for (it in listOf(link, link.copy(on = true, text = true))) assertTrue("What you read on screen then goes to https://michi.example.com" in michiTextDetail(it))
        assertEquals("Save an address first", michiTextDetail(MichiLink()))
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
    fun `switched off, or without an address, nothing is sent at all`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        for (link in listOf(MichiLink("https://michi.example.com", on = false), MichiLink("", on = true), MichiLink())) {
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
        onSend = { memory.link = memory.link.copy(on = false) }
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
        memory.link = MichiLink("https://other.example.com", on = true)
        run()
        assertEquals(listOf("games g", "game_lines a"), names())
        // As after a restore, or "Send everything again".
        memory.sentTo = ""
        run()
        assertEquals(listOf("games g", "game_lines a"), names())
    }

    @Test
    fun `an address changed during a send notes nothing as sent`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        onSend = {
            memory.link = MichiLink("https://another.example.com", on = true)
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

    /** Settings of Android's, in memory. */
    private class Kept(vararg first: Pair<String, Any>) : SharedPreferences {
        val values = first.toMap(HashMap<String, Any?>())
        private val editor = object : SharedPreferences.Editor {
            private fun with(name: String?, value: Any?) = apply { values[name!!] = value }
            override fun putString(name: String?, value: String?) = with(name, value)
            override fun putStringSet(name: String?, value: MutableSet<String>?) = with(name, value)
            override fun putInt(name: String?, value: Int) = with(name, value)
            override fun putLong(name: String?, value: Long) = with(name, value)
            override fun putFloat(name: String?, value: Float) = with(name, value)
            override fun putBoolean(name: String?, value: Boolean) = with(name, value)
            override fun remove(name: String?) = apply { values.remove(name) }
            override fun clear() = apply { values.clear() }
            override fun commit() = true
            override fun apply() = Unit
        }

        override fun getAll() = values
        override fun getString(name: String?, other: String?) = values[name] as String? ?: other
        override fun getStringSet(name: String?, other: MutableSet<String>?) = other
        override fun getInt(name: String?, other: Int) = values[name] as Int? ?: other
        override fun getLong(name: String?, other: Long) = values[name] as Long? ?: other
        override fun getFloat(name: String?, other: Float) = values[name] as Float? ?: other
        override fun getBoolean(name: String?, other: Boolean) = values[name] as Boolean? ?: other
        override fun contains(name: String?) = name in values
        override fun edit() = editor
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }

    @Test
    fun `settings v0_1_28 saved still load, without their key`() {
        val address = "https://michi.example.com"
        val secrets = Kept("openRouterKey" to "or", "michiAddress" to address, "michiKey" to "michi_key", "michiOn" to true, "michiSentTo" to address)
        val store = Kept("sentAt" to 5L, "trouble" to "Michi doesn't accept this key. Make a new one in Michi and enter it here.", "again" to false, "leftOut" to "")
        assertEquals(MichiLink(address, on = true), Michi.linkIn(secrets, store))
        // The key is gone, and what was said of it. What was sent stays known, so nothing goes twice.
        assertEquals(mapOf<String, Any?>("openRouterKey" to "or", "michiAddress" to address, "michiOn" to true, "michiSentTo" to address), secrets.values)
        assertEquals(mapOf<String, Any?>("sentAt" to 5L, "leftOut" to ""), store.values)
        // The text is its own switch: nothing that was on before turns it on.
        assertFalse(Michi.linkIn(secrets, store).text)
        // Later starts leave what went wrong since alone.
        store.values["trouble"] = "No answer."
        assertEquals(MichiLink(address, on = true), Michi.linkIn(secrets, store))
        assertEquals("No answer.", store.values["trouble"])
        // Off stays off, with the key taken out by hand too; and nothing saved is nothing.
        assertEquals(MichiLink(address), Michi.linkIn(Kept("michiAddress" to address, "michiKey" to "michi_key", "michiOn" to false), Kept()))
        assertEquals(MichiLink(address), Michi.linkIn(Kept("michiAddress" to address, "michiKey" to "", "michiOn" to false), Kept()))
        assertEquals(MichiLink(), Michi.linkIn(Kept(), Kept()))
        assertEquals(MichiLink(address, on = true, text = true), Michi.linkIn(Kept("michiAddress" to address, "michiOn" to true, "michiText" to true), Kept()))
    }

    @Test
    fun `an address is all it takes`() {
        assertTrue(MichiLink("https://michi.example.com").ready)
        assertFalse(MichiLink("https://michi.example.com").on)
        assertFalse(MichiLink().ready)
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
            seen += head.first().removeSuffix(" HTTP/1.1")
            // Whatever it holds: LFG has no key to send.
            head.filter { it.startsWith("Authorization", ignoreCase = true) || it.startsWith("Cookie", ignoreCase = true) }.forEach { seen += it }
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
        fun trouble() = client.send(server.address, body) as MichiAnswer.Trouble
        server.use {
            server.reply = 200 to "{\"added\": 1, \"updated\": 0, \"skipped\": 0, \"problems\": [\"a\"], \"note\": \"\", \"new\": {}}"
            assertEquals(MichiAnswer.Taken(listOf("a")), client.send(server.address, body))
            assertEquals(listOf("POST /api/v1/ingest/lfg"), server.seen.toList())
            // The same answer is not one to the other question.
            assertFalse((client.check(server.address) as MichiAnswer.Trouble).again)
            assertEquals(listOf("POST /api/v1/ingest/lfg", "GET /api/v1/ingest/status"), server.seen.toList())
            for ((lfg, there) in listOf(
                "" to MichiAnswer.There(),
                "{\"source\": \"lfg\", \"status\": \"never\", \"detail\": null, \"last_run\": null}" to MichiAnswer.There(),
                "{\"source\": \"telly\", \"status\": \"error\", \"detail\": \"Not ours.\"}, {\"source\": \"lfg\", \"status\": \"ok\", \"detail\": \"3 entries on 1 day.\"}" to MichiAnswer.There("3 entries on 1 day."),
                "{\"source\": \"lfg\", \"status\": \"error\", \"detail\": \"No rows.\"}" to MichiAnswer.There("No rows.", wrong = true),
            )) {
                server.reply = 200 to "{\"sources\": [$lfg]}"
                assertEquals(there, client.check(server.address))
            }
            server.reply = 200 to "<html>Welcome</html>"
            assertFalse(trouble().again)
            server.reply = 401 to "{\"error\": \"This call needs a device token.\"}"
            assertEquals(MichiAnswer.Trouble("This Michi is an older one that still asks for a key. Update Michi.", again = false), trouble())
            assertEquals(trouble(), client.check(server.address))
            server.reply = 400 to "{\"error\": \"“rows” is 3.\"}"
            assertEquals(MichiAnswer.Trouble("Michi refused this: “rows” is 3.", again = false), trouble())
            for (code in listOf(400, 403, 404, 405, 409, 413, 421, 429)) {
                server.reply = code to ""
                assertFalse("$code", trouble().again)
            }
            for (code in listOf(500, 502, 503)) {
                server.reply = code to "oops"
                assertTrue("$code", trouble().again)
            }
            // A redirect is not followed: what is sent goes nowhere else.
            for (code in listOf(301, 302, 303, 307, 308)) {
                server.seen.clear()
                server.reply = code to ""
                assertFalse("$code", trouble().again)
                assertEquals(listOf("POST /api/v1/ingest/lfg"), server.seen.toList())
            }
            server.wait = 900
            assertTrue(trouble().again)
        }
        assertTrue(trouble().again)
        assertTrue((client.check("https://michi.invalid") as MichiAnswer.Trouble).again)
    }

    @Test
    fun `the status says what is going on`() {
        val on = MichiLink("https://michi.example.com", on = true)
        fun said(status: MichiStatus, link: MichiLink = on, sending: Boolean = false) = michiStatus(link, status, sending) { "today" }
        assertEquals("Off · nothing is sent" to false, said(MichiStatus(sentAt = 5, trouble = "x"), MichiLink()))
        assertEquals("Sending…" to false, said(MichiStatus(), sending = true))
        assertEquals("Nothing sent yet" to false, said(MichiStatus()))
        assertEquals("Last sent today" to false, said(MichiStatus(sentAt = 5)))
        assertEquals("No answer. It is tried again by itself." to true, said(MichiStatus(5, "No answer.", again = true)))
        assertEquals("Update Michi. Then press Send now." to true, said(MichiStatus(5, "Update Michi.")))
    }

    @Test
    fun `the test says what Michi has`() {
        assertEquals(Michi.Test(true, "Michi is there. It has nothing from this app yet."), Michi.Test.of(MichiAnswer.There()))
        assertEquals(Michi.Test(true, "Michi is there. From this app so far: 3 entries on 1 day."), Michi.Test.of(MichiAnswer.There("3 entries on 1 day.")))
        assertEquals(Michi.Test(false, "Michi is there, but something went wrong with what this app sent last. No rows."), Michi.Test.of(MichiAnswer.There("No rows.", wrong = true)))
        assertEquals(Michi.Test(false, "No answer."), Michi.Test.of(MichiAnswer.Trouble("No answer.", again = true)))
    }

    @Test
    fun `sending, retrying and sending again work without a key`() {
        db.game("g", "One")
        db.line("a", "g", "はい")
        val taken = 200 to "{\"added\": 1, \"updated\": 0, \"skipped\": 0, \"problems\": [], \"note\": \"\"}"
        val client = MichiClient(connectMs = 2_000, readMs = 2_000)
        Server().use { server ->
            memory.link = MichiLink(server.address, on = true)
            val sync = MichiSync(memory, db, OWN, { true }, send = { link, body -> client.send(link.address, body) }, check = { client.check(it.address) }, clock = { NOW })
            fun run(asked: Boolean = false) = runBlocking { sync.run(asked) }
            server.reply = 503 to ""
            assertEquals(MichiSync.Result.LATER, run())
            server.reply = taken
            assertEquals(MichiSync.Result.DONE, run())
            assertEquals(MichiStatus(sentAt = NOW), memory.status)
            assertEquals(MichiSync.Result.DONE, run())
            assertEquals(2, server.seen.size)
            memory.sentTo = ""
            assertEquals(MichiSync.Result.DONE, run(asked = true))
            // Only these: Server would list a header with a key too.
            assertEquals(List(3) { "POST /api/v1/ingest/lfg" }, server.seen.toList())
            // An older Michi: it stops, says so, and goes on once that is updated.
            db.line("b", "g", "はい")
            server.reply = 401 to ""
            assertEquals(MichiSync.Result.STOPPED, run())
            assertTrue("older" in memory.status.trouble)
            server.reply = taken
            assertEquals(MichiSync.Result.DONE, run(asked = true))
            assertEquals("", memory.status.trouble)
        }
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

        override suspend fun lines(after: Long, now: Double, own: String, apps: Boolean, text: Boolean, limit: Int) =
            with(MichiDao.LINES, "after" to after, "now" to now, "own" to own, "apps" to apps, "text" to text, "limit" to limit) {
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
