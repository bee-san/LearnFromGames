// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.overlay

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.core.OneScreenTile
import io.github.beesan.lfg.core.WheelAction
import io.github.beesan.lfg.core.WheelAim
import io.github.beesan.lfg.core.WheelLevels
import io.github.beesan.lfg.core.WheelSet
import io.github.beesan.lfg.core.WheelSlice
import io.github.beesan.lfg.data.GameLine
import io.github.beesan.lfg.lookup.storyLine
import io.github.beesan.lfg.ui.GameSounds

internal fun OverlayHost.openWheelImpl(): Boolean {
    if (!canOpenWheel) return false
    closeCard()
    wheelLine = state.selectedLine?.takeIf { state.selected }
        ?: state.lines.storyLine()
        ?: state.lines.lastOrNull { it.geometry != null }
    wheelOpen = true
    wheelHeld = true
    hidden = false
    wheelSet = wheels()
    wheelPath.clear()
    showLevel(WheelSet.TOP)
    sound(GameSounds.Sound.OPEN)
    onWheelOpened()
    aimAfresh = false
    // Lookup under the wheel stops where it is: nothing may keep stepping while the wheel has the controller.
    input.release()
    render()
    bringController()
    return true
}

internal fun OverlayHost.letGoWheelImpl() {
    if (!wheelOpen) return
    wheelHeld = false
    val slice = hovered()
    if (slice != null) pickWheel(slice) else render()
}

internal fun OverlayHost.hovered(): WheelSlice? = focusView()?.wheel?.hover?.let { wheelLevel.getOrNull(it) }

/** What the wheel does is heard, while Settings › Appearance has its sounds on. */
internal fun OverlayHost.sound(sound: GameSounds.Sound) = GameSounds.play(sound)

/** The Boxes wheel of the game in front: its boxes, Choice box, New box, and Delete box while any box is drawn. */
internal fun OverlayHost.boxesLevel(): List<WheelSlice> {
    val boxes = gameBoxes()
    val hasChoice = choiceBox() != null
    return WheelLevels.boxes(boxes.size, choiceDrawn = hasChoice, hasDrawn = hasChoice || boxes.any { it != null })
}

/** The Delete box sub-wheel: every box currently drawn on screen. */
internal fun OverlayHost.deleteBoxesLevel(): List<WheelSlice> {
    val drawn = gameBoxes().mapIndexedNotNull { i, b -> (i + 1).takeIf { b != null } }
    return WheelLevels.deleteBoxes(drawn, choiceDrawn = choiceBox() != null)
}

/** The box slot a slice acts on (0 for Choice box, 1+ for Box N), or null for other slices. */
internal fun OverlayHost.boxSlotOf(slice: WheelSlice): Int? = when {
    slice.deleteBoxSlot != null -> slice.deleteBoxSlot
    slice.isChoiceBox -> PickFor.CHOICE
    slice.action == WheelAction.BOX -> slice.box
    else -> null
}

/** Whether box [slot] (0 for Choice box, 1+ for Box N) is currently drawn for the game in front. */
internal fun OverlayHost.boxDrawn(slot: Int): Boolean =
    if (slot == PickFor.CHOICE) choiceBox() != null else gameBoxes().getOrNull(slot - 1) != null

/** The wheel shows the wheel [id], gone into from the one showing, or with [back] come back to: nothing is pointed at. */
internal fun OverlayHost.showLevel(id: String, back: Boolean = false) {
    if (!back) wheelPath += id
    wheelLevel = when (id) {
        OverlayHost.BOXES_LEVEL -> boxesLevel()
        OverlayHost.DELETE_BOX_LEVEL -> deleteBoxesLevel()
        OverlayHost.GUIDE_LEVEL -> guideLevel()
        // A game with a route guide has its tile on the wheel, put there by itself when the player has not.
        WheelSet.TOP -> wheelSet.level(id).let { top -> if (guideOffered() && top.none { it.action == WheelAction.GUIDE }) top + WheelSlice(WheelAction.GUIDE) else top }
        else -> wheelSet.level(id)
    }
    padHeld.clear()
    aimAfresh = true
    val wheel = focusView()?.wheel ?: return
    wheel.slices = wheelLevel
    wheel.heading = when {
        wheelPath.size <= 1 -> ""
        id == OverlayHost.BOXES_LEVEL -> "Boxes"
        id == OverlayHost.DELETE_BOX_LEVEL -> "Delete box"
        id == OverlayHost.GUIDE_LEVEL -> "Routes"
        else -> wheelSet[id]?.name.orEmpty()
    }
    // It opens pointing where it was picked last, when Settings says so.
    if (prefs().wheelStartLast) lastPick[id]?.takeIf { it in wheelLevel.indices }?.let { wheel.hover = it }
}

