// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.RecapTest.Companion.unused
import io.github.beesan.lfg.ask.LineAsker
import io.github.beesan.lfg.ask.OpenRouter
import io.github.beesan.lfg.ask.PromptContext
import io.github.beesan.lfg.ask.Recapper
import io.github.beesan.lfg.core.Language
import io.github.beesan.lfg.core.WheelAction
import io.github.beesan.lfg.core.WheelSet
import io.github.beesan.lfg.core.takeCharacters
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.data.LineDao
import io.github.beesan.lfg.data.RecapDao
import io.github.beesan.lfg.dict.LineWords
import io.github.beesan.lfg.names.Cast
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

/** The shared cases of the wheel's AI slices: what each asks, and the question a Prompt slice keeps. */
class SharedAiWheelTest {

    private fun line(text: String, game: String) = GameLine(
        id = "a", gameId = "g", gameName = game, lineText = text,
        timestamp = 0.0, createdAt = 0, lastModified = 0, source = "ocr", charCount = 0,
    )

    /** The case's characters and words, told as the app tells them. */
    private fun told(case: JsonObject) = object : PromptContext {
        override suspend fun cast(gameId: String, lines: List<String>) =
            Cast.block(Cast.named(Cast.read((case["cast"] ?: JsonArray(emptyList())).toString()), lines.joinToString("\n")))

        override suspend fun words(line: GameLine): String {
            var at = 0
            val words = case["words"]?.jsonArray.orEmpty().map { it.jsonObject }.map { word ->
                val start = line.lineText.indexOf(word.text("text"), at)
                at = start + word.text("text").length
                LineWords.Word(start, at, word.text("form"), word.text("reading"))
            }
            return LineWords.block(line.lineText, words, Language.JAPANESE)
        }
    }

    private fun JsonObject.orNull(key: String) = getValue(key).jsonPrimitive.contentOrNull

    @Test
    fun aiAskLine() = each<JsonObject>("ai_ask_line.json") { case ->
        val action = WheelAction.of(case.text("tile"))!!
        val line = line(case.text("line"), case.text("game"))
        val before = case.getValue("before").texts
        val task = LineAsker.task(action, case.text("into"), case["question"]?.text.orEmpty())
        // Put together as LineAsker.ask does, which needs the database.
        val got = task?.let {
            val prompt = runBlocking { LineAsker.prompt(line.gameName, before, line.lineText) + told(case).cast("g", before + line.lineText) + told(case).words(line) }
            LineAsker.system(case.text("into"), it) to prompt
        }
        // A blank Prompt is a slice that asks of the line, and says that its question is missing.
        val asks = action.asksOfLine && (action != WheelAction.PROMPT || case["question"]?.text.orEmpty().isNotBlank())
        Triple(case.orNull("system"), case.orNull("prompt"), asks) to Triple(got?.first, got?.second, got != null)
    }

    @Test
    fun aiRecap() = each<JsonObject>("ai_recap.json") { case ->
        val count = case["count"]?.jsonPrimitive?.int
        val read = case["read"]?.texts ?: (1..count!!).map { "${it}行目。" }
        var sent: JsonObject? = null
        val recapper = Recapper(
            object : LineDao by unused<LineDao>() {
                override suspend fun ofGame(gameId: String): List<GameLine> = read.map { line(it, case.text("game")) }
            },
            unused<RecapDao>(),
            { Prefs(openRouterKey = "key", translateInto = case.text("into")) },
            extra = told(case),
            request = { _, body, _, _ ->
                sent = Json.parseToJsonElement(body).jsonObject
                """{"choices":[{"message":{"content":"So."}}]}"""
            },
        )
        runBlocking {
            try {
                if (case.text("tile") == "next") recapper.next("g", case.text("game")) else recapper.scene("g", case.text("game"))
            } catch (_: OpenRouter.Failure) {
                // Nothing was read: nothing is sent.
            }
        }
        val prompt = case.orNull("prompt")?.let { text ->
            if (count == null) text else text.replace("{lines}", (case.getValue("first").jsonPrimitive.int..count).joinToString("") { "${it}行目。\n" })
        }
        listOfNotNull(case.orNull("system"), prompt) to sent?.getValue("messages")?.jsonArray.orEmpty().map { it.jsonObject.text("content") }
    }

    @Test
    fun wheelPrompt() = each<JsonObject>("wheel_prompt.json") { case ->
        val read = WheelSet.decode(case.text("saved"))!!
        val typed = case["text"]?.text
        val after = if (typed == null) read else read.edit(WheelSet.TOP, case.getValue("slice").jsonPrimitive.int) { it.copy(prompt = typed.takeCharacters(WheelSet.PROMPT_LENGTH)) }
        (case.text("then") to case.getValue("says").texts) to (after.encode() to after.level(WheelSet.TOP).filter { it.action == WheelAction.PROMPT }.map { it.about })
    }
}
