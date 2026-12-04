// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.overlay

import android.content.Intent
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import io.github.beesan.lfg.ask.Explainer
import io.github.beesan.lfg.core.WheelAction
import io.github.beesan.lfg.core.WheelSlice
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.names.VnQuestion
import io.github.beesan.lfg.ui.MainActivity

/** A note or a question is being written in the card: it has the focus, for the keyboard. */
internal fun OverlayHost.cardTyping() = cardFor == WheelAction.NOTE || (cardFor == WheelAction.ASK && prefs().aiReady && prefs().ask) ||
    ((cardFor == WheelAction.EXPLAIN || cardFor == WheelAction.RECAP) && explainTyping)

internal fun OverlayHost.closeCard() {
    if (cardFor == null) return
    if (cardFor == WheelAction.NOTE) {
        endNote()
        return
    }
    cardFor = null
    explainTyping = false
    confirmAgain = null
    cardScrollSpeed = 0f
    handler.removeCallbacks(cardScroller)
    card?.setFocusable(false)
    card?.hide()
}

/** Asks the model what [slice] asks of the line the wheel acts on, anew with [again]. */
internal fun OverlayHost.askLine(slice: WheelSlice, again: Boolean = false) {
    val id = wheelLine?.lineId ?: return
    val key = id to lineKey(slice)
    val had = lineAnswers[key]
    if (had?.busy == true || (!again && had?.text != null)) return
    lineAnswers[key] = OverlayHost.Answer(had?.text, busy = true)
    onAskLine(id, slice)
}

/** The card for [action], asking for its answer if there is none yet. */
internal fun OverlayHost.openCard(action: WheelAction) {
    cardFor = action
    explainTyping = false
    confirmAgain = null
    askCursor = 0
    recapCursor = recapOf?.ordinal ?: 0
    val id = wheelLine?.lineId
    val ai = prefs().aiReady
    when (action) {
        WheelAction.TRANSLATE -> if (prefs().translateReady && id != null && translations[id]?.text == null && savedTranslation(id) == null) ask(id, OverlayHost.Ask.TRANSLATE)
        WheelAction.EXPLAIN -> if (ai && id != null && conversation(id) == null) ask(id, OverlayHost.Ask.EXPLAIN)
        // On two screens the question is written on LFG's Ask page there, which has the keyboard.
        WheelAction.ASK -> if (otherDisplay() != Display.INVALID_DISPLAY) {
            closeCard()
            putAwayWheel()
            openApp(Intent(MainActivity.ACTION_ASK_GAME).putExtra(MainActivity.EXTRA_GAME, gameLineNow()?.gameId))
            return
        } else if (gameAnswer?.busy != true) {
            // A fresh question each time, unless one is still being answered.
            gameAnswer = null
        }
        // Asked afresh each time: what to do changes as the game goes on.
        WheelAction.NEXT -> if (ai) gameLineNow()?.let { askRecapOf(it, OverlayHost.RecapOf.NEXT) }
        else -> if (action.asksOfLine && ai) cardSlice?.let { askLine(it) }
    }
    render()
}

/**
 * A question about the explained line or the recap is to be written. With one screen, in the card over the game, which
 * then has the keyboard. With two, on LFG's own page on the other screen: nothing drawn over other apps there has the
 * keyboard above it, and the card itself would have to leave that screen for the game's.
 */
internal fun OverlayHost.startTyping() {
    if (otherDisplay() == Display.INVALID_DISPLAY) {
        explainTyping = true
        render()
        return
    }
    val asking = when (cardFor) {
        WheelAction.EXPLAIN -> wheelLine?.lineId?.let { Intent(MainActivity.ACTION_ASK_LINE).putExtra(MainActivity.EXTRA_LINE, it) }
        WheelAction.RECAP -> gameLineNow()?.let { game ->
            val text = recapOf?.takeIf { recapGame == game.gameId }?.let { recaps[it]?.text }
            Intent(MainActivity.ACTION_ASK_RECAP).putExtra(MainActivity.EXTRA_GAME, game.gameId).putExtra(MainActivity.EXTRA_RECAP_TEXT, text)
        }
        else -> null
    } ?: return
    closeCard()
    putAwayWheel()
    openApp(asking)
}

