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
@file:OptIn(
    androidx.compose.ui.text.ExperimentalTextApi::class,
    androidx.compose.ui.InternalComposeUiApi::class,
    kotlin.js.ExperimentalWasmJsInterop::class,
)

package androidx.compose.ui.text.font

import androidx.compose.ui.text.DomTextMeasurer
import androidx.compose.ui.text.platform.LoadedFont
import androidx.compose.ui.text.platform.SystemFont
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Browser-native W3C CSS Font Loading API (`FontFace` + `document.fonts`) registry.
 * Registers Compose [LoadedFont] byte arrays as real browser webfonts, caches by identity/weight/style,
 * awaits `face.load()` in [awaitRegisterFont], and invalidates text measurement caches on load.
 */
object DomFontRegistry {
    const val DEFAULT_FALLBACK_FONT_FAMILY: String =
        "Roboto, -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif"

    private val BASE64_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray()

    private val settledFaces = mutableSetOf<String>()
    private val inFlightCallbacks = mutableMapOf<String, MutableList<() -> Unit>>()
    private val identityToCssFamily = mutableMapOf<String, String>()
    private val onFontLoadedListeners = mutableListOf<() -> Unit>()
    private var documentFontsListenerInstalled = false

    var fontLoadGeneration: Int = 0
        private set

    fun addOnFontLoadedListener(listener: () -> Unit): () -> Unit {
        ensureDocumentFontsListener()
        onFontLoadedListeners.add(listener)
        return { onFontLoadedListeners.remove(listener) }
    }

    private fun notifyAllFontLoaded() {
        fontLoadGeneration++
        DomTextMeasurer.clearCaches()
        val listenersSnapshot = onFontLoadedListeners.toList()
        for (listener in listenersSnapshot) {
            listener.invoke()
        }
    }

    private fun ensureDocumentFontsListener() {
        if (documentFontsListenerInstalled) return
        documentFontsListenerInstalled = true
        installDocumentFontsLoadingDoneListener {
            notifyAllFontLoaded()
        }
    }

    private fun cssFamilyForIdentity(identity: String): String =
        identityToCssFamily.getOrPut(identity) {
            val cleaned = buildString {
                for (ch in identity) {
                    if (ch.isLetterOrDigit() || ch == '-' || ch == '_') append(ch)
                    else append('_')
                }
            }.takeLast(32).ifEmpty { "custom" }
            val hash = identity.hashCode().toUInt().toString(16)
            "luta-font-$cleaned-$hash"
        }

    private fun faceKey(font: LoadedFont): String =
        "${font.identity}|${font.weight.weight}|${font.style}"

    private fun detectFontMime(bytes: ByteArray): String {
        if (bytes.size >= 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            // wOF2
            if (b0 == 0x77 && b1 == 0x4F && b2 == 0x46 && b3 == 0x32) return "font/woff2"
            // wOFF
            if (b0 == 0x77 && b1 == 0x4F && b2 == 0x46 && b3 == 0x46) return "font/woff"
            // OTTO
            if (b0 == 0x4F && b1 == 0x54 && b2 == 0x54 && b3 == 0x4F) return "font/otf"
        }
        return "font/ttf"
    }

    private fun encodeBase64(bytes: ByteArray): String {
        val sb = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val has1 = i + 1 < bytes.size
            val has2 = i + 2 < bytes.size
            val b1 = if (has1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (has2) bytes[i + 2].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(BASE64_CHARS[(triple ushr 18) and 0x3F])
            sb.append(BASE64_CHARS[(triple ushr 12) and 0x3F])
            sb.append(if (has1) BASE64_CHARS[(triple ushr 6) and 0x3F] else '=')
            sb.append(if (has2) BASE64_CHARS[triple and 0x3F] else '=')
            i += 3
        }
        return sb.toString()
    }

    private fun ensureFaceStarted(font: LoadedFont, onSettled: (() -> Unit)? = null): String {
        val family = cssFamilyForIdentity(font.identity)
        val key = faceKey(font)
        if (key in settledFaces) {
            onSettled?.invoke()
            return family
        }
        val existingList = inFlightCallbacks[key]
        if (existingList != null) {
            if (onSettled != null) existingList.add(onSettled)
            return family
        }
        val callbacks = mutableListOf<() -> Unit>()
        if (onSettled != null) callbacks.add(onSettled)
        inFlightCallbacks[key] = callbacks

        val bytes = try {
            font.data
        } catch (_: Throwable) {
            ByteArray(0)
        }
        if (bytes.isEmpty()) {
            settledFaces.add(key)
            inFlightCallbacks.remove(key)?.forEach { it.invoke() }
            return family
        }

        // Pass binary BufferSource directly to FontFace (strict CSP compliant without `font-src data:`,
        // avoiding base64 inflation on mobile).
        val uint8 = createJsUint8Array(bytes.size)
        for (i in bytes.indices) {
            setJsUint8(uint8, i, bytes[i].toInt() and 0xFF)
        }
        val weightCss = font.weight.weight.toString()
        val styleCss = if (font.style == FontStyle.Italic) "italic" else "normal"

        registerBrowserFontFaceBuffer(family, uint8, weightCss, styleCss) {
            settledFaces.add(key)
            val pending = inFlightCallbacks.remove(key)
            pending?.forEach { it.invoke() }
            notifyAllFontLoaded()
        }
        return family
    }

