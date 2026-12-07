// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.entry

import android.graphics.Paint
import android.graphics.Typeface
import android.os.LocaleList
import android.text.TextPaint
import java.util.concurrent.ConcurrentHashMap

/**
 * The system's fonts as a WebView picks them for an entry: `system-ui` and `sans-serif` are Roboto,
 * with each language's own shapes from the `lang` the text is marked with (Japanese, Chinese and
 * Korean kanji differ), as `:lang(ja)` and the like ask for.
 */
object Fonts {
    private val typefaces = ConcurrentHashMap<String, Typeface>()
    private val locales = ConcurrentHashMap<String, LocaleList>()
    private val metrics = ConcurrentHashMap<String, Paint.FontMetrics>()

    /** The generic family a `font-family` list comes to on Android. */
    fun generic(family: String): String {
        for (raw in family.split(',')) {
            val f = Values.unquote(raw.trim()).lowercase()
            when {
                f.isEmpty() -> continue
                f == "monospace" || "mono" in f || "courier" in f || "consolas" in f -> return "monospace"
                f == "serif" || ("serif" in f && "sans" !in f) || "mincho" in f || "明朝" in f || "times" in f || "georgia" in f -> return "serif"
                f == "cursive" || f == "fantasy" -> return "sans-serif"
                f == "sans-serif" || f == "system-ui" || "sans" in f || "gothic" in f || "ゴシック" in f || "roboto" in f ||
                    "arial" in f || "helvetica" in f || "-apple-system" in f || "blinkmacsystemfont" in f || "segoe" in f || "meiryo" in f -> return "sans-serif"
                // A font the device does not have: the browser tries the next one in the list.
                else -> continue
            }
        }
        return "sans-serif"
    }

    fun typeface(style: Style): Typeface {
        val generic = generic(style.family)
        val key = "$generic/${style.fontWeight}/${style.italic}"
        return typefaces.getOrPut(key) {
            val base = when (generic) {
                "serif" -> Typeface.SERIF
                "monospace" -> Typeface.MONOSPACE
                else -> Typeface.DEFAULT
            }
            Typeface.create(base, style.fontWeight.coerceIn(1, 1000), style.italic)
        }
    }

    fun locale(lang: String?): LocaleList? {
        if (lang.isNullOrEmpty()) return null
        return locales.getOrPut(lang) { LocaleList.forLanguageTags(lang) }
    }

    /** Sets [paint] to draw [style]'s text at [scale] screen pixels a CSS pixel. */
    fun apply(paint: TextPaint, style: Style, scale: Float) {
        paint.typeface = typeface(style)
        paint.textSize = style.fontSize * scale
        locale(style.lang)?.let { paint.textLocales = it }
        paint.letterSpacing = if (style.letterSpacing != 0f && style.fontSize > 0f) style.letterSpacing / style.fontSize else 0f
        paint.wordSpacing = style.wordSpacing * scale
        paint.isFakeBoldText = false
        paint.color = style.color
    }

    /**
     * The ascent and descent CSS uses for [style]'s inline box: those of its first font. Japanese,
     * Chinese and Korean text names a CJK font first (`:lang(ja)`), whose ascent and descent are
     * larger than Roboto's.
     */
    fun metrics(style: Style, scale: Float, paint: TextPaint): Paint.FontMetrics {
        style.metrics?.let { if (style.metricsScale == scale) return it }
        return measure(style, scale, paint).also {
            style.metrics = it
            style.metricsScale = scale
        }
    }

    private fun measure(style: Style, scale: Float, paint: TextPaint): Paint.FontMetrics {
        val cjk = cjk(style)
        val key = "${generic(style.family)}/${style.fontWeight}/${style.italic}/${style.fontSize * scale}/${if (cjk) style.lang else ""}"
        return metrics.getOrPut(key) {
            val p = TextPaint(paint)
            apply(p, style, scale)
            val m = Paint.FontMetrics()
            if (cjk) {
                // The metrics of the font that draws kanji in this language.
                val fm = Paint.FontMetricsInt()
                p.getFontMetricsInt("漢", 0, 1, 0, 1, false, fm)
                m.ascent = fm.ascent.toFloat()
                m.descent = fm.descent.toFloat()
                m.top = fm.top.toFloat()
                m.bottom = fm.bottom.toFloat()
            } else {
                p.getFontMetrics(m)
            }
            m
        }
    }

    /** Whether [style]'s first font is a CJK one: its text is marked Japanese, Chinese or Korean and asks for that font first. */
    fun cjk(style: Style): Boolean {
        val lang = style.lang?.lowercase() ?: return false
        if (!(lang.startsWith("ja") || lang.startsWith("zh") || lang.startsWith("ko"))) return false
        val first = Values.unquote(style.family.substringBefore(',').trim()).lowercase()
        return "cjk" in first || first.startsWith("noto sans jp") || first.startsWith("noto sans sc") || first.startsWith("noto sans kr") ||
            first.startsWith("noto serif") || "mincho" in first || "gothic" in first || first.startsWith("hiragino") || first.startsWith("yu ")
    }

    fun clear() {
        metrics.clear()
    }
}
