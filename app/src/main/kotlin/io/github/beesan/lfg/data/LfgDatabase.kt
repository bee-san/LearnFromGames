// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Dao
import androidx.room.DeleteTable
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import io.github.beesan.lfg.core.GameStats
import kotlinx.coroutines.flow.Flow

@Dao
interface LineDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(line: GameLine)

    @Query("SELECT * FROM game_lines WHERE id = :id")
    suspend fun byId(id: String): GameLine?

    @Query("SELECT * FROM game_lines WHERE source != 'practice' AND interface_text = 0 ORDER BY timestamp DESC, rowid DESC LIMIT :limit")
    fun recent(limit: Int): Flow<List<GameLine>>

    /** Every line's text, in [recent]'s order: what search on the Lines page looks through. */
    @Query("SELECT id, game_id AS gameId, line_text AS text FROM game_lines WHERE source != 'practice' AND interface_text = 0 ORDER BY timestamp DESC, rowid DESC")
    fun texts(): Flow<List<LineText>>

    @Query("SELECT * FROM game_lines WHERE id IN (:ids) ORDER BY timestamp DESC, rowid DESC")
    suspend fun byIds(ids: List<String>): List<GameLine>

    /** Every game with lines, the one read last first. */
    @Query("SELECT game_id FROM game_lines WHERE source != 'practice' GROUP BY game_id ORDER BY MAX(timestamp) DESC")
    fun gamesByLastRead(): Flow<List<String>>

    /** A game's last lines, newest first, its interface text left out: what a piece just read is held against. */
    @Query("SELECT * FROM game_lines WHERE game_id = :gameId AND interface_text = 0 AND source != 'practice' ORDER BY created_at DESC, rowid DESC LIMIT :limit")
    suspend fun lastLines(gameId: String, limit: Int): List<GameLine>

    /** The newest picture of a game's screen kept with one of its lines: what its boxes are drawn on in Settings. */
    @Query("SELECT screenshot_path FROM game_lines WHERE game_id = :gameId AND screenshot_path IS NOT NULL ORDER BY created_at DESC, rowid DESC LIMIT 1")
    suspend fun lastPicture(gameId: String): String?

    /** The newest line of exactly this text in a game, however long ago it was kept. */
    @Query("SELECT * FROM game_lines WHERE game_id = :gameId AND line_text = :text AND interface_text = 0 ORDER BY created_at DESC, rowid DESC LIMIT 1")
    suspend fun lineOf(gameId: String, text: String): GameLine?

    /** A line that was read half typed is the whole of it now, with the picture that shows the whole of it. */
    // The translation of the half it was is no longer its translation.
    @Query("UPDATE game_lines SET line_text = :text, char_count = :chars, box = :box, screenshot_path = :picture, last_modified = :now, translation = NULL, translated_into = NULL WHERE id = :id")
    suspend fun grow(id: String, text: String, chars: Int, box: String, picture: String?, now: Long)

    /**
     * The line read next after a given moment in the same game: where the earlier line's sound ends. A menu's or a HUD's
     * words read meanwhile are not the next line, and the voice may still be going under them.
     */
    @Query("SELECT * FROM game_lines WHERE game_id = :gameId AND created_at > :afterMs AND interface_text = 0 ORDER BY created_at, rowid LIMIT 1")
    suspend fun nextAfter(gameId: String, afterMs: Long): GameLine?

    /** The text too: stats count its letters, not every code point as `char_count` does. */
    @Query("SELECT timestamp, line_text AS text, game_id AS gameId FROM game_lines WHERE source != 'practice' AND interface_text = 0 ORDER BY timestamp, rowid")
    fun stamps(): Flow<List<LineStamp>>

    /** The same, from [since] on: the lines a session still going can be made of. */
    @Query("SELECT timestamp, line_text AS text, game_id AS gameId FROM game_lines WHERE source != 'practice' AND interface_text = 0 AND timestamp >= :since ORDER BY timestamp, rowid")
    suspend fun stampsSince(since: Double): List<LineStamp>

    /** Pictures no card was made from, older than [before] (milliseconds). */
    @Query("SELECT DISTINCT screenshot_path FROM game_lines WHERE screenshot_path IS NOT NULL AND note_ids = '' AND created_at < :before")
    suspend fun stalePictures(before: Long): List<String>

    @Query("SELECT DISTINCT screenshot_path FROM game_lines WHERE screenshot_path IS NOT NULL AND note_ids != ''")
    suspend fun keptPictures(): List<String>

    /** The screens of these lines that are still kept. */
    @Query("SELECT DISTINCT screenshot_path FROM game_lines WHERE id IN (:ids) AND screenshot_path IS NOT NULL")
    suspend fun picturesOf(ids: List<String>): List<String>

    /** Every screen a line still points to. */
    @Query("SELECT DISTINCT screenshot_path FROM game_lines WHERE screenshot_path IS NOT NULL")
    suspend fun allPictures(): List<String>

    @Query("UPDATE game_lines SET screenshot_path = NULL WHERE screenshot_path = :path")
    suspend fun forgetPicture(path: String)

    @Query("UPDATE game_lines SET audio_path = :path, last_modified = :now WHERE id = :id")
    suspend fun setAudio(id: String, path: String, now: Long)

    @Query("UPDATE game_lines SET crop_path = :path WHERE id = :id")
    suspend fun setCrop(id: String, path: String)

    /** Kept only while the line still reads [asked]: a line that grew meanwhile is translated afresh. */
    @Query(SET_TRANSLATION)
    suspend fun setTranslation(id: String, asked: String, text: String, into: String)

    /**
     * The translation [into] a language that a line of exactly this text already has in this game, the newest line's;
     * null for none. One that ends in [without] is passed over.
     */
    @Query(TRANSLATION_OF)
    suspend fun translationOf(gameId: String, text: String, language: String, into: String, without: String?): String?

    /**
     * The lines of a game read before [before], newest first: what a translation is given as context. Lines kept from one
     * look share their time, so those kept before [lineId] in the same look count too.
     */
    @Query("SELECT * FROM game_lines WHERE game_id = :gameId AND (timestamp < :before OR (timestamp = :before AND rowid < (SELECT rowid FROM game_lines WHERE id = :lineId))) AND source != 'practice' AND interface_text = 0 ORDER BY timestamp DESC, rowid DESC LIMIT :count")
    suspend fun before(gameId: String, before: Double, count: Int, lineId: String = ""): List<GameLine>

    /** A game's lines in the order they were read. */
    @Query("SELECT * FROM game_lines WHERE game_id = :gameId AND source != 'practice' AND interface_text = 0 ORDER BY timestamp, rowid")
    suspend fun ofGame(gameId: String): List<GameLine>

    /** Every line in the order it was read: for a lines file. */
    @Query("SELECT * FROM game_lines WHERE source != 'practice' AND interface_text = 0 ORDER BY timestamp, rowid")
    suspend fun all(): List<GameLine>

    @Query("UPDATE game_lines SET note_ids = :noteIds, last_modified = :now WHERE id = :id")
    suspend fun setNoteIds(id: String, noteIds: String, now: Long)

    /** Every line of [text] in a game, before and after, is interface text: all but one a card was made from. */
    @Query("UPDATE game_lines SET interface_text = 1, last_modified = :now WHERE game_id = :gameId AND line_text = :text AND interface_text = 0 AND note_ids = ''")
    suspend fun markInterface(gameId: String, text: String, now: Long)

    /** The texts already found to be interface text in a game. */
    @Query("SELECT DISTINCT line_text FROM game_lines WHERE game_id = :gameId AND interface_text = 1")
    suspend fun interfaceTexts(gameId: String): List<String>

    /** When each line of [text] in a game was saved, in milliseconds. */
    @Query("SELECT created_at FROM game_lines WHERE game_id = :gameId AND line_text = :text")
    suspend fun savedTimes(gameId: String, text: String): List<Long>

    /**
     * The tutorial's lines go when it ends, so practice is not counted as reading: every line of
     * [gameId] but those a card was made from.
     */
    @Query("DELETE FROM game_lines WHERE game_id = :gameId AND id NOT IN (SELECT line_id FROM cards)")
    suspend fun forgetPractice(gameId: String)

    /** The reading speed test's lines: the ones of [gameId] kept as practice. */
    @Query("SELECT * FROM game_lines WHERE game_id = :gameId AND source = 'practice' AND id NOT IN (SELECT line_id FROM cards)")
    suspend fun testLines(gameId: String): List<GameLine>

    @Query("DELETE FROM game_lines WHERE game_id = :gameId AND source = 'practice' AND id NOT IN (SELECT line_id FROM cards)")
    suspend fun forgetTest(gameId: String)

    /** Every line back in the lines list and the stats: telling interface text apart was turned off. */
    @Query("UPDATE game_lines SET interface_text = 0 WHERE interface_text = 1")
    suspend fun forgetInterface()

    /** Named so that TranslatorTest runs these very queries. */
    companion object {
        const val SET_TRANSLATION = "UPDATE game_lines SET translation = :text, translated_into = :into WHERE id = :id AND line_text = :asked"

        const val TRANSLATION_OF =
            "SELECT translation FROM game_lines WHERE game_id = :gameId AND line_text = :text AND language = :language " +
                "AND translated_into = :into COLLATE NOCASE AND translation != '' " +
                "AND (:without IS NULL OR translation NOT LIKE '%' || :without) ORDER BY created_at DESC, rowid DESC LIMIT 1"
    }
}

