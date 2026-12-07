// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.entry

import android.graphics.drawable.Drawable
import android.text.Spanned
import kotlin.math.max

/** A picture from the dictionary's files, as `<img>` shows it: its own size, or the one its style gives, kept in proportion. */
class ImageBox(element: Element, style: Style, private val drawable: () -> Drawable?) : Box(element, style) {
    val picture: Drawable? get() = drawable()

    private fun natural(ctx: LayoutContext): Pair<Float, Float>? {
        val d = picture ?: return null
        val w = d.intrinsicWidth
        val h = d.intrinsicHeight
        if (w <= 0 || h <= 0) return null
        return ctx.px(w.toFloat()) to ctx.px(h.toFloat())
    }

    private fun size(ctx: LayoutContext, reference: Float): Pair<Float, Float> {
        val n = natural(ctx)
        val sw = style.width?.takeIf { it.pct == 0f || reference > 0f }?.let { ctx.len(it, reference) }
        val sh = style.height?.takeIf { it.pct == 0f }?.let { ctx.len(it, 0f) }
        val ratio = n?.let { it.second / it.first }
        var w = sw ?: sh?.let { h -> ratio?.let { h / it } } ?: n?.first ?: 0f
        var h = sh ?: sw?.let { ww -> ratio?.let { ww * it } } ?: n?.second ?: 0f
        // max-width: 100% with height: auto keeps the picture in proportion.
        style.maxWidth?.let { mw ->
            if (mw.pct == 0f || reference > 0f) {
                val limit = ctx.len(mw, reference)
                if (w > limit) {
                    if (sh == null || style.height == null) h = if (w > 0) h * limit / w else h
                    w = limit
                }
            }
        }
        return w to h
    }

    override fun intrinsic(ctx: LayoutContext): Pair<Float, Float> {
        val w = size(ctx, 0f).first
        return w to w
    }

    var reference = 0f

    override fun layout(ctx: LayoutContext, available: Float) {
        val (w, h) = size(ctx, reference)
        width = w + border[1] + border[3] + padding[1] + padding[3]
        height = h + border[0] + border[2] + padding[0] + padding[2]
    }
}

/** An inline SVG: the entry's icons and pitch graph. Its size is its style's, or its `width` and `height`, or CSS's 300 by 150. */
class SvgBox(element: Element, style: Style) : Box(element, style) {
    private fun size(ctx: LayoutContext): Pair<Float, Float> {
        val e = element!!
        val w = style.width?.let { ctx.len(it, 0f) } ?: e.attrs["width"]?.let { Values.length(it, Units(style.fontSize, 16f)) ?: it.toFloatOrNull()?.let { v -> Len(v) } }?.let { ctx.len(it, 0f) }
        val h = style.height?.let { ctx.len(it, 0f) } ?: e.attrs["height"]?.let { Values.length(it, Units(style.fontSize, 16f)) ?: it.toFloatOrNull()?.let { v -> Len(v) } }?.let { ctx.len(it, 0f) }
        val box = viewBox()
        return when {
            w != null && h != null -> w to h
            w != null -> w to (box?.let { w * it[3] / it[2] } ?: ctx.px(150f))
            h != null -> (box?.let { h * it[2] / it[3] } ?: ctx.px(300f)) to h
            else -> ctx.px(300f) to ctx.px(150f)
        }
    }

    fun viewBox(): FloatArray? = element!!.attrs["viewBox"]?.trim()?.split(Regex("[\\s,]+"))?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 4 && it[2] > 0 && it[3] > 0 }?.toFloatArray()

    override fun intrinsic(ctx: LayoutContext): Pair<Float, Float> {
        val w = size(ctx).first + border[1] + border[3] + padding[1] + padding[3]
        return w to w
    }

    override fun layout(ctx: LayoutContext, available: Float) {
        val (w, h) = size(ctx)
        width = w + border[1] + border[3] + padding[1] + padding[3]
        height = h + border[0] + border[2] + padding[0] + padding[2]
    }
}

/**
 * Ruby: each base with its reading centred over it, as one box in the line. The bases are text of
 * their own, so the headword's kanji links inside them are still tapped one by one.
 */
class RubyBox(element: Element, style: Style) : BlockBox(element, style) {
    class Pair2(val base: BlockBox, val text: BlockBox?)

