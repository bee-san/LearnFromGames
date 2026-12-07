// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.entry

import android.graphics.drawable.Drawable
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.style.LineHeightSpan
import android.text.style.MetricAffectingSpan
import android.text.style.ReplacementSpan
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.text.LineBreaker
import java.text.BreakIterator
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * What lays a page out: the screen's pixels a CSS pixel ([scale]), a paint to measure with, and
 * where pictures come from. One a page; not shared between threads.
 */
class LayoutContext(val scale: Float, val images: (Element) -> Drawable?) {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)

    fun px(css: Float) = css * scale
    fun len(l: Len?, reference: Float): Float = if (l == null) 0f else l.px * scale + l.pct * reference / 100f
}

/**
 * A box of the page, as CSS lays it out. Its place ([x], [y]) is its border box's corner in its
 * parent box's border box; sizes are screen pixels.
 */
abstract class Box(val element: Element?, val style: Style) {
    var x = 0f
    var y = 0f
    var width = 0f
    var height = 0f
    val margin = FloatArray(4)
    val border = FloatArray(4)
    val padding = FloatArray(4)
    var parent: Box? = null

    /** Boxes taken out of the flow (`position: absolute`) whose containing block this is. */
    val positioned = ArrayList<Box>()

    val contentLeft get() = border[3] + padding[3]
    val contentTop get() = border[0] + padding[0]
    val contentWidth get() = width - border[1] - border[3] - padding[1] - padding[3]
    val contentHeight get() = height - border[0] - border[2] - padding[0] - padding[2]
    val outerWidth get() = width + margin[1] + margin[3]
    val outerHeight get() = height + margin[0] + margin[2]

    /** Lays the box out [available] pixels wide (its content box, when it is to fill it). */
    abstract fun layout(ctx: LayoutContext, available: Float)

    /** The narrowest and the widest the box's content can be, without margins. */
    abstract fun intrinsic(ctx: LayoutContext): Pair<Float, Float>

    /** The first line's baseline from the box's top, or null when it has no line. */
    open fun baseline(): Float? = null

    /** Resolves margins, borders and padding against [reference], the containing block's width. */
    fun edges(ctx: LayoutContext, reference: Float) {
        for (k in 0..3) {
            margin[k] = style.margin[k]?.let { ctx.len(it, reference) } ?: 0f
            border[k] = ctx.px(style.border(k))
            padding[k] = ctx.len(style.padding[k], reference)
        }
    }

    val horizontalEdges get() = margin[1] + margin[3] + border[1] + border[3] + padding[1] + padding[3]

    /** The box's own width from `width`, `min-width` and `max-width`, or null for `auto`. */
    fun specifiedWidth(ctx: LayoutContext, reference: Float): Float? {
        val w = style.width ?: return null
        var v = ctx.len(w, reference)
        if (style.borderBox) v -= border[1] + border[3] + padding[1] + padding[3]
        return v.coerceAtLeast(0f)
    }

    fun clampWidth(ctx: LayoutContext, w: Float, reference: Float): Float {
        var v = w
        style.maxWidth?.let { v = min(v, ctx.len(it, reference) - if (style.borderBox) border[1] + border[3] + padding[1] + padding[3] else 0f) }
        style.minWidth?.let { v = max(v, ctx.len(it, reference) - if (style.borderBox) border[1] + border[3] + padding[1] + padding[3] else 0f) }
        return v.coerceAtLeast(0f)
    }

    fun clampHeight(ctx: LayoutContext, h: Float, reference: Float?): Float {
        var v = h
        val edge = if (style.borderBox) border[0] + border[2] + padding[0] + padding[2] else 0f
        style.height?.let { l -> if (l.pct == 0f || reference != null) v = ctx.len(l, reference ?: 0f) - edge }
        style.maxHeight?.let { l -> if (l.pct == 0f || reference != null) v = min(v, ctx.len(l, reference ?: 0f) - edge) }
        style.minHeight?.let { l -> if (l.pct == 0f || reference != null) v = max(v, ctx.len(l, reference ?: 0f) - edge) }
        return v.coerceAtLeast(0f)
    }

    /** Lays out the boxes positioned against this one, once its own size is known. */
    fun layoutPositioned(ctx: LayoutContext) {
        for (p in positioned) {
            val cbWidth = width - border[1] - border[3]
            val cbHeight = height - border[0] - border[2]
            p.edges(ctx, cbWidth)
            val (minW, maxW) = p.intrinsic(ctx)
            val avail = cbWidth - p.horizontalEdges
            val w = p.specifiedWidth(ctx, cbWidth) ?: min(max(minW, avail), maxW)
            p.layout(ctx, w)
            val l = p.style.left?.let { ctx.len(it, cbWidth) }
            val r = p.style.right?.let { ctx.len(it, cbWidth) }
            val t = p.style.top?.let { ctx.len(it, cbHeight) }
            val b = p.style.bottom?.let { ctx.len(it, cbHeight) }
            p.x = border[3] + when {
                l != null -> l + p.margin[3]
                r != null -> cbWidth - r - p.width - p.margin[1]
                else -> padding[3] + p.margin[3]
            }
            p.y = border[0] + when {
                t != null -> t + p.margin[0]
                b != null -> cbHeight - b - p.height - p.margin[2]
                else -> padding[0] + p.margin[0]
            }
        }
    }
}

