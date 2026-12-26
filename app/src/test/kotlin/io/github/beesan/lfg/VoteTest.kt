package io.github.beesan.lfg

import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.CharBox
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.ocr.Frame
import io.github.beesan.lfg.ocr.Vote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What two readers of three agree on is kept ([Vote]). */
class VoteTest {
    /** A row of 40 px type starting at ([left], [top]), a box to each character, as ScreenAI gives one. */
    private fun row(text: String, left: Int = 200, top: Int = 800) = TextLine(
        text, Box(left, top, left + 40 * text.length, top + 40),
        text.indices.map { CharBox(it, it + 1, Box(left + 40 * it, top, left + 40 * it + 40, top + 40)) },
    )

    /** The same row as VOCR gives it: its text and one box, a little larger. */
    private fun seen(text: String, left: Int = 200, top: Int = 800, length: Int = text.length) =
        TextLine(text, Box(left - 6, top - 4, left + 40 * length + 8, top + 46), emptyList())

    private fun vote(first: List<TextLine>, second: List<TextLine>, third: List<TextLine>) = Vote.settled(first, Vote.doubts(first, second), third)

    private fun texts(rows: List<TextLine>) = rows.map { it.text }

    @Test
    fun rowsBothReadersReadAlikeAreInNoDoubt() {
        val first = listOf(row("昨日の夜、森の奥で"), row("光を見た。", top = 880))
        // VOCR gives no spaces, and a reader's space is not a different reading.
        assertTrue(Vote.doubts(first, listOf(seen("昨日の夜、森の奥で"), seen("光を見た。", top = 880))).isEmpty())
        assertTrue(Vote.doubts(listOf(row("タイプの 相性を")), listOf(seen("タイプの相性を"))).isEmpty())
    }

    @Test
    fun whatVocrAndTheSecondReadingAgreeOnIsKept() {
        val first = listOf(row("ユイ", top = 740), row("そう言っって笑った。"), row("それから帰った。", top = 880))
        val second = listOf(seen("ユイ", top = 740), seen("そう言って笑った。"), seen("それから帰った。", top = 880))
        val doubts = Vote.doubts(first, second)
        assertEquals(listOf(listOf("そう言っって笑った。")), doubts.map { texts(it.first) })
        val again = row("そう言って笑った。", left = 201)
        val kept = Vote.settled(first, doubts, listOf(again))
        assertEquals(listOf("ユイ", "そう言って笑った。", "それから帰った。"), texts(kept))
        // The reading that goes in is ScreenAI's, with a place for every character to be tapped at.
        assertSame(again, kept[1])
        assertSame(first[2], kept[2])
    }

    @Test
    fun screenAiReadingTheSameTwiceIsKeptOverVocr() {
        val first = listOf(row("彼は頷いた。"))
        assertSame(first[0], vote(first, listOf(seen("彼は領いた。")), listOf(row("彼は頷いた。"))).single())
    }

    @Test
    fun whenAllThreeDifferScreenAisFirstStays() {
        val first = listOf(row("彼は頷いた。"))
        assertSame(first[0], vote(first, listOf(seen("彼は領いた。")), listOf(row("彼は願いた。"))).single())
        // And when nothing is read there the second time.
        assertSame(first[0], vote(first, listOf(seen("彼は領いた。")), emptyList()).single())
    }

    @Test
    fun columnsStayWithScreenAi() {
        val column = TextLine("静かな夜だった。", Box(1700, 120, 1756, 632), emptyList(), vertical = true)
        // VOCR sees a column and reads none of it, or takes one of its characters for a row.
        val second = listOf(TextLine("", Box(1696, 118, 1760, 636), emptyList(), vertical = true), TextLine("静", Box(1698, 118, 1758, 180), emptyList()))
        assertTrue(Vote.doubts(listOf(column), second).isEmpty())
        assertSame(column, vote(listOf(column), second, listOf(row("静", left = 1700, top = 120))).single())
        // Nor does a column take the place of a row.
        val first = listOf(row("彼は頷いた。"))
        assertSame(first[0], vote(first, listOf(seen("彼は領いた。")), listOf(row("彼は領いた。").copy(vertical = true))).single())
    }

    @Test
    fun aRowOnlyOneReaderSawIsLeftAsItIs() {
        val first = listOf(row("彼は頷いた。"), row("屋敷", top = 200))
        assertTrue(Vote.doubts(first, listOf(seen("彼は頷いた。"), seen("ーいに", left = 1500, top = 60))).isEmpty())
        // A box VOCR read nothing in is no reading.
        assertTrue(Vote.doubts(first, listOf(seen("彼は頷いた。"), seen("", top = 200, length = 2))).isEmpty())
    }

    @Test
    fun rowsCutDifferentlyAreComparedWhole() {
        // A name and what is said beside it: two rows to one reader and one to the other.
        val first = listOf(row("ユイ", left = 200), row("「そうだね」", left = 320))
        assertTrue(Vote.doubts(first, listOf(seen("ユイ「そうだね」", length = 9))).isEmpty())
        // The end of a line ScreenAI cut off, which VOCR and the second reading both have.
        val cut = listOf(row("そう", left = 200))
        val whole = row("そうなの」", left = 200)
        assertSame(whole, vote(cut, listOf(seen("そうなの」")), listOf(whole)).single())
        // Read in two pieces the second time, both go in, in the place of the one.
        val rows = listOf(row("上の行。", top = 740), row("ユイそうたね"), row("下の行。", top = 880))
        val again = listOf(row("ユイ", left = 200), row("そうだね", left = 280))
        assertEquals(listOf("上の行。", "ユイ", "そうだね", "下の行。"), texts(vote(rows, listOf(seen("ユイそうだね")), again)))
    }

    @Test
    fun onlyWhatIsInDoubtIsReadAgainAndComesBackWhereItWas() {
        val picture = Frame(1920, 1080, IntArray(1920 * 1080) { it })
        val first = listOf(row("彼は頷いた。"), row("上の行。", top = 100))
        val doubts = Vote.doubts(first, listOf(seen("彼は領いた。"), seen("上の行。", top = 100)))
        val again = Vote.again(picture, doubts) { part ->
            // Both readers' boxes with 60 pixels round them: 194..448 by 796..846.
            assertEquals(374 to 170, part.width to part.height)
            assertEquals((796 - 60) * 1920 + 194 - 60, part.argb[0])
            listOf(row("彼は領いた。", left = 66, top = 64))
        }
        assertEquals(Box(200, 800, 440, 840), again.single().box)
        assertEquals(Box(200, 800, 240, 840), again.single().chars[0].box)
        // Text in a corner is cut at the picture's edge.
        val corner = Vote.doubts(listOf(row("はい", left = 1840, top = 1040)), listOf(seen("はし", left = 1840, top = 1034)))
        Vote.again(picture, corner) { part ->
            assertEquals(146 to 110, part.width to part.height)
            emptyList()
        }
    }

    @Test
    fun whereVocrSawNoTextIsScenery() {
        val line = row("「うーん、俺中古厨だし」", left = 214, top = 800)
        val name = row("牧人", left = 147, top = 736)
        val sign = row("領", left = 1594, top = 200)
        val column = TextLine("静かな夜だった。", Box(1700, 120, 1756, 632), emptyList(), vertical = true)
        val found = listOf(seen(line.text, left = 214, top = 800).box)
        // The name over the line stays, though VOCR did not see it; the sign goes; a column is not VOCR's to judge.
        assertEquals(listOf(name, line, column), Vote.seen(listOf(sign, name, line, column), found))
        assertEquals(listOf(column), Vote.seen(listOf(sign, column), emptyList()))
    }
}
