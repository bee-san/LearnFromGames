// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Typeface
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.TypedValue
import android.view.Display
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.beesan.lfg.App
import io.github.beesan.lfg.capture.LfgAccessibilityService
import io.github.beesan.lfg.capture.LineKind
import io.github.beesan.lfg.capture.Readers
import io.github.beesan.lfg.capture.ReadingSpeed
import io.github.beesan.lfg.capture.SpeedRecorder
import io.github.beesan.lfg.capture.SpeedResult
import io.github.beesan.lfg.capture.TestLine
import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.core.Perf
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * The reading speed test: a page that looks like the tutorial's and is read as it is, in the box it
 * reports, and that puts up lines by itself at moments it knows. [ReadingSpeed] hears from the service
 * what became of each. It opens where games are, so what is timed is that screen's pictures.
 */
class ReadingSpeedActivity : ComponentActivity() {
    private val app get() = application as App

    private sealed interface State {
        /** The line on the page, from 1; 0 for the one before the first. */
        class Running(val line: Int) : State
        class Stopped(val why: String) : State
        class Finished(val result: SpeedResult) : State
    }

    private var state by mutableStateOf<State>(State.Running(0))
    private var job: Job? = null

    /** Android's own text and not Compose's: what is set here is on the very next frame, whose moment can be asked for. */
    private lateinit var line: TextView

    /** Where the box of the line is on the screen, once it is laid out. */
    private var box: io.github.beesan.lfg.core.Box? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        line = TextView(this).apply {
            setTextColor(android.graphics.Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = Typeface.create(Typeface.DEFAULT, 500, false)
            textLocale = Locale.JAPANESE
            // Always as tall: a box that changed with its text would be a new box to the service, looked at afresh.
            setLines(ROWS)
        }
        setContent {
            val prefs by app.settings.prefs.collectAsStateWithLifecycle()
            val palette = Palette.of(prefs.colours, prefs.theme, isSystemInDarkTheme())
            if (Lfg.palette != palette) Lfg.palette = palette
            ClickSounds(prefs.buttonSounds) {
                when (val now = state) {
                    is State.Running -> RunningPage(now.line, line, onBox = ::boxAt, onStop = ::finish)
                    is State.Stopped -> OverPage("Stopped", now.why) {
                        LfgButton("Try again", ::start, primary = true, modifier = Modifier.firstFocus())
                        LfgButton("Close", ::finish)
                    }
                    is State.Finished -> OverPage("Finished", "These numbers are now in the report on Help and diagnostics.", now.result) {
                        LfgButton("Close", ::finish, primary = true, modifier = Modifier.firstFocus())
                        LfgButton("Copy", { copy(now.result) })
                    }
                }
            }
        }
        start()
    }

    /** As in the tutorial: a stick click, Start or Select must not press what is focused here. A presses it, B goes back. */
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (KeyEvent.isGamepadButton(code) && code != KeyEvent.KEYCODE_BUTTON_A && code != KeyEvent.KEYCODE_BUTTON_B) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onPause() {
        // Something else is on the screen: what is read from now on is not the test's.
        if (state is State.Running) stop("Another screen opened during the test.")
        super.onPause()
    }

    private fun boxAt(at: io.github.beesan.lfg.core.Box) {
        box = at
        if (LfgAccessibilityService.practiceBox != null) LfgAccessibilityService.practiceBox = at
    }

