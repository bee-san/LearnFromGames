// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.viewModelScope
import io.github.beesan.lfg.Diagnostics
import io.github.beesan.lfg.backup.Backup
import io.github.beesan.lfg.capture.DialogueSamples
import io.github.beesan.lfg.capture.LfgAccessibilityService
import io.github.beesan.lfg.core.DialogueBox
import io.github.beesan.lfg.core.Transfer
import io.github.beesan.lfg.core.TransferRead
import io.github.beesan.lfg.core.WheelSet
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.games.GameNameSources
import io.github.beesan.lfg.games.Hosts
import io.github.beesan.lfg.games.Peanuts
import io.github.beesan.lfg.names.VnResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/* Secondary settings & management actions on [MainViewModel]: wheel, backups, game names, storage, dialogue, boxes and VNDB. */

fun MainViewModel.chooseWheel(gameId: String) {
    _wheelGame.value = gameId
    _wheelMessage.value = null
}

private fun MainViewModel.wheelOwner() = _wheelGame.value.takeIf { app.settings.prefs.value.wheelPerGame }.orEmpty()

private fun MainViewModel.wheelNow() = app.wheels.of(wheelOwner(), perGame = true)

/** The wheel chosen is [set] from now on; a game that used the shared one has its own. */
fun MainViewModel.setWheel(set: WheelSet) = app.wheels.set(wheelOwner(), set)

/** A game's wheel goes back to the shared one, and the shared one to the wheel LFG starts with. */
fun MainViewModel.resetWheel() {
    app.wheels.set(wheelOwner(), null)
    _wheelMessage.value = null
}

fun MainViewModel.saveWheelTo(uri: Uri?) {
    uri ?: return
    val text = wheelNow().encode()
    viewModelScope.launch(Dispatchers.IO) {
        _wheelMessage.value = try {
            app.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { it.write(text) } ?: throw IOException()
            "Saved."
        } catch (_: Exception) {
            "Couldn't save the wheel there. Try another folder."
        }
    }
}

fun MainViewModel.loadWheelFrom(uri: Uri?) {
    uri ?: return
    val owner = wheelOwner()
    viewModelScope.launch(Dispatchers.IO) {
        val set = try {
            // A wheel's file is a few kilobytes: anything much bigger is not one.
            app.contentResolver.openInputStream(uri)?.use { it.readNBytes(WHEEL_FILE_BYTES).decodeToString() }?.let(WheelSet::decode)
        } catch (_: Exception) {
            null
        }
        if (set != null) app.wheels.set(owner, set)
        _wheelMessage.value = if (set != null) "Loaded." else "That isn't a valid wheel file."
    }
}

/** Her wheel and the settings both apps share, in one file for the desktop app. */
fun MainViewModel.saveTransferTo(uri: Uri?) {
    uri ?: return
    val text = Transfer(wheels = wheelNow(), settings = app.settings.prefs.value.transferSettings()).encode()
    viewModelScope.launch(Dispatchers.IO) {
        _transferMessage.value = try {
            app.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter()?.use { it.write(text) } ?: throw IOException()
            "Saved."
        } catch (_: Exception) {
            "Couldn't save the transfer file there. Try another folder."
        }
    }
}

/** A transfer file puts its wheels in place of the wheel being edited, and its shared settings in place of hers. */
fun MainViewModel.loadTransferFrom(uri: Uri?) {
    uri ?: return
    val owner = wheelOwner()
    viewModelScope.launch(Dispatchers.IO) {
        val read = try {
            app.contentResolver.openInputStream(uri)?.use { it.readNBytes(WHEEL_FILE_BYTES).decodeToString() }?.let(Transfer::read)
        } catch (_: Exception) {
            null
        }
        when (read) {
            is TransferRead.Ok -> {
                app.wheels.set(owner, read.transfer.wheels)
                updatePrefs { it.withTransferSettings(read.transfer.settings) }
                _transferMessage.value = "Loaded."
            }
            TransferRead.TooNew -> _transferMessage.value = "That file is from a newer version of LearnFromGames."
            else -> _transferMessage.value = "That isn't a transfer file."
        }
    }
}