/** A box whose content is boxes or lines of text: a block, a list item, an inline-block, a table cell. */
open class BlockBox(element: Element?, style: Style) : Box(element, style) {
    val children = ArrayList<Box>()
    var inline: InlineContent? = null

    /** The list marker's text, drawn outside the content box, and where its baseline is. */
    var marker: String? = null
    var markerStyle: Style? = null
    var markerLayout: StaticLayout? = null

    /** Whether margins of the boxes inside stay inside: inline-blocks, flex items, cells and the like. */
    var formattingRoot = false

    private var intrinsicCache: Pair<Float, Float>? = null

    override fun intrinsic(ctx: LayoutContext): Pair<Float, Float> {
        intrinsicCache?.let { return it }
        val reference = 0f
        var mn = 0f
        var mx = 0f
        inline?.intrinsic(ctx)?.let { (a, b) ->
            mn = a
            mx = b
        }
        for (c in children) {
            c.edges(ctx, reference)
            val (a, b) = c.intrinsic(ctx)
            val sw = c.specifiedWidth(ctx, reference)
            val e = c.horizontalEdges
            mn = max(mn, (sw ?: a) + e)
            mx = max(mx, (sw ?: b) + e)
        }
        specifiedWidth(ctx, reference)?.let {
            mn = it
            mx = it
        }
        return (mn to mx).also { intrinsicCache = it }
    }

    override fun layout(ctx: LayoutContext, available: Float) {
        width = available + border[1] + border[3] + padding[1] + padding[3]
        val cw = available
        var contentH = 0f
        firstBaseline = null
        val inl = inline
        if (inl != null) {
            inl.layout(ctx, cw, style)
            contentH = inl.height
            firstBaseline = inl.firstBaseline()?.let { it + contentTop }
        } else {
            contentH = layoutBlocks(ctx, cw)
            for (c in children) {
                val b = c.baseline() ?: continue
                firstBaseline = c.y + b
                break
            }
        }
        height = clampHeight(ctx, contentH, null) + border[0] + border[2] + padding[0] + padding[2]
        layoutMarker(ctx)
        layoutPositioned(ctx)
    }

    var firstBaseline: Float? = null

    override fun baseline(): Float? = firstBaseline

    /** Margins carried out of this box through its top and bottom edges, for collapsing with the boxes around it. */
    var collapsedTop = 0f
    var collapsedBottom = 0f
    var collapseThroughTop = false
    var collapseThroughBottom = false

    private fun layoutBlocks(ctx: LayoutContext, cw: Float): Float {
        var cursor = contentTop
        var pending = Margins()
        var first = true
        val topOpen = !formattingRoot && border[0] == 0f && padding[0] == 0f
        val bottomOpen = !formattingRoot && border[2] == 0f && padding[2] == 0f && style.height == null
        collapsedTop = margin[0]
        collapseThroughTop = false
        for (c in children) {
            c.edges(ctx, cw)
            layoutChild(ctx, c, cw)
            val childTop = if (c is BlockBox && !c.formattingRoot) c.collapsedTop else c.margin[0]
            val childBottom = if (c is BlockBox && !c.formattingRoot) c.collapsedBottom else c.margin[2]
            val empty = c.height == 0f && c is BlockBox && c.children.isEmpty() && (c.inline?.isEmpty() != false) && c.border[0] == 0f && c.border[2] == 0f && c.padding[0] == 0f && c.padding[2] == 0f
            if (first && topOpen) {
                // The first child's top margin goes out through ours.
                collapsedTop = Margins().add(margin[0]).add(childTop).value
                c.y = cursor
                if (empty) {
                    collapsedTop = Margins().add(collapsedTop).add(childBottom).value
                    continue
                }
                first = false
                cursor += c.height
                pending = Margins().add(childBottom)
                continue
            }
            if (first) {
                first = false
                c.y = cursor + childTop
                cursor = c.y + c.height
                pending = Margins().add(childBottom)
                continue
            }
            pending.add(childTop)
            if (empty) {
                pending.add(childBottom)
                c.y = cursor
                continue
            }
            c.y = cursor + pending.value
            cursor = c.y + c.height
            pending = Margins().add(childBottom)
        }
        collapsedBottom = margin[2]
        val end = if (bottomOpen && !first) {
            // The last child's bottom margin goes out through ours.
            collapsedBottom = Margins().add(margin[2]).add(pending.value).value
            cursor
        } else if (!first) cursor + pending.value else cursor
        if (first && topOpen && bottomOpen) {
            // Nothing inside: the box's own margins meet.
            collapseThroughTop = true
        }
        if (!topOpen) collapsedTop = margin[0]
        return end - contentTop
    }

