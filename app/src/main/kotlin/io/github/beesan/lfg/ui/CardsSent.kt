// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/** How long the notice stays, unless Android is told to give more time to read. */
private const val SHOWN_MS = 6_000L

/** How a notice over LFG's pages looks. */
@Composable
internal fun Modifier.notice(): Modifier {
    val shape = RoundedCornerShape(14.dp)
    return background(Lfg.Surface, shape).border(1.dp, Lfg.BorderStrong, shape)
}

/**
 * "3 cards sent to Anki": cards that waited for AnkiDroid have gone. It lies
 * over the bottom of whichever page of LFG is open and goes by itself, or at a
 * touch. Part of LFG's own window, so never over a game; what was sent while
 * LFG was out of sight is said when it is next opened. The pad passes it by.
 */
@Composable
internal fun CardsSent(count: Int, onSeen: (Int) -> Unit, modifier: Modifier = Modifier) {
    if (count == 0) return
    val seen by rememberUpdatedState(onSeen)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val time = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(SHOWN_MS, containsText = true) ?: SHOWN_MS
    LaunchedEffect(count) {
        // Left before the time was up, it starts again when LFG is back in sight.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            delay(time)
            seen(count)
        }
    }
    Row(
        modifier.notice()
            .pointerInput(count) { detectTapGestures { seen(count) } }
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        StrokeIcon("M5 12.5l4.5 4.5L19 7.5", Lfg.Ok, 20.dp)
        Text(if (count == 1) "1 card sent to Anki" else "$count cards sent to Anki", color = Lfg.Text, fontSize = 15.sp)
    }
}