data class LineText(val id: String, val gameId: String, val text: String)

data class LineStamp(val timestamp: Double, val text: String, val gameId: String)

@Dao
interface GameDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(game: Game)

    /** The app's own row: what is read in it that no source named. */
    @Query("SELECT * FROM games WHERE package = :packageName AND detected = ''")
    suspend fun byPackage(packageName: String): Game?

    @Query("SELECT * FROM games WHERE package = :packageName AND detected = :detected")
    suspend fun byDetected(packageName: String, detected: String): Game?

    @Query("SELECT * FROM games WHERE id = :id")
    suspend fun byId(id: String): Game?

    @Update
    suspend fun update(game: Game)

    @Query("SELECT * FROM games ORDER BY title COLLATE NOCASE")
    fun all(): Flow<List<Game>>

    @Query("SELECT * FROM games")
    suspend fun allNow(): List<Game>

    /** The rows of ordinary apps, whose lines can be left out of reading time. */
    @Query("SELECT id FROM games WHERE app = 1")
    fun appIds(): Flow<List<String>>

    /** Every row linked to a visual novel, or offered one: what character names are built for. */
    @Query("SELECT * FROM games WHERE vndb NOT IN ('', 'none') OR vndb_suggested != ''")
    suspend fun withVn(): List<Game>

    @Query("UPDATE games SET vndb = :vndb, vndb_how = :how, vndb_suggested = :suggested, vndb_asked = :asked WHERE id = :id")
    suspend fun setVn(id: String, vndb: String, how: String, suggested: String, asked: Boolean)

    @Query("UPDATE games SET welcomed = :welcomed WHERE id = :id")
    suspend fun setWelcomed(id: String, welcomed: Boolean)

    @Query("UPDATE games SET reading = :reading, welcomed = :welcomed WHERE id = :id")
    suspend fun setReadingWelcomed(id: String, reading: Int, welcomed: Boolean)

    @Query("UPDATE game_lines SET game_name = :title WHERE game_id = :gameId")
    suspend fun renameLines(gameId: String, title: String)
}

