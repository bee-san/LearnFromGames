package io.github.beesan.lfg

import io.github.beesan.lfg.core.SearchHistory
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchHistoryTest {
    @Test
    fun newestFirstOnceAndNoMoreThanTwenty() {
        var past = emptyList<String>()
        for (i in 1..25) past = SearchHistory.add(past, "w$i")
        assertEquals(SearchHistory.MAX, past.size)
        assertEquals("w25", past.first())
        past = SearchHistory.add(past, " w10 ")
        assertEquals("w10", past.first())
        assertEquals(1, past.count { it == "w10" })
        assertEquals(past, SearchHistory.add(past, "  "))
    }

    @Test
    fun keptAsRows() {
        val words = listOf("食べる", "見る")
        assertEquals(words, SearchHistory.read(SearchHistory.write(words)))
        assertEquals(emptyList<String>(), SearchHistory.read(null))
    }
}
