// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.anki

import io.github.beesan.lfg.core.Knowing
import java.security.MessageDigest
import java.util.Locale

/**
 * How a word is found in Anki's notes, for Known words: what is said to
 * AnkiDroid, and how what comes back is read. No Android in it, so tests can
 * run it.
 *
 * Two ways, the first cheap. A note's first field is kept with a checksum
 * (`notes.csum`, the first 4 bytes of the SHA-1 of the field without its
 * HTML), and AnkiDroid's `notes_v2` gives that and the field notes are sorted
 * by without the rest: those of every note are read at once and kept
 * ([KnownCards]). With "Check all AnkiDroid decks" on, a word not found so is
 * then looked for in every field of every note with one search for all of
 * them, `"*:re:…"`, which Anki runs as `regexp_fields(?, n.flds)` over each
 * note: slower, as it reads them all, so only for what the first missed.
 */
object AnkiWords {
    private const val FIELDS = '\u001f'

    /** Anki's `field_checksum` of a field with no HTML: the SHA-1's first 4 bytes as a number. */
    fun checksum(text: String): Long {
        val digest = MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
        return (0 until 4).fold(0L) { sum, i -> (sum shl 8) or (digest[i].toLong() and 0xFF) }
    }

    /** The SQL `notes_v2` is asked: notes whose first field may be one of [words]; [firstField] then says which. */
    fun byChecksum(words: Collection<String>): String = "csum in (${words.map(::checksum).distinct().joinToString(",")})"

    /** What a word is looked for by: its checksum as it is written, and in small letters. */
    fun checksums(word: String): List<Long> = listOf(checksum(word), checksum(word.lowercase(Locale.ROOT))).distinct()

    /** A note as `notes_v2` gives it without its fields: the one it is sorted by, and its first one's checksum. */
    class Note(val id: Long, val sortField: String, val checksum: Long)

    /** The word of each of [notes], by its checksum, with how well it is known: [mature] are the notes with a mature card. */
    fun index(notes: Sequence<Note>, mature: Set<Long>): Map<Long, Knowing> {
        val words = HashMap<Long, Knowing>()
        for (note in notes) {
            val knowing = if (note.id in mature) Knowing.MATURE else Knowing.LEARNING
            // The sort field, most often the first one, is read as text: a reading in brackets or a space round it is no part of the word.
            val word = plain(note.sortField)
            for (sum in if (word.isEmpty()) listOf(note.checksum) else checksums(word) + note.checksum) {
                if (words[sum] != Knowing.MATURE) words[sum] = knowing
            }
        }
        return words
    }

    private val style = Regex("(?is)<style.*?>.*?</style>|<script.*?>.*?</script>")
    private val tag = Regex("<[^>]*>")
    private val furigana = Regex("\\[[^\\]]*\\]")
    private val spaces = Regex("\\s+")
    private val entities = mapOf("&nbsp;" to " ", "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'")
    private val entity = Regex("&(?:nbsp|amp|lt|gt|quot|#39);")

    /**
     * A field as the word it holds: without HTML, without readings in brackets
     * (日本[にほん] is 日本, 見[み]る is 見る) and without spaces round it.
     */
    fun plain(field: String): String {
        val text = field.replace(style, "").replace(tag, "").replace(entity) { entities.getValue(it.value) }
        return text.replace(furigana, "").replace(spaces, " ").trim()
    }

    /** The first field of a note, from its fields as AnkiDroid gives them. */
    fun firstField(fields: String): String = plain(fields.substringBefore(FIELDS))

    /** Each field of a note, as [plain] makes it. */
    fun fields(fields: String): List<String> = fields.split(FIELDS).map(::plain)

    /** Characters Rust's regex gives a meaning to, as its `regex::escape` escapes them. */
    private const val META = "\\.+*?()|[]{}^$#&-~"

    /** Room round a field's word: spaces, HTML tags and non-breaking spaces. */
    private const val AROUND = "(?:\\s|&nbsp;|<[^>]*>)*"

    /** A reading in brackets, which may follow any character of a word written with furigana. */
    private const val READING = "(?:\\[[^\\]]*\\])?"

    /**
     * The search, in Anki's own syntax, for the notes that have a field holding
     * just one of [words]: `*` is every field of every note type, `re:` a
     * regular expression over the field as it is kept, HTML and all. Anki adds
     * `(?i)`, so capitals do not matter. The quotes keep its spaces in one term;
     * inside them only `"` needs a backslash, which Anki takes off again.
     */
    fun anyField(words: Collection<String>): String {
        val alternatives = words.joinToString("|") { word ->
            buildString {
                // By code point: a character past the BMP (𠮟, 𩸽) stays whole, its two halves never parted by a reading.
                var i = 0
                while (i < word.length) {
                    val cp = word.codePointAt(i)
                    if (Character.charCount(cp) == 1 && word[i] in META) append('\\')
                    appendCodePoint(cp)
                    append(READING)
                    i += Character.charCount(cp)
                }
            }
        }
        val re = "^$AROUND(?:$alternatives)$AROUND$"
        return "\"*:re:${re.replace("\"", "\\\"")}\""
    }

    /** The search for every note of [noteType], or of any with null, with a card of at least [days] days' interval. */
    fun mature(noteType: Long?, days: Int): String = (if (noteType == null) "" else "mid:$noteType ") + "prop:ivl>=$days"

    /** The search for those of [noteIds] with a card of at least [days] days' interval: the mature ones. */
    fun mature(noteIds: Collection<Long>, days: Int): String = "nid:${noteIds.joinToString(",")} prop:ivl>=$days"
}
