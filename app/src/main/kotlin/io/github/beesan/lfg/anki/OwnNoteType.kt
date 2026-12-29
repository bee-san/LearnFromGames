// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.anki

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import java.io.InputStream

/**
 * The note type LFG makes when nothing suitable is installed, as `shared/assets/anki` has it: a second app makes
 * the same one, and whichever comes second uses the first one's. Lapis's field names, so Hachidori and desktop
 * GameSentenceMiner can fill the same cards.
 */
@Serializable
data class OwnNoteType(
    val name: String,
    val deck: String,
    val card: String,
    val fields: List<String>,
    /** Fields it did not always have: one without them is still used, and never changed. */
    @SerialName("added_later") val addedLater: List<String>,
    @Transient val front: String = "",
    @Transient val back: String = "",
    @Transient val css: String = "",
) {
    /**
     * Whether a note type of this name and these fields is LFG's own, whatever fields the player added to it.
     * Where two devices each made one before their first sync, Anki keeps both and calls the second `LFG+`.
     */
    fun isThis(name: String, fields: List<String>): Boolean = name.trimEnd('+') == this.name && fields.containsAll(this.fields - addedLater.toSet())

    companion object {
        /** Reads it with [open], which opens a file of `shared/assets/anki` by its name. */
        fun read(open: (String) -> InputStream): OwnNoteType {
            fun text(name: String) = open(name).use { it.readBytes() }.decodeToString().trim()
            return Json.decodeFromString<OwnNoteType>(text("note-type.json")).copy(front = text("front.html"), back = text("back.html"), css = text("card.css"))
        }
    }
}
