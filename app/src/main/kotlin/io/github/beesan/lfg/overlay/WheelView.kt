// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.PathParser
import io.github.beesan.lfg.core.Box
import io.github.beesan.lfg.core.WheelAction
import io.github.beesan.lfg.core.WheelAim
import io.github.beesan.lfg.core.WheelMiddle
import io.github.beesan.lfg.core.WheelSize
import io.github.beesan.lfg.core.WheelSlice
import io.github.beesan.lfg.widget.WidgetData
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The wheel over a game: the screen dimmed but for the line it acts on
 * ([holes]), and a ring of [WheelAction]s round a middle that names the one
 * pointed at ([hover]). A stick or the D-pad points through [OverlayHost]; a
 * finger points here, and lifting it on a slice picks that slice, in the
 * middle goes back a level ([onBack]), anywhere else puts the wheel away.
 */
@SuppressLint("ViewConstructor")
internal class WheelView(
    context: Context,
    private val onPick: (WheelSlice) -> Unit,
    private val onDismiss: () -> Unit,
    private val onBack: () -> Unit,
    /** A finger moved to another slice: the tick that is heard, which a stick's pointing asks for by itself. */
    private val onPoint: () -> Unit = {},
) : View(context) {
    /** The slice pointed at, by its place in [slices]; null for none yet. */
    var hover: Int? = null
        set(value) {
            if (field == value) return
            field = value
            contentDescription = "LFG wheel" + (value?.let { ": " + actions[it].label } ?: "")
            // A tick for each slice pointed at, to aim without looking away from the game.
            if (value != null && tick) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            invalidate()
        }

    /** The rows of the line the wheel acts on, left undimmed, in this view's pixels. */
    var holes: List<Box> = emptyList()
        set(value) {
            field = value
            layOut()
            invalidate()
        }

    /** Which of [boxes] (box 1 is 1) are read all the time beside the dialogue box: outlined whole, not dashed. */
    var always: Set<Int> = emptySet()
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /**
     * The game's box 1 and box 2, in this view's pixels, each null while it is
     * not drawn. Each is outlined; pointed at, it is left undimmed in place of
     * the line.
     */
    var boxes: List<Box?> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** The game's choice box, in this view's pixels, or null while it is not drawn. */
    var choiceBox: Box? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** The wheel showing, clockwise from the top. A new one points at nothing. */
    var slices: List<WheelSlice> = emptyList()
        set(value) {
            field = value
            hover = null
            icons = value.map(::iconOf)
            layOut()
            invalidate()
        }
    private val actions: List<WheelSlice> get() = slices

    /** The name of the wheel showing, said in the middle while nothing is pointed at; empty for the top one. */
    var heading: String = ""
        set(value) {
            field = value
            invalidate()
        }

    /** Settings › Wheel: a tick for each slice pointed at, icons without their names, the whole wheel scaled, and how dark the game is. */
    var tick = true
    var iconsOnly = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    var scale = 1f
        set(value) {
            if (field == value) return
            field = value
            layOut()
            invalidate()
        }
    var dimPercent = 60
        set(value) {
            field = value
            dim.color = Color.argb(value.coerceIn(0, 100) * 255 / 100, 0, 0, 0)
            invalidate()
        }

    /** The line the wheel acts on when it is not on screen to be left undimmed (Recent lines): written over the ring. Empty for none. */
    var caption: String = ""
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Today so far, as the widget's rings count it, said small in the top right corner; null for nothing there. */
    var today: WidgetData.Brief? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** What a slice says in the middle in place of what it does: whether a switch is on. Null for what it does. */
    var note: (WheelSlice) -> String? = { null }

    /** Why a slice cannot act now, or null when it can. A slice that cannot is dimmed, and says why in the middle. */
    var whyNot: (WheelSlice) -> String? = { null }
        set(value) {
            field = value
            invalidate()
        }
    private val parsed = HashMap<String, Path>()
    private var icons = slices.map(::iconOf)

    private fun iconOf(slice: WheelSlice): Path = parsed.getOrPut(slice.iconPath) { PathParser.createPathFromPathData(slice.iconPath) }

    /** Faces drawn in place of icons, by their file's path; null for one that could not be read. */
    private val faces = HashMap<String, Bitmap?>()
    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val faceMatrix = Matrix()

    private fun faceOf(path: String): Bitmap? = faces.getOrPut(path) { runCatching { BitmapFactory.decodeFile(path) }.getOrNull() }

    /** A round [face], [size] across, centred on ([x], [y]), with a ring of [ink] round it. */
    private fun drawFace(canvas: Canvas, face: Bitmap, x: Float, y: Float, size: Float, ink: Int) {
        val shader = BitmapShader(face, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val scale = size / minOf(face.width, face.height)
        faceMatrix.setScale(scale, scale)
        faceMatrix.postTranslate(x - face.width * scale / 2, y - face.height * scale / 2)
        shader.setLocalMatrix(faceMatrix)
        facePaint.shader = shader
        canvas.drawCircle(x, y, size / 2, facePaint)
        rim.color = ink
        val width = rim.strokeWidth
        rim.strokeWidth = context.dp(1.5f).toFloat()
        canvas.drawCircle(x, y, size / 2, rim)
        rim.strokeWidth = width
    }

    private val dim = Paint().apply { color = Color.argb(153, 0, 0, 0) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(1f).toFloat()
    }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(3f).toFloat()
        strokeCap = Paint.Cap.ROUND
    }
    private val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(2f).toFloat()
    }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val label = text(13.5f, bold = true).apply { textAlign = Paint.Align.CENTER }
    private val glyph = text(22f).apply { textAlign = Paint.Align.CENTER }
    private val title = text(18f, bold = true)
    private val about = text(12f)
    private val middleAbout = text(12f)
    private val number = text(11f, bold = true).apply { textAlign = Paint.Align.CENTER }
    private val tagText = text(12f, bold = true).apply { textAlign = Paint.Align.CENTER }
    private val figure = text(12f, bold = true)
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(1.5f).toFloat()
        pathEffect = DashPathEffect(floatArrayOf(context.dp(6f).toFloat(), context.dp(5f).toFloat()), 0f)
    }

    private var cx = 0f
    private var cy = 0f
    private var outer = 0f
    private var inner = 0f
    private val shapes = ArrayList<Path>()
    private val rims = ArrayList<Path>()
    private val iconMatrix = Matrix()
    private val iconPath = Path()
    private val middleClip = Path()
    private val oval = RectF()

    /** A touch that began in the corner is our own tap bringing the controller here ([OverlayHost]), not the player's. */
    private var ownTap = false

    init {
        contentDescription = "LFG wheel"
    }

    private fun sp(sizeSp: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sizeSp, resources.displayMetrics)

    private fun text(sizeSp: Float, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(sizeSp)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layOut()
    }

    /** Where the ring goes: the middle of the screen, or of the room above or below the line when it would cover it. */
    private fun layOut() {
        if (width <= 0 || height <= 0) return
        val top = 0f
        // It grows with its tiles, as the design's does, and never past the screen.
        val count = actions.size
        outer = minOf(context.dp(WheelSize.outer(count) * UNIT * scale).toFloat(), height * 0.46f, width * 0.36f)
        inner = outer * (WheelSize.inner(count) / WheelSize.outer(count))
        cx = width / 2f
        cy = height / 2f
        val line = holes.reduceOrNull { a, b -> a.union(b) }
        if (line != null) {
            val room = 2 * outer + context.dp(24f)
            val ring = Box((cx - outer).toInt(), (cy - outer).toInt(), (cx + outer).toInt(), (cy + outer).toInt())
            if (ring.intersects(line)) {
                val above = line.top - top
                val below = height - line.bottom
                cy = when {
                    above >= room && above >= below -> top + above / 2f
                    below >= room -> line.bottom + below / 2f
                    else -> cy
                }
            }
        }
        val clipRadius = (inner - context.dp(7.5f)).coerceAtLeast(0f)
        middleClip.apply {
            rewind()
            addCircle(cx, cy, clipRadius, Path.Direction.CW)
        }
        // A gap of the same few pixels between slices all the way along.
        val gap = context.dp(3f) / 2f
        val outerGap = Math.toDegrees((gap / outer).toDouble()).toFloat()
        val innerGap = Math.toDegrees((gap / inner).toDouble()).toFloat()
        val rimRadius = outer + context.dp(7f)
        val rimGap = Math.toDegrees((context.dp(6f) / rimRadius).toDouble()).toFloat()
        if (actions.isEmpty()) return
        val step = 360f / actions.size
        while (shapes.size < actions.size) shapes += Path()
        while (rims.size < actions.size) rims += Path()
        actions.indices.forEach { i ->
            val mid = -90f + i * step
            shapes[i].apply {
                rewind()
                oval.set(cx - outer, cy - outer, cx + outer, cy + outer)
                if (actions.size == 1) {
                    // One slice is the whole ring.
                    fillType = Path.FillType.EVEN_ODD
                    addCircle(cx, cy, outer, Path.Direction.CW)
                    addCircle(cx, cy, inner, Path.Direction.CW)
                } else {
                    fillType = Path.FillType.WINDING
                    arcTo(oval, mid - step / 2 + outerGap, step - 2 * outerGap, true)
                    oval.set(cx - inner, cy - inner, cx + inner, cy + inner)
                    arcTo(oval, mid + step / 2 - innerGap, -(step - 2 * innerGap))
                    close()
                }
            }
            rims[i].apply {
                rewind()
                oval.set(cx - rimRadius, cy - rimRadius, cx + rimRadius, cy + rimRadius)
                arcTo(oval, mid - step / 2 + rimGap, minOf(step - 2 * rimGap, 359.9f), true)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        // The game dimmed round the line, which is outlined; or, with a box pointed at, round that box.
        val pad = context.dp(5f).toFloat()
        val corner = context.dp(6f).toFloat()
        val hoveredSlice = hover?.let { actions[it] }
        val pointed = hoveredSlice?.takeIf { it.action == WheelAction.BOX }?.box
        val pointedChoice = hoveredSlice?.isChoiceBox == true
        val lit = when {
            pointedChoice && choiceBox != null -> listOf(choiceBox!!)
            pointed != null -> boxes.getOrNull(pointed - 1)?.let { listOf(it) } ?: holes
            else -> holes
        }
        canvas.save()
        for (b in lit) canvas.clipOutRect(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dim)
        canvas.restore()
        hole.color = Ink.ACCENT
        for (b in lit) canvas.drawRoundRect(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad, corner, corner, hole)
        boxes.forEachIndexed { i, b -> if (b != null) drawBoxTag(canvas, b, (i + 1).toString(), on = pointed == i + 1, solid = (i + 1) in always, pad, corner) }
        choiceBox?.let { drawBoxTag(canvas, it, "Choices", on = pointedChoice, solid = true, pad, corner) }
        drawToday(canvas, lit, pad)

        if (actions.isEmpty()) {
            dashed.color = Ink.BORDER_STRONG
            canvas.drawCircle(cx, cy, (outer + inner) / 2, dashed)
            drawMiddle(canvas)
            return
        }
        val step = 360f / actions.size
        val middle = (outer + inner) / 2
        val iconSize = context.dp(22f).toFloat()
        // How wide a slice is where its name is written: a long name in a narrow slice is cut short.
        val room = if (actions.size == 1) outer else (2 * middle * sin(Math.toRadians(step / 2.0))).toFloat() - context.dp(10f)
        val lift = if (iconsOnly) 0f else context.dp(9f).toFloat()
        actions.indices.forEach { i ->
            val on = i == hover
            val off = whyNot(actions[i]) != null
            fill.color = if (on && !off) Ink.FILL else Ink.SURFACE
            edge.color = if (on && !off) Ink.FILL else Ink.BORDER_STRONG
            canvas.drawPath(shapes[i], fill)
            canvas.drawPath(shapes[i], edge)
            // A rim on a slice that opens a wheel, and on the one pointed at.
            val opens = actions[i].action == WheelAction.WHEEL || actions[i].action == WheelAction.BOXES ||
                actions[i].action == WheelAction.GUIDE && (actions[i].guide.isEmpty() || actions[i].guide == WheelSlice.BOX_DELETE_MENU)
            if (on || opens) {
                rim.color = if (on) Ink.ACCENT else Ink.DIM
                canvas.drawPath(rims[i], rim)
            }
            val ink = when {
                off -> Ink.DIM
                on -> Ink.ON_FILL
                else -> Ink.TEXT
            }
            val angle = Math.toRadians((-90f + i * step).toDouble())
            val x = cx + middle * cos(angle).toFloat()
            val y = cy + middle * sin(angle).toFloat()
            // The icons are drawn on a 24-unit square, as the design's are.
            val slice = actions[i]
            val face = slice.face.takeIf { it.isNotEmpty() }?.let(::faceOf)
            if (face != null) {
                // A route's character, in place of its flag.
                drawFace(canvas, face, x, y - lift, iconSize * 1.5f, ink)
            } else if (slice.glyph.isNotEmpty()) {
                // The player's own emoji or character, in place of an icon.
                glyph.color = ink
                canvas.drawText(slice.glyph, x, y - lift - (glyph.ascent() + glyph.descent()) / 2, glyph)
            } else {
                val scale = iconSize / 24f
                iconMatrix.setScale(scale, scale)
                iconMatrix.postTranslate(x - iconSize / 2, y - iconSize / 2 - lift)
                icons[i].transform(iconMatrix, iconPath)
                icon.color = ink
                icon.strokeWidth = 1.9f * scale
                canvas.drawPath(iconPath, icon)
                // A box's icon is a frame with its number in it.
                if (slice.number.isNotEmpty()) {
                    number.color = ink
                    canvas.drawText(slice.number, x, y - lift - (number.ascent() + number.descent()) / 2, number)
                }
            }
            if (!iconsOnly) {
                label.color = ink
                val name = TextUtils.ellipsize(slice.label, label, room.coerceAtLeast(label.textSize * 2), TextUtils.TruncateAt.END).toString()
                canvas.drawText(name, x, y + context.dp(9f) + label.textSize * 0.8f, label)
            }
        }
        drawMiddle(canvas)
        if (caption.isNotEmpty()) {
            // Above the ring, or under it where there is no room above.
            about.color = Ink.TEXT
            about.textAlign = Paint.Align.CENTER
            val said = TextUtils.ellipsize(caption, about, width - context.dp(48f).toFloat(), TextUtils.TruncateAt.END).toString()
            val above = cy - outer - context.dp(22f)
            canvas.drawText(said, cx, if (above > about.textSize) above else cy + outer + context.dp(22f) + about.textSize, about)
            about.textAlign = Paint.Align.LEFT
        }
    }

    /**
     * Today's time, characters and cards in the top right corner, each figure in its ring's colour.
     * In the bottom right corner when the line left undimmed ([lit]) is where it would go.
     */
    private fun drawToday(canvas: Canvas, lit: List<Box>, pad: Float) {
        val t = today ?: return
        val parts = listOf(
            Triple("Time", t.time, Ink.palette.ringTime),
            Triple("Characters", t.chars, Ink.palette.ringChars),
            Triple("Anki", t.cards, Ink.palette.ringCards),
        )
        val space = about.measureText(" ")
        val between = context.dp(12f).toFloat()
        val inX = context.dp(10f).toFloat()
        val inY = context.dp(6f).toFloat()
        val edgeGap = context.dp(10f).toFloat()
        val w = parts.sumOf { (name, value, _) -> (about.measureText(name) + space + figure.measureText(value)).toDouble() }.toFloat() +
            between * (parts.size - 1) + 2 * inX
        val h = figure.descent() - figure.ascent() + 2 * inY
        val left = width - edgeGap - w
        val covers = { top: Float -> lit.any { it.left - pad < left + w && it.right + pad > left && it.top - pad < top + h && it.bottom + pad > top } }
        val top = if (covers(edgeGap)) height - edgeGap - h else edgeGap
        fill.color = Ink.SURFACE
        edge.color = Ink.BORDER_STRONG
        canvas.drawRoundRect(left, top, left + w, top + h, h / 2, h / 2, fill)
        canvas.drawRoundRect(left, top, left + w, top + h, h / 2, h / 2, edge)
        about.color = Ink.DIM
        var x = left + inX
        val y = top + inY - figure.ascent()
        for ((name, value, color) in parts) {
            canvas.drawText(name, x, y, about)
            x += about.measureText(name) + space
            figure.color = color
            canvas.drawText(value, x, y, figure)
            x += figure.measureText(value) + between
        }
    }

    /** A box's tag at its top left corner, and a solid or dashed outline round a box not pointed at. */
    private fun drawBoxTag(canvas: Canvas, b: Box, tag: String, on: Boolean, solid: Boolean, pad: Float, corner: Float) {
        if (!on && solid) {
            hole.color = Ink.DIM
            canvas.drawRoundRect(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad, corner, corner, hole)
        } else if (!on) {
            dashed.color = Ink.DIM
            canvas.drawRoundRect(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad, corner, corner, dashed)
        }
        val h = context.dp(22f).toFloat()
        val w = maxOf(h, tagText.measureText(tag) + context.dp(10f))
        val left = b.left - pad
        // Above the box, or inside it when it is at the top of the screen.
        val top = if (b.top - pad - h - context.dp(3f) >= 0) b.top - pad - h - context.dp(3f) else b.top - pad + context.dp(3f)
        fill.color = if (on) Ink.FILL else Ink.SURFACE
        edge.color = if (on) Ink.FILL else Ink.BORDER_STRONG
        val r = context.dp(4f).toFloat()
        canvas.drawRoundRect(left, top, left + w, top + h, r, r, fill)
        canvas.drawRoundRect(left, top, left + w, top + h, r, r, edge)
        tagText.color = if (on) Ink.ON_FILL else Ink.DIM
        canvas.drawText(tag, left + w / 2, top + h / 2 - (tagText.ascent() + tagText.descent()) / 2, tagText)
    }

    private class MiddleFit(
        val name: StaticLayout,
        val nameSizePx: Float,
        val more: StaticLayout,
        val moreSizePx: Float,
        val faceSize: Float,
        val gap: Float,
        val smallGap: Float,
    )

    private fun layoutText(text: String, paint: TextPaint, width: Int, maxLines: Int, balanced: Boolean): Pair<StaticLayout, WheelMiddle.Block> {
        val w = width.coerceAtLeast(1)
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, w)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setEllipsizedWidth(w)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
        if (balanced) builder.setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED)
        val layout = builder.build()
        val lines = List(layout.lineCount) { i ->
            WheelMiddle.Line(layout.getLineTop(i).toFloat(), layout.getLineBottom(i).toFloat(), layout.getLineWidth(i))
        }
        val fits = layout.lineCount > 0 &&
            layout.getEllipsisCount(layout.lineCount - 1) == 0 &&
            layout.getLineEnd(layout.lineCount - 1) >= text.length
        return layout to WheelMiddle.Block(layout.height.toFloat(), lines, fits)
    }

    /**
     * Route names can be long (character plus ending in brackets): draw them smaller and
     * multi-line, stepping the type and portrait down until every line sits inside the circle.
     */
    private fun fitRouteMiddle(heading: String, line: String, hasFace: Boolean, radius: Float, dial: Float): MiddleFit {
        val safe = (radius - context.dp(5f)).coerceAtLeast(1f)
        val gap = context.dp(5f).toFloat()
        val smallGap = context.dp(2f).toFloat()
        val candidates = if (hasFace) ROUTE_FACE_FIT else ROUTE_TEXT_FIT
        for (c in candidates) {
            val faceSize = if (hasFace) minOf(context.dp(64f).toFloat(), radius * c.faceScale) else 0f
            val topHeight = if (hasFace) faceSize else 2 * dial
            val nameSizePx = sp(c.titleSp)
            val moreSizePx = sp(c.aboutSp)
            title.textSize = nameSizePx
            middleAbout.textSize = moreSizePx
            var nameW = (safe * if (hasFace) 1.66f else 1.72f).toInt().coerceAtLeast(1)
            var moreW = (safe * if (hasFace) 1.38f else 1.55f).toInt().coerceAtLeast(1)
            for (pass in 0..1) {
                val (name, nameBlock) = layoutText(heading, title, nameW, maxLines = 4, balanced = true)
                val (more, moreBlock) = layoutText(line, middleAbout, moreW, maxLines = 3, balanced = true)
                if (WheelMiddle.fitsStack(safe, topHeight, gap, nameBlock, smallGap, moreBlock)) {
                    return MiddleFit(name, nameSizePx, more, moreSizePx, faceSize, gap, smallGap)
                }
                if (pass == 1) break
                val total = topHeight + gap + nameBlock.height + smallGap + moreBlock.height
                if (total >= safe * 2f || !nameBlock.fits || !moreBlock.fits) break
                val nameTop = -total / 2f + topHeight + gap
                val moreTop = nameTop + nameBlock.height + smallGap
                val nameFits = WheelMiddle.fitsCircle(safe, nameTop, nameBlock)
                val moreFits = WheelMiddle.fitsCircle(safe, moreTop, moreBlock)
                val nextNameW = if (nameFits) nameW else minOf(nameW, WheelMiddle.maxChord(safe, nameTop, nameBlock).toInt())
                val nextMoreW = if (moreFits) moreW else minOf(moreW, WheelMiddle.maxChord(safe, moreTop, moreBlock).toInt())
                if (nextNameW <= 0 || nextMoreW <= 0 || (nextNameW == nameW && nextMoreW == moreW)) break
                nameW = nextNameW
                moreW = nextMoreW
            }
        }
        val last = candidates.last()
        val faceSize = if (hasFace) minOf(context.dp(48f).toFloat(), radius * last.faceScale) else 0f
        val topHeight = if (hasFace) faceSize else 2 * dial
        val nameSizePx = sp(last.titleSp)
        val moreSizePx = sp(last.aboutSp)
        title.textSize = nameSizePx
        middleAbout.textSize = moreSizePx
        val moreW = (safe * 1.1f).toInt().coerceAtLeast(1)
        val (more, _) = layoutText(line, middleAbout, moreW, maxLines = 1, balanced = true)
        val nameW = (safe * 1.48f).toInt().coerceAtLeast(1)
        val room = (safe * 1.75f - topHeight - gap - smallGap - more.height).coerceAtLeast(1f)
        var name = layoutText(heading, title, nameW, maxLines = 4, balanced = true).first
        for (lines in 3 downTo 1) {
            if (name.height <= room) break
            name = layoutText(heading, title, nameW, maxLines = lines, balanced = true).first
        }
        return MiddleFit(name, nameSizePx, more, moreSizePx, faceSize, gap, smallGap)
    }

    private fun fitDefaultMiddle(heading: String, line: String, radius: Float): MiddleFit {
        val textWidth = (radius * 1.55f).toInt().coerceAtLeast(1)
        val gap = context.dp(6f).toFloat()
        val smallGap = context.dp(3f).toFloat()
        val moreSizePx = sp(12f)
        middleAbout.textSize = moreSizePx
        val (more, _) = layoutText(line, middleAbout, textWidth, maxLines = 3, balanced = false)
        val fullSizePx = sp(18f)
        title.textSize = fullSizePx
        val (single, singleBlock) = layoutText(heading, title, textWidth, maxLines = 1, balanced = false)
        if (singleBlock.fits) return MiddleFit(single, fullSizePx, more, moreSizePx, faceSize = 0f, gap, smallGap)
        for (sizeSp in DEFAULT_WRAP_SP) {
            val sizePx = sp(sizeSp)
            title.textSize = sizePx
            val (wrapped, block) = layoutText(heading, title, textWidth, maxLines = 2, balanced = true)
            if (block.fits) return MiddleFit(wrapped, sizePx, more, moreSizePx, faceSize = 0f, gap, smallGap)
        }
        val minSizePx = sp(DEFAULT_WRAP_SP.last())
        title.textSize = minSizePx
        val (fallback, _) = layoutText(heading, title, textWidth, maxLines = 2, balanced = true)
        return MiddleFit(fallback, minSizePx, more, moreSizePx, faceSize = 0f, gap, smallGap)
    }

    /** The middle: which way is pointed, the slice's name and what it does. */
    private fun drawMiddle(canvas: Canvas) {
        val radius = inner - context.dp(6f)
        fill.color = Ink.BG
        edge.color = Ink.BORDER_STRONG
        canvas.drawCircle(cx, cy, radius, fill)
        canvas.drawCircle(cx, cy, radius, edge)

        val chosen = hover?.let { actions[it] }
        val why = chosen?.let(whyNot)
        title.color = if (chosen == null) Ink.DIM else Ink.TEXT
        middleAbout.color = Ink.DIM
        val heading = chosen?.label ?: heading.ifBlank { "Wheel" }
        val line = when {
            why != null -> why
            chosen != null -> note(chosen) ?: chosen.about
            actions.isEmpty() -> "No slices yet — add some in Settings › Wheel"
            else -> "Point or tap"
        }

        // A ring with a dot towards the slice pointed at, as the stick is; a route's character, large, in its place.
        val dial = context.dp(9f).toFloat()
        val face = chosen?.face?.takeIf { it.isNotEmpty() }?.let(::faceOf)
        val fit = if (chosen?.isRoute == true || face != null) {
            fitRouteMiddle(heading, line, face != null, radius, dial)
        } else {
            fitDefaultMiddle(heading, line, radius)
        }
        title.textSize = fit.nameSizePx
        middleAbout.textSize = fit.moreSizePx
        val top = if (face != null) fit.faceSize else 2 * dial
        val total = top + fit.gap + fit.name.height + fit.smallGap + fit.more.height
        var y = cy - total / 2
        canvas.save()
        canvas.clipPath(middleClip)
        if (face != null) {
            drawFace(canvas, face, cx, y + fit.faceSize / 2, fit.faceSize, Ink.ACCENT)
            y += fit.faceSize + fit.gap
            drawText(canvas, fit.name, fit.more, fit.smallGap, y)
            canvas.restore()
            return
        }
        edge.color = Ink.BORDER_STRONG
        canvas.drawCircle(cx, y + dial, dial, edge)
        fill.color = Ink.ACCENT
        val angle = hover?.takeIf { actions.isNotEmpty() }?.let { Math.toRadians((-90.0 + it * 360.0 / actions.size)) }
        val reach = dial * 0.55f
        canvas.drawCircle(
            cx + (angle?.let { reach * cos(it).toFloat() } ?: 0f), y + dial + (angle?.let { reach * sin(it).toFloat() } ?: 0f),
            context.dp(3.5f).toFloat(), fill,
        )
        y += 2 * dial + fit.gap
        drawText(canvas, fit.name, fit.more, fit.smallGap, y)
        canvas.restore()
    }

    private fun drawText(canvas: Canvas, name: Layout, more: Layout, smallGap: Float, y: Float) {
        canvas.save()
        canvas.translate(cx - name.width / 2f, y)
        name.draw(canvas)
        canvas.restore()
        canvas.save()
        canvas.translate(cx - more.width / 2f, y + name.height + smallGap)
        more.draw(canvas)
        canvas.restore()
    }

    /** The slice under a finger at ([x], [y]), or null for the middle and outside the ring. */
    private fun sliceAt(x: Float, y: Float): Int? {
        val d = hypot(x - cx, y - cy)
        if (actions.isEmpty() || d < inner * 0.85f || d > outer + context.dp(36f)) return null
        return WheelAim.slice(x - cx, y - cy, actions.size, dead = 0f)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) ownTap = event.x < CORNER_PX && event.y < CORNER_PX
        if (ownTap) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> sliceAt(event.x, event.y)?.let {
                if (hover != it) {
                    hover = it
                    onPoint()
                }
            }
            MotionEvent.ACTION_UP -> {
                val slice = sliceAt(event.x, event.y)
                when {
                    slice != null -> onPick(actions[slice])
                    hypot(event.x - cx, event.y - cy) < inner -> onBack()
                    else -> onDismiss()
                }
            }
        }
        return true
    }

    private data class FitStep(val titleSp: Float, val aboutSp: Float, val faceScale: Float)

    companion object {
        /** Where [OverlayHost]'s own tap lands, which the wheel leaves alone. */
        private const val CORNER_PX = 16

        /** How many dp one of the design's units is: its wheel of six tiles is this app's of 155 dp. */
        private const val UNIT = 155f / 182f

        private val DEFAULT_WRAP_SP = floatArrayOf(15f, 13.5f, 12f)

        private val ROUTE_FACE_FIT = listOf(
            FitStep(13.5f, 11f, 0.64f),
            FitStep(13.5f, 11f, 0.54f),
            FitStep(12f, 10.5f, 0.64f),
            FitStep(12f, 10.5f, 0.54f),
            FitStep(12f, 10.5f, 0.45f),
            FitStep(11f, 10f, 0.54f),
            FitStep(11f, 10f, 0.45f),
            FitStep(10f, 9.5f, 0.45f),
            FitStep(10f, 9.5f, 0.38f),
            FitStep(9f, 9f, 0.38f),
            FitStep(8f, 8f, 0.34f),
        )

        private val ROUTE_TEXT_FIT = listOf(
            FitStep(13.5f, 11.5f, 0f),
            FitStep(12f, 11f, 0f),
            FitStep(11f, 10f, 0f),
            FitStep(10f, 9.5f, 0f),
            FitStep(9f, 9f, 0f),
            FitStep(8f, 8f, 0f),
        )
    }
}
