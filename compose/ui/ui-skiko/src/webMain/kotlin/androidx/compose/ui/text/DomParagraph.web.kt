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
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.DomCanvas
import androidx.compose.ui.graphics.DomDevDiagnostics
import androidx.compose.ui.graphics.DomTextPaintStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.domShader
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.toCssRgba
import androidx.compose.ui.text.font.DomFontRegistry
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import kotlinx.browser.document
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLSpanElement
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

private fun hasBrowserDocumentJs(): Boolean =
    js("typeof document !== 'undefined' && document !== null")

private fun isStrongRtlCodePoint(cp: Int): Boolean =
    cp in 0x0590..0x08FF ||
        cp in 0xFB1D..0xFDFF ||
        cp in 0xFE70..0xFEFC ||
        cp in 0x10800..0x10FFF ||
        cp in 0x1E800..0x1EFFF

private fun isStrongLtrCodePoint(cp: Int): Boolean =
    cp in 'A'.code..'Z'.code ||
        cp in 'a'.code..'z'.code ||
        cp in 0x00C0..0x02AF ||
        cp in 0x0370..0x052F ||
        cp in 0x0900..0x1FFF ||
        cp in 0x2C00..0xD7AF

internal fun detectFirstStrongDirection(text: String): ResolvedTextDirection? {
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        val cp = if (ch.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            val high = ch.code
            val low = text[i + 1].code
            i += 2
            ((high - 0xD800) shl 10) + (low - 0xDC00) + 0x10000
        } else {
            i += 1
            ch.code
        }
        if (isStrongRtlCodePoint(cp)) return ResolvedTextDirection.Rtl
        if (isStrongLtrCodePoint(cp)) return ResolvedTextDirection.Ltr
    }
    return null
}

internal fun resolveParagraphDirection(text: String, textDirection: TextDirection): ResolvedTextDirection =
    when (textDirection) {
        TextDirection.Rtl -> ResolvedTextDirection.Rtl
        TextDirection.Ltr -> ResolvedTextDirection.Ltr
        TextDirection.ContentOrRtl -> detectFirstStrongDirection(text) ?: ResolvedTextDirection.Rtl
        TextDirection.Content,
        TextDirection.ContentOrLtr,
        TextDirection.Unspecified -> detectFirstStrongDirection(text) ?: ResolvedTextDirection.Ltr
        else -> ResolvedTextDirection.Ltr
    }

internal fun resolveTextUnitPx(unit: TextUnit, fontSizePx: Float, density: Density): Float =
    when {
        !unit.isSpecified -> 0f
        unit.isEm -> unit.value * fontSizePx
        unit.isSp -> with(density) { unit.toPx() }
        else -> unit.value
    }.coerceAtLeast(0f)

internal object DomTextMeasurer {
    private val DEFAULT_FONT_FAMILY: String
        get() = androidx.compose.ui.text.font.DomFontRegistry.DEFAULT_FALLBACK_FONT_FAMILY