/** L1 on a card: what its Again does by touch. The translation or the tile's answer anew, the explanation (after "Start over?"), the recap shown. */
internal fun OverlayHost.cardAgain() {
    val id = wheelLine?.lineId
    when (cardFor) {
        WheelAction.TRANSLATE -> if (id != null && prefs().translateReady && translations[id]?.busy != true) ask(id, OverlayHost.Ask.TRANSLATE)
        WheelAction.EXPLAIN -> if (id != null && prefs().aiReady && explanations[id]?.busy != true) explainAgain(id)
        WheelAction.RECAP -> gameLineNow()?.takeIf { prefs().aiReady && recaps.values.none { it.busy } }?.let { game ->
            recapOf?.takeIf { recapGame == game.gameId }?.let { askRecapOf(game, it) }
        }
        WheelAction.NEXT -> gameLineNow()?.takeIf { prefs().aiReady }?.let { askRecapOf(it, OverlayHost.RecapOf.NEXT) }
        else -> if (cardFor?.asksOfLine == true && prefs().aiReady) cardSlice?.let { askLine(it, again = true) }
    }
    render()
}

/** R1 on the recap's card: its follow-up questions cleared, as Clear chat does by touch. */
internal fun OverlayHost.cardClearChat() {
    if (cardFor != WheelAction.RECAP) return
    val game = gameLineNow() ?: return
    if (recapMoreAsked[game.gameId]?.busy == true || recapTalk(game.gameId).turns.isEmpty()) return
    clearRecapTalk(game.gameId)
    render()
}

internal fun OverlayHost.savedTranslation(lineId: String): String? = history.firstOrNull { it.id == lineId }?.translation?.ifBlank { null }

/** The newest kept line of the game the wheel was opened over: which game a recap or the lines are of. */
internal fun OverlayHost.gameLineNow(): GameLine? {
    val line = wheelLine
    return history.firstOrNull { line?.gameId != null && it.gameId == line.gameId }
        ?: (line?.gameName ?: session?.first)?.let { name -> history.firstOrNull { it.gameName == name } }
        ?: frontLine?.takeIf { front -> line?.gameId == null || line.gameId == front.gameId }
}

internal fun OverlayHost.askGame(question: String) {
    val asked = question.trim()
    if (asked.isEmpty() || gameAnswer?.busy == true) return
    gameAnswer = OverlayHost.Answer(busy = true)
    render()
    onAskGame(asked)
}

/**
 * The card opened from the wheel. On a two-screen handheld it fills the
 * screen the game is not on ([other]), where the lines are, unless the
 * app's own pages are there or something is typed in it: the keyboard
 * would be under it. Otherwise it is over the game, sized to what it says
 * and kept off the line it is about.
 */
