// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.overlay

import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.lookup.LookupLine

/** A row of the lines' screen: a kept line, or text on screen that is not kept. */
internal class PanelRow(
    val key: String,
    val time: Long,
    val text: String,
    val saved: GameLine? = null,
    /** Its place among the state's lines while it is on screen, else -1. */
    val onScreen: Int = -1,
)

/**
 * Which lines the lines' screen lists: the game's last kept lines, and after
 * them the text on screen that is not kept, as an ordinary app's is, while no
 * kept line is on screen.
 *
 * A menu's text ([LookupLine.menu]) is never listed. It is not reading, and a
 * title menu's items pushed the last line of dialogue out of sight, afresh
 * each time the menu was read. It is still looked up on the game itself.
 */
internal class PanelRows {
    /** When each text that is not kept was first listed: it keeps that time for as long as it is on screen. */
    private var since: Map<String, Long> = emptyMap()

    /** [game]'s rows, oldest first: [lines] are the state's, [history] the lines kept of every game, newest first. */
    fun of(lines: List<LookupLine>, history: List<GameLine>, game: String?, nowMs: Long): List<PanelRow> {
        val screen = lines.withIndex().filter { it.value.geometry != null }
        val out = ArrayList<PanelRow>()
        // Oldest first before sorting by time: pieces kept from one look at the screen share a time, and stay top to bottom.
        for (line in history.filter { it.gameName == game }.take(OverlayHost.HISTORY_SHOWN).asReversed()) {
            val at = screen.firstOrNull { it.value.lineId == line.id }
            // On screen: its text as the screen has it, which the picked word's place is counted in.
            out += PanelRow(line.id, line.createdAt, at?.value?.text ?: line.lineText, saved = line, onScreen = at?.index ?: -1)
        }
        out.sortBy { it.time }
        val unkept = if (out.any { it.onScreen >= 0 }) emptyList() else screen.filter { !it.value.menu }.take(OverlayHost.UNKEPT_SHOWN)
        val times = HashMap<String, Long>()
        for ((index, line) in unkept) {
            val time = times.getOrPut(line.text) { since[line.text] ?: nowMs }
            // Kept, but not among [history] yet: it has a row all the same, which Translate and Explain can be asked about.
            val kept = line.row?.takeIf { it.id == line.lineId } ?: line.lineId?.let { id ->
                GameLine(
                    id = id, gameId = line.gameId.orEmpty(), gameName = line.gameName, lineText = line.text, timestamp = time / 1000.0,
                    screenshotPath = line.framePath, createdAt = time, lastModified = time, source = line.source,
                    charCount = line.text.codePointCount(0, line.text.length),
                )
            }
            out += PanelRow("s:$index:${line.text}", time, line.text, saved = kept, onScreen = index)
        }
        since = times
        return out
    }
}
