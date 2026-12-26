// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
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
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.core.ReadingGoals

enum class Page {
    STORAGE, HELP, DIALOGUE, HOME, LINES, LINE,
    RECAP, ASK, STATS, GAME_STATS, GOALS, SETTINGS, APPEARANCE, TRANSLATION,
    BACKUP, DICTIONARIES, SOURCES, ANKI, ANKI_FIELDS, CONTROLS, RECOGNITION, GAMES, GAME_NAMES,
    CHARACTER_NAMES, VN_SEARCH, MEDIA, APPS, PRACTICE, BOX_DRAW, WHEEL, WHEEL_EDIT, SEARCH, LANGUAGE, PROFILES,
    DEVICE_CHECK, DEVICE_CHECK_STEP, MICHI,
}

/** The scrolling of the [Page] this is on, which says how much of the page can be seen at once. */
internal val LocalPageScroll = compositionLocalOf<ScrollState?> { null }

@Composable
internal fun Page(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().padScroll(scroll)) {
        PageHeader(title) {
            actions()
            LfgButton("Back", onBack)
        }
        HorizontalDivider(color = Lfg.Border)
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).firstFocus().padding(top = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            CompositionLocalProvider(LocalPageScroll provides scroll) { content() }
        }
    }
}

/**
 * A row of the app: a name, a short line of detail, and whatever it does on the
 * right. In a [Group] it is one row of the group's box; alone, a box of its own.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun Card(name: String, detail: String = "", onClick: (() -> Unit)? = null, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    val inGroup = LocalInGroup.current
    val shape = if (inGroup) RoundedCornerShape(0.dp) else RoundedCornerShape(18.dp)
    Box(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.focusRing(shape, inside = inGroup) else Modifier)
            .then(if (inGroup) Modifier.background(Lfg.Surface) else Modifier.clip(shape).background(Lfg.Surface).border(1.dp, Lfg.Border, shape))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        RowOrStack(
            texts = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(name, color = Lfg.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    if (detail.isNotEmpty()) Text(detail, color = Lfg.Dim, fontSize = 13.sp, lineHeight = 18.sp)
                }
            },
            trailing = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) { trailing() }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** A choice between a few named options, in a row: the current one is filled. */
@Composable
internal fun Choice(options: List<Pair<String, String>>, current: String, enabled: Boolean = true, onPick: (String) -> Unit) =
    Segmented(options, current, enabled, onPick = onPick)

@Composable
internal fun OnOff(on: Boolean, enabled: Boolean = true, label: String? = null, onChange: (Boolean) -> Unit) = Toggle(on, enabled, label) { onChange(it) }

/**
 * A setting typed in: its name and a few words over the field, and under it the [problem] with what was typed.
 * [example] shows while the field is empty.
 */
@Composable
internal fun SettingText(
    name: String,
    detail: String,
    value: String,
    secret: Boolean = false,
    problem: String? = null,
    example: String = "",
    keyboard: KeyboardType = KeyboardType.Unspecified,
    onChange: (String) -> Unit,
) {
    val inGroup = LocalInGroup.current
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.fillMaxWidth().then(if (inGroup) Modifier.background(Lfg.Surface) else Modifier.clip(shape).background(Lfg.Surface).border(1.dp, Lfg.Border, shape))
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(name, color = Lfg.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (detail.isNotEmpty()) Text(detail, color = Lfg.Dim, fontSize = 13.sp, lineHeight = 18.sp)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            // A key is a password to the keyboard too: it then neither suggests it nor learns it.
            keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false) else KeyboardOptions.Default.copy(keyboardType = keyboard),
            textStyle = TextStyle(color = Lfg.Text, fontSize = 16.sp),
            cursorBrush = SolidColor(Lfg.Accent),
            decorationBox = { field ->
                Box {
                    if (value.isEmpty() && example.isNotEmpty()) Text(example, color = Lfg.Dim, fontSize = 16.sp, maxLines = 1)
                    field()
                }
            },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).padField(RoundedCornerShape(12.dp), singleLine = true).clip(RoundedCornerShape(12.dp))
                .background(Lfg.Sunken).border(1.dp, if (problem == null) Lfg.Border else Lfg.Warn, RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 13.dp)
                .semantics { contentDescription = name },
        )
        if (problem != null) Text(problem, color = Lfg.Warn, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

/** − and + through [steps], the current value between them. Both stay enabled, so the pad never loses its place at an end. */
@Composable
internal fun Stepper(label: String, value: Int, steps: List<Int>, enabled: Boolean = true, onPick: (Int) -> Unit) = StepperPill(
    label,
    onLess = { onPick(ReadingGoals.step(steps, value, up = false)) },
    onMore = { onPick(ReadingGoals.step(steps, value, up = true)) },
    enabled = enabled,
)

fun shortcutLabel(prefs: Prefs) = io.github.beesan.lfg.core.Shortcut.label(prefs.shortcut)

internal fun duration(seconds: Double): String {
    val minutes = (seconds / 60).toLong()
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
}

/** "23 h 40 min" as numbers and their units. */
internal fun durationParts(seconds: Double): List<Pair<String, String>> {
    val minutes = (seconds / 60).toLong()
    return if (minutes >= 60) listOf("${minutes / 60}" to "h", "${minutes % 60}" to "min") else listOf("$minutes" to "min")
}

/** The page last opened from Settings, where the pad's focus goes back to. */
private var lastSetting: Page? = null

@Composable
fun SettingsScreen(japanese: Boolean = true, onOpen: (Page) -> Unit, onBack: () -> Unit) = Page("Settings", onBack) {
    val back = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    LaunchedEffect(Unit) {
        if (input.inputMode == InputMode.Keyboard && lastSetting != null) runCatching { back.requestFocus() }
    }
    var query by rememberSaveable { mutableStateOf("") }
    SettingsSearchField(query, { query = it })
    // Something typed: the settings it finds, in place of the pages.
    if (query.isNotBlank()) {
        val hits = SettingsIndex.search(query).filter { japanese || it.page != Page.CHARACTER_NAMES }
        SettingsSearchResults(hits) {
            lastSetting = it
            onOpen(it)
        }
        return@Page
    }
    @Composable
    fun GroupOf(group: SettingsGroup) {
        val visible = group.entries.filter { japanese || it.page != Page.CHARACTER_NAMES }
        if (visible.isEmpty()) return
        Group(group.title) {
            for (entry in visible) {
                SettingsEntryRow(entry, group.tone(), if (entry.page == lastSetting) Modifier.focusRequester(back) else Modifier) {
                    lastSetting = entry.page
                    onOpen(entry.page)
                }
            }
        }
    }
    // Wide, as on a handheld's top screen, the groups go in two columns.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= NARROW) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(22.dp)) { SETTINGS_GROUPS.take(2).forEach { GroupOf(it) } }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(22.dp)) { SETTINGS_GROUPS.drop(2).forEach { GroupOf(it) } }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(22.dp)) { SETTINGS_GROUPS.forEach { GroupOf(it) } }
        }
    }
}
