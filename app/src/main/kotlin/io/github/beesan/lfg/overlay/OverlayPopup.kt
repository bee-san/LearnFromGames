// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.beesan.lfg.App
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.WheelAction
import io.github.beesan.lfg.data.Notes
import io.github.beesan.lfg.lookup.CardButton
import io.github.beesan.lfg.lookup.EntryPager
import io.github.beesan.lfg.lookup.LookupState
import io.github.beesan.lfg.ui.EntryLink
import io.github.beesan.lfg.ui.EntryWebView
import io.github.beesan.lfg.ui.GameSounds
import io.github.beesan.lfg.ui.MainActivity
import io.github.beesan.lfg.ui.htmlState

internal fun OverlayHost.hidePopup() {
    popup?.hide()
    shade?.hide()
}

internal fun OverlayHost.renderPopup(host: Pair<Context, WindowManager>, span: Box?) {
    // A word in an earlier line, which is not on screen: the entry at the top, with its line above it.
    val earlier = span == null && state.selectedLine?.geometry == null && panel?.shown != true
    if (!state.selected || (span == null && !earlier) || (state.entry == null && state.message == null)) {
        hidePopup()
        return
    }
    val screen = bounds(gameDisplay) ?: return
    val context = host.first
    val margin = context.dp(OverlayHost.SHADE_DP)
    val under = shade ?: Win(
        View(context).apply { background = ShadeDrawable(context.dp(OverlayHost.POPUP_RADIUS_DP).toFloat(), margin.toFloat(), Ink.palette.dark) },
        host.second, OverlayHost.PASSIVE_FLAGS,
    ).also { shade = it }
    val view = popupView ?: OverlayPopupView(this, context).also { popupView = it }
    val win = popup ?: Win(view, host.second, OverlayHost.POPUP_FLAGS).also { popup = it }
    view.show(state)
    val edge = context.dp(6f)
    val gap = context.dp(6f)
    // Portrait: near the full width. Landscape: Hachidori's popup beside the word, which is what
    // GameSentenceMiner's overlay shows. A fixed height: the entries scroll inside it. "No entry" needs one line.
    var width = if (screen.height > screen.width) screen.width - 2 * context.dp(10f) else minOf(context.dp(520f), screen.width * 56 / 100)
    val want = if (state.entries.isEmpty()) context.dp(60f) else minOf(screen.height * 66 / 100, context.dp(560f))
    val geometry = state.selectedLine?.geometry
    // Clear of the row the word is on, as Hachidori places its popup; in a tall block the other rows may be covered.
    val row = span?.let { s -> geometry?.rows?.firstOrNull { it.intersects(s) } ?: s }
    val x: Int
    val y: Int
    val height: Int
    if (span == null) {
        height = minOf(want + context.dp(60f), screen.height - 2 * edge)
        x = ((screen.width - width) / 2).coerceAtLeast(edge)
        y = edge
    } else if (geometry?.vertical == true) {
        // Beside the column: to its right when there is room, else on the roomier side, no wider than the room there.
        row!!
        val right = screen.width - row.right - gap - edge
        val left = row.left - gap - edge
        val onRight = right >= width || right >= left
        width = minOf(width, maxOf(left, right)).coerceAtLeast(context.dp(160f))
        height = want
        x = (if (onRight) row.right + gap else row.left - gap - width).coerceIn(edge, (screen.width - width - edge).coerceAtLeast(edge))
        y = span!!.top.coerceIn(edge, (screen.height - height - edge).coerceAtLeast(edge))
    } else {
        // Above the row when it fits, else below, else on the roomier side and no taller than the room there,
        // so the word is never covered. Its left edge is on the word's.
        row!!
        val above = row.top - gap - edge
        val below = screen.height - row.bottom - gap - edge
        val onTop = above >= want || (below < want && above >= below)
        height = minOf(want, maxOf(above, below)).coerceAtLeast(context.dp(96f))
        y = (if (onTop) row.top - gap - height else row.bottom + gap).coerceIn(edge, (screen.height - height - edge).coerceAtLeast(edge))
        x = span!!.left.coerceIn(edge, (screen.width - width - edge).coerceAtLeast(edge))
    }
    under.place(x - margin, y - margin, width + 2 * margin, height + 2 * margin)
    val back = !win.shown
    win.place(x, y, width, height)
    if (back) {
        // Parked, its page was a pixel wide and may have scrolled; once it has its size again it starts from the top.
        view.entry.toTop()
        handler.postDelayed({ if (popup?.shown == true) view.entry.toTop() }, 80)
    }
}

