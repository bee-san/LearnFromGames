// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.anki

import io.github.beesan.lfg.data.Card
import io.github.beesan.lfg.data.CardDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * The cards made while AnkiDroid could not be reached: sent once it can be.
 * One AnkiDroid refuses is kept ([Card.STATE_REFUSED]) until the person has
 * said what to do with it, over a restart of LFG too.
 */
class WaitingCards(
    private val cards: CardDao,
    private val ready: () -> Boolean,
    /** The note that holds the card's word already, or null. */
    private val noteOf: (CardContent) -> Long?,
    private val attach: suspend (lineId: String, noteId: Long) -> Unit,
    private val send: suspend (Card, CardContent) -> CardResult,
) {
    private val flushing = Mutex()

    /** Cards that waited for AnkiDroid and have gone since, until LFG's pages have said so ([sentSeen]). */
    private val _sent = MutableStateFlow(0)
    val sent: StateFlow<Int> = _sent

    fun sentSeen(count: Int) = _sent.update { (it - count).coerceAtLeast(0) }

    /** Cards that waited and that AnkiDroid then refused, oldest first. */
    val refused: Flow<List<Card>> = cards.refused()

    /** Sends what waits. Returns how many were added. */
    suspend fun flush(): Int = withContext(Dispatchers.IO) {
        // One at a time: the service's start and the app's return to the front can both ask at once.
        flushing.withLock { flushNow().also { added -> _sent.update { it + added } } }
    }

    /** These refused cards wait again, and go now if AnkiDroid is there. */
    suspend fun retry(refused: List<Card>) {
        cards.settleRefused(refused.map { it.id }, Card.STATE_PENDING)
        flush()
    }

    /** These refused cards are let go. */
    suspend fun discard(refused: List<Card>) = cards.settleRefused(refused.map { it.id }, Card.STATE_FAILED)

    private suspend fun flushNow(): Int {
        if (!ready()) return 0
        var added = 0
        for (card in cards.pending()) {
            val content = try {
                Json.decodeFromString<CardContent>(card.payload)
            } catch (_: Exception) {
                cards.update(card.copy(state = Card.STATE_FAILED))
                continue
            }
            try {
                // The word may have been added since the card was made, or twice while AnkiDroid was away: it is the note already there.
                val there = noteOf(content)
                if (there != null) {
                    cards.update(card.copy(noteId = there, state = Card.STATE_ADDED))
                    attach(card.lineId, there)
                    continue
                }
                when (send(card, content)) {
                    is CardResult.Added -> added++
                    is CardResult.Failed -> cards.update(card.copy(state = Card.STATE_REFUSED))
                    else -> Unit
                }
            } catch (_: Exception) {
                // AnkiDroid stopped answering: the rest stay pending for the next attempt.
                break
            }
        }
        return added
    }
}