    private fun layoutChild(ctx: LayoutContext, c: Box, cw: Float) {
        val sw = c.specifiedWidth(ctx, cw)
        val shrink = c is BlockBox && (c.style.widthKeyword != null || c is TableBox)
        val w = when {
            sw != null -> c.clampWidth(ctx, sw, cw)
            shrink -> {
                val (mn, mx) = c.intrinsic(ctx)
                val avail = cw - c.horizontalEdges
                c.clampWidth(ctx, if (c.style.widthKeyword == "min-content") mn else if (c.style.widthKeyword == "max-content") mx else min(max(mn, avail), mx), cw)
            }
            else -> c.clampWidth(ctx, cw - c.horizontalEdges, cw)
        }
        // Auto side margins centre a box narrower than its container.
        if (sw != null || shrink) {
            val free = cw - w - (c.horizontalEdges - c.margin[1] - c.margin[3])
            val autoL = c.style.margin[3] == null
            val autoR = c.style.margin[1] == null
            when {
                autoL && autoR -> {
                    c.margin[3] = max(0f, (free) / 2)
                    c.margin[1] = max(0f, free / 2)
                }
                autoL -> c.margin[3] = max(0f, free - c.margin[1])
            }
        }
        c.layout(ctx, w)
        val rtl = style.direction == "rtl"
        c.x = if (rtl) contentLeft + cw - c.width - c.margin[1] else contentLeft + c.margin[3]
        if (c.style.position == "relative") {
            c.style.left?.let { c.x += ctx.len(it, cw) } ?: c.style.right?.let { c.x -= ctx.len(it, cw) }
        }
    }

    private fun layoutMarker(ctx: LayoutContext) {
        val text = marker ?: return
        val ms = markerStyle ?: style
        val paint = TextPaint(ctx.paint)
        Fonts.apply(paint, ms, ctx.scale)
        markerLayout = StaticLayout.Builder.obtain(text, 0, text.length, paint, ceil(Layout.getDesiredWidth(text, paint)).toInt() + 1)
            .setIncludePad(false).build()
    }

    /** Where the marker's baseline sits: the first line's, or the top. */
    fun markerBaseline(ctx: LayoutContext): Float = firstBaseline ?: (contentTop + (markerLayout?.getLineBaseline(0)?.toFloat() ?: 0f))
}

/** Collapses margins as CSS does: the largest positive plus the most negative. */
class Margins {
    private var pos = 0f
    private var neg = 0f
    fun add(m: Float): Margins {
        if (m > 0) pos = max(pos, m) else neg = min(neg, m)
        return this
    }
    val value get() = pos + neg
}

/**
 * A flex container (and a grid one, which the entry uses only to centre one thing in): its items in
 * a row, wrapping if asked, grown, shrunk and aligned as flexbox does. A column is laid out as blocks.
 */
class FlexBox(element: Element?, style: Style) : BlockBox(element, style) {
    init {
        formattingRoot = true
    }

    private val row get() = !style.flexDirection.startsWith("column")
    private val grid get() = style.display.endsWith("grid")

    private fun items() = children.sortedBy { it.style.order }

    override fun intrinsic(ctx: LayoutContext): Pair<Float, Float> {
        val gap = ctx.len(style.columnGap, 0f)
        var mn = 0f
        var mx = 0f
        val list = items()
        for ((k, c) in list.withIndex()) {
            c.edges(ctx, 0f)
            val (a, b) = c.intrinsic(ctx)
            val sw = c.specifiedWidth(ctx, 0f)
            val e = c.horizontalEdges
            if (row && !grid) {
                mx += (sw ?: b) + e + if (k > 0) gap else 0f
                if (style.flexWrap) mn = max(mn, (sw ?: a) + e) else mn += (sw ?: a) + e + if (k > 0) gap else 0f
            } else {
                mx = max(mx, (sw ?: b) + e)
                mn = max(mn, (sw ?: a) + e)
            }
        }
        specifiedWidth(ctx, 0f)?.let { return it to it }
        return mn to mx
    }

    override fun layout(ctx: LayoutContext, available: Float) {
        width = available + border[1] + border[3] + padding[1] + padding[3]
        val cw = available
        val list = items()
        val contentH: Float = if (!row || grid) column(ctx, list, cw) else rowLayout(ctx, list, cw)
        height = clampHeight(ctx, contentH, null) + border[0] + border[2] + padding[0] + padding[2]
        // Items stretched to a definite height are laid out again with it.
        if (style.height != null && row && !grid) {
            val inner = contentHeight
            for (c in list) if (align(c) == "stretch" && c.style.height == null) {
                val h = inner - c.margin[0] - c.margin[2]
                if (h > c.height) stretch(ctx, c, h)
            }
        }
        layoutPositioned(ctx)
    }

    private fun align(c: Box): String {
        val self = c.style.alignSelf
        val a = if (self == "auto" || self == "normal") style.alignItems else self
        return when (a) {
            "normal" -> if (grid) "stretch" else "stretch"
            "start", "self-start" -> "flex-start"
            "end", "self-end" -> "flex-end"
            else -> a
        }
    }

