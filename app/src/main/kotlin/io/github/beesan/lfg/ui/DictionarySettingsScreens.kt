// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beesan.lfg.core.Language
import io.github.beesan.lfg.dict.DictState
import io.github.beesan.lfg.anki.DictionaryKind
import io.github.beesan.lfg.dict.DictionaryRepository
import io.github.beesan.lfg.dict.DictionarySource
import io.github.beesan.lfg.dict.WordAudio
import io.github.beesan.lfg.ocr.ModelState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DictionariesScreen(
    state: DictState,
    fetching: DictState?,
    busy: DictionariesState,
    onAdd: () -> Unit,
    onMove: (String, Boolean) -> Unit,
    onRemove: (String) -> Unit,
    onSources: () -> Unit,
    /** Removes a visual novel's character names, by its VNDB ID. */
    onRemoveNames: (String) -> Unit,
    wordAudio: WordAudio.Info?,
    onAddAudio: () -> Unit,
    onRemoveAudio: () -> Unit,
    /** The starter dictionaries not installed, by name, and the button that fetches them. */
    starterMissing: List<String>,
    starterMegabytes: Long? = null,
    /** Only Japanese has kanji to choose a dictionary for. */
    japanese: Boolean = true,
    onStarter: () -> Unit,
    /** Whether dictionaries are brought up to date by themselves, when they were last asked about (0 for never), and "Check now". */
    updates: Boolean,
    onUpdates: (Boolean) -> Unit,
    updatesCheckedAt: Long,
    onCheckUpdates: () -> Unit,
    /** The title of the dictionary a tapped kanji is looked up in, as Settings holds it (empty for Bee's), and the choice of another. */
    kanjiDictionary: String,
    onKanjiDictionary: (String) -> Unit,
    /** What each dictionary is on cards, by title, and the choice of another: tapped, it goes to the next. */
    kindOf: (String) -> DictionaryKind = { DictionaryKind.NONE },
    onKind: (String, DictionaryKind) -> Unit = { _, _ -> },
    onBack: () -> Unit,
) = Page("Dictionaries", onBack, actions = { LfgButton(if (busy.busy) "Adding…" else "Add dictionary…", onAdd, primary = true, enabled = !busy.busy) }) {
    val date = remember { SimpleDateFormat("d MMM yyyy", Locale.getDefault()) }
    busy.error?.let { Hint(it, Lfg.Error) }
    busy.progress?.let { Hint(it) }
    // The rest of the starter set, arriving after the first.
    when (fetching) {
        is DictState.Downloading -> Hint(
            "Downloading ${fetching.name}… " + if (fetching.total > 0) "${fetching.bytes * 100 / fetching.total}%" else "${fetching.bytes / (1024 * 1024)} MB",
        )
        is DictState.Installing -> Hint("Installing ${fetching.name}…")
        else -> {}
    }
    val all = (state as? DictState.Ready)?.dictionaries ?: emptyList()
    val list = all.filter { it.vndb == null }
    val names = all.filter { it.vndb != null }
    var removingDict by rememberSaveable { mutableStateOf<String?>(null) }
    var removingNames by rememberSaveable { mutableStateOf<String?>(null) }
    if (starterMissing.isNotEmpty() && fetching == null) {
        Group("Get started") {
            Card("Starter set", "Missing: " + starterMissing.joinToString(", ") + (starterMegabytes?.let { " · about ${maxOf(it, 1)} MB" } ?: "")) {
                LfgButton("Download", onStarter, primary = true, enabled = !busy.busy)
            }
        }
    }
    Group("Lookup order") {
        if (list.isEmpty()) Card("No dictionary yet", "Add one, or download the starter set")
        list.forEachIndexed { i, d ->
            if (removingDict == d.title) {
                Card("Remove ${d.title}?", "Takes this dictionary off this device") {
                    LfgButton("Remove", {
                        removingDict = null
                        onRemove(d.title)
                    })
                    LfgButton("Keep", { removingDict = null }, primary = true)
                }
            } else {
                Card(d.title, listOf(d.summary, date.format(Date(d.installedAt))).filter { it.isNotEmpty() }.joinToString(" · ")) {
                    if (d.terms > 0) {
                        val kind = kindOf(d.title)
                        LfgButton(kind.label, { onKind(d.title, DictionaryKind.entries[(kind.ordinal + 1) % DictionaryKind.entries.size]) })
                    }
                    if (i > 0) LfgButton("▲", { onMove(d.title, true) }, modifier = Modifier.semantics { contentDescription = "Move up" })
                    if (i < list.size - 1) LfgButton("▼", { onMove(d.title, false) }, modifier = Modifier.semantics { contentDescription = "Move down" })
                    LfgButton("Remove", {
                        removingNames = null
                        removingDict = d.title
                    })
                }
            }
        }
    }
    if (list.any { it.terms > 0 }) Hint("On a card, the first monolingual and bilingual dictionary with the word make the main definition. Names go last, apart")
    Group("Options") {
        val kanjiChoices = if (japanese) list.filter { it.terms > 0 } else emptyList()
        if (kanjiChoices.isNotEmpty()) {
            val kanji = DictionaryRepository.kanjiDictionary(kanjiChoices, kanjiDictionary)
            Card("Kanji", if (kanji == null) "Bee's kanji dictionary isn't installed: all are used" else "Tap a kanji for its entry here") {
                Choice(kanjiChoices.map { it.title to it.title }, kanji?.title ?: "") { title ->
                    onKanjiDictionary(if (DictionaryRepository.DEFAULT_KANJI.title.matches(title)) "" else title)
                }
            }
        }
        if (list.isNotEmpty()) {
            Card(
                "Updates",
                (if (updates) "Daily · " else "") + if (updatesCheckedAt > 0) "Checked ${date.format(Date(updatesCheckedAt))}" else "Not checked yet",
            ) {
                Choice(listOf("on" to "Automatic", "off" to "Off"), if (updates) "on" else "off") { onUpdates(it == "on") }
                LfgButton("Check now", onCheckUpdates, enabled = !busy.busy && fetching == null)
            }
        }
        if (wordAudio == null) {
            Card("Word audio", "android.db from Local Audio Server") { LfgButton("Add…", onAddAudio, enabled = !busy.busy) }
        } else {
            Card("Word audio", wordAudio.summary) {
                LfgButton("Replace…", onAddAudio, enabled = !busy.busy)
                LfgButton("Remove", onRemoveAudio, enabled = !busy.busy)
            }
        }
        Card("Sources", "Each dictionary's credits", onClick = onSources)
    }
    if (names.isNotEmpty()) {
        Group("Character names") {
            for (d in names) {
                val id = d.vndb
                if (id != null && removingNames == id) {
                    Card("Remove ${d.title}?", "Marks its games as non-visual novels") {
                        LfgButton("Remove", {
                            removingNames = null
                            onRemoveNames(id)
                        })
                        LfgButton("Keep", { removingNames = null }, primary = true)
                    }
                } else {
                    Card(d.title, listOf(d.summary, date.format(Date(d.installedAt))).filter { it.isNotEmpty() }.joinToString(" · ")) {
                        LfgButton("Remove", {
                            removingDict = null
                            removingNames = id
                        })
                    }
                }
            }
        }
        Hint("Removing a cast marks its games as non-visual novels.")
    }
}

