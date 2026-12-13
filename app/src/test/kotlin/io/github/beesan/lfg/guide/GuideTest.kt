// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.guide

import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.TextLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// Every guide here is made up; nothing is copied from VN-Guide.
class GuideTest {
    private val size = 1000

    /** A piece of text alone at [top], [width] wide and centred, as a menu's answer is. */
    private fun piece(text: String, top: Int, width: Int = 400, left: Int = (size - width) / 2) =
        TextLine(text, Box(left, top, left + width, top + 40), emptyList())

    /** The dialogue box's line, along the bottom of the screen. */
    private fun dialogue(text: String) = TextLine(text, Box(60, 820, 940, 860), emptyList())

    private fun rows(vararg lines: TextLine) = Choices.rows(lines.toList(), size, size)

    private fun menu(vararg answers: String) = rows(*answers.mapIndexed { i, a -> piece(a, 300 + i * 80) }.toTypedArray())

    @Test
    fun readsAGuideAndItsRoute() {
        val guide = GuideFormat.guide(
            """{"title":"Made Up","vndb_id":"v1","guide_target":{"label":"PC edition"},
               "routes":[{"id":"common","title":"Common","reviewed":true},{"id":"hana","title":"Hana","reviewed":false}]}""",
        )
        assertEquals("Made Up", guide.title)
        assertEquals("PC edition", guide.target)
        assertEquals(listOf(GuideRoute("common", "Common", true), GuideRoute("hana", "Hana", false)), guide.routes)
        val steps = GuideFormat.route(
            """[{"simpleJp":"ここでセーブする","enGuide":"Save here."},{"simpleJp":"花を見に行く"},
                {"simpleJp":"セーブデータをロードする"},{"simpleJp":"戻る","isLoad":true}]""",
        )
        assertEquals(listOf(StepKind.SAVE, StepKind.CHOICE, StepKind.LOAD, StepKind.LOAD), steps.map { it.kind })
        assertEquals("Save here.", steps[0].english)
        assertThrows(GuideException::class.java) { GuideFormat.route("""[{"enGuide":"no instruction"}]""") }
        assertThrows(GuideException::class.java) { GuideFormat.guide("""{"title":"x","routes":[{"id":"../x","title":"bad"}]}""") }
    }

    @Test
    fun findsGamesInTheCatalogueAndTheTree() {
        val legacy = GuideFormat.legacyCatalogue(
            """{"v10":{"slug":"made-up","has_guide":true,"title":"Made Up","alttitle":"作り話"},
                "v11":{"slug":"unfinished","has_guide":false,"title":"Unfinished"}}""",
        )
        assertEquals(listOf(GuideGame("made-up", "v10", "Made Up", "作り話")), legacy)
        assertEquals(GuideGame("other", "v12", "Other"), GuideFormat.catalogEntry("other", """{"vndb_id":"v12","title":"Other"}"""))
        assertNull(GuideFormat.catalogEntry("other", """{"vndb_id":"game:x","title":"Other"}"""))
        val tree = """{"truncated":false,"tree":[
            {"path":"a/catalog.json","type":"blob"},{"path":"a/guide.json","type":"blob"},
            {"path":"b/catalog.json","type":"blob"},{"path":"c/guide.json","type":"blob"}]}"""
        assertEquals(listOf("a"), GuideFormat.foldersInTree(tree))
    }

    @Test
    fun comparesChoicesWithoutMarksAndForgivesASlip() {
        assertEquals("花を見に行く", Choices.normalize("▶ 花を見に行く。"))
        assertEquals("花を見に行く", Choices.normalize("1. 花を見に行く"))
        assertEquals("ラーメン", Choices.normalize("ラーメン！"))
        assertEquals(Choices.normalize("いたずらする LV1"), Choices.normalize("いたずらする　Lv1"))
        assertEquals("…。", Choices.normalize("………。"))
        assertEquals(Choices.normalize("………。"), Choices.normalize("・・・・・・・・・。"))
        assertEquals(1.0, Choices.similarity("あいうえおかきくけこ", "あいうえおかきくけこ"), 0.0)
        assertTrue(Choices.similarity("あいうえおかきくけこ", "あいうえおかさくけこ") > 0)
        // Short choices must be read exactly.
        assertEquals(0.0, Choices.similarity("はい", "いい"), 0.0)
    }

    @Test
    fun aChoiceIsSeenInAMenuButNotInTheDialogue() {
        val match = Choices.find(menu("花を見に行く", "家に帰る", "学校に残る"), "家に帰る")
        assertNotNull(match)
        assertTrue(match!!.menu)
        assertEquals(setOf("家に帰る", "花を見に行く", "学校に残る"), match.options.toSet())
        // The same words in the story's line are not a menu.
        assertNull(Choices.find(rows(dialogue("家に帰る")), "家に帰る"))
        // A longer answer alone in the middle of the screen is one: some games dim the others.
        assertNotNull(Choices.find(rows(piece("もう一度だけ彼女に会いに行く", 400)), "もう一度だけ彼女に会いに行く"))
    }