    /** A column (or a grid of one track): items one under the other, aligned across. */
    private fun column(ctx: LayoutContext, list: List<Box>, cw: Float): Float {
        var cursor = contentTop
        val gap = ctx.len(style.rowGap, cw)
        firstBaseline = null
        for ((k, c) in list.withIndex()) {
            c.edges(ctx, cw)
            val (mn, mx) = c.intrinsic(ctx)
            val avail = cw - c.horizontalEdges
            val a = align(c)
            val justify = if (grid) style.justifyItems.let { if (it == "normal" || it == "legacy") "stretch" else it } else a
            val w = c.specifiedWidth(ctx, cw) ?: if (justify == "stretch") avail else min(max(mn, avail), mx)
            c.layout(ctx, c.clampWidth(ctx, w, cw))
            val free = cw - c.outerWidth
            c.x = contentLeft + c.margin[3] + when (justify) {
                "center" -> free / 2
                "flex-end", "end", "right" -> free
                else -> 0f
            }
            if (k > 0) cursor += gap
            c.y = cursor + c.margin[0]
            if (firstBaseline == null) c.baseline()?.let { firstBaseline = c.y + it }
            cursor = c.y + c.height + c.margin[2]
        }
        val content = cursor - contentTop
        // Grid's `align-items: center` and the like place the column inside a taller box.
        val target = clampHeight(ctx, content, null)
        if (target > content && list.isNotEmpty()) {
            val shift = when (if (grid) style.alignItems else style.justifyContent) {
                "center" -> (target - content) / 2
                "end", "flex-end" -> target - content
                else -> 0f
            }
            for (c in list) c.y += shift
            firstBaseline = firstBaseline?.plus(shift)
        }
        return content
    }

    private class Line(val items: List<Box>, var cross: Float = 0f, var baseline: Float = 0f)

    private fun rowLayout(ctx: LayoutContext, list: List<Box>, cw: Float): Float {
        val gap = ctx.len(style.columnGap, cw)
        val rowGap = ctx.len(style.rowGap, cw)
        // Each item's hypothetical size: its basis, or its widest.
        val basis = HashMap<Box, Float>()
        for (c in list) {
            c.edges(ctx, cw)
            val (_, mx) = c.intrinsic(ctx)
            val b = c.style.flexBasis?.let { ctx.len(it, cw) } ?: c.specifiedWidth(ctx, cw) ?: mx
            basis[c] = c.clampWidth(ctx, b, cw)
        }
        // Lines.
        val lines = ArrayList<Line>()
        var current = ArrayList<Box>()
        var used = 0f
        for (c in list) {
            val outer = basis[c]!! + c.horizontalEdges
            if (style.flexWrap && current.isNotEmpty() && used + gap + outer > cw + 0.5f) {
                lines += Line(current)
                current = ArrayList()
                used = 0f
            }
            used += (if (current.isEmpty()) 0f else gap) + outer
            current += c
        }
        if (current.isNotEmpty()) lines += Line(current)
        var cursor = contentTop
        firstBaseline = null
        for ((li, line) in lines.withIndex()) {
            val items = line.items
            val sizes = items.map { basis[it]!! }.toFloatArray()
            val outer = items.indices.sumOf { (sizes[it] + items[it].horizontalEdges).toDouble() }.toFloat() + gap * (items.size - 1)
            var free = cw - outer
            if (free > 0) {
                val grow = items.sumOf { it.style.flexGrow.toDouble() }.toFloat()
                if (grow > 0) for ((k, c) in items.withIndex()) sizes[k] += free * c.style.flexGrow / grow
            } else if (free < 0) {
                val weights = items.indices.map { items[it].style.flexShrink * sizes[it] }
                val total = weights.sum()
                if (total > 0) for ((k, c) in items.withIndex()) {
                    val (mn, _) = c.intrinsic(ctx)
                    val floor = c.style.minWidth?.let { ctx.len(it, cw) } ?: if (c.style.overflowHidden) 0f else mn
                    sizes[k] = max(floor, sizes[k] + free * weights[k] / total)
                }
            }
            for ((k, c) in items.withIndex()) c.layout(ctx, c.clampWidth(ctx, sizes[k], cw))
            val used2 = items.sumOf { it.outerWidth.toDouble() }.toFloat() + gap * (items.size - 1)
            free = cw - used2
            // Auto margins take the free space first.
            val autos = items.sumOf { c -> (if (c.style.margin[3] == null) 1 else 0) + (if (c.style.margin[1] == null) 1 else 0).toInt() }
            var x = contentLeft
            var between = gap
            if (autos > 0 && free > 0) {
                val each = free / autos
                for (c in items) {
                    if (c.style.margin[3] == null) c.margin[3] += each
                    if (c.style.margin[1] == null) c.margin[1] += each
                }
                free = 0f
            } else when (style.justifyContent) {
                "center" -> x += free / 2
                "flex-end", "end", "right" -> x += free
                "space-between" -> if (items.size > 1 && free > 0) between += free / (items.size - 1)
                "space-around" -> if (free > 0) {
                    x += free / items.size / 2
                    between += free / items.size
                }
                "space-evenly" -> if (free > 0) {
                    x += free / (items.size + 1)
                    between += free / (items.size + 1)
                }
            }
            // Cross size and baselines.
            var cross = 0f
            var maxAbove = 0f
            var maxBelow = 0f
            for (c in items) {
                cross = max(cross, c.outerHeight)
                if (align(c) == "baseline" || align(c) == "first baseline") {
                    val b = (c.baseline() ?: c.height) + c.margin[0]
                    maxAbove = max(maxAbove, b)
                    maxBelow = max(maxBelow, c.outerHeight - b)
                }
            }
            cross = max(cross, maxAbove + maxBelow)
            if (lines.size == 1 && style.height != null) cross = max(cross, clampHeight(ctx, 0f, null))
            if (li > 0) cursor += rowGap
            for (c in items) {
                c.x = x + c.margin[3]
                x = c.x + c.width + c.margin[1] + between
                val a = align(c)
                if (a == "stretch" && c.style.height == null) {
                    val h = cross - c.margin[0] - c.margin[2]
                    if (h > c.height + 0.5f) stretch(ctx, c, h)
                }
                val off = when (a) {
                    "center" -> (cross - c.outerHeight) / 2
                    "flex-end" -> cross - c.outerHeight
                    "baseline", "first baseline" -> maxAbove - ((c.baseline() ?: c.height) + c.margin[0])
                    else -> 0f
                }
                c.y = cursor + off + c.margin[0]
            }
            if (firstBaseline == null) {
                val withBaseline = items.firstOrNull { align(it) == "baseline" } ?: items.firstOrNull()
                withBaseline?.let { c -> firstBaseline = c.y + (c.baseline() ?: c.height) }
            }
            if (style.direction == "rtl") for (c in items) c.x = contentLeft + cw - (c.x - contentLeft) - c.width
            cursor += cross
        }
        return cursor - contentTop
    }

