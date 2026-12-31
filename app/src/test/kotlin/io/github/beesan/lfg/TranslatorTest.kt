// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.ask.OpenRouter
import io.github.beesan.lfg.ask.Translator
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.data.LineDao
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.sql.DriverManager
import java.sql.PreparedStatement

/** A line that comes back takes the translation it had: when it does, and when the model is asked all the same. */
class TranslatorTest {
    private val table = Lines()
    private var prefs = Prefs(openRouterKey = "key", translateInto = "English", translateContext = 0)

    /** What the model was asked for, one a question. Its answers are numbered, so a fresh one is told from an old one. */
    private var asked = 0

    /** The lines whose cards were told of a translation, with the one they had. */
    private val told = mutableListOf<Pair<String, String?>>()

    private val translator = Translator(
        table, prefs = { prefs },
        ask = { _, _, _, _, _, _ -> "answer ${++asked}" },
        onTranslated = { id, before -> told += id to before },
    )

    @After
    fun close() = table.close()

    @Test
    fun aLineThatComesBackTakesItsTranslationWithoutAsking() = runBlocking {
        assertEquals("answer 1", translator.translate(table.read("a", "はい")))
        assertEquals("answer 1", translator.translate(table.read("b", "はい")))
        assertEquals(1, asked)
        // It is the line's own from then on, and its cards hear of it as of any other.
        assertEquals("answer 1", table.translation("b"))
        assertEquals(listOf<Pair<String, String?>>("a" to null, "b" to null), told)
        // And so does a card made of the line before it was translated.
        assertEquals("answer 1", translator.forCard(table.read("c", "はい")))
        assertEquals(1, asked)
    }

    @Test
    fun anotherTextIsAskedAbout() = runBlocking {
        translator.translate(table.read("a", "はい"))
        assertEquals("answer 2", translator.translate(table.read("b", "はい。")))
    }

    @Test
    fun aLineReadBeforeWithNoTranslationIsNoHelp() = runBlocking {
        table.read("a", "はい")
        assertEquals("answer 1", translator.translate(table.read("b", "はい")))
        assertNull(table.translation("a"))
    }

    @Test
    fun anotherGamesTranslationIsNotTaken() = runBlocking {
        translator.translate(table.read("a", "はい", game = "one"))
        assertEquals("answer 2", translator.translate(table.read("b", "はい", game = "two")))
    }

    @Test
    fun aTranslationIntoAnotherLanguageIsNotTaken() = runBlocking {
        translator.translate(table.read("a", "はい"))
        prefs = prefs.copy(translateInto = "French")
        assertEquals("answer 2", translator.translate(table.read("b", "はい")))
        // Each language has its own, however its name was typed.
        prefs = prefs.copy(translateInto = "english ")
        assertEquals("answer 1", translator.translate(table.read("c", "はい")))
        prefs = prefs.copy(translateInto = "French")
        assertEquals("answer 2", translator.translate(table.read("d", "はい")))
        assertEquals(2, asked)
    }

    @Test
    fun theSameTextReadAsAnotherLanguageIsAskedAbout() = runBlocking {
        translator.translate(table.read("a", "手紙", language = "ja"))
        assertEquals("answer 2", translator.translate(table.read("b", "手紙", language = "zh")))
    }

    @Test
    fun aTranslationInALanguageNobodyNotedIsNotTaken() = runBlocking {
        table.read("a", "はい", translation = "Oui")
        assertEquals("answer 1", translator.translate(table.read("b", "はい")))
    }

    @Test
    fun translateAgainAsksAfreshAndTheNextLineTakesTheNewOne() = runBlocking {
        translator.translate(table.read("a", "はい"))
        translator.translate(table.read("b", "はい"))
        // A line that has a translation is only ever asked about again.
        assertEquals("answer 2", translator.translate(table.line("b")))
        assertEquals("b" to "answer 1", told.last())
        // So is one whose page was opened before it had one.
        assertEquals("answer 3", translator.translate(table.line("b").copy(translation = null), again = true))
        assertEquals("answer 3", translator.translate(table.read("c", "はい")))
        assertEquals("answer 1", table.translation("a"))
        assertEquals(3, asked)
    }