internal fun OverlayHost.renderCard(other: Int) {
    val what = cardFor
    val vn = vnAsk?.takeIf { vnShown() }
    if ((what == null && vn == null) || !gameInFront) {
        card?.hide()
        return
    }
    val apart = vn == null && other != Display.INVALID_DISPLAY && other !in ownApp && !cardTyping()
    val displayId = if (apart) other else gameDisplay
    // A window is on one screen: on another, the card is made again there.
    if (displayId != cardDisplay) {
        card?.remove()
        card = null
        cardView = null
        cardDisplay = displayId
    }
    val host = manager(displayId) ?: return
    val context = host.first
    val screen = bounds(displayId) ?: return
    val view = cardView ?: AnswerCard(
        context,
        // From a question being written about a line or recap, back to its card.
        onClose = {
            if ((cardFor == WheelAction.EXPLAIN || cardFor == WheelAction.RECAP) && explainTyping) {
                explainTyping = false
                render()
            } else {
                putAwayWheel()
            }
        },
        onAsk = { text ->
            when (cardFor) {
                WheelAction.EXPLAIN -> {
                    explainTyping = false
                    wheelLine?.lineId?.let { askMore(it, text) }
                    render()
                }
                WheelAction.RECAP -> {
                    explainTyping = false
                    gameLineNow()?.let { game ->
                        val shown = recapOf?.takeIf { recapGame == game.gameId }?.let { recaps[it]?.text }
                        askRecapMore(game.gameId, game.gameName, text, shown)
                    }
                    render()
                }
                else -> askGame(text)
            }
        },
        onSaveNote = { text, keep -> saveNote(text, keep) },
        onNoteBack = { endNote(); render() },
    ).also { made ->
        cardView = made
        // A tap beside it puts it away, as one beside the entry does; not while writing, as the keyboard is beside it.
        made.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && !cardTyping()) putAwayWheel()
            event.actionMasked == MotionEvent.ACTION_OUTSIDE
        }
    }
    val win = card ?: Win(view, host.second, OverlayHost.POPUP_FLAGS).also { card = it }
    when {
        vn != null -> view.show(vnContent(vn))
        what != WheelAction.NOTE -> view.show(cardContent(what!!))
    }
    win.setFocusable(cardTyping())
    if (apart) {
        win.place(0, 0, screen.width, screen.height)
        return
    }
    val edge = context.dp(10f)
    if (vn != null) {
        // In the middle of the game, as tall as what it says.
        val width = minOf(context.dp(480f), screen.width - 2 * edge)
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val height = view.measuredHeight.coerceIn(context.dp(96f), screen.height - 2 * edge)
        win.place((screen.width - width) / 2, (screen.height - height) / 2, width, height)
        return
    }
    val landscape = screen.width > screen.height
    // Landscape: a box down the right of the screen, the whole height of it, so what it says has
    // room. Portrait: the width of the screen, as tall as what it says, above or below the line.
    val width = if (landscape) minOf(context.dp(480f), screen.width * 42 / 100) else screen.width - 2 * edge
    val most = if (landscape) screen.height - 2 * edge else screen.height * 62 / 100
    val height = if (what == WheelAction.NOTE) {
        minOf(most, context.dp(330f))
    } else if (landscape) {
        most
    } else {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        view.measuredHeight.coerceIn(context.dp(96f), most)
    }
    val x: Int
    val y: Int
    if (landscape) {
        x = screen.width - width - edge
        y = edge
    } else {
        // Above the line when it fits, else below, else at the top; with no line on screen, in the upper part.
        val line = wheelLine?.geometry?.rows?.reduceOrNull { a, b -> a.union(b) }
        val gap = context.dp(12f)
        x = edge
        y = when {
            line == null -> (screen.height - height) / 4
            line.top - gap - edge >= height -> line.top - gap - height
            screen.height - line.bottom - gap - edge >= height -> line.bottom + gap
            else -> edge
        }.coerceAtLeast(edge)
    }
    win.place(x, y, width, height)
}

/** The question over a new game: is it this visual novel? */
internal fun OverlayHost.vnContent(question: VnQuestion): CardContent {
    val swap = prefs().swapConfirm
    val confirm = if (swap) "B" else "A"
    val close = if (swap) "A" else "B"
    return CardContent(
        title = "New game · " + question.game,
        line = question.title,
        body = "Is this the visual novel? Then its cast is added, so names look up as characters.",
        bodyColor = Ink.DIM,
        asks = listOf(
            CardChoice("Use this cast", chosen = false, marked = false, enabled = true) { answerVn(true) },
            CardChoice("Not this game", chosen = false, marked = false, enabled = true) { answerVn(false) },
        ),
        hints = if (hasController()) "$confirm Use this cast    $close Not this game" else "",
        key = "vn:" + question.gameId,
        closable = false,
    )
}

