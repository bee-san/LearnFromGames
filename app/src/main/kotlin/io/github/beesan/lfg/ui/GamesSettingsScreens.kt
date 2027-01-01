// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beesan.lfg.Prefs
import io.github.beesan.lfg.core.DialogueBox
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.dict.InstalledDictionary
import io.github.beesan.lfg.games.CocoonLog
import io.github.beesan.lfg.games.Eden
import io.github.beesan.lfg.games.Peanuts
import io.github.beesan.lfg.games.EsdeLog
import io.github.beesan.lfg.games.GameNameSources
import io.github.beesan.lfg.games.RetroArchHistory

@Composable
fun GamesScreen(
    games: List<Game>, ownPackage: String, onUpdate: (Game) -> Unit, onBack: () -> Unit,
    /** A two-screen handheld: only then is "Use one screen for this game" worth showing. */
    hasSecondScreen: Boolean = false,
    /** A game's box 1 (its dialogue box), extra boxes and choice box, by its id; its last picture, to show them on; and what draws and takes one away. */
    boxes: Map<String, DialogueBox> = emptyMap(), extraBoxes: Map<String, List<DialogueBox>> = emptyMap(),
    choiceBoxes: Map<String, DialogueBox> = emptyMap(),
    picture: suspend (gameId: String) -> String? = { null },
    onDrawBox: (Game, Int) -> Unit = { _, _ -> }, onRemoveBox: (Game, Int) -> Unit = { _, _ -> },
    onAlwaysBox: (Game, Int, Boolean) -> Unit = { _, _, _ -> },
    names: List<InstalledDictionary> = emptyList(),
    builds: Map<String, io.github.beesan.lfg.names.CharacterNames.Build> = emptyMap(),
    namesActions: NamesRowActions? = null,
    /** The profile a game changes to ([GameProfileRow]), under how it is read. */
    profileRow: @Composable (Game) -> Unit = {},
    /** The game's route guide ([GameGuideRow]), last. */
    guideRow: @Composable (Game) -> Unit = {},
) = Page("Games and apps", onBack) {
    val all = games.filter { it.packageName != ownPackage }
    if (all.isEmpty()) Hint("Nothing read yet · games appear here once played")
    val apps = all.filter { it.detected.isEmpty() }.associate { it.packageName to it.title }
    var query by rememberSaveable { mutableStateOf("") }
    if (all.size > 1) SettingsSearchField(query, { query = it }, placeholder = "Search games and apps")
    val words = query.trim()
    val list = if (words.isEmpty()) all else all.filter { game ->
        game.title.contains(words, ignoreCase = true) || game.packageName.contains(words, ignoreCase = true) ||
            apps[game.packageName]?.contains(words, ignoreCase = true) == true
    }
    if (all.isNotEmpty() && list.isEmpty()) Hint("Nothing by that name")
    for (game in list) {
        var title by remember(game.id) { mutableStateOf(game.title) }
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier.fillMaxWidth().clip(shape).background(Lfg.Surface).border(1.dp, Lfg.Border, shape).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BasicTextField(
                        value = title,
                        onValueChange = { title = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Lfg.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
                        cursorBrush = SolidColor(Lfg.Accent),
                        modifier = Modifier.weight(1f).padField(RoundedCornerShape(12.dp), singleLine = true).clip(RoundedCornerShape(12.dp)).background(Lfg.Sunken)
                            .border(1.dp, Lfg.Border, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 11.dp),
                    )
                    LfgButton("Rename", { onUpdate(game.copy(title = title.trim())) }, enabled = title.trim().isNotEmpty() && title.trim() != game.title)
                }
                Text(
                    if (game.detected.isEmpty()) game.packageName else "In ${apps[game.packageName] ?: game.packageName}",
                    color = Lfg.Dim, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            HorizontalDivider(color = Lfg.Border)
            if (game.detected.isEmpty()) {
                CardSection(
                    if (game.app) "Read this app" else "Read this game",
                    when (game.reading) {
                        Game.READ_ON_DEMAND -> "Only when you ask"
                        Game.READ_ON -> "Whenever it's open"
                        Game.READ_OFF -> "Never"
                        else -> "When fullscreen, or when you ask"
                    },
                ) {
                    Choice(
                        listOf(
                            "${Game.READ_AUTO}" to "Automatic", "${Game.READ_ON_DEMAND}" to "On demand",
                            "${Game.READ_ON}" to "Always", "${Game.READ_OFF}" to "Never",
                        ),
                        "${game.reading}",
                    ) { onUpdate(game.copy(reading = it.toInt(), welcomed = true)) }
                }
            } else {
                CardSection("Read this game") {
                    Choice(
                        listOf("${Game.READ_AUTO}" to "Automatic", "${Game.READ_OFF}" to "Never"),
                        if (game.reading == Game.READ_OFF) "${Game.READ_OFF}" else "${Game.READ_AUTO}",
                    ) { onUpdate(game.copy(reading = it.toInt(), welcomed = true)) }
                }
            }
            profileRow(game)
            // On a two-screen handheld, a game that uses both screens itself keeps them: LFG stays on the game's screen.
            if (hasSecondScreen && !game.app) {
                CardSection("Use one screen for this game", "The game keeps both screens · LFG's entry shows over the game") {
                    OnOff(game.oneScreen) { on -> onUpdate(game.copy(oneScreen = on)) }
                }
            }
            // An ordinary app is read when asked, a region at a time: only what is read by itself has boxes.
            if (!game.app) {
                HorizontalDivider(color = Lfg.Border)
                GameBoxes(game, boxes[game.id], extraBoxes[game.id].orEmpty(), choiceBoxes[game.id], picture, onDrawBox, onRemoveBox, onAlwaysBox)
            }
            // Ordinary apps have no cast to name.
            if (namesActions != null && !game.app) {
                HorizontalDivider(color = Lfg.Border)
                val vn = game.linkedVn
                GameNamesRow(game, vn?.let { id -> names.firstOrNull { it.vndb == id } }, vn?.let { builds[it] }, namesActions)
            }
            if (!game.app) guideRow(game)
        }
    }
}