    /** Makes [c] [h] tall: its own content stays at the top, as a stretched item's does. */
    private fun stretch(ctx: LayoutContext, c: Box, h: Float) {
        val inner = h - c.border[0] - c.border[2] - c.padding[0] - c.padding[2]
        if (c is FlexBox && !c.row) {
            // A centred column inside the stretched box moves down with it.
            val old = c.contentHeight
            val shift = when (if (c.grid) c.style.alignItems else c.style.justifyContent) {
                "center" -> (inner - old) / 2
                "end", "flex-end" -> inner - old
                else -> 0f
            }
            if (shift > 0) for (k in c.children) k.y += shift
        } else if (c is FlexBox) {
            // Items aligned across a stretched row move with it.
            val old = c.contentHeight
            for (k in c.children) {
                val a = c.align(k)
                k.y += when (a) {
                    "center" -> (inner - old) / 2
                    "flex-end" -> inner - old
                    else -> 0f
                }
            }
        }
        c.height = h
        c.layoutPositioned(ctx)
    }
}

/** A table: rows of cells in columns as wide as their widest, as the browser's automatic table layout does. */
class TableBox(element: Element?, style: Style) : BlockBox(element, style) {
    class Cell(val box: BlockBox, val column: Int, val span: Int, val rowSpan: Int)
    class Row(val box: BlockBox?, val cells: List<Cell>)

    val rows = ArrayList<Row>()
    private var columns = FloatArray(0)

    init {
        formattingRoot = true
    }

    private val spacingX get() = if (style.borderCollapse) 0f else style.borderSpacingX
    private val spacingY get() = if (style.borderCollapse) 0f else style.borderSpacingY

    private fun columnCount() = rows.maxOfOrNull { r -> r.cells.maxOfOrNull { it.column + it.span } ?: 0 } ?: 0

    private fun widths(ctx: LayoutContext): Pair<FloatArray, FloatArray> {
        val n = columnCount()
        val mn = FloatArray(n)
        val mx = FloatArray(n)
        for (r in rows) for (c in r.cells) {
            c.box.edges(ctx, 0f)
            val (a, b) = c.box.intrinsic(ctx)
            val sw = c.box.specifiedWidth(ctx, 0f)
            val e = c.box.border[1] + c.box.border[3] + c.box.padding[1] + c.box.padding[3]
            val cellMin = (sw ?: a) + e
            val cellMax = max(sw ?: b, a) + e
            if (c.span == 1) {
                mn[c.column] = max(mn[c.column], cellMin)
                mx[c.column] = max(mx[c.column], cellMax)
            }
        }
        // Spanning cells widen the columns they cross, evenly.
        for (r in rows) for (c in r.cells) if (c.span > 1) {
            val (a, b) = c.box.intrinsic(ctx)
            val e = c.box.border[1] + c.box.border[3] + c.box.padding[1] + c.box.padding[3]
            val range = c.column until min(n, c.column + c.span)
            val haveMin = range.sumOf { mn[it].toDouble() }.toFloat() + spacingX * ctx.scale * (c.span - 1)
            val haveMax = range.sumOf { mx[it].toDouble() }.toFloat() + spacingX * ctx.scale * (c.span - 1)
            if (a + e > haveMin) range.forEach { mn[it] += (a + e - haveMin) / c.span }
            if (b + e > haveMax) range.forEach { mx[it] += (b + e - haveMax) / c.span }
        }
        for (k in 0 until n) mx[k] = max(mx[k], mn[k])
        return mn to mx
    }

