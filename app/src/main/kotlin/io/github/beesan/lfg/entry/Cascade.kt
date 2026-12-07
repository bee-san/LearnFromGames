// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.entry

/**
 * Gives every element of a page its computed [Style] from the browser's own stylesheet ([UA]), the
 * page's stylesheets and each element's `style` attribute, in CSS's order: origin and importance,
 * then specificity, then which came last. [zoom] is the WebView's `textZoom`: every font size that is
 * not relative to another grows by it. [dark] is the page's `color-scheme`, for `prefers-color-scheme`
 * and the browser's own colours.
 */
class Cascade(private val sheets: List<Stylesheet>, private val zoom: Float, private val dark: Boolean, private val widthCss: Float) {
    private val root = Style()

    private class Match(val declaration: Declaration, val priority: Int, val specificity: Int, val order: Int)

    fun style(doc: Element) {
        root.fontSize = 16f * zoom
        root.dark = dark
        root.color = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        style(doc, root, rootFont = 16f * zoom)
    }

    /** Styles [e] and everything under it, [parent] being the style it inherits from. */
    fun style(e: Element, parent: Style, rootFont: Float) {
        val own = ArrayList<Match>()
        var before: ArrayList<Match>? = null
        var after: ArrayList<Match>? = null
        var marker: ArrayList<Match>? = null
        val candidates = ArrayList<Rule>()
        for ((origin, sheet) in sheets.withIndex()) {
            candidates.clear()
            sheet.candidates(e, candidates)
            val isUa = origin == 0
            for (rule in candidates) {
                if (rule.media.isNotEmpty() && !rule.media.all { media(it) }) continue
                if (!rule.selector.matches(e)) continue
                val into = when (rule.selector.element) {
                    null -> own
                    "before" -> before ?: ArrayList<Match>().also { before = it }
                    "after" -> after ?: ArrayList<Match>().also { after = it }
                    "marker" -> marker ?: ArrayList<Match>().also { marker = it }
                    else -> continue
                }
                for (d in rule.declarations) {
                    into += Match(d, priority(isUa, d.important), rule.selector.specificity, rule.order)
                }
            }
        }
        e.attrs["style"]?.let { inline ->
            for (d in CssParser.inline(inline)) own += Match(d, priority(false, d.important), Int.MAX_VALUE, Int.MAX_VALUE)
        }
        val style = compute(e, own, parent, rootFont, pseudo = false)
        e.style = style
        e.before = before?.let { compute(e, it, style, rootFont, pseudo = true) }?.takeIf { it.content != null }
        e.after = after?.let { compute(e, it, style, rootFont, pseudo = true) }?.takeIf { it.content != null }
        e.marker = marker?.let { compute(e, it, style, rootFont, pseudo = true) }
        val font = if (e.parent == null) style.fontSize else rootFont
        for (c in e.children) if (c is Element) style(c, style, font)
    }

    /** [e]'s own style alone, from [parent]'s, leaving its children as they are: what it looks like while pressed. */
    fun own(e: Element, parent: Style, rootFont: Float): Style {
        val own = ArrayList<Match>()
        val candidates = ArrayList<Rule>()
        for ((origin, sheet) in sheets.withIndex()) {
            candidates.clear()
            sheet.candidates(e, candidates)
            for (rule in candidates) {
                if (rule.selector.element != null) continue
                if (rule.media.isNotEmpty() && !rule.media.all { media(it) }) continue
                if (!rule.selector.matches(e)) continue
                for (d in rule.declarations) own += Match(d, priority(origin == 0, d.important), rule.selector.specificity, rule.order)
            }
        }
        e.attrs["style"]?.let { inline ->
            for (d in CssParser.inline(inline)) own += Match(d, priority(false, d.important), Int.MAX_VALUE, Int.MAX_VALUE)
        }
        return compute(e, own, parent, rootFont, pseudo = false)
    }

    private fun priority(ua: Boolean, important: Boolean) = when {
        ua && !important -> 0
        !important -> 1
        !ua -> 2
        else -> 3
    }