internal fun OverlayHost.putAwayWheelImpl() {
    if (!wheelUp) return
    // Heard only when the ring itself goes with nothing picked: after a pick it has gone already.
    if (wheelOpen) sound(GameSounds.Sound.AWAY)
    wheelOpen = false
    wheelHeld = false
    closeCard()
    render()
}

/** The wheel [slice] opens, by its id, or null for a slice that acts. */
internal fun OverlayHost.levelOf(slice: WheelSlice): String? = when (slice.action) {
    WheelAction.WHEEL -> slice.wheel.takeIf { wheelSet[it] != null }
    WheelAction.BOXES -> OverlayHost.BOXES_LEVEL
    WheelAction.GUIDE -> when {
        slice.guide.isEmpty() -> OverlayHost.GUIDE_LEVEL
        slice.guide == WheelSlice.BOX_DELETE_MENU -> OverlayHost.DELETE_BOX_LEVEL
        else -> null
    }
    else -> null
}

/** What a switch or box says in the wheel's middle. */
internal fun OverlayHost.wheelNote(slice: WheelSlice): String? = when (slice.action) {
    WheelAction.OTHER_SCREEN -> when {
        oneScreen() -> "Off for this game"
        prefs().secondScreenPanel -> "On · pick to turn off"
        else -> "Off · pick to turn on"
    }
    WheelAction.ONE_SCREEN -> OneScreenTile.note(prefs().oneScreenEveryGame, gameOneScreen())
    WheelAction.BOX -> if (slice.deleteBoxSlot != null) null else when {
        gameBoxes().getOrNull(slice.box - 1) == null -> "Not drawn yet · pick to draw"
        slice.box > 1 && slice.box in alwaysBoxes() -> "Always read · X redraw · Y delete"
        else -> "Read · X redraw · Y delete"
    }
    else -> tileNote(slice)
}

internal fun OverlayHost.lineKey(slice: WheelSlice) = if (slice.action == WheelAction.PROMPT) "prompt:" + slice.prompt else slice.action.id

/** Why [slice] cannot act now, said in the wheel's middle; null when it can. */
internal fun OverlayHost.wheelWhyNot(slice: WheelSlice): String? {
    val p = prefs()
    val setUp = "Set up in Settings › Translation"
    if (slice.action.asksOfLine) {
        return when {
            !p.aiReady -> setUp
            slice.action == WheelAction.PROMPT && slice.prompt.isBlank() -> "Write its question in Settings › Wheel"
            wheelLine == null -> "Nothing read on this screen yet"
            wheelLine?.lineId == null -> "This text isn't saved to your history"
            else -> null
        }
    }
    return when (slice.action) {
        // A Box tile is for a box the game has; only box 1 is drawn from here when it is not there yet.
        WheelAction.BOX -> if (slice.deleteBoxSlot != null) null else "This game has no Box ${slice.box}".takeIf { slice.box > maxOf(gameBoxes().size, 1) }
        WheelAction.BACK -> null
        WheelAction.RECENT -> "Nothing read in this game yet".takeIf { recentLines().isEmpty() }
        WheelAction.TRANSLATE, WheelAction.EXPLAIN -> when {
            !(if (slice.action == WheelAction.TRANSLATE) p.translateReady else p.aiReady) -> setUp
            wheelLine == null -> "Nothing read on this screen yet"
            wheelLine?.lineId == null -> "This text isn't saved to your history"
            else -> null
        }
        WheelAction.RECAP, WheelAction.NEXT -> when {
            !p.aiReady -> setUp
            gameLineNow() == null -> "Nothing read in this game yet"
            else -> null
        }
        WheelAction.ASK -> when {
            !p.aiReady -> setUp
            !p.ask -> "Turn on Ask in Settings › Translation"
            else -> null
        }
        WheelAction.GUIDE -> if (slice.guide.isEmpty()) guideWhyNot() else null
        // One screen is asked for: the other screen's panel cannot be turned on for this game.
        WheelAction.OTHER_SCREEN -> "Off for this game".takeIf { oneScreen() }
        // One screen for every game: this game's own switch has nothing left to change.
        WheelAction.ONE_SCREEN -> OneScreenTile.whyNot(prefs().oneScreenEveryGame)
        WheelAction.WHEEL, WheelAction.BOXES, WheelAction.READ_ONCE, WheelAction.NEW_BOX,
        WheelAction.LINES, WheelAction.HIDE,
        -> null
        else -> tileWhyNot(slice, wheelLine)
    }
}

