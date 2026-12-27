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

@file:OptIn(androidx.compose.ui.InternalComposeUiApi::class)

package org.jetbrains.skia

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Paint as ComposePaint
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.impl.Managed
import org.jetbrains.skia.impl.RefCnt
import org.w3c.dom.Element

/**
 * Pure-Kotlin ABI-compatible surface matching Skiko's `org.jetbrains.skia` image, bitmap,
 * canvas, data, and picture types referenced by `components-resources`, Coil 3 (`coil-core` /
 * `coil-compose`), and Compose Foundation (`DragAndDropSource`), with zero `skiko.wasm`.
 */
interface SamplingMode {
    fun _pack(): Long = 0L
    fun _packedInt1(): Int = 0
    fun _packedInt2(): Int = 0

    companion object {
        val DEFAULT: SamplingMode = FilterMipmap(FilterMode.NEAREST, MipmapMode.NONE)
        val LINEAR: SamplingMode = FilterMipmap(FilterMode.LINEAR, MipmapMode.NONE)
        val MITCHELL: SamplingMode = CubicResampler(1f / 3f, 1f / 3f)
        val CATMULL_ROM: SamplingMode = CubicResampler(0f, 0.5f)
    }
}

enum class FilterMode {
    NEAREST,
    LINEAR,
}

enum class MipmapMode {
    NONE,
    NEAREST,
    LINEAR,
}

data class FilterMipmap(
    val filterMode: FilterMode,
    val mipmapMode: MipmapMode = MipmapMode.NONE,
) : SamplingMode

data class CubicResampler(
    val b: Float,
    val c: Float,
) : SamplingMode

enum class ClipMode {
    DIFFERENCE,
    INTERSECT,
}

enum class PixelGeometry {
    UNKNOWN,
    RGB_H,
    BGR_H,
    RGB_V,
    BGR_V,
}

data class SurfaceProps(
    val isDeviceIndependentFonts: Boolean = false,
    val pixelGeometry: PixelGeometry = PixelGeometry.UNKNOWN,
) {
    constructor(pixelGeometry: PixelGeometry) : this(false, pixelGeometry)

    fun withDeviceIndependentFonts(isDeviceIndependentFonts: Boolean): SurfaceProps =
        copy(isDeviceIndependentFonts = isDeviceIndependentFonts)
}

enum class EncodedImageFormat {
    BMP,
    GIF,
    ICO,
    JPEG,
    PNG,
    WBMP,
    WEBP,
    PKM,
    KTX,
    ASTC,
    DNG,
    HEIF,
}

enum class ColorAlphaType {
    UNKNOWN,
    OPAQUE,
    PREMUL,
    UNPREMUL,
}

enum class ColorType(
    val bytesPerPixel: Int,
    val shiftPerPixel: Int,
) {
    UNKNOWN(0, 0),
    ALPHA_8(1, 0),
    RGB_565(2, 1),
    ARGB_4444(2, 1),
    RGBA_8888(4, 2),
    RGB_888X(4, 2),
    BGRA_8888(4, 2),
    RGBA_1010102(4, 2),
    BGRA_1010102(4, 2),
    RGB_101010X(4, 2),
    BGR_101010X(4, 2),
    BGR_101010X_XR(4, 2),
    BGRA_10101010_XR(8, 3),
    RGBA_10x6(8, 3),
    GRAY_8(1, 0),
    RGBA_F16NORM(8, 3),
    RGBA_F16(8, 3),
    RGBA_F32(16, 4),
    R8G8_UNORM(2, 1),
    A16_FLOAT(2, 1),
    R16G16_FLOAT(4, 2),
    A16_UNORM(2, 1),
    R16G16_UNORM(4, 2),
    R16G16B16A16_UNORM(8, 3);

    val isAlwaysOpaque: Boolean
        get() = this == RGB_565 || this == RGB_888X || this == RGB_101010X ||
            this == BGR_101010X || this == GRAY_8

    fun validateAlphaType(alphaType: ColorAlphaType): ColorAlphaType =
        if (isAlwaysOpaque) ColorAlphaType.OPAQUE else alphaType

    fun computeOffset(x: Int, y: Int, rowBytes: Long): Long =
        y.toLong() * rowBytes + (x.toLong() shl shiftPerPixel)

    companion object {
        var N32: ColorType = BGRA_8888
    }
}

class ColorSpace internal constructor(
    private val name: String,
    val isGammaCloseToSRGB: Boolean = true,
    val isGammaLinear: Boolean = false,
    val isSRGB: Boolean = true,
) : Managed() {
    override fun toString(): String = "ColorSpace($name)"

    companion object {
        val sRGB: ColorSpace = ColorSpace("sRGB", isGammaCloseToSRGB = true, isGammaLinear = false, isSRGB = true)
        val sRGBLinear: ColorSpace = ColorSpace("sRGBLinear", isGammaCloseToSRGB = false, isGammaLinear = true, isSRGB = false)
        val displayP3: ColorSpace = ColorSpace("displayP3", isGammaCloseToSRGB = true, isGammaLinear = false, isSRGB = false)
    }
}

