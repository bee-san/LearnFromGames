// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.overlay

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.Display
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.beesan.lfg.ask.Explainer
import io.github.beesan.lfg.core.WheelAction
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.data.Note
import io.github.beesan.lfg.lookup.LookupLine
import io.github.beesan.lfg.lookup.storyLine
import io.github.beesan.lfg.ui.EntryLink
import io.github.beesan.lfg.ui.EntryScroller
import io.github.beesan.lfg.ui.LineRowUi
import io.github.beesan.lfg.ui.MainActivity
import io.github.beesan.lfg.ui.TalkUi

/** A row of the lines' screen: a kept line, text on screen that is not kept, or a note. */
internal class PanelRow(
    val key: String,
    val time: Long,
    val text: String,
    val saved: GameLine? = null,
    /** Its place among the state's lines while it is on screen, else -1. */
    val onScreen: Int = -1,
    val note: Note? = null,
)

/**
 * The lines' screen of a two-screen handheld: [LinesPanel] in a window of
 * its own. What it shows is worked out here, from the lookup, the lines
 * kept and what was asked of them, and handed to it whole as a [PanelUi].
 */
internal class OverlayPanelView(private val host: OverlayHost, context: Context) {
    /** The entry under the lines, which the controller's stick scrolls. */
    val entries = EntryScroller()
    private var ui by mutableStateOf(PanelUi())
    private val actions = Actions()
    val view = OverlayComposeView(context, { host.ownTouch() }) {
        LinesPanel(ui, actions, host.styles(), host.media, entries)
    }

    private var rows: List<PanelRow> = emptyList()

    /** The line touched last, which the sheet's Translate and Explain are about; until it is, the newest. */
    private var touched: String? = null
    private var newest: String? = null

    /** The key of the line the sheet is about, as the last refresh found it. */
    private var active: String? = null
    private var sheetWas = false
    private var endSignal = 0
    private var keepSignal = 0

    /** The row the word picked is in, as the last refresh found it: another is brought into sight. */
    private var pickedWas: String? = null

    fun show() = refresh()

    /** The game being read, as the top of the screen names it. */
    private fun title(): String = host.session?.first ?: host.state.lines.firstOrNull()?.gameName ?: "LearnFromGames"

    /** The game the panel is about, as its title names it. */
    fun titleNow(): String = title()

    /** The line on screen now that a note on the game is hung on: the newest kept one, for its picture. */
    private fun newestOnScreen(): LookupLine? = host.state.lines.storyLine()

    /** The lines, the notes among them, and the sheet under them, as they are now. */
    fun refresh() {
        val next = rowsNow()
        val current = next.lastOrNull { it.onScreen >= 0 }?.key
        val arrived = current != newest
        val tab = host.sheetTab
        val aboutLine = tab == OverlayHost.SheetTab.TRANSLATE || tab == OverlayHost.SheetTab.EXPLAIN
        if (arrived) {
            newest = current
            // A line being read in the sheet stays its subject when the game moves on.
            if (!aboutLine) touched = null
        }
        val same = next.size == rows.size && next.indices.all { next[it].key == rows[it].key }
        rows = next
        active = touched?.takeIf { key -> rows.any { it.key == key } }
            ?: rows.lastOrNull { it.saved != null && it.onScreen >= 0 }?.key ?: rows.lastOrNull { it.saved != null }?.key
        val lit = active.takeIf { aboutLine }

        val showEntry = host.entryOnPanel() && tab == null
        val sheet = when {
            tab == OverlayHost.SheetTab.RECAP -> recapSheet()
            tab != null -> answerSheet(tab)
            showEntry -> PanelSheet.Entry(
                if (host.state.selectedLine?.geometry == null) "FROM AN EARLIER LINE" else "ON SCREEN NOW",
                host.state.message.takeIf { host.state.entry != null },
            )
            else -> null
        }
        // New text: the list goes to its end, unless a line is being read in the sheet.
        // The sheet just opened: the line picked, or the one it is about, stays in sight just above it.
        val opened = sheet != null && !sheetWas
        sheetWas = sheet != null
        if (!same && arrived && lit == null) endSignal++
        val pickedRow = rows.firstOrNull(::picked)?.key
        val keep = lit ?: pickedRow
        // The controller stepping through earlier lines: the one it is in stays in sight.
        val stepped = pickedRow != null && pickedRow != pickedWas && lit == null
        pickedWas = pickedRow
        if (opened || stepped || (lit != null && !same)) keepSignal++

        ui = PanelUi(
            title = title(),
            stats = host.session?.second ?: "No reading yet this session",
            rows = rows.map { row -> rowUi(row, row.key == lit) },
            empty = "Waiting for text in the game. Each line appears here as it's read." +
                if (host.prefs().aiReady) "" else "\n\nAdd an OpenRouter key in Settings › Translation to translate and explain lines.",
            sheet = sheet,
            lookup = host.state,
            picking = host.picking,
            foot = if (host.state.controllerMode) host.hintsText(view.context) else "",
            lit = lit,
            endSignal = endSignal,
            keep = keep,
            keepSignal = keepSignal,
        )
    }

