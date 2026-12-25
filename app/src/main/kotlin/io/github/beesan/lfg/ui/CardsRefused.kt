// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Words named in the notice; the rest are counted. */
private const val NAMED = 3

/** A card of a whole line has the line for its word. */
private const val WORD_LENGTH = 12

/** "AnkiDroid couldn't add 猫, 魚 and 2 more": the words of the cards it refused. */
internal fun refusedText(terms: List<String>): String {
    val named = terms.take(if (terms.size == NAMED + 1) NAMED - 1 else NAMED).map { if (it.length > WORD_LENGTH) it.take(WORD_LENGTH) + "…" else it }
    val more = terms.size - named.size
    val parts = if (more > 0) named + "$more more" else named
    return "AnkiDroid couldn't add " + if (parts.size < 2) parts.joinToString() else parts.dropLast(1).joinToString() + " and " + parts.last()
}

/**
 * Cards that waited for AnkiDroid and that it then refused. It looks like
 * [CardsSent], but stays until it is answered: the cards are lost otherwise.
 * So it lies below the page, not over it, and the pad reaches its buttons.
 */
@Composable
internal fun CardsRefused(terms: List<String>, onRetry: () -> Unit, onDiscard: () -> Unit, modifier: Modifier = Modifier) {
    if (terms.isEmpty()) return
    Column(
        modifier.widthIn(max = 480.dp).notice().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StrokeIcon("M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18M12 7.5v5.5M12 16.4v0.1", Lfg.Error, 20.dp)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(refusedText(terms), color = Lfg.Text, fontSize = 15.sp)
                Text("Check your note type in Settings › Anki, then try again.", color = Lfg.Dim, fontSize = 13.sp)
            }
        }
        Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LfgButton("Discard", onDiscard)
            LfgButton("Try again", onRetry, primary = true)
        }
    }
}
