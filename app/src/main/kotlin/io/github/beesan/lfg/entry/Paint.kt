// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.entry

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.PathParser
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Draws laid-out boxes as a browser paints them: shadows, backgrounds, borders with their corners,
 * text and what lines it carries, list markers, pictures and SVG, with each box's opacity, rotation
 * and clipping. [pressed] gives the style an element has while it is touched (`:active`).
 */
class Painter(private val ctx: LayoutContext, private val pressed: Map<Element, Style> = emptyMap()) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val rect = RectF()

    /** Paints [box] (whose place is in its parent's coordinates) on [canvas]; [top] and [bottom] are what is in sight, in the same coordinates. */
    fun paint(canvas: Canvas, box: Box, top: Float = Float.NEGATIVE_INFINITY, bottom: Float = Float.POSITIVE_INFINITY) {
        // Off sight: nothing of it, and nothing it holds, shows (a rotated or shadowed box reaches a little further).
        val reach = max(box.width, box.height) / 2 + ctx.px(24f)
        if (box.y > bottom + reach || box.y + box.height < top - reach) {
            if (box.positioned.isEmpty()) return
        }
        val style = paintStyle(box)
        if (style.opacity <= 0f) return
        canvas.save()
        canvas.translate(box.x, box.y)
        if (style.opacity < 1f) {
            canvas.saveLayerAlpha(-box.width, -box.height, box.width * 2, box.height * 2, (style.opacity * 255).toInt().coerceIn(0, 255))
        }
        if (style.rotate != 0f) canvas.rotate(style.rotate, box.width / 2, box.height / 2)
        if (style.clipCircle) {
            path.reset()
            path.addCircle(box.width / 2, box.height / 2, min(box.width, box.height) / 2, Path.Direction.CW)
            canvas.clipPath(path)
        }
        val localTop = top - box.y
        val localBottom = bottom - box.y
        if (style.visible) decorate(canvas, box, style)
        when (box) {
            is ImageBox -> if (style.visible) image(canvas, box)
            is SvgBox -> if (style.visible) svg(canvas, box)
            is SpacerBox -> Unit
            is RubyBox -> for (p in box.pairs) {
                p.text?.let { paint(canvas, it, localTop, localBottom) }
                paint(canvas, p.base, localTop, localBottom)
            }
            is BlockBox -> {
                if (style.overflowHidden) {
                    canvas.save()
                    inner(box, style)
                    canvas.clipPath(path)
                }
                if (style.visible) marker(canvas, box)
                for (c in box.children) paint(canvas, c, localTop, localBottom)
                box.inline?.let { inline(canvas, box, it, localTop, localBottom) }
                for (p in box.positioned) paint(canvas, p, localTop, localBottom)
                if (style.overflowHidden) canvas.restore()
            }
        }
        if (box !is BlockBox) for (p in box.positioned) paint(canvas, p, localTop, localBottom)
        canvas.restore()
    }

    /** The element's style, or the one it has while pressed: only what is painted changes, never the layout. */
    private fun paintStyle(box: Box): Style = box.element?.let { pressed[it] } ?: box.style

    private fun radii(box: Box, style: Style, inset: FloatArray = ZERO): FloatArray {
        val w = box.width
        val h = box.height
        val r = FloatArray(8)
        for (k in 0..3) {
            val l = style.radius[k]
            val rx = l.px * ctx.scale + l.pct * w / 100f
            val ry = l.px * ctx.scale + l.pct * h / 100f
            // The corner's inner curve is the outer one less the borders beside it.
            val (sx, sy) = when (k) {
                0 -> inset[3] to inset[0]
                1 -> inset[1] to inset[0]
                2 -> inset[1] to inset[2]
                else -> inset[3] to inset[2]
            }
            r[k * 2] = max(0f, rx - sx)
            r[k * 2 + 1] = max(0f, ry - sy)
        }
        // Corners that would overlap are scaled down together, as CSS does.
        var f = 1f
        fun limit(sum: Float, room: Float) {
            if (sum > room && sum > 0f) f = min(f, room / sum)
        }
        val iw = w - inset[1] - inset[3]
        val ih = h - inset[0] - inset[2]
        limit(r[0] + r[2], iw)
        limit(r[6] + r[4], iw)
        limit(r[1] + r[7], ih)
        limit(r[3] + r[5], ih)
        if (f < 1f) for (k in r.indices) r[k] *= f
        return r
    }

    private fun hasRadius(r: FloatArray) = r.any { it > 0f }

    /** [path] set to the box's border box with its corners. */
    private fun outer(box: Box, style: Style) {
        path.reset()
        rect.set(0f, 0f, box.width, box.height)
        val r = radii(box, style)
        if (hasRadius(r)) path.addRoundRect(rect, r, Path.Direction.CW) else path.addRect(rect, Path.Direction.CW)
    }

    /** [path] set to the box's padding box: inside its borders. */
    private fun inner(box: Box, style: Style) {
        path.reset()
        rect.set(box.border[3], box.border[0], box.width - box.border[1], box.height - box.border[2])
        val r = radii(box, style, box.border)
        if (hasRadius(r)) path.addRoundRect(rect, r, Path.Direction.CW) else path.addRect(rect, Path.Direction.CW)
    }

    /** Shadows, background and borders: what CSS paints of the box itself. */
    private fun decorate(canvas: Canvas, box: Box, style: Style) {
        if (box.width <= 0f || box.height <= 0f) return
        shadows(canvas, box, style, inset = false)
        background(canvas, box, style)
        shadows(canvas, box, style, inset = true)
        borders(canvas, box, style)
    }

    private fun shadows(canvas: Canvas, box: Box, style: Style, inset: Boolean) {
        if (style.shadows.isEmpty()) return
        // The first shadow is drawn on top: paint from the last.
        for (s in style.shadows.asReversed()) {
            if (s.inset != inset || alpha(s.color) == 0) continue
            val spread = ctx.px(s.spread)
            val dx = ctx.px(s.x)
            val dy = ctx.px(s.y)
            val blur = ctx.px(s.blur)
            fill.reset()
            fill.isAntiAlias = true
            fill.color = s.color
            // CSS's blur radius is twice the standard deviation.
            if (blur > 1f) fill.maskFilter = BlurMaskFilter((blur / 2 - 0.5f) * BLUR, BlurMaskFilter.Blur.NORMAL)
            val r = radii(box, style)
            canvas.save()
            outer(box, style)
            if (!inset) {
                // An outer shadow is never seen under the box itself.
                canvas.clipOutPath(path)
                val shape = Path()
                rect.set(-spread + dx, -spread + dy, box.width + spread + dx, box.height + spread + dy)
                if (hasRadius(r)) shape.addRoundRect(rect, r.map { if (it > 0f) max(0f, it + spread) else it }.toFloatArray(), Path.Direction.CW) else shape.addRect(rect, Path.Direction.CW)
                canvas.drawPath(shape, fill)
            } else {
                inner(box, style)
                canvas.clipPath(path)
                // The ground around the box less the shadow's hole, offset and blurred.
                val shape = Path()
                shape.fillType = Path.FillType.EVEN_ODD
                rect.set(-box.width - blur * 2, -box.height - blur * 2, box.width * 2 + blur * 2, box.height * 2 + blur * 2)
                shape.addRect(rect, Path.Direction.CW)
                rect.set(box.border[3] + spread + dx, box.border[0] + spread + dy, box.width - box.border[1] - spread + dx, box.height - box.border[2] - spread + dy)
                val ir = radii(box, style, box.border).map { max(0f, it - spread) }.toFloatArray()
                if (hasRadius(ir)) shape.addRoundRect(rect, ir, Path.Direction.CW) else shape.addRect(rect, Path.Direction.CW)
                canvas.drawPath(shape, fill)
            }
            canvas.restore()
            fill.maskFilter = null
        }
    }

    private fun background(canvas: Canvas, box: Box, style: Style) {
        val g = style.gradient
        if (alpha(style.background) == 0 && g == null) return
        outer(box, style)
        if (alpha(style.background) != 0) {
            fill.reset()
            fill.isAntiAlias = true
            fill.color = style.background
            canvas.drawPath(path, fill)
        }
        if (g != null) {
            fill.reset()
            fill.isAntiAlias = true
            fill.shader = shader(g, box.width, box.height)
            canvas.drawPath(path, fill)
            fill.shader = null
        }
    }

    private fun shader(g: Gradient, w: Float, h: Float): Shader {
        val stops = FloatArray(g.colors.size)
        // Stops with no place spread evenly between those with one.
        var last = 0
        for (k in stops.indices) {
            stops[k] = if (!g.stops[k].isNaN()) g.stops[k] else if (k == 0) 0f else if (k == stops.lastIndex) 1f else Float.NaN
        }
        for (k in stops.indices) {
            if (!stops[k].isNaN()) {
                for (j in last + 1 until k) stops[j] = stops[last] + (stops[k] - stops[last]) * (j - last) / (k - last)
                last = k
            }
        }
        for (k in 1 until stops.size) stops[k] = max(stops[k], stops[k - 1])
        val colors = if (g.colors.size == 1) intArrayOf(g.colors[0], g.colors[0]) else g.colors
        val positions = if (g.colors.size == 1) floatArrayOf(0f, 1f) else stops
        if (g.radial) {
            // An ellipse to the farthest corner, drawn as a circle stretched to the box.
            val radius = sqrt(2f) * w / 2
            val shader = RadialGradient(w / 2, h / 2, max(radius, 0.1f), colors, positions, Shader.TileMode.CLAMP)
            if (w > 0f && h > 0f) shader.setLocalMatrix(Matrix().apply { setScale(1f, h / w, w / 2, h / 2) })
            return shader
        }
        // The gradient line goes through the centre at the angle, as long as the box's corners need.
        val a = Math.toRadians(g.angle.toDouble())
        val sx = sin(a).toFloat()
        val sy = -cos(a).toFloat()
        val half = (abs(w * sin(a)) + abs(h * cos(a))).toFloat() / 2
        return LinearGradient(w / 2 - sx * half, h / 2 - sy * half, w / 2 + sx * half, h / 2 + sy * half, colors, positions, Shader.TileMode.CLAMP)
    }

    private fun borders(canvas: Canvas, box: Box, style: Style) {
        val b = box.border
        if (b.all { it <= 0f }) return
        val colors = IntArray(4) { style.borderColorOf(it) }
        val kinds = Array(4) { style.borderStyle[it] }
        val uniform = (0..3).all { b[it] == b[0] && colors[it] == colors[0] && kinds[it] == kinds[0] }
        if (uniform && (kinds[0] == "dashed" || kinds[0] == "dotted")) {
            // One stroke round the middle of the border.
            val w = b[0]
            stroke.reset()
            stroke.isAntiAlias = true
            stroke.style = Paint.Style.STROKE
            stroke.strokeWidth = w
            stroke.color = colors[0]
            if (kinds[0] == "dotted") {
                stroke.strokeCap = Paint.Cap.ROUND
                stroke.pathEffect = DashPathEffect(floatArrayOf(0.01f, w * 2), 0f)
            } else {
                stroke.pathEffect = DashPathEffect(floatArrayOf(w * 3, w * 3), 0f)
            }
            val r = radii(box, style, floatArrayOf(w / 2, w / 2, w / 2, w / 2))
            rect.set(w / 2, w / 2, box.width - w / 2, box.height - w / 2)
            path.reset()
            if (hasRadius(r)) path.addRoundRect(rect, r, Path.Direction.CW) else path.addRect(rect, Path.Direction.CW)
            canvas.drawPath(path, stroke)
            stroke.pathEffect = null
            return
        }
        // The ring between the border box and the padding box, each side in its own colour.
        val ring = Path()
        ring.fillType = Path.FillType.EVEN_ODD
        outer(box, style)
        ring.addPath(path)
        inner(box, style)
        ring.addPath(path)
        fill.reset()
        fill.isAntiAlias = true
        if (uniform) {
            fill.color = colors[0]
            canvas.drawPath(ring, fill)
            return
        }
        val w = box.width
        val h = box.height
        for (side in 0..3) {
            if (b[side] <= 0f || alpha(colors[side]) == 0) continue
            // The side's trapezoid: from the border box's corners to the padding box's.
            val clip = Path()
            when (side) {
                0 -> { clip.moveTo(0f, 0f); clip.lineTo(w, 0f); clip.lineTo(w - b[1], b[0]); clip.lineTo(b[3], b[0]) }
                1 -> { clip.moveTo(w, 0f); clip.lineTo(w, h); clip.lineTo(w - b[1], h - b[2]); clip.lineTo(w - b[1], b[0]) }
                2 -> { clip.moveTo(w, h); clip.lineTo(0f, h); clip.lineTo(b[3], h - b[2]); clip.lineTo(w - b[1], h - b[2]) }
                else -> { clip.moveTo(0f, h); clip.lineTo(0f, 0f); clip.lineTo(b[3], b[0]); clip.lineTo(b[3], h - b[2]) }
            }
            clip.close()
            // A side alone reaches into the corners: extend its trapezoid outwards where the neighbour has no border.
            if (b[(side + 1) % 4] == 0f || b[(side + 3) % 4] == 0f) {
                when (side) {
                    0 -> clip.addRect(0f, 0f, w, b[0], Path.Direction.CW)
                    1 -> clip.addRect(w - b[1], 0f, w, h, Path.Direction.CW)
                    2 -> clip.addRect(0f, h - b[2], w, h, Path.Direction.CW)
                    else -> clip.addRect(0f, 0f, b[3], h, Path.Direction.CW)
                }
            }
            canvas.save()
            canvas.clipPath(clip)
            fill.color = colors[side]
            if (kinds[side] == "dashed" || kinds[side] == "dotted") {
                // Along one side: a stroke down its middle.
                stroke.reset()
                stroke.isAntiAlias = true
                stroke.style = Paint.Style.STROKE
                stroke.color = colors[side]
                stroke.strokeWidth = b[side]
                stroke.pathEffect = if (kinds[side] == "dotted") DashPathEffect(floatArrayOf(b[side], b[side]), 0f) else DashPathEffect(floatArrayOf(b[side] * 3, b[side] * 3), 0f)
                val m = b[side] / 2
                when (side) {
                    0 -> canvas.drawLine(0f, m, w, m, stroke)
                    1 -> canvas.drawLine(w - m, 0f, w - m, h, stroke)
                    2 -> canvas.drawLine(0f, h - m, w, h - m, stroke)
                    else -> canvas.drawLine(m, 0f, m, h, stroke)
                }
                stroke.pathEffect = null
            } else {
                canvas.drawPath(ring, fill)
            }
            canvas.restore()
        }
    }

    private fun marker(canvas: Canvas, box: BlockBox) {
        val layout = box.markerLayout ?: return
        val ms = box.markerStyle ?: box.style
        if (ms.color == 0) return
        val baseline = box.markerBaseline(ctx)
        val w = layout.getLineWidth(0)
        val rtl = box.style.direction == "rtl"
        val x = if (rtl) box.width - box.contentLeft + 0f else box.contentLeft - w
        canvas.save()
        canvas.translate(x, baseline - layout.getLineBaseline(0))
        layout.paint.color = ms.color
        layout.draw(canvas)
        canvas.restore()
    }

    /** Inline content: each inline element's background and borders under its text, the text, its lines, and the boxes in the lines. */
    private fun inline(canvas: Canvas, owner: BlockBox, content: InlineContent, top: Float, bottom: Float) {
        val layout = content.layout ?: return
        canvas.save()
        val ox = owner.contentLeft
        val oy = owner.contentTop + content.offset
        canvas.translate(ox, oy)
        val first = max(0, layout.getLineForVertical((top - oy).toInt()))
        val last = min(layout.lineCount - 1, layout.getLineForVertical((bottom - oy).toInt()))
        // Backgrounds and borders of inline elements, outermost first.
        for (r in content.ranges.sortedBy { it.depth }) {
            val s = r.element?.let { pressed[it] } ?: r.style
            if (!s.visible) continue
            val hasBackground = alpha(s.background) != 0 || s.gradient != null
            val hasBorder = (0..3).any { s.border(it) > 0f }
            if (!hasBackground && !hasBorder && s.shadows.isEmpty()) continue
            fragments(content, r, s) { fr, isFirst, isLast ->
                val b = floatArrayOf(ctx.px(s.border(0)), if (isLast) ctx.px(s.border(1)) else 0f, ctx.px(s.border(2)), if (isFirst) ctx.px(s.border(3)) else 0f)
                val fake = FragmentBox(s, fr.width(), fr.height(), b)
                val cornered = sliced(s, isFirst, isLast)
                canvas.save()
                canvas.translate(fr.left, fr.top)
                decorate(canvas, fake, cornered)
                canvas.restore()
            }
        }
        // The text, in each run's colour.
        if (owner.style.visible || content.runs.any { it.style.visible }) {
            canvas.save()
            layout.draw(canvas)
            canvas.restore()
        }
        decorations(canvas, content, first, last)
        canvas.restore()
        for (a in content.atoms) paint(canvas, a.box, top, bottom)
    }

    /** A range broken over lines keeps its left edge on its first piece and its right on its last (`box-decoration-break: slice`). */
    private fun sliced(s: Style, isFirst: Boolean, isLast: Boolean): Style {
        if (isFirst && isLast) return s
        val c = Style()
        c.background = s.background
        c.gradient = s.gradient
        c.shadows = s.shadows
        c.color = s.color
        for (k in 0..3) {
            c.borderStyle[k] = s.borderStyle[k]
            c.borderColor[k] = s.borderColor[k]
            c.borderWidth[k] = s.borderWidth[k]
        }
        c.radius[0] = if (isFirst) s.radius[0] else Len.ZERO
        c.radius[3] = if (isFirst) s.radius[3] else Len.ZERO
        c.radius[1] = if (isLast) s.radius[1] else Len.ZERO
        c.radius[2] = if (isLast) s.radius[2] else Len.ZERO
        return c
    }

    /** The boxes an inline element's background covers, a line at a time: its font's height, plus its padding and borders. */
    fun fragments(content: InlineContent, r: InlineContent.Range, s: Style, out: (RectF, Boolean, Boolean) -> Unit) {
        val layout = content.layout ?: return
        val fm = Fonts.metrics(s, ctx.scale, ctx.paint)
        val ml = s.margin[3]?.px?.let { ctx.px(it) } ?: 0f
        val mr = s.margin[1]?.px?.let { ctx.px(it) } ?: 0f
        val padTop = ctx.px(s.padding[0].px) + ctx.px(s.border(0))
        val padBottom = ctx.px(s.padding[2].px) + ctx.px(s.border(2))
        val pieces = ArrayList<Triple<Int, Float, Float>>()
        content.rects(r.start, r.end) { line, left, right -> pieces += Triple(line, left, right) }
        // An element holding nothing but its spacers still shows its padding.
        for ((k, p) in pieces.withIndex()) {
            val (line, left, right) = p
            val isFirst = k == 0
            val isLast = k == pieces.lastIndex
            val baseline = layout.getLineBaseline(line).toFloat()
            val l = left + if (isFirst) ml else 0f
            val rr = right - if (isLast) mr else 0f
            if (rr <= l) continue
            out(RectF(l, baseline + fm.ascent - padTop, rr, baseline + fm.descent + padBottom), isFirst, isLast)
        }
    }

    /** Underlines and lines through: under each run of text that carries them, in the colour of the element that asked. */
    private fun decorations(canvas: Canvas, content: InlineContent, firstLine: Int, lastLine: Int) {
        val layout = content.layout ?: return
        for (run in content.runs) {
            val list = run.style.decorations
            if (list.isEmpty()) continue
            val fm = Fonts.metrics(run.style, ctx.scale, ctx.paint)
            content.rects(run.start, run.end) { line, left, right ->
                if (line < firstLine || line > lastLine) return@rects
                val baseline = layout.getLineBaseline(line).toFloat()
                for (d in list) {
                    val thickness = d.thickness?.let { ctx.len(it, run.style.fontSize * ctx.scale) }?.takeIf { it > 0f } ?: max(1f, run.style.fontSize * ctx.scale / 14f)
                    stroke.reset()
                    stroke.isAntiAlias = true
                    stroke.style = Paint.Style.STROKE
                    stroke.color = d.color
                    stroke.strokeWidth = thickness
                    stroke.pathEffect = when (d.style) {
                        "dotted" -> DashPathEffect(floatArrayOf(thickness, thickness), 0f)
                        "dashed" -> DashPathEffect(floatArrayOf(thickness * 3, thickness * 2), 0f)
                        else -> null
                    }
                    val offset = d.offset?.let { ctx.len(it, run.style.fontSize * ctx.scale) } ?: 0f
                    if (d.underline) {
                        val y = baseline + max(fm.descent * 0.35f, thickness) + offset + thickness / 2
                        line(canvas, left, right, y, d.style)
                    }
                    if (d.overline) line(canvas, left, right, baseline + fm.ascent + thickness / 2, d.style)
                    if (d.through) line(canvas, left, right, baseline - run.style.fontSize * ctx.scale * 0.3f, d.style)
                }
            }
        }
        stroke.pathEffect = null
    }

    private fun line(canvas: Canvas, left: Float, right: Float, y: Float, kind: String) {
        if (kind == "wavy") {
            val p = Path()
            val amp = stroke.strokeWidth * 1.5f
            var x = left
            p.moveTo(x, y)
            var up = true
            while (x < right) {
                val nx = min(right, x + amp * 2)
                p.quadTo((x + nx) / 2, if (up) y - amp else y + amp, nx, y)
                x = nx
                up = !up
            }
            canvas.drawPath(p, stroke)
            return
        }
        canvas.drawLine(left, y, right, y, stroke)
        if (kind == "double") canvas.drawLine(left, y + stroke.strokeWidth * 2, right, y + stroke.strokeWidth * 2, stroke)
    }

    private fun image(canvas: Canvas, box: ImageBox) {
        val d = box.picture ?: return
        val l = box.border[3] + box.padding[3]
        val t = box.border[0] + box.padding[0]
        d.setBounds(l.toInt(), t.toInt(), (box.width - box.border[1] - box.padding[1]).toInt(), (box.height - box.border[2] - box.padding[2]).toInt())
        d.draw(canvas)
    }

    private fun svg(canvas: Canvas, box: SvgBox) {
        val l = box.border[3] + box.padding[3]
        val t = box.border[0] + box.padding[0]
        val w = box.contentWidth
        val h = box.contentHeight
        canvas.save()
        canvas.translate(l, t)
        canvas.clipRect(0f, 0f, w, h)
        Svg.draw(canvas, box.element!!, w, h, box.viewBox(), ctx.scale)
        canvas.restore()
    }

    /** An inline element's piece on one line, painted as a box of its own. */
    private class FragmentBox(style: Style, w: Float, h: Float, b: FloatArray) : Box(null, style) {
        init {
            width = w
            height = h
            for (k in 0..3) border[k] = b[k]
        }

        override fun layout(ctx: LayoutContext, available: Float) = Unit
        override fun intrinsic(ctx: LayoutContext): Pair<Float, Float> = width to width
    }

    private fun alpha(c: Int) = c ushr 24

    companion object {
        private val ZERO = FloatArray(4)

        /** Android's blur radius for a standard deviation: Skia takes radius × 0.57735 + 0.5 as the deviation. */
        private const val BLUR = 1.7320508f
    }
}