fun MainViewModel.backUpTo(uri: Uri?) {
    uri ?: return
    _backupMessage.value = "Backing up…"
    viewModelScope.launch(Dispatchers.IO) {
        _backupMessage.value = try {
            app.contentResolver.openOutputStream(uri)?.use { Backup.write(app, app.database, it, app.settings.prefs.value.backupPictures) }
                ?: throw IOException()
            "Backed up."
        } catch (_: Exception) {
            "Couldn't save the backup there. Try another folder."
        }
    }
}

fun MainViewModel.exportLinesTo(uri: Uri?) {
    uri ?: return
    viewModelScope.launch(Dispatchers.IO) {
        _backupMessage.value = try {
            val all = app.database.lines().all()
            app.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { Backup.linesCsv(all, it) } ?: throw IOException()
            if (all.size == 1) "Exported 1 line." else "Exported %,d lines.".format(all.size)
        } catch (_: Exception) {
            "Couldn't save the lines there. Try another folder."
        }
    }
}

fun MainViewModel.checkGameNames() = viewModelScope.launch {
    _gameNameStatus.value = GameNameSources.ALL.associateWith { app.gameFinder.describe(it) }
}

fun MainViewModel.testSteam() = viewModelScope.launch {
    _steamTest.value = "Testing Steam…"
    _steamTest.value = app.gameFinder.testSteam()
}

/**
 * Where the file picker opens for a source's folder, or null for where it likes. Android 13's picker shows
 * nothing inside Android/data, so Peanuts Native's folder cannot be walked to, but opened there it can be chosen.
 */
fun MainViewModel.gameFolderStart(source: String): Uri? {
    if (source != Peanuts.SOURCE) return null
    val installed = try {
        app.packageManager.getInstalledApplications(0).map { it.packageName }.filter(Hosts::isPeanuts)
    } catch (_: Exception) {
        emptyList()
    }
    // The app itself before its test apps.
    val name = installed.minByOrNull { it.length } ?: return null
    return DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", Peanuts.folderId(name))
}

/** A source's folder, kept with Android's leave to read it after a restart. */
fun MainViewModel.chooseGameFolder(source: String, uri: Uri?) {
    uri ?: return
    try {
        app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    } catch (_: SecurityException) {
        // Some folders can be read now but not kept; it is still worth trying this session.
    }
    updatePrefs { GameNameSources.withFolder(it, source, uri.toString()) }
    checkGameNames()
}

fun MainViewModel.forgetGameFolder(source: String) {
    val old = GameNameSources.folder(app.settings.prefs.value, source)
    if (old.isNotEmpty()) {
        try {
            app.contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        }
    }
    updatePrefs { GameNameSources.withFolder(it, source, "") }
    checkGameNames()
}

/** "Change folder…": the folder is kept, with Android's leave to write to it after a restart. */
fun MainViewModel.chooseBackupFolder(uri: Uri?) {
    uri ?: return
    app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    updatePrefs { it.copy(backupFolder = uri.toString()) }
}

fun MainViewModel.askRestore(uri: Uri?) {
    _pendingRestore.value = uri
}

fun MainViewModel.cancelRestore() {
    _pendingRestore.value = null
}

