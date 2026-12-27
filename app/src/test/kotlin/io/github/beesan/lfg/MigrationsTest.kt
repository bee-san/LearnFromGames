// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.db.SupportSQLiteDatabase
import io.github.beesan.lfg.data.KnownGamesWelcomed
import io.github.beesan.lfg.data.LfgDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.DriverManager

/**
 * An update may skip any number of releases, so the database of every version there has been goes to
 * today's in one go, with the migrations Room wrote, and keeps what is in it.
 */
class MigrationsTest {
    private val schemas = File("schemas/${LfgDatabase::class.java.name}")
    private val today = schemas.list()!!.maxOf { it.removeSuffix(".json").toInt() }

    /** Taken out of LFG on purpose, with what was in them. */
    private val dropped = setOf("notes", "diary_days")

    private fun entities(version: Int): List<JsonObject> =
        Json.parseToJsonElement(File(schemas, "$version.json").readText()).jsonObject["database"]!!.jsonObject["entities"]!!.jsonArray.map { it.jsonObject }

    private fun JsonObject.text(key: String) = this[key]!!.jsonPrimitive.content

    private fun Connection.run(sql: String) = createStatement().use { it.execute(sql) }

    private fun Connection.create(version: Int) = entities(version).forEach { entity ->
        val name = entity.text("tableName")
        val indices = entity["indices"]?.jsonArray.orEmpty().map { it.jsonObject }
        (listOf(entity) + indices).forEach { run(it.text("createSql").replace("\${TABLE_NAME}", name)) }
    }

    private fun Connection.rows(sql: String): List<List<Any?>> = createStatement().use { statement ->
        val rows = statement.executeQuery(sql)
        buildList { while (rows.next()) add((1..rows.metaData.columnCount).map(rows::getObject)) }
    }

    /** Each table with its columns: name, type, whether it may be null, and its place in the key. */
    private fun Connection.columns(): Map<String, Set<List<Any?>>> =
        rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'").map { it[0] as String }
            .associateWith { table -> rows("SELECT name, type, \"notnull\", pk FROM pragma_table_info('$table')").toSet() }

    private fun Connection.indices() = rows("SELECT name, sql FROM sqlite_master WHERE type = 'index' AND sql IS NOT NULL").map { it[0] }.toSet()

    /** The connection Room's migrations are written for: all they do is run statements. */
    private fun room(db: Connection) = proxy(SQLiteConnection::class.java) { method, args ->
        if (method != "prepare") return@proxy null
        proxy(SQLiteStatement::class.java) { step, _ ->
            if (step == "step") db.run(args[0] as String).let { false } else null
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> proxy(type: Class<T>, answer: (String, Array<Any?>) -> Any?): T =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args -> answer(method.name, args ?: emptyArray()) } as T

    private fun Connection.migrate(from: Int) {
        val migration = Class.forName("${LfgDatabase::class.java.name}_AutoMigration_${from}_${from + 1}_Impl").getDeclaredConstructor().newInstance() as Migration
        migration.migrate(room(this))
        // Room runs what a migration does by hand on Android's own database.
        if (from == 10) KnownGamesWelcomed().onPostMigrate(proxy(SupportSQLiteDatabase::class.java) { _, args -> run(args[0] as String); null })
    }

    @Test
    fun `the database of any version becomes today's with all that is in it`() {
        for (version in 1 until today) DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.create(version)
            val before = db.columns()
            for ((table, columns) in before) for (i in 1..3) {
                val values = columns.map { (name, type) ->
                    when {
                        name == "game_id" || (table == "games" && name == "id") -> if (type == "TEXT") "'game $i'" else "$i"
                        name == "welcomed" -> "0"
                        type == "TEXT" -> "'$name $i'"
                        else -> "$i"
                    }
                }
                db.run("INSERT INTO `$table` (${columns.joinToString { "`${it[0]}`" }}) VALUES (${values.joinToString()})")
            }
            fun kept(table: String) = db.rows("SELECT ${before.getValue(table).filter { it[0] != "welcomed" }.joinToString { "`${it[0]}`" }} FROM `$table` ORDER BY rowid")
            val rows = (before.keys - dropped).associateWith(::kept)
            assertTrue(rows.values.all { it.size == 3 })

            for (from in version until today) db.migrate(from)

            assertEquals("from $version", rows, rows.keys.associateWith(::kept))
            DriverManager.getConnection("jdbc:sqlite::memory:").use { fresh ->
                fresh.create(today)
                assertEquals("from $version", fresh.columns(), db.columns())
                assertEquals("from $version", fresh.indices(), db.indices())
            }
            // A game read before the question came is not asked about.
            if (version <= 10) assertEquals("from $version", listOf(listOf<Any?>(3)), db.rows("SELECT COUNT(*) FROM games WHERE welcomed = 1"))
        }
    }
}