    override fun intrinsic(ctx: LayoutContext): Pair<Float, Float> {
        val (mn, mx) = widths(ctx)
        val sp = ctx.px(spacingX) * (mn.size + 1)
        val e = border[1] + border[3] + padding[1] + padding[3]
        return (mn.sum() + sp + e - e) to (mx.sum() + sp)
    }

    override fun layout(ctx: LayoutContext, available: Float) {
        val (mn, mx) = widths(ctx)
        val n = mn.size
        val sx = ctx.px(spacingX)
        val sy = ctx.px(spacingY)
        val room = available - sx * (n + 1)
        columns = FloatArray(n)
        val sumMin = mn.sum()
        val sumMax = mx.sum()
        val fill = style.width != null
        for (k in 0 until n) columns[k] = when {
            sumMax <= room && !fill -> mx[k]
            sumMax <= room -> if (sumMax > 0) mx[k] + (room - sumMax) * mx[k] / sumMax else room / n
            sumMin >= room -> mn[k]
            else -> mn[k] + (room - sumMin) * (mx[k] - mn[k]) / max(1f, sumMax - sumMin)
        }
        val tableW = columns.sum() + sx * (n + 1)
        width = tableW + border[1] + border[3] + padding[1] + padding[3]
        var cursor = contentTop + sy
        val heights = FloatArray(rows.size)
        // Lay each cell out in its columns' width.
        for ((ri, r) in rows.withIndex()) {
            var h = 0f
            for (c in r.cells) {
                var w = sx * (c.span - 1)
                for (k in c.column until min(n, c.column + c.span)) w += columns[k]
                c.box.edges(ctx, tableW)
                c.box.layout(ctx, max(0f, w - c.box.border[1] - c.box.border[3] - c.box.padding[1] - c.box.padding[3]))
                if (c.rowSpan == 1) h = max(h, c.box.height)
            }
            r.box?.let { rb -> rb.edges(ctx, tableW) }
            heights[ri] = clampRow(ctx, r, h)
        }
        for ((ri, r) in rows.withIndex()) {
            val rowY = cursor
            for (c in r.cells) {
                var x = contentLeft + sx
                for (k in 0 until c.column) x += columns[k] + sx
                val spanH = (ri until min(rows.size, ri + c.rowSpan)).sumOf { heights[it].toDouble() }.toFloat() + sy * (c.rowSpan - 1)
                // The cell's box is as tall as its row; its content is aligned in it.
                val content = c.box.height
                val shift = when (c.box.style.verticalAlign) {
                    "top", "text-top" -> 0f
                    "bottom", "text-bottom" -> spanH - content
                    "baseline" -> 0f
                    else -> (spanH - content) / 2
                }
                c.box.x = x
                c.box.y = rowY
                c.box.height = spanH
                (c.box as BlockBox).shiftContent(shift)
                if (style.borderCollapse) {
                    // Collapsed borders overlap their neighbours'.
                    c.box.x -= c.box.border[3] / 2 * (if (c.column > 0) 1 else 0)
                }
            }
            r.box?.let { rb ->
                rb.x = contentLeft
                rb.y = rowY
                rb.width = tableW
                rb.height = heights[ri]
            }
            cursor += heights[ri] + sy
        }
        if (style.borderCollapse) collapseBorders()
        height = cursor - contentTop + border[0] + border[2] + padding[0] + padding[2]
        firstBaseline = rows.firstOrNull()?.cells?.firstOrNull()?.box?.let { b -> b.baseline()?.let { it + b.y } }
        layoutPositioned(ctx)
    }

    private fun clampRow(ctx: LayoutContext, r: Row, h: Float): Float {
        val rs = r.box?.style ?: return h
        return rs.height?.let { max(h, ctx.len(it, 0f)) } ?: h
    }

    /** With `border-collapse`, neighbouring cells share one border: each cell moves onto the one before it. */
    private fun collapseBorders() {
        for (r in rows) for (c in r.cells) {
            if (c.column > 0) {
                c.box.x -= c.box.border[3] / 2
            }
        }
        var k = 0
        for (r in rows) {
            if (k > 0) for (c in r.cells) c.box.y -= c.box.border[0] * k
            k++
        }
    }
}

/** Moves a box's content down by [dy] inside it: a table cell's vertical alignment. */
fun BlockBox.shiftContent(dy: Float) {
    if (dy == 0f) return
    for (c in children) c.y += dy
    inline?.let { it.offset += dy }
    firstBaseline = firstBaseline?.plus(dy)
}

/**
 * Inline content laid out in lines by Android's own text layout: text in its fonts, with what CSS
 * draws around and under it ([ranges]), and boxes that sit in a line like a character ([atoms]).
 */
class InlineContent(val owner: BlockBox) {
    val text = SpannableStringBuilder()

    /** An inline element (or a `::before`/`::after`) and the text it covers. */
    class Range(val element: Element?, val style: Style, val start: Int, var end: Int, val depth: Int, val left: Float, val right: Float)

    /** A box in a line: an inline-block, a picture, ruby. */
    class Atom(val box: Box, val at: Int) {
        var ascent = 0f
        var descent = 0f
    }

