// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.capture

import android.content.Context
import android.os.Build
import io.github.beesan.lfg.App
import io.github.beesan.lfg.core.Perf
import io.github.beesan.lfg.core.Spread
import io.github.beesan.lfg.data.Game
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** How a line of the test comes on the screen, which is what decides how long LFG waits before reading it. */
enum class LineKind(val title: String) {
    ENDED("Whole line ending in 。"),
    OPEN("Whole line with no 。"),
    TYPED("Typed out, ending in 。"),
    RESTED("Whole, no 。, after a quiet spell"),
}

class TestLine(val kind: LineKind, val text: String)

/**
 * What the reading does with the lines of the test, moment by moment, by [clock] in nanoseconds. The
 * service and the pipeline tell it as they go; [times] makes sense of it afterwards.
 */
class SpeedRecorder(val packageName: String, private val clock: () -> Long = System::nanoTime) {
    /** One picture, and what became of it. 0 is not (yet). */
    private class Look(val gotNs: Long) {
        /** The text the probe saw on it. */
        var signature = ""
        var settledNs = 0L
        var readFromNs = 0L
        var readToNs = 0L
        var publishedNs = 0L

        /** The text published from it. */
        var text: String? = null
        var placedNs = 0L
        var marksNs = 0L
    }

    /** A line of the test on the screen: when it began to come, and when all of it was there. */
    private class Shown(val line: TestLine, val fromNs: Long, val wholeNs: Long = 0L)

    /** Milliseconds from each moment of a line to the next, in order; [total] is from the whole line on screen to its words being there to look up. */
    class LineTime(
        val kind: LineKind,
        /** To the first picture with the whole line on it. */
        val seen: Double,
        /** To the text being taken as holding still, or as ended. */
        val settled: Double,
        val readFrom: Double,
        val readTo: Double,
        /** To its lines being the ones on screen ([ReadingPipeline.latest]), saved and all. */
        val published: Double,
        /** To its words being there to look up, with the strips to tap where taps look words up. */
        val placed: Double,
        /** From then to furigana and known words' marks; null when there were none. */
        val marks: Double?,
    ) {
        val total get() = seen + settled + readFrom + readTo + published + placed
    }

    private val looks = ArrayList<Look>()
    private val lines = ArrayList<Shown>()
    private var quiet = 0
    private var refused = 0

    /** The screen has been still so long that it is looked at half as often. */
    @Volatile
    var resting = false

    /** Pictures taken, looks that needed none, and pictures Android did not give, so far. */
    class Counts(val pictures: Int, val quiet: Int, val refused: Int) {
        operator fun minus(other: Counts) = Counts(pictures - other.pictures, quiet - other.quiet, refused - other.refused)
    }

    @Synchronized
    fun counts() = Counts(looks.size, quiet, refused)

    // ── the page ─────────────────────────────────────────────────────────────

    /** [line] begins to come on the screen. */
    @Synchronized
    fun showing(line: TestLine) {
        lines += Shown(line, clock())
    }

    /** All of the line last shown was on the screen at [atNs]. */
    @Synchronized
    fun whole(atNs: Long) {
        val last = lines.last()
        lines[lines.lastIndex] = Shown(last.line, last.fromNs, atNs)
    }

    /** Whether the line last shown has been read whole and can be looked up. */
    @Synchronized
    fun done(): Boolean = lines.isNotEmpty() && readingOf(lines.lastIndex) != null

    // ── the service and the pipeline ─────────────────────────────────────────

    /** A picture has come. */
    @Synchronized
    fun look() {
        looks += Look(clock())
    }

    /** Screen capture said nothing had changed: no picture was taken. */
    @Synchronized
    fun quiet() {
        quiet++
    }

    /** Android gave no picture. */
    @Synchronized
    fun refused() {
        refused++
    }

    @Synchronized
    fun saw(signature: String) {
        looks.lastOrNull()?.signature = signature
    }

    @Synchronized
    fun settled() {
        looks.lastOrNull()?.settledNs = clock()
    }

    @Synchronized
    fun readFrom() {
        looks.lastOrNull()?.readFromNs = clock()
    }

    @Synchronized
    fun readTo() {
        looks.lastOrNull()?.readToNs = clock()
    }

