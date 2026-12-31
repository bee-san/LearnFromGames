// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.core.Shortcut
import io.github.beesan.lfg.ocr.ModelState

private val PRESET_SHORTCUTS = setOf(
    Prefs.SHORTCUT_L3, Prefs.SHORTCUT_R3, Prefs.SHORTCUT_SELECT, Prefs.SHORTCUT_START,
    Prefs.SHORTCUT_L3_R3, Prefs.SHORTCUT_L1_R1, Prefs.SHORTCUT_L2_R2, Prefs.SHORTCUT_SELECT_START,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControlsScreen(
    prefs: Prefs,
    onChange: ((Prefs) -> Prefs) -> Unit,
    hasSecondScreen: Boolean = true,
    pickingShortcut: Boolean = false,
    pressedShortcut: String? = null,
    onPickingShortcut: (Boolean) -> Unit = {},
    onBack: () -> Unit,
) = Page("Controls", onBack) {
    BackHandler(pickingShortcut) { onPickingShortcut(false) }
    val customShortcut = prefs.shortcut !in PRESET_SHORTCUTS
    Group("Lookup button") {
        Card("Lookup shortcut", "Kept from the game while you play") {
            Choice(
                listOf(Prefs.SHORTCUT_L3 to "L3", Prefs.SHORTCUT_R3 to "R3", Prefs.SHORTCUT_SELECT to "Select", Prefs.SHORTCUT_START to "Start"),
                prefs.shortcut,
            ) { v ->
                if (pickingShortcut) onPickingShortcut(false)
                onChange { it.copy(shortcut = v) }
            }
        }
        Card("Or two buttons together", "The game gets these too") {
            Choice(
                listOf(Prefs.SHORTCUT_L3_R3 to "L3 + R3", Prefs.SHORTCUT_L1_R1 to "L1 + R1", Prefs.SHORTCUT_L2_R2 to "L2 + R2", Prefs.SHORTCUT_SELECT_START to "Select + Start"),
                prefs.shortcut,
            ) { v ->
                if (pickingShortcut) onPickingShortcut(false)
                onChange { it.copy(shortcut = v) }
            }
        }
        if (pickingShortcut) {
            val detail = if (pressedShortcut != null) {
                val (first, second) = Shortcut.keys(pressedShortcut)
                if (first == second) "${Shortcut.label(pressedShortcut)} · kept from the game" else "${Shortcut.label(pressedShortcut)} · the game gets these too"
            } else {
                "Press any button or pair · hold A, B, X or Y"
            }
            Card("Custom shortcut", detail) {
                if (pressedShortcut != null) {
                    LfgButton("Use ${Shortcut.label(pressedShortcut)}", {
                        onChange { it.copy(shortcut = pressedShortcut) }
                        onPickingShortcut(false)
                    }, primary = true)
                }
                LfgButton("Cancel", { onPickingShortcut(false) })
            }
        } else {
            Card("Custom shortcut", if (customShortcut) "Current: ${shortcutLabel(prefs)}" else "Bind any other button or pair") {
                LfgButton("Press a button…", { onPickingShortcut(true) }, primary = customShortcut)
            }
        }
    }
    val word = prefs.selection != Prefs.SELECT_CHARACTER
    Group("In lookup") {
        Card(
            "Stick and D-pad",
            when {
                !word -> "Only used with Whole word selection"
                prefs.stickWords -> "Stick: words · D-pad: characters"
                else -> "D-pad: words · stick: characters"
            },
        ) {
            Choice(listOf("pad" to "D-pad by word", "stick" to "Stick by word"), if (prefs.stickWords) "stick" else "pad", enabled = word) { v -> onChange { it.copy(stickWords = v == "stick") } }
        }
        Card(
            "Tap a word",
            when (prefs.tapLookup) {
                Prefs.TAP_ALWAYS -> "A tap always looks up"
                Prefs.TAP_SHORTCUT -> "After ${shortcutLabel(prefs)}"
                else -> "After ${shortcutLabel(prefs)} with a controller"
            },
        ) {
            Choice(listOf(Prefs.TAP_AUTO to "Automatic", Prefs.TAP_SHORTCUT to "After shortcut", Prefs.TAP_ALWAYS to "Always"), prefs.tapLookup) { v -> onChange { it.copy(tapLookup = v) } }
        }
        Card("Add card button", "The other one closes") {
            Choice(listOf("a" to "A adds", "b" to "B adds"), if (prefs.swapConfirm) "b" else "a") { v -> onChange { it.copy(swapConfirm = v == "b") } }
        }
        // With Stick by word the stick does the stepping a word at a time, and ◀ ▶ a character (ControllerInput).
        Card("Selection", (if (prefs.stickWords) "The stick goes " else "▶ goes ") + if (word) "a word" else "a character") {
            Choice(listOf(Prefs.SELECT_WORD to "Whole word", Prefs.SELECT_CHARACTER to "Character"), if (word) Prefs.SELECT_WORD else Prefs.SELECT_CHARACTER) { v ->
                onChange { it.copy(selection = v) }
            }
        }
        if (prefs.learning.japanese) Card("Japanese characters only", "Skips digits and Latin letters") {
            OnOff(prefs.japaneseOnly) { v -> onChange { it.copy(japaneseOnly = v) } }
        }
        Card("Popup transparency", "How much of the game shows through") {
            Stepper(if (prefs.popupSeeThrough == 0) "Solid" else "${prefs.popupSeeThrough}%", prefs.popupSeeThrough, Prefs.SEE_THROUGH_STEPS) { v ->
                onChange { it.copy(popupSeeThrough = v) }
            }
        }
    }
    if (hasSecondScreen) {
        val everyGame = prefs.oneScreenEveryGame
        Group("Two screens") {
            Card("Use one screen for every game", "Games keep both screens · LFG's entry shows over the game") {
                OnOff(everyGame) { v -> onChange { it.copy(oneScreenEveryGame = v) } }
            }
            Card("Lines on the other screen", "As they are read") {
                OnOff(prefs.secondScreenPanel, enabled = !everyGame) { v -> onChange { it.copy(secondScreenPanel = v) } }
            }
            Card("LFG on the second screen", "Leaves the first to the game") {
                OnOff(prefs.appOnSecondScreen, enabled = !everyGame) { v -> onChange { it.copy(appOnSecondScreen = v) } }
            }
            Card("Dictionary entry", "Where it opens") {
                Choice(listOf(Prefs.ENTRY_OVER_GAME to "Over the game", Prefs.ENTRY_OTHER_SCREEN to "Other screen"), prefs.entryPlace, enabled = !everyGame) { v -> onChange { it.copy(entryPlace = v) } }
            }
        }
    }
    Group("Buttons in lookup") {
        Plain {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                KeyChip("◀ ▶", if (word && !prefs.stickWords) "Word" else "Character")
                KeyChip("▲ ▼", "Row")
                KeyChip("L stick", if (word && prefs.stickWords) "Word" else "Character")
                KeyChip("L1 R1", "Entry")
                KeyChip("Y", "Listen")
                KeyChip("R stick", "Scroll")
            }
        }
    }
}

