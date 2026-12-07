// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.entry

/**
 * The stylesheets of an entry's page, read as a browser reads them: rules and their selectors,
 * nested rules (`&`), `@media` and `@supports`, declarations with `!important`. Values stay text
 * until [Cascade] computes them, so `var()` is filled in where it is used, as CSS does.
 */
class Declaration(val name: String, val value: String, val important: Boolean)

class Rule(
    val selector: Selector,
    val declarations: List<Declaration>,
    /** The rule's place among all rules: a later one wins a tie. */
    val order: Int,
    /** `@media` conditions this rule is inside, every one of which must hold. */
    val media: List<String>,
)

class Stylesheet(val rules: List<Rule>) {
    /** Rules by the most telling part of their last compound, so an element is tried only against rules that may match it. */
    val byId = HashMap<String, MutableList<Rule>>()
    val byClass = HashMap<String, MutableList<Rule>>()
    val byAttr = HashMap<String, MutableList<Rule>>()
    val byTag = HashMap<String, MutableList<Rule>>()
    val universal = ArrayList<Rule>()

    /** Whether any rule depends on `:active`, so a press needs styles again. */
    val hasActive: Boolean

    init {
        var active = false
        for (r in rules) {
            val last = r.selector.compounds.last()
            when {
                last.id != null -> byId.getOrPut(last.id) { ArrayList() }.add(r)
                last.classes.isNotEmpty() -> byClass.getOrPut(last.classes[0]) { ArrayList() }.add(r)
                last.attrs.isNotEmpty() -> byAttr.getOrPut(last.attrs[0].name) { ArrayList() }.add(r)
                last.tag != null -> byTag.getOrPut(last.tag) { ArrayList() }.add(r)
                else -> universal += r
            }
            if (r.selector.usesActive) active = true
        }
        hasActive = active
    }

    /** The rules that may match [e], in no particular order. */
    fun candidates(e: Element, out: MutableList<Rule>) {
        e.attrs["id"]?.let { id -> byId[id]?.let { out.addAll(it) } }
        if (byClass.isNotEmpty()) for (c in e.classes) byClass[c]?.let { out.addAll(it) }
        if (byAttr.isNotEmpty()) for (a in e.attrs.keys) byAttr[a]?.let { out.addAll(it) }
        byTag[e.tag]?.let { out.addAll(it) }
        out.addAll(universal)
    }

    companion object {
        fun parse(css: String, startOrder: Int = 0): Stylesheet = Stylesheet(CssParser(css, startOrder).parse())
    }
}

class CssParser(css: String, private var order: Int = 0) {
    private val text = stripComments(css)
    private var i = 0
    private val rules = ArrayList<Rule>()

    fun parse(): List<Rule> {
        block(parents = null, media = emptyList())
        rules.sortBy { it.order }
        return rules
    }

    /**
     * Reads statements up to the end of the current block (or of the text): rules, at-rules and,
     * inside a rule ([parents] its selectors), declarations, which it returns.
     */
    private fun block(parents: List<String>?, media: List<String>): List<Declaration> {
        val declarations = ArrayList<Declaration>()
        while (true) {
            skipSpace()
            if (i >= text.length) return declarations
            val c = text[i]
            if (c == '}') {
                i++
                if (parents != null || media.isNotEmpty()) return declarations
                continue
            }
            if (c == ';') {
                i++
                continue
            }
            val start = i
            val stop = scanStatement()
            if (stop < text.length && text[stop] == '{') {
                val prelude = text.substring(start, stop).trim()
                i = stop + 1
                val at = prelude.lowercase()
                when {
                    at.startsWith("@media") || at.startsWith("@supports") || at.startsWith("@layer") || at.startsWith("@container") -> {
                        val condition = when {
                            at.startsWith("@media") -> prelude.substring(6).trim()
                            at.startsWith("@supports") -> if (prelude.substring(9).trim().startsWith("not", ignoreCase = true)) "not all" else null
                            at.startsWith("@container") -> "not all"
                            else -> null
                        }
                        val inner = media + listOfNotNull(condition)
                        // Declarations straight inside a conditional rule nested in a style rule belong to that rule.
                        val reserved = order++
                        val own = block(parents, if (inner.isEmpty()) listOf("all") else inner)
                        if (parents != null) addRules(parents, own, inner, reserved)
                    }
                    prelude.startsWith("@") -> skipBlock()
                    else -> {
                        val selectors = resolve(splitSelectors(prelude), parents)
                        // A rule's own declarations come before the rules nested in it.
                        val reserved = order++
                        val own = block(selectors, media)
                        addRules(selectors, own, media, reserved)
                    }
                }
            } else {
                val statement = text.substring(start, stop).trim()
                i = if (stop < text.length && text[stop] == ';') stop + 1 else stop
                if (statement.startsWith("@")) continue
                if (parents != null) declaration(statement)?.let { declarations += it }
            }
        }
    }

