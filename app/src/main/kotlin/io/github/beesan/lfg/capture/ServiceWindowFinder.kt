// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Rect
import android.hardware.HardwareBuffer
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.CaptureProof
import io.github.beesan.lfg.core.Perf
import io.github.beesan.lfg.core.ScreenshotLimit
import io.github.beesan.lfg.core.Screens
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.games.Covers
import io.github.beesan.lfg.games.Hosts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * A picture of a window ([windowId], from Android 14) or of a whole screen ([displayId]) as [take] makes it, or null and
 * the reason Android gave for none. Every picture the service takes is asked for here, so that [ScreenshotLimit] knows
 * of it. Called on the main thread; [take] runs on the shots thread, and [drop] is given what came too late to be used.
 */
private suspend fun <T : Any> LfgAccessibilityService.screenshot(
    windowId: Int?, displayId: Int?, drop: (T) -> Unit, take: (AccessibilityService.ScreenshotResult) -> T?,
): Pair<T?, Int?> {
    val taken = suspendCancellableCoroutine<Pair<T?, Int?>> { continuation ->
        val callback = object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                val picture = take(result)
                if (continuation.isActive) continuation.resume(picture to null) else picture?.let(drop)
            }

            override fun onFailure(errorCode: Int) {
                if (continuation.isActive) continuation.resume(null to errorCode)
            }
        }
        try {
            if (windowId == null) {
                takeScreenshot(displayId!!, shots, callback)
                screenshotLimit.asked(SystemClock.uptimeMillis())
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                takeScreenshotOfWindow(windowId, shots, callback)
                screenshotLimit.asked(SystemClock.uptimeMillis())
            } else {
                continuation.resume(null to null)
            }
        } catch (e: Exception) {
            Log.w(LfgAccessibilityService.TAG, "taking a screenshot threw", e)
            if (continuation.isActive) continuation.resume(null to null)
        }
    }
    if (taken.second == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
        screenshotLimit.refused(SystemClock.uptimeMillis())
        Perf.add("shot.refused", 0)
    }
    return taken
}

/** The game's own window ([windowId], from Android 14) or a whole screen ([displayId]), not yet copied. */
internal suspend fun LfgAccessibilityService.uncopiedShot(windowId: Int?, displayId: Int?): LfgAccessibilityService.Uncopied? =
    screenshot(windowId, displayId, drop = { it.close() }) { result ->
        LfgAccessibilityService.Uncopied(result.hardwareBuffer, result.colorSpace, Perf.measure("shot.hash") { thumbnails.hash(result.hardwareBuffer, result.colorSpace) })
    }.first

/**
 * What the next picture of [displayId] is to be: screen capture's ([ScreenPictures]) once one has been seen to be
 * the same as a screenshot, both while that is still to be found out, and else a screenshot.
 */
internal fun LfgAccessibilityService.pictureFrom(displayId: Int): LfgAccessibilityService.From {
    ScreenPictures.wanted = app.settings.prefs.value.readsCapture && displayId == Display.DEFAULT_DISPLAY
    if (captureBegun != ScreenPictures.begun) {
        captureBegun = ScreenPictures.begun
        captureProof.reset()
    }
    return when {
        !ScreenPictures.wanted || ScreenPictures.relay == null || captureProof.state == CaptureProof.State.GIVEN_UP -> LfgAccessibilityService.From.SCREENSHOT
        captureProof.state == CaptureProof.State.SAME -> LfgAccessibilityService.From.CAPTURE
        else -> LfgAccessibilityService.From.BOTH
    }
}

