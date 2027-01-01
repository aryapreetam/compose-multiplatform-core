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

package androidx.compose.ui.graphics.layer

import androidx.annotation.IntRange
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.DomCanvas
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.platform.PlatformGraphicsContext
import androidx.compose.ui.graphics.platform.PlatformGraphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection

/**
 * Pure-Kotlin [PlatformGraphicsLayer] implementation for Luta's DOM engine.
 * Holds layer properties, notifies bound [androidx.compose.ui.node.OwnedLayer] observers on
 * mutation, and applies transform/alpha/clip when replayed via [DrawScope.drawLayer].
 */
@InternalComposeUiApi
class DomGraphicsLayer : PlatformGraphicsLayer {
    private val changeListeners = mutableListOf<() -> Unit>()

    fun addChangeListener(listener: () -> Unit) {
        if (listener !in changeListeners) {
            changeListeners.add(listener)
        }
    }

    fun removeChangeListener(listener: () -> Unit) {
        changeListeners.remove(listener)
    }

    private fun notifyChanged() {
        val count = changeListeners.size
        if (count == 0) return
        if (count == 1) {
            changeListeners[0].invoke()
        } else {
            val snapshot = changeListeners.toList()
            for (i in snapshot.indices) {
                snapshot[i].invoke()
            }
        }
    }

    override var compositingStrategy: CompositingStrategy = CompositingStrategy.Auto
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var pivotOffset: Offset = Offset.Unspecified
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var alpha: Float = 1.0f
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var scaleX: Float = 1.0f
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var scaleY: Float = 1.0f
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var translationX: Float = 0.0f
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var translationY: Float = 0.0f
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var shadowElevation: Float = 0.0f
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var ambientShadowColor: Color = Color.Black
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var spotShadowColor: Color = Color.Black
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var blendMode: BlendMode = BlendMode.SrcOver
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var colorFilter: ColorFilter? = null
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var rotationX: Float = 0.0f
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var rotationY: Float = 0.0f
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var rotationZ: Float = 0.0f
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var cameraDistance: Float = 8.0f
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    override var renderEffect: RenderEffect? = null
        set(value) {
            if (field != value) {
                field = value
                notifyChanged()
            }
        }

    private var topLeft: IntOffset = IntOffset.Zero
    private var size: IntSize = IntSize.Zero
    private var outline: Outline? = null
    private var clip: Boolean = false
    private var lastDensity: Density = Density(1f)
    private var lastLayoutDirection: LayoutDirection = LayoutDirection.Ltr
    private var drawBlock: (DrawScope.() -> Unit)? = null
    private val drawScope = CanvasDrawScope()

    override fun setBounds(topLeft: IntOffset, size: IntSize) {
        if (this.topLeft != topLeft || this.size != size) {
            this.topLeft = topLeft
            this.size = size
            notifyChanged()
        }
    }

    override fun setOutline(outline: Outline?, clip: Boolean) {
        if (this.outline != outline || this.clip != clip) {
            this.outline = outline
            this.clip = clip
            notifyChanged()
        }
    }

    override fun record(
        density: Density,
        layoutDirection: LayoutDirection,
        layer: GraphicsLayer,
        block: DrawScope.() -> Unit,
    ) {
        this.lastDensity = density
        this.lastLayoutDirection = layoutDirection
        this.size = layer.size
        this.drawBlock = block
        notifyChanged()
    }

    override fun draw(canvas: Canvas) {
        val block = drawBlock ?: return
        if (alpha <= 0f) return
        val w = size.width.toFloat()
        val h = size.height.toFloat()
        val useLayer = alpha < 1f || blendMode != BlendMode.SrcOver || colorFilter != null
        if (useLayer) {
            val layerPaint = Paint().apply {
                this.alpha = this@DomGraphicsLayer.alpha
                this.blendMode = this@DomGraphicsLayer.blendMode
                this.colorFilter = this@DomGraphicsLayer.colorFilter
            }
            canvas.saveLayer(Rect(Offset.Zero, Size(w, h)), layerPaint)
        } else {
            canvas.save()
        }
        try {
            val tx = topLeft.x.toFloat() + translationX
            val ty = topLeft.y.toFloat() + translationY
            if (tx != 0f || ty != 0f) {
                canvas.translate(tx, ty)
            }
            val hasMatrix = scaleX != 1f || scaleY != 1f || rotationZ != 0f
            if (hasMatrix) {
                val px = if (pivotOffset.isUnspecified) w * 0.5f else pivotOffset.x
                val py = if (pivotOffset.isUnspecified) h * 0.5f else pivotOffset.y
                if (px != 0f || py != 0f) canvas.translate(px, py)
                if (rotationZ != 0f) canvas.rotate(rotationZ)
                if (scaleX != 1f || scaleY != 1f) canvas.scale(scaleX, scaleY)
                if (px != 0f || py != 0f) canvas.translate(-px, -py)
            }
            if (clip) {
                val domCanvas = canvas as? DomCanvas
                if (domCanvas != null) {
                    domCanvas.pushLayerClipOutline(outline, size, enforcedByHostCss = false)
                } else {
                    when (val o = outline) {
                        is Outline.Rectangle -> canvas.clipRect(o.rect)
                        is Outline.Generic -> canvas.clipPath(o.path)
                        else -> if (w > 0f && h > 0f) canvas.clipRect(0f, 0f, w, h)
                    }
                }
            }
            drawScope.draw(
                density = lastDensity,
                layoutDirection = lastLayoutDirection,
                canvas = canvas,
                size = Size(w, h),
                block = block,
            )
        } finally {
            canvas.restore()
        }
    }

    override fun discardDisplayList() {
        if (drawBlock != null) {
            drawBlock = null
            notifyChanged()
        }
    }

    override fun setOutsets(
        @IntRange(from = 0) left: Int,
        @IntRange(from = 0) top: Int,
        @IntRange(from = 0) right: Int,
        @IntRange(from = 0) bottom: Int,
    ) {}
}

@InternalComposeUiApi
open class DomGraphicsContext : PlatformGraphicsContext() {
    override fun createPlatformGraphicsLayer(): PlatformGraphicsLayer = DomGraphicsLayer()
}
