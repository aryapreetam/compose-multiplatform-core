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

package androidx.compose.ui.graphics

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.platform.PlatformBlurFilter
import androidx.compose.ui.graphics.platform.PlatformColorFilter
import androidx.compose.ui.graphics.platform.PlatformGraphics
import androidx.compose.ui.graphics.platform.PlatformRenderEffect
import androidx.compose.ui.graphics.platform.PlatformShader
import androidx.compose.ui.graphics.platform.platformColorFilter
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlinx.browser.document
import org.jetbrains.skia.PurePngDecoder
import org.jetbrains.skia.SkiaDomCompatHost
import org.w3c.dom.Element

internal enum class DomShaderKind { LINEAR, RADIAL, SWEEP, IMAGE, COMPOSITE, EMPTY }

internal data class DomGradientSpec(
    val kind: DomShaderKind,
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val radius: Float,
    val colors: List<Color>,
    val colorStops: List<Float>?,
    val tileMode: TileMode,
)

@OptIn(InternalComposeUiApi::class)
internal class DomShader(
    val cssGradient: String? = null,
    val gradientSpec: DomGradientSpec? = null,
    val matrix: Matrix? = null,
) : PlatformShader

@OptIn(InternalComposeUiApi::class)
internal val Shader.domShader: DomShader?
    get() = platformShader as? DomShader

@OptIn(InternalComposeUiApi::class)
internal class DomColorFilter(
    val tintColor: Color = Color.Unspecified,
    val tintBlendMode: BlendMode = BlendMode.SrcIn,
    val colorMatrix: ColorMatrix? = null,
    val lightingMultiply: Color = Color.Unspecified,
    val lightingAdd: Color = Color.Unspecified,
) : PlatformColorFilter()

@OptIn(InternalComposeUiApi::class)
internal val ColorFilter.domColorFilter: DomColorFilter?
    get() = platformColorFilter as? DomColorFilter

@OptIn(InternalComposeUiApi::class)
internal sealed class DomRenderEffect : PlatformRenderEffect {
    data class Blur(
        val renderEffect: RenderEffect?,
        val radiusX: Float,
        val radiusY: Float,
        val edgeTreatment: TileMode,
    ) : DomRenderEffect()

    data class OffsetEffectData(
        val renderEffect: RenderEffect?,
        val offset: Offset,
    ) : DomRenderEffect()
}

@InternalComposeUiApi
fun RenderEffect.toDomCssFilterString(): String? {
    val parts = mutableListOf<String>()
    var curr: RenderEffect? = this
    while (curr != null) {
        when (val plat = curr.platformRenderEffect) {
            is DomRenderEffect.Blur -> {
                val radiusPx = ((plat.radiusX + plat.radiusY) * 0.5f).coerceAtLeast(0f)
                if (radiusPx > 0f) parts.add("blur(${radiusPx}px)")
                curr = plat.renderEffect
            }
            is DomRenderEffect.OffsetEffectData -> {
                curr = plat.renderEffect
            }
            else -> curr = null
        }
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" ")
}

@OptIn(InternalComposeUiApi::class)
internal class DomBlurFilter(val radius: Float) : PlatformBlurFilter()

internal class DomDashPathEffect(
    val intervals: FloatArray,
    val phase: Float,
) : PathEffect

internal class DomChainPathEffect(
    val outer: PathEffect,
    val inner: PathEffect,
) : PathEffect

internal class DomCornerPathEffect(
    val radius: Float,
) : PathEffect

private val DoneSegment = PathSegment(PathSegment.Type.Done, FloatArray(0), 0f)
private val CloseSegment = PathSegment(PathSegment.Type.Close, FloatArray(0), 0f)

internal class DomPathMeasure : PathMeasure {
    private var path: DomPath? = null
    private var forceClosed: Boolean = false

    private data class LinearSegment(
        val x0: Float,
        val y0: Float,
        val x1: Float,
        val y1: Float,
        val length: Float,
        val startDistance: Float,
        val endDistance: Float,
    )

    private val segments = mutableListOf<LinearSegment>()
    private var totalLength: Float = 0f

    override val length: Float get() = totalLength