    private fun copy(result: SpeedResult) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Reading speed", result.text))
    }

    private fun stop(why: String) {
        state = State.Stopped(why)
        job?.cancel()
    }

    private fun start() {
        state = State.Running(0)
        line.text = ""
        job = lifecycleScope.launch {
            val problem = when {
                !LfgAccessibilityService.running.value -> "Screen reading is off. Turn it on in LFG first."
                Readers.reader == null -> "LFG is still downloading. Try again in a minute."
                else -> null
            }
            if (problem != null) return@launch stop(problem)
            val recorder = ReadingSpeed.begin(this@ReadingSpeedActivity)
            try {
                val result = test(recorder)
                if (result == null) {
                    stop("LFG couldn't read this page. Turn LFG off and on again in Android's Accessibility settings.")
                } else {
                    ReadingSpeed.keep(this@ReadingSpeedActivity, result)
                    state = State.Finished(result)
                }
            } finally {
                ReadingSpeed.end(app)
            }
        }
    }

    /** Puts up the lines one after another; null when not even the first is read. */
    private suspend fun test(recorder: SpeedRecorder): SpeedResult? {
        LfgAccessibilityService.practiseOn(display?.displayId ?: Display.DEFAULT_DISPLAY)
        while (box == null) delay(POLL_MS)
        LfgAccessibilityService.practiceBox = box
        // Not before LFG has this page in front: over a game, a look already under way would keep the line as the game's.
        withTimeoutOrNull(FIRST_MOST_MS) {
            while (LfgAccessibilityService.instance?.front?.game?.let(ReadingSpeed::tests) != true) delay(POLL_MS)
        } ?: return null
        show(recorder, ReadingSpeed.FIRST)
        if (!read(recorder, FIRST_MOST_MS)) return null
        delay(BETWEEN_MS)

        val samples = Perf.Samples().also { Perf.samples = it }
        val looks = recorder.counts()
        val from = SystemClock.uptimeMillis()
        val cpu = Process.getElapsedCpuTime()
        var quiet = 0
        ReadingSpeed.LINES.forEachIndexed { i, next ->
            if (next.kind == LineKind.RESTED) {
                delay(QUIET_MS)
                // Marks over the text keep LFG from ever resting: then the line comes after the same wait all the same.
                if (withTimeoutOrNull(REST_MOST_MS) { while (!recorder.resting) delay(POLL_MS) } != null) quiet++
            }
            // LFG looks every 0.4 s, or 0.75 s at rest. Lines come at every point between two looks, as a game's do,
            // spread evenly by the golden ratio, so that each run has the same ones.
            delay(((i + 1) * 0.618034 % 1.0 * if (next.kind == LineKind.RESTED) 750 else 400).toLong())
            state = State.Running(i + 1)
            show(recorder, next)
            read(recorder, READ_MOST_MS)
            // Its pictures are saved, and its marks drawn.
            delay(BETWEEN_MS)
        }
        val wall = SystemClock.uptimeMillis() - from
        val used = Process.getElapsedCpuTime() - cpu
        val counts = recorder.counts() - looks
        val screen = windowManager.currentWindowMetrics.bounds
        val at = box?.let { "${it.width} x ${it.height} pixels of a ${screen.width()} x ${screen.height()} screen" }.orEmpty()
        val rested = "Quiet spells long enough for LFG to look half as often: $quiet of ${ReadingSpeed.LINES.count { it.kind == LineKind.RESTED }}"
        return SpeedResult.of(recorder, samples, ReadingSpeed.about(app, at) + rested, counts, wall, used)
    }

    private suspend fun show(recorder: SpeedRecorder, next: TestLine) {
        recorder.showing(next)
        if (next.kind == LineKind.TYPED) {
            val from = SystemClock.uptimeMillis()
            for (i in 1 until next.text.length) {
                line.text = next.text.substring(0, i)
                delay((from + i * TYPE_MS - SystemClock.uptimeMillis()).coerceAtLeast(0))
            }
        }
        line.text = next.text
        recorder.whole(drawn())
    }

    /** The moment the next frame, with what was just set on it, has been drawn and handed to the screen. */
    private suspend fun drawn(): Long = withTimeoutOrNull(FRAME_MOST_MS) {
        suspendCancellableCoroutine { next ->
            line.viewTreeObserver.registerFrameCommitCallback {
                val at = System.nanoTime()
                if (next.isActive) next.resume(at)
            }
        }
    } ?: System.nanoTime()

    /** Whether the line on the page has been read, waiting [mostMs] for it. */
    private suspend fun read(recorder: SpeedRecorder, mostMs: Long): Boolean =
        withTimeoutOrNull(mostMs) { while (!recorder.done()) delay(POLL_MS) } != null

    companion object {
        /** Opens the test from one of the app's pages, on the screen games are on. */
        fun start(from: android.app.Activity) = startOnGameScreen(from, ReadingSpeedActivity::class.java)

        private const val ROWS = 3

        /** From one character to the next of a line typed out. */
        private const val TYPE_MS = 35L
        private const val POLL_MS = 40L

        /** After a line is read, before the next may come. */
        private const val BETWEEN_MS = 900L

        /** A quiet spell: at least this long with nothing new, and then until LFG looks half as often, which is a few seconds on. */
        private const val QUIET_MS = 10_000L
        private const val REST_MOST_MS = 10_000L

        /** The longest a line is waited for. Text that never holds still is read after six seconds. */
        private const val READ_MOST_MS = 8_000L
        private const val FIRST_MOST_MS = 15_000L
        private const val FRAME_MOST_MS = 500L
    }
}

