// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beesan.lfg.core.GameWelcome
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.names.VnMatch
import io.github.beesan.lfg.names.VnResult

/** State rendered by [GameWelcomeScreen]. */
data class GameWelcomeUi(
    val game: Game,
    /** Emulator/host app label when [game] was detected inside an emulator, else null. */
    val hostLabel: String? = null,
    val steamCover: Bitmap? = null,
    val appIcon: Bitmap? = null,
    val japanese: Boolean = true,
    val usesController: Boolean = false,
    val step: Int = 1,
    val title: String = game.title,
    val searching: Boolean = false,
    val searched: Boolean = false,
    val lastQuery: String = "",
    val results: List<VnResult> = emptyList(),
    val match: VnMatch = VnMatch.None,
    val selectedVnId: String? = null,
    val builtIds: Set<String> = emptySet(),
    val error: String? = null,
    val saving: Boolean = false,
)

/**
 * First-time game screen shown over a game before LFG begins reading it:
 * 1) Ask whether to use LearnFromGames on this game or leave it alone.
 * 2) Confirm the game's name and check VNDB for its character dictionary.
 */
@Composable
fun GameWelcomeScreen(
    ui: GameWelcomeUi,
    onUseLfg: () -> Unit,
    onDeclineLfg: () -> Unit,
    onDismiss: () -> Unit,
    onBack: () -> Unit,
    onTitleChange: (String) -> Unit,
    onSearchVn: (String) -> Unit,
    onSelectVn: (String?) -> Unit,
    onConfirm: () -> Unit,
) {
    val cardShape = RoundedCornerShape(22.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.74f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { if (ui.step == 1 && !ui.saving) onDismiss() },
            )
            .safeDrawingPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .clip(cardShape)
                .background(Lfg.Bg)
                .border(1.dp, Lfg.BorderStrong, cardShape)
                // Absorb taps inside the card so they never hit the scrim.
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (ui.step == 1) {
                StepOne(ui, onUseLfg, onDeclineLfg)
            } else {
                StepTwo(ui, onBack, onTitleChange, onSearchVn, onSelectVn, onConfirm)
            }
        }
    }
}

@Composable
private fun StepOne(
    ui: GameWelcomeUi,
    onUseLfg: () -> Unit,
    onDeclineLfg: () -> Unit,
) {
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padScroll(scroll)
            .verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GameArtwork(ui.steamCover, ui.appIcon)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    ui.game.title,
                    color = Lfg.Text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = if (ui.game.detected.isNotEmpty()) {
                    val inHost = ui.hostLabel ?: ui.game.packageName
                    if (ui.game.namedBy.isNotEmpty() && !ui.game.namedBy.equals(inHost, ignoreCase = true)) {
                        "In $inHost · via ${ui.game.namedBy}"
                    } else {
                        "In $inHost"
                    }
                } else {
                    null
                }
                if (subtitle != null) {
                    Text(subtitle, color = Lfg.Dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            StepDots(current = 0, total = 2)
        }
        HorizontalDivider(color = Lfg.Border)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Use LearnFromGames on this?",
                color = Lfg.Text,
                fontSize = 24.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                "LFG reads text on screen so you can look up words and make flashcards.",
                color = Lfg.Dim,
                fontSize = 15.sp,
                lineHeight = 21.sp,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            WelcomeChoice(
                title = "Yes, use LFG",
                detail = if (ui.japanese) "Confirm the name and check VNDB for character names" else "Confirm the name and start reading",
                primary = true,
                enabled = !ui.saving,
                modifier = Modifier.firstFocus(),
                onClick = onUseLfg,
            )
            WelcomeChoice(
                title = "No, just play normally",
                detail = "LFG will leave this alone. You can change this later in Settings.",
                primary = false,
                enabled = !ui.saving,
                onClick = onDeclineLfg,
            )
        }
    }
}