/** B, the Back tile, or a tap in the middle: up to the wheel this one was opened from, or from the top one the wheel goes. */
internal fun OverlayHost.backWheel() {
    if (wheelPath.size <= 1) return putAwayWheel()
    wheelPath.removeAt(wheelPath.size - 1)
    showLevel(wheelPath.last(), back = true)
    sound(GameSounds.Sound.BACK)
    render()
}

/** The game's newest kept lines, newest first: what Recent lines offers. */
internal fun OverlayHost.recentLines(): List<GameLine> {
    val game = gameLineNow() ?: return emptyList()
    return history.filter { it.gameId == game.gameId }.take(OverlayHost.RECENT_SHOWN)
}

internal fun OverlayHost.pickWheel(slice: WheelSlice) {
    wheelHeld = false
    // A slice that cannot act does nothing: the wheel says why, and stays.
    if (wheelWhyNot(slice) != null) {
        sound(GameSounds.Sound.NO)
        return render()
    }
    wheelPath.lastOrNull()?.let { at -> wheelLevel.indexOf(slice).takeIf { it >= 0 }?.let { lastPick[at] = it } }
    // A wheel opens in the wheel, which stays up.
    levelOf(slice)?.let {
        showLevel(it)
        sound(GameSounds.Sound.INTO)
        return render()
    }
    if (slice.action == WheelAction.BACK) return backWheel()
    slice.deleteBoxSlot?.let { slot -> return deleteBoxFromWheel(slot) }
    if (slice.action == WheelAction.GUIDE) {
        sound(GameSounds.Sound.PICK)
        wheelOpen = false
        return pickGuide(slice)
    }
    sound(GameSounds.Sound.PICK)
    // Settings › Wheel can keep it open after a tile that opens nothing over the game: Keep or Copy several times.
    val stay = prefs().wheelStay && slice.action.quick
    wheelOpen = stay
    val line = wheelLine
    when (slice.action) {
        // As in Rubi: two corners, and the box is read at once, with nothing kept.
        WheelAction.READ_ONCE -> drawBox(1, once = true)
        // A box drawn is read; one not drawn yet is drawn first.
        WheelAction.BOX -> if (gameBoxes().getOrNull(slice.box - 1) != null) {
            render()
            onReadBox(slice.box)
        } else {
            drawBox(slice.box)
        }
        WheelAction.NEW_BOX -> drawBox(gameBoxes().size + 1)
        WheelAction.TRANSLATE, WheelAction.EXPLAIN, WheelAction.RECAP, WheelAction.NEXT, WheelAction.ASK, WheelAction.LINES,
        -> openCard(slice.action)
        WheelAction.RECENT -> {
            recentCursor = 0
            openCard(slice.action)
        }
        WheelAction.HIDE -> {
            // Lookup goes too: left on under nothing drawn, it would keep the buttons and every tap from the game.
            if (state.controllerMode) controller.exitControllerMode()
            hidden = true
            render()
            notice(gameDisplay, "LFG hidden — press the shortcut to bring it back")
        }
        else -> if (slice.action.asksOfLine) {
            cardSlice = slice
            openCard(slice.action)
        } else {
            // A region is drawn with the controller too, which stays LFG's until it is drawn.
            if (slice.action == WheelAction.READ_REGION) pickerPad = true
            render()
            onTile(slice, line)
        }
    }
}

/** Deletes box [slot] (0 for Choice box, 1+ for Box N) and refreshes the wheel in place so it can be recreated at once. */
internal fun OverlayHost.deleteBoxFromWheel(slot: Int) {
    val wheel = focusView()?.wheel
    val wasHover = wheel?.hover
    sound(GameSounds.Sound.PICK)
    onDeleteBox(slot)
    val at = wheelPath.lastOrNull() ?: return
    if (at == OverlayHost.DELETE_BOX_LEVEL) {
        wheelPath.removeAt(wheelPath.size - 1)
        showLevel(wheelPath.lastOrNull() ?: WheelSet.TOP, back = true)
    } else {
        showLevel(at, back = true)
        // Keep hover on Box 1 or Choice box so Y then A immediately deletes and recreates it.
        if (wasHover != null && wheelLevel.getOrNull(wasHover)?.let(::boxSlotOf) == slot) {
            wheel.hover = wasHover
            aimAfresh = false
        }
    }
    render()
}

