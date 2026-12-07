// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.os.Debug
import android.view.Choreographer
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import io.github.beesan.lfg.core.PadKeys
import io.github.beesan.lfg.core.Palette
import io.github.beesan.lfg.dict.Entry
import io.github.beesan.lfg.dict.EntryHtml
import io.github.beesan.lfg.ui.EntryDisplay
import io.github.beesan.lfg.ui.EntryNativeView
import io.github.beesan.lfg.ui.EntryWebView
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Where the bench's views are put on screen. */
class EntryBenchActivity : Activity() {
    lateinit var frame: FrameLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        frame = FrameLayout(this)
        setContentView(frame)
    }
}

/**
 * Debug builds only: the dictionary entry drawn by LFG ([EntryNativeView]) against the WebView
 * ([EntryWebView]), on real lookups in `entrybench/fixtures.json` (tools/entry_bench.sh makes and
 * pushes it). Times each from the call until its frame is on screen, alternating the two:
 *
 *     adb shell am instrument -w -e rounds 3 io.github.beesan.lfg/.EntryBench
 *
 * With `-e shots true` it draws each lookup whole with both, side by side, into `entrybench/shots/`.
 */
class EntryBench : Instrumentation() {
    private var arguments: Bundle? = null

    override fun onCreate(arguments: Bundle?) {
        this.arguments = arguments
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = Bundle()
        result.putString("stream", try { run() } catch (e: Throwable) { "EntryBench failed: ${e.stackTraceToString()}" } + "\n")
        finish(0, result)
    }

    private class Lookup(val word: String, val entries: List<Entry>)

    private lateinit var activity: EntryBenchActivity
    private lateinit var styles: List<EntryHtml.Style>
    private val palette = Palette.of(Palette.PINK, Palette.THEME_DARK, systemDark = true)
    private val width = 1000
    private val height = 1500

