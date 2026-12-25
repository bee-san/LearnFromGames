// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.anki

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.ask.Explainer
import io.github.beesan.lfg.ask.Translator
import io.github.beesan.lfg.core.BlackBars
import io.github.beesan.lfg.core.Sentence
import io.github.beesan.lfg.capture.FrameRing
import io.github.beesan.lfg.data.Card
import io.github.beesan.lfg.data.LfgDatabase
import io.github.beesan.lfg.data.LineStore
import io.github.beesan.lfg.dict.WordAudio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

sealed interface CardResult {
    data class Added(val noteId: Long) : CardResult
    data object Duplicate : CardResult

    /** The card the word already had was given this line ([CardMaker.update]). */
    data object Updated : CardResult

    /** Kept in the app; sent when AnkiDroid is there. */
    data class Waiting(val reason: String) : CardResult
    data class Failed(val reason: String) : CardResult
}

/**
 * Makes a card whole in one step. The tap already names the line, so there is
 * no polling of Anki and no sentence matching as on desktop: check for a
 * duplicate, store the picture, add the note, record it. A word that has a
 * card already can have that card given the line instead ([update]).
 */
class CardMaker(
    private val anki: AnkiBridge,
    private val db: LfgDatabase,
    private val store: LineStore,
    private val prefs: () -> Prefs,
    private val media: MediaAttacher,
    private val mediaDir: File,
    private val wordAudio: WordAudio? = null,
    /** Fills a card's SentenceTranslation field; null leaves it as the line has it. */
    private val translator: () -> Translator? = { null },
    /** A card was made: the Today widget counts them. */
    private val onCard: () -> Unit = {},
    /** What a dictionary is on cards ([DictionaryKind.code]), by its title: Settings › Dictionaries. */
    private val kindOf: (String) -> String = { "" },
) {
    suspend fun add(lineId: String, made: CardContent): CardResult = withContext(Dispatchers.IO) {
        // Each dictionary as it is marked now: a card that waits for AnkiDroid keeps what was asked for when it was made.
        val content = made.copy(dictionaries = made.dictionaries.map { it.copy(kind = kindOf(it.dictionary)) })
        val now = System.currentTimeMillis()
        val row = Card(
            lineId = lineId, term = content.expression, reading = content.reading,
            state = Card.STATE_PENDING, createdAt = now, payload = Json.encodeToString(content),
        )
        if (anki.status() != AnkiStatus.READY) {
            db.cards().insert(row)
            onCard()
            return@withContext CardResult.Waiting(
                if (anki.status() == AnkiStatus.NOT_INSTALLED) "AnkiDroid isn't installed." else "AnkiDroid isn't connected.",
            )
        }
        var id = 0L
        try {
            // Looked for where the card will go (send settles that the same way); a kanji card only among kanji
            // cards, since its kanji is also the spelling of a one-kanji word.
            if (anki.isDuplicate(resolveTarget(), content.expression, content.kanji)) return@withContext CardResult.Duplicate
            id = db.cards().insert(row)
            onCard()
            send(row.copy(id = id), content)
        } catch (e: Exception) {
            android.util.Log.w("LfgCards", "making a card failed", e)
            // Shown as failed, so it is added again by hand: left pending, a later flush would send it a second time.
            if (id != 0L) runCatching { db.cards().update(row.copy(id = id, state = Card.STATE_FAILED)) }
            CardResult.Failed("AnkiDroid didn't respond. Open AnkiDroid once, then try again.")
        }
    }

    /**
     * The card [made]'s word already has in Anki takes this line for the one it had: its sentence, picture, voice,
     * translation and game, and its main definition when meanings were picked for it ([NoteTypes.lineFields]).
     * The rest of the note stays as it is, with whatever was written there by hand. A word that has no card
     * after all gets one.
     */
    suspend fun update(lineId: String, made: CardContent): CardResult = withContext(Dispatchers.IO) {
        if (anki.status() != AnkiStatus.READY) {
            return@withContext CardResult.Failed(if (anki.status() == AnkiStatus.NOT_INSTALLED) "AnkiDroid isn't installed." else "AnkiDroid isn't connected.")
        }
        try {
            val target = resolveTarget()
            val noteId = anki.noteId(target, made.expression, made.kanji) ?: return@withContext add(lineId, made)
            val content = made.copy(dictionaries = made.dictionaries.map { it.copy(kind = kindOf(it.dictionary)) })
            val now = System.currentTimeMillis()
            val pictureName = "lfg_$now"
            val pictureHtml = picture(content, pictureName)
            val line = db.lines().byId(lineId)
            val translation = line?.translation.orEmpty()
            val taken = NoteTypes.lineFields(
                target.family, target.fields, target.mapping, target.dictionaryFields,
                picture = pictureHtml.isNotEmpty(), definition = content.selected.isNotEmpty(),
            )
            // A field holding the sentence and the word's sound both is filled whole, so the sound is made again for it.
            val shared = NoteTypes.wordAudioField(target.family, target.fields, target.mapping)?.let { it in taken } == true
            val soundTag = if (shared) wordSound(content, target, "lfg_word_$now") else ""
            // Filled as a new card's would be; only the line's own fields are taken from it.
            val fresh = NoteTypes.fill(target.family, target.fields, content, pictureHtml, soundTag, explained(lineId), translation, target.mapping, target.dictionaryFields)
            val gameName = line?.gameName ?: content.gameName
            if (!anki.updateNote(noteId, taken.associateWith { fresh[it] }) { NoteTypes.tagsAfter(it, gameName) }) {
                return@withContext CardResult.Failed("AnkiDroid couldn't update the card. Check your note type in Settings › Anki.")
            }
            // What the app remembers of the card moves to this line with it: an explanation or a translation of the
            // line it had no longer reaches the note, and that line no longer shows as a card's.
            val rows = db.cards().forNote(noteId)
            for (row in rows) {
                if (row.lineId == lineId) continue
                db.cards().update(row.copy(noteId = null))
                store.detachNote(row.lineId, noteId)
            }
            val payload = Json.encodeToString(content.copy(sentTo = target))
            // A card of this same line, made or given it before, is the same row: it only has what is new.
            val mine = rows.filter { it.lineId == lineId }.maxByOrNull { it.createdAt }
            val card = if (mine != null) {
                mine.copy(pictureName = pictureName.takeIf { pictureHtml.isNotEmpty() } ?: mine.pictureName, payload = payload).also { db.cards().update(it) }
            } else {
                val row = Card(
                    lineId = lineId, noteId = noteId, term = content.expression, reading = content.reading, state = Card.STATE_UPDATED,
                    pictureName = pictureName.takeIf { pictureHtml.isNotEmpty() }, createdAt = now, payload = payload,
                )
                row.copy(id = db.cards().insert(row))
            }
            store.attachNote(lineId, noteId)
            media.audioFor(card, target, content.lineStartMs, content.fromApp)
            translateBehind(line, translation, target)
            CardResult.Updated
        } catch (e: Exception) {
            android.util.Log.w("LfgCards", "giving a card another line failed", e)
            CardResult.Failed("AnkiDroid didn't respond. Open AnkiDroid once, then try again.")
        }
    }

    /** Sends cards that were made while AnkiDroid was missing. Returns how many were added. */
    suspend fun flushPending(): Int = withContext(Dispatchers.IO) {
        // One at a time: the service's start and the app's return to the front can both ask at once.
        flushing.withLock { flushNow().also { added -> _sent.update { it + added } } }
    }

    private val flushing = Mutex()

    /** Cards that waited for AnkiDroid and have gone since, until LFG's pages have said so ([sentSeen]). */
    private val _sent = MutableStateFlow(0)
    val sent: StateFlow<Int> = _sent

    fun sentSeen(count: Int) = _sent.update { (it - count).coerceAtLeast(0) }

    /** Where a card's translation is made after the card, so the card does not wait for it. */
    private val behind = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private suspend fun flushNow(): Int {
        if (anki.status() != AnkiStatus.READY) return 0
        var added = 0
        for (card in db.cards().pending()) {
            val content = try {
                Json.decodeFromString<CardContent>(card.payload)
            } catch (_: Exception) {
                db.cards().update(card.copy(state = Card.STATE_FAILED))
                continue
            }
            try {
                // The word may have been added since the card was made, or twice while AnkiDroid was away: it is the note already there.
                val there = anki.noteId(resolveTarget(), content.expression, content.kanji)
                if (there != null) {
                    db.cards().update(card.copy(noteId = there, state = Card.STATE_ADDED))
                    store.attachNote(card.lineId, there)
                    continue
                }
                if (send(card, content) is CardResult.Added) added++
            } catch (_: Exception) {
                // AnkiDroid stopped answering: the rest stay pending for the next attempt.
                break
            }
        }
        return added
    }

    private suspend fun send(card: Card, content: CardContent): CardResult {
        // The saved choice is used as is; it is looked for again when it has gone, and while it is
        // only the app's own note type: Kiku, Lapis or Senren installed since then is what was wanted.
        val target = resolveTarget()

        val pictureName = "lfg_${card.createdAt}"
        val pictureHtml = picture(content, pictureName)
        val soundTag = wordSound(content, target, "lfg_word_${card.createdAt}")
        val line = db.lines().byId(card.lineId)
        val translation = line?.translation.orEmpty()
        val fields = NoteTypes.fill(target.family, target.fields, content, pictureHtml, soundTag, explained(card.lineId), translation, target.mapping, target.dictionaryFields)
        // The game's name as it is now: a card that waited for AnkiDroid may have outlasted a rename.
        val gameName = line?.gameName ?: content.gameName
        val noteId = anki.addNote(target, fields, setOfNotNull(NoteTypes.OWN_TAG, NoteTypes.gameTag(gameName), "Kanji".takeIf { content.kanji }))
        if (noteId == null) {
            db.cards().update(card.copy(state = Card.STATE_FAILED))
            return CardResult.Failed("AnkiDroid couldn't add the card. Check your note type in Settings › Anki.")
        }
        val added = card.copy(
            noteId = noteId, state = Card.STATE_ADDED, pictureName = pictureName.takeIf { pictureHtml.isNotEmpty() },
            payload = Json.encodeToString(content.copy(sentTo = target)),
        )
        db.cards().update(added)
        store.attachNote(card.lineId, noteId)
        media.audioFor(added, target, content.lineStartMs, content.fromApp)
        translateBehind(line, translation, target)
        return CardResult.Added(noteId)
    }

    /**
     * The card's picture handed to AnkiDroid under [name], and the `<img>` tag for its field; empty when the line
     * has none. A short moving picture of the line appearing, when that is switched on and the frames are there; else the still.
     */
    private fun picture(content: CardContent, name: String): String {
        val trim = prefs().trimBars && !content.fromApp
        val moving = if (prefs().animatedPicture && !content.fromApp) FrameRing.animation(content.lineStartMs, mediaDir, name, trim) else null
        val still = content.picturePath?.let(::File)?.takeIf { moving == null && it.isFile }
        val made = still?.let { forCard(it, name, trim) }
        // Made only to be handed to AnkiDroid: gone afterwards, whether it took them or not.
        return try {
            (moving ?: made ?: still)?.let { anki.addPicture(it, name) } ?: ""
        } finally {
            moving?.delete()
            made?.delete()
        }
    }

    /** The word said by a person, from the word audio, handed to AnkiDroid under [name]: its tag for the field, empty when the note type has no field for it or there is no recording. */
    private fun wordSound(content: CardContent, target: AnkiTarget, name: String): String {
        if (wordAudio == null || content.kanji || !NoteTypes.hasWordAudioField(target.family, target.fields, target.mapping)) return ""
        // Made only to be handed to AnkiDroid: gone afterwards, whether it took it or not.
        val sound = wordAudio.export(content.expression, content.reading, mediaDir, name)
        return try {
            sound?.let { anki.addSound(it, name) } ?: ""
        } finally {
            sound?.delete()
        }
    }

    /** A line not yet translated is translated now, with no internet too; the card's field takes it when it comes ([refreshTranslation]). */
    private fun translateBehind(line: io.github.beesan.lfg.data.GameLine?, translation: String, target: AnkiTarget) {
        if (line == null || translation.isNotBlank() || NoteTypes.translationField(target.family, target.fields, target.mapping) == null) return
        translator()?.let { t -> behind.launch { runCatching { t.forCard(line) }.onFailure { android.util.Log.w("LfgCards", "a card's translation failed", it) } } }
    }

    /**
     * The line has a new translation: its cards take it, where their field is empty or still holds
     * [before], the one this app put there, so nothing written by hand is lost.
     */
    suspend fun refreshTranslation(lineId: String, before: String?) = withContext(Dispatchers.IO) {
        try {
            if (anki.status() != AnkiStatus.READY) return@withContext
            val cards = db.cards().addedFor(lineId)
            if (cards.isEmpty()) return@withContext
            val text = db.lines().byId(lineId)?.translation?.takeIf { it.isNotBlank() } ?: return@withContext
            val now = anki.target ?: return@withContext
            val old = before?.let(Sentence::escapeHtml)
            for (card in cards) {
                val noteId = card.noteId ?: continue
                val target = sentTo(card) ?: now
                val index = NoteTypes.translationField(target.family, target.fields, target.mapping) ?: continue
                anki.setFieldIf(noteId, index, Sentence.escapeHtml(text)) { it.isBlank() || it == old }
            }
        } catch (e: Exception) {
            android.util.Log.w("LfgCards", "a card's translation was not updated", e)
        }
    }

    /**
     * Puts [picture] on the card made last, in place of the one it has: for when
     * the right moment comes after the line. Says what was done, in a few words.
     */
    suspend fun pictureToLast(picture: File?): String = withContext(Dispatchers.IO) {
        if (picture == null || !picture.isFile) return@withContext "There's no screenshot to add yet."
        if (anki.status() != AnkiStatus.READY) return@withContext "AnkiDroid isn't connected."
        val card = db.cards().newestAdded() ?: return@withContext "No cards have been made yet."
        val noteId = card.noteId ?: return@withContext "No cards have been made yet."
        try {
            // The note type the card went to, which a change of profile since may not be the one in use now.
            val target = sentTo(card) ?: anki.target ?: return@withContext "AnkiDroid isn't connected."
            val index = NoteTypes.pictureField(target.family, target.fields, target.mapping) ?: return@withContext "This note type has no image field."
            val name = "lfg_${card.createdAt}_${System.currentTimeMillis()}"
            val made = forCard(picture, name, prefs().trimBars)
            // Made only to be handed to AnkiDroid: gone afterwards, whether it took it or not.
            val html = try {
                anki.addPicture(made ?: picture, name)
            } finally {
                made?.delete()
            }
            if (html == null || !anki.setField(noteId, index, html)) return@withContext "AnkiDroid couldn't update the card's screenshot."
            db.cards().update(card.copy(pictureName = name))
            "Updated screenshot on card for " + (if (card.term.length > 12) card.term.take(12) + "…" else card.term) + "."
        } catch (e: Exception) {
            android.util.Log.w("LfgCards", "picture to the last card failed", e)
            "AnkiDroid didn't respond. Open AnkiDroid once, then try again."
        }
    }

    /**
     * Where the next card goes. The saved choice is used as is; it is looked for again when it has gone, and while it is
     * only the app's own note type: Kiku, Lapis or Senren installed since then is what was wanted.
     */
    private fun resolveTarget(): AnkiTarget {
        val saved = anki.target ?: return anki.chooseTarget()
        val autoOwn = saved.family == Family.OWN && !saved.custom
        return if (autoOwn || !anki.targetStillValid(saved)) anki.chooseTarget() else saved
    }

    /** Where [card] was sent, for cards made since that is kept; null for older ones. */
    private fun sentTo(card: Card): AnkiTarget? = runCatching { Json.decodeFromString<CardContent>(card.payload).sentTo }.getOrNull()

    /** The line's explanation and what was asked about it, as the card's field has it; empty when there is none. */
    private suspend fun explained(lineId: String): String =
        db.explanations().of(lineId)?.let { Explainer.html(Explainer.conversation(it), Sentence::escapeHtml) }.orEmpty()

    /**
     * The line was explained, or asked about, after its cards were made: they take what was said now.
     * Only where the field still holds what this app put there, so nothing written by hand is lost.
     */
    suspend fun refreshExplained(lineId: String) = withContext(Dispatchers.IO) {
        try {
            if (anki.status() != AnkiStatus.READY) return@withContext
            val cards = db.cards().addedFor(lineId)
            if (cards.isEmpty()) return@withContext
            val now = anki.target ?: return@withContext
            val text = explained(lineId)
            for (card in cards) {
                val noteId = card.noteId ?: continue
                val target = sentTo(card) ?: now
                val index = NoteTypes.miscField(target.family, target.fields, target.mapping) ?: continue
                val game = try {
                    Json.decodeFromString<CardContent>(card.payload).gameName
                } catch (_: Exception) {
                    continue
                }
                anki.setFieldIf(noteId, index, NoteTypes.misc(game, text)) { it == NoteTypes.misc(game, "") || it.startsWith(NoteTypes.misc(game, "") + NoteTypes.MISC_BREAK) }
            }
        } catch (e: Exception) {
            android.util.Log.w("LfgCards", "a card's explanation was not updated", e)
        }
    }

    /**
     * [picture] as the card takes it, without its black bars when [trim]: an AVIF, or when none can be
     * written the JPEG trim it always was. A new file to send and delete; null to send [picture] as it is,
     * which is also what happens when the AVIF of an untrimmed picture comes out no smaller.
     */
    private fun forCard(picture: File, name: String, trim: Boolean): File? {
        val bitmap = try {
            BitmapFactory.decodeFile(picture.path)
        } catch (e: Throwable) {
            android.util.Log.w("LfgCards", "reading a picture failed", e)
            null
        } ?: return null
        val inside = if (trim) withoutBars(bitmap) else bitmap
        try {
            mediaDir.mkdirs()
            val avif = File(mediaDir, "$name.avif")
            if (inside != null && Avif.encode(inside, avif)) {
                if (inside !== bitmap || avif.length() < picture.length()) return avif
                avif.delete()
                return null
            }
            // No AVIF: the trim, if there is one, as before.
            if (inside == null || inside === bitmap) return null
            return File(mediaDir, "$name.trim.jpg").also { out ->
                out.outputStream().use { inside.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            }
        } catch (e: Throwable) {
            android.util.Log.w("LfgCards", "making a card's picture failed", e)
            return null
        } finally {
            if (inside != null && inside !== bitmap) inside.recycle()
            bitmap.recycle()
        }
    }

    /** [bitmap] without its black bars; [bitmap] itself when it has none, null when that cannot be found. */
    private fun withoutBars(bitmap: Bitmap): Bitmap? = try {
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val box = BlackBars.inside(pixels, bitmap.width, bitmap.height)
        if (box.width == bitmap.width && box.height == bitmap.height) bitmap else Bitmap.createBitmap(bitmap, box.left, box.top, box.width, box.height)
    } catch (e: Throwable) {
        android.util.Log.w("LfgCards", "trimming a picture failed", e)
        null
    }
}