    val pairs = ArrayList<Pair2>()
    private var baseLine = 0f

    init {
        formattingRoot = true
    }

    override fun intrinsic(ctx: LayoutContext): Pair<Float, Float> {
        var w = 0f
        for (p in pairs) {
            val b = p.base.intrinsic(ctx).second
            val t = p.text?.intrinsic(ctx)?.second ?: 0f
            w += max(b, t)
        }
        return w to w
    }

    override fun layout(ctx: LayoutContext, available: Float) {
        var x = 0f
        var rtHeight = 0f
        var above = 0f
        var below = 0f
        // Lay each part out at its own width.
        for (p in pairs) {
            p.base.edges(ctx, 0f)
            p.base.layout(ctx, p.base.intrinsic(ctx).second)
            p.text?.let {
                it.edges(ctx, 0f)
                it.layout(ctx, it.intrinsic(ctx).second)
                rtHeight = max(rtHeight, it.height)
            }
        }
        for (p in pairs) {
            val b = p.base
            val fm = Fonts.metrics(b.style, ctx.scale, ctx.paint)
            val baseline = b.baseline() ?: b.height
            // The reading sits on the top of the base's glyphs.
            val glyphTop = baseline + fm.ascent
            above = max(above, max(baseline, baseline - glyphTop + rtHeight))
            below = max(below, b.height - baseline)
        }
        for (p in pairs) {
            val b = p.base
            val w = max(b.width, p.text?.width ?: 0f)
            val baseline = b.baseline() ?: b.height
            b.x = x + (w - b.width) / 2
            b.y = above - baseline
            p.text?.let { t ->
                val fm = Fonts.metrics(b.style, ctx.scale, ctx.paint)
                t.x = x + (w - t.width) / 2
                t.y = above + fm.ascent - t.height
            }
            x += w
        }
        baseLine = above
        width = x
        height = above + below
        firstBaseline = above
    }

    override fun baseline(): Float = baseLine
}

/**
 * Turns a styled page into boxes, as a browser builds its layout tree: blocks and inline content,
 * anonymous blocks where they mix, flex items, table rows and cells, list markers, `::before` and
 * `::after`, and boxes taken out of the flow.
 */
class Builder(private val images: (Element) -> Drawable?) {
    /** Positioned boxes' containing blocks, innermost last. */
    private val positionedStack = ArrayList<Box>()

    fun build(root: Element): BlockBox {
        val style = root.style!!
        val box = BlockBox(root, style)
        box.formattingRoot = true
        positionedStack += box
        fill(box, root)
        positionedStack.clear()
        return box
    }

    /** A box for [e], by its display. */
    private fun make(e: Element, style: Style, blockify: Boolean = false): Box? {
        val display = style.display
        if (display == "none") return null
        val positioned = style.position != "static"
        val box: Box = when {
            e.tag == "img" -> ImageBox(e, style) { images(e) }
            e.tag == "svg" -> SvgBox(e, style)
            display == "ruby" && !blockify -> ruby(e, style)
            display == "flex" || display == "inline-flex" || display == "grid" || display == "inline-grid" -> FlexBox(e, style).also { flexItems(it, e) }
            display == "table" || display == "inline-table" -> TableBox(e, style).also { table(it, e) }
            else -> BlockBox(e, style).also { b ->
                b.formattingRoot = display == "inline-block" || display == "table-cell" || style.overflowHidden || blockify || display == "flow-root"
                if (display == "list-item") marker(b, e, style)
                if (positioned) positionedStack += b
                fill(b, e)
                if (positioned) positionedStack.removeAt(positionedStack.lastIndex)
            }
        }
        if (box is BlockBox && box !is RubyBox && box !is TableBox && box !is FlexBox) return box
        if (positioned && box is FlexBox) Unit
        return box
    }

    private fun marker(b: BlockBox, e: Element, style: Style) {
        val text = markerText(e, style) ?: return
        if (style.listStylePosition == "inside") {
            insideMarker = text
            insideStyle = e.marker ?: style
        } else {
            b.marker = text
            b.markerStyle = e.marker ?: style
        }
    }

    private var insideMarker: String? = null
    private var insideStyle: Style? = null