private fun modelStatus(state: ModelState, ready: String) = when (state) {
    ModelState.Missing -> "Not downloaded"
    is ModelState.Downloading -> "Downloading… ${(state.bytes + 524288) / 1048576} MB of ${(state.total + 524288) / 1048576} MB"
    ModelState.Ready -> ready
    is ModelState.Failed -> state.reason
}

@Composable
fun RecognitionScreen(
    screenAi: ModelState,
    screenAiBuilt: Boolean,
    onDownloadScreenAi: () -> Unit,
    interfaceApart: Boolean,
    onInterfaceApart: (Boolean) -> Unit,
    readTwice: Boolean = false,
    onReadTwice: (Boolean) -> Unit = {},
    leaveScenery: Boolean = false,
    onLeaveScenery: (Boolean) -> Unit = {},
    /** Null where this Android has no way to it. */
    fasterReading: Boolean? = null,
    /** Sentence audio or animated pictures are on, so that there is a screen capture to read from. */
    capturing: Boolean = false,
    /** Furigana or known words are on, and stand over the text: it is not used then. */
    marksText: Boolean = false,
    onFasterReading: (Boolean) -> Unit = {},
    japanese: Boolean = true,
    furigana: Boolean = false,
    onFurigana: (Boolean) -> Unit = {},
    onBack: () -> Unit,
) = Page("Text recognition", onBack) {
    Group("Reader") {
        Card(
            "ScreenAI",
            if (!screenAiBuilt) "Not in this build" else modelStatus(screenAi, "Installed"),
        ) {
            if (screenAiBuilt && (screenAi is ModelState.Missing || screenAi is ModelState.Failed)) LfgButton(if (screenAi is ModelState.Failed) "Try again" else "Download", onDownloadScreenAi)
        }
        Card("Leave out menus and labels", "Still tappable · kept out of Lines and stats") {
            OnOff(interfaceApart, onChange = onInterfaceApart)
        }
        fasterReading?.let { on ->
            val what = when {
                !capturing -> "Turn on Sentence audio or Animated picture first"
                on && marksText -> "Not used while Furigana or Known words is on"
                else -> "New lines come sooner · may slow the game down"
            }
            Card("Faster reading", what) {
                OnOff(on && capturing, enabled = capturing, onChange = onFasterReading)
            }
        }
        // Both go by VOCR, which reads Japanese alone.
        if (japanese) {
            Card("Read unclear text twice", "Fewer mistakes · some lines take a little longer") {
                OnOff(readTwice, onChange = onReadTwice)
            }
            Card("Leave out scenery", "Signs and shapes in the picture · can miss a short line") {
                OnOff(leaveScenery, onChange = onLeaveScenery)
            }
        }
    }
    if (japanese) {
        Group("Over the game") {
            Card("Show furigana", "Readings over kanji in games") {
                OnOff(furigana, onChange = onFurigana)
            }
        }
    }
}

