// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.beesan.lfg.App
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.core.EntryLook
import io.github.beesan.lfg.core.EntryStyle
import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.dict.Frequency
import io.github.beesan.lfg.dict.FrequencyValue
import io.github.beesan.lfg.dict.Glossary
import io.github.beesan.lfg.dict.Pitch
import io.github.beesan.lfg.dict.PitchValue
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

private val sheets = ConcurrentHashMap<EntryLook, String>()

/** A look's stylesheet, read from the app's files once. */
internal fun Context.lookCss(look: EntryLook): String = if (look == EntryLook.CARDS) "" else sheets.getOrPut(look) {
    EntryHtml.lookCss(assets.open("looks/${look.id}.css").use { it.readBytes().decodeToString() })
}

/** How entries are drawn with these settings, in an app of the colours [app]. */
internal fun Context.entryStyle(prefs: Prefs, app: Palette): EntryStyle = EntryStyle.of(prefs.entryLook, prefs.colours, app, strong = highContrast())

/**
 * Whether Android is asked for text of high contrast: "High contrast text" in its accessibility settings, or from
 * Android 14 a contrast above the usual. The setting has no public name before Android 16, and may not be there.
 */
internal fun Context.highContrast(): Boolean {
    val text = runCatching { android.provider.Settings.Secure.getInt(contentResolver, "high_text_contrast_enabled", 0) == 1 }.getOrDefault(false)
    return text || Build.VERSION.SDK_INT >= 34 && (getSystemService(UiModeManager::class.java)?.contrast ?: 0f) >= 0.5f
}

/** How the entries of the app's own pages are drawn. */
@Composable
internal fun entryStyle(): EntryStyle {
    val context = LocalContext.current
    val prefs by (context.applicationContext as App).settings.prefs.collectAsState()
    return context.entryStyle(prefs, Lfg.palette)
}

/** What the preview shows: two dictionaries, one with several senses, and everything else an entry can have. */
private val SAMPLE = Entry(
    matched = "灯台", expression = "灯台", reading = "とうだい",
    pitches = listOf(Pitch("", listOf(PitchValue(0)))),
    frequencies = listOf(Frequency("JPDB", listOf(FrequencyValue(8421)))),
    glossaries = listOf(
        Glossary("English", """["lighthouse"]""", definitionTags = "n"),
        Glossary("English", """["old-fashioned oil lamp stand"]""", definitionTags = "n"),
        Glossary("国語", """["岬や港に立ち、夜、光で船に位置を知らせる塔。"]"""),
    ),
)

/** An entry that is only looked at: touches go to the page under it, and a screen reader hears what the look is instead. */
private class EntryPreview(context: Context) : FrameLayout(context) {
    // With a handler for its links, the page is the list the popup shows, with its buttons; nothing reaches the handler.
    val entry = EntryWebView(context, { _, _ -> null }) { _, _ -> }.apply { settings.textZoom = 112 }

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(entry)
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = true

    fun show(style: EntryStyle) = entry.showList(listOf(SAMPLE), emptyList(), listOf("add"), 0, null, style)
}

/**
 * The look of dictionary entries: an entry drawn in one look, and the looks to
 * pick from under it. The one the pad is on is drawn before it is picked;
 * a touch picks.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EntryLookPicker(prefs: Prefs, onPick: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val inSight = remember { BringIntoViewRequester() }
    var reached by remember { mutableStateOf<String?>(null) }
    val shown = reached ?: prefs.entryLook
    val style = EntryStyle.of(shown, prefs.colours, Lfg.palette, strong = context.highContrast())
    // Half of what can be seen of the page, so that the entry and all the names fit on a handheld's small screen too.
    val density = LocalDensity.current
    val seen = LocalPageScroll.current?.viewportSize ?: 0
    val height = with(density) { (seen / 2).toDp() }.coerceIn(120.dp, 230.dp)
    var size by remember { mutableStateOf(IntSize.Zero) }
    val margin = with(density) { 12.dp.toPx() }
    // The entry comes into sight with the names; where they do not fit together (large text), as much of it as there is room for.
    fun show() = scope.launch {
        val bottom = size.height + margin
        inSight.bringIntoView(Rect(0f, (bottom - seen).coerceAtLeast(-margin), size.width.toFloat(), bottom))
    }
    val shape = RoundedCornerShape(style.look.corner.dp)
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(inSight).onSizeChanged { size = it }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Said on a box round the view: a view hidden from a screen reader takes its own description with it.
        Box(Modifier.semantics { contentDescription = "${style.look.label}: ${style.look.about}" }) {
            AndroidView(
                factory = { EntryPreview(it) },
                update = { it.show(style) },
                onRelease = { it.entry.destroy() },
                modifier = Modifier.fillMaxWidth().height(height).clip(shape).border(1.dp, Lfg.BorderStrong, shape),
            )
        }
        Segmented(
            listOf(EntryLook.MATCH to "Match colours") + EntryLook.entries.map { it.id to it.label },
            current = EntryLook.named(prefs.entryLook)?.id ?: EntryLook.MATCH,
            onFocus = { value ->
                reached = value
                if (value != null) show()
            },
        ) { value ->
            // Touched after the pad was used, the pad's place is no longer what is looked at.
            reached = null
            onPick(value)
            show()
        }
    }
}
