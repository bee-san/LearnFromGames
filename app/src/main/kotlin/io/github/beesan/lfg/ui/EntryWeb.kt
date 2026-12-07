// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import io.github.beesan.lfg.App
import io.github.beesan.lfg.core.PadKeys
import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.core.Perf
import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.dict.FoldedDictionaries
import io.github.beesan.lfg.lookup.CardButton
import io.github.beesan.lfg.lookup.LookupState
import io.github.beesan.lfg.lookup.SensePicks
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayInputStream

/**
 * What a button in the list of entries asks for, with the entry's place in the list;
 * for [KANJI], the tapped kanji's code point instead. [BACK] goes from a kanji's entry, or a linked word's, back to
 * where it was reached from. [SENSE] is a sense tapped to pick it for the card, the entry and the sense in one
 * number ([SensePicks.link]); [FIND] a link in a definition to another word, the entry and the word's place among
 * its links ([EntryHtml.links]) in one number the same way. [UPDATE] puts this line on the card the word already has.
 */
enum class EntryLink { CARD, AUDIO, NOTE, KANJI, BACK, SENSE, FIND, UPDATE }

/** A card button's state as the entry page's script names it. */
fun CardButton.htmlState() = when (this) {
    CardButton.ADD -> "add"
    CardButton.ADDING -> "adding"
    CardButton.IN_ANKI -> "in-anki"
    CardButton.WAITING -> "waiting"
}

/**
 * What shows dictionary entries: [EntryNativeView], drawn by LFG, or [EntryWebView]; Settings › Controls › Draw entries
 * chooses ([io.github.beesan.lfg.Prefs.nativeEntries]). Both take the same page and do the same with its links.
 */
interface EntryDisplay {
    val view: View

    /** The popup over a game: the page is clear, so the popup's own see-through ground shows. Set before the first page. */
    var glass: Boolean

    /** The text's size, as a percentage. */
    var textZoom: Int

    fun show(entry: Entry?, styles: List<EntryHtml.Style>, message: String?, palette: Palette)

    fun showList(
        entries: List<Entry>, styles: List<EntryHtml.Style>, states: List<String>, current: Int, message: String?, palette: Palette,
        notes: Boolean = true, back: String? = null, picked: Map<Int, Set<Int>> = emptyMap(), keys: PadKeys? = null,
    )

    fun prewarm(styles: List<EntryHtml.Style>, palette: Palette)

    fun toTop()

    fun scrollBy(x: Int, y: Int)

    companion object {
        /** The one the settings ask for. */
        fun make(context: Context, media: (String, String) -> ByteArray?, onLink: ((EntryLink, Int) -> Unit)? = null): EntryDisplay {
            val native = (context.applicationContext as? App)?.settings?.prefs?.value?.nativeEntries ?: true
            return if (native) EntryNativeView(context, media, onLink) else EntryWebView(context, media, onLink)
        }
    }
}

/**
 * A WebView that shows dictionary entries in full: pictures, tables and
 * each dictionary's own styling. It loads nothing from the network; pictures
 * come from the dictionary's own files. The audio button is a link the view
 * catches and answers by playing the word.
 *
 * With [onLink] it shows every entry of a lookup ([showList]): over a game,
 * on the second screen, or for a stored line. Each button's link goes to
 * [onLink]. Only then does it run script, the page's own `lfgState`, which
 * sets the buttons without a reload.
 */
