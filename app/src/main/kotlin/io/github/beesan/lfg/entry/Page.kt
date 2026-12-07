// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.entry

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import kotlin.math.max
import kotlin.math.min

/**
 * One page drawn natively: its markup ([doc]), its stylesheets, and once [lay] has run, its boxes.
 * Coordinates are the page's own, in screen pixels, from its top left corner.
 */
class Page(val doc: Element, private val sheets: List<Stylesheet>) {
    var root: BlockBox? = null
        private set
    var height = 0f
        private set

    /** What the page's ground is painted with: the root's background, or the body's (CSS's propagation to the canvas). */
    var ground = 0
        private set
    var groundGradient: Gradient? = null
        private set

    lateinit var ctx: LayoutContext
        private set
    private var cascade: Cascade? = null

    val body: Element? get() = doc.elements.firstOrNull { it.tag == "body" }

    /** Styles the page and lays it out [width] pixels wide; [scale] screen pixels a CSS pixel, text at [zoom]. */
    fun lay(width: Float, scale: Float, zoom: Float, dark: Boolean, images: (Element) -> Drawable?) {
        val c = Cascade(listOf(Cascade.uaSheet) + sheets, zoom, dark, width / scale)
        cascade = c
        c.style(doc)
        reground()
        relayout(width, scale, images)
    }

    /** Lays the page out again with the styles it has: a picture came in and has its size now. */
    fun relayout(width: Float, scale: Float, images: (Element) -> Drawable?) {
        val context = LayoutContext(scale, images)
        ctx = context
        val box = Builder(images).build(doc)
        box.edges(context, width)
        val w = box.specifiedWidth(context, width) ?: (width - box.horizontalEdges)
        box.layout(context, box.clampWidth(context, w, width))
        box.x = box.margin[3]
        box.y = box.margin[0]
        root = box
        var bottom = box.y + box.height + box.margin[2]
        // Boxes taken out of the flow can reach further down.
        walk { b, _, ay -> if (b.style.isAbsolute) bottom = max(bottom, ay + b.height + b.margin[2]) }
        height = bottom
    }

    /** The ground comes from the root element's background, or else the body's, and is then not painted on that element. */
    private fun reground() {
        val html = doc.style ?: return
        val from = if (html.background ushr 24 != 0 || html.gradient != null) html else body?.style?.takeIf { it.background ushr 24 != 0 || it.gradient != null }
        ground = from?.background ?: 0
        groundGradient = from?.gradient
        if (from != null) {
            from.background = 0
            from.gradient = null
        }
    }

    /** The style [e] has while pressed, or null when `:active` changes nothing painted of it. */
    fun pressedStyle(e: Element): Style? {
        val c = cascade ?: return null
        val parent = e.parent?.style ?: return null
        val now = e.style ?: return null
        val pressed = c.own(e, parent, doc.style?.fontSize ?: 16f)
        val differs = pressed.background != now.background || pressed.color != now.color || pressed.gradient != now.gradient ||
            pressed.opacity != now.opacity || pressed.shadows != now.shadows || (0..3).any { pressed.borderColor[it] != now.borderColor[it] || pressed.radius[it] != now.radius[it] }
        return if (differs) pressed else null
    }

    fun paint(canvas: Canvas, top: Float, bottom: Float, pressed: Map<Element, Style>) {
        val box = root ?: return
        Painter(ctx, pressed).paint(canvas, box, top, bottom)
    }

    /** Visits every box with its border box's corner on the page. */
    fun walk(visit: (Box, Float, Float) -> Unit) {
        val box = root ?: return
        walk(box, 0f, 0f, visit)
    }

    private fun walk(box: Box, ox: Float, oy: Float, visit: (Box, Float, Float) -> Unit) {
        val ax = ox + box.x
        val ay = oy + box.y
        visit(box, ax, ay)
        if (box is BlockBox) {
            for (c in box.children) walk(c, ax, ay, visit)
            box.inline?.atoms?.forEach { walk(it.box, ax, ay, visit) }
        }
        for (p in box.positioned) walk(p, ax, ay, visit)
    }

    /** Where [e]'s first box starts on the page, or, for an element inside a line, its first line's top. */
    fun topOf(e: Element): Float? {
        var found: Float? = null
        walk { b, _, ay -> if (found == null && b.element === e) found = ay }
        if (found != null) return found
        walk { b, _, ay ->
            if (found != null || b !is BlockBox) return@walk
            val content = b.inline ?: return@walk
            val r = content.ranges.firstOrNull { it.element === e } ?: return@walk
            val layout = content.layout ?: return@walk
            found = ay + b.contentTop + content.offset + layout.getLineTop(layout.getLineForOffset(r.start))
        }
        return found
    }

    /** What is under a point of the page: the element, and the text there if any. */
    class Hit(var element: Element?, val owner: BlockBox?, val content: InlineContent?, val offset: Int, val originX: Float, val originY: Float)

    fun hit(x: Float, y: Float): Hit? {
        val box = root ?: return null
        return hit(box, x, y, 0f, 0f)
    }

    private fun hit(box: Box, px: Float, py: Float, ox: Float, oy: Float): Hit? {
        val lx = px - box.x
        val ly = py - box.y
        val ax = ox + box.x
        val ay = oy + box.y
        val inside = lx >= 0f && ly >= 0f && lx <= box.width && ly <= box.height
        val style = box.style
        if (style.overflowHidden && !inside) return null
        if (style.display == "none") return null
        val own = box.element?.takeIf { style.pointerEvents && style.visible }
        fun fill(h: Hit): Hit {
            if (h.element == null && own != null) h.element = own
            return h
        }
        for (p in box.positioned.asReversed()) hit(p, lx, ly, ax, ay)?.let { return fill(it) }
        if (box is BlockBox) {
            box.inline?.let { content ->
                for (a in content.atoms.asReversed()) if (a.box !is SpacerBox) hit(a.box, lx, ly, ax, ay)?.let { return fill(it) }
            }
            for (c in box.children.asReversed()) hit(c, lx, ly, ax, ay)?.let { return fill(it) }
            box.inline?.let { content -> text(box, content, lx, ly, ax, ay)?.let { return fill(it) } }
        }
        return if (inside && own != null) Hit(own, null, null, -1, ax, ay) else null
    }

