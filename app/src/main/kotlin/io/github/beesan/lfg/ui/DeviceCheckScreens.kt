// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.anki.AnkiStatus
import io.github.beesan.lfg.capture.DeviceChecks
import io.github.beesan.lfg.capture.LfgAccessibilityService
import io.github.beesan.lfg.capture.SoundCapture
import io.github.beesan.lfg.core.DeviceCheck
import io.github.beesan.lfg.core.DeviceCheck.Outcome
import io.github.beesan.lfg.core.DeviceCheck.Part
import io.github.beesan.lfg.names.CharacterNames
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the device check's pages ask of the activity they are on. */
class DeviceCheckActions(
    val onCopy: () -> Unit,
    val onShare: () -> Unit,
    /** Opens [DeviceCheckActivity] for a check, on the screen games are on. */
    val onStandIn: (DeviceCheck) -> Unit,
    /** Opens the reading speed test. */
    val onSpeed: () -> Unit,
    /** Android's page of AnkiDroid, where it is force-stopped. */
    val onAnkiInfo: () -> Unit,
    /** Android's question before game sound is recorded. */
    val onListen: () -> Unit,
    val onOpen: (Page) -> Unit,
)

/** Every check with how it went, and the report of them all. Picked, a check opens on its own ([DeviceCheckStepScreen]). */
@Composable
internal fun DeviceCheckScreen(checks: DeviceChecks, actions: DeviceCheckActions, onPick: (DeviceCheck) -> Unit, onBack: () -> Unit) {
    val results by checks.results.collectAsStateWithLifecycle()
    val busy by checks.busy.collectAsStateWithLifecycle()
    val session by checks.session.collectAsStateWithLifecycle()
    var sure by remember { mutableStateOf(false) }
    Page("Device check", onBack) {
        Group {
            for (check in DeviceCheck.entries) {
                Card(check.title, intro(check), onClick = { onPick(check) }) {
                    Status(check, results[check], running = busy == check || (check == DeviceCheck.BATTERY && session != null))
                }
            }
        }
        Group("Report") {
            Card("Results so far", "Names your games, but has no keys and none of the text LFG read") {
                LfgButton("Share…", actions.onShare, primary = true)
                LfgButton("Copy", actions.onCopy)
            }
            if (results.isNotEmpty()) {
                Card("Start over", if (sure) "Every result and note goes" else "Clears every result") {
                    if (sure) {
                        LfgButton("Clear", { checks.clear(); sure = false }, enabled = busy == null && session == null)
                        LfgButton("Cancel", { sure = false })
                    } else {
                        LfgButton("Clear…", { sure = true }, enabled = busy == null && session == null)
                    }
                }
            }
        }
        Hint("Paste it into an issue: github.com/bee-san/LearnFromGames/issues")
    }
}

/** A few words for the list on what a check is of. */
private fun intro(check: DeviceCheck) = when (check) {
    DeviceCheck.DISPLAYS -> "Where the game and its lines are"
    DeviceCheck.CONTROLLER -> "Three touches, three presses"
    DeviceCheck.OVERLAYS -> "About 30 seconds to watch"
    DeviceCheck.READING -> "About 3 minutes, by itself"
    DeviceCheck.ANKI -> "Adds a card, and removes it"
    DeviceCheck.SOUND -> "Needs a voiced line"
    DeviceCheck.GAME_NAMES -> "Needs a game open in an emulator"
    DeviceCheck.BOX -> "Needs a few lines read in a game"
    DeviceCheck.CHARACTERS -> "Needs a visual novel"
    DeviceCheck.BATTERY -> "Twice 15 minutes of play"
}