    @Synchronized
    fun published(text: String) {
        val look = looks.lastOrNull() ?: return
        look.publishedNs = clock()
        look.text = text
    }

    /** The lines on screen, [text] in all, can be looked up. */
    @Synchronized
    fun placed(text: String) {
        val look = looks.lastOrNull { it.text != null } ?: return
        if (look.text == text && look.placedNs == 0L) look.placedNs = clock()
    }

    @Synchronized
    fun marked() {
        val look = looks.lastOrNull { it.text != null } ?: return
        if (look.placedNs != 0L && look.marksNs == 0L) look.marksNs = clock()
    }

    private val pictures = ArrayList<String>()

    /** A picture of the page was saved: one no line points to any more must go as well. */
    @Synchronized
    fun picture(path: String) {
        pictures += path
    }

    @Synchronized
    fun pictures(): List<String> = pictures.toList()

    // ── afterwards ───────────────────────────────────────────────────────────

    /** The looks from line [i] beginning to come until the next one does. */
    private fun during(i: Int): List<Look> {
        val until = lines.getOrNull(i + 1)?.fromNs ?: Long.MAX_VALUE
        return looks.filter { it.gotNs >= lines[i].fromNs && it.gotNs < until }
    }

    /** The look whose reading first gave the whole of line [i], once its words are in place; null when none has. */
    private fun readingOf(i: Int): Look? {
        val shown = lines[i]
        if (shown.wholeNs == 0L) return null
        return during(i).firstOrNull { it.gotNs >= shown.wholeNs && it.placedNs != 0L && sameLetters(it.text.orEmpty(), shown.line.text) }
    }

    /** Each line read whole, but for the first, which is there to get the reading going. */
    @Synchronized
    fun times(): List<LineTime> = (1..lines.lastIndex).mapNotNull { i ->
        val read = readingOf(i) ?: return@mapNotNull null
        val whole = lines[i].wholeNs
        // A picture asked for a moment before the line was drawn comes after it, and still shows the line before.
        val first = during(i).first { it === read || (it.gotNs >= whole && it.signature.isNotBlank() && !sameLetters(it.signature, lines[i - 1].line.text)) }
        LineTime(
            lines[i].line.kind, ms(whole, first.gotNs), ms(first.gotNs, read.settledNs), ms(read.settledNs, read.readFromNs), ms(read.readFromNs, read.readToNs),
            ms(read.readToNs, read.publishedNs), ms(read.publishedNs, read.placedNs), if (read.marksNs == 0L) null else ms(read.placedNs, read.marksNs),
        )
    }

    /** How many lines were never read whole. */
    @Synchronized
    fun missed(): Int = (1..lines.lastIndex).count { readingOf(it) == null }

    /** How many lines were read with some of their text still to come. */
    @Synchronized
    fun early(): Int = (1..lines.lastIndex).count { i ->
        during(i).any { look ->
            val text = look.text
            // The line before, read once more as this one came, is not this one read early.
            !text.isNullOrBlank() && look.gotNs < lines[i].wholeNs && !sameLetters(text, lines[i - 1].line.text)
        }
    }

    private fun ms(from: Long, to: Long) = (to - from) / 1e6
}

/** What the test found: the table its page shows, and the [text] that goes in the Diagnostics report. */
class SpeedResult(val rows: List<Row>, val missed: Int, val text: String) {
    /** From the whole line on screen to its words being there to look up, in milliseconds. */
    class Row(val title: String, val spread: Spread)