    private fun addRules(selectors: List<String>, declarations: List<Declaration>, media: List<String>, at: Int) {
        if (declarations.isEmpty()) return
        val real = media.filter { it != "all" }
        for (s in selectors) Selector.parse(s)?.let { rules += Rule(it, declarations, at, real) }
    }

    private fun resolve(selectors: List<String>, parents: List<String>?): List<String> {
        if (parents == null) return selectors
        val out = ArrayList<String>()
        for (p in parents) for (s in selectors) {
            out += if ('&' in s) s.replace("&", p) else "$p $s"
        }
        return out
    }

    /** The end of the statement starting here: the index of its '{', ';' or the closing '}'. */
    private fun scanStatement(): Int {
        var k = i
        var paren = 0
        var bracket = 0
        while (k < text.length) {
            val c = text[k]
            when (c) {
                '"', '\'' -> {
                    val end = text.indexOf(c, k + 1)
                    k = if (end < 0) text.length else end + 1
                    continue
                }
                '(' -> paren++
                ')' -> if (paren > 0) paren--
                '[' -> bracket++
                ']' -> if (bracket > 0) bracket--
                '{' -> if (paren == 0 && bracket == 0) return k
                ';' -> if (paren == 0 && bracket == 0) return k
                '}' -> if (paren == 0 && bracket == 0) return k
            }
            k++
        }
        return k
    }

    private fun skipBlock() {
        var depth = 1
        while (i < text.length && depth > 0) {
            when (text[i]) {
                '{' -> depth++
                '}' -> depth--
                '"', '\'' -> {
                    val end = text.indexOf(text[i], i + 1)
                    if (end > 0) i = end
                }
            }
            i++
        }
    }

    private fun skipSpace() {
        while (i < text.length && text[i].isWhitespace()) i++
    }

    companion object {
        fun stripComments(css: String): String {
            if ("/*" !in css) return css
            val out = StringBuilder(css.length)
            var k = 0
            while (k < css.length) {
                val c = css[k]
                if (c == '"' || c == '\'') {
                    val end = css.indexOf(c, k + 1)
                    val stop = if (end < 0) css.length else end + 1
                    out.append(css, k, stop)
                    k = stop
                    continue
                }
                if (c == '/' && k + 1 < css.length && css[k + 1] == '*') {
                    val end = css.indexOf("*/", k + 2)
                    k = if (end < 0) css.length else end + 2
                    out.append(' ')
                    continue
                }
                out.append(c)
                k++
            }
            return out.toString()
        }

        fun splitSelectors(prelude: String): List<String> = splitTop(prelude, ',').map { it.trim() }.filter { it.isNotEmpty() }

        /** Splits [text] at [sep] where it is not inside brackets, parentheses or quotes. */
        fun splitTop(text: String, sep: Char): List<String> {
            val out = ArrayList<String>()
            var depth = 0
            var start = 0
            var k = 0
            while (k < text.length) {
                val c = text[k]
                when (c) {
                    '"', '\'' -> {
                        val end = text.indexOf(c, k + 1)
                        k = if (end < 0) text.length else end + 1
                        continue
                    }
                    '(', '[' -> depth++
                    ')', ']' -> if (depth > 0) depth--
                    else -> if (c == sep && depth == 0) {
                        out += text.substring(start, k)
                        start = k + 1
                    }
                }
                k++
            }
            out += text.substring(start)
            return out
        }

        /** One `name: value` declaration, or null if it is not one. */
        fun declaration(statement: String): Declaration? {
            val colon = statement.indexOf(':')
            if (colon <= 0) return null
            val name = statement.substring(0, colon).trim().let { if (it.startsWith("--")) it else it.lowercase() }
            if (name.isEmpty() || name.any { it.isWhitespace() }) return null
            var value = statement.substring(colon + 1).trim()
            var important = false
            val bang = value.lastIndexOf('!')
            if (bang >= 0 && value.substring(bang + 1).trim().equals("important", ignoreCase = true)) {
                important = true
                value = value.substring(0, bang).trim()
            }
            return Declaration(name, value, important)
        }

        /** The declarations of a `style` attribute. */
        fun inline(style: String): List<Declaration> = splitTop(style, ';').mapNotNull { declaration(it.trim()) }
    }