/**
 * Draws an SVG element's shapes: paths, lines, polylines and polygons, circles, ellipses and
 * rectangles, in groups with their own transforms, filled and stroked as their style says, with
 * the presentation attributes (`fill="…"`) where no rule set them.
 */
object Svg {
    private val paths = android.util.LruCache<String, Path>(256)

    fun draw(canvas: Canvas, svg: Element, w: Float, h: Float, viewBox: FloatArray?, scale: Float) {
        canvas.save()
        if (viewBox != null) {
            // preserveAspectRatio xMidYMid meet.
            val s = min(w / viewBox[2], h / viewBox[3])
            canvas.translate((w - viewBox[2] * s) / 2, (h - viewBox[3] * s) / 2)
            canvas.scale(s, s)
            canvas.translate(-viewBox[0], -viewBox[1])
        } else {
            canvas.scale(scale, scale)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        children(canvas, svg, paint)
        canvas.restore()
    }

    private fun children(canvas: Canvas, e: Element, paint: Paint) {
        for (c in e.elements) shape(canvas, c, paint)
    }

    private fun num(e: Element, name: String, default: Float = 0f): Float = e.attrs[name]?.trim()?.removeSuffix("px")?.toFloatOrNull() ?: default

    private fun shape(canvas: Canvas, e: Element, paint: Paint) {
        val s = e.style ?: return
        if (s.display == "none" || !s.visible) return
        val tag = e.tag.lowercase()
        if (tag in SKIP) return
        canvas.save()
        e.attrs["transform"]?.let { transform(canvas, it) }
        val opacity = (num(e, "opacity", 1f) * s.opacity).coerceIn(0f, 1f)
        if (opacity < 1f) canvas.saveLayerAlpha(null, (opacity * 255).toInt())
        val path: Path? = when (tag) {
            "g", "svg", "a", "switch" -> {
                children(canvas, e, paint)
                null
            }
            "path" -> e.attrs["d"]?.let { d ->
                paths.get(d) ?: try {
                    PathParser.createPathFromPathData(d).also { paths.put(d, it) }
                } catch (_: RuntimeException) {
                    null
                }
            }
            "circle" -> Path().apply { addCircle(num(e, "cx"), num(e, "cy"), num(e, "r"), Path.Direction.CW) }
            "ellipse" -> Path().apply { addOval(num(e, "cx") - num(e, "rx"), num(e, "cy") - num(e, "ry"), num(e, "cx") + num(e, "rx"), num(e, "cy") + num(e, "ry"), Path.Direction.CW) }
            "rect" -> Path().apply {
                val rx = e.attrs["rx"]?.let { num(e, "rx") } ?: num(e, "ry")
                val ry = e.attrs["ry"]?.let { num(e, "ry") } ?: rx
                val x = num(e, "x")
                val y = num(e, "y")
                if (rx > 0f || ry > 0f) addRoundRect(x, y, x + num(e, "width"), y + num(e, "height"), rx, ry, Path.Direction.CW)
                else addRect(x, y, x + num(e, "width"), y + num(e, "height"), Path.Direction.CW)
            }
            "line" -> Path().apply {
                moveTo(num(e, "x1"), num(e, "y1"))
                lineTo(num(e, "x2"), num(e, "y2"))
            }
            "polyline", "polygon" -> Path().apply {
                val p = (e.attrs["points"] ?: "").trim().split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
                for (k in 0 until p.size / 2) if (k == 0) moveTo(p[0], p[1]) else lineTo(p[k * 2], p[k * 2 + 1])
                if (tag == "polygon") close()
            }
            else -> null
        }
        if (path != null) {
            val fillColor = presentation(e, "fill", s.fill, s)
            val strokeColor = presentation(e, "stroke", s.stroke, s)
            path.fillType = if ((e.attrs["fill-rule"] ?: "") == "evenodd") Path.FillType.EVEN_ODD else Path.FillType.WINDING
            if (fillColor != null && tag != "line") {
                paint.reset()
                paint.isAntiAlias = true
                paint.style = Paint.Style.FILL
                paint.color = withOpacity(fillColor, num(e, "fill-opacity", 1f))
                canvas.drawPath(path, paint)
            }
            if (strokeColor != null) {
                paint.reset()
                paint.isAntiAlias = true
                paint.style = Paint.Style.STROKE
                paint.color = withOpacity(strokeColor, num(e, "stroke-opacity", 1f))
                paint.strokeWidth = if (styled(e, "stroke-width")) s.strokeWidth else e.attrs["stroke-width"]?.toFloatOrNull() ?: s.strokeWidth
                paint.strokeCap = when (if (styled(e, "stroke-linecap")) s.lineCap else e.attrs["stroke-linecap"] ?: s.lineCap) {
                    "round" -> Paint.Cap.ROUND
                    "square" -> Paint.Cap.SQUARE
                    else -> Paint.Cap.BUTT
                }
                paint.strokeJoin = when (if (styled(e, "stroke-linejoin")) s.lineJoin else e.attrs["stroke-linejoin"] ?: s.lineJoin) {
                    "round" -> Paint.Join.ROUND
                    "bevel" -> Paint.Join.BEVEL
                    else -> Paint.Join.MITER
                }
                canvas.drawPath(path, paint)
            }
        }
        canvas.restore()
    }

    private fun withOpacity(color: Int, opacity: Float): Int {
        if (opacity >= 1f) return color
        val a = ((color ushr 24) * opacity.coerceIn(0f, 1f)).toInt()
        return (a shl 24) or (color and 0xFFFFFF)
    }

    /** Whether a rule set [property] on [e] itself, rather than [e] inheriting it: then it wins over the attribute. */
    private fun styled(e: Element, property: String): Boolean = e.attrs["style"]?.contains(property) == true || e.styledProperties?.contains(property) == true

    private fun presentation(e: Element, name: String, computed: Int?, s: Style): Int? {
        if (styled(e, name)) return computed
        val attr = e.attrs[name]?.trim() ?: return computed
        if (attr.equals("none", ignoreCase = true)) return null
        return Values.color(attr, s.color, s.dark) ?: computed
    }

    private fun transform(canvas: Canvas, t: String) {
        val re = Regex("(\\w+)\\s*\\(([^)]*)\\)")
        for (m in re.findAll(t)) {
            val args = m.groupValues[2].trim().split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
            when (m.groupValues[1]) {
                "translate" -> canvas.translate(args.getOrElse(0) { 0f }, args.getOrElse(1) { 0f })
                "scale" -> canvas.scale(args.getOrElse(0) { 1f }, args.getOrElse(1) { args.getOrElse(0) { 1f } })
                "rotate" -> if (args.size >= 3) canvas.rotate(args[0], args[1], args[2]) else canvas.rotate(args.getOrElse(0) { 0f })
                "matrix" -> if (args.size == 6) canvas.concat(Matrix().apply { setValues(floatArrayOf(args[0], args[2], args[4], args[1], args[3], args[5], 0f, 0f, 1f)) })
                "skewX" -> canvas.skew(Math.tan(Math.toRadians(args.getOrElse(0) { 0f }.toDouble())).toFloat(), 0f)
                "skewY" -> canvas.skew(0f, Math.tan(Math.toRadians(args.getOrElse(0) { 0f }.toDouble())).toFloat())
            }
        }
    }

    private val SKIP = setOf("defs", "title", "desc", "metadata", "style", "script", "clippath", "mask", "lineargradient", "radialgradient", "symbol", "marker", "pattern", "filter")
}