@SuppressLint("ViewConstructor", "SetJavaScriptEnabled")
class EntryWebView(
    context: Context,
    private val media: (dictionary: String, path: String) -> ByteArray?,
    private val onLink: ((EntryLink, Int) -> Unit)? = null,
) : WebView(context), EntryDisplay {
    override val view: View get() = this

    /**
     * The popup over a game: the page is clear, so the popup's own see-through
     * ground shows behind the entries. Set before the first page is shown.
     */
    override var glass = false

    override var textZoom: Int
        get() = settings.textZoom
        set(value) {
            settings.textZoom = value
        }
    private var shown: String? = null
    private var entry: Entry? = null
    private val audio = (context.applicationContext as? App)?.wordAudio
    private var loaded = false
    private var pending: String? = null
    private var listed: List<Entry>? = null
    private var listedCurrent = 0

    /**
     * Hidden while a new word's entries are on their way, until they are drawn: a window shown
     * again holds its last page, and after a change of dictionaries (another language) the new
     * page takes a second or more to load, all that time under the new word. Counts each hiding,
     * so only the last one's drawing shows the page again.
     */
    private var veils = 0L

    private fun veil() {
        alpha = 0f
        val id = ++veils
        // Whatever happens to the page, it is not left hidden.
        postDelayed({ if (veils == id) alpha = 1f }, 2_000)
    }

    /** Shown again once what is on the page now has been drawn. */
    private fun unveil() {
        if (alpha == 1f) return
        val id = veils
        postVisualStateCallback(id, object : VisualStateCallback() {
            override fun onComplete(requestId: Long) {
                if (requestId == veils) alpha = 1f
            }
        })
    }

    init {
        settings.javaScriptEnabled = onLink != null
        settings.blockNetworkLoads = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        isFocusable = false
        isFocusableInTouchMode = false
        isVerticalScrollBarEnabled = false
        // A dictionary folded away in one list is folded in them all, and stays so.
        if (onLink != null) {
            addJavascriptInterface(
                object {
                    @android.webkit.JavascriptInterface
                    fun fold(dictionary: String, folded: Boolean) = FoldedDictionaries.set(context, dictionary, folded)

                    // Called off the main thread.
                    @android.webkit.JavascriptInterface
                    fun pick(entry: Int, place: Int) {
                        post { onLink?.invoke(EntryLink.SENSE, SensePicks.link(entry, place)) }
                    }
                },
                "lfgApp",
            )
        }
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                if (url.scheme != EntryHtml.MEDIA_SCHEME) return null
                val segments = url.pathSegments
                val bytes = (if (segments.size >= 2) media(segments[0], segments.drop(1).joinToString("/")) else null)
                    ?: return WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                return WebResourceResponse(mime(url), null, ByteArrayInputStream(bytes))
            }

            // Nothing is ever navigated to: a button's link, or a dictionary's to another word, is handed to the app.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                val handler = onLink
                if (handler == null) {
                    if (url.toString() == EntryHtml.AUDIO_URL) entry?.let { audio?.play(it) }
                    return true
                }
                val to = "${url.scheme}://${url.host}"
                if (to == EntryHtml.FIND_URL) {
                    // The entry, then the word's place among the entry's links.
                    val at = url.pathSegments.mapNotNull { it.toIntOrNull() }
                    if (at.size == 2 && url.pathSegments.size == 2) handler(EntryLink.FIND, SensePicks.link(at[0], at[1]))
                    return true
                }
                val index = url.lastPathSegment?.toIntOrNull() ?: return true
                when (to) {
                    EntryHtml.CARD_URL -> handler(EntryLink.CARD, index)
                    EntryHtml.UPDATE_URL -> handler(EntryLink.UPDATE, index)
                    EntryHtml.NOTE_URL -> handler(EntryLink.NOTE, index)
                    EntryHtml.KANJI_URL -> handler(EntryLink.KANJI, index)
                    EntryHtml.BACK_URL -> handler(EntryLink.BACK, index)
                    EntryHtml.AUDIO_URL.substringBeforeLast('/') -> handler(EntryLink.AUDIO, index)
                }
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (!loaded && loadStarted != 0L) Perf.add("entry.load", System.nanoTime() - loadStarted)
                loaded = true
                pending?.let { run(it) } ?: unveil()
                pending = null
            }
        }
    }

    override fun show(entry: Entry?, styles: List<EntryHtml.Style>, message: String?, palette: Palette) {
        this.entry = entry
        listHead = null
        ground(palette)
        val html = EntryHtml.page(entry, styles, message, audio = entry != null && audio?.has(entry) == true, palette = palette, glass = glass)
        load(html)
    }

    /**
     * Every entry of a lookup with each one's card button in [states]
     * (`add`, `adding`, `in-anki`, `waiting`) and [current] marked as the
     * controller's. Only a new lookup reloads the page, so the scroll stays
     * put when a button changes; when L1 or R1 moves the controller to
     * another entry, the list scrolls to it. With [keys], the controller's
     * entry has the controller's buttons written on its own.
     */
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
            load(EntryHtml.page(null, styles, message, palette = palette, glass = glass))
            return
        }
        val head = Perf.measure("entry.head") { EntryHtml.listHead(styles, palette, glass) }
        val body = Perf.measure("entry.html") { EntryHtml.listBody(entries, notes, back) { audio?.has(it) == true } }
        val state = EntryHtml.foldScript(FoldedDictionaries.get(context)) + EntryHtml.pickedScript(picked) + EntryHtml.padScript(keys) + "lfgState([" + states.joinToString(",") { "'$it'" } + "],$current,$scroll)"
        val script = when {
            head != listHead -> {
                // New styles or colours: the whole page, once.
                listHead = head
                listBody = body
                pageBody = body
                load(head + body + EntryHtml.LIST_END)
                state
            }
            // The page is already there: only the entries change.
            body != listBody -> {
                veil()
                listBody = body
                swapStarted = System.nanoTime()
                Perf.add("entry.kchars", body.length * 1000L)
                "lfgShow(" + JsonPrimitive(body) + ");" + state
            }
            else -> state
        }
        if (loaded) {
            run(script)
            pageBody = listBody
        } else {
            // Still loading: whatever comes next replaces what was waiting, so it must carry the
            // entries too, or a change of buttons alone would leave the page as it loaded.
            pending = if (listBody != pageBody) "lfgShow(" + JsonPrimitive(listBody) + ");" + state else state
        }
    }

    /**
     * Loads the list's page with no entries yet, so the first lookup only
     * swaps its entries in (about 30 ms) instead of starting the page from
     * nothing (200-570 ms on the emulator). Does nothing once a page is up.
     */
    override fun prewarm(styles: List<EntryHtml.Style>, palette: Palette) {
        if (shown != null) return
        ground(palette)
        val head = Perf.measure("entry.head") { EntryHtml.listHead(styles, palette, glass) }
        listHead = head
        listBody = ""
        pageBody = ""
        load(head + EntryHtml.LIST_END)
    }

    /** Back to the top of the page: when the popup comes back from being parked, where its page was laid out one pixel wide. */
    override fun toTop() {
        scrollTo(0, 0)
        if (loaded) evaluateJavascript("window.scrollTo(0,0)", null)
    }

    private fun ground(palette: Palette) = setBackgroundColor(if (glass) android.graphics.Color.TRANSPARENT else palette.bg)

    private var listHead: String? = null
    private var listBody: String? = null

    /** The entries the page holds, or will once it has loaded and run what is waiting. */
    private var pageBody: String? = null
    private var swapStarted = 0L

    private fun run(script: String) {
        val started = swapStarted
        swapStarted = 0L
        evaluateJavascript(script) {
            if (started != 0L) Perf.add("entry.swap", System.nanoTime() - started)
            unveil()
        }
    }

    private var loadStarted = 0L

    private fun load(html: String) {
        if (html == shown) return
        shown = html
        veil()
        loaded = false
        pending = null
        loadStarted = System.nanoTime()
        Perf.add("entry.kchars", html.length * 1000L)  // shows as "ms": thousands of characters
        loadDataWithBaseURL("${EntryHtml.MEDIA_SCHEME}://entry/", html, "text/html", "utf-8", null)
    }

    private fun mime(url: Uri): String = when (url.lastPathSegment?.substringAfterLast('.', "")?.lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "avif" -> "image/avif"
        "svg" -> "image/svg+xml"
        else -> "application/octet-stream"
    }
}