    private fun declaration(statement: String) = Companion.declaration(statement)
}

/** One part of a selector between combinators: `li.lfg-x[data-g]:not(:last-child)`. */
class Compound(
    val tag: String?,
    val id: String?,
    val classes: List<String>,
    val attrs: List<AttrTest>,
    val pseudos: List<Pseudo>,
)

class AttrTest(val name: String, val op: String?, val value: String, val ignoreCase: Boolean)

sealed class Pseudo {
    data class Simple(val name: String) : Pseudo()
    class Not(val selectors: List<Selector>) : Pseudo()
    class Is(val selectors: List<Selector>, val zero: Boolean) : Pseudo()
    class NthChild(val a: Int, val b: Int, val last: Boolean, val ofType: Boolean) : Pseudo()
    class Lang(val lang: String) : Pseudo()
}

/**
 * A complex selector, kept from right to left: [compounds] with [combinators] between them
 * (`' '`, `'>'`, `'+'`, `'~'`), and the pseudo-element it is for (`before`, `after`, `marker`), if any.
 */
class Selector(
    val compounds: List<Compound>,
    val combinators: List<Char>,
    val element: String?,
    val specificity: Int,
    val usesActive: Boolean,
) {
    fun matches(e: Element): Boolean = match(e, compounds.lastIndex)

    private fun match(e: Element, at: Int): Boolean {
        if (!matchCompound(compounds[at], e)) return false
        if (at == 0) return true
        return when (combinators[at - 1]) {
            '>' -> e.parent?.let { match(it, at - 1) } ?: false
            '+' -> e.previousElement()?.let { match(it, at - 1) } ?: false
            '~' -> {
                var s = e.previousElement()
                while (s != null) {
                    if (match(s, at - 1)) return true
                    s = s.previousElement()
                }
                false
            }
            else -> {
                var p = e.parent
                while (p != null) {
                    if (match(p, at - 1)) return true
                    p = p.parent
                }
                false
            }
        }
    }

    companion object {
        fun parse(text: String): Selector? = try {
            SelectorParser(text.trim()).complex()
        } catch (_: IllegalArgumentException) {
            null
        }

        fun matchCompound(c: Compound, e: Element): Boolean {
            if (c.tag != null && c.tag != "*" && c.tag != e.tag) return false
            if (c.id != null && e.attrs["id"] != c.id) return false
            for (cls in c.classes) if (!e.hasClass(cls)) return false
            for (a in c.attrs) if (!matchAttr(a, e)) return false
            for (p in c.pseudos) if (!matchPseudo(p, e)) return false
            return true
        }

        private fun matchAttr(a: AttrTest, e: Element): Boolean {
            val v = e.attrs[a.name] ?: return false
            val have = if (a.ignoreCase) v.lowercase() else v
            val want = if (a.ignoreCase) a.value.lowercase() else a.value
            return when (a.op) {
                null -> true
                "=" -> have == want
                "~=" -> have.split(' ', '\t', '\n').any { it == want }
                "|=" -> have == want || have.startsWith("$want-")
                "^=" -> want.isNotEmpty() && have.startsWith(want)
                "$=" -> want.isNotEmpty() && have.endsWith(want)
                "*=" -> want.isNotEmpty() && have.contains(want)
                else -> false
            }
        }

        private fun matchPseudo(p: Pseudo, e: Element): Boolean = when (p) {
            is Pseudo.Simple -> when (p.name) {
                "first-child" -> e.previousElement() == null
                "last-child" -> e.nextElement() == null
                "only-child" -> e.previousElement() == null && e.nextElement() == null
                "first-of-type" -> e.parent?.elements?.firstOrNull { it.tag == e.tag } === e
                "last-of-type" -> e.parent?.elements?.lastOrNull { it.tag == e.tag } === e
                "only-of-type" -> e.parent?.elements?.count { it.tag == e.tag } == 1
                "empty" -> e.children.none { it is Element || (it is Text && it.text.isNotEmpty()) }
                "root" -> e.parent == null
                "active" -> e.active
                "link", "any-link" -> e.tag == "a" && "href" in e.attrs
                "open" -> e.tag == "details" && (e.opened ?: ("open" in e.attrs))
                "lang" -> true
                // States a page of entries is never in.
                else -> false
            }
            is Pseudo.Not -> p.selectors.none { it.matches(e) }
            is Pseudo.Is -> p.selectors.any { it.matches(e) }
            is Pseudo.Lang -> {
                val lang = langOf(e)?.lowercase()
                lang != null && (lang == p.lang || lang.startsWith(p.lang + "-"))
            }
            is Pseudo.NthChild -> {
                val siblings = e.parent?.elements ?: listOf(e)
                val list = if (p.ofType) siblings.filter { it.tag == e.tag } else siblings
                val index = (if (p.last) list.size - list.indexOf(e) else list.indexOf(e) + 1)
                if (p.a == 0) index == p.b else (index - p.b) / p.a >= 0 && (index - p.b) % p.a == 0
            }
        }

        fun langOf(e: Element): String? {
            var x: Element? = e
            while (x != null) {
                x.attrs["lang"]?.let { return it }
                x = x.parent
            }
            return null
        }
    }
}