data class ColorInfo(
    val colorType: ColorType,
    val alphaType: ColorAlphaType,
    val colorSpace: ColorSpace?,
) {
    val isOpaque: Boolean get() = alphaType == ColorAlphaType.OPAQUE || colorType.isAlwaysOpaque
    val bytesPerPixel: Int get() = colorType.bytesPerPixel
    val shiftPerPixel: Int get() = colorType.shiftPerPixel
    val isGammaCloseToSRGB: Boolean get() = colorSpace?.isGammaCloseToSRGB ?: false

    fun withColorType(colorType: ColorType): ColorInfo = copy(colorType = colorType)
    fun withAlphaType(alphaType: ColorAlphaType): ColorInfo = copy(alphaType = alphaType)
    fun withColorSpace(colorSpace: ColorSpace?): ColorInfo = copy(colorSpace = colorSpace)

    companion object {
        val DEFAULT: ColorInfo = ColorInfo(ColorType.UNKNOWN, ColorAlphaType.UNKNOWN, null)
    }
}

data class IRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    fun toRect(): Rect = Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

    fun offset(dx: Int, dy: Int): IRect = IRect(left + dx, top + dy, right + dx, bottom + dy)

    fun intersect(other: IRect): IRect? {
        val l = maxOf(left, other.left)
        val t = maxOf(top, other.top)
        val r = minOf(right, other.right)
        val b = minOf(bottom, other.bottom)
        return if (r > l && b > t) IRect(l, t, r, b) else null
    }

    companion object {
        fun makeLTRB(l: Int, t: Int, r: Int, b: Int): IRect = IRect(l, t, r, b)
        fun makeXYWH(l: Int, t: Int, w: Int, h: Int): IRect = IRect(l, t, l + w, t + h)
        fun makeWH(w: Int, h: Int): IRect = IRect(0, 0, w, h)
    }
}

data class ImageInfo(
    val colorInfo: ColorInfo,
    val width: Int,
    val height: Int,
) {
    constructor(
        width: Int,
        height: Int,
        colorType: ColorType,
        alphaType: ColorAlphaType,
        colorSpace: ColorSpace? = null,
    ) : this(ColorInfo(colorType, alphaType, colorSpace), width, height)

    val colorType: ColorType get() = colorInfo.colorType
    val colorAlphaType: ColorAlphaType get() = colorInfo.alphaType
    val colorSpace: ColorSpace? get() = colorInfo.colorSpace
    val isEmpty: Boolean get() = width <= 0 || height <= 0
    val isOpaque: Boolean get() = colorInfo.isOpaque
    val bounds: IRect get() = IRect.makeWH(width, height)
    val bytesPerPixel: Int get() = colorInfo.bytesPerPixel
    val shiftPerPixel: Int get() = colorInfo.shiftPerPixel
    val minRowBytes: Int get() = width * bytesPerPixel
    val isGammaCloseToSRGB: Boolean get() = colorInfo.isGammaCloseToSRGB

    fun computeByteSize(rowBytes: Int): Int =
        if (height <= 0) 0 else (height - 1) * rowBytes + minRowBytes

    fun computeMinByteSize(): Int = computeByteSize(minRowBytes)

    fun withWidth(width: Int): ImageInfo = copy(width = width)
    fun withHeight(height: Int): ImageInfo = copy(height = height)
    fun withWidthHeight(width: Int, height: Int): ImageInfo = copy(width = width, height = height)
    fun withColorInfo(colorInfo: ColorInfo): ImageInfo = copy(colorInfo = colorInfo)
    fun withColorType(colorType: ColorType): ImageInfo = copy(colorInfo = colorInfo.withColorType(colorType))
    fun withColorAlphaType(alphaType: ColorAlphaType): ImageInfo = copy(colorInfo = colorInfo.withAlphaType(alphaType))
    fun withColorSpace(colorSpace: ColorSpace?): ImageInfo = copy(colorInfo = colorInfo.withColorSpace(colorSpace))

    companion object {
        val DEFAULT: ImageInfo = ImageInfo(ColorInfo.DEFAULT, 0, 0)

        fun makeN32(width: Int, height: Int, alphaType: ColorAlphaType): ImageInfo =
            ImageInfo(width, height, ColorType.N32, alphaType, null)

        fun makeN32(width: Int, height: Int, alphaType: ColorAlphaType, colorSpace: ColorSpace?): ImageInfo =
            ImageInfo(width, height, ColorType.N32, alphaType, colorSpace)

        fun makeS32(width: Int, height: Int, alphaType: ColorAlphaType): ImageInfo =
            ImageInfo(width, height, ColorType.N32, alphaType, ColorSpace.sRGB)

        fun makeN32Premul(width: Int, height: Int): ImageInfo =
            ImageInfo(width, height, ColorType.N32, ColorAlphaType.PREMUL, null)

        fun makeN32Premul(width: Int, height: Int, colorSpace: ColorSpace?): ImageInfo =
            ImageInfo(width, height, ColorType.N32, ColorAlphaType.PREMUL, colorSpace)

        fun makeA8(width: Int, height: Int): ImageInfo =
            ImageInfo(width, height, ColorType.ALPHA_8, ColorAlphaType.PREMUL, null)

        fun makeUnknown(width: Int, height: Int): ImageInfo =
            ImageInfo(width, height, ColorType.UNKNOWN, ColorAlphaType.UNKNOWN, null)
    }
}

