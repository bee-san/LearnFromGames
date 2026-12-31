// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import com.ichi2.anki.FlashCardsContract
import io.github.beesan.lfg.App
import io.github.beesan.lfg.anki.AnkiBridge
import io.github.beesan.lfg.anki.AnkiStatus
import io.github.beesan.lfg.anki.CardContent
import io.github.beesan.lfg.anki.NoteTypes
import io.github.beesan.lfg.core.BatteryCheck
import io.github.beesan.lfg.core.BatteryMoment
import io.github.beesan.lfg.core.ControllerTest
import io.github.beesan.lfg.core.DeviceCheck
import io.github.beesan.lfg.core.DeviceCheck.Answer
import io.github.beesan.lfg.core.DeviceCheck.Part
import io.github.beesan.lfg.core.DeviceReport
import io.github.beesan.lfg.core.Grants
import io.github.beesan.lfg.core.SoundCheck
import io.github.beesan.lfg.core.Spread
import io.github.beesan.lfg.core.otherScreen
import io.github.beesan.lfg.games.GameNameSources
import io.github.beesan.lfg.games.Hosts
import io.github.beesan.lfg.names.NamesBuilt
import io.github.beesan.lfg.ocr.Frame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the device check has going on that the service must know of. With no check running all of it is
 * off, and has no part in the reading.
 */
object DeviceRun {
    /** The controller check's page is up: presses are its, and none is the shortcut. */
    @Volatile
    var controller: ControllerTest? = null

    /** The windows check draws LFG's windows itself: the service leaves them, and the screen, alone. */
    @Volatile
    var drawing = false

    /** Nothing is read: a check's page is up, or the battery is being measured without reading. */
    @Volatile
    var notReading = false

    /** The game last in front, and where: the check's pages may cover it when it is asked about. */
    class Seen(val gameId: String, val title: String, val packageName: String, val namedBy: String, val displayId: Int, val panelOn: Int?)

    @Volatile
    var lastGame: Seen? = null
        internal set
}

/** The device check's results (core/DeviceCheck.kt): kept in a file until they are cleared, and how each part that LFG does itself is done. */
class DeviceChecks(private val app: App) {
    private val file = File(app.filesDir, "device-check.json")
    private val _results = MutableStateFlow(read())
    val results: StateFlow<Map<DeviceCheck, DeviceCheck.Result>> = _results

    /** The check LFG is busy with now, but for the battery's ([session]). */
    private val _busy = MutableStateFlow<DeviceCheck?>(null)
    val busy: StateFlow<DeviceCheck?> = _busy

    private fun read(): Map<DeviceCheck, DeviceCheck.Result> =
        runCatching { json.decodeFromString<Map<DeviceCheck, DeviceCheck.Result>>(file.readText()) }.getOrDefault(emptyMap())

    @Synchronized
    private fun change(check: DeviceCheck, to: (DeviceCheck.Result) -> DeviceCheck.Result) {
        _results.update { it + (check to to(it[check] ?: DeviceCheck.Result())) }
        runCatching { file.writeText(json.encodeToString(_results.value)) }.onFailure { Log.w(TAG, "the device check was not saved", it) }
    }

    fun answer(check: DeviceCheck, vararg answers: Pair<Part, Answer>) = change(check) { it.copy(answers = it.answers + answers, atMs = System.currentTimeMillis()) }

    /** The person's yes or no to what only they can tell. */
    fun told(check: DeviceCheck, part: Part, yes: Boolean, words: String) = answer(check, part to Answer(yes, listOf(words)))

    fun note(check: DeviceCheck, text: String) = change(check) { it.copy(note = text) }

    /** The check starts again: what it found goes, what was written about it stays. */
    fun afresh(check: DeviceCheck) = change(check) { DeviceCheck.Result(note = it.note) }

    @Synchronized
    fun clear() {
        _results.value = emptyMap()
        file.delete()
    }

    /** One check at a time, off the main thread; one that throws has failed, with why. */
    private fun run(check: DeviceCheck, part: Part, work: suspend () -> Unit) {
        if (!_busy.compareAndSet(null, check)) return
        app.scope.launch(Dispatchers.IO) {
            try {
                afresh(check)
                work()
            } catch (e: Exception) {
                Log.w(TAG, "$check failed", e)
                answer(check, part to Answer(false, listOf(e.message ?: e.javaClass.simpleName)))
            } finally {
                _busy.value = null
            }
        }
    }

    // ── the report ───────────────────────────────────────────────────────────