    /** Whether a `@media` condition holds for this page. */
    fun media(condition: String): Boolean {
        val c = condition.trim().lowercase()
        if (c.isEmpty() || c == "all" || c == "screen") return true
        if (c == "print" || c == "not all" || c == "speech") return false
        // "a, b": either.
        if (',' in c) return c.split(',').any { media(it) }
        if (c.startsWith("not ")) return !media(c.substring(4))
        if (c.startsWith("only ")) return media(c.substring(5))
        return c.split(Regex("\\s+and\\s+")).all { part ->
            val p = part.trim().removePrefix("(").removeSuffix(")").trim()
            if (p == "screen" || p == "all") return@all true
            if (p == "print") return@all false
            val colon = p.indexOf(':')
            if (colon < 0) return@all p in setOf("color", "hover", "pointer", "any-pointer", "any-hover")
            val name = p.substring(0, colon).trim()
            val value = p.substring(colon + 1).trim()
            fun px(v: String) = Values.length(v, Units(16f, 16f))?.px
            when (name) {
                "prefers-color-scheme" -> (value == "dark") == dark
                "min-width" -> px(value)?.let { widthCss >= it } ?: false
                "max-width" -> px(value)?.let { widthCss <= it } ?: false
                "orientation" -> value == "portrait"
                "prefers-reduced-motion" -> value == "no-preference"
                "prefers-contrast" -> value == "no-preference"
                "hover", "any-hover" -> value == "none"
                "pointer", "any-pointer" -> value == "coarse"
                "min-resolution", "max-resolution", "min-height", "max-height" -> true
                else -> false
            }
        }
    }

    private fun compute(e: Element, matches: List<Match>, parent: Style, rootFont: Float, pseudo: Boolean): Style {
        val s = Style()
        s.inheritFrom(parent)
        if (!pseudo) e.attrs["lang"]?.let { if (it.isNotEmpty()) s.lang = it }
        val sorted = matches.sortedWith(compareBy<Match>({ it.priority }, { it.specificity }, { it.order }))
        // Custom properties first: they are inherited and filled in where they are used.
        var vars: MutableMap<String, String>? = null
        for (m in sorted) {
            val d = m.declaration
            if (!d.name.startsWith("--")) continue
            if (vars == null) vars = HashMap(parent.vars)
            vars[d.name] = d.value
        }
        if (vars != null) {
            // A custom property's own var() is filled in now, from those around it.
            val done = HashMap<String, String>(vars.size)
            for ((k, v) in vars) Values.substitute(v, vars)?.let { done[k] = it }
            s.vars = done
        }
        // The last value of each property wins; shorthands are opened into their longhands where they stand.
        val values = LinkedHashMap<String, String>()
        for (m in sorted) {
            val d = m.declaration
            if (d.name.startsWith("--")) continue
            val v = if ("var(" in d.value) Values.substitute(d.value, s.vars) ?: continue else d.value
            Shorthands.expand(d.name, v, values)
        }
        // SVG shapes: a property set by a rule wins over the element's own attribute of that name.
        if (!pseudo && e.tag in SVG_SHAPES) e.styledProperties = values.keys.toSet()
        if (values.isEmpty() && !pseudo) {
            s.decorations = parent.decorations
            return s
        }
        // Font size first: `em` everywhere else is the element's own.
        values["font-size"]?.let { fontSize(it, parent, rootFont)?.let { px -> s.fontSize = px } }
        values["font-family"]?.let { s.family = it }
        val u = Units(s.fontSize, rootFont)
        values["color"]?.let { v -> keyword(v, { s.color = parent.color }, { s.color = if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }) { Values.color(v, parent.color, dark)?.let { s.color = it } } }
        for ((name, value) in values) {
            if (name == "font-size" || name == "color" || name == "font-family") continue
            apply(s, name, value.trim(), parent, u)
        }
        val own = values["text-decoration-line"]
        val line = own?.takeIf { it != "none" } ?: ""
        // An atomic inline box (inline-block, inline-flex) and a positioned one keep the lines of the boxes outside them off their text.
        val propagated = if (s.isAtomicInline || s.isAbsolute) emptyList() else parent.decorations
        s.decorations = if (line.isEmpty()) propagated else propagated + Decoration(
            underline = "underline" in line, overline = "overline" in line, through = "line-through" in line,
            style = s.decorationStyle, color = s.decorationColor ?: s.color, thickness = s.decorationThickness, offset = s.decorationOffset,
        )
        return s
    }

    private inline fun keyword(v: String, inherit: () -> Unit, initial: () -> Unit, otherwise: () -> Unit) {
        when (v.trim().lowercase()) {
            "inherit" -> inherit()
            "initial", "revert", "revert-layer" -> initial()
            "unset" -> inherit()
            else -> otherwise()
        }
    }

