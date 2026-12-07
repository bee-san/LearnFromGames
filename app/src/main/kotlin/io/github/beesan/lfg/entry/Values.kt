// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.entry

import kotlin.math.roundToInt

/** A length: [px] plus [pct] percent of whatever it is measured against. CSS pixels. */
data class Len(val px: Float, val pct: Float = 0f) {
    fun of(reference: Float): Float = px + pct * reference / 100f
    val isZero get() = px == 0f && pct == 0f

    companion object {
        val ZERO = Len(0f)
    }
}

/** What a length is measured with: the element's font size, the root's, and the line height for `lh`. */
class Units(val em: Float, val rem: Float)

object Values {
    /** A length, or null when [text] is not one (including `auto`). Unitless 0 is a length. */
    fun length(text: String, u: Units): Len? {
        val t = text.trim().lowercase()
        if (t.isEmpty()) return null
        if (t.startsWith("calc(") || t.startsWith("min(") || t.startsWith("max(") || t.startsWith("clamp(")) return calc(t, u)
        return simple(t, u)
    }

    private fun simple(t: String, u: Units): Len? {
        var k = 0
        while (k < t.length && (t[k].isDigit() || t[k] == '.' || t[k] == '-' || t[k] == '+' || (t[k] == 'e' && k > 0 && k + 1 < t.length && (t[k + 1].isDigit() || t[k + 1] == '-')))) k++
        if (k == 0) return null
        val n = t.substring(0, k).toFloatOrNull() ?: return null
        return when (t.substring(k)) {
            "px" -> Len(n)
            "" -> if (n == 0f) Len.ZERO else null
            "em" -> Len(n * u.em)
            "rem" -> Len(n * u.rem)
            "%" -> Len(0f, n)
            "pt" -> Len(n * 4f / 3f)
            "pc" -> Len(n * 16f)
            "in" -> Len(n * 96f)
            "cm" -> Len(n * 96f / 2.54f)
            "mm" -> Len(n * 96f / 25.4f)
            "q" -> Len(n * 96f / 101.6f)
            "ex" -> Len(n * u.em * 0.5f)
            "ch" -> Len(n * u.em * 0.5f)
            "ic" -> Len(n * u.em)
            "lh" -> Len(n * u.em * 1.2f)
            "rlh" -> Len(n * u.rem * 1.2f)
            // The page is as wide as the view; the view's height is not known here, nor needed.
            "vw", "vh", "vmin", "vmax", "dvh", "svh", "lvh" -> Len(n * 3.6f)
            else -> null
        }
    }

    fun number(text: String): Float? {
        val t = text.trim()
        if (t.startsWith("calc(")) return calcNumber(t.substring(5, t.length - 1))
        return t.toFloatOrNull()
    }