/** The hints as Settings has the buttons now: read each time they show, since Controls can change under them. */
internal fun OverlayHost.hintsText(context: Context): String {
    val swap = prefs().swapConfirm
    return keyHintsText(
        if (swap) "B" else "A", if (swap) "A" else "B",
        listen = (context.applicationContext as? App)?.wordAudio?.info?.value != null,
        wholeWord = prefs().picking.wholeWord,
        stickWords = prefs().stickWords,
        box = gameInFront && !asking,
        update = state.button == CardButton.IN_ANKI,
        onName = state.onName != null,
    )
}

/** A button in the entry list, by the entry's place in the list. */
internal fun OverlayHost.onEntryLink(link: EntryLink, index: Int) {
    when (link) {
        EntryLink.CARD -> controller.addCard(index)
        EntryLink.AUDIO -> controller.playAudio(index)
        EntryLink.NOTE -> startNote(index)
        EntryLink.KANJI -> controller.lookUpKanji(index)
        EntryLink.BACK -> controller.backToWord()
        EntryLink.SENSE -> controller.pickSense(index)
        EntryLink.FIND -> controller.followLink(index)
        EntryLink.UPDATE -> controller.updateCard(index)
    }
}

/** The note button of an entry: the lines' screen, or the popup, becomes a note on its word. */
internal fun OverlayHost.startNote(index: Int) {
    if (!Notes.WORD_NOTES) return
    val entry = state.entries.getOrNull(index) ?: return
    val line = state.selectedLine ?: return
    beginNote(OverlayHost.Noting(line, entry), "Note on ${entry.expression}")
}

internal fun OverlayHost.beginNote(next: OverlayHost.Noting, heading: String) {
    // With a screen for the lines, the note is written on the app's own page there: nothing
    // drawn over other apps can have the keyboard above it, and the page has the keyboard.
    if (panel?.shown == true) {
        // Its game goes with it: a note on the game as it is now has no kept line to say whose it is.
        val game = listOfNotNull(next.gameId, state.lines.firstNotNullOfOrNull { it.gameId }, frontLine?.gameId).firstOrNull { it.isNotEmpty() }
        openApp(
            Intent(MainActivity.ACTION_NOTE)
                .putExtra(MainActivity.EXTRA_LINE, next.line?.lineId)
                .putExtra(MainActivity.EXTRA_GAME, game),
        )
        return
    }
    noting = next
    if (next.entry == null) {
        // On a line or on the game, from the wheel: written in the card over the game, which has no entry to hold it.
        wheelOpen = false
        cardFor = WheelAction.NOTE
        render()
        cardView?.showNote(heading)
        return
    }
    popupView?.showNote(heading)
    popup?.setFocusable(true)
    render()
}

internal fun OverlayHost.saveNote(text: String, keepPicture: Boolean) {
    val written = noting ?: return
    if (text.isNotBlank()) onSaveNote(written.line, written.entry, text.trim(), keepPicture)
    endNote()
    render()
}

internal fun OverlayHost.endNote() {
    if (noting == null) return
    noting = null
    popupView?.hideNote()
    popup?.setFocusable(false)
    panel?.setFocusable(false)
    if (cardFor == WheelAction.NOTE) {
        cardFor = null
        card?.setFocusable(false)
        card?.hide()
    }
}

/** With [pad], the controller's entry has the controller's buttons written on its own: only while the controller drives, never for touch. */
internal fun OverlayHost.showEntries(view: EntryWebView, state: LookupState, pad: Boolean = false) = view.showList(
    state.entries, styles(), state.buttons.map { it.htmlState() }, state.entryIndex, state.message, Ink.palette,
    back = state.backTo, picked = state.picked, onName = state.onName, keys = if (pad) padKeys() else null,
)

