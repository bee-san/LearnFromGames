// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.anki

import io.github.beesan.lfg.core.Knowing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * The words that have a card in Anki, kept here so that marking a line never
 * waits for AnkiDroid: read from it whole in the background ([refresh]), and
 * added to as LFG makes a card ([add]). They are kept in [file] too, for the
 * next start.
 *
 * A word is held as Anki's own checksum of it ([AnkiWords.checksum]), which
 * AnkiDroid hands over without the rest of the note: a few bytes a note, where
 * the fields of a big collection are a hundred megabytes. No Android in it, so
 * tests can run it.
 */
class KnownCards(
    private val file: File,
    /** Every word of a note type, or with null of all of them ([AnkiWords.index]); null when AnkiDroid does not answer. */
    private val read: (noteType: Long?) -> Map<Long, Knowing>?,
    private val clock: () -> Long,
) {
    private class Held(val noteType: Long?, val words: Map<Long, Knowing>)

    /** A card made here: a reading of AnkiDroid that had begun by then may lack it. */
    private class Made(val noteType: Long, val word: Long, val at: Long)

    private var held: Held? = null
    private var opened = false
    private val made = ArrayList<Made>()

    /** What was last asked of AnkiDroid, and when it may be asked again. */
    private var asked: Long? = null
    private var askAgainAt: Long? = null

    /** Held while AnkiDroid is read, which is once at a time. */
    private val reading = Any()

    private val _changed = MutableStateFlow(0)

    /** Goes up each time the words are other than they were, so what is marked is worked out again. */
    val changed: StateFlow<Int> = _changed

    /**
     * How well Anki knows a word of [noteType] (null: of any), found by any of
     * its [forms]: new when none of them has a card. Null while the words are
     * not here yet.
     */
    fun knowing(noteType: Long?, forms: List<String>): Knowing? {
        val words = synchronized(this) { open()?.takeIf { it.noteType == noteType } }?.words ?: return null
        val found = forms.flatMap(AnkiWords::checksums).mapNotNull { words[it] }
        return if (Knowing.MATURE in found) Knowing.MATURE else found.firstOrNull() ?: Knowing.NEW
    }

    /** Whether the words of [noteType] are old enough to be read again. */
    fun stale(noteType: Long?): Boolean = synchronized(this) { askAgainAt.let { it == null || asked != noteType || clock() >= it } }

    /** Reads the words again when they are [stale]. Slow: AnkiDroid may have to start first. */
    fun refresh(noteType: Long?) = synchronized(reading) {
        if (!stale(noteType)) return@synchronized
        val began = clock()
        val words = try {
            read(noteType)
        } catch (_: RuntimeException) {
            // AnkiDroid gone or refusing: the words from before stay.
            null
        }
        val differs = synchronized(this) {
            asked = noteType
            askAgainAt = clock() + if (words == null) RETRY_MS else FRESH_MS
            if (words == null) return@synchronized false
            made.removeAll { it.at < began }
            keep(Held(noteType, words + since(noteType, words)))
        }
        if (differs) save()
    }

    /** A card of [word] was made in [noteType]. */
    fun add(noteType: Long, word: String) {
        val differs = synchronized(this) {
            val now = clock()
            AnkiWords.checksums(word).forEach { made += Made(noteType, it, now) }
            open()?.let { keep(Held(it.noteType, it.words + since(it.noteType, it.words))) } == true
        }
        if (differs) save()
    }

    /** The cards made here that [words] lacks: they are still being learnt. */
    private fun since(noteType: Long?, words: Map<Long, Knowing>) =
        made.filter { (noteType == null || it.noteType == noteType) && it.word !in words }.associate { it.word to Knowing.LEARNING }

    /** [next] is held from now on; true when it is other than what was. */
    private fun keep(next: Held): Boolean {
        val before = open()
        held = next
        return (before?.noteType != next.noteType || before?.words != next.words).also { if (it) _changed.value++ }
    }

    /** Writes the words down. Not while the lock is held: a line being marked would wait for it. */
    private fun save() = synchronized(file) {
        val now = synchronized(this) { held } ?: return@synchronized
        try {
            file.parentFile?.mkdirs()
            val part = File(file.path + ".part")
            part.writeText(format(now))
            part.renameTo(file)
        } catch (_: java.io.IOException) {
            // No room: they are read from AnkiDroid again at the next start.
        }
    }

    private fun open(): Held? {
        if (!opened) {
            opened = true
            held = try {
                file.takeIf { it.isFile }?.let { parse(it.readLines()) }
            } catch (_: Exception) {
                null
            }
        }
        return held
    }

    /** The note type, or `*` for all, then a word a line: its checksum, and `m` when it is mature. */
    private fun format(held: Held) = buildString {
        append(held.noteType ?: ALL).append('\n')
        for ((word, knowing) in held.words) append(word).append(if (knowing == Knowing.MATURE) " m\n" else "\n")
    }

    private fun parse(lines: List<String>): Held {
        val words = HashMap<Long, Knowing>()
        for (line in lines.drop(1)) words[line.removeSuffix(" m").toLong()] = if (line.endsWith(" m")) Knowing.MATURE else Knowing.LEARNING
        return Held(lines.first().takeIf { it != ALL }?.toLong(), words)
    }

    private companion object {
        const val ALL = "*"

        /** How long the words are taken as they are: cards are also reviewed and added in Anki itself. */
        const val FRESH_MS = 5 * 60_000L
        const val RETRY_MS = 30_000L
    }
}
