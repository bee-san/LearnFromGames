// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.michi

import io.github.beesan.lfg.core.ReadingStats
import io.github.beesan.lfg.data.MichiDao
import io.github.beesan.lfg.data.MichiSent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Where to send, whether to, and whether the [text] of lines goes too. */
data class MichiLink(val address: String = "", val on: Boolean = false, val text: Boolean = false) {
    val ready: Boolean get() = address.isNotEmpty()
}

/** How sending went last. */
data class MichiStatus(
    /** When Michi last had everything, in milliseconds since 1970; 0 for never. */
    val sentAt: Long = 0,
    /** What went wrong since and what to do; empty for nothing. */
    val trouble: String = "",
    /** LFG tries again by itself. If not, it waits for the person. */
    val again: Boolean = false,
    /** What Michi left out of the last send, in its own words; empty for nothing. */
    val leftOut: String = "",
)

/** What is remembered between sends. */
interface MichiMemory {
    val link: MichiLink
    var status: MichiStatus

    /** The address the rows in `michi_sent` went to; empty when they are to be sent again. */
    var sentTo: String
}

/**
 * Sends Michi (a study tracker the person hosts) what the stats are made of: when each line of Japanese was read, in
 * which game and how many characters it has, and when each card was made. A line's text goes only with [MichiLink.text],
 * for Michi to count its words. The number of characters goes with it all the same, so reading adds up as it did. Michi
 * knows a line by its ID and counts it once, also when it comes again with its text.
 *
 * Rows, not the database file. The file holds all that was ever read, looked up, asked and translated, would go whole
 * each time, and may have 50 MB at most. What a file can do and rows cannot is take away a line that was deleted: LFG
 * never deletes a line that counts, and one that stops counting is sent once more as a menu's, which takes it away.
 */
