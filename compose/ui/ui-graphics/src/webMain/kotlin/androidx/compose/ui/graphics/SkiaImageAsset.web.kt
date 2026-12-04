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

import androidx.compose.ui.graphics.colorspace.ColorSpaces
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image

fun Image.toComposeImageBitmap(): ImageBitmap =
    DomImageBitmap(
        width = width,
        height = height,
        config = ImageBitmapConfig.Argb8888,
        hasAlpha = true,
        colorSpace = ColorSpaces.Srgb,
        sourceUrl = dataUrl,
        pixelsArgb = pixelsArgb,
    )

fun Bitmap.asComposeImageBitmap(): ImageBitmap =
    DomImageBitmap(
        width = width,
        height = height,
        config = ImageBitmapConfig.Argb8888,
        hasAlpha = !isOpaque,
        colorSpace = ColorSpaces.Srgb,
        sourceUrl = ensureDataUrl(),
        pixelsArgb = pixelsArgb,
    )

fun ImageBitmap.asSkiaBitmap(): Bitmap {
    val bmp = Bitmap()
    val w = width.coerceAtLeast(0)
    val h = height.coerceAtLeast(0)
    bmp.allocN32Pixels(w, h, opaque = !hasAlpha)
    val dom = this as? DomImageBitmap
    if (dom != null) {
        dom.pixelsArgb?.let { src ->
            if (src.size == bmp.pixelsArgb.size) {
                src.copyInto(bmp.pixelsArgb)
                bmp.hasExplicitPixels = true
            }
        }
        bmp.dataUrl = dom.sourceUrl
    }
    return bmp
}

fun org.jetbrains.skia.Canvas.asComposeCanvas(): Canvas =
    this.domCanvas ?: DomCanvas()