interface IHasImageInfo {
    val imageInfo: ImageInfo
    val width: Int get() = imageInfo.width
    val height: Int get() = imageInfo.height
    val colorInfo: ColorInfo get() = imageInfo.colorInfo
    val colorType: ColorType get() = imageInfo.colorType
    val alphaType: ColorAlphaType get() = imageInfo.colorAlphaType
    val colorSpace: ColorSpace? get() = imageInfo.colorSpace
    val bytesPerPixel: Int get() = imageInfo.bytesPerPixel
    val shiftPerPixel: Int get() = imageInfo.shiftPerPixel
    val isEmpty: Boolean get() = imageInfo.isEmpty
    val isOpaque: Boolean get() = imageInfo.isOpaque
}

data class Point(
    val x: Float,
    val y: Float,
) {
    val isEmpty: Boolean get() = x <= 0f || y <= 0f
    fun offset(dx: Float, dy: Float): Point = Point(x + dx, y + dy)
    fun offset(vec: Point): Point = Point(x + vec.x, y + vec.y)
    fun scale(scale: Float): Point = Point(x * scale, y * scale)
    fun scale(sx: Float, sy: Float): Point = Point(x * sx, y * sy)

    companion object {
        val ZERO: Point = Point(0f, 0f)
    }
}

data class IPoint(
    val x: Int,
    val y: Int,
) {
    companion object {
        val ZERO: IPoint = IPoint(0, 0)
    }
}

enum class EncodedOrigin {
    UNUSED,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_RIGHT,
    BOTTOM_LEFT,
    LEFT_TOP,
    RIGHT_TOP,
    RIGHT_BOTTOM,
    LEFT_BOTTOM,
}

enum class AnimationDisposalMode {
    UNUSED,
    KEEP,
    RESTORE_BG_COLOR,
    RESTORE_PREVIOUS,
}

enum class BlendMode {
    CLEAR,
    SRC,
    DST,
    SRC_OVER,
    DST_OVER,
    SRC_IN,
    DST_IN,
    SRC_OUT,
    DST_OUT,
    SRC_ATOP,
    DST_ATOP,
    XOR,
    PLUS,
    MODULATE,
    SCREEN,
    OVERLAY,
    DARKEN,
    LIGHTEN,
    COLOR_DODGE,
    COLOR_BURN,
    HARD_LIGHT,
    SOFT_LIGHT,
    DIFFERENCE,
    EXCLUSION,
    MULTIPLY,
    HUE,
    SATURATION,
    COLOR,
    LUMINOSITY,
}

data class AnimationFrameInfo(
    var requiredFrame: Int = -1,
    var duration: Int = 0,
    var isFullyReceived: Boolean = true,
    var alphaType: ColorAlphaType = ColorAlphaType.PREMUL,
    var isHasAlphaWithinBounds: Boolean = true,
    var disposalMethod: AnimationDisposalMode = AnimationDisposalMode.KEEP,
    var blendMode: BlendMode = BlendMode.SRC_OVER,
    val frameRect: IRect = IRect.makeWH(0, 0),
)