    /** The text of a list item's marker: its number or bullet, followed by a space as browsers draw it. */
    fun markerText(e: Element, style: Style): String? {
        val type = style.listStyleType
        if (type == "none") return null
        if (type.startsWith("\"") || type.startsWith("'")) return Values.unquote(type)
        val siblings = e.parent?.elements?.filter { it.style?.display == "list-item" } ?: listOf(e)
        val reversed = e.parent?.attrs?.containsKey("reversed") == true
        val start = e.parent?.attrs?.get("start")?.toIntOrNull() ?: if (reversed) siblings.size else 1
        val index = siblings.indexOf(e).coerceAtLeast(0)
        val n = e.attrs["value"]?.toIntOrNull() ?: if (reversed) start - index else start + index
        return when (type) {
            "disc" -> "• "
            "circle" -> "◦ "
            "square" -> "▪ "
            "disclosure-closed" -> "▸ "
            "disclosure-open" -> "▾ "
            "decimal" -> "$n. "
            "decimal-leading-zero" -> (if (n in 0..9) "0$n" else "$n") + ". "
            "lower-alpha", "lower-latin" -> alpha(n, 'a') + ". "
            "upper-alpha", "upper-latin" -> alpha(n, 'A') + ". "
            "lower-roman" -> roman(n).lowercase() + ". "
            "upper-roman" -> roman(n) + ". "
            "lower-greek" -> (if (n in 1..24) "αβγδεζηθικλμνξοπρστυφχψω"[n - 1].toString() else "$n") + ". "
            "cjk-decimal" -> n.toString().map { "〇一二三四五六七八九"[it - '0'] }.joinToString("") + "、"
            "cjk-ideographic", "trad-chinese-informal", "simp-chinese-informal", "japanese-informal" -> cjk(n) + "、"
            "hiragana" -> kana(n, "あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよらりるれろわゐゑをん") + "、"
            "katakana" -> kana(n, "アイウエオカキクケコサシスセソタチツテトナニヌネノハヒフヘホマミムメモヤユヨラリルレロワヰヱヲン") + "、"
            "hiragana-iroha" -> kana(n, "いろはにほへとちりぬるをわかよたれそつねならむうゐのおくやまけふこえてあさきゆめみしゑひもせす") + "、"
            "katakana-iroha" -> kana(n, "イロハニホヘトチリヌルヲワカヨタレソツネナラムウヰノオクヤマケフコエテアサキユメミシヱヒモセス") + "、"
            "circled-decimal" -> (if (n in 1..20) (0x2460 + n - 1).toChar().toString() else "$n") + " "
            else -> "$n. "
        }
    }

    private fun alpha(n: Int, a: Char): String {
        if (n <= 0) return n.toString()
        var v = n
        val sb = StringBuilder()
        while (v > 0) {
            v--
            sb.insert(0, a + v % 26)
            v /= 26
        }
        return sb.toString()
    }

    private fun roman(n: Int): String {
        if (n !in 1..3999) return n.toString()
        val values = intArrayOf(1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1)
        val names = arrayOf("M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I")
        var v = n
        val sb = StringBuilder()
        for (k in values.indices) while (v >= values[k]) {
            sb.append(names[k])
            v -= values[k]
        }
        return sb.toString()
    }

    private fun cjk(n: Int): String {
        if (n !in 1..99) return n.toString()
        val d = "〇一二三四五六七八九"
        return when {
            n < 10 -> d[n].toString()
            n == 10 -> "十"
            n < 20 -> "十" + d[n % 10]
            n % 10 == 0 -> d[n / 10] + "十"
            else -> d[n / 10] + "十" + d[n % 10]
        }
    }

    private fun kana(n: Int, set: String): String = if (n in 1..set.length) set[n - 1].toString() else n.toString()

    /** Fills a block container with [e]'s content: blocks, or lines of inline content, or both with anonymous blocks between. */
    private fun fill(box: BlockBox, e: Element) {
        val items = ArrayList<Any>()
        collect(e, items)
        // Items are boxes (block-level) and inline pieces; inline pieces between boxes make an anonymous block each.
        val hasBlock = items.any { it is Box }
        val marker = insideMarker
        val markerStyle = insideStyle
        insideMarker = null
        insideStyle = null
        if (!hasBlock) {
            val content = InlineBuilder(box).apply {
                if (marker != null) pseudo(marker, markerStyle!!)
                add(items)
            }.finish()
            if (content != null) box.inline = content
            return
        }
        var run = ArrayList<Any>()
        var first = true
        fun flush() {
            if (run.isEmpty() && !(first && marker != null)) return
            val anon = BlockBox(null, anonymous(box.style))
            val content = InlineBuilder(anon).apply {
                if (first && marker != null) pseudo(marker, markerStyle!!)
                add(run)
            }.finish()
            run = ArrayList()
            if (content != null) {
                anon.inline = content
                anon.parent = box
                box.children += anon
            }
            first = false
        }
        for (item in items) {
            if (item is Box) {
                flush()
                first = false
                item.parent = box
                box.children += item
            } else run += item
        }
        flush()
    }