/** Scrolls an [EntryList] from outside it: the pad's shoulder triggers, a page at a time. */
class EntryScroller {
    internal var view: EntryDisplay? = null

    /** By [dy] pixels, as the controller's stick scrolls it. */
    fun scrollBy(dy: Int) {
        view?.scrollBy(0, dy)
    }

    /** A good part of a page down, or up. */
    fun page(down: Boolean) {
        val view = view ?: return
        view.scrollBy(0, (if (down) 0.7f else -0.7f).times(view.view.height).toInt())
    }
}

/** Every entry of a lookup, each with its own buttons: [EntryWebView.showList] in Compose. */
@Composable
fun EntryList(
    state: LookupState,
    styles: List<EntryHtml.Style>,
    media: (String, String) -> ByteArray?,
    onLink: (EntryLink, Int) -> Unit,
    modifier: Modifier = Modifier,
    notes: Boolean = true,
    scroller: EntryScroller? = null,
) {
    AndroidView(
        factory = { EntryDisplay.make(it, media, onLink).also { view -> scroller?.view = view }.view },
        update = { (it as EntryDisplay).showList(state.entries, styles, state.buttons.map { b -> b.htmlState() }, state.entryIndex, state.message, Lfg.palette, notes, back = state.backTo, picked = state.picked) },
        modifier = modifier,
    )
}

@Composable
fun EntryWeb(
    entry: Entry?,
    styles: List<EntryHtml.Style>,
    message: String?,
    media: (String, String) -> ByteArray?,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        factory = { EntryDisplay.make(it, media).view },
        update = { (it as EntryDisplay).show(entry, styles, message, Lfg.palette) },
        modifier = modifier,
    )
}
