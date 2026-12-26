// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * The questions only a real handheld can answer, one check each (Settings › Help and diagnostics ›
 * Device check). A check is made of [parts], each measured by LFG or answered by the person, and it
 * passes when every one of them has.
 */
enum class DeviceCheck(
    val title: String,
    /** What the report says the check answers: the README's own question. */
    val question: String,
    val parts: List<Part>,
) {
    DISPLAYS("Screens", "Which screens are there, and which have the game and the lines?", listOf(Part.SCREENS)),
    CONTROLLER("Controller after a touch", "Does the game keep the controller after a touch on the second screen?", listOf(Part.CONTROLLER)),
    OVERLAYS("Windows over a game", "Do LFG's windows come, move and go as they should when they change quickly?", listOf(Part.WINDOWS, Part.WINDOWS_SEEN)),
    READING("Reading speed", "How fast are the reader, the screenshot copy, and a line from the screen to a lookup?", listOf(Part.READER, Part.SPEED)),
    ANKI("AnkiDroid after a force stop", "Does AnkiDroid answer when it was not running, and how soon?", listOf(Part.ANKI)),
    SOUND("Game sound", "Is the game's sound heard, and is the voice found in it?", listOf(Part.HEARD, Part.VOICE, Part.VOICE_RIGHT)),
    GAME_NAMES("Game names", "Does each source in Settings › Game names read, and is the game named right?", listOf(Part.SOURCES, Part.NAMED, Part.NAME_RIGHT)),
    BOX("Dialogue box", "Does a dialogue box work on a real game?", listOf(Part.BOX, Part.BOX_RIGHT)),
    CHARACTERS("Character names", "How long do a cast's names take to build and import, how big are they, and does the card look right?", listOf(Part.CAST, Part.CARD_RIGHT)),
    BATTERY("Battery and heat", "What does reading in the background cost?", listOf(Part.READING_ON, Part.READING_OFF));

    /** [label]: what the report calls it. */
    enum class Part(val label: String) {
        SCREENS("Screens"),
        CONTROLLER("Presses after a touch"),
        WINDOWS("Windows"), WINDOWS_SEEN("Seen by the player"),
        READER("Reader and screenshots"), SPEED("Reading speed test"),
        ANKI("Adding a card"),
        HEARD("Sound"), VOICE("Voice"), VOICE_RIGHT("Heard by the player"),
        SOURCES("Sources"), NAMED("Game in front"), NAME_RIGHT("Name, by the player"),
        BOX("Box"), BOX_RIGHT("Lines, by the player"),
        CAST("Build and import"), CARD_RIGHT("Card, by the player"),
        READING_ON("With reading"), READING_OFF("Without reading"),
    }

    enum class Outcome(val word: String) { PASS("Pass"), FAIL("Fail"), NOT_RUN("Not run") }

    /** One part's answer. [ok] is null when it could not be told; [lines] then say why. */
    @Serializable
    data class Answer(val ok: Boolean?, val lines: List<String> = emptyList(), val values: Map<String, Double> = emptyMap())

    /** A check as far as it has gone, with what the person wrote about it. */
    @Serializable
    data class Result(val answers: Map<Part, Answer> = emptyMap(), val note: String = "", val atMs: Long = 0)

    fun outcome(result: Result?): Outcome = when {
        result == null -> Outcome.NOT_RUN
        parts.any { result.answers[it]?.ok == false } -> Outcome.FAIL
        parts.all { result.answers[it]?.ok == true } -> Outcome.PASS
        else -> Outcome.NOT_RUN
    }

    /** Some of it is answered and none has failed, but not all is done. */
    fun unfinished(result: Result?): Boolean = outcome(result) == Outcome.NOT_RUN && result?.answers?.isNotEmpty() == true
}