    fun report(): String {
        val prefs = app.settings.prefs.value
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        fun on(value: Boolean) = if (value) "on" else "off"
        return DeviceReport.text(
            listOf(
                "When" to SimpleDateFormat("yyyy-MM-dd HH:mm Z", Locale.ROOT).format(Date()),
                "LFG" to "${info.versionName} (${info.longVersionCode})" + if (app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) ", debug build" else "",
                "Device" to "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})",
                "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                "Build" to Build.FINGERPRINT,
                "AnkiDroid" to (runCatching { app.packageManager.getPackageInfo(AnkiBridge.ANKIDROID_PACKAGE, 0).versionName }.getOrNull() ?: "not installed"),
                "Reading" to "${on(LfgAccessibilityService.running.value)}, language ${prefs.language.ifEmpty { "not chosen" }}, reader ${Readers.reader?.name ?: "none"}",
                "Grants" to Grants.describe(app),
                "Settings" to "shortcut ${prefs.shortcut}, tap lookup ${prefs.tapLookup}, second screen ${on(prefs.secondScreenPanel)}, one screen for every game ${on(prefs.oneScreenEveryGame)}, entry ${prefs.entryPlace}, " +
                    "furigana ${on(prefs.furigana)}, known words ${on(prefs.knownWords)}, sentence audio ${on(prefs.sentenceAudio)}, animated pictures ${on(prefs.animatedPicture)}",
            ),
            _results.value,
        )
    }

    // ── screens ──────────────────────────────────────────────────────────────

    fun screens() = run(DeviceCheck.DISPLAYS, Part.SCREENS) {
        val manager = app.getSystemService(DisplayManager::class.java)
        val screens = manager.displays.filter { it.name != SoundCapture.FRAMES_DISPLAY }.map { d ->
            val size = Point().also { @Suppress("DEPRECATION") d.getRealSize(it) }
            val dpi = app.createDisplayContext(d).resources.displayMetrics.densityDpi
            "Screen ${d.displayId} (${d.name}): ${size.x} x ${size.y}, $dpi dpi, ${"%.0f".format(Locale.ROOT, d.refreshRate)} Hz, " +
                (if (d.state == Display.STATE_OFF) "off" else "on") + if (d.flags and Display.FLAG_PRIVATE != 0) ", private" else ""
        }
        val game = DeviceRun.lastGame
        // One screen asked for, for every game or for this one: the other screen is the game's alone.
        val oneScreen = app.settings.prefs.value.oneScreenEveryGame ||
            (game?.let { withContext(Dispatchers.IO) { app.database.games().byId(it.gameId)?.oneScreen == true } } ?: false)
        val other = game?.let { manager.otherScreen(it.displayId, oneScreen) }?.takeIf { it != Display.INVALID_DISPLAY }
        val wanted = other != null && app.settings.prefs.value.secondScreenPanel
        val lines = screens + when {
            game == null -> listOf("No game has been in front since LFG started: open one, then check again")
            else -> listOf(
                "The game was on screen ${game.displayId}",
                when {
                    game.panelOn != null -> "Its lines were on screen ${game.panelOn}"
                    oneScreen -> "Its lines are on one screen: Use one screen is on for this game"
                    wanted -> "Its lines were on no screen, with screen $other free"
                    other == null -> "Its lines have no screen of their own: there is only one"
                    else -> "Its lines have no screen of their own: Settings has that off"
                },
            )
        }
        answer(DeviceCheck.DISPLAYS, Part.SCREENS to Answer(if (game == null) null else !wanted || game.panelOn == other, lines))
    }

    // ── the reader ───────────────────────────────────────────────────────────