    fun registerFontSync(font: Font): String = when (font) {
        is LoadedFont -> ensureFaceStarted(font)
        is SystemFont -> font.identity
        else -> "sans-serif"
    }

    suspend fun awaitRegisterFont(font: Font): String = when (font) {
        is LoadedFont -> {
            val family = cssFamilyForIdentity(font.identity)
            val key = faceKey(font)
            if (key in settledFaces) {
                family
            } else {
                suspendCancellableCoroutine { cont ->
                    ensureFaceStarted(font) {
                        if (cont.isActive) {
                            cont.resume(family)
                        }
                    }
                }
            }
        }
        is SystemFont -> font.identity
        else -> "sans-serif"
    }

    fun resolveCssFontFamily(
        fontFamily: FontFamily?,
        weight: FontWeight? = null,
        style: FontStyle? = null,
        fallbackStack: String,
    ): String {
        if (fontFamily == null) return fallbackStack
        return when (fontFamily) {
            FontFamily.Monospace -> "ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace"
            FontFamily.Serif -> "Georgia, 'Times New Roman', serif"
            FontFamily.Cursive -> "cursive"
            FontFamily.SansSerif, FontFamily.Default -> fallbackStack
            is GenericFontFamily -> "${fontFamily.name}, $fallbackStack"
            is FontListFontFamily -> {
                val targetWeight = weight?.weight ?: 400
                val targetStyle = style ?: FontStyle.Normal
                val ordered = fontFamily.fonts.sortedWith(
                    compareBy<Font>(
                        { if (it.style == targetStyle) 0 else 1 },
                        { abs(it.weight.weight - targetWeight) }
                    )
                )
                val families = LinkedHashSet<String>()
                for (f in ordered) {
                    when (f) {
                        is LoadedFont -> families.add("'${ensureFaceStarted(f)}'")
                        is SystemFont -> families.add("'${f.identity}'")
                    }
                }
                if (families.isEmpty()) fallbackStack else "${families.joinToString(", ")}, $fallbackStack"
            }
            else -> fallbackStack
        }
    }
}

@Suppress("OPT_IN_USAGE")
private fun createJsUint8Array(length: Int): kotlin.js.JsAny =
    js("new Uint8Array(length)")

@Suppress("OPT_IN_USAGE")
private fun setJsUint8(arr: kotlin.js.JsAny, index: Int, value: Int): Unit =
    js("(arr[index] = value)")

@Suppress("OPT_IN_USAGE")
private fun registerBrowserFontFaceBuffer(
    family: String,
    buffer: kotlin.js.JsAny,
    weight: String,
    style: String,
    onSettled: () -> Unit,
): Unit = js(
    """(function() {
        if (typeof FontFace === 'undefined' || typeof document === 'undefined' || !document.fonts) {
            onSettled();
            return;
        }
        try {
            var face = new FontFace(family, buffer, { weight: weight, style: style });
            document.fonts.add(face);
            face.load().then(function() { onSettled(); }, function() { onSettled(); });
        } catch (e) {
            onSettled();
        }
    })()"""
)

@Suppress("OPT_IN_USAGE")
private fun installDocumentFontsLoadingDoneListener(onLoaded: () -> Unit): Unit = js(
    """(function() {
        try {
            if (typeof document !== 'undefined' && document.fonts && typeof document.fonts.addEventListener === 'function') {
                document.fonts.addEventListener('loadingdone', function() { onLoaded(); });
            }
        } catch (_) {}
    })()"""
)

internal class DomFontLoader : PlatformTypefacesLoader {
    override fun loadBlocking(font: Font): Any = DomFontRegistry.registerFontSync(font)
    override suspend fun awaitLoad(font: Font): Any = DomFontRegistry.awaitRegisterFont(font)
    override val cacheKey: Any = "dom"
    override fun loadPlatformTypes(
        fontFamily: FontFamily,
        fontWeight: FontWeight,
        fontStyle: FontStyle,
    ): Any = DomFontRegistry.resolveCssFontFamily(
        fontFamily = fontFamily,
        weight = fontWeight,
        style = fontStyle,
        fallbackStack = "sans-serif",
    )
    override val fontCollection: Any = DomFontRegistry
}

internal fun DomFontFamilyResolver(coroutineContext: CoroutineContext? = null): FontFamily.Resolver =
    if (coroutineContext != null) {
        createPlatformFontFamilyResolver(DomFontLoader(), coroutineContext)
    } else {
        createPlatformFontFamilyResolver(DomFontLoader())
    }
