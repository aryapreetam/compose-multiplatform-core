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

package androidx.compose.ui.text

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.text.font.DomFontFamilyResolver
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.platform.PlatformText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import kotlin.coroutines.CoroutineContext
import org.jetbrains.skia.BreakIterator

/**
 * Singleton DOM text backend registered into [androidx.compose.ui.text.platform.PlatformTextRegistry].
 */
@OptIn(InternalComposeUiApi::class)
internal object DomText : PlatformText {
    override fun createParagraph(
        text: String,
        style: TextStyle,
        annotations: List<AnnotatedString.Range<out AnnotatedString.Annotation>>,
        placeholders: List<AnnotatedString.Range<Placeholder>>,
        maxLines: Int,
        overflow: TextOverflow,
        constraints: Constraints,
        density: Density,
        fontFamilyResolver: FontFamily.Resolver,
        defaultLocaleList: LocaleList,
    ): PlatformParagraph = DomParagraph(
        text = text,
        style = style,
        annotations = annotations,
        maxLines = maxLines,
        constraints = constraints,
        overflow = overflow,
        placeholders = placeholders,
        density = density,
    )

    override fun createParagraph(
        paragraphIntrinsics: ParagraphIntrinsics,
        maxLines: Int,
        overflow: TextOverflow,
        constraints: Constraints,
    ): PlatformParagraph {
        val domIntrinsics = paragraphIntrinsics as DomParagraphIntrinsics
        return DomParagraph(
            text = domIntrinsics.text,
            style = domIntrinsics.style,
            annotations = domIntrinsics.annotations,
            maxLines = maxLines,
            constraints = constraints,
            overflow = overflow,
            placeholders = domIntrinsics.placeholders,
            density = domIntrinsics.density,
        )
    }

    override fun createParagraphIntrinsics(
        text: String,
        style: TextStyle,
        annotations: List<AnnotatedString.Range<out AnnotatedString.Annotation>>,
        placeholders: List<AnnotatedString.Range<Placeholder>>,
        density: Density,
        fontFamilyResolver: FontFamily.Resolver,
        defaultLocaleList: LocaleList,
    ): ParagraphIntrinsics = DomParagraphIntrinsics(
        text = text,
        style = style,
        density = density,
        annotations = annotations,
        placeholders = placeholders,
    )

    override fun createFontFamilyResolver(): FontFamily.Resolver = DomFontFamilyResolver()

    @OptIn(ExperimentalTextApi::class)
    override fun createFontFamilyResolver(coroutineContext: CoroutineContext): FontFamily.Resolver =
        DomFontFamilyResolver(coroutineContext)

    override fun findPrecedingBreak(text: String, index: Int): Int {
        if (text.isEmpty() || index <= 0) return BreakIterator.DONE
        val it = BreakIterator.makeCharacterInstance()
        it.setText(text)
        return it.preceding(index.coerceAtMost(text.length))
    }

    override fun findFollowingBreak(text: String, index: Int): Int {
        if (text.isEmpty() || index >= text.length) return BreakIterator.DONE
        val it = BreakIterator.makeCharacterInstance()
        it.setText(text)
        return it.following(index.coerceAtLeast(0))
    }

    @OptIn(ExperimentalTextApi::class)
    override val defaultFontRasterizationSettings: FontRasterizationSettings by lazy {
        FontRasterizationSettings(
            subpixelPositioning = true,
            smoothing = FontSmoothing.AntiAlias,
            hinting = FontHinting.Slight,
            autoHintingForced = false,
        )
    }
}