/** Screen capture's picture of the default screen, as [uncopiedShot] gives a screenshot of it; null when none came. */
internal suspend fun LfgAccessibilityService.capturedShot(): LfgAccessibilityService.Uncopied? {
    val relay = ScreenPictures.relay ?: return null
    val picture = withContext(NonCancellable + shotsDispatcher) {
        val frame = Perf.measure("shot.capture") { relay.picture() } ?: return@withContext null
        val buffer = frame.image.hardwareBuffer ?: return@withContext null.also { frame.done() }
        val hash = Perf.measure("shot.hash") { thumbnails.hash(buffer, captureColours) }
        LfgAccessibilityService.Uncopied(buffer, captureColours, hash, black = hash != 0L && thumbnails.black) { frame.done() }
    }
    captureProof.asked(came = picture != null)
    logProof()
    return picture
}

/**
 * Holds [screenshot] against screen capture's pictures from [before] and just after it ([CaptureProof]): the first
 * is taken before the screenshot by the caller, and both are closed here.
 */
internal suspend fun LfgAccessibilityService.compareCapture(before: LfgAccessibilityService.Uncopied, screenshot: LfgAccessibilityService.Uncopied) {
    val after = capturedShot()
    try {
        if (after == null) return
        val found = withContext(Dispatchers.Default) {
            val (a, s, b) = listOf(before, screenshot, after).map { p -> IntArray(p.width * p.height).takeIf(p::pixelsInto) ?: return@withContext null }
            CaptureProof.compare(a, s, b)
        } ?: return
        captureColours = screenshot.colorSpace
        captureProof.compared(found, SystemClock.uptimeMillis())
        logProof()
    } finally {
        before.close()
        after?.close()
    }
}

/**
 * [screenshot] was taken at [takenAt] of a screen that screen capture says has not changed: its newest frame must show
 * the same. If not, something keeps the screen from it, and what it shows is no longer the game.
 */
internal suspend fun LfgAccessibilityService.checkCapture(screenshot: LfgAccessibilityService.Uncopied, takenAt: Long) {
    val frame = capturedShot() ?: return
    if (frame.hash == screenshot.hash) return frame.close()
    // A change is told a moment after it is on the screen.
    delay(TOLD_MS)
    if (ScreenChanges.changedAt >= takenAt - TOLD_MS) return frame.close()
    compareCapture(frame, screenshot)
}

private const val TOLD_MS = 100L

/** Says once what was found out about screen capture's pictures. */
internal fun LfgAccessibilityService.logProof() {
    val said = "${captureProof.state}: ${captureProof.said}"
    if (said == ScreenPictures.said) return
    ScreenPictures.said = said
    Log.i("LfgPictures", said)
}

/**
 * The game in front: the topmost app window, on any screen, that is not
 * this app, a launcher, or an app the user switched reading off for. On a
 * two-screen handheld that is not always the default display, nor always
 * the window with focus.
 */