class MichiSync(
    private val memory: MichiMemory,
    private val dao: MichiDao,
    /** LFG's own package, under which the tutorial's lines are kept. */
    private val own: String,
    private val appsCount: () -> Boolean,
    private val send: (MichiLink, ByteArray) -> MichiAnswer,
    private val check: (MichiLink) -> MichiAnswer,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class Result {
        /** Michi has everything. */
        DONE,

        /** Not all went; the rest is worth another try later. */
        LATER,

        /** Nothing more goes until the person has done something, or it is switched off. */
        STOPPED,
    }

    private val lock = Mutex()

    /**
     * Sends what Michi does not have. [asked] is the person's own press: it goes ahead after a refusal, and while
     * something is being read. Otherwise [busy] ends it between two parts. [meanwhile] goes ahead while something is
     * read too, but leaves the last minute's for the next time.
     */
    suspend fun run(asked: Boolean, busy: () -> Boolean = { false }, meanwhile: Boolean = false): Result = withContext(Dispatchers.IO) {
        lock.withLock {
            val link = memory.link
            val before = memory.status
            when {
                !link.on || !link.ready -> Result.STOPPED
                !asked && before.trouble.isNotEmpty() && !before.again -> Result.STOPPED
                !asked && !meanwhile && busy() -> Result.LATER
                else -> Sending(link, asked, busy, meanwhile).all()
            }
        }
    }

    /** A row, the name Michi's problems call it by, and what is noted once it is there: a mark, or null to forget it. */
    private class Row(val json: String, val name: String, val id: String, val mark: String?)

    private inner class Sending(private val link: MichiLink, private val asked: Boolean, private val busy: () -> Boolean, private val meanwhile: Boolean) {
        private val rows = ArrayList<Row>()
        private var bytes = 0
        private var calls = 0
        private var left = ""

        suspend fun all(): Result {
            if (memory.sentTo != link.address) {
                dao.forget()
                memory.sentTo = link.address
            }
            val now = clock()
            val until = if (meanwhile && busy()) now - SETTLE_MS else now
            // Each gives a result only to end with it.
            return games() ?: lines(until) ?: cards(until) ?: flush() ?: finish(now)
        }

        private fun finish(now: Long): Result {
            if (calls == 0) {
                // Nothing was new. Asked by hand, it is still worth knowing whether Michi is there.
                if (!asked) return Result.DONE
                (check(link) as? MichiAnswer.Trouble)?.let { return trouble(it) }
            }
            if (changed()) return Result.STOPPED
            memory.status = MichiStatus(sentAt = now, leftOut = left)
            return Result.DONE
        }

        private suspend fun games(): Result? {
            for (game in dao.games(own, appsCount())) {
                add(Row(MichiRows.game(game.id, game.title).toString(), "games ${game.id}:", "game:${game.id}", game.title))?.let { return it }
            }
            return null
        }

        private suspend fun lines(now: Long): Result? {
            var after = 0L
            while (true) {
                val page = dao.lines(after, now / 1000.0, own, appsCount(), link.text, MOST_ROWS)
                for (line in page) {
                    val json =
                        if (line.counts) MichiRows.line(line.id, line.gameId, line.timestamp, ReadingStats.characters(line.text), line.text.takeIf { link.text })
                        else MichiRows.noLine(line.id, line.gameId, line.timestamp)
                    val mark = if (link.text) "${line.modified}${MichiDao.WITH_TEXT}" else "${line.modified}"
                    add(Row(json.toString(), "game_lines ${line.id}:", "line:${line.id}", mark.takeIf { line.counts }))?.let { return it }
                }
                after = page.lastOrNull()?.place ?: return null
            }
        }

        private suspend fun cards(now: Long): Result? {
            var after = 0L
            while (true) {
                val page = dao.cards(after, now, MOST_ROWS)
                for (card in page) {
                    val json = MichiRows.card(card.place, card.lineId, card.gameId, card.state, card.madeAt)
                    add(Row(json.toString(), "cards ${card.place}:", "card:${card.place}@${card.madeAt}", if (card.counts) "made" else null))?.let { return it }
                }
                after = page.lastOrNull()?.place ?: return null
            }
        }

        private suspend fun add(row: Row): Result? {
            val size = row.json.toByteArray().size + 1
            if (rows.isNotEmpty() && (rows.size >= MOST_ROWS || bytes + size > MOST_BYTES)) flush()?.let { return it }
            rows += row
            bytes += size
            return null
        }

        /** Sends the rows gathered, and notes them. */
        private suspend fun flush(): Result? {
            if (rows.isEmpty()) return null
            // Switched off, the text alone too, or given another address, since it began.
            if (changed()) return Result.STOPPED
            if (!asked && !meanwhile && busy()) return Result.LATER
            calls++
            val answer = send(link, rows.joinToString(",", "{\"rows\":[", "]}") { it.json }.toByteArray())
            if (answer is MichiAnswer.Trouble) return trouble(answer)
            // Another address was given meanwhile: these went to the Michi before.
            if (moved()) return Result.STOPPED
            val problems = (answer as MichiAnswer.Taken).problems
            if (left.isEmpty()) left = problems.firstOrNull().orEmpty().take(200)
            // What Michi left out goes again next time. It names 50 at most, so with as many none is taken as there.
            val there = if (problems.size >= MOST_PROBLEMS) emptyList() else rows.filter { row -> problems.none { it.startsWith(row.name) } }
            dao.put(there.mapNotNull { row -> row.mark?.let { MichiSent(row.id, it) } })
            there.filter { it.mark == null }.map { it.id }.chunked(500).forEach { dao.drop(it) }
            rows.clear()
            bytes = 0
            return null
        }

        private fun moved() = memory.link.address != link.address

        private fun changed() = moved() || !memory.link.on || (link.text && !memory.link.text)

        private fun trouble(said: MichiAnswer.Trouble): Result {
            if (changed()) return Result.STOPPED
            memory.status = memory.status.copy(trouble = said.why, again = said.again, leftOut = "")
            return if (said.again) Result.LATER else Result.STOPPED
        }
    }

    companion object {
        /** Rows in one call, and how much of Michi's 1 MB they may take. */
        const val MOST_ROWS = 2_000
        const val MOST_BYTES = 500_000

        /** A line can be read before it is all there, and is put right by the next look: while reading goes on, one this new waits. */
        const val SETTLE_MS = 60_000L
        private const val MOST_PROBLEMS = 50
    }
}

/** Rows as Michi reads them: the names and units of LFG's own tables, and only what Michi uses. */
object MichiRows {
    fun game(id: String, title: String): JsonObject = buildJsonObject {
        put("table", "games")
        put("id", id)
        put("title", title)
    }

    /** [text] is null when it is not to be sent. */
    fun line(id: String, gameId: String, timestamp: Double, chars: Int, text: String?): JsonObject = buildJsonObject {
        put("table", "game_lines")
        put("id", id)
        put("game_id", gameId)
        put("timestamp", timestamp)
        put("chars", chars)
        text?.let { put("line_text", it) }
        put("language", "ja")
    }

    /** A line Michi has that no longer counts. Marked as a menu's, it is taken out again. */
    fun noLine(id: String, gameId: String, timestamp: Double): JsonObject = buildJsonObject {
        put("table", "game_lines")
        put("id", id)
        put("game_id", gameId)
        put("timestamp", timestamp)
        put("chars", 0)
        put("interface_text", 1)
    }

    fun card(id: Long, lineId: String, gameId: String?, state: String, madeAt: Long): JsonObject = buildJsonObject {
        put("table", "cards")
        put("id", id)
        put("line_id", lineId)
        gameId?.let { put("game_id", it) }
        put("state", state)
        put("created_at", madeAt)
    }
}
