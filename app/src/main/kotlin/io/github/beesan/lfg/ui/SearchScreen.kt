// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.lookup.LookupState

/**
 * A word looked up by typing it: what is typed is looked up from its first
 * character as it is written, and a tap on another character of it looks up
 * from there, as in a line.
 */
@Composable
fun SearchScreen(
    state: LookupState,
    styles: List<EntryHtml.Style>,
    media: (String, String) -> ByteArray?,
    onSearch: (String) -> Unit,
    onTap: (Int) -> Unit,
    onLink: (EntryLink, Int) -> Unit,
    onBack: () -> Unit,
    /** Counts each time Search is opened afresh (from the wheel): the field is emptied and takes the keyboard again. */
    fresh: Int = 0,
    /** The words last looked up here, newest first: listed under the field while it is empty. */
    history: List<String> = emptyList(),
    /** A word was looked up and found: it goes first in [history]. */
    onRemember: (String) -> Unit = {},
    onClearHistory: () -> Unit = {},
    /** The page opened: [history] is read again, for the language being learnt now. */
    onOpen: () -> Unit = {},
) {
    var typed by rememberSaveable(fresh) { mutableStateOf("") }
    val field = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val shape = RoundedCornerShape(6.dp)
    LaunchedEffect(fresh) {
        onOpen()
        runCatching { field.requestFocus() }
    }
    // What was found when the page is left counts as looked up; each letter typed on the way does not.
    val found by rememberUpdatedState(typed.takeIf { it.isNotBlank() && state.selected && state.entries.isNotEmpty() })
    DisposableEffect(Unit) { onDispose { found?.let(onRemember) } }
    Column(Modifier.fillMaxSize()) {
        PageHeader("Search") { LfgButton("Back", onBack) }
        HorizontalDivider(color = Lfg.Border)
        BasicTextField(
            value = typed,
            onValueChange = {
                typed = it
                onSearch(it)
            },
            singleLine = true,
            textStyle = TextStyle(color = Lfg.Text, fontSize = 20.sp),
            cursorBrush = SolidColor(Lfg.Accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                keyboard?.hide()
                found?.let(onRemember)
            }),
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).focusRequester(field).clip(shape).background(Lfg.Sunken).border(1.dp, Lfg.BorderStrong, shape)
                .padding(horizontal = 12.dp, vertical = 12.dp),
            decorationBox = { inner ->
                if (typed.isEmpty()) Text("Type a word…", color = Lfg.Dim, fontSize = 20.sp)
                inner()
            },
        )
        if (typed.isEmpty() && history.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Recent", color = Lfg.Dim, fontSize = 15.sp, modifier = Modifier.weight(1f))
                LfgButton("Clear", onClearHistory, compact = true)
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp)) {
                items(history, key = { it }) { word ->
                    Text(
                        word, color = Lfg.Text, fontSize = 18.sp, maxLines = 1,
                        modifier = Modifier.fillMaxWidth().clip(shape).focusRing(shape).clickable {
                            typed = word
                            onSearch(word)
                            onRemember(word)
                        }.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
            return@Column
        }
        val line = state.lines.firstOrNull()?.takeIf { typed.isNotBlank() } ?: return
        // More than one word typed: the others are tapped, as in a line.
        if (line.text.length > state.markEnd - state.spanStart || !state.selected) {
            TappableSentence(line.text, state.spanStart, if (state.selected) state.markEnd else 0, onTap, modifier = Modifier.padding(top = 10.dp))
        }
        when {
            state.selected && state.entries.isNotEmpty() -> EntryList(state, styles, media, onLink, Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp))
            else -> (state.message ?: "No entries found.").let { Text(it, color = Lfg.Dim, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp)) }
        }
    }
}