    private fun fontSize(v: String, parent: Style, rootFont: Float): Float? {
        val t = v.trim().lowercase()
        // Keywords and absolute sizes grow with the zoom; sizes relative to the parent's already have.
        return when (t) {
            "inherit", "unset" -> parent.fontSize
            "initial", "medium" -> 16f * zoom
            "xx-small" -> 9f * zoom
            "x-small" -> 10f * zoom
            "small" -> 13f * zoom
            "large" -> 18f * zoom
            "x-large" -> 24f * zoom
            "xx-large" -> 32f * zoom
            "xxx-large" -> 48f * zoom
            "smaller" -> parent.fontSize / 1.2f
            "larger" -> parent.fontSize * 1.2f
            else -> {
                val l = Values.length(t, Units(parent.fontSize, rootFont)) ?: return null
                val px = l.of(parent.fontSize)
                // An absolute part (px) is zoomed; em, rem and % of the parent already were.
                if (t.endsWith("px") || t.endsWith("pt") || t.endsWith("in") || t.endsWith("cm") || t.endsWith("mm")) px * zoom else px
            }
        }.coerceAtLeast(0f)
    }

    private fun apply(s: Style, name: String, v: String, parent: Style, u: Units) {
        val lower = v.lowercase()
        if (lower == "inherit" || lower == "initial" || lower == "unset" || lower == "revert") {
            inheritOrInitial(s, name, lower, parent)
            return
        }
        fun len(t: String = v) = Values.length(t, u)
        fun color(t: String = v) = Values.color(t, s.color, dark)
        when (name) {
            "display" -> s.display = lower
            "position" -> s.position = lower
            "top" -> s.top = len()
            "right" -> s.right = len()
            "bottom" -> s.bottom = len()
            "left" -> s.left = len()
            "width" -> if (lower in WIDTH_KEYWORDS) { s.widthKeyword = lower; s.width = null } else { s.widthKeyword = null; s.width = len() }
            "height" -> s.height = len()
            "min-width" -> s.minWidth = len()
            "max-width" -> s.maxWidth = len()
            "min-height" -> s.minHeight = len()
            "max-height" -> s.maxHeight = len()
            "inline-size" -> apply(s, "width", v, parent, u)
            "block-size" -> apply(s, "height", v, parent, u)
            "margin-top" -> s.margin[0] = len()
            "margin-right" -> s.margin[1] = len()
            "margin-bottom" -> s.margin[2] = len()
            "margin-left" -> s.margin[3] = len()
            "margin-block-start" -> s.margin[0] = len()
            "margin-block-end" -> s.margin[2] = len()
            "margin-inline-start" -> s.margin[3] = len()
            "margin-inline-end" -> s.margin[1] = len()
            "padding-top" -> len()?.let { s.padding[0] = it }
            "padding-right" -> len()?.let { s.padding[1] = it }
            "padding-bottom" -> len()?.let { s.padding[2] = it }
            "padding-left" -> len()?.let { s.padding[3] = it }
            "padding-block-start" -> len()?.let { s.padding[0] = it }
            "padding-block-end" -> len()?.let { s.padding[2] = it }
            "padding-inline-start" -> len()?.let { s.padding[3] = it }
            "padding-inline-end" -> len()?.let { s.padding[1] = it }
            "border-top-width", "border-right-width", "border-bottom-width", "border-left-width" ->
                borderWidth(v, u)?.let { s.borderWidth[side(name)] = it }
            "border-top-style", "border-right-style", "border-bottom-style", "border-left-style" -> s.borderStyle[side(name)] = lower
            "border-top-color", "border-right-color", "border-bottom-color", "border-left-color" -> s.borderColor[side(name)] = if (lower == "currentcolor") null else color()
            "border-top-left-radius" -> radius(v, u)?.let { s.radius[0] = it }
            "border-top-right-radius" -> radius(v, u)?.let { s.radius[1] = it }
            "border-bottom-right-radius" -> radius(v, u)?.let { s.radius[2] = it }
            "border-bottom-left-radius" -> radius(v, u)?.let { s.radius[3] = it }
            "background-color" -> color()?.let { s.background = it }
            "background-image" -> s.gradient = gradient(v, s)
            "box-shadow" -> s.shadows = if (lower == "none") emptyList() else CssParser.splitTop(v, ',').mapNotNull { shadow(it, u, s) }
            "overflow-x", "overflow-y", "overflow" -> s.overflowHidden = lower == "hidden" || lower == "clip" || lower == "auto" || lower == "scroll"
            "opacity" -> Values.number(v.removeSuffix("%"))?.let { s.opacity = if (v.endsWith("%")) it / 100f else it }
            "transform" -> s.rotate = rotation(lower)
            "vertical-align" -> {
                val l = len()
                if (l != null) {
                    s.verticalAlign = "length"
                    s.verticalAlignLen = l
                } else s.verticalAlign = lower
            }
            "flex-direction" -> s.flexDirection = lower
            "flex-wrap" -> s.flexWrap = lower == "wrap" || lower == "wrap-reverse"
            "justify-content" -> s.justifyContent = lower.removePrefix("safe ").removePrefix("unsafe ")
            "align-items" -> s.alignItems = lower.removePrefix("safe ").removePrefix("unsafe ")
            "align-self" -> s.alignSelf = lower
            "justify-items" -> s.justifyItems = lower
            "flex-grow" -> Values.number(v)?.let { s.flexGrow = it }
            "flex-shrink" -> Values.number(v)?.let { s.flexShrink = it }
            "flex-basis" -> s.flexBasis = if (lower == "auto" || lower == "content") null else len()
            "row-gap" -> s.rowGap = if (lower == "normal") Len.ZERO else len() ?: Len.ZERO
            "column-gap" -> s.columnGap = if (lower == "normal") Len.ZERO else len() ?: Len.ZERO
            "order" -> v.toIntOrNull()?.let { s.order = it }
            "content" -> s.content = if (lower == "none" || lower == "normal") null else v
            "text-decoration-line" -> s.decorationLine = lower
            "text-decoration-style" -> s.decorationStyle = lower
            "text-decoration-color" -> s.decorationColor = if (lower == "currentcolor") null else color()
            "text-decoration-thickness" -> s.decorationThickness = if (lower == "auto" || lower == "from-font") null else len()
            "text-underline-offset" -> s.decorationOffset = if (lower == "auto") null else len()
            "clip-path" -> s.clipCircle = lower.startsWith("circle(")
            "box-sizing" -> s.borderBox = lower == "border-box"
            "float" -> s.float = lower
            "clear" -> s.clear = lower
            // Inherited.
            "font-weight" -> s.fontWeight = when (lower) {
                "normal" -> 400
                "bold" -> 700
                "bolder" -> when {
                    parent.fontWeight < 350 -> 400
                    parent.fontWeight < 550 -> 700
                    else -> 900
                }
                "lighter" -> when {
                    parent.fontWeight < 550 -> 100
                    parent.fontWeight < 750 -> 400
                    else -> 700
                }
                else -> v.toFloatOrNull()?.toInt()?.coerceIn(1, 1000) ?: s.fontWeight
            }
            "font-style" -> s.italic = lower.startsWith("italic") || lower.startsWith("oblique")
            "line-height" -> when {
                lower == "normal" -> {
                    s.lineHeightFactor = null
                    s.lineHeightPx = null
                }
                Values.number(v) != null -> {
                    s.lineHeightFactor = Values.number(v)
                    s.lineHeightPx = null
                }
                else -> len()?.let {
                    s.lineHeightPx = it.of(s.fontSize)
                    s.lineHeightFactor = null
                }
            }
            "letter-spacing" -> s.letterSpacing = if (lower == "normal") 0f else len()?.px ?: s.letterSpacing
            "word-spacing" -> s.wordSpacing = if (lower == "normal") 0f else len()?.px ?: s.wordSpacing
            "text-align" -> s.textAlign = when (lower) {
                "-webkit-center", "-internal-center" -> "center"
                "-webkit-left" -> "left"
                "-webkit-right" -> "right"
                "match-parent" -> parent.textAlign
                else -> lower
            }
            "white-space", "white-space-collapse" -> s.whiteSpace = lower
            "text-wrap", "text-wrap-mode" -> if (lower == "nowrap") s.whiteSpace = "nowrap"
            "text-transform" -> s.textTransform = lower
            "direction" -> s.direction = lower
            "list-style-type" -> s.listStyleType = if (v.startsWith("\"") || v.startsWith("'")) v else lower
            "list-style-position" -> s.listStylePosition = lower
            "visibility" -> s.visible = lower == "visible"
            "border-collapse" -> s.borderCollapse = lower == "collapse"
            "border-spacing" -> {
                val p = Values.parts(v).mapNotNull { len(it)?.px }
                if (p.isNotEmpty()) {
                    s.borderSpacingX = p[0]
                    s.borderSpacingY = p.getOrElse(1) { p[0] }
                }
            }
            "text-indent" -> len()?.let { s.textIndent = it }
            "word-break" -> s.wordBreak = lower
            "fill" -> s.fill = if (lower == "none") null else color()
            "stroke" -> s.stroke = if (lower == "none") null else color()
            "stroke-width" -> s.strokeWidth = len()?.px ?: Values.number(v) ?: s.strokeWidth
            "stroke-linecap" -> s.lineCap = lower
            "stroke-linejoin" -> s.lineJoin = lower
            "pointer-events" -> s.pointerEvents = lower != "none"
            "color-scheme" -> Unit
        }
    }