    val ranges = ArrayList<Range>()
    val atoms = ArrayList<Atom>()

    /** Runs of text by style, for line heights: the text's own font, not a fallback's. */
    class Run(val start: Int, val end: Int, val style: Style)

    val runs = ArrayList<Run>()
    var layout: StaticLayout? = null
    var height = 0f

    /** Where the lines start inside the owner (its content box's top, moved by a cell's alignment). */
    var offset = 0f

    fun isEmpty() = text.isEmpty()

    fun firstBaseline(): Float? = layout?.takeIf { it.lineCount > 0 }?.getLineBaseline(0)?.toFloat()

    private var built = false

    fun intrinsic(ctx: LayoutContext): Pair<Float, Float> {
        prepare(ctx)
        val paint = basePaint(ctx, owner.style)
        val max = maxLineWidth(ctx, paint)
        // The narrowest: the widest piece between two places a line may break.
        var min = 0f
        val s = text.toString()
        val breaks = BreakIterator.getLineInstance(Fonts.locale(owner.style.lang)?.get(0) ?: java.util.Locale.getDefault())
        breaks.setText(s)
        var start = breaks.first()
        var end = breaks.next()
        val nowrap = owner.style.whiteSpace == "nowrap" || owner.style.whiteSpace == "pre"
        if (nowrap) return max to max
        while (end != BreakIterator.DONE) {
            var e = end
            while (e > start && s[e - 1].isWhitespace()) e--
            if (e > start) min = max(min, Layout.getDesiredWidth(text, start, e, paint))
            start = end
            end = breaks.next()
        }
        for (a in atoms) {
            val (mn, _) = a.box.intrinsic(ctx)
            min = max(min, mn + a.box.margin[1] + a.box.margin[3])
        }
        return min(min, max) to max
    }

    private fun maxLineWidth(ctx: LayoutContext, paint: TextPaint): Float {
        if (text.isEmpty()) return 0f
        var widest = 0f
        var start = 0
        val s = text
        for (i in 0..s.length) {
            if (i == s.length || s[i] == '\n') {
                if (i > start) widest = max(widest, Layout.getDesiredWidth(s, start, i, paint))
                start = i + 1
            }
        }
        return ceil(widest)
    }

    private fun basePaint(ctx: LayoutContext, style: Style): TextPaint {
        val p = TextPaint(ctx.paint)
        Fonts.apply(p, style, ctx.scale)
        return p
    }