    override fun setPath(path: Path?, forceClosed: Boolean) {
        this.path = path as? DomPath
        this.forceClosed = forceClosed
        segments.clear()
        totalLength = 0f

        val ops = this.path?.operations ?: return
        var startX = 0f
        var startY = 0f
        var currX = 0f
        var currY = 0f

        fun appendSegment(x0: Float, y0: Float, x1: Float, y1: Float) {
            val segLen = hypot(x1 - x0, y1 - y0)
            if (segLen > 0f) {
                segments.add(
                    LinearSegment(
                        x0 = x0,
                        y0 = y0,
                        x1 = x1,
                        y1 = y1,
                        length = segLen,
                        startDistance = totalLength,
                        endDistance = totalLength + segLen,
                    )
                )
                totalLength += segLen
            }
        }

        for (op in ops) {
            when (op) {
                is DomPathOp.MoveTo -> {
                    currX = op.x
                    currY = op.y
                    startX = op.x
                    startY = op.y
                }
                is DomPathOp.LineTo -> {
                    appendSegment(currX, currY, op.x, op.y)
                    currX = op.x
                    currY = op.y
                }
                is DomPathOp.QuadTo -> {
                    val steps = 8
                    var prevX = currX
                    var prevY = currY
                    for (i in 1..steps) {
                        val t = i.toFloat() / steps
                        val invT = 1f - t
                        val x = invT * invT * currX + 2 * invT * t * op.x1 + t * t * op.x2
                        val y = invT * invT * currY + 2 * invT * t * op.y1 + t * t * op.y2
                        appendSegment(prevX, prevY, x, y)
                        prevX = x
                        prevY = y
                    }
                    currX = op.x2
                    currY = op.y2
                }
                is DomPathOp.CubicTo -> {
                    val steps = 12
                    var prevX = currX
                    var prevY = currY
                    for (i in 1..steps) {
                        val t = i.toFloat() / steps
                        val invT = 1f - t
                        val x = invT * invT * invT * currX +
                            3 * invT * invT * t * op.x1 +
                            3 * invT * t * t * op.x2 +
                            t * t * t * op.x3
                        val y = invT * invT * invT * currY +
                            3 * invT * invT * t * op.y1 +
                            3 * invT * t * t * op.y2 +
                            t * t * t * op.y3
                        appendSegment(prevX, prevY, x, y)
                        prevX = x
                        prevY = y
                    }
                    currX = op.x3
                    currY = op.y3
                }
                is DomPathOp.ArcTo -> {
                    appendSegment(currX, currY, op.x, op.y)
                    currX = op.x
                    currY = op.y
                }
                is DomPathOp.Close -> {
                    appendSegment(currX, currY, startX, startY)
                    currX = startX
                    currY = startY
                }
            }
        }

        if (forceClosed && (currX != startX || currY != startY)) {
            appendSegment(currX, currY, startX, startY)
        }
    }

    override fun getSegment(
        startDistance: Float,
        stopDistance: Float,
        destination: Path,
        startWithMoveTo: Boolean,
    ): Boolean {
        if (segments.isEmpty() || totalLength <= 0f) return false
        val startD = startDistance.coerceIn(0f, totalLength)
        val stopD = stopDistance.coerceIn(0f, totalLength)
        if (startD >= stopD) return false

        var firstPoint = true
        for (seg in segments) {
            if (seg.endDistance <= startD) continue
            if (seg.startDistance >= stopD) break

            val segStartT = if (startD > seg.startDistance) (startD - seg.startDistance) / seg.length else 0f
            val segEndT = if (stopD < seg.endDistance) (stopD - seg.startDistance) / seg.length else 1f
            val pStartX = seg.x0 + (seg.x1 - seg.x0) * segStartT
            val pStartY = seg.y0 + (seg.y1 - seg.y0) * segStartT
            val pEndX = seg.x0 + (seg.x1 - seg.x0) * segEndT
            val pEndY = seg.y0 + (seg.y1 - seg.y0) * segEndT

            if (firstPoint) {
                if (startWithMoveTo) destination.moveTo(pStartX, pStartY) else destination.lineTo(pStartX, pStartY)
                firstPoint = false
            }
            destination.lineTo(pEndX, pEndY)
        }
        return !firstPoint
    }

    override fun getPosition(distance: Float): Offset {
        if (segments.isEmpty() || totalLength <= 0f) return Offset.Unspecified
        val d = distance.coerceIn(0f, totalLength)
        for (seg in segments) {
            if (d in seg.startDistance..seg.endDistance) {
                val t = if (seg.length > 0f) (d - seg.startDistance) / seg.length else 0f
                return Offset(seg.x0 + (seg.x1 - seg.x0) * t, seg.y0 + (seg.y1 - seg.y0) * t)
            }
        }
        return Offset.Unspecified
    }