    private fun rowUi(row: PanelRow, lit: Boolean): LineRowUi {
        val id = row.saved?.id
        val mark = picked(row)
        return LineRowUi(
            key = row.key,
            time = row.time,
            text = row.text,
            // The translation is short: it stays under its line. What went wrong, or that it is being asked, is in the sheet.
            translation = id?.let { host.translations[it]?.text } ?: row.saved?.translation,
            card = row.saved?.noteIds?.isNotEmpty() == true,
            explained = id != null && host.conversation(id) != null,
            questions = id?.let { host.conversation(it)?.turns?.size } ?: 0,
            current = row.onScreen >= 0,
            lit = lit,
            markStart = if (mark) host.state.spanStart else 0,
            markEnd = if (mark) host.state.markEnd else 0,
            note = row.note,
        )
    }

    /** The kept line the sheet's Translate and Explain are about; null when it is text on screen that is not kept. */
    private fun sheetLine(): GameLine? = rows.firstOrNull { it.key == active }?.saved

    /** The line's translation or explanation: the answer, that it is being written, or what went wrong. */
    private fun answerSheet(tab: OverlayHost.SheetTab): PanelSheet.Answer {
        val line = sheetLine()
        val translating = tab == OverlayHost.SheetTab.TRANSLATE
        // Translate needs no key: without one, lines are translated on the device.
        val ai = if (translating) host.prefs().translateReady else host.prefs().aiReady
        val asked = line?.let { (if (translating) host.translations else host.explanations)[it.id] }
        val talk = line?.takeIf { !translating }?.let { host.conversation(it.id) }
        val known = if (translating) asked?.text ?: line?.translation?.ifBlank { null } else talk?.explanation
        val confirm = talk != null && host.confirmAgain == line?.id
        val name = tab.label
        val writing = asked?.writing
        val text = when {
            line == null -> "This text wasn't saved to your history, so it can't be asked about."
            asked?.error != null -> asked.error
            writing != null -> writing
            asked?.busy == true && known == null -> if (translating) "Translating…" else "Explaining…"
            known != null -> known
            !ai -> "$name uses the model in Settings › Translation, with your OpenRouter key. Tap LFG to add one."
            else -> ""
        }
        return PanelSheet.Answer(
            tab, text,
            tone = if (asked?.error != null) Tone.ACCENT else if (known == null && writing == null) Tone.DIM else Tone.TEXT,
            again = if (!ai || line == null) null else if (asked?.busy == true) "$name…" else if (known != null) "$name again" else name,
            againEnabled = asked?.busy != true,
            key = "$tab:${line?.id}",
            talk = talk?.takeIf { asked?.busy != true }?.let { host.talkUi(line!!.id, it) },
            canAsk = ai && talk != null && !talk.full && asked?.busy != true && host.moreAsked[line?.id]?.busy != true,
            confirm = if (confirm && talk != null) host.startOver(talk) else null,
        )
    }

    /** The newest kept line of the game the panel is showing, if any. */
    private fun recapGameLine(): GameLine? {
        val name = title()
        return host.history.firstOrNull { it.gameName == name } ?: host.frontLine?.takeIf { it.gameName == name }
    }