    /** Measures the boxes in the line, once, so the text can be measured with them. */
    fun prepare(ctx: LayoutContext) {
        if (built) return
        built = true
        for (a in atoms) {
            a.box.edges(ctx, 0f)
            val (mn, mx) = a.box.intrinsic(ctx)
            val w = a.box.specifiedWidth(ctx, 0f) ?: mx.coerceAtLeast(mn)
            a.box.layout(ctx, a.box.clampWidth(ctx, w, 0f))
            measureAtom(ctx, a)
        }
        // The spans that make the text measure as the CSS says.
        for (r in runs) text.setSpan(RunSpan(r.style, ctx.scale), r.start, r.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        for (a in atoms) text.setSpan(AtomSpan(a), a.at, a.at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(CssLines(this, ctx), 0, text.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
    }

    private fun measureAtom(ctx: LayoutContext, a: Atom) {
        val box = a.box
        val outer = box.outerHeight
        val parent = styleAt(a.at) ?: owner.style
        val fm = Fonts.metrics(parent, ctx.scale, ctx.paint)
        val base = when (box) {
            is ImageBox, is SvgBox -> box.height + box.margin[0]
            else -> if (box.style.overflowHidden) box.height + box.margin[0] else (box.baseline()?.let { it + box.margin[0] } ?: (box.height + box.margin[0]))
        }
        var above = base
        var below = outer - base
        when (box.style.verticalAlign) {
            "middle" -> {
                // Its middle on the parent's baseline plus half its x-height.
                val xh = parent.fontSize * ctx.scale * 0.26f
                above = outer / 2 + xh
                below = outer / 2 - xh
            }
            "text-top", "top" -> {
                above = -fm.ascent
                below = outer + fm.ascent
            }
            "text-bottom", "bottom" -> {
                below = fm.descent
                above = outer - fm.descent
            }
            "sub" -> {
                above -= parent.fontSize * ctx.scale * 0.2f
                below += parent.fontSize * ctx.scale * 0.2f
            }
            "super" -> {
                above += parent.fontSize * ctx.scale * 0.34f
                below -= parent.fontSize * ctx.scale * 0.34f
            }
            "length" -> {
                val v = ctx.len(box.style.verticalAlignLen, parent.lineHeight * ctx.scale)
                above += v
                below -= v
            }
        }
        a.ascent = above
        a.descent = below
    }

    /** The style of the innermost run or range at [at]. */
    fun styleAt(at: Int): Style? {
        var best: Range? = null
        for (r in ranges) if (at >= r.start && at < r.end && (best == null || r.depth >= best.depth)) best = r
        return best?.style
    }

    fun layout(ctx: LayoutContext, width: Float, block: Style) {
        prepare(ctx)
        val w = max(1, ceil(width).toInt())
        val paint = basePaint(ctx, block)
        val rtl = block.direction == "rtl"
        val align = when (block.textAlign) {
            "center" -> Layout.Alignment.ALIGN_CENTER
            "right" -> if (rtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE
            "left" -> if (rtl) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL
            "end" -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_NORMAL
        }
        val nowrap = block.whiteSpace == "nowrap" || block.whiteSpace == "pre"
        val layoutWidth = if (nowrap) max(w, ceil(maxLineWidth(ctx, paint)).toInt() + 1) else w
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, layoutWidth)
            .setAlignment(align)
            .setIncludePad(false)
            .setLineSpacing(0f, 1f)
            .setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .setTextDirection(if (rtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setUseLineSpacingFromFallbacks(false)
        if (block.textAlign == "justify") builder.setJustificationMode(LineBreaker.JUSTIFICATION_MODE_INTER_WORD)
        if (!block.textIndent.isZero) {
            val indent = ctx.len(block.textIndent, width).toInt()
            builder.setIndents(intArrayOf(indent, 0), null)
        }
        val l = builder.build()
        layout = l
        height = if (text.isEmpty()) 0f else l.height.toFloat()
        // Where each box of the line sits.
        for (a in atoms) {
            val line = l.getLineForOffset(a.at)
            val primary = l.getPrimaryHorizontal(a.at)
            val atomRtl = l.isRtlCharAt(a.at)
            val left = if (atomRtl) primary - a.box.outerWidth else primary
            a.box.x = left + a.box.margin[3] + owner.contentLeft
            a.box.y = l.getLineBaseline(line) - a.ascent + a.box.margin[0] + owner.contentTop
        }
    }

    /** The places of [start] to [end] on each line they cross, in the owner's coordinates: left, top, right, bottom, baseline. */
    fun rects(start: Int, end: Int, out: (line: Int, left: Float, right: Float) -> Unit) {
        val l = layout ?: return
        if (start >= end) return
        val first = l.getLineForOffset(start)
        val last = l.getLineForOffset(max(start, end - 1))
        for (line in first..last) {
            val ls = l.getLineStart(line)
            val le = l.getLineEnd(line)
            val s = max(start, ls)
            var e = min(end, le)
            // A space or line break ending the line is not drawn under.
            while (e > s && (text[e - 1] == '\n' || (e == le && text[e - 1] == ' '))) e--
            if (e <= s) continue
            val x0 = l.getPrimaryHorizontal(s)
            val x1 = if (e < le) l.getPrimaryHorizontal(e) else {
                if (l.getParagraphDirection(line) < 0) l.getLineLeft(line) else l.getLineRight(line).let { right ->
                    // The line's right edge counts its trailing space: measure the text instead.
                    x0 + Layout.getDesiredWidth(text, s, e, l.paint)
                }.let { if (it > l.getLineRight(line)) l.getLineRight(line) else it }
            }
            out(line, min(x0, x1), max(x0, x1))
        }
    }

    /** Makes text measure in its element's font: size, weight, language, spacing. */
    class RunSpan(private val style: Style, private val scale: Float) : MetricAffectingSpan() {
        override fun updateMeasureState(p: TextPaint) = Fonts.apply(p, style, scale)
        override fun updateDrawState(p: TextPaint) {
            Fonts.apply(p, style, scale)
        }
    }

    /** A box in a line: as wide as it is, as high above and below the baseline as it reaches. */
    class AtomSpan(private val atom: Atom) : ReplacementSpan() {
        override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
            fm?.let {
                it.ascent = -ceil(atom.ascent).toInt()
                it.top = it.ascent
                it.descent = ceil(atom.descent).toInt()
                it.bottom = it.descent
            }
            return ceil(atom.box.outerWidth).toInt()
        }

        // The box is drawn by the page, which knows where it is.
        override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) = Unit
    }

    /**
     * Gives each line the height CSS does: every inline box on it contributes its font's ascent
     * and descent plus half the leading its `line-height` leaves, around one baseline, and the block's
     * own (the strut) always does.
     */
    class CssLines(private val content: InlineContent, private val ctx: LayoutContext) : LineHeightSpan {
        override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, lineHeight: Int, fm: Paint.FontMetricsInt) {
            var above = 0f
            var below = 0f
            fun box(style: Style) {
                val m = Fonts.metrics(style, ctx.scale, ctx.paint)
                val a = -m.ascent
                val d = m.descent
                val lh = if (style.lineHeightNormal) a + d else style.lineHeight * ctx.scale
                val half = (lh - (a + d)) / 2
                above = max(above, a + half)
                below = max(below, d + half)
            }
            box(content.owner.style)
            for (r in content.runs) if (r.start < end && r.end > start) box(r.style)
            for (r in content.ranges) if (r.start < end && r.end > start) box(r.style)
            for (a in content.atoms) if (a.at in start until end) {
                above = max(above, a.ascent)
                below = max(below, a.descent)
            }
            fm.ascent = -ceil(above - 0.01f).toInt()
            fm.top = fm.ascent
            fm.descent = ceil(below - 0.01f).toInt()
            fm.bottom = fm.descent
        }
    }
}