    companion object {
        /** The picture's own steps ([Perf]), and what each is. */
        private val STEPS = listOf(
            "shot" to "a picture of the screen", "shot.capture" to "one from screen capture", "shot.buffer" to "copying its pixels", "shot.copy" to "copying it as a picture", "probe" to "looking for changed text",
            "read" to "ScreenAI reading", "save.picture" to "copying the screen to save", "save.crops" to "cutting the line out to save",
            "picture.write" to "writing the screen, behind the reading", "frame" to "a whole look, after the screenshot",
        )

        /**
         * [about]: the lines at the top, on the device and its settings. [looks], and the processor time the app
         * used ([cpuMs]), are over [wallMs].
         */
        fun of(
            recorder: SpeedRecorder, samples: Perf.Samples, about: List<String>, looks: SpeedRecorder.Counts, wallMs: Long, cpuMs: Long,
        ): SpeedResult {
            val times = recorder.times()
            val groups = LineKind.entries.map { kind -> kind.title to times.filter { it.kind == kind } } + ("All lines" to times)
            val rows = groups.mapNotNull { (title, of) -> Spread.of(of.map { it.total })?.let { Row(title, it) } }
            val missed = recorder.missed()
            val text = buildString {
                about.forEach { append(it).append('\n') }
                append("Times in milliseconds: median / 95th percentile / worst (how many). Of fewer than 20, the 95th percentile is the worst.\n")
                append("From the whole line on screen to words that can be looked up:\n")
                rows.forEach { append("  ${it.title}: ${it.spread.text()} (${it.spread.count})\n") }
                append("Step by step, each from the one before:\n")
                for ((title, of) in groups) {
                    if (of.isEmpty()) continue
                    append("  $title\n")
                    fun step(name: String, value: (SpeedRecorder.LineTime) -> Double?) {
                        Spread.of(of.mapNotNull(value))?.let { append("    $name: ${it.text(1)}\n") }
                    }
                    step("first look that saw it") { it.seen }
                    step("settled") { it.settled }
                    step("read started") { it.readFrom }
                    step("read finished") { it.readTo }
                    step("published") { it.published }
                    step("can be looked up") { it.placed }
                    step("furigana and marks") { it.marks }
                }
                append("Each picture:\n")
                for ((name, what) in STEPS) samples.spread(name)?.let { append("  $name ($what): ${it.text(1)} (${it.count})\n") }
                val all = looks.pictures + looks.quiet + looks.refused
                append("Looks: $all in ${wallMs / 1000} s")
                if (all > 0) append(", one every ${wallMs / all} ms")
                append("; ${looks.quiet} quiet (no picture needed), ${looks.refused} refused by Android\n")
                append("Processor time LFG used: ${"%.1f".format(Locale.ROOT, cpuMs / 1000.0)} s")
                append(", ${"%.1f".format(Locale.ROOT, 100.0 * cpuMs / wallMs.coerceAtLeast(1))}% of one core, the test's page included\n")
                append("Lines never read whole: $missed. Lines read before they were whole: ${recorder.early()}.\n")
            }
            return SpeedResult(rows, missed, text)
        }
    }
}

/**
 * The reading speed test (Settings › Help and diagnostics). Its page (ui/ReadingSpeedActivity) shows lines
 * at moments it knows, the service reads it as it reads the tutorial's, and [recorder] hears what happens
 * to each. With no test on, [recorder] is null and nothing here has any part in the reading.
 */
object ReadingSpeed {
    @Volatile
    var recorder: SpeedRecorder? = null
        private set

    /** Whether [game] is the test's page: what is read there is kept as practice, in no list or count, and then deleted. */
    fun tests(game: Game): Boolean = recorder?.packageName == game.packageName

    private val _last = MutableStateFlow<String?>(null)

    /** The last test's numbers since the app started; null before the first. */
    val last: StateFlow<String?> = _last

    private var clearing: Job? = null

    /** A test starts, once the last one's lines are gone. */
    suspend fun begin(context: Context): SpeedRecorder {
        clearing?.join()
        return SpeedRecorder(context.packageName).also { recorder = it }
    }

    /** The test is over, or was stopped. A look may still be under way, so the lines go a moment later, that one's too. */
    fun end(app: App) {
        LfgAccessibilityService.practiseOn(null)
        Perf.samples = null
        clearing = app.scope.launch(Dispatchers.IO) {
            try {
                delay(LAST_LOOK_MS)
                recorder?.pictures()?.forEach { File(it).delete() }
                clear(app)
            } finally {
                recorder = null
            }
        }
    }

    /** Deletes the test's lines and their pictures: as the service starts too, for a test the app did not live to end. */
    suspend fun clear(app: App) {
        val game = app.database.games().byPackage(app.packageName) ?: return
        for (line in app.database.lines().testLines(game.id)) {
            listOfNotNull(line.screenshotPath, line.cropPath).forEach { File(it).delete() }
        }
        app.database.lines().forgetTest(game.id)
    }

