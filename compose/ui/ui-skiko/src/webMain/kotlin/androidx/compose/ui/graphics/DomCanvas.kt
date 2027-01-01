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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.browser.document
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLImageElement
import org.w3c.dom.svg.SVGElement
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin

private const val SVG_NS = "http://www.w3.org/2000/svg"

fun Color.toCssRgba(): String {
    val r = (red * 255).toInt().coerceIn(0, 255)
    val g = (green * 255).toInt().coerceIn(0, 255)
    val b = (blue * 255).toInt().coerceIn(0, 255)
    return "rgba($r, $g, $b, $alpha)"
}

private var globalClipIdCounter = 0

data class XorDstOverCircle(
    val cx: Float,
    val cy: Float,
    val radius: Float,
    val colorCss: String
)

data class DomTextPaintStyle(
    val colorCss: String?,
    val fontFamily: String,
    val fontSizePx: Float,
    val fontWeight: String,
    val fontStyle: String,
    val lineHeightPx: Float,
    val letterSpacingCss: String,
    val textAlignCss: String
)

@OptIn(InternalComposeUiApi::class)
class DomCanvas(
    val hostElement: HTMLElement? = null,
    val svgBuffer: Element? = null,
) : Canvas {
    override val drawsChildren: Boolean get() = false
    @Suppress("DEPRECATION")
    val nativeCanvas: org.jetbrains.skia.Canvas = org.jetbrains.skia.Canvas(this)
    var suppressEditableText: Boolean = false
    var suppressEditableShapes: Boolean = false
    var capturedEditableTextStyle: DomTextPaintStyle? = null
    var appliedBorderWidthPx: Float = 0f

    private data class XorCircleRecord(val cx: Float, val cy: Float, val radius: Float)
    private val xorCircles = mutableListOf<XorCircleRecord>()
    val xorDstOverCircles = mutableListOf<XorDstOverCircle>()

    private var currentTx = 0f
    private var currentTy = 0f
    val translationX: Float get() = currentTx
    val translationY: Float get() = currentTy

    private var defsElement: Element? = null

    private sealed class PendingSvgOp {
        var materialized: Element? = null
        class Clip(
            val outline: Outline?,
            val size: IntSize,
            val tx: Float,
            val ty: Float,
            val enforcedByHostCss: Boolean = false,
        ) : PendingSvgOp()
        class Transform(val transformCss: String) : PendingSvgOp()
        class Opacity(val alpha: Float, val tx: Float, val ty: Float) : PendingSvgOp()
        class DifferenceMask(
            val pathData: String,
            val tx: Float,
            val ty: Float,
            val evenOdd: Boolean = false,
        ) : PendingSvgOp()
    }
    private val pendingSvgOps = mutableListOf<PendingSvgOp>()

    private fun hasNonHostSvgOps(): Boolean {
        for (i in 0 until pendingSvgOps.size) {
            val op = pendingSvgOps[i]
            if (op !is PendingSvgOp.Clip || !op.enforcedByHostCss) return true
        }
        return false
    }

    private data class CanvasState(
        val tx: Float,
        val ty: Float,
        val pendingOpCount: Int,
    )
    private val stateStack = mutableListOf<CanvasState>()

    private fun hasTarget(): Boolean = hostElement != null || svgBuffer != null

    override fun save() {
        stateStack.add(CanvasState(currentTx, currentTy, pendingSvgOps.size))
    }

    override fun restore() {
        if (stateStack.isNotEmpty()) {
            val state = stateStack.removeAt(stateStack.lastIndex)
            currentTx = state.tx
            currentTy = state.ty
            while (pendingSvgOps.size > state.pendingOpCount) {
                pendingSvgOps.removeAt(pendingSvgOps.lastIndex)
            }
        } else {
            currentTx = 0f
            currentTy = 0f
            pendingSvgOps.clear()
        }
    }

    override fun saveLayer(bounds: Rect, paint: Paint) {
        save()
        if (paint.blendMode != BlendMode.SrcOver) {
            DomDevDiagnostics.warnUnsupportedOnce(
                apiKey = "DomCanvas.saveLayer.BlendMode.${paint.blendMode}",
                message = "Canvas.saveLayer with BlendMode.${paint.blendMode} is not natively composited by Luta's DOM/SVG renderer. Use HtmlElementView (<canvas>) or Engine.CANVAS."
            )
        }
        if (paint.colorFilter != null) {
            DomDevDiagnostics.warnUnsupportedOnce(
                apiKey = "DomCanvas.saveLayer.ColorFilter",
                message = "Canvas.saveLayer with ColorFilter is not natively composited by Luta's DOM/SVG renderer. Apply ColorFilter on the inner draw call or use Engine.CANVAS."
            )
        }
        if (hasTarget() && paint.alpha < 1f) {
            val tx = currentTx
            val ty = currentTy
            if (tx != 0f || ty != 0f) {
                currentTx = 0f
                currentTy = 0f
            }
            pendingSvgOps.add(PendingSvgOp.Opacity(paint.alpha, tx, ty))
        }
    }

    override fun translate(dx: Float, dy: Float) {
        currentTx += dx
        currentTy += dy
    }

    private fun pushTransformGroup(op: String) {
        if (!hasTarget()) return
        val transformValue = if (currentTx != 0f || currentTy != 0f) {
            val prefix = "translate($currentTx, $currentTy) "
            currentTx = 0f
            currentTy = 0f
            prefix + op
        } else {
            op
        }
        pendingSvgOps.add(PendingSvgOp.Transform(transformValue))
    }

    override fun scale(sx: Float, sy: Float) {
        if (sx == 1f && sy == 1f) return
        pushTransformGroup("scale($sx, $sy)")
    }

    override fun rotate(degrees: Float) {
        if (degrees == 0f) return
        pushTransformGroup("rotate($degrees)")
    }

    override fun skew(sx: Float, sy: Float) {
        if (sx == 0f && sy == 0f) return
        val degX = atan(sx.toDouble()) * 180.0 / PI
        val degY = atan(sy.toDouble()) * 180.0 / PI
        pushTransformGroup("skewX($degX) skewY($degY)")
    }

    override fun concat(matrix: Matrix) {
        val v = matrix.values
        val a = v[0]
        val b = v[1]
        val c = v[4]
        val d = v[5]
        val e = v[12]
        val f = v[13]
        if (a == 1f && b == 0f && c == 0f && d == 1f) {
            if (e != 0f || f != 0f) {
                translate(e, f)
            }
            return
        }
        pushTransformGroup("matrix($a $b $c $d $e $f)")
    }

    fun pushLayerClipOutline(outline: Outline?, size: IntSize, enforcedByHostCss: Boolean = false) {
        if (!hasTarget()) return
        pendingSvgOps.add(PendingSvgOp.Clip(outline, size, currentTx, currentTy, enforcedByHostCss))
    }

    private fun materializeSvgOp(svgRoot: Element, parent: Element, op: PendingSvgOp): Element {
        return when (op) {
            is PendingSvgOp.Opacity -> {
                val g = document.createElementNS(SVG_NS, "g")
                g.setAttribute("opacity", op.alpha.toString())
                if (op.tx != 0f || op.ty != 0f) {
                    g.setAttribute("transform", "translate(${op.tx}, ${op.ty})")
                }
                parent.appendChild(g)
                g
            }
            is PendingSvgOp.Transform -> appendSvgTransformGroupJs(parent, op.transformCss)
            is PendingSvgOp.Clip -> {
                val defs = getOrCreateDefs(svgRoot)
                val clipId = "luta-clip-${++globalClipIdCounter}"
                val clipPath = document.createElementNS(SVG_NS, "clipPath")
                clipPath.setAttribute("id", clipId)
                val tx = op.tx
                val ty = op.ty

                when (val outline = op.outline) {
                    is Outline.Rounded -> {
                        val rr = outline.roundRect
                        val isUniform = rr.topLeftCornerRadius.x == rr.topRightCornerRadius.x &&
                            rr.topLeftCornerRadius.x == rr.bottomRightCornerRadius.x &&
                            rr.topLeftCornerRadius.x == rr.bottomLeftCornerRadius.x &&
                            rr.topLeftCornerRadius.x == rr.topLeftCornerRadius.y
                        if (isUniform) {
                            val rect = document.createElementNS(SVG_NS, "rect")
                            rect.setAttribute("x", (rr.left + tx).toString())
                            rect.setAttribute("y", (rr.top + ty).toString())
                            rect.setAttribute("width", rr.width.toString())
                            rect.setAttribute("height", rr.height.toString())
                            rect.setAttribute("rx", rr.topLeftCornerRadius.x.toString())
                            rect.setAttribute("ry", rr.topLeftCornerRadius.y.toString())
                            clipPath.appendChild(rect)
                        } else {
                            val domPath = DomPath().apply { addRoundRect(rr) }
                            val path = document.createElementNS(SVG_NS, "path")
                            path.setAttribute("d", domPath.toSvgPathData())
                            if (tx != 0f || ty != 0f) {
                                path.setAttribute("transform", "translate($tx, $ty)")
                            }
                            clipPath.appendChild(path)
                        }
                    }
                    is Outline.Rectangle -> {
                        val rect = document.createElementNS(SVG_NS, "rect")
                        rect.setAttribute("x", (outline.rect.left + tx).toString())
                        rect.setAttribute("y", (outline.rect.top + ty).toString())
                        rect.setAttribute("width", outline.rect.width.toString())
                        rect.setAttribute("height", outline.rect.height.toString())
                        clipPath.appendChild(rect)
                    }
                    is Outline.Generic -> {
                        val domPath = outline.path as? DomPath
                        if (domPath != null) {
                            val path = document.createElementNS(SVG_NS, "path")
                            path.setAttribute("d", domPath.toSvgPathData())
                            if (tx != 0f || ty != 0f) {
                                path.setAttribute("transform", "translate($tx, $ty)")
                            }
                            clipPath.appendChild(path)
                        }
                    }
                    else -> {
                        val rect = document.createElementNS(SVG_NS, "rect")
                        rect.setAttribute("x", tx.toString())
                        rect.setAttribute("y", ty.toString())
                        rect.setAttribute("width", op.size.width.toString())
                        rect.setAttribute("height", op.size.height.toString())
                        clipPath.appendChild(rect)
                    }
                }
                defs.appendChild(clipPath)

                val g = document.createElementNS(SVG_NS, "g")
                g.setAttribute("clip-path", "url(#$clipId)")
                parent.appendChild(g)
                g
            }
            is PendingSvgOp.DifferenceMask -> {
                val defs = getOrCreateDefs(svgRoot)
                val maskId = "luta-mask-${++globalClipIdCounter}"
                val maskEl = document.createElementNS(SVG_NS, "mask")
                maskEl.setAttribute("id", maskId)
                val bg = document.createElementNS(SVG_NS, "rect")
                bg.setAttribute("x", "-10000")
                bg.setAttribute("y", "-10000")
                bg.setAttribute("width", "20000")
                bg.setAttribute("height", "20000")
                bg.setAttribute("fill", "white")
                maskEl.appendChild(bg)
                val hole = document.createElementNS(SVG_NS, "path")
                hole.setAttribute("d", op.pathData)
                hole.setAttribute("fill", "black")
                if (op.evenOdd) {
                    hole.setAttribute("fill-rule", "evenodd")
                }
                if (op.tx != 0f || op.ty != 0f) {
                    hole.setAttribute("transform", "translate(${op.tx}, ${op.ty})")
                }
                maskEl.appendChild(hole)
                defs.appendChild(maskEl)
                val g = document.createElementNS(SVG_NS, "g")
                g.setAttribute("mask", "url(#$maskId)")
                parent.appendChild(g)
                g
            }
        }
    }

    override fun clipRect(left: Float, top: Float, right: Float, bottom: Float, clipOp: ClipOp) {
        if (!hasTarget()) return
        if (clipOp == ClipOp.Difference) {
            val w = (right - left).coerceAtLeast(0f)
            val h = (bottom - top).coerceAtLeast(0f)
            if (w > 0f && h > 0f) {
                val d = "M $left $top H $right V $bottom H $left Z"
                pendingSvgOps.add(PendingSvgOp.DifferenceMask(d, currentTx, currentTy))
            }
        } else {
            pushLayerClipOutline(
                Outline.Rectangle(Rect(left, top, right, bottom)),
                IntSize((right - left).toInt().coerceAtLeast(0), (bottom - top).toInt().coerceAtLeast(0))
            )
        }
    }

    override fun clipPath(path: Path, clipOp: ClipOp) {
        if (!hasTarget()) return
        if (clipOp == ClipOp.Difference) {
            val domPath = path as? DomPath ?: return
            val d = domPath.toSvgPathData()
            if (d.isNotBlank()) {
                pendingSvgOps.add(
                    PendingSvgOp.DifferenceMask(
                        pathData = d,
                        tx = currentTx,
                        ty = currentTy,
                        evenOdd = domPath.fillType == PathFillType.EvenOdd,
                    )
                )
            }
        } else {
            pushLayerClipOutline(Outline.Generic(path), IntSize.Zero)
        }
    }

    private fun targetContainer(): Element {
        val svgRoot = svgBuffer ?: getOrCreateSvg(hostElement ?: return document.createElement("div"))
        var container: Element = svgRoot
        for (i in 0 until pendingSvgOps.size) {
            val op = pendingSvgOps[i]
            val existing = op.materialized
            if (existing != null) {
                container = existing
            } else {
                val created = materializeSvgOp(svgRoot, container, op)
                op.materialized = created
                container = created
            }
        }
        return container
    }

    private fun applyFullElementShaderGradient(host: HTMLElement, shaderGradient: String) {
        val existingImage = host.style.backgroundImage.trim()
        host.style.backgroundImage = if (existingImage.isNotEmpty() && existingImage != "none") {
            "$shaderGradient, $existingImage"
        } else {
            shaderGradient
        }
        host.setAttribute("data-luta-gradient", "true")
    }

    private fun applyFullElementSolidFill(host: HTMLElement, color: Color) {
        val css = color.toCssRgba()
        val existingImage = host.style.backgroundImage.trim()
        val existingBg = host.style.backgroundColor.trim()
        val hasExistingSolid = existingBg.isNotEmpty() &&
            existingBg != "transparent" &&
            existingBg != "rgba(0, 0, 0, 0)"
        if (color.alpha >= 0.999f) {
            if (existingImage.isNotEmpty() && existingImage != "none") {
                host.style.backgroundImage = ""
                host.removeAttribute("data-luta-gradient")
            }
            host.style.backgroundColor = css
        } else if (existingImage.isNotEmpty() && existingImage != "none") {
            host.style.backgroundImage = "linear-gradient($css, $css), $existingImage"
        } else if (hasExistingSolid) {
            host.style.backgroundImage = "linear-gradient($css, $css)"
        } else {
            host.style.backgroundColor = css
        }
    }

    private fun getOrCreateDefs(svg: Element): Element {
        val existing = defsElement ?: svg.querySelector(":scope > defs")
        if (existing != null) {
            defsElement = existing
            return existing
        }
        val defs = document.createElementNS(SVG_NS, "defs")
        svg.insertBefore(defs, svg.firstChild)
        defsElement = defs
        return defs
    }

    private fun findDashEffect(effect: PathEffect?): DomDashPathEffect? = when (effect) {
        is DomDashPathEffect -> effect
        is DomChainPathEffect -> findDashEffect(effect.outer) ?: findDashEffect(effect.inner)
        else -> null
    }

    private fun createColorFilterId(colorFilter: ColorFilter?, includeTintMatrix: Boolean = false): String? {
        val nf = colorFilter?.domColorFilter ?: return null
        val matrixValues: String? = when {
            nf.colorMatrix != null -> {
                val m = nf.colorMatrix.values
                if (m.size < 20) null else buildString {
                    for (row in 0 until 4) {
                        val base = row * 5
                        if (row > 0) append(' ')
                        append(m[base]).append(' ')
                        append(m[base + 1]).append(' ')
                        append(m[base + 2]).append(' ')
                        append(m[base + 3]).append(' ')
                        append(m[base + 4] / 255f)
                    }
                }
            }
            nf.lightingMultiply != Color.Unspecified || nf.lightingAdd != Color.Unspecified -> {
                val mul = if (nf.lightingMultiply != Color.Unspecified) nf.lightingMultiply else Color.White
                val add = if (nf.lightingAdd != Color.Unspecified) nf.lightingAdd else Color.Transparent
                "${mul.red} 0 0 0 ${add.red} " +
                    "0 ${mul.green} 0 0 ${add.green} " +
                    "0 0 ${mul.blue} 0 ${add.blue} " +
                    "0 0 0 1 0"
            }
            includeTintMatrix && nf.tintColor != Color.Unspecified -> {
                val c = nf.tintColor
                when (nf.tintBlendMode) {
                    BlendMode.Modulate ->
                        "${c.red} 0 0 0 0 0 ${c.green} 0 0 0 0 0 ${c.blue} 0 0 0 0 0 ${c.alpha} 0"
                    else ->
                        // SrcIn / SrcAtop approximation: preserve source alpha, replace RGB with tint color
                        "0 0 0 0 ${c.red} 0 0 0 0 ${c.green} 0 0 0 0 ${c.blue} 0 0 0 ${c.alpha} 0"
                }
            }
            else -> null
        }
        if (matrixValues == null) return null
        val svgRoot = svgBuffer ?: hostElement?.let { getOrCreateSvg(it) } ?: return null
        val defs = getOrCreateDefs(svgRoot)
        val filterId = "luta-cf-${++globalClipIdCounter}"
        val filterEl = document.createElementNS(SVG_NS, "filter")
        filterEl.setAttribute("id", filterId)
        filterEl.setAttribute("color-interpolation-filters", "sRGB")
        val fe = document.createElementNS(SVG_NS, "feColorMatrix")
        fe.setAttribute("type", "matrix")
        fe.setAttribute("values", matrixValues)
        filterEl.appendChild(fe)
        defs.appendChild(filterEl)
        return filterId
    }

    private fun resolveSvgPaintValue(paint: Paint): String {
        val spec = paint.shader?.domShader?.gradientSpec
        if (spec != null && spec.colors.isNotEmpty()) {
            val svgRoot = svgBuffer ?: hostElement?.let { getOrCreateSvg(it) }
            if (svgRoot != null) {
                val defs = getOrCreateDefs(svgRoot)
                val gradId = "luta-grad-${++globalClipIdCounter}"
                val gradEl = when (spec.kind) {
                    DomShaderKind.RADIAL -> document.createElementNS(SVG_NS, "radialGradient").apply {
                        setAttribute("id", gradId)
                        setAttribute("gradientUnits", "userSpaceOnUse")
                        setAttribute("cx", spec.x1.toString())
                        setAttribute("cy", spec.y1.toString())
                        setAttribute("r", spec.radius.coerceAtLeast(0.001f).toString())
                    }
                    else -> document.createElementNS(SVG_NS, "linearGradient").apply {
                        setAttribute("id", gradId)
                        setAttribute("gradientUnits", "userSpaceOnUse")
                        setAttribute("x1", spec.x1.toString())
                        setAttribute("y1", spec.y1.toString())
                        setAttribute("x2", spec.x2.toString())
                        setAttribute("y2", spec.y2.toString())
                    }
                }
                val spread = when (spec.tileMode) {
                    TileMode.Repeated -> "repeat"
                    TileMode.Mirror -> "reflect"
                    else -> "pad"
                }
                gradEl.setAttribute("spreadMethod", spread)
                val paintAlpha = paint.alpha.coerceIn(0f, 1f)
                val count = (spec.colors.size - 1).coerceAtLeast(1)
                for (idx in spec.colors.indices) {
                    val c = spec.colors[idx]
                    val offset = if (spec.colorStops != null && idx < spec.colorStops.size) {
                        spec.colorStops[idx].coerceIn(0f, 1f)
                    } else {
                        idx.toFloat() / count
                    }
                    val stop = document.createElementNS(SVG_NS, "stop")
                    stop.setAttribute("offset", "${offset * 100f}%")
                    val r = (c.red * 255).toInt().coerceIn(0, 255)
                    val g = (c.green * 255).toInt().coerceIn(0, 255)
                    val b = (c.blue * 255).toInt().coerceIn(0, 255)
                    stop.setAttribute("stop-color", "rgb($r, $g, $b)")
                    stop.setAttribute("stop-opacity", (c.alpha * paintAlpha).coerceIn(0f, 1f).toString())
                    gradEl.appendChild(stop)
                }
                defs.appendChild(gradEl)
                return "url(#$gradId)"
            }
        }
        return paint.color.toCssRgba()
    }

    private fun applyStrokeAttrs(el: Element, paint: Paint) {
        el.setAttribute("fill", "none")
        el.setAttribute("stroke", resolveSvgPaintValue(paint))
        val sw = if (paint.strokeWidth > 0f) paint.strokeWidth else 1f
        el.setAttribute("stroke-width", sw.toString())
        val cap = when (paint.strokeCap) {
            StrokeCap.Round -> "round"
            StrokeCap.Square -> "square"
            else -> "butt"
        }
        el.setAttribute("stroke-linecap", cap)
        val join = when (paint.strokeJoin) {
            StrokeJoin.Round -> "round"
            StrokeJoin.Bevel -> "bevel"
            else -> "miter"
        }
        el.setAttribute("stroke-linejoin", join)
        if (paint.strokeMiterLimit > 0f && paint.strokeMiterLimit != 4f) {
            el.setAttribute("stroke-miterlimit", paint.strokeMiterLimit.toString())
        }
        val dash = findDashEffect(paint.pathEffect)
        if (dash != null && dash.intervals.isNotEmpty()) {
            el.setAttribute("stroke-dasharray", dash.intervals.joinToString(" "))
            if (dash.phase != 0f) {
                el.setAttribute("stroke-dashoffset", dash.phase.toString())
            }
        }
        createColorFilterId(paint.colorFilter)?.let { fid ->
            el.setAttribute("filter", "url(#$fid)")
        }
    }

    override fun drawLine(p1: Offset, p2: Offset, paint: Paint) {
        if (!hasTarget()) return
        if (suppressEditableText) return
        if (paint.blendMode == BlendMode.Clear) return
        val x1 = p1.x + currentTx
        val y1 = p1.y + currentTy
        val x2 = p2.x + currentTx
        val y2 = p2.y + currentTy
        if (paint.pathEffect == null && paint.colorFilter == null && (paint.strokeMiterLimit <= 0f || paint.strokeMiterLimit == 4f)) {
            val stroke = resolveSvgPaintValue(paint)
            val sw = if (paint.strokeWidth > 0f) paint.strokeWidth else 1f
            val cap = when (paint.strokeCap) {
                StrokeCap.Round -> "round"
                StrokeCap.Square -> "square"
                else -> "butt"
            }
            appendSvgLineFastJs(targetContainer(), x1.toDouble(), y1.toDouble(), x2.toDouble(), y2.toDouble(), stroke, sw.toDouble(), cap)
            return
        }
        val line = document.createElementNS(SVG_NS, "line")
        line.setAttribute("x1", x1.toString())
        line.setAttribute("y1", y1.toString())
        line.setAttribute("x2", x2.toString())
        line.setAttribute("y2", y2.toString())
        applyStrokeAttrs(line, paint)
        targetContainer().appendChild(line)
    }

    override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        if (!hasTarget()) return
        if (paint.blendMode == BlendMode.Clear) {
            if (svgBuffer != null) {
                svgBuffer.innerHTML = ""
                for (i in 0 until pendingSvgOps.size) {
                    pendingSvgOps[i].materialized = null
                }
                defsElement = null
            }
            return
        }
        if (paint.shader == null && paint.color != Color.Unspecified && paint.style != PaintingStyle.Stroke && paint.color.alpha <= 0.001f) {
            return
        }
        val host = hostElement
        if (host == null) {
            if (suppressEditableShapes) return
            val w = right - left
            val h = bottom - top
            if (w <= 0f || h <= 0f) return
            val rect = document.createElementNS(SVG_NS, "rect")
            rect.setAttribute("x", (left + currentTx).toString())
            rect.setAttribute("y", (top + currentTy).toString())
            rect.setAttribute("width", w.toString())
            rect.setAttribute("height", h.toString())
            if (paint.style == PaintingStyle.Stroke) {
                applyStrokeAttrs(rect, paint)
            } else {
                rect.setAttribute("fill", paint.color.toCssRgba())
                rect.setAttribute("stroke", "none")
            }
            targetContainer().appendChild(rect)
            return
        }

        val hostW = host.style.width.removeSuffix("px").toDoubleOrNull() ?: host.clientWidth.toDouble()
        val hostH = host.style.height.removeSuffix("px").toDoubleOrNull() ?: host.clientHeight.toDouble()
        val isCheckbox = host.getAttribute("role") == "checkbox" || host.hasAttribute("data-luta-checked")
        val maxInset = if (paint.style == PaintingStyle.Stroke && paint.strokeWidth > 0f) {
            paint.strokeWidth + 0.5f
        } else {
            0.5f
        }
        val isFullElement = (!hasNonHostSvgOps() && !isCheckbox && currentTx == 0f && currentTy == 0f && left <= maxInset && top <= maxInset && (hostW <= 0.0 || right >= (hostW - maxInset - 1.5).toFloat()) && (hostH <= 0.0 || bottom >= (hostH - maxInset - 1.5).toFloat()))
        val shaderGradient = paint.shader?.domShader?.cssGradient
        if (shaderGradient != null && !hasNonHostSvgOps()) {
            if (isFullElement) {
                applyFullElementShaderGradient(host, shaderGradient)
            } else {
                val gradDiv = (document.createElement("div") as HTMLElement).also {
                    it.setAttribute("data-luta-gradient", "true")
                    it.style.position = "absolute"
                    it.style.setProperty("pointer-events", "none")
                    insertBeforeChildNodes(host, it)
                }
                gradDiv.style.left = "${left + currentTx}px"
                gradDiv.style.top = "${top + currentTy}px"
                gradDiv.style.width = "${right - left}px"
                gradDiv.style.height = "${bottom - top}px"
                gradDiv.style.background = shaderGradient
            }
            return
        }
        if (!isFullElement) {
            if (suppressEditableShapes) return
            val w = right - left
            val h = bottom - top
            if (w <= 0f || h <= 0f) return
            val rect = document.createElementNS(SVG_NS, "rect")
            rect.setAttribute("x", (left + currentTx).toString())
            rect.setAttribute("y", (top + currentTy).toString())
            rect.setAttribute("width", w.toString())
            rect.setAttribute("height", h.toString())
            if (paint.style == PaintingStyle.Stroke) {
                applyStrokeAttrs(rect, paint)
            } else {
                rect.setAttribute("fill", resolveSvgPaintValue(paint))
                rect.setAttribute("stroke", "none")
            }
            targetContainer().appendChild(rect)
            return
        }
        if (paint.color != Color.Unspecified) {
            if (paint.style == PaintingStyle.Stroke) {
                val strokeW = if (paint.strokeWidth > 0f) paint.strokeWidth else 1f
                host.style.border = "${strokeW}px solid ${paint.color.toCssRgba()}"
                appliedBorderWidthPx = strokeW
            } else {
                applyFullElementSolidFill(host, paint.color)
            }
        }
    }

    override fun drawRoundRect(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radiusX: Float,
        radiusY: Float,
        paint: Paint,
    ) {
        if (!hasTarget()) return
        if (paint.blendMode == BlendMode.Clear) return
        if (paint.shader == null && paint.color != Color.Unspecified && paint.style != PaintingStyle.Stroke && paint.color.alpha <= 0.001f) {
            return
        }
        val host = hostElement
        if (host == null) {
            if (suppressEditableShapes) return
            val w = right - left
            val h = bottom - top
            if (w <= 0f || h <= 0f) return
            val rect = document.createElementNS(SVG_NS, "rect")
            rect.setAttribute("x", (left + currentTx).toString())
            rect.setAttribute("y", (top + currentTy).toString())
            rect.setAttribute("width", w.toString())
            rect.setAttribute("height", h.toString())
            rect.setAttribute("rx", radiusX.coerceAtLeast(0f).toString())
            rect.setAttribute("ry", radiusY.coerceAtLeast(0f).toString())
            if (paint.style == PaintingStyle.Stroke) {
                applyStrokeAttrs(rect, paint)
            } else {
                rect.setAttribute("fill", paint.color.toCssRgba())
                rect.setAttribute("stroke", "none")
            }
            targetContainer().appendChild(rect)
            return
        }

        val hostW = host.style.width.removeSuffix("px").toDoubleOrNull() ?: host.clientWidth.toDouble()
        val hostH = host.style.height.removeSuffix("px").toDoubleOrNull() ?: host.clientHeight.toDouble()
        val isCheckbox = host.getAttribute("role") == "checkbox" || host.hasAttribute("data-luta-checked")
        val maxInset = if (paint.style == PaintingStyle.Stroke && paint.strokeWidth > 0f) {
            paint.strokeWidth + 0.5f
        } else {
            0.5f
        }
        val isFullElement = (!hasNonHostSvgOps() && !isCheckbox && currentTx == 0f && currentTy == 0f && left <= maxInset && top <= maxInset && (hostW <= 0.0 || right >= (hostW - maxInset - 1.5).toFloat()) && (hostH <= 0.0 || bottom >= (hostH - maxInset - 1.5).toFloat()))
        val shaderGradient = paint.shader?.domShader?.cssGradient
        if (shaderGradient != null && !hasNonHostSvgOps()) {
            if (isFullElement) {
                applyFullElementShaderGradient(host, shaderGradient)
                host.style.borderRadius = "${radiusX}px"
                host.style.setProperty("overflow", "clip")
            } else {
                val gradDiv = (document.createElement("div") as HTMLElement).also {
                    it.setAttribute("data-luta-gradient", "true")
                    it.style.position = "absolute"
                    it.style.setProperty("pointer-events", "none")
                    insertBeforeChildNodes(host, it)
                }
                gradDiv.style.left = "${left + currentTx}px"
                gradDiv.style.top = "${top + currentTy}px"
                gradDiv.style.width = "${right - left}px"
                gradDiv.style.height = "${bottom - top}px"
                gradDiv.style.borderRadius = "${radiusX}px"
                gradDiv.style.background = shaderGradient
            }
            return
        }
        if (!isFullElement) {
            if (suppressEditableShapes) return
            val w = right - left
            val h = bottom - top
            if (w <= 0f || h <= 0f) return
            val rect = document.createElementNS(SVG_NS, "rect")
            rect.setAttribute("x", (left + currentTx).toString())
            rect.setAttribute("y", (top + currentTy).toString())
            rect.setAttribute("width", w.toString())
            rect.setAttribute("height", h.toString())
            rect.setAttribute("rx", radiusX.coerceAtLeast(0f).toString())
            rect.setAttribute("ry", radiusY.coerceAtLeast(0f).toString())
            if (paint.style == PaintingStyle.Stroke) {
                applyStrokeAttrs(rect, paint)
            } else {
                rect.setAttribute("fill", resolveSvgPaintValue(paint))
                rect.setAttribute("stroke", "none")
            }
            targetContainer().appendChild(rect)
            return
        }
        if (paint.color != Color.Unspecified) {
            if (paint.style == PaintingStyle.Stroke) {
                val strokeW = if (paint.strokeWidth > 0f) paint.strokeWidth else 1f
                host.style.border = "${strokeW}px solid ${paint.color.toCssRgba()}"
                appliedBorderWidthPx = strokeW
            } else {
                applyFullElementSolidFill(host, paint.color)
            }
        }
        host.style.borderRadius = "${radiusX}px"
        host.style.setProperty("overflow", "clip")
    }

    override fun drawOval(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        if (!hasTarget()) return
        if (paint.blendMode == BlendMode.Clear) return
        if (paint.shader == null && paint.color != Color.Unspecified && paint.style != PaintingStyle.Stroke && paint.color.alpha <= 0.001f) {
            return
        }
        val rx = (right - left) / 2f
        val ry = (bottom - top) / 2f
        if (rx <= 0f || ry <= 0f) return
        val ellipse = document.createElementNS(SVG_NS, "ellipse")
        ellipse.setAttribute("cx", ((left + right) / 2f + currentTx).toString())
        ellipse.setAttribute("cy", ((top + bottom) / 2f + currentTy).toString())
        ellipse.setAttribute("rx", rx.toString())
        ellipse.setAttribute("ry", ry.toString())
        if (paint.style == PaintingStyle.Stroke) {
            applyStrokeAttrs(ellipse, paint)
        } else {
            ellipse.setAttribute("fill", resolveSvgPaintValue(paint))
            ellipse.setAttribute("stroke", "none")
        }
        targetContainer().appendChild(ellipse)
    }

    private fun appendShape(container: Element, shape: Element, blendMode: BlendMode) {
        if (blendMode == BlendMode.DstOver) {
            var firstDrawable = container.firstChild
            while (firstDrawable != null && (firstDrawable as? Element)?.tagName?.lowercase() == "defs") {
                firstDrawable = firstDrawable.nextSibling
            }
            if (firstDrawable != null) {
                container.insertBefore(shape, firstDrawable)
                return
            }
        }
        container.appendChild(shape)
    }

    override fun drawCircle(center: Offset, radius: Float, paint: Paint) {
        if (!hasTarget()) return
        if (radius <= 0f || radius.isNaN()) return
        if (paint.blendMode == BlendMode.Clear) return
        if (paint.shader == null && paint.color != Color.Unspecified && paint.style != PaintingStyle.Stroke && paint.color.alpha <= 0.001f) {
            return
        }
        val cx = center.x + currentTx
        val cy = center.y + currentTy
        if (paint.blendMode == BlendMode.Xor) {
            xorCircles.add(XorCircleRecord(cx, cy, radius))
        } else if (paint.blendMode == BlendMode.DstOver && xorCircles.isNotEmpty()) {
            val matched = xorCircles.any {
                abs(it.cx - cx) <= 2f && abs(it.cy - cy) <= 2f && abs(it.radius - radius) <= 2f
            }
            if (matched) {
                xorDstOverCircles.add(XorDstOverCircle(cx, cy, radius, paint.color.toCssRgba()))
            }
        }
        val circle = document.createElementNS(SVG_NS, "circle")
        circle.setAttribute("cx", cx.toString())
        circle.setAttribute("cy", cy.toString())
        circle.setAttribute("r", radius.toString())
        if (paint.style == PaintingStyle.Stroke) {
            applyStrokeAttrs(circle, paint)
        } else {
            circle.setAttribute("fill", resolveSvgPaintValue(paint))
            circle.setAttribute("stroke", "none")
        }
        appendShape(targetContainer(), circle, paint.blendMode)
    }

    override fun drawArc(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        startAngle: Float,
        sweepAngle: Float,
        useCenter: Boolean,
        paint: Paint,
    ) {
        if (!hasTarget()) return
        if (paint.blendMode == BlendMode.Clear) return
        if (paint.shader == null && paint.color != Color.Unspecified && paint.style != PaintingStyle.Stroke && paint.color.alpha <= 0.001f) {
            return
        }
        val rx = (right - left) / 2f
        val ry = (bottom - top) / 2f
        if (rx <= 0f || ry <= 0f || sweepAngle == 0f) return
        val cx = left + rx + currentTx
        val cy = top + ry + currentTy

        if (abs(sweepAngle) >= 360f) {
            val ellipse = document.createElementNS(SVG_NS, "ellipse")
            ellipse.setAttribute("cx", cx.toString())
            ellipse.setAttribute("cy", cy.toString())
            ellipse.setAttribute("rx", rx.toString())
            ellipse.setAttribute("ry", ry.toString())
            if (paint.style == PaintingStyle.Stroke) {
                applyStrokeAttrs(ellipse, paint)
            } else {
                ellipse.setAttribute("fill", resolveSvgPaintValue(paint))
                ellipse.setAttribute("stroke", "none")
            }
            targetContainer().appendChild(ellipse)
            return
        }

        val startRad = startAngle * PI / 180.0
        val endRad = (startAngle + sweepAngle) * PI / 180.0

        val x1 = cx + rx * cos(startRad).toFloat()
        val y1 = cy + ry * sin(startRad).toFloat()
        val x2 = cx + rx * cos(endRad).toFloat()
        val y2 = cy + ry * sin(endRad).toFloat()

        val largeArc = if (abs(sweepAngle) > 180f) 1 else 0
        val sweep = if (sweepAngle > 0f) 1 else 0

        val d = if (useCenter) {
            "M $cx $cy L $x1 $y1 A $rx $ry 0 $largeArc $sweep $x2 $y2 Z"
        } else {
            "M $x1 $y1 A $rx $ry 0 $largeArc $sweep $x2 $y2"
        }

        val pathElement = document.createElementNS(SVG_NS, "path")
        pathElement.setAttribute("d", d)
        if (paint.style == PaintingStyle.Stroke) {
            applyStrokeAttrs(pathElement, paint)
        } else {
            pathElement.setAttribute("fill", resolveSvgPaintValue(paint))
            pathElement.setAttribute("stroke", "none")
            createColorFilterId(paint.colorFilter)?.let { fid ->
                pathElement.setAttribute("filter", "url(#$fid)")
            }
        }
        targetContainer().appendChild(pathElement)
    }

    override fun drawPath(path: Path, paint: Paint) {
        if (!hasTarget()) return
        if (suppressEditableShapes) return
        if (paint.blendMode == BlendMode.Clear) return
        if (paint.shader == null && paint.color != Color.Unspecified && paint.style != PaintingStyle.Stroke && paint.color.alpha <= 0.001f) {
            return
        }
        val domPath = path as? DomPath ?: return
        val d = domPath.toSvgPathData()
        if (d.isBlank()) return
        val pathElement = document.createElementNS(SVG_NS, "path")
        pathElement.setAttribute("d", d)
        if (domPath.fillType == PathFillType.EvenOdd) {
            pathElement.setAttribute("fill-rule", "evenodd")
        }
        if (currentTx != 0f || currentTy != 0f) {
            pathElement.setAttribute("transform", "translate($currentTx, $currentTy)")
        }
        if (paint.style == PaintingStyle.Stroke) {
            applyStrokeAttrs(pathElement, paint)
        } else {
            pathElement.setAttribute("fill", resolveSvgPaintValue(paint))
            pathElement.setAttribute("stroke", "none")
            createColorFilterId(paint.colorFilter)?.let { fid ->
                pathElement.setAttribute("filter", "url(#$fid)")
            }
        }

        var nodeToAppend: Element = pathElement
        if (domPath.intersectClips.isNotEmpty() || domPath.differenceMasks.isNotEmpty()) {
            val svgRoot = svgBuffer ?: getOrCreateSvg(hostElement!!)
            val defs = getOrCreateDefs(svgRoot)
            for (clip in domPath.intersectClips) {
                val clipD = clip.toSvgPathData()
                if (clipD.isBlank()) continue
                val clipId = "luta-clip-${++globalClipIdCounter}"
                val clipPathEl = document.createElementNS(SVG_NS, "clipPath")
                clipPathEl.setAttribute("id", clipId)
                val cp = document.createElementNS(SVG_NS, "path")
                cp.setAttribute("d", clipD)
                if (currentTx != 0f || currentTy != 0f) {
                    cp.setAttribute("transform", "translate($currentTx, $currentTy)")
                }
                clipPathEl.appendChild(cp)
                defs.appendChild(clipPathEl)
                val g = document.createElementNS(SVG_NS, "g")
                g.setAttribute("clip-path", "url(#$clipId)")
                g.appendChild(nodeToAppend)
                nodeToAppend = g
            }
            for (mask in domPath.differenceMasks) {
                val maskD = mask.toSvgPathData()
                if (maskD.isBlank()) continue
                val maskId = "luta-mask-${++globalClipIdCounter}"
                val maskEl = document.createElementNS(SVG_NS, "mask")
                maskEl.setAttribute("id", maskId)
                val bg = document.createElementNS(SVG_NS, "rect")
                bg.setAttribute("x", "-10000")
                bg.setAttribute("y", "-10000")
                bg.setAttribute("width", "20000")
                bg.setAttribute("height", "20000")
                bg.setAttribute("fill", "white")
                maskEl.appendChild(bg)
                val hole = document.createElementNS(SVG_NS, "path")
                hole.setAttribute("d", maskD)
                hole.setAttribute("fill", "black")
                if (currentTx != 0f || currentTy != 0f) {
                    hole.setAttribute("transform", "translate($currentTx, $currentTy)")
                }
                maskEl.appendChild(hole)
                defs.appendChild(maskEl)
                val g = document.createElementNS(SVG_NS, "g")
                g.setAttribute("mask", "url(#$maskId)")
                g.appendChild(nodeToAppend)
                nodeToAppend = g
            }
        }
        appendShape(targetContainer(), nodeToAppend, paint.blendMode)
    }

    override fun drawImage(image: ImageBitmap, topLeftOffset: Offset, paint: Paint) {
        drawImageRect(
            image,
            IntOffset.Zero,
            IntSize(image.width, image.height),
            IntOffset(topLeftOffset.x.toInt(), topLeftOffset.y.toInt()),
            IntSize(image.width, image.height),
            paint
        )
    }

    private fun applyTintToSvgSubtree(el: Element, tintCss: String) {
        val tag = el.tagName.lowercase()
        if (tag == "path" || tag == "rect" || tag == "circle" || tag == "ellipse" ||
            tag == "line" || tag == "polygon" || tag == "polyline"
        ) {
            val fill = el.getAttribute("fill")
            if (fill != null && fill != "none" && fill.isNotEmpty()) {
                el.setAttribute("fill", tintCss)
            }
            val stroke = el.getAttribute("stroke")
            if (stroke != null && stroke != "none" && stroke.isNotEmpty()) {
                el.setAttribute("stroke", tintCss)
            }
        }
        val children = el.children
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child != null) applyTintToSvgSubtree(child, tintCss)
        }
    }

    private fun uniquifyClonedSvgIds(root: Element) {
        val idMap = mutableMapOf<String, String>()
        val suffix = "-c${++globalClipIdCounter}"
        fun collectIds(el: Element) {
            val id = el.getAttribute("id")
            if (!id.isNullOrEmpty()) {
                val newId = "$id$suffix"
                idMap[id] = newId
                el.setAttribute("id", newId)
            }
            val children = el.children
            for (i in 0 until children.length) {
                children.item(i)?.let(::collectIds)
            }
        }
        collectIds(root)
        if (idMap.isEmpty()) return
        val refAttrs = arrayOf("fill", "stroke", "clip-path", "mask", "filter")
        fun rewriteRefs(el: Element) {
            for (attr in refAttrs) {
                val v = el.getAttribute(attr)
                if (v != null && v.startsWith("url(#") && v.endsWith(")")) {
                    val oldId = v.substring(5, v.length - 1)
                    idMap[oldId]?.let { newId ->
                        el.setAttribute(attr, "url(#$newId)")
                    }
                }
            }
            val children = el.children
            for (i in 0 until children.length) {
                children.item(i)?.let(::rewriteRefs)
            }
        }
        rewriteRefs(root)
    }

    override fun drawImageRect(
        image: ImageBitmap,
        srcOffset: IntOffset,
        srcSize: IntSize,
        dstOffset: IntOffset,
        dstSize: IntSize,
        paint: Paint,
    ) {
        if (!hasTarget()) return
        val domImage = image as? DomImageBitmap ?: return

        // Path 1: Vector offscreen SVG buffer (e.g. Compose VectorPainter / DrawCache)
        val cachedSvg = domImage.svgBuffer
        if (cachedSvg != null && cachedSvg.childElementCount > 0) {
            val cloned = cachedSvg.cloneNode(deep = true) as Element
            cloned.removeAttribute("data-luta-bitmap-buf")
            uniquifyClonedSvgIds(cloned)
            val wrapper = document.createElementNS(SVG_NS, "g")
            val tx = dstOffset.x.toFloat() + currentTx
            val ty = dstOffset.y.toFloat() + currentTy
            val sx = if (srcSize.width > 0) dstSize.width.toFloat() / srcSize.width.toFloat() else 1f
            val sy = if (srcSize.height > 0) dstSize.height.toFloat() / srcSize.height.toFloat() else 1f
            val sb = StringBuilder()
            if (tx != 0f || ty != 0f) sb.append("translate($tx, $ty) ")
            if (sx != 1f || sy != 1f) sb.append("scale($sx, $sy) ")
            if (srcOffset.x != 0 || srcOffset.y != 0) sb.append("translate(${-srcOffset.x}, ${-srcOffset.y})")
            val tr = sb.toString().trim()
            if (tr.isNotEmpty()) {
                wrapper.setAttribute("transform", tr)
            }
            if (paint.alpha < 1f) {
                wrapper.setAttribute("opacity", paint.alpha.toString())
            }
            val tint = paint.colorFilter?.domColorFilter?.tintColor ?: Color.Unspecified
            if (tint != Color.Unspecified) {
                applyTintToSvgSubtree(cloned, tint.toCssRgba())
            } else {
                createColorFilterId(paint.colorFilter)?.let { fid ->
                    wrapper.setAttribute("filter", "url(#$fid)")
                }
            }
            wrapper.appendChild(cloned)
            targetContainer().appendChild(wrapper)
            return
        }

        // Path 2: Raster image (decoded PNG/JPEG/WebP/GIF data URL or network URL)
        val url = domImage.sourceUrl ?: return
        val effSrcW = if (srcSize.width > 0) srcSize.width else domImage.width.coerceAtLeast(1)
        val effSrcH = if (srcSize.height > 0) srcSize.height else domImage.height.coerceAtLeast(1)
        val isCroppedSrc = srcOffset.x != 0 || srcOffset.y != 0 ||
            (domImage.width > 0 && effSrcW < domImage.width) ||
            (domImage.height > 0 && effSrcH < domImage.height)
        val dstX = dstOffset.x.toFloat() + currentTx
        val dstY = dstOffset.y.toFloat() + currentTy
        val host = hostElement

        if (hasNonHostSvgOps() || host == null) {
            // Render inside SVG targetContainer() so active clipRect / clipPath / scale / rotate / saveLayer ops apply.
            val container = targetContainer()
            val imgEl = document.createElementNS(SVG_NS, "image")
            imgEl.setAttribute("data-luta-img", "true")
            imgEl.setAttribute("href", url)
            imgEl.setAttribute("preserveAspectRatio", "none")
            val w = if (dstSize.width > 0) dstSize.width.toFloat() else domImage.width.toFloat().coerceAtLeast(1f)
            val h = if (dstSize.height > 0) dstSize.height.toFloat() else domImage.height.toFloat().coerceAtLeast(1f)
            if (isCroppedSrc && domImage.width > 0 && domImage.height > 0) {
                val clipId = "luta-img-clip-${++globalClipIdCounter}"
                val svgRoot = svgBuffer ?: getOrCreateSvg(host ?: return)
                val defs = getOrCreateDefs(svgRoot)
                val cp = document.createElementNS(SVG_NS, "clipPath")
                cp.setAttribute("id", clipId)
                val clipRectEl = document.createElementNS(SVG_NS, "rect")
                clipRectEl.setAttribute("x", dstX.toString())
                clipRectEl.setAttribute("y", dstY.toString())
                clipRectEl.setAttribute("width", w.toString())
                clipRectEl.setAttribute("height", h.toString())
                cp.appendChild(clipRectEl)
                defs.appendChild(cp)

                val sx = w / effSrcW.toFloat()
                val sy = h / effSrcH.toFloat()
                imgEl.setAttribute("x", (dstX - srcOffset.x.toFloat() * sx).toString())
                imgEl.setAttribute("y", (dstY - srcOffset.y.toFloat() * sy).toString())
                imgEl.setAttribute("width", (domImage.width.toFloat() * sx).toString())
                imgEl.setAttribute("height", (domImage.height.toFloat() * sy).toString())
                val g = document.createElementNS(SVG_NS, "g")
                g.setAttribute("clip-path", "url(#$clipId)")
                if (paint.alpha < 1f) g.setAttribute("opacity", paint.alpha.toString())
                createColorFilterId(paint.colorFilter, includeTintMatrix = true)?.let { fid ->
                    g.setAttribute("filter", "url(#$fid)")
                }
                g.appendChild(imgEl)
                container.appendChild(g)
            } else {
                imgEl.setAttribute("x", dstX.toString())
                imgEl.setAttribute("y", dstY.toString())
                imgEl.setAttribute("width", w.toString())
                imgEl.setAttribute("height", h.toString())
                if (paint.alpha < 1f) imgEl.setAttribute("opacity", paint.alpha.toString())
                createColorFilterId(paint.colorFilter, includeTintMatrix = true)?.let { fid ->
                    imgEl.setAttribute("filter", "url(#$fid)")
                }
                container.appendChild(imgEl)
            }
            return
        }

        val imgFilterId = createColorFilterId(paint.colorFilter, includeTintMatrix = true)
        if (isCroppedSrc && domImage.width > 0 && domImage.height > 0 && dstSize.width > 0 && dstSize.height > 0) {
            val sx = dstSize.width.toFloat() / effSrcW.toFloat()
            val sy = dstSize.height.toFloat() / effSrcH.toFloat()
            val clipBox = (document.createElement("div") as HTMLElement).also { box ->
                box.setAttribute("data-luta-img", "true")
                box.style.position = "absolute"
                box.style.left = "${dstX}px"
                box.style.top = "${dstY}px"
                box.style.width = "${dstSize.width}px"
                box.style.height = "${dstSize.height}px"
                box.style.setProperty("overflow", "clip")
                box.style.setProperty("pointer-events", "none")
                if (paint.alpha < 1f) box.style.opacity = paint.alpha.toString()
                if (imgFilterId != null) box.style.setProperty("filter", "url(#$imgFilterId)")
            }
            val img = (document.createElement("img") as HTMLImageElement).also {
                it.style.position = "absolute"
                it.style.left = "${-srcOffset.x.toFloat() * sx}px"
                it.style.top = "${-srcOffset.y.toFloat() * sy}px"
                it.style.width = "${domImage.width.toFloat() * sx}px"
                it.style.height = "${domImage.height.toFloat() * sy}px"
                it.style.objectFit = "fill"
                it.style.setProperty("pointer-events", "none")
                it.draggable = false
                it.src = url
                it.setAttribute("decoding", "sync")
                it.alt = ""
            }
            clipBox.appendChild(img)
            insertBeforeChildNodes(host, clipBox)
            return
        }

        val img = (document.createElement("img") as HTMLImageElement).also {
            it.setAttribute("data-luta-img", "true")
            it.style.position = "absolute"
            it.style.left = "${dstX}px"
            it.style.top = "${dstY}px"
            it.style.width = if (dstSize.width > 0) "${dstSize.width}px" else "100%"
            it.style.height = if (dstSize.height > 0) "${dstSize.height}px" else "100%"
            it.style.objectFit = "fill"
            it.style.setProperty("pointer-events", "none")
            it.draggable = false
            if (paint.alpha < 1f) {
                it.style.opacity = paint.alpha.toString()
            }
            if (imgFilterId != null) {
                it.style.setProperty("filter", "url(#$imgFilterId)")
            }
            it.src = url
            it.setAttribute("decoding", "sync")
            insertBeforeChildNodes(host, it)
        }
        img.alt = ""
    }

    override fun drawPoints(pointMode: PointMode, points: List<Offset>, paint: Paint) {
        if (!hasTarget() || points.isEmpty()) return
        if (paint.blendMode == BlendMode.Clear) return
        val container = targetContainer()
        val sw = if (paint.strokeWidth > 0f) paint.strokeWidth else 1f
        when (pointMode) {
            PointMode.Points -> {
                val colorCss = paint.color.toCssRgba()
                val filterId = createColorFilterId(paint.colorFilter)
                val r = sw / 2f
                val isRound = paint.strokeCap == StrokeCap.Round
                for (pt in points) {
                    val x = pt.x + currentTx
                    val y = pt.y + currentTy
                    val shape = if (isRound) {
                        document.createElementNS(SVG_NS, "circle").apply {
                            setAttribute("cx", x.toString())
                            setAttribute("cy", y.toString())
                            setAttribute("r", r.toString())
                        }
                    } else {
                        document.createElementNS(SVG_NS, "rect").apply {
                            setAttribute("x", (x - r).toString())
                            setAttribute("y", (y - r).toString())
                            setAttribute("width", sw.toString())
                            setAttribute("height", sw.toString())
                        }
                    }
                    shape.setAttribute("fill", colorCss)
                    shape.setAttribute("stroke", "none")
                    if (filterId != null) shape.setAttribute("filter", "url(#$filterId)")
                    container.appendChild(shape)
                }
            }
            PointMode.Lines -> {
                var i = 0
                while (i + 1 < points.size) {
                    drawLine(points[i], points[i + 1], paint)
                    i += 2
                }
            }
            PointMode.Polygon -> {
                if (points.size < 2) return
                val poly = document.createElementNS(SVG_NS, "polyline")
                val sb = StringBuilder()
                for (idx in points.indices) {
                    if (idx > 0) sb.append(' ')
                    sb.append(points[idx].x + currentTx).append(',').append(points[idx].y + currentTy)
                }
                poly.setAttribute("points", sb.toString())
                applyStrokeAttrs(poly, paint)
                container.appendChild(poly)
            }
        }
    }

    override fun drawRawPoints(pointMode: PointMode, points: FloatArray, paint: Paint) {
        if (!hasTarget() || points.size < 2) return
        val count = points.size / 2
        val list = ArrayList<Offset>(count)
        for (i in 0 until count) {
            list.add(Offset(points[i * 2], points[i * 2 + 1]))
        }
        drawPoints(pointMode, list, paint)
    }

    override fun drawVertices(vertices: Vertices, blendMode: BlendMode, paint: Paint) {
        DomDevDiagnostics.warnUnsupportedOnce(
            apiKey = "Canvas.drawVertices",
            message = "Vertex mesh drawing is not supported by the DOM/SVG renderer. Use HtmlElementView (<canvas>/WebGL) or Engine.CANVAS."
        )
    }
    override fun enableZ() {}
    override fun disableZ() {}

    private fun insertBeforeChildNodes(host: HTMLElement, decoration: Element) {
        var scan = host.firstChild
        while (scan != null) {
            val isChildNode = (scan as? HTMLElement)?.let {
                it.hasAttribute("data-luta-node") ||
                    it.hasAttribute("data-luta-shadow-for") ||
                    it.hasAttribute("data-luta-interop")
            } == true
            if (isChildNode) {
                host.insertBefore(decoration, scan)
                return
            }
            scan = scan.nextSibling
        }
        host.appendChild(decoration)
    }

    private fun getOrCreateSvg(host: HTMLElement): Element {
        val existing = host.querySelector(":scope > svg[data-luta-svg]")
        if (existing != null) {
            return existing
        }
        return (document.createElementNS(SVG_NS, "svg") as SVGElement).also {
            it.setAttribute("data-luta-svg", "true")
            it.style.position = "absolute"
            it.style.left = "0px"
            it.style.top = "0px"
            it.style.width = "100%"
            it.style.height = "100%"
            it.style.setProperty("pointer-events", "none")
            it.style.setProperty("overflow", "visible")
            insertBeforeChildNodes(host, it)
        }
    }
}

@Suppress("OPT_IN_USAGE")
private fun appendSvgTransformGroupJs(parent: Element, transformCss: String): Element = js(
    """(function() {
        var g = document.createElementNS('http://www.w3.org/2000/svg', 'g');
        g.setAttribute('transform', transformCss);
        parent.appendChild(g);
        return g;
    })()"""
)

@Suppress("OPT_IN_USAGE")
private fun appendSvgLineFastJs(
    parent: Element,
    x1: Double,
    y1: Double,
    x2: Double,
    y2: Double,
    stroke: String,
    strokeWidth: Double,
    lineCap: String,
): Unit = js(
    """{
        var l = document.createElementNS('http://www.w3.org/2000/svg', 'line');
        l.setAttribute('x1', String(x1));
        l.setAttribute('y1', String(y1));
        l.setAttribute('x2', String(x2));
        l.setAttribute('y2', String(y2));
        l.setAttribute('fill', 'none');
        l.setAttribute('stroke', stroke);
        l.setAttribute('stroke-width', String(strokeWidth));
        l.setAttribute('stroke-linecap', lineCap);
        parent.appendChild(l);
    }"""
)