    /** The recap's three choices, and the one chosen: its text, that it is being written, or what went wrong. */
    private fun recapSheet(): PanelSheet.Recap {
        val ai = host.prefs().aiReady
        val busy = host.recaps.values.any { it.busy }
        // Only this game's recap: another's stays with it.
        val chosen = host.recapOf?.takeIf { host.recapGameName == title() }
        val answer = chosen?.let { host.recaps[it] }
        val gameId = recapGameLine()?.gameId ?: host.recapGame?.takeIf { host.recapGameName == title() }
        val text = when {
            !ai -> "Recaps use the model in Settings › Translation, with your OpenRouter key. Tap LFG to add one."
            chosen == null -> "Which recap? The current scene, the last session, or the story so far. " +
                "Each uses only what you've read, so nothing ahead is spoiled."
            answer?.error != null -> answer.error
            answer?.writing != null -> answer.writing!!
            answer?.text != null -> answer.text
            else -> "Writing…"
        }
        val talk = if (ai && gameId != null) host.recapTalkUi(gameId) else null
        return PanelSheet.Recap(
            choices = if (!ai) emptyList() else OverlayHost.RecapOf.recaps.map { what ->
                RecapChoice(what, if (host.recaps[what]?.busy == true) what.label + "…" else what.label, chosen = what == chosen, enabled = !busy)
            },
            text = text,
            tone = if (answer?.error != null && ai) Tone.ACCENT else if ((answer?.text == null && answer?.writing == null) || !ai) Tone.DIM else Tone.TEXT,
            key = "recap:$gameId:$chosen",
            talk = talk,
            canAsk = ai && gameId != null && !busy && talk?.full != true && host.recapMoreAsked[gameId]?.busy != true,
            canClear = talk?.turns?.isNotEmpty() == true,
        )
    }

    /** A tab chosen: the sheet opens on it, and a line not yet translated or explained is asked about at once. */
    private fun pickTab(tab: OverlayHost.SheetTab) {
        host.confirmAgain = null
        host.openSheet(tab)
        val line = sheetLine() ?: return
        if (!(if (tab == OverlayHost.SheetTab.TRANSLATE) host.prefs().translateReady else host.prefs().aiReady)) return
        when (tab) {
            OverlayHost.SheetTab.TRANSLATE -> if (host.translations[line.id]?.let { it.text ?: it.error } == null && line.translation.isNullOrBlank()) host.ask(line.id, OverlayHost.Ask.TRANSLATE)
            OverlayHost.SheetTab.EXPLAIN -> if (host.conversation(line.id) == null && host.explanations[line.id]?.error == null) host.ask(line.id, OverlayHost.Ask.EXPLAIN)
            OverlayHost.SheetTab.RECAP -> Unit
        }
    }

    private fun picked(row: PanelRow): Boolean {
        val line = host.state.selectedLine?.takeIf { host.state.selected } ?: return false
        return if (row.onScreen >= 0) host.state.line == row.onScreen else row.saved != null && line.lineId == row.key
    }

    /** This game's newest lines, oldest first, with its notes among them at their time. */
    private fun rowsNow(): List<PanelRow> {
        val screen = host.state.lines.withIndex().filter { it.value.geometry != null }
        val game = screen.firstOrNull()?.value?.gameName ?: host.state.lines.firstOrNull()?.gameName ?: host.session?.first
        val kept = host.history.filter { it.gameName == game }.take(OverlayHost.HISTORY_SHOWN)
        val out = ArrayList<PanelRow>()
        // Oldest first before sorting by time: pieces kept from one look at the screen share a time, and stay top to bottom.
        for (line in kept.asReversed()) {
            val at = screen.firstOrNull { it.value.lineId == line.id }
            // On screen: its text as the screen has it, which the picked word's place is counted in.
            out += PanelRow(line.id, line.createdAt, at?.value?.text ?: line.lineText, saved = line, onScreen = at?.index ?: -1)
        }
        val since = kept.lastOrNull()?.createdAt
        if (since != null) for (n in host.notes) if (n.gameName == game && n.createdAt >= since) out += PanelRow("n:${n.id}", n.createdAt, n.text, note = n)
        out.sortBy { it.time }
        // Text on screen that is not a kept line (a menu, an ordinary app) comes last, while none of it is.
        if (out.none { it.onScreen >= 0 }) {
            val now = System.currentTimeMillis()
            screen.take(OverlayHost.UNKEPT_SHOWN).forEach {
                // Kept as a menu's text, it has a row all the same, which Translate and Explain can be asked about.
                val kept = it.value.row?.takeIf { row -> row.id == it.value.lineId } ?: it.value.lineId?.let { id ->
                    GameLine(
                        id = id, gameId = it.value.gameId.orEmpty(), gameName = it.value.gameName, lineText = it.value.text, timestamp = now / 1000.0,
                        screenshotPath = it.value.framePath, createdAt = now, lastModified = now, source = it.value.source,
                        charCount = it.value.text.codePointCount(0, it.value.text.length), interfaceText = true,
                    )
                }
                out += PanelRow("s:${it.index}:${it.value.text}", now, it.value.text, saved = kept, onScreen = it.index)
            }
        }
        return out
    }