@Dao
interface LookupDao {
    @Insert
    suspend fun insert(lookup: LookupRecord)

    /** How often each line was looked up in. */
    @Query("SELECT line_id AS lineId, COUNT(*) AS count FROM lookups GROUP BY line_id")
    suspend fun counts(): List<LookupCount>
}

data class LookupCount(val lineId: String, val count: Int)

@Dao
interface CardDao {
    @Insert
    suspend fun insert(card: Card): Long

    @Update
    suspend fun update(card: Card)

    @Query("UPDATE cards SET audio_name = :name WHERE id = :id")
    suspend fun setAudio(id: Long, name: String)

    /**
     * When each card was made, added or still waiting; a failed or refused one was never made, one only given another line
     * ([Card.STATE_UPDATED]) was made before, and the tutorial's is practice.
     */
    @Query("SELECT created_at FROM cards WHERE state NOT IN ('failed', 'refused', 'updated') AND line_id NOT IN (SELECT id FROM game_lines WHERE source = 'practice')")
    suspend fun madeTimes(): List<Long>

    /** Each card made, and the game of the line it was made from. */
    @Query("SELECT cards.created_at AS madeAt, game_lines.game_id AS gameId FROM cards JOIN game_lines ON game_lines.id = cards.line_id WHERE cards.state NOT IN ('failed', 'refused', 'updated') AND game_lines.source != 'practice'")
    fun madeByGame(): Flow<List<GameStats.CardMade>>

