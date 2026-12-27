// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * What Michi has already ([io.github.beesan.lfg.michi.MichiSync]): one row for each line, card and game sent, with
 * [mark] saying which version of it. In a table of its own, so that noting it never wakes whatever watches the lines.
 */
@Entity(tableName = "michi_sent")
data class MichiSent(
    /** `line:<id>`, `card:<id>@<created_at>` or `game:<id>`. */
    @PrimaryKey val id: String,
    /** A line's `last_modified`, with [MichiDao.WITH_TEXT] behind it if its text went too; a game's title; a card has only one version. */
    val mark: String,
)

/** A line to send. [counts] is false for one that was sent and no longer counts: a menu's label, found out later. */
data class MichiLine(
    val place: Long,
    val id: String,
    val gameId: String,
    val text: String,
    val timestamp: Double,
    val modified: Long,
    val counts: Boolean,
)

/** A card to send. [counts] is false for one that was sent while it waited, and that AnkiDroid then refused. */
data class MichiCard(val place: Long, val lineId: String, val state: String, val madeAt: Long, val gameId: String?, val counts: Boolean)

data class MichiGame(val id: String, val title: String)

/**
 * What Michi does not have yet. Told by comparing with [MichiSent], not by a time up to which all was sent: a handheld
 * whose battery ran flat can start in 1970, and what is read before its clock is right would never be sent.
 */
@Dao
interface MichiDao {
    /**
     * Lines new or changed, in the order they were kept, from the one after [after]. Those from the future wait until the
     * clock is right. With [text], also those that went without theirs; without it, none for having gone with theirs.
     */
    @Query(LINES)
    suspend fun lines(after: Long, now: Double, own: String, apps: Boolean, text: Boolean, limit: Int): List<MichiLine>

    @Query(CARDS)
    suspend fun cards(after: Long, now: Long, limit: Int): List<MichiCard>

    /** Games that lines are sent from, whose title Michi does not have. */
    @Query(GAMES)
    suspend fun games(own: String, apps: Boolean): List<MichiGame>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(sent: List<MichiSent>)

    @Query("DELETE FROM michi_sent WHERE id IN (:ids)")
    suspend fun drop(ids: List<String>)

    /** Everything is new again: for another Michi, or one that lost what it had. */
    @Query("DELETE FROM michi_sent")
    suspend fun forget()

    /** Named so that MichiSyncTest runs these very queries. */
    companion object {
        const val WITH_TEXT = "+text"

        private const val JAPANESE = "(LOWER(COALESCE(l.language, '')) IN ('', 'ja') OR LOWER(l.language) LIKE 'ja-%')"

        /**
         * The lines the stats count, and of those the Japanese ones: no menus, no practice, not the tutorial's (the ones
         * under LFG's own name), and other apps' only when Settings counts them as reading.
         */
        private const val LINE_COUNTS =
            "(l.interface_text = 0 AND l.source != 'practice' AND $JAPANESE AND COALESCE(g.package, '') != :own AND (:apps OR COALESCE(g.app, 0) = 0))"

        private const val SENT_AS_IS = "CAST(l.last_modified AS TEXT)"

        const val LINES =
            "SELECT l.rowid AS place, l.id AS id, l.game_id AS gameId, l.line_text AS text, l.timestamp AS timestamp, " +
                "l.last_modified AS modified, $LINE_COUNTS AS counts " +
                "FROM game_lines l LEFT JOIN games g ON g.id = l.game_id LEFT JOIN michi_sent s ON s.id = 'line:' || l.id " +
                "WHERE l.rowid > :after AND l.timestamp <= :now " +
                "AND CASE WHEN $LINE_COUNTS THEN s.mark IS NOT $SENT_AS_IS || '$WITH_TEXT' AND (:text OR s.mark IS NOT $SENT_AS_IS) ELSE s.id IS NOT NULL END " +
                "ORDER BY l.rowid LIMIT :limit"

        /** As the stats count cards: made, or waiting for AnkiDroid. A card given another line was made before. */
        private const val CARD_COUNTS = "(c.state NOT IN ('failed', 'refused', 'updated') AND COALESCE(l.source, '') != 'practice' AND $JAPANESE)"

        const val CARDS =
            "SELECT c.id AS place, c.line_id AS lineId, c.state AS state, c.created_at AS madeAt, l.game_id AS gameId, $CARD_COUNTS AS counts " +
                "FROM cards c LEFT JOIN game_lines l ON l.id = c.line_id LEFT JOIN michi_sent s ON s.id = 'card:' || c.id || '@' || c.created_at " +
                "WHERE c.id > :after AND c.created_at <= :now AND $CARD_COUNTS != (s.id IS NOT NULL) ORDER BY c.id LIMIT :limit"

        const val GAMES =
            "SELECT g.id AS id, g.title AS title FROM games g LEFT JOIN michi_sent s ON s.id = 'game:' || g.id " +
                "WHERE s.mark IS NOT g.title AND EXISTS (SELECT 1 FROM game_lines l WHERE l.game_id = g.id AND $LINE_COUNTS)"
    }
}