@Composable
private fun ColumnScope.StepTwo(
    ui: GameWelcomeUi,
    onBack: () -> Unit,
    onTitleChange: (String) -> Unit,
    onSearchVn: (String) -> Unit,
    onSelectVn: (String?) -> Unit,
    onConfirm: () -> Unit,
) {
    val scroll = rememberScrollState()
    var altOpen by remember { mutableStateOf(false) }
    var altQuery by remember { mutableStateOf("") }
    val showAltSearch = altOpen || (ui.searched && ui.results.isEmpty() && ui.error == null)

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        LfgButton(
            "Back",
            onBack,
            compact = true,
            enabled = !ui.saving,
            key = if (ui.usesController) "B" else null,
        )
        Spacer(Modifier.weight(1f))
        StepDots(current = 1, total = 2)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
            .padScroll(scroll)
            .verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            if (ui.japanese) "Confirm game details" else "Confirm the game's name",
            color = Lfg.Text,
            fontSize = 22.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.SemiBold,
        )

        // ── Game name ────────────────────────────────────────────────────────
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Game name", color = Lfg.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (ui.game.namedBy.isNotEmpty()) {
                    Pill("From ${ui.game.namedBy}", Lfg.Dim, Lfg.Soft)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val fieldShape = RoundedCornerShape(10.dp)
                BasicTextField(
                    value = ui.title,
                    onValueChange = onTitleChange,
                    singleLine = true,
                    textStyle = TextStyle(color = Lfg.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium),
                    cursorBrush = SolidColor(Lfg.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = if (ui.japanese) ImeAction.Search else ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onSearch = { if (ui.title.isNotBlank()) onSearchVn(ui.title) },
                        onDone = { if (ui.title.isNotBlank() && !ui.saving) onConfirm() },
                    ),
                    decorationBox = { inner ->
                        Box {
                            if (ui.title.isEmpty()) Text("Game name", color = Lfg.Dim, fontSize = 16.sp)
                            inner()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .padField(fieldShape, singleLine = true)
                        .clip(fieldShape)
                        .background(Lfg.Sunken)
                        .border(1.dp, Lfg.BorderStrong, fieldShape)
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                )
                if (ui.japanese) {
                    LfgButton(
                        "Search",
                        { onSearchVn(ui.title) },
                        compact = true,
                        enabled = !ui.searching && ui.title.isNotBlank(),
                    )
                }
            }
        }

        // ── VNDB character names ─────────────────────────────────────────────
        if (ui.japanese) {
            HorizontalDivider(color = Lfg.Border)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Character names",
                        color = Lfg.Text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    when {
                        ui.searching -> Pill("Searching…", Lfg.Accent, Lfg.Soft)
                        ui.selectedVnId != null && ui.selectedVnId in ui.builtIds -> Pill("Ready", Lfg.Ok, Lfg.OkSoft)
                        ui.selectedVnId != null -> Pill("Selected", Lfg.Accent, Lfg.Soft)
                        else -> Pill("Optional", Lfg.Dim, Lfg.Soft)
                    }
                }
                Text(
                    "Match this game on VNDB so character names appear in lookups.",
                    color = Lfg.Dim,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )

                if (ui.searching) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)),
                        color = Lfg.Fill,
                        trackColor = Lfg.Sunken,
                    )
                    val queryShown = ui.lastQuery.ifBlank { ui.title }
                    Text("Searching VNDB for \"$queryShown\"…", color = Lfg.Dim, fontSize = 13.sp)
                }

                ui.error?.let { err ->
                    val errShape = RoundedCornerShape(10.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(errShape)
                            .background(Lfg.Surface)
                            .border(1.dp, Lfg.Border, errShape)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(err, color = Lfg.Warn, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
                        LfgButton("Try again", { onSearchVn(ui.lastQuery.ifBlank { ui.title }) }, compact = true, enabled = !ui.searching)
                    }
                }

                if (ui.results.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (vn in ui.results) {
                            val selected = ui.selectedVnId == vn.id
                            val badge = GameWelcome.badgeFor(vn.id, ui.game.linkedVn, ui.match, vn.id in ui.builtIds)
                            VnChoiceCard(
                                vn = vn,
                                badge = badge,
                                selected = selected,
                                onClick = { onSelectVn(vn.id) },
                            )
                        }
                    }
                } else if (ui.searched && !ui.searching && ui.error == null) {
                    Text(
                        "No match found on VNDB for \"${ui.lastQuery}\". Try the Japanese title or a VNDB ID below.",
                        color = Lfg.Dim,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                }

                // Always allow skipping / marking as not a visual novel.
                if (ui.searched || ui.error != null) {
                    SkipVnCard(
                        selected = ui.selectedVnId == null,
                        onClick = { onSelectVn(null) },
                    )
                }

                // Separate VNDB query box so users can search by Japanese title or v17 without renaming the game.
                if (!showAltSearch) {
                    Text(
                        "Search by another title or VNDB ID…",
                        color = Lfg.Accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .focusRing(RoundedCornerShape(6.dp))
                            .clickable { altOpen = true }
                            .padding(vertical = 4.dp, horizontal = 2.dp),
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val altShape = RoundedCornerShape(10.dp)
                        BasicTextField(
                            value = altQuery,
                            onValueChange = { altQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = Lfg.Text, fontSize = 15.sp),
                            cursorBrush = SolidColor(Lfg.Accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { if (altQuery.isNotBlank()) onSearchVn(altQuery) }),
                            decorationBox = { inner ->
                                Box {
                                    if (altQuery.isEmpty()) Text("Japanese title, VNDB link or ID (e.g. v17)", color = Lfg.Dim, fontSize = 14.sp)
                                    inner()
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .padField(altShape, singleLine = true)
                                .clip(altShape)
                                .background(Lfg.Sunken)
                                .border(1.dp, Lfg.BorderStrong, altShape)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                        LfgButton("Search", { onSearchVn(altQuery) }, compact = true, enabled = !ui.searching && altQuery.isNotBlank())
                    }
                }
            }
        }
    }

    // ── Bottom action bar ────────────────────────────────────────────────────
    HorizontalDivider(color = Lfg.Border)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val footer = when {
            !ui.japanese -> "Ready to start reading."
            ui.selectedVnId != null && ui.selectedVnId in ui.builtIds -> "Character names are ready."
            ui.selectedVnId != null -> "Character names will build in the background."
            ui.searching -> "You can start now or wait for VNDB."
            else -> "No character names linked."
        }
        Text(footer, color = Lfg.Dim, fontSize = 13.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f))
        LfgButton(
            if (ui.saving) "Starting…" else "Start playing",
            onConfirm,
            primary = true,
            enabled = ui.title.trim().isNotEmpty() && !ui.saving,
            modifier = Modifier.firstFocus(),
        )
    }
}

