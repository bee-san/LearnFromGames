// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import io.github.beesan.lfg.core.otherScreen
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.TextView
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.ask.Explainer
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.LineMarks
import io.github.beesan.lfg.core.PadKeys
import io.github.beesan.lfg.core.TapGate
import io.github.beesan.lfg.core.WheelAction
import io.github.beesan.lfg.core.WheelSet
import io.github.beesan.lfg.core.WheelSlice
import io.github.beesan.lfg.core.WindowCheck
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.lookup.CardButton
import io.github.beesan.lfg.lookup.LookupController
import io.github.beesan.lfg.lookup.LookupLine
import io.github.beesan.lfg.lookup.LookupState
import io.github.beesan.lfg.names.VnQuestion
import io.github.beesan.lfg.ui.Lfg
import io.github.beesan.lfg.ui.MainActivity
import io.github.beesan.lfg.ui.entryStyle
import io.github.beesan.lfg.ui.palette
import io.github.beesan.lfg.widget.WidgetData

/**
 * Everything the app draws over a game, all as accessibility overlay windows:
 * they need no "display over other apps" permission, and none of them except
 * the lookup-mode window can take focus, so the controller stays with the game.
 *
 * - an invisible strip over each line, where a tap lands on a character;
 * - a mark around the looked-up word;
 * - the entry, a see-through popup beside the word, with its shadow;
 * - on the other screen of a two-screen handheld, the game's lines as they are
 *   read, as a texthooker page lists them;
 * - in lookup mode, a window that holds the controller and, over a game,
 *   covers it so that no tap reaches it.
 *
 * Windows are made once and then moved or parked, never added and removed in
 * quick succession: PlayTranslate's code reports AYN firmware crashing on that.
 *
 * Main thread only.
 */
