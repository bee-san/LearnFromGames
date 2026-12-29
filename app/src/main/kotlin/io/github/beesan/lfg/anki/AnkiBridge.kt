// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.anki

import io.github.beesan.lfg.core.Knowing
import io.github.beesan.lfg.core.Perf
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.ichi2.anki.FlashCardsContract
import com.ichi2.anki.api.AddContentApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Where cards go: decided once at set-up or chosen by the player, saved, and reused for every card. */
@Serializable
data class AnkiTarget(
    val modelId: Long,
    val modelName: String,
    val deckId: Long,
    val deckName: String,
    val family: Family,
    val fields: List<String>,
    /** True when the app created the note type and deck itself. */
    val created: Boolean = false,
    /** Optional `Slot.name -> fieldName` mapping; empty uses the built-in family's standard fields. */
    val mapping: Map<String, String> = emptyMap(),
    /** True when the user explicitly chose the note type, deck or field mapping (never auto-replaced). */
    val custom: Boolean = false,
    /** Fields that take one dictionary's entry alone, `fieldName -> dictionary title`; it wins over [mapping] there. */
    val dictionaryFields: Map<String, String> = emptyMap(),
)

/** One note type installed in AnkiDroid, for the Settings › Anki picker. */
data class AnkiModel(val id: Long, val name: String, val fields: List<String>)

enum class AnkiStatus { NOT_INSTALLED, NEEDS_PERMISSION, READY }

/**
 * Everything said to AnkiDroid, through its content provider API. It answers
 * while AnkiDroid is closed. None of this has run on a device yet: the plan's
 * "Prove first" list still has AnkiDroid answering after a cold start on AYN
 * firmware as an open question.
 */
class AnkiBridge(private val context: Context) {
    private val prefs = context.getSharedPreferences("anki", Context.MODE_PRIVATE)
    private val api by lazy { AddContentApi(context) }

    /** LFG's own note type, for when nothing else suits. */
    val own by lazy { OwnNoteType.read { context.assets.open("anki/$it") } }

    fun status(): AnkiStatus = when {
        AddContentApi.getAnkiDroidPackageName(context) == null -> AnkiStatus.NOT_INSTALLED
        ContextCompat.checkSelfPermission(context, AddContentApi.READ_WRITE_PERMISSION) !=
            PackageManager.PERMISSION_GRANTED -> AnkiStatus.NEEDS_PERMISSION
        else -> AnkiStatus.READY
    }

    var target: AnkiTarget?
        get() = prefs.getString(KEY_TARGET, null)?.let {
            try {
                Json.decodeFromString<AnkiTarget>(it)
            } catch (_: Exception) {
                null
            }
        }
        private set(value) {
            prefs.edit().apply {
                if (value == null) remove(KEY_TARGET) else putString(KEY_TARGET, Json.encodeToString(value))
            }.apply()
        }

    /** Where cards go, as it is kept: a profile takes it along when it is put away, and brings it back ([io.github.beesan.lfg.Profiles]). */
    var targetKept: String?
        get() = prefs.getString(KEY_TARGET, null)
        set(value) {
            prefs.edit().apply { if (value == null) remove(KEY_TARGET) else putString(KEY_TARGET, value) }.apply()
        }

    /** Saves a user-chosen note type, deck or field mapping. */
    fun saveTarget(chosen: AnkiTarget) {
        target = chosen
    }

    /** All note types in AnkiDroid, sorted by name, with their fields. */
    fun listModels(): List<AnkiModel> {
        val models = api.modelList ?: return emptyList()
        return models.entries.mapNotNull { (id, name) ->
            val fields = api.getFieldList(id)?.toList()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            AnkiModel(id, name, fields)
        }.sortedBy { it.name.lowercase() }
    }

    /** All decks in AnkiDroid, sorted by name. */
    fun listDecks(): List<Pair<Long, String>> =
        (api.deckList ?: emptyMap()).entries.map { it.key to it.value }.sortedBy { it.second.lowercase() }

    /**
     * Picks where cards go and saves the choice. Tried in order: an installed
     * Kiku, Lapis or Senren note type with the deck holding most of its notes;
     * otherwise a note type and deck of the app's own.
     */
    fun chooseTarget(): AnkiTarget {
        val models = api.modelList ?: emptyMap()
        val candidates = models.mapNotNull { (id, name) ->
            if (NoteTypes.family(name) == null) return@mapNotNull null
            val fields = api.getFieldList(id)?.toList() ?: return@mapNotNull null
            NoteTypes.Candidate(id, name, fields, noteIds(id, limit = Int.MAX_VALUE).size)
        }
        val choice = NoteTypes.choose(candidates)
        val chosen = if (choice != null) {
            val deck = busiestDeck(choice.candidate.id) ?: ownDeck()
            AnkiTarget(choice.candidate.id, choice.candidate.name, deck.first, deck.second, choice.family, choice.candidate.fields)
        } else {
            ownTarget(models)
        }
        target = chosen
        return chosen
    }