    @Query("SELECT cards.created_at AS madeAt, game_lines.game_id AS gameId FROM cards JOIN game_lines ON game_lines.id = cards.line_id WHERE cards.state NOT IN ('failed', 'refused', 'updated') AND game_lines.source != 'practice' AND cards.created_at >= :since")
    suspend fun madeSince(since: Long): List<GameStats.CardMade>

    @Query("SELECT * FROM cards WHERE state = 'pending' ORDER BY created_at")
    suspend fun pending(): List<Card>

    @Query("SELECT * FROM cards WHERE state = 'refused' ORDER BY created_at")
    fun refused(): Flow<List<Card>>

    /** Those of [ids] that are still refused become [state]. */
    @Query("UPDATE cards SET state = :state WHERE id IN (:ids) AND state = 'refused'")
    suspend fun settleRefused(ids: List<Long>, state: String)

    /** The card made, or given its line, last that is in AnkiDroid. */
    @Query("SELECT * FROM cards WHERE state IN ('added', 'updated') AND note_id IS NOT NULL ORDER BY created_at DESC LIMIT 1")
    suspend fun newestAdded(): Card?

    /** The cards in AnkiDroid that quote this line. */
    @Query("SELECT * FROM cards WHERE line_id = :lineId AND state IN ('added', 'updated')")
    suspend fun addedFor(lineId: String): List<Card>

    /** Every row of one note in AnkiDroid: the line it was made from, and any it was given since. */
    @Query("SELECT * FROM cards WHERE note_id = :noteId")
    suspend fun forNote(noteId: Long): List<Card>

    @Query("SELECT * FROM cards WHERE line_id IN (:lineIds)")
    fun forLines(lineIds: List<String>): Flow<List<Card>>
}

@Dao
interface RecapDao {
    @Insert
    suspend fun insert(recap: RecapRow): Long

    @Query("SELECT * FROM recaps WHERE game_id = :gameId ORDER BY created_at DESC LIMIT 1")
    suspend fun latest(gameId: String): RecapRow?

    @Query("SELECT * FROM recaps")
    suspend fun all(): List<RecapRow>

    @Query("SELECT * FROM recaps WHERE game_id = :gameId ORDER BY created_at DESC LIMIT 1")
    fun latestFlow(gameId: String): Flow<RecapRow?>
}

@Dao
interface QuestionDao {
    @Insert
    suspend fun insert(question: QuestionRow): Long

