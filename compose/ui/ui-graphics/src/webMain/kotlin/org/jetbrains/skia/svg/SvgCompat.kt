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

@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package org.jetbrains.skia.svg

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.Paint as ComposePaint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.SkiaDomCompatHostRegistry
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Data
import org.jetbrains.skia.Point
import org.jetbrains.skia.PurePngDecoder
import org.jetbrains.skia.Rect
import org.jetbrains.skia.impl.Managed
import org.jetbrains.skia.impl.RefCnt

enum class SVGLengthUnit {
    UNKNOWN,
    NUMBER,
    PERCENTAGE,
    EMS,
    EXS,
    PX,
    CM,
    MM,
    IN,
    PT,
    PC,
}

data class SVGLength(
    val value: Float,
    val unit: SVGLengthUnit = SVGLengthUnit.NUMBER,
) {
    constructor(value: Float) : this(value, SVGLengthUnit.NUMBER)
    constructor(value: Float, unit: Int) : this(
        value,
        SVGLengthUnit.entries.getOrElse(unit) { SVGLengthUnit.UNKNOWN },
    )

    fun withValue(value: Float): SVGLength = copy(value = value)
    fun withUnit(unit: SVGLengthUnit): SVGLength = copy(unit = unit)
}

enum class SVGPreserveAspectRatioAlign {
    XMIN_YMIN,
    XMID_YMIN,
    XMAX_YMIN,
    XMIN_YMID,
    XMID_YMID,
    XMAX_YMID,
    XMIN_YMAX,
    XMID_YMAX,
    XMAX_YMAX,
    NONE,
}

enum class SVGPreserveAspectRatioScale {
    MEET,
    SLICE,
}

data class SVGPreserveAspectRatio(
    val align: SVGPreserveAspectRatioAlign = SVGPreserveAspectRatioAlign.XMID_YMID,
    val scale: SVGPreserveAspectRatioScale = SVGPreserveAspectRatioScale.MEET,
) {
    constructor(align: SVGPreserveAspectRatioAlign) : this(align, SVGPreserveAspectRatioScale.MEET)
    constructor(scale: SVGPreserveAspectRatioScale) : this(SVGPreserveAspectRatioAlign.XMID_YMID, scale)

    fun withAlign(align: SVGPreserveAspectRatioAlign): SVGPreserveAspectRatio = copy(align = align)
    fun withScale(scale: SVGPreserveAspectRatioScale): SVGPreserveAspectRatio = copy(scale = scale)
}

data class SVGLengthContext(
    val width: Float,
    val height: Float,
    val dpi: Float = 90f,
) {
    constructor(size: Point, dpi: Float = 90f) : this(size.x, size.y, dpi)

    fun resolve(length: SVGLength, type: SVGLengthType = SVGLengthType.OTHER): Float = when (length.unit) {
        SVGLengthUnit.PERCENTAGE -> {
            val base = when (type) {
                SVGLengthType.HORIZONTAL -> width
                SVGLengthType.VERTICAL -> height
                SVGLengthType.OTHER -> kotlin.math.hypot(width, height) / 1.4142135f
            }
            length.value * base / 100f
        }
        SVGLengthUnit.PT -> length.value * dpi / 72f
        SVGLengthUnit.PC -> length.value * dpi / 6f
        SVGLengthUnit.IN -> length.value * dpi
        SVGLengthUnit.CM -> length.value * dpi / 2.54f
        SVGLengthUnit.MM -> length.value * dpi / 25.4f
        else -> length.value
    }
}

enum class SVGLengthType {
    HORIZONTAL,
    VERTICAL,
    OTHER,
}

abstract class SVGNode : Managed()
abstract class SVGContainer : SVGNode()

class SVGSVG internal constructor(
    var x: SVGLength = SVGLength(0f, SVGLengthUnit.PX),
    var y: SVGLength = SVGLength(0f, SVGLengthUnit.PX),
    var width: SVGLength = SVGLength(100f, SVGLengthUnit.PERCENTAGE),
    var height: SVGLength = SVGLength(100f, SVGLengthUnit.PERCENTAGE),
    var preserveAspectRatio: SVGPreserveAspectRatio = SVGPreserveAspectRatio(),
    var viewBox: Rect? = null,
) : SVGContainer() {
    fun getIntrinsicSize(lc: SVGLengthContext): Point {
        val w = if (width.unit != SVGLengthUnit.PERCENTAGE && width.value > 0f) {
            lc.resolve(width, SVGLengthType.HORIZONTAL)
        } else {
            viewBox?.width ?: lc.width
        }
        val h = if (height.unit != SVGLengthUnit.PERCENTAGE && height.value > 0f) {
            lc.resolve(height, SVGLengthType.VERTICAL)
        } else {
            viewBox?.height ?: lc.height
        }
        return Point(w, h)
    }
}

