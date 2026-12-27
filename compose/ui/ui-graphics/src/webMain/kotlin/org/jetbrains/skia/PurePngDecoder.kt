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

import kotlin.math.abs

@androidx.compose.ui.InternalComposeUiApi
data class DecodedImage(
    val width: Int,
    val height: Int,
    val pixelsArgb: IntArray,
    val dataUrl: String,
)

/**
 * Pure-Kotlin synchronous image decoder (full PNG RFC 2083 + zlib/RFC 1951 Inflate,
 * plus JPEG/GIF/WebP header & Base64 data URL support) for zero-Skiko `wasmJs` and `js`.
 */
@androidx.compose.ui.InternalComposeUiApi
object PurePngDecoder {
    private val BASE64_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray()

    fun decode(bytes: ByteArray): DecodedImage {
        if (bytes.size >= 8 && isPng(bytes)) {
            val dataUrl = "data:image/png;base64," + encodeBase64(bytes)
            return decodePng(bytes, dataUrl)
        }
        if (bytes.size >= 4 && (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8) {
            val (w, h) = readJpegSize(bytes)
            return DecodedImage(w, h, IntArray(w * h), "data:image/jpeg;base64," + encodeBase64(bytes))
        }
        if (bytes.size >= 10 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()) {
            val w = (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8)
            val h = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8)
            val safeW = w.coerceAtLeast(1)
            val safeH = h.coerceAtLeast(1)
            return DecodedImage(safeW, safeH, IntArray(safeW * safeH), "data:image/gif;base64," + encodeBase64(bytes))
        }
        if (bytes.size >= 12 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte()
        ) {
            val (w, h) = readWebpSize(bytes)
            return DecodedImage(w, h, IntArray(w * h), "data:image/webp;base64," + encodeBase64(bytes))
        }
        return DecodedImage(1, 1, IntArray(1), "data:application/octet-stream;base64," + encodeBase64(bytes))
    }

    private fun isPng(b: ByteArray): Boolean =
        (b[0].toInt() and 0xFF) == 0x89 &&
            b[1].toInt() == 0x50 &&
            b[2].toInt() == 0x4E &&
            b[3].toInt() == 0x47 &&
            b[4].toInt() == 0x0D &&
            b[5].toInt() == 0x0A &&
            b[6].toInt() == 0x1A &&
            b[7].toInt() == 0x0A

    private fun readIntBE(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)