internal suspend fun LfgAccessibilityService.findFront(): LfgAccessibilityService.Front? {
    if (LfgAccessibilityService.gamesChanged) {
        LfgAccessibilityService.gamesChanged = false
        games.clear()
        namedGames.clear()
        unread.clear()
    }
    class Candidate(
        val window: AccessibilityWindowInfo, val displayId: Int, val name: String, val fullscreen: Boolean, val covered: List<Box>,
    )
    val candidates = ArrayList<Candidate>()
    try {
        val all = windowsOnAllDisplays
        val alive = HashSet<Int>()
        val own = HashSet<Int>()
        val covers = HashSet<Int>()
        for (i in 0 until all.size()) {
            val windows = all.valueAt(i)
            if (coveredByAnother(windows)) covers += all.keyAt(i)
            // Windows come front to back: the first app window is the one on top of its screen.
            val top = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION } ?: continue
            alive += top.id
            val name = packageOfWindow[top.id]
                ?: (top.root?.packageName?.toString() ?: hostTitled(top.title?.toString()))?.also { packageOfWindow[top.id] = it }
            if (name == null) {
                // Said once for each window: why a game on screen is not being read.
                if (unowned.add(top.id)) Log.i(LfgAccessibilityService.TAG, "window '${top.title}' on screen ${all.keyAt(i)} shows no contents and no known app has that name: ${hostTitles?.keys}")
                continue
            }
            if (name == packageName) own += all.keyAt(i)
            // A status or navigation bar on the screen means an ordinary app; a game hides them.
            // A phone held sideways hides them for every app, though: an app
            // whose window holds text items of its own is ordinary, while a
            // game draws its text into one picture.
            val bars = windows.any { w ->
                w.type == AccessibilityWindowInfo.TYPE_SYSTEM && Rect().also(w::getBoundsInScreen).let { !it.isEmpty && it.width() > it.height() * 4 }
            } || showsTextItems(top)
            // Everything in front of the game that is not ours: its text must not be read as the game's.
            val covered = windows.takeWhile { it.id != top.id }
                .filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
                .map { w -> Rect().also(w::getBoundsInScreen) }
                .filter { !it.isEmpty }
                .map { Box(it.left, it.top, it.right, it.bottom) }
            candidates += Candidate(top, all.keyAt(i), name, !bars, covered)
        }
        // A page of LFG's that is under another app's is not in use: the lines are drawn there, above both.
        ownAppOn = own - covers
        LfgAccessibilityService.coveredScreens = covers
        if (packageOfWindow.size > 32) packageOfWindow.keys.retainAll(alive)
        if (textItems.size > 32) textItems.keys.retainAll(alive)
    } catch (e: Exception) {
        Log.w(LfgAccessibilityService.TAG, "could not list windows", e)
        ordinaryFront = null
        neverFront = null
        return null
    }
    var ordinary: LfgAccessibilityService.Ordinary? = null
    var never: String? = null
    fun noteNever(c: Candidate) {
        if (never == null && ordinary == null) never = c.name
    }
    fun noteOrdinary(c: Candidate) {
        if (ordinary == null && c.name !in neverAsked) ordinary = LfgAccessibilityService.Ordinary(c.name, c.displayId, c.window.id, Rect().also(c.window::getBoundsInScreen))
    }
    for (c in candidates) {
        // The tutorial's screen is read as a game is, so what is practised there is what a game does.
        // Not before it has said where its line is: read whole, its own instructions would be the game's text.
        if (c.name == packageName && c.displayId == LfgAccessibilityService.practiceDisplay && LfgAccessibilityService.practiceBox != null) {
            val game = games[LfgAccessibilityService.PRACTICE] ?: withContext(Dispatchers.IO) {
                app.lines.gameFor(packageName, LfgAccessibilityService.PRACTICE_GAME)
            }.also { games[LfgAccessibilityService.PRACTICE] = it }
            ordinaryFront = ordinary
            neverFront = null
            return LfgAccessibilityService.Front(game, c.displayId, c.window.id, Rect().also(c.window::getBoundsInScreen), c.covered)
        }
        if (c.name in ignored) {
            // Settings and AnkiDroid are never games, but their text can still be asked for.
            noteOrdinary(c)
            continue
        }
        val known = games[c.name] ?: if (c.name in unread) null else withContext(Dispatchers.IO) { app.lines.gameOrNull(c.name) }
        val read = when (known?.reading ?: Game.READ_AUTO) {
            Game.READ_ON -> true
            Game.READ_OFF, Game.READ_ON_DEMAND -> false
            else -> {
                // A swipe from the edge slides the system bars over a game for a few seconds; it is still the game.
                val now = SystemClock.uptimeMillis()
                // A question or a note being written in our own card brings the keyboard, and the bars with it,
                // for as long as it is written: the game under it is still the game.
                if (c.fullscreen || (overlays.typing && front?.game?.packageName == c.name)) lastFullscreen[c.name] = now
                c.fullscreen || now - (lastFullscreen[c.name] ?: -LfgAccessibilityService.BARS_GRACE_MS) < LfgAccessibilityService.BARS_GRACE_MS || declaredGame(c.name)
            }
        }
        if (!read) {
            // Remembered so an app that is never read costs no database lookup each time round.
            if (known == null) unread += c.name else games[c.name] = known
            if (known?.reading != Game.READ_OFF) noteOrdinary(c) else noteNever(c)
            continue
        }
        unread -= c.name
        val game = games[c.name] ?: withContext(Dispatchers.IO) {
            val label = titleOf(c.name)
            val row = app.lines.gameFor(c.name, label)
            // A row made before the app's label could be read still carries its package as its name.
            if (row.title == row.packageName && label != c.name) {
                row.copy(title = label).also {
                    app.database.games().update(it)
                    app.database.games().renameLines(it.id, label)
                }
            } else {
                row
            }
        }.also { games[c.name] = it }
        val resolved = namedInside(game)
        if (resolved.reading == Game.READ_OFF || resolved.reading == Game.READ_ON_DEMAND) {
            if (resolved.reading == Game.READ_ON_DEMAND) noteOrdinary(c) else noteNever(c)
            continue
        }
        val bounds = Rect().also(c.window::getBoundsInScreen)
        ordinaryFront = ordinary
        neverFront = null
        return LfgAccessibilityService.Front(resolved, c.displayId, c.window.id, bounds, c.covered)
    }
    ordinaryFront = ordinary
    neverFront = never.takeIf { ordinary == null }
    return null
}