class Codec internal constructor(
    private val decodedImage: Image,
    val encodedImageFormat: EncodedImageFormat,
) : Managed(), IHasImageInfo {
    override val imageInfo: ImageInfo get() = decodedImage.imageInfo
    val size: IPoint get() = IPoint(width, height)
    val encodedOrigin: EncodedOrigin get() = EncodedOrigin.TOP_LEFT
    val frameCount: Int get() = 1
    val repetitionCount: Int get() = 0

    fun getFrameInfo(frame: Int): AnimationFrameInfo =
        AnimationFrameInfo(frameRect = IRect.makeWH(width, height))

    val framesInfo: Array<AnimationFrameInfo>
        get() = arrayOf(getFrameInfo(0))

    fun readPixels(): Bitmap = Bitmap.makeFromImage(decodedImage)

    fun readPixels(bitmap: Bitmap): Codec {
        decodedImage.readPixels(bitmap)
        return this
    }

    fun readPixels(bitmap: Bitmap, frame: Int): Codec = readPixels(bitmap)

    fun readPixels(bitmap: Bitmap, frame: Int, priorFrame: Int): Codec = readPixels(bitmap)

    companion object {
        fun makeFromData(data: Data?): Codec {
            val bytes = data?.bytes ?: ByteArray(0)
            val img = Image.makeFromEncoded(bytes)
            val fmt = detectFormat(bytes)
            return Codec(img, fmt)
        }

        private fun detectFormat(b: ByteArray): EncodedImageFormat = when {
            b.size >= 8 && (b[0].toInt() and 0xFF) == 0x89 && b[1].toInt() == 0x50 -> EncodedImageFormat.PNG
            b.size >= 2 && (b[0].toInt() and 0xFF) == 0xFF && (b[1].toInt() and 0xFF) == 0xD8 -> EncodedImageFormat.JPEG
            b.size >= 3 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() -> EncodedImageFormat.GIF
            b.size >= 12 && b[0] == 'R'.code.toByte() && b[8] == 'W'.code.toByte() -> EncodedImageFormat.WEBP
            else -> EncodedImageFormat.PNG
        }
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

value class Matrix33(val mat: FloatArray) {
    companion object {
        val IDENTITY: Matrix33 = Matrix33(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f))
    }
}

abstract class BBHFactory : Managed()

class Data internal constructor(
    private val backingBytes: ByteArray,
) : Managed() {
    val size: Int get() = backingBytes.size
    val bytes: ByteArray get() = backingBytes.copyOf()

    fun getBytes(offset: Int, length: Int): ByteArray {
        val start = offset.coerceIn(0, backingBytes.size)
        val end = (start + length).coerceIn(start, backingBytes.size)
        return backingBytes.copyOfRange(start, end)
    }

    fun makeSubset(offset: Int, length: Int): Data = Data(getBytes(offset, length))
    fun makeCopy(): Data = Data(backingBytes.copyOf())

    companion object {
        fun makeFromBytes(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): Data {
            val start = offset.coerceIn(0, bytes.size)
            val end = (start + length).coerceIn(start, bytes.size)
            return Data(bytes.copyOfRange(start, end))
        }

        fun makeEmpty(): Data = Data(ByteArray(0))
    }
}

class Paint() : Managed() {
    var isAntiAlias: Boolean = true
    var isDither: Boolean = false
    var color: Int = 0xFF000000.toInt()
    var alpha: Int
        get() = (color ushr 24) and 0xFF
        set(value) {
            color = (color and 0x00FFFFFF) or ((value and 0xFF) shl 24)
        }
    var alphaf: Float
        get() = alpha / 255f
        set(value) {
            alpha = (value.coerceIn(0f, 1f) * 255f).toInt()
        }
}

class Bitmap() : Managed(), IHasImageInfo {
    private var _imageInfo: ImageInfo = ImageInfo.DEFAULT
    override val imageInfo: ImageInfo get() = _imageInfo

    internal var pixelsArgb: IntArray = IntArray(0)
    internal var dataUrl: String? = null
    internal var hasExplicitPixels: Boolean = false

    @InternalComposeUiApi
    var compatPixelsArgb: IntArray
        get() = pixelsArgb
        set(value) {
            pixelsArgb = value
        }

    @InternalComposeUiApi
    var compatDataUrl: String?
        get() = dataUrl
        set(value) {
            dataUrl = value
        }

    @InternalComposeUiApi
    var compatHasExplicitPixels: Boolean
        get() = hasExplicitPixels
        set(value) {
            hasExplicitPixels = value
        }
    private var _isImmutable: Boolean = false
    private var _rowBytes: Int = 0

    val rowBytes: Int get() = if (_rowBytes > 0) _rowBytes else _imageInfo.minRowBytes
    val rowBytesAsPixels: Int get() = if (bytesPerPixel > 0) rowBytes / bytesPerPixel else 0
    val isNull: Boolean get() = pixelsArgb.isEmpty() && dataUrl == null
    val drawsNothing: Boolean get() = isEmpty || isNull
    val isImmutable: Boolean get() = _isImmutable
    val isReadyToDraw: Boolean get() = !drawsNothing
    val bounds: IRect get() = _imageInfo.bounds

    fun computeByteSize(): Int = _imageInfo.computeByteSize(rowBytes)

    fun setImmutable(): Bitmap {
        _isImmutable = true
        return this
    }

    fun setAlphaType(alphaType: ColorAlphaType): Boolean {
        _imageInfo = _imageInfo.withColorAlphaType(alphaType)
        return true
    }

    fun reset(): Bitmap {
        _imageInfo = ImageInfo.DEFAULT
        pixelsArgb = IntArray(0)
        dataUrl = null
        hasExplicitPixels = false
        _isImmutable = false
        _rowBytes = 0
        return this
    }

    fun setImageInfo(imageInfo: ImageInfo, rowBytes: Int = 0): Boolean {
        _imageInfo = imageInfo
        _rowBytes = if (rowBytes > 0) rowBytes else imageInfo.minRowBytes
        return true
    }

    fun allocN32Pixels(width: Int, height: Int, opaque: Boolean = false): Boolean {
        val alphaType = if (opaque) ColorAlphaType.OPAQUE else ColorAlphaType.PREMUL
        return allocPixels(ImageInfo.makeN32(width, height, alphaType))
    }

    fun allocPixels(imageInfo: ImageInfo, rowBytes: Int): Boolean {
        _imageInfo = imageInfo
        _rowBytes = if (rowBytes > 0) rowBytes else imageInfo.minRowBytes
        val count = (imageInfo.width.coerceAtLeast(0)) * (imageInfo.height.coerceAtLeast(0))
        pixelsArgb = IntArray(count)
        return true
    }

    fun allocPixels(imageInfo: ImageInfo): Boolean = allocPixels(imageInfo, imageInfo.minRowBytes)

    fun allocPixels(): Boolean = allocPixels(_imageInfo, rowBytes)

    fun installPixels(pixels: ByteArray?): Boolean =
        installPixels(_imageInfo, pixels, rowBytes)

    fun installPixels(imageInfo: ImageInfo, pixels: ByteArray?, rowBytes: Int): Boolean {
        _imageInfo = imageInfo
        _rowBytes = if (rowBytes > 0) rowBytes else imageInfo.minRowBytes
        val w = imageInfo.width.coerceAtLeast(0)
        val h = imageInfo.height.coerceAtLeast(0)
        val out = IntArray(w * h)
        if (pixels != null && w > 0 && h > 0) {
            val isRgba = imageInfo.colorType == ColorType.RGBA_8888 || imageInfo.colorType == ColorType.RGB_888X
            val bpp = imageInfo.bytesPerPixel.coerceAtLeast(1)
            for (y in 0 until h) {
                val srcRow = y * _rowBytes
                val dstRow = y * w
                for (x in 0 until w) {
                    val off = srcRow + x * bpp
                    if (off + 3 < pixels.size) {
                        val c0 = pixels[off].toInt() and 0xFF
                        val c1 = pixels[off + 1].toInt() and 0xFF
                        val c2 = pixels[off + 2].toInt() and 0xFF
                        val c3 = pixels[off + 3].toInt() and 0xFF
                        out[dstRow + x] = if (isRgba) {
                            (c3 shl 24) or (c0 shl 16) or (c1 shl 8) or c2
                        } else {
                            // BGRA_8888 (N32 default)
                            (c3 shl 24) or (c2 shl 16) or (c1 shl 8) or c0
                        }
                    }
                }
            }
            hasExplicitPixels = true
            dataUrl = null
        }
        pixelsArgb = out
        return true
    }

    fun readPixels(
        dstInfo: ImageInfo = _imageInfo,
        dstRowBytes: Int = dstInfo.minRowBytes,
        srcX: Int = 0,
        srcY: Int = 0,
    ): ByteArray? {
        val w = dstInfo.width.coerceAtLeast(0)
        val h = dstInfo.height.coerceAtLeast(0)
        if (w == 0 || h == 0) return ByteArray(0)
        val rb = if (dstRowBytes > 0) dstRowBytes else dstInfo.minRowBytes
        val out = ByteArray(dstInfo.computeByteSize(rb).coerceAtLeast(h * rb))
        val isRgba = dstInfo.colorType == ColorType.RGBA_8888 || dstInfo.colorType == ColorType.RGB_888X
        val bpp = dstInfo.bytesPerPixel.coerceAtLeast(4)
        for (y in 0 until h) {
            val sy = srcY + y
            if (sy !in 0 until height) continue
            val dstRow = y * rb
            val srcRow = sy * width
            for (x in 0 until w) {
                val sx = srcX + x
                if (sx !in 0 until width) continue
                val argb = pixelsArgb.getOrElse(srcRow + sx) { 0 }
                val a = (argb ushr 24) and 0xFF
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                val off = dstRow + x * bpp
                if (off + 3 < out.size) {
                    if (isRgba) {
                        out[off] = r.toByte()
                        out[off + 1] = g.toByte()
                        out[off + 2] = b.toByte()
                        out[off + 3] = a.toByte()
                    } else {
                        out[off] = b.toByte()
                        out[off + 1] = g.toByte()
                        out[off + 2] = r.toByte()
                        out[off + 3] = a.toByte()
                    }
                }
            }
        }
        return out
    }

    fun erase(color: Int): Bitmap {
        pixelsArgb.fill(color)
        hasExplicitPixels = true
        dataUrl = null
        return this
    }

    fun getColor(x: Int, y: Int): Int =
        if (x in 0 until width && y in 0 until height) pixelsArgb.getOrElse(y * width + x) { 0 } else 0

    fun notifyPixelsChanged(): Bitmap = this

    fun makeClone(): Bitmap {
        val clone = Bitmap()
        clone._imageInfo = _imageInfo
        clone._rowBytes = _rowBytes
        clone.pixelsArgb = pixelsArgb.copyOf()
        clone.dataUrl = dataUrl
        clone.hasExplicitPixels = hasExplicitPixels
        return clone
    }

    internal fun ensureDataUrl(): String? {
        dataUrl?.let { return it }
        if (!hasExplicitPixels || width <= 0 || height <= 0 || pixelsArgb.isEmpty()) return null
        val generated = PurePngDecoder.encodeArgbToPngDataUrl(width, height, pixelsArgb)
        dataUrl = generated
        return generated
    }

    companion object {
        fun makeFromImage(image: Image): Bitmap {
            val bmp = Bitmap()
            bmp._imageInfo = image.imageInfo
            bmp._rowBytes = image.imageInfo.minRowBytes
            bmp.pixelsArgb = image.pixelsArgb.copyOf()
            bmp.dataUrl = image.dataUrl
            bmp.hasExplicitPixels = image.hasExplicitPixels
            return bmp
        }
    }
}

class Image internal constructor(
    override val width: Int,
    override val height: Int,
    internal val pixelsArgb: IntArray,
    internal val dataUrl: String?,
    internal val encodedBytes: ByteArray? = null,
    internal val hasExplicitPixels: Boolean = false,
) : RefCnt(), IHasImageInfo {
    override val imageInfo: ImageInfo = ImageInfo.makeN32Premul(width, height)

    @InternalComposeUiApi
    val compatPixelsArgb: IntArray
        get() = pixelsArgb

    @InternalComposeUiApi
    fun ensureDataUrl(): String? {
        dataUrl?.let { return it }
        if (!hasExplicitPixels || width <= 0 || height <= 0 || pixelsArgb.isEmpty()) return null
        return PurePngDecoder.encodeArgbToPngDataUrl(width, height, pixelsArgb)
    }

    fun readPixels(dst: Bitmap, srcX: Int = 0, srcY: Int = 0): Boolean {
        val dstW = dst.width
        val dstH = dst.height
        if (dstW <= 0 || dstH <= 0) return false
        if (dst.pixelsArgb.size < dstW * dstH) {
            dst.pixelsArgb = IntArray(dstW * dstH)
        }
        if (srcX == 0 && srcY == 0 && dstW == width && dstH == height && dataUrl != null) {
            dst.dataUrl = dataUrl
        }
        for (y in 0 until dstH) {
            val sy = srcY + y
            if (sy !in 0 until height) continue
            val srcRow = sy * width
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                val sx = srcX + x
                if (sx !in 0 until width) continue
                dst.pixelsArgb[dstRow + x] = pixelsArgb.getOrElse(srcRow + sx) { 0 }
            }
        }
        dst.hasExplicitPixels = hasExplicitPixels
        return true
    }

    fun encodeToData(
        format: EncodedImageFormat = EncodedImageFormat.PNG,
        quality: Int = 100,
    ): Data? {
        encodedBytes?.let { return Data.makeFromBytes(it) }
        if (width <= 0 || height <= 0) return Data.makeEmpty()
        return Data.makeFromBytes(PurePngDecoder.encodeArgbToPngBytes(width, height, pixelsArgb))
    }

    companion object {
        fun makeFromEncoded(bytes: ByteArray): Image {
            val decoded = PurePngDecoder.decode(bytes)
            return Image(
                width = decoded.width,
                height = decoded.height,
                pixelsArgb = decoded.pixelsArgb,
                dataUrl = decoded.dataUrl,
                encodedBytes = bytes,
                hasExplicitPixels = true,
            )
        }

        fun makeFromBitmap(bitmap: Bitmap): Image =
            Image(
                width = bitmap.width,
                height = bitmap.height,
                pixelsArgb = bitmap.pixelsArgb.copyOf(),
                dataUrl = bitmap.ensureDataUrl(),
                hasExplicitPixels = bitmap.hasExplicitPixels,
            )

        fun makeRaster(imageInfo: ImageInfo, bytes: ByteArray, rowBytes: Int): Image {
            val bmp = Bitmap()
            bmp.installPixels(imageInfo, bytes, rowBytes)
            return makeFromBitmap(bmp)
        }

        fun makeRaster(imageInfo: ImageInfo, data: Data, rowBytes: Int): Image =
            makeRaster(imageInfo, data.bytes, rowBytes)
    }
}