/** Invisible. A tap inside lands on a character; taps anywhere else never reach it. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
internal class OverlayStripView(private val host: OverlayHost, context: Context) : View(context) {
    private var line = 0
    private var originX = 0
    private var originY = 0

    fun bind(line: Int, x: Int, y: Int) {
        this.line = line
        originX = x
        originY = y
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            host.outsideTouch()
            return false
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) host.ownTouch()
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val geometry = host.state.lines.getOrNull(line)?.geometry ?: return true
            geometry.charIndexAt(originX + event.x.toInt(), originY + event.y.toInt(), OverlayHost.STRIP_SLOP)?.let {
                // Picked on the game, so its entry is over the game.
                host.pickedOnPanel = false
                host.controller.select(line, it)
            }
        }
        return true
    }
}

@SuppressLint("ViewConstructor")
internal class OverlayFocusView(private val host: OverlayHost, context: Context) : FrameLayout(context) {
    /** The wheel, drawn here while it is up: this window has the controller it is pointed with. */
    val wheel = WheelView(
        context,
        onPick = { host.pickWheel(it) },
        onDismiss = { host.putAwayWheel() },
        onBack = { host.backWheel() },
        onPoint = { host.sound(GameSounds.Sound.MOVE) },
    ).apply { visibility = View.GONE }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        addView(wheel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) host.ownTouch()
        return super.dispatchTouchEvent(event)
    }

    // Our own tap, bringing the controller here: it is not a tap on the game.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = true

    // The window with focus decides whether the system bars show. A game hides them; taking
    // the controller from it must not bring them back and shift the picture under the mark.
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        hideBars()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) hideBars()
    }

    private fun hideBars() {
        // An ordinary app shows its bars; hiding them would move its text out from under the strips.
        if (host.asking) return
        windowInsetsController?.let {
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(WindowInsets.Type.systemBars())
        }
    }

    // While a box is being drawn the controller draws it, and while the wheel or its card is up the
    // controller is theirs; lookup under them stays as it is.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        (host.pickerView?.onKey(event) ?: host.wheelKey(event) ?: host.input.onKey(event)) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        (host.pickerView?.onMotion(event) ?: host.wheelMotion(event) ?: host.input.onMotion(event)) || super.dispatchGenericMotionEvent(event)
}

