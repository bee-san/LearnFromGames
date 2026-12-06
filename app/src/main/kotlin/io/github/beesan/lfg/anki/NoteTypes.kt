// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.anki

import io.github.beesan.lfg.core.Sentence
import kotlinx.serialization.Serializable

/** What a card is made of, before it is poured into some note type's fields. */
@Serializable
data class CardContent(
    val expression: String,
    val reading: String,
    val sentence: String,
    /** The UTF-16 range of the looked-up word in [sentence]. */
    val spanStart: Int,
    val spanEnd: Int,
    /** Each sense as plain text. */
    val senses: List<String>,
    val gameName: String,
    /** Path of the frame the line was read from, if there is one. */
    val picturePath: String? = null,
    /** When the line began to appear on screen, if it was read from a game just now: where its sound starts. */
    val lineStartMs: Long? = null,
    /** Where the word's pitch drops, one per accent the pitch dictionaries give. */
    val pitchPositions: List<Int> = emptyList(),
    /** Each accent's category as Yomitan names it (heiban, atamadaka, nakadaka, odaka, kifuku), in the same order, once each. */
    val pitchCategories: List<String> = emptyList(),
    /** The word's frequency rank, averaged over the frequency dictionaries, for sorting. */
    val frequencyRank: Int? = null,
    /** Read from an ordinary app, not a game: no sentence audio and no moving picture. */
    val fromApp: Boolean = false,
    /** A kanji mined from a word's headword rather than the word: tagged Kanji, and with no word audio. */
    val kanji: Boolean = false,
    /** Each dictionary's senses, in lookup order, with its kind ([DictionaryKind]); empty for a card made before, or a kanji's. */
    val dictionaries: List<DictionarySenses> = emptyList(),
    /** Senses picked in the entry before the card was made: its main definition, with the whole entry in the glossary. */
    val selected: List<String> = emptyList(),
    /** The note type and deck the card went to, once it has: a later change of picture or explanation fills its fields, not another type's. */
    val sentTo: AnkiTarget? = null,
)

enum class Family { SENREN, LAPIS, KIKU, OWN, CUSTOM }

/** Each piece of information LFG can write into a field on an Anki note. */
enum class Slot(val label: String, val detail: String) {
    EXPRESSION("Word", "The looked-up word"),
    READING("Reading", "Kana or phonetic reading"),
    FURIGANA("Word with furigana", "Word[reading] format"),
    DEFINITION("Main definition", "Short definition"),
    GLOSSARY("Glossary", "Full definition list"),
    MONOLINGUAL("Monolingual dictionary", "First monolingual entry"),
    BILINGUAL("Bilingual dictionary", "First bilingual entry"),
    NAMES("Names dictionary", "Who a name belongs to"),
    SENTENCE("Sentence", "Game line with word highlighted"),
    TRANSLATION("Sentence translation", "The line in your language"),
    PICTURE("Picture", "Screenshot or animated AVIF"),
    AUDIO("Sentence audio", "Game voice or spoken line"),
    WORD_AUDIO("Word audio", "Pronunciation from word audio DB"),
    PITCH("Pitch accent", "Pitch drop numbers"),
    PITCH_CATEGORIES("Pitch category", "Heiban, odaka and so on"),
    FREQUENCY("Frequency", "Average frequency rank"),
    MISC("Misc info", "Game name and AI explanation"),
}

/**
 * Finding where cards go without asking, after Hachidori's anki-setup.js and
 * the field tables in its anki-templates.js (reviewed there against Kiku
 * 2.1.0, Lapis 1.7.0 and Senren 5.1.0), plus custom note types and user field mappings.
 */