    private fun inheritOrInitial(s: Style, name: String, how: String, parent: Style) {
        // Everything inherited already came from the parent; `inherit` on a property that is not inherited is rare.
        val fresh = Style()
        val from = if (how == "inherit") parent else fresh
        when (name) {
            "display" -> s.display = from.display
            "background-color" -> s.background = from.background
            "background-image" -> s.gradient = from.gradient
            "margin-top" -> s.margin[0] = from.margin[0]
            "margin-right" -> s.margin[1] = from.margin[1]
            "margin-bottom" -> s.margin[2] = from.margin[2]
            "margin-left" -> s.margin[3] = from.margin[3]
            "padding-top" -> s.padding[0] = from.padding[0]
            "padding-right" -> s.padding[1] = from.padding[1]
            "padding-bottom" -> s.padding[2] = from.padding[2]
            "padding-left" -> s.padding[3] = from.padding[3]
            "font-weight" -> s.fontWeight = if (how == "inherit" || how == "unset") parent.fontWeight else 400
            "font-style" -> s.italic = if (how == "inherit" || how == "unset") parent.italic else false
            "line-height" -> if (how == "initial") {
                s.lineHeightFactor = null
                s.lineHeightPx = null
            }
            "white-space" -> s.whiteSpace = if (how == "initial") "normal" else parent.whiteSpace
            "text-align" -> s.textAlign = if (how == "initial") "start" else parent.textAlign
            "list-style-type" -> s.listStyleType = if (how == "initial") "disc" else parent.listStyleType
            "vertical-align" -> s.verticalAlign = from.verticalAlign
            "text-decoration-line" -> s.decorationLine = ""
            "border-top-color", "border-right-color", "border-bottom-color", "border-left-color" -> s.borderColor[side(name)] = from.borderColor[side(name)]
            "width" -> s.width = from.width
            "height" -> s.height = from.height
        }
    }