/** The report of the device check: plain text that reads well pasted into an issue. */
object DeviceReport {
    /** [about]: the device, LFG and the settings that matter, a name and a value each. */
    fun text(about: List<Pair<String, String>>, results: Map<DeviceCheck, DeviceCheck.Result>): String = buildString {
        append("LFG device check\n\n")
        for ((name, value) in about) append("$name: $value\n")
        val outcomes = DeviceCheck.entries.associateWith { it.outcome(results[it]) }
        append('\n')
        append(DeviceCheck.Outcome.entries.joinToString(", ") { o -> "${outcomes.values.count { it == o }} ${o.word.lowercase()}" })
        append(" of ${DeviceCheck.entries.size} checks\n")
        for ((check, outcome) in outcomes) {
            val result = results[check]
            append("\n${check.title}: ${outcome.word.uppercase()}")
            if (check.unfinished(result)) append(" (not finished)")
            append("\n  ${check.question}\n")
            if (result == null) continue
            for (part in check.parts) {
                val answer = result.answers[part]
                val word = when (answer?.ok) {
                    true -> "pass"
                    false -> "fail"
                    null -> "not run"
                }
                append("  ${part.label}: $word\n")
                answer?.lines?.filter(String::isNotBlank)?.forEach { line -> line.trimEnd().split('\n').forEach { append("    $it\n") } }
            }
            if (result.note.isNotBlank()) append("  Note: ${result.note.trim()}\n")
        }
    }
}

/**
 * Whether presses still reach the game's screen after a touch on the second one. The service hears every
 * press whatever has the controller ([heard]); the page standing in for the game hears only its own
 * ([got]). A press the service heard and the page did not went somewhere else.
 */
class ControllerTest(private val rounds: Int = 3) {
    enum class Step {
        /** A press before any touch: the page has the controller to begin with. */
        PRESS_FIRST,

        /** The controller was elsewhere: a touch on the page brings it back. */
        TOUCH_HERE,
        TOUCH_OTHER, PRESS_AGAIN, DONE
    }

    var step = Step.PRESS_FIRST
        private set

    /** The round being played, from 1. */
    var round = 1
        private set
    private var heardAt: Long? = null
    private var touchedAt = 0L
    private var kept = 0
    private var lost = 0
    private var strayed = 0
    private var focusLost = false
    private val said = ArrayList<String>()

    /** The service heard a button go down. */
    fun heard(atMs: Long) {
        if (heardAt == null && (step == Step.PRESS_FIRST || step == Step.PRESS_AGAIN)) heardAt = atMs
    }

    /** The page was given a button going down. */
    fun got(atMs: Long) {
        heardAt = null
        when (step) {
            Step.PRESS_FIRST -> step = Step.TOUCH_OTHER
            Step.PRESS_AGAIN -> {
                kept++
                said += "Touch $round: a press ${atMs - touchedAt} ms later reached the game's screen" + if (focusLost) ", though its window had lost focus for a moment" else ""
                next(Step.TOUCH_OTHER)
            }
            else -> Unit
        }
    }

    /** The lines' panel on the second screen was touched. */
    fun touchedOther(atMs: Long) {
        if (step != Step.TOUCH_OTHER) return
        touchedAt = atMs
        focusLost = false
        heardAt = null
        step = Step.PRESS_AGAIN
    }

    fun touchedHere() {
        if (step == Step.TOUCH_HERE) step = Step.PRESS_FIRST
    }

    fun focus(has: Boolean) {
        if (!has && step == Step.PRESS_AGAIN) focusLost = true
    }

    /** Called every moment: a press heard this long ago that never came has gone elsewhere. */
    fun tick(nowMs: Long) {
        val at = heardAt ?: return
        if (nowMs - at < WAIT_MS) return
        heardAt = null
        if (step == Step.PRESS_AGAIN) {
            lost++
            said += "Touch $round: a press ${at - touchedAt} ms later did not reach the game's screen" + if (focusLost) ", whose window had lost focus" else ""
            next(Step.TOUCH_HERE)
        } else if (step == Step.PRESS_FIRST) {
            strayed++
            step = Step.TOUCH_HERE
        }
    }

    private fun next(then: Step) {
        if (round == rounds) step = Step.DONE else {
            round++
            step = then
        }
    }