@Composable
fun MediaScreen(prefs: Prefs, recording: Boolean, onChange: ((Prefs) -> Prefs) -> Unit, onStartRecording: () -> Unit, onBack: () -> Unit) = Page("Sound and pictures", onBack) {
    Group("Audio") {
        Card("Sentence audio", "The game's voice · Android asks once a session") {
            OnOff(prefs.sentenceAudio) { v -> onChange { it.copy(sentenceAudio = v) } }
        }
        Card("Spoken line", "Android's voice, when the game has none") {
            OnOff(prefs.spokenLines) { v -> onChange { it.copy(spokenLines = v) } }
        }
    }
    Group("Screenshots") {
        Card("Animated picture", "A short moving clip instead of a still") {
            OnOff(prefs.animatedPicture) { v -> onChange { it.copy(animatedPicture = v) } }
        }
        Card("Trim black bars", "Crop card screenshots to the game") {
            OnOff(prefs.trimBars) { v -> onChange { it.copy(trimBars = v) } }
        }
    }
    if (prefs.sentenceAudio || prefs.animatedPicture) {
        Group("This session") {
            val detail = when {
                recording && prefs.sentenceAudio && prefs.animatedPicture -> "Recording game audio and the screen"
                recording && prefs.sentenceAudio -> "Recording game audio"
                recording -> "Recording the screen"
                else -> "Not recording yet · Android asks once a session"
            }
            Card("Screen capture", detail) {
                if (!recording) LfgButton("Start", onStartRecording, primary = true)
            }
        }
    }
}

/** The colour scheme, and whether it is light, dark or follows the system. Used by the app, the overlays and the widgets. */
@Composable
fun AppearanceScreen(prefs: Prefs, onChange: ((Prefs) -> Prefs) -> Unit, onBack: () -> Unit) = Page("Appearance", onBack) {
    val dark = Lfg.palette.dark
    Group("Theme") {
        Plain {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val light = Palette.of(prefs.colours, Palette.THEME_LIGHT, systemDark = false)
                val night = Palette.of(prefs.colours, Palette.THEME_DARK, systemDark = true)
                listOf(Triple(Palette.THEME_SYSTEM, "Match system", light to night), Triple(Palette.THEME_LIGHT, "Light", light to light), Triple(Palette.THEME_DARK, "Dark", night to night))
                    .forEach { (value, label, pair) ->
                        ThemePick(label, pair.first, pair.second, prefs.theme == value, Modifier.weight(1f)) { onChange { it.copy(theme = value) } }
                    }
            }
        }
    }
    // Some colours come one way only: the choice above then changes nothing, and this says why.
    Palette.fixed(prefs.colours)?.let { always ->
        val name = Palette.SCHEMES.first { it.first == prefs.colours }.second
        Hint("$name is always ${if (always) "dark" else "light"}.")
    }
    Group("Colours") {
        Plain {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // Four to a row: a longer name such as Solarized fits the narrow screen, with large text too.
                Palette.SCHEMES.chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { (value, label) ->
                            val p = Palette.of(value, if (dark) Palette.THEME_DARK else Palette.THEME_LIGHT, systemDark = dark)
                            Swatch(label, Color(p.fill), Color(p.onFill), prefs.colours == value, Modifier.weight(1f)) { onChange { it.copy(colours = value) } }
                        }
                    }
                }
            }
        }
    }
    Group("Dictionary entries") {
        Plain { EntryLookPicker(prefs) { v -> onChange { it.copy(entryLook = v) } } }
    }
    Group("Sounds") {
        Card("Button sounds") { OnOff(prefs.buttonSounds) { on -> onChange { it.copy(buttonSounds = on) } } }
        Card("Wheel and lookup sounds", "Tick and thock") {
            OnOff(prefs.gameSounds) { on -> onChange { it.copy(gameSounds = on) } }
        }
        val anySound = prefs.buttonSounds || prefs.gameSounds
        Card("Sound volume", if (anySound) "" else "Turn on a sound above first") {
            Choice(Prefs.SOUND_VOLUME_STEPS.map { it.toString() }.zip(listOf("Quiet", "Normal", "Loud")), prefs.soundVolume.toString(), enabled = anySound) { v ->
                onChange { it.copy(soundVolume = v.toInt()) }
                // Heard as it is chosen.
                GameSounds.sample(v.toInt())
            }
        }
    }
}