    override fun getTangent(distance: Float): Offset {
        if (segments.isEmpty() || totalLength <= 0f) return Offset.Unspecified
        val d = distance.coerceIn(0f, totalLength)
        for (seg in segments) {
            if (d in seg.startDistance..seg.endDistance) {
                val len = seg.length
                return if (len > 0f) Offset((seg.x1 - seg.x0) / len, (seg.y1 - seg.y0) / len) else Offset.Zero
            }
        }
        return Offset.Unspecified
    }
}

internal class DomPathIterator(
    override val path: Path,
    override val conicEvaluation: PathIterator.ConicEvaluation = PathIterator.ConicEvaluation.AsQuadratics,
    override val tolerance: Float = 0.25f,
) : PathIterator {
    private val ops: List<DomPathOp> = (path as? DomPath)?.operations?.toList() ?: emptyList()
    private var index: Int = 0
    private var currX: Float = 0f
    private var currY: Float = 0f
    private var startX: Float = 0f
    private var startY: Float = 0f

    override fun calculateSize(includeConvertedConics: Boolean): Int = ops.size

    override fun hasNext(): Boolean = index < ops.size

    override fun next(outPoints: FloatArray, offset: Int): PathSegment.Type {
        if (index >= ops.size) return PathSegment.Type.Done
        val op = ops[index++]
        return when (op) {
            is DomPathOp.MoveTo -> {
                outPoints[offset] = op.x
                outPoints[offset + 1] = op.y
                currX = op.x
                currY = op.y
                startX = op.x
                startY = op.y
                PathSegment.Type.Move
            }
            is DomPathOp.LineTo -> {
                outPoints[offset] = currX
                outPoints[offset + 1] = currY
                outPoints[offset + 2] = op.x
                outPoints[offset + 3] = op.y
                currX = op.x
                currY = op.y
                PathSegment.Type.Line
            }
            is DomPathOp.QuadTo -> {
                outPoints[offset] = currX
                outPoints[offset + 1] = currY
                outPoints[offset + 2] = op.x1
                outPoints[offset + 3] = op.y1
                outPoints[offset + 4] = op.x2
                outPoints[offset + 5] = op.y2
                currX = op.x2
                currY = op.y2
                PathSegment.Type.Quadratic
            }
            is DomPathOp.CubicTo -> {
                outPoints[offset] = currX
                outPoints[offset + 1] = currY
                outPoints[offset + 2] = op.x1
                outPoints[offset + 3] = op.y1
                outPoints[offset + 4] = op.x2
                outPoints[offset + 5] = op.y2
                outPoints[offset + 6] = op.x3
                outPoints[offset + 7] = op.y3
                currX = op.x3
                currY = op.y3
                PathSegment.Type.Cubic
            }
            is DomPathOp.ArcTo -> {
                outPoints[offset] = currX
                outPoints[offset + 1] = currY
                outPoints[offset + 2] = op.x
                outPoints[offset + 3] = op.y
                currX = op.x
                currY = op.y
                PathSegment.Type.Line
            }
            is DomPathOp.Close -> {
                currX = startX
                currY = startY
                PathSegment.Type.Close
            }
        }
    }

    override fun next(): PathSegment {
        if (index >= ops.size) return DoneSegment
        val pts = FloatArray(8)
        val type = next(pts, 0)
        return when (type) {
            PathSegment.Type.Move -> PathSegment(type, floatArrayOf(pts[0], pts[1]), 0f)
            PathSegment.Type.Line -> PathSegment(type, floatArrayOf(pts[0], pts[1], pts[2], pts[3]), 0f)
            PathSegment.Type.Quadratic -> PathSegment(type, floatArrayOf(pts[0], pts[1], pts[2], pts[3], pts[4], pts[5]), 0f)
            PathSegment.Type.Cubic -> PathSegment(type, pts, 0f)
            PathSegment.Type.Close -> CloseSegment
            else -> DoneSegment
        }
    }
}

/**
 * Singleton DOM graphics backend registered into [androidx.compose.ui.graphics.platform.PlatformGraphicsRegistry].
 * Pure factory methods avoid accessing browser globals directly so server-side rendering can
 * supply headless buffers independently.
 */
