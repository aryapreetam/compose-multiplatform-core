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

package androidx.compose.ui.platform

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.MutableRect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.DomCanvas
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.ReusableGraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.layer.DomGraphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.toDomCssFilterString
import androidx.compose.ui.node.LayoutNode
import androidx.compose.ui.node.OwnedLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.toSize
import kotlinx.browser.document
import org.w3c.dom.HTMLElement

internal class DomLayerDrawContext {
    var currentDrawingElement: HTMLElement? = null
    var currentDrawingNode: LayoutNode? = null
    var currentDrawingTargetContainer: HTMLElement? = null
    var currentDrawingLocalOffset: IntOffset = IntOffset.Zero
    var currentDrawingUsedDecoupledShadow: Boolean = false
    var currentDrawingNodeHasShadow: Boolean = false
    var currentDrawingHasOuterClip: Boolean = false
    var currentDrawingHasLayerTransform: Boolean = false
    var currentDrawingUsesFlowPosition: Boolean = false
    var currentDrawingAccumAlpha: Float = 1f
}

private fun BlendMode.toCssMixBlendMode(): String? = when (this) {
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

/**
 * Creates a DOM-backed [OwnedLayer] mapping Compose layer transforms, opacity, blur/color
 * filters, outline clips, blend modes, and Skia-calibrated decoupled elevation shadows onto CSS.
 *
 * When [explicitLayer] is supplied (e.g. `Modifier.animateItem()`, `rememberGraphicsLayer()`),
 * live property reads and change invalidations stay synchronized with [DomGraphicsLayer] without
 * requiring [OwnedLayer.updateLayerProperties].
 */
@OptIn(InternalComposeUiApi::class)
internal fun createDomOwnedLayer(
    drawBlock: (canvas: Canvas, parentLayer: GraphicsLayer?) -> Unit,
    invalidateParentLayer: () -> Unit,
    explicitLayer: GraphicsLayer?,
    drawContext: DomLayerDrawContext,
    density: Density,
    ownerLayoutDirection: () -> LayoutDirection,
    nodeStateMap: MutableMap<LayoutNode, NodeDomState>,
    shadowDomMap: MutableMap<LayoutNode, HTMLElement>,
    isSyncingDom: () -> Boolean,
    markSubtreeDirty: (LayoutNode) -> Unit,
    requestLayoutPass: () -> Unit,
): OwnedLayer {
    val transform = Matrix()
    val inverseTransform = Matrix()
    var activeDrawBlock: (canvas: Canvas, parentLayer: GraphicsLayer?) -> Unit = drawBlock
    var activeInvalidateParentLayer: () -> Unit = invalidateParentLayer
    var ownerNode: LayoutNode? = null
    var currentElevation: Float = explicitLayer?.shadowElevation ?: 0f
    var currentAmbientShadowColor: Color = explicitLayer?.ambientShadowColor ?: Color.Black
    var currentSpotShadowColor: Color = explicitLayer?.spotShadowColor ?: Color.Black
    var currentClip: Boolean = explicitLayer?.clip ?: false
    var currentAlpha: Float = explicitLayer?.alpha ?: 1f
    var currentShape: Shape? = null
    var currentRenderEffect: RenderEffect? = explicitLayer?.renderEffect
    var currentBlendMode: BlendMode = explicitLayer?.blendMode ?: BlendMode.SrcOver
    var layerSize: IntSize = IntSize.Zero
    var layerPosition: IntOffset = IntOffset.Zero
    var layerScaleX: Float = explicitLayer?.scaleX ?: 1f
    var layerScaleY: Float = explicitLayer?.scaleY ?: 1f
    var layerRotationX: Float = explicitLayer?.rotationX ?: 0f
    var layerRotationY: Float = explicitLayer?.rotationY ?: 0f
    var layerRotationZ: Float = explicitLayer?.rotationZ ?: 0f
    var layerCameraDistance: Float = explicitLayer?.cameraDistance ?: 8f
    var layerTranslationX: Float = explicitLayer?.translationX ?: 0f
    var layerTranslationY: Float = explicitLayer?.translationY ?: 0f
    var layerPivotX: Float = 0.5f
    var layerPivotY: Float = 0.5f
    var matrixDirty: Boolean = true

    fun effectiveAlpha(): Float = explicitLayer?.alpha ?: currentAlpha
    fun effectiveScaleX(): Float = explicitLayer?.scaleX ?: layerScaleX
    fun effectiveScaleY(): Float = explicitLayer?.scaleY ?: layerScaleY
    fun effectiveRotationX(): Float = explicitLayer?.rotationX ?: layerRotationX
    fun effectiveRotationY(): Float = explicitLayer?.rotationY ?: layerRotationY
    fun effectiveRotationZ(): Float = explicitLayer?.rotationZ ?: layerRotationZ
    fun effectiveCameraDistance(): Float = explicitLayer?.cameraDistance ?: layerCameraDistance
    fun effectiveTranslationX(): Float = explicitLayer?.translationX ?: layerTranslationX
    fun effectiveTranslationY(): Float = explicitLayer?.translationY ?: layerTranslationY
    fun effectiveElevation(): Float = explicitLayer?.shadowElevation ?: currentElevation
    fun effectiveAmbientShadowColor(): Color = explicitLayer?.ambientShadowColor ?: currentAmbientShadowColor
    fun effectiveSpotShadowColor(): Color = explicitLayer?.spotShadowColor ?: currentSpotShadowColor
    fun effectiveClip(): Boolean = explicitLayer?.clip ?: currentClip
    fun effectiveRenderEffect(): RenderEffect? = explicitLayer?.renderEffect ?: currentRenderEffect
    fun effectiveBlendMode(): BlendMode = explicitLayer?.blendMode ?: currentBlendMode

    fun effectivePivotPx(w: Int, h: Int): Pair<Float, Float> {
        val exp = explicitLayer
        if (exp != null) {
            val po = exp.pivotOffset
            return if (po.isUnspecified) {
                (w * 0.5f) to (h * 0.5f)
            } else {
                po.x to po.y
            }
        }
        return (layerPivotX * w) to (layerPivotY * h)
    }

    fun effectivePivotCss(): String {
        val exp = explicitLayer
        if (exp != null) {
            val po = exp.pivotOffset
            return if (po.isUnspecified) "50% 50%" else "${po.x}px ${po.y}px"
        }
        return "${layerPivotX * 100f}% ${layerPivotY * 100f}%"
    }

    fun ensureTransformMatrix() {
        if (!matrixDirty) return
        matrixDirty = false
        val sx = effectiveScaleX()
        val sy = effectiveScaleY()
        val rx = effectiveRotationX()
        val ry = effectiveRotationY()
        val rz = effectiveRotationZ()
        val tx = effectiveTranslationX()
        val ty = effectiveTranslationY()
        val (px, py) = effectivePivotPx(layerSize.width, layerSize.height)
        transform.reset()
        transform.translate(tx, ty)
        transform.translate(px, py)
        transform.scale(sx, sy)
        if (rx != 0f) transform.rotateX(rx)
        if (ry != 0f) transform.rotateY(ry)
        if (rz != 0f) transform.rotateZ(rz)
        transform.translate(-px, -py)
        if (!transform.invertTo(inverseTransform)) {
            inverseTransform.reset()
        }
    }

    fun renderEffectToCssFilter(effect: RenderEffect?): String =
        effect?.toDomCssFilterString() ?: ""

    fun markSelfDrawDirty() {
        ownerNode?.let { node ->
            nodeStateMap[node]?.drawDirty = true
            markSubtreeDirty(node)
        }
    }

    fun markLayerSubtreeDirty() {
        ownerNode?.let { node ->
            nodeStateMap[node]?.let {
                it.drawDirty = true
                it.layerInvalidated = true
            }
            markSubtreeDirty(node)
        }
    }

    val domExplicitLayer: DomGraphicsLayer? = explicitLayer?.platformGraphicsLayer as? DomGraphicsLayer
    val onExplicitLayerChanged: () -> Unit = {
        matrixDirty = true
        markSelfDrawDirty()
        if (!isSyncingDom()) {
            requestLayoutPass()
        }
    }
    domExplicitLayer?.addChangeListener(onExplicitLayerChanged)

    return object : OwnedLayer {
        override fun updateLayerProperties(scope: ReusableGraphicsLayerScope) {
            val nextElevation = explicitLayer?.shadowElevation ?: scope.shadowElevation
            val nextAmbientColor = explicitLayer?.ambientShadowColor ?: scope.ambientShadowColor
            val nextSpotColor = explicitLayer?.spotShadowColor ?: scope.spotShadowColor
            val nextRenderEffect = explicitLayer?.renderEffect ?: scope.renderEffect
            val nextBlendMode = explicitLayer?.blendMode ?: scope.blendMode

            val nextClip = explicitLayer?.clip ?: scope.clip
            val nextAlpha = explicitLayer?.alpha ?: scope.alpha
            val changed = layerScaleX != scope.scaleX ||
                layerScaleY != scope.scaleY ||
                layerRotationX != scope.rotationX ||
                layerRotationY != scope.rotationY ||
                layerRotationZ != scope.rotationZ ||
                layerCameraDistance != scope.cameraDistance ||
                layerTranslationX != scope.translationX ||
                layerTranslationY != scope.translationY ||
                layerPivotX != scope.transformOrigin.pivotFractionX ||
                layerPivotY != scope.transformOrigin.pivotFractionY ||
                currentElevation != nextElevation ||
                currentAmbientShadowColor != nextAmbientColor ||
                currentSpotShadowColor != nextSpotColor ||
                currentClip != nextClip ||
                currentAlpha != nextAlpha ||
                currentShape != scope.shape ||
                currentRenderEffect != nextRenderEffect ||
                currentBlendMode != nextBlendMode

            layerScaleX = scope.scaleX
            layerScaleY = scope.scaleY
            layerRotationX = scope.rotationX
            layerRotationY = scope.rotationY
            layerRotationZ = scope.rotationZ
            layerCameraDistance = scope.cameraDistance
            layerTranslationX = scope.translationX
            layerTranslationY = scope.translationY
            layerPivotX = scope.transformOrigin.pivotFractionX
            layerPivotY = scope.transformOrigin.pivotFractionY

            matrixDirty = true
            ensureTransformMatrix()

            currentElevation = nextElevation
            currentAmbientShadowColor = nextAmbientColor
            currentSpotShadowColor = nextSpotColor
            currentClip = nextClip
            currentAlpha = nextAlpha
            currentShape = scope.shape
            currentRenderEffect = nextRenderEffect
            currentBlendMode = nextBlendMode
            if (changed) {
                markSelfDrawDirty()
                if (!isSyncingDom()) {
                    requestLayoutPass()
                }
            }
        }

        override fun isInLayer(position: Offset): Boolean {
            if (!effectiveClip()) return true
            val w = layerSize.width
            val h = layerSize.height
            if (w <= 0 || h <= 0) return false
            val x = position.x
            val y = position.y
            val effectiveDirection = ownerNode?.layoutDirection ?: ownerLayoutDirection()
            val outline = if (explicitLayer != null) {
                explicitLayer.outline
            } else {
                currentShape?.createOutline(layerSize.toSize(), effectiveDirection, density)
            }
            return if (outline != null) {
                isInOutline(outline, x, y)
            } else {
                x >= 0f && x < w.toFloat() && y >= 0f && y < h.toFloat()
            }
        }

        override fun move(position: IntOffset) {
            if (layerPosition != position) {
                layerPosition = position
                markSelfDrawDirty()
                if (!isSyncingDom()) {
                    requestLayoutPass()
                }
            }
        }

        override fun resize(size: IntSize) {
            if (layerSize != size) {
                layerSize = size
                matrixDirty = true
                markSelfDrawDirty()
            }
        }

        override fun drawLayer(canvas: Canvas, parentLayer: GraphicsLayer?) {
            val domCanvas = canvas as? DomCanvas
            val host = domCanvas?.hostElement ?: drawContext.currentDrawingElement
            val drawingNode = drawContext.currentDrawingNode
            if (drawingNode != null) {
                ownerNode = drawingNode
                nodeStateMap[drawingNode]?.hasOwnLayer = true
            }
            val hostW = drawingNode?.width ?: 0
            val hostH = drawingNode?.height ?: 0
            val layerW = layerSize.width
            val layerH = layerSize.height

            val tx = (domCanvas?.translationX ?: 0f) + layerPosition.x.toFloat()
            val ty = (domCanvas?.translationY ?: 0f) + layerPosition.y.toFloat()
            val isDecoupledLayer = tx != 0f || ty != 0f || layerW != hostW || layerH != hostH

            val effAlpha = effectiveAlpha()
            val effScaleX = effectiveScaleX()
            val effScaleY = effectiveScaleY()
            val effRotationX = effectiveRotationX()
            val effRotationY = effectiveRotationY()
            val effRotationZ = effectiveRotationZ()
            val effCameraDistance = effectiveCameraDistance()
            val effTranslationX = effectiveTranslationX()
            val effTranslationY = effectiveTranslationY()
            val effElevation = effectiveElevation()
            val effAmbientColor = effectiveAmbientShadowColor()
            val effSpotColor = effectiveSpotShadowColor()
            val effClip = effectiveClip()
            val effRenderEffect = effectiveRenderEffect()
            val effBlendMode = effectiveBlendMode()

            // Use the node's own resolved LayoutDirection so asymmetric RoundedCornerShapes
            // mirror correctly inside scoped CompositionLocalProvider(LocalLayoutDirection provides Rtl).
            val effectiveDirection = drawingNode?.layoutDirection ?: ownerLayoutDirection()
            val currentOutline = if (explicitLayer != null) {
                if ((effClip || effElevation > 0f) && layerW > 0 && layerH > 0) explicitLayer.outline else null
            } else if (currentShape != null && layerW > 0 && layerH > 0) {
                currentShape?.createOutline(layerSize.toSize(), effectiveDirection, density)
            } else {
                null
            }

            val radiusCss = when (currentOutline) {
                is Outline.Rounded -> {
                    val rr = currentOutline.roundRect
                    "${rr.topLeftCornerRadius.x}px ${rr.topRightCornerRadius.x}px ${rr.bottomRightCornerRadius.x}px ${rr.bottomLeftCornerRadius.x}px"
                }
                else -> "0px"
            }

            if (host != null) {
                drawContext.currentDrawingAccumAlpha *= effAlpha
                host.style.opacity = drawContext.currentDrawingAccumAlpha.toString()

                val cssFilter = renderEffectToCssFilter(effRenderEffect)
                if (cssFilter.isNotEmpty()) {
                    val existingFilter = host.style.getPropertyValue("filter")
                    host.style.setProperty(
                        "filter",
                        if (existingFilter.isNotEmpty()) "$existingFilter $cssFilter" else cssFilter
                    )
                }

                effBlendMode.toCssMixBlendMode()?.let { cssBlend ->
                    host.style.setProperty("mix-blend-mode", cssBlend)
                }

                val hasLayerTransform = effScaleX != 1f || effScaleY != 1f ||
                    effRotationX != 0f || effRotationY != 0f || effRotationZ != 0f ||
                    effTranslationX != 0f || effTranslationY != 0f
                val pivotCss = effectivePivotCss()
                if (hasLayerTransform) {
                    drawContext.currentDrawingHasLayerTransform = true
                    host.style.setProperty("transform-origin", pivotCss)
                    val txCss = if (drawContext.currentDrawingUsesFlowPosition) {
                        effTranslationX
                    } else {
                        drawContext.currentDrawingLocalOffset.x.toFloat() + effTranslationX
                    }
                    val tyCss = if (drawContext.currentDrawingUsesFlowPosition) {
                        effTranslationY
                    } else {
                        drawContext.currentDrawingLocalOffset.y.toFloat() + effTranslationY
                    }
                    val sb = StringBuilder()
                    if (effRotationX != 0f || effRotationY != 0f) {
                        val perspectivePx = (effCameraDistance * 72f * density.density).coerceAtLeast(1f)
                        sb.append("perspective(${perspectivePx}px) ")
                    }
                    sb.append("translate3d(${txCss}px, ${tyCss}px, 0px)")
                    if (effRotationX != 0f) sb.append(" rotateX(${effRotationX}deg)")
                    if (effRotationY != 0f) sb.append(" rotateY(${effRotationY}deg)")
                    if (effRotationZ != 0f) sb.append(" rotate(${effRotationZ}deg)")
                    if (effScaleX != 1f || effScaleY != 1f) sb.append(" scale($effScaleX, $effScaleY)")
                    host.style.transform = sb.toString()
                }

                if (effElevation > 0f) {
                    drawContext.currentDrawingNodeHasShadow = true
                    val dp = if (density.density > 0f) effElevation / density.density else effElevation
                    val zRatio = dp / (600f - dp).coerceAtLeast(100f)
                    val maxSpotX = (dp * 0.35f).coerceAtLeast(0f)
                    val maxSpotY = (dp * 0.75f).coerceAtLeast(0f)
                    val spotX = ((layerW / 2f) * zRatio).coerceIn(0f, maxSpotX)
                    val spotY = (dp * 0.45f + (layerH / 2f) * zRatio * 0.25f).coerceIn(minOf(1f, maxSpotY), maxSpotY)
                    val spotBlur = (dp * 1.35f).coerceAtLeast(2f)
                    val ambientBlur = (dp * 0.75f).coerceAtLeast(1.5f)
                    fun shadowRgba(c: Color, factor: Float): String {
                        val r = (c.red * 255f).toInt().coerceIn(0, 255)
                        val g = (c.green * 255f).toInt().coerceIn(0, 255)
                        val b = (c.blue * 255f).toInt().coerceIn(0, 255)
                        val a = (c.alpha * factor).coerceIn(0f, 1f)
                        return "rgba($r, $g, $b, $a)"
                    }
                    val spotCss = shadowRgba(effSpotColor, 0.19f)
                    val ambientCss = shadowRgba(effAmbientColor, 0.06f)
                    val shadowCss = "${spotX}px ${spotY}px ${spotBlur}px $spotCss, 0px 0px ${ambientBlur}px $ambientCss"

                    val targetParent = drawContext.currentDrawingTargetContainer
                    if (drawingNode != null && targetParent != null) {
                        drawContext.currentDrawingUsedDecoupledShadow = true
                        val shadowDiv = shadowDomMap.getOrPut(drawingNode) {
                            (document.createElement("div") as HTMLElement).also {
                                it.setAttribute("data-luta-shadow-for", drawingNode.semanticsId.toString())
                                it.style.position = "absolute"
                                it.style.left = "0px"
                                it.style.top = "0px"
                                it.style.setProperty("pointer-events", "none")
                            }
                        }
                        if (shadowDiv.style.display == "none") shadowDiv.style.display = ""
                        val sx = drawContext.currentDrawingLocalOffset.x.toFloat() + tx + effTranslationX
                        val sy = drawContext.currentDrawingLocalOffset.y.toFloat() + ty + effTranslationY
                        nodeStateMap[drawingNode]?.let { st ->
                            st.shadowOffsetX = tx + effTranslationX
                            st.shadowOffsetY = ty + effTranslationY
                        }
                        shadowDiv.style.setProperty("transform-origin", pivotCss)
                        val shadowTransform = StringBuilder()
                        if (effRotationX != 0f || effRotationY != 0f) {
                            val perspectivePx = (effCameraDistance * 72f * density.density).coerceAtLeast(1f)
                            shadowTransform.append("perspective(${perspectivePx}px) ")
                        }
                        shadowTransform.append("translate3d(${sx}px, ${sy}px, 0px)")
                        if (effRotationX != 0f) shadowTransform.append(" rotateX(${effRotationX}deg)")
                        if (effRotationY != 0f) shadowTransform.append(" rotateY(${effRotationY}deg)")
                        if (effRotationZ != 0f) shadowTransform.append(" rotate(${effRotationZ}deg)")
                        if (effScaleX != 1f || effScaleY != 1f) shadowTransform.append(" scale($effScaleX, $effScaleY)")
                        shadowDiv.style.transform = shadowTransform.toString()
                        shadowDiv.style.width = "${layerW}px"
                        shadowDiv.style.height = "${layerH}px"
                        shadowDiv.style.borderRadius = radiusCss
                        shadowDiv.style.boxShadow = shadowCss
                        shadowDiv.style.opacity = drawContext.currentDrawingAccumAlpha.toString()
                        if (shadowDiv.parentElement != targetParent || shadowDiv.nextSibling !== host) {
                            targetParent.insertBefore(shadowDiv, host)
                        }
                        host.style.boxShadow = ""
                    } else {
                        host.style.boxShadow = shadowCss
                        host.style.borderRadius = radiusCss
                    }
                }
            }

            canvas.save()
            canvas.translate(layerPosition.x.toFloat(), layerPosition.y.toFloat())

            if (effClip) {
                val outlineMatchesHostBounds = when (currentOutline) {
                    null -> true
                    is Outline.Rectangle -> {
                        val r = currentOutline.rect
                        r.left == 0f && r.top == 0f && r.right == hostW.toFloat() && r.bottom == hostH.toFloat()
                    }
                    is Outline.Rounded -> {
                        val rr = currentOutline.roundRect
                        rr.left == 0f && rr.top == 0f && rr.width == hostW.toFloat() && rr.height == hostH.toFloat() &&
                            rr.topLeftCornerRadius.x == rr.topLeftCornerRadius.y &&
                            rr.topRightCornerRadius.x == rr.topRightCornerRadius.y &&
                            rr.bottomRightCornerRadius.x == rr.bottomRightCornerRadius.y &&
                            rr.bottomLeftCornerRadius.x == rr.bottomLeftCornerRadius.y
                    }
                    else -> false
                }
                val hostCssEnforcesClip = host != null && !isDecoupledLayer && outlineMatchesHostBounds
                domCanvas?.pushLayerClipOutline(currentOutline, layerSize, enforcedByHostCss = hostCssEnforcesClip)
                if (host != null) {
                    if (!isDecoupledLayer) {
                        val preserveOuterRadius = drawContext.currentDrawingHasOuterClip && currentOutline !is Outline.Rounded
                        drawContext.currentDrawingHasOuterClip = true
                        host.style.setProperty("overflow", "clip")
                        if (!preserveOuterRadius) {
                            host.style.borderRadius = radiusCss
                        }
                        host.style.setProperty("clip-path", "")
                    } else if (!drawContext.currentDrawingHasOuterClip) {
                        val top = ty
                        val left = tx
                        val right = hostW - (tx + layerW)
                        val bottom = hostH - (ty + layerH)
                        host.style.setProperty("overflow", "visible")
                        host.style.setProperty("clip-path", "inset(${top}px ${right}px ${bottom}px ${left}px round ${radiusCss})")
                    }
                }
            }

            activeDrawBlock(canvas, parentLayer)
            canvas.restore()
        }

        override fun updateDisplayList() {}

        override fun invalidate() {
            markLayerSubtreeDirty()
            if (!isSyncingDom()) {
                requestLayoutPass()
            }
        }

        override fun destroy() {
            domExplicitLayer?.removeChangeListener(onExplicitLayerChanged)
            ownerNode?.let { node ->
                shadowDomMap.remove(node)?.remove()
                nodeStateMap[node]?.hasOwnLayer = false
            }
            ownerNode = null
        }

        override fun mapOffset(point: Offset, inverse: Boolean): Offset {
            ensureTransformMatrix()
            return if (inverse) inverseTransform.map(point) else transform.map(point)
        }

        override fun mapBounds(rect: MutableRect, inverse: Boolean) {
            ensureTransformMatrix()
            if (inverse) inverseTransform.map(rect) else transform.map(rect)
        }

        override fun reuseLayer(drawBlock: (Canvas, GraphicsLayer?) -> Unit, invalidateParentLayer: () -> Unit) {
            destroy()
            activeDrawBlock = drawBlock
            activeInvalidateParentLayer = invalidateParentLayer
            domExplicitLayer?.addChangeListener(onExplicitLayerChanged)
            currentElevation = explicitLayer?.shadowElevation ?: 0f
            currentAmbientShadowColor = explicitLayer?.ambientShadowColor ?: Color.Black
            currentSpotShadowColor = explicitLayer?.spotShadowColor ?: Color.Black
            currentClip = explicitLayer?.clip ?: false
            currentAlpha = explicitLayer?.alpha ?: 1f
            currentShape = null
            currentRenderEffect = explicitLayer?.renderEffect
            currentBlendMode = explicitLayer?.blendMode ?: BlendMode.SrcOver
            layerSize = IntSize.Zero
            layerPosition = IntOffset.Zero
            layerScaleX = explicitLayer?.scaleX ?: 1f
            layerScaleY = explicitLayer?.scaleY ?: 1f
            layerRotationX = explicitLayer?.rotationX ?: 0f
            layerRotationY = explicitLayer?.rotationY ?: 0f
            layerRotationZ = explicitLayer?.rotationZ ?: 0f
            layerCameraDistance = explicitLayer?.cameraDistance ?: 8f
            layerTranslationX = explicitLayer?.translationX ?: 0f
            layerTranslationY = explicitLayer?.translationY ?: 0f
            layerPivotX = 0.5f
            layerPivotY = 0.5f
            matrixDirty = true
            transform.reset()
            inverseTransform.reset()
        }

        override fun transform(matrix: Matrix) {
            ensureTransformMatrix()
            matrix.timesAssign(transform)
        }

        override val underlyingMatrix: Matrix
            get() {
                ensureTransformMatrix()
                return transform
            }
        override var frameRate: Float = 0f
        override var isFrameRateFromParent: Boolean = false

        override fun inverseTransform(matrix: Matrix) {
            ensureTransformMatrix()
            matrix.timesAssign(inverseTransform)
        }
    }
}