    private fun side(name: String) = when {
        "top" in name -> 0
        "right" in name -> 1
        "bottom" in name -> 2
        else -> 3
    }

    private fun borderWidth(v: String, u: Units): Float? = when (v.trim().lowercase()) {
        "thin" -> 1f
        "medium" -> 3f
        "thick" -> 5f
        else -> Values.length(v, u)?.px?.let { if (it > 0f && it < 1f) 1f else it }
    }

    private fun radius(v: String, u: Units): Len? = Values.parts(v).firstOrNull()?.let { Values.length(it, u) }

    private fun rotation(t: String): Float {
        val at = t.indexOf("rotate(")
        if (at < 0) return 0f
        val arg = t.substring(at + 7, t.indexOf(')', at).takeIf { it > 0 } ?: return 0f).trim()
        return when {
            arg.endsWith("deg") -> arg.dropLast(3).toFloatOrNull() ?: 0f
            arg.endsWith("turn") -> (arg.dropLast(4).toFloatOrNull() ?: 0f) * 360f
            arg.endsWith("rad") -> Math.toDegrees((arg.dropLast(3).toDoubleOrNull() ?: 0.0)).toFloat()
            else -> 0f
        }
    }

    private fun shadow(text: String, u: Units, s: Style): Shadow? {
        var inset = false
        var color: Int? = null
        val lengths = ArrayList<Float>()
        for (p in Values.parts(text.trim())) {
            if (p.equals("inset", ignoreCase = true)) {
                inset = true
                continue
            }
            val l = Values.length(p, u)
            if (l != null) lengths += l.px else Values.color(p, s.color, dark)?.let { color = it }
        }
        if (lengths.size < 2) return null
        return Shadow(lengths[0], lengths[1], lengths.getOrElse(2) { 0f }, lengths.getOrElse(3) { 0f }, color ?: s.color, inset)
    }

    private fun gradient(v: String, s: Style): Gradient? {
        val t = v.trim()
        val lower = t.lowercase()
        val radial = lower.startsWith("radial-gradient(") || lower.startsWith("repeating-radial-gradient(")
        val linear = lower.startsWith("linear-gradient(") || lower.startsWith("repeating-linear-gradient(")
        if (!radial && !linear) return null
        val inner = t.substring(t.indexOf('(') + 1, t.lastIndexOf(')'))
        val args = CssParser.splitTop(inner, ',').map { it.trim() }
        var angle = 180f
        val colors = ArrayList<Int>()
        val stops = ArrayList<Float>()
        for ((k, a) in args.withIndex()) {
            val parts = Values.parts(a)
            val c = Values.color(parts[0], s.color, dark)
            if (c == null) {
                if (k == 0 && linear) {
                    val al = a.lowercase()
                    angle = when {
                        al.endsWith("deg") -> al.dropLast(3).trim().toFloatOrNull() ?: angle
                        al == "to right" -> 90f
                        al == "to left" -> 270f
                        al == "to top" -> 0f
                        al == "to bottom" -> 180f
                        else -> angle
                    }
                }
                continue
            }
            colors += c
            stops += parts.getOrNull(1)?.let { p -> if (p.endsWith("%")) p.dropLast(1).toFloatOrNull()?.div(100f) else null } ?: Float.NaN
        }
        if (colors.isEmpty()) return null
        return Gradient(radial, angle, colors.toIntArray(), stops.toFloatArray())
    }

