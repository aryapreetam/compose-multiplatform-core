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

class DomCanvas(
    val hostElement: HTMLElement? = null,
    val svgBuffer: Element? = null,
) : Canvas {
    override val drawsChildren: Boolean get() = false
    val nativeCanvas = NativeCanvas(hostElement)

    private data class XorCircleRecord(val cx: Float, val cy: Float, val radius: Float)
    private val xorCircles = mutableListOf<XorCircleRecord>()
    val xorDstOverCircles = mutableListOf<XorDstOverCircle>()

    private var currentTx = 0f
    private var currentTy = 0f
    val translationX: Float get() = currentTx
    val translationY: Float get() = currentTy

    private var defsElement: Element? = null
    private var currentContainer: Element? = null

    private data class CanvasState(
        val tx: Float,
        val ty: Float,
        val container: Element?
    )
    private val stateStack = mutableListOf<CanvasState>()

    private fun hasTarget(): Boolean = hostElement != null || svgBuffer != null

    override fun save() {
        stateStack.add(CanvasState(currentTx, currentTy, currentContainer))
    }

    override fun restore() {
        if (stateStack.isNotEmpty()) {
            val state = stateStack.removeAt(stateStack.lastIndex)
            currentTx = state.tx
            currentTy = state.ty
            currentContainer = state.container
        } else {
            currentTx = 0f
            currentTy = 0f
            currentContainer = null
        }
    }

    override fun saveLayer(bounds: Rect, paint: Paint) {
        save()
        if (hasTarget() && paint.alpha < 1f) {
            val g = document.createElementNS(SVG_NS, "g")
            g.setAttribute("opacity", paint.alpha.toString())
            if (currentTx != 0f || currentTy != 0f) {
                g.setAttribute("transform", "translate($currentTx, $currentTy)")
                currentTx = 0f
                currentTy = 0f
            }
            targetContainer().appendChild(g)
            currentContainer = g
        }
    }

    override fun translate(dx: Float, dy: Float) {
        currentTx += dx
        currentTy += dy
    }

    private fun pushTransformGroup(op: String) {
        if (!hasTarget()) return
        val g = document.createElementNS(SVG_NS, "g")
        val transformValue = if (currentTx != 0f || currentTy != 0f) {
            val prefix = "translate($currentTx, $currentTy) "
            currentTx = 0f
            currentTy = 0f
            prefix + op
        } else {
            op
        }
        g.setAttribute("transform", transformValue)
        targetContainer().appendChild(g)
        currentContainer = g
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

    fun pushLayerClipOutline(outline: Outline?, size: IntSize) {
        if (!hasTarget()) return
        val svgRoot = svgBuffer ?: getOrCreateSvg(hostElement!!)
        val defs = getOrCreateDefs(svgRoot)
        val clipId = "luta-clip-${++globalClipIdCounter}"
        val clipPath = document.createElementNS(SVG_NS, "clipPath")
        clipPath.setAttribute("id", clipId)

        when (outline) {
            is Outline.Rounded -> {
                val rr = outline.roundRect
                val isUniform = rr.topLeftCornerRadius.x == rr.topRightCornerRadius.x &&
                    rr.topLeftCornerRadius.x == rr.bottomRightCornerRadius.x &&
                    rr.topLeftCornerRadius.x == rr.bottomLeftCornerRadius.x &&
                    rr.topLeftCornerRadius.x == rr.topLeftCornerRadius.y
                if (isUniform) {
                    val rect = document.createElementNS(SVG_NS, "rect")
                    rect.setAttribute("x", (rr.left + currentTx).toString())
                    rect.setAttribute("y", (rr.top + currentTy).toString())
                    rect.setAttribute("width", rr.width.toString())
                    rect.setAttribute("height", rr.height.toString())
                    rect.setAttribute("rx", rr.topLeftCornerRadius.x.toString())
                    rect.setAttribute("ry", rr.topLeftCornerRadius.y.toString())
                    clipPath.appendChild(rect)
                } else {
                    val domPath = (outline.roundRectPath as? DomPath) ?: DomPath().apply { addRoundRect(rr) }
                    val path = document.createElementNS(SVG_NS, "path")
                    path.setAttribute("d", domPath.toSvgPathData())
                    if (currentTx != 0f || currentTy != 0f) {
                        path.setAttribute("transform", "translate($currentTx, $currentTy)")
                    }
                    clipPath.appendChild(path)
                }
            }
            is Outline.Rectangle -> {
                val rect = document.createElementNS(SVG_NS, "rect")
                rect.setAttribute("x", (outline.rect.left + currentTx).toString())
                rect.setAttribute("y", (outline.rect.top + currentTy).toString())
                rect.setAttribute("width", outline.rect.width.toString())
                rect.setAttribute("height", outline.rect.height.toString())
                clipPath.appendChild(rect)
            }
            is Outline.Generic -> {
                val domPath = outline.path as? DomPath
                if (domPath != null) {
                    val path = document.createElementNS(SVG_NS, "path")
                    path.setAttribute("d", domPath.toSvgPathData())
                    if (currentTx != 0f || currentTy != 0f) {
                        path.setAttribute("transform", "translate($currentTx, $currentTy)")
                    }
                    clipPath.appendChild(path)
                }
            }
            else -> {
                val rect = document.createElementNS(SVG_NS, "rect")
                rect.setAttribute("x", currentTx.toString())
                rect.setAttribute("y", currentTy.toString())
                rect.setAttribute("width", size.width.toString())
                rect.setAttribute("height", size.height.toString())
                clipPath.appendChild(rect)
            }
        }
        defs.appendChild(clipPath)

        val g = document.createElementNS(SVG_NS, "g")
        g.setAttribute("clip-path", "url(#$clipId)")
        targetContainer().appendChild(g)
        currentContainer = g
    }

    override fun clipRect(left: Float, top: Float, right: Float, bottom: Float, clipOp: ClipOp) {
        if (!hasTarget()) return
        if (clipOp == ClipOp.Difference) {
            val host = hostElement ?: return
            val l = left + currentTx
            val r = right + currentTx
            val b = if (bottom > 0f) bottom + currentTy else 16f
            val poly = "polygon(0 0, ${l}px 0, ${l}px ${b}px, ${r}px ${b}px, ${r}px 0, 100% 0, 100% 100%, 0 100%)"
            host.style.setProperty("clip-path", poly)
        } else {
            pushLayerClipOutline(
                Outline.Rectangle(Rect(left, top, right, bottom)),
                IntSize((right - left).toInt().coerceAtLeast(0), (bottom - top).toInt().coerceAtLeast(0))
            )
        }
    }

    override fun clipPath(path: Path, clipOp: ClipOp) {
        if (!hasTarget()) return
        pushLayerClipOutline(Outline.Generic(path), IntSize.Zero)
    }

    private fun targetContainer(): Element {
        currentContainer?.let { return it }
        svgBuffer?.let { return it }
        val host = hostElement ?: return document.createElement("div")
        return getOrCreateSvg(host)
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

    private fun applyStrokeAttrs(el: Element, paint: Paint) {
        el.setAttribute("fill", "none")
        el.setAttribute("stroke", paint.color.toCssRgba())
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
    }

    override fun drawLine(p1: Offset, p2: Offset, paint: Paint) {
        if (!hasTarget()) return
        if (paint.blendMode == BlendMode.Clear) return
        val line = document.createElementNS(SVG_NS, "line")
        line.setAttribute("x1", (p1.x + currentTx).toString())
        line.setAttribute("y1", (p1.y + currentTy).toString())
        line.setAttribute("x2", (p2.x + currentTx).toString())
        line.setAttribute("y2", (p2.y + currentTy).toString())
        applyStrokeAttrs(line, paint)
        targetContainer().appendChild(line)
    }

    override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        if (!hasTarget()) return
        if (paint.blendMode == BlendMode.Clear) {
            if (svgBuffer != null) {
                svgBuffer.innerHTML = ""
                currentContainer = null
                defsElement = null
            }
            return
        }
        if (paint.shader == null && paint.color != Color.Unspecified && paint.style != PaintingStyle.Stroke && paint.color.alpha <= 0.001f) {
            return
        }
        val host = hostElement
        if (host == null) {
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
        val isFullElement = (currentContainer == null && !isCheckbox && currentTx == 0f && currentTy == 0f && left <= maxInset && top <= maxInset && (hostW <= 0.0 || right >= (hostW - maxInset - 1.5).toFloat()) && (hostH <= 0.0 || bottom >= (hostH - maxInset - 1.5).toFloat()))
        val shaderGradient = paint.shader?.cssGradient
        if (shaderGradient != null) {
            if (isFullElement) {
                host.style.background = shaderGradient
                host.setAttribute("data-luta-gradient", "true")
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
            val w = right - left
            val h = bottom - top
            if (w <= 0f || h <= 0f) return
            val rect = document.createElementNS(SVG_NS, "rect")
            rect.setAttribute("x", (left + currentTx).toString())
            rect.setAttribute("y", (top + currentTy).toString())
            rect.setAttribute("width", w.toString())
            rect.setAttribute("height", h.toString())
            if (paint.color != Color.Unspecified) {
                if (paint.style == PaintingStyle.Stroke) {
                    applyStrokeAttrs(rect, paint)
                } else {
                    rect.setAttribute("fill", paint.color.toCssRgba())
                    rect.setAttribute("stroke", "none")
                }
            }
            targetContainer().appendChild(rect)
            return
        }
        if (paint.color != Color.Unspecified) {
            if (paint.style == PaintingStyle.Stroke) {
                val strokeW = if (paint.strokeWidth > 0f) paint.strokeWidth else 1f
                host.style.border = "${strokeW}px solid ${paint.color.toCssRgba()}"
            } else {
                host.style.backgroundColor = paint.color.toCssRgba()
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
        val isFullElement = (currentContainer == null && !isCheckbox && currentTx == 0f && currentTy == 0f && left <= maxInset && top <= maxInset && (hostW <= 0.0 || right >= (hostW - maxInset - 1.5).toFloat()) && (hostH <= 0.0 || bottom >= (hostH - maxInset - 1.5).toFloat()))
        val shaderGradient = paint.shader?.cssGradient
        if (shaderGradient != null) {
            if (isFullElement) {
                host.style.background = shaderGradient
                host.setAttribute("data-luta-gradient", "true")
                host.style.borderRadius = "${radiusX}px"
                host.style.setProperty("overflow", "hidden")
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
            if (paint.color != Color.Unspecified) {
                if (paint.style == PaintingStyle.Stroke) {
                    applyStrokeAttrs(rect, paint)
                } else {
                    rect.setAttribute("fill", paint.color.toCssRgba())
                    rect.setAttribute("stroke", "none")
                }
            }
            targetContainer().appendChild(rect)
            return
        }
        if (paint.color != Color.Unspecified) {
            if (paint.style == PaintingStyle.Stroke) {
                val strokeW = if (paint.strokeWidth > 0f) paint.strokeWidth else 1f
                host.style.border = "${strokeW}px solid ${paint.color.toCssRgba()}"
            } else {
                host.style.backgroundColor = paint.color.toCssRgba()
            }
        }
        host.style.borderRadius = "${radiusX}px"
        host.style.setProperty("overflow", "hidden")
    }

    override fun drawOval(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        if (!hasTarget()) return
        if (paint.blendMode == BlendMode.Clear) return
        if (paint.color != Color.Unspecified && paint.style != PaintingStyle.Stroke && paint.color.alpha <= 0.001f) {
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
            ellipse.setAttribute("fill", paint.color.toCssRgba())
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
        if (paint.color != Color.Unspecified && paint.style != PaintingStyle.Stroke && paint.color.alpha <= 0.001f) {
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
            circle.setAttribute("fill", paint.color.toCssRgba())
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
        if (paint.color != Color.Unspecified && paint.style != PaintingStyle.Stroke && paint.color.alpha <= 0.001f) {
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
                ellipse.setAttribute("fill", paint.color.toCssRgba())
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
            pathElement.setAttribute("fill", paint.color.toCssRgba())
            pathElement.setAttribute("stroke", "none")
        }
        targetContainer().appendChild(pathElement)
    }

    override fun drawPath(path: Path, paint: Paint) {
        if (!hasTarget()) return
        if (paint.blendMode == BlendMode.Clear) return
        if (paint.color != Color.Unspecified && paint.style != PaintingStyle.Stroke && paint.color.alpha <= 0.001f) {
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
            pathElement.setAttribute("fill", paint.color.toCssRgba())
            pathElement.setAttribute("stroke", "none")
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
            val tint = paint.colorFilter?.nativeColorFilter?.tintColor ?: Color.Unspecified
            if (tint != Color.Unspecified) {
                applyTintToSvgSubtree(cloned, tint.toCssRgba())
            }
            wrapper.appendChild(cloned)
            targetContainer().appendChild(wrapper)
            return
        }

        // Path 2: Raster image (decoded PNG/JPEG data URL or network URL)
        val host = hostElement ?: return
        val url = domImage.sourceUrl ?: return
        val img = (document.createElement("img") as HTMLImageElement).also {
            it.setAttribute("data-luta-img", "true")
            it.style.position = "absolute"
            it.style.left = "${dstOffset.x + currentTx}px"
            it.style.top = "${dstOffset.y + currentTy}px"
            it.style.width = if (dstSize.width > 0) "${dstSize.width}px" else "100%"
            it.style.height = if (dstSize.height > 0) "${dstSize.height}px" else "100%"
            it.style.objectFit = "fill"
            it.style.setProperty("pointer-events", "none")
            if (paint.alpha < 1f) {
                it.style.opacity = paint.alpha.toString()
            }
            it.src = url
            it.setAttribute("decoding", "sync")
            insertBeforeChildNodes(host, it)
        }
        // Keep img reference used cleanly
        img.alt = ""
    }

    override fun drawPoints(pointMode: PointMode, points: List<Offset>, paint: Paint) {}
    override fun drawRawPoints(pointMode: PointMode, points: FloatArray, paint: Paint) {}
    override fun drawVertices(vertices: Vertices, blendMode: BlendMode, paint: Paint) {}
    override fun enableZ() {}
    override fun disableZ() {}

    private fun insertBeforeChildNodes(host: HTMLElement, decoration: Element) {
        var scan = host.firstChild
        while (scan != null) {
            val isChildNode = (scan as? HTMLElement)?.let {
                it.hasAttribute("data-luta-node") || it.hasAttribute("data-luta-shadow-for")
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
