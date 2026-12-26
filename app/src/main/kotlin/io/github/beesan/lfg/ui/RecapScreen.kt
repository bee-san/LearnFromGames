// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.produceState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.Image
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beesan.lfg.ask.Recapper
import io.github.beesan.lfg.data.Game
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The story so far in the game read last, from only what has been read: its
 * arcs, newest first, the last session, and moments to look back at, each
 * with its line's picture.
 */
@Composable
fun RecapScreen(
    state: MainViewModel.RecapState,
    games: List<Game>,
    hasKey: Boolean,
    onWrite: () -> Unit,
    onAsk: (String) -> Unit,
    onClearTalk: () -> Unit,
    askNow: Boolean = false,
    onKey: () -> Unit,
    onBack: () -> Unit,
) {
    val time = remember { SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()) }
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().padScroll(scroll)) {
        PageHeader("Recap") {
            if (hasKey) LfgButton(if (state.busy) "Writing…" else if (state.recap == null) "Write" else "Write again", onWrite, enabled = !state.busy && state.gameId != null)
            LfgButton("Back", onBack)
        }
        HorizontalDivider(color = Lfg.Border)
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).firstFocus().padding(top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val game = games.firstOrNull { it.id == state.gameId }
            if (game == null) Text("Nothing has been read yet. Play a game, then come back for its recap.", color = Lfg.Dim, fontSize = 15.sp)
            else {
                Text(game.title, color = Lfg.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("Based only on what you've read so far, so nothing ahead is spoiled.", color = Lfg.Dim, fontSize = 14.sp)
            }
            if (!hasKey) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Recaps use the model in Settings › Translation, with your OpenRouter key.", color = Lfg.Dim, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    LfgButton("Add key…", onKey, primary = true)
                }
            }
            if (state.busy) Text("Writing the recap…", color = Lfg.Dim, fontSize = 15.sp)
            state.error?.let { Text(it, color = Lfg.Warn, fontSize = 14.sp) }
            val recap = state.recap
            if (recap != null) {
                Heading("The story so far")
                // Newest first: where the story is now is what a returning player wants.
                for (arc in recap.arcs.asReversed()) {
                    val shape = RoundedCornerShape(8.dp)
                    Row(
                        Modifier.fillMaxWidth().clip(shape).background(Lfg.Surface).border(1.dp, Lfg.Border, shape).padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Column(Modifier.width(168.dp)) {
                            Text(arc.title, color = Lfg.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            val span = if (arc.from == arc.to || arc.to.isBlank()) arc.from else "${arc.from} – ${arc.to}"
                            if (span.isNotBlank()) Text(span, color = Lfg.Dim, fontSize = 13.sp)
                        }
                        Text(arc.summary, color = Lfg.Text, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.weight(1f))
                    }
                }

                if (recap.last.isNotBlank()) {
                    Heading("Last time")
                    Text(recap.last, color = Lfg.Text, fontSize = 16.sp, lineHeight = 25.sp)
                }

                if (recap.moments.isNotEmpty()) {
                    Heading("Moments")
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (moment in recap.moments.take(4)) {
                            val shape = RoundedCornerShape(8.dp)
                            Column(
                                Modifier.weight(1f).clip(shape).background(Lfg.Surface).border(1.dp, Lfg.Border, shape).padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                moment.picture?.let { Picture(it, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(5.dp))) }
                                Text(moment.text, color = Lfg.Text, fontSize = 14.sp, lineHeight = 20.sp)
                                Text(moment.caption, color = Lfg.Dim, fontSize = 13.sp)
                            }
                        }
                        repeat(4 - recap.moments.take(4).size) { Column(Modifier.weight(1f)) {} }
                    }
                }

                val lineCountText = if (state.lineCount == 1) "1 line" else "%,d lines".format(state.lineCount)
                Text(
                    "Written by ${state.model} from $lineCountText, ${time.format(Date(state.writtenAt))}",
                    color = Lfg.Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp),
                )
            } else if (!state.currentRecap.isNullOrBlank()) {
                Heading("This scene")
                Text(state.currentRecap, color = Lfg.Text, fontSize = 16.sp, lineHeight = 25.sp)
            }

            // Opened from over a game to ask, the box is there even before a recap is written: the question needs none.
            if (hasKey && game != null && (askNow || recap != null || !state.currentRecap.isNullOrBlank() || state.talk.turns.isNotEmpty())) {
                HorizontalDivider(color = Lfg.Border, modifier = Modifier.padding(top = 8.dp))
                RecapTalk(state, onAsk, onClearTalk, askNow)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecapTalk(state: MainViewModel.RecapState, onAsk: (String) -> Unit, onClearTalk: () -> Unit, askNow: Boolean) {
    val talk = state.talk
    val waiting = state.asking != null && state.askError == null
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Ask about this recap", color = Lfg.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (talk.turns.isNotEmpty()) LfgButton("Clear chat", onClearTalk, enabled = !waiting)
    }
    val ui = TalkUi(
        turns = talk.turns,
        asking = state.asking,
        error = state.askError,
        answering = state.answering?.takeIf { waiting },
        suggestions = if (waiting || talk.full) emptyList() else talk.suggestions,
        full = talk.full,
        fullMessage = "You've reached the ${Recapper.MAX_QUESTIONS}-question limit for this recap. Clear the chat to start over.",
    )
    if (ui.turns.isNotEmpty() || ui.asking != null || ui.full) TalkTurns(ui)
    if (!talk.full) {
        TalkChips(ui.suggestions, !waiting, onAsk)
        var question by rememberSaveable(state.gameId) { mutableStateOf("") }
        LaunchedEffect(talk.turns.size) { if (talk.turns.lastOrNull()?.question == question.trim()) question = "" }
        val send = { if (!waiting && question.isNotBlank()) onAsk(question) }
        val focus = remember { FocusRequester() }
        val inSight = remember { BringIntoViewRequester() }
        LaunchedEffect(askNow) {
            if (askNow) {
                inSight.bringIntoView()
                runCatching { focus.requestFocus() }
            }
        }
        val said = talk.turns.size to state.asking
        var seen by remember(state.gameId) { mutableStateOf(said) }
        LaunchedEffect(said) {
            if (said != seen) inSight.bringIntoView()
            seen = said
        }
        Row(Modifier.bringIntoViewRequester(inSight), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicTextField(
                value = question,
                onValueChange = { question = it.take(Recapper.QUESTION_LENGTH) },
                textStyle = TextStyle(color = Lfg.Text, fontSize = 16.sp, lineHeight = 24.sp),
                cursorBrush = SolidColor(Lfg.Accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                decorationBox = { field ->
                    if (question.isEmpty()) Text("Ask about something in the recap…", color = Lfg.Dim, fontSize = 16.sp)
                    field()
                },
                modifier = Modifier.weight(1f).focusRequester(focus).padField(RoundedCornerShape(6.dp), singleLine = true).clip(RoundedCornerShape(6.dp)).background(Lfg.Sunken)
                    .border(1.dp, Lfg.BorderStrong, RoundedCornerShape(6.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
            )
            LfgButton("Ask", send, primary = true, enabled = !waiting && question.isNotBlank())
        }
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, color = Lfg.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))

/** A picture as read from [path] at [width]: [bitmap] is null when the file is gone. */
private class DecodedPicture(val path: String, val width: Int, val bitmap: ImageBitmap?)

/**
 * A picture from a file, decoded near the size it shows at, off the main thread: a recap shows several at once. It keeps its room until it is in, and is nothing when the file is gone.
 */
@Composable
fun Picture(path: String, modifier: Modifier = Modifier, width: Int = 960) {
    val decoded by produceState<DecodedPicture?>(null, path, width) {
        value = DecodedPicture(path, width, withContext(Dispatchers.IO) { decodeSmall(path, width)?.asImageBitmap() })
    }
    // A picture read before is not shown in this one's place: until this one is in, its room is empty.
    val shown = decoded?.takeIf { it.path == path && it.width == width }
    if (shown == null) {
        Box(modifier)
        return
    }
    shown.bitmap?.let { Image(it, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop) }
}

private fun decodeSmall(path: String, width: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= width) sample *= 2
    return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}
