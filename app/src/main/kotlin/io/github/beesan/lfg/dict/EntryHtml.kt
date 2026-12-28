// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.dict

import io.github.beesan.lfg.core.EntryLook
import io.github.beesan.lfg.core.EntryStyle
import io.github.beesan.lfg.core.PadKeys
import io.github.beesan.lfg.core.Palette
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * A dictionary entry as HTML, the way Yomitan lays structured content out, so
 * each dictionary's own stylesheet applies: every element carries the class
 * `gloss-sc-<tag>` and its `data` as `data-sc-*` attributes, and each
 * dictionary's block sits in an element with `data-dictionary`, which its
 * rules are scoped to. Pictures are asked for from [MEDIA_SCHEME] URLs, which
 * the view answers from the dictionary's own files.
 */
object EntryHtml {
    const val MEDIA_SCHEME = "lfgdict"

    /** The language being learnt's tag, which headwords are marked with: Chinese is drawn in its own shapes, not Japanese's. */
    @Volatile
    var lang = "ja"

    /** The link the audio button follows; the view plays the word instead of going anywhere. In the popup's list, `/<index>` follows. */
    const val AUDIO_URL = "$MEDIA_SCHEME://audio/play"

    /** The link of an entry's card button in the popup's list, with `/<index>` after it: adds the card, or opens it in AnkiDroid. */
    const val CARD_URL = "$MEDIA_SCHEME://card"

    /** A kanji of a headword in a list, with `/<code point>` after it: looks the kanji up in the kanji dictionary. */
    const val KANJI_URL = "$MEDIA_SCHEME://kanji"

    /** Above a kanji's entry or a linked word's, with `/0` after it: back to the entries it was reached from. */
    const val BACK_URL = "$MEDIA_SCHEME://back"

    /** A link in a definition to another word, in a list, with `/<entry>/<the word's place in [links]>` after it: looks that word up. */
    const val FIND_URL = "$MEDIA_SCHEME://find"

    /** An entry's second card button in a list, with `/<index>` after it: the card its word already has takes this line. */
    const val UPDATE_URL = "$MEDIA_SCHEME://update"

    /** An entry's Known button in a list, with `/<index>` after it: its word goes on your list of known words, or off it. */
    const val KNOWN_URL = "$MEDIA_SCHEME://known"

    private val TAGS = setOf(
        "br", "ruby", "rt", "rp", "table", "thead", "tbody", "tfoot", "tr", "td", "th",
        "span", "div", "ol", "ul", "li", "details", "summary", "a", "img",
    )

    // Yomitan's own list: what a dictionary may set in a style object.
    private val STYLES = setOf(
        "fontStyle", "fontWeight", "fontSize", "color", "background", "backgroundColor", "textDecorationLine",
        "textDecorationStyle", "textDecorationColor", "borderColor", "borderStyle", "borderRadius", "borderWidth",
        "clipPath", "verticalAlign", "textAlign", "textEmphasis", "textShadow", "margin", "marginTop", "marginLeft",
        "marginRight", "marginBottom", "padding", "paddingTop", "paddingLeft", "paddingRight", "paddingBottom",
        "wordBreak", "whiteSpace", "cursor", "listStyleType",
    )

    data class Style(val dictionary: String, val css: String)

    /** The whole page for a WebView: the look ([css], as in [listHead]), then each dictionary's own, then the entry. */
    fun page(
        entry: Entry?, styles: List<Style>, message: String? = null, audio: Boolean = false, look: EntryStyle = DEFAULT_LOOK, css: String = "",
        glass: Boolean = false,
    ): String = buildString {
        head(styles, look, css, glass)
        append("</style></head><body>")
        if (entry == null) {
            append("<p class=\"lfg-message\">").append(escape(message ?: "")).append("</p>")
        } else {
            append(body(entry, audio))
        }
        append("</body></html>")
    }

    /**
     * Every entry of a lookup, one under the other, for the popup over a game:
     * Hachidori's and Yomitan's popup keep all the entries in one scrolling
     * list rather than paging through them. Each entry carries its own Add card
     * button ([CARD_URL]) and audio button. The buttons' states and the entry
     * the controller is on are set afterwards by the page's one script,
     * `lfgState`, so pressing a button does not reload the page and lose the
     * scroll.
     */
    fun list(entries: List<Entry>, styles: List<Style>, look: EntryStyle, css: String = "", audio: (Entry) -> Boolean): String =
        listHead(styles, look, css) + listBody(entries, audio = audio) + LIST_END

    /**
     * The list's page up to its body: the styles and the script. It changes only
     * with the dictionaries or the look, so a WebView keeps it loaded and
     * swaps in each lookup's [listBody] with `lfgShow`, rather than parsing the
     * page and every dictionary's stylesheet again on each tap. [css] is the
     * [look]'s stylesheet ([lookCss]).
     */
    fun listHead(styles: List<Style>, look: EntryStyle, css: String = "", glass: Boolean = false): String = buildString {
        head(styles, look, css, glass)
        append("</style><script>").append(STATE_SCRIPT).append("</script></head><body>")
    }

    /** A page up to the end of its styles, the style element left open: the app's, the look's, then each dictionary's. */
    private fun StringBuilder.head(styles: List<Style>, look: EntryStyle, css: String, glass: Boolean) {
        append("<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><style>")
        append(colours(look.palette, glass)).append(BASE_CSS).append(css)
        if (look.strong) append(STRONG_CSS)
        for (style in styles) append(scoped(style))
    }