/** What the card says for [what], as things stand. */
internal fun OverlayHost.cardContent(what: WheelAction): CardContent {
    val p = prefs()
    val confirm = if (p.swapConfirm) "B" else "A"
    val close = if (p.swapConfirm) "A" else "B"
    val pad = hasController()
    fun keys(text: String) = if (pad) text else ""
    val line = wheelLine
    val id = line?.lineId
    return when (what) {
        WheelAction.TRANSLATE, WheelAction.EXPLAIN -> {
            val translate = what == WheelAction.TRANSLATE
            val kind = if (translate) OverlayHost.Ask.TRANSLATE else OverlayHost.Ask.EXPLAIN
            val answer = id?.let { answers(kind)[it] }
            val talk = id?.takeIf { !translate }?.let(conversation)
            val known = if (translate) answer?.text ?: id?.let { savedTranslation(it) } else talk?.explanation
            val doing = if (translate) "translated" else "explained"
            // Translate needs no key: without one, lines are translated on the device.
            val ready = if (translate) p.translateReady else p.aiReady
            val otherReady = if (translate) p.aiReady else p.translateReady
            val (text, color) = when {
                line == null -> "Nothing has been read on this screen yet." to Ink.DIM
                id == null -> "This text wasn't saved to your history, so it can't be $doing." to Ink.DIM
                !ready -> "${what.label} uses the model in Settings › Translation, with your OpenRouter key." to Ink.DIM
                answer?.error != null -> answer.error to Ink.ACCENT
                answer?.writing != null -> answer.writing!! to Ink.TEXT
                answer?.busy == true && !translate -> "Explaining…" to Ink.DIM
                known != null -> known to Ink.TEXT
                else -> (if (translate) "Translating…" else "Explaining…") to Ink.DIM
            }
            val other = if (translate) WheelAction.EXPLAIN else WheelAction.TRANSLATE
            val usable = ready && id != null
            // The conversation about the line, once it is explained and not being explained anew.
            val said = talk?.takeIf { usable && answer?.busy != true }?.let { talkUi(id!!, it) }
            val startingOver = said != null && confirmAgain == id
            val typing = said != null && explainTyping
            val canAsk = said != null && !said.full && moreAsked[id]?.busy != true
            val asks = if (said == null || startingOver || typing) emptyList() else {
                val offered = said.suggestions.map { q -> q to { askMore(id!!, q) } } +
                    if (canAsk) listOf("Ask something else…" to { startTyping() }) else emptyList()
                askCursor = askCursor.coerceIn(0, (offered.size - 1).coerceAtLeast(0))
                offered.mapIndexed { i, (label, press) -> CardChoice(label, chosen = false, marked = pad && i == askCursor, enabled = true, onPress = press) }
            }
            cardAsks = asks
            cardCanType = asks.isNotEmpty() && canAsk
            val turns = said?.let { s ->
                s.turns.map { CardTurn(it.question, it.answer) } +
                    listOfNotNull(s.asking?.let { CardTurn(it, s.error ?: s.answering, if (s.error != null) Ink.ACCENT else Ink.TEXT) })
            }.orEmpty()
            val count = said?.turns?.size ?: 0
            CardContent(
                title = if (translate) "Translation" else "Explanation" + when (count) {
                    0 -> ""
                    1 -> " · 1 question"
                    else -> " · $count questions"
                },
                line = line?.text,
                question = typing,
                questionHint = "Ask about this line…",
                body = text,
                bodyColor = color,
                turns = turns,
                asks = asks,
                prompt = when {
                    startingOver -> startOver(talk!!)
                    said?.full == true -> "You've reached the ${Explainer.MAX_QUESTIONS}-question limit for this line. Use \"Again\" to start over."
                    else -> null
                },
                pills = when {
                    !usable -> emptyList()
                    // Only Close beside a question being written: there is little room over the keyboard.
                    typing -> emptyList()
                    startingOver -> listOf(
                        CardPill("Start over") { explainAgain(id!!) },
                        CardPill("Keep") { confirmAgain = null; render() },
                    )
                    else -> listOfNotNull(
                        CardPill(if (answer?.busy == true) "${what.label}…" else "Again", enabled = answer?.busy != true) {
                            if (translate) ask(id!!, kind) else explainAgain(id!!)
                            render()
                        },
                        CardPill(other.label) { openCard(other) }.takeIf { otherReady },
                    )
                },
                hints = keys(
                    when {
                        !usable -> "$close: Close"
                        !otherReady -> "$close: Close    ▲ ▼: Scroll"
                        translate -> "$confirm: ${other.label}    L1: Again    $close: Close    ▲ ▼: Scroll"
                        startingOver -> "$confirm: Start over    $close: Keep"
                        asks.isNotEmpty() -> "$confirm: Ask    X: Type your own    ▲ ▼: Choose    Stick: Scroll    Y: Translate    L1: Again    $close: Close"
                        else -> "$confirm: ${other.label}    $close: Close    ▲ ▼: Scroll"
                    },
                ),
                key = "$what:$id",
            )
        }
        WheelAction.RECAP -> {
            val game = gameLineNow()
            val mine = game != null && recapGame == game.gameId
            val busy = recaps.values.any { it.busy }
            val chosen = recapOf.takeIf { mine }
            val answer = chosen?.let { recaps[it] }
            val (text, color) = when {
                !p.aiReady -> "Recaps use the model in Settings › Translation, with your OpenRouter key." to Ink.DIM
                game == null -> "Nothing has been read in this game yet." to Ink.DIM
                chosen == null -> "Which recap? The current scene, the last session, or the story so far. " +
                    "Each uses only what you've read, so nothing ahead is spoiled." to Ink.DIM
                answer?.error != null -> answer.error to Ink.ACCENT
                answer?.writing != null -> answer.writing!! to Ink.TEXT
                answer?.text != null -> answer.text to Ink.TEXT
                else -> "Writing…" to Ink.DIM
            }
            val usable = p.aiReady && game != null
            val said = if (p.aiReady && game != null) recapTalkUi(game.gameId) else null
            val typing = said != null && explainTyping
            val canAsk = said != null && game != null && !busy && !said.full && recapMoreAsked[game.gameId]?.busy != true
            val asks = if (said == null || game == null || typing || busy) emptyList() else {
                val offered = said.suggestions.map { q -> q to { askRecapMore(game.gameId, game.gameName, q, answer?.text) } } +
                    if (canAsk) listOf("Ask about this recap…" to { startTyping() }) else emptyList()
                askCursor = askCursor.coerceIn(0, (offered.size - 1).coerceAtLeast(0))
                offered.mapIndexed { i, (label, press) -> CardChoice(label, chosen = false, marked = pad && i == askCursor, enabled = true, onPress = press) }
            }
            cardAsks = asks
            cardCanType = asks.isNotEmpty() && canAsk
            val turns = said?.let { s ->
                s.turns.map { CardTurn(it.question, it.answer) } +
                    listOfNotNull(s.asking?.let { CardTurn(it, s.error ?: s.answering, if (s.error != null) Ink.ACCENT else Ink.TEXT) })
            }.orEmpty()
            val count = said?.turns?.size ?: 0
            CardContent(
                title = "Recap" + when (count) {
                    0 -> ""
                    1 -> " · 1 question"
                    else -> " · $count questions"
                },
                question = typing,
                questionHint = "Ask about this recap…",
                choices = if (!p.aiReady || game == null || typing) emptyList() else OverlayHost.RecapOf.recaps.map { kind ->
                    CardChoice(
                        if (mine && recaps[kind]?.busy == true) kind.label + "…" else kind.label,
                        chosen = kind == chosen, marked = pad && kind.ordinal == recapCursor, enabled = !busy,
                    ) {
                        recapCursor = kind.ordinal
                        askRecapOf(game, kind)
                    }
                },
                body = text,
                bodyColor = color,
                turns = turns,
                asks = asks,
                prompt = if (said?.full == true) said.fullMessage else null,
                pills = if (p.aiReady && game != null && !typing && count > 0) listOf(CardPill("Clear chat", enabled = recapMoreAsked[game.gameId]?.busy != true) { clearRecapTalk(game.gameId) }) else emptyList(),
                hints = keys(
                    when {
                        !usable -> "$close: Close"
                        asks.isNotEmpty() -> "◀ ▶: Recap    $confirm: Generate/Ask    X: Type    ▲ ▼: Choose    L1: Again    R1: Clear chat    $close: Close"
                        else -> "◀ ▶: Choose    $confirm: Generate    L1: Again    $close: Close    ▲ ▼: Scroll"
                    },
                ),
                key = "recap:${game?.gameId}:$chosen",
            )
        }
        WheelAction.NEXT -> {
            val game = gameLineNow()
            val answer = recaps[OverlayHost.RecapOf.NEXT]?.takeIf { game != null && recapGame == game.gameId }
            val (text, color) = when {
                !p.aiReady -> "This uses the model in Settings › Translation, with your OpenRouter key." to Ink.DIM
                game == null -> "Nothing has been read in this game yet." to Ink.DIM
                answer?.writing != null && nextWaiting == null -> answer.writing!! to Ink.TEXT
                answer?.busy == true || nextWaiting != null -> "Thinking…" to Ink.DIM
                answer?.error != null -> answer.error to Ink.ACCENT
                answer?.text != null -> answer.text to Ink.TEXT
                else -> "Thinking…" to Ink.DIM
            }
            val usable = p.aiReady && game != null
            CardContent(
                title = "What am I meant to do?",
                body = text,
                bodyColor = color,
                pills = if (usable) listOf(CardPill("Again", enabled = answer?.busy != true) { askRecapOf(game, OverlayHost.RecapOf.NEXT) }) else emptyList(),
                hints = keys(if (usable) "$confirm: Again    $close: Close    ▲ ▼: Scroll" else "$close: Close"),
            )
        }
        WheelAction.ASK -> {
            val answer = gameAnswer
            val (text, color) = when {
                !p.aiReady -> "Ask uses the model in Settings › Translation, with your OpenRouter key." to Ink.DIM
                !p.ask -> "Turn on Ask in Settings › Translation." to Ink.DIM
                answer?.writing != null -> answer.writing!! to Ink.TEXT
                answer?.busy == true -> "Asking…" to Ink.DIM
                answer?.error != null -> answer.error to Ink.ACCENT
                answer?.text != null -> answer.text to Ink.TEXT
                else -> "Answered from walkthroughs and wikis on the web, without spoiling anything past what you've read." to Ink.DIM
            }
            CardContent(title = "Ask about this game", question = p.aiReady && p.ask, body = text, bodyColor = color)
        }
        WheelAction.LINES -> {
            val game = gameLineNow()
            val lines = if (game == null) emptyList() else history.filter { it.gameId == game.gameId }.take(OverlayHost.LINES_SHOWN).reversed()
            CardContent(
                title = "Lines" + (game?.gameName?.ifBlank { null }?.let { " · $it" } ?: ""),
                rows = lines.map {
                    CardRow(clock.format(java.util.Date(it.createdAt)), it.lineText, translations[it.id]?.text ?: it.translation?.ifBlank { null }, current = it.id == id)
                },
                body = if (lines.isEmpty()) "Nothing has been read in this game yet." else null,
                bodyColor = Ink.DIM,
                pills = listOf(CardPill("Open LFG") { putAwayWheel(); openApp() }),
                hints = keys("$confirm: Open LFG    $close: Close    ▲ ▼: Scroll"),
            )
        }
        WheelAction.RECENT -> {
            val lines = recentLines()
            recentCursor = recentCursor.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
            CardContent(
                title = "Pick a line",
                asks = lines.mapIndexed { i, recent ->
                    CardChoice(recent.lineText.replace('\n', ' '), chosen = false, marked = pad && i == recentCursor, enabled = true) { useRecent(recent) }
                }.also {
                    cardAsks = it
                    cardCanType = false
                },
                body = if (lines.isEmpty()) "Nothing has been read in this game yet." else "The wheel reopens on the line you choose.",
                bodyColor = Ink.DIM,
                hints = keys("$confirm: Choose    $close: Close    ▲ ▼: Line"),
            )
        }
        else -> {
            val slice = cardSlice
            val answer = if (slice != null && id != null) lineAnswers[id to lineKey(slice)] else null
            val (text, color) = when {
                line == null -> "Nothing has been read on this screen yet." to Ink.DIM
                id == null -> "This text wasn't saved to your history." to Ink.DIM
                !p.aiReady -> "${what.label} uses the model in Settings › Translation, with your OpenRouter key." to Ink.DIM
                answer?.error != null -> answer.error to Ink.ACCENT
                answer?.writing != null -> answer.writing!! to Ink.TEXT
                answer?.busy == true -> "Asking…" to Ink.DIM
                answer?.text != null -> answer.text to Ink.TEXT
                else -> "" to Ink.DIM
            }
            val usable = slice != null && id != null && p.aiReady
            CardContent(
                title = if (what == WheelAction.PROMPT) slice?.prompt.orEmpty().ifBlank { what.label } else what.label,
                line = line?.text,
                body = text,
                bodyColor = color,
                pills = if (usable) listOf(CardPill(if (answer?.busy == true) "Asking…" else "Again", enabled = answer?.busy != true) { askLine(slice!!, again = true); render() }) else emptyList(),
                hints = keys(if (usable) "$confirm: Again    $close: Close    ▲ ▼: Scroll" else "$close: Close"),
                key = "$what:$id:${slice?.prompt}",
            )
        }
    }
}