    private fun decodePng(bytes: ByteArray, dataUrl: String): DecodedImage {
        var width = 1
        var height = 1
        var bitDepth = 8
        var colorType = 6
        var interlace = 0
        var palette: ByteArray? = null
        var trns: ByteArray? = null
        val idatChunks = mutableListOf<ByteArray>()
        var totalIdatLen = 0

        var pos = 8
        while (pos + 12 <= bytes.size) {
            val chunkLen = readIntBE(bytes, pos)
            if (chunkLen < 0 || pos + 12 + chunkLen > bytes.size) break
            val type0 = bytes[pos + 4].toInt().toChar()
            val type1 = bytes[pos + 5].toInt().toChar()
            val type2 = bytes[pos + 6].toInt().toChar()
            val type3 = bytes[pos + 7].toInt().toChar()
            val chunkType = "$type0$type1$type2$type3"
            val dataOff = pos + 8

            when (chunkType) {
                "IHDR" -> if (chunkLen >= 13) {
                    width = readIntBE(bytes, dataOff).coerceAtLeast(1)
                    height = readIntBE(bytes, dataOff + 4).coerceAtLeast(1)
                    bitDepth = bytes[dataOff + 8].toInt() and 0xFF
                    colorType = bytes[dataOff + 9].toInt() and 0xFF
                    interlace = bytes[dataOff + 12].toInt() and 0xFF
                }
                "PLTE" -> palette = bytes.copyOfRange(dataOff, dataOff + chunkLen)
                "tRNS" -> trns = bytes.copyOfRange(dataOff, dataOff + chunkLen)
                "IDAT" -> {
                    val chunk = bytes.copyOfRange(dataOff, dataOff + chunkLen)
                    idatChunks.add(chunk)
                    totalIdatLen += chunkLen
                }
                "IEND" -> break
            }
            pos += 12 + chunkLen
        }

        val pixels = IntArray(width * height)
        if (totalIdatLen <= 0) {
            return DecodedImage(width, height, pixels, dataUrl)
        }

        val zlibData = ByteArray(totalIdatLen)
        var dst = 0
        for (c in idatChunks) {
            c.copyInto(zlibData, dst)
            dst += c.size
        }

        val raw = try {
            inflateZlib(zlibData)
        } catch (_: Throwable) {
            return DecodedImage(width, height, pixels, dataUrl)
        }

        val channels = when (colorType) {
            0 -> 1 // Grayscale
            2 -> 3 // RGB
            3 -> 1 // Indexed
            4 -> 2 // Grayscale + Alpha
            6 -> 4 // RGBA
            else -> return DecodedImage(width, height, pixels, dataUrl)
        }

        val bitsPerPixel = channels * bitDepth
        val bpp = ((bitsPerPixel + 7) / 8).coerceAtLeast(1)

        if (interlace == 0) {
            val rowBytes = (width * bitsPerPixel + 7) / 8
            val prevRow = ByteArray(rowBytes)
            val currRow = ByteArray(rowBytes)
            var inPos = 0
            for (y in 0 until height) {
                if (inPos >= raw.size) break
                val filterType = raw[inPos++].toInt() and 0xFF
                val avail = (raw.size - inPos).coerceAtMost(rowBytes)
                raw.copyInto(currRow, 0, inPos, inPos + avail)
                inPos += rowBytes
                unfilterScanline(filterType, currRow, prevRow, rowBytes, bpp)
                decodeRow(currRow, width, bitDepth, colorType, palette, trns, pixels, y * width)
                currRow.copyInto(prevRow)
            }
        } else {
            // Adam7 interlace decoding
            val startX = intArrayOf(0, 4, 0, 2, 0, 1, 0)
            val startY = intArrayOf(0, 0, 4, 0, 2, 0, 1)
            val stepX = intArrayOf(8, 8, 4, 4, 2, 2, 1)
            val stepY = intArrayOf(8, 8, 8, 4, 4, 2, 2)
            var inPos = 0
            for (pass in 0 until 7) {
                val passW = if (width > startX[pass]) (width - startX[pass] + stepX[pass] - 1) / stepX[pass] else 0
                val passH = if (height > startY[pass]) (height - startY[pass] + stepY[pass] - 1) / stepY[pass] else 0
                if (passW == 0 || passH == 0) continue
                val rowBytes = (passW * bitsPerPixel + 7) / 8
                val prevRow = ByteArray(rowBytes)
                val currRow = ByteArray(rowBytes)
                val tmpRow = IntArray(passW)
                for (py in 0 until passH) {
                    if (inPos >= raw.size) break
                    val filterType = raw[inPos++].toInt() and 0xFF
                    val avail = (raw.size - inPos).coerceAtMost(rowBytes)
                    raw.copyInto(currRow, 0, inPos, inPos + avail)
                    inPos += rowBytes
                    unfilterScanline(filterType, currRow, prevRow, rowBytes, bpp)
                    decodeRow(currRow, passW, bitDepth, colorType, palette, trns, tmpRow, 0)
                    val outY = startY[pass] + py * stepY[pass]
                    for (px in 0 until passW) {
                        val outX = startX[pass] + px * stepX[pass]
                        if (outX < width && outY < height) {
                            pixels[outY * width + outX] = tmpRow[px]
                        }
                    }
                    currRow.copyInto(prevRow)
                }
            }
        }

        return DecodedImage(width, height, pixels, dataUrl)
    }