    private inner class Actions : PanelActions {
        override fun tapCharacter(key: String, index: Int) {
            val row = rows.firstOrNull { it.key == key } ?: return
            touched = row.key
            host.pickedOnPanel = true
            if (row.onScreen >= 0) host.controller.select(row.onScreen, index)
            else row.saved?.let { host.controller.lookIn(host.lookupLine(it), index) }
            refresh()
        }

        /** A touch beside a line: the sheet about it, on the tab it is on, else on what it lacks. */
        override fun touchRow(key: String) {
            val row = rows.firstOrNull { it.key == key } ?: return
            touched = row.key
            val translated = row.saved?.let { host.translations[it.id]?.text ?: it.translation?.ifBlank { null } } != null
            pickTab(host.sheetTab.takeIf { it == OverlayHost.SheetTab.TRANSLATE || it == OverlayHost.SheetTab.EXPLAIN } ?: if (translated) OverlayHost.SheetTab.EXPLAIN else OverlayHost.SheetTab.TRANSLATE)
        }

        override fun tab(tab: OverlayHost.SheetTab) = pickTab(tab)

        /** Note in the sheet: on the line it is about, or on the game from the recap. */
        override fun noteTab() {
            val line = sheetLine()
            if (host.sheetTab == OverlayHost.SheetTab.RECAP || line == null) host.beginNote(OverlayHost.Noting(newestOnScreen(), null), "Diary note for " + title())
            else host.beginNote(OverlayHost.Noting(host.lookupLine(line), null), "Diary note for this line")
        }

        override fun closeSheet() {
            host.confirmAgain = null
            if (host.sheetTab != null) host.openSheet(null) else host.controller.clear()
        }

        override fun again() {
            val line = sheetLine() ?: return
            if (host.sheetTab == OverlayHost.SheetTab.EXPLAIN) host.explainAgain(line.id) else host.ask(line.id, OverlayHost.Ask.TRANSLATE)
        }

        override fun keep() {
            host.confirmAgain = null
            refresh()
        }

        override fun askMore(question: String) {
            sheetLine()?.let { host.askMore(it.id, question) }
        }

        /** Written on the app's own page, which has the keyboard: nothing drawn over other apps can have it above it. */
        override fun typeMore() {
            val line = sheetLine() ?: return
            host.openApp(
                Intent(MainActivity.ACTION_ASK_LINE)
                    .putExtra(MainActivity.EXTRA_LINE, line.id),
            )
        }

        /** Asks for a recap of the game being read, which its newest kept line names. */
        override fun recap(what: OverlayHost.RecapOf) {
            host.askRecapOf(recapGameLine(), what)
        }

        private fun currentRecapText(): String? {
            val chosen = host.recapOf?.takeIf { host.recapGameName == title() } ?: return null
            return host.recaps[chosen]?.text
        }

        override fun askRecapMore(question: String) {
            val gameId = recapGameLine()?.gameId ?: host.recapGame?.takeIf { host.recapGameName == title() } ?: return
            host.askRecapMore(gameId, title(), question, currentRecapText())
        }

        override fun typeRecapMore() {
            val gameId = recapGameLine()?.gameId ?: host.recapGame?.takeIf { host.recapGameName == title() } ?: return
            host.openApp(
                Intent(MainActivity.ACTION_ASK_RECAP)
                    .putExtra(MainActivity.EXTRA_GAME, gameId)
                    .putExtra(MainActivity.EXTRA_RECAP_TEXT, currentRecapText()),
            )
        }

        override fun clearRecapTalk() {
            val gameId = recapGameLine()?.gameId ?: host.recapGame?.takeIf { host.recapGameName == title() } ?: return
            host.clearRecapTalk(gameId)
        }

        override fun crop() {
            if (host.picking) host.closePicker() else if (host.gameInFront) host.onPickBox(false, false, 1, false)
        }

        override fun recapButton() = host.openSheet(if (host.sheetTab == OverlayHost.SheetTab.RECAP) null else OverlayHost.SheetTab.RECAP)

        override fun note() = host.beginNote(OverlayHost.Noting(newestOnScreen(), null), "Diary note for " + title())

        override fun openApp() = host.openApp()

        override fun entryLink(link: EntryLink, index: Int) = host.onEntryLink(link, index)
    }
}

