// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.names

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * One of a visual novel's characters as the AI prompts name them: the name as written, its reading,
 * the romanised name, and the few facts that tell who is speaking. Nothing that could spoil: no
 * description and no traits.
 */
@Serializable
data class CastMember(
    val written: String,
    val reading: String = "",
    val romanised: String = "",
    val aliases: List<String> = emptyList(),
    val sex: String = "",
    /** main, primary, side or appears. */
    val role: String = "",
    /** VNDB's id for the character (c123); empty in a cast kept before it was. */
    val id: String = "",
    /** The character's picture on VNDB, only one rated safe: empty for none. */
    val image: String = "",
) {
    /** Every way the character is written that the lines could hold, longest first. Aliases only find them: one may give away who they really are. */
    val spellings: List<String>
        get() {
            val parts = NameReadingsParser.splitJapaneseName(written)
            return (listOf(parts.combined, written) + listOfNotNull(parts.family, parts.given) + aliases)
                // A name of one character (光, 空) is too often a plain word: it would bring in someone not yet met.
                .map { it.trim() }.filter { it.length >= 2 }
                .distinct().sortedByDescending { it.length }
        }
}

/** Casts kept beside each visual novel's names dictionary (`files/cast/<vn>.json`), and picked out for a prompt. */
object Cast {
    private val json = Json { ignoreUnknownKeys = true }

    /** Most characters one prompt names: the lines rarely hold more, and a long list costs for nothing. */
    const val MOST = 12

    /** Below this rating of VNDB's, a picture is safe to show over a game. */
    private const val SAFE = 0.5

    fun of(characters: List<Character>): List<CastMember> = characters.distinctBy { it.id }.map { c ->
        CastMember(
            written = c.nameOriginal.ifBlank { c.name }, reading = NameReadingsParser.generateNameReadings(c.nameOriginal, c.name).full.takeIf { c.nameOriginal.isNotBlank() }.orEmpty(),
            romanised = c.name, aliases = c.aliases, sex = when (c.sex) { "m" -> "male"; "f" -> "female"; else -> "" }, role = c.role,
            id = c.id, image = c.imageUrl?.takeIf { (c.imageSexual ?: 2.0) < SAFE }.orEmpty(),
        )
    }

    fun write(cast: List<CastMember>): String = json.encodeToString(cast)

    fun read(text: String): List<CastMember> = json.decodeFromString(text)

    /**
     * Those of [cast] named in [text], in the order of the cast (main characters first): only names the player has
     * already read are sent, so the prompt spoils no one they have not met.
     */
    fun named(cast: List<CastMember>, text: String): List<CastMember> =
        cast.filter { member -> member.spellings.any { it in text } }.take(MOST)

    /**
     * For Ask with Settings › Character names › Show spoilers on: those named in the [lines] read or in the [question]
     * (written, or romanised as the question may be in English), then the main characters, in the cast's order.
     */
    fun forAsk(cast: List<CastMember>, lines: String, question: String): List<CastMember> {
        val words = question.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }.toSet()
        fun asked(m: CastMember) = m.spellings.any { it in question } ||
            m.romanised.lowercase().split(' ').any { it.length >= 3 && it in words }
        return cast.filter { m -> m.spellings.any { it in lines } || asked(m) || m.role == "main" }.take(MOST)
    }

    /** The characters as a prompt's block: who they are, so names come out the same each time and the speaker is known. */
    fun block(members: List<CastMember>, heading: String = "Characters named in these lines"): String = if (members.isEmpty()) "" else buildString {
        append("\n\n").append(heading).append(", from VNDB. Write their names this way each time:\n<characters>\n")
        for (m in members) {
            append(m.written)
            val about = listOfNotNull(m.reading.ifBlank { null }, m.romanised.ifBlank { null }?.takeIf { it != m.written })
            if (about.isNotEmpty()) append(" (").append(about.joinToString(", ")).append(')')
            val facts = listOfNotNull(m.sex.ifBlank { null }, if (m.role == "main") "main character" else null)
            if (facts.isNotEmpty()) append(" — ").append(facts.joinToString(", "))
            append('\n')
        }
        append("</characters>")
    }
}
