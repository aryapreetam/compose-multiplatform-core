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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Outline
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
 * Holds layer properties and recorded draw lambdas without touching browser globals directly.
 */
@OptIn(InternalComposeUiApi::class)
internal class DomGraphicsLayer : PlatformGraphicsLayer {
    override var compositingStrategy: CompositingStrategy = CompositingStrategy.Auto
    override var pivotOffset: Offset = Offset.Unspecified
    override var alpha: Float = 1.0f
    override var scaleX: Float = 1.0f
    override var scaleY: Float = 1.0f
    override var translationX: Float = 0.0f
    override var translationY: Float = 0.0f
    override var shadowElevation: Float = 0.0f
    override var ambientShadowColor: Color = Color.Black
    override var spotShadowColor: Color = Color.Black
    override var blendMode: BlendMode = BlendMode.SrcOver
    override var colorFilter: ColorFilter? = null
    override var rotationX: Float = 0.0f
    override var rotationY: Float = 0.0f
    override var rotationZ: Float = 0.0f
    override var cameraDistance: Float = 8.0f
    override var renderEffect: RenderEffect? = null

    private var topLeft: IntOffset = IntOffset.Zero
    private var size: IntSize = IntSize.Zero
    private var outline: Outline? = null
    private var clip: Boolean = false
    private var lastDensity: Density = Density(1f)
    private var lastLayoutDirection: LayoutDirection = LayoutDirection.Ltr
    private var drawBlock: (DrawScope.() -> Unit)? = null
    private val drawScope = CanvasDrawScope()

    override fun setBounds(topLeft: IntOffset, size: IntSize) {
        this.topLeft = topLeft
        this.size = size
    }

    override fun setOutline(outline: Outline?, clip: Boolean) {
        this.outline = outline
        this.clip = clip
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
    }

    override fun draw(canvas: Canvas) {
        val block = drawBlock ?: return
        drawScope.draw(
            density = lastDensity,
            layoutDirection = lastLayoutDirection,
            canvas = canvas,
            size = Size(size.width.toFloat(), size.height.toFloat()),
            block = block,
        )
    }

    override fun discardDisplayList() {
        drawBlock = null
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