    companion object {
        private val SVG_SHAPES = setOf("path", "circle", "ellipse", "rect", "line", "polyline", "polygon", "g")
        private val WIDTH_KEYWORDS = setOf("fit-content", "max-content", "min-content", "-webkit-fit-content", "-moz-fit-content")

        /**
         * The browser's own stylesheet: what Chromium's `html.css` gives the elements an entry is made of.
         */
        const val UA = """
html,address,blockquote,body,dd,div,dl,dt,fieldset,form,h1,h2,h3,h4,h5,h6,ol,p,ul,center,dir,hr,menu,pre,article,aside,footer,header,hgroup,main,nav,section,details,summary,figure,figcaption,legend{display:block}
head,link,meta,script,style,title,template,rp,[hidden]{display:none}
body{margin:8px}
p,blockquote,figure,dl{margin-top:1em;margin-bottom:1em}
h1{font-size:2em;margin:.67em 0;font-weight:bold}
h2{font-size:1.5em;margin:.83em 0;font-weight:bold}
h3{font-size:1.17em;margin:1em 0;font-weight:bold}
h4,h5,h6{font-weight:bold;margin:1.33em 0}
ul,menu,dir{list-style-type:disc;margin-top:1em;margin-bottom:1em;padding-left:40px}
ol{list-style-type:decimal;margin-top:1em;margin-bottom:1em;padding-left:40px}
ul ul,ol ul,ul ol,ol ol,ul menu,ol menu{margin-top:0;margin-bottom:0}
ol ul,ul ul,menu ul,ol menu,ul menu{list-style-type:circle}
ol ol ul,ol ul ul,ul ol ul,ul ul ul{list-style-type:square}
li{display:list-item;text-align:match-parent}
table{display:table;border-collapse:separate;border-spacing:2px;box-sizing:border-box}
caption{display:table-caption;text-align:center}
thead{display:table-header-group;vertical-align:middle}
tbody{display:table-row-group;vertical-align:middle}
tfoot{display:table-footer-group;vertical-align:middle}
tr{display:table-row;vertical-align:inherit}
td,th{display:table-cell;vertical-align:inherit;padding:1px}
th{font-weight:bold;text-align:-internal-center}
col{display:table-column}
colgroup{display:table-column-group}
b,strong{font-weight:bolder}
i,em,cite,var,dfn{font-style:italic}
small{font-size:smaller}
big{font-size:larger}
sub{vertical-align:sub;font-size:smaller}
sup{vertical-align:super;font-size:smaller}
u,ins{text-decoration:underline}
s,strike,del{text-decoration:line-through}
code,kbd,samp,pre,tt{font-family:monospace}
pre{white-space:pre;margin:1em 0}
a:any-link{color:-webkit-link;text-decoration:underline}
ruby{display:ruby}
rt{display:ruby-text;line-height:normal;font-size:50%}
img,svg,video,canvas{display:inline}
svg:not(:root){overflow:hidden}
details>summary:first-of-type{display:list-item;list-style-type:disclosure-closed;list-style-position:inside}
details[open]>summary:first-of-type{list-style-type:disclosure-open}
hr{border-style:inset;border-width:1px;margin:.5em auto;color:gray}
mark{background-color:yellow;color:black}
"""

        val uaSheet: Stylesheet by lazy { Stylesheet.parse(UA) }
    }
}

/** Opens shorthand properties into their longhands, as the cascade needs them. */
object Shorthands {
    private val SIDES = listOf("top", "right", "bottom", "left")