@OptIn(InternalComposeUiApi::class)
internal object DomGraphics : PlatformGraphics {
    override fun createCanvas(image: ImageBitmap): Canvas {
        val domImage = image as? DomImageBitmap
        return if (domImage != null) {
            DomCanvas(svgBuffer = domImage.ensureSvgBuffer())
        } else {
            DomCanvas()
        }
    }

    override fun createPaint(): Paint = DomPaint()

    override fun isBlendModeSupported(blendMode: BlendMode): Boolean = true

    override fun isTileModeSupported(tileMode: TileMode): Boolean = true

    override fun createPath(): Path = DomPath()

    override fun createPathIterator(
        path: Path,
        conicEvaluation: PathIterator.ConicEvaluation,
        tolerance: Float,
    ): PathIterator = DomPathIterator(path, conicEvaluation, tolerance)

    override fun createPathMeasure(): PathMeasure = DomPathMeasure()

    override fun createImageBitmap(
        width: Int,
        height: Int,
        config: ImageBitmapConfig,
        hasAlpha: Boolean,
        colorSpace: ColorSpace,
    ): ImageBitmap = DomImageBitmap(width, height, config, hasAlpha, colorSpace)

    override fun decodeImageBitmap(bytes: ByteArray): ImageBitmap {
        val decoded = PurePngDecoder.decode(bytes)
        return DomImageBitmap(
            width = decoded.width,
            height = decoded.height,
            config = ImageBitmapConfig.Argb8888,
            hasAlpha = true,
            colorSpace = ColorSpaces.Srgb,
            sourceUrl = decoded.dataUrl,
            pixelsArgb = decoded.pixelsArgb,
        )
    }

    override fun createLinearGradientShader(
        from: Offset,
        to: Offset,
        colors: List<Color>,
        colorStops: List<Float>?,
        tileMode: TileMode,
    ): Shader {
        val dx = (to.x - from.x).toDouble()
        val dy = (to.y - from.y).toDouble()
        val angle = if (dx == 0.0 && dy == 0.0) {
            180.0
        } else {
            var deg = atan2(dy, dx) * 180.0 / PI + 90.0
            while (deg < 0.0) deg += 360.0
            while (deg >= 360.0) deg -= 360.0
            deg
        }
        val stops = buildCssStops(colors, colorStops)
        val spec = DomGradientSpec(
            kind = DomShaderKind.LINEAR,
            x1 = from.x,
            y1 = from.y,
            x2 = to.x,
            y2 = to.y,
            radius = 0f,
            colors = colors.toList(),
            colorStops = colorStops?.toList(),
            tileMode = tileMode,
        )
        return Shader(DomShader("linear-gradient(${angle.toInt()}deg, $stops)", spec))
    }

    override fun createRadialGradientShader(
        center: Offset,
        radius: Float,
        colors: List<Color>,
        colorStops: List<Float>?,
        tileMode: TileMode,
    ): Shader {
        val stops = buildCssStops(colors, colorStops)
        val spec = DomGradientSpec(
            kind = DomShaderKind.RADIAL,
            x1 = center.x,
            y1 = center.y,
            x2 = center.x,
            y2 = center.y,
            radius = radius,
            colors = colors.toList(),
            colorStops = colorStops?.toList(),
            tileMode = tileMode,
        )
        return Shader(DomShader("radial-gradient(circle at ${center.x}px ${center.y}px, $stops)", spec))
    }

    override fun createSweepGradientShader(
        center: Offset,
        colors: List<Color>,
        colorStops: List<Float>?,
    ): Shader {
        val stops = buildCssStops(colors, colorStops)
        return Shader(DomShader("conic-gradient(from 0deg at ${center.x}px ${center.y}px, $stops)"))
    }

    override fun createImageShader(
        image: ImageBitmap,
        tileModeX: TileMode,
        tileModeY: TileMode,
    ): Shader {
        DomDevDiagnostics.warnUnsupportedOnce(
            apiKey = "DomGraphics.ImageShader",
            message = "ImageShader is not supported by Luta's DOM/SVG renderer. Use Image(), HtmlElementView (<canvas>), or Engine.CANVAS."
        )
        return Shader(DomShader())
    }

    override fun createCompositeShader(
        destination: Shader,
        source: Shader,
        blendMode: BlendMode,
    ): Shader {
        DomDevDiagnostics.warnUnsupportedOnce(
            apiKey = "DomGraphics.CompositeShader",
            message = "CompositeShader is not supported by Luta's DOM/SVG renderer. Use HtmlElementView (<canvas>) or Engine.CANVAS."
        )
        return Shader(DomShader())
    }

