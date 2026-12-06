/*
 * Copyright 2026 Project Luta
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package androidx.compose.ui.text

import androidx.annotation.IntRange
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.DomCanvas
import androidx.compose.ui.graphics.DomTextPaintStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.toCssRgba
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.internal.JvmDefaultWithCompatibility
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.isSpecified
import kotlinx.browser.document
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLSpanElement
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

@JvmDefaultWithCompatibility
actual sealed interface Paragraph {
    actual val width: Float
    actual val height: Float
    actual val minIntrinsicWidth: Float
    actual val maxIntrinsicWidth: Float
    actual val firstBaseline: Float
    actual val lastBaseline: Float
    actual val didExceedMaxLines: Boolean
    actual val lineCount: Int
    actual val placeholderRects: List<Rect?>
    actual fun getPathForRange(start: Int, end: Int): Path
    actual fun getCursorRect(offset: Int): Rect
    actual fun getLineLeft(lineIndex: Int): Float
    actual fun getLineRight(lineIndex: Int): Float
    actual fun getLineTop(lineIndex: Int): Float
    actual fun getLineBaseline(lineIndex: Int): Float
    actual fun getLineBottom(lineIndex: Int): Float
    actual fun getLineHeight(lineIndex: Int): Float
    actual fun getLineWidth(lineIndex: Int): Float
    actual fun getLineStart(lineIndex: Int): Int
    actual fun getLineEnd(lineIndex: Int, visibleEnd: Boolean): Int
    actual fun isLineEllipsized(lineIndex: Int): Boolean
    actual fun getLineForOffset(offset: Int): Int
    actual fun getHorizontalPosition(offset: Int, usePrimaryDirection: Boolean): Float
    actual fun getParagraphDirection(offset: Int): ResolvedTextDirection
    actual fun getBidiRunDirection(offset: Int): ResolvedTextDirection
    actual fun getLineForVerticalPosition(vertical: Float): Int
    actual fun getOffsetForPosition(position: Offset): Int
    actual fun getRangeForRect(
        rect: Rect,
        granularity: TextGranularity,
        inclusionStrategy: TextInclusionStrategy
    ): TextRange
    actual fun getBoundingBox(offset: Int): Rect
    actual fun fillBoundingBoxes(range: TextRange, array: FloatArray, @IntRange(from = 0) arrayStart: Int)
    actual fun getWordBoundary(offset: Int): TextRange
    actual fun paint(canvas: Canvas, color: Color, shadow: Shadow?, textDecoration: TextDecoration?)
    actual fun paint(
        canvas: Canvas,
        color: Color,
        shadow: Shadow?,
        textDecoration: TextDecoration?,
        drawStyle: DrawStyle?,
        blendMode: BlendMode
    )
    actual fun paint(
        canvas: Canvas,
        brush: Brush,
        alpha: Float,
        shadow: Shadow?,
        textDecoration: TextDecoration?,
        drawStyle: DrawStyle?,
        blendMode: BlendMode
    )
}

internal object DomTextMeasurer {
    private val DEFAULT_FONT_FAMILY: String
        get() = androidx.compose.ui.text.font.DomFontRegistry.DEFAULT_FALLBACK_FONT_FAMILY

    private var probeElement: HTMLElement? = null
    private val singleLineWidthCache = mutableMapOf<String, Float>()
    private val wrappedMetricsCache = mutableMapOf<String, Pair<Float, Int>>()

    fun clearCaches() {
        singleLineWidthCache.clear()
        wrappedMetricsCache.clear()
    }

    fun cssFontFamily(
        fontFamily: FontFamily?,
        weight: FontWeight? = null,
        style: FontStyle? = null,
    ): String = androidx.compose.ui.text.font.DomFontRegistry.resolveCssFontFamily(
        fontFamily = fontFamily,
        weight = weight,
        style = style,
        fallbackStack = DEFAULT_FONT_FAMILY,
    )

    fun cssFontWeight(weight: FontWeight?): String = (weight?.weight ?: 400).toString()

    fun cssFontStyle(style: FontStyle?): String =
        if (style == FontStyle.Italic) "italic" else "normal"

    fun resolvedFontSizePx(style: TextStyle): Float =
        if (style.fontSize.isSpecified) style.fontSize.value else 16f

    fun resolvedLineHeightPx(style: TextStyle, fontSizePx: Float): Float =
        if (style.lineHeight.isSpecified && style.lineHeight.value > 0f) {
            if (style.lineHeight.isEm) style.lineHeight.value * fontSizePx else style.lineHeight.value
        } else {
            fontSizePx * 1.25f
        }

    fun resolvedLetterSpacingCss(style: TextStyle): String =
        if (style.letterSpacing.isSpecified && style.letterSpacing.value != 0f) {
            if (style.letterSpacing.isEm) "${style.letterSpacing.value}em" else "${style.letterSpacing.value}px"
        } else {
            "normal"
        }

    private fun ensureProbe(): HTMLElement? {
        val existing = probeElement
        if (existing != null && existing.parentElement != null) return existing
        val body = document.body ?: return null
        val el = (document.createElement("div") as HTMLElement).also {
            it.setAttribute("data-luta-text-probe", "true")
            it.style.position = "fixed"
            it.style.left = "-99999px"
            it.style.top = "-99999px"
            it.style.visibility = "hidden"
            it.style.setProperty("pointer-events", "none")
            it.style.margin = "0px"
            it.style.padding = "0px"
            it.style.border = "0px"
            it.style.boxSizing = "border-box"
            body.appendChild(it)
        }
        probeElement = el
        return el
    }

    private fun applyFontStyles(el: HTMLElement, style: TextStyle, fontSizePx: Float, lineHeightPx: Float) {
        el.style.fontFamily = cssFontFamily(style.fontFamily, style.fontWeight, style.fontStyle)
        el.style.fontSize = "${fontSizePx}px"
        el.style.fontWeight = cssFontWeight(style.fontWeight)
        el.style.fontStyle = cssFontStyle(style.fontStyle)
        el.style.lineHeight = "${lineHeightPx}px"
        el.style.letterSpacing = resolvedLetterSpacingCss(style)
    }

    fun measureSingleLineWidth(text: String, style: TextStyle): Float {
        if (text.isEmpty()) return 0f
        val fontSizePx = resolvedFontSizePx(style)
        val lineHeightPx = resolvedLineHeightPx(style, fontSizePx)
        val key = "${fontSizePx}|${cssFontWeight(style.fontWeight)}|${cssFontStyle(style.fontStyle)}|${cssFontFamily(style.fontFamily, style.fontWeight, style.fontStyle)}|${resolvedLetterSpacingCss(style)}|$text"
        singleLineWidthCache[key]?.let { return it }

        val probe = ensureProbe()
        val measured = if (probe != null) {
            applyFontStyles(probe, style, fontSizePx, lineHeightPx)
            probe.style.width = "auto"
            probe.style.maxWidth = "none"
            probe.style.setProperty("white-space", "pre")
            probe.style.setProperty("word-break", "normal")
            probe.style.setProperty("overflow-wrap", "normal")
            probe.textContent = text
            val w = probe.getBoundingClientRect().width.toFloat()
            if (w > 0f) ceil(w) else text.length * fontSizePx * 0.58f
        } else {
            text.length * fontSizePx * 0.58f
        }
        if (singleLineWidthCache.size > 4096) singleLineWidthCache.clear()
        singleLineWidthCache[key] = measured
        return measured
    }

    fun measureWrappedBlock(
        text: String,
        style: TextStyle,
        maxWidth: Float,
        maxLines: Int,
    ): Pair<Float, Int> {
        val fontSizePx = resolvedFontSizePx(style)
        val lineHeightPx = resolvedLineHeightPx(style, fontSizePx)
        if (text.isEmpty()) return Pair(lineHeightPx, 1)
        if (maxLines <= 1 || maxWidth <= 0f || maxWidth.isInfinite()) {
            return Pair(lineHeightPx, 1)
        }
        val bucketW = ceil(maxWidth).toInt()
        val key = "${fontSizePx}|${lineHeightPx}|${cssFontWeight(style.fontWeight)}|${cssFontStyle(style.fontStyle)}|${cssFontFamily(style.fontFamily, style.fontWeight, style.fontStyle)}|${resolvedLetterSpacingCss(style)}|$bucketW|$maxLines|$text"
        wrappedMetricsCache[key]?.let { return it }

        val probe = ensureProbe()
        val result = if (probe != null) {
            applyFontStyles(probe, style, fontSizePx, lineHeightPx)
            probe.style.width = "${bucketW}px"
            probe.style.maxWidth = "${bucketW}px"
            probe.style.setProperty("white-space", "pre-wrap")
            probe.style.setProperty("overflow-wrap", "break-word")
            probe.style.setProperty("word-break", "normal")
            probe.textContent = text
            val rawH = probe.getBoundingClientRect().height.toFloat()
            val estLines = if (lineHeightPx > 0f && rawH > 0f) {
                (rawH / lineHeightPx).roundToInt().coerceAtLeast(1)
            } else 1
            val clampedLines = estLines.coerceAtMost(maxLines)
            val clampedH = if (estLines > maxLines) clampedLines * lineHeightPx else max(rawH, lineHeightPx)
            Pair(ceil(clampedH), clampedLines)
        } else {
            Pair(lineHeightPx, 1)
        }
        if (wrappedMetricsCache.size > 4096) wrappedMetricsCache.clear()
        wrappedMetricsCache[key] = result
        return result
    }
}

class DomParagraph(
    val text: String,
    val style: TextStyle,
    val maxLines: Int = Int.MAX_VALUE,
    val constraints: Constraints = Constraints(),
    val overflow: TextOverflow = TextOverflow.Clip,
) : Paragraph {
    private val fontSizePx = DomTextMeasurer.resolvedFontSizePx(style)
    private val lineHeightPx = DomTextMeasurer.resolvedLineHeightPx(style, fontSizePx)

    override val width: Float
    override val height: Float
    override val minIntrinsicWidth: Float
    override val maxIntrinsicWidth: Float
    override val firstBaseline: Float get() = fontSizePx * 0.9f
    override val lastBaseline: Float get() = height - (lineHeightPx - fontSizePx * 0.9f).coerceAtLeast(0f)
    override val didExceedMaxLines: Boolean
    override val lineCount: Int
    override val placeholderRects: List<Rect?> get() = emptyList()

    init {
        val singleLineW = DomTextMeasurer.measureSingleLineWidth(text, style)
        maxIntrinsicWidth = singleLineW
        val longestWord = text.split(' ', '\n').maxByOrNull { it.length } ?: text
        minIntrinsicWidth = if (longestWord == text) singleLineW else DomTextMeasurer.measureSingleLineWidth(longestWord, style)

        val bounded = constraints.hasBoundedWidth && constraints.maxWidth < Constraints.Infinity
        val layoutMaxW = if (bounded) constraints.maxWidth.toFloat() else singleLineW
        width = if (bounded) layoutMaxW else singleLineW

        val needsWrap = (bounded && singleLineW > layoutMaxW + 0.5f && maxLines > 1) || text.contains('\n')
        if (needsWrap) {
            val (h, lines) = DomTextMeasurer.measureWrappedBlock(text, style, layoutMaxW, maxLines)
            height = h
            lineCount = lines
            didExceedMaxLines = lines >= maxLines && singleLineW > layoutMaxW * maxLines
        } else {
            height = ceil(lineHeightPx)
            lineCount = 1
            didExceedMaxLines = bounded && singleLineW > layoutMaxW + 0.5f && maxLines == 1
        }
    }

    override fun getPathForRange(start: Int, end: Int): Path {
        val path = Path()
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(0, text.length)
        if (s < e) {
            val left = getHorizontalPosition(s, true)
            val right = getHorizontalPosition(e, true)
            if (right > left) {
                path.addRect(Rect(left, 0f, right, lineHeightPx))
            }
        }
        return path
    }

    override fun getCursorRect(offset: Int): Rect {
        val x = getHorizontalPosition(offset, true)
        return Rect(x, 0f, x + 2f, lineHeightPx)
    }

    override fun getLineLeft(lineIndex: Int): Float = 0f
    override fun getLineRight(lineIndex: Int): Float = if (lineCount == 1) maxIntrinsicWidth.coerceAtMost(width) else width
    override fun getLineTop(lineIndex: Int): Float = lineIndex * lineHeightPx
    override fun getLineBaseline(lineIndex: Int): Float = lineIndex * lineHeightPx + firstBaseline
    override fun getLineBottom(lineIndex: Int): Float = ((lineIndex + 1) * lineHeightPx).coerceAtMost(height)
    override fun getLineHeight(lineIndex: Int): Float = lineHeightPx
    override fun getLineWidth(lineIndex: Int): Float = if (lineCount == 1) maxIntrinsicWidth.coerceAtMost(width) else width
    override fun getLineStart(lineIndex: Int): Int = 0
    override fun getLineEnd(lineIndex: Int, visibleEnd: Boolean): Int = text.length
    override fun isLineEllipsized(lineIndex: Int): Boolean =
        overflow == TextOverflow.Ellipsis && didExceedMaxLines && lineIndex == lineCount - 1
    override fun getLineForOffset(offset: Int): Int = 0

    override fun getHorizontalPosition(offset: Int, usePrimaryDirection: Boolean): Float {
        val clamped = offset.coerceIn(0, text.length)
        if (clamped == 0) return 0f
        return DomTextMeasurer.measureSingleLineWidth(text.substring(0, clamped), style)
    }

    override fun getParagraphDirection(offset: Int): ResolvedTextDirection = ResolvedTextDirection.Ltr
    override fun getBidiRunDirection(offset: Int): ResolvedTextDirection = ResolvedTextDirection.Ltr

    override fun getLineForVerticalPosition(vertical: Float): Int {
        if (lineHeightPx <= 0f) return 0
        return (vertical / lineHeightPx).toInt().coerceIn(0, (lineCount - 1).coerceAtLeast(0))
    }

    override fun getOffsetForPosition(position: Offset): Int {
        if (text.isEmpty() || position.x <= 0f) return 0
        if (position.x >= maxIntrinsicWidth) return text.length
        var lo = 0
        var hi = text.length
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            val w = DomTextMeasurer.measureSingleLineWidth(text.substring(0, mid), style)
            if (w <= position.x) lo = mid else hi = mid - 1
        }
        return lo
    }

    override fun getRangeForRect(
        rect: Rect,
        granularity: TextGranularity,
        inclusionStrategy: TextInclusionStrategy
    ): TextRange = TextRange(0, text.length)

    override fun getBoundingBox(offset: Int): Rect {
        val safeOff = offset.coerceIn(0, text.length)
        val x0 = getHorizontalPosition(safeOff, true)
        val x1 = if (safeOff < text.length) getHorizontalPosition(safeOff + 1, true) else x0 + fontSizePx * 0.5f
        return Rect(x0, 0f, x1, lineHeightPx)
    }

    override fun fillBoundingBoxes(range: TextRange, array: FloatArray, @IntRange(from = 0) arrayStart: Int) {
        var idx = arrayStart
        for (i in range.min until range.max) {
            if (idx + 3 >= array.size) break
            val b = getBoundingBox(i)
            array[idx++] = b.left
            array[idx++] = b.top
            array[idx++] = b.right
            array[idx++] = b.bottom
        }
    }

    override fun getWordBoundary(offset: Int): TextRange {
        if (text.isEmpty()) return TextRange(0, 0)
        val idx = offset.coerceIn(0, text.length - 1)
        var s = idx
        while (s > 0 && !text[s - 1].isWhitespace()) s--
        var e = idx
        while (e < text.length && !text[e].isWhitespace()) e++
        return TextRange(s, e)
    }

    override fun paint(canvas: Canvas, color: Color, shadow: Shadow?, textDecoration: TextDecoration?) {
        paint(canvas, color, shadow, textDecoration, null, BlendMode.SrcOver)
    }

    override fun paint(
        canvas: Canvas,
        color: Color,
        shadow: Shadow?,
        textDecoration: TextDecoration?,
        drawStyle: DrawStyle?,
        blendMode: BlendMode
    ) {
        val domCanvas = canvas as? DomCanvas ?: return
        val host = domCanvas.hostElement ?: return

        val cssAlign = when (style.textAlign) {
            TextAlign.Center -> "center"
            TextAlign.End, TextAlign.Right -> "right"
            TextAlign.Justify -> "justify"
            else -> "left"
        }
        val cssFontFamily = DomTextMeasurer.cssFontFamily(style.fontFamily, style.fontWeight, style.fontStyle)
        val cssFontWeight = DomTextMeasurer.cssFontWeight(style.fontWeight)
        val cssFontStyle = DomTextMeasurer.cssFontStyle(style.fontStyle)
        val cssLetterSpacing = DomTextMeasurer.resolvedLetterSpacingCss(style)
        val resolvedColor = when {
            color.isSpecified -> color
            style.color.isSpecified -> style.color
            else -> Color.Unspecified
        }
        val resolvedColorCss = if (resolvedColor.isSpecified) resolvedColor.toCssRgba() else null

        if (domCanvas.suppressEditableText) {
            domCanvas.capturedEditableTextStyle = DomTextPaintStyle(
                colorCss = resolvedColorCss,
                fontFamily = cssFontFamily,
                fontSizePx = fontSizePx,
                fontWeight = cssFontWeight,
                fontStyle = cssFontStyle,
                lineHeightPx = lineHeightPx,
                letterSpacingCss = cssLetterSpacing,
                textAlignCss = cssAlign,
            )
            return
        }

        val staleSpan = host.querySelector(":scope > span[data-luta-text][data-luta-text-stale='true']") as? HTMLSpanElement
        val span = staleSpan?.also {
            it.removeAttribute("data-luta-text-stale")
        } ?: (document.createElement("span") as HTMLSpanElement).also {
            it.setAttribute("data-luta-text", "true")
            it.style.position = "absolute"
            it.style.display = "block"
            it.style.boxSizing = "border-box"
            host.appendChild(it)
        }

        span.style.position = "absolute"
        span.style.display = "block"
        span.style.left = "${domCanvas.translationX}px"
        span.style.top = "${domCanvas.translationY}px"

        val hasExplicitAlign = style.textAlign == TextAlign.Center ||
            style.textAlign == TextAlign.End ||
            style.textAlign == TextAlign.Right ||
            style.textAlign == TextAlign.Justify
        val hostW = host.style.width.removeSuffix("px").toFloatOrNull() ?: width
        val availHostW = (hostW - domCanvas.translationX).coerceAtLeast(0f)
        val boxWidth = when {
            hasExplicitAlign && constraints.hasBoundedWidth && constraints.maxWidth < Constraints.Infinity ->
                constraints.maxWidth.toFloat().coerceAtMost(if (availHostW > 0f) availHostW else width)
            constraints.hasBoundedWidth && constraints.maxWidth < Constraints.Infinity && lineCount > 1 ->
                constraints.maxWidth.toFloat()
            overflow == TextOverflow.Ellipsis && constraints.hasBoundedWidth && constraints.maxWidth < Constraints.Infinity ->
                constraints.maxWidth.toFloat()
            else -> max(width, maxIntrinsicWidth)
        }
        span.style.width = "${ceil(boxWidth)}px"

        span.style.textAlign = cssAlign

        span.style.fontFamily = cssFontFamily
        span.style.fontSize = "${fontSizePx}px"
        span.style.fontWeight = cssFontWeight
        span.style.fontStyle = cssFontStyle
        span.style.lineHeight = "${lineHeightPx}px"
        span.style.letterSpacing = cssLetterSpacing

        val singleLine = maxLines == 1 || (lineCount == 1 && !text.contains('\n'))
        span.style.setProperty("white-space", if (singleLine) "pre" else "pre-wrap")
        span.style.setProperty("overflow-wrap", if (singleLine) "normal" else "break-word")
        span.style.setProperty("word-break", "normal")

        if (overflow == TextOverflow.Ellipsis && maxLines == 1) {
            span.style.setProperty("overflow", "hidden")
            span.style.setProperty("text-overflow", "ellipsis")
        } else {
            span.style.setProperty("overflow", "visible")
            span.style.setProperty("text-overflow", "clip")
        }

        if (resolvedColorCss != null) {
            span.style.color = resolvedColorCss
        }

        val deco = textDecoration ?: style.textDecoration
        val decoCss = buildList {
            if (deco != null && deco.contains(TextDecoration.Underline)) add("underline")
            if (deco != null && deco.contains(TextDecoration.LineThrough)) add("line-through")
        }.joinToString(" ").ifEmpty { "none" }
        span.style.setProperty("text-decoration", decoCss)

        val effectiveShadow = shadow ?: style.shadow
        if (
            effectiveShadow != null &&
            effectiveShadow != Shadow.None &&
            (effectiveShadow.blurRadius > 0f || effectiveShadow.offset != Offset.Zero)
        ) {
            span.style.setProperty(
                "text-shadow",
                "${effectiveShadow.offset.x}px ${effectiveShadow.offset.y}px ${effectiveShadow.blurRadius}px ${effectiveShadow.color.toCssRgba()}"
            )
        } else {
            span.style.setProperty("text-shadow", "none")
        }

        if (span.textContent != text) {
            span.textContent = text
        }
    }

    override fun paint(
        canvas: Canvas,
        brush: Brush,
        alpha: Float,
        shadow: Shadow?,
        textDecoration: TextDecoration?,
        drawStyle: DrawStyle?,
        blendMode: BlendMode
    ) {
        val solidColor = (brush as? SolidColor)?.value?.let { c ->
            if (alpha < 1f) c.copy(alpha = c.alpha * alpha) else c
        } ?: Color.Black.copy(alpha = alpha)
        paint(canvas, solidColor, shadow, textDecoration, drawStyle, blendMode)
    }
}

class DomParagraphIntrinsics(
    val text: String,
    val style: TextStyle,
    val density: Density
) : ParagraphIntrinsics {
    override val maxIntrinsicWidth: Float = DomTextMeasurer.measureSingleLineWidth(text, style)
    override val minIntrinsicWidth: Float = run {
        val longest = text.split(' ', '\n').maxByOrNull { it.length } ?: text
        if (longest == text) maxIntrinsicWidth else DomTextMeasurer.measureSingleLineWidth(longest, style)
    }
    override val hasStaleResolvedFonts: Boolean get() = false
}
