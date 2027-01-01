// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.backup.Backup
import io.github.beesan.lfg.core.ShizukuGrants
import io.github.beesan.lfg.core.Updates
import io.github.beesan.lfg.data.PictureKeeper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Backing up and restoring, a spreadsheet of the lines, and automatic
 * backups to a folder, with the lines file for GameSentenceMiner.
 */
@Composable
fun BackupScreen(
    prefs: Prefs,
    onChange: ((Prefs) -> Prefs) -> Unit,
    message: String?,
    pendingRestore: String?,
    onBackUp: () -> Unit,
    onPickRestore: () -> Unit,
    onRestore: () -> Unit,
    onCancelRestore: () -> Unit,
    onExport: () -> Unit,
    onChooseFolder: () -> Unit,
    onBack: () -> Unit,
) = Page("Backup", onBack) {
    message?.let { Hint(it) }
    Group("Now") {
        Card("Back up now", "Everything, in one file") { LfgButton("Back up…", onBackUp, primary = true) }
        if (pendingRestore == null) {
            Card("Restore", "What is here is backed up first") { LfgButton("Restore…", onPickRestore) }
        } else {
            Card("Restore from $pendingRestore?", "Replaces everything here") {
                LfgButton("Cancel", onCancelRestore)
                LfgButton("Restore", onRestore, primary = true)
            }
        }
        Card("Export lines", "A spreadsheet of every line") { LfgButton("Export…", onExport) }
    }
    Group("Included in backups") {
        Card("Screenshots", "Of lines · manual and automatic") {
            Choice(listOf("in" to "Include", "out" to "Leave out"), if (prefs.backupPictures) "in" else "out") { v -> onChange { it.copy(backupPictures = v == "in") } }
        }
    }
    val autoOn = prefs.backupEvery != Prefs.BACKUP_OFF
    val last = remember(prefs.backupLast) { SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(prefs.backupLast)) }
    val status = when {
        !autoOn -> "Off"
        prefs.backupFolder.isEmpty() -> "Choose a folder first"
        prefs.backupLast == 0L -> "First one at about 04:00"
        else -> "Last: $last · " + android.text.format.Formatter.formatShortFileSize(LocalContext.current, prefs.backupLastSize)
    }
    Group("Automatic backup") {
        Card("How often", status) {
            Choice(
                listOf(Prefs.BACKUP_OFF to "Off", Prefs.BACKUP_DAILY to "Daily", Prefs.BACKUP_WEEKLY to "Weekly"),
                prefs.backupEvery,
            ) { v -> onChange { it.copy(backupEvery = v) } }
        }
        Card("Folder", Backup.folderName(prefs.backupFolder).ifEmpty { "Not chosen · a synced folder works" }) {
            LfgButton(if (prefs.backupFolder.isEmpty()) "Choose…" else "Change…", onChooseFolder)
        }
        Card("Keep", if (autoOn) "Older ones are deleted" else "Turn on automatic backup first") {
            Choice(listOf("7" to "Last 7", "30" to "Last 30", "0" to "All"), "${prefs.backupKeep}", enabled = autoOn) { v -> onChange { it.copy(backupKeep = v.toInt()) } }
        }
        Card("Lines file for GSM", if (!autoOn) "Written with each automatic backup" else if (prefs.gsmFile) "${Backup.LINES_FILE}, with each backup" else "For GameSentenceMiner") {
            OnOff(prefs.gsmFile, enabled = autoOn) { v -> onChange { it.copy(gsmFile = v) } }
        }
    }
}