    /** Null [DeviceCheck.Answer.ok] when it was stopped with nothing lost. */
    fun answer(): DeviceCheck.Answer = DeviceCheck.Answer(
        if (lost > 0) false else if (step == Step.DONE) true else null,
        buildList {
            add("The game's screen kept the controller after $kept of ${kept + lost} touches")
            addAll(said)
            if (strayed > 0) add("Before a touch, presses went elsewhere $strayed ${if (strayed == 1) "time" else "times"}, until the game's screen was touched")
            if (step != Step.DONE) add("Stopped before the end")
        },
    )

    private companion object {
        /** Both hear a press within a frame or two of each other. */
        const val WAIT_MS = 1_000L
    }
}

/** What Android says is on a screen, held against what LFG means to have there. */
object WindowCheck {
    /** A window of LFG's that takes touches, so Android lists it. */
    data class Drawn(val name: String, val box: Box)

    class Difference(val missing: List<Drawn>, val stuck: List<Box>) {
        val none get() = missing.isEmpty() && stuck.isEmpty()
    }

    /**
     * [wanted] is front to back or in any order; [seen] is every overlay Android lists, [others] those that
     * were there before LFG drew anything: another app's. A window all under another of ours is not listed
     * by Android, so it is not missed.
     */
    fun compare(wanted: List<Drawn>, seen: List<Box>, others: List<Box>): Difference {
        val left = seen.filter { it.width > PARKED && it.height > PARKED }.toMutableList()
        for (box in others) left.indexOfFirst { alike(it, box) }.takeIf { it >= 0 }?.let(left::removeAt)
        val missing = ArrayList<Drawn>()
        for (window in wanted) {
            val at = left.indexOfFirst { alike(it, window.box) }
            when {
                at >= 0 -> left.removeAt(at)
                wanted.none { it !== window && holds(it.box, window.box) } -> missing += window
            }
        }
        return Difference(missing, left)
    }

    private fun alike(a: Box, b: Box) =
        abs(a.left - b.left) <= SLACK && abs(a.top - b.top) <= SLACK && abs(a.right - b.right) <= SLACK && abs(a.bottom - b.bottom) <= SLACK

    private fun holds(a: Box, b: Box) = a.left <= b.left && a.top <= b.top && a.right >= b.right && a.bottom >= b.bottom

    /**
     * The share (0 to 1) of the pixels in [area] that differ between two pictures [width] wide. Every
     * second pixel each way is enough for anything a person could see.
     */
    fun changed(before: IntArray, after: IntArray, width: Int, area: Box): Double {
        var all = 0
        var differ = 0
        for (y in area.top until area.bottom step 2) for (x in area.left until area.right step 2) {
            val a = before[y * width + x]
            val b = after[y * width + x]
            all++
            if (abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)) + abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)) + abs((a and 0xFF) - (b and 0xFF)) > COLOUR_SLACK) differ++
        }
        return if (all == 0) 0.0 else differ.toDouble() / all
    }

    private const val SLACK = 3

    /** A window put away is one pixel. */
    private const val PARKED = 1
    private const val COLOUR_SLACK = 24
}

/** The battery at one moment. [chargeUah] is null on a device that does not count its charge. */
class BatteryMoment(
    val atMs: Long, val chargeUah: Long?, val percent: Double, val tempC: Double, val plugged: Boolean, val gameInFront: Boolean, val screenOn: Boolean,
    /** Android's own word for how hot it is, 0 (not) to 6 (shutting down). */
    val thermal: Int, val cpuMs: Long,
)

