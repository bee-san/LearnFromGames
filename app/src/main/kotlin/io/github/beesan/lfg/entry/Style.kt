// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.entry

/** A box shadow, in CSS pixels. */
data class Shadow(val x: Float, val y: Float, val blur: Float, val spread: Float, val color: Int, val inset: Boolean)

/** `radial-gradient()` or `linear-gradient()`: its stops, each a colour at a place from 0 to 1 (NaN: spread evenly). */
data class Gradient(val radial: Boolean, val angle: Float, val colors: IntArray, val stops: FloatArray)

/** A line under, over or through text, with the colour of the element that asked for it. */
data class Decoration(val underline: Boolean, val overline: Boolean, val through: Boolean, val style: String, val color: Int, val thickness: Len?, val offset: Len?)

/**
 * An element's computed style. Lengths are CSS pixels, as on the page; the view scales them to the
 * screen. Fields left at their initial values are what CSS says for an element no rule touched.
 */
class Style {
    // Inherited.
    var color = 0xFF000000.toInt()
    var fontSize = 16f
    var fontWeight = 400
    var italic = false
    var family = "sans-serif"
    var lineHeightFactor: Float? = null
    var lineHeightPx: Float? = null
    var letterSpacing = 0f
    var wordSpacing = 0f
    var textAlign = "start"
    var whiteSpace = "normal"
    var textTransform = "none"
    var direction = "ltr"
    var listStyleType = "disc"
    var listStylePosition = "outside"
    var visible = true
    var borderCollapse = false
    var borderSpacingX = 0f
    var borderSpacingY = 0f
    var textIndent: Len = Len.ZERO
    var wordBreak = "normal"
    var lang: String? = null
    var fill: Int? = 0xFF000000.toInt()
    var stroke: Int? = null
    var strokeWidth = 1f
    var lineCap = "butt"
    var lineJoin = "miter"
    var pointerEvents = true
    var dark = false
    var vars: Map<String, String> = emptyMap()

    // Not inherited.
    var display = "inline"
    var position = "static"
    var top: Len? = null
    var right: Len? = null
    var bottom: Len? = null
    var left: Len? = null
    var width: Len? = null
    var height: Len? = null
    /** `fit-content`, `max-content` or `min-content` for the width, or null. */
    var widthKeyword: String? = null
    var minWidth: Len? = null
    var maxWidth: Len? = null
    var minHeight: Len? = null
    var maxHeight: Len? = null
    /** Top, right, bottom, left; null is `auto`. */
    val margin = arrayOf<Len?>(Len.ZERO, Len.ZERO, Len.ZERO, Len.ZERO)
    val padding = arrayOf(Len.ZERO, Len.ZERO, Len.ZERO, Len.ZERO)
    val borderWidth = floatArrayOf(3f, 3f, 3f, 3f)
    val borderStyle = arrayOf("none", "none", "none", "none")
    /** Null: the element's `color`. */
    val borderColor = arrayOfNulls<Int>(4)
    /** Top left, top right, bottom right, bottom left. */
    val radius = arrayOf(Len.ZERO, Len.ZERO, Len.ZERO, Len.ZERO)
    var background = 0
    var gradient: Gradient? = null
    var shadows: List<Shadow> = emptyList()
    var overflowHidden = false
    var opacity = 1f
    var rotate = 0f
    var verticalAlign = "baseline"
    var verticalAlignLen: Len? = null
    var flexDirection = "row"
    var flexWrap = false
    var justifyContent = "normal"
    var alignItems = "normal"
    var alignSelf = "auto"
    var flexGrow = 0f
    var flexShrink = 1f
    var flexBasis: Len? = null
    var rowGap: Len = Len.ZERO
    var columnGap: Len = Len.ZERO
    var justifyItems = "normal"
    var order = 0
    var content: String? = null
    var decorationLine = ""
    var decorationStyle = "solid"
    var decorationColor: Int? = null
    var decorationThickness: Len? = null
    var decorationOffset: Len? = null
    /** The lines this element's text carries: its own and those of the boxes it is inside. */
    var decorations: List<Decoration> = emptyList()
    var clipCircle = false
    var borderBox = false
    var float = "none"
    var clear = "none"

    /** Its font's measurements at [metricsScale], kept by [Fonts.metrics]. */
    var metrics: android.graphics.Paint.FontMetrics? = null
    var metricsScale = 0f

    val lineHeight: Float get() = lineHeightPx ?: (lineHeightFactor ?: NORMAL_LINE) * fontSize

    /** `line-height: normal`. */
    val lineHeightNormal: Boolean get() = lineHeightPx == null && lineHeightFactor == null

    val isBlockLevel: Boolean get() = display in BLOCK_LEVEL
    val isAtomicInline: Boolean get() = display in ATOMIC
    val isFlex: Boolean get() = display == "flex" || display == "inline-flex" || display == "grid" || display == "inline-grid"
    val isAbsolute: Boolean get() = position == "absolute" || position == "fixed"

    fun border(side: Int): Float = if (borderStyle[side] == "none" || borderStyle[side] == "hidden") 0f else borderWidth[side]
    fun borderColorOf(side: Int): Int = borderColor[side] ?: color

    fun inheritFrom(p: Style) {
        color = p.color
        fontSize = p.fontSize
        fontWeight = p.fontWeight
        italic = p.italic
        family = p.family
        lineHeightFactor = p.lineHeightFactor
        lineHeightPx = p.lineHeightPx
        letterSpacing = p.letterSpacing
        wordSpacing = p.wordSpacing
        textAlign = p.textAlign
        whiteSpace = p.whiteSpace
        textTransform = p.textTransform
        direction = p.direction
        listStyleType = p.listStyleType
        listStylePosition = p.listStylePosition
        visible = p.visible
        borderCollapse = p.borderCollapse
        borderSpacingX = p.borderSpacingX
        borderSpacingY = p.borderSpacingY
        textIndent = p.textIndent
        wordBreak = p.wordBreak
        lang = p.lang
        fill = p.fill
        stroke = p.stroke
        strokeWidth = p.strokeWidth
        lineCap = p.lineCap
        lineJoin = p.lineJoin
        pointerEvents = p.pointerEvents
        dark = p.dark
        vars = p.vars
    }

    companion object {
        /** What `line-height: normal` comes to, as a share of the font size: the system font's own spacing. */
        @Volatile
        var NORMAL_LINE = 1.17f

        val BLOCK_LEVEL = setOf("block", "list-item", "flex", "grid", "table", "table-row-group", "table-header-group", "table-footer-group", "table-row", "table-cell", "table-caption", "flow-root")
        val ATOMIC = setOf("inline-block", "inline-flex", "inline-grid", "inline-table", "ruby")
    }
}