    private fun ownTarget(models: Map<Long, String>): AnkiTarget {
        val deck = ownDeck()
        // LFG's own, even with fields the player added to it (cards are filled by the fields' names): not made again beside it.
        // Of two that a sync brought together the older one, which is the same one on every device.
        val existing = models.entries.sortedBy { it.key }.firstNotNullOfOrNull { (id, name) ->
            if (!name.startsWith(own.name)) return@firstNotNullOfOrNull null
            api.getFieldList(id)?.toList()?.takeIf { own.isThis(name, it) }?.let { AnkiModel(id, name, it) }
        }
        val modelId = existing?.id ?: api.addNewCustomModel(
            own.name, own.fields.toTypedArray(), arrayOf(own.card), arrayOf(own.front), arrayOf(own.back), own.css, deck.first, 0,
        ) ?: error("Couldn't create the note type in AnkiDroid.")
        return AnkiTarget(modelId, existing?.name ?: own.name, deck.first, deck.second, Family.OWN, existing?.fields ?: own.fields, created = existing == null)
    }

    private fun ownDeck(): Pair<Long, String> {
        api.deckList?.entries?.firstOrNull { it.value == own.deck }?.let { return it.key to it.value }
        val id = api.addNewDeck(own.deck) ?: error("Couldn't create the deck in AnkiDroid.")
        return id to own.deck
    }

    private fun noteIds(modelId: Long, limit: Int): List<Long> {
        val ids = mutableListOf<Long>()
        context.contentResolver.query(
            FlashCardsContract.Note.CONTENT_URI, arrayOf(FlashCardsContract.Note._ID), "mid:$modelId", null, null,
        )?.use { cursor ->
            while (cursor.moveToNext() && ids.size < limit) ids += cursor.getLong(0)
        }
        return ids
    }