    fun keep(context: Context, result: SpeedResult) {
        _last.value = result.text
        (context.applicationContext as App).deviceChecks.onSpeed(result)
        runCatching { File(context.filesDir, FILE).writeText(result.text) }
    }

    /** The last test's numbers, from before the app was last closed too. */
    fun lastText(context: Context): String? =
        _last.value ?: runCatching { File(context.filesDir, FILE).takeIf { it.isFile }?.readText() }.getOrNull()

    /** The device and the settings the numbers depend on; [box] says where on the screen the lines were. */
    fun about(app: App, box: String): List<String> {
        val prefs = app.settings.prefs.value
        val version = app.packageManager.getPackageInfo(app.packageName, 0).versionName
        fun on(value: Boolean) = if (value) "on" else "off"
        fun ms(value: Double?) = value?.let { "%.0f ms".format(Locale.ROOT, it) } ?: "not known"
        return listOf(
            "Measured on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, LFG $version, " +
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date()),
            "Read in a box, as a game with Box 1 is: $box",
            "Furigana ${on(prefs.furigana)}, known words ${on(prefs.knownWords)}, tap lookup ${prefs.tapLookup}, screen capture ${on(ScreenChanges.watching)}",
            "Faster reading ${on(prefs.fasterReading)}, pictures ${ScreenPictures.describe()}",
            "ScreenAI: ${ms(Readers.openMs)} to open, ${ms(Readers.firstReadMs)} for its first read",
        )
    }

    /** Long enough for a look under way as the test ends to have saved its line and written its pictures. */
    private const val LAST_LOOK_MS = 1_500L
    private const val FILE = "reading-speed.txt"

    /** Read before anything is timed: the first line on a page is read under other rules than the ones after it. */
    val FIRST = TestLine(LineKind.ENDED, "これから読む速さを計ります。")

    /** The lines, their kinds mixed. None has a full stop but at its end, where LFG would take it for whole. */
    val LINES: List<TestLine> = listOf(
        TestLine(LineKind.ENDED, "今日は朝から雨が降っていて、少し寒いです。"),
        TestLine(LineKind.OPEN, "窓を開けると冷たい風が部屋に入ってきた"),
        TestLine(LineKind.TYPED, "夏休みになったら、家族みんなで北海道へ旅行に行くつもりです。"),
        TestLine(LineKind.RESTED, "長い沈黙のあとで彼はようやく口を開いた"),
        TestLine(LineKind.OPEN, "妹は庭で白い花を静かに見ていた"),
        TestLine(LineKind.ENDED, "駅前の本屋で新しい小説を買いました。"),
        TestLine(LineKind.TYPED, "図書館で借りた本を返すのを忘れて、もう三日も過ぎてしまった。"),
        TestLine(LineKind.OPEN, "古い時計の音だけが廊下に響いている"),
        TestLine(LineKind.RESTED, "テーブルの上のコーヒーはもう冷めていた"),
        TestLine(LineKind.ENDED, "友達と一緒に海まで歩いて行った。"),
        TestLine(LineKind.OPEN, "先生の話を聞いて急に眠くなった"),
        TestLine(LineKind.TYPED, "電車が遅れたせいで、約束の時間に間に合わなかったことを謝った。"),
        TestLine(LineKind.ENDED, "この部屋には大きな窓が二つある。"),
        TestLine(LineKind.RESTED, "遠くの方から祭りの太鼓が聞こえてきた"),
        TestLine(LineKind.OPEN, "山の上から町の明かりがよく見える"),
        TestLine(LineKind.TYPED, "子供のころに住んでいた家は、今では小さな喫茶店になっている。"),
        TestLine(LineKind.ENDED, "明日の会議は午後から始まります。"),
        TestLine(LineKind.RESTED, "気がつくと空はすっかり暗くなっていた"),
        TestLine(LineKind.OPEN, "彼女は手紙を机の上に置いて出て行った"),
        TestLine(LineKind.TYPED, "森の奥へ進むほど道は細くなり、鳥の声も聞こえなくなった。"),
        TestLine(LineKind.ENDED, "母が作った料理はいつもおいしい。"),
    )
}