    private fun route() = listOf(
        GuideStep("ここでセーブ", StepKind.SAVE),
        GuideStep("花を見に行く", StepKind.CHOICE),
        GuideStep("家に帰る", StepKind.CHOICE),
        GuideStep("学校に残る", StepKind.CHOICE),
        GuideStep("屋上へ向かう", StepKind.CHOICE),
    )

    @Test
    fun aSaveIsShownWithTheChoiceAfterIt() {
        val tracker = GuideTracker(route())
        assertEquals(1, tracker.index)
        assertEquals(listOf("ここでセーブ"), tracker.saveInstructions)
    }

    @Test
    fun movesOnOnceTheMenuHasGone() {
        val tracker = GuideTracker(route())
        tracker.observe(menu("花を見に行く", "帰る"), 0)
        assertTrue(tracker.detected)
        // The cursor moving over the menu changes nothing.
        tracker.observe(menu("花を見に行く", "帰る"), 500)
        assertEquals(1, tracker.index)
        // A blank fade is not an answer.
        tracker.observe(emptyList(), 800)
        assertEquals(1, tracker.index)
        tracker.observe(rows(dialogue("きれいな花だね。")), 1500)
        assertEquals(2, tracker.index)
        assertTrue(tracker.tentative)
        assertFalse(tracker.detected)
        tracker.back()
        assertEquals(1, tracker.index)
    }

    @Test
    fun aSaveScreenAtTheChoiceIsNotAnAnswer() {
        val tracker = GuideTracker(route())
        tracker.observe(menu("花を見に行く", "帰る"), 0)
        tracker.observe(rows(piece("セーブ", 80, width = 120), piece("ファイル 01", 300)), 1000)
        assertEquals(1, tracker.index)
    }

    @Test
    fun catchesUpToALaterChoice() {
        val tracker = GuideTracker(route(), 2)
        tracker.observe(menu("屋上へ向かう", "帰る"), 0)
        assertEquals(4, tracker.index)
        assertEquals(2, tracker.recoveredFrom)
        assertTrue(tracker.detected)
        tracker.back()
        assertEquals(2, tracker.index)
    }

    @Test
    fun dropsIntoTheMiddleOfARoutePastSavesAndLoads() {
        val longRoute = listOf(
            GuideStep("ここでセーブ", StepKind.SAVE),
            GuideStep("花を見に行く", StepKind.CHOICE),
            GuideStep("家に帰る", StepKind.CHOICE),
            GuideStep("セーブ1にセーブ", StepKind.SAVE),
            GuideStep("セーブ1をロード", StepKind.LOAD),
            GuideStep("部室へ寄る", StepKind.CHOICE),
            GuideStep("屋上へ向かう", StepKind.CHOICE),
            GuideStep("ここでセーブ2", StepKind.SAVE),
            GuideStep("図書館で調べる", StepKind.CHOICE),
            GuideStep("公園を歩く", StepKind.CHOICE),
        )
        // Starting from step 0, a choice far ahead (past saves and loads) syncs right away.
        val tracker = GuideTracker(longRoute)
        assertEquals(1, tracker.index)
        tracker.observe(menu("図書館で調べる", "放っておく"), 0)
        assertEquals(8, tracker.index)
        assertTrue(tracker.detected)
        assertNotNull(tracker.seen)
        assertEquals(listOf("ここでセーブ2"), tracker.saveInstructions)
        // Leaving the menu moves on to the next choice.
        tracker.observe(rows(dialogue("静かな図書館だ。")), 1000)
        assertEquals(9, tracker.index)
    }

    @Test
    fun dropsInFromALoadStepAndReloadsEarlierSaves() {
        val steps = listOf(
            GuideStep("セーブ1をロード", StepKind.LOAD),
            GuideStep("花を見に行く", StepKind.CHOICE),
            GuideStep("家に帰る", StepKind.CHOICE),
            GuideStep("学校に残る", StepKind.CHOICE),
            GuideStep("屋上へ向かう", StepKind.CHOICE),
        )
        val tracker = GuideTracker(steps)
        assertEquals(0, tracker.index)
        // Dropped in past the first choice while waiting on a load step: syncs straight to step 4.
        tracker.observe(menu("屋上へ向かう", "教室に戻る"), 0)
        assertEquals(4, tracker.index)
        assertTrue(tracker.detected)
        // Finishing the route, then loading an earlier save: a unique earlier choice re-syncs back to it.
        tracker.observe(rows(dialogue("風が強い。")), 1000)
        assertTrue(tracker.complete)
        tracker.observe(menu("花を見に行く", "通り過ぎる"), 2000)
        assertEquals(1, tracker.index)
        assertTrue(tracker.detected)
    }

