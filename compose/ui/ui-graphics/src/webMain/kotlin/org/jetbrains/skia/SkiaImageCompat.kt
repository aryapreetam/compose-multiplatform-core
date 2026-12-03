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

package org.jetbrains.skia

/**
 * Pure-Kotlin compatibility surface matching Skiko's `org.jetbrains.skia` image decoding
 * and raster scaling types referenced by `org.jetbrains.compose.components:components-resources`
 * (`ImageResources.skiko.kt`) without pulling `skiko.wasm` into web bundles.
 */
interface SamplingMode {
    fun _pack(): Long = 0L
    fun _packedInt1(): Int = 0
    fun _packedInt2(): Int = 0

    companion object {
        val DEFAULT: SamplingMode = object : SamplingMode {}
        val LINEAR: SamplingMode = object : SamplingMode {}
        val MITCHELL: SamplingMode = object : SamplingMode {}
        val CATMULL_ROM: SamplingMode = object : SamplingMode {}
    }
}

open class Rect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    companion object {
        fun makeWH(w: Float, h: Float): Rect = Rect(0f, 0f, w, h)
        fun makeXYWH(l: Float, t: Float, w: Float, h: Float): Rect = Rect(l, t, l + w, t + h)
        fun makeLTRB(l: Float, t: Float, r: Float, b: Float): Rect = Rect(l, t, r, b)
    }
}

class Paint() {
    var isAntiAlias: Boolean = true
}

class Image internal constructor(
    val width: Int,
    val height: Int,
    internal val pixelsArgb: IntArray,
    internal val dataUrl: String?,
) {
    companion object {
        fun makeFromEncoded(bytes: ByteArray): Image {
            val decoded = PurePngDecoder.decode(bytes)
            return Image(decoded.width, decoded.height, decoded.pixelsArgb, decoded.dataUrl)
        }
    }
}

class Canvas internal constructor(
    private val targetWidth: Int,
    private val targetHeight: Int,
    internal val pixelsArgb: IntArray,
    private val onDataUrl: (String?) -> Unit,
) {
    fun drawImageRect(image: Image, dst: Rect): Canvas =
        drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), dst, SamplingMode.DEFAULT, null, true)

    fun drawImageRect(image: Image, dst: Rect, paint: Paint?): Canvas =
        drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), dst, SamplingMode.DEFAULT, paint, true)

    fun drawImageRect(image: Image, src: Rect, dst: Rect): Canvas =
        drawImageRect(image, src, dst, SamplingMode.DEFAULT, null, true)

    fun drawImageRect(image: Image, src: Rect, dst: Rect, paint: Paint?): Canvas =
        drawImageRect(image, src, dst, SamplingMode.DEFAULT, paint, true)

    fun drawImageRect(image: Image, src: Rect, dst: Rect, paint: Paint?, strict: Boolean): Canvas =
        drawImageRect(image, src, dst, SamplingMode.DEFAULT, paint, strict)

    fun drawImageRect(
        image: Image,
        src: Rect,
        dst: Rect,
        samplingMode: SamplingMode,
        paint: Paint?,
        strict: Boolean,
    ): Canvas {
        onDataUrl(image.dataUrl)
        val dstW = dst.width.toInt().coerceIn(0, targetWidth)
        val dstH = dst.height.toInt().coerceIn(0, targetHeight)
        if (dstW <= 0 || dstH <= 0 || image.width <= 0 || image.height <= 0) return this
        val srcPixels = image.pixelsArgb
        val dstStartX = dst.left.toInt().coerceAtLeast(0)
        val dstStartY = dst.top.toInt().coerceAtLeast(0)
        val scaleX = src.width / dstW.toFloat()
        val scaleY = src.height / dstH.toFloat()
        for (y in 0 until dstH) {
            val outY = dstStartY + y
            if (outY !in 0 until targetHeight) continue
            val sy = (src.top + y * scaleY).toInt().coerceIn(0, image.height - 1)
            val srcRow = sy * image.width
            val dstRow = outY * targetWidth
            for (x in 0 until dstW) {
                val outX = dstStartX + x
                if (outX !in 0 until targetWidth) continue
                val sx = (src.left + x * scaleX).toInt().coerceIn(0, image.width - 1)
                pixelsArgb[dstRow + outX] = srcPixels[srcRow + sx]
            }
        }
        return this
    }
}

class Surface internal constructor(
    val width: Int,
    val height: Int,
) {
    private val pixelsArgb = IntArray((width.coerceAtLeast(1)) * (height.coerceAtLeast(1)))
    private var lastDataUrl: String? = null

    val canvas: Canvas = Canvas(width.coerceAtLeast(1), height.coerceAtLeast(1), pixelsArgb) { url ->
        if (url != null) lastDataUrl = url
    }

    fun makeImageSnapshot(): Image =
        Image(width.coerceAtLeast(1), height.coerceAtLeast(1), pixelsArgb.copyOf(), lastDataUrl)

    companion object {
        fun makeRasterN32Premul(width: Int, height: Int): Surface =
            Surface(width.coerceAtLeast(1), height.coerceAtLeast(1))
    }
}