    private fun anonymous(parent: Style): Style = Style().apply {
        inheritFrom(parent)
        display = "block"
        decorations = parent.decorations
    }

    /** One piece of inline content: text in the style of the element it is in. */
    private class Piece(val text: String, val style: Style)

    /** The start or end of an inline element, so its background, borders and links cover its text. */
    private class Open(val element: Element?, val style: Style)
    private object Close

    /** A box that sits in a line. */
    private class AtomItem(val box: Box)

    private object LineBreak

    /** Lists [e]'s content in order: block boxes, and the inline pieces between them. */
    private fun collect(e: Element, out: MutableList<Any>) {
        val style = e.style!!
        e.before?.let { pseudoItems(e, it, out) }
        for (node in e.children) {
            when (node) {
                is Text -> if (node.text.isNotEmpty()) out += Piece(node.text, style)
                is Element -> child(node, out)
            }
        }
        e.after?.let { pseudoItems(e, it, out) }
    }

    private fun child(c: Element, out: MutableList<Any>) {
        val s = c.style ?: return
        if (s.display == "none") return
        // A closed `details` shows its summary alone.
        val parent = c.parent
        if (parent != null && parent.tag == "details" && !(parent.opened ?: ("open" in parent.attrs))) {
            if (!(c.tag == "summary" && parent.elements.firstOrNull { it.tag == "summary" } === c)) return
        }
        if (c.tag == "br") {
            out += LineBreak
            return
        }
        if (s.display == "contents") {
            collect(c, out)
            return
        }
        if (s.isAbsolute) {
            val box = make(c, s, blockify = true) ?: return
            val cb = positionedStack.last()
            box.parent = cb
            cb.positioned += box
            return
        }
        if (s.isBlockLevel || s.float != "none" || (s.display == "inline" && hasBlockInside(c))) {
            make(c, s, blockify = s.display == "inline")?.let { out += it }
            return
        }
        if (s.isAtomicInline || c.tag == "img" || c.tag == "svg") {
            make(c, s)?.let { out += AtomItem(it) }
            return
        }
        // An inline element: its content joins the line.
        if (s.position == "relative") Unit
        out += Open(c, s)
        collect(c, out)
        out += Close
    }

    private fun hasBlockInside(e: Element): Boolean = e.children.any { it is Element && it.style?.let { s -> s.isBlockLevel && s.display != "none" && !s.isAbsolute } == true }

    private fun pseudoItems(e: Element, s: Style, out: MutableList<Any>) {
        val text = content(e, s.content ?: return)
        if (s.display == "none") return
        if (s.isBlockLevel) {
            val box = BlockBox(null, s)
            val content = InlineBuilder(box).apply { pseudo(text, s) }.finish()
            if (content != null) {
                box.inline = content
                out += box
            }
            return
        }
        out += Open(null, s)
        out += Piece(text, s)
        out += Close
    }

    /** What `content` puts in: its strings and `attr()`s; counters and quotes are left out. */
    private fun content(e: Element, value: String): String = buildString {
        for (p in Values.parts(value)) {
            when {
                p.startsWith("\"") || p.startsWith("'") -> append(Values.unquote(p))
                p.startsWith("attr(") -> append(e.attrs[p.substring(5, p.length - 1).trim()] ?: "")
                p == "open-quote" -> append('“')
                p == "close-quote" -> append('”')
            }
        }
    }