    fun expand(name: String, value: String, out: MutableMap<String, String>) {
        val v = value.trim()
        val lower = v.lowercase()
        val global = lower == "inherit" || lower == "initial" || lower == "unset" || lower == "revert"
        when (name) {
            "margin", "padding" -> four(v, global).forEachIndexed { k, p -> out["$name-${SIDES[k]}"] = p }
            "margin-block", "padding-block" -> {
                val p = Values.parts(v)
                val base = name.substringBefore('-')
                out["$base-top"] = p.getOrElse(0) { v }
                out["$base-bottom"] = p.getOrElse(1) { p.getOrElse(0) { v } }
            }
            "margin-inline", "padding-inline" -> {
                val p = Values.parts(v)
                val base = name.substringBefore('-')
                out["$base-left"] = p.getOrElse(0) { v }
                out["$base-right"] = p.getOrElse(1) { p.getOrElse(0) { v } }
            }
            "inset" -> four(v, global).forEachIndexed { k, p -> out[SIDES[k]] = p }
            "border-width", "border-style", "border-color" -> {
                val what = name.substringAfter('-')
                four(v, global).forEachIndexed { k, p -> out["border-${SIDES[k]}-$what"] = p }
            }
            "border" -> {
                val (w, s, c) = border(v, global)
                for (side in SIDES) {
                    out["border-$side-width"] = w
                    out["border-$side-style"] = s
                    out["border-$side-color"] = c
                }
            }
            "border-top", "border-right", "border-bottom", "border-left" -> {
                val (w, s, c) = border(v, global)
                out["$name-width"] = w
                out["$name-style"] = s
                out["$name-color"] = c
            }
            "border-block", "border-inline" -> {
                val (w, s, c) = border(v, global)
                val sides = if (name == "border-block") listOf("top", "bottom") else listOf("left", "right")
                for (side in sides) {
                    out["border-$side-width"] = w
                    out["border-$side-style"] = s
                    out["border-$side-color"] = c
                }
            }
            "border-radius" -> {
                val horizontal = v.substringBefore('/').trim()
                val p = if (global) listOf(v, v, v, v) else Values.parts(horizontal)
                val tl = p.getOrElse(0) { "0" }
                val tr = p.getOrElse(1) { tl }
                val br = p.getOrElse(2) { tl }
                val bl = p.getOrElse(3) { tr }
                out["border-top-left-radius"] = tl
                out["border-top-right-radius"] = tr
                out["border-bottom-right-radius"] = br
                out["border-bottom-left-radius"] = bl
            }
            "background" -> {
                if (global) {
                    out["background-color"] = v
                    out["background-image"] = v
                    return
                }
                val layers = CssParser.splitTop(v, ',')
                val last = layers.last()
                var color = "transparent"
                var image = "none"
                for (p in Values.parts(last)) {
                    val pl = p.lowercase()
                    if (pl.contains("gradient(") || pl.startsWith("url(")) image = p
                    else if (Values.color(p, 0) != null) color = p
                }
                // A gradient in an earlier layer is drawn above the colour.
                if (layers.size > 1) layers.dropLast(1).firstOrNull { "gradient(" in it.lowercase() }?.let { image = it.trim() }
                out["background-color"] = color
                out["background-image"] = image
            }
            "font" -> font(v, out, global)
            "list-style" -> {
                if (global) {
                    out["list-style-type"] = v
                    out["list-style-position"] = v
                    return
                }
                for (p in Values.parts(v)) {
                    val pl = p.lowercase()
                    when {
                        pl == "inside" || pl == "outside" -> out["list-style-position"] = pl
                        pl.startsWith("url(") -> Unit
                        else -> out["list-style-type"] = p
                    }
                }
            }
            "flex" -> {
                val p = Values.parts(lower)
                when {
                    global -> {
                        out["flex-grow"] = v
                        out["flex-shrink"] = v
                        out["flex-basis"] = v
                    }
                    lower == "none" -> {
                        out["flex-grow"] = "0"
                        out["flex-shrink"] = "0"
                        out["flex-basis"] = "auto"
                    }
                    lower == "auto" -> {
                        out["flex-grow"] = "1"
                        out["flex-shrink"] = "1"
                        out["flex-basis"] = "auto"
                    }
                    else -> {
                        val numbers = p.filter { it.toFloatOrNull() != null }
                        val basis = p.firstOrNull { it.toFloatOrNull() == null } ?: if (numbers.isNotEmpty()) "0%" else "auto"
                        out["flex-grow"] = numbers.getOrElse(0) { "1" }
                        out["flex-shrink"] = numbers.getOrElse(1) { "1" }
                        out["flex-basis"] = basis
                    }
                }
            }
            "flex-flow" -> for (p in Values.parts(lower)) {
                if (p.startsWith("row") || p.startsWith("column")) out["flex-direction"] = p else out["flex-wrap"] = p
            }
            "gap", "grid-gap" -> {
                val p = Values.parts(v)
                out["row-gap"] = p.getOrElse(0) { v }
                out["column-gap"] = p.getOrElse(1) { p.getOrElse(0) { v } }
            }
            "place-items" -> {
                val p = Values.parts(lower)
                out["align-items"] = p.getOrElse(0) { lower }
                out["justify-items"] = p.getOrElse(1) { p.getOrElse(0) { lower } }
            }
            "place-content" -> {
                val p = Values.parts(lower)
                out["align-content"] = p.getOrElse(0) { lower }
                out["justify-content"] = p.getOrElse(1) { p.getOrElse(0) { lower } }
            }
            "text-decoration" -> {
                if (global) {
                    out["text-decoration-line"] = v
                    return
                }
                val lines = ArrayList<String>()
                var style: String? = null
                var color: String? = null
                var thickness: String? = null
                for (p in Values.parts(v)) {
                    when (val pl = p.lowercase()) {
                        "underline", "overline", "line-through", "none", "blink" -> lines += pl
                        "solid", "double", "dotted", "dashed", "wavy" -> style = pl
                        else -> if (Values.color(p, 0) != null || pl == "currentcolor") color = p else thickness = p
                    }
                }
                out["text-decoration-line"] = if (lines.isEmpty()) "none" else lines.joinToString(" ")
                out["text-decoration-style"] = style ?: "solid"
                out["text-decoration-color"] = color ?: "currentcolor"
                if (thickness != null) out["text-decoration-thickness"] = thickness
            }
            "overflow" -> {
                out["overflow-x"] = Values.parts(lower).getOrElse(0) { lower }
                out["overflow-y"] = Values.parts(lower).getOrElse(1) { Values.parts(lower).getOrElse(0) { lower } }
            }
            "white-space" -> out["white-space"] = lower
            "-webkit-text-decoration" -> expand("text-decoration", v, out)
            "-webkit-box-shadow" -> out["box-shadow"] = v
            "-webkit-transform" -> out["transform"] = v
            "-webkit-flex" -> expand("flex", v, out)
            "-webkit-box-sizing" -> out["box-sizing"] = v
            else -> out[name] = v
        }
    }

