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
    /** Who a name belongs to: a game's cast from VNDB, JMnedict. Kept out of the definition, in a place of its own. */
    NAMES("names", "Names"),
    OFF("off", "Not on cards"),
    ;

    companion object {
        fun of(code: String?): DictionaryKind = entries.firstOrNull { it.code == code } ?: NONE

        /**
         * A dictionary's kind before anyone has set one: the starter set's JMdict and Jitendex are
         * bilingual (Japanese to English), JMnedict is names; any other is none.
         */
        fun defaultFor(title: String): DictionaryKind {
            val t = title.trim().lowercase()
            return when {
                t.startsWith("jmnedict") -> NAMES
                t.startsWith("jitendex") || t.startsWith("jmdict") -> BILINGUAL
                else -> NONE
            }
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
    /**
     * {name-glossary}: what the names dictionaries say of the word, apart from its meaning. Empty when they are all
     * there is, as for a character's name: the definition is then theirs.
     */
    val names: List<String> = emptyList(),
) {
    companion object {
        fun of(content: CardContent): CardDefinition {
            val split = unpicked(content)
            if (content.selected.isEmpty()) return split
            // What was picked is the definition, and the glossary has the whole entry: the names stay where they were.
            val whole = if (content.dictionaries.isEmpty()) content.senses
            else content.dictionaries.filter { DictionaryKind.of(it.kind).let { k -> k != DictionaryKind.OFF && k != DictionaryKind.NAMES } }.flatMap { it.senses }
            return split.copy(main = content.selected, rest = whole.ifEmpty { split.main }, names = if (whole.isEmpty()) emptyList() else split.names)
        }

        private fun unpicked(content: CardContent): CardDefinition {
            val all = content.dictionaries
            if (all.isEmpty()) return CardDefinition(content.senses, null, emptyList(), emptyList())
            val kept = all.filter { DictionaryKind.of(it.kind) != DictionaryKind.OFF && it.senses.isNotEmpty() }
            val naming = kept.filter { DictionaryKind.of(it.kind) == DictionaryKind.NAMES }
            // A word only the names dictionaries know is a name: they are its definition.
            if (naming.size == kept.size) return CardDefinition(kept.flatMap { it.senses }, null, emptyList(), emptyList())
            val names = naming.flatMap { it.senses }
            val shown = kept - naming.toSet()
            val mono = shown.firstOrNull { DictionaryKind.of(it.kind) == DictionaryKind.MONOLINGUAL }
            val bi = shown.firstOrNull { DictionaryKind.of(it.kind) == DictionaryKind.BILINGUAL }
            if (mono == null && bi == null) {
                // Nothing marked has the word: every sense, as before, less the dictionaries left off.
                return CardDefinition(shown.flatMap { it.senses }, null, emptyList(), emptyList(), names)
            }
            val picked = listOfNotNull(mono, bi)
            return CardDefinition(
                main = picked.flatMap { it.senses },
                rest = shown.filter { it !in picked }.flatMap { it.senses },
                monolingual = mono?.senses.orEmpty(),
                bilingual = bi?.senses.orEmpty(),
                names = names,
            )
        }
    }
}