    @Test
    fun ignoresAmbiguousMenusAndPicksEarliestRepeatedChoice() {
        val ambiguous = listOf(
            GuideStep("花を見に行く", StepKind.CHOICE),
            GuideStep("はい", StepKind.CHOICE),
            GuideStep("家に帰る", StepKind.CHOICE),
            GuideStep("いいえ", StepKind.CHOICE),
        )
        val a = GuideTracker(ambiguous)
        // Both options on screen match different future steps: wait rather than guessing.
        a.observe(menu("はい", "いいえ"), 0)
        assertEquals(0, a.index)
        assertFalse(a.detected)

        val repeated = listOf(
            GuideStep("花を見に行く", StepKind.CHOICE),
            GuideStep("はい", StepKind.CHOICE),
            GuideStep("家に帰る", StepKind.CHOICE),
            GuideStep("はい", StepKind.CHOICE),
        )
        val r = GuideTracker(repeated)
        // Multiple future steps expect the exact same text ("はい"): pick the earliest and outline it.
        r.observe(menu("はい", "見送る"), 0)
        assertEquals(1, r.index)
        assertTrue(r.detected)
        assertNotNull(r.seen)

        // A lone short line (e.g. dialogue "はい。" sitting in an overlapping choice box) never triggers a jump,
        // while a 2-option boxed menu still syncs right away.
        val boxed = { lines: List<TextLine> -> Choices.rows(lines, size, size, boxed = true) }
        val overlap = GuideTracker(repeated)
        overlap.observe(boxed(listOf(piece("はい。", 780, width = 80, left = 200))), 0)
        assertEquals(0, overlap.index)
        assertFalse(overlap.detected)
        overlap.observe(boxed(listOf(piece("はい", 300, width = 80, left = 200), piece("見送る", 300, width = 120, left = 600))), 100)
        assertEquals(1, overlap.index)
        assertTrue(overlap.detected)
    }

    @Test
    fun aStepTakenByHandWaitsForTheOldMenuToGo() {
        val tracker = GuideTracker(route())
        tracker.observe(menu("花を見に行く", "家に帰る"), 0)
        tracker.next()
        assertEquals(2, tracker.index)
        // 家に帰る is in the old menu, still up: it is not the next choice seen.
        tracker.observe(menu("花を見に行く", "家に帰る"), 100)
        assertFalse(tracker.detected)
        tracker.observe(rows(dialogue("きれいな花だね。")), 200)
        tracker.observe(menu("家に帰る", "外へ出る"), 300)
        assertTrue(tracker.detected)
    }

    @Test
    fun knowsWhereTheAnswerIsOnTheScreen() {
        val tracker = GuideTracker(route())
        tracker.observe(menu("花を見に行く", "帰る"), 0)
        val seen = tracker.seen
        assertNotNull(seen)
        assertEquals(0.3, seen!!.y1, 1e-9)
        assertEquals(0.34, seen.y3, 1e-9)
        tracker.observe(rows(dialogue("きれいな花だね。")), 1000)
        assertNull(tracker.seen)
    }

    @Test
    fun inTheChoiceBoxEveryRowIsAnAnswer() {
        // Short answers, not lined up as a menu: outside a choice box they would not count.
        val steps = listOf(GuideStep("はい", StepKind.CHOICE), GuideStep("いいえ", StepKind.CHOICE))
        val boxed = { lines: List<TextLine> -> Choices.rows(lines, size, size, boxed = true) }
        val loose = listOf(piece("はい", 300, width = 80, left = 200), piece("いいえ", 300, width = 100, left = 600))
        assertNull(Choices.find(rows(*loose.toTypedArray()), "はい"))
        val tracker = GuideTracker(steps)
        tracker.observe(boxed(loose), 0)
        assertTrue(tracker.detected)
        // An empty box is the menu gone, though the dialogue is still on the screen.
        tracker.observe(boxed(emptyList()), 1000, blank = false)
        assertEquals(1, tracker.index)
    }

    @Test
    fun aSaveOrLoadNeedsNoPress() {
        val steps = listOf(
            GuideStep("セーブ1にセーブ", StepKind.SAVE),
            GuideStep("セーブ1をロード", StepKind.LOAD),
            GuideStep("学校に残る", StepKind.CHOICE),
        )
        val tracker = GuideTracker(steps)
        assertEquals(0, tracker.index)
        tracker.observe(rows(dialogue("放課後になった。")), 0)
        assertEquals(0, tracker.index)
        // The choice after them on the screen says both were done.
        tracker.observe(menu("学校に残る", "帰る"), 100)
        assertEquals(2, tracker.index)
        assertTrue(tracker.detected)
        tracker.back()
        assertEquals(0, tracker.index)
    }

    @Test
    fun theRouteEnds() {
        val tracker = GuideTracker(route(), 4)
        tracker.observe(menu("屋上へ向かう", "帰る"), 0)
        tracker.observe(rows(dialogue("風が強い。")), 1000)
        assertTrue(tracker.complete)
        assertNull(tracker.current)
    }
}