/** Each dictionary's own attribution, on a screen of its own as JMdict's licence asks. */
@Composable
fun SourcesScreen(sources: List<DictionarySource>, onBack: () -> Unit) = Page("Sources", onBack) {
    for (s in sources) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(s.title, color = Lfg.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            listOf(s.author, s.url, s.revision).filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }
                ?.let { Text(it.joinToString(" · "), color = Lfg.Dim, fontSize = 13.sp) }
            if (s.description.isNotBlank()) Text(s.description, color = Lfg.Text, fontSize = 14.sp)
            Text(s.attribution.ifBlank { "This dictionary states no attribution." }, color = Lfg.Text, fontSize = 14.sp, lineHeight = 20.sp)
        }
        HorizontalDivider(color = Lfg.Border)
    }
    Text("Text recognition", color = Lfg.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    Text(
        "VOCR (bee-san/vita-vn-ocr) notices new text. Its code is GPL-3.0-or-later; its weights ship with this app for " +
            "non-commercial use only. ScreenAI reads the text: screenai_ocr (AuroraWright, MPL-2.0) running the model files Google publishes for Chromium, " +
            "which are downloaded to this device and are not part of this app.",
        color = Lfg.Text, fontSize = 14.sp, lineHeight = 20.sp,
    )
    Text("Dictionary engine: hoshidicts (GPL-3.0). Cards: AnkiDroid's API.", color = Lfg.Text, fontSize = 14.sp)
}

/**
 * The language being learnt. Changing it changes what the reader reads lines as, whose rules a lookup
 * takes words apart by, and which dictionaries are looked up in: each language keeps its own, and
 * one picked for the first time has its dictionary fetched.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LanguageScreen(
    learning: Language,
    dictionary: DictState,
    fetching: DictState?,
    reader: ModelState,
    onPick: (Language) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) = Page("Language", onBack) {
    Group("Learning") {
        Plain {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Language.entries.forEach { language -> LanguageChip(language.title, language.ownName, language == learning) { onPick(language) } }
            }
        }
    }
    val state = fetching ?: dictionary
    Group("Dictionaries") {
        Card(
            "${learning.title} dictionaries",
            when (state) {
                is DictState.Ready -> state.dictionaries.count { it.vndb == null }.let { if (it == 1) "1 installed" else "$it installed" }
                is DictState.Downloading -> "Downloading… ${if (state.total > 0) state.bytes * 100 / state.total else 0}%"
                is DictState.Installing -> "Setting up…"
                is DictState.Failed -> state.reason
                DictState.Missing -> "Waiting for internet…"
            },
        ) {
            if (state is DictState.Failed) LfgButton("Try again", onRetry)
        }
    }
    if (reader !is ModelState.Ready) Hint("The text reader is still downloading")
}