/** Backs up what is here first (into the backup folder, or the app's own files), then restores and starts again. */
fun MainViewModel.restore() {
    val uri = _pendingRestore.value ?: return
    _pendingRestore.value = null
    _backupMessage.value = "Restoring…"
    viewModelScope.launch(Dispatchers.IO) {
        try {
            val prefs = app.settings.prefs.value
            // A folder that can't be written to (its leave gone, the card out) keeps the copy in the app's own files instead.
            val inFolder = prefs.backupFolder.isNotEmpty() && try {
                Backup.toFolder(app, app.database, prefs.copy(backupKeep = 0, gsmFile = false))
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("LfgBackup", "what is here could not go to the backup folder", e)
                false
            }
            if (!inFolder) {
                val dir = File(app.filesDir, "backups").apply { mkdirs() }
                File(dir, Backup.fileName()).outputStream().use { Backup.write(app, app.database, it, prefs.backupPictures) }
            }
            (app.contentResolver.openInputStream(uri) ?: throw IOException()).use { Backup.restore(app, app.database, it) }
        } catch (e: Backup.PartlyRestored) {
            // The database is closed: only a fresh start can go on, with what was put back.
            android.util.Log.w("LfgBackup", "restore stopped partway", e)
        } catch (e: Exception) {
            _backupMessage.value = e.message?.takeIf { it.startsWith("This file") } ?: "Restore failed; nothing was changed. Try again."
            return@launch
        }
        withContext(Dispatchers.Main) { app.restart() }
    }
}

fun MainViewModel.measureStorage() = viewModelScope.launch(Dispatchers.IO) {
    _storage.value = _storage.value.copy(usage = app.pictures.usage(app.getDatabasePath("lfg.db")))
}

fun MainViewModel.cleanUpStorage() = viewModelScope.launch(Dispatchers.IO) {
    val before = _storage.value.usage?.screens
    val gone = app.pictures.sweep(app.settings.prefs.value.keepScreensDays)
    val usage = app.pictures.usage(app.getDatabasePath("lfg.db"))
    val freed = before?.let { (it - usage.screens).coerceAtLeast(0) }
    val size = freed?.let { if (it < 1_048_576) ", ${(it + 1023) / 1024} KB" else ", ${(it + 524_288) / 1_048_576} MB" } ?: ""
    _storage.value = MainViewModel.StorageState(usage, if (gone == 0) "Nothing to clear." else "Cleared $gone screenshot${if (gone == 1) "" else "s"}$size.")
}

fun MainViewModel.measureDialogue() = viewModelScope.launch(Dispatchers.IO) {
    _dialogue.update { it.copy(kept = DialogueSamples.kept(app.filesDir), zip = null) }
}

/** Zips every kept screen; the page hands [MainViewModel.DialogueState.zip] to the mail app once it is made. */
fun MainViewModel.zipDialogue() = viewModelScope.launch(Dispatchers.IO) {
    _dialogue.update { it.copy(busy = true, message = null, zip = null) }
    val zip = runCatching { DialogueSamples.zip(app.filesDir, File(app.cacheDir, DialogueSamples.DIR)) }
    _dialogue.update {
        it.copy(
            busy = false, zip = zip.getOrNull(),
            message = when {
                zip.isFailure -> zip.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }?.let { "Couldn't create the zip: $it" } ?: "Couldn't create the zip."
                zip.getOrNull() == null -> "No dialogue screenshots saved yet."
                else -> null
            },
        )
    }
}

fun MainViewModel.dialogueSent() = _dialogue.update { it.copy(zip = null) }

fun MainViewModel.clearDialogue() = viewModelScope.launch(Dispatchers.IO) {
    val gone = DialogueSamples.clear(app.filesDir)
    File(app.cacheDir, DialogueSamples.DIR).listFiles()?.forEach { it.delete() }
    _dialogue.value = MainViewModel.DialogueState(
        DialogueSamples.kept(app.filesDir),
        message = if (gone == 0) "Nothing to delete." else "Deleted $gone screenshot${if (gone == 1) "" else "s"}.",
    )
}

fun MainViewModel.gatherDiagnostics() = viewModelScope.launch(Dispatchers.IO) {
    _diagnostics.value = null
    _diagnostics.value = Diagnostics.report(app)
}

/** The game's box [slot] is taken away (0 for Choice box, 1 for Box 1, 2+ for extra boxes). */
fun MainViewModel.removeBox(game: Game, slot: Int) {
    when (slot) {
        io.github.beesan.lfg.overlay.PickFor.CHOICE -> app.choiceBoxes[game.id] = null
        1 -> app.dialogueBoxes[game.id] = null
        else -> app.extraBoxes.set(game.id, slot, null)
    }
}