/** Translating lines, and writing recaps, with OpenRouter or another service: its address and key, which model, into what, with how much before. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TranslationScreen(
    prefs: Prefs,
    onChange: ((Prefs) -> Prefs) -> Unit,
    keyTest: Pair<Boolean, String>?,
    models: MainViewModel.AiModelList,
    onTestKey: () -> Unit,
    onListModels: () -> Unit,
    onBack: () -> Unit,
) = Page("Translation", onBack) {
    // With OpenRouter, a key makes AI on; with another service, its address and a model.
    val every = prefs.translate == Prefs.TRANSLATE_EVERY
    val another = prefs.aiService == Prefs.AI_ANOTHER
    val address = prefs.service
    Group(if (another) "Another service" else "OpenRouter") {
        Card("Service", if (another) "A service of your own, on this device or online" else "The usual one") {
            Choice(
                listOf(Prefs.AI_OPENROUTER to "OpenRouter", Prefs.AI_ANOTHER to "Another service"),
                if (another) Prefs.AI_ANOTHER else Prefs.AI_OPENROUTER,
            ) { v -> onChange { it.copy(aiService = v) } }
        }
        if (!another) {
            SettingText("OpenRouter key", "Only on this device · lines you send go to OpenRouter", prefs.openRouterKey, secret = true) { v ->
                onChange { it.copy(openRouterKey = v.trim()) }
            }
            SettingText("Model", "Also writes recaps and answers", prefs.model) { v -> onChange { it.copy(model = v.trim()) } }
        } else {
            SettingText(
                "Address", "Its address, as its guide gives it", prefs.aiAddress,
                problem = (address as? io.github.beesan.lfg.ask.AiAddress.Bad)?.why?.takeIf { it.isNotEmpty() },
                example = "https://api.openai.com/v1",
            ) { v -> onChange { it.withAddress(v.trim()) } }
            SettingText("Key", "Only on this device · leave it empty if it needs none", prefs.otherKey, secret = true) { v ->
                val key = v.trim()
                // Saved for the host its address has now: a new host is never sent it.
                onChange { it.copy(otherKey = key, otherKeyHost = if (key.isEmpty()) "" else it.service.host) }
            }
            SettingText("Model", "Its model, or pick one below", prefs.aiOtherModel, example = "llama3.2") { v -> onChange { it.copy(aiOtherModel = v.trim()) } }
            Plain {
                // What another address listed is not this one's.
                val listed = models.takeIf { it.at == prefs.aiAddress.trim() }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LfgButton("List models", onListModels, enabled = address is io.github.beesan.lfg.ask.AiAddress.Another)
                    if (listed?.asking == true) Text("Asking ${prefs.aiName}…", color = Lfg.Dim, fontSize = 14.sp)
                    listed?.why?.let { Text(it, color = Lfg.Warn, fontSize = 14.sp, modifier = Modifier.weight(1f)) }
                }
                val names = listed?.names.orEmpty()
                if (names.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (name in names.take(MODELS_SHOWN)) {
                            LfgButton(name, { onChange { it.copy(aiOtherModel = name) } }, primary = name == prefs.aiOtherModel)
                        }
                    }
                    if (names.size > MODELS_SHOWN) Text("Type any other model's name above.", color = Lfg.Dim, fontSize = 13.sp)
                }
            }
        }
        SettingText("Into", "The language answers are in", prefs.translateInto) { v -> onChange { it.copy(translateInto = v) } }
        Plain {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LfgButton(if (another) "Test" else "Test key", onTestKey, primary = true, enabled = prefs.aiReady)
                keyTest?.let { (ok, text) -> Text(text, color = if (ok) Lfg.Ok else Lfg.Warn, fontSize = 14.sp, modifier = Modifier.weight(1f)) }
            }
        }
    }
    Group("Use") {
        val ready = prefs.aiReady
        // Without a key, Google Translate translates on the device: the line alone, but free and with no internet.
        val translates = prefs.translateReady
        Card(
            "Translate",
            when {
                !translates -> if (another) "Needs an address and a model for ${prefs.learning.title}" else "Needs an OpenRouter key for ${prefs.learning.title}"
                !ready && every -> "Each new line, on this device"
                !ready -> "On this device, by Google Translate"
                every -> "Each new line, as it is read"
                else -> "A button on each line"
            },
        ) {
            Choice(
                listOf(Prefs.TRANSLATE_ASK to "When asked", Prefs.TRANSLATE_EVERY to "Every line"),
                if (!translates) "" else if (every) Prefs.TRANSLATE_EVERY else Prefs.TRANSLATE_ASK,
                enabled = translates,
            ) { v -> onChange { it.copy(translate = v) } }
        }
        Card(
            "Ask",
            when {
                !ready -> if (another) "Needs an address and a model" else "Needs an OpenRouter key"
                !prefs.ask -> "Off · nothing is sent"
                another -> "Questions go to ${prefs.aiName}, without web search"
                else -> "Questions go to OpenRouter, with web search"
            },
        ) {
            OnOff(prefs.ask, enabled = ready) { v -> onChange { it.copy(ask = v) } }
        }
        Card("Lines before", if (ready) "So it knows who's speaking" else if (another) "Needs an address and a model" else "Needs an OpenRouter key") {
            Stepper(if (prefs.translateContext == 0) "None" else "${prefs.translateContext}", prefs.translateContext, Prefs.CONTEXT_STEPS, enabled = ready) { v ->
                onChange { it.copy(translateContext = v) }
            }
        }
    }
}

/** Models another service lists that the page shows; any other's name is typed in. */
private const val MODELS_SHOWN = 20