/**
 * Pure-web `org.jetbrains.skia.svg.SVGDOM` implementation backing `components-resources`
 * `.svg` drawables with native browser SVG rendering and zero `skiko.wasm`.
 */
class SVGDOM(data: Data) : RefCnt() {
    private val svgBytes: ByteArray = data.bytes
    private val dataUrl: String = "data:image/svg+xml;base64," + PurePngDecoder.encodeBase64(svgBytes)
    val root: SVGSVG?
    private var containerW: Float = 0f
    private var containerH: Float = 0f

    init {
        val xml = svgBytes.decodeToString()
        val parsed = parseSvgHeader(xml)
        root = parsed
        val vb = parsed.viewBox
        containerW = if (parsed.width.unit != SVGLengthUnit.PERCENTAGE && parsed.width.value > 0f) {
            parsed.width.value
        } else {
            vb?.width ?: 0f
        }
        containerH = if (parsed.height.unit != SVGLengthUnit.PERCENTAGE && parsed.height.value > 0f) {
            parsed.height.value
        } else {
            vb?.height ?: 0f
        }
    }

    val containerSize: Point
        get() = Point(containerW, containerH)

    fun setContainerSize(width: Float, height: Float) {
        containerW = width
        containerH = height
    }

    fun setContainerSize(size: Point) {
        containerW = size.x
        containerH = size.y
    }

    @OptIn(InternalComposeUiApi::class)
    fun render(canvas: Canvas): SVGDOM {
        val dc = canvas.domCanvas
        if (dc == null) {
            canvas.applyExternalDataUrl(dataUrl)
            return this
        }
        val host = SkiaDomCompatHostRegistry.current() ?: return this
        val w = containerW.toInt().coerceAtLeast(1)
        val h = containerH.toInt().coerceAtLeast(1)
        val bmp = host.createRasterImageBitmap(
            width = w,
            height = h,
            sourceUrl = dataUrl,
            pixelsArgb = null,
        )
        dc.drawImageRect(
            image = bmp,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(w, h),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(w, h),
            paint = ComposePaint(),
        )
        return this
    }

    companion object {
        private fun parseSvgHeader(xml: String): SVGSVG {
            val tagStart = xml.indexOf("<svg", ignoreCase = true)
            if (tagStart < 0) return SVGSVG()
            val tagEnd = xml.indexOf('>', tagStart)
            if (tagEnd < 0) return SVGSVG()
            val header = xml.substring(tagStart, tagEnd + 1)

            val viewBoxStr = extractAttr(header, "viewBox")
            val viewBox = viewBoxStr?.let { vb ->
                val nums = vb.trim().split(Regex("[\\s,]+")).mapNotNull { it.toFloatOrNull() }
                if (nums.size >= 4) Rect.makeXYWH(nums[0], nums[1], nums[2], nums[3]) else null
            }

            val widthLen = extractAttr(header, "width")?.let(::parseSvgLength)
                ?: viewBox?.let { SVGLength(it.width, SVGLengthUnit.PX) }
                ?: SVGLength(100f, SVGLengthUnit.PERCENTAGE)
            val heightLen = extractAttr(header, "height")?.let(::parseSvgLength)
                ?: viewBox?.let { SVGLength(it.height, SVGLengthUnit.PX) }
                ?: SVGLength(100f, SVGLengthUnit.PERCENTAGE)

            return SVGSVG(
                width = widthLen,
                height = heightLen,
                viewBox = viewBox,
            )
        }

        private fun extractAttr(tag: String, attrName: String): String? {
            val pattern = Regex("""\b$attrName\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            return pattern.find(tag)?.groupValues?.getOrNull(1)
        }

        private fun parseSvgLength(raw: String): SVGLength {
            val s = raw.trim()
            val (numStr, unit) = when {
                s.endsWith("%") -> s.dropLast(1) to SVGLengthUnit.PERCENTAGE
                s.endsWith("px", true) -> s.dropLast(2) to SVGLengthUnit.PX
                s.endsWith("pt", true) -> s.dropLast(2) to SVGLengthUnit.PT
                s.endsWith("pc", true) -> s.dropLast(2) to SVGLengthUnit.PC
                s.endsWith("cm", true) -> s.dropLast(2) to SVGLengthUnit.CM
                s.endsWith("mm", true) -> s.dropLast(2) to SVGLengthUnit.MM
                s.endsWith("in", true) -> s.dropLast(2) to SVGLengthUnit.IN
                s.endsWith("em", true) -> s.dropLast(2) to SVGLengthUnit.EMS
                s.endsWith("ex", true) -> s.dropLast(2) to SVGLengthUnit.EXS
                else -> s to SVGLengthUnit.NUMBER
            }
            val value = numStr.trim().toFloatOrNull() ?: 0f
            return SVGLength(value, unit)
        }
    }
}