/**
 * The game's box [slot], or with [once] a box to read once, is drawn anew over the game from the wheel,
 * with the controller too, which stays LFG's until it is drawn. Not [fresh]: the box drawn before is
 * shown first, to keep, draw again or remove.
 */
internal fun OverlayHost.drawBox(slot: Int, once: Boolean = false, fresh: Boolean = true) {
    wheelOpen = false
    wheelHeld = false
    pickerPad = true
    render()
    onPickBox(true, once, slot, fresh)
}

/** A line chosen in Recent lines: the wheel opens again, to act on it. */
internal fun OverlayHost.useRecent(line: GameLine) {
    closeCard()
    // On screen still: the line as it is there, so it is the one left undimmed.
    wheelLine = state.lines.firstOrNull { it.lineId == line.id } ?: lookupLine(line)
    wheelOpen = true
    wheelHeld = false
    wheelSet = wheels()
    wheelPath.clear()
    showLevel(WheelSet.TOP)
    onWheelOpened()
    aimAfresh = false
    render()
    bringController()
}

/** A key while the wheel or its card holds the controller; null when neither does. */
internal fun OverlayHost.wheelKey(event: KeyEvent): Boolean? = when {
    wheelOpen -> wheelOpenKey(event)
    cardFor != null && !cardTyping() -> cardKey(event)
    vnShown() -> vnKey(event)
    else -> null
}

internal fun OverlayHost.wheelMotion(event: MotionEvent): Boolean? = when {
    wheelOpen -> pointWheel(event)
    cardFor != null && !cardTyping() -> cardMotion(event)
    // Nothing to point at: the sticks and the D-pad are kept from the game until it is answered.
    vnShown() -> event.source and InputDevice.SOURCE_CLASS_JOYSTICK != 0
    else -> null
}

/** A and B answer the question over a new game; the game gets no button until then. */
internal fun OverlayHost.vnKey(event: KeyEvent): Boolean {
    val down = event.action == KeyEvent.ACTION_DOWN
    val swap = prefs().swapConfirm
    val confirm = if (swap) KeyEvent.KEYCODE_BUTTON_B else KeyEvent.KEYCODE_BUTTON_A
    val close = if (swap) KeyEvent.KEYCODE_BUTTON_A else KeyEvent.KEYCODE_BUTTON_B
    when (event.keyCode) {
        confirm, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (down && event.repeatCount == 0) answerVn(true)
        // On release, as the card's own close is: the button's up must not be left for the game.
        close, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (!down) answerVn(false)
        else -> return KeyEvent.isGamepadButton(event.keyCode) || event.keyCode in OverlayHost.DPAD_KEYS
    }
    return true
}

internal fun OverlayHost.aim(slice: Int?) {
    if (aimAfresh) return
    val wheel = focusView()?.wheel ?: return
    if (slice == null || slice == wheel.hover) return
    wheel.hover = slice
    // With the shortcut still held, AI's or the boxes' level opens as soon as it is pointed at,
    // so letting go picks in it: hold, point at AI, point at Translate, let go.
    val into = wheelLevel.getOrNull(slice)?.takeIf { wheelHeld && prefs().wheelOpenHeld && wheelWhyNot(it) == null }?.let { levelOf(it) }
    if (into != null) showLevel(into)
    sound(if (into != null) GameSounds.Sound.INTO else GameSounds.Sound.MOVE)
}