    /** The deck holding most of a note type's notes, judged from a sample so a large collection stays quick. */
    private fun busiestDeck(modelId: Long): Pair<Long, String>? {
        val decks = api.deckList ?: return null
        val counts = HashMap<Long, Int>()
        for (noteId in noteIds(modelId, limit = DECK_SAMPLE)) {
            val cards = Uri.withAppendedPath(FlashCardsContract.Note.CONTENT_URI, "$noteId/cards")
            context.contentResolver.query(cards, arrayOf(FlashCardsContract.Card.DECK_ID), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) counts.merge(cursor.getLong(0), 1, Int::plus)
            }
        }
        val best = counts.filterKeys { it in decks }.maxByOrNull { it.value } ?: return null
        return best.key to decks.getValue(best.key)
    }

    /**
     * True when nothing in AnkiDroid has ever been through a sync. If the
     * account already holds cards elsewhere, the first sync keeps one side
     * only, so it is better done before the first card is made here.
     */
    fun neverSynced(): Boolean {
        context.contentResolver.query(
            FlashCardsContract.Note.CONTENT_URI, arrayOf(FlashCardsContract.Note.USN), "", null, null,
        )?.use { cursor ->
            var seen = 0
            while (cursor.moveToNext() && seen < 500) {
                if (cursor.getInt(0) >= 0) return false
                seen++
            }
        }
        return true
    }

    /** True when the target's note type and deck are still there with the same fields. */
    fun targetStillValid(target: AnkiTarget): Boolean =
        api.getFieldList(target.modelId)?.toList() == target.fields && api.deckList?.containsKey(target.deckId) == true

    /** [kanji]: only a kanji card counts, tagged Kanji, and not the one-kanji word of the same spelling (or the other way round). */
    fun isDuplicate(target: AnkiTarget, expression: String, kanji: Boolean = false): Boolean = noteId(target, expression, kanji) != null

    /** The note already holding this word (or, with [kanji], this kanji's card), or null. */
    fun noteId(target: AnkiTarget, expression: String, kanji: Boolean = false): Long? =
        api.findDuplicateNotes(target.modelId, expression)?.firstOrNull { note ->
            note.tags.orEmpty().any { it.equals("Kanji", ignoreCase = true) } == kanji
        }?.id

    /**
     * Opens AnkiDroid's card browser on one note, through its
     * `anki://x-callback-url/browser?search=` link (AnkiDroid's IntentHandler,
     * in 2.25 and later; with an older AnkiDroid it throws ActivityNotFoundException).
     */
    fun openNote(noteId: Long) {
        val link = Uri.parse("anki://x-callback-url/browser").buildUpon().appendQueryParameter("search", "nid:$noteId").build()
        context.startActivity(Intent(Intent.ACTION_VIEW, link).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Stores a picture in AnkiDroid's media folder and returns the `<img>` tag for the field, or null. */
    fun addPicture(file: File, preferredName: String): String? = addMedia(file, preferredName, "image")

    private fun addMedia(file: File, preferredName: String, type: String): String? {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val anki = AddContentApi.getAnkiDroidPackageName(context) ?: return null
        context.grantUriPermission(anki, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            api.addMediaFromUri(uri, preferredName, type)
        } finally {
            context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** Sets one field of a note, as [setField] does, only while [unless] holds for what it has now. */
    fun setFieldIf(noteId: Long, index: Int, value: String, unless: (String) -> Boolean): Boolean {
        val fields = api.getNote(noteId)?.fields ?: return false
        if (index !in fields.indices || !unless(fields[index]) || fields[index] == value) return false
        fields[index] = value
        return api.updateNoteFields(noteId, fields)
    }

    /** Stores a sound in AnkiDroid's media folder and returns the `[sound:…]` tag for the field, or null. */
    fun addSound(file: File, preferredName: String): String? = addMedia(file, preferredName, "audio")

    /**
     * Sets one field of a note that already exists, leaving the rest as they
     * are: how a card gains its audio without being remade.
     */
    fun setField(noteId: Long, index: Int, value: String): Boolean {
        val fields = api.getNote(noteId)?.fields ?: return false
        if (index !in fields.indices) return false
        fields[index] = value
        return api.updateNoteFields(noteId, fields)
    }

    /**
     * Gives a note that already exists new values for some of its fields ([values], by the field's place), the
     * rest left as they are, and its tags as [tags] makes them from the ones it has: how a card takes another
     * line. False when the note has gone or AnkiDroid refuses.
     */
    fun updateNote(noteId: Long, values: Map<Int, String>, tags: (Set<String>) -> Set<String>): Boolean {
        val note = api.getNote(noteId) ?: return false
        val fields = note.fields ?: return false
        for ((index, value) in values) if (index in fields.indices) fields[index] = value
        if (!api.updateNoteFields(noteId, fields)) return false
        val had = note.tags.orEmpty()
        val now = tags(had)
        // The fields are what was asked for; tags that could not be set are not worth failing the card for.
        if (now != had) runCatching { api.updateNoteTags(noteId, now) }
        return true
    }

    /** Appends [value] to a field shared with other slots, separated by `<br>` when already non-empty. */
    fun appendField(noteId: Long, index: Int, value: String): Boolean {
        val fields = api.getNote(noteId)?.fields ?: return false
        if (index !in fields.indices) return false
        fields[index] = if (fields[index].isBlank()) value else fields[index] + "<br>" + value
        return api.updateNoteFields(noteId, fields)
    }

    /**
     * The words with a card: mature once one has an interval of three weeks, learning while none has.
     * Known words goes by these, so it never waits for AnkiDroid.
     */
    val words = KnownCards(File(context.cacheDir, "anki-words"), ::readWords, android.os.SystemClock::elapsedRealtime)

    /** The words of the notes of [noteType], or of all with null, as AnkiDroid has them now. */
    private fun readWords(noteType: Long?): Map<Long, Knowing>? = Perf.measure("anki.words") {
        val resolver = context.contentResolver
        val mature = HashSet<Long>()
        resolver.query(FlashCardsContract.Note.CONTENT_URI, arrayOf(FlashCardsContract.Note._ID), AnkiWords.mature(noteType, MATURE_DAYS), null, null)
            ?.use { cursor -> while (cursor.moveToNext()) mature += cursor.getLong(0) }
        val projection = arrayOf(FlashCardsContract.Note._ID, FlashCardsContract.Note.SFLD, FlashCardsContract.Note.CSUM)
        val notes = resolver.query(FlashCardsContract.Note.CONTENT_URI_V2, projection, if (noteType == null) "id > 0" else "mid = $noteType", null, null)
        notes?.use { cursor ->
            val each = generateSequence { if (cursor.moveToNext()) AnkiWords.Note(cursor.getLong(0), cursor.getString(1).orEmpty(), cursor.getLong(2)) else null }
            AnkiWords.index(each, mature)
        }
    }

    /** What [searchFields] found for each word, with when. */
    private val knowings = HashMap<String, Pair<Long, Knowing>>()

    /** What [searchFields] found for [expressions] in the last few minutes; one it was not asked about is left out. */
    fun searched(expressions: Collection<String>): Map<String, Knowing> {
        val now = android.os.SystemClock.uptimeMillis()
        val found = HashMap<String, Knowing>()
        synchronized(knowings) {
            for (expression in expressions) knowings[expression]?.takeIf { now - it.first < KNOWING_MS }?.let { found[expression] = it.second }
        }
        return found
    }

    /**
     * How well Anki knows each of [expressions], by every field of every note: for words that are no note's
     * first field ([words]). Slow, as AnkiDroid reads the whole collection for it; all the words are asked
     * about together, and remembered for a few minutes, as a line is asked about again each time it is read.
     */
    fun searchFields(expressions: Collection<String>): Map<String, Knowing> {
        val now = android.os.SystemClock.uptimeMillis()
        val known = HashMap(searched(expressions))
        val asking = expressions.distinct().filter { it !in known }
        if (asking.isEmpty()) return known
        val notes = notesWithField(asking)
        val mature = matureOf(notes.values.flatten())
        synchronized(knowings) {
            for (expression in asking) {
                val ids = notes[expression]
                val found = when {
                    ids.isNullOrEmpty() -> Knowing.NEW
                    ids.any { it in mature } -> Knowing.MATURE
                    else -> Knowing.LEARNING
                }
                knowings[expression] = now to found
                known[expression] = found
            }
        }
        return known
    }

    /** Whether a note of any note type has [word] as its first field: a card of it that is not one of LFG's kind. */
    fun hasCard(word: String): Boolean {
        val projection = arrayOf(FlashCardsContract.Note._ID, FlashCardsContract.Note.FLDS)
        return context.contentResolver.query(FlashCardsContract.Note.CONTENT_URI_V2, projection, AnkiWords.byChecksum(listOf(word)), null, null)?.use { cursor ->
            // A checksum can be shared: the field itself must be the word.
            generateSequence { if (cursor.moveToNext()) cursor.getString(1).orEmpty() else null }.any { AnkiWords.firstField(it) == word }
        } == true
    }

    /** The notes of any note type holding each of [words] in any field, with one search over every note ([AnkiWords.anyField]). */
    private fun notesWithField(words: List<String>): Map<String, MutableSet<Long>> {
        val out = HashMap<String, MutableSet<Long>>()
        val projection = arrayOf(FlashCardsContract.Note._ID, FlashCardsContract.Note.FLDS)
        for (chunk in words.chunked(KNOWING_BATCH)) {
            val byKey = chunk.associateBy { it.lowercase() }
            // Null when nothing matches, as AnkiDroid answers a search that finds no note. An AnkiDroid that cannot
            // take the search leaves these words to their first fields alone.
            val cursor = try {
                context.contentResolver.query(FlashCardsContract.Note.CONTENT_URI, projection, AnkiWords.anyField(chunk), null, null)
            } catch (e: RuntimeException) {
                android.util.Log.w("AnkiBridge", "searching every field failed", e)
                null
            }
            cursor?.use { notes ->
                while (notes.moveToNext()) {
                    val id = notes.getLong(0)
                    for (field in AnkiWords.fields(notes.getString(1).orEmpty())) {
                        byKey[field.lowercase()]?.let { out.getOrPut(it) { HashSet() } += id }
                    }
                }
            }
        }
        return out
    }

    /** Those of [noteIds] with a card of three weeks' interval or more. */
    private fun matureOf(noteIds: Collection<Long>): Set<Long> {
        val mature = HashSet<Long>()
        for (chunk in noteIds.distinct().chunked(KNOWING_BATCH)) {
            context.contentResolver.query(
                FlashCardsContract.Note.CONTENT_URI, arrayOf(FlashCardsContract.Note._ID), AnkiWords.mature(chunk, MATURE_DAYS), null, null,
            )?.use { cursor -> while (cursor.moveToNext()) mature += cursor.getLong(0) }
        }
        return mature
    }

    /** Adds the note and returns its id, or null when AnkiDroid refuses it. Its words are no longer remembered as new. */
    fun addNote(target: AnkiTarget, fields: Array<String>, tags: Set<String>): Long? =
        api.addNote(target.modelId, target.deckId, fields, tags)?.also {
            // Which field holds the word depends on the note type: every field's text is forgotten, which is the word's among them.
            val texts = fields.mapTo(HashSet()) { AnkiWords.plain(it) }
            synchronized(knowings) { knowings.keys.removeAll(texts) }
            words.add(target.modelId, AnkiWords.plain(fields.first()))
        }

    companion object {
        private const val KEY_TARGET = "target"
        private const val DECK_SAMPLE = 60
        private const val KNOWING_MS = 5 * 60_000L

        /** Words asked about in one query: a screen's words fit in one. */
        private const val KNOWING_BATCH = 50
        private const val MATURE_DAYS = 21
        const val PERMISSION = AddContentApi.READ_WRITE_PERMISSION
        const val ANKIDROID_PACKAGE = "com.ichi2.anki"
    }
}