    private fun ruby(e: Element, style: Style): RubyBox {
        val box = RubyBox(e, style)
        var base = ArrayList<Node>()
        fun pair(rt: Element?) {
            if (base.isEmpty() && rt == null) return
            val b = BlockBox(null, anonymous(style))
            b.formattingRoot = true
            val content = InlineBuilder(b).apply {
                val items = ArrayList<Any>()
                for (n in base) when (n) {
                    is Text -> if (n.text.isNotEmpty()) items += Piece(n.text, style)
                    is Element -> child(n, items)
                }
                add(items)
            }.finish()
            b.inline = content
            b.parent = box
            val t = rt?.takeIf { it.style?.display != "none" }?.let { r ->
                val tb = BlockBox(r, r.style!!)
                tb.formattingRoot = true
                fill(tb, r)
                tb.parent = box
                tb
            }
            box.pairs += RubyBox.Pair2(b, t)
            base = ArrayList()
        }
        for (n in e.children) {
            if (n is Element && n.tag == "rt") pair(n)
            else if (n is Element && n.tag == "rp") continue
            else base += n
        }
        if (base.any { it !is Text || it.text.isNotBlank() }) pair(null)
        for (p in box.pairs) {
            p.text?.let { box.children += it }
            box.children += p.base
        }
        return box
    }

    /** Flex items: every element child its own (blockified), and each run of text between them one anonymous item. */
    private fun flexItems(box: FlexBox, e: Element) {
        var run = ArrayList<Any>()
        fun flush() {
            if (run.isEmpty()) return
            val anon = BlockBox(null, anonymous(box.style))
            anon.formattingRoot = true
            val content = InlineBuilder(anon).apply { add(run) }.finish()
            run = ArrayList()
            if (content != null) {
                anon.inline = content
                anon.parent = box
                box.children += anon
            }
        }
        val nodes = ArrayList<Any>()
        e.before?.let { pseudoItems(e, it, nodes) }
        for (n in e.children) nodes += n
        e.after?.let { pseudoItems(e, it, nodes) }
        for (n in nodes) {
            when (n) {
                is Text -> if (n.text.isNotEmpty()) run += Piece(n.text, e.style!!)
                is Element -> {
                    val s = n.style ?: continue
                    if (s.display == "none") continue
                    if (s.isAbsolute) {
                        child(n, run)
                        continue
                    }
                    flush()
                    val item = make(n, s, blockify = true) ?: continue
                    item.parent = box
                    box.children += item
                }
                is Box -> {
                    flush()
                    n.parent = box
                    box.children += n
                }
                else -> run += n
            }
        }
        flush()
    }

    private fun table(box: TableBox, e: Element) {
        val occupied = HashMap<Int, MutableSet<Int>>()
        var rowIndex = 0
        fun row(tr: Element) {
            val rs = tr.style ?: return
            if (rs.display == "none") return
            val rowBox = BlockBox(tr, rs)
            val cells = ArrayList<TableBox.Cell>()
            var col = 0
            for (td in tr.elements) {
                val cs = td.style ?: continue
                if (cs.display == "none") continue
                while (occupied[rowIndex]?.contains(col) == true) col++
                val span = td.attrs["colspan"]?.toIntOrNull()?.coerceIn(1, 100) ?: 1
                val rowSpan = td.attrs["rowspan"]?.toIntOrNull()?.coerceIn(1, 100) ?: 1
                val cell = BlockBox(td, cs)
                cell.formattingRoot = true
                fill(cell, td)
                cell.parent = box
                cells += TableBox.Cell(cell, col, span, rowSpan)
                for (r in rowIndex until rowIndex + rowSpan) for (k in col until col + span) occupied.getOrPut(r) { HashSet() }.add(k)
                col += span
            }
            rowBox.parent = box
            box.rows += TableBox.Row(rowBox, cells)
            rowIndex++
        }
        for (c in e.elements) {
            when (c.style?.display) {
                "table-row" -> row(c)
                "table-row-group", "table-header-group", "table-footer-group" -> c.elements.forEach { if (it.style?.display == "table-row") row(it) }
                "table-caption" -> Unit
                else -> if (c.tag == "tr") row(c)
            }
        }
        // Rows paint their backgrounds under the cells; cells are the table's children for painting and taps.
        for (r in box.rows) r.box?.let { box.children += it }
        for (r in box.rows) for (c in r.cells) box.children += c.box
    }

