package io.github.beesan.lfg

import io.github.beesan.lfg.core.LineSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LineSearchTest {
    private fun marked(text: String, query: String) = LineSearch.marks(text, query).map { text.substring(it) }

    private fun finds(text: String, query: String) =
        LineSearch.search(listOf(LineSearch.Entry("a", "g", text)), query).ids.isNotEmpty()

    @Test
    fun aWordIsFoundWhereverItStands() {
        assertEquals(listOf("学校"), marked("明日は学校に行く。", "学校"))
        assertEquals(listOf("猫", "猫"), marked("猫と猫", "猫"))
        assertFalse(finds("明日は学校に行く。", "学生"))
    }

    @Test
    fun capitalsAccentsAndWidthMakeNoDifference() {
        assertEquals(listOf("Привет"), marked("Привет, мир", "привет"))
        assertEquals(listOf("École"), marked("À l'École", "ecole"))
        assertEquals(listOf("ＨＰ"), marked("ＨＰが足りない", "hp"))
        assertEquals(listOf("ﾊﾟﾝ"), marked("ﾊﾟﾝを食べる", "パン"))
        assertEquals(listOf("ΛΌΓΟΣ"), marked("Ο ΛΌΓΟΣ", "λόγος"))
        assertEquals(listOf("Straße"), marked("Die Straße", "STRASSE"))
        // Written as a letter and its accent apart: the mark takes both.
        assertEquals(listOf("e\u0301cole"), marked("l'e\u0301cole", "école"))
        assertTrue(finds("مَرْحَبًا", "مرحبا"))
    }

    @Test
    fun aLetterIsNotFoundInsideAnother() {
        assertFalse(finds("がっこう", "か"))
        assertFalse(finds("パン", "ハ"))
        assertFalse(finds("각", "가"))
        assertEquals(listOf("か"), marked("がか", "か"))
        assertEquals(listOf("각"), marked("그 각", "각"))
    }

    @Test
    fun everyWordTypedIsInTheLine() {
        assertEquals(listOf("猫", "魚"), marked("猫が魚を食べた", "猫　魚"))
        assertFalse(finds("猫が鳥を見た", "猫 魚"))
        assertTrue(LineSearch.marks("猫が鳥を見た", "猫 魚").isEmpty())
        assertFalse(finds("猫", "  "))
    }

    @Test
    fun charactersOutsideTheFirstPlaneKeepTheirPlace() {
        assertEquals(listOf("𠮟る"), marked("先生が𠮟る", "𠮟る"))
        assertEquals(listOf("猫"), marked("𠮟𠮟猫", "猫"))
    }

    @Test
    fun oneGameOrAllInOrderAndNoMoreThanTheLimit() {
        val lines = (1..LineSearch.LIMIT + 5).map { LineSearch.Entry("$it", if (it % 2 == 0) "even" else "odd", "猫$it") }
        val all = LineSearch.search(lines, "猫")
        assertEquals((1..LineSearch.LIMIT).map { "$it" }, all.ids)
        assertTrue(all.more)
        val even = LineSearch.search(lines, "猫", "even")
        assertTrue(even.ids.all { it.toInt() % 2 == 0 })
        assertEquals((LineSearch.LIMIT + 5) / 2, even.ids.size)
        assertFalse(even.more)
    }
}
