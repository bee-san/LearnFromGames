// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ask

import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.core.Language
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.data.LineDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * A line's translation, by the model Settings picked, with the lines read
 * before it in the same game as context (GameSentenceMiner sends about ten).
 * A translation is kept on its line, so asking again costs nothing until
 * "Translate again". A line that comes back in the same game (はい, a menu's
 * prompt) takes the translation it had, at no cost either; another game's
 * is never taken, since the same words can mean something else there.
 *
 * With no internet the line is translated on the device instead, by [offline] where there is
 * one and its models are here, and kept the same way. Each translation the model does make
 * is a sign there is internet, so the first between two languages fetches their models.
 * With no key at all, every line is translated on the device ([Prefs.translateReady]).
 */
class Translator(
    private val lines: LineDao,
    private val offline: OfflineTranslator? = null,
    private val prefs: () -> Prefs,
    /** The characters the lines name, for the prompt. */
    private val extra: PromptContext = PromptContext.None,
    /** Asks the model. */
    private val ask: suspend (key: String, model: String, system: String, prompt: String, onText: ((String) -> Unit)?) -> String = OpenRouter::ask,
    /** A line has a new translation; it had [before] (null for none): its cards take the new one. */
    private val onTranslated: suspend (lineId: String, before: String?) -> Unit = { _, _ -> },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The languages whose models have been asked for since the app started, as `ja>English`. */
    private val prepared: MutableSet<String> = ConcurrentHashMap.newKeySet<String>()

    /**
     * The line's translation: the one its text already has in this game, else by the model, or on the device with no key.
     * [again] asks afresh whatever there is, as for a line that has one. [onText] has the model's as it is written;
     * the others come whole. Throws [OpenRouter.Failure] with a message to show.
     */
    suspend fun translate(line: GameLine, again: Boolean = !line.translation.isNullOrBlank(), onText: ((String) -> Unit)? = null): String {
        val p = prefs()
        if (!again) reuse(line, p)?.let { return it }
        // The language the line was read as, which the one being learnt now may not be.
        val language = Language.orJapanese(line.language)
        if (!p.aiReady) return onDevice(line, language, p).also { keep(line, it, p) }
        val before = if (p.translateContext > 0) lines.before(line.gameId, line.timestamp, p.translateContext, line.id).reversed() else emptyList()
        val text = try {
            ask(
                p.openRouterKey, p.model, system(p.translateInto, language), fullPrompt(extra, line, before.map { it.lineText }, language),
                onText,
            ).also { prepareOffline(language, p) }
        } catch (e: OpenRouter.Failure) {
            // Only for want of internet: a refused key or an empty account is said as it is.
            // It is marked as Google's, which its terms ask for, and which says it is not the model Settings picked.
            (if (e.offline) offline?.translate(line.lineText, language, p.translateInto) else null)?.let { "$it $OFFLINE_MARK" } ?: throw e
        }
        keep(line, text, p)
        return text
    }

    /**
     * The translation a line of the same text already has in this game, in the language Settings has now, kept on [line]
     * too; null for none. With a key, one made on the device is not taken: the model's is better.
     */
    private suspend fun reuse(line: GameLine, p: Prefs): String? =
        lines.translationOf(line.gameId, line.lineText, line.language, p.translateInto.trim(), without = OFFLINE_MARK.takeIf { p.aiReady })
            ?.also { keep(line, it, p) }

    /**
     * [line] translated on the device, for want of a key. Its models are fetched first when they are missing, waiting
     * [WAIT_MS] at most; they go on arriving after. Throws [OpenRouter.Failure] when it cannot be done.
     */
    private suspend fun onDevice(line: GameLine, language: Language, p: Prefs): String {
        val offline = offline ?: throw OpenRouter.Failure(NEEDS_KEY)
        if (offline.code(language) == null || offline.code(p.translateInto) == null) {
            throw OpenRouter.Failure("${language.title} can't be translated on this device. Add an OpenRouter key in Settings › Translation.")
        }
        if (!offline.ready(language, p.translateInto)) {
            val came = withTimeoutOrNull(WAIT_MS) { offline.prepare(language, p.translateInto, p.wifiOnly) }
            if (came != true) {
                throw OpenRouter.Failure(
                    "Getting Google Translate's offline files for ${language.title}" + (if (p.wifiOnly) " (on Wi-Fi only)" else "") + ". Try again in a minute.",
                )
            }
        }
        val text = offline.translate(line.lineText, language, p.translateInto) ?: throw OpenRouter.Failure("Google Translate couldn't translate this line. Try again.")
        return "$text $OFFLINE_MARK"
    }

    private suspend fun keep(line: GameLine, text: String, p: Prefs) {
        lines.setTranslation(line.id, line.lineText, text, p.translateInto.trim())
        onTranslated(line.id, line.translation)
    }

    /**
     * The line's translation for a card's SentenceTranslation field, made now if neither it nor the same text elsewhere
     * in the game has one: by the model when there is a key, else on the device, fetching its models first when they are
     * missing (which waits for a network, and for Wi-Fi when downloads are Wi-Fi only). Null only when the device has no
     * model for the language.
     */
    suspend fun forCard(line: GameLine): String? {
        line.translation?.takeIf { it.isNotBlank() }?.let { return it }
        val p = prefs()
        reuse(line, p)?.let { return it }
        if (p.aiReady) {
            try {
                return translate(line)
            } catch (e: OpenRouter.Failure) {
                android.util.Log.w("LfgTranslator", "a card's translation fell back to the device: ${e.message}")
            }
        }
        // Waits for the models as long as it takes: nobody is looking at a spinner.
        val offline = offline ?: return null
        val language = Language.orJapanese(line.language)
        if (!offline.ready(language, p.translateInto) && !offline.prepare(language, p.translateInto, p.wifiOnly)) return null
        val text = offline.translate(line.lineText, language, p.translateInto)?.let { "$it $OFFLINE_MARK" } ?: return null
        keep(line, text, p)
        return text
    }

    /**
     * The language being learnt has its models for translating with no internet fetched now, while there is some:
     * asked as the app starts and when the language or the key changes, so the first line read offline can be translated.
     */
    fun prepareOffline() = prefs().let { p ->
        // Without a key only for "Every line": others fetch them at their first translation, 30 to 50 MB not everyone wants.
        if ((p.aiReady || p.translate == Prefs.TRANSLATE_EVERY) && p.language.isNotEmpty()) prepareOffline(p.learning, p)
    }

    /** Fetches the models for translating [language] with no internet, behind the reading, once for each two languages. */
    private fun prepareOffline(language: Language, p: Prefs) {
        val offline = offline ?: return
        // Asked again when Wi-Fi only changes, and after a try that failed.
        val key = "${language.tag}>${p.translateInto}>${p.wifiOnly}"
        if (!prepared.add(key)) return
        scope.launch {
            if (!offline.prepare(language, p.translateInto, p.wifiOnly)) prepared.remove(key)
        }
    }

    companion object {
        /** After a translation made on the device. */
        const val OFFLINE_MARK = "(Google Translate, offline)"

        const val NEEDS_KEY = "Add an OpenRouter key in Settings › Translation."

        /** Longest a translation asked for by hand waits for the device's models to arrive. */
        const val WAIT_MS = 45_000L

        fun system(into: String, language: Language = Language.JAPANESE) =
            "You translate lines of ${language.games} into $into for someone learning ${language.title}. Keep the tone and who is " +
                "speaking. Answer with the translation alone: no notes, no quotation marks${if (language.japanese) ", no romaji" else ""}."

        /**
         * [prompt], then the characters the lines name and the line's words with their dictionary readings (Japanese and
         * Chinese only), as Explain and the wheel's questions are told: names and rare kanji come out right.
         */
        suspend fun fullPrompt(extra: PromptContext, line: GameLine, before: List<String>, language: Language): String =
            prompt(line.gameName, before, line.lineText, language) + extra.cast(line.gameId, before + line.lineText) + extra.words(line)

        /** The line to translate, after the lines before it, which are context and are not translated. */
        fun prompt(game: String, before: List<String>, line: String, language: Language = Language.JAPANESE): String = buildString {
            append("A line from ").append(game.ifBlank { language.aGame }).append('.')
            if (before.isNotEmpty()) {
                append(" The lines just before it, oldest first, are for context only; don't translate them:\n<before>\n")
                before.forEach { append(it.replace('\n', ' ')).append('\n') }
                append("</before>")
            }
            append("\n\nTranslate this line:\n<line>\n").append(line).append("\n</line>")
        }
    }
}

/**
 * How every prompt here names a game in the language being learnt: "a Japanese
 * game" as it always was, else "a game in Spanish", since the game may be from
 * anywhere and "a English game" would not read.
 */
internal val Language.aGame: String get() = if (japanese) "a Japanese game" else "a game in $title"

/** [aGame] for more than one: "Japanese games", "games in Spanish". */
internal val Language.games: String get() = if (japanese) "Japanese games" else "games in $title"