internal fun OverlayHost.renderPanel(displayId: Int) {
    if (displayId != panelDisplay) {
        panel?.remove()
        panel = null
        panelDisplay = displayId
    }
    // Not over the app's own pages, opened from here: they are on this screen to be used.
    val opening = SystemClock.uptimeMillis() - appOpenedAt < OverlayHost.APP_OPENING_MS
    if (!gameInFront || displayId in ownApp || opening) {
        panel?.hide()
        return
    }
    val host = manager(displayId) ?: return
    val size = bounds(displayId) ?: return
    val view = panelView?.takeIf { panel != null } ?: OverlayPanelView(this, host.first).also { panelView = it }
    val win = panel ?: Win(view.view, host.second, OverlayHost.PANEL_FLAGS).also { panel = it }
    view.show()
    win.place(0, 0, size.width, size.height)
}

/**
 * A kept line of the game being read that is not on screen: the one before [from] when [older], else the one
 * after it; with [from] null, the newest. The same lines as the lines' screen lists, newest first here.
 */
internal fun OverlayHost.earlierLine(from: LookupLine?, older: Boolean): LookupLine? {
    val screen = state.lines.filter { it.geometry != null }
    val game = screen.firstOrNull()?.gameName ?: from?.gameName ?: state.lines.firstOrNull()?.gameName ?: session?.first ?: return null
    val shown = screen.mapNotNull { it.lineId }.toSet()
    val kept = history.filter { it.gameName == game && it.id !in shown }.take(OverlayHost.HISTORY_SHOWN)
    return io.github.beesan.lfg.lookup.EarlierLines.step(kept.map { it.id }, from?.lineId, from != null, older)
        ?.let { id -> kept.first { it.id == id } }?.let { lookupLine(it) }
}

internal fun OverlayHost.lookupLine(line: GameLine) = LookupLine(line.lineText, line.id, picture(line), line.gameName, gameId = line.gameId)

/** The screen's picture is cleared after a while; the line's own picture stays and stands in for it. */
internal fun OverlayHost.picture(line: GameLine): String? =
    line.screenshotPath?.takeIf { java.io.File(it).isFile } ?: line.cropPath?.takeIf { java.io.File(it).isFile }