    /** Times the reader on a picture of its own and Android's screenshots, then [then] (the reading speed test, for Japanese). */
    fun reader(then: () -> Unit) = run(DeviceCheck.READING, Part.READER) {
        val prefs = app.settings.prefs.value
        val reader = Readers.reader
        if (reader == null) {
            answer(DeviceCheck.READING, Part.READER to Answer(null, listOf("The reader is not open: turn reading on, and wait for its download")))
            return@run
        }
        val text = prefs.learning.practice
        val frame = picture(text)
        val times = ArrayList<Double>()
        var read = ""
        repeat(READS) {
            val from = System.nanoTime()
            read = reader.read(frame).joinToString("") { it.text }
            times += (System.nanoTime() - from) / 1e6
        }
        val right = sameLetters(read, text)
        // From the word itself, as a tap or the cursor on it asks.
        val from = System.nanoTime()
        val found = app.dictionaries.lookup(text.substring(text.indexOf(prefs.learning.practiceWord).coerceAtLeast(0))).isNotEmpty()
        val lookup = (System.nanoTime() - from) / 1e6
        val spread = Spread.of(times)!!
        val lines = mutableListOf(
            "Times are in milliseconds: median / 95th percentile / worst",
            "${reader.name}, one line of ${prefs.learning.title} in a 1920 x 1080 picture: ${spread.text()} ($READS reads), " + if (right) "read right" else "read wrong",
            "Opened in ${ms(Readers.openMs)}, first read in ${ms(Readers.firstReadMs)}",
            if (found) "A lookup in it: ${ms(lookup)}" else "A lookup in it found no word (${ms(lookup)})",
        )
        lines += screenshots()
        lines += "meikiocr is no longer in LFG"
        answer(DeviceCheck.READING, Part.READER to Answer(right && found, lines))
        if (prefs.learning.japanese) withContext(Dispatchers.Main) { then() }
        else answer(DeviceCheck.READING, Part.SPEED to Answer(true, listOf("Not needed: the test is in Japanese, and ${prefs.learning.title} is being learnt")))
    }

    /** The reading speed test ended, wherever it was started from. */
    fun onSpeed(result: SpeedResult) = answer(
        DeviceCheck.READING,
        Part.SPEED to Answer(result.missed == 0, result.text.lines()),
    )

    /** What a picture of the screen costs, as the service takes it; it takes none of its own meanwhile, as Android allows three a second. */
    private suspend fun screenshots(): List<String> {
        val service = LfgAccessibilityService.instance ?: return listOf("Screenshots: not timed, as reading is off")
        val shot = ArrayList<Double>()
        val pixels = ArrayList<Double>()
        val copy = ArrayList<Double>()
        var refused = 0
        val held = DeviceRun.notReading
        DeviceRun.notReading = true
        try {
            repeat(SHOTS) {
                delay(withContext(Dispatchers.Main) { service.screenshotLimit.soonest } - SystemClock.uptimeMillis())
                val from = System.nanoTime()
                val picture = service.uncopiedShot(null, Display.DEFAULT_DISPLAY)
                val got = System.nanoTime()
                if (picture == null) refused++ else picture.use {
                    shot += (got - from) / 1e6
                    val into = IntArray(it.width * it.height)
                    val at = System.nanoTime()
                    it.pixelsInto(into)
                    val then = System.nanoTime()
                    it.bitmap()
                    pixels += (then - at) / 1e6
                    copy += (System.nanoTime() - then) / 1e6
                }
            }
        } finally {
            DeviceRun.notReading = held
        }
        fun said(name: String, of: List<Double>) = Spread.of(of)?.let { "$name: ${it.text(1)} (${it.count})" }
        return listOfNotNull(
            said("Android's screenshot", shot), said("Copying its pixels", pixels), said("Copying it as a picture", copy),
            if (refused > 0) "$refused of $SHOTS screenshots refused by Android" else null,
        )
    }

