// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Display
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.WheelLevels
import io.github.beesan.lfg.core.WheelSlice
import io.github.beesan.lfg.guide.RouteView

/*
 * The route guide over the game: the answer to pick outlined where the menu
 * shows it, and a small note in the corner when the guide says to save or
 * load. Neither takes a touch or a button. The Route guide tile opens the
 * routes wheel, where a route is picked, a step undone, the guide turned off
 * and the choice box drawn.
 */

/** What the routes wheel asks of [io.github.beesan.lfg.guide.RouteGuides]. */
sealed interface GuideCommand {
    data class Route(val id: String) : GuideCommand
    data object Back : GuideCommand
    data object Off : GuideCommand
}

/** Where the route guide's note is on [displayId], in display pixels, or null for none: cut out of what is read, as a notice is. */
fun OverlayHost.guideOn(displayId: Int): Box? = guideWin?.takeIf { it.shown && guideDisplay == displayId }?.let { Box(it.x, it.y, it.x + it.width, it.y + it.height) }

/**
 * Where the outline round the answer is, in display pixels, or null for none. It is over the game's own
 * text, so it is one of the marks drawn on it: it stands aside for a clean picture when the screen changes.
 */
internal fun OverlayHost.guideOutline(): Box? = guideOutlineWin?.takeIf { it.shown }?.let { Box(it.x, it.y, it.x + it.width, it.y + it.height) }

/** The guide of the game in front changed. */
fun OverlayHost.onGuide(view: RouteView?) {
    if (view == guide) return
    guide = view
    render()
}

/** Whether the game in front has a guide to pick a route of: the Route guide tile shows itself on the wheel then. */
internal fun OverlayHost.guideOffered(): Boolean = guide?.let { it.following || it.routes.isNotEmpty() } == true

/** Why the Route guide tile cannot open its wheel now; null when it can. */
internal fun OverlayHost.guideWhyNot(): String? {
    val v = guide ?: return "No route guide for this game"
    return when {
        v.loading -> "Getting the route guide…"
        v.error != null -> v.error
        v.routes.isEmpty() -> "No route guide for this game"
        else -> null
    }
}

/** The routes wheel of the game in front. */
internal fun OverlayHost.guideLevel(): List<WheelSlice> {
    val v = guide ?: return emptyList()
    val at = if (v.complete) "done" else "step ${minOf(v.index + 1, v.total)} of ${v.total}"
    val routes = v.routes.map { WheelLevels.Route(it.id, it.title, it.face, v.following && it.id == v.routeId, at) }
    return WheelLevels.guide(routes, v.following, choiceBoxDrawn())
}

/** A slice of the routes wheel picked. */
internal fun OverlayHost.pickGuide(slice: WheelSlice) {
    when {
        slice.guide.startsWith(WheelSlice.GUIDE_ROUTE) -> guideCommand(GuideCommand.Route(slice.guide.removePrefix(WheelSlice.GUIDE_ROUTE)))
        slice.guide == WheelSlice.GUIDE_BACK -> guideCommand(GuideCommand.Back)
        slice.guide == WheelSlice.GUIDE_OFF -> guideCommand(GuideCommand.Off)
        slice.guide == WheelSlice.GUIDE_CHOICE_BOX -> return drawBox(PickFor.CHOICE, fresh = !choiceBoxDrawn())
    }
    render()
}

/** Why a slice of the routes wheel cannot act now; null when it can. */
internal fun OverlayHost.guideSliceWhyNot(slice: WheelSlice): String? = when {
    slice.guide == WheelSlice.GUIDE_BACK && guide?.let { it.index == 0 && !it.complete } == true -> "This is the route's first step"
    else -> null
}

/** Draws the outline and the note, or takes them away. Called at the end of every drawing. */
internal fun OverlayHost.renderGuide() {
    val v = guide
    val displayId = gameDisplay
    val clear = v == null || !v.following || displayId == Display.INVALID_DISPLAY || !gameInFront || hidden || picking || wheelUp || vnShown()
    if (displayId != guideDisplay) {
        guideWin?.remove()
        guideOutlineWin?.remove()
        guideWin = null
        guideOutlineWin = null
        guideDisplay = displayId
    }
    val host = if (clear) null else manager(displayId)
    val screen = if (clear) null else bounds(displayId)
    if (v == null || host == null || screen == null) {
        guideWin?.hide()
        guideOutlineWin?.hide()
        return
    }
    val context = host.first
    // The answer, outlined where it is: not while ours stand aside for a clean picture of the screen.
    val row = v.seen?.takeIf { !aside }
    if (row == null) guideOutlineWin?.hide() else {
        val win = guideOutlineWin ?: Win(OutlineView(context), host.second, OverlayHost.PASSIVE_FLAGS).also { guideOutlineWin = it }
        val pad = context.dp(6f)
        val left = (row.x1 * screen.width).toInt() - pad
        val top = (row.y1 * screen.height).toInt() - pad
        val right = (row.x3 * screen.width).toInt() + pad
        val bottom = (row.y3 * screen.height).toInt() + pad
        win.place(left, top, right - left, bottom - top)
    }
    val note = v.note
    if (note == null) {
        guideWin?.hide()
        return
    }
    val win = guideWin ?: Win(
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Ink.FILL, Ink.FILL, context.dp(14f).toFloat())
            setPadding(context.dp(12f), context.dp(5f), context.dp(12f), context.dp(6f))
            addView(context.label(13f, Ink.ON_FILL, bold = true))
            addView(context.label(12f, Ink.ON_FILL).apply { textLocale = java.util.Locale.JAPANESE })
        },
        host.second, OverlayHost.PASSIVE_FLAGS,
    ).also { guideWin = it }
    val view = win.view as LinearLayout
    (view.getChildAt(0) as TextView).text = note
    (view.getChildAt(1) as TextView).apply {
        text = v.noteDetail
        visibility = if (v.noteDetail.isBlank()) View.GONE else View.VISIBLE
    }
    val most = minOf(screen.width / 3, context.dp(260f))
    view.measure(View.MeasureSpec.makeMeasureSpec(most, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(screen.height / 4, View.MeasureSpec.AT_MOST))
    // The top corner, out of the way of the story and of most menus.
    win.place(screen.width - view.measuredWidth - context.dp(12f), context.dp(12f), view.measuredWidth, view.measuredHeight)
}

/** The ring round the answer to pick, in the accent colour; nothing inside it, so the game's text shows through. */
private class OutlineView(context: Context) : View(context) {
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(3f).toFloat()
    }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        ring.color = Ink.ACCENT
        val half = ring.strokeWidth / 2
        rect.set(half, half, width - half, height - half)
        val corner = context.dp(8f).toFloat()
        canvas.drawRoundRect(rect, corner, corner, ring)
    }
}
