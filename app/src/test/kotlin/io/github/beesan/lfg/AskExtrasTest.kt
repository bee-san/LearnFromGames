package io.github.beesan.lfg

import io.github.beesan.lfg.ask.Explainer
import io.github.beesan.lfg.ask.OpenRouter
import io.github.beesan.lfg.core.Language
import io.github.beesan.lfg.dict.LineWords
import io.github.beesan.lfg.names.Cast
import io.github.beesan.lfg.names.CastMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Streamed answers, the characters a prompt names, and the readings it is told. */
class AskExtrasTest {
    private fun events(vararg deltas: String) = deltas.map { """data: {"choices":[{"delta":$it}]}""" }

    @Test
    fun aStreamedAnswerIsShownAsItGrowsAndPutBackTogether() {
        var clock = 0L
        val shown = ArrayList<String>()
        val lines = listOf(": OPENROUTER PROCESSING", "") +
            events("""{"role":"assistant","content":""}""", """{"content":"I got "}""", """{"content":"a new"}""", """{"content":" sword!"}""") +
            listOf("""data: {"choices":[{"delta":{"annotations":[{"type":"url_citation","url_citation":{"url":"https://wiki.example/a","title":"A"}}]}}]}""", "data: [DONE]", "data: ignored")
        val response = OpenRouter.streamed(lines.asSequence(), { shown += it }) { clock += 50; clock }
        assertEquals("I got a new sword!", OpenRouter.answer(response))
        assertEquals(listOf(OpenRouter.Source("https://wiki.example/a", "A")), OpenRouter.sources(response))
        // Not every token is drawn, but the last text always is.
        assertTrue(shown.size in 1..3)
        assertEquals("I got a new sword!", shown.last())
    }

    @Test
    fun anErrorPartwayThroughIsAFailure() {
        val lines = events("""{"content":"Hal"}""") + """data: {"error":{"message":"Provider disconnected"}}"""
        val failure = assertThrows(OpenRouter.Failure::class.java) { OpenRouter.streamed(lines.asSequence(), {}) }
        assertTrue(failure.message!!.contains("Provider disconnected"))
    }

    @Test
    fun anExplanationBeingWrittenHidesItsQuestionsAndTheirMarkerAsItArrives() {
        assertEquals("It means: hello.", Explainer.shown("It means: hello.\nQUES"))
        assertEquals("It means: hello.", Explainer.shown("It means: hello.\n**QUESTIONS**\nWhat is"))
        assertEquals("It means: hello.\nQuite polite.", Explainer.shown("It means: hello.\nQuite polite."))
    }

    private val cast = listOf(
        CastMember("綾瀬 真白", "あやせましろ", "Mashiro Ayase", aliases = listOf("仮面の男"), sex = "female", role = "main"),
        CastMember("光", "ひかる", "Hikaru", sex = "male", role = "side"),
        CastMember("黒崎 蓮", "くろさきれん", "Ren Kurosaki", sex = "male", role = "primary"),
    )

    @Test
    fun onlyCharactersTheLinesNameAreSentAndNoAliasIsGivenAway() {
        val named = Cast.named(cast, "真白は光を見た。")
        // 光 alone is a plain word, and 蓮 has not been met.
        assertEquals(listOf("綾瀬 真白"), named.map { it.written })
        val block = Cast.block(named)
        assertTrue(block.contains("綾瀬 真白 (あやせましろ, Mashiro Ayase) — female, main character"))
        assertFalse(block.contains("仮面"))
        // An alias finds them all the same.
        assertEquals(listOf("綾瀬 真白"), Cast.named(cast, "仮面の男が来た").map { it.written })
        assertEquals("", Cast.block(emptyList()))
    }

    @Test
    fun withSpoilersAskIsToldWhoTheQuestionNamesAndTheMainCast() {
        // 蓮 is named only by the question, in English; 真白 is a main character, met or not.
        assertEquals(listOf("綾瀬 真白", "黒崎 蓮"), Cast.forAsk(cast, "", "Who is Ren?").map { it.written })
        assertEquals(listOf("綾瀬 真白", "黒崎 蓮"), Cast.forAsk(cast, "黒崎が来た", "what now").map { it.written })
        assertEquals(listOf("綾瀬 真白"), Cast.forAsk(cast, "", "How do I save?").map { it.written })
        assertTrue(Cast.block(Cast.forAsk(cast, "", "x"), "Characters of this game").startsWith("\n\nCharacters of this game, from VNDB."))
    }

    @Test
    fun theLinesWordsAreToldWithTheirDictionaryReadings() {
        val text = "彼は憂鬱な表情で答えた。"
        val words = listOf(
            LineWords.Word(0, 1, "彼", "かれ"), LineWords.Word(1, 2, "は", "は"), LineWords.Word(2, 4, "憂鬱", "ゆううつ"),
            LineWords.Word(5, 7, "表情", "ひょうじょう"), LineWords.Word(8, 11, "答える", "こたえる"),
        )
        val block = LineWords.block(text, words, Language.JAPANESE)
        assertTrue(block.contains("憂鬱 【ゆううつ】\n"))
        assertTrue(block.contains("答えた → 答える 【こたえる】\n"))
        // Kana alone tells its own reading.
        assertFalse(block.contains("は 【"))
        assertEquals("", LineWords.block("Hola", listOf(LineWords.Word(0, 4, "hola", "hola")), Language.SPANISH))
    }

    @Test
    fun theOldDefaultModelBecomesTheNewOne() {
        assertEquals("~deepseek/deepseek-flash-latest", Prefs().model)
    }
}