private class SelectorParser(private val s: String) {
    private var i = 0
    private var ids = 0
    private var classes = 0
    private var types = 0
    private var active = false

    fun complex(): Selector {
        val compounds = ArrayList<Compound>()
        val combinators = ArrayList<Char>()
        var element: String? = null
        skip()
        // A selector starting with a combinator (relative, in nesting) is taken from the descendant.
        if (i < s.length && s[i] in ">+~") throw IllegalArgumentException("relative")
        while (i < s.length) {
            val (compound, pseudoElement) = compound()
            compounds += compound
            if (pseudoElement != null) element = pseudoElement
            val hadSpace = skip()
            if (i >= s.length) break
            val c = s[i]
            if (c in ">+~") {
                combinators += c
                i++
                skip()
            } else if (hadSpace) {
                combinators += ' '
            } else {
                throw IllegalArgumentException("unexpected '$c' in $s")
            }
        }
        if (compounds.isEmpty()) throw IllegalArgumentException("empty")
        return Selector(compounds, combinators, element, ids * 10000 + classes * 100 + types, active)
    }

    private fun skip(): Boolean {
        val start = i
        while (i < s.length && s[i].isWhitespace()) i++
        return i > start
    }

    private fun compound(): Pair<Compound, String?> {
        var tag: String? = null
        var id: String? = null
        val cls = ArrayList<String>()
        val attrs = ArrayList<AttrTest>()
        val pseudos = ArrayList<Pseudo>()
        var element: String? = null
        if (i < s.length && (s[i] == '*' || isNameStart(s[i]))) {
            tag = if (s[i] == '*') {
                i++
                "*"
            } else name().lowercase()
            if (tag != "*") types++
        }
        loop@ while (i < s.length) {
            when (s[i]) {
                '#' -> {
                    i++
                    id = name()
                    ids++
                }
                '.' -> {
                    i++
                    cls += name()
                    classes++
                }
                '[' -> {
                    attrs += attr()
                    classes++
                }
                ':' -> {
                    i++
                    if (i < s.length && s[i] == ':') {
                        i++
                        element = name().lowercase()
                        types++
                        continue@loop
                    }
                    val n = name().lowercase()
                    if (n in setOf("before", "after", "marker", "first-line", "first-letter")) {
                        element = n
                        types++
                        continue@loop
                    }
                    if (i < s.length && s[i] == '(') {
                        val arg = parenthesised()
                        when (n) {
                            "not" -> {
                                val list = CssParser.splitSelectors(arg).map { SelectorParser(it).complex() }
                                classes += (list.maxOfOrNull { it.specificity } ?: 0).let { it / 100 % 100 + it / 10000 * 100 }.coerceAtLeast(1)
                                if (list.any { it.usesActive }) active = true
                                pseudos += Pseudo.Not(list)
                            }
                            "is", "where", "matches", "any", "-webkit-any" -> {
                                val list = CssParser.splitSelectors(arg).map { SelectorParser(it).complex() }
                                if (n != "where") classes += (list.maxOfOrNull { it.specificity } ?: 0).let { it / 100 % 100 }
                                if (list.any { it.usesActive }) active = true
                                pseudos += Pseudo.Is(list, n == "where")
                            }
                            "lang" -> {
                                classes++
                                pseudos += Pseudo.Lang(arg.trim().trim('"', '\'').lowercase())
                            }
                            "nth-child", "nth-last-child", "nth-of-type", "nth-last-of-type" -> {
                                classes++
                                val (a, b) = nth(arg)
                                pseudos += Pseudo.NthChild(a, b, n.contains("last"), n.endsWith("of-type"))
                            }
                            // `:has()` and the like: an entry never matches them.
                            else -> {
                                classes++
                                pseudos += Pseudo.Simple("-never")
                            }
                        }
                    } else {
                        classes++
                        if (n == "active") active = true
                        pseudos += Pseudo.Simple(n)
                    }
                }
                else -> break@loop
            }
        }
        if (tag == null && id == null && cls.isEmpty() && attrs.isEmpty() && pseudos.isEmpty() && element == null) {
            throw IllegalArgumentException("nothing at $i in $s")
        }
        return Compound(tag, id, cls, attrs, pseudos) to element
    }

