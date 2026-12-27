/*
 * Copyright 2026 The Android Open Source Project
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

package androidx.compose.ui.platform.webgl

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntSize
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.js
import org.khronos.webgl.WebGLFramebuffer
import org.khronos.webgl.WebGLRenderingContext
import org.khronos.webgl.WebGLTexture
import org.w3c.dom.HTMLCanvasElement

private var webGlRenderTargetWarningEmitted: Boolean = false

@OptIn(ExperimentalWasmJsInterop::class)
private fun consoleWarn(msg: String): Unit = js("console.warn(msg)")

private fun emitWebGlRenderTargetWarning() {
    if (webGlRenderTargetWarningEmitted) return
    webGlRenderTargetWarningEmitted = true
    consoleWarn(
        "Luta Engine.DOM: WebGLRenderTarget is not supported in zero-canvas DOM mode. " +
            "Use HtmlElementView({ document.createElement(\"canvas\") as HTMLCanvasElement }) " +
            "or switch to -Pluta.engine=CANVAS."
    )
}

/**
 * Zero-Skia compatibility stub for CMP 1.13's experimental [WebGLRenderTarget].
 * Always returns `null` from [rememberWebGLRenderTarget] on `Engine.DOM` after emitting a one-time
 * `console.warn` directing callers to `HtmlElementView("<canvas>")` or `Engine.CANVAS`.
 */
@ExperimentalComposeUiApi
@Stable
class WebGLRenderTarget internal constructor(
    val htmlCanvas: HTMLCanvasElement,
    val webGLContext: WebGLRenderingContext,
    val framebuffer: WebGLFramebuffer,
    val webGlTexture: WebGLTexture,
) {
    var size: IntSize = IntSize.Zero
        private set

    var generation: Int = 0
        private set

    val painter: Painter = ColorPainter(Color.Transparent)

    var onTextureWillBeInvalidated: (() -> Unit)? = null

    fun render(block: () -> Unit): Boolean = false

    fun markGLStateStale() {}
}

@ExperimentalComposeUiApi
@Composable
fun rememberWebGLRenderTarget(size: IntSize): WebGLRenderTarget? {
    emitWebGlRenderTargetWarning()
    return null
}

@ExperimentalComposeUiApi
@Composable
fun rememberWebGLRenderTarget(size: DpSize): WebGLRenderTarget? {
    emitWebGlRenderTargetWarning()
    return null
}
