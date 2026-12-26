// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.Held
import io.github.beesan.lfg.core.KeptLine
import io.github.beesan.lfg.core.LineSorter
import io.github.beesan.lfg.core.Part
import io.github.beesan.lfg.core.TextLine
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.lookup.LookupLine
import io.github.beesan.lfg.overlay.PanelRow
import io.github.beesan.lfg.overlay.PanelRows
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which lines the lines' screen lists: the game's lines, never a menu's text. */
class PanelRowsTest {
    private val title = "千恋＊万花"

    /** Senren Banka's title menu, as it was listed on a Thor on 2026-11-22. */
    private val titleMenu = listOf("つづきから", "前回のつづきから", "ホフローチャート", "エクストラモード", "アフターストーリー", "システム設定", "ゲームの終了")

    /** A game read as the pipeline reads one, and the lines' screen beside it, by a clock of the test's own. */
    private inner class Played {
        private val sorter = LineSorter()
        private val rows = ArrayList<GameLine>()
        private val panel = PanelRows()
        private var screen = emptyList<LookupLine>()

        /** The lines kept, newest first, as the store gives them. */
        val history get() = rows.filter { !it.interfaceText }.asReversed()

        fun read(pieces: List<String>, nowMs: Long): List<PanelRow> = runBlocking {
            val places = pieces.indices.map { Box(100, 100 * it, 700, 100 * it + 60) }
            val known = rows.filter { it.interfaceText }.mapTo(HashSet()) { it.lineText }
            val sorted = sorter.sort(pieces, history.map { KeptLine(it.id, it.lineText, it.createdAt) }, known, places = places)
            val saved = pieces.mapIndexed { i, text ->
                when (val part = sorted.parts[i].single()) {
                    is Part.Same -> rows.first { it.id == part.id }
                    is Part.Grown -> error("nothing here is typed out")
                    is Part.New -> line("r${rows.size}", text, nowMs, menu = part.interfaceText).also { rows += it }
                }
            }
            sorter.shown(pieces, saved.mapIndexed { i, row -> listOf(Held(0, pieces[i].length, row.id, row.lineText, row.interfaceText)) }, sorted.menu, places)
            screen = pieces.mapIndexed { i, text -> onScreen(text, saved[i], places[i]) }
            listed(nowMs)
        }

        fun listed(nowMs: Long) = panel.of(screen, history, title, nowMs)
    }

    private fun line(id: String, text: String, at: Long, menu: Boolean = false, game: String = title) = GameLine(
        id = id, gameId = game, gameName = game, lineText = text, timestamp = at / 1000.0, createdAt = at, lastModified = at,
        source = "ocr", charCount = text.length, interfaceText = menu,
    )

    private fun onScreen(text: String, row: GameLine?, box: Box = Box(0, 0, 100, 20)) =
        LookupLine(text, row?.id, null, title, TextLine(text, box, emptyList()), gameId = title, menu = row?.interfaceText == true, row = row)

    private fun List<PanelRow>.texts() = map { it.text }
    private fun List<PanelRow>.asShown() = map { Triple(it.key, it.time, it.text) }

    @Test
    fun aTitleMenuListsNothing() {
        assertTrue(Played().read(titleMenu, 1_000).isEmpty())
    }

    @Test
    fun theLastLineStaysWhileAMenuIsUp() {
        val game = Played()
        game.read(listOf("今日から俺は動かなくてはならないのだ。"), 1_000)
        val before = game.read(listOf("芳乃「おはようございます、将臣さん」"), 2_000)
        val menu = game.read(titleMenu, 3_000)
        assertEquals(before.asShown(), menu.asShown())
        // It is not on the screen any more, so it is no longer shown as the line that is.
        assertTrue(before.last().onScreen >= 0)
        assertTrue(menu.none { it.onScreen >= 0 })
    }

    @Test
    fun aMenuDrawnAgainChangesNothing() {
        val game = Played()
        val before = game.read(listOf("芳乃「おはようございます、将臣さん」"), 1_000).asShown()
        assertEquals(before, game.read(titleMenu, 2_000).asShown())
        // One item read otherwise this time, as フローチャート was; then the menu as it was, and gone.
        assertEquals(before, game.read(titleMenu.map { if (it == "ホフローチャート") "フローチャート" else it }, 3_000).asShown())
        assertEquals(before, game.read(titleMenu, 4_000).asShown())
        assertEquals(before, game.read(emptyList(), 5_000).asShown())
        assertEquals(1, game.history.size)
    }

    @Test
    fun theNextLineAfterAMenuIsListed() {
        val game = Played()
        game.read(titleMenu, 1_000)
        val rows = game.read(listOf("芳乃「おはようございます、将臣さん」"), 2_000)
        assertEquals(listOf("芳乃「おはようございます、将臣さん」"), rows.texts())
        assertEquals(0, rows.single().onScreen)
    }

    @Test
    fun aLineBesideAMenusTextIsListedAlone() {
        val told = line("a", "そこに立っていたのは、妹だった。", 1_000)
        val screen = listOf(onScreen("セーブ", line("m", "セーブ", 500, menu = true)), onScreen(told.lineText, told))
        // Before the store has given the line back, and after.
        assertEquals(listOf(told.lineText), PanelRows().of(screen, emptyList(), title, 1_000).texts())
        val rows = PanelRows().of(screen, listOf(told), title, 1_000)
        assertEquals(listOf(told.lineText), rows.texts())
        // Its place among everything on the screen, which a tap on it looks up in.
        assertEquals(1, rows.single().onScreen)
    }

    @Test
    fun textThatIsNotKeptIsListedWithTheTimeItCame() {
        val panel = PanelRows()
        val page = listOf(onScreen("駅前のパン屋", null), onScreen("毎朝七時に開店", null))
        val first = panel.of(page, emptyList(), title, 1_000)
        assertEquals(listOf("駅前のパン屋", "毎朝七時に開店"), first.texts())
        // Worked out again a minute later, it is the same list with the same times.
        assertEquals(first.asShown(), panel.of(page, emptyList(), title, 61_000).asShown())
        // More text comes with its own time, and what left and came back is new.
        val more = panel.of(page.take(1) + onScreen("本日休業", null), emptyList(), title, 90_000)
        assertEquals(listOf(1_000L, 90_000L), more.map { it.time })
        assertEquals(listOf(1_000L, 95_000L), panel.of(page, emptyList(), title, 95_000).map { it.time })
    }

    @Test
    fun onlyTheGamesOwnLinesAreListedOldestFirst() {
        val history = listOf(line("c", "三つ目", 3_000), line("x", "別のゲーム", 2_500, game = "CLANNAD"), line("b", "二つ目", 2_000), line("a", "一つ目", 2_000))
        assertEquals(listOf("一つ目", "二つ目", "三つ目"), PanelRows().of(emptyList(), history, title, 9_000).texts())
    }
}
