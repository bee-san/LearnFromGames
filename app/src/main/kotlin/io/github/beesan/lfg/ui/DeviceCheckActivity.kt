// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.beesan.lfg.App
import io.github.beesan.lfg.capture.DeviceRun
import io.github.beesan.lfg.capture.LfgAccessibilityService
import io.github.beesan.lfg.capture.drillWindows
import io.github.beesan.lfg.core.ControllerTest
import io.github.beesan.lfg.core.DeviceCheck
import io.github.beesan.lfg.core.DeviceCheck.Answer
import io.github.beesan.lfg.core.DeviceCheck.Part
import io.github.beesan.lfg.core.Palette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The page that stands in for a game in two of the device check's checks: the controller after a touch on
 * the other screen, and LFG's windows changing quickly. It is full screen and takes the controller, as a
 * game does; the service takes it for one, as it does the tutorial, but nothing on it is read.
 *
 * LFG's own page leaves the other screen meanwhile, so that the lines are there to touch, and comes back after.
 */
class DeviceCheckActivity : ComponentActivity() {
    private val app get() = application as App
    private val check by lazy { DeviceCheck.valueOf(intent.getStringExtra(EXTRA_CHECK) ?: DeviceCheck.CONTROLLER.name) }
    private var words by mutableStateOf("Wait a moment…")
    private var test: ControllerTest? = null
    private var kept = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        setContent {
            val prefs by app.settings.prefs.collectAsStateWithLifecycle()
            val palette = Palette.of(prefs.colours, prefs.theme, isSystemInDarkTheme())
            if (Lfg.palette != palette) Lfg.palette = palette
            StandIn(words, onStop = ::finish)
        }
        if (savedInstanceState == null) app.deviceChecks.afresh(check)
        lifecycleScope.launch { run() }
    }

    private suspend fun run() {
        if (!LfgAccessibilityService.running.value) return end(Answer(null, listOf("Reading is off: turn it on, then try again")))
        val here = display?.displayId ?: Display.DEFAULT_DISPLAY
        DeviceRun.notReading = true
        LfgAccessibilityService.practiseOn(here)
        // Where a line would be: with it the service has this page for the game in front.
        val size = windowManager.currentWindowMetrics.bounds
        LfgAccessibilityService.practiceBox = io.github.beesan.lfg.core.Box(size.width() / 10, size.height() * 3 / 4, size.width() * 9 / 10, size.height() * 9 / 10)
        val service = withTimeoutOrNull(FRONT_MOST_MS) {
            while (LfgAccessibilityService.instance?.front?.game?.packageName != packageName) delay(50)
            LfgAccessibilityService.instance
        } ?: return end(Answer(null, listOf("LFG did not see this page: turn reading off and on again")))
        if (check == DeviceCheck.OVERLAYS) {
            words = "Watch both screens. Windows come and go quickly for about 30 seconds."
            delay(READ_MS)
            return end(service.drillWindows(here, app.settings.prefs.value.learning))
        }
        // The lines on the other screen are what is touched.
        val panel = withTimeoutOrNull(FRONT_MOST_MS) { while (service.overlays.panel?.shown != true) delay(50) }
        if (panel == null) return end(Answer(null, listOf("LFG's lines are not on a second screen here")))
        val test = ControllerTest().also { this.test = it }
        DeviceRun.controller = test
        while (test.step != ControllerTest.Step.DONE) {
            test.tick(SystemClock.uptimeMillis())
            words = when (test.step) {
                ControllerTest.Step.PRESS_FIRST -> "Press A."
                ControllerTest.Step.TOUCH_HERE -> "That press went elsewhere. Touch this screen."
                ControllerTest.Step.TOUCH_OTHER -> "Touch the lines on the other screen. (${test.round} of 3)"
                ControllerTest.Step.PRESS_AGAIN -> "Now press A again."
                ControllerTest.Step.DONE -> ""
            }
            delay(50)
        }
        end(test.answer())
    }

    private fun end(answer: Answer) {
        keep(answer)
        finish()
    }

    private fun keep(answer: Answer) {
        if (kept) return
        kept = true
        app.deviceChecks.answer(check, (if (check == DeviceCheck.OVERLAYS) Part.WINDOWS else Part.CONTROLLER) to answer)
    }

    /** Heard here first, whatever is focused: a press that comes at all has come to this window. */
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!KeyEvent.isGamepadButton(event.keyCode)) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) test?.got(SystemClock.uptimeMillis())
        return true
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) test?.touchedHere()
        return super.dispatchTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        test?.focus(hasFocus)
    }

    override fun onStop() {
        super.onStop()
        // Something else is on the screen: the check is over, with what it has.
        if (!isFinishing) finish()
    }

    override fun finish() {
        if (!isFinishing) {
            DeviceRun.controller = null
            DeviceRun.notReading = false
            LfgAccessibilityService.practiseOn(null)
            keep(test?.answer() ?: Answer(null, listOf("Stopped before the end")))
            val from = intent.getIntExtra(EXTRA_FROM, Display.INVALID_DISPLAY)
            if (from != Display.INVALID_DISPLAY) {
                runCatching {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), ActivityOptions.makeBasic().setLaunchDisplayId(from).toBundle())
                }
            }
        }
        super.finish()
    }

    companion object {
        private const val EXTRA_CHECK = "check"

        /** The screen LFG's own page left for this, to come back to. */
        private const val EXTRA_FROM = "from"
        private const val FRONT_MOST_MS = 10_000L
        private const val READ_MS = 2_500L

        /** Opens the page for [check] on the screen games are on, from a page of the app, which leaves the other. */
        fun start(from: android.app.Activity, check: DeviceCheck) {
            val here = from.display?.displayId ?: Display.DEFAULT_DISPLAY
            startOnGameScreen(from, DeviceCheckActivity::class.java) {
                putExtra(EXTRA_CHECK, check.name)
                if (here != Display.DEFAULT_DISPLAY) putExtra(EXTRA_FROM, here)
            }
            if (here != Display.DEFAULT_DISPLAY) from.moveTaskToBack(true)
        }
    }
}

/** The tutorial's night scene, with what to do in a strip along the top. Nothing else on it moves. */
@Composable
private fun StandIn(words: String, onStop: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Sky()
        val strip = RoundedCornerShape(12.dp)
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().clip(strip).background(Lfg.Surface).border(1.dp, Lfg.Border, strip)
                .padding(start = 18.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(words, color = Lfg.Text, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            // For touch alone: a press of the pad must not land on it.
            LfgButton("Stop", onStop, compact = true, modifier = Modifier.focusProperties { canFocus = false })
        }
    }
}