    private fun unfilterScanline(filterType: Int, curr: ByteArray, prev: ByteArray, len: Int, bpp: Int) {
        when (filterType) {
            0 -> return
            1 -> { // Sub
                for (i in bpp until len) {
                    curr[i] = ((curr[i].toInt() and 0xFF) + (curr[i - bpp].toInt() and 0xFF)).toByte()
                }
            }
            2 -> { // Up
                for (i in 0 until len) {
                    curr[i] = ((curr[i].toInt() and 0xFF) + (prev[i].toInt() and 0xFF)).toByte()
                }
            }
            3 -> { // Average
                for (i in 0 until len) {
                    val left = if (i >= bpp) curr[i - bpp].toInt() and 0xFF else 0
                    val up = prev[i].toInt() and 0xFF
                    curr[i] = ((curr[i].toInt() and 0xFF) + ((left + up) ushr 1)).toByte()
                }
            }
            4 -> { // Paeth
                for (i in 0 until len) {
                    val a = if (i >= bpp) curr[i - bpp].toInt() and 0xFF else 0
                    val b = prev[i].toInt() and 0xFF
                    val c = if (i >= bpp) prev[i - bpp].toInt() and 0xFF else 0
                    val p = a + b - c
                    val pa = abs(p - a)
                    val pb = abs(p - b)
                    val pc = abs(p - c)
                    val pr = if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
                    curr[i] = ((curr[i].toInt() and 0xFF) + pr).toByte()
                }
            }
        }
    }