    /** A game's questions, newest first. */
    @Query("SELECT * FROM questions WHERE game_id = :gameId ORDER BY created_at DESC LIMIT :count")
    suspend fun recent(gameId: String, count: Int = KEEP): List<QuestionRow>

    /** Drops all but a game's newest [keep] questions. */
    @Query("DELETE FROM questions WHERE game_id = :gameId AND id NOT IN (SELECT id FROM questions WHERE game_id = :gameId ORDER BY created_at DESC LIMIT :keep)")
    suspend fun trim(gameId: String, keep: Int = KEEP)

    companion object {
        /** Questions kept for each game. */
        const val KEEP = 20
    }
}

@Dao
interface ExplanationDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: ExplanationRow)

    @Query("SELECT * FROM explanations WHERE line_id = :lineId")
    suspend fun of(lineId: String): ExplanationRow?

    /** The newest, which the lines over a game are likely to be among. */
    @Query("SELECT * FROM explanations ORDER BY updated_at DESC LIMIT :count")
    suspend fun newest(count: Int): List<ExplanationRow>
}

/**
 * Games known before the first-time question came (v0.1.24 asked about them too): those with a line kept count as
 * answered, so only a game new to LFG is asked whether to use LFG on it.
 */
class KnownGamesWelcomed : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        db.execSQL("UPDATE games SET welcomed = 1 WHERE welcomed = 0 AND id IN (SELECT DISTINCT game_id FROM game_lines)")
    }
}

/** The diary and its notes were taken out of LFG: their tables go. */
@DeleteTable(tableName = "notes")
@DeleteTable(tableName = "diary_days")
class NoDiary : AutoMigrationSpec

/** Schema changes add a numbered migration; nothing here is ever rebuilt destructively. */
@Database(
    entities = [GameLine::class, Game::class, LookupRecord::class, Card::class, RecapRow::class, QuestionRow::class, ExplanationRow::class, MichiSent::class],
    version = 15,
    exportSchema = true,
    // 2: a crop and a translation for each line, notes, and recaps. Room writes it from the exported schemas.
    // 3: a row for each game named inside an emulator.
    // 4: whether a row is an ordinary app, read on demand.
    // 5: whether a line is interface text (a menu label, a name plate), and an index to find a line's text in a game.
    // 6: the visual novel on VNDB a game is linked to, for its character names.
    // 7: questions asked about a game, and their answers.
    // 8: a line's explanation and the questions asked about it, kept with the line.
    // 9: the diary's days: the picture each keeps for good, and what the model wrote of it.
    // 10: whether the first-time game screen has been answered for a game.
    // 11: no change of schema; a game with lines kept is known, and is not asked about ([KnownGamesWelcomed]).
    // 12: notes and the diary's days are gone ([NoDiary]).
    // 13: the language a line's translation is in, so that a line that comes back can take it.
    // 14: what Michi has already ([MichiSent]).
    // 15: whether a game keeps both screens to itself and LFG stays on one ([Game.oneScreen]).
    autoMigrations = [
        AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8), AutoMigration(from = 8, to = 9), AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11, spec = KnownGamesWelcomed::class), AutoMigration(from = 11, to = 12, spec = NoDiary::class),
        AutoMigration(from = 12, to = 13), AutoMigration(from = 13, to = 14), AutoMigration(from = 14, to = 15),
    ],
)
abstract class LfgDatabase : RoomDatabase() {
    abstract fun lines(): LineDao
    abstract fun games(): GameDao
    abstract fun lookups(): LookupDao
    abstract fun cards(): CardDao
    abstract fun recaps(): RecapDao
    abstract fun questions(): QuestionDao
    abstract fun explanations(): ExplanationDao
    abstract fun michi(): MichiDao

    companion object {
        fun open(context: Context): LfgDatabase =
            Room.databaseBuilder(context, LfgDatabase::class.java, "lfg.db").build()
    }
}
