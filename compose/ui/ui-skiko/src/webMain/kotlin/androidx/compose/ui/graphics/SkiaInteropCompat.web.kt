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

@file:Suppress("DEPRECATION")
@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package androidx.compose.ui.graphics

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.layer.DomGraphicsContext
import androidx.compose.ui.graphics.platform.asComposeColorFilter
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas as SkCanvas
import org.jetbrains.skia.ColorFilter as SkColorFilter
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageFilter as SkImageFilter
import org.jetbrains.skia.Paint as SkPaint
import org.jetbrains.skia.Path as SkPath
import org.jetbrains.skia.PathEffect as SkPathEffect
import org.jetbrains.skia.PathMeasure as SkPathMeasure
import org.jetbrains.skia.RRect as SkRRect
import org.jetbrains.skia.Rect as SkRect
import org.jetbrains.skia.Shader as SkShader

/**
 * ABI-compatible `org.jetbrains.compose.ui:ui-skiko` (`ui-skiko.klib.api`) interop surface backed
 * by Luta's pure-Kotlin `org.jetbrains.skia` compatibility types and DOM primitives.
 */
@InternalComposeUiApi
class SkiaGraphicsContext(
    measureDrawBounds: Boolean = false,
    snapshotCache: Boolean = true,
) : DomGraphicsContext()

@InternalComposeUiApi
class SkiaCanvasHolder {
    fun drawInto(canvas: SkCanvas, block: Canvas.() -> Unit) {
        canvas.asComposeCanvas().block()
    }
}

val Canvas.nativeCanvas: SkCanvas
    get() = (this as? DomCanvas)?.nativeCanvas ?: SkCanvas(DomCanvas())

val Canvas.skiaCanvas: SkCanvas
    get() = nativeCanvas

val Paint.skiaPaint: SkPaint
    get() = (this as? DomPaint)?.let { SkPaint() } ?: SkPaint()

@OptIn(InternalComposeUiApi::class)
val Shader.skiaShader: SkShader
    get() = SkShader()

@OptIn(InternalComposeUiApi::class)
val RenderEffect.skiaImageFilter: SkImageFilter
    get() = SkImageFilter()

fun Rect.toSkiaRect(): SkRect = SkRect.makeLTRB(left, top, right, bottom)

fun SkRect.toComposeRect(): Rect = Rect(left, top, right, bottom)

fun RoundRect.toSkiaRRect(): SkRRect = SkRRect.makeComplexLTRB(
    l = left,
    t = top,
    r = right,
    b = bottom,
    radii = floatArrayOf(
        topLeftCornerRadius.x, topLeftCornerRadius.y,
        topRightCornerRadius.x, topRightCornerRadius.y,
        bottomRightCornerRadius.x, bottomRightCornerRadius.y,
        bottomLeftCornerRadius.x, bottomLeftCornerRadius.y,
    ),
)

fun SkCanvas.asComposeCanvas(): Canvas = this.compatComposeCanvas ?: DomCanvas()

fun SkPaint.asComposePaint(): Paint = DomPaint()

fun SkPath.asComposePath(): Path = DomPath()

fun Path.asSkiaPath(): SkPath = SkPath()

fun SkPathEffect.asComposePathEffect(): PathEffect = DomCornerPathEffect(0f)

fun PathEffect.asSkiaPathEffect(): SkPathEffect = SkPathEffect()

fun SkPathMeasure.asComposePathEffect(): PathMeasure = DomPathMeasure()

fun PathMeasure.asSkiaPathMeasure(): SkPathMeasure = SkPathMeasure()

@OptIn(InternalComposeUiApi::class)
fun SkColorFilter.asComposeColorFilter(): ColorFilter = DomColorFilter().asComposeColorFilter()

fun ColorFilter.asSkiaColorFilter(): SkColorFilter = SkColorFilter()

@OptIn(InternalComposeUiApi::class)
fun SkShader.asComposeShader(): Shader {
    DomDevDiagnostics.warnUnsupportedOnce(
        apiKey = "RuntimeShader.asComposeShader",
        message = "Skia RuntimeShader/SkShader interop is not executed by the DOM renderer. Use CSS/SVG gradients, HtmlElementView, or Engine.CANVAS."
    )
    return Shader(DomShader())
}

@OptIn(InternalComposeUiApi::class)
fun SkImageFilter.asComposeRenderEffect(): RenderEffect =
    DomRenderEffect.Blur(null, 0f, 0f, TileMode.Clamp).asComposeRenderEffect()

fun Bitmap.asComposeImageBitmap(): ImageBitmap =
    DomImageBitmap(
        width = width.coerceAtLeast(1),
        height = height.coerceAtLeast(1),
        config = ImageBitmapConfig.Argb8888,
        hasAlpha = !isOpaque,
        colorSpace = ColorSpaces.Srgb,
        sourceUrl = compatDataUrl,
        pixelsArgb = if (compatHasExplicitPixels) compatPixelsArgb.copyOf() else null,
    )

fun Image.toComposeImageBitmap(): ImageBitmap =
    DomImageBitmap(
        width = width.coerceAtLeast(1),
        height = height.coerceAtLeast(1),
        config = ImageBitmapConfig.Argb8888,
        hasAlpha = true,
        colorSpace = ColorSpaces.Srgb,
        sourceUrl = ensureDataUrl(),
        pixelsArgb = compatPixelsArgb,
    )

fun ImageBitmap.asSkiaBitmap(): Bitmap {
    val bmp = Bitmap()
    val w = width.coerceAtLeast(0)
    val h = height.coerceAtLeast(0)
    bmp.allocN32Pixels(w, h, opaque = !hasAlpha)
    val dom = this as? DomImageBitmap
    if (dom != null) {
        dom.pixelsArgb?.let { src ->
            if (src.size == bmp.compatPixelsArgb.size) {
                src.copyInto(bmp.compatPixelsArgb)
                bmp.compatHasExplicitPixels = true
            }
        }
        bmp.compatDataUrl = dom.sourceUrl
    }
    return bmp
}