/**
 * Whether the app windows of a screen, whose [windows] these are front to back, are all under a window
 * another app shows there without opening on it (Android's `Presentation`, which it lists as of no kind it knows).
 */
private fun coveredByAnother(windows: List<AccessibilityWindowInfo>): Boolean {
    fun box(w: AccessibilityWindowInfo) = Rect().also(w::getBoundsInScreen).let { Box(it.left, it.top, it.right, it.bottom) }
    val shown = windows.takeWhile { it.type != AccessibilityWindowInfo.TYPE_APPLICATION }.filter { it.type == UNKNOWN_WINDOW }
    return shown.isNotEmpty() && Screens.covered(shown.map(::box), windows.map(::box))
}

/** What Android gives as the type of a window that is none of [AccessibilityWindowInfo]'s types. */
private const val UNKNOWN_WINDOW = -1

/** In an emulator or a Steam player, the game a front-end, Eden or Steam says it has open; else the app's own row. */
internal suspend fun LfgAccessibilityService.namedInside(host: Game): Game {
    val named = app.gameFinder.nameFor(host.packageName)
    // Said when it changes: which app is in front and what it is taken to be running.
    val said = host.packageName + " / " + host.title + " / " + named?.title + " / " + named?.source
    if (said != lastNamed) {
        lastNamed = said
        Log.i(LfgAccessibilityService.TAG, "in front: $said")
    }
    if (named == null) {
        return host.also {
            if (it.welcomed && it.reading != Game.READ_OFF) app.characterNames.onGameSeen(it.id, "")
        }
    }
    val key = host.packageName + "\n" + named.key
    return (namedGames[key] ?: withContext(Dispatchers.IO) {
        app.lines.namedGame(host, named.key, named.title, named.source)
    }.also { namedGames[key] = it }).also { game ->
        coverFor(game, named.steamAppId)
        if (game.welcomed && game.reading != Game.READ_OFF) app.characterNames.onGameSeen(game.id, named.steamAppId)
    }
}

internal fun LfgAccessibilityService.coverFor(game: Game, appId: String) {
    if (appId.isEmpty() || !coversAsked.add(appId)) return
    val fetch = Covers.noteSteam(this, game.id, appId)
    if (fetch) scope.launch(Dispatchers.IO) { Covers.fetchSteam(this@coverFor, appId) }
}

/** Looked at again every few seconds, as an app's screens change. */
internal fun LfgAccessibilityService.showsTextItems(window: AccessibilityWindowInfo): Boolean {
    val now = SystemClock.uptimeMillis()
    textItems[window.id]?.let { (at, shows) -> if (now - at < LfgAccessibilityService.TEXT_ITEMS_MS) return shows }
    var found = 0
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    window.root?.let(queue::add)
    var seen = 0
    while (queue.isNotEmpty() && found < LfgAccessibilityService.TEXT_ITEMS && seen < 400) {
        val node = queue.removeFirst()
        seen++
        if (node.isVisibleToUser && !node.text.isNullOrBlank()) found++
        for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
    }
    return (found >= LfgAccessibilityService.TEXT_ITEMS).also { textItems[window.id] = now to it }
}