internal fun OverlayHost.wheelOpenKey(event: KeyEvent): Boolean {
    val down = event.action == KeyEvent.ACTION_DOWN
    val swap = prefs().swapConfirm
    val confirm = if (swap) KeyEvent.KEYCODE_BUTTON_B else KeyEvent.KEYCODE_BUTTON_A
    val close = if (swap) KeyEvent.KEYCODE_BUTTON_A else KeyEvent.KEYCODE_BUTTON_B
    when (event.keyCode) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
            if (down) padHeld += event.keyCode else padHeld -= event.keyCode
            // Step round: left and right go round a wheel of any size, a slice a press.
            if (down && prefs().wheelDpad == Prefs.WHEEL_STEP) {
                aimAfresh = false
                val by = when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP -> -1
                    else -> 1
                }
                aim(WheelAim.step(focusView()?.wheel?.hover, by, wheelLevel.size))
            } else if (down) {
                // Pointed when pressed; letting one of two go leaves the slant they pointed at. A press is meant, so it points at once.
                aimAfresh = false
                aim(
                    WheelAim.pad(
                        KeyEvent.KEYCODE_DPAD_UP in padHeld, KeyEvent.KEYCODE_DPAD_DOWN in padHeld,
                        KeyEvent.KEYCODE_DPAD_LEFT in padHeld, KeyEvent.KEYCODE_DPAD_RIGHT in padHeld,
                        wheelLevel.size,
                    ),
                )
            }
        }
        confirm, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (down && event.repeatCount == 0) {
            hovered()?.let { pickWheel(it) }
        }
        // On release, as lookup's own close is: the button's up must not be left for what shows next.
        // In AI's or the boxes' level, back to the top one.
        close, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (!down) backWheel()
        // Pointed at a box that is drawn: X redraws it, Y deletes it.
        KeyEvent.KEYCODE_BUTTON_X -> if (down && event.repeatCount == 0) {
            hovered()?.let { slice ->
                val slot = boxSlotOf(slice)
                if (slot != null && slice.deleteBoxSlot == null && boxDrawn(slot)) drawBox(slot)
            }
        }
        KeyEvent.KEYCODE_BUTTON_Y -> if (down && event.repeatCount == 0) {
            hovered()?.let { slice ->
                val slot = boxSlotOf(slice)
                if (slot != null && boxDrawn(slot)) deleteBoxFromWheel(slot)
            }
        }
        else -> return KeyEvent.isGamepadButton(event.keyCode)
    }
    return true
}

/** The sticks and the D-pad on the HAT axes point at a slice; let go, the slice stays pointed at. */
internal fun OverlayHost.pointWheel(event: MotionEvent): Boolean {
    if (event.source and InputDevice.SOURCE_CLASS_JOYSTICK == 0 || event.action != MotionEvent.ACTION_MOVE) return false
    val count = wheelLevel.size
    val hx = event.getAxisValue(MotionEvent.AXIS_HAT_X)
    val hy = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
    val lx = event.getAxisValue(MotionEvent.AXIS_X)
    val ly = event.getAxisValue(MotionEvent.AXIS_Y)
    val (rx, ry) = rightStick(event)
    // A level just opened: nothing points until the sticks are back in the middle.
    if (aimAfresh) {
        val still = 0.3f * 0.3f
        if (hx == 0f && hy == 0f && lx * lx + ly * ly < still && rx * rx + ry * ry < still) aimAfresh = false
        return true
    }
    if (count == 0) return true
    if (prefs().wheelDpad == Prefs.WHEEL_STEP) {
        // Once a push, as a key press is.
        val way = if (hx <= -0.5f || hy <= -0.5f) -1 else if (hx >= 0.5f || hy >= 0.5f) 1 else 0
        if (way != wheelHat) {
            wheelHat = way
            if (way != 0) aim(WheelAim.step(focusView()?.wheel?.hover, way, count))
        }
    } else {
        aim(WheelAim.slice(hx, hy, count, dead = 0.5f))
    }
    // Whichever stick is pushed farther, once it is pushed as far as Settings › Wheel asks.
    val reach = prefs().wheelReach / 100f
    aim(if (lx * lx + ly * ly >= rx * rx + ry * ry) WheelAim.slice(lx, ly, count, reach) else WheelAim.slice(rx, ry, count, reach))
    return true
}

/** The right stick: pads disagree on its axes, Z and RZ being the common ones and RX and RY the others. */
internal fun OverlayHost.rightStick(event: MotionEvent): Pair<Float, Float> {
    val x = event.getAxisValue(MotionEvent.AXIS_Z).takeIf { kotlin.math.abs(it) > 0.2f } ?: event.getAxisValue(MotionEvent.AXIS_RX)
    val y = event.getAxisValue(MotionEvent.AXIS_RZ).takeIf { kotlin.math.abs(it) > 0.2f } ?: event.getAxisValue(MotionEvent.AXIS_RY)
    return x to y
}
