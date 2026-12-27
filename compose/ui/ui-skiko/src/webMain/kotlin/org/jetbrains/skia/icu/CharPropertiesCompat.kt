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

package org.jetbrains.skia.icu

/**
 * Pure-Kotlin Unicode property helper matching `org.jetbrains.skia.icu.CharProperties` ABI
 * required by Compose Foundation's `StringHelpers.skiko.kt` without `skiko.wasm`.
 */
object CharProperties {
    const val EMOJI: Int = 57
    const val EMOJI_PRESENTATION: Int = 58
    const val EMOJI_MODIFIER: Int = 59
    const val EMOJI_MODIFIER_BASE: Int = 60
    const val EMOJI_COMPONENT: Int = 61
    const val REGIONAL_INDICATOR: Int = 62
    const val PREPENDED_CONCATENATION_MARK: Int = 63
    const val EXTENDED_PICTOGRAPHIC: Int = 64

    fun codePointHasBinaryProperty(codePoint: Int, property: Int): Boolean {
        return when (property) {
            EMOJI, EMOJI_PRESENTATION, EXTENDED_PICTOGRAPHIC -> isEmojiOrPictographic(codePoint)
            EMOJI_MODIFIER -> codePoint in 0x1F3FB..0x1F3FF
            REGIONAL_INDICATOR -> codePoint in 0x1F1E6..0x1F1FF
            EMOJI_COMPONENT -> codePoint in 0x1F3FB..0x1F3FF || codePoint in 0x1F1E6..0x1F1FF ||
                codePoint == 0x200D || codePoint == 0xFE0F || codePoint == 0x20E3
            else -> false
        }
    }

    private fun isEmojiOrPictographic(cp: Int): Boolean =
        cp in 0x1F300..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0x2300..0x23FF ||
            cp in 0x1F000..0x1F02F ||
            cp in 0x1F0A0..0x1F0FF ||
            cp in 0x1F1E6..0x1F1FF ||
            cp == 0x00A9 || cp == 0x00AE || cp == 0x203C || cp == 0x2049 ||
            cp == 0x2122 || cp == 0x2139 || cp in 0x2194..0x21AA ||
            cp in 0x25AA..0x25FE || cp in 0x2B05..0x2B55 || cp == 0x3030 || cp == 0x303D ||
            cp == 0x3297 || cp == 0x3299
}