object NoteTypes {
    // The family name must lead the model name and end at a word boundary:
    // "Kiku v2" and "Lapis 1.4" match, "Kikuchi" and "My Kiku" do not.
    private val FAMILY = Regex("^(senren|lapis|kiku)(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)

    fun family(modelName: String): Family? =
        FAMILY.find(modelName.trim())?.let { Family.valueOf(it.groupValues[1].uppercase()) }

    /** The note type the app creates when nothing suitable exists. Lapis's field names, so Hachidori and desktop GameSentenceMiner can fill the same cards. */
    const val OWN_MODEL = "LFG"
    const val OWN_DECK = "LFG"
    val OWN_FIELDS = listOf(
        "Expression", "ExpressionReading", "MainDefinition", "Sentence", "Picture", "SentenceAudio", "Glossary", "MiscInfo",
        "SentenceTranslation",
    )

    /** What makes a note type called LFG the app's own: the fields it had before SentenceTranslation, so an older one is still used, not made again. */
    val OWN_CORE = OWN_FIELDS - "SentenceTranslation"

    private val KIKU_LAPIS = mapOf(
        "Expression" to Slot.EXPRESSION, "ExpressionReading" to Slot.READING, "ExpressionFurigana" to Slot.FURIGANA,
        "MainDefinition" to Slot.DEFINITION, "Glossary" to Slot.GLOSSARY, "Sentence" to Slot.SENTENCE,
        "Picture" to Slot.PICTURE, "SentenceAudio" to Slot.AUDIO, "ExpressionAudio" to Slot.WORD_AUDIO,
        "PitchPosition" to Slot.PITCH, "PitchCategories" to Slot.PITCH_CATEGORIES, "FreqSort" to Slot.FREQUENCY, "MiscInfo" to Slot.MISC,
        "SentenceTranslation" to Slot.TRANSLATION,
    )

    // Senren's names are matched without case or punctuation, as Hachidori's fieldKey does.
    private val SENREN = mapOf(
        "word" to Slot.EXPRESSION, "reading" to Slot.READING, "definition" to Slot.DEFINITION,
        "glossary" to Slot.GLOSSARY, "sentence" to Slot.SENTENCE, "picture" to Slot.PICTURE, "sentenceaudio" to Slot.AUDIO,
        "wordaudio" to Slot.WORD_AUDIO, "pitchpositions" to Slot.PITCH, "pitchcategories" to Slot.PITCH_CATEGORIES, "freqsort" to Slot.FREQUENCY, "miscinfo" to Slot.MISC,
        "sentencetranslation" to Slot.TRANSLATION,
    )

    /** Common field names on custom note types, checked case-insensitively without punctuation. */
    private val GUESSES: List<Pair<Slot, List<String>>> = listOf(
        Slot.EXPRESSION to listOf("expression", "word", "vocab", "vocabulary", "targetword", "term", "kanji", "front"),
        Slot.READING to listOf("expressionreading", "reading", "kana", "pronunciation", "wordreading"),
        Slot.FURIGANA to listOf("expressionfurigana", "wordfurigana", "furigana"),
        Slot.DEFINITION to listOf("maindefinition", "definition", "meaning", "primarydefinition", "back"),
        Slot.GLOSSARY to listOf("glossary", "fullglossary", "definitions"),
        Slot.MONOLINGUAL to listOf("monolingualdictionary", "monolingual", "monolingualdefinition"),
        Slot.BILINGUAL to listOf("bilingualdictionary", "bilingual", "bilingualdefinition"),
        Slot.NAMES to listOf("nameglossary", "namesdictionary", "namedictionary", "names", "character"),
        Slot.SENTENCE to listOf("sentence", "example", "examplesentence", "context"),
        Slot.TRANSLATION to listOf("sentencetranslation", "translation", "sentencemeaning", "sentenceenglish", "englishsentence"),
        Slot.PICTURE to listOf("picture", "image", "screenshot", "img", "snapshot"),
        Slot.AUDIO to listOf("sentenceaudio", "audio", "contextaudio", "voice"),
        Slot.WORD_AUDIO to listOf("expressionaudio", "wordaudio", "vocabAudio".lowercase(), "pronunciationaudio"),
        Slot.PITCH to listOf("pitchposition", "pitchpositions", "pitch", "pitchaccent", "accent"),
        Slot.PITCH_CATEGORIES to listOf("pitchcategories", "pitchcategory", "pitchaccentcategories", "accentcategory"),
        Slot.FREQUENCY to listOf("freqsort", "frequency", "freq", "frequencyrank"),
        Slot.MISC to listOf("miscinfo", "misc", "notes", "source", "game", "extra"),
    )

    private fun fieldKey(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

    private fun slotOf(family: Family, field: String): Slot? = when (family) {
        Family.SENREN -> SENREN[fieldKey(field)]
        Family.LAPIS, Family.KIKU, Family.OWN -> KIKU_LAPIS[field]
        Family.CUSTOM -> null
    }

    /**
     * Default slot-to-field mapping (`Slot.name -> fieldName`) for a note type.
     * Known families use their standard fields (leaving Glossary unmapped when MainDefinition exists);
     * custom note types match common field names and fall back to the first field for Word if needed.
     */
    fun defaultMapping(family: Family, fields: List<String>): Map<String, String> {
        if (family != Family.CUSTOM) {
            val out = LinkedHashMap<String, String>()
            val hasDef = fields.any { slotOf(family, it) == Slot.DEFINITION }
            for (field in fields) {
                val slot = slotOf(family, field) ?: continue
                if (slot == Slot.GLOSSARY && hasDef) continue
                out.putIfAbsent(slot.name, field)
            }
            return out
        }
        val byKey = fields.associateBy(::fieldKey)
        val used = HashSet<String>()
        val out = LinkedHashMap<String, String>()
        for ((slot, names) in GUESSES) {
            // Avoid double-filling Glossary if MainDefinition was already guessed.
            if (slot == Slot.GLOSSARY && Slot.DEFINITION.name in out) continue
            val match = names.firstNotNullOfOrNull { byKey[it] }?.takeIf { it !in used }
            if (match != null) {
                out[slot.name] = match
                used += match
            }
        }
        if (Slot.EXPRESSION.name !in out && fields.isNotEmpty() && fields[0] !in used) {
            out[Slot.EXPRESSION.name] = fields[0]
        }
        return out
    }

    /** Effective `Slot -> fieldName` mapping, keeping only fields that exist on the note type. */
    fun effectiveMapping(family: Family, fields: List<String>, custom: Map<String, String>): Map<Slot, String> {
        val valid = fields.toSet()
        if (custom.isNotEmpty() || family == Family.CUSTOM) {
            val out = LinkedHashMap<Slot, String>()
            for ((k, v) in custom) {
                val slot = runCatching { Slot.valueOf(k) }.getOrNull() ?: continue
                if (v in valid) out[slot] = v
            }
            return out
        }
        val out = LinkedHashMap<Slot, String>()
        for (field in fields) {
            val slot = slotOf(family, field) ?: continue
            out.putIfAbsent(slot, field)
        }
        return out
    }

    /**
     * A note type that only shares a family's name maps fewer than the core a
     * mined card needs: the expression, its reading, the sentence and a
     * definition body.
     */
    fun coreMapped(family: Family, fields: List<String>): Boolean {
        val slots = fields.mapNotNull { slotOf(family, it) }.toSet()
        return Slot.EXPRESSION in slots && Slot.READING in slots && Slot.SENTENCE in slots &&
            (Slot.DEFINITION in slots || Slot.GLOSSARY in slots)
    }

    data class Candidate(val id: Long, val name: String, val fields: List<String>, val noteCount: Int)

    data class Choice(val candidate: Candidate, val family: Family)

    /**
     * The supported note type holding the most notes. Hachidori stops and asks
     * when two tie or none has notes; this app never asks, so a tie goes to the
     * older note type (the lower id) and an unused one is still used.
     */
    fun choose(candidates: List<Candidate>): Choice? =
        candidates.mapNotNull { c ->
            val family = family(c.name) ?: return@mapNotNull null
            if (coreMapped(family, c.fields)) Choice(c, family) else null
        }.sortedWith(compareByDescending<Choice> { it.candidate.noteCount }.thenBy { it.candidate.id }).firstOrNull()

    /** The value of every field of the note type, in its own order. Unmapped fields stay empty. */
    fun fill(
        family: Family, fields: List<String>, content: CardContent, pictureHtml: String = "", wordAudio: String = "",
        /** The line's explanation and what was asked about it, as HTML; empty for none. */
        explained: String = "",
        /** The line's translation as plain text; empty while there is none yet. */
        translation: String = "",
        /** Optional `Slot.name -> fieldName` override; when empty on a built-in family, uses that family's standard fields. */
        mapping: Map<String, String> = emptyMap(),
        /** Fields given one dictionary each (`fieldName -> dictionary title`): Yomitan's {single-glossary-…}. */
        dictionaryFields: Map<String, String> = emptyMap(),
    ): Array<String> {
        val bySlot = fillSlots(family, fields, content, pictureHtml, wordAudio, explained, translation, mapping)
        if (dictionaryFields.isEmpty()) return bySlot
        return fields.mapIndexed { i, field ->
            val title = dictionaryFields[field] ?: return@mapIndexed bySlot[i]
            // That dictionary's entry alone, and nothing when it has none: whatever it is marked on cards.
            definitionHtml(content.dictionaries.filter { it.dictionary == title }.flatMap { it.senses })
        }.toTypedArray()
    }

    private fun fillSlots(
        family: Family, fields: List<String>, content: CardContent, pictureHtml: String, wordAudio: String,
        explained: String, translation: String, mapping: Map<String, String>,
    ): Array<String> {
        val split = CardDefinition.of(content)
        val definition = definitionHtml(split.main)
        // Without a field of their own, a name's entries end the glossary, set apart.
        val namesHaveAField = (mapping.isNotEmpty() || family == Family.CUSTOM) && effectiveMapping(family, fields, mapping)[Slot.NAMES] != null
        fun valueFor(slot: Slot, skipGlossary: Boolean): String = when (slot) {
            Slot.EXPRESSION -> Sentence.escapeHtml(content.expression)
            Slot.READING -> Sentence.escapeHtml(content.reading)
            Slot.FURIGANA -> Sentence.escapeHtml(Sentence.furiganaPlain(content.expression, content.reading))
            Slot.DEFINITION -> definition
            // With dictionaries marked, the main definition is theirs and the glossary the rest: both are filled.
            Slot.GLOSSARY -> listOf(
                when {
                    split.rest != null -> definitionHtml(split.rest)
                    skipGlossary -> ""
                    else -> definition
                },
                if (namesHaveAField) "" else namesHtml(split.names),
            ).filter { it.isNotEmpty() }.joinToString("<br>")
            Slot.MONOLINGUAL -> definitionHtml(split.monolingual)
            Slot.BILINGUAL -> definitionHtml(split.bilingual)
            Slot.NAMES -> namesHtml(split.names)
            Slot.SENTENCE -> if (family == Family.SENREN) {
                "<span class=\"group\">" + Sentence.mark(
                    content.sentence, content.spanStart, content.spanEnd, "<span class=\"highlight\">", "</span>",
                ) + "</span>"
            } else {
                Sentence.mark(content.sentence, content.spanStart, content.spanEnd)
            }
            Slot.TRANSLATION -> Sentence.escapeHtml(translation)
            Slot.PICTURE -> pictureHtml
            // Sound arrives after the card: it is cut when the next line appears.
            Slot.AUDIO -> ""
            Slot.WORD_AUDIO -> wordAudio
            // Yomitan's {pitch-accent-positions}: one number alone, several as a list.
            Slot.PITCH -> when (content.pitchPositions.size) {
                0 -> ""
                1 -> content.pitchPositions[0].toString()
                else -> content.pitchPositions.joinToString("", "<ol>", "</ol>") { "<li>$it</li>" }
            }
            // Yomitan's {pitch-accent-categories}, which Kiku's PitchCategories reads: comma-separated.
            Slot.PITCH_CATEGORIES -> content.pitchCategories.distinct().joinToString(",")
            Slot.FREQUENCY -> content.frequencyRank?.toString() ?: ""
            Slot.MISC -> misc(content.gameName, explained)
        }
        if (mapping.isNotEmpty() || family == Family.CUSTOM) {
            val active = effectiveMapping(family, fields, mapping)
            val byField = HashMap<String, MutableList<Slot>>()
            for (slot in Slot.entries) {
                val field = active[slot] ?: continue
                byField.getOrPut(field) { ArrayList() } += slot
            }
            return fields.map { field ->
                val slots = byField[field] ?: return@map ""
                slots.map { valueFor(it, skipGlossary = false) }.filter { it.isNotEmpty() }.joinToString("<br>")
            }.toTypedArray()
        }
        val lookupFamily = if (family == Family.OWN) Family.LAPIS else family
        val hasDefinitionField = fields.any { slotOf(lookupFamily, it) == Slot.DEFINITION }
        return fields.map { field ->
            val slot = slotOf(lookupFamily, field) ?: return@map ""
            valueFor(slot, skipGlossary = hasDefinitionField)
        }.toTypedArray()
    }

    /** Between the game's name and the explanation in the field that holds both. */
    const val MISC_BREAK = "<br><br>"

    /** The game's name, and under it the line's explanation and what was asked about it ([explained], HTML) when there is one. */
    fun misc(gameName: String, explained: String): String =
        Sentence.escapeHtml(gameName) + if (explained.isEmpty()) "" else MISC_BREAK + explained

    private fun slotIndex(family: Family, fields: List<String>, mapping: Map<String, String>, slot: Slot): Int? {
        val field = effectiveMapping(family, fields, mapping)[slot] ?: return null
        return fields.indexOf(field).takeIf { it >= 0 }
    }

    /** True when another slot is mapped to the same field as [slot] (e.g. Picture + Audio both on Back). */
    fun slotSharesField(family: Family, fields: List<String>, mapping: Map<String, String>, slot: Slot): Boolean {
        val active = effectiveMapping(family, fields, mapping)
        val field = active[slot] ?: return false
        return active.count { it.value == field } > 1
    }

    /**
     * Which fields of the note type a card takes from a line it is given in place of the one it had
     * ([CardMaker.update]), by their places: the sentence's, its translation's, its voice's and the game's; the
     * picture's when the line has one ([picture]), so a card keeps the picture it has rather than lose it; the
     * main definition's when meanings were picked for it ([definition]). The rest are the word's and stay as they
     * are, with whatever was written there by hand; so does a field given one dictionary ([dictionaryFields]).
     * A field a mapping gives several things (the sentence and the definition both on Back) is taken whole.
     */
    fun lineFields(
        family: Family, fields: List<String>, mapping: Map<String, String> = emptyMap(), dictionaryFields: Map<String, String> = emptyMap(),
        picture: Boolean = true, definition: Boolean = false,
    ): List<Int> {
        val slots = listOfNotNull(Slot.SENTENCE, Slot.TRANSLATION, Slot.AUDIO, Slot.MISC, Slot.PICTURE.takeIf { picture }, Slot.DEFINITION.takeIf { definition })
        val active = effectiveMapping(family, fields, mapping)
        return slots.mapNotNull { active[it] }.filter { it !in dictionaryFields }.map { fields.indexOf(it) }.filter { it >= 0 }.distinct().sorted()
    }

    /**
     * A note's tags once it quotes a line of [gameName]: that game's tag in place of the game's it had, and the
     * app's own, which a note made elsewhere now carries too. Every other tag stays.
     */
    fun tagsAfter(tags: Set<String>, gameName: String): Set<String> =
        tags.filterNotTo(LinkedHashSet()) { it.startsWith("Game::", ignoreCase = true) || it.equals("Game", ignoreCase = true) } + OWN_TAG + gameTag(gameName)

    /** The tag of every card the app makes or gives a line. */
    const val OWN_TAG = "LFG"

    /** Which field of the note type takes the game's name and the explanation, if it has one. */
    fun miscField(family: Family, fields: List<String>, mapping: Map<String, String> = emptyMap()): Int? =
        slotIndex(family, fields, mapping, Slot.MISC)

    /** Which field of the note type takes the line's translation, if it has one of its own. */
    fun translationField(family: Family, fields: List<String>, mapping: Map<String, String> = emptyMap()): Int? =
        slotIndex(family, fields, mapping, Slot.TRANSLATION)?.takeUnless { slotSharesField(family, fields, mapping, Slot.TRANSLATION) }

    /** Whether the note type has a field for the word's own sound. */
    fun hasWordAudioField(family: Family, fields: List<String>, mapping: Map<String, String> = emptyMap()): Boolean =
        slotIndex(family, fields, mapping, Slot.WORD_AUDIO) != null

    /** Which field of the note type takes the word's own sound, if it has one. */
    fun wordAudioField(family: Family, fields: List<String>, mapping: Map<String, String> = emptyMap()): Int? =
        slotIndex(family, fields, mapping, Slot.WORD_AUDIO)

    /** Which field of the note type takes the picture, if it has one. */
    fun pictureField(family: Family, fields: List<String>, mapping: Map<String, String> = emptyMap()): Int? =
        slotIndex(family, fields, mapping, Slot.PICTURE)

    /** Which field of the note type takes the sentence's sound, if it has one. */
    fun audioField(family: Family, fields: List<String>, mapping: Map<String, String> = emptyMap()): Int? =
        slotIndex(family, fields, mapping, Slot.AUDIO)

    /** The names dictionaries' entry, marked so a card's style can set it apart. */
    fun namesHtml(senses: List<String>): String = if (senses.isEmpty()) "" else "<div class=\"names\">${definitionHtml(senses)}</div>"

    fun definitionHtml(senses: List<String>): String = when (senses.size) {
        0 -> ""
        1 -> Sentence.escapeHtml(senses[0])
        else -> senses.joinToString("", "<ol>", "</ol>") { "<li>${Sentence.escapeHtml(it)}</li>" }
    }

    /** `Game::name`, GameSentenceMiner's tag. Anki tags cannot hold spaces. */
    fun gameTag(gameName: String): String {
        val name = gameName.trim().replace(Regex("[\\s\"]+"), "_").replace("::", "_")
        return if (name.isEmpty()) "Game" else "Game::$name"
    }

    const val OWN_FRONT = """<div class="word" lang="ja">{{Expression}}</div>
<div class="sentence" lang="ja">{{Sentence}}</div>"""

    const val OWN_BACK = """<div class="word" lang="ja">{{Expression}}</div>
<div class="reading" lang="ja">{{ExpressionReading}}</div>
<hr id="answer">
<div class="sentence" lang="ja">{{Sentence}}</div>
{{#SentenceTranslation}}<div class="translation">{{SentenceTranslation}}</div>{{/SentenceTranslation}}
<div class="definition">{{MainDefinition}}</div>
{{#Glossary}}<div class="definition">{{Glossary}}</div>{{/Glossary}}
{{#SentenceAudio}}<div>{{SentenceAudio}}</div>{{/SentenceAudio}}
<div class="picture">{{Picture}}</div>
<div class="misc">{{MiscInfo}}</div>"""

    const val OWN_CSS = """.card { font-family: "Noto Sans CJK JP", "Noto Sans JP", sans-serif; text-align: center;
  background: #22232c; color: #e8e5eb; font-size: 18px; line-height: 1.6; }
.word { font-size: 44px; font-weight: 650; line-height: 1.2; }
.reading { color: #aaa8b2; }
.sentence b { color: #b1a5ee; }
.translation { color: #aaa8b2; font-size: 15px; }
.definition { text-align: left; display: inline-block; max-width: 34em; }
.picture img { max-width: 100%; max-height: 50vh; }
.misc { color: #aaa8b2; font-size: 12px; text-align: left; display: inline-block; max-width: 44em; }
hr { border: 0; border-top: 1px solid #454653; }"""
}