/** The tutorial's scene with the line in its box, and what to do in a strip along the top. Nothing on it moves between two lines. */
@Composable
private fun RunningPage(number: Int, line: TextView, onBox: (io.github.beesan.lfg.core.Box) -> Unit, onStop: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Sky()
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 8.dp)) {
            val strip = RoundedCornerShape(12.dp)
            Row(
                Modifier.fillMaxWidth().clip(strip).background(Lfg.Surface).border(1.dp, Lfg.Border, strip).padding(start = 18.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Don't press anything until this says Finished, in about 2 minutes.", color = Lfg.Text, fontSize = 18.sp, lineHeight = 24.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                )
                Text("${number.coerceAtLeast(1)} of ${ReadingSpeed.LINES.size}", color = Lfg.Dim, fontSize = 15.sp, maxLines = 1)
                // For touch alone: a press of the pad must not land on it. Back stops the test too.
                LfgButton("Stop", onStop, compact = true, modifier = Modifier.focusProperties { canFocus = false })
            }
            Spacer(Modifier.weight(1f))
            val shape = RoundedCornerShape(14.dp)
            Box(
                Modifier.fillMaxWidth().clip(shape).background(Color(0xE60B1020)).border(2.dp, Color(0x66FFFFFF), shape)
                    .onGloballyPositioned { at ->
                        val corner = at.positionOnScreen()
                        val left = corner.x.toInt()
                        val top = corner.y.toInt()
                        onBox(io.github.beesan.lfg.core.Box(left, top, left + at.size.width, top + at.size.height))
                    }
                    .padding(horizontal = 26.dp, vertical = 18.dp),
            ) {
                AndroidView({ line.also { (it.parent as? ViewGroup)?.removeView(it) } }, Modifier.fillMaxWidth())
            }
        }
    }
}

/** The test is over: how it went in a line, its numbers when it has any, and what to do next. */
@Composable
private fun OverPage(title: String, words: String, result: SpeedResult? = null, buttons: @Composable () -> Unit) {
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize().background(Lfg.Bg).padScroll(scroll), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title, color = Lfg.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                buttons()
            }
            Text(words, color = Lfg.Text, fontSize = 16.sp, lineHeight = 22.sp)
            if (result == null) return@Column
            if (result.missed > 0) {
                Text(
                    if (result.missed == 1) "1 line wasn't read, and isn't counted." else "${result.missed} lines weren't read, and aren't counted.",
                    color = Lfg.Warn, fontSize = 15.sp, lineHeight = 20.sp,
                )
            }
            Group("From text on screen to words to look up") {
                Plain {
                    Numbers("", "Middle", "95 of 100", "Slowest", Lfg.Dim)
                    for (row in result.rows) {
                        HorizontalDivider(color = Lfg.Border)
                        fun ms(value: Double) = "%.0f ms".format(value)
                        Numbers("${row.title} (${row.spread.count})", ms(row.spread.median), ms(row.spread.p95), ms(row.spread.worst), Lfg.Text)
                    }
                }
            }
        }
    }
}

@Composable
private fun Numbers(title: String, median: String, p95: String, worst: String, colour: Color) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Lfg.Text, fontSize = 15.sp, lineHeight = 20.sp, modifier = Modifier.weight(2.4f))
        for (value in listOf(median, p95, worst)) {
            Text(value, color = colour, fontSize = 15.sp, lineHeight = 20.sp, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        }
    }
}
