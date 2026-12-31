// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ask

import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.ask.OpenRouter.text
import io.github.beesan.lfg.core.Language
import io.github.beesan.lfg.core.ReadingStats
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.data.LineDao
import io.github.beesan.lfg.data.RecapDao
import io.github.beesan.lfg.data.RecapRow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** A part of the story: what happens in it, and the days it covers. */
@Serializable
data class Arc(val title: String = "", val from: String = "", val to: String = "", val summary: String = "")

/** A line to look back at, with what is happening at it, and its picture when one is kept. */
@Serializable
data class Moment(val lineId: String = "", val text: String = "", val picture: String? = null, val caption: String = "")

/** A game's story so far in its arcs, the last session, and the moments to look back at. */
@Serializable
data class Recap(val arcs: List<Arc> = emptyList(), val last: String = "", val moments: List<Moment> = emptyList())

/**
 * "The story so far" for a game, after Telly's "Previously on" (bee-san/Telly,
 * src-tauri/src/ask.rs): the story in at most five arcs, the last session,
 * and a few moments, from only what has been read, so nothing ahead is
 * spoiled. Each recap carries on from the one kept before it, so only the
 * lines read since are sent; a long history goes in pieces of [CHUNK] lines,
 * oldest first, each carrying on from the last, so no line is left out.
 */
