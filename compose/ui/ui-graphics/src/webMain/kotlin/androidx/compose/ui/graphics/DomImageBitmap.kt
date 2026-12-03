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

import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import kotlinx.browser.document
import org.jetbrains.skia.PurePngDecoder
import org.w3c.dom.Element

internal actual fun ActualImageBitmap(
    width: Int,
    height: Int,
    config: ImageBitmapConfig,
    hasAlpha: Boolean,
    colorSpace: ColorSpace,
): ImageBitmap = DomImageBitmap(width, height, config, hasAlpha, colorSpace)

internal actual fun createImageBitmap(bytes: ByteArray): ImageBitmap {
    val decoded = PurePngDecoder.decode(bytes)
    return DomImageBitmap(
        width = decoded.width,
        height = decoded.height,
        config = ImageBitmapConfig.Argb8888,
        hasAlpha = true,
        colorSpace = ColorSpaces.Srgb,
        sourceUrl = decoded.dataUrl,
        pixelsArgb = decoded.pixelsArgb
    )
}

class DomImageBitmap(
    override val width: Int,
    override val height: Int,
    override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888,
    override val hasAlpha: Boolean = true,
    override val colorSpace: ColorSpace = ColorSpaces.Srgb,
    var sourceUrl: String? = null,
    var pixelsArgb: IntArray? = null,
) : ImageBitmap {
    var svgBuffer: Element? = null
        internal set

    fun ensureSvgBuffer(): Element {
        val existing = svgBuffer
        if (existing != null) return existing
        val g = document.createElementNS("http://www.w3.org/2000/svg", "g")
        g.setAttribute("data-luta-bitmap-buf", "true")
        svgBuffer = g
        return g
    }

    override fun readPixels(
        buffer: IntArray,
        startX: Int,
        startY: Int,
        width: Int,
        height: Int,
        bufferOffset: Int,
        stride: Int,
    ) {
        val src = pixelsArgb ?: return
        val imgW = this.width
        val imgH = this.height
        if (imgW <= 0 || imgH <= 0 || width <= 0 || height <= 0) return
        val copyW = width.coerceAtMost(imgW - startX)
        val copyH = height.coerceAtMost(imgH - startY)
        if (copyW <= 0 || copyH <= 0) return
        for (row in 0 until copyH) {
            val srcRowOffset = (startY + row) * imgW + startX
            val dstRowOffset = bufferOffset + row * stride
            for (col in 0 until copyW) {
                val dstIdx = dstRowOffset + col
                val srcIdx = srcRowOffset + col
                if (dstIdx in buffer.indices && srcIdx in src.indices) {
                    buffer[dstIdx] = src[srcIdx]
                }
            }
        }
    }

    override fun prepareToDraw() {}
}