/** What a timed session on the battery cost, and the two sessions side by side. */
object BatteryCheck {
    /** A session that was not played on the battery, or not played, says nothing: [DeviceCheck.Answer.ok] is then null. */
    fun session(moments: List<BatteryMoment>, wantedMs: Long): DeviceCheck.Answer {
        val first = moments.firstOrNull() ?: return DeviceCheck.Answer(null, listOf("Nothing was measured"))
        val last = moments.last()
        val ms = last.atMs - first.atMs
        val hours = ms / 3_600_000.0
        val playing = moments.count { it.gameInFront && it.screenOn } * 100 / moments.size
        val why = when {
            ms < wantedMs * 9 / 10 -> "Stopped after ${ms / 60_000} min: run it again"
            moments.any { it.plugged } -> "The charger was plugged in: run it again without"
            playing < PLAYING_LEAST -> "A game was in front for only $playing% of the time: run it again with one open"
            else -> null
        }
        if (why != null) return DeviceCheck.Answer(null, listOf(why))
        val values = LinkedHashMap<String, Double>()
        val used = if (first.chargeUah != null && last.chargeUah != null) (first.chargeUah - last.chargeUah) / 1000.0 else null
        if (used != null && used > 0) values[MAH] = used / hours
        values[PERCENT] = (first.percent - last.percent) / hours
        values[RISE] = last.tempC - first.tempC
        values[HOTTEST] = moments.maxOf { it.tempC }
        values[CPU] = (last.cpuMs - first.cpuMs) * 100.0 / ms
        val thermal = moments.maxOf { it.thermal }
        return DeviceCheck.Answer(
            true,
            listOfNotNull(
                "${one(ms / 60_000.0)} min, a game in front for $playing% of it",
                values[MAH]?.let { "Battery: ${one(used!!)} mAh used, ${one(it)} mAh an hour" },
                "Battery: ${one(first.percent)}% to ${one(last.percent)}%, ${one(values.getValue(PERCENT))}% an hour",
                "Temperature: ${one(first.tempC)} °C to ${one(last.tempC)} °C, ${one(values.getValue(HOTTEST))} °C at most",
                "LFG's processor time: ${one(values.getValue(CPU))}% of one core",
                "Android's heat level: ${THERMAL.getOrElse(thermal) { "$thermal" }} at most",
            ),
            values,
        )
    }

    /** What reading adds, once both sessions are there; empty before. */
    fun difference(on: DeviceCheck.Answer?, off: DeviceCheck.Answer?): List<String> {
        if (on?.ok != true || off?.ok != true) return emptyList()
        fun more(name: String, unit: String): String? {
            val a = on.values[name] ?: return null
            val b = off.values[name] ?: return null
            return "${if (a - b < 0) "−" else "+"}${one(abs(a - b))}$unit"
        }
        return listOf(
            "Reading costs: " + listOfNotNull(more(MAH, " mAh an hour"), more(PERCENT, "% an hour"), more(HOTTEST, " °C at the hottest")).joinToString(", "),
        )
    }

    private fun one(value: Double) = "%.1f".format(Locale.ROOT, value)

    private const val MAH = "mAhPerHour"
    private const val PERCENT = "percentPerHour"
    private const val RISE = "rise"
    private const val HOTTEST = "hottest"
    private const val CPU = "cpu"
    private const val PLAYING_LEAST = 80
    private val THERMAL = listOf("none", "light", "moderate", "severe", "critical", "emergency", "shutdown")
}

/** How loud a stretch of sound is: a recording that is all silence is the failure to look for. */
object SoundCheck {
    /** [loudness] is the average, in dB below the loudest there can be; [heard] the share of tenths of a second that are not silent. */
    class Level(val loudness: Double, val heard: Double) {
        val silent get() = heard < 0.01
    }

    fun level(samples: ShortArray, rate: Int): Level {
        if (samples.isEmpty()) return Level(-96.0, 0.0)
        val step = (rate / 10).coerceAtLeast(1)
        var sum = 0.0
        var pieces = 0
        var loud = 0
        for (from in samples.indices step step) {
            var most = 0
            for (i in from until minOf(from + step, samples.size)) {
                val v = samples[i].toInt()
                sum += v.toDouble() * v
                most = maxOf(most, abs(v))
            }
            pieces++
            if (most > QUIET) loud++
        }
        val rms = sqrt(sum / samples.size) / 32768
        return Level(if (rms <= 0) -96.0 else maxOf(-96.0, 20 * log10(rms)), loud.toDouble() / pieces)
    }

    /** Noise of a bit or two is silence too. */
    private const val QUIET = 8
}
