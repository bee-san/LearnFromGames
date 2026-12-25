// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.anki.CardContent
import io.github.beesan.lfg.anki.CardResult
import io.github.beesan.lfg.anki.WaitingCards
import io.github.beesan.lfg.core.GameStats
import io.github.beesan.lfg.data.Card
import io.github.beesan.lfg.data.CardDao
import io.github.beesan.lfg.ui.refusedText
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

/** Cards made while AnkiDroid was away: what is said of those it takes, and of those it refuses. */
class WaitingCardsTest {
    private val table = Cards()
    private var ready = true
    private val refuses = mutableSetOf<String>()
    private val inAnki = mutableMapOf<String, Long>()
    private var answers = true

    private val waiting = queue()

    private fun queue() = WaitingCards(
        table,
        ready = { ready },
        noteOf = { inAnki[it.expression] },
        attach = { _, _ -> },
        send = { card, content ->
            if (!answers) error("AnkiDroid is gone")
            if (content.expression in refuses) {
                CardResult.Failed("refused")
            } else {
                inAnki[content.expression] = card.id
                table.update(card.copy(noteId = card.id, state = Card.STATE_ADDED))
                CardResult.Added(card.id)
            }
        },
    )

    private fun wait(vararg terms: String) = runBlocking {
        for (term in terms) {
            val content = CardContent(term, "", term, 0, term.length, emptyList(), "Game")
            table.insert(Card(lineId = term, term = term, reading = "", state = Card.STATE_PENDING, createdAt = 0, payload = Json.encodeToString(content)))
        }
    }

    private fun refused(from: WaitingCards = waiting) = runBlocking { from.refused.first() }

    @Test
    fun aRefusedCardIsToldAndTheRestStillGo() = runBlocking {
        wait("学校", "猫", "魚")
        refuses += "猫"
        assertEquals(2, waiting.flush())
        assertEquals(listOf("猫"), refused().map { it.term })
        assertEquals(2, waiting.sent.value)
        // Not sent again by itself: it would be refused each time LFG is opened.
        refuses.clear()
        assertEquals(0, waiting.flush())
        assertEquals(listOf("猫"), refused().map { it.term })
    }

    @Test
    fun aRefusedCardIsStillToldAfterARestart() = runBlocking {
        wait("猫")
        refuses += "猫"
        waiting.flush()
        assertEquals(listOf("猫"), refused(queue()).map { it.term })
    }

    @Test
    fun triedAgainItGoes() = runBlocking {
        wait("猫", "魚")
        refuses += listOf("猫", "魚")
        waiting.flush()
        refuses -= "猫"
        waiting.retry(refused())
        assertEquals(listOf("魚"), refused().map { it.term })
        assertEquals(1, waiting.sent.value)
        assertEquals(Card.STATE_ADDED, table.state("猫"))
    }

    @Test
    fun triedAgainWithAnkiDroidGoneItWaits() = runBlocking {
        wait("猫")
        refuses += "猫"
        waiting.flush()
        ready = false
        waiting.retry(refused())
        assertEquals(Card.STATE_PENDING, table.state("猫"))
        assertEquals(emptyList<Card>(), refused())
    }

    @Test
    fun discardedItIsToldNoMore() = runBlocking {
        wait("猫")
        refuses += "猫"
        waiting.flush()
        waiting.discard(refused())
        assertEquals(emptyList<Card>(), refused())
        assertEquals(Card.STATE_FAILED, table.state("猫"))
        refuses.clear()
        assertEquals(0, waiting.flush())
    }

    /** The notice's buttons, touched twice or after the card has gone. */
    @Test
    fun onlyARefusedCardIsDiscarded() = runBlocking {
        wait("猫")
        refuses += "猫"
        waiting.flush()
        val shown = refused()
        refuses.clear()
        waiting.retry(shown)
        waiting.discard(shown)
        assertEquals(Card.STATE_ADDED, table.state("猫"))
    }

    @Test
    fun anAnkiDroidThatStopsAnsweringHasRefusedNothing() = runBlocking {
        wait("学校", "猫")
        answers = false
        assertEquals(0, waiting.flush())
        assertEquals(emptyList<Card>(), refused())
        assertEquals(Card.STATE_PENDING, table.state("学校"))
        assertEquals(Card.STATE_PENDING, table.state("猫"))
    }

    @Test
    fun theNoticeNamesTheWords() {
        assertEquals("AnkiDroid couldn't add 猫", refusedText(listOf("猫")))
        assertEquals("AnkiDroid couldn't add 猫 and 魚", refusedText(listOf("猫", "魚")))
        assertEquals("AnkiDroid couldn't add 猫, 魚 and 空", refusedText(listOf("猫", "魚", "空")))
        assertEquals("AnkiDroid couldn't add 猫, 魚 and 2 more", refusedText(listOf("猫", "魚", "空", "海")))
        assertEquals("AnkiDroid couldn't add 猫, 魚, 空 and 2 more", refusedText(listOf("猫", "魚", "空", "海", "山")))
        // A card of a whole line.
        assertEquals("AnkiDroid couldn't add 昨日は友達と一緒に映画を…", refusedText(listOf("昨日は友達と一緒に映画を見に行きました。")))
    }

    /** The cards table, as far as the queue uses it. */
    private class Cards : CardDao {
        private val rows = MutableStateFlow(emptyList<Card>())

        fun state(term: String) = rows.value.single { it.term == term }.state

        override suspend fun insert(card: Card): Long {
            val id = rows.value.size + 1L
            rows.value += card.copy(id = id)
            return id
        }

        override suspend fun update(card: Card) {
            rows.value = rows.value.map { if (it.id == card.id) card else it }
        }

        override suspend fun pending() = rows.value.filter { it.state == Card.STATE_PENDING }
        override fun refused(): Flow<List<Card>> = rows.map { all -> all.filter { it.state == Card.STATE_REFUSED } }
        override suspend fun settleRefused(ids: List<Long>, state: String) {
            rows.value = rows.value.map { if (it.id in ids && it.state == Card.STATE_REFUSED) it.copy(state = state) else it }
        }

        override suspend fun setAudio(id: Long, name: String) = error("not used")
        override suspend fun madeTimes(): List<Long> = error("not used")
        override fun madeByGame(): Flow<List<GameStats.CardMade>> = error("not used")
        override suspend fun madeSince(since: Long): List<GameStats.CardMade> = error("not used")
        override suspend fun newestAdded(): Card? = error("not used")
        override suspend fun addedFor(lineId: String): List<Card> = error("not used")
        override suspend fun forNote(noteId: Long): List<Card> = error("not used")
        override fun forLines(lineIds: List<String>): Flow<List<Card>> = error("not used")
    }
}
