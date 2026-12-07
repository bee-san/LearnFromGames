// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.entry

/**
 * The entry's page as a tree, parsed from the HTML [io.github.beesan.lfg.dict.EntryHtml] makes, so the
 * native view draws the very markup the WebView did. The parser takes what a browser would from that
 * markup: elements, attributes in either quote, void and self-closed elements, character references.
 * It is not a general HTML parser: a stray end tag closes up to its element, as browsers do, and
 * anything it cannot read is kept as text.
 */
sealed class Node {
    var parent: Element? = null
}

class Text(var text: String) : Node()

class Element(val tag: String, val attrs: LinkedHashMap<String, String> = LinkedHashMap()) : Node() {
    val children = ArrayList<Node>()

    /** Computed by [Cascade]; `null` until styled. */
    var style: Style? = null
    var before: Style? = null
    var after: Style? = null
    var marker: Style? = null

    /** Pressed (`:active`): the element touched and its ancestors. */
    var active = false

    /** For an SVG shape: the properties its rules set, which win over its presentation attributes. */
    var styledProperties: Set<String>? = null

    /** Open, for a `details` the reader toggled; null keeps its `open` attribute. */
    var opened: Boolean? = null

    val classes: List<String> get() = attrs["class"]?.split(' ', '\t', '\n')?.filter { it.isNotEmpty() } ?: emptyList()

    fun hasClass(name: String): Boolean {
        val c = attrs["class"] ?: return false
        var i = 0
        while (i <= c.length - name.length) {
            val at = c.indexOf(name, i)
            if (at < 0) return false
            val end = at + name.length
            if ((at == 0 || c[at - 1].isWhitespace()) && (end == c.length || c[end].isWhitespace())) return true
            i = at + 1
        }
        return false
    }

    fun add(node: Node) {
        node.parent = this
        children += node
    }

    val elements: List<Element> get() = children.filterIsInstance<Element>()

    fun previousElement(): Element? {
        val siblings = parent?.children ?: return null
        var i = siblings.indexOf(this) - 1
        while (i >= 0) {
            val n = siblings[i]
            if (n is Element) return n
            i--
        }
        return null
    }

    fun nextElement(): Element? {
        val siblings = parent?.children ?: return null
        var i = siblings.indexOf(this) + 1
        while (i < siblings.size) {
            val n = siblings[i]
            if (n is Element) return n
            i++
        }
        return null
    }

    /** The element's text, as `textContent` gives it. */
    fun textContent(): String = buildString { collect(this@Element, this) }

    private fun collect(node: Node, out: StringBuilder) {
        when (node) {
            is Text -> out.append(node.text)
            is Element -> node.children.forEach { collect(it, out) }
        }
    }

    fun setText(text: String) {
        children.clear()
        if (text.isNotEmpty()) add(Text(text))
    }

    /** Every element under this one, this one first. */
    fun walk(visit: (Element) -> Unit) {
        visit(this)
        for (c in children) if (c is Element) c.walk(visit)
    }

    fun byId(id: String): Element? {
        if (attrs["id"] == id) return this
        for (c in children) if (c is Element) c.byId(id)?.let { return it }
        return null
    }

    fun closest(test: (Element) -> Boolean): Element? {
        var e: Element? = this
        while (e != null) {
            if (test(e)) return e
            e = e.parent
        }
        return null
    }

    override fun toString() = "<$tag${attrs.entries.joinToString("") { " ${it.key}=\"${it.value}\"" }}>"
}

object Html {
    private val VOID = setOf("br", "img", "meta", "link", "hr", "input", "wbr", "col", "area", "base", "source")

    /** Raw text elements: their contents are not markup. */
    private val RAW = setOf("style", "script")

    /** A document: `html` with whatever [html] holds. A fragment goes straight under `body`. */
    fun document(html: String): Element {
        val root = Element("html")
        parseInto(root, html)
        // A whole page parses into an `html` of its own; a fragment needs a body to sit in.
        val inner = root.elements.singleOrNull { it.tag == "html" }
        if (inner != null) {
            inner.parent = null
            return inner
        }
        val body = Element("body")
        for (c in root.children.toList()) body.add(c)
        val doc = Element("html")
        doc.add(body)
        return doc
    }