/** The app's own window, on the screen the lines are on. */
internal fun OverlayHost.openApp(asking: Intent? = null) {
    val intent = (asking ?: Intent()).setClass(service, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val options = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(panelDisplay.takeIf { it != Display.INVALID_DISPLAY } ?: Display.DEFAULT_DISPLAY)
    try {
        service.startActivity(intent, options.toBundle())
    } catch (e: Exception) {
        Log.w(OverlayHost.TAG, "open app", e)
        return
    }
    // The lines give way now; if the app's page never comes to the front, they are back when the wait is over.
    appOpenedAt = SystemClock.uptimeMillis()
    render()
    handler.postDelayed({ render() }, OverlayHost.APP_OPENING_MS + 50)
}

/** What was asked about [lineId] after its explanation, with the question waiting for its answer. */
internal fun OverlayHost.talkUi(lineId: String, talk: Explainer.Conversation): TalkUi {
    val more = moreAsked[lineId]
    return TalkUi(
        turns = talk.turns, asking = more?.question, error = more?.error, answering = more?.partial?.takeIf { more.busy },
        suggestions = if (more?.busy == true || talk.full) emptyList() else talk.suggestions, full = talk.full,
    )
}

internal fun OverlayHost.startOver(talk: Explainer.Conversation) =
    "Start over? " + (if (talk.turns.size == 1) "Your follow-up question" else "Your ${talk.turns.size} follow-up questions") + " will be cleared too."

/** The conversation about a line changed: wherever it shows is drawn again. */
internal fun OverlayHost.talkChanged() {
    panelView?.refresh()
    if (cardFor == WheelAction.EXPLAIN) render()
}

/** Explain again: asked twice of a line with questions, which go with the explanation they were asked of. */
internal fun OverlayHost.explainAgain(lineId: String) {
    if (explanations[lineId]?.busy == true) return
    if ((conversation(lineId)?.turns?.size ?: 0) > 0 && confirmAgain != lineId) {
        confirmAgain = lineId
        talkChanged()
        return
    }
    confirmAgain = null
    moreAsked.remove(lineId)
    ask(lineId, OverlayHost.Ask.EXPLAIN)
    if (cardFor == WheelAction.EXPLAIN) render()
}

internal fun OverlayHost.askMore(lineId: String, question: String) {
    val asked = question.trim()
    val talk = conversation(lineId) ?: return
    if (asked.isEmpty() || talk.full || moreAsked[lineId]?.busy == true || explanations[lineId]?.busy == true) return
    confirmAgain = null
    moreAsked[lineId] = OverlayHost.More(asked, busy = true)
    askCursor = 0
    talkChanged()
    onAskMore(lineId, asked)
}

/** What was asked about [gameId]'s recap, with any question still waiting for its answer. */
internal fun OverlayHost.recapTalkUi(gameId: String): TalkUi {
    val talk = recapTalk(gameId)
    val more = recapMoreAsked[gameId]
    return TalkUi(
        turns = talk.turns,
        asking = more?.question,
        error = more?.error,
        answering = more?.partial?.takeIf { more.busy },
        suggestions = if (more?.busy == true || talk.full) emptyList() else talk.suggestions,
        full = talk.full,
        fullMessage = "You've reached the ${io.github.beesan.lfg.ask.Recapper.MAX_QUESTIONS}-question limit for this recap. Clear the chat to start over.",
    )
}

internal fun OverlayHost.askRecapMore(gameId: String, gameName: String, question: String, recapText: String?) {
    val asked = question.trim()
    val talk = recapTalk(gameId)
    if (asked.isEmpty() || talk.full || recapMoreAsked[gameId]?.busy == true || recaps.values.any { it.busy }) return
    recapMoreAsked[gameId] = OverlayHost.More(asked, busy = true)
    askCursor = 0
    onRecapTalkChanged()
    onAskRecapMore(gameId, gameName, asked, recapText)
}

internal fun OverlayHost.clearRecapTalk(gameId: String) {
    recapMoreAsked.remove(gameId)
    onClearRecapTalk(gameId)
    onRecapTalkChanged()
}

internal fun OverlayHost.answers(what: OverlayHost.Ask) = if (what == OverlayHost.Ask.TRANSLATE) translations else explanations

/** The answer sheet opens on [tab], in place of a word's entry, or goes down for null. */
internal fun OverlayHost.openSheet(tab: OverlayHost.SheetTab?) {
    sheetTab = tab
    if (tab != null && state.selected) controller.clear()
    render()
}

/**
 * Asks for a recap of the game whose newest kept line is [line], on the
 * lines' screen or in the wheel's card; null when nothing has been read in it.
 */
internal fun OverlayHost.askRecapOf(line: GameLine?, what: OverlayHost.RecapOf) {
    if (recaps.values.any { it.busy }) {
        // Queued only when it is not the one being written already: a second press would pay for it twice.
        if (what == OverlayHost.RecapOf.NEXT && line != null && recaps[OverlayHost.RecapOf.NEXT]?.busy != true) nextWaiting = line
        return
    }
    if (line == null || recapGame != line.gameId) {
        // Another game's recaps, and the choice made in it, are not this one's.
        recaps.clear()
        recapOf = null
        recapGame = line?.gameId
        // With nothing read, the panel's game is still the one the message is about.
        recapGameName = line?.gameName ?: panelView?.titleNow()
    }
    if (what != OverlayHost.RecapOf.NEXT) recapOf = what
    if (line == null) {
        recaps[what] = OverlayHost.Answer(error = "Nothing has been read in this game yet.")
    } else {
        recaps[what] = OverlayHost.Answer(recaps[what]?.text, busy = true)
        onRecapAsked(line.gameId, line.gameName, what)
    }
    panelView?.refresh()
    if (cardFor == WheelAction.RECAP || cardFor == WheelAction.NEXT) render()
}

internal fun OverlayHost.ask(lineId: String, what: OverlayHost.Ask) {
    val asked = answers(what)
    if (asked[lineId]?.busy == true) return
    asked[lineId] = OverlayHost.Answer(asked[lineId]?.text, busy = true)
    panelView?.refresh()
    onAsk(lineId, what)
}