/**
 * The round LFG button over an ordinary app. A tap reads the screen (or,
 * while a reading is up, takes it away); a long press drags out a region;
 * a drag moves the button.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
internal class OverlayReadButtonView(private val host: OverlayHost, context: Context) : TextView(context) {
    var active = false
        set(value) {
            if (field == value) return
            field = value
            paint()
        }
    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false
    private val held = Runnable { if (!dragging) host.onReadButtonHeld() }

    init {
        text = "LFG"
        gravity = Gravity.CENTER
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        contentDescription = "Read this screen with LFG. Hold to read a box."
        elevation = context.dp(4f).toFloat()
        paint()
    }

    private fun paint() {
        setTextColor(if (active) Ink.FILL else Ink.ON_FILL)
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(if (active) Ink.BG else Ink.FILL)
            setStroke(context.dp(2f), Ink.FILL)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                host.ownTouch()
                downX = event.rawX
                downY = event.rawY
                startX = host.buttonX
                startY = host.buttonY
                dragging = false
                host.handler.postDelayed(held, android.view.ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (!dragging && dx * dx + dy * dy > context.dp(10f).let { it * it }) {
                    dragging = true
                    host.handler.removeCallbacks(held)
                }
                if (dragging) {
                    host.buttonX = startX + dx.toInt()
                    host.buttonY = startY + dy.toInt()
                    host.showReadButton(host.readButtonDisplay)
                }
            }
            MotionEvent.ACTION_UP -> {
                val wasHeld = !host.handler.hasCallbacks(held) && !dragging
                host.handler.removeCallbacks(held)
                if (!dragging && !wasHeld) host.onReadButton()
            }
            MotionEvent.ACTION_CANCEL -> host.handler.removeCallbacks(held)
        }
        return true
    }
}

/**
 * The popup beside the word, over the game: every entry of the lookup in
 * one scrolling list, each with its own card and audio buttons, drawn with
 * the same HTML as the app's entry page. Its ground lets a little of the
 * game through, as Hachidori's popup does, and its shadow is the window
 * under it ([OverlayHost.shade]).
 *
 * While the controller drives, its buttons are written where they act, as
 * Furoshiki's popup has them: L1 and R1 along the top with the entries they
 * step through ([pager]), and the rest on the entry's own buttons
 * ([OverlayHost.showEntries]). Touch shows none of it.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
internal class OverlayPopupView(private val host: OverlayHost, context: Context) : LinearLayout(context) {
    val entry = EntryWebView(context, host.media) { link, i -> host.onEntryLink(link, i) }.apply {
        glass = true
        // Read from the game's distance, not a page's.
        settings.textZoom = 112
    }
    /** The earlier line a word was picked in, with the word marked: it is not on screen to be seen. */
    private val line = context.label(16f, Ink.TEXT)
    private val message = context.label(12.5f, Ink.DIM)
    private val pager = EntryPagerView(context)
    private val note = NoteEditor(context, { text, keep -> host.saveNote(text, keep) }, { host.endNote(); host.render() })

    init {
        orientation = VERTICAL
        background = rounded(seeThrough(Ink.BG, host.prefs().popupSeeThrough), Ink.BORDER_STRONG, context.dp(OverlayHost.POPUP_RADIUS_DP).toFloat())
        val pad = context.dp(1f)
        setPadding(pad, pad, pad, context.dp(4f))
        clipToOutline = true
        val side = context.dp(14f)
        line.setPadding(side, context.dp(10f), side, context.dp(6f))
        line.visibility = View.GONE
        addView(line)
        pager.visibility = View.GONE
        addView(pager, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(entry, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        note.visibility = View.GONE
        addView(note, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        val text = context.dp(14f)
        message.setPadding(text, context.dp(4f), text, 0)
        addView(message)
        // A tap outside closes it.
        setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) host.outsideTouch()
            // Not while a note is written: the keyboard is outside the popup.
            if (event.actionMasked == MotionEvent.ACTION_OUTSIDE && !host.state.controllerMode && host.noting == null) host.controller.clear()
            true
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) host.ownTouch()
        return super.dispatchTouchEvent(event)
    }

    fun showNote(heading: String) {
        line.visibility = View.GONE
        entry.visibility = View.GONE
        message.visibility = View.GONE
        pager.visibility = View.GONE
        note.visibility = View.VISIBLE
        note.open(heading)
    }

    fun hideNote() {
        note.visibility = View.GONE
        entry.visibility = View.VISIBLE
    }

    fun show(state: LookupState) {
        if (note.visibility == View.VISIBLE) return
        host.showEntries(entry, state, pad = state.controllerMode)
        val away = state.selectedLine?.takeIf { state.selected && it.geometry == null }
        line.visibility = if (away == null) View.GONE else View.VISIBLE
        if (away != null) {
            val text = android.text.SpannableString(away.text.replace('\n', ' '))
            val end = state.markEnd.coerceIn(state.spanStart, text.length)
            if (state.spanStart in 0 until end) {
                text.setSpan(android.text.style.BackgroundColorSpan(Ink.WASH), state.spanStart, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                text.setSpan(android.text.style.ForegroundColorSpan(Ink.ACCENT), state.spanStart, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            line.text = text
        }
        message.text = state.message.takeIf { state.entries.isNotEmpty() } ?: ""
        message.visibility = if (message.text.isEmpty()) View.GONE else View.VISIBLE
        val row = if (state.controllerMode) EntryPager.row(state.entries, state.entryIndex) else null
        if (row != null) pager.show(row, EntryPager.count(state.entries, state.entryIndex))
        pager.visibility = if (row == null) View.GONE else View.VISIBLE
    }
}