    private fun hasBrowserDocument(): Boolean = try {
        hasBrowserDocumentJs()
    } catch (_: Throwable) {
        false
    }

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
        if (!hasBrowserDocument()) return null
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

private data class LineSegment(
    val startOffset: Int,
    val endOffset: Int,
    val text: String,
    val x: Float,
    val width: Float,
    val height: Float,
    val placeholderIndex: Int = -1,
    val placeholderVerticalAlign: PlaceholderVerticalAlign? = null,
)

private data class LineMetrics(
    val start: Int,
    val end: Int,
    val visibleEnd: Int,
    val left: Float,
    val width: Float,
    val top: Float,
    val height: Float,
    val baseline: Float,
    val ellipsized: Boolean,
    val segments: List<LineSegment>,
)

@OptIn(InternalComposeUiApi::class)
class DomParagraph(
    val text: String,
    val style: TextStyle,
    val annotations: List<AnnotatedString.Range<out AnnotatedString.Annotation>> = emptyList(),
    val maxLines: Int = Int.MAX_VALUE,
    val constraints: Constraints = Constraints(),
    val overflow: TextOverflow = TextOverflow.Clip,
    val placeholders: List<AnnotatedString.Range<Placeholder>> = emptyList(),
    val density: Density = Density(1f),
) : PlatformParagraph {
    private val fontSizePx = DomTextMeasurer.resolvedFontSizePx(style)
    private val lineHeightPx = DomTextMeasurer.resolvedLineHeightPx(style, fontSizePx)
    private val paragraphDirection: ResolvedTextDirection = resolveParagraphDirection(text, style.textDirection)
    private val isRtlParagraph: Boolean = paragraphDirection == ResolvedTextDirection.Rtl
    private val safeMaxLines: Int = maxLines.coerceAtLeast(1)

    private val resolvedSpanStyles: List<AnnotatedString.Range<SpanStyle>> =
        extractSpanStyles(annotations, text.length)

    private val sortedPlaceholders: List<IndexedValue<AnnotatedString.Range<Placeholder>>> =
        placeholders
            .withIndex()
            .filter { it.value.start in 0..text.length && it.value.end in it.value.start..text.length }
            .sortedBy { it.value.start }

    private val hasPlaceholders: Boolean = sortedPlaceholders.isNotEmpty()
    private val hasSpanStyles: Boolean = resolvedSpanStyles.isNotEmpty()
    private val layoutLines: List<LineMetrics>
    private val computedPlaceholderRects: List<Rect?>

    override fun getLineAscent(lineIndex: Int): Float {
        val line = lineAt(lineIndex)
        return (line.baseline - line.top).coerceAtLeast(fontSizePx * 0.9f)
    }

    override fun getLineDescent(lineIndex: Int): Float {
        val line = lineAt(lineIndex)
        return (line.top + line.height - line.baseline).coerceAtLeast(0f)
    }

    override val width: Float
    override val height: Float
    override val minIntrinsicWidth: Float
    override val maxIntrinsicWidth: Float
    override val firstBaseline: Float
        get() = layoutLines.firstOrNull()?.baseline ?: (fontSizePx * 0.9f)
    override val lastBaseline: Float
        get() = layoutLines.lastOrNull()?.baseline ?: (height - (lineHeightPx - fontSizePx * 0.9f).coerceAtLeast(0f))
    override val didExceedMaxLines: Boolean
    override val lineCount: Int
    override val placeholderRects: List<Rect?>
        get() = computedPlaceholderRects

    init {
        val (computedMaxW, computedMinW) = computeIntrinsicWidths(text, style, resolvedSpanStyles, placeholders, density)
        maxIntrinsicWidth = computedMaxW
        minIntrinsicWidth = computedMinW

        val bounded = constraints.hasBoundedWidth && constraints.maxWidth < Constraints.Infinity
        val layoutMaxW = if (bounded) constraints.maxWidth.toFloat() else computedMaxW
        width = if (bounded) layoutMaxW else computedMaxW

        val needsWrap = (bounded && computedMaxW > layoutMaxW + 0.5f && safeMaxLines > 1) || text.contains('\n')
        if (!hasPlaceholders && !needsWrap) {
            val lineH = ceil(lineHeightPx)
            val lineW = computedMaxW.coerceAtMost(width)
            val lineLeft = alignOffsetX(lineW, width)
            height = lineH
            lineCount = 1
            didExceedMaxLines = bounded && computedMaxW > layoutMaxW + 0.5f && safeMaxLines == 1
            layoutLines = listOf(
                LineMetrics(
                    start = 0,
                    end = text.length,
                    visibleEnd = trimTrailingWhitespaceOffset(text, 0, text.length),
                    left = lineLeft,
                    width = lineW,
                    top = 0f,
                    height = lineH,
                    baseline = fontSizePx * 0.9f,
                    ellipsized = overflow == TextOverflow.Ellipsis && didExceedMaxLines,
                    segments = if (text.isNotEmpty()) {
                        listOf(LineSegment(0, text.length, text, 0f, computedMaxW, lineHeightPx))
                    } else emptyList(),
                )
            )
            computedPlaceholderRects = emptyList()
        } else {
            val rawLines = buildWrappedLines(
                maxLineWidth = if (bounded) layoutMaxW else Float.POSITIVE_INFINITY,
            )
            val exceeded = rawLines.size > safeMaxLines ||
                (bounded && rawLines.size == safeMaxLines && rawLines.last().contentWidth > layoutMaxW + 0.5f)
            val keptRaw = if (rawLines.size > safeMaxLines) rawLines.take(safeMaxLines) else rawLines
            val phRects = MutableList<Rect?>(placeholders.size) { null }
            val builtLines = ArrayList<LineMetrics>(keptRaw.size)
            var currY = 0f
            for (li in keptRaw.indices) {
                val rl = keptRaw[li]
                val lineW = rl.contentWidth
                val lineH = max(lineHeightPx, rl.maxPlaceholderHeight)
                val lineBase = (lineH - fontSizePx * 0.9f).coerceAtLeast(0f).let { desc ->
                    if (rl.maxPlaceholderHeight > lineHeightPx) {
                        rl.maxPlaceholderHeight * 0.85f
                    } else {
                        fontSizePx * 0.9f
                    }.coerceAtLeast(fontSizePx * 0.9f).coerceAtMost(lineH)
                }
                val lineLeft = alignOffsetX(lineW.coerceAtMost(width), width)
                val isEllipsized = overflow == TextOverflow.Ellipsis && exceeded && li == keptRaw.lastIndex
                builtLines.add(
                    LineMetrics(
                        start = rl.startOffset,
                        end = rl.endOffset,
                        visibleEnd = rl.visibleEndOffset,
                        left = lineLeft,
                        width = lineW,
                        top = currY,
                        height = lineH,
                        baseline = currY + lineBase,
                        ellipsized = isEllipsized,
                        segments = rl.segments,
                    )
                )
                for (seg in rl.segments) {
                    if (seg.placeholderIndex in phRects.indices) {
                        val phH = seg.height
                        val top = when (seg.placeholderVerticalAlign) {
                            PlaceholderVerticalAlign.Top,
                            PlaceholderVerticalAlign.TextTop -> currY
                            PlaceholderVerticalAlign.Bottom,
                            PlaceholderVerticalAlign.TextBottom -> currY + lineH - phH
                            PlaceholderVerticalAlign.Center,
                            PlaceholderVerticalAlign.TextCenter -> currY + (lineH - phH) / 2f
                            else -> currY + lineBase - phH
                        }
                        phRects[seg.placeholderIndex] = Rect(
                            left = lineLeft + seg.x,
                            top = top,
                            right = lineLeft + seg.x + seg.width,
                            bottom = top + phH,
                        )
                    }
                }
                currY += lineH
            }
            layoutLines = builtLines
            computedPlaceholderRects = phRects
            lineCount = builtLines.size.coerceAtLeast(1)
            didExceedMaxLines = exceeded
            val measuredWrapHeight = if (!hasPlaceholders && needsWrap) {
                DomTextMeasurer.measureWrappedBlock(text, style, layoutMaxW, safeMaxLines).first
            } else {
                0f
            }
            height = ceil(max(currY, measuredWrapHeight)).coerceAtLeast(ceil(lineHeightPx))
        }
    }

    private data class RawLine(
        val startOffset: Int,
        val endOffset: Int,
        val visibleEndOffset: Int,
        val contentWidth: Float,
        val maxPlaceholderHeight: Float,
        val segments: List<LineSegment>,
    )

    private fun alignOffsetX(lineWidth: Float, boxWidth: Float): Float {
        val slack = (boxWidth - lineWidth).coerceAtLeast(0f)
        return when (style.textAlign) {
            TextAlign.Center -> slack / 2f
            TextAlign.Right -> slack
            TextAlign.Left -> 0f
            TextAlign.End -> if (isRtlParagraph) 0f else slack
            TextAlign.Start -> if (isRtlParagraph) slack else 0f
            else -> if (isRtlParagraph) slack else 0f
        }
    }

    private fun buildWrappedLines(maxLineWidth: Float): List<RawLine> {
        val tokens = tokenizeWithPlaceholders()
        val lines = mutableListOf<RawLine>()
        val currSegs = mutableListOf<LineSegment>()
        var currWidth = 0f
        var currMaxPhH = 0f
        var currStart = 0

        fun flushLine(endOffset: Int, nextStart: Int) {
            val visEnd = trimTrailingWhitespaceOffset(text, currStart, endOffset)
            lines.add(
                RawLine(
                    startOffset = currStart,
                    endOffset = endOffset,
                    visibleEndOffset = visEnd,
                    contentWidth = currWidth,
                    maxPlaceholderHeight = currMaxPhH,
                    segments = currSegs.toList(),
                )
            )
            currSegs.clear()
            currWidth = 0f
            currMaxPhH = 0f
            currStart = nextStart
        }

        for (tok in tokens) {
            if (tok.isNewline) {
                flushLine(endOffset = tok.endOffset, nextStart = tok.endOffset)
                continue
            }
            val fitsOnCurrent = currSegs.isEmpty() || currWidth + tok.width <= maxLineWidth + 0.5f
            if (!fitsOnCurrent && maxLineWidth.isFinite()) {
                val isWhitespace = tok.placeholderIndex < 0 && tok.text.all { it == ' ' || it == '\t' }
                if (isWhitespace) {
                    currSegs.add(tok.copy(x = currWidth))
                    currWidth += tok.width
                    flushLine(endOffset = tok.endOffset, nextStart = tok.endOffset)
                    continue
                }
                val prevEnd = currSegs.lastOrNull()?.endOffset ?: tok.startOffset
                flushLine(endOffset = prevEnd, nextStart = tok.startOffset)
            }
            if (tok.placeholderIndex < 0 && currSegs.isEmpty() && maxLineWidth.isFinite() && tok.width > maxLineWidth + 0.5f && tok.text.length > 1) {
                // Break oversized single word across lines
                var chunkStart = 0
                while (chunkStart < tok.text.length) {
                    var chunkEnd = chunkStart + 1
                    var bestEnd = chunkEnd
                    var bestW = DomTextMeasurer.measureSingleLineWidth(tok.text.substring(chunkStart, chunkEnd), style)
                    while (chunkEnd < tok.text.length) {
                        val nextEnd = chunkEnd + 1
                        val w = DomTextMeasurer.measureSingleLineWidth(tok.text.substring(chunkStart, nextEnd), style)
                        if (w <= maxLineWidth + 0.5f) {
                            bestEnd = nextEnd
                            bestW = w
                            chunkEnd = nextEnd
                        } else {
                            break
                        }
                    }
                    val slice = tok.text.substring(chunkStart, bestEnd)
                    val sOff = tok.startOffset + chunkStart
                    val eOff = tok.startOffset + bestEnd
                    currSegs.add(LineSegment(sOff, eOff, slice, currWidth, bestW, lineHeightPx))
                    currWidth += bestW
                    chunkStart = bestEnd
                    if (chunkStart < tok.text.length) {
                        flushLine(endOffset = eOff, nextStart = eOff)
                    }
                }
            } else {
                currSegs.add(tok.copy(x = currWidth))
                currWidth += tok.width
                if (tok.placeholderIndex >= 0 && tok.height > currMaxPhH) {
                    currMaxPhH = tok.height
                }
            }
        }

        if (currSegs.isNotEmpty() || lines.isEmpty()) {
            flushLine(endOffset = text.length, nextStart = text.length)
        }
        return lines
    }

    private data class TokenInternal(
        val startOffset: Int,
        val endOffset: Int,
        val text: String,
        val width: Float,
        val height: Float,
        val isNewline: Boolean = false,
        val placeholderIndex: Int = -1,
        val placeholderVerticalAlign: PlaceholderVerticalAlign? = null,
    ) {
        fun copy(x: Float): LineSegment = LineSegment(
            startOffset = startOffset,
            endOffset = endOffset,
            text = text,
            x = x,
            width = width,
            height = height,
            placeholderIndex = placeholderIndex,
            placeholderVerticalAlign = placeholderVerticalAlign,
        )
    }

    private fun tokenizeWithPlaceholders(): List<TokenInternal> {
        val out = mutableListOf<TokenInternal>()
        var cursor = 0
        fun emitPlainRange(start: Int, end: Int) {
            var i = start
            while (i < end) {
                val ch = text[i]
                if (ch == '\n') {
                    out.add(TokenInternal(i, i + 1, "\n", 0f, lineHeightPx, isNewline = true))
                    i++
                } else if (ch == ' ' || ch == '\t') {
                    var j = i + 1
                    while (j < end && (text[j] == ' ' || text[j] == '\t')) j++
                    val s = text.substring(i, j)
                    out.add(TokenInternal(i, j, s, DomTextMeasurer.measureSingleLineWidth(s, style), lineHeightPx))
                    i = j
                } else {
                    var j = i + 1
                    while (j < end && text[j] != '\n' && text[j] != ' ' && text[j] != '\t') j++
                    val s = text.substring(i, j)
                    out.add(TokenInternal(i, j, s, DomTextMeasurer.measureSingleLineWidth(s, style), lineHeightPx))
                    i = j
                }
            }
        }

        for ((phIdx, range) in sortedPlaceholders) {
            if (range.start < cursor) continue
            if (range.start > cursor) emitPlainRange(cursor, range.start)
            val ph = range.item
            val phW = resolveTextUnitPx(ph.width, fontSizePx, density)
            val phH = resolveTextUnitPx(ph.height, fontSizePx, density)
            out.add(
                TokenInternal(
                    startOffset = range.start,
                    endOffset = range.end,
                    text = "",
                    width = phW,
                    height = phH,
                    placeholderIndex = phIdx,
                    placeholderVerticalAlign = ph.placeholderVerticalAlign,
                )
            )
            cursor = range.end
        }
        if (cursor < text.length) emitPlainRange(cursor, text.length)
        return out
    }

    private fun lineAt(lineIndex: Int): LineMetrics {
        if (layoutLines.isEmpty()) {
            return LineMetrics(0, text.length, text.length, 0f, 0f, 0f, lineHeightPx, fontSizePx * 0.9f, false, emptyList())
        }
        return layoutLines[lineIndex.coerceIn(0, layoutLines.lastIndex)]
    }

    override fun getPathForRange(start: Int, end: Int): Path {
        val path = Path()
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(0, text.length)
        if (s >= e) return path
        val startLine = getLineForOffset(s)
        val endLine = getLineForOffset(e)
        for (li in startLine..endLine) {
            val line = lineAt(li)
            val segStart = if (li == startLine) s else line.start
            val segEnd = if (li == endLine) e else line.visibleEnd.coerceAtLeast(line.start)
            val left = horizontalPositionOnLine(line, segStart)
            val right = horizontalPositionOnLine(line, segEnd)
            val l = minOf(left, right)
            val r = maxOf(left, right)
            if (r > l) {
                path.addRect(Rect(l, line.top, r, line.top + line.height))
            }
        }
        return path
    }

    override fun getCursorRect(offset: Int): Rect {
        val clamped = offset.coerceIn(0, text.length)
        val line = lineAt(getLineForOffset(clamped))
        val x = horizontalPositionOnLine(line, clamped)
        return Rect(x, line.top, x + 2f, line.top + line.height)
    }

    override fun getLineLeft(lineIndex: Int): Float = lineAt(lineIndex).left
    override fun getLineRight(lineIndex: Int): Float {
        val line = lineAt(lineIndex)
        return line.left + line.width
    }
    override fun getLineTop(lineIndex: Int): Float = lineAt(lineIndex).top
    override fun getLineBaseline(lineIndex: Int): Float = lineAt(lineIndex).baseline
    override fun getLineBottom(lineIndex: Int): Float {
        val line = lineAt(lineIndex)
        return (line.top + line.height).coerceAtMost(height)
    }
    override fun getLineHeight(lineIndex: Int): Float = lineAt(lineIndex).height
    override fun getLineWidth(lineIndex: Int): Float = lineAt(lineIndex).width
    override fun getLineStart(lineIndex: Int): Int = lineAt(lineIndex).start
    override fun getLineEnd(lineIndex: Int, visibleEnd: Boolean): Int {
        val line = lineAt(lineIndex)
        return if (visibleEnd) line.visibleEnd else line.end
    }
    override fun isLineEllipsized(lineIndex: Int): Boolean = lineAt(lineIndex).ellipsized

    override fun getLineForOffset(offset: Int): Int {
        if (layoutLines.size <= 1) return 0
        val clamped = offset.coerceIn(0, text.length)
        for (i in layoutLines.indices) {
            val line = layoutLines[i]
            val isLast = i == layoutLines.lastIndex
            if (clamped < line.end || (isLast && clamped <= line.end)) {
                return i
            }
        }
        return layoutLines.lastIndex
    }

    private fun horizontalPositionOnLine(line: LineMetrics, offset: Int): Float {
        val clamped = offset.coerceIn(line.start, line.end)
        for (seg in line.segments) {
            if (clamped <= seg.startOffset) {
                return line.left + seg.x
            }
            if (clamped <= seg.endOffset) {
                if (seg.placeholderIndex >= 0) {
                    return line.left + if (clamped >= seg.endOffset) seg.x + seg.width else seg.x
                }
                val rel = (clamped - seg.startOffset).coerceIn(0, seg.text.length)
                val prefixW = if (rel == 0) 0f else DomTextMeasurer.measureSingleLineWidth(seg.text.substring(0, rel), style)
                return line.left + seg.x + prefixW
            }
        }
        return line.left + line.width
    }

    override fun getHorizontalPosition(offset: Int, usePrimaryDirection: Boolean): Float {
        val clamped = offset.coerceIn(0, text.length)
        if (!hasPlaceholders && layoutLines.size == 1 && !isRtlParagraph && style.textAlign != TextAlign.Center && style.textAlign != TextAlign.Right && style.textAlign != TextAlign.End) {
            if (clamped == 0) return 0f
            return DomTextMeasurer.measureSingleLineWidth(text.substring(0, clamped), style)
        }
        return horizontalPositionOnLine(lineAt(getLineForOffset(clamped)), clamped)
    }

    override fun getParagraphDirection(offset: Int): ResolvedTextDirection = paragraphDirection

    override fun getBidiRunDirection(offset: Int): ResolvedTextDirection {
        if (text.isEmpty()) return paragraphDirection
        val idx = offset.coerceIn(0, text.lastIndex)
        val cp = text[idx].code
        return when {
            isStrongRtlCodePoint(cp) -> ResolvedTextDirection.Rtl
            isStrongLtrCodePoint(cp) -> ResolvedTextDirection.Ltr
            else -> paragraphDirection
        }
    }

    override fun getLineForVerticalPosition(vertical: Float): Int {
        if (layoutLines.isEmpty()) return 0
        if (vertical <= 0f) return 0
        for (i in layoutLines.indices) {
            val line = layoutLines[i]
            if (vertical < line.top + line.height) return i
        }
        return layoutLines.lastIndex
    }

    override fun getOffsetForPosition(position: Offset): Int {
        if (text.isEmpty()) return 0
        val line = lineAt(getLineForVerticalPosition(position.y))
        val targetX = position.x
        if (targetX <= line.left) return line.start
        if (targetX >= line.left + line.width) return line.visibleEnd
        for (seg in line.segments) {
            val segLeft = line.left + seg.x
            val segRight = segLeft + seg.width
            if (targetX < segLeft) return seg.startOffset
            if (targetX <= segRight) {
                if (seg.placeholderIndex >= 0) {
                    return if (targetX - segLeft <= seg.width / 2f) seg.startOffset else seg.endOffset
                }
                var lo = 0
                var hi = seg.text.length
                while (lo < hi) {
                    val mid = (lo + hi + 1) / 2
                    val w = DomTextMeasurer.measureSingleLineWidth(seg.text.substring(0, mid), style)
                    if (segLeft + w <= targetX) lo = mid else hi = mid - 1
                }
                return seg.startOffset + lo
            }
        }
        return line.visibleEnd
    }

    override fun getRangeForRect(
        rect: Rect,
        granularity: TextGranularity,
        inclusionStrategy: TextInclusionStrategy
    ): TextRange {
        if (text.isEmpty() || rect.isEmpty) return TextRange.Zero
        var matchStart = -1
        var matchEnd = -1
        for (line in layoutLines) {
            if (line.top + line.height < rect.top || line.top > rect.bottom) continue
            val lineStart = line.start
            val lineEnd = line.visibleEnd
            if (lineStart >= lineEnd) continue
            if (granularity == TextGranularity.Word) {
                var off = lineStart
                while (off < lineEnd) {
                    val wb = getWordBoundary(off)
                    val s = wb.min.coerceAtLeast(lineStart)
                    val e = wb.max.coerceAtMost(lineEnd)
                    if (e <= s) {
                        off++
                        continue
                    }
                    val x0 = horizontalPositionOnLine(line, s)
                    val x1 = horizontalPositionOnLine(line, e)
                    val box = Rect(minOf(x0, x1), line.top, maxOf(x0, x1), line.top + line.height)
                    if (inclusionStrategy.isIncluded(box, rect)) {
                        if (matchStart < 0 || s < matchStart) matchStart = s
                        if (e > matchEnd) matchEnd = e
                    }
                    off = e.coerceAtLeast(off + 1)
                }
            } else {
                for (off in lineStart until lineEnd) {
                    val x0 = horizontalPositionOnLine(line, off)
                    val x1 = horizontalPositionOnLine(line, off + 1)
                    val box = Rect(minOf(x0, x1), line.top, maxOf(x0, x1), line.top + line.height)
                    if (inclusionStrategy.isIncluded(box, rect)) {
                        if (matchStart < 0 || off < matchStart) matchStart = off
                        if (off + 1 > matchEnd) matchEnd = off + 1
                    }
                }
            }
        }
        return if (matchStart >= 0 && matchEnd >= matchStart) TextRange(matchStart, matchEnd) else TextRange.Zero
    }

    override fun getBoundingBox(offset: Int): Rect {
        val safeOff = offset.coerceIn(0, text.length)
        val line = lineAt(getLineForOffset(safeOff))
        val x0 = horizontalPositionOnLine(line, safeOff)
        val x1 = if (safeOff < line.end) horizontalPositionOnLine(line, safeOff + 1) else x0 + fontSizePx * 0.5f
        return Rect(minOf(x0, x1), line.top, maxOf(x0, x1), line.top + line.height)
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
        paintInternal(canvas, color, style.brush, 1f, shadow, textDecoration, null, BlendMode.SrcOver)
    }

    override fun paint(
        canvas: Canvas,
        color: Color,
        shadow: Shadow?,
        textDecoration: TextDecoration?,
        drawStyle: DrawStyle?,
        blendMode: BlendMode
    ) {
        paintInternal(canvas, color, style.brush, 1f, shadow, textDecoration, drawStyle, blendMode)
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
        paintInternal(canvas, Color.Unspecified, brush, alpha, shadow, textDecoration, drawStyle, blendMode)
    }

    private fun resolveBrushCssGradient(brush: Brush?, targetWidth: Float, targetHeight: Float): String? {
        val sb = brush as? ShaderBrush ?: return null
        val shader = sb.createShader(Size(max(targetWidth, 1f), max(targetHeight, 1f)))
        return shader.domShader?.cssGradient
    }

    private fun paintInternal(
        canvas: Canvas,
        color: Color,
        brush: Brush?,
        brushAlpha: Float,
        shadow: Shadow?,
        textDecoration: TextDecoration?,
        drawStyle: DrawStyle?,
        blendMode: BlendMode,
    ) {
        val domCanvas = canvas as? DomCanvas ?: return
        val host = domCanvas.hostElement ?: return

        if (drawStyle != null && drawStyle != Fill) {
            DomDevDiagnostics.warnUnsupportedOnce(
                apiKey = "DomParagraph.DrawStyle.Stroke",
                message = "TextStyle drawStyle=Stroke is not natively rendered by Luta's DOM text backend; rendering filled text. Use HtmlElementView (<canvas>) or Engine.CANVAS."
            )
        }

        val cssAlign = when (style.textAlign) {
            TextAlign.Center -> "center"
            TextAlign.Right -> "right"
            TextAlign.Left -> "left"
            TextAlign.End -> if (isRtlParagraph) "left" else "right"
            TextAlign.Start -> if (isRtlParagraph) "right" else "left"
            TextAlign.Justify -> "justify"
            else -> if (isRtlParagraph) "right" else "left"
        }
        val cssFontFamily = DomTextMeasurer.cssFontFamily(style.fontFamily, style.fontWeight, style.fontStyle)
        val cssFontWeight = DomTextMeasurer.cssFontWeight(style.fontWeight)
        val cssFontStyle = DomTextMeasurer.cssFontStyle(style.fontStyle)
        val cssLetterSpacing = DomTextMeasurer.resolvedLetterSpacingCss(style)

        val brushSolidColor = (brush as? SolidColor)?.value?.let { c ->
            if (brushAlpha < 1f) c.copy(alpha = c.alpha * brushAlpha) else c
        }
        val resolvedColor = when {
            color.isSpecified -> color
            brushSolidColor != null && brushSolidColor.isSpecified -> brushSolidColor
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
            style.textAlign == TextAlign.Justify ||
            (isRtlParagraph && style.textAlign != TextAlign.Left)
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
        if (isRtlParagraph) {
            span.setAttribute("dir", "rtl")
            span.style.setProperty("direction", "rtl")
            span.style.setProperty("unicode-bidi", "isolate")
        } else {
            span.removeAttribute("dir")
            span.style.removeProperty("direction")
            span.style.removeProperty("unicode-bidi")
        }

        span.style.fontFamily = cssFontFamily
        span.style.fontSize = "${fontSizePx}px"
        span.style.fontWeight = cssFontWeight
        span.style.fontStyle = cssFontStyle
        span.style.lineHeight = "${lineHeightPx}px"
        span.style.letterSpacing = cssLetterSpacing

        val singleLine = safeMaxLines == 1 || (lineCount == 1 && !text.contains('\n'))
        span.style.setProperty("white-space", if (singleLine) "pre" else "pre-wrap")
        span.style.setProperty("overflow-wrap", if (singleLine) "normal" else "break-word")
        span.style.setProperty("word-break", "normal")

        if (overflow == TextOverflow.Ellipsis && safeMaxLines == 1) {
            span.style.setProperty("overflow", "hidden")
            span.style.setProperty("text-overflow", "ellipsis")
        } else {
            span.style.setProperty("overflow", "visible")
            span.style.setProperty("text-overflow", "clip")
        }

        val cssGradient = if (brush is ShaderBrush) {
            resolveBrushCssGradient(brush, boxWidth, height).also { resolved ->
                if (resolved == null) {
                    DomDevDiagnostics.warnUnsupportedOnce(
                        apiKey = "DomParagraph.Brush.UnsupportedShader",
                        message = "Non-gradient ShaderBrush on text is not supported by Luta's DOM text backend; falling back to solid color."
                    )
                }
            }
        } else {
            null
        }

        if (cssGradient != null) {
            span.style.setProperty("background-image", cssGradient)
            span.style.setProperty("background-clip", "text")
            span.style.setProperty("-webkit-background-clip", "text")
            span.style.setProperty("-webkit-text-fill-color", "transparent")
            span.style.color = "transparent"
            span.style.opacity = if (brushAlpha < 1f) brushAlpha.toString() else ""
        } else {
            span.style.removeProperty("background-image")
            span.style.removeProperty("background-clip")
            span.style.removeProperty("-webkit-background-clip")
            span.style.removeProperty("-webkit-text-fill-color")
            span.style.opacity = ""
            if (resolvedColorCss != null) {
                span.style.color = resolvedColorCss
            } else if (brush != null) {
                span.style.color = Color.Black.copy(alpha = brushAlpha).toCssRgba()
            }
        }

        if (blendMode != BlendMode.SrcOver) {
            val cssBlend = textBlendModeToCss(blendMode)
            if (cssBlend != null) {
                span.style.setProperty("mix-blend-mode", cssBlend)
            } else {
                span.style.removeProperty("mix-blend-mode")
                DomDevDiagnostics.warnUnsupportedOnce(
                    apiKey = "DomParagraph.BlendMode.${blendMode}",
                    message = "Text BlendMode.$blendMode is not natively supported by Luta's DOM text backend; rendering with SrcOver."
                )
            }
        } else {
            span.style.removeProperty("mix-blend-mode")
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

        if (!hasPlaceholders && !hasSpanStyles) {
            if (span.firstElementChild != null || span.textContent != text) {
                span.textContent = text
            }
        } else {
            renderRichSpans(span, boxWidth)
        }
    }

    private fun renderRichSpans(span: HTMLSpanElement, boxWidth: Float) {
        span.innerHTML = ""
        val visibleLimit = if (hasPlaceholders) {
            (layoutLines.lastOrNull()?.end ?: text.length).coerceIn(0, text.length)
        } else {
            text.length
        }

        val boundaries = LinkedHashSet<Int>(4 + resolvedSpanStyles.size * 2 + sortedPlaceholders.size * 2)
        boundaries.add(0)
        boundaries.add(visibleLimit)
        for (i in resolvedSpanStyles.indices) {
            val r = resolvedSpanStyles[i]
            val s = r.start.coerceIn(0, visibleLimit)
            val e = r.end.coerceIn(s, visibleLimit)
            if (s < e) {
                boundaries.add(s)
                boundaries.add(e)
            }
        }
        for (i in sortedPlaceholders.indices) {
            val r = sortedPlaceholders[i].value
            val s = r.start.coerceIn(0, visibleLimit)
            val e = r.end.coerceIn(s, visibleLimit)
            if (s < e) {
                boundaries.add(s)
                boundaries.add(e)
            }
        }
        val sortedBounds = boundaries.toIntArray().also { it.sort() }
        val emittedPlaceholders = HashSet<Int>(sortedPlaceholders.size)

        for (bi in 0 until sortedBounds.size - 1) {
            val segStart = sortedBounds[bi]
            val segEnd = sortedBounds[bi + 1]
            if (segStart >= segEnd) continue

            var coveringPlaceholder: IndexedValue<AnnotatedString.Range<Placeholder>>? = null
            if (hasPlaceholders) {
                for (pi in sortedPlaceholders.indices) {
                    val ph = sortedPlaceholders[pi]
                    if (segStart >= ph.value.start && segEnd <= ph.value.end) {
                        coveringPlaceholder = ph
                        break
                    }
                }
            }
            if (coveringPlaceholder != null) {
                if (emittedPlaceholders.add(coveringPlaceholder.index)) {
                    val phRect = computedPlaceholderRects.getOrNull(coveringPlaceholder.index)
                    if (phRect != null) {
                        val spacer = document.createElement("span") as HTMLSpanElement
                        spacer.setAttribute("data-luta-placeholder", "true")
                        spacer.style.display = "inline-block"
                        spacer.style.width = "${phRect.width}px"
                        spacer.style.height = "${phRect.height}px"
                        spacer.style.visibility = "hidden"
                        spacer.style.setProperty(
                            "vertical-align",
                            when (coveringPlaceholder.value.item.placeholderVerticalAlign) {
                                PlaceholderVerticalAlign.Top,
                                PlaceholderVerticalAlign.TextTop -> "top"
                                PlaceholderVerticalAlign.Bottom,
                                PlaceholderVerticalAlign.TextBottom -> "bottom"
                                PlaceholderVerticalAlign.Center,
                                PlaceholderVerticalAlign.TextCenter -> "middle"
                                else -> "baseline"
                            }
                        )
                        span.appendChild(spacer)
                    }
                }
                continue
            }

            val rawSlice = text.substring(segStart, segEnd)
            val slice = if (hasPlaceholders) rawSlice.replace("\uFFFC", "") else rawSlice
            if (slice.isEmpty()) continue

            var merged: SpanStyle? = null
            for (si in resolvedSpanStyles.indices) {
                val r = resolvedSpanStyles[si]
                if (r.start <= segStart && r.end >= segEnd) {
                    merged = if (merged == null) r.item else merged.merge(r.item)
                }
            }
            if (merged == null) {
                span.appendChild(document.createTextNode(slice))
            } else {
                val childSpan = document.createElement("span") as HTMLSpanElement
                childSpan.setAttribute("data-luta-span", "true")
                applySpanStyleToElement(childSpan, merged, boxWidth)
                childSpan.textContent = slice
                span.appendChild(childSpan)
            }
        }
    }

    private fun applySpanStyleToElement(el: HTMLSpanElement, ss: SpanStyle, boxWidth: Float) {
        val spanBrush = ss.brush
        if (spanBrush is ShaderBrush) {
            val cssGrad = resolveBrushCssGradient(spanBrush, boxWidth, height)
            if (cssGrad != null) {
                el.style.setProperty("background-image", cssGrad)
                el.style.setProperty("background-clip", "text")
                el.style.setProperty("-webkit-background-clip", "text")
                el.style.setProperty("-webkit-text-fill-color", "transparent")
                el.style.color = "transparent"
                if (ss.alpha < 1f) el.style.opacity = ss.alpha.toString()
            }
        } else if (spanBrush is SolidColor && spanBrush.value.isSpecified) {
            val c = if (ss.alpha < 1f) spanBrush.value.copy(alpha = spanBrush.value.alpha * ss.alpha) else spanBrush.value
            el.style.color = c.toCssRgba()
            el.style.setProperty("-webkit-text-fill-color", c.toCssRgba())
        } else if (ss.color.isSpecified) {
            el.style.color = ss.color.toCssRgba()
            el.style.setProperty("-webkit-text-fill-color", ss.color.toCssRgba())
        }

        if (ss.fontSize.isSpecified) {
            val px = resolveTextUnitPx(ss.fontSize, fontSizePx, density)
            if (px > 0f) el.style.fontSize = "${px}px"
        }
        if (ss.fontWeight != null) {
            el.style.fontWeight = DomTextMeasurer.cssFontWeight(ss.fontWeight)
        }
        if (ss.fontStyle != null) {
            el.style.fontStyle = DomTextMeasurer.cssFontStyle(ss.fontStyle)
        }
        if (ss.fontFamily != null) {
            el.style.fontFamily = DomTextMeasurer.cssFontFamily(
                ss.fontFamily,
                ss.fontWeight ?: style.fontWeight,
                ss.fontStyle ?: style.fontStyle,
            )
        }
        if (ss.letterSpacing.isSpecified) {
            val ls = ss.letterSpacing
            el.style.letterSpacing = when {
                ls.isEm -> "${ls.value}em"
                ls.isSp -> "${with(density) { ls.toPx() }}px"
                else -> "${ls.value}px"
            }
        }
        if (ss.background.isSpecified && ss.background.alpha > 0f) {
            el.style.backgroundColor = ss.background.toCssRgba()
        }
        ss.textDecoration?.let { td ->
            val css = buildList {
                if (td.contains(TextDecoration.Underline)) add("underline")
                if (td.contains(TextDecoration.LineThrough)) add("line-through")
            }.joinToString(" ").ifEmpty { "none" }
            el.style.setProperty("text-decoration", css)
        }
        ss.shadow?.let { sh ->
            if (sh != Shadow.None && (sh.blurRadius > 0f || sh.offset != Offset.Zero)) {
                el.style.setProperty(
                    "text-shadow",
                    "${sh.offset.x}px ${sh.offset.y}px ${sh.blurRadius}px ${sh.color.toCssRgba()}"
                )
            }
        }
        ss.baselineShift?.let { bs ->
            if (bs.multiplier != 0f) {
                el.style.position = "relative"
                el.style.top = "${-bs.multiplier * fontSizePx}px"
            }
        }
    }
}

private fun textBlendModeToCss(blendMode: BlendMode): String? = when (blendMode) {
    BlendMode.Multiply -> "multiply"
    BlendMode.Screen -> "screen"
    BlendMode.Overlay -> "overlay"
    BlendMode.Darken -> "darken"
    BlendMode.Lighten -> "lighten"
    BlendMode.ColorDodge -> "color-dodge"
    BlendMode.ColorBurn -> "color-burn"
    BlendMode.Hardlight -> "hard-light"
    BlendMode.Softlight -> "soft-light"
    BlendMode.Difference -> "difference"
    BlendMode.Exclusion -> "exclusion"
    BlendMode.Hue -> "hue"
    BlendMode.Saturation -> "saturation"
    BlendMode.Color -> "color"
    BlendMode.Luminosity -> "luminosity"
    else -> null
}

private fun extractSpanStyles(
    annotations: List<AnnotatedString.Range<out AnnotatedString.Annotation>>,
    textLength: Int,
): List<AnnotatedString.Range<SpanStyle>> {
    if (annotations.isEmpty() || textLength <= 0) return emptyList()
    var result: MutableList<AnnotatedString.Range<SpanStyle>>? = null
    for (i in annotations.indices) {
        val range = annotations[i]
        val start = range.start.coerceIn(0, textLength)
        val end = range.end.coerceIn(start, textLength)
        if (start >= end) continue
        val ss: SpanStyle? = when (val item = range.item) {
            is SpanStyle -> item
            is LinkAnnotation -> item.styles?.style
            else -> null
        }
        if (ss != null) {
            if (result == null) result = ArrayList(annotations.size)
            result.add(AnnotatedString.Range(ss, start, end))
        }
    }
    return result ?: emptyList()
}

private fun trimTrailingWhitespaceOffset(text: String, start: Int, end: Int): Int {
    var vis = end.coerceIn(start, text.length)
    while (vis > start && (text[vis - 1] == '\n' || text[vis - 1] == ' ' || text[vis - 1] == '\t')) {
        vis--
    }
    return vis
}

private fun computeIntrinsicWidths(
    text: String,
    style: TextStyle,
    spanStyles: List<AnnotatedString.Range<SpanStyle>>,
    placeholders: List<AnnotatedString.Range<Placeholder>>,
    density: Density,
): Pair<Float, Float> {
    val hasMetricAffectingSpans = spanStyles.any {
        val s = it.item
        s.fontSize.isSpecified || s.fontWeight != null || s.fontStyle != null ||
            s.fontFamily != null || s.letterSpacing.isSpecified
    }
    if (placeholders.isEmpty() && !hasMetricAffectingSpans) {
        val singleW = DomTextMeasurer.measureSingleLineWidth(text, style)
        val longestWord = text.split(' ', '\n').maxByOrNull { it.length } ?: text
        val minW = if (longestWord == text) singleW else DomTextMeasurer.measureSingleLineWidth(longestWord, style)
        return singleW to minW
    }
    if (placeholders.isEmpty() && hasMetricAffectingSpans) {
        val bounds = LinkedHashSet<Int>(2 + spanStyles.size * 2)
        bounds.add(0)
        bounds.add(text.length)
        for (i in spanStyles.indices) {
            bounds.add(spanStyles[i].start.coerceIn(0, text.length))
            bounds.add(spanStyles[i].end.coerceIn(0, text.length))
        }
        val sortedBounds = bounds.toIntArray().also { it.sort() }
        var totalMaxW = 0f
        var lineW = 0f
        var maxWordW = 0f
        var wordW = 0f
        for (bi in 0 until sortedBounds.size - 1) {
            val s = sortedBounds[bi]
            val e = sortedBounds[bi + 1]
            if (s >= e) continue
            var mergedStyle = style
            for (si in spanStyles.indices) {
                val r = spanStyles[si]
                if (r.start <= s && r.end >= e) {
                    mergedStyle = mergedStyle.merge(r.item)
                }
            }
            val slice = text.substring(s, e)
            var idx = 0
            while (idx < slice.length) {
                val ch = slice[idx]
                if (ch == '\n') {
                    if (lineW > totalMaxW) totalMaxW = lineW
                    if (wordW > maxWordW) maxWordW = wordW
                    lineW = 0f
                    wordW = 0f
                    idx++
                } else if (ch == ' ' || ch == '\t') {
                    var j = idx + 1
                    while (j < slice.length && (slice[j] == ' ' || slice[j] == '\t')) j++
                    lineW += DomTextMeasurer.measureSingleLineWidth(slice.substring(idx, j), mergedStyle)
                    if (wordW > maxWordW) maxWordW = wordW
                    wordW = 0f
                    idx = j
                } else {
                    var j = idx + 1
                    while (j < slice.length && slice[j] != '\n' && slice[j] != ' ' && slice[j] != '\t') j++
                    val ww = DomTextMeasurer.measureSingleLineWidth(slice.substring(idx, j), mergedStyle)
                    lineW += ww
                    wordW += ww
                    idx = j
                }
            }
        }
        if (lineW > totalMaxW) totalMaxW = lineW
        if (wordW > maxWordW) maxWordW = wordW
        return totalMaxW to maxWordW
    }
    val fontSizePx = DomTextMeasurer.resolvedFontSizePx(style)
    val sorted = placeholders
        .filter { it.start in 0..text.length && it.end in it.start..text.length }
        .sortedBy { it.start }
    var totalMaxW = 0f
    var lineW = 0f
    var maxWordW = 0f
    var wordW = 0f
    var cursor = 0
    fun consumePlain(slice: String) {
        var i = 0
        while (i < slice.length) {
            val ch = slice[i]
            if (ch == '\n') {
                if (lineW > totalMaxW) totalMaxW = lineW
                if (wordW > maxWordW) maxWordW = wordW
                lineW = 0f
                wordW = 0f
                i++
            } else if (ch == ' ' || ch == '\t') {
                var j = i + 1
                while (j < slice.length && (slice[j] == ' ' || slice[j] == '\t')) j++
                val sw = DomTextMeasurer.measureSingleLineWidth(slice.substring(i, j), style)
                lineW += sw
                if (wordW > maxWordW) maxWordW = wordW
                wordW = 0f
                i = j
            } else {
                var j = i + 1
                while (j < slice.length && slice[j] != '\n' && slice[j] != ' ' && slice[j] != '\t') j++
                val ww = DomTextMeasurer.measureSingleLineWidth(slice.substring(i, j), style)
                lineW += ww
                wordW += ww
                i = j
            }
        }
    }
    for (range in sorted) {
        if (range.start < cursor) continue
        if (range.start > cursor) consumePlain(text.substring(cursor, range.start))
        val phW = resolveTextUnitPx(range.item.width, fontSizePx, density)
        lineW += phW
        if (phW > maxWordW) maxWordW = phW
        wordW = 0f
        cursor = range.end
    }
    if (cursor < text.length) consumePlain(text.substring(cursor))
    if (lineW > totalMaxW) totalMaxW = lineW
    if (wordW > maxWordW) maxWordW = wordW
    return totalMaxW to maxWordW
}

class DomParagraphIntrinsics(
    val text: String,
    val style: TextStyle,
    val density: Density,
    val annotations: List<AnnotatedString.Range<out AnnotatedString.Annotation>> = emptyList(),
    val placeholders: List<AnnotatedString.Range<Placeholder>> = emptyList(),
) : ParagraphIntrinsics {
    private val resolvedFontGeneration = DomFontRegistry.fontLoadGeneration
    private val widths = computeIntrinsicWidths(text, style, extractSpanStyles(annotations, text.length), placeholders, density)
    override val maxIntrinsicWidth: Float = widths.first
    override val minIntrinsicWidth: Float = widths.second
    override val hasStaleResolvedFonts: Boolean
        get() = DomFontRegistry.fontLoadGeneration != resolvedFontGeneration
}
