package com.example.lcsc_android_erp.core.printer

/**
 * Pure Kotlin implementation of standard miniLZO `lzo1x_1_compress`,
 * compatible with `lzo1x_decompress_safe` used in HPRT HM-T260L firmware
 * for `1D 76 30 30` compressed raster print blocks.
 */
object Lzo1xCompressor {
    private const val D_BITS = 14
    private const val D_SIZE = 1 shl D_BITS
    private const val D_MASK = D_SIZE - 1

    private const val M2_MAX_OFFSET = 0x0800
    private const val M3_MAX_OFFSET = 0x4000
    private const val M4_MAX_OFFSET = 0xBFFF

    private const val M2_MAX_LEN = 8
    private const val M3_MAX_LEN = 33
    private const val M4_MAX_LEN = 9

    private const val M3_MARKER = 32
    private const val M4_MARKER = 16

    fun compress(input: ByteArray): ByteArray {
        val inLen = input.size
        val out = ByteArray(inLen + inLen / 16 + 64 + 3)
        var op = 0

        val remaining: Int
        if (inLen <= M2_MAX_LEN + 5) {
            remaining = inLen
        } else {
            val result = compressCore(input, out)
            op = result.outPos
            remaining = result.remainingLiterals
        }

        if (remaining > 0) {
            var ii = inLen - remaining
            if (op == 0 && remaining <= 238) {
                out[op++] = (17 + remaining).toByte()
            } else if (remaining <= 3) {
                out[op - 2] = (out[op - 2].toInt() or remaining).toByte()
            } else if (remaining <= 18) {
                out[op++] = (remaining - 3).toByte()
            } else {
                var tt = remaining - 18
                out[op++] = 0
                while (tt > 255) {
                    tt -= 255
                    out[op++] = 0
                }
                out[op++] = tt.toByte()
            }
            for (k in 0 until remaining) {
                out[op++] = input[ii++]
            }
        }

        // Standard LZO1X end-of-stream marker
        out[op++] = (M4_MARKER or 1).toByte()
        out[op++] = 0
        out[op++] = 0

        return out.copyOf(op)
    }

    private data class CoreResult(
        val outPos: Int,
        val remainingLiterals: Int,
    )

    private fun compressCore(input: ByteArray, out: ByteArray): CoreResult {
        val dict = IntArray(D_SIZE)
        val inEnd = input.size
        val ipEnd = inEnd - M2_MAX_LEN - 5

        var ii = 0
        var ip = 4
        var op = 0

        while (ip < ipEnd) {
            var mPos: Int
            var mOff: Int

            while (true) {
                val dv = readLe32(input, ip)
                val dIndex = hash32(dv)
                mPos = dict[dIndex]
                dict[dIndex] = ip
                mOff = ip - mPos

                if (mPos >= 0 && mOff > 0 && mOff <= M4_MAX_OFFSET && readLe32(input, mPos) == dv) {
                    break
                }

                // Speed up incompressible spans, matching standard lzo1x_1_do_compress
                ip += 1 + ((ip - ii) ushr 5)
                if (ip >= ipEnd) {
                    return CoreResult(op, inEnd - ii)
                }
            }

            // Emit preceding literal run [ii, ip)
            val literalLen = ip - ii
            if (literalLen != 0) {
                if (literalLen <= 3) {
                    out[op - 2] = (out[op - 2].toInt() or literalLen).toByte()
                } else if (literalLen <= 18) {
                    out[op++] = (literalLen - 3).toByte()
                } else {
                    var tt = literalLen - 18
                    out[op++] = 0
                    while (tt > 255) {
                        tt -= 255
                        out[op++] = 0
                    }
                    out[op++] = tt.toByte()
                }
                for (k in 0 until literalLen) {
                    out[op++] = input[ii + k]
                }
            }

            // Extend match length beyond the initial 4 matched bytes
            var mLen = 4
            while (ip + mLen < inEnd && input[mPos + mLen] == input[ip + mLen]) {
                mLen++
            }

            // Encode match token (M2, M3, or M4)
            if (mOff <= M2_MAX_OFFSET && mLen <= M2_MAX_LEN) {
                val adjOff = mOff - 1
                out[op++] = (((mLen - 1) shl 5) or ((adjOff and 7) shl 2)).toByte()
                out[op++] = (adjOff ushr 3).toByte()
            } else if (mOff <= M3_MAX_OFFSET) {
                if (mLen <= M3_MAX_LEN) {
                    out[op++] = (M3_MARKER or (mLen - 2)).toByte()
                } else {
                    var rem = mLen - M3_MAX_LEN
                    out[op++] = M3_MARKER.toByte()
                    while (rem > 255) {
                        rem -= 255
                        out[op++] = 0
                    }
                    out[op++] = rem.toByte()
                }
                val adjOff = mOff - 1
                out[op++] = ((adjOff and 63) shl 2).toByte()
                out[op++] = (adjOff ushr 6).toByte()
            } else {
                val adjOff = mOff - M3_MAX_OFFSET
                val highBit = (adjOff and 0x4000) ushr 11
                if (mLen <= M4_MAX_LEN) {
                    out[op++] = (M4_MARKER or highBit or (mLen - 2)).toByte()
                } else {
                    var rem = mLen - M4_MAX_LEN
                    out[op++] = (M4_MARKER or highBit).toByte()
                    while (rem > 255) {
                        rem -= 255
                        out[op++] = 0
                    }
                    out[op++] = rem.toByte()
                }
                out[op++] = ((adjOff and 63) shl 2).toByte()
                out[op++] = ((adjOff ushr 6) and 0xFF).toByte()
            }

            ip += mLen
            ii = ip
        }
        return CoreResult(op, inEnd - ii)
    }

    private fun readLe32(data: ByteArray, index: Int): Int {
        return (data[index].toInt() and 0xFF) or
            ((data[index + 1].toInt() and 0xFF) shl 8) or
            ((data[index + 2].toInt() and 0xFF) shl 16) or
            ((data[index + 3].toInt() and 0xFF) shl 24)
    }

    private fun hash32(value: Int): Int {
        return ((value * 0x1824429D) ushr (32 - D_BITS)) and D_MASK
    }
}
