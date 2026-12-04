package io.github.beesan.lfg

import io.github.beesan.lfg.core.Language
import io.github.beesan.lfg.core.LineLanguage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LineLanguageTest {
    @Test
    fun aJapaneseGamesEnglishMenuAndARomanisedNameAreLetGo() {
        assertTrue(LineLanguage.elsewhere("Load Game", Language.JAPANESE, listOf("en" to 0.98f)))
        assertTrue(LineLanguage.elsewhere("Mashiro Ayase", Language.JAPANESE, listOf("ja-Latn" to 0.7f, "en" to 0.2f)))
    }

    @Test
    fun whatMightBeTheLanguageBeingLearntIsTranslated() {
        assertFalse(LineLanguage.elsewhere("森の奥で不思議な光を見た", Language.JAPANESE, listOf("ja" to 0.99f)))
        // Kanji alone reads as Chinese; kana is never anything else.
        assertFalse(LineLanguage.elsewhere("不思議現象", Language.JAPANESE, listOf("zh" to 0.9f)))
        assertFalse(LineLanguage.elsewhere("ローディング", Language.JAPANESE, listOf("en" to 0.5f)))
        assertFalse(LineLanguage.elsewhere("Ayer comimos", Language.SPANISH, listOf("pt" to 0.6f, "es" to 0.3f)))
        assertFalse(LineLanguage.elsewhere("OK", Language.JAPANESE, listOf("en" to 0.99f)))
        assertFalse(LineLanguage.elsewhere("Something", Language.JAPANESE, listOf("und" to 1f)))
        assertFalse(LineLanguage.elsewhere("Something", Language.JAPANESE, emptyList()))
        assertFalse(LineLanguage.elsewhere("Jučer smo išli", Language.SERBO_CROATIAN, listOf("hr" to 0.9f)))
    }

    @Test
    fun aLanguageItDoesNotKnowIsNeverLetGo() {
        assertFalse(LineLanguage.elsewhere("Ní·carat ind ḟir", Language.OLD_IRISH, listOf("ga" to 0.9f)))
    }

    @Test
    fun learningChineseAJapaneseLineIsLetGo() {
        assertTrue(LineLanguage.elsewhere("森の奥で光を見た", Language.CHINESE, listOf("ja" to 0.99f)))
        assertTrue(LineLanguage.elsewhere("Wo xiang xian xi ge zao", Language.CHINESE, listOf("zh-Latn" to 0.9f)))
    }
}