    /** [text] as a game shows it: white, in a dark box at the foot of a 1080p screen. */
    private fun picture(text: String): Frame {
        val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFF2A3550.toInt())
        canvas.drawRect(80f, 760f, 1840f, 1020f, Paint().apply { color = 0xFF0C141B.toInt() })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 54f
        }
        val wide = paint.measureText(text)
        if (wide > 1640f) paint.textSize *= 1640f / wide
        canvas.drawText(text, 140f, 900f, paint)
        val argb = IntArray(1920 * 1080)
        bitmap.getPixels(argb, 0, 1920, 0, 0, 1920, 1080)
        bitmap.recycle()
        return Frame(1920, 1080, argb)
    }

    // ── AnkiDroid ────────────────────────────────────────────────────────────

    /** Force-stopped and not opened since. Android says so of another app, though not whether it is merely closed. */
    fun ankiStopped(): Boolean = runCatching {
        app.packageManager.getApplicationInfo(AnkiBridge.ANKIDROID_PACKAGE, 0).flags and ApplicationInfo.FLAG_STOPPED != 0
    }.getOrDefault(false)

    /** Adds a card as lookup does, step by step, and takes it away again. */
    fun anki() = run(DeviceCheck.ANKI, Part.ANKI) {
        val status = app.anki.status()
        if (status != AnkiStatus.READY || !ankiStopped()) {
            val why = when {
                status == AnkiStatus.NOT_INSTALLED -> "AnkiDroid is not installed"
                status == AnkiStatus.NEEDS_PERMISSION -> "AnkiDroid is not connected: connect it in Settings › Anki"
                else -> "AnkiDroid was not force-stopped first"
            }
            answer(DeviceCheck.ANKI, Part.ANKI to Answer(null, listOf(why)))
            return@run
        }
        val lines = ArrayList<String>()
        suspend fun <T> step(name: String, work: () -> T): T {
            val from = SystemClock.elapsedRealtime()
            // Asked on a thread of its own: a call to an app that never answers does not come back.
            val asked = app.scope.async(Dispatchers.IO) { runCatching(work) }
            val answered = withTimeoutOrNull(ANKI_MOST_MS) { asked.await() }
            lines += "$name: " + if (answered == null) "no answer in ${ANKI_MOST_MS / 1000} s" else "${SystemClock.elapsedRealtime() - from} ms"
            return (answered ?: error("AnkiDroid did not answer")).getOrThrow()
        }
        val answer = try {
            val target = step("First answer, starting AnkiDroid") { app.anki.target?.takeIf(app.anki::targetStillValid) ?: app.anki.chooseTarget() }
            val content = CardContent(CARD, "", "LFG's device check made this card.", 0, 3, listOf("Delete this card"), "")
            step("Looking for the word") { app.anki.isDuplicate(target, CARD) }
            val note = step("Adding the card") { app.anki.addNote(target, NoteTypes.fill(target.family, target.fields, content), setOf(NoteTypes.OWN_TAG)) }
            step("Asking again, now it runs") { app.anki.targetStillValid(target) }
            if (note != null) {
                val gone = runCatching { app.contentResolver.delete(Uri.withAppendedPath(FlashCardsContract.Note.CONTENT_URI, "$note"), null, null) > 0 }.getOrDefault(false)
                lines += if (gone) "The card was taken away again" else "The card could not be taken away: delete “$CARD” in AnkiDroid"
            } else {
                lines += "AnkiDroid answered but refused the card"
            }
            Answer(note != null, lines)
        } catch (e: Exception) {
            Answer(false, lines + (e.message ?: e.javaClass.simpleName))
        }
        answer(DeviceCheck.ANKI, Part.ANKI to answer)
    }

    // ── sound ────────────────────────────────────────────────────────────────

    /** The voice last found, to be played back. */
    @Volatile
    private var voice: ShortArray? = null
    val hasVoice get() = voice != null
    private var player: AudioTrack? = null

    /** Looks through the sound kept, whole and then line by line as a card's is cut. */
    fun sound() = run(DeviceCheck.SOUND, Part.HEARD) {
        voice = null
        if (!SoundCapture.running.value) {
            answer(DeviceCheck.SOUND, Part.HEARD to Answer(null, listOf("Game sound is not being recorded")))
            return@run
        }
        val now = System.currentTimeMillis()
        val kept = SoundCapture.clip(now - SoundCapture.SECONDS * 1000L, now)
        if (kept == null) {
            answer(DeviceCheck.SOUND, Part.HEARD to Answer(false, listOf("The recorder has given nothing at all")))
            return@run
        }
        val level = SoundCheck.level(kept, SoundCapture.SAMPLE_RATE)
        answer(
            DeviceCheck.SOUND,
            Part.HEARD to Answer(
                !level.silent,
                listOf("${kept.size / SoundCapture.SAMPLE_RATE} s kept, sound in ${"%.0f".format(Locale.ROOT, level.heard * 100)}% of it, ${"%.0f".format(Locale.ROOT, level.loudness)} dB on average"),
            ),
        )
        if (level.silent) return@run
        val since = now - SoundCapture.SECONDS * 1000L
        val lines = DeviceRun.lastGame?.let { app.database.lines().lastLines(it.gameId, 40) }.orEmpty().filter { it.createdAt > since }.sortedBy { it.createdAt }
        if (lines.isEmpty()) {
            answer(DeviceCheck.SOUND, Part.VOICE to Answer(null, listOf("No line was read in that time: play a voiced line, then check again")))
            return@run
        }
        val from = System.nanoTime()
        val found = lines.mapIndexedNotNull { i, line -> app.media.voiceOf(line.createdAt, lines.getOrNull(i + 1)?.createdAt) }
        val took = (System.nanoTime() - from) / 1e6
        voice = found.lastOrNull()
        answer(
            DeviceCheck.SOUND,
            Part.VOICE to Answer(
                found.isNotEmpty(),
                listOfNotNull(
                    "A voice was found in ${found.size} of ${lines.size} lines",
                    found.takeIf { it.isNotEmpty() }?.joinToString(", ", "Seconds of voice: ") { "%.1f".format(Locale.ROOT, it.size.toDouble() / SoundCapture.SAMPLE_RATE) },
                    "Finding it took ${ms(took)} in all",
                ),
            ),
        )
    }

    fun playVoice() {
        val samples = voice ?: return
        player?.release()
        player = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(
                    AudioFormat.Builder().setSampleRate(SoundCapture.SAMPLE_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                )
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build().apply {
                    write(samples, 0, samples.size)
                    play()
                }
        }.getOrNull()
    }

    // ── game names ───────────────────────────────────────────────────────────

    fun gameNames() = run(DeviceCheck.GAME_NAMES, Part.SOURCES) {
        val prefs = app.settings.prefs.value
        val folders = GameNameSources.ALL.filter { GameNameSources.folder(prefs, it).isNotEmpty() }
        val steam = prefs.steamKey.isNotBlank() && prefs.steamAccount.isNotBlank()
        if (folders.isEmpty() && !steam) {
            answer(DeviceCheck.GAME_NAMES, Part.SOURCES to Answer(null, listOf("No source is on: choose one in Settings › Game names")))
            return@run
        }
        val answers = folders.map { it to app.gameFinder.look(it) } + if (steam) listOf("Steam" to app.gameFinder.askSteam()) else emptyList()
        answer(DeviceCheck.GAME_NAMES, Part.SOURCES to Answer(answers.all { it.second.read }, answers.map { (source, said) -> "$source: ${if (said.read) "read" else "not read"}. ${said.words}" }))
        val game = DeviceRun.lastGame
        answer(
            DeviceCheck.GAME_NAMES,
            Part.NAMED to when {
                game == null || !Hosts.isEmulator(game.packageName) -> Answer(
                    null,
                    listOf((if (game == null) "No game has been in front since LFG started" else "The app in front was ${game.packageName}, which runs one game") + ": open a game in an emulator, then check again"),
                )
                game.namedBy.isEmpty() -> Answer(false, listOf("In ${game.packageName}, no source named the game: LFG calls it “${game.title}”"))
                else -> Answer(true, listOf("In ${game.packageName}, ${game.namedBy} named the game “${game.title}”"))
            },
        )
    }

    // ── the dialogue box ─────────────────────────────────────────────────────

    fun box() = run(DeviceCheck.BOX, Part.BOX) {
        val game = DeviceRun.lastGame
        val box = game?.let { app.dialogueBoxes[it.gameId] }
        if (game == null || box == null) {
            val why = if (game == null) "No game has been in front since LFG started" else "${game.title} has no box" + if (app.dialogueBoxes.offered(game.gameId)) ", though one was offered" else ", and none was offered yet"
            answer(DeviceCheck.BOX, Part.BOX to Answer(null, listOf("$why: read a few lines in one, then check again")))
            return@run
        }
        val since = System.currentTimeMillis() - BOX_MS
        val read = app.database.lines().lastLines(game.gameId, 200).filter { it.createdAt > since }
        val b = box.box
        val inside = read.count { line -> io.github.beesan.lfg.core.Box.decode(line.box)?.intersects(box.on(box.screenWidth, box.screenHeight)) == true }
        answer(
            DeviceCheck.BOX,
            Part.BOX to Answer(
                if (inside >= BOX_LINES) true else null,
                listOfNotNull(
                    "${game.title}: a box of ${b.width} x ${b.height} at ${b.left}, ${b.top} on a ${box.screenWidth} x ${box.screenHeight} screen",
                    if (app.dialogueBoxes.offered(game.gameId)) "LFG had offered a box" else "LFG had not offered a box",
                    "$inside lines read in it in the last ${BOX_MS / 60_000} minutes",
                    if (inside < BOX_LINES) "At least $BOX_LINES are needed: read on, then check again" else null,
                ),
            ),
        )
    }

    // ── character names ──────────────────────────────────────────────────────

    /** The visual novel of the game last in front, by its VNDB ID and title; null when it is linked to none. */
    suspend fun visualNovel(): Pair<String, String>? = app.characterNames.vnFor(DeviceRun.lastGame?.gameId)?.let { it to (app.characterNames.title(it) ?: it) }

    /** Builds that visual novel's names, again if they are there: [onNames] hears how it went. */
    suspend fun buildNames() {
        val (id, _) = visualNovel() ?: return
        afresh(DeviceCheck.CHARACTERS)
        app.characterNames.build(id)
    }

    /** Any build of a cast's names ended, for this check or not. */
    fun onNames(built: NamesBuilt) = answer(
        DeviceCheck.CHARACTERS,
        Part.CAST to Answer(
            true,
            listOf(
                "${built.title}: ${built.characters} characters, ${built.portraits} portraits",
                "Fetching from VNDB: ${ms(built.fetchMs.toDouble())}, portraits: ${ms(built.portraitsMs.toDouble())}",
                "Building: ${ms(built.buildMs.toDouble())}, importing: ${ms(built.importMs.toDouble())}",
                "Size: %.1f MB on the device, from a %.1f MB file".format(Locale.ROOT, built.diskBytes / 1e6, built.zipBytes / 1e6),
            ),
        ),
    )

    // ── battery and heat ─────────────────────────────────────────────────────

    /** A session under way: with or without reading, and when it ends (elapsed time). */
    class Session(val reading: Boolean, val endsAt: Long)

    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session
    private var timing: Job? = null

    fun pluggedIn(): Boolean = (battery()?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

    private fun battery(): Intent? = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    @Synchronized
    fun startSession(reading: Boolean) {
        if (_session.value != null) return
        val length = SESSION_MS
        _session.value = Session(reading, SystemClock.elapsedRealtime() + length)
        timing = app.scope.launch {
            val part = if (reading) Part.READING_ON else Part.READING_OFF
            val moments = ArrayList<BatteryMoment>()
            try {
                DeviceRun.notReading = !reading
                // Time to go from this page to the game.
                delay(LEAD_MS)
                moments += moment()
                val until = SystemClock.elapsedRealtime() + length - LEAD_MS
                while (true) {
                    val left = until - SystemClock.elapsedRealtime()
                    if (left <= 0) break
                    delay(minOf(left, SAMPLE_MS))
                    moments += moment()
                }
            } finally {
                DeviceRun.notReading = false
                _session.value = null
                keep(part, BatteryCheck.session(moments, length - LEAD_MS))
            }
            withContext(Dispatchers.Main) { LfgAccessibilityService.instance?.overlays?.say("Battery check finished") }
        }
    }

    fun stopSession() {
        timing?.cancel()
    }

    private fun keep(part: Part, answer: Answer) {
        answer(DeviceCheck.BATTERY, part to answer)
        val has = _results.value[DeviceCheck.BATTERY]?.answers.orEmpty()
        val on = has[Part.READING_ON]
        val off = has[Part.READING_OFF] ?: return
        // Said under the second of the two, whichever was timed last.
        val lines = off.lines.filterNot { it.startsWith("Reading costs") } + BatteryCheck.difference(on, off)
        answer(DeviceCheck.BATTERY, Part.READING_OFF to off.copy(lines = lines))
    }

    private suspend fun moment(): BatteryMoment {
        val now = battery()
        val manager = app.getSystemService(BatteryManager::class.java)
        val power = app.getSystemService(PowerManager::class.java)
        val level = now?.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) ?: 0
        val of = (now?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val service = LfgAccessibilityService.instance
        return BatteryMoment(
            atMs = SystemClock.elapsedRealtime(),
            chargeUah = manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER).takeIf { it > 0 },
            percent = level * 100.0 / of,
            tempC = (now?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0,
            plugged = (now?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
            gameInFront = withContext(Dispatchers.Main) { service?.front != null },
            screenOn = power.isInteractive,
            thermal = power.currentThermalStatus,
            cpuMs = Process.getElapsedCpuTime(),
        )
    }

    private fun ms(value: Double?) = value?.let { if (it >= 10_000) "%.1f s".format(Locale.ROOT, it / 1000) else "%.0f ms".format(Locale.ROOT, it) } ?: "not known"

    companion object {
        private const val TAG = "LfgDeviceCheck"
        private val json = Json { ignoreUnknownKeys = true }
        private const val READS = 20
        private const val SHOTS = 10
        private const val ANKI_MOST_MS = 60_000L

        /** The word of the card the AnkiDroid check adds: nobody's own. */
        private const val CARD = "LFG device check"
        private const val BOX_MS = 15 * 60_000L
        private const val BOX_LINES = 5

        /** A session on the battery, the moment given to open the game included. */
        const val SESSION_MS = 15 * 60_000L + 30_000L
        private const val LEAD_MS = 30_000L
        private const val SAMPLE_MS = 15_000L
    }
}