    @Test
    fun aTranslationMadeOnTheDeviceIsTakenOnlyWithoutAKey() = runBlocking {
        val google = "Yes ${Translator.OFFLINE_MARK}"
        table.read("a", "はい", translation = google, into = "English")
        prefs = prefs.copy(openRouterKey = "")
        assertEquals(google, translator.translate(table.read("b", "はい")))
        // Nothing to take, and nothing here to translate with.
        assertThrows(OpenRouter.Failure::class.java) { runBlocking { translator.translate(table.read("c", "いいえ")) } }
        prefs = prefs.copy(openRouterKey = "key")
        assertEquals("answer 1", translator.translate(table.read("d", "はい")))
        assertEquals("answer 1", translator.translate(table.read("e", "はい")))
    }

    /** The lines' table as Room makes it, asked with [LineDao]'s own queries; what the translator has no use for is not there. */
    private class Lines : LineDao by unused {
        private val db = DriverManager.getConnection("jdbc:sqlite::memory:")
        private var now = 0L

        init {
            val table = Json.parseToJsonElement(newest.readText()).jsonObject["database"]!!.jsonObject["entities"]!!.jsonArray
                .map { it.jsonObject }.single { it["tableName"]!!.jsonPrimitive.content == "game_lines" }
            db.createStatement().use { it.execute(table["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", "game_lines")) }
        }

        fun close() = db.close()

        /** A line just read: its row, and the line. */
        fun read(id: String, text: String, game: String = "one", language: String = "ja", translation: String? = null, into: String? = null): GameLine {
            now += 1000
            run(
                "INSERT INTO game_lines (id, game_id, game_name, line_text, timestamp, language, note_ids, created_at, last_modified, source, engine, char_count, display_id, box, translation, translated_into) " +
                    "VALUES (:id, :game, :game, :text, :now, :language, '', :now, :now, 'ocr', '', 1, 0, '', :translation, :into)",
                "id" to id, "game" to game, "text" to text, "now" to now, "language" to language, "translation" to translation, "into" to into,
            ) { it.executeUpdate() }
            return line(id)
        }

        fun line(id: String): GameLine = run("SELECT * FROM game_lines WHERE id = :id", "id" to id) {
            val row = it.executeQuery().apply { next() }
            GameLine(
                id = id, gameId = row.getString("game_id"), gameName = row.getString("game_name"), lineText = row.getString("line_text"),
                timestamp = row.getDouble("timestamp"), language = row.getString("language"), createdAt = row.getLong("created_at"),
                lastModified = row.getLong("last_modified"), source = row.getString("source"), charCount = row.getInt("char_count"),
                translation = row.getString("translation"), translatedInto = row.getString("translated_into"),
            )
        }

        fun translation(id: String): String? = line(id).translation

        override suspend fun setTranslation(id: String, asked: String, text: String, into: String) {
            run(LineDao.SET_TRANSLATION, "id" to id, "asked" to asked, "text" to text, "into" to into) { it.executeUpdate() }
        }

        override suspend fun translationOf(gameId: String, text: String, language: String, into: String, without: String?): String? =
            run(LineDao.TRANSLATION_OF, "gameId" to gameId, "text" to text, "language" to language, "into" to into, "without" to without) {
                val row = it.executeQuery()
                if (row.next()) row.getString(1) else null
            }

        /** SQLite numbers named values by where each is first named. */
        private fun <T> run(sql: String, vararg values: Pair<String, Any?>, use: (PreparedStatement) -> T): T = db.prepareStatement(sql).use { statement ->
            val given = values.toMap()
            Regex(":(\\w+)").findAll(sql).map { it.groupValues[1] }.distinct().forEachIndexed { i, name -> statement.setObject(i + 1, given.getValue(name)) }
            use(statement)
        }
    }

    private companion object {
        /** The database as it is now, as Room wrote it down. */
        val newest: File = File("schemas/io.github.beesan.lfg.data.LfgDatabase").listFiles()!!.maxBy { it.nameWithoutExtension.toInt() }

        val unused = Proxy.newProxyInstance(LineDao::class.java.classLoader, arrayOf(LineDao::class.java)) { _, method, _ -> error("${method.name} is not for this test") } as LineDao
    }
}
