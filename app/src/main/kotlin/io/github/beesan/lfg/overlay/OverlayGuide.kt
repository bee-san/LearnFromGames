// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.overlay

import android.view.Display
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.WheelAction
import io.github.beesan.lfg.guide.RouteView
import io.github.beesan.lfg.guide.StepKind
import io.github.beesan.lfg.ui.MainActivity

/*
 * The route guide over the game: a quiet hint along the top of its screen
 * at a choice, and the Route guide tile's card, where it is stepped by hand.
 * The hint takes no touch or button, and is cut out of every picture read,
 * as a notice is.
 */

/** What the route guide's card and hint ask of [io.github.beesan.lfg.guide.RouteGuides]. */
enum class GuideCommand { NEXT, BACK, HIDE, FOLLOW }

/** Where the route guide's hint is on [displayId], in display pixels, or null for none. */
fun OverlayHost.guideOn(displayId: Int): Box? = guideWin?.takeIf { it.shown && guideDisplay == displayId }?.let { Box(it.x, it.y, it.x + it.width, it.y + it.height) }

/** The guide of the game in front changed. */
fun OverlayHost.onGuide(view: RouteView?) {
    if (view == guide) return
    guide = view
    render()
}

/** The hint's two lines: what it is, and what to do. */
private fun guideHint(v: RouteView): Pair<String, String>? {
    val step = "${minOf(v.index + 1, v.total)} / ${v.total}"
    return when {
        v.chose != null -> "Route guide · chosen" to v.chose
        v.complete -> "Route guide · ${v.routeTitle}" to (v.nextRoute?.let { "Route complete · next: ${it.title}" } ?: "Route complete")
        v.kind == StepKind.SAVE -> "Save your game · $step" to v.text
        v.kind == StepKind.LOAD -> "Load your save · $step" to v.text
        v.detected -> (if (v.saves.isEmpty()) "Choose · $step" else "Save, then choose · $step") to v.text
        else -> "Next choice · $step" to v.text
    }
}

/** Draws the hint, or takes it away. Called at the end of every drawing. */
internal fun OverlayHost.renderGuide() {
    val v = guide
    val text = v?.takeIf { it.showing() && gameInFront && !hidden && !picking && !wheelUp && !vnShown() }?.let(::guideHint)
    val displayId = gameDisplay
    if (text == null || displayId == Display.INVALID_DISPLAY) {
        guideWin?.hide()
        return
    }
    if (displayId != guideDisplay) {
        guideWin?.remove()
        guideWin = null
        guideDisplay = displayId
    }
    val host = manager(displayId) ?: return
    val screen = bounds(displayId) ?: return
    val context = host.first
    val win = guideWin ?: Win(
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Ink.SURFACE, Ink.BORDER_STRONG, context.dp(8f).toFloat())
            setPadding(context.dp(14f), context.dp(8f), context.dp(14f), context.dp(10f))
            addView(context.label(12f, Ink.DIM, bold = true))
            addView(context.label(16f, Ink.TEXT))
            // The guide's own words are Japanese: shown in Japanese type.
            (getChildAt(1) as TextView).textLocale = java.util.Locale.JAPANESE
        },
        host.second, OverlayHost.PASSIVE_FLAGS,
    ).also { guideWin = it }
    val view = win.view as LinearLayout
    (view.getChildAt(0) as TextView).text = text.first
    (view.getChildAt(1) as TextView).text = text.second
    val width = minOf(screen.width - context.dp(32f), context.dp(560f))
    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(screen.height / 3, View.MeasureSpec.AT_MOST))
    win.place((screen.width - width) / 2, context.dp(12f), width, view.measuredHeight)
}

