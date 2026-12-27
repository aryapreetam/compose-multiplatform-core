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

package androidx.compose.ui.text.platform

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.text.font.DomFontFamilyResolver
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontResourceLoaderWithResolver
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.Typeface
import org.jetbrains.skia.Typeface as SkTypeface

/**
 * Web `Font(...)` factory overloads ABI-compatible with upstream `ui-skiko` (`ui-skiko.klib.api`).
 * Constructs `ui-text`'s [LoadedFont] directly with zero Skiko dependencies.
 */
@OptIn(InternalComposeUiApi::class)
fun Font(
    identity: String,
    getData: () -> ByteArray,
    weight: FontWeight = FontWeight.Normal,
    style: FontStyle = FontStyle.Normal,
): Font = LoadedFont(identity, getData, weight, style, FontVariation.Settings())

@OptIn(InternalComposeUiApi::class)
fun Font(
    identity: String,
    getData: () -> ByteArray,
    weight: FontWeight = FontWeight.Normal,
    style: FontStyle = FontStyle.Normal,
    variationSettings: FontVariation.Settings = FontVariation.Settings(weight, style),
): Font = LoadedFont(identity, getData, weight, style, variationSettings)

fun Font(
    identity: String,
    data: ByteArray,
    weight: FontWeight = FontWeight.Normal,
    style: FontStyle = FontStyle.Normal,
): Font = Font(
    identity = identity,
    getData = { data },
    weight = weight,
    style = style,
    variationSettings = FontVariation.Settings(),
)

fun Font(
    identity: String,
    data: ByteArray,
    weight: FontWeight = FontWeight.Normal,
    style: FontStyle = FontStyle.Normal,
    variationSettings: FontVariation.Settings = FontVariation.Settings(weight, style),
): Font = Font(
    identity = identity,
    getData = { data },
    weight = weight,
    style = style,
    variationSettings = variationSettings,
)

private class DomBackedTypeface(
    val alias: String,
    val nativeTypeface: SkTypeface,
) : Typeface {
    override val fontFamily: FontFamily? = null
}

fun Typeface(typeface: SkTypeface, alias: String? = null): Typeface =
    DomBackedTypeface(alias ?: typeface.familyName, typeface)

class FontLoadResult(val typeface: SkTypeface?, val aliases: List<String>)

@OptIn(InternalComposeUiApi::class)
@Suppress("DEPRECATION", "OverridingDeprecatedMember")
@Deprecated(
    "Replaced with PlatformFontLoader during the introduction of async fonts, all usages should be replaced",
    ReplaceWith("PlatformFontLoader"),
)
class FontLoader : Font.ResourceLoader, FontResourceLoaderWithResolver {
    override val fontFamilyResolver: FontFamily.Resolver by lazy {
        DomFontFamilyResolver()
    }

    @Deprecated(
        "Replaced by FontFamily.Resolver, this method should not be called",
        ReplaceWith("FontFamily.Resolver.resolve(font)"),
    )
    override fun load(font: Font): SkTypeface = SkTypeface(
        familyName = (font as? PlatformFont)?.identity ?: ""
    )
}
