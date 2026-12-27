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

import org.jetbrains.skia.impl.Managed

/**
 * Minimal pure-Kotlin Skia ABI stubs required by CMP 1.13 `ui-graphics` and `ui-skiko`
 * web signatures without linking `skiko.wasm`.
 */
open class ImageFilter() : Managed()

open class ColorFilter() : Managed()

open class Shader() : Managed()

open class Path() : Managed()

open class PathEffect() : Managed()

open class PathMeasure() : Managed()

open class Typeface(
    val familyName: String = "",
) : Managed()

open class RRect(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    val radii: FloatArray,
) : Rect(left, top, right, bottom) {
    companion object {
        fun makeComplexLTRB(
            l: Float,
            t: Float,
            r: Float,
            b: Float,
            radii: FloatArray,
        ): RRect = RRect(l, t, r, b, radii)
    }
}

enum class SurfaceOrigin {
    TOP_LEFT,
    BOTTOM_LEFT,
}

open class BackendTexture internal constructor() : Managed()

open class DirectContext internal constructor() : Managed() {
    fun resetAll() {}
}

/**
 * Runtime hook supplied by Luta's `ui-skiko` backend so pure-Kotlin `org.jetbrains.skia`
 * compatibility classes in `ui-graphics` stay decoupled from concrete DOM classes (`DomCanvas`,
 * `DomImageBitmap`, `DomPaint`) and browser globals.
 */
@androidx.compose.ui.InternalComposeUiApi
interface SkiaDomCompatHost {
    fun createSvgBufferCanvas(): Pair<org.w3c.dom.Element, androidx.compose.ui.graphics.Canvas>

    fun createSvgImageBitmap(
        width: Int,
        height: Int,
        svgBuffer: org.w3c.dom.Element,
    ): androidx.compose.ui.graphics.ImageBitmap

    fun createRasterImageBitmap(
        width: Int,
        height: Int,
        sourceUrl: String?,
        pixelsArgb: IntArray?,
    ): androidx.compose.ui.graphics.ImageBitmap
}

@androidx.compose.ui.InternalComposeUiApi
object SkiaDomCompatHostRegistry {
    @kotlin.concurrent.Volatile
    private var host: SkiaDomCompatHost? = null

    fun register(value: SkiaDomCompatHost) {
        host = value
    }

    internal fun current(): SkiaDomCompatHost? = host
}