/** Whether an app says it is a game, or is an emulator known by its package name. */
internal fun LfgAccessibilityService.declaredGame(packageName: String): Boolean = declared.getOrPut(packageName) {
    if (Hosts.isEmulator(packageName)) return@getOrPut true
    try {
        val info = packageManager.getApplicationInfo(packageName, 0)
        @Suppress("DEPRECATION")
        info.category == ApplicationInfo.CATEGORY_GAME || info.flags and ApplicationInfo.FLAG_IS_GAME != 0
    } catch (_: Exception) {
        false
    }
}

internal fun LfgAccessibilityService.ignoredPackages(): Set<String> {
    val launchers = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        .mapNotNull { it.activityInfo?.packageName }
        // DroidDeck offers itself as a home screen too; it is still where the game is.
        .filterNot { Hosts.isEmulator(it) }
    return (launchers + listOf(packageName, "com.android.systemui", "com.android.settings", "com.ichi2.anki", "android")).toSet()
}

/**
 * The emulator or Steam player whose name a window carries, for a window
 * with nothing in it to ask: DroidDeck's game screen shows accessibility
 * no contents, only its title.
 */
internal fun LfgAccessibilityService.hostTitled(title: String?): String? {
    if (title.isNullOrBlank()) return null
    val now = SystemClock.uptimeMillis()
    val known = hostTitles?.takeIf { now - hostTitlesAt < LfgAccessibilityService.HOST_TITLES_MS } ?: try {
        packageManager.getInstalledApplications(0)
            .filter { Hosts.isEmulator(it.packageName) }
            .associate { packageManager.getApplicationLabel(it).toString() to it.packageName }
    } catch (_: Exception) {
        emptyMap()
    }.also {
        hostTitles = it
        hostTitlesAt = now
    }
    return known[title]
}

internal fun LfgAccessibilityService.titleOf(packageName: String): String = try {
    packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
} catch (_: Exception) {
    packageName
}

internal fun LfgAccessibilityService.copy(result: AccessibilityService.ScreenshotResult): Bitmap? = try {
    copyOut(result.hardwareBuffer, result.colorSpace)
} finally {
    result.hardwareBuffer.close()
}

/** A software copy of a picture in graphics memory, leaving its [buffer] open. */
internal fun copyOut(buffer: HardwareBuffer, colorSpace: ColorSpace?): Bitmap? = try {
    Perf.measure("shot.copy") {
        Bitmap.wrapHardwareBuffer(buffer, colorSpace)?.let { hardware ->
            hardware.copy(Bitmap.Config.ARGB_8888, false).also { hardware.recycle() }
        }
    }
} catch (e: Exception) {
    Log.w(LfgAccessibilityService.TAG, "could not copy the screenshot", e)
    null
}

/** A software copy of a screen, or null when Android refuses (it allows about three a second). */
internal suspend fun LfgAccessibilityService.displayScreenshot(displayId: Int): Bitmap? =
    screenshot(null, displayId, drop = { it.recycle() }) { copy(it) }.first

/** Android 14's picture of one window, or the reason it gave for none. */
internal suspend fun LfgAccessibilityService.windowShot(windowId: Int): Pair<Bitmap?, Int?> =
    screenshot(windowId, null, drop = { it.recycle() }) { copy(it) }

/** Old screens go (data/PictureKeeper.kt); the lines they came from never do. */
internal suspend fun LfgAccessibilityService.clearOldPictures() {
    try {
        app.pictures.sweep(app.settings.prefs.value.keepScreensDays)
    } catch (e: Exception) {
        Log.w(LfgAccessibilityService.TAG, "clearing old pictures failed", e)
    }
}