/** Where the game inside an emulator gets its name: front-ends' logs, RetroArch's history, Eden, Peanuts Native, and Steam. */
@Composable
fun GameNamesScreen(
    prefs: Prefs,
    status: Map<String, String>,
    steamTest: String?,
    onCheck: () -> Unit,
    onChoose: (String) -> Unit,
    onForget: (String) -> Unit,
    onChange: ((Prefs) -> Prefs) -> Unit,
    onTestSteam: () -> Unit,
    onBack: () -> Unit,
) = Page("Game names", onBack) {
    LaunchedEffect(Unit) { onCheck() }
    Hint("Which game is running inside an emulator")
    val folders = listOf(
        Triple(CocoonLog.SOURCE, "Cocoon", "Folder with launch_debug.log"),
        Triple(EsdeLog.SOURCE, "ES-DE", "Folder with logs/es_log.txt"),
        Triple(RetroArchHistory.SOURCE, "RetroArch", "Folder with playlists"),
        Triple(Eden.SOURCE, "Eden", "Pick Eden in the side menu"),
        Triple(Peanuts.SOURCE, "Peanuts Native", Peanuts.FOLDER_HELP),
    )
    Group("Launchers") {
        for ((source, name, help) in folders) {
            val chosen = GameNameSources.folder(prefs, source).isNotEmpty()
            Card(name, if (chosen) status[source] ?: "Looking…" else help) {
                if (chosen) LfgButton("Forget", { onForget(source) })
                LfgButton(if (chosen) "Change…" else "Choose…", { onChoose(source) }, primary = !chosen)
            }
        }
    }
    Group("Steam") {
        SettingText("Steam profile", "SteamID64, profile link or name", prefs.steamAccount) { v ->
            onChange { it.copy(steamAccount = v.trim()) }
        }
        SettingText("Web API key", "steamcommunity.com/dev/apikey · only on this device", prefs.steamKey, secret = true) { v ->
            onChange { it.copy(steamKey = v.trim()) }
        }
        Plain {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LfgButton("Test Steam", onTestSteam, primary = true, enabled = prefs.steamKey.isNotBlank() && prefs.steamAccount.isNotBlank())
                steamTest?.let { Text(it, color = Lfg.Dim, fontSize = 14.sp, modifier = Modifier.weight(1f)) }
            }
        }
    }
    Hint("For DroidDeck, GameNative and Winlator · game details must be public")
}

/** Ordinary apps: how a reading is asked for, and what is kept from it. */
@Composable
fun AppsScreen(prefs: Prefs, onChange: ((Prefs) -> Prefs) -> Unit, onBack: () -> Unit) = Page("Other apps", onBack) {
    Hint("LFG reads an app only when you ask")
    Group("Ways to ask") {
        Plain {
            listOf(
                "Select text › LFG",
                "Quick Settings › Read screen or Read box",
                "The lookup shortcut",
                "The LFG button below",
            ).forEach { Text("•  $it", color = Lfg.Text, fontSize = 15.sp) }
        }
    }
    Group("Other apps") {
        Card("LFG button", "Tap: read · Hold: box · Drag: move") {
            OnOff(prefs.readButton) { v -> onChange { it.copy(readButton = v) } }
        }
        Card("Keep lines from apps", "Off keeps chats private · passwords never read") {
            OnOff(prefs.keepAppLines) { v -> onChange { it.copy(keepAppLines = v) } }
        }
        Card("Apps in reading time", "Count towards goals and widgets") {
            OnOff(prefs.appsInReadingTime) { v -> onChange { it.copy(appsInReadingTime = v) } }
        }
    }
    Hint("Cards from apps get no audio or moving picture")
}