class Picture internal constructor(
    internal val recordedSvg: Element?,
    internal val width: Float = 0f,
    internal val height: Float = 0f,
) : RefCnt() {
    fun playback(canvas: Canvas, abort: (() -> Boolean)? = null): Picture {
        if (abort?.invoke() == true) return this
        canvas.drawPicture(this)
        return this
    }
}

class PictureRecorder() : Managed() {
    private var recordingBuffer: Element? = null
    private var _recordingCanvas: Canvas? = null
    private var recordedBounds: Rect = Rect.makeWH(0f, 0f)

    val recordingCanvas: Canvas? get() = _recordingCanvas

    @OptIn(InternalComposeUiApi::class)
    fun beginRecording(bounds: Rect, bbhFactory: BBHFactory? = null): Canvas {
        recordedBounds = bounds
        val host = SkiaDomCompatHostRegistry.current()
        if (host != null) {
            val (buffer, composeCanvas) = host.createSvgBufferCanvas()
            recordingBuffer = buffer
            val canvas = Canvas(composeCanvas)
            _recordingCanvas = canvas
            return canvas
        }
        recordingBuffer = null
        val canvas = Canvas(0, 0, IntArray(0)) {}
        _recordingCanvas = canvas
        return canvas
    }

    fun beginRecording(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        bbhFactory: BBHFactory? = null,
    ): Canvas = beginRecording(Rect.makeLTRB(left, top, right, bottom), bbhFactory)

