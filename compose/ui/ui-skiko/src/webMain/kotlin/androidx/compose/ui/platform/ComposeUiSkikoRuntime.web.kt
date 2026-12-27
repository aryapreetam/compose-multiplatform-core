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

import androidx.annotation.VisibleForTesting
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.DomGraphics
import androidx.compose.ui.graphics.DomSkiaCompatHost
import androidx.compose.ui.graphics.SkikoGraphicsCompat
import androidx.compose.ui.graphics.SkikoGraphicsCompatRegistry
import androidx.compose.ui.graphics.platform.PlatformGraphicsRegistry
import androidx.compose.ui.graphics.platform.PlatformRenderEffect
import androidx.compose.ui.text.DomText
import androidx.compose.ui.text.platform.PlatformTextRegistry
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.SkiaDomCompatHostRegistry

/**
 * Registers Luta's singleton DOM graphics and text backends with Compose UI's `Platform*Registry`
 * SPIs. Idempotent when re-invoked across HMR hot swaps.
 */
@InternalComposeUiApi
fun registerDomComposeImplementation() {
    PlatformGraphicsRegistry.register(DomGraphics)
    PlatformTextRegistry.register(DomText)
    SkiaDomCompatHostRegistry.register(DomSkiaCompatHost)
    @Suppress("DEPRECATION")
    SkikoGraphicsCompatRegistry.register(DomGraphicsCompatImpl)
}

@InternalComposeUiApi
fun registerSkikoComposeImplementation() {
    registerDomComposeImplementation()
}

@VisibleForTesting
@InternalComposeUiApi
fun clearSkikoComposeImplementation() {
    PlatformGraphicsRegistry.clear()
    PlatformTextRegistry.clear()
    @Suppress("DEPRECATION")
    SkikoGraphicsCompatRegistry.clear()
}

@OptIn(InternalComposeUiApi::class)
@Suppress("DEPRECATION")
private object DomGraphicsCompatImpl : SkikoGraphicsCompat {
    override fun imageFilter(renderEffect: PlatformRenderEffect): ImageFilter = ImageFilter()
}