@Composable
private fun Status(check: DeviceCheck, result: DeviceCheck.Result?, running: Boolean) {
    val outcome = check.outcome(result)
    val (word, colour) = when {
        running -> "Running…" to Lfg.Accent
        check.unfinished(result) -> "Not finished" to Lfg.Dim
        outcome == Outcome.PASS -> "✓ Pass" to Lfg.Ok
        outcome == Outcome.FAIL -> "✗ Fail" to Lfg.Warn
        else -> "Not run" to Lfg.Dim
    }
    Text(word, color = colour, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
}

/** One check: what to do, what it found, what only the person can say, and room for a note. */
@Composable
internal fun DeviceCheckStepScreen(check: DeviceCheck, checks: DeviceChecks, prefs: Prefs, ankiStatus: () -> AnkiStatus, builds: Map<String, CharacterNames.Build>, actions: DeviceCheckActions, onBack: () -> Unit) {
    val results by checks.results.collectAsStateWithLifecycle()
    val busy by checks.busy.collectAsStateWithLifecycle()
    val session by checks.session.collectAsStateWithLifecycle()
    val reading by LfgAccessibilityService.running.collectAsStateWithLifecycle()
    val result = results[check]
    fun done(part: Part) = result?.answers?.get(part)?.ok
    // While the battery is measured, another check would be measured with it.
    val free = busy == null && session == null
    Page(check.title, onBack) {
        if (!reading && check != DeviceCheck.ANKI) {
            Hint("Reading is off. Turn it on first, on LFG's first page.", Lfg.Warn)
        }
        Group("What to do") {
            when (check) {
                DeviceCheck.DISPLAYS -> Card("Open a game", "Wait for its first line, then come back here") {
                    LfgButton("Check", checks::screens, primary = true, enabled = free)
                }
                DeviceCheck.CONTROLLER -> Card("Follow the game's screen", "It says when to press A and when to touch the other screen") {
                    LfgButton("Start", { actions.onStandIn(check) }, primary = true, enabled = free && reading)
                }
                DeviceCheck.OVERLAYS -> Card("Watch both screens", "Look for anything that flickers or stays behind") {
                    LfgButton("Start", { actions.onStandIn(check) }, primary = true, enabled = free && reading)
                }
                DeviceCheck.READING -> Card("Leave it alone until it says Finished", if (prefs.learning.japanese) "The reading speed test opens after a few seconds" else "It takes a few seconds") {
                    LfgButton("Start", { checks.reader(actions.onSpeed) }, primary = true, enabled = free && reading)
                }
                DeviceCheck.ANKI -> Anki(checks, ankiStatus, free, actions)
                DeviceCheck.SOUND -> Sound(checks, prefs, free, actions)
                DeviceCheck.GAME_NAMES -> {
                    Card("Turn on the sources you use", "Folders, or a Steam key") { LfgButton("Game names…", { actions.onOpen(Page.GAME_NAMES) }) }
                    Card("Open a game in an emulator", "Wait 10 seconds, then come back here") { LfgButton("Check", checks::gameNames, primary = true, enabled = free) }
                }
                DeviceCheck.BOX -> Card("Play a game with a dialogue box", "Keep the box LFG offers, or draw one from the wheel. Read five lines, then come back here") {
                    LfgButton("Check", checks::box, primary = true, enabled = free)
                }
                DeviceCheck.CHARACTERS -> Characters(checks, builds, free, actions)
                DeviceCheck.BATTERY -> Battery(checks, session, busy == null && reading, ::done)
            }
        }
        if (busy == check) Hint("Checking…")
        val found = check.parts.mapNotNull { part -> result?.answers?.get(part)?.let { part to it } }
        if (found.isNotEmpty()) {
            Group("Results") {
                for ((part, answer) in found) {
                    Plain {
                        val (mark, colour) = when (answer.ok) {
                            true -> "✓" to Lfg.Ok
                            false -> "✗" to Lfg.Warn
                            null -> "–" to Lfg.Dim
                        }
                        Text("$mark ${part.label}", color = colour, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            for (line in answer.lines.filter { it.isNotBlank() }) Text(line, color = Lfg.Text, fontSize = 14.sp, lineHeight = 19.sp)
                        }
                    }
                }
            }
        }
        if (busy == null) Question(check, checks, ::done)
        if (result != null) {
            var note by remember(check) { mutableStateOf(result.note) }
            Group { SettingText("Note", "Anything else you saw. It goes in the report", note) { note = it; checks.note(check, it) } }
        }
    }
}

/** What only the person can tell, asked once LFG has done its part. */
@Composable
private fun Question(check: DeviceCheck, checks: DeviceChecks, done: (Part) -> Boolean?) {
    @Composable
    fun ask(part: Part, after: Part, question: String, detail: String, yes: Pair<String, String>, vararg no: Pair<String, String>, extra: @Composable () -> Unit = {}) {
        if (done(after) == null || done(part) != null) return
        Group("What did you see?") {
            Card(question, detail) {
                extra()
                LfgButton(yes.first, { checks.told(check, part, true, yes.second) }, primary = true)
                for ((label, words) in no) LfgButton(label, { checks.told(check, part, false, words) })
            }
        }
    }
    when (check) {
        DeviceCheck.OVERLAYS -> ask(
            Part.WINDOWS_SEEN, Part.WINDOWS, "Did it look right?", "Coming and going quickly is right", "Looked right" to "Nothing flickered or stayed behind",
            "Something flickered" to "Something flickered", "Something stayed" to "Something stayed behind",
        )
        DeviceCheck.SOUND -> if (done(Part.VOICE) == true) {
            // Kept only until LFG closes: without it there is nothing to judge.
            if (checks.hasVoice) ask(
                Part.VOICE_RIGHT, Part.VOICE, "Is this the last voiced line?", "The whole line, with nothing cut off", "Whole line" to "The last voice found was the whole line",
                "Cut off" to "The last voice found was cut off", "Not the line" to "The last voice found was not the line",
            ) { LfgButton("Play", checks::playVoice) } else if (done(Part.VOICE_RIGHT) == null) Hint("Check again to hear the voice that was found.")
        }
        DeviceCheck.GAME_NAMES -> ask(
            Part.NAME_RIGHT, Part.NAMED, "Is that the right game?", "", "Right game" to "The name was right", "Wrong game" to "The name was wrong",
        )
        DeviceCheck.BOX -> ask(
            Part.BOX_RIGHT, Part.BOX, "Were the lines read right?", "Every line once, and nothing from outside the box", "Read right" to "The lines were right",
            "Lines missing" to "Some lines were missing", "Lines wrong" to "Some lines were wrong",
        )
        DeviceCheck.CHARACTERS -> ask(
            Part.CARD_RIGHT, Part.CAST, "Look a character's name up in the game", "Does its card look right, picture and all?", "Looks right" to "The card looked right",
            "Looks wrong" to "The card looked wrong",
        )
        else -> Unit
    }
}

@Composable
private fun Anki(checks: DeviceChecks, status: () -> AnkiStatus, free: Boolean, actions: DeviceCheckActions) {
    // Seen by LFG itself, as it happens: AnkiDroid may be stopped on the other screen with this page still up.
    val now by produceState(status() to false) {
        while (true) {
            value = status() to checks.ankiStopped()
            delay(1_000)
        }
    }
    val (state, stopped) = now
    when {
        state == AnkiStatus.NOT_INSTALLED -> Card("Install AnkiDroid", "Then connect it") { LfgButton("Anki settings…", { actions.onOpen(Page.ANKI) }) }
        state == AnkiStatus.NEEDS_PERMISSION -> Card("Connect AnkiDroid", "LFG may not add cards to it yet") { LfgButton("Anki settings…", { actions.onOpen(Page.ANKI) }) }
        stopped -> Card("Add a card", "AnkiDroid is stopped. The card is removed again") { LfgButton("Add", checks::anki, primary = true, enabled = free) }
        else -> Card("Stop AnkiDroid", "Choose Force stop on its page, then come back here") { LfgButton("AnkiDroid's page…", actions.onAnkiInfo, primary = true) }
    }
}

@Composable
private fun Sound(checks: DeviceChecks, prefs: Prefs, free: Boolean, actions: DeviceCheckActions) {
    val listening by SoundCapture.running.collectAsStateWithLifecycle()
    when {
        !prefs.sentenceAudio -> Card("Turn on sentence audio", "It records the game's sound") { LfgButton("Sound and pictures…", { actions.onOpen(Page.MEDIA) }) }
        !listening -> Card("Record the game's sound", "Android asks first") { LfgButton("Start", actions.onListen, primary = true) }
        else -> Card("Play two or three voiced lines", "Come back here within a minute") { LfgButton("Check", checks::sound, primary = true, enabled = free) }
    }
}

@Composable
private fun Characters(checks: DeviceChecks, builds: Map<String, CharacterNames.Build>, free: Boolean, actions: DeviceCheckActions) {
    val novel by produceState<Pair<String, String>?>(null) {
        while (true) {
            value = checks.visualNovel()
            delay(2_000)
        }
    }
    val scope = rememberCoroutineScope()
    val found = novel
    if (found == null) {
        Card("Open a visual novel with a large cast", "Link it to VNDB in Games and apps if LFG has not") { LfgButton("Games and apps…", { actions.onOpen(Page.GAMES) }) }
        return
    }
    when (val build = builds[found.first]) {
        is CharacterNames.Build.Running -> Card(found.second, if (build.total > 0) "${build.stage} ${build.done} of ${build.total}" else build.stage)
        is CharacterNames.Build.Failed -> Card(found.second, build.reason) { LfgButton("Try again", { scope.launch { checks.buildNames() } }, primary = true, enabled = free) }
        null -> Card(found.second, "Builds its character names, again if they are there") { LfgButton("Build", { scope.launch { checks.buildNames() } }, primary = true, enabled = free) }
    }
}

@Composable
private fun Battery(checks: DeviceChecks, session: DeviceChecks.Session?, ready: Boolean, done: (Part) -> Boolean?) {
    if (session != null) {
        var left by remember { mutableLongStateOf(0L) }
        LaunchedEffect(session) {
            while (true) {
                left = (session.endsAt - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)
                delay(1_000)
            }
        }
        Card(
            "Play until the time is up",
            "${if (session.reading) "With reading" else "Without reading"}, %d:%02d left. LFG says when over the game".format(left / 60_000, left / 1_000 % 60),
        ) { LfgButton("Stop", checks::stopSession) }
        return
    }
    val plugged by produceState(checks.pluggedIn()) {
        while (true) {
            value = checks.pluggedIn()
            delay(1_000)
        }
    }
    if (plugged) {
        Card("Unplug the charger", "This is measured on the battery")
        return
    }
    fun words(part: Part) = if (done(part) == true) "Measured" else "15 minutes"
    Card("With reading", words(Part.READING_ON)) { LfgButton("Start", { checks.startSession(reading = true) }, primary = done(Part.READING_ON) != true, enabled = ready) }
    Card("Without reading", words(Part.READING_OFF)) {
        LfgButton("Start", { checks.startSession(reading = false) }, primary = done(Part.READING_ON) == true && done(Part.READING_OFF) != true, enabled = ready)
    }
    Plain { Text("Open a game within 30 seconds of Start. Play the same game both times, as bright and as loud.", color = Lfg.Text, fontSize = 14.sp, lineHeight = 19.sp) }
}
