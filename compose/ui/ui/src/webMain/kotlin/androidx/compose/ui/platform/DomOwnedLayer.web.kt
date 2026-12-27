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
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.DomCanvas
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.ReusableGraphicsLayerScope
import androidx.compose.ui.graphics.Shape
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

/**
 * Creates a DOM-backed [OwnedLayer] mapping Compose layer transforms, opacity, blur/color
 * filters, outline clips, and Skia-calibrated decoupled elevation shadows onto CSS properties.
 */
@OptIn(InternalComposeUiApi::class)
internal fun createDomOwnedLayer(
    drawBlock: (canvas: Canvas, parentLayer: GraphicsLayer?) -> Unit,
    explicitLayer: GraphicsLayer?,
    drawContext: DomLayerDrawContext,
    density: Density,
    ownerLayoutDirection: () -> LayoutDirection,
    nodeStateMap: MutableMap<LayoutNode, NodeDomState>,
    shadowDomMap: MutableMap<LayoutNode, HTMLElement>,
    isSyncingDom: () -> Boolean,
    requestLayoutPass: () -> Unit,
): OwnedLayer {
    val transform = Matrix()
    val inverseTransform = Matrix()
    var ownerNode: LayoutNode? = null
    var currentElevation: Float = explicitLayer?.shadowElevation ?: 0f
    var currentAmbientShadowColor: Color = explicitLayer?.ambientShadowColor ?: Color.Black
    var currentSpotShadowColor: Color = explicitLayer?.spotShadowColor ?: Color.Black
    var currentClip: Boolean = false
    var currentAlpha: Float = 1f
    var currentShape: Shape? = null
    var currentRenderEffect: RenderEffect? = explicitLayer?.renderEffect
    var layerSize: IntSize = IntSize.Zero
    var layerPosition: IntOffset = IntOffset.Zero
    var layerScaleX: Float = 1f
    var layerScaleY: Float = 1f
    var layerRotationZ: Float = 0f
    var layerTranslationX: Float = 0f
    var layerTranslationY: Float = 0f
    var layerPivotX: Float = 0.5f
    var layerPivotY: Float = 0.5f

    fun renderEffectToCssFilter(effect: RenderEffect?): String =
        effect?.toDomCssFilterString() ?: ""

    fun markSelfDrawDirty() {
        ownerNode?.let { node ->
            nodeStateMap[node]?.drawDirty = true
        }
    }

    fun markLayerSubtreeDirty() {
        ownerNode?.let { node ->
            nodeStateMap[node]?.let {
                it.drawDirty = true
                it.layerInvalidated = true
            }
        }
    }

    return object : OwnedLayer {
        override fun updateLayerProperties(scope: ReusableGraphicsLayerScope) {
            val nextElevation = explicitLayer?.shadowElevation ?: scope.shadowElevation
            val nextAmbientColor = explicitLayer?.ambientShadowColor ?: scope.ambientShadowColor
            val nextSpotColor = explicitLayer?.spotShadowColor ?: scope.spotShadowColor
            val nextRenderEffect = explicitLayer?.renderEffect ?: scope.renderEffect

            val changed = layerScaleX != scope.scaleX ||
                layerScaleY != scope.scaleY ||
                layerRotationZ != scope.rotationZ ||
                layerTranslationX != scope.translationX ||
                layerTranslationY != scope.translationY ||
                layerPivotX != scope.transformOrigin.pivotFractionX ||
                layerPivotY != scope.transformOrigin.pivotFractionY ||
                currentElevation != nextElevation ||
                currentAmbientShadowColor != nextAmbientColor ||
                currentSpotShadowColor != nextSpotColor ||
                currentClip != scope.clip ||
                currentAlpha != scope.alpha ||
                currentShape != scope.shape ||
                currentRenderEffect != nextRenderEffect

            layerScaleX = scope.scaleX
            layerScaleY = scope.scaleY
            layerRotationZ = scope.rotationZ
            layerTranslationX = scope.translationX
            layerTranslationY = scope.translationY
            layerPivotX = scope.transformOrigin.pivotFractionX
            layerPivotY = scope.transformOrigin.pivotFractionY

            transform.reset()
            val px = layerPivotX * layerSize.width
            val py = layerPivotY * layerSize.height
            transform.translate(layerTranslationX, layerTranslationY)
            transform.translate(px, py)
            transform.scale(layerScaleX, layerScaleY)
            transform.rotateZ(layerRotationZ)
            transform.translate(-px, -py)
            if (!transform.invertTo(inverseTransform)) {
                inverseTransform.reset()
            }

            currentElevation = nextElevation
            currentAmbientShadowColor = nextAmbientColor
            currentSpotShadowColor = nextSpotColor
            currentClip = scope.clip
            currentAlpha = scope.alpha
            currentShape = scope.shape
            currentRenderEffect = nextRenderEffect
            if (changed) {
                markSelfDrawDirty()
                if (!isSyncingDom()) {
                    requestLayoutPass()
                }
            }
        }

        override fun isInLayer(position: Offset): Boolean = true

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

            // Use the node's own resolved LayoutDirection so asymmetric RoundedCornerShapes
            // mirror correctly inside scoped CompositionLocalProvider(LocalLayoutDirection provides Rtl).
            val effectiveDirection = drawingNode?.layoutDirection ?: ownerLayoutDirection()
            val currentOutline = if (currentShape != null && layerW > 0 && layerH > 0) {
                currentShape?.createOutline(layerSize.toSize(), effectiveDirection, density)
            } else null

            val radiusCss = when (currentOutline) {
                is Outline.Rounded -> {
                    val rr = currentOutline.roundRect
                    "${rr.topLeftCornerRadius.x}px ${rr.topRightCornerRadius.x}px ${rr.bottomRightCornerRadius.x}px ${rr.bottomLeftCornerRadius.x}px"
                }
                else -> "0px"
            }

            if (host != null) {
                drawContext.currentDrawingAccumAlpha *= currentAlpha
                host.style.opacity = drawContext.currentDrawingAccumAlpha.toString()

                val cssFilter = renderEffectToCssFilter(currentRenderEffect)
                if (cssFilter.isNotEmpty()) {
                    val existingFilter = host.style.getPropertyValue("filter")
                    host.style.setProperty(
                        "filter",
                        if (existingFilter.isNotEmpty()) "$existingFilter $cssFilter" else cssFilter
                    )
                }

                val hasLayerTransform = layerScaleX != 1f || layerScaleY != 1f ||
                    layerRotationZ != 0f || layerTranslationX != 0f || layerTranslationY != 0f
                if (hasLayerTransform) {
                    drawContext.currentDrawingHasLayerTransform = true
                    host.style.setProperty("transform-origin", "${layerPivotX * 100f}% ${layerPivotY * 100f}%")
                    val txCss = if (drawContext.currentDrawingUsesFlowPosition) {
                        layerTranslationX
                    } else {
                        drawContext.currentDrawingLocalOffset.x.toFloat() + layerTranslationX
                    }
                    val tyCss = if (drawContext.currentDrawingUsesFlowPosition) {
                        layerTranslationY
                    } else {
                        drawContext.currentDrawingLocalOffset.y.toFloat() + layerTranslationY
                    }
                    val sb = StringBuilder("translate3d(${txCss}px, ${tyCss}px, 0px)")
                    if (layerRotationZ != 0f) sb.append(" rotate(${layerRotationZ}deg)")
                    if (layerScaleX != 1f || layerScaleY != 1f) sb.append(" scale($layerScaleX, $layerScaleY)")
                    host.style.transform = sb.toString()
                }

                if (currentElevation > 0f) {
                    drawContext.currentDrawingNodeHasShadow = true
                    val dp = if (density.density > 0f) currentElevation / density.density else currentElevation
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
                    val spotCss = shadowRgba(currentSpotShadowColor, 0.19f)
                    val ambientCss = shadowRgba(currentAmbientShadowColor, 0.06f)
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
                        val sx = drawContext.currentDrawingLocalOffset.x.toFloat() + tx + layerTranslationX
                        val sy = drawContext.currentDrawingLocalOffset.y.toFloat() + ty + layerTranslationY
                        nodeStateMap[drawingNode]?.let { st ->
                            st.shadowOffsetX = tx + layerTranslationX
                            st.shadowOffsetY = ty + layerTranslationY
                        }
                        shadowDiv.style.setProperty("transform-origin", "${layerPivotX * 100f}% ${layerPivotY * 100f}%")
                        val shadowTransform = StringBuilder("translate3d(${sx}px, ${sy}px, 0px)")
                        if (layerRotationZ != 0f) shadowTransform.append(" rotate(${layerRotationZ}deg)")
                        if (layerScaleX != 1f || layerScaleY != 1f) shadowTransform.append(" scale($layerScaleX, $layerScaleY)")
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

            if (currentClip) {
                domCanvas?.pushLayerClipOutline(currentOutline, layerSize)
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

            drawBlock(canvas, parentLayer)
            canvas.restore()
        }

        override fun updateDisplayList() {}
        override fun invalidate() {
            markLayerSubtreeDirty()
            if (!isSyncingDom()) {
                requestLayoutPass()
            }
        }
        override fun destroy() {}

        override fun mapOffset(point: Offset, inverse: Boolean): Offset =
            if (inverse) inverseTransform.map(point) else transform.map(point)

        override fun mapBounds(rect: MutableRect, inverse: Boolean) {
            if (inverse) inverseTransform.map(rect) else transform.map(rect)
        }

        override fun reuseLayer(drawBlock: (Canvas, GraphicsLayer?) -> Unit, invalidateParentLayer: () -> Unit) {}

        override fun transform(matrix: Matrix) {
            matrix.timesAssign(transform)
        }

        override val underlyingMatrix: Matrix get() = transform
        override var frameRate: Float = 0f
        override var isFrameRateFromParent: Boolean = false

        override fun inverseTransform(matrix: Matrix) {
            matrix.timesAssign(inverseTransform)
        }
    }
}