    fun finishRecordingAsPicture(): Picture {
        val pic = Picture(recordingBuffer, recordedBounds.width, recordedBounds.height)
        recordingBuffer = null
        _recordingCanvas = null
        return pic
    }

    fun finishRecordingAsPicture(cull: Rect): Picture = finishRecordingAsPicture()
    fun finishRecordingAsPicture(left: Float, top: Float, right: Float, bottom: Float): Picture = finishRecordingAsPicture()
}

class Canvas : Managed {
    internal val domCanvas: ComposeCanvas?

    @InternalComposeUiApi
    val compatComposeCanvas: ComposeCanvas?
        get() = domCanvas
    private val targetBitmap: Bitmap?
    private val targetWidth: Int
    private val targetHeight: Int
    internal val pixelsArgb: IntArray?
    private val onDataUrl: ((String?) -> Unit)?
    private var saveDepth: Int = 1

    internal fun applyExternalDataUrl(url: String?) {
        if (url != null) {
            onDataUrl?.invoke(url)
        }
    }

    constructor(bitmap: Bitmap, surfaceProps: SurfaceProps = SurfaceProps()) {
        this.domCanvas = null
        this.targetBitmap = bitmap
        this.targetWidth = bitmap.width
        this.targetHeight = bitmap.height
        this.pixelsArgb = bitmap.pixelsArgb
        this.onDataUrl = { url -> if (url != null) bitmap.dataUrl = url }
    }

    @InternalComposeUiApi
    constructor(domCanvas: ComposeCanvas) {
        this.domCanvas = domCanvas
        this.targetBitmap = null
        this.targetWidth = 0
        this.targetHeight = 0
        this.pixelsArgb = null
        this.onDataUrl = null
    }