private fun formatSize(bytes: Long) = if (bytes < 1_048_576) "${(bytes + 1023) / 1024} KB" else "${(bytes + 524_288) / 1_048_576} MB"

@Composable
fun StorageScreen(
    usage: PictureKeeper.Usage?,
    keepDays: Int,
    message: String?,
    onKeepDays: (Int) -> Unit,
    onCleanUp: () -> Unit,
    wifiOnly: Boolean = false,
    onWifiOnly: (Boolean) -> Unit = {},
    onBack: () -> Unit,
) = Page("Storage", onBack) {
    if (usage == null) {
        Hint("Measuring…")
    } else {
        Group("Space used") {
            Card("Screenshots", "${formatSize(usage.screens)} · ${usage.screenCount} screenshots, ${usage.keptScreens} kept")
            Card("Line crops", formatSize(usage.crops))
            Card("Cards", formatSize(usage.cards))
            Card("Dictionaries", formatSize(usage.dictionaries))
            Card("Text recognition", formatSize(usage.reader))
            Card("Lines and stats", formatSize(usage.database))
            Card("Total") { Text(formatSize(usage.total), color = Lfg.Text, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        }
    }
    Group("Screenshots") {
        Card("Keep screenshots", "Lines and card screenshots are always kept") {
            Choice(listOf("7" to "Week", "14" to "2 weeks", "30" to "Month", "90" to "3 months", "0" to "Always"), keepDays.toString()) {
                onKeepDays(it.toInt())
            }
        }
        Card("Clean up now", message ?: "") { LfgButton("Clean up", onCleanUp) }
    }
    Group("Downloads") {
        Card("Only on Wi-Fi", "Dictionaries, updates and offline translation") {
            OnOff(wifiOnly, onChange = onWifiOnly)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DialogueScreen(
    keep: Boolean,
    state: MainViewModel.DialogueState,
    onKeep: (Boolean) -> Unit,
    onSend: () -> Unit,
    onClear: () -> Unit,
    onDiscord: () -> Unit,
    onBack: () -> Unit,
) = Page("Help improve LFG", onBack) {
    Hint("Saved screenshots help train a better text reader")
    val kept = state.kept
    var confirmingClear by rememberSaveable { mutableStateOf(false) }
    Group("Dialogue") {
        Card("Save dialogue screenshots", "Games only · each screenshot and its text") {
            OnOff(keep, onChange = onKeep)
        }
        Card("Saved so far", if (kept == null) "Counting…" else "${kept.screens} screenshot${if (kept.screens == 1) "" else "s"} · ${formatSize(kept.bytes)}")
    }
    Group("Send") {
        if (confirmingClear && (kept?.screens ?: 0) > 0) {
            Card("Delete all saved screenshots?", "This can't be undone") {
                LfgButton("Delete all", {
                    confirmingClear = false
                    onClear()
                })
                LfgButton("Keep", { confirmingClear = false }, primary = true)
            }
        } else {
            Plain {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LfgButton(if (state.busy) "Zipping…" else "Send…", onSend, primary = true, enabled = !state.busy && (kept?.screens ?: 0) > 0)
                    LfgButton("Join the Discord", onDiscord)
                    LfgButton("Delete all", { confirmingClear = true }, enabled = !state.busy && (kept?.screens ?: 0) > 0)
                }
            }
        }
    }
    Hint("Emails a zip to ${io.github.beesan.lfg.capture.DialogueSamples.EMAIL} (review it first). Over 25 MB? Share on Discord instead.")
    state.message?.let { Hint(it) }
}

/**
 * What the Version row says beside the version: how a newer LFG is coming along, or else what
 * "Check now" last [checked]. Nothing until one or the other has something to say.
 */
internal fun updateNote(state: Updates.State, checked: Updates.Checked?, checking: Boolean): String = when {
    checking -> "Checking…"
    state is Updates.State.Available -> "LFG ${state.release.version} is out"
    state is Updates.State.Downloading -> {
        val percent = "${(state.progress * 100).toInt()}%"
        if (state.instead) "LFG ${state.release.version} is out. Downloading it instead… $percent" else "Downloading LFG ${state.release.version}… $percent"
    }
    state is Updates.State.Ready -> state.newest?.let { "LFG ${it.version} is out" } ?: "LFG ${state.release.version} is ready"
    state is Updates.State.Asking -> "Checking for a newer LFG…"
    state is Updates.State.Installing -> "Installing LFG ${state.release.version}…"
    state is Updates.State.Failed -> state.reason
    checked == Updates.Checked.UP_TO_DATE -> "Up to date"
    checked == Updates.Checked.OFFLINE -> "No internet"
    checked == Updates.Checked.FAILED -> "Couldn't check"
    checked == Updates.Checked.SKIPPED -> "Test builds don't update"
    else -> ""
}

@Composable
fun HelpScreen(
    report: String?,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onBack: () -> Unit,
    /** The LFG installed, and how a newer one is coming along ([Updates.state]). */
    version: String,
    update: Updates.State,
    /** What "Check now" last found, and whether it is still asking. */
    checked: Updates.Checked?,
    checking: Boolean,
    getUpdates: Boolean,
    onGetUpdates: (Boolean) -> Unit,
    onCheck: () -> Unit,
    /** The button beside a newer LFG: fetch it, install it, or open it in the browser. */
    onUpdate: () -> Unit,
    /** Opens the reading speed test ([ReadingSpeedActivity]), which is in Japanese. */
    onSpeed: () -> Unit,
    /** Opens the device check ([DeviceCheckScreen]). */
    onDeviceCheck: () -> Unit,
    japanese: Boolean,
    /** Shizuku, for the two grants it gives once ([ShizukuGrants]). */
    shizuku: ShizukuGrants.State = ShizukuGrants.State.ABSENT,
    shizukuBusy: Boolean = false,
    shizukuError: String? = null,
    onShizuku: () -> Unit = {},
    onOpenShizuku: (() -> Unit)? = null,
) = Page("Help and diagnostics", onBack) {
    Group("Updates") {
        Card("Get updates", "Downloads new versions automatically") { OnOff(getUpdates, onChange = onGetUpdates) }
        Card("Version", listOf(version, updateNote(update, checked, checking)).filter { it.isNotEmpty() }.joinToString(" · ")) {
            when (update) {
                is Updates.State.Ready -> LfgButton("Install", onUpdate, primary = true)
                is Updates.State.Available -> LfgButton("Update", onUpdate, primary = true)
                // Not fetched or not installed: asking again tries again, and the browser can get it meanwhile.
                is Updates.State.Failed -> {
                    LfgButton("Check now", onCheck, enabled = !checking)
                    LfgButton("Update", onUpdate)
                }
                else -> LfgButton("Check now", onCheck, enabled = !checking && update is Updates.State.None)
            }
        }
    }
    // Only where it can do something, or has: given by adb too, it says so.
    if (shizuku != ShizukuGrants.State.ABSENT) {
        Group("Access") {
            Card("Shizuku", shizukuError ?: shizukuNote(shizuku, shizukuBusy)) {
                when (shizuku) {
                    ShizukuGrants.State.READY -> LfgButton("Allow", onShizuku, primary = true, enabled = !shizukuBusy)
                    ShizukuGrants.State.STOPPED -> onOpenShizuku?.let { LfgButton("Open Shizuku", it) }
                    else -> {}
                }
            }
        }
        Hint("Allowed once, kept until LFG is uninstalled.")
    }
    Group("Report") {
        Card("Diagnostics", "No keys, none of the text LFG read") {
            LfgButton("Copy", onCopy, primary = true, enabled = report != null)
            LfgButton("Share…", onShare, enabled = report != null)
        }
        // The lines it puts up are Japanese.
        Card("Reading speed", if (japanese) "Times how fast LFG reads, in about 2 minutes" else "Only for Japanese so far") {
            LfgButton("Start test", onSpeed, enabled = japanese)
        }
        Card("Device check", "Tries LFG on this device, step by step") {
            LfgButton("Open…", onDeviceCheck)
        }
    }
    Hint("Send it with what happened: github.com/bee-san/LearnFromGames/issues")
    Text(
        report ?: "Gathering…",
        color = Lfg.Dim, fontSize = 12.sp, lineHeight = 16.sp, fontFamily = FontFamily.Monospace,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Lfg.Surface).border(1.dp, Lfg.Border, RoundedCornerShape(14.dp)).padding(12.dp),
    )
}

private fun shizukuNote(state: ShizukuGrants.State, busy: Boolean) = when {
    busy -> "Asking…"
    state == ShizukuGrants.State.DONE -> "Done: reading stays on, no recording question"
    state == ShizukuGrants.State.READY -> "Keeps reading on, skips the recording question"
    else -> "Start Shizuku, then come back"
}