internal fun OverlayHost.cardKey(event: KeyEvent): Boolean {
    val down = event.action == KeyEvent.ACTION_DOWN
    val swap = prefs().swapConfirm
    val confirm = if (swap) KeyEvent.KEYCODE_BUTTON_B else KeyEvent.KEYCODE_BUTTON_A
    val close = if (swap) KeyEvent.KEYCODE_BUTTON_A else KeyEvent.KEYCODE_BUTTON_B
    val step = service.dp(90f)
    when (event.keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> if (down && !moveAskCursor(-1)) cardView?.scrollBy(-step)
        KeyEvent.KEYCODE_DPAD_DOWN -> if (down && !moveAskCursor(1)) cardView?.scrollBy(step)
        // On release: the field the question is written in must not get this button's up.
        KeyEvent.KEYCODE_BUTTON_X -> if (!down && explainAsks() && cardCanType) startTyping()
        KeyEvent.KEYCODE_BUTTON_Y -> if (down && event.repeatCount == 0 && cardFor == WheelAction.EXPLAIN && prefs().translateReady && wheelLine?.lineId != null) {
            openCard(WheelAction.TRANSLATE)
        }
        KeyEvent.KEYCODE_BUTTON_L1 -> if (!down) cardAgain()
        KeyEvent.KEYCODE_BUTTON_R1 -> if (!down) cardClearChat()
        KeyEvent.KEYCODE_DPAD_LEFT -> if (down && event.repeatCount == 0) moveRecapCursor(-1)
        KeyEvent.KEYCODE_DPAD_RIGHT -> if (down && event.repeatCount == 0) moveRecapCursor(1)
        confirm, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (down && event.repeatCount == 0) cardConfirm()
        // "Start over?" is answered first: no keeps the conversation and the card.
        close, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (!down) {
            if (cardFor == WheelAction.EXPLAIN && confirmAgain != null) {
                confirmAgain = null
                render()
            } else {
                putAwayWheel()
            }
        }
        else -> return KeyEvent.isGamepadButton(event.keyCode)
    }
    return true
}