    /**
     * Gathers inline content into text with its spans, collapsing white space as CSS does: runs of
     * spaces and line breaks become one space, none at a line's start or end, except where
     * `white-space` keeps them.
     */
    private inner class InlineBuilder(private val owner: BlockBox) {
        private val content = InlineContent(owner)
        private val text get() = content.text
        private val open = ArrayList<InlineContent.Range>()

        /** Whether the last thing added was a space that a following one would collapse into, or the start of the line. */
        private var spaceBefore = true

        fun pseudo(t: String, s: Style) {
            val r = InlineContent.Range(null, s, text.length, text.length, open.size, 0f, 0f)
            appendText(t, s)
            r.end = text.length
            content.ranges += r
        }

        fun add(items: List<Any>) {
            for (item in items) when (item) {
                is Piece -> appendText(item.text, item.style)
                is Open -> {
                    val s = item.style
                    val left = s.margin[3]?.px ?: 0f
                    val right = s.margin[1]?.px ?: 0f
                    val r = InlineContent.Range(item.element, s, text.length, -1, open.size, left + s.border(3) + s.padding[3].px, right + s.border(1) + s.padding[1].px)
                    open += r
                    content.ranges += r
                    if (r.left > 0f) spacer(r.left, s)
                }
                is Close -> {
                    val r = open.removeAt(open.lastIndex)
                    if (r.right > 0f) spacer(r.right, r.style)
                    r.end = text.length
                }
                is AtomItem -> {
                    val at = text.length
                    text.append('￼')
                    content.atoms += InlineContent.Atom(item.box, at)
                    item.box.parent = owner
                    if (item.box is ImageBox) Unit
                    spaceBefore = false
                }
                is LineBreak -> {
                    trimTrailingSpace()
                    text.append('\n')
                    spaceBefore = true
                }
                is Box -> Unit
            }
        }

        /** Room for an inline element's padding, border and margin at either end, as wide as they are. */
        private fun spacer(cssWidth: Float, s: Style) {
            val at = text.length
            text.append('￼')
            val box = SpacerBox(s, cssWidth)
            content.atoms += InlineContent.Atom(box, at)
            spaceBefore = false
        }

        private fun appendText(raw: String, s: Style) {
            val ws = s.whiteSpace
            val keepSpaces = ws == "pre" || ws == "pre-wrap" || ws == "break-spaces"
            val keepBreaks = keepSpaces || ws == "pre-line"
            val start = text.length
            val t = transform(raw, s.textTransform)
            if (keepSpaces) {
                text.append(t)
                spaceBefore = t.endsWith("\n")
            } else {
                for (c in t) {
                    if (c == '\n' && keepBreaks) {
                        trimTrailingSpace()
                        text.append('\n')
                        spaceBefore = true
                        continue
                    }
                    if (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u000c') {
                        if (!spaceBefore) {
                            text.append(if (ws == "nowrap") ' ' else ' ')
                            spaceBefore = true
                        }
                        continue
                    }
                    text.append(c)
                    spaceBefore = false
                }
            }
            if (text.length > start) content.runs += InlineContent.Run(start, text.length, s)
        }

        private fun trimTrailingSpace() {
            if (text.isNotEmpty() && (text[text.length - 1] == ' ')) {
                text.delete(text.length - 1, text.length)
                // Runs and ranges ending past the end now end at it.
                for (k in content.runs.indices) {
                    val r = content.runs[k]
                    if (r.end > text.length) content.runs[k] = InlineContent.Run(r.start, text.length, r.style)
                }
            }
        }

        private fun transform(t: String, how: String) = when (how) {
            "uppercase" -> t.uppercase()
            "lowercase" -> t.lowercase()
            "capitalize" -> t.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }
            else -> t
        }

        fun finish(): InlineContent? {
            trimTrailingSpace()
            for (r in open) r.end = text.length
            content.runs.removeAll { it.start >= it.end }
            if (text.isEmpty()) return null
            // Nothing but white space makes no line.
            if (content.atoms.isEmpty() && text.isBlank()) return null
            return content
        }
    }
}

/** The room an inline element's padding, border and margin take at one end of it: nothing is drawn there by itself. */
class SpacerBox(style: Style, private val cssWidth: Float) : Box(null, style) {
    override fun intrinsic(ctx: LayoutContext): Pair<Float, Float> = ctx.px(cssWidth).let { it to it }
    override fun layout(ctx: LayoutContext, available: Float) {
        width = ctx.px(cssWidth)
        height = 0f
    }
    override fun baseline(): Float = 0f
}

@Suppress("unused")
private fun Spanned.noop() = Unit
