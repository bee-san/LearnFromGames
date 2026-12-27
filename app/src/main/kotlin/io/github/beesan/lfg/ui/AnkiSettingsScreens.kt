// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.anki.AnkiModel
import io.github.beesan.lfg.anki.AnkiStatus
import io.github.beesan.lfg.anki.AnkiTarget
import io.github.beesan.lfg.anki.Family
import io.github.beesan.lfg.anki.NoteTypes
import io.github.beesan.lfg.anki.Slot

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnkiScreen(
    setup: SetupState,
    options: MainViewModel.AnkiOptions,
    prefs: Prefs,
    onChange: ((Prefs) -> Prefs) -> Unit,
    knownWords: io.github.beesan.lfg.KnownWords,
    onLoadOptions: () -> Unit,
    onChooseModel: (AnkiModel) -> Unit,
    onChooseDeck: (Long, String) -> Unit,
    onEditFields: () -> Unit,
    onFindAgain: () -> Unit,
    onConnect: () -> Unit,
    onBack: () -> Unit,
) = Page("Anki", onBack) {
    LaunchedEffect(setup.anki) { if (setup.anki == AnkiStatus.READY) onLoadOptions() }
    var pickingModel by rememberSaveable { mutableStateOf(false) }
    var pickingDeck by rememberSaveable { mutableStateOf(false) }
    Group("AnkiDroid") {
        when {
            setup.anki == AnkiStatus.NOT_INSTALLED -> Card("AnkiDroid", "Not installed · cards wait here")
            setup.anki == AnkiStatus.NEEDS_PERMISSION -> Card("AnkiDroid", "Not connected") { LfgButton("Connect", onConnect, primary = true) }
            else -> {
                val t = setup.ankiTarget
                val modelDetail = when {
                    t == null -> "Not chosen yet"
                    t.family == Family.CUSTOM -> "${t.modelName} · custom"
                    t.mapping.isNotEmpty() -> "${t.modelName} · custom fields"
                    else -> t.modelName
                }
                Card("Note type", modelDetail) {
                    LfgButton(
                        if (pickingModel) "Done" else "Change",
                        {
                            pickingModel = !pickingModel
                            if (pickingModel) {
                                pickingDeck = false
                                onLoadOptions()
                            }
                        },
                        enabled = !options.loading || options.models.isNotEmpty(),
                    )
                }
                if (pickingModel) {
                    Plain {
                        if (options.loading && options.models.isEmpty()) {
                            Text("Loading note types…", color = Lfg.Dim, fontSize = 14.sp)
                        } else if (options.models.isEmpty()) {
                            Text("No note types found in AnkiDroid.", color = Lfg.Dim, fontSize = 14.sp)
                        } else {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                options.models.forEach { m ->
                                    LfgButton(
                                        "${m.name} (${m.fields.size})",
                                        {
                                            onChooseModel(m)
                                            pickingModel = false
                                        },
                                        primary = m.id == t?.modelId,
                                        compact = true,
                                    )
                                }
                            }
                        }
                    }
                }
                Card("Deck", t?.deckName ?: "Not chosen yet") {
                    LfgButton(
                        if (pickingDeck) "Done" else "Change",
                        {
                            pickingDeck = !pickingDeck
                            if (pickingDeck) {
                                pickingModel = false
                                onLoadOptions()
                            }
                        },
                        enabled = !options.loading || options.decks.isNotEmpty(),
                    )
                }
                if (pickingDeck) {
                    Plain {
                        if (options.loading && options.decks.isEmpty()) {
                            Text("Loading decks…", color = Lfg.Dim, fontSize = 14.sp)
                        } else if (options.decks.isEmpty()) {
                            Text("No decks found in AnkiDroid.", color = Lfg.Dim, fontSize = 14.sp)
                        } else {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                options.decks.forEach { (id, name) ->
                                    LfgButton(
                                        name,
                                        {
                                            onChooseDeck(id, name)
                                            pickingDeck = false
                                        },
                                        primary = id == t?.deckId,
                                        compact = true,
                                    )
                                }
                            }
                        }
                    }
                }
                if (t != null) {
                    val mapped = remember(t) { NoteTypes.effectiveMapping(t.family, t.fields, t.mapping) }
                    val summary = when {
                        Slot.EXPRESSION !in mapped -> "Word isn't mapped yet"
                        t.mapping.isEmpty() && t.family != Family.CUSTOM -> "${mapped.size} fields · default for ${t.modelName}"
                        else -> if (mapped.size == 1) "1 field mapped" else "${mapped.size} fields mapped"
                    }
                    Card("Field mapping", summary) {
                        LfgButton("Edit", onEditFields)
                    }
                }
                Card("Find automatically", "Kiku, Lapis or Senren, else LFG's own") {
                    LfgButton(
                        if (setup.ankiBusy) "Looking…" else "Find again",
                        {
                            pickingModel = false
                            pickingDeck = false
                            onFindAgain()
                        },
                        enabled = !setup.ankiBusy,
                    )
                }
            }
        }
    }
    setup.ankiError?.let { Hint(it, Lfg.Error) }
    if (setup.anki != AnkiStatus.NOT_INSTALLED && setup.anki != AnkiStatus.NEEDS_PERMISSION && setup.ankiNeverSynced) {
        Hint("Using AnkiWeb? Sync AnkiDroid once first.", Lfg.Warn)
    }
    KnownWordsGroup(prefs, onChange, knownWords, ankiConnected = setup.anki != AnkiStatus.NOT_INSTALLED && setup.anki != AnkiStatus.NEEDS_PERMISSION)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AnkiFieldsScreen(
    target: AnkiTarget?,
    onSetField: (Slot, String?) -> Unit,
    onReset: () -> Unit,
    onBack: () -> Unit,
    /** The dictionaries a field can be given, by title. */
    dictionaries: List<String> = emptyList(),
    onSetDictionary: (String, String?) -> Unit = { _, _ -> },
) = Page("Field mapping", onBack, actions = {
    if (target != null) LfgButton("Reset", onReset)
}) {
    if (target == null) {
        Hint("Choose a note type first.")
        return@Page
    }
    val mapped = remember(target) {
        if (target.mapping.isNotEmpty() || target.family == Family.CUSTOM) {
            NoteTypes.effectiveMapping(target.family, target.fields, target.mapping)
        } else {
            NoteTypes.effectiveMapping(target.family, target.fields, NoteTypes.defaultMapping(target.family, target.fields))
        }
    }
    Hint("Choose which ${target.modelName} field each part of a card goes into.")
    val wordField = mapped[Slot.EXPRESSION]
    if (wordField == null) {
        Hint("Map Word to a field so LFG can add cards.", Lfg.Warn)
    } else if (target.fields.isNotEmpty() && wordField != target.fields.first()) {
        Hint("Map Word to the first field (${target.fields.first()}), or LFG can't tell which words already have a card.", Lfg.Warn)
    }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    Group("Fields") {
        Slot.entries.forEach { slot ->
            val current = mapped[slot]
            val open = editing == slot.name
            Card(slot.label, slot.detail) {
                LfgButton(
                    current ?: "None",
                    { editing = if (open) null else slot.name },
                    primary = open,
                    compact = true,
                )
            }
            if (open) {
                Plain {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LfgButton(
                            "None",
                            {
                                onSetField(slot, null)
                                editing = null
                            },
                            primary = current == null,
                            compact = true,
                        )
                        target.fields.forEach { field ->
                            LfgButton(
                                field,
                                {
                                    onSetField(slot, field)
                                    editing = null
                                },
                                primary = current == field,
                                compact = true,
                            )
                        }
                    }
                }
            }
        }
    }
    if (dictionaries.isEmpty()) return@Page
    var givingTo by rememberSaveable { mutableStateOf<String?>(null) }
    Group("One dictionary in a field") {
        target.fields.forEach { field ->
            val current = target.dictionaryFields[field]
            val open = givingTo == field
            Card(field, if (current == null) "As mapped above" else "Only this dictionary") {
                LfgButton(current ?: "None", { givingTo = if (open) null else field }, primary = open, compact = true)
            }
            if (open) {
                Plain {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        (listOf<String?>(null) + dictionaries).forEach { title ->
                            LfgButton(
                                title ?: "None",
                                {
                                    onSetDictionary(field, title)
                                    givingTo = null
                                },
                                primary = current == title,
                                compact = true,
                            )
                        }
                    }
                }
            }
        }
    }
    Hint("A field given a dictionary holds its entry alone, or nothing when it has none.")
}