/** Whether the open card is offering questions to ask, which the controller chooses among. */
internal fun OverlayHost.explainAsks() = (cardFor == WheelAction.EXPLAIN || cardFor == WheelAction.RECAP || cardFor == WheelAction.RECENT) && cardAsks.isNotEmpty()

/** Moves the controller among the questions to ask next; false when the card has none, and it scrolls. */
internal fun OverlayHost.moveAskCursor(by: Int): Boolean {
    if (!explainAsks()) return false
    if (cardFor == WheelAction.RECENT) recentCursor = (recentCursor + by).coerceIn(0, cardAsks.size - 1)
    askCursor = (askCursor + by).coerceIn(0, cardAsks.size - 1)
    render()
    return true
}

internal fun OverlayHost.cardMotion(event: MotionEvent): Boolean {
    if (event.source and InputDevice.SOURCE_CLASS_JOYSTICK == 0 || event.action != MotionEvent.ACTION_MOVE) return false
    val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
    val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
    val hat = when {
        hatY <= -0.5f -> KeyEvent.KEYCODE_DPAD_UP
        hatY >= 0.5f -> KeyEvent.KEYCODE_DPAD_DOWN
        hatX <= -0.5f -> KeyEvent.KEYCODE_DPAD_LEFT
        hatX >= 0.5f -> KeyEvent.KEYCODE_DPAD_RIGHT
        else -> 0
    }
    // Once a push, as a key press is.
    if (hat != cardHat) {
        cardHat = hat
        if (hat != 0) cardKey(KeyEvent(KeyEvent.ACTION_DOWN, hat))
    }
    // Either stick scrolls, held.
    val left = event.getAxisValue(MotionEvent.AXIS_Y)
    val right = rightStick(event).second
    val speed = when {
        kotlin.math.abs(right) > 0.2f -> right
        kotlin.math.abs(left) > 0.4f -> left
        else -> 0f
    }
    val wasIdle = cardScrollSpeed == 0f
    cardScrollSpeed = speed
    if (wasIdle && speed != 0f) cardScroller.run()
    return true
}

