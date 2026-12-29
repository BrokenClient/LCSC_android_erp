package com.example.lcsc_android_erp.core.printer

import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Lzo1xCompressorTest {

    @Test
    fun compressEmptyInput_roundTrips() {
        val compressed = Lzo1xCompressor.compress(ByteArray(0))
        assertArrayEquals(byteArrayOf(0x11, 0x00, 0x00), compressed)
        assertArrayEquals(ByteArray(0), lzo1xDecompressSafe(compressed, 0))
    }

    @Test
    fun compressShortInputs_allLengths1To40_roundTrip() {
        val rng = Random(42L)
        for (len in 1..40) {
            val unique = ByteArray(len) { (it * 37 + 11).toByte() }
            assertRoundTrip(unique)

            val repeating = ByteArray(len) { 0x5A.toByte() }
            assertRoundTrip(repeating)

            val randomBytes = ByteArray(len).also(rng::nextBytes)
            assertRoundTrip(randomBytes)
        }
    }

    @Test
    fun compressIncompressibleBoundaryLengths_roundTrip() {
        val rng = Random(123456L)
        val boundaryLengths = listOf(18, 19, 237, 238, 239, 255, 272, 273, 274, 528, 529, 3072)
        for (len in boundaryLengths) {
            val data = ByteArray(len).also(rng::nextBytes)
            assertRoundTrip(data)
        }
    }

    @Test
    fun compressThermalLabelSlices_roundTripAndCompressWell() {
        val allWhite = ByteArray(3072)
        val compWhite = Lzo1xCompressor.compress(allWhite)
        assertTrue("Expected high compression ratio for blank slice", compWhite.size < 40)
        assertArrayEquals(allWhite, lzo1xDecompressSafe(compWhite, allWhite.size))

        val allBlack = ByteArray(3072) { 0xFF.toByte() }
        val compBlack = Lzo1xCompressor.compress(allBlack)
        assertTrue("Expected high compression ratio for solid slice", compBlack.size < 40)
        assertArrayEquals(allBlack, lzo1xDecompressSafe(compBlack, allBlack.size))

        // Realistic 64-row x 48-byte label slice (QR + text + white margins)
        val labelSlice = ByteArray(64 * 48)
        for (row in 4 until 60) {
            for (col in 2 until 18) {
                labelSlice[row * 48 + col] = if (((row / 2) + col) % 2 == 0) 0xAA.toByte() else 0x55.toByte()
            }
            if (row in 12..24 || row in 34..46) {
                for (col in 22 until 44) {
                    labelSlice[row * 48 + col] = ((row * 13 + col * 7) and 0xFF).toByte()
                }
            }
        }
        assertRoundTrip(labelSlice)
    }

    @Test
    fun compressLongDistanceM4Matches_roundTrip() {
        val size = 42000
        val data = ByteArray(size)
        val rng = Random(999L)
        rng.nextBytes(data)

        // Create matches beyond M3_MAX_OFFSET (16384) and beyond 32768 (highBit = 8)
        val patternA = ByteArray(64) { (0xA0 + (it % 16)).toByte() }
        val patternB = ByteArray(300) { (0x30 + (it % 19)).toByte() }
        patternA.copyInto(data, destinationOffset = 100)
        patternA.copyInto(data, destinationOffset = 20100) // offset = 20000 (M4, highBit=0)
        patternB.copyInto(data, destinationOffset = 500)
        patternB.copyInto(data, destinationOffset = 35500) // offset = 35000 (M4, highBit=8, len > 9 & > 255)

        assertRoundTrip(data)
    }

    private fun assertRoundTrip(input: ByteArray) {
        val compressed = Lzo1xCompressor.compress(input)
        val decompressed = lzo1xDecompressSafe(compressed, input.size)
        assertEquals("Length mismatch for input size ${input.size}", input.size, decompressed.size)
        assertArrayEquals("Data mismatch for input size ${input.size}", input, decompressed)
    }

    companion object {
        /**
         * Strict reference implementation of Oberhumer's `lzo1x_decompress_safe`
         * matching standard miniLZO 2.x stream rules.
         */
        fun lzo1xDecompressSafe(input: ByteArray, maxOutputSize: Int): ByteArray {
            val out = ByteArray(maxOutputSize)
            var ip = 0
            var op = 0
            val ipEnd = input.size
            var t: Int

            fun u8(index: Int): Int = input[index].toInt() and 0xFF

            var state = 0 // 0=main, 1=first_literal_run, 2=match, 3=match_next
            var pendingT = 0

            if (u8(ip) > 17) {
                t = u8(ip++) - 17
                if (t < 4) {
                    pendingT = t
                    state = 3 // match_next
                } else {
                    for (k in 0 until t) {
                        out[op++] = input[ip++]
                    }
                    state = 1 // first_literal_run
                }
            }

            while (true) {
                when (state) {
                    0 -> { // main loop
                        t = u8(ip++)
                        if (t >= 16) {
                            pendingT = t
                            state = 2
                            continue
                        }
                        if (t == 0) {
                            while (u8(ip) == 0) {
                                t += 255
                                ip++
                            }
                            t += 15 + u8(ip++)
                        }
                        val count = t + 3
                        for (k in 0 until count) {
                            out[op++] = input[ip++]
                        }
                        state = 1
                    }

                    1 -> { // first_literal_run
                        t = u8(ip++)
                        if (t >= 16) {
                            pendingT = t
                            state = 2
                            continue
                        }
                        var mPos = op - (1 + 0x0800)
                        mPos -= t ushr 2
                        mPos -= u8(ip++) shl 2
                        out[op++] = out[mPos++]
                        out[op++] = out[mPos++]
                        out[op++] = out[mPos]
                        val nextLit = u8(ip - 2) and 3
                        if (nextLit == 0) {
                            state = 0
                        } else {
                            pendingT = nextLit
                            state = 3
                        }
                    }

                    2 -> { // match
                        t = pendingT
                        var mPos: Int
                        var copyLen: Int
                        if (t >= 64) {
                            mPos = op - 1
                            mPos -= (t ushr 2) and 7
                            mPos -= u8(ip++) shl 3
                            copyLen = (t ushr 5) - 1 + 2
                        } else if (t >= 32) {
                            t = t and 31
                            if (t == 0) {
                                while (u8(ip) == 0) {
                                    t += 255
                                    ip++
                                }
                                t += 31 + u8(ip++)
                            }
                            mPos = op - 1
                            mPos -= (u8(ip) ushr 2) + (u8(ip + 1) shl 6)
                            ip += 2
                            copyLen = t + 2
                        } else if (t >= 16) {
                            mPos = op
                            mPos -= (t and 8) shl 11
                            t = t and 7
                            if (t == 0) {
                                while (u8(ip) == 0) {
                                    t += 255
                                    ip++
                                }
                                t += 7 + u8(ip++)
                            }
                            mPos -= (u8(ip) ushr 2) + (u8(ip + 1) shl 6)
                            ip += 2
                            if (mPos == op) {
                                require(ip == ipEnd) { "Trailing bytes after LZO EOF: ip=$ip ipEnd=$ipEnd" }
                                return out.copyOf(op)
                            }
                            mPos -= 0x4000
                            copyLen = t + 2
                        } else {
                            mPos = op - 1
                            mPos -= t ushr 2
                            mPos -= u8(ip++) shl 2
                            copyLen = 2
                        }

                        require(mPos >= 0 && mPos < op) { "Invalid LZO backreference mPos=$mPos op=$op" }
                        for (k in 0 until copyLen) {
                            out[op++] = out[mPos++]
                        }

                        val nextLit = u8(ip - 2) and 3
                        if (nextLit == 0) {
                            state = 0
                        } else {
                            pendingT = nextLit
                            state = 3
                        }
                    }

                    3 -> { // match_next
                        val litCount = pendingT
                        for (k in 0 until litCount) {
                            out[op++] = input[ip++]
                        }
                        pendingT = u8(ip++)
                        state = 2
                    }
                }
            }
        }
    }
}