/** The Route guide tile's card. */
internal fun OverlayHost.guideCardContent(): CardContent {
    val p = prefs()
    val confirm = if (p.swapConfirm) "B" else "A"
    val close = if (p.swapConfirm) "A" else "B"
    fun keys(text: String) = if (hasController()) text else ""
    val v = guide
    val routes = CardPill("Routes…") {
        putAwayWheel()
        openPage(MainActivity.PAGE_GAMES, v?.gameId)
    }
    return when {
        v == null -> CardContent(
            title = "Route guide",
            body = "No route guide for this game. VN-Guide has guides for some visual novels: link the game to its visual novel " +
                "in Settings › Games and apps, or pick a guide there.",
            bodyColor = Ink.DIM,
            pills = listOf(routes),
            hints = keys("$close: Close"),
        )
        !v.following && v.offer != null -> CardContent(
            title = "Route guide",
            line = v.offer.title,
            body = "VN-Guide has a guide for this game: the choice to pick at each menu, and when to save. " +
                "It tells you what's ahead, so follow it only if you want to.",
            bodyColor = Ink.DIM,
            pills = listOf(CardPill("Follow") { guideCommand(GuideCommand.FOLLOW) }, routes),
            hints = keys("$confirm: Follow    $close: Close"),
        )
        v.loading -> CardContent(title = "Route guide", body = "Getting the guide…", bodyColor = Ink.DIM, hints = keys("$close: Close"))
        v.error != null -> CardContent(title = "Route guide", body = v.error, bodyColor = Ink.ACCENT, pills = listOf(routes), hints = keys("$close: Close"))
        else -> {
            val status = when {
                v.complete -> v.nextRoute?.let { "Route complete. Next: ${it.title}." } ?: "That was the guide's last route."
                v.kind == StepKind.SAVE -> "Save your game, then press Done."
                v.kind == StepKind.LOAD -> "Load your save, then press Done."
                v.recoveredFrom != null -> "Caught up from step ${v.recoveredFrom + 1}. Back undoes this."
                v.detected -> if (v.saves.isEmpty()) "On screen now: choose this." else "On screen now: save, then choose this."
                v.tentative -> "Moved on when the menu went. Back undoes this."
                v.saves.isNotEmpty() -> "At the next choice, save first, then choose this."
                else -> "Shown at the choice when it comes. Next moves on by hand."
            }
            val next = when {
                v.complete -> v.nextRoute?.let { "Continue" }
                v.kind == StepKind.SAVE || v.kind == StepKind.LOAD -> "Done"
                else -> "Next"
            }
            CardContent(
                title = "Route guide · ${v.routeTitle} · ${minOf(v.index + 1, v.total)} / ${v.total}" + if (v.reviewed) "" else " · not yet checked",
                line = if (v.complete) "おつかれさま！" else v.text,
                body = listOfNotNull(
                    status,
                    v.saves.takeIf { it.isNotEmpty() && !v.complete }?.let { "Save first: " + it.joinToString(" · ") },
                    v.english.takeIf { it.isNotBlank() && !v.complete },
                ).joinToString("\n\n"),
                bodyColor = Ink.DIM,
                pills = listOfNotNull(
                    CardPill("Back", enabled = v.start > 0 || v.complete) { guideCommand(GuideCommand.BACK) },
                    next?.let { CardPill(it) { guideCommand(GuideCommand.NEXT) } },
                    CardPill(if (v.dismissed) "Show" else "Hide") { guideCommand(GuideCommand.HIDE) },
                    routes,
                ),
                hints = keys(listOfNotNull(next?.let { "$confirm: $it" }, "L1: Back", "Y: ${if (v.dismissed) "Show" else "Hide"}", "$close: Close").joinToString("    ")),
                key = "guide:${v.gameId}:${v.index}",
            )
        }
    }
}

/** A on the card: the next step, or the guide offered followed. */
internal fun OverlayHost.guideConfirm() {
    val v = guide ?: return
    when {
        !v.following && v.offer != null -> guideCommand(GuideCommand.FOLLOW)
        v.following && !v.loading && v.error == null && (!v.complete || v.nextRoute != null) -> guideCommand(GuideCommand.NEXT)
    }
}

/** Whether the open card is the route guide's. */
internal fun OverlayHost.guideCard() = cardFor == WheelAction.GUIDE