    /** Parses [html] into the children of [into]. */
    fun parseInto(into: Element, html: String) {
        val stack = ArrayList<Element>()
        stack += into
        var i = 0
        val n = html.length
        val text = StringBuilder()
        fun flush() {
            if (text.isEmpty()) return
            stack.last().add(Text(text.toString()))
            text.setLength(0)
        }
        while (i < n) {
            val c = html[i]
            if (c == '<' && i + 1 < n) {
                val next = html[i + 1]
                when {
                    html.startsWith("<!--", i) -> {
                        flush()
                        val end = html.indexOf("-->", i + 4)
                        i = if (end < 0) n else end + 3
                        continue
                    }
                    next == '!' || next == '?' -> {
                        flush()
                        val end = html.indexOf('>', i)
                        i = if (end < 0) n else end + 1
                        continue
                    }
                    next == '/' -> {
                        val end = html.indexOf('>', i)
                        if (end < 0) {
                            text.append(c)
                            i++
                            continue
                        }
                        flush()
                        val name = html.substring(i + 2, end).trim().lowercase()
                        // Closes up to the element of that name, if it is open.
                        val at = stack.indexOfLast { it.tag == name }
                        if (at > 0) while (stack.size > at) stack.removeAt(stack.lastIndex)
                        i = end + 1
                        continue
                    }
                    next.isLetter() -> {
                        flush()
                        val tag = readTag(html, i) ?: run {
                            text.append(c)
                            i++
                            null
                        } ?: continue
                        val element = Element(tag.name, tag.attrs)
                        stack.last().add(element)
                        i = tag.end
                        if (tag.name in RAW) {
                            val close = html.indexOf("</" + tag.name, i, ignoreCase = true)
                            val stop = if (close < 0) n else close
                            if (stop > i) element.add(Text(html.substring(i, stop)))
                            i = if (close < 0) n else (html.indexOf('>', close).takeIf { it >= 0 }?.plus(1) ?: n)
                            continue
                        }
                        // EntryHtml closes every element it opens, so no end tag is implied here.
                        if (!tag.selfClosed && tag.name !in VOID) stack += element
                        continue
                    }
                }
            }
            if (c == '&') {
                val end = html.indexOf(';', i)
                if (end in (i + 2)..(i + 10)) {
                    val decoded = entity(html.substring(i + 1, end))
                    if (decoded != null) {
                        text.append(decoded)
                        i = end + 1
                        continue
                    }
                }
            }
            text.append(c)
            i++
        }
        flush()
    }

    private class Tag(val name: String, val attrs: LinkedHashMap<String, String>, val selfClosed: Boolean, val end: Int)

    private fun readTag(html: String, start: Int): Tag? {
        val n = html.length
        var i = start + 1
        val nameStart = i
        while (i < n && (html[i].isLetterOrDigit() || html[i] == '-' || html[i] == ':')) i++
        val name = html.substring(nameStart, i).lowercase()
        val attrs = LinkedHashMap<String, String>()
        var selfClosed = false
        while (i < n) {
            while (i < n && html[i].isWhitespace()) i++
            if (i >= n) return null
            val c = html[i]
            if (c == '>') return Tag(name, attrs, selfClosed, i + 1)
            if (c == '/') {
                selfClosed = true
                i++
                continue
            }
            val attrStart = i
            while (i < n && !html[i].isWhitespace() && html[i] != '=' && html[i] != '>' && !(html[i] == '/' && i + 1 < n && html[i + 1] == '>')) i++
            val attr = html.substring(attrStart, i)
            // An SVG attribute keeps its case (viewBox); everything else is lower case.
            val key = if (attr == "viewBox") attr else attr.lowercase()
            while (i < n && html[i].isWhitespace()) i++
            if (i < n && html[i] == '=') {
                i++
                while (i < n && html[i].isWhitespace()) i++
                if (i >= n) return null
                val q = html[i]
                val value: String
                if (q == '"' || q == '\'') {
                    val end = html.indexOf(q, i + 1)
                    if (end < 0) return null
                    value = decode(html.substring(i + 1, end))
                    i = end + 1
                } else {
                    val vs = i
                    while (i < n && !html[i].isWhitespace() && html[i] != '>') i++
                    value = decode(html.substring(vs, i))
                }
                if (key.isNotEmpty() && key !in attrs) attrs[key] = value
            } else if (key.isNotEmpty() && key !in attrs) {
                attrs[key] = ""
            }
            selfClosed = false
        }
        return null
    }

    fun decode(text: String): String {
        if ('&' !in text) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '&') {
                val end = text.indexOf(';', i)
                if (end in (i + 2)..(i + 10)) {
                    val d = entity(text.substring(i + 1, end))
                    if (d != null) {
                        out.append(d)
                        i = end + 1
                        continue
                    }
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    private fun entity(name: String): String? = when {
        name == "amp" -> "&"
        name == "lt" -> "<"
        name == "gt" -> ">"
        name == "quot" -> "\""
        name == "apos" -> "'"
        name == "nbsp" -> " "
        name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
        name.startsWith("#") -> name.substring(1).toIntOrNull()?.let { if (Character.isValidCodePoint(it)) String(Character.toChars(it)) else null }
        else -> null
    }
}