    private fun calcNumber(t: String): Float? = try {
        val e = Calc(t, Units(16f, 16f))
        val v = e.sum()
        if (v.pct != 0f || v.unit) null else v.px
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun calc(t: String, u: Units): Len? = try {
        val v = Calc(t, u).sum()
        Len(v.px, v.pct)
    } catch (_: IllegalArgumentException) {
        null
    }

    /** `calc()`, `min()`, `max()` and `clamp()` over lengths and numbers. */
    private class Calc(private val s: String, private val u: Units) {
        class V(val px: Float, val pct: Float, val unit: Boolean)

        private var i = 0

        fun sum(): V {
            var v = product()
            while (true) {
                skip()
                if (i >= s.length) return v
                val c = s[i]
                if (c != '+' && c != '-') return v
                i++
                val r = product()
                v = if (c == '+') V(v.px + r.px, v.pct + r.pct, v.unit || r.unit) else V(v.px - r.px, v.pct - r.pct, v.unit || r.unit)
            }
        }

        private fun product(): V {
            var v = atom()
            while (true) {
                skip()
                if (i >= s.length) return v
                val c = s[i]
                if (c != '*' && c != '/') return v
                i++
                val r = atom()
                v = if (c == '*') {
                    if (!r.unit) V(v.px * r.px, v.pct * r.px, v.unit) else V(r.px * v.px, r.pct * v.px, true)
                } else {
                    if (r.unit || r.px == 0f) throw IllegalArgumentException("division")
                    V(v.px / r.px, v.pct / r.px, v.unit)
                }
            }
        }

        private fun atom(): V {
            skip()
            if (i >= s.length) throw IllegalArgumentException("end")
            if (s[i] == '(') {
                i++
                val v = sum()
                skip()
                if (i < s.length && s[i] == ')') i++
                return v
            }
            for (f in listOf("calc(", "min(", "max(", "clamp(")) {
                if (s.startsWith(f, i)) {
                    i += f.length
                    val args = ArrayList<V>()
                    while (true) {
                        args += sum()
                        skip()
                        if (i < s.length && s[i] == ',') {
                            i++
                            continue
                        }
                        if (i < s.length && s[i] == ')') i++
                        break
                    }
                    return when (f) {
                        "calc(" -> args[0]
                        "min(" -> args.minByOrNull { it.px + it.pct * 3.6f }!!
                        "max(" -> args.maxByOrNull { it.px + it.pct * 3.6f }!!
                        else -> if (args.size == 3) {
                            val mid = args[1].px + args[1].pct * 3.6f
                            when {
                                mid < args[0].px + args[0].pct * 3.6f -> args[0]
                                mid > args[2].px + args[2].pct * 3.6f -> args[2]
                                else -> args[1]
                            }
                        } else args[0]
                    }
                }
            }
            val start = i
            if (i < s.length && (s[i] == '-' || s[i] == '+')) i++
            while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '.' || s[i] == '%')) i++
            val token = s.substring(start, i)
            token.toFloatOrNull()?.let { return V(it, 0f, false) }
            val l = simple(token, u) ?: throw IllegalArgumentException(token)
            return V(l.px, l.pct, true)
        }