    override fun transformShader(shader: Shader, matrix: Matrix): Shader {
        val base = shader.domShader
        return Shader(
            DomShader(
                cssGradient = base?.cssGradient,
                gradientSpec = base?.gradientSpec,
                matrix = Matrix(matrix.values.copyOf()),
            )
        )
    }

    override fun createBlurRenderEffect(
        renderEffect: RenderEffect?,
        radiusX: Float,
        radiusY: Float,
        edgeTreatment: TileMode,
    ): PlatformRenderEffect = DomRenderEffect.Blur(renderEffect, radiusX, radiusY, edgeTreatment)

    override fun createOffsetRenderEffect(
        renderEffect: RenderEffect?,
        offset: Offset,
    ): PlatformRenderEffect = DomRenderEffect.OffsetEffectData(renderEffect, offset)

    override fun createBlurFilter(radius: Float): PlatformBlurFilter = DomBlurFilter(radius)

    override fun setBlurFilter(paint: Paint, blur: PlatformBlurFilter?) {
        if (blur != null) {
            DomDevDiagnostics.warnUnsupportedOnce(
                apiKey = "DomGraphics.BlurMaskFilter",
                message = "Paint blur mask filter is not supported by Luta's DOM/SVG renderer. Use Modifier.blur() (RenderEffect) or Engine.CANVAS."
            )
        }
    }

    override fun createTintColorFilter(color: Color, blendMode: BlendMode): PlatformColorFilter =
        DomColorFilter(tintColor = color, tintBlendMode = blendMode)

    override fun createColorMatrixColorFilter(colorMatrix: ColorMatrix): PlatformColorFilter =
        DomColorFilter(colorMatrix = colorMatrix)

    override fun createLightingColorFilter(multiply: Color, add: Color): PlatformColorFilter =
        DomColorFilter(lightingMultiply = multiply, lightingAdd = add)

    override fun colorMatrixFromFilter(filter: PlatformColorFilter): ColorMatrix =
        (filter as? DomColorFilter)?.colorMatrix ?: ColorMatrix()

    override fun createCornerPathEffect(radius: Float): PathEffect = DomCornerPathEffect(radius)

    override fun createDashPathEffect(intervals: FloatArray, phase: Float): PathEffect =
        DomDashPathEffect(intervals.copyOf(), phase)

    override fun createChainPathEffect(outer: PathEffect, inner: PathEffect): PathEffect =
        DomChainPathEffect(outer, inner)

    override fun createStampedPathEffect(
        shape: Path,
        advance: Float,
        phase: Float,
        style: StampedPathEffectStyle,
    ): PathEffect = object : PathEffect {}

    private fun buildCssStops(colors: List<Color>, colorStops: List<Float>?): String =
        colors.mapIndexed { index, color ->
            val pct = if (colorStops != null && index < colorStops.size) {
                (colorStops[index] * 100f).coerceIn(0f, 100f)
            } else {
                val count = (colors.size - 1).coerceAtLeast(1)
                (index.toFloat() / count) * 100f
            }
            "${color.toCssRgba()} ${pct}%"
        }.joinToString(", ")
}

@OptIn(InternalComposeUiApi::class)
internal object DomSkiaCompatHost : SkiaDomCompatHost {
    override fun createSvgBufferCanvas(): Pair<Element, Canvas> {
        val g = document.createElementNS("http://www.w3.org/2000/svg", "g")
        return g to DomCanvas(svgBuffer = g)
    }

    override fun createSvgImageBitmap(width: Int, height: Int, svgBuffer: Element): ImageBitmap =
        DomImageBitmap(
            width = width,
            height = height,
            config = ImageBitmapConfig.Argb8888,
            hasAlpha = true,
            colorSpace = ColorSpaces.Srgb,
        ).apply {
            this.svgBuffer = svgBuffer
        }

    override fun createRasterImageBitmap(
        width: Int,
        height: Int,
        sourceUrl: String?,
        pixelsArgb: IntArray?,
    ): ImageBitmap = DomImageBitmap(
        width = width,
        height = height,
        config = ImageBitmapConfig.Argb8888,
        hasAlpha = true,
        colorSpace = ColorSpaces.Srgb,
        sourceUrl = sourceUrl,
        pixelsArgb = pixelsArgb,
    )
}