    private fun text(owner: BlockBox, content: InlineContent, lx: Float, ly: Float, ax: Float, ay: Float): Hit? {
        val layout = content.layout ?: return null
        val x = lx - owner.contentLeft
        val y = ly - owner.contentTop - content.offset
        if (y < 0f || y > layout.height || x < 0f || x > owner.contentWidth + 1f) return null
        val line = layout.getLineForVertical(y.toInt())
        val offset = layout.getOffsetForHorizontal(line, x)
        // The innermost inline element whose box (its text and its padding) is under the point.
        val painter = Painter(ctx)
        var element: Element? = null
        var depth = -1
        for (r in content.ranges) {
            val e = r.element ?: continue
            if (r.depth <= depth || !r.style.pointerEvents) continue
            var under = false
            painter.fragments(content, r, r.style) { f, _, _ -> if (!under && f.contains(x, y)) under = true }
            if (under) {
                element = e
                depth = r.depth
            }
        }
        val onText = x >= layout.getLineLeft(line) && x <= layout.getLineRight(line)
        if (element == null && !onText) return null
        return Hit(element, owner, content, offset, ax + owner.contentLeft, ay + owner.contentTop + content.offset)
    }

    /** The rectangles [start] to [end] of [content] cover on the page, a line at a time. */
    fun rects(content: InlineContent, start: Int, end: Int, originX: Float, originY: Float): List<RectF> {
        val layout = content.layout ?: return emptyList()
        val out = ArrayList<RectF>()
        content.rects(start, end) { line, left, right ->
            out += RectF(originX + left, originY + layout.getLineTop(line), originX + right, originY + layout.getLineBottom(line))
        }
        return out
    }

    /** Every element that does something when tapped, with where it is: for TalkBack. */
    fun actions(): List<Pair<Element, RectF>> {
        val out = ArrayList<Pair<Element, RectF>>()
        val seen = HashSet<Element>()
        fun actionable(e: Element) = (e.tag == "a" && e.attrs.containsKey("href")) || e.attrs.containsKey("onclick") || (e.tag == "summary")
        walk { b, ax, ay ->
            val e = b.element
            if (e != null && actionable(e) && seen.add(e) && b.width > 0f && b.height > 0f) out += e to RectF(ax, ay, ax + b.width, ay + b.height)
            if (b is BlockBox) {
                val content = b.inline ?: return@walk
                val p = Painter(ctx)
                for (r in content.ranges) {
                    val re = r.element ?: continue
                    if (!actionable(re) || !seen.add(re)) continue
                    var bounds: RectF? = null
                    p.fragments(content, r, r.style) { f, _, _ ->
                        val moved = RectF(f).apply { offset(ax + b.contentLeft, ay + b.contentTop + content.offset) }
                        bounds = bounds?.apply { union(moved) } ?: moved
                    }
                    bounds?.let { out += re to it }
                }
            }
        }
        return out
    }

    /** Each block of text with where it is: what TalkBack reads between the buttons. */
    fun texts(): List<Pair<String, RectF>> {
        val out = ArrayList<Pair<String, RectF>>()
        walk { b, ax, ay ->
            if (b !is BlockBox) return@walk
            val content = b.inline ?: return@walk
            val t = content.text.toString().replace("￼", "").trim()
            if (t.isNotEmpty() && b.style.visible) out += t to RectF(ax, ay, ax + b.width, ay + max(b.height, 1f))
        }
        return out
    }
}

/** A picture that is an SVG file, drawn with the page's own SVG painter. */
class SvgDrawable(private val svg: Element, private val scale: Float) : Drawable() {
    private val box: FloatArray? = svg.attrs["viewBox"]?.trim()?.split(Regex("[\\s,]+"))?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 4 && it[2] > 0 && it[3] > 0 }?.toFloatArray()
    private fun size(name: String, fallback: Float): Float = svg.attrs[name]?.trim()?.removeSuffix("px")?.toFloatOrNull() ?: fallback

    private val w = size("width", box?.get(2) ?: 300f)
    private val h = size("height", box?.get(3) ?: 150f)

    override fun getIntrinsicWidth() = (w).toInt()
    override fun getIntrinsicHeight() = (h).toInt()

    override fun draw(canvas: Canvas) {
        val b = bounds
        canvas.save()
        canvas.translate(b.left.toFloat(), b.top.toFloat())
        Svg.draw(canvas, svg, b.width().toFloat(), b.height().toFloat(), box ?: floatArrayOf(0f, 0f, w, h), scale)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        /** An SVG file's picture, or null when it is not one. */
        fun parse(text: String, dark: Boolean): SvgDrawable? {
            val doc = Html.document(text)
            var svg: Element? = null
            doc.walk { if (svg == null && it.tag == "svg") svg = it }
            val root = svg ?: return null
            val css = buildString { root.walk { if (it.tag == "style") append(it.textContent()).append('\n') } }
            val sheets = if (css.isBlank()) listOf(Cascade.uaSheet) else listOf(Cascade.uaSheet, Stylesheet.parse(css))
            Cascade(sheets, 1f, dark, 300f).style(doc)
            return SvgDrawable(root, 1f)
        }
    }
}