    private fun run(): String {
        val dir = File(targetContext.filesDir, "entrybench")
        val json = Json { ignoreUnknownKeys = true }
        val root = json.parseToJsonElement(File(dir, "fixtures.json").readText()).jsonObject
        styles = root["styles"]!!.jsonArray.map { val o = it.jsonObject; EntryHtml.Style(o["dictionary"]!!.jsonPrimitive.content, o["css"]!!.jsonPrimitive.content) }
        val lookups = root["lookups"]!!.jsonArray.map { l ->
            val o = l.jsonObject
            Lookup(o["word"]!!.jsonPrimitive.content, o["entries"]!!.jsonArray.map { json.decodeFromJsonElement(Entry.serializer(), it) })
        }
        val intent = Intent(Intent.ACTION_MAIN).setClassName(targetContext, EntryBenchActivity::class.java.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        activity = startActivitySync(intent) as EntryBenchActivity
        waitForIdleSync()
        return if (arguments?.getString("shots") == "true") shots(dir, lookups) else bench(lookups)
    }

    private fun <T> main(block: () -> T): T {
        var out: Result<T>? = null
        runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    private fun make(native: Boolean): EntryDisplay = main {
        val v: EntryDisplay = if (native) EntryNativeView(activity, { _, _ -> null }) { _, _ -> } else EntryWebView(activity, { _, _ -> null }) { _, _ -> }
        activity.frame.removeAllViews()
        activity.frame.addView(v.view, FrameLayout.LayoutParams(width, height))
        v
    }

    private fun drop(v: EntryDisplay) = main {
        activity.frame.removeView(v.view)
        (v as? WebView)?.destroy()
    }

    /**
     * Calls [show] on the main thread and waits until what it showed is on screen: a WebView's
     * page drawn (it is hidden until then, or, for a change of buttons, a visual-state callback
     * after it), then the frame that shows it committed. Milliseconds.
     */
    private fun timed(v: EntryDisplay, show: () -> Unit): Double {
        val done = CountDownLatch(1)
        var start = 0L
        var end = 0L
        main {
            val view = v.view
            start = System.nanoTime()
            val wasVeiled = view.alpha == 0f
            show()
            fun commit() {
                view.viewTreeObserver.registerFrameCommitCallback {
                    end = System.nanoTime()
                    done.countDown()
                }
                view.invalidate()
            }
            if (v is WebView) {
                if (view.alpha == 0f || wasVeiled) {
                    // Shown again once its page is drawn.
                    val frames = Choreographer.getInstance()
                    lateinit var watch: Choreographer.FrameCallback
                    watch = Choreographer.FrameCallback { if (view.alpha == 1f) commit() else frames.postFrameCallback(watch) }
                    frames.postFrameCallback(watch)
                } else {
                    v.postVisualStateCallback(1, object : WebView.VisualStateCallback() {
                        override fun onComplete(requestId: Long) = commit()
                    })
                }
            } else {
                commit()
            }
        }
        check(done.await(60, TimeUnit.SECONDS)) { "not drawn within a minute" }
        return (end - start) / 1e6
    }

    private fun show(v: EntryDisplay, l: Lookup, states: List<String>? = null, current: Int = 0, keys: PadKeys? = null) {
        v.showList(l.entries, styles, states ?: l.entries.map { "add" }, current, null, palette, keys = keys)
    }

    private fun bench(lookups: List<Lookup>): String {
        val rounds = arguments?.getString("rounds")?.toIntOrNull() ?: 3
        val times = LinkedHashMap<String, MutableList<Double>>()
        fun add(name: String, ms: Double) = times.getOrPut(name) { ArrayList() }.add(ms)
        val engines = listOf("native" to true, "webview" to false)
        val memory = StringBuilder()

        // The very first in the process: a WebView loads Chromium then.
        for ((name, native) in engines.reversed()) {
            val v = make(native)
            add("$name: first ever in the process", timed(v) { show(v, lookups[0]) })
            drop(v)
        }
        // A new view's first lookup, with no page loaded ahead.
        repeat(rounds) {
            for ((name, native) in engines) {
                val v = make(native)
                add("$name: new view, first lookup", timed(v) { show(v, lookups[it % lookups.size]) })
                drop(v)
            }
        }
        // As the popup over a game: made and prewarmed ahead, then the first lookup.
        repeat(rounds) {
            for ((name, native) in engines) {
                val v = make(native)
                add("$name: prewarm", timed(v) { v.prewarm(styles, palette) })
                Thread.sleep(300)
                add("$name: first lookup after prewarm", timed(v) { show(v, lookups[(it + 1) % lookups.size]) })
                drop(v)
            }
        }
        // The lookups after: every word in turn, on one view each.
        val views = engines.associate { (name, native) -> name to make(native).also { v -> main { v.view.visibility = View.VISIBLE } } }
        for ((name, _) in engines) {
            // Both views on screen at once, one above the other's place: each is timed while it is the one shown.
            val v = views.getValue(name)
            main {
                activity.frame.removeAllViews()
                activity.frame.addView(v.view, FrameLayout.LayoutParams(width, height))
            }
            timed(v) { v.prewarm(styles, palette) }
            val before = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
            repeat(rounds) {
                for (l in lookups) {
                    add("$name: next lookup", timed(v) { show(v, l) })
                    // A card button changing (Add → Adding → In Anki), as after A is pressed.
                    val adding = l.entries.map { "add" }.toMutableList().also { s -> s[0] = "adding" }
                    add("$name: button change", timed(v) { show(v, l, adding) })
                    // The controller's entry moves (R1), with the pad's buttons written.
                    if (l.entries.size > 1) add("$name: next entry (R1)", timed(v) { show(v, l, adding, 1, PadKeys("A", "Y")) })
                }
            }
            Runtime.getRuntime().gc()
            Thread.sleep(500)
            val after = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
            memory.append("%-8s app process PSS %6d KB (+%d KB over the run), Java heap %d KB, native heap %d KB\n".format(
                name, after.totalPss, after.totalPss - before.totalPss, after.dalvikPrivateDirty, after.nativePrivateDirty,
            ))
            drop(v)
        }
        return buildString {
            append("EntryBench: ${lookups.size} lookups (${lookups.sumOf { it.entries.size }} entries), $rounds rounds, view ${width}x$height px\n")
            for ((name, list) in times) {
                val sorted = list.sorted()
                append("%-40s n=%3d  median %7.1f ms  mean %7.1f ms  p90 %7.1f ms  max %7.1f ms\n".format(
                    name, list.size, sorted[sorted.size / 2], list.average(), sorted[(sorted.size * 9 / 10).coerceAtMost(sorted.lastIndex)], sorted.last(),
                ))
            }
            append(memory)
            append("Steps: ${io.github.beesan.lfg.core.Perf.report()}\n")
            append("(A WebView's page is drawn in its own renderer process, whose memory the app's PSS leaves out: tools/entry_bench.sh reads it.)\n")
        }
    }

    /** Each lookup drawn whole by both, side by side (LFG left, WebView right), in a few states. */
    private fun shots(dir: File, lookups: List<Lookup>): String {
        val out = File(dir, "shots").apply { deleteRecursively(); mkdirs() }
        val report = StringBuilder("EntryBench shots: LFG left, WebView right\n")
        val native = make(true) as EntryNativeView
        val web = make(false) as EntryWebView
        main {
            activity.frame.removeAllViews()
            // The WebView on screen, to be taken from it; LFG's view draws itself whole wherever it is.
            activity.frame.addView(web, FrameLayout.LayoutParams(width, height))
            activity.frame.addView(native, FrameLayout.LayoutParams(width, height).apply { topMargin = height })
        }
        class Case(val name: String, val lookup: Lookup, val states: List<String>? = null, val current: Int = 0, val keys: PadKeys? = null)
        val cases = lookups.map { Case(it.word, it) } + listOfNotNull(
            lookups.firstOrNull { it.entries.size > 1 }?.let { Case("${it.word}-pad", it, it.entries.map { "in-anki" }, 1, PadKeys("A", "Y")) },
        )
        for ((i, c) in cases.withIndex()) {
            android.util.Log.i("EntryBench", "shot $i ${c.name}")
            timed(native) { show(native, c.lookup, c.states, c.current, c.keys) }
            timed(web) { show(web, c.lookup, c.states, c.current, c.keys) }
            Thread.sleep(400)
            val left = main {
                val a = Bitmap.createBitmap(width, native.pageHeight.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                native.drawWhole(Canvas(a))
                a
            }
            val right = whole(web)
            val h = maxOf(left.height, right.height)
            val both = Bitmap.createBitmap(width * 2 + 8, h, Bitmap.Config.ARGB_8888)
            Canvas(both).apply {
                drawColor(Color.MAGENTA)
                drawBitmap(left, 0f, 0f, null)
                drawBitmap(right, width + 8f, 0f, Paint())
            }
            val name = "%02d-%s.png".format(i, c.name.filter { it.isLetterOrDigit() || it == '-' })
            File(out, name).outputStream().use { both.compress(Bitmap.CompressFormat.PNG, 100, it) }
            report.append("%-24s LFG %5d px  WebView %5d px  (%+.1f%%)  differing pixels %.1f%%\n".format(
                c.name, left.height, right.height, (left.height - right.height) * 100.0 / right.height, differing(left, right),
            ))
            left.recycle()
            right.recycle()
            both.recycle()
        }
        report.append("Pictures in ${out.path}\n")
        report.append("Steps: ${io.github.beesan.lfg.core.Perf.report()}\n")
        return report.toString()
    }

    private fun resources() = targetContext.resources

    /** The WebView's whole page, a screen at a time: scrolled, waited for, and taken from the screen. */
    private fun whole(web: EntryWebView): Bitmap {
        val total = main { (web.contentHeight * resources().displayMetrics.density).toInt().coerceAtLeast(1) }
        val out = Bitmap.createBitmap(width, total, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        var y = 0
        while (y < total) {
            val at = minOf(y, (total - height).coerceAtLeast(0))
            main { web.scrollTo(0, at) }
            // The scroll and its drawing reach the screen.
            val drawn = CountDownLatch(1)
            main { web.postVisualStateCallback(2, object : WebView.VisualStateCallback() { override fun onComplete(requestId: Long) { drawn.countDown() } }) }
            drawn.await(20, TimeUnit.SECONDS)
            Thread.sleep(700)
            waitForIdleSync()
            android.util.Log.i("EntryBench", "copy $y of $total")
            val place = main { IntArray(2).also { web.getLocationInWindow(it) } }
            val src = android.graphics.Rect(place[0], place[1] + (y - at), place[0] + width, place[1] + minOf(height, total - at))
            val shot = Bitmap.createBitmap(src.width(), src.height(), Bitmap.Config.ARGB_8888)
            val copied = CountDownLatch(1)
            main { android.view.PixelCopy.request(activity.window, src, shot, { copied.countDown() }, android.os.Handler(android.os.Looper.getMainLooper())) }
            copied.await(20, TimeUnit.SECONDS)
            canvas.drawBitmap(shot, 0f, y.toFloat(), null)
            shot.recycle()
            y += src.height().coerceAtLeast(1)
        }
        main { web.scrollTo(0, 0) }
        return out
    }

    /** The share of pixels over the shorter height that differ by more than a little in any channel. */
    private fun differing(a: Bitmap, b: Bitmap): Double {
        val h = minOf(a.height, b.height)
        val ra = IntArray(a.width)
        val rb = IntArray(b.width)
        var differ = 0L
        for (y in 0 until h) {
            a.getPixels(ra, 0, a.width, 0, y, a.width, 1)
            b.getPixels(rb, 0, b.width, 0, y, b.width, 1)
            for (x in ra.indices) {
                val p = ra[x]
                val q = rb[x]
                if (abs((p shr 16 and 255) - (q shr 16 and 255)) > 24 || abs((p shr 8 and 255) - (q shr 8 and 255)) > 24 || abs((p and 255) - (q and 255)) > 24) differ++
            }
        }
        return differ * 100.0 / (h.toLong() * a.width).coerceAtLeast(1)
    }
}