    private fun decodeRow(
        row: ByteArray,
        width: Int,
        bitDepth: Int,
        colorType: Int,
        palette: ByteArray?,
        trns: ByteArray?,
        out: IntArray,
        outOffset: Int,
    ) {
        when (colorType) {
            6 -> { // RGBA
                val step = if (bitDepth == 16) 8 else 4
                val stride = if (bitDepth == 16) 2 else 1
                for (x in 0 until width) {
                    val i = x * step
                    if (i + step > row.size) break
                    val r = row[i].toInt() and 0xFF
                    val g = row[i + stride].toInt() and 0xFF
                    val b = row[i + stride * 2].toInt() and 0xFF
                    val a = row[i + stride * 3].toInt() and 0xFF
                    out[outOffset + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            2 -> { // RGB
                val step = if (bitDepth == 16) 6 else 3
                val stride = if (bitDepth == 16) 2 else 1
                for (x in 0 until width) {
                    val i = x * step
                    if (i + step > row.size) break
                    val r = row[i].toInt() and 0xFF
                    val g = row[i + stride].toInt() and 0xFF
                    val b = row[i + stride * 2].toInt() and 0xFF
                    out[outOffset + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            3 -> { // Indexed palette
                val pal = palette ?: return
                val mask = (1 shl bitDepth) - 1
                val pixelsPerByte = 8 / bitDepth
                for (x in 0 until width) {
                    val byteIdx = x / pixelsPerByte
                    if (byteIdx >= row.size) break
                    val shift = 8 - bitDepth - (x % pixelsPerByte) * bitDepth
                    val idx = (row[byteIdx].toInt() ushr shift) and mask
                    val pi = idx * 3
                    if (pi + 2 < pal.size) {
                        val r = pal[pi].toInt() and 0xFF
                        val g = pal[pi + 1].toInt() and 0xFF
                        val b = pal[pi + 2].toInt() and 0xFF
                        val a = if (trns != null && idx < trns.size) trns[idx].toInt() and 0xFF else 0xFF
                        out[outOffset + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }
            4 -> { // Grayscale + Alpha
                val step = if (bitDepth == 16) 4 else 2
                val stride = if (bitDepth == 16) 2 else 1
                for (x in 0 until width) {
                    val i = x * step
                    if (i + step > row.size) break
                    val g = row[i].toInt() and 0xFF
                    val a = row[i + stride].toInt() and 0xFF
                    out[outOffset + x] = (a shl 24) or (g shl 16) or (g shl 8) or g
                }
            }
            0 -> { // Grayscale
                if (bitDepth >= 8) {
                    val step = if (bitDepth == 16) 2 else 1
                    for (x in 0 until width) {
                        val i = x * step
                        if (i >= row.size) break
                        val g = row[i].toInt() and 0xFF
                        out[outOffset + x] = (0xFF shl 24) or (g shl 16) or (g shl 8) or g
                    }
                } else {
                    val mask = (1 shl bitDepth) - 1
                    val scale = 255 / mask
                    val pixelsPerByte = 8 / bitDepth
                    for (x in 0 until width) {
                        val byteIdx = x / pixelsPerByte
                        if (byteIdx >= row.size) break
                        val shift = 8 - bitDepth - (x % pixelsPerByte) * bitDepth
                        val g = ((row[byteIdx].toInt() ushr shift) and mask) * scale
                        out[outOffset + x] = (0xFF shl 24) or (g shl 16) or (g shl 8) or g
                    }
                }
            }
        }
    }

    // ---- RFC 1950 (zlib) + RFC 1951 (DEFLATE Inflate) ----

    private class BitReader(private val data: ByteArray, startOffset: Int) {
        var bytePos = startOffset
        var bitBuf = 0
        var bitCount = 0

        fun readBits(n: Int): Int {
            while (bitCount < n) {
                val b = if (bytePos < data.size) data[bytePos++].toInt() and 0xFF else 0
                bitBuf = bitBuf or (b shl bitCount)
                bitCount += 8
            }
            val result = bitBuf and ((1 shl n) - 1)
            bitBuf = bitBuf ushr n
            bitCount -= n
            return result
        }

        fun alignToByte() {
            val rem = bitCount and 7
            if (rem != 0) {
                bitBuf = bitBuf ushr rem
                bitCount -= rem
            }
        }

        fun readAlignedByte(): Int {
            if (bitCount >= 8) {
                val r = bitBuf and 0xFF
                bitBuf = bitBuf ushr 8
                bitCount -= 8
                return r
            }
            return if (bytePos < data.size) data[bytePos++].toInt() and 0xFF else 0
        }
    }

    private class HuffmanTable(lengths: IntArray, count: Int) {
        private val maxBits: Int
        private val counts = IntArray(16)
        private val symbols: IntArray
        private val firstCode = IntArray(16)
        private val firstSymbol = IntArray(16)

        init {
            var maxB = 0
            for (i in 0 until count) {
                val l = lengths[i]
                if (l > 0) {
                    counts[l]++
                    if (l > maxB) maxB = l
                }
            }
            maxBits = maxB
            val offsets = IntArray(16)
            var total = 0
            var code = 0
            for (bits in 1..15) {
                code = (code + counts[bits - 1]) shl 1
                firstCode[bits] = code
                firstSymbol[bits] = total
                offsets[bits] = total
                total += counts[bits]
            }
            symbols = IntArray(total)
            for (sym in 0 until count) {
                val l = lengths[sym]
                if (l > 0) {
                    symbols[offsets[l]++] = sym
                }
            }
        }

        fun decode(reader: BitReader): Int {
            var code = 0
            for (bits in 1..maxBits) {
                code = (code shl 1) or reader.readBits(1)
                val count = counts[bits]
                val diff = code - firstCode[bits]
                if (diff in 0 until count) {
                    return symbols[firstSymbol[bits] + diff]
                }
            }
            error("Invalid Huffman code in PNG zlib stream")
        }
    }

    private val FIXED_LIT_TABLE: HuffmanTable by lazy {
        val lengths = IntArray(288)
        for (i in 0..143) lengths[i] = 8
        for (i in 144..255) lengths[i] = 9
        for (i in 256..279) lengths[i] = 7
        for (i in 280..287) lengths[i] = 8
        HuffmanTable(lengths, 288)
    }

    private val FIXED_DIST_TABLE: HuffmanTable by lazy {
        val lengths = IntArray(32) { 5 }
        HuffmanTable(lengths, 32)
    }

    private val LEN_BASE = intArrayOf(
        3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31,
        35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258
    )
    private val LEN_EXTRA = intArrayOf(
        0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2,
        3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0
    )
    private val DIST_BASE = intArrayOf(
        1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193,
        257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577
    )
    private val DIST_EXTRA = intArrayOf(
        0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6,
        7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13
    )
    private val CODE_LEN_ORDER = intArrayOf(
        16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15
    )

    private fun inflateZlib(zlib: ByteArray): ByteArray {
        if (zlib.size < 2) return ByteArray(0)
        val cmf = zlib[0].toInt() and 0xFF
        val flg = zlib[1].toInt() and 0xFF
        var start = 2
        if ((flg and 0x20) != 0) start += 4 // FDICT present
        if ((cmf and 0x0F) != 8) return ByteArray(0)

        val reader = BitReader(zlib, start)
        var out = ByteArray((zlib.size * 4).coerceAtLeast(1024))
        var outSize = 0

        fun ensureCapacity(needed: Int) {
            if (outSize + needed <= out.size) return
            var newCap = out.size * 2
            while (newCap < outSize + needed) newCap *= 2
            out = out.copyOf(newCap)
        }

        var isFinal = false
        while (!isFinal) {
            isFinal = reader.readBits(1) == 1
            val btype = reader.readBits(2)
            when (btype) {
                0 -> { // Stored uncompressed block
                    reader.alignToByte()
                    val len = reader.readAlignedByte() or (reader.readAlignedByte() shl 8)
                    reader.readAlignedByte(); reader.readAlignedByte() // nlen
                    ensureCapacity(len)
                    for (i in 0 until len) {
                        out[outSize++] = reader.readAlignedByte().toByte()
                    }
                }
                1, 2 -> {
                    val litTable: HuffmanTable
                    val distTable: HuffmanTable
                    if (btype == 1) {
                        litTable = FIXED_LIT_TABLE
                        distTable = FIXED_DIST_TABLE
                    } else {
                        val hlit = reader.readBits(5) + 257
                        val hdist = reader.readBits(5) + 1
                        val hclen = reader.readBits(4) + 4
                        val codeLens = IntArray(19)
                        for (i in 0 until hclen) {
                            codeLens[CODE_LEN_ORDER[i]] = reader.readBits(3)
                        }
                        val codeLenTable = HuffmanTable(codeLens, 19)
                        val totalCodes = hlit + hdist
                        val lengths = IntArray(totalCodes)
                        var idx = 0
                        while (idx < totalCodes) {
                            val sym = codeLenTable.decode(reader)
                            when {
                                sym < 16 -> lengths[idx++] = sym
                                sym == 16 -> {
                                    val repeat = reader.readBits(2) + 3
                                    val prev = if (idx > 0) lengths[idx - 1] else 0
                                    for (r in 0 until repeat) if (idx < totalCodes) lengths[idx++] = prev
                                }
                                sym == 17 -> {
                                    val repeat = reader.readBits(3) + 3
                                    for (r in 0 until repeat) if (idx < totalCodes) lengths[idx++] = 0
                                }
                                sym == 18 -> {
                                    val repeat = reader.readBits(7) + 11
                                    for (r in 0 until repeat) if (idx < totalCodes) lengths[idx++] = 0
                                }
                            }
                        }
                        litTable = HuffmanTable(lengths, hlit)
                        val distLens = IntArray(hdist) { lengths[hlit + it] }
                        distTable = HuffmanTable(distLens, hdist)
                    }

                    while (true) {
                        val sym = litTable.decode(reader)
                        if (sym < 256) {
                            ensureCapacity(1)
                            out[outSize++] = sym.toByte()
                        } else if (sym == 256) {
                            break
                        } else {
                            val lenIdx = sym - 257
                            if (lenIdx !in LEN_BASE.indices) break
                            val length = LEN_BASE[lenIdx] + reader.readBits(LEN_EXTRA[lenIdx])
                            val distSym = distTable.decode(reader)
                            if (distSym !in DIST_BASE.indices) break
                            val dist = DIST_BASE[distSym] + reader.readBits(DIST_EXTRA[distSym])
                            ensureCapacity(length)
                            var srcIdx = outSize - dist
                            for (k in 0 until length) {
                                out[outSize++] = if (srcIdx in 0 until outSize) out[srcIdx++] else 0
                            }
                        }
                    }
                }
                else -> break
            }
        }
        return out.copyOf(outSize)
    }

    private fun readJpegSize(bytes: ByteArray): Pair<Int, Int> {
        var i = 2
        while (i + 1 < bytes.size) {
            while (i < bytes.size && (bytes[i].toInt() and 0xFF) != 0xFF) i++
            while (i < bytes.size && (bytes[i].toInt() and 0xFF) == 0xFF) i++
            if (i >= bytes.size) break
            val marker = bytes[i].toInt() and 0xFF
            i++
            // Standalone markers without length field (SOI, EOI, TEM, RST0..RST7)
            if (marker == 0x00 || marker == 0x01 || marker == 0xD8 || marker == 0xD9 || marker in 0xD0..0xD7) {
                if (marker == 0xD9) break
                continue
            }
            if (i + 1 >= bytes.size) break
            val segLen = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            val isSof = marker in 0xC0..0xC3 || marker in 0xC5..0xC7 ||
                marker in 0xC9..0xCB || marker in 0xCD..0xCF
            if (isSof && i + 6 < bytes.size) {
                val h = ((bytes[i + 3].toInt() and 0xFF) shl 8) or (bytes[i + 4].toInt() and 0xFF)
                val w = ((bytes[i + 5].toInt() and 0xFF) shl 8) or (bytes[i + 6].toInt() and 0xFF)
                return Pair(w.coerceAtLeast(1), h.coerceAtLeast(1))
            }
            if (segLen < 2) break
            i += segLen
        }
        return Pair(1, 1)
    }

    private fun readWebpSize(bytes: ByteArray): Pair<Int, Int> {
        if (bytes.size < 16) return Pair(1, 1)
        val c0 = bytes[12].toInt().toChar()
        val c1 = bytes[13].toInt().toChar()
        val c2 = bytes[14].toInt().toChar()
        val c3 = bytes[15].toInt().toChar()
        // Extended WebP (VP8X)
        if (c0 == 'V' && c1 == 'P' && c2 == '8' && c3 == 'X' && bytes.size >= 30) {
            val w = 1 + ((bytes[24].toInt() and 0xFF) or
                ((bytes[25].toInt() and 0xFF) shl 8) or
                ((bytes[26].toInt() and 0xFF) shl 16))
            val h = 1 + ((bytes[27].toInt() and 0xFF) or
                ((bytes[28].toInt() and 0xFF) shl 8) or
                ((bytes[29].toInt() and 0xFF) shl 16))
            return Pair(w.coerceAtLeast(1), h.coerceAtLeast(1))
        }
        // Lossy WebP (VP8 )
        if (c0 == 'V' && c1 == 'P' && c2 == '8' && c3 == ' ' && bytes.size >= 30 &&
            (bytes[23].toInt() and 0xFF) == 0x9D &&
            (bytes[24].toInt() and 0xFF) == 0x01 &&
            (bytes[25].toInt() and 0xFF) == 0x2A
        ) {
            val w = ((bytes[26].toInt() and 0xFF) or ((bytes[27].toInt() and 0xFF) shl 8)) and 0x3FFF
            val h = ((bytes[28].toInt() and 0xFF) or ((bytes[29].toInt() and 0xFF) shl 8)) and 0x3FFF
            return Pair(w.coerceAtLeast(1), h.coerceAtLeast(1))
        }
        // Lossless WebP (VP8L)
        if (c0 == 'V' && c1 == 'P' && c2 == '8' && c3 == 'L' && bytes.size >= 25 &&
            (bytes[20].toInt() and 0xFF) == 0x2F
        ) {
            val bits = (bytes[21].toInt() and 0xFF) or
                ((bytes[22].toInt() and 0xFF) shl 8) or
                ((bytes[23].toInt() and 0xFF) shl 16) or
                ((bytes[24].toInt() and 0xFF) shl 24)
            val w = 1 + (bits and 0x3FFF)
            val h = 1 + ((bits ushr 14) and 0x3FFF)
            return Pair(w.coerceAtLeast(1), h.coerceAtLeast(1))
        }
        return Pair(1, 1)
    }

    /**
     * Pure-Kotlin uncompressed PNG encoder (valid RFC 2083 PNG using stored zlib blocks)
     * so procedurally created ARGB pixel buffers render in native `<img>` without `<canvas>`.
     */
    fun encodeArgbToPngBytes(width: Int, height: Int, pixelsArgb: IntArray): ByteArray {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val rowLen = 1 + w * 4
        val rawLen = rowLen * h
        val raw = ByteArray(rawLen)
        var pos = 0
        for (y in 0 until h) {
            raw[pos++] = 0 // Filter type None
            val rowOff = y * w
            for (x in 0 until w) {
                val argb = if (rowOff + x in pixelsArgb.indices) pixelsArgb[rowOff + x] else 0
                raw[pos++] = ((argb ushr 16) and 0xFF).toByte()
                raw[pos++] = ((argb ushr 8) and 0xFF).toByte()
                raw[pos++] = (argb and 0xFF).toByte()
                raw[pos++] = ((argb ushr 24) and 0xFF).toByte()
            }
        }

        // Build stored zlib stream: 2-byte header + N * (5-byte block header + <=65535 bytes) + 4-byte Adler32
        val maxBlock = 65535
        val blockCount = ((rawLen + maxBlock - 1) / maxBlock).coerceAtLeast(1)
        val zlib = ByteArray(2 + rawLen + blockCount * 5 + 4)
        var z = 0
        zlib[z++] = 0x78.toByte()
        zlib[z++] = 0x01.toByte()
        var srcOff = 0
        var s1 = 1
        var s2 = 0
        for (b in 0 until blockCount) {
            val len = (rawLen - srcOff).coerceAtMost(maxBlock)
            val isLast = if (b == blockCount - 1) 1 else 0
            zlib[z++] = isLast.toByte()
            zlib[z++] = (len and 0xFF).toByte()
            zlib[z++] = ((len ushr 8) and 0xFF).toByte()
            val nlen = len.inv() and 0xFFFF
            zlib[z++] = (nlen and 0xFF).toByte()
            zlib[z++] = ((nlen ushr 8) and 0xFF).toByte()
            for (k in 0 until len) {
                val v = raw[srcOff + k]
                zlib[z++] = v
                s1 = (s1 + (v.toInt() and 0xFF)) % 65521
                s2 = (s2 + s1) % 65521
            }
            srcOff += len
        }
        val adler = (s2 shl 16) or s1
        writeIntBE(zlib, z, adler)

        val ihdr = ByteArray(13)
        writeIntBE(ihdr, 0, w)
        writeIntBE(ihdr, 4, h)
        ihdr[8] = 8 // bit depth
        ihdr[9] = 6 // RGBA
        ihdr[10] = 0
        ihdr[11] = 0
        ihdr[12] = 0

        val totalSize = 8 + (12 + ihdr.size) + (12 + zlib.size) + 12
        val out = ByteArray(totalSize)
        var o = 0
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        sig.copyInto(out, o); o += 8
        o = writePngChunk(out, o, "IHDR", ihdr)
        o = writePngChunk(out, o, "IDAT", zlib)
        writePngChunk(out, o, "IEND", ByteArray(0))
        return out
    }

    fun encodeArgbToPngDataUrl(width: Int, height: Int, pixelsArgb: IntArray): String =
        "data:image/png;base64," + encodeBase64(encodeArgbToPngBytes(width, height, pixelsArgb))

    private fun writeIntBE(buf: ByteArray, off: Int, value: Int) {
        buf[off] = ((value ushr 24) and 0xFF).toByte()
        buf[off + 1] = ((value ushr 16) and 0xFF).toByte()
        buf[off + 2] = ((value ushr 8) and 0xFF).toByte()
        buf[off + 3] = (value and 0xFF).toByte()
    }

    private fun writePngChunk(out: ByteArray, offset: Int, type: String, data: ByteArray): Int {
        var o = offset
        writeIntBE(out, o, data.size); o += 4
        val typeStart = o
        out[o++] = type[0].code.toByte()
        out[o++] = type[1].code.toByte()
        out[o++] = type[2].code.toByte()
        out[o++] = type[3].code.toByte()
        if (data.isNotEmpty()) {
            data.copyInto(out, o)
            o += data.size
        }
        val crc = crc32(out, typeStart, 4 + data.size)
        writeIntBE(out, o, crc); o += 4
        return o
    }

    private fun crc32(buf: ByteArray, off: Int, len: Int): Int {
        var c = 0xFFFFFFFF.toInt()
        for (i in off until off + len) {
            c = c xor (buf[i].toInt() and 0xFF)
            for (bit in 0 until 8) {
                c = if ((c and 1) != 0) (c ushr 1) xor 0xEDB88320.toInt() else (c ushr 1)
            }
        }
        return c xor 0xFFFFFFFF.toInt()
    }

    fun encodeBase64(bytes: ByteArray): String {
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
}