    private fun four(v: String, global: Boolean): List<String> {
        if (global) return listOf(v, v, v, v)
        val p = Values.parts(v)
        return when (p.size) {
            0 -> listOf("0", "0", "0", "0")
            1 -> listOf(p[0], p[0], p[0], p[0])
            2 -> listOf(p[0], p[1], p[0], p[1])
            3 -> listOf(p[0], p[1], p[2], p[1])
            else -> listOf(p[0], p[1], p[2], p[3])
        }
    }

    private val BORDER_STYLES = setOf("none", "hidden", "dotted", "dashed", "solid", "double", "groove", "ridge", "inset", "outset")

    private fun border(v: String, global: Boolean): Triple<String, String, String> {
        if (global) return Triple(v, v, v)
        var w = "medium"
        var s = "none"
        var c = "currentcolor"
        for (p in Values.parts(v)) {
            val pl = p.lowercase()
            when {
                pl in BORDER_STYLES -> s = pl
                pl == "thin" || pl == "medium" || pl == "thick" || Values.length(pl, Units(16f, 16f)) != null -> w = p
                else -> c = p
            }
        }
        return Triple(w, s, c)
    }

    /** `font: [style] [weight] size[/line-height] family`. */
    private fun font(v: String, out: MutableMap<String, String>, global: Boolean) {
        if (global) {
            for (k in listOf("font-style", "font-weight", "font-size", "line-height", "font-family")) out[k] = v
            return
        }
        val parts = Values.parts(v)
        var k = 0
        out["font-style"] = "normal"
        out["font-weight"] = "normal"
        out["line-height"] = "normal"
        while (k < parts.size) {
            val p = parts[k].lowercase()
            when {
                p == "italic" || p == "oblique" -> out["font-style"] = p
                p == "bold" || p == "bolder" || p == "lighter" || (p.toIntOrNull() != null && p.length == 3) -> out["font-weight"] = p
                p == "normal" || p == "small-caps" || p.startsWith("ultra") || p.endsWith("condensed") || p.endsWith("expanded") -> Unit
                else -> break
            }
            k++
        }
        if (k >= parts.size) return
        val size = parts[k]
        if ('/' in size) {
            out["font-size"] = size.substringBefore('/')
            out["line-height"] = size.substringAfter('/')
            k++
        } else {
            out["font-size"] = size
            k++
            if (k < parts.size && parts[k].startsWith("/")) {
                val lh = parts[k].removePrefix("/").ifEmpty { parts.getOrElse(++k) { "normal" } }
                out["line-height"] = lh
                k++
            }
        }
        if (k < parts.size) out["font-family"] = parts.subList(k, parts.size).joinToString(" ")
    }
}