    internal constructor(
        targetWidth: Int,
        targetHeight: Int,
        pixelsArgb: IntArray,
        onDataUrl: (String?) -> Unit,
    ) {
        this.domCanvas = null
        this.targetBitmap = null
        this.targetWidth = targetWidth
        this.targetHeight = targetHeight
        this.pixelsArgb = pixelsArgb
        this.onDataUrl = onDataUrl
    }

    fun save(): Int {
        domCanvas?.save()
        return saveDepth++
    }

    fun restore(): Canvas {
        if (saveDepth > 1) {
            saveDepth--
            domCanvas?.restore()
        }
        return this
    }

    fun restoreToCount(saveCount: Int): Canvas {
        while (saveDepth > saveCount && saveDepth > 1) {
            restore()
        }
        return this
    }

    fun translate(dx: Float, dy: Float): Canvas {
        domCanvas?.translate(dx, dy)
        return this
    }

    fun scale(sx: Float, sy: Float): Canvas {
        domCanvas?.scale(sx, sy)
        return this
    }

    fun clipRect(r: Rect, mode: ClipMode = ClipMode.INTERSECT, antiAlias: Boolean = false): Canvas {
        val op = if (mode == ClipMode.DIFFERENCE) {
            androidx.compose.ui.graphics.ClipOp.Difference
        } else {
            androidx.compose.ui.graphics.ClipOp.Intersect
        }
        domCanvas?.clipRect(r.left, r.top, r.right, r.bottom, op)
        return this
    }

    fun clipRect(r: Rect, antiAlias: Boolean): Canvas = clipRect(r, ClipMode.INTERSECT, antiAlias)

    fun clipRect(left: Float, top: Float, right: Float, bottom: Float, mode: ClipMode = ClipMode.INTERSECT, antiAlias: Boolean = false): Canvas =
        clipRect(Rect(left, top, right, bottom), mode, antiAlias)

    fun readPixels(bitmap: Bitmap, x: Int, y: Int): Boolean {
        val srcPixels = targetBitmap?.pixelsArgb ?: pixelsArgb ?: return false
        val effW = targetBitmap?.width ?: targetWidth
        val effH = targetBitmap?.height ?: targetHeight
        val dstW = bitmap.width
        val dstH = bitmap.height
        if (dstW <= 0 || dstH <= 0 || effW <= 0 || effH <= 0) return false
        if (bitmap.pixelsArgb.size < dstW * dstH) {
            bitmap.pixelsArgb = IntArray(dstW * dstH)
        }
        if (x == 0 && y == 0 && dstW == effW && dstH == effH && targetBitmap?.dataUrl != null) {
            bitmap.dataUrl = targetBitmap.dataUrl
        }
        for (row in 0 until dstH) {
            val sy = y + row
            if (sy !in 0 until effH) continue
            val srcRow = sy * effW
            val dstRow = row * dstW
            for (col in 0 until dstW) {
                val sx = x + col
                if (sx !in 0 until effW) continue
                val srcIdx = srcRow + sx
                val dstIdx = dstRow + col
                if (srcIdx in srcPixels.indices && dstIdx in bitmap.pixelsArgb.indices) {
                    bitmap.pixelsArgb[dstIdx] = srcPixels[srcIdx]
                }
            }
        }
        bitmap.hasExplicitPixels = true
        return true
    }

    fun writePixels(bitmap: Bitmap, x: Int, y: Int): Boolean {
        val dc = domCanvas
        if (dc != null) {
            val img = Image.makeFromBitmap(bitmap)
            drawImage(img, x.toFloat(), y.toFloat())
            return true
        }
        val dstPixels = targetBitmap?.pixelsArgb ?: pixelsArgb ?: return false
        val effW = targetBitmap?.width ?: targetWidth
        val effH = targetBitmap?.height ?: targetHeight
        val srcW = bitmap.width
        val srcH = bitmap.height
        if (srcW <= 0 || srcH <= 0 || effW <= 0 || effH <= 0) return false
        if (x == 0 && y == 0 && srcW == effW && srcH == effH && bitmap.dataUrl != null) {
            onDataUrl?.invoke(bitmap.dataUrl)
        }
        for (row in 0 until srcH) {
            val dy = y + row
            if (dy !in 0 until effH) continue
            val srcRow = row * srcW
            val dstRow = dy * effW
            for (col in 0 until srcW) {
                val dx = x + col
                if (dx !in 0 until effW) continue
                val srcIdx = srcRow + col
                val dstIdx = dstRow + dx
                if (srcIdx in bitmap.pixelsArgb.indices && dstIdx in dstPixels.indices) {
                    dstPixels[dstIdx] = bitmap.pixelsArgb[srcIdx]
                }
            }
        }
        targetBitmap?.hasExplicitPixels = true
        return true
    }