class Recapper(
    private val lines: LineDao,
    private val recaps: RecapDao,
    private val prefs: () -> Prefs,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** The characters the lines name, for the prompt. */
    private val extra: PromptContext = PromptContext.None,
    /** Asks the model: [OpenRouter.request], but in tests. */
    private val request: suspend (key: String, body: String, onText: ((String) -> Unit)?, service: AiAddress) -> String = OpenRouter::request,
) {

    /** The recaps being written, one at a time for each game: one asked for meanwhile waits, then finds nothing new to send. */
    private val writing = ConcurrentHashMap<String, Mutex>()

    /**
     * The recap of [gameId] up to its newest line: the kept one when nothing has been read since. The model writes it as
     * JSON, which is nothing to show half written: whoever waits for it is told that it is being written.
     */
    suspend fun write(gameId: String, gameName: String): RecapRow = writing.computeIfAbsent(gameId) { Mutex() }.withLock {
        val p = prefs()
        var row = recaps.latest(gameId)
        val all = lines.ofGame(gameId)
        // Where the piece being sent starts in all the game's lines.
        var at = row?.let { start(all, it, lines.byId(it.lastLineId)) } ?: 0
        val fresh = all.drop(at)
        if (fresh.isEmpty()) return@withLock row ?: throw OpenRouter.Failure("Nothing has been read in this game yet.")
        for (piece in fresh.chunked(CHUNK)) {
            val earlier = row?.let { Json.decodeFromString<Recap>(it.json) }
            val answer = answer(p, system(p.learning), prompt(gameName, piece, earlier, p.translateInto, zone, p.learning))
            val recap = parse(answer, piece, earlier)
            row = RecapRow(
                gameId = gameId, json = Json.encodeToString(recap), lastLineId = piece.last().id,
                lineCount = (row?.lineCount ?: 0) + piece.size, model = p.aiModel, createdAt = System.currentTimeMillis(),
            )
            recaps.insert(row)
            at += piece.size
        }
        row!!
    }

    /** Questions asked about a game's recap, their answers, and the questions offered next. */
    data class Talk(val turns: List<Explainer.Turn> = emptyList(), val suggestions: List<String> = emptyList()) {
        /** No more can be asked until the chat is cleared. */
        val full: Boolean get() = turns.size >= MAX_QUESTIONS
    }

    private val _talks = MutableStateFlow<Map<String, Talk>>(emptyMap())

    /** Follow-up conversations about each game's recap, shared between the app and the overlay. */
    val talks: StateFlow<Map<String, Talk>> = _talks

    /** What has been asked about [gameId]'s recap so far. */
    fun talk(gameId: String): Talk = _talks.value[gameId] ?: Talk()

    /** Clears the follow-up conversation about [gameId]'s recap so the player can start over. */
    fun clearTalk(gameId: String) {
        _talks.update { it - gameId }
    }

    /**
     * Answers [question] about [gameId]'s recap or story so far, using only the recap
     * and lines the player has read (never spoiling past them). [recapText] is any recap text currently
     * shown (such as the current scene); [onText] receives the streamed answer without follow-up chips.
     */
    suspend fun ask(
        gameId: String,
        gameName: String,
        question: String,
        recapText: String? = null,
        onText: ((String) -> Unit)? = null,
    ): Talk {
        val p = prefs()
        val asked = question.trim().take(QUESTION_LENGTH)
        val so = talk(gameId)
        if (asked.isEmpty()) return so
        if (so.full) throw OpenRouter.Failure("You've reached the $MAX_QUESTIONS-question limit for this recap. Clear the chat to start over.")
        val all = lines.ofGame(gameId)
        val saved = recaps.latest(gameId)?.let { runCatching { Json.decodeFromString<Recap>(it.json) }.getOrNull() }
        if (all.isEmpty() && saved == null && recapText.isNullOrBlank()) {
            throw OpenRouter.Failure("Nothing has been read in this game yet.")
        }
        val language = all.lastOrNull()?.language?.let(Language::orJapanese) ?: p.learning
        val read = askLines(all, asked, so.turns)
        val firstQuestion = so.turns.firstOrNull()?.question ?: asked
        val prompt = askPrompt(
            gameName, saved, recapText, read, firstQuestion, p.translateInto, language, extra.cast(gameId, read),
        )
        val body = OpenRouter.body(
            p.aiModel, askSystem(p.translateInto, language), prompt, talk = askTalk(so, asked), openRouter = p.service.openRouter,
        )
        val (text, next) = Explainer.split(
            OpenRouter.answer(
                request(p.aiKey, body, onText?.let { show -> { show(Explainer.shown(it)) } }, p.service), p.service.host,
            ),
        )
        // Clear chat may have run meanwhile: don't write an old answer back over a cleared conversation.
        val now = talk(gameId)
        if (now.turns.size < so.turns.size) return now
        val updated = now.copy(turns = now.turns + Explainer.Turn(asked, text), suggestions = next)
        _talks.update { it + (gameId to updated) }
        return updated
    }

    /** What is happening in the scene being read now, from the [SCENE] lines read last. It is not kept: the scene moves on. */
    suspend fun scene(gameId: String, gameName: String, onText: ((String) -> Unit)? = null): String {
        val p = prefs()
        val read = lines.ofGame(gameId).takeLast(SCENE).map { it.lineText }
        if (read.isEmpty()) throw OpenRouter.Failure("Nothing has been read in this game yet.")
        return answer(p, sceneSystem(p.learning), scenePrompt(gameName, read, p.translateInto, p.learning) + extra.cast(gameId, read), onText)
    }

    /** What the player is meant to do now to move the story on, from the [NEXT] lines read last. Not kept: it changes as they play. */
    suspend fun next(gameId: String, gameName: String, onText: ((String) -> Unit)? = null): String {
        val p = prefs()
        val read = lines.ofGame(gameId).takeLast(NEXT).map { it.lineText }
        if (read.isEmpty()) throw OpenRouter.Failure("Nothing has been read in this game yet.")
        return answer(p, nextSystem(p.learning), nextPrompt(gameName, read, p.translateInto, p.learning) + extra.cast(gameId, read), onText)
    }

    private suspend fun answer(p: Prefs, system: String, prompt: String, onText: ((String) -> Unit)? = null): String =
        OpenRouter.answer(
            request(p.aiKey, OpenRouter.body(p.aiModel, system, prompt, openRouter = p.service.openRouter), onText, p.service),
            p.service.host,
        )

    companion object {
        /**
         * Where the lines not yet in [kept] begin in [all]. Its last line may since have been marked a menu's or deleted,
         * and so be missing from [all]: then the lines read after it ([last], when it is still there), or after the recap was written.
         */
        fun start(all: List<GameLine>, kept: RecapRow, last: GameLine?): Int {
            all.indexOfFirst { it.id == kept.lastLineId }.takeIf { it >= 0 }?.let { return it + 1 }
            val after = last?.timestamp ?: (kept.createdAt / 1000.0)
            return all.indexOfFirst { it.timestamp > after }.takeIf { it >= 0 } ?: all.size
        }

        /** Lines what to do next is told from: enough to hold the last thing the player was asked to do. */
        const val NEXT = 150

        /** The prompt for what to do next, after [lines] (oldest first). */
        fun nextPrompt(game: String, lines: List<String>, into: String, language: Language = Language.JAPANESE): String = buildString {
            append("I’m playing ").append(game.ifBlank { "a game" }).append(", ").append(language.aGame)
            append(". Here are the lines I read last, oldest first:\n<lines>\n")
            lines.forEach { append(it.replace('\n', ' ')).append('\n') }
            append("</lines>\n\nI may know what the quest is but not what to actually do for it. Read the lines closely and work it out: ")
            append("what has been asked of me, by whom, and what the lines say about where to go, who to see, what to find, use or choose. ")
            append("Then tell me in ").append(into).append(" the next concrete step or two to take, plainly, as a friend watching over my ")
            append("shoulder would. Point to the line that tells me, quoting the ").append(language.title).append(" briefly. ")
            append("Where the lines only hint, say what they hint at and that it is a guess. Never tell me what happens after.")
        }

        fun nextSystem(language: Language = Language.JAPANESE) =
            "You help someone learning ${language.title} who is stuck in ${language.aGame}: you work out from what they have read " +
                "what they are meant to do next, and nudge them along with concrete steps, without spoiling the story. You answer with the telling alone, in plain text."

        /** Lines sent in one request: well inside gpt-oss's context, with room for the earlier recap and the answer. */
        const val CHUNK = 2000

        /** Lines a scene is told from: a conversation and what led into it. */
        const val SCENE = 60

        /** The prompt for the scene the newest of [lines] (oldest first) are in. */
        fun scenePrompt(game: String, lines: List<String>, into: String, language: Language = Language.JAPANESE): String = buildString {
            append("I’m playing ").append(game.ifBlank { "a game" }).append(", ").append(language.aGame)
            append(". Here are the lines I read last, oldest first:\n<lines>\n")
            lines.forEach { append(it.replace('\n', ' ')).append('\n') }
            append("</lines>\n\nTell me in ").append(into).append(" what is happening in the scene I’m in now, the one the last lines belong to: ")
            append("who is there, what they are talking about or doing, and where it has got to. Three or four sentences, only from ")
            append("the lines above: never guess at what comes next.")
        }

        /** The arcs as text for the lines' screen, newest first: where the story is now is what a returning player wants. */
        fun storyText(recap: Recap): String = recap.arcs.asReversed().joinToString("\n\n") { arc ->
            val span = if (arc.from == arc.to || arc.to.isBlank()) arc.from else "${arc.from} – ${arc.to}"
            listOf(if (span.isBlank()) arc.title else "${arc.title} · $span", arc.summary).filter { it.isNotBlank() }.joinToString("\n")
        }
        private val DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)

        /** The prompt for the lines read since [earlier]: each day's lines, numbered across all of them. */
        fun prompt(
            game: String, lines: List<GameLine>, earlier: Recap?, into: String, zone: ZoneId, language: Language = Language.JAPANESE,
        ): String = buildString {
            append("I’m playing ").append(game.ifBlank { "a game" }).append(", ").append(language.aGame)
            append(". Here is its ").append(language.title).append(" text as I read it, ")
            append("by day, each line numbered:\n")
            var day = ""
            lines.forEachIndexed { i, line ->
                val date = ReadingStats.dayOf(line.timestamp, zone)
                val d = date.format(DAY)
                if (d != day) {
                    if (day.isNotEmpty()) append("</day>\n")
                    append("<day date=\"").append(d).append("\">\n")
                    day = d
                }
                append('[').append(i + 1).append("] ").append(line.lineText.replace('\n', ' ')).append('\n')
            }
            append("</day>\n")
            if (earlier != null) {
                append("\nThe story before these lines, as you told it to me then, with the moments you chose:\n<earlier>\n")
                append(Json.encodeToString(earlier.copy(moments = earlier.moments.map { it.copy(lineId = "", picture = null) })))
                append("\n</earlier>\nCarry on from the earlier story: keep its arcs, run the latest one on or add a new one, and fold the ")
                append("oldest together when there would be more than five.")
            }
            append("\n\nWrite in ").append(into).append(", only from what is above: never guess at what comes next. Answer with JSON alone:\n")
            append("{\"arcs\": [{\"title\": \"a few words\", \"from\": \"the first day's date\", \"to\": \"the last day's date\", ")
            append("\"summary\": \"two or three sentences\"}], ")
            append("\"last\": \"what happened on the last day above, three or four sentences, ending where I stopped\", ")
            append("\"moments\": [{\"line\": the number of a line above, \"caption\": \"what is happening at it, a few words\"}]}\n")
            append("Arcs are the whole story so far, oldest first, at most five. Choose three or four moments that matter to the story")
            if (earlier != null) {
                append(": from the lines above, or keep an earlier one by giving its place in the earlier list, counting from 1, as \"earlier\" instead of \"line\"")
            }
            append(", with the last one near where I stopped.")
        }

        /** The recap in [answer], its moments pointing at [lines] (by number) or at [earlier]'s moments (by place). */
        fun parse(answer: String, lines: List<GameLine>, earlier: Recap?): Recap {
            val json = OpenRouter.jsonIn(answer)
            val arcs = (json["arcs"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map {
                Arc(it.text("title"), it.text("from"), it.text("to"), it.text("summary"))
            }
            val moments = (json["moments"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { m ->
                val caption = m.text("caption")
                val number = (m["line"] as? JsonPrimitive)?.content?.toIntOrNull()
                val back = (m["earlier"] as? JsonPrimitive)?.content?.toIntOrNull()
                when {
                    number != null -> lines.getOrNull(number - 1)?.let { Moment(it.id, it.lineText, picture(it), caption) }
                    // Its place counting from 1, as the prompt asks.
                    back != null -> earlier?.moments?.getOrNull(back - 1)?.let { kept -> kept.copy(caption = caption.ifBlank { kept.caption }) }
                    else -> null
                }
            }
            if (arcs.isEmpty() && json.text("last").isBlank()) throw OpenRouter.Failure("Couldn't read the model's response. Try again.")
            return Recap(arcs, json.text("last"), moments)
        }

        /**
         * The screen while it is kept, which then stays for good (data/PictureKeeper.kt), so a
         * moment is the scene as it was; else the line's own picture, which is never cleared.
         */
        private fun picture(line: GameLine): String? =
            line.screenshotPath?.takeIf { File(it).isFile } ?: line.cropPath?.takeIf { File(it).isFile }

        fun system(language: Language = Language.JAPANESE) =
            "You write recaps of ${language.games} for someone learning ${language.title} who is coming back to one: the story so far, " +
                "like a TV recap, from only what they have read. You answer with JSON alone."

        fun sceneSystem(language: Language = Language.JAPANESE) =
            "You tell someone learning ${language.title} what is happening in the scene of ${language.aGame} they are reading, from only " +
                "what they have read. You answer with the telling alone, in plain text."

        /** Follow-up questions one recap chat can hold before asking the player to clear it. */
        const val MAX_QUESTIONS = 12

        const val QUESTION_LENGTH = 300

        /** Most recent read lines sent when answering a question about a recap. */
        const val ASK_LINES = 600

        /** Maximum earlier lines pulled in when a question mentions a term from before the last [ASK_LINES]. */
        private const val ASK_EARLIER_LINES = 60

        private val SPLIT_TERM = Regex("[\\s、。,.!?！？「」『』()（）\"']+")
        private val SCRIPT_TERM = Regex("[\\u4E00-\\u9FFF\\u3400-\\u4DBF]{2,}|[\\u30A0-\\u30FFー]{2,}")

        /**
         * Lines sent to answer a recap question: the newest [ASK_LINES], plus small snippets around any earlier
         * lines that directly contain a term from the question or prior turns (for long games).
         */
        fun askLines(all: List<GameLine>, question: String, turns: List<Explainer.Turn> = emptyList()): List<String> {
            if (all.size <= ASK_LINES) return all.map { it.lineText }
            val split = all.size - ASK_LINES
            val recent = all.subList(split, all.size).map { it.lineText }
            val asked = listOf(question) + turns.map { it.question }
            val terms = (
                asked.flatMap { it.split(SPLIT_TERM) } +
                    asked.flatMap { SCRIPT_TERM.findAll(it).map { m -> m.value }.toList() }
                ).map { it.trim() }.filter { it.length >= 2 }.distinct()
            if (terms.isEmpty()) return recent
            val picked = LinkedHashSet<Int>()
            for (i in 0 until split) {
                val text = all[i].lineText
                if (terms.any { text.contains(it, ignoreCase = true) }) {
                    for (j in (i - 2).coerceAtLeast(0)..(i + 2).coerceAtMost(split - 1)) {
                        picked.add(j)
                        if (picked.size >= ASK_EARLIER_LINES) break
                    }
                    if (picked.size >= ASK_EARLIER_LINES) break
                }
            }
            if (picked.isEmpty()) return recent
            return picked.sorted().map { all[it].lineText } + recent
        }

        /** Follow-up turns for [OpenRouter.body]: empty on the first question, else assistant/user pairs ending on [question]. */
        fun askTalk(so: Talk, question: String): List<String> =
            if (so.turns.isEmpty()) emptyList()
            else listOf(so.turns.first().answer) + so.turns.drop(1).flatMap { listOf(it.question, it.answer) } + question

        fun askSystem(into: String, language: Language = Language.JAPANESE) =
            "You are helping someone playing ${language.aGame}, and learning ${language.title}, understand what has happened " +
                "so far, in $into. Answer their question about the recap, plot, characters or events in plain text, no Markdown, " +
                "using only the recap and lines they have read: never spoil anything past those lines or use outside " +
                "knowledge of the game. When the lines show the answer, explain clearly in a few sentences and briefly quote the " +
                "relevant ${language.title} line with its meaning if it helps. If what they ask about hasn't been explained yet " +
                "in the lines provided, say plainly that it hasn't been revealed yet rather than guessing. No greeting, and do not " +
                "repeat the question. After that, on a line of its own, write ${Explainer.MARKER}, and under it ${Explainer.SUGGESTIONS} " +
                "short follow-up questions in $into, one a line with no numbering, that the player might ask next about the story " +
                "so far, none of them asked already. Each under eight words."

        /** The recap, the lines read, any cast, and the player's question. */
        fun askPrompt(
            game: String,
            saved: Recap?,
            recapText: String?,
            lines: List<String>,
            question: String,
            into: String,
            language: Language = Language.JAPANESE,
            cast: String = "",
        ): String = buildString {
            append("I'm playing ").append(game.ifBlank { "a game" }).append(", ").append(language.aGame).append('.')
            if (saved != null) {
                val story = storyText(saved)
                if (story.isNotBlank() || saved.last.isNotBlank()) {
                    append("\n\nThe recap of the story so far:\n<recap>\n")
                    if (story.isNotBlank()) append(story).append('\n')
                    if (saved.last.isNotBlank()) append("Last session: ").append(saved.last).append('\n')
                    append("</recap>")
                }
            }
            val shown = recapText?.trim().orEmpty()
            if (shown.isNotBlank() && (saved == null || (shown != saved.last.trim() && shown != storyText(saved).trim()))) {
                append("\n\nThe recap I'm looking at right now:\n<current_recap>\n").append(shown).append("\n</current_recap>")
            }
            if (lines.isNotEmpty()) {
                append("\n\nLines I have read in the game, oldest first (do not spoil past these):\n<lines>\n")
                lines.forEach { append(it.replace('\n', ' ')).append('\n') }
                append("</lines>")
            }
            if (cast.isNotBlank()) append(cast)
            append("\n\nAnswer in ").append(into).append(":\n<question>\n").append(question.trim()).append("\n</question>")
        }
    }
}