    private val COMMENT = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)

    /** A look's stylesheet as the page takes it, from its file's [text]: without the notice at its top. */
    fun lookCss(text: String): String = text.replace(COMMENT, "").trim()

    /**
     * The entries of a lookup, the inside of the list's body. [back] is the
     * word whose kanji the entries are, or whose entry pointed at them, to go back to.
     */
    fun listBody(entries: List<Entry>, back: String? = null, audio: (Entry) -> Boolean): String = buildString {
        if (back != null) {
            append("<a class=\"lfg-back\" href=\"").append(BACK_URL).append("/0\"><span aria-hidden=\"true\">‹</span> <span lang=\"").append(lang).append("\">")
            append(escape(back)).append("</span></a>")
        }
        entries.forEachIndexed { i, entry ->
            append("<section class=\"lfg-entry\" id=\"e").append(i).append("\">")
            append(body(entry, audio(entry), index = i))
            append("</section>")
        }
    }

    const val LIST_END = "</body></html>"

    // Scoping a stylesheet is most of the time a page takes to build (a grammar dictionary's is 48 KB), and the stylesheets rarely change.
    private val scopedCache = object : LinkedHashMap<Style, String>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Style, String>?) = size > 16
    }

    private fun scoped(style: Style): String = synchronized(scopedCache) {
        scopedCache.getOrPut(style) { scope(style.css, style.dictionary) }
    }

    /**
     * The entry alone: headword with its reading as furigana, the pitch graph,
     * the audio button (and, in the popup's list, the card buttons), frequencies
     * and accents, the inflection path, then each dictionary's glossaries.
     * [index] is the entry's place in the popup's list, or null in a page of
     * one entry.
     */
    fun body(entry: Entry, audio: Boolean = false, index: Int? = null): String = buildString {
        val accents = Pronunciation.accents(entry)
        val term = furigana(entry.expression, entry.reading)
        append("<div class=\"lfg-head\"><span class=\"lfg-term\" lang=\"").append(lang).append("\">").append(if (index != null) kanjiLinks(term) else term).append("</span>")
        accents.firstOrNull()?.let { append(graph(it)) }
        append("<span class=\"lfg-actions\">")
        if (audio) {
            append("<a class=\"lfg-button lfg-audio\" href=\"").append(AUDIO_URL).append(if (index != null) "/$index" else "")
            append("\" aria-label=\"Listen\" title=\"Listen\">").append(SPEAKER)
            if (index != null) append(key("listen"))
            append("</a>")
        }
        if (index != null) {
            append("<a class=\"lfg-button lfg-card\" id=\"c").append(index).append("\" href=\"").append(CARD_URL).append('/').append(index)
            append("\" data-state=\"add\" aria-label=\"Add card\" title=\"Add card\">").append(CARD_ICONS).append(key("card")).append("</a>")
            // Shown beside it only while the word is in Anki (the page's CSS): its card takes this line for the one it had.
            append("<a class=\"lfg-button lfg-update\" href=\"").append(UPDATE_URL).append('/').append(index)
            append("\" aria-label=\"").append(UPDATE_NAME).append("\" title=\"").append(UPDATE_NAME).append("\">").append(REFRESH).append(key("update")).append("</a>")
            // In its place while the word has no card: whether it is on your list of known words ([knownScript]).
            append("<a class=\"lfg-button lfg-known\" id=\"k").append(index).append("\" role=\"button\" aria-pressed=\"false\" href=\"").append(KNOWN_URL).append('/').append(index)
            append("\">").append(TICK).append("Known").append(key("update")).append("</a>")
        }
        append("</span></div>")
        if (entry.frequencies.isNotEmpty() || accents.isNotEmpty()) {
            append("<div class=\"lfg-meta\">")
            for (a in accents) {
                append("<span class=\"lfg-pitch-tag\" data-pitch=\"").append(a.kind.name.lowercase()).append("\">")
                append(a.kind.label).append(" <b>").append(a.position).append("</b></span>")
            }
            for (f in entry.frequencies) {
                val values = f.values.map { it.display.ifEmpty { it.value.toString() } }.distinct()
                if (values.isEmpty()) continue
                append("<span class=\"lfg-freq\"><span class=\"lfg-freq-name\">").append(escape(Pronunciation.shortName(f.dictionary)))
                append("</span><span class=\"lfg-freq-value\">").append(escape(values.joinToString(" · "))).append("</span></span>")
            }
            append("</div>")
        }
        if (entry.path.isNotEmpty()) append("<div class=\"lfg-path\">").append(escape(entry.path)).append("</div>")
        // In a list a meaning is tapped to pick it for the card ([STATE_SCRIPT]'s lfgPick): its place among the glossaries.
        val meanings = if (index != null) entry.meanings.toSet() else emptySet()
        val written = Written(index)
        for ((dictionary, glossaries) in byDictionary(entry)) {
            append("<div class=\"lfg-dict\" data-dictionary=\"").append(escape(dictionary)).append("\">")
            if (index != null) {
                // In a list the dictionary's name folds it away, in every entry, and unfolds it ([STATE_SCRIPT]'s lfgToggle).
                append("<div class=\"lfg-fold\" role=\"button\" aria-expanded=\"true\" onclick=\"lfgToggle(this)\"><span class=\"lfg-source\">")
                append(escape(dictionary)).append("</span>").append(CHEVRON).append("</div>")
            } else {
                append("<div class=\"lfg-source\">").append(escape(dictionary)).append("</div>")
            }
            append("<ol class=\"lfg-senses\">")
            for ((place, g) in glossaries) {
                if (g in meanings) append("<li data-e=\"").append(index).append("\" data-g=\"").append(place).append("\" onclick=\"lfgPick(this)\">")
                else append("<li>")
                val tags = g.definitionTags.split(' ').filter { it.isNotBlank() && it.toIntOrNull() == null }
                if (tags.isNotEmpty()) {
                    append("<span class=\"lfg-tags\">")
                    tags.forEach { append("<span class=\"lfg-tag\">").append(escape(it)).append("</span>") }
                    append("</span>")
                }
                written.place = place
                append(glossary(g.glossary, dictionary, written))
                append("</li>")
            }
            append("</ol></div>")
        }
    }

    /**
     * Where a controller's button is written on the button of the page that it presses, as the
     * legend on a key cap (after Furoshiki's popup). Empty and unseen until `lfgPad` fills it.
     */
    private fun key(name: String) = "<span class=\"lfg-key\" data-k=\"$name\" aria-hidden=\"true\"></span>"

    /** An entry's glossaries by dictionary, in the order they are written out. */
    private fun byDictionary(entry: Entry) = entry.glossaries.withIndex().groupBy { it.value.dictionary }

    /**
     * The words an entry's definitions point at, each once, in the order they come: "see also", another spelling,
     * a kanji's example words. A link's place here is what its [FIND_URL] carries, and X steps through them.
     */
    fun links(entry: Entry): List<String> = written(entry).links

    /**
     * A box a dictionary put in its definition (`<details>`): the glossary it is in, by its [place] among the entry's,
     * the box it is [within] (null for none), and whether the dictionary has it [open] to begin with.
     */
    data class Box(val place: Int, val within: Int?, val open: Boolean)

    /**
     * The boxes of an entry, in the order they are written out. A box's place here is what the page knows it by
     * (`data-b`), so what L2 and R2 step through and what the page marks cannot disagree.
     */
    fun boxes(entry: Entry): List<Box> = counted?.takeIf { it.first === entry }?.second ?: written(entry).boxes.also { counted = entry to it }

    // The last entry asked about: L2, R2 and A ask at each press, and a long grammar entry takes some milliseconds to go through.
    @Volatile
    private var counted: Pair<Entry, List<Box>>? = null

    private fun written(entry: Entry) = Written(null).also { written ->
        for ((dictionary, glossaries) in byDictionary(entry)) for ((place, g) in glossaries) {
            written.place = place
            glossary(g.glossary, dictionary, written)
        }
    }

    /**
     * The word a dictionary's link points at: Yomitan's `?query=…` form, a search for that word. Null for a
     * link to anywhere else (a web page), which is never followed.
     */
    fun linkQuery(href: String): String? {
        if (!href.startsWith("?")) return null
        val value = href.substring(1).split('&').firstOrNull { it.substringBefore('=') == "query" }?.substringAfter('=', "") ?: return null
        val word = try {
            URLDecoder.decode(value, "UTF-8")
        } catch (_: IllegalArgumentException) {
            // A bare % in a word: it is the word as written.
            value
        }
        return word.trim().takeIf { it.isNotEmpty() }
    }

    /** The links and boxes of one entry as it is written out: [entry] is its place in a list, or null where links are not followed. */
    private class Written(val entry: Int?) {
        val links = ArrayList<String>()
        val boxes = ArrayList<Box>()

        /** The place of the glossary being written, and the box being written in it. */
        var place = 0
        private var within: Int? = null

        /** The place among [links] of the word [href] points at, or null when it points at no word. */
        fun link(href: String): Int? {
            val word = linkQuery(href) ?: return null
            val at = links.indexOf(word)
            if (at >= 0) return at
            links += word
            return links.lastIndex
        }

        /** A box begins: its place among [boxes]. What is written until [close] is in it. */
        fun open(open: Boolean): Int {
            boxes += Box(place, within, open)
            return boxes.lastIndex.also { within = it }
        }

        fun close(box: Int) {
            within = boxes[box].within
        }
    }

    /** One glossary (a JSON array of definitions) as HTML. */
    fun glossary(json: String, dictionary: String): String = glossary(json, dictionary, null)

    private fun glossary(json: String, dictionary: String, written: Written?): String {
        val root = try {
            DictJson.parseToJsonElement(json)
        } catch (_: Exception) {
            return escape(json)
        }
        val items = if (root is JsonArray) root.toList() else listOf(root)
        val plain = mutableListOf<String>()
        val rich = StringBuilder()
        for (item in items) {
            when {
                item is JsonPrimitive -> plain += item.content
                item is JsonObject && item.text("type") == "text" -> plain += item.text("text")
                item is JsonObject && item.text("type") == "image" -> image(item, dictionary, rich)
                item is JsonObject && item.text("type") == "structured-content" -> item["content"]?.let { node(it, dictionary, rich, written) }
                else -> node(item, dictionary, rich, written)
            }
        }
        val out = StringBuilder()
        if (plain.size == 1) out.append("<span class=\"gloss-text\">").append(escape(plain[0])).append("</span>")
        if (plain.size > 1) {
            out.append("<ul class=\"gloss-list\">")
            plain.forEach { out.append("<li>").append(escape(it)).append("</li>") }
            out.append("</ul>")
        }
        return out.append(rich).toString()
    }

    private fun node(node: JsonElement, dictionary: String, out: StringBuilder, written: Written?) {
        when (node) {
            is JsonPrimitive -> out.append(escape(node.content))
            is JsonArray -> node.forEach { node(it, dictionary, out, written) }
            is JsonObject -> {
                val tag = node.text("tag")
                if (tag !in TAGS) {
                    // Unknown elements keep their text and lose their markup.
                    node["content"]?.let { node(it, dictionary, out, written) }
                    return
                }
                when (tag) {
                    "br" -> out.append("<br>")
                    "img" -> image(node, dictionary, out)
                    else -> {
                        out.append('<').append(tag).append(" class=\"gloss-sc-").append(tag).append('"')
                        attributes(node, out)
                        if (tag == "a") {
                            val href = node.text("href")
                            out.append(" data-href=\"").append(escape(href)).append('"')
                            // A link to another word is followed in a list ([FIND_URL]); a page of one entry has nowhere
                            // to go, and a link to anywhere else is never followed.
                            val place = written?.link(href)
                            val entry = written?.entry
                            if (place != null && entry != null) {
                                out.append(" href=\"").append(FIND_URL).append('/').append(entry).append('/').append(place)
                                // A tap on it is not also a tap on the meaning it is in, which would pick that for the card.
                                out.append("\" onclick=\"event.stopPropagation()\"")
                            }
                        }
                        val box = if (tag == "details") written?.open(opened(node)) else null
                        if (box != null && written?.entry != null) {
                            out.append(" data-b=\"").append(written.entry).append(':').append(box).append('"')
                            // The page loses `open` as a box is closed: this stays, for what it was to begin with.
                            if (opened(node)) out.append(" data-o")
                        }
                        out.append('>')
                        node["content"]?.let { node(it, dictionary, out, written) }
                        out.append("</").append(tag).append('>')
                        if (box != null) written?.close(box)
                    }
                }
            }
        }
    }

    /** Whether the dictionary has this `<details>` open to begin with. */
    private fun opened(node: JsonObject) = node.text("open") == "true"

    private fun attributes(node: JsonObject, out: StringBuilder) {
        (node["data"] as? JsonObject)?.forEach { (key, value) ->
            val name = key.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
            if (name.isNotEmpty() && value is JsonPrimitive) out.append(" data-sc-").append(kebab(name)).append("=\"").append(escape(value.content)).append('"')
        }
        (node["style"] as? JsonObject)?.let { style ->
            val css = style.entries.filter { it.key in STYLES }.mapNotNull { (key, value) ->
                val text = when (value) {
                    is JsonPrimitive -> if (value.isString) value.content else value.content + if (key in UNITLESS) "" else "em"
                    is JsonArray -> value.filterIsInstance<JsonPrimitive>().joinToString(" ") { it.content }
                    else -> return@mapNotNull null
                }
                // A value may not close the declaration or open something else.
                if (text.any { it in ";{}<>\"" }) null else "${kebab(key)}:$text"
            }
            if (css.isNotEmpty()) out.append(" style=\"").append(css.joinToString(";")).append('"')
        }
        for (name in listOf("lang", "title")) node.text(name).takeIf { it.isNotEmpty() }?.let { out.append(' ').append(name).append("=\"").append(escape(it)).append('"') }
        for ((key, attr) in listOf("colSpan" to "colspan", "rowSpan" to "rowspan")) {
            node.text(key).toIntOrNull()?.let { out.append(' ').append(attr).append("=\"").append(it).append('"') }
        }
        if (node.text("tag") == "details" && opened(node)) out.append(" open")
    }

    private fun image(node: JsonObject, dictionary: String, out: StringBuilder) {
        val path = node.text("path")
        if (path.isEmpty()) return
        val units = if (node.text("sizeUnits") == "em") "em" else "px"
        out.append("<img class=\"gloss-image\" src=\"").append(mediaUrl(dictionary, path)).append('"')
        val size = listOfNotNull(
            node.text("width").toDoubleOrNull()?.let { "width:$it$units" },
            node.text("height").toDoubleOrNull()?.let { "height:$it$units" },
            node.text("verticalAlign").takeIf { it.isNotEmpty() && it.all { c -> c.isLetter() || c == '-' } }?.let { "vertical-align:$it" },
        )
        if (size.isNotEmpty()) out.append(" style=\"").append(size.joinToString(";")).append('"')
        val alt = node.text("alt").ifEmpty { node.text("title") }
        out.append(" alt=\"").append(escape(alt)).append("\">")
    }

    /**
     * The headword with its reading as furigana. Kana the word and its reading
     * share at either end stay bare, so 新しい / あたらしい reads 新[あたら]しい;
     * a word whose kana do not line up carries the whole reading.
     */
    fun furigana(expression: String, reading: String): String {
        if (reading.isEmpty() || same(expression, reading)) return escape(expression)
        var head = 0
        while (head < expression.length && head < reading.length && isKana(expression[head]) && hiragana(expression[head]) == hiragana(reading[head])) head++
        var tail = 0
        while (tail < expression.length - head && tail < reading.length - head &&
            isKana(expression[expression.length - 1 - tail]) &&
            hiragana(expression[expression.length - 1 - tail]) == hiragana(reading[reading.length - 1 - tail])
        ) tail++
        val word = expression.substring(head, expression.length - tail)
        val over = reading.substring(head, reading.length - tail)
        if (word.isEmpty() || over.isEmpty()) return "<ruby>" + escape(expression) + "<rt>" + escape(reading) + "</rt></ruby>"
        return escape(expression.substring(0, head)) + "<ruby>" + escape(word) + "<rt>" + escape(over) + "</rt></ruby>" +
            escape(expression.substring(expression.length - tail))
    }

    /**
     * Each kanji of a headword's HTML as a link to its entry in the kanji
     * dictionary ([KANJI_URL]). The markup is ASCII and furigana is kana, so
     * every ideograph in it is the headword's own.
     */
    fun kanjiLinks(html: String): String = buildString {
        var i = 0
        while (i < html.length) {
            val cp = html.codePointAt(i)
            if (Character.isIdeographic(cp)) {
                append("<a class=\"lfg-kanji\" href=\"").append(KANJI_URL).append('/').append(cp).append("\">").appendCodePoint(cp).append("</a>")
            } else {
                appendCodePoint(cp)
            }
            i += Character.charCount(cp)
        }
    }

    private fun isKana(c: Char) = c in 'ぁ'..'ゖ' || c in 'ァ'..'ヶ' || c == 'ー'
    private fun hiragana(c: Char) = if (c in 'ァ'..'ヶ') c - 0x60 else c
    private fun same(a: String, b: String) = a.length == b.length && a.indices.all { hiragana(a[it]) == hiragana(b[it]) }

    /**
     * An accent as a graph, after Yomitan's pitch-accent graph: a dot for each
     * mora, high or low, joined by a line, and a hollow dot for the particle
     * after the word.
     */
    fun graph(accent: Pronunciation.Accent): String = buildString {
        val step = 14
        val points = accent.high.mapIndexed { i, high -> (6 + step * i) to (if (high) 5 else 19) }
        val width = 6 + step * (points.size - 1) + 6
        append("<svg class=\"lfg-graph\" data-pitch=\"").append(accent.kind.name.lowercase()).append("\" role=\"img\" aria-label=\"")
        append(accent.kind.label).append(' ').append(accent.position).append("\" width=\"").append(width).append("\" height=\"24\" viewBox=\"0 0 ")
        append(width).append(" 24\"><polyline points=\"").append(points.joinToString(" ") { "${it.first},${it.second}" }).append("\"/>")
        points.forEachIndexed { i, (x, y) ->
            append("<circle cx=\"").append(x).append("\" cy=\"").append(y).append("\" r=\"3.5\"")
            if (i == points.lastIndex) append(" class=\"lfg-particle\"")
            append("/>")
        }
        append("</svg>")
    }

    fun mediaUrl(dictionary: String, path: String): String =
        "$MEDIA_SCHEME://media/" + URLEncoder.encode(dictionary, "UTF-8").replace("+", "%20") + "/" +
            path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    /**
     * A dictionary's stylesheet, each rule limited to that dictionary's block.
     * Rules inside `@media` and the like are scoped too; other at-rules
     * (`@font-face`, `@import`) are dropped.
     */
    fun scope(css: String, dictionary: String): String {
        val prefix = "[data-dictionary=\"" + cssString(dictionary) + "\"]"
        val text = css.replace(COMMENT, "").replace("</", "<\\/")
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val open = text.indexOf('{', i)
            if (open < 0) break
            val selector = text.substring(i, open).trim()
            val close = matching(text, open)
            if (close < 0) break
            val block = text.substring(open + 1, close)
            when {
                selector.startsWith("@media") || selector.startsWith("@supports") ->
                    out.append(selector).append('{').append(scope(block, dictionary)).append('}')
                selector.startsWith("@") -> Unit
                selector.isNotEmpty() -> out.append(selector.split(',').joinToString(",") { "$prefix ${it.trim()}" }).append('{').append(block).append('}')
            }
            i = close + 1
        }
        return out.toString()
    }

    /**
     * [text] inside a CSS string: quotes and backslashes escaped, and `<` and line breaks as CSS escapes, so a
     * dictionary's title can end neither the string nor the page's style element.
     */
    private fun cssString(text: String): String = buildString(text.length) {
        for (c in text) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '<' -> append("\\3c ")
            '\n' -> append("\\a ")
            '\r' -> append("\\d ")
            '\u000c' -> append("\\c ")
            else -> append(c)
        }
    }

    private fun matching(text: String, open: Int): Int {
        var depth = 0
        for (i in open until text.length) {
            if (text[i] == '{') depth++ else if (text[i] == '}' && --depth == 0) return i
        }
        return -1
    }

    private fun kebab(name: String) = buildString {
        for (c in name) if (c.isUpperCase()) append('-').append(c.lowercaseChar()) else append(c)
    }

    fun escape(text: String): String = buildString(text.length) {
        for (c in text) when (c) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            else -> append(c)
        }
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.content ?: ""

    private val UNITLESS = setOf("fontWeight")

    private const val CHEVRON = """<svg class="lfg-chevron" viewBox="0 0 24 24" aria-hidden="true"><path d="M6 9l6 6 6-6"/></svg>"""


    private const val SPEAKER = """<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 9v6h4l5 4V5L8 9H4zm12.5 3a4.5 4.5 0 0 0-2.5-4v8a4.5 4.5 0 0 0 2.5-4zM14 3.2v2.1a7 7 0 0 1 0 13.4v2.1a9 9 0 0 0 0-17.6z"/></svg>"""

    /** What the second card button is called: it is there only for a word that has a card. */
    const val UPDATE_NAME = "Put this line on the card"

    private const val REFRESH = """<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20 11a8 8 0 0 0-14.3-4M5 4v3.5h3.5M4 13a8 8 0 0 0 14.3 4M19 20v-3.5h-3.5"/></svg>"""

    private const val TICK = """<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>"""

    // Stroke icons for the card button's four states; the page's CSS shows the one for its `data-state`.
    private const val CARD_ICONS = """<svg class="lfg-i-add" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 5v14M5 12h14"/></svg>""" +
        """<svg class="lfg-i-adding" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 4a8 8 0 1 0 8 8"/></svg>""" +
        """<svg class="lfg-i-in-anki" viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12.5l4.5 4.5L19 7.5"/></svg>""" +
        """<svg class="lfg-i-waiting" viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="8"/><path d="M12 8v4l3 2"/></svg>"""

    /**
     * The popup's one script. `lfgState(states, current, scroll)` sets each
     * card button's state and name, marks the entry the controller is on, and
     * scrolls to it when asked. `lfgFold(names)` folds those dictionaries
     * away in every entry, leaving their names; a tap on a name (`lfgToggle`)
     * folds or unfolds it and tells the app (`lfgApp.fold`), which keeps it for
     * every list. `lfgBoxes(turned)` opens and closes the dictionaries' boxes ([boxScript]); one
     * tapped tells the app (`lfgApp.box`), and one the script turned does not. `lfgAt(entry, name, place, box, key)`
     * marks the dictionary's name or the box the pad stopped at ([atScript]). `lfgKnown(known)` sets each Known button ([knownScript]). `lfgPad(keys)` writes the controller's buttons on the page's own
     * while the controller drives, and takes them off for `null`. Dictionary content never carries script: [glossary] keeps
     * only [TAGS] and data, style, lang and title attributes, and the one
     * `onclick` it writes itself, on a link to another word.
     */
    private const val STATE_SCRIPT = "var LFG_NAMES={'add':'Add card','adding':'Adding…','in-anki':'Open in AnkiDroid','waiting':'Waiting for AnkiDroid'};" +
        "function lfgState(s,c,go){for(var i=0;i<s.length;i++){var b=document.getElementById('c'+i);" +
        "if(b){b.dataset.state=s[i];b.setAttribute('aria-label',LFG_NAMES[s[i]]);b.title=LFG_NAMES[s[i]];}" +
        "var e=document.getElementById('e'+i);if(e){if(i==c)e.setAttribute('data-current','');else e.removeAttribute('data-current');}}" +
        "if(go){var t=document.getElementById('e'+c);if(t)t.scrollIntoView();}}" +
        "var LFG_FOLD=[];function lfgFolds(){var d=document.querySelectorAll('.lfg-dict');for(var i=0;i<d.length;i++){" +
        "var f=LFG_FOLD.indexOf(d[i].dataset.dictionary)>=0;if(f)d[i].setAttribute('data-folded','');else d[i].removeAttribute('data-folded');" +
        "var h=d[i].firstElementChild;if(h)h.setAttribute('aria-expanded',f?'false':'true');}}" +
        "function lfgFold(a){LFG_FOLD=a;lfgFolds();}" +
        "function lfgToggle(h){var n=h.parentNode.dataset.dictionary,i=LFG_FOLD.indexOf(n);if(i>=0)LFG_FOLD.splice(i,1);else LFG_FOLD.push(n);" +
        "lfgFolds();if(window.lfgApp)lfgApp.fold(n,i<0);}" +
        "function lfgPick(l){if(window.lfgApp)lfgApp.pick(+l.dataset.e,+l.dataset.g);}" +
        "function lfgPicked(p){var l=document.querySelectorAll('li[data-g]');for(var i=0;i<l.length;i++){" +
        "var k=l[i].dataset.e+':'+l[i].dataset.g;if(p.indexOf(k)>=0)l[i].setAttribute('data-picked','');else l[i].removeAttribute('data-picked');}}" +
        // What the app last knew of a box is kept on it (lfgOpen): only a box that is otherwise was tapped.
        "function lfgBoxes(m){var d=document.querySelectorAll('details[data-b]');for(var i=0;i<d.length;i++){var k=d[i].dataset.b,o=k in m?m[k]:d[i].hasAttribute('data-o');" +
        "d[i].lfgOpen=o;if(d[i].open!==o)d[i].open=o;}}" +
        "document.addEventListener('toggle',function(v){var d=v.target,b=d.dataset&&d.dataset.b;if(!b)return;" +
        "if(d.open===(d.lfgOpen===undefined?d.hasAttribute('data-o'):d.lfgOpen))return;d.lfgOpen=d.open;b=b.split(':');if(window.lfgApp)lfgApp.box(+b[0],+b[1],d.open);},true);" +
        "var LFG_AT='';function lfgAt(e,n,g,x,w){var o=document.querySelectorAll('.lfg-fold[data-on]');for(var i=0;i<o.length;i++)o[i].removeAttribute('data-on');" +
        "o=document.querySelectorAll('.lfg-at');for(var i=0;i<o.length;i++)o[i].classList.remove('lfg-at');o=document.getElementById('lfg-here');if(o)o.remove();" +
        "o=document.querySelectorAll('.lfg-entry[data-boxed]');for(var i=0;i<o.length;i++)o[i].removeAttribute('data-boxed');" +
        "var t=null,x=x==null?null:document.querySelector('details[data-b=\"'+e+':'+x+'\"]'),b=document.getElementById('e'+e);" +
        // A box is marked on its summary, with the button that opens it written on its corner (lfgPlace); the box then comes into sight, and its summary before the rest of it.
        "if(b&&x){t=x;for(var i=0;i<x.children.length;i++)if(x.children[i].tagName==='SUMMARY'){t=x.children[i];break;}t.classList.add('lfg-at');b.setAttribute('data-boxed','');" +
        "if(w){var c=document.createElement('span');c.id='lfg-here';c.className='lfg-key';c.setAttribute('aria-hidden','true');c.textContent=w;document.body.appendChild(c);}}" +
        "else if(b&&n!=null){var d=b.querySelectorAll('.lfg-dict');" +
        "for(var i=0;i<d.length;i++)if(d[i].dataset.dictionary===n){t=d[i].firstElementChild;break;}if(t)t.setAttribute('data-on','');}" +
        "else if(b&&g>=0){var l=b.querySelectorAll('li[data-g]');for(var i=0;i<l.length;i++)if(+l[i].dataset.g===g){t=l[i];break;}}" +
        "var k=t?e+(x?':b:'+x.dataset.b+x.open:n!=null?':n:'+n:':g:'+g):'';if(t&&k!==LFG_AT&&t.scrollIntoView){if(x)x.scrollIntoView({block:'nearest'});t.scrollIntoView({block:'nearest'});" +
        // Room over the summary for its button, which an older WebView (the Android 13 emulator's) leaves out in a dictionary that hides what leaves its
        // boxes; and a summary taller than the page (a large picture in it) from its top, where its name and its button are.
        "var y=t.getBoundingClientRect().top-12;if(x&&y<0)scrollBy(0,y);}LFG_AT=k;lfgPlace();}" +
        // The button lies over the marked box's corner from outside the dictionary, whose own style may cut off what leaves its boxes.
        "function lfgPlace(){var c=document.getElementById('lfg-here'),t=c&&document.querySelector('.lfg-at');if(!t)return;var r=t.getBoundingClientRect();" +
        "c.style.visibility=t.getClientRects().length?'':'hidden';c.style.top=Math.max(2,r.top+scrollY-9)+'px';" +
        "c.style.left=Math.min(r.right+9,document.documentElement.clientWidth-2)-c.offsetWidth+scrollX+'px';}" +
        // It stays there when a picture comes in, a box opens or the page changes size.
        "document.addEventListener('scroll',lfgPlace,true);document.addEventListener('DOMContentLoaded',function(){new ResizeObserver(lfgPlace).observe(document.body);});" +
        "function lfgShow(h){document.body.innerHTML=h;lfgFolds();LFG_AT='';window.scrollTo(0,0);}" +
        "function lfgKnown(k){for(var i=0,b;b=document.getElementById('k'+i);i++){b.hidden=!k;b.setAttribute('aria-pressed',k&&k[i]?'true':'false');}}" +
        "function lfgPad(k){var r=document.documentElement;if(k)r.setAttribute('data-pad','');else r.removeAttribute('data-pad');" +
        "var s=document.querySelectorAll('.lfg-key');for(var i=0;i<s.length;i++)s[i].textContent=k?(k[s[i].dataset.k]||''):'';}"

    /**
     * The call that marks where the pad is in the controller's [entry] and brings it into sight when it has moved:
     * the dictionary [name] it stopped at, or the [box] (its place in [boxes]) with the button that opens it, [key],
     * written on it, or with neither the one sense [picked] there.
     */
    fun atScript(entry: Int, name: String?, picked: Set<Int>, box: Int? = null, key: String? = null): String =
        "lfgAt($entry," + (name?.let { JsonPrimitive(it).toString() } ?: "null") + "," + (picked.singleOrNull() ?: -1) +
            (if (box == null) "" else ",$box," + (key?.let { JsonPrimitive(it).toString() } ?: "null")) + ");"

    /** The call that opens and closes the boxes [turned] by hand, by entry and place in [boxes]; the rest are as their dictionary has them. */
    fun boxScript(turned: Map<Int, Map<Int, Boolean>>): String =
        "lfgBoxes(" + JsonObject(turned.flatMap { (e, boxes) -> boxes.map { (box, open) -> "$e:$box" to JsonPrimitive(open) } }.toMap()) + ");"

    /** The call that marks the senses picked for each entry's card ([io.github.beesan.lfg.lookup.SensePicks]). */
    fun pickedScript(picked: Map<Int, Set<Int>>): String =
        "lfgPicked(" + JsonArray(picked.flatMap { (e, places) -> places.map { JsonPrimitive("$e:$it") } }) + ");"

    /**
     * The call that marks the page's buttons with the controller's ([keys]), or takes the marks off (null):
     * the audio button, the card button, and the second card button, which is always Start.
     */
    fun padScript(keys: PadKeys?): String = if (keys == null) "lfgPad(null);" else
        "lfgPad(" + JsonObject(mapOf("listen" to JsonPrimitive(keys.listen), "card" to JsonPrimitive(keys.confirm), "update" to JsonPrimitive("Start"))) + ");"

    /** The call that says which entries' words are on your list of known words; null where a word cannot go on it (a kanji's entries). */
    fun knownScript(known: List<Boolean>?): String = "lfgKnown(" + (known?.joinToString(",", "[", "]") ?: "null") + ");"

    /** The call that folds the dictionaries named [folded], and unfolds the rest. */
    fun foldScript(folded: Set<String>): String = "lfgFold(" + JsonArray(folded.sorted().map { JsonPrimitive(it) }) + ");"

    private val DEFAULT_LOOK = EntryStyle(EntryLook.CARDS, Palette.of(Palette.PINK, Palette.THEME_DARK, systemDark = true))

    /**
     * The palette as the CSS variables [BASE_CSS] reads. [glass] is the popup
     * over a game: the page itself is clear, so the popup's own see-through
     * ground shows, and each dictionary's card lets a little of it through.
     */
    fun colours(p: Palette, glass: Boolean = false): String {
        fun hex(c: Int) = "#%06x".format(c and 0xFFFFFF)
        fun clear(c: Int, alpha: String) = "rgba(${c shr 16 and 0xFF},${c shr 8 and 0xFF},${c and 0xFF},$alpha)"
        return ":root{color-scheme:" + (if (p.dark) "dark" else "light") +
            ";--bg:" + hex(p.bg) + ";--surface:" + hex(p.surface) + ";--border:" + hex(p.border) + ";--border-strong:" + hex(p.borderStrong) +
            ";--text:" + hex(p.text) + ";--dim:" + hex(p.dim) + ";--accent:" + hex(p.accent) + ";--soft:" + hex(p.soft) +
            ";--ok:" + hex(p.ok) + ";--ok-soft:" + hex(p.okSoft) + ";--chip:" + hex(p.chip) +
            ";--freq-name:" + hex(p.freqName) + ";--freq-name-text:" + hex(p.freqNameText) +
            ";--page:" + (if (glass) "transparent" else hex(p.bg)) + ";--card:" + (if (glass) clear(p.surface, ".62") else hex(p.surface)) + "}"
    }

    /**
     * After the look, when Android is asked for high contrast ([EntryStyle.strong]): what has a colour whatever the
     * palette, over any rule of the look's. The graph can lose its own: the accent's kind and number are on the tag under it.
     */
    private const val STRONG_CSS = """
.lfg-graph,.lfg-graph[data-pitch]{color:var(--text)!important}
.lfg-tags>.lfg-tag{color:var(--bg)!important;background:var(--text)!important;padding:0 .45em}
"""

    /**
     * The app's own look for an entry, after Hachidori's reader (its
     * extension/render/reader.css): the headword with its buttons beside it,
     * then a card for each dictionary, with filled tags. Its colours are
     * [colours]' variables. Every other [EntryLook] is a stylesheet over it.
     */
    const val BASE_CSS = """
html{background:var(--page);color:var(--text);font:16px/1.5 system-ui,sans-serif;-webkit-text-size-adjust:100%}
body{margin:0;padding:10px 12px 14px;overflow-wrap:anywhere}
:lang(ja){font-family:"Noto Sans CJK JP","Noto Sans JP",sans-serif}
:lang(zh){font-family:"Noto Sans CJK SC","Noto Sans SC",sans-serif}
:lang(ko){font-family:"Noto Sans CJK KR","Noto Sans KR",sans-serif}
.lfg-head{display:flex;align-items:flex-end;column-gap:.7em;padding:0 2px}
.lfg-term{font-size:1.75em;font-weight:650;line-height:1.2}
.lfg-term rt{font-size:.5em;font-weight:400;color:var(--dim)}
.lfg-kanji{color:inherit;text-decoration:underline dotted var(--dim);text-decoration-thickness:1px;text-underline-offset:.18em;border-radius:4px;-webkit-tap-highlight-color:transparent}
.lfg-kanji:active{background:var(--soft)}
.lfg-back{display:inline-flex;align-items:center;gap:.35em;min-height:42px;margin:-4px 0 8px;padding:0 14px;box-sizing:border-box;border-radius:8px;border:1px solid var(--border-strong);color:var(--text);text-decoration:none;font-weight:600;-webkit-tap-highlight-color:transparent}
.lfg-back:active{background:var(--soft)}
.lfg-graph{flex:none;margin-bottom:.3em;color:#59b2ff}
.lfg-graph[data-pitch="atamadaka"]{color:#ff8686}
.lfg-graph[data-pitch="nakadaka"]{color:#ff9b54}
.lfg-graph[data-pitch="odaka"]{color:#67e47d}
.lfg-graph[data-pitch="kifuku"]{color:#bc99f6}
.lfg-graph polyline{fill:none;stroke:currentColor;stroke-width:2}
.lfg-graph circle{fill:currentColor}
.lfg-graph circle.lfg-particle{fill:var(--bg);stroke:currentColor;stroke-width:2}
.lfg-actions{display:flex;gap:6px;margin-left:auto;align-self:center}
.lfg-button{position:relative;display:inline-flex;width:42px;height:42px;border-radius:11px;align-items:center;justify-content:center;box-sizing:border-box;outline:none;-webkit-tap-highlight-color:transparent}
.lfg-audio{border:1px solid var(--border-strong);color:var(--text)}
.lfg-audio svg{width:20px;height:20px;fill:currentColor}
.lfg-button:active{background:var(--soft)}
.lfg-card{border:1.5px solid var(--accent);background:var(--soft);color:var(--accent)}
.lfg-card svg{display:none;width:20px;height:20px;fill:none;stroke:currentColor;stroke-width:2.4;stroke-linecap:round;stroke-linejoin:round}
.lfg-card[data-state="add"] .lfg-i-add,.lfg-card[data-state="adding"] .lfg-i-adding,.lfg-card[data-state="in-anki"] .lfg-i-in-anki,.lfg-card[data-state="waiting"] .lfg-i-waiting{display:block}
.lfg-card[data-state="adding"]{border-style:dashed}
.lfg-card[data-state="in-anki"]{border-color:var(--ok);background:var(--ok-soft);color:var(--ok)}
.lfg-card[data-state="waiting"]{border-color:var(--border);background:var(--surface);color:var(--dim)}
.lfg-update{display:none;border:1px solid var(--border-strong);color:var(--text)}
.lfg-card[data-state="in-anki"]+.lfg-update{display:inline-flex}
.lfg-update svg{width:20px;height:20px;fill:none;stroke:currentColor;stroke-width:2.2;stroke-linecap:round;stroke-linejoin:round}
.lfg-known{display:none;width:auto;padding:0 11px;gap:4px;border:1px solid var(--border-strong);color:var(--text);font-size:14px;text-decoration:none}
.lfg-card[data-state="add"]~.lfg-known:not([hidden]){display:inline-flex}
.lfg-known svg{display:none;width:16px;height:16px;fill:none;stroke:currentColor;stroke-width:2.6;stroke-linecap:round;stroke-linejoin:round}
.lfg-known[aria-pressed="true"]{border-color:var(--ok);background:var(--ok-soft);color:var(--ok)}
.lfg-known[aria-pressed="true"] svg{display:block}
.lfg-key{display:none;position:absolute;right:-6px;bottom:-6px;min-width:18px;height:18px;padding:0 4px;box-sizing:border-box;border-radius:9px;place-items:center;background:var(--text);color:var(--bg);box-shadow:0 0 0 2px var(--bg);font:700 11px/1 system-ui,sans-serif;white-space:nowrap;pointer-events:none}
.lfg-key[data-k="update"]{font-size:9.5px}
html[data-pad] .lfg-entry[data-current] .lfg-key:not(:empty){display:grid}
html[data-pad] .lfg-entry[data-boxed] .lfg-card>.lfg-key{display:none}
html[data-pad] .lfg-actions{gap:10px}
.lfg-entry+.lfg-entry{border-top:1px solid var(--border-strong);margin-top:16px;padding-top:12px}
.lfg-entry[data-current] .lfg-term{color:var(--accent)}
.lfg-meta{display:flex;flex-wrap:wrap;gap:4px;margin:.45em 2px .1em}
.lfg-pitch-tag,.lfg-freq{display:inline-flex;font-size:.72em;line-height:1.55;border-radius:5px;overflow:hidden;white-space:nowrap}
.lfg-pitch-tag{padding:0 .5em;font-weight:600;color:#111111;background:#59b2ff}
.lfg-pitch-tag b{margin-left:.3em}
.lfg-pitch-tag[data-pitch="atamadaka"]{background:#ff8686}
.lfg-pitch-tag[data-pitch="nakadaka"]{background:#ff9b54}
.lfg-pitch-tag[data-pitch="odaka"]{background:#67e47d}
.lfg-pitch-tag[data-pitch="kifuku"]{background:#bc99f6}
.lfg-freq-name{padding:0 .5em;font-weight:600;background:var(--freq-name);color:var(--freq-name-text)}
.lfg-freq-value{padding:0 .5em;background:var(--chip);color:var(--text)}
.lfg-path{color:var(--dim);font-size:.78em;margin:.25em 2px 0}
.lfg-dict{border:1px solid var(--border);border-radius:10px;background:var(--card);margin-top:8px;padding:7px 10px 9px;box-shadow:0 1px 4px rgba(0,0,0,.14)}
.lfg-source{display:inline-block;font-size:.68em;font-weight:700;letter-spacing:.02em;line-height:1.65;color:var(--accent);background:var(--soft);border-radius:5px;padding:0 .55em}
.lfg-fold{display:flex;align-items:center;justify-content:space-between;margin:-7px -10px -4px;padding:7px 10px 4px;min-height:30px;box-sizing:border-box;-webkit-tap-highlight-color:transparent}
.lfg-fold:active{background:var(--soft);border-radius:10px}
.lfg-fold[data-on]{background:var(--soft);box-shadow:inset 0 0 0 2px var(--accent);border-radius:10px}
.lfg-at{background:var(--soft)!important;box-shadow:inset 0 0 0 2px var(--accent)!important;border-radius:6px;scroll-margin:12px}
#lfg-here{display:grid;right:auto;bottom:auto;z-index:9}
.lfg-chevron{flex:none;width:18px;height:18px;fill:none;stroke:var(--dim);stroke-width:2.2;stroke-linecap:round;stroke-linejoin:round;transform:rotate(180deg)}
.lfg-dict[data-folded]{padding-bottom:7px}
.lfg-dict[data-folded]>.lfg-fold{margin-bottom:-7px;padding-bottom:7px}
.lfg-dict[data-folded]>:not(.lfg-fold){display:none}
.lfg-dict[data-folded] .lfg-chevron{transform:none}
.lfg-senses{margin:.3em 0 0;padding-left:1.35em}
.lfg-senses>li{margin:.15em 0}
.lfg-senses>li[data-picked]{background:var(--soft);box-shadow:-.6em 0 0 var(--soft),0 0 0 2px var(--accent);border-radius:6px}
.lfg-senses>li:only-child{list-style:none;margin-left:-1.35em}
.lfg-tags{margin-right:.35em}
.lfg-tag{display:inline-block;font-size:.66em;font-weight:700;line-height:1.5;color:#ffffff;background:#6f6f78;border-radius:4px;padding:0 .45em;margin-right:.25em;vertical-align:middle}
.lfg-message{color:var(--dim)}
.gloss-text,.gloss-list>li{white-space:pre-line}
.gloss-list,.gloss-sc-ul,.gloss-sc-ol{margin:0;padding-left:1.3em}
ul[data-sc-content="glossary"]{display:inline;padding:0}
ul[data-sc-content="glossary"]>li{display:inline}
ul[data-sc-content="glossary"]>li:not(:last-child)::after{content:"; "}
.gloss-sc-table{border-collapse:collapse;margin:.3em 0}
.gloss-sc-td,.gloss-sc-th{border:1px solid var(--border);padding:.15em .45em}
.gloss-sc-a{color:inherit;text-decoration:none}
.gloss-sc-a[href]{color:var(--accent);text-decoration:underline;border-radius:4px;-webkit-tap-highlight-color:transparent}
.gloss-sc-a[href]:active{background:var(--soft)}
.gloss-image{max-width:100%;height:auto}
"""
}