        private fun skip() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        init {
            // The outermost function's name, if any, is read by atom().
            if (!s.startsWith("calc(") && !s.startsWith("min(") && !s.startsWith("max(") && !s.startsWith("clamp(")) Unit
        }
    }

    /** Splits a value into its space-separated parts, keeping functions and quoted strings whole. */
    fun parts(text: String): List<String> {
        val out = ArrayList<String>()
        var depth = 0
        val cur = StringBuilder()
        var k = 0
        while (k < text.length) {
            val c = text[k]
            when {
                c == '"' || c == '\'' -> {
                    val end = text.indexOf(c, k + 1).let { if (it < 0) text.length - 1 else it }
                    cur.append(text, k, end + 1)
                    k = end + 1
                    continue
                }
                c == '(' -> depth++
                c == ')' -> depth--
                c.isWhitespace() && depth == 0 -> {
                    if (cur.isNotEmpty()) out += cur.toString()
                    cur.setLength(0)
                    k++
                    continue
                }
            }
            cur.append(c)
            k++
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }

    fun unquote(text: String): String {
        val t = text.trim()
        if (t.length >= 2 && (t[0] == '"' || t[0] == '\'') && t.last() == t[0]) {
            val inner = t.substring(1, t.length - 1)
            if ('\\' !in inner) return inner
            val out = StringBuilder()
            var k = 0
            while (k < inner.length) {
                val c = inner[k]
                if (c == '\\' && k + 1 < inner.length) {
                    var j = k + 1
                    val hex = StringBuilder()
                    while (j < inner.length && hex.length < 6 && inner[j].lowercaseChar() in "0123456789abcdef") hex.append(inner[j++])
                    if (hex.isNotEmpty()) {
                        out.appendCodePoint(hex.toString().toInt(16))
                        if (j < inner.length && inner[j] == ' ') j++
                        k = j
                    } else {
                        if (inner[k + 1] != '\n') out.append(inner[k + 1])
                        k += 2
                    }
                    continue
                }
                out.append(c)
                k++
            }
            return out.toString()
        }
        return t
    }

    /**
     * A colour as ARGB, or null when [text] is not one. [current] is `currentColor`;
     * [dark] picks the link colour for a dark page.
     */
    fun color(text: String, current: Int, dark: Boolean = false): Int? {
        val t = text.trim().lowercase()
        if (t.isEmpty()) return null
        if (t[0] == '#') return hex(t.substring(1))
        if (t == "currentcolor") return current
        if (t == "transparent") return 0
        if (t == "-webkit-link") return if (dark) 0xFF9E9EFF.toInt() else 0xFF0000EE.toInt()
        val paren = t.indexOf('(')
        if (paren > 0 && t.endsWith(")")) {
            val name = t.substring(0, paren)
            val inner = t.substring(paren + 1, t.length - 1)
            return when (name) {
                "rgb", "rgba" -> rgb(inner)
                "hsl", "hsla" -> hsl(inner)
                "color-mix" -> mix(inner, current, dark)
                "light-dark" -> CssParser.splitTop(inner, ',').let { if (it.size == 2) color(if (dark) it[1] else it[0], current, dark) else null }
                else -> null
            }
        }
        if (t in SYSTEM) return SYSTEM[t]!!(dark)
        return NAMED[t]
    }

    private val SYSTEM: Map<String, (Boolean) -> Int> = mapOf(
        "canvas" to { d -> if (d) 0xFF121212.toInt() else 0xFFFFFFFF.toInt() },
        "canvastext" to { d -> if (d) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() },
        "linktext" to { d -> if (d) 0xFF9E9EFF.toInt() else 0xFF0000EE.toInt() },
        "graytext" to { _ -> 0xFF808080.toInt() },
        "buttonface" to { d -> if (d) 0xFF6B6B6B.toInt() else 0xFFEFEFEF.toInt() },
        "buttontext" to { d -> if (d) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() },
        "field" to { d -> if (d) 0xFF3B3B3B.toInt() else 0xFFFFFFFF.toInt() },
        "fieldtext" to { d -> if (d) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() },
        "highlight" to { _ -> 0xFFB4D5FE.toInt() },
        "highlighttext" to { _ -> 0xFF000000.toInt() },
        "mark" to { _ -> 0xFFFFFF00.toInt() },
        "marktext" to { _ -> 0xFF000000.toInt() },
    )

    private fun hex(h: String): Int? {
        if (h.any { it.lowercaseChar() !in "0123456789abcdef" }) return null
        fun d(c: Char) = Character.digit(c, 16)
        return when (h.length) {
            3 -> argb(255, d(h[0]) * 17, d(h[1]) * 17, d(h[2]) * 17)
            4 -> argb(d(h[3]) * 17, d(h[0]) * 17, d(h[1]) * 17, d(h[2]) * 17)
            6 -> (0xFF000000.toInt() or h.toInt(16))
            8 -> {
                val v = h.toLong(16)
                (((v and 0xFF) shl 24) or (v shr 8)).toInt()
            }
            else -> null
        }
    }

    fun argb(a: Int, r: Int, g: Int, b: Int) = (a.coerceIn(0, 255) shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    /** The numbers of `rgb()`/`hsl()`, with commas or spaces and an alpha after `/`. */
    private fun args(inner: String): List<String> = inner.replace(",", " ").replace("/", " / ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    private fun alpha(parts: List<String>, index: Int): Int {
        val a = parts.getOrNull(index)?.takeIf { it != "/" } ?: parts.getOrNull(index + 1) ?: return 255
        return if (a.endsWith("%")) ((a.dropLast(1).toFloatOrNull() ?: 100f) * 2.55f).roundToInt() else ((a.toFloatOrNull() ?: 1f) * 255f).roundToInt()
    }

    private fun rgb(inner: String): Int? {
        val p = args(inner)
        if (p.size < 3) return null
        fun ch(s: String): Int? = if (s.endsWith("%")) s.dropLast(1).toFloatOrNull()?.let { (it * 2.55f).roundToInt() } else s.toFloatOrNull()?.roundToInt()
        val r = ch(p[0]) ?: return null
        val g = ch(p[1]) ?: return null
        val b = ch(p[2]) ?: return null
        val a = if (p.size > 3) alpha(p, 3) else 255
        return argb(a, r, g, b)
    }

    private fun hsl(inner: String): Int? {
        val p = args(inner)
        if (p.size < 3) return null
        val h = p[0].removeSuffix("deg").toFloatOrNull() ?: return null
        val s = (p[1].removeSuffix("%").toFloatOrNull() ?: return null) / 100f
        val l = (p[2].removeSuffix("%").toFloatOrNull() ?: return null) / 100f
        val a = if (p.size > 3) alpha(p, 3) else 255
        val c = (1 - kotlin.math.abs(2 * l - 1)) * s
        val hh = ((h % 360) + 360) % 360 / 60f
        val x = c * (1 - kotlin.math.abs(hh % 2 - 1))
        val (r, g, b) = when {
            hh < 1 -> Triple(c, x, 0f)
            hh < 2 -> Triple(x, c, 0f)
            hh < 3 -> Triple(0f, c, x)
            hh < 4 -> Triple(0f, x, c)
            hh < 5 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = l - c / 2
        return argb(a, ((r + m) * 255).roundToInt(), ((g + m) * 255).roundToInt(), ((b + m) * 255).roundToInt())
    }

    /** `color-mix(in srgb, a p%, b q%)`, mixed with premultiplied alpha as CSS says. */
    private fun mix(inner: String, current: Int, dark: Boolean): Int? {
        val args = CssParser.splitTop(inner, ',').map { it.trim() }
        if (args.size != 3) return null
        fun read(arg: String): Pair<Int, Float?>? {
            val parts = parts(arg)
            val pct = parts.lastOrNull()?.takeIf { it.endsWith("%") && parts.size > 1 }?.dropLast(1)?.toFloatOrNull()
            val colorText = if (pct != null) parts.dropLast(1).joinToString(" ") else arg
            return (color(colorText, current, dark) ?: return null) to pct
        }
        val (c1, p1) = read(args[1]) ?: return null
        val (c2, p2) = read(args[2]) ?: return null
        var w1 = p1 ?: (p2?.let { 100f - it } ?: 50f)
        var w2 = p2 ?: (100f - w1)
        val total = w1 + w2
        if (total <= 0f) return null
        val scale = if (total < 100f) total / 100f else 1f
        w1 /= total
        w2 /= total
        fun a(c: Int) = (c ushr 24) / 255f
        val a1 = a(c1)
        val a2 = a(c2)
        val alpha = a1 * w1 + a2 * w2
        if (alpha <= 0f) return 0
        fun ch(shift: Int): Int = (((c1 shr shift and 0xFF) * a1 * w1 + (c2 shr shift and 0xFF) * a2 * w2) / alpha).roundToInt()
        return argb((alpha * scale * 255f).roundToInt(), ch(16), ch(8), ch(0))
    }

    private val NAMED: Map<String, Int> = run {
        val table = "aliceblue f0f8ff antiquewhite faebd7 aqua 00ffff aquamarine 7fffd4 azure f0ffff beige f5f5dc bisque ffe4c4 black 000000 " +
            "blanchedalmond ffebcd blue 0000ff blueviolet 8a2be2 brown a52a2a burlywood deb887 cadetblue 5f9ea0 chartreuse 7fff00 " +
            "chocolate d2691e coral ff7f50 cornflowerblue 6495ed cornsilk fff8dc crimson dc143c cyan 00ffff darkblue 00008b darkcyan 008b8b " +
            "darkgoldenrod b8860b darkgray a9a9a9 darkgreen 006400 darkgrey a9a9a9 darkkhaki bdb76b darkmagenta 8b008b darkolivegreen 556b2f " +
            "darkorange ff8c00 darkorchid 9932cc darkred 8b0000 darksalmon e9967a darkseagreen 8fbc8f darkslateblue 483d8b darkslategray 2f4f4f " +
            "darkslategrey 2f4f4f darkturquoise 00ced1 darkviolet 9400d3 deeppink ff1493 deepskyblue 00bfff dimgray 696969 dimgrey 696969 " +
            "dodgerblue 1e90ff firebrick b22222 floralwhite fffaf0 forestgreen 228b22 fuchsia ff00ff gainsboro dcdcdc ghostwhite f8f8ff " +
            "gold ffd700 goldenrod daa520 gray 808080 green 008000 greenyellow adff2f grey 808080 honeydew f0fff0 hotpink ff69b4 " +
            "indianred cd5c5c indigo 4b0082 ivory fffff0 khaki f0e68c lavender e6e6fa lavenderblush fff0f5 lawngreen 7cfc00 lemonchiffon fffacd " +
            "lightblue add8e6 lightcoral f08080 lightcyan e0ffff lightgoldenrodyellow fafad2 lightgray d3d3d3 lightgreen 90ee90 lightgrey d3d3d3 " +
            "lightpink ffb6c1 lightsalmon ffa07a lightseagreen 20b2aa lightskyblue 87cefa lightslategray 778899 lightslategrey 778899 " +
            "lightsteelblue b0c4de lightyellow ffffe0 lime 00ff00 limegreen 32cd32 linen faf0e6 magenta ff00ff maroon 800000 " +
            "mediumaquamarine 66cdaa mediumblue 0000cd mediumorchid ba55d3 mediumpurple 9370db mediumseagreen 3cb371 mediumslateblue 7b68ee " +
            "mediumspringgreen 00fa9a mediumturquoise 48d1cc mediumvioletred c71585 midnightblue 191970 mintcream f5fffa mistyrose ffe4e1 " +
            "moccasin ffe4b5 navajowhite ffdead navy 000080 oldlace fdf5e6 olive 808000 olivedrab 6b8e23 orange ffa500 orangered ff4500 " +
            "orchid da70d6 palegoldenrod eee8aa palegreen 98fb98 paleturquoise afeeee palevioletred db7093 papayawhip ffefd5 peachpuff ffdab9 " +
            "peru cd853f pink ffc0cb plum dda0dd powderblue b0e0e6 purple 800080 rebeccapurple 663399 red ff0000 rosybrown bc8f8f " +
            "royalblue 4169e1 saddlebrown 8b4513 salmon fa8072 sandybrown f4a460 seagreen 2e8b57 seashell fff5ee sienna a0522d silver c0c0c0 " +
            "skyblue 87ceeb slateblue 6a5acd slategray 708090 slategrey 708090 snow fffafa springgreen 00ff7f steelblue 4682b4 tan d2b48c " +
            "teal 008080 thistle d8bfd8 tomato ff6347 turquoise 40e0d0 violet ee82ee wheat f5deb3 white ffffff whitesmoke f5f5f5 yellow ffff00 " +
            "yellowgreen 9acd32"
        val p = table.split(' ')
        val m = HashMap<String, Int>(p.size)
        var k = 0
        while (k + 1 < p.size) {
            m[p[k]] = 0xFF000000.toInt() or p[k + 1].toInt(16)
            k += 2
        }
        m
    }

    /** Fills in every `var(--name, fallback)` in [text] from [vars]; null when one has neither. */
    fun substitute(text: String, vars: Map<String, String>, depth: Int = 0): String? {
        if (depth > 16) return null
        val at = text.indexOf("var(")
        if (at < 0) return text
        // The matching parenthesis.
        var k = at + 4
        var nest = 1
        while (k < text.length && nest > 0) {
            when (text[k]) {
                '(' -> nest++
                ')' -> nest--
            }
            k++
        }
        if (nest != 0) return null
        val inner = text.substring(at + 4, k - 1)
        val comma = CssParser.splitTop(inner, ',')
        val name = comma[0].trim()
        val fallback = if (comma.size > 1) inner.substring(inner.indexOf(',') + 1).trim() else null
        val value = vars[name]?.let { substitute(it, vars, depth + 1) } ?: fallback?.let { substitute(it, vars, depth + 1) } ?: return null
        return substitute(text.substring(0, at) + value + text.substring(k), vars, depth + 1)
    }
}