@Composable
private fun GameArtwork(steamCover: Bitmap?, appIcon: Bitmap?) {
    val cover = remember(steamCover) { steamCover?.asImageBitmap() }
    val icon = remember(appIcon) { appIcon?.asImageBitmap() }
    when {
        cover != null -> {
            val shape = RoundedCornerShape(8.dp)
            Image(
                bitmap = cover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.width(80.dp).height(38.dp).clip(shape).border(1.dp, Lfg.Border, shape),
            )
        }
        icon != null -> {
            val shape = RoundedCornerShape(12.dp)
            Image(
                bitmap = icon,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(44.dp).clip(shape),
            )
        }
    }
}

@Composable
private fun StepDots(current: Int, total: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(total) { i ->
            Box(
                Modifier
                    .size(if (i == current) 9.dp else 7.dp)
                    .clip(CircleShape)
                    .background(if (i <= current) Lfg.Fill else Lfg.BorderStrong),
            )
        }
    }
}

@Composable
private fun Pill(text: String, color: Color, ground: Color) {
    Text(
        text,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(ground).padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

@Composable
private fun WelcomeChoice(
    title: String,
    detail: String,
    primary: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val bg = if (primary) Lfg.Fill else Lfg.Surface
    val border = if (primary) Lfg.Fill else Lfg.BorderStrong
    val titleColor = if (primary) Lfg.OnFill else Lfg.Text
    val detailColor = if (primary) Lfg.OnFill.copy(alpha = 0.85f) else Lfg.Dim
    Column(
        modifier = modifier
            .fillMaxWidth()
            .focusRing(shape)
            .clip(shape)
            .background(bg)
            .border(1.dp, border, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(title, color = titleColor, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(detail, color = detailColor, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun RadioDot(selected: Boolean) {
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .border(2.dp, if (selected) Lfg.Fill else Lfg.BorderStrong, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(Lfg.Fill))
        }
    }
}

@Composable
private fun VnChoiceCard(
    vn: VnResult,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .focusRing(shape)
            .clip(shape)
            .background(if (selected) Lfg.Soft else Lfg.Surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) Lfg.Fill else Lfg.Border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.padding(top = 2.dp)) { RadioDot(selected) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    vn.alttitle ?: vn.title,
                    color = Lfg.Text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (badge != null) {
                    val isReady = badge.contains("Ready")
                    val isBest = badge == "Best match" || badge.startsWith("Linked")
                    Pill(
                        badge,
                        color = when {
                            isReady -> Lfg.Ok
                            isBest -> Lfg.OnFill
                            else -> Lfg.Warn
                        },
                        ground = when {
                            isReady -> Lfg.OkSoft
                            isBest -> Lfg.Fill
                            selected -> Lfg.Bg
                            else -> Lfg.Soft
                        },
                    )
                }
            }
            val meta = listOfNotNull(
                vn.title.takeIf { vn.alttitle != null },
                vn.year?.toString(),
                vn.id,
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, color = Lfg.Dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val facts = listOfNotNull(
                "Japanese".takeIf { "ja" in vn.languages },
                vn.platforms.takeIf { it.isNotEmpty() }?.joinToString(", ") { VNDB_PLATFORMS[it] ?: it },
            ).joinToString(" · ")
            if (facts.isNotEmpty()) {
                Text(facts, color = Lfg.Dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SkipVnCard(selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .focusRing(shape)
            .clip(shape)
            .background(if (selected) Lfg.Soft else Lfg.Surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) Lfg.Fill else Lfg.Border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RadioDot(selected)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Skip character names", color = Lfg.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text("Not on VNDB — you can link one later in Settings", color = Lfg.Dim, fontSize = 12.sp)
        }
    }
}