/** The game's box [slot] is drawn in Settings, or added past the last: the reading notices at its next look. */
fun MainViewModel.saveBox(game: Game, slot: Int, box: DialogueBox) {
    // A box drawn again is read as it was: all the time, or when picked.
    when (slot) {
        io.github.beesan.lfg.overlay.PickFor.CHOICE -> app.choiceBoxes[game.id] = box
        1 -> app.dialogueBoxes[game.id] = box
        else -> {
            val always = app.extraBoxes[game.id].getOrNull(slot - 2)?.always == true
            app.extraBoxes.set(game.id, slot, box.copy(always = always))
        }
    }
}

/** The game's box [slot] (2 onwards) is read all the time beside box 1, or only when picked on the wheel. */
fun MainViewModel.setBoxAlways(game: Game, slot: Int, always: Boolean) = app.extraBoxes.setAlways(game.id, slot, always)

/** The newest picture kept of a game's screen, if its file is still there. */
suspend fun MainViewModel.lastPicture(gameId: String): String? = withContext(Dispatchers.IO) {
    app.database.lines().lastPicture(gameId)?.takeIf { File(it).isFile }
}

fun MainViewModel.startBoxDraw(game: Game, slot: Int) {
    // Nothing of the last box drawn shows while this game's picture is found.
    _boxDraw.value = null
    viewModelScope.launch { _boxDraw.value = MainViewModel.BoxDraw(game, slot, lastPicture(game.id)) }
}

fun MainViewModel.vnTitle(vnId: String): String? = app.characterNames.title(vnId)

fun MainViewModel.startVnSearch(game: Game) {
    _vnSearch.value = MainViewModel.VnSearch(gameId = game.id)
    searchVn(game.title)
}

fun MainViewModel.searchVn(query: String) {
    val gameId = _vnSearch.value.gameId
    if (query.isBlank()) return
    _vnSearch.update { it.copy(searching = true, error = null) }
    vnSearching?.cancel()
    vnSearching = viewModelScope.launch {
        val game = gameId?.let { withContext(Dispatchers.IO) { app.database.games().byId(it) } }
        val result = runCatching { app.characterNames.search(query, game) }
        if (result.exceptionOrNull() is CancellationException || _vnSearch.value.gameId != gameId) return@launch
        _vnSearch.update {
            it.copy(
                searching = false, searched = true, results = result.getOrDefault(emptyList()),
                error = result.exceptionOrNull()?.let { e -> e.message ?: "Couldn't search VNDB." },
            )
        }
    }
}

/** Links the searched game to the visual novel picked, by hand: it is never changed by itself after. */
fun MainViewModel.pickVn(result: VnResult) = viewModelScope.launch {
    val game = _vnSearch.value.gameId?.let { withContext(Dispatchers.IO) { app.database.games().byId(it) } } ?: return@launch
    app.characterNames.link(game, result.id, Game.HOW_HAND, result.alttitle ?: result.title)
}

fun MainViewModel.acceptVn(game: Game) = viewModelScope.launch { app.characterNames.accept(game) }
fun MainViewModel.declineVn(game: Game) = viewModelScope.launch { app.characterNames.decline(game) }
fun MainViewModel.buildNames(vnId: String) = app.characterNames.build(vnId)
fun MainViewModel.stopNames(vnId: String) = app.characterNames.stop(vnId)
fun MainViewModel.removeNames(vnId: String) = viewModelScope.launch { app.characterNames.remove(vnId) }

fun MainViewModel.updateGame(game: Game) = viewModelScope.launch {
    withContext(Dispatchers.IO) {
        val old = app.database.games().byId(game.id)
        app.database.games().update(game)
        if (old != null && old.title != game.title) {
            app.database.games().renameLines(game.id, game.title)
        }
    }
    LfgAccessibilityService.gamesChanged = true
}

/** The most of a file that is read as a wheel. */
private const val WHEEL_FILE_BYTES = 262_144
