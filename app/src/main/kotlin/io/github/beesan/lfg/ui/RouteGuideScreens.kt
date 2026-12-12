// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.beesan.lfg.data.Game
import io.github.beesan.lfg.guide.GuideGame
import io.github.beesan.lfg.guide.GuideInfo
import io.github.beesan.lfg.guide.RouteGuides
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * A game's route guide, in its card in Games and apps: VN-Guide's guide for
 * its visual novel, or one picked by hand; the route followed, how far it
 * is, and when the hint shows over the game.
 */
@Composable
fun GameGuideRow(game: Game, guides: RouteGuides, changed: Int) {
    val info by produceState<GuideInfo?>(null, game.id, game.vndb, changed) { value = guides.info(game) }
    var picking by remember(game.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    HorizontalDivider(color = Lfg.Border)
    val i = info
    val followed = i?.followed
    CardSection(
        "Route guide",
        when {
            i == null -> "Looking…"
            followed != null && i.error != null -> followed.title
            followed != null -> followed.title + if (i.total > 0 && i.index >= i.total) " · route done" else " · step ${i.index + 1} of ${i.total}"
            i.found != null -> "VN-Guide has one: ${i.found.title}"
            else -> "Choices to pick, from VN-Guide"
        },
    ) {
        if (i == null) return@CardSection
        if (followed != null) {
            i.error?.let { Text(it, color = Lfg.Dim, fontSize = 13.sp) }
            if (i.routes.size > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (route in i.routes) {
                        Option(route.title + if (route.reviewed) "" else " · not yet checked", route.id == i.routeId) {
                            guides.setRoute(game.id, route.id)
                        }
                    }
                }
            }
            Choice(listOf("choices" to "At choices", "always" to "Always"), if (guides.always(game.id)) "always" else "choices") {
                guides.setAlways(game.id, it == "always")
            }
            Buttons {
                LfgButton("Start over", { scope.launch(kotlinx.coroutines.Dispatchers.IO) { guides.restart(game.id) } })
                LfgButton("Other guide…", { picking = !picking })
                LfgButton("Stop", { guides.follow(game.id, null) })
            }
        } else {
            Buttons {
                i.found?.let { found -> LfgButton("Follow", { guides.follow(game.id, found) }, primary = true) }
                LfgButton(if (i.found == null) "Pick a guide…" else "Other guide…", { picking = !picking })
            }
            Text("It tells you what's ahead: follow it only if you want to.", color = Lfg.Dim, fontSize = 13.sp)
        }
        if (picking) GuidePicker(guides, followed?.slug) { picked ->
            picking = false
            guides.follow(game.id, picked)
        }
    }
}

/** VN-Guide's games, to pick the one a game follows. */
@Composable
private fun GuidePicker(guides: RouteGuides, current: String?, onPick: (GuideGame) -> Unit) {
    var games by remember { mutableStateOf<List<GuideGame>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try {
            games = guides.catalogue()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = io.github.beesan.lfg.core.downloadProblem(e, "VN-Guide's list couldn't be fetched.")
        }
    }
    val list = games
    when {
        problem != null -> Text(problem!!, color = Lfg.Dim, fontSize = 13.sp)
        list == null -> Text("Getting VN-Guide's list…", color = Lfg.Dim, fontSize = 13.sp)
        else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (g in list) Option(g.title + if (g.alttitle.isNotBlank()) " · ${g.alttitle}" else "", g.slug == current) { onPick(g) }
        }
    }
}

/** One of a few things to pick, the whole width: a route's name or a game's can be long. */
@Composable
private fun Option(text: String, chosen: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Text(
        text,
        color = if (chosen) Lfg.Accent else Lfg.Text,
        fontSize = 15.sp,
        modifier = Modifier.fillMaxWidth().focusRing(shape).clip(shape).background(if (chosen) Lfg.Soft else Lfg.Sunken)
            .border(1.dp, if (chosen) Lfg.Accent else Lfg.Border, shape).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
    )
}