class OverlayHost(
    internal val service: AccessibilityService,
    internal val controller: LookupController,
    internal val prefs: () -> Prefs,
    private val chordActive: () -> Boolean,
    /** A tap landed on the app, away from the strips and the entry, while a reading asked for is up. */
    private val onTapElsewhere: () -> Unit,
    /** The read button over an ordinary app: a tap, and a long press. */
    internal val onReadButton: () -> Unit,
    internal val onReadButtonHeld: () -> Unit,
    /** A box was drawn on the screen and something chosen for it ([RegionPicker]). */
    private val onPicked: (Picked) -> Unit,
    /**
     * A box is to be drawn over the game: its box [slot] (1, the dialogue box, from lookup mode, Crop or the
     * wheel; 2 onwards from the wheel), or with [once] a box read a single time. With [pad] the controller draws
     * it as well as a finger; with [fresh] it is drawn anew, not shown as it is.
     */
    internal val onPickBox: (pad: Boolean, once: Boolean, slot: Int, fresh: Boolean) -> Unit,
    /** The game's box [slot] picked on the wheel: it is read once, now. */
    internal val onReadBox: (slot: Int) -> Unit,
    /** The game's box [slot] (0 for Choice box, 1+ for Box N) deleted from the wheel. */
    internal val onDeleteBox: (slot: Int) -> Unit = {},
    /** The game in front's boxes on its screen, from box 1, which is null while it is not drawn. */
    internal val gameBoxes: () -> List<Box?>,
    /** Whether the game in front keeps both screens to itself: "Use one screen for this game". */
    internal val gameOneScreen: () -> Boolean = { false },
    /** Which of [gameBoxes] (box 1 is 1) are read all the time beside the dialogue box. */
    internal val alwaysBoxes: () -> Set<Int> = { emptySet() },
    /** Translate or Explain pressed on the lines' screen for this saved line; the answer comes back through [onAnswer]. */
    internal val onAsk: (lineId: String, what: Ask) -> Unit,
    /** A line's explanation and what was asked about it since, as kept with the line; null for a line not explained. */
    internal val conversation: (lineId: String) -> Explainer.Conversation?,
    /** A question asked about an explained line; [onMore] hears when it is answered, and [conversation] then has the answer. */
    internal val onAskMore: (lineId: String, question: String) -> Unit,
    /** A question about the game in front, asked from the wheel; the answer comes back through [onGameAnswer]. */
    internal val onAskGame: (question: String) -> Unit,
    /** A recap chosen on the lines' screen for the game being read; it comes back through [onRecap]. */
    internal val onRecapAsked: (gameId: String, gameName: String, what: RecapOf) -> Unit,
    /** Follow-up questions asked about a game's recap, from [io.github.beesan.lfg.ask.Recapper]. */
    internal val recapTalk: (gameId: String) -> io.github.beesan.lfg.ask.Recapper.Talk = { io.github.beesan.lfg.ask.Recapper.Talk() },
    /** A follow-up question asked about a game's recap; [onRecapTalk] hears when it finishes. */
    internal val onAskRecapMore: (gameId: String, gameName: String, question: String, recapText: String?) -> Unit = { _, _, _, _ -> },
    /** Clears the follow-up chat about a game's recap. */
    internal val onClearRecapTalk: (gameId: String) -> Unit = {},
    /** Taps a point of a screen, as a finger would, once a window of ours is on top there: only ever our own focus window. */
    private val tapOn: (displayId: Int, x: Int, y: Int) -> Unit,
    internal val styles: () -> List<EntryHtml.Style>,
    internal val media: (dictionary: String, path: String) -> ByteArray?,
    /** The wheel of the game in front, as it was made in Settings › Wheel. */
    internal val wheels: () -> WheelSet,
    /** A tile picked on the wheel that the service does, with the line the wheel acts on. */
    internal val onTile: (WheelSlice, LookupLine?) -> Unit,
    /** Why a tile the service does cannot act now, or null when it can. */
    internal val tileWhyNot: (WheelSlice, LookupLine?) -> String?,
    /** What a tile that is a switch says of itself in the wheel's middle: whether it is on. Null for other tiles. */
    internal val tileNote: (WheelSlice) -> String?,
    /** A tile that asks the model about a line ([WheelAction.asksOfLine]); the answer comes back through [onLineAnswer]. */
    internal val onAskLine: (lineId: String, slice: WheelSlice) -> Unit,
    /** The question over a new game answered: yes, it is this visual novel, or no. */
    private val onVnAnswer: (VnQuestion, Boolean) -> Unit,
    /** The routes wheel asked for a route, or the guide off. */
    internal val guideCommand: (GuideCommand) -> Unit = {},
    /** The game in front's choice box on its screen, or null while it is not drawn. */
    internal val choiceBox: () -> Box? = { null },
    /** The wheel has opened: today's figures for its corner are counted afresh, and come back through [onToday]. */
    internal val onWheelOpened: () -> Unit = {},
) {
    /** What the lines' screen can ask the model about a line. */
    enum class Ask { TRANSLATE, EXPLAIN }

    /** The tabs of the answer sheet under the lines: two about the line picked, and the recap of the game. */
    enum class SheetTab(val label: String) { TRANSLATE("Translate"), EXPLAIN("Explain"), RECAP("Recap") }

    /** What a recap tells; [NEXT] is the What am I meant to do? tile's, and no choice on the recap's card. */
    enum class RecapOf(val label: String) {
        SCENE("Scene"), LAST("Last time"), STORY("Story so far"), NEXT("What to do");

        companion object {
            val recaps = listOf(SCENE, LAST, STORY)
        }
    }

    private val displays = service.getSystemService(DisplayManager::class.java)
    private val managers = HashMap<Int, Pair<Context, WindowManager>>()

    internal var gameDisplay = Display.INVALID_DISPLAY
    private val strips = ArrayList<Win>()
    private val marks = ArrayList<Win>()
    internal var popup: Win? = null
    internal var popupView: OverlayPopupView? = null

    /** The popup's shadow: a window of its own under it, which no touch lands on. */
    internal var shade: Win? = null

    /** How see-through the popup was made, to make it again when Settings changes it. */
    private var popupGlass = -1

    /** The word was picked on the lines' screen, so its entry shows there and not over the game. */
    internal var pickedOnPanel = false
    internal var focus: Win? = null
    internal var panel: Win? = null
    internal var panelView: OverlayPanelView? = null
    internal var panelDisplay = Display.INVALID_DISPLAY

    internal var state = LookupState()
    private var stripsOn = true
    internal var gameInFront = false

    /** The lines on screen were read because the user asked, over an app that is not a game. */
    internal var asking = false

    /** What [asking] reads is a game's: a box or its screen read once, or a region of it read on. */
    private var askingGame = false

    /** When a finger last went down on something of ours, to tell a tap on the app from one on a strip or the entry. */
    private var lastOwnTouch = 0L
    private var elsewhereCheck: Runnable? = null
    private var readButton: Win? = null
    internal var readButtonDisplay = Display.INVALID_DISPLAY
    internal var buttonX = -1
    internal var buttonY = -1
    private var picker: Win? = null

    /** The box picker while it shows: in lookup mode the controller is its own. */
    internal var pickerView: RegionPicker? = null

    /** The game a box is being drawn for, and on which screen; null for a region of whatever is in front. */
    private var pickingFor: PickFor? = null
    private var pickingOn = Display.INVALID_DISPLAY
    internal val handler = Handler(service.mainLooper)

    // A monitor plugged in or out, or a screen switched off: the lines go to the other screen or over the game.
    private val screensChanged = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = render()
        override fun onDisplayRemoved(displayId: Int) = render()
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != gameDisplay) render()
        }
    }

    init {
        displays.registerDisplayListener(screensChanged, handler)
    }
    internal var history: List<GameLine> = emptyList()

    /** The game of the session still going and its stats, as the top of the panel shows them. */
    internal var session: Pair<String, String?>? = null

    /** The newest kept line of the game in front, however long ago it was read: what Recap and the like are of. */
    internal var frontLine: GameLine? = null

    /** Today's figures as last counted, said in the wheel's corner; null before the first count. */
    internal var today: WidgetData.Brief? = null

    internal var ownApp: Set<Int> = emptySet()

    /** When LFG was pressed: the lines' screen is out of the way at once, before the app's page is seen in front. */
    internal var appOpenedAt = 0L

    /** What was asked about a line on the lines' screen: the answer, that it is being asked for, or what went wrong. */
    internal class Answer(val text: String? = null, val busy: Boolean = false, val error: String? = null, val partial: String? = null) {
        /** What has been written of the answer being asked for; null when none is being written. */
        val writing: String? get() = partial?.takeIf { busy && it.isNotBlank() }
    }

    internal val translations = HashMap<String, Answer>()

    /** Whether each line's explanation is being asked for, and what went wrong; the explanation itself is [conversation]'s. */
    internal val explanations = HashMap<String, Answer>()

    /** A question asked about an explained line that has no answer yet: being answered, or what went wrong. */
    internal class More(val question: String, val busy: Boolean, val error: String? = null, val partial: String? = null)

    internal val moreAsked = HashMap<String, More>()

    /** The line "Explain again" was pressed on and must be pressed on once more: its questions go with its explanation. */
    internal var confirmAgain: String? = null

    /** The card's questions to ask next, as last drawn, and which the controller is on. */
    internal var cardAsks: List<CardChoice> = emptyList()
    internal var askCursor = 0

    /** A question is being written in the Explain card, and whether the card as last drawn lets one be. */
    internal var explainTyping = false
    internal var cardCanType = false

    /** The tab the answer sheet under the lines is open on, or null while it is down. */
    internal var sheetTab: SheetTab? = null

    /** Which recap was chosen last, of which game, and what each came back as. */
    internal var recapOf: RecapOf? = null
    internal var recapGame: String? = null
    internal var recapGameName: String? = null
    internal val recaps = HashMap<RecapOf, Answer>()
    /** A question asked about a game's recap that has no answer yet: being answered, or what went wrong. */
    internal val recapMoreAsked = HashMap<String, More>()

    /** What am I meant to do? asked while a recap was being written: asked as soon as that is done. */
    internal var nextWaiting: GameLine? = null

    // ── wheel & card state ───────────────────────────────────────────────────

    /** The wheel is up over the game. */
    internal var wheelOpen = false

    /** The shortcut that opened the wheel is still down: letting it go picks the slice pointed at. */
    internal var wheelHeld = false

    /** The line the wheel, and what it opens, act on: the word's line, else the newest kept line on screen. */
    internal var wheelLine: LookupLine? = null

    /** The D-pad's ways held while the wheel is up: two together point on a slant. */
    internal val padHeld = HashSet<Int>()

    /** What the card over the game shows, opened from the wheel; null while there is none. */
    internal var cardFor: WheelAction? = null
    internal var card: Win? = null
    internal var cardView: AnswerCard? = null

    /** The screen the card's window is on. */
    internal var cardDisplay = Display.INVALID_DISPLAY

    /** In the recap's card, the choice the controller is on. */
    internal var recapCursor = 0

    /** The question asked from the wheel, and what came back. */
    internal var gameAnswer: Answer? = null

    /** A box is being drawn with the controller, from the wheel or lookup: the controller is LFG's until it is drawn. */
    internal var pickerPad = false

    /** The D-pad's last way on the HAT axes in the card, to step once a push. */
    internal var cardHat = 0
    internal var cardScrollSpeed = 0f
    internal val cardScroller = object : Runnable {
        override fun run() {
            if (cardScrollSpeed == 0f) return
            cardView?.scroll?.scrollBy(0, (cardScrollSpeed * 40).toInt())
            handler.postDelayed(this, 32)
        }
    }

    internal val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())

    /** The player's wheels, as they were when the wheel opened. */
    internal var wheelSet = WheelSet.DEFAULT

    /** The wheels gone into, the top one first: each one's id, or [BOXES_LEVEL] for the game's boxes. */
    internal val wheelPath = ArrayList<String>()

    /** The wheel showing: the last of [wheelPath]. */
    internal var wheelLevel: List<WheelSlice> = emptyList()

    /** The slice picked last in each wheel, for Settings › Wheel's "Start on the last pick". */
    internal val lastPick = HashMap<String, Int>()

    /** The tile whose answer the card shows, for the tiles that ask the model about a line. */
    internal var cardSlice: WheelSlice? = null

    /** What each of those tiles was told about each line, by the line's id and the tile's key. */
    internal val lineAnswers = HashMap<Pair<String, String>, Answer>()

    /** In the Recent lines card, the line the controller is on, counted from the newest. */
    internal var recentCursor = 0

    /** A level was just opened: the stick must come back to the middle before it points, or it would point on at once. */
    internal var aimAfresh = false

    /** The D-pad's last way on the HAT axes while it steps round the wheel. */
    internal var wheelHat = 0

    val input = ControllerInput(
        controller,
        swapConfirm = { prefs().swapConfirm },
        stickWords = { prefs().stickWords },
        onClose = { controller.exitControllerMode() },
        onScroll = { dy -> panelView?.entries?.scrollBy(dy); popupView?.entry?.scrollBy(0, dy) },
        // An ordinary app has no dialogue box: its regions are read when asked, from the read button.
        onBox = { if (gameInFront && !asking) onPickBox(true, false, 1, false) },
        chordActive = chordActive,
    )

    /**
     * True while something of ours is drawn on the game's screen, so a picture of that screen would include it.
     * A notice is not counted: it is cut out of the picture instead ([noticeOn]), so it never holds reading up.
     */
    val drawingOnGame: Boolean get() = marks.any { it.shown } || popup?.shown == true || textLayer?.shown == true || covering

    /** True while the game's screen is covered by a box being drawn, the wheel or its card: a picture of the whole screen is no use. */
    val covering: Boolean get() = picker != null || wheelUp || vnShown()

    /** Whether the game in front is to be asked which visual novel it is, over it. */
    val askingVn: Boolean get() = vnAsk != null

    /** The route guide of the game in front, as [renderGuide] and its card show it; null for none. */
    internal var guide: io.github.beesan.lfg.guide.RouteView? = null
    internal var guideWin: Win? = null
    internal var guideOutlineWin: Win? = null
    internal var guideDisplay = Display.INVALID_DISPLAY

    /** The visual novel found for the game in front, asked about until answered; null for none. */
    internal var vnAsk: VnQuestion? = null

    /** The question over the game shows: in the card, while neither the wheel nor a card of its own is up. */
    internal fun vnShown() = vnAsk != null && cardFor == null && !wheelOpen && gameInFront

    /** Asks over the game in front whether it is this visual novel; null takes the question away. */
    fun askVn(question: VnQuestion?) {
        if (question == vnAsk) return
        vnAsk = question
        if (question != null) bringController() else render()
    }

    internal fun answerVn(yes: Boolean) {
        val question = vnAsk ?: return
        vnAsk = null
        render()
        onVnAnswer(question, yes)
    }

    /**
     * When a window of ours last left a screen (uptime). The screen shows it a frame or two longer, and a
     * picture asked for about then may have it still: the entry, read as the game's text.
     */
    @Volatile
    var oursGoneAt = 0L
        private set

    /**
     * Where the mark and the entry are on the game's screen, in display pixels: what a picture of it shows of ours.
     * Not the entry's shadow: it falls on the row of the word, which reads well through it. Painted out of the
     * picture with the entry, it took the top half of that row, and what was left read as other text at each look.
     */
    fun drawnOn(displayId: Int): List<Box> = if (displayId != gameDisplay) emptyList() else
        (marks + listOfNotNull(popup)).filter { it.shown }.map { Box(it.x, it.y, it.x + it.width, it.y + it.height) } +
            listOfNotNull(guideOutline()) + if (textLayer?.shown == true) textDrawn else emptyList()

    /**
     * The mark and the entry are off the game's screen while this is set, and the word stays chosen:
     * the text behind them has changed, and a picture without them is wanted to read it from.
     */
    var aside = false
        set(value) {
            if (field == value) return
            field = value
            render()
        }

    /**
     * Hide LFG, from the wheel: nothing of ours is over the game, not the words to tap, the entry or
     * the marks on its text, until the shortcut is pressed. The lines on the other screen stay.
     */
    var hidden = false
        set(value) {
            if (field == value) return
            field = value
            if (value && state.selected) controller.clear()
            render()
        }

    /** Where a notice is showing on [displayId], in display pixels, or null for none. */
    fun noticeOn(displayId: Int): Box? = notice?.takeIf { it.shown && noticeDisplay == displayId }?.let { Box(it.x, it.y, it.x + it.width, it.y + it.height) }

    private var notice: Win? = null
    private var noticeDisplay = Display.INVALID_DISPLAY
    private val hideNotice = Runnable { notice?.hide() }

    /** Whether the wheel or a card opened from it is up. */
    val wheelUp: Boolean get() = wheelOpen || cardFor != null

    /** Whether the wheel itself is up, rather than a card opened from it. */
    val wheelShown: Boolean get() = wheelOpen

    /** Whether the wheel can open now: over a game, with nothing else being drawn or written on it. */
    val canOpenWheel: Boolean
        get() = gameInFront && (!asking || askingGame) && gameDisplay != Display.INVALID_DISPLAY && picker == null && vnAsk == null

    /** Whether something is being written in a window of ours over the game, with the keyboard up for it. */
    val typing: Boolean get() = cardFor != null && cardTyping()

    internal fun focusView(): OverlayFocusView? = focus?.view as? OverlayFocusView

    // ── windows ──────────────────────────────────────────────────────────────

    internal fun manager(displayId: Int): Pair<Context, WindowManager>? = managers[displayId] ?: run {
        val display = displays.getDisplay(displayId) ?: return null
        val context = service.createDisplayContext(display).createWindowContext(LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
        (context to context.getSystemService(WindowManager::class.java)).also { managers[displayId] = it }
    }

    internal inner class Win(val view: View, private val wm: WindowManager, private val baseFlags: Int) {
        private var flags = baseFlags
        private val lp = LayoutParams(1, 1, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            // Positions are display pixels, as the picture's are: no inset may shift them.
            fitInsetsTypes = 0
        }
        private var added = false
        var shown = false
            private set
        val x get() = lp.x
        val y get() = lp.y
        val width get() = lp.width
        val height get() = lp.height

        fun place(x: Int, y: Int, width: Int, height: Int) {
            if (shown && lp.x == x && lp.y == y && lp.width == width && lp.height == height) return
            lp.x = x
            lp.y = y
            lp.width = width
            lp.height = height
            lp.flags = flags
            view.visibility = View.VISIBLE
            shown = true
            apply()
        }

        /** Parked: one transparent, untouchable pixel. The window itself stays. */
        fun hide() {
            if (!shown) return
            shown = false
            oursGoneAt = SystemClock.uptimeMillis()
            if (!added) return
            lp.x = 0
            lp.y = 0
            lp.width = 1
            lp.height = 1
            lp.flags = flags or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_NOT_FOCUSABLE
            view.visibility = View.INVISIBLE
            apply()
        }

        /** Put on the screen parked, before it is first shown: every window made after it then lies over it. */
        fun addParked() {
            if (added) return
            lp.flags = flags or LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_NOT_FOCUSABLE
            view.visibility = View.INVISIBLE
            apply()
        }

        /** Focusable while something is written in it, so the keyboard can come up; never otherwise. */
        fun setFocusable(on: Boolean) {
            val next = if (on) baseFlags and LayoutParams.FLAG_NOT_FOCUSABLE.inv() else baseFlags
            if (next == flags) return
            flags = next
            lp.softInputMode = if (on) LayoutParams.SOFT_INPUT_STATE_VISIBLE or LayoutParams.SOFT_INPUT_ADJUST_PAN else LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
            if (!shown) return
            lp.flags = flags
            apply()
        }

        private fun apply() {
            try {
                if (added) wm.updateViewLayout(view, lp) else {
                    wm.addView(view, lp)
                    added = true
                }
            } catch (e: Exception) {
                refused++
                Log.w(TAG, "overlay window failed", e)
            }
        }

        fun remove() {
            if (!added) return
            try {
                wm.removeViewImmediate(view)
            } catch (e: Exception) {
                Log.w(TAG, "removing an overlay window failed", e)
            }
            added = false
            if (shown) oursGoneAt = SystemClock.uptimeMillis()
            shown = false
        }
    }

    /** How often Android has refused to put up or move a window of ours: for the device check. */
    internal var refused = 0
        private set

    /** The windows of ours that should be on [displayId] now, for the device check: those a touch lands on, which Android lists, or the others. */
    internal fun windowsOn(displayId: Int, touchable: Boolean): List<WindowCheck.Drawn> {
        val onGame = if (displayId != gameDisplay) emptyList() else
            if (touchable) strips.map { "tap strip" to it } + listOfNotNull(popup?.let { "entry" to it }, focus?.let { "lookup window" to it }) else marks.map { "mark" to it }
        val onOther = if (displayId != panelDisplay || !touchable) emptyList() else listOfNotNull(panel?.let { "lines" to it })
        return (onGame + onOther).filter { it.second.shown }.map { (name, win) -> WindowCheck.Drawn(name, Box(win.x, win.y, win.x + win.width, win.y + win.height)) }
    }

    internal fun bounds(displayId: Int): Box? = manager(displayId)?.second?.maximumWindowMetrics?.bounds?.let { Box(0, 0, it.width(), it.height()) }

    // ── state in ─────────────────────────────────────────────────────────────

    /** The text on screen changed, or the app in front did. */
    fun onScreen(displayId: Int, tapStrips: Boolean, inFront: Boolean, asking: Boolean = false, overGame: Boolean = false) {
        if (displayId != gameDisplay && displayId != Display.INVALID_DISPLAY) moveTo(displayId)
        stripsOn = tapStrips
        gameInFront = inFront
        this.asking = asking && inFront
        askingGame = this.asking && overGame
        // A box being drawn for a game that has gone, or on a screen it has left, is drawn for nothing: it goes.
        if (picker != null && pickingFor != null && (!inFront || (displayId != Display.INVALID_DISPLAY && displayId != pickingOn))) closePicker()
        // The game has gone: what the wheel was opened over is not there to act on. A box of a game read when
        // asked is still the game's: the wheel may be opened over it, and a new subtitle does not close it.
        if (!inFront || (this.asking && !askingGame)) {
            wheelOpen = false
            wheelHeld = false
            closeCard()
            pickerPad = pickerPad && picker != null
        }
        render()
    }

    /** Something of ours was touched: a strip, the popup, the panel or the button. */
    internal fun ownTouch() {
        lastOwnTouch = SystemClock.uptimeMillis()
    }

    /**
     * A strip heard a touch outside itself. Every strip hears it, including
     * for a touch on another strip, so it counts as a tap on the game only
     * when nothing of ours was touched at the same moment. Such a tap ends a
     * reading asked for, and lets go of a word picked by touch: its mark is on
     * the game's screen, and nothing is read from that screen while it is.
     */
    internal fun outsideTouch() {
        if (elsewhereCheck != null || !(asking || pickedByTouch())) return
        val heardAt = SystemClock.uptimeMillis()
        val check = Runnable {
            elsewhereCheck = null
            if (lastOwnTouch < heardAt - OWN_TOUCH_SLACK_MS) {
                if (asking) onTapElsewhere() else if (pickedByTouch()) controller.clear()
            }
        }
        elsewhereCheck = check
        handler.postDelayed(check, OUTSIDE_WAIT_MS)
    }

    private fun pickedByTouch() = state.selected && !state.controllerMode

    /** The system went light or dark: everything on screen takes the other colours now, not at the next line. */
    fun onSystemTheme() = render()

    fun onState(next: LookupState) {
        val wasController = state.controllerMode
        // The cursor is on the game's own text, so its entry is over the game.
        if (next.controllerMode && !wasController) pickedOnPanel = false
        val entered = next.controllerMode && !wasController
        // A word picked while the answer sheet is up: its entry takes the sheet's place.
        if (next.selected && (!state.selected || next.line != state.line || next.spanStart != state.spanStart || next.selectedLine?.lineId != state.selectedLine?.lineId)) sheetTab = null
        state = next
        if (entered) bringController()
        if (wasController && !next.controllerMode) input.release()
        render()
    }

    /** The newest lines read, of every game; the lines' screen shows the current game's. */
    fun onHistory(lines: List<GameLine>) {
        history = lines
        panelView?.refresh()
    }

    /** The screens this app's own pages are in front on. The lines' screen is not drawn over them. */
    fun onOwnApp(displays: Set<Int>) {
        if (displays == ownApp) return
        // A page of the app has just left the lines' screen: the controller is the game's again.
        val left = panelDisplay in ownApp && panelDisplay !in displays
        ownApp = displays
        render()
        if (left) bringController()
    }

    /** Today's time, characters and cards, as the widget's rings count them: the wheel says them in its corner. */
    fun onToday(brief: WidgetData.Brief) {
        today = brief
        if (wheelOpen) focusView()?.wheel?.today = brief
    }

    /** The session still going: its game and its stats; null when there is none. */
    fun onSession(game: String?, stats: String?, front: GameLine? = frontLine) {
        // A game in front with no session going (just opened, or after a break) is still named; a game
        // played yesterday, with nothing in front now, is not.
        session = game?.takeIf { stats != null || front != null }?.let { it to stats }
        frontLine = front
        panelView?.refresh()
    }

    private fun moveTo(displayId: Int) {
        (strips + marks + listOfNotNull(popup, shade, focus, textLayer)).forEach { it.remove() }
        textLayer = null
        strips.clear()
        marks.clear()
        popup = null
        popupView = null
        shade = null
        focus = null
        gameDisplay = displayId
    }

    /**
     * LFG keeps to the game's screen, as on a phone: "Use one screen for every game", or the game's own
     * switch. Both are off by default, so a handheld with two screens uses both as it always has.
     */
    internal fun oneScreen(): Boolean = prefs().oneScreenEveryGame || gameOneScreen()

    /** The other screen of a two-screen handheld, when the lines are wanted there. */
    internal fun otherDisplay(): Int {
        if (!prefs().secondScreenPanel) return Display.INVALID_DISPLAY
        return displays.otherScreen(gameDisplay, oneScreen())
    }

    /** The entry is a popup over the game: always on one screen, and on two unless Settings puts it with the lines. */
    private fun entryOverGame(other: Int) = other == Display.INVALID_DISPLAY || prefs().entryPlace == Prefs.ENTRY_OVER_GAME

    /** The entry shows on the lines' screen: for a word picked there, for a line no longer on screen, or when Settings says so. */
    internal fun entryOnPanel(): Boolean {
        if (!state.selected || (state.entry == null && state.message == null)) return false
        return pickedOnPanel || state.selectedLine?.geometry == null || prefs().entryPlace != Prefs.ENTRY_OVER_GAME
    }

    private var controllerSeen = false
    private var controllerSeenAt = 0L
    private var controllerVendor = 0

    /** Whether the device has a controller, built in or connected. Asked on every drawing, so looked up at most every few seconds. */
    internal fun hasController(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (controllerSeenAt == 0L || now - controllerSeenAt > 3_000) {
            controllerSeenAt = now
            val pad = InputDevice.getDeviceIds().asList().firstNotNullOfOrNull { id ->
                InputDevice.getDevice(id)?.takeIf { !it.isVirtual && it.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD }
            }
            controllerSeen = pad != null
            controllerVendor = pad?.vendorId ?: 0
        }
        return controllerSeen
    }

    /** What the pad's buttons are called: the pad last pressed in lookup mode, or before any press, the first one there is. */
    internal fun padKeys(): PadKeys {
        hasController()
        return PadKeys.of(input.vendor.takeIf { it != 0 } ?: controllerVendor, prefs().swapConfirm)
    }

    // ── drawing ──────────────────────────────────────────────────────────────

    internal fun render() {
        if (gameDisplay == Display.INVALID_DISPLAY) return
        // A new scheme, or light and dark swapped: the views take their colours when made, so they are made again.
        val palette = service.palette(prefs())
        val look = service.entryStyle(prefs(), palette)
        val glass = prefs().popupSeeThrough
        // The lines' screen is drawn in Compose, with the app's colours.
        if (Lfg.palette != palette) Lfg.palette = palette
        if (palette != Ink.palette) {
            Ink.palette = palette
            (marks + listOfNotNull(popup, shade, panel, card, guideWin, guideOutlineWin)).forEach { it.remove() }
            marks.clear()
            guideWin = null
            guideOutlineWin = null
            popup = null
            popupView = null
            shade = null
            panel = null
            panelView = null
            card = null
            cardView = null
        } else if ((glass != popupGlass || look != Ink.entry) && popupView != null) {
            // The popup takes its ground and its look when made.
            listOfNotNull(popup, shade).forEach { it.remove() }
            popup = null
            popupView = null
            shade = null
        }
        popupGlass = glass
        Ink.entry = look
        val host = manager(gameDisplay) ?: return
        val lines = if (gameInFront) state.lines else emptyList()

        // The lookup-mode window goes on the screen first, parked: the strips, the mark and the entry are
        // then all over it, so when it covers the game it does not cover them.
        val cover = focus ?: Win(OverlayFocusView(this, host.first), host.second, FOCUS_FLAGS).also {
            focus = it
            it.addParked()
        }

        // Tap strips: one per row of text with a place on screen. Not under the wheel or its card, which a
        // strip made after them would lie over, nor under the question over a new game.
        var used = 0
        if (stripsOn && !wheelUp && !vnShown() && !hidden && picker == null && TapGate.open(prefs().tapLookup, hasController(), state.controllerMode, asking)) {
            lines.forEachIndexed { index, line ->
                for (box in line.geometry?.rows ?: emptyList()) {
                    if (box.width <= 0 || box.height <= 0) continue
                    val strip = strips.getOrNull(used) ?: Win(OverlayStripView(this, host.first), host.second, STRIP_FLAGS).also { strips += it }
                    (strip.view as OverlayStripView).bind(index, box.left, box.top - STRIP_SLOP)
                    strip.place(box.left, box.top - STRIP_SLOP, box.width, box.height + 2 * STRIP_SLOP)
                    used++
                }
            }
        }
        for (i in used until strips.size) strips[i].hide()
        // Text to tap: the popup is made now, after this drawing, so the first tap does not wait for its page.
        if (lines.isNotEmpty() && popupView == null && entryOverGame(otherDisplay())) {
            val display = gameDisplay
            handler.post {
                if (popupView == null && gameDisplay == display) {
                    popupView = OverlayPopupView(this, host.first).also { it.entry.prewarm(styles(), Ink.entry) }
                }
            }
        }

        // The mark around the looked-up word: one piece for each row it is on.
        val spans = if (gameInFront && state.selected && !aside && !hidden) state.selectedLine?.geometry?.spanBoxes(state.spanStart, state.markEnd) ?: emptyList() else emptyList()
        spans.forEachIndexed { i, piece ->
            val win = marks.getOrNull(i) ?: Win(
                View(host.first).apply { background = rounded(Ink.WASH, Ink.ACCENT, host.first.dp(3f).toFloat(), host.first.dp(1.5f)) },
                host.second, PASSIVE_FLAGS,
            ).also { marks += it }
            win.place(piece.left - MARK_PAD, piece.top - MARK_PAD, piece.width + 2 * MARK_PAD, piece.height + 2 * MARK_PAD)
        }
        for (i in spans.size until marks.size) marks[i].hide()
        val span = spans.firstOrNull()

        // The lines, on the other screen if there is one. The entry: beside the word over the game,
        // unless the word was picked on the lines' screen or Settings puts every entry there.
        val other = otherDisplay()
        if (other != Display.INVALID_DISPLAY) renderPanel(other) else panel?.hide()
        if (!aside && !wheelUp && !vnShown() && !hidden && entryOverGame(other) && !(pickedOnPanel && panel?.shown == true)) renderPopup(host, span) else hidePopup()
        renderTextMarks(host, lines)

        // Lookup mode: a window that can take focus, and so the controller. It is also up for a
        // moment whenever the controller has to be brought back to the game's screen. The wheel, its
        // card and a box drawn from the wheel hold the controller too, but not while a
        // question is written: the card takes the focus then, for the keyboard.
        val padOurs = wheelOpen || (cardFor != null && !cardTyping()) || pickerPad || vnShown()
        val holding = (state.controllerMode || padOurs) && gameInFront
        if (holding || bringing) {
            // Over a game it covers the whole screen, seen through: a tap that misses the words and the entry
            // lands on it and not on the game, and nothing but our own windows is left to take the buttons.
            // The game is not told of it, as it would be of a screen put over it, so nothing pauses.
            // An ordinary app that was asked to be read keeps its taps: one elsewhere ends the reading. A game's box
            // read when asked is still the game's: the wheel drawn in this window needs all of it.
            val whole = if (holding && (!asking || askingGame)) bounds(gameDisplay) else null
            if (whole != null) cover.place(0, 0, whole.width, whole.height) else cover.place(0, 0, FOCUS_PX, FOCUS_PX)
            if (holding) cover.view.requestFocus()
        } else {
            cover.hide()
        }
        // The wheel is drawn in that window, which has the controller: the corner our own tap lands on to
        // bring the controller is its own.
        (cover.view as OverlayFocusView).wheel.let { wheel ->
            wheel.visibility = if (wheelOpen) View.VISIBLE else View.GONE
            if (wheelOpen) {
                val p = prefs()
                wheel.tick = p.wheelTick
                wheel.iconsOnly = p.wheelIconsOnly
                wheel.scale = p.wheelSize / 100f
                wheel.dimPercent = p.wheelDim
                wheel.holes = wheelLine?.geometry?.rows.orEmpty()
                wheel.caption = wheelLine?.takeIf { it.geometry == null }?.text?.replace('\n', ' ').orEmpty()
                wheel.boxes = gameBoxes()
                wheel.choiceBox = choiceBox()
                wheel.always = alwaysBoxes()
                wheel.whyNot = { wheelWhyNot(it) }
                wheel.note = { wheelNote(it) }
                wheel.today = today
            }
        }
        renderCard(other)
        renderGuide()
    }

    // ── furigana and known words ─────────────────────────────────────────────

    /** The readings and Anki marks of the lines on screen, from the service; empty while both are off. */
    private var textMarks: List<LineMarks> = emptyList()
    private var textLayer: Win? = null

    /** Where the layer draws, in display pixels: what a picture of the screen shows of it. */
    private var textDrawn: List<Box> = emptyList()

    /**
     * The readings and strokes are off the game's screen while this is set: the text under them has
     * changed, and they would be over the new text and in the picture it is read from. Unlike [aside],
     * which a word looked up is put back from after a moment, they stay off until the new text is read.
     */
    var textMarksAside = false
        set(value) {
            if (field == value) return
            field = value
            render()
        }

    /** Whether the readings and strokes are all of ours that a picture of the game's screen would show. */
    val onlyTextMarks: Boolean get() = textLayer?.shown == true && marks.none { it.shown } && popup?.shown != true && guideOutlineWin?.shown != true

    /** The marks for the lines now on screen, by each line's text: readings over kanji, and a stroke under a word for its Anki card. */
    fun onTextMarks(marks: List<LineMarks>) {
        if (marks == textMarks) return
        textMarks = marks
        render()
    }

    /** What is said under the entry of the word looked up: the lookup's own message, or that this is the line's one new word. */
    internal fun entryMessage(state: LookupState): String? {
        state.message?.let { return it }
        // Said of the word in the line, not of a kanji or a linked word gone to from it, nor of another entry.
        if (state.backTo != null || state.entryIndex != 0 || state.button != CardButton.ADD) return null
        val marks = textMarks.firstOrNull { it.text == state.selectedLine?.text }?.words.orEmpty()
        return if (marks.any { it.only && it.start == state.spanStart }) "The only new word in this line" else null
    }

    /**
     * Furigana and the known words' strokes, in one window no touch lands on.
     * Gone while a clean picture is wanted ([aside]), under the wheel and
     * while LFG is hidden.
     */
    private fun renderTextMarks(host: Pair<Context, WindowManager>, lines: List<LookupLine>) {
        val drawn = if (textMarks.isEmpty() || aside || textMarksAside || wheelUp || hidden || picker != null) emptyList() else {
            val byText = textMarks.associateBy { it.text }
            lines.flatMap { line -> line.geometry?.let { g -> byText[line.text]?.let { TextMarksView.place(host.first, g, it) } }.orEmpty() }
        }
        if (drawn.isEmpty()) {
            textLayer?.hide()
            return
        }
        val screen = bounds(gameDisplay) ?: return
        val win = textLayer ?: Win(TextMarksView(host.first), host.second, PASSIVE_FLAGS).also { textLayer = it }
        (win.view as TextMarksView).show(drawn)
        // A reading's outline runs a little past its box: the picture is told of that too, or it would look like text changing.
        textDrawn = drawn.map { mark ->
            val spill = if (mark.text == null) 2 else minOf(mark.box.width, mark.box.height) / 3 + 3
            Box(mark.box.left - spill, mark.box.top - spill, mark.box.right + spill, mark.box.bottom + spill)
        }
        win.place(0, 0, screen.width, screen.height)
    }

    /** True for the moment [bringController] has the focus window up to be tapped. */
    private var bringing = false

    /**
     * Brings the controller to the game's screen. On a two-screen handheld the
     * buttons go to whichever screen was last touched on something that takes
     * focus: after a page of the app, or the launcher, on the other screen,
     * that is not the game's, and neither the game nor lookup mode hears them.
     * A tap on our own focus window, in the corner of the game's screen, makes
     * that screen the one again without touching the game.
     */
    internal fun bringController() {
        if (gameDisplay == Display.INVALID_DISPLAY || !gameInFront) return
        bringing = true
        render()
        handler.postDelayed({ tapOn(gameDisplay, FOCUS_PX / 2, FOCUS_PX / 2) }, 60)
        // Long enough for the tap, which waits until the window is seen to be up.
        handler.postDelayed({
            bringing = false
            render()
        }, 600)
    }

    // ── the read button and the region picker ────────────────────────────────

    /** The read button on [displayId], or nowhere for null. */
    fun showReadButton(displayId: Int?) {
        if (displayId == null || displayId == Display.INVALID_DISPLAY) {
            readButton?.hide()
            return
        }
        if (displayId != readButtonDisplay) {
            readButton?.remove()
            readButton = null
            readButtonDisplay = displayId
        }
        val host = manager(displayId) ?: return
        val screen = bounds(displayId) ?: return
        val size = host.first.dp(48f)
        if (buttonX < 0) {
            buttonX = screen.width - size - host.first.dp(8f)
            buttonY = screen.height * 2 / 5
        }
        buttonX = buttonX.coerceIn(0, (screen.width - size).coerceAtLeast(0))
        buttonY = buttonY.coerceIn(0, (screen.height - size).coerceAtLeast(0))
        val win = readButton ?: Win(OverlayReadButtonView(this, host.first), host.second, BUTTON_FLAGS).also { readButton = it }
        (win.view as OverlayReadButtonView).active = asking || state.lines.isNotEmpty() && !gameInFront
        win.place(buttonX, buttonY, size, size)
    }

    /** A message on [displayId] for a few seconds; kept off [avoid], such as a box being read. */
    fun notice(displayId: Int, text: String, avoid: Box? = null) {
        if (displayId != noticeDisplay) {
            notice?.remove()
            notice = null
            noticeDisplay = displayId
        }
        val host = manager(displayId) ?: return
        val screen = bounds(displayId) ?: return
        val context = host.first
        val win = notice ?: Win(
            context.label(14f, Ink.TEXT).apply {
                background = rounded(Ink.SURFACE, Ink.BORDER_STRONG, context.dp(8f).toFloat())
                setPadding(context.dp(16f), context.dp(12f), context.dp(16f), context.dp(12f))
                gravity = Gravity.CENTER
            },
            host.second, PASSIVE_FLAGS,
        ).also { notice = it }
        val view = win.view as TextView
        view.text = text
        val width = minOf(screen.width - context.dp(32f), context.dp(520f))
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(screen.height, View.MeasureSpec.AT_MOST))
        val height = view.measuredHeight
        val left = (screen.width - width) / 2
        val margin = context.dp(16f)
        var top = screen.height - height - context.dp(56f)
        if (avoid != null && avoid.intersects(Box(left, top, left + width, top + height))) {
            // Above the box where there is room, else below it, else at the top of the screen.
            top = when {
                avoid.top - height - margin >= margin -> avoid.top - height - margin
                avoid.bottom + margin + height <= screen.height - margin -> avoid.bottom + margin
                else -> margin
            }
        }
        win.place(left, top, width, height)
        handler.removeCallbacks(hideNotice)
        handler.postDelayed(hideNotice, NOTICE_MS)
    }

    /** The size of a screen, as a box at its corner; null for a screen that is gone. */
    fun screen(displayId: Int): Box? = bounds(displayId)

    /**
     * A screen-sized window to draw a box on; it reports what was chosen for
     * the box and goes. Over a game, [game] is that game: the box is then its
     * dialogue box. From lookup mode ([lookup]) the controller draws it as well
     * as a finger.
     */
    fun pickRegion(displayId: Int, game: PickFor? = null, lookup: Boolean = false, once: Boolean = false) {
        val host = manager(displayId) ?: run {
            padPickFailed()
            return
        }
        val screen = bounds(displayId) ?: run {
            padPickFailed()
            return
        }
        picker?.remove()
        pickingFor = game
        pickingOn = displayId
        // The controller is ours in lookup mode, or from the wheel, and only on the game's screen.
        val pad = lookup && displayId == gameDisplay
        if (pad) input.release()
        pickerPad = pad
        val view = RegionPicker(host.first, game, pad, prefs().swapConfirm, ::ownTouch, once) { picked ->
            closePicker()
            onPicked(picked)
        }
        val win = Win(view, host.second, PICKER_FLAGS)
        picker = win
        pickerView = view
        win.place(0, 0, screen.width, screen.height)
        panelView?.refresh()
        render()
    }

    /** Whether a box is being drawn. */
    val picking: Boolean get() = picker != null

    /** The box picker goes, with nothing chosen. */
    fun closePicker() {
        picker?.remove()
        picker = null
        pickerView = null
        panelView?.refresh()
        // Drawn from the wheel, the controller goes back to the game. Drawn by touch too, the strips and
        // readings kept off the picker come back now, not at the next line.
        pickerPad = false
        render()
    }

    /** A box was to be drawn from the wheel, and there turned out to be nothing to draw it on: the controller is the game's again. */
    fun padPickFailed() {
        if (!pickerPad || picker != null) return
        pickerPad = false
        render()
    }

    fun destroy() {
        displays.unregisterDisplayListener(screensChanged)
        input.release()
        // Everything posted, the popup's prewarm and the checks among it, would run on windows that are gone.
        handler.removeCallbacksAndMessages(null)
        notice?.remove()
        guideWin?.remove()
        guideOutlineWin?.remove()
        picker?.remove()
        pickerView = null
        readButton?.remove()
        (strips + marks + listOfNotNull(popup, shade, focus, panel, card)).forEach { it.remove() }
        strips.clear()
        marks.clear()
    }

    // ── AI answers, wheel & cards (public entry points) ──────────────────────

    /** The conversations kept were read in, or one was added to elsewhere. */
    fun onExplained() = talkChanged()

    /** A question about a line was answered, and [conversation] has the answer; or it was not, and [error] says why. */
    fun onMore(lineId: String, error: String?) {
        val asked = moreAsked[lineId]
        if (error == null || asked == null) moreAsked.remove(lineId) else moreAsked[lineId] = More(asked.question, busy = false, error = error)
        talkChanged()
    }

    /** The recap asked for, from the service. */
    fun onRecap(what: RecapOf, text: String?, error: String?) {
        recaps[what] = Answer(text ?: recaps[what]?.text, error = error)
        panelView?.refresh()
        if (cardFor == WheelAction.RECAP || cardFor == WheelAction.NEXT) render()
        nextWaiting?.let {
            nextWaiting = null
            askRecapOf(it, RecapOf.NEXT)
        }
    }

    /** What has been written so far of the answer to Translate or Explain, from the service; too late, it is let go. */
    fun onAnswerText(lineId: String, what: Ask, text: String) {
        val asked = answers(what)
        val now = asked[lineId]?.takeIf { it.busy } ?: return
        asked[lineId] = Answer(now.text, busy = true, partial = text)
        panelView?.refresh()
        if (cardFor == WheelAction.TRANSLATE || cardFor == WheelAction.EXPLAIN) render()
    }

    /** What has been written so far of the answer to a question about a line. */
    fun onMoreText(lineId: String, text: String) {
        val now = moreAsked[lineId]?.takeIf { it.busy } ?: return
        moreAsked[lineId] = More(now.question, busy = true, partial = text)
        talkChanged()
    }

    /** What has been written so far of a recap. */
    fun onRecapText(what: RecapOf, text: String) {
        val now = recaps[what]?.takeIf { it.busy } ?: return
        recaps[what] = Answer(now.text, busy = true, partial = text)
        panelView?.refresh()
        if (cardFor == WheelAction.RECAP || cardFor == WheelAction.NEXT) render()
    }

    /** A game's recap conversation changed (here or on the app's Recap screen). */
    fun onRecapTalkChanged() {
        panelView?.refresh()
        if (cardFor == WheelAction.RECAP) render()
    }

    /** A follow-up question about a recap was answered, or failed with [error]. */
    fun onRecapTalk(gameId: String, error: String?) {
        val asked = recapMoreAsked[gameId]
        if (error == null || asked == null) recapMoreAsked.remove(gameId)
        else recapMoreAsked[gameId] = More(asked.question, busy = false, error = error)
        onRecapTalkChanged()
    }

    /** What has been written so far of the answer to a follow-up question about a recap. */
    fun onRecapTalkText(gameId: String, text: String) {
        val now = recapMoreAsked[gameId]?.takeIf { it.busy } ?: return
        recapMoreAsked[gameId] = More(now.question, busy = true, partial = text)
        onRecapTalkChanged()
    }

    /** What has been written so far of a wheel tile's answer about a line. */
    fun onLineText(lineId: String, slice: WheelSlice, text: String) {
        val key = lineId to lineKey(slice)
        val now = lineAnswers[key]?.takeIf { it.busy } ?: return
        lineAnswers[key] = Answer(now.text, busy = true, partial = text)
        if (cardFor?.asksOfLine == true) render()
    }

    /** What has been written so far of the answer to a question about the game. */
    fun onGameText(text: String) {
        val now = gameAnswer?.takeIf { it.busy } ?: return
        gameAnswer = Answer(now.text, busy = true, partial = text)
        if (cardFor == WheelAction.ASK) render()
    }

    /** The answer to Translate or Explain, from the service. */
    fun onAnswer(lineId: String, what: Ask, text: String?, error: String?) {
        val asked = answers(what)
        asked[lineId] = Answer(text ?: asked[lineId]?.text, error = error)
        panelView?.refresh()
        if (cardFor == WheelAction.TRANSLATE || cardFor == WheelAction.EXPLAIN) render()
    }

    /**
     * Opens the wheel over the game, as the shortcut is held; false when it
     * cannot open now. It acts on the line of the word looked up, else the
     * newest line on screen.
     */
    fun openWheel(): Boolean = openWheelImpl()

    /** The shortcut that opened the wheel was let go: the slice pointed at is picked, or, with none, the wheel stays to be pointed at and chosen with A. */
    fun letGoWheel() = letGoWheelImpl()

    /** The wheel and its card go, with nothing more done. */
    fun putAwayWheel() = putAwayWheelImpl()

    /** What the model said for [slice] about a line, from the service. */
    fun onLineAnswer(lineId: String, slice: WheelSlice, text: String?, error: String?) {
        val key = lineId to lineKey(slice)
        lineAnswers[key] = Answer(text ?: lineAnswers[key]?.text, error = error)
        if (cardFor?.asksOfLine == true) render()
    }

    /** A notice over the game, from the service: what a tile did. */
    fun say(text: String) {
        if (gameDisplay != Display.INVALID_DISPLAY) notice(gameDisplay, text, wheelLine?.geometry?.rows?.reduceOrNull { a, b -> a.union(b) })
    }

    /** The answer to a question asked from the wheel, from the service. */
    fun onGameAnswer(text: String?, error: String?) {
        gameAnswer = Answer(text ?: gameAnswer?.text, error = error)
        if (cardFor == WheelAction.ASK) render()
    }

    /** One of the app's pages, on the screen the lines are on: Stats, Names, Search or Settings, from the wheel. */
    fun openPage(page: String, gameId: String?) = openApp(
        Intent(MainActivity.ACTION_OPEN)
            .putExtra(MainActivity.EXTRA_PAGE, page)
            .putExtra(MainActivity.EXTRA_GAME, gameId),
    )

    internal companion object {
        const val TAG = "LfgOverlay"
        const val STRIP_SLOP = 6
        const val MARK_PAD = 3
        const val BASE = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS
        const val STRIP_FLAGS = BASE or LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        const val BUTTON_FLAGS = BASE or LayoutParams.FLAG_NOT_TOUCH_MODAL
        const val PICKER_FLAGS = BASE

        const val NOTICE_MS = 3500L

        val DPAD_KEYS = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)

        /** How many of the game's lines the lines' screen lists, and how much unkept text on screen. */
        const val HISTORY_SHOWN = 40
        const val UNKEPT_SHOWN = 12

        /** How many of the game's lines the wheel's Lines card lists. */
        const val LINES_SHOWN = 15

        /** How many of the game's lines Recent lines offers. */
        const val RECENT_SHOWN = 8

        /** The boxes' wheel among the wheels gone into: it fills itself, and is none of the player's. */
        const val BOXES_LEVEL = "\u0000boxes"

        /** Sub-wheel inside [BOXES_LEVEL] listing every drawn box to delete from the wheel. */
        const val DELETE_BOX_LEVEL = "\u0000deletebox"

        /** The routes wheel's id in the path of wheels gone into: it fills itself with the guide's routes. */
        const val GUIDE_LEVEL = "\u0000guide"

        /** How long after LFG is pressed the lines' screen stays away, for the app's page to come to the front. */
        const val APP_OPENING_MS = 2000L

        /** The popup's corners, as Hachidori's, and the room round it for its shadow. */
        const val SHADE_DP = 18f

        /** How long after a touch outside the strips to wait for the strip or entry it may have been on. */
        const val OUTSIDE_WAIT_MS = 120L
        const val OWN_TOUCH_SLACK_MS = 60L
        const val PASSIVE_FLAGS = BASE or LayoutParams.FLAG_NOT_TOUCHABLE
        const val POPUP_FLAGS = BASE or LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        const val PANEL_FLAGS = BASE or LayoutParams.FLAG_NOT_TOUCH_MODAL

        // Focusable, so it holds the controller. Our own tap lands in its corner to bring the controller to
        // this screen. Over a game in lookup mode it is the whole screen; otherwise a few pixels in that
        // corner, so every other tap still reaches the strips and the app.
        const val FOCUS_FLAGS = LayoutParams.FLAG_NOT_TOUCH_MODAL or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS
        const val FOCUS_PX = 4
    }
}
