// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EdgeEffect
import android.widget.OverScroller
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import io.github.beesan.lfg.App
import io.github.beesan.lfg.core.PadKeys
import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.core.Perf
import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.dict.FoldedDictionaries
import io.github.beesan.lfg.entry.Element
import io.github.beesan.lfg.entry.Html
import io.github.beesan.lfg.entry.InlineContent
import io.github.beesan.lfg.entry.Page
import io.github.beesan.lfg.entry.Style
import io.github.beesan.lfg.entry.Stylesheet
import io.github.beesan.lfg.entry.SvgDrawable
import io.github.beesan.lfg.lookup.SensePicks
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Dictionary entries drawn by LFG itself rather than a WebView: the same page [EntryHtml] makes,
 * read with the same stylesheets (the app's and each dictionary's), laid out and painted on
 * Android's own text stack ([io.github.beesan.lfg.entry]). The page's one script is done here as
 * the changes it makes to the page ([applyState]), and its links go where [EntryWebView]'s do.
 */
@SuppressLint("ViewConstructor")
class EntryNativeView(
    context: Context,
    private val media: (dictionary: String, path: String) -> ByteArray?,
    private val onLink: ((EntryLink, Int) -> Unit)? = null,
) : View(context), EntryDisplay {
    override val view: View get() = this
    override var glass = false

    /** As WebView's `textZoom`: a percentage the text is drawn at. */
    override var textZoom = 100
        set(value) {
            if (field == value) return
            field = value
            restyle()
        }

    private val audio = (context.applicationContext as? App)?.wordAudio
    private var entry: Entry? = null
    private var shown: String? = null
    private var page: Page? = null
    private var listed: List<Entry>? = null
    private var listedCurrent = 0
    private var listHead: String? = null
    private var listBody: String? = null

    /** The state the page's script would hold: what it marked, and what is folded. */
    private var states: List<String> = emptyList()
    private var current = -1
    private var picked: Map<Int, Set<Int>> = emptyMap()
    private var keys: PadKeys? = null
    private var folded: MutableSet<String> = HashSet()

    private val density = resources.displayMetrics.density

    /** The theme's darkness decides `prefers-color-scheme`, as it does for a WebView. */
    private val dark: Boolean = run {
        val a = context.obtainStyledAttributes(intArrayOf(android.R.attr.isLightTheme))
        val light = if (a.hasValue(0)) a.getBoolean(0, true) else true
        a.recycle()
        !light
    }

    private var ground = Color.TRANSPARENT

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
    }

    // ---- What EntryWebView offers ----

    override fun show(entry: Entry?, styles: List<EntryHtml.Style>, message: String?, palette: Palette) {
        this.entry = entry
        listHead = null
        listed = null
        ground(palette)
        val html = EntryHtml.page(entry, styles, message, audio = entry != null && audio?.has(entry) == true, palette = palette, glass = glass)
        if (html == shown) return
        shown = html
        load(html)
        scrollTo(0, 0)
    }

    override fun showList(
        entries: List<Entry>, styles: List<EntryHtml.Style>, states: List<String>, current: Int, message: String?, palette: Palette,
        notes: Boolean, back: String?, picked: Map<Int, Set<Int>>, keys: PadKeys?,
    ) {
        ground(palette)
        val scroll = entries === listed && current != listedCurrent
        listed = entries
        listedCurrent = current
        if (entries.isEmpty()) {
            listHead = null
            val html = EntryHtml.page(null, styles, message, palette = palette, glass = glass)
            if (html != shown) {
                shown = html
                load(html)
                scrollTo(0, 0)
            }
            return
        }
        val head = Perf.measure("entry.head") { EntryHtml.listHead(styles, palette, glass) }
        val body = Perf.measure("entry.html") { EntryHtml.listBody(entries, notes, back) { audio?.has(it) == true } }
        this.states = states
        this.current = current
        this.picked = picked
        this.keys = keys
        folded = FoldedDictionaries.get(context).toMutableSet()
        val started = System.nanoTime()
        if (head != listHead || body != listBody) {
            val fresh = body != listBody
            listHead = head
            listBody = body
            shown = null
            load(head + body + EntryHtml.LIST_END, state = true)
            Perf.add("entry.kchars", body.length * 1000L)
            Perf.add("entry.native.swap", System.nanoTime() - started)
            // lfgShow: a new list starts at its top.
            if (fresh) scrollTo(0, 0)
        } else {
            page?.let {
                applyState(it.doc)
                restyle()
            }
            Perf.add("entry.native.state", System.nanoTime() - started)
        }
        if (scroll) {
            // lfgState's scrollIntoView: the controller's entry at the top.
            page?.let { p -> p.doc.byId("e$current")?.let { e -> p.topOf(e)?.let { scrollTo(0, it.roundToInt()) } } }
        }
    }

    /** Reads the app's stylesheet and the dictionaries' ahead of the first lookup, as the WebView loads its page then. */
    override fun prewarm(styles: List<EntryHtml.Style>, palette: Palette) {
        if (shown != null || page != null) return
        ground(palette)
        val head = Perf.measure("entry.head") { EntryHtml.listHead(styles, palette, glass) }
        Perf.measure("entry.native.prewarm") { sheetsOf(Html.document(head + EntryHtml.LIST_END)) }
    }

    override fun toTop() {
        scroller.forceFinished(true)
        scrollTo(0, 0)
    }

    private fun ground(palette: Palette) {
        ground = if (glass) Color.TRANSPARENT else palette.bg
        invalidate()
    }

    // ---- The page ----

    private val sheetCache = object : LinkedHashMap<String, Stylesheet>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Stylesheet>?) = size > 3
    }

    private fun sheetsOf(doc: Element): List<Stylesheet> {
        val list = ArrayList<Stylesheet>()
        doc.walk { e ->
            if (e.tag != "style") return@walk
            val css = e.textContent()
            list += sheetCache.getOrPut(css) { Perf.measure("entry.native.css") { Stylesheet.parse(css) } }
        }
        return list
    }

    private fun load(html: String, state: Boolean = false) {
        val doc = Perf.measure("entry.native.parse") { Html.document(html) }
        val sheets = sheetsOf(doc)
        // A page of one entry has no script; a list's state is set as its script would.
        if (state) applyState(doc)
        pressed.clear()
        selection = null
        page = Page(doc, sheets)
        restyle()
    }

    /** What lfgFold, lfgPicked, lfgPad and lfgState do to the page, done to its tree. */
    private fun applyState(doc: Element) {
        doc.walk { e ->
            if (e.hasClass("lfg-dict")) {
                val f = e.attrs["data-dictionary"] in folded
                if (f) e.attrs["data-folded"] = "" else e.attrs.remove("data-folded")
                e.elements.firstOrNull()?.attrs?.set("aria-expanded", if (f) "false" else "true")
            }
            if (e.tag == "li" && e.attrs.containsKey("data-g")) {
                val place = e.attrs["data-g"]?.toIntOrNull()
                val at = e.attrs["data-e"]?.toIntOrNull()
                if (at != null && place != null && picked[at]?.contains(place) == true) e.attrs["data-picked"] = "" else e.attrs.remove("data-picked")
            }
            if (e.hasClass("lfg-key")) {
                val k = keys
                e.setText(
                    if (k == null) "" else when (e.attrs["data-k"]) {
                        "listen" -> k.listen
                        "card" -> k.confirm
                        "update" -> "Start"
                        else -> ""
                    },
                )
            }
        }
        if (keys != null) doc.attrs["data-pad"] = "" else doc.attrs.remove("data-pad")
        for ((i, s) in states.withIndex()) {
            doc.byId("c$i")?.let { b ->
                b.attrs["data-state"] = s
                NAMES[s]?.let {
                    b.attrs["aria-label"] = it
                    b.attrs["title"] = it
                }
            }
            doc.byId("e$i")?.let { e -> if (i == current) e.attrs["data-current"] = "" else e.attrs.remove("data-current") }
        }
    }

    /** Styles and lays the page out again, at the view's width. */
    private fun restyle() {
        val p = page ?: return
        if (width <= 0) {
            requestLayout()
            return
        }
        Perf.measure("entry.native.layout") { p.lay(width.toFloat(), density, textZoom / 100f, dark, ::picture) }
        pressed.clear()
        scrollTo(scrollX, scrollY)
        invalidate()
        access.invalidateRoot()
    }

    private fun relayout() {
        val p = page ?: return
        if (width <= 0) return
        p.relayout(width.toFloat(), density, ::picture)
        scrollTo(scrollX, scrollY)
        invalidate()
    }

    private var laidWidth = 0

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != laidWidth) {
            laidWidth = w
            restyle()
        }
        scrollTo(scrollX, scrollY)
    }

    // ---- Pictures ----

    /** Pictures by address, the most recent few: a moving one stops when it leaves. */
    private val pictures = object : LinkedHashMap<String, Drawable?>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Drawable?>): Boolean {
            if (size <= 48) return false
            (eldest.value as? AnimatedImageDrawable)?.stop()
            return true
        }
    }

    /** The picture an `<img>` shows, or null while it is on its way (it is laid out again once it comes). */
    private fun picture(e: Element): Drawable? {
        val src = e.attrs["src"] ?: return null
        if (pictures.containsKey(src)) return pictures[src]
        pictures[src] = null
        val uri = Uri.parse(src)
        if (uri.scheme != EntryHtml.MEDIA_SCHEME) return null
        val segments = uri.pathSegments
        if (segments.size < 2) return null
        DECODER.execute {
            val bytes = media(segments[0], segments.drop(1).joinToString("/")) ?: return@execute
            val d: Drawable? = try {
                val head = String(bytes, 0, min(bytes.size, 256), Charsets.UTF_8).trimStart('\uFEFF', ' ', '\n', '\r', '\t')
                if (src.endsWith(".svg", ignoreCase = true) || head.startsWith("<svg") || (head.startsWith("<?xml") && "<svg" in String(bytes, Charsets.UTF_8))) {
                    SvgDrawable.parse(String(bytes, Charsets.UTF_8), dark)
                } else {
                    ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes)))
                }
            } catch (_: Exception) {
                null
            }
            if (d != null) post {
                if (!pictures.containsKey(src)) return@post
                pictures[src] = d
                if (d is AnimatedImageDrawable) {
                    d.callback = this
                    d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                    d.start()
                }
                relayout()
            }
        }
        return null
    }

    override fun verifyDrawable(who: Drawable): Boolean = pictures.containsValue(who) || super.verifyDrawable(who)

    // ---- Drawing ----

    private val selectionPaint = Paint().apply { color = 0x6633B5E5 }

    override fun onDraw(canvas: Canvas) {
        val started = System.nanoTime()
        if (Color.alpha(ground) != 0) canvas.drawColor(ground)
        val p = page ?: return
        val top = scrollY.toFloat()
        val bottom = top + height
        if (p.ground ushr 24 != 0) {
            val pg = Paint().apply { color = p.ground }
            canvas.drawRect(0f, top, width.toFloat(), max(bottom, p.height), pg)
        }
        p.paint(canvas, top, bottom, pressed)
        selection?.let { s -> for (r in p.rects(s.content, s.start, s.end, s.originX, s.originY)) canvas.drawRect(r, selectionPaint) }
        edges(canvas)
        Perf.add("entry.native.draw", System.nanoTime() - started)
    }

    /** How tall the whole page is, in pixels: for the bench, which draws it whole. */
    val pageHeight: Int get() = (page?.height ?: 0f).roundToInt()

    /** Draws the whole page, not only what is in sight: the bench's pictures. */
    fun drawWhole(canvas: Canvas) {
        if (Color.alpha(ground) != 0) canvas.drawColor(ground)
        val p = page ?: return
        if (p.ground ushr 24 != 0) canvas.drawColor(p.ground)
        p.paint(canvas, 0f, p.height, emptyMap())
    }

    // ---- Scrolling ----

    private val scroller = OverScroller(context)
    private val config = ViewConfiguration.get(context)
    private val slop = config.scaledTouchSlop
    private var velocity: VelocityTracker? = null
    private val edgeTop = EdgeEffect(context)
    private val edgeBottom = EdgeEffect(context)

    private val maxScroll: Int get() = max(0, ((page?.height ?: 0f) - height).roundToInt())

    override fun scrollTo(x: Int, y: Int) {
        super.scrollTo(0, y.coerceIn(0, maxScroll))
    }

    override fun computeVerticalScrollRange(): Int = max(height, (page?.height ?: 0f).roundToInt())

    override fun canScrollVertically(direction: Int): Boolean = if (direction < 0) scrollY > 0 else scrollY < maxScroll

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val y = scroller.currY
            if (y < 0 && scrollY > 0 && edgeTop.isFinished) edgeTop.onAbsorb(scroller.currVelocity.toInt())
            if (y > maxScroll && scrollY < maxScroll && edgeBottom.isFinished) edgeBottom.onAbsorb(scroller.currVelocity.toInt())
            scrollTo(0, y)
            postInvalidateOnAnimation()
        }
    }

    private fun edges(canvas: Canvas) {
        if (!edgeTop.isFinished) {
            canvas.save()
            canvas.translate(0f, scrollY.toFloat())
            edgeTop.setSize(width, height)
            if (edgeTop.draw(canvas)) postInvalidateOnAnimation()
            canvas.restore()
        }
        if (!edgeBottom.isFinished) {
            canvas.save()
            canvas.translate(width.toFloat(), (scrollY + height).toFloat())
            canvas.rotate(180f)
            edgeBottom.setSize(width, height)
            if (edgeBottom.draw(canvas)) postInvalidateOnAnimation()
            canvas.restore()
        }
    }

    // ---- Touch: taps, presses, scrolling, long-press selection ----

    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false
    private var target: Element? = null
    private val pressed = HashMap<Element, Style>()
    private var longPressed = false

    private val pressLater = Runnable { press(target) }
    private val longPress = Runnable {
        longPressed = true
        pressed.clear()
        selectAt(downX, downY + scrollY)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val v = velocity ?: VelocityTracker.obtain().also { velocity = it }
        v.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!scroller.isFinished) {
                    scroller.abortAnimation()
                    // A touch that stops a fling taps nothing.
                    target = null
                } else {
                    target = page?.hit(event.x, event.y + scrollY)?.element
                }
                downX = event.x
                downY = event.y
                lastY = event.y
                dragging = false
                longPressed = false
                selection?.let { clearSelection() }
                parent?.requestDisallowInterceptTouchEvent(canScrollVertically(1) || canScrollVertically(-1))
                // As a browser does: pressed after a moment, so a scroll does not flash what it started on.
                postDelayed(pressLater, PRESS_DELAY)
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (longPressed) {
                    extendSelection(event.x, event.y + scrollY)
                    return true
                }
                val dy = lastY - event.y
                if (!dragging && (abs(event.y - downY) > slop || abs(event.x - downX) > slop)) {
                    dragging = true
                    unpress()
                }
                if (dragging) {
                    val next = scrollY + dy.roundToInt()
                    if (next < 0) edgeTop.onPullDistance(-next.toFloat() / height, event.x / width)
                    else if (next > maxScroll) edgeBottom.onPullDistance((next - maxScroll).toFloat() / height, 1f - event.x / width)
                    scrollTo(0, next)
                    lastY = event.y
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(pressLater)
                removeCallbacks(longPress)
                if (longPressed) {
                    selection?.let { startSelectionMode() }
                } else if (dragging) {
                    v.computeCurrentVelocity(1000, config.scaledMaximumFlingVelocity.toFloat())
                    val vy = -v.yVelocity.toInt()
                    if (abs(vy) > config.scaledMinimumFlingVelocity) {
                        scroller.fling(0, scrollY, 0, vy, 0, 0, 0, maxScroll, 0, height / 6)
                        postInvalidateOnAnimation()
                    }
                } else {
                    val t = target
                    if (t != null) {
                        if (pressed.isEmpty()) press(t)
                        // The pressed look shows for a moment, as a tap's :active does.
                        postDelayed({ unpress() }, 60)
                        click(t)
                    }
                }
                edgeTop.onRelease()
                edgeBottom.onRelease()
                velocity?.recycle()
                velocity = null
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(pressLater)
                removeCallbacks(longPress)
                unpress()
                edgeTop.onRelease()
                edgeBottom.onRelease()
                velocity?.recycle()
                velocity = null
            }
        }
        return true
    }

    /** The element and those it is inside are `:active`, and take the look their rules give them then. */
    private fun press(e: Element?) {
        val p = page ?: return
        if (e == null || dragging) return
        pressed.clear()
        val chain = generateSequence(e) { it.parent }.toList()
        chain.forEach { it.active = true }
        for (x in chain) p.pressedStyle(x)?.let { pressed[x] = it }
        chain.forEach { it.active = false }
        if (pressed.isNotEmpty()) invalidate()
    }

    private fun unpress() {
        if (pressed.isEmpty()) return
        pressed.clear()
        invalidate()
    }

    /**
     * A tap, as the page would take it: each `onclick` from the element tapped outwards (the page's
     * three: fold a dictionary, pick a meaning, and stop the tap there), then the link it is in, or
     * the `<summary>` that opens its `<details>`.
     */
    private fun click(target: Element) {
        var e: Element? = target
        while (e != null) {
            val handler = e.attrs["onclick"]
            if (handler != null) {
                if (handler.contains("lfgToggle")) toggle(e)
                if (handler.contains("lfgPick")) {
                    val at = e.attrs["data-e"]?.toIntOrNull()
                    val place = e.attrs["data-g"]?.toIntOrNull()
                    if (at != null && place != null) onLink?.let { link -> post { link(EntryLink.SENSE, SensePicks.link(at, place)) } }
                }
                if (handler.contains("stopPropagation")) break
            }
            e = e.parent
        }
        // The default action: of the innermost link or summary.
        var d: Element? = target
        while (d != null) {
            if (d.tag == "a" && d.attrs.containsKey("href")) {
                follow(d.attrs["href"]!!)
                return
            }
            if (d.tag == "summary" && d.parent?.tag == "details" && d.parent?.elements?.firstOrNull { it.tag == "summary" } === d) {
                val details = d.parent!!
                if (details.attrs.containsKey("open")) details.attrs.remove("open") else details.attrs["open"] = ""
                restyle()
                return
            }
            d = d.parent
        }
    }

    /** lfgToggle: a dictionary's name folds it away in every entry, or unfolds it, and the app keeps that for every list. */
    private fun toggle(head: Element) {
        val name = head.parent?.attrs?.get("data-dictionary") ?: return
        val fold = name !in folded
        if (fold) folded += name else folded -= name
        page?.let { applyState(it.doc) }
        restyle()
        FoldedDictionaries.set(context, name, fold)
    }

    /** Where a link goes: [EntryWebView]'s shouldOverrideUrlLoading, step for step. */
    private fun follow(href: String) {
        val url = Uri.parse(href)
        if (url.scheme == null) return
        val handler = onLink
        if (handler == null) {
            if (url.toString() == EntryHtml.AUDIO_URL) entry?.let { audio?.play(it) }
            return
        }
        val to = "${url.scheme}://${url.host}"
        if (to == EntryHtml.FIND_URL) {
            val at = url.pathSegments.mapNotNull { it.toIntOrNull() }
            if (at.size == 2 && url.pathSegments.size == 2) handler(EntryLink.FIND, SensePicks.link(at[0], at[1]))
            return
        }
        val index = url.lastPathSegment?.toIntOrNull() ?: return
        when (to) {
            EntryHtml.CARD_URL -> handler(EntryLink.CARD, index)
            EntryHtml.UPDATE_URL -> handler(EntryLink.UPDATE, index)
            EntryHtml.NOTE_URL -> handler(EntryLink.NOTE, index)
            EntryHtml.KANJI_URL -> handler(EntryLink.KANJI, index)
            EntryHtml.BACK_URL -> handler(EntryLink.BACK, index)
            EntryHtml.AUDIO_URL.substringBeforeLast('/') -> handler(EntryLink.AUDIO, index)
        }
    }

    // ---- Selecting text to copy, as a long press in a WebView does ----

    private class Selection(val content: InlineContent, val anchor: Int, var start: Int, var end: Int, val originX: Float, val originY: Float)

    private var selection: Selection? = null
    private var mode: ActionMode? = null

    private fun selectAt(x: Float, y: Float) {
        val hit = page?.hit(x, y) ?: return
        val content = hit.content ?: return
        if (hit.offset < 0) return
        val text = content.text.toString()
        val words = java.text.BreakIterator.getWordInstance()
        words.setText(text)
        val at = hit.offset.coerceIn(0, max(0, text.length - 1))
        var start = words.preceding(at + 1).takeIf { it != java.text.BreakIterator.DONE } ?: 0
        var end = words.following(at).takeIf { it != java.text.BreakIterator.DONE } ?: text.length
        if (end <= start) {
            start = at
            end = min(text.length, at + 1)
        }
        selection = Selection(content, at, start, end, hit.originX, hit.originY)
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        parent?.requestDisallowInterceptTouchEvent(true)
        invalidate()
    }

    /** Dragging after the long press widens the selection over the same text. */
    private fun extendSelection(x: Float, y: Float) {
        val s = selection ?: return
        val layout = s.content.layout ?: return
        val line = layout.getLineForVertical((y - s.originY).toInt().coerceAtLeast(0))
        val at = layout.getOffsetForHorizontal(line, x - s.originX)
        s.start = min(s.anchor, at)
        s.end = max(s.anchor + 1, at).coerceAtMost(s.content.text.length)
        invalidate()
    }

    private fun selectedText(): String {
        val s = selection ?: return ""
        return s.content.text.subSequence(s.start, s.end).toString().replace("￼", "").trim()
    }

    private fun startSelectionMode() {
        mode?.finish()
        mode = startActionMode(
            object : ActionMode.Callback2() {
                override fun onCreateActionMode(m: ActionMode, menu: Menu): Boolean {
                    menu.add(Menu.NONE, android.R.id.copy, 0, android.R.string.copy)
                    menu.add(Menu.NONE, android.R.id.selectAll, 1, android.R.string.selectAll)
                    return true
                }

                override fun onPrepareActionMode(m: ActionMode, menu: Menu) = false

                override fun onActionItemClicked(m: ActionMode, item: MenuItem): Boolean {
                    when (item.itemId) {
                        android.R.id.copy -> {
                            val clip = context.getSystemService(ClipboardManager::class.java)
                            clip?.setPrimaryClip(ClipData.newPlainText("entry", selectedText()))
                            m.finish()
                        }
                        android.R.id.selectAll -> selection?.let {
                            it.start = 0
                            it.end = it.content.text.length
                            invalidate()
                        }
                    }
                    return true
                }

                override fun onDestroyActionMode(m: ActionMode) {
                    mode = null
                    selection = null
                    invalidate()
                }

                override fun onGetContentRect(m: ActionMode, view: View, outRect: Rect) {
                    val s = selection ?: return
                    val rects = page?.rects(s.content, s.start, s.end, s.originX, s.originY).orEmpty()
                    val first = rects.firstOrNull() ?: return
                    outRect.set(first.left.toInt(), (first.top - scrollY).toInt(), first.right.toInt(), (first.bottom - scrollY).toInt())
                }
            },
            ActionMode.TYPE_FLOATING,
        )
    }

    private fun clearSelection() {
        mode?.finish()
        selection = null
        invalidate()
    }

    // ---- TalkBack: the page's text and buttons as items of their own ----

    private val access = Access()

    private inner class Access : ExploreByTouchHelper(this) {
        private var items: List<Pair<String, Element?>> = emptyList()
        private var bounds: List<android.graphics.RectF> = emptyList()

        private fun refresh() {
            val p = page ?: run {
                items = emptyList()
                bounds = emptyList()
                return
            }
            val actions = p.actions()
            val texts = p.texts()
            val all = (actions.map { (e, r) -> Triple(label(e), e as Element?, r) } + texts.map { (t, r) -> Triple(t, null, r) })
                .sortedWith(compareBy({ it.third.top }, { it.third.left }))
            items = all.map { it.first to it.second }
            bounds = all.map { it.third }
        }

        private fun label(e: Element): String = e.attrs["aria-label"] ?: e.attrs["title"] ?: e.textContent().trim()

        override fun getVirtualViewAt(x: Float, y: Float): Int {
            if (items.isEmpty()) refresh()
            val py = y + scrollY
            // Buttons over the text they sit in.
            for ((k, r) in bounds.withIndex()) if (items[k].second != null && r.contains(x, py)) return k
            for ((k, r) in bounds.withIndex()) if (r.contains(x, py)) return k
            return INVALID_ID
        }

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            refresh()
            for (k in items.indices) virtualViewIds += k
        }

        override fun onPopulateNodeForVirtualView(virtualViewId: Int, node: AccessibilityNodeInfoCompat) {
            val item = items.getOrNull(virtualViewId)
            val r = bounds.getOrNull(virtualViewId)
            node.text = item?.first ?: ""
            node.contentDescription = item?.first ?: ""
            val rect = Rect()
            r?.let { rect.set(it.left.toInt(), (it.top - scrollY).toInt(), it.right.toInt(), (it.bottom - scrollY).toInt()) }
            if (rect.isEmpty) rect.set(0, 0, 1, 1)
            @Suppress("DEPRECATION")
            node.setBoundsInParent(rect)
            if (item?.second != null) {
                node.isClickable = true
                node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
                node.className = android.widget.Button::class.java.name
            }
        }

        override fun onPerformActionForVirtualView(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            if (action != AccessibilityNodeInfo.ACTION_CLICK) return false
            val e = items.getOrNull(virtualViewId)?.second ?: return false
            click(e)
            return true
        }
    }

    init {
        ViewCompat.setAccessibilityDelegate(this, access)
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean = access.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    companion object {
        private const val PRESS_DELAY = 80L
        private val NAMES = mapOf("add" to "Add card", "adding" to "Adding…", "in-anki" to "Open in AnkiDroid", "waiting" to "Waiting for AnkiDroid")
        private val DECODER = Executors.newFixedThreadPool(2) { r -> Thread(r, "entry-pictures").apply { isDaemon = true } }
    }
}
