// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.anki

import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.GlossaryText
import kotlinx.serialization.Serializable

/** One dictionary's senses for the word, as plain text, and the kind the dictionary was marked as then. */
@Serializable
data class DictionarySenses(val dictionary: String, val senses: List<String>, val kind: String = "")

/** [entry]'s senses a dictionary at a time, in the order the entry shows them; kinds are given when the card is made. */
fun sensesByDictionary(entry: Entry): List<DictionarySenses> {
    val by = LinkedHashMap<String, MutableList<String>>()
    for (g in entry.meanings) by.getOrPut(g.dictionary) { ArrayList() } += GlossaryText.senses(g.glossary)
    return by.map { (dictionary, senses) -> DictionarySenses(dictionary, senses) }
}

/**
 * What a dictionary is for on a card, set on its row in Settings › Dictionaries, as Hoshi Reader's:
 * the first monolingual and the first bilingual dictionary with the word make the main definition,
 * and one left off cards is still looked up in but never on a card.
 */
enum class DictionaryKind(val code: String, val label: String) {
    NONE("", "On cards"),
    MONOLINGUAL("mono", "Monolingual"),
    BILINGUAL("bi", "Bilingual"),
    OFF("off", "Not on cards"),
    ;

    companion object {
        fun of(code: String?): DictionaryKind = entries.firstOrNull { it.code == code } ?: NONE

        /**
         * A dictionary's kind before anyone has set one: the starter set's JMdict and Jitendex are
         * bilingual (Japanese to English); any other is none.
         */
        fun defaultFor(title: String): DictionaryKind {
            val t = title.trim().lowercase()
            return if (t.startsWith("jitendex") || (t.startsWith("jmdict") && !t.startsWith("jmnedict"))) BILINGUAL else NONE
        }
    }
}

/** A card's definition split as the dictionaries' kinds say. */
data class CardDefinition(
    /** MainDefinition: every sense, or with kinds set, the first monolingual dictionary's and the first bilingual one's. */
    val main: List<String>,
    /** Glossary: with kinds set, the senses of every other dictionary; without, null (the same as [main]). */
    val rest: List<String>?,
    /** Yomitan's {monolingual-dictionary} and {bilingual-dictionary}: the first such dictionary's senses. */
    val monolingual: List<String>,
    val bilingual: List<String>,
) {
    companion object {
        fun of(content: CardContent): CardDefinition {
            val all = content.dictionaries
            if (all.isEmpty()) return CardDefinition(content.senses, null, emptyList(), emptyList())
            val shown = all.filter { DictionaryKind.of(it.kind) != DictionaryKind.OFF && it.senses.isNotEmpty() }
            val mono = shown.firstOrNull { DictionaryKind.of(it.kind) == DictionaryKind.MONOLINGUAL }
            val bi = shown.firstOrNull { DictionaryKind.of(it.kind) == DictionaryKind.BILINGUAL }
            if (mono == null && bi == null) {
                // Nothing marked has the word: every sense, as before, less the dictionaries left off.
                return CardDefinition(shown.flatMap { it.senses }, null, emptyList(), emptyList())
            }
            val picked = listOfNotNull(mono, bi)
            return CardDefinition(
                main = picked.flatMap { it.senses },
                rest = shown.filter { it !in picked }.flatMap { it.senses },
                monolingual = mono?.senses.orEmpty(),
                bilingual = bi?.senses.orEmpty(),
            )
        }
    }
}