    private fun nth(arg: String): Pair<Int, Int> {
        val t = arg.trim().lowercase().replace(" ", "")
        return when {
            t == "odd" -> 2 to 1
            t == "even" -> 2 to 0
            'n' !in t -> 0 to (t.toIntOrNull() ?: throw IllegalArgumentException(t))
            else -> {
                val (a, b) = t.split('n', limit = 2)
                val av = when (a) {
                    "", "+" -> 1
                    "-" -> -1
                    else -> a.toIntOrNull() ?: throw IllegalArgumentException(t)
                }
                av to (if (b.isEmpty()) 0 else b.toIntOrNull() ?: throw IllegalArgumentException(t))
            }
        }
    }

    private fun parenthesised(): String {
        val start = ++i
        var depth = 1
        while (i < s.length) {
            when (s[i]) {
                '(' -> depth++
                ')' -> if (--depth == 0) {
                    val inner = s.substring(start, i)
                    i++
                    return inner
                }
                '"', '\'' -> {
                    val end = s.indexOf(s[i], i + 1)
                    if (end > 0) i = end
                }
            }
            i++
        }
        throw IllegalArgumentException("unclosed (")
    }

    private fun attr(): AttrTest {
        i++
        skip()
        val name = name().lowercase()
        skip()
        if (i < s.length && s[i] == ']') {
            i++
            return AttrTest(name, null, "", false)
        }
        val op = when {
            s.startsWith("=", i) -> "="
            s.length > i + 1 && s[i + 1] == '=' && s[i] in "~|^$*" -> s.substring(i, i + 2)
            else -> throw IllegalArgumentException("attribute operator")
        }
        i += op.length
        skip()
        val value: String
        if (i < s.length && (s[i] == '"' || s[i] == '\'')) {
            val q = s[i]
            val end = s.indexOf(q, i + 1)
            if (end < 0) throw IllegalArgumentException("unclosed quote")
            value = unescape(s.substring(i + 1, end))
            i = end + 1
        } else {
            value = name()
        }
        skip()
        var ignoreCase = false
        if (i < s.length && (s[i] == 'i' || s[i] == 'I') && i + 1 < s.length && (s[i + 1] == ']' || s[i + 1].isWhitespace())) {
            ignoreCase = true
            i++
            skip()
        } else if (i < s.length && (s[i] == 's' || s[i] == 'S') && i + 1 < s.length && (s[i + 1] == ']' || s[i + 1].isWhitespace())) {
            i++
            skip()
        }
        if (i >= s.length || s[i] != ']') throw IllegalArgumentException("unclosed [")
        i++
        return AttrTest(name, op, value, ignoreCase)
    }

    private fun isNameStart(c: Char) = c.isLetter() || c == '_' || c == '-' || c == '\\' || c.code > 127

    private fun name(): String {
        val out = StringBuilder()
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                // A hex escape (`\3c `) or an escaped character.
                var k = i + 1
                val hex = StringBuilder()
                while (k < s.length && hex.length < 6 && s[k].isLetterOrDigit() && s[k].lowercaseChar() in "0123456789abcdef") hex.append(s[k++])
                if (hex.isNotEmpty()) {
                    out.appendCodePoint(hex.toString().toInt(16))
                    if (k < s.length && s[k] == ' ') k++
                    i = k
                } else {
                    out.append(s[i + 1])
                    i += 2
                }
                continue
            }
            if (c.isLetterOrDigit() || c == '-' || c == '_' || c.code > 127) {
                out.append(c)
                i++
            } else break
        }
        if (out.isEmpty()) throw IllegalArgumentException("name expected at $i in $s")
        return out.toString()
    }

    private fun unescape(v: String): String {
        if ('\\' !in v) return v
        val out = StringBuilder()
        var k = 0
        while (k < v.length) {
            val c = v[k]
            if (c == '\\' && k + 1 < v.length) {
                var j = k + 1
                val hex = StringBuilder()
                while (j < v.length && hex.length < 6 && v[j].lowercaseChar() in "0123456789abcdef") hex.append(v[j++])
                if (hex.isNotEmpty()) {
                    out.appendCodePoint(hex.toString().toInt(16))
                    if (j < v.length && v[j] == ' ') j++
                    k = j
                } else {
                    out.append(v[k + 1])
                    k += 2
                }
                continue
            }
            out.append(c)
            k++
        }
        return out.toString()
    }
}
