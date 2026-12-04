// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import android.app.ActivityOptions
import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import io.github.beesan.lfg.App
import io.github.beesan.lfg.Profile
import io.github.beesan.lfg.R
import io.github.beesan.lfg.anki.AnkiBridge
import io.github.beesan.lfg.capture.DialogueSamples
import io.github.beesan.lfg.capture.LfgAccessibilityService
import io.github.beesan.lfg.capture.ProfileTile
import io.github.beesan.lfg.core.ReadingStats
import io.github.beesan.lfg.data.Note
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/* Intent routing, system settings, sharing and tile helpers for [MainActivity]. */

/**
 * On a two-screen handheld the app's pages belong on the second screen:
 * the first is the game's. Started on the first (a launcher there, a
 * widget), the app starts itself again on the other and this one goes.
 * Moved while showing (the handheld's swap-screens), it is left where it is put.
 */
internal fun MainActivity.toSecondScreen(): Boolean {
    // Asked once for each start: if the other screen sends it back here, here it stays.
    if (intent?.getBooleanExtra(MainActivity.EXTRA_MOVED, false) == true) return false
    if (!(application as App).settings.prefs.value.appOnSecondScreen) return false
    val here = display?.displayId ?: return false
    if (here != Display.DEFAULT_DISPLAY) return false
    val other = getSystemService(DisplayManager::class.java).displays.firstOrNull {
        it.displayId != here && it.state != Display.STATE_OFF && it.flags and Display.FLAG_PRIVATE == 0
    } ?: return false
    val again = Intent(intent).setClass(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_MOVED, true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
    return try {
        // The one task is carried to the other screen, with this page in it.
        startActivity(again, ActivityOptions.makeBasic().setLaunchDisplayId(other.displayId).toBundle())
        false
    } catch (_: Exception) {
        // The other screen will not take it: the page stays where it is.
        false
    }
}

internal fun MainActivity.diaryToday(): LocalDate =
    ReadingStats.dayOf(System.currentTimeMillis() / 1000.0, ZoneId.systemDefault())

/** The entry's picture, with [words] written on it, handed to whatever app is picked to share it with. */
internal fun MainActivity.shareEntry(entry: Note, picture: String?, words: Postcard.Words) {
    lifecycleScope.launch {
        val file = withContext(Dispatchers.IO) {
            val dir = File(cacheDir, "share").apply { mkdirs() }
            // One at a time: the last one shared is all that is kept.
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, "lfg-diary-${entry.id}-${System.currentTimeMillis()}.jpg")
            val card = Postcard.render(Postcard.decode(picture), words)
            out.outputStream().use { card.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            out
        }
        val uri = FileProvider.getUriForFile(this@shareEntry, "$packageName.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri("", uri)
        open(Intent.createChooser(send, "Share note"))
    }
}

internal fun MainActivity.take(intent: Intent?) {
    if (intent?.action == MainActivity.ACTION_STATS) requested.value = Page.STATS
    // A page picked on the wheel over a game.
    if (intent?.action == MainActivity.ACTION_OPEN) {
        val game = intent.getStringExtra(MainActivity.EXTRA_GAME).orEmpty()
        when (intent.getStringExtra(MainActivity.EXTRA_PAGE)) {
            MainActivity.PAGE_STATS -> requested.value = Page.STATS
            MainActivity.PAGE_SETTINGS -> requested.value = Page.SETTINGS
            // A game's characters are on its row of Games and apps: the visual novel it is, and its names.
            MainActivity.PAGE_NAMES -> requested.value = Page.GAMES
            MainActivity.PAGE_SEARCH -> {
                model.search("")
                model.searchFresh.value++
                requested.value = Page.SEARCH
            }
            // Today's page of the game; with nothing kept of it today, the shelf.
            MainActivity.PAGE_DIARY -> model.diary.openWidgetDay(game, diaryToday().toEpochDay()) { found ->
                requested.value = if (found) Page.DIARY_DAY else Page.DIARY
            }
        }
    }
    askFromGame = false
    recapFromGame = false
    gameAskFromGame = false
    if (intent?.action == MainActivity.ACTION_ASK_LINE) {
        model.askFromGame(intent.getStringExtra(MainActivity.EXTRA_LINE)) { found ->
            askFromGame = found
            if (found) requested.value = Page.LINE
        }
    }
    if (intent?.action == MainActivity.ACTION_ASK_RECAP) {
        model.askRecapFromGame(intent.getStringExtra(MainActivity.EXTRA_GAME), intent.getStringExtra(MainActivity.EXTRA_RECAP_TEXT))
        recapFromGame = true
        requested.value = Page.RECAP
    }
    if (intent?.action == MainActivity.ACTION_ASK_GAME) {
        val game = intent.getStringExtra(MainActivity.EXTRA_GAME)?.takeIf { it.isNotBlank() }
        if (game != null) model.askGame(game) else model.openAsk()
        gameAskFromGame = true
        requested.value = Page.ASK
    }
    noteFromGame = intent?.action == MainActivity.ACTION_NOTE
    if (noteFromGame) {
        model.diary.writeOn(intent?.getStringExtra(MainActivity.EXTRA_LINE), intent?.getStringExtra(MainActivity.EXTRA_GAME))
        requested.value = Page.DIARY_WRITE
    }
    if (intent?.action == MainActivity.ACTION_DIARY_DAY) {
        // The widget's day; a day that is gone opens the shelf instead.
        model.diary.openWidgetDay(intent.getStringExtra(MainActivity.EXTRA_GAME).orEmpty(), intent.getLongExtra(MainActivity.EXTRA_DAY, 0)) { found ->
            requested.value = if (found) Page.DIARY_DAY else Page.DIARY
        }
    }
}

/** Android's own page, opened at this app's entry so the path is switch, then Allow. */
internal fun MainActivity.openAccessibilitySettings() {
    model.awaitService()
    val component = ComponentName(this, LfgAccessibilityService::class.java).flattenToString()
    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        .putExtra(":settings:fragment_args_key", component)
        .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", component) })
    open(intent)
}

internal fun MainActivity.openAppInfo() =
    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

internal fun MainActivity.openAnkiDroidListing() {
    if (!open(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${AnkiBridge.ANKIDROID_PACKAGE}")))) {
        open(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/ankidroid/Anki-Android/releases/latest")))
    }
}

internal fun MainActivity.copyReport(report: String) {
    val clipboard = getSystemService(ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("LFG diagnostics", report))
    // Android 13 and later show their own notice of what was copied.
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
}

internal fun MainActivity.shareReport(report: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "LFG diagnostics")
        .putExtra(Intent.EXTRA_TEXT, report)
    open(Intent.createChooser(send, "Send the report"))
}

/** Hands the zip of kept dialogue to a mail app, addressed and titled. */
internal fun MainActivity.sendDialogue(zip: File) {
    val uri = FileProvider.getUriForFile(this, "$packageName.files", zip)
    val send = Intent(Intent.ACTION_SEND).setType("application/zip")
        .putExtra(Intent.EXTRA_EMAIL, arrayOf(DialogueSamples.EMAIL))
        .putExtra(Intent.EXTRA_SUBJECT, "LFG dialogue screenshots")
        .putExtra(Intent.EXTRA_TEXT, "Screenshots of game dialogue saved by LFG, with the text read from each, to help train a better reader.")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri("", uri)
    open(Intent.createChooser(send, "Send dialogue screenshots"))
}

internal fun MainActivity.open(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
}

/**
 * Asks Android to put [profile]'s tile in the quick settings: it shows its own question, and [said] hears
 * what came of it. The tile is the one already kept for the profile ([ProfileTile]).
 */
internal fun MainActivity.addProfileTile(profile: Profile, said: (String?) -> Unit) {
    val bar = getSystemService(StatusBarManager::class.java)
    val tile = ComponentName(this, ProfileTile.of(profile.slot))
    val icon = Icon.createWithResource(this, R.drawable.ic_tile_profile)
    runCatching {
        bar.requestAddTileService(tile, profile.shown, icon, mainExecutor) { result ->
            said(
                when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "${profile.shown} added to Quick Settings."
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "${profile.shown} is already in Quick Settings."
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> null
                    else -> ADD_TILE_BY_HAND
                },
            )
        }
    }.onFailure { said(ADD_TILE_BY_HAND) }
}

/** Android would not add a profile's tile when asked: where it can be added by hand. */
private const val ADD_TILE_BY_HAND = "Couldn't add the tile automatically. Edit Quick Settings and drag \"LFG profile\" in."
