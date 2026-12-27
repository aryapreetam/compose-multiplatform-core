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
 * Pure-web ABI-compatible implementation of `org.jetbrains.skia.BreakIterator`,
 * backed by browser-native `Intl.Segmenter` with UTF-16 surrogate-pair fallback.
 * Enables Backspace, Delete, grapheme/emoji cluster navigation, and word selection
 * in Compose Foundation without `skiko.wasm`.
 */
class BreakIterator private constructor(
    private val granularity: String,
    private val locale: String?,
) {
    private var text: String = ""
    private var boundaries: IntArray = intArrayOf(0)
    private var positionIndex: Int = 0

    fun setText(text: String?) {
        val safe = text ?: ""
        this.text = safe
        this.boundaries = computeBoundaries(safe, granularity, locale)
        this.positionIndex = 0
    }

    fun close() {}

    fun current(): Int =
        if (positionIndex in boundaries.indices) boundaries[positionIndex] else DONE

    fun first(): Int {
        positionIndex = 0
        return boundaries[0]
    }

    fun last(): Int {
        positionIndex = boundaries.lastIndex
        return boundaries[positionIndex]
    }

    fun next(): Int {
        if (positionIndex + 1 >= boundaries.size) {
            positionIndex = boundaries.lastIndex
            return DONE
        }
        positionIndex++
        return boundaries[positionIndex]
    }

    fun next(offset: Int): Int {
        val target = positionIndex + offset
        if (target !in boundaries.indices) {
            positionIndex = if (offset < 0) 0 else boundaries.lastIndex
            return DONE
        }
        positionIndex = target
        return boundaries[positionIndex]
    }

    fun previous(): Int {
        if (positionIndex - 1 < 0) {
            positionIndex = 0
            return DONE
        }
        positionIndex--
        return boundaries[positionIndex]
    }

    fun preceding(offset: Int): Int {
        if (offset <= 0) {
            positionIndex = 0
            return DONE
        }
        if (offset > text.length) {
            positionIndex = boundaries.lastIndex
            return boundaries[positionIndex]
        }
        // Binary search for largest boundary strictly < offset
        var lo = 0
        var hi = boundaries.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (boundaries[mid] < offset) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (ans < 0) {
            positionIndex = 0
            return DONE
        }
        positionIndex = ans
        return boundaries[ans]
    }

    fun following(offset: Int): Int {
        if (offset >= text.length) {
            positionIndex = boundaries.lastIndex
            return DONE
        }
        if (offset < 0) {
            positionIndex = 0
            return boundaries[0]
        }
        // Binary search for smallest boundary strictly > offset
        var lo = 0
        var hi = boundaries.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (boundaries[mid] > offset) {
                ans = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        if (ans < 0) {
            positionIndex = boundaries.lastIndex
            return DONE
        }
        positionIndex = ans
        return boundaries[ans]
    }

    fun isBoundary(offset: Int): Boolean {
        if (offset < 0 || offset > text.length) return false
        var lo = 0
        var hi = boundaries.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val v = boundaries[mid]
            if (v == offset) return true
            if (v < offset) lo = mid + 1 else hi = mid - 1
        }
        return false
    }

    val ruleStatus: Int get() = 0
    val ruleStatuses: IntArray get() = IntArray(0)

    companion object {
        const val DONE: Int = -1
        const val WORD_NONE: Int = 0
        const val WORD_NONE_LIMIT: Int = 100
        const val WORD_NUMBER: Int = 100
        const val WORD_NUMBER_LIMIT: Int = 200
        const val WORD_LETTER: Int = 200
        const val WORD_LETTER_LIMIT: Int = 300
        const val WORD_KANA: Int = 300
        const val WORD_KANA_LIMIT: Int = 400
        const val WORD_IDEO: Int = 400
        const val WORD_IDEO_LIMIT: Int = 500

        fun makeCharacterInstance(locale: String? = null): BreakIterator =
            BreakIterator("grapheme", locale)

        fun makeWordInstance(locale: String? = null): BreakIterator =
            BreakIterator("word", locale)

        fun makeLineInstance(locale: String? = null): BreakIterator =
            BreakIterator("word", locale)

        fun makeSentenceInstance(locale: String? = null): BreakIterator =
            BreakIterator("sentence", locale)
    }
}

private fun computeBoundaries(text: String, granularity: String, locale: String?): IntArray {
    if (text.isEmpty()) return intArrayOf(0)
    val csv = try {
        segmentWithIntl(text, granularity, locale ?: "")
    } catch (_: Throwable) {
        ""
    }
    if (csv.isNotEmpty()) {
        val parts = csv.split(',')
        val out = IntArray(parts.size + 1)
        var count = 0
        for (p in parts) {
            val v = p.toIntOrNull() ?: continue
            if (count == 0 || out[count - 1] != v) {
                out[count++] = v
            }
        }
        if (count == 0 || out[count - 1] != text.length) {
            out[count++] = text.length
        }
        return out.copyOf(count)
    }
    // Pure Kotlin fallback respecting UTF-16 surrogate pairs
    val list = ArrayList<Int>(text.length + 1)
    list.add(0)
    var i = 0
    while (i < text.length) {
        if (text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            i += 2
        } else {
            i += 1
        }
        list.add(i)
    }
    return IntArray(list.size) { list[it] }
}

@Suppress("OPT_IN_USAGE")
private fun segmentWithIntl(text: String, granularity: String, locale: String): String =
    js(
        """(function() {
            if (typeof Intl === 'undefined' || typeof Intl.Segmenter !== 'function') return '';
            var seg = new Intl.Segmenter(locale || undefined, { granularity: granularity });
            return Array.from(seg.segment(text)).map(function(s) { return s.index; }).join(',');
        })()"""
    )