    @OptIn(InternalComposeUiApi::class)
    fun drawPicture(picture: Picture, matrix: Matrix33? = null, paint: Paint? = null): Canvas {
        val target = domCanvas ?: return this
        val svg = picture.recordedSvg ?: return this
        if (svg.childElementCount <= 0) return this
        val host = SkiaDomCompatHostRegistry.current() ?: return this
        val bmp = host.createSvgImageBitmap(
            width = picture.width.toInt().coerceAtLeast(1),
            height = picture.height.toInt().coerceAtLeast(1),
            svgBuffer = svg,
        )
        val composePaint = ComposePaint().apply {
            if (paint != null) alpha = paint.alphaf
        }
        target.drawImageRect(
            image = bmp,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(bmp.width, bmp.height),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(bmp.width, bmp.height),
            paint = composePaint,
        )
        return this
    }

    fun drawImage(image: Image, left: Float, top: Float): Canvas =
        drawImage(image, left, top, null)

    fun drawImage(image: Image, left: Float, top: Float, paint: Paint?): Canvas =
        drawImageRect(
            image = image,
            src = Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
            dst = Rect.makeXYWH(left, top, image.width.toFloat(), image.height.toFloat()),
            samplingMode = SamplingMode.DEFAULT,
            paint = paint,
            strict = true,
        )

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
        srcLeft: Float,
        srcTop: Float,
        srcRight: Float,
        srcBottom: Float,
        dstLeft: Float,
        dstTop: Float,
        dstRight: Float,
        dstBottom: Float,
        samplingMode: SamplingMode = SamplingMode.DEFAULT,
        paint: Paint? = null,
        strict: Boolean = true,
    ): Canvas = drawImageRect(
        image = image,
        src = Rect(srcLeft, srcTop, srcRight, srcBottom),
        dst = Rect(dstLeft, dstTop, dstRight, dstBottom),
        samplingMode = samplingMode,
        paint = paint,
        strict = strict,
    )

    @OptIn(InternalComposeUiApi::class)
    fun drawImageRect(
        image: Image,
        src: Rect,
        dst: Rect,
        samplingMode: SamplingMode,
        paint: Paint?,
        strict: Boolean,
    ): Canvas {
        val dc = domCanvas
        if (dc != null) {
            val host = SkiaDomCompatHostRegistry.current() ?: return this
            val bmp = host.createRasterImageBitmap(
                width = image.width,
                height = image.height,
                sourceUrl = image.dataUrl,
                pixelsArgb = image.pixelsArgb,
            )
            val composePaint = ComposePaint().apply {
                if (paint != null) alpha = paint.alphaf
            }
            dc.drawImageRect(
                image = bmp,
                srcOffset = IntOffset(src.left.toInt(), src.top.toInt()),
                srcSize = IntSize(src.width.toInt().coerceAtLeast(1), src.height.toInt().coerceAtLeast(1)),
                dstOffset = IntOffset(dst.left.toInt(), dst.top.toInt()),
                dstSize = IntSize(dst.width.toInt().coerceAtLeast(1), dst.height.toInt().coerceAtLeast(1)),
                paint = composePaint,
            )
            return this
        }

        onDataUrl?.invoke(image.dataUrl)
        val dstPixels = targetBitmap?.pixelsArgb ?: pixelsArgb ?: return this
        val effW = targetBitmap?.width ?: targetWidth
        val effH = targetBitmap?.height ?: targetHeight
        val dstW = dst.width.toInt().coerceIn(0, effW)
        val dstH = dst.height.toInt().coerceIn(0, effH)
        if (dstW <= 0 || dstH <= 0 || image.width <= 0 || image.height <= 0) return this
        val srcPixels = image.pixelsArgb
        if (srcPixels.isEmpty() || dstPixels.isEmpty()) return this
        val dstStartX = dst.left.toInt().coerceAtLeast(0)
        val dstStartY = dst.top.toInt().coerceAtLeast(0)
        val scaleX = src.width / dstW.toFloat()
        val scaleY = src.height / dstH.toFloat()
        for (y in 0 until dstH) {
            val outY = dstStartY + y
            if (outY !in 0 until effH) continue
            val sy = (src.top + y * scaleY).toInt().coerceIn(0, image.height - 1)
            val srcRow = sy * image.width
            val dstRow = outY * effW
            for (x in 0 until dstW) {
                val outX = dstStartX + x
                if (outX !in 0 until effW) continue
                val sx = (src.left + x * scaleX).toInt().coerceIn(0, image.width - 1)
                val srcIdx = srcRow + sx
                val dstIdx = dstRow + outX
                if (srcIdx in srcPixels.indices && dstIdx in dstPixels.indices) {
                    dstPixels[dstIdx] = srcPixels[srcIdx]
                }
            }
        }
        targetBitmap?.hasExplicitPixels = image.hasExplicitPixels
        return this
    }
}

class Surface internal constructor(
    val width: Int,
    val height: Int,
) : RefCnt() {
    private val pixelsArgb = IntArray((width.coerceAtLeast(1)) * (height.coerceAtLeast(1)))
    private var lastDataUrl: String? = null

    val canvas: Canvas = Canvas(width.coerceAtLeast(1), height.coerceAtLeast(1), pixelsArgb) { url ->
        if (url != null) lastDataUrl = url
    }

    fun makeImageSnapshot(): Image =
        Image(width.coerceAtLeast(1), height.coerceAtLeast(1), pixelsArgb.copyOf(), lastDataUrl, hasExplicitPixels = true)

    companion object {
        fun makeRasterN32Premul(width: Int, height: Int): Surface =
            Surface(width.coerceAtLeast(1), height.coerceAtLeast(1))
    }
}