internal fun OverlayHost.moveRecapCursor(by: Int) {
    if (cardFor != WheelAction.RECAP) return
    recapCursor = (recapCursor + by).coerceIn(0, OverlayHost.RecapOf.recaps.size - 1)
    render()
}

/** The card's main button, A: the other of Translate and Explain, the recap the cursor is on, or the app's lines. */
internal fun OverlayHost.cardConfirm() {
    when (cardFor) {
        WheelAction.TRANSLATE -> if (prefs().aiReady && wheelLine?.lineId != null) openCard(WheelAction.EXPLAIN)
        // The question the controller is on; "Start over?" answered yes; else, as on Translate, the other of the two.
        WheelAction.EXPLAIN -> {
            val id = wheelLine?.lineId
            when {
                !prefs().aiReady || id == null -> Unit
                confirmAgain == id -> explainAgain(id)
                explainAsks() -> cardAsks.getOrNull(askCursor)?.onPress?.invoke()
                else -> openCard(WheelAction.TRANSLATE)
            }
        }
        WheelAction.RECAP -> gameLineNow()?.takeIf { prefs().aiReady }?.let { game ->
            val kind = OverlayHost.RecapOf.recaps[recapCursor]
            val showing = recapGame == game.gameId && recapOf == kind && recaps[kind]?.text != null
            if (showing && explainAsks()) cardAsks.getOrNull(askCursor)?.onPress?.invoke()
            else askRecapOf(game, kind)
        }
        WheelAction.NEXT -> gameLineNow()?.takeIf { prefs().aiReady }?.let { askRecapOf(it, OverlayHost.RecapOf.NEXT) }
        WheelAction.LINES -> {
            putAwayWheel()
            openApp()
        }
        WheelAction.RECENT -> cardAsks.getOrNull(recentCursor)?.onPress?.invoke()
        else -> if (cardFor?.asksOfLine == true && prefs().aiReady) cardSlice?.let {
            askLine(it, again = true)
            render()
        }
    }
}
